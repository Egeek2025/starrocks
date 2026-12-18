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

#include "exprs/spark_dialect_hooks.h"

#include <string>
#include <vector>

#include "column/column_helper.h"
#include "exprs/literal.h"
#include "exprs/spark_errors.h"
#include "gutil/casts.h"
#include "util/decimal_types.h"

namespace starrocks::spark_hooks {

// The part number of spark_split_part(str, delimiter, part) is an INT literal that is NULL or not 0.
static bool spark_split_part_index_is_safe_constant(const Expr& expr) {
    if (expr.children().size() != 3) {
        return false;
    }
    const Expr* part = expr.children()[2];
    if (part->type().type != TYPE_INT || !part->is_literal()) {
        return false;
    }
    const ColumnPtr& value = down_cast<const VectorizedLiteral*>(part)->value();
    if (value == nullptr || value->size() == 0) {
        return false;
    }
    if (value->only_null()) {
        return true;
    }
    const Column* data = ColumnHelper::get_data_column(value.get());
    return data->size() > 0 && data->get(0).get<int32_t>() != 0;
}

// The constant policy argument (the third of four) of the Spark pattern parsing functions is EXCEPTION.
static bool spark_pattern_policy_is_exception(const Expr& expr) {
    const std::string& name = expr.fn().name.function_name;
    if (expr.children().size() != 4 ||
        (name != "spark_to_date" && name != "spark_to_timestamp" && name != "spark_unix_timestamp")) {
        return false;
    }
    const Expr* policy = expr.children()[2];
    if (policy->type().type != TYPE_TINYINT || !policy->is_literal()) {
        return false;
    }
    const ColumnPtr& value = down_cast<const VectorizedLiteral*>(policy)->value();
    if (value == nullptr || value->size() == 0 || value->only_null()) {
        return false;
    }
    const Column* data = ColumnHelper::get_data_column(value.get());
    return data->size() > 0 && (data->get(0).get<int8_t>() & 3) == 2;
}

// Moved from Expr::compute_may_raise_error() (expr.cpp). Mechanical replacement: `_children` becomes
// `expr.children()`, `_fn` becomes `expr.fn()`.
bool compute_may_raise_error(const Expr& expr) {
    for (const Expr* child : expr.children()) {
        if (child->may_raise_error()) {
            return true;
        }
    }
    const std::string& name = expr.fn().name.function_name;
    if (name.empty()) {
        return false;
    }
    if (spark_function_always_raises(name)) {
        if (name == "spark_decimal_round") {
            // the RoundBase result type has room for the rounded value unless it is bounded at 38 digits (batch 9),
            // the same rule as SparkRaisingFunctions.decimalRoundCannotRaise
            return expr.type().precision >= decimal_precision_limit<int128_t>;
        }
        // spark_split_part raises only for a part number of 0, so a constant part number (NULL, or non zero: the FE
        // rejects a constant 0) cannot raise. The same rule as SparkRaisingFunctions.splitPartCannotRaise.
        return !(name == "spark_split_part" && spark_split_part_index_is_safe_constant(expr));
    }
    if (!spark_function_raises_in_eval_mode(name) || expr.children().empty()) {
        return false;
    }
    // Batch 29: spark_to_date/spark_to_timestamp/spark_unix_timestamp(value, pattern, policy, eval_mode) raise
    // INCONSISTENT_BEHAVIOR_CROSS_VERSION in every eval_mode when the policy is EXCEPTION (2, 6 in Spark 4.2), the
    // same rule as SparkRaisingFunctions.raisesUnderExceptionPolicy.
    if (spark_pattern_policy_is_exception(expr)) {
        return true;
    }
    // The eval_mode argument is the last one, except for the aggregates (spark_sum/spark_avg), which take it
    // as their second argument.
    size_t mode_index = expr.children().size() - 1;
    if (expr.children().size() > 1 && (name == "spark_sum" || name == "spark_avg")) {
        mode_index = 1;
    }
    const Expr* mode = expr.children()[mode_index];
    // An overload without the mode argument (spark_unix_timestamp) must not read its value argument as one.
    if (mode->type().type != TYPE_TINYINT || !mode->is_literal()) {
        return false;
    }
    const ColumnPtr& value = down_cast<const VectorizedLiteral*>(mode)->value();
    if (value == nullptr || value->size() == 0 || value->only_null()) {
        return false;
    }
    const Column* data = ColumnHelper::get_data_column(value.get());
    return data->size() > 0 && data->get(0).get<int8_t>() == static_cast<int8_t>(SparkEvalMode::ANSI);
}

} // namespace starrocks::spark_hooks
