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
#include <limits>
#include <memory>
#include <optional>
#include <string>
#include <vector>

#include "column/column_builder.h"
#include "column/column_helper.h"
#include "column/const_column.h"
#include "column/nullable_column.h"
#include "exprs/function_context.h"
#include "exprs/math_functions.h"
#include "runtime/decimalv3.h"
#include "runtime/types.h"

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

// A DECIMAL column of the family `Type`; std::nullopt is a NULL row.
template <LogicalType Type>
ColumnPtr decimal_column_of(int precision, int scale, const std::vector<std::optional<std::string>>& values) {
    using CppType = RunTimeCppType<Type>;
    ColumnBuilder<Type> builder(static_cast<int32_t>(values.size()), precision, scale);
    for (const auto& value : values) {
        if (!value.has_value()) {
            builder.append_null();
            continue;
        }
        CppType unscaled{};
        const bool overflow =
                DecimalV3Cast::from_string<CppType>(&unscaled, precision, scale, value->data(), value->size());
        EXPECT_FALSE(overflow) << *value;
        builder.append(unscaled);
    }
    return builder.build(false);
}

ColumnPtr call(SparkFn fn, const FunctionContext::TypeDesc& left_type, const FunctionContext::TypeDesc& right_type,
               const FunctionContext::TypeDesc& result_type, ColumnPtr left, ColumnPtr right) {
    std::unique_ptr<FunctionContext> ctx(FunctionContext::create_test_context(
            std::vector<FunctionContext::TypeDesc>{left_type, right_type}, result_type));
    Columns columns{std::move(left), std::move(right)};
    auto result = fn(ctx.get(), columns);
    EXPECT_TRUE(result.ok()) << result.status();
    return result.value();
}

template <typename T>
std::optional<T> row_of(const ColumnPtr& column, size_t row) {
    if (column->is_null(row)) {
        return std::nullopt;
    }
    return column->get(row).get<T>();
}

template <LogicalType Type>
std::optional<std::string> decimal_row(const ColumnPtr& column, size_t row, int precision, int scale) {
    using CppType = RunTimeCppType<Type>;
    if (column->is_null(row)) {
        return std::nullopt;
    }
    return DecimalV3Cast::to_string<CppType>(column->get(row).get<CppType>(), precision, scale);
}

template <LogicalType Type>
void expect_integral_pmod(const std::vector<std::optional<RunTimeCppType<Type>>>& a,
                          const std::vector<std::optional<RunTimeCppType<Type>>>& b,
                          const std::vector<std::optional<RunTimeCppType<Type>>>& expected) {
    using CppType = RunTimeCppType<Type>;
    auto result = call(MathFunctions::spark_pmod<Type>, type_of(Type), type_of(Type), type_of(Type),
                       column_of<Type>(a), column_of<Type>(b));
    ASSERT_EQ(expected.size(), result->size());
    for (size_t row = 0; row < expected.size(); ++row) {
        EXPECT_EQ(expected[row], row_of<CppType>(result, row)) << "row " << row;
    }
}

} // namespace

// Expected values: Spark 3.5.2, spark.sql.ansi.enabled=false (scratchpad drafts/be/sp1.out, sp2.out).
TEST(SparkPmodTest, matchesSpark) {
    constexpr int32_t INT_MIN_VALUE = std::numeric_limits<int32_t>::min();
    expect_integral_pmod<TYPE_INT>({-7, 7, -7, 0, INT_MIN_VALUE, -2147483647, 1, std::nullopt},
                                   {3, -3, -3, -3, -1, INT_MIN_VALUE, 0, 3},
                                   {2, 1, -1, 0, 0, 1, std::nullopt, std::nullopt});

    // (-7.5, 2) = 0.5
    auto doubles = call(MathFunctions::spark_pmod<TYPE_DOUBLE>, type_of(TYPE_DOUBLE), type_of(TYPE_DOUBLE),
                        type_of(TYPE_DOUBLE), column_of<TYPE_DOUBLE>({-7.5}), column_of<TYPE_DOUBLE>({2.0}));
    EXPECT_EQ(std::optional<double>(0.5), row_of<double>(doubles, 0));

    // DECIMAL: pmod(-7.25 DECIMAL(3,2), 2.0 DECIMAL(2,1)) = 0.75 DECIMAL(3,2)
    auto small = call(MathFunctions::spark_pmod<TYPE_DECIMAL32>, type_of(TYPE_DECIMAL32, 3, 2),
                      type_of(TYPE_DECIMAL32, 2, 1), type_of(TYPE_DECIMAL32, 3, 2),
                      decimal_column_of<TYPE_DECIMAL32>(3, 2, {"-7.25"}),
                      decimal_column_of<TYPE_DECIMAL32>(2, 1, {"2.0"}));
    EXPECT_EQ(std::optional<std::string>("0.75"), (decimal_row<TYPE_DECIMAL32>(small, 0, 3, 2)));

    // DECIMAL(38,0): pmod(-1, 10^38 - 1) = 10^38 - 2
    auto wide = call(MathFunctions::spark_pmod<TYPE_DECIMAL128>, type_of(TYPE_DECIMAL128, 38, 0),
                     type_of(TYPE_DECIMAL128, 38, 0), type_of(TYPE_DECIMAL128, 38, 0),
                     decimal_column_of<TYPE_DECIMAL128>(38, 0, {"-1"}),
                     decimal_column_of<TYPE_DECIMAL128>(38, 0, {"99999999999999999999999999999999999999"}));
    EXPECT_EQ(std::optional<std::string>("99999999999999999999999999999999999998"),
              (decimal_row<TYPE_DECIMAL128>(wide, 0, 38, 0)));
}

// byte/short are promoted to int in Java, int/long wrap in r + n, and MIN % -1 is 0.
TEST(SparkPmodTest, integralTypesFollowJavaArithmetic) {
    expect_integral_pmod<TYPE_TINYINT>({-7, -128, -100}, {3, -1, -128}, {2, 0, -100});
    expect_integral_pmod<TYPE_SMALLINT>({-7, -100}, {3, -32768}, {2, -100});
    constexpr int64_t LONG_MIN_VALUE = std::numeric_limits<int64_t>::min();
    expect_integral_pmod<TYPE_BIGINT>({7, -9223372036854775807LL, LONG_MIN_VALUE}, {-3, LONG_MIN_VALUE, -1},
                                      {1, 1, 0});
}

// fmod in the argument precision; NaN and -0.0 are kept, a zero divisor (also -0.0) is NULL.
TEST(SparkPmodTest, floatingPointKeepsIeeeResults) {
    const double inf = std::numeric_limits<double>::infinity();
    const double nan = std::numeric_limits<double>::quiet_NaN();
    auto doubles = call(MathFunctions::spark_pmod<TYPE_DOUBLE>, type_of(TYPE_DOUBLE), type_of(TYPE_DOUBLE),
                        type_of(TYPE_DOUBLE), column_of<TYPE_DOUBLE>({-1e-20, nan, 5.0, -5.0, 5.0, -0.0, -inf, 5.0}),
                        column_of<TYPE_DOUBLE>({1.0, 2.0, inf, inf, 0.0, 3.0, 3.0, -0.0}));
    EXPECT_EQ(std::optional<double>(0.0), row_of<double>(doubles, 0));
    EXPECT_TRUE(std::isnan(*row_of<double>(doubles, 1)));
    EXPECT_EQ(std::optional<double>(5.0), row_of<double>(doubles, 2));
    EXPECT_TRUE(std::isnan(*row_of<double>(doubles, 3))); // r + n = Infinity, Infinity % Infinity = NaN
    EXPECT_FALSE(row_of<double>(doubles, 4).has_value());
    EXPECT_TRUE(std::signbit(*row_of<double>(doubles, 5))); // -0.0
    EXPECT_TRUE(std::isnan(*row_of<double>(doubles, 6)));
    EXPECT_FALSE(row_of<double>(doubles, 7).has_value());

    auto floats = call(MathFunctions::spark_pmod<TYPE_FLOAT>, type_of(TYPE_FLOAT), type_of(TYPE_FLOAT),
                       type_of(TYPE_FLOAT), column_of<TYPE_FLOAT>({-7.5f, -1e-10f, -1e-10f}),
                       column_of<TYPE_FLOAT>({2.0f, 1.0f, -1.0f}));
    EXPECT_EQ(std::optional<float>(0.5f), row_of<float>(floats, 0));
    // -1e-10f + 1f rounds to 1f in float, so the result is 0, not 0.9999999999
    EXPECT_EQ(std::optional<float>(0.0f), row_of<float>(floats, 1));
    EXPECT_TRUE(std::signbit(*row_of<float>(floats, 2))); // -0.0
}

TEST(SparkPmodTest, decimalScalesAndOverflow) {
    // DECIMAL(3,2) % DECIMAL(2,1): 1.25 and -1.25
    auto signs = call(MathFunctions::spark_pmod<TYPE_DECIMAL32>, type_of(TYPE_DECIMAL32, 3, 2),
                      type_of(TYPE_DECIMAL32, 2, 1), type_of(TYPE_DECIMAL32, 3, 2),
                      decimal_column_of<TYPE_DECIMAL32>(3, 2, {"7.25", "-7.25"}),
                      decimal_column_of<TYPE_DECIMAL32>(2, 1, {"-2.0", "-2.0"}));
    EXPECT_EQ(std::optional<std::string>("1.25"), (decimal_row<TYPE_DECIMAL32>(signs, 0, 3, 2)));
    EXPECT_EQ(std::optional<std::string>("-1.25"), (decimal_row<TYPE_DECIMAL32>(signs, 1, 3, 2)));

    // DECIMAL(5,3) % DECIMAL(1,0) -> DECIMAL(4,3): 0.745; DECIMAL(1,0) % DECIMAL(2,1) -> DECIMAL(2,1): 0.5
    auto mixed = call(MathFunctions::spark_pmod<TYPE_DECIMAL32>, type_of(TYPE_DECIMAL32, 5, 3),
                      type_of(TYPE_DECIMAL32, 1, 0), type_of(TYPE_DECIMAL32, 4, 3),
                      decimal_column_of<TYPE_DECIMAL32>(5, 3, {"-7.255"}),
                      decimal_column_of<TYPE_DECIMAL32>(1, 0, {"2"}));
    EXPECT_EQ(std::optional<std::string>("0.745"), (decimal_row<TYPE_DECIMAL32>(mixed, 0, 4, 3)));
    auto mixed2 = call(MathFunctions::spark_pmod<TYPE_DECIMAL32>, type_of(TYPE_DECIMAL32, 1, 0),
                       type_of(TYPE_DECIMAL32, 2, 1), type_of(TYPE_DECIMAL32, 2, 1),
                       decimal_column_of<TYPE_DECIMAL32>(1, 0, {"-7"}),
                       decimal_column_of<TYPE_DECIMAL32>(2, 1, {"2.5"}));
    EXPECT_EQ(std::optional<std::string>("0.5"), (decimal_row<TYPE_DECIMAL32>(mixed2, 0, 2, 1)));

    // DECIMAL(10,0): pmod(-5, 3) = 1, pmod(5, 0) = NULL, NULL argument = NULL
    auto mid = call(MathFunctions::spark_pmod<TYPE_DECIMAL64>, type_of(TYPE_DECIMAL64, 10, 0),
                    type_of(TYPE_DECIMAL64, 10, 0), type_of(TYPE_DECIMAL64, 10, 0),
                    decimal_column_of<TYPE_DECIMAL64>(10, 0, {"-5", "5", std::nullopt}),
                    decimal_column_of<TYPE_DECIMAL64>(10, 0, {"3", "0", "3"}));
    EXPECT_EQ(std::optional<std::string>("1"), (decimal_row<TYPE_DECIMAL64>(mid, 0, 10, 0)));
    EXPECT_FALSE((decimal_row<TYPE_DECIMAL64>(mid, 1, 10, 0)).has_value());
    EXPECT_FALSE((decimal_row<TYPE_DECIMAL64>(mid, 2, 10, 0)).has_value());

    // 38 + 38 digits: exact in int256
    auto exact = call(MathFunctions::spark_pmod<TYPE_DECIMAL128>, type_of(TYPE_DECIMAL128, 38, 0),
                      type_of(TYPE_DECIMAL128, 38, 38), type_of(TYPE_DECIMAL128, 38, 38),
                      decimal_column_of<TYPE_DECIMAL128>(38, 0, {"12345678901234567890123456789012345678"}),
                      decimal_column_of<TYPE_DECIMAL128>(38, 38, {"0.00000000000000000000000000000000000001"}));
    EXPECT_EQ(std::optional<std::string>("0.00000000000000000000000000000000000000"),
              (decimal_row<TYPE_DECIMAL128>(exact, 0, 38, 38)));
    // r + n needs 75 digits: NULL like Spark's checkDecimalOverflow
    auto overflow = call(MathFunctions::spark_pmod<TYPE_DECIMAL128>, type_of(TYPE_DECIMAL128, 38, 38),
                         type_of(TYPE_DECIMAL128, 38, 0), type_of(TYPE_DECIMAL128, 38, 38),
                         decimal_column_of<TYPE_DECIMAL128>(38, 38, {"-0.00000000000000000000000000000000000001"}),
                         decimal_column_of<TYPE_DECIMAL128>(38, 0, {"12345678901234567890123456789012345678"}));
    EXPECT_FALSE((decimal_row<TYPE_DECIMAL128>(overflow, 0, 38, 38)).has_value());
    auto overflow2 = call(MathFunctions::spark_pmod<TYPE_DECIMAL128>, type_of(TYPE_DECIMAL128, 38, 10),
                          type_of(TYPE_DECIMAL128, 38, 0), type_of(TYPE_DECIMAL128, 38, 10),
                          decimal_column_of<TYPE_DECIMAL128>(38, 10, {"-9999999999999999999999999999.9999999999"}),
                          decimal_column_of<TYPE_DECIMAL128>(38, 0, {"99999999999999999999999999999999999999"}));
    EXPECT_FALSE((decimal_row<TYPE_DECIMAL128>(overflow2, 0, 38, 10)).has_value());
    auto scaled = call(MathFunctions::spark_pmod<TYPE_DECIMAL128>, type_of(TYPE_DECIMAL128, 38, 10),
                       type_of(TYPE_DECIMAL128, 38, 0), type_of(TYPE_DECIMAL128, 38, 10),
                       decimal_column_of<TYPE_DECIMAL128>(38, 10, {"-1"}),
                       decimal_column_of<TYPE_DECIMAL128>(38, 0, {"3"}));
    EXPECT_EQ(std::optional<std::string>("2.0000000000"), (decimal_row<TYPE_DECIMAL128>(scaled, 0, 38, 10)));
}

TEST(SparkPmodTest, constantArgumentsFoldToConstant) {
    auto result = call(MathFunctions::spark_pmod<TYPE_INT>, type_of(TYPE_INT), type_of(TYPE_INT), type_of(TYPE_INT),
                       ColumnHelper::create_const_column<TYPE_INT>(-7, 4),
                       ColumnHelper::create_const_column<TYPE_INT>(3, 4));
    ASSERT_TRUE(result->is_constant());
    ASSERT_EQ(4, result->size());
    EXPECT_EQ(std::optional<int32_t>(2), row_of<int32_t>(result, 3));
    auto nulls = call(MathFunctions::spark_pmod<TYPE_INT>, type_of(TYPE_INT), type_of(TYPE_INT), type_of(TYPE_INT),
                      ColumnHelper::create_const_null_column(4), ColumnHelper::create_const_column<TYPE_INT>(3, 4));
    EXPECT_TRUE(nulls->only_null());
}

// Spark 3.5.2 ansi=false (drafts/be/sp1.out): truncation towards zero, then the low bits of the target type.
TEST(SparkDecimalToIntegralTest, truncatesAndWrapsLikeSpark) {
    auto decimal = [](int precision, int scale, const std::vector<std::optional<std::string>>& values) {
        return decimal_column_of<TYPE_DECIMAL128>(precision, scale, values);
    };
    auto run = [](SparkFn fn, LogicalType result, int precision, int scale, ColumnPtr input) {
        std::unique_ptr<FunctionContext> ctx(FunctionContext::create_test_context(
                std::vector<FunctionContext::TypeDesc>{type_of(TYPE_DECIMAL128, precision, scale)}, type_of(result)));
        Columns columns{std::move(input)};
        auto r = fn(ctx.get(), columns);
        EXPECT_TRUE(r.ok()) << r.status();
        return r.value();
    };

    auto ints = run(MathFunctions::spark_decimal_to_integral<TYPE_INT>, TYPE_INT, 20, 1,
                    decimal(20, 1, {"12345678901.9", "-12345678901.9", "4294967296.7", std::nullopt}));
    EXPECT_EQ(std::optional<int32_t>(-539222987), row_of<int32_t>(ints, 0));
    EXPECT_EQ(std::optional<int32_t>(539222987), row_of<int32_t>(ints, 1));
    EXPECT_EQ(std::optional<int32_t>(0), row_of<int32_t>(ints, 2));
    EXPECT_FALSE(row_of<int32_t>(ints, 3).has_value());

    auto longs = run(MathFunctions::spark_decimal_to_integral<TYPE_BIGINT>, TYPE_BIGINT, 20, 1,
                     decimal(20, 1, {"12345678901.9"}));
    EXPECT_EQ(std::optional<int64_t>(12345678901LL), row_of<int64_t>(longs, 0));
    auto shorts = run(MathFunctions::spark_decimal_to_integral<TYPE_SMALLINT>, TYPE_SMALLINT, 20, 1,
                      decimal(20, 1, {"12345678901.9"}));
    EXPECT_EQ(std::optional<int16_t>(7221), row_of<int16_t>(shorts, 0));
    auto bytes = run(MathFunctions::spark_decimal_to_integral<TYPE_TINYINT>, TYPE_TINYINT, 20, 1,
                     decimal(20, 1, {"12345678901.9"}));
    EXPECT_EQ(std::optional<int8_t>(53), row_of<int8_t>(bytes, 0));

    // beyond 64 bits: BigDecimal.longValue keeps the low 64 bits of the two's complement
    auto huge = decimal(38, 0, {"99999999999999999999999999999999999999", "-99999999999999999999999999999999999999"});
    auto huge_long = run(MathFunctions::spark_decimal_to_integral<TYPE_BIGINT>, TYPE_BIGINT, 38, 0, huge);
    EXPECT_EQ(std::optional<int64_t>(687399551400673279LL), row_of<int64_t>(huge_long, 0));
    EXPECT_EQ(std::optional<int64_t>(-687399551400673279LL), row_of<int64_t>(huge_long, 1));
    auto huge_int = run(MathFunctions::spark_decimal_to_integral<TYPE_INT>, TYPE_INT, 38, 0, huge);
    EXPECT_EQ(std::optional<int32_t>(-1), row_of<int32_t>(huge_int, 0));
    auto huge_byte = run(MathFunctions::spark_decimal_to_integral<TYPE_TINYINT>, TYPE_TINYINT, 38, 0, huge);
    EXPECT_EQ(std::optional<int8_t>(1), row_of<int8_t>(huge_byte, 1));
    auto wide_long = run(MathFunctions::spark_decimal_to_integral<TYPE_BIGINT>, TYPE_BIGINT, 21, 1,
                         decimal(21, 1, {"12345678901234567890.5"}));
    EXPECT_EQ(std::optional<int64_t>(-6101065172474983726LL), row_of<int64_t>(wide_long, 0));

    // narrow targets
    auto narrow = run(MathFunctions::spark_decimal_to_integral<TYPE_TINYINT>, TYPE_TINYINT, 5, 2,
                      decimal(5, 2, {"-2.90", "128.50", "-129.99"}));
    EXPECT_EQ(std::optional<int8_t>(-2), row_of<int8_t>(narrow, 0));
    EXPECT_EQ(std::optional<int8_t>(-128), row_of<int8_t>(narrow, 1));
    EXPECT_EQ(std::optional<int8_t>(127), row_of<int8_t>(narrow, 2));
    auto short_edge = run(MathFunctions::spark_decimal_to_integral<TYPE_SMALLINT>, TYPE_SMALLINT, 5, 0,
                          decimal(5, 0, {"32768"}));
    EXPECT_EQ(std::optional<int16_t>(-32768), row_of<int16_t>(short_edge, 0));
    auto int_edge = run(MathFunctions::spark_decimal_to_integral<TYPE_INT>, TYPE_INT, 38, 38,
                        decimal(38, 38, {"0.99999999999999999999999999999999999999"}));
    EXPECT_EQ(std::optional<int32_t>(0), row_of<int32_t>(int_edge, 0));
}

// shiftleft / shiftright / shiftrightunsigned (also the 4.2 operators): Java's <<, >>, >>>. Expected values are the
// Spark 3.5.2 / 4.2.0 results of research/evidence-p1/expected.md V8 and of drafts-p1/be/harness (oracle-*.out, which
// the harness compares with the same kernel on 12690 more operand pairs).
template <LogicalType Type>
void expect_shift(SparkFn fn, const std::vector<std::optional<RunTimeCppType<Type>>>& values,
                  const std::vector<std::optional<int32_t>>& distances,
                  const std::vector<std::optional<RunTimeCppType<Type>>>& expected) {
    using CppType = RunTimeCppType<Type>;
    auto result = call(fn, type_of(Type), type_of(TYPE_INT), type_of(Type), column_of<Type>(values),
                       column_of<TYPE_INT>(distances));
    ASSERT_EQ(expected.size(), result->size());
    for (size_t row = 0; row < expected.size(); ++row) {
        EXPECT_EQ(expected[row], row_of<CppType>(result, row)) << "row " << row;
    }
}

TEST(SparkMathShiftTest, intShiftsFollowJava) {
    const std::vector<std::optional<int32_t>> values = {5, -8, -8, 1, 1, 1, 1, 2147483647, -2147483648, -2147483648};
    const std::vector<std::optional<int32_t>> distances = {1, 1, 33, 33, 32, -1, 31, 1, 31, 32};
    expect_shift<TYPE_INT>(MathFunctions::spark_shift_left<TYPE_INT>, values, distances,
                           {10, -16, -16, 2, 1, -2147483648, -2147483648, -2, 0, -2147483648});
    expect_shift<TYPE_INT>(MathFunctions::spark_shift_right<TYPE_INT>, values, distances,
                           {2, -4, -4, 0, 1, 0, 0, 1073741823, -1, -2147483648});
    // shiftrightunsigned(-8, 1) is 2147483644, not 124 (a TINYINT shift) as the StarRocks function gave
    expect_shift<TYPE_INT>(MathFunctions::spark_shift_right_unsigned<TYPE_INT>, values, distances,
                           {2, 2147483644, 2147483644, 0, 1, 0, 0, 1073741823, 1, -2147483648});
}

TEST(SparkMathShiftTest, bigintShiftsFollowJava) {
    const int64_t min = std::numeric_limits<int64_t>::min();
    const int64_t max = std::numeric_limits<int64_t>::max();
    const std::vector<std::optional<int64_t>> values = {1, 1, 1, -8, max, max, min, min, min};
    const std::vector<std::optional<int32_t>> distances = {63, 64, 65, 1, 1, 63, 63, 64, -1};
    expect_shift<TYPE_BIGINT>(MathFunctions::spark_shift_left<TYPE_BIGINT>, values, distances,
                              {min, 1, 2, -16, -2, min, 0, min, 0});
    expect_shift<TYPE_BIGINT>(MathFunctions::spark_shift_right<TYPE_BIGINT>, values, distances,
                              {0, 1, 0, -4, 4611686018427387903LL, 0, -1, min, -1});
    expect_shift<TYPE_BIGINT>(MathFunctions::spark_shift_right_unsigned<TYPE_BIGINT>, values, distances,
                              {0, 1, 0, 9223372036854775804LL, 4611686018427387903LL, 0, 1, min, 1});
}

TEST(SparkMathShiftTest, nullsAndConstants) {
    // NULL value or NULL distance is NULL
    expect_shift<TYPE_INT>(MathFunctions::spark_shift_left<TYPE_INT>, {1, std::nullopt, 3}, {1, 1, std::nullopt},
                           {2, std::nullopt, std::nullopt});
    // a constant distance (the usual case: `x << 2`) and a constant value
    auto constant_distance =
            call(MathFunctions::spark_shift_right_unsigned<TYPE_INT>, type_of(TYPE_INT), type_of(TYPE_INT),
                 type_of(TYPE_INT), column_of<TYPE_INT>({-8, 16}), ColumnHelper::create_const_column<TYPE_INT>(1, 2));
    EXPECT_EQ(std::optional<int32_t>(2147483644), row_of<int32_t>(constant_distance, 0));
    EXPECT_EQ(std::optional<int32_t>(8), row_of<int32_t>(constant_distance, 1));
    auto all_const = call(MathFunctions::spark_shift_left<TYPE_BIGINT>, type_of(TYPE_BIGINT), type_of(TYPE_INT),
                          type_of(TYPE_BIGINT), ColumnHelper::create_const_column<TYPE_BIGINT>(1, 3),
                          ColumnHelper::create_const_column<TYPE_INT>(64, 3));
    EXPECT_TRUE(all_const->is_constant());
    EXPECT_EQ(std::optional<int64_t>(1), row_of<int64_t>(all_const, 2));
    auto null_distance = call(MathFunctions::spark_shift_left<TYPE_INT>, type_of(TYPE_INT), type_of(TYPE_INT),
                              type_of(TYPE_INT), column_of<TYPE_INT>({1, 2}),
                              ColumnHelper::create_const_null_column(2));
    EXPECT_TRUE(null_distance->is_null(0));
    EXPECT_TRUE(null_distance->is_null(1));
}

// Batch 31 fix11b (audit-b31-fix11.md P31-88, R5 postgreSQL/float8:44): spark_pow follows Java's Math.pow, where an
// exponent NaN is NaN (also for a base 1) and a base of absolute value 1 with an infinite exponent is NaN; the C pow
// returns 1 for both. Expected values: jshell (JDK 17) Math.pow, and power() of Spark 3.5.2 and 4.2.0 with ANSI on
// and off (the same): NaN NaN NaN NaN 1.0 8.0 0.25 9.0 5.0 NaN 1.0.
TEST(SparkPowTest, followsJavaMathPow) {
    constexpr double nan = std::numeric_limits<double>::quiet_NaN();
    constexpr double inf = std::numeric_limits<double>::infinity();
    std::vector<std::optional<double>> bases{1.0, -1.0, -1.0, 1.0, nan, 2.0, 4.0, 3.0, 5.0, 2.0, 1.0, std::nullopt};
    std::vector<std::optional<double>> exponents{nan, inf, -inf, -inf, 0.0, 3.0, -1.0, 2.0, 1.0, nan, 2.5, 2.0};
    auto result = call(MathFunctions::spark_pow, type_of(TYPE_DOUBLE), type_of(TYPE_DOUBLE), type_of(TYPE_DOUBLE),
                       column_of<TYPE_DOUBLE>(bases), column_of<TYPE_DOUBLE>(exponents));
    ASSERT_EQ(bases.size(), result->size());
    const std::vector<std::optional<double>> expected{nan, nan, nan, nan, 1.0, 8.0, 0.25, 9.0, 5.0, nan, 1.0,
                                                      std::nullopt};
    for (size_t row = 0; row < expected.size(); ++row) {
        auto value = row_of<double>(result, row);
        if (!expected[row].has_value()) {
            EXPECT_FALSE(value.has_value()) << "row " << row;
        } else if (std::isnan(*expected[row])) {
            ASSERT_TRUE(value.has_value()) << "row " << row;
            EXPECT_TRUE(std::isnan(*value)) << "row " << row << ": " << *value;
        } else {
            EXPECT_EQ(expected[row], value) << "row " << row;
        }
    }
}

} // namespace starrocks
