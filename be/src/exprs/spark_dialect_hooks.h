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

#pragma once

// The one entry point of the Spark dialect into the native backend expression files (phase 2 batch 5a, solution 2).
//
// Every native file that needs Spark behavior calls a function of this header and nothing else; the Spark code
// itself lives in spark_*.cpp. The contract (call sites, inputs and outputs, why the native dialect pays nothing)
// is handbook/plans/active/2026-11-12-spark42-alignment/drafts-p2/audit-b5a-hooks.md section 1.
//
// Rules every hook follows:
//   * the native caller decides with one field read per chunk (a ConditionalGate byte decided at prepare time, an
//     int8 kind) whether the hook runs at all; with the native dialect the gate is always false and the native code
//     is the baseline code unchanged (audit-b5a-hooks.md section 4);
//   * no hook adds work to a per-row loop of a native operator;
//   * set_error() keeps its existing one-line hook, spark_suppress_function_context_error() of
//     spark_error_suppression.h, which runs only on the error path.

#include <algorithm>
#include <atomic>
#include <cstddef>
#include <cstdint>
#include <utility>
#include <vector>

#include "column/column.h"
#include "common/compiler_util.h" // UNLIKELY, ALWAYS_NOINLINE for the callers of ConditionalGate
#include "common/statusor.h"
#include "exprs/selective_eval.h" // evaluate_eager_or_lazy, the test counters; includes expr.h and chunk.h

namespace starrocks::spark_hooks {

// ------------------------------------------------------------------------------------------------ expr.cpp (B12b)

// The uncached check behind Expr::may_raise_error(): some child may raise, or this node is a Spark function that
// always raises or raises under the ANSI eval_mode literal. Only public accessors of Expr are used (children(),
// fn(), type(), is_literal()). Defined in spark_dialect_hooks.cpp (WP2).
//
// Native: called once per node from Expr::may_raise_error() under std::call_once (prepare time). A native function
// name is not in the Spark name sets, so the result is false and every conditional gate below stays closed.
bool compute_may_raise_error(const Expr& expr);

// ------------------------------------------------------------------------ array_element_expr.cpp (B7b, B7c)

// The Spark array access kinds that can raise (CollectionElementExpr.SPARK_ARRAY_ACCESS_*): 1 arr[i] ANSI,
// 3 element_at ANSI, 4 try_element_at (index 0 still raises), 5 elt ANSI. Kind 0 is the native access.
inline bool array_access_may_raise(int8_t kind) {
    return kind == 1 || kind == 3 || kind == 4 || kind == 5;
}

// The Spark element access for kind != 0. arg0 is the array column and arg1 the INT subscript column, both already
// unfolded to num_rows rows by the caller (exactly the state of ArrayElementExpr::evaluate_checked right before the
// baseline `if (_check_is_out_of_bounds)`). Returns the nullable element column, or the Spark error status
// (INVALID_ARRAY_INDEX, INVALID_ARRAY_INDEX_IN_ELEMENT_AT, INVALID_INDEX_OF_ZERO). Defined in
// spark_array_access.cpp (WP2).
//
// Native: the caller tests `kind != 0` once per chunk; kind is 0 for every native node, so this is never called.
StatusOr<ColumnPtr> evaluate_array_element(int8_t kind, const ColumnPtr& arg0, const ColumnPtr& arg1,
                                           size_t num_rows);

// ----------------------------------------------- compound_predicate.cpp, condition_expr.cpp, case_expr.cpp (B8-B10)

// The row-selective (lazy) evaluation of each conditional operator. They are not templates: the result is built
// with ColumnHelper::create_column(node->type(), ...) and the children are read through node->children(), so one
// definition serves every LogicalType instantiation. Defined in spark_lazy_eval.cpp (WP2), moved from the private
// _evaluate_lazy / evaluate_case_lazy / evaluate_no_case_lazy members (mechanical replacement: each function opens
// with `const std::vector<Expr*>& children = node->children();`, then `_children` becomes `children` and
// `this->type()` becomes `node->type()`; the list is audit-b5a-hooks.md section 2.2).
StatusOr<ColumnPtr> lazy_and(const Expr* node, ExprContext* context, Chunk* chunk);
StatusOr<ColumnPtr> lazy_or(const Expr* node, ExprContext* context, Chunk* chunk);
StatusOr<ColumnPtr> lazy_ifnull(const Expr* node, ExprContext* context, Chunk* chunk);
StatusOr<ColumnPtr> lazy_if(const Expr* node, ExprContext* context, Chunk* chunk);
StatusOr<ColumnPtr> lazy_coalesce(const Expr* node, ExprContext* context, Chunk* chunk);
StatusOr<ColumnPtr> lazy_case(const Expr* node, ExprContext* context, Chunk* chunk, bool has_case_expr,
                              bool has_else_expr);

// The gate of COALESCE (first = 1) and CASE (first = 0): some child from `first` on may raise. The former inline
// loop `might_raise = might_raise || child->may_raise_error()` stopped calling may_raise_error() at the first true
// as well, and may_raise_error() has no side effect, so the result and the calls made are the same.
//
// Native: computed once per node by ConditionalGate (prepare time), never per chunk.
inline bool children_may_raise(const Expr& node, size_t first) {
    const std::vector<Expr*>& children = node.children();
    for (size_t i = first; i < children.size(); ++i) {
        if (children[i]->may_raise_error()) {
            return true;
        }
    }
    return false;
}

// The gate of AND, OR and IFNULL: the right child may raise. The size check only matters for a malformed node,
// on which the former per-chunk `_children[1]->may_raise_error()` read out of bounds.
inline bool right_child_may_raise(const Expr& node) {
    const std::vector<Expr*>& children = node.children();
    return children.size() > 1 && children[1]->may_raise_error();
}

// The gate of IF: the THEN or the ELSE child may raise (the condition is always evaluated on every row).
inline bool if_branches_may_raise(const Expr& node) {
    const std::vector<Expr*>& children = node.children();
    return children.size() > 2 && (children[1]->may_raise_error() || children[2]->may_raise_error());
}

// The gate of one conditional node, decided once instead of per chunk (audit-b5a-hooks.md section 4).
//
// The value is one of the gate functions above. It depends only on the children's cached may_raise_error(), which
// is fixed once the tree is built (the ANSI eval_mode is a literal child, see compute_may_raise_error()), so the
// node decides it in prepare(), after its children are prepared: `_spark_gate.set(<gate>(*this))`. A node that is
// evaluated without prepare() (the BE unit tests, a parent whose prepare() skips a child) starts unknown and
// decides it on its first evaluation with a chunk through resolve().
//
// The per-chunk use is
//     if (UNLIKELY(_spark_gate.maybe_open())) { return _evaluate_spark(context, chunk); }
//     return _evaluate_eager(context, chunk);
// where _evaluate_spark() is an ALWAYS_NOINLINE member holding the former gate test and hook call:
//     if (chunk != nullptr && _spark_gate.resolve([this] { return <gate>(*this); })) { return <hook>; }
//     return _evaluate_eager(context, chunk);
// so the native dialect reads one byte per chunk, never calls may_raise_error() and never walks the children, and
// the hook's template instantiation stays out of the native evaluate_checked().
//
// The state is atomic because the tree is shared by every clone of its ExprContext (ExprContext::clone() keeps
// _root): an unprepared node may be resolved by two threads at once, and both store the same value. A copy
// (Expr::clone(), used by Expr::copy() before it appends the new children) starts unknown again.
class ConditionalGate {
public:
    ConditionalGate() = default;
    ConditionalGate(const ConditionalGate&) noexcept {}
    ConditionalGate& operator=(const ConditionalGate&) = delete;

    void set(bool open) { _state.store(open ? kOpen : kClosed, std::memory_order_relaxed); }

    // False only once the gate is decided closed: after set(false), or after a resolve() that returned false.
    bool maybe_open() const { return _state.load(std::memory_order_relaxed) != kClosed; }

    // The decided value; an unknown gate is decided now with `compute` (the gate function of the node).
    template <class Compute>
    bool resolve(Compute&& compute) {
        const int8_t state = _state.load(std::memory_order_relaxed);
        if (state != kUnknown) {
            return state == kOpen;
        }
        const bool open = compute();
        set(open);
        return open;
    }

private:
    static constexpr int8_t kUnknown = -1;
    static constexpr int8_t kClosed = 0;
    static constexpr int8_t kOpen = 1;
    std::atomic<int8_t> _state{kUnknown};
};

// Eager first, lazy only when the eager attempt reports a row error (N26 item 5), for an operator whose selected
// branch may raise. `eager` is the operator's baseline evaluation (`[&] { return _evaluate_eager(context, ptr); }`).
// Precondition: the caller's gate held (chunk != nullptr and the gate child may_raise_error()). The body is the
// former call `evaluate_eager_or_lazy(node, true, eager, lazy)`, so the nesting depth, the counters of
// selective_eval.h and the nondeterministic and slot-free exits are unchanged.
//
// Native: never called. The caller's per-chunk gate is ConditionalGate::maybe_open(), one byte decided closed at
// prepare time for the native dialect, and the caller then returns `_evaluate_eager(context, ptr)`, the baseline
// body.
template <class Eager>
StatusOr<ColumnPtr> evaluate_and(const Expr* node, ExprContext* context, Chunk* chunk, Eager&& eager) {
    return evaluate_eager_or_lazy(node, true, std::forward<Eager>(eager),
                                  [&] { return lazy_and(node, context, chunk); });
}

template <class Eager>
StatusOr<ColumnPtr> evaluate_or(const Expr* node, ExprContext* context, Chunk* chunk, Eager&& eager) {
    return evaluate_eager_or_lazy(node, true, std::forward<Eager>(eager),
                                  [&] { return lazy_or(node, context, chunk); });
}

template <class Eager>
StatusOr<ColumnPtr> evaluate_ifnull(const Expr* node, ExprContext* context, Chunk* chunk, Eager&& eager) {
    return evaluate_eager_or_lazy(node, true, std::forward<Eager>(eager),
                                  [&] { return lazy_ifnull(node, context, chunk); });
}

template <class Eager>
StatusOr<ColumnPtr> evaluate_if(const Expr* node, ExprContext* context, Chunk* chunk, Eager&& eager) {
    return evaluate_eager_or_lazy(node, true, std::forward<Eager>(eager),
                                  [&] { return lazy_if(node, context, chunk); });
}

template <class Eager>
StatusOr<ColumnPtr> evaluate_coalesce(const Expr* node, ExprContext* context, Chunk* chunk, Eager&& eager) {
    return evaluate_eager_or_lazy(node, true, std::forward<Eager>(eager),
                                  [&] { return lazy_coalesce(node, context, chunk); });
}

template <class Eager>
StatusOr<ColumnPtr> evaluate_case(const Expr* node, ExprContext* context, Chunk* chunk, bool has_case_expr,
                                  bool has_else_expr, Eager&& eager) {
    return evaluate_eager_or_lazy(node, true, std::forward<Eager>(eager),
                                  [&] { return lazy_case(node, context, chunk, has_case_expr, has_else_expr); });
}

// ------------------------------------------------------------------- exec/olap_scan_prepare.cpp (5a r1, R1-1)

// A scan conjunct that may raise a Spark ANSI error stays out of every storage predicate pushdown: it is not
// normalized into a column predicate or a scan key, not pushed down as a ColumnExprPredicate (late
// materialization, zone map, dictionary and bitmap filtering), and a compound conjunct containing it is not split
// into child builders. The whole conjunct is left in the not-push-down conjuncts and is evaluated after the scan
// by the lazy conditional operators, which keep the Spark short circuit.
//
// Why: the FE merges the guards and the raising items into one AND (audit-b5a-conjuncts.md); the compound
// normalization used to hand its children to a child builder one by one, so a single-column raising child became
// a ColumnExprPredicate evaluated over every row read, outside its guard (`where a <> 0 and 10 div a > 1` raised
// DIVIDE_BY_ZERO on an OLAP table). The guard copies the FE puts in front are separate conjuncts without a raising
// function, so they are still normalized and keep the zone map and short key pruning.
//
// may_raise_error() covers the whole subtree (a parent of a raising node may raise), so testing the root of each
// conjunct is enough: the child builders of a non-raising compound never see a raising child.
//
// Native: may_raise_error() is false for every native expression (compute_may_raise_error() only knows the Spark
// function names), so nothing is kept out and the builder runs its baseline code. The cost is one cached
// may_raise_error() per conjunct per parse_conjuncts() call, at scan prepare time, never per chunk or per row.
inline bool keep_out_of_storage_pushdown(const Expr& root) {
    return root.may_raise_error();
}

// The RAII form used by ChunkPredicateBuilder::parse_conjuncts(). The constructor marks the kept-out conjuncts in
// the builder's normalized flags with kKeptOut, so every normalization step skips them (each one starts with
// `if (_normalized_exprs[i]) continue;`). restore(), also run by the destructor so that an early error return
// cleans up, clears the marks back to 0 before the builder reports what it normalized: a kept-out conjunct then
// reads as not normalized and stays in ScanConjunctsManager::get_not_push_down_conjuncts(), and a child builder
// holding one reports that not all of its children are normalized. Only flags that were 0 are marked, and only
// flags still holding kKeptOut are cleared.
//
// `Boxed` is BoxedExpr or BoxedExprContext of exec/olap_scan_prepare.h: root() returns the conjunct root as the
// normalization steps see it (the child of a DictMappingExpr).
//
// Native: nothing is marked, `_marked` stays empty (no allocation) and restore() is a no-op.
class StoragePushdownKeepOut {
public:
    static constexpr uint8_t kKeptOut = 2;

    template <class Boxed>
    StoragePushdownKeepOut(const std::vector<Boxed>& exprs, std::vector<uint8_t>* normalized)
            : _normalized(normalized) {
        const size_t n = std::min(exprs.size(), normalized->size());
        for (size_t i = 0; i < n; ++i) {
            if ((*normalized)[i] == 0 && keep_out_of_storage_pushdown(*exprs[i].root())) {
                (*normalized)[i] = kKeptOut;
                _marked.push_back(i);
            }
        }
    }
    ~StoragePushdownKeepOut() { restore(); }

    StoragePushdownKeepOut(const StoragePushdownKeepOut&) = delete;
    StoragePushdownKeepOut& operator=(const StoragePushdownKeepOut&) = delete;

    void restore() {
        for (size_t i : _marked) {
            if ((*_normalized)[i] == kKeptOut) {
                (*_normalized)[i] = 0;
            }
        }
        _marked.clear();
    }

    size_t num_kept_out() const { return _marked.size(); }

private:
    std::vector<uint8_t>* _normalized;
    std::vector<size_t> _marked;
};

// ------------------------------------------------------------------------------- function_context.cpp (B13)
// Unchanged: FunctionContext::set_error() keeps calling spark_suppress_function_context_error() of
// exprs/spark_error_suppression.h. It runs only when an error is set and reads one thread_local depth.

// ------------------------------------------------------------------------------------- array_agg.h (B3b)
// No hook: the window result branch is wrapped in `if constexpr (SkipNull)` (SkipNull is true only for
// spark_collect_list / spark_collect_set), so the native instantiation (SkipNull = false) compiles to the baseline
// get_values().

} // namespace starrocks::spark_hooks
