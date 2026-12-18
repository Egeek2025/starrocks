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

#pragma once

#include <cctz/time_zone.h>

#include <cstdint>
#include <memory>
#include <string>
#include <string_view>
#include <vector>

namespace starrocks::spark_dtf {

// Spark dialect batch 29 (audit-b29.md): the datetime patterns of Spark's default time parser policies
// (spark.sql.legacy.timeParserPolicy CORRECTED and EXCEPTION, the defaults of Spark 4.2 and 3.5), i.e.
// java.time.format.DateTimeFormatter as Spark 3.5.2/4.2.0 build it (DateTimeFormatterHelper):
//
//   * the pattern is first checked and rewritten by convertIncompatiblePattern: the week-based letters
//     Y W w u e c, the letters A B n N p (and E F q Q when parsing) and the styles GGGGG MMMMM LLLLL EEEEE QQQQQ
//     qqqqq yyyyyyy are rejected; without an era letter G every y becomes u (the proleptic year);
//   * DateTimeFormatterBuilder.appendPattern then compiles it: [ ] optional sections, quoted literals, the
//     reserved characters # { }, the count limits of each letter;
//   * parsing is case-insensitive and STRICT (ISO chronology), every run of S is a 1..N digit fraction, the whole
//     string must be consumed, a fixed width field after a variable width one is reserved (adjacent value parsing),
//     a missing date defaults to 1970-01-01 and a missing time to 00:00 (Spark's toLocalDate/toLocalTime);
//   * the wall clock of a parsed value is placed in its zone with ZonedDateTime.of (a gap moves the wall clock
//     forward, an overlap takes the earlier offset).
//
// The LEGACY policy (SimpleDateFormat) stays in spark_date_functions.cpp. Known differences: the zone names that
// Java knows and this table does not (a short or long zone name outside kZoneNames) do not parse, and `zzzz` of a
// zone outside the table prints its abbreviation; years outside 1..9999 are NULL (DATETIME range).

enum class PatternErrorKind {
    // Spark's own checks (convertIncompatiblePattern): the class differs in 4.2
    WEEK_BASED,
    ILLEGAL_CHARACTER,
    LENGTH,
    // an IllegalArgumentException of DateTimeFormatterBuilder
    JAVA,
};

struct PatternError {
    PatternErrorKind kind = PatternErrorKind::JAVA;
    // the character (WEEK_BASED, ILLEGAL_CHARACTER) or the style (LENGTH)
    std::string detail;
    // the Spark 3.5 message (IllegalArgumentException)
    std::string java_message;
};

enum class Field {
    ERA,                 // G
    YEAR,                // u, and y without G
    YEAR_OF_ERA,         // y with G
    MONTH,               // M L
    QUARTER,             // Q q (formatting only)
    DAY_OF_MONTH,        // d
    DAY_OF_YEAR,         // D
    DAY_NAME,            // E (formatting only)
    F_FIELD,             // F (formatting only; JDK 17: aligned day of week in month, JDK 21: aligned week of month)
    AM_PM,               // a
    HOUR_OF_DAY,         // H
    CLOCK_HOUR_OF_DAY,   // k
    HOUR_OF_AMPM,        // K
    CLOCK_HOUR_OF_AMPM,  // h
    MINUTE,              // m
    SECOND,              // s
    FRACTION,            // S
    ZONE_TEXT,           // z
    ZONE_ID,             // VV
    OFFSET_X,            // X
    OFFSET_LOWER_X,      // x
    OFFSET_Z,            // Z (1..3, 5)
    OFFSET_LOCALIZED,    // O, ZZZZ
};

struct Item {
    enum class Kind { FIELD, LITERAL, OPTIONAL_START, OPTIONAL_END };
    Kind kind = Kind::LITERAL;
    Field field = Field::ERA;
    int count = 0;
    std::string literal;
    // numeric fields
    bool numeric = false;
    int min_width = 0;
    int max_width = 0;
    enum class Sign { NORMAL, NOT_NEGATIVE, EXCEEDS_PAD } sign = Sign::NOT_NEGATIVE;
    bool reduced = false;     // yy: two digits, base 2000
    int subsequent_width = 0; // adjacent value parsing
    // OPTIONAL_START: the index of the matching OPTIONAL_END
    size_t optional_end = 0;
};

struct Pattern {
    std::vector<Item> items;
    bool parsing = false;
};

// Compiles `pattern` for formatting (parsing = false) or parsing. Returns nullptr and fills `error` when Spark
// rejects the pattern.
std::shared_ptr<const Pattern> compile(std::string_view pattern, bool parsing, PatternError* error);

// The same, through a thread local cache of the last pattern (per parsing flag).
std::shared_ptr<const Pattern> compile_cached(std::string_view pattern, bool parsing, PatternError* error);

// Formats a session wall clock (years 1..9999). `v42` selects the JDK 21 meaning of F (Spark 4.2).
void format(const Pattern& pattern, int year, int month, int day, int hour, int minute, int second,
            int microsecond, const cctz::time_zone& session_zone, bool v42, std::string* out);

struct ParseResult {
    // the instant
    int64_t epoch_seconds = 0;
    int microsecond = 0;
    // the instant as a wall clock of the session zone
    int year = 1970;
    int month = 1;
    int day = 1;
    int hour = 0;
    int minute = 0;
    int second = 0;
    // on failure: where the parse stopped, and whether the text had more characters than the pattern (Java's
    // "unparsed text found") or the fields did not resolve to a date and time ("could not be parsed: ...")
    size_t error_index = 0;
    bool unparsed_text = false;
    bool resolve_failed = false;
};

// Parses `text`; false when Spark's new parser rejects it (DateTimeParseException) or the result is outside the
// DATETIME years 1..9999 (`out_of_range` is then set: Spark has a value there).
bool parse(std::string_view text, const Pattern& pattern, const cctz::time_zone& session_zone, ParseResult* result,
           bool* out_of_range);

} // namespace starrocks::spark_dtf
