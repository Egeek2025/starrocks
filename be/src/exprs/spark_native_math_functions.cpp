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

// The Spark dialect members of MathFunctions (phase 2 batch 5a, item B14). They are declared in
// exprs/math_functions.h and registered in gensrc/script/functions.py under their MathFunctions:: names, so the
// tests and the generated MathFunctions.inc are unchanged; only the definitions live here, out of the native
// math_functions.cpp.

#include <runtime/decimalv3.h>
#include <types/logical_type.h>
#include <util/decimal_types.h>

#include <algorithm>
#include <cmath>
#include <limits>
#include <string>
#include <type_traits>

#include "column/column_builder.h"
#include "column/column_helper.h"
#include "column/column_viewer.h"
#include "column/const_column.h"
#include "column/nullable_column.h"
#include "exprs/function_helper.h"
#include "exprs/math_functions.h"
#include "exprs/spark_decimal_cast.h"
#include "exprs/spark_dialect_kernels.h"
#include "exprs/spark_errors.h"
#include "exprs/spark_rounding.h"
#include "gutil/casts.h"

namespace starrocks {

namespace {

// Exact ceil/floor of a DECIMAL128 value whose unscaled representation is `value` with
// `scale` fractional digits. Works on the int128 representation directly so that large
// values never go through double.
//
// DecimalV3Cast::round_quotient cannot be reused here: its ROUND_FLOOR/ROUND_CEILING names
// are inverted with respect to the mathematical meaning, and its sign test uses the
// truncated quotient, which also misses values in (0, 1) and (-1, 0). E.g. ceil(0.3) would
// round to 0 instead of 1. Mirror the null/constant/overflow handling of
// MathFunctions::decimal_round with direct integer arithmetic instead.
//
// Batch 9 (R1): the rounding rule is the shared spark_rounding_step of exprs/spark_rounding.h, which also serves
// spark_decimal_round (HALF_UP, HALF_EVEN, CEILING, FLOOR at any target scale), spark_double_round and the four
// argument spark_round; spark_ceil/spark_floor are its CEILING/FLOOR to scale 0. The quotient of a DECIMAL128 value
// has at most 38 digits, so the step of one never overflows int128 (the former checked add/sub never reported it).
template <bool ceiling>
bool spark_decimal_round_one(int128_t value, int32_t scale, int128_t* result) {
    *result = spark_round_unscaled(value, scale, ceiling ? SparkRoundingMode::CEILING : SparkRoundingMode::FLOOR);
    return false;
}

template <bool ceiling>
StatusOr<ColumnPtr> spark_decimal_ceil_floor(FunctionContext* context, const Columns& columns) {
    DCHECK_EQ(columns.size(), 1);
    const auto& type = context->get_return_type();

    ColumnPtr c0 = columns[0];
    if (c0->only_null()) {
        return ColumnHelper::create_const_null_column(c0->size());
    }

    NullColumn::MutablePtr null_flags;
    bool has_null = false;
    if (c0->has_null()) {
        has_null = true;
        auto zero_scale = ColumnHelper::create_const_column<LogicalType::TYPE_INT>(0, c0->size());
        null_flags = FunctionHelper::union_nullable_column(c0, zero_scale);
    } else {
        null_flags = NullColumn::create();
        null_flags->reserve(c0->size());
        null_flags->append_default(c0->size());
    }

    const bool c0_is_const = c0->is_constant();
    const int size = c0->size();
    // Unpack const and nullable
    c0 = FunctionHelper::get_data_column_of_const(c0);
    c0 = FunctionHelper::get_data_column_of_nullable(c0);

    MutableColumnPtr res = RunTimeColumnType<TYPE_DECIMAL128>::create(type.precision, type.scale);
    res->resize_uninitialized(size);

    auto* c0_col = ColumnHelper::cast_to_raw<TYPE_DECIMAL128>(c0);
    auto* res_col = ColumnHelper::cast_to_raw<TYPE_DECIMAL128>(res.get());
    const int32_t original_scale = c0_col->scale();

    const int128_t* raw_c0 = c0_col->get_data().data();
    int128_t* raw_res = res_col->get_data().data();
    uint8_t* raw_null_flags = null_flags->get_data().data();

    if (c0_is_const) {
        bool is_over_flow = spark_decimal_round_one<ceiling>(raw_c0[0], original_scale, &raw_res[0]);
        if (is_over_flow) {
            DCHECK(!has_null);
            res = ColumnHelper::create_const_null_column(size);
        } else {
            res->resize(1);
            res = ConstColumn::create(std::move(res), size);
        }
    } else {
        for (int i = 0; i < size; i++) {
            bool is_over_flow = spark_decimal_round_one<ceiling>(raw_c0[i], original_scale, &raw_res[i]);
            if (is_over_flow) {
                has_null = true;
                raw_null_flags[i] = 1;
            }
        }
    }

    if (has_null) {
        return NullableColumn::create(std::move(res), std::move(null_flags));
    }
    return res;
}

} // namespace

DEFINE_UNARY_FN_WITH_IMPL(LessThanMinusOneCheck, value) {
    return value <= -1;
}

// ====== copies of the file-local helpers of math_functions.cpp that the Spark functions below use ======
// The macros are #define'd in math_functions.cpp only; the Impl/Check structs are copied into an unnamed namespace,
// so they cannot clash with the native definitions of the same names.
#define DEFINE_MATH_UNARY_FN(NAME, TYPE, RESULT_TYPE)                                                          \
    StatusOr<ColumnPtr> MathFunctions::NAME(FunctionContext* context, const Columns& columns) {                \
        using VectorizedUnaryFunction = VectorizedStrictUnaryFunction<NAME##Impl>;                             \
        if constexpr (lt_is_decimal<TYPE>) {                                                                   \
            const auto& type = context->get_return_type();                                                     \
            return VectorizedUnaryFunction::evaluate<TYPE, RESULT_TYPE>(VECTORIZED_FN_ARGS(0), type.precision, \
                                                                        type.scale);                           \
        } else {                                                                                               \
            return VectorizedUnaryFunction::evaluate<TYPE, RESULT_TYPE>(VECTORIZED_FN_ARGS(0));                \
        }                                                                                                      \
    }

#define DEFINE_MATH_UNARY_FN_WITH_IMPL(NAME, TYPE, RESULT_TYPE, FN) \
    DEFINE_UNARY_FN(NAME##Impl, FN);                                \
    DEFINE_MATH_UNARY_FN(NAME, TYPE, RESULT_TYPE);

#define DEFINE_MATH_BINARY_FN(NAME, LTYPE, RTYPE, RESULT_TYPE)                                                         \
    StatusOr<ColumnPtr> MathFunctions::NAME(FunctionContext* context, const Columns& columns) {                        \
        return VectorizedStrictBinaryFunction<NAME##Impl>::evaluate<LTYPE, RTYPE, RESULT_TYPE>(VECTORIZED_FN_ARGS(0),  \
                                                                                               VECTORIZED_FN_ARGS(1)); \
    }

#define DEFINE_MATH_BINARY_FN_WITH_IMPL(NAME, LTYPE, RTYPE, RESULT_TYPE, FN) \
    DEFINE_BINARY_FUNCTION(NAME##Impl, FN);                                  \
    DEFINE_MATH_BINARY_FN(NAME, LTYPE, RTYPE, RESULT_TYPE);

namespace {

DEFINE_UNARY_FN_WITH_IMPL(NonPositiveCheck, value) {
    return value <= 0;
}

DEFINE_UNARY_FN_WITH_IMPL(log2Impl, v) {
    return (double)(std::log(v) / std::log(2.0));
}

DEFINE_UNARY_FN_WITH_IMPL(cotImpl, v) {
    return 1.0 / std::tan(v);
}

DEFINE_BINARY_FUNCTION_WITH_IMPL(powImpl, l, r) {
    // Batch 31 fix11b (P31-88): Java's Math.pow, which Spark uses: an exponent NaN is NaN, also for a base 1, and a
    // base of absolute value 1 with an infinite exponent is NaN, where the C pow returns 1 for both. pow(NaN, 0) is
    // 1 in both; the fast paths below take finite exponents only.
    if (std::isnan(r) || (std::isinf(r) && std::fabs(l) == 1.0)) {
        return std::numeric_limits<double>::quiet_NaN();
    }
    // fast path
    if (r == 1.0) {
        return l;
    } else if (r == 2.0) {
        return l * l;
    } else if (r == -1.0) {
        return 1.0 / l;
    } else if (r == 0) {
        return 1.0;
    }
    return std::pow(l, r);
}

} // namespace

// ====== D1: the Spark dialect keeps NaN and +/-Infinity as values ======
// Spark 3.5 (ansi=false) returns NaN or +/-Infinity where the StarRocks functions above replace the result (or
// the argument) with NULL. The spark_* functions are the same implementations without those checks. They are
// registered in gensrc/script/functions.py and the FE maps a Spark dialect call to them; the StarRocks names
// keep the StarRocks semantics for the default dialect.
DEFINE_MATH_UNARY_FN_WITH_IMPL(spark_sqrt, TYPE_DOUBLE, TYPE_DOUBLE, std::sqrt);
DEFINE_MATH_UNARY_FN_WITH_IMPL(spark_asin, TYPE_DOUBLE, TYPE_DOUBLE, std::asin);
DEFINE_MATH_UNARY_FN_WITH_IMPL(spark_acos, TYPE_DOUBLE, TYPE_DOUBLE, std::acos);
DEFINE_MATH_UNARY_FN_WITH_IMPL(spark_sin, TYPE_DOUBLE, TYPE_DOUBLE, std::sin);
DEFINE_MATH_UNARY_FN_WITH_IMPL(spark_cos, TYPE_DOUBLE, TYPE_DOUBLE, std::cos);
DEFINE_MATH_UNARY_FN_WITH_IMPL(spark_tan, TYPE_DOUBLE, TYPE_DOUBLE, std::tan);
DEFINE_MATH_UNARY_FN_WITH_IMPL(spark_atan, TYPE_DOUBLE, TYPE_DOUBLE, std::atan);
DEFINE_MATH_UNARY_FN_WITH_IMPL(spark_sinh, TYPE_DOUBLE, TYPE_DOUBLE, std::sinh);
DEFINE_MATH_UNARY_FN_WITH_IMPL(spark_cosh, TYPE_DOUBLE, TYPE_DOUBLE, std::cosh);
DEFINE_MATH_UNARY_FN_WITH_IMPL(spark_tanh, TYPE_DOUBLE, TYPE_DOUBLE, std::tanh);
DEFINE_MATH_UNARY_FN_WITH_IMPL(spark_cbrt, TYPE_DOUBLE, TYPE_DOUBLE, std::cbrt);
DEFINE_MATH_UNARY_FN_WITH_IMPL(spark_exp, TYPE_DOUBLE, TYPE_DOUBLE, std::exp);
DEFINE_MATH_BINARY_FN_WITH_IMPL(spark_atan2, TYPE_DOUBLE, TYPE_DOUBLE, TYPE_DOUBLE, std::atan2);

// pow keeps the fast paths of the StarRocks version, only the Inf/NaN check is dropped
StatusOr<ColumnPtr> MathFunctions::spark_pow(FunctionContext* context, const Columns& columns) {
    return VectorizedStrictBinaryFunction<powImpl>::evaluate<TYPE_DOUBLE, TYPE_DOUBLE, TYPE_DOUBLE>(
            VECTORIZED_FN_ARGS(0), VECTORIZED_FN_ARGS(1));
}

// cot(0) is +Infinity in Spark, not NULL
StatusOr<ColumnPtr> MathFunctions::spark_cot(FunctionContext* context, const Columns& columns) {
    return VectorizedStrictUnaryFunction<cotImpl>::evaluate<TYPE_DOUBLE, TYPE_DOUBLE>(VECTORIZED_FN_ARGS(0));
}

// Spark's log2 returns NULL for a non-positive argument and keeps NaN/Infinity; the StarRocks log2 also
// turns a NaN result into NULL (an output check), which Spark does not do.
StatusOr<ColumnPtr> MathFunctions::spark_log2(FunctionContext* context, const Columns& columns) {
    using VectorizedUnaryFunction = VectorizedInputCheckUnaryFunction<log2Impl, NonPositiveCheck>;
    return VectorizedUnaryFunction::evaluate<TYPE_DOUBLE, TYPE_DOUBLE>(VECTORIZED_FN_ARGS(0));
}

// Spark's log(base, v) is NULL only for base <= 0 or v <= 0; a NaN argument is propagated and a base of 1
// gives +/-Infinity (the StarRocks log returns NULL for a base of 1 and for a NaN value).
DEFINE_BINARY_FUNCTION_WITH_IMPL(sparkLogProduceNullImpl, base, v) {
    return base <= 0.0 || v <= 0.0;
}
DEFINE_BINARY_FUNCTION_WITH_IMPL(sparkLogImpl, base, v) {
    return std::log(v) / std::log(base);
}
StatusOr<ColumnPtr> MathFunctions::spark_log(FunctionContext* context, const Columns& columns) {
    const auto& l = VECTORIZED_FN_ARGS(0);
    const auto& r = VECTORIZED_FN_ARGS(1);
    return VectorizedUnstrictBinaryFunction<sparkLogProduceNullImpl, sparkLogImpl>::evaluate<TYPE_DOUBLE>(l, r);
}

// sign(NaN) is NaN in Spark, while the StarRocks sign returns 0 for NaN
DEFINE_UNARY_FN_WITH_IMPL(spark_signImpl, v) {
    if (std::isnan(v)) {
        return v;
    }
    return v > 0 ? 1.0 : (v < 0 ? -1.0 : 0.0);
}
DEFINE_MATH_UNARY_FN(spark_sign, TYPE_DOUBLE, TYPE_DOUBLE);

// Spark's ceil/floor of a DOUBLE returns BIGINT: NaN is 0, and a value outside the BIGINT range saturates to
// the range end (the StarRocks conversion is an undefined float to integer cast, which gives LONG_MIN here).
static int64_t spark_double_to_long(double v, bool is_ceil) {
    if (std::isnan(v)) {
        return 0;
    }
    const double r = is_ceil ? std::ceil(v) : std::floor(v);
    // 2^63 is exactly representable as a double; LONG_MAX is not
    if (r >= 9223372036854775808.0) {
        return std::numeric_limits<int64_t>::max();
    }
    if (r < -9223372036854775808.0) {
        return std::numeric_limits<int64_t>::min();
    }
    return static_cast<int64_t>(r);
}
DEFINE_UNARY_FN_WITH_IMPL(spark_ceil_doubleImpl, v) {
    return spark_double_to_long(v, true);
}
DEFINE_MATH_UNARY_FN(spark_ceil_double, TYPE_DOUBLE, TYPE_BIGINT);
DEFINE_UNARY_FN_WITH_IMPL(spark_floor_doubleImpl, v) {
    return spark_double_to_long(v, false);
}
DEFINE_MATH_UNARY_FN(spark_floor_double, TYPE_DOUBLE, TYPE_BIGINT);

// ====== D1: the composite Spark-only functions ======
// Spark 3.5.2 expands these names to the formulas below (mathExpressions.scala at tag v3.5.2). Running the
// formula in the backend keeps the IEEE intermediate results; an FE built expression would call the StarRocks
// functions, whose exit checks turn the intermediate NaN/Infinity into NULL (and exp(x)-1, ln(1+x) lose the
// precision of small arguments).
DEFINE_UNARY_FN_WITH_IMPL(spark_acoshImpl, v) {
    return std::log(v + std::sqrt(v * v - 1.0));
}
DEFINE_MATH_UNARY_FN(spark_acosh, TYPE_DOUBLE, TYPE_DOUBLE);

DEFINE_UNARY_FN_WITH_IMPL(spark_asinhImpl, v) {
    if (v == -std::numeric_limits<double>::infinity()) {
        return v;
    }
    return std::log(v + std::sqrt(v * v + 1.0));
}
DEFINE_MATH_UNARY_FN(spark_asinh, TYPE_DOUBLE, TYPE_DOUBLE);

DEFINE_UNARY_FN_WITH_IMPL(spark_atanhImpl, v) {
    return 0.5 * (std::log1p(v) - std::log1p(-v));
}
DEFINE_MATH_UNARY_FN(spark_atanh, TYPE_DOUBLE, TYPE_DOUBLE);

DEFINE_MATH_UNARY_FN_WITH_IMPL(spark_expm1, TYPE_DOUBLE, TYPE_DOUBLE, std::expm1);

// Spark's UnaryLogExpression returns NULL for x <= -1 (an argument of -1 is NULL, not -Infinity)
DEFINE_UNARY_FN_WITH_IMPL(spark_log1pImpl, v) {
    return std::log1p(v);
}
StatusOr<ColumnPtr> MathFunctions::spark_log1p(FunctionContext* context, const Columns& columns) {
    using VectorizedUnaryFunction = VectorizedInputCheckUnaryFunction<spark_log1pImpl, LessThanMinusOneCheck>;
    return VectorizedUnaryFunction::evaluate<TYPE_DOUBLE, TYPE_DOUBLE>(VECTORIZED_FN_ARGS(0));
}

DEFINE_UNARY_FN_WITH_IMPL(spark_secImpl, v) {
    return 1.0 / std::cos(v);
}
DEFINE_MATH_UNARY_FN(spark_sec, TYPE_DOUBLE, TYPE_DOUBLE);

DEFINE_UNARY_FN_WITH_IMPL(spark_cscImpl, v) {
    return 1.0 / std::sin(v);
}
DEFINE_MATH_UNARY_FN(spark_csc, TYPE_DOUBLE, TYPE_DOUBLE);

DEFINE_MATH_BINARY_FN_WITH_IMPL(spark_hypot, TYPE_DOUBLE, TYPE_DOUBLE, TYPE_DOUBLE, std::hypot);
// ====== Spark dialect pmod (handbook N-B1) ======
// The FE used to expand pmod into MOD/ADD/IF over copies of the arguments, which evaluated a
// non-deterministic argument (rand(), uuid()) several times. One backend call evaluates each argument once.
namespace {

// Java's `%` for int/long: MIN % -1 is 0, while the C++ operation traps.
template <typename T>
T spark_java_remainder(T a, T n) {
    if (n == -1) {
        return 0;
    }
    return a % n;
}

template <LogicalType Type>
bool spark_pmod_value(RunTimeCppType<Type> a, RunTimeCppType<Type> n, RunTimeCppType<Type>* result) {
    using T = RunTimeCppType<Type>;
    if constexpr (Type == TYPE_TINYINT || Type == TYPE_SMALLINT) {
        // Java promotes byte/short to int: r + n cannot wrap, the result is narrowed with toByte/toShort.
        const int32_t a32 = a;
        const int32_t n32 = n;
        if (n32 == 0) {
            return false;
        }
        const int32_t r = a32 % n32; // INT_MIN is out of reach, so this cannot trap
        *result = static_cast<T>(r < 0 ? (r + n32) % n32 : r);
        return true;
    } else if constexpr (Type == TYPE_INT || Type == TYPE_BIGINT) {
        if (n == 0) {
            return false;
        }
        const T r = spark_java_remainder<T>(a, n);
        if (r < 0) {
            // r + n wraps like Java int/long arithmetic: pmod(-2147483647, -2147483648) is 1 in Spark.
            using U = std::make_unsigned_t<T>;
            const T sum = static_cast<T>(static_cast<U>(r) + static_cast<U>(n));
            *result = spark_java_remainder<T>(sum, n);
        } else {
            *result = r;
        }
        return true;
    } else if constexpr (Type == TYPE_FLOAT || Type == TYPE_DOUBLE) {
        // Java's % on float/double is fmod; -0.0 == 0 is also a zero divisor.
        if (n == 0) {
            return false;
        }
        const T r = std::fmod(a, n);
        if (r < 0) {
            const T sum = r + n; // rounded in the argument precision, e.g. -1e-10f + 1f == 1f
            *result = std::fmod(sum, n);
        } else {
            *result = r; // keeps NaN and -0.0
        }
        return true;
    } else {
        static_assert(lt_is_decimal<Type>, "spark_pmod: unsupported type");
        return false;
    }
}

// Exact DECIMAL pmod. Both values are aligned to the wider scale in int256 (at most 38 + 38 digits), so the
// remainder and r + n are exact like Spark's BigDecimal arithmetic. The result is then rescaled to the return
// scale with HALF_UP (Decimal.toPrecision; Spark's Remainder result scale is the wider argument scale, so the
// rescale is a no-op for every type the FE produces) and NULL when it needs more than the return precision.
bool spark_pmod_decimal(int256_t a, int a_scale, int256_t n, int n_scale, int result_precision, int result_scale,
                        int256_t* result) {
    if (n == int256_t(0)) {
        return false;
    }
    const int scale = std::max(a_scale, n_scale);
    a = a * get_scale_factor<int256_t>(scale - a_scale);
    n = n * get_scale_factor<int256_t>(scale - n_scale);
    int256_t r = a % n; // truncated, the sign of a, like BigDecimal.remainder
    if (r < int256_t(0)) {
        r = (r + n) % n;
    }
    if (result_scale > scale) {
        const int shift = result_scale - scale;
        if (shift >= result_precision) {
            if (r != int256_t(0)) {
                return false;
            }
        } else {
            const int256_t bound = get_scale_factor<int256_t>(result_precision - shift);
            if (r >= bound || r <= -bound) {
                return false;
            }
            r = r * get_scale_factor<int256_t>(shift);
        }
    } else if (result_scale < scale) {
        const int256_t divisor = get_scale_factor<int256_t>(scale - result_scale);
        int256_t quotient = r / divisor;
        const int256_t twice_remainder = (r % divisor) * int256_t(2);
        if (twice_remainder >= divisor) {
            quotient = quotient + int256_t(1);
        } else if (twice_remainder <= -divisor) {
            quotient = quotient - int256_t(1);
        }
        r = quotient;
    }
    const int256_t limit = get_scale_factor<int256_t>(result_precision);
    if (r >= limit || r <= -limit) {
        return false;
    }
    *result = r;
    return true;
}

template <LogicalType Type>
int spark_pmod_column_scale(const ColumnPtr& column) {
    const Column* data = column.get();
    if (data->is_constant()) {
        data = down_cast<const ConstColumn*>(data)->data_column().get();
    }
    if (data->is_nullable()) {
        data = down_cast<const NullableColumn*>(data)->data_column().get();
    }
    return down_cast<const RunTimeColumnType<Type>*>(data)->scale();
}

} // namespace

template <LogicalType Type>
StatusOr<ColumnPtr> MathFunctions::spark_pmod(FunctionContext* context, const Columns& columns) {
    DCHECK_GE(columns.size(), 2);
    using CppType = RunTimeCppType<Type>;
    ASSIGN_OR_RETURN(SparkEvalMode mode, spark_eval_mode_or_legacy(context, columns, 2));
    if (columns[0]->only_null() || columns[1]->only_null()) {
        return ColumnHelper::create_const_null_column(columns[0]->size());
    }
    const size_t num_rows = columns[0]->size();
    const bool all_const = ColumnHelper::is_all_const(columns);
    ColumnViewer<Type> left(columns[0]);
    ColumnViewer<Type> right(columns[1]);
    if constexpr (lt_is_decimal<Type>) {
        const auto& return_type = context->get_return_type();
        const int left_scale = spark_pmod_column_scale<Type>(columns[0]);
        const int right_scale = spark_pmod_column_scale<Type>(columns[1]);
        // The result column must use the family the FE pinned as the return type (SparkDecimalColumnBuilder).
        SparkDecimalColumnBuilder builder(return_type.type, num_rows, return_type.precision, return_type.scale);
        for (size_t row = 0; row < num_rows; ++row) {
            if (left.is_null(row) || right.is_null(row)) {
                builder.append_null();
                continue;
            }
            if (right.value(row) == 0) {
                if (mode == SparkEvalMode::ANSI) {
                    const Status status = spark_error("REMAINDER_BY_ZERO", "Remainder by zero");
                    const std::string text(status.message());
                    context->set_error(text.c_str());
                    return status;
                }
                builder.append_null();
                continue;
            }
            int256_t value;
            if (!spark_pmod_decimal(int256_t(static_cast<int128_t>(left.value(row))), left_scale,
                                    int256_t(static_cast<int128_t>(right.value(row))), right_scale,
                                    return_type.precision, return_type.scale, &value)) {
                if (mode == SparkEvalMode::ANSI) {
                    const Status status = spark_error(
                            "NUMERIC_VALUE_OUT_OF_RANGE",
                            "result cannot be represented as Decimal(" + std::to_string(return_type.precision) +
                                    ", " + std::to_string(return_type.scale) + ")");
                    const std::string text(status.message());
                    context->set_error(text.c_str());
                    return status;
                }
                builder.append_null();
                continue;
            }
            // |value| < 10^precision of the return family, so the narrowing is exact
            if (return_type.type == TYPE_DECIMAL256) {
                builder.append(value);
            } else {
                builder.append(static_cast<int128_t>(value));
            }
        }
        return builder.build(all_const);
    } else {
        ColumnBuilder<Type> builder(num_rows);
        for (size_t row = 0; row < num_rows; ++row) {
            if (left.is_null(row) || right.is_null(row)) {
                builder.append_null();
                continue;
            }
            CppType value;
            if (!spark_pmod_value<Type>(left.value(row), right.value(row), &value)) {
                if (mode == SparkEvalMode::ANSI) {
                    const Status status = spark_error("REMAINDER_BY_ZERO", "Remainder by zero");
                    const std::string text(status.message());
                    context->set_error(text.c_str());
                    return status;
                }
                builder.append_null();
                continue;
            }
            builder.append(value);
        }
        return builder.build(all_const);
    }
}

template StatusOr<ColumnPtr> MathFunctions::spark_pmod<TYPE_TINYINT>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> MathFunctions::spark_pmod<TYPE_SMALLINT>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> MathFunctions::spark_pmod<TYPE_INT>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> MathFunctions::spark_pmod<TYPE_BIGINT>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> MathFunctions::spark_pmod<TYPE_FLOAT>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> MathFunctions::spark_pmod<TYPE_DOUBLE>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> MathFunctions::spark_pmod<TYPE_DECIMAL32>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> MathFunctions::spark_pmod<TYPE_DECIMAL64>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> MathFunctions::spark_pmod<TYPE_DECIMAL128>(FunctionContext*, const Columns&);

// ====== Spark dialect shiftleft / shiftright / shiftrightunsigned (phase 1, V8) ======
namespace {

enum class SparkShift { LEFT, RIGHT, RIGHT_UNSIGNED };

template <LogicalType Type, SparkShift Kind>
StatusOr<ColumnPtr> spark_shift(const Columns& columns) {
    static_assert(Type == TYPE_INT || Type == TYPE_BIGINT);
    DCHECK_EQ(columns.size(), 2);
    using CppType = RunTimeCppType<Type>;
    if (columns[0]->only_null() || columns[1]->only_null()) {
        return ColumnHelper::create_const_null_column(columns[0]->size());
    }
    const size_t num_rows = columns[0]->size();
    const bool all_const = ColumnHelper::is_all_const(columns);
    ColumnViewer<Type> values(columns[0]);
    ColumnViewer<TYPE_INT> distances(columns[1]);
    ColumnBuilder<Type> builder(num_rows);
    for (size_t row = 0; row < num_rows; ++row) {
        if (values.is_null(row) || distances.is_null(row)) {
            builder.append_null();
            continue;
        }
        const CppType value = values.value(row);
        const int32_t distance = distances.value(row);
        if constexpr (Kind == SparkShift::LEFT) {
            builder.append(spark_kernels::shift_left<CppType>(value, distance));
        } else if constexpr (Kind == SparkShift::RIGHT) {
            builder.append(spark_kernels::shift_right<CppType>(value, distance));
        } else {
            builder.append(spark_kernels::shift_right_unsigned<CppType>(value, distance));
        }
    }
    return builder.build(all_const);
}

} // namespace

template <LogicalType Type>
StatusOr<ColumnPtr> MathFunctions::spark_shift_left(FunctionContext* context, const Columns& columns) {
    return spark_shift<Type, SparkShift::LEFT>(columns);
}

template <LogicalType Type>
StatusOr<ColumnPtr> MathFunctions::spark_shift_right(FunctionContext* context, const Columns& columns) {
    return spark_shift<Type, SparkShift::RIGHT>(columns);
}

template <LogicalType Type>
StatusOr<ColumnPtr> MathFunctions::spark_shift_right_unsigned(FunctionContext* context, const Columns& columns) {
    return spark_shift<Type, SparkShift::RIGHT_UNSIGNED>(columns);
}

template StatusOr<ColumnPtr> MathFunctions::spark_shift_left<TYPE_INT>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> MathFunctions::spark_shift_left<TYPE_BIGINT>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> MathFunctions::spark_shift_right<TYPE_INT>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> MathFunctions::spark_shift_right<TYPE_BIGINT>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> MathFunctions::spark_shift_right_unsigned<TYPE_INT>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> MathFunctions::spark_shift_right_unsigned<TYPE_BIGINT>(FunctionContext*, const Columns&);
template <LogicalType Type>
StatusOr<ColumnPtr> MathFunctions::spark_decimal_to_integral(FunctionContext* context, const Columns& columns) {
    static_assert(Type == TYPE_TINYINT || Type == TYPE_SMALLINT || Type == TYPE_INT || Type == TYPE_BIGINT);
    DCHECK_EQ(columns.size(), 1);
    using CppType = RunTimeCppType<Type>;
    using UnsignedType = std::make_unsigned_t<CppType>;
    if (columns[0]->only_null()) {
        return ColumnHelper::create_const_null_column(columns[0]->size());
    }
    const int scale = spark_pmod_column_scale<TYPE_DECIMAL128>(columns[0]);
    const int128_t divisor = get_scale_factor<int128_t>(scale);
    ColumnViewer<TYPE_DECIMAL128> values(columns[0]);
    const size_t num_rows = columns[0]->size();
    const bool all_const = ColumnHelper::is_all_const(columns);
    ColumnBuilder<Type> builder(num_rows);
    for (size_t row = 0; row < num_rows; ++row) {
        if (values.is_null(row)) {
            builder.append_null();
            continue;
        }
        const int128_t truncated = values.value(row) / divisor; // C++ division truncates towards zero
        const auto low64 = static_cast<uint64_t>(static_cast<uint128_t>(truncated));
        builder.append(static_cast<CppType>(static_cast<UnsignedType>(low64)));
    }
    return builder.build(all_const);
}

template StatusOr<ColumnPtr> MathFunctions::spark_decimal_to_integral<TYPE_TINYINT>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> MathFunctions::spark_decimal_to_integral<TYPE_SMALLINT>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> MathFunctions::spark_decimal_to_integral<TYPE_INT>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> MathFunctions::spark_decimal_to_integral<TYPE_BIGINT>(FunctionContext*, const Columns&);

StatusOr<ColumnPtr> MathFunctions::spark_ceil(FunctionContext* context, const Columns& columns) {
    return spark_decimal_ceil_floor<true>(context, columns);
}

StatusOr<ColumnPtr> MathFunctions::spark_floor(FunctionContext* context, const Columns& columns) {
    return spark_decimal_ceil_floor<false>(context, columns);
}

} // namespace starrocks
