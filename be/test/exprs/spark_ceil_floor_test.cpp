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

#include "exprs/math_functions.h"

#include <gtest/gtest.h>

#include <cstdint>
#include <memory>
#include <string>
#include <vector>

#include "column/column_helper.h"
#include "column/const_column.h"
#include "column/nullable_column.h"
#include "exprs/function_helper.h"
#include "runtime/decimalv3.h"
#include "runtime/types.h"

namespace starrocks {

namespace {

using SparkFn = StatusOr<ColumnPtr> (*)(FunctionContext*, const Columns&);

// Builds a DECIMAL128 column with the given logical precision/scale. The Spark dialect
// widens DECIMAL32/DECIMAL64 arguments to DECIMAL128 in the frontend, so the backend always
// sees an int128 column whose logical precision identifies the original width.
ColumnPtr build_decimal_column(int precision, int scale, const std::vector<std::string>& values,
                               const std::vector<uint8_t>& null_flags = {}) {
    auto data = DecimalV3Column<int128_t>::create(precision, scale);
    auto nulls = NullColumn::create();
    for (size_t i = 0; i < values.size(); ++i) {
        if (i < null_flags.size() && null_flags[i] != 0) {
            data->append_default(1);
            nulls->append(1);
            continue;
        }
        int128_t value = 0;
        bool overflow = DecimalV3Cast::from_string<int128_t>(&value, precision, scale, values[i].data(),
                                                             values[i].size());
        EXPECT_FALSE(overflow) << "invalid decimal literal: " << values[i];
        data->append(value);
        nulls->append(0);
    }
    if (null_flags.empty()) {
        return data;
    }
    return NullableColumn::create(std::move(data), std::move(nulls));
}

FunctionContext::TypeDesc decimal_type(int precision, int scale) {
    FunctionContext::TypeDesc type;
    type.type = TYPE_DECIMAL128;
    type.precision = precision;
    type.scale = scale;
    return type;
}

ColumnPtr apply_spark_fn(SparkFn fn, const ColumnPtr& input, int input_precision, int input_scale,
                         int result_precision) {
    Columns columns;
    columns.emplace_back(input);
    std::unique_ptr<FunctionContext> ctx(FunctionContext::create_test_context(
            std::vector<FunctionContext::TypeDesc>{decimal_type(input_precision, input_scale)},
            decimal_type(result_precision, 0)));
    auto result = fn(ctx.get(), columns);
    EXPECT_TRUE(result.ok());
    return result.value();
}

// Reads row `row` from a plain, nullable or constant result column.
int128_t value_at(const ColumnPtr& column, size_t row) {
    const Column* data = column.get();
    ColumnPtr unwrapped;
    if (data->is_constant()) {
        unwrapped = FunctionHelper::get_data_column_of_const(column);
        data = unwrapped.get();
        row = 0;
    }
    if (data->is_nullable()) {
        const auto* nullable = down_cast<const NullableColumn*>(data);
        EXPECT_FALSE(nullable->is_null(row));
        data = nullable->data_column().get();
    }
    return down_cast<const DecimalV3Column<int128_t>*>(data)->get_data()[row];
}

void expect_values(const ColumnPtr& result, int result_precision, const std::vector<std::string>& expected) {
    ASSERT_EQ(expected.size(), result->size());
    ASSERT_FALSE(result->is_nullable());
    for (size_t i = 0; i < expected.size(); ++i) {
        EXPECT_EQ(expected[i], DecimalV3Cast::to_string<int128_t>(value_at(result, i), result_precision, 0))
                << "row " << i;
    }
}

} // namespace

class SparkCeilFloorTest : public ::testing::Test {};

TEST_F(SparkCeilFloorTest, ceilBasic) {
    constexpr int precision = 10;
    constexpr int scale = 1;
    // ceil(2.3) = 3, ceil(2.0) = 2, ceil(-2.3) = -2, ceil(2.9) = 3, ceil(-2.0) = -2.
    auto input = build_decimal_column(precision, scale, {"2.3", "2.0", "-2.3", "0.0", "2.9", "-2.0"});
    auto result = apply_spark_fn(MathFunctions::spark_ceil, input, precision, scale, precision - scale + 1);
    expect_values(result, precision - scale + 1, {"3", "2", "-2", "0", "3", "-2"});
    ASSERT_FALSE(result->is_constant());
    const auto* result_data = ColumnHelper::cast_to_raw<TYPE_DECIMAL128>(result);
    ASSERT_EQ(precision - scale + 1, result_data->precision());
    ASSERT_EQ(0, result_data->scale());
}

TEST_F(SparkCeilFloorTest, floorBasic) {
    constexpr int precision = 10;
    constexpr int scale = 1;
    // floor(2.9) = 2, floor(-2.3) = -3, floor(2.0) = 2, floor(-2.0) = -2.
    auto input = build_decimal_column(precision, scale, {"2.9", "-2.3", "2.0", "-2.0", "0.0"});
    auto result = apply_spark_fn(MathFunctions::spark_floor, input, precision, scale, precision - scale + 1);
    expect_values(result, precision - scale + 1, {"2", "-3", "2", "-2", "0"});
    ASSERT_FALSE(result->is_constant());
}

TEST_F(SparkCeilFloorTest, smallMagnitudes) {
    constexpr int precision = 5;
    constexpr int scale = 1;
    // Values whose absolute value is below 1 must still round to +/-1, not to 0.
    auto input = build_decimal_column(precision, scale, {"0.3", "-0.3", "0.9", "-0.9", "0.0"});
    auto ceil = apply_spark_fn(MathFunctions::spark_ceil, input, precision, scale, precision - scale + 1);
    expect_values(ceil, precision - scale + 1, {"1", "0", "1", "0", "0"});
    auto floor = apply_spark_fn(MathFunctions::spark_floor, input, precision, scale, precision - scale + 1);
    expect_values(floor, precision - scale + 1, {"0", "-1", "0", "-1", "0"});
}

TEST_F(SparkCeilFloorTest, widenedDecimalWidths) {
    {
        // Logical DECIMAL32(9,2).
        auto input = build_decimal_column(9, 2, {"2.31", "-2.31"});
        auto ceil = apply_spark_fn(MathFunctions::spark_ceil, input, 9, 2, 9 - 2 + 1);
        expect_values(ceil, 9 - 2 + 1, {"3", "-2"});
        auto floor = apply_spark_fn(MathFunctions::spark_floor, input, 9, 2, 9 - 2 + 1);
        expect_values(floor, 9 - 2 + 1, {"2", "-3"});
    }
    {
        // Logical DECIMAL64(18,4).
        auto input = build_decimal_column(18, 4, {"12345678901234.5678", "-12345678901234.5678"});
        auto ceil = apply_spark_fn(MathFunctions::spark_ceil, input, 18, 4, 18 - 4 + 1);
        expect_values(ceil, 18 - 4 + 1, {"12345678901235", "-12345678901234"});
        auto floor = apply_spark_fn(MathFunctions::spark_floor, input, 18, 4, 18 - 4 + 1);
        expect_values(floor, 18 - 4 + 1, {"12345678901234", "-12345678901235"});
    }
}

TEST_F(SparkCeilFloorTest, exactIntegerScaleZero) {
    constexpr int precision = 38;
    const std::vector<std::string> values = {"99999999999999999999999999999999999999",
                                             "-99999999999999999999999999999999999999", "0"};
    auto input = build_decimal_column(precision, 0, values);
    auto ceil = apply_spark_fn(MathFunctions::spark_ceil, input, precision, 0, precision);
    expect_values(ceil, precision,
                  {"99999999999999999999999999999999999999", "-99999999999999999999999999999999999999", "0"});
    auto floor = apply_spark_fn(MathFunctions::spark_floor, input, precision, 0, precision);
    expect_values(floor, precision,
                  {"99999999999999999999999999999999999999", "-99999999999999999999999999999999999999", "0"});
}

TEST_F(SparkCeilFloorTest, largeValuesDoNotGoThroughDouble) {
    constexpr int precision = 38;
    constexpr int scale = 2;
    // 36 nines before the decimal point; a double cannot hold this value exactly.
    auto input = build_decimal_column(precision, scale, {"999999999999999999999999999999999999.99",
                                                         "-999999999999999999999999999999999999.99"});
    auto ceil = apply_spark_fn(MathFunctions::spark_ceil, input, precision, scale, precision - scale + 1);
    expect_values(ceil, precision - scale + 1,
                  {"1000000000000000000000000000000000000", "-999999999999999999999999999999999999"});
    auto floor = apply_spark_fn(MathFunctions::spark_floor, input, precision, scale, precision - scale + 1);
    expect_values(floor, precision - scale + 1,
                  {"999999999999999999999999999999999999", "-1000000000000000000000000000000000000"});
}

TEST_F(SparkCeilFloorTest, nullRowsStayNull) {
    constexpr int precision = 10;
    constexpr int scale = 1;
    auto input = build_decimal_column(precision, scale, {"2.3", "0.0", "-2.3"}, {0, 1, 0});
    auto ceil = apply_spark_fn(MathFunctions::spark_ceil, input, precision, scale, precision - scale + 1);
    ASSERT_TRUE(ceil->is_nullable());
    ASSERT_TRUE(ceil->is_null(1));
    EXPECT_EQ("3", DecimalV3Cast::to_string<int128_t>(value_at(ceil, 0), precision - scale + 1, 0));
    EXPECT_EQ("-2", DecimalV3Cast::to_string<int128_t>(value_at(ceil, 2), precision - scale + 1, 0));

    auto floor = apply_spark_fn(MathFunctions::spark_floor, input, precision, scale, precision - scale + 1);
    ASSERT_TRUE(floor->is_nullable());
    ASSERT_TRUE(floor->is_null(1));
    EXPECT_EQ("2", DecimalV3Cast::to_string<int128_t>(value_at(floor, 0), precision - scale + 1, 0));
    EXPECT_EQ("-3", DecimalV3Cast::to_string<int128_t>(value_at(floor, 2), precision - scale + 1, 0));
}

TEST_F(SparkCeilFloorTest, constInputStaysConst) {
    constexpr int precision = 10;
    constexpr int scale = 1;
    constexpr size_t num_rows = 4;

    auto ceil_input = ConstColumn::create(build_decimal_column(precision, scale, {"2.3"}), num_rows);
    auto ceil = apply_spark_fn(MathFunctions::spark_ceil, ceil_input, precision, scale, precision - scale + 1);
    ASSERT_TRUE(ceil->is_constant());
    ASSERT_EQ(num_rows, ceil->size());
    for (size_t i = 0; i < num_rows; ++i) {
        EXPECT_EQ("3", DecimalV3Cast::to_string<int128_t>(value_at(ceil, i), precision - scale + 1, 0));
    }

    auto floor_input = ConstColumn::create(build_decimal_column(precision, scale, {"-2.3"}), num_rows);
    auto floor = apply_spark_fn(MathFunctions::spark_floor, floor_input, precision, scale, precision - scale + 1);
    ASSERT_TRUE(floor->is_constant());
    ASSERT_EQ(num_rows, floor->size());
    for (size_t i = 0; i < num_rows; ++i) {
        EXPECT_EQ("-3", DecimalV3Cast::to_string<int128_t>(value_at(floor, i), precision - scale + 1, 0));
    }
}

} // namespace starrocks
