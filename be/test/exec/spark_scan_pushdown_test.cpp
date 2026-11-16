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
#include <memory>
#include <string>
#include <vector>

#include "common/object_pool.h"
#include "exec/olap_scan_prepare.h"
#include "exprs/expr.h"
#include "exprs/expr_context.h"
#include "exprs/spark_dialect_hooks.h"
#include "formats/parquet/parquet_test_util/util.h"
#include "gen_cpp/Exprs_types.h"
#include "runtime/runtime_state.h"
#include "runtime/types.h"
#include "testutil/assert.h"
#include "testutil/exprs_test_helper.h"

namespace starrocks {

// 5a r1, defect R1-1 (review-b5a-r1.md): under Spark ANSI the FE plans `where a <> 0 and 10 div a > 1` on an
// OLAP table as the conjuncts [a != 0, (a != 0) AND (spark_int_divide(10, a, ANSI) > 1)]. The compound
// normalization of ChunkPredicateBuilder used to split the merged AND and push its single-column raising child
// down as a ColumnExprPredicate, evaluated over every row read, outside its guard, so the scan raised
// DIVIDE_BY_ZERO where Spark 3.5 and 4.2 return the rows 2 and 3. A conjunct that may raise must stay out of the
// storage pushdown as a whole (spark_hooks::keep_out_of_storage_pushdown), while the guard copy is still pushed.
//
// Every case is run twice: with the ANSI eval_mode (raising, kept out) and with the LEGACY eval_mode, the same
// function and shape that cannot raise. The LEGACY run is the control: it shows that the unchanged builder does
// push that shape down, so the ANSI assertions fail on the code before the fix.
namespace {

constexpr SlotId kSlotA = 1;
constexpr SlotId kSlotB = 2;
constexpr int64_t kSparkIntDivideFid = 400109; // gensrc/script/spark_functions.py
constexpr int8_t kLegacy = 0;
constexpr int8_t kAnsi = 1;

TExprNode compound_node(TExprOpcode::type opcode) {
    TExprNode node;
    node.__set_node_type(TExprNodeType::COMPOUND_PRED);
    node.__set_num_children(2);
    node.__set_opcode(opcode);
    node.__set_child_type(TPrimitiveType::BOOLEAN);
    node.__set_type(TypeDescriptor(TYPE_BOOLEAN).to_thrift());
    node.__set_is_nullable(true);
    return node;
}

TExprNode slot_node(SlotId slot_id) {
    return ExprsTestHelper::create_slot_expr_node_t<TYPE_BIGINT>(0, slot_id, true);
}

TExprNode bigint_literal(int64_t value) {
    return ExprsTestHelper::create_literal<TYPE_BIGINT, int64_t>(value, false);
}

TExprNode eval_mode_literal(int8_t mode) {
    TExprNode node;
    node.__set_node_type(TExprNodeType::INT_LITERAL);
    node.__set_num_children(0);
    node.__set_type(TypeDescriptor(TYPE_TINYINT).to_thrift());
    node.__set_is_nullable(false);
    TIntLiteral literal;
    literal.__set_value(mode);
    node.__set_int_literal(literal);
    return node;
}

// `slot op value`
void append_compare(std::vector<TExprNode>* nodes, TExprOpcode::type op, SlotId slot_id, int64_t value) {
    nodes->emplace_back(ExprsTestHelper::create_binary_pred_node(TPrimitiveType::BIGINT, op));
    nodes->emplace_back(slot_node(slot_id));
    nodes->emplace_back(bigint_literal(value));
}

// `spark_int_divide(10, a, mode) > 1`, the planned form of `10 div a > 1` (the FE casts an INT `a` to BIGINT; a
// BIGINT slot keeps the tree small, the shape the builder sees is the same: one slot under a function call).
void append_raising_item(std::vector<TExprNode>* nodes, SlotId slot_id, int8_t mode) {
    nodes->emplace_back(ExprsTestHelper::create_binary_pred_node(TPrimitiveType::BIGINT, TExprOpcode::GT));

    TExprNode call;
    call.__set_node_type(TExprNodeType::FUNCTION_CALL);
    call.__set_num_children(3);
    call.__set_type(TypeDescriptor(TYPE_BIGINT).to_thrift());
    call.__set_is_nullable(true);
    TFunction fn;
    TFunctionName name;
    name.__set_function_name("spark_int_divide");
    fn.__set_name(name);
    fn.__set_binary_type(TFunctionBinaryType::BUILTIN);
    fn.__set_arg_types({TypeDescriptor(TYPE_BIGINT).to_thrift(), TypeDescriptor(TYPE_BIGINT).to_thrift(),
                        TypeDescriptor(TYPE_TINYINT).to_thrift()});
    fn.__set_ret_type(TypeDescriptor(TYPE_BIGINT).to_thrift());
    fn.__set_has_var_args(false);
    fn.__set_fid(kSparkIntDivideFid);
    call.__set_fn(fn);
    nodes->emplace_back(call);

    nodes->emplace_back(bigint_literal(10));
    nodes->emplace_back(slot_node(slot_id));
    nodes->emplace_back(eval_mode_literal(mode));

    nodes->emplace_back(bigint_literal(1));
}

// The guard copy the FE puts in front: `a != 0`.
TExpr guard() {
    TExpr texpr;
    append_compare(&texpr.nodes, TExprOpcode::NE, kSlotA, 0);
    return texpr;
}

// The merged conjunct: `(a != 0) AND (spark_int_divide(10, a, mode) > 1)`.
TExpr merged_and(int8_t mode) {
    TExpr texpr;
    texpr.nodes.emplace_back(compound_node(TExprOpcode::COMPOUND_AND));
    append_compare(&texpr.nodes, TExprOpcode::NE, kSlotA, 0);
    append_raising_item(&texpr.nodes, kSlotA, mode);
    return texpr;
}

// The merged conjunct of `b <= 3 and a <> 0 and 10 div a > 1`, left associative:
// `((b <= 3) AND (a != 0)) AND (spark_int_divide(10, a, mode) > 1)`.
TExpr merged_two_column_and(int8_t mode) {
    TExpr texpr;
    texpr.nodes.emplace_back(compound_node(TExprOpcode::COMPOUND_AND));
    texpr.nodes.emplace_back(compound_node(TExprOpcode::COMPOUND_AND));
    append_compare(&texpr.nodes, TExprOpcode::LE, kSlotB, 3);
    append_compare(&texpr.nodes, TExprOpcode::NE, kSlotA, 0);
    append_raising_item(&texpr.nodes, kSlotA, mode);
    return texpr;
}

// A raising item alone, not under a guard: `spark_int_divide(10, a, mode) > 1`.
TExpr single_item(int8_t mode) {
    TExpr texpr;
    append_raising_item(&texpr.nodes, kSlotA, mode);
    return texpr;
}

// `(a = 0) OR (spark_int_divide(10, a, mode) > 1)`.
TExpr guarded_or(int8_t mode) {
    TExpr texpr;
    texpr.nodes.emplace_back(compound_node(TExprOpcode::COMPOUND_OR));
    append_compare(&texpr.nodes, TExprOpcode::EQ, kSlotA, 0);
    append_raising_item(&texpr.nodes, kSlotA, mode);
    return texpr;
}

// A stand-in for BoxedExpr / BoxedExprContext in the direct tests of StoragePushdownKeepOut.
struct RootOnly {
    Expr* expr;
    Expr* root() const { return expr; }
};

} // namespace

class SparkScanPushdownTest : public testing::Test {
public:
    void SetUp() override {
        _opts.runtime_state = &_runtime_state;
        _opts.obj_pool = &_pool;
        _opts.pred_tree_params.enable_or = true;
        _opts.key_column_names = &_key_column_names;
        _opts.conjunct_ctxs_ptr = &_expr_ctxs;
        // The session default of the FE (enable_column_expr_predicate = true) that R1-1 needs.
        _opts.enable_column_expr_predicate = true;

        parquet::Utils::SlotDesc slot_descs[] = {
                {"a", TYPE_BIGINT_DESC, kSlotA}, {"b", TYPE_BIGINT_DESC, kSlotB}, {""}};
        _opts.tuple_desc = parquet::Utils::create_tuple_descriptor(&_runtime_state, &_pool, slot_descs);
    }

protected:
    // Builds and opens the conjuncts, then runs the root builder of an OLAP scan over them.
    void parse(std::vector<TExpr> conjuncts) {
        _texprs = std::move(conjuncts);
        ASSERT_OK(ExprsTestHelper::create_and_open_conjunct_ctxs(&_pool, &_runtime_state, &_texprs, &_expr_ctxs));
        ASSERT_EQ(_texprs.size(), _expr_ctxs.size());
        for (ExprContext* ctx : _expr_ctxs) {
            _containers.emplace_back(ctx);
        }
        _builder = std::make_unique<ChunkPredicateBuilder<BoxedExprContext, CompoundNodeType::AND>>(
                _opts, _containers, true);
        ASSIGN_OR_ASSERT_FAIL(auto parsed, _builder->parse_conjuncts());
        ASSERT_TRUE(parsed);
    }

    bool normalized(size_t index) const { return _builder->is_pred_normalized(index); }
    bool may_raise(size_t index) const { return _expr_ctxs[index]->root()->may_raise_error(); }

    ScanConjunctsManagerOptions _opts;
    RuntimeState _runtime_state;
    ObjectPool _pool;
    std::vector<std::string> _key_column_names;

    std::vector<TExpr> _texprs;
    std::vector<ExprContext*> _expr_ctxs;
    std::vector<BoxedExprContext> _containers;
    std::unique_ptr<ChunkPredicateBuilder<BoxedExprContext, CompoundNodeType::AND>> _builder;
};

// R1-1 itself: the guard copy is normalized (zone map and short key pruning are kept), the merged AND is not
// split: it stays a not-push-down conjunct evaluated by the lazy AND after the scan.
//
// Red before the fix: conjunct 1 reads as normalized under ANSI (the AND went to a child builder, its raising child
// became a ColumnExprPredicate).
TEST_F(SparkScanPushdownTest, guardIsPushedDownAndTheMergedRaisingAndIsKeptOut) {
    ASSERT_NO_FATAL_FAILURE(parse({guard(), merged_and(kAnsi)}));
    ASSERT_FALSE(may_raise(0));
    ASSERT_TRUE(may_raise(1));
    EXPECT_TRUE(normalized(0));
    EXPECT_FALSE(normalized(1));
}

TEST_F(SparkScanPushdownTest, controlTheLegacyMergedAndIsStillPushedDown) {
    ASSERT_NO_FATAL_FAILURE(parse({guard(), merged_and(kLegacy)}));
    ASSERT_FALSE(may_raise(1));
    EXPECT_TRUE(normalized(0));
    EXPECT_TRUE(normalized(1));
}

// The kept-out conjunct is what the scan evaluates after reading (olap_chunk_source.cpp takes this list).
//
// Red before the fix: the list is empty under ANSI.
TEST_F(SparkScanPushdownTest, mergedRaisingAndIsInTheNotPushDownConjuncts) {
    _texprs = {guard(), merged_and(kAnsi)};
    ASSERT_OK(ExprsTestHelper::create_and_open_conjunct_ctxs(&_pool, &_runtime_state, &_texprs, &_expr_ctxs));
    ASSERT_EQ(size_t{2}, _expr_ctxs.size());

    ScanConjunctsManager manager{ScanConjunctsManagerOptions(_opts)};
    ASSERT_OK(manager.parse_conjuncts());
    std::vector<ExprContext*> not_pushed;
    manager.get_not_push_down_conjuncts(&not_pushed);
    ASSERT_EQ(size_t{1}, not_pushed.size());
    EXPECT_EQ(_expr_ctxs[1], not_pushed[0]);
}

// The merged AND of a guard on another column nests the AND; the whole tree stays out as well.
TEST_F(SparkScanPushdownTest, nestedMergedRaisingAndIsKeptOut) {
    ASSERT_NO_FATAL_FAILURE(parse({merged_two_column_and(kAnsi)}));
    ASSERT_TRUE(may_raise(0));
    EXPECT_FALSE(normalized(0));
}

TEST_F(SparkScanPushdownTest, controlTheLegacyNestedMergedAndIsStillPushedDown) {
    ASSERT_NO_FATAL_FAILURE(parse({merged_two_column_and(kLegacy)}));
    EXPECT_TRUE(normalized(0));
}

// A raising item alone is not a ColumnExprPredicate: the storage must not evaluate it before the other storage
// predicates or on zone map min/max values; the scan evaluates it on the rows it returns.
//
// Red before the fix: normalized under ANSI (single slot, so build_column_expr_predicates took it).
TEST_F(SparkScanPushdownTest, singleRaisingItemIsNotAColumnExprPredicate) {
    ASSERT_NO_FATAL_FAILURE(parse({single_item(kAnsi)}));
    ASSERT_TRUE(may_raise(0));
    EXPECT_FALSE(normalized(0));
}

TEST_F(SparkScanPushdownTest, controlTheLegacySingleItemIsAColumnExprPredicate) {
    ASSERT_NO_FATAL_FAILURE(parse({single_item(kLegacy)}));
    EXPECT_TRUE(normalized(0));
}

// OR keeps the Spark short circuit too: `a = 0 or 10 div a > 1` must not evaluate the division where a = 0.
//
// Red before the fix: normalized under ANSI (OR child builder, raising child pushed as a ColumnExprPredicate).
TEST_F(SparkScanPushdownTest, raisingOrIsKeptOut) {
    ASSERT_NO_FATAL_FAILURE(parse({guarded_or(kAnsi)}));
    ASSERT_TRUE(may_raise(0));
    EXPECT_FALSE(normalized(0));
}

TEST_F(SparkScanPushdownTest, controlTheLegacyOrIsStillPushedDown) {
    ASSERT_NO_FATAL_FAILURE(parse({guarded_or(kLegacy)}));
    EXPECT_TRUE(normalized(0));
}

// Without the column expression pushdown (the session variable off, the workaround of review-b5a-r1.md), the
// guard is still normalized and the raising conjunct is still left over.
TEST_F(SparkScanPushdownTest, keptOutWithoutColumnExprPredicatesToo) {
    _opts.enable_column_expr_predicate = false;
    ASSERT_NO_FATAL_FAILURE(parse({guard(), merged_and(kAnsi), single_item(kAnsi)}));
    EXPECT_TRUE(normalized(0));
    EXPECT_FALSE(normalized(1));
    EXPECT_FALSE(normalized(2));
}

// A non-root builder (the builder of the children of a compound conjunct) holding a kept-out child reports that
// not all of its children are normalized, so its parent does not push the compound down. With the root-level check
// a raising child never reaches a child builder (its parent may raise as well), so this locks the restore() before
// the report: the marks must be cleared before `normalized && !contain_zero(...)` is computed.
//
// Red without the `spark_keep_out.restore();` line of parse_conjuncts(): the mark (2) is still set when the
// report is computed, so the ANSI builder returns true.
TEST_F(SparkScanPushdownTest, childBuilderWithAKeptOutChildIsNotFullyNormalized) {
    _texprs = {guard(), single_item(kAnsi)};
    ASSERT_OK(ExprsTestHelper::create_and_open_conjunct_ctxs(&_pool, &_runtime_state, &_texprs, &_expr_ctxs));
    for (ExprContext* ctx : _expr_ctxs) {
        _containers.emplace_back(ctx);
    }
    ChunkPredicateBuilder<BoxedExprContext, CompoundNodeType::AND> child(_opts, _containers, false);
    ASSIGN_OR_ASSERT_FAIL(auto all_normalized, child.parse_conjuncts());
    EXPECT_FALSE(all_normalized);
    EXPECT_TRUE(child.is_pred_normalized(0));
    EXPECT_FALSE(child.is_pred_normalized(1));
}

TEST_F(SparkScanPushdownTest, controlTheLegacyChildBuilderIsFullyNormalized) {
    _texprs = {guard(), single_item(kLegacy)};
    ASSERT_OK(ExprsTestHelper::create_and_open_conjunct_ctxs(&_pool, &_runtime_state, &_texprs, &_expr_ctxs));
    for (ExprContext* ctx : _expr_ctxs) {
        _containers.emplace_back(ctx);
    }
    ChunkPredicateBuilder<BoxedExprContext, CompoundNodeType::AND> child(_opts, _containers, false);
    ASSIGN_OR_ASSERT_FAIL(auto all_normalized, child.parse_conjuncts());
    EXPECT_TRUE(all_normalized);
}

// The marks of StoragePushdownKeepOut: only a raising conjunct whose flag is 0 is marked, restore() and the
// destructor clear exactly the marks, a flag a normalization step set is left alone.
TEST_F(SparkScanPushdownTest, keepOutMarksOnlyRaisingConjunctsAndRestoresThem) {
    _texprs = {guard(), merged_and(kAnsi), single_item(kAnsi), single_item(kLegacy)};
    ASSERT_OK(ExprsTestHelper::create_and_open_conjunct_ctxs(&_pool, &_runtime_state, &_texprs, &_expr_ctxs));
    std::vector<RootOnly> roots;
    for (ExprContext* ctx : _expr_ctxs) {
        roots.push_back({ctx->root()});
    }
    constexpr uint8_t kMark = spark_hooks::StoragePushdownKeepOut::kKeptOut;

    {
        std::vector<uint8_t> flags(roots.size(), 0);
        flags[2] = 1; // already normalized: not marked, not cleared
        spark_hooks::StoragePushdownKeepOut keep_out(roots, &flags);
        EXPECT_EQ(size_t{1}, keep_out.num_kept_out());
        EXPECT_EQ((std::vector<uint8_t>{0, kMark, 1, 0}), flags);
        keep_out.restore();
        EXPECT_EQ((std::vector<uint8_t>{0, 0, 1, 0}), flags);
        keep_out.restore(); // idempotent
        EXPECT_EQ((std::vector<uint8_t>{0, 0, 1, 0}), flags);
    }
    {
        std::vector<uint8_t> flags(roots.size(), 0);
        {
            spark_hooks::StoragePushdownKeepOut keep_out(roots, &flags);
            EXPECT_EQ((std::vector<uint8_t>{0, kMark, kMark, 0}), flags);
        }
        // an early return of parse_conjuncts() runs the destructor
        EXPECT_EQ((std::vector<uint8_t>(roots.size(), 0)), flags);
    }
    {
        // the native dialect: nothing may raise, nothing is marked
        std::vector<RootOnly> native = {roots[0], roots[3]};
        std::vector<uint8_t> flags(native.size(), 0);
        spark_hooks::StoragePushdownKeepOut keep_out(native, &flags);
        EXPECT_EQ(size_t{0}, keep_out.num_kept_out());
        EXPECT_EQ((std::vector<uint8_t>{0, 0}), flags);
    }
}

} // namespace starrocks
