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

// spark_format_number (phase 2 batch 13, batch13-p0-functions.md 2.2). Unless a test says otherwise, the expected
// texts are the measured Spark 3.5.2 / 4.2.0 outputs (ansi=false, LEGACY) of
// tools/spark-compat/diff/probes/p0_functions.sql, in
// handbook/plans/active/2026-11-12-spark42-alignment/research/evidence-p0/spark-{3.5.2,4.2.0}-LEGACY.txt (the two
// versions agree on every format_number probe); the probe name is given at each case. The FE casts the value to
// BIGINT (integers), FLOAT, DOUBLE or DECIMAL128(p, s), as the probes' arguments are typed here.

#include <gtest/gtest.h>

#include <cstdint>
#include <limits>
#include <memory>
#include <optional>
#include <string>
#include <utility>
#include <vector>

#include "column/column_builder.h"
#include "column/column_helper.h"
#include "column/const_column.h"
#include "column/decimalv3_column.h"
#include "column/nullable_column.h"
#include "exprs/function_context.h"
#include "exprs/spark_number_format_functions.h"
#include "runtime/decimalv3.h"

namespace starrocks {

namespace {

constexpr int kJdk17 = 0;
constexpr int kShortest = 1;

using Rows = std::vector<std::optional<std::string>>;

Rows rows(const ColumnPtr& column) {
    Rows out;
    for (size_t i = 0; i < column->size(); ++i) {
        if (column->is_null(i)) {
            out.emplace_back(std::nullopt);
        } else {
            out.emplace_back(column->get(i).get_slice().to_string());
        }
    }
    return out;
}

TypeDescriptor varchar_type() {
    return TypeDescriptor::create_varchar_type(65533);
}

StatusOr<ColumnPtr> run(const TypeDescriptor& value_type, const ColumnPtr& values, const TypeDescriptor& format_type,
                        const ColumnPtr& formats, int mode) {
    std::unique_ptr<FunctionContext> ctx(FunctionContext::create_test_context(
            std::vector<FunctionContext::TypeDesc>{value_type, format_type, TypeDescriptor(TYPE_TINYINT)},
            varchar_type()));
    Columns columns{values, formats,
                    ColumnHelper::create_const_column<TYPE_TINYINT>(static_cast<int8_t>(mode), values->size())};
    return SparkNumberFormatFunctions::format_number(ctx.get(), columns);
}

ColumnPtr doubles(const std::vector<std::optional<double>>& values) {
    ColumnBuilder<TYPE_DOUBLE> builder(static_cast<int32_t>(values.size()));
    for (const auto& value : values) {
        if (value.has_value()) {
            builder.append(*value);
        } else {
            builder.append_null();
        }
    }
    return builder.build(false);
}

ColumnPtr floats(const std::vector<std::optional<float>>& values) {
    ColumnBuilder<TYPE_FLOAT> builder(static_cast<int32_t>(values.size()));
    for (const auto& value : values) {
        if (value.has_value()) {
            builder.append(*value);
        } else {
            builder.append_null();
        }
    }
    return builder.build(false);
}

ColumnPtr bigints(const std::vector<std::optional<int64_t>>& values) {
    ColumnBuilder<TYPE_BIGINT> builder(static_cast<int32_t>(values.size()));
    for (const auto& value : values) {
        if (value.has_value()) {
            builder.append(*value);
        } else {
            builder.append_null();
        }
    }
    return builder.build(false);
}

ColumnPtr ints(const std::vector<std::optional<int32_t>>& values) {
    ColumnBuilder<TYPE_INT> builder(static_cast<int32_t>(values.size()));
    for (const auto& value : values) {
        if (value.has_value()) {
            builder.append(*value);
        } else {
            builder.append_null();
        }
    }
    return builder.build(false);
}

ColumnPtr strings(const std::vector<std::optional<std::string>>& values) {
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

ColumnPtr decimals(const std::vector<std::optional<std::string>>& values, int precision, int scale) {
    auto data = Decimal128Column::create(precision, scale);
    auto nulls = NullColumn::create();
    for (const auto& value : values) {
        if (value.has_value()) {
            int128_t unscaled = 0;
            const bool failed =
                    DecimalV3Cast::from_string<int128_t>(&unscaled, precision, scale, value->data(), value->size());
            EXPECT_FALSE(failed) << *value;
            data->append(unscaled);
            nulls->append(0);
        } else {
            data->append_default();
            nulls->append(1);
        }
    }
    return NullableColumn::create(std::move(data), std::move(nulls));
}

TypeDescriptor decimal_type(int precision, int scale) {
    return TypeDescriptor::create_decimalv3_type(TYPE_DECIMAL128, precision, scale);
}

// One value, one INT d, both version modes.
void expect_double(double value, int32_t d, const std::string& expected) {
    for (int mode : {kJdk17, kShortest}) {
        auto result = run(TypeDescriptor(TYPE_DOUBLE), doubles({value}), TypeDescriptor(TYPE_INT), ints({d}), mode);
        ASSERT_TRUE(result.ok()) << result.status();
        EXPECT_EQ(Rows{expected}, rows(result.value())) << value << ", " << d << " (mode " << mode << ")";
    }
}

// A FLOAT argument (the FE keeps a FLOAT value FLOAT), both version modes.
void expect_float(float value, int32_t d, const std::string& expected) {
    for (int mode : {kJdk17, kShortest}) {
        auto result = run(TypeDescriptor(TYPE_FLOAT), floats({value}), TypeDescriptor(TYPE_INT), ints({d}), mode);
        ASSERT_TRUE(result.ok()) << result.status();
        EXPECT_EQ(Rows{expected}, rows(result.value())) << value << ", " << d << " (mode " << mode << ")";
    }
}

void expect_decimal(const std::string& value, int precision, int scale, int32_t d, const std::string& expected) {
    auto result = run(decimal_type(precision, scale), decimals({value}, precision, scale), TypeDescriptor(TYPE_INT),
                      ints({d}), kJdk17);
    ASSERT_TRUE(result.ok()) << result.status();
    EXPECT_EQ(Rows{expected}, rows(result.value())) << value << ", " << d;
}

void expect_bigint(int64_t value, int32_t d, const std::string& expected) {
    auto result = run(TypeDescriptor(TYPE_BIGINT), bigints({value}), TypeDescriptor(TYPE_INT), ints({d}), kShortest);
    ASSERT_TRUE(result.ok()) << result.status();
    EXPECT_EQ(Rows{expected}, rows(result.value())) << value << ", " << d;
}

StatusOr<ColumnPtr> run_pattern(const TypeDescriptor& type, const ColumnPtr& values, const std::string& pattern) {
    return run(type, values, varchar_type(), strings({pattern}), kJdk17);
}

void expect_decimal_pattern(const std::string& value, int precision, int scale, const std::string& pattern,
                            const std::string& expected) {
    auto result = run_pattern(decimal_type(precision, scale), decimals({value}, precision, scale), pattern);
    ASSERT_TRUE(result.ok()) << result.status();
    EXPECT_EQ(Rows{expected}, rows(result.value())) << value << " '" << pattern << "'";
}

void expect_double_pattern(double value, const std::string& pattern, const std::string& expected) {
    auto result = run_pattern(TypeDescriptor(TYPE_DOUBLE), doubles({value}), pattern);
    ASSERT_TRUE(result.ok()) << result.status();
    EXPECT_EQ(Rows{expected}, rows(result.value())) << value << " '" << pattern << "'";
}

} // namespace

// p0_fmt_basic: 12332.123456 and -1234567.5 are DECIMAL literals, 123 an INT (format(long)).
TEST(SparkFormatNumberTest, basic) {
    expect_decimal("12332.123456", 11, 6, 4, "12,332.1235");
    expect_decimal("12332.123456", 11, 6, 0, "12,332");
    expect_bigint(123, 2, "123.00");
    expect_decimal("-1234567.5", 8, 1, 1, "-1,234,567.5");
}

// p0_fmt_half_even_decimal: HALF_EVEN on the exact digits, and a negative value rounded to zero keeps its sign.
TEST(SparkFormatNumberTest, halfEvenOfADecimal) {
    expect_decimal("2.5", 2, 1, 0, "2");
    expect_decimal("3.5", 2, 1, 0, "4");
    expect_decimal("-0.5", 1, 1, 0, "-0");
    expect_decimal("0.125", 3, 3, 2, "0.12");
    expect_decimal("1.005", 4, 3, 2, "1.00");
}

// p0_fmt_half_even_double: a tie of the decimal digits is decided by the binary value (1.005D is below 1.005), an
// exact tie goes to the even digit (2.5D, 0.125D); 0.1D is padded with zeros, not with binary noise; -0.4D is "-0".
TEST(SparkFormatNumberTest, halfEvenOfADouble) {
    expect_double(2.5, 0, "2");
    expect_double(0.125, 2, "0.12");
    expect_double(1.005, 2, "1.00");
    expect_double(0.1, 20, "0.10000000000000000000");
    expect_double(-0.4, 0, "-0");
    // measured on JDK 17.0.17 and 21.0.9 (DecimalFormat "#,##0.000", 2026-12-13): 0.0005D is "0.000" although its
    // binary value is above 0.0005, because DigitList.set takes the -decimalAt == maximumDigits branch; 0.0015D and
    // 0.0025D, above their ties, round up to "0.002" and "0.003". 9.995D is below 9.995.
    expect_double(0.0005, 3, "0.000");
    expect_double(0.0015, 3, "0.002");
    expect_double(0.0025, 3, "0.003");
    // the DecimalFormat digits are FloatingDecimal's on Java 21 too, not the shortest digits of Double.toString:
    // measured on 17.0.17 and 21.0.9 with "#,##0", "0.0" and "0.00"
    expect_double(2707772172257312768.0, 0, "2,707,772,172,257,312,800");
    expect_double(0.05, 1, "0.1");
    expect_double(0.005, 2, "0.01");
    expect_double(9.995, 2, "9.99");
    expect_double(-0.0, 1, "-0.0");
}

// p0_fmt_large and p0_fmt_special.
TEST(SparkFormatNumberTest, largeAndSpecialValues) {
    expect_double(1e20, 2, "100,000,000,000,000,000,000.00");
    expect_decimal("12345678901234567890123456789.12345678", 38, 8, 3, "12,345,678,901,234,567,890,123,456,789.123");
    expect_bigint(std::numeric_limits<int64_t>::max(), 0, "9,223,372,036,854,775,807");
    expect_bigint(std::numeric_limits<int64_t>::min(), 0, "-9,223,372,036,854,775,808");
    expect_double(std::numeric_limits<double>::quiet_NaN(), 2, "NaN");
    expect_double(std::numeric_limits<double>::infinity(), 2, "\xE2\x88\x9E");
    expect_double(-std::numeric_limits<double>::infinity(), 0, "-\xE2\x88\x9E");
}

// p0_fmt_negative_d and the NULL arguments: NULL.
TEST(SparkFormatNumberTest, negativeDecimalsAndNullsAreNull) {
    auto result = run(TypeDescriptor(TYPE_DOUBLE), doubles({12.5, std::nullopt, 12.5}), TypeDescriptor(TYPE_INT),
                      ints({-1, 2, std::nullopt}), kJdk17);
    ASSERT_TRUE(result.ok()) << result.status();
    EXPECT_EQ((Rows{std::nullopt, std::nullopt, std::nullopt}), rows(result.value()));
    // p0_fmt_pattern_null
    auto pattern = run(TypeDescriptor(TYPE_DOUBLE), doubles({12.5}), varchar_type(), strings({std::nullopt}), kJdk17);
    ASSERT_TRUE(pattern.ok()) << pattern.status();
    EXPECT_EQ((Rows{std::nullopt}), rows(pattern.value()));
}

// p0_fmt_pattern: a pattern string (12345.6789, 1234567.891 and 12.5 are DECIMAL literals, -3 an INT).
// An empty chunk with a constant malformed pattern is an empty result, not an error: Spark checks a row.
TEST(SparkFormatNumberTest, emptyChunkWithAConstantBadPattern) {
    auto result = run(TypeDescriptor(TYPE_DOUBLE), ColumnHelper::create_const_column<TYPE_DOUBLE>(1.5, 0),
                      varchar_type(), ColumnHelper::create_const_column<TYPE_VARCHAR>(Slice("#,"), 0), kJdk17);
    ASSERT_TRUE(result.ok()) << result.status();
    EXPECT_EQ(0, result.value()->size());
}

TEST(SparkFormatNumberTest, patterns) {
    expect_decimal_pattern("12345.6789", 9, 4, "##.##", "12345.68");
    expect_decimal_pattern("1234567.891", 10, 3, "#,###,###.##", "1,234,567.89");
    expect_decimal_pattern("12.5", 3, 1, "", "12");
    expect_decimal_pattern("0.5", 1, 1, "0.000", "0.500");
    auto negative = run_pattern(TypeDescriptor(TYPE_BIGINT), bigints({-3}), "#,##0.00");
    ASSERT_TRUE(negative.ok()) << negative.status();
    EXPECT_EQ(Rows{"-3.00"}, rows(negative.value()));
}

// Not measured: DecimalFormat.applyPattern rules ported from the JDK (percent and per mille multiply, a quoted
// literal, a ';' negative subpattern gives only the negative affixes, a trailing '.' is always shown, ".##" has no
// integer digit, "#.##" has one).
TEST(SparkFormatNumberTest, patternAffixes) {
    expect_decimal_pattern("0.25", 2, 2, "#%", "25%");
    expect_decimal_pattern("0.0125", 4, 4, "#.#\xE2\x80\xB0", "12.5\xE2\x80\xB0"); // per mille
    expect_double_pattern(-1.5, "#.#;(#.#)", "(1.5)");
    expect_double_pattern(1.5, "#.#;(#.#)", "1.5");
    expect_decimal_pattern("5", 1, 0, "'$'#", "$5");
    expect_decimal_pattern("5", 1, 0, "#' o''clock'", "5 o'clock");
    expect_decimal_pattern("12", 2, 0, "#,##0.", "12.");
    expect_decimal_pattern("0.5", 1, 1, ".##", ".5");
    expect_decimal_pattern("0.5", 1, 1, "#.##", "0.5");
    // only the last grouping interval counts
    expect_double_pattern(1234567.0, "#,##,##0", "1,234,567");
    expect_double_pattern(std::numeric_limits<double>::infinity(), "'x'#", "x\xE2\x88\x9E");
}

// Malformed patterns raise the JDK's IllegalArgumentException text; 'E' and the currency sign are refused.
TEST(SparkFormatNumberTest, invalidPatternsRaise) {
    for (const std::string& pattern : {"#.#.#", "0#.0", "#,", "0.0#0", "#;#;#", "'abc", "%%#", ";#"}) {
        auto result = run_pattern(TypeDescriptor(TYPE_DOUBLE), doubles({1.5}), pattern);
        EXPECT_FALSE(result.ok()) << "'" << pattern << "'";
    }
    auto malformed = run_pattern(TypeDescriptor(TYPE_DOUBLE), doubles({1.5}), "#,");
    ASSERT_FALSE(malformed.ok());
    EXPECT_NE(std::string::npos, malformed.status().message().find("Malformed pattern \"#,\"")) << malformed.status();
    auto exponent = run_pattern(TypeDescriptor(TYPE_DOUBLE), doubles({1.5}), "0.###E0");
    ASSERT_FALSE(exponent.ok());
    EXPECT_NE(std::string::npos, exponent.status().message().find("'E'")) << exponent.status();
    auto currency = run_pattern(TypeDescriptor(TYPE_DOUBLE), doubles({1.5}), "\xC2\xA4#");
    EXPECT_FALSE(currency.ok());
    // a NULL value is not formatted, so its pattern is not checked (Spark's nullSafeEval)
    auto null_value = run_pattern(TypeDescriptor(TYPE_DOUBLE), doubles({std::nullopt}), "#,");
    ASSERT_TRUE(null_value.ok()) << null_value.status();
    EXPECT_EQ((Rows{std::nullopt}), rows(null_value.value()));
}

// p0_fmt_float: a FLOAT is widened to DOUBLE by the FE (1.1f is 1.100000023841858, 0.1f is 0.10000000149011612).
TEST(SparkFormatNumberTest, widenedFloats) {
    expect_double(static_cast<double>(1.1f), 3, "1.100");
    expect_double(static_cast<double>(0.1f), 10, "0.1000000015");
}

// p0_fmt_float through the FLOAT signature: format_number(cast(1.1 as float), 3) and (cast(0.1 as float), 10) are
// 1.100 and 0.1000000015 on Spark 3.5.2 and 4.2.0; the backend widens the float, not the FE.
TEST(SparkFormatNumberTest, floatArguments) {
    expect_float(1.1f, 3, "1.100");
    expect_float(0.1f, 10, "0.1000000015");
    expect_float(-0.0f, 1, "-0.0");
    auto nulls = run(TypeDescriptor(TYPE_FLOAT), floats({std::nullopt, 2.5f}), TypeDescriptor(TYPE_INT), ints({1, 1}),
                     kShortest);
    ASSERT_TRUE(nulls.ok()) << nulls.status();
    EXPECT_EQ((Rows{std::nullopt, "2.5"}), rows(nulls.value()));
    auto pattern = run(TypeDescriptor(TYPE_FLOAT), floats({0.1f}), varchar_type(), strings({"0.0000000000"}), kJdk17);
    ASSERT_TRUE(pattern.ok()) << pattern.status();
    EXPECT_EQ(Rows{"0.1000000015"}, rows(pattern.value()));
}

// p0_fmt_small_ints: TINYINT, SMALLINT and INT are cast to BIGINT by the FE.
TEST(SparkFormatNumberTest, smallIntegers) {
    expect_bigint(-7, 1, "-7.0");
    expect_bigint(30000, 0, "30,000");
    expect_bigint(1000000, 0, "1,000,000");
}

// p0_fmt_column: format_number(d, 2) of diff_t rows 1-5 (d is DECIMAL, '0.0000', '-0.0001', '1.5000', '-1.5000',
// '99999999999999.9999').
TEST(SparkFormatNumberTest, columnRows) {
    auto result = run(decimal_type(18, 4),
                      decimals({"0.0000", "-0.0001", "1.5000", "-1.5000", "99999999999999.9999"}, 18, 4),
                      TypeDescriptor(TYPE_INT), ColumnHelper::create_const_column<TYPE_INT>(2, 5), kJdk17);
    ASSERT_TRUE(result.ok()) << result.status();
    EXPECT_EQ((Rows{"0.00", "-0.00", "1.50", "-1.50", "100,000,000,000,000.00"}), rows(result.value()));
}

// d changes per row; a constant value and d give a constant result.
TEST(SparkFormatNumberTest, perRowDecimalsAndConstants) {
    auto per_row = run(TypeDescriptor(TYPE_DOUBLE), doubles({1.25, 1.25, 1.25, 1.25}), TypeDescriptor(TYPE_INT),
                       ints({0, 1, 2, 1}), kShortest);
    ASSERT_TRUE(per_row.ok()) << per_row.status();
    EXPECT_EQ((Rows{"1", "1.2", "1.25", "1.2"}), rows(per_row.value()));

    auto patterns = run(TypeDescriptor(TYPE_DOUBLE), doubles({1234.5, 1234.5}), varchar_type(),
                        strings({"#,##0.0", "0"}), kJdk17);
    ASSERT_TRUE(patterns.ok()) << patterns.status();
    EXPECT_EQ((Rows{"1,234.5", "1234"}), rows(patterns.value()));

    auto constant = run(TypeDescriptor(TYPE_BIGINT), ColumnHelper::create_const_column<TYPE_BIGINT>(1234, 3),
                        TypeDescriptor(TYPE_INT), ColumnHelper::create_const_column<TYPE_INT>(1, 3), kJdk17);
    ASSERT_TRUE(constant.ok()) << constant.status();
    ASSERT_TRUE(constant.value()->is_constant());
    EXPECT_EQ((Rows{"1,234.0", "1,234.0", "1,234.0"}), rows(constant.value()));
}

// The fraction digits of a DOUBLE or a BIGINT stop at 340 (DecimalFormat's DOUBLE_FRACTION_DIGITS); a DECIMAL has the
// dialect's limit of 10000 and raises above it.
TEST(SparkFormatNumberTest, fractionDigitLimits) {
    auto result = run(TypeDescriptor(TYPE_DOUBLE), doubles({0.5}), TypeDescriptor(TYPE_INT), ints({400}), kJdk17);
    ASSERT_TRUE(result.ok()) << result.status();
    EXPECT_EQ("0." + std::string("5") + std::string(339, '0'), rows(result.value())[0].value());
    auto bigint = run(TypeDescriptor(TYPE_BIGINT), bigints({1}), TypeDescriptor(TYPE_INT), ints({400}), kJdk17);
    ASSERT_TRUE(bigint.ok()) << bigint.status();
    EXPECT_EQ("1." + std::string(340, '0'), rows(bigint.value())[0].value());
    auto decimal = run(decimal_type(3, 1), decimals({"1.5"}, 3, 1), TypeDescriptor(TYPE_INT), ints({10001}), kJdk17);
    EXPECT_FALSE(decimal.ok());
}

} // namespace starrocks
