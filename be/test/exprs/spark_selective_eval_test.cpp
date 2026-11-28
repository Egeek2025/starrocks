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
#include <malloc.h>
#include <sys/mman.h>
#include <unistd.h>

#include <algorithm>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <functional>
#include <memory>
#include <optional>
#include <stdexcept>
#include <string>
#include <unordered_map>
#include <utility>
#include <vector>

#include "column/binary_column.h"
#include "column/chunk.h"
#include "column/column_helper.h"
#include "column/const_column.h"
#include "column/decimalv3_column.h"
#include "column/fixed_length_column.h"
#include "column/nullable_column.h"
#include "column/vectorized_fwd.h"
#include "common/object_pool.h"
#include "exprs/array_element_expr.h"
#include "exprs/case_expr.h"
#include "exprs/compound_predicate.h"
#include "exprs/condition_expr.h"
#include "exprs/expr.h"
#include "exprs/function_context.h"
#include "exprs/literal.h"
#include "exprs/mock_vectorized_expr.h"
#include "exprs/selective_eval.h"
#include "exprs/spark_error_suppression.h"
#include "exprs/spark_errors.h"
#include "gen_cpp/Exprs_types.h"
#include "gutil/casts.h"
#include "runtime/memory/allocator.h"
#include "runtime/memory/column_allocator.h"
#include "runtime/types.h"
#include "types/logical_type.h"

namespace starrocks {

// Lazy evaluation of the conditional expressions (phase 2 batch 4, T4).
//
// The expectations come from `research/evidence-p2/out-t4-{35,42}-{true,false}.txt`: Spark 3.5 and 4.2 give
// the same result under both ANSI settings, so a group here repeats the shape of one numbered probe of
// `t4.sql`. A branch that is not selected on a row must not raise there; a branch that is selected on a row
// with an invalid value must raise.
//
// The raising branches are `MockAnsiRaisingExpr`, which reports itself through `may_raise_error()` and reads
// one slot of the chunk, so it can only see the rows it is evaluated for. `10 div x` raises DIVIDE_BY_ZERO
// on x = 0; `cast(s as int)` raises CAST_INVALID_INPUT unless s is a digit string.
namespace {

constexpr SlotId kIntSlot = 1;
constexpr SlotId kStringSlot = 2;

TExprNode make_node(LogicalType type) {
    TExprNode node;
    node.opcode = TExprOpcode::ADD;
    node.child_type = to_thrift(type);
    node.node_type = TExprNodeType::FUNCTION_CALL;
    node.num_children = 0;
    node.__isset.opcode = true;
    node.__isset.child_type = true;
    node.type = gen_type_desc(to_thrift(type));
    return node;
}

TExprNode make_case_node(LogicalType result_type, LogicalType when_type, bool has_case, bool has_else) {
    TExprNode node = make_node(result_type);
    node.node_type = TExprNodeType::CASE_EXPR;
    node.child_type = to_thrift(when_type);
    node.__isset.child_type = true;
    node.case_expr.has_case_expr = has_case;
    node.case_expr.has_else_expr = has_else;
    return node;
}

ColumnPtr int_column(const std::vector<int32_t>& values) {
    auto column = Int32Column::create();
    for (int32_t value : values) {
        column->append(value);
    }
    return column;
}

ColumnPtr nullable_int_column(const std::vector<std::optional<int32_t>>& values) {
    auto data = Int32Column::create();
    auto nulls = NullColumn::create();
    for (const auto& value : values) {
        if (value.has_value()) {
            data->append(*value);
            nulls->append(0);
        } else {
            data->append(0);
            nulls->append(1);
        }
    }
    auto column = NullableColumn::create(std::move(data), std::move(nulls));
    column->update_has_null();
    return column;
}

ColumnPtr bool_column(const std::vector<bool>& values) {
    auto column = BooleanColumn::create();
    for (bool value : values) {
        column->append(static_cast<uint8_t>(value ? 1 : 0));
    }
    return column;
}

ColumnPtr nullable_bool_column(const std::vector<std::optional<bool>>& values) {
    auto data = BooleanColumn::create();
    auto nulls = NullColumn::create();
    for (const auto& value : values) {
        if (value.has_value()) {
            data->append(static_cast<uint8_t>(*value ? 1 : 0));
            nulls->append(0);
        } else {
            data->append(0);
            nulls->append(1);
        }
    }
    auto column = NullableColumn::create(std::move(data), std::move(nulls));
    column->update_has_null();
    return column;
}

ColumnPtr varchar_column(const std::vector<std::string>& values) {
    auto column = BinaryColumn::create();
    for (const auto& value : values) {
        column->append(Slice(value));
    }
    return column;
}

ColumnPtr nullable_varchar_column(const std::vector<std::optional<std::string>>& values) {
    auto data = BinaryColumn::create();
    auto nulls = NullColumn::create();
    for (const auto& value : values) {
        if (value.has_value()) {
            data->append(Slice(*value));
            nulls->append(0);
        } else {
            data->append(Slice(""));
            nulls->append(1);
        }
    }
    auto column = NullableColumn::create(std::move(data), std::move(nulls));
    column->update_has_null();
    return column;
}

// A branch of the Spark dialect that raises while it is evaluated. It reads one slot from the chunk it is
// given, so a compacted evaluation only sees the rows the operator selected.
class MockAnsiRaisingExpr final : public Expr {
public:
    enum class Kind {
        DIVIDE,            // 10 / x, raises DIVIDE_BY_ZERO on x = 0
        DIVIDE_GT_ONE,     // 10 / x > 1, the same error but a BOOLEAN result
        CAST_INT,          // cast(s as int), raises CAST_INVALID_INPUT on a non-digit string
        CAST_INT_GT_FIVE,  // cast(s as int) > 5, the same error but a BOOLEAN result
    };

    MockAnsiRaisingExpr(const TExprNode& node, Kind kind, SlotId slot_id)
            : Expr(node), _kind(kind), _slot_id(slot_id) {
        _is_nullable = false;
    }

    StatusOr<ColumnPtr> evaluate_checked(ExprContext*, Chunk* chunk) override {
        if (chunk == nullptr) {
            return Status::InternalError("MockAnsiRaisingExpr needs a chunk");
        }
        const ColumnPtr& input = chunk->get_column_by_slot_id(_slot_id);
        const Column* data = ColumnHelper::get_data_column(input.get());
        const size_t num_rows = chunk->num_rows();
        if (_kind == Kind::CAST_INT || _kind == Kind::CAST_INT_GT_FIVE) {
            const auto* strings = down_cast<const BinaryColumn*>(data);
            std::vector<int32_t> parsed;
            parsed.reserve(num_rows);
            for (size_t row = 0; row < num_rows; ++row) {
                const std::string value = strings->get_slice(row).to_string();
                if (value.empty() || value.find_first_not_of("0123456789") != std::string::npos) {
                    return spark_error("CAST_INVALID_INPUT",
                                       "The value '" + value + "' of the type \"STRING\" cannot be cast to \"INT\"");
                }
                parsed.push_back(static_cast<int32_t>(std::stoi(value)));
            }
            if (_kind == Kind::CAST_INT) {
                auto result = Int32Column::create();
                result->reserve(num_rows);
                for (int32_t value : parsed) {
                    result->append(value);
                }
                return result;
            }
            auto result = BooleanColumn::create();
            result->reserve(num_rows);
            for (int32_t value : parsed) {
                result->append(static_cast<uint8_t>(value > 5));
            }
            return result;
        }
        const auto* ints = down_cast<const Int32Column*>(data);
        if (_kind == Kind::DIVIDE) {
            auto result = Int32Column::create();
            result->reserve(num_rows);
            for (size_t row = 0; row < num_rows; ++row) {
                const int32_t value = ints->get_data()[row];
                if (value == 0) {
                    return spark_error("DIVIDE_BY_ZERO", "Division by zero.");
                }
                result->append(10 / value);
            }
            return result;
        }
        auto result = BooleanColumn::create();
        result->reserve(num_rows);
        for (size_t row = 0; row < num_rows; ++row) {
            const int32_t value = ints->get_data()[row];
            if (value == 0) {
                return spark_error("DIVIDE_BY_ZERO", "Division by zero.");
            }
            result->append(static_cast<uint8_t>(10 / value > 1));
        }
        return result;
    }

    Expr* clone(ObjectPool* pool) const override { return pool->add(new MockAnsiRaisingExpr(*this)); }

    bool is_constant() const override { return false; }

    bool may_raise_error() const override { return true; }

    int get_slot_ids(std::vector<SlotId>* slot_ids) const override {
        slot_ids->push_back(_slot_id);
        return 1;
    }

private:
    Kind _kind;
    SlotId _slot_id;
};

// A branch that reads no slot but still raises every time it runs: the Spark dialect `1 / 0`. The counter
// proves that a selection never evaluated it, which is what keeps a slot-free raising branch from being
// evaluated on the rows that do not select it.
class MockConstantRaisingExpr final : public Expr {
public:
    MockConstantRaisingExpr(const TExprNode& node, int32_t* evaluations) : Expr(node), _evaluations(evaluations) {
        _is_nullable = false;
    }

    StatusOr<ColumnPtr> evaluate_checked(ExprContext*, Chunk*) override {
        ++*_evaluations;
        return spark_error("DIVIDE_BY_ZERO", "Division by zero.");
    }

    Expr* clone(ObjectPool* pool) const override { return pool->add(new MockConstantRaisingExpr(*this)); }

    bool is_constant() const override { return true; }

    bool may_raise_error() const override { return true; }

private:
    int32_t* _evaluations;
};

// A raising branch whose value may change between two evaluations: `rand` (detected by name) or a lambda the
// frontend marked nondeterministic (detected through the thrift flag). The conditional expressions must not
// attempt it eagerly, because a fallback would evaluate it a second time and draw a different value.
class MockNondeterministicRaisingExpr final : public Expr {
public:
    // frontend_flag == false tags the node with the function name; true uses the thrift is_nondeterministic flag.
    MockNondeterministicRaisingExpr(const TExprNode& node, bool frontend_flag) : Expr(node) {
        _is_nullable = false;
        if (frontend_flag) {
            _is_nondeterministic = true;
        } else {
            _fn.name.function_name = "rand";
        }
    }

    StatusOr<ColumnPtr> evaluate_checked(ExprContext*, Chunk*) override {
        ++_evaluations;
        return spark_error("DIVIDE_BY_ZERO", "Division by zero.");
    }

    Expr* clone(ObjectPool* pool) const override { return pool->add(new MockNondeterministicRaisingExpr(*this)); }

    bool is_constant() const override { return false; }

    bool may_raise_error() const override { return true; }

    int get_slot_ids(std::vector<SlotId>* slot_ids) const override {
        slot_ids->push_back(kIntSlot);
        return 1;
    }

    int32_t evaluations() const { return _evaluations; }

private:
    int32_t _evaluations = 0;
};

// A branch that fails with an error that is not a row-level Spark error (an internal failure). It must be
// returned as it is instead of being retried on the selected rows.
class MockInternalErrorExpr final : public Expr {
public:
    explicit MockInternalErrorExpr(const TExprNode& node) : Expr(node) { _is_nullable = false; }

    StatusOr<ColumnPtr> evaluate_checked(ExprContext*, Chunk*) override {
        ++_evaluations;
        return Status::InternalError("mock internal error");
    }

    Expr* clone(ObjectPool* pool) const override { return pool->add(new MockInternalErrorExpr(*this)); }

    bool is_constant() const override { return false; }

    bool may_raise_error() const override { return true; }

    int get_slot_ids(std::vector<SlotId>* slot_ids) const override {
        slot_ids->push_back(kIntSlot);
        return 1;
    }

    int32_t evaluations() const { return _evaluations; }

private:
    int32_t _evaluations = 0;
};

// A branch that reports a row error by throwing RuntimeException, like raise_error() and some casts do.
class MockThrowingRaisingExpr final : public Expr {
public:
    explicit MockThrowingRaisingExpr(const TExprNode& node) : Expr(node) { _is_nullable = false; }

    StatusOr<ColumnPtr> evaluate_checked(ExprContext*, Chunk*) override {
        ++_evaluations;
        throw RuntimeException(std::string(spark_error("DIVIDE_BY_ZERO", "Division by zero.").message()));
    }

    Expr* clone(ObjectPool* pool) const override { return pool->add(new MockThrowingRaisingExpr(*this)); }

    bool is_constant() const override { return false; }

    bool may_raise_error() const override { return true; }

    int get_slot_ids(std::vector<SlotId>* slot_ids) const override {
        slot_ids->push_back(kIntSlot);
        return 1;
    }

    int32_t evaluations() const { return _evaluations; }

private:
    int32_t _evaluations = 0;
};

std::unique_ptr<Expr> make_and(Expr* lhs, Expr* rhs) {
    TExprNode node = make_node(TYPE_BOOLEAN);
    node.opcode = TExprOpcode::COMPOUND_AND;
    std::unique_ptr<Expr> expr(VectorizedCompoundPredicateFactory::from_thrift(node));
    expr->add_child(lhs);
    expr->add_child(rhs);
    return expr;
}

std::unique_ptr<Expr> make_or(Expr* lhs, Expr* rhs) {
    TExprNode node = make_node(TYPE_BOOLEAN);
    node.opcode = TExprOpcode::COMPOUND_OR;
    std::unique_ptr<Expr> expr(VectorizedCompoundPredicateFactory::from_thrift(node));
    expr->add_child(lhs);
    expr->add_child(rhs);
    return expr;
}

std::unique_ptr<Expr> make_if_as(LogicalType result_type, Expr* condition, Expr* then_expr, Expr* else_expr) {
    TExprNode node = make_node(result_type);
    std::unique_ptr<Expr> expr(VectorizedConditionExprFactory::create_if_expr(node));
    expr->add_child(condition);
    expr->add_child(then_expr);
    expr->add_child(else_expr);
    return expr;
}

std::unique_ptr<Expr> make_if(Expr* condition, Expr* then_expr, Expr* else_expr) {
    return make_if_as(TYPE_INT, condition, then_expr, else_expr);
}

std::unique_ptr<Expr> make_if_null(Expr* lhs, Expr* rhs) {
    TExprNode node = make_node(TYPE_INT);
    std::unique_ptr<Expr> expr(VectorizedConditionExprFactory::create_if_null_expr(node));
    expr->add_child(lhs);
    expr->add_child(rhs);
    return expr;
}

std::unique_ptr<Expr> make_coalesce(const std::vector<Expr*>& children) {
    TExprNode node = make_node(TYPE_INT);
    std::unique_ptr<Expr> expr(VectorizedConditionExprFactory::create_coalesce_expr(node));
    for (Expr* child : children) {
        expr->add_child(child);
    }
    return expr;
}

std::unique_ptr<Expr> make_searched_case_as(LogicalType result_type, const std::vector<Expr*>& whens,
                                            const std::vector<Expr*>& thens, Expr* else_expr) {
    TExprNode node = make_case_node(result_type, TYPE_BOOLEAN, false, else_expr != nullptr);
    std::unique_ptr<Expr> expr(VectorizedCaseExprFactory::from_thrift(node));
    for (size_t i = 0; i < whens.size(); ++i) {
        expr->add_child(whens[i]);
        expr->add_child(thens[i]);
    }
    if (else_expr != nullptr) {
        expr->add_child(else_expr);
    }
    return expr;
}

std::unique_ptr<Expr> make_searched_case(const std::vector<Expr*>& whens, const std::vector<Expr*>& thens,
                                         Expr* else_expr) {
    return make_searched_case_as(TYPE_INT, whens, thens, else_expr);
}

std::unique_ptr<Expr> make_simple_case(Expr* operand, const std::vector<Expr*>& whens, const std::vector<Expr*>& thens,
                                       Expr* else_expr) {
    TExprNode node = make_case_node(TYPE_INT, TYPE_VARCHAR, true, else_expr != nullptr);
    std::unique_ptr<Expr> expr(VectorizedCaseExprFactory::from_thrift(node));
    expr->add_child(operand);
    for (size_t i = 0; i < whens.size(); ++i) {
        expr->add_child(whens[i]);
        expr->add_child(thens[i]);
    }
    if (else_expr != nullptr) {
        expr->add_child(else_expr);
    }
    return expr;
}

StatusOr<ColumnPtr> evaluate(Expr* expr, Chunk* chunk) {
    return expr->evaluate_checked(nullptr, chunk);
}

ColumnPtr materialize(const ColumnPtr& column, size_t num_rows) {
    return ColumnHelper::unpack_and_duplicate_const_column(num_rows, column);
}

void expect_error(const StatusOr<ColumnPtr>& result, const std::string& error_class) {
    ASSERT_FALSE(result.ok()) << "expected [" << error_class << "], but the expression returned a column";
    const std::string message(result.status().message());
    EXPECT_EQ(0u, message.find("[" + error_class + "]")) << message;
}

void expect_int(const ColumnPtr& column, size_t row, std::optional<int32_t> expected) {
    ASSERT_LT(row, column->size());
    ASSERT_EQ(expected.has_value(), !column->is_null(row)) << "row " << row;
    if (expected.has_value()) {
        const auto* data = down_cast<const Int32Column*>(ColumnHelper::get_data_column(column.get()));
        EXPECT_EQ(*expected, data->get_data()[row]) << "row " << row;
    }
}

void expect_bool(const ColumnPtr& column, size_t row, std::optional<bool> expected) {
    ASSERT_LT(row, column->size());
    ASSERT_EQ(expected.has_value(), !column->is_null(row)) << "row " << row;
    if (expected.has_value()) {
        const auto* data = down_cast<const BooleanColumn*>(ColumnHelper::get_data_column(column.get()));
        EXPECT_EQ(*expected, data->get_data()[row] != 0) << "row " << row;
    }
}

void expect_double(const ColumnPtr& column, size_t row, std::optional<double> expected) {
    ASSERT_LT(row, column->size());
    ASSERT_EQ(expected.has_value(), !column->is_null(row)) << "row " << row;
    if (expected.has_value()) {
        const auto* data = down_cast<const DoubleColumn*>(ColumnHelper::get_data_column(column.get()));
        EXPECT_DOUBLE_EQ(*expected, data->get_data()[row]) << "row " << row;
    }
}

} // namespace

// ---------------------------------------------------------------------------------------------------------
// AND
// ---------------------------------------------------------------------------------------------------------

// t4.sql #2: `x <> 0 and 10 div x > 1` is evaluated for both rows; the right branch only runs on row 1.
TEST(SparkSelectiveEvalTest, andSkipsRightWhereLeftIsFalse) {
    TExprNode bool_node = make_node(TYPE_BOOLEAN);
    TExprNode int_node = make_node(TYPE_INT);
    MockColumnExpr left(bool_node, bool_column({false, true}));
    MockAnsiRaisingExpr right(int_node, MockAnsiRaisingExpr::Kind::DIVIDE_GT_ONE, kIntSlot);
    auto expr = make_and(&left, &right);

    Chunk chunk;
    chunk.append_column(int_column({0, 5}), kIntSlot);

    auto result = evaluate(expr.get(), &chunk);
    ASSERT_TRUE(result.ok()) << result.status();
    ColumnPtr column = materialize(result.value(), 2);
    expect_bool(column, 0, false);
    expect_bool(column, 1, true);
}

// t4.sql #9: the left side is TRUE on the row with x = 0, so the right branch is selected and must raise.
TEST(SparkSelectiveEvalTest, andRaisesWhenLeftSelectsTheInvalidRow) {
    TExprNode bool_node = make_node(TYPE_BOOLEAN);
    TExprNode int_node = make_node(TYPE_INT);
    MockColumnExpr left(bool_node, bool_column({true, false}));
    MockAnsiRaisingExpr right(int_node, MockAnsiRaisingExpr::Kind::DIVIDE_GT_ONE, kIntSlot);
    auto expr = make_and(&left, &right);

    Chunk chunk;
    chunk.append_column(int_column({0, 5}), kIntSlot);

    expect_error(evaluate(expr.get(), &chunk), "DIVIDE_BY_ZERO");
}

// t4.sql #17: a NULL left side does not short-circuit; the right branch runs on that row.
TEST(SparkSelectiveEvalTest, andEvaluatesRightWhenLeftIsNull) {
    TExprNode bool_node = make_node(TYPE_BOOLEAN);
    TExprNode int_node = make_node(TYPE_INT);
    MockColumnExpr left(bool_node, nullable_bool_column({std::nullopt, true}));
    MockAnsiRaisingExpr right(int_node, MockAnsiRaisingExpr::Kind::DIVIDE_GT_ONE, kIntSlot);
    auto expr = make_and(&left, &right);

    Chunk chunk;
    chunk.append_column(int_column({0, 5}), kIntSlot);

    expect_error(evaluate(expr.get(), &chunk), "DIVIDE_BY_ZERO");
}

// The same left side with a valid right value: the result keeps three-valued logic.
TEST(SparkSelectiveEvalTest, andKeepsNullWhenLeftIsNull) {
    TExprNode bool_node = make_node(TYPE_BOOLEAN);
    TExprNode int_node = make_node(TYPE_INT);
    MockColumnExpr left(bool_node, nullable_bool_column({std::nullopt, true}));
    MockAnsiRaisingExpr right(int_node, MockAnsiRaisingExpr::Kind::DIVIDE_GT_ONE, kIntSlot);
    auto expr = make_and(&left, &right);

    Chunk chunk;
    chunk.append_column(int_column({2, 5}), kIntSlot);

    auto result = evaluate(expr.get(), &chunk);
    ASSERT_TRUE(result.ok()) << result.status();
    ColumnPtr column = materialize(result.value(), 2);
    expect_bool(column, 0, std::nullopt);
    expect_bool(column, 1, true);
    EXPECT_TRUE(column->is_nullable());
}

// A constant FALSE left side selects no row: the right branch must not run.
TEST(SparkSelectiveEvalTest, andConstantFalseSkipsRight) {
    TExprNode bool_node = make_node(TYPE_BOOLEAN);
    TExprNode int_node = make_node(TYPE_INT);
    MockConstVectorizedExpr<TYPE_BOOLEAN> left(bool_node, false);
    MockAnsiRaisingExpr right(int_node, MockAnsiRaisingExpr::Kind::DIVIDE_GT_ONE, kIntSlot);
    auto expr = make_and(&left, &right);

    Chunk chunk;
    chunk.append_column(int_column({0, 5}), kIntSlot);

    auto result = evaluate(expr.get(), &chunk);
    ASSERT_TRUE(result.ok()) << result.status();
    ColumnPtr column = materialize(result.value(), 2);
    expect_bool(column, 0, false);
    expect_bool(column, 1, false);
    EXPECT_FALSE(column->is_nullable());
}

// A constant TRUE left side selects every row.
TEST(SparkSelectiveEvalTest, andConstantTrueEvaluatesEveryRow) {
    TExprNode bool_node = make_node(TYPE_BOOLEAN);
    TExprNode int_node = make_node(TYPE_INT);
    MockConstVectorizedExpr<TYPE_BOOLEAN> left(bool_node, true);
    MockAnsiRaisingExpr right(int_node, MockAnsiRaisingExpr::Kind::DIVIDE_GT_ONE, kIntSlot);
    auto expr = make_and(&left, &right);

    Chunk chunk;
    chunk.append_column(int_column({0, 5}), kIntSlot);

    expect_error(evaluate(expr.get(), &chunk), "DIVIDE_BY_ZERO");
}

// A branch that cannot raise keeps the eager path and the ordinary result.
TEST(SparkSelectiveEvalTest, andWithoutRaisingBranch) {
    TExprNode bool_node = make_node(TYPE_BOOLEAN);
    MockColumnExpr left(bool_node, bool_column({true, false}));
    MockColumnExpr right(bool_node, bool_column({true, true}));
    auto expr = make_and(&left, &right);

    Chunk chunk;
    chunk.append_column(int_column({0, 0}), kIntSlot);
    auto result = evaluate(expr.get(), &chunk);
    ASSERT_TRUE(result.ok()) << result.status();
    ColumnPtr column = materialize(result.value(), 2);
    expect_bool(column, 0, true);
    expect_bool(column, 1, false);
    EXPECT_FALSE(column->is_nullable());
}

// ---------------------------------------------------------------------------------------------------------
// OR
// ---------------------------------------------------------------------------------------------------------

// t4.sql #3: `x = 0 or 10 div x > 1` must not evaluate the right side on the x = 0 row.
TEST(SparkSelectiveEvalTest, orSkipsRightWhereLeftIsTrue) {
    TExprNode bool_node = make_node(TYPE_BOOLEAN);
    TExprNode int_node = make_node(TYPE_INT);
    MockColumnExpr left(bool_node, bool_column({true, false}));
    MockAnsiRaisingExpr right(int_node, MockAnsiRaisingExpr::Kind::DIVIDE_GT_ONE, kIntSlot);
    auto expr = make_or(&left, &right);

    Chunk chunk;
    chunk.append_column(int_column({0, 5}), kIntSlot);

    auto result = evaluate(expr.get(), &chunk);
    ASSERT_TRUE(result.ok()) << result.status();
    ColumnPtr column = materialize(result.value(), 2);
    expect_bool(column, 0, true);
    expect_bool(column, 1, true);
}

// t4.sql #10: the left side is FALSE on the x = 0 row, so the right branch is selected and must raise.
TEST(SparkSelectiveEvalTest, orRaisesWhenLeftSelectsTheInvalidRow) {
    TExprNode bool_node = make_node(TYPE_BOOLEAN);
    TExprNode int_node = make_node(TYPE_INT);
    MockColumnExpr left(bool_node, bool_column({false, true}));
    MockAnsiRaisingExpr right(int_node, MockAnsiRaisingExpr::Kind::DIVIDE_GT_ONE, kIntSlot);
    auto expr = make_or(&left, &right);

    Chunk chunk;
    chunk.append_column(int_column({0, 5}), kIntSlot);

    expect_error(evaluate(expr.get(), &chunk), "DIVIDE_BY_ZERO");
}

// A NULL left side does not short-circuit; the right branch runs on that row.
TEST(SparkSelectiveEvalTest, orEvaluatesRightWhenLeftIsNull) {
    TExprNode bool_node = make_node(TYPE_BOOLEAN);
    TExprNode int_node = make_node(TYPE_INT);
    MockColumnExpr left(bool_node, nullable_bool_column({std::nullopt, true}));
    MockAnsiRaisingExpr right(int_node, MockAnsiRaisingExpr::Kind::DIVIDE_GT_ONE, kIntSlot);
    auto expr = make_or(&left, &right);

    Chunk chunk;
    chunk.append_column(int_column({0, 5}), kIntSlot);

    expect_error(evaluate(expr.get(), &chunk), "DIVIDE_BY_ZERO");
}

// The same NULL left side with a valid right value keeps three-valued logic.
TEST(SparkSelectiveEvalTest, orKeepsNullWhenLeftIsNullAndRightIsFalse) {
    TExprNode bool_node = make_node(TYPE_BOOLEAN);
    TExprNode int_node = make_node(TYPE_INT);
    MockColumnExpr left(bool_node, nullable_bool_column({std::nullopt, false}));
    MockAnsiRaisingExpr right(int_node, MockAnsiRaisingExpr::Kind::DIVIDE_GT_ONE, kIntSlot);
    auto expr = make_or(&left, &right);

    // 10 / 5 > 1 is true, so use a column where the comparison is false: 10 / 20 = 0.
    Chunk chunk;
    chunk.append_column(int_column({20, 20}), kIntSlot);

    auto result = evaluate(expr.get(), &chunk);
    ASSERT_TRUE(result.ok()) << result.status();
    ColumnPtr column = materialize(result.value(), 2);
    expect_bool(column, 0, std::nullopt);
    expect_bool(column, 1, false);
    EXPECT_TRUE(column->is_nullable());
}

// A constant TRUE left side selects no row for the right branch.
TEST(SparkSelectiveEvalTest, orConstantTrueSkipsRight) {
    TExprNode bool_node = make_node(TYPE_BOOLEAN);
    TExprNode int_node = make_node(TYPE_INT);
    MockConstVectorizedExpr<TYPE_BOOLEAN> left(bool_node, true);
    MockAnsiRaisingExpr right(int_node, MockAnsiRaisingExpr::Kind::DIVIDE_GT_ONE, kIntSlot);
    auto expr = make_or(&left, &right);

    Chunk chunk;
    chunk.append_column(int_column({0, 5}), kIntSlot);

    auto result = evaluate(expr.get(), &chunk);
    ASSERT_TRUE(result.ok()) << result.status();
    ColumnPtr column = materialize(result.value(), 2);
    expect_bool(column, 0, true);
    expect_bool(column, 1, true);
    EXPECT_FALSE(column->is_nullable());
}

// A constant FALSE left side selects every row.
TEST(SparkSelectiveEvalTest, orConstantFalseEvaluatesEveryRow) {
    TExprNode bool_node = make_node(TYPE_BOOLEAN);
    TExprNode int_node = make_node(TYPE_INT);
    MockConstVectorizedExpr<TYPE_BOOLEAN> left(bool_node, false);
    MockAnsiRaisingExpr right(int_node, MockAnsiRaisingExpr::Kind::DIVIDE_GT_ONE, kIntSlot);
    auto expr = make_or(&left, &right);

    Chunk chunk;
    chunk.append_column(int_column({0, 5}), kIntSlot);

    expect_error(evaluate(expr.get(), &chunk), "DIVIDE_BY_ZERO");
}

// ---------------------------------------------------------------------------------------------------------
// IF
// ---------------------------------------------------------------------------------------------------------

// t4.sql #6: `if(s rlike '^[0-9]+$', cast(s as int), -1)` must not run the THEN branch on 'abc'.
TEST(SparkSelectiveEvalTest, ifSkipsThenOnFalseCondition) {
    TExprNode bool_node = make_node(TYPE_BOOLEAN);
    TExprNode int_node = make_node(TYPE_INT);
    MockColumnExpr condition(bool_node, bool_column({true, false}));
    MockAnsiRaisingExpr then_expr(int_node, MockAnsiRaisingExpr::Kind::CAST_INT, kStringSlot);
    MockColumnExpr else_expr(int_node, int_column({-1, -1}));
    auto expr = make_if(&condition, &then_expr, &else_expr);

    Chunk chunk;
    chunk.append_column(varchar_column({"12", "abc"}), kStringSlot);

    auto result = evaluate(expr.get(), &chunk);
    ASSERT_TRUE(result.ok()) << result.status();
    ColumnPtr column = materialize(result.value(), 2);
    expect_int(column, 0, 12);
    expect_int(column, 1, -1);
}

// t4.sql #14: the THEN branch is selected on the malformed row and must raise.
TEST(SparkSelectiveEvalTest, ifRaisesWhenThenIsSelectedOnTheInvalidRow) {
    TExprNode bool_node = make_node(TYPE_BOOLEAN);
    TExprNode int_node = make_node(TYPE_INT);
    MockColumnExpr condition(bool_node, bool_column({true, false}));
    MockAnsiRaisingExpr then_expr(int_node, MockAnsiRaisingExpr::Kind::CAST_INT, kStringSlot);
    MockColumnExpr else_expr(int_node, int_column({-1, -1}));
    auto expr = make_if(&condition, &then_expr, &else_expr);

    Chunk chunk;
    chunk.append_column(varchar_column({"abc", "12"}), kStringSlot);

    expect_error(evaluate(expr.get(), &chunk), "CAST_INVALID_INPUT");
}

// The ELSE branch only runs where the condition is FALSE or NULL.
TEST(SparkSelectiveEvalTest, ifSkipsElseOnTrueCondition) {
    TExprNode bool_node = make_node(TYPE_BOOLEAN);
    TExprNode int_node = make_node(TYPE_INT);
    MockColumnExpr condition(bool_node, bool_column({true, false}));
    MockColumnExpr then_expr(int_node, int_column({7, 7}));
    MockAnsiRaisingExpr else_expr(int_node, MockAnsiRaisingExpr::Kind::CAST_INT, kStringSlot);
    auto expr = make_if(&condition, &then_expr, &else_expr);

    Chunk chunk;
    chunk.append_column(varchar_column({"abc", "12"}), kStringSlot);

    auto result = evaluate(expr.get(), &chunk);
    ASSERT_TRUE(result.ok()) << result.status();
    ColumnPtr column = materialize(result.value(), 2);
    expect_int(column, 0, 7);
    expect_int(column, 1, 12);
}

// A NULL condition goes to the ELSE branch (t4.sql #18 uses the same rule through `if(x = 0, null, ...)`).
TEST(SparkSelectiveEvalTest, ifNullConditionGoesToElse) {
    TExprNode bool_node = make_node(TYPE_BOOLEAN);
    TExprNode int_node = make_node(TYPE_INT);
    MockColumnExpr condition(bool_node, nullable_bool_column({std::nullopt, true}));
    MockColumnExpr then_expr(int_node, int_column({7, 7}));
    MockColumnExpr else_expr(int_node, int_column({3, 3}));
    auto expr = make_if(&condition, &then_expr, &else_expr);

    Chunk chunk;
    chunk.append_column(int_column({0, 0}), kIntSlot);
    auto result = evaluate(expr.get(), &chunk);
    ASSERT_TRUE(result.ok()) << result.status();
    ColumnPtr column = materialize(result.value(), 2);
    expect_int(column, 0, 3);
    expect_int(column, 1, 7);
}

// A NULL condition on a malformed row: the ELSE branch is selected and must raise.
TEST(SparkSelectiveEvalTest, ifNullConditionSelectsRaisingElse) {
    TExprNode bool_node = make_node(TYPE_BOOLEAN);
    TExprNode int_node = make_node(TYPE_INT);
    MockColumnExpr condition(bool_node, nullable_bool_column({std::nullopt, true}));
    MockColumnExpr then_expr(int_node, int_column({7, 7}));
    MockAnsiRaisingExpr else_expr(int_node, MockAnsiRaisingExpr::Kind::CAST_INT, kStringSlot);
    auto expr = make_if(&condition, &then_expr, &else_expr);

    Chunk chunk;
    chunk.append_column(varchar_column({"abc", "12"}), kStringSlot);

    expect_error(evaluate(expr.get(), &chunk), "CAST_INVALID_INPUT");
}

// A constant TRUE condition selects every row for THEN.
TEST(SparkSelectiveEvalTest, ifConstantTrueEvaluatesThenOnly) {
    TExprNode bool_node = make_node(TYPE_BOOLEAN);
    TExprNode int_node = make_node(TYPE_INT);
    MockConstVectorizedExpr<TYPE_BOOLEAN> condition(bool_node, true);
    MockAnsiRaisingExpr then_expr(int_node, MockAnsiRaisingExpr::Kind::CAST_INT, kStringSlot);
    MockColumnExpr else_expr(int_node, int_column({-1, -1}));
    auto expr = make_if(&condition, &then_expr, &else_expr);

    Chunk chunk;
    chunk.append_column(varchar_column({"12", "34"}), kStringSlot);

    auto result = evaluate(expr.get(), &chunk);
    ASSERT_TRUE(result.ok()) << result.status();
    ColumnPtr column = materialize(result.value(), 2);
    expect_int(column, 0, 12);
    expect_int(column, 1, 34);
}

// A constant FALSE condition must not run THEN at all.
TEST(SparkSelectiveEvalTest, ifConstantFalseSkipsThen) {
    TExprNode bool_node = make_node(TYPE_BOOLEAN);
    TExprNode int_node = make_node(TYPE_INT);
    MockConstVectorizedExpr<TYPE_BOOLEAN> condition(bool_node, false);
    MockAnsiRaisingExpr then_expr(int_node, MockAnsiRaisingExpr::Kind::CAST_INT, kStringSlot);
    MockColumnExpr else_expr(int_node, int_column({3, 4}));
    auto expr = make_if(&condition, &then_expr, &else_expr);

    Chunk chunk;
    chunk.append_column(varchar_column({"abc", "12"}), kStringSlot);

    auto result = evaluate(expr.get(), &chunk);
    ASSERT_TRUE(result.ok()) << result.status();
    ColumnPtr column = materialize(result.value(), 2);
    expect_int(column, 0, 3);
    expect_int(column, 1, 4);
}

// The result is nullable when one selected branch is nullable.
TEST(SparkSelectiveEvalTest, ifResultNullabilityFollowsTheBranches) {
    TExprNode bool_node = make_node(TYPE_BOOLEAN);
    TExprNode int_node = make_node(TYPE_INT);
    MockColumnExpr condition(bool_node, bool_column({true, false}));
    MockColumnExpr then_expr(int_node, nullable_int_column({std::nullopt, 5}));
    MockColumnExpr else_expr(int_node, int_column({7, 8}));

    {
        auto expr = make_if(&condition, &then_expr, &else_expr);
        Chunk chunk;
        chunk.append_column(int_column({0, 0}), kIntSlot);
        auto result = evaluate(expr.get(), &chunk);
        ASSERT_TRUE(result.ok()) << result.status();
        ColumnPtr column = materialize(result.value(), 2);
        expect_int(column, 0, std::nullopt);
        expect_int(column, 1, 8);
        EXPECT_TRUE(column->is_nullable());
    }
    {
        TExprNode int_node2 = make_node(TYPE_INT);
        MockColumnExpr then2(int_node2, int_column({1, 2}));
        auto expr = make_if(&condition, &then2, &else_expr);
        Chunk chunk;
        chunk.append_column(int_column({0, 0}), kIntSlot);
        auto result = evaluate(expr.get(), &chunk);
        ASSERT_TRUE(result.ok()) << result.status();
        ColumnPtr column = materialize(result.value(), 2);
        expect_int(column, 0, 1);
        expect_int(column, 1, 8);
        EXPECT_FALSE(column->is_nullable());
    }
}

// ---------------------------------------------------------------------------------------------------------
// IFNULL / NVL
// ---------------------------------------------------------------------------------------------------------

// t4.sql #8: `nvl(if(s = 'abc', 1, null), cast(s as int))` must not run the right side where the left is set.
TEST(SparkSelectiveEvalTest, ifNullSkipsRightWhereLeftIsNotNull) {
    TExprNode int_node = make_node(TYPE_INT);
    MockColumnExpr left(int_node, nullable_int_column({5, std::nullopt}));
    MockAnsiRaisingExpr right(int_node, MockAnsiRaisingExpr::Kind::CAST_INT, kStringSlot);
    auto expr = make_if_null(&left, &right);

    Chunk chunk;
    chunk.append_column(varchar_column({"abc", "12"}), kStringSlot);

    auto result = evaluate(expr.get(), &chunk);
    ASSERT_TRUE(result.ok()) << result.status();
    ColumnPtr column = materialize(result.value(), 2);
    expect_int(column, 0, 5);
    expect_int(column, 1, 12);
    EXPECT_TRUE(column->is_nullable());
}

// The right side is selected on the NULL row and must raise when it is invalid there.
TEST(SparkSelectiveEvalTest, ifNullRaisesWhenLeftIsNull) {
    TExprNode int_node = make_node(TYPE_INT);
    MockColumnExpr left(int_node, nullable_int_column({std::nullopt, 5}));
    MockAnsiRaisingExpr right(int_node, MockAnsiRaisingExpr::Kind::CAST_INT, kStringSlot);
    auto expr = make_if_null(&left, &right);

    Chunk chunk;
    chunk.append_column(varchar_column({"abc", "12"}), kStringSlot);

    expect_error(evaluate(expr.get(), &chunk), "CAST_INVALID_INPUT");
}

// No row is selected: the right side is not evaluated at all.
TEST(SparkSelectiveEvalTest, ifNullSkipsRightWhenLeftIsNeverNull) {
    TExprNode int_node = make_node(TYPE_INT);
    MockColumnExpr left(int_node, int_column({5, 6}));
    MockAnsiRaisingExpr right(int_node, MockAnsiRaisingExpr::Kind::CAST_INT, kStringSlot);
    auto expr = make_if_null(&left, &right);

    Chunk chunk;
    chunk.append_column(varchar_column({"abc", "abc"}), kStringSlot);

    auto result = evaluate(expr.get(), &chunk);
    ASSERT_TRUE(result.ok()) << result.status();
    ColumnPtr column = materialize(result.value(), 2);
    expect_int(column, 0, 5);
    expect_int(column, 1, 6);
    EXPECT_FALSE(column->is_nullable());
}

// Every row is selected.
TEST(SparkSelectiveEvalTest, ifNullEvaluatesRightOnEveryNullRow) {
    TExprNode int_node = make_node(TYPE_INT);
    MockColumnExpr left(int_node, nullable_int_column({std::nullopt, std::nullopt}));
    MockAnsiRaisingExpr right(int_node, MockAnsiRaisingExpr::Kind::CAST_INT, kStringSlot);
    auto expr = make_if_null(&left, &right);

    Chunk chunk;
    chunk.append_column(varchar_column({"abc", "12"}), kStringSlot);

    expect_error(evaluate(expr.get(), &chunk), "CAST_INVALID_INPUT");
}

// A constant non-NULL left side returns without evaluating the right side.
TEST(SparkSelectiveEvalTest, ifNullConstantLeftSkipsRight) {
    TExprNode int_node = make_node(TYPE_INT);
    MockConstVectorizedExpr<TYPE_INT> left(int_node, 7);
    MockAnsiRaisingExpr right(int_node, MockAnsiRaisingExpr::Kind::CAST_INT, kStringSlot);
    auto expr = make_if_null(&left, &right);

    Chunk chunk;
    chunk.append_column(varchar_column({"abc", "abc"}), kStringSlot);

    auto result = evaluate(expr.get(), &chunk);
    ASSERT_TRUE(result.ok()) << result.status();
    ColumnPtr column = materialize(result.value(), 2);
    expect_int(column, 0, 7);
    expect_int(column, 1, 7);
}

// A constant NULL left side selects every row.
TEST(SparkSelectiveEvalTest, ifNullConstantNullEvaluatesRightOnEveryRow) {
    TExprNode int_node = make_node(TYPE_INT);
    MockColumnExpr left(int_node, ColumnHelper::create_const_null_column(2));
    MockAnsiRaisingExpr right(int_node, MockAnsiRaisingExpr::Kind::CAST_INT, kStringSlot);
    auto expr = make_if_null(&left, &right);

    Chunk chunk;
    chunk.append_column(varchar_column({"abc", "12"}), kStringSlot);

    expect_error(evaluate(expr.get(), &chunk), "CAST_INVALID_INPUT");
}

// ---------------------------------------------------------------------------------------------------------
// COALESCE
// ---------------------------------------------------------------------------------------------------------

// t4.sql #7: `coalesce(if(s = 'abc', 1, null), cast(s as int))` must not run the second argument on 'abc'.
TEST(SparkSelectiveEvalTest, coalesceSkipsLaterArguments) {
    TExprNode int_node = make_node(TYPE_INT);
    MockColumnExpr first(int_node, nullable_int_column({5, std::nullopt}));
    MockAnsiRaisingExpr second(int_node, MockAnsiRaisingExpr::Kind::CAST_INT, kStringSlot);
    MockColumnExpr third(int_node, int_column({-1, -1}));
    auto expr = make_coalesce({&first, &second, &third});

    Chunk chunk;
    chunk.append_column(varchar_column({"abc", "12"}), kStringSlot);

    auto result = evaluate(expr.get(), &chunk);
    ASSERT_TRUE(result.ok()) << result.status();
    ColumnPtr column = materialize(result.value(), 2);
    expect_int(column, 0, 5);
    expect_int(column, 1, 12);
    EXPECT_TRUE(column->is_nullable());
}

// t4.sql #15: the first argument is always evaluated, so an invalid value there must raise.
TEST(SparkSelectiveEvalTest, coalesceRaisesWhenFirstArgumentIsSelected) {
    TExprNode int_node = make_node(TYPE_INT);
    MockAnsiRaisingExpr first(int_node, MockAnsiRaisingExpr::Kind::CAST_INT, kStringSlot);
    MockColumnExpr second(int_node, int_column({0, 0}));
    auto expr = make_coalesce({&first, &second});

    Chunk chunk;
    chunk.append_column(varchar_column({"abc", "12"}), kStringSlot);

    expect_error(evaluate(expr.get(), &chunk), "CAST_INVALID_INPUT");
}

// The later arguments form a chain: argument k runs only where every earlier argument is NULL.
TEST(SparkSelectiveEvalTest, coalesceEvaluatesArgumentOnlyOnRemainingRows) {
    TExprNode int_node = make_node(TYPE_INT);
    MockColumnExpr first(int_node, nullable_int_column({std::nullopt, 5}));
    MockColumnExpr second(int_node, nullable_int_column({std::nullopt, 9}));
    MockAnsiRaisingExpr third(int_node, MockAnsiRaisingExpr::Kind::DIVIDE, kIntSlot);
    auto expr = make_coalesce({&first, &second, &third});

    Chunk chunk;
    chunk.append_column(int_column({5, 0}), kIntSlot);

    auto result = evaluate(expr.get(), &chunk);
    ASSERT_TRUE(result.ok()) << result.status();
    ColumnPtr column = materialize(result.value(), 2);
    expect_int(column, 0, 2);
    expect_int(column, 1, 5);
}

// Every argument is NULL on every row: the last one is evaluated everywhere.
TEST(SparkSelectiveEvalTest, coalesceAllNullEvaluatesEveryArgument) {
    TExprNode int_node = make_node(TYPE_INT);
    MockColumnExpr first(int_node, nullable_int_column({std::nullopt, std::nullopt}));
    MockAnsiRaisingExpr second(int_node, MockAnsiRaisingExpr::Kind::DIVIDE, kIntSlot);
    auto expr = make_coalesce({&first, &second});

    Chunk chunk;
    chunk.append_column(int_column({0, 5}), kIntSlot);

    expect_error(evaluate(expr.get(), &chunk), "DIVIDE_BY_ZERO");
}

// A constant non-NULL first argument wins and the rest is not evaluated.
TEST(SparkSelectiveEvalTest, coalesceConstantFirstArgumentSkipsLaterArguments) {
    TExprNode int_node = make_node(TYPE_INT);
    MockConstVectorizedExpr<TYPE_INT> first(int_node, 7);
    MockAnsiRaisingExpr second(int_node, MockAnsiRaisingExpr::Kind::DIVIDE, kIntSlot);
    auto expr = make_coalesce({&first, &second});

    Chunk chunk;
    chunk.append_column(int_column({0, 0}), kIntSlot);

    auto result = evaluate(expr.get(), &chunk);
    ASSERT_TRUE(result.ok()) << result.status();
    ColumnPtr column = materialize(result.value(), 2);
    expect_int(column, 0, 7);
    expect_int(column, 1, 7);
    EXPECT_FALSE(column->is_nullable());
}

// ---------------------------------------------------------------------------------------------------------
// Searched CASE
// ---------------------------------------------------------------------------------------------------------

// t4.sql #4: `case when x = 0 then -1 when 10 div x > 1 then 1 else 0 end` evaluates the second WHEN
// only on the rows the first WHEN did not claim.
TEST(SparkSelectiveEvalTest, searchedCaseSkipsLaterWhenOnClaimedRows) {
    TExprNode bool_node = make_node(TYPE_BOOLEAN);
    TExprNode int_node = make_node(TYPE_INT);
    MockColumnExpr when0(bool_node, bool_column({true, false}));
    MockColumnExpr then0(int_node, int_column({-1, -1}));
    MockAnsiRaisingExpr when1(bool_node, MockAnsiRaisingExpr::Kind::DIVIDE_GT_ONE, kIntSlot);
    MockColumnExpr then1(int_node, int_column({1, 1}));
    MockColumnExpr else_expr(int_node, int_column({0, 0}));
    auto expr = make_searched_case({&when0, &when1}, {&then0, &then1}, &else_expr);

    Chunk chunk;
    chunk.append_column(int_column({0, 5}), kIntSlot);

    auto result = evaluate(expr.get(), &chunk);
    ASSERT_TRUE(result.ok()) << result.status();
    ColumnPtr column = materialize(result.value(), 2);
    expect_int(column, 0, -1);
    expect_int(column, 1, 1);
}

// t4.sql #12: a THEN branch is selected on the malformed row and must raise.
TEST(SparkSelectiveEvalTest, searchedCaseRaisesWhenThenIsSelected) {
    TExprNode bool_node = make_node(TYPE_BOOLEAN);
    TExprNode int_node = make_node(TYPE_INT);
    MockColumnExpr when0(bool_node, bool_column({true, false}));
    MockAnsiRaisingExpr then0(int_node, MockAnsiRaisingExpr::Kind::CAST_INT, kStringSlot);
    MockColumnExpr else_expr(int_node, int_column({-1, -1}));
    auto expr = make_searched_case({&when0}, {&then0}, &else_expr);

    Chunk chunk;
    chunk.append_column(varchar_column({"abc", "12"}), kStringSlot);

    expect_error(evaluate(expr.get(), &chunk), "CAST_INVALID_INPUT");
}

// t4.sql #11: the second WHEN itself is raising and is selected on the '12' row.
TEST(SparkSelectiveEvalTest, searchedCaseSkipsRaisingWhenOnClaimedRows) {
    TExprNode bool_node = make_node(TYPE_BOOLEAN);
    TExprNode int_node = make_node(TYPE_INT);
    MockColumnExpr when0(bool_node, bool_column({false, true}));
    MockColumnExpr then0(int_node, int_column({-1, -1}));
    MockAnsiRaisingExpr when1(bool_node, MockAnsiRaisingExpr::Kind::CAST_INT_GT_FIVE, kStringSlot);
    MockColumnExpr then1(int_node, int_column({1, 1}));
    MockColumnExpr else_expr(int_node, int_column({0, 0}));
    auto expr = make_searched_case({&when0, &when1}, {&then0, &then1}, &else_expr);

    Chunk chunk;
    chunk.append_column(varchar_column({"12", "abc"}), kStringSlot);

    auto result = evaluate(expr.get(), &chunk);
    ASSERT_TRUE(result.ok()) << result.status();
    ColumnPtr column = materialize(result.value(), 2);
    expect_int(column, 0, 1);
    expect_int(column, 1, -1);
}

// t4.sql #16: the row that falls into the raising WHEN must raise.
TEST(SparkSelectiveEvalTest, searchedCaseRaisesWhenRaisingWhenIsSelected) {
    TExprNode bool_node = make_node(TYPE_BOOLEAN);
    TExprNode int_node = make_node(TYPE_INT);
    MockColumnExpr when0(bool_node, nullable_bool_column({true, false, false}));
    MockColumnExpr then0(int_node, int_column({0, 0, 0}));
    MockAnsiRaisingExpr when1(bool_node, MockAnsiRaisingExpr::Kind::DIVIDE_GT_ONE, kIntSlot);
    MockColumnExpr then1(int_node, int_column({1, 1, 1}));
    MockColumnExpr else_expr(int_node, int_column({2, 2, 2}));
    auto expr = make_searched_case({&when0, &when1}, {&then0, &then1}, &else_expr);

    Chunk chunk;
    chunk.append_column(nullable_int_column({std::nullopt, 0, 5}), kIntSlot);

    expect_error(evaluate(expr.get(), &chunk), "DIVIDE_BY_ZERO");
}

// A NULL WHEN does not match; the next WHEN runs on that row.
TEST(SparkSelectiveEvalTest, searchedCaseNullWhenFallsThrough) {
    TExprNode bool_node = make_node(TYPE_BOOLEAN);
    TExprNode int_node = make_node(TYPE_INT);
    MockColumnExpr when0(bool_node, nullable_bool_column({std::nullopt, false}));
    MockColumnExpr then0(int_node, int_column({-1, -1}));
    MockConstVectorizedExpr<TYPE_BOOLEAN> when1(bool_node, true);
    MockColumnExpr then1(int_node, int_column({5, 5}));
    MockColumnExpr else_expr(int_node, int_column({0, 0}));
    auto expr = make_searched_case({&when0, &when1}, {&then0, &then1}, &else_expr);

    Chunk chunk;
    chunk.append_column(int_column({0, 0}), kIntSlot);
    auto result = evaluate(expr.get(), &chunk);
    ASSERT_TRUE(result.ok()) << result.status();
    ColumnPtr column = materialize(result.value(), 2);
    expect_int(column, 0, 5);
    expect_int(column, 1, 5);
}

// No WHEN matches: the ELSE is selected on every row and an unselected THEN is never evaluated.
TEST(SparkSelectiveEvalTest, searchedCaseNoWhenSelectedUsesElse) {
    TExprNode bool_node = make_node(TYPE_BOOLEAN);
    TExprNode int_node = make_node(TYPE_INT);
    MockConstVectorizedExpr<TYPE_BOOLEAN> when0(bool_node, false);
    MockAnsiRaisingExpr then0(int_node, MockAnsiRaisingExpr::Kind::DIVIDE, kIntSlot);
    MockColumnExpr else_expr(int_node, int_column({9, 9}));
    auto expr = make_searched_case({&when0}, {&then0}, &else_expr);

    Chunk chunk;
    chunk.append_column(int_column({0, 0}), kIntSlot);

    auto result = evaluate(expr.get(), &chunk);
    ASSERT_TRUE(result.ok()) << result.status();
    ColumnPtr column = materialize(result.value(), 2);
    expect_int(column, 0, 9);
    expect_int(column, 1, 9);
    EXPECT_FALSE(column->is_nullable());
}

// A constant TRUE WHEN claims every row: nothing after it is evaluated.
TEST(SparkSelectiveEvalTest, searchedCaseConstantTrueWhenSkipsLaterBranches) {
    TExprNode bool_node = make_node(TYPE_BOOLEAN);
    TExprNode int_node = make_node(TYPE_INT);
    MockConstVectorizedExpr<TYPE_BOOLEAN> when0(bool_node, true);
    MockColumnExpr then0(int_node, int_column({-1, -1}));
    MockAnsiRaisingExpr when1(bool_node, MockAnsiRaisingExpr::Kind::DIVIDE_GT_ONE, kIntSlot);
    MockColumnExpr then1(int_node, int_column({1, 1}));
    MockColumnExpr else_expr(int_node, int_column({0, 0}));
    auto expr = make_searched_case({&when0, &when1}, {&then0, &then1}, &else_expr);

    Chunk chunk;
    chunk.append_column(int_column({0, 5}), kIntSlot);

    auto result = evaluate(expr.get(), &chunk);
    ASSERT_TRUE(result.ok()) << result.status();
    ColumnPtr column = materialize(result.value(), 2);
    expect_int(column, 0, -1);
    expect_int(column, 1, -1);
}

// The result is nullable when a selected THEN is nullable.
TEST(SparkSelectiveEvalTest, searchedCaseResultNullability) {
    TExprNode bool_node = make_node(TYPE_BOOLEAN);
    TExprNode int_node = make_node(TYPE_INT);
    MockColumnExpr when0(bool_node, bool_column({true, false}));
    MockColumnExpr then0(int_node, nullable_int_column({std::nullopt, 5}));
    MockColumnExpr else_expr(int_node, int_column({7, 8}));
    auto expr = make_searched_case({&when0}, {&then0}, &else_expr);

    Chunk chunk;
    chunk.append_column(int_column({0, 0}), kIntSlot);
    auto result = evaluate(expr.get(), &chunk);
    ASSERT_TRUE(result.ok()) << result.status();
    ColumnPtr column = materialize(result.value(), 2);
    expect_int(column, 0, std::nullopt);
    expect_int(column, 1, 8);
    EXPECT_TRUE(column->is_nullable());
}

// ---------------------------------------------------------------------------------------------------------
// Simple CASE
// ---------------------------------------------------------------------------------------------------------

// t4.sql #13: `case s when 'abc' then -1 else cast(s as int) end` must not run the ELSE on the 'abc' row.
TEST(SparkSelectiveEvalTest, simpleCaseSkipsElseOnClaimedRows) {
    TExprNode varchar_node = make_node(TYPE_VARCHAR);
    TExprNode int_node = make_node(TYPE_INT);
    MockColumnExpr operand(varchar_node, varchar_column({"12", "abc"}));
    MockConstVectorizedExpr<TYPE_VARCHAR> when0(varchar_node, Slice("abc"));
    MockColumnExpr then0(int_node, int_column({-1, -1}));
    MockAnsiRaisingExpr else_expr(int_node, MockAnsiRaisingExpr::Kind::CAST_INT, kStringSlot);
    auto expr = make_simple_case(&operand, {&when0}, {&then0}, &else_expr);

    Chunk chunk;
    chunk.append_column(varchar_column({"12", "abc"}), kStringSlot);

    auto result = evaluate(expr.get(), &chunk);
    ASSERT_TRUE(result.ok()) << result.status();
    ColumnPtr column = materialize(result.value(), 2);
    expect_int(column, 0, 12);
    expect_int(column, 1, -1);
}

// The ELSE is selected on the malformed row and must raise.
TEST(SparkSelectiveEvalTest, simpleCaseRaisesWhenElseIsSelected) {
    TExprNode varchar_node = make_node(TYPE_VARCHAR);
    TExprNode int_node = make_node(TYPE_INT);
    MockColumnExpr operand(varchar_node, varchar_column({"12", "abc"}));
    MockConstVectorizedExpr<TYPE_VARCHAR> when0(varchar_node, Slice("12"));
    MockColumnExpr then0(int_node, int_column({-1, -1}));
    MockAnsiRaisingExpr else_expr(int_node, MockAnsiRaisingExpr::Kind::CAST_INT, kStringSlot);
    auto expr = make_simple_case(&operand, {&when0}, {&then0}, &else_expr);

    Chunk chunk;
    chunk.append_column(varchar_column({"12", "abc"}), kStringSlot);

    expect_error(evaluate(expr.get(), &chunk), "CAST_INVALID_INPUT");
}

// A NULL operand never matches a WHEN value; it falls to the ELSE.
//
// The WHEN is a real column, not a constant one: this test goes down the eager simple-CASE path, which takes
// its row count from the first WHEN column, and a constant column there is size 1 rather than num_rows.
TEST(SparkSelectiveEvalTest, simpleCaseNullOperandUsesElse) {
    TExprNode varchar_node = make_node(TYPE_VARCHAR);
    TExprNode int_node = make_node(TYPE_INT);
    MockColumnExpr operand(varchar_node, nullable_varchar_column({"12", std::nullopt}));
    MockColumnExpr when0(varchar_node, varchar_column({"12", "12"}));
    MockColumnExpr then0(int_node, int_column({1, 1}));
    MockColumnExpr else_expr(int_node, int_column({0, 0}));
    auto expr = make_simple_case(&operand, {&when0}, {&then0}, &else_expr);

    Chunk chunk;
    chunk.append_column(int_column({0, 0}), kIntSlot);
    auto result = evaluate(expr.get(), &chunk);
    ASSERT_TRUE(result.ok()) << result.status();
    ColumnPtr column = materialize(result.value(), 2);
    expect_int(column, 0, 1);
    expect_int(column, 1, 0);
}

// A constant operand claimed by the first WHEN: the raising ELSE is never evaluated.
TEST(SparkSelectiveEvalTest, simpleCaseConstantOperandClaimsEveryRow) {
    TExprNode varchar_node = make_node(TYPE_VARCHAR);
    TExprNode int_node = make_node(TYPE_INT);
    MockConstVectorizedExpr<TYPE_VARCHAR> operand(varchar_node, Slice("abc"));
    MockConstVectorizedExpr<TYPE_VARCHAR> when0(varchar_node, Slice("abc"));
    MockColumnExpr then0(int_node, int_column({-1, -1}));
    MockAnsiRaisingExpr else_expr(int_node, MockAnsiRaisingExpr::Kind::CAST_INT, kStringSlot);
    auto expr = make_simple_case(&operand, {&when0}, {&then0}, &else_expr);

    Chunk chunk;
    chunk.append_column(varchar_column({"12", "abc"}), kStringSlot);

    auto result = evaluate(expr.get(), &chunk);
    ASSERT_TRUE(result.ok()) << result.status();
    ColumnPtr column = materialize(result.value(), 2);
    expect_int(column, 0, -1);
    expect_int(column, 1, -1);
}

// No WHEN value matches: the ELSE is selected on every row and the unselected THEN is not evaluated.
TEST(SparkSelectiveEvalTest, simpleCaseNoMatchUsesElse) {
    TExprNode varchar_node = make_node(TYPE_VARCHAR);
    TExprNode int_node = make_node(TYPE_INT);
    MockColumnExpr operand(varchar_node, varchar_column({"12", "abc"}));
    MockConstVectorizedExpr<TYPE_VARCHAR> when0(varchar_node, Slice("zzz"));
    MockAnsiRaisingExpr then0(int_node, MockAnsiRaisingExpr::Kind::CAST_INT, kStringSlot);
    MockColumnExpr else_expr(int_node, int_column({0, 0}));
    auto expr = make_simple_case(&operand, {&when0}, {&then0}, &else_expr);

    Chunk chunk;
    chunk.append_column(varchar_column({"abc", "abc"}), kStringSlot);

    auto result = evaluate(expr.get(), &chunk);
    ASSERT_TRUE(result.ok()) << result.status();
    ColumnPtr column = materialize(result.value(), 2);
    expect_int(column, 0, 0);
    expect_int(column, 1, 0);
    EXPECT_FALSE(column->is_nullable());
}

// The result is nullable when the selected THEN is nullable.
//
// The WHEN is a real column for the same reason as above: the eager simple-CASE path uses the first WHEN
// column's size as the row count.
TEST(SparkSelectiveEvalTest, simpleCaseResultNullability) {
    TExprNode varchar_node = make_node(TYPE_VARCHAR);
    TExprNode int_node = make_node(TYPE_INT);
    MockColumnExpr operand(varchar_node, varchar_column({"12", "abc"}));
    MockColumnExpr when0(varchar_node, varchar_column({"12", "zzz"}));
    MockColumnExpr then0(int_node, nullable_int_column({std::nullopt, std::nullopt}));
    MockColumnExpr else_expr(int_node, int_column({7, 8}));
    auto expr = make_simple_case(&operand, {&when0}, {&then0}, &else_expr);

    Chunk chunk;
    chunk.append_column(int_column({0, 0}), kIntSlot);
    auto result = evaluate(expr.get(), &chunk);
    ASSERT_TRUE(result.ok()) << result.status();
    ColumnPtr column = materialize(result.value(), 2);
    expect_int(column, 0, std::nullopt);
    expect_int(column, 1, 8);
    EXPECT_TRUE(column->is_nullable());
}

// ---------------------------------------------------------------------------------------------------------
// Slot-free raising branches (notes N6)
//
// `1 / 0` in the Spark dialect reads no slot, so the row-selective evaluation cannot compact the chunk for
// it. It still has to stay unevaluated when no row selects it: `case when x = 0 then 1/0 else 1 end` over
// x = 5 returns 1.0 and must not raise. Spark 3.5.2 and 4.2.0 agree; `ansi_short_circuit` ansi_sc_23..26
// pin the same shapes.
// ---------------------------------------------------------------------------------------------------------

// ansi_sc_23: no row selects the THEN, so the slot-free `1 / 0` is never evaluated.
TEST(SparkSelectiveEvalTest, searchedCaseSlotFreeRaisingThenIsNotEvaluatedOnUnselectedRows) {
    TExprNode bool_node = make_node(TYPE_BOOLEAN);
    TExprNode double_node = make_node(TYPE_DOUBLE);
    MockColumnExpr when0(bool_node, bool_column({false}));
    int32_t evaluations = 0;
    MockConstantRaisingExpr then0(double_node, &evaluations);
    MockConstVectorizedExpr<TYPE_DOUBLE> else_expr(double_node, 1.0);
    auto expr = make_searched_case_as(TYPE_DOUBLE, {&when0}, {&then0}, &else_expr);

    Chunk chunk;
    chunk.append_column(int_column({5}), kIntSlot);

    auto result = evaluate(expr.get(), &chunk);
    ASSERT_TRUE(result.ok()) << result.status();
    ColumnPtr column = materialize(result.value(), 1);
    expect_double(column, 0, 1.0);
    EXPECT_EQ(0, evaluations);
}

// ansi_sc_24: the row with x = 0 selects the THEN, so the slot-free `1 / 0` raises.
TEST(SparkSelectiveEvalTest, searchedCaseSlotFreeRaisingThenRaisesWhenSelected) {
    TExprNode bool_node = make_node(TYPE_BOOLEAN);
    TExprNode double_node = make_node(TYPE_DOUBLE);
    MockColumnExpr when0(bool_node, bool_column({true, false}));
    int32_t evaluations = 0;
    MockConstantRaisingExpr then0(double_node, &evaluations);
    MockConstVectorizedExpr<TYPE_DOUBLE> else_expr(double_node, 1.0);
    auto expr = make_searched_case_as(TYPE_DOUBLE, {&when0}, {&then0}, &else_expr);

    Chunk chunk;
    chunk.append_column(int_column({0, 5}), kIntSlot);

    expect_error(evaluate(expr.get(), &chunk), "DIVIDE_BY_ZERO");
}

// ansi_sc_25: the condition is false on the only row, so the slot-free THEN is not evaluated.
TEST(SparkSelectiveEvalTest, ifSlotFreeRaisingThenIsNotEvaluatedWhenNoRowSelectsIt) {
    TExprNode bool_node = make_node(TYPE_BOOLEAN);
    TExprNode double_node = make_node(TYPE_DOUBLE);
    MockColumnExpr condition(bool_node, bool_column({false}));
    int32_t evaluations = 0;
    MockConstantRaisingExpr then_expr(double_node, &evaluations);
    MockConstVectorizedExpr<TYPE_DOUBLE> else_expr(double_node, 1.0);
    auto expr = make_if_as(TYPE_DOUBLE, &condition, &then_expr, &else_expr);

    Chunk chunk;
    chunk.append_column(int_column({5}), kIntSlot);

    auto result = evaluate(expr.get(), &chunk);
    ASSERT_TRUE(result.ok()) << result.status();
    ColumnPtr column = materialize(result.value(), 1);
    expect_double(column, 0, 1.0);
    EXPECT_EQ(0, evaluations);
}

// ansi_sc_26: the left side is TRUE on the only row, so the slot-free right side is not evaluated.
TEST(SparkSelectiveEvalTest, orSkipsSlotFreeRaisingRightWhereLeftIsTrue) {
    TExprNode bool_node = make_node(TYPE_BOOLEAN);
    MockColumnExpr left(bool_node, bool_column({true}));
    int32_t evaluations = 0;
    MockConstantRaisingExpr right(bool_node, &evaluations);
    auto expr = make_or(&left, &right);

    Chunk chunk;
    chunk.append_column(int_column({5}), kIntSlot);

    auto result = evaluate(expr.get(), &chunk);
    ASSERT_TRUE(result.ok()) << result.status();
    ColumnPtr column = materialize(result.value(), 1);
    expect_bool(column, 0, true);
    EXPECT_EQ(0, evaluations);
}

// The helper invariant behind the tests above: an empty selection never evaluates the branch, even a
// slot-free one that would raise, and it still returns a typed empty column instead of falling back.
TEST(SparkSelectiveEvalTest, evaluateOnRowsWithEmptySelectionNeverEvaluatesTheBranch) {
    TExprNode double_node = make_node(TYPE_DOUBLE);
    int32_t evaluations = 0;
    MockConstantRaisingExpr raising(double_node, &evaluations);

    Chunk chunk;
    chunk.append_column(int_column({0}), kIntSlot);

    auto empty = evaluate_on_rows(nullptr, &raising, &chunk, {});
    ASSERT_TRUE(empty.ok()) << empty.status();
    ASSERT_TRUE(empty.value() != nullptr);
    EXPECT_FALSE(empty.value()->is_constant());
    EXPECT_FALSE(empty.value()->is_nullable());
    EXPECT_EQ(0, empty.value()->size());
    EXPECT_EQ(0, evaluations);
}

// ---------------------------------------------------------------------------------------------------------
// Contract constants
// ---------------------------------------------------------------------------------------------------------

// The eval_mode and always-raising lists are disjoint and their union is the sorted FE-facing list.
TEST(SparkSelectiveEvalTest, raisingFunctionListsAreConsistent) {
    for (const auto& name : kSparkEvalModeRaisingFunctions) {
        EXPECT_FALSE(spark_function_always_raises(name)) << name;
        EXPECT_TRUE(spark_function_raises_in_eval_mode(name)) << name;
    }
    for (const auto& name : kSparkAlwaysRaisingFunctions) {
        EXPECT_FALSE(spark_function_raises_in_eval_mode(name)) << name;
        EXPECT_TRUE(spark_function_always_raises(name)) << name;
    }
    EXPECT_TRUE(std::is_sorted(kSparkRaisingFunctions.begin(), kSparkRaisingFunctions.end()));
    EXPECT_EQ(kSparkEvalModeRaisingFunctions.size() + kSparkAlwaysRaisingFunctions.size(),
              kSparkRaisingFunctions.size());
}

// ---------------------------------------------------------------------------------------------------------
// Eager first, lazy only when the eager attempt reports a row error (phase 2 batch 4, N26 item 5)
// ---------------------------------------------------------------------------------------------------------

// The eager attempt runs on the whole chunk first: `x <> 0 and 10 div x > 1` over x = {0, 5} raises on row 0,
// the dispatcher falls back to the row-selective path, and only the selected row 1 is evaluated, so the result
// is the same as before while the common case no longer pays for the compaction.
//
// Red/green in one binary: with SPARK_TEST_OLD_LAZY_ONLY set, the dispatcher behaves like the previous
// always-lazy implementation, `eager_evaluation_count` stays 0 and the first assertion fails.
TEST(SparkSelectiveEvalTest, conditionalAttemptsTheEagerPathBeforeTheSelectedRows) {
    TExprNode bool_node = make_node(TYPE_BOOLEAN);
    TExprNode int_node = make_node(TYPE_INT);

    // Green: the eager path is attempted once and the lazy path serves the fallback.
    spark_conditional_disable_eager_for_test() = ::getenv("SPARK_TEST_OLD_LAZY_ONLY") != nullptr;
    spark_conditional_eager_evaluation_count() = 0;
    spark_conditional_lazy_fallback_count() = 0;
    {
        MockColumnExpr left(bool_node, bool_column({false, true}));
        MockAnsiRaisingExpr right(int_node, MockAnsiRaisingExpr::Kind::DIVIDE_GT_ONE, kIntSlot);
        auto expr = make_and(&left, &right);

        Chunk chunk;
        chunk.append_column(int_column({0, 5}), kIntSlot);

        auto result = evaluate(expr.get(), &chunk);
        ASSERT_TRUE(result.ok()) << result.status();
        ColumnPtr column = materialize(result.value(), 2);
        expect_bool(column, 0, false);
        expect_bool(column, 1, true);
    }
    EXPECT_EQ(1, spark_conditional_eager_evaluation_count());
    EXPECT_EQ(1, spark_conditional_lazy_fallback_count());
    spark_conditional_disable_eager_for_test() = false;

    // The previous always-lazy strategy computes the same value; only the counters differ, which is why the
    // assertions above are the evidence that the eager path is gone if it is reverted.
    spark_conditional_eager_evaluation_count() = 0;
    spark_conditional_lazy_fallback_count() = 0;
    spark_conditional_disable_eager_for_test() = true;
    {
        MockColumnExpr left(bool_node, bool_column({false, true}));
        MockAnsiRaisingExpr right(int_node, MockAnsiRaisingExpr::Kind::DIVIDE_GT_ONE, kIntSlot);
        auto expr = make_and(&left, &right);

        Chunk chunk;
        chunk.append_column(int_column({0, 5}), kIntSlot);

        auto result = evaluate(expr.get(), &chunk);
        ASSERT_TRUE(result.ok()) << result.status();
        ColumnPtr column = materialize(result.value(), 2);
        expect_bool(column, 0, false);
        expect_bool(column, 1, true);
    }
    EXPECT_EQ(0, spark_conditional_eager_evaluation_count());
    EXPECT_EQ(0, spark_conditional_lazy_fallback_count());
    spark_conditional_disable_eager_for_test() = false;
}

// The common case: nothing raises, so the eager attempt is kept and the lazy path never runs. This is what
// restores the cost of an error-free chunk to the pre-T4 one.
TEST(SparkSelectiveEvalTest, errorFreeChunkNeverRunsTheLazyPath) {
    TExprNode bool_node = make_node(TYPE_BOOLEAN);
    TExprNode int_node = make_node(TYPE_INT);
    MockColumnExpr left(bool_node, bool_column({false, true}));
    MockAnsiRaisingExpr right(int_node, MockAnsiRaisingExpr::Kind::DIVIDE_GT_ONE, kIntSlot);
    auto expr = make_and(&left, &right);

    Chunk chunk;
    chunk.append_column(int_column({5, 5}), kIntSlot);

    spark_conditional_disable_eager_for_test() = false;
    spark_conditional_eager_evaluation_count() = 0;
    spark_conditional_lazy_fallback_count() = 0;

    auto result = evaluate(expr.get(), &chunk);
    ASSERT_TRUE(result.ok()) << result.status();
    ColumnPtr column = materialize(result.value(), 2);
    expect_bool(column, 0, false);
    expect_bool(column, 1, true);
    EXPECT_EQ(1, spark_conditional_eager_evaluation_count());
    EXPECT_EQ(0, spark_conditional_lazy_fallback_count());
}

// A row the operator selects is responsible for the error: the lazy fallback raises it again, so the query
// fails exactly as before the eager attempt existed.
TEST(SparkSelectiveEvalTest, conditionalReportsTheErrorOfASelectedRowAfterTheFallback) {
    TExprNode bool_node = make_node(TYPE_BOOLEAN);
    TExprNode int_node = make_node(TYPE_INT);
    MockColumnExpr left(bool_node, bool_column({true, false}));
    MockAnsiRaisingExpr right(int_node, MockAnsiRaisingExpr::Kind::DIVIDE_GT_ONE, kIntSlot);
    auto expr = make_and(&left, &right);

    Chunk chunk;
    chunk.append_column(int_column({0, 5}), kIntSlot);

    spark_conditional_disable_eager_for_test() = false;
    spark_conditional_eager_evaluation_count() = 0;
    spark_conditional_lazy_fallback_count() = 0;

    expect_error(evaluate(expr.get(), &chunk), "DIVIDE_BY_ZERO");
    EXPECT_EQ(1, spark_conditional_eager_evaluation_count());
    EXPECT_EQ(1, spark_conditional_lazy_fallback_count());
}

// Two evaluations of a nondeterministic branch would draw different values, so the operator never attempts it
// eagerly, whether the name or the frontend flag reports it. The branch is not selected either way, so it must
// not run at all.
TEST(SparkSelectiveEvalTest, nondeterministicRaisingBranchIsNeverAttemptedEagerly) {
    for (bool frontend_flag : {false, true}) {
        SCOPED_TRACE(::testing::Message() << "frontend_flag " << frontend_flag);
        TExprNode bool_node = make_node(TYPE_BOOLEAN);
        TExprNode double_node = make_node(TYPE_DOUBLE);
        MockColumnExpr condition(bool_node, bool_column({false}));
        MockNondeterministicRaisingExpr then_expr(double_node, frontend_flag);
        MockConstVectorizedExpr<TYPE_DOUBLE> else_expr(double_node, 1.0);
        auto expr = make_if_as(TYPE_DOUBLE, &condition, &then_expr, &else_expr);
        ASSERT_TRUE(expr->subtree_is_nondeterministic());

        Chunk chunk;
        chunk.append_column(int_column({5}), kIntSlot);

        spark_conditional_disable_eager_for_test() = false;
        spark_conditional_eager_evaluation_count() = 0;
        spark_conditional_lazy_fallback_count() = 0;

        auto result = evaluate(expr.get(), &chunk);
        ASSERT_TRUE(result.ok()) << result.status();
        expect_double(materialize(result.value(), 1), 0, 1.0);
        EXPECT_EQ(0, then_expr.evaluations());
        EXPECT_EQ(0, spark_conditional_eager_evaluation_count());
        EXPECT_EQ(0, spark_conditional_lazy_fallback_count());
    }
}

// The BE-side list mirrors FunctionSet.nonDeterministicFunctions in the frontend; a name that is not there
// (abs) must not disable the eager path.
TEST(SparkSelectiveEvalTest, nondeterministicFunctionListMatchesTheFrontend) {
    for (const char* name : {"query_id", "rand", "random", "sleep", "uuid", "uuid_numeric", "uuid_v7",
                             "uuid_v7_numeric"}) {
        EXPECT_TRUE(spark_function_is_nondeterministic(name)) << name;
    }
    EXPECT_FALSE(spark_function_is_nondeterministic("abs"));
    EXPECT_FALSE(spark_function_is_nondeterministic(""));
    EXPECT_FALSE(spark_function_is_nondeterministic("RAND"));

    // A deterministic subtree reports false, so the eager path stays available for it.
    TExprNode bool_node = make_node(TYPE_BOOLEAN);
    TExprNode int_node = make_node(TYPE_INT);
    MockColumnExpr condition(bool_node, bool_column({true}));
    MockAnsiRaisingExpr then_expr(int_node, MockAnsiRaisingExpr::Kind::DIVIDE, kIntSlot);
    MockConstVectorizedExpr<TYPE_INT> else_expr(int_node, 1);
    auto expr = make_if(&condition, &then_expr, &else_expr);
    EXPECT_FALSE(expr->subtree_is_nondeterministic());
}

// An error that is not a row-level Spark error is a genuine failure: it is returned unchanged instead of
// being retried on the selected rows (where the branch would not run and the error would disappear).
TEST(SparkSelectiveEvalTest, genuineErrorIsNotRetriedOnTheSelectedRows) {
    TExprNode bool_node = make_node(TYPE_BOOLEAN);
    TExprNode int_node = make_node(TYPE_INT);
    MockColumnExpr condition(bool_node, bool_column({false}));
    MockInternalErrorExpr then_expr(int_node);
    MockConstVectorizedExpr<TYPE_INT> else_expr(int_node, 1);
    auto expr = make_if(&condition, &then_expr, &else_expr);

    Chunk chunk;
    chunk.append_column(int_column({5}), kIntSlot);

    spark_conditional_disable_eager_for_test() = false;
    spark_conditional_eager_evaluation_count() = 0;
    spark_conditional_lazy_fallback_count() = 0;

    auto result = evaluate(expr.get(), &chunk);
    ASSERT_FALSE(result.ok());
    EXPECT_EQ(0u, std::string(result.status().message()).find("mock internal error"));
    EXPECT_EQ(1, then_expr.evaluations());
    EXPECT_EQ(1, spark_conditional_eager_evaluation_count());
    EXPECT_EQ(0, spark_conditional_lazy_fallback_count());
}

// raise_error() and some casts report a row error by throwing RuntimeException; the dispatcher treats it like
// a row error Status and lets the lazy path decide.
TEST(SparkSelectiveEvalTest, runtimeExceptionFallsBackToTheSelectedRows) {
    TExprNode bool_node = make_node(TYPE_BOOLEAN);
    TExprNode int_node = make_node(TYPE_INT);

    // No row selects the throwing branch: the fallback returns the ELSE value.
    {
        MockColumnExpr condition(bool_node, bool_column({false}));
        MockThrowingRaisingExpr then_expr(int_node);
        MockConstVectorizedExpr<TYPE_INT> else_expr(int_node, 1);
        auto expr = make_if(&condition, &then_expr, &else_expr);

        Chunk chunk;
        chunk.append_column(int_column({5}), kIntSlot);

        spark_conditional_disable_eager_for_test() = false;
        spark_conditional_lazy_fallback_count() = 0;

        auto result = evaluate(expr.get(), &chunk);
        ASSERT_TRUE(result.ok()) << result.status();
        expect_int(materialize(result.value(), 1), 0, 1);
        EXPECT_EQ(1, then_expr.evaluations());
        EXPECT_EQ(1, spark_conditional_lazy_fallback_count());
    }

    // A selected row throws: the lazy path raises and the exception escapes the expression.
    {
        MockColumnExpr condition(bool_node, bool_column({true}));
        MockThrowingRaisingExpr then_expr(int_node);
        MockConstVectorizedExpr<TYPE_INT> else_expr(int_node, 1);
        auto expr = make_if(&condition, &then_expr, &else_expr);

        Chunk chunk;
        chunk.append_column(int_column({5}), kIntSlot);

        EXPECT_THROW(
                {
                    StatusOr<ColumnPtr> thrown = evaluate(expr.get(), &chunk);
                    (void)thrown;
                },
                RuntimeException);
    }
}

// The classifier behind the fallback decision: only a Status that spark_error() builds counts as a row error.
TEST(SparkSelectiveEvalTest, rowErrorClassifierAcceptsOnlyClassifiedSparkErrors) {
    EXPECT_TRUE(spark_status_is_row_error(spark_error("DIVIDE_BY_ZERO", "Division by zero.")));
    EXPECT_TRUE(spark_status_is_row_error(spark_error("CAST_INVALID_INPUT", "x")));
    EXPECT_FALSE(spark_status_is_row_error(Status::OK()));
    EXPECT_FALSE(spark_status_is_row_error(Status::InternalError("[DIVIDE_BY_ZERO] Division by zero.")));
    EXPECT_FALSE(spark_status_is_row_error(Status::InvalidArgument("no class prefix")));
    EXPECT_FALSE(spark_status_is_row_error(Status::InvalidArgument("[] empty class")));
    EXPECT_FALSE(spark_status_is_row_error(Status::InvalidArgument("[DIVIDE_BY_ZERO]")));
}

// While a speculative attempt runs, set_error() must not latch an error on the context (nor on the
// RuntimeState): the guard records it, and the caller either discards the records or replays them.
TEST(SparkSelectiveEvalTest, functionContextErrorSuppressionRecordsAndReplays) {
    auto ctx = std::unique_ptr<FunctionContext>(FunctionContext::create_test_context());

    // Discarded attempt: nothing is latched.
    {
        FunctionContextErrorSuppression suppression;
        ctx->set_error("speculative");
        EXPECT_FALSE(ctx->has_error());
        auto recorded = suppression.finish();
        ASSERT_EQ(1, recorded.size());
        EXPECT_EQ(ctx.get(), recorded[0].context);
        EXPECT_EQ("speculative", recorded[0].message);
        EXPECT_TRUE(recorded[0].is_udf);
    }
    EXPECT_FALSE(ctx->has_error());

    // Kept result: once the guard is finished (depth back to 0), the replay latches the error again, exactly
    // as the original set_error() would have.
    {
        FunctionContextErrorSuppression suppression;
        ctx->set_error("kept", false);
        auto recorded = suppression.finish();
        replay_suppressed_function_context_errors(recorded);
    }
    EXPECT_TRUE(ctx->has_error());
    EXPECT_STREQ("kept", ctx->error_msg());
}

// A branch that reports its error only through the FunctionContext (a UDF that calls set_error and still
// returns a column) is indistinguishable from an error on a row the operator does not select, so a successful
// eager attempt that recorded one is not kept: the chunk is recomputed lazily, which latches the error only if
// a selected row raises it. Without a record the eager result is kept and the lazy path never runs.
TEST(SparkSelectiveEvalTest, latchOnlyErrorDuringTheEagerAttemptFallsBack) {
    TExprNode int_node = make_node(TYPE_INT);
    MockConstVectorizedExpr<TYPE_INT> node(int_node, 0);
    auto ctx = std::unique_ptr<FunctionContext>(FunctionContext::create_test_context());

    spark_conditional_disable_eager_for_test() = false;
    spark_conditional_eager_evaluation_count() = 0;
    spark_conditional_lazy_fallback_count() = 0;

    bool lazy_ran = false;
    auto result = evaluate_eager_or_lazy(
            &node, true,
            [&]() -> StatusOr<ColumnPtr> {
                ctx->set_error("[DIVIDE_BY_ZERO] Division by zero.", false);
                return ColumnHelper::create_const_column<TYPE_INT>(7, 1);
            },
            [&]() -> StatusOr<ColumnPtr> {
                lazy_ran = true;
                return ColumnHelper::create_const_column<TYPE_INT>(8, 1);
            });
    ASSERT_TRUE(result.ok()) << result.status();
    EXPECT_TRUE(lazy_ran);
    EXPECT_FALSE(ctx->has_error());
    EXPECT_EQ(1, spark_conditional_eager_evaluation_count());
    EXPECT_EQ(1, spark_conditional_lazy_fallback_count());
}

// ---------------------------------------------------------------------------------------------------------
// Audit of batch 3+4 (drafts-p2/audit-b3-fable.md)
// ---------------------------------------------------------------------------------------------------------

namespace {

// A BOOLEAN branch computed from the INT slot, so it follows the rows of a compacted chunk (MockColumnExpr
// always returns its fixed column, which is not usable under a nested selection). `x <> 0` or constant TRUE.
class MockSlotPredicateExpr final : public Expr {
public:
    MockSlotPredicateExpr(const TExprNode& node, bool not_zero) : Expr(node), _not_zero(not_zero) {
        _is_nullable = false;
    }

    StatusOr<ColumnPtr> evaluate_checked(ExprContext*, Chunk* chunk) override {
        const ColumnPtr& input = chunk->get_column_by_slot_id(kIntSlot);
        const auto* ints = down_cast<const Int32Column*>(ColumnHelper::get_data_column(input.get()));
        const size_t num_rows = chunk->num_rows();
        auto result = BooleanColumn::create();
        result->reserve(num_rows);
        for (size_t row = 0; row < num_rows; ++row) {
            result->append(static_cast<uint8_t>(!_not_zero || ints->get_data()[row] != 0));
        }
        return result;
    }

    Expr* clone(ObjectPool* pool) const override { return pool->add(new MockSlotPredicateExpr(*this)); }

    bool is_constant() const override { return false; }

    int get_slot_ids(std::vector<SlotId>* slot_ids) const override {
        slot_ids->push_back(kIntSlot);
        return 1;
    }

private:
    bool _not_zero;
};

// `10 div x > 1` over the INT slot: raises DIVIDE_BY_ZERO on x = 0 and counts how often it was evaluated.
class MockCountingRaisingExpr final : public Expr {
public:
    explicit MockCountingRaisingExpr(const TExprNode& node) : Expr(node) { _is_nullable = false; }

    StatusOr<ColumnPtr> evaluate_checked(ExprContext*, Chunk* chunk) override {
        ++_evaluations;
        const ColumnPtr& input = chunk->get_column_by_slot_id(kIntSlot);
        const auto* ints = down_cast<const Int32Column*>(ColumnHelper::get_data_column(input.get()));
        const size_t num_rows = chunk->num_rows();
        auto result = BooleanColumn::create();
        result->reserve(num_rows);
        for (size_t row = 0; row < num_rows; ++row) {
            const int32_t value = ints->get_data()[row];
            if (value == 0) {
                return spark_error("DIVIDE_BY_ZERO", "Division by zero.");
            }
            result->append(static_cast<uint8_t>(10 / value > 1));
        }
        return result;
    }

    Expr* clone(ObjectPool* pool) const override { return pool->add(new MockCountingRaisingExpr(*this)); }

    bool is_constant() const override { return false; }

    bool may_raise_error() const override { return true; }

    int get_slot_ids(std::vector<SlotId>* slot_ids) const override {
        slot_ids->push_back(kIntSlot);
        return 1;
    }

    int32_t evaluations() const { return _evaluations; }

private:
    int32_t _evaluations = 0;
};

// Returns the slot column of the chunk it is given, unchanged (constant or not).
class MockSlotEchoExpr final : public Expr {
public:
    explicit MockSlotEchoExpr(const TExprNode& node) : Expr(node) { _is_nullable = false; }

    StatusOr<ColumnPtr> evaluate_checked(ExprContext*, Chunk* chunk) override {
        return chunk->get_column_by_slot_id(kIntSlot);
    }

    Expr* clone(ObjectPool* pool) const override { return pool->add(new MockSlotEchoExpr(*this)); }

    bool is_constant() const override { return false; }

    int get_slot_ids(std::vector<SlotId>* slot_ids) const override {
        slot_ids->push_back(kIntSlot);
        return 1;
    }
};

// A function call node that keeps the default Expr::may_raise_error(), so the name / eval_mode rule of
// Expr::compute_may_raise_error() is what the test observes.
class MockPlainFunctionExpr final : public Expr {
public:
    explicit MockPlainFunctionExpr(const TExprNode& node) : Expr(node) {}

    StatusOr<ColumnPtr> evaluate_checked(ExprContext*, Chunk*) override { return ColumnPtr(nullptr); }

    Expr* clone(ObjectPool* pool) const override { return pool->add(new MockPlainFunctionExpr(*this)); }
};

TExprNode make_function_node(LogicalType type, const std::string& function_name) {
    TExprNode node = make_node(type);
    node.fn.name.function_name = function_name;
    node.__isset.fn = true;
    return node;
}

std::unique_ptr<Expr> make_array_element(bool check_is_out_of_bounds, int8_t spark_array_access) {
    TExprNode node = make_node(TYPE_INT);
    node.node_type = TExprNodeType::ARRAY_ELEMENT_EXPR;
    if (check_is_out_of_bounds) {
        node.__set_check_is_out_of_bounds(true);
    }
    if (spark_array_access != 0) {
        node.__set_spark_array_access(spark_array_access);
    }
    return std::unique_ptr<Expr>(ArrayElementExprFactory::from_thrift(node));
}

} // namespace

// F-1. Nested conditionals: `x <> 0 and (true and (true and 10 div x > 1))` over x = {0, 5}. Only the outermost
// operator retries: its eager attempt evaluates the innermost branch once (it raises on row 0), and its lazy
// path evaluates it once more on the selected row.
//
// Red before the fix: every nesting level ran its own eager attempt and its own fallback inside the attempt of
// the level above, so the innermost branch was evaluated 5 times for this chunk (2^depth in general).
TEST(SparkSelectiveEvalTest, nestedConditionalsRetryOnlyAtTheOutermostOperator) {
    TExprNode bool_node = make_node(TYPE_BOOLEAN);
    MockSlotPredicateExpr outer_left(bool_node, true);
    MockSlotPredicateExpr middle_left(bool_node, false);
    MockSlotPredicateExpr inner_left(bool_node, false);
    MockCountingRaisingExpr raising(bool_node);
    auto inner = make_and(&inner_left, &raising);
    auto middle = make_and(&middle_left, inner.get());
    auto outer = make_and(&outer_left, middle.get());

    Chunk chunk;
    chunk.append_column(int_column({0, 5}), kIntSlot);

    spark_conditional_disable_eager_for_test() = false;
    auto result = evaluate(outer.get(), &chunk);
    ASSERT_TRUE(result.ok()) << result.status();
    ColumnPtr column = materialize(result.value(), 2);
    expect_bool(column, 0, false);
    expect_bool(column, 1, true);
    EXPECT_EQ(2, raising.evaluations());
    EXPECT_EQ(0, spark_error_suppression_depth);

    // A selected invalid row still raises through every level: the left side is TRUE on row 0 now.
    MockSlotPredicateExpr always_true(bool_node, false);
    MockCountingRaisingExpr raising_selected(bool_node);
    auto inner_selected = make_and(&inner_left, &raising_selected);
    auto middle_selected = make_and(&middle_left, inner_selected.get());
    auto outer_selected = make_and(&always_true, middle_selected.get());
    expect_error(evaluate(outer_selected.get(), &chunk), "DIVIDE_BY_ZERO");
    EXPECT_EQ(0, spark_error_suppression_depth);
}

// F-2. A constant slot of the chunk is compacted as a constant, and the caller's column is left alone.
//
// Red before the fix: evaluate_on_rows() ran the chunk's ConstColumn through
// ColumnHelper::unpack_and_duplicate_const_column(), which resizes the data column of the ConstColumn it is
// given, so the chunk's own constant ended up with a 4-row data column (and the compact column was not a
// constant any more).
TEST(SparkSelectiveEvalTest, evaluateOnRowsKeepsAConstantSlotOfTheChunkUntouched) {
    TExprNode int_node = make_node(TYPE_INT);
    MockSlotEchoExpr echo(int_node);

    Chunk chunk;
    chunk.append_column(ColumnHelper::create_const_column<TYPE_INT>(7, 4), kIntSlot);
    ASSERT_EQ(4, chunk.num_rows());

    auto result = evaluate_on_rows(nullptr, &echo, &chunk, {1, 3});
    ASSERT_TRUE(result.ok()) << result.status();
    ASSERT_TRUE(result.value() != nullptr);
    EXPECT_EQ(2, result.value()->size());
    EXPECT_TRUE(result.value()->is_constant());
    ColumnPtr compact = materialize(result.value(), 2);
    expect_int(compact, 0, 7);
    expect_int(compact, 1, 7);

    const ColumnPtr& slot = chunk.get_column_by_slot_id(kIntSlot);
    ASSERT_TRUE(slot->is_constant());
    EXPECT_EQ(4, slot->size());
    EXPECT_EQ(1, down_cast<const ConstColumn*>(slot.get())->data_column()->size());
}

// F-3. scatter_into() with a constant compact column writes the constant into every selected row.
//
// Red before the fix: the bare one-row data column of the constant was handed to update_rows(), which updates
// one row per source row, so only rows[0] was written (row 3 kept 13).
TEST(SparkSelectiveEvalTest, scatterIntoMaterializesAConstantCompactColumn) {
    auto dst = Int32Column::create();
    for (int32_t value : {10, 11, 12, 13}) {
        dst->append(value);
    }
    ColumnPtr compact = ColumnHelper::create_const_column<TYPE_INT>(7, 2);
    const std::vector<uint32_t> rows = {1, 3};
    scatter_into(dst.get(), *compact, rows);
    EXPECT_EQ(10, dst->get_data()[0]);
    EXPECT_EQ(7, dst->get_data()[1]);
    EXPECT_EQ(12, dst->get_data()[2]);
    EXPECT_EQ(7, dst->get_data()[3]);
    // the compact constant itself is not unpacked in place
    EXPECT_EQ(1, down_cast<const ConstColumn*>(compact.get())->data_column()->size());

    // an empty selection is a no-op
    scatter_into(dst.get(), *compact, {});
    EXPECT_EQ(7, dst->get_data()[1]);
}

// F-4. Which array accesses can raise. Kind 4 (element_at in LEGACY mode, also try_element_at) raises
// INVALID_INDEX_OF_ZERO for index 0, so a conditional must not evaluate it on rows it does not select; the
// Trino bounds check (check_is_out_of_bounds without a Spark kind) is not a Spark expression and must keep the
// whole-chunk evaluation and the JIT eligibility of its parents.
//
// Red before the fix: kind 4 reported false and the Trino form reported true.
TEST(SparkSelectiveEvalTest, arrayElementMayRaiseOnlyForTheRaisingSparkKinds) {
    for (int8_t kind : {int8_t(1), int8_t(3), int8_t(4), int8_t(5)}) {
        EXPECT_TRUE(make_array_element(false, kind)->may_raise_error()) << "kind " << static_cast<int>(kind);
    }
    for (int8_t kind : {int8_t(0), int8_t(2), int8_t(6)}) {
        EXPECT_FALSE(make_array_element(false, kind)->may_raise_error()) << "kind " << static_cast<int>(kind);
    }
    EXPECT_FALSE(make_array_element(true, 0)->may_raise_error());
}

// Coverage for Expr::compute_may_raise_error() itself (every other test overrides may_raise_error()): an
// eval_mode function raises only with the literal ANSI mode as its last argument, an always-raising function
// raises without one, an overload without the mode argument does not read its value argument as one, and the
// property propagates to the parents.
TEST(SparkSelectiveEvalTest, mayRaiseErrorFollowsTheLiteralEvalMode) {
    TExprNode int_node = make_node(TYPE_INT);
    const TypeDescriptor tinyint_type(TYPE_TINYINT);

    for (int8_t mode : {int8_t(0), int8_t(1), int8_t(2)}) {
        MockPlainFunctionExpr call(make_function_node(TYPE_INT, "spark_add"));
        MockConstVectorizedExpr<TYPE_INT> left(int_node, 1);
        MockConstVectorizedExpr<TYPE_INT> right(int_node, 2);
        ColumnPtr mode_value = ColumnHelper::create_const_column<TYPE_TINYINT>(mode, 1);
        VectorizedLiteral mode_literal(std::move(mode_value), tinyint_type);
        call.add_child(&left);
        call.add_child(&right);
        call.add_child(&mode_literal);
        EXPECT_EQ(mode == 1, call.may_raise_error()) << "mode " << static_cast<int>(mode);

        // the parent of a raising call can raise as well
        MockPlainFunctionExpr parent(make_function_node(TYPE_INT, "abs"));
        parent.add_child(&call);
        EXPECT_EQ(mode == 1, parent.may_raise_error()) << "mode " << static_cast<int>(mode);
    }

    // spark_unix_timestamp(DATETIME) has no mode argument: its only argument is not a TINYINT literal.
    {
        MockPlainFunctionExpr call(make_function_node(TYPE_BIGINT, "spark_unix_timestamp"));
        MockConstVectorizedExpr<TYPE_INT> value(int_node, 1);
        call.add_child(&value);
        EXPECT_FALSE(call.may_raise_error());
    }

    // An always-raising function needs no mode.
    {
        MockPlainFunctionExpr call(make_function_node(TYPE_INT, "spark_string_to_int_ansi"));
        MockConstVectorizedExpr<TYPE_INT> value(int_node, 1);
        call.add_child(&value);
        EXPECT_TRUE(call.may_raise_error());
    }

    // A native function is never a raising one.
    {
        MockPlainFunctionExpr call(make_function_node(TYPE_INT, "abs"));
        MockConstVectorizedExpr<TYPE_INT> value(int_node, 1);
        call.add_child(&value);
        EXPECT_FALSE(call.may_raise_error());
    }
}

// spark_decimal_round (round/bround/ceil/floor of a DECIMAL, batch 9 Q3) raises when the rounded value does not fit
// 38 digits, in LEGACY and ANSI alike; only a result type of precision 38 can overflow, so a narrower result keeps the
// eager evaluation (SparkRaisingFunctions.decimalRoundCannotRaise on the FE side).
// Red: drop the precision rule in spark_hooks::compute_may_raise_error (the DECIMAL(7, 1) call reports true).
TEST(SparkSelectiveEvalTest, mayRaiseErrorOfDecimalRoundFollowsTheResultPrecision) {
    for (int precision : {7, 37, 38}) {
        TExprNode node = make_function_node(TYPE_DECIMAL128, "spark_decimal_round");
        node.type.types[0].scalar_type.__set_precision(precision);
        node.type.types[0].scalar_type.__set_scale(1);
        MockPlainFunctionExpr call(node);
        EXPECT_EQ(precision == 38, call.may_raise_error()) << precision;
    }
}

// spark_split_part raises INVALID_INDEX_OF_ZERO for a part number of 0 in every mode (audit-plan-fixes-c.md C5), so
// it is an always raising function, except when its part number is a constant: the frontend rejects a constant 0,
// so a constant part number (NULL or not 0) cannot raise and keeps the storage pushdown and the eager evaluation.
TEST(SparkSelectiveEvalTest, mayRaiseErrorOfSplitPartFollowsThePartNumber) {
    TExprNode int_node = make_node(TYPE_INT);
    const TypeDescriptor int_type(TYPE_INT);
    MockConstVectorizedExpr<TYPE_INT> text(int_node, 1);
    MockConstVectorizedExpr<TYPE_INT> delimiter(int_node, 1);
    {
        // a column (any non literal) part number may be 0 on some row
        MockPlainFunctionExpr call(make_function_node(TYPE_VARCHAR, "spark_split_part"));
        MockConstVectorizedExpr<TYPE_INT> part(int_node, 2);
        call.add_child(&text);
        call.add_child(&delimiter);
        call.add_child(&part);
        EXPECT_TRUE(call.may_raise_error());
    }
    for (int32_t value : {2, -1}) {
        MockPlainFunctionExpr call(make_function_node(TYPE_VARCHAR, "spark_split_part"));
        ColumnPtr part_value = ColumnHelper::create_const_column<TYPE_INT>(value, 1);
        VectorizedLiteral part(std::move(part_value), int_type);
        call.add_child(&text);
        call.add_child(&delimiter);
        call.add_child(&part);
        EXPECT_FALSE(call.may_raise_error()) << value;
    }
    {
        // a constant 0 that reaches the backend (a folded 1 - 1) raises
        MockPlainFunctionExpr call(make_function_node(TYPE_VARCHAR, "spark_split_part"));
        ColumnPtr part_value = ColumnHelper::create_const_column<TYPE_INT>(0, 1);
        VectorizedLiteral part(std::move(part_value), int_type);
        call.add_child(&text);
        call.add_child(&delimiter);
        call.add_child(&part);
        EXPECT_TRUE(call.may_raise_error());
    }
    {
        // a constant NULL part number is a NULL row, not an error
        MockPlainFunctionExpr call(make_function_node(TYPE_VARCHAR, "spark_split_part"));
        ColumnPtr part_value = ColumnHelper::create_const_null_column(1);
        VectorizedLiteral part(std::move(part_value), int_type);
        call.add_child(&text);
        call.add_child(&delimiter);
        call.add_child(&part);
        EXPECT_FALSE(call.may_raise_error());
    }
    {
        // guard: the other always raising functions keep raising whatever their arguments
        MockPlainFunctionExpr call(make_function_node(TYPE_INT, "spark_string_to_int_ansi"));
        ColumnPtr value_value = ColumnHelper::create_const_column<TYPE_INT>(2, 1);
        VectorizedLiteral value(std::move(value_value), int_type);
        call.add_child(&value);
        EXPECT_TRUE(call.may_raise_error());
    }
}

// Coverage for the guard's RAII: an exception that is not a RuntimeException propagates out of the eager
// attempt, and the suppression must be closed on the way (no open depth, no left-over records), or every later
// set_error() on this thread would be swallowed.
TEST(SparkSelectiveEvalTest, suppressionIsReleasedWhenTheEagerAttemptThrowsAnUnrelatedException) {
    TExprNode int_node = make_node(TYPE_INT);
    MockConstVectorizedExpr<TYPE_INT> node(int_node, 0);
    auto ctx = std::unique_ptr<FunctionContext>(FunctionContext::create_test_context());

    spark_conditional_disable_eager_for_test() = false;
    bool lazy_ran = false;
    EXPECT_THROW(
            {
                StatusOr<ColumnPtr> thrown = evaluate_eager_or_lazy(
                        &node, true,
                        [&]() -> StatusOr<ColumnPtr> {
                            ctx->set_error("[DIVIDE_BY_ZERO] recorded, then discarded", false);
                            throw std::runtime_error("not a row error");
                        },
                        [&]() -> StatusOr<ColumnPtr> {
                            lazy_ran = true;
                            return ColumnHelper::create_const_column<TYPE_INT>(8, 1);
                        });
                (void)thrown;
            },
            std::runtime_error);
    EXPECT_FALSE(lazy_ran);
    EXPECT_EQ(0, spark_error_suppression_depth);
    EXPECT_TRUE(spark_suppressed_errors.empty());
    EXPECT_FALSE(ctx->has_error());

    // The hook is closed again: a later error latches as usual.
    ctx->set_error("latched", false);
    EXPECT_TRUE(ctx->has_error());
}

// Decision D1 (audit-b3-fable.md section 7): assert_true and raise_error are not raising functions for the
// conditional expressions. assert_true is a native function, so an IF of the default dialect that contains it
// must keep may_raise_error() == false: whole-chunk evaluation, no suppression guard, JIT eligibility unchanged.
//
// Red when either name is put back into kSparkAlwaysRaisingFunctions: the call and the IF report true.
TEST(SparkSelectiveEvalTest, assertTrueIsNotARaisingFunctionForTheDefaultDialect) {
    EXPECT_FALSE(spark_function_always_raises("assert_true"));
    EXPECT_FALSE(spark_function_always_raises("raise_error"));

    TExprNode bool_node = make_node(TYPE_BOOLEAN);
    TExprNode int_node = make_node(TYPE_INT);
    for (const char* name : {"assert_true", "raise_error"}) {
        MockPlainFunctionExpr call(make_function_node(TYPE_BOOLEAN, name));
        MockColumnExpr argument(bool_node, bool_column({true, true}));
        call.add_child(&argument);
        EXPECT_FALSE(call.may_raise_error()) << name;

        // if(cond, 1, <call>): the conditional sees no raising branch.
        MockColumnExpr condition(bool_node, bool_column({true, false}));
        MockConstVectorizedExpr<TYPE_INT> then_expr(int_node, 1);
        auto expr = make_if_as(TYPE_BOOLEAN, &condition, &then_expr, &call);
        EXPECT_FALSE(expr->may_raise_error()) << name;
    }
}

// ---------------------------------------------------------------------------------------------------------
// Lazily read columns of an external table (phase 2 batch 10, R1)
// ---------------------------------------------------------------------------------------------------------
//
// The parquet reader of an external table leaves a lazily read column out of the active chunk and attaches a
// MissingColumnProvider (LazyMaterializationContext) instead; ColumnRef asks it for the column. Measured on
// Iceberg (research-ext/README.md, A3): `k = 1 and cast(s as int) > 1` raised CAST_INVALID_INPUT for the 'abc'
// of a k = 2 row in Spark 4.2 ANSI, where Spark returns 200. The eager attempt materialized the whole s column
// and raised, as it should; the lazy retry (evaluate_on_rows) then did not count s as present, so with no
// other slot it sent the branch back to the whole chunk, and with k present the compact chunk had no s
// ("slot_id 2 not found"). Revert I1 (evaluate_on_rows counts only the slots the chunk carries) turns the
// cases marked "Red" below red; the other two are green before and after the fix.

namespace {

// A stand-in for LazyMaterializationContext: it provides the columns it holds, counts the calls, and can fail.
class FakeMissingColumnProvider final : public MissingColumnProvider {
public:
    void add(SlotId slot_id, ColumnPtr column) { _columns.emplace_back(slot_id, std::move(column)); }

    void fail_with(Status status) { _failure = std::move(status); }

    bool can_provide(SlotId slot_id) const override {
        for (const auto& entry : _columns) {
            if (entry.first == slot_id) {
                return true;
            }
        }
        return false;
    }

    StatusOr<ColumnPtr> provide(SlotId slot_id) override {
        ++_provided;
        if (!_failure.ok()) {
            return _failure;
        }
        for (const auto& entry : _columns) {
            if (entry.first == slot_id) {
                return entry.second;
            }
        }
        return Status::InternalError("FakeMissingColumnProvider cannot provide slot_id " + std::to_string(slot_id));
    }

    int32_t provided() const { return _provided; }

private:
    std::vector<std::pair<SlotId, ColumnPtr>> _columns;
    Status _failure = Status::OK();
    int32_t _provided = 0;
};

// ColumnRef's reading of a slot (column_ref.cpp: the chunk's column, else the chunk's provider), except that a
// slot neither of them has is a returned error: the real get_column_by_slot_id would DCHECK in a test build,
// and the red run must fail on an assertion instead of aborting. The message is the one of the real failure.
class MockLazySlotRef final : public Expr {
public:
    MockLazySlotRef(const TExprNode& node, SlotId slot_id) : Expr(node), _slot_id(slot_id) {}

    StatusOr<ColumnPtr> evaluate_checked(ExprContext*, Chunk* chunk) override {
        if (chunk->is_slot_exist(_slot_id)) {
            return chunk->get_column_by_slot_id(_slot_id);
        }
        MissingColumnProvider* provider = chunk->missing_column_provider();
        if (provider != nullptr && provider->can_provide(_slot_id)) {
            return provider->provide(_slot_id);
        }
        return Status::InternalError("slot_id " + std::to_string(_slot_id) + " not found");
    }

    Expr* clone(ObjectPool* pool) const override { return pool->add(new MockLazySlotRef(*this)); }

    bool is_constant() const override { return false; }

    int get_slot_ids(std::vector<SlotId>* slot_ids) const override {
        slot_ids->push_back(_slot_id);
        return 1;
    }

private:
    SlotId _slot_id;
};

// Spark ANSI `spark_string_to_int_ansi(s) > 1`, or `> k` with a second child: CAST_INVALID_INPUT on a
// non-digit string. The slots are read through the children (MockLazySlotRef), as a real cast reads them
// through ColumnRef, so a lazily read s comes from the provider.
class MockAnsiCastGreaterExpr final : public Expr {
public:
    explicit MockAnsiCastGreaterExpr(const TExprNode& node) : Expr(node) { _is_nullable = false; }

    StatusOr<ColumnPtr> evaluate_checked(ExprContext* context, Chunk* chunk) override {
        ASSIGN_OR_RETURN(ColumnPtr strings, _children[0]->evaluate_checked(context, chunk));
        ColumnPtr bounds;
        if (_children.size() > 1) {
            ASSIGN_OR_RETURN(bounds, _children[1]->evaluate_checked(context, chunk));
        }
        const auto* text = down_cast<const BinaryColumn*>(ColumnHelper::get_data_column(strings.get()));
        auto result = BooleanColumn::create();
        for (size_t row = 0; row < strings->size(); ++row) {
            const std::string value = text->get_slice(row).to_string();
            if (value.empty() || value.find_first_not_of("0123456789") != std::string::npos) {
                return spark_error("CAST_INVALID_INPUT",
                                   "The value '" + value + "' of the type \"STRING\" cannot be cast to \"INT\"");
            }
            int32_t bound = 1;
            if (bounds != nullptr) {
                bound = down_cast<const Int32Column*>(ColumnHelper::get_data_column(bounds.get()))->get_data()[row];
            }
            result->append(static_cast<uint8_t>(std::stoi(value) > bound));
        }
        return result;
    }

    Expr* clone(ObjectPool* pool) const override { return pool->add(new MockAnsiCastGreaterExpr(*this)); }

    bool is_constant() const override { return false; }

    bool may_raise_error() const override { return true; }
};

// The A3 rows: k = 1, 2, 2, 1 in the chunk, s = '5', 'abc', '7', '0' lazily read (only the k = 2 rows hold
// the invalid value).
void add_a3_columns(Chunk* chunk, FakeMissingColumnProvider* provider) {
    chunk->append_column(int_column({1, 2, 2, 1}), kIntSlot);
    provider->add(kStringSlot, varchar_column({"5", "abc", "7", "0"}));
    chunk->set_missing_column_provider(provider);
}

} // namespace

// A3: `k = 1 and cast(s as int) > 1` with s lazily read. The eager attempt raises on 'abc' (k = 2); the lazy
// retry evaluates the cast on the k = 1 rows only, so the result is true, false, false, false. Red: the retry
// went back to the whole chunk and raised CAST_INVALID_INPUT.
TEST(SparkSelectiveEvalTest, andOverALazilyReadColumnEvaluatesTheSelectedRows) {
    TExprNode bool_node = make_node(TYPE_BOOLEAN);
    TExprNode string_node = make_node(TYPE_VARCHAR);
    MockColumnExpr left(bool_node, bool_column({true, false, false, true}));  // k = 1
    MockAnsiCastGreaterExpr right(bool_node);
    MockLazySlotRef s(string_node, kStringSlot);
    right.add_child(&s);
    auto expr = make_and(&left, &right);

    Chunk chunk;
    FakeMissingColumnProvider provider;
    add_a3_columns(&chunk, &provider);

    auto result = evaluate(expr.get(), &chunk);
    ASSERT_TRUE(result.ok()) << result.status();
    ColumnPtr column = materialize(result.value(), 4);
    expect_bool(column, 0, true);
    expect_bool(column, 1, false);
    expect_bool(column, 2, false);
    expect_bool(column, 3, false);
}

// The same with a selected row that holds the invalid value: the error is a selected row's, so it is reported.
// Green before and after the fix.
TEST(SparkSelectiveEvalTest, andOverALazilyReadColumnRaisesForASelectedRow) {
    TExprNode bool_node = make_node(TYPE_BOOLEAN);
    TExprNode string_node = make_node(TYPE_VARCHAR);
    MockColumnExpr left(bool_node, bool_column({true, true, false, false}));
    MockAnsiCastGreaterExpr right(bool_node);
    MockLazySlotRef s(string_node, kStringSlot);
    right.add_child(&s);
    auto expr = make_and(&left, &right);

    Chunk chunk;
    FakeMissingColumnProvider provider;
    add_a3_columns(&chunk, &provider);

    expect_error(evaluate(expr.get(), &chunk), "CAST_INVALID_INPUT");
}

// `cast(s as int) > k`: the branch reads k, which the chunk carries, and s, which the provider supplies. Before
// the fix the compact chunk had k only and the cast failed with "slot_id 2 not found" (Red).
TEST(SparkSelectiveEvalTest, evaluateOnRowsGathersACarriedAndALazilyReadSlot) {
    TExprNode bool_node = make_node(TYPE_BOOLEAN);
    TExprNode string_node = make_node(TYPE_VARCHAR);
    TExprNode int_node = make_node(TYPE_INT);
    MockAnsiCastGreaterExpr branch(bool_node);
    MockLazySlotRef s(string_node, kStringSlot);
    MockLazySlotRef k(int_node, kIntSlot);
    branch.add_child(&s);
    branch.add_child(&k);

    Chunk chunk;
    FakeMissingColumnProvider provider;
    add_a3_columns(&chunk, &provider);

    // rows 0 and 3 (k = 1): '5' > 1 is true, '0' > 1 is false
    auto result = evaluate_on_rows(nullptr, &branch, &chunk, {0, 3});
    ASSERT_TRUE(result.ok()) << result.status();
    ASSERT_TRUE(result.value() != nullptr);
    ASSERT_EQ(2, result.value()->size());
    expect_bool(result.value(), 0, true);
    expect_bool(result.value(), 1, false);
    EXPECT_EQ(1, provider.provided());
}

// A provider error is returned as it is, not replaced by a whole-chunk evaluation or a missing slot. Red: the
// slot did not count as present, so nothing asked the provider and the caller got nullptr.
TEST(SparkSelectiveEvalTest, evaluateOnRowsReturnsTheErrorOfTheProvider) {
    TExprNode bool_node = make_node(TYPE_BOOLEAN);
    TExprNode string_node = make_node(TYPE_VARCHAR);
    MockAnsiCastGreaterExpr branch(bool_node);
    MockLazySlotRef s(string_node, kStringSlot);
    branch.add_child(&s);

    Chunk chunk;
    FakeMissingColumnProvider provider;
    add_a3_columns(&chunk, &provider);
    provider.fail_with(Status::IOError("lazy column read failed"));

    auto result = evaluate_on_rows(nullptr, &branch, &chunk, {0, 3});
    ASSERT_FALSE(result.ok());
    EXPECT_TRUE(result.status().is_io_error()) << result.status();
    EXPECT_NE(std::string::npos, std::string(result.status().message()).find("lazy column read failed"))
            << result.status();
}

// The full selection keeps the fast path on the original chunk: the branch asks the provider itself (once) and
// no compact chunk is built. Red: with s not present the function returned nullptr before reaching the fast path.
TEST(SparkSelectiveEvalTest, evaluateOnRowsFullSelectionUsesTheOriginalChunkAndItsProvider) {
    TExprNode bool_node = make_node(TYPE_BOOLEAN);
    TExprNode string_node = make_node(TYPE_VARCHAR);
    MockAnsiCastGreaterExpr branch(bool_node);
    MockLazySlotRef s(string_node, kStringSlot);
    branch.add_child(&s);

    Chunk chunk;
    FakeMissingColumnProvider provider;
    chunk.append_column(int_column({1, 1}), kIntSlot);
    provider.add(kStringSlot, varchar_column({"5", "0"}));
    chunk.set_missing_column_provider(&provider);

    auto result = evaluate_on_rows(nullptr, &branch, &chunk, {0, 1});
    ASSERT_TRUE(result.ok()) << result.status();
    ASSERT_TRUE(result.value() != nullptr);
    ASSERT_EQ(2, result.value()->size());
    expect_bool(result.value(), 0, true);
    expect_bool(result.value(), 1, false);
    EXPECT_EQ(1, provider.provided());
}

// Without a provider, or with one that cannot provide the slot, a slot the chunk does not carry is still one the
// expression supplies itself: the branch reads no row-dependent input and the caller falls back to the whole
// chunk (nullptr), as before the fix; an empty selection never evaluates the branch nor asks the provider. Green
// before and after the fix.
TEST(SparkSelectiveEvalTest, evaluateOnRowsWithoutAProviderKeepsTheFormerContract) {
    TExprNode bool_node = make_node(TYPE_BOOLEAN);
    TExprNode string_node = make_node(TYPE_VARCHAR);
    MockAnsiCastGreaterExpr branch(bool_node);
    MockLazySlotRef s(string_node, kStringSlot);
    branch.add_child(&s);

    Chunk chunk;
    chunk.append_column(int_column({1, 2, 2, 1}), kIntSlot);
    auto no_provider = evaluate_on_rows(nullptr, &branch, &chunk, {0, 3});
    ASSERT_TRUE(no_provider.ok()) << no_provider.status();
    EXPECT_TRUE(no_provider.value() == nullptr);

    FakeMissingColumnProvider other;
    other.add(kStringSlot + 10, varchar_column({"1", "1", "1", "1"}));
    chunk.set_missing_column_provider(&other);
    auto cannot_provide = evaluate_on_rows(nullptr, &branch, &chunk, {0, 3});
    ASSERT_TRUE(cannot_provide.ok()) << cannot_provide.status();
    EXPECT_TRUE(cannot_provide.value() == nullptr);
    EXPECT_EQ(0, other.provided());

    Chunk lazy;
    FakeMissingColumnProvider provider;
    add_a3_columns(&lazy, &provider);
    auto empty = evaluate_on_rows(nullptr, &branch, &lazy, {});
    ASSERT_TRUE(empty.ok()) << empty.status();
    ASSERT_TRUE(empty.value() != nullptr);
    EXPECT_EQ(0, empty.value()->size());
    EXPECT_EQ(0, provider.provided());
}


// The FILTER of an aggregate in the Spark dialect: `sum(cast(s as int)) FILTER (WHERE cond)` aggregates
// `case when cond then cast(s as int) end` (sr-fork-review C-01). A row the condition rejects (FALSE or NULL) must
// not raise, and it is NULL there, which the aggregate skips; the eager attempt raises on 'abc', the lazy CASE
// (no ELSE) evaluates the value on the accepted rows only.
TEST(SparkSelectiveEvalTest, searchedCaseWithoutElseSkipsTheRaisingValueOnRejectedRows) {
    TExprNode bool_node = make_node(TYPE_BOOLEAN);
    TExprNode int_node = make_node(TYPE_INT);
    MockColumnExpr when0(bool_node, nullable_bool_column({true, false, std::nullopt, true}));
    MockAnsiRaisingExpr then0(int_node, MockAnsiRaisingExpr::Kind::CAST_INT, kStringSlot);
    auto expr = make_searched_case({&when0}, {&then0}, nullptr);

    Chunk chunk;
    chunk.append_column(varchar_column({"12", "abc", "xyz", "7"}), kStringSlot);
    auto result = evaluate(expr.get(), &chunk);
    ASSERT_TRUE(result.ok()) << result.status();
    ColumnPtr column = materialize(result.value(), 4);
    expect_int(column, 0, 12);
    expect_int(column, 1, std::nullopt);
    expect_int(column, 2, std::nullopt);
    expect_int(column, 3, 7);
}

// The same CASE raises when an accepted row is invalid.
TEST(SparkSelectiveEvalTest, searchedCaseWithoutElseRaisesOnAnAcceptedInvalidRow) {
    TExprNode bool_node = make_node(TYPE_BOOLEAN);
    TExprNode int_node = make_node(TYPE_INT);
    MockColumnExpr when0(bool_node, bool_column({true, true}));
    MockAnsiRaisingExpr then0(int_node, MockAnsiRaisingExpr::Kind::CAST_INT, kStringSlot);
    auto expr = make_searched_case({&when0}, {&then0}, nullptr);

    Chunk chunk;
    chunk.append_column(varchar_column({"12", "abc"}), kStringSlot);
    expect_error(evaluate(expr.get(), &chunk), "CAST_INVALID_INPUT");
}

// ---------------------------------------------------------------------------------------------------------
// A NULL branch of a lazily assembled conditional (sr-fork-review d-be.md D-1)
// ---------------------------------------------------------------------------------------------------------
//
// The NULL literal of the frontend is a VectorizedLiteral whose value is ColumnHelper::create_const_null_column,
// a constant over Nullable(Int8Column) whatever the type of the expression. The lazy assembly of IF / CASE /
// IFNULL unpacks a branch to its data column and appends it to a result of the expression type, so a NULL branch
// appends an Int8Column to the data column of an INT, VARCHAR or DECIMAL128 result: a read past the Int8 buffer
// for a fixed length type (the value lands under the NULL flag and looks right), and a BinaryColumn read of an
// Int8Column object for VARCHAR (the SIGSEGV of `if(x = 0, null, cast(100 / x as string))` on hpdev,
// sr-fork-review README.md).
//
// The value of such a read is not observable in a Release build, so each case runs in a death test child in
// which every column buffer ends at a PROT_NONE page: a read past the end of the Int8 buffer faults there and the
// child dies with SIGSEGV instead of the expected exit code 0. A VARCHAR result reads the offsets of the BinaryColumn
// from the memory after the Int8Column object, which the allocator does not control; the child then dies, or it
// returns the garbage bytes, which the check of the NULL rows (no bytes under a NULL row) rejects. A crash stays in
// the child, so the other tests of the binary keep their results.
namespace {

constexpr SlotId kValueSlot = 3;
// 16 rows: a NULL literal branch is unpacked to exactly 16 Int8 values, so an INT result reads past them from
// row 4 on and a DECIMAL128 result from row 1 on. The zero rows of x (0, 4, 8, 12) select the NULL branch.
constexpr size_t kLazyRows = 16;

// Every allocation ends exactly at a PROT_NONE page. Only the column buffers go through it
// (ThreadLocalColumnAllocatorSetter); a pointer it did not allocate is released with ::free.
class GuardPageColumnAllocator final : public AllocatorFactory<Allocator, GuardPageColumnAllocator> {
public:
    void* alloc(size_t size) override {
        const size_t page = static_cast<size_t>(::sysconf(_SC_PAGESIZE));
        const size_t bytes = std::max<size_t>(size, 1);
        const size_t data_pages = (bytes + page - 1) / page;
        const size_t length = (data_pages + 1) * page;
        void* base = ::mmap(nullptr, length, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
        if (base == MAP_FAILED) {
            return nullptr;
        }
        uint8_t* guard = static_cast<uint8_t*>(base) + data_pages * page;
        if (::mprotect(guard, page, PROT_NONE) != 0) {
            ::munmap(base, length);
            return nullptr;
        }
        // The buffer ends at the guard page, so it is aligned to the largest power of two that divides its size:
        // a buffer of T values (n * sizeof(T) bytes) keeps the alignment of T.
        uint8_t* ptr = guard - bytes;
        _mappings[ptr] = Mapping{base, length, size};
        return ptr;
    }

    void free(void* ptr) override {
        if (ptr == nullptr) {
            return;
        }
        auto it = _mappings.find(ptr);
        if (it == _mappings.end()) {
            ::free(ptr);
            return;
        }
        ::munmap(it->second.base, it->second.length);
        _mappings.erase(it);
    }

    void* realloc(void* ptr, size_t size) override {
        if (ptr == nullptr) {
            return alloc(size);
        }
        auto it = _mappings.find(ptr);
        if (it == _mappings.end()) {
            return ::realloc(ptr, size);
        }
        void* moved = alloc(size);
        if (moved != nullptr) {
            std::memcpy(moved, ptr, std::min(size, it->second.size));
            free(ptr);
        }
        return moved;
    }

    // mmap memory is zero filled
    void* calloc(size_t n, size_t size) override { return alloc(n * size); }
    void cfree(void* ptr) override { free(ptr); }
    void* memalign(size_t align, size_t size) override { return ::memalign(align, size); }
    void* aligned_alloc(size_t align, size_t size) override { return ::aligned_alloc(align, size); }
    void* valloc(size_t size) override { return ::valloc(size); }
    void* pvalloc(size_t size) override { return ::pvalloc(size); }
    int posix_memalign(void** ptr, size_t align, size_t size) override { return ::posix_memalign(ptr, align, size); }

private:
    struct Mapping {
        void* base;
        size_t length;
        size_t size;
    };
    std::unordered_map<void*, Mapping> _mappings;
};

// Runs |body| in a death test child whose column buffers come from GuardPageColumnAllocator. The body returns ""
// when the result is right, otherwise the reason, which the child prints before it exits with 1.
void expect_correct_in_guarded_child(const std::function<std::string()>& body) {
    EXPECT_EXIT(
            {
                GuardPageColumnAllocator allocator;
                ThreadLocalColumnAllocatorSetter scope(&allocator);
                const std::string failure = body();
                if (!failure.empty()) {
                    std::fprintf(stderr, "%s\n", failure.c_str());
                    std::fflush(stderr);
                    ::_exit(1);
                }
                ::_exit(0);
            },
            ::testing::ExitedWithCode(0), "");
}

// A result type of the conditional and the non-NULL value of each row.
struct LazyResultType {
    std::string name;
    TypeDescriptor type;
    std::function<ColumnPtr()> values;
};

std::vector<LazyResultType> lazy_result_types() {
    return {
            {"INT", TypeDescriptor(TYPE_INT),
             [] {
                 auto column = Int32Column::create();
                 for (size_t row = 0; row < kLazyRows; ++row) {
                     column->append(static_cast<int32_t>(100 + row));
                 }
                 return ColumnPtr(std::move(column));
             }},
            {"VARCHAR", TypeDescriptor::create_varchar_type(64),
             [] {
                 auto column = BinaryColumn::create();
                 for (size_t row = 0; row < kLazyRows; ++row) {
                     const std::string value = "value-" + std::to_string(row);
                     column->append(Slice(value));
                 }
                 return ColumnPtr(std::move(column));
             }},
            {"DECIMAL128", TypeDescriptor::create_decimalv3_type(TYPE_DECIMAL128, 38, 2),
             [] {
                 auto column = Decimal128Column::create(38, 2);
                 for (size_t row = 0; row < kLazyRows; ++row) {
                     column->append(static_cast<int128_t>(1234567) * static_cast<int128_t>(row + 1));
                 }
                 return ColumnPtr(std::move(column));
             }},
    };
}

TExprNode typed_node(const TypeDescriptor& type) {
    TExprNode node = make_node(type.type);
    node.type = type.to_thrift();
    return node;
}

TExprNode typed_case_node(const TypeDescriptor& type, LogicalType when_type, bool has_case, bool has_else) {
    TExprNode node = make_case_node(type.type, when_type, has_case, has_else);
    node.type = type.to_thrift();
    return node;
}

// The node the frontend sends for a NULL literal of |type| (an IF / CASE branch typed by the expression).
TExprNode null_literal_node(const TypeDescriptor& type) {
    TExprNode node;
    node.node_type = TExprNodeType::NULL_LITERAL;
    node.type = type.to_thrift();
    node.num_children = 0;
    node.is_nullable = true;
    node.__isset.is_nullable = true;
    return node;
}

// f(x) of any result type in the Spark ANSI dialect: raises DIVIDE_BY_ZERO when a row it is evaluated on has
// x = 0. Otherwise it returns the rows of the value slot, or, with |all_null|, the constant NULL column a function
// returns when every row it was given is NULL (ColumnHelper::create_const_null_column).
class MockRaisingValueExpr final : public Expr {
public:
    MockRaisingValueExpr(const TExprNode& node, bool all_null) : Expr(node), _all_null(all_null) {
        _is_nullable = all_null;
    }

    StatusOr<ColumnPtr> evaluate_checked(ExprContext*, Chunk* chunk) override {
        if (chunk == nullptr) {
            return Status::InternalError("MockRaisingValueExpr needs a chunk");
        }
        const ColumnPtr& x = chunk->get_column_by_slot_id(kIntSlot);
        const auto* ints = down_cast<const Int32Column*>(ColumnHelper::get_data_column(x.get()));
        for (size_t row = 0; row < chunk->num_rows(); ++row) {
            if (ints->get_data()[row] == 0) {
                return spark_error("DIVIDE_BY_ZERO", "Division by zero.");
            }
        }
        if (_all_null) {
            return ColumnPtr(ColumnHelper::create_const_null_column(chunk->num_rows()));
        }
        return ColumnPtr(chunk->get_column_by_slot_id(kValueSlot)->clone());
    }

    Expr* clone(ObjectPool* pool) const override { return pool->add(new MockRaisingValueExpr(*this)); }

    bool is_constant() const override { return false; }

    bool may_raise_error() const override { return true; }

    int get_slot_ids(std::vector<SlotId>* slot_ids) const override {
        slot_ids->push_back(kIntSlot);
        slot_ids->push_back(kValueSlot);
        return 2;
    }

private:
    bool _all_null;
};

// x = row % 4: the rows 0, 4, 8 and 12 are zero.
std::vector<int32_t> lazy_x() {
    std::vector<int32_t> x;
    for (size_t row = 0; row < kLazyRows; ++row) {
        x.push_back(static_cast<int32_t>(row % 4));
    }
    return x;
}

std::vector<bool> x_is_zero() {
    std::vector<bool> zero;
    for (int32_t value : lazy_x()) {
        zero.push_back(value == 0);
    }
    return zero;
}

std::vector<bool> negate(const std::vector<bool>& values) {
    std::vector<bool> result;
    for (bool value : values) {
        result.push_back(!value);
    }
    return result;
}

void add_lazy_slots(Chunk* chunk, const ColumnPtr& values) {
    chunk->append_column(int_column(lazy_x()), kIntSlot);
    chunk->append_column(values, kValueSlot);
}

// "" when |result| is NULL exactly on the |expected_null| rows and holds row `row` of |values| elsewhere; a VARCHAR
// result must also hold no bytes under its NULL rows. Otherwise the first difference.
std::string check_lazy_result(const std::string& label, const StatusOr<ColumnPtr>& result,
                              const std::vector<bool>& expected_null, const ColumnPtr& values) {
    if (!result.ok()) {
        return label + ": the expression failed: " + std::string(result.status().message());
    }
    const size_t num_rows = expected_null.size();
    ColumnPtr column = ColumnHelper::unpack_and_duplicate_const_column(num_rows, result.value());
    if (column->size() != num_rows) {
        return label + ": " + std::to_string(column->size()) + " rows instead of " + std::to_string(num_rows);
    }
    const Column* data = ColumnHelper::get_data_column(column.get());
    size_t expected_bytes = 0;
    for (size_t row = 0; row < num_rows; ++row) {
        if (expected_null[row]) {
            if (!column->is_null(row)) {
                return label + ": row " + std::to_string(row) + " is not NULL";
            }
            continue;
        }
        if (column->is_null(row)) {
            return label + ": row " + std::to_string(row) + " is NULL";
        }
        if (data->compare_at(row, row, *values, -1) != 0) {
            return label + ": row " + std::to_string(row) + " holds " + column->debug_item(row) + " instead of " +
                   values->debug_item(row);
        }
        if (values->is_binary()) {
            expected_bytes += down_cast<const BinaryColumn*>(values.get())->get_slice(row).size;
        }
    }
    if (data->is_binary()) {
        const size_t bytes = down_cast<const BinaryColumn*>(data)->get_immutable_bytes().size();
        if (bytes != expected_bytes) {
            return label + ": the VARCHAR result holds " + std::to_string(bytes) + " bytes instead of " +
                   std::to_string(expected_bytes) + " (bytes under a NULL row)";
        }
    }
    return "";
}

} // namespace

// Thread-Sanitizer cannot fork a multi-threaded process for death tests (see crash_watchdog_test.cpp).
#ifndef THREAD_SANITIZER

// t4.sql #18 and repro-d1-varchar.sql: `if(x = 0, null, f(x))` and `if(x <> 0, f(x), null)`, where f raises on
// x = 0, so the eager attempt fails and the IF is assembled from the selected rows.
TEST(SparkLazyNullBranchDeathTest, ifWithANullLiteralBranchKeepsTheResultType) {
    for (const LazyResultType& result_type : lazy_result_types()) {
        for (bool null_then : {true, false}) {
            const std::string label = "IF " + result_type.name + (null_then ? " THEN NULL" : " ELSE NULL");
            expect_correct_in_guarded_child([&]() -> std::string {
                TExprNode bool_node = make_node(TYPE_BOOLEAN);
                const std::vector<bool> zero = x_is_zero();
                MockColumnExpr condition(bool_node, bool_column(null_then ? zero : negate(zero)));
                VectorizedLiteral null_branch(null_literal_node(result_type.type));
                MockRaisingValueExpr value_branch(typed_node(result_type.type), false);
                std::unique_ptr<Expr> expr(
                        VectorizedConditionExprFactory::create_if_expr(typed_node(result_type.type)));
                expr->add_child(&condition);
                expr->add_child(null_then ? static_cast<Expr*>(&null_branch) : &value_branch);
                expr->add_child(null_then ? static_cast<Expr*>(&value_branch) : &null_branch);

                ColumnPtr values = result_type.values();
                Chunk chunk;
                add_lazy_slots(&chunk, values);
                return check_lazy_result(label, evaluate(expr.get(), &chunk), zero, values);
            });
        }
    }
}

// repro-d1-int.sql #3 in the searched form: `case when x = 0 then null else f(x) end` and
// `case when x <> 0 then f(x) else null end`.
TEST(SparkLazyNullBranchDeathTest, searchedCaseWithANullLiteralArmKeepsTheResultType) {
    for (const LazyResultType& result_type : lazy_result_types()) {
        for (bool null_then : {true, false}) {
            const std::string label = "searched CASE " + result_type.name + (null_then ? " THEN NULL" : " ELSE NULL");
            expect_correct_in_guarded_child([&]() -> std::string {
                TExprNode bool_node = make_node(TYPE_BOOLEAN);
                const std::vector<bool> zero = x_is_zero();
                MockColumnExpr when(bool_node, bool_column(null_then ? zero : negate(zero)));
                VectorizedLiteral null_arm(null_literal_node(result_type.type));
                MockRaisingValueExpr value_arm(typed_node(result_type.type), false);
                std::unique_ptr<Expr> expr(VectorizedCaseExprFactory::from_thrift(
                        typed_case_node(result_type.type, TYPE_BOOLEAN, false, true)));
                expr->add_child(&when);
                expr->add_child(null_then ? static_cast<Expr*>(&null_arm) : &value_arm);
                expr->add_child(null_then ? static_cast<Expr*>(&value_arm) : &null_arm);

                ColumnPtr values = result_type.values();
                Chunk chunk;
                add_lazy_slots(&chunk, values);
                return check_lazy_result(label, evaluate(expr.get(), &chunk), zero, values);
            });
        }
    }
}

// repro-d1-int.sql #3 in the simple form: `case x when 0 then null else f(x) end` (evaluate_case_lazy).
TEST(SparkLazyNullBranchDeathTest, simpleCaseWithANullLiteralThenKeepsTheResultType) {
    for (const LazyResultType& result_type : lazy_result_types()) {
        const std::string label = "simple CASE " + result_type.name + " THEN NULL";
        expect_correct_in_guarded_child([&]() -> std::string {
            TExprNode int_node = make_node(TYPE_INT);
            MockColumnExpr operand(int_node, int_column(lazy_x()));
            MockColumnExpr when_zero(int_node, int_column(std::vector<int32_t>(kLazyRows, 0)));
            VectorizedLiteral null_arm(null_literal_node(result_type.type));
            MockRaisingValueExpr else_arm(typed_node(result_type.type), false);
            std::unique_ptr<Expr> expr(
                    VectorizedCaseExprFactory::from_thrift(typed_case_node(result_type.type, TYPE_INT, true, true)));
            expr->add_child(&operand);
            expr->add_child(&when_zero);
            expr->add_child(&null_arm);
            expr->add_child(&else_arm);

            ColumnPtr values = result_type.values();
            Chunk chunk;
            add_lazy_slots(&chunk, values);
            return check_lazy_result(label, evaluate(expr.get(), &chunk), x_is_zero(), values);
        });
    }
}

// The same assembly in IFNULL: `ifnull(a, g(x))` where g raises on x = 0 and returns the constant NULL column on
// the rows the left side leaves NULL (every odd row; x is 1 or 3 there). The eager attempt raises on the even rows,
// whose left side is set.
TEST(SparkLazyNullBranchDeathTest, ifNullWithAConstantNullRightSideKeepsTheResultType) {
    for (const LazyResultType& result_type : lazy_result_types()) {
        const std::string label = "IFNULL " + result_type.name;
        expect_correct_in_guarded_child([&]() -> std::string {
            ColumnPtr values = result_type.values();
            std::vector<bool> left_null;
            auto nulls = NullColumn::create();
            for (size_t row = 0; row < kLazyRows; ++row) {
                left_null.push_back(row % 2 == 1);
                nulls->append(static_cast<uint8_t>(row % 2 == 1));
            }
            auto left = NullableColumn::create(values->clone(), std::move(nulls));
            left->update_has_null();
            MockColumnExpr lhs(typed_node(result_type.type), std::move(left));
            MockRaisingValueExpr rhs(typed_node(result_type.type), true);
            std::unique_ptr<Expr> expr(
                    VectorizedConditionExprFactory::create_if_null_expr(typed_node(result_type.type)));
            expr->add_child(&lhs);
            expr->add_child(&rhs);

            Chunk chunk;
            add_lazy_slots(&chunk, values);
            return check_lazy_result(label, evaluate(expr.get(), &chunk), left_null, values);
        });
    }
}

#endif // THREAD_SANITIZER

} // namespace starrocks
