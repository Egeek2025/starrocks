// Copyright 2021-present StarRocks, Inc. All rights reserved.
//
// Licensed under the Apache License, Version 2.0 (the "License");
// you may not use this file except in compliance with the License.
// You may obtain a copy of the License at
//
//     https://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS,
// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
// See the License for the specific language governing permissions and
// limitations under the License.

#include <gtest/gtest.h>

#include <memory>
#include <vector>

#include "exprs/agg/base_aggregate_test.h"
#include "exprs/agg/spark_avg.h"

namespace starrocks {

namespace {

std::unique_ptr<FunctionContext> make_spark_avg_context(LogicalType arg_type, int arg_precision, int arg_scale,
                                                        int result_precision, int result_scale) {
    return std::unique_ptr<FunctionContext>(FunctionContext::create_test_context(
            {UTRawType{.type = arg_type, .precision = arg_precision, .scale = arg_scale}},
            UTRawType{.type = TYPE_DECIMAL128, .precision = result_precision, .scale = result_scale}));
}

const AggregateFunction* find_spark_avg(LogicalType arg_type) {
    return get_aggregate_function("spark_avg", arg_type, TYPE_DECIMAL128, false, TFunctionBinaryType::BUILTIN, 3);
}

const AggregateFunction* find_spark_avg_nullable(LogicalType arg_type) {
    return get_aggregate_function("spark_avg", arg_type, TYPE_DECIMAL128, true, TFunctionBinaryType::BUILTIN, 3);
}

template <LogicalType LT>
int128_t run_aggregate(const AggregateFunction* func, FunctionContext* ctx, int precision, int scale,
                       const std::vector<int64_t>& values) {
    auto state = ManagedAggrState::create(ctx, func);
    auto input = RunTimeColumnType<LT>::create(precision, scale);
    for (auto value : values) {
        input->append(static_cast<RunTimeCppType<LT>>(value));
    }
    const Column* row_column = input.get();
    func->update_batch_single_state(ctx, row_column->size(), &row_column, state->state());

    const auto& return_type = ctx->get_return_type();
    auto result = RunTimeColumnType<TYPE_DECIMAL128>::create(return_type.precision, return_type.scale);
    func->finalize_to_column(ctx, state->state(), result.get());
    EXPECT_EQ(return_type.scale, result->scale());
    return result->get_data()[0];
}

struct NullableResult {
    bool is_null = false;
    int128_t value = 0;
};

NullableResult finalize_nullable(FunctionContext* ctx, const AggregateFunction* func, AggDataPtr state) {
    const auto& return_type = ctx->get_return_type();
    auto data = RunTimeColumnType<TYPE_DECIMAL128>::create(return_type.precision, return_type.scale);
    auto nulls = NullColumn::create();
    auto result = NullableColumn::create(std::move(data), std::move(nulls));
    func->finalize_to_column(ctx, state, result.get());
    if (result->is_null(0)) {
        return NullableResult{.is_null = true};
    }
    const auto* data_column = down_cast<const RunTimeColumnType<TYPE_DECIMAL128>*>(result->data_column().get());
    return NullableResult{.is_null = false, .value = data_column->get_data()[0]};
}

template <LogicalType LT>
NullableResult run_aggregate_nullable(const AggregateFunction* func, FunctionContext* ctx, int precision, int scale,
                                      const std::vector<int128_t>& values) {
    auto state = ManagedAggrState::create(ctx, func);
    auto input = RunTimeColumnType<LT>::create(precision, scale);
    for (auto value : values) {
        input->append(static_cast<RunTimeCppType<LT>>(value));
    }
    const Column* row_column = input.get();
    func->update_batch_single_state(ctx, row_column->size(), &row_column, state->state());
    return finalize_nullable(ctx, func, state->state());
}

} // namespace

// DECIMAL(10, 2) over 101 rows summing 0.50: Spark returns 0.004950 (raw 4950 at scale 6).
TEST(SparkAvgAggregateTest, decimal10Scale2) {
    const auto* func = find_spark_avg(TYPE_DECIMAL64);
    ASSERT_NE(nullptr, func);
    ASSERT_EQ("spark_avg", func->get_name());

    auto ctx = make_spark_avg_context(TYPE_DECIMAL64, 10, 2, 14, 6);
    std::vector<int64_t> values(101, 0);
    values[0] = 50; // 0.50
    ASSERT_EQ(int128_t(4950), run_aggregate<TYPE_DECIMAL64>(func, ctx.get(), 10, 2, values));
}

// DECIMAL(20, 8) over (1.0, 0, 0): Spark returns 0.333333333333 (raw 333333333333 at scale 12).
TEST(SparkAvgAggregateTest, decimal20Scale8) {
    const auto* func = find_spark_avg(TYPE_DECIMAL128);
    ASSERT_NE(nullptr, func);

    auto ctx = make_spark_avg_context(TYPE_DECIMAL128, 20, 8, 24, 12);
    std::vector<int64_t> values{100000000, 0, 0};
    ASSERT_EQ(int128_t(333333333333), run_aggregate<TYPE_DECIMAL128>(func, ctx.get(), 20, 8, values));
}

// DECIMAL32 input: DECIMAL(9, 3) 1.000/2.000/3.000 -> DECIMAL(13, 7) 2.0000000.
TEST(SparkAvgAggregateTest, decimal32Input) {
    const auto* func = find_spark_avg(TYPE_DECIMAL32);
    ASSERT_NE(nullptr, func);

    auto ctx = make_spark_avg_context(TYPE_DECIMAL32, 9, 3, 13, 7);
    std::vector<int64_t> values{1000, 2000, 3000};
    ASSERT_EQ(int128_t(20000000), run_aggregate<TYPE_DECIMAL32>(func, ctx.get(), 9, 3, values));
}

// DECIMAL(38, 0) -> DECIMAL(38, 4): precision is capped at 38 while the scale still grows by 4.
TEST(SparkAvgAggregateTest, decimal128PrecisionCap) {
    const auto* func = find_spark_avg(TYPE_DECIMAL128);
    ASSERT_NE(nullptr, func);

    auto ctx = make_spark_avg_context(TYPE_DECIMAL128, 38, 0, 38, 4);
    std::vector<int64_t> values{1, 2, 3};
    ASSERT_EQ(int128_t(20000), run_aggregate<TYPE_DECIMAL128>(func, ctx.get(), 38, 0, values));
}

// The sum/count state must survive serialization and merge unchanged.
TEST(SparkAvgAggregateTest, serializeAndMerge) {
    const auto* func = find_spark_avg(TYPE_DECIMAL64);
    ASSERT_NE(nullptr, func);

    auto ctx = make_spark_avg_context(TYPE_DECIMAL64, 10, 2, 14, 6);
    std::vector<int64_t> values(101, 0);
    values[0] = 50;

    auto state = ManagedAggrState::create(ctx.get(), func);
    auto input = RunTimeColumnType<TYPE_DECIMAL64>::create(10, 2);
    for (auto value : values) {
        input->append(static_cast<int64_t>(value));
    }
    const Column* row_column = input.get();
    func->update_batch_single_state(ctx.get(), row_column->size(), &row_column, state->state());

    MutableColumnPtr serde_column = BinaryColumn::create();
    func->serialize_to_column(ctx.get(), state->state(), serde_column.get());

    auto merged = ManagedAggrState::create(ctx.get(), func);
    func->merge(ctx.get(), serde_column.get(), merged->state(), 0);

    auto result = RunTimeColumnType<TYPE_DECIMAL128>::create(14, 6);
    func->finalize_to_column(ctx.get(), merged->state(), result.get());
    ASSERT_EQ(int128_t(4950), result->get_data()[0]);
}

// The regular avg divides at the SR (Snowflake-style) scale and therefore rounds differently:
// 0.00495050 vs Spark's 0.004950. This is exactly why spark_avg cannot be emulated with round+cast.
TEST(SparkAvgAggregateTest, differsFromDecimalAvgSingleRounding) {
    std::vector<int64_t> values(101, 0);
    values[0] = 50;

    auto spark_ctx = make_spark_avg_context(TYPE_DECIMAL64, 10, 2, 14, 6);
    const auto* spark_func = find_spark_avg(TYPE_DECIMAL64);
    ASSERT_NE(nullptr, spark_func);
    ASSERT_EQ(int128_t(4950), run_aggregate<TYPE_DECIMAL64>(spark_func, spark_ctx.get(), 10, 2, values));

    auto avg_ctx = make_spark_avg_context(TYPE_DECIMAL64, 10, 2, 38, 8);
    const auto* avg_func =
            get_aggregate_function("decimal_avg", TYPE_DECIMAL64, TYPE_DECIMAL128, false,
                                   TFunctionBinaryType::BUILTIN, 3);
    ASSERT_NE(nullptr, avg_func);
    ASSERT_EQ(int128_t(495050), run_aggregate<TYPE_DECIMAL64>(avg_func, avg_ctx.get(), 10, 2, values));
}

// An empty group finalizes to the default (zero) value, matching avg's empty-state behavior.
TEST(SparkAvgAggregateTest, emptyState) {
    const auto* func = find_spark_avg(TYPE_DECIMAL64);
    ASSERT_NE(nullptr, func);

    auto ctx = make_spark_avg_context(TYPE_DECIMAL64, 10, 2, 14, 6);
    auto state = ManagedAggrState::create(ctx.get(), func);
    auto result = RunTimeColumnType<TYPE_DECIMAL128>::create(14, 6);
    func->finalize_to_column(ctx.get(), state->state(), result.get());
    ASSERT_EQ(int128_t(0), result->get_data()[0]);
}

// Through the nullable wrapper (the form the aggregator always uses for spark_avg) an empty group is NULL,
// like Spark's avg over an empty group.
TEST(SparkAvgAggregateTest, emptyGroupIsNull) {
    const auto* func = find_spark_avg_nullable(TYPE_DECIMAL128);
    ASSERT_NE(nullptr, func);

    auto ctx = make_spark_avg_context(TYPE_DECIMAL128, 38, 0, 38, 4);
    auto state = ManagedAggrState::create(ctx.get(), func);
    const auto result = finalize_nullable(ctx.get(), func, state->state());
    ASSERT_TRUE(result.is_null);
}

// DECIMAL(38, 0), two values of 9e37: 1.8e38 does not fit int128. Spark writes the buffer as DECIMAL(38, 0),
// turns the sum into NULL and keeps it NULL; StarRocks used to emit the wrapped negative value. The checked
// add must detect this without signed overflow UB.
TEST(SparkAvgAggregateTest, int128OverflowAccumulationIsNull) {
    const auto* func = find_spark_avg_nullable(TYPE_DECIMAL128);
    ASSERT_NE(nullptr, func);

    auto ctx = make_spark_avg_context(TYPE_DECIMAL128, 38, 0, 38, 4);
    const int128_t value = 9 * spark_decimal_pow10(37); // 9e37
    const auto result = run_aggregate_nullable<TYPE_DECIMAL128>(func, ctx.get(), 38, 0, {value, value});
    ASSERT_TRUE(result.is_null);
}

// DECIMAL(38, 0), two values of 7.5e37: 1.5e38 still fits int128 (max ~1.70e38), but not DECIMAL(38, 0).
// This is the Spark precision threshold, not the int128 one.
TEST(SparkAvgAggregateTest, accumulatorPrecisionOverflowIsNull) {
    const auto* func = find_spark_avg_nullable(TYPE_DECIMAL128);
    ASSERT_NE(nullptr, func);

    auto ctx = make_spark_avg_context(TYPE_DECIMAL128, 38, 0, 38, 4);
    const int128_t value = 75 * spark_decimal_pow10(36); // 7.5e37
    const auto result = run_aggregate_nullable<TYPE_DECIMAL128>(func, ctx.get(), 38, 0, {value, value});
    ASSERT_TRUE(result.is_null);
}

// A single 9e37 fits the DECIMAL(38, 0) accumulator, but the DECIMAL(38, 4) result needs four extra digits:
// the checked scale-up overflows and Spark returns NULL.
TEST(SparkAvgAggregateTest, resultScaleOverflowIsNull) {
    const auto* func = find_spark_avg_nullable(TYPE_DECIMAL128);
    ASSERT_NE(nullptr, func);

    auto ctx = make_spark_avg_context(TYPE_DECIMAL128, 38, 0, 38, 4);
    const int128_t value = 9 * spark_decimal_pow10(37); // 9e37
    const auto result = run_aggregate_nullable<TYPE_DECIMAL128>(func, ctx.get(), 38, 0, {value});
    ASSERT_TRUE(result.is_null);
}

// 1e30 + 1e30 = 2e30; the average is 1e30, raw 10^34 at scale 4, which fits DECIMAL(38, 4).
TEST(SparkAvgAggregateTest, largeAverageStaysNonNull) {
    const auto* func = find_spark_avg_nullable(TYPE_DECIMAL128);
    ASSERT_NE(nullptr, func);

    auto ctx = make_spark_avg_context(TYPE_DECIMAL128, 38, 0, 38, 4);
    const int128_t value = spark_decimal_pow10(30); // 1e30
    const auto result = run_aggregate_nullable<TYPE_DECIMAL128>(func, ctx.get(), 38, 0, {value, value});
    ASSERT_FALSE(result.is_null);
    ASSERT_EQ(int128_t(10) * spark_decimal_pow10(33), result.value); // 1e30 at scale 4
}

// A DECIMAL(38, 0) group of 10000 rows of 9e33 has a sum of 9e37, which fits the accumulator, and an average of
// 9e33, which at result scale 4 is 9e37 unscaled and fits DECIMAL(38, 4). Scaling the whole sum by 10^4 first
// would leave the int128 range (9e41), so the divide has to happen before the scale-up.
TEST(SparkAvgAggregateTest, largeSumSmallAverageStaysNonNull) {
    const auto* func = find_spark_avg_nullable(TYPE_DECIMAL128);
    ASSERT_NE(nullptr, func);

    auto ctx = make_spark_avg_context(TYPE_DECIMAL128, 38, 0, 38, 4);
    const int128_t value = 9 * spark_decimal_pow10(33); // 9e33
    const auto result = run_aggregate_nullable<TYPE_DECIMAL128>(func, ctx.get(), 38, 0,
                                                                std::vector<int128_t>(10000, value));
    ASSERT_FALSE(result.is_null);
    ASSERT_EQ(int128_t(9) * spark_decimal_pow10(37), result.value); // 9e33 at scale 4
}

// The overflow flag is part of the serialized state: a partial stage that overflowed must stay NULL after the
// combine stage merges it.
TEST(SparkAvgAggregateTest, serializeMergePreservesOverflowFlag) {
    const auto* func = find_spark_avg_nullable(TYPE_DECIMAL128);
    ASSERT_NE(nullptr, func);

    auto ctx = make_spark_avg_context(TYPE_DECIMAL128, 38, 0, 38, 4);
    const int128_t value = 75 * spark_decimal_pow10(36); // 7.5e37

    auto state = ManagedAggrState::create(ctx.get(), func);
    auto input = RunTimeColumnType<TYPE_DECIMAL128>::create(38, 0);
    input->append(value);
    input->append(value);
    const Column* row_column = input.get();
    func->update_batch_single_state(ctx.get(), row_column->size(), &row_column, state->state());

    MutableColumnPtr serde_column = BinaryColumn::create();
    func->serialize_to_column(ctx.get(), state->state(), serde_column.get());

    auto merged = ManagedAggrState::create(ctx.get(), func);
    func->merge(ctx.get(), serde_column.get(), merged->state(), 0);

    const auto result = finalize_nullable(ctx.get(), func, merged->state());
    ASSERT_TRUE(result.is_null);
}

// The partial stage of an empty input serializes a zero state; the combine stage must still return NULL (the
// serialized count separates "no rows" from an average of zero).
TEST(SparkAvgAggregateTest, mergeEmptyPartialIsNull) {
    const auto* func = find_spark_avg_nullable(TYPE_DECIMAL128);
    ASSERT_NE(nullptr, func);

    auto ctx = make_spark_avg_context(TYPE_DECIMAL128, 38, 0, 38, 4);
    auto partial = ManagedAggrState::create(ctx.get(), func);
    MutableColumnPtr serde_column = BinaryColumn::create();
    func->serialize_to_column(ctx.get(), partial->state(), serde_column.get());

    auto merged = ManagedAggrState::create(ctx.get(), func);
    func->merge(ctx.get(), serde_column.get(), merged->state(), 0);

    const auto result = finalize_nullable(ctx.get(), func, merged->state());
    ASSERT_TRUE(result.is_null);
}

// Two partial states that each fit the accumulator overflow when merged: 7.5e37 + 7.5e37 = 1.5e38 does not fit
// DECIMAL(38, 0), so the combine stage must return NULL.
TEST(SparkAvgAggregateTest, mergeOverflowingPartialsIsNull) {
    const auto* func = find_spark_avg_nullable(TYPE_DECIMAL128);
    ASSERT_NE(nullptr, func);

    auto ctx = make_spark_avg_context(TYPE_DECIMAL128, 38, 0, 38, 4);
    const int128_t value = 75 * spark_decimal_pow10(36); // 7.5e37

    MutableColumnPtr serde_column = BinaryColumn::create();
    for (int i = 0; i < 2; ++i) {
        auto partial = ManagedAggrState::create(ctx.get(), func);
        auto input = RunTimeColumnType<TYPE_DECIMAL128>::create(38, 0);
        input->append(value);
        const Column* row_column = input.get();
        func->update_batch_single_state(ctx.get(), row_column->size(), &row_column, partial->state());
        func->serialize_to_column(ctx.get(), partial->state(), serde_column.get());
    }

    auto merged = ManagedAggrState::create(ctx.get(), func);
    func->merge(ctx.get(), serde_column.get(), merged->state(), 0);
    func->merge(ctx.get(), serde_column.get(), merged->state(), 1);

    const auto result = finalize_nullable(ctx.get(), func, merged->state());
    ASSERT_TRUE(result.is_null);
}

} // namespace starrocks
