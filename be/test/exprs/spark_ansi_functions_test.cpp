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

#include <cmath>
#include <cstdint>
#include <cstring>
#include <limits>
#include <memory>
#include <optional>
#include <string>
#include <utility>
#include <vector>

#include "column/column_builder.h"
#include "column/column_helper.h"
#include "column/const_column.h"
#include "column/nullable_column.h"
#include "exprs/agg/aggregate_factory.h"
#include "exprs/agg/base_aggregate_test.h"
#include "exprs/agg/spark_avg.h"
#include "exprs/agg/spark_integer_sum.h"
#include "exprs/function_context.h"
#include "exprs/math_functions.h"
#include "exprs/spark_date_functions.h"
#include "exprs/spark_errors.h"
#include "exprs/spark_math_functions.h"
#include "exprs/spark_rounding.h"
#include "exprs/spark_string_functions.h"
#include "runtime/decimalv3.h"
#include "runtime/types.h"
#include "types/date_value.h"
#include "types/int256.h"
#include "types/timestamp_value.h"
#include "util/decimal_types.h"
#include "util/java_double_to_string.h"

namespace starrocks {

namespace {

using SparkFn = StatusOr<ColumnPtr> (*)(FunctionContext*, const Columns&);

FunctionContext::TypeDesc type_of(LogicalType type, int precision = 0, int scale = 0) {
    FunctionContext::TypeDesc desc = TypeDescriptor::from_logical_type(type);
    if (precision > 0) {
        desc.precision = precision;
        desc.scale = scale;
    }
    return desc;
}

ColumnPtr mode_column(SparkEvalMode mode, size_t size = 1) {
    return ColumnHelper::create_const_column<TYPE_TINYINT>(static_cast<int8_t>(mode), size);
}

template <LogicalType Type>
ColumnPtr column_of(const std::vector<std::optional<RunTimeCppType<Type>>>& values) {
    ColumnBuilder<Type> builder(static_cast<int32_t>(values.size()));
    for (const auto& value : values) {
        if (value.has_value()) {
            builder.append(*value);
        } else {
            builder.append_null();
        }
    }
    return builder.build(false);
}

ColumnPtr binary_column(const std::vector<std::optional<std::string>>& values) {
    ColumnBuilder<TYPE_VARCHAR> builder(static_cast<int32_t>(values.size()));
    for (const auto& value : values) {
        if (value.has_value()) {
            builder.append(Slice(*value));
        } else {
            builder.append_null();
        }
    }
    return builder.build(false);
}

ColumnPtr decimal_column(int precision, int scale, const std::vector<std::optional<int128_t>>& values) {
    ColumnBuilder<TYPE_DECIMAL128> builder(static_cast<int32_t>(values.size()), precision, scale);
    for (const auto& value : values) {
        if (value.has_value()) {
            builder.append(*value);
        } else {
            builder.append_null();
        }
    }
    return builder.build(false);
}

// A non-constant decimal column of any family with its own precision and scale (a plain decimal_column is
// DECIMAL128 only).
template <LogicalType Type>
ColumnPtr decimal_column_of(int precision, int scale,
                            const std::vector<std::optional<RunTimeCppType<Type>>>& values) {
    ColumnBuilder<Type> builder(static_cast<int32_t>(values.size()), precision, scale);
    for (const auto& value : values) {
        if (value.has_value()) {
            builder.append(*value);
        } else {
            builder.append_null();
        }
    }
    return builder.build(false);
}

struct CallResult {
    Status status;
    ColumnPtr column;
};

CallResult call(SparkFn fn, std::vector<FunctionContext::TypeDesc> arg_types,
                const FunctionContext::TypeDesc& return_type, Columns columns) {
    std::unique_ptr<FunctionContext> ctx(FunctionContext::create_test_context(std::move(arg_types), return_type));
    Columns constants(columns.size());
    for (size_t i = 0; i < columns.size(); ++i) {
        if (columns[i] != nullptr && columns[i]->is_constant()) {
            constants[i] = columns[i];
        }
    }
    ctx->set_constant_columns(std::move(constants));
    auto result = fn(ctx.get(), columns);
    if (!result.ok()) {
        return CallResult{result.status(), nullptr};
    }
    return CallResult{Status::OK(), result.value()};
}

void expect_error(const CallResult& result, const std::string& error_class) {
    ASSERT_FALSE(result.status.ok()) << "expected [" << error_class << "] but the call succeeded";
    const std::string message(result.status.message());
    EXPECT_EQ(0u, message.find("[" + error_class + "]")) << message;
}

template <typename T>
void expect_row(const CallResult& result, size_t row, const std::optional<T>& expected) {
    ASSERT_TRUE(result.status.ok()) << result.status.message();
    ASSERT_NE(nullptr, result.column);
    ASSERT_LT(row, result.column->size());
    if (!expected.has_value()) {
        EXPECT_TRUE(result.column->is_null(row)) << "row " << row;
        return;
    }
    ASSERT_FALSE(result.column->is_null(row)) << "row " << row;
    EXPECT_EQ(*expected, result.column->get(row).get<T>()) << "row " << row;
}

void expect_double_row(const CallResult& result, size_t row, std::optional<double> expected) {
    ASSERT_TRUE(result.status.ok()) << result.status.message();
    if (!expected.has_value()) {
        EXPECT_TRUE(result.column->is_null(row)) << "row " << row;
        return;
    }
    ASSERT_FALSE(result.column->is_null(row)) << "row " << row;
    if (std::isnan(*expected)) {
        EXPECT_TRUE(std::isnan(result.column->get(row).get<double>())) << "row " << row;
    } else {
        EXPECT_DOUBLE_EQ(*expected, result.column->get(row).get<double>()) << "row " << row;
    }
}

void expect_string_row(const CallResult& result, size_t row, const std::optional<std::string>& expected) {
    ASSERT_TRUE(result.status.ok()) << result.status.message();
    if (!expected.has_value()) {
        EXPECT_TRUE(result.column->is_null(row)) << "row " << row;
        return;
    }
    ASSERT_FALSE(result.column->is_null(row)) << "row " << row;
    EXPECT_EQ(*expected, result.column->get(row).get_slice().to_string()) << "row " << row;
}

void expect_date_row(const CallResult& result, size_t row, std::optional<DateValue> expected) {
    ASSERT_TRUE(result.status.ok()) << result.status.message();
    if (!expected.has_value()) {
        EXPECT_TRUE(result.column->is_null(row)) << "row " << row;
        return;
    }
    ASSERT_FALSE(result.column->is_null(row)) << "row " << row;
    EXPECT_EQ(*expected, result.column->get(row).get<DateValue>()) << "row " << row;
}

void expect_timestamp_row(const CallResult& result, size_t row, std::optional<TimestampValue> expected) {
    ASSERT_TRUE(result.status.ok()) << result.status.message();
    if (!expected.has_value()) {
        EXPECT_TRUE(result.column->is_null(row)) << "row " << row;
        return;
    }
    ASSERT_FALSE(result.column->is_null(row)) << "row " << row;
    EXPECT_EQ(*expected, result.column->get(row).get<TimestampValue>()) << "row " << row;
}

template <LogicalType Type>
CallResult call_binary_arithmetic(SparkFn fn, const std::vector<std::optional<RunTimeCppType<Type>>>& left,
                                  const std::vector<std::optional<RunTimeCppType<Type>>>& right,
                                  SparkEvalMode mode) {
    const size_t rows = left.size();
    return call(fn, {type_of(Type), type_of(Type), type_of(TYPE_TINYINT)}, type_of(Type),
                {column_of<Type>(left), column_of<Type>(right), mode_column(mode, rows)});
}

constexpr int64_t kInt64Max = std::numeric_limits<int64_t>::max();
constexpr int64_t kInt64Min = std::numeric_limits<int64_t>::min();
constexpr int32_t kInt32Max = std::numeric_limits<int32_t>::max();
constexpr int32_t kInt32Min = std::numeric_limits<int32_t>::min();

} // namespace

// ---- integer + - * ----

TEST(SparkAnsiArithmeticTest, addLegacyWraps) {
    auto result = call_binary_arithmetic<TYPE_INT>(SparkMathFunctions::spark_add<TYPE_INT>,
                                                   {kInt32Max, kInt32Min, 1, std::nullopt}, {1, -1, 2, 5},
                                                   SparkEvalMode::LEGACY);
    expect_row<int32_t>(result, 0, kInt32Min);
    expect_row<int32_t>(result, 1, kInt32Max);
    expect_row<int32_t>(result, 2, 3);
    expect_row<int32_t>(result, 3, std::nullopt);
}

TEST(SparkAnsiArithmeticTest, addAnsiRaises) {
    auto result = call_binary_arithmetic<TYPE_INT>(SparkMathFunctions::spark_add<TYPE_INT>, {kInt32Max}, {1},
                                                   SparkEvalMode::ANSI);
    expect_error(result, "ARITHMETIC_OVERFLOW");
    // A non-overflowing row keeps the value in ANSI mode too.
    auto ok = call_binary_arithmetic<TYPE_INT>(SparkMathFunctions::spark_add<TYPE_INT>, {1, 2}, {2, 3},
                                               SparkEvalMode::ANSI);
    expect_row<int32_t>(ok, 0, 3);
    expect_row<int32_t>(ok, 1, 5);
}

TEST(SparkAnsiArithmeticTest, addTryReturnsNull) {
    auto result = call_binary_arithmetic<TYPE_INT>(SparkMathFunctions::spark_add<TYPE_INT>, {kInt32Max, 1}, {1, 1},
                                                   SparkEvalMode::TRY);
    expect_row<int32_t>(result, 0, std::nullopt);
    expect_row<int32_t>(result, 1, 2);
}

TEST(SparkAnsiArithmeticTest, addNarrowTypesUseBinaryArithmeticOverflow) {
    auto tiny = call_binary_arithmetic<TYPE_TINYINT>(SparkMathFunctions::spark_add<TYPE_TINYINT>, {127}, {1},
                                                     SparkEvalMode::ANSI);
    expect_error(tiny, "BINARY_ARITHMETIC_OVERFLOW");
    auto small_legacy = call_binary_arithmetic<TYPE_SMALLINT>(SparkMathFunctions::spark_add<TYPE_SMALLINT>, {32767},
                                                              {1}, SparkEvalMode::LEGACY);
    expect_row<int16_t>(small_legacy, 0, static_cast<int16_t>(-32768));
}

TEST(SparkAnsiArithmeticTest, subtractLegacyAndAnsi) {
    auto legacy = call_binary_arithmetic<TYPE_INT>(SparkMathFunctions::spark_subtract<TYPE_INT>, {kInt32Min}, {1},
                                                   SparkEvalMode::LEGACY);
    expect_row<int32_t>(legacy, 0, kInt32Max);
    auto ansi = call_binary_arithmetic<TYPE_INT>(SparkMathFunctions::spark_subtract<TYPE_INT>, {kInt32Min}, {1},
                                                 SparkEvalMode::ANSI);
    expect_error(ansi, "ARITHMETIC_OVERFLOW");
    auto try_result = call_binary_arithmetic<TYPE_INT>(SparkMathFunctions::spark_subtract<TYPE_INT>, {kInt32Min}, {1},
                                                       SparkEvalMode::TRY);
    expect_row<int32_t>(try_result, 0, std::nullopt);
}

TEST(SparkAnsiArithmeticTest, multiplyLegacyAndAnsi) {
    auto legacy = call_binary_arithmetic<TYPE_INT>(SparkMathFunctions::spark_multiply<TYPE_INT>, {kInt32Max}, {2},
                                                   SparkEvalMode::LEGACY);
    expect_row<int32_t>(legacy, 0, -2);
    auto ansi = call_binary_arithmetic<TYPE_INT>(SparkMathFunctions::spark_multiply<TYPE_INT>, {kInt32Max}, {2},
                                                 SparkEvalMode::ANSI);
    expect_error(ansi, "ARITHMETIC_OVERFLOW");
    auto big = call_binary_arithmetic<TYPE_BIGINT>(SparkMathFunctions::spark_multiply<TYPE_BIGINT>, {kInt64Max}, {2},
                                                   SparkEvalMode::LEGACY);
    expect_row<int64_t>(big, 0, -2);
}

TEST(SparkAnsiArithmeticTest, negateAndAbs) {
    auto negate_legacy = call(SparkMathFunctions::spark_negate<TYPE_INT>,
                              {type_of(TYPE_INT), type_of(TYPE_TINYINT)}, type_of(TYPE_INT),
                              {column_of<TYPE_INT>({kInt32Min, 5}), mode_column(SparkEvalMode::LEGACY)});
    expect_row<int32_t>(negate_legacy, 0, kInt32Min);
    expect_row<int32_t>(negate_legacy, 1, -5);
    auto negate_ansi = call(SparkMathFunctions::spark_negate<TYPE_INT>,
                            {type_of(TYPE_INT), type_of(TYPE_TINYINT)}, type_of(TYPE_INT),
                            {column_of<TYPE_INT>({kInt32Min}), mode_column(SparkEvalMode::ANSI)});
    expect_error(negate_ansi, "ARITHMETIC_OVERFLOW");
    auto negate_try = call(SparkMathFunctions::spark_negate<TYPE_INT>,
                           {type_of(TYPE_INT), type_of(TYPE_TINYINT)}, type_of(TYPE_INT),
                           {column_of<TYPE_INT>({kInt32Min}), mode_column(SparkEvalMode::TRY)});
    expect_row<int32_t>(negate_try, 0, std::nullopt);

    auto abs_legacy = call(SparkMathFunctions::spark_abs<TYPE_INT>, {type_of(TYPE_INT), type_of(TYPE_TINYINT)},
                           type_of(TYPE_INT),
                           {column_of<TYPE_INT>({kInt32Min, -7}), mode_column(SparkEvalMode::LEGACY)});
    expect_row<int32_t>(abs_legacy, 0, kInt32Min);
    expect_row<int32_t>(abs_legacy, 1, 7);
    auto abs_ansi = call(SparkMathFunctions::spark_abs<TYPE_INT>, {type_of(TYPE_INT), type_of(TYPE_TINYINT)},
                         type_of(TYPE_INT), {column_of<TYPE_INT>({kInt32Min}), mode_column(SparkEvalMode::ANSI)});
    expect_error(abs_ansi, "ARITHMETIC_OVERFLOW");
    auto abs_try = call(SparkMathFunctions::spark_abs<TYPE_INT>, {type_of(TYPE_INT), type_of(TYPE_TINYINT)},
                        type_of(TYPE_INT), {column_of<TYPE_INT>({kInt32Min}), mode_column(SparkEvalMode::TRY)});
    expect_row<int32_t>(abs_try, 0, std::nullopt);
}

// ---- divide / int divide / remainder ----

TEST(SparkAnsiArithmeticTest, doubleDivideByZero) {
    const auto arg_types = std::vector<FunctionContext::TypeDesc>{type_of(TYPE_DOUBLE), type_of(TYPE_DOUBLE),
                                                                  type_of(TYPE_TINYINT)};
    auto legacy = call(SparkMathFunctions::spark_divide, arg_types, type_of(TYPE_DOUBLE),
                       {column_of<TYPE_DOUBLE>({1.0, 1.0, 1.0, std::nullopt, 1.0}),
                        column_of<TYPE_DOUBLE>({0.0, -0.0, 2.0, 2.0, 2.0}), mode_column(SparkEvalMode::LEGACY, 5)});
    expect_double_row(legacy, 0, std::nullopt);
    expect_double_row(legacy, 1, std::nullopt);
    expect_double_row(legacy, 2, 0.5);
    expect_double_row(legacy, 3, std::nullopt);
    expect_double_row(legacy, 4, 0.5);
    auto ansi = call(SparkMathFunctions::spark_divide, arg_types, type_of(TYPE_DOUBLE),
                     {column_of<TYPE_DOUBLE>({1.0}), column_of<TYPE_DOUBLE>({0.0}),
                      mode_column(SparkEvalMode::ANSI)});
    expect_error(ansi, "DIVIDE_BY_ZERO");
    auto try_result = call(SparkMathFunctions::spark_divide, arg_types, type_of(TYPE_DOUBLE),
                           {column_of<TYPE_DOUBLE>({1.0}), column_of<TYPE_DOUBLE>({0.0}),
                            mode_column(SparkEvalMode::TRY)});
    expect_double_row(try_result, 0, std::nullopt);
}

TEST(SparkAnsiArithmeticTest, intDivide) {
    const auto arg_types = std::vector<FunctionContext::TypeDesc>{type_of(TYPE_BIGINT), type_of(TYPE_BIGINT),
                                                                  type_of(TYPE_TINYINT)};
    auto legacy = call(SparkMathFunctions::spark_int_divide, arg_types, type_of(TYPE_BIGINT),
                       {column_of<TYPE_BIGINT>({7, -7, 1, kInt64Min, std::nullopt}),
                        column_of<TYPE_BIGINT>({2, 2, 0, -1, 2}), mode_column(SparkEvalMode::LEGACY, 5)});
    expect_row<int64_t>(legacy, 0, 3);
    expect_row<int64_t>(legacy, 1, -3);
    expect_row<int64_t>(legacy, 2, std::nullopt);
    expect_row<int64_t>(legacy, 3, kInt64Min);
    expect_row<int64_t>(legacy, 4, std::nullopt);
    auto ansi_zero = call(SparkMathFunctions::spark_int_divide, arg_types, type_of(TYPE_BIGINT),
                          {column_of<TYPE_BIGINT>({1}), column_of<TYPE_BIGINT>({0}),
                           mode_column(SparkEvalMode::ANSI)});
    expect_error(ansi_zero, "DIVIDE_BY_ZERO");
    auto ansi_min = call(SparkMathFunctions::spark_int_divide, arg_types, type_of(TYPE_BIGINT),
                         {column_of<TYPE_BIGINT>({kInt64Min}), column_of<TYPE_BIGINT>({-1}),
                          mode_column(SparkEvalMode::ANSI)});
    expect_error(ansi_min, "ARITHMETIC_OVERFLOW");
    auto try_result = call(SparkMathFunctions::spark_int_divide, arg_types, type_of(TYPE_BIGINT),
                           {column_of<TYPE_BIGINT>({kInt64Min}), column_of<TYPE_BIGINT>({-1}),
                            mode_column(SparkEvalMode::TRY)});
    expect_row<int64_t>(try_result, 0, std::nullopt);
}

// The batch path (int_divide_batch): a literal divisor is loop-invariant, a nullable dividend keeps its NULL
// bitmap, and MIN / -1 as well as / 0 are decided per row.
TEST(SparkAnsiArithmeticTest, intDivideBatchWithConstantDivisor) {
    const auto arg_types = std::vector<FunctionContext::TypeDesc>{type_of(TYPE_BIGINT), type_of(TYPE_BIGINT),
                                                                  type_of(TYPE_TINYINT)};
    // MIN / -1: LEGACY wraps to MIN, TRY is NULL, ANSI raises.
    auto legacy_min = call(SparkMathFunctions::spark_int_divide, arg_types, type_of(TYPE_BIGINT),
                           {column_of<TYPE_BIGINT>({kInt64Min, 7, std::nullopt}),
                            ColumnHelper::create_const_column<TYPE_BIGINT>(-1, 3),
                            mode_column(SparkEvalMode::LEGACY, 3)});
    expect_row<int64_t>(legacy_min, 0, kInt64Min);
    expect_row<int64_t>(legacy_min, 1, -7);
    expect_row<int64_t>(legacy_min, 2, std::nullopt);
    auto try_min = call(SparkMathFunctions::spark_int_divide, arg_types, type_of(TYPE_BIGINT),
                        {column_of<TYPE_BIGINT>({kInt64Min, 7}),
                         ColumnHelper::create_const_column<TYPE_BIGINT>(-1, 2),
                         mode_column(SparkEvalMode::TRY, 2)});
    expect_row<int64_t>(try_min, 0, std::nullopt);
    expect_row<int64_t>(try_min, 1, -7);
    auto ansi_min = call(SparkMathFunctions::spark_int_divide, arg_types, type_of(TYPE_BIGINT),
                         {column_of<TYPE_BIGINT>({kInt64Min}), ColumnHelper::create_const_column<TYPE_BIGINT>(-1, 1),
                          mode_column(SparkEvalMode::ANSI)});
    expect_error(ansi_min, "ARITHMETIC_OVERFLOW");

    // A literal zero divisor: LEGACY and TRY are NULL, ANSI raises.
    auto legacy_zero = call(SparkMathFunctions::spark_int_divide, arg_types, type_of(TYPE_BIGINT),
                            {column_of<TYPE_BIGINT>({5, 6, std::nullopt}),
                             ColumnHelper::create_const_column<TYPE_BIGINT>(0, 3),
                             mode_column(SparkEvalMode::LEGACY, 3)});
    expect_row<int64_t>(legacy_zero, 0, std::nullopt);
    expect_row<int64_t>(legacy_zero, 1, std::nullopt);
    expect_row<int64_t>(legacy_zero, 2, std::nullopt);
    auto try_zero = call(SparkMathFunctions::spark_int_divide, arg_types, type_of(TYPE_BIGINT),
                         {column_of<TYPE_BIGINT>({5}), ColumnHelper::create_const_column<TYPE_BIGINT>(0, 1),
                          mode_column(SparkEvalMode::TRY)});
    expect_row<int64_t>(try_zero, 0, std::nullopt);
    auto ansi_zero = call(SparkMathFunctions::spark_int_divide, arg_types, type_of(TYPE_BIGINT),
                          {column_of<TYPE_BIGINT>({5}), ColumnHelper::create_const_column<TYPE_BIGINT>(0, 1),
                           mode_column(SparkEvalMode::ANSI)});
    expect_error(ansi_zero, "DIVIDE_BY_ZERO");
}

TEST(SparkAnsiArithmeticTest, integralRemainder) {
    auto legacy = call_binary_arithmetic<TYPE_INT>(SparkMathFunctions::spark_remainder<TYPE_INT>,
                                                   {5, -7, 7, kInt32Min, std::nullopt}, {0, 2, -2, -1, 2},
                                                   SparkEvalMode::LEGACY);
    expect_row<int32_t>(legacy, 0, std::nullopt);
    expect_row<int32_t>(legacy, 1, -1);
    expect_row<int32_t>(legacy, 2, 1);
    expect_row<int32_t>(legacy, 3, 0);
    expect_row<int32_t>(legacy, 4, std::nullopt);
    auto ansi = call_binary_arithmetic<TYPE_INT>(SparkMathFunctions::spark_remainder<TYPE_INT>, {5}, {0},
                                                 SparkEvalMode::ANSI);
    expect_error(ansi, "REMAINDER_BY_ZERO");
    auto try_result = call_binary_arithmetic<TYPE_INT>(SparkMathFunctions::spark_remainder<TYPE_INT>, {5}, {0},
                                                       SparkEvalMode::TRY);
    expect_row<int32_t>(try_result, 0, std::nullopt);
}

// The batch path (integral_remainder_batch): a nullable dividend keeps its NULL bitmap, a literal non-zero
// divisor needs no per-row zero check, MIN % -1 is 0, and a literal divisor wrapped in a nullable column is
// still decoded as a constant.
TEST(SparkAnsiArithmeticTest, integralRemainderBatchPaths) {
    std::vector<std::optional<int32_t>> dividends;
    dividends.reserve(1024);
    for (int32_t i = 0; i < 1024; ++i) {
        if (i % 11 == 0) {
            dividends.emplace_back(std::nullopt);
        } else {
            // Larger than the divisor in both signs, so the test does not degenerate to "dividend % 1000 ==
            // dividend".
            dividends.emplace_back(i * 37 - 512);
        }
    }
    auto batch = call(SparkMathFunctions::spark_remainder<TYPE_INT>,
                      {type_of(TYPE_INT), type_of(TYPE_INT), type_of(TYPE_TINYINT)}, type_of(TYPE_INT),
                      {column_of<TYPE_INT>(dividends), ColumnHelper::create_const_column<TYPE_INT>(1000, 1024),
                       mode_column(SparkEvalMode::LEGACY, 1024)});
    ASSERT_TRUE(batch.status.ok()) << batch.status.message();
    ASSERT_NE(nullptr, batch.column);
    ASSERT_EQ(1024, batch.column->size());
    for (int32_t i = 0; i < 1024; ++i) {
        if (i % 11 == 0) {
            EXPECT_TRUE(batch.column->is_null(i)) << "row " << i;
        } else {
            expect_row<int32_t>(batch, i, (i * 37 - 512) % 1000);
        }
    }

    // literal -1: MIN % -1 = 0, a NULL dividend stays NULL
    auto minus_one = call(SparkMathFunctions::spark_remainder<TYPE_INT>,
                          {type_of(TYPE_INT), type_of(TYPE_INT), type_of(TYPE_TINYINT)}, type_of(TYPE_INT),
                          {column_of<TYPE_INT>({kInt32Min, 7, std::nullopt}),
                           ColumnHelper::create_const_column<TYPE_INT>(-1, 3),
                           mode_column(SparkEvalMode::LEGACY, 3)});
    expect_row<int32_t>(minus_one, 0, 0);
    expect_row<int32_t>(minus_one, 1, 0);
    expect_row<int32_t>(minus_one, 2, std::nullopt);

    // A constant divisor wrapped in a nullable column (NullableColumn<ConstColumn>).
    auto nulls = NullColumn::create();
    nulls->resize(3);
    auto wrapped = NullableColumn::create(ColumnHelper::create_const_column<TYPE_INT>(7, 3), std::move(nulls));
    auto nullable_const = call(SparkMathFunctions::spark_remainder<TYPE_INT>,
                               {type_of(TYPE_INT), type_of(TYPE_INT), type_of(TYPE_TINYINT)}, type_of(TYPE_INT),
                               {column_of<TYPE_INT>({1, 15, std::nullopt}), std::move(wrapped),
                                mode_column(SparkEvalMode::LEGACY, 3)});
    expect_row<int32_t>(nullable_const, 0, 1);
    expect_row<int32_t>(nullable_const, 1, 1);
    expect_row<int32_t>(nullable_const, 2, std::nullopt);
}

TEST(SparkAnsiArithmeticTest, floatingRemainder) {
    auto legacy = call_binary_arithmetic<TYPE_DOUBLE>(SparkMathFunctions::spark_remainder<TYPE_DOUBLE>,
                                                      {5.5, 5.5, std::nullopt}, {2.0, 0.0, 2.0},
                                                      SparkEvalMode::LEGACY);
    expect_double_row(legacy, 0, 1.5);
    expect_double_row(legacy, 1, std::nullopt);
    expect_double_row(legacy, 2, std::nullopt);
    auto ansi = call_binary_arithmetic<TYPE_DOUBLE>(SparkMathFunctions::spark_remainder<TYPE_DOUBLE>, {5.5}, {0.0},
                                                    SparkEvalMode::ANSI);
    expect_error(ansi, "REMAINDER_BY_ZERO");
}

TEST(SparkAnsiArithmeticTest, decimalRemainder) {
    const auto result = call(
            SparkMathFunctions::spark_remainder<TYPE_DECIMAL128>,
            {type_of(TYPE_DECIMAL128, 10, 2), type_of(TYPE_DECIMAL128, 10, 1), type_of(TYPE_TINYINT)},
            type_of(TYPE_DECIMAL128, 10, 2),
            {decimal_column(10, 2, {1234}), decimal_column(10, 1, {50}), mode_column(SparkEvalMode::LEGACY)});
    expect_row<int128_t>(result, 0, 234);
    auto zero = call(SparkMathFunctions::spark_remainder<TYPE_DECIMAL128>,
                     {type_of(TYPE_DECIMAL128, 10, 2), type_of(TYPE_DECIMAL128, 10, 1), type_of(TYPE_TINYINT)},
                     type_of(TYPE_DECIMAL128, 10, 2),
                     {decimal_column(10, 2, {1234}), decimal_column(10, 1, {0}), mode_column(SparkEvalMode::ANSI)});
    expect_error(zero, "REMAINDER_BY_ZERO");
}

// ---- DECIMAL overflow checks ----

TEST(SparkAnsiArithmeticTest, decimalCheck) {
    const auto arg_types = std::vector<FunctionContext::TypeDesc>{
            type_of(TYPE_DECIMAL128, 10, 2), type_of(TYPE_DECIMAL128, 10, 2), type_of(TYPE_DECIMAL128, 10, 2),
            type_of(TYPE_TINYINT)};
    auto passthrough = call(SparkMathFunctions::decimal_check, arg_types, type_of(TYPE_DECIMAL128, 10, 2),
                            {decimal_column(10, 2, {550}), decimal_column(10, 2, {500}),
                             decimal_column(10, 2, {50}), mode_column(SparkEvalMode::ANSI)});
    expect_row<int128_t>(passthrough, 0, 550);

    // result NULL, both sources non-NULL: the native DECIMAL add overflowed.
    auto overflow_ansi = call(SparkMathFunctions::decimal_check, arg_types, type_of(TYPE_DECIMAL128, 10, 2),
                              {decimal_column(10, 2, {std::nullopt}), decimal_column(10, 2, {500}),
                               decimal_column(10, 2, {50}), mode_column(SparkEvalMode::ANSI)});
    expect_error(overflow_ansi, "NUMERIC_VALUE_OUT_OF_RANGE");
    auto overflow_legacy = call(SparkMathFunctions::decimal_check, arg_types, type_of(TYPE_DECIMAL128, 10, 2),
                                {decimal_column(10, 2, {std::nullopt}), decimal_column(10, 2, {500}),
                                 decimal_column(10, 2, {50}), mode_column(SparkEvalMode::LEGACY)});
    expect_row<int128_t>(overflow_legacy, 0, std::nullopt);
    // A NULL source is not an overflow: ANSI keeps the NULL.
    auto null_input = call(SparkMathFunctions::decimal_check, arg_types, type_of(TYPE_DECIMAL128, 10, 2),
                           {decimal_column(10, 2, {std::nullopt}), decimal_column(10, 2, {std::nullopt}),
                            decimal_column(10, 2, {50}), mode_column(SparkEvalMode::ANSI)});
    expect_row<int128_t>(null_input, 0, std::nullopt);

    // Precision overflow: DECIMAL128(38, 0) + 1 = 10^38 still fits in int128, so the native operator does
    // not return NULL, but it cannot be represented as Decimal(38, 0). Spark 3.5.2: ansi=false -> NULL,
    // ansi=true -> [NUMERIC_VALUE_OUT_OF_RANGE] <result> cannot be represented as Decimal(38, 0)
    // (harness probe ansi_err_15).
    const auto wide_arg_types = std::vector<FunctionContext::TypeDesc>{
            type_of(TYPE_DECIMAL128, 38, 0), type_of(TYPE_DECIMAL128, 38, 0), type_of(TYPE_DECIMAL128, 38, 0),
            type_of(TYPE_TINYINT)};
    const int128_t ten_pow_38 =
            static_cast<int128_t>(1000000000000000000LL) * static_cast<int128_t>(1000000000000000000LL) * 100;
    const auto wide_result = decimal_column(38, 0, {ten_pow_38, 5});
    const auto wide_left = decimal_column(38, 0, {ten_pow_38 - 1, 4});
    const auto wide_right = decimal_column(38, 0, {1, 1});
    auto precision_ansi = call(SparkMathFunctions::decimal_check, wide_arg_types, type_of(TYPE_DECIMAL128, 38, 0),
                               {wide_result, wide_left, wide_right, mode_column(SparkEvalMode::ANSI, 2)});
    expect_error(precision_ansi, "NUMERIC_VALUE_OUT_OF_RANGE");
    // The message must carry the full int128 value, not a `long long` truncation.
    EXPECT_NE(std::string::npos, std::string(precision_ansi.status.message())
                                          .find("100000000000000000000000000000000000000 cannot be represented "
                                                "as Decimal(38, 0)"));
    auto precision_legacy =
            call(SparkMathFunctions::decimal_check, wide_arg_types, type_of(TYPE_DECIMAL128, 38, 0),
                 {wide_result, wide_left, wide_right, mode_column(SparkEvalMode::LEGACY, 2)});
    expect_row<int128_t>(precision_legacy, 0, std::nullopt);
    expect_row<int128_t>(precision_legacy, 1, 5);
    auto precision_try = call(SparkMathFunctions::decimal_check, wide_arg_types, type_of(TYPE_DECIMAL128, 38, 0),
                              {wide_result, wide_left, wide_right, mode_column(SparkEvalMode::TRY, 2)});
    expect_row<int128_t>(precision_try, 0, std::nullopt);
    expect_row<int128_t>(precision_try, 1, 5);
}

TEST(SparkAnsiArithmeticTest, decimalDivideCheck) {
    const auto arg_types = std::vector<FunctionContext::TypeDesc>{
            type_of(TYPE_DECIMAL128, 10, 2), type_of(TYPE_DECIMAL128, 10, 2), type_of(TYPE_DECIMAL128, 10, 2),
            type_of(TYPE_TINYINT)};
    auto zero_ansi = call(SparkMathFunctions::decimal_div_check, arg_types, type_of(TYPE_DECIMAL128, 10, 2),
                          {decimal_column(10, 2, {std::nullopt}), decimal_column(10, 2, {500}),
                           decimal_column(10, 2, {0}), mode_column(SparkEvalMode::ANSI)});
    expect_error(zero_ansi, "DIVIDE_BY_ZERO");
    auto overflow_ansi = call(SparkMathFunctions::decimal_div_check, arg_types, type_of(TYPE_DECIMAL128, 10, 2),
                              {decimal_column(10, 2, {std::nullopt}), decimal_column(10, 2, {500}),
                               decimal_column(10, 2, {50}), mode_column(SparkEvalMode::ANSI)});
    expect_error(overflow_ansi, "NUMERIC_VALUE_OUT_OF_RANGE");
    auto null_input = call(SparkMathFunctions::decimal_div_check, arg_types, type_of(TYPE_DECIMAL128, 10, 2),
                           {decimal_column(10, 2, {std::nullopt}), decimal_column(10, 2, {std::nullopt}),
                            decimal_column(10, 2, {0}), mode_column(SparkEvalMode::ANSI)});
    expect_row<int128_t>(null_input, 0, std::nullopt);
    // A NULL divisor is not a divide-by-zero: the row is NULL, no error.
    auto null_divisor = call(SparkMathFunctions::decimal_div_check, arg_types, type_of(TYPE_DECIMAL128, 10, 2),
                             {decimal_column(10, 2, {std::nullopt}), decimal_column(10, 2, {500}),
                              decimal_column(10, 2, {std::nullopt}), mode_column(SparkEvalMode::ANSI)});
    expect_row<int128_t>(null_divisor, 0, std::nullopt);

    // Same precision overflow as decimal_check: 10^38 / 1 fits in int128 but not in Decimal(38, 0).
    const auto wide_arg_types = std::vector<FunctionContext::TypeDesc>{
            type_of(TYPE_DECIMAL128, 38, 0), type_of(TYPE_DECIMAL128, 38, 0), type_of(TYPE_DECIMAL128, 38, 0),
            type_of(TYPE_TINYINT)};
    const int128_t ten_pow_38 =
            static_cast<int128_t>(1000000000000000000LL) * static_cast<int128_t>(1000000000000000000LL) * 100;
    const auto wide_result = decimal_column(38, 0, {ten_pow_38, 6});
    const auto wide_left = decimal_column(38, 0, {ten_pow_38, 12});
    const auto wide_right = decimal_column(38, 0, {1, 2});
    auto precision_ansi =
            call(SparkMathFunctions::decimal_div_check, wide_arg_types, type_of(TYPE_DECIMAL128, 38, 0),
                 {wide_result, wide_left, wide_right, mode_column(SparkEvalMode::ANSI, 2)});
    expect_error(precision_ansi, "NUMERIC_VALUE_OUT_OF_RANGE");
    auto precision_legacy =
            call(SparkMathFunctions::decimal_div_check, wide_arg_types, type_of(TYPE_DECIMAL128, 38, 0),
                 {wide_result, wide_left, wide_right, mode_column(SparkEvalMode::LEGACY, 2)});
    expect_row<int128_t>(precision_legacy, 0, std::nullopt);
    expect_row<int128_t>(precision_legacy, 1, 6);
    auto precision_try = call(SparkMathFunctions::decimal_div_check, wide_arg_types,
                              type_of(TYPE_DECIMAL128, 38, 0),
                              {wide_result, wide_left, wide_right, mode_column(SparkEvalMode::TRY, 2)});
    expect_row<int128_t>(precision_try, 0, std::nullopt);
    expect_row<int128_t>(precision_try, 1, 6);
}

// ---- string conversions ----

TEST(SparkAnsiStringCastTest, stringToDouble) {
    const std::vector<std::optional<std::string>> values = {"1.5", " 2 ", "1e3", "NaN", "Infinity", "-Infinity",
                                                            "inf", "0x1.8p1", "abc", "1e400"};
    auto legacy = call(SparkStringFunctions::string_to_double,
                       {type_of(TYPE_VARCHAR), type_of(TYPE_TINYINT)}, type_of(TYPE_DOUBLE),
                       {binary_column(values), mode_column(SparkEvalMode::LEGACY, values.size())});
    expect_double_row(legacy, 0, 1.5);
    expect_double_row(legacy, 1, 2.0);
    expect_double_row(legacy, 2, 1000.0);
    expect_double_row(legacy, 3, std::numeric_limits<double>::quiet_NaN());
    expect_double_row(legacy, 4, std::numeric_limits<double>::infinity());
    expect_double_row(legacy, 5, -std::numeric_limits<double>::infinity());
    expect_double_row(legacy, 6, std::numeric_limits<double>::infinity());
    expect_double_row(legacy, 7, 3.0);
    expect_double_row(legacy, 8, std::nullopt);
    expect_double_row(legacy, 9, std::numeric_limits<double>::infinity());

    auto ansi = call(SparkStringFunctions::string_to_double,
                     {type_of(TYPE_VARCHAR), type_of(TYPE_TINYINT)}, type_of(TYPE_DOUBLE),
                     {binary_column({"abc"}), mode_column(SparkEvalMode::ANSI)});
    expect_error(ansi, "CAST_INVALID_INPUT");
    auto try_result = call(SparkStringFunctions::string_to_double,
                           {type_of(TYPE_VARCHAR), type_of(TYPE_TINYINT)}, type_of(TYPE_DOUBLE),
                           {binary_column({"abc"}), mode_column(SparkEvalMode::TRY)});
    expect_double_row(try_result, 0, std::nullopt);
}

TEST(SparkAnsiStringCastTest, stringToFloat) {
    auto legacy = call(SparkStringFunctions::string_to_float,
                       {type_of(TYPE_VARCHAR), type_of(TYPE_TINYINT)}, type_of(TYPE_FLOAT),
                       {binary_column({"1.5", "1e40", "x"}),
                        mode_column(SparkEvalMode::LEGACY, 3)});
    ASSERT_TRUE(legacy.status.ok()) << legacy.status.message();
    EXPECT_FLOAT_EQ(1.5F, legacy.column->get(0).get<float>());
    EXPECT_EQ(std::numeric_limits<float>::infinity(), legacy.column->get(1).get<float>());
    EXPECT_TRUE(legacy.column->is_null(2));
    auto ansi = call(SparkStringFunctions::string_to_float,
                     {type_of(TYPE_VARCHAR), type_of(TYPE_TINYINT)}, type_of(TYPE_FLOAT),
                     {binary_column({"x"}), mode_column(SparkEvalMode::ANSI)});
    expect_error(ansi, "CAST_INVALID_INPUT");
}

// Phase 2 batch 7, R4 (audit-b7-fixes.md section 9): a view stored by an earlier build re-analyzes
// spark_string_to_decimal without its pinned type, and the return type reaches the backend as the registered
// wildcard DECIMAL128(-1, -1) (e1fix: typeof of such a call is decimal128(-1, -1), and the query took the backend
// down). The function raises a named error in every mode instead of building a column with a negative scale.
TEST(SparkAnsiStringCastTest, stringToDecimalWithAnUnresolvedReturnTypeRaises) {
    const auto arg_types = std::vector<FunctionContext::TypeDesc>{type_of(TYPE_VARCHAR), type_of(TYPE_TINYINT)};
    // type_of keeps the defaults for a non-positive precision; the wildcard is spelled out
    FunctionContext::TypeDesc wildcard = TypeDescriptor::from_logical_type(TYPE_DECIMAL128);
    wildcard.precision = -1;
    wildcard.scale = -1;
    for (const SparkEvalMode mode : {SparkEvalMode::LEGACY, SparkEvalMode::ANSI, SparkEvalMode::TRY}) {
        auto result = call(SparkStringFunctions::string_to_decimal, arg_types, wildcard,
                           {binary_column({"1.5", "x"}), mode_column(mode, 2)});
        ASSERT_FALSE(result.status.ok()) << "mode " << static_cast<int>(mode);
        const std::string message(result.status.message());
        EXPECT_NE(std::string::npos, message.find("spark_string_to_decimal: the result type DECIMAL(-1, -1)"))
                << message;
        EXPECT_NE(std::string::npos, message.find("recreate it")) << message;
    }
}

TEST(SparkAnsiStringCastTest, stringToDecimal) {
    const auto arg_types = std::vector<FunctionContext::TypeDesc>{type_of(TYPE_VARCHAR), type_of(TYPE_TINYINT)};
    auto legacy = call(SparkStringFunctions::string_to_decimal, arg_types, type_of(TYPE_DECIMAL128, 10, 2),
                       {binary_column({"123.4", "1.005", "abc"}),
                        mode_column(SparkEvalMode::LEGACY, 3)});
    expect_row<int128_t>(legacy, 0, 12340);
    expect_row<int128_t>(legacy, 1, 101);
    expect_row<int128_t>(legacy, 2, std::nullopt);
    auto bad_syntax = call(SparkStringFunctions::string_to_decimal, arg_types, type_of(TYPE_DECIMAL128, 10, 2),
                           {binary_column({"abc"}), mode_column(SparkEvalMode::ANSI)});
    expect_error(bad_syntax, "CAST_INVALID_INPUT");
    auto out_of_range = call(SparkStringFunctions::string_to_decimal, arg_types, type_of(TYPE_DECIMAL128, 10, 2),
                             {binary_column({"123456789"}), mode_column(SparkEvalMode::ANSI)});
    expect_error(out_of_range, "NUMERIC_VALUE_OUT_OF_RANGE");
    auto try_result = call(SparkStringFunctions::string_to_decimal, arg_types, type_of(TYPE_DECIMAL128, 10, 2),
                           {binary_column({"123456789"}), mode_column(SparkEvalMode::TRY)});
    expect_row<int128_t>(try_result, 0, std::nullopt);

    // Spark rounds HALF_UP to the target scale before checking the precision, so '12.345' becomes 12.35 but
    // '99.999' becomes 100.00 and overflows DECIMAL(4, 2); '123.45' overflows as well. Measured on Spark 3.5.2
    // (/tmp/b3strdec/out-{false,true}.txt).
    auto rounding_legacy = call(SparkStringFunctions::string_to_decimal, arg_types, type_of(TYPE_DECIMAL128, 4, 2),
                                {binary_column({"12.345", "99.999", "123.45"}),
                                 mode_column(SparkEvalMode::LEGACY, 3)});
    expect_row<int128_t>(rounding_legacy, 0, 1235);
    expect_row<int128_t>(rounding_legacy, 1, std::nullopt);
    expect_row<int128_t>(rounding_legacy, 2, std::nullopt);
    auto rounding_ansi = call(SparkStringFunctions::string_to_decimal, arg_types, type_of(TYPE_DECIMAL128, 4, 2),
                              {binary_column({"12.345"}), mode_column(SparkEvalMode::ANSI)});
    expect_row<int128_t>(rounding_ansi, 0, 1235);
    auto rounding_overflow_ansi = call(SparkStringFunctions::string_to_decimal, arg_types,
                                       type_of(TYPE_DECIMAL128, 4, 2),
                                       {binary_column({"99.999"}), mode_column(SparkEvalMode::ANSI)});
    expect_error(rounding_overflow_ansi, "NUMERIC_VALUE_OUT_OF_RANGE");
    EXPECT_NE(std::string::npos, std::string(rounding_overflow_ansi.status.message())
                                         .find("99.999 cannot be represented as Decimal(4, 2)"));
    auto rounding_overflow_try = call(SparkStringFunctions::string_to_decimal, arg_types,
                                      type_of(TYPE_DECIMAL128, 4, 2),
                                      {binary_column({"99.999"}), mode_column(SparkEvalMode::TRY)});
    expect_row<int128_t>(rounding_overflow_try, 0, std::nullopt);
}

TEST(SparkAnsiStringCastTest, stringToDecimalReturnFamily) {
    // The FE overrides the registered DECIMAL128 return type with the cast target DECIMAL(p, s), so a constant
    // string cast must build the target's concrete family; a DECIMAL128 column under a DECIMAL64 slot came back
    // as alternating 12.340 / 0.000 rows through the exchange (see castDecimalReturnFamily).
    const auto arg_types = std::vector<FunctionContext::TypeDesc>{type_of(TYPE_VARCHAR), type_of(TYPE_TINYINT)};
    constexpr size_t kRows = 256;
    const std::vector<std::optional<std::string>> values(kRows, std::string("12.34"));
    auto decimal64 = call(SparkStringFunctions::string_to_decimal, arg_types, type_of(TYPE_DECIMAL64, 10, 3),
                          {binary_column(values), mode_column(SparkEvalMode::LEGACY, kRows)});
    ASSERT_TRUE(decimal64.status.ok()) << decimal64.status.message();
    ASSERT_EQ(kRows, decimal64.column->size());
    EXPECT_EQ(sizeof(int64_t), decimal64.column->type_size());
    for (size_t row = 0; row < kRows; ++row) {
        expect_row<int64_t>(decimal64, row, 12340);
    }
    auto decimal32 = call(SparkStringFunctions::string_to_decimal, arg_types, type_of(TYPE_DECIMAL32, 4, 2),
                          {binary_column(values), mode_column(SparkEvalMode::LEGACY, kRows)});
    ASSERT_TRUE(decimal32.status.ok()) << decimal32.status.message();
    EXPECT_EQ(sizeof(int32_t), decimal32.column->type_size());
    for (size_t row = 0; row < kRows; ++row) {
        expect_row<int32_t>(decimal32, row, 1234);
    }
    auto decimal128 = call(SparkStringFunctions::string_to_decimal, arg_types, type_of(TYPE_DECIMAL128, 30, 2),
                           {binary_column(values), mode_column(SparkEvalMode::LEGACY, kRows)});
    ASSERT_TRUE(decimal128.status.ok()) << decimal128.status.message();
    EXPECT_EQ(sizeof(int128_t), decimal128.column->type_size());
    for (size_t row = 0; row < kRows; ++row) {
        expect_row<int128_t>(decimal128, row, 1234);
    }
    // A target above Spark's 38 digit maximum is a StarRocks DECIMAL256; the column still has to use its slot
    // width (32 bytes), and a value that does not fit int128 is parsed in int256.
    auto decimal256 = call(SparkStringFunctions::string_to_decimal, arg_types, type_of(TYPE_DECIMAL256, 50, 2),
                           {binary_column(values), mode_column(SparkEvalMode::LEGACY, kRows)});
    ASSERT_TRUE(decimal256.status.ok()) << decimal256.status.message();
    EXPECT_EQ(sizeof(int256_t), decimal256.column->type_size());
    for (size_t row = 0; row < kRows; ++row) {
        expect_row<int256_t>(decimal256, row, int256_t(1234));
    }
    const std::string wide_digits = "1234567890123456789012345678901234567890"; // 40 digits, beyond int128
    int256_t wide_expected(0);
    for (const char c : wide_digits) {
        wide_expected = wide_expected * 10 + static_cast<int>(c - '0');
    }
    auto decimal256_wide =
            call(SparkStringFunctions::string_to_decimal, arg_types, type_of(TYPE_DECIMAL256, 50, 0),
                 {binary_column(std::vector<std::optional<std::string>>(kRows, wide_digits)),
                  mode_column(SparkEvalMode::LEGACY, kRows)});
    ASSERT_TRUE(decimal256_wide.status.ok()) << decimal256_wide.status.message();
    EXPECT_EQ(sizeof(int256_t), decimal256_wide.column->type_size());
    for (size_t row = 0; row < kRows; ++row) {
        expect_row<int256_t>(decimal256_wide, row, wide_expected);
    }
}

TEST(SparkAnsiStringCastTest, stringToDate) {
    const auto arg_types = std::vector<FunctionContext::TypeDesc>{type_of(TYPE_VARCHAR), type_of(TYPE_TINYINT)};
    auto legacy = call(SparkStringFunctions::string_to_date, arg_types, type_of(TYPE_DATE),
                       {binary_column({"2026-01-02", "2026-1-2", "2026-01-02 03:04:05", "2026-13-01", "abc"}),
                        mode_column(SparkEvalMode::LEGACY, 5)});
    expect_date_row(legacy, 0, DateValue::create(2026, 1, 2));
    expect_date_row(legacy, 1, DateValue::create(2026, 1, 2));
    expect_date_row(legacy, 2, DateValue::create(2026, 1, 2));
    expect_date_row(legacy, 3, std::nullopt);
    expect_date_row(legacy, 4, std::nullopt);
    auto ansi = call(SparkStringFunctions::string_to_date, arg_types, type_of(TYPE_DATE),
                     {binary_column({"2026-13-01"}), mode_column(SparkEvalMode::ANSI)});
    expect_error(ansi, "CAST_INVALID_INPUT");
    auto try_result = call(SparkStringFunctions::string_to_date, arg_types, type_of(TYPE_DATE),
                           {binary_column({"abc"}), mode_column(SparkEvalMode::TRY)});
    expect_date_row(try_result, 0, std::nullopt);
}

TEST(SparkAnsiStringCastTest, stringToTimestamp) {
    const auto arg_types = std::vector<FunctionContext::TypeDesc>{type_of(TYPE_VARCHAR), type_of(TYPE_TINYINT)};
    auto legacy = call(SparkStringFunctions::string_to_timestamp, arg_types, type_of(TYPE_DATETIME),
                       {binary_column({"2026-01-02 03:04:05", "2026-01-02T03:04:05", "x"}),
                        mode_column(SparkEvalMode::LEGACY, 3)});
    expect_timestamp_row(legacy, 0, TimestampValue::create(2026, 1, 2, 3, 4, 5));
    expect_timestamp_row(legacy, 1, TimestampValue::create(2026, 1, 2, 3, 4, 5));
    expect_timestamp_row(legacy, 2, std::nullopt);
    auto ansi = call(SparkStringFunctions::string_to_timestamp, arg_types, type_of(TYPE_DATETIME),
                     {binary_column({"x"}), mode_column(SparkEvalMode::ANSI)});
    expect_error(ansi, "CAST_INVALID_INPUT");
}

TEST(SparkAnsiStringCastTest, stringToBoolean) {
    const auto arg_types = std::vector<FunctionContext::TypeDesc>{type_of(TYPE_VARCHAR), type_of(TYPE_TINYINT)};
    auto legacy = call(SparkStringFunctions::string_to_boolean, arg_types, type_of(TYPE_BOOLEAN),
                       {binary_column({"true", " T ", "yes", "1", "FALSE", "n", "no", "0", "maybe"}),
                        mode_column(SparkEvalMode::LEGACY, 9)});
    for (size_t row : {0, 1, 2, 3}) {
        expect_row<uint8_t>(legacy, row, 1);
    }
    for (size_t row : {4, 5, 6, 7}) {
        expect_row<uint8_t>(legacy, row, 0);
    }
    expect_row<uint8_t>(legacy, 8, std::nullopt);
    auto ansi = call(SparkStringFunctions::string_to_boolean, arg_types, type_of(TYPE_BOOLEAN),
                     {binary_column({"maybe"}), mode_column(SparkEvalMode::ANSI)});
    expect_error(ansi, "CAST_INVALID_INPUT");
}

// ---- narrowing casts ----

TEST(SparkAnsiCastIntegralTest, fromBigint) {
    const auto arg_types = std::vector<FunctionContext::TypeDesc>{type_of(TYPE_BIGINT), type_of(TYPE_TINYINT)};
    auto legacy = call(SparkMathFunctions::cast_integral<TYPE_TINYINT, TYPE_BIGINT>, arg_types, type_of(TYPE_TINYINT),
                       {column_of<TYPE_BIGINT>({300, 127, -129, std::nullopt}), mode_column(SparkEvalMode::LEGACY, 4)});
    expect_row<int8_t>(legacy, 0, 44);
    expect_row<int8_t>(legacy, 1, 127);
    expect_row<int8_t>(legacy, 2, 127);
    expect_row<int8_t>(legacy, 3, std::nullopt);
    auto ansi = call(SparkMathFunctions::cast_integral<TYPE_TINYINT, TYPE_BIGINT>, arg_types, type_of(TYPE_TINYINT),
                     {column_of<TYPE_BIGINT>({300}), mode_column(SparkEvalMode::ANSI)});
    expect_error(ansi, "CAST_OVERFLOW");
    auto try_result = call(SparkMathFunctions::cast_integral<TYPE_TINYINT, TYPE_BIGINT>, arg_types,
                           type_of(TYPE_TINYINT),
                           {column_of<TYPE_BIGINT>({300}), mode_column(SparkEvalMode::TRY)});
    expect_row<int8_t>(try_result, 0, std::nullopt);
}

TEST(SparkAnsiCastIntegralTest, fromDouble) {
    const auto arg_types = std::vector<FunctionContext::TypeDesc>{type_of(TYPE_DOUBLE), type_of(TYPE_TINYINT)};
    auto legacy = call(SparkMathFunctions::cast_integral<TYPE_INT, TYPE_DOUBLE>, arg_types, type_of(TYPE_INT),
                       {column_of<TYPE_DOUBLE>({3e10, 1.9, -1.9, std::numeric_limits<double>::quiet_NaN(),
                                              2147483647.9}),
                        mode_column(SparkEvalMode::LEGACY, 5)});
    expect_row<int32_t>(legacy, 0, kInt32Max);
    expect_row<int32_t>(legacy, 1, 1);
    expect_row<int32_t>(legacy, 2, -1);
    expect_row<int32_t>(legacy, 3, 0);
    expect_row<int32_t>(legacy, 4, kInt32Max);
    auto overflow = call(SparkMathFunctions::cast_integral<TYPE_INT, TYPE_DOUBLE>, arg_types, type_of(TYPE_INT),
                         {column_of<TYPE_DOUBLE>({2147483648.0}), mode_column(SparkEvalMode::ANSI)});
    expect_error(overflow, "CAST_OVERFLOW");
    auto nan = call(SparkMathFunctions::cast_integral<TYPE_INT, TYPE_DOUBLE>, arg_types, type_of(TYPE_INT),
                    {column_of<TYPE_DOUBLE>({std::numeric_limits<double>::quiet_NaN()}),
                     mode_column(SparkEvalMode::ANSI)});
    expect_error(nan, "CAST_OVERFLOW");
    // The first value whose integral part is below INT_MIN. (-2147483648.5 still truncates to INT_MIN and is
    // not an overflow, see fromDoubleAnsiChecksTheTruncatedValue.)
    auto neg_overflow = call(SparkMathFunctions::cast_integral<TYPE_INT, TYPE_DOUBLE>, arg_types, type_of(TYPE_INT),
                             {column_of<TYPE_DOUBLE>({-2147483649.0}), mode_column(SparkEvalMode::ANSI)});
    expect_error(neg_overflow, "CAST_OVERFLOW");
    auto try_result = call(SparkMathFunctions::cast_integral<TYPE_INT, TYPE_DOUBLE>, arg_types, type_of(TYPE_INT),
                           {column_of<TYPE_DOUBLE>({2147483648.0}), mode_column(SparkEvalMode::TRY)});
    expect_row<int32_t>(try_result, 0, std::nullopt);
}

TEST(SparkAnsiCastIntegralTest, fromFloat) {
    const auto arg_types = std::vector<FunctionContext::TypeDesc>{type_of(TYPE_FLOAT), type_of(TYPE_TINYINT)};
    auto legacy = call(SparkMathFunctions::cast_integral<TYPE_TINYINT, TYPE_FLOAT>, arg_types, type_of(TYPE_TINYINT),
                       {column_of<TYPE_FLOAT>({1e40F, 1.5F}), mode_column(SparkEvalMode::LEGACY, 2)});
    // Float.toInt saturates to Integer.MAX_VALUE, then the tinyint narrowing keeps the low bits (-1).
    expect_row<int8_t>(legacy, 0, -1);
    expect_row<int8_t>(legacy, 1, 1);
    auto ansi = call(SparkMathFunctions::cast_integral<TYPE_TINYINT, TYPE_FLOAT>, arg_types, type_of(TYPE_TINYINT),
                     {column_of<TYPE_FLOAT>({1e40F}), mode_column(SparkEvalMode::ANSI)});
    expect_error(ansi, "CAST_OVERFLOW");
    auto try_result = call(SparkMathFunctions::cast_integral<TYPE_TINYINT, TYPE_FLOAT>, arg_types,
                           type_of(TYPE_TINYINT),
                           {column_of<TYPE_FLOAT>({1e40F}), mode_column(SparkEvalMode::TRY)});
    expect_row<int8_t>(try_result, 0, std::nullopt);
}

TEST(SparkAnsiCastIntegralTest, fromDecimal) {
    const auto arg_types = std::vector<FunctionContext::TypeDesc>{type_of(TYPE_DECIMAL128, 10, 2),
                                                                  type_of(TYPE_TINYINT)};
    auto legacy = call(SparkMathFunctions::cast_integral<TYPE_TINYINT, TYPE_DECIMAL128>, arg_types,
                       type_of(TYPE_TINYINT),
                       {decimal_column(10, 2, {30000, 12345, std::nullopt}), mode_column(SparkEvalMode::LEGACY, 3)});
    expect_row<int8_t>(legacy, 0, 44);
    expect_row<int8_t>(legacy, 1, 123);
    expect_row<int8_t>(legacy, 2, std::nullopt);
    auto ansi = call(SparkMathFunctions::cast_integral<TYPE_TINYINT, TYPE_DECIMAL128>, arg_types,
                     type_of(TYPE_TINYINT),
                     {decimal_column(10, 2, {30000}), mode_column(SparkEvalMode::ANSI)});
    expect_error(ansi, "CAST_OVERFLOW");
    auto try_result = call(SparkMathFunctions::cast_integral<TYPE_TINYINT, TYPE_DECIMAL128>, arg_types,
                           type_of(TYPE_TINYINT),
                           {decimal_column(10, 2, {30000}), mode_column(SparkEvalMode::TRY)});
    expect_row<int8_t>(try_result, 0, std::nullopt);
}

// ---- date ----

TEST(SparkAnsiDateTest, makeDate) {
    const auto arg_types = std::vector<FunctionContext::TypeDesc>{type_of(TYPE_INT), type_of(TYPE_INT),
                                                                  type_of(TYPE_INT), type_of(TYPE_TINYINT)};
    auto legacy = call(SparkDateFunctions::make_date, arg_types, type_of(TYPE_DATE),
                       {column_of<TYPE_INT>({2026, 2026, std::nullopt}), column_of<TYPE_INT>({1, 13, 1}),
                        column_of<TYPE_INT>({2, 1, 1}), mode_column(SparkEvalMode::LEGACY, 3)});
    expect_date_row(legacy, 0, DateValue::create(2026, 1, 2));
    expect_date_row(legacy, 1, std::nullopt);
    expect_date_row(legacy, 2, std::nullopt);
    auto ansi = call(SparkDateFunctions::make_date, arg_types, type_of(TYPE_DATE),
                     {column_of<TYPE_INT>({2026}), column_of<TYPE_INT>({13}), column_of<TYPE_INT>({1}),
                      mode_column(SparkEvalMode::ANSI)});
    expect_error(ansi, "DATETIME_FIELD_OUT_OF_BOUNDS");
    auto day = call(SparkDateFunctions::make_date, arg_types, type_of(TYPE_DATE),
                    {column_of<TYPE_INT>({2026}), column_of<TYPE_INT>({2}), column_of<TYPE_INT>({30}),
                     mode_column(SparkEvalMode::ANSI)});
    expect_error(day, "DATETIME_FIELD_OUT_OF_BOUNDS");
    auto try_result = call(SparkDateFunctions::make_date, arg_types, type_of(TYPE_DATE),
                           {column_of<TYPE_INT>({2026}), column_of<TYPE_INT>({13}), column_of<TYPE_INT>({1}),
                            mode_column(SparkEvalMode::TRY)});
    expect_date_row(try_result, 0, std::nullopt);
}

TEST(SparkAnsiDateTest, toDateAndToTimestamp) {
    const auto date_arg_types = std::vector<FunctionContext::TypeDesc>{type_of(TYPE_VARCHAR), type_of(TYPE_VARCHAR),
                                                                      type_of(TYPE_TINYINT)};
    auto to_date_legacy = call(SparkDateFunctions::to_date, date_arg_types, type_of(TYPE_DATE),
                               {binary_column({"2026-13-01"}), binary_column({"yyyy-MM-dd"}),
                                mode_column(SparkEvalMode::LEGACY)});
    expect_date_row(to_date_legacy, 0, std::nullopt);
    auto to_date_ansi = call(SparkDateFunctions::to_date, date_arg_types, type_of(TYPE_DATE),
                             {binary_column({"2026-13-01"}), binary_column({"yyyy-MM-dd"}),
                              mode_column(SparkEvalMode::ANSI)});
    // Spark reports the format-string forms as CANNOT_PARSE_TIMESTAMP; only the single-argument
    // to_date(s)/to_timestamp(s) (SparkStringFunctions::string_to_date/string_to_timestamp,
    // covered above) are CAST_INVALID_INPUT.
    expect_error(to_date_ansi, "CANNOT_PARSE_TIMESTAMP");
    auto to_date_try = call(SparkDateFunctions::to_date, date_arg_types, type_of(TYPE_DATE),
                            {binary_column({"2026-13-01"}), binary_column({"yyyy-MM-dd"}),
                             mode_column(SparkEvalMode::TRY)});
    expect_date_row(to_date_try, 0, std::nullopt);

    auto to_timestamp_ansi = call(SparkDateFunctions::to_timestamp, date_arg_types, type_of(TYPE_DATETIME),
                                  {binary_column({"x"}), binary_column({"yyyy-MM-dd"}),
                                   mode_column(SparkEvalMode::ANSI)});
    expect_error(to_timestamp_ansi, "CANNOT_PARSE_TIMESTAMP");
    auto unix_ts_ansi =
            call(SparkDateFunctions::unix_timestamp, date_arg_types, type_of(TYPE_BIGINT),
                 {binary_column({"x"}), binary_column({"yyyy-MM-dd"}), mode_column(SparkEvalMode::ANSI)});
    expect_error(unix_ts_ansi, "CANNOT_PARSE_TIMESTAMP");
    auto unix_ts_one_arg_ansi =
            call(SparkDateFunctions::unix_timestamp_default_format,
                 {type_of(TYPE_VARCHAR), type_of(TYPE_TINYINT)}, type_of(TYPE_BIGINT),
                 {binary_column({"x"}), mode_column(SparkEvalMode::ANSI)});
    expect_error(unix_ts_one_arg_ansi, "CANNOT_PARSE_TIMESTAMP");
}

// ---- pmod ----

TEST(SparkAnsiArithmeticTest, pmod) {
    const auto arg_types = std::vector<FunctionContext::TypeDesc>{type_of(TYPE_INT), type_of(TYPE_INT),
                                                                  type_of(TYPE_TINYINT)};
    auto legacy = call(MathFunctions::spark_pmod<TYPE_INT>, arg_types, type_of(TYPE_INT),
                       {column_of<TYPE_INT>({5}), column_of<TYPE_INT>({0}), mode_column(SparkEvalMode::LEGACY)});
    expect_row<int32_t>(legacy, 0, std::nullopt);
    auto ansi = call(MathFunctions::spark_pmod<TYPE_INT>, arg_types, type_of(TYPE_INT),
                     {column_of<TYPE_INT>({5}), column_of<TYPE_INT>({0}), mode_column(SparkEvalMode::ANSI)});
    expect_error(ansi, "REMAINDER_BY_ZERO");
    auto try_result = call(MathFunctions::spark_pmod<TYPE_INT>, arg_types, type_of(TYPE_INT),
                           {column_of<TYPE_INT>({5}), column_of<TYPE_INT>({0}), mode_column(SparkEvalMode::TRY)});
    expect_row<int32_t>(try_result, 0, std::nullopt);
}

TEST(SparkAnsiArithmeticTest, pmodDecimalMultiRow) {
    // harness regression: `pmod(cast(5.5 as decimal(3,1)), cast(-2.0 as decimal(3,1)))` over many rows came back
    // as alternating 1.5 / 0.0. The defect was in the DECIMAL cast feeding pmod (a DECIMAL128 column under a
    // DECIMAL64 slot), but the multi-row shape is what exposed it, so a whole chunk must repeat the value for
    // every DECIMAL family. 5.5 pmod -2.0 = 1.5 (the sign follows the dividend), unscaled 15 at scale 1.
    constexpr size_t kRows = 256;
    const auto check = [](const CallResult& result, size_t rows, size_t element_size, auto expected) {
        ASSERT_TRUE(result.status.ok()) << result.status.message();
        ASSERT_EQ(rows, result.column->size());
        EXPECT_EQ(element_size, result.column->type_size());
        for (size_t row = 0; row < rows; ++row) {
            expect_row(result, row, expected);
        }
    };
    auto result32 = call(MathFunctions::spark_pmod<TYPE_DECIMAL32>,
                         {type_of(TYPE_DECIMAL32, 3, 1), type_of(TYPE_DECIMAL32, 3, 1), type_of(TYPE_TINYINT)},
                         type_of(TYPE_DECIMAL32, 3, 1),
                         {decimal_column_of<TYPE_DECIMAL32>(3, 1, std::vector<std::optional<int32_t>>(kRows, 55)),
                          decimal_column_of<TYPE_DECIMAL32>(3, 1, std::vector<std::optional<int32_t>>(kRows, -20)),
                          mode_column(SparkEvalMode::LEGACY, kRows)});
    check(result32, kRows, sizeof(int32_t), std::optional<int32_t>(15));
    auto result64 = call(MathFunctions::spark_pmod<TYPE_DECIMAL64>,
                         {type_of(TYPE_DECIMAL64, 15, 1), type_of(TYPE_DECIMAL64, 15, 1), type_of(TYPE_TINYINT)},
                         type_of(TYPE_DECIMAL64, 15, 1),
                         {decimal_column_of<TYPE_DECIMAL64>(15, 1, std::vector<std::optional<int64_t>>(kRows, 55)),
                          decimal_column_of<TYPE_DECIMAL64>(15, 1, std::vector<std::optional<int64_t>>(kRows, -20)),
                          mode_column(SparkEvalMode::LEGACY, kRows)});
    check(result64, kRows, sizeof(int64_t), std::optional<int64_t>(15));
    auto result128 = call(MathFunctions::spark_pmod<TYPE_DECIMAL128>,
                          {type_of(TYPE_DECIMAL128, 30, 1), type_of(TYPE_DECIMAL128, 30, 1), type_of(TYPE_TINYINT)},
                          type_of(TYPE_DECIMAL128, 30, 1),
                          {decimal_column_of<TYPE_DECIMAL128>(30, 1, std::vector<std::optional<int128_t>>(kRows, 55)),
                           decimal_column_of<TYPE_DECIMAL128>(30, 1, std::vector<std::optional<int128_t>>(kRows, -20)),
                           mode_column(SparkEvalMode::LEGACY, kRows)});
    check(result128, kRows, sizeof(int128_t), std::optional<int128_t>(15));
}

// ---- parse_url / conv / round ----

TEST(SparkAnsiStringTest, parseUrl) {
    const auto arg_types = std::vector<FunctionContext::TypeDesc>{type_of(TYPE_VARCHAR), type_of(TYPE_VARCHAR),
                                                                  type_of(TYPE_TINYINT)};
    const std::string url = "http://spark.apache.org/path?query=1";
    auto legacy = call(SparkStringFunctions::parse_url, arg_types, type_of(TYPE_VARCHAR),
                       {binary_column({url, url, url, url, url, url, url, url, "http://a b", "http://a b"}),
                        binary_column({"HOST", "PATH", "QUERY", "REF", "PROTOCOL", "FILE", "AUTHORITY", "USERINFO",
                                       "HOST", "host"}),
                        mode_column(SparkEvalMode::LEGACY, 10)});
    expect_string_row(legacy, 0, "spark.apache.org");
    expect_string_row(legacy, 1, "/path");
    expect_string_row(legacy, 2, "query=1");
    expect_string_row(legacy, 3, std::nullopt);
    expect_string_row(legacy, 4, "http");
    expect_string_row(legacy, 5, "/path?query=1");
    expect_string_row(legacy, 6, "spark.apache.org");
    expect_string_row(legacy, 7, std::nullopt);
    expect_string_row(legacy, 8, std::nullopt);
    // The part name is case sensitive: a lowercase "host" is not a part.
    expect_string_row(legacy, 9, std::nullopt);
    auto ansi = call(SparkStringFunctions::parse_url, arg_types, type_of(TYPE_VARCHAR),
                     {binary_column({"http://a b"}), binary_column({"HOST"}),
                      mode_column(SparkEvalMode::ANSI)});
    expect_error(ansi, "INVALID_URL");
    auto try_result = call(SparkStringFunctions::parse_url, arg_types, type_of(TYPE_VARCHAR),
                           {binary_column({"http://a b"}), binary_column({"HOST"}),
                            mode_column(SparkEvalMode::TRY)});
    expect_string_row(try_result, 0, std::nullopt);
    // A URL without a host is not invalid: the HOST part is NULL.
    auto no_host = call(SparkStringFunctions::parse_url, arg_types, type_of(TYPE_VARCHAR),
                        {binary_column({"abc"}), binary_column({"HOST"}), mode_column(SparkEvalMode::ANSI)});
    expect_string_row(no_host, 0, std::nullopt);
}

TEST(SparkAnsiMathTest, conv) {
    const auto arg_types = std::vector<FunctionContext::TypeDesc>{type_of(TYPE_VARCHAR), type_of(TYPE_TINYINT),
                                                                  type_of(TYPE_TINYINT), type_of(TYPE_TINYINT)};
    // Spark 3.5.2 NumberConverter: only '-' is a sign, the first invalid digit ends the conversion but keeps
    // the parsed prefix, and an unsigned 64-bit overflow saturates to 18446744073709551615 in LEGACY mode.
    // Every expectation below is the output of the same SQL on Spark 3.5.2 with spark.sql.ansi.enabled=false
    // (/tmp/b3conv/out-false.txt).
    auto legacy = call(SparkMathFunctions::conv, arg_types, type_of(TYPE_VARCHAR),
                       {binary_column({"10", "ffffffffffffffffffff", "-10", "z", "12z", "+12", "-", "12.5",
                                       "0x12", " 12 ", "   ", "-ffffffffffffffffffff"}),
                        column_of<TYPE_TINYINT>({10, 16, 10, 10, 10, 10, 10, 10, 10, 10, 10, 16}),
                        column_of<TYPE_TINYINT>({2, 10, 16, 10, 10, 10, 10, 10, 10, 10, 10, -10}),
                        mode_column(SparkEvalMode::LEGACY, 12)});
    expect_string_row(legacy, 0, "1010");
    expect_string_row(legacy, 1, "18446744073709551615");
    expect_string_row(legacy, 2, "FFFFFFFFFFFFFFF6");
    expect_string_row(legacy, 3, "0");     // "zz" has no valid digit, which is the value 0
    expect_string_row(legacy, 4, "12");    // the suffix after the first invalid digit is ignored
    expect_string_row(legacy, 5, "0");     // '+' is an invalid digit, not a sign
    expect_string_row(legacy, 6, "0");     // a sign without digits is 0
    expect_string_row(legacy, 7, "12");
    expect_string_row(legacy, 8, "0");     // "0x12" stops at 'x'
    expect_string_row(legacy, 9, "12");    // the input is trimmed first
    expect_string_row(legacy, 10, std::nullopt);  // an empty input is NULL
    expect_string_row(legacy, 11, "-1");   // overflow with a negative toBase: -(-1) printed as "-1"
    // toBase < 0 only prints the sign when the unsigned value is negative.
    auto negative_base = call(SparkMathFunctions::conv, arg_types, type_of(TYPE_VARCHAR),
                              {binary_column({"-", "-10", "10", "-ff", "ff"}),
                               column_of<TYPE_TINYINT>({10, 10, 10, 16, 16}),
                               column_of<TYPE_TINYINT>({-10, -10, -10, 10, 10}),
                               mode_column(SparkEvalMode::LEGACY, 5)});
    expect_string_row(negative_base, 0, "-0");
    expect_string_row(negative_base, 1, "-10");
    expect_string_row(negative_base, 2, "10");
    expect_string_row(negative_base, 3, "18446744073709551361");
    expect_string_row(negative_base, 4, "255");
    // ANSI only raises on a real overflow; a prefix that stops at an invalid digit never overflows.
    auto ansi_prefix = call(SparkMathFunctions::conv, arg_types, type_of(TYPE_VARCHAR),
                            {binary_column({"zz", "12z"}), column_of<TYPE_TINYINT>({10, 10}),
                             column_of<TYPE_TINYINT>({2, 10}), mode_column(SparkEvalMode::ANSI, 2)});
    expect_string_row(ansi_prefix, 0, "0");
    expect_string_row(ansi_prefix, 1, "12");
    auto ansi = call(SparkMathFunctions::conv, arg_types, type_of(TYPE_VARCHAR),
                     {binary_column({"ffffffffffffffffffff"}), column_of<TYPE_TINYINT>({16}),
                      column_of<TYPE_TINYINT>({10}), mode_column(SparkEvalMode::ANSI)});
    expect_error(ansi, "ARITHMETIC_OVERFLOW");
    auto try_result = call(SparkMathFunctions::conv, arg_types, type_of(TYPE_VARCHAR),
                           {binary_column({"ffffffffffffffffffff"}), column_of<TYPE_TINYINT>({16}),
                            column_of<TYPE_TINYINT>({10}), mode_column(SparkEvalMode::TRY)});
    expect_string_row(try_result, 0, std::nullopt);
}

TEST(SparkAnsiMathTest, round) {
    const auto arg_types = std::vector<FunctionContext::TypeDesc>{type_of(TYPE_INT), type_of(TYPE_INT),
                                                                  type_of(TYPE_TINYINT)};
    auto legacy = call(SparkMathFunctions::spark_round<TYPE_INT>, arg_types, type_of(TYPE_INT),
                       {column_of<TYPE_INT>({kInt32Max, 25, 24, -25, 15, 15}),
                        column_of<TYPE_INT>({-1, -1, -1, -1, 0, 1}), mode_column(SparkEvalMode::LEGACY, 6)});
    expect_row<int32_t>(legacy, 0, -2147483646);
    expect_row<int32_t>(legacy, 1, 30);
    expect_row<int32_t>(legacy, 2, 20);
    expect_row<int32_t>(legacy, 3, -30);
    expect_row<int32_t>(legacy, 4, 15);
    expect_row<int32_t>(legacy, 5, 15);
    auto ansi = call(SparkMathFunctions::spark_round<TYPE_INT>, arg_types, type_of(TYPE_INT),
                     {column_of<TYPE_INT>({kInt32Max}), column_of<TYPE_INT>({-1}),
                      mode_column(SparkEvalMode::ANSI)});
    expect_error(ansi, "ARITHMETIC_OVERFLOW");
    auto try_result = call(SparkMathFunctions::spark_round<TYPE_INT>, arg_types, type_of(TYPE_INT),
                           {column_of<TYPE_INT>({kInt32Max}), column_of<TYPE_INT>({-1}),
                            mode_column(SparkEvalMode::TRY)});
    expect_row<int32_t>(try_result, 0, std::nullopt);
}

TEST(SparkAnsiMathTest, castDecimal) {
    // Spark 3.5.2 ground truth (/tmp/b3castdec/out-{false,true}.txt, /tmp/b3castdec2/out-{false,true}.txt):
    // cast(123.45 as decimal(4,2)) is NULL with ansi=false and [NUMERIC_VALUE_OUT_OF_RANGE] 123.45 cannot be
    // represented as Decimal(4, 2) with ansi=true; cast(12.34 as decimal(4,2)) is 12.34 in both modes; a DOUBLE
    // NaN/Infinity stays NULL in both modes.
    auto cast = [](SparkFn fn, const FunctionContext::TypeDesc& source_type, const ColumnPtr& value,
                   int precision, int scale, SparkEvalMode mode, size_t rows) {
        return call(fn, {source_type, type_of(TYPE_INT), type_of(TYPE_INT), type_of(TYPE_TINYINT)},
                    type_of(TYPE_DECIMAL128, precision, scale),
                    {value, column_of<TYPE_INT>({precision}), column_of<TYPE_INT>({scale}),
                     mode_column(mode, rows)});
    };
    auto expect_message = [](const CallResult& result, const std::string& text) {
        ASSERT_FALSE(result.status.ok());
        EXPECT_NE(std::string::npos, std::string(result.status.message()).find(text))
                << result.status.message();
    };

    // DECIMAL(5, 2) source: 123.45 does not fit DECIMAL(4, 2), 12.34 does.
    const auto decimal_fn = SparkMathFunctions::cast_decimal<TYPE_DECIMAL128>;
    auto decimal_legacy = cast(decimal_fn, type_of(TYPE_DECIMAL128, 5, 2),
                               decimal_column(5, 2, {1234, 12345, std::nullopt, -1234, -12345}), 4, 2,
                               SparkEvalMode::LEGACY, 5);
    expect_row<int128_t>(decimal_legacy, 0, 1234);
    expect_row<int128_t>(decimal_legacy, 1, std::nullopt);
    expect_row<int128_t>(decimal_legacy, 2, std::nullopt);
    expect_row<int128_t>(decimal_legacy, 3, -1234);
    expect_row<int128_t>(decimal_legacy, 4, std::nullopt);
    auto decimal_try_result = cast(decimal_fn, type_of(TYPE_DECIMAL128, 5, 2),
                                   decimal_column(5, 2, {1234, 12345, std::nullopt, -1234, -12345}), 4, 2,
                                   SparkEvalMode::TRY, 5);
    expect_row<int128_t>(decimal_try_result, 0, 1234);
    expect_row<int128_t>(decimal_try_result, 1, std::nullopt);
    expect_row<int128_t>(decimal_try_result, 2, std::nullopt);
    expect_row<int128_t>(decimal_try_result, 3, -1234);
    expect_row<int128_t>(decimal_try_result, 4, std::nullopt);
    auto decimal_ansi_ok = cast(decimal_fn, type_of(TYPE_DECIMAL128, 5, 2),
                                decimal_column(5, 2, {1234, std::nullopt}), 4, 2, SparkEvalMode::ANSI, 2);
    expect_row<int128_t>(decimal_ansi_ok, 0, 1234);
    expect_row<int128_t>(decimal_ansi_ok, 1, std::nullopt);
    auto decimal_ansi = cast(decimal_fn, type_of(TYPE_DECIMAL128, 5, 2), decimal_column(5, 2, {12345}), 4, 2,
                             SparkEvalMode::ANSI, 1);
    expect_error(decimal_ansi, "NUMERIC_VALUE_OUT_OF_RANGE");
    expect_message(decimal_ansi, "123.45 cannot be represented as Decimal(4, 2)");
    auto decimal_ansi_negative = cast(decimal_fn, type_of(TYPE_DECIMAL128, 5, 2),
                                      decimal_column(5, 2, {-12345}), 4, 2, SparkEvalMode::ANSI, 1);
    expect_error(decimal_ansi_negative, "NUMERIC_VALUE_OUT_OF_RANGE");
    expect_message(decimal_ansi_negative, "-123.45 cannot be represented as Decimal(4, 2)");

    // The HALF_UP rescale to the target scale can itself overflow: 2.675 -> 2.68 fits, 999.995 -> 1000.00
    // does not (Spark prints the source Decimal in the message).
    auto decimal_round = cast(decimal_fn, type_of(TYPE_DECIMAL128, 6, 3), decimal_column(6, 3, {2675}), 3, 2,
                              SparkEvalMode::LEGACY, 1);
    expect_row<int128_t>(decimal_round, 0, 268);
    auto decimal_round_overflow = cast(decimal_fn, type_of(TYPE_DECIMAL128, 6, 3),
                                       decimal_column(6, 3, {999995}), 4, 2, SparkEvalMode::LEGACY, 1);
    expect_row<int128_t>(decimal_round_overflow, 0, std::nullopt);
    auto decimal_round_overflow_ansi = cast(decimal_fn, type_of(TYPE_DECIMAL128, 6, 3),
                                            decimal_column(6, 3, {999995}), 4, 2, SparkEvalMode::ANSI, 1);
    expect_error(decimal_round_overflow_ansi, "NUMERIC_VALUE_OUT_OF_RANGE");
    expect_message(decimal_round_overflow_ansi, "999.995 cannot be represented as Decimal(4, 2)");

    // BIGINT source: 12 -> 12.00, 1234 -> 1234.00 does not fit.
    const auto bigint_fn = SparkMathFunctions::cast_decimal<TYPE_BIGINT>;
    auto bigint_legacy = cast(bigint_fn, type_of(TYPE_BIGINT), column_of<TYPE_BIGINT>({12, 1234, std::nullopt}), 4,
                              2, SparkEvalMode::LEGACY, 3);
    expect_row<int128_t>(bigint_legacy, 0, 1200);
    expect_row<int128_t>(bigint_legacy, 1, std::nullopt);
    expect_row<int128_t>(bigint_legacy, 2, std::nullopt);
    auto bigint_ansi_ok = cast(bigint_fn, type_of(TYPE_BIGINT), column_of<TYPE_BIGINT>({12}), 4, 2,
                               SparkEvalMode::ANSI, 1);
    expect_row<int128_t>(bigint_ansi_ok, 0, 1200);
    auto bigint_ansi = cast(bigint_fn, type_of(TYPE_BIGINT), column_of<TYPE_BIGINT>({1234}), 4, 2,
                            SparkEvalMode::ANSI, 1);
    expect_error(bigint_ansi, "NUMERIC_VALUE_OUT_OF_RANGE");
    expect_message(bigint_ansi, "1234 cannot be represented as Decimal(4, 2)");
    auto bigint_try_result = cast(bigint_fn, type_of(TYPE_BIGINT), column_of<TYPE_BIGINT>({1234}), 4, 2,
                                  SparkEvalMode::TRY, 1);
    expect_row<int128_t>(bigint_try_result, 0, std::nullopt);

    // DOUBLE source: via the Java decimal form, so 2.675 rounds HALF_UP to 2.68; NaN/Infinity are malformed
    // BigDecimal values and NULL in every mode.
    const double nan = std::numeric_limits<double>::quiet_NaN();
    const double infinity = std::numeric_limits<double>::infinity();
    const auto double_fn = SparkMathFunctions::cast_decimal<TYPE_DOUBLE>;
    auto double_legacy = cast(double_fn, type_of(TYPE_DOUBLE),
                              column_of<TYPE_DOUBLE>({12.34, 123.456, nan, infinity, std::nullopt}), 4, 2,
                              SparkEvalMode::LEGACY, 5);
    expect_row<int128_t>(double_legacy, 0, 1234);
    expect_row<int128_t>(double_legacy, 1, std::nullopt);
    expect_row<int128_t>(double_legacy, 2, std::nullopt);
    expect_row<int128_t>(double_legacy, 3, std::nullopt);
    expect_row<int128_t>(double_legacy, 4, std::nullopt);
    auto double_ansi_ok = cast(double_fn, type_of(TYPE_DOUBLE), column_of<TYPE_DOUBLE>({12.34}), 4, 2,
                               SparkEvalMode::ANSI, 1);
    expect_row<int128_t>(double_ansi_ok, 0, 1234);
    auto double_ansi = cast(double_fn, type_of(TYPE_DOUBLE), column_of<TYPE_DOUBLE>({123.456}), 4, 2,
                            SparkEvalMode::ANSI, 1);
    expect_error(double_ansi, "NUMERIC_VALUE_OUT_OF_RANGE");
    expect_message(double_ansi, "123.456 cannot be represented as Decimal(4, 2)");
    auto double_ansi_nan = cast(double_fn, type_of(TYPE_DOUBLE), column_of<TYPE_DOUBLE>({nan, infinity}), 4, 2,
                                SparkEvalMode::ANSI, 2);
    expect_row<int128_t>(double_ansi_nan, 0, std::nullopt);
    expect_row<int128_t>(double_ansi_nan, 1, std::nullopt);
    auto double_round = cast(double_fn, type_of(TYPE_DOUBLE), column_of<TYPE_DOUBLE>({2.675, 0.005}), 3, 2,
                             SparkEvalMode::LEGACY, 2);
    expect_row<int128_t>(double_round, 0, 268);
    expect_row<int128_t>(double_round, 1, 1); // 0.005 rounds HALF_UP to 0.01 at scale 2
    auto double_round_zero = cast(double_fn, type_of(TYPE_DOUBLE), column_of<TYPE_DOUBLE>({0.005}), 1, 1,
                                  SparkEvalMode::LEGACY, 1);
    expect_row<int128_t>(double_round_zero, 0, 0);
    auto double_round_overflow = cast(double_fn, type_of(TYPE_DOUBLE), column_of<TYPE_DOUBLE>({9.995}), 3, 2,
                                      SparkEvalMode::LEGACY, 1);
    expect_row<int128_t>(double_round_overflow, 0, std::nullopt);
    auto double_round_overflow_ansi = cast(double_fn, type_of(TYPE_DOUBLE), column_of<TYPE_DOUBLE>({9.995}), 3, 2,
                                           SparkEvalMode::ANSI, 1);
    expect_error(double_round_overflow_ansi, "NUMERIC_VALUE_OUT_OF_RANGE");
    expect_message(double_round_overflow_ansi, "9.995 cannot be represented as Decimal(3, 2)");
}

TEST(SparkAnsiMathTest, castDecimalReturnFamily) {
    // The FE overrides the registered DECIMAL128 return type with the cast target DECIMAL(p, s), so the backend
    // must build the column in the target's concrete family (DECIMAL32/64/128). Returning a DECIMAL128 column
    // under a narrower slot made a constant expression come back as alternating rows through the exchange
    // (12.340, 0.000, 12.340, ...): the slot width split every int128 into its low and high 64-bit halves.
    // Reproduced on the port41 cluster with `SELECT cast(5.5 as decimal(10, 3)) FROM (SELECT 1 FROM diff_t
    // LIMIT 8)`. A 256-row constant chunk keeps the multi-row shape of the regression.
    constexpr size_t kRows = 256;
    const auto double_fn = SparkMathFunctions::cast_decimal<TYPE_DOUBLE>;
    auto run = [&](const FunctionContext::TypeDesc& return_type) {
        std::vector<std::optional<double>> values(kRows, 12.34);
        return call(double_fn,
                    {type_of(TYPE_DOUBLE), type_of(TYPE_INT), type_of(TYPE_INT), type_of(TYPE_TINYINT)}, return_type,
                    {column_of<TYPE_DOUBLE>(values), column_of<TYPE_INT>({return_type.precision}),
                     column_of<TYPE_INT>({return_type.scale}), mode_column(SparkEvalMode::LEGACY, kRows)});
    };
    auto decimal32 = run(type_of(TYPE_DECIMAL32, 4, 2));
    ASSERT_TRUE(decimal32.status.ok()) << decimal32.status.message();
    ASSERT_EQ(kRows, decimal32.column->size());
    EXPECT_EQ(sizeof(int32_t), decimal32.column->type_size());
    for (size_t row = 0; row < kRows; ++row) {
        expect_row<int32_t>(decimal32, row, 1234);
    }
    auto decimal64 = run(type_of(TYPE_DECIMAL64, 15, 2));
    ASSERT_TRUE(decimal64.status.ok()) << decimal64.status.message();
    EXPECT_EQ(sizeof(int64_t), decimal64.column->type_size());
    for (size_t row = 0; row < kRows; ++row) {
        expect_row<int64_t>(decimal64, row, 1234);
    }
    auto decimal128 = run(type_of(TYPE_DECIMAL128, 30, 2));
    ASSERT_TRUE(decimal128.status.ok()) << decimal128.status.message();
    EXPECT_EQ(sizeof(int128_t), decimal128.column->type_size());
    for (size_t row = 0; row < kRows; ++row) {
        expect_row<int128_t>(decimal128, row, 1234);
    }
    // Only an explicit `decimal256(p, s)` target pins the DECIMAL256 family with p <= 38 (`decimal(p, s)` above
    // 38 digits stays on the native cast); the column still has to use its 32 byte slot.
    auto decimal256 = run(type_of(TYPE_DECIMAL256, 10, 3));
    ASSERT_TRUE(decimal256.status.ok()) << decimal256.status.message();
    EXPECT_EQ(sizeof(int256_t), decimal256.column->type_size());
    for (size_t row = 0; row < kRows; ++row) {
        expect_row<int256_t>(decimal256, row, int256_t(12340));
    }

    // The BIGINT source follows the same family rule.
    const auto bigint_fn = SparkMathFunctions::cast_decimal<TYPE_BIGINT>;
    std::vector<std::optional<int64_t>> values(kRows, 12);
    auto bigint32 = call(bigint_fn,
                         {type_of(TYPE_BIGINT), type_of(TYPE_INT), type_of(TYPE_INT), type_of(TYPE_TINYINT)},
                         type_of(TYPE_DECIMAL32, 4, 2),
                         {column_of<TYPE_BIGINT>(values), column_of<TYPE_INT>({4}), column_of<TYPE_INT>({2}),
                          mode_column(SparkEvalMode::LEGACY, kRows)});
    ASSERT_TRUE(bigint32.status.ok()) << bigint32.status.message();
    EXPECT_EQ(sizeof(int32_t), bigint32.column->type_size());
    for (size_t row = 0; row < kRows; ++row) {
        expect_row<int32_t>(bigint32, row, 1200);
    }
}

// ---- aggregates ----

namespace {

// The aggregator unpacks a constant argument into a regular column before it reaches the aggregate
// (Aggregator::evaluate_agg_input_column), so the eval_mode column an aggregate sees is NOT a ConstColumn.
// The single-state path of the nullable wrapper used to forward only the first column, which is why the
// aggregates are registered through the variadic wrapper and read the mode with `ctx->get_num_args() > 1`.
ColumnPtr aggregate_mode_column(SparkEvalMode mode, size_t size) {
    auto column = Int8Column::create();
    for (size_t i = 0; i < size; ++i) {
        column->append(static_cast<int8_t>(mode));
    }
    return column;
}

CallResult finalize_aggregate(FunctionContext* ctx, const AggregateFunction* func, ManagedAggrState* state,
                              MutableColumnPtr result) {
    func->finalize_to_column(ctx, state->state(), result.get());
    if (ctx->has_error()) {
        return CallResult{Status::InternalError(ctx->error_msg()), nullptr};
    }
    return CallResult{Status::OK(), std::move(result)};
}

CallResult run_integer_sum(const std::vector<int64_t>& values, SparkEvalMode mode) {
    const auto* func = get_aggregate_function("spark_sum", TYPE_BIGINT, TYPE_BIGINT, true,
                                              TFunctionBinaryType::BUILTIN, 3);
    if (func == nullptr) {
        return CallResult{Status::NotFound("spark_sum(BIGINT) is not registered"), nullptr};
    }
    std::unique_ptr<FunctionContext> ctx(FunctionContext::create_test_context(
            {type_of(TYPE_BIGINT), type_of(TYPE_TINYINT)}, type_of(TYPE_BIGINT)));
    auto state = ManagedAggrState::create(ctx.get(), func);
    auto input = column_of<TYPE_BIGINT>(std::vector<std::optional<int64_t>>(values.begin(), values.end()));
    ColumnPtr mode_col = aggregate_mode_column(mode, values.size());
    const Column* columns[2] = {input.get(), mode_col.get()};
    func->update_batch_single_state(ctx.get(), values.size(), columns, state->state());
    auto data = RunTimeColumnType<TYPE_BIGINT>::create();
    auto nulls = NullColumn::create();
    return finalize_aggregate(ctx.get(), func, state.get(), NullableColumn::create(std::move(data), std::move(nulls)));
}

CallResult run_decimal_sum(const std::vector<int128_t>& values, int precision, int scale, SparkEvalMode mode) {
    const auto* func = get_aggregate_function("spark_sum", TYPE_DECIMAL128, TYPE_DECIMAL128, true,
                                              TFunctionBinaryType::BUILTIN, 3);
    if (func == nullptr) {
        return CallResult{Status::NotFound("spark_sum(DECIMAL128) is not registered"), nullptr};
    }
    std::unique_ptr<FunctionContext> ctx(FunctionContext::create_test_context(
            {type_of(TYPE_DECIMAL128, precision, scale), type_of(TYPE_TINYINT)},
            type_of(TYPE_DECIMAL128, std::min(precision + 10, 38), scale)));
    auto state = ManagedAggrState::create(ctx.get(), func);
    auto input = decimal_column(precision, scale, std::vector<std::optional<int128_t>>(values.begin(), values.end()));
    ColumnPtr mode_col = aggregate_mode_column(mode, values.size());
    const Column* columns[2] = {input.get(), mode_col.get()};
    func->update_batch_single_state(ctx.get(), values.size(), columns, state->state());
    auto data = RunTimeColumnType<TYPE_DECIMAL128>::create(ctx->get_return_type().precision,
                                                           ctx->get_return_type().scale);
    auto nulls = NullColumn::create();
    return finalize_aggregate(ctx.get(), func, state.get(), NullableColumn::create(std::move(data), std::move(nulls)));
}

CallResult run_decimal_avg(const std::vector<int128_t>& values, int precision, int scale, SparkEvalMode mode) {
    const auto* func = get_aggregate_function("spark_avg", TYPE_DECIMAL128, TYPE_DECIMAL128, true,
                                              TFunctionBinaryType::BUILTIN, 3);
    if (func == nullptr) {
        return CallResult{Status::NotFound("spark_avg(DECIMAL128) is not registered"), nullptr};
    }
    std::unique_ptr<FunctionContext> ctx(FunctionContext::create_test_context(
            {type_of(TYPE_DECIMAL128, precision, scale), type_of(TYPE_TINYINT)},
            type_of(TYPE_DECIMAL128, std::min(precision + 4, 38), std::min(scale + 4, 38))));
    auto state = ManagedAggrState::create(ctx.get(), func);
    auto input = decimal_column(precision, scale, std::vector<std::optional<int128_t>>(values.begin(), values.end()));
    ColumnPtr mode_col = aggregate_mode_column(mode, values.size());
    const Column* columns[2] = {input.get(), mode_col.get()};
    func->update_batch_single_state(ctx.get(), values.size(), columns, state->state());
    auto data = RunTimeColumnType<TYPE_DECIMAL128>::create(ctx->get_return_type().precision,
                                                           ctx->get_return_type().scale);
    auto nulls = NullColumn::create();
    return finalize_aggregate(ctx.get(), func, state.get(), NullableColumn::create(std::move(data), std::move(nulls)));
}

} // namespace

TEST(SparkAnsiAggregateTest, integerSum) {
    auto legacy = run_integer_sum({kInt64Max, 1}, SparkEvalMode::LEGACY);
    expect_row<int64_t>(legacy, 0, kInt64Min);
    auto ansi = run_integer_sum({kInt64Max, 1}, SparkEvalMode::ANSI);
    expect_error(ansi, "ARITHMETIC_OVERFLOW");
    auto try_result = run_integer_sum({kInt64Max, 1}, SparkEvalMode::TRY);
    expect_row<int64_t>(try_result, 0, std::nullopt);
    auto normal = run_integer_sum({1, 2, 3}, SparkEvalMode::ANSI);
    expect_row<int64_t>(normal, 0, 6);
}

TEST(SparkAnsiAggregateTest, decimalSumOverflow) {
    const int128_t max38 = spark_decimal_pow10(38) - 1;
    auto legacy = run_decimal_sum({max38, 1}, 38, 0, SparkEvalMode::LEGACY);
    expect_row<int128_t>(legacy, 0, std::nullopt);
    auto ansi = run_decimal_sum({max38, 1}, 38, 0, SparkEvalMode::ANSI);
    expect_error(ansi, "NUMERIC_VALUE_OUT_OF_RANGE");
    auto try_result = run_decimal_sum({max38, 1}, 38, 0, SparkEvalMode::TRY);
    expect_row<int128_t>(try_result, 0, std::nullopt);
}

TEST(SparkAnsiAggregateTest, decimalAvgOverflow) {
    const int128_t max38 = spark_decimal_pow10(38) - 1;
    auto legacy = run_decimal_avg({max38, max38}, 38, 0, SparkEvalMode::LEGACY);
    expect_row<int128_t>(legacy, 0, std::nullopt);
    auto ansi = run_decimal_avg({max38, max38}, 38, 0, SparkEvalMode::ANSI);
    expect_error(ansi, "NUMERIC_VALUE_OUT_OF_RANGE");
}

// ---------------------------------------------------------------------------------------------------------
// Audit of batch 3+4 (drafts-p2/audit-b3-fable.md)
// ---------------------------------------------------------------------------------------------------------

namespace {

// The merge order "empty partial first, overflowing partial second", through the nullable wrapper and a
// non-nullable intermediate column: that is what the final stage sees for a NOT NULL input when one fragment
// instance read no row (the wrapper serializes such a state through the nested function, not as NULL).
template <typename UpdatePartial>
CallResult merge_after_empty_partial(const AggregateFunction* func, FunctionContext* ctx, UpdatePartial&& update,
                                     MutableColumnPtr result) {
    MutableColumnPtr serde = BinaryColumn::create();
    auto empty = ManagedAggrState::create(ctx, func);
    func->serialize_to_column(ctx, empty->state(), serde.get());
    auto partial = ManagedAggrState::create(ctx, func);
    update(partial->state());
    func->serialize_to_column(ctx, partial->state(), serde.get());

    auto merged = ManagedAggrState::create(ctx, func);
    func->merge(ctx, serde.get(), merged->state(), 0);
    func->merge(ctx, serde.get(), merged->state(), 1);
    return finalize_aggregate(ctx, func, merged.get(), std::move(result));
}

// One window frame over every row of the input, read back through get_values() as the analytic operator does.
// Returns the error the context latched, or the two-row result column.
CallResult run_window_frame(const AggregateFunction* func, FunctionContext* ctx, const Column** columns,
                            int64_t num_rows, MutableColumnPtr data) {
    auto state = ManagedAggrState::create(ctx, func);
    func->update_batch_single_state_with_frame(ctx, state->state(), columns, 0, num_rows, 0, num_rows);
    data->resize(num_rows);
    auto nulls = NullColumn::create();
    nulls->resize(num_rows);
    MutableColumnPtr result = NullableColumn::create(std::move(data), std::move(nulls));
    func->get_values(ctx, state->state(), result.get(), 0, num_rows);
    if (ctx->has_error()) {
        return CallResult{Status::InternalError(ctx->error_msg()), nullptr};
    }
    return CallResult{Status::OK(), std::move(result)};
}

} // namespace

// F-5. conv(): |toBase| == 1 is outside [2, 36] like 0 is, so the result is NULL (NumberConverter.convert).
//
// Red before the fix: only toBase == 0 was rejected, and the digit loop `digits /= base` never terminates with a
// base of 1 while it writes below the 80 byte stack buffer: this test did not fail an assertion, it hung /
// crashed the test binary. (A zero value did not reach the loop and returned "0" instead of NULL.)
TEST(SparkAnsiMathTest, convRejectsARadixOfOne) {
    const auto arg_types = std::vector<FunctionContext::TypeDesc>{type_of(TYPE_VARCHAR), type_of(TYPE_TINYINT),
                                                                  type_of(TYPE_TINYINT), type_of(TYPE_TINYINT)};
    for (SparkEvalMode mode : {SparkEvalMode::LEGACY, SparkEvalMode::ANSI, SparkEvalMode::TRY}) {
        auto zero = call(SparkMathFunctions::conv, arg_types, type_of(TYPE_VARCHAR),
                         {binary_column({"0", "0"}), column_of<TYPE_TINYINT>({10, 10}),
                          column_of<TYPE_TINYINT>({1, -1}), mode_column(mode, 2)});
        expect_string_row(zero, 0, std::nullopt);
        expect_string_row(zero, 1, std::nullopt);
        auto result = call(SparkMathFunctions::conv, arg_types, type_of(TYPE_VARCHAR),
                           {binary_column({"5", "5", "5", "5", "5"}), column_of<TYPE_TINYINT>({10, 10, 1, 10, 10}),
                            column_of<TYPE_TINYINT>({1, -1, 10, 2, -2}), mode_column(mode, 5)});
        expect_string_row(result, 0, std::nullopt);
        expect_string_row(result, 1, std::nullopt);
        expect_string_row(result, 2, std::nullopt); // fromBase 1
        expect_string_row(result, 3, "101");        // the smallest valid radix still converts
        expect_string_row(result, 4, "101");
    }
}

// F-6. ANSI / TRY CAST(DOUBLE AS TINYINT/SMALLINT/INT) tests the truncated value, as Spark does
// (DoubleExactNumeric.toInt: floor(x) <= MAX && ceil(x) >= MIN): a fraction beyond the bound is not an overflow.
//
// Red before the fix: the raw value was compared, so 2147483647.5, -2147483648.5, 127.9 and -128.9 raised
// CAST_OVERFLOW (NULL in TRY) although Spark returns the bound.
TEST(SparkAnsiCastIntegralTest, fromDoubleAnsiChecksTheTruncatedValue) {
    const auto arg_types = std::vector<FunctionContext::TypeDesc>{type_of(TYPE_DOUBLE), type_of(TYPE_TINYINT)};
    for (SparkEvalMode mode : {SparkEvalMode::ANSI, SparkEvalMode::TRY}) {
        auto ints = call(SparkMathFunctions::cast_integral<TYPE_INT, TYPE_DOUBLE>, arg_types, type_of(TYPE_INT),
                         {column_of<TYPE_DOUBLE>({2147483647.5, -2147483648.5, 2147483647.0, -2147483648.0}),
                          mode_column(mode, 4)});
        expect_row<int32_t>(ints, 0, kInt32Max);
        expect_row<int32_t>(ints, 1, kInt32Min);
        expect_row<int32_t>(ints, 2, kInt32Max);
        expect_row<int32_t>(ints, 3, kInt32Min);
        auto tiny = call(SparkMathFunctions::cast_integral<TYPE_TINYINT, TYPE_DOUBLE>, arg_types,
                         type_of(TYPE_TINYINT),
                         {column_of<TYPE_DOUBLE>({127.9, -128.9, -0.5}), mode_column(mode, 3)});
        expect_row<int8_t>(tiny, 0, 127);
        expect_row<int8_t>(tiny, 1, -128);
        expect_row<int8_t>(tiny, 2, 0);
    }
    // The first values whose integral part leaves the range still overflow.
    for (double value : {2147483648.0, -2147483649.0, std::numeric_limits<double>::infinity(),
                         -std::numeric_limits<double>::infinity()}) {
        auto ansi = call(SparkMathFunctions::cast_integral<TYPE_INT, TYPE_DOUBLE>, arg_types, type_of(TYPE_INT),
                         {column_of<TYPE_DOUBLE>({value}), mode_column(SparkEvalMode::ANSI)});
        expect_error(ansi, "CAST_OVERFLOW");
        auto try_result = call(SparkMathFunctions::cast_integral<TYPE_INT, TYPE_DOUBLE>, arg_types,
                               type_of(TYPE_INT), {column_of<TYPE_DOUBLE>({value}), mode_column(SparkEvalMode::TRY)});
        expect_row<int32_t>(try_result, 0, std::nullopt);
    }
    for (double value : {128.0, -129.0}) {
        auto ansi = call(SparkMathFunctions::cast_integral<TYPE_TINYINT, TYPE_DOUBLE>, arg_types,
                         type_of(TYPE_TINYINT), {column_of<TYPE_DOUBLE>({value}), mode_column(SparkEvalMode::ANSI)});
        expect_error(ansi, "CAST_OVERFLOW");
    }
}

// F-8. The batch paths of `%` and `div` resize the result without initializing it, so every row has to be
// written, including a row that is NULL because of an operand and whose (ignored) divisor value is 0.
//
// Red before the fix (best effort): such a row was skipped and kept whatever the allocator handed out. The test
// first fills and frees a buffer of the result's size so that the reused block is not zero; a fresh zero page
// can still hide the defect, so MSAN/valgrind (or reading integral_remainder_batch / int_divide_batch) is the
// authoritative check.
TEST(SparkAnsiArithmeticTest, batchRemainderAndDivideWriteTheRowsBehindANullOperand) {
    constexpr size_t kRows = 1024;
    // NULL divisor rows: the data column of a NULL row holds 0, exactly what ColumnBuilder::append_null stores.
    std::vector<std::optional<int64_t>> dividends;
    std::vector<std::optional<int64_t>> divisors;
    for (size_t i = 0; i < kRows; ++i) {
        dividends.emplace_back(static_cast<int64_t>(i) + 7);
        if (i % 2 == 0) {
            divisors.emplace_back(std::nullopt);
        } else {
            divisors.emplace_back(3);
        }
    }
    const auto arg_types = std::vector<FunctionContext::TypeDesc>{type_of(TYPE_BIGINT), type_of(TYPE_BIGINT),
                                                                  type_of(TYPE_TINYINT)};
    const SparkFn functions[] = {SparkMathFunctions::spark_remainder<TYPE_BIGINT>,
                                 SparkMathFunctions::spark_int_divide};
    for (SparkFn fn : functions) {
        for (SparkEvalMode mode : {SparkEvalMode::LEGACY, SparkEvalMode::ANSI, SparkEvalMode::TRY}) {
            ColumnPtr left = column_of<TYPE_BIGINT>(dividends);
            ColumnPtr right = column_of<TYPE_BIGINT>(divisors);
            {
                auto poison = Int64Column::create();
                poison->resize(kRows);
                for (size_t i = 0; i < kRows; ++i) {
                    poison->get_data()[i] = 0x5A5A5A5A5A5A5A5ALL;
                }
            }
            auto result = call(fn, arg_types, type_of(TYPE_BIGINT), {left, right, mode_column(mode, kRows)});
            // A NULL operand never raises, in ANSI mode either.
            ASSERT_TRUE(result.status.ok()) << result.status.message();
            ASSERT_TRUE(result.column->is_nullable());
            const auto* nullable = down_cast<const NullableColumn*>(result.column.get());
            const auto* data = down_cast<const Int64Column*>(nullable->data_column().get());
            for (size_t i = 0; i < kRows; ++i) {
                if (i % 2 == 0) {
                    ASSERT_TRUE(result.column->is_null(i)) << "row " << i;
                    ASSERT_EQ(0, data->get_data()[i]) << "row " << i;
                } else {
                    ASSERT_FALSE(result.column->is_null(i)) << "row " << i;
                }
            }
        }
    }
}

// F-9. An empty partial state must not pin the eval_mode of the final state.
//
// Red before the fix: a state that never saw a row serialized LEGACY as its mode and merge() took the mode of
// the first state it saw, so with the empty state first the ANSI overflow was returned wrapped
// (-9223372036854775808) / as NULL instead of raising, and the TRY sum was not NULL.
TEST(SparkAnsiAggregateTest, emptyPartialStateDoesNotPinTheEvalMode) {
    const int128_t max38 = spark_decimal_pow10(38) - 1;
    for (SparkEvalMode mode : {SparkEvalMode::ANSI, SparkEvalMode::TRY}) {
        SCOPED_TRACE(::testing::Message() << "mode " << static_cast<int>(mode));
        // integer sum
        {
            const auto* func = get_aggregate_function("spark_sum", TYPE_BIGINT, TYPE_BIGINT, true,
                                                      TFunctionBinaryType::BUILTIN, 3);
            ASSERT_NE(nullptr, func);
            std::unique_ptr<FunctionContext> ctx(FunctionContext::create_test_context(
                    {type_of(TYPE_BIGINT), type_of(TYPE_TINYINT)}, type_of(TYPE_BIGINT)));
            auto input = column_of<TYPE_BIGINT>({kInt64Max, 1});
            ColumnPtr mode_col = aggregate_mode_column(mode, 2);
            const Column* columns[2] = {input.get(), mode_col.get()};
            auto result = merge_after_empty_partial(
                    func, ctx.get(),
                    [&](AggDataPtr state) { func->update_batch_single_state(ctx.get(), 2, columns, state); },
                    NullableColumn::create(Int64Column::create(), NullColumn::create()));
            if (mode == SparkEvalMode::ANSI) {
                expect_error(result, "ARITHMETIC_OVERFLOW");
            } else {
                expect_row<int64_t>(result, 0, std::nullopt);
            }
        }
        // decimal sum: only ANSI differs from LEGACY (both LEGACY and TRY return NULL on overflow)
        if (mode == SparkEvalMode::ANSI) {
            const auto* func = get_aggregate_function("spark_sum", TYPE_DECIMAL128, TYPE_DECIMAL128, true,
                                                      TFunctionBinaryType::BUILTIN, 3);
            ASSERT_NE(nullptr, func);
            std::unique_ptr<FunctionContext> ctx(FunctionContext::create_test_context(
                    {type_of(TYPE_DECIMAL128, 38, 0), type_of(TYPE_TINYINT)}, type_of(TYPE_DECIMAL128, 38, 0)));
            auto input = decimal_column(38, 0, {max38, 1});
            ColumnPtr mode_col = aggregate_mode_column(mode, 2);
            const Column* columns[2] = {input.get(), mode_col.get()};
            auto result = merge_after_empty_partial(
                    func, ctx.get(),
                    [&](AggDataPtr state) { func->update_batch_single_state(ctx.get(), 2, columns, state); },
                    NullableColumn::create(RunTimeColumnType<TYPE_DECIMAL128>::create(38, 0), NullColumn::create()));
            expect_error(result, "NUMERIC_VALUE_OUT_OF_RANGE");
        }
        // decimal avg
        if (mode == SparkEvalMode::ANSI) {
            const auto* func = get_aggregate_function("spark_avg", TYPE_DECIMAL128, TYPE_DECIMAL128, true,
                                                      TFunctionBinaryType::BUILTIN, 3);
            ASSERT_NE(nullptr, func);
            std::unique_ptr<FunctionContext> ctx(FunctionContext::create_test_context(
                    {type_of(TYPE_DECIMAL128, 38, 0), type_of(TYPE_TINYINT)}, type_of(TYPE_DECIMAL128, 38, 4)));
            auto input = decimal_column(38, 0, {max38, max38});
            ColumnPtr mode_col = aggregate_mode_column(mode, 2);
            const Column* columns[2] = {input.get(), mode_col.get()};
            auto result = merge_after_empty_partial(
                    func, ctx.get(),
                    [&](AggDataPtr state) { func->update_batch_single_state(ctx.get(), 2, columns, state); },
                    NullableColumn::create(RunTimeColumnType<TYPE_DECIMAL128>::create(38, 4), NullColumn::create()));
            expect_error(result, "NUMERIC_VALUE_OUT_OF_RANGE");
        }
    }
}

// F-10. The window path reads the frame through get_values(), not finalize_to_column(): an ANSI overflow of the
// frame has to raise there as well.
//
// Red before the fix: get_values() wrote the wrapped sum (integer) / 0 (DECIMAL sum and avg) and latched no
// error, so `sum(x) over (...)` returned a wrong value in ANSI mode instead of failing like Spark.
TEST(SparkAnsiAggregateTest, windowFrameOverflowRaisesInAnsi) {
    const int128_t max38 = spark_decimal_pow10(38) - 1;
    // integer sum: ANSI raises, LEGACY wraps, TRY is NULL
    {
        const auto* func = get_aggregate_function("spark_sum", TYPE_BIGINT, TYPE_BIGINT, true,
                                                  TFunctionBinaryType::BUILTIN, 3);
        ASSERT_NE(nullptr, func);
        auto input = column_of<TYPE_BIGINT>({kInt64Max, 1});
        for (SparkEvalMode mode : {SparkEvalMode::LEGACY, SparkEvalMode::ANSI, SparkEvalMode::TRY}) {
            std::unique_ptr<FunctionContext> ctx(FunctionContext::create_test_context(
                    {type_of(TYPE_BIGINT), type_of(TYPE_TINYINT)}, type_of(TYPE_BIGINT)));
            ColumnPtr mode_col = aggregate_mode_column(mode, 2);
            const Column* columns[2] = {input.get(), mode_col.get()};
            auto result = run_window_frame(func, ctx.get(), columns, 2, Int64Column::create());
            if (mode == SparkEvalMode::ANSI) {
                expect_error(result, "ARITHMETIC_OVERFLOW");
            } else if (mode == SparkEvalMode::LEGACY) {
                expect_row<int64_t>(result, 0, kInt64Min);
                expect_row<int64_t>(result, 1, kInt64Min);
            } else {
                expect_row<int64_t>(result, 0, std::nullopt);
                expect_row<int64_t>(result, 1, std::nullopt);
            }
        }
        // a frame that fits does not raise in ANSI mode
        std::unique_ptr<FunctionContext> ctx(FunctionContext::create_test_context(
                {type_of(TYPE_BIGINT), type_of(TYPE_TINYINT)}, type_of(TYPE_BIGINT)));
        auto small = column_of<TYPE_BIGINT>({1, 2});
        ColumnPtr mode_col = aggregate_mode_column(SparkEvalMode::ANSI, 2);
        const Column* columns[2] = {small.get(), mode_col.get()};
        auto result = run_window_frame(func, ctx.get(), columns, 2, Int64Column::create());
        expect_row<int64_t>(result, 0, 3);
        expect_row<int64_t>(result, 1, 3);
    }
    // decimal sum
    {
        const auto* func = get_aggregate_function("spark_sum", TYPE_DECIMAL128, TYPE_DECIMAL128, true,
                                                  TFunctionBinaryType::BUILTIN, 3);
        ASSERT_NE(nullptr, func);
        auto input = decimal_column(38, 0, {max38, 1});
        for (SparkEvalMode mode : {SparkEvalMode::LEGACY, SparkEvalMode::ANSI}) {
            std::unique_ptr<FunctionContext> ctx(FunctionContext::create_test_context(
                    {type_of(TYPE_DECIMAL128, 38, 0), type_of(TYPE_TINYINT)}, type_of(TYPE_DECIMAL128, 38, 0)));
            ColumnPtr mode_col = aggregate_mode_column(mode, 2);
            const Column* columns[2] = {input.get(), mode_col.get()};
            auto result = run_window_frame(func, ctx.get(), columns, 2,
                                           RunTimeColumnType<TYPE_DECIMAL128>::create(38, 0));
            if (mode == SparkEvalMode::ANSI) {
                expect_error(result, "NUMERIC_VALUE_OUT_OF_RANGE");
            } else {
                expect_row<int128_t>(result, 0, std::nullopt);
            }
        }
    }
    // decimal avg
    {
        const auto* func = get_aggregate_function("spark_avg", TYPE_DECIMAL128, TYPE_DECIMAL128, true,
                                                  TFunctionBinaryType::BUILTIN, 3);
        ASSERT_NE(nullptr, func);
        auto input = decimal_column(38, 0, {max38, max38});
        for (SparkEvalMode mode : {SparkEvalMode::LEGACY, SparkEvalMode::ANSI}) {
            std::unique_ptr<FunctionContext> ctx(FunctionContext::create_test_context(
                    {type_of(TYPE_DECIMAL128, 38, 0), type_of(TYPE_TINYINT)}, type_of(TYPE_DECIMAL128, 38, 4)));
            ColumnPtr mode_col = aggregate_mode_column(mode, 2);
            const Column* columns[2] = {input.get(), mode_col.get()};
            auto result = run_window_frame(func, ctx.get(), columns, 2,
                                           RunTimeColumnType<TYPE_DECIMAL128>::create(38, 4));
            if (mode == SparkEvalMode::ANSI) {
                expect_error(result, "NUMERIC_VALUE_OUT_OF_RANGE");
            } else {
                expect_row<int128_t>(result, 0, std::nullopt);
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------------------
// Review round 1 of batch 3 (R1): DECIMAL + - * / at Spark's adjusted result type
// ---------------------------------------------------------------------------------------------------------

namespace {

int128_t int128_of(const std::string& digits) {
    int128_t value = 0;
    size_t pos = 0;
    const bool negative = !digits.empty() && digits[0] == '-';
    if (negative) {
        ++pos;
    }
    for (; pos < digits.size(); ++pos) {
        value = value * 10 + (digits[pos] - '0');
    }
    return negative ? -value : value;
}

CallResult call_decimal_arithmetic(SparkFn fn, int left_precision, int left_scale,
                                   const std::vector<std::optional<int128_t>>& left, int right_precision,
                                   int right_scale, const std::vector<std::optional<int128_t>>& right,
                                   const FunctionContext::TypeDesc& return_type, SparkEvalMode mode) {
    return call(fn,
                {type_of(TYPE_DECIMAL128, left_precision, left_scale),
                 type_of(TYPE_DECIMAL128, right_precision, right_scale), type_of(TYPE_TINYINT)},
                return_type,
                {decimal_column(left_precision, left_scale, left), decimal_column(right_precision, right_scale, right),
                 mode_column(mode, left.size())});
}

} // namespace

// Every expected value was measured on Spark 3.5.2 and 4.2.0 (spark-sql, both ANSI settings give the same
// value where no error is involved):
//   cast(10 as decimal(38,10)) / cast(3 as decimal(38,10))      decimal(38,6)   3.333333
//   cast(2 as decimal(38,10))  / cast(3 as decimal(38,10))                      0.666667
//   cast(-2 as decimal(38,10)) / cast(3 as decimal(38,10))                     -0.666667
//   cast(1 as decimal(38,18))  / cast(7 as decimal(38,18))      decimal(38,6)   0.142857
//   cast(1 as decimal(10,2))   / cast(3 as decimal(10,2))       decimal(23,13)  0.3333333333333
//   cast(1 as decimal(38,10))  / cast(0 as decimal(38,10))      NULL with ansi=false, [DIVIDE_BY_ZERO] with ansi=true
//   cast('12345678901234567890123456789012' as decimal(38,6)) / cast('0.000001' as decimal(38,6))
//                                           NULL with ansi=false, [NUMERIC_VALUE_OUT_OF_RANGE] with ansi=true
// Before this fix the FE typed the first row decimal(38,38) and wrapped the native division (12 fractional
// digits) in spark_decimal_div_check: 3.333333333333 does not fit decimal(38,38), so LEGACY returned NULL and
// ANSI raised; decimal(10,2) / decimal(10,2) came back as 0.3333333300000. spark_decimal_divide did not exist.
TEST(SparkAnsiArithmeticTest, decimalDivideUsesTheSparkResultScale) {
    const int128_t scale10 = get_scale_factor<int128_t>(10);
    const int128_t scale18 = get_scale_factor<int128_t>(18);
    for (SparkEvalMode mode : {SparkEvalMode::LEGACY, SparkEvalMode::ANSI, SparkEvalMode::TRY}) {
        auto wide = call_decimal_arithmetic(SparkMathFunctions::decimal_divide, 38, 10,
                                            {10 * scale10, 2 * scale10, -2 * scale10, std::nullopt, 10 * scale10},
                                            38, 10, {3 * scale10, 3 * scale10, 3 * scale10, 3 * scale10, std::nullopt},
                                            type_of(TYPE_DECIMAL128, 38, 6), mode);
        expect_row<int128_t>(wide, 0, 3333333);
        expect_row<int128_t>(wide, 1, 666667);
        expect_row<int128_t>(wide, 2, -666667);
        expect_row<int128_t>(wide, 3, std::nullopt);
        expect_row<int128_t>(wide, 4, std::nullopt);

        auto seventh = call_decimal_arithmetic(SparkMathFunctions::decimal_divide, 38, 18, {scale18}, 38, 18,
                                               {7 * scale18}, type_of(TYPE_DECIMAL128, 38, 6), mode);
        expect_row<int128_t>(seventh, 0, 142857);

        auto narrow = call_decimal_arithmetic(SparkMathFunctions::decimal_divide, 10, 2, {100}, 10, 2, {300},
                                              type_of(TYPE_DECIMAL128, 23, 13), mode);
        expect_row<int128_t>(narrow, 0, int128_of("3333333333333"));
    }

    // 1.00 / 3 with decimal(4,2) / decimal(2,0) is a decimal(8,6): the FE pins the DECIMAL32 family and the
    // column has to be built in it (the type rule is Spark's source, the value 0.333333 follows from it).
    auto decimal32 = call_decimal_arithmetic(SparkMathFunctions::decimal_divide, 4, 2, {100, -100}, 2, 0, {3, 3},
                                             type_of(TYPE_DECIMAL32, 8, 6), SparkEvalMode::ANSI);
    ASSERT_TRUE(decimal32.status.ok()) << decimal32.status.message();
    EXPECT_EQ(sizeof(int32_t), decimal32.column->type_size());
    expect_row<int32_t>(decimal32, 0, 333333);
    expect_row<int32_t>(decimal32, 1, -333333);

    // A zero divisor and an out of range quotient: NULL in LEGACY and TRY, the Spark error class in ANSI. The
    // out of range dividend (1.2e43 at the result scale) does not fit 128 bits, so it takes the 256 bit path.
    const int128_t huge = int128_of("12345678901234567890123456789012") * get_scale_factor<int128_t>(6);
    for (SparkEvalMode mode : {SparkEvalMode::LEGACY, SparkEvalMode::TRY}) {
        auto zero = call_decimal_arithmetic(SparkMathFunctions::decimal_divide, 38, 10, {scale10, 6 * scale10}, 38,
                                            10, {0, 3 * scale10}, type_of(TYPE_DECIMAL128, 38, 6), mode);
        expect_row<int128_t>(zero, 0, std::nullopt);
        expect_row<int128_t>(zero, 1, 2000000);
        auto overflow = call_decimal_arithmetic(SparkMathFunctions::decimal_divide, 38, 6, {huge}, 38, 6, {1},
                                                type_of(TYPE_DECIMAL128, 38, 6), mode);
        expect_row<int128_t>(overflow, 0, std::nullopt);
    }
    auto zero_ansi = call_decimal_arithmetic(SparkMathFunctions::decimal_divide, 38, 10, {scale10}, 38, 10, {0},
                                             type_of(TYPE_DECIMAL128, 38, 6), SparkEvalMode::ANSI);
    expect_error(zero_ansi, "DIVIDE_BY_ZERO");
    auto overflow_ansi = call_decimal_arithmetic(SparkMathFunctions::decimal_divide, 38, 6, {huge}, 38, 6, {1},
                                                 type_of(TYPE_DECIMAL128, 38, 6), SparkEvalMode::ANSI);
    expect_error(overflow_ansi, "NUMERIC_VALUE_OUT_OF_RANGE");
    // A NULL divisor next to a zero is not a division by zero.
    auto null_divisor = call_decimal_arithmetic(SparkMathFunctions::decimal_divide, 38, 10, {scale10}, 38, 10,
                                                {std::nullopt}, type_of(TYPE_DECIMAL128, 38, 6), SparkEvalMode::ANSI);
    expect_row<int128_t>(null_divisor, 0, std::nullopt);
}

// Measured on Spark 3.5.2 and 4.2.0 (spark-sql):
//   cast('100000000000000000000' as decimal(38,10)) * cast(1 as decimal(38,10))   decimal(38,6)
//                                                                         100000000000000000000.000000
//   cast('1.0000005' as decimal(38,10)) * cast(1 as decimal(38,10))               1.000001
//   cast('-1.0000005' as decimal(38,10)) * cast(1 as decimal(38,10))             -1.000001
//   cast('1.0000004' as decimal(38,10)) * cast(1 as decimal(38,10))               1.000000
//   cast('123456789012345678.123456789012345678' as decimal(38,18)) * cast('1.5' as decimal(38,18))
//                                                                         185185183518518517.185185
//   cast('100000000000000000000' as decimal(38,2)) + cast(1 as decimal(38,20))    decimal(38,6)
//                                                                         100000000000000000001.000000
//   cast('100000000000000000000' as decimal(38,2)) - cast('0.0000005' as decimal(38,20))
//                                                                         100000000000000000000.000000
//   cast('99999999999999999999999999999999' as decimal(38,6)) * cast(10000000 as decimal(38,6))
//                                           NULL with ansi=false, [NUMERIC_VALUE_OUT_OF_RANGE] with ansi=true
// Before this fix these ran the native operator at the unadjusted scale (20) in 128 bits: 1e20 at scale 20 is
// 1e40, the native result was NULL, and spark_decimal_check turned that into NULL (LEGACY) or an error (ANSI).
// spark_decimal_add/subtract/multiply did not exist.
TEST(SparkAnsiArithmeticTest, decimalAddSubtractMultiplyKeepTheIntegerDigitsAbove38) {
    const int128_t scale2 = get_scale_factor<int128_t>(2);
    const int128_t scale10 = get_scale_factor<int128_t>(10);
    const int128_t scale18 = get_scale_factor<int128_t>(18);
    const int128_t scale20 = get_scale_factor<int128_t>(20);
    const int128_t ten_pow_20 = get_scale_factor<int128_t>(20);
    for (SparkEvalMode mode : {SparkEvalMode::LEGACY, SparkEvalMode::ANSI, SparkEvalMode::TRY}) {
        auto product = call_decimal_arithmetic(
                SparkMathFunctions::decimal_multiply, 38, 10,
                {ten_pow_20 * scale10, int128_of("10000005000"), int128_of("-10000005000"),
                 int128_of("10000004000"), std::nullopt},
                38, 10, {scale10, scale10, scale10, scale10, scale10}, type_of(TYPE_DECIMAL128, 38, 6), mode);
        expect_row<int128_t>(product, 0, ten_pow_20 * 1000000);
        expect_row<int128_t>(product, 1, 1000001);
        expect_row<int128_t>(product, 2, -1000001);
        expect_row<int128_t>(product, 3, 1000000);
        expect_row<int128_t>(product, 4, std::nullopt);

        auto wide_product = call_decimal_arithmetic(SparkMathFunctions::decimal_multiply, 38, 18,
                                                    {int128_of("123456789012345678123456789012345678")}, 38, 18,
                                                    {15 * (scale18 / 10)}, type_of(TYPE_DECIMAL128, 38, 6), mode);
        expect_row<int128_t>(wide_product, 0, int128_of("185185183518518517185185"));

        auto sum = call_decimal_arithmetic(SparkMathFunctions::decimal_add, 38, 2, {ten_pow_20 * scale2}, 38, 20,
                                           {scale20}, type_of(TYPE_DECIMAL128, 38, 6), mode);
        expect_row<int128_t>(sum, 0, (ten_pow_20 + 1) * 1000000);

        // 99999999999999999999.9999995 rounds HALF_UP to 100000000000000000000.000000
        auto difference = call_decimal_arithmetic(SparkMathFunctions::decimal_subtract, 38, 2, {ten_pow_20 * scale2},
                                                  38, 20, {scale20 / 2000000}, type_of(TYPE_DECIMAL128, 38, 6), mode);
        expect_row<int128_t>(difference, 0, ten_pow_20 * 1000000);
    }

    const int128_t left = (get_scale_factor<int128_t>(32) - 1) * 1000000;
    const int128_t right = get_scale_factor<int128_t>(13);
    for (SparkEvalMode mode : {SparkEvalMode::LEGACY, SparkEvalMode::TRY}) {
        auto overflow = call_decimal_arithmetic(SparkMathFunctions::decimal_multiply, 38, 6, {left, 2000000}, 38, 6,
                                                {right, 3000000}, type_of(TYPE_DECIMAL128, 38, 6), mode);
        expect_row<int128_t>(overflow, 0, std::nullopt);
        expect_row<int128_t>(overflow, 1, 6000000);
    }
    auto overflow_ansi = call_decimal_arithmetic(SparkMathFunctions::decimal_multiply, 38, 6, {left}, 38, 6, {right},
                                                 type_of(TYPE_DECIMAL128, 38, 6), SparkEvalMode::ANSI);
    expect_error(overflow_ansi, "NUMERIC_VALUE_OUT_OF_RANGE");
}

// ---------------------------------------------------------------------------------------------------------
// Review round 1 of batch 3 (R4, R5, R10, R11, R12): the string conversions follow Spark's own grammars
// ---------------------------------------------------------------------------------------------------------

namespace {

CallResult call_string_cast(SparkFn fn, LogicalType target, const std::vector<std::optional<std::string>>& values,
                            SparkEvalMode mode) {
    return call(fn, {type_of(TYPE_VARCHAR), type_of(TYPE_TINYINT)}, type_of(target),
                {binary_column(values), mode_column(mode, values.size())});
}

} // namespace

// R5. Measured on Spark 3.5.2 and 4.2.0 (spark-sql, cast(... as date)): '2020', '2020-01', '2020-1',
// '2020-1-2', ' 2020-01-02 ', '2020-01-02T', '2020-01-02 xyz', '+2020-01-02' and '0000-01-01' are dates;
// '20200101', '2020-01-02x', '20-01-01', '2020-02-30' and '2020-01-' are NULL with ansi=false and
// [CAST_INVALID_INPUT] with ansi=true.
// Before the fix the function used the StarRocks date parser: '2020' and '2020-01' were NULL (an error in
// ANSI mode, the false alarm of R5) and '20200101' was 2020-01-01, so rows 0, 1, 2 and 9 of the first block
// fail, and the ANSI call on '20200101' succeeds.
TEST(SparkAnsiStringCastTest, stringToDateFollowsSparkStringToDate) {
    const std::vector<std::optional<std::string>> values = {
            "2020",        "2020-01",        "2020-1",      "2020-1-2",   " 2020-01-02 ", "2020-01-02T",
            "2020-01-02 xyz", "+2020-01-02", "0000-01-01", "20200101",   "2020-01-02x",  "20-01-01",
            "2020-02-30",  "2020-01-",       "",            "12345678-01-01"};
    for (SparkEvalMode mode : {SparkEvalMode::LEGACY, SparkEvalMode::TRY}) {
        auto result = call_string_cast(SparkStringFunctions::string_to_date, TYPE_DATE, values, mode);
        expect_date_row(result, 0, DateValue::create(2020, 1, 1));
        expect_date_row(result, 1, DateValue::create(2020, 1, 1));
        expect_date_row(result, 2, DateValue::create(2020, 1, 1));
        expect_date_row(result, 3, DateValue::create(2020, 1, 2));
        expect_date_row(result, 4, DateValue::create(2020, 1, 2));
        expect_date_row(result, 5, DateValue::create(2020, 1, 2));
        expect_date_row(result, 6, DateValue::create(2020, 1, 2));
        expect_date_row(result, 7, DateValue::create(2020, 1, 2));
        expect_date_row(result, 8, DateValue::create(0, 1, 1));
        for (size_t row = 9; row < values.size(); ++row) {
            expect_date_row(result, row, std::nullopt);
        }
    }
    // ANSI: the valid forms do not raise, the invalid ones do.
    auto valid = call_string_cast(SparkStringFunctions::string_to_date, TYPE_DATE,
                                  {"2020", "2020-01", "2020-01-02 xyz"}, SparkEvalMode::ANSI);
    expect_date_row(valid, 0, DateValue::create(2020, 1, 1));
    expect_date_row(valid, 1, DateValue::create(2020, 1, 1));
    expect_date_row(valid, 2, DateValue::create(2020, 1, 2));
    for (const char* invalid : {"20200101", "2020-01-02x", "2020-02-30", "2020-01-"}) {
        auto result = call_string_cast(SparkStringFunctions::string_to_date, TYPE_DATE, {std::string(invalid)},
                                       SparkEvalMode::ANSI);
        expect_error(result, "CAST_INVALID_INPUT");
    }
}

// R5. Measured on Spark 3.5.2 and 4.2.0 with the session time zone UTC (the test context has no runtime state,
// so the function uses UTC as well), cast(... as timestamp):
//   '2020'                          2020-01-01 00:00:00      '2020-01'                 2020-01-01 00:00:00
//   '2020-01-02'                    2020-01-02 00:00:00      '2020-01-02 03'           2020-01-02 03:00:00
//   '2020-01-02 3:4'                2020-01-02 03:04:00      '2020-1-2 3:4:5'          2020-01-02 03:04:05
//   '2020-01-02T03:04:05.1234567'   2020-01-02 03:04:05.123456 (the fraction is cut, not rounded)
//   '2020-01-02 03:04:05.12'        2020-01-02 03:04:05.12   '2020-01-02 03:04:05.'    2020-01-02 03:04:05
//   '+2020-01-02 03:04:05'          2020-01-02 03:04:05      '0000-01-01'              0000-01-01 00:00:00
//   '2020-01-01T10:00:00+08:00', '... 10:00:00+8', '... 10:00:00 Asia/Shanghai', '... 10:00:00 GMT+8'
//                                   2020-01-01 02:00:00
//   '2020-01-01 10:00:00Z', '2020-01-01 10:00:00 UTC'        2020-01-01 10:00:00
//   '2020-01-01 10:00:00.5-0130'    2020-01-01 11:30:00.5    '2020-01-01 10:00:00 +1:30' 2020-01-01 08:30:00
//   '2020-01-01 10:00:00 CST'       2020-01-01 16:00:00 (java.time reads CST as America/Chicago)
//   NULL with ansi=false, [CAST_INVALID_INPUT] with ansi=true: '2020-01-02T', '20200102',
//   '2020-01-01 10:00:00 XYZ', '2020-01-01 10:00+01:00', '2020-01-02 24:00:00', '2020-01-02 03:60:00',
//   '2020-01-02 03:04:', '2020-01-02  03:04:05' (two spaces)
// Before the fix the function used the StarRocks datetime parser: '2020' and '2020-01' were NULL (an error in
// ANSI mode), '20200102' was a timestamp and a zone offset was dropped ('...T10:00:00+08:00' stayed 10:00).
TEST(SparkAnsiStringCastTest, stringToTimestampFollowsSparkStringToTimestamp) {
    const std::vector<std::optional<std::string>> values = {
            "2020",
            "2020-01",
            "2020-01-02",
            "2020-01-02 03",
            "2020-01-02 3:4",
            "2020-1-2 3:4:5",
            "2020-01-02T03:04:05.1234567",
            "2020-01-02 03:04:05.12",
            "2020-01-02 03:04:05.",
            "+2020-01-02 03:04:05",
            "0000-01-01",
            "2020-01-01T10:00:00+08:00",
            "2020-01-01 10:00:00+8",
            "2020-01-01 10:00:00 Asia/Shanghai",
            "2020-01-01 10:00:00 GMT+8",
            "2020-01-01 10:00:00Z",
            "2020-01-01 10:00:00 UTC",
            "2020-01-01 10:00:00.5-0130",
            "2020-01-01 10:00:00 +1:30",
            "2020-01-01 10:00:00 CST",
            "2020-01-02T",
            "20200102",
            "2020-01-01 10:00:00 XYZ",
            "2020-01-01 10:00+01:00",
            "2020-01-02 24:00:00",
            "2020-01-02 03:60:00",
            "2020-01-02 03:04:",
            "2020-01-02  03:04:05",
    };
    for (SparkEvalMode mode : {SparkEvalMode::LEGACY, SparkEvalMode::TRY}) {
        auto result = call_string_cast(SparkStringFunctions::string_to_timestamp, TYPE_DATETIME, values, mode);
        expect_timestamp_row(result, 0, TimestampValue::create(2020, 1, 1, 0, 0, 0));
        expect_timestamp_row(result, 1, TimestampValue::create(2020, 1, 1, 0, 0, 0));
        expect_timestamp_row(result, 2, TimestampValue::create(2020, 1, 2, 0, 0, 0));
        expect_timestamp_row(result, 3, TimestampValue::create(2020, 1, 2, 3, 0, 0));
        expect_timestamp_row(result, 4, TimestampValue::create(2020, 1, 2, 3, 4, 0));
        expect_timestamp_row(result, 5, TimestampValue::create(2020, 1, 2, 3, 4, 5));
        expect_timestamp_row(result, 6, TimestampValue::create(2020, 1, 2, 3, 4, 5, 123456));
        expect_timestamp_row(result, 7, TimestampValue::create(2020, 1, 2, 3, 4, 5, 120000));
        expect_timestamp_row(result, 8, TimestampValue::create(2020, 1, 2, 3, 4, 5));
        expect_timestamp_row(result, 9, TimestampValue::create(2020, 1, 2, 3, 4, 5));
        expect_timestamp_row(result, 10, TimestampValue::create(0, 1, 1, 0, 0, 0));
        for (size_t row = 11; row <= 14; ++row) {
            expect_timestamp_row(result, row, TimestampValue::create(2020, 1, 1, 2, 0, 0));
        }
        expect_timestamp_row(result, 15, TimestampValue::create(2020, 1, 1, 10, 0, 0));
        expect_timestamp_row(result, 16, TimestampValue::create(2020, 1, 1, 10, 0, 0));
        expect_timestamp_row(result, 17, TimestampValue::create(2020, 1, 1, 11, 30, 0, 500000));
        expect_timestamp_row(result, 18, TimestampValue::create(2020, 1, 1, 8, 30, 0));
        expect_timestamp_row(result, 19, TimestampValue::create(2020, 1, 1, 16, 0, 0));
        for (size_t row = 20; row < values.size(); ++row) {
            expect_timestamp_row(result, row, std::nullopt);
        }
    }
    auto valid = call_string_cast(SparkStringFunctions::string_to_timestamp, TYPE_DATETIME, {"2020", "2020-01"},
                                  SparkEvalMode::ANSI);
    expect_timestamp_row(valid, 0, TimestampValue::create(2020, 1, 1, 0, 0, 0));
    expect_timestamp_row(valid, 1, TimestampValue::create(2020, 1, 1, 0, 0, 0));
    for (const char* invalid : {"2020-01-02T", "20200102", "2020-01-01 10:00:00 XYZ", "2020-01-02 24:00:00"}) {
        auto result = call_string_cast(SparkStringFunctions::string_to_timestamp, TYPE_DATETIME,
                                       {std::string(invalid)}, SparkEvalMode::ANSI);
        expect_error(result, "CAST_INVALID_INPUT");
    }
    // A time without a date is the current date in the zone (LocalDate.now): only the shape is checked.
    auto just_time = call_string_cast(SparkStringFunctions::string_to_timestamp, TYPE_DATETIME,
                                      {"12:34:56", "T12:34"}, SparkEvalMode::ANSI);
    ASSERT_TRUE(just_time.status.ok()) << just_time.status.message();
    EXPECT_FALSE(just_time.column->is_null(0));
    EXPECT_FALSE(just_time.column->is_null(1));
}

// R10. Measured on Spark 3.5.2 and 4.2.0, cast(... as double): 'inff', 'nand', '-nan', '0x10', 'Infinityf',
// '1e' and '1_0' are NULL with ansi=false ('inff' raises [CAST_INVALID_INPUT] with ansi=true); '0x1p4' is 16.0,
// '0x1.8p1f' is 3.0, '1.5f' and '1.5D' are 1.5, '.5' is 0.5, '5.' is 5.0, 'NaN' and '-NaN' are NaN, '+Infinity',
// 'infinity' and '+inf' are Infinity, '-INF' is -Infinity.
// Before the fix strtod read the text first: 'inff' was Infinity, 'nand' and '-nan' were NaN and '0x10' was
// 16.0, in ANSI mode as well, so rows 0 to 3 of the first block fail and the ANSI calls succeed.
TEST(SparkAnsiStringCastTest, stringToDoubleFollowsTheJavaGrammar) {
    const std::vector<std::optional<std::string>> values = {
            "inff",  "nand", "-nan", "0x10",      "Infinityf", "1e",       "1_0",  "0x1p4", "0x1.8p1f",
            "1.5f",  "1.5D", ".5",   "5.",        "NaN",       "-NaN",     "+Infinity", "infinity",
            "+inf",  "-INF", " 1.5 ", "-0x1p-1", "1e400",     "-1e400"};
    const double inf = std::numeric_limits<double>::infinity();
    const double nan = std::numeric_limits<double>::quiet_NaN();
    const std::vector<std::optional<double>> expected = {
            std::nullopt, std::nullopt, std::nullopt, std::nullopt, std::nullopt, std::nullopt, std::nullopt, 16.0, 3.0,
            1.5,          1.5,          0.5,          5.0,          nan,          nan,          inf,          inf,
            inf,          -inf,         1.5,          -0.5,         inf,          -inf};
    ASSERT_EQ(values.size(), expected.size());
    for (SparkEvalMode mode : {SparkEvalMode::LEGACY, SparkEvalMode::TRY}) {
        auto result = call_string_cast(SparkStringFunctions::string_to_double, TYPE_DOUBLE, values, mode);
        for (size_t row = 0; row < values.size(); ++row) {
            expect_double_row(result, row, expected[row]);
        }
    }
    for (const char* invalid : {"inff", "nand", "-nan", "0x10", "Infinityf"}) {
        auto result = call_string_cast(SparkStringFunctions::string_to_double, TYPE_DOUBLE, {std::string(invalid)},
                                       SparkEvalMode::ANSI);
        expect_error(result, "CAST_INVALID_INPUT");
    }
}

// R11. Measured on Spark 3.5.2 and 4.2.0, cast(... as float): '1e40' is Infinity, '-1e40' is -Infinity,
// '1e-50' is 0.0, '16777217' is 1.6777216E7, '1.00000017881393432617187499' is 1.0000001 and
// '1.00000017881393432617187500' is 1.0000002 (Float.parseFloat rounds the text once, ties to even), and
// '3.4028235677973366e38' is 3.4028235E38.
// Before the fix the text was parsed as a double and narrowed with static_cast<float>: undefined behaviour for
// '1e40' (UBSan float-cast-overflow), and a second rounding for the last value, whose nearest double is exactly
// half way between FLT_MAX and 2^128 and narrows to Infinity, so the last row fails.
TEST(SparkAnsiStringCastTest, stringToFloatRoundsTheTextOnce) {
    const std::vector<std::optional<std::string>> values = {
            "1e40",     "-1e40",                        "1e-50",                        "16777217",
            "1.5f",     "1.00000017881393432617187499", "1.00000017881393432617187500", "3.4028235677973366e38",
            "0x1p-149", "nan",                          "abc"};
    auto result = call_string_cast(SparkStringFunctions::string_to_float, TYPE_FLOAT, values, SparkEvalMode::LEGACY);
    ASSERT_TRUE(result.status.ok()) << result.status.message();
    const auto value_at = [&](size_t row) { return result.column->get(row).get<float>(); };
    EXPECT_EQ(std::numeric_limits<float>::infinity(), value_at(0));
    EXPECT_EQ(-std::numeric_limits<float>::infinity(), value_at(1));
    EXPECT_EQ(0.0F, value_at(2));
    EXPECT_EQ(16777216.0F, value_at(3));
    EXPECT_EQ(1.5F, value_at(4));
    EXPECT_EQ(1.0F + std::numeric_limits<float>::epsilon(), value_at(5));
    EXPECT_EQ(1.0F + 2 * std::numeric_limits<float>::epsilon(), value_at(6));
    EXPECT_EQ(std::numeric_limits<float>::max(), value_at(7));
    EXPECT_EQ(std::numeric_limits<float>::denorm_min(), value_at(8));
    EXPECT_TRUE(std::isnan(value_at(9)));
    EXPECT_TRUE(result.column->is_null(10));
}

// R4. Measured on Spark 3.5.2 and 4.2.0 (parse_url is java.net.URI):
//   'http://a.com/路径?q=中'      QUERY q=中, PATH /路径           'http://a.com/é'        PATH /é
//   'http://a.com/p?q=%41'        QUERY q=%41                      'http://a.com/p?q=[1]'  QUERY q=[1]
//   'http://中文.com/p', 'http://a_b.com/p', 'http://a.com:80x/p'  HOST NULL (a valid URL without a host)
//   'http://a_b.com/p'            AUTHORITY a_b.com                'http://a.com:/p'       HOST a.com
//   'http://u:p@a.com:80/p'       USERINFO u:p                     'http://[::1]:80/p'     HOST [::1]
//   'mailto:a@b.com'              PROTOCOL mailto; PATH, FILE, HOST and QUERY NULL
//   'mailto:a@b.com#f'            REF f                            'a/b:c'                 PATH a/b:c
//   invalid (NULL with ansi=false, [INVALID_URL] with ansi=true): 'http://a.com/?q=a|b', 'http://a.com/p?q=%zz',
//   'http://a.com/p?q=%', 'http://a.com/a b', 'http://a.com/p#f#g', 'http://a.com/p"q', 'http://a.com/p{q}',
//   'http://a.com/p\q', 'http://a.com/p^q', 'http://a.com/p`q', 'http://a.com/p<q>', 'http://a.com/p[q]',
//   'http://a.com/' + U+00A0, U+2028, U+0080 or U+007F, 'http://[::1/p', 'http://', 'http:', ':abc',
//   '1http://a.com', 'ht|tp://a.com', 'http://a|b.com/', 'http://us er@a.com/'
// Before the fix every byte above 0x7E made the URL invalid, so the first two rows were NULL (a LEGACY
// regression: the native parse_url returned them) and raised INVALID_URL in ANSI mode; '|' and the other
// characters java.net.URI rejects were accepted, and 'mailto:a@b.com' had the PATH a@b.com.
TEST(SparkAnsiStringTest, parseUrlFollowsJavaNetUri) {
    const auto arg_types = std::vector<FunctionContext::TypeDesc>{type_of(TYPE_VARCHAR), type_of(TYPE_VARCHAR),
                                                                  type_of(TYPE_TINYINT)};
    struct Case {
        std::string url;
        std::string part;
        std::optional<std::string> expected;
    };
    const std::vector<Case> valid = {
            {"http://a.com/路径?q=中", "QUERY", "q=中"},
            {"http://a.com/路径?q=中", "PATH", "/路径"},
            {"http://a.com/é", "PATH", "/é"},
            {"http://a.com/p?q=%41", "QUERY", "q=%41"},
            {"http://a.com/p?q=[1]", "QUERY", "q=[1]"},
            {"http://中文.com/p", "HOST", std::nullopt},
            {"http://中文.com/p", "PATH", "/p"},
            {"http://a_b.com/p", "HOST", std::nullopt},
            {"http://a_b.com/p", "AUTHORITY", "a_b.com"},
            {"http://a.com:80x/p", "HOST", std::nullopt},
            {"http://a.com:/p", "HOST", "a.com"},
            {"http://a.com:/p", "AUTHORITY", "a.com:"},
            {"http://u:p@a.com:80/p", "USERINFO", "u:p"},
            {"http://u:p@a.com:80/p", "HOST", "a.com"},
            {"http://[::1]:80/p", "HOST", "[::1]"},
            {"//a.com/p", "HOST", "a.com"},
            {"http:///p", "HOST", std::nullopt},
            {"mailto:a@b.com", "PROTOCOL", "mailto"},
            {"mailto:a@b.com", "PATH", std::nullopt},
            {"mailto:a@b.com", "FILE", std::nullopt},
            {"mailto:a@b.com", "HOST", std::nullopt},
            {"mailto:a@b.com?x=1", "QUERY", std::nullopt},
            {"mailto:a@b.com#f", "REF", "f"},
            {"a/b:c", "PATH", "a/b:c"},
            {"http://a.com/%E4%B8%AD", "PATH", "/%E4%B8%AD"},
    };
    for (SparkEvalMode mode : {SparkEvalMode::LEGACY, SparkEvalMode::ANSI, SparkEvalMode::TRY}) {
        for (const Case& item : valid) {
            auto result = call(SparkStringFunctions::parse_url, arg_types, type_of(TYPE_VARCHAR),
                               {binary_column({item.url}), binary_column({item.part}), mode_column(mode)});
            SCOPED_TRACE(item.url + " " + item.part);
            expect_string_row(result, 0, item.expected);
        }
    }
    const std::vector<std::string> invalid = {
            "http://a.com/?q=a|b",   "http://a.com/p?q=%zz", "http://a.com/p?q=%",   "http://a.com/%4",
            "http://a.com/a b",      "http://a.com/p#f#g",   "http://a.com/p\"q",    "http://a.com/p{q}",
            "http://a.com/p\\q",     "http://a.com/p^q",     "http://a.com/p`q",     "http://a.com/p<q>",
            "http://a.com/p[q]",     "http://a.com/\xC2\xA0", "http://a.com/\xE2\x80\xA8", "http://a.com/\xC2\x80",
            "http://a.com/\x7F",     "http://[::1/p",        "http://",              "http:",
            ":abc",                  "1http://a.com",        "ht|tp://a.com",        "http://a|b.com/",
            "http://us er@a.com/",   "http://a.com/p?q=a#b|c"};
    for (const std::string& url : invalid) {
        SCOPED_TRACE(url);
        for (const char* part : {"HOST", "PATH", "QUERY", "PROTOCOL"}) {
            auto legacy = call(SparkStringFunctions::parse_url, arg_types, type_of(TYPE_VARCHAR),
                               {binary_column({url}), binary_column({std::string(part)}),
                                mode_column(SparkEvalMode::LEGACY)});
            expect_string_row(legacy, 0, std::nullopt);
        }
        auto ansi = call(SparkStringFunctions::parse_url, arg_types, type_of(TYPE_VARCHAR),
                         {binary_column({url}), binary_column({"PATH"}), mode_column(SparkEvalMode::ANSI)});
        expect_error(ansi, "INVALID_URL");
        auto try_result = call(SparkStringFunctions::parse_url, arg_types, type_of(TYPE_VARCHAR),
                               {binary_column({url}), binary_column({"PATH"}), mode_column(SparkEvalMode::TRY)});
        expect_string_row(try_result, 0, std::nullopt);
    }
}

// R12. make_date(0, 1, 1) is a date on Spark 3.5.2 and 4.2.0 (measured; 4.2.0 prints 0000-01-01), and an
// invalid field is NULL with ansi=false without leaving an error behind.
// Before the fix the year 0 was rejected (row 0 was NULL), and the LEGACY and TRY calls built the
// DATETIME_FIELD_OUT_OF_BOUNDS message and latched it on the context although the row is NULL, so
// EXPECT_FALSE(ctx->has_error()) fails.
TEST(SparkAnsiDateTest, makeDateAcceptsTheYearZeroAndKeepsTheContextCleanOutsideAnsi) {
    for (SparkEvalMode mode : {SparkEvalMode::LEGACY, SparkEvalMode::TRY}) {
        std::unique_ptr<FunctionContext> ctx(FunctionContext::create_test_context(
                {type_of(TYPE_INT), type_of(TYPE_INT), type_of(TYPE_INT), type_of(TYPE_TINYINT)}, type_of(TYPE_DATE)));
        Columns columns = {column_of<TYPE_INT>({0, 2026, 2026, 10000, -1}), column_of<TYPE_INT>({1, 13, 2, 1, 1}),
                           column_of<TYPE_INT>({1, 1, 30, 1, 1}), mode_column(mode, 5)};
        Columns constants(columns.size());
        constants[3] = columns[3];
        ctx->set_constant_columns(std::move(constants));
        auto result = SparkDateFunctions::make_date(ctx.get(), columns);
        ASSERT_TRUE(result.ok()) << result.status().message();
        const ColumnPtr column = result.value();
        ASSERT_FALSE(column->is_null(0));
        EXPECT_EQ(DateValue::create(0, 1, 1), column->get(0).get<DateValue>());
        for (size_t row = 1; row < 5; ++row) {
            EXPECT_TRUE(column->is_null(row)) << "row " << row;
        }
        EXPECT_FALSE(ctx->has_error()) << ctx->error_msg();
    }
    const auto arg_types = std::vector<FunctionContext::TypeDesc>{type_of(TYPE_INT), type_of(TYPE_INT),
                                                                  type_of(TYPE_INT), type_of(TYPE_TINYINT)};
    auto ansi = call(SparkDateFunctions::make_date, arg_types, type_of(TYPE_DATE),
                     {column_of<TYPE_INT>({10000}), column_of<TYPE_INT>({1}), column_of<TYPE_INT>({1}),
                      mode_column(SparkEvalMode::ANSI)});
    expect_error(ansi, "DATETIME_FIELD_OUT_OF_BOUNDS");
}

// ---------------------------------------------------------------------------------------------------------
// audit-b3-r7 (performance gate): the vectorizable checked integer kernel, the whole-column
// spark_cast_decimal<BIGINT> and spark_decimal_<op> paths, the fused 128-bit divmod and the int64-lane
// spark_sum loops must give exactly the results of the row-wise code they replace. Performance is not asserted
// here; these tests lock the semantics (values, NULLs, error classes and messages, error row order).
// ---------------------------------------------------------------------------------------------------------

namespace {

template <LogicalType Type>
ColumnPtr nullable_with_hidden_values(const std::vector<RunTimeCppType<Type>>& values,
                                      const std::vector<uint8_t>& nulls) {
    auto data = RunTimeColumnType<Type>::create();
    for (const auto& value : values) {
        data->append(value);
    }
    auto null_column = NullColumn::create();
    for (uint8_t is_null : nulls) {
        null_column->append(is_null);
    }
    return NullableColumn::create(std::move(data), std::move(null_column));
}

enum class IntOp { ADD, SUBTRACT, MULTIPLY };

int128_t exact_int_op(IntOp op, int128_t a, int128_t b) {
    switch (op) {
    case IntOp::ADD:
        return a + b;
    case IntOp::SUBTRACT:
        return a - b;
    default:
        return a * b;
    }
}

// Every pair of |values| through spark_<op><Type> in LEGACY, TRY and ANSI, as two columns and with the right
// operand as a constant (the `a + 1` shape of the gate's CASE query), against the exact int128 result.
template <LogicalType Type>
void check_checked_integral_kernel(SparkFn fn, IntOp op, const std::vector<RunTimeCppType<Type>>& values) {
    using T = RunTimeCppType<Type>;
    const int128_t min = std::numeric_limits<T>::min();
    const int128_t max = std::numeric_limits<T>::max();
    const char* overflow_class = sizeof(T) < sizeof(int32_t) ? "BINARY_ARITHMETIC_OVERFLOW" : "ARITHMETIC_OVERFLOW";
    std::vector<std::optional<T>> left;
    std::vector<std::optional<T>> right;
    std::vector<std::optional<T>> left_ok;
    std::vector<std::optional<T>> right_ok;
    bool any_overflow = false;
    for (T a : values) {
        for (T b : values) {
            left.emplace_back(a);
            right.emplace_back(b);
            const int128_t exact = exact_int_op(op, a, b);
            if (exact >= min && exact <= max) {
                left_ok.emplace_back(a);
                right_ok.emplace_back(b);
            } else {
                any_overflow = true;
            }
        }
    }
    auto expect_rows = [&](const CallResult& result, const std::vector<std::optional<T>>& l,
                           const std::vector<std::optional<T>>& r, SparkEvalMode mode) {
        ASSERT_TRUE(result.status.ok()) << result.status.message();
        ASSERT_EQ(l.size(), result.column->size());
        for (size_t i = 0; i < l.size(); ++i) {
            const int128_t exact = exact_int_op(op, *l[i], *r[i]);
            const bool fits = exact >= min && exact <= max;
            if (mode == SparkEvalMode::TRY && !fits) {
                ASSERT_TRUE(result.column->is_null(i)) << "row " << i;
                continue;
            }
            ASSERT_FALSE(result.column->is_null(i)) << "row " << i;
            // In range this is the exact value; out of range (LEGACY) the two's-complement wrap.
            const T expected = static_cast<T>(static_cast<uint64_t>(static_cast<uint128_t>(exact)));
            ASSERT_EQ(expected, result.column->get(i).get<T>())
                    << "row " << i << ": " << static_cast<int64_t>(*l[i]) << " op " << static_cast<int64_t>(*r[i]);
        }
    };
    expect_rows(call_binary_arithmetic<Type>(fn, left, right, SparkEvalMode::LEGACY), left, right,
                SparkEvalMode::LEGACY);
    expect_rows(call_binary_arithmetic<Type>(fn, left, right, SparkEvalMode::TRY), left, right, SparkEvalMode::TRY);
    expect_rows(call_binary_arithmetic<Type>(fn, left_ok, right_ok, SparkEvalMode::ANSI), left_ok, right_ok,
                SparkEvalMode::ANSI);
    if (any_overflow) {
        expect_error(call_binary_arithmetic<Type>(fn, left, right, SparkEvalMode::ANSI), overflow_class);
    }
    // Constant right operand.
    std::vector<std::optional<T>> column_values(values.begin(), values.end());
    for (T b : values) {
        std::vector<std::optional<T>> constants(values.size(), b);
        for (SparkEvalMode mode : {SparkEvalMode::LEGACY, SparkEvalMode::TRY}) {
            auto result = call(fn, {type_of(Type), type_of(Type), type_of(TYPE_TINYINT)}, type_of(Type),
                               {column_of<Type>(column_values), ColumnHelper::create_const_column<Type>(b, values.size()),
                                mode_column(mode, values.size())});
            expect_rows(result, column_values, constants, mode);
        }
    }
}

template <LogicalType Type>
std::vector<RunTimeCppType<Type>> integral_boundaries() {
    using T = RunTimeCppType<Type>;
    const T min = std::numeric_limits<T>::min();
    const T max = std::numeric_limits<T>::max();
    std::vector<T> values = {min, static_cast<T>(min + 1), static_cast<T>(min / 2), static_cast<T>(min / 2 - 1),
                             static_cast<T>(-2), static_cast<T>(-1), 0, 1, 2,
                             static_cast<T>(max / 2), static_cast<T>(max / 2 + 1), static_cast<T>(max - 1), max};
    if constexpr (sizeof(T) == sizeof(int16_t)) {
        values.insert(values.end(), {181, 182, -181, -182, 256, -256});
    } else if constexpr (sizeof(T) == sizeof(int32_t)) {
        values.insert(values.end(), {46340, 46341, -46340, -46341, 65536, -65536});
    } else if constexpr (sizeof(T) == sizeof(int64_t)) {
        values.insert(values.end(), {3037000499LL, 3037000500LL, -3037000499LL, -3037000500LL, 1LL << 32, -(1LL << 32)});
    }
    return values;
}

} // namespace

// The checked (ANSI/TRY) phase 1 now reduces a lane-width overflow word instead of a bool built from int64
// comparisons. TINYINT is checked exhaustively (all 65536 pairs), the wider types on their overflow boundaries
// (MIN, MIN + 1, MAX, the halves, sqrt(MAX) for *), as columns and with a constant right operand.
// Red: replace the subtraction word ((a ^ b) & (a ^ r)) by the addition word ((a ^ r) & (b ^ r)), or drop the
// `^ static_cast<int32_t>(r)` of the narrow word; MIN - 1, 127 + 1 and 0 - MIN then fail.
TEST(SparkAnsiPerfPathTest, checkedIntegralKernelMatchesTheExactResult) {
    std::vector<int8_t> all_tinyint;
    for (int v = -128; v <= 127; ++v) {
        all_tinyint.push_back(static_cast<int8_t>(v));
    }
    check_checked_integral_kernel<TYPE_TINYINT>(SparkMathFunctions::spark_add<TYPE_TINYINT>, IntOp::ADD, all_tinyint);
    check_checked_integral_kernel<TYPE_TINYINT>(SparkMathFunctions::spark_subtract<TYPE_TINYINT>, IntOp::SUBTRACT,
                                                all_tinyint);
    check_checked_integral_kernel<TYPE_TINYINT>(SparkMathFunctions::spark_multiply<TYPE_TINYINT>, IntOp::MULTIPLY,
                                                all_tinyint);
#define CHECK_TYPE(LT)                                                                                              \
    check_checked_integral_kernel<LT>(SparkMathFunctions::spark_add<LT>, IntOp::ADD, integral_boundaries<LT>());     \
    check_checked_integral_kernel<LT>(SparkMathFunctions::spark_subtract<LT>, IntOp::SUBTRACT,                       \
                                      integral_boundaries<LT>());                                                    \
    check_checked_integral_kernel<LT>(SparkMathFunctions::spark_multiply<LT>, IntOp::MULTIPLY, integral_boundaries<LT>());
    CHECK_TYPE(TYPE_SMALLINT)
    CHECK_TYPE(TYPE_INT)
    CHECK_TYPE(TYPE_BIGINT)
#undef CHECK_TYPE
}

// N51: subtraction with both operands as columns, so the vectorized checked kernel (and not the scalar
// constant path) decides the overflow. Values sit just inside the boundary and exactly on it; INT and BIGINT;
// ANSI must report the overflow class and TRY must NULL exactly the overflowing rows.
TEST(SparkAnsiPerfPathTest, checkedIntegralKernelSubtractOnColumnsMatchesTheExactResult) {
    {
        const std::vector<std::optional<int32_t>> left = {0, kInt32Min, kInt32Min + 1, kInt32Max - 1, kInt32Max};
        const std::vector<std::optional<int32_t>> right = {kInt32Min, 1, 1, -1, -1};
        const size_t rows = left.size();
        auto run = [&](SparkEvalMode mode) {
            return call(SparkMathFunctions::spark_subtract<TYPE_INT>,
                        {type_of(TYPE_INT), type_of(TYPE_INT), type_of(TYPE_TINYINT)}, type_of(TYPE_INT),
                        {column_of<TYPE_INT>(left), column_of<TYPE_INT>(right), mode_column(mode, rows)});
        };
        auto legacy = run(SparkEvalMode::LEGACY);
        expect_row<int32_t>(legacy, 0, kInt32Min);
        expect_row<int32_t>(legacy, 1, kInt32Max);
        expect_row<int32_t>(legacy, 2, kInt32Min);
        expect_row<int32_t>(legacy, 3, kInt32Max);
        expect_row<int32_t>(legacy, 4, kInt32Min);
        expect_error(run(SparkEvalMode::ANSI), "ARITHMETIC_OVERFLOW");
        auto try_result = run(SparkEvalMode::TRY);
        expect_row<int32_t>(try_result, 0, std::nullopt);
        expect_row<int32_t>(try_result, 1, std::nullopt);
        expect_row<int32_t>(try_result, 2, kInt32Min);
        expect_row<int32_t>(try_result, 3, kInt32Max);
        expect_row<int32_t>(try_result, 4, std::nullopt);
    }
    {
        const std::vector<std::optional<int64_t>> left = {0, kInt64Min, kInt64Min + 1, kInt64Max - 1, kInt64Max};
        const std::vector<std::optional<int64_t>> right = {kInt64Min, 1, 1, -1, -1};
        const size_t rows = left.size();
        auto run = [&](SparkEvalMode mode) {
            return call(SparkMathFunctions::spark_subtract<TYPE_BIGINT>,
                        {type_of(TYPE_BIGINT), type_of(TYPE_BIGINT), type_of(TYPE_TINYINT)}, type_of(TYPE_BIGINT),
                        {column_of<TYPE_BIGINT>(left), column_of<TYPE_BIGINT>(right), mode_column(mode, rows)});
        };
        auto legacy = run(SparkEvalMode::LEGACY);
        expect_row<int64_t>(legacy, 0, kInt64Min);
        expect_row<int64_t>(legacy, 1, kInt64Max);
        expect_row<int64_t>(legacy, 2, kInt64Min);
        expect_row<int64_t>(legacy, 3, kInt64Max);
        expect_row<int64_t>(legacy, 4, kInt64Min);
        expect_error(run(SparkEvalMode::ANSI), "ARITHMETIC_OVERFLOW");
        auto try_result = run(SparkEvalMode::TRY);
        expect_row<int64_t>(try_result, 0, std::nullopt);
        expect_row<int64_t>(try_result, 1, std::nullopt);
        expect_row<int64_t>(try_result, 2, kInt64Min);
        expect_row<int64_t>(try_result, 3, kInt64Max);
        expect_row<int64_t>(try_result, 4, std::nullopt);
    }
}

// An overflowing value behind a NULL operand is computed by phase 1 but never reported: Spark does not evaluate
// that row (ANSI raises nothing, TRY adds no NULL, the row stays NULL).
TEST(SparkAnsiPerfPathTest, checkedIntegralKernelIgnoresTheOverflowBehindANull) {
    for (SparkEvalMode mode : {SparkEvalMode::ANSI, SparkEvalMode::TRY}) {
        auto result = call(SparkMathFunctions::spark_add<TYPE_INT>,
                           {type_of(TYPE_INT), type_of(TYPE_INT), type_of(TYPE_TINYINT)}, type_of(TYPE_INT),
                           {nullable_with_hidden_values<TYPE_INT>({kInt32Max, 1}, {1, 0}), column_of<TYPE_INT>({1, 1}),
                            mode_column(mode, 2)});
        expect_row<int32_t>(result, 0, std::nullopt);
        expect_row<int32_t>(result, 1, 2);
    }
}

namespace {

CallResult cast_bigint_to_decimal(const ColumnPtr& value, int precision, int scale, LogicalType family,
                                  SparkEvalMode mode) {
    const size_t rows = value->size();
    return call(SparkMathFunctions::cast_decimal<TYPE_BIGINT>,
                {type_of(TYPE_BIGINT), type_of(TYPE_INT), type_of(TYPE_INT), type_of(TYPE_TINYINT)},
                type_of(family, precision, scale),
                {value, column_of<TYPE_INT>({precision}), column_of<TYPE_INT>({scale}), mode_column(mode, rows)});
}

// Reads a row of a DECIMAL32/64/128 result as int128; nullopt for NULL.
std::optional<int128_t> decimal_row(const ColumnPtr& column, size_t row) {
    if (column->is_null(row)) {
        return std::nullopt;
    }
    switch (ColumnHelper::get_data_column(column.get())->type_size()) {
    case sizeof(int32_t):
        return column->get(row).get<int32_t>();
    case sizeof(int64_t):
        return column->get(row).get<int64_t>();
    default:
        return column->get(row).get<int128_t>();
    }
}

} // namespace

// spark_cast_decimal<BIGINT> over a column (the `cast(a as decimal(18,4))` of dec_div) takes the whole-column
// path, and every row equals the row-wise path, which a constant argument still takes: the value, NULL in
// LEGACY/TRY for |v| >= 10^(p - s), the ANSI message of the first out-of-range row that is not NULL, and the
// family the FE pinned (DECIMAL32 up to 9 digits, DECIMAL64 up to 18, DECIMAL128 above).
// Red: with the batch dispatch disabled (the `if (!columns[0]->is_constant() ...)` block skipped), the counter
// stays 0; with `v <= -bound` written as `v < -bound`, the -10^(p - s) row is not NULL.
TEST(SparkAnsiPerfPathTest, castBigintToDecimalBatchMatchesTheRowWisePath) {
    struct Target {
        int precision;
        int scale;
        LogicalType family;
        size_t type_size;
    };
    const std::vector<Target> targets = {{18, 4, TYPE_DECIMAL64, 8},  {9, 2, TYPE_DECIMAL32, 4},
                                         {4, 4, TYPE_DECIMAL32, 4},   {18, 0, TYPE_DECIMAL64, 8},
                                         {19, 0, TYPE_DECIMAL128, 16}, {20, 1, TYPE_DECIMAL128, 16},
                                         {38, 0, TYPE_DECIMAL128, 16}, {38, 19, TYPE_DECIMAL128, 16},
                                         {38, 38, TYPE_DECIMAL128, 16}};
    for (const Target& target : targets) {
        const int digits = target.precision - target.scale;
        std::vector<int64_t> values = {0, 1, -1, 999999, -999999, kInt64Max, kInt64Min};
        if (digits < 19) {
            const int64_t bound = get_scale_factor<int64_t>(digits);
            values.insert(values.end(), {bound - 1, bound, -(bound - 1), -bound});
        }
        const int128_t factor = get_scale_factor<int128_t>(target.scale);
        auto expected_of = [&](int64_t v) -> std::optional<int128_t> {
            if (digits < 39 && (digits >= 19 || (v < get_scale_factor<int64_t>(digits) &&
                                                 v > -get_scale_factor<int64_t>(digits)))) {
                return static_cast<int128_t>(v) * factor;
            }
            return std::nullopt;
        };
        std::vector<uint8_t> nulls(values.size(), 0);
        // A NULL row hiding an out-of-range value.
        values.push_back(kInt64Max);
        nulls.push_back(1);
        const ColumnPtr input = nullable_with_hidden_values<TYPE_BIGINT>(values, nulls);
        for (SparkEvalMode mode : {SparkEvalMode::LEGACY, SparkEvalMode::TRY}) {
            spark_cast_decimal_batch_count() = 0;
            auto batch = cast_bigint_to_decimal(input, target.precision, target.scale, target.family, mode);
            ASSERT_TRUE(batch.status.ok()) << batch.status.message();
            EXPECT_EQ(1, spark_cast_decimal_batch_count()) << target.precision << "," << target.scale;
            EXPECT_EQ(target.type_size, ColumnHelper::get_data_column(batch.column.get())->type_size());
            for (size_t row = 0; row < values.size(); ++row) {
                const std::optional<int128_t> expected = nulls[row] ? std::nullopt : expected_of(values[row]);
                EXPECT_EQ(expected, decimal_row(batch.column, row))
                        << "(" << target.precision << "," << target.scale << ") row " << row;
                if (nulls[row] == 0) {
                    // The row-wise path (a constant argument) gives the same row.
                    auto row_wise = cast_bigint_to_decimal(ColumnHelper::create_const_column<TYPE_BIGINT>(values[row], 1),
                                                           target.precision, target.scale, target.family, mode);
                    ASSERT_TRUE(row_wise.status.ok()) << row_wise.status.message();
                    EXPECT_EQ(decimal_row(row_wise.column, 0), decimal_row(batch.column, row)) << "row " << row;
                }
            }
        }
        // ANSI: the in-range rows and the NULL row hiding an out-of-range value succeed.
        std::vector<int64_t> ok_values;
        std::vector<uint8_t> ok_nulls;
        std::optional<int64_t> first_bad;
        for (size_t row = 0; row < values.size(); ++row) {
            if (nulls[row] != 0 || expected_of(values[row]).has_value()) {
                ok_values.push_back(values[row]);
                ok_nulls.push_back(nulls[row]);
            } else if (!first_bad.has_value()) {
                first_bad = values[row];
            }
        }
        auto ansi_ok = cast_bigint_to_decimal(nullable_with_hidden_values<TYPE_BIGINT>(ok_values, ok_nulls),
                                              target.precision, target.scale, target.family, SparkEvalMode::ANSI);
        ASSERT_TRUE(ansi_ok.status.ok()) << ansi_ok.status.message();
        if (first_bad.has_value()) {
            // The NULL hiding INT64_MAX comes first; the error names the first non-NULL bad row, with the text
            // of the row-wise path.
            auto ansi_bad = cast_bigint_to_decimal(
                    nullable_with_hidden_values<TYPE_BIGINT>({kInt64Max, 0, *first_bad, kInt64Max}, {1, 0, 0, 0}),
                    target.precision, target.scale, target.family, SparkEvalMode::ANSI);
            auto row_wise = cast_bigint_to_decimal(ColumnHelper::create_const_column<TYPE_BIGINT>(*first_bad, 1),
                                                   target.precision, target.scale, target.family, SparkEvalMode::ANSI);
            expect_error(ansi_bad, "NUMERIC_VALUE_OUT_OF_RANGE");
            ASSERT_FALSE(row_wise.status.ok());
            EXPECT_EQ(std::string(row_wise.status.message()), std::string(ansi_bad.status.message()));
        }
    }
    // The text itself (Spark: "[NUMERIC_VALUE_OUT_OF_RANGE] ... cannot be represented as Decimal(18, 4)").
    auto ansi = cast_bigint_to_decimal(column_of<TYPE_BIGINT>({1, 100000000000000LL}), 18, 4, TYPE_DECIMAL64,
                                       SparkEvalMode::ANSI);
    ASSERT_FALSE(ansi.status.ok());
    EXPECT_NE(std::string::npos,
              std::string(ansi.status.message()).find("100000000000000 cannot be represented as Decimal(18, 4)"))
            << ansi.status.message();
}

namespace {

// Spark's quotient: the exact a * 10^shift / b rounded HALF_UP, NULL (nullopt) outside 10^precision.
std::optional<int128_t> reference_decimal_divide(int128_t a, int128_t b, int shift, int precision) {
    const int256_t dividend = int256_t(a) * get_scale_factor<int256_t>(shift);
    const int256_t divisor(b);
    int256_t quotient = dividend / divisor;
    const int256_t remainder = dividend % divisor;
    const int256_t abs_remainder = remainder < int256_t(0) ? -remainder : remainder;
    const int256_t abs_divisor = divisor < int256_t(0) ? -divisor : divisor;
    if (remainder != int256_t(0) && abs_remainder * int256_t(2) >= abs_divisor) {
        quotient = ((dividend < int256_t(0)) != (divisor < int256_t(0))) ? quotient - int256_t(1)
                                                                          : quotient + int256_t(1);
    }
    const int256_t limit = get_scale_factor<int256_t>(precision);
    if (quotient >= limit || quotient <= -limit) {
        return std::nullopt;
    }
    return static_cast<int128_t>(quotient);
}

} // namespace

// spark_decimal_divide on DECIMAL128 columns takes the whole-column path, and its 128-bit quotient now comes
// from one fused divmod (one divq when the quotient fits 64 bits, a 64/64 step plus one divq when it does not,
// the compiler's division for a 128-bit divisor). Every boundary of those branches is checked against an exact
// int256 reference: a quotient of exactly 2^64 - 1 and 2^64 (high word equal to the divisor), a negative
// divisor and dividend, a 128-bit divisor, INT128_MIN + 1 (fast path) and INT128_MIN (int256 path), HALF_UP
// ties, and 10^38 - 1 / 10^38 at the precision limit. The dec_div shape (DECIMAL(18,4) / DECIMAL(18,4) ->
// DECIMAL(38,20), dividend shifted by 10^20) is checked on all pairs of its value range.
// Red: with the batch dispatch disabled the counter stays 0; with spark_divmod_int128 returning
// `(a_high / divisor) << 64` without the low divq (or with the remainder sign taken from the divisor), the
// 2^64 and negative rows fail.
TEST(SparkAnsiPerfPathTest, decimalDivideFusedDivmodMatchesTheExactQuotient) {
    const int128_t pow64 = static_cast<int128_t>(1) << 64;
    const int128_t pow38 = get_scale_factor<int128_t>(38);
    const int128_t int128_min = std::numeric_limits<int128_t>::min();
    const std::vector<std::pair<int128_t, int128_t>> pairs = {
            {pow64 + 5, 3},            {pow64 + 5, -3},          {-(pow64 + 5), 3},
            {-(pow64 + 5), -3},        {7 * pow64 + 1, 7},       {7 * pow64 - 1, 7},
            {7 * pow64, 7},            {pow64 * 1000 + 999, 1000}, {static_cast<int128_t>(1) << 100, pow64 + 1},
            {-(static_cast<int128_t>(1) << 100), -(pow64 + 1)}, {pow64 * 3, pow64 - 1},
            {int128_min + 1, 3},       {int128_min, static_cast<int128_t>(1) << 100},
            {pow38 - 1, 1},            {pow38 - 1, -1},          {pow38, 1},
            {5, 2},                    {-5, 2},                  {5, -2},
            {7, static_cast<int128_t>(std::numeric_limits<int64_t>::max())},
            {0, 7},                    {1, static_cast<int128_t>(std::numeric_limits<uint64_t>::max())}};
    std::vector<std::optional<int128_t>> left;
    std::vector<std::optional<int128_t>> right;
    for (const auto& [a, b] : pairs) {
        left.emplace_back(a);
        right.emplace_back(b);
    }
    for (SparkEvalMode mode : {SparkEvalMode::LEGACY, SparkEvalMode::TRY}) {
        spark_decimal_arithmetic_batch_count() = 0;
        auto result = call_decimal_arithmetic(SparkMathFunctions::decimal_divide, 38, 0, left, 38, 0, right,
                                              type_of(TYPE_DECIMAL128, 38, 0), mode);
        ASSERT_TRUE(result.status.ok()) << result.status.message();
        EXPECT_EQ(1, spark_decimal_arithmetic_batch_count());
        for (size_t row = 0; row < pairs.size(); ++row) {
            EXPECT_EQ(reference_decimal_divide(pairs[row].first, pairs[row].second, 0, 38),
                      decimal_row(result.column, row))
                    << "row " << row;
        }
    }
    // ANSI: the representable rows succeed; the first unrepresentable row wins over a later zero divisor.
    std::vector<std::optional<int128_t>> ok_left;
    std::vector<std::optional<int128_t>> ok_right;
    for (const auto& [a, b] : pairs) {
        if (reference_decimal_divide(a, b, 0, 38).has_value()) {
            ok_left.emplace_back(a);
            ok_right.emplace_back(b);
        }
    }
    auto ansi_ok = call_decimal_arithmetic(SparkMathFunctions::decimal_divide, 38, 0, ok_left, 38, 0, ok_right,
                                           type_of(TYPE_DECIMAL128, 38, 0), SparkEvalMode::ANSI);
    ASSERT_TRUE(ansi_ok.status.ok()) << ansi_ok.status.message();
    for (size_t row = 0; row < ok_left.size(); ++row) {
        EXPECT_EQ(reference_decimal_divide(*ok_left[row], *ok_right[row], 0, 38), decimal_row(ansi_ok.column, row));
    }
    expect_error(call_decimal_arithmetic(SparkMathFunctions::decimal_divide, 38, 0, {1, pow38, 1}, 38, 0,
                                         {std::nullopt, 1, 0}, type_of(TYPE_DECIMAL128, 38, 0), SparkEvalMode::ANSI),
                 "NUMERIC_VALUE_OUT_OF_RANGE");
    expect_error(call_decimal_arithmetic(SparkMathFunctions::decimal_divide, 38, 0, {1, 1, pow38}, 38, 0,
                                         {std::nullopt, 0, 1}, type_of(TYPE_DECIMAL128, 38, 0), SparkEvalMode::ANSI),
                 "DIVIDE_BY_ZERO");

    // The dec_div shape: DECIMAL(18,4) / DECIMAL(18,4) is DECIMAL(38,20) in Spark; the dividend is shifted by
    // 10^20, so the 128-bit quotient is about 10^23 (it does not fit 64 bits).
    const std::vector<int128_t> dividends = {9999990000LL, -9999990000LL, 1, -1, 0, 12345, 999999999999999999LL};
    const std::vector<int128_t> divisors = {1, -1, 3, -3, 7, 10000, 9990000, -9990000, 999999999999999999LL};
    std::vector<std::optional<int128_t>> shape_left;
    std::vector<std::optional<int128_t>> shape_right;
    for (int128_t a : dividends) {
        for (int128_t b : divisors) {
            shape_left.emplace_back(a);
            shape_right.emplace_back(b);
        }
    }
    shape_left.emplace_back(1);
    shape_right.emplace_back(std::nullopt);
    for (SparkEvalMode mode : {SparkEvalMode::LEGACY, SparkEvalMode::ANSI, SparkEvalMode::TRY}) {
        auto result = call_decimal_arithmetic(SparkMathFunctions::decimal_divide, 18, 4, shape_left, 18, 4,
                                              shape_right, type_of(TYPE_DECIMAL128, 38, 20), mode);
        ASSERT_TRUE(result.status.ok()) << result.status.message();
        for (size_t row = 0; row + 1 < shape_left.size(); ++row) {
            EXPECT_EQ(reference_decimal_divide(*shape_left[row], *shape_right[row], 20, 38),
                      decimal_row(result.column, row))
                    << "row " << row;
        }
        EXPECT_TRUE(result.column->is_null(shape_left.size() - 1));
    }
    // 2 / 3 at scale 20 rounds the last digit up (Spark: 0.66666666666666666667).
    auto two_thirds = call_decimal_arithmetic(SparkMathFunctions::decimal_divide, 18, 4, {20000}, 18, 4, {30000},
                                              type_of(TYPE_DECIMAL128, 38, 20), SparkEvalMode::ANSI);
    expect_row<int128_t>(two_thirds, 0, int128_of("66666666666666666667"));
}

// The decimal + - * share the whole-column loop: same values and NULLs as the row-wise loop, which the DECIMAL64
// result family still takes.
// Red: with the batch dispatch disabled the counter stays 0.
TEST(SparkAnsiPerfPathTest, decimalAddSubtractMultiplyBatchMatchesTheRowWisePath) {
    const int128_t scale10 = get_scale_factor<int128_t>(10);
    const std::vector<std::optional<int128_t>> left = {scale10, -scale10, std::nullopt, int128_of("12345678901234567890")};
    const std::vector<std::optional<int128_t>> right = {3 * scale10, std::nullopt, scale10, 7 * scale10};
    const std::vector<SparkFn> functions = {SparkMathFunctions::decimal_add, SparkMathFunctions::decimal_subtract,
                                            SparkMathFunctions::decimal_multiply};
    for (SparkFn fn : functions) {
        for (SparkEvalMode mode : {SparkEvalMode::LEGACY, SparkEvalMode::ANSI, SparkEvalMode::TRY}) {
            spark_decimal_arithmetic_batch_count() = 0;
            auto batch = call_decimal_arithmetic(fn, 38, 10, left, 38, 10, right, type_of(TYPE_DECIMAL128, 38, 6), mode);
            ASSERT_TRUE(batch.status.ok()) << batch.status.message();
            EXPECT_EQ(1, spark_decimal_arithmetic_batch_count());
            auto row_wise =
                    call_decimal_arithmetic(fn, 38, 10, left, 38, 10, right, type_of(TYPE_DECIMAL64, 18, 6), mode);
            ASSERT_TRUE(row_wise.status.ok()) << row_wise.status.message();
            for (size_t row = 0; row < left.size(); ++row) {
                const std::optional<int128_t> wide = decimal_row(batch.column, row);
                const std::optional<int128_t> narrow = decimal_row(row_wise.column, row);
                // Both families hold every non-NULL row here; the guard only keeps the NULL rows out of the
                // value comparison.
                if (wide.has_value() && narrow.has_value()) {
                    EXPECT_EQ(*wide, *narrow) << "row " << row;
                }
                EXPECT_EQ(left[row].has_value() && right[row].has_value(), wide.has_value()) << "row " << row;
            }
        }
    }
}

namespace {

template <LogicalType Input>
const AggregateFunction* spark_integer_sum_function() {
    return get_aggregate_function("spark_sum", Input, TYPE_BIGINT, true, TFunctionBinaryType::BUILTIN, 3);
}

CallResult finalize_integer_sum(FunctionContext* ctx, const AggregateFunction* func, AggDataPtr state) {
    auto result = NullableColumn::create(RunTimeColumnType<TYPE_BIGINT>::create(), NullColumn::create());
    func->finalize_to_column(ctx, state, result.get());
    if (ctx->has_error()) {
        return CallResult{Status::InternalError(ctx->error_msg()), nullptr};
    }
    return CallResult{Status::OK(), std::move(result)};
}

// Spark's sum(integral): the exact sum as a Java long; out of range -> LEGACY wraps, ANSI raises, TRY NULL.
void expect_integer_sum(const CallResult& result, int128_t exact, SparkEvalMode mode, size_t rows) {
    if (rows == 0) {
        expect_row<int64_t>(result, 0, std::nullopt);
        return;
    }
    const bool fits = exact >= kInt64Min && exact <= kInt64Max;
    if (!fits && mode == SparkEvalMode::ANSI) {
        expect_error(result, "ARITHMETIC_OVERFLOW");
        return;
    }
    if (!fits && mode == SparkEvalMode::TRY) {
        expect_row<int64_t>(result, 0, std::nullopt);
        return;
    }
    expect_row<int64_t>(result, 0, static_cast<int64_t>(static_cast<uint64_t>(static_cast<uint128_t>(exact))));
}

template <LogicalType Input>
void check_integer_sum_single_state(const std::vector<RunTimeCppType<Input>>& values) {
    const auto* func = spark_integer_sum_function<Input>();
    ASSERT_NE(nullptr, func);
    int128_t exact = 0;
    for (auto v : values) {
        exact += v;
    }
    for (SparkEvalMode mode : {SparkEvalMode::LEGACY, SparkEvalMode::ANSI, SparkEvalMode::TRY}) {
        std::unique_ptr<FunctionContext> ctx(
                FunctionContext::create_test_context({type_of(Input), type_of(TYPE_TINYINT)}, type_of(TYPE_BIGINT)));
        auto state = ManagedAggrState::create(ctx.get(), func);
        auto input = RunTimeColumnType<Input>::create();
        for (auto v : values) {
            input->append(v);
        }
        ColumnPtr mode_col = aggregate_mode_column(mode, values.size());
        const Column* columns[2] = {input.get(), mode_col.get()};
        func->update_batch_single_state(ctx.get(), values.size(), columns, state->state());
        expect_integer_sum(finalize_integer_sum(ctx.get(), func, state->state()), exact, mode, values.size());

        // A window frame [1, n - 1) of the same rows.
        if (values.size() > 2) {
            std::unique_ptr<FunctionContext> frame_ctx(FunctionContext::create_test_context(
                    {type_of(Input), type_of(TYPE_TINYINT)}, type_of(TYPE_BIGINT)));
            auto frame_state = ManagedAggrState::create(frame_ctx.get(), func);
            func->update_batch_single_state_with_frame(frame_ctx.get(), frame_state->state(), columns, 0,
                                                       values.size(), 1, values.size() - 1);
            const int128_t frame_exact = exact - values.front() - values.back();
            expect_integer_sum(finalize_integer_sum(frame_ctx.get(), func, frame_state->state()), frame_exact, mode,
                               values.size() - 2);
        }
    }
}

} // namespace

// The single-state spark_sum adds in int64 lanes (BIGINT split into its high int32 and low uint32 halves) and
// keeps the exact int128 total: the result equals the exact sum, including a sum whose running value leaves
// the long range but whose total does not (Spark's final value, as before), an overflowing total (LEGACY wrap,
// ANSI [ARITHMETIC_OVERFLOW], TRY NULL), negative values (the arithmetic high half), and a window frame.
// Red: write the BIGINT high half as `x >> 31`, or recombine with `high + low` (no 2^32), or accumulate the
// narrow types in int32; the BIGINT and the 4096 x INT32_MIN rows fail.
TEST(SparkAnsiPerfPathTest, integerSumInt64LanesKeepTheExactSum) {
    check_integer_sum_single_state<TYPE_BIGINT>({kInt64Max, 1, -2});
    check_integer_sum_single_state<TYPE_BIGINT>({kInt64Max, kInt64Max, 3});
    check_integer_sum_single_state<TYPE_BIGINT>({kInt64Min, kInt64Min, kInt64Max});
    check_integer_sum_single_state<TYPE_BIGINT>({kInt64Min, -1});
    check_integer_sum_single_state<TYPE_BIGINT>(
            {-1, 1LL << 32, -(1LL << 32) - 1, 0xFFFFFFFFLL, -0xFFFFFFFFLL, 0x7FFFFFFF00000000LL, kInt64Min + 1});
    check_integer_sum_single_state<TYPE_INT>(std::vector<int32_t>(4096, kInt32Min));
    check_integer_sum_single_state<TYPE_INT>(std::vector<int32_t>(4096, kInt32Max));
    check_integer_sum_single_state<TYPE_INT>({kInt32Max, kInt32Min, -1, 1, 0});
    check_integer_sum_single_state<TYPE_SMALLINT>({std::numeric_limits<int16_t>::min(), -1, 7});
    check_integer_sum_single_state<TYPE_TINYINT>({-128, 127, -1});
}

// The grouped spark_sum (GROUP BY, gsum) reads the mode once per chunk: every group gets the exact sum and the
// mode of the call, an untouched group stays NULL, and an overflowing group follows the mode.
// Red: drop `agg_state.count++` from the grouped loop (every group then finalizes as empty, NULL), or leave the
// mode unset (an ANSI overflow then wraps as LEGACY).
TEST(SparkAnsiPerfPathTest, integerSumGroupedBatchReadsTheModeOnce) {
    const auto* func = spark_integer_sum_function<TYPE_BIGINT>();
    ASSERT_NE(nullptr, func);
    const std::vector<int64_t> values = {kInt64Max, 5, -7, 1, 11, -13, kInt64Max, 17};
    // Group of row i: 0 for the kInt64Max rows (overflows), otherwise 1 or 2; group 3 never sees a row.
    const std::vector<size_t> group_of = {0, 1, 2, 1, 2, 1, 0, 2};
    for (SparkEvalMode mode : {SparkEvalMode::LEGACY, SparkEvalMode::ANSI, SparkEvalMode::TRY}) {
        // The context outlives the states (their destructor calls destroy() with it).
        std::unique_ptr<FunctionContext> ctx(FunctionContext::create_test_context(
                {type_of(TYPE_BIGINT), type_of(TYPE_TINYINT)}, type_of(TYPE_BIGINT)));
        std::vector<std::unique_ptr<ManagedAggrState>> groups;
        for (int g = 0; g < 4; ++g) {
            groups.push_back(ManagedAggrState::create(ctx.get(), func));
        }
        std::vector<AggDataPtr> states;
        for (size_t row = 0; row < values.size(); ++row) {
            states.push_back(groups[group_of[row]]->state());
        }
        auto input = column_of<TYPE_BIGINT>(std::vector<std::optional<int64_t>>(values.begin(), values.end()));
        ColumnPtr mode_col = aggregate_mode_column(mode, values.size());
        const Column* columns[2] = {input.get(), mode_col.get()};
        func->update_batch(ctx.get(), values.size(), 0, columns, states.data());
        for (size_t g = 0; g < 4; ++g) {
            int128_t exact = 0;
            size_t rows = 0;
            for (size_t row = 0; row < values.size(); ++row) {
                if (group_of[row] == g) {
                    exact += values[row];
                    ++rows;
                }
            }
            std::unique_ptr<FunctionContext> finalize_ctx(FunctionContext::create_test_context(
                    {type_of(TYPE_BIGINT), type_of(TYPE_TINYINT)}, type_of(TYPE_BIGINT)));
            expect_integer_sum(finalize_integer_sum(finalize_ctx.get(), func, groups[g]->state()), exact, mode, rows);
        }
    }
}

// ---------------------------------------------------------------------------------------------------------
// audit-b3-r8: the narrow spark_sum state (TINYINT/SMALLINT/INT input), S = hi * 2^64 + lo in 24 bytes
// ---------------------------------------------------------------------------------------------------------

namespace {

constexpr int128_t kTwo32 = static_cast<int128_t>(1) << 32;
constexpr int128_t kTwo62 = static_cast<int128_t>(1) << 62;
constexpr int128_t kTwo63 = static_cast<int128_t>(1) << 63;
constexpr int128_t kTwo64 = static_cast<int128_t>(1) << 64;

int64_t wrapped_long(int128_t exact) {
    return static_cast<int64_t>(static_cast<uint64_t>(static_cast<uint128_t>(exact)));
}

bool fits_long(int128_t exact) {
    return exact >= kInt64Min && exact <= kInt64Max;
}

// The serialized spark_sum(integral) state: int128 exact sum, int64 count, int8 eval_mode (25 bytes).
constexpr size_t kIntegerSumSerializedSize = sizeof(int128_t) + sizeof(int64_t) + sizeof(int8_t);

void append_integer_sum_partial(BinaryColumn* column, int128_t sum, int64_t count, int8_t mode) {
    uint8_t buffer[kIntegerSumSerializedSize];
    memcpy(buffer, &sum, sizeof(int128_t));
    memcpy(buffer + sizeof(int128_t), &count, sizeof(int64_t));
    memcpy(buffer + sizeof(int128_t) + sizeof(int64_t), &mode, sizeof(int8_t));
    column->append(Slice(buffer, sizeof(buffer)));
}

struct IntegerSumPartial {
    size_t size = 0;
    int128_t sum = 0;
    int64_t count = 0;
    int8_t mode = 0;
};

IntegerSumPartial decode_integer_sum_partial(const BinaryColumn* column, size_t row) {
    const Slice slice = column->get_slice(row);
    IntegerSumPartial partial;
    partial.size = slice.size;
    if (slice.size >= kIntegerSumSerializedSize) {
        memcpy(&partial.sum, slice.data, sizeof(int128_t));
        memcpy(&partial.count, slice.data + sizeof(int128_t), sizeof(int64_t));
        memcpy(&partial.mode, slice.data + sizeof(int128_t) + sizeof(int64_t), sizeof(int8_t));
    }
    return partial;
}

// Merges a constructed partial state into `state`: this is how a test reaches a state that has seen 2^32 or more
// rows, which no unit test can feed row by row. The partial is consistent with its count: |sum| <= 2^31 * count.
void merge_integer_sum_partial(const AggregateFunction* func, FunctionContext* ctx, AggDataPtr state, int128_t sum,
                               int64_t count, int8_t mode) {
    auto serde = BinaryColumn::create();
    append_integer_sum_partial(serde.get(), sum, count, mode);
    func->merge(ctx, serde.get(), state, 0);
}

// The window path: reads the state through get_values() as the analytic operator does.
CallResult integer_sum_window_value(FunctionContext* ctx, const AggregateFunction* func, AggDataPtr state) {
    auto data = Int64Column::create();
    data->resize(1);
    auto nulls = NullColumn::create();
    nulls->resize(1);
    MutableColumnPtr result = NullableColumn::create(std::move(data), std::move(nulls));
    func->get_values(ctx, state, result.get(), 0, 1);
    if (ctx->has_error()) {
        return CallResult{Status::InternalError(ctx->error_msg()), nullptr};
    }
    return CallResult{Status::OK(), std::move(result)};
}

std::unique_ptr<FunctionContext> integer_sum_context(LogicalType input) {
    return std::unique_ptr<FunctionContext>(
            FunctionContext::create_test_context({type_of(input), type_of(TYPE_TINYINT)}, type_of(TYPE_BIGINT)));
}

enum class IntegerSumPath { kSingleState, kGrouped, kRowWise, kFrame };

// A state that starts from the constructed partial (partial_sum, partial_count) and then sees `rows` through
// `path`; read back through finalize (window == false) or get_values (window == true).
template <LogicalType Input>
CallResult run_integer_sum_after_partial(IntegerSumPath path, bool window, SparkEvalMode mode, int128_t partial_sum,
                                         int64_t partial_count, const std::vector<RunTimeCppType<Input>>& rows) {
    const auto* func = spark_integer_sum_function<Input>();
    if (func == nullptr) {
        return CallResult{Status::NotFound("spark_sum is not registered"), nullptr};
    }
    auto ctx = integer_sum_context(Input);
    auto state = ManagedAggrState::create(ctx.get(), func);
    merge_integer_sum_partial(func, ctx.get(), state->state(), partial_sum, partial_count,
                              static_cast<int8_t>(mode));
    auto input = RunTimeColumnType<Input>::create();
    for (auto v : rows) {
        input->append(v);
    }
    ColumnPtr mode_col = aggregate_mode_column(mode, rows.size());
    const Column* columns[2] = {input.get(), mode_col.get()};
    switch (path) {
    case IntegerSumPath::kSingleState:
        func->update_batch_single_state(ctx.get(), rows.size(), columns, state->state());
        break;
    case IntegerSumPath::kGrouped: {
        std::vector<AggDataPtr> states(rows.size(), state->state());
        func->update_batch(ctx.get(), rows.size(), 0, columns, states.data());
        break;
    }
    case IntegerSumPath::kRowWise:
        for (size_t i = 0; i < rows.size(); ++i) {
            func->update(ctx.get(), columns, state->state(), i);
        }
        break;
    case IntegerSumPath::kFrame:
        func->update_batch_single_state_with_frame(ctx.get(), state->state(), columns, 0, rows.size(), 0,
                                                   rows.size());
        break;
    }
    auto read_ctx = integer_sum_context(Input);
    return window ? integer_sum_window_value(read_ctx.get(), func, state->state())
                  : finalize_integer_sum(read_ctx.get(), func, state->state());
}

template <LogicalType Input>
void check_integer_sum_after_partial(int128_t partial_sum, int64_t partial_count,
                                     const std::vector<RunTimeCppType<Input>>& rows) {
    int128_t exact = partial_sum;
    for (auto v : rows) {
        exact += v;
    }
    for (IntegerSumPath path : {IntegerSumPath::kSingleState, IntegerSumPath::kGrouped, IntegerSumPath::kRowWise,
                                IntegerSumPath::kFrame}) {
        for (bool window : {false, true}) {
            for (SparkEvalMode mode : {SparkEvalMode::LEGACY, SparkEvalMode::ANSI, SparkEvalMode::TRY}) {
                SCOPED_TRACE(::testing::Message() << "path " << static_cast<int>(path) << " window " << window
                                                  << " mode " << static_cast<int>(mode));
                auto result = run_integer_sum_after_partial<Input>(path, window, mode, partial_sum, partial_count, rows);
                expect_integer_sum(result, exact, mode, 1);
            }
        }
    }
}

} // namespace

// The narrow types get a 24-byte state (32 bytes with the nullable wrapper); BIGINT keeps the int128 state (48).
// Red on r7: every input type had the 48-byte int128 state, so the three narrow assertions fail.
TEST(SparkAnsiPerfPathTest, integerSumNarrowStateIsCompact) {
    EXPECT_EQ(32u, spark_integer_sum_function<TYPE_TINYINT>()->size());
    EXPECT_EQ(32u, spark_integer_sum_function<TYPE_SMALLINT>()->size());
    EXPECT_EQ(32u, spark_integer_sum_function<TYPE_INT>()->size());
    EXPECT_EQ(8u, spark_integer_sum_function<TYPE_INT>()->alignof_size());
    EXPECT_EQ(48u, spark_integer_sum_function<TYPE_BIGINT>()->size());
    EXPECT_EQ(16u, spark_integer_sum_function<TYPE_BIGINT>()->alignof_size());
}

// The narrow state is an exact encoding of the int128 sum: assignment round-trips, the overflow test is "S does
// not fit a long", the wrapped value is S mod 2^64, and row adds/subtracts that cross either end of the long range
// (in both directions, several times) track an int128 reference step by step. The representation is canonical,
// so the walked state equals the state assigned the same value.
// Red (mutations): flip the carry of the add (`x < 0 ? 1 : -1`) or of the subtract; test `lo < 0` instead of
// `hi != 0`; compute hi as `value >> 64` (two's-complement split) in assign. Each fails the crossing rows.
TEST(SparkAnsiPerfPathTest, integerSumNarrowStateMatchesAnInt128Reference) {
    const std::vector<int128_t> values = {0,
                                          1,
                                          -1,
                                          kInt64Max,
                                          kInt64Min,
                                          static_cast<int128_t>(kInt64Max) + 1,
                                          static_cast<int128_t>(kInt64Min) - 1,
                                          kTwo64,
                                          -kTwo64,
                                          kTwo64 - 1,
                                          -kTwo64 + 1,
                                          kTwo64 + 1,
                                          3 * kTwo64 + 5,
                                          -3 * kTwo64 - 5,
                                          kTwo62 * kTwo32 - 1,
                                          -kTwo62 * kTwo32 + 1,
                                          (static_cast<int128_t>(1) << 94),
                                          -(static_cast<int128_t>(1) << 94)};
    for (int128_t v : values) {
        SparkNarrowIntegerSumAggregateState state;
        spark_integer_sum_assign(state, v);
        EXPECT_TRUE(spark_integer_sum_exact(state) == v);
        EXPECT_EQ(!fits_long(v), spark_integer_sum_overflowed(state));
        EXPECT_EQ(wrapped_long(v), spark_integer_sum_wrapped(state));
        EXPECT_EQ(fits_long(v), state.hi == 0);
    }

    struct Step {
        bool add;
        int32_t x;
    };
    std::vector<Step> steps;
    // Up across INT64_MAX, back, up again with subtracts of negatives, then down across INT64_MIN (from the
    // starts next to it) with subtracts of positives.
    const auto push = [&steps](int times, bool add, int32_t x) {
        for (int i = 0; i < times; ++i) {
            steps.push_back({add, x});
        }
    };
    push(4, true, kInt32Max);
    push(4, true, kInt32Min);
    push(4, false, kInt32Min);
    push(9, false, kInt32Max);
    push(3, true, 1);
    steps.push_back({true, -1});
    steps.push_back({false, 1});
    steps.push_back({false, -1});
    for (int128_t start : {static_cast<int128_t>(kInt64Max) - 3, static_cast<int128_t>(kInt64Min) + 3,
                           kTwo64 + kInt64Max - 3, -kTwo64 + kInt64Min + 3, static_cast<int128_t>(0)}) {
        SCOPED_TRACE(::testing::Message() << "start hi " << static_cast<int64_t>(start >> 64) << " lo "
                                          << wrapped_long(start));
        SparkNarrowIntegerSumAggregateState state;
        spark_integer_sum_assign(state, start);
        int128_t reference = start;
        int crossings = 0;
        for (size_t i = 0; i < steps.size(); ++i) {
            if (steps[i].add) {
                spark_integer_sum_add(state, steps[i].x);
                reference += steps[i].x;
            } else {
                spark_integer_sum_subtract(state, steps[i].x);
                reference -= steps[i].x;
            }
            crossings += fits_long(reference) != fits_long(steps[i].add ? reference - steps[i].x
                                                                         : reference + steps[i].x);
            ASSERT_TRUE(spark_integer_sum_exact(state) == reference) << "step " << i;
            ASSERT_EQ(!fits_long(reference), spark_integer_sum_overflowed(state)) << "step " << i;
            ASSERT_EQ(wrapped_long(reference), spark_integer_sum_wrapped(state)) << "step " << i;
            SparkNarrowIntegerSumAggregateState assigned;
            spark_integer_sum_assign(assigned, reference);
            ASSERT_EQ(assigned.lo, state.lo) << "step " << i;
            ASSERT_EQ(assigned.hi, state.hi) << "step " << i;
        }
        // The walks from the starts next to INT64_MAX / INT64_MIN must actually cross the long range boundary.
        if (start == static_cast<int128_t>(kInt64Max) - 3 || start == static_cast<int128_t>(kInt64Min) + 3) {
            EXPECT_GE(crossings, 2);
        }
    }
}

// A narrow state that has seen 2^32 rows (constructed partial: 2^32 rows of INT32_MAX less 2^32, i.e.
// 2^63 - 2^32) leaves the long range after three more INT32_MAX rows and comes back with three INT32_MIN rows;
// the same on the negative side. Every update path (single state, grouped, row-wise, window frame), both read
// paths (finalize, get_values) and every mode: LEGACY wraps, ANSI raises [ARITHMETIC_OVERFLOW], TRY is NULL.
// Red (mutations): drop the carry into hi in spark_integer_sum_add (the overflowing rows then fit, wrapped, and
// ANSI does not raise), or assign `lo` without hi in update_batch_single_state.
TEST(SparkAnsiPerfPathTest, integerSumNarrowCrossesTheLongRangeAfter2To32Rows) {
    const int64_t many = static_cast<int64_t>(kTwo32);
    const int128_t high_start = kTwo32 * kInt32Max;  // 2^63 - 2^32
    const int128_t low_start = kTwo32 * kInt32Min + 5; // -2^63 + 5
    check_integer_sum_after_partial<TYPE_INT>(high_start, many, {kInt32Max, kInt32Max, kInt32Max});
    check_integer_sum_after_partial<TYPE_INT>(high_start, many,
                                              {kInt32Max, kInt32Max, kInt32Max, kInt32Min, kInt32Min, kInt32Min});
    check_integer_sum_after_partial<TYPE_INT>(high_start, many, {kInt32Max, 0, kInt32Max});
    check_integer_sum_after_partial<TYPE_INT>(low_start, many, {kInt32Min, -1, -4});
    check_integer_sum_after_partial<TYPE_INT>(low_start, many, {-5});
    check_integer_sum_after_partial<TYPE_INT>(low_start, many, {-6});
    check_integer_sum_after_partial<TYPE_INT>(low_start, many, {kInt32Min, kInt32Min, kInt32Max, kInt32Max, 1});
    // A partial that is itself out of the long range (hi = 1) and a row that brings it back.
    check_integer_sum_after_partial<TYPE_INT>(kTwo63 + 7, 2 * many, {-8});
    check_integer_sum_after_partial<TYPE_INT>(kTwo63 + 7, 2 * many, {-7});
    // SMALLINT and TINYINT share the state; the same crossings with their own extremes.
    check_integer_sum_after_partial<TYPE_SMALLINT>(static_cast<int128_t>(kInt64Max) - 100, many,
                                                   {std::numeric_limits<int16_t>::max(), int16_t(-32768)});
    check_integer_sum_after_partial<TYPE_SMALLINT>(static_cast<int128_t>(kInt64Max) - 100, many, {int16_t(101)});
    check_integer_sum_after_partial<TYPE_TINYINT>(static_cast<int128_t>(kInt64Min) + 1, many, {int8_t(-1)});
    check_integer_sum_after_partial<TYPE_TINYINT>(static_cast<int128_t>(kInt64Min) + 1, many,
                                                  {int8_t(-2), int8_t(127)});
    check_integer_sum_after_partial<TYPE_TINYINT>(static_cast<int128_t>(kInt64Min) + 1, many, {int8_t(-2)});
}

// Merging two exact partial sums is exact: the pairs below either just fit or just overflow the long range, and
// include a partial that is out of range by itself. The narrow state must agree with the BIGINT state (whose
// int128 accumulator is unchanged) for both merge orders, every mode, and with an empty partial (mode -1) in
// between, which must not pin the mode.
// Red (mutation): add the partial sums in int64 in merge (wrap before the range test).
TEST(SparkAnsiPerfPathTest, integerSumNarrowMergeOfTwoPartialsIsExact) {
    const int64_t count = static_cast<int64_t>(kTwo32);
    struct Pair {
        int128_t left;
        int128_t right;
    };
    const std::vector<Pair> pairs = {{kTwo62, kTwo62},
                                     {kTwo62, kTwo62 - 1},
                                     {-kTwo62, -kTwo62},
                                     {-kTwo62, -kTwo62 - 1},
                                     {kInt64Min, -1},
                                     {kInt64Max, kInt64Min},
                                     {kInt64Max, 1},
                                     {kTwo63 + 7, -8},
                                     {kTwo63 + 7, -7},
                                     {-kTwo63 - 7, 7}};
    for (const auto& pair : pairs) {
        const int128_t exact = pair.left + pair.right;
        for (bool reversed : {false, true}) {
            for (SparkEvalMode mode : {SparkEvalMode::LEGACY, SparkEvalMode::ANSI, SparkEvalMode::TRY}) {
                SCOPED_TRACE(::testing::Message() << "reversed " << reversed << " mode " << static_cast<int>(mode));
                for (LogicalType input : {TYPE_INT, TYPE_BIGINT}) {
                    const auto* func = input == TYPE_INT ? spark_integer_sum_function<TYPE_INT>()
                                                         : spark_integer_sum_function<TYPE_BIGINT>();
                    ASSERT_NE(nullptr, func);
                    auto ctx = integer_sum_context(input);
                    auto state = ManagedAggrState::create(ctx.get(), func);
                    const int128_t first = reversed ? pair.right : pair.left;
                    const int128_t second = reversed ? pair.left : pair.right;
                    merge_integer_sum_partial(func, ctx.get(), state->state(), 0, 0, -1);
                    merge_integer_sum_partial(func, ctx.get(), state->state(), first, 2 * count,
                                              static_cast<int8_t>(mode));
                    merge_integer_sum_partial(func, ctx.get(), state->state(), 0, 0, -1);
                    merge_integer_sum_partial(func, ctx.get(), state->state(), second, 2 * count,
                                              static_cast<int8_t>(mode));
                    auto read_ctx = integer_sum_context(input);
                    expect_integer_sum(finalize_integer_sum(read_ctx.get(), func, state->state()), exact, mode, 1);
                }
            }
        }
    }
}

// The serialized state did not change: 25 bytes {int128 exact sum, int64 count, int8 mode} for the narrow state
// as for the BIGINT state, also when the narrow state is out of the long range (hi != 0), for an empty state
// (0, 0, -1) and for the streaming conversion of raw rows. serialize -> merge -> serialize is the identity, and
// INT and BIGINT produce the same bytes for the same values.
// Red (mutations): serialize `lo` instead of the exact sum (the hi != 0 rows fail), or drop the mode byte.
TEST(SparkAnsiPerfPathTest, integerSumNarrowSerializeRoundTrip) {
    const auto* narrow = spark_integer_sum_function<TYPE_INT>();
    const auto* wide = spark_integer_sum_function<TYPE_BIGINT>();
    ASSERT_NE(nullptr, narrow);
    ASSERT_NE(nullptr, wide);
    // Consistent with every sum below: 2^31 * 2^40 = 2^71 > |2^70 + 9|.
    const int64_t count = static_cast<int64_t>(1) << 40;
    const std::vector<int128_t> sums = {0, -5, kInt64Max, kInt64Min, kTwo63 + 5, -kTwo63 - 5, kTwo64 * 64 + 9,
                                        -kTwo64 * 64 - 9};
    for (int128_t sum : sums) {
        for (SparkEvalMode mode : {SparkEvalMode::LEGACY, SparkEvalMode::ANSI, SparkEvalMode::TRY}) {
            auto ctx = integer_sum_context(TYPE_INT);
            auto state = ManagedAggrState::create(ctx.get(), narrow);
            merge_integer_sum_partial(narrow, ctx.get(), state->state(), sum, count, static_cast<int8_t>(mode));
            auto first = BinaryColumn::create();
            narrow->serialize_to_column(ctx.get(), state->state(), first.get());
            const auto decoded = decode_integer_sum_partial(first.get(), 0);
            ASSERT_EQ(kIntegerSumSerializedSize, decoded.size);
            EXPECT_TRUE(decoded.sum == sum);
            EXPECT_EQ(count, decoded.count);
            EXPECT_EQ(static_cast<int8_t>(mode), decoded.mode);

            auto again = ManagedAggrState::create(ctx.get(), narrow);
            narrow->merge(ctx.get(), first.get(), again->state(), 0);
            auto second = BinaryColumn::create();
            narrow->serialize_to_column(ctx.get(), again->state(), second.get());
            EXPECT_EQ(first->get_slice(0).to_string(), second->get_slice(0).to_string());

            auto wide_ctx = integer_sum_context(TYPE_BIGINT);
            auto wide_state = ManagedAggrState::create(wide_ctx.get(), wide);
            wide->merge(wide_ctx.get(), first.get(), wide_state->state(), 0);
            auto wide_bytes = BinaryColumn::create();
            wide->serialize_to_column(wide_ctx.get(), wide_state->state(), wide_bytes.get());
            EXPECT_EQ(first->get_slice(0).to_string(), wide_bytes->get_slice(0).to_string());
        }
    }

    // A state that never saw a row.
    {
        auto ctx = integer_sum_context(TYPE_INT);
        auto empty = ManagedAggrState::create(ctx.get(), narrow);
        auto bytes = BinaryColumn::create();
        narrow->serialize_to_column(ctx.get(), empty->state(), bytes.get());
        const auto decoded = decode_integer_sum_partial(bytes.get(), 0);
        ASSERT_EQ(kIntegerSumSerializedSize, decoded.size);
        EXPECT_TRUE(decoded.sum == 0);
        EXPECT_EQ(0, decoded.count);
        EXPECT_EQ(-1, decoded.mode);
    }

    // Streaming pre-aggregation of raw rows: one 25-byte state per row, the same bytes as for BIGINT rows.
    {
        const std::vector<int32_t> rows = {kInt32Max, kInt32Min, -1, 0, 7};
        ColumnPtr int_input = column_of<TYPE_INT>(std::vector<std::optional<int32_t>>(rows.begin(), rows.end()));
        ColumnPtr bigint_input =
                column_of<TYPE_BIGINT>(std::vector<std::optional<int64_t>>(rows.begin(), rows.end()));
        ColumnPtr mode_col = aggregate_mode_column(SparkEvalMode::ANSI, rows.size());
        auto int_ctx = integer_sum_context(TYPE_INT);
        auto bigint_ctx = integer_sum_context(TYPE_BIGINT);
        MutableColumnPtr int_dst = BinaryColumn::create();
        MutableColumnPtr bigint_dst = BinaryColumn::create();
        // The nested functions: the streaming path of the wrapper hands the raw columns to them.
        const auto* int_nested = get_aggregate_function("spark_sum", TYPE_INT, TYPE_BIGINT, false,
                                                        TFunctionBinaryType::BUILTIN, 3);
        const auto* bigint_nested = get_aggregate_function("spark_sum", TYPE_BIGINT, TYPE_BIGINT, false,
                                                           TFunctionBinaryType::BUILTIN, 3);
        ASSERT_NE(nullptr, int_nested);
        ASSERT_NE(nullptr, bigint_nested);
        int_nested->convert_to_serialize_format(int_ctx.get(), {int_input, mode_col}, rows.size(), int_dst);
        bigint_nested->convert_to_serialize_format(bigint_ctx.get(), {bigint_input, mode_col}, rows.size(),
                                                   bigint_dst);
        const auto* int_bytes = down_cast<const BinaryColumn*>(int_dst.get());
        const auto* bigint_bytes = down_cast<const BinaryColumn*>(bigint_dst.get());
        ASSERT_EQ(rows.size(), int_bytes->size());
        for (size_t i = 0; i < rows.size(); ++i) {
            const auto decoded = decode_integer_sum_partial(int_bytes, i);
            ASSERT_EQ(kIntegerSumSerializedSize, decoded.size);
            EXPECT_TRUE(decoded.sum == rows[i]) << "row " << i;
            EXPECT_EQ(1, decoded.count) << "row " << i;
            EXPECT_EQ(int_bytes->get_slice(i).to_string(), bigint_bytes->get_slice(i).to_string()) << "row " << i;
        }
    }
}

// The window removal path (retract, count--) keeps the exact sum in the narrow state: from a constructed state
// next to either end of the long range, adds leave the range and retracts of the same rows bring it back, a
// retract (subtract) leaves the range downwards for a positive row and upwards for a negative row, and a frame
// whose rows are all retracted is empty again (NULL in every mode).
// Red (mutations): flip the carry of spark_integer_sum_subtract, or decrement hi on every subtract overflow.
TEST(SparkAnsiPerfPathTest, integerSumNarrowWindowRetractKeepsTheExactSum) {
    const auto* func = spark_integer_sum_function<TYPE_INT>();
    ASSERT_NE(nullptr, func);
    const int64_t many = static_cast<int64_t>(kTwo32);
    struct Op {
        bool add;
        int32_t x;
    };
    struct Case {
        int128_t start;
        std::vector<Op> ops;
    };
    const std::vector<Case> cases = {
            // up across INT64_MAX with adds, back with retracts of the same rows
            {kTwo32 * kInt32Max, {{true, kInt32Max}, {true, kInt32Max}, {true, kInt32Max}}},
            {kTwo32 * kInt32Max,
             {{true, kInt32Max}, {true, kInt32Max}, {true, kInt32Max}, {false, kInt32Max}, {false, kInt32Max}}},
            {kTwo32 * kInt32Max,
             {{true, kInt32Max}, {true, kInt32Max}, {true, kInt32Max}, {false, kInt32Max}, {false, kInt32Max},
              {false, kInt32Max}}},
            // down across INT64_MIN with retracts of positive rows, back with retracts of negative rows
            {kTwo32 * kInt32Min + kTwo32, {{false, kInt32Max}, {false, kInt32Max}, {false, kInt32Max}}},
            {kTwo32 * kInt32Min + kTwo32,
             {{false, kInt32Max}, {false, kInt32Max}, {false, kInt32Max}, {false, kInt32Min}, {false, kInt32Min},
              {false, kInt32Min}}},
            // up across INT64_MAX with a retract of a negative row
            {static_cast<int128_t>(kInt64Max) - 3, {{false, -4}}},
            {static_cast<int128_t>(kInt64Max) - 3, {{false, -4}, {true, -1}}},
    };
    for (const auto& c : cases) {
        int128_t exact = c.start;
        int64_t rows = many;
        for (const auto& op : c.ops) {
            exact += op.add ? op.x : -static_cast<int128_t>(op.x);
            rows += op.add ? 1 : -1;
        }
        for (SparkEvalMode mode : {SparkEvalMode::LEGACY, SparkEvalMode::ANSI, SparkEvalMode::TRY}) {
            SCOPED_TRACE(::testing::Message() << "mode " << static_cast<int>(mode));
            auto ctx = integer_sum_context(TYPE_INT);
            auto state = ManagedAggrState::create(ctx.get(), func);
            merge_integer_sum_partial(func, ctx.get(), state->state(), c.start, many, static_cast<int8_t>(mode));
            for (const auto& op : c.ops) {
                auto input = column_of<TYPE_INT>({op.x});
                ColumnPtr mode_col = aggregate_mode_column(mode, 1);
                const Column* columns[2] = {input.get(), mode_col.get()};
                if (op.add) {
                    func->update(ctx.get(), columns, state->state(), 0);
                } else {
                    func->retract(ctx.get(), columns, state->state(), 0);
                }
            }
            auto read_ctx = integer_sum_context(TYPE_INT);
            expect_integer_sum(integer_sum_window_value(read_ctx.get(), func, state->state()), exact, mode, rows);
        }
    }

    // Every row of the frame retracted: the frame is empty again, NULL in every mode.
    for (SparkEvalMode mode : {SparkEvalMode::LEGACY, SparkEvalMode::ANSI, SparkEvalMode::TRY}) {
        auto ctx = integer_sum_context(TYPE_INT);
        auto state = ManagedAggrState::create(ctx.get(), func);
        auto input = column_of<TYPE_INT>({kInt32Max, kInt32Min, 5});
        ColumnPtr mode_col = aggregate_mode_column(mode, 3);
        const Column* columns[2] = {input.get(), mode_col.get()};
        for (size_t i = 0; i < 3; ++i) {
            func->update(ctx.get(), columns, state->state(), i);
        }
        for (size_t i = 0; i < 3; ++i) {
            func->retract(ctx.get(), columns, state->state(), i);
        }
        auto read_ctx = integer_sum_context(TYPE_INT);
        expect_integer_sum(integer_sum_window_value(read_ctx.get(), func, state->state()), 0, mode, 0);
    }
}

// The grouped spark_sum(INT) (the gsum shape): several groups, one of them constructed next to INT64_MAX and
// pushed across it by the chunk, one untouched (NULL), the others exact; every mode.
// Red (mutation): drop the carry in spark_integer_sum_add (group 0 then wraps silently in ANSI).
TEST(SparkAnsiPerfPathTest, integerSumNarrowGroupedBatchKeepsEveryGroupExact) {
    const auto* func = spark_integer_sum_function<TYPE_INT>();
    ASSERT_NE(nullptr, func);
    const std::vector<int32_t> values = {kInt32Max, 5, -7, kInt32Max, 11, -13, kInt32Max, kInt32Min, 17};
    const std::vector<size_t> group_of = {0, 1, 2, 0, 2, 1, 0, 2, 1};
    const int128_t group0_start = kTwo32 * kInt32Max;
    for (SparkEvalMode mode : {SparkEvalMode::LEGACY, SparkEvalMode::ANSI, SparkEvalMode::TRY}) {
        SCOPED_TRACE(::testing::Message() << "mode " << static_cast<int>(mode));
        auto ctx = integer_sum_context(TYPE_INT);
        std::vector<std::unique_ptr<ManagedAggrState>> groups;
        for (int g = 0; g < 4; ++g) {
            groups.push_back(ManagedAggrState::create(ctx.get(), func));
        }
        merge_integer_sum_partial(func, ctx.get(), groups[0]->state(), group0_start, static_cast<int64_t>(kTwo32),
                                  static_cast<int8_t>(mode));
        std::vector<AggDataPtr> states;
        for (size_t row = 0; row < values.size(); ++row) {
            states.push_back(groups[group_of[row]]->state());
        }
        auto input = column_of<TYPE_INT>(std::vector<std::optional<int32_t>>(values.begin(), values.end()));
        ColumnPtr mode_col = aggregate_mode_column(mode, values.size());
        const Column* columns[2] = {input.get(), mode_col.get()};
        func->update_batch(ctx.get(), values.size(), 0, columns, states.data());
        for (size_t g = 0; g < 4; ++g) {
            int128_t exact = g == 0 ? group0_start : 0;
            size_t rows = g == 0 ? 1 : 0;
            for (size_t row = 0; row < values.size(); ++row) {
                if (group_of[row] == g) {
                    exact += values[row];
                    ++rows;
                }
            }
            auto read_ctx = integer_sum_context(TYPE_INT);
            expect_integer_sum(finalize_integer_sum(read_ctx.get(), func, groups[g]->state()), exact, mode, rows);
        }
    }
}

// ---- batch 9 (R1): the Spark rounding kernels ----
//
// Ground truth: b9/spark-expected.md and research-l2-l5/res-*.txt (Spark 3.5.2 and 4.2.0, ANSI off and on). The
// values of bround, ceil/floor(v, s) and round of a DOUBLE/FLOAT on the t9 rows (e1-e8), and the research probes
// s1, s2, s6, s16, s18, s20.

namespace {

ColumnPtr rounding_mode_column(SparkRoundingMode mode, size_t size) {
    return ColumnHelper::create_const_column<TYPE_TINYINT>(static_cast<int8_t>(mode), size);
}

ColumnPtr int_const(int32_t value, size_t size) {
    return ColumnHelper::create_const_column<TYPE_INT>(value, size);
}

// spark_decimal_round(DECIMAL128(p, s) value, INT scale, TINYINT mode, TINYINT error_style) -> DECIMAL(rp, rs); the
// error style of an overflow is 0 for Spark 3.5.2 (DECIMAL_PRECISION_EXCEEDS_MAX_PRECISION), 1 for 4.2.0
// (NUMERIC_VALUE_OUT_OF_RANGE.WITHOUT_SUGGESTION)
CallResult decimal_round(int precision, int scale, const std::vector<std::optional<int128_t>>& values, int32_t digits,
                         SparkRoundingMode mode, int result_precision, int result_scale,
                         LogicalType result_family = TYPE_DECIMAL128, int8_t error_style = 0) {
    const size_t rows = values.size();
    return call(SparkMathFunctions::spark_decimal_round,
                {type_of(TYPE_DECIMAL128, precision, scale), type_of(TYPE_INT), type_of(TYPE_TINYINT),
                 type_of(TYPE_TINYINT)},
                type_of(result_family, result_precision, result_scale),
                {decimal_column(precision, scale, values), int_const(digits, rows), rounding_mode_column(mode, rows),
                 ColumnHelper::create_const_column<TYPE_TINYINT>(error_style, rows)});
}

template <LogicalType Type>
CallResult double_round(const std::vector<std::optional<RunTimeCppType<Type>>>& values, int32_t digits,
                        SparkRoundingMode mode, DigitMode digit_mode = DigitMode::JDK17) {
    const size_t rows = values.size();
    return call(SparkMathFunctions::spark_double_round<Type>,
                {type_of(Type), type_of(TYPE_INT), type_of(TYPE_TINYINT), type_of(TYPE_TINYINT)}, type_of(Type),
                {column_of<Type>(values), int_const(digits, rows), rounding_mode_column(mode, rows),
                 ColumnHelper::create_const_column<TYPE_TINYINT>(static_cast<int8_t>(digit_mode), rows)});
}

template <LogicalType Type>
CallResult integral_round(const std::vector<std::optional<RunTimeCppType<Type>>>& values, int32_t digits,
                          SparkRoundingMode mode, SparkEvalMode eval_mode) {
    const size_t rows = values.size();
    return call(SparkMathFunctions::spark_round<Type>,
                {type_of(Type), type_of(TYPE_INT), type_of(TYPE_TINYINT), type_of(TYPE_TINYINT)}, type_of(Type),
                {column_of<Type>(values), int_const(digits, rows), rounding_mode_column(mode, rows),
                 mode_column(eval_mode, rows)});
}

// The exact value, and the sign of a zero (Spark's BigDecimal has no negative zero).
template <typename T>
void expect_exact_row(const CallResult& result, size_t row, std::optional<T> expected) {
    ASSERT_TRUE(result.status.ok()) << result.status.message();
    if (!expected.has_value()) {
        EXPECT_TRUE(result.column->is_null(row)) << "row " << row;
        return;
    }
    ASSERT_FALSE(result.column->is_null(row)) << "row " << row;
    const T actual = result.column->get(row).get<T>();
    if (std::isnan(*expected)) {
        EXPECT_TRUE(std::isnan(actual)) << "row " << row;
        return;
    }
    EXPECT_EQ(*expected, actual) << "row " << row;
    EXPECT_EQ(std::signbit(*expected), std::signbit(actual)) << "row " << row << " sign of " << actual;
}

int128_t ten_pow(int n) {
    return get_scale_factor<int128_t>(n);
}

} // namespace

TEST(SparkRoundingTest, decimalRoundModesToAPositiveScale) {
    // t9.v = 1.25, -2.75, 0.05, NULL as DECIMAL(7, 2), scale 1 -> DECIMAL(7, 1)
    const std::vector<std::optional<int128_t>> v = {125, -275, 5, std::nullopt};
    // e1 bround(v, 1) = 1.2, -2.8, 0.0, NULL (HALF_EVEN: 1.25 -> 1.2, -2.75 -> -2.8, 0.05 -> 0.0)
    auto half_even = decimal_round(7, 2, v, 1, SparkRoundingMode::HALF_EVEN, 7, 1);
    expect_row<int128_t>(half_even, 0, 12);
    expect_row<int128_t>(half_even, 1, -28);
    expect_row<int128_t>(half_even, 2, 0);
    expect_row<int128_t>(half_even, 3, std::nullopt);
    // HALF_UP (round): 1.3, -2.8, 0.1
    auto half_up = decimal_round(7, 2, v, 1, SparkRoundingMode::HALF_UP, 7, 1);
    expect_row<int128_t>(half_up, 0, 13);
    expect_row<int128_t>(half_up, 1, -28);
    expect_row<int128_t>(half_up, 2, 1);
    // e5 ceil(v, 1) = 1.3, -2.7, 0.1 and floor(v, 1) = 1.2, -2.8, 0.0
    auto ceiling = decimal_round(7, 2, v, 1, SparkRoundingMode::CEILING, 7, 1);
    expect_row<int128_t>(ceiling, 0, 13);
    expect_row<int128_t>(ceiling, 1, -27);
    expect_row<int128_t>(ceiling, 2, 1);
    auto floor = decimal_round(7, 2, v, 1, SparkRoundingMode::FLOOR, 7, 1);
    expect_row<int128_t>(floor, 0, 12);
    expect_row<int128_t>(floor, 1, -28);
    expect_row<int128_t>(floor, 2, 0);
    // e1 bround(v, 0) = 1, -3, 0 -> DECIMAL(6, 0)
    auto zero = decimal_round(7, 2, v, 0, SparkRoundingMode::HALF_EVEN, 6, 0);
    expect_row<int128_t>(zero, 0, 1);
    expect_row<int128_t>(zero, 1, -3);
    expect_row<int128_t>(zero, 2, 0);
    // s1: bround(2.5bd, 0) = 2, bround(3.5bd, 0) = 4, bround(-2.5bd, 0) = -2, bround(1.35bd, 1) = 1.4
    auto ties = decimal_round(2, 1, {25, 35, -25}, 0, SparkRoundingMode::HALF_EVEN, 2, 0);
    expect_row<int128_t>(ties, 0, 2);
    expect_row<int128_t>(ties, 1, 4);
    expect_row<int128_t>(ties, 2, -2);
    auto tie_up = decimal_round(3, 2, {135}, 1, SparkRoundingMode::HALF_EVEN, 3, 1);
    expect_row<int128_t>(tie_up, 0, 14);
}

TEST(SparkRoundingTest, decimalRoundToANegativeScale) {
    const std::vector<std::optional<int128_t>> v = {125, -275, 5};
    // e5 ceil(v, -1) = 10, 0, 10 and floor(v, -1) = 0, -10, 0 -> DECIMAL(6, 0); e1 bround(v, -1) = 0, 0, 0
    auto ceiling = decimal_round(7, 2, v, -1, SparkRoundingMode::CEILING, 6, 0);
    expect_row<int128_t>(ceiling, 0, 10);
    expect_row<int128_t>(ceiling, 1, 0);
    expect_row<int128_t>(ceiling, 2, 10);
    auto floor = decimal_round(7, 2, v, -1, SparkRoundingMode::FLOOR, 6, 0);
    expect_row<int128_t>(floor, 0, 0);
    expect_row<int128_t>(floor, 1, -10);
    expect_row<int128_t>(floor, 2, 0);
    auto half_even = decimal_round(7, 2, v, -1, SparkRoundingMode::HALF_EVEN, 6, 0);
    for (size_t row = 0; row < 3; ++row) {
        expect_row<int128_t>(half_even, row, 0);
    }
    // s1: bround(125bd, -1) = 120; s6: ceil(125.5bd, -1) = 130, floor(125.5bd, -1) = 120
    auto tie = decimal_round(3, 0, {125}, -1, SparkRoundingMode::HALF_EVEN, 4, 0);
    expect_row<int128_t>(tie, 0, 120);
    auto ceil_dec = decimal_round(4, 1, {1255}, -1, SparkRoundingMode::CEILING, 5, 0);
    expect_row<int128_t>(ceil_dec, 0, 130);
    auto floor_dec = decimal_round(4, 1, {1255}, -1, SparkRoundingMode::FLOOR, 5, 0);
    expect_row<int128_t>(floor_dec, 0, 120);
    // s20: ceil(cast(12.5 as decimal(4,1)), -5) = 100000, a DECIMAL(6, 0); the dropped part is longer than the value
    auto far = decimal_round(4, 1, {125}, -5, SparkRoundingMode::CEILING, 6, 0);
    expect_row<int128_t>(far, 0, 100000);
    // e6 floor(l, -2) of the BIGINT 123456789 and -25 as DECIMAL(20, 0) = 123456700, -100 -> DECIMAL(21, 0)
    auto bigint = decimal_round(20, 0, {123456789, -25}, -2, SparkRoundingMode::FLOOR, 21, 0);
    expect_row<int128_t>(bigint, 0, 123456700);
    expect_row<int128_t>(bigint, 1, -100);
    // a drop of more than 38 digits: only CEILING and FLOOR move the value
    auto beyond = decimal_round(7, 2, {125, -275}, -40, SparkRoundingMode::HALF_UP, 38, 0);
    expect_row<int128_t>(beyond, 0, 0);
    expect_row<int128_t>(beyond, 1, 0);
    // 10^40 does not fit DECIMAL(38, 0): an error (audit-b9.md Q3, the overflow raises in LEGACY and ANSI); the
    // negative value rounds up to 0
    expect_error(decimal_round(7, 2, {125}, -40, SparkRoundingMode::CEILING, 38, 0),
                 "DECIMAL_PRECISION_EXCEEDS_MAX_PRECISION");
    expect_row<int128_t>(decimal_round(7, 2, {-275}, -40, SparkRoundingMode::CEILING, 38, 0), 0, 0);
}

TEST(SparkRoundingTest, decimalRoundToAScaleAboveTheValueScale) {
    // e5 ceil(v, 3) = 1.25, -2.75, 0.05 -> DECIMAL(8, 2): the value is kept; s11 ceil(cast(1 as decimal(38,0)), 5)
    auto above = decimal_round(7, 2, {125, -275, 5}, 3, SparkRoundingMode::CEILING, 8, 2);
    expect_row<int128_t>(above, 0, 125);
    expect_row<int128_t>(above, 1, -275);
    expect_row<int128_t>(above, 2, 5);
    auto wide = decimal_round(38, 0, {1}, 5, SparkRoundingMode::CEILING, 38, 0);
    expect_row<int128_t>(wide, 0, 1);
    // an INT as DECIMAL(10, 0) with a scale of 0: e6 ceil(i, 0) = 25, -35, 0 -> DECIMAL(11, 0)
    auto integral = decimal_round(10, 0, {25, -35, 0}, 0, SparkRoundingMode::CEILING, 11, 0);
    expect_row<int128_t>(integral, 0, 25);
    expect_row<int128_t>(integral, 1, -35);
    expect_row<int128_t>(integral, 2, 0);
}

TEST(SparkRoundingTest, decimalRoundAtPrecision38) {
    // e8 ceil(cast(9.5 as decimal(38,1)), 0) = 10 -> DECIMAL(38, 0)
    auto ceil38 = decimal_round(38, 1, {95}, 0, SparkRoundingMode::CEILING, 38, 0);
    expect_row<int128_t>(ceil38, 0, 10);
    // e8 floor(cast(-99999999999999999999999999999999999.5 as decimal(36,1)), -2)
    //   = -100000000000000000000000000000000000 -> DECIMAL(36, 0)
    auto floor36 = decimal_round(36, 1, {-(ten_pow(36) - 5)}, -2, SparkRoundingMode::FLOOR, 36, 0);
    expect_row<int128_t>(floor36, 0, -ten_pow(35));
    // e8 bround(cast(1.25 as decimal(38,2)), 1) = 1.2 -> DECIMAL(38, 1); HALF_UP of 9.95 is 10.0
    auto bround38 = decimal_round(38, 2, {125}, 1, SparkRoundingMode::HALF_EVEN, 38, 1);
    expect_row<int128_t>(bround38, 0, 12);
    auto round38 = decimal_round(38, 2, {995}, 1, SparkRoundingMode::HALF_UP, 38, 1);
    expect_row<int128_t>(round38, 0, 100);
    // s16 ceil(9223372036854775807, -1) = 9223372036854775810 -> DECIMAL(21, 0), no overflow
    auto long_max = decimal_round(20, 0, {static_cast<int128_t>(kInt64Max)}, -1, SparkRoundingMode::CEILING, 21, 0);
    expect_row<int128_t>(long_max, 0, static_cast<int128_t>(kInt64Max) + 3);
}

// b9/spark-expected.md section 4 T3 (raw-t/t6, t8, t9): a result outside 38 digits raises in LEGACY and ANSI alike,
// for ceil, round and bround; the class follows the Spark version (the error style argument). The NULL row and a row
// that fits come back as before.
// Red (H15 off): the overflow returns NULL instead of an error.
TEST(SparkRoundingTest, decimalRoundOverflowRaisesTheSparkError) {
    const int128_t nines = ten_pow(38) - 1;                // 38 nines
    const int128_t nines_five = (ten_pow(37) - 1) * 10 + 5; // 37 nines followed by 5
    struct Case {
        int128_t value;
        SparkRoundingMode mode;
        const char* rounded;
        const char* original;
    };
    const Case cases[] = {
            // t6 ceil(<38 nines>, -1), t8 round(<38 nines>, -1), t9 bround(<37 nines>5, -1)
            {nines, SparkRoundingMode::CEILING, "100000000000000000000000000000000000000",
             "99999999999999999999999999999999999999"},
            {nines, SparkRoundingMode::HALF_UP, "100000000000000000000000000000000000000",
             "99999999999999999999999999999999999999"},
            {nines_five, SparkRoundingMode::HALF_EVEN, "100000000000000000000000000000000000000",
             "99999999999999999999999999999999999995"},
    };
    for (const Case& c : cases) {
        SCOPED_TRACE(::testing::Message() << "mode " << static_cast<int>(c.mode));
        // 3.5.2: [DECIMAL_PRECISION_EXCEEDS_MAX_PRECISION] Decimal precision 39 exceeds max precision 38
        auto spark35 = decimal_round(38, 0, {c.value}, -1, c.mode, 38, 0, TYPE_DECIMAL128, 0);
        expect_error(spark35, "DECIMAL_PRECISION_EXCEEDS_MAX_PRECISION");
        EXPECT_NE(std::string::npos, std::string(spark35.status.message())
                                             .find("Decimal precision 39 exceeds max precision 38"))
                << spark35.status.message();
        // 4.2.0: [NUMERIC_VALUE_OUT_OF_RANGE.WITHOUT_SUGGESTION] The <rounded> rounded half up from <original>
        // cannot be represented as Decimal(38, 0).
        auto spark42 = decimal_round(38, 0, {c.value}, -1, c.mode, 38, 0, TYPE_DECIMAL128, 1);
        expect_error(spark42, "NUMERIC_VALUE_OUT_OF_RANGE.WITHOUT_SUGGESTION");
        const std::string text(spark42.status.message());
        EXPECT_NE(std::string::npos, text.find(std::string("The ") + c.rounded + " rounded half up from " +
                                               c.original + " cannot be represented as Decimal(38, 0)."))
                << text;
    }
    // a value that fits and a NULL row are not errors: floor of 38 nines to tens is 38 digits
    for (int8_t style : {0, 1}) {
        auto fits = decimal_round(38, 0, {nines, std::nullopt}, -1, SparkRoundingMode::FLOOR, 38, 0, TYPE_DECIMAL128,
                                  style);
        expect_row<int128_t>(fits, 0, nines - 9);
        expect_row<int128_t>(fits, 1, std::nullopt);
    }
    // section 4 T3 (t10): floor(cast(-9.99 as decimal(38,2)), 0) = -10 -> DECIMAL(37, 0)
    expect_row<int128_t>(decimal_round(38, 2, {-999}, 0, SparkRoundingMode::FLOOR, 37, 0), 0, -10);
    // section 4 T5 (t17): ceil(1.5, 2147483647) = 1.5 -> DECIMAL(3, 1)
    expect_row<int128_t>(decimal_round(2, 1, {15}, 2147483647, SparkRoundingMode::CEILING, 3, 1), 0, 15);
    // section 4 T4 (t16): floor(cast(15 as smallint), -1) = 10, the SMALLINT as DECIMAL(5, 0) -> DECIMAL(6, 0)
    expect_row<int128_t>(decimal_round(5, 0, {15}, -1, SparkRoundingMode::FLOOR, 6, 0), 0, 10);
}

TEST(SparkRoundingTest, decimalRoundBuildsThePinnedFamily) {
    // the FE pins the narrowest family: DECIMAL32(7, 1) for bround(v, 1), DECIMAL64(18, 2) for ceil(d, 2)
    auto d32 = decimal_round(7, 2, {125, -275}, 1, SparkRoundingMode::HALF_EVEN, 7, 1, TYPE_DECIMAL32);
    ASSERT_TRUE(d32.status.ok()) << d32.status.message();
    EXPECT_EQ(12, d32.column->get(0).get<int32_t>());
    EXPECT_EQ(-28, d32.column->get(1).get<int32_t>());
    auto d64 = decimal_round(30, 15, {285 * ten_pow(12)}, 2, SparkRoundingMode::CEILING, 18, 2, TYPE_DECIMAL64);
    ASSERT_TRUE(d64.status.ok()) << d64.status.message();
    EXPECT_EQ(29, d64.column->get(0).get<int64_t>());
}

TEST(SparkRoundingTest, integralRoundHalfEven) {
    // e2 bround(i, -1) = 20, -40, 0; bround(b, -1) = 20, -20, 0; bround(l, -1) = 40, -20, 123456790
    auto ints = integral_round<TYPE_INT>({25, -35, 0, 15, std::nullopt}, -1, SparkRoundingMode::HALF_EVEN,
                                         SparkEvalMode::LEGACY);
    expect_row<int32_t>(ints, 0, 20);
    expect_row<int32_t>(ints, 1, -40);
    expect_row<int32_t>(ints, 2, 0);
    expect_row<int32_t>(ints, 3, 20);
    expect_row<int32_t>(ints, 4, std::nullopt);
    auto tinys = integral_round<TYPE_TINYINT>({25, -15, 0}, -1, SparkRoundingMode::HALF_EVEN, SparkEvalMode::ANSI);
    expect_row<int8_t>(tinys, 0, 20);
    expect_row<int8_t>(tinys, 1, -20);
    expect_row<int8_t>(tinys, 2, 0);
    auto longs = integral_round<TYPE_BIGINT>({35, -25, 123456789}, -1, SparkRoundingMode::HALF_EVEN,
                                             SparkEvalMode::LEGACY);
    expect_row<int64_t>(longs, 0, 40);
    expect_row<int64_t>(longs, 1, -20);
    expect_row<int64_t>(longs, 2, 123456790);
    // e8: bround(cast(125 as tinyint), -1) = 120, bround(cast(127 as tinyint), -2) = 100
    expect_row<int8_t>(integral_round<TYPE_TINYINT>({125}, -1, SparkRoundingMode::HALF_EVEN, SparkEvalMode::ANSI),
                       0, 120);
    expect_row<int8_t>(integral_round<TYPE_TINYINT>({127}, -2, SparkRoundingMode::HALF_EVEN, SparkEvalMode::ANSI),
                       0, 100);
    // a scale at or above 0 keeps the value: bround(i) = 25
    expect_row<int32_t>(integral_round<TYPE_INT>({25}, 0, SparkRoundingMode::HALF_EVEN, SparkEvalMode::LEGACY), 0, 25);
    // the HALF_UP mode of the four argument form is the three argument round: 25 -> 30
    expect_row<int32_t>(integral_round<TYPE_INT>({25}, -1, SparkRoundingMode::HALF_UP, SparkEvalMode::LEGACY), 0, 30);
}

TEST(SparkRoundingTest, integralRoundOverflow) {
    // section 3: bround(2147483647, -1) is -2147483646 in LEGACY and [ARITHMETIC_OVERFLOW] in ANSI;
    // bround(cast(127 as tinyint), -1) is -126 and [ARITHMETIC_OVERFLOW]; TRY returns NULL
    expect_row<int32_t>(integral_round<TYPE_INT>({kInt32Max}, -1, SparkRoundingMode::HALF_EVEN, SparkEvalMode::LEGACY),
                        0, -2147483646);
    expect_error(integral_round<TYPE_INT>({kInt32Max}, -1, SparkRoundingMode::HALF_EVEN, SparkEvalMode::ANSI),
                 "ARITHMETIC_OVERFLOW");
    expect_row<int8_t>(integral_round<TYPE_TINYINT>({127}, -1, SparkRoundingMode::HALF_EVEN, SparkEvalMode::LEGACY),
                       0, -126);
    expect_error(integral_round<TYPE_TINYINT>({127}, -1, SparkRoundingMode::HALF_EVEN, SparkEvalMode::ANSI),
                 "ARITHMETIC_OVERFLOW");
    expect_row<int8_t>(integral_round<TYPE_TINYINT>({127}, -1, SparkRoundingMode::HALF_EVEN, SparkEvalMode::TRY), 0,
                       std::nullopt);
}

TEST(SparkRoundingTest, doubleRoundOfTheDecimalForm) {
    const std::vector<std::optional<double>> d = {0.285, 2.675, -0.125, std::nullopt};
    for (DigitMode digit_mode : {DigitMode::JDK17, DigitMode::SHORTEST}) {
        // e4 round(d, 2) = 0.29, 2.68, -0.13 (the binary 0.28499999... rounded to 0.28 before)
        auto round2 = double_round<TYPE_DOUBLE>(d, 2, SparkRoundingMode::HALF_UP, digit_mode);
        expect_exact_row<double>(round2, 0, 0.29);
        expect_exact_row<double>(round2, 1, 2.68);
        expect_exact_row<double>(round2, 2, -0.13);
        expect_exact_row<double>(round2, 3, std::nullopt);
        // e3 bround(d, 2) = 0.28, 2.68, -0.12
        auto bround2 = double_round<TYPE_DOUBLE>(d, 2, SparkRoundingMode::HALF_EVEN, digit_mode);
        expect_exact_row<double>(bround2, 0, 0.28);
        expect_exact_row<double>(bround2, 1, 2.68);
        expect_exact_row<double>(bround2, 2, -0.12);
        // e4 round(d, 0) and round(d) = 0.0, 3.0, 0.0; e3 bround(d) = 0.0, 3.0, 0.0: a zero is +0.0
        for (SparkRoundingMode mode : {SparkRoundingMode::HALF_UP, SparkRoundingMode::HALF_EVEN}) {
            auto zero = double_round<TYPE_DOUBLE>(d, 0, mode, digit_mode);
            expect_exact_row<double>(zero, 0, 0.0);
            expect_exact_row<double>(zero, 1, 3.0);
            expect_exact_row<double>(zero, 2, 0.0);
            // e4 round(d, -1), e3 bround(d, -1) = 0.0
            auto tens = double_round<TYPE_DOUBLE>(d, -1, mode, digit_mode);
            for (size_t row = 0; row < 3; ++row) {
                expect_exact_row<double>(tens, row, 0.0);
            }
        }
    }
    // s2: bround(2.5d) = 2.0, bround(3.5d) = 4.0, bround(0.125d, 2) = 0.12, bround(2.675d, 2) = 2.68,
    // bround(1.15d, 1) = 1.2
    auto s2 = double_round<TYPE_DOUBLE>({2.5, 3.5}, 0, SparkRoundingMode::HALF_EVEN);
    expect_exact_row<double>(s2, 0, 2.0);
    expect_exact_row<double>(s2, 1, 4.0);
    expect_exact_row<double>(double_round<TYPE_DOUBLE>({0.125}, 2, SparkRoundingMode::HALF_EVEN), 0, 0.12);
    expect_exact_row<double>(double_round<TYPE_DOUBLE>({1.15}, 1, SparkRoundingMode::HALF_EVEN), 0, 1.2);
    // s18: bround(1e300d, 2) = 1.0E300, bround(1.0e-300d, 2) = 0.0
    auto big = double_round<TYPE_DOUBLE>({1e300, 1e-300, -0.0}, 2, SparkRoundingMode::HALF_EVEN);
    expect_exact_row<double>(big, 0, 1e300);
    expect_exact_row<double>(big, 1, 0.0);
    expect_exact_row<double>(big, 2, 0.0);
    // e8: bround(NaN, 1) = NaN, round(Infinity, 2) = Infinity
    const double inf = std::numeric_limits<double>::infinity();
    auto special = double_round<TYPE_DOUBLE>({std::nan(""), inf, -inf}, 1, SparkRoundingMode::HALF_EVEN);
    expect_exact_row<double>(special, 0, std::nan(""));
    expect_exact_row<double>(special, 1, inf);
    expect_exact_row<double>(special, 2, -inf);
}

// b9/spark-expected.md section 4 T5/T6 (raw-t/t18-t20, the same values in Spark 3.5.2 and 4.2.0 except where the
// JVM digits differ): the HALF_UP round of the decimal form of a DOUBLE.
TEST(SparkRoundingTest, doubleRoundOfTheMeasuredEdgeValues) {
    for (DigitMode digit_mode : {DigitMode::JDK17, DigitMode::SHORTEST}) {
        SCOPED_TRACE(::testing::Message() << "digit mode " << static_cast<int>(digit_mode));
        auto up = [&](double value, int32_t scale) {
            return double_round<TYPE_DOUBLE>({value}, scale, SparkRoundingMode::HALF_UP, digit_mode);
        };
        // t18 round(2.5d, -400) = 0.0
        expect_exact_row<double>(up(2.5, -400), 0, 0.0);
        // t19 round(2.0E-3d, 3) = 0.002, round(5.0E-324d, 330) = 4.9E-324 (the value), round(4.35d, 1) = 4.4,
        // round(1.005d, 2) = 1.01, round(9.995d, 2) = 10.0, round(8.41d, 1) = 8.4
        expect_exact_row<double>(up(2.0E-3, 3), 0, 0.002);
        expect_exact_row<double>(up(5.0E-324, 330), 0, 5.0E-324);
        expect_exact_row<double>(up(4.35, 1), 0, 4.4);
        expect_exact_row<double>(up(1.005, 2), 0, 1.01);
        expect_exact_row<double>(up(9.995, 2), 0, 10.0);
        expect_exact_row<double>(up(8.41, 1), 0, 8.4);
        // t20 round(1.0E-5d * 3, 5) = 3.0E-5 (3.0000000000000004E-5), round(0.1d + 0.2d, 16) = 0.3,
        // round(100.0d / 3, 14) = 33.33333333333334
        expect_exact_row<double>(up(1.0E-5 * 3, 5), 0, 3.0E-5);
        expect_exact_row<double>(up(0.1 + 0.2, 16), 0, 0.3);
        expect_exact_row<double>(up(100.0 / 3, 14), 0, 33.33333333333334);
        // t18/t19 round(1.0E23d, -22), bround(1.0E23d, -22): Spark 4.2.0 prints 1.0E23, 3.5.2 9.999999999999999E22,
        // the same double 1e23 (JDK 17 rounds 9.999999999999999E22 to 10 * 10^22); the text is the cast to string
        for (SparkRoundingMode mode : {SparkRoundingMode::HALF_UP, SparkRoundingMode::HALF_EVEN}) {
            expect_exact_row<double>(double_round<TYPE_DOUBLE>({1.0E23}, -22, mode, digit_mode), 0, 1.0E23);
        }
    }
}

TEST(SparkRoundingTest, floatRoundOfTheWidenedDecimalForm) {
    // e3 bround(f, 1) and e4 round(f, 1) = 0.3, 1.1, -2.5: 1.15f is 1.149999976158142 as a DOUBLE
    for (SparkRoundingMode mode : {SparkRoundingMode::HALF_UP, SparkRoundingMode::HALF_EVEN}) {
        auto f = double_round<TYPE_FLOAT>({0.285f, 1.15f, -2.5f, std::nullopt}, 1, mode);
        expect_exact_row<float>(f, 0, 0.3f);
        expect_exact_row<float>(f, 1, 1.1f);
        expect_exact_row<float>(f, 2, -2.5f);
        expect_exact_row<float>(f, 3, std::nullopt);
    }
    // e8 bround(cast('-Infinity' as float), 1) = -Infinity
    const float inf = std::numeric_limits<float>::infinity();
    expect_exact_row<float>(double_round<TYPE_FLOAT>({-inf}, 1, SparkRoundingMode::HALF_EVEN), 0, -inf);
}

TEST(SparkRoundingTest, decimalDigitsRounding) {
    // spark_round_decimal_digits is BigDecimal.setScale on the magnitude; "285" at scale 3 is 0.285
    EXPECT_EQ("29", spark_round_decimal_digits("285", 3, 2, false, SparkRoundingMode::HALF_UP));
    EXPECT_EQ("28", spark_round_decimal_digits("285", 3, 2, false, SparkRoundingMode::HALF_EVEN));
    EXPECT_EQ("29", spark_round_decimal_digits("2851", 4, 2, false, SparkRoundingMode::HALF_EVEN));
    EXPECT_EQ("29", spark_round_decimal_digits("281", 3, 2, false, SparkRoundingMode::CEILING));
    EXPECT_EQ("28", spark_round_decimal_digits("281", 3, 2, true, SparkRoundingMode::CEILING));
    EXPECT_EQ("29", spark_round_decimal_digits("281", 3, 2, true, SparkRoundingMode::FLOOR));
    // 9.99 -> 10.0 carries into a new digit; 0.001 to two digits is 0 (empty), CEILING makes it 0.01
    EXPECT_EQ("100", spark_round_decimal_digits("999", 2, 1, false, SparkRoundingMode::HALF_UP));
    EXPECT_EQ("", spark_round_decimal_digits("1", 3, 2, false, SparkRoundingMode::HALF_UP));
    EXPECT_EQ("1", spark_round_decimal_digits("1", 3, 2, false, SparkRoundingMode::CEILING));
    // 5 at scale 1 (0.5) to scale 0: HALF_EVEN keeps 0, HALF_UP is 1; 25 to tens: 2 (HALF_EVEN), 3 (HALF_UP)
    EXPECT_EQ("", spark_round_decimal_digits("5", 1, 0, false, SparkRoundingMode::HALF_EVEN));
    EXPECT_EQ("1", spark_round_decimal_digits("5", 1, 0, false, SparkRoundingMode::HALF_UP));
    EXPECT_EQ("2", spark_round_decimal_digits("25", 0, -1, false, SparkRoundingMode::HALF_EVEN));
    EXPECT_EQ("3", spark_round_decimal_digits("25", 0, -1, false, SparkRoundingMode::HALF_UP));
    // a scale far below the digits does not build the dropped zeros
    EXPECT_EQ("", spark_round_decimal_digits("1", 0, -2000000000, false, SparkRoundingMode::HALF_UP));
    EXPECT_EQ("1", spark_round_decimal_digits("1", 0, -2000000000, false, SparkRoundingMode::CEILING));
}

// Batch 18 (audit-b18.md, M2/S4): Spark's greatest/least of FLOAT/DOUBLE order NaN above every value and -0.0 equal
// to 0.0, keep the earlier of two equal values and skip NULL (b18_gl_*, b18_nan_minmax_small).
TEST(SparkFloatingGreatestLeastTest, nanZeroAndNull) {
    const double nan = std::numeric_limits<double>::quiet_NaN();
    Columns columns;
    columns.emplace_back(column_of<TYPE_DOUBLE>({1.0, nan, -0.0, 0.0, std::nullopt, std::nullopt, 2.0}));
    columns.emplace_back(column_of<TYPE_DOUBLE>({nan, 1.0, 0.0, -0.0, 3.0, std::nullopt, -1.0}));
    auto greatest = SparkMathFunctions::spark_greatest<TYPE_DOUBLE>(nullptr, columns);
    ASSERT_TRUE(greatest.ok()) << greatest.status();
    auto least = SparkMathFunctions::spark_least<TYPE_DOUBLE>(nullptr, columns);
    ASSERT_TRUE(least.ok()) << least.status();
    ColumnViewer<TYPE_DOUBLE> g(greatest.value());
    ColumnViewer<TYPE_DOUBLE> l(least.value());
    // greatest(1, NaN) and greatest(NaN, 1) are NaN; least of them is 1
    EXPECT_TRUE(std::isnan(g.value(0)));
    EXPECT_TRUE(std::isnan(g.value(1)));
    EXPECT_EQ(1.0, l.value(0));
    EXPECT_EQ(1.0, l.value(1));
    // a tie of -0.0 and 0.0 keeps the first argument, in both functions
    EXPECT_TRUE(std::signbit(g.value(2)));
    EXPECT_TRUE(std::signbit(l.value(2)));
    EXPECT_FALSE(std::signbit(g.value(3)));
    EXPECT_FALSE(std::signbit(l.value(3)));
    // NULL is skipped; all NULL is NULL
    EXPECT_EQ(3.0, g.value(4));
    EXPECT_EQ(3.0, l.value(4));
    EXPECT_TRUE(g.is_null(5));
    EXPECT_TRUE(l.is_null(5));
    EXPECT_EQ(2.0, g.value(6));
    EXPECT_EQ(-1.0, l.value(6));

    // FLOAT, three arguments with a NaN in the middle, and constant arguments stay constant
    const float fnan = std::numeric_limits<float>::quiet_NaN();
    Columns floats;
    floats.emplace_back(ColumnHelper::create_const_column<TYPE_FLOAT>(1.5f, 2));
    floats.emplace_back(ColumnHelper::create_const_column<TYPE_FLOAT>(fnan, 2));
    floats.emplace_back(ColumnHelper::create_const_column<TYPE_FLOAT>(-2.0f, 2));
    auto fg = SparkMathFunctions::spark_greatest<TYPE_FLOAT>(nullptr, floats);
    ASSERT_TRUE(fg.ok()) << fg.status();
    EXPECT_TRUE(fg.value()->is_constant());
    EXPECT_TRUE(std::isnan(ColumnViewer<TYPE_FLOAT>(fg.value()).value(1)));
    auto fl = SparkMathFunctions::spark_least<TYPE_FLOAT>(nullptr, floats);
    ASSERT_TRUE(fl.ok()) << fl.status();
    EXPECT_EQ(-2.0f, ColumnViewer<TYPE_FLOAT>(fl.value()).value(0));
}

// Batch 18 (M3/S1): Java's (float) of a double: round to nearest even, an infinity outside the FLOAT range (the native
// CAST(DOUBLE AS FLOAT) of a column is NULL there), NaN and the sign of a zero kept (b18_cast_dbl_float, b18_fl_max).
TEST(SparkDoubleToFloatTest, javaNarrowing) {
    const double max_double = std::numeric_limits<double>::max();
    Columns columns;
    columns.emplace_back(column_of<TYPE_DOUBLE>({max_double, -max_double, 3.4028234663852886E38 * 2, 0.1, -0.0,
                                                 std::numeric_limits<double>::quiet_NaN(), std::nullopt,
                                                 std::nextafter(3.4028235677973366E38, 0.0), 3.4028235677973366E38}));
    auto result = SparkMathFunctions::spark_double_to_float(nullptr, columns);
    ASSERT_TRUE(result.ok()) << result.status();
    ColumnViewer<TYPE_FLOAT> f(result.value());
    const float inf = std::numeric_limits<float>::infinity();
    EXPECT_EQ(inf, f.value(0));
    EXPECT_EQ(-inf, f.value(1));
    EXPECT_EQ(inf, f.value(2));
    EXPECT_EQ(0.1f, f.value(3));
    EXPECT_TRUE(std::signbit(f.value(4)) && f.value(4) == 0.0f);
    EXPECT_TRUE(std::isnan(f.value(5)));
    EXPECT_TRUE(f.is_null(6));
    // above FLT_MAX but below the rounding midpoint: rounds to FLT_MAX, as Java does (3.4028235E38)
    EXPECT_EQ(std::numeric_limits<float>::max(), f.value(7));
    // the double 3.4028235677973366E38 is exactly the midpoint between FLT_MAX and 2^128: ties to even (2^128) is
    // an overflow, Infinity in Java ((float) 3.4028235677973366E38 == Infinity on Java 17)
    EXPECT_EQ(inf, f.value(8));
}

// Batch 21 (audit-b21.md S1-S3): the keys of Spark's NormalizeFloatingNumbers. spark_float_key: -0.0 and 0.0 one key,
// every NaN one key (also a NaN whose bits differ, as inf - inf gives on x86), FLOAT keys equal to the DOUBLE key of the
// same value; spark_float_naaj_key keeps -0.0 apart (Spark's null aware anti join of NOT IN compares the bytes);
// spark_normalize_floating returns 0.0 and the canonical NaN. NULL stays NULL.
TEST(SparkFloatKeyTest, zeroNanAndNull) {
    const double nan = std::numeric_limits<double>::quiet_NaN();
    double other_nan;
    const uint64_t other_bits = 0xfff8000000000001ULL;
    std::memcpy(&other_nan, &other_bits, sizeof(other_nan));
    ASSERT_TRUE(std::isnan(other_nan));
    Columns columns;
    columns.emplace_back(column_of<TYPE_DOUBLE>({0.0, -0.0, nan, other_nan, 1.0, std::nullopt}));

    auto key = SparkMathFunctions::spark_float_key<TYPE_DOUBLE>(nullptr, columns);
    ASSERT_TRUE(key.ok()) << key.status();
    ColumnViewer<TYPE_BIGINT> k(key.value());
    EXPECT_EQ(k.value(0), k.value(1));
    EXPECT_EQ(k.value(2), k.value(3));
    EXPECT_NE(k.value(0), k.value(2));
    EXPECT_NE(k.value(0), k.value(4));
    EXPECT_FALSE(k.is_null(4));
    EXPECT_TRUE(k.is_null(5));

    auto naaj = SparkMathFunctions::spark_float_naaj_key<TYPE_DOUBLE>(nullptr, columns);
    ASSERT_TRUE(naaj.ok()) << naaj.status();
    ColumnViewer<TYPE_BIGINT> n(naaj.value());
    EXPECT_NE(n.value(0), n.value(1));
    EXPECT_EQ(n.value(2), n.value(3));
    EXPECT_EQ(k.value(0), n.value(0));
    EXPECT_TRUE(n.is_null(5));

    auto normalized = SparkMathFunctions::spark_normalize_floating<TYPE_DOUBLE>(nullptr, columns);
    ASSERT_TRUE(normalized.ok()) << normalized.status();
    ColumnViewer<TYPE_DOUBLE> v(normalized.value());
    EXPECT_FALSE(std::signbit(v.value(1)));
    uint64_t bits2;
    uint64_t bits3;
    const double v2 = v.value(2);
    const double v3 = v.value(3);
    std::memcpy(&bits2, &v2, sizeof(bits2));
    std::memcpy(&bits3, &v3, sizeof(bits3));
    EXPECT_EQ(0x7ff8000000000000ULL, bits2);
    EXPECT_EQ(bits2, bits3);
    EXPECT_EQ(1.0, v.value(4));
    EXPECT_TRUE(v.is_null(5));

    // FLOAT: the key of the widened value, so a FLOAT -0.0 and the DOUBLE 0.0 have the same key
    Columns floats;
    floats.emplace_back(column_of<TYPE_FLOAT>({-0.0f, std::numeric_limits<float>::quiet_NaN(), 1.5f}));
    auto fkey = SparkMathFunctions::spark_float_key<TYPE_FLOAT>(nullptr, floats);
    ASSERT_TRUE(fkey.ok()) << fkey.status();
    ColumnViewer<TYPE_BIGINT> fk(fkey.value());
    EXPECT_EQ(k.value(0), fk.value(0));
    EXPECT_EQ(k.value(2), fk.value(1));
    auto fnorm = SparkMathFunctions::spark_normalize_floating<TYPE_FLOAT>(nullptr, floats);
    ASSERT_TRUE(fnorm.ok()) << fnorm.status();
    EXPECT_FALSE(std::signbit(ColumnViewer<TYPE_FLOAT>(fnorm.value()).value(0)));

    // a constant stays constant, a NULL constant is NULL
    Columns constant;
    constant.emplace_back(ColumnHelper::create_const_column<TYPE_DOUBLE>(-0.0, 3));
    auto ckey = SparkMathFunctions::spark_float_key<TYPE_DOUBLE>(nullptr, constant);
    ASSERT_TRUE(ckey.ok()) << ckey.status();
    EXPECT_TRUE(ckey.value()->is_constant());
    EXPECT_EQ(3, ckey.value()->size());
    EXPECT_EQ(k.value(0), ColumnViewer<TYPE_BIGINT>(ckey.value()).value(2));
    Columns only_null;
    only_null.emplace_back(ColumnHelper::create_const_null_column(2));
    auto nkey = SparkMathFunctions::spark_float_key<TYPE_DOUBLE>(nullptr, only_null);
    ASSERT_TRUE(nkey.ok()) << nkey.status();
    EXPECT_TRUE(nkey.value()->only_null());
}

namespace {

// spark_max/spark_min over the values in one state, then merged with a second state of the other values
template <LogicalType Type>
std::pair<double, double> b21_max_min(const std::vector<RunTimeCppType<Type>>& first,
                                      const std::vector<RunTimeCppType<Type>>& second) {
    std::pair<double, double> out;
    for (const char* name : {"spark_max", "spark_min"}) {
        const auto* func = get_aggregate_function(name, Type, Type, false);
        EXPECT_NE(nullptr, func) << name;
        if (func == nullptr) {
            return out;
        }
        std::unique_ptr<FunctionContext> ctx(FunctionContext::create_test_context({type_of(Type)}, type_of(Type)));
        auto update = [&](const std::vector<RunTimeCppType<Type>>& values, AggDataPtr state) {
            auto column = RunTimeColumnType<Type>::create();
            for (auto value : values) {
                column->append(value);
            }
            const Column* columns[1] = {column.get()};
            func->update_batch_single_state(ctx.get(), values.size(), columns, state);
        };
        auto a = ManagedAggrState::create(ctx.get(), func);
        auto b = ManagedAggrState::create(ctx.get(), func);
        update(first, a->state());
        update(second, b->state());
        auto serde = RunTimeColumnType<Type>::create();
        func->serialize_to_column(ctx.get(), b->state(), serde.get());
        func->merge(ctx.get(), serde.get(), a->state(), 0);
        auto result = RunTimeColumnType<Type>::create();
        func->finalize_to_column(ctx.get(), a->state(), result.get());
        (std::string(name) == "spark_max" ? out.first : out.second) = result->get_data()[0];
    }
    return out;
}

} // namespace

// Batch 21 (audit-b21.md S4): Spark's max/min of FLOAT/DOUBLE (b18_nan_minmax, b18_nan_minmax_small): max is NaN when
// a value is NaN, min skips NaN unless every value is NaN, -0.0 equals 0.0 and the first one stays; the native max/min
// return the initial -1.797e308 / 1.797e308 for a group of NaN.
TEST(SparkMaxMinTest, nanIsTheGreatest) {
    const double nan = std::numeric_limits<double>::quiet_NaN();
    const double inf = std::numeric_limits<double>::infinity();
    auto r = b21_max_min<TYPE_DOUBLE>({0.0, nan}, {-inf});
    EXPECT_TRUE(std::isnan(r.first));
    EXPECT_EQ(-inf, r.second);
    r = b21_max_min<TYPE_DOUBLE>({nan}, {nan});
    EXPECT_TRUE(std::isnan(r.first));
    EXPECT_TRUE(std::isnan(r.second));
    // the NaN of one partial state, the numbers of the other
    r = b21_max_min<TYPE_DOUBLE>({nan}, {2.0, -3.0});
    EXPECT_TRUE(std::isnan(r.first));
    EXPECT_EQ(-3.0, r.second);
    r = b21_max_min<TYPE_DOUBLE>({-inf}, {-inf});
    EXPECT_EQ(-inf, r.first);
    EXPECT_EQ(-inf, r.second);
    r = b21_max_min<TYPE_DOUBLE>({-0.0, 0.0}, {});
    EXPECT_TRUE(std::signbit(r.first));
    EXPECT_TRUE(std::signbit(r.second));
    const float fnan = std::numeric_limits<float>::quiet_NaN();
    auto f = b21_max_min<TYPE_FLOAT>({1.0f, fnan, 5.0f}, {std::numeric_limits<float>::max()});
    EXPECT_TRUE(std::isnan(f.first));
    EXPECT_EQ(1.0, f.second);
}

// The window form: the removable frame recomputes when the row that leaves is the current result, NaN included.
TEST(SparkMaxMinTest, windowFrameWithNan) {
    const double nan = std::numeric_limits<double>::quiet_NaN();
    const auto* func = get_aggregate_function("spark_max", TYPE_DOUBLE, TYPE_DOUBLE, false);
    ASSERT_NE(nullptr, func);
    std::unique_ptr<FunctionContext> ctx(
            FunctionContext::create_test_context({type_of(TYPE_DOUBLE)}, type_of(TYPE_DOUBLE)));
    auto column = DoubleColumn::create();
    for (double value : {nan, 1.0, 2.0}) {
        column->append(value);
    }
    const Column* columns[1] = {column.get()};
    auto state = ManagedAggrState::create(ctx.get(), func);
    // frame [0, 1]: NaN
    func->update_batch_single_state_with_frame(ctx.get(), state->state(), columns, 0, 3, 0, 2);
    auto out = DoubleColumn::create();
    func->finalize_to_column(ctx.get(), state->state(), out.get());
    EXPECT_TRUE(std::isnan(out->get_data()[0]));
    // slide by one row (rows 1 PRECEDING .. CURRENT ROW at row 2): NaN leaves, the frame [1, 2] is 2
    func->update_state_removable_cumulatively(ctx.get(), state->state(), columns, 2, 0, 3, -1, 0, false, false,
                                              false);
    func->finalize_to_column(ctx.get(), state->state(), out.get());
    EXPECT_EQ(2.0, out->get_data()[1]);
}

} // namespace starrocks
