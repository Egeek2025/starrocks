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

#include "exprs/spark_json_functions.h"

#include <cctz/civil_time.h>
#include <cctz/time_zone.h>

#include <chrono>
#include <cmath>
#include <cstdio>
#include <string>

#include "column/array_column.h"
#include "column/binary_column.h"
#include "column/column_builder.h"
#include "column/column_helper.h"
#include "column/const_column.h"
#include "column/decimalv3_column.h"
#include "column/fixed_length_column.h"
#include "column/map_column.h"
#include "column/nullable_column.h"
#include "column/struct_column.h"
#include "exprs/base64.h"
#include "exprs/spark_digit_mode.h"
#include "gutil/casts.h"
#include "runtime/runtime_state.h"
#include "types/logical_type.h"
#include "util/java_double_to_string.h"

namespace starrocks {

namespace {

constexpr const char* kFunctionName = "spark_to_json";

// A value of a column at a row, after the const and nullable wrappers are taken off.
struct Cell {
    const Column* data;
    size_t row;
    bool is_null;
};

Cell resolve(const Column* column, size_t row) {
    if (column->is_constant()) {
        return resolve(down_cast<const ConstColumn*>(column)->data_column().get(), 0);
    }
    if (column->is_nullable()) {
        const auto* nullable = down_cast<const NullableColumn*>(column);
        if (nullable->is_null(row)) {
            return {nullptr, row, true};
        }
        return {nullable->data_column().get(), row, false};
    }
    return {column, row, false};
}

Slice slice_at(const Column* column, size_t row) {
    if (column->is_large_binary()) {
        return down_cast<const LargeBinaryColumn*>(column)->get_slice(row);
    }
    return down_cast<const BinaryColumn*>(column)->get_slice(row);
}

template <typename T>
const T& fixed_at(const Column* column, size_t row) {
    return down_cast<const FixedLengthColumn<T>*>(column)->get_data()[row];
}

// The decimal digits of |value|; int128 covers DECIMAL(38) and every narrower decimal.
std::string abs_digits(int128_t value) {
    using U = unsigned __int128;
    U u = value < 0 ? static_cast<U>(0) - static_cast<U>(value) : static_cast<U>(value);
    if (u == 0) {
        return "0";
    }
    char buffer[48];
    int pos = sizeof(buffer);
    while (u != 0) {
        buffer[--pos] = static_cast<char>('0' + static_cast<int>(u % 10));
        u /= 10;
    }
    return std::string(buffer + pos, sizeof(buffer) - pos);
}

template <typename T>
int128_t decimal_unscaled(const Column* column, size_t row) {
    return static_cast<int128_t>(down_cast<const DecimalV3Column<T>*>(column)->get_data()[row]);
}

// java.math.BigDecimal.toString of unscaledValue * 10^-scale, scale >= 0: the plain text unless the adjusted
// exponent is below -6, then the scientific form (new BigDecimal("0E-8"), 1.0E-7 as 1.0E-7).
void append_java_big_decimal(int128_t unscaled, int scale, std::string* out) {
    const std::string digits = abs_digits(unscaled);
    if (unscaled < 0) {
        out->push_back('-');
    }
    const int length = static_cast<int>(digits.size());
    if (scale == 0) {
        out->append(digits);
        return;
    }
    const int adjusted = length - 1 - scale;
    if (adjusted >= -6) {
        if (length > scale) {
            out->append(digits, 0, length - scale);
            out->push_back('.');
            out->append(digits, length - scale, scale);
        } else {
            out->append("0.");
            out->append(scale - length, '0');
            out->append(digits);
        }
        return;
    }
    out->push_back(digits[0]);
    if (length > 1) {
        out->push_back('.');
        out->append(digits, 1, length - 1);
    }
    out->push_back('E');
    out->append(std::to_string(adjusted));
}

// Jackson's string escaping: the quote, the backslash and the control characters below 0x20 (\b \t \n \f \r,
// the others as \u00XX with uppercase hex digits). A slash and every byte from 0x20 up are written as they are.
void append_json_string(const Slice& text, std::string* out) {
    static constexpr char kHex[] = "0123456789ABCDEF";
    out->push_back('"');
    for (size_t i = 0; i < text.size; ++i) {
        const auto c = static_cast<unsigned char>(text.data[i]);
        switch (c) {
        case '"':
            out->append("\\\"");
            break;
        case '\\':
            out->append("\\\\");
            break;
        case '\b':
            out->append("\\b");
            break;
        case '\t':
            out->append("\\t");
            break;
        case '\n':
            out->append("\\n");
            break;
        case '\f':
            out->append("\\f");
            break;
        case '\r':
            out->append("\\r");
            break;
        default:
            if (c < 0x20) {
                out->append("\\u00");
                out->push_back(kHex[c >> 4]);
                out->push_back(kHex[c & 0xF]);
            } else {
                out->push_back(static_cast<char>(c));
            }
        }
    }
    out->push_back('"');
}

// The instant of a session zone wall clock: the earlier offset for a repeated wall clock, like Spark's
// ZonedDateTime.of; a wall clock inside a gap does not come from Spark and takes the offset before the gap.
cctz::time_point<cctz::seconds> wall_clock_instant(const cctz::civil_second& wall, const cctz::time_zone& zone) {
    return zone.lookup(wall).pre;
}

class SparkJsonWriter {
public:
    SparkJsonWriter(DigitMode mode, cctz::time_zone zone) : _mode(mode), _zone(std::move(zone)) {}

    Status write(const TypeDescriptor& type, const Column* column, size_t row, std::string* out) const {
        const Cell cell = resolve(column, row);
        if (cell.is_null) {
            out->append("null");
            return Status::OK();
        }
        return write_value(type, cell.data, cell.row, out);
    }

    // A value that is not NULL, of a column without the const and nullable wrappers.
    Status write_value(const TypeDescriptor& type, const Column* data, size_t row, std::string* out) const {
        switch (type.type) {
        case TYPE_ARRAY:
            return write_array(type, data, row, out);
        case TYPE_MAP:
            return write_map(type, data, row, out);
        case TYPE_STRUCT:
            return write_struct(type, data, row, out);
        case TYPE_FLOAT:
        case TYPE_DOUBLE: {
            const double value = type.type == TYPE_DOUBLE ? fixed_at<double>(data, row) : fixed_at<float>(data, row);
            if (std::isnan(value) || std::isinf(value)) {
                // Spark writes the non finite values as strings (JacksonGenerator, QUOTE_NON_NUMERIC_NUMBERS)
                out->push_back('"');
                RETURN_IF_ERROR(append_scalar_text(type, data, row, out));
                out->push_back('"');
                return Status::OK();
            }
            return append_scalar_text(type, data, row, out);
        }
        case TYPE_CHAR:
        case TYPE_VARCHAR:
            append_json_string(slice_at(data, row), out);
            return Status::OK();
        case TYPE_VARBINARY: {
            const Slice bytes = slice_at(data, row);
            std::string encoded(4 * ((bytes.size + 2) / 3) + 1, '\0');
            const size_t length = base64_encode2(reinterpret_cast<const unsigned char*>(bytes.data), bytes.size,
                                                 reinterpret_cast<unsigned char*>(encoded.data()));
            encoded.resize(length);
            append_json_string(Slice(encoded), out);
            return Status::OK();
        }
        case TYPE_DATE:
            out->push_back('"');
            out->append(fixed_at<DateValue>(data, row).to_string());
            out->push_back('"');
            return Status::OK();
        case TYPE_DATETIME:
            out->push_back('"');
            append_timestamp(fixed_at<TimestampValue>(data, row), out);
            out->push_back('"');
            return Status::OK();
        default:
            return append_scalar_text(type, data, row, out);
        }
    }

private:
    // The text of a number or a boolean, also the text of a map key of those types.
    Status append_scalar_text(const TypeDescriptor& type, const Column* data, size_t row, std::string* out) const {
        switch (type.type) {
        case TYPE_BOOLEAN:
            out->append(fixed_at<uint8_t>(data, row) != 0 ? "true" : "false");
            return Status::OK();
        case TYPE_TINYINT:
            out->append(std::to_string(fixed_at<int8_t>(data, row)));
            return Status::OK();
        case TYPE_SMALLINT:
            out->append(std::to_string(fixed_at<int16_t>(data, row)));
            return Status::OK();
        case TYPE_INT:
            out->append(std::to_string(fixed_at<int32_t>(data, row)));
            return Status::OK();
        case TYPE_BIGINT:
            out->append(std::to_string(fixed_at<int64_t>(data, row)));
            return Status::OK();
        case TYPE_LARGEINT: {
            const int128_t value = fixed_at<int128_t>(data, row);
            if (value < 0) {
                out->push_back('-');
            }
            out->append(abs_digits(value));
            return Status::OK();
        }
        case TYPE_FLOAT: {
            char buffer[JAVA_DOUBLE_TO_STRING_MAX_LENGTH];
            out->append(buffer, java_float_to_chars(fixed_at<float>(data, row), _mode, buffer));
            return Status::OK();
        }
        case TYPE_DOUBLE: {
            char buffer[JAVA_DOUBLE_TO_STRING_MAX_LENGTH];
            out->append(buffer, java_double_to_chars(fixed_at<double>(data, row), _mode, buffer));
            return Status::OK();
        }
        case TYPE_DECIMAL32:
            append_java_big_decimal(decimal_unscaled<int32_t>(data, row), type.scale, out);
            return Status::OK();
        case TYPE_DECIMAL64:
            append_java_big_decimal(decimal_unscaled<int64_t>(data, row), type.scale, out);
            return Status::OK();
        case TYPE_DECIMAL128:
            append_java_big_decimal(decimal_unscaled<int128_t>(data, row), type.scale, out);
            return Status::OK();
        default:
            return Status::NotSupported(std::string(kFunctionName) + " does not support the type " +
                                        type.debug_string());
        }
    }

    void append_timestamp(const TimestampValue& value, std::string* out) const {
        int year, month, day, hour, minute, second, usec;
        value.to_timestamp(&year, &month, &day, &hour, &minute, &second, &usec);
        const cctz::civil_second wall(year, month, day, hour, minute, second);
        const int offset = _zone.lookup(wall_clock_instant(wall, _zone)).offset;
        char buffer[64];
        int length = snprintf(buffer, sizeof(buffer), "%04d-%02d-%02dT%02d:%02d:%02d.%03d", year, month, day, hour,
                              minute, second, usec / 1000);
        out->append(buffer, length);
        if (offset == 0) {
            // the XXX pattern letter writes Z for a zero offset
            out->push_back('Z');
            return;
        }
        const int abs_offset = offset < 0 ? -offset : offset;
        length = snprintf(buffer, sizeof(buffer), "%c%02d:%02d", offset < 0 ? '-' : '+', abs_offset / 3600,
                          (abs_offset % 3600) / 60);
        out->append(buffer, length);
    }

    // Spark writes the toString of the key's internal value as the field name.
    Status append_map_key(const TypeDescriptor& type, const Column* keys, size_t row, std::string* out) const {
        const Cell cell = resolve(keys, row);
        std::string text;
        if (cell.is_null) {
            // a Spark map has no NULL key; a StarRocks one is written as the name null
            text = "null";
        } else {
            switch (type.type) {
            case TYPE_CHAR:
            case TYPE_VARCHAR:
                append_json_string(slice_at(cell.data, cell.row), out);
                return Status::OK();
            case TYPE_DATE:
                text = std::to_string(fixed_at<DateValue>(cell.data, cell.row).to_days_since_unix_epoch());
                break;
            case TYPE_DATETIME: {
                int year, month, day, hour, minute, second, usec;
                fixed_at<TimestampValue>(cell.data, cell.row)
                        .to_timestamp(&year, &month, &day, &hour, &minute, &second, &usec);
                const auto instant =
                        wall_clock_instant(cctz::civil_second(year, month, day, hour, minute, second), _zone);
                const int64_t seconds = instant.time_since_epoch().count();
                text = std::to_string(seconds * 1000000 + usec);
                break;
            }
            default:
                RETURN_IF_ERROR(append_scalar_text(type, cell.data, cell.row, &text));
            }
        }
        append_json_string(Slice(text), out);
        return Status::OK();
    }

    Status write_array(const TypeDescriptor& type, const Column* data, size_t row, std::string* out) const {
        const auto* array = down_cast<const ArrayColumn*>(data);
        const auto& offsets = array->offsets().get_data();
        out->push_back('[');
        for (uint32_t i = offsets[row]; i < offsets[row + 1]; ++i) {
            if (i != offsets[row]) {
                out->push_back(',');
            }
            RETURN_IF_ERROR(write(type.children[0], array->elements_column().get(), i, out));
        }
        out->push_back(']');
        return Status::OK();
    }

    Status write_map(const TypeDescriptor& type, const Column* data, size_t row, std::string* out) const {
        const auto* map = down_cast<const MapColumn*>(data);
        const auto& offsets = map->offsets().get_data();
        out->push_back('{');
        for (uint32_t i = offsets[row]; i < offsets[row + 1]; ++i) {
            if (i != offsets[row]) {
                out->push_back(',');
            }
            RETURN_IF_ERROR(append_map_key(type.children[0], map->keys_column().get(), i, out));
            out->push_back(':');
            RETURN_IF_ERROR(write(type.children[1], map->values_column().get(), i, out));
        }
        out->push_back('}');
        return Status::OK();
    }

    Status write_struct(const TypeDescriptor& type, const Column* data, size_t row, std::string* out) const {
        const auto* fields = down_cast<const StructColumn*>(data);
        out->push_back('{');
        bool first = true;
        for (size_t i = 0; i < type.children.size(); ++i) {
            const Cell cell = resolve(fields->field_column_raw_ptr(i), row);
            if (cell.is_null) {
                // JSONOptions.ignoreNullFields defaults to true for to_json
                continue;
            }
            if (!first) {
                out->push_back(',');
            }
            first = false;
            append_json_string(Slice(type.field_names[i]), out);
            out->push_back(':');
            RETURN_IF_ERROR(write_value(type.children[i], cell.data, cell.row, out));
        }
        out->push_back('}');
        return Status::OK();
    }

    const DigitMode _mode;
    const cctz::time_zone _zone;
};

// Batch 16 (batch16-leftovers.md 1.4): Spark's CAST of an ARRAY, a MAP or a STRUCT to STRING (Cast.castToString,
// spark.sql.legacy.castComplexTypesToString.enabled=false): "[1, 2]", "{a -> 1, b -> 2}", "{1, x}" (the struct
// writes its values only), a NULL element, map value or field as null, at any depth. An element is written as Spark
// casts it to STRING: a string or a binary as it is (no quotes), a FLOAT or DOUBLE with the Java text of the Spark
// version (1.0E20, -0.0, NaN, Infinity), a DECIMAL as BigDecimal.toString (1.50, 0E-8, 1.000E-7: Spark's
// Decimal.toString, the same text as to_json), a BOOLEAN as true/false, a DATE as
// yyyy-MM-dd, a TIMESTAMP as yyyy-MM-dd HH:mm:ss with the fraction digits up to the last non-zero one. Measured on
// Spark 3.5.2 and 4.2.0, b16_cs_* and the scratch probes listed in audit-b16.md; both versions write the same text.
class SparkComplexStringWriter {
public:
    explicit SparkComplexStringWriter(DigitMode mode) : _mode(mode) {}

    Status write(const TypeDescriptor& type, const Column* column, size_t row, std::string* out) const {
        const Cell cell = resolve(column, row);
        if (cell.is_null) {
            out->append("null");
            return Status::OK();
        }
        return write_value(type, cell.data, cell.row, out);
    }

    // A value that is not NULL, of a column without the const and nullable wrappers.
    Status write_value(const TypeDescriptor& type, const Column* data, size_t row, std::string* out) const {
        switch (type.type) {
        case TYPE_ARRAY: {
            const auto* array = down_cast<const ArrayColumn*>(data);
            const auto& offsets = array->offsets().get_data();
            out->push_back('[');
            for (uint32_t i = offsets[row]; i < offsets[row + 1]; ++i) {
                if (i != offsets[row]) {
                    out->append(", ");
                }
                RETURN_IF_ERROR(write(type.children[0], array->elements_column().get(), i, out));
            }
            out->push_back(']');
            return Status::OK();
        }
        case TYPE_MAP: {
            const auto* map = down_cast<const MapColumn*>(data);
            const auto& offsets = map->offsets().get_data();
            out->push_back('{');
            for (uint32_t i = offsets[row]; i < offsets[row + 1]; ++i) {
                if (i != offsets[row]) {
                    out->append(", ");
                }
                RETURN_IF_ERROR(write(type.children[0], map->keys_column().get(), i, out));
                out->append(" -> ");
                RETURN_IF_ERROR(write(type.children[1], map->values_column().get(), i, out));
            }
            out->push_back('}');
            return Status::OK();
        }
        case TYPE_STRUCT: {
            const auto* fields = down_cast<const StructColumn*>(data);
            out->push_back('{');
            for (size_t i = 0; i < type.children.size(); ++i) {
                if (i != 0) {
                    out->append(", ");
                }
                RETURN_IF_ERROR(write(type.children[i], fields->field_column_raw_ptr(i), row, out));
            }
            out->push_back('}');
            return Status::OK();
        }
        case TYPE_CHAR:
        case TYPE_VARCHAR:
        case TYPE_VARBINARY: {
            const Slice text = slice_at(data, row);
            out->append(text.data, text.size);
            return Status::OK();
        }
        case TYPE_BOOLEAN:
            out->append(fixed_at<uint8_t>(data, row) != 0 ? "true" : "false");
            return Status::OK();
        case TYPE_TINYINT:
            out->append(std::to_string(fixed_at<int8_t>(data, row)));
            return Status::OK();
        case TYPE_SMALLINT:
            out->append(std::to_string(fixed_at<int16_t>(data, row)));
            return Status::OK();
        case TYPE_INT:
            out->append(std::to_string(fixed_at<int32_t>(data, row)));
            return Status::OK();
        case TYPE_BIGINT:
            out->append(std::to_string(fixed_at<int64_t>(data, row)));
            return Status::OK();
        case TYPE_LARGEINT: {
            const int128_t value = fixed_at<int128_t>(data, row);
            if (value < 0) {
                out->push_back('-');
            }
            out->append(abs_digits(value));
            return Status::OK();
        }
        case TYPE_FLOAT: {
            char buffer[JAVA_DOUBLE_TO_STRING_MAX_LENGTH];
            out->append(buffer, java_float_to_chars(fixed_at<float>(data, row), _mode, buffer));
            return Status::OK();
        }
        case TYPE_DOUBLE: {
            char buffer[JAVA_DOUBLE_TO_STRING_MAX_LENGTH];
            out->append(buffer, java_double_to_chars(fixed_at<double>(data, row), _mode, buffer));
            return Status::OK();
        }
        case TYPE_DECIMAL32:
            append_java_big_decimal(decimal_unscaled<int32_t>(data, row), type.scale, out);
            return Status::OK();
        case TYPE_DECIMAL64:
            append_java_big_decimal(decimal_unscaled<int64_t>(data, row), type.scale, out);
            return Status::OK();
        case TYPE_DECIMAL128:
            append_java_big_decimal(decimal_unscaled<int128_t>(data, row), type.scale, out);
            return Status::OK();
        case TYPE_DATE:
            out->append(fixed_at<DateValue>(data, row).to_string());
            return Status::OK();
        case TYPE_DATETIME: {
            int year, month, day, hour, minute, second, usec;
            fixed_at<TimestampValue>(data, row).to_timestamp(&year, &month, &day, &hour, &minute, &second, &usec);
            char buffer[64];
            int length = snprintf(buffer, sizeof(buffer), "%04d-%02d-%02d %02d:%02d:%02d", year, month, day, hour,
                                  minute, second);
            out->append(buffer, length);
            if (usec != 0) {
                // Spark's TimestampFormatter writes the fraction up to its last non-zero digit (.123, .000001)
                length = snprintf(buffer, sizeof(buffer), ".%06d", usec);
                while (length > 1 && buffer[length - 1] == '0') {
                    --length;
                }
                out->append(buffer, length);
            }
            return Status::OK();
        }
        default:
            return Status::NotSupported("spark_complex_to_string does not support the type " + type.debug_string());
        }
    }

private:
    const DigitMode _mode;
};

} // namespace

StatusOr<ColumnPtr> SparkJsonFunctions::to_json(FunctionContext* context, const Columns& columns) {
    if (columns.size() != 2) {
        return Status::InvalidArgument(std::string(kFunctionName) + " expects 2 arguments");
    }
    ASSIGN_OR_RETURN(const DigitMode mode, spark_version_mode(columns[1], kFunctionName));
    const FunctionContext::TypeDesc* type = context->get_arg_type(0);
    if (type == nullptr ||
        (type->type != TYPE_STRUCT && type->type != TYPE_MAP && type->type != TYPE_ARRAY && type->type != TYPE_NULL)) {
        return Status::InvalidArgument(std::string(kFunctionName) + " expects a STRUCT, MAP or ARRAY argument");
    }
    const ColumnPtr& input = columns[0];
    const size_t num_rows = input->size();
    if (input->only_null() || type->type == TYPE_NULL) {
        return ColumnHelper::create_const_null_column(num_rows);
    }
    const cctz::time_zone zone =
            context->state() != nullptr ? context->state()->timezone_obj() : cctz::utc_time_zone();
    const SparkJsonWriter writer(mode, zone);
    std::string buffer;
    if (input->is_constant()) {
        // one value for every row: written once, a NULL constant stays a NULL constant
        const Cell cell = resolve(input.get(), 0);
        if (cell.is_null) {
            return ColumnHelper::create_const_null_column(num_rows);
        }
        RETURN_IF_ERROR(writer.write_value(*type, cell.data, cell.row, &buffer));
        auto data = BinaryColumn::create();
        data->append(Slice(buffer));
        return ConstColumn::create(std::move(data), num_rows);
    }
    ColumnBuilder<TYPE_VARCHAR> builder(static_cast<int32_t>(num_rows));
    for (size_t row = 0; row < num_rows; ++row) {
        const Cell cell = resolve(input.get(), row);
        if (cell.is_null) {
            builder.append_null();
            continue;
        }
        buffer.clear();
        RETURN_IF_ERROR(writer.write_value(*type, cell.data, cell.row, &buffer));
        builder.append(Slice(buffer));
    }
    return builder.build(false);
}

StatusOr<ColumnPtr> SparkJsonFunctions::complex_to_string(FunctionContext* context, const Columns& columns) {
    constexpr const char* kName = "spark_complex_to_string";
    if (columns.size() != 2) {
        return Status::InvalidArgument(std::string(kName) + " expects 2 arguments");
    }
    ASSIGN_OR_RETURN(const DigitMode mode, spark_version_mode(columns[1], kName));
    const FunctionContext::TypeDesc* type = context != nullptr ? context->get_arg_type(0) : nullptr;
    if (type == nullptr || (type->type != TYPE_STRUCT && type->type != TYPE_MAP && type->type != TYPE_ARRAY)) {
        return Status::InvalidArgument(std::string(kName) + " expects a STRUCT, MAP or ARRAY argument");
    }
    const ColumnPtr& input = columns[0];
    const size_t num_rows = input->size();
    if (input->only_null()) {
        return ColumnHelper::create_const_null_column(num_rows);
    }
    const SparkComplexStringWriter writer(mode);
    std::string buffer;
    if (input->is_constant()) {
        // one value for every row: written once
        const Cell cell = resolve(input.get(), 0);
        if (cell.is_null) {
            return ColumnHelper::create_const_null_column(num_rows);
        }
        RETURN_IF_ERROR(writer.write_value(*type, cell.data, cell.row, &buffer));
        auto data = BinaryColumn::create();
        data->append(Slice(buffer));
        return ConstColumn::create(std::move(data), num_rows);
    }
    ColumnBuilder<TYPE_VARCHAR> builder(static_cast<int32_t>(num_rows));
    for (size_t row = 0; row < num_rows; ++row) {
        const Cell cell = resolve(input.get(), row);
        if (cell.is_null) {
            builder.append_null();
            continue;
        }
        buffer.clear();
        RETURN_IF_ERROR(writer.write_value(*type, cell.data, cell.row, &buffer));
        builder.append(Slice(buffer));
    }
    return builder.build(false);
}

} // namespace starrocks

#include "gen_cpp/opcode/SparkJsonFunctions.inc"
