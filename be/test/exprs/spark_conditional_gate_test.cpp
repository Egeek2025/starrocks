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

#include <cstdint>
#include <functional>
#include <memory>
#include <string>
#include <vector>

#include "column/chunk.h"
#include "column/column_helper.h"
#include "column/fixed_length_column.h"
#include "column/nullable_column.h"
#include "column/vectorized_fwd.h"
#include "common/object_pool.h"
#include "exprs/case_expr.h"
#include "exprs/compound_predicate.h"
#include "exprs/condition_expr.h"
#include "exprs/expr.h"
#include "exprs/selective_eval.h"
#include "exprs/spark_dialect_hooks.h"
#include "gen_cpp/Exprs_types.h"
#include "runtime/types.h"
#include "types/logical_type.h"

namespace starrocks {

// The Spark gate of the native conditional nodes is decided once (audit-b5a-hooks.md section 4): a prepared AND,
// OR, IFNULL, IF, COALESCE or CASE reads one byte per chunk and never asks its children may_raise_error() again.
// The probe child counts the calls, so a per-chunk gate shows up as a growing count.
namespace {

constexpr SlotId kIntSlot = 1;
constexpr size_t kRows = 2;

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

ColumnPtr nullable_int_column(const std::vector<int32_t>& values, const std::vector<uint8_t>& nulls) {
    auto data = Int32Column::create();
    auto null_column = NullColumn::create();
    for (size_t i = 0; i < values.size(); ++i) {
        data->append(values[i]);
        null_column->append(nulls[i]);
    }
    auto column = NullableColumn::create(std::move(data), std::move(null_column));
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

// A child that returns a fixed column, reads one slot (so it is never a slot-free raising branch) and counts
// how often its parent asks may_raise_error().
class GateProbeExpr final : public Expr {
public:
    GateProbeExpr(const TExprNode& node, ColumnPtr column, bool may_raise)
            : Expr(node), _column(std::move(column)), _may_raise(may_raise) {
        _is_nullable = _column->is_nullable();
    }

    Expr* clone(ObjectPool* pool) const override { return pool->add(new GateProbeExpr(*this)); }

    StatusOr<ColumnPtr> evaluate_checked(ExprContext*, Chunk*) override { return _column->clone(); }

    bool is_constant() const override { return false; }

    bool may_raise_error() const override {
        ++_may_raise_calls;
        return _may_raise;
    }

    int get_slot_ids(std::vector<SlotId>* slot_ids) const override {
        slot_ids->push_back(kIntSlot);
        return 1;
    }

    int64_t may_raise_calls() const { return _may_raise_calls; }

private:
    ColumnPtr _column;
    bool _may_raise;
    mutable int64_t _may_raise_calls = 0;
};

// One conditional node over probe children. `raising` selects the child that reports may_raise_error() = true
// (-1: none, the native dialect).
struct GateCase {
    std::string name;
    std::function<std::unique_ptr<Expr>(std::vector<std::unique_ptr<GateProbeExpr>>&, int raising)> build;
    int gate_child;     // a child whose may_raise_error() opens the gate
    int non_gate_child; // a child whose may_raise_error() must not open the gate (-1: every child opens it)
};

GateProbeExpr* add_probe(std::vector<std::unique_ptr<GateProbeExpr>>& probes, LogicalType type, ColumnPtr column,
                         bool may_raise) {
    probes.push_back(std::make_unique<GateProbeExpr>(make_node(type), std::move(column), may_raise));
    return probes.back().get();
}

std::unique_ptr<Expr> with_children(Expr* node, const std::vector<Expr*>& children) {
    std::unique_ptr<Expr> expr(node);
    for (Expr* child : children) {
        expr->add_child(child);
    }
    return expr;
}

std::vector<GateCase> gate_cases() {
    std::vector<GateCase> cases;
    cases.push_back({"AND",
                     [](auto& probes, int raising) {
                         TExprNode node = make_node(TYPE_BOOLEAN);
                         node.opcode = TExprOpcode::COMPOUND_AND;
                         return with_children(
                                 VectorizedCompoundPredicateFactory::from_thrift(node),
                                 {add_probe(probes, TYPE_BOOLEAN, bool_column({true, false}), raising == 0),
                                  add_probe(probes, TYPE_BOOLEAN, bool_column({true, true}), raising == 1)});
                     },
                     1, 0});
    cases.push_back({"OR",
                     [](auto& probes, int raising) {
                         TExprNode node = make_node(TYPE_BOOLEAN);
                         node.opcode = TExprOpcode::COMPOUND_OR;
                         return with_children(
                                 VectorizedCompoundPredicateFactory::from_thrift(node),
                                 {add_probe(probes, TYPE_BOOLEAN, bool_column({true, false}), raising == 0),
                                  add_probe(probes, TYPE_BOOLEAN, bool_column({false, false}), raising == 1)});
                     },
                     1, 0});
    cases.push_back({"IFNULL",
                     [](auto& probes, int raising) {
                         return with_children(
                                 VectorizedConditionExprFactory::create_if_null_expr(make_node(TYPE_INT)),
                                 {add_probe(probes, TYPE_INT, nullable_int_column({1, 0}, {0, 1}), raising == 0),
                                  add_probe(probes, TYPE_INT, int_column({7, 8}), raising == 1)});
                     },
                     1, 0});
    cases.push_back({"IF",
                     [](auto& probes, int raising) {
                         return with_children(VectorizedConditionExprFactory::create_if_expr(make_node(TYPE_INT)),
                                              {add_probe(probes, TYPE_BOOLEAN, bool_column({true, false}), raising == 0),
                                               add_probe(probes, TYPE_INT, int_column({1, 2}), raising == 1),
                                               add_probe(probes, TYPE_INT, int_column({3, 4}), raising == 2)});
                     },
                     2, 0});
    cases.push_back({"COALESCE",
                     [](auto& probes, int raising) {
                         return with_children(
                                 VectorizedConditionExprFactory::create_coalesce_expr(make_node(TYPE_INT)),
                                 {add_probe(probes, TYPE_INT, nullable_int_column({1, 0}, {0, 1}), raising == 0),
                                  add_probe(probes, TYPE_INT, nullable_int_column({0, 0}, {1, 1}), raising == 1),
                                  add_probe(probes, TYPE_INT, int_column({5, 6}), raising == 2)});
                     },
                     2, 0});
    cases.push_back({"searched CASE",
                     [](auto& probes, int raising) {
                         TExprNode node = make_case_node(TYPE_INT, TYPE_BOOLEAN, false, true);
                         return with_children(
                                 VectorizedCaseExprFactory::from_thrift(node),
                                 {add_probe(probes, TYPE_BOOLEAN, bool_column({true, false}), raising == 0),
                                  add_probe(probes, TYPE_INT, int_column({1, 2}), raising == 1),
                                  add_probe(probes, TYPE_INT, int_column({3, 4}), raising == 2)});
                     },
                     2, -1});
    cases.push_back({"simple CASE",
                     [](auto& probes, int raising) {
                         TExprNode node = make_case_node(TYPE_INT, TYPE_INT, true, true);
                         return with_children(VectorizedCaseExprFactory::from_thrift(node),
                                              {add_probe(probes, TYPE_INT, int_column({1, 2}), raising == 0),
                                               add_probe(probes, TYPE_INT, int_column({1, 1}), raising == 1),
                                               add_probe(probes, TYPE_INT, int_column({10, 20}), raising == 2),
                                               add_probe(probes, TYPE_INT, int_column({30, 40}), raising == 3)});
                     },
                     3, -1});
    return cases;
}

int64_t total_calls(const std::vector<std::unique_ptr<GateProbeExpr>>& probes) {
    int64_t total = 0;
    for (const auto& probe : probes) {
        total += probe->may_raise_calls();
    }
    return total;
}

Chunk make_chunk() {
    Chunk chunk;
    chunk.append_column(int_column({0, 5}), kIntSlot);
    return chunk;
}

void expect_evaluates(Expr* expr, const std::string& name) {
    Chunk chunk = make_chunk();
    auto result = expr->evaluate_checked(nullptr, &chunk);
    ASSERT_TRUE(result.ok()) << name << ": " << result.status();
    EXPECT_EQ(kRows, result.value()->size()) << name;
}

} // namespace

TEST(SparkConditionalGateTest, gateStartsUnknownAndKeepsTheDecidedValue) {
    spark_hooks::ConditionalGate gate;
    EXPECT_TRUE(gate.maybe_open());
    int computed = 0;
    EXPECT_FALSE(gate.resolve([&] {
        ++computed;
        return false;
    }));
    EXPECT_FALSE(gate.maybe_open());
    EXPECT_FALSE(gate.resolve([&] {
        ++computed;
        return true;
    }));
    EXPECT_EQ(1, computed);

    gate.set(true);
    EXPECT_TRUE(gate.maybe_open());
    EXPECT_TRUE(gate.resolve([] { return false; }));

    // A copy belongs to a node that gets new children: it decides again.
    spark_hooks::ConditionalGate copy(gate);
    EXPECT_TRUE(copy.maybe_open());
    EXPECT_FALSE(copy.resolve([] { return false; }));
    EXPECT_TRUE(gate.maybe_open());
}

// Native dialect: after prepare() no chunk asks a child may_raise_error() (the former gate did, once per child
// and chunk), and the result is the eager one.
TEST(SparkConditionalGateTest, preparedNativeNodeDoesNotQueryItsChildrenPerChunk) {
    for (const GateCase& c : gate_cases()) {
        std::vector<std::unique_ptr<GateProbeExpr>> probes;
        auto expr = c.build(probes, -1);
        ASSERT_TRUE(expr->prepare(nullptr, nullptr).ok()) << c.name;
        const int64_t after_prepare = total_calls(probes);
        spark_conditional_eager_evaluation_count() = 0;
        for (int i = 0; i < 3; ++i) {
            expect_evaluates(expr.get(), c.name);
        }
        EXPECT_EQ(after_prepare, total_calls(probes)) << c.name;
        EXPECT_EQ(0, spark_conditional_eager_evaluation_count()) << c.name;
    }
}

// A node evaluated without prepare() (the BE unit tests) decides its gate on the first chunk and keeps it.
TEST(SparkConditionalGateTest, unpreparedNativeNodeDecidesItsGateOnTheFirstChunk) {
    for (const GateCase& c : gate_cases()) {
        std::vector<std::unique_ptr<GateProbeExpr>> probes;
        auto expr = c.build(probes, -1);
        expect_evaluates(expr.get(), c.name);
        const int64_t after_first = total_calls(probes);
        EXPECT_LT(0, after_first) << c.name;
        expect_evaluates(expr.get(), c.name);
        expect_evaluates(expr.get(), c.name);
        EXPECT_EQ(after_first, total_calls(probes)) << c.name;
    }
}

// Spark ANSI: a prepared node whose gate child may raise still takes the eager-first path of
// evaluate_eager_or_lazy() on every chunk, as the per-chunk gate did.
TEST(SparkConditionalGateTest, preparedRaisingNodeKeepsTheEagerFirstPath) {
    for (const GateCase& c : gate_cases()) {
        std::vector<std::unique_ptr<GateProbeExpr>> probes;
        auto expr = c.build(probes, c.gate_child);
        ASSERT_TRUE(expr->prepare(nullptr, nullptr).ok()) << c.name;
        spark_conditional_eager_evaluation_count() = 0;
        spark_conditional_lazy_fallback_count() = 0;
        for (int i = 0; i < 3; ++i) {
            expect_evaluates(expr.get(), c.name);
        }
        EXPECT_EQ(3, spark_conditional_eager_evaluation_count()) << c.name;
        EXPECT_EQ(0, spark_conditional_lazy_fallback_count()) << c.name;
    }
}

// The selection condition of the former per-chunk gate (audit-b5a-review.md section 1): AND, OR and IFNULL open on
// the right child only, IF on the THEN or ELSE child only, COALESCE on the children after the first; CASE opens on
// any child, the first WHEN (or the CASE operand) included. A raising child outside that set keeps the native path.
TEST(SparkConditionalGateTest, preparedNodeOpensOnTheFormerGateChildrenOnly) {
    for (const GateCase& c : gate_cases()) {
        std::vector<std::unique_ptr<GateProbeExpr>> probes;
        auto expr = c.build(probes, c.non_gate_child >= 0 ? c.non_gate_child : 0);
        ASSERT_TRUE(expr->prepare(nullptr, nullptr).ok()) << c.name;
        spark_conditional_eager_evaluation_count() = 0;
        spark_conditional_lazy_fallback_count() = 0;
        for (int i = 0; i < 3; ++i) {
            expect_evaluates(expr.get(), c.name);
        }
        EXPECT_EQ(c.non_gate_child >= 0 ? 0 : 3, spark_conditional_eager_evaluation_count()) << c.name;
        EXPECT_EQ(0, spark_conditional_lazy_fallback_count()) << c.name;
    }
}

} // namespace starrocks
