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

namespace starrocks::spark_hooks {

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
        return true;
    }
    if (!spark_function_raises_in_eval_mode(name) || expr.children().empty()) {
        return false;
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
