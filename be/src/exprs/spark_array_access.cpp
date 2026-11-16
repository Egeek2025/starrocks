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
#include <string>
#include <vector>

#include "column/array_column.h"
#include "column/column_helper.h"
#include "column/fixed_length_column.h"
#include "column/nullable_column.h"
#include "exprs/spark_dialect_hooks.h"
#include "util/raw_container.h"

namespace starrocks::spark_hooks {

// The Spark element access of ArrayElementExpr (phase 2 batch 5a, B7c), moved from the `else` branch of
// ArrayElementExpr::evaluate_checked() for `_spark_array_access != 0`. The preparation (the array data, the
// subscripts and the offsets) and the final assembly (the element nulls and append_selective) are copies of the
// native code around it, which keeps its baseline form. Mechanical replacement: `_spark_array_access` becomes
// `kind`, and the body loses two levels of indentation (it was the `else` branch of a member function).
StatusOr<ColumnPtr> evaluate_array_element(int8_t kind, const ColumnPtr& arg0, const ColumnPtr& arg1,
                                           size_t num_rows) {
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

    const auto* array_nullable = dynamic_cast<const NullableColumn*>(arg0.get());
    const auto* index_nullable = dynamic_cast<const NullableColumn*>(arg1.get());
    const uint8_t* array_nulls = array_nullable == nullptr ? nullptr : array_nullable->null_column()->raw_data();
    const uint8_t* index_nulls = index_nullable == nullptr ? nullptr : index_nullable->null_column()->raw_data();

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
            switch (kind) {
            case 1:
            case 2: {
                // arr[i]: zero based, negative and length are out of bounds.
                if (subscript < 0 || static_cast<uint32_t>(subscript) >= length) {
                    if (kind == 1) {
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
                        if (kind == 3) {
                            return out_of_bounds_error("INVALID_ARRAY_INDEX_IN_ELEMENT_AT", subscript, length);
                        }
                        is_null = true;
                    } else {
                        position = prev + static_cast<uint32_t>(subscript) - 1;
                    }
                } else {
                    const uint32_t distance = static_cast<uint32_t>(-static_cast<int64_t>(subscript));
                    if (distance > length) {
                        if (kind == 3) {
                            return out_of_bounds_error("INVALID_ARRAY_INDEX_IN_ELEMENT_AT", subscript, length);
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
                    if (kind == 5) {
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

} // namespace starrocks::spark_hooks
