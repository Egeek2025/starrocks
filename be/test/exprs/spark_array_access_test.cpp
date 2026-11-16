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

#include <memory>
#include <vector>

#include "column/array_column.h"
#include "column/column_helper.h"
#include "exprs/agg/aggregate.h"
#include "exprs/agg/aggregate_factory.h"
#include "exprs/agg/base_aggregate_test.h"
#include "exprs/array_element_expr.h"
#include "exprs/mock_vectorized_expr.h"
#include "runtime/runtime_state.h"
#include "types/logical_type.h"

namespace starrocks {
namespace {

// The Spark element access kinds (CollectionElementExpr.SPARK_ARRAY_ACCESS_*): 1 arr[i] ANSI, 2 try arr[i],
// 3 element_at, 4 try_element_at, 5 elt, 6 try elt. Kind 0 is the native access, not covered here.
TypeDescriptor array_int_type() {
    TypeDescriptor type;
    type.type = LogicalType::TYPE_ARRAY;
    type.children.emplace_back(TypeDescriptor(LogicalType::TYPE_INT));
    return type;
}

TypeDescriptor int_type() {
    return TypeDescriptor(LogicalType::TYPE_INT);
}

MutableColumnPtr int_column(const std::vector<std::optional<int32_t>>& values) {
    auto column = ColumnHelper::create_column(int_type(), true);
    for (const auto& value : values) {
        column->append_datum(value.has_value() ? Datum(*value) : Datum());
    }
    return column;
}

MutableColumnPtr array_int_column(const std::vector<std::optional<std::vector<std::optional<int32_t>>>>& rows) {
    auto column = ColumnHelper::create_column(array_int_type(), true);
    for (const auto& row : rows) {
        if (!row.has_value()) {
            column->append_datum(Datum());
            continue;
        }
        DatumArray array;
        for (const auto& element : *row) {
            array.emplace_back(element.has_value() ? Datum(*element) : Datum());
        }
        column->append_datum(Datum(array));
    }
    return column;
}

} // namespace

class SparkArrayAccessTest : public ::testing::Test {
protected:
    void TearDown() override { _objpool.clear(); }

    FakeConstExpr* new_fake_const(MutableColumnPtr&& value, const TypeDescriptor& type) {
        TExprNode node;
        node.__set_node_type(TExprNodeType::INT_LITERAL);
        node.__set_num_children(0);
        node.__set_type(type.to_thrift());
        FakeConstExpr* expr = _objpool.add(new FakeConstExpr(node));
        expr->_column = std::move(value);
        return expr;
    }

    std::unique_ptr<Expr> make_access(int8_t kind, MutableColumnPtr array, MutableColumnPtr index) {
        TExprNode node;
        node.__set_node_type(TExprNodeType::ARRAY_ELEMENT_EXPR);
        node.__set_is_nullable(true);
        node.__set_type(int_type().to_thrift());
        node.__set_num_children(0);
        node.__set_spark_array_access(kind);
        std::unique_ptr<Expr> expr(ArrayElementExprFactory::from_thrift(node));
        expr->add_child(new_fake_const(std::move(array), array_int_type()));
        expr->add_child(new_fake_const(std::move(index), int_type()));
        return expr;
    }

    // Evaluates one array and one index row; returns either the value (is_null=false) or the error text.
    std::pair<bool, std::string> evaluate_one(int8_t kind,
                                              const std::optional<std::vector<std::optional<int32_t>>>& array,
                                              int32_t index) {
        std::unique_ptr<Expr> expr = make_access(kind, array_int_column({array}), int_column({index}));
        auto result = expr->evaluate_checked(nullptr, nullptr);
        if (!result.ok()) {
            return {false, std::string(result.status().message())};
        }
        ColumnPtr column = result.value();
        if (column->is_null(0)) {
            return {true, ""};
        }
        return {false, std::to_string(column->get(0).get_int32())};
    }

    void expect_value(int8_t kind, const std::optional<std::vector<std::optional<int32_t>>>& array, int32_t index,
                      int32_t value) {
        auto [is_null, text] = evaluate_one(kind, array, index);
        EXPECT_FALSE(is_null) << "kind " << static_cast<int>(kind) << " index " << index;
        EXPECT_EQ(std::to_string(value), text) << "kind " << static_cast<int>(kind) << " index " << index;
    }

    void expect_null(int8_t kind, const std::optional<std::vector<std::optional<int32_t>>>& array, int32_t index) {
        auto [is_null, text] = evaluate_one(kind, array, index);
        EXPECT_TRUE(is_null) << "kind " << static_cast<int>(kind) << " index " << index << ": " << text;
    }

    void expect_error(int8_t kind, const std::optional<std::vector<std::optional<int32_t>>>& array, int32_t index,
                      const std::string& error_class) {
        auto [is_null, text] = evaluate_one(kind, array, index);
        EXPECT_FALSE(is_null) << "kind " << static_cast<int>(kind) << " index " << index;
        EXPECT_NE(std::string::npos, text.find("[" + error_class + "]")) << text;
    }

private:
    ObjectPool _objpool;
};

// arr[i] (kind 1): zero based; a negative or length index raises INVALID_ARRAY_INDEX.
TEST_F(SparkArrayAccessTest, subscriptRaisesOnOutOfBounds) {
    const std::vector<std::optional<int32_t>> array = {10, 20, 30};
    expect_value(1, array, 0, 10);
    expect_value(1, array, 2, 30);
    expect_error(1, array, 3, "INVALID_ARRAY_INDEX");
    expect_error(1, array, -1, "INVALID_ARRAY_INDEX");
}

// try arr[i] (kind 2): the same rows are NULL instead of an error.
TEST_F(SparkArrayAccessTest, trySubscriptReturnsNullOnOutOfBounds) {
    const std::vector<std::optional<int32_t>> array = {10, 20, 30};
    expect_value(2, array, 0, 10);
    expect_value(2, array, 2, 30);
    expect_null(2, array, 3);
    expect_null(2, array, -1);
    expect_null(2, std::vector<std::optional<int32_t>>{}, 0);
}

// element_at (kind 3): one based, negative counts from the end, 0 is always INVALID_INDEX_OF_ZERO and an index
// outside [-length, -1] or [1, length] raises INVALID_ARRAY_INDEX_IN_ELEMENT_AT.
TEST_F(SparkArrayAccessTest, elementAtUsesOneBasedIndexAndRaises) {
    const std::vector<std::optional<int32_t>> array = {10, 20, 30};
    expect_value(3, array, 1, 10);
    expect_value(3, array, 3, 30);
    expect_value(3, array, -1, 30);
    expect_value(3, array, -3, 10);
    expect_error(3, array, 0, "INVALID_INDEX_OF_ZERO");
    expect_error(3, array, 4, "INVALID_ARRAY_INDEX_IN_ELEMENT_AT");
    expect_error(3, array, -4, "INVALID_ARRAY_INDEX_IN_ELEMENT_AT");
}

// try_element_at (kind 4): an out of range index is NULL, but 0 still raises.
TEST_F(SparkArrayAccessTest, tryElementAtIndexZeroStillRaises) {
    const std::vector<std::optional<int32_t>> array = {10, 20, 30};
    expect_value(4, array, 1, 10);
    expect_value(4, array, -1, 30);
    expect_null(4, array, 4);
    expect_null(4, array, -4);
    expect_error(4, array, 0, "INVALID_INDEX_OF_ZERO");
}

// elt (kind 5): one based, a non-positive index or an index beyond the length raises INVALID_ARRAY_INDEX.
TEST_F(SparkArrayAccessTest, eltRaisesOnNonPositiveAndBeyondTheLength) {
    const std::vector<std::optional<int32_t>> array = {10, 20, 30};
    expect_value(5, array, 1, 10);
    expect_value(5, array, 3, 30);
    expect_error(5, array, 0, "INVALID_ARRAY_INDEX");
    expect_error(5, array, -1, "INVALID_ARRAY_INDEX");
    expect_error(5, array, 4, "INVALID_ARRAY_INDEX");
}

// try elt (kind 6): the same rows are NULL instead of an error.
TEST_F(SparkArrayAccessTest, tryEltReturnsNullOnOutOfBounds) {
    const std::vector<std::optional<int32_t>> array = {10, 20, 30};
    expect_value(6, array, 1, 10);
    expect_value(6, array, 3, 30);
    expect_null(6, array, 0);
    expect_null(6, array, -1);
    expect_null(6, array, 4);
}

// A NULL array or a NULL index leaves the row NULL for every kind, and a NULL element inside the array is returned
// as NULL rather than raising.
TEST_F(SparkArrayAccessTest, nullRowsAndNullElementsStayNull) {
    for (int8_t kind : {1, 2, 3, 4, 5, 6}) {
        auto [is_null, text] = evaluate_one(kind, std::nullopt, 0);
        EXPECT_TRUE(is_null) << "kind " << static_cast<int>(kind) << ": " << text;
        // the same with a NULL subscript
        std::vector<std::optional<std::vector<std::optional<int32_t>>>> one_row = {
                std::vector<std::optional<int32_t>>{10, 20, 30}};
        std::unique_ptr<Expr> expr = make_access(kind, array_int_column(one_row), int_column({std::nullopt}));
        auto result = expr->evaluate_checked(nullptr, nullptr);
        ASSERT_TRUE(result.ok()) << result.status();
        EXPECT_TRUE(result.value()->is_null(0)) << "kind " << static_cast<int>(kind);
    }
    const std::vector<std::optional<int32_t>> with_null = {10, std::nullopt, 30};
    expect_null(1, with_null, 1);
    expect_null(3, with_null, 2);
    expect_null(5, with_null, 2);
}

// B3b: the window form of spark_collect_set on a non-nullable result column. The analytic executor writes the
// aggregate's nullable array into a non-nullable column (is_result_non_nullable()), which reads the null mask as
// array data unless the data column is appended; an unbounded frame produces the same array for every row.
TEST_F(SparkArrayAccessTest, sparkCollectSetWindowWritesItsDataColumnIntoTheNonNullResult) {
    std::unique_ptr<RuntimeState> runtime_state = std::make_unique<RuntimeState>();
    TypeDescriptor return_type = array_int_type();
    std::unique_ptr<FunctionContext> ctx(FunctionContext::create_test_context(
            std::vector<TypeDescriptor>{int_type()}, return_type));
    ctx->set_runtime_state(runtime_state.get());
    const AggregateFunction* func = get_window_function("spark_collect_set", TYPE_INT, TYPE_ARRAY, true);
    ASSERT_NE(nullptr, func);
    auto state = ManagedAggrState::create(ctx.get(), func);

    MutableColumnPtr input = ColumnHelper::create_column(int_type(), true);
    input->append_datum(Datum(int32_t{1}));
    input->append_datum(Datum());
    input->append_datum(Datum(int32_t{2}));
    const Column* raw_input = input.get();
    func->update_batch_single_state_with_frame(ctx.get(), state->state(), &raw_input, 0, input->size(), 0,
                                               input->size());
    MutableColumnPtr result = ColumnHelper::create_column(return_type, false);
    func->get_values(ctx.get(), state->state(), result.get(), 0, input->size());
    ASSERT_EQ("[[1,2], [1,2], [1,2]]", result->debug_string());
}

} // namespace starrocks
