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

#include <bit>
#include <cstdint>
#include <limits>
#include <memory>
#include <optional>
#include <string>
#include <utility>
#include <vector>

#include <gtest/gtest.h>

#include "column/column_builder.h"
#include "column/column_helper.h"
#include "exprs/function_context.h"
#include "exprs/string_functions.h"
#include "runtime/runtime_state.h"
#include "exprs/spark_string_functions.h"
#include "util/slice.h"

namespace starrocks {

namespace {

std::unique_ptr<FunctionContext> make_context(LogicalType return_type = TYPE_INT) {
    std::vector<FunctionContext::TypeDesc> arg_types = {TypeDescriptor::from_logical_type(TYPE_VARCHAR)};
    return std::unique_ptr<FunctionContext>(FunctionContext::create_test_context(
            std::move(arg_types), TypeDescriptor::from_logical_type(return_type)));
}

ColumnPtr make_string_column(const std::vector<std::optional<std::string>>& values) {
    ColumnBuilder<TYPE_VARCHAR> builder(static_cast<int32_t>(values.size()));
    for (const auto& value : values) {
        if (value.has_value()) {
            builder.append(Slice(value.value()));
        } else {
            builder.append_null();
        }
    }
    return builder.build(false);
}

ColumnPtr make_const_string(const std::string& value, size_t size) {
    return ColumnHelper::create_const_column<TYPE_VARCHAR>(Slice(value), size);
}

// Expected value of a row: an integer, or NULL.
template <typename T>
std::optional<T> int_row(const ColumnPtr& column, size_t row) {
    if (column->is_null(row)) {
        return std::nullopt;
    }
    return column->get(row).get<T>();
}

template <typename T>
void expect_rows(const ColumnPtr& column, const std::vector<std::optional<T>>& expected) {
    ASSERT_EQ(expected.size(), column->size());
    for (size_t row = 0; row < expected.size(); ++row) {
        EXPECT_EQ(expected[row], int_row<T>(column, row)) << "row " << row;
    }
}

void expect_int(const StatusOr<ColumnPtr>& result, const std::vector<std::optional<int32_t>>& expected) {
    ASSERT_TRUE(result.ok()) << result.status().message();
    expect_rows<int32_t>(result.value(), expected);
}

void expect_bigint(const StatusOr<ColumnPtr>& result, const std::vector<std::optional<int64_t>>& expected) {
    ASSERT_TRUE(result.ok()) << result.status().message();
    expect_rows<int64_t>(result.value(), expected);
}

void expect_tinyint(const StatusOr<ColumnPtr>& result, const std::vector<std::optional<int8_t>>& expected) {
    ASSERT_TRUE(result.ok()) << result.status().message();
    expect_rows<int8_t>(result.value(), expected);
}

void expect_smallint(const StatusOr<ColumnPtr>& result, const std::vector<std::optional<int16_t>>& expected) {
    ASSERT_TRUE(result.ok()) << result.status().message();
    expect_rows<int16_t>(result.value(), expected);
}

void expect_ansi_error(const StatusOr<ColumnPtr>& result) {
    ASSERT_FALSE(result.ok());
    EXPECT_TRUE(result.status().is_invalid_argument()) << result.status();
    EXPECT_NE(std::string::npos, result.status().message().find("[CAST_INVALID_INPUT]")) << result.status();
}

std::vector<std::optional<std::string>> string_rows(const ColumnPtr& column) {
    std::vector<std::optional<std::string>> rows;
    for (size_t row = 0; row < column->size(); ++row) {
        if (column->is_null(row)) {
            rows.emplace_back(std::nullopt);
        } else {
            rows.emplace_back(column->get(row).get_slice().to_string());
        }
    }
    return rows;
}
} // namespace

class SparkStringFunctionsTest : public ::testing::Test {};

// The expected values are the Spark 3.5.2 results of CAST/TRY_CAST over a string column, measured with
// spark-sql: a fractional part is truncated towards zero, scientific notation and misplaced characters
// are invalid, and an out-of-range value is NULL.
TEST_F(SparkStringFunctionsTest, lenientIntMatchesSpark) {
    auto ctx = make_context();
    Columns columns;
    columns.emplace_back(make_string_column({"1.5", "1.9", "-1.9", " 1.5 ", "1e3", "1.5e0", "", "abc", "+1", ".5",
                                             "1.", "2147483648", "-2147483649", "9223372036854775808",
                                             "-2147483648", "2147483647", "  -12.75\t", "\t42\n", "-0.9", "+",
                                             "-", "1 5", "1.2.3", "0", "-0", "00012", "   ", std::nullopt, "1,000",
                                             "1_000", "１２", "1.5abc", "abc1.5", "+-1", "--1"}));
    expect_int(SparkStringFunctions::string_to_int(ctx.get(), columns),
               {1, 1, -1, 1, std::nullopt, std::nullopt, std::nullopt, std::nullopt, 1, 0, 1, std::nullopt,
                std::nullopt, std::nullopt, -2147483648, 2147483647, -12, 42, 0, std::nullopt, std::nullopt,
                std::nullopt, std::nullopt, 0, 0, 12, std::nullopt, std::nullopt, std::nullopt, std::nullopt,
                std::nullopt, std::nullopt, std::nullopt, std::nullopt, std::nullopt});
}

TEST_F(SparkStringFunctionsTest, lenientBigintMatchesSpark) {
    auto ctx = make_context();
    Columns columns;
    columns.emplace_back(make_string_column({"1.5", "-1.9", "2147483648", "-2147483649", "9223372036854775807",
                                             "-9223372036854775808", "9223372036854775808", "-9223372036854775809",
                                             "1e3", "abc", std::nullopt, "  -12.75\t"}));
    expect_bigint(SparkStringFunctions::string_to_bigint(ctx.get(), columns),
                  {1, -1, 2147483648, -2147483649, 9223372036854775807LL, std::numeric_limits<int64_t>::min(),
                   std::nullopt, std::nullopt, std::nullopt, std::nullopt, std::nullopt, -12});
}

// ANSI mode and TRY_CAST only accept the strict integer form, and CAST in ANSI mode raises on a malformed
// or out-of-range value instead of returning NULL.
TEST_F(SparkStringFunctionsTest, ansiIntAcceptsOnlyTheStrictForm) {
    auto ctx = make_context();
    Columns columns;
    columns.emplace_back(make_string_column(
            {"+1", "0", "-0", "00012", "2147483647", "-2147483648", "\t42\n", "  -12 ", std::nullopt}));
    expect_int(SparkStringFunctions::string_to_int_ansi(ctx.get(), columns),
               {1, 0, 0, 12, 2147483647, -2147483648, 42, -12, std::nullopt});

    for (const std::string& invalid :
         {"1.5", "1.9", "-1.9", " 1.5 ", "1e3", "1.5e0", "", "abc", ".5", "1.", "2147483648", "-2147483649",
          "9223372036854775808", "-0.9", "+", "-", "1 5", "1.2.3", "   ", "1,000", "1_000", "１２", "1.5abc",
          "abc1.5", "+-1", "--1"}) {
        auto error_ctx = make_context();
        Columns error_columns;
        error_columns.emplace_back(make_string_column({invalid}));
        expect_ansi_error(SparkStringFunctions::string_to_int_ansi(error_ctx.get(), error_columns));
    }
}

TEST_F(SparkStringFunctionsTest, ansiBigintAcceptsOnlyTheStrictForm) {
    auto ctx = make_context();
    Columns columns;
    columns.emplace_back(make_string_column({"2147483648", "9223372036854775807", "-9223372036854775808",
                                             std::nullopt}));
    expect_bigint(SparkStringFunctions::string_to_bigint_ansi(ctx.get(), columns),
                  {2147483648, std::numeric_limits<int64_t>::max(), std::numeric_limits<int64_t>::min(),
                   std::nullopt});

    for (const std::string& invalid : {"9223372036854775808", "-9223372036854775809", "1.5", "abc"}) {
        auto error_ctx = make_context();
        Columns error_columns;
        error_columns.emplace_back(make_string_column({invalid}));
        expect_ansi_error(SparkStringFunctions::string_to_bigint_ansi(error_ctx.get(), error_columns));
    }
}

// ANSI CAST(string AS TINYINT/SMALLINT) parses the strict integer form and then raises when the value does not
// fit the target type: the enclosing cast would return NULL, while Spark raises CAST_INVALID_INPUT.
TEST_F(SparkStringFunctionsTest, ansiTinyintAndSmallintCheckTheTargetRange) {
    {
        auto ctx = make_context(TYPE_TINYINT);
        Columns columns;
        columns.emplace_back(
                make_string_column({"127", "-128", "0", "\t42\n", "  -12 ", std::nullopt}));
        expect_tinyint(SparkStringFunctions::string_to_tinyint_ansi(ctx.get(), columns),
                       {127, -128, 0, 42, -12, std::nullopt});
    }
    {
        auto ctx = make_context(TYPE_SMALLINT);
        Columns columns;
        columns.emplace_back(
                make_string_column({"32767", "-32768", "0", "  -12 ", std::nullopt}));
        expect_smallint(SparkStringFunctions::string_to_smallint_ansi(ctx.get(), columns),
                        {32767, -32768, 0, -12, std::nullopt});
    }

    // Values outside the TINYINT range but inside SMALLINT are only an error for TINYINT.
    for (const std::string& invalid : {"128", "-129"}) {
        auto tinyint_ctx = make_context(TYPE_TINYINT);
        Columns tinyint_columns;
        tinyint_columns.emplace_back(make_string_column({invalid}));
        expect_ansi_error(SparkStringFunctions::string_to_tinyint_ansi(tinyint_ctx.get(), tinyint_columns));

        auto smallint_ctx = make_context(TYPE_SMALLINT);
        Columns smallint_columns;
        smallint_columns.emplace_back(make_string_column({invalid}));
        expect_smallint(SparkStringFunctions::string_to_smallint_ansi(smallint_ctx.get(), smallint_columns),
                        {static_cast<int16_t>(std::stoi(invalid))});
    }
    for (const std::string& invalid : {"32768", "-32769"}) {
        auto tinyint_ctx = make_context(TYPE_TINYINT);
        Columns tinyint_columns;
        tinyint_columns.emplace_back(make_string_column({invalid}));
        expect_ansi_error(SparkStringFunctions::string_to_tinyint_ansi(tinyint_ctx.get(), tinyint_columns));

        auto smallint_ctx = make_context(TYPE_SMALLINT);
        Columns smallint_columns;
        smallint_columns.emplace_back(make_string_column({invalid}));
        expect_ansi_error(SparkStringFunctions::string_to_smallint_ansi(smallint_ctx.get(), smallint_columns));
    }
    for (const std::string& invalid : {"1.5", "abc", "", "1e3", "+", "-"}) {
        auto tinyint_ctx = make_context(TYPE_TINYINT);
        Columns tinyint_columns;
        tinyint_columns.emplace_back(make_string_column({invalid}));
        expect_ansi_error(SparkStringFunctions::string_to_tinyint_ansi(tinyint_ctx.get(), tinyint_columns));

        auto smallint_ctx = make_context(TYPE_SMALLINT);
        Columns smallint_columns;
        smallint_columns.emplace_back(make_string_column({invalid}));
        expect_ansi_error(SparkStringFunctions::string_to_smallint_ansi(smallint_ctx.get(), smallint_columns));
    }
}

TEST_F(SparkStringFunctionsTest, constantInputStaysConstant) {
    auto ctx = make_context();
    Columns columns;
    columns.emplace_back(make_const_string("1.5", 3));
    auto result = SparkStringFunctions::string_to_int(ctx.get(), columns);
    ASSERT_TRUE(result.ok()) << result.status().message();
    ASSERT_TRUE(result.value()->is_constant());
    ASSERT_EQ(3, result.value()->size());
    EXPECT_EQ(1, ColumnHelper::get_const_value<TYPE_INT>(result.value()));

    Columns null_columns;
    null_columns.emplace_back(make_string_column({std::nullopt, std::nullopt, std::nullopt}));
    auto null_result = SparkStringFunctions::string_to_int(ctx.get(), null_columns);
    ASSERT_TRUE(null_result.ok()) << null_result.status().message();
    ASSERT_EQ(3, null_result.value()->size());
    EXPECT_TRUE(null_result.value()->is_null(0));
    EXPECT_TRUE(null_result.value()->is_null(2));
}

// Spark 3.5.2 upper/lower over a column (drafts/be/sp1.out, compared as hex). The session variable stays at its
// default (false), under which the StarRocks upper/lower only map ASCII.
TEST_F(SparkStringFunctionsTest, upperLowerUnicodeRegardlessOfSession) {
    auto ctx = make_context(TYPE_VARCHAR);
    RuntimeState state; // lower_upper_support_utf8 is unset
    ctx->set_runtime_state(&state);
    ASSERT_FALSE(state.lower_upper_support_utf8());
    Columns columns{make_string_column({"Bß", "bÄ", "bé", "Bİ", "ΟΔΟΣ", "ﬁx", "abc", "", std::nullopt})};

    auto upper = StringFunctions::spark_upper(ctx.get(), columns);
    ASSERT_TRUE(upper.ok());
    const std::vector<std::optional<std::string>> expected_upper = {
            "BSS", "BÄ", "BÉ", "Bİ", "ΟΔΟΣ", "FIX", "ABC", "", std::nullopt};
    EXPECT_EQ(expected_upper, string_rows(upper.value()));

    auto lower = StringFunctions::spark_lower(ctx.get(), columns);
    ASSERT_TRUE(lower.ok());
    // "bi\xcc\x87" is i + COMBINING DOT ABOVE; the last sigma becomes the final form ς
    const std::vector<std::optional<std::string>> expected_lower = {
            "bß", "bä", "bé", "bi\xcc\x87", "οδος", "ﬁx", "abc", "", std::nullopt};
    EXPECT_EQ(expected_lower, string_rows(lower.value()));
}

TEST_F(SparkStringFunctionsTest, upperLowerMultiCharacterMappings) {
    auto ctx = make_context(TYPE_VARCHAR);
    Columns columns{make_string_column({"ŉ", "ǅ", "ΑΣ ΑΣ"})};
    auto upper = StringFunctions::spark_upper(ctx.get(), columns);
    ASSERT_TRUE(upper.ok());
    const std::vector<std::optional<std::string>> expected_upper = {"\xca\xbcN", "\xc7\x84", "ΑΣ ΑΣ"};
    EXPECT_EQ(expected_upper, string_rows(upper.value()));
    auto lower = StringFunctions::spark_lower(ctx.get(), columns);
    ASSERT_TRUE(lower.ok());
    const std::vector<std::optional<std::string>> expected_lower = {"ŉ", "\xc7\x86", "\xce\xb1\xcf\x82 \xce\xb1\xcf\x82"};
    EXPECT_EQ(expected_lower, string_rows(lower.value()));
}
// Spark 3.5.2: cast(true as string) = 'true', cast(cast(null as boolean) as string) = NULL.
TEST_F(SparkStringFunctionsTest, boolToString) {
    auto ctx = make_context(TYPE_VARCHAR);
    ColumnBuilder<TYPE_BOOLEAN> input(3);
    input.append(1);
    input.append(0);
    input.append_null();
    Columns columns{input.build(false)};
    auto result = SparkStringFunctions::bool_to_string(ctx.get(), columns);
    ASSERT_TRUE(result.ok());
    const std::vector<std::optional<std::string>> expected = {"true", "false", std::nullopt};
    EXPECT_EQ(expected, string_rows(result.value()));

    Columns constant{ColumnHelper::create_const_column<TYPE_BOOLEAN>(1, 5)};
    auto folded = SparkStringFunctions::bool_to_string(ctx.get(), constant);
    ASSERT_TRUE(folded.ok());
    ASSERT_TRUE(folded.value()->is_constant());
    EXPECT_EQ("true", folded.value()->get(4).get_slice().to_string());
}
// Spark 3.5.2 on Java 17.0.17 (drafts/be/sp1.out) and Java 21.0.9 Double.toString for the shortest mode.
TEST_F(SparkStringFunctionsTest, doubleToStringFollowsDigitMode) {
    auto ctx = make_context(TYPE_VARCHAR);
    ColumnBuilder<TYPE_DOUBLE> input(7);
    for (double value : {1.0, 123456789.0, 2707772172257312768.0, 1.0E23, 4.35E-5, 1.5}) {
        input.append(value);
    }
    input.append_null();
    ColumnPtr values = input.build(false);

    Columns jdk17{values, ColumnHelper::create_const_column<TYPE_TINYINT>(0, values->size())};
    auto legacy = SparkStringFunctions::double_to_string(ctx.get(), jdk17);
    ASSERT_TRUE(legacy.ok()) << legacy.status();
    const std::vector<std::optional<std::string>> expected_jdk17 = {
            "1.0", "1.23456789E8", "2.7077721722573128E18", "9.999999999999999E22", "4.35E-5", "1.5", std::nullopt};
    EXPECT_EQ(expected_jdk17, string_rows(legacy.value()));

    Columns shortest{values, ColumnHelper::create_const_column<TYPE_TINYINT>(1, values->size())};
    auto modern = SparkStringFunctions::double_to_string(ctx.get(), shortest);
    ASSERT_TRUE(modern.ok()) << modern.status();
    const std::vector<std::optional<std::string>> expected_shortest = {
            "1.0", "1.23456789E8", "2.707772172257313E18", "1.0E23", "4.35E-5", "1.5", std::nullopt};
    EXPECT_EQ(expected_shortest, string_rows(modern.value()));
}

TEST_F(SparkStringFunctionsTest, floatToStringFollowsDigitMode) {
    auto ctx = make_context(TYPE_VARCHAR);
    ColumnBuilder<TYPE_FLOAT> input(3);
    input.append(0.1f);
    input.append(1.0E10f);
    input.append(std::bit_cast<float>(0x00800000U)); // Float.MIN_NORMAL
    ColumnPtr values = input.build(false);
    Columns jdk17{values, ColumnHelper::create_const_column<TYPE_TINYINT>(0, values->size())};
    auto legacy = SparkStringFunctions::float_to_string(ctx.get(), jdk17);
    ASSERT_TRUE(legacy.ok());
    const std::vector<std::optional<std::string>> expected_jdk17 = {"0.1", "1.0E10", "1.17549435E-38"};
    EXPECT_EQ(expected_jdk17, string_rows(legacy.value()));
    Columns shortest{values, ColumnHelper::create_const_column<TYPE_TINYINT>(1, values->size())};
    auto modern = SparkStringFunctions::float_to_string(ctx.get(), shortest);
    ASSERT_TRUE(modern.ok());
    const std::vector<std::optional<std::string>> expected_shortest = {"0.1", "1.0E10", "1.1754944E-38"};
    EXPECT_EQ(expected_shortest, string_rows(modern.value()));
}

TEST_F(SparkStringFunctionsTest, digitModeMustBeAKnownConstant) {
    auto ctx = make_context(TYPE_VARCHAR);
    ColumnBuilder<TYPE_DOUBLE> input(1);
    input.append(1.0);
    ColumnPtr values = input.build(false);
    ColumnBuilder<TYPE_TINYINT> mode_column(1);
    mode_column.append(0);
    Columns not_constant{values, mode_column.build(false)};
    EXPECT_FALSE(SparkStringFunctions::double_to_string(ctx.get(), not_constant).ok());
    Columns unknown{values, ColumnHelper::create_const_column<TYPE_TINYINT>(7, 1)};
    EXPECT_FALSE(SparkStringFunctions::double_to_string(ctx.get(), unknown).ok());
    Columns null_mode{values, ColumnHelper::create_const_null_column(1)};
    EXPECT_FALSE(SparkStringFunctions::double_to_string(ctx.get(), null_mode).ok());
}
namespace {

// Runs StringFunctions::spark_split the way the BE does: prepare with the constant columns, call, close.
// `limits` and `strings` may be constant or not, the regex and the flag are constants.
StatusOr<ColumnPtr> run_spark_split(const ColumnPtr& strings, const std::string& regex, const ColumnPtr& limits,
                                    bool legacy_truncate) {
    std::unique_ptr<FunctionContext> ctx(FunctionContext::create_test_context());
    Columns columns{strings, make_const_string(regex, strings->size()), limits,
                    ColumnHelper::create_const_column<TYPE_BOOLEAN>(legacy_truncate, strings->size())};
    ctx->set_constant_columns(columns);
    EXPECT_TRUE(StringFunctions::regexp_extract_prepare(ctx.get(), FunctionContext::THREAD_LOCAL).ok());
    auto result = StringFunctions::spark_split(ctx.get(), columns);
    EXPECT_TRUE(StringFunctions::regexp_close(ctx.get(), FunctionContext::THREAD_LOCAL).ok());
    return result;
}

std::string split_one(const std::string& value, const std::string& regex, int32_t limit, bool legacy_truncate) {
    auto result = run_spark_split(make_string_column({value}), regex,
                                  ColumnHelper::create_const_column<TYPE_INT>(limit, 1), legacy_truncate);
    EXPECT_TRUE(result.ok()) << result.status();
    return result.ok() ? result.value()->debug_item(0) : "ERROR";
}

} // namespace

// split('abcd', '', n), research/evidence-p1/expected.md V9 (Spark 3.5.2 = legacy_truncate; Spark 4.2.0 = not).
// r2 N-I9: all of these ran the BE out of memory before (RegexpSplit never ended for the empty regex).
TEST(SparkSplitTest, emptyRegexKeepsTheFirstLimitCharactersInSpark35) {
    EXPECT_EQ("['a']", split_one("abcd", "", 1, true));
    EXPECT_EQ("['a','b']", split_one("abcd", "", 2, true));
    EXPECT_EQ("['a','b','c']", split_one("abcd", "", 3, true));
    EXPECT_EQ("['a','b','c','d']", split_one("abcd", "", 4, true));
    EXPECT_EQ("['a','b','c','d']", split_one("abcd", "", 5, true));
    EXPECT_EQ("['a','b','c','d']", split_one("abcd", "", -1, true));
    EXPECT_EQ("['a','b','c','d']", split_one("abcd", "", 0, true));
    EXPECT_EQ("['']", split_one("", "", 2, true));
    EXPECT_EQ("['a','b']", split_one("ab", "", 2, true));
}

TEST(SparkSplitTest, emptyRegexKeepsTheRestInTheLastTokenInSpark42) {
    EXPECT_EQ("['abcd']", split_one("abcd", "", 1, false));
    EXPECT_EQ("['a','bcd']", split_one("abcd", "", 2, false));
    EXPECT_EQ("['a','b','cd']", split_one("abcd", "", 3, false));
    EXPECT_EQ("['a','b','c','d']", split_one("abcd", "", 4, false));
    EXPECT_EQ("['a','b','c','d']", split_one("abcd", "", 5, false));
    EXPECT_EQ("['a','b','c','d']", split_one("abcd", "", -1, false));
    EXPECT_EQ("['a','b','c','d']", split_one("abcd", "", 0, false));
    EXPECT_EQ("['']", split_one("", "", 2, false));
    EXPECT_EQ("['a','b']", split_one("ab", "", 2, false));
}

// The empty regex cuts UTF-8 characters, not bytes (harness: 1676 strings/limits against UTF8String.split).
TEST(SparkSplitTest, emptyRegexCutsCharactersNotBytes) {
    EXPECT_EQ("['你','好']", split_one("你好世界", "", 2, true));
    EXPECT_EQ("['你','好世界']", split_one("你好世界", "", 2, false));
    EXPECT_EQ("['😀','x']", split_one("😀x", "", 2, false));
    EXPECT_EQ("['😀']", split_one("😀x", "", 1, true));
    EXPECT_EQ("['😀x']", split_one("😀x", "", 1, false));
}

TEST(SparkSplitTest, nonEmptyRegexUsesTheLimitAsTheNumberOfTokens) {
    EXPECT_EQ("['a','b,c']", split_one("a,b,c", ",", 2, true));
    EXPECT_EQ("['a','b,c']", split_one("a,b,c", ",", 2, false));
    EXPECT_EQ("['a,b,c']", split_one("a,b,c", ",", 1, false));
    EXPECT_EQ("['a','b','c']", split_one("a,b,c", ",", -1, false));
    EXPECT_EQ("['a','b','c']", split_one("a,b,c", ",", 0, false));
    EXPECT_EQ("['a','b','c']", split_one("a,b,c", ",", 100, false));
    // limit 0 is -1 in Spark, so the trailing empty tokens are kept
    EXPECT_EQ("['a','b','']", split_one("a,b,", ",", 0, false));
    EXPECT_EQ("['','a','','b','']", split_one(",a,,b,", ",", -1, true));
    EXPECT_EQ("['']", split_one("", ",", -1, false));
    EXPECT_EQ("['a','b','c']", split_one("a;b,c", "[,;]", 5, false));
}

TEST(SparkSplitTest, nullsAndConstantInputs) {
    // a NULL string or a NULL limit is NULL
    auto result = run_spark_split(make_string_column({std::string("a,b"), std::nullopt, std::string("c")}), ",",
                                  ColumnHelper::create_const_column<TYPE_INT>(2, 3), false);
    ASSERT_TRUE(result.ok()) << result.status();
    EXPECT_EQ("['a','b']", result.value()->debug_item(0));
    EXPECT_EQ("NULL", result.value()->debug_item(1));
    EXPECT_EQ("['c']", result.value()->debug_item(2));
    ColumnBuilder<TYPE_INT> limits(3);
    limits.append(1);
    limits.append_null();
    limits.append(2);
    auto per_row = run_spark_split(make_string_column({std::string("a,b"), std::string("a,b"), std::string("a,b")}),
                                   ",", limits.build(false), false);
    ASSERT_TRUE(per_row.ok()) << per_row.status();
    EXPECT_EQ("['a,b']", per_row.value()->debug_item(0));
    EXPECT_EQ("NULL", per_row.value()->debug_item(1));
    EXPECT_EQ("['a','b']", per_row.value()->debug_item(2));
    // all constant: one value, constant result
    auto folded = run_spark_split(make_const_string("abcd", 3), "", ColumnHelper::create_const_column<TYPE_INT>(2, 3),
                                  false);
    ASSERT_TRUE(folded.ok()) << folded.status();
    EXPECT_TRUE(folded.value()->is_constant());
    EXPECT_EQ(3, folded.value()->size());
    EXPECT_EQ("CONST: ['a','bcd']", folded.value()->debug_item(2));
}

TEST(SparkSplitTest, regexMustBeConstant) {
    std::unique_ptr<FunctionContext> ctx(FunctionContext::create_test_context());
    Columns columns{make_string_column({std::string("a,b")}), make_string_column({std::string(",")}),
                    ColumnHelper::create_const_column<TYPE_INT>(2, 1),
                    ColumnHelper::create_const_column<TYPE_BOOLEAN>(false, 1)};
    ctx->set_constant_columns(columns);
    ASSERT_TRUE(StringFunctions::regexp_extract_prepare(ctx.get(), FunctionContext::THREAD_LOCAL).ok());
    EXPECT_FALSE(StringFunctions::spark_split(ctx.get(), columns).ok());
    ASSERT_TRUE(StringFunctions::regexp_close(ctx.get(), FunctionContext::THREAD_LOCAL).ok());
}

} // namespace starrocks
