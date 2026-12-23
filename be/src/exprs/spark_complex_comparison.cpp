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

// Spark's order of ARRAY and STRUCT values (batch 33 P31-109, audit-b33-fix2.md): the functions behind the = <> <
// <= > >= of the Spark dialect, and the keys of its joins, aggregates and window partitions over such values
// (P31-116, audit-b33-fix3.md). See spark_math_functions.h for the contract.

#include <cstdint>
#include <cstring>
#include <string>
#include <utility>
#include <vector>

#include "column/array_column.h"
#include "column/column_builder.h"
#include "column/column_helper.h"
#include "column/const_column.h"
#include "column/fixed_length_column.h"
#include "column/nullable_column.h"
#include "column/struct_column.h"
#include "exprs/spark_dialect_kernels.h"
#include "exprs/spark_math_functions.h"
#include "gutil/casts.h"

namespace starrocks {

namespace {

// Column::compare_at takes the order of a NULL from this hint: -1 puts NULL before every value. The order of NaN does
// not depend on it (SorterComparator: NaN is the greatest value, -0.0 equals 0.0).
constexpr int kNullsFirst = -1;

// The values of an element or field column, without its null flags.
const Column* value_column(const Column* column) {
    return column->is_nullable() ? down_cast<const NullableColumn*>(column)->data_column().get() : column;
}

bool is_nested(const Column* values) {
    return values->is_array() || values->is_struct();
}

// Spark's InterpretedOrdering / CodeGenerator.genComp of two values of the same type: -1, 0 or 1. Two NULL are equal
// and a NULL is less than any value, at every level below the arguments; an array that is a prefix of the other one is
// the smaller one.
int compare_values(const Column* lhs, size_t left, const Column* rhs, size_t right) {
    const bool left_null = lhs->is_null(left);
    const bool right_null = rhs->is_null(right);
    if (left_null || right_null) {
        return static_cast<int>(right_null) - static_cast<int>(left_null);
    }
    lhs = value_column(lhs);
    rhs = value_column(rhs);
    if (lhs->is_array()) {
        const auto* left_array = down_cast<const ArrayColumn*>(lhs);
        const auto* right_array = down_cast<const ArrayColumn*>(rhs);
        const auto left_offsets = left_array->offsets().immutable_data();
        const auto right_offsets = right_array->offsets().immutable_data();
        const size_t left_begin = left_offsets[left];
        const size_t right_begin = right_offsets[right];
        const size_t left_size = left_offsets[left + 1] - left_begin;
        const size_t right_size = right_offsets[right + 1] - right_begin;
        const Column* left_elements = left_array->elements_column_raw_ptr();
        const Column* right_elements = right_array->elements_column_raw_ptr();
        // the elements column is always nullable: NullableColumn::compare_at handles the NULL elements itself
        const bool nested = is_nested(value_column(left_elements));
        for (size_t i = 0; i < left_size && i < right_size; ++i) {
            const int order = nested ? compare_values(left_elements, left_begin + i, right_elements, right_begin + i)
                                     : left_elements->compare_at(left_begin + i, right_begin + i, *right_elements,
                                                                 kNullsFirst);
            if (order != 0) {
                return order < 0 ? -1 : 1;
            }
        }
        return static_cast<int>(left_size > right_size) - static_cast<int>(left_size < right_size);
    }
    if (lhs->is_struct()) {
        const auto* left_struct = down_cast<const StructColumn*>(lhs);
        const auto* right_struct = down_cast<const StructColumn*>(rhs);
        DCHECK_EQ(left_struct->fields_size(), right_struct->fields_size());
        for (size_t i = 0; i < left_struct->fields_size(); ++i) {
            const int order = compare_values(left_struct->field_column_raw_ptr(i), left,
                                             right_struct->field_column_raw_ptr(i), right);
            if (order != 0) {
                return order;
            }
        }
        return 0;
    }
    const int order = lhs->compare_at(left, right, *rhs, kNullsFirst);
    return static_cast<int>(order > 0) - static_cast<int>(order < 0);
}

enum class KeyKind { ARRAY, STRUCT, FLOAT, DOUBLE, OTHER };

// The columns of a key argument with their kinds, resolved once per call: the argument is the root, the elements of an
// array and the fields of a struct are the children.
struct KeyNode {
    const Column* column = nullptr; // with the null flags
    const Column* values = nullptr;
    KeyKind kind = KeyKind::OTHER;
    std::vector<KeyNode> children;
};

KeyNode make_key_node(const Column* column) {
    KeyNode node;
    node.column = column;
    node.values = value_column(column);
    if (node.values->is_array()) {
        node.kind = KeyKind::ARRAY;
        node.children.emplace_back(
                make_key_node(down_cast<const ArrayColumn*>(node.values)->elements_column_raw_ptr()));
    } else if (node.values->is_struct()) {
        node.kind = KeyKind::STRUCT;
        const auto* fields = down_cast<const StructColumn*>(node.values);
        for (size_t i = 0; i < fields->fields_size(); ++i) {
            node.children.emplace_back(make_key_node(fields->field_column_raw_ptr(i)));
        }
    } else if (dynamic_cast<const DoubleColumn*>(node.values) != nullptr) {
        node.kind = KeyKind::DOUBLE;
    } else if (dynamic_cast<const FloatColumn*>(node.values) != nullptr) {
        node.kind = KeyKind::FLOAT;
    }
    return node;
}

template <typename T>
void append_bytes(T value, std::string* key) {
    key->append(reinterpret_cast<const char*>(&value), sizeof(value));
}

// Every part is self delimiting (a null flag before each value, the length before the elements of an array and before
// the bytes of a string), so two keys are equal exactly when compare_values() is 0.
void append_key(const KeyNode& node, size_t row, std::string* key) {
    if (node.column->is_null(row)) {
        key->push_back('\0');
        return;
    }
    key->push_back('\1');
    switch (node.kind) {
    case KeyKind::ARRAY: {
        const auto offsets = down_cast<const ArrayColumn*>(node.values)->offsets().immutable_data();
        const uint32_t begin = offsets[row];
        const uint32_t end = offsets[row + 1];
        append_bytes(static_cast<uint32_t>(end - begin), key);
        for (uint32_t i = begin; i < end; ++i) {
            append_key(node.children[0], i, key);
        }
        return;
    }
    case KeyKind::STRUCT:
        for (const auto& field : node.children) {
            append_key(field, row, key);
        }
        return;
    case KeyKind::DOUBLE: {
        const auto values = down_cast<const DoubleColumn*>(node.values)->immutable_data();
        append_bytes(spark_kernels::normalize_floating(static_cast<double>(values[row])), key);
        return;
    }
    case KeyKind::FLOAT: {
        const auto values = down_cast<const FloatColumn*>(node.values)->immutable_data();
        append_bytes(spark_kernels::normalize_floating(static_cast<float>(values[row])), key);
        return;
    }
    case KeyKind::OTHER: {
        const size_t offset = key->size();
        key->resize(offset + node.values->serialize_size(row));
        node.values->serialize(row, reinterpret_cast<uint8_t*>(key->data() + offset));
        return;
    }
    }
}

template <typename ColumnType>
bool normalize_floating_values(Column* values) {
    auto* column = dynamic_cast<ColumnType*>(values);
    if (column == nullptr) {
        return false;
    }
    for (auto& value : column->get_data()) {
        value = spark_kernels::normalize_floating(value);
    }
    return true;
}

// Normalizes every FLOAT/DOUBLE value of a column that nobody else holds, at any depth. The values below a NULL are
// normalized as well: they are not read.
void normalize_in_place(Column* column) {
    if (column->is_constant()) {
        normalize_in_place(down_cast<ConstColumn*>(column)->data_column_raw_ptr());
    } else if (column->is_nullable()) {
        normalize_in_place(down_cast<NullableColumn*>(column)->data_column_raw_ptr());
    } else if (column->is_array()) {
        normalize_in_place(down_cast<ArrayColumn*>(column)->elements_column_raw_ptr());
    } else if (column->is_struct()) {
        auto* fields = down_cast<StructColumn*>(column);
        for (size_t i = 0; i < fields->fields_size(); ++i) {
            normalize_in_place(fields->field_column_raw_ptr(i));
        }
    } else if (!normalize_floating_values<DoubleColumn>(column)) {
        normalize_floating_values<FloatColumn>(column);
    }
}

} // namespace

StatusOr<ColumnPtr> SparkMathFunctions::spark_complex_compare(FunctionContext* context, const Columns& columns) {
    if (columns.size() != 2) {
        return Status::InvalidArgument("spark_complex_compare requires 2 arguments");
    }
    const size_t num_rows = columns[0]->size();
    if (columns[0]->only_null() || columns[1]->only_null()) {
        return ColumnHelper::create_const_null_column(num_rows);
    }
    const bool all_const = ColumnHelper::is_all_const(columns);
    const bool left_const = columns[0]->is_constant();
    const bool right_const = columns[1]->is_constant();
    const Column* left = ColumnHelper::get_data_column(columns[0].get());
    const Column* right = ColumnHelper::get_data_column(columns[1].get());
    const size_t rows = all_const ? 1 : num_rows;
    ColumnBuilder<TYPE_TINYINT> builder(static_cast<int32_t>(rows));
    for (size_t row = 0; row < rows; ++row) {
        if (columns[0]->is_null(row) || columns[1]->is_null(row)) {
            builder.append_null();
            continue;
        }
        builder.append(
                static_cast<int8_t>(compare_values(left, left_const ? 0 : row, right, right_const ? 0 : row)));
    }
    if (all_const) {
        return ConstColumn::create(builder.build(false), num_rows);
    }
    return builder.build(false);
}

StatusOr<ColumnPtr> SparkMathFunctions::spark_complex_key(FunctionContext* context, const Columns& columns) {
    if (columns.size() != 1) {
        return Status::InvalidArgument("spark_complex_key requires 1 argument");
    }
    const ColumnPtr& input = columns[0];
    const size_t num_rows = input->size();
    if (input->only_null()) {
        return ColumnHelper::create_const_null_column(num_rows);
    }
    const bool constant = input->is_constant();
    const size_t rows = constant ? 1 : num_rows;
    const KeyNode root = make_key_node(ColumnHelper::get_data_column(input.get()));
    ColumnBuilder<TYPE_VARCHAR> builder(static_cast<int32_t>(rows));
    std::string key;
    for (size_t row = 0; row < rows; ++row) {
        if (input->is_null(row)) {
            builder.append_null();
            continue;
        }
        key.clear();
        append_key(root, row, &key);
        builder.append(Slice(key));
    }
    if (constant) {
        return ConstColumn::create(builder.build(false), num_rows);
    }
    return builder.build(false);
}

StatusOr<ColumnPtr> SparkMathFunctions::spark_complex_normalize(FunctionContext* context, const Columns& columns) {
    if (columns.size() != 1) {
        return Status::InvalidArgument("spark_complex_normalize requires 1 argument");
    }
    const ColumnPtr& input = columns[0];
    if (input->only_null()) {
        return ColumnHelper::create_const_null_column(input->size());
    }
    // the input may be a column of the chunk that other expressions read, clone() copies it at every level
    MutableColumnPtr result = input->clone();
    normalize_in_place(result.get());
    return ColumnPtr(std::move(result));
}

} // namespace starrocks
