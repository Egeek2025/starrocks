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

#include <algorithm>
#include <cstddef>
#include <cstdint>
#include <string>
#include <string_view>
#include <vector>

#include "column/column.h"
#include "column/const_column.h"
#include "column/nullable_column.h"
#include "common/status.h"
#include "exprs/function_context.h"
#include "gutil/casts.h"

namespace starrocks {

// The evaluation mode the frontend fixes at analysis time for the Spark dialect raising functions.
//
//   LEGACY: Spark's ansi=false (and Spark 4.2's "corrected" mode for the operators that keep a lenient form):
//           the overflow / invalid input yields the Spark value (wrapped integer, saturated cast, NULL for a
//           division by zero, ...).
//   ANSI:   Spark's ansi=true: the overflow / invalid input fails the query with an error message that starts
//           with the Spark error class, e.g. "[DIVIDE_BY_ZERO] Division by zero.".
//   TRY:    the try_* variants (try_add, try_divide, try_element_at, ...): the overflow / invalid input yields
//           NULL. The mode is only used by the FE rewrites that exist in the Spark dialect; a try_* function
//           that Spark does not provide is not added.
//
// The mode is always the last argument of the function and is a constant column. It is never NULL.
enum class SparkEvalMode : int8_t {
    LEGACY = 0,
    ANSI = 1,
    TRY = 2,
};

// Builds the error a raising function returns in ANSI mode. Spark prints the error class in brackets as the
// first token of the message, e.g. "[DIVIDE_BY_ZERO] Division by zero.". The client sees the class because the
// BE status message is forwarded as is; the harness only compares the class (the first bracket group).
inline Status spark_error(const std::string& error_class, const std::string& message) {
    return Status::InvalidArgument("[" + error_class + "] " + message);
}

// Reads the constant eval_mode argument at `index`.
//
// The argument is a constant column: either the ConstColumn the expression evaluation produced for a literal,
// or the constant column recorded on the context. Any other shape is a programming error of the FE rewrite and
// returns an error instead of silently falling back to LEGACY.
inline StatusOr<SparkEvalMode> spark_eval_mode(FunctionContext* context, const Columns& columns, size_t index) {
    ColumnPtr constant;
    if (index < columns.size() && columns[index] != nullptr && columns[index]->is_constant()) {
        constant = columns[index];
    } else if (context != nullptr) {
        ColumnPtr from_context = context->get_constant_column(static_cast<int>(index));
        if (from_context != nullptr && from_context->is_constant()) {
            constant = std::move(from_context);
        }
    }
    if (constant == nullptr) {
        return Status::InternalError("spark eval_mode argument must be a constant column");
    }
    const ColumnPtr& data = down_cast<const ConstColumn*>(constant.get())->data_column();
    if (data->only_null() || data->is_null(0)) {
        return Status::InternalError("spark eval_mode argument must not be NULL");
    }
    const int8_t mode = data->get(0).get<int8_t>();
    switch (mode) {
    case static_cast<int8_t>(SparkEvalMode::LEGACY):
        return SparkEvalMode::LEGACY;
    case static_cast<int8_t>(SparkEvalMode::ANSI):
        return SparkEvalMode::ANSI;
    case static_cast<int8_t>(SparkEvalMode::TRY):
        return SparkEvalMode::TRY;
    default:
        return Status::InternalError("unknown spark eval_mode " + std::to_string(mode));
    }
}

// Convenience for the legacy functions whose original two/one argument registration is still accepted
// (a missing mode argument means the StarRocks call sites and the older tests keep working).
inline StatusOr<SparkEvalMode> spark_eval_mode_or_legacy(FunctionContext* context, const Columns& columns,
                                                         size_t index) {
    if (index >= columns.size()) {
        return SparkEvalMode::LEGACY;
    }
    return spark_eval_mode(context, columns, index);
}

// Reads the eval_mode of one row from an argument column. The aggregator unpacks a constant argument into a
// regular per-row column before it reaches the aggregate, so the mode must be read by row; a ConstColumn is
// still accepted (every row reads the single value). A missing or NULL row keeps LEGACY, so a call made without
// the mode still behaves like the StarRocks function.
inline int8_t spark_agg_eval_mode(const Column* column, size_t row) {
    if (column == nullptr) {
        return static_cast<int8_t>(SparkEvalMode::LEGACY);
    }
    const Column* data = column;
    bool constant = false;
    if (data->is_constant()) {
        data = down_cast<const ConstColumn*>(data)->data_column().get();
        constant = true;
    }
    const size_t index = constant ? 0 : row;
    if (index >= data->size()) {
        return static_cast<int8_t>(SparkEvalMode::LEGACY);
    }
    if (data->is_nullable()) {
        const auto* nullable = down_cast<const NullableColumn*>(data);
        if (nullable->is_null(index)) {
            return static_cast<int8_t>(SparkEvalMode::LEGACY);
        }
        data = nullable->data_column().get();
    }
    return data->get(index).get<int8_t>();
}

// Reads the eval_mode from one constant argument column. Aggregate functions have no access to the constant
// columns recorded on the context, so they read the mode from their own argument column instead. A missing or
// NULL argument keeps LEGACY, so a call made without the mode still behaves like the StarRocks function.
inline int8_t spark_agg_eval_mode(const Column* column) {
    if (column == nullptr || !column->is_constant()) {
        return static_cast<int8_t>(SparkEvalMode::LEGACY);
    }
    const Column* data = down_cast<const ConstColumn*>(column)->data_column().get();
    if (data->is_nullable()) {
        const auto* nullable = down_cast<const NullableColumn*>(data);
        if (nullable->is_null(0)) {
            return static_cast<int8_t>(SparkEvalMode::LEGACY);
        }
        data = nullable->data_column().get();
    }
    return data->get(0).get<int8_t>();
}

// True when the mode raises an error instead of returning the Spark value / NULL.
inline bool spark_mode_raises(SparkEvalMode mode) {
    return mode == SparkEvalMode::ANSI;
}

// Canonical lists of the functions that can raise a Spark error. They tie phase 2 batch 3 (the eval_mode
// variants) and batch 4 (lazy evaluation) together: Expr::may_raise_error() reads them to decide whether a
// branch of AND/OR/IF/IFNULL/COALESCE/CASE may be evaluated only on the rows the operator selects, and the FE
// keeps the same list (SparkRaisingFunctions.SPARK_RAISING_FUNCTIONS) for its common-subexpression-reuse rule.
// Keep them in sync with the functions registered in gensrc/script/functions.py; both sides have a UT that
// compares its constant against this contract.

// Functions that raise only when their constant TINYINT `eval_mode` last argument is ANSI (1). The same name
// can also have an overload without the mode argument (spark_unix_timestamp), so the caller must check the
// argument list, not just the name. Aggregate functions (spark_sum, spark_avg) take the mode as their second
// argument. TRY (2) never raises.
inline const std::vector<std::string> kSparkEvalModeRaisingFunctions = {
        "spark_abs",
        "spark_add",
        "spark_avg",
        "spark_cast_decimal",
        "spark_cast_integral",
        "spark_conv",
        "spark_decimal_add",
        "spark_decimal_check",
        "spark_decimal_div_check",
        "spark_decimal_divide",
        "spark_decimal_multiply",
        "spark_decimal_subtract",
        "spark_divide",
        "spark_int_divide",
        "spark_make_date",
        "spark_multiply",
        "spark_negate",
        "spark_parse_url",
        "spark_pmod",
        "spark_remainder",
        "spark_round",
        "spark_string_to_boolean",
        "spark_string_to_date",
        "spark_string_to_decimal",
        "spark_string_to_double",
        "spark_string_to_float",
        "spark_string_to_timestamp",
        "spark_subtract",
        "spark_sum",
        "spark_to_date",
        "spark_to_timestamp",
        "spark_unix_timestamp",
};

// Functions that raise on invalid input regardless of any eval_mode argument.
// assert_true and raise_error are deliberately not listed (phase2-later gap): assert_true is a native function
// that reports its failure by throwing std::runtime_error, which the eager-first conditional evaluation does not
// treat as a row error, so listing it would not give the Spark lazy semantics and would change the conditional
// expressions of the default dialect (lazy path, no JIT); raise_error is not registered in the backend.
inline const std::vector<std::string> kSparkAlwaysRaisingFunctions = {
        // [DECIMAL_PRECISION_EXCEEDS_MAX_PRECISION] / [NUMERIC_VALUE_OUT_OF_RANGE.WITHOUT_SUGGESTION] in every mode
        // when the rounded DECIMAL does not fit 38 digits; a result type below 38 digits cannot overflow, see
        // spark_hooks::compute_may_raise_error (batch 9)
        "spark_decimal_round",
        // INVALID_INDEX_OF_ZERO for a part number of 0 in every mode; a constant part number cannot raise, see
        // spark_hooks::compute_may_raise_error (audit-plan-fixes-c.md C5)
        "spark_split_part",
        "spark_string_to_bigint_ansi",
        "spark_string_to_int_ansi",
        "spark_string_to_smallint_ansi",
        "spark_string_to_tinyint_ansi",
};

// Union of the two lists above, sorted. This is the constant the FE mirrors.
inline const std::vector<std::string> kSparkRaisingFunctions = [] {
    std::vector<std::string> names = kSparkEvalModeRaisingFunctions;
    names.insert(names.end(), kSparkAlwaysRaisingFunctions.begin(), kSparkAlwaysRaisingFunctions.end());
    std::sort(names.begin(), names.end());
    return names;
}();

inline bool spark_function_raises_in_eval_mode(const std::string& name) {
    return std::find(kSparkEvalModeRaisingFunctions.begin(), kSparkEvalModeRaisingFunctions.end(), name) !=
           kSparkEvalModeRaisingFunctions.end();
}

inline bool spark_function_always_raises(const std::string& name) {
    return std::find(kSparkAlwaysRaisingFunctions.begin(), kSparkAlwaysRaisingFunctions.end(), name) !=
           kSparkAlwaysRaisingFunctions.end();
}

// True when `status` is the error a raising function reports for one invalid row: spark_error() builds it as
// Status::InvalidArgument("[CLASS] message"), with the Spark error class in brackets as the first token.
// The conditional expressions use it to tell "this chunk has to be re-evaluated lazily, a row the operator
// does not select is responsible" from a genuine failure (an internal error, a cancellation, ...), which they
// propagate unchanged.
inline bool spark_status_is_row_error(const Status& status) {
    if (!status.is_invalid_argument()) {
        return false;
    }
    const std::string_view message = status.message();
    if (message.size() < 4 || message[0] != '[') {
        return false;
    }
    const size_t close = message.find(']');
    return close != std::string_view::npos && close > 1 && close + 1 < message.size() && message[close + 1] == ' ';
}

// Functions whose value may change between two evaluations of the same chunk. Mirrors the FE set
// FunctionSet.nonDeterministicFunctions (fe/fe-core/src/main/java/com/starrocks/catalog/FunctionSet.java):
// rand, random, uuid, uuid_numeric, uuid_v7, uuid_v7_numeric, query_id, sleep. The eager-first conditional
// evaluation must not evaluate such a subtree twice, so it takes the lazy path from the start, with no
// recompute.
inline const std::vector<std::string> kNonDeterministicFunctions = {
        "query_id", "rand", "random", "sleep", "uuid", "uuid_numeric", "uuid_v7", "uuid_v7_numeric"};

inline bool spark_function_is_nondeterministic(const std::string& name) {
    return std::find(kNonDeterministicFunctions.begin(), kNonDeterministicFunctions.end(), name) !=
           kNonDeterministicFunctions.end();
}

} // namespace starrocks
