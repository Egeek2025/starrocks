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
    // Batch 18 (audit-b18.md, M2/S4): spark_greatest<T>(T, ...) / spark_least<T>(T, ...) -> T for FLOAT and DOUBLE,
    // with Spark's ordering of a floating point value (SQLOrderingUtil.compareDoubles/compareFloats): NaN is greater
    // than any other value and equal to itself, -0.0 equals 0.0, a tie keeps the earlier argument (Greatest/Least
    // replace the result only when the next value is strictly greater/less), and a NULL argument is skipped. The
    // native greatest/least and array_max/array_min compare with < and so never return a NaN that is not first and
    // keep the later of -0.0 and 0.0.
    DEFINE_VECTORIZED_FN_TEMPLATE(spark_greatest);
    DEFINE_VECTORIZED_FN_TEMPLATE(spark_least);
    // Batch 18 (M3/S1): spark_double_to_float(DOUBLE) -> FLOAT, Java's narrowing (double) -> (float): round to
    // nearest, an out of range value is +/-Infinity, NaN stays NaN. The native CAST(DOUBLE AS FLOAT) returns NULL for
    // a value outside the FLOAT range (and for an infinity), so it cannot carry Spark's FLOAT arithmetic, whose
    // result the FE computes in DOUBLE (exact for + - * of two FLOAT values) and narrows with this function.
    DEFINE_VECTORIZED_FN(spark_double_to_float);
    // Batch 21 (audit-b21.md S1-S3): the keys of Spark's NormalizeFloatingNumbers for a FLOAT/DOUBLE value.
    // spark_normalize_floating<T>(T) -> T: -0.0 becomes 0.0 and every NaN the canonical NaN (Java's Double.NaN /
    // Float.NaN); the group by, DISTINCT and set operation keys of the Spark dialect, whose hash tables compare the
    // bytes of the key. spark_float_key<T>(T) -> BIGINT: the bits of the normalized value widened to DOUBLE, so two
    // keys are equal exactly when Spark's EqualTo holds (NaN equals NaN, -0.0 equals 0.0); the join, IN subquery and
    // count(DISTINCT) keys, whose hash tables and sets compare with the IEEE ==. spark_float_naaj_key<T>(T) -> BIGINT:
    // the bits with only NaN canonical, -0.0 stays apart from 0.0, the key of Spark's single column NOT IN subquery
    // (the null aware anti join compares the UnsafeRow bytes). NULL stays NULL.
    DEFINE_VECTORIZED_FN_TEMPLATE(spark_normalize_floating);
    DEFINE_VECTORIZED_FN_TEMPLATE(spark_float_key);
    DEFINE_VECTORIZED_FN_TEMPLATE(spark_float_naaj_key);
    // Batch 33 (audit-b33-fix2.md P31-109, exprs/spark_complex_comparison.cpp): Spark's comparison of two ARRAY or two
    // STRUCT values of the same type (TypeUtils.getInterpretedOrdering). spark_complex_compare(a, b) -> TINYINT is -1,
    // 0 or 1: elements and fields are compared in order, two NULL elements are equal and a NULL element is less than
    // any value, NaN equals NaN and is greater than any other value, -0.0 equals 0.0, and an array that is a prefix of
    // the other one is less; the result is NULL only for a NULL argument. The native = gives NULL when two elements
    // are NULL, and the native < <= > >= of arrays take a NULL element for the greatest value.
    // spark_complex_key(a) -> VARCHAR: bytes that are equal exactly when spark_complex_compare is 0, NULL for NULL,
    // the key of an equality of two relations (a hash join key). The FE does not call them for a type with a MAP.
    // Batch 33 (audit-b33-fix3.md P31-116): spark_complex_normalize(a) -> the type of a: the value with every
    // FLOAT/DOUBLE inside it normalized (NormalizeFloatingNumbers.normalize: -0.0 becomes 0.0, every NaN the canonical
    // NaN), the rest unchanged, NULL for NULL. A group by, DISTINCT or set operation key, which is also an output; its
    // native hash table compares the bytes of the value, so -0.0 and 0.0 in it were two groups.
    DEFINE_VECTORIZED_FN(spark_complex_compare);
    DEFINE_VECTORIZED_FN(spark_complex_key);
    DEFINE_VECTORIZED_FN(spark_complex_normalize);
};

} // namespace starrocks
