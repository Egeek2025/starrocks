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

#include "column/vectorized_fwd.h"
#include "exprs/function_context.h"
#include "exprs/function_helper.h"

namespace starrocks {

// Spark SQL dialect date functions:
//
//   spark_date_format(DATETIME, VARCHAR)    -> VARCHAR
//   spark_to_date(VARCHAR, VARCHAR)         -> DATE
//   spark_to_timestamp(VARCHAR, VARCHAR)    -> DATETIME
//   spark_unix_timestamp(VARCHAR, VARCHAR)  -> BIGINT
//   spark_months_between(DATETIME, DATETIME[, BOOLEAN]) -> DOUBLE
//
// The second argument is a java.text.SimpleDateFormat pattern interpreted the way Spark 3.5
// does with timeParserPolicy=LEGACY: formatting and non-lenient parsing use
// SimpleDateFormat(pattern, Locale.US). Supported letters:
//
//   G y Y M L w W D d F E u a H k K h m s S z Z X
//
// plus quoted literals and '' for a literal apostrophe. Any other ASCII letter is rejected with
// SimpleDateFormat's "Illegal pattern character 'x'" error. `S` is the millisecond value padded
// to the number of S characters (so `ss.SSSSSS` prints `.000123` for 123456 microseconds).
//
// Week letters follow java.util.Calendar's Locale.US defaults actually used by
// SimpleDateFormat: Sunday is the first day of the week and minimalDaysInFirstWeek is 1.
// `u` is the ISO day of week (Monday=1 .. Sunday=7). The timezone letters read the session
// timezone (`FunctionContext::state()->timezone_obj()`): `X`/`Z` format the session offset and
// `z` prints its abbreviation (Asia/Shanghai -> CST). A host without a runtime state falls back
// to UTC, matching other BE date functions.
//
// Parsing starts at the first character, ignores trailing text, follows SimpleDateFormat's
// digit-width rules (the width is obeyed only when the next pattern token is a numeric field),
// defaults missing fields to 1970-01-01 00:00:00 and returns NULL on failure (ansi=false).
//
// NULL input or NULL pattern yields NULL. A pattern that cannot be compiled fails the query with
// Status::InvalidArgument, matching Spark's IllegalArgumentException for invalid patterns.
//
// Batch 29 (audit-b29.md): with a constant TINYINT time parser policy argument (CORRECTED or EXCEPTION, the defaults
// of Spark 4.2 and 3.5) the functions follow java.time.format.DateTimeFormatter instead, see
// spark_datetime_formatter.h:
//
//   spark_date_format(DATETIME, VARCHAR, TINYINT policy)
//   spark_from_unixtime(BIGINT, VARCHAR, TINYINT policy)
//   spark_to_date / spark_to_timestamp / spark_unix_timestamp(VARCHAR, VARCHAR, TINYINT policy, TINYINT eval_mode)
//
// policy is 1 (CORRECTED) or 2 (EXCEPTION), plus 4 for Spark 4.2. EXCEPTION raises
// INCONSISTENT_BEHAVIOR_CROSS_VERSION.PARSE_DATETIME_BY_NEW_PARSER in every eval_mode when the new parser rejects a
// value that the LEGACY parser accepts.
//
// Constant patterns are compiled once per evaluation through a thread-local last-pattern cache.
// The current functions.py registration does not declare prepare/close callbacks, so the cache
// (not a prepare step) is what makes constant and column patterns cheap. Nothing is cached by
// pattern *value* across rows: a column pattern that changes on every row compiles per row.
class SparkDateFunctions {
public:
    DEFINE_VECTORIZED_FN(date_format);
    DEFINE_VECTORIZED_FN(to_date);
    DEFINE_VECTORIZED_FN(to_timestamp);
    DEFINE_VECTORIZED_FN(unix_timestamp);
    // spark_unix_timestamp(DATETIME) -> BIGINT: the session wall clock as an instant, no clamping before 1970.
    DEFINE_VECTORIZED_FN(unix_timestamp_datetime);
    // spark_unix_timestamp(DATE) -> BIGINT: the start of the day in the session time zone.
    DEFINE_VECTORIZED_FN(unix_timestamp_date);
    // spark_unix_timestamp(VARCHAR) -> BIGINT: the two argument form with 'yyyy-MM-dd HH:mm:ss'.
    DEFINE_VECTORIZED_FN(unix_timestamp_default_format);
    // spark_from_unixtime(BIGINT[, VARCHAR]) -> VARCHAR: negative seconds allowed, default 'yyyy-MM-dd HH:mm:ss'.
    DEFINE_VECTORIZED_FN(from_unixtime);
    DEFINE_VECTORIZED_FN(months_between);
    // spark_make_date(INT year, INT month, INT day, TINYINT eval_mode) -> DATE
    // (phase 2, batch 3). ANSI raises [DATETIME_FIELD_OUT_OF_BOUNDS] for an out-of-range field, LEGACY/TRY
    // return NULL. The mode is the fourth, constant argument.
    DEFINE_VECTORIZED_FN(make_date);
    // spark_timestamp_to_tinyint/smallint/int/bigint(DATETIME, BOOLEAN null_on_overflow) -> `Type`: CAST(TIMESTAMP AS
    // integral). Seconds of the session wall clock as an instant, floored; the low bits of the target width when
    // null_on_overflow is false (Spark 3.5), NULL when the value does not fit when it is true (Spark 4.2).
    // BIGINT is the number of seconds, the flag has no effect on it.
    DEFINE_VECTORIZED_FN_TEMPLATE(timestamp_to_integral);
    // Batch 18 (audit-b18.md, M5): spark_timestamp_to_micros(DATETIME) -> BIGINT, the microseconds of the session wall
    // clock as an instant (Spark's internal TimestampType value, unix_micros): the floored epoch seconds of
    // timestamp_to_integral times 1000000 plus the fraction, which a DATETIME stores as a non negative microsecond.
    // The FE builds CAST(TIMESTAMP AS DOUBLE/FLOAT/DECIMAL) of the Spark dialect on it.
    DEFINE_VECTORIZED_FN(timestamp_to_micros);
};

} // namespace starrocks
