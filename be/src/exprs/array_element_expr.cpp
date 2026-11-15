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

#include "exprs/array_element_expr.h"

#include <gutil/strings/substitute.h>

#include "column/array_column.h"
#include "column/column_helper.h"
#include "column/fixed_length_column.h"
#include "common/object_pool.h"
#include "util/raw_container.h"

namespace starrocks {

class ArrayElementExpr final : public Expr {
public:
    explicit ArrayElementExpr(const TExprNode& node, const bool check_is_out_of_bounds, const int8_t spark_array_access)
            : Expr(node), _check_is_out_of_bounds(check_is_out_of_bounds), _spark_array_access(spark_array_access) {}

    ArrayElementExpr(const ArrayElementExpr&) = default;
    ArrayElementExpr(ArrayElementExpr&&) = default;

    // The Spark dialect accessors that can raise: the ANSI forms of arr[i], element_at and elt (1, 3, 5) raise
    // an out-of-bounds error, and element_at raises INVALID_INDEX_OF_ZERO in every mode (3 and 4, the latter
    // also being try_element_at). The conditional expressions must not evaluate such a node on rows they do
    // not select. The array or the subscript can raise too (e.g. `arr[cast(s as int)]`), so the children are
    // still consulted.
    // _check_is_out_of_bounds alone is the Trino dialect: it is deliberately not part of this property, so a
    // conditional expression of a non-Spark dialect keeps its whole-chunk evaluation and its JIT eligibility.
    bool may_raise_error() const override {
        if (_spark_array_access == 1 || _spark_array_access == 3 || _spark_array_access == 4 ||
            _spark_array_access == 5) {
            return true;
        }
        return Expr::may_raise_error();
    }

    StatusOr<ColumnPtr> evaluate_checked(ExprContext* context, Chunk* chunk) override {
        DCHECK_EQ(2, _children.size());
        // After DLA's complex type prune, ArrayElement expr's type is different from children's type
        // DCHECK_EQ(_type, _children[0]->type().children[0]);
        ASSIGN_OR_RETURN(ColumnPtr arg0, _children[0]->evaluate_checked(context, chunk));
        ASSIGN_OR_RETURN(ColumnPtr arg1, _children[1]->evaluate_checked(context, chunk));
        size_t num_rows = std::max(arg0->size(), arg1->size());
        // No optimization for const column now.
        arg0 = ColumnHelper::unfold_const_column(_children[0]->type(), num_rows, std::move(arg0));
        arg1 = ColumnHelper::unfold_const_column(_children[1]->type(), num_rows, std::move(arg1));
        const auto* array_column = down_cast<const ArrayColumn*>(ColumnHelper::get_data_column(arg0.get()));
        auto* array_elements = array_column->elements_column().get();
        const auto* array_elements_data = ColumnHelper::get_data_column(array_elements);
        DCHECK_EQ(num_rows, arg0->size());
        DCHECK_EQ(num_rows, arg1->size());
        DCHECK_EQ(num_rows + 1, array_column->offsets_column()->size());

        const int32_t* subscripts =
                down_cast<const Int32Column*>(ColumnHelper::get_data_column(arg1.get()))->immutable_data().data();
        const uint32_t* offsets = array_column->offsets_column()->immutable_data().data();

        NullData null_flags;
        raw::make_room(&null_flags, num_rows);
        std::vector<uint32_t> selection;
        starrocks::raw::make_room(&selection, num_rows);

        if (_spark_array_access == 0) {
            if (_check_is_out_of_bounds) {
                uint32_t prev = offsets[0];
                for (size_t i = 1; i <= num_rows; i++) {
                    uint32_t curr = offsets[i];
                    DCHECK_GE(curr, prev);
                    auto subscript = (uint32_t)subscripts[i - 1];
                    if (subscript == 0) {
                        return Status::InvalidArgument("Array subscript start at 1");
                    }

                    // if curr==prev, means this line is null
                    // in Trino, null row's any subscript is still null
                    if ((curr != prev) && (subscript > (curr - prev))) {
                        return Status::InvalidArgument(strings::Substitute(
                                "Array subscript must be less than or equal to array length: $0 > $1", subscript,
                                curr - prev));
                    }
                    prev = curr;
                }
            }

            // Construct null flags.
            uint32_t prev = offsets[0];
            for (size_t i = 1; i <= num_rows; i++) {
                uint32_t curr = offsets[i];
                DCHECK_GE(curr, prev);
                // cast negative subscript to large integer.
                auto subscript = (uint32_t)subscripts[i - 1];
                null_flags[i - 1] = (subscript > (curr - prev)) | (subscript == 0);
                prev = curr;
            }

            if (auto* nullable = dynamic_cast<const NullableColumn*>(arg0.get()); nullable != nullptr) {
                const uint8_t* nulls = nullable->null_column()->raw_data();
                for (size_t i = 0; i < num_rows; i++) {
                    null_flags[i] |= nulls[i];
                }
            }
            if (auto* nullable = dynamic_cast<const NullableColumn*>(arg1.get()); nullable != nullptr) {
                const uint8_t* nulls = nullable->null_column()->raw_data();
                for (size_t i = 0; i < num_rows; i++) {
                    null_flags[i] |= nulls[i];
                }
            }

            // construct selection list.
            prev = offsets[0];
            uint32_t idx = 0;
            for (size_t i = 1; i <= num_rows; i++) {
                uint32_t curr = offsets[i];
                idx = null_flags[i - 1] ? idx : prev + (subscripts[i - 1] - 1);
                selection[i - 1] = idx;
                prev = curr;
            }
            DCHECK_EQ(num_rows, selection.size());
        } else {
            const auto* array_nullable = dynamic_cast<const NullableColumn*>(arg0.get());
            const auto* index_nullable = dynamic_cast<const NullableColumn*>(arg1.get());
            const uint8_t* array_nulls =
                    array_nullable == nullptr ? nullptr : array_nullable->null_column()->raw_data();
            const uint8_t* index_nulls =
                    index_nullable == nullptr ? nullptr : index_nullable->null_column()->raw_data();

            auto out_of_bounds_error = [&](const char* error_class, int32_t index, uint32_t length) {
                return Status::InvalidArgument(std::string("[") + error_class + "] The index " +
                                               std::to_string(index) + " is out of bounds. The array has " +
                                               std::to_string(length) + " elements");
            };
            auto index_of_zero_error = [] {
                return Status::InvalidArgument(
                        "[INVALID_INDEX_OF_ZERO] The index 0 is invalid. An index shall be either < 0 or > 0 (the "
                        "first element has index 1)");
            };

            uint32_t prev = offsets[0];
            uint32_t idx = 0;
            for (size_t i = 1; i <= num_rows; i++) {
                const uint32_t curr = offsets[i];
                DCHECK_GE(curr, prev);
                const uint32_t length = curr - prev;
                const int32_t subscript = subscripts[i - 1];
                const bool row_null = (array_nulls != nullptr && array_nulls[i - 1] != 0) ||
                                      (index_nulls != nullptr && index_nulls[i - 1] != 0);
                bool is_null = row_null;
                uint32_t position = idx;
                if (!row_null) {
                    switch (_spark_array_access) {
                    case 1:
                    case 2: {
                        // arr[i]: zero based, negative and length are out of bounds.
                        if (subscript < 0 || static_cast<uint32_t>(subscript) >= length) {
                            if (_spark_array_access == 1) {
                                return out_of_bounds_error("INVALID_ARRAY_INDEX", subscript, length);
                            }
                            is_null = true;
                        } else {
                            position = prev + static_cast<uint32_t>(subscript);
                        }
                        break;
                    }
                    case 3:
                    case 4: {
                        // element_at(arr, i): one based, negatives count from the end, 0 is always invalid.
                        if (subscript == 0) {
                            return index_of_zero_error();
                        }
                        if (subscript > 0) {
                            if (static_cast<uint32_t>(subscript) > length) {
                                if (_spark_array_access == 3) {
                                    return out_of_bounds_error("INVALID_ARRAY_INDEX_IN_ELEMENT_AT", subscript,
                                                               length);
                                }
                                is_null = true;
                            } else {
                                position = prev + static_cast<uint32_t>(subscript) - 1;
                            }
                        } else {
                            const uint32_t distance = static_cast<uint32_t>(-static_cast<int64_t>(subscript));
                            if (distance > length) {
                                if (_spark_array_access == 3) {
                                    return out_of_bounds_error("INVALID_ARRAY_INDEX_IN_ELEMENT_AT", subscript,
                                                               length);
                                }
                                is_null = true;
                            } else {
                                position = prev + length - distance;
                            }
                        }
                        break;
                    }
                    case 5:
                    case 6: {
                        // elt(n, ...): one based, n <= 0 and n > length are out of bounds.
                        if (subscript <= 0 || static_cast<uint32_t>(subscript) > length) {
                            if (_spark_array_access == 5) {
                                return out_of_bounds_error("INVALID_ARRAY_INDEX", subscript, length);
                            }
                            is_null = true;
                        } else {
                            position = prev + static_cast<uint32_t>(subscript) - 1;
                        }
                        break;
                    }
                    default:
                        break;
                    }
                }
                null_flags[i - 1] = is_null ? 1 : 0;
                if (!is_null) {
                    idx = position;
                }
                selection[i - 1] = position;
                prev = curr;
            }
        }

        if (array_elements->has_null()) {
            const auto* nullable_elements = down_cast<const NullableColumn*>(array_elements);
            const uint8_t* nulls = nullable_elements->null_column()->raw_data();
            for (size_t i = 0; i < num_rows; i++) {
                null_flags[i] |= nulls[selection[i]];
            }
        }

        // Construct the final result column;
        MutableColumnPtr result_data = array_elements_data->clone_empty();
        NullColumn::MutablePtr result_null = NullColumn::create();
        result_null->get_data().swap(null_flags);

        if (!array_elements_data->empty()) {
            result_data->append_selective(*array_elements_data, selection.data(), 0, num_rows);
        } else {
            result_data->append_default(num_rows);
        }
        DCHECK_EQ(result_null->size(), result_data->size());

        return NullableColumn::create(std::move(result_data), std::move(result_null));
    }

    Expr* clone(ObjectPool* pool) const override { return pool->add(new ArrayElementExpr(*this)); }

private:
    bool _check_is_out_of_bounds = false;
    int8_t _spark_array_access = 0;
};

Expr* ArrayElementExprFactory::from_thrift(const TExprNode& node) {
    DCHECK_EQ(TExprNodeType::ARRAY_ELEMENT_EXPR, node.node_type);
    bool check_is_out_of_bounds = false;
    if (node.__isset.check_is_out_of_bounds) {
        check_is_out_of_bounds = node.check_is_out_of_bounds;
    }
    int8_t spark_array_access = 0;
    if (node.__isset.spark_array_access) {
        spark_array_access = node.spark_array_access;
    }
    return new ArrayElementExpr(node, check_is_out_of_bounds, spark_array_access);
}

} // namespace starrocks
