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

#include <string>

#include "column/column.h"
#include "column/column_helper.h"
#include "common/statusor.h"
#include "util/java_double_to_string.h"

namespace starrocks {

// The Spark version mode argument of the spark_* functions that depend on the Java runtime of the Spark version:
// a TINYINT constant chosen by the FE at analysis time, 0 for Spark 3.5 (Java 17) and 1 for Spark 4.2 (Java 21).
// It is the DigitMode of util/java_double_to_string.h. It has to be a constant, so that a view keeps the mode it
// was analyzed with.
inline StatusOr<DigitMode> spark_version_mode(const ColumnPtr& column, const char* function_name) {
    if (column == nullptr || !column->is_constant() || column->only_null()) {
        return Status::InvalidArgument(std::string(function_name) + ": the version mode must be a non-NULL constant");
    }
    DigitMode mode;
    const int64_t value = ColumnHelper::get_const_value<TYPE_TINYINT>(column);
    if (!parse_digit_mode(value, &mode)) {
        return Status::InvalidArgument(std::string(function_name) + ": unknown version mode " + std::to_string(value));
    }
    return mode;
}

} // namespace starrocks
