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

import com.starrocks.connector.parser.spark.function.SparkFunctionCatalog;
import com.starrocks.server.GlobalStateMgr;
import com.starrocks.sql.analyzer.Analyzer;
import com.starrocks.sql.ast.CreateViewStmt;
import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.parser.SqlParser;
import com.starrocks.sql.ast.expression.AnalyticExpr;
import com.starrocks.sql.ast.expression.BinaryPredicate;
import com.starrocks.sql.ast.expression.CastExpr;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.IntLiteral;
import com.starrocks.sql.ast.expression.SlotRef;
import com.starrocks.type.BooleanType;
import com.starrocks.type.DateType;
import com.starrocks.type.FloatType;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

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
        // offset 0 is the current row: lag(x, 0, d) is x, and the old form was rejected by the analyzer
        Assertions.assertTrue(output("select lag(v1, 0, v2) from t0") instanceof SlotRef);
        Assertions.assertEquals("v1", ((SlotRef) output("select lag(v1, 0, v2) from t0")).getColumnName());
        Assertions.assertTrue(output("select lead(v1, 0, v2) from t0") instanceof SlotRef);
        assertPlanNotContains("select lag(v1, 0, v2) from t0", "LAG");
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
    public void testCastInAnsiModeSelectsTheStrictVariant() throws Exception {
        connectContext.getSessionVariable().setSparkAnsiEnabled(true);
        try {
            // ANSI mode only accepts the strict integer form and raises on malformed or out-of-range input
            assertPlanContains("select cast(ta as int) from tall", "spark_string_to_int_ansi");
            assertPlanContains("select cast(ta as bigint) from tall", "spark_string_to_bigint_ansi");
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
        // ceil(DECIMAL) keeps the DECIMAL variant, and an integer argument has no NaN: both keep the Spark rule
        assertPlanContains("select ceil(tj) from tall", "spark_ceil");
        assertPlanContains("select ceil(v1) from t0", "ceil");
        assertPlanNotContains("select ceil(v1) from t0", "spark_");
        // the one argument log is ln, and ln/log10 already propagate NaN/Infinity like Spark
        assertPlanNotContains("select ln(v1) from t0", "spark_");
        assertPlanNotContains("select log(v1) from t0", "spark_");
        assertPlanNotContains("select log10(v1) from t0", "spark_");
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
}
