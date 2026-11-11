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
    EXPECT_NE(std::string::npos, result.status().message().find("Spark ANSI mode")) << result.status();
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

} // namespace starrocks
