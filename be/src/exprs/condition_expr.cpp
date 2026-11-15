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

#include "exprs/condition_expr.h"

#include <vector>

#include "column/chunk.h"
#include "column/column_builder.h"
#include "column/column_helper.h"
#include "column/column_viewer.h"
#include "column/const_column.h"
#include "column/nullable_column.h"
#include "column/type_traits.h"
#include "column/vectorized_fwd.h"
#include "common/object_pool.h"
#include "exprs/selective_eval.h"
#include "gutil/casts.h"
#include "runtime/types.h"
#include "simd/selector.h"
#include "types/logical_type.h"
#include "util/dispatch.h"
#include "util/percentile_value.h"

namespace starrocks {

namespace {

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

} // namespace

template <bool isConstC0, bool isConst1, LogicalType Type>
struct SelectIfOP {
    static ColumnPtr eval(ColumnPtr& value0, ColumnPtr& value1, ColumnPtr& selector, const TypeDescriptor& type_desc) {
        [[maybe_unused]] Filter& select_vec = ColumnHelper::merge_nullable_filter(selector->as_mutable_raw_ptr());
        [[maybe_unused]] auto* input_data0 = ColumnHelper::get_data_column(value0.get());
        [[maybe_unused]] auto* input_data1 = ColumnHelper::get_data_column(value1.get());

        MutableColumnPtr res = ColumnHelper::create_column(type_desc, false);
        auto* res_col = down_cast<RunTimeColumnType<Type>*>(res.get());
        auto& res_data = res_col->get_data();
        res_data.resize(select_vec.size());
        if constexpr (isConstC0 && isConst1) {
            auto v0 = ColumnHelper::get_const_value<Type>(value0);
            auto v1 = ColumnHelper::get_const_value<Type>(value1);
            SIMD_selector<Type>::select_if(select_vec.data(), res_data, v0, v1);
        } else if constexpr (isConstC0 && !isConst1) {
            auto v0 = ColumnHelper::get_const_value<Type>(value0);
            // Use const_cast for read-only access to avoid data copy
            auto* raw_col1 =
                    const_cast<RunTimeColumnType<Type>*>(down_cast<const RunTimeColumnType<Type>*>(input_data1));
            SIMD_selector<Type>::select_if(select_vec.data(), res_data, v0, raw_col1->get_data());
        } else if constexpr (!isConstC0 && isConst1) {
            auto* raw_col0 =
                    const_cast<RunTimeColumnType<Type>*>(down_cast<const RunTimeColumnType<Type>*>(input_data0));
            auto v1 = ColumnHelper::get_const_value<Type>(value1);
            SIMD_selector<Type>::select_if(select_vec.data(), res_data, raw_col0->get_data(), v1);
        } else if constexpr (!isConstC0 && !isConst1) {
            auto* raw_col0 =
                    const_cast<RunTimeColumnType<Type>*>(down_cast<const RunTimeColumnType<Type>*>(input_data0));
            auto* raw_col1 =
                    const_cast<RunTimeColumnType<Type>*>(down_cast<const RunTimeColumnType<Type>*>(input_data1));
            SIMD_selector<Type>::select_if(select_vec.data(), res_data, raw_col0->get_data(), raw_col1->get_data());
        }
        return res;
    }
};

#define DEFINE_CLASS_CONSTRUCT_FN(NAME)         \
    NAME(const TExprNode& node) : Expr(node) {} \
                                                \
    ~NAME() {}                                  \
                                                \
    virtual Expr* clone(ObjectPool* pool) const override { return pool->add(new NAME(*this)); }

template <LogicalType Type>
class VectorizedIfNullExpr : public Expr {
public:
    DEFINE_CLASS_CONSTRUCT_FN(VectorizedIfNullExpr);

    StatusOr<ColumnPtr> evaluate_checked(ExprContext* context, Chunk* ptr) override {
        // Eager first, lazy only when the eager attempt reports a row error (N26 item 5).
        return evaluate_eager_or_lazy(
                this, ptr != nullptr && _children[1]->may_raise_error(),
                [&] { return _evaluate_eager(context, ptr); },
                [&] { return _evaluate_lazy_from_context(context, ptr); });
    }

private:
    StatusOr<ColumnPtr> _evaluate_eager(ExprContext* context, Chunk* ptr) {
        ASSIGN_OR_RETURN(auto lhs, _children[0]->evaluate_checked(context, ptr));

        int null_count = ColumnHelper::count_nulls(lhs);
        if (null_count == 0) {
            return Column::mutate(std::move(lhs));
        }

        ASSIGN_OR_RETURN(auto rhs, _children[1]->evaluate_checked(context, ptr));
        if (null_count == lhs->size()) {
            return Column::mutate(std::move(rhs));
        }

        Columns list = {lhs, rhs};
        if constexpr (lt_is_collection<Type>) {
            return _evaluate_complex(list);
        } else {
            return _evaluate_general(list);
        }
    }

    // The lazy path needs the left side: it decides per row whether the right side is read at all.
    StatusOr<ColumnPtr> _evaluate_lazy_from_context(ExprContext* context, Chunk* ptr) {
        ASSIGN_OR_RETURN(auto lhs, _children[0]->evaluate_checked(context, ptr));
        if (ColumnHelper::count_nulls(lhs) == lhs->size()) {
            ASSIGN_OR_RETURN(auto rhs, _children[1]->evaluate_checked(context, ptr));
            return Column::mutate(std::move(rhs));
        }
        return _evaluate_lazy(context, ptr, lhs);
    }

    StatusOr<ColumnPtr> _evaluate_lazy(ExprContext* context, Chunk* chunk, const ColumnPtr& lhs) {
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
        ASSIGN_OR_RETURN(rhs, evaluate_condition_branch(context, chunk, _children[1], rows, &compacted));
        const size_t rhs_length = compacted ? rows.size() : num_rows;
        ColumnPtr rhs_column = ColumnHelper::unpack_and_duplicate_const_column(rhs_length, rhs);
        ColumnPtr lhs_column = ColumnHelper::unpack_and_duplicate_const_column(num_rows, lhs);

        // A NON-NULL left side keeps its own row; NULL is mine only through the right side.
        MutableColumnPtr result = ColumnHelper::create_column(this->type(), true);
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

    ColumnPtr _evaluate_general(const Columns& columns) {
        ColumnViewer<Type> lhs_viewer(columns[0]);
        ColumnViewer<Type> rhs_viewer(columns[1]);
        auto [all_const, num_rows] = ColumnHelper::num_packed_rows(columns);

        ColumnBuilder<Type> result(num_rows, this->type().precision, this->type().scale);

        for (int row = 0; row < num_rows; ++row) {
            if (lhs_viewer.is_null(row)) {
                result.append(rhs_viewer.value(row), rhs_viewer.is_null(row));
            } else {
                result.append(lhs_viewer.value(row), lhs_viewer.is_null(row));
            }
        }

        return result.build(ColumnHelper::is_all_const(columns));
    }

    ColumnPtr _evaluate_complex(const Columns& inputs) {
        auto num_rows = inputs[0]->size();
        Columns columns;
        for (const auto& col : inputs) {
            columns.push_back(ColumnHelper::unfold_const_column(this->type(), num_rows, std::move(col)));
        }
        auto res = ColumnHelper::create_column(this->type(), true);
        res->reserve(num_rows);
        NullColumnPtr null = nullptr;

        if (columns[0]->is_nullable()) {
            null = down_cast<const NullableColumn*>(columns[0].get())->null_column();
        }

        for (int row = 0; row < num_rows; ++row) {
            if (null == nullptr || !null->immutable_data()[row]) { // not null
                res->append(*columns[0], row, 1);
            } else {
                res->append(*columns[1], row, 1);
            }
        }
        return res;
    }
};

template <LogicalType Type>
class VectorizedNullIfExpr : public Expr {
public:
    DEFINE_CLASS_CONSTRUCT_FN(VectorizedNullIfExpr);

    // NullIF: return null if lhs == rhs else return lhs
    StatusOr<ColumnPtr> evaluate_checked(ExprContext* context, Chunk* ptr) override {
        ASSIGN_OR_RETURN(auto lhs, _children[0]->evaluate_checked(context, ptr));
        if (ColumnHelper::count_nulls(lhs) == lhs->size()) {
            return ColumnHelper::create_const_null_column(lhs->size());
        }

        ASSIGN_OR_RETURN(auto rhs, _children[1]->evaluate_checked(context, ptr));
        if (ColumnHelper::count_nulls(rhs) == rhs->size()) {
            return lhs;
        }

        Columns list = {lhs, rhs};
        if constexpr (lt_is_collection<Type>) {
            return _evaluate_complex(list);
        } else {
            return _evaluate_general(list);
        }
    }

private:
    ColumnPtr _evaluate_general(const Columns& columns) {
        ColumnViewer<Type> lhs_viewer(columns[0]);
        ColumnViewer<Type> rhs_viewer(columns[1]);

        size_t size = columns[0]->size();
        ColumnBuilder<Type> result(size, this->type().precision, this->type().scale);
        for (int row = 0; row < size; ++row) {
            if (lhs_viewer.is_null(row)) {
                result.append_null();
                continue;
            }

            if (!rhs_viewer.is_null(row) && (rhs_viewer.value(row) == lhs_viewer.value(row))) {
                result.append_null();
                continue;
            }

            result.append(lhs_viewer.value(row), lhs_viewer.is_null(row));
        }

        return result.build(ColumnHelper::is_all_const(columns));
    }

    ColumnPtr _evaluate_complex(const Columns& inputs) {
        auto num_rows = inputs[0]->size();
        Columns columns;
        for (const auto& col : inputs) {
            columns.push_back(ColumnHelper::unfold_const_column(this->type(), num_rows, std::move(col)));
        }
        auto res = ColumnHelper::create_column(this->type(), true);
        res->reserve(num_rows);
        ColumnPtr right_data = columns[1];
        NullColumnPtr right_nulls = nullptr;
        if (columns[1]->is_nullable()) {
            const auto* nullable_col = down_cast<const NullableColumn*>(columns[1].get());
            right_data = nullable_col->data_column();
            right_nulls = nullable_col->null_column();
        }
        for (int row = 0; row < num_rows; ++row) {
            if ((right_nulls == nullptr || !right_nulls->immutable_data()[row]) &&
                columns[0]->equals(row, *right_data, row, false) == 1) {
                res->append_nulls(1);
            } else {
                res->append(*columns[0], row, 1);
            }
        }
        return res;
    }
};

template <LogicalType Type>
class VectorizedIfExpr : public Expr {
public:
    DEFINE_CLASS_CONSTRUCT_FN(VectorizedIfExpr);

    StatusOr<ColumnPtr> evaluate_checked(ExprContext* context, Chunk* ptr) override {
        // Eager first, lazy only when the eager attempt reports a row error (N26 item 5).
        return evaluate_eager_or_lazy(
                this, ptr != nullptr && (_children[1]->may_raise_error() || _children[2]->may_raise_error()),
                [&] { return _evaluate_eager(context, ptr); },
                [&] { return _evaluate_lazy_from_context(context, ptr); });
    }

private:
    StatusOr<ColumnPtr> _evaluate_eager(ExprContext* context, Chunk* ptr) {
        ASSIGN_OR_RETURN(auto bhs, _children[0]->evaluate_checked(context, ptr));
        const int true_count = ColumnHelper::count_true_with_notnull(bhs);

        ASSIGN_OR_RETURN(auto lhs, _children[1]->evaluate_checked(context, ptr));
        if (true_count == bhs->size()) {
            return Column::mutate(std::move(lhs));
        }

        ASSIGN_OR_RETURN(auto rhs, _children[2]->evaluate_checked(context, ptr));
        if (true_count == 0) {
            return Column::mutate(std::move(rhs));
        }

        if (lhs->only_null() && rhs->only_null()) {
            return Column::mutate(std::move(lhs));
        }

        Columns list = {bhs, lhs, rhs};

        auto bhs_nulls = ColumnHelper::count_nulls(bhs);
        auto lhs_nulls = ColumnHelper::count_nulls(lhs);
        auto rhs_nulls = ColumnHelper::count_nulls(rhs);

        // optimization for 3 columns all not null.
        if (bhs_nulls == 0 && lhs_nulls == 0 && rhs_nulls == 0) {
            // only arithmetic type could use SIMD optimization
            if constexpr (lt_is_collection<Type>) {
                return _evaluate_complex<false>(list);
            } else if (bhs->is_constant() || !isArithmeticLT<Type>) {
                return _evaluate_general<false>(list);
            } else if constexpr (isArithmeticLT<Type>) {
                return dispatch_nonull_template<SelectIfOP, Type>(lhs, rhs, bhs, type());
            } else {
                __builtin_unreachable();
            }
        } else {
            if constexpr (lt_is_collection<Type>) {
                return _evaluate_complex<true>(list);
            } else if constexpr (isArithmeticLT<Type>) {
                // SIMD branch
                size_t num_rows = list[0]->size();
                // get null data
                auto lns = get_null_column(num_rows, lhs);
                auto rns = get_null_column(num_rows, rhs);
                // get data columns
                auto lds = get_data_column(num_rows, lhs);
                auto rds = get_data_column(num_rows, rhs);
                // call select if
                auto selector = bhs->only_null() ? UInt8Column::create(num_rows) : bhs;
                auto select_data = dispatch_nonull_template<SelectIfOP, Type>(lds, rds, bhs, type());
                auto select_null =
                        dispatch_nonull_template<SelectIfOP, TYPE_BOOLEAN>(lns, rns, bhs, TypeDescriptor(TYPE_BOOLEAN));
                auto res = NullableColumn::create(select_data, ColumnHelper::as_column<NullColumn>(select_null));
                return res;
            } else {
                return _evaluate_general<true>(list);
            }
        }
    }

private:
    // The lazy path needs the condition column: it decides per row which branch is read at all.
    StatusOr<ColumnPtr> _evaluate_lazy_from_context(ExprContext* context, Chunk* ptr) {
        ASSIGN_OR_RETURN(auto bhs, _children[0]->evaluate_checked(context, ptr));
        return _evaluate_lazy(context, ptr, bhs);
    }

    StatusOr<ColumnPtr> _evaluate_lazy(ExprContext* context, Chunk* chunk, const ColumnPtr& condition) {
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
            ASSIGN_OR_RETURN(auto rhs, _children[2]->evaluate_checked(context, chunk));
            return Column::mutate(std::move(rhs));
        }
        if (else_rows.empty()) {
            ASSIGN_OR_RETURN(auto lhs, _children[1]->evaluate_checked(context, chunk));
            return Column::mutate(std::move(lhs));
        }

        bool then_compacted = false;
        bool else_compacted = false;
        ColumnPtr then_column;
        ColumnPtr else_column;
        ASSIGN_OR_RETURN(then_column,
                         evaluate_condition_branch(context, chunk, _children[1], then_rows, &then_compacted));
        ASSIGN_OR_RETURN(else_column,
                         evaluate_condition_branch(context, chunk, _children[2], else_rows, &else_compacted));

        const bool result_nullable = then_column->is_nullable() || then_column->only_null() ||
                                     else_column->is_nullable() || else_column->only_null();
        ColumnPtr then_values =
                ColumnHelper::unpack_and_duplicate_const_column(then_compacted ? then_rows.size() : num_rows,
                                                                then_column);
        ColumnPtr else_values =
                ColumnHelper::unpack_and_duplicate_const_column(else_compacted ? else_rows.size() : num_rows,
                                                                else_column);

        MutableColumnPtr result = ColumnHelper::create_column(this->type(), result_nullable);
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

    ColumnPtr get_null_column(int num_rows, ColumnPtr& input_col) {
        if (input_col->only_null()) {
            return ColumnHelper::create_const_column<TYPE_BOOLEAN>(1, num_rows);
        } else if (input_col->is_nullable()) {
            return down_cast<const NullableColumn*>(input_col.get())->null_column();
        } else {
            return ColumnHelper::create_const_column<TYPE_BOOLEAN>(0, num_rows);
        }
    }
    ColumnPtr get_data_column(int num_rows, ColumnPtr& input_col) {
        if (input_col->only_null()) {
            auto res = ColumnHelper::create_column(type(), false);
            res->resize(1);
            return ConstColumn::create(std::move(res), num_rows);
        } else if (input_col->is_nullable()) {
            return down_cast<const NullableColumn*>(input_col.get())->data_column();
        } else {
            return input_col;
        }
    }

    template <bool check_null>
    ColumnPtr _evaluate_general(const Columns& columns) {
        auto [all_const, num_rows] = ColumnHelper::num_packed_rows(columns);
        ColumnViewer<TYPE_BOOLEAN> bhs_viewer(columns[0]);
        ColumnViewer<Type> lhs_viewer(columns[1]);
        ColumnViewer<Type> rhs_viewer(columns[2]);
        ColumnBuilder<Type> result(num_rows, this->type().precision, this->type().scale);
        if constexpr (check_null) {
            for (int row = 0; row < num_rows; ++row) {
                if (bhs_viewer.is_null(row) || !bhs_viewer.value(row)) {
                    if (rhs_viewer.is_null(row)) {
                        result.append_null();
                    } else {
                        result.append(rhs_viewer.value(row));
                    }
                } else {
                    if (lhs_viewer.is_null(row)) {
                        result.append_null();
                    } else {
                        result.append(lhs_viewer.value(row));
                    }
                }
            }
        } else {
            for (int row = 0; row < num_rows; ++row) {
                if (!bhs_viewer.value(row)) {
                    result.append(rhs_viewer.value(row));
                } else {
                    result.append(lhs_viewer.value(row));
                }
            }
        }
        return result.build(all_const);
    }

    template <bool check_null>
    ColumnPtr _evaluate_complex(const Columns& inputs) {
        auto num_rows = inputs[0]->size();
        Columns columns;
        for (const auto& col : inputs) {
            columns.push_back(ColumnHelper::unfold_const_column(this->type(), num_rows, std::move(col)));
        }
        ColumnViewer<TYPE_BOOLEAN> bhs_viewer(columns[0]);
        MutableColumnPtr res = ColumnHelper::create_column(this->type(), true);
        res->reserve(num_rows);
        if constexpr (check_null) {
            for (int row = 0; row < num_rows; ++row) {
                if (bhs_viewer.is_null(row) || !bhs_viewer.value(row)) {
                    res->append(*columns[2], row, 1);
                } else {
                    res->append(*columns[1], row, 1);
                }
            }
        } else {
            for (int row = 0; row < num_rows; ++row) {
                if (!bhs_viewer.value(row)) {
                    res->append(*columns[2], row, 1);
                } else {
                    res->append(*columns[1], row, 1);
                }
            }
        }
        return res;
    }
};

template <LogicalType Type>
class VectorizedCoalesceExpr : public Expr {
public:
    DEFINE_CLASS_CONSTRUCT_FN(VectorizedCoalesceExpr);

    StatusOr<ColumnPtr> evaluate_checked(ExprContext* context, Chunk* ptr) override {
        // Eager first, lazy only when the eager attempt reports a row error (N26 item 5). Argument k only has
        // to run on the rows where every earlier argument is NULL, so a later argument that can raise still
        // needs the lazy path.
        bool might_raise = false;
        if (ptr != nullptr) {
            for (size_t i = 1; i < _children.size(); ++i) {
                might_raise = might_raise || _children[i]->may_raise_error();
            }
        }
        return evaluate_eager_or_lazy(this, might_raise, [&] { return _evaluate_eager(context, ptr); },
                                      [&] { return _evaluate_lazy(context, ptr); });
    }

private:
    StatusOr<ColumnPtr> _evaluate_eager(ExprContext* context, Chunk* ptr) {
        Columns columns;
        for (int i = 0; i < _children.size(); ++i) {
            ASSIGN_OR_RETURN(auto value, _children[i]->evaluate_checked(context, ptr));
            auto null_count = ColumnHelper::count_nulls(value);

            // 1.return if first column is all not null.
            // 2.if there is a column all not null, It at least maybe the choice.
            // 3.don't need check if value is all null
            if (null_count == 0) {
                if (columns.size() == 0) {
                    return Column::mutate(std::move(value));
                }

                // There is a column all not null.
                columns.push_back(value);

                // put it in viewers as last column.
                break;
            } else if (null_count != value->size()) {
                columns.push_back(value);
            }
        }

        // return only null
        if (columns.size() == 0) {
            return ColumnHelper::create_const_null_column(ptr != nullptr ? ptr->num_rows() : 1);
        }

        // direct return if only one
        if (columns.size() == 1) {
            // don't copy column if chunk support copy on write
            return Column::mutate(std::move(columns[0]));
        }

        if constexpr (lt_is_collection<Type>) {
            return _evaluate_complex(columns);
        } else {
            return _evaluate_general(columns);
        }
    }

private:
    StatusOr<ColumnPtr> _evaluate_lazy(ExprContext* context, Chunk* chunk) {
        const size_t num_rows = chunk->num_rows();
        const size_t num_arguments = _children.size();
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
            if (i > 0 && _children[i]->may_raise_error()) {
                ASSIGN_OR_RETURN(auto compact, evaluate_on_rows(context, _children[i], chunk, remaining));
                if (compact != nullptr) {
                    column = std::move(compact);
                    compacted = true;
                }
            }
            if (column == nullptr) {
                ASSIGN_OR_RETURN(column, _children[i]->evaluate_checked(context, chunk));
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
            values[i] = ColumnHelper::unpack_and_duplicate_const_column(argument_lengths[i], argument_columns[i]);
        }

        MutableColumnPtr result = ColumnHelper::create_column(this->type(), result_nullable);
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

    StatusOr<ColumnPtr> _evaluate_general(const Columns& columns) {
        std::vector<ColumnViewer<Type>> viewers;
        for (auto& value : columns) {
            viewers.push_back(ColumnViewer<Type>(value));
        }
        // choose not null
        int size = columns[0]->size();
        int col_size = viewers.size();
        ColumnBuilder<Type> builder(size, this->type().precision, this->type().scale);

        for (int row = 0; row < size; ++row) {
            int col;
            for (col = 0; col < col_size; ++col) {
                // if not null
                if (!viewers[col].is_null(row)) {
                    builder.append(viewers[col].value(row));
                    break;
                }
            }
            // if all nulls
            if (col == col_size) {
                builder.append_null();
            }
        }

        return builder.build(ColumnHelper::is_all_const(columns));
    }

    StatusOr<ColumnPtr> _evaluate_complex(const Columns& inputs) { // without only-null columns
        int size = inputs[0]->size();
        Columns columns;
        for (const auto& col : inputs) {
            columns.push_back(ColumnHelper::unfold_const_column(this->type(), size, std::move(col)));
        }
        int col_size = columns.size();
        auto res = ColumnHelper::create_column(this->type(), true);
        res->reserve(size);
        NullColumns nullColumns;
        nullColumns.resize(col_size);
        for (auto i = 0; i < col_size; ++i) {
            if (columns[i]->is_nullable()) {
                nullColumns[i] = down_cast<const NullableColumn*>(columns[i].get())->null_column();
            } else {
                nullColumns[i] = nullptr;
            }
        }
        for (int row = 0; row < size; ++row) {
            int col;
            for (col = 0; col < col_size; ++col) {
                // if not null
                if (nullColumns[col] == nullptr || !nullColumns[col]->immutable_data()[row]) {
                    res->append(*columns[col], row, 1);
                    break;
                }
            }
            // if all nulls
            if (col >= col_size) {
                res->append_nulls(1);
            }
        }
        return res;
    }
};

#undef DEFINE_CLASS_CONSTRUCT_FN

#define CASE_TYPE(TYPE, CLASS)        \
    case TYPE: {                      \
        return new CLASS<TYPE>(node); \
    }

#define CASE_ALL_TYPE(CLASS)           \
    CASE_TYPE(TYPE_BOOLEAN, CLASS);    \
    CASE_TYPE(TYPE_TINYINT, CLASS);    \
    CASE_TYPE(TYPE_SMALLINT, CLASS);   \
    CASE_TYPE(TYPE_INT, CLASS);        \
    CASE_TYPE(TYPE_BIGINT, CLASS);     \
    CASE_TYPE(TYPE_LARGEINT, CLASS);   \
    CASE_TYPE(TYPE_FLOAT, CLASS);      \
    CASE_TYPE(TYPE_DOUBLE, CLASS);     \
    CASE_TYPE(TYPE_CHAR, CLASS);       \
    CASE_TYPE(TYPE_VARCHAR, CLASS);    \
    CASE_TYPE(TYPE_TIME, CLASS);       \
    CASE_TYPE(TYPE_DATE, CLASS);       \
    CASE_TYPE(TYPE_DATETIME, CLASS);   \
    CASE_TYPE(TYPE_DECIMALV2, CLASS);  \
    CASE_TYPE(TYPE_OBJECT, CLASS);     \
    CASE_TYPE(TYPE_HLL, CLASS);        \
    CASE_TYPE(TYPE_PERCENTILE, CLASS); \
    CASE_TYPE(TYPE_ARRAY, CLASS);      \
    CASE_TYPE(TYPE_MAP, CLASS);        \
    CASE_TYPE(TYPE_STRUCT, CLASS);     \
    CASE_TYPE(TYPE_JSON, CLASS);       \
    CASE_TYPE(TYPE_DECIMAL32, CLASS);  \
    CASE_TYPE(TYPE_DECIMAL64, CLASS);  \
    CASE_TYPE(TYPE_DECIMAL128, CLASS); \
    CASE_TYPE(TYPE_DECIMAL256, CLASS);

Expr* VectorizedConditionExprFactory::create_if_null_expr(const starrocks::TExprNode& node) {
    LogicalType resultType = TypeDescriptor::from_thrift(node.type).type;
    switch (resultType) {
        CASE_ALL_TYPE(VectorizedIfNullExpr);
    default:
        LOG(WARNING) << "vectorized engine not support type: " << resultType;
        return nullptr;
    }
}

Expr* VectorizedConditionExprFactory::create_null_if_expr(const TExprNode& node) {
    LogicalType resultType = TypeDescriptor::from_thrift(node.type).type;
    switch (resultType) {
        CASE_ALL_TYPE(VectorizedNullIfExpr);
    default:
        LOG(WARNING) << "vectorized engine not support type: " << resultType;
        return nullptr;
    }
}

Expr* VectorizedConditionExprFactory::create_if_expr(const TExprNode& node) {
    LogicalType resultType = TypeDescriptor::from_thrift(node.type).type;

    switch (resultType) {
        CASE_ALL_TYPE(VectorizedIfExpr);
    default:
        LOG(WARNING) << "vectorized engine not support type: " << resultType;
        return nullptr;
    }
}

Expr* VectorizedConditionExprFactory::create_coalesce_expr(const TExprNode& node) {
    LogicalType resultType = TypeDescriptor::from_thrift(node.type).type;
    switch (resultType) {
        CASE_ALL_TYPE(VectorizedCoalesceExpr);
    default:
        LOG(WARNING) << "vectorized engine not support type: " << resultType;
        return nullptr;
    }
}

#undef CASE_TYPE
#undef CASE_ALL_TYPE

} // namespace starrocks
