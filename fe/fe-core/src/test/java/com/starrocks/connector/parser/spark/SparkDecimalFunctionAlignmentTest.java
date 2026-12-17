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

import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.ast.expression.AnalyticExpr;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.IntLiteral;
import com.starrocks.type.FloatType;
import com.starrocks.type.IntegerType;
import com.starrocks.type.ScalarType;
import com.starrocks.type.Type;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Batch 5 of the Spark function alignment: avg/ceil/floor of a DECIMAL. The StarRocks avg/ceil/floor keep their
 * own semantics; in the Spark dialect they are renamed to the spark_* functions whose return type is the Spark
 * one. Integer and floating point arguments keep the StarRocks name. Since phase 2 batch 6 a DECIMAL sum/avg of a
 * precision of at most 28 is the native sum/count with the Spark type and check (SparkNativeDecimalAggregateTest),
 * so the spark_sum/spark_avg renames are asserted on a DECIMAL(30, 2) here.
 */
public class SparkDecimalFunctionAlignmentTest extends SparkTestBase {
    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
        // Spark has no DECIMAL256 and the Spark dialect cannot spell it (DECIMAL(50, 10) is Spark's parse error,
        // batch 27 Z9), so the DECIMAL256 column is created with the default dialect
        connectContext.getSessionVariable().setSqlDialect("StarRocks");
        try {
            starRocksAssert.withTable("CREATE TABLE `tspark_dec256` (\n" +
                    "  `k` int NULL,\n" +
                    "  `d256` decimal(50, 10) NULL\n" +
                    ") ENGINE=OLAP\n" +
                    "DUPLICATE KEY(`k`)\n" +
                    "DISTRIBUTED BY HASH(`k`) BUCKETS 3\n" +
                    "PROPERTIES (\"replication_num\" = \"1\");");
        } finally {
            connectContext.getSessionVariable().setSqlDialect("spark");
        }
    }

    private static Expr output(String sql) {
        StatementBase statement = analyzeSuccess(sql);
        SelectRelation relation = (SelectRelation) ((QueryStatement) statement).getQueryRelation();
        return relation.getOutputExpression().get(0);
    }

    private static FunctionCallExpr call(String sql) {
        Expr expression = output(sql);
        Assertions.assertTrue(expression instanceof FunctionCallExpr,
                "expected a function call, got " + expression.getClass().getName());
        return (FunctionCallExpr) expression;
    }

    private static void assertDecimalType(Type type, int precision, int scale) {
        Assertions.assertTrue(type.isDecimalV3(), type.toSql());
        Assertions.assertEquals(precision, type.getPrecision(), type.toSql());
        Assertions.assertEquals(scale, ((ScalarType) type).getScalarScale(), type.toSql());
    }

    private static void withDefaultDialect(Runnable action) {
        connectContext.getSessionVariable().setSqlDialect("StarRocks");
        try {
            action.run();
        } finally {
            connectContext.getSessionVariable().setSqlDialect("spark");
        }
    }

    @Test
    public void testAvgDecimalIsRenamed() {
        // Spark: DECIMAL(min(p + 4, 38), min(s + 4, 38)); DECIMAL(30, 2) -> DECIMAL(34, 6), rounded once in the
        // backend
        FunctionCallExpr avg = call("select avg(cast(v1 as decimal(30, 2))) from t0");
        Assertions.assertEquals("spark_avg", avg.getFunctionName());
        assertDecimalType(avg.getType(), 34, 6);

        // a decimal literal is a DECIMAL(3, 2): the native sum / count of batch 6, at the same Spark type
        FunctionCallExpr literal = call("select avg(1.23) from t0");
        Assertions.assertEquals("spark_decimal_divide", literal.getFunctionName());
        assertDecimalType(literal.getType(), 7, 6);
    }

    @Test
    public void testAvgIntegerAndDoubleKeepStarRocksName() {
        // avg of an integer or a float is DOUBLE in both engines, the StarRocks aggregate is already right
        FunctionCallExpr integer = call("select avg(v1) from t0");
        Assertions.assertEquals("avg", integer.getFunctionName());
        Assertions.assertEquals(FloatType.DOUBLE, integer.getType());

        FunctionCallExpr doubleCall = call("select avg(cast(v1 as double)) from t0");
        Assertions.assertEquals("avg", doubleCall.getFunctionName());
        Assertions.assertEquals(FloatType.DOUBLE, doubleCall.getType());
    }

    @Test
    public void testAvgDistinctIsRenamed() {
        FunctionCallExpr avg = call("select avg(distinct cast(v1 as decimal(30, 2))) from t0");
        Assertions.assertEquals("spark_avg", avg.getFunctionName());
        Assertions.assertTrue(avg.getParams().isDistinct());
        assertDecimalType(avg.getType(), 34, 6);
    }

    @Test
    public void testAvgOverWindowIsRenamed() {
        Expr expression = output("select avg(cast(v1 as decimal(30, 2))) over (partition by v2) from t0");
        Assertions.assertTrue(expression instanceof AnalyticExpr,
                "expected an analytic expression, got " + expression.getClass().getName());
        AnalyticExpr analytic = (AnalyticExpr) expression;
        // the rename has to keep the call recognizable as an aggregate for the window resolution
        Assertions.assertEquals("spark_avg", analytic.getFnCall().getFunctionName());
        assertDecimalType(analytic.getFnCall().getType(), 34, 6);
        assertDecimalType(analytic.getType(), 34, 6);

        // the DOUBLE window average keeps the StarRocks name
        AnalyticExpr doubleAvg = (AnalyticExpr) output(
                "select avg(cast(v1 as double)) over (partition by v2) from t0");
        Assertions.assertEquals("avg", doubleAvg.getFnCall().getFunctionName());
        Assertions.assertEquals(FloatType.DOUBLE, doubleAvg.getType());
    }

    @Test
    public void testSumDecimalIsRenamed() {
        // Spark: DECIMAL(min(p + 10, 38), s); DECIMAL(30, 2) -> DECIMAL(38, 2)
        FunctionCallExpr sum = call("select sum(cast(v1 as decimal(30, 2))) from t0");
        Assertions.assertEquals("spark_sum", sum.getFunctionName());
        assertDecimalType(sum.getType(), 38, 2);

        // a decimal literal is a DECIMAL(3, 2): the native sum with the final check of batch 6, at the Spark type
        FunctionCallExpr literal = call("select sum(1.23) from t0");
        Assertions.assertEquals("spark_decimal_check", literal.getFunctionName());
        assertDecimalType(literal.getType(), 13, 2);

        // the precision is bounded at 38 like Spark's DecimalType.bounded
        FunctionCallExpr capped = call("select sum(cast(v1 as decimal(38, 0))) from t0");
        Assertions.assertEquals("spark_sum", capped.getFunctionName());
        assertDecimalType(capped.getType(), 38, 0);
    }

    @Test
    public void testSumIntegerKeepsTheNativeNameInLegacyAndUsesSparkSumInAnsi() {
        // N26: Spark's LEGACY integral sum wraps a Java long, is NULL on an empty set and is typed BIGINT
        // (Sum.scala 3.5.2 lines 74-105; measured -9223372036854775808 for sum over (BIGINT_MAX, 1),
        // tools/spark-compat/diff/results/spark_LEGACY.jsonl lines 112 and 158), which is the native StarRocks
        // sum. Only ANSI (ARITHMETIC_OVERFLOW) and the TRY form run spark_sum; the result is BIGINT in both modes.
        FunctionCallExpr integer = call("select sum(v1) from t0");
        Assertions.assertEquals("sum", integer.getFunctionName());
        Assertions.assertEquals(IntegerType.BIGINT, integer.getType());
        connectContext.getSessionVariable().setSparkAnsiEnabled(true);
        try {
            FunctionCallExpr ansi = call("select sum(v1) from t0");
            Assertions.assertEquals("spark_sum", ansi.getFunctionName());
            Assertions.assertEquals(IntegerType.BIGINT, ansi.getType());
        } finally {
            connectContext.getSessionVariable().setSparkAnsiEnabled(false);
        }

        // a floating point sum is DOUBLE in both engines and needs no Spark error variant: the StarRocks
        // aggregate is already right (spark_sum has no DOUBLE overload)
        FunctionCallExpr doubleCall = call("select sum(cast(v1 as double)) from t0");
        Assertions.assertEquals("sum", doubleCall.getFunctionName());
        Assertions.assertEquals(FloatType.DOUBLE, doubleCall.getType());
    }

    @Test
    public void testSumDistinctIsRenamed() {
        FunctionCallExpr sum = call("select sum(distinct cast(v1 as decimal(30, 2))) from t0");
        Assertions.assertEquals("spark_sum", sum.getFunctionName());
        Assertions.assertTrue(sum.getParams().isDistinct());
        assertDecimalType(sum.getType(), 38, 2);
    }

    @Test
    public void testSumOverWindowIsRenamed() {
        Expr expression = output("select sum(cast(v1 as decimal(30, 2))) over (partition by v2) from t0");
        Assertions.assertTrue(expression instanceof AnalyticExpr,
                "expected an analytic expression, got " + expression.getClass().getName());
        AnalyticExpr analytic = (AnalyticExpr) expression;
        Assertions.assertEquals("spark_sum", analytic.getFnCall().getFunctionName());
        assertDecimalType(analytic.getFnCall().getType(), 38, 2);
        assertDecimalType(analytic.getType(), 38, 2);

        // the DOUBLE window sum keeps the StarRocks name
        AnalyticExpr doubleSum = (AnalyticExpr) output(
                "select sum(cast(v1 as double)) over (partition by v2) from t0");
        Assertions.assertEquals("sum", doubleSum.getFnCall().getFunctionName());
        Assertions.assertEquals(FloatType.DOUBLE, doubleSum.getType());
    }

    @Test
    public void testSumDecimal256KeepsStarRocksName() {
        // Spark DECIMAL stops at a precision of 38, so DECIMAL256 has no spark_* counterpart
        Assertions.assertEquals("sum",
                call("select sum(d256) from tspark_dec256").getFunctionName());
    }

    @Test
    public void testCeilFloorDecimalAreRenamed() {
        // Spark: DECIMAL(p - s + 1, 0), DECIMAL(10, 2) -> DECIMAL(9, 0)
        FunctionCallExpr ceil = call("select ceil(cast(v1 as decimal(10, 2))) from t0");
        Assertions.assertEquals("spark_ceil", ceil.getFunctionName());
        assertDecimalType(ceil.getType(), 9, 0);

        // ceiling is the second spelling of the same Spark function
        FunctionCallExpr ceiling = call("select ceiling(cast(v1 as decimal(10, 2))) from t0");
        Assertions.assertEquals("spark_ceil", ceiling.getFunctionName());
        assertDecimalType(ceiling.getType(), 9, 0);

        FunctionCallExpr floor = call("select floor(cast(v1 as decimal(10, 2))) from t0");
        Assertions.assertEquals("spark_floor", floor.getFunctionName());
        assertDecimalType(floor.getType(), 9, 0);

        // a scale of zero keeps the argument type in Spark (Ceil/Floor.dataType)
        FunctionCallExpr zeroScale = call("select ceil(cast(v1 as decimal(10, 0))) from t0");
        Assertions.assertEquals("spark_ceil", zeroScale.getFunctionName());
        assertDecimalType(zeroScale.getType(), 10, 0);
    }

    @Test
    public void testCeilFloorDoubleUsesSparkVariantAndIntegerKeepsExactValue() {
        // D1: a DOUBLE argument is renamed to the spark_* variant, which turns a NaN into 0 and saturates an
        // out of range value to the INTEGER boundary like Spark; the result type stays BIGINT
        FunctionCallExpr ceilDouble = call("select ceil(cast(v1 as double)) from t0");
        Assertions.assertEquals("spark_ceil_double", ceilDouble.getFunctionName());
        Assertions.assertEquals(IntegerType.BIGINT, ceilDouble.getType());

        FunctionCallExpr floorDouble = call("select floor(cast(v1 as double)) from t0");
        Assertions.assertEquals("spark_floor_double", floorDouble.getFunctionName());
        Assertions.assertEquals(IntegerType.BIGINT, floorDouble.getType());

        // An integral argument is widened to BIGINT and returned unchanged. Neither the StarRocks function nor the
        // DOUBLE variant may run: both take the DOUBLE path, which rounds a value above 2^53 and overflows at the
        // BIGINT boundary. The call node is kept, so the value is an identity coalesce of the BIGINT cast.
        FunctionCallExpr ceilInteger = call("select ceil(v1) from t0");
        Assertions.assertEquals("coalesce", ceilInteger.getFunctionName());
        Assertions.assertEquals(IntegerType.BIGINT, ceilInteger.getType());
        Assertions.assertEquals(IntegerType.BIGINT, ceilInteger.getChild(0).getType());
        Assertions.assertEquals("coalesce", call("select floor(v1) from t0").getFunctionName());
    }

    @Test
    public void testDecimal256KeepsStarRocksName() {
        // Spark DECIMAL stops at a precision of 38, so DECIMAL256 has no spark_* counterpart
        Assertions.assertEquals("avg",
                call("select avg(d256) from tspark_dec256").getFunctionName());
        Assertions.assertEquals("ceil",
                call("select ceil(d256) from tspark_dec256").getFunctionName());
    }

    @Test
    public void testTwoArgumentCeilFloorRunsTheSparkRounding() {
        // batch 9 (R2): Spark's RoundCeil/RoundFloor, spark_decimal_round with the CEILING (2) or FLOOR (3) mode and
        // the RoundBase type: DECIMAL(10, 2) with a scale of 1 is DECIMAL(10, 1). They were rejected before.
        String[][] cases = {
                {"select ceil(cast(v1 as decimal(10, 2)), 1) from t0", "2"},
                {"select ceiling(cast(v1 as decimal(10, 2)), 1) from t0", "2"},
                {"select floor(cast(v1 as decimal(10, 2)), 1) from t0", "3"},
        };
        for (String[] c : cases) {
            FunctionCallExpr round = call(c[0]);
            Assertions.assertEquals("spark_decimal_round", round.getFunctionName(), c[0]);
            assertDecimalType(round.getType(), 10, 1);
            Assertions.assertTrue(round.getChild(2) instanceof IntLiteral, c[0]);
            Assertions.assertEquals(Long.parseLong(c[1]), ((IntLiteral) round.getChild(2)).getLongValue(), c[0]);
        }
    }

    @Test
    public void testToCharArgumentIsNormalizedToDecimal128() {
        // the value keeps its own precision and scale: Spark formats the plain string at the decimal point
        FunctionCallExpr decimal = call("select to_char(tj, '99.9') from tall");
        Assertions.assertEquals("spark_to_char", decimal.getFunctionName());
        assertDecimalType(decimal.getFn().getArgs()[0], 9, 3);

        // Spark implicitly casts a string input to DECIMAL(38, 18) (DecimalType.SYSTEM_DEFAULT)
        FunctionCallExpr string = call("select to_char(ta, '99.9') from tall");
        assertDecimalType(string.getFn().getArgs()[0], 38, 18);

        // Parameter 1 only accepts DECIMAL: DATE and BINARY are not implicitly castable
        analyzeFail("select to_char(ti, '99.9') from tall", "does not accept a DATE or TIMESTAMP");
        analyzeFail("select to_char(tk, '99.9') from tall", "does not accept a BINARY");
    }

    @Test
    public void testDefaultDialectKeepsStarRocksNames() {
        withDefaultDialect(() -> {
            FunctionCallExpr avg = call("select avg(cast(v1 as decimal(10, 2))) from t0");
            Assertions.assertEquals("avg", avg.getFunctionName());
            // the StarRocks scale for DECIMAL(10, 2) is s + 6, not the Spark s + 4
            assertDecimalType(avg.getType(), 38, 8);

            FunctionCallExpr sum = call("select sum(cast(v1 as decimal(10, 2))) from t0");
            Assertions.assertEquals("sum", sum.getFunctionName());
            // the StarRocks decimal sum keeps DECIMAL128(38, s), not the Spark p + 10
            assertDecimalType(sum.getType(), 38, 2);

            FunctionCallExpr ceil = call("select ceil(cast(v1 as decimal(10, 2))) from t0");
            Assertions.assertEquals("ceil", ceil.getFunctionName());
        });
    }
}
