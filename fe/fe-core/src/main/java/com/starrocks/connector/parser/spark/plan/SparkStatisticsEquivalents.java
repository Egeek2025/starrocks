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
import com.starrocks.sql.optimizer.operator.scalar.CallOperator;
import com.starrocks.sql.optimizer.operator.scalar.CastOperator;
import com.starrocks.sql.optimizer.operator.scalar.ConstantOperator;
import com.starrocks.sql.optimizer.operator.scalar.ScalarOperator;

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
 *   <li>the arithmetic of the ANSI/TRY batch ({@code + - * / % pmod}, unary minus, abs, round) and the
 *   DECIMAL arithmetic: the value of a row that does not overflow is the native value, and the trailing
 *   eval_mode only decides what an overflowing row does (wrap, NULL or an error); the estimate ranges are bounds
 *   on the values, an overflowing row is outside them in both dialects;</li>
 *   <li>{@code spark_decimal_check}/{@code spark_decimal_div_check}: the value is the first argument, the check
 *   only turns an out of range row NULL or raises;</li>
 *   <li>the Spark casts ({@code spark_cast_integral}, {@code spark_cast_decimal}, {@code spark_decimal_to_*},
 *   {@code spark_timestamp_to_*}, {@code spark_string_to_*}, {@code spark_*_to_string}): a CAST of the first
 *   argument to the call type, which is how the native dialect plans the same conversion;</li>
 *   <li>the math functions with a native counterpart in the estimate (sqrt, asin, acos, atan, sin, cos, sign,
 *   ceil, floor): Spark keeps NaN and infinities where StarRocks returns NULL, which does not change the
 *   ranges;</li>
 *   <li>the aggregates spark_sum and spark_avg: the value of a group that does not overflow is the native sum
 *   and average.</li>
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

    /** spark_x(value, ...) whose value is its first argument. */
    private static final Set<String> FIRST_ARGUMENT =
            ImmutableSet.of(FunctionSet.SPARK_DECIMAL_CHECK, FunctionSet.SPARK_DECIMAL_DIV_CHECK);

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
        if (FunctionSet.SPARK_ROUND.equals(name)) {
            // spark_round(value, scale, eval_mode): the native round(value) keeps the input statistics, the
            // native two argument form has none
            if (args.size() != 3) {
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
            return args.get(0);
        }
        if (CASTS.contains(name) || CAST_PREFIXES.stream().anyMatch(name::startsWith)) {
            return new CastOperator(call.getType(), args.get(0));
        }
        return null;
    }
}
