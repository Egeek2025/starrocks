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
import com.starrocks.connector.parser.spark.function.SparkFunctionCatalog;
import com.starrocks.server.GlobalStateMgr;
import com.starrocks.sql.analyzer.Analyzer;
import com.starrocks.sql.analyzer.AstToStringBuilder;
import com.starrocks.sql.ast.CreateViewStmt;
import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.ast.expression.AnalyticExpr;
import com.starrocks.sql.ast.expression.AnalyticWindow;
import com.starrocks.sql.ast.expression.AnalyticWindowBoundary;
import com.starrocks.sql.ast.expression.ArrayExpr;
import com.starrocks.sql.ast.expression.BinaryPredicate;
import com.starrocks.sql.ast.expression.CastExpr;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.IntLiteral;
import com.starrocks.sql.ast.expression.SlotRef;
import com.starrocks.sql.optimizer.rewrite.ConstantFunction;
import com.starrocks.sql.optimizer.rewrite.ScalarOperatorFunctions;
import com.starrocks.sql.parser.SqlParser;
import com.starrocks.type.BooleanType;
import com.starrocks.type.DateType;
import com.starrocks.type.FloatType;
import com.starrocks.type.IntegerType;
import com.starrocks.type.ScalarType;
import com.starrocks.type.Type;
import org.apache.commons.lang3.StringUtils;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Batch 1 of the Spark function alignment (design 2026-11-09 section 7): the rewrites that make the Spark
 * adapter of the function above return the value of Spark, and the values that the old form returned.
 */
public class SparkFunctionAlignmentTest extends SparkTestBase {
    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
    }

    /** The expression of the first output column, after the analysis. */
    private static Expr output(String sql) {
        StatementBase statement = analyzeSuccess(sql);
        SelectRelation relation = (SelectRelation) ((QueryStatement) statement).getQueryRelation();
        return relation.getOutputExpression().get(0);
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
    public void testPmodRunsTheSparkFunction() throws Exception {
        // StarRocks pmod follows the sign of the divisor (MySQL); Spark keeps a negative remainder positive. The
        // Spark dialect runs spark_pmod with each argument cast once to its Spark operand type.
        assertPlanContains("select pmod(v1, v2) as r from t0", "spark_pmod(");
        assertPlanNotContains("select pmod(v1, v2) as r from t0", "if(", "%");
        // the rewritten name stays unqualified, so a view definition that embeds it can be re-parsed
        Expr rebuilt = output("select pmod(v1, v2) from t0");
        Assertions.assertEquals(FunctionSet.SPARK_PMOD, ((FunctionCallExpr) rebuilt).getFunctionName());
        Assertions.assertNull(((FunctionCallExpr) rebuilt).getDbName());
        // A NULL argument becomes NULL in both engines
        Assertions.assertEquals(IntegerType.INT, output("select pmod(null, 3) from t0").getType());
        Assertions.assertEquals(IntegerType.BIGINT, output("select pmod(v1, null) from t0").getType());
    }

    @Test
    public void testPmodEvaluatesEachArgumentOnce() throws Exception {
        // N-B1 of the second 2026-11-11 review: the old MOD/ADD rebuild repeated each argument four to six times,
        // so the sign test and the returned value of pmod(rand() ..., 7) came from different draws and the result
        // left [0, 7) (Spark 3.5.2: min 0 / max 6 over 200000 rows; the old rewrite: -6 / 6)
        for (String sql : new String[] {
                "select pmod(cast(rand() * 100 as int) - 50, 7) from t0",
                "select pmod(rand() * 100 - 50, 7) from t0",
                "select pmod(cast(rand() * 100 as decimal(10, 2)), cast(7 as decimal(3, 1))) from t0"}) {
            String plan = getFragmentPlan(sql);
            Assertions.assertTrue(plan.contains("spark_pmod("), plan);
            Assertions.assertEquals(1, StringUtils.countMatches(plan, "rand("), plan);
        }
    }

    @Test
    public void testPmodResultTypesMatchSpark() {
        // measured against Spark 3.5.2: the wider of the two numeric types, without the StarRocks BIGINT
        // promotion of the native pmod
        Assertions.assertEquals(IntegerType.TINYINT,
                output("select pmod(cast(5 as tinyint), cast(3 as tinyint)) from t0").getType());
        Assertions.assertEquals(IntegerType.SMALLINT, output("select pmod(tb, tb) from tall").getType());
        Assertions.assertEquals(IntegerType.INT, output("select pmod(tc, tc) from tall").getType());
        Assertions.assertEquals(IntegerType.BIGINT, output("select pmod(td, tc) from tall").getType());
        Assertions.assertEquals(IntegerType.BIGINT, output("select pmod(tc, td) from tall").getType());
        Assertions.assertEquals(IntegerType.INT, output("select pmod(5, 3) from t0").getType());
        Assertions.assertEquals(IntegerType.INT, output("select pmod(-5, 3) from t0").getType());
        // a bare constant is an INT in Spark even when StarRocks types the literal narrower
        Assertions.assertEquals(IntegerType.INT, output("select pmod(5, tb) from tall").getType());
        Assertions.assertEquals(IntegerType.BIGINT, output("select pmod(5000000000, 3) from t0").getType());
        Assertions.assertEquals(IntegerType.BIGINT, output("select pmod(cast(5 as int), v1) from t0").getType());
        // float + float, an integer promoted to float, and any DOUBLE operand
        Assertions.assertEquals(FloatType.FLOAT, output("select pmod(te, te) from tall").getType());
        Assertions.assertEquals(FloatType.FLOAT, output("select pmod(te, tc) from tall").getType());
        Assertions.assertEquals(FloatType.DOUBLE, output("select pmod(tf, tf) from tall").getType());
        Assertions.assertEquals(FloatType.DOUBLE, output("select pmod(te, tf) from tall").getType());
        Assertions.assertEquals(FloatType.DOUBLE, output("select pmod(tc, tf) from tall").getType());
    }

    /**
     * The Spark DECIMAL(p, s) of a result: spark_pmod returns the width of its resolved overload (DECIMAL128 when
     * the backend registers only that one), so the precision and scale are compared, not the storage width.
     */
    private static void assertDecimal(int precision, int scale, Type type) {
        Assertions.assertTrue(type.isDecimalV3(), type.toSql());
        Assertions.assertEquals(precision, ((ScalarType) type).getScalarPrecision(), type.toSql());
        Assertions.assertEquals(scale, ((ScalarType) type).getScalarScale(), type.toSql());
    }

    @Test
    public void testPmodDecimalResultTypesMatchSpark() {
        // measured against Spark 3.5.2: Pmod.resultDecimalType, the Remainder rule
        assertDecimal(3, 1, output("select pmod(cast(5.5 as decimal(3,1)), cast(2.0 as decimal(3,1))) from t0").getType());
        assertDecimal(5, 2, output("select pmod(cast(12.34 as decimal(5,2)), cast(-3.1 as decimal(4,1))) from t0").getType());
        assertDecimal(9, 3, output("select pmod(tj, tj) from tall").getType());
        // a non-decimal argument is promoted with DecimalPrecision: a literal uses the digits of its value
        // (an integer literal is a Decimal(1, 0) for 2 and 3, also when it is negative), and an integral
        // expression uses the decimal of its type
        assertDecimal(2, 1, output("select pmod(cast(5.5 as decimal(3,1)), 2) from t0").getType());
        assertDecimal(2, 1, output("select pmod(cast(5.5 as decimal(3,1)), -2) from t0").getType());
        assertDecimal(3, 1, output("select pmod(cast(5.5 as decimal(3,1)), 2 * 3) from t0").getType());
        assertDecimal(4, 3, output("select pmod(tj, 3) from tall").getType());
        assertDecimal(6, 3, output("select pmod(tj, cast(2 as tinyint)) from tall").getType());
        assertDecimal(8, 3, output("select pmod(tj, tb) from tall").getType());
        assertDecimal(9, 3, output("select pmod(tj, tc) from tall").getType());
        assertDecimal(9, 3, output("select pmod(tj, td) from tall").getType());
        // a NULL argument takes the type of the other argument
        assertDecimal(3, 1, output("select pmod(cast(5.5 as decimal(3,1)), cast(null as decimal(3,1))) from t0").getType());
        assertDecimal(9, 3, output("select pmod(null, tj) from tall").getType());
        // a FLOAT or DOUBLE next to a DECIMAL turns the decimal into a DOUBLE
        Assertions.assertEquals(FloatType.DOUBLE, output("select pmod(tj, te) from tall").getType());
        Assertions.assertEquals(FloatType.DOUBLE, output("select pmod(tj, tf) from tall").getType());
    }

    @Test
    public void testPmodDecimalRunsTheSparkFunction() throws Exception {
        assertPlanContains("select pmod(tj, cast(-3.0 as decimal(9,3))) as r from tall", "spark_pmod(");
        assertPlanNotContains("select pmod(tj, cast(-3.0 as decimal(9,3))) as r from tall", "if(");
        Expr rebuilt = output("select pmod(tj, cast(-3.0 as decimal(9,3))) from tall");
        Assertions.assertEquals(FunctionSet.SPARK_PMOD, ((FunctionCallExpr) rebuilt).getFunctionName());
        // the decimal(38,0) / decimal(38,20) pair of the old DECIMAL256 sum path: the operands keep their own
        // types and the result is the Remainder rule, decimal(38,20)
        assertDecimal(38, 20, output("select pmod(cast(-1.23456789012345678901 as decimal(38,20)), "
                + "cast(10000000000000000000000000000000000000 as decimal(38,0))) from t0").getType());
        Assertions.assertNull(((FunctionCallExpr) rebuilt).getDbName());
        // LARGEINT has no Spark type and keeps the native function, like the two NULL arguments. The Spark dialect
        // cannot spell LARGEINT (such a query is rejected, it is not handed to the StarRocks parser), so it is a column.
        starRocksAssert.withTable("CREATE TABLE `tpmod_largeint` (\n  `d` decimal(9, 3) NULL,\n  `l` largeint NULL\n"
                + ") ENGINE=OLAP\nDUPLICATE KEY(`d`)\nDISTRIBUTED BY HASH(`d`) BUCKETS 1\n"
                + "PROPERTIES (\"replication_num\" = \"1\");");
        try {
            Expr largeint = output("select pmod(d, l) from tpmod_largeint");
            Assertions.assertTrue(largeint instanceof FunctionCallExpr, largeint.getClass().getSimpleName());
            Assertions.assertEquals("pmod", ((FunctionCallExpr) largeint).getFunctionName());
        } finally {
            starRocksAssert.dropTable("tpmod_largeint");
        }
    }

    @Test
    public void testPmodStringArgumentIsDouble() {
        // a string operand is implicitly converted to DOUBLE by Spark's binary arithmetic coercion; a string
        // next to a DECIMAL becomes a DOUBLE as well
        Assertions.assertEquals(FloatType.DOUBLE, output("select pmod(5, '3') from t0").getType());
        Assertions.assertEquals(FloatType.DOUBLE, output("select pmod('5', 3) from t0").getType());
        Assertions.assertEquals(FloatType.DOUBLE, output("select pmod(ta, tc) from tall").getType());
        Assertions.assertEquals(FloatType.DOUBLE, output("select pmod(tj, '3') from tall").getType());
        Assertions.assertEquals(FloatType.DOUBLE, output("select pmod(null, '3') from t0").getType());
        Expr rebuilt = output("select pmod(5, '3') from t0");
        Assertions.assertEquals(FunctionSet.SPARK_PMOD, ((FunctionCallExpr) rebuilt).getFunctionName());
        Assertions.assertNull(((FunctionCallExpr) rebuilt).getDbName());
    }

    @Test
    public void testPmodRejectsNonNumericArguments() {
        // Spark raises DATATYPE_MISMATCH, while the native pmod would return a value for these types
        for (String sql : new String[] {
                "select pmod(true, 3) from t0",
                "select pmod(ti, 3) from tall",
                "select pmod(th, 3) from tall",
                "select pmod(tk, 3) from tall"}) {
            analyzeFail(sql, "pmod requires numeric or string arguments");
        }
    }

    @Test
    public void testPmodDefaultDialectKeepsTheNativeFunction() {
        withDefaultDialect(() -> {
            // the default dialect keeps the MySQL sign and the StarRocks BIGINT return type
            Expr pmod = output("select pmod(5, -3) from t0");
            Assertions.assertTrue(pmod instanceof FunctionCallExpr, pmod.getClass().getSimpleName());
            Assertions.assertEquals("pmod", ((FunctionCallExpr) pmod).getFunctionName());
            Assertions.assertEquals(IntegerType.BIGINT, pmod.getType());
        });
    }

    /** The analyzed call of the first output column, which has to be a function call. */
    private static FunctionCallExpr outputCall(String sql) {
        Expr expr = output(sql);
        Assertions.assertTrue(expr instanceof FunctionCallExpr, AstToStringBuilder.toString(expr));
        return (FunctionCallExpr) expr;
    }

    @Test
    public void testConcatWsJoinsOneArrayOfAllArguments() throws Exception {
        // Spark: every element of every array and every non-NULL scalar, NULL elements skipped, '' when nothing is
        // left, NULL only for a NULL separator. array_join over one concatenated array has exactly that rule, so
        // the call is array_join(array_concat(coalesce(array, []), [scalars...]), sep) and the view-safe name
        // stays unqualified. Measured values (Spark 3.5.2 and this rewrite on 4.1): concat_ws(',', 'a', '', 'b') is
        // 'a,,b', concat_ws(',', array('a', null, ''), null, 'x') is 'a,,x', concat_ws(',') and
        // concat_ws(',', cast(null as array<string>)) are '', concat_ws('-', array(1, 2), 3) is '1-2-3'.
        FunctionCallExpr mixed = outputCall("select concat_ws('-', c1, array('a', 'b'), 'x', c2) from test_array");
        Assertions.assertEquals("array_join", mixed.getFunctionName());
        Assertions.assertNull(mixed.getDbName());
        Assertions.assertTrue(mixed.getType().isStringType());
        Assertions.assertEquals("array_concat", ((FunctionCallExpr) mixed.getChild(0)).getFunctionName());
        String plan = getFragmentPlan("select concat_ws('-', c1, array('a', 'b'), 'x', c2) from test_array");
        Assertions.assertTrue(plan.contains("array_join("), plan);
        for (String removed : new String[] {"array_remove", "array_length", "concat_ws", "if("}) {
            Assertions.assertFalse(plan.contains(removed), removed + " in " + plan);
        }
        // only scalars: one array constructor, no array_concat
        FunctionCallExpr scalars = outputCall("select concat_ws('-', ta, tb) from tall");
        Assertions.assertEquals("array_join", scalars.getFunctionName());
        Assertions.assertTrue(scalars.getChild(0) instanceof ArrayExpr, AstToStringBuilder.toString(scalars));
        // only the separator: array_join of an empty array is ''
        FunctionCallExpr onlySeparator = outputCall("select concat_ws(',') from t0");
        Assertions.assertEquals("array_join", onlySeparator.getFunctionName());
        Assertions.assertTrue(onlySeparator.getType().isStringType());
        // a NULL separator wins even when every argument is NULL: array_join returns NULL for it
        FunctionCallExpr nullSeparator =
                outputCall("select concat_ws(cast(null as string), ta, cast(null as array<string>)) from tall");
        Assertions.assertEquals("array_join", nullSeparator.getFunctionName());
    }

    @Test
    public void testConcatWsEvaluatesEachArgumentOnce() throws Exception {
        // N-S3 of the second 2026-11-11 review: the old form evaluated an array argument three times and the
        // separator twice or more, which breaks a non-deterministic argument the same way as N-B1
        String plan = getFragmentPlan("select concat_ws(cast(rand() as string), split(ta, ','), "
                + "cast(rand() as string)) from tall");
        Assertions.assertEquals(1, StringUtils.countMatches(plan, "split("), plan);
        Assertions.assertEquals(2, StringUtils.countMatches(plan, "rand("), plan);
    }

    @Test
    public void testConcatWsDefaultDialectKeepsTheNullArray() {
        withDefaultDialect(() -> {
            // the native concat_ws keeps returning NULL for a NULL array
            Expr concat = output("select concat_ws(',', cast(null as array<string>)) from t0");
            Assertions.assertTrue(concat instanceof FunctionCallExpr, concat.getClass().getSimpleName());
            Assertions.assertEquals("concat_ws", ((FunctionCallExpr) concat).getFunctionName());
        });
    }

    @Test
    public void testCollectListAndCollectSetDropNull() throws Exception {
        // Spark: collect_list over (1, NULL, 2) is [1,2]; the native aggregate drops NULL in one pass, so the
        // old array_remove/coalesce emulation and the array_agg_if combinator are both gone
        assertPlanContains("select collect_list(v1) from t0", "spark_collect_list");
        assertPlanNotContains("select collect_list(v1) from t0", "array_agg", "array_remove", "coalesce");
        // Spark: collect_set has no duplicates and no NULL, and an empty or all NULL group is []
        assertPlanContains("select collect_set(v1) from t0", "spark_collect_set");
        assertPlanNotContains("select collect_set(v1) from t0", "array_agg", "array_remove", "coalesce");
        // FILTER (WHERE cond) becomes a CASE inside the aggregate (rendered as if(...) in the plan), the
        // aggregate still drops the NULL rows
        assertPlanContains("select collect_list(v1) filter (where v2 > 0) from t0", "spark_collect_list", "if(");
        assertPlanNotContains("select collect_list(v1) filter (where v2 > 0) from t0", "array_agg");
        assertPlanContains("select collect_set(v1) filter (where v2 > 0) from t0", "spark_collect_set", "if(");
        assertPlanNotContains("select collect_set(v1) filter (where v2 > 0) from t0", "array_agg");
    }

    @Test
    public void testSubstringIndexNullAndEmpty() throws Exception {
        // the NULL test comes first: substring_index(NULL, '', 2) is NULL, not the empty string of the empty
        // delimiter; the old form returned NULL there but lost the NULL of the string in other combinations
        assertPlanContains("select substring_index(null, '', 2) from t0", "NULL");
        // an empty delimiter and a zero count are the empty string in Spark, NULL in StarRocks
        assertPlanContains("select substring_index('a.b.c', '', 2) from t0", "''");
        assertPlanContains("select substring_index('a.b.c', '.', 0) from t0", "''");
        // a negative count keeps the last parts, this already agrees with StarRocks
        assertPlanContains("select substring_index(ta, '.', -1) from tall", "substring_index");
    }

    @Test
    public void testLocateNullAndEmptyNeedle() throws Exception {
        // Spark: locate('', 'abc', 1) is 1 (StarRocks returned 0), and any NULL argument is NULL
        // (the old form returned 1 for locate('', NULL, 1))
        assertPlanContains("select locate('', 'abc', 1) from t0", "1");
        assertPlanNotContains("select locate('', 'abc', 1) from t0", "locate");
        assertPlanContains("select locate('', null, 1) from t0", "NULL");
        assertPlanContains("select locate(null, 'abc', 1) from t0", "NULL");
        // a NULL start is 0 in Spark, even when the needle and the string are not NULL
        assertPlanContains("select locate('b', 'abc', null) from t0", "0");
        assertPlanNotContains("select locate('b', 'abc', null) from t0", "NULL");
        // the two argument form already agrees, it is left as it is
        assertPlanContains("select locate(ta, 'abc') from tall", "locate");
        assertPlanNotContains("select locate(ta, 'abc') from tall", "if(");
    }

    @Test
    public void testLagLeadOffsetZeroAndNegative() throws Exception {
        // offset 0 is the current row of the window: lag(x, 0, d) OVER (w) is first_value(x) over a frame of the
        // current row only, so the window is still analyzed (its columns, its ordering) while the value is x
        Assertions.assertAll(
                () -> assertCurrentRow("select lag(v1, 0, v2) over (order by v2) from t0"),
                () -> assertCurrentRow("select lead(v1, 0) over (partition by v3 order by v2) from t0"),
                // an aggregate argument stays the aggregate of the group (Spark: lag(count(*), 0) over (order by
                // k) is count(*) of k), it is not turned into a window aggregate of its own
                () -> assertPlanContains("select v1, lag(count(*), 0) over (order by v1) c from t0 group by v1",
                        "AGGREGATE", "first_value"),
                () -> assertPlanContains("select v1, lead(sum(v2), 0) over (order by v1) c from t0 group by v1",
                        "AGGREGATE", "first_value"),
                // control: a positive offset over an aggregate is a window function of the aggregate
                () -> assertPlanContains("select v1, lag(count(*), 1, -1) over (order by v1) c from t0 group by v1",
                        "ANALYTIC", "lag("),
                // a literal in the ORDER BY of a window is a constant, not the ordinal of an output column (Spark
                // replaces ordinals in the ORDER BY of a query only); the analyzer refuses a constant window ordering
                // for every window function alike, lag(x, 1) as lag(x, 0)
                () -> assertRejected("select lag(v1, 0) over (order by 1) from t0", "must not be constant: 1"),
                () -> assertRejected("select lag(v1, 1) over (order by 1) from t0", "must not be constant: 1"),
                // the window is analyzed: an unknown column is an error
                () -> Assertions.assertThrows(RuntimeException.class,
                        () -> analyzeSuccess("select lag(v1, 0) over (order by no_such_column) from t0")),
                // Spark: lag/lead require the OVER clause (WINDOW_FUNCTION_WITHOUT_OVER_CLAUSE), an ordered window
                // (WINDOW_FUNCTION_AND_FRAME_MISMATCH), no frame (_LEGACY_ERROR_TEMP_1035) and no FILTER
                // (FUNCTION_WITH_UNSUPPORTED_SYNTAX), whatever the offset
                () -> assertRejected("select lag(v1, 0) from t0", "WINDOW_FUNCTION_WITHOUT_OVER_CLAUSE"),
                () -> assertRejected("select lead(v1, 0, v2) from t0", "WINDOW_FUNCTION_WITHOUT_OVER_CLAUSE"),
                () -> assertRejected("select lag(v1, 0) over (partition by v3) from t0",
                        "WINDOW_FUNCTION_AND_FRAME_MISMATCH"),
                () -> assertRejected("select lag(v1, 0) over (order by v2 rows between unbounded preceding and "
                        + "current row) from t0", "Cannot specify window frame for lag function"),
                () -> assertRejected("select lag(v1, 0) filter (where v1 > 0) over (order by v2) from t0",
                        "FUNCTION_WITH_UNSUPPORTED_SYNTAX"),
                () -> assertRejected("select lead(v1, 1) filter (where v1 > 0) over (order by v2) from t0",
                        "FUNCTION_WITH_UNSUPPORTED_SYNTAX"));
        // a negative offset reverses the function; -1 is parsed as the multiplication -1 * 1. The default is
        // a literal because StarRocks rejects a nullable non-literal default even when its type matches: the
        // analyzer wraps it in a cast. The test focuses on the adapter, not on that limitation.
        AnalyticExpr swapped = (AnalyticExpr) output(
                "select lag(v1, -1, 0) over (partition by v3 order by v2) from t0");
        Assertions.assertEquals("lead", swapped.getFnCall().getFunctionName());
        Assertions.assertEquals(1L, ((IntLiteral) swapped.getFnCall().getChild(1)).getLongValue());
        assertPlanContains("select lead(v1, -2, 0) over (partition by v3 order by v2) from t0", "LAG");
        // IGNORE NULLS is kept on the rewritten call
        AnalyticExpr ignoreNulls = (AnalyticExpr) output(
                "select lag(v1, -1, 0) ignore nulls over (partition by v3 order by v2) from t0");
        Assertions.assertTrue(ignoreNulls.getFnCall().getIgnoreNulls());
    }

    private static void assertCurrentRow(String sql) {
        AnalyticExpr analytic = (AnalyticExpr) output(sql);
        Assertions.assertEquals("first_value", analytic.getFnCall().getFunctionName(), sql);
        Assertions.assertTrue(analytic.getFnCall().getChild(0) instanceof SlotRef, sql);
        Assertions.assertEquals("v1", ((SlotRef) analytic.getFnCall().getChild(0)).getColumnName(), sql);
        Assertions.assertFalse(analytic.getOrderByElements().isEmpty(), sql);
        AnalyticWindow window = analytic.getWindow();
        Assertions.assertNotNull(window, sql);
        Assertions.assertEquals(AnalyticWindow.Type.ROWS, window.getType(), sql);
        Assertions.assertEquals(AnalyticWindowBoundary.BoundaryType.CURRENT_ROW,
                window.getLeftBoundary().getBoundaryType(), sql);
        Assertions.assertEquals(AnalyticWindowBoundary.BoundaryType.CURRENT_ROW,
                window.getRightBoundary().getBoundaryType(), sql);
    }

    private static void assertRejected(String sql, String expected) {
        RuntimeException e = Assertions.assertThrows(RuntimeException.class, () -> analyzeSuccess(sql), sql);
        Assertions.assertTrue(e.getMessage().contains(expected), sql + " -> " + e.getMessage());
    }

    @Test
    public void testNullifUnifiesOnlyTheComparison() throws Exception {
        // Spark unifies the comparison only: nullif('1', 1.0) compares 1.0 = 1.0 and returns NULL, and
        // nullif('1', 2.0) returns '1' with the type of the left argument; the old form returned '1' for both
        // because it converted the left argument to the type of the right one
        FunctionCallExpr equals = (FunctionCallExpr) output("select nullif('1', 1.0) from t0");
        Assertions.assertEquals("if", equals.getFunctionName());
        BinaryPredicate comparison = (BinaryPredicate) equals.getChild(0);
        Assertions.assertTrue(comparison.getChild(0) instanceof CastExpr);
        Assertions.assertTrue(comparison.getChild(1) instanceof CastExpr);
        Assertions.assertEquals(FloatType.DOUBLE, comparison.getChild(0).getType());
        Assertions.assertEquals(FloatType.DOUBLE, comparison.getChild(1).getType());
        // the value keeps the type of the left argument (string), it is not converted to DOUBLE
        Assertions.assertTrue(equals.getChild(2).getType().isStringType());
        // strings and numbers that agree on the type keep a plain comparison
        FunctionCallExpr plain = (FunctionCallExpr) output("select nullif(v1, v2) from t0");
        Assertions.assertTrue(plain.getChild(0) instanceof BinaryPredicate);
    }

    @Test
    public void testViewKeepsTheStarRocksSemanticsWhenQueriedInASparkSession() throws Exception {
        // A view stores its SQL text and re-parses it with the default dialect when it is used, so a view that
        // was created in the default dialect keeps the StarRocks rules even when a Spark session queries it.
        connectContext.getSessionVariable().setSqlDialect("");
        try {
            starRocksAssert.withView("CREATE VIEW v_native_functions AS SELECT ceil(tj) AS c, avg(tj) AS a "
                    + "FROM tall GROUP BY tj");
        } finally {
            connectContext.getSessionVariable().setSqlDialect("spark");
        }
        assertPlanContains("select c, a from v_native_functions", "ceil");
        assertPlanNotContains("select c, a from v_native_functions", "spark_");
        // the same calls written in the Spark session do take the Spark rule, so the check above is meaningful
        assertPlanContains("select ceil(tj) from tall", "spark_ceil");
    }

    @Test
    public void testCastOfStringColumnUsesTheSparkIntegerParser() throws Exception {
        // Spark parses cast(string as int) with UTF8String.toInt: '1.5' is 1, scientific notation is invalid.
        // The constant form is folded at parse time (SparkParserTest), the column form is rewritten here.
        assertPlanContains("select cast(ta as int) from tall", "spark_string_to_int");
        assertPlanContains("select cast(ta as bigint) from tall", "spark_string_to_bigint");
        // the non ANSI TINYINT/SMALLINT forms reuse the lenient INT parser: the enclosing cast narrows the INT
        // result and returns NULL when it is out of range, which is what Spark does
        assertPlanContains("select cast(ta as tinyint) from tall", "spark_string_to_int");
        assertPlanContains("select cast(ta as smallint) from tall", "spark_string_to_int");
        Assertions.assertEquals(IntegerType.TINYINT, output("select cast(ta as tinyint) from tall").getType());
        Assertions.assertEquals(IntegerType.SMALLINT, output("select cast(ta as smallint) from tall").getType());
        // the non ANSI form is lenient, so the plain name is selected
        assertPlanNotContains("select cast(ta as int) from tall", "_ansi");
        // the constant form keeps the parse time fold and does not need the backend function
        assertPlanNotContains("select cast('1.5' as int) from t0", "spark_string");
        // TRY_CAST already returns NULL for every value that Spark rejects; the StarRocks cast agrees there
        assertPlanNotContains("select try_cast(ta as int) from tall", "spark_string");
    }

    @Test
    public void testCastOfNonStringColumnKeepsTheStarRocksCast() throws Exception {
        // the marker is type dependent: only a string source takes the Spark parser
        assertPlanNotContains("select cast(tc as bigint) from tall", "spark_string");
        assertPlanNotContains("select cast(td as int) from tall", "spark_string");
    }

    @Test
    public void testCastOfANonStringColumnKeepsPredicatePushdownButNotPruning() throws Exception {
        // The root cause of the lost range pruning is not a missing constant fold: the analyzed predicate is
        // spark_cast_integral(CAST(p AS BIGINT), 0) = 5, and ColumnFilterConverter.checkColumnRefCanPartition
        // accepts only a plain column or a native CastOperator over one, so the Spark call is not turned into a
        // range filter. Teaching it that call would be wrong in LEGACY: Spark's non ANSI integer cast wraps
        // (cast(4294967301L as int) is 5, measured on 3.5.2 and 4.2.0), so the rows matching
        // cast(p as int) = 5 are p = 5 + k * 2^32, and a range partition holding 4294967301 would be dropped by a
        // single p = 5 bound. Spark reads every partition whose source value wraps to 5; a range bound cannot
        // express that preimage, so the scan keeps all partitions and filters the rows. Constant arithmetic (a
        // constant right side such as dt = 20260101 + 0) does fold, see SparkTypeCoercionLiteralTest.
        // N10 (17:56) settled the 2/2 values below: they are the correct behaviour, not an optimization
        // regression, so they stay and are not registered in phase2-later. The wrap measurement is
        // /tmp/n9probe/out-n9-35-false.txt and out-n9-42-false.txt, both with a one line header:
        // "OK | select cast(4294967301L as int) | int | [(5,)]" on line 10.
        // batch3-T3: the source marker of an integral CAST is rewritten to the Spark backend function
        // (spark_cast_integral), because the ANSI overflow raises and the LEGACY wrap have to match Spark. The
        // enclosing CAST stays in the analyzed expression; the optimizer removes it as a same-type cast.
        Expr analyzed = output("select cast(td as int) from tall");
        Assertions.assertTrue(analyzed instanceof CastExpr, AstToStringBuilder.toString(analyzed));
        Assertions.assertTrue(analyzed.getChild(0) instanceof FunctionCallExpr, AstToStringBuilder.toString(analyzed));
        Assertions.assertEquals("spark_cast_integral",
                ((FunctionCallExpr) analyzed.getChild(0)).getFunctionName());

        starRocksAssert.withTable("CREATE TABLE `tpart` (\n" +
                "  `p` bigint NOT NULL COMMENT \"\",\n" +
                "  `k` int NULL COMMENT \"\"\n" +
                ") ENGINE=OLAP\n" +
                "DUPLICATE KEY(`p`)\n" +
                "PARTITION BY RANGE(`p`)\n" +
                "(PARTITION p1 VALUES [(\"-100\"), (\"0\")), PARTITION p2 VALUES [(\"0\"), (\"100\")))\n" +
                "DISTRIBUTED BY HASH(`p`) BUCKETS 1\n" +
                "PROPERTIES (\"replication_num\" = \"1\");");
        try {
            // the predicate still reaches the scan: every partition is read (and the rows are filtered) because
            // the wrapping preimage has no single range bound, see the comment above
            assertPlanContains("select * from tpart where cast(p as int) = 5", "spark_cast_integral",
                    "partitions=2/2");
            assertPlanContains("select * from tpart where cast(p as tinyint) = -5", "partitions=2/2");
            // a value outside every range is filtered by the scan as well
            assertPlanContains("select * from tpart where cast(p as int) = 150", "partitions=2/2");
        } finally {
            starRocksAssert.dropTable("tpart");
        }
    }

    @Test
    public void testCastInAnsiModeSelectsTheStrictVariant() throws Exception {
        connectContext.getSessionVariable().setSparkAnsiEnabled(true);
        try {
            // ANSI mode only accepts the strict integer form and raises on malformed or out-of-range input
            assertPlanContains("select cast(ta as int) from tall", "spark_string_to_int_ansi");
            assertPlanContains("select cast(ta as bigint) from tall", "spark_string_to_bigint_ansi");
            // the ANSI TINYINT/SMALLINT variants check the target range themselves: the enclosing cast would
            // return NULL instead of raising the CAST_INVALID_INPUT error Spark raises
            assertPlanContains("select cast(ta as tinyint) from tall", "spark_string_to_tinyint_ansi");
            assertPlanContains("select cast(ta as smallint) from tall", "spark_string_to_smallint_ansi");
        } finally {
            connectContext.getSessionVariable().setSparkAnsiEnabled(false);
        }
        assertPlanContains("select cast(ta as int) from tall", "spark_string_to_int");
        assertPlanNotContains("select cast(ta as int) from tall", "_ansi");
    }

    @Test
    public void testViewKeepsTheSparkCastRewrite() throws Exception {
        // the rewrite is an explicit function call, so the view definition keeps it and a later query in the
        // default dialect still runs the Spark parser instead of the StarRocks cast. starRocksAssert.withView
        // parses with the StarRocks grammar only (SqlParser.parse(sql, sqlMode)), so the statement is parsed
        // here with the session (Spark) dialect and then handed to the metastore like withView does.
        CreateViewStmt createView = (CreateViewStmt) SqlParser.parse(
                "CREATE VIEW v_spark_cast AS SELECT cast(ta AS int) AS c FROM tall",
                connectContext.getSessionVariable()).get(0);
        Analyzer.analyze(createView, connectContext);
        GlobalStateMgr.getCurrentState().getLocalMetastore().createView(createView);
        connectContext.getSessionVariable().setSqlDialect("");
        try {
            assertPlanContains("select c from v_spark_cast", "spark_string_to_int");
        } finally {
            connectContext.getSessionVariable().setSqlDialect("spark");
        }
    }

    @Test
    public void testMathFunctionsKeepNanAndInfinity() throws Exception {
        // D1: Spark 3.5 (ansi=false) keeps NaN and +/-Infinity as values, the StarRocks functions return NULL at
        // the function boundary, so the Spark dialect maps the call to the spark_* variant. The default dialect
        // keeps the StarRocks name (see testViewKeepsTheStarRocksSemanticsWhenQueriedInASparkSession).
        for (String name : new String[] {"sqrt", "asin", "acos", "exp", "cot", "log2", "sin", "cos", "tan",
                "atan", "sinh", "cosh", "tanh", "cbrt"}) {
            assertPlanContains("select " + name + "(v1) from t0", "spark_" + name);
        }
        assertPlanContains("select pow(v1, v2) from t0", "spark_pow");
        assertPlanContains("select power(v1, v2) from t0", "spark_pow");
        assertPlanContains("select atan2(v1, v2) from t0", "spark_atan2");
        assertPlanContains("select log(2, v1) from t0", "spark_log");
        // sign(NaN) is NaN in Spark and 0 in StarRocks
        assertPlanContains("select sign(v1) from t0", "spark_sign");
        assertPlanContains("select signum(v1) from t0", "spark_sign");
        // ceil/floor of a DOUBLE: NaN is 0 and an out of range value saturates in Spark
        assertPlanContains("select ceil(tf) from tall", "spark_ceil_double");
        assertPlanContains("select floor(tf) from tall", "spark_floor_double");
        // ceil(DECIMAL) keeps the DECIMAL variant; an integer argument has nothing to round (see
        // testCeilFloorOfAnIntegerReturnsTheValueAsBigint)
        assertPlanContains("select ceil(tj) from tall", "spark_ceil");
        assertPlanNotContains("select ceil(v1) from t0", "spark_");
        // the one argument log is ln, and ln/log10 already propagate NaN/Infinity like Spark
        assertPlanNotContains("select ln(v1) from t0", "spark_");
        assertPlanNotContains("select log(v1) from t0", "spark_");
        assertPlanNotContains("select log10(v1) from t0", "spark_");
    }

    @Test
    public void testCeilFloorOfAnIntegerReturnsTheValueAsBigint() throws Exception {
        // Spark widens an integral argument to BIGINT and returns the value unchanged: Ceil/Floor of an integral
        // type has no rounding to do. The StarRocks ceil/floor overload takes a DOUBLE only, so keeping the
        // StarRocks name would round ceil(9007199254740993) to ...992 and overflow floor(9223372036854775807) to
        // LONG_MIN. The rewrite has to keep the call node (the analyzer rewrites in place), so the value is the
        // argument widened to BIGINT under an identity coalesce, and no DOUBLE is left in the tree.
        for (String sql : new String[] {"select ceil(td) from tall", "select ceiling(td) from tall",
                "select floor(td) from tall", "select ceil(tc) from tall", "select floor(tb) from tall",
                "select ceil(cast(9007199254740993 as bigint)) from tall"}) {
            Expr result = output(sql);
            String plan = AstToStringBuilder.toString(result);
            Assertions.assertEquals(IntegerType.BIGINT, result.getType(), sql);
            Assertions.assertFalse(containsDouble(result), sql + " goes through DOUBLE: " + plan);
            Assertions.assertFalse(containsFunction(result, "ceil"), sql + " keeps ceil: " + plan);
            Assertions.assertFalse(containsFunction(result, "floor"), sql + " keeps floor: " + plan);
        }
    }

    /** Whether a DOUBLE appears anywhere in the tree: an integral ceil/floor must not go through one. */
    private static boolean containsDouble(Expr expr) {
        if (FloatType.DOUBLE.equals(expr.getType())) {
            return true;
        }
        for (Expr child : expr.getChildren()) {
            if (containsDouble(child)) {
                return true;
            }
        }
        return false;
    }

    /** Whether a call whose name starts with the prefix is in the tree. */
    private static boolean containsFunction(Expr expr, String prefix) {
        if (expr instanceof FunctionCallExpr
                && ((FunctionCallExpr) expr).getFunctionName().toLowerCase(Locale.ROOT).startsWith(prefix)) {
            return true;
        }
        for (Expr child : expr.getChildren()) {
            if (containsFunction(child, prefix)) {
                return true;
            }
        }
        return false;
    }

    @Test
    public void testCompositeMathFunctionsRunTheSparkFormula() throws Exception {
        // Spark-only names: Spark 3.5.2 expands them to a formula whose intermediate NaN/Infinity is kept and
        // whose expm1/log1p are precise near zero, so the backend runs the formula instead of an expression
        // built from the StarRocks functions.
        for (String name : new String[] {"acosh", "asinh", "atanh", "expm1", "log1p", "sec", "csc"}) {
            assertPlanContains("select " + name + "(v1) from t0", "spark_" + name);
        }
        assertPlanContains("select hypot(v1, v2) from t0", "spark_hypot");
    }

    @Test
    public void testIfConditionMustBeBoolean() {
        // Spark raises an analysis error, StarRocks converts the condition and runs the call
        analyzeFail("select if(1, 'a', 'b') from t0", "BOOLEAN");
        analyzeFail("select if('true', 'a', 'b') from t0", "BOOLEAN");
        // NULL is a valid condition literal in Spark
        analyzeSuccess("select if(null, 'a', 'b') from t0");
        analyzeSuccess("select if(v1 > 0, 'a', 'b') from t0");
    }

    /** The call of the first output column is the Spark backend function, with DATETIME arguments. */
    private static void assertMonthsBetweenArgs(Expr expression, int arity) {
        Assertions.assertTrue(expression instanceof FunctionCallExpr);
        FunctionCallExpr call = (FunctionCallExpr) expression;
        Assertions.assertEquals("spark_months_between", call.getFunctionName());
        Assertions.assertEquals(arity, call.getChildren().size());
        for (int i = 0; i < 2; i++) {
            Assertions.assertEquals(DateType.DATETIME, call.getChild(i).getType());
        }
    }

    @Test
    public void testMonthsBetweenRunsTheSparkFormula() {
        // Spark counts whole calendar months and adds the remaining days as a fraction of a 31 day month
        // (two last days of month are whole months). The catalog used to reject the function; it now runs the
        // Spark backend function that implements that formula.
        Assertions.assertNull(SparkFunctionCatalog.unsupportedReason("months_between"));
        assertMonthsBetweenArgs(output("select months_between('2021-03-01', '2021-01-02') from t0"), 2);

        // The third argument is passed through, not cast: Spark requires BOOLEAN.
        FunctionCallExpr call =
                (FunctionCallExpr) output("select months_between('2021-03-01', '2021-01-02', false) from t0");
        assertMonthsBetweenArgs(call, 3);
        Assertions.assertEquals(BooleanType.BOOLEAN, call.getChild(2).getType());

        // String literals, DATE and TIMESTAMP casts, and DATE/DATETIME columns all bind (Spark casts the
        // two arguments to TIMESTAMP).
        assertMonthsBetweenArgs(output("select months_between(cast('2021-03-01' as date), "
                + "cast('2021-01-02' as date)) from t0"), 2);
        assertMonthsBetweenArgs(output("select months_between(cast('2021-03-01 12:00:00' as timestamp), "
                + "cast('2021-01-01 23:59:59' as timestamp)) from t0"), 2);
        assertMonthsBetweenArgs(output("select months_between(th, ti) from tall"), 2);
        assertMonthsBetweenArgs(output("select months_between(ti, th, true) from tall"), 3);

        // A numeric or string third argument is an analysis error in Spark ("Parameter 3 requires the
        // BOOLEAN type"), and StarRocks must not accept it through an implicit BOOLEAN cast.
        analyzeFail("select months_between('2021-03-01', '2021-01-02', 0) from t0", "BOOLEAN");
        analyzeFail("select months_between('2021-03-01', '2021-01-02', v1) from t0", "BOOLEAN");
        analyzeFail("select months_between('2021-03-01', '2021-01-02', 'false') from t0", "BOOLEAN");
        // NULL is a valid roundOff in Spark (it is cast to BOOLEAN) and yields NULL.
        analyzeSuccess("select months_between('2021-03-01', '2021-01-02', null) from t0");
    }

    @Test
    public void testBooleanToStringIsTrueFalse() throws Exception {
        // N-I7 of the second 2026-11-11 review, measured on Spark 3.5.2: cast(true as string) is 'true',
        // concat('a', true) is 'atrue', concat_ws(',', true, false) is 'true,false' and
        // concat_ws(',', 1, 2.5, true) is '1,2.5,true'; StarRocks' BOOLEAN cast renders 1/0.
        assertPlanContains("select cast(tc > 0 as string) from tall", "spark_bool_to_string(");
        assertPlanContains("select concat('a', tc > 0) from tall", "spark_bool_to_string(");
        assertPlanContains("select concat_ws(',', tc > 0, tc < 0) from tall", "spark_bool_to_string(");
        assertPlanContains("select concat_ws(',', 1, 2.5, tc > 0) from tall", "spark_bool_to_string(");
        assertPlanContains("select (tc > 0) || 'x' from tall", "spark_bool_to_string(");
        // a constant is folded in the frontend to the Spark text (spark_bool_to_string has a constant function)
        assertPlanContains("select cast(true as string), cast(false as string) from t0", "'true'", "'false'");
        // the folded plan still names the slot after the backend function, so only the call form is checked
        assertPlanNotContains("select cast(true as string) from t0", "spark_bool_to_string(", "'1'");
        assertPlanContains("select concat('a', true) from t0", "'atrue'");
        // TRY_CAST renders the same text
        assertPlanContains("select try_cast(tc > 0 as string) from tall", "spark_bool_to_string(");
        // the call node is the backend function itself, so a view stores it
        FunctionCallExpr cast = outputCall("select cast(tc > 0 as string) from tall");
        Assertions.assertEquals(FunctionSet.SPARK_BOOL_TO_STRING, cast.getFunctionName());
        Assertions.assertNull(cast.getDbName());
        Assertions.assertTrue(cast.getType().isStringType());
    }

    @Test
    public void testDoubleToStringUsesJavaFormat() throws Exception {
        // N-I8: Spark 3.5.2 on Java 17 renders 1.0 / 1.23456789E8 / 2.7077721722573128E18 / 9.999999999999999E22 /
        // 4.35E-5 / 1.5 for the six expressions below, StarRocks 1 / 123456789 / 2707772172257312800 /
        // 99999999999999990000000 / 0.0000435 / 1.5. The digit mode argument is the constant JDK17 mode (0).
        String sql = "select cast(cast(1.0 as double) as string), cast(cast(123456789.0 as double) as string), "
                + "cast(2707772172257312768D as string), cast(1.0E23D as string), "
                + "cast(cast(4.35E-5 as double) as string), concat('', 1.5D) from t0";
        String plan = getFragmentPlan(sql);
        Assertions.assertEquals(6, StringUtils.countMatches(plan, "spark_double_to_string("), plan);
        assertPlanContains("select cast(tf as string) from tall", "spark_double_to_string(", ", 0)");
        assertPlanContains("select cast(te as string) from tall", "spark_float_to_string(", ", 0)");
        assertPlanContains("select concat('f', te, tf) from tall", "spark_float_to_string(",
                "spark_double_to_string(");
        assertPlanContains("select concat_ws('-', tf, te, tc > 0) from tall", "spark_double_to_string(",
                "spark_float_to_string(", "spark_bool_to_string(");
        FunctionCallExpr cast = outputCall("select cast(tf as string) from tall");
        Assertions.assertEquals(FunctionSet.SPARK_DOUBLE_TO_STRING, cast.getFunctionName());
        Assertions.assertEquals(2, cast.getChildren().size());
        Assertions.assertEquals(IntegerType.TINYINT, cast.getChild(1).getType());
        Assertions.assertEquals(0L, ((IntLiteral) cast.getChild(1)).getLongValue());
    }

    @Test
    public void testDoubleToStringIsNotFoldedInTheFrontend() throws Exception {
        // the digits of Double.toString depend on the JVM (Java 8-17 FloatingDecimal, Java 19+ shortest), and the
        // frontend does not run on the JVM of the Spark cluster: a constant keeps the backend call
        assertPlanContains("select cast(1.0D as string) from t0", "spark_double_to_string(1.0, 0)");
        assertPlanContains("select cast(cast(0.1 as float) as string) from t0", "spark_float_to_string(");
        List<String> folded = new ArrayList<>();
        for (Method method : ScalarOperatorFunctions.class.getDeclaredMethods()) {
            for (ConstantFunction function : constantFunctions(method)) {
                folded.add(function.name().toLowerCase(Locale.ROOT));
            }
        }
        Assertions.assertTrue(folded.contains("upper"), "no constant function found: " + folded);
        Assertions.assertFalse(folded.contains(FunctionSet.SPARK_DOUBLE_TO_STRING), folded.toString());
        Assertions.assertFalse(folded.contains(FunctionSet.SPARK_FLOAT_TO_STRING), folded.toString());
    }

    /** The constant functions a method declares, directly or in the ConstantFunction.List container. */
    private static List<ConstantFunction> constantFunctions(Method method) throws Exception {
        List<ConstantFunction> functions = new ArrayList<>();
        for (Annotation annotation : method.getDeclaredAnnotations()) {
            if (annotation instanceof ConstantFunction) {
                functions.add((ConstantFunction) annotation);
            } else if (annotation.annotationType().getName().equals(ConstantFunction.class.getName() + "$List")) {
                Method list = annotation.annotationType().getDeclaredMethod("list");
                list.setAccessible(true);
                for (ConstantFunction function : (ConstantFunction[]) list.invoke(annotation)) {
                    functions.add(function);
                }
            }
        }
        return functions;
    }

    @Test
    public void testCastToStringOfOtherTypesKeepsTheStarRocksCast() throws Exception {
        // any other source keeps the StarRocks cast under an identity coalesce of the cast itself, which has a
        // string type for every source (a coalesce of a VARBINARY source does not resolve). A TIMESTAMP source is
        // Spark's text since batch 31 P31-32 (trailing zeros of the fraction dropped: CAST(TIMESTAMP
        // '1996-09-09 10:11:12.4' AS STRING) is 1996-09-09 10:11:12.4 on 3.5.2 and 4.2.0 with ANSI on and off, the
        // StarRocks cast writes 10:11:12.400000), see SparkB31Fix5Test#timestampStringDropsTheTrailingZerosOfTheFraction
        for (String sql : new String[] {"select cast(tc as string) from tall", "select cast(tj as string) from tall",
                "select cast(tk as string) from tall", "select cast(ta as varchar(10)) from tall"}) {
            FunctionCallExpr marker = outputCall(sql);
            Assertions.assertEquals(FunctionSet.COALESCE, marker.getFunctionName(), sql);
            Assertions.assertTrue(marker.getChild(0) instanceof CastExpr, sql);
            getFragmentPlan(sql);
        }
        // the single argument coalesce is simplified away: the plan shows the plain cast
        assertPlanContains("select cast(tc as string) from tall", "CAST(");
        // the simplified plan still names the slot after the erased call, so only the call form is checked
        assertPlanNotContains("select cast(tc as string) from tall", "coalesce(", "spark_");
        // a string literal source needs no marker
        Assertions.assertFalse(output("select cast('x' as string) from t0") instanceof FunctionCallExpr);
    }

    @Test
    public void testStringCastsKeepTheirMeaningInTheDefaultDialect() {
        withDefaultDialect(() -> {
            Expr cast = output("select cast(tf as string) from tall");
            Assertions.assertTrue(cast instanceof CastExpr, cast.getClass().getSimpleName());
            Expr concat = output("select concat('a', tf) from tall");
            Assertions.assertFalse(AstToStringBuilder.toString(concat).contains("spark_"),
                    AstToStringBuilder.toString(concat));
        });
    }

    @Test
    public void testCastOfDecimalToIntegerWrapsLikeSpark() throws Exception {
        // N-S4, measured on Spark 3.5.2 (ansi=false): cast(cast('12345678901.9' as decimal(20,1)) as int) is
        // -539222987, as smallint 7221, as tinyint 53, and cast(cast('99999999999999999999.9' as decimal(21,1))
        // as bigint) is 7766279631452241919; StarRocks returns NULL for all four
        assertPlanContains("select cast(tj as int) from tall", "spark_decimal_to_int(");
        assertPlanContains("select cast(tj as bigint) from tall", "spark_decimal_to_bigint(");
        assertPlanContains("select cast(tj as smallint) from tall", "spark_decimal_to_smallint(");
        assertPlanContains("select cast(tj as tinyint) from tall", "spark_decimal_to_tinyint(");
        assertPlanContains("select cast(cast('12345678901.9' as decimal(20,1)) as int) from t0",
                "spark_decimal_to_int(");
        // a DECIMAL literal is a DECIMAL source in Spark as well
        assertPlanContains("select cast(12345678901.9 as int) from t0", "spark_decimal_to_int(");
        Assertions.assertEquals(IntegerType.TINYINT, output("select cast(tj as tinyint) from tall").getType());
        // TRY_CAST and the other sources keep the StarRocks cast
        assertPlanNotContains("select try_cast(tj as int) from tall", "spark_decimal");
        assertPlanNotContains("select cast(tf as int) from tall", "spark_decimal");
        connectContext.getSessionVariable().setSparkAnsiEnabled(true);
        try {
            // ANSI mode keeps the StarRocks cast (NULL out of range; Spark raises CAST_OVERFLOW, not emulated)
            assertPlanNotContains("select cast(tj as int) from tall", "spark_decimal");
        } finally {
            connectContext.getSessionVariable().setSparkAnsiEnabled(false);
        }
    }

    @Test
    public void testCeilFloorOfLargeintReturnsTheValue() throws Exception {
        // N-S5: LARGEINT has no Spark type and nothing to round; the StarRocks DOUBLE overload returned BIGINT_MIN
        // for 170141183460469231731687303715884105727. The Spark dialect cannot spell LARGEINT, so the column is
        // created with the default dialect.
        connectContext.getSessionVariable().setSqlDialect("StarRocks");
        try {
            starRocksAssert.withTable("CREATE TABLE `tlargeint` (\n" +
                    "  `k` int NULL COMMENT \"\",\n" +
                    "  `l` largeint NULL COMMENT \"\"\n" +
                    ") ENGINE=OLAP\n" +
                    "DUPLICATE KEY(`k`)\n" +
                    "DISTRIBUTED BY HASH(`k`) BUCKETS 1\n" +
                    "PROPERTIES (\"replication_num\" = \"1\");");
        } finally {
            connectContext.getSessionVariable().setSqlDialect("spark");
        }
        try {
            for (String sql : new String[] {"select ceil(l) from tlargeint", "select ceiling(l) from tlargeint",
                    "select floor(l) from tlargeint"}) {
                Expr result = output(sql);
                String text = AstToStringBuilder.toString(result);
                Assertions.assertEquals(IntegerType.LARGEINT, result.getType(), sql);
                Assertions.assertFalse(containsDouble(result), sql + " goes through DOUBLE: " + text);
                Assertions.assertFalse(containsFunction(result, "ceil"), sql + " keeps ceil: " + text);
                Assertions.assertFalse(containsFunction(result, "floor"), sql + " keeps floor: " + text);
            }
            assertPlanNotContains("select ceil(l) from tlargeint", "ceil(", "DOUBLE");
        } finally {
            starRocksAssert.dropTable("tlargeint");
        }
    }
}
