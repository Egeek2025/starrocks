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

package com.starrocks.connector.parser.spark;

import com.starrocks.catalog.FunctionSet;
import com.starrocks.sql.optimizer.operator.scalar.CallOperator;
import com.starrocks.sql.optimizer.operator.scalar.CastOperator;
import com.starrocks.sql.optimizer.operator.scalar.ColumnRefOperator;
import com.starrocks.sql.optimizer.operator.scalar.ConstantOperator;
import com.starrocks.sql.optimizer.operator.scalar.ScalarOperator;
import com.starrocks.sql.optimizer.statistics.ColumnStatistic;
import com.starrocks.sql.optimizer.statistics.ExpressionStatisticCalculator;
import com.starrocks.sql.optimizer.statistics.Statistics;
import com.starrocks.type.DateType;
import com.starrocks.type.FloatType;
import com.starrocks.type.IntegerType;
import com.starrocks.type.PrimitiveType;
import com.starrocks.type.Type;
import com.starrocks.type.TypeFactory;
import com.starrocks.type.VarcharType;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.List;

/**
 * The statistics of the Spark dialect functions (audit-plan-impact.md section 2): every spark_* function of the
 * equivalence table gets the statistics of its native counterpart instead of the unknown default.
 */
public class SparkStatisticsEquivalentsTest {
    private static final ConstantOperator LEGACY = ConstantOperator.createTinyInt((byte) 0);
    private static final ConstantOperator ANSI = ConstantOperator.createTinyInt((byte) 1);

    private final ColumnRefOperator str = new ColumnRefOperator(1, VarcharType.VARCHAR, "s", true);
    private final ColumnRefOperator bigint = new ColumnRefOperator(2, IntegerType.BIGINT, "b", true);
    private final ColumnRefOperator other = new ColumnRefOperator(3, IntegerType.BIGINT, "o", true);
    private final ColumnRefOperator dbl = new ColumnRefOperator(4, FloatType.DOUBLE, "d", true);
    private final ColumnRefOperator dec = new ColumnRefOperator(5,
            TypeFactory.createDecimalV3Type(PrimitiveType.DECIMAL128, 18, 2), "m", true);
    private final ColumnRefOperator dt = new ColumnRefOperator(6, DateType.DATETIME, "t", true);
    // a native sum of a DECIMAL64 amount: DECIMAL128(38, 2), with the row size of its argument (8 bytes)
    private final ColumnRefOperator sum = new ColumnRefOperator(7,
            TypeFactory.createDecimalV3Type(PrimitiveType.DECIMAL128, 38, 2), "sum", true);

    private final Statistics statistics = Statistics.builder()
            .setOutputRowCount(10000)
            .addColumnStatistic(str, stat(Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY, 0.1, 20, 200))
            .addColumnStatistic(bigint, stat(1, 1000, 0.05, 8, 1000))
            .addColumnStatistic(other, stat(-50, 50, 0, 8, 101))
            .addColumnStatistic(dbl, stat(0, 400, 0, 8, 3000))
            .addColumnStatistic(dec, stat(0, 99999, 0.2, 16, 5000))
            .addColumnStatistic(dt, stat(1.6e9, 1.7e9, 0, 8, 9000))
            .addColumnStatistic(sum, stat(-1e6, 1e8, 0.01, 8, 4000))
            .build();

    private static ColumnStatistic stat(double min, double max, double nulls, double size, double ndv) {
        return ColumnStatistic.builder().setMinValue(min).setMaxValue(max).setNullsFraction(nulls)
                .setAverageRowSize(size).setDistinctValuesCount(ndv).build();
    }

    private static CallOperator call(String name, Type type, ScalarOperator... args) {
        return new CallOperator(name, type, List.of(args));
    }

    private void assertSameAs(ScalarOperator spark, ScalarOperator nativeOperator) {
        ColumnStatistic expected = ExpressionStatisticCalculator.calculate(nativeOperator, statistics);
        ColumnStatistic actual = ExpressionStatisticCalculator.calculate(spark, statistics);
        Assertions.assertFalse(expected.isUnknown(), "native " + nativeOperator + " has statistics");
        Assertions.assertFalse(actual.isUnknown(), spark + " must not be unknown");
        Assertions.assertEquals(expected.getDistinctValuesCount(), actual.getDistinctValuesCount(), 1e-6,
                spark + " ndv");
        Assertions.assertEquals(expected.getMinValue(), actual.getMinValue(), 1e-6, spark + " min");
        Assertions.assertEquals(expected.getMaxValue(), actual.getMaxValue(), 1e-6, spark + " max");
        Assertions.assertEquals(expected.getNullsFraction(), actual.getNullsFraction(), 1e-6, spark + " nulls");
    }

    @Test
    public void testUpperLower() {
        // the q24a root cause: spark_upper(ca_country) must keep the NDV of ca_country like the native upper
        assertSameAs(call(FunctionSet.SPARK_UPPER, VarcharType.VARCHAR, str),
                call(FunctionSet.UPPER, VarcharType.VARCHAR, str));
        ColumnStatistic upper = ExpressionStatisticCalculator.calculate(
                call(FunctionSet.SPARK_UPPER, VarcharType.VARCHAR, str), statistics);
        Assertions.assertEquals(200, upper.getDistinctValuesCount(), 1e-6);
        // the native lower has no special case (unknown); spark_lower follows the native estimate exactly
        Assertions.assertEquals(
                ExpressionStatisticCalculator.calculate(call(FunctionSet.LOWER, VarcharType.VARCHAR, str), statistics)
                        .isUnknown(),
                ExpressionStatisticCalculator.calculate(call(FunctionSet.SPARK_LOWER, VarcharType.VARCHAR, str),
                        statistics).isUnknown());
    }

    @Test
    public void testIntegralArithmeticWithEvalMode() {
        for (ConstantOperator mode : List.of(LEGACY, ANSI)) {
            assertSameAs(call(FunctionSet.SPARK_ADD, IntegerType.BIGINT, bigint, other, mode),
                    call(FunctionSet.ADD, IntegerType.BIGINT, bigint, other));
            assertSameAs(call(FunctionSet.SPARK_SUBTRACT, IntegerType.BIGINT, bigint, other, mode),
                    call(FunctionSet.SUBTRACT, IntegerType.BIGINT, bigint, other));
            assertSameAs(call(FunctionSet.SPARK_MULTIPLY, IntegerType.BIGINT, bigint, other, mode),
                    call(FunctionSet.MULTIPLY, IntegerType.BIGINT, bigint, other));
            assertSameAs(call(FunctionSet.SPARK_DIVIDE, FloatType.DOUBLE, dbl, dbl, mode),
                    call(FunctionSet.DIVIDE, FloatType.DOUBLE, dbl, dbl));
            assertSameAs(call(FunctionSet.SPARK_REMAINDER, IntegerType.BIGINT, bigint, other, mode),
                    call(FunctionSet.MOD, IntegerType.BIGINT, bigint, other));
            assertSameAs(call(FunctionSet.SPARK_PMOD, IntegerType.BIGINT, bigint, other, mode),
                    call(FunctionSet.PMOD, IntegerType.BIGINT, bigint, other));
            assertSameAs(call(FunctionSet.SPARK_NEGATE, IntegerType.BIGINT, other, mode),
                    call(FunctionSet.NEGATIVE, IntegerType.BIGINT, other));
            assertSameAs(call(FunctionSet.SPARK_ABS, IntegerType.BIGINT, other, mode),
                    call(FunctionSet.ABS, IntegerType.BIGINT, other));
        }
    }

    @Test
    public void testRound() {
        assertSameAs(call(FunctionSet.SPARK_ROUND, IntegerType.BIGINT, bigint, ConstantOperator.createInt(0), LEGACY),
                call(FunctionSet.ROUND, IntegerType.BIGINT, bigint));
    }

    @Test
    public void testDecimalArithmeticAndCheck() {
        Type result = TypeFactory.createDecimalV3Type(PrimitiveType.DECIMAL128, 19, 2);
        assertSameAs(call(FunctionSet.SPARK_DECIMAL_ADD, result, dec, dec, ANSI),
                call(FunctionSet.ADD, result, dec, dec));
        assertSameAs(call(FunctionSet.SPARK_DECIMAL_MULTIPLY, result, dec, dec, LEGACY),
                call(FunctionSet.MULTIPLY, result, dec, dec));
        assertSameAs(call(FunctionSet.SPARK_DECIMAL_DIVIDE, result, dec, dec, LEGACY),
                call(FunctionSet.DIVIDE, result, dec, dec));
        // spark_decimal_check(value, left, right, mode) has the statistics of its value
        CallOperator value = call(FunctionSet.MULTIPLY, result, dec, ConstantOperator.createDouble(1.2));
        assertSameAs(call(FunctionSet.SPARK_DECIMAL_CHECK, result, value, dec, ConstantOperator.createDouble(1.2),
                ANSI), value);
        assertSameAs(call(FunctionSet.SPARK_DECIMAL_DIV_CHECK, result, value, dec, ConstantOperator.createDouble(1.2),
                ANSI), value);
    }

    /**
     * Batch 6 (audit-b6-sum.md section 1.4): the checked native sum spark_decimal_check(CAST(sum AS
     * DECIMAL128(p + 10, s)), sum, sum, mode) has the statistics of the sum column, row size included, like the
     * native sum column; the CAST estimate would set 16 bytes and make a CTE producing the sum look twice as large
     * (q4 and q11 inlined their CTE with cbo_push_down_aggregate_mode = 1).
     */
    @Test
    public void testCheckedSumHasTheStatisticsOfTheSumColumn() {
        Type checked = TypeFactory.createDecimalV3Type(PrimitiveType.DECIMAL128, 17, 2);
        for (ConstantOperator mode : List.of(LEGACY, ANSI)) {
            CallOperator check = call(FunctionSet.SPARK_DECIMAL_CHECK, checked, new CastOperator(checked, sum), sum,
                    sum, mode);
            assertSameAs(check, sum);
            Assertions.assertEquals(8, ExpressionStatisticCalculator.calculate(check, statistics).getAverageRowSize(),
                    1e-6, check.toString());
        }
        // a CAST that changes the scale is a conversion: it keeps the CAST estimate (the row size of the target)
        Type rescaled = TypeFactory.createDecimalV3Type(PrimitiveType.DECIMAL128, 17, 3);
        CallOperator rescale = call(FunctionSet.SPARK_DECIMAL_CHECK, rescaled, new CastOperator(rescaled, sum), sum,
                sum, LEGACY);
        Assertions.assertEquals(16, ExpressionStatisticCalculator.calculate(rescale, statistics).getAverageRowSize(),
                1e-6, rescale.toString());
    }

    @Test
    public void testCasts() {
        assertSameAs(call(FunctionSet.SPARK_CAST_INTEGRAL, IntegerType.INT, bigint, ANSI),
                new CastOperator(IntegerType.INT, bigint));
        Type target = TypeFactory.createDecimalV3Type(PrimitiveType.DECIMAL128, 20, 4);
        assertSameAs(call(FunctionSet.SPARK_CAST_DECIMAL, target, dec, ConstantOperator.createInt(20),
                ConstantOperator.createInt(4), LEGACY), new CastOperator(target, dec));
        assertSameAs(call(FunctionSet.SPARK_DECIMAL_TO_INT, IntegerType.INT, dec),
                new CastOperator(IntegerType.INT, dec));
        assertSameAs(call(FunctionSet.SPARK_TIMESTAMP_TO_BIGINT, IntegerType.BIGINT, dt,
                ConstantOperator.createBoolean(false)), new CastOperator(IntegerType.BIGINT, dt));
        assertSameAs(call("spark_string_to_int", IntegerType.INT, str), new CastOperator(IntegerType.INT, str));
        assertSameAs(call("spark_string_to_bigint_ansi", IntegerType.BIGINT, str),
                new CastOperator(IntegerType.BIGINT, str));
        assertSameAs(call(FunctionSet.SPARK_STRING_TO_DOUBLE, FloatType.DOUBLE, str, ANSI),
                new CastOperator(FloatType.DOUBLE, str));
        assertSameAs(call(FunctionSet.SPARK_DOUBLE_TO_STRING, VarcharType.VARCHAR, dbl, LEGACY),
                new CastOperator(VarcharType.VARCHAR, dbl));
    }

    @Test
    public void testMath() {
        for (String name : List.of("sqrt", "asin", "acos", "atan", "sin", "cos", "sign")) {
            assertSameAs(call("spark_" + name, FloatType.DOUBLE, dbl), call(name, FloatType.DOUBLE, dbl));
        }
        assertSameAs(call("spark_ceil_double", IntegerType.BIGINT, dbl), call(FunctionSet.CEIL, IntegerType.BIGINT, dbl));
        assertSameAs(call("spark_floor", dec.getType(), dec), call(FunctionSet.FLOOR, dec.getType(), dec));
    }

    @Test
    public void testAggregates() {
        Type sumType = TypeFactory.createDecimalV3Type(PrimitiveType.DECIMAL128, 28, 2);
        assertSameAs(call(FunctionSet.SPARK_SUM, sumType, dec, LEGACY), call(FunctionSet.SUM, sumType, dec));
        assertSameAs(call(FunctionSet.SPARK_AVG, sumType, dec, ANSI), call(FunctionSet.AVG, sumType, dec));
    }

    @Test
    public void testUnlistedSparkFunctionStaysUnknown() {
        // spark_from_unixtime has no native special case either: the default estimate is kept
        ColumnStatistic stat = ExpressionStatisticCalculator.calculate(
                call(FunctionSet.SPARK_FROM_UNIXTIME, VarcharType.VARCHAR, bigint), statistics);
        ColumnStatistic nativeStat = ExpressionStatisticCalculator.calculate(
                call(FunctionSet.FROM_UNIXTIME, VarcharType.VARCHAR, bigint), statistics);
        Assertions.assertEquals(nativeStat.isUnknown(), stat.isUnknown());
    }
}
