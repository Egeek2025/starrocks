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

// The key checks of one map, the entries [begin, end) in entry order, as Spark's ArrayBasedMapBuilder.put makes them
// with spark.sql.mapKeyDedupPolicy=EXCEPTION: a NULL key raises [NULL_MAP_KEY] at its entry, a repeated key
// [DUPLICATED_MAP_KEY] at its second entry, printed from `input_keys` (the keys as written; `keys` may be the
// normalized copy). `hashes` holds the fnv hash of every element of `keys`. A row of up to kPairwiseLimit entries
// compares its keys pairwise (hash first); a longer row has a map of its own, sized for it: one map cleared for every
// row costs its largest bucket array on every later row. Shared by map_from_entries (batch 13) and map_from_arrays
// (batch 16).
Status check_map_keys(FunctionContext* context, const TypeDescriptor* key_type, const ColumnPtr& keys,
                      const ColumnPtr& input_keys, const uint32_t* hashes, uint32_t begin, uint32_t end,
                      DigitMode mode) {
    const auto duplicate = [&](uint32_t i) {
        return raise(context, "DUPLICATED_MAP_KEY",
                     "Duplicate map key " + key_text(key_type, input_keys.get(), i, mode) +
                             " was found, please check the input data. If you want to remove the "
                             "duplicated keys, you can set \"spark.sql.mapKeyDedupPolicy\" to "
                             "\"LAST_WIN\" so that the key inserted at last takes precedence.");
    };
    constexpr uint32_t kPairwiseLimit = 16;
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
        return Status::OK();
    }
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
    return Status::OK();
}

// One fnv hash per element of `keys` (fnv_hash adds to the seed, which starts at 0).
std::unique_ptr<uint32_t[]> key_hashes(const ColumnPtr& keys) {
    const size_t num_elements = keys->size();
    std::unique_ptr<uint32_t[]> hashes(new uint32_t[num_elements == 0 ? 1 : num_elements]());
    if (num_elements > 0) {
        keys->fnv_hash(hashes.get(), 0, static_cast<uint32_t>(num_elements));
    }
    return hashes;
}

// The map column of the result: a map keeps nullable keys and values.
ColumnPtr make_map(MutableColumnPtr key_column, MutableColumnPtr value_column, UInt32Column::MutablePtr offsets,
                   NullColumn::MutablePtr nulls, bool has_null) {
    if (!key_column->is_nullable()) {
        const size_t size = key_column->size();
        key_column = NullableColumn::create(std::move(key_column), NullColumn::create(size, 0));
    }
    if (!value_column->is_nullable()) {
        const size_t size = value_column->size();
        value_column = NullableColumn::create(std::move(value_column), NullColumn::create(size, 0));
    }
    auto map = MapColumn::create(std::move(key_column), std::move(value_column), std::move(offsets));
    if (!has_null) {
        return ColumnPtr(std::move(map));
    }
    return ColumnPtr(NullableColumn::create(std::move(map), std::move(nulls)));
}

// An ARRAY argument without its const and nullable wrappers: the array column and the NULL flags of its rows.
struct ArrayArg {
    ColumnPtr holder;
    const ArrayColumn* array = nullptr;
    const NullColumn* nulls = nullptr;
};

ArrayArg unpack_array(const ColumnPtr& column, size_t num_rows) {
    ArrayArg arg;
    arg.holder = ColumnHelper::unpack_and_duplicate_const_column(num_rows, column);
    if (arg.holder->is_nullable()) {
        const auto* nullable = down_cast<const NullableColumn*>(arg.holder.get());
        arg.nulls = nullable->null_column_raw_ptr();
        arg.array = down_cast<const ArrayColumn*>(nullable->data_column().get());
    } else {
        arg.array = down_cast<const ArrayColumn*>(arg.holder.get());
    }
    return arg;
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

    // one hash per key element, for the duplicate check of every row
    const std::unique_ptr<uint32_t[]> hashes = key_hashes(keys);

    auto result_nulls = NullColumn::create(num_rows, 0);
    auto& null_flags = result_nulls->get_data();
    bool has_null = false;
    auto map_offsets = UInt32Column::create();
    map_offsets->reserve(num_rows + 1);
    map_offsets->append(0);
    auto map_keys = keys->clone_empty();
    auto map_values = values->clone_empty();
    uint32_t offset = 0;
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
        // in entry order: a NULL key is reported at its entry, a repeated key at its second entry
        RETURN_IF_ERROR(check_map_keys(context, key_type, keys, input_keys, hashes.get(), begin, end, mode));
        if (end > begin) {
            map_keys->append(*keys, begin, end - begin);
            map_values->append(*values, begin, end - begin);
        }
        offset += end - begin;
        map_offsets->append(offset);
    }

    return make_map(std::move(map_keys), std::move(map_values), std::move(map_offsets), std::move(result_nulls),
                    has_null);
}

StatusOr<ColumnPtr> SparkMapFunctions::map_from_arrays(FunctionContext* context, const Columns& columns) {
    constexpr const char* kName = "spark_map_from_arrays";
    if (columns.size() != 4) {
        return Status::InvalidArgument(std::string(kName) + " expects 4 arguments");
    }
    ASSIGN_OR_RETURN(const DigitMode mode, spark_version_mode(columns[2], kName));
    if (!columns[3]->is_constant() || columns[3]->only_null()) {
        return Status::InvalidArgument(std::string(kName) + ": the constant map flag must be a non-NULL constant");
    }
    const bool constant_map = ColumnHelper::get_const_value<TYPE_BOOLEAN>(columns[3]) != 0;
    const size_t num_rows = columns[0]->size();
    if (columns[0]->only_null() || columns[1]->only_null()) {
        return ColumnHelper::create_const_null_column(num_rows);
    }
    // the element type of the key array, for the text of a repeated key and the -0.0 rule
    const FunctionContext::TypeDesc* keys_type = context != nullptr ? context->get_arg_type(0) : nullptr;
    const TypeDescriptor* key_type =
            keys_type != nullptr && keys_type->type == TYPE_ARRAY && keys_type->children.size() == 1
                    ? &keys_type->children[0]
                    : nullptr;
    const ArrayArg key_arrays = unpack_array(columns[0], num_rows);
    const ArrayArg value_arrays = unpack_array(columns[1], num_rows);
    const auto& key_offsets = key_arrays.array->offsets().get_data();
    const auto& value_offsets = value_arrays.array->offsets().get_data();
    const ColumnPtr& input_keys = key_arrays.array->elements_column();
    const ColumnPtr& values = value_arrays.array->elements_column();
    // Spark 4.2 compares a -0.0 key as 0.0 (b16_mfa_literal_key, b16_mfa_column_key: DUPLICATED_MAP_KEY) and keeps
    // the key as written in the map it builds (b16_mfa_single_key: -0.0), except for a map() of constants, which its
    // optimizer folds with the keys normalized (b16_map_literal_key: 0.0; a map() with a column keeps -0.0,
    // b16_map_column_key). Spark 3.5 compares and keeps every key as written.
    const ColumnPtr compared_keys =
            mode == DigitMode::SHORTEST ? normalized_keys(key_type, input_keys) : input_keys;
    const ColumnPtr& stored_keys = constant_map ? compared_keys : input_keys;
    const std::unique_ptr<uint32_t[]> hashes = key_hashes(compared_keys);

    auto result_nulls = NullColumn::create(num_rows, 0);
    auto& null_flags = result_nulls->get_data();
    bool has_null = false;
    auto map_offsets = UInt32Column::create();
    map_offsets->reserve(num_rows + 1);
    map_offsets->append(0);
    auto map_keys = input_keys->clone_empty();
    auto map_values = values->clone_empty();
    uint32_t offset = 0;
    for (size_t row = 0; row < num_rows; ++row) {
        // a NULL key array or a NULL value array is a NULL map (b16_mfa_null_arrays)
        if ((key_arrays.nulls != nullptr && key_arrays.nulls->get_data()[row] != 0) ||
            (value_arrays.nulls != nullptr && value_arrays.nulls->get_data()[row] != 0)) {
            null_flags[row] = 1;
            has_null = true;
            map_offsets->append(offset);
            continue;
        }
        const uint32_t begin = key_offsets[row];
        const uint32_t end = key_offsets[row + 1];
        const uint32_t value_begin = value_offsets[row];
        if (value_offsets[row + 1] - value_begin != end - begin) {
            // Spark's message, which has no error class (b16_mfa_length, 3.5.2 and 4.2.0)
            Status status =
                    Status::InvalidArgument("The key array and value array of MapData must have the same length.");
            if (context != nullptr) {
                context->set_error(std::string(status.message()).c_str());
            }
            return status;
        }
        RETURN_IF_ERROR(check_map_keys(context, key_type, compared_keys, input_keys, hashes.get(), begin, end, mode));
        if (end > begin) {
            map_keys->append(*stored_keys, begin, end - begin);
            map_values->append(*values, value_begin, end - begin);
        }
        offset += end - begin;
        map_offsets->append(offset);
    }
    return make_map(std::move(map_keys), std::move(map_values), std::move(map_offsets), std::move(result_nulls),
                    has_null);
}

} // namespace starrocks

#include "gen_cpp/opcode/SparkMapFunctions.inc"
