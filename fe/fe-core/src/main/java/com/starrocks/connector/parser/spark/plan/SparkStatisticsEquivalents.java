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

package com.starrocks.connector.parser.spark.plan;

import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import com.starrocks.catalog.FunctionSet;
import com.starrocks.connector.parser.spark.function.SparkFunctionNames;
import com.starrocks.sql.optimizer.operator.scalar.CallOperator;
import com.starrocks.sql.optimizer.operator.scalar.CastOperator;
import com.starrocks.sql.optimizer.operator.scalar.ColumnRefOperator;
import com.starrocks.sql.optimizer.operator.scalar.ConstantOperator;
import com.starrocks.sql.optimizer.operator.scalar.ScalarOperator;
import com.starrocks.type.ScalarType;
import com.starrocks.type.Type;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The statistics equivalents of the Spark dialect functions (audit-plan-impact.md section 2). The Spark rewrite
 * replaces a native function or operator by a {@code spark_*} backend function with the Spark semantics; the
 * statistics estimate ({@code ExpressionStatisticCalculator}) keys on the native names, so without this table a
 * {@code spark_*} call has unknown statistics and the cost based join reorder can pick a many-to-many join
 * (spark-sql-perf q24a: {@code c_birth_country = spark_upper(ca_country)}).
 *
 * <p>The equivalent is only used to estimate the statistics of the call, never to evaluate it. A function is
 * listed when the property the native estimate relies on holds for the Spark function too:
 * <ul>
 *   <li>upper/lower: a deterministic value to value mapping, so the output NDV is at most the input NDV and the
 *   null fraction and row count are those of the input (the case mapping of Spark and StarRocks differ for some
 *   characters, which the estimate does not see);</li>
 *   <li>the arithmetic of the ANSI/TRY batch ({@code + - * / % pmod}, unary minus, abs, round; bround and
 *   ceil/floor with a scale run the same rounding functions with another mode, batch 9) and the
 *   DECIMAL arithmetic: the value of a row that does not overflow is the native value, and the trailing
 *   eval_mode only decides what an overflowing row does (wrap, NULL or an error); the estimate ranges are bounds
 *   on the values, an overflowing row is outside them in both dialects;</li>
 *   <li>{@code spark_decimal_check}/{@code spark_decimal_div_check}: the value is the first argument, the check
 *   only turns an out of range row NULL or raises; a first argument that is a CAST of a column to a DECIMAL of
 *   the same scale (the checked native sum, {@code spark_decimal_check(CAST(sum AS DECIMAL128(p + 10, s)), ...)})
 *   is the column value retyped, so it has the statistics of the column (see {@link #checkedValue});</li>
 *   <li>the Spark casts ({@code spark_cast_integral}, {@code spark_cast_decimal}, {@code spark_decimal_to_*},
 *   {@code spark_timestamp_to_*}, {@code spark_string_to_*}, {@code spark_*_to_string}): a CAST of the first
 *   argument to the call type, which is how the native dialect plans the same conversion;</li>
 *   <li>the math functions with a native counterpart in the estimate (sqrt, asin, acos, atan, sin, cos, sign,
 *   ceil, floor): Spark keeps NaN and infinities where StarRocks returns NULL, which does not change the
 *   ranges;</li>
 *   <li>the aggregates spark_sum and spark_avg: the value of a group that does not overflow is the native sum
 *   and average; spark_max and spark_min (batch 21): the value of a group without NaN is the native max/min;</li>
 *   <li>the floating point keys of batch 21 ({@code spark_float_key}, {@code spark_float_naaj_key},
 *   {@code spark_normalize_floating}): the value of the key is its argument, -0.0/0.0 and the NaN bit patterns
 *   merged.</li>
 * </ul>
 * A function that is not listed keeps the default (unknown) estimate; for most of them the native counterpart has
 * no special case either (audit-plan-impact.md table 1 lists every {@code spark_*} function and why).
 */
public final class SparkStatisticsEquivalents {
    private static final String PREFIX = "spark_";

    /** spark_x(args...) whose statistics are those of native(args...) with the same arguments. */
    private static final Map<String, String> SAME_ARGUMENTS = ImmutableMap.<String, String>builder()
            .put(FunctionSet.SPARK_UPPER, FunctionSet.UPPER)
            .put(FunctionSet.SPARK_LOWER, FunctionSet.LOWER)
            .put("spark_sqrt", FunctionSet.SQRT)
            .put("spark_asin", FunctionSet.ASIN)
            .put("spark_acos", FunctionSet.ACOS)
            .put("spark_atan", FunctionSet.ATAN)
            .put("spark_sin", FunctionSet.SIN)
            .put("spark_cos", FunctionSet.COS)
            .put("spark_sign", FunctionSet.SIGN)
            .put("spark_ceil", FunctionSet.CEIL)
            .put("spark_floor", FunctionSet.FLOOR)
            .put("spark_ceil_double", FunctionSet.CEIL)
            .put("spark_floor_double", FunctionSet.FLOOR)
            // batch 21: max/min whose NaN is the greatest value; the value of a group without NaN is the native one
            .put(FunctionSet.SPARK_MAX, FunctionSet.MAX)
            .put(FunctionSet.SPARK_MIN, FunctionSet.MIN)
            .build();

    /** spark_x(value args..., eval_mode) whose statistics are those of native(value args...). */
    private static final Map<String, String> WITHOUT_MODE = ImmutableMap.<String, String>builder()
            .put(FunctionSet.SPARK_ADD, FunctionSet.ADD)
            .put(FunctionSet.SPARK_SUBTRACT, FunctionSet.SUBTRACT)
            .put(FunctionSet.SPARK_MULTIPLY, FunctionSet.MULTIPLY)
            .put(FunctionSet.SPARK_DIVIDE, FunctionSet.DIVIDE)
            .put(FunctionSet.SPARK_REMAINDER, FunctionSet.MOD)
            .put(FunctionSet.SPARK_PMOD, FunctionSet.PMOD)
            .put(FunctionSet.SPARK_DECIMAL_ADD, FunctionSet.ADD)
            .put(FunctionSet.SPARK_DECIMAL_SUBTRACT, FunctionSet.SUBTRACT)
            .put(FunctionSet.SPARK_DECIMAL_MULTIPLY, FunctionSet.MULTIPLY)
            .put(FunctionSet.SPARK_DECIMAL_DIVIDE, FunctionSet.DIVIDE)
            .put(FunctionSet.SPARK_NEGATE, FunctionSet.NEGATIVE)
            .put(FunctionSet.SPARK_ABS, FunctionSet.ABS)
            .put(FunctionSet.SPARK_SUM, FunctionSet.SUM)
            .put(FunctionSet.SPARK_AVG, FunctionSet.AVG)
            .build();

    /** The Spark rounding functions: spark_x(value, scale, ...) whose statistics are those of round(value[, scale]). */
    private static final Set<String> ROUNDING = ImmutableSet.of(FunctionSet.SPARK_ROUND,
            SparkFunctionNames.SPARK_DECIMAL_ROUND, SparkFunctionNames.SPARK_DOUBLE_ROUND);

    /** spark_x(value, ...) whose value is its first argument. */
    private static final Set<String> FIRST_ARGUMENT =
            ImmutableSet.of(FunctionSet.SPARK_DECIMAL_CHECK, FunctionSet.SPARK_DECIMAL_DIV_CHECK,
                    // batch 21: the keys of a FLOAT/DOUBLE join, group by and IN subquery (audit-b21.md S1-S3) map
                    // every value to one key, only -0.0/0.0 and the NaN bit patterns merge, so the NDV, the row
                    // count and the null fraction are those of the value; without this the join of two keys had
                    // unknown statistics and the join reorder lost its estimate
                    FunctionSet.SPARK_FLOAT_KEY, FunctionSet.SPARK_FLOAT_NAAJ_KEY,
                    FunctionSet.SPARK_NORMALIZE_FLOATING,
                    // batch 33: the keys of an ARRAY/STRUCT value, one key per value
                    FunctionSet.SPARK_COMPLEX_KEY, FunctionSet.SPARK_COMPLEX_NORMALIZE);

    /** spark_x(value, ...) that is a conversion of its first argument to the call type. */
    private static final Set<String> CAST_PREFIXES =
            ImmutableSet.of("spark_string_to_", "spark_decimal_to_", "spark_timestamp_to_");
    private static final Set<String> CASTS = ImmutableSet.of(FunctionSet.SPARK_CAST_INTEGRAL,
            FunctionSet.SPARK_CAST_DECIMAL, FunctionSet.SPARK_BOOL_TO_STRING, FunctionSet.SPARK_DOUBLE_TO_STRING,
            FunctionSet.SPARK_FLOAT_TO_STRING);

    private SparkStatisticsEquivalents() {
    }

    /**
     * The native operator whose statistics estimate the Spark call, or null when the call is not a Spark dialect
     * function with an equivalent. A native call returns null after one prefix check.
     */
    public static ScalarOperator of(CallOperator call) {
        String fnName = call.getFnName();
        if (fnName == null || !fnName.regionMatches(true, 0, PREFIX, 0, PREFIX.length())) {
            return null;
        }
        String name = fnName.toLowerCase(Locale.ROOT);
        List<ScalarOperator> args = call.getChildren();
        if (args.isEmpty()) {
            return null;
        }
        String nativeName = SAME_ARGUMENTS.get(name);
        if (nativeName != null) {
            return new CallOperator(nativeName, call.getType(), args);
        }
        nativeName = WITHOUT_MODE.get(name);
        if (nativeName != null) {
            return args.size() < 2 ? null
                    : new CallOperator(nativeName, call.getType(), args.subList(0, args.size() - 1));
        }
        if (ROUNDING.contains(name)) {
            // spark_round(value, scale[, mode], eval_mode), spark_decimal_round(value, scale, mode) and
            // spark_double_round(value, scale, mode, digit_mode) (batch 9): the native round(value) keeps the input
            // statistics, the native two argument form has none. The rounding mode (HALF_UP, HALF_EVEN, CEILING,
            // FLOOR) moves a value by less than one unit of the scale, which the estimate ranges do not see.
            if (args.size() < 3 || args.size() > 4) {
                return null;
            }
            ScalarOperator scale = args.get(1);
            boolean zero = scale instanceof ConstantOperator && !((ConstantOperator) scale).isNull()
                    && ((ConstantOperator) scale).getValue() instanceof Number
                    && ((Number) ((ConstantOperator) scale).getValue()).longValue() == 0;
            return new CallOperator(FunctionSet.ROUND, call.getType(),
                    zero ? List.of(args.get(0)) : args.subList(0, 2));
        }
        if (FIRST_ARGUMENT.contains(name)) {
            return checkedValue(args.get(0));
        }
        if (CASTS.contains(name) || CAST_PREFIXES.stream().anyMatch(name::startsWith)) {
            return new CastOperator(call.getType(), args.get(0));
        }
        return null;
    }

    /**
     * The value whose statistics the check has. A CAST of a column to a DECIMAL of the same scale only retypes the
     * column value (the check turns a value out of range NULL or raises), so the statistics are those of the column.
     * This is the checked native sum of batch 6, {@code spark_decimal_check(CAST(sum AS DECIMAL128(p + 10, s)),
     * sum, sum, mode)} (SparkNativeDecimalAggregates): the native estimate of a sum column keeps the row size of
     * its argument (8 bytes for a DECIMAL64 amount), while the native CAST estimate sets the row size of the target
     * type, 16 bytes for the DECIMAL128. The doubled row size doubled the estimated output of a CTE that produces
     * the sum (spark-sql-perf q4 and q11, year_total), so the CTE anchor cost picked the inlined CTE where the
     * native plan reuses it, and with cbo_push_down_aggregate_mode = 1 every inlined consumer got its own pushed
     * down aggregates: 24 AGGREGATE nodes for the 12 of the native q4 (audit-b6-sum.md section 1.4). Any other
     * first argument (the native arithmetic of the DECIMAL + - * rewrite) keeps its own estimate.
     */
    static ScalarOperator checkedValue(ScalarOperator value) {
        if (value instanceof CastOperator && value.getChildren().size() == 1
                && value.getChild(0) instanceof ColumnRefOperator) {
            Type target = value.getType();
            Type source = value.getChild(0).getType();
            if (target != null && source != null && target.isDecimalV3() && source.isDecimalV3()
                    && ((ScalarType) target).getScalarScale() == ((ScalarType) source).getScalarScale()) {
                return value.getChild(0);
            }
        }
        return value;
    }
}
