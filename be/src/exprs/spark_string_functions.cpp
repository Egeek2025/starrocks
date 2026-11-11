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

#include "exprs/spark_string_functions.h"

#include <cstdint>
#include <limits>
#include <string>
#include <type_traits>

#include "column/column_builder.h"
#include "column/column_helper.h"
#include "column/column_viewer.h"
#include "util/java_double_to_string.h"
#include "util/slice.h"

namespace starrocks {

namespace {

// Mirrors UTF8String.toInt/toLong in Spark 3.5.2. The result is accumulated in negative form so that
// std::numeric_limits<T>::min() can be represented; a wider type is used for accumulation so that an
// overflowing value is detected instead of wrapping (the Java code detects the wrap with a sign check).
template <typename T>
bool parse_spark_integral(const Slice& input, bool allow_decimal, T* value) {
    static_assert(std::is_same_v<T, int32_t> || std::is_same_v<T, int64_t>);
    using Wide = std::conditional_t<std::is_same_v<T, int32_t>, int64_t, __int128_t>;

    const char* data = input.data;
    const int32_t num_bytes = input.size;
    // Spark trims bytes for which Character.isWhitespace or Character.isISOControl is true on the signed byte
    // value: 0x00-0x20 and 0x7F. Bytes >= 0x80 are negative in Java and are not trimmed.
    auto is_trimmable = [](unsigned char ch) { return ch <= 0x20 || ch == 0x7f; };

    int32_t offset = 0;
    while (offset < num_bytes && is_trimmable(static_cast<unsigned char>(data[offset]))) {
        ++offset;
    }
    if (offset == num_bytes) {
        return false;
    }
    int32_t end = num_bytes - 1;
    while (end > offset && is_trimmable(static_cast<unsigned char>(data[end]))) {
        --end;
    }

    char ch = data[offset];
    const bool negative = ch == '-';
    if (negative || ch == '+') {
        if (end - offset == 0) {
            return false;
        }
        ++offset;
    }

    constexpr Wide radix = 10;
    Wide result = 0;
    bool has_fraction = false;
    while (offset <= end) {
        ch = data[offset++];
        if (ch == '.' && allow_decimal) {
            // Lenient mode truncates the fractional part towards zero; it is validated below.
            has_fraction = true;
            break;
        }
        if (ch < '0' || ch > '9') {
            return false;
        }
        result = result * radix - (ch - '0');
        if (result < static_cast<Wide>(std::numeric_limits<T>::min())) {
            return false;
        }
    }

    if (has_fraction) {
        // The fractional part does not change the value, but it has to be well formed.
        while (offset <= end) {
            ch = data[offset++];
            if (ch < '0' || ch > '9') {
                return false;
            }
        }
    }

    if (!negative) {
        result = -result;
        if (result > static_cast<Wide>(std::numeric_limits<T>::max())) {
            return false;
        }
    }
    *value = static_cast<T>(result);
    return true;
}

std::string ansi_cast_error(const Slice& input, const char* target_type) {
    return std::string("Spark ANSI mode: invalid value '") + input.to_string() + "' for CAST AS " + target_type;
}

template <typename T>
StatusOr<ColumnPtr> cast_string_to_integral(FunctionContext* context, const Columns& columns, bool allow_decimal,
                                            bool raise_on_failure, const char* target_type) {
    DCHECK_EQ(columns.size(), 1);
    if (columns.size() != 1) {
        return Status::InvalidArgument("spark string to integer cast expects exactly one argument");
    }

    ColumnViewer<TYPE_VARCHAR> viewer(columns[0]);
    const size_t size = columns[0]->size();
    const bool all_const = ColumnHelper::is_all_const(columns);

    if constexpr (std::is_same_v<T, int32_t>) {
        ColumnBuilder<TYPE_INT> builder(size);
        for (size_t row = 0; row < size; ++row) {
            if (viewer.is_null(row)) {
                builder.append_null();
                continue;
            }
            const Slice value = viewer.value(row);
            int32_t parsed = 0;
            if (parse_spark_integral(value, allow_decimal, &parsed)) {
                builder.append(parsed);
            } else if (raise_on_failure) {
                const std::string error = ansi_cast_error(value, target_type);
                context->set_error(error.c_str());
                return Status::InvalidArgument(error);
            } else {
                builder.append_null();
            }
        }
        return builder.build(all_const);
    } else {
        ColumnBuilder<TYPE_BIGINT> builder(size);
        for (size_t row = 0; row < size; ++row) {
            if (viewer.is_null(row)) {
                builder.append_null();
                continue;
            }
            const Slice value = viewer.value(row);
            int64_t parsed = 0;
            if (parse_spark_integral(value, allow_decimal, &parsed)) {
                builder.append(parsed);
            } else if (raise_on_failure) {
                const std::string error = ansi_cast_error(value, target_type);
                context->set_error(error.c_str());
                return Status::InvalidArgument(error);
            } else {
                builder.append_null();
            }
        }
        return builder.build(all_const);
    }
}

// The ANSI TINYINT/SMALLINT variants parse the same strict form as string_to_int_ansi and then check the target
// range: an out-of-range value has to raise here, because the enclosing TINYINT/SMALLINT cast would return NULL.
template <typename T, LogicalType Type>
StatusOr<ColumnPtr> cast_string_to_narrow_integral_ansi(FunctionContext* context, const Columns& columns,
                                                        const char* target_type) {
    static_assert(std::is_same_v<T, int8_t> || std::is_same_v<T, int16_t>);
    DCHECK_EQ(columns.size(), 1);
    if (columns.size() != 1) {
        return Status::InvalidArgument("spark string to integer cast expects exactly one argument");
    }

    ColumnViewer<TYPE_VARCHAR> viewer(columns[0]);
    const size_t size = columns[0]->size();
    const bool all_const = ColumnHelper::is_all_const(columns);
    ColumnBuilder<Type> builder(size);
    for (size_t row = 0; row < size; ++row) {
        if (viewer.is_null(row)) {
            builder.append_null();
            continue;
        }
        const Slice value = viewer.value(row);
        int32_t parsed = 0;
        if (parse_spark_integral<int32_t>(value, /*allow_decimal=*/false, &parsed) &&
            parsed >= static_cast<int32_t>(std::numeric_limits<T>::min()) &&
            parsed <= static_cast<int32_t>(std::numeric_limits<T>::max())) {
            builder.append(static_cast<T>(parsed));
        } else {
            const std::string error = ansi_cast_error(value, target_type);
            context->set_error(error.c_str());
            return Status::InvalidArgument(error);
        }
    }
    return builder.build(all_const);
}

} // namespace

StatusOr<ColumnPtr> SparkStringFunctions::string_to_int(FunctionContext* context, const Columns& columns) {
    return cast_string_to_integral<int32_t>(context, columns, /*allow_decimal=*/true,
                                            /*raise_on_failure=*/false, "INT");
}

StatusOr<ColumnPtr> SparkStringFunctions::string_to_int_ansi(FunctionContext* context, const Columns& columns) {
    return cast_string_to_integral<int32_t>(context, columns, /*allow_decimal=*/false,
                                            /*raise_on_failure=*/true, "INT");
}

StatusOr<ColumnPtr> SparkStringFunctions::string_to_bigint(FunctionContext* context, const Columns& columns) {
    return cast_string_to_integral<int64_t>(context, columns, /*allow_decimal=*/true,
                                            /*raise_on_failure=*/false, "BIGINT");
}

StatusOr<ColumnPtr> SparkStringFunctions::string_to_bigint_ansi(FunctionContext* context, const Columns& columns) {
    return cast_string_to_integral<int64_t>(context, columns, /*allow_decimal=*/false,
                                            /*raise_on_failure=*/true, "BIGINT");
}

StatusOr<ColumnPtr> SparkStringFunctions::string_to_tinyint_ansi(FunctionContext* context, const Columns& columns) {
    return cast_string_to_narrow_integral_ansi<int8_t, TYPE_TINYINT>(context, columns, "TINYINT");
}

StatusOr<ColumnPtr> SparkStringFunctions::string_to_smallint_ansi(FunctionContext* context, const Columns& columns) {
    return cast_string_to_narrow_integral_ansi<int16_t, TYPE_SMALLINT>(context, columns, "SMALLINT");
}

StatusOr<ColumnPtr> SparkStringFunctions::bool_to_string(FunctionContext* context, const Columns& columns) {
    DCHECK_EQ(columns.size(), 1);
    ColumnViewer<TYPE_BOOLEAN> viewer(columns[0]);
    const size_t num_rows = columns[0]->size();
    const bool all_const = ColumnHelper::is_all_const(columns);
    ColumnBuilder<TYPE_VARCHAR> builder(num_rows);
    static const Slice kTrue("true", 4);
    static const Slice kFalse("false", 5);
    for (size_t row = 0; row < num_rows; ++row) {
        if (viewer.is_null(row)) {
            builder.append_null();
            continue;
        }
        builder.append(viewer.value(row) ? kTrue : kFalse);
    }
    return builder.build(all_const);
}
// The digit mode argument has to be a constant, so that a view keeps the digits it was analyzed with.
StatusOr<DigitMode> spark_constant_digit_mode(const ColumnPtr& column, const char* function_name) {
    if (!column->is_constant() || column->only_null()) {
        return Status::InvalidArgument(std::string(function_name) + ": digit_mode must be a non-NULL constant");
    }
    DigitMode mode;
    const int64_t value = ColumnHelper::get_const_value<TYPE_TINYINT>(column);
    if (!parse_digit_mode(value, &mode)) {
        return Status::InvalidArgument(std::string(function_name) + ": unknown digit_mode " + std::to_string(value));
    }
    return mode;
}

template <LogicalType Type>
StatusOr<ColumnPtr> spark_floating_to_string(const Columns& columns, const char* function_name) {
    if (columns.size() != 2) {
        return Status::InvalidArgument(std::string(function_name) + " expects 2 arguments");
    }
    ASSIGN_OR_RETURN(const DigitMode mode, spark_constant_digit_mode(columns[1], function_name));
    ColumnViewer<Type> viewer(columns[0]);
    const size_t num_rows = columns[0]->is_constant() ? 1 : columns[0]->size();
    const bool all_const = columns[0]->is_constant();
    ColumnBuilder<TYPE_VARCHAR> builder(num_rows);
    char buffer[JAVA_DOUBLE_TO_STRING_MAX_LENGTH];
    for (size_t row = 0; row < num_rows; ++row) {
        if (viewer.is_null(row)) {
            builder.append_null();
            continue;
        }
        size_t length;
        if constexpr (Type == TYPE_DOUBLE) {
            length = java_double_to_chars(viewer.value(row), mode, buffer);
        } else {
            length = java_float_to_chars(viewer.value(row), mode, buffer);
        }
        builder.append(Slice(buffer, length));
    }
    if (all_const) {
        return ConstColumn::create(builder.build(false), columns[0]->size());
    }
    return builder.build(false);
}

StatusOr<ColumnPtr> SparkStringFunctions::double_to_string(FunctionContext* context, const Columns& columns) {
    return spark_floating_to_string<TYPE_DOUBLE>(columns, "spark_double_to_string");
}

StatusOr<ColumnPtr> SparkStringFunctions::float_to_string(FunctionContext* context, const Columns& columns) {
    return spark_floating_to_string<TYPE_FLOAT>(columns, "spark_float_to_string");
}
} // namespace starrocks

#include "gen_cpp/opcode/SparkStringFunctions.inc"
