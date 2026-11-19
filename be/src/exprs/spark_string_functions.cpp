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

#include <cctz/civil_time.h>
#include <cctz/time_zone.h>

#include <algorithm>
#include <cctype>
#include <cerrno>
#include <chrono>
#include <cmath>
#include <cstdint>
#include <cstdlib>
#include <cstring>
#include <limits>
#include <string>
#include <type_traits>

#include "column/array_column.h"
#include "column/binary_column.h"
#include "column/column_builder.h"
#include "column/column_helper.h"
#include "column/column_viewer.h"
#include "column/nullable_column.h"
#include "exprs/regexp_split.h"
#include "exprs/spark_decimal_cast.h"
#include "exprs/spark_dialect_kernels.h"
#include "exprs/spark_errors.h"
#include "exprs/string_functions.h"
#include "runtime/decimalv3.h"
#include "runtime/runtime_state.h"
#include "runtime/time_types.h"
#include "types/date_value.h"
#include "types/timestamp_value.h"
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
    return std::string("[CAST_INVALID_INPUT] The value '") + input.to_string() + "' of the type \"STRING\" cannot be " +
           "cast to \"" + target_type + "\" because it is malformed";
}

Status malformed_error(FunctionContext* context, const Slice& input, const char* target_type) {
    const std::string error = ansi_cast_error(input, target_type);
    context->set_error(error.c_str());
    return Status::InvalidArgument(error);
}

// Java String.trim(): drop every byte <= 0x20.
Slice java_trim(const Slice& input) {
    size_t begin = 0;
    size_t end = input.size;
    while (begin < end && static_cast<unsigned char>(input.data[begin]) <= 0x20) {
        ++begin;
    }
    while (end > begin && static_cast<unsigned char>(input.data[end - 1]) <= 0x20) {
        --end;
    }
    return Slice(input.data + begin, end - begin);
}

bool equals_ascii_ci(const Slice& text, const char* lower) {
    const size_t length = std::strlen(lower);
    if (text.size != length) {
        return false;
    }
    for (size_t i = 0; i < length; ++i) {
        char c = text.data[i];
        if (c >= 'A' && c <= 'Z') {
            c = static_cast<char>(c - 'A' + 'a');
        }
        if (c != lower[i]) {
            return false;
        }
    }
    return true;
}

bool is_ascii_digit_char(char c) {
    return c >= '0' && c <= '9';
}

bool is_ascii_hex_char(char c) {
    return is_ascii_digit_char(c) || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
}

enum class JavaFloatKind { INVALID, NOT_A_NUMBER, INFINITE, FINITE };

// The text that Java's Double.parseDouble / Float.parseFloat accept (FloatingDecimal's grammar, after
// String.trim()):
//   [+-] ( "NaN" | "Infinity" | ( Decimal | Hex ) [fFdD] )
//   Decimal: Digits [ "." [Digits] ] [Exponent]  |  "." Digits [Exponent]      Exponent: (e|E) [+-] Digits
//   Hex:     0(x|X) HexDigits [ "." [HexDigits] ] (p|P) [+-] Digits  |  0(x|X) [HexDigits] "." HexDigits (p|P) ...
// "NaN" and "Infinity" are case sensitive and take no suffix, and a hexadecimal literal needs its binary
// exponent. strtod alone is wider than this ("inf", "nan", "0x10", "infinity" in any case), which is why the
// text is validated first. For a finite literal [number_begin, number_end) is the text without the sign and
// the suffix.
JavaFloatKind classify_java_floating(const char* p, const char* end, bool* negative, const char** number_begin,
                                     const char** number_end) {
    *negative = false;
    if (p < end && (*p == '+' || *p == '-')) {
        *negative = *p == '-';
        ++p;
    }
    const size_t length = static_cast<size_t>(end - p);
    if (length == 3 && std::memcmp(p, "NaN", 3) == 0) {
        return JavaFloatKind::NOT_A_NUMBER;
    }
    if (length == 8 && std::memcmp(p, "Infinity", 8) == 0) {
        return JavaFloatKind::INFINITE;
    }
    *number_begin = p;
    bool found_digit = false;
    if (length >= 2 && p[0] == '0' && (p[1] == 'x' || p[1] == 'X')) {
        p += 2;
        while (p < end && is_ascii_hex_char(*p)) {
            found_digit = true;
            ++p;
        }
        if (p < end && *p == '.') {
            ++p;
            while (p < end && is_ascii_hex_char(*p)) {
                found_digit = true;
                ++p;
            }
        }
        if (!found_digit || p == end || (*p != 'p' && *p != 'P')) {
            return JavaFloatKind::INVALID;
        }
        ++p;
        if (p < end && (*p == '+' || *p == '-')) {
            ++p;
        }
        const char* exponent = p;
        while (p < end && is_ascii_digit_char(*p)) {
            ++p;
        }
        if (p == exponent) {
            return JavaFloatKind::INVALID;
        }
    } else {
        while (p < end && is_ascii_digit_char(*p)) {
            found_digit = true;
            ++p;
        }
        if (p < end && *p == '.') {
            ++p;
            while (p < end && is_ascii_digit_char(*p)) {
                found_digit = true;
                ++p;
            }
        }
        if (!found_digit) {
            return JavaFloatKind::INVALID;
        }
        if (p < end && (*p == 'e' || *p == 'E')) {
            ++p;
            if (p < end && (*p == '+' || *p == '-')) {
                ++p;
            }
            const char* exponent = p;
            while (p < end && is_ascii_digit_char(*p)) {
                ++p;
            }
            if (p == exponent) {
                return JavaFloatKind::INVALID;
            }
        }
    }
    *number_end = p;
    if (p < end && (*p == 'f' || *p == 'F' || *p == 'd' || *p == 'D')) {
        ++p;
    }
    return p == end ? JavaFloatKind::FINITE : JavaFloatKind::INVALID;
}

// Spark's CAST(string AS DOUBLE/FLOAT): Java's Double.parseDouble / Float.parseFloat on the string (which trims
// the characters up to 0x20), and when Java rejects the text, the literals of
// Cast.processFloatingPointSpecialLiterals compared without case: inf, +inf, infinity, +infinity, -inf,
// -infinity and nan. Measured on Spark 3.5.2 and 4.2.0: 'inff', 'nand', '-nan', '0x10', 'Infinityf' and '1e'
// are NULL (CAST_INVALID_INPUT with ansi=true), '0x1p4' is 16.0, '1.5f' and '1.5D' are 1.5, '-NaN' is NaN,
// '-INF' is -Infinity. A decimal overflow is +/-Infinity, not an error.
//
// T is double or float. A FLOAT is parsed as a float (strtof), like Float.parseFloat, and not as a double that
// is narrowed afterwards: narrowing rounds a second time ('3.4028235677973366e38' is 3.4028235E38 in Java and
// would become Infinity), and narrowing a finite double above FLT_MAX is undefined behaviour in C++.
template <typename T>
bool parse_spark_floating(const Slice& input, T* result) {
    static_assert(std::is_same_v<T, double> || std::is_same_v<T, float>);
    const Slice trimmed = java_trim(input);
    if (trimmed.empty()) {
        return false;
    }
    bool negative = false;
    const char* number_begin = nullptr;
    const char* number_end = nullptr;
    switch (classify_java_floating(trimmed.data, trimmed.data + trimmed.size, &negative, &number_begin,
                                   &number_end)) {
    case JavaFloatKind::NOT_A_NUMBER:
        *result = std::numeric_limits<T>::quiet_NaN();
        return true;
    case JavaFloatKind::INFINITE:
        *result = negative ? -std::numeric_limits<T>::infinity() : std::numeric_limits<T>::infinity();
        return true;
    case JavaFloatKind::FINITE: {
        // strtod/strtof need a terminated string; the usual literal fits the stack buffer, so a row does not
        // allocate.
        const size_t length = static_cast<size_t>(number_end - number_begin);
        char stack_buffer[64];
        std::string heap_buffer;
        const char* text = stack_buffer;
        if (length < sizeof(stack_buffer)) {
            std::memcpy(stack_buffer, number_begin, length);
            stack_buffer[length] = '\0';
        } else {
            heap_buffer.assign(number_begin, length);
            text = heap_buffer.c_str();
        }
        char* parsed_end = nullptr;
        T value;
        if constexpr (std::is_same_v<T, float>) {
            value = std::strtof(text, &parsed_end);
        } else {
            value = std::strtod(text, &parsed_end);
        }
        if (parsed_end != text + length) {
            return false;
        }
        *result = negative ? -value : value;
        return true;
    }
    default:
        break;
    }
    if (equals_ascii_ci(trimmed, "inf") || equals_ascii_ci(trimmed, "+inf") || equals_ascii_ci(trimmed, "infinity") ||
        equals_ascii_ci(trimmed, "+infinity")) {
        *result = std::numeric_limits<T>::infinity();
        return true;
    }
    if (equals_ascii_ci(trimmed, "-inf") || equals_ascii_ci(trimmed, "-infinity")) {
        *result = -std::numeric_limits<T>::infinity();
        return true;
    }
    if (equals_ascii_ci(trimmed, "nan")) {
        *result = std::numeric_limits<T>::quiet_NaN();
        return true;
    }
    return false;
}

// ------------------------------------------------------------------------------------------------------
// CAST(string AS DATE / TIMESTAMP), a port of SparkDateTimeUtils.stringToDate and parseTimestampString /
// stringToTimestamp. The two functions are the same in Spark 3.5.2 and 4.2.0 apart from how the string is
// trimmed (the result of the trim is the same).
// ------------------------------------------------------------------------------------------------------

// UTF8String.trimAll / isWhitespaceOrISOControl on a byte: 0x00-0x20 and 0x7F. Bytes of 0x80 and above are
// negative in Java and are not trimmed.
bool is_spark_trimmable(unsigned char c) {
    return c <= 0x20 || c == 0x7f;
}

// [begin, end) of |input| without the leading and trailing trimmable bytes.
void spark_trimmed_range(const Slice& input, size_t* begin, size_t* end) {
    size_t b = 0;
    size_t e = input.size;
    while (b < e && is_spark_trimmable(static_cast<unsigned char>(input.data[b]))) {
        ++b;
    }
    while (e > b && is_spark_trimmable(static_cast<unsigned char>(input.data[e - 1]))) {
        --e;
    }
    *begin = b;
    *end = e;
}

// A StarRocks DATE/DATETIME holds the years 0000 to 9999. Spark accepts up to 7 (DATE) or 6 (TIMESTAMP) year
// digits and a sign; a year outside the StarRocks range cannot be stored, so it is treated like an invalid
// string (NULL, or CAST_INVALID_INPUT in ANSI mode). date::check also rejects 0000-02-29: the StarRocks
// calendar has no leap day in the year 0.
bool is_storable_date(int64_t year, int month, int day) {
    return year >= 0 && year <= 9999 && date::check(static_cast<int>(year), month, day);
}

// SparkDateTimeUtils.stringToDate: [+-]yyyy[y*][-[m]m[-[d]d]], and after a complete date anything that starts
// with a space or a 'T' is ignored. Measured on Spark 3.5.2 and 4.2.0: '2020', '2020-01', '2020-1-2',
// ' 2020-01-02 ', '2020-01-02T', '2020-01-02 xyz' and '+2020-01-02' are dates, while '20200101', '2020-01-02x',
// '20-01-01', '2020-01-' and '2020-02-30' are NULL (CAST_INVALID_INPUT with ansi=true).
bool parse_spark_date(const Slice& input, int* year, int* month, int* day) {
    size_t j = 0;
    size_t end = 0;
    spark_trimmed_range(input, &j, &end);
    if (j == end) {
        return false;
    }
    const char* bytes = input.data;
    int sign = 1;
    if (bytes[j] == '-' || bytes[j] == '+') {
        sign = bytes[j] == '-' ? -1 : 1;
        ++j;
    }
    auto valid_digits = [](int segment, int digits) {
        // An integer is able to represent a date within [+-]5 million years.
        return segment == 0 ? (digits >= 4 && digits <= 7) : (digits > 0 && digits <= 2);
    };
    int segments[3] = {1, 1, 1};
    int i = 0;
    int value = 0;
    int digits = 0;
    while (j < end && !(bytes[j] == ' ' || bytes[j] == 'T')) {
        const char b = bytes[j];
        if (i < 2 && b == '-') {
            if (!valid_digits(i, digits)) {
                return false;
            }
            segments[i] = value;
            value = 0;
            digits = 0;
            ++i;
        } else {
            if (b < '0' || b > '9') {
                return false;
            }
            // more than 7 digits are invalid in every segment; stop before the int overflows
            if (++digits > 7) {
                return false;
            }
            value = value * 10 + (b - '0');
        }
        ++j;
    }
    if (!valid_digits(i, digits)) {
        return false;
    }
    if (i < 2 && j < end) {
        // For the `yyyy` and `yyyy-[m]m` formats, entire input must be consumed.
        return false;
    }
    segments[i] = value;
    const int64_t signed_year = static_cast<int64_t>(sign) * segments[0];
    if (!is_storable_date(signed_year, segments[1], segments[2])) {
        return false;
    }
    *year = static_cast<int>(signed_year);
    *month = segments[1];
    *day = segments[2];
    return true;
}

// The fields of SparkDateTimeUtils.parseTimestampString: year, month, day, hour, minute, second, microsecond,
// and the text of the zone when the string has one.
struct SparkTimestampText {
    int64_t year = 1;
    int month = 1;
    int day = 1;
    int hour = 0;
    int minute = 0;
    int second = 0;
    int microsecond = 0;
    // "T12:34" or "12:34:56": the date is the current date in the zone.
    bool just_time = false;
    bool has_zone = false;
    std::string zone;
};

// SparkDateTimeUtils.parseTimestampString, statement by statement: the segments are year, month, day, hour,
// minute, second, fraction and then the zone. Measured on Spark 3.5.2 and 4.2.0: '2020', '2020-01',
// '2020-01-02 03', '2020-01-02 3:4', '2020-01-02T03:04:05.1234567' (the fraction is cut to 123456),
// '2020-01-02 03:04:05.' and '2020-1-2 3:4:5' are timestamps; '2020-01-02T', '20200102', '2020-01-02 03:04:',
// '2020-01-02  03:04:05' (two spaces) and '2020-01-01 10:00+01:00' (a zone needs the seconds) are NULL.
bool parse_spark_timestamp_text(const Slice& input, SparkTimestampText* out) {
    size_t j = 0;
    size_t end = 0;
    spark_trimmed_range(input, &j, &end);
    if (j == end) {
        return false;
    }
    const char* bytes = input.data;
    auto valid_digits = [](int segment, int digits) {
        // A Long is able to represent a timestamp within [+-]200 thousand years. For the fraction more than 6
        // digits are allowed and truncated; the zone segment has no digits of its own.
        if (segment == 6) {
            return true;
        }
        if (segment == 0) {
            return digits >= 4 && digits <= 6;
        }
        if (segment == 7) {
            return digits <= 2;
        }
        return digits > 0 && digits <= 2;
    };
    int segments[9] = {1, 1, 1, 0, 0, 0, 0, 0, 0};
    int i = 0;
    int value = 0;
    int digits = 0;
    int fraction_digits = 0;
    bool just_time = false;
    int year_sign = 0;
    if (bytes[j] == '-' || bytes[j] == '+') {
        year_sign = bytes[j] == '-' ? -1 : 1;
        ++j;
    }
    auto next_segment = [&]() {
        segments[i] = value;
        value = 0;
        digits = 0;
        ++i;
    };
    while (j < end) {
        const char b = bytes[j];
        if (b < '0' || b > '9') {
            if (j == 0 && b == 'T') {
                just_time = true;
                i += 3;
            } else if (i < 2) {
                if (b == '-') {
                    if (!valid_digits(i, digits)) {
                        return false;
                    }
                    next_segment();
                } else if (i == 0 && b == ':' && year_sign == 0) {
                    just_time = true;
                    if (!valid_digits(3, digits)) {
                        return false;
                    }
                    segments[3] = value;
                    value = 0;
                    digits = 0;
                    i = 4;
                } else {
                    return false;
                }
            } else if (i == 2) {
                if (b == ' ' || b == 'T') {
                    if (!valid_digits(i, digits)) {
                        return false;
                    }
                    next_segment();
                } else {
                    return false;
                }
            } else if (i == 3 || i == 4) {
                if (b == ':') {
                    if (!valid_digits(i, digits)) {
                        return false;
                    }
                    next_segment();
                } else {
                    return false;
                }
            } else if (i == 5 || i == 6) {
                if (!valid_digits(i, digits)) {
                    return false;
                }
                if (b == '.' && i == 5) {
                    next_segment();
                } else {
                    // the rest of the string is the zone
                    next_segment();
                    out->has_zone = true;
                    out->zone.assign(bytes + j, end - j);
                    j = end - 1;
                }
                if (i == 6 && b != '.') {
                    ++i;
                }
            } else {
                // Unreachable in practice: the zone swallows the rest of the string. Kept like the source.
                if (i < 9 && (b == ':' || b == ' ')) {
                    if (!valid_digits(i, digits)) {
                        return false;
                    }
                    next_segment();
                } else {
                    return false;
                }
            }
        } else {
            if (i == 6) {
                ++fraction_digits;
            }
            // The fraction is truncated after 6 digits. Any other segment is invalid with more than 6 digits;
            // stop before the int overflows.
            if (i != 6) {
                if (digits >= 6) {
                    return false;
                }
                value = value * 10 + (b - '0');
            } else if (digits < 6) {
                value = value * 10 + (b - '0');
            }
            ++digits;
        }
        ++j;
    }
    if (i >= 9 || !valid_digits(i, digits)) {
        return false;
    }
    segments[i] = value;
    while (fraction_digits < 6) {
        segments[6] *= 10;
        ++fraction_digits;
    }
    out->year = static_cast<int64_t>(year_sign == 0 ? 1 : year_sign) * segments[0];
    out->month = segments[1];
    out->day = segments[2];
    out->hour = segments[3];
    out->minute = segments[4];
    out->second = segments[5];
    out->microsecond = segments[6];
    out->just_time = just_time;
    return true;
}

// ZoneOffset.of on the text after the sign: h, hh, hh:mm, hhmm, hh:mm:ss or hhmmss, at most 18 hours.
bool parse_java_zone_offset(const std::string& text, int sign, int* offset_seconds) {
    for (const char c : text) {
        if (!is_ascii_digit_char(c) && c != ':') {
            return false;
        }
    }
    auto two = [&](size_t pos) { return (text[pos] - '0') * 10 + (text[pos + 1] - '0'); };
    auto digits_at = [&](size_t pos, size_t count) {
        if (pos + count > text.size()) {
            return false;
        }
        for (size_t k = pos; k < pos + count; ++k) {
            if (!is_ascii_digit_char(text[k])) {
                return false;
            }
        }
        return true;
    };
    int hours = 0;
    int minutes = 0;
    int seconds = 0;
    switch (text.size()) {
    case 1:
        if (!digits_at(0, 1)) {
            return false;
        }
        hours = text[0] - '0';
        break;
    case 2:
        if (!digits_at(0, 2)) {
            return false;
        }
        hours = two(0);
        break;
    case 4:
        if (!digits_at(0, 4)) {
            return false;
        }
        hours = two(0);
        minutes = two(2);
        break;
    case 5:
        if (!digits_at(0, 2) || text[2] != ':' || !digits_at(3, 2)) {
            return false;
        }
        hours = two(0);
        minutes = two(3);
        break;
    case 6:
        if (!digits_at(0, 6)) {
            return false;
        }
        hours = two(0);
        minutes = two(2);
        seconds = two(4);
        break;
    case 8:
        if (!digits_at(0, 2) || text[2] != ':' || !digits_at(3, 2) || text[5] != ':' || !digits_at(6, 2)) {
            return false;
        }
        hours = two(0);
        minutes = two(3);
        seconds = two(6);
        break;
    default:
        return false;
    }
    if (hours > 18 || minutes > 59 || seconds > 59 || (hours == 18 && (minutes > 0 || seconds > 0))) {
        return false;
    }
    *offset_seconds = sign * (hours * 3600 + minutes * 60 + seconds);
    return true;
}

// ZoneId.SHORT_IDS, the names java.time resolves on top of the tz database. The session time zone of
// StarRocks reads CST as China Standard Time; Spark's cast reads it as America/Chicago (measured:
// '2020-01-01 10:00:00 CST' is 16:00 UTC), so the table is applied here and not TimezoneUtils.
const char* java_short_zone_id(const std::string& id) {
    static const char* const kShortIds[][2] = {
            {"ACT", "Australia/Darwin"},
            {"AET", "Australia/Sydney"},
            {"AGT", "America/Argentina/Buenos_Aires"},
            {"ART", "Africa/Cairo"},
            {"AST", "America/Anchorage"},
            {"BET", "America/Sao_Paulo"},
            {"BST", "Asia/Dhaka"},
            {"CAT", "Africa/Harare"},
            {"CNT", "America/St_Johns"},
            {"CST", "America/Chicago"},
            {"CTT", "Asia/Shanghai"},
            {"EAT", "Africa/Addis_Ababa"},
            {"ECT", "Europe/Paris"},
            {"IET", "America/Indiana/Indianapolis"},
            {"IST", "Asia/Kolkata"},
            {"JST", "Asia/Tokyo"},
            {"MIT", "Pacific/Apia"},
            {"NET", "Asia/Yerevan"},
            {"NST", "Pacific/Auckland"},
            {"PLT", "Asia/Karachi"},
            {"PNT", "America/Phoenix"},
            {"PRT", "America/Puerto_Rico"},
            {"PST", "America/Los_Angeles"},
            {"SST", "Pacific/Guadalcanal"},
            {"VST", "Asia/Ho_Chi_Minh"},
            {"EST", "-05:00"},
            {"MST", "-07:00"},
            {"HST", "-10:00"},
    };
    for (const auto& entry : kShortIds) {
        if (id == entry[0]) {
            return entry[1];
        }
    }
    return nullptr;
}

// SparkDateTimeUtils.getZoneId: the two pre Spark 3.0 forms (+h:mm and +hh:m) are padded, then
// ZoneId.of(id, ZoneId.SHORT_IDS). Measured on Spark 3.5.2 and 4.2.0 for '2020-01-01 10:00:00' followed by
// '+08:00', '+8', ' Asia/Shanghai', ' GMT+8' (02:00 UTC), 'Z', ' UTC' (10:00), ' +1:30' (08:30), '.5-0130'
// (11:30:00.5), ' CST' (16:00); ' XYZ' is NULL.
bool resolve_java_zone(const std::string& raw, cctz::time_zone* zone) {
    size_t begin = 0;
    size_t end = raw.size();
    // String.trim()
    while (begin < end && static_cast<unsigned char>(raw[begin]) <= 0x20) {
        ++begin;
    }
    while (end > begin && static_cast<unsigned char>(raw[end - 1]) <= 0x20) {
        --end;
    }
    std::string id = raw.substr(begin, end - begin);
    // (\+|\-)(\d): -> $10$2: on the first match
    for (size_t k = 0; k + 2 < id.size(); ++k) {
        if ((id[k] == '+' || id[k] == '-') && is_ascii_digit_char(id[k + 1]) && id[k + 2] == ':') {
            id.insert(k + 1, 1, '0');
            break;
        }
    }
    // (\+|\-)(\d\d):(\d)$ -> $1$2:0$3
    if (id.size() >= 5) {
        const size_t k = id.size() - 5;
        if ((id[k] == '+' || id[k] == '-') && is_ascii_digit_char(id[k + 1]) && is_ascii_digit_char(id[k + 2]) &&
            id[k + 3] == ':' && is_ascii_digit_char(id[k + 4])) {
            id.insert(id.size() - 1, 1, '0');
        }
    }
    if (id.empty()) {
        return false;
    }
    const char* short_id = java_short_zone_id(id);
    if (short_id != nullptr) {
        id = short_id;
    }
    if (id == "Z") {
        *zone = cctz::utc_time_zone();
        return true;
    }
    int offset_seconds = 0;
    if (id[0] == '+' || id[0] == '-') {
        if (!parse_java_zone_offset(id.substr(1), id[0] == '-' ? -1 : 1, &offset_seconds)) {
            return false;
        }
        *zone = cctz::fixed_time_zone(cctz::seconds(offset_seconds));
        return true;
    }
    for (const char* prefix : {"UTC", "GMT", "UT"}) {
        const size_t length = std::strlen(prefix);
        if (id.compare(0, length, prefix) != 0) {
            continue;
        }
        if (id.size() == length) {
            *zone = cctz::utc_time_zone();
            return true;
        }
        if (id[length] == '+' || id[length] == '-') {
            if (!parse_java_zone_offset(id.substr(length + 1), id[length] == '-' ? -1 : 1, &offset_seconds)) {
                return false;
            }
            *zone = cctz::fixed_time_zone(cctz::seconds(offset_seconds));
            return true;
        }
    }
    // A region of the tz database: [A-Za-z][A-Za-z0-9~/._+-]+, case sensitive. cctz reads the same database
    // from the zoneinfo files, and has no file for a name the database does not define.
    if (id.size() < 2 || !std::isalpha(static_cast<unsigned char>(id[0]))) {
        return false;
    }
    for (const char c : id) {
        if (!std::isalnum(static_cast<unsigned char>(c)) && c != '~' && c != '/' && c != '.' && c != '_' &&
            c != '+' && c != '-') {
            return false;
        }
    }
    // "localtime" is a name of cctz (the zone of the host), not of the tz database.
    if (id.find("..") != std::string::npos || id == "localtime") {
        return false;
    }
    return cctz::load_time_zone(id, zone);
}

cctz::time_zone spark_session_timezone(FunctionContext* context) {
    if (context != nullptr && context->state() != nullptr) {
        return context->state()->timezone_obj();
    }
    return cctz::utc_time_zone();
}

// SparkDateTimeUtils.stringToTimestamp: the wall clock of the string in its own zone, or in the session zone
// when it has none, as an instant; the DATETIME is that instant on the wall clock of the session zone.
// ZonedDateTime.of moves a wall clock inside a daylight saving gap forward by the length of the gap and takes
// the earlier offset for a repeated one, which is the `pre` instant of cctz. Measured on Spark 4.2.0 with the
// session zone America/Los_Angeles: '2021-03-14 02:30:00' is 2021-03-14 03:30:00 and '2021-11-07 01:30:00'
// stays 01:30:00. A string without a zone outside a gap is therefore its own wall clock, whatever the zone.
bool parse_spark_timestamp(const Slice& input, const cctz::time_zone& session_zone, TimestampValue* result) {
    SparkTimestampText text;
    if (!parse_spark_timestamp_text(input, &text)) {
        return false;
    }
    cctz::time_zone zone = session_zone;
    if (text.has_zone && !resolve_java_zone(text.zone, &zone)) {
        return false;
    }
    // LocalTime.of
    if (text.hour > 23 || text.minute > 59 || text.second > 59) {
        return false;
    }
    int64_t year = text.year;
    int month = text.month;
    int day = text.day;
    if (text.just_time) {
        // LocalDate.now(zone)
        const auto now = std::chrono::time_point_cast<cctz::seconds>(std::chrono::system_clock::now());
        const cctz::civil_second today = cctz::convert(now, zone);
        year = today.year();
        month = today.month();
        day = today.day();
    }
    // LocalDate.of, within the years a DATETIME can hold
    if (!is_storable_date(year, month, day)) {
        return false;
    }
    cctz::civil_second wall(year, month, day, text.hour, text.minute, text.second);
    const cctz::time_zone::civil_lookup lookup = zone.lookup(wall);
    if (text.has_zone || lookup.kind == cctz::time_zone::civil_lookup::SKIPPED) {
        wall = cctz::convert(lookup.pre, session_zone);
        if (!is_storable_date(wall.year(), wall.month(), wall.day())) {
            return false;
        }
    }
    *result = TimestampValue::create(static_cast<int>(wall.year()), wall.month(), wall.day(), wall.hour(),
                                     wall.minute(), wall.second(), text.microsecond);
    return true;
}

// ------------------------------------------------------------------------------------------------------
// parse_url: a port of java.net.URI's parser (RFC 2396 with the deviations of the JDK), because Spark's
// parse_url is `new URI(url)` followed by one of its raw getters. Every expected value in the comments below
// was measured on Spark 3.5.2 and 4.2.0.
// ------------------------------------------------------------------------------------------------------

struct SparkUri {
    bool valid = false;
    bool has_scheme = false;
    bool has_authority = false;
    bool has_host = false;
    bool has_userinfo = false;
    // An opaque URI ("mailto:a@b.com") has no path, authority or query, only a scheme specific part.
    bool has_path = false;
    bool has_query = false;
    bool has_fragment = false;
    std::string scheme;
    std::string authority;
    std::string userinfo;
    std::string host;
    std::string path;
    std::string query;
    std::string fragment;
};

bool uri_is_alpha(unsigned char c) {
    return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
}

bool uri_is_digit(unsigned char c) {
    return c >= '0' && c <= '9';
}

bool uri_is_alphanum(unsigned char c) {
    return uri_is_alpha(c) || uri_is_digit(c);
}

bool uri_in(unsigned char c, const char* set) {
    return c != 0 && std::strchr(set, c) != nullptr;
}

// unreserved = alphanum | mark
bool uri_is_unreserved(unsigned char c) {
    return uri_is_alphanum(c) || uri_in(c, "-_.!~*'()");
}

// The character classes of java.net.URI (the L_/H_ masks), without "escaped" and "other", which the scanner
// below adds for the classes that allow them.
bool uri_class_scheme(unsigned char c) {
    return uri_is_alphanum(c) || uri_in(c, "+-.");
}

bool uri_class_uric(unsigned char c) {
    // reserved | unreserved; the JDK counts the brackets of an IPv6 literal as reserved
    return uri_is_unreserved(c) || uri_in(c, ";/?:@&=+$,[]");
}

bool uri_class_path(unsigned char c) {
    // pchar | ";" | "/"
    return uri_is_unreserved(c) || uri_in(c, ":@&=+$,;/");
}

bool uri_class_userinfo(unsigned char c) {
    return uri_is_unreserved(c) || uri_in(c, ";:&=+$,");
}

bool uri_class_reg_name(unsigned char c) {
    return uri_is_unreserved(c) || uri_in(c, "$,;:@&=+");
}

bool uri_class_server(unsigned char c) {
    return uri_class_userinfo(c) || uri_in(c, "-.:@[]");
}

bool uri_class_server_percent(unsigned char c) {
    return uri_class_server(c) || c == '%';
}

// The length in bytes of the character at |pos| when it is one of the "other" characters java.net.URI lets
// through unescaped: a character above U+0080 that is neither a control (Character.isISOControl) nor a space
// (Character.isSpaceChar). 0 when the character is not allowed. Malformed UTF-8 is U+FFFD in a Java String,
// which is allowed, so a malformed byte counts as one allowed character.
size_t uri_other_char_length(const std::string& text, size_t pos, size_t end) {
    const auto byte_at = [&](size_t k) { return static_cast<unsigned char>(text[k]); };
    const unsigned char lead = byte_at(pos);
    if (lead < 0x80) {
        return 0;
    }
    size_t length = 1;
    uint32_t code_point = 0xFFFD;
    if (lead >= 0xC2 && lead <= 0xDF) {
        if (pos + 1 < end && (byte_at(pos + 1) & 0xC0) == 0x80) {
            length = 2;
            code_point = (static_cast<uint32_t>(lead & 0x1F) << 6) | (byte_at(pos + 1) & 0x3F);
        }
    } else if (lead >= 0xE0 && lead <= 0xEF) {
        if (pos + 2 < end && (byte_at(pos + 1) & 0xC0) == 0x80 && (byte_at(pos + 2) & 0xC0) == 0x80) {
            const uint32_t decoded = (static_cast<uint32_t>(lead & 0x0F) << 12) |
                                     (static_cast<uint32_t>(byte_at(pos + 1) & 0x3F) << 6) |
                                     (byte_at(pos + 2) & 0x3F);
            // an overlong form or a surrogate is malformed
            if (decoded >= 0x800 && !(decoded >= 0xD800 && decoded <= 0xDFFF)) {
                length = 3;
                code_point = decoded;
            }
        }
    } else if (lead >= 0xF0 && lead <= 0xF4) {
        if (pos + 3 < end && (byte_at(pos + 1) & 0xC0) == 0x80 && (byte_at(pos + 2) & 0xC0) == 0x80 &&
            (byte_at(pos + 3) & 0xC0) == 0x80) {
            const uint32_t decoded = (static_cast<uint32_t>(lead & 0x07) << 18) |
                                     (static_cast<uint32_t>(byte_at(pos + 1) & 0x3F) << 12) |
                                     (static_cast<uint32_t>(byte_at(pos + 2) & 0x3F) << 6) |
                                     (byte_at(pos + 3) & 0x3F);
            if (decoded >= 0x10000 && decoded <= 0x10FFFF) {
                length = 4;
                code_point = decoded;
            }
        }
    }
    // Character.isISOControl: U+0080..U+009F. Character.isSpaceChar: the Zs, Zl and Zp categories.
    const bool control = code_point >= 0x80 && code_point <= 0x9F;
    const bool space = code_point == 0xA0 || code_point == 0x1680 || (code_point >= 0x2000 && code_point <= 0x200A) ||
                       code_point == 0x2028 || code_point == 0x2029 || code_point == 0x202F ||
                       code_point == 0x205F || code_point == 0x3000;
    return control || space ? 0 : length;
}

// java.net.URI.Parser.scan(start, end, lowMask, highMask): the end of the run of characters of the class. With
// |escaped| the class also contains the %XX escapes and the "other" characters; a '%' that does not start an
// escape is a URISyntaxException ("Malformed escape pair"), reported through |malformed|.
size_t uri_scan(const std::string& text, size_t start, size_t end, bool (*in_class)(unsigned char), bool escaped,
                bool* malformed) {
    size_t p = start;
    while (p < end) {
        const auto c = static_cast<unsigned char>(text[p]);
        if (in_class(c)) {
            ++p;
            continue;
        }
        if (!escaped) {
            break;
        }
        if (c == '%') {
            if (p + 3 <= end && is_ascii_hex_char(text[p + 1]) && is_ascii_hex_char(text[p + 2])) {
                p += 3;
                continue;
            }
            *malformed = true;
            break;
        }
        const size_t other = uri_other_char_length(text, p, end);
        if (other == 0) {
            break;
        }
        p += other;
    }
    return p;
}

// checkChars: the whole range is of the class.
bool uri_check(const std::string& text, size_t start, size_t end, bool (*in_class)(unsigned char), bool escaped) {
    bool malformed = false;
    return uri_scan(text, start, end, in_class, escaped, &malformed) == end && !malformed;
}

// The first position in [start, end) of a character of |stop|, or |end|.
size_t uri_find(const std::string& text, size_t start, size_t end, const char* stop) {
    size_t p = start;
    while (p < end && !uri_in(static_cast<unsigned char>(text[p]), stop)) {
        ++p;
    }
    return p;
}

// scanIPv4Address(start, n, false) as parseIPv4Address uses it: four numbers of at most 255 separated by
// dots, which is all of the digit-and-dot run, followed by the end of the authority or a ':'. Returns the end
// of the address, or 0 when the text is not an IPv4 address.
size_t uri_parse_ipv4(const std::string& text, size_t start, size_t end) {
    size_t run_end = start;
    while (run_end < end && (uri_is_digit(static_cast<unsigned char>(text[run_end])) || text[run_end] == '.')) {
        ++run_end;
    }
    size_t p = start;
    for (int part = 0; part < 4; ++part) {
        if (part > 0) {
            if (p >= run_end || text[p] != '.') {
                return 0;
            }
            ++p;
        }
        const size_t digits_begin = p;
        int value = 0;
        while (p < run_end && uri_is_digit(static_cast<unsigned char>(text[p]))) {
            value = value * 10 + (text[p] - '0');
            if (value > 255) {
                return 0;
            }
            ++p;
        }
        if (p == digits_begin) {
            return 0;
        }
    }
    if (p < run_end) {
        return 0;
    }
    if (p < end && text[p] != ':') {
        return 0;
    }
    return p;
}

// parseHostname: labels of letters, digits and inner dashes separated by dots, the last one starting with a
// letter unless it is the only one. Returns the end of the host name, or 0 when the text is not a host name
// ('a_b.com' and a non ASCII name are not, and become a registry based authority without a host).
size_t uri_parse_hostname(const std::string& text, size_t start, size_t end) {
    size_t p = start;
    size_t last_label = std::string::npos;
    while (p < end) {
        size_t q = p;
        while (q < end && uri_is_alphanum(static_cast<unsigned char>(text[q]))) {
            ++q;
        }
        if (q == p) {
            break;
        }
        last_label = p;
        p = q;
        while (q < end && (uri_is_alphanum(static_cast<unsigned char>(text[q])) || text[q] == '-')) {
            ++q;
        }
        if (q > p) {
            if (text[q - 1] == '-') {
                return 0;
            }
            p = q;
        }
        if (p >= end || text[p] != '.') {
            break;
        }
        ++p;
    }
    if (p < end && text[p] != ':') {
        return 0;
    }
    if (last_label == std::string::npos) {
        return 0;
    }
    if (last_label > start && !uri_is_alpha(static_cast<unsigned char>(text[last_label]))) {
        return 0;
    }
    return p;
}

// parseServer: [userinfo@] host [:port] over the whole authority. False when the authority is not server
// based; the caller then tries the registry based form.
bool uri_parse_server(const std::string& text, size_t start, size_t end, SparkUri* uri) {
    size_t p = start;
    const size_t at = uri_find(text, p, end, "@");
    std::string userinfo;
    bool has_userinfo = false;
    if (at < end) {
        if (!uri_check(text, p, at, uri_class_userinfo, true)) {
            return false;
        }
        has_userinfo = true;
        userinfo = text.substr(p, at - p);
        p = at + 1;
    }
    std::string host;
    if (p < end && text[p] == '[') {
        // An IPv6 literal (RFC 2732). The JDK validates the address itself; here it has to be hexadecimal
        // groups with at least one colon, optionally followed by a %scope.
        const size_t close = uri_find(text, p + 1, end, "]");
        if (close >= end || close == p + 1) {
            return false;
        }
        size_t address_end = uri_find(text, p + 1, close, "%");
        if (address_end < close) {
            if (address_end + 1 == close) {
                return false;
            }
            for (size_t k = address_end + 1; k < close; ++k) {
                const auto c = static_cast<unsigned char>(text[k]);
                if (!uri_is_alphanum(c) && c != '_' && c != '.') {
                    return false;
                }
            }
        }
        bool has_colon = false;
        for (size_t k = p + 1; k < address_end; ++k) {
            const char c = text[k];
            if (c == ':') {
                has_colon = true;
            } else if (!is_ascii_hex_char(c) && c != '.') {
                return false;
            }
        }
        if (!has_colon) {
            return false;
        }
        host = text.substr(p, close + 1 - p);
        p = close + 1;
    } else {
        size_t q = uri_parse_ipv4(text, p, end);
        if (q == 0) {
            q = uri_parse_hostname(text, p, end);
        }
        if (q == 0) {
            return false;
        }
        host = text.substr(p, q - p);
        p = q;
    }
    if (p < end && text[p] == ':') {
        ++p;
        // an empty port is allowed ("http://a.com:/p"); otherwise it is a decimal int
        int64_t port = 0;
        for (; p < end; ++p) {
            if (!uri_is_digit(static_cast<unsigned char>(text[p]))) {
                return false;
            }
            port = port * 10 + (text[p] - '0');
            if (port > std::numeric_limits<int32_t>::max()) {
                return false;
            }
        }
    }
    if (p < end) {
        return false;
    }
    uri->has_userinfo = has_userinfo;
    uri->userinfo = std::move(userinfo);
    uri->has_host = true;
    uri->host = std::move(host);
    return true;
}

// parseAuthority. A server based authority has a host (and a user info); a registry based one, which is any
// other run of reg_name characters, has neither: `http://a_b.com/p` and `http://a.com:80x/p` have no HOST and
// keep their AUTHORITY.
bool uri_parse_authority(const std::string& text, size_t start, size_t end, SparkUri* uri) {
    bool malformed = false;
    // The JDK allows a bare '%' among the server characters unless the authority starts with ']' (its test for
    // an IPv6 literal, scan(p, n, "]") > p).
    bool (*server_class)(unsigned char) = text[start] == ']' ? uri_class_server : uri_class_server_percent;
    const bool server_chars = uri_scan(text, start, end, server_class, true, &malformed) == end;
    if (malformed) {
        return false;
    }
    const bool reg_chars = uri_scan(text, start, end, uri_class_reg_name, true, &malformed) == end;
    if (malformed) {
        return false;
    }
    if (server_chars && uri_parse_server(text, start, end, uri)) {
        return true;
    }
    return reg_chars;
}

// parseHierarchical: [//authority] path [?query], from |start| up to the fragment. Returns false for a
// URISyntaxException; |*pos| is where the fragment (or the end) starts.
bool uri_parse_hierarchical(const std::string& text, size_t start, SparkUri* uri, size_t* pos) {
    const size_t n = text.size();
    size_t p = start;
    if (p + 1 < n && text[p] == '/' && text[p + 1] == '/') {
        p += 2;
        const size_t q = uri_find(text, p, n, "/?#");
        if (q > p) {
            if (!uri_parse_authority(text, p, q, uri)) {
                return false;
            }
            uri->has_authority = true;
            uri->authority = text.substr(p, q - p);
            p = q;
        } else if (q >= n) {
            // "http://": an authority is expected. An empty one is allowed in front of a path, query or fragment.
            return false;
        }
    }
    size_t q = uri_find(text, p, n, "?#");
    if (!uri_check(text, p, q, uri_class_path, true)) {
        return false;
    }
    uri->has_path = true;
    uri->path = text.substr(p, q - p);
    p = q;
    if (p < n && text[p] == '?') {
        ++p;
        q = uri_find(text, p, n, "#");
        if (!uri_check(text, p, q, uri_class_uric, true)) {
            return false;
        }
        uri->has_query = true;
        uri->query = text.substr(p, q - p);
        p = q;
    }
    *pos = p;
    return true;
}

// java.net.URI.Parser.parse(false). Measured: a non ASCII path and query are kept ('http://a.com/路径?q=中'),
// while a space, '|', '"', '<', '>', '{', '}', '\', '^', '`', a '%' that is not an escape, a second '#', a
// no-break space or another Unicode space or control, and '[' or ']' in a path make the URL invalid (NULL, or
// INVALID_URL in ANSI mode); 'mailto:a@b.com' is valid and has a PROTOCOL only.
SparkUri parse_spark_uri(const Slice& input) {
    SparkUri uri;
    const std::string text(input.data, input.size);
    const size_t n = text.size();
    // scan(0, n, "/?#", ":"): a ':' before any of "/?#" ends the scheme
    size_t colon = 0;
    while (colon < n && !uri_in(static_cast<unsigned char>(text[colon]), "/?#:")) {
        ++colon;
    }
    size_t p = 0;
    if (colon < n && text[colon] == ':') {
        if (colon == 0 || !uri_is_alpha(static_cast<unsigned char>(text[0])) ||
            !uri_check(text, 1, colon, uri_class_scheme, false)) {
            return uri;
        }
        uri.has_scheme = true;
        uri.scheme = text.substr(0, colon);
        p = colon + 1;
        if (p < n && text[p] == '/') {
            if (!uri_parse_hierarchical(text, p, &uri, &p)) {
                return uri;
            }
        } else {
            // opaque: a non empty scheme specific part up to the fragment
            const size_t q = uri_find(text, p, n, "#");
            if (q <= p || !uri_check(text, p, q, uri_class_uric, true)) {
                return uri;
            }
            p = q;
        }
    } else {
        if (!uri_parse_hierarchical(text, 0, &uri, &p)) {
            return uri;
        }
    }
    if (p < n && text[p] == '#') {
        if (!uri_check(text, p + 1, n, uri_class_uric, true)) {
            return uri;
        }
        uri.has_fragment = true;
        uri.fragment = text.substr(p + 1);
        p = n;
    }
    uri.valid = p == n;
    return uri;
}

bool lookup_uri_part(const SparkUri& uri, const std::string& part, std::string* value) {
    if (part == "HOST") {
        if (uri.has_host) {
            *value = uri.host;
            return true;
        }
        return false;
    }
    if (part == "PATH") {
        if (uri.has_path) {
            *value = uri.path;
            return true;
        }
        return false;
    }
    if (part == "QUERY") {
        if (uri.has_query) {
            *value = uri.query;
            return true;
        }
        return false;
    }
    if (part == "REF") {
        if (uri.has_fragment) {
            *value = uri.fragment;
            return true;
        }
        return false;
    }
    if (part == "PROTOCOL") {
        if (uri.has_scheme) {
            *value = uri.scheme;
            return true;
        }
        return false;
    }
    if (part == "FILE") {
        // getRawPath, or getRawPath + "?" + getRawQuery; an opaque URI has neither
        if (!uri.has_path) {
            return false;
        }
        *value = uri.path;
        if (uri.has_query) {
            *value += "?";
            *value += uri.query;
        }
        return true;
    }
    if (part == "AUTHORITY") {
        if (uri.has_authority) {
            *value = uri.authority;
            return true;
        }
        return false;
    }
    if (part == "USERINFO") {
        if (uri.has_userinfo) {
            *value = uri.userinfo;
            return true;
        }
        return false;
    }
    return false;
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

StatusOr<ColumnPtr> SparkStringFunctions::string_to_double(FunctionContext* context, const Columns& columns) {
    ASSIGN_OR_RETURN(const SparkEvalMode mode, spark_eval_mode(context, columns, 1));
    ColumnViewer<TYPE_VARCHAR> viewer(columns[0]);
    const size_t num_rows = columns[0]->size();
    ColumnBuilder<TYPE_DOUBLE> builder(static_cast<int32_t>(num_rows));
    for (size_t row = 0; row < num_rows; ++row) {
        if (viewer.is_null(row)) {
            builder.append_null();
            continue;
        }
        const Slice value = viewer.value(row);
        double parsed = 0.0;
        if (parse_spark_floating(value, &parsed)) {
            builder.append(parsed);
            continue;
        }
        if (mode == SparkEvalMode::ANSI) {
            return malformed_error(context, value, "DOUBLE");
        }
        builder.append_null();
    }
    return builder.build(false);
}

StatusOr<ColumnPtr> SparkStringFunctions::string_to_float(FunctionContext* context, const Columns& columns) {
    ASSIGN_OR_RETURN(const SparkEvalMode mode, spark_eval_mode(context, columns, 1));
    ColumnViewer<TYPE_VARCHAR> viewer(columns[0]);
    const size_t num_rows = columns[0]->size();
    ColumnBuilder<TYPE_FLOAT> builder(static_cast<int32_t>(num_rows));
    for (size_t row = 0; row < num_rows; ++row) {
        if (viewer.is_null(row)) {
            builder.append_null();
            continue;
        }
        const Slice value = viewer.value(row);
        float parsed = 0.0F;
        if (!parse_spark_floating(value, &parsed)) {
            if (mode == SparkEvalMode::ANSI) {
                return malformed_error(context, value, "FLOAT");
            }
            builder.append_null();
            continue;
        }
        // Float.parseFloat: the text is rounded to a float once, and an overflow becomes +/-Infinity.
        builder.append(parsed);
    }
    return builder.build(false);
}

StatusOr<ColumnPtr> SparkStringFunctions::string_to_decimal(FunctionContext* context, const Columns& columns) {
    RETURN_IF_ERROR(check_spark_decimal_return_type(context, "spark_string_to_decimal"));
    ASSIGN_OR_RETURN(const SparkEvalMode mode, spark_eval_mode(context, columns, 1));
    ColumnViewer<TYPE_VARCHAR> viewer(columns[0]);
    const size_t num_rows = columns[0]->size();
    const auto& return_type = context->get_return_type();
    // The FE overrides the registered DECIMAL128 return type with the cast target DECIMAL(p, s), so the column
    // has to use the target's concrete family (DECIMAL32/64/128), see SparkDecimalColumnBuilder.
    SparkDecimalColumnBuilder builder(return_type.type, num_rows, return_type.precision, return_type.scale);
    for (size_t row = 0; row < num_rows; ++row) {
        if (viewer.is_null(row)) {
            builder.append_null();
            continue;
        }
        const Slice value = viewer.value(row);
        const Slice trimmed = java_trim(value);
        // Spark parses the string with a Java BigDecimal and then runs Decimal.changePrecision: HALF_UP to the
        // target scale, followed by the check that the unscaled value fits the target precision. The text is
        // parsed here instead of through StringParser::string_to_decimal because the latter caps the value at
        // the target precision and would lose the carry of '99.999' -> 100.00, which has to overflow
        // DECIMAL(4, 2) instead of being truncated to 99.99 (same rule as spark_cast_decimal).
        const SparkDecimalText parsed = parse_spark_decimal_text(std::string(trimmed.data, trimmed.size));
        if (!parsed.valid) {
            if (mode == SparkEvalMode::ANSI) {
                return malformed_error(context, value, "DECIMAL");
            }
            builder.append_null();
            continue;
        }
        const std::string digits = rescale_spark_decimal_digits(parsed.digits, parsed.scale, return_type.scale);
        // A target above Spark's 38 digit maximum is a StarRocks DECIMAL256 (the FE pins that family), whose
        // values can need up to 76 digits; the other three families fit int128.
        int128_t unscaled = 0;
        int256_t wide_unscaled(0);
        const bool fits = digits.size() <= static_cast<size_t>(return_type.precision) &&
                          (return_type.type == TYPE_DECIMAL256
                                   ? spark_decimal_digits_to_int256(digits, parsed.negative, &wide_unscaled)
                                   : spark_decimal_digits_to_int128(digits, parsed.negative, &unscaled));
        if (!fits) {
            if (mode == SparkEvalMode::ANSI) {
                const std::string message =
                        "[NUMERIC_VALUE_OUT_OF_RANGE] " + value.to_string() + " cannot be represented as Decimal(" +
                        std::to_string(return_type.precision) + ", " + std::to_string(return_type.scale) + ")";
                context->set_error(message.c_str());
                return Status::InvalidArgument(message);
            }
            builder.append_null();
            continue;
        }
        if (return_type.type == TYPE_DECIMAL256) {
            builder.append(wide_unscaled);
        } else {
            builder.append(unscaled);
        }
    }
    return builder.build(false);
}

StatusOr<ColumnPtr> SparkStringFunctions::string_to_date(FunctionContext* context, const Columns& columns) {
    ASSIGN_OR_RETURN(const SparkEvalMode mode, spark_eval_mode(context, columns, 1));
    ColumnViewer<TYPE_VARCHAR> viewer(columns[0]);
    const size_t num_rows = columns[0]->size();
    ColumnBuilder<TYPE_DATE> builder(static_cast<int32_t>(num_rows));
    for (size_t row = 0; row < num_rows; ++row) {
        if (viewer.is_null(row)) {
            builder.append_null();
            continue;
        }
        const Slice value = viewer.value(row);
        int year = 0;
        int month = 0;
        int day = 0;
        // Spark's own date grammar, not the StarRocks one: '2020' and '2020-01' are dates and '20200101' is
        // not (see parse_spark_date).
        if (!parse_spark_date(value, &year, &month, &day)) {
            if (mode == SparkEvalMode::ANSI) {
                return malformed_error(context, value, "DATE");
            }
            builder.append_null();
            continue;
        }
        builder.append(DateValue::create(year, month, day));
    }
    return builder.build(false);
}

StatusOr<ColumnPtr> SparkStringFunctions::string_to_timestamp(FunctionContext* context, const Columns& columns) {
    ASSIGN_OR_RETURN(const SparkEvalMode mode, spark_eval_mode(context, columns, 1));
    ColumnViewer<TYPE_VARCHAR> viewer(columns[0]);
    const size_t num_rows = columns[0]->size();
    ColumnBuilder<TYPE_DATETIME> builder(static_cast<int32_t>(num_rows));
    const cctz::time_zone session_zone = spark_session_timezone(context);
    for (size_t row = 0; row < num_rows; ++row) {
        if (viewer.is_null(row)) {
            builder.append_null();
            continue;
        }
        const Slice value = viewer.value(row);
        TimestampValue parsed;
        // Spark's own timestamp grammar and zone handling, not the StarRocks ones (see parse_spark_timestamp).
        if (!parse_spark_timestamp(value, session_zone, &parsed)) {
            if (mode == SparkEvalMode::ANSI) {
                return malformed_error(context, value, "TIMESTAMP");
            }
            builder.append_null();
            continue;
        }
        builder.append(parsed);
    }
    return builder.build(false);
}

StatusOr<ColumnPtr> SparkStringFunctions::string_to_boolean(FunctionContext* context, const Columns& columns) {
    ASSIGN_OR_RETURN(const SparkEvalMode mode, spark_eval_mode(context, columns, 1));
    ColumnViewer<TYPE_VARCHAR> viewer(columns[0]);
    const size_t num_rows = columns[0]->size();
    ColumnBuilder<TYPE_BOOLEAN> builder(static_cast<int32_t>(num_rows));
    for (size_t row = 0; row < num_rows; ++row) {
        if (viewer.is_null(row)) {
            builder.append_null();
            continue;
        }
        const Slice value = viewer.value(row);
        const Slice trimmed = java_trim(value);
        if (equals_ascii_ci(trimmed, "t") || equals_ascii_ci(trimmed, "true") || equals_ascii_ci(trimmed, "y") ||
            equals_ascii_ci(trimmed, "yes") || equals_ascii_ci(trimmed, "1")) {
            builder.append(static_cast<uint8_t>(1));
        } else if (equals_ascii_ci(trimmed, "f") || equals_ascii_ci(trimmed, "false") ||
                   equals_ascii_ci(trimmed, "n") || equals_ascii_ci(trimmed, "no") ||
                   equals_ascii_ci(trimmed, "0")) {
            builder.append(static_cast<uint8_t>(0));
        } else {
            if (mode == SparkEvalMode::ANSI) {
                return malformed_error(context, value, "BOOLEAN");
            }
            builder.append_null();
        }
    }
    return builder.build(false);
}

StatusOr<ColumnPtr> SparkStringFunctions::parse_url(FunctionContext* context, const Columns& columns) {
    ASSIGN_OR_RETURN(const SparkEvalMode mode, spark_eval_mode(context, columns, 2));
    ColumnViewer<TYPE_VARCHAR> url_viewer(columns[0]);
    ColumnViewer<TYPE_VARCHAR> part_viewer(columns[1]);
    const size_t num_rows = columns[0]->size();
    ColumnBuilder<TYPE_VARCHAR> builder(static_cast<int32_t>(num_rows));
    for (size_t row = 0; row < num_rows; ++row) {
        if (url_viewer.is_null(row) || part_viewer.is_null(row)) {
            builder.append_null();
            continue;
        }
        const Slice url = url_viewer.value(row);
        const SparkUri uri = parse_spark_uri(url);
        if (!uri.valid) {
            if (mode == SparkEvalMode::ANSI) {
                const std::string message = "[INVALID_URL] The url is invalid: " + url.to_string();
                context->set_error(message.c_str());
                return Status::InvalidArgument(message);
            }
            builder.append_null();
            continue;
        }
        std::string part;
        if (!lookup_uri_part(uri, part_viewer.value(row).to_string(), &part)) {
            builder.append_null();
            continue;
        }
        builder.append(Slice(part));
    }
    return builder.build(false);
}

// ====== moved from split_part.cpp and string_functions.cpp (phase 2 batch 5a, items B17 and B18b) ======
// StringFunctions::spark_split_part and StringFunctions::spark_split stay members of StringFunctions (declared in
// exprs/string_functions.h, registered in functions.py under those names); only the definitions live here.

// Copy of the file-local split_index of split_part.cpp (renamed, the native one is untouched).
static bool spark_split_index(const Slice& haystack, const Slice& delimiter, int32_t part_number, Slice& res) {
    if (part_number > 0) {
        if (delimiter.size == 1) {
            // if delimiter is a char, use memchr to split
            // Record the two adjacent offsets when matching delimiter.
            // If no matching, return NULL.
            // Else return the string between two adjacent offsets.
            int32_t pre_offset = -1;
            int32_t offset = -1;
            int32_t num = 0;
            while (num < part_number) {
                pre_offset = offset;
                size_t n = haystack.size - offset - 1;
                char* pos = reinterpret_cast<char*>(memchr(haystack.data + offset + 1, delimiter.data[0], n));
                if (pos != nullptr) {
                    offset = pos - haystack.data;
                    num++;
                } else {
                    offset = haystack.size;
                    num = (num == 0) ? 0 : num + 1;
                    break;
                }
            }

            if (num == part_number) {
                res.data = haystack.data + pre_offset + 1;
                res.size = offset - pre_offset - 1;
                return true;
            }
        } else {
            // if delimiter is a string, use memmem to split
            int32_t pre_offset = -static_cast<int32_t>(delimiter.size);
            int32_t offset = -static_cast<int32_t>(delimiter.size);
            int32_t num = 0;
            while (num < part_number) {
                pre_offset = offset;
                size_t n = haystack.size - offset - delimiter.size;
                char* pos = reinterpret_cast<char*>(
                        memmem(haystack.data + offset + delimiter.size, n, delimiter.data, delimiter.size));
                if (pos != nullptr) {
                    offset = pos - haystack.data;
                    num++;
                } else {
                    offset = haystack.size;
                    num = (num == 0) ? 0 : num + 1;
                    break;
                }
            }

            if (num == part_number) {
                res.data = haystack.data + pre_offset + delimiter.size;
                res.size = offset - pre_offset - delimiter.size;
                return true;
            }
        }
    } else {
        part_number = -part_number;
        auto haystack_str = haystack.to_string();
        int32_t offset = haystack.size;
        int32_t pre_offset = offset;
        int32_t num = 0;
        auto substr = haystack_str;
        while (num <= part_number && offset >= 0) {
            // TODO benchmarking rfind vs memrchr.
            offset = (int)substr.rfind(delimiter, offset);
            if (offset != -1) {
                if (++num == part_number) {
                    break;
                }
                pre_offset = offset;
                offset = offset - 1;
                substr = haystack_str.substr(0, pre_offset);
            } else {
                break;
            }
        }
        num = (offset == -1 && num != 0) ? num + 1 : num;
        if (num == part_number) {
            if (offset == -1) {
                res.data = haystack.data;
                res.size = pre_offset;
            } else {
                res.data = haystack.data + offset + delimiter.size;
                res.size = pre_offset - offset - delimiter.size;
            }
            return true;
        }
    }
    return false;
}

// Number of parts in Spark's literal left-to-right split (Java String.split with limit -1).
// Delimiters are matched non-overlapping, left to right.
static int64_t split_part_count(const Slice& haystack, const Slice& delimiter) {
    int64_t parts = 1;
    size_t offset = 0;
    while (offset + delimiter.size <= haystack.size) {
        const char* pos = static_cast<const char*>(
                memmem(haystack.data + offset, haystack.size - offset, delimiter.data, delimiter.size));
        if (pos == nullptr) {
            break;
        }
        ++parts;
        offset = static_cast<size_t>(pos - haystack.data) + delimiter.size;
    }
    return parts;
}

/**
 * Spark dialect variant of split_part.
 * Any NULL argument returns NULL, and an empty delimiter does not split the string (part 1 and -1 return the
 * whole string, everything else returns an empty string).
 * A part number of 0 raises INVALID_INDEX_OF_ZERO in every mode, as Spark 3.5.2 and 4.2.0 do for the row
 * (measured with ansi=false and ansi=true: `split_part('a,b', ',', x)` over x = 1, 0 fails, while
 * `if(x = 0, 'z', split_part('a,b', ',', x))` returns 'a' and 'z'; audit-plan-fixes-c.md C5). The function is
 * listed in kSparkAlwaysRaisingFunctions, so a CASE/IF/AND/OR branch that does not select the row is re-evaluated
 * on the selected rows only and the guarded form keeps working; spark_hooks::compute_may_raise_error does not count
 * a call whose part number is a constant (NULL or non zero). The frontend still rejects a constant 0 when the
 * statement is analyzed.
 * The non-empty delimiter path uses the same split_index helper as StarRocks' split_part, with a negative part
 * resolved against Spark's left-to-right split.
 * @param: [haystack, delimiter, part_number]
 * @paramType: [BinaryColumn, BinaryColumn, IntColumn]
 * @return: BinaryColumn
 */
StatusOr<ColumnPtr> StringFunctions::spark_split_part(FunctionContext* context, const Columns& columns) {
    DCHECK_EQ(columns.size(), 3);

    ColumnViewer haystack_viewer = ColumnViewer<TYPE_VARCHAR>(columns[0]);
    ColumnViewer delimiter_viewer = ColumnViewer<TYPE_VARCHAR>(columns[1]);
    ColumnViewer part_number_viewer = ColumnViewer<TYPE_INT>(columns[2]);

    size_t size = columns[0]->size();
    ColumnBuilder<TYPE_VARCHAR> res(size);
    Slice slice;
    for (size_t i = 0; i < size; ++i) {
        if (haystack_viewer.is_null(i) || delimiter_viewer.is_null(i) || part_number_viewer.is_null(i)) {
            res.append_null();
            continue;
        }

        int32_t part_number = part_number_viewer.value(i);
        if (part_number == 0) {
            // Spark's error text, the same as the analysis-time rejection of a constant 0 (SparkStringFunctions).
            // Recorded on the context as well, like the other Spark row errors, for the callers that check
            // context->has_error().
            Status status = spark_error("INVALID_INDEX_OF_ZERO",
                                        "The index 0 is invalid. An index shall be either < 0 or > 0 (the first "
                                        "element has index 1).");
            if (context != nullptr) {
                const std::string message(status.message());
                context->set_error(message.c_str());
            }
            return status;
        }

        Slice haystack = haystack_viewer.value(i);
        Slice delimiter = delimiter_viewer.value(i);
        if (delimiter.empty()) {
            // Spark's UTF8String.splitSQL returns the input as a single part when the delimiter is empty.
            if (part_number == 1 || part_number == -1) {
                res.append(haystack);
            } else {
                res.append("");
            }
        } else {
            // Spark indexes the left-to-right split. split_index's backward scan can disagree with Java's split
            // for a negative part when a multi-byte delimiter overlaps itself, so convert a negative part to the
            // equivalent positive index first.
            int32_t index = part_number;
            if (index < 0) {
                int64_t parts = split_part_count(haystack, delimiter);
                if (static_cast<int64_t>(index) < -parts) {
                    res.append("");
                    continue;
                }
                int64_t positive = parts + index + 1;
                if (positive > std::numeric_limits<int32_t>::max()) {
                    res.append("");
                    continue;
                }
                index = static_cast<int32_t>(positive);
            }
            if (spark_split_index(haystack, delimiter, index, slice)) {
                res.append(slice);
            } else if (index == 1) {
                res.append(haystack);
            } else {
                res.append("");
            }
        }
    }
    return res.build(ColumnHelper::is_all_const(columns));
}

// Spark dialect split(str, regex, limit, legacy_truncate), see the declaration. The constant regex is compiled by
// regexp_extract_prepare (non longest match, dot matches newline); an empty regex never reaches RE2.
StatusOr<ColumnPtr> StringFunctions::spark_split(FunctionContext* context, const Columns& columns) {
    DCHECK_EQ(columns.size(), 4);
    RETURN_IF_COLUMNS_ONLY_NULL(columns);
    auto* state = reinterpret_cast<StringFunctionsState*>(context->get_function_state(FunctionContext::THREAD_LOCAL));
    if (state == nullptr || !state->const_pattern) {
        return Status::InvalidArgument("spark_split requires a constant regular expression");
    }
    // the empty regex is cut by the kernel, RE2 is only used for a non empty one
    re2::RE2* const_re = state->pattern.empty() ? nullptr : state->regex.get();

    ColumnViewer<TYPE_VARCHAR> texts(columns[0]);
    ColumnViewer<TYPE_INT> limits(columns[2]);
    ColumnViewer<TYPE_BOOLEAN> legacy_truncates(columns[3]);
    const auto [all_const, num_rows] = ColumnHelper::num_packed_rows(columns);

    auto str_col = BinaryColumn::create();
    auto offset_col = UInt32Column::create();
    auto null_col = NullColumn::create();
    offset_col->append(0);
    uint32_t index = 0;
    RegexpSplit splitter;
    for (size_t row = 0; row < num_rows; ++row) {
        if (texts.is_null(row) || limits.is_null(row) || legacy_truncates.is_null(row)) {
            offset_col->append(index);
            null_col->append(1);
            continue;
        }
        null_col->append(0);
        const Slice value = texts.value(row);
        const int32_t limit = limits.value(row);
        if (const_re == nullptr) {
            spark_kernels::split_empty_regex(value.get_data(), value.get_size(), limit,
                                             legacy_truncates.value(row) != 0, [&](const char* data, size_t size) {
                                                 str_col->append(Slice(data, size));
                                                 index += 1;
                                             });
        } else {
            const char* token_begin = nullptr;
            const char* token_end = nullptr;
            // RegexpSplit counts max_split as the number of tokens, -1 is unlimited
            splitter.init(const_re, limit > 0 ? limit : -1);
            splitter.set(value.get_data(), value.get_data() + value.get_size());
            const uint32_t row_start = index;
            while (splitter.get(token_begin, token_end)) {
                str_col->append(Slice(token_begin, token_end - token_begin));
                index += 1;
            }
            // Spark returns one empty token for an empty text (`split('', ',', -1)` is `['']`); RE2 yields none.
            if (index == row_start) {
                str_col->append(Slice("", 0));
                index += 1;
            }
        }
        offset_col->append(index);
    }

    const size_t token_count = str_col->size();
    auto array = ArrayColumn::create(NullableColumn::create(std::move(str_col), NullColumn::create(token_count, 0)),
                                     std::move(offset_col));
    if (all_const) {
        return ConstColumn::create(NullableColumn::create(std::move(array), std::move(null_col)),
                                   columns[0]->size());
    }
    return NullableColumn::create(std::move(array), std::move(null_col));
}
} // namespace starrocks

#include "gen_cpp/opcode/SparkStringFunctions.inc"
