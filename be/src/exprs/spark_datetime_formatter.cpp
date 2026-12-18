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

#include "exprs/spark_datetime_formatter.h"

#include <cctz/civil_time.h>

#include <algorithm>
#include <cctype>
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <limits>
#include <optional>
#include <unordered_map>

namespace starrocks::spark_dtf {

namespace {

constexpr const char* kShortMonths[12] = {"Jan", "Feb", "Mar", "Apr", "May", "Jun",
                                          "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"};
constexpr const char* kLongMonths[12] = {"January", "February", "March",     "April",   "May",      "June",
                                         "July",    "August",   "September", "October", "November", "December"};
// Index 0 is Monday (java.time.DayOfWeek).
constexpr const char* kShortDays[7] = {"Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"};
constexpr const char* kLongDays[7] = {"Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"};
constexpr const char* kShortEras[2] = {"BC", "AD"};
constexpr const char* kLongEras[2] = {"Before Christ", "Anno Domini"};
constexpr const char* kAmPm[2] = {"AM", "PM"};
constexpr const char* kQuarterNames[4] = {"1st quarter", "2nd quarter", "3rd quarter", "4th quarter"};

// The zone names of Locale.US that Java prints and parses for the common zones, measured with Spark 3.5.2 (JDK 17)
// and 4.2.0 (JDK 21), which agree (audit-b29.md section 2.3). The short names parse to the zone Java maps them to;
// tzdata abbreviations cover the rest of the short names when formatting.
struct ZoneNames {
    const char* zone_id;
    const char* short_standard;
    const char* short_daylight;
    const char* long_standard;
    const char* long_daylight;
};

constexpr ZoneNames kZoneNames[] = {
        {"UTC", "UTC", "UTC", "Coordinated Universal Time", "Coordinated Universal Time"},
        {"America/Los_Angeles", "PST", "PDT", "Pacific Standard Time", "Pacific Daylight Time"},
        {"America/Denver", "MST", "MDT", "Mountain Standard Time", "Mountain Daylight Time"},
        {"America/Chicago", "CST", "CDT", "Central Standard Time", "Central Daylight Time"},
        {"America/New_York", "EST", "EDT", "Eastern Standard Time", "Eastern Daylight Time"},
        {"America/Anchorage", "AKST", "AKDT", "Alaska Standard Time", "Alaska Daylight Time"},
        {"Pacific/Honolulu", "HST", "HDT", "Hawaii-Aleutian Standard Time", "Hawaii-Aleutian Daylight Time"},
        {"Asia/Shanghai", "CST", "CDT", "China Standard Time", "China Daylight Time"},
        {"Asia/Taipei", "CST", "CDT", "Taipei Standard Time", "Taipei Daylight Time"},
        {"Asia/Hong_Kong", "HKT", "HKST", "Hong Kong Standard Time", "Hong Kong Summer Time"},
        {"Asia/Singapore", "SGT", "SGT", "Singapore Standard Time", "Singapore Standard Time"},
        {"Asia/Tokyo", "JST", "JDT", "Japan Standard Time", "Japan Daylight Time"},
        {"Asia/Seoul", "KST", "KDT", "Korean Standard Time", "Korean Daylight Time"},
        {"Asia/Kolkata", "IST", "IST", "India Standard Time", "India Standard Time"},
        {"Asia/Kathmandu", "NPT", "NPT", "Nepal Time", "Nepal Time"},
        {"Europe/London", "GMT", "BST", "Greenwich Mean Time", "British Summer Time"},
        {"Europe/Paris", "CET", "CEST", "Central European Standard Time", "Central European Summer Time"},
        {"Europe/Berlin", "CET", "CEST", "Central European Standard Time", "Central European Summer Time"},
        {"Europe/Moscow", "MSK", "MSK", "Moscow Standard Time", "Moscow Standard Time"},
        {"Australia/Sydney", "AEST", "AEDT", "Australian Eastern Standard Time", "Australian Eastern Daylight Time"},
};

// Short names that parse (pattern z..zzz) to a zone; Java's choice for an ambiguous name (CST is America/Chicago,
// IST is Europe/Dublin, BST is Pacific/Bougainville) is kept.
struct NameToZone {
    const char* name;
    const char* zone_id;
};

constexpr NameToZone kShortNameZones[] = {
        {"PST", "America/Los_Angeles"}, {"PDT", "America/Los_Angeles"}, {"MST", "America/Denver"},
        {"MDT", "America/Denver"},      {"CST", "America/Chicago"},     {"CDT", "America/Chicago"},
        {"EST", "America/New_York"},    {"EDT", "America/New_York"},    {"AKST", "America/Anchorage"},
        {"AKDT", "America/Anchorage"},  {"HST", "Pacific/Honolulu"},    {"JST", "Asia/Tokyo"},
        {"KST", "Asia/Seoul"},          {"IST", "Europe/Dublin"},       {"CET", "Europe/Paris"},
        {"CEST", "Europe/Paris"},       {"EET", "Europe/Bucharest"},    {"EEST", "Europe/Bucharest"},
        {"WET", "Europe/Lisbon"},       {"WEST", "Europe/Lisbon"},      {"BST", "Pacific/Bougainville"},
        {"MSK", "Europe/Moscow"},       {"AEST", "Australia/Sydney"},   {"AEDT", "Australia/Sydney"},
        {"SGT", "Asia/Singapore"},      {"HKT", "Asia/Hong_Kong"},      {"NZST", "Pacific/Auckland"},
        {"NZDT", "Pacific/Auckland"},   {"ACST", "America/Rio_Branco"}, {"AWST", "Australia/Perth"},
        {"WIB", "Asia/Jakarta"},        {"ICT", "Asia/Bangkok"},
};

constexpr NameToZone kLongNameZones[] = {
        {"Coordinated Universal Time", "UTC"},
        {"Greenwich Mean Time", "GMT"},
        {"Pacific Standard Time", "America/Los_Angeles"},
        {"Pacific Daylight Time", "America/Los_Angeles"},
        {"Mountain Standard Time", "America/Denver"},
        {"Mountain Daylight Time", "America/Denver"},
        {"Central Standard Time", "America/Chicago"},
        {"Central Daylight Time", "America/Chicago"},
        {"Eastern Standard Time", "America/New_York"},
        {"Eastern Daylight Time", "America/New_York"},
        {"China Standard Time", "Asia/Shanghai"},
        {"Japan Standard Time", "Asia/Tokyo"},
        {"Korean Standard Time", "Asia/Seoul"},
        {"India Standard Time", "Asia/Kolkata"},
        {"Central European Standard Time", "Europe/Paris"},
        {"Central European Summer Time", "Europe/Paris"},
        {"British Summer Time", "Europe/London"},
        {"Hong Kong Standard Time", "Asia/Hong_Kong"},
        {"Singapore Standard Time", "Asia/Singapore"},
        {"Australian Eastern Standard Time", "Australia/Sydney"},
        {"Australian Eastern Daylight Time", "Australia/Sydney"},
        {"Moscow Standard Time", "Europe/Moscow"},
        {"Hawaii-Aleutian Standard Time", "Pacific/Honolulu"},
        {"Taipei Standard Time", "Asia/Taipei"},
        {"Nepal Time", "Asia/Kathmandu"},
};

bool is_letter(char c) {
    return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
}

bool is_digit(char c) {
    return c >= '0' && c <= '9';
}

char lower(char c) {
    return (c >= 'A' && c <= 'Z') ? static_cast<char>(c - 'A' + 'a') : c;
}

bool starts_with_ci(std::string_view text, size_t pos, std::string_view prefix) {
    if (pos + prefix.size() > text.size()) {
        return false;
    }
    for (size_t i = 0; i < prefix.size(); ++i) {
        if (lower(text[pos + i]) != lower(prefix[i])) {
            return false;
        }
    }
    return true;
}

// ------------------------------------------------------------------------------------------------
// Compilation
// ------------------------------------------------------------------------------------------------

void set_error(PatternError* error, PatternErrorKind kind, std::string detail, std::string java_message) {
    error->kind = kind;
    error->detail = std::move(detail);
    error->java_message = std::move(java_message);
}

// DateTimeFormatterHelper.convertIncompatiblePattern: Spark's checks of the unquoted parts, and y -> u without an
// era letter. Every quote toggles between an unquoted and a quoted part, as Java's split("'") does.
bool convert_incompatible_pattern(std::string_view pattern, bool parsing, std::string* converted,
                                  PatternError* error) {
    std::vector<std::string> parts(1);
    for (char c : pattern) {
        if (c == '\'') {
            parts.emplace_back();
        } else {
            parts.back().push_back(c);
        }
    }
    bool era = false;
    for (size_t i = 0; i < parts.size(); i += 2) {
        era = era || parts[i].find('G') != std::string::npos;
    }
    static constexpr std::string_view kLengths[] = {"GGGGG", "MMMMM", "LLLLL", "EEEEE", "QQQQQ", "qqqqq", "yyyyyyy"};
    for (size_t i = 0; i < parts.size(); i += 2) {
        std::string& part = parts[i];
        for (char c : part) {
            if (std::strchr("YWwuec", c) != nullptr) {
                set_error(error, PatternErrorKind::WEEK_BASED, std::string(1, c),
                          std::string("All week-based patterns are unsupported since Spark 3.0, detected: ") + c +
                                  ", Please use the SQL function EXTRACT instead");
                return false;
            }
        }
        for (char c : part) {
            if (std::strchr("ABnNp", c) != nullptr || (parsing && std::strchr("EFqQ", c) != nullptr)) {
                set_error(error, PatternErrorKind::ILLEGAL_CHARACTER, std::string(1, c),
                          std::string("Illegal pattern character: ") + c);
                return false;
            }
        }
        for (std::string_view style : kLengths) {
            if (part.find(style) != std::string::npos) {
                set_error(error, PatternErrorKind::LENGTH, std::string(style),
                          std::string("Too many pattern letters: ") + style[0]);
                return false;
            }
        }
        if (!era) {
            std::replace(part.begin(), part.end(), 'y', 'u');
        }
    }
    converted->clear();
    for (size_t i = 0; i < parts.size(); ++i) {
        if (i > 0) {
            converted->push_back('\'');
        }
        *converted += parts[i];
    }
    return true;
}

Item numeric_item(Field field, int count, int min_width, int max_width, Item::Sign sign) {
    Item item;
    item.kind = Item::Kind::FIELD;
    item.field = field;
    item.count = count;
    item.numeric = true;
    item.min_width = min_width;
    item.max_width = max_width;
    item.sign = sign;
    return item;
}

Item field_item(Field field, int count) {
    Item item;
    item.kind = Item::Kind::FIELD;
    item.field = field;
    item.count = count;
    return item;
}

// DateTimeFormatterBuilder state: the items, the open optional sections and, per section, the start of the
// current adjacent value parsing chain (appendValue(NumberPrinterParser)).
class Builder {
public:
    explicit Builder(Pattern* pattern) : _pattern(pattern) { _levels.push_back(Level{}); }

    void append(Item item) {
        _pattern->items.push_back(std::move(item));
        _levels.back().value_parser = -1;
    }

    void append_value(Item item) {
        Level& level = _levels.back();
        const bool fixed = item.min_width == item.max_width && item.sign == Item::Sign::NOT_NEGATIVE;
        if (level.value_parser >= 0 && fixed) {
            _pattern->items[level.value_parser].subsequent_width += item.max_width;
            _pattern->items.push_back(std::move(item));
            return;
        }
        _pattern->items.push_back(std::move(item));
        level.value_parser = static_cast<int>(_pattern->items.size()) - 1;
    }

    void optional_start() {
        Item item;
        item.kind = Item::Kind::OPTIONAL_START;
        append(std::move(item));
        _levels.push_back(Level{_pattern->items.size() - 1, -1});
    }

    bool optional_end() {
        if (_levels.size() == 1) {
            return false;
        }
        const size_t start = _levels.back().start;
        _levels.pop_back();
        Item item;
        item.kind = Item::Kind::OPTIONAL_END;
        append(std::move(item));
        _pattern->items[start].optional_end = _pattern->items.size() - 1;
        return true;
    }

    // toFormatter closes the sections that are still open
    void finish() {
        while (_levels.size() > 1) {
            optional_end();
        }
    }

private:
    struct Level {
        size_t start = 0;
        int value_parser = -1;
    };
    Pattern* _pattern;
    std::vector<Level> _levels;
};

bool too_many(char c, PatternError* error) {
    set_error(error, PatternErrorKind::JAVA, std::string(1, c), std::string("Too many pattern letters: ") + c);
    return false;
}

// DateTimeFormatterBuilder.parseField and the zone letters of parsePattern.
bool append_letter(Builder* builder, char c, int count, PatternError* error) {
    using Sign = Item::Sign;
    switch (c) {
    case 'u':
    case 'y': {
        const Field field = c == 'u' ? Field::YEAR : Field::YEAR_OF_ERA;
        if (count == 2) {
            Item item = numeric_item(field, count, 2, 2, Sign::NOT_NEGATIVE);
            item.reduced = true;
            builder->append_value(std::move(item));
        } else if (count < 4) {
            builder->append_value(numeric_item(field, count, count, 19, Sign::NORMAL));
        } else {
            builder->append_value(numeric_item(field, count, count, 19, Sign::EXCEEDS_PAD));
        }
        return true;
    }
    case 'M':
    case 'L':
    case 'Q':
    case 'q': {
        const Field field = (c == 'M' || c == 'L') ? Field::MONTH : Field::QUARTER;
        if (count == 1) {
            builder->append_value(numeric_item(field, count, 1, 19, Sign::NORMAL));
        } else if (count == 2) {
            builder->append_value(numeric_item(field, count, 2, 2, Sign::NOT_NEGATIVE));
        } else if (count <= 4) {
            builder->append(field_item(field, count));
        } else {
            return too_many(c, error);
        }
        return true;
    }
    case 'E':
        if (count > 5) {
            return too_many(c, error);
        }
        builder->append(field_item(Field::DAY_NAME, count));
        return true;
    case 'G':
        if (count > 5) {
            return too_many(c, error);
        }
        builder->append(field_item(Field::ERA, count));
        return true;
    case 'a':
        if (count != 1) {
            return too_many(c, error);
        }
        builder->append(field_item(Field::AM_PM, count));
        return true;
    case 'F':
        if (count != 1) {
            return too_many(c, error);
        }
        builder->append_value(numeric_item(Field::F_FIELD, count, 1, 19, Sign::NORMAL));
        return true;
    case 'd':
    case 'H':
    case 'k':
    case 'K':
    case 'h':
    case 'm':
    case 's': {
        Field field = Field::DAY_OF_MONTH;
        switch (c) {
        case 'H':
            field = Field::HOUR_OF_DAY;
            break;
        case 'k':
            field = Field::CLOCK_HOUR_OF_DAY;
            break;
        case 'K':
            field = Field::HOUR_OF_AMPM;
            break;
        case 'h':
            field = Field::CLOCK_HOUR_OF_AMPM;
            break;
        case 'm':
            field = Field::MINUTE;
            break;
        case 's':
            field = Field::SECOND;
            break;
        default:
            break;
        }
        if (count == 1) {
            builder->append_value(numeric_item(field, count, 1, 19, Sign::NORMAL));
        } else if (count == 2) {
            builder->append_value(numeric_item(field, count, 2, 2, Sign::NOT_NEGATIVE));
        } else {
            return too_many(c, error);
        }
        return true;
    }
    case 'D':
        if (count == 1) {
            builder->append_value(numeric_item(Field::DAY_OF_YEAR, count, 1, 19, Sign::NORMAL));
        } else if (count <= 3) {
            builder->append_value(numeric_item(Field::DAY_OF_YEAR, count, count, 3, Sign::NOT_NEGATIVE));
        } else {
            return too_many(c, error);
        }
        return true;
    case 'S':
        // appendFraction(NANO_OF_SECOND, count, count) when formatting, (1, count) for Spark's variable length
        // parsing; both reject a width above 9
        if (count > 9) {
            set_error(error, PatternErrorKind::JAVA, "S",
                      "Maximum width must be from 1 to 9 inclusive but was " + std::to_string(count));
            return false;
        }
        builder->append(field_item(Field::FRACTION, count));
        return true;
    case 'z':
        if (count > 4) {
            return too_many(c, error);
        }
        builder->append(field_item(Field::ZONE_TEXT, count));
        return true;
    case 'V':
        if (count != 2) {
            set_error(error, PatternErrorKind::JAVA, "V", "Pattern letter count must be 2: V");
            return false;
        }
        builder->append(field_item(Field::ZONE_ID, count));
        return true;
    case 'O':
        if (count != 1 && count != 4) {
            set_error(error, PatternErrorKind::JAVA, "O", "Pattern letter count must be 1 or 4: O");
            return false;
        }
        builder->append(field_item(Field::OFFSET_LOCALIZED, count));
        return true;
    case 'X':
    case 'x':
        if (count > 5) {
            return too_many(c, error);
        }
        builder->append(field_item(c == 'X' ? Field::OFFSET_X : Field::OFFSET_LOWER_X, count));
        return true;
    case 'Z':
        if (count > 5) {
            return too_many(c, error);
        }
        builder->append(field_item(count == 4 ? Field::OFFSET_LOCALIZED : Field::OFFSET_Z, count));
        return true;
    default:
        // v (generic zone name) and g (modified Julian day) are valid in Java but not implemented here
        set_error(error, PatternErrorKind::JAVA, std::string(1, c), std::string("Unknown pattern letter: ") + c);
        return false;
    }
}

// DateTimeFormatterBuilder.parsePattern.
bool append_pattern(std::string_view pattern, Pattern* compiled, PatternError* error) {
    Builder builder(compiled);
    size_t pos = 0;
    while (pos < pattern.size()) {
        const char c = pattern[pos];
        if (is_letter(c)) {
            size_t end = pos + 1;
            while (end < pattern.size() && pattern[end] == c) {
                ++end;
            }
            if (!append_letter(&builder, c, static_cast<int>(end - pos), error)) {
                return false;
            }
            pos = end;
        } else if (c == '\'') {
            const size_t start = pos++;
            std::string literal;
            bool closed = false;
            while (pos < pattern.size()) {
                if (pattern[pos] == '\'') {
                    if (pos + 1 < pattern.size() && pattern[pos + 1] == '\'') {
                        literal.push_back('\'');
                        pos += 2;
                        continue;
                    }
                    closed = true;
                    break;
                }
                literal.push_back(pattern[pos++]);
            }
            if (!closed) {
                set_error(error, PatternErrorKind::JAVA, "'",
                          "Pattern ends with an incomplete string literal: " + std::string(pattern));
                return false;
            }
            ++pos;
            if (pos - start == 2) {
                literal = "'";
            }
            Item item;
            item.literal = std::move(literal);
            builder.append(std::move(item));
        } else if (c == '[') {
            builder.optional_start();
            ++pos;
        } else if (c == ']') {
            if (!builder.optional_end()) {
                set_error(error, PatternErrorKind::JAVA, "]", "Pattern invalid as it contains ] without previous [");
                return false;
            }
            ++pos;
        } else if (c == '{' || c == '}' || c == '#') {
            set_error(error, PatternErrorKind::JAVA, std::string(1, c),
                      std::string("Pattern includes reserved character: '") + c + "'");
            return false;
        } else {
            Item item;
            item.literal = std::string(1, c);
            builder.append(std::move(item));
            ++pos;
        }
    }
    builder.finish();
    return true;
}

// ------------------------------------------------------------------------------------------------
// Zones
// ------------------------------------------------------------------------------------------------

// The java.time.ZoneId text of a zone: a region id, or the offset id of a fixed zone ("+08:00", "Z").
std::string zone_id_text(const cctz::time_zone& zone, int offset_seconds) {
    std::string name = zone.name();
    if (name.rfind("Fixed/", 0) == 0 || name.rfind("UTC+", 0) == 0 || name.rfind("UTC-", 0) == 0) {
        if (offset_seconds == 0) {
            return "Z";
        }
        const int total = std::abs(offset_seconds);
        char buffer[16];
        snprintf(buffer, sizeof(buffer), "%c%02d:%02d", offset_seconds < 0 ? '-' : '+', total / 3600,
                 (total / 60) % 60);
        std::string text(buffer);
        if (total % 60 != 0) {
            snprintf(buffer, sizeof(buffer), ":%02d", total % 60);
            text += buffer;
        }
        return text;
    }
    return name;
}

const ZoneNames* find_zone_names(std::string_view zone_id) {
    for (const ZoneNames& names : kZoneNames) {
        if (zone_id == names.zone_id) {
            return &names;
        }
    }
    return nullptr;
}

void append_two(std::string* out, int value) {
    out->push_back(static_cast<char>('0' + value / 10));
    out->push_back(static_cast<char>('0' + value % 10));
}

// OffsetIdPrinterParser patterns: +HH, +HHmm, +HH:mm, +HHMM, +HH:MM, +HHMMss, +HH:MM:ss, +HHMMSS, +HH:MM:SS.
enum class OffsetStyle { HHmm, HHMM, HH_MM, HHMMss, HH_MM_ss };

OffsetStyle x_style(int count) {
    switch (count) {
    case 1:
        return OffsetStyle::HHmm;
    case 2:
        return OffsetStyle::HHMM;
    case 3:
        return OffsetStyle::HH_MM;
    case 4:
        return OffsetStyle::HHMMss;
    default:
        return OffsetStyle::HH_MM_ss;
    }
}

void format_offset(int offset_seconds, OffsetStyle style, std::string* out) {
    const int total = std::abs(offset_seconds);
    const int hours = total / 3600;
    const int minutes = (total / 60) % 60;
    const int seconds = total % 60;
    out->push_back(offset_seconds < 0 ? '-' : '+');
    append_two(out, hours);
    const bool colon = style == OffsetStyle::HH_MM || style == OffsetStyle::HH_MM_ss;
    const bool minutes_optional = style == OffsetStyle::HHmm;
    if (!minutes_optional || minutes != 0 || seconds != 0) {
        if (colon) {
            out->push_back(':');
        }
        append_two(out, minutes);
    }
    if ((style == OffsetStyle::HHMMss || style == OffsetStyle::HH_MM_ss) && seconds != 0) {
        if (colon) {
            out->push_back(':');
        }
        append_two(out, seconds);
    }
}

void format_localized_offset(int offset_seconds, bool full, std::string* out) {
    *out += "GMT";
    if (offset_seconds == 0) {
        return;
    }
    const int total = std::abs(offset_seconds);
    const int hours = total / 3600;
    const int minutes = (total / 60) % 60;
    const int seconds = total % 60;
    out->push_back(offset_seconds < 0 ? '-' : '+');
    if (full) {
        append_two(out, hours);
        out->push_back(':');
        append_two(out, minutes);
        if (seconds != 0) {
            out->push_back(':');
            append_two(out, seconds);
        }
        return;
    }
    *out += std::to_string(hours);
    if (minutes != 0 || seconds != 0) {
        out->push_back(':');
        append_two(out, minutes);
        if (seconds != 0) {
            out->push_back(':');
            append_two(out, seconds);
        }
    }
}

// ------------------------------------------------------------------------------------------------
// Formatting
// ------------------------------------------------------------------------------------------------

void append_padded(std::string* out, int64_t value, int width) {
    const std::string digits = std::to_string(value < 0 ? -value : value);
    if (value < 0) {
        out->push_back('-');
    }
    if (static_cast<int>(digits.size()) < width) {
        out->append(static_cast<size_t>(width) - digits.size(), '0');
    }
    *out += digits;
}

// The zone fields of one instant, computed only when a pattern prints a zone.
struct ZoneInfo {
    int offset_seconds = 0;
    bool daylight = false;
    std::string abbreviation;
    std::string id;
};

ZoneInfo zone_info(const cctz::time_zone& zone, const cctz::civil_second& civil) {
    ZoneInfo info;
    // the instant Spark associates with a session wall clock: ZonedDateTime.ofLocal, the earlier offset
    const auto instant = zone.lookup(civil).pre;
    const auto absolute = zone.lookup(instant);
    info.offset_seconds = absolute.offset;
    info.daylight = absolute.is_dst;
    if (absolute.abbr != nullptr) {
        info.abbreviation = absolute.abbr;
    }
    info.id = zone_id_text(zone, info.offset_seconds);
    return info;
}

void append_zone_text(const ZoneInfo& info, bool full, std::string* out) {
    if (info.id == "Z" || info.id[0] == '+' || info.id[0] == '-') {
        // a fixed offset zone prints its id
        *out += info.id;
        return;
    }
    if (const ZoneNames* names = find_zone_names(info.id)) {
        if (full) {
            *out += info.daylight ? names->long_daylight : names->long_standard;
        } else {
            *out += info.daylight ? names->short_daylight : names->short_standard;
        }
        return;
    }
    *out += info.abbreviation.empty() ? info.id : info.abbreviation;
}

} // namespace

std::shared_ptr<const Pattern> compile(std::string_view pattern, bool parsing, PatternError* error) {
    std::string converted;
    if (!convert_incompatible_pattern(pattern, parsing, &converted, error)) {
        return nullptr;
    }
    auto compiled = std::make_shared<Pattern>();
    compiled->parsing = parsing;
    if (!append_pattern(converted, compiled.get(), error)) {
        return nullptr;
    }
    return compiled;
}

namespace {

struct LastPattern {
    std::string text;
    std::shared_ptr<const Pattern> compiled;
};

thread_local LastPattern g_last_format_pattern;
thread_local LastPattern g_last_parse_pattern;

} // namespace

std::shared_ptr<const Pattern> compile_cached(std::string_view pattern, bool parsing, PatternError* error) {
    LastPattern& last = parsing ? g_last_parse_pattern : g_last_format_pattern;
    if (last.compiled != nullptr && std::string_view(last.text) == pattern) {
        return last.compiled;
    }
    auto compiled = compile(pattern, parsing, error);
    if (compiled != nullptr) {
        last.text.assign(pattern.data(), pattern.size());
        last.compiled = compiled;
    }
    return compiled;
}

void format(const Pattern& pattern, int year, int month, int day, int hour, int minute, int second,
            int microsecond, const cctz::time_zone& session_zone, bool v42, std::string* out) {
    out->clear();
    std::optional<ZoneInfo> zone;
    const cctz::civil_second civil(year, month, day, hour, minute, second);
    for (const Item& item : pattern.items) {
        if (item.kind == Item::Kind::LITERAL) {
            *out += item.literal;
            continue;
        }
        if (item.kind != Item::Kind::FIELD) {
            // an optional section prints everything: a timestamp has every field
            continue;
        }
        const int count = item.count;
        switch (item.field) {
        case Field::YEAR:
        case Field::YEAR_OF_ERA: {
            const int64_t value = item.field == Field::YEAR ? year : (year > 0 ? year : 1 - year);
            if (item.reduced) {
                append_padded(out, ((value % 100) + 100) % 100, 2);
            } else if (item.sign == Item::Sign::EXCEEDS_PAD && value > 0 &&
                       std::to_string(value).size() > static_cast<size_t>(count)) {
                out->push_back('+');
                *out += std::to_string(value);
            } else {
                append_padded(out, value, count);
            }
            break;
        }
        case Field::ERA:
            *out += (count == 4 ? kLongEras : kShortEras)[year > 0 ? 1 : 0];
            break;
        case Field::MONTH:
            if (count == 3) {
                *out += kShortMonths[month - 1];
            } else if (count == 4) {
                *out += kLongMonths[month - 1];
            } else {
                append_padded(out, month, count);
            }
            break;
        case Field::QUARTER: {
            const int quarter = (month - 1) / 3 + 1;
            if (count == 3) {
                *out += "Q" + std::to_string(quarter);
            } else if (count == 4) {
                *out += kQuarterNames[quarter - 1];
            } else {
                append_padded(out, quarter, count);
            }
            break;
        }
        case Field::DAY_OF_MONTH:
            append_padded(out, day, count);
            break;
        case Field::DAY_OF_YEAR:
            append_padded(out, cctz::get_yearday(cctz::civil_day(civil)), count);
            break;
        case Field::DAY_NAME: {
            const int weekday = static_cast<int>(cctz::get_weekday(cctz::civil_day(civil)));
            *out += (count == 4 ? kLongDays : kShortDays)[weekday];
            break;
        }
        case Field::F_FIELD:
            // ChronoField of F: ALIGNED_DAY_OF_WEEK_IN_MONTH in JDK 17 (Spark 3.5), ALIGNED_WEEK_OF_MONTH in JDK 21
            append_padded(out, v42 ? (day - 1) / 7 + 1 : (day - 1) % 7 + 1, count);
            break;
        case Field::AM_PM:
            *out += kAmPm[hour < 12 ? 0 : 1];
            break;
        case Field::HOUR_OF_DAY:
            append_padded(out, hour, count);
            break;
        case Field::CLOCK_HOUR_OF_DAY:
            append_padded(out, hour == 0 ? 24 : hour, count);
            break;
        case Field::HOUR_OF_AMPM:
            append_padded(out, hour % 12, count);
            break;
        case Field::CLOCK_HOUR_OF_AMPM:
            append_padded(out, hour % 12 == 0 ? 12 : hour % 12, count);
            break;
        case Field::MINUTE:
            append_padded(out, minute, count);
            break;
        case Field::SECOND:
            append_padded(out, second, count);
            break;
        case Field::FRACTION: {
            char nanos[10];
            snprintf(nanos, sizeof(nanos), "%09d", microsecond * 1000);
            out->append(nanos, static_cast<size_t>(count));
            break;
        }
        default: {
            if (!zone.has_value()) {
                zone = zone_info(session_zone, civil);
            }
            const ZoneInfo& info = zone.value();
            switch (item.field) {
            case Field::ZONE_TEXT:
                append_zone_text(info, count == 4, out);
                break;
            case Field::ZONE_ID:
                *out += info.id;
                break;
            case Field::OFFSET_X:
                if (info.offset_seconds == 0) {
                    out->push_back('Z');
                } else {
                    format_offset(info.offset_seconds, x_style(count), out);
                }
                break;
            case Field::OFFSET_LOWER_X:
                format_offset(info.offset_seconds, x_style(count), out);
                break;
            case Field::OFFSET_Z:
                if (count == 5 && info.offset_seconds == 0) {
                    out->push_back('Z');
                } else {
                    format_offset(info.offset_seconds, count == 5 ? OffsetStyle::HH_MM_ss : OffsetStyle::HHMM, out);
                }
                break;
            case Field::OFFSET_LOCALIZED:
                format_localized_offset(info.offset_seconds, count == 4, out);
                break;
            default:
                break;
            }
            break;
        }
        }
    }
}

// ------------------------------------------------------------------------------------------------
// Parsing
// ------------------------------------------------------------------------------------------------

namespace {

constexpr int64_t kTooLarge = std::numeric_limits<int64_t>::max();

// The parsed fields, java.time.format.Parsed. A field parsed twice with another value is a conflict.
struct Parsed {
    enum Index {
        YEAR,
        YEAR_OF_ERA,
        ERA,
        MONTH,
        DAY_OF_MONTH,
        DAY_OF_YEAR,
        AM_PM,
        HOUR_OF_DAY,
        CLOCK_HOUR_OF_DAY,
        HOUR_OF_AMPM,
        CLOCK_HOUR_OF_AMPM,
        MINUTE,
        SECOND,
        NANO,
        NUM_FIELDS
    };
    bool has[NUM_FIELDS] = {};
    int64_t value[NUM_FIELDS] = {};
    bool conflict = false;
    // zone: none, a fixed offset or a region
    enum class Zone { NONE, OFFSET, REGION } zone_kind = Zone::NONE;
    int offset_seconds = 0;
    cctz::time_zone region;

    void set(Index index, int64_t v) {
        if (has[index] && value[index] != v) {
            conflict = true;
        }
        has[index] = true;
        value[index] = v;
    }

    void set_offset(int seconds) {
        zone_kind = Zone::OFFSET;
        offset_seconds = seconds;
    }

    void set_region(const cctz::time_zone& zone) {
        zone_kind = Zone::REGION;
        region = zone;
    }
};

Parsed::Index parsed_index(Field field) {
    switch (field) {
    case Field::YEAR:
        return Parsed::YEAR;
    case Field::YEAR_OF_ERA:
        return Parsed::YEAR_OF_ERA;
    case Field::MONTH:
        return Parsed::MONTH;
    case Field::DAY_OF_MONTH:
        return Parsed::DAY_OF_MONTH;
    case Field::DAY_OF_YEAR:
        return Parsed::DAY_OF_YEAR;
    case Field::HOUR_OF_DAY:
        return Parsed::HOUR_OF_DAY;
    case Field::CLOCK_HOUR_OF_DAY:
        return Parsed::CLOCK_HOUR_OF_DAY;
    case Field::HOUR_OF_AMPM:
        return Parsed::HOUR_OF_AMPM;
    case Field::CLOCK_HOUR_OF_AMPM:
        return Parsed::CLOCK_HOUR_OF_AMPM;
    case Field::MINUTE:
        return Parsed::MINUTE;
    default:
        return Parsed::SECOND;
    }
}

// A parser returns the position after what it read, or ~position where it failed (DateTimeFormatter's
// convention); kFail marks the failure of a parser that has no better position.
int64_t fail_at(size_t position) {
    return ~static_cast<int64_t>(position);
}

// NumberPrinterParser.parse in STRICT mode, including the adjacent value parsing of `subsequent_width`.
int64_t parse_number(std::string_view text, size_t position, const Item& item, Parsed* parsed) {
    const size_t length = text.size();
    if (position == length) {
        return fail_at(position);
    }
    bool negative = false;
    bool positive = false;
    const char sign = text[position];
    if (sign == '+' || sign == '-') {
        // SignStyle.parse(positive, strict, fixedWidth): NORMAL accepts '-' only, EXCEEDS_PAD both,
        // NOT_NEGATIVE neither (strict)
        const bool accepted = item.sign == Item::Sign::EXCEEDS_PAD || (item.sign == Item::Sign::NORMAL && sign == '-');
        if (!accepted) {
            return fail_at(position);
        }
        negative = sign == '-';
        positive = sign == '+';
        ++position;
    }
    const size_t min_end = position + static_cast<size_t>(item.min_width);
    if (min_end > length) {
        return fail_at(position);
    }
    size_t max_width = static_cast<size_t>(item.max_width) + static_cast<size_t>(std::max(item.subsequent_width, 0));
    size_t pos = position;
    int64_t total = 0;
    bool overflow = false;
    for (int pass = 0; pass < 2; ++pass) {
        const size_t max_end = std::min(position + max_width, length);
        pos = position;
        total = 0;
        overflow = false;
        while (pos < max_end) {
            const char c = text[pos];
            if (!is_digit(c)) {
                if (pos < min_end) {
                    return fail_at(position);
                }
                break;
            }
            if (total > (kTooLarge - 9) / 10) {
                overflow = true;
            } else {
                total = total * 10 + (c - '0');
            }
            ++pos;
        }
        if (item.subsequent_width > 0 && pass == 0) {
            const size_t parsed_length = pos - position;
            const size_t subsequent = static_cast<size_t>(item.subsequent_width);
            max_width = std::max(static_cast<size_t>(item.min_width),
                                 parsed_length > subsequent ? parsed_length - subsequent : 0);
            continue;
        }
        break;
    }
    if (pos < min_end) {
        return fail_at(position);
    }
    if (negative) {
        if (total == 0) {
            return fail_at(position - 1);
        }
        total = -total;
    } else if (item.sign == Item::Sign::EXCEEDS_PAD) {
        const size_t parsed_length = pos - position;
        if (positive) {
            if (parsed_length <= static_cast<size_t>(item.min_width)) {
                return fail_at(position - 1);
            }
        } else if (parsed_length > static_cast<size_t>(item.min_width)) {
            return fail_at(position);
        }
    }
    if (overflow) {
        total = negative ? -kTooLarge : kTooLarge;
    }
    if (item.reduced) {
        // ReducedPrinterParser with the base value 2000: 00..99 is 2000..2099
        total += 2000;
    }
    if (item.field == Field::F_FIELD || item.field == Field::QUARTER) {
        // not parseable in Spark (the pattern is rejected), kept for completeness
        return static_cast<int64_t>(pos);
    }
    parsed->set(parsed_index(item.field), total);
    return static_cast<int64_t>(pos);
}

// TextPrinterParser in STRICT mode: the names of the pattern's style only, longest first, case-insensitive.
int64_t parse_text(std::string_view text, size_t position, const char* const* names, int num_names, int base,
                   Parsed::Index index, Parsed* parsed) {
    int best = -1;
    size_t best_length = 0;
    for (int i = 0; i < num_names; ++i) {
        const size_t name_length = std::strlen(names[i]);
        if (name_length > best_length && starts_with_ci(text, position, std::string_view(names[i], name_length))) {
            best = i;
            best_length = name_length;
        }
    }
    if (best < 0) {
        return fail_at(position);
    }
    parsed->set(index, best + base);
    return static_cast<int64_t>(position + best_length);
}

// Two digits at `pos`.
bool two_digits(std::string_view text, size_t pos, int* value) {
    if (pos + 2 > text.size() || !is_digit(text[pos]) || !is_digit(text[pos + 1])) {
        return false;
    }
    *value = (text[pos] - '0') * 10 + (text[pos + 1] - '0');
    return true;
}

// OffsetIdPrinterParser.parse (STRICT) after the no-offset text check.
int64_t parse_offset(std::string_view text, size_t position, OffsetStyle style, std::string_view no_offset_text,
                     Parsed* parsed) {
    if (position == text.size()) {
        return fail_at(position);
    }
    if (!no_offset_text.empty() && starts_with_ci(text, position, no_offset_text)) {
        parsed->set_offset(0);
        return static_cast<int64_t>(position + no_offset_text.size());
    }
    const char sign = text[position];
    if (sign != '+' && sign != '-') {
        return fail_at(position);
    }
    size_t pos = position + 1;
    int hours = 0;
    int minutes = 0;
    int seconds = 0;
    if (!two_digits(text, pos, &hours)) {
        return fail_at(position);
    }
    pos += 2;
    const bool colon = style == OffsetStyle::HH_MM || style == OffsetStyle::HH_MM_ss;
    auto read_pair = [&](int* value) {
        size_t p = pos;
        if (colon) {
            if (p >= text.size() || text[p] != ':') {
                return false;
            }
            ++p;
        }
        if (!two_digits(text, p, value)) {
            return false;
        }
        pos = p + 2;
        return true;
    };
    if (style == OffsetStyle::HHmm) {
        read_pair(&minutes);
    } else if (!read_pair(&minutes)) {
        return fail_at(position);
    }
    if (style == OffsetStyle::HHMMss || style == OffsetStyle::HH_MM_ss) {
        read_pair(&seconds);
    }
    if (hours > 18 || minutes > 59 || seconds > 59 || (hours == 18 && (minutes > 0 || seconds > 0))) {
        return fail_at(position);
    }
    const int offset = hours * 3600 + minutes * 60 + seconds;
    parsed->set_offset(sign == '-' ? -offset : offset);
    return static_cast<int64_t>(pos);
}

// LocalizedOffsetIdPrinterParser.parse: GMT, then nothing or a signed offset (O: H[:MM[:SS]], OOOO: HH:MM[:SS]).
int64_t parse_localized_offset(std::string_view text, size_t position, bool full, Parsed* parsed) {
    if (!starts_with_ci(text, position, "GMT")) {
        return fail_at(position);
    }
    size_t pos = position + 3;
    if (pos == text.size() || (text[pos] != '+' && text[pos] != '-')) {
        parsed->set_offset(0);
        return static_cast<int64_t>(pos);
    }
    const int sign = text[pos] == '-' ? -1 : 1;
    ++pos;
    int hours = 0;
    int minutes = 0;
    int seconds = 0;
    if (full) {
        if (!two_digits(text, pos, &hours) || pos + 2 >= text.size() || text[pos + 2] != ':' ||
            !two_digits(text, pos + 3, &minutes)) {
            return fail_at(position);
        }
        pos += 5;
    } else {
        if (pos >= text.size() || !is_digit(text[pos])) {
            return fail_at(position);
        }
        hours = text[pos++] - '0';
        if (pos < text.size() && is_digit(text[pos])) {
            hours = hours * 10 + (text[pos++] - '0');
        }
        if (pos < text.size() && text[pos] == ':' && two_digits(text, pos + 1, &minutes)) {
            pos += 3;
        }
    }
    if (pos < text.size() && text[pos] == ':' && two_digits(text, pos + 1, &seconds)) {
        pos += 3;
    }
    if (hours > 18 || minutes > 59 || seconds > 59) {
        return fail_at(position);
    }
    parsed->set_offset(sign * (hours * 3600 + minutes * 60 + seconds));
    return static_cast<int64_t>(pos);
}

bool is_zone_id_char(char c) {
    return is_letter(c) || is_digit(c) || c == '/' || c == '_' || c == '-' || c == '+' || c == '~' || c == '.';
}

// A region id of the tz database. Java matches ids case-insensitively: a lower case id is retried with each word
// capitalized (asia/shanghai -> Asia/Shanghai). A thread local cache keeps a failed lookup from reaching the file
// system on every row.
bool load_region_uncached(const std::string& id, cctz::time_zone* zone) {
    if (id.empty() || id.find("..") != std::string::npos) {
        return false;
    }
    if (cctz::load_time_zone(id, zone) && zone->name() == id) {
        return true;
    }
    std::string capitalized = id;
    bool word_start = true;
    for (char& c : capitalized) {
        if (is_letter(c)) {
            c = word_start ? static_cast<char>(std::toupper(static_cast<unsigned char>(c)))
                           : static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
            word_start = false;
        } else {
            word_start = c == '/' || c == '_' || c == '-';
        }
    }
    return capitalized != id && cctz::load_time_zone(capitalized, zone) && zone->name() == capitalized;
}

bool load_region(const std::string& id, cctz::time_zone* zone) {
    thread_local std::unordered_map<std::string, std::optional<cctz::time_zone>> cache;
    auto it = cache.find(id);
    if (it == cache.end()) {
        if (cache.size() >= 256) {
            cache.clear();
        }
        cctz::time_zone loaded;
        std::optional<cctz::time_zone> value;
        if (load_region_uncached(id, &loaded)) {
            value = loaded;
        }
        it = cache.emplace(id, value).first;
    }
    if (!it->second.has_value()) {
        return false;
    }
    *zone = it->second.value();
    return true;
}

// ZoneIdPrinterParser.parse (VV), and ZoneTextPrinterParser.parse (z: the names of the style as well).
int64_t parse_zone(std::string_view text, size_t position, bool with_names, bool long_names, Parsed* parsed) {
    const size_t length = text.size();
    if (position >= length) {
        return fail_at(position);
    }
    const char next = text[position];
    if (next == '+' || next == '-') {
        // a fixed offset id: +HH:MM[:ss]
        return parse_offset(text, position, OffsetStyle::HH_MM_ss, "", parsed);
    }
    // UTC, GMT and UT: the prefix, optionally followed by an offset id
    size_t prefix = 0;
    if (starts_with_ci(text, position, "GMT0")) {
        parsed->set_offset(0);
        return static_cast<int64_t>(position + 4);
    }
    if (starts_with_ci(text, position, "UTC") || starts_with_ci(text, position, "GMT")) {
        prefix = 3;
    } else if (starts_with_ci(text, position, "UT")) {
        prefix = 2;
    }
    if (prefix > 0 && (with_names ? !long_names : true)) {
        Parsed copy = *parsed;
        const int64_t end = parse_offset(text, position + prefix, OffsetStyle::HH_MM_ss, "", &copy);
        if (end >= 0) {
            *parsed = copy;
            return end;
        }
        parsed->set_offset(0);
        return static_cast<int64_t>(position + prefix);
    }
    // the longest of: a region id, a zone name of the style
    size_t best_length = 0;
    cctz::time_zone best_zone;
    bool best_utc = false;
    size_t end = position;
    while (end < length && is_zone_id_char(text[end])) {
        ++end;
    }
    for (size_t stop = end; stop > position; --stop) {
        cctz::time_zone zone;
        if (load_region(std::string(text.substr(position, stop - position)), &zone)) {
            best_length = stop - position;
            best_zone = zone;
            break;
        }
    }
    if (with_names) {
        auto try_names = [&](const NameToZone* table, size_t size) {
            for (size_t i = 0; i < size; ++i) {
                const size_t name_length = std::strlen(table[i].name);
                if (name_length > best_length && starts_with_ci(text, position, table[i].name)) {
                    cctz::time_zone zone;
                    if (std::string_view(table[i].zone_id) == "UTC" || std::string_view(table[i].zone_id) == "GMT") {
                        best_length = name_length;
                        best_utc = true;
                    } else if (cctz::load_time_zone(table[i].zone_id, &zone)) {
                        best_length = name_length;
                        best_zone = zone;
                        best_utc = false;
                    }
                }
            }
        };
        if (long_names) {
            try_names(kLongNameZones, sizeof(kLongNameZones) / sizeof(kLongNameZones[0]));
        } else {
            try_names(kShortNameZones, sizeof(kShortNameZones) / sizeof(kShortNameZones[0]));
        }
    }
    if (best_length == 0) {
        if (lower(next) == 'z') {
            parsed->set_offset(0);
            return static_cast<int64_t>(position + 1);
        }
        return fail_at(position);
    }
    if (best_utc) {
        parsed->set_offset(0);
    } else {
        parsed->set_region(best_zone);
    }
    return static_cast<int64_t>(position + best_length);
}

int64_t parse_literal(std::string_view text, size_t position, const std::string& literal) {
    if (!starts_with_ci(text, position, literal)) {
        return fail_at(position);
    }
    return static_cast<int64_t>(position + literal.size());
}

// Parses items [begin, end) from `position`; returns the end position or ~failure position.
int64_t parse_items(std::string_view text, size_t position, const Pattern& pattern, size_t begin, size_t end,
                    Parsed* parsed) {
    size_t pos = position;
    for (size_t i = begin; i < end; ++i) {
        const Item& item = pattern.items[i];
        int64_t next = 0;
        switch (item.kind) {
        case Item::Kind::LITERAL:
            next = parse_literal(text, pos, item.literal);
            break;
        case Item::Kind::OPTIONAL_START: {
            // CompositePrinterParser(optional): on failure the fields and the position are restored
            Parsed copy = *parsed;
            const int64_t optional = parse_items(text, pos, pattern, i + 1, item.optional_end, &copy);
            if (optional >= 0) {
                *parsed = copy;
                pos = static_cast<size_t>(optional);
            }
            i = item.optional_end;
            continue;
        }
        case Item::Kind::OPTIONAL_END:
            continue;
        case Item::Kind::FIELD:
            if (item.numeric) {
                next = parse_number(text, pos, item, parsed);
                break;
            }
            switch (item.field) {
            case Field::MONTH:
                next = item.count == 3 ? parse_text(text, pos, kShortMonths, 12, 1, Parsed::MONTH, parsed)
                                       : parse_text(text, pos, kLongMonths, 12, 1, Parsed::MONTH, parsed);
                break;
            case Field::ERA:
                next = item.count == 4 ? parse_text(text, pos, kLongEras, 2, 0, Parsed::ERA, parsed)
                                       : parse_text(text, pos, kShortEras, 2, 0, Parsed::ERA, parsed);
                break;
            case Field::AM_PM:
                next = parse_text(text, pos, kAmPm, 2, 0, Parsed::AM_PM, parsed);
                break;
            case Field::FRACTION: {
                // appendFraction(NANO_OF_SECOND, 1, count, false): Spark's variable length fraction
                size_t p = pos;
                int64_t digits = 0;
                const size_t max_end = std::min(pos + static_cast<size_t>(item.count), text.size());
                while (p < max_end && is_digit(text[p])) {
                    digits = digits * 10 + (text[p] - '0');
                    ++p;
                }
                if (p == pos) {
                    next = fail_at(pos);
                    break;
                }
                for (size_t k = p - pos; k < 9; ++k) {
                    digits *= 10;
                }
                parsed->set(Parsed::NANO, digits);
                next = static_cast<int64_t>(p);
                break;
            }
            case Field::ZONE_TEXT:
                next = parse_zone(text, pos, true, item.count == 4, parsed);
                break;
            case Field::ZONE_ID:
                next = parse_zone(text, pos, false, false, parsed);
                break;
            case Field::OFFSET_X:
                next = parse_offset(text, pos, x_style(item.count), "Z", parsed);
                break;
            case Field::OFFSET_LOWER_X: {
                static constexpr std::string_view kZero[] = {"+00", "+0000", "+00:00", "+0000", "+00:00"};
                next = parse_offset(text, pos, x_style(item.count), kZero[item.count - 1], parsed);
                break;
            }
            case Field::OFFSET_Z:
                next = item.count == 5 ? parse_offset(text, pos, OffsetStyle::HH_MM_ss, "Z", parsed)
                                       : parse_offset(text, pos, OffsetStyle::HHMM, "+0000", parsed);
                break;
            case Field::OFFSET_LOCALIZED:
                next = parse_localized_offset(text, pos, item.count == 4, parsed);
                break;
            default:
                // E, F, q and Q are rejected by Spark before they get here
                next = fail_at(pos);
                break;
            }
            break;
        }
        if (next < 0) {
            return next;
        }
        pos = static_cast<size_t>(next);
    }
    return static_cast<int64_t>(pos);
}

bool in_range(const Parsed& parsed, Parsed::Index index, int64_t low, int64_t high) {
    return !parsed.has[index] || (parsed.value[index] >= low && parsed.value[index] <= high);
}

bool is_leap(int64_t year) {
    return (year % 4 == 0 && year % 100 != 0) || year % 400 == 0;
}

// The fields resolved the way DateTimeFormatter (ResolverStyle.STRICT, IsoChronology) and Spark's
// DateTimeFormatterHelper.toLocalDate/toLocalTime do. False on an invalid value or a conflict.
bool resolve(const Parsed& parsed, cctz::civil_second* civil, int* nano) {
    if (parsed.conflict) {
        return false;
    }
    constexpr int64_t kYearLimit = 999999999;
    if (!in_range(parsed, Parsed::YEAR, -kYearLimit, kYearLimit) ||
        !in_range(parsed, Parsed::YEAR_OF_ERA, 1, kYearLimit) || !in_range(parsed, Parsed::ERA, 0, 1) ||
        !in_range(parsed, Parsed::MONTH, 1, 12) || !in_range(parsed, Parsed::DAY_OF_MONTH, 1, 31) ||
        !in_range(parsed, Parsed::DAY_OF_YEAR, 1, 366) || !in_range(parsed, Parsed::AM_PM, 0, 1) ||
        !in_range(parsed, Parsed::HOUR_OF_DAY, 0, 23) || !in_range(parsed, Parsed::CLOCK_HOUR_OF_DAY, 1, 24) ||
        !in_range(parsed, Parsed::HOUR_OF_AMPM, 0, 11) || !in_range(parsed, Parsed::CLOCK_HOUR_OF_AMPM, 1, 12) ||
        !in_range(parsed, Parsed::MINUTE, 0, 59) || !in_range(parsed, Parsed::SECOND, 0, 59)) {
        return false;
    }
    // the year: u, or y of the era (a year of era without an era stays unresolved in STRICT mode, and Spark then
    // takes 1970)
    int64_t year = 1970;
    if (parsed.has[Parsed::YEAR]) {
        year = parsed.value[Parsed::YEAR];
        if (parsed.has[Parsed::YEAR_OF_ERA] || parsed.has[Parsed::ERA]) {
            // cannot happen: y becomes u only without G
            return false;
        }
    } else if (parsed.has[Parsed::YEAR_OF_ERA] && parsed.has[Parsed::ERA]) {
        const int64_t yoe = parsed.value[Parsed::YEAR_OF_ERA];
        year = parsed.value[Parsed::ERA] == 1 ? yoe : 1 - yoe;
    }
    int64_t month = parsed.has[Parsed::MONTH] ? parsed.value[Parsed::MONTH] : 1;
    int64_t day = parsed.has[Parsed::DAY_OF_MONTH] ? parsed.value[Parsed::DAY_OF_MONTH] : 1;
    if (parsed.has[Parsed::DAY_OF_YEAR]) {
        const int64_t day_of_year = parsed.value[Parsed::DAY_OF_YEAR];
        if (day_of_year == 366 && !is_leap(year)) {
            return false;
        }
        const cctz::civil_day date = cctz::civil_day(year, 1, 1) + (day_of_year - 1);
        // the month and the day of month, when parsed, must agree with the day of year
        if ((parsed.has[Parsed::MONTH] && month != date.month()) ||
            (parsed.has[Parsed::DAY_OF_MONTH] && day != date.day())) {
            return false;
        }
        month = date.month();
        day = date.day();
    }
    const cctz::civil_day date(year, static_cast<int>(month), static_cast<int>(day));
    if (date.year() != year || date.month() != month || date.day() != day) {
        return false;
    }

    // the time: k and h/K are converted to H and K, a with K gives H, and a with H must agree with it
    int64_t hour_of_day = parsed.has[Parsed::HOUR_OF_DAY] ? parsed.value[Parsed::HOUR_OF_DAY] : -1;
    if (parsed.has[Parsed::CLOCK_HOUR_OF_DAY]) {
        const int64_t hour = parsed.value[Parsed::CLOCK_HOUR_OF_DAY] % 24;
        if (hour_of_day >= 0 && hour_of_day != hour) {
            return false;
        }
        hour_of_day = hour;
    }
    int64_t hour_of_ampm = parsed.has[Parsed::HOUR_OF_AMPM] ? parsed.value[Parsed::HOUR_OF_AMPM] : -1;
    if (parsed.has[Parsed::CLOCK_HOUR_OF_AMPM]) {
        const int64_t hour = parsed.value[Parsed::CLOCK_HOUR_OF_AMPM] % 12;
        if (hour_of_ampm >= 0 && hour_of_ampm != hour) {
            return false;
        }
        hour_of_ampm = hour;
    }
    int64_t hour = 0;
    if (parsed.has[Parsed::AM_PM] && hour_of_ampm >= 0) {
        const int64_t combined = parsed.value[Parsed::AM_PM] * 12 + hour_of_ampm;
        if (hour_of_day >= 0 && hour_of_day != combined) {
            return false;
        }
        hour = combined;
    } else if (hour_of_day >= 0) {
        if (parsed.has[Parsed::AM_PM] && (hour_of_day >= 12 ? 1 : 0) != parsed.value[Parsed::AM_PM]) {
            return false;
        }
        // Parsed.crossCheck: an hour of am/pm without am/pm must agree with the hour of day ('10 11' with
        // 'HH hh' fails, '22 10' is 22:00)
        if (hour_of_ampm >= 0 && hour_of_ampm != hour_of_day % 12) {
            return false;
        }
        hour = hour_of_day;
    } else if (hour_of_ampm >= 0) {
        // Spark's toLocalTime: an hour of am/pm without am/pm is taken as am
        hour = hour_of_ampm;
    } else if (parsed.has[Parsed::AM_PM] && parsed.value[Parsed::AM_PM] == 1) {
        hour = 12;
    }
    const int64_t minute = parsed.has[Parsed::MINUTE] ? parsed.value[Parsed::MINUTE] : 0;
    const int64_t second = parsed.has[Parsed::SECOND] ? parsed.value[Parsed::SECOND] : 0;
    *nano = parsed.has[Parsed::NANO] ? static_cast<int>(parsed.value[Parsed::NANO]) : 0;
    *civil = cctz::civil_second(year, static_cast<int>(month), static_cast<int>(day), static_cast<int>(hour),
                                static_cast<int>(minute), static_cast<int>(second));
    return true;
}

} // namespace

bool parse(std::string_view text, const Pattern& pattern, const cctz::time_zone& session_zone, ParseResult* result,
           bool* out_of_range) {
    *out_of_range = false;
    Parsed parsed;
    const int64_t end = parse_items(text, 0, pattern, 0, pattern.items.size(), &parsed);
    if (end < 0) {
        result->error_index = static_cast<size_t>(~end);
        return false;
    }
    if (static_cast<size_t>(end) != text.size()) {
        result->error_index = static_cast<size_t>(end);
        result->unparsed_text = true;
        return false;
    }
    cctz::civil_second civil;
    int nano = 0;
    if (!resolve(parsed, &civil, &nano)) {
        result->resolve_failed = true;
        return false;
    }
    // ZonedDateTime.of(localDate, localTime, zone): a gap moves the wall clock forward, an overlap takes the
    // earlier offset; that is cctz's `pre` for every kind of lookup
    int64_t epoch_seconds = 0;
    if (parsed.zone_kind == Parsed::Zone::OFFSET) {
        const cctz::time_zone fixed = cctz::fixed_time_zone(cctz::seconds(parsed.offset_seconds));
        epoch_seconds = cctz::convert(civil, fixed).time_since_epoch().count();
    } else {
        const cctz::time_zone& zone = parsed.zone_kind == Parsed::Zone::REGION ? parsed.region : session_zone;
        epoch_seconds = zone.lookup(civil).pre.time_since_epoch().count();
    }
    const cctz::civil_second wall =
            cctz::convert(cctz::time_point<cctz::seconds>(cctz::seconds(epoch_seconds)), session_zone);
    if (wall.year() < 1 || wall.year() > 9999) {
        *out_of_range = true;
        return false;
    }
    result->epoch_seconds = epoch_seconds;
    result->microsecond = nano / 1000;
    result->year = static_cast<int>(wall.year());
    result->month = wall.month();
    result->day = wall.day();
    result->hour = wall.hour();
    result->minute = wall.minute();
    result->second = wall.second();
    return true;
}

} // namespace starrocks::spark_dtf
