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

#include "exprs/spark_map_functions.h"

#include <memory>
#include <string>
#include <unordered_map>
#include <utility>

#include "column/array_column.h"
#include "column/column_helper.h"
#include "column/const_column.h"
#include "column/datum.h"
#include "column/map_column.h"
#include "column/nullable_column.h"
#include "column/struct_column.h"
#include "exprs/spark_digit_mode.h"
#include "exprs/spark_errors.h"
#include "gutil/casts.h"
#include "types/date_value.h"
#include "util/java_double_to_string.h"

namespace starrocks {

namespace {

constexpr const char* kFunctionName = "spark_map_from_entries";

// The text Spark prints for a key in [DUPLICATED_MAP_KEY]: the toString of the key's internal value (a string as it
// is, a number as Java writes it, a DATE as the days since the epoch). The other types print the StarRocks text of the
// value; the error class, which is what the harness compares, is the same.
std::string key_text(const TypeDescriptor* key_type, const Column* keys, size_t row, DigitMode mode) {
    const Column* data = ColumnHelper::get_data_column(keys);
    if (key_type != nullptr) {
        const Datum value = data->get(row);
        switch (key_type->type) {
        case TYPE_CHAR:
        case TYPE_VARCHAR:
            return value.get_slice().to_string();
        case TYPE_BOOLEAN:
            return value.get_uint8() != 0 ? "true" : "false";
        case TYPE_TINYINT:
            return std::to_string(value.get_int8());
        case TYPE_SMALLINT:
            return std::to_string(value.get_int16());
        case TYPE_INT:
            return std::to_string(value.get_int32());
        case TYPE_BIGINT:
            return std::to_string(value.get_int64());
        case TYPE_FLOAT:
            return java_float_to_string(value.get_float(), mode);
        case TYPE_DOUBLE:
            return java_double_to_string(value.get_double(), mode);
        case TYPE_DATE:
            return std::to_string(value.get_date().to_days_since_unix_epoch());
        default:
            break;
        }
    }
    return data->debug_item(row);
}

// Batch 15 (batch15-leftovers.md 1.3): Spark 4.2 normalizes a -0.0 key of a FLOAT or DOUBLE map to 0.0 before the
// duplicate check and in the map it builds (b15_mfe_zero_size: (0.0, 1), (-0.0, 2) is DUPLICATED_MAP_KEY -0.0;
// b15_mfe_neg_zero_string: the key -0.0 reads back as 0.0); Spark 3.5 keeps -0.0 as a key of its own. A copy of the
// keys with every zero made +0.0; NaN keys are left as they are. Returns the keys themselves for any other key type.
template <typename ColumnType>
ColumnPtr positive_zero_keys(const ColumnPtr& keys) {
    MutableColumnPtr copy = keys->clone();
    auto& values = down_cast<ColumnType*>(ColumnHelper::get_data_column(copy.get()))->get_data();
    for (auto& value : values) {
        if (value == 0) {
            // -0.0 == 0 as well: both become +0.0
            value = 0;
        }
    }
    return copy;
}

ColumnPtr normalized_keys(const TypeDescriptor* key_type, const ColumnPtr& keys) {
    if (key_type == nullptr) {
        return keys;
    }
    switch (key_type->type) {
    case TYPE_DOUBLE:
        return positive_zero_keys<DoubleColumn>(keys);
    case TYPE_FLOAT:
        return positive_zero_keys<FloatColumn>(keys);
    default:
        return keys;
    }
}

Status raise(FunctionContext* context, const std::string& error_class, const std::string& message) {
    Status status = spark_error(error_class, message);
    if (context != nullptr) {
        context->set_error(std::string(status.message()).c_str());
    }
    return status;
}

} // namespace

StatusOr<ColumnPtr> SparkMapFunctions::map_from_entries(FunctionContext* context, const Columns& columns) {
    if (columns.size() != 1 && columns.size() != 2) {
        return Status::InvalidArgument(std::string(kFunctionName) + " expects 1 or 2 arguments");
    }
    // batch 15: the constant version mode; the one argument form of a batch 13 view is Spark 3.5
    DigitMode mode = DigitMode::JDK17;
    if (columns.size() == 2) {
        ASSIGN_OR_RETURN(mode, spark_version_mode(columns[1], kFunctionName));
    }
    const ColumnPtr& input = columns[0];
    const size_t num_rows = input->size();
    if (input->only_null()) {
        return ColumnHelper::create_const_null_column(num_rows);
    }
    const TypeDescriptor* key_type = nullptr;
    if (context != nullptr) {
        const FunctionContext::TypeDesc* arg_type = context->get_arg_type(0);
        if (arg_type != nullptr && arg_type->type == TYPE_ARRAY && arg_type->children.size() == 1 &&
            arg_type->children[0].type == TYPE_STRUCT && arg_type->children[0].children.size() == 2) {
            key_type = &arg_type->children[0].children[0];
        }
    }

    const ColumnPtr arrays_column = ColumnHelper::unpack_and_duplicate_const_column(num_rows, input);
    const NullColumn* array_nulls = nullptr;
    const ArrayColumn* arrays = nullptr;
    if (arrays_column->is_nullable()) {
        const auto* nullable = down_cast<const NullableColumn*>(arrays_column.get());
        array_nulls = nullable->null_column_raw_ptr();
        arrays = down_cast<const ArrayColumn*>(nullable->data_column().get());
    } else {
        arrays = down_cast<const ArrayColumn*>(arrays_column.get());
    }
    const auto& offsets = arrays->offsets().get_data();
    const Column* elements = arrays->elements_column().get();
    const NullColumn* element_nulls = nullptr;
    if (elements->is_nullable()) {
        element_nulls = down_cast<const NullableColumn*>(elements)->null_column_raw_ptr();
    }
    const auto* entries = down_cast<const StructColumn*>(ColumnHelper::get_data_column(elements));
    if (entries->fields_size() != 2) {
        return Status::InvalidArgument(std::string(kFunctionName) + " expects an array of a struct of two fields");
    }
    // the keys as written, for the text of a repeated key, and the keys the map is built from
    const ColumnPtr& input_keys = entries->get_column_by_idx(0);
    const ColumnPtr keys = mode == DigitMode::SHORTEST ? normalized_keys(key_type, input_keys) : input_keys;
    const ColumnPtr& values = entries->get_column_by_idx(1);

    // one hash per key element, for the duplicate check of every row (fnv_hash adds to the seed, which starts at 0)
    const size_t num_elements = keys->size();
    std::unique_ptr<uint32_t[]> hashes(new uint32_t[num_elements == 0 ? 1 : num_elements]());
    if (num_elements > 0) {
        keys->fnv_hash(hashes.get(), 0, static_cast<uint32_t>(num_elements));
    }

    auto result_nulls = NullColumn::create(num_rows, 0);
    auto& null_flags = result_nulls->get_data();
    bool has_null = false;
    auto map_offsets = UInt32Column::create();
    map_offsets->reserve(num_rows + 1);
    map_offsets->append(0);
    auto map_keys = keys->clone_empty();
    auto map_values = values->clone_empty();
    uint32_t offset = 0;
    // a row of up to kPairwiseLimit entries compares its keys pairwise (hash first); a longer row has a map of its
    // own, sized for it: one map cleared for every row costs its largest bucket array on every later row
    constexpr uint32_t kPairwiseLimit = 16;
    for (size_t row = 0; row < num_rows; ++row) {
        const uint32_t begin = offsets[row];
        const uint32_t end = offsets[row + 1];
        bool row_is_null = array_nulls != nullptr && array_nulls->get_data()[row] != 0;
        if (!row_is_null && element_nulls != nullptr) {
            // Spark checks every entry for NULL before it builds the map, so a NULL entry wins over a NULL or a
            // repeated key of an earlier entry
            for (uint32_t i = begin; i < end; ++i) {
                if (element_nulls->get_data()[i] != 0) {
                    row_is_null = true;
                    break;
                }
            }
        }
        if (row_is_null) {
            null_flags[row] = 1;
            has_null = true;
            map_offsets->append(offset);
            continue;
        }
        const auto duplicate = [&](uint32_t i) {
            return raise(context, "DUPLICATED_MAP_KEY",
                         "Duplicate map key " + key_text(key_type, input_keys.get(), i, mode) +
                                 " was found, please check the input data. If you want to remove the "
                                 "duplicated keys, you can set \"spark.sql.mapKeyDedupPolicy\" to "
                                 "\"LAST_WIN\" so that the key inserted at last takes precedence.");
        };
        // in entry order: a NULL key is reported at its entry, a repeated key at its second entry
        if (end - begin <= kPairwiseLimit) {
            for (uint32_t i = begin; i < end; ++i) {
                if (keys->is_null(i)) {
                    return raise(context, "NULL_MAP_KEY", "Cannot use null as map key.");
                }
                for (uint32_t j = begin; j < i; ++j) {
                    if (hashes[j] == hashes[i] && keys->equals(j, *keys, i)) {
                        return duplicate(i);
                    }
                }
            }
        } else {
            std::unordered_multimap<uint32_t, uint32_t> seen;
            seen.reserve(end - begin);
            for (uint32_t i = begin; i < end; ++i) {
                if (keys->is_null(i)) {
                    return raise(context, "NULL_MAP_KEY", "Cannot use null as map key.");
                }
                const auto range = seen.equal_range(hashes[i]);
                for (auto it = range.first; it != range.second; ++it) {
                    if (keys->equals(it->second, *keys, i)) {
                        return duplicate(i);
                    }
                }
                seen.emplace(hashes[i], i);
            }
        }
        if (end > begin) {
            map_keys->append(*keys, begin, end - begin);
            map_values->append(*values, begin, end - begin);
        }
        offset += end - begin;
        map_offsets->append(offset);
    }

    // a map column keeps nullable keys and values
    MutableColumnPtr key_column = std::move(map_keys);
    MutableColumnPtr value_column = std::move(map_values);
    if (!key_column->is_nullable()) {
        const size_t size = key_column->size();
        key_column = NullableColumn::create(std::move(key_column), NullColumn::create(size, 0));
    }
    if (!value_column->is_nullable()) {
        const size_t size = value_column->size();
        value_column = NullableColumn::create(std::move(value_column), NullColumn::create(size, 0));
    }
    auto map = MapColumn::create(std::move(key_column), std::move(value_column), std::move(map_offsets));
    if (!has_null) {
        return map;
    }
    return NullableColumn::create(std::move(map), std::move(result_nulls));
}

} // namespace starrocks

#include "gen_cpp/opcode/SparkMapFunctions.inc"
