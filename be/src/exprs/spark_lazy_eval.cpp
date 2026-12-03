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

// The row-selective (lazy) evaluation of the conditional expressions in the Spark ANSI dialect (phase 2 batch 4,
// T4; moved here in batch 5a, B8-B10). The native operators call these only through the eager-first templates of
// spark_dialect_hooks.h, and only when a branch they select per row may raise.
//
// Each function was a private member of its operator; the move is mechanical (audit-b5a-hooks.md section 2.2):
//   * the member becomes a free function taking `const Expr* node`, and its body opens with
//     `const std::vector<Expr*>& children = node->children();`;
//   * `_children` becomes `children`, `this->type()` becomes `node->type()`;
//   * CASE: `_has_else_expr` becomes the parameter `has_else_expr`, `_assemble_lazy(...)` becomes
//     `assemble_case_lazy(node, ...)`, and the nested struct LazyBranch moves into the anonymous namespace;
//   * the second stage of IFNULL and IF (`_evaluate_lazy(context, chunk, column)`) becomes
//     `evaluate_ifnull_lazy` / `evaluate_if_lazy` in the anonymous namespace.
// The file-local helpers of the three native files (collect_*_rows, combine_*, evaluate_condition_branch,
// evaluate_case_branch) and the AND/OR null and value implementations are moved or copied unchanged.

#include <cstdint>
#include <vector>

#include "column/chunk.h"
#include "column/column_builder.h"
#include "column/column_helper.h"
#include "column/column_viewer.h"
#include "exprs/binary_function.h"
#include "exprs/spark_dialect_hooks.h"

namespace starrocks::spark_hooks {

namespace {

// The rows the right branch of AND has to be evaluated on: the left side is TRUE or NULL there. A FALSE
// left side short-circuits the row. The mask is the same as the three-valued logic below: NULL does not
// short-circuit, because `NULL AND FALSE` is FALSE and `NULL AND TRUE` still needs the right value.
std::vector<uint32_t> collect_and_rows(const ColumnPtr& left, size_t num_rows) {
    ColumnViewer<TYPE_BOOLEAN> viewer(left);
    std::vector<uint32_t> rows;
    rows.reserve(num_rows);
    for (size_t row = 0; row < num_rows; ++row) {
        if (viewer.is_null(row) || viewer.value(row)) {
            rows.push_back(static_cast<uint32_t>(row));
        }
    }
    return rows;
}

// The rows the right branch of OR has to be evaluated on: the left side is FALSE or NULL there. A TRUE
// left side short-circuits the row; NULL does not, because `NULL OR FALSE` is still NULL.
std::vector<uint32_t> collect_or_rows(const ColumnPtr& left, size_t num_rows) {
    ColumnViewer<TYPE_BOOLEAN> viewer(left);
    std::vector<uint32_t> rows;
    rows.reserve(num_rows);
    for (size_t row = 0; row < num_rows; ++row) {
        if (viewer.is_null(row) || !viewer.value(row)) {
            rows.push_back(static_cast<uint32_t>(row));
        }
    }
    return rows;
}

// `right` holds one row per entry of `selected`, in the same order; the rows the left side already decided
// are consumed by the left viewer and never read from it.
ColumnPtr combine_and(const ColumnPtr& left, const ColumnPtr& right, size_t num_rows) {
    ColumnViewer<TYPE_BOOLEAN> left_viewer(left);
    ColumnViewer<TYPE_BOOLEAN> right_viewer(right);
    ColumnBuilder<TYPE_BOOLEAN> builder(num_rows);
    size_t position = 0;
    for (size_t row = 0; row < num_rows; ++row) {
        if (left_viewer.is_null(row)) {
            // NULL AND x: NULL when x is TRUE or NULL, FALSE when x is FALSE.
            if (right_viewer.is_null(position) || right_viewer.value(position)) {
                builder.append_null();
            } else {
                builder.append(false);
            }
            ++position;
        } else if (left_viewer.value(row)) {
            if (right_viewer.is_null(position)) {
                builder.append_null();
            } else {
                builder.append(right_viewer.value(position));
            }
            ++position;
        } else {
            builder.append(false);
        }
    }
    return builder.build(false);
}

ColumnPtr combine_or(const ColumnPtr& left, const ColumnPtr& right, size_t num_rows) {
    ColumnViewer<TYPE_BOOLEAN> left_viewer(left);
    ColumnViewer<TYPE_BOOLEAN> right_viewer(right);
    ColumnBuilder<TYPE_BOOLEAN> builder(num_rows);
    size_t position = 0;
    for (size_t row = 0; row < num_rows; ++row) {
        if (left_viewer.is_null(row)) {
            // NULL OR x: TRUE when x is TRUE, NULL when x is FALSE or NULL.
            if (!right_viewer.is_null(position) && right_viewer.value(position)) {
                builder.append(true);
            } else {
                builder.append_null();
            }
            ++position;
        } else if (left_viewer.value(row)) {
            builder.append(true);
        } else {
            if (right_viewer.is_null(position)) {
                builder.append_null();
            } else {
                builder.append(right_viewer.value(position));
            }
            ++position;
        }
    }
    return builder.build(false);
}

// Copied from compound_predicate.cpp (the native operators keep their own): the lazy AND/OR fall back to the
// whole-chunk combination when the right branch reads no slot.
/**
 * IS NULL AND IS NULL = IS NULL
 * IS NOT NULL AND IS NOT NULL = IS NOT NULL
 * TRUE AND IS NULL = IS NULL
 * FALSE AND IS NULL = IS NOT NULL(FALSE)
 */
DEFINE_LOGIC_NULL_BINARY_FUNCTION_WITH_IMPL(AndNullImpl, l_value, l_null, r_value, r_null) {
    return (l_null & r_null) | (r_null & (l_null ^ l_value)) | (l_null & (r_null ^ r_value));
}

DEFINE_BINARY_FUNCTION_WITH_IMPL(AndImpl, l_value, r_value) {
    return l_value & r_value;
}

// The value under a NULL row is undefined; see compound_predicate.cpp.
DEFINE_LOGIC_NULL_BINARY_FUNCTION_WITH_IMPL(AndNullableImpl, l_value, l_null, r_value, r_null) {
    return l_value & r_value;
}

/**
 * IS NULL OR IS NULL = IS NULL
 * IS NOT NULL OR IS NOT NULL = IS NOT NULL
 * TRUE OR NULL = IS NOT NULL(TRUE)
 * FALSE OR IS NULL = IS NULL
 */
DEFINE_LOGIC_NULL_BINARY_FUNCTION_WITH_IMPL(OrNullImpl, l_value, l_null, r_value, r_null) {
    return (l_null & r_null) | (r_null & (r_null ^ l_value)) | (l_null & (l_null ^ r_value));
}

DEFINE_BINARY_FUNCTION_WITH_IMPL(OrImpl, l_value, r_value) {
    return l_value | r_value;
}

DEFINE_LOGIC_NULL_BINARY_FUNCTION_WITH_IMPL(OrNullableImpl, l_value, l_null, r_value, r_null) {
    return (l_value & (l_null - 1)) | (r_value & (r_null - 1));
}

// The values of one branch, |length| rows of the expression type. A branch that is NULL on every row (a NULL
// literal, or a function that returned ColumnHelper::create_const_null_column) holds a Nullable(Int8Column)
// whatever the expression type, so it is not unpacked but replaced by |length| NULL of the expression type: the
// assembly appends a branch to a result of node->type(), and NullableColumn::append reads the data column of a
// nullable source as that type (sr-fork-review d-be.md D-1, an out of bounds read or a crash on VARCHAR).
ColumnPtr branch_values(const Expr* node, size_t length, const ColumnPtr& column) {
    if (column->only_null()) {
        MutableColumnPtr nulls = ColumnHelper::create_column(node->type(), true);
        nulls->append_nulls(length);
        return std::move(nulls);
    }
    return ColumnHelper::unpack_and_duplicate_const_column(length, column);
}

// Evaluate one branch on |rows| when it can raise, so the rows the operator did not select never reach the
// raising function. An empty |rows| yields an empty column and never evaluates the branch. Otherwise, a
// branch that reads no slot is evaluated on the whole chunk as before: a row did select it.
// Returns the resulting column and sets |compacted| when it holds one row per entry of |rows|.
StatusOr<ColumnPtr> evaluate_condition_branch(ExprContext* context, Chunk* chunk, Expr* expr,
                                              const std::vector<uint32_t>& rows, bool* compacted) {
    *compacted = false;
    if (expr->may_raise_error()) {
        ASSIGN_OR_RETURN(auto compact, evaluate_on_rows(context, expr, chunk, rows));
        if (compact != nullptr) {
            *compacted = true;
            return compact;
        }
    }
    return expr->evaluate_checked(context, chunk);
}

// Evaluate one WHEN/THEN/ELSE of a CASE on |rows| when it can raise, so a row the CASE does not select
// never reaches the raising function. An empty |rows| yields an empty column and never evaluates the
// branch, even when the branch reads no slot (a slot-free branch such as `1 / 0` can still raise).
// Otherwise, a branch that reads no slot is evaluated on the whole chunk as before: a row did select it.
// Returns the column and sets |compacted| when it holds one row per entry of |rows|, in the same ascending
// order.
StatusOr<ColumnPtr> evaluate_case_branch(ExprContext* context, Chunk* chunk, Expr* expr,
                                         const std::vector<uint32_t>& rows, bool* compacted) {
    *compacted = false;
    if (expr->may_raise_error()) {
        ASSIGN_OR_RETURN(auto compact, evaluate_on_rows(context, expr, chunk, rows));
        if (compact != nullptr) {
            *compacted = true;
            return compact;
        }
    }
    return expr->evaluate_checked(context, chunk);
}

// One selected arm of a lazily evaluated CASE. |column| either holds the whole chunk (|compacted| is
// false) or only the rows the arm owns, in ascending order (|compacted| is true). |length| is the number
// of value rows the column holds once a const column is unpacked.
struct LazyBranch {
    ColumnPtr column;
    bool compacted = false;
    size_t length = 0;
};

// Assemble a full-length result from the arms recorded in |branches|. |owner| maps a row to its arm, or
// -1 when no arm (and no ELSE) matched, and |position| is the row's index inside that arm's column.
// |unmatched_is_null| says whether the -1 rows have to become NULL.
ColumnPtr assemble_case_lazy(const Expr* node, std::vector<LazyBranch>& branches, const std::vector<int32_t>& owner,
                             const std::vector<uint32_t>& position, size_t num_rows, bool unmatched_is_null) {
    bool result_nullable = unmatched_is_null;
    for (LazyBranch& branch : branches) {
        if (branch.column->is_nullable() || branch.column->only_null()) {
            result_nullable = true;
        }
        branch.column = branch_values(node, branch.length, branch.column);
    }

    MutableColumnPtr result = ColumnHelper::create_column(node->type(), result_nullable);
    result->reserve(num_rows);
    for (size_t row = 0; row < num_rows; ++row) {
        if (owner[row] < 0) {
            result->append_nulls(1);
        } else {
            result->append(*branches[owner[row]].column, position[row], 1);
        }
    }
    return result;
}

// CASE operand WHEN ... THEN ... [ELSE ...] END, evaluated lazily.
//
// The operand is compared on every row and is never short-circuited, so it is evaluated for the whole
// chunk. A WHEN value only has to be compared for the rows no earlier WHEN claimed, and a THEN only
// runs on the rows its WHEN claimed. A null operand matches no WHEN and falls through to the ELSE.
StatusOr<ColumnPtr> evaluate_case_lazy(const Expr* node, ExprContext* context, Chunk* chunk, bool has_else_expr) {
    const std::vector<Expr*>& children = node->children();
    const size_t num_rows = chunk->num_rows();
    const int loop_end = children.size() - 1;

    ColumnPtr operand_column;
    ASSIGN_OR_RETURN(operand_column, children[0]->evaluate_checked(context, chunk));
    ColumnPtr operand = ColumnHelper::unpack_and_duplicate_const_column(num_rows, operand_column);
    const Column* operand_data = ColumnHelper::get_data_column(operand.get());

    std::vector<int32_t> owner(num_rows, -1);
    std::vector<uint32_t> position(num_rows, 0);
    std::vector<LazyBranch> branches;
    std::vector<uint32_t> remaining(num_rows);
    for (size_t row = 0; row < num_rows; ++row) {
        remaining[row] = static_cast<uint32_t>(row);
    }

    for (int i = 1; i < loop_end && !remaining.empty(); i += 2) {
        bool when_compacted = false;
        ColumnPtr when_column;
        ASSIGN_OR_RETURN(when_column,
                         evaluate_case_branch(context, chunk, children[i], remaining, &when_compacted));
        // Materialize both comparison sides: Column::equals() down-casts its right side and assumes a
        // const left side, neither of which holds when a side is a ConstColumn over the whole chunk.
        ColumnPtr when_values = ColumnHelper::unpack_and_duplicate_const_column(
                when_compacted ? remaining.size() : num_rows, when_column);

        std::vector<uint32_t> owned;
        std::vector<uint32_t> next;
        owned.reserve(remaining.size());
        next.reserve(remaining.size());
        for (size_t k = 0; k < remaining.size(); ++k) {
            const uint32_t row = remaining[k];
            const size_t when_position = when_compacted ? k : row;
            if (!operand->is_null(row) &&
                when_values->equals(when_position, *operand_data, row, false) == Column::EQUALS_TRUE) {
                owned.push_back(row);
            } else {
                next.push_back(row);
            }
        }
        if (!owned.empty()) {
            bool then_compacted = false;
            ColumnPtr then_column;
            ASSIGN_OR_RETURN(then_column,
                             evaluate_case_branch(context, chunk, children[i + 1], owned, &then_compacted));
            const auto branch = static_cast<int32_t>(branches.size());
            for (size_t j = 0; j < owned.size(); ++j) {
                owner[owned[j]] = branch;
                position[owned[j]] = static_cast<uint32_t>(then_compacted ? j : owned[j]);
            }
            branches.push_back(LazyBranch{std::move(then_column), then_compacted,
                                          then_compacted ? owned.size() : num_rows});
        }
        remaining.swap(next);
    }

    if (!remaining.empty() && has_else_expr) {
        bool else_compacted = false;
        ColumnPtr else_column;
        ASSIGN_OR_RETURN(else_column,
                         evaluate_case_branch(context, chunk, children.back(), remaining, &else_compacted));
        const auto branch = static_cast<int32_t>(branches.size());
        for (size_t k = 0; k < remaining.size(); ++k) {
            owner[remaining[k]] = branch;
            position[remaining[k]] = static_cast<uint32_t>(else_compacted ? k : remaining[k]);
        }
        branches.push_back(
                LazyBranch{std::move(else_column), else_compacted, else_compacted ? remaining.size() : num_rows});
    }

    return assemble_case_lazy(node, branches, owner, position, num_rows, !has_else_expr && !remaining.empty());
}

// CASE WHEN cond THEN ... [ELSE ...] END, evaluated lazily.
//
// A WHEN only has to be tested on the rows no earlier WHEN claimed, and a THEN only runs on the rows its
// WHEN claimed. The ELSE runs on whatever is left, if anything is left.
StatusOr<ColumnPtr> evaluate_no_case_lazy(const Expr* node, ExprContext* context, Chunk* chunk, bool has_else_expr) {
    const std::vector<Expr*>& children = node->children();
    const size_t num_rows = chunk->num_rows();
    const int loop_end = children.size() - 1;

    std::vector<int32_t> owner(num_rows, -1);
    std::vector<uint32_t> position(num_rows, 0);
    std::vector<LazyBranch> branches;
    std::vector<uint32_t> remaining(num_rows);
    for (size_t row = 0; row < num_rows; ++row) {
        remaining[row] = static_cast<uint32_t>(row);
    }

    for (int i = 0; i < loop_end && !remaining.empty(); i += 2) {
        bool when_compacted = false;
        ColumnPtr when_column;
        ASSIGN_OR_RETURN(when_column,
                         evaluate_case_branch(context, chunk, children[i], remaining, &when_compacted));
        ColumnViewer<TYPE_BOOLEAN> when_viewer(when_column);

        std::vector<uint32_t> owned;
        std::vector<uint32_t> next;
        owned.reserve(remaining.size());
        next.reserve(remaining.size());
        for (size_t k = 0; k < remaining.size(); ++k) {
            const uint32_t row = remaining[k];
            const size_t when_position = when_compacted ? k : row;
            if (!when_viewer.is_null(when_position) && when_viewer.value(when_position)) {
                owned.push_back(row);
            } else {
                next.push_back(row);
            }
        }
        if (!owned.empty()) {
            bool then_compacted = false;
            ColumnPtr then_column;
            ASSIGN_OR_RETURN(then_column,
                             evaluate_case_branch(context, chunk, children[i + 1], owned, &then_compacted));
            const auto branch = static_cast<int32_t>(branches.size());
            for (size_t j = 0; j < owned.size(); ++j) {
                owner[owned[j]] = branch;
                position[owned[j]] = static_cast<uint32_t>(then_compacted ? j : owned[j]);
            }
            branches.push_back(LazyBranch{std::move(then_column), then_compacted,
                                          then_compacted ? owned.size() : num_rows});
        }
        remaining.swap(next);
    }

    if (!remaining.empty() && has_else_expr) {
        bool else_compacted = false;
        ColumnPtr else_column;
        ASSIGN_OR_RETURN(else_column,
                         evaluate_case_branch(context, chunk, children.back(), remaining, &else_compacted));
        const auto branch = static_cast<int32_t>(branches.size());
        for (size_t k = 0; k < remaining.size(); ++k) {
            owner[remaining[k]] = branch;
            position[remaining[k]] = static_cast<uint32_t>(else_compacted ? k : remaining[k]);
        }
        branches.push_back(
                LazyBranch{std::move(else_column), else_compacted, else_compacted ? remaining.size() : num_rows});
    }

    return assemble_case_lazy(node, branches, owner, position, num_rows, !has_else_expr && !remaining.empty());
}

StatusOr<ColumnPtr> evaluate_ifnull_lazy(const Expr* node, ExprContext* context, Chunk* chunk, const ColumnPtr& lhs) {
    const std::vector<Expr*>& children = node->children();
    const size_t num_rows = chunk->num_rows();
    std::vector<uint32_t> rows;
    rows.reserve(num_rows);
    for (size_t row = 0; row < num_rows; ++row) {
        if (lhs->is_null(row)) {
            rows.push_back(static_cast<uint32_t>(row));
        }
    }

    bool compacted = false;
    ColumnPtr rhs;
    ASSIGN_OR_RETURN(rhs, evaluate_condition_branch(context, chunk, children[1], rows, &compacted));
    const size_t rhs_length = compacted ? rows.size() : num_rows;
    ColumnPtr rhs_column = branch_values(node, rhs_length, rhs);
    ColumnPtr lhs_column = branch_values(node, num_rows, lhs);

    // A NON-NULL left side keeps its own row; NULL is mine only through the right side.
    MutableColumnPtr result = ColumnHelper::create_column(node->type(), true);
    result->reserve(num_rows);
    size_t rhs_position = 0;
    for (size_t row = 0; row < num_rows; ++row) {
        if (lhs_column->is_null(row)) {
            const size_t position = compacted ? rhs_position : row;
            result->append(*rhs_column, position, 1);
            ++rhs_position;
        } else {
            result->append(*lhs_column, row, 1);
        }
    }
    return result;
}

StatusOr<ColumnPtr> evaluate_if_lazy(const Expr* node, ExprContext* context, Chunk* chunk, const ColumnPtr& condition) {
    const std::vector<Expr*>& children = node->children();
    const size_t num_rows = chunk->num_rows();
    std::vector<uint32_t> then_rows;
    std::vector<uint32_t> else_rows;
    then_rows.reserve(num_rows);
    else_rows.reserve(num_rows);
    ColumnViewer<TYPE_BOOLEAN> condition_viewer(condition);
    for (size_t row = 0; row < num_rows; ++row) {
        if (!condition_viewer.is_null(row) && condition_viewer.value(row)) {
            then_rows.push_back(static_cast<uint32_t>(row));
        } else {
            else_rows.push_back(static_cast<uint32_t>(row));
        }
    }

    // A branch with no selected row is not evaluated at all.
    if (then_rows.empty()) {
        ASSIGN_OR_RETURN(auto rhs, children[2]->evaluate_checked(context, chunk));
        return Column::mutate(std::move(rhs));
    }
    if (else_rows.empty()) {
        ASSIGN_OR_RETURN(auto lhs, children[1]->evaluate_checked(context, chunk));
        return Column::mutate(std::move(lhs));
    }

    bool then_compacted = false;
    bool else_compacted = false;
    ColumnPtr then_column;
    ColumnPtr else_column;
    ASSIGN_OR_RETURN(then_column,
                     evaluate_condition_branch(context, chunk, children[1], then_rows, &then_compacted));
    ASSIGN_OR_RETURN(else_column,
                     evaluate_condition_branch(context, chunk, children[2], else_rows, &else_compacted));

    const bool result_nullable = then_column->is_nullable() || then_column->only_null() ||
                                 else_column->is_nullable() || else_column->only_null();
    ColumnPtr then_values = branch_values(node, then_compacted ? then_rows.size() : num_rows, then_column);
    ColumnPtr else_values = branch_values(node, else_compacted ? else_rows.size() : num_rows, else_column);

    MutableColumnPtr result = ColumnHelper::create_column(node->type(), result_nullable);
    result->reserve(num_rows);
    size_t then_position = 0;
    size_t else_position = 0;
    size_t then_cursor = 0;
    for (size_t row = 0; row < num_rows; ++row) {
        if (then_cursor < then_rows.size() && then_rows[then_cursor] == row) {
            const size_t position = then_compacted ? then_position : row;
            result->append(*then_values, position, 1);
            ++then_position;
            ++then_cursor;
        } else {
            const size_t position = else_compacted ? else_position : row;
            result->append(*else_values, position, 1);
            ++else_position;
        }
    }
    return result;
}

} // namespace

// When the right branch can raise, evaluate it only on the rows where the left side is TRUE or NULL, so a
// FALSE left side short-circuits even an invalid right value.
StatusOr<ColumnPtr> lazy_and(const Expr* node, ExprContext* context, Chunk* ptr) {
    const std::vector<Expr*>& children = node->children();
    ASSIGN_OR_RETURN(auto l, children[0]->evaluate_checked(context, ptr));
    if (ColumnHelper::count_false_with_notnull(l) == l->size()) {
        return Column::mutate(std::move(l));
    }
    const size_t num_rows = ptr->num_rows();
    std::vector<uint32_t> rows = collect_and_rows(l, num_rows);
    if (rows.empty()) {
        return Column::mutate(std::move(l));
    }
    ASSIGN_OR_RETURN(auto compact, evaluate_on_rows(context, children[1], ptr, rows));
    if (compact != nullptr) {
        return combine_and(l, compact, num_rows);
    }
    // The right branch reads no slot, so it cannot depend on the row; fall back to the eager path.
    ASSIGN_OR_RETURN(auto r, children[1]->evaluate_checked(context, ptr));
    return VectorizedLogicPredicateBinaryFunction<AndNullImpl, AndImpl,
                                                  AndNullableImpl>::template evaluate<TYPE_BOOLEAN>(l, r);
}

// When the right branch can raise, evaluate it only on the rows where the left side is FALSE or NULL, so a
// TRUE left side short-circuits even an invalid right value.
StatusOr<ColumnPtr> lazy_or(const Expr* node, ExprContext* context, Chunk* ptr) {
    const std::vector<Expr*>& children = node->children();
    ASSIGN_OR_RETURN(auto l, children[0]->evaluate_checked(context, ptr));
    if (ColumnHelper::count_true_with_notnull(l) == l->size()) {
        return Column::mutate(std::move(l));
    }
    const size_t num_rows = ptr->num_rows();
    std::vector<uint32_t> rows = collect_or_rows(l, num_rows);
    if (rows.empty()) {
        return Column::mutate(std::move(l));
    }
    ASSIGN_OR_RETURN(auto compact, evaluate_on_rows(context, children[1], ptr, rows));
    if (compact != nullptr) {
        return combine_or(l, compact, num_rows);
    }
    ASSIGN_OR_RETURN(auto r, children[1]->evaluate_checked(context, ptr));
    return VectorizedLogicPredicateBinaryFunction<OrNullImpl, OrImpl,
                                                  OrNullableImpl>::template evaluate<TYPE_BOOLEAN>(l, r);
}

// The lazy path needs the left side: it decides per row whether the right side is read at all.
StatusOr<ColumnPtr> lazy_ifnull(const Expr* node, ExprContext* context, Chunk* ptr) {
    const std::vector<Expr*>& children = node->children();
    ASSIGN_OR_RETURN(auto lhs, children[0]->evaluate_checked(context, ptr));
    if (ColumnHelper::count_nulls(lhs) == lhs->size()) {
        ASSIGN_OR_RETURN(auto rhs, children[1]->evaluate_checked(context, ptr));
        return Column::mutate(std::move(rhs));
    }
    return evaluate_ifnull_lazy(node, context, ptr, lhs);
}

// The lazy path needs the condition column: it decides per row which branch is read at all.
StatusOr<ColumnPtr> lazy_if(const Expr* node, ExprContext* context, Chunk* ptr) {
    const std::vector<Expr*>& children = node->children();
    ASSIGN_OR_RETURN(auto bhs, children[0]->evaluate_checked(context, ptr));
    return evaluate_if_lazy(node, context, ptr, bhs);
}

StatusOr<ColumnPtr> lazy_coalesce(const Expr* node, ExprContext* context, Chunk* chunk) {
    const std::vector<Expr*>& children = node->children();
    const size_t num_rows = chunk->num_rows();
    const size_t num_arguments = children.size();
    // owner is num_arguments for "every argument was NULL", which stays NULL in every mode.
    std::vector<uint32_t> owner(num_rows, static_cast<uint32_t>(num_arguments));
    std::vector<uint32_t> position(num_rows, 0);
    std::vector<ColumnPtr> argument_columns(num_arguments, nullptr);
    std::vector<size_t> argument_lengths(num_arguments, num_rows);

    std::vector<uint32_t> remaining(num_rows);
    for (size_t row = 0; row < num_rows; ++row) {
        remaining[row] = static_cast<uint32_t>(row);
    }

    for (size_t i = 0; i < num_arguments && !remaining.empty(); ++i) {
        ColumnPtr column;
        bool compacted = false;
        if (i > 0 && children[i]->may_raise_error()) {
            ASSIGN_OR_RETURN(auto compact, evaluate_on_rows(context, children[i], chunk, remaining));
            if (compact != nullptr) {
                column = std::move(compact);
                compacted = true;
            }
        }
        if (column == nullptr) {
            ASSIGN_OR_RETURN(column, children[i]->evaluate_checked(context, chunk));
        }
        argument_columns[i] = column;
        argument_lengths[i] = compacted ? remaining.size() : num_rows;

        std::vector<uint32_t> next;
        next.reserve(remaining.size());
        for (size_t k = 0; k < remaining.size(); ++k) {
            const uint32_t row = remaining[k];
            const size_t value_position = compacted ? k : row;
            if (column->is_null(value_position)) {
                next.push_back(row);
            } else {
                owner[row] = static_cast<uint32_t>(i);
                position[row] = static_cast<uint32_t>(value_position);
            }
        }
        remaining.swap(next);
    }

    bool result_nullable = !remaining.empty();
    std::vector<ColumnPtr> values(num_arguments, nullptr);
    for (size_t i = 0; i < num_arguments; ++i) {
        if (argument_columns[i] == nullptr) {
            continue;
        }
        if (argument_columns[i]->is_nullable() || argument_columns[i]->only_null()) {
            result_nullable = true;
        }
        values[i] = branch_values(node, argument_lengths[i], argument_columns[i]);
    }

    MutableColumnPtr result = ColumnHelper::create_column(node->type(), result_nullable);
    result->reserve(num_rows);
    for (size_t row = 0; row < num_rows; ++row) {
        const uint32_t argument = owner[row];
        if (argument == num_arguments) {
            result->append_nulls(1);
        } else {
            result->append(*values[argument], position[row], 1);
        }
    }
    return result;
}

StatusOr<ColumnPtr> lazy_case(const Expr* node, ExprContext* context, Chunk* chunk, bool has_case_expr,
                              bool has_else_expr) {
    // Formerly the lazy lambda of VectorizedCaseExpr::evaluate_checked(), chosen by _has_case_expr.
    if (has_case_expr) {
        return evaluate_case_lazy(node, context, chunk, has_else_expr);
    }
    return evaluate_no_case_lazy(node, context, chunk, has_else_expr);
}

} // namespace starrocks::spark_hooks
