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

#include <algorithm>
#include <cstdint>
#include <memory>
#include <string>
#include <vector>

#include "column/chunk.h"
#include "column/column.h"
#include "column/column_helper.h"
#include "column/const_column.h"
#include "common/statusor.h"
#include "exprs/expr.h"
#include "exprs/expr_context.h"
#include "exprs/function_context.h"
#include "exprs/spark_error_suppression.h"
#include "exprs/spark_errors.h"
#include "gutil/casts.h"
#include "runtime/exception.h"

namespace starrocks {

#ifdef BE_TEST
// Test-only observability for the eager-first evaluation (N26 item 5): how often the eager path ran, how often
// it fell back to the lazy one, and a switch that reproduces the previous always-lazy strategy so one test can
// assert the difference (red) without a second build. None of them exists in a release build.
inline int64_t& spark_conditional_eager_evaluation_count() {
    static thread_local int64_t count = 0;
    return count;
}

inline int64_t& spark_conditional_lazy_fallback_count() {
    static thread_local int64_t count = 0;
    return count;
}

inline bool& spark_conditional_disable_eager_for_test() {
    static thread_local bool disable = false;
    return disable;
}
#endif

// True when some branch of this operator can raise but reads no slot (Spark's slot-free `1 / 0`). The
// row-selective path cannot compact such a branch (there is no smaller input), so an eager attempt would raise
// and the lazy path would then evaluate the very same branch again for whichever row selects it. Nothing is
// masked either way, so the operator goes straight to the lazy path and keeps the branch unevaluated when no
// row selects it.
inline bool conditional_has_slot_free_raising_branch(const Expr* node) {
    std::vector<SlotId> slot_ids;
    for (const Expr* child : node->children()) {
        if (!child->may_raise_error()) {
            continue;
        }
        slot_ids.clear();
        child->get_slot_ids(&slot_ids);
        if (slot_ids.empty()) {
            return true;
        }
    }
    return false;
}

// Eager first, lazy only when the eager attempt reports a row error (phase 2 batch 4, N26 item 5).
//
// `may_raise` is true when a branch the conditional operator selects per row contains a function that can
// raise. Such an operator evaluates the whole chunk eagerly first, exactly as it does for a subtree that cannot
// raise; only when that attempt fails with a row-level Spark error, or reports an error through the
// FunctionContext only, does the chunk run through the existing lazy path, which evaluates each branch only on
// the rows the operator selects. An error on a row no branch selects therefore disappears, while an error on a
// selected row is reported again by the lazy path. Four cases never retry:
//   * a subtree containing rand/uuid/... takes the lazy path from the start, because a second evaluation would
//     draw different values;
//   * a raising branch that reads no slot cannot be compacted, so an eager attempt would only evaluate it once
//     more (conditional_has_slot_free_raising_branch);
//   * a status that is not a row-level Spark error (an internal error, a cancellation, ...) is a genuine
//     failure and is returned unchanged (spark_status_is_row_error);
//   * RuntimeException is how raise_error() and some casts report a row error, so it falls back like a row
//     error; any other exception is a bug and propagates.
// Conditionals nest (`case ... then if(...)`): only the outermost one of a subtree retries. An operator that
// finds an attempt already open on this thread evaluates eagerly once and lets the enclosing operator decide,
// so at most one FunctionContextErrorSuppression opened by this function is alive per thread.
// While the eager attempt runs, FunctionContext::set_error() only records the error (see
// FunctionContextErrorSuppression / spark_error_suppression.h): a discarded attempt leaves neither the context
// nor the RuntimeState with a latched error. An attempt is kept only when it both succeeded and recorded no
// error; a genuine error is returned after replaying its records, so the native side effects are unchanged.
template <class Eager, class Lazy>
StatusOr<ColumnPtr> evaluate_eager_or_lazy(const Expr* node, bool may_raise, Eager&& eager, Lazy&& lazy) {
    if (!may_raise) {
        return eager();
    }
    if (node->subtree_is_nondeterministic()) {
        return lazy();
    }
    if (conditional_has_slot_free_raising_branch(node)) {
        return lazy();
    }
    if (spark_error_suppression_depth > 0) {
        // An enclosing conditional is already running its own eager attempt on this thread. This operator
        // then evaluates eagerly and nothing else: whatever it reports (a status, an exception, or an error
        // recorded on a function context) makes the enclosing attempt fall back, and the enclosing lazy path
        // evaluates this operator again with no attempt open, where it decides for itself. Retrying here as
        // well would only repeat work the enclosing operator is about to discard, and it would double the
        // cost at every nesting level (2^depth evaluations of the innermost branch for one chunk).
        return eager();
    }
#ifdef BE_TEST
    if (spark_conditional_disable_eager_for_test()) {
        return lazy();
    }
    ++spark_conditional_eager_evaluation_count();
#endif
    FunctionContextErrorSuppression suppression;
    bool attempt_finished = false;
    try {
        StatusOr<ColumnPtr> result = eager();
        auto recorded = suppression.finish();
        attempt_finished = true;
        if (result.ok() && recorded.empty()) {
            return result;
        }
        if (!result.ok() && !spark_status_is_row_error(result.status())) {
            // A genuine failure is not retried: it is returned unchanged, with the errors the attempt latched
            // on its function contexts replayed so the RuntimeState sees them as before.
            replay_suppressed_function_context_errors(recorded);
            return result;
        }
    } catch (const RuntimeException&) {
        // A row the operator does not select may be responsible; the lazy path decides.
    }
    if (!attempt_finished) {
        suppression.finish();
    }
#ifdef BE_TEST
    ++spark_conditional_lazy_fallback_count();
#endif
    return lazy();
}

// Row-selective expression evaluation shared by the conditional expressions (phase 2 batch 4, T4).
//
// A branch of AND/OR/IF/IFNULL/COALESCE/CASE only has to run on the rows the operator actually selects.
// When that branch can raise an error, evaluating it on the whole chunk would raise for rows the operator
// never selects, so the operator compacts the input to `rows`, evaluates the branch on the compact chunk,
// and scatters the result back into the full-length column.
//
// Contract (both functions):
//   * `rows` is ascending and every index is < chunk->num_rows().
//   * The child sees a chunk that contains only the slots Expr::get_slot_ids() reports, each column
//     holding exactly `rows.size()` rows in `rows` order. A child that reads no slot sees an empty chunk.
//   * The returned column holds exactly `rows.size()` rows. `scatter_into` copies it back into `dst`,
//     which holds chunk->num_rows() rows.
//   * An empty `rows` never evaluates the branch, whether or not it reads a slot: it always yields an
//     empty typed column. The caller must never fall back to the whole chunk there, because a branch that
//     reads no slot can still raise (`1 / 0`), and no row selected it.
//   * For a non-empty `rows`, `evaluate_on_rows` returns nullptr when the branch reads no slot. The caller
//     may then evaluate the branch on the whole chunk: some row did select it, so raising there is correct.
//   * Fast path: a full selection evaluates the branch on the original chunk.
//   * A slot the chunk does not carry but its MissingColumnProvider can provide (a lazily read column of the
//     parquet reader, LazyMaterializationContext) is a present slot: the provider materializes the whole
//     column and the selected rows are gathered from it like from a carried column (phase 2 batch 10, R1). It
//     is not a slot the expression supplies itself; leaving it out made the compact chunk miss the column
//     ("slot_id N not found"), or, with no other slot, sent the branch back to the whole chunk and the error
//     of a row nobody selected came back. A provider error is returned. The compact chunk has no provider:
//     its columns are all materialized. The full-selection fast path needs nothing: ColumnRef asks the
//     provider of the original chunk itself.

inline StatusOr<ColumnPtr> evaluate_on_rows(ExprContext* context, Expr* expr, Chunk* chunk,
                                            const std::vector<uint32_t>& rows) {
    if (expr == nullptr || chunk == nullptr) {
        return ColumnPtr(nullptr);
    }

    std::vector<SlotId> slot_ids;
    expr->get_slot_ids(&slot_ids);
    std::sort(slot_ids.begin(), slot_ids.end());
    slot_ids.erase(std::unique(slot_ids.begin(), slot_ids.end()), slot_ids.end());

    // A reported slot that the chunk does not carry is supplied by the expression itself (a lambda
    // argument, a hoisted common sub expression); gathering it is neither possible nor needed. A lazily read
    // column is not such a slot: the chunk's MissingColumnProvider supplies it (see the contract above).
    MissingColumnProvider* provider = chunk->missing_column_provider();
    std::vector<SlotId> present;
    present.reserve(slot_ids.size());
    for (SlotId slot_id : slot_ids) {
        if (chunk->is_slot_exist(slot_id) || (provider != nullptr && provider->can_provide(slot_id))) {
            present.push_back(slot_id);
        }
    }

    if (rows.empty()) {
        // Nothing is selected: never evaluate the branch, even when it reads no slot. A slot-free branch
        // can still raise (`1 / 0`), and the caller must not fall back to the whole chunk for it, so the
        // empty column is returned unconditionally.
        return ColumnHelper::create_column(expr->type(), expr->is_nullable());
    }

    if (present.empty()) {
        // No row-dependent input: the caller falls back to the whole-chunk evaluation. Some row selected
        // the branch, so raising there matches Spark.
        return ColumnPtr(nullptr);
    }

    const size_t num_rows = chunk->num_rows();
    if (rows.size() == num_rows) {
        // Strictly ascending and as long as the chunk: the selection is the whole chunk.
        return expr->evaluate_checked(context, chunk);
    }

    auto sub_chunk = std::make_unique<Chunk>();
    sub_chunk->reserve(rows.size());
    for (SlotId slot_id : present) {
        ColumnPtr provided;
        if (!chunk->is_slot_exist(slot_id)) {
            // a lazily read column: materialized by the provider, then gathered like a carried one
            ASSIGN_OR_RETURN(provided, provider->provide(slot_id));
            if (provided == nullptr) {
                return Status::InternalError("the missing column provider returned no column for slot_id " +
                                             std::to_string(slot_id));
            }
            DCHECK(provided->is_constant() || provided->size() == num_rows);
        }
        const ColumnPtr& src = provided != nullptr ? provided : chunk->get_column_by_slot_id(slot_id);
        if (src->is_constant()) {
            // A constant slot stays a constant of the compact length. It must not go through
            // ColumnHelper::unpack_and_duplicate_const_column(): that helper resizes the data column of the
            // ConstColumn it is given, and this one belongs to the caller's chunk.
            MutableColumnPtr dst = src->clone();
            dst->resize(rows.size());
            sub_chunk->append_column(std::move(dst), slot_id);
            continue;
        }
        MutableColumnPtr dst = src->clone_empty();
        dst->reserve(rows.size());
        dst->append_selective(*src, rows.data(), 0, static_cast<uint32_t>(rows.size()));
        sub_chunk->append_column(std::move(dst), slot_id);
    }
    return expr->evaluate_checked(context, sub_chunk.get());
}

inline void scatter_into(Column* dst, const Column& compact, const std::vector<uint32_t>& rows) {
    if (dst == nullptr) {
        return;
    }
    if (rows.empty()) {
        return;
    }
    if (compact.is_constant()) {
        // update_rows() reads one source row per entry of `rows`, so the constant is materialized to that
        // length first. The copy keeps the caller's column untouched (the unpack helper resizes the data
        // column of the ConstColumn it is given); handing it the bare data column would return it unchanged,
        // one row long.
        MutableColumnPtr duplicated = ColumnHelper::unpack_and_duplicate_const_column(rows.size(), compact.clone());
        dst->update_rows(*duplicated, rows.data());
        return;
    }
    DCHECK_EQ(compact.size(), rows.size());
    dst->update_rows(compact, rows.data());
}

} // namespace starrocks
