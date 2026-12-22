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

#include <cmath>

#include "column/column.h"
#include "column/column_builder.h"
#include "column/column_viewer.h"
#include "exprs/binary_function.h"
#include "exprs/decimal_binary_function.h"
#include "exprs/function_context.h"
#include "exprs/function_helper.h"
#include "exprs/unary_function.h"
#include "util/string_parser.hpp"

namespace starrocks {

class Expr;

struct RValueCheckZeroImpl;
struct RValueCheckZeroDecimalv2Impl;
struct pmodImpl;
struct pmodFloatImpl;
struct fmodImpl;
struct modImpl;
struct modDecimalv2Impl;
struct negativeImpl;

class MathFunctions {
public:
    /**
     * @param columns: []
     * @return DoubleColumn
     */
    DEFINE_VECTORIZED_FN(pi);

    /**
     * @param columns: []
     * @return DoubleColumn
     */
    DEFINE_VECTORIZED_FN(e);

    /**
     * @param columns: [DoubleColumn]
     * @return FloatColumn
     */
    DEFINE_VECTORIZED_FN(sign);

    /**
     * @param columns: [DoubleColumn]
     * @return DoubleColumn
     */
    DEFINE_VECTORIZED_FN(abs_double);

    /**
     * @param columns: [DoubleColumn]
     * @return DoubleColumn
     */
    DEFINE_VECTORIZED_FN(abs_float);

    /**
     * @param columns: [DoubleColumn]
     * @return DoubleColumn
     */
    DEFINE_VECTORIZED_FN(abs_largeint);

    /**
     * @param columns: [DoubleColumn]
     * @return DoubleColumn
     */
    DEFINE_VECTORIZED_FN(abs_bigint);

    /**
     * @param columns: [DoubleColumn]
     * @return DoubleColumn
     */
    DEFINE_VECTORIZED_FN(abs_int);

    /**
     * @param columns: [DoubleColumn]
     * @return DoubleColumn
     */
    DEFINE_VECTORIZED_FN(abs_smallint);

    /**
     * @param columns: [DoubleColumn]
     * @return DoubleColumn
     */
    DEFINE_VECTORIZED_FN(abs_tinyint);

    /**
     * @param columns: [DoubleColumn]
     * @return DoubleColumn
     */
    DEFINE_VECTORIZED_FN(abs_decimalv2val);

    DEFINE_VECTORIZED_FN(abs_decimal32);
    DEFINE_VECTORIZED_FN(abs_decimal64);
    DEFINE_VECTORIZED_FN(abs_decimal128);
    DEFINE_VECTORIZED_FN(abs_decimal256);

    /**
     * @param columns: [DoubleColumn]
     * @return DoubleColumn
     */
    DEFINE_VECTORIZED_FN(sin);

    /**
     * @param columns: [DoubleColumn]
     * @return DoubleColumn
     */
    DEFINE_VECTORIZED_FN(asin);

    /**
     * @param columns: [DoubleColumn]
     * @return DoubleColumn
     */
    DEFINE_VECTORIZED_FN(sinh);

    /**
     * @param columns: [DoubleColumn]
     * @return DoubleColumn
     */
    DEFINE_VECTORIZED_FN(cos);

    /**
     * @param columns: [DoubleColumn]
     * @return DoubleColumn
     */
    DEFINE_VECTORIZED_FN(acos);

    /**
     * @param columns: [DoubleColumn]
     * @return DoubleColumn
     */
    DEFINE_VECTORIZED_FN(cosh);

    /**
     * @param columns: [DoubleColumn]
     * @return DoubleColumn
     */
    DEFINE_VECTORIZED_FN(tan);

    /**
     * @param columns: [DoubleColumn]
     * @return DoubleColumn
     */
    DEFINE_VECTORIZED_FN(atan);

    /**
     * @param columns: [DoubleColumn]
     * @return DoubleColumn
     */
    DEFINE_VECTORIZED_FN(tanh);

    template <LogicalType TYPE, bool isNorm>
    DEFINE_VECTORIZED_FN(cosine_similarity);

    template <LogicalType TYPE, bool isNorm>
    DEFINE_VECTORIZED_FN(cosine_similarity2);

    template <LogicalType TYPE>
    DEFINE_VECTORIZED_FN(l2_distance);

    template <LogicalType TYPE>
    DEFINE_VECTORIZED_FN(l2_distance2);

    /**
    * @param columns: [DoubleColumn]
    * @return BigIntColumn
    */
    DEFINE_VECTORIZED_FN(ceil);

    /**
    * @param columns: [DoubleColumn]
    * @return BigIntColumn
    */
    DEFINE_VECTORIZED_FN(floor);

    /**
    * @param columns: [DoubleColumn]
    * @return BigIntColumn
    */
    DEFINE_VECTORIZED_FN(round);

    /**
    * @param columns: [DecimalV3Column<int128_t>]
    * @return BigIntColumn
    */
    DEFINE_VECTORIZED_FN(round_decimal128);

    /**
    * @param columns: [DecimalV3Column<int256_t>]
    * @return DecimalV3Column<int256_t>
    */
    DEFINE_VECTORIZED_FN(round_decimal256);

    /**
    * @param columns: [DecimalV3Column<int128_t>], result scale is 0
    * @return DecimalV3Column<int128_t>
    */
    DEFINE_VECTORIZED_FN(spark_ceil);

    /**
    * @param columns: [DecimalV3Column<int128_t>], result scale is 0
    * @return DecimalV3Column<int128_t>
    */
    DEFINE_VECTORIZED_FN(spark_floor);

    // D1 (Spark dialect): Spark treats NaN and +/-Infinity as values, while the StarRocks functions return
    // NULL at the function boundary. These variants keep the IEEE result (or the Spark specific rule) and are
    // mapped by the FE only for a statement parsed in the Spark dialect; the StarRocks names are unchanged.
    /** @param columns: [DoubleColumn] @return DoubleColumn */
    DEFINE_VECTORIZED_FN(spark_sqrt);
    /** @param columns: [DoubleColumn] @return DoubleColumn */
    DEFINE_VECTORIZED_FN(spark_asin);
    /** @param columns: [DoubleColumn] @return DoubleColumn */
    DEFINE_VECTORIZED_FN(spark_acos);
    /** @param columns: [DoubleColumn] @return DoubleColumn */
    DEFINE_VECTORIZED_FN(spark_sin);
    /** @param columns: [DoubleColumn] @return DoubleColumn */
    DEFINE_VECTORIZED_FN(spark_cos);
    /** @param columns: [DoubleColumn] @return DoubleColumn */
    DEFINE_VECTORIZED_FN(spark_tan);
    /** @param columns: [DoubleColumn] @return DoubleColumn */
    DEFINE_VECTORIZED_FN(spark_atan);
    /** @param columns: [DoubleColumn] @return DoubleColumn */
    DEFINE_VECTORIZED_FN(spark_sinh);
    /** @param columns: [DoubleColumn] @return DoubleColumn */
    DEFINE_VECTORIZED_FN(spark_cosh);
    /** @param columns: [DoubleColumn] @return DoubleColumn */
    DEFINE_VECTORIZED_FN(spark_tanh);
    /** @param columns: [DoubleColumn] @return DoubleColumn */
    DEFINE_VECTORIZED_FN(spark_cbrt);
    /** @param columns: [DoubleColumn] @return DoubleColumn */
    DEFINE_VECTORIZED_FN(spark_exp);
    /** @param columns: [DoubleColumn, DoubleColumn] @return DoubleColumn */
    DEFINE_VECTORIZED_FN(spark_pow);
    /** @param columns: [DoubleColumn, DoubleColumn] @return DoubleColumn */
    DEFINE_VECTORIZED_FN(spark_atan2);
    /** @param columns: [DoubleColumn] @return DoubleColumn */
    DEFINE_VECTORIZED_FN(spark_cot);
    /** @param columns: [DoubleColumn] @return DoubleColumn, NaN for NaN input, NULL for a non-positive one */
    DEFINE_VECTORIZED_FN(spark_log2);
    /** Spark's log(base, v): NULL for base <= 0 or v <= 0, otherwise the IEEE result */
    DEFINE_VECTORIZED_FN(spark_log);
    /** @param columns: [DoubleColumn] @return DoubleColumn, NaN for NaN input */
    DEFINE_VECTORIZED_FN(spark_sign);
    /** @param columns: [DoubleColumn] @return BigIntColumn, NaN is 0 and out of range values saturate */
    DEFINE_VECTORIZED_FN(spark_ceil_double);
    /** @param columns: [DoubleColumn] @return BigIntColumn, NaN is 0 and out of range values saturate */
    DEFINE_VECTORIZED_FN(spark_floor_double);
    /** Spark's acosh: NaN below 1, Infinity once the formula overflows (the Spark 3.5.2 expression) */
    DEFINE_VECTORIZED_FN(spark_acosh);
    /** Spark's asinh: -Infinity for -Infinity, NaN and Infinity are kept as the formula gives them */
    DEFINE_VECTORIZED_FN(spark_asinh);
    /** Spark's atanh: +/-Infinity at +/-1, NaN outside the domain */
    DEFINE_VECTORIZED_FN(spark_atanh);
    /** Spark's expm1 (StrictMath.expm1): precise near zero, NaN/Infinity propagate */
    DEFINE_VECTORIZED_FN(spark_expm1);
    /** Spark's log1p: NULL for x <= -1, otherwise StrictMath.log1p */
    DEFINE_VECTORIZED_FN(spark_log1p);
    /** Spark's sec = 1 / cos(x): IEEE division, NaN/Infinity propagate */
    DEFINE_VECTORIZED_FN(spark_sec);
    /** Spark's csc = 1 / sin(x): IEEE division, csc(0) is Infinity */
    DEFINE_VECTORIZED_FN(spark_csc);
    /** Spark's hypot: sqrt(x*x + y*y) as Math.hypot, an infinity wins over a NaN */
    DEFINE_VECTORIZED_FN(spark_hypot);
    /**
     * Spark dialect pmod(a, b), Pmod.nullSafeEval in Spark 3.5.2: r = a % b, then (r + b) % b when r < 0.
     * NULL when an argument is NULL or b == 0 (ansi=false). Integers follow Java arithmetic: byte/short are
     * promoted to int, MIN % -1 is 0 and r + b wraps for int/long; FLOAT/DOUBLE use fmod in the argument
     * precision; DECIMAL is exact (int256 at the wider argument scale) and NULL when the result does not fit
     * the return type. Both arguments and the result have the LogicalType `Type`; a DECIMAL argument keeps
     * its own scale (read from the column) and the result takes the return type's precision/scale.
     * @param columns: [Type, Type]
     * @return: Type
     */
    DEFINE_VECTORIZED_FN_TEMPLATE(spark_pmod);
    /**
     * Spark dialect CAST(DECIMAL AS TINYINT/SMALLINT/INT/BIGINT) with spark.sql.ansi.enabled=false (handbook N-S4):
     * truncate towards zero, keep the low 64 bits (Decimal.toLong / BigDecimal.longValue), then the low bits of
     * the target width (Long.toInt/toShort/toByte). The argument is DECIMAL128; `Type` is the result type.
     * @param columns: [DecimalV3Column<int128_t>]
     * @return: Type
     */
    DEFINE_VECTORIZED_FN_TEMPLATE(spark_decimal_to_integral);
    /**
     * Spark dialect shiftleft / shiftright / shiftrightunsigned (phase 1, V8; also the target of the 4.2 operators
     * <<, >> and >>>): Java's <<, >> and >>> on int and long. The shift distance is masked with 31 (INT) or 63
     * (BIGINT), so 1 << 33 is 2 and 1 << -1 is -2147483648; >>> shifts in zeros. TINYINT/SMALLINT operands are
     * widened to INT by the FE, the distance is converted to INT by the FE. NULL when an argument is NULL.
     * `Type` is TYPE_INT or TYPE_BIGINT.
     * @param columns: [Type, INT]
     * @return: Type
     */
    DEFINE_VECTORIZED_FN_TEMPLATE(spark_shift_left);
    DEFINE_VECTORIZED_FN_TEMPLATE(spark_shift_right);
    DEFINE_VECTORIZED_FN_TEMPLATE(spark_shift_right_unsigned);

    /**
    * @param: [DoubleColumn, IntColumn]
    * @return: DoubleColumn
    */
    DEFINE_VECTORIZED_FN(round_up_to);

    /**
    * @param: [DoubleColumn, IntColumn]
    * @return: DoubleColumn
    */
    DEFINE_VECTORIZED_FN(round_up_to_decimal128);

    /**
    * @param: [DecimalV3Column<int256_t>, IntColumn]
    * @return: DecimalV3Column<int256_t>
    */
    DEFINE_VECTORIZED_FN(round_up_to_decimal256);

    /**
     * @param: [DoubleColumn, IntColumn]
     * @return: DoubleColumn
     */
    DEFINE_VECTORIZED_FN(truncate);

    /**
     * @param: [DecimalV3Column<int128_t>, IntColumn]
     * @return: DecimalV3Column<int128_t>
     */
    DEFINE_VECTORIZED_FN(truncate_decimal128);

    /**
     * @param: [DecimalV3Column<int256_t>, IntColumn]
     * @return: DecimalV3Column<int256_t>
     */
    DEFINE_VECTORIZED_FN(truncate_decimal256);

    DEFINE_VECTORIZED_FN_TEMPLATE(iceberg_truncate_decimal);
    DEFINE_VECTORIZED_FN_TEMPLATE(iceberg_truncate_int);
    //iceberg_truncate_string is defined as StringFunction::left

    DEFINE_VECTORIZED_FN_TEMPLATE(iceberg_bucket_int);
    DEFINE_VECTORIZED_FN(iceberg_bucket_string);
    DEFINE_VECTORIZED_FN(iceberg_bucket_date);
    DEFINE_VECTORIZED_FN(iceberg_bucket_datetime);
    DEFINE_VECTORIZED_FN(iceberg_bucket_timestamptz_datetime);
    template <typename T>
    static vector<uint8_t> int_to_byte_array(T value);
    DEFINE_VECTORIZED_FN_TEMPLATE(iceberg_bucket_decimal);

    /**
    * @param: [DoubleColumn]
    * @return: DoubleColumn
    */
    DEFINE_VECTORIZED_FN(ln);

    /**
    * @param: [DoubleColumn base, DoubleColumn value]
    * @return: DoubleColumn
    */
    DEFINE_VECTORIZED_FN(log);
    /**
    * @param: [DoubleColumn]
    * @return: DoubleColumn
    */

    DEFINE_VECTORIZED_FN(log2);
    /**
    * @param: [DoubleColumn]
    * @return: DoubleColumn
    *
    */

    DEFINE_VECTORIZED_FN(log10);
    /**
    * @param: [DoubleColumn]
    * @return: DoubleColumn
    */
    DEFINE_VECTORIZED_FN(exp);
    /**
    * @param: [DoubleColumn]
    * @return: DoubleColumn
    */
    DEFINE_VECTORIZED_FN(radians);
    /**
    * @param: [DoubleColumn]
    * @return: DoubleColumn
    */
    DEFINE_VECTORIZED_FN(degrees);
    /**
    * @param: [DoubleColumn]
    * @return: DoubleColumn
    */
    DEFINE_VECTORIZED_FN(sqrt);
    /**
    * @param: [DoubleColumn]
    * @return: DoubleColumn
    */
    DEFINE_VECTORIZED_FN(cbrt);
    /**
    * @param: [DoubleColumn base, DoubleColumn exp]
    * @return: DoubleColumn
    */
    DEFINE_VECTORIZED_FN(pow);
    /**
    * @param: [DoubleColumn y, DoubleColumn x]
    * @return: DoubleColumn
    */
    DEFINE_VECTORIZED_FN(atan2);
    /**
    * @param: [DoubleColumn value]
    * @return: DoubleColumn
    */
    DEFINE_VECTORIZED_FN(cot);
    /**
    * @param: [DoubleColumn]
    * @return: DoubleColumn
    *
    */
    DEFINE_VECTORIZED_FN(square);

    // @todo: these functions belong to math function?
    // =====================================

    // rand's auxiliary method
    static Status rand_prepare(FunctionContext* context, FunctionContext::FunctionStateScope scope);
    static Status rand_close(FunctionContext* context, FunctionContext::FunctionStateScope scope);
    /**
     * @param: []
     * @return: DoubleColumn
     * Get the pseudo-random number that normalize to [0,1].
     */
    DEFINE_VECTORIZED_FN(rand);

    /**
     * @param: [Int64Column]
     * @return: DoubleColumn
     * Get the pseudo-random number that normalize to [0,1] with a seed
     */
    DEFINE_VECTORIZED_FN(rand_seed);

    //
    /**
     * @param: [BigIntColumn]
     * @return: StringColumn
     * Binary representation of BIGINT as string.
     */
    DEFINE_VECTORIZED_FN(bin);
    /**
     * @param: [BigIntColumn, TinyInt1Column, TinyInt2Column]
     * @return: StringColumn
     * Get the string based on TinyInt2 from BigInt based on TinyInt1.
     */
    DEFINE_VECTORIZED_FN(conv_int);
    /**
     * @param: [StringColumn, TinyInt1Column, TinyInt2Column]
     * @return: StringColumn
     * Get the string based on TinyInt2 from String based on TinyInt1.
     */
    DEFINE_VECTORIZED_FN(conv_string);
    //    /**
    //     * @param: [BigIntColumn, BigIntColumn]
    //     * @return: BigIntColumn
    //     */

    /**
     * @tparam : TYPE_DOUBLE, TYPE_BIGINT
     * @param: [TypeColumn, TypeColumn]
     * @return: TypeColumn
     */
    template <LogicalType Type>
    DEFINE_VECTORIZED_FN(pmod) {
        auto l = VECTORIZED_FN_ARGS(0);
        auto r = VECTORIZED_FN_ARGS(1);

        if constexpr (Type == TYPE_FLOAT || Type == TYPE_DOUBLE) {
            return VectorizedUnstrictBinaryFunction<RValueCheckZeroImpl, pmodFloatImpl>::evaluate<Type>(l, r);
        } else {
            return VectorizedUnstrictBinaryFunction<RValueCheckZeroImpl, pmodImpl>::evaluate<Type>(l, r);
        }
    }

    /**
     * @tparam : TYPE_FLOAT, TYPE_DOUBLE
     * @param: [TypeColumn, TypeColumn]
     * @return: TypeColumn
     */
    template <LogicalType Type>
    DEFINE_VECTORIZED_FN(fmod) {
        auto l = VECTORIZED_FN_ARGS(0);
        auto r = VECTORIZED_FN_ARGS(1);

        return VectorizedUnstrictBinaryFunction<RValueCheckZeroImpl, fmodImpl>::evaluate<Type>(l, r);
    }

    /**
     * @tparam : TYPE_TINYINT, TYPE_SMALLINT, TYPE_INT, TYPE_BIGINT,
     *           TYPE_LARGEINT, TYPE_FLOAT, TYPE_DOUBLE
     * @todo: TYPE_DECIMALV2
     * @param: [TypeColumn, TypeColumn]
     * @return: TypeColumn
     */
    template <LogicalType Type>
    DEFINE_VECTORIZED_FN(mod) {
        auto l = VECTORIZED_FN_ARGS(0);
        auto r = VECTORIZED_FN_ARGS(1);

        if constexpr (lt_is_decimalv2<Type>) {
            return VectorizedUnstrictBinaryFunction<RValueCheckZeroDecimalv2Impl, modDecimalv2Impl>::evaluate<Type>(l,
                                                                                                                    r);
        } else if constexpr (lt_is_decimal<Type>) {
            // TODO(by satanson):
            //  FunctionContext carry decimal_overflow_check flag to control overflow checking.
            if (context != nullptr && context->error_if_overflow()) {
                using VectorizedDiv = VectorizedUnstrictDecimalBinaryFunction<Type, ModOp, OverflowMode::REPORT_ERROR>;
                return VectorizedDiv::template evaluate<Type>(l, r);
            } else {
                using VectorizedDiv = VectorizedUnstrictDecimalBinaryFunction<Type, ModOp, OverflowMode::OUTPUT_NULL>;
                return VectorizedDiv::template evaluate<Type>(l, r);
            }
        } else {
            return VectorizedUnstrictBinaryFunction<RValueCheckZeroImpl, modImpl>::evaluate<Type>(l, r);
        }
    }

    /**
     * @tparam : TYPE_BIGINT, TYPE_DOUBLE
     * @todo: TYPE_DECIMALV2
     * @param: [TypeColumn]
     * @return: TypeColumn
     */
    template <LogicalType Type>
    DEFINE_VECTORIZED_FN(positive) {
        return std::move(*columns[0]).mutate();
    }

    /**
     * @tparam : TYPE_BIGINT, TYPE_DOUBLE
     * @todo: TYPE_DECIMALV2
     * @param: [TypeColumn]
     * @return: TypeColumn
     */
    template <LogicalType Type>
    DEFINE_VECTORIZED_FN(negative) {
        if constexpr (lt_is_decimal<Type>) {
            const auto& type = context->get_return_type();
            return VectorizedStrictUnaryFunction<negativeImpl>::evaluate<Type>(VECTORIZED_FN_ARGS(0), type.precision,
                                                                               type.scale);
        } else {
            return VectorizedStrictUnaryFunction<negativeImpl>::evaluate<Type>(VECTORIZED_FN_ARGS(0));
        }
    }

    /**
    * @tparam : TYPE_TINYINT, TYPE_SMALLINT, TYPE_INT, TYPE_BIGINT, TYPE_LARGEINT,
    *           TYPE_FLOAT, TYPE_DOUBLE, TYPE_STRING, TYPE_DATETIME, TYPE_DECIMALV2
    * @param: [TypeColumn, ...]
    * @return: TypeColumn
    */
    template <LogicalType Type>
    static StatusOr<ColumnPtr> least(FunctionContext* context, const Columns& columns) {
        if (columns.size() == 1) {
            return std::move(*columns[0]).mutate();
        }

        RETURN_IF_COLUMNS_ONLY_NULL(columns);

        const auto& type = context->get_return_type();

        std::vector<ColumnViewer<Type>> list;
        list.reserve(columns.size());
        for (const ColumnPtr& col : columns) {
            list.emplace_back(ColumnViewer<Type>(col));
        }

        auto size = columns[0]->size();
        ColumnBuilder<Type> result(size, type.precision, type.scale);
        for (int row = 0; row < size; row++) {
            auto value = list[0].value(row);
            bool is_null = false;
            for (auto& view : list) {
                is_null = is_null || view.is_null(row);
                // TODO (by satanson):
                //  compare two decimal with different precision and scale and prevent casting into
                //  the same precision and scale, because casting can generate overflow values.
                value = value > view.value(row) ? view.value(row) : value;
            }

            result.append(value, is_null);
        }

        return result.build(ColumnHelper::is_all_const(columns));
    }

    /**
     * @tparam : TYPE_TINYINT, TYPE_SMALLINT, TYPE_INT, TYPE_BIGINT, TYPE_LARGEINT,
     *           TYPE_FLOAT, TYPE_DOUBLE, TYPE_DECIMALV2, TYPE_STRING, TYPE_DATETIME
     * @param: [TypeColumn, ...]
     * @return: TypeColumn
     */
    template <LogicalType Type>
    static StatusOr<ColumnPtr> greatest(FunctionContext* context, const Columns& columns) {
        if (columns.size() == 1) {
            return std::move(*columns[0]).mutate();
        }

        RETURN_IF_COLUMNS_ONLY_NULL(columns);

        const auto& type = context->get_return_type();

        std::vector<ColumnViewer<Type>> list;
        list.reserve(columns.size());
        for (const ColumnPtr& col : columns) {
            list.emplace_back(ColumnViewer<Type>(col));
        }

        auto size = columns[0]->size();
        ColumnBuilder<Type> result(size, type.precision, type.scale);
        for (int row = 0; row < size; row++) {
            auto value = list[0].value(row);
            bool is_null = false;
            for (auto& view : list) {
                is_null = is_null || view.is_null(row);
                // TODO (by satanson):
                //  compare two decimal with different precision and scale and prevent casting into
                //  the same precision and scale, because casting can generate overflow values.
                value = value < view.value(row) ? view.value(row) : value;
            }

            result.append(value, is_null);
        }

        return result.build(ColumnHelper::is_all_const(columns));
    }

    template <LogicalType Type, DecimalRoundRule rule>
    static StatusOr<ColumnPtr> decimal_round(FunctionContext* context, const Columns& columns);

    // Specifically, keep_scale means whether to keep the original scale of lv
    // Given an example
    //      col1 - decimal(38,4)      col2 - (int)
    //      1.2345                   3
    //      1.2300                   1
    // The return type is decimal(38, 4), and the result of truncate by col2 are list as follows
    //      without_compensate
    //      1.23 decimal(38,2) <==> 0.1234 decimal(38,4)
    //      1.2  decimal(38,1) <==> 0.0012 decimal(38,4)
    // So we need to compensate
    //      with_compensate = without_compensate * 10^(4 - col)
    //      1.2340          = 0.1234             * 10
    //      1.2000          = 0.0012             * 1000
    template <DecimalRoundRule rule, bool keep_scale, typename CppType>
    static void decimal_round(const CppType& lv, const int32_t& l_scale, const int32_t& rv, CppType* res,
                              bool* is_over_flow);
    static double double_round(double value, int64_t dec, bool dec_unsigned, bool truncate);
    static bool decimal_in_base_to_decimal(int64_t src_num, int8_t src_base, int64_t* result);
    static bool handle_parse_result(int8_t dest_base, int64_t* num, StringParser::ParseResult parse_res);
    static std::string decimal_to_base(int64_t src_num, int8_t dest_base);

private:
    static const int32_t MIN_BASE = 2;
    static const int32_t MAX_BASE = 36;
    static const char* _s_alphanumeric_chars;

public:
    constexpr static double EPSILON = 1e-9;
};

DEFINE_BINARY_FUNCTION_WITH_IMPL(RValueCheckZeroImpl, a, b) {
    return b == 0;
}

DEFINE_BINARY_FUNCTION_WITH_IMPL(RValueCheckZeroDecimalv2Impl, a, b) {
    return b == DecimalV2Value::ZERO;
}

// pmod
DEFINE_BINARY_FUNCTION_WITH_IMPL(pmodImpl, a, b) {
    // Guard against SIGFPE: on x86 the idiv instruction raises #DE when computing
    // TYPE_MIN % -1 (the quotient overflows the result width). pmod(a, -1) == 0 for
    // every a, so short-circuit before the hardware divide. The operator path in
    // arithmetic_operation.h already carries this guard; mirror it for the function.
    if (b == -1) {
        return ResultType(0);
    }
    return ((a % (b + (b == 0))) + b) % (b + (b == 0));
}

DEFINE_BINARY_FUNCTION_WITH_IMPL(pmodFloatImpl, a, b) {
    return ::fmod(::fmod(a, (b + (b == 0))) + b, (b + (b == 0)));
}

// fmod
DEFINE_BINARY_FUNCTION(fmodImpl, fmod);

// mod
DEFINE_BINARY_FUNCTION_WITH_IMPL(modImpl, a, b) {
    // See pmodImpl: avoid SIGFPE on TYPE_MIN % -1. a % -1 == 0 for every a.
    if (b == -1) {
        return ResultType(0);
    }
    return (a % (b + (b == 0)));
}

// mod for DecimalV2Value
DEFINE_BINARY_FUNCTION_WITH_IMPL(modDecimalv2Impl, a, b) {
    return a % (b + ((b == DecimalV2Value::ZERO) ? DecimalV2Value::ONE : DecimalV2Value::ZERO));
}

// negative
DEFINE_UNARY_FN_WITH_IMPL(negativeImpl, v) {
    return -v;
}

} // namespace starrocks
