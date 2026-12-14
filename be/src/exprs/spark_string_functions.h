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

#include "common/status.h"
#include "exprs/function_context.h"
#include "exprs/function_helper.h"

namespace starrocks {

// Spark dialect CAST(VARCHAR AS TINYINT/SMALLINT/INT/BIGINT). Spark 3.5.2 parses the string with
// UTF8String.toByte/toShort/toInt/toLong:
// leading and trailing whitespace/ISO-control bytes are trimmed, one optional sign is accepted, scientific
// notation is rejected, and a single fractional part is either truncated towards zero (CAST in non ANSI mode)
// or rejected (CAST in ANSI mode and TRY_CAST). An invalid or out-of-range string is NULL in the lenient forms
// and an error in the ANSI form. The FE rewrites a non-constant string source to these functions at analysis
// time, so the explicit call is what a view definition keeps; any other source keeps the StarRocks cast.
class SparkStringFunctions {
public:
    // spark_string_to_int(VARCHAR) -> INT, lenient: NULL on invalid input.
    static StatusOr<ColumnPtr> string_to_int(FunctionContext* context, const Columns& columns);
    // spark_string_to_int_ansi(VARCHAR) -> INT, strict: an error on invalid input.
    static StatusOr<ColumnPtr> string_to_int_ansi(FunctionContext* context, const Columns& columns);
    // spark_string_to_bigint(VARCHAR) -> BIGINT, lenient: NULL on invalid input.
    static StatusOr<ColumnPtr> string_to_bigint(FunctionContext* context, const Columns& columns);
    // spark_string_to_bigint_ansi(VARCHAR) -> BIGINT, strict: an error on invalid input.
    static StatusOr<ColumnPtr> string_to_bigint_ansi(FunctionContext* context, const Columns& columns);
    // The TINYINT/SMALLINT ANSI forms differ from string_to_int_ansi in the range check: the value has to fit the
    // target type, because the enclosing TINYINT/SMALLINT cast would return NULL instead of raising an error.
    // spark_string_to_tinyint_ansi(VARCHAR) -> TINYINT, strict: an error on invalid or out-of-range input.
    static StatusOr<ColumnPtr> string_to_tinyint_ansi(FunctionContext* context, const Columns& columns);
    // spark_string_to_smallint_ansi(VARCHAR) -> SMALLINT, strict: an error on invalid or out-of-range input.
    static StatusOr<ColumnPtr> string_to_smallint_ansi(FunctionContext* context, const Columns& columns);
    // spark_bool_to_string(BOOLEAN) -> VARCHAR: "true"/"false" like Spark's CAST(boolean AS STRING); NULL stays NULL.
    static StatusOr<ColumnPtr> bool_to_string(FunctionContext* context, const Columns& columns);
    // spark_double_to_string(DOUBLE, TINYINT digit_mode) / spark_float_to_string(FLOAT, TINYINT digit_mode) ->
    // VARCHAR: java.lang.Double/Float.toString (handbook N-I8). digit_mode is a constant chosen by the FE at
    // analysis time: 0 = Java 8-17 FloatingDecimal digits (Spark 3.5), 1 = Java 19+ shortest digits.
    static StatusOr<ColumnPtr> double_to_string(FunctionContext* context, const Columns& columns);
    static StatusOr<ColumnPtr> float_to_string(FunctionContext* context, const Columns& columns);
    // CAST(VARCHAR AS DOUBLE/FLOAT/DECIMAL/DATE/TIMESTAMP/BOOLEAN) in ANSI mode and the try_* variants
    // (phase 2, batch 3). The last argument is the constant eval_mode: ANSI raises [CAST_INVALID_INPUT],
    // LEGACY/TRY return the Spark ansi=false value (NULL for a malformed string; a decimal overflow is
    // returned as NULL by the native cast, so it cannot be told apart from a malformed input here).
    DEFINE_VECTORIZED_FN(string_to_double);
    DEFINE_VECTORIZED_FN(string_to_float);
    DEFINE_VECTORIZED_FN(string_to_decimal);
    DEFINE_VECTORIZED_FN(string_to_date);
    DEFINE_VECTORIZED_FN(string_to_timestamp);
    DEFINE_VECTORIZED_FN(string_to_boolean);
    // parse_url(url, part, eval_mode): java.net.URI.getXxx semantics; an invalid URL raises [INVALID_URL] in
    // ANSI mode and returns NULL in LEGACY/TRY. The part name is case sensitive like Spark.
    DEFINE_VECTORIZED_FN(parse_url);
    // spark_encode(str, charset, version_mode) -> VARBINARY: Spark's encode for UTF-8, US-ASCII, ISO-8859-1, UTF-16,
    // UTF-16BE, UTF-16LE and UTF-32 (phase 2 batch 13; defined in spark_encode.cpp). version_mode 0 is Spark 3.5
    // (Java aliases, '?' for an unmappable character), 1 is Spark 4.2 (canonical names only, an unmappable
    // character raises [MALFORMED_CHARACTER_CODING]).
    static StatusOr<ColumnPtr> encode(FunctionContext* context, const Columns& columns);
};

} // namespace starrocks
