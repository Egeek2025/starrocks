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

class SparkJsonFunctions {
public:
    // spark_to_json(STRUCT | MAP | ARRAY, TINYINT version_mode) -> VARCHAR: Spark's to_json with the default
    // options, the compact text of Spark's JacksonGenerator. A NULL struct field is left out (ignoreNullFields),
    // a NULL array element or map value is written as null, numbers are written as Java writes them
    // (Double/Float.toString, BigDecimal.toString), NaN and the infinities as the strings "NaN", "Infinity" and
    // "-Infinity", a DATE as "yyyy-MM-dd", a DATETIME as "yyyy-MM-dd'T'HH:mm:ss.SSSXXX" in the session time zone,
    // a binary as Base64. A map key is the text of Spark's internal value: the days since the epoch for a DATE,
    // the microseconds since the epoch for a DATETIME.
    static StatusOr<ColumnPtr> to_json(FunctionContext* context, const Columns& columns);
    // Batch 16: spark_complex_to_string(ARRAY | MAP | STRUCT, TINYINT version_mode) -> VARCHAR, Spark's CAST of the
    // value to STRING ("[1, null]", "{a -> 1}", "{1, x}"); the elements are written as Spark casts them to STRING, a
    // FLOAT or DOUBLE with the Java text of the Spark version. A NULL value is NULL.
    static StatusOr<ColumnPtr> complex_to_string(FunctionContext* context, const Columns& columns);
};

} // namespace starrocks
