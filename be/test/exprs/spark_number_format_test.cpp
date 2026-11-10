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

#include <algorithm>
#include <cstdint>
#include <memory>
#include <string>
#include <utility>
#include <vector>

#include <gtest/gtest.h>

#include "column/column_builder.h"
#include "column/column_helper.h"
#include "column/decimalv3_column.h"
#include "exprs/function_context.h"
#include "exprs/spark_number_format_functions.h"
#include "runtime/decimalv3.h"

namespace starrocks {

namespace {

// The Spark dialect casts every numeric input to DECIMAL(38, 18) before calling spark_to_char.
constexpr int kPrecision = 38;
constexpr int kScale = 18;

std::unique_ptr<FunctionContext> make_context() {
    std::vector<FunctionContext::TypeDesc> arg_types = {
            TypeDescriptor::create_decimalv3_type(TYPE_DECIMAL128, kPrecision, kScale),
            TypeDescriptor::from_logical_type(TYPE_VARCHAR)};
    return std::unique_ptr<FunctionContext>(FunctionContext::create_test_context(
            std::move(arg_types), TypeDescriptor::from_logical_type(TYPE_VARCHAR)));
}

int128_t parse_decimal(const std::string& value) {
    int128_t result = 0;
    bool failed = DecimalV3Cast::from_string<int128_t>(&result, kPrecision, kScale, value.data(), value.size());
    EXPECT_FALSE(failed) << "invalid test decimal: " << value;
    return result;
}

ColumnPtr make_decimal_column(const std::vector<std::string>& values, const std::vector<size_t>& null_rows = {}) {
    auto data = Decimal128Column::create(kPrecision, kScale);
    auto nulls = NullColumn::create();
    bool has_null = false;
    for (size_t i = 0; i < values.size(); ++i) {
        const bool is_null = std::find(null_rows.begin(), null_rows.end(), i) != null_rows.end();
        has_null |= is_null;
        if (is_null) {
            data->append_default();
            nulls->append(1);
        } else {
            data->append(parse_decimal(values[i]));
            nulls->append(0);
        }
    }
    if (!has_null) {
        return data;
    }
    return NullableColumn::create(std::move(data), std::move(nulls));
}

ColumnPtr make_format_column(const std::vector<std::string>& values, const std::vector<size_t>& null_rows = {}) {
    ColumnBuilder<TYPE_VARCHAR> builder(static_cast<int32_t>(values.size()));
    for (size_t i = 0; i < values.size(); ++i) {
        if (std::find(null_rows.begin(), null_rows.end(), i) != null_rows.end()) {
            builder.append_null();
        } else {
            builder.append(Slice(values[i]));
        }
    }
    return builder.build(false);
}

ColumnPtr make_const_decimal(const std::string& value, size_t size) {
    auto data = Decimal128Column::create(kPrecision, kScale);
    data->append(parse_decimal(value));
    return ConstColumn::create(std::move(data), size);
}

ColumnPtr make_const_format(const std::string& value, size_t size) {
    return ColumnHelper::create_const_column<TYPE_VARCHAR>(Slice(value), size);
}

std::string get_string(const ColumnPtr& column, size_t row) {
    EXPECT_FALSE(column->is_null(row)) << "row " << row;
    return column->get(row).get<Slice>().to_string();
}

StatusOr<ColumnPtr> run_to_char(const std::vector<std::string>& values, const std::vector<std::string>& formats,
                                const std::vector<size_t>& value_nulls = {},
                                const std::vector<size_t>& format_nulls = {}) {
    auto ctx = make_context();
    Columns columns;
    columns.emplace_back(make_decimal_column(values, value_nulls));
    columns.emplace_back(make_format_column(formats, format_nulls));
    return SparkNumberFormatFunctions::to_char(ctx.get(), columns);
}

StatusOr<ColumnPtr> run_to_char_const(const std::string& value, const std::string& format, size_t size) {
    auto ctx = make_context();
    Columns columns;
    columns.emplace_back(make_const_decimal(value, size));
    columns.emplace_back(make_const_format(format, size));
    return SparkNumberFormatFunctions::to_char(ctx.get(), columns);
}

} // namespace

class SparkNumberFormatTest : public ::testing::Test {};

// The four golden conversions named by the Spark dialect plan, plus neighbouring cases. Expected
// values were produced by Spark 3.5.2/3.5.8 ToCharacter.format.
TEST_F(SparkNumberFormatTest, goldenCases) {
    auto result = run_to_char({"1234.5", "12", "-12.3", "1234.5"}, {"9,999.99", "000", "999.99MI", "$99,999.9"});
    ASSERT_TRUE(result.ok()) << result.status().message();
    ASSERT_EQ(4, result.value()->size());
    EXPECT_EQ("1,234.50", get_string(result.value(), 0));
    EXPECT_EQ("012", get_string(result.value(), 1));
    EXPECT_EQ(" 12.30-", get_string(result.value(), 2));
    EXPECT_EQ("$ 1,234.5", get_string(result.value(), 3));

    auto const_result = run_to_char_const("1234.5", "9,999.99", 3);
    ASSERT_TRUE(const_result.ok()) << const_result.status().message();
    ASSERT_TRUE(const_result.value()->is_constant());
    ASSERT_EQ(3, const_result.value()->size());
    EXPECT_EQ("1,234.50", ColumnHelper::get_const_value<TYPE_VARCHAR>(const_result.value()).to_string());
}

// Spark does not round. Any integer or fraction digit that does not fit makes BOTH sides of the
// output '#', so the result keeps the width of the format.
TEST_F(SparkNumberFormatTest, doesNotRoundAndReplacesBothSidesOnOverflow) {
    auto result =
            run_to_char({"1.239", "1.999", "1234.567", "1234567.89", "99.5", "1.2", "1.10", "12.345", "1234.5", "1.200"},
                        {"9.99", "9.99", "9,999.99", "9,999.99", "99.99", "9.999", "9.99", "99.99", "999.99", "999.999"});
    ASSERT_TRUE(result.ok()) << result.status().message();
    EXPECT_EQ("#.##", get_string(result.value(), 0));
    EXPECT_EQ("#.##", get_string(result.value(), 1));
    EXPECT_EQ("# ###.##", get_string(result.value(), 2));
    EXPECT_EQ("# ###.##", get_string(result.value(), 3));
    EXPECT_EQ("99.50", get_string(result.value(), 4));
    EXPECT_EQ("1.200", get_string(result.value(), 5));
    // Trailing zeros of the DECIMAL(38, 18) value are stripped before formatting, so 1.10 keeps two
    // fraction digits from the value, not from the cast scale.
    EXPECT_EQ("1.10", get_string(result.value(), 6));
    // The integer side needs two digits here and the fraction side needs three, so the excess fraction
    // replaces both sides rather than rounding 12.345 up.
    EXPECT_EQ("##.##", get_string(result.value(), 7));
    EXPECT_EQ("###.##", get_string(result.value(), 8));
    // Trailing zeros are stripped only for the fit check; the format still zero-pads the fraction.
    EXPECT_EQ("  1.200", get_string(result.value(), 9));

    auto narrow = run_to_char({"1234.5", "1234", "100", "1.5", "1234.5", "12345.67"},
                              {"000", "000", "9.9", "9", "9,999", "9,999.99"});
    ASSERT_TRUE(narrow.ok()) << narrow.status().message();
    EXPECT_EQ("###", get_string(narrow.value(), 0));
    EXPECT_EQ("###", get_string(narrow.value(), 1));
    EXPECT_EQ("#.#", get_string(narrow.value(), 2));
    EXPECT_EQ("#", get_string(narrow.value(), 3));
    EXPECT_EQ("# ###", get_string(narrow.value(), 4));
    EXPECT_EQ("# ###.##", get_string(narrow.value(), 5));
}

TEST_F(SparkNumberFormatTest, signCurrencyAndBrackets) {
    auto result = run_to_char({"-12.3", "-12.3", "-12.3", "-12", "12", "1.2", "12", "1", "5", "5", "78.12", "1234.5"},
                              {"999.99MI", "S999.99", "999.99S", "999PR", "999PR", "9.99PR", "MI999", "9.99MI",
                               "S9", "MI9", "$99.99", "$999,999.99"});
    ASSERT_TRUE(result.ok()) << result.status().message();
    EXPECT_EQ(" 12.30-", get_string(result.value(), 0));
    EXPECT_EQ(" -12.30", get_string(result.value(), 1));
    EXPECT_EQ(" 12.30-", get_string(result.value(), 2));
    EXPECT_EQ(" <12>", get_string(result.value(), 3));
    EXPECT_EQ(" 12  ", get_string(result.value(), 4));
    EXPECT_EQ("1.20  ", get_string(result.value(), 5));
    EXPECT_EQ("  12", get_string(result.value(), 6));
    EXPECT_EQ("1.00 ", get_string(result.value(), 7));
    EXPECT_EQ("+5", get_string(result.value(), 8));
    // MI at the start reserves a space for the sign even for a positive value.
    EXPECT_EQ(" 5", get_string(result.value(), 9));
    EXPECT_EQ("$78.12", get_string(result.value(), 10));
    EXPECT_EQ("$  1,234.50", get_string(result.value(), 11));

    // A negative value without S/MI/PR silently loses its sign, matching Spark.
    auto unsigned_result = run_to_char({"-1234.5", "-0.5", "-12"}, {"9,999.99", "9.99", "S999.99"});
    ASSERT_TRUE(unsigned_result.ok()) << unsigned_result.status().message();
    EXPECT_EQ("1,234.50", get_string(unsigned_result.value(), 0));
    EXPECT_EQ("0.50", get_string(unsigned_result.value(), 1));
    EXPECT_EQ(" -12.00", get_string(unsigned_result.value(), 2));

    // Spaces swap around a leading sign/currency/bracket character, so a leading '9' that is left
    // blank still places the sign first.
    auto padding = run_to_char({"0.5", "-0.5", "-0.5"}, {"S999.99", "9.99PR", "999.99MI"});
    ASSERT_TRUE(padding.ok()) << padding.status().message();
    EXPECT_EQ("   +.50", get_string(padding.value(), 0));
    EXPECT_EQ(" <.50>", get_string(padding.value(), 1));
    EXPECT_EQ("  0.50-", get_string(padding.value(), 2));
}

TEST_F(SparkNumberFormatTest, zeroAndPadding) {
    auto result = run_to_char({"0", "0", "0", "0", "0", "0", "0.5", "0.5", "12", "12", "5", "999", "-999"},
                              {"9", "0", "000", "9.99", "9,999.99", "0.0", ".99", "999.99", "999.", "9,999.99",
                               "00000", "0000", "0000"});
    ASSERT_TRUE(result.ok()) << result.status().message();
    EXPECT_EQ(" ", get_string(result.value(), 0));
    EXPECT_EQ("0", get_string(result.value(), 1));
    EXPECT_EQ("000", get_string(result.value(), 2));
    EXPECT_EQ("0.00", get_string(result.value(), 3));
    EXPECT_EQ("    0.00", get_string(result.value(), 4));
    EXPECT_EQ("0.0", get_string(result.value(), 5));
    EXPECT_EQ(".50", get_string(result.value(), 6));
    EXPECT_EQ("  0.50", get_string(result.value(), 7));
    EXPECT_EQ(" 12 ", get_string(result.value(), 8));
    EXPECT_EQ("   12.00", get_string(result.value(), 9));
    EXPECT_EQ("00005", get_string(result.value(), 10));
    EXPECT_EQ("0999", get_string(result.value(), 11));
    EXPECT_EQ("0999", get_string(result.value(), 12));
}

TEST_F(SparkNumberFormatTest, groupingSeparators) {
    auto result =
            run_to_char({"12454", "12454", "1234", "123456789012345678"},
                        {"99G999", "99,999", "999,999", "999,999,999,999,999,999"});
    ASSERT_TRUE(result.ok()) << result.status().message();
    EXPECT_EQ("12,454", get_string(result.value(), 0));
    EXPECT_EQ("12,454", get_string(result.value(), 1));
    EXPECT_EQ("  1,234", get_string(result.value(), 2));
    EXPECT_EQ("123,456,789,012,345,678", get_string(result.value(), 3));
}

TEST_F(SparkNumberFormatTest, formatLettersAreCaseInsensitive) {
    auto result = run_to_char({"1234.5", "12454", "12", "-12"}, {"9d99", "9g999", "s999", "999pr"});
    ASSERT_TRUE(result.ok()) << result.status().message();
    EXPECT_EQ("#.##", get_string(result.value(), 0));
    EXPECT_EQ("# ###", get_string(result.value(), 1));
    EXPECT_EQ(" +12", get_string(result.value(), 2));
    EXPECT_EQ(" <12>", get_string(result.value(), 3));
}

// Spark renders INVALID_FORMAT.<subclass> with the uppercased format. The messages below are the
// exact strings produced by Spark 3.5.2's SparkThrowableHelper (3.5.2 does not append the SQLSTATE).
TEST_F(SparkNumberFormatTest, invalidFormatMessages) {
    struct Case {
        std::string format;
        std::string message;
    };
    const std::vector<Case> cases = {
            {"", "[INVALID_FORMAT.EMPTY] The format is invalid: ''. The number format string cannot be empty."},
            {"abc",
             "[INVALID_FORMAT.WRONG_NUM_DIGIT] The format is invalid: 'ABC'. The format string requires at least "
             "one number digit."},
            {"$",
             "[INVALID_FORMAT.WRONG_NUM_DIGIT] The format is invalid: '$'. The format string requires at least "
             "one number digit."},
            {"9$",
             "[INVALID_FORMAT.CUR_MUST_BEFORE_DIGIT] The format is invalid: '9$'. Currency characters must appear "
             "before digits in the number format."},
            {"9,,9",
             "[INVALID_FORMAT.CONT_THOUSANDS_SEPS] The format is invalid: '9,,9'. Thousands separators (, or G) must "
             "have digits in between them in the number format."},
            {"9,",
             "[INVALID_FORMAT.CONT_THOUSANDS_SEPS] The format is invalid: '9,'. Thousands separators (, or G) must "
             "have digits in between them in the number format."},
            {",9",
             "[INVALID_FORMAT.CONT_THOUSANDS_SEPS] The format is invalid: ',9'. Thousands separators (, or G) must "
             "have digits in between them in the number format."},
            {"9.99,9",
             "[INVALID_FORMAT.THOUSANDS_SEPS_MUST_BEFORE_DEC] The format is invalid: '9.99,9'. Thousands separators "
             "(, or G) may not appear after the decimal point in the number format."},
            {"$9.9$9",
             "[INVALID_FORMAT.WRONG_NUM_TOKEN] The format is invalid: '$9.9$9'. At most one $ is allowed in the "
             "number format."},
            {"99D99D99",
             "[INVALID_FORMAT.WRONG_NUM_TOKEN] The format is invalid: '99D99D99'. At most one . or D is allowed in "
             "the number format."},
            {"MI999MI",
             "[INVALID_FORMAT.WRONG_NUM_TOKEN] The format is invalid: 'MI999MI'. At most one MI is allowed in the "
             "number format."},
            {"PR999PR",
             "[INVALID_FORMAT.WRONG_NUM_TOKEN] The format is invalid: 'PR999PR'. At most one PR is allowed in the "
             "number format."},
            {"9S9",
             "[INVALID_FORMAT.UNEXPECTED_TOKEN] The format is invalid: '9S9'. Found the unexpected digit sequence in "
             "the format string; the structure of the format string must match: `[MI|S]` `[$]` `[0|9|G|,]*` "
             "`[.|D]` `[0|9]*` `[$]` `[PR|MI|S]`."},
            {"9M",
             "[INVALID_FORMAT.UNEXPECTED_TOKEN] The format is invalid: '9M'. Found the unexpected character 'M'' in "
             "the format string; the structure of the format string must match: `[MI|S]` `[$]` `[0|9|G|,]*` "
             "`[.|D]` `[0|9]*` `[$]` `[PR|MI|S]`."},
            {"9 9",
             "[INVALID_FORMAT.UNEXPECTED_TOKEN] The format is invalid: '9 9'. Found the unexpected character ' '' "
             "in the format string; the structure of the format string must match: `[MI|S]` `[$]` `[0|9|G|,]*` "
             "`[.|D]` `[0|9]*` `[$]` `[PR|MI|S]`."},
            // Spark 3.5.2 has no quoted-literal support: a quote is just an invalid character.
            {"9\"99",
             "[INVALID_FORMAT.UNEXPECTED_TOKEN] The format is invalid: '9\"99'. Found the unexpected character '\"'' "
             "in the format string; the structure of the format string must match: `[MI|S]` `[$]` `[0|9|G|,]*` "
             "`[.|D]` `[0|9]*` `[$]` `[PR|MI|S]`."},
            {"9'99",
             "[INVALID_FORMAT.UNEXPECTED_TOKEN] The format is invalid: '9\\'99'. Found the unexpected character "
             "'''' in the format string; the structure of the format string must match: `[MI|S]` `[$]` "
             "`[0|9|G|,]*` `[.|D]` `[0|9]*` `[$]` `[PR|MI|S]`."},
    };
    for (const auto& test : cases) {
        auto result = run_to_char({"1"}, {test.format});
        ASSERT_FALSE(result.ok()) << "format: " << test.format;
        EXPECT_EQ(test.message, result.status().message()) << "format: " << test.format;
    }
}

TEST_F(SparkNumberFormatTest, perRowInvalidFormatReportsError) {
    auto result = run_to_char({"1", "2"}, {"9.99", "9S9"});
    ASSERT_FALSE(result.ok());
    EXPECT_EQ(
            "[INVALID_FORMAT.UNEXPECTED_TOKEN] The format is invalid: '9S9'. Found the unexpected digit sequence in "
            "the format string; the structure of the format string must match: `[MI|S]` `[$]` `[0|9|G|,]*` `[.|D]` "
            "`[0|9]*` `[$]` `[PR|MI|S]`.",
            result.status().message());
}

TEST_F(SparkNumberFormatTest, nullArgumentsProduceNull) {
    {
        auto result = run_to_char({"1234.5", "1234.5", "1234.5"}, {"9.99", "9.99", "9.99"}, {1});
        ASSERT_TRUE(result.ok()) << result.status().message();
        EXPECT_FALSE(result.value()->is_null(0));
        EXPECT_TRUE(result.value()->is_null(1));
        EXPECT_FALSE(result.value()->is_null(2));
    }
    {
        auto result = run_to_char({"1234.5", "1234.5", "1234.5"}, {"9.99", "9.99", "9.99"}, {}, {1});
        ASSERT_TRUE(result.ok()) << result.status().message();
        EXPECT_FALSE(result.value()->is_null(0));
        EXPECT_TRUE(result.value()->is_null(1));
        EXPECT_FALSE(result.value()->is_null(2));
    }
    {
        // A constant NULL format makes the whole result a constant NULL, without compiling anything.
        auto ctx = make_context();
        Columns columns;
        columns.emplace_back(make_decimal_column({"1234.5", "1234.5"}));
        columns.emplace_back(ColumnHelper::create_const_null_column(2));
        auto result = SparkNumberFormatFunctions::to_char(ctx.get(), columns);
        ASSERT_TRUE(result.ok()) << result.status().message();
        EXPECT_TRUE(result.value()->is_constant());
        EXPECT_TRUE(result.value()->only_null());
        EXPECT_EQ(2, result.value()->size());
    }
    {
        // A constant NULL value with a valid format also yields NULL.
        auto ctx = make_context();
        Columns columns;
        columns.emplace_back(ColumnHelper::create_const_null_column(1));
        columns.emplace_back(make_const_format("9,999.99", 1));
        auto result = SparkNumberFormatFunctions::to_char(ctx.get(), columns);
        ASSERT_TRUE(result.ok()) << result.status().message();
        EXPECT_TRUE(result.value()->only_null());
    }
}

TEST_F(SparkNumberFormatTest, invalidConstantFormatFailsEvenWhenValueIsNull) {
    // Spark validates a foldable format during analysis, so a NULL input does not hide the error.
    auto ctx = make_context();
    Columns columns;
    columns.emplace_back(ColumnHelper::create_const_null_column(1));
    columns.emplace_back(make_const_format("abc", 1));
    auto result = SparkNumberFormatFunctions::to_char(ctx.get(), columns);
    ASSERT_FALSE(result.ok());
    EXPECT_EQ(
            "[INVALID_FORMAT.WRONG_NUM_DIGIT] The format is invalid: 'ABC'. The format string requires at least one "
            "number digit.",
            result.status().message());
}

TEST_F(SparkNumberFormatTest, nonConstantFormatColumnCompilesPerRow) {
    // The per-row path uses a last-pattern cache; alternating patterns must still each be honoured.
    auto result = run_to_char({"1.5", "1234.5", "2.5", "3.5", "1.5", "1234.5"},
                              {"0.00", "9,999.99", "0.00", "9.99", "0.00", "9,999.99"});
    ASSERT_TRUE(result.ok()) << result.status().message();
    EXPECT_EQ("1.50", get_string(result.value(), 0));
    EXPECT_EQ("1,234.50", get_string(result.value(), 1));
    EXPECT_EQ("2.50", get_string(result.value(), 2));
    EXPECT_EQ("3.50", get_string(result.value(), 3));
    EXPECT_EQ("1.50", get_string(result.value(), 4));
    EXPECT_EQ("1,234.50", get_string(result.value(), 5));
}

TEST_F(SparkNumberFormatTest, resultConstnessFollowsInputs) {
    {
        auto result = run_to_char_const("1234.5", "9,999.99", 4);
        ASSERT_TRUE(result.ok()) << result.status().message();
        EXPECT_TRUE(result.value()->is_constant());
        EXPECT_EQ(4, result.value()->size());
    }
    {
        // A column value with a constant format is not constant.
        auto ctx = make_context();
        Columns columns;
        columns.emplace_back(make_decimal_column({"1.5", "2.5"}));
        columns.emplace_back(make_const_format("0.00", 2));
        auto result = SparkNumberFormatFunctions::to_char(ctx.get(), columns);
        ASSERT_TRUE(result.ok()) << result.status().message();
        EXPECT_FALSE(result.value()->is_constant());
    }
    {
        // A constant value with a column format is not constant either.
        auto ctx = make_context();
        Columns columns;
        columns.emplace_back(make_const_decimal("1.5", 2));
        columns.emplace_back(make_format_column({"0.00", "9.99"}));
        auto result = SparkNumberFormatFunctions::to_char(ctx.get(), columns);
        ASSERT_TRUE(result.ok()) << result.status().message();
        EXPECT_FALSE(result.value()->is_constant());
    }
}

// The BE function only accepts DECIMAL128. The FE inserts the casts from DECIMAL32/64 and the other
// numeric types, and handles the date/binary overloads, so a wrong argument type is a hard error.
TEST_F(SparkNumberFormatTest, rejectsNonDecimal128Argument) {
    {
        std::vector<FunctionContext::TypeDesc> arg_types = {
                TypeDescriptor::create_decimalv3_type(TYPE_DECIMAL64, 18, 4),
                TypeDescriptor::from_logical_type(TYPE_VARCHAR)};
        std::unique_ptr<FunctionContext> ctx(FunctionContext::create_test_context(
                std::move(arg_types), TypeDescriptor::from_logical_type(TYPE_VARCHAR)));
        Columns columns;
        columns.emplace_back(make_decimal_column({"1.5"}));
        columns.emplace_back(make_const_format("9.99", 1));
        auto result = SparkNumberFormatFunctions::to_char(ctx.get(), columns);
        ASSERT_FALSE(result.ok());
        EXPECT_EQ("spark_to_char expects a DECIMAL128 argument", result.status().message());
    }
    {
        std::unique_ptr<FunctionContext> ctx(FunctionContext::create_test_context());
        Columns columns;
        columns.emplace_back(make_decimal_column({"1.5"}));
        columns.emplace_back(make_const_format("9.99", 1));
        auto result = SparkNumberFormatFunctions::to_char(ctx.get(), columns);
        ASSERT_FALSE(result.ok());
        EXPECT_EQ("spark_to_char expects a DECIMAL128 argument", result.status().message());
    }
    {
        auto ctx = make_context();
        Columns columns;
        columns.emplace_back(make_decimal_column({"1.5"}));
        auto result = SparkNumberFormatFunctions::to_char(ctx.get(), columns);
        ASSERT_FALSE(result.ok());
        EXPECT_EQ("spark_to_char expects exactly two arguments", result.status().message());
    }
}

// The value is rendered with the precision/scale of the argument type, not with a hard-coded
// DECIMAL(38, 18), so a narrower decimal keeps its own scale.
TEST_F(SparkNumberFormatTest, usesArgumentTypeScale) {
    std::vector<FunctionContext::TypeDesc> arg_types = {
            TypeDescriptor::create_decimalv3_type(TYPE_DECIMAL128, 10, 2),
            TypeDescriptor::from_logical_type(TYPE_VARCHAR)};
    std::unique_ptr<FunctionContext> ctx(FunctionContext::create_test_context(
            std::move(arg_types), TypeDescriptor::from_logical_type(TYPE_VARCHAR)));

    auto data = Decimal128Column::create(10, 2);
    int128_t value = 0;
    ASSERT_FALSE(DecimalV3Cast::from_string<int128_t>(&value, 10, 2, "1.50", 4));
    data->append(value);

    Columns columns;
    columns.emplace_back(std::move(data));
    columns.emplace_back(make_const_format("9.99", 1));
    auto result = SparkNumberFormatFunctions::to_char(ctx.get(), columns);
    ASSERT_TRUE(result.ok()) << result.status().message();
    EXPECT_EQ("1.50", get_string(result.value(), 0));
}

// An 18-fraction-digit value with a full-scale format round-trips without rounding.
TEST_F(SparkNumberFormatTest, keepsAllEighteenFractionDigits) {
    auto result =
            run_to_char({"0.000000000000000001", "123456789012345678"}, {"9.999999999999999999", "999999999999999999"});
    ASSERT_TRUE(result.ok()) << result.status().message();
    EXPECT_EQ("0.000000000000000001", get_string(result.value(), 0));
    EXPECT_EQ("123456789012345678", get_string(result.value(), 1));
}

} // namespace starrocks
