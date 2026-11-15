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

#include <cstdlib>
#include <memory>
#include <optional>
#include <string>
#include <vector>

#include "column/column_helper.h"
#include "exprs/agg/base_aggregate_test.h"
#include "exprs/agg/spark_nullable_aggregate.h"
#include "exprs/agg/spark_sum.h"

namespace starrocks {

namespace {

std::unique_ptr<FunctionContext> make_spark_sum_context(LogicalType arg_type, int arg_precision, int arg_scale,
                                                        int result_precision, int result_scale) {
    return std::unique_ptr<FunctionContext>(FunctionContext::create_test_context(
            {UTRawType{.type = arg_type, .precision = arg_precision, .scale = arg_scale}},
            UTRawType{.type = TYPE_DECIMAL128, .precision = result_precision, .scale = result_scale}));
}

const AggregateFunction* find_spark_sum(LogicalType arg_type, bool is_null) {
    return get_aggregate_function("spark_sum", arg_type, TYPE_DECIMAL128, is_null, TFunctionBinaryType::BUILTIN, 3);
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

// ---------------------------------------------------------------------------------------------------------
// The grouped path of the Spark nullable wrapper (N26 item 4).
// ---------------------------------------------------------------------------------------------------------

const AggregateFunction* find_spark_integer_sum(bool is_null) {
    return get_aggregate_function("spark_sum", TypeDescriptor(TYPE_BIGINT),
                                  {TypeDescriptor(TYPE_INT), TypeDescriptor(TYPE_TINYINT)}, is_null,
                                  TFunctionBinaryType::BUILTIN, 3);
}

// spark_sum(INT) takes the value and the constant eval_mode; create_test_context records the argument count the
// wrapper reads through ctx->get_num_args().
std::unique_ptr<FunctionContext> make_spark_integer_sum_context() {
    return std::unique_ptr<FunctionContext>(FunctionContext::create_test_context(
            {UTRawType{.type = TYPE_INT}, UTRawType{.type = TYPE_TINYINT}}, UTRawType{.type = TYPE_BIGINT}));
}

// One state per group, allocated from one pool, as the aggregator does for a grouped aggregation.
class GroupedStates {
public:
    GroupedStates(FunctionContext* ctx, const AggregateFunction* func, size_t size) : _ctx(ctx), _func(func) {
        _states.resize(size);
        for (size_t i = 0; i < size; ++i) {
            _states[i] = _pool.allocate_aligned(func->size(), func->alignof_size());
            func->create(ctx, _states[i]);
        }
    }
    ~GroupedStates() {
        for (AggDataPtr state : _states) {
            _func->destroy(_ctx, state);
        }
    }
    GroupedStates(const GroupedStates&) = delete;
    GroupedStates& operator=(const GroupedStates&) = delete;

    AggDataPtr* states() { return _states.data(); }

private:
    FunctionContext* _ctx;
    const AggregateFunction* _func;
    MemPool _pool;
    std::vector<AggDataPtr> _states;
};

// Group i holds the single value i % 1000; with_nulls makes every seventh row NULL.
ColumnPtr make_group_values(size_t size, bool with_nulls) {
    auto data = Int32Column::create();
    auto nulls = NullColumn::create();
    for (size_t i = 0; i < size; ++i) {
        data->append(static_cast<int32_t>(i % 1000));
        nulls->append(with_nulls && i % 7 == 3 ? 1 : 0);
    }
    if (!with_nulls) {
        return data;
    }
    auto column = NullableColumn::create(std::move(data), std::move(nulls));
    column->update_has_null();
    return column;
}

std::vector<std::optional<int64_t>> finalize_groups(FunctionContext* ctx, const AggregateFunction* func,
                                                    AggDataPtr* states, size_t size) {
    std::vector<std::optional<int64_t>> result;
    result.reserve(size);
    for (size_t i = 0; i < size; ++i) {
        auto data = Int64Column::create();
        auto nulls = NullColumn::create();
        auto column = NullableColumn::create(std::move(data), std::move(nulls));
        func->finalize_to_column(ctx, states[i], column.get());
        if (column->is_null(0)) {
            result.emplace_back(std::nullopt);
        } else {
            result.emplace_back(down_cast<const Int64Column*>(column->data_column().get())->get_data()[0]);
        }
    }
    return result;
}

// Runs the grouped entry point (row_wise == false) or the per-row `update` the native wrapper would use.
std::vector<std::optional<int64_t>> run_grouped(const AggregateFunction* func, FunctionContext* ctx, size_t size,
                                                bool with_nulls, bool row_wise) {
    GroupedStates states(ctx, func, size);
    ColumnPtr values = make_group_values(size, with_nulls);
    ColumnPtr mode = ColumnHelper::create_const_column<TYPE_TINYINT>(0, size);
    const Column* columns[2] = {values.get(), mode.get()};
    if (row_wise) {
        for (size_t i = 0; i < size; ++i) {
            func->update(ctx, columns, states.states()[i], i);
        }
    } else {
        func->update_batch(ctx, size, 0, columns, states.states());
    }
    return finalize_groups(ctx, func, states.states(), size);
}

} // namespace

// DECIMAL(10, 2): 1.23 + 4.56 = 5.79 (raw 579 at scale 2), DECIMAL(20, 2) result.
TEST(SparkSumAggregateTest, decimal10Scale2) {
    const auto* func = find_spark_sum(TYPE_DECIMAL64, true);
    ASSERT_NE(nullptr, func);
    ASSERT_EQ("nullable spark_sum", func->get_name());

    auto ctx = make_spark_sum_context(TYPE_DECIMAL64, 10, 2, 20, 2);
    const auto result = run_aggregate_nullable<TYPE_DECIMAL64>(func, ctx.get(), 10, 2, {123, 456});
    ASSERT_FALSE(result.is_null);
    ASSERT_EQ(int128_t(579), result.value);
}

// A DECIMAL(38, 0) single value of 9e37 has 38 digits and fits sum's DECIMAL(38, 0) result: not NULL.
TEST(SparkSumAggregateTest, singleLargeValueFits) {
    const auto* func = find_spark_sum(TYPE_DECIMAL128, true);
    ASSERT_NE(nullptr, func);

    auto ctx = make_spark_sum_context(TYPE_DECIMAL128, 38, 0, 38, 0);
    const int128_t value = 9 * spark_decimal_pow10(37); // 9e37
    const auto result = run_aggregate_nullable<TYPE_DECIMAL128>(func, ctx.get(), 38, 0, {value});
    ASSERT_FALSE(result.is_null);
    ASSERT_EQ(value, result.value);
}

// 9e37 + 9e37 = 1.8e38 does not fit int128. Spark's DECIMAL(38, 0) buffer becomes NULL and stays NULL; the
// checked add must detect this without signed overflow UB and never emit the wrapped value.
TEST(SparkSumAggregateTest, int128OverflowIsNull) {
    const auto* func = find_spark_sum(TYPE_DECIMAL128, true);
    ASSERT_NE(nullptr, func);

    auto ctx = make_spark_sum_context(TYPE_DECIMAL128, 38, 0, 38, 0);
    const int128_t value = 9 * spark_decimal_pow10(37); // 9e37
    const auto result = run_aggregate_nullable<TYPE_DECIMAL128>(func, ctx.get(), 38, 0, {value, value});
    ASSERT_TRUE(result.is_null);
}

// 7.5e37 + 7.5e37 = 1.5e38 fits int128 (max ~1.70e38) but not DECIMAL(38, 0): this is Spark's precision
// threshold, and it must be NULL.
TEST(SparkSumAggregateTest, accumulatorPrecisionOverflowIsNull) {
    const auto* func = find_spark_sum(TYPE_DECIMAL128, true);
    ASSERT_NE(nullptr, func);

    auto ctx = make_spark_sum_context(TYPE_DECIMAL128, 38, 0, 38, 0);
    const int128_t value = 75 * spark_decimal_pow10(36); // 7.5e37
    const auto result = run_aggregate_nullable<TYPE_DECIMAL128>(func, ctx.get(), 38, 0, {value, value});
    ASSERT_TRUE(result.is_null);
}

// 5e37 + 5e37 = 1e38 is exactly 10^38: 39 digits, so it does not fit DECIMAL(38, 0).
TEST(SparkSumAggregateTest, exactPowerOfTenIsNull) {
    const auto* func = find_spark_sum(TYPE_DECIMAL128, true);
    ASSERT_NE(nullptr, func);

    auto ctx = make_spark_sum_context(TYPE_DECIMAL128, 38, 0, 38, 0);
    const int128_t value = 5 * spark_decimal_pow10(37); // 5e37
    const auto result = run_aggregate_nullable<TYPE_DECIMAL128>(func, ctx.get(), 38, 0, {value, value});
    ASSERT_TRUE(result.is_null);
}

// 10^38 - 1 has 38 digits and still fits DECIMAL(38, 0); a second value of 1 overflows it.
TEST(SparkSumAggregateTest, thresholdBoundary) {
    const auto* func = find_spark_sum(TYPE_DECIMAL128, true);
    ASSERT_NE(nullptr, func);

    auto ctx = make_spark_sum_context(TYPE_DECIMAL128, 38, 0, 38, 0);
    const int128_t max = spark_decimal_pow10(38) - 1;
    const auto fits = run_aggregate_nullable<TYPE_DECIMAL128>(func, ctx.get(), 38, 0, {max});
    ASSERT_FALSE(fits.is_null);
    ASSERT_EQ(max, fits.value);

    const auto overflows = run_aggregate_nullable<TYPE_DECIMAL128>(func, ctx.get(), 38, 0, {max, 1});
    ASSERT_TRUE(overflows.is_null);
}

// An empty group is NULL: Spark's sum over no rows is NULL (StarRocks' non-nullable sum returns 0).
TEST(SparkSumAggregateTest, emptyGroupIsNull) {
    const auto* func = find_spark_sum(TYPE_DECIMAL128, true);
    ASSERT_NE(nullptr, func);

    auto ctx = make_spark_sum_context(TYPE_DECIMAL128, 38, 0, 38, 0);
    auto state = ManagedAggrState::create(ctx.get(), func);
    const auto result = finalize_nullable(ctx.get(), func, state->state());
    ASSERT_TRUE(result.is_null);
}

// An all-NULL group is NULL as well.
TEST(SparkSumAggregateTest, allNullGroupIsNull) {
    const auto* func = find_spark_sum(TYPE_DECIMAL64, true);
    ASSERT_NE(nullptr, func);

    auto ctx = make_spark_sum_context(TYPE_DECIMAL64, 10, 2, 20, 2);
    auto state = ManagedAggrState::create(ctx.get(), func);
    auto data = RunTimeColumnType<TYPE_DECIMAL64>::create(10, 2);
    data->append(123); // placeholder data; all rows are marked NULL below
    data->append(123);
    auto nulls = NullColumn::create();
    nulls->append(1);
    nulls->append(1);
    auto input = NullableColumn::create(std::move(data), std::move(nulls));
    const Column* row_column = input.get();
    func->update_batch_single_state(ctx.get(), 2, &row_column, state->state());

    const auto result = finalize_nullable(ctx.get(), func, state->state());
    ASSERT_TRUE(result.is_null);
}

// The overflow flag is part of the serialized state: a partial stage that overflowed stays NULL after merge.
TEST(SparkSumAggregateTest, serializeMergePreservesOverflowFlag) {
    const auto* func = find_spark_sum(TYPE_DECIMAL128, true);
    ASSERT_NE(nullptr, func);

    auto ctx = make_spark_sum_context(TYPE_DECIMAL128, 38, 0, 38, 0);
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

// The partial stage of an empty input serializes a zero state; the combine stage must still return NULL, which is
// why the serialized format carries the row count (a sum-only state would finalize to 0).
TEST(SparkSumAggregateTest, mergeEmptyPartialIsNull) {
    const auto* func = find_spark_sum(TYPE_DECIMAL128, true);
    ASSERT_NE(nullptr, func);

    auto ctx = make_spark_sum_context(TYPE_DECIMAL128, 38, 0, 38, 0);
    auto partial = ManagedAggrState::create(ctx.get(), func);
    MutableColumnPtr serde_column = BinaryColumn::create();
    func->serialize_to_column(ctx.get(), partial->state(), serde_column.get());

    auto merged = ManagedAggrState::create(ctx.get(), func);
    func->merge(ctx.get(), serde_column.get(), merged->state(), 0);

    const auto result = finalize_nullable(ctx.get(), func, merged->state());
    ASSERT_TRUE(result.is_null);
}

// Two partial states that each fit overflow when merged: the combine stage must return NULL.
TEST(SparkSumAggregateTest, mergeOverflowingPartialsIsNull) {
    const auto* func = find_spark_sum(TYPE_DECIMAL128, true);
    ASSERT_NE(nullptr, func);

    auto ctx = make_spark_sum_context(TYPE_DECIMAL128, 38, 0, 38, 0);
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

// A merge of two partials whose sum still fits stays non-NULL and adds the values.
TEST(SparkSumAggregateTest, mergeFittingPartials) {
    const auto* func = find_spark_sum(TYPE_DECIMAL128, true);
    ASSERT_NE(nullptr, func);

    auto ctx = make_spark_sum_context(TYPE_DECIMAL128, 38, 0, 38, 0);
    const int128_t value = 3 * spark_decimal_pow10(37); // 3e37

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
    ASSERT_FALSE(result.is_null);
    ASSERT_EQ(int128_t(6) * spark_decimal_pow10(37), result.value);
}

// The grouped entry point must give exactly the per-row result for every chunk size: 127/128 stay below the
// stack buffer, 129 is the first row past it, 4096 is the usual chunk, 5000 exceeds both. A NULL in the value
// column takes the row-wise fallback, which must agree as well.
TEST(SparkSumAggregateTest, groupedBatchChunkSizesMatchRowWise) {
    const auto* func = find_spark_integer_sum(true);
    ASSERT_NE(nullptr, func);
    ASSERT_EQ("nullable spark_sum", func->get_name());
    auto ctx = make_spark_integer_sum_context();

    for (size_t size : {size_t(127), size_t(128), size_t(129), size_t(4096), size_t(5000)}) {
        for (bool with_nulls : {false, true}) {
            SCOPED_TRACE(::testing::Message() << "chunk " << size << " with_nulls " << with_nulls);
            const auto row_wise = run_grouped(func, ctx.get(), size, with_nulls, true);
            const auto grouped = run_grouped(func, ctx.get(), size, with_nulls, false);
            ASSERT_EQ(row_wise.size(), grouped.size());
            for (size_t i = 0; i < size; ++i) {
                ASSERT_EQ(row_wise[i], grouped[i]) << "group " << i;
            }
        }
    }
}

// N26 item 4: the grouped path must not allocate a buffer for every chunk. The scratch buffer of a thread may
// grow when a larger chunk arrives than any chunk before it on that thread; after that, repeating the call
// allocates nothing.
//
// Red/green in one binary: with SPARK_TEST_FORCE_HEAP_GROUPED set, the wrapper behaves like the previous
// implementation (a fresh heap buffer per chunk) and the "no growth" assertions below fail; unset, they pass.
TEST(SparkSumAggregateTest, groupedBatchReusesItsStateBuffer) {
    const auto* func = find_spark_integer_sum(true);
    ASSERT_NE(nullptr, func);
    auto ctx = make_spark_integer_sum_context();
    constexpr size_t kSize = 5000;

    GroupedStates states(ctx.get(), func, kSize);
    ColumnPtr values = make_group_values(kSize, false);
    ColumnPtr mode = ColumnHelper::create_const_column<TYPE_TINYINT>(0, kSize);
    const Column* columns[2] = {values.get(), mode.get()};

    // The red run (old per-chunk heap buffer) is selected from the environment, so the same binary produces both.
    spark_grouped_state_force_heap_allocation() = ::getenv("SPARK_TEST_FORCE_HEAP_GROUPED") != nullptr;
    spark_grouped_state_buffer_allocation_count() = 0;
    spark_grouped_state_batch_path_count() = 0;

    // First call: the thread's buffer may still have to grow.
    func->update_batch(ctx.get(), kSize, 0, columns, states.states());
    const int64_t after_first = spark_grouped_state_buffer_allocation_count();
    ASSERT_LE(after_first, 1);

    // Every further call of the same (or a smaller) chunk reuses it.
    for (int i = 0; i < 3; ++i) {
        func->update_batch(ctx.get(), kSize, 0, columns, states.states());
    }
    EXPECT_EQ(after_first, spark_grouped_state_buffer_allocation_count());
    EXPECT_EQ(4, spark_grouped_state_batch_path_count());

    // A chunk that fits the stack buffer never touches the thread buffer.
    spark_grouped_state_buffer_allocation_count() = 0;
    GroupedStates small_states(ctx.get(), func, 256);
    ColumnPtr small_values = make_group_values(256, false);
    ColumnPtr small_mode = ColumnHelper::create_const_column<TYPE_TINYINT>(0, 256);
    const Column* small_columns[2] = {small_values.get(), small_mode.get()};
    func->update_batch(ctx.get(), 256, 0, small_columns, small_states.states());
    EXPECT_EQ(0, spark_grouped_state_buffer_allocation_count());

    // A chunk with a NULL takes the row-wise fallback, not the buffer.
    spark_grouped_state_batch_path_count() = 0;
    GroupedStates null_states(ctx.get(), func, 4096);
    ColumnPtr null_values = make_group_values(4096, true);
    ColumnPtr null_mode = ColumnHelper::create_const_column<TYPE_TINYINT>(0, 4096);
    const Column* null_columns[2] = {null_values.get(), null_mode.get()};
    func->update_batch(ctx.get(), 4096, 0, null_columns, null_states.states());
    EXPECT_EQ(0, spark_grouped_state_batch_path_count());

    // The counter detects the old implementation: a forced heap buffer grows on every call.
    spark_grouped_state_force_heap_allocation() = true;
    const int64_t before = spark_grouped_state_buffer_allocation_count();
    func->update_batch(ctx.get(), kSize, 0, columns, states.states());
    EXPECT_GT(spark_grouped_state_buffer_allocation_count(), before);
    spark_grouped_state_force_heap_allocation() = ::getenv("SPARK_TEST_FORCE_HEAP_GROUPED") != nullptr;
}

} // namespace starrocks
