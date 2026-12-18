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

#include "exprs/spark_date_functions.h"

#include <cctz/civil_time.h>
#include <cctz/time_zone.h>

#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <ctime>
#include <memory>
#include <optional>
#include <string>
#include <string_view>
#include <vector>

#include "column/column_builder.h"
#include "column/column_helper.h"
#include "column/column_viewer.h"
#include "column/const_column.h"
#include "common/status.h"
#include "exprs/spark_datetime_formatter.h"
#include "exprs/spark_dialect_kernels.h"
#include "exprs/spark_errors.h"
#include "runtime/datetime_value.h"
#include "runtime/runtime_state.h"
#include "runtime/time_types.h"
#include "types/date_value.h"
#include "types/timestamp_value.h"

namespace starrocks {

namespace {

// ANSI error for a VARCHAR source whose text the format pattern cannot parse. Spark reports the
// format-string variants of to_date/to_timestamp as CANNOT_PARSE_TIMESTAMP (the single-argument
// forms are CAST_INVALID_INPUT cast errors and have their own helper in spark_string_functions.cpp).
Status spark_unparseable_timestamp_error(FunctionContext* context, const Slice& value) {
    const std::string message = "[CANNOT_PARSE_TIMESTAMP] Unparseable date: \"" + value.to_string() + "\"";
    context->set_error(message.c_str());
    return Status::InvalidArgument(message);
}

// ------------------------------------------------------------------------------------------------
// Pattern compilation
// ------------------------------------------------------------------------------------------------

enum class Field {
    ERA,                  // G
    YEAR,                 // y
    WEEK_YEAR,            // Y
    MONTH,                // M
    MONTH_STANDALONE,     // L
    WEEK_OF_YEAR,         // w
    WEEK_OF_MONTH,        // W
    DAY_OF_YEAR,          // D
    DAY_OF_MONTH,         // d
    DAY_OF_WEEK_IN_MONTH, // F
    DAY_NAME,             // E
    ISO_DAY_OF_WEEK,      // u
    AM_PM,                // a
    HOUR_OF_DAY,          // H
    HOUR_1_24,            // k
    HOUR_0_11,            // K
    HOUR_1_12,            // h
    MINUTE,               // m
    SECOND,               // s
    MILLISECOND,          // S
    TZ_NAME,              // z
    TZ_RFC822,            // Z
    TZ_ISO8601,           // X
};

struct PatternItem {
    enum class Kind { FIELD, LITERAL };
    Kind kind;
    Field field;
    int count;
    std::string literal;
};

// Bits of the derived values a pattern spells out. Values read through cheap direct getters
// (month, day, hour, minute, second, millisecond) are not tracked; these flags let
// format_datetime skip the calendar and timezone work a pattern does not need.
constexpr uint32_t kRequiresYear = 1U << 0;
constexpr uint32_t kRequiresWeekYear = 1U << 1;
constexpr uint32_t kRequiresWeekOfYear = 1U << 2;
constexpr uint32_t kRequiresWeekOfMonth = 1U << 3;
constexpr uint32_t kRequiresDayOfYear = 1U << 4;
// DAY_NAME and ISO_DAY_OF_WEEK both need the day of week.
constexpr uint32_t kRequiresDayOfWeek = 1U << 5;
constexpr uint32_t kRequiresDayOfWeekInMonth = 1U << 6;
// TZ_NAME, TZ_RFC822 and TZ_ISO8601 all need the timezone offset/abbreviation lookup.
constexpr uint32_t kRequiresZone = 1U << 7;

struct CompiledPattern {
    std::vector<PatternItem> items;
    uint32_t required_fields = 0;
};

constexpr const char* kShortMonths[12] = {"Jan", "Feb", "Mar", "Apr", "May", "Jun",
                                          "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"};
constexpr const char* kLongMonths[12] = {"January", "February", "March",     "April",   "May",      "June",
                                         "July",    "August",   "September", "October", "November", "December"};
// Index 0 is Sunday, matching java.util.Calendar.DAY_OF_WEEK.
constexpr const char* kShortDays[7] = {"Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"};
constexpr const char* kLongDays[7] = {"Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday"};
constexpr const char* kShortEras[2] = {"BC", "AD"};
constexpr const char* kLongEras[2] = {"Before Christ", "Anno Domini"};
constexpr const char* kAmPm[2] = {"AM", "PM"};

Status add_literal(CompiledPattern* pattern, std::string_view text) {
    if (text.empty()) {
        return Status::OK();
    }
    pattern->items.push_back(
            PatternItem{PatternItem::Kind::LITERAL, Field::ERA, 0, std::string(text.data(), text.size())});
    return Status::OK();
}

Status compile_pattern(std::string_view text, CompiledPattern* pattern) {
    size_t i = 0;
    while (i < text.size()) {
        const char c = text[i];
        if (c == '\'') {
            // A doubled quote is a literal apostrophe. Otherwise everything up to the next
            // single quote (with '' representing an apostrophe) is a literal.
            if (i + 1 < text.size() && text[i + 1] == '\'') {
                RETURN_IF_ERROR(add_literal(pattern, "'"));
                i += 2;
                continue;
            }
            std::string literal;
            size_t j = i + 1;
            bool terminated = false;
            while (j < text.size()) {
                if (text[j] == '\'') {
                    if (j + 1 < text.size() && text[j + 1] == '\'') {
                        literal.push_back('\'');
                        j += 2;
                        continue;
                    }
                    terminated = true;
                    break;
                }
                literal.push_back(text[j]);
                ++j;
            }
            if (!terminated) {
                return Status::InvalidArgument("Unterminated quote");
            }
            RETURN_IF_ERROR(add_literal(pattern, literal));
            i = j + 1;
            continue;
        }
        if (!((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z'))) {
            RETURN_IF_ERROR(add_literal(pattern, std::string_view(&text[i], 1)));
            ++i;
            continue;
        }

        int count = 1;
        while (i + count < text.size() && text[i + count] == c) {
            ++count;
        }

        Field field;
        switch (c) {
        case 'G':
            field = Field::ERA;
            break;
        case 'y':
            field = Field::YEAR;
            break;
        case 'Y':
            field = Field::WEEK_YEAR;
            break;
        case 'M':
            field = Field::MONTH;
            break;
        case 'L':
            field = Field::MONTH_STANDALONE;
            break;
        case 'w':
            field = Field::WEEK_OF_YEAR;
            break;
        case 'W':
            field = Field::WEEK_OF_MONTH;
            break;
        case 'D':
            field = Field::DAY_OF_YEAR;
            break;
        case 'd':
            field = Field::DAY_OF_MONTH;
            break;
        case 'F':
            field = Field::DAY_OF_WEEK_IN_MONTH;
            break;
        case 'E':
            field = Field::DAY_NAME;
            break;
        case 'u':
            field = Field::ISO_DAY_OF_WEEK;
            break;
        case 'a':
            field = Field::AM_PM;
            break;
        case 'H':
            field = Field::HOUR_OF_DAY;
            break;
        case 'k':
            field = Field::HOUR_1_24;
            break;
        case 'K':
            field = Field::HOUR_0_11;
            break;
        case 'h':
            field = Field::HOUR_1_12;
            break;
        case 'm':
            field = Field::MINUTE;
            break;
        case 's':
            field = Field::SECOND;
            break;
        case 'S':
            field = Field::MILLISECOND;
            break;
        case 'z':
            field = Field::TZ_NAME;
            break;
        case 'Z':
            field = Field::TZ_RFC822;
            break;
        case 'X':
            if (count > 3) {
                return Status::InvalidArgument("invalid ISO 8601 format: length=" + std::to_string(count));
            }
            field = Field::TZ_ISO8601;
            break;
        default:
            return Status::InvalidArgument(std::string("Illegal pattern character '") + c + "'");
        }
        pattern->items.push_back(PatternItem{PatternItem::Kind::FIELD, field, count, {}});
        i += count;
    }
    return Status::OK();
}

uint32_t compute_required_fields(const std::vector<PatternItem>& items) {
    uint32_t required = 0;
    for (const PatternItem& item : items) {
        if (item.kind != PatternItem::Kind::FIELD) {
            continue;
        }
        switch (item.field) {
        case Field::YEAR:
            required |= kRequiresYear;
            break;
        case Field::WEEK_YEAR:
            required |= kRequiresWeekYear;
            break;
        case Field::WEEK_OF_YEAR:
            required |= kRequiresWeekOfYear;
            break;
        case Field::WEEK_OF_MONTH:
            required |= kRequiresWeekOfMonth;
            break;
        case Field::DAY_OF_YEAR:
            required |= kRequiresDayOfYear;
            break;
        case Field::DAY_NAME:
        case Field::ISO_DAY_OF_WEEK:
            required |= kRequiresDayOfWeek;
            break;
        case Field::DAY_OF_WEEK_IN_MONTH:
            required |= kRequiresDayOfWeekInMonth;
            break;
        case Field::TZ_NAME:
        case Field::TZ_RFC822:
        case Field::TZ_ISO8601:
            required |= kRequiresZone;
            break;
        default:
            break;
        }
    }
    return required;
}

struct LastPatternCache {
    std::string text;
    std::shared_ptr<const CompiledPattern> compiled;
};

thread_local LastPatternCache g_last_pattern;

StatusOr<std::shared_ptr<const CompiledPattern>> get_pattern(std::string_view text) {
    if (g_last_pattern.compiled != nullptr && std::string_view(g_last_pattern.text) == text) {
        return g_last_pattern.compiled;
    }
    auto compiled = std::make_shared<CompiledPattern>();
    RETURN_IF_ERROR(compile_pattern(text, compiled.get()));
    compiled->required_fields = compute_required_fields(compiled->items);
    g_last_pattern.text.assign(text.data(), text.size());
    g_last_pattern.compiled = compiled;
    return compiled;
}

bool is_numeric_field(Field field, int count) {
    switch (field) {
    case Field::MONTH:
    case Field::MONTH_STANDALONE:
        return count <= 2;
    case Field::YEAR:
    case Field::WEEK_YEAR:
    case Field::WEEK_OF_YEAR:
    case Field::WEEK_OF_MONTH:
    case Field::DAY_OF_YEAR:
    case Field::DAY_OF_MONTH:
    case Field::DAY_OF_WEEK_IN_MONTH:
    case Field::ISO_DAY_OF_WEEK:
    case Field::HOUR_OF_DAY:
    case Field::HOUR_1_24:
    case Field::HOUR_0_11:
    case Field::HOUR_1_12:
    case Field::MINUTE:
    case Field::SECOND:
    case Field::MILLISECOND:
        return true;
    default:
        return false;
    }
}

// ------------------------------------------------------------------------------------------------
// Calendar helpers (java.util.Calendar Locale.US defaults: Sunday first, minimalDays = 1)
// ------------------------------------------------------------------------------------------------

bool is_leap_year(int year) {
    return (year % 4 == 0 && year % 100 != 0) || year % 400 == 0;
}

int days_in_month(int year, int month) {
    static constexpr int kDays[12] = {31, 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31};
    if (month < 1 || month > 12) {
        return 0;
    }
    return month == 2 && is_leap_year(year) ? 29 : kDays[month - 1];
}

bool valid_date(int year, int month, int day) {
    return year >= 1 && year <= 9999 && month >= 1 && month <= 12 && day >= 1 &&
           day <= days_in_month(year, month);
}

// java.util.Calendar.DAY_OF_WEEK: Sunday = 1, Monday = 2, ..., Saturday = 7.
int java_day_of_week(uint64_t daynr) {
    // DateTimeValue::calc_weekday(daynr, false): Monday = 0 ... Sunday = 6.
    const uint8_t weekday = DateTimeValue::calc_weekday(daynr, false);
    return weekday == 6 ? 1 : weekday + 2;
}

uint64_t start_of_week(uint64_t daynr) {
    return daynr - static_cast<uint64_t>(java_day_of_week(daynr) - 1);
}

void week_of_year(int year, int month, int day, int* week_year, int* week) {
    const uint64_t daynr = DateTimeValue::calc_daynr(year, month, day);
    const uint64_t this_year_start = start_of_week(DateTimeValue::calc_daynr(year, 1, 1));
    const uint64_t next_year_start = start_of_week(DateTimeValue::calc_daynr(year + 1, 1, 1));
    if (daynr >= next_year_start) {
        *week_year = year + 1;
        *week = static_cast<int>((daynr - next_year_start) / 7) + 1;
    } else {
        *week_year = year;
        *week = static_cast<int>((daynr - this_year_start) / 7) + 1;
    }
}

int week_of_month(int year, int month, int day) {
    const uint64_t daynr = DateTimeValue::calc_daynr(year, month, day);
    const uint64_t first_week_start = start_of_week(DateTimeValue::calc_daynr(year, month, 1));
    return static_cast<int>((daynr - first_week_start) / 7) + 1;
}

bool daynr_to_date(uint64_t daynr, int* year, int* month, int* day) {
    DateTimeValue value;
    if (!value.from_date_daynr(daynr)) {
        return false;
    }
    *year = value.year();
    *month = value.month();
    *day = value.day();
    return true;
}

struct CenturyDefaults {
    int start_year;
    int start_month;
    int start_day;
};

// java.text.SimpleDateFormat parses `yy` into the 100-year window that starts 80 years ago.
CenturyDefaults current_century_defaults() {
    const std::time_t now = std::time(nullptr);
    std::tm tm_value{};
    gmtime_r(&now, &tm_value);
    return CenturyDefaults{tm_value.tm_year + 1900 - 80, tm_value.tm_mon + 1, tm_value.tm_mday};
}

// ------------------------------------------------------------------------------------------------
// Formatting
// ------------------------------------------------------------------------------------------------

void append_number(std::string& out, int value, int min_digits) {
    const std::string digits = std::to_string(value);
    if (static_cast<int>(digits.size()) < min_digits) {
        out.append(static_cast<size_t>(min_digits) - digits.size(), '0');
    }
    out += digits;
}

void append_year(std::string& out, int year, int count) {
    if (count == 2) {
        append_number(out, ((year % 100) + 100) % 100, 2);
    } else {
        append_number(out, year, count);
    }
}

void format_datetime(const CompiledPattern& pattern, const DateTimeValue& value,
                     const cctz::time_zone& timezone, std::string* out) {
    const int year = value.year();
    const int month = value.month();
    const int day = value.day();
    const int hour = value.hour();
    const int minute = value.minute();
    const int second = value.second();
    const int millisecond = value.microsecond() / 1000;

    const uint32_t required = pattern.required_fields;

    int day_of_year = 0;
    if ((required & kRequiresDayOfYear) != 0) {
        day_of_year = value.day_of_year();
    }

    // daynr is only used to derive the day of week.
    int day_of_week = 0;
    int iso_day_of_week = 0;
    if ((required & kRequiresDayOfWeek) != 0) {
        day_of_week = java_day_of_week(value.daynr());
        iso_day_of_week = day_of_week == 1 ? 7 : day_of_week - 1;
    }

    // week_of_year() fills both outputs, so run it when either Y or w is spelled out.
    int week_year = year;
    int week_of_year_value = 1;
    if ((required & (kRequiresWeekYear | kRequiresWeekOfYear)) != 0) {
        week_of_year(year, month, day, &week_year, &week_of_year_value);
    }
    int week_of_month_value = 0;
    if ((required & kRequiresWeekOfMonth) != 0) {
        week_of_month_value = week_of_month(year, month, day);
    }
    int day_of_week_in_month = 0;
    if ((required & kRequiresDayOfWeekInMonth) != 0) {
        day_of_week_in_month = (day - 1) / 7 + 1;
    }

    // The cctz conversion and lookup only feed z/Z/X; skip them for every other pattern.
    int offset_seconds = 0;
    std::string abbreviation;
    if ((required & kRequiresZone) != 0 && year >= 1 && year <= 9999) {
        // A wall time that exists twice is formatted with the standard (later) offset:
        // `date_format(to_timestamp('1986-09-14 01:30:00', …), 'Z')` prints +0800 and `z` prints CST.
        const cctz::civil_second civil(year, month, day, hour, minute, second);
        const auto civil_lookup = timezone.lookup(civil);
        const auto lookup = timezone.lookup(civil_lookup.post);
        offset_seconds = lookup.offset;
        if (lookup.abbr != nullptr) {
            abbreviation = lookup.abbr;
        }
    }

    // Reuse the caller's buffer row to row so the capacity is kept.
    out->clear();
    out->reserve(pattern.items.size() * 4);
    std::string& buffer = *out;

    for (const PatternItem& item : pattern.items) {
        if (item.kind == PatternItem::Kind::LITERAL) {
            buffer += item.literal;
            continue;
        }
        switch (item.field) {
        case Field::ERA:
            // SimpleDateFormat(Locale.US) formats every G count as the short era name.
            buffer += kShortEras[year > 0 ? 1 : 0];
            break;
        case Field::YEAR:
            append_year(buffer, year, item.count);
            break;
        case Field::WEEK_YEAR:
            append_year(buffer, week_year, item.count);
            break;
        case Field::MONTH:
        case Field::MONTH_STANDALONE:
            if (item.count >= 4) {
                buffer += kLongMonths[month - 1];
            } else if (item.count == 3) {
                buffer += kShortMonths[month - 1];
            } else {
                append_number(buffer, month, item.count);
            }
            break;
        case Field::WEEK_OF_YEAR:
            append_number(buffer, week_of_year_value, item.count);
            break;
        case Field::WEEK_OF_MONTH:
            append_number(buffer, week_of_month_value, item.count);
            break;
        case Field::DAY_OF_YEAR:
            append_number(buffer, day_of_year, item.count);
            break;
        case Field::DAY_OF_MONTH:
            append_number(buffer, day, item.count);
            break;
        case Field::DAY_OF_WEEK_IN_MONTH:
            append_number(buffer, day_of_week_in_month, item.count);
            break;
        case Field::DAY_NAME:
            buffer += (item.count >= 4 ? kLongDays : kShortDays)[day_of_week - 1];
            break;
        case Field::ISO_DAY_OF_WEEK:
            append_number(buffer, iso_day_of_week, item.count);
            break;
        case Field::AM_PM:
            buffer += hour < 12 ? kAmPm[0] : kAmPm[1];
            break;
        case Field::HOUR_OF_DAY:
            append_number(buffer, hour, item.count);
            break;
        case Field::HOUR_1_24:
            append_number(buffer, hour == 0 ? 24 : hour, item.count);
            break;
        case Field::HOUR_0_11:
            append_number(buffer, hour % 12, item.count);
            break;
        case Field::HOUR_1_12:
            append_number(buffer, hour % 12 == 0 ? 12 : hour % 12, item.count);
            break;
        case Field::MINUTE:
            append_number(buffer, minute, item.count);
            break;
        case Field::SECOND:
            append_number(buffer, second, item.count);
            break;
        case Field::MILLISECOND:
            // SimpleDateFormat exposes the millisecond field. With N pattern letters it is
            // zero padded to N digits: 123456us with `SSSSSS` prints 000123, not 123456.
            append_number(buffer, millisecond, item.count);
            break;
        case Field::TZ_NAME:
            // cctz exposes abbreviations, not the long names Java uses for `zzzz`. The short
            // form is what LEGACY Spark produces for Locale.US zones like Asia/Shanghai (CST).
            buffer += abbreviation.empty() ? "GMT" : abbreviation;
            break;
        case Field::TZ_RFC822: {
            // SimpleDateFormat 'Z' ignores count and always uses +/-hhmm.
            int total_minutes = offset_seconds / 60;
            if (total_minutes < 0) {
                buffer.push_back('-');
                total_minutes = -total_minutes;
            } else {
                buffer.push_back('+');
            }
            append_number(buffer, (total_minutes / 60) * 100 + total_minutes % 60, 4);
            break;
        }
        case Field::TZ_ISO8601: {
            if (offset_seconds == 0) {
                buffer.push_back('Z');
                break;
            }
            int total_minutes = offset_seconds / 60;
            if (total_minutes < 0) {
                buffer.push_back('-');
                total_minutes = -total_minutes;
            } else {
                buffer.push_back('+');
            }
            append_number(buffer, total_minutes / 60, 2);
            if (item.count == 1) {
                break;
            }
            if (item.count == 3) {
                buffer.push_back(':');
            }
            append_number(buffer, total_minutes % 60, 2);
            break;
        }
        }
    }
}

// ------------------------------------------------------------------------------------------------
// Parsing
// ------------------------------------------------------------------------------------------------

struct ParsedFields {
    bool has_year = false;
    int year = 0;
    bool year_ambiguous = false;
    bool has_week_year = false;
    int week_year = 0;
    bool week_year_ambiguous = false;
    bool has_month = false;
    int month = 0;
    bool has_day = false;
    int day = 0;
    bool has_day_of_year = false;
    int day_of_year = 0;
    bool has_week_of_month = false;
    int week_of_month = 0;
    bool has_day_of_week_in_month = false;
    int day_of_week_in_month = 0;
    bool has_week_of_year = false;
    int week_of_year = 0;
    bool has_day_of_week = false;
    int day_of_week = 0;
    bool has_era = false;
    int era = 1;
    bool has_am_pm = false;
    int am_pm = 0;
    bool has_hour_of_day = false;
    int hour_of_day = 0;
    bool has_hour_1_24 = false;
    int hour_1_24 = 0;
    bool has_hour_0_11 = false;
    int hour_0_11 = 0;
    bool has_hour_1_12 = false;
    int hour_1_12 = 0;
    bool has_minute = false;
    int minute = 0;
    bool has_second = false;
    int second = 0;
    bool has_millisecond = false;
    int millisecond = 0;
    bool has_zone = false;
    bool zone_is_named = false;
    int zone_offset_seconds = 0;
    cctz::time_zone zone;
};

struct CivilFields {
    int year = 1970;
    int month = 1;
    int day = 1;
    int hour = 0;
    int minute = 0;
    int second = 0;
    int microsecond = 0;
};

bool is_ascii_digit(char c) {
    return c >= '0' && c <= '9';
}

bool is_ascii_space(unsigned char c) {
    return c == ' ' || (c >= '\t' && c <= '\r');
}

char ascii_lower(char c) {
    return (c >= 'A' && c <= 'Z') ? static_cast<char>(c - 'A' + 'a') : c;
}

bool starts_with_ci(std::string_view text, size_t pos, std::string_view name) {
    if (pos + name.size() > text.size()) {
        return false;
    }
    for (size_t i = 0; i < name.size(); ++i) {
        if (ascii_lower(text[pos + i]) != ascii_lower(name[i])) {
            return false;
        }
    }
    return true;
}

bool equals_ci(std::string_view a, std::string_view b) {
    if (a.size() != b.size()) {
        return false;
    }
    for (size_t i = 0; i < a.size(); ++i) {
        if (ascii_lower(a[i]) != ascii_lower(b[i])) {
            return false;
        }
    }
    return true;
}

// SimpleDateFormat matches the longest text symbol case-insensitively.
bool match_longest_name(std::string_view text, size_t* pos, const char* const* names, int num_names, int* index) {
    int best = -1;
    size_t best_length = 0;
    for (int i = 0; i < num_names; ++i) {
        const size_t length = std::strlen(names[i]);
        if (length > best_length && starts_with_ci(text, *pos, std::string_view(names[i], length))) {
            best = i;
            best_length = length;
        }
    }
    if (best < 0) {
        return false;
    }
    *pos += best_length;
    *index = best;
    return true;
}

// SimpleDateFormat numeric fields use NumberFormat: leading whitespace is skipped and digits
// are consumed greedily. If the next pattern token is a numeric field, the current token is
// limited to `count` characters (this is how "yyyyMMdd" parses fixed-width fields).
bool parse_number(std::string_view text, size_t* pos, int count, bool obey_count, int* value,
                  bool* exactly_two_digits) {
    const size_t start = *pos;
    // Java requires the whole fixed-width window to be present; a short field fails instead of
    // parsing the remaining digits (SimpleDateFormat.subParse checks start + count).
    if (obey_count && start + static_cast<size_t>(count) > text.size()) {
        return false;
    }
    const size_t limit = obey_count ? start + static_cast<size_t>(count) : text.size();
    size_t i = start;
    while (i < limit && is_ascii_space(static_cast<unsigned char>(text[i]))) {
        ++i;
    }
    const size_t digits_start = i;
    int64_t parsed = 0;
    while (i < limit && is_ascii_digit(text[i])) {
        parsed = parsed * 10 + (text[i] - '0');
        if (parsed > 100000000) {
            return false;
        }
        ++i;
    }
    if (i == digits_start) {
        return false;
    }
    // java.text.SimpleDateFormat only applies the two-digit-year window when exactly two
    // digits were consumed (leading spaces are skipped before this check).
    *exactly_two_digits = i - digits_start == 2;
    *value = static_cast<int>(parsed);
    *pos = i;
    return true;
}

bool parse_numeric_zone(std::string_view text, size_t* pos, int sign, int count, bool colon,
                        int* offset_seconds) {
    size_t i = *pos;
    if (i >= text.size() || !is_ascii_digit(text[i])) {
        return false;
    }
    int hours = text[i] - '0';
    ++i;
    if (i < text.size() && is_ascii_digit(text[i])) {
        hours = hours * 10 + (text[i] - '0');
        ++i;
    } else if (count > 0 || !colon) {
        // RFC-822 ('Z') and ISO ('X') offsets require two hour digits. Only the
        // "GMT+hh:mm" form accepts a single hour digit (Java's subParseNumericZone).
        return false;
    }
    if (hours > 23) {
        return false;
    }
    int minutes = 0;
    if (count != 1) {
        if (colon) {
            if (i >= text.size() || text[i] != ':') {
                return false;
            }
            ++i;
        }
        if (i + 2 > text.size() || !is_ascii_digit(text[i]) || !is_ascii_digit(text[i + 1])) {
            return false;
        }
        minutes = (text[i] - '0') * 10 + (text[i + 1] - '0');
        i += 2;
        if (minutes > 59) {
            return false;
        }
    }
    *offset_seconds = sign * (hours * 3600 + minutes * 60);
    *pos = i;
    return true;
}

bool is_zone_name_char(char c) {
    return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || is_ascii_digit(c) || c == '/' || c == '_' ||
           c == '+' || c == '-' || c == ':';
}

bool match_zone_name(std::string_view text, size_t* pos, const cctz::time_zone& session_timezone,
                     ParsedFields* fields) {
    // Java parses "GMT", "GMT+08:00", "UTC" and "UT" as custom zones.
    if (starts_with_ci(text, *pos, "GMT")) {
        size_t i = *pos + 3;
        if (i < text.size() && (text[i] == '+' || text[i] == '-')) {
            const int sign = text[i] == '+' ? 1 : -1;
            ++i;
            int offset = 0;
            if (!parse_numeric_zone(text, &i, sign, 0, true, &offset)) {
                return false;
            }
            fields->has_zone = true;
            fields->zone_is_named = false;
            fields->zone_offset_seconds = offset;
            *pos = i;
            return true;
        }
        fields->has_zone = true;
        fields->zone_is_named = false;
        fields->zone_offset_seconds = 0;
        *pos = i;
        return true;
    }
    if (starts_with_ci(text, *pos, "UTC") || starts_with_ci(text, *pos, "UT")) {
        const size_t length = starts_with_ci(text, *pos, "UTC") ? 3 : 2;
        fields->has_zone = true;
        fields->zone_is_named = false;
        fields->zone_offset_seconds = 0;
        *pos += length;
        return true;
    }

    const size_t start = *pos;
    size_t i = start;
    while (i < text.size() && is_zone_name_char(text[i])) {
        ++i;
    }
    if (i == start) {
        return false;
    }
    const std::string candidate(text.substr(start, i - start));

    const auto now = std::chrono::system_clock::now();
    const auto lookup = session_timezone.lookup(now);
    if (lookup.abbr != nullptr && equals_ci(candidate, lookup.abbr)) {
        fields->has_zone = true;
        fields->zone_is_named = true;
        fields->zone = session_timezone;
        *pos = i;
        return true;
    }

    cctz::time_zone zone;
    if (cctz::load_time_zone(candidate, &zone)) {
        fields->has_zone = true;
        fields->zone_is_named = true;
        fields->zone = zone;
        *pos = i;
        return true;
    }
    return false;
}

// 'Z' accepts a RFC-822 offset, a GMT/UTC name or a timezone name.
bool parse_zone_value(std::string_view text, size_t* pos, const cctz::time_zone& session_timezone,
                      ParsedFields* fields) {
    if (*pos >= text.size()) {
        return false;
    }
    const char c = text[*pos];
    if (c == '+' || c == '-') {
        size_t i = *pos + 1;
        int offset = 0;
        if (!parse_numeric_zone(text, &i, c == '+' ? 1 : -1, 0, false, &offset)) {
            return false;
        }
        fields->has_zone = true;
        fields->zone_is_named = false;
        fields->zone_offset_seconds = offset;
        *pos = i;
        return true;
    }
    return match_zone_name(text, pos, session_timezone, fields);
}

// 'X' accepts 'Z' or +/-hh[[:]mm] according to the pattern length.
bool parse_iso_zone(std::string_view text, size_t* pos, int count, ParsedFields* fields) {
    if (*pos >= text.size()) {
        return false;
    }
    if (text[*pos] == 'Z') {
        ++*pos;
        fields->has_zone = true;
        fields->zone_is_named = false;
        fields->zone_offset_seconds = 0;
        return true;
    }
    if (text[*pos] != '+' && text[*pos] != '-') {
        return false;
    }
    const int sign = text[*pos] == '+' ? 1 : -1;
    size_t i = *pos + 1;
    int offset = 0;
    if (!parse_numeric_zone(text, &i, sign, count, count == 3, &offset)) {
        return false;
    }
    fields->has_zone = true;
    fields->zone_is_named = false;
    fields->zone_offset_seconds = offset;
    *pos = i;
    return true;
}

void apply_two_digit_year(int raw, bool two_digits, int count, const CenturyDefaults& century, int* year,
                          bool* ambiguous) {
    if (count <= 2 && two_digits) {
        const int base = (century.start_year / 100) * 100;
        const int ambiguous_value = century.start_year % 100;
        *year = raw + base + (raw < ambiguous_value ? 100 : 0);
        *ambiguous = raw == ambiguous_value;
    } else {
        *year = raw;
        *ambiguous = false;
    }
}

bool parse_fields(std::string_view text, const CompiledPattern& pattern, const cctz::time_zone& session_timezone,
                  const CenturyDefaults& century, ParsedFields* fields) {
    size_t pos = 0;
    for (size_t index = 0; index < pattern.items.size(); ++index) {
        const PatternItem& item = pattern.items[index];
        if (item.kind == PatternItem::Kind::LITERAL) {
            if (pos + item.literal.size() > text.size() ||
                text.substr(pos, item.literal.size()) != item.literal) {
                return false;
            }
            pos += item.literal.size();
            continue;
        }

        bool obey_count = false;
        if (index + 1 < pattern.items.size()) {
            const PatternItem& next = pattern.items[index + 1];
            if (next.kind == PatternItem::Kind::FIELD) {
                obey_count = is_numeric_field(next.field, next.count);
            }
        }

        const Field field = item.field;
        const int count = item.count;

        if (field == Field::ERA) {
            // Parsing accepts both display forms regardless of the letter count ("AD" and
            // "Anno Domini" both parse with G or GGGG in SimpleDateFormat).
            int era = 0;
            if (!match_longest_name(text, &pos, kLongEras, 2, &era) &&
                !match_longest_name(text, &pos, kShortEras, 2, &era)) {
                return false;
            }
            fields->has_era = true;
            fields->era = era;
            continue;
        }
        if (field == Field::AM_PM) {
            int am_pm = 0;
            if (!match_longest_name(text, &pos, kAmPm, 2, &am_pm)) {
                return false;
            }
            fields->has_am_pm = true;
            fields->am_pm = am_pm;
            continue;
        }
        if (field == Field::DAY_NAME) {
            // Like months, a day-name field accepts both forms for any letter count.
            int day_of_week = 0;
            if (!match_longest_name(text, &pos, kLongDays, 7, &day_of_week) &&
                !match_longest_name(text, &pos, kShortDays, 7, &day_of_week)) {
                return false;
            }
            fields->has_day_of_week = true;
            fields->day_of_week = day_of_week + 1; // Calendar: Sunday = 1
            continue;
        }
        if (field == Field::MONTH || field == Field::MONTH_STANDALONE) {
            if (count <= 2) {
                int value = 0;
                bool two_digits = false;
                if (!parse_number(text, &pos, count, obey_count, &value, &two_digits)) {
                    return false;
                }
                fields->has_month = true;
                fields->month = value;
            } else {
                // SimpleDateFormat tries the long names first and then the short ones for any
                // textual month count (MMM parses both "January" and "Jan").
                int month = 0;
                if (!match_longest_name(text, &pos, kLongMonths, 12, &month) &&
                    !match_longest_name(text, &pos, kShortMonths, 12, &month)) {
                    return false;
                }
                fields->has_month = true;
                fields->month = month + 1;
            }
            continue;
        }
        if (field == Field::TZ_NAME) {
            if (!match_zone_name(text, &pos, session_timezone, fields)) {
                return false;
            }
            continue;
        }
        if (field == Field::TZ_RFC822) {
            if (!parse_zone_value(text, &pos, session_timezone, fields)) {
                return false;
            }
            continue;
        }
        if (field == Field::TZ_ISO8601) {
            if (!parse_iso_zone(text, &pos, count, fields)) {
                return false;
            }
            continue;
        }

        int value = 0;
        bool two_digits = false;
        if (!parse_number(text, &pos, count, obey_count, &value, &two_digits)) {
            return false;
        }
        switch (field) {
        case Field::YEAR:
            fields->has_year = true;
            apply_two_digit_year(value, two_digits, count, century, &fields->year, &fields->year_ambiguous);
            break;
        case Field::WEEK_YEAR:
            fields->has_week_year = true;
            apply_two_digit_year(value, two_digits, count, century, &fields->week_year,
                                 &fields->week_year_ambiguous);
            break;
        case Field::DAY_OF_MONTH:
            fields->has_day = true;
            fields->day = value;
            break;
        case Field::DAY_OF_YEAR:
            fields->has_day_of_year = true;
            fields->day_of_year = value;
            break;
        case Field::WEEK_OF_MONTH:
            fields->has_week_of_month = true;
            fields->week_of_month = value;
            break;
        case Field::DAY_OF_WEEK_IN_MONTH:
            fields->has_day_of_week_in_month = true;
            fields->day_of_week_in_month = value;
            break;
        case Field::WEEK_OF_YEAR:
            fields->has_week_of_year = true;
            fields->week_of_year = value;
            break;
        case Field::ISO_DAY_OF_WEEK:
            // 'u' is ISO: Monday = 1 .. Sunday = 7. Calendar's DAY_OF_WEEK is Sunday = 1.
            if (value < 1 || value > 7) {
                return false;
            }
            fields->has_day_of_week = true;
            fields->day_of_week = 1 + (value % 7);
            break;
        case Field::HOUR_OF_DAY:
            fields->has_hour_of_day = true;
            fields->hour_of_day = value;
            break;
        case Field::HOUR_1_24:
            fields->has_hour_1_24 = true;
            fields->hour_1_24 = value;
            break;
        case Field::HOUR_0_11:
            fields->has_hour_0_11 = true;
            fields->hour_0_11 = value;
            break;
        case Field::HOUR_1_12:
            fields->has_hour_1_12 = true;
            fields->hour_1_12 = value;
            break;
        case Field::MINUTE:
            fields->has_minute = true;
            fields->minute = value;
            break;
        case Field::SECOND:
            fields->has_second = true;
            fields->second = value;
            break;
        case Field::MILLISECOND:
            fields->has_millisecond = true;
            fields->millisecond = value;
            break;
        default:
            return false;
        }
    }
    // DateFormat.parse(String) requires at least one character to be consumed.
    return pos > 0;
}

bool resolve_civil_fields(const ParsedFields& fields, const CenturyDefaults& century, CivilFields* result) {
    // StarRocks DATE/DATETIME start at year 1; BC dates cannot be represented.
    if (fields.has_era && fields.era == 0) {
        return false;
    }

    int year = fields.has_year ? fields.year : (fields.has_week_year ? fields.week_year : 1970);
    const bool ambiguous_year =
            fields.has_year ? fields.year_ambiguous : (fields.has_week_year ? fields.week_year_ambiguous : false);

    int resolved_year = 0;
    int resolved_month = 0;
    int resolved_day = 0;

    // A calendar computes the time from the fields that name an exact day. When the pattern spells out the
    // year and the day of month, SimpleDateFormat uses that date and only validates the other fields against
    // it, so `yyyy-MM-dd HH:mm:ss w` keeps the day and ignores the week number unless the two disagree:
    // Spark LEGACY returns 2024-02-29 for `2024-02-29 ... 09` and NULL for a conflicting week or day name.
    // This has to be decided before the week and day-of-year branches below, which would otherwise compute
    // the date from those fields and reject the explicit day of month as a mismatch.
    const bool week_fields =
            fields.has_day_of_year || fields.has_week_year || fields.has_week_of_year ||
            fields.has_week_of_month || fields.has_day_of_week_in_month || fields.has_day_of_week;
    if (week_fields && fields.has_year && fields.has_day) {
        const int month = fields.has_month ? fields.month : 1;
        if (!valid_date(year, month, fields.day)) {
            return false;
        }
        const uint64_t daynr = DateTimeValue::calc_daynr(year, month, fields.day);
        if (fields.has_day_of_year &&
            fields.day_of_year !=
                    static_cast<int>(daynr - DateTimeValue::calc_daynr(year, 1, 1) + 1)) {
            return false;
        }
        int check_week_year = 0;
        int check_week = 0;
        week_of_year(year, month, fields.day, &check_week_year, &check_week);
        if (fields.has_week_year && fields.week_year != check_week_year) {
            return false;
        }
        if (fields.has_week_of_year && fields.week_of_year != check_week) {
            return false;
        }
        if (fields.has_week_of_month &&
            fields.week_of_month != week_of_month(year, month, fields.day)) {
            return false;
        }
        if (fields.has_day_of_week_in_month &&
            fields.day_of_week_in_month != (fields.day - 1) / 7 + 1) {
            return false;
        }
        if (fields.has_day_of_week && java_day_of_week(daynr) != fields.day_of_week) {
            return false;
        }
        resolved_year = year;
        resolved_month = month;
        resolved_day = fields.day;
    } else if (fields.has_day_of_year) {
        if (year < 1 || year > 9999) {
            return false;
        }
        const int days_in_year = is_leap_year(year) ? 366 : 365;
        if (fields.day_of_year < 1 || fields.day_of_year > days_in_year) {
            return false;
        }
        const uint64_t daynr = DateTimeValue::calc_daynr(year, 1, 1) + fields.day_of_year - 1;
        if (!daynr_to_date(daynr, &resolved_year, &resolved_month, &resolved_day)) {
            return false;
        }
        if (fields.has_month && fields.month != resolved_month) {
            return false;
        }
        if (fields.has_day && fields.day != resolved_day) {
            return false;
        }
        if (fields.has_day_of_week && java_day_of_week(daynr) != fields.day_of_week) {
            return false;
        }
    } else if (fields.has_week_of_month) {
        const int month = fields.has_month ? fields.month : 1;
        if (year < 1 || year > 9999 || month < 1 || month > 12 || fields.week_of_month < 1) {
            return false;
        }
        const int day_of_week = fields.has_day_of_week ? fields.day_of_week : 1; // Sunday
        const uint64_t first_week_start = start_of_week(DateTimeValue::calc_daynr(year, month, 1));
        const uint64_t daynr = first_week_start + static_cast<uint64_t>(fields.week_of_month - 1) * 7 +
                               static_cast<uint64_t>(day_of_week - 1);
        if (!daynr_to_date(daynr, &resolved_year, &resolved_month, &resolved_day)) {
            return false;
        }
        // Calendar rejects a week that resolves outside the explicitly set month/year.
        if (resolved_year != year || resolved_month != month) {
            return false;
        }
        if (fields.has_day && fields.day != resolved_day) {
            return false;
        }
    } else if (fields.has_day_of_week_in_month) {
        const int month = fields.has_month ? fields.month : 1;
        if (year < 1 || year > 9999 || month < 1 || month > 12 || fields.day_of_week_in_month < 1) {
            return false;
        }
        const int day_of_week = fields.has_day_of_week ? fields.day_of_week : 1; // Sunday
        const int first_day_of_week = java_day_of_week(DateTimeValue::calc_daynr(year, month, 1));
        const int first_occurrence = 1 + (day_of_week - first_day_of_week + 7) % 7;
        const int day = first_occurrence + (fields.day_of_week_in_month - 1) * 7;
        if (day < 1 || day > days_in_month(year, month)) {
            return false;
        }
        if (fields.has_day && fields.day != day) {
            return false;
        }
        resolved_year = year;
        resolved_month = month;
        resolved_day = day;
    } else if (fields.has_week_year || fields.has_week_of_year) {
        const int week_year = fields.has_week_year ? fields.week_year : (fields.has_year ? fields.year : 1970);
        const int week = fields.has_week_of_year ? fields.week_of_year : 1;
        const int day_of_week = fields.has_day_of_week ? fields.day_of_week : 1; // Sunday
        if (week_year < 1 || week_year > 9999 || week < 1 || week > 53) {
            return false;
        }
        const uint64_t first_week_start = start_of_week(DateTimeValue::calc_daynr(week_year, 1, 1));
        const uint64_t daynr =
                first_week_start + static_cast<uint64_t>(week - 1) * 7 + static_cast<uint64_t>(day_of_week - 1);
        if (!daynr_to_date(daynr, &resolved_year, &resolved_month, &resolved_day)) {
            return false;
        }
        if (fields.has_week_year) {
            int resolved_week_year = 0;
            int resolved_week = 0;
            week_of_year(resolved_year, resolved_month, resolved_day, &resolved_week_year, &resolved_week);
            if (resolved_week_year != fields.week_year) {
                return false;
            }
        } else if (fields.has_year) {
            // When only YEAR is present, Calendar validates both the calendar year and the
            // week-year context, so "2026-01" fails while "2026-02" resolves to January 4.
            int resolved_week_year = 0;
            int resolved_week = 0;
            week_of_year(resolved_year, resolved_month, resolved_day, &resolved_week_year, &resolved_week);
            if (resolved_year != fields.year || resolved_week_year != fields.year) {
                return false;
            }
        }
        // A pattern that only names the week-year (`Y` without `y`) builds the date from the week fields;
        // SimpleDateFormat then ignores an accompanying month and day of month instead of validating them
        // (`to_date('2023-12-31', 'Y-MM-dd')` is 2023-01-01, the start of week 1 of 2023, in Spark LEGACY).
        if (fields.has_year) {
            if (fields.has_month && fields.month != resolved_month) {
                return false;
            }
            if (fields.has_day && fields.day != resolved_day) {
                return false;
            }
        }
    } else {
        const int month = fields.has_month ? fields.month : 1;
        int day = fields.has_day ? fields.day : 1;
        if (year < 1 || year > 9999 || month < 1 || month > 12) {
            return false;
        }
        if (fields.has_day_of_week) {
            if (fields.has_day) {
                if (java_day_of_week(DateTimeValue::calc_daynr(year, month, day)) != fields.day_of_week) {
                    return false;
                }
            } else {
                // Resolve a lone weekday to its first occurrence in the month.
                const int first_day_of_week = java_day_of_week(DateTimeValue::calc_daynr(year, month, 1));
                day = 1 + (fields.day_of_week - first_day_of_week + 7) % 7;
            }
        }
        if (!valid_date(year, month, day)) {
            return false;
        }
        resolved_year = year;
        resolved_month = month;
        resolved_day = day;
    }

    if (ambiguous_year) {
        if (resolved_year < century.start_year ||
            (resolved_year == century.start_year &&
             (resolved_month < century.start_month ||
              (resolved_month == century.start_month && resolved_day < century.start_day)))) {
            resolved_year += 100;
        }
    }
    if (!valid_date(resolved_year, resolved_month, resolved_day)) {
        return false;
    }

    const bool pm = fields.has_am_pm && fields.am_pm == 1;
    int hour = 0;
    if (fields.has_hour_of_day || fields.has_hour_1_24) {
        if (fields.has_hour_of_day) {
            if (fields.hour_of_day < 0 || fields.hour_of_day > 23) {
                return false;
            }
            hour = fields.hour_of_day;
        } else {
            if (fields.hour_1_24 < 1 || fields.hour_1_24 > 24) {
                return false;
            }
            hour = fields.hour_1_24 == 24 ? 0 : fields.hour_1_24;
        }
        // The calendar is not lenient: HOUR_OF_DAY, AM_PM and HOUR must all agree with the time it resolves to.
        // In Spark LEGACY `to_timestamp('2024-01-05 10 PM', 'yyyy-MM-dd HH a')` and '10 11' with 'HH hh' are
        // NULL, while '13 PM' with 'HH a' is 13:00 and '22 10' with 'HH hh' is 22:00 (audit-b29 section 11).
        if (fields.has_am_pm && fields.am_pm != (hour >= 12 ? 1 : 0)) {
            return false;
        }
        if (fields.has_hour_1_12 &&
            (fields.hour_1_12 < 1 || fields.hour_1_12 > 12 || fields.hour_1_12 % 12 != hour % 12)) {
            return false;
        }
        if (fields.has_hour_0_11 && (fields.hour_0_11 < 0 || fields.hour_0_11 > 11 || fields.hour_0_11 != hour % 12)) {
            return false;
        }
    } else if (fields.has_hour_1_12) {
        if (fields.hour_1_12 < 1 || fields.hour_1_12 > 12) {
            return false;
        }
        hour = (fields.hour_1_12 == 12 ? 0 : fields.hour_1_12) + (pm ? 12 : 0);
    } else if (fields.has_hour_0_11) {
        if (fields.hour_0_11 < 0 || fields.hour_0_11 > 11) {
            return false;
        }
        hour = fields.hour_0_11 + (pm ? 12 : 0);
    } else {
        hour = pm ? 12 : 0;
    }

    if (fields.has_minute && (fields.minute < 0 || fields.minute > 59)) {
        return false;
    }
    if (fields.has_second && (fields.second < 0 || fields.second > 59)) {
        return false;
    }
    if (fields.has_millisecond && (fields.millisecond < 0 || fields.millisecond > 999)) {
        return false;
    }

    result->year = resolved_year;
    result->month = resolved_month;
    result->day = resolved_day;
    result->hour = hour;
    result->minute = fields.has_minute ? fields.minute : 0;
    result->second = fields.has_second ? fields.second : 0;
    result->microsecond = (fields.has_millisecond ? fields.millisecond : 0) * 1000;
    return true;
}

struct ParseResult {
    CivilFields wall;
    int64_t epoch_seconds = 0;
};

bool parse_datetime(std::string_view text, const CompiledPattern& pattern, const cctz::time_zone& session_timezone,
                    const CenturyDefaults& century, ParseResult* result) {
    ParsedFields fields;
    if (!parse_fields(text, pattern, session_timezone, century, &fields)) {
        return false;
    }
    CivilFields civil;
    if (!resolve_civil_fields(fields, century, &civil)) {
        return false;
    }

    CivilFields wall = civil;
    const cctz::civil_second civil_second(civil.year, civil.month, civil.day, civil.hour, civil.minute, civil.second);
    int64_t epoch_seconds = 0;

    if (fields.has_zone) {
        // A pattern timezone offset/name describes the parsed wall clock. Convert it to an
        // instant, then render that instant in the session timezone (Spark returns the
        // timestamp in the session timezone).
        if (fields.zone_is_named) {
            // The same SimpleDateFormat rule as the session zone: a skipped wall time fails and a
            // repeated one takes the standard offset of the named zone.
            const auto zone_lookup = fields.zone.lookup(civil_second);
            if (zone_lookup.kind == cctz::time_zone::civil_lookup::SKIPPED) {
                return false;
            }
            const auto time_point = zone_lookup.post;
            epoch_seconds = time_point.time_since_epoch().count();
            const auto local = session_timezone.lookup(time_point);
            wall.year = local.cs.year();
            wall.month = local.cs.month();
            wall.day = local.cs.day();
            wall.hour = local.cs.hour();
            wall.minute = local.cs.minute();
            wall.second = local.cs.second();
        } else {
            const auto time_point = cctz::convert(
                    civil_second, cctz::fixed_time_zone(std::chrono::seconds(fields.zone_offset_seconds)));
            epoch_seconds = time_point.time_since_epoch().count();
            const auto local = session_timezone.lookup(time_point);
            wall.year = local.cs.year();
            wall.month = local.cs.month();
            wall.day = local.cs.day();
            wall.hour = local.cs.hour();
            wall.minute = local.cs.minute();
            wall.second = local.cs.second();
        }
        if (!valid_date(wall.year, wall.month, wall.day)) {
            return false;
        }
    } else {
        // Spark LEGACY parses with SimpleDateFormat: a wall time inside a DST gap does not exist and
        // makes the parse fail, while a repeated wall time takes the standard (later) offset
        // (`unix_timestamp('1986-09-14 01:30:00', …)` is the +0800 instant in Asia/Shanghai).
        const auto civil_lookup = session_timezone.lookup(civil_second);
        if (civil_lookup.kind == cctz::time_zone::civil_lookup::SKIPPED) {
            return false;
        }
        epoch_seconds = civil_lookup.post.time_since_epoch().count();
    }

    result->wall = wall;
    result->epoch_seconds = epoch_seconds;
    return true;
}

// ------------------------------------------------------------------------------------------------
// Scalar entry points
// ------------------------------------------------------------------------------------------------

cctz::time_zone session_timezone(FunctionContext* context) {
    if (context != nullptr && context->state() != nullptr) {
        return context->state()->timezone_obj();
    }
    return cctz::utc_time_zone();
}

std::string_view to_view(const Slice& slice) {
    return std::string_view(slice.get_data(), slice.get_size());
}

// Compiles a constant pattern before any row is evaluated, so an invalid pattern fails the query
// even when every data row is NULL (Spark builds the formatter eagerly as well).
StatusOr<std::shared_ptr<const CompiledPattern>> compile_constant_pattern(const ColumnPtr& pattern_column,
                                                                          const ColumnViewer<TYPE_VARCHAR>& patterns) {
    if (!pattern_column->is_constant() || patterns.is_null(0)) {
        return std::shared_ptr<const CompiledPattern>(nullptr);
    }
    return get_pattern(to_view(patterns.value(0)));
}

// ------------------------------------------------------------------------------------------------
// Spark's default time parser policies (batch 29, audit-b29.md): DateTimeFormatter patterns
// ------------------------------------------------------------------------------------------------

// The constant TINYINT the FE adds to the pattern functions when the session's time parser policy is not LEGACY
// (SparkDateTimeFunctions#patternPolicy): 1 CORRECTED, 2 EXCEPTION, plus 4 for Spark 4.2. Without it the call keeps
// the LEGACY (SimpleDateFormat) code above.
constexpr int8_t kPatternPolicyCorrected = 1;
constexpr int8_t kPatternPolicyException = 2;
constexpr int8_t kPatternPolicyV42 = 4;

struct PatternPolicy {
    // EXCEPTION: a value that the new parser rejects and the LEGACY parser accepts raises
    // INCONSISTENT_BEHAVIOR_CROSS_VERSION.PARSE_DATETIME_BY_NEW_PARSER (DateTimeFormatterHelper.checkParsedDiff)
    bool exception = false;
    // Spark 4.2: its error classes, and F as the aligned week of month (JDK 21)
    bool v42 = false;
};

StatusOr<PatternPolicy> read_pattern_policy(FunctionContext* context, const Columns& columns, size_t index) {
    ColumnPtr constant;
    if (index < columns.size() && columns[index] != nullptr && columns[index]->is_constant()) {
        constant = columns[index];
    } else if (context != nullptr) {
        ColumnPtr from_context = context->get_constant_column(static_cast<int>(index));
        if (from_context != nullptr && from_context->is_constant()) {
            constant = std::move(from_context);
        }
    }
    if (constant == nullptr) {
        return Status::InternalError("spark time parser policy argument must be a constant column");
    }
    const ColumnPtr& data = down_cast<const ConstColumn*>(constant.get())->data_column();
    if (data->only_null() || data->is_null(0)) {
        return Status::InternalError("spark time parser policy argument must not be NULL");
    }
    const int8_t raw = data->get(0).get<int8_t>();
    const int8_t policy = raw & 3;
    if (policy != kPatternPolicyCorrected && policy != kPatternPolicyException) {
        return Status::InternalError("unknown spark time parser policy " + std::to_string(raw));
    }
    return PatternPolicy{policy == kPatternPolicyException, (raw & kPatternPolicyV42) != 0};
}

Status spark_date_error(FunctionContext* context, const std::string& message) {
    if (context != nullptr) {
        context->set_error(message.c_str());
    }
    return Status::InvalidArgument(message);
}

constexpr std::string_view kPatternGuide =
        "You can form a valid datetime pattern with the guide from "
        "'https://spark.apache.org/docs/latest/sql-ref-datetime-pattern.html'.";

// The error of a pattern that DateTimeFormatter rejects: when SimpleDateFormat accepts it, Spark reports the upgrade
// (checkLegacyFormatter), otherwise the DateTimeFormatter error, with the 4.2 error classes.
Status dtf_pattern_error(FunctionContext* context, std::string_view pattern, const spark_dtf::PatternError& error,
                         bool v42) {
    CompiledPattern legacy;
    const std::string text(pattern);
    if (compile_pattern(pattern, &legacy).ok()) {
        return spark_date_error(
                context,
                "[INCONSISTENT_BEHAVIOR_CROSS_VERSION.DATETIME_PATTERN_RECOGNITION] You may get a different result "
                "due to the upgrading to Spark >= 3.0: Fail to recognize '" +
                        text +
                        "' pattern in the DateTimeFormatter. 1) You can set \"spark.sql.legacy.timeParserPolicy\" "
                        "to \"LEGACY\" to restore the behavior before Spark 3.0. 2) " +
                        std::string(kPatternGuide));
    }
    if (!v42) {
        return spark_date_error(context, error.java_message);
    }
    switch (error.kind) {
    case spark_dtf::PatternErrorKind::WEEK_BASED:
        return spark_date_error(context,
                                "[INCONSISTENT_BEHAVIOR_CROSS_VERSION.DATETIME_WEEK_BASED_PATTERN] You may get a "
                                "different result due to the upgrading to Spark >= 3.0: All week-based patterns are "
                                "unsupported since Spark 3.0, detected week-based character: " +
                                        error.detail + ". Please use the SQL function EXTRACT instead.");
    case spark_dtf::PatternErrorKind::ILLEGAL_CHARACTER:
        return spark_date_error(context, "[INVALID_DATETIME_PATTERN.ILLEGAL_CHARACTER] Unrecognized datetime "
                                         "pattern: " +
                                                 text + ". Illegal pattern character found in datetime pattern: " +
                                                 error.detail + ". Please provide legal character.");
    case spark_dtf::PatternErrorKind::LENGTH:
        return spark_date_error(context, "[INVALID_DATETIME_PATTERN.LENGTH] Unrecognized datetime pattern: " +
                                                 error.detail + ". Too many letters in datetime pattern: " +
                                                 error.detail + ". Please reduce pattern length.");
    default:
        return spark_date_error(context, "[INVALID_DATETIME_PATTERN.WITH_SUGGESTION] Unrecognized datetime pattern: '" +
                                                 text + "'. " + std::string(kPatternGuide));
    }
}

StatusOr<std::shared_ptr<const spark_dtf::Pattern>> get_dtf_pattern(FunctionContext* context, std::string_view text,
                                                                    bool parsing, bool v42) {
    spark_dtf::PatternError error;
    auto compiled = spark_dtf::compile_cached(text, parsing, &error);
    if (compiled == nullptr) {
        return dtf_pattern_error(context, text, error, v42);
    }
    return compiled;
}

// Compiles a constant pattern before any row (Spark builds and validates the formatter eagerly).
StatusOr<std::shared_ptr<const spark_dtf::Pattern>> compile_constant_dtf_pattern(
        FunctionContext* context, const ColumnPtr& pattern_column, const ColumnViewer<TYPE_VARCHAR>& patterns,
        bool parsing, bool v42) {
    if (!pattern_column->is_constant() || patterns.is_null(0)) {
        return std::shared_ptr<const spark_dtf::Pattern>(nullptr);
    }
    return get_dtf_pattern(context, to_view(patterns.value(0)), parsing, v42);
}

// ANSI: DateTimeParseException wrapped as CANNOT_PARSE_TIMESTAMP (QueryExecutionErrors.ansiDateTimeParseError).
Status dtf_unparseable_error(FunctionContext* context, const Slice& value, const spark_dtf::ParseResult& result,
                             bool v42, bool date_function) {
    std::string message = "[CANNOT_PARSE_TIMESTAMP] Text '" + value.to_string() + "' could not be parsed";
    if (result.unparsed_text) {
        message += ", unparsed text found at index " + std::to_string(result.error_index);
    } else if (!result.resolve_failed) {
        message += " at index " + std::to_string(result.error_index);
    }
    message += ". ";
    if (v42) {
        message += date_function ? "Use `try_to_date` to tolerate invalid input string and return NULL instead."
                                 : "Use `try_to_timestamp` to tolerate invalid input string and return NULL instead.";
    } else {
        message += "If necessary set \"spark.sql.ansi.enabled\" to \"false\" to bypass this error.";
    }
    return spark_date_error(context, message);
}

// EXCEPTION: the new parser rejected `value`; Spark raises when the LEGACY parser (SimpleDateFormat, lenient off)
// accepts it, whatever the ANSI mode (try_to_timestamp included).
Status dtf_check_legacy(FunctionContext* context, std::string_view pattern, const Slice& value,
                        const cctz::time_zone& timezone, const CenturyDefaults& century) {
    auto legacy = get_pattern(pattern);
    if (!legacy.ok()) {
        return Status::OK();
    }
    ParseResult parsed;
    if (!parse_datetime(to_view(value), *legacy.value(), timezone, century, &parsed)) {
        return Status::OK();
    }
    return spark_date_error(
            context,
            "[INCONSISTENT_BEHAVIOR_CROSS_VERSION.PARSE_DATETIME_BY_NEW_PARSER] You may get a different result due "
            "to the upgrading to Spark >= 3.0: Fail to parse '" +
                    value.to_string() +
                    "' in the new parser. You can set \"spark.sql.legacy.timeParserPolicy\" to \"LEGACY\" to restore "
                    "the behavior before Spark 3.0, or set to \"CORRECTED\" and treat it as an invalid datetime "
                    "string.");
}

enum class DtfOutput { DATE, DATETIME, SECONDS };

// spark_to_date/spark_to_timestamp/spark_unix_timestamp(value, pattern, policy, eval_mode) under CORRECTED or
// EXCEPTION. The mode only decides what a value the new parser rejects gives: NULL, or CANNOT_PARSE_TIMESTAMP.
template <LogicalType ResultType, DtfOutput Output>
StatusOr<ColumnPtr> dtf_parse_function(FunctionContext* context, const Columns& columns) {
    ASSIGN_OR_RETURN(const PatternPolicy policy, read_pattern_policy(context, columns, 2));
    ASSIGN_OR_RETURN(const SparkEvalMode mode, spark_eval_mode(context, columns, 3));
    const cctz::time_zone timezone = session_timezone(context);
    const CenturyDefaults century = current_century_defaults();
    ColumnViewer<TYPE_VARCHAR> values(columns[0]);
    ColumnViewer<TYPE_VARCHAR> patterns(columns[1]);
    const auto [all_const, num_rows] = ColumnHelper::num_packed_rows(columns);

    ASSIGN_OR_RETURN(auto constant_pattern,
                     compile_constant_dtf_pattern(context, columns[1], patterns, true, policy.v42));

    ColumnBuilder<ResultType> builder(num_rows);
    for (size_t row = 0; row < num_rows; ++row) {
        if (values.is_null(row) || patterns.is_null(row)) {
            builder.append_null();
            continue;
        }
        const std::string_view pattern_text = to_view(patterns.value(row));
        std::shared_ptr<const spark_dtf::Pattern> pattern = constant_pattern;
        if (pattern == nullptr) {
            ASSIGN_OR_RETURN(pattern, get_dtf_pattern(context, pattern_text, true, policy.v42));
        }
        const Slice value = values.value(row);
        spark_dtf::ParseResult parsed;
        bool out_of_range = false;
        if (!spark_dtf::parse(to_view(value), *pattern, timezone, &parsed, &out_of_range)) {
            if (!out_of_range) {
                if (policy.exception) {
                    RETURN_IF_ERROR(dtf_check_legacy(context, pattern_text, value, timezone, century));
                }
                if (mode == SparkEvalMode::ANSI) {
                    return dtf_unparseable_error(context, value, parsed, policy.v42, Output == DtfOutput::DATE);
                }
            }
            // a value outside the DATETIME years has a value in Spark: NULL here (documented difference)
            builder.append_null();
            continue;
        }
        if constexpr (Output == DtfOutput::DATE) {
            builder.append(DateValue::create(parsed.year, parsed.month, parsed.day));
        } else if constexpr (Output == DtfOutput::DATETIME) {
            builder.append(TimestampValue::create(parsed.year, parsed.month, parsed.day, parsed.hour, parsed.minute,
                                                  parsed.second, parsed.microsecond));
        } else {
            // Spark parses to microseconds and divides by MICROS_PER_SECOND with Long division
            builder.append((parsed.epoch_seconds * 1000000LL + parsed.microsecond) / 1000000LL);
        }
    }
    return builder.build(all_const);
}
} // namespace

// TimestampFormatter.defaultPattern, the pattern of the one argument unix_timestamp/to_unix_timestamp and of
// from_unixtime without a format.
constexpr std::string_view kSparkDefaultTimestampPattern = "yyyy-MM-dd HH:mm:ss";

// The instant Spark associates with a session wall clock TIMESTAMP: ZonedDateTime.ofLocal with no preferred
// offset. In an overlap that is the earlier offset; in a gap the wall clock moves forward by the length of the
// gap, i.e. the pre-transition offset is applied. cctz's civil_lookup::pre is that instant for UNIQUE, SKIPPED
// and REPEATED alike (cctz::convert returns `trans` for SKIPPED, which is the DATE rule below, not this one).
// Asia/Shanghai: 1986-05-04 02:30 (gap) -> 515529000, 1986-09-14 01:30 (overlap) -> 527013000.
int64_t spark_wall_clock_epoch_seconds(const cctz::civil_second& civil, const cctz::time_zone& timezone) {
    return timezone.lookup(civil).pre.time_since_epoch().count();
}

// LocalDate.atStartOfDay(zone): midnight, the end of the gap when midnight is skipped (Asia/Shanghai
// 1940-06-01 starts at 01:00 -> -933667200), the earlier offset when it repeats. That is cctz::convert.
int64_t spark_start_of_day_epoch_seconds(int year, int month, int day, const cctz::time_zone& timezone) {
    return cctz::convert(cctz::civil_second(year, month, day, 0, 0, 0), timezone).time_since_epoch().count();
}

// DATETIME covers the years 1..9999; one day of margin on each side is more than any UTC offset.
constexpr int64_t kMinFromUnixtimeSeconds = -62135596800LL - 86400;
constexpr int64_t kMaxFromUnixtimeSeconds = 253402300799LL + 86400;
// spark_date_format(DATETIME, pattern, policy) and spark_from_unixtime(BIGINT, pattern, policy) under CORRECTED or
// EXCEPTION. Formatting a DATETIME never fails in DateTimeFormatter, so EXCEPTION formats like CORRECTED.
template <LogicalType InputType>
static StatusOr<ColumnPtr> dtf_format_function(FunctionContext* context, const Columns& columns) {
    ASSIGN_OR_RETURN(const PatternPolicy policy, read_pattern_policy(context, columns, 2));
    const cctz::time_zone timezone = session_timezone(context);
    ColumnViewer<InputType> values(columns[0]);
    ColumnViewer<TYPE_VARCHAR> patterns(columns[1]);
    const auto [all_const, num_rows] = ColumnHelper::num_packed_rows(columns);

    ASSIGN_OR_RETURN(auto constant_pattern,
                     compile_constant_dtf_pattern(context, columns[1], patterns, false, policy.v42));

    ColumnBuilder<TYPE_VARCHAR> builder(num_rows);
    std::string text;
    for (size_t row = 0; row < num_rows; ++row) {
        if (values.is_null(row) || patterns.is_null(row)) {
            builder.append_null();
            continue;
        }
        std::shared_ptr<const spark_dtf::Pattern> pattern = constant_pattern;
        if (pattern == nullptr) {
            ASSIGN_OR_RETURN(pattern, get_dtf_pattern(context, to_view(patterns.value(row)), false, policy.v42));
        }
        int year = 0;
        int month = 0;
        int day = 0;
        int hour = 0;
        int minute = 0;
        int second = 0;
        int microsecond = 0;
        if constexpr (InputType == TYPE_DATETIME) {
            const TimestampValue timestamp = values.value(row);
            if (!timestamp.is_valid()) {
                builder.append_null();
                continue;
            }
            timestamp.to_timestamp(&year, &month, &day, &hour, &minute, &second, &microsecond);
        } else {
            // from_unixtime: the instant in the session time zone, NULL outside the DATETIME years
            const int64_t epoch_seconds = values.value(row);
            if (epoch_seconds < kMinFromUnixtimeSeconds || epoch_seconds > kMaxFromUnixtimeSeconds) {
                builder.append_null();
                continue;
            }
            const cctz::civil_second civil =
                    cctz::convert(cctz::time_point<cctz::seconds>(cctz::seconds(epoch_seconds)), timezone);
            if (civil.year() < 1 || civil.year() > 9999) {
                builder.append_null();
                continue;
            }
            year = static_cast<int>(civil.year());
            month = civil.month();
            day = civil.day();
            hour = civil.hour();
            minute = civil.minute();
            second = civil.second();
        }
        spark_dtf::format(*pattern, year, month, day, hour, minute, second, microsecond, timezone, policy.v42, &text);
        builder.append(Slice(text.data(), text.size()));
    }
    return builder.build(all_const);
}

StatusOr<ColumnPtr> SparkDateFunctions::date_format(FunctionContext* context, const Columns& columns) {
    if (columns.size() == 3) {
        return dtf_format_function<TYPE_DATETIME>(context, columns);
    }
    if (columns.size() != 2) {
        return Status::InvalidArgument("spark_date_format requires 2 arguments");
    }
    const cctz::time_zone timezone = session_timezone(context);
    ColumnViewer<TYPE_DATETIME> values(columns[0]);
    ColumnViewer<TYPE_VARCHAR> patterns(columns[1]);
    const auto [all_const, num_rows] = ColumnHelper::num_packed_rows(columns);

    auto constant_pattern = compile_constant_pattern(columns[1], patterns);
    if (!constant_pattern.ok()) {
        return constant_pattern.status();
    }

    ColumnBuilder<TYPE_VARCHAR> builder(num_rows);
    std::string text;
    for (size_t row = 0; row < num_rows; ++row) {
        if (values.is_null(row) || patterns.is_null(row)) {
            builder.append_null();
            continue;
        }
        std::shared_ptr<const CompiledPattern> pattern = constant_pattern.value();
        if (pattern == nullptr) {
            auto compiled = get_pattern(to_view(patterns.value(row)));
            if (!compiled.ok()) {
                return compiled.status();
            }
            pattern = compiled.value();
        }
        const TimestampValue timestamp = values.value(row);
        if (!timestamp.is_valid()) {
            builder.append_null();
            continue;
        }
        int year = 0;
        int month = 0;
        int day = 0;
        int hour = 0;
        int minute = 0;
        int second = 0;
        int microsecond = 0;
        timestamp.to_timestamp(&year, &month, &day, &hour, &minute, &second, &microsecond);
        const DateTimeValue datetime(TIME_DATETIME, year, month, day, hour, minute, second, microsecond);
        format_datetime(*pattern, datetime, timezone, &text);
        builder.append(Slice(text.data(), text.size()));
    }
    return builder.build(all_const);
}

StatusOr<ColumnPtr> SparkDateFunctions::to_date(FunctionContext* context, const Columns& columns) {
    if (columns.size() == 4) {
        return dtf_parse_function<TYPE_DATE, DtfOutput::DATE>(context, columns);
    }
    if (columns.size() != 2 && columns.size() != 3) {
        return Status::InvalidArgument("spark_to_date requires 2 or 3 arguments");
    }
    ASSIGN_OR_RETURN(const SparkEvalMode mode, spark_eval_mode_or_legacy(context, columns, 2));
    const cctz::time_zone timezone = session_timezone(context);
    const CenturyDefaults century = current_century_defaults();
    ColumnViewer<TYPE_VARCHAR> values(columns[0]);
    ColumnViewer<TYPE_VARCHAR> patterns(columns[1]);
    const auto [all_const, num_rows] = ColumnHelper::num_packed_rows(columns);

    auto constant_pattern = compile_constant_pattern(columns[1], patterns);
    if (!constant_pattern.ok()) {
        return constant_pattern.status();
    }

    ColumnBuilder<TYPE_DATE> builder(num_rows);
    for (size_t row = 0; row < num_rows; ++row) {
        if (values.is_null(row) || patterns.is_null(row)) {
            builder.append_null();
            continue;
        }
        std::shared_ptr<const CompiledPattern> pattern = constant_pattern.value();
        if (pattern == nullptr) {
            auto compiled = get_pattern(to_view(patterns.value(row)));
            if (!compiled.ok()) {
                return compiled.status();
            }
            pattern = compiled.value();
        }
        ParseResult parsed;
        if (!parse_datetime(to_view(values.value(row)), *pattern, timezone, century, &parsed)) {
            if (mode == SparkEvalMode::ANSI) {
                return spark_unparseable_timestamp_error(context, values.value(row));
            }
            builder.append_null();
            continue;
        }
        builder.append(DateValue::create(parsed.wall.year, parsed.wall.month, parsed.wall.day));
    }
    return builder.build(all_const);
}

StatusOr<ColumnPtr> SparkDateFunctions::to_timestamp(FunctionContext* context, const Columns& columns) {
    if (columns.size() == 4) {
        return dtf_parse_function<TYPE_DATETIME, DtfOutput::DATETIME>(context, columns);
    }
    if (columns.size() != 2 && columns.size() != 3) {
        return Status::InvalidArgument("spark_to_timestamp requires 2 or 3 arguments");
    }
    ASSIGN_OR_RETURN(const SparkEvalMode mode, spark_eval_mode_or_legacy(context, columns, 2));
    const cctz::time_zone timezone = session_timezone(context);
    const CenturyDefaults century = current_century_defaults();
    ColumnViewer<TYPE_VARCHAR> values(columns[0]);
    ColumnViewer<TYPE_VARCHAR> patterns(columns[1]);
    const auto [all_const, num_rows] = ColumnHelper::num_packed_rows(columns);

    auto constant_pattern = compile_constant_pattern(columns[1], patterns);
    if (!constant_pattern.ok()) {
        return constant_pattern.status();
    }

    ColumnBuilder<TYPE_DATETIME> builder(num_rows);
    for (size_t row = 0; row < num_rows; ++row) {
        if (values.is_null(row) || patterns.is_null(row)) {
            builder.append_null();
            continue;
        }
        std::shared_ptr<const CompiledPattern> pattern = constant_pattern.value();
        if (pattern == nullptr) {
            auto compiled = get_pattern(to_view(patterns.value(row)));
            if (!compiled.ok()) {
                return compiled.status();
            }
            pattern = compiled.value();
        }
        ParseResult parsed;
        if (!parse_datetime(to_view(values.value(row)), *pattern, timezone, century, &parsed)) {
            if (mode == SparkEvalMode::ANSI) {
                return spark_unparseable_timestamp_error(context, values.value(row));
            }
            builder.append_null();
            continue;
        }
        builder.append(TimestampValue::create(parsed.wall.year, parsed.wall.month, parsed.wall.day, parsed.wall.hour,
                                              parsed.wall.minute, parsed.wall.second, parsed.wall.microsecond));
    }
    return builder.build(all_const);
}

StatusOr<ColumnPtr> SparkDateFunctions::unix_timestamp(FunctionContext* context, const Columns& columns) {
    if (columns.size() == 4) {
        return dtf_parse_function<TYPE_BIGINT, DtfOutput::SECONDS>(context, columns);
    }
    if (columns.size() != 2 && columns.size() != 3) {
        return Status::InvalidArgument("spark_unix_timestamp requires 2 or 3 arguments");
    }
    ASSIGN_OR_RETURN(const SparkEvalMode mode, spark_eval_mode_or_legacy(context, columns, 2));
    const cctz::time_zone timezone = session_timezone(context);
    const CenturyDefaults century = current_century_defaults();
    ColumnViewer<TYPE_VARCHAR> values(columns[0]);
    ColumnViewer<TYPE_VARCHAR> patterns(columns[1]);
    const auto [all_const, num_rows] = ColumnHelper::num_packed_rows(columns);

    auto constant_pattern = compile_constant_pattern(columns[1], patterns);
    if (!constant_pattern.ok()) {
        return constant_pattern.status();
    }

    ColumnBuilder<TYPE_BIGINT> builder(num_rows);
    for (size_t row = 0; row < num_rows; ++row) {
        if (values.is_null(row) || patterns.is_null(row)) {
            builder.append_null();
            continue;
        }
        std::shared_ptr<const CompiledPattern> pattern = constant_pattern.value();
        if (pattern == nullptr) {
            auto compiled = get_pattern(to_view(patterns.value(row)));
            if (!compiled.ok()) {
                return compiled.status();
            }
            pattern = compiled.value();
        }
        ParseResult parsed;
        if (!parse_datetime(to_view(values.value(row)), *pattern, timezone, century, &parsed)) {
            if (mode == SparkEvalMode::ANSI) {
                return spark_unparseable_timestamp_error(context, values.value(row));
            }
            builder.append_null();
            continue;
        }
        const int64_t microseconds =
                parsed.epoch_seconds * 1000000LL + static_cast<int64_t>(parsed.wall.microsecond);
        // Spark parses to microseconds and divides by MICROS_PER_SECOND using Long division.
        builder.append(microseconds / 1000000LL);
    }
    return builder.build(all_const);
}

StatusOr<ColumnPtr> SparkDateFunctions::unix_timestamp_datetime(FunctionContext* context, const Columns& columns) {
    if (columns.size() != 1) {
        return Status::InvalidArgument("spark_unix_timestamp(DATETIME) requires 1 argument");
    }
    const cctz::time_zone timezone = session_timezone(context);
    ColumnViewer<TYPE_DATETIME> values(columns[0]);
    const size_t num_rows = columns[0]->size();
    const bool all_const = ColumnHelper::is_all_const(columns);
    ColumnBuilder<TYPE_BIGINT> builder(num_rows);
    for (size_t row = 0; row < num_rows; ++row) {
        if (values.is_null(row)) {
            builder.append_null();
            continue;
        }
        int year = 0;
        int month = 0;
        int day = 0;
        int hour = 0;
        int minute = 0;
        int second = 0;
        int microsecond = 0;
        values.value(row).to_timestamp(&year, &month, &day, &hour, &minute, &second, &microsecond);
        // Spark: Math.floorDiv(micros, MICROS_PER_SECOND). The fraction is non-negative, so it is the epoch second.
        builder.append(spark_wall_clock_epoch_seconds(cctz::civil_second(year, month, day, hour, minute, second),
                                                      timezone));
    }
    return builder.build(all_const);
}

StatusOr<ColumnPtr> SparkDateFunctions::unix_timestamp_date(FunctionContext* context, const Columns& columns) {
    if (columns.size() != 1) {
        return Status::InvalidArgument("spark_unix_timestamp(DATE) requires 1 argument");
    }
    const cctz::time_zone timezone = session_timezone(context);
    ColumnViewer<TYPE_DATE> values(columns[0]);
    const size_t num_rows = columns[0]->size();
    const bool all_const = ColumnHelper::is_all_const(columns);
    ColumnBuilder<TYPE_BIGINT> builder(num_rows);
    for (size_t row = 0; row < num_rows; ++row) {
        if (values.is_null(row)) {
            builder.append_null();
            continue;
        }
        int year = 0;
        int month = 0;
        int day = 0;
        values.value(row).to_date(&year, &month, &day);
        builder.append(spark_start_of_day_epoch_seconds(year, month, day, timezone));
    }
    return builder.build(all_const);
}

// CAST(TIMESTAMP AS TINYINT/SMALLINT/INT/BIGINT) of the Spark dialect (phase 1, V1). The number of seconds is
// Math.floorDiv(micros, 1000000) of the session wall clock, exactly the value of unix_timestamp(DATETIME)
// (the same pre-transition rule in a DST gap or overlap, checked against Spark 3.5.2/4.2.0 for Asia/Shanghai:
// 1986-05-04 02:30 -> 515529000, 1986-09-14 01:30 -> 527013000, 1940-06-01 00:30 -> -933665400). A DATETIME
// fraction is never negative, so the whole second wall clock alone gives the floor.
// null_on_overflow=false (Spark 3.5): the low bits of the target width. true (Spark 4.2): NULL when the seconds
// do not fit. BIGINT has no overflow. A NULL argument gives NULL. See spark_dialect_kernels.h.
template <LogicalType Type>
StatusOr<ColumnPtr> SparkDateFunctions::timestamp_to_integral(FunctionContext* context, const Columns& columns) {
    if (columns.size() != 2) {
        return Status::InvalidArgument("spark_timestamp_to_integral requires 2 arguments");
    }
    using CppType = RunTimeCppType<Type>;
    const cctz::time_zone timezone = session_timezone(context);
    ColumnViewer<TYPE_DATETIME> values(columns[0]);
    ColumnViewer<TYPE_BOOLEAN> null_on_overflow(columns[1]);
    const bool all_const = columns[0]->is_constant() && columns[1]->is_constant();
    const size_t num_rows = columns[0]->size();
    ColumnBuilder<Type> builder(num_rows);
    for (size_t row = 0; row < num_rows; ++row) {
        if (values.is_null(row) || null_on_overflow.is_null(row)) {
            builder.append_null();
            continue;
        }
        int year = 0;
        int month = 0;
        int day = 0;
        int hour = 0;
        int minute = 0;
        int second = 0;
        int microsecond = 0;
        values.value(row).to_timestamp(&year, &month, &day, &hour, &minute, &second, &microsecond);
        const int64_t seconds = spark_wall_clock_epoch_seconds(
                cctz::civil_second(year, month, day, hour, minute, second), timezone);
        CppType value{};
        if (!spark_kernels::timestamp_seconds_to_integral<CppType>(seconds, null_on_overflow.value(row), &value)) {
            builder.append_null();
            continue;
        }
        builder.append(value);
    }
    return builder.build(all_const);
}

StatusOr<ColumnPtr> SparkDateFunctions::timestamp_to_micros(FunctionContext* context, const Columns& columns) {
    if (columns.size() != 1) {
        return Status::InvalidArgument("spark_timestamp_to_micros requires 1 argument");
    }
    const cctz::time_zone timezone = session_timezone(context);
    ColumnViewer<TYPE_DATETIME> values(columns[0]);
    const size_t num_rows = columns[0]->size();
    ColumnBuilder<TYPE_BIGINT> builder(num_rows);
    for (size_t row = 0; row < num_rows; ++row) {
        if (values.is_null(row)) {
            builder.append_null();
            continue;
        }
        int year = 0;
        int month = 0;
        int day = 0;
        int hour = 0;
        int minute = 0;
        int second = 0;
        int microsecond = 0;
        values.value(row).to_timestamp(&year, &month, &day, &hour, &minute, &second, &microsecond);
        // the seconds of years 1..9999 are within +/-2.6e11, so the microseconds fit a BIGINT
        const int64_t seconds = spark_wall_clock_epoch_seconds(
                cctz::civil_second(year, month, day, hour, minute, second), timezone);
        builder.append(seconds * 1000000 + microsecond);
    }
    return builder.build(columns[0]->is_constant());
}

template StatusOr<ColumnPtr> SparkDateFunctions::timestamp_to_integral<TYPE_TINYINT>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> SparkDateFunctions::timestamp_to_integral<TYPE_SMALLINT>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> SparkDateFunctions::timestamp_to_integral<TYPE_INT>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> SparkDateFunctions::timestamp_to_integral<TYPE_BIGINT>(FunctionContext*, const Columns&);

StatusOr<ColumnPtr> SparkDateFunctions::unix_timestamp_default_format(FunctionContext* context,
                                                                     const Columns& columns) {
    if (columns.size() != 1 && columns.size() != 2) {
        return Status::InvalidArgument("spark_unix_timestamp(VARCHAR) requires 1 or 2 arguments");
    }
    // UnixTimestamp(child) in Spark is UnixTimestamp(child, Literal(defaultPattern)).
    Columns arguments{columns[0], ColumnHelper::create_const_column<TYPE_VARCHAR>(
                                          Slice(kSparkDefaultTimestampPattern.data(),
                                                kSparkDefaultTimestampPattern.size()),
                                          columns[0]->size())};
    if (columns.size() == 2) {
        arguments.push_back(columns[1]);
    }
    return unix_timestamp(context, arguments);
}

// from_unixtime(seconds[, pattern]): the instant rendered in the session time zone with the SimpleDateFormat
// pattern (LEGACY). Negative seconds are ordinary instants (-28860 -> 1969-12-31 23:59:00 in Asia/Shanghai).
// Outside the DATETIME years 1..9999 the result is NULL; Spark prints a 5 digit or BC year there (accepted
// difference, to be documented).
StatusOr<ColumnPtr> SparkDateFunctions::from_unixtime(FunctionContext* context, const Columns& columns) {
    if (columns.size() == 3) {
        return dtf_format_function<TYPE_BIGINT>(context, columns);
    }
    if (columns.size() != 1 && columns.size() != 2) {
        return Status::InvalidArgument("spark_from_unixtime requires 1 or 2 arguments");
    }
    Columns arguments = columns;
    if (arguments.size() == 1) {
        arguments.emplace_back(ColumnHelper::create_const_column<TYPE_VARCHAR>(
                Slice(kSparkDefaultTimestampPattern.data(), kSparkDefaultTimestampPattern.size()),
                columns[0]->size()));
    }
    const cctz::time_zone timezone = session_timezone(context);
    ColumnViewer<TYPE_BIGINT> seconds(arguments[0]);
    ColumnViewer<TYPE_VARCHAR> patterns(arguments[1]);
    const size_t num_rows = columns[0]->size();
    const bool all_const = ColumnHelper::is_all_const(arguments);

    auto constant_pattern = compile_constant_pattern(arguments[1], patterns);
    if (!constant_pattern.ok()) {
        return constant_pattern.status();
    }

    ColumnBuilder<TYPE_VARCHAR> builder(num_rows);
    std::string text;
    for (size_t row = 0; row < num_rows; ++row) {
        if (seconds.is_null(row) || patterns.is_null(row)) {
            builder.append_null();
            continue;
        }
        std::shared_ptr<const CompiledPattern> pattern = constant_pattern.value();
        if (pattern == nullptr) {
            auto compiled = get_pattern(to_view(patterns.value(row)));
            if (!compiled.ok()) {
                return compiled.status();
            }
            pattern = compiled.value();
        }
        const int64_t epoch_seconds = seconds.value(row);
        if (epoch_seconds < kMinFromUnixtimeSeconds || epoch_seconds > kMaxFromUnixtimeSeconds) {
            builder.append_null();
            continue;
        }
        const cctz::civil_second civil =
                cctz::convert(cctz::time_point<cctz::seconds>(cctz::seconds(epoch_seconds)), timezone);
        if (civil.year() < 1 || civil.year() > 9999) {
            builder.append_null();
            continue;
        }
        const DateTimeValue datetime(TIME_DATETIME, static_cast<int>(civil.year()), civil.month(), civil.day(),
                                     civil.hour(), civil.minute(), civil.second(), 0);
        format_datetime(*pattern, datetime, timezone, &text);
        builder.append(Slice(text.data(), text.size()));
    }
    return builder.build(all_const);
}
// Spark 3.5.2 months_between(timestamp1, timestamp2[, roundOff]), see DateTimeUtils.monthsBetween.
//
// The wall clock fields of the two DATETIME arguments are used as they are: Spark derives them from the
// microseconds and the session time zone, and parsing a TIMESTAMP in that same zone already produces these
// fields, so no further time zone conversion is needed here.
//
// The whole months between the two dates are counted first:
//
//   months      = year * 12 + month
//   monthDiff   = months1 - months2
//
// The result is monthDiff when the day of month is equal, or when both dates are the last day of their
// month (Spark's splitDate reports daysToMonthEnd == 0 for such a date). Otherwise the day difference and
// the time of day are folded into the fraction of a 31 day month:
//
//   secondsDiff = (day1 - day2) * 86400 + secondsOfDay1 - secondsOfDay2
//   diff        = monthDiff + secondsDiff / (31 * 86400)
//
// The time of day keeps whole seconds only: Spark's MICROSECONDS.toSeconds on the non-negative remainder
// of the day truncates the microseconds, so they are dropped rather than rounded.
//
// roundOff = true (the default of the two argument form) rounds the result like
// Java Math.round(diff * 1e8) / 1e8. Math.round is floor(x + 0.5), which rounds a negative half up to
// zero instead of away from zero, so std::floor is used with the exact same operation order. With
// roundOff = false the unrounded double is returned.
//
// A NULL in any argument (roundOff included) and an invalid timestamp yield NULL.
StatusOr<ColumnPtr> SparkDateFunctions::months_between(FunctionContext* context, const Columns& columns) {
    if (columns.size() != 2 && columns.size() != 3) {
        return Status::InvalidArgument("spark_months_between requires 2 or 3 arguments");
    }
    ColumnViewer<TYPE_DATETIME> left(columns[0]);
    ColumnViewer<TYPE_DATETIME> right(columns[1]);
    const bool has_round_off = columns.size() == 3;
    std::optional<ColumnViewer<TYPE_BOOLEAN>> round_off;
    if (has_round_off) {
        round_off.emplace(columns[2]);
    }
    const auto [all_const, num_rows] = ColumnHelper::num_packed_rows(columns);

    ColumnBuilder<TYPE_DOUBLE> builder(num_rows);
    for (size_t row = 0; row < num_rows; ++row) {
        if (left.is_null(row) || right.is_null(row) || (has_round_off && round_off->is_null(row))) {
            builder.append_null();
            continue;
        }
        const TimestampValue timestamp1 = left.value(row);
        const TimestampValue timestamp2 = right.value(row);
        if (!timestamp1.is_valid() || !timestamp2.is_valid()) {
            builder.append_null();
            continue;
        }
        int year1 = 0;
        int month1 = 0;
        int day1 = 0;
        int hour1 = 0;
        int minute1 = 0;
        int second1 = 0;
        int microsecond1 = 0;
        timestamp1.to_timestamp(&year1, &month1, &day1, &hour1, &minute1, &second1, &microsecond1);
        int year2 = 0;
        int month2 = 0;
        int day2 = 0;
        int hour2 = 0;
        int minute2 = 0;
        int second2 = 0;
        int microsecond2 = 0;
        timestamp2.to_timestamp(&year2, &month2, &day2, &hour2, &minute2, &second2, &microsecond2);

        const double month_diff = static_cast<double>((year1 * 12 + month1) - (year2 * 12 + month2));
        const int days_to_month_end1 = days_in_month(year1, month1) - day1;
        const int days_to_month_end2 = days_in_month(year2, month2) - day2;

        double diff = month_diff;
        if (day1 != day2 && (days_to_month_end1 != 0 || days_to_month_end2 != 0)) {
            const int64_t seconds_in_day1 =
                    static_cast<int64_t>(hour1) * 3600 + static_cast<int64_t>(minute1) * 60 + second1;
            const int64_t seconds_in_day2 =
                    static_cast<int64_t>(hour2) * 3600 + static_cast<int64_t>(minute2) * 60 + second2;
            const int64_t seconds_diff =
                    (static_cast<int64_t>(day1) - day2) * 86400 + seconds_in_day1 - seconds_in_day2;
            constexpr int64_t kSecondsInMonth = 31 * 86400;
            diff = month_diff + static_cast<double>(seconds_diff) / static_cast<double>(kSecondsInMonth);
        }

        if (!has_round_off || round_off->value(row)) {
            diff = std::floor(diff * 1e8 + 0.5) / 1e8;
        }
        builder.append(diff);
    }
    return builder.build(all_const);
}

StatusOr<ColumnPtr> SparkDateFunctions::make_date(FunctionContext* context, const Columns& columns) {
    if (columns.size() != 4) {
        return Status::InvalidArgument("spark_make_date requires 4 arguments");
    }
    ASSIGN_OR_RETURN(const SparkEvalMode mode, spark_eval_mode_or_legacy(context, columns, 3));
    ColumnViewer<TYPE_INT> years(columns[0]);
    ColumnViewer<TYPE_INT> months(columns[1]);
    ColumnViewer<TYPE_INT> days(columns[2]);
    const size_t num_rows = columns[0]->size();
    ColumnBuilder<TYPE_DATE> builder(static_cast<int32_t>(num_rows));
    auto field_error = [&](const std::string& field, int value) -> Status {
        const std::string message =
                "[DATETIME_FIELD_OUT_OF_BOUNDS] Invalid value for " + field + ": " + std::to_string(value);
        context->set_error(message.c_str());
        return Status::InvalidArgument(message);
    };
    for (size_t row = 0; row < num_rows; ++row) {
        if (years.is_null(row) || months.is_null(row) || days.is_null(row)) {
            builder.append_null();
            continue;
        }
        const int year = years.value(row);
        const int month = months.value(row);
        const int day = days.value(row);
        // The field Spark's LocalDate.of rejects, if any. The error is only built in ANSI mode: in LEGACY and
        // TRY the row is NULL, and a set_error there would leave a stale message on the context (and make an
        // enclosing conditional of an ANSI statement repeat its evaluation for nothing).
        const char* invalid_field = nullptr;
        int invalid_value = 0;
        if (month < 1 || month > 12) {
            invalid_field = "MonthOfYear";
            invalid_value = month;
        } else if (day < 1 || day > days_in_month(year, month)) {
            invalid_field = "DayOfMonth";
            invalid_value = day;
        } else if (year < 0 || year > 9999) {
            // Spark accepts the year 0 (make_date(0, 1, 1) is a date on Spark 3.5.2 and 4.2.0, measured) and a
            // DATE can hold 0000-01-01; the years outside 0..9999 cannot be stored.
            invalid_field = "Year";
            invalid_value = year;
        } else if (!date::check(year, month, day)) {
            // 0000-02-29: the StarRocks calendar has no leap day in the year 0
            invalid_field = "DayOfMonth";
            invalid_value = day;
        }
        if (invalid_field != nullptr) {
            if (mode == SparkEvalMode::ANSI) {
                return field_error(invalid_field, invalid_value);
            }
            builder.append_null();
            continue;
        }
        builder.append(DateValue::create(year, month, day));
    }
    return builder.build(false);
}

} // namespace starrocks

#include "gen_cpp/opcode/SparkDateFunctions.inc"
