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

// Spark dialect map functions (phase 2 batch 13, batch13-p0-functions.md section 2.4).
class SparkMapFunctions {
public:
    // spark_map_from_entries(ARRAY<STRUCT<k, v>>) -> MAP<k, v>: Spark's map_from_entries with the default
    // spark.sql.mapKeyDedupPolicy=EXCEPTION. A NULL array or an array with a NULL element (struct) is a NULL map;
    // a NULL key raises [NULL_MAP_KEY] and a repeated key [DUPLICATED_MAP_KEY]; the entries keep the order of the
    // array. The FE checks the element type (a struct of exactly two fields) and deduces the map type.
    static StatusOr<ColumnPtr> map_from_entries(FunctionContext* context, const Columns& columns);
};

} // namespace starrocks
