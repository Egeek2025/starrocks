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

#include <cstdint>

#include "exprs/function_context.h"
#include "exprs/function_helper.h"

namespace starrocks {

#ifdef BE_TEST
// Test-only observability for the whole-column paths of audit-b3-r7 (P2/P3): how often spark_cast_decimal<BIGINT>
// and spark_decimal_<op> took the batch path instead of the row-wise ColumnViewer/ColumnBuilder loop. A test
// resets the counter, calls the function on a non-constant column and asserts the batch path ran; the semantic
// assertions of the same test compare its output with the row-wise path. Neither symbol exists in a release
// build.
inline int64_t& spark_cast_decimal_batch_count() {
    static thread_local int64_t count = 0;
    return count;
}

inline int64_t& spark_decimal_arithmetic_batch_count() {
    static thread_local int64_t count = 0;
    return count;
}
#endif

// Spark dialect arithmetic that has to raise a Spark error class in ANSI mode (phase 2, batch 3).
//
//   spark_add<T>(T, T, TINYINT eval_mode)       -> T
//   spark_subtract<T>(T, T, TINYINT)            -> T
//   spark_multiply<T>(T, T, TINYINT)            -> T
//   spark_negate<T>(T, TINYINT)                 -> T
//   spark_abs<T>(T, TINYINT)                    -> T
//   spark_divide(DOUBLE, DOUBLE, TINYINT)       -> DOUBLE
//   spark_int_divide(BIGINT, BIGINT, TINYINT)   -> BIGINT
//   spark_remainder<T>(T, T, TINYINT)           -> T
//   spark_decimal_check(DECIMAL128, DECIMAL128, DECIMAL128, TINYINT)     -> DECIMAL128
//   spark_decimal_div_check(DECIMAL128, DECIMAL128, DECIMAL128, TINYINT) -> DECIMAL128
//   spark_decimal_add/subtract/multiply/divide(DECIMAL128, DECIMAL128, TINYINT) -> DECIMAL128
//   spark_cast_decimal<SourceType>(value, INT p, INT s, TINYINT) -> DECIMAL128(p, s)
//
// The last argument is always the constant eval_mode: LEGACY keeps the Spark ansi=false value (wrapped
// integer, NULL for a division by zero), ANSI raises the Spark error class, TRY returns NULL. DECIMAL
// + - * are evaluated by the native decimal functions and then passed through spark_decimal_check(result,
// left, right, mode), which detects both the int128 overflow (result NULL, both sources non-NULL) and a
// result outside the DECIMAL(p, s) precision: ANSI raises, LEGACY/TRY turn that row NULL.
class SparkMathFunctions {
public:
    DEFINE_VECTORIZED_FN_TEMPLATE(spark_add);
    DEFINE_VECTORIZED_FN_TEMPLATE(spark_subtract);
    DEFINE_VECTORIZED_FN_TEMPLATE(spark_multiply);
    DEFINE_VECTORIZED_FN_TEMPLATE(spark_negate);
    DEFINE_VECTORIZED_FN_TEMPLATE(spark_abs);
    DEFINE_VECTORIZED_FN(spark_divide);
    DEFINE_VECTORIZED_FN(spark_int_divide);
    DEFINE_VECTORIZED_FN_TEMPLATE(spark_remainder);
    DEFINE_VECTORIZED_FN(decimal_check);
    DEFINE_VECTORIZED_FN(decimal_div_check);
    // spark_decimal_add/subtract/multiply/divide(DECIMAL128, DECIMAL128, TINYINT eval_mode) -> DECIMAL(p, s):
    // the exact result, computed in 256 bits from the operands' own scales and rounded HALF_UP to the precision
    // and scale of the return type, which is Spark's result type (DecimalType.adjustPrecisionScale) pinned by
    // the FE. The FE uses them for every DECIMAL division and for the + - * whose exact result needs more than
    // 38 digits; the other + - * keep the native operator under spark_decimal_check.
    DEFINE_VECTORIZED_FN(decimal_add);
    DEFINE_VECTORIZED_FN(decimal_subtract);
    DEFINE_VECTORIZED_FN(decimal_multiply);
    DEFINE_VECTORIZED_FN(decimal_divide);
    // spark_cast_integral<TargetType, SourceType>(source, eval_mode) -> TargetType: TINYINT/SMALLINT/INT/BIGINT
    // from BIGINT/DOUBLE/FLOAT/DECIMAL128.
    template <LogicalType Type, LogicalType SourceType>
    static StatusOr<ColumnPtr> cast_integral(FunctionContext* context, const Columns& columns);
    // spark_conv(VARCHAR value, TINYINT from_base, TINYINT to_base, TINYINT eval_mode) -> VARCHAR.
    DEFINE_VECTORIZED_FN(conv);
    // spark_cast_decimal<SourceType>(value, INT precision, INT scale, TINYINT eval_mode) -> DECIMAL128:
    // the explicit numeric -> DECIMAL cast of a DECIMAL128, BIGINT or DOUBLE source. The value is rescaled to
    // the target scale with HALF_UP (a DOUBLE through its Java decimal form, so NaN/Infinity stay NULL); a value
    // that does not fit DECIMAL(precision, scale) is NULL in LEGACY/TRY and NUMERIC_VALUE_OUT_OF_RANGE in ANSI.
    // The FE sets the return type to the cast target DECIMAL(p, s) and keeps p > 38 and the other sources on the
    // native cast.
    template <LogicalType SourceType>
    static StatusOr<ColumnPtr> cast_decimal(FunctionContext* context, const Columns& columns);
    // spark_round<T>(T value, INT scale, TINYINT eval_mode) -> T (HALF_UP, the TINYINT/SMALLINT/INT/BIGINT
    // forms stay in the same type and wrap in LEGACY). Batch 9: spark_round<T>(T value, INT scale, TINYINT mode,
    // TINYINT eval_mode) takes the rounding mode of exprs/spark_rounding.h (bround is HALF_EVEN).
    DEFINE_VECTORIZED_FN_TEMPLATE(spark_round);
    // Batch 9 (R1): spark_decimal_round(DECIMAL128 value, INT scale, TINYINT mode, TINYINT error_style) ->
    // DECIMAL(p, s), the exact rounding of round/bround/ceil/floor of a DECIMAL to the pinned RoundBase type; a
    // result that does not fit the 38 digit bound raises the error of the Spark version (error_style 0: 3.5.2,
    // 1: 4.2.0) in every mode. spark_double_round<T>(T value, INT scale, TINYINT mode, TINYINT digit_mode) -> T for
    // DOUBLE/FLOAT, the rounding of the Java decimal form (Double.toString) of the value, never raises.
    DEFINE_VECTORIZED_FN(spark_decimal_round);
    DEFINE_VECTORIZED_FN_TEMPLATE(spark_double_round);
};

} // namespace starrocks
