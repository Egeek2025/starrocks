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

// Spark dialect number formatting. Spark 3.5.2 implements to_char/to_varchar for numeric inputs as
// ToCharacter(decimal, format), backed by ToNumberParser. The FE casts the other numeric inputs to
// DECIMAL128 (DECIMAL(38, 18)) before the call; the date and binary forms are handled by the FE.
//
// Spark 3.5.2 only accepts DECIMAL input and requires a foldable format (a column format is rejected
// with NON_FOLDABLE_INPUT), so the FE normally passes a constant pattern. The BE still supports a
// per-row pattern defensively, compiling it on change with a last-pattern cache.
class SparkNumberFormatFunctions {
public:
    // spark_to_char(DECIMAL128, VARCHAR) -> VARCHAR
    static StatusOr<ColumnPtr> to_char(FunctionContext* context, const Columns& columns);

    // spark_format_number(BIGINT | FLOAT | DOUBLE | DECIMAL128 x, INT d | VARCHAR pattern, TINYINT version_mode) -> VARCHAR:
    // Spark's format_number, java.text.DecimalFormat with Locale.US and HALF_EVEN (phase 2 batch 13; defined in
    // spark_format_number.cpp). d < 0 or a NULL argument is NULL; an empty pattern is "#,###,###,###,###,###,##0".
    // version_mode picks the Java digits of a DOUBLE (0 Spark 3.5 on Java 17, 1 Spark 4.2 on Java 21).
    static StatusOr<ColumnPtr> format_number(FunctionContext* context, const Columns& columns);
};

} // namespace starrocks
