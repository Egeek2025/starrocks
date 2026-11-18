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
#include <memory>
#include <string>
#include <vector>

#include <gtest/gtest.h>

#include "column/binary_column.h"
#include "column/column_builder.h"
#include "column/column_helper.h"
#include "exprs/function_context.h"
#include "exprs/string_functions.h"

namespace starrocks {

namespace {

ColumnPtr make_varchar_column(const std::vector<std::string>& values, const std::vector<bool>& nulls = {}) {
    ColumnBuilder<TYPE_VARCHAR> builder(static_cast<int32_t>(values.size()));
    for (size_t i = 0; i < values.size(); ++i) {
        if (i < nulls.size() && nulls[i]) {
            builder.append_null();
        } else {
            builder.append(Slice(values[i]));
        }
    }
    return builder.build(false);
}

ColumnPtr make_int_column(const std::vector<int32_t>& values, const std::vector<bool>& nulls = {}) {
    ColumnBuilder<TYPE_INT> builder(static_cast<int32_t>(values.size()));
    for (size_t i = 0; i < values.size(); ++i) {
        if (i < nulls.size() && nulls[i]) {
            builder.append_null();
        } else {
            builder.append(values[i]);
        }
    }
    return builder.build(false);
}

void assert_row(const ColumnPtr& result, size_t row, const std::string& expected) {
    ASSERT_FALSE(result->is_null(row)) << "row " << row;
    ASSERT_EQ(expected, result->get(row).get<Slice>().to_string()) << "row " << row;
}

void assert_null_row(const ColumnPtr& result, size_t row) {
    ASSERT_TRUE(result->is_null(row)) << "row " << row;
}

} // namespace

class SparkSplitPartTest : public ::testing::Test {
public:
    void SetUp() override { _ctx.reset(FunctionContext::create_test_context()); }

protected:
    std::unique_ptr<FunctionContext> _ctx;
};

TEST_F(SparkSplitPartTest, emptyDelimiterDoesNotSplit) {
    Columns columns;
    columns.emplace_back(make_varchar_column({"a,b", "a,b", "a,b", "a,b", "", "", "中文", "中文", "中文"}));
    columns.emplace_back(make_varchar_column({"", "", "", "", "", "", "", "", ""}));
    columns.emplace_back(make_int_column({1, -1, 2, -2, 1, 2, 1, -1, 3}));

    auto result = StringFunctions::spark_split_part(_ctx.get(), columns).value();

    assert_row(result, 0, "a,b");
    assert_row(result, 1, "a,b");
    assert_row(result, 2, "");
    assert_row(result, 3, "");
    assert_row(result, 4, "");
    assert_row(result, 5, "");
    assert_row(result, 6, "中文");
    assert_row(result, 7, "中文");
    assert_row(result, 8, "");
}

TEST_F(SparkSplitPartTest, delimiterColumnSwitchesPerRow) {
    Columns columns;
    columns.emplace_back(make_varchar_column({"a,b", "a,b", "a,b", "a,b", "a,b"}));
    columns.emplace_back(make_varchar_column({"", ",", "", ",", "x"}));
    columns.emplace_back(make_int_column({1, 1, 2, 2, -1}));

    auto result = StringFunctions::spark_split_part(_ctx.get(), columns).value();

    assert_row(result, 0, "a,b");
    assert_row(result, 1, "a");
    assert_row(result, 2, "");
    assert_row(result, 3, "b");
    assert_row(result, 4, "a,b");
}

TEST_F(SparkSplitPartTest, nullArgumentsReturnNull) {
    Columns columns;
    columns.emplace_back(
            make_varchar_column({"a,b", "a,b", "a,b", "a,b", "a,b", "a,b"}, {true, false, false, false, true, false}));
    columns.emplace_back(make_varchar_column({",", ",", ",", "", ",", ","}, {false, true, false, false, true, false}));
    columns.emplace_back(make_int_column({1, 1, 1, 1, 1, 2}, {false, false, true, true, true, false}));

    auto result = StringFunctions::spark_split_part(_ctx.get(), columns).value();

    assert_null_row(result, 0);
    assert_null_row(result, 1);
    assert_null_row(result, 2);
    assert_null_row(result, 3);
    assert_null_row(result, 4);
    assert_row(result, 5, "b");
}

TEST_F(SparkSplitPartTest, regularDelimiterMatchesStarRocks) {
    Columns columns;
    columns.emplace_back(make_varchar_column({"hello word", "hello word", "hello word", "hello word", "hello word",
                                             "hello word", "abc###123###234", "abc###123###234", "abc", "abc", "a,b,",
                                             "a,b,", "a,b,", "", "", "2019年9月8日"}));
    columns.emplace_back(make_varchar_column({" ", " ", " ", " ", " ", " ", "##", "##", "x", "x", ",", ",", ",", ",",
                                             ",", "月"}));
    columns.emplace_back(make_int_column({1, 2, 3, -1, -2, -3, 2, 3, 1, -1, 3, -1, -2, 1, -1, 2}));

    auto result = StringFunctions::spark_split_part(_ctx.get(), columns).value();

    assert_row(result, 0, "hello");
    assert_row(result, 1, "word");
    assert_row(result, 2, "");
    assert_row(result, 3, "word");
    assert_row(result, 4, "hello");
    assert_row(result, 5, "");
    // "###" contains two overlapping occurrences of "##", and the split is left to right.
    assert_row(result, 6, "#123");
    assert_row(result, 7, "#234");
    assert_row(result, 8, "abc");
    assert_row(result, 9, "abc");
    assert_row(result, 10, "");
    assert_row(result, 11, "");
    assert_row(result, 12, "b");
    assert_row(result, 13, "");
    assert_row(result, 14, "");
    assert_row(result, 15, "8日");
}

TEST_F(SparkSplitPartTest, negativePartUsesForwardSplit) {
    // Spark indexes the left-to-right split. A backward scan of "##" over "###" would find the overlapping
    // occurrence, so the parts here are ["abc", "#123", "#234"] and -1 is "#234".
    Columns columns;
    columns.emplace_back(
            make_varchar_column({"abc###123###234", "abc###123###234", "abc###123###234", "abc###123###234"}));
    columns.emplace_back(make_varchar_column({"##", "##", "##", "##"}));
    columns.emplace_back(make_int_column({-1, -2, -3, -4}));

    auto result = StringFunctions::spark_split_part(_ctx.get(), columns).value();

    assert_row(result, 0, "#234");
    assert_row(result, 1, "#123");
    assert_row(result, 2, "abc");
    assert_row(result, 3, "");
}

// A part number of 0 computed per row raises INVALID_INDEX_OF_ZERO in every mode, as Spark 3.5.2 and 4.2.0 do
// (audit-plan-fixes-c.md C5: `split_part(s, ',', id - id)` fails in both versions with ansi on and off). The
// function is an always raising one (kSparkAlwaysRaisingFunctions), so a CASE/IF/AND/OR guard keeps the row away.
TEST_F(SparkSplitPartTest, partZeroFromColumnRaises) {
    Columns columns;
    columns.emplace_back(make_varchar_column({"a,b", "a,b", "a,b"}));
    columns.emplace_back(make_varchar_column({",", ",", ","}));
    columns.emplace_back(make_int_column({1, 0, -1}));

    auto result = StringFunctions::spark_split_part(_ctx.get(), columns);

    ASSERT_FALSE(result.ok());
    EXPECT_EQ(
            "[INVALID_INDEX_OF_ZERO] The index 0 is invalid. An index shall be either < 0 or > 0 (the first element "
            "has index 1).",
            std::string(result.status().message()));
    EXPECT_TRUE(_ctx->has_error());

    // A NULL part number next to it is not an index: the row is NULL and nothing is raised.
    Columns null_part;
    null_part.emplace_back(make_varchar_column({"a,b", "a,b"}));
    null_part.emplace_back(make_varchar_column({",", ","}));
    null_part.emplace_back(make_int_column({0, 2}, {true, false}));
    std::unique_ptr<FunctionContext> ctx(FunctionContext::create_test_context());
    auto null_result = StringFunctions::spark_split_part(ctx.get(), null_part);
    ASSERT_TRUE(null_result.ok()) << null_result.status().to_string();
    assert_null_row(null_result.value(), 0);
    assert_row(null_result.value(), 1, "b");
    ASSERT_FALSE(ctx->has_error());

    // A NULL string or delimiter makes the row NULL before the part number is looked at (Spark: NULL).
    Columns null_text;
    null_text.emplace_back(make_varchar_column({"", "a,b"}, {true, false}));
    null_text.emplace_back(make_varchar_column({",", ""}, {false, true}));
    null_text.emplace_back(make_int_column({0, 0}));
    std::unique_ptr<FunctionContext> text_ctx(FunctionContext::create_test_context());
    auto null_text_result = StringFunctions::spark_split_part(text_ctx.get(), null_text);
    ASSERT_TRUE(null_text_result.ok()) << null_text_result.status().to_string();
    assert_null_row(null_text_result.value(), 0);
    assert_null_row(null_text_result.value(), 1);
}

// A constant 0 that reaches the backend (the frontend rejects a literal 0, a computed one such as 1 - 1 is folded
// later) raises as well.
TEST_F(SparkSplitPartTest, constantPartZeroRaises) {
    Columns columns;
    columns.emplace_back(ColumnHelper::create_const_column<TYPE_VARCHAR>(Slice("a,b"), 1));
    columns.emplace_back(ColumnHelper::create_const_column<TYPE_VARCHAR>(Slice(","), 1));
    columns.emplace_back(ColumnHelper::create_const_column<TYPE_INT>(0, 1));

    auto result = StringFunctions::spark_split_part(_ctx.get(), columns);

    ASSERT_FALSE(result.ok());
    EXPECT_NE(std::string::npos, std::string(result.status().message()).find("[INVALID_INDEX_OF_ZERO]"));
}

TEST_F(SparkSplitPartTest, constantArgumentsStayConstant) {
    {
        Columns columns;
        columns.emplace_back(ColumnHelper::create_const_column<TYPE_VARCHAR>(Slice("a,b,c"), 3));
        columns.emplace_back(ColumnHelper::create_const_column<TYPE_VARCHAR>(Slice(","), 3));
        columns.emplace_back(ColumnHelper::create_const_column<TYPE_INT>(-2, 3));

        auto result = StringFunctions::spark_split_part(_ctx.get(), columns).value();

        ASSERT_TRUE(result->is_constant());
        ASSERT_EQ(3, result->size());
        ASSERT_EQ("b", ColumnHelper::get_const_value<TYPE_VARCHAR>(result).to_string());
    }
    {
        // A constant NULL argument makes the whole result a constant NULL.
        Columns columns;
        columns.emplace_back(ColumnHelper::create_const_column<TYPE_VARCHAR>(Slice("a,b"), 1));
        columns.emplace_back(ColumnHelper::create_const_column<TYPE_VARCHAR>(Slice(""), 1));
        columns.emplace_back(ColumnHelper::create_const_null_column(1));

        auto result = StringFunctions::spark_split_part(_ctx.get(), columns).value();

        ASSERT_TRUE(result->is_constant());
        ASSERT_TRUE(result->only_null());
    }
}

} // namespace starrocks
