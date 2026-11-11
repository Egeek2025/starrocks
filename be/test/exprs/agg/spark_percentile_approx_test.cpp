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

#include <bit>
#include <cmath>
#include <limits>
#include <memory>
#include <string>
#include <vector>

#include "column/array_column.h"
#include "column/binary_column.h"
#include "column/const_column.h"
#include "column/nullable_column.h"
#include "column/vectorized_fwd.h"
#include "exprs/agg/aggregate_factory.h"
#include "exprs/agg/base_aggregate_test.h"
#include "exprs/agg/spark_percentile_approx.h"
#include "exprs/function_context.h"
#include "runtime/decimalv3.h"
#include "types/logical_type.h"

namespace starrocks {

namespace {

const AggregateFunction* find_spark_percentile_approx(LogicalType arg_type, LogicalType return_type) {
    return get_aggregate_function("spark_percentile_approx", arg_type, return_type, /*is_null=*/true,
                                  TFunctionBinaryType::BUILTIN, 3);
}

// child -> scalar percentage, no accuracy argument: the context must describe every column the
// aggregate receives, otherwise the nullable wrapper indexes past the caller's column array.
std::unique_ptr<FunctionContext> make_context(LogicalType arg_type, int precision, int scale,
                                              LogicalType return_type) {
    return std::unique_ptr<FunctionContext>(
            FunctionContext::create_test_context({UTRawType{.type = arg_type, .precision = precision, .scale = scale},
                                                  UTRawType{.type = TYPE_DOUBLE}},
                                                 UTRawType{.type = return_type}));
}

// child -> percentage, accuracy
std::unique_ptr<FunctionContext> make_context(LogicalType arg_type, int precision, int scale, LogicalType pct_type,
                                              LogicalType return_type) {
    return std::unique_ptr<FunctionContext>(
            FunctionContext::create_test_context({UTRawType{.type = arg_type, .precision = precision, .scale = scale},
                                                  UTRawType{.type = pct_type},
                                                  UTRawType{.type = TYPE_BIGINT}},
                                                 UTRawType{.type = return_type}));
}

ColumnPtr make_scalar_percentage(double percentage) {
    auto data = DoubleColumn::create();
    data->append(percentage);
    return ConstColumn::create(std::move(data), 1);
}

ColumnPtr make_array_percentage(const std::vector<double>& percentages) {
    // Array elements are nullable in the real vectorized representation.
    auto elements = NullableColumn::create(DoubleColumn::create(), NullColumn::create());
    auto array = ArrayColumn::create(std::move(elements), UInt32Column::create());
    DatumArray values;
    values.reserve(percentages.size());
    for (double percentage : percentages) {
        values.emplace_back(percentage);
    }
    array->append_datum(Datum(values));
    return ConstColumn::create(std::move(array), 1);
}

MutableColumnPtr make_array_result_column() {
    return ArrayColumn::create(NullableColumn::create(Int32Column::create(), NullColumn::create()),
                               UInt32Column::create());
}

ColumnPtr make_accuracy(int64_t accuracy) {
    auto data = Int64Column::create();
    data->append(accuracy);
    return ConstColumn::create(std::move(data), 1);
}

std::vector<ColumnPtr> int_input(const std::vector<int32_t>& values, ColumnPtr percentage, ColumnPtr accuracy) {
    auto data = Int32Column::create();
    for (auto value : values) {
        data->append(value);
    }
    std::vector<ColumnPtr> columns;
    columns.reserve(3);
    columns.emplace_back(std::move(data));
    columns.emplace_back(std::move(percentage));
    if (accuracy != nullptr) {
        columns.emplace_back(std::move(accuracy));
    }
    return columns;
}

// Runs one aggregate over `columns[0]` and returns the (nullable) result column.
ColumnPtr run_aggregate(const AggregateFunction* func, FunctionContext* ctx, const std::vector<ColumnPtr>& columns,
                        MutableColumnPtr result_data) {
    auto state = ManagedAggrState::create(ctx, func);
    std::vector<const Column*> raw_columns;
    raw_columns.reserve(columns.size());
    for (const auto& column : columns) {
        raw_columns.push_back(column.get());
    }
    for (size_t row = 0; row < columns[0]->size(); ++row) {
        func->update(ctx, raw_columns.data(), state->state(), row);
    }
    auto result = NullableColumn::create(std::move(result_data), NullColumn::create());
    func->finalize_to_column(ctx, state->state(), result.get());
    return result;
}

} // namespace

// Spark's documented example: percentile_approx(col, 0.5, 100) over (0, 6, 7, 9, 10) is 7.
TEST(SparkPercentileApproxTest, intScalar) {
    const auto* func = find_spark_percentile_approx(TYPE_INT, TYPE_INT);
    ASSERT_NE(nullptr, func);
    // The nullable wrapper prefixes the nested function's name.
    ASSERT_NE(std::string::npos, func->get_name().find("spark_percentile_approx"));

    auto ctx = make_context(TYPE_INT, 0, 0, TYPE_DOUBLE, TYPE_INT);
    auto result = run_aggregate(func, ctx.get(),
                                int_input({0, 6, 7, 9, 10}, make_scalar_percentage(0.5), make_accuracy(100)),
                                Int32Column::create());
    ASSERT_FALSE(result->is_null(0));
    ASSERT_EQ(7, result->get(0).get_int32());
}

// Without an accuracy argument the relative error is 1/10000.
TEST(SparkPercentileApproxTest, intDefaultAccuracy) {
    const auto* func = find_spark_percentile_approx(TYPE_INT, TYPE_INT);
    ASSERT_NE(nullptr, func);

    auto ctx = make_context(TYPE_INT, 0, 0, TYPE_INT);
    auto result = run_aggregate(func, ctx.get(), int_input({0, 6, 7, 9, 10}, make_scalar_percentage(0.5), nullptr),
                                Int32Column::create());
    ASSERT_FALSE(result->is_null(0));
    ASSERT_EQ(7, result->get(0).get_int32());
}

// accuracy = 1 -> relative error 1.0: every percentile is at or below it and returns the minimum (Spark: 0).
TEST(SparkPercentileApproxTest, accuracyOne) {
    const auto* func = find_spark_percentile_approx(TYPE_INT, TYPE_INT);
    ASSERT_NE(nullptr, func);

    auto ctx = make_context(TYPE_INT, 0, 0, TYPE_DOUBLE, TYPE_INT);
    auto result = run_aggregate(func, ctx.get(),
                                int_input({0, 6, 7, 9, 10}, make_scalar_percentage(0.5), make_accuracy(1)),
                                Int32Column::create());
    ASSERT_FALSE(result->is_null(0));
    ASSERT_EQ(0, result->get(0).get_int32());
}

// (1, 2) at 0.5: the sketch returns the lower sample and the INT result is truncated, so 1 (not 1.5).
TEST(SparkPercentileApproxTest, integralResultIsTruncated) {
    const auto* func = find_spark_percentile_approx(TYPE_INT, TYPE_INT);
    ASSERT_NE(nullptr, func);

    auto ctx = make_context(TYPE_INT, 0, 0, TYPE_DOUBLE, TYPE_INT);
    auto result = run_aggregate(func, ctx.get(),
                                int_input({1, 2}, make_scalar_percentage(0.5), make_accuracy(100)),
                                Int32Column::create());
    ASSERT_FALSE(result->is_null(0));
    ASSERT_EQ(1, result->get(0).get_int32());
}

// Spark's documented array example: array(0.5, 0.4, 0.1) over (0, 1, 2, 10) is [1, 1, 0].
TEST(SparkPercentileApproxTest, arrayPercentages) {
    const auto* func = find_spark_percentile_approx(TYPE_INT, TYPE_ARRAY);
    ASSERT_NE(nullptr, func);

    auto ctx = make_context(TYPE_INT, 0, 0, TYPE_ARRAY, TYPE_ARRAY);
    auto result = run_aggregate(
            func, ctx.get(),
            int_input({0, 1, 2, 10}, make_array_percentage({0.5, 0.4, 0.1}), make_accuracy(100)),
            ArrayColumn::create(NullableColumn::create(Int32Column::create(), NullColumn::create()),
                                UInt32Column::create()));
    ASSERT_FALSE(result->is_null(0));
    auto datum = result->get(0);
    const auto& values = datum.get_array();
    ASSERT_EQ(3, values.size());
    ASSERT_EQ(1, values[0].get_int32());
    ASSERT_EQ(1, values[1].get_int32());
    ASSERT_EQ(0, values[2].get_int32());
}

// An empty percentage array returns NULL even when the group is not empty.
TEST(SparkPercentileApproxTest, emptyPercentageArray) {
    const auto* func = find_spark_percentile_approx(TYPE_INT, TYPE_ARRAY);
    ASSERT_NE(nullptr, func);

    auto ctx = make_context(TYPE_INT, 0, 0, TYPE_ARRAY, TYPE_ARRAY);
    auto result = run_aggregate(func, ctx.get(),
                                int_input({0, 1, 2, 10}, make_array_percentage({}), make_accuracy(100)),
                                make_array_result_column());
    ASSERT_TRUE(result->is_null(0));
}

// An empty group (no rows) is NULL.
TEST(SparkPercentileApproxTest, emptyGroup) {
    const auto* func = find_spark_percentile_approx(TYPE_INT, TYPE_INT);
    ASSERT_NE(nullptr, func);

    auto ctx = make_context(TYPE_INT, 0, 0, TYPE_DOUBLE, TYPE_INT);
    auto result = run_aggregate(func, ctx.get(),
                                int_input({}, make_scalar_percentage(0.5), make_accuracy(100)),
                                Int32Column::create());
    ASSERT_TRUE(result->is_null(0));
}

// DECIMAL input keeps its type: DECIMAL(10, 2) over (1.23, 4.56) at 0.5 is 1.23.
TEST(SparkPercentileApproxTest, decimalInput) {
    const auto* func = find_spark_percentile_approx(TYPE_DECIMAL64, TYPE_DECIMAL64);
    ASSERT_NE(nullptr, func);

    auto ctx = make_context(TYPE_DECIMAL64, 10, 2, TYPE_DOUBLE, TYPE_DECIMAL64);
    auto data = Decimal64Column::create(10, 2);
    data->append(int64_t(123));
    data->append(int64_t(456));
    std::vector<ColumnPtr> columns;
    columns.emplace_back(std::move(data));
    columns.emplace_back(make_scalar_percentage(0.5));
    columns.emplace_back(make_accuracy(100));
    auto result = run_aggregate(func, ctx.get(), columns, Decimal64Column::create(10, 2));
    ASSERT_FALSE(result->is_null(0));
    ASSERT_EQ(123, result->get(0).get_int64());
}

// Spark converts the percentile double back with `Decimal(value)` and then casts it to the argument's
// DECIMAL(p, s). A value that no longer fits `p` digits becomes NULL (Decimal.toPrecision with
// nullOnOverflow), and 99999999999999999 as a double is 1e17, which needs 18 digits in DECIMAL(17, 0).
TEST(SparkPercentileApproxTest, decimalOverflowIsNull) {
    const auto* func = find_spark_percentile_approx(TYPE_DECIMAL128, TYPE_DECIMAL128);
    ASSERT_NE(nullptr, func);

    {
        auto ctx = make_context(TYPE_DECIMAL128, 17, 0, TYPE_DOUBLE, TYPE_DECIMAL128);
        auto data = Decimal128Column::create(17, 0);
        data->append(int128_t(99999999999999999LL));
        std::vector<ColumnPtr> columns;
        columns.emplace_back(std::move(data));
        columns.emplace_back(make_scalar_percentage(0.5));
        columns.emplace_back(make_accuracy(100));
        auto result = run_aggregate(func, ctx.get(), columns, Decimal128Column::create(17, 0));
        ASSERT_TRUE(result->is_null(0));
    }
    {
        // Every digit of DECIMAL(38, 0) is 9; as a double this is 1e38, i.e. 39 digits.
        auto ctx = make_context(TYPE_DECIMAL128, 38, 0, TYPE_DOUBLE, TYPE_DECIMAL128);
        auto data = Decimal128Column::create(38, 0);
        data->append(spark_percentile_pow10(38) - 1);
        std::vector<ColumnPtr> columns;
        columns.emplace_back(std::move(data));
        columns.emplace_back(make_scalar_percentage(0.5));
        columns.emplace_back(make_accuracy(100));
        auto result = run_aggregate(func, ctx.get(), columns, Decimal128Column::create(38, 0));
        ASSERT_TRUE(result->is_null(0));
    }
}

// The largest value that still fits DECIMAL(17, 0) stays a value (only the overflowing ones turn NULL).
TEST(SparkPercentileApproxTest, decimalValueAtTheBoundaryFits) {
    const auto* func = find_spark_percentile_approx(TYPE_DECIMAL128, TYPE_DECIMAL128);
    ASSERT_NE(nullptr, func);

    auto ctx = make_context(TYPE_DECIMAL128, 17, 0, TYPE_DOUBLE, TYPE_DECIMAL128);
    auto data = Decimal128Column::create(17, 0);
    data->append(int128_t(9999999999999998LL));
    std::vector<ColumnPtr> columns;
    columns.emplace_back(std::move(data));
    columns.emplace_back(make_scalar_percentage(0.5));
    columns.emplace_back(make_accuracy(100));
    auto result = run_aggregate(func, ctx.get(), columns, Decimal128Column::create(17, 0));
    ASSERT_FALSE(result->is_null(0));
    ASSERT_EQ(int128_t(9999999999999998LL), result->get(0).get_int128());
}

// Spark writes the DECIMAL array element by element with `Decimal.toPrecision(..., nullOnOverflow)`,
// so an overflowing percentile becomes a NULL element while the other elements keep their values.
TEST(SparkPercentileApproxTest, decimalArrayOverflowIsNullElement) {
    const auto* func = find_spark_percentile_approx(TYPE_DECIMAL128, TYPE_ARRAY);
    ASSERT_NE(nullptr, func);

    auto ctx = make_context(TYPE_DECIMAL128, 17, 0, TYPE_ARRAY, TYPE_ARRAY);
    auto data = Decimal128Column::create(17, 0);
    data->append(int128_t(5));
    data->append(int128_t(99999999999999999LL));
    std::vector<ColumnPtr> columns;
    columns.emplace_back(std::move(data));
    columns.emplace_back(make_array_percentage({0.0, 1.0}));
    columns.emplace_back(make_accuracy(100));
    auto result = run_aggregate(
            func, ctx.get(), columns,
            ArrayColumn::create(NullableColumn::create(Decimal128Column::create(17, 0), NullColumn::create()),
                                UInt32Column::create()));
    ASSERT_FALSE(result->is_null(0));
    auto datum = result->get(0);
    const auto& values = datum.get_array();
    ASSERT_EQ(2, values.size());
    ASSERT_FALSE(values[0].is_null());
    ASSERT_EQ(int128_t(5), values[0].get_int128());
    ASSERT_TRUE(values[1].is_null());
}

// DATE input keeps its type.
TEST(SparkPercentileApproxTest, dateInput) {
    const auto* func = find_spark_percentile_approx(TYPE_DATE, TYPE_DATE);
    ASSERT_NE(nullptr, func);

    auto ctx = make_context(TYPE_DATE, 0, 0, TYPE_DOUBLE, TYPE_DATE);
    auto data = DateColumn::create();
    data->append(DateValue::from_days_since_unix_epoch(0));
    data->append(DateValue::from_days_since_unix_epoch(10));
    std::vector<ColumnPtr> columns;
    columns.emplace_back(std::move(data));
    columns.emplace_back(make_scalar_percentage(0.5));
    columns.emplace_back(make_accuracy(100));
    auto result = run_aggregate(func, ctx.get(), columns, DateColumn::create());
    ASSERT_FALSE(result->is_null(0));
    ASSERT_EQ(0, result->get(0).get_date().to_days_since_unix_epoch());
}

// BIGINT values above 2^53 go through double exactly like Spark: 9007199254740993 becomes 9007199254740992.
TEST(SparkPercentileApproxTest, bigintPrecisionLoss) {
    const auto* func = find_spark_percentile_approx(TYPE_BIGINT, TYPE_BIGINT);
    ASSERT_NE(nullptr, func);

    auto ctx = make_context(TYPE_BIGINT, 0, 0, TYPE_DOUBLE, TYPE_BIGINT);
    auto data = Int64Column::create();
    data->append(int64_t(9007199254740993LL));
    std::vector<ColumnPtr> columns;
    columns.emplace_back(std::move(data));
    columns.emplace_back(make_scalar_percentage(0.5));
    columns.emplace_back(make_accuracy(100));
    auto result = run_aggregate(func, ctx.get(), columns, Int64Column::create());
    ASSERT_FALSE(result->is_null(0));
    ASSERT_EQ(9007199254740992LL, result->get(0).get_int64());
}

// A partial state serialized by one node and merged into another produces the same answer as a single
// pass over all the values.
TEST(SparkPercentileApproxTest, mergePartialStates) {
    const auto* func = find_spark_percentile_approx(TYPE_INT, TYPE_INT);
    ASSERT_NE(nullptr, func);
    auto ctx = make_context(TYPE_INT, 0, 0, TYPE_DOUBLE, TYPE_INT);

    auto first = ManagedAggrState::create(ctx.get(), func);
    auto first_columns = int_input({0, 6, 7}, make_scalar_percentage(0.5), make_accuracy(100));
    std::vector<const Column*> raw_first;
    for (const auto& column : first_columns) {
        raw_first.push_back(column.get());
    }
    for (size_t row = 0; row < first_columns[0]->size(); ++row) {
        func->update(ctx.get(), raw_first.data(), first->state(), row);
    }

    auto serialized = BinaryColumn::create();
    func->serialize_to_column(ctx.get(), first->state(), serialized.get());

    auto second = ManagedAggrState::create(ctx.get(), func);
    auto second_columns = int_input({9, 10}, make_scalar_percentage(0.5), make_accuracy(100));
    std::vector<const Column*> raw_second;
    for (const auto& column : second_columns) {
        raw_second.push_back(column.get());
    }
    for (size_t row = 0; row < second_columns[0]->size(); ++row) {
        func->update(ctx.get(), raw_second.data(), second->state(), row);
    }
    func->merge(ctx.get(), serialized.get(), second->state(), 0);

    auto result = NullableColumn::create(Int32Column::create(), NullColumn::create());
    func->finalize_to_column(ctx.get(), second->state(), result.get());
    ASSERT_FALSE(result->is_null(0));
    ASSERT_EQ(7, result->get(0).get_int32());
}

// Streaming/partial aggregation: the percentages and the accuracy are not part of the input chunk, so
// they must be read from the context's constant columns and carried inside the serialized state.
TEST(SparkPercentileApproxTest, convertToSerializeFormat) {
    const auto* func = find_spark_percentile_approx(TYPE_INT, TYPE_INT);
    ASSERT_NE(nullptr, func);
    auto ctx = make_context(TYPE_INT, 0, 0, TYPE_DOUBLE, TYPE_INT);
    Columns constant_columns;
    constant_columns.emplace_back(nullptr);
    constant_columns.emplace_back(make_scalar_percentage(0.5));
    constant_columns.emplace_back(make_accuracy(100));
    ctx->set_constant_columns(std::move(constant_columns));

    auto input = Int32Column::create();
    for (int32_t value : {0, 6, 7, 9, 10}) {
        input->append(value);
    }
    Columns src;
    src.emplace_back(std::move(input));
    MutableColumnPtr dst = NullableColumn::create(BinaryColumn::create(), NullColumn::create());
    func->convert_to_serialize_format(ctx.get(), src, src[0]->size(), dst);

    auto state = ManagedAggrState::create(ctx.get(), func);
    auto* dst_nullable = down_cast<NullableColumn*>(dst.get());
    for (size_t row = 0; row < src[0]->size(); ++row) {
        func->merge(ctx.get(), dst_nullable->data_column_raw_ptr(), state->state(), row);
    }
    auto result = NullableColumn::create(Int32Column::create(), NullColumn::create());
    func->finalize_to_column(ctx.get(), state->state(), result.get());
    ASSERT_FALSE(result->is_null(0));
    ASSERT_EQ(7, result->get(0).get_int32());
}

// The digest itself: the compressed summary of (0, 6, 7, 9, 10) query returns Spark's answers for all
// three percentiles, including both boundaries.
TEST(SparkPercentileApproxTest, digestBoundaries) {
    SparkQuantileSummaries digest;
    for (double value : {0.0, 6.0, 7.0, 9.0, 10.0}) {
        digest.insert(value);
    }
    digest.compress();
    std::vector<double> result;
    ASSERT_TRUE(digest.query({0.0, 0.5, 1.0}, &result));
    ASSERT_EQ(0.0, result[0]);
    ASSERT_EQ(7.0, result[1]);
    ASSERT_EQ(10.0, result[2]);
}

TEST(SparkPercentileApproxTest, javaDoubleOrdering) {
    ASSERT_LT(spark_java_double_compare(-0.0, 0.0), 0);
    ASSERT_EQ(0, spark_java_double_compare(std::nan(""), std::nan("")));
    ASSERT_GT(spark_java_double_compare(std::nan(""), std::numeric_limits<double>::infinity()), 0);
    ASSERT_LT(spark_java_double_compare(1.0, 2.0), 0);
}

// Spark's QuantileSummaries.merge returns `other.shallowCopy` when the receiver is empty, so the
// receiver adopts the other side's relativeError, compressThreshold and samples.
TEST(SparkPercentileApproxTest, mergeEmptySelfAdoptsOtherSettings) {
    SparkQuantileSummaries other(10000, 0.01);
    for (double value : {1.0, 2.0, 3.0}) {
        other.insert(value);
    }
    other.compress();

    SparkQuantileSummaries self(100, 0.001);
    self.merge(other);

    EXPECT_DOUBLE_EQ(0.01, self.relative_error());
    EXPECT_EQ(10000, self.compress_threshold());
    EXPECT_EQ(3, self.count());
    std::vector<double> result;
    ASSERT_TRUE(self.query({0.5}, &result));
    EXPECT_EQ(2.0, result[0]);
}

// Merging an empty other is Spark's `this.shallowCopy`: no field of the receiver changes.
TEST(SparkPercentileApproxTest, mergeEmptyOtherKeepsSelfSettings) {
    SparkQuantileSummaries empty(10000, 0.01);
    empty.compress();

    SparkQuantileSummaries self(100, 0.001);
    for (double value : {1.0, 2.0, 3.0}) {
        self.insert(value);
    }
    self.merge(empty);

    EXPECT_DOUBLE_EQ(0.001, self.relative_error());
    EXPECT_EQ(100, self.compress_threshold());
    EXPECT_EQ(3, self.count());
}

// The digest buffers must be reported to the aggregation memory tracker, like the native
// percentile_approx state; otherwise a high-cardinality GROUP BY undercounts its memory.
TEST(SparkPercentileApproxTest, reportsMemoryUsage) {
    const auto* func = find_spark_percentile_approx(TYPE_INT, TYPE_INT);
    ASSERT_NE(nullptr, func);

    auto ctx = make_context(TYPE_INT, 0, 0, TYPE_DOUBLE, TYPE_INT);
    auto state = ManagedAggrState::create(ctx.get(), func);
    EXPECT_EQ(0, ctx->mem_usage());

    auto columns = int_input({1, 2, 3, 4, 5}, make_scalar_percentage(0.5), make_accuracy(100));
    std::vector<const Column*> raw_columns;
    for (const auto& column : columns) {
        raw_columns.push_back(column.get());
    }
    for (size_t row = 0; row < columns[0]->size(); ++row) {
        func->update(ctx.get(), raw_columns.data(), state->state(), row);
    }
    EXPECT_GT(ctx->mem_usage(), 0);
}

// Spark's `Decimal(double)`: the double is re-read from the shortest decimal form that round-trips
// and rounded HALF_UP, then the cast to the declared DECIMAL(p, s) turns an overflow into NULL. The
// expected values are the Java 17 results for the same inputs (Java 17 and the shortest form agree at
// these magnitudes; they differ only above 2^53, which is documented as an accepted difference).
TEST(SparkPercentileApproxTest, decimalConversionMatchesSpark) {
    int128_t unscaled = 0;
    EXPECT_TRUE(spark_percentile_decimal_from_double(1e-7, 38, 38, &unscaled));
    EXPECT_EQ(spark_percentile_pow10(31), unscaled);
    // 2.675 is 2.6749999999999998223... in binary, but Spark reads it back from the string form.
    EXPECT_TRUE(spark_percentile_decimal_from_double(2.675, 10, 2, &unscaled));
    EXPECT_EQ(int128_t(268), unscaled);
    EXPECT_TRUE(spark_percentile_decimal_from_double(1.005, 10, 2, &unscaled));
    EXPECT_EQ(int128_t(101), unscaled);
    EXPECT_TRUE(spark_percentile_decimal_from_double(123456789.123456789, 18, 6, &unscaled));
    EXPECT_EQ(int128_t(123456789123457LL), unscaled);
    EXPECT_TRUE(spark_percentile_decimal_from_double(-0.0, 10, 2, &unscaled));
    EXPECT_EQ(int128_t(0), unscaled);
    EXPECT_TRUE(spark_percentile_decimal_from_double(1e21, 38, 0, &unscaled));
    EXPECT_EQ(spark_percentile_pow10(21), unscaled);
    EXPECT_TRUE(spark_percentile_decimal_from_double(5e-324, 38, 38, &unscaled));
    EXPECT_EQ(int128_t(0), unscaled);
    EXPECT_TRUE(spark_percentile_decimal_from_double(9999999999999998.0, 17, 0, &unscaled));
    EXPECT_EQ(int128_t(9999999999999998LL), unscaled);
    EXPECT_FALSE(spark_percentile_decimal_from_double(1e17, 17, 0, &unscaled));
    EXPECT_FALSE(spark_percentile_decimal_from_double(1e38, 38, 0, &unscaled));
    EXPECT_FALSE(spark_percentile_decimal_from_double(-1e38, 38, 0, &unscaled));
}

// Builds an int128 from a digit string: literals beyond 2^64 wrap in the parser.
inline int128_t digits_to_int128(const char* digits) {
    int128_t value = 0;
    for (; *digits != '\0'; ++digits) {
        value = value * 10 + (*digits - '0');
    }
    return value;
}

// Java 17: new BigDecimal(s).doubleValue() (drafts/be/bd.jsh). The two step division used to give ...583 and
// ...c0f, one ulp off.
TEST(SparkPercentileApproxTest, decimalToDoubleIsCorrectlyRounded) {
    int128_t a = 0;
    for (char c : std::string("18267439364153446539329363937500726731")) {
        a = a * 10 + (c - '0');
    }
    EXPECT_EQ(0x427a9526c659f584ULL, std::bit_cast<uint64_t>(spark_percentile_decimal_to_double(a, 25)));
    EXPECT_EQ(0x43a718d7fc4b8c10ULL,
              std::bit_cast<uint64_t>(spark_percentile_decimal_to_double(digits_to_int128("83215877045629947615"), 2)));
    EXPECT_EQ(0xc3a718d7fc4b8c10ULL,
              std::bit_cast<uint64_t>(spark_percentile_decimal_to_double(-digits_to_int128("83215877045629947615"), 2)));
    // the exact fast path
    EXPECT_EQ(0x40c81cd6c8b43958ULL, std::bit_cast<uint64_t>(spark_percentile_decimal_to_double(12345678, 3)));
    EXPECT_EQ(0x380b38fb9daa78e4ULL, std::bit_cast<uint64_t>(spark_percentile_decimal_to_double(1, 38)));
}

// End to end: Spark 3.5.2 percentile_approx over one row (drafts/be/sp1.out). Needs N-I4 and N-S6 together.
TEST(SparkPercentileApproxTest, decimalPercentileMatchesSpark) {
    const auto* func = find_spark_percentile_approx(TYPE_DECIMAL128, TYPE_DECIMAL128);
    ASSERT_NE(nullptr, func);
    struct Case {
        int precision;
        int scale;
        const char* input;
        const char* expected;
    };
    const Case cases[] = {
            {38, 25, "1826743936415.3446539329363937500726731", "1826743936415.3447000000000000000000000"},
            {20, 2, "832158770456299476.15", "832158770456299520.00"},
            {38, 0, "2707772172257312768", "2707772172257312800"},
    };
    for (const auto& c : cases) {
        auto ctx = make_context(TYPE_DECIMAL128, c.precision, c.scale, TYPE_DOUBLE, TYPE_DECIMAL128);
        auto data = Decimal128Column::create(c.precision, c.scale);
        int128_t unscaled = 0;
        ASSERT_FALSE(DecimalV3Cast::from_string<int128_t>(&unscaled, c.precision, c.scale, c.input, strlen(c.input)));
        data->append(unscaled);
        std::vector<ColumnPtr> columns;
        columns.emplace_back(std::move(data));
        columns.emplace_back(make_scalar_percentage(0.5));
        columns.emplace_back(make_accuracy(10000));
        auto result = run_aggregate(func, ctx.get(), columns, Decimal128Column::create(c.precision, c.scale));
        ASSERT_FALSE(result->is_null(0)) << c.input;
        EXPECT_EQ(std::string(c.expected),
                  DecimalV3Cast::to_string<int128_t>(result->get(0).get_int128(), c.precision, c.scale))
                << c.input;
    }
}

// Streaming pre-aggregation sends one single-value state per row. Merging them has to build the same summary as
// updating with the rows directly: the serialized states are byte for byte equal. accuracy 10 makes the summary
// compress (non-zero deltas), where merging one-value summaries used to give a different digest.
TEST(SparkPercentileApproxTest, streamingRowsMergeLikeUpdates) {
    const auto* func = find_spark_percentile_approx(TYPE_INT, TYPE_INT);
    ASSERT_NE(nullptr, func);
    auto ctx = make_context(TYPE_INT, 0, 0, TYPE_DOUBLE, TYPE_INT);
    Columns constant_columns;
    constant_columns.emplace_back(nullptr);
    constant_columns.emplace_back(make_scalar_percentage(0.5));
    constant_columns.emplace_back(make_accuracy(10));
    ctx->set_constant_columns(std::move(constant_columns));

    std::vector<int32_t> values;
    for (int32_t i = 0; i < 200; ++i) {
        values.push_back((i * 37) % 200);
    }

    // direct updates
    auto updated = ManagedAggrState::create(ctx.get(), func);
    auto columns = int_input(values, make_scalar_percentage(0.5), make_accuracy(10));
    std::vector<const Column*> raw_columns;
    for (const auto& column : columns) {
        raw_columns.push_back(column.get());
    }
    for (size_t row = 0; row < values.size(); ++row) {
        func->update(ctx.get(), raw_columns.data(), updated->state(), row);
    }

    // streaming rows merged one by one
    Columns src;
    src.emplace_back(columns[0]);
    MutableColumnPtr streamed = NullableColumn::create(BinaryColumn::create(), NullColumn::create());
    func->convert_to_serialize_format(ctx.get(), src, values.size(), streamed);
    auto merged = ManagedAggrState::create(ctx.get(), func);
    auto* streamed_nullable = down_cast<NullableColumn*>(streamed.get());
    for (size_t row = 0; row < values.size(); ++row) {
        func->merge(ctx.get(), streamed_nullable->data_column_raw_ptr(), merged->state(), row);
    }

    auto updated_bytes = BinaryColumn::create();
    func->serialize_to_column(ctx.get(), updated->state(), updated_bytes.get());
    auto merged_bytes = BinaryColumn::create();
    func->serialize_to_column(ctx.get(), merged->state(), merged_bytes.get());
    EXPECT_EQ(updated_bytes->get_slice(0).to_string(), merged_bytes->get_slice(0).to_string());

    // and the single-value row itself is the light format: 4 + 8 (percentage) + 4 + 8 + 8 bytes
    EXPECT_EQ(32u, streamed_nullable->data_column()->get(0).get_slice().size);
}
TEST(SparkPercentileApproxTest, decimalConversionFollowsDigitMode) {
    int128_t unscaled = 0;
    EXPECT_TRUE(spark_percentile_decimal_from_double(2707772172257312768.0, 38, 0, &unscaled, DigitMode::JDK17));
    EXPECT_EQ(int128_t(2707772172257312800LL), unscaled);
    EXPECT_TRUE(spark_percentile_decimal_from_double(2707772172257312768.0, 38, 0, &unscaled, DigitMode::SHORTEST));
    EXPECT_EQ(int128_t(2707772172257313000LL), unscaled);
    EXPECT_TRUE(spark_percentile_decimal_from_double(std::bit_cast<double>(0x43a718d7fc4b8c10ULL), 20, 2, &unscaled,
                                                     DigitMode::JDK17));
    EXPECT_EQ(digits_to_int128("83215877045629952000"), unscaled); // 832158770456299520.00
    // 18 printed digits rounding at the 18th place: 6.0E-19 at scale 18 is 0.6e-18 -> 1e-18 (HALF_UP)
    EXPECT_TRUE(spark_percentile_decimal_from_double(6.0E-19, 38, 18, &unscaled, DigitMode::JDK17));
    EXPECT_EQ(int128_t(1), unscaled);
    EXPECT_TRUE(spark_percentile_decimal_from_double(4.9E-19, 38, 18, &unscaled, DigitMode::JDK17));
    EXPECT_EQ(int128_t(0), unscaled);
}

} // namespace starrocks
