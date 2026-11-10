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
};

} // namespace starrocks
