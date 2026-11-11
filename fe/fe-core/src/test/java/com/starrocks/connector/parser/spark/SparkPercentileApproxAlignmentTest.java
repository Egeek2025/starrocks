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
import com.starrocks.sql.ast.expression.CastExpr;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.common.StarRocksPlannerException;
import com.starrocks.type.ArrayType;
import com.starrocks.type.ScalarType;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Pins the Spark dialect form of {@code percentile_approx}: the call becomes spark_percentile_approx (the exact
 * port of Spark's QuantileSummaries) for the child types Spark has, keeps the native function for the types Spark
 * does not have, and validates the percentage and the accuracy with Spark's rules.
 */
public class SparkPercentileApproxAlignmentTest extends SparkTestBase {
    private static final String SPARK_PERCENTILE_APPROX = "spark_percentile_approx";

    @BeforeAll
    public static void beforeAll() throws Exception {
        SparkTestBase.beforeClass();
        // Spark has no LARGEINT and no DECIMAL256, and the Spark dialect cannot spell them, so the columns are
        // created with the default dialect.
        connectContext.getSessionVariable().setSqlDialect("StarRocks");
        try {
            starRocksAssert.withTable("CREATE TABLE `tspark_pct` (\n" +
                    "  `l` largeint NULL COMMENT \"\",\n" +
                    "  `d256` decimal(50, 2) NULL\n" +
                    ") ENGINE=OLAP\n" +
                    "DUPLICATE KEY(`l`)\n" +
                    "DISTRIBUTED BY HASH(`l`) BUCKETS 3\n" +
                    "PROPERTIES (\"replication_num\" = \"1\");");
        } finally {
            connectContext.getSessionVariable().setSqlDialect("spark");
        }
    }

    private static FunctionCallExpr analyzedAggregate(String sql) {
        StatementBase stmt = analyzeSuccess(sql);
        SelectRelation relation = (SelectRelation) ((QueryStatement) stmt).getQueryRelation();
        Expr expr = relation.getSelectList().getItems().get(0).getExpr();
        Assertions.assertTrue(expr instanceof FunctionCallExpr, expr.getClass().getName());
        return (FunctionCallExpr) expr;
    }

    private static void planFail(String sql, String expectedMessage) {
        try {
            getPlanAndFragment(sql);
            Assertions.fail("Miss an exception for: " + sql);
        } catch (StarRocksPlannerException e) {
            Assertions.assertTrue(e.getMessage().contains(expectedMessage), e.getMessage());
        } catch (Exception e) {
            Assertions.fail("Unexpected exception for " + sql + ": " + e);
        }
    }

    @Test
    public void testScalarPercentageKeepsTheChildType() throws Exception {
        FunctionCallExpr call = analyzedAggregate("select percentile_approx(tc, 0.5) from tall");
        Assertions.assertEquals(SPARK_PERCENTILE_APPROX, call.getFunctionName());
        Assertions.assertEquals(2, call.getChildren().size());
        Assertions.assertTrue(call.getChild(1).getType().isDouble(), call.getChild(1).getType().toSql());
        // Spark returns the child type, not DOUBLE
        Assertions.assertTrue(call.getType().isInt(), call.getType().toSql());
        getPlanAndFragment("select percentile_approx(tc, 0.5) from tall");
    }

    @Test
    public void testAccuracyArgumentIsKept() throws Exception {
        // the parse time adapter used to drop the accuracy argument
        FunctionCallExpr call = analyzedAggregate("select percentile_approx(tc, 0.5, 100) from tall");
        Assertions.assertEquals(SPARK_PERCENTILE_APPROX, call.getFunctionName());
        Assertions.assertEquals(3, call.getChildren().size());
        Assertions.assertTrue(call.getChild(2).getType().isBigint(), call.getChild(2).getType().toSql());
        getPlanAndFragment("select percentile_approx(tc, 0.5, 100) from tall");
    }

    @Test
    public void testStringChildIsCastToDouble() {
        // Spark accepts a string child through its implicit numeric cast, and the result is then DOUBLE
        FunctionCallExpr call = analyzedAggregate("select percentile_approx(ta, 0.5) from tall");
        Assertions.assertEquals(SPARK_PERCENTILE_APPROX, call.getFunctionName());
        Assertions.assertTrue(call.getChild(0) instanceof CastExpr, call.getChild(0).getClass().getName());
        Assertions.assertTrue(call.getChild(0).getType().isDouble());
        Assertions.assertTrue(call.getType().isDouble(), call.getType().toSql());
    }

    @Test
    public void testDateTimestampAndDecimalKeepTheChildType() {
        FunctionCallExpr date = analyzedAggregate("select percentile_approx(ti, 0.5) from tall");
        Assertions.assertEquals(SPARK_PERCENTILE_APPROX, date.getFunctionName());
        Assertions.assertTrue(date.getType().isDate(), date.getType().toSql());

        FunctionCallExpr datetime = analyzedAggregate("select percentile_approx(th, 0.5) from tall");
        Assertions.assertEquals(SPARK_PERCENTILE_APPROX, datetime.getFunctionName());
        Assertions.assertTrue(datetime.getType().isDatetime(), datetime.getType().toSql());

        FunctionCallExpr decimal = analyzedAggregate("select percentile_approx(tj, 0.5) from tall");
        Assertions.assertEquals(SPARK_PERCENTILE_APPROX, decimal.getFunctionName());
        Assertions.assertTrue(decimal.getType().isDecimalV3(), decimal.getType().toSql());
        Assertions.assertEquals(9, decimal.getType().getPrecision());
        Assertions.assertEquals(3, ((ScalarType) decimal.getType()).getScalarScale());
    }

    @Test
    public void testArrayPercentageReturnsArrayOfTheChildType() throws Exception {
        FunctionCallExpr call = analyzedAggregate("select percentile_approx(tc, array(0.5, 0.4)) from tall");
        Assertions.assertEquals(SPARK_PERCENTILE_APPROX, call.getFunctionName());
        Assertions.assertTrue(call.getType().isArrayType(), call.getType().toSql());
        Assertions.assertTrue(((ArrayType) call.getType()).getItemType().isInt(), call.getType().toSql());
        Assertions.assertTrue(call.getChild(1).getType().isArrayType(), call.getChild(1).getType().toSql());
        Assertions.assertTrue(((ArrayType) call.getChild(1).getType()).getItemType().isDouble());
        getPlanAndFragment("select percentile_approx(tc, array(0.5, 0.4)) from tall");
    }

    @Test
    public void testEmptyPercentageArrayIsAccepted() throws Exception {
        // Spark returns NULL for every group; the StarRocks percentile_approx rejects an empty array
        FunctionCallExpr call = analyzedAggregate("select percentile_approx(tc, array()) from tall");
        Assertions.assertEquals(SPARK_PERCENTILE_APPROX, call.getFunctionName());
        getPlanAndFragment("select percentile_approx(tc, array()) from tall");
    }

    @Test
    public void testNullChildAndNullPercentage() throws Exception {
        FunctionCallExpr nullChild = analyzedAggregate("select percentile_approx(null, 0.5) from tall");
        Assertions.assertEquals(SPARK_PERCENTILE_APPROX, nullChild.getFunctionName());
        Assertions.assertTrue(nullChild.getType().isDouble(), nullChild.getType().toSql());
        getPlanAndFragment("select percentile_approx(null, 0.5) from tall");

        // Spark evaluates the percentage and rejects a NULL with UNEXPECTED_NULL (percentage)
        planFail("select percentile_approx(tc, null) from tall", "percentage must not be NULL");
        planFail("select percentile_approx(tc, cast(null as double)) from tall", "percentage must not be NULL");
    }

    @Test
    public void testDistinctIsKept() throws Exception {
        FunctionCallExpr call = analyzedAggregate("select percentile_approx(distinct tc, 0.5) from tall");
        Assertions.assertEquals(SPARK_PERCENTILE_APPROX, call.getFunctionName());
        Assertions.assertTrue(call.getParams().isDistinct());
        getPlanAndFragment("select percentile_approx(distinct tc, 0.5) from tall");
    }

    @Test
    public void testLargeintAndDecimal256KeepTheNativeFunction() {
        // types Spark does not have keep the documented StarRocks approximation and its DOUBLE result
        FunctionCallExpr largeint = analyzedAggregate("select percentile_approx(l, 0.5) from tspark_pct");
        Assertions.assertEquals("percentile_approx", largeint.getFunctionName());
        Assertions.assertTrue(largeint.getType().isDouble(), largeint.getType().toSql());

        FunctionCallExpr decimal256 = analyzedAggregate("select percentile_approx(d256, 0.5) from tspark_pct");
        Assertions.assertEquals("percentile_approx", decimal256.getFunctionName());
        Assertions.assertTrue(decimal256.getType().isDouble(), decimal256.getType().toSql());
    }

    @Test
    public void testUnsupportedChildTypesAreRejected() {
        analyzeFail("select percentile_approx(tc > 0, 0.5) from tall", "percentile_approx requires a numeric");
        analyzeFail("select percentile_approx(tk, 0.5) from tall", "percentile_approx requires a numeric");
        analyzeFail("select percentile_approx(c2, 0.5) from test_array", "percentile_approx requires a numeric");
        analyzeFail("select percentile_approx(c1, 0.5) from test_map", "percentile_approx requires a numeric");
    }

    @Test
    public void testAccuracyMustBeIntegral() {
        // Spark requires the INTEGRAL type: a DECIMAL or a NULL accuracy is rejected at analysis
        analyzeFail("select percentile_approx(tc, 0.5, 10.5) from tall", "requires the INTEGRAL type");
        analyzeFail("select percentile_approx(tc, 0.5, null) from tall", "requires the INTEGRAL type");
    }

    @Test
    public void testPercentageMustBeConstantAndInRange() {
        planFail("select percentile_approx(tc, tf) from tall", "constant percentage");
        planFail("select percentile_approx(tc, 1.5) from tall", "between 0 and 1");
        planFail("select percentile_approx(tc, -0.5) from tall", "between 0 and 1");
        planFail("select percentile_approx(tc, array(0.5, -0.1)) from tall", "between 0 and 1");
        planFail("select percentile_approx(tc, array(0.5, null)) from tall", "ARRAY<DOUBLE>");
    }

    @Test
    public void testAccuracyMustBeAConstantInRange() {
        planFail("select percentile_approx(tc, 0.5, td) from tall", "constant accuracy");
        planFail("select percentile_approx(tc, 0.5, 0) from tall", "(0, 2147483647]");
        planFail("select percentile_approx(tc, 0.5, 2147483648) from tall", "(0, 2147483647]");
    }

    @Test
    public void testSupportedCallsPlan() throws Exception {
        getPlanAndFragment("select percentile_approx(tc, 0.5), percentile_approx(tc, array(0.5, 0.9), 100) " +
                "from tall group by td");
        getPlanAndFragment("select approx_percentile(tc, 0.5) from tall");
        getPlanAndFragment("select percentile_approx(tb, 0.5) from tall");
        getPlanAndFragment("select percentile_approx(td, 0.5) from tall");
        getPlanAndFragment("select percentile_approx(te, 0.5) from tall");
        getPlanAndFragment("select percentile_approx(tf, 0.5) from tall");
        getPlanAndFragment("select percentile_approx(ti, 0.5) from tall");
        getPlanAndFragment("select percentile_approx(th, 0.5) from tall");
        getPlanAndFragment("select percentile_approx(tj, 0.5) from tall");
        getPlanAndFragment("select percentile_approx(ta, 0.5) from tall");
        getPlanAndFragment("select percentile_approx(tc, 0.5, 1) from tall");
        getPlanAndFragment("select percentile_approx(distinct tc, array(0.5, 0.9)) from tall");
    }
}
