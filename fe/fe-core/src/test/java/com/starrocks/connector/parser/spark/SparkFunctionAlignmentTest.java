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
import com.starrocks.sql.analyzer.AstToStringBuilder;
import com.starrocks.sql.ast.CreateViewStmt;
import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.ast.expression.AnalyticExpr;
import com.starrocks.sql.ast.expression.BinaryPredicate;
import com.starrocks.sql.ast.expression.CastExpr;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.IntLiteral;
import com.starrocks.sql.ast.expression.IsNullPredicate;
import com.starrocks.sql.ast.expression.NullLiteral;
import com.starrocks.sql.ast.expression.SlotRef;
import com.starrocks.sql.ast.expression.StringLiteral;
import com.starrocks.sql.parser.SqlParser;
import com.starrocks.type.BooleanType;
import com.starrocks.type.DateType;
import com.starrocks.type.FloatType;
import com.starrocks.type.IntegerType;
import com.starrocks.type.TypeFactory;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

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
    public void testPmodIsRebuiltFromTheModOperator() throws Exception {
        // StarRocks pmod follows the sign of the divisor (MySQL); Spark keeps a negative remainder positive.
        // The rewrite leaves no pmod call, only the MOD operator and the conditional adjustment.
        assertPlanNotContains("select pmod(v1, v2) as r from t0", "pmod");
        assertPlanContains("select pmod(v1, v2) as r from t0", "if(");
        // the rewritten name stays unqualified, so a view definition that embeds it can be re-parsed
        Expr rebuilt = output("select pmod(v1, v2) from t0");
        Assertions.assertEquals("if", ((FunctionCallExpr) rebuilt).getFunctionName());
        Assertions.assertNull(((FunctionCallExpr) rebuilt).getDbName());
        // A NULL argument becomes NULL in both engines
        Assertions.assertEquals(IntegerType.INT, output("select pmod(null, 3) from t0").getType());
        Assertions.assertEquals(IntegerType.BIGINT, output("select pmod(v1, null) from t0").getType());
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

    @Test
    public void testPmodDecimalResultTypesMatchSpark() {
        // measured against Spark 3.5.2: Pmod.resultDecimalType, the Remainder rule
        Assertions.assertEquals(TypeFactory.createDecimalV3NarrowestType(3, 1),
                output("select pmod(cast(5.5 as decimal(3,1)), cast(2.0 as decimal(3,1))) from t0").getType());
        Assertions.assertEquals(TypeFactory.createDecimalV3NarrowestType(5, 2),
                output("select pmod(cast(12.34 as decimal(5,2)), cast(-3.1 as decimal(4,1))) from t0").getType());
        Assertions.assertEquals(TypeFactory.createDecimalV3NarrowestType(9, 3),
                output("select pmod(tj, tj) from tall").getType());
        // a non-decimal argument is promoted with DecimalPrecision: a literal uses the digits of its value
        // (an integer literal is a Decimal(1, 0) for 2 and 3, also when it is negative), and an integral
        // expression uses the decimal of its type
        Assertions.assertEquals(TypeFactory.createDecimalV3NarrowestType(2, 1),
                output("select pmod(cast(5.5 as decimal(3,1)), 2) from t0").getType());
        Assertions.assertEquals(TypeFactory.createDecimalV3NarrowestType(2, 1),
                output("select pmod(cast(5.5 as decimal(3,1)), -2) from t0").getType());
        Assertions.assertEquals(TypeFactory.createDecimalV3NarrowestType(3, 1),
                output("select pmod(cast(5.5 as decimal(3,1)), 2 * 3) from t0").getType());
        Assertions.assertEquals(TypeFactory.createDecimalV3NarrowestType(4, 3),
                output("select pmod(tj, 3) from tall").getType());
        Assertions.assertEquals(TypeFactory.createDecimalV3NarrowestType(6, 3),
                output("select pmod(tj, cast(2 as tinyint)) from tall").getType());
        Assertions.assertEquals(TypeFactory.createDecimalV3NarrowestType(8, 3),
                output("select pmod(tj, tb) from tall").getType());
        Assertions.assertEquals(TypeFactory.createDecimalV3NarrowestType(9, 3),
                output("select pmod(tj, tc) from tall").getType());
        Assertions.assertEquals(TypeFactory.createDecimalV3NarrowestType(9, 3),
                output("select pmod(tj, td) from tall").getType());
        // a NULL argument takes the type of the other argument
        Assertions.assertEquals(TypeFactory.createDecimalV3NarrowestType(3, 1),
                output("select pmod(cast(5.5 as decimal(3,1)), cast(null as decimal(3,1))) from t0").getType());
        Assertions.assertEquals(TypeFactory.createDecimalV3NarrowestType(9, 3),
                output("select pmod(null, tj) from tall").getType());
        // a FLOAT or DOUBLE next to a DECIMAL turns the decimal into a DOUBLE
        Assertions.assertEquals(FloatType.DOUBLE, output("select pmod(tj, te) from tall").getType());
        Assertions.assertEquals(FloatType.DOUBLE, output("select pmod(tj, tf) from tall").getType());
    }

    @Test
    public void testPmodDecimalIsRebuiltFromTheModOperator() throws Exception {
        assertPlanNotContains("select pmod(tj, cast(-3.0 as decimal(9,3))) as r from tall", "pmod");
        assertPlanContains("select pmod(tj, cast(-3.0 as decimal(9,3))) as r from tall", "if(");
        Expr rebuilt = output("select pmod(tj, cast(-3.0 as decimal(9,3))) from tall");
        Assertions.assertEquals("if", ((FunctionCallExpr) rebuilt).getFunctionName());
        Assertions.assertNull(((FunctionCallExpr) rebuilt).getDbName());
        // LARGEINT has no Spark type and keeps the native function, like the two NULL arguments
        Expr largeint = output("select pmod(tj, cast(5 as largeint)) from tall");
        Assertions.assertTrue(largeint instanceof FunctionCallExpr, largeint.getClass().getSimpleName());
        Assertions.assertEquals("pmod", ((FunctionCallExpr) largeint).getFunctionName());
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
        Assertions.assertEquals("if", ((FunctionCallExpr) rebuilt).getFunctionName());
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

    @Test
    public void testConcatWsNullArrayIsEmptyAndNullSeparatorWins() throws Exception {
        // Spark: a NULL array contributes nothing and a NULL element is skipped; a NULL separator is NULL even
        // when every argument is NULL too. array_join returns NULL for a NULL array and one separator slot for
        // an empty or all-NULL array, so each array argument is guarded; a constant case is folded by the
        // optimizer, so its structure is checked on the analyzed expression only.
        Expr constantNullArray = output("select concat_ws(',', cast(null as array<string>)) from t0");
        Assertions.assertEquals("if", ((FunctionCallExpr) constantNullArray).getFunctionName());
        Assertions.assertTrue(constantNullArray.getType().isStringType());
        assertPlanContains("select concat_ws(',', c1) from test_array", "if(", "array_join");
        assertPlanContains("select concat_ws(ta, array(1, 2, 3)) from tall", "if(", "array_join");
        // an ordinary non-NULL array still runs through array_join
        assertPlanContains("select concat_ws('-', array(ta, ta)) from tall", "array_join");
        Expr rebuilt = output("select concat_ws('-', c1) from test_array");
        Assertions.assertEquals("if", ((FunctionCallExpr) rebuilt).getFunctionName());
        Assertions.assertNull(((FunctionCallExpr) rebuilt).getDbName());
    }

    @Test
    public void testConcatWsSeveralArraysAndScalars() throws Exception {
        // Spark flattens every array argument and every non-NULL scalar argument into one list with the
        // separator in between; each array is guarded on its own so an empty or all-NULL array adds nothing
        assertPlanContains("select concat_ws('-', c1, array('a', 'b'), 'x', c2) from test_array",
                "if(", "array_join", "array_remove", "array_length", "concat_ws");
        assertPlanContains("select concat_ws('-', c1, c2) from test_array", "array_join");
        Expr nullSeparator = output("select concat_ws(cast(null as string), c1, 'x') from test_array");
        Assertions.assertEquals("if", ((FunctionCallExpr) nullSeparator).getFunctionName());
        // the whole call keeps a string result and a view-safe name
        Assertions.assertTrue(output("select concat_ws('-', c1, c2) from test_array").getType().isStringType());
        Expr rebuilt = output("select concat_ws('-', c1, 'x', c2) from test_array");
        Assertions.assertEquals("if", ((FunctionCallExpr) rebuilt).getFunctionName());
        Assertions.assertNull(((FunctionCallExpr) rebuilt).getDbName());
    }

    @Test
    public void testConcatWsAllNullArgumentsReturnEmptyString() throws Exception {
        // Spark returns the empty string, not NULL, when no element is left after a non-NULL separator: a NULL
        // scalar column, an empty or NULL array, or no argument after the separator at all. The native
        // concat_ws returns NULL at runtime in that case (a literal NULL is folded before the function runs),
        // so the rewrite wraps it in coalesce(..., '').
        Expr scalar = output("select concat_ws('-', ta) from tall");
        Assertions.assertEquals("if", ((FunctionCallExpr) scalar).getFunctionName());
        Assertions.assertTrue(scalar.getType().isStringType());
        FunctionCallExpr coalesced = (FunctionCallExpr) scalar.getChild(2);
        Assertions.assertEquals("coalesce", coalesced.getFunctionName());
        assertPlanContains("select concat_ws('-', ta, tb) from tall", "coalesce");

        // only the separator: the native function has no such form, while Spark returns the empty string
        Expr onlySeparator = output("select concat_ws(',') from t0");
        Assertions.assertEquals("if", ((FunctionCallExpr) onlySeparator).getFunctionName());
        Assertions.assertTrue(onlySeparator.getType().isStringType());
        Assertions.assertTrue(onlySeparator.getChild(0) instanceof IsNullPredicate);
        Assertions.assertEquals("", ((StringLiteral) onlySeparator.getChild(2)).getValue());

        // the separator is still tested first, so a NULL separator wins even when every argument is NULL
        Expr nullSeparator =
                output("select concat_ws(cast(null as string), ta, cast(null as array<string>)) from tall");
        Assertions.assertEquals("if", ((FunctionCallExpr) nullSeparator).getFunctionName());
        Assertions.assertTrue(nullSeparator.getChild(0) instanceof IsNullPredicate);
        Assertions.assertTrue(nullSeparator.getChild(1) instanceof NullLiteral);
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
    public void testCastOfANonStringColumnKeepsPredicatePushdownAndPruning() throws Exception {
        // The cast marker becomes an identity coalesce(source) for a non string source: the analyzer rewrites in
        // place, so the rewritten node has to stay a function call. The wrapper must not keep the predicate above
        // the scan or defeat range partition pruning: a single argument coalesce is simplified away before the
        // partition predicate is evaluated.
        Expr analyzed = output("select cast(td as int) from tall");
        Assertions.assertTrue(analyzed instanceof CastExpr);
        Assertions.assertTrue(analyzed.getChild(0) instanceof FunctionCallExpr, AstToStringBuilder.toString(analyzed));
        Assertions.assertEquals("coalesce", ((FunctionCallExpr) analyzed.getChild(0)).getFunctionName());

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
            // the predicate reaches the scan and only the partitions it can match are read
            assertPlanContains("select * from tpart where cast(p as int) = 5", "PREDICATES: CAST(",
                    "partitions=1/2");
            assertPlanContains("select * from tpart where cast(p as tinyint) = -5", "partitions=1/2");
            // a value outside every range prunes every partition; the planner keeps the scan with zero partitions
            // rather than replacing it with an empty set, which is equally pruned
            assertPlanContains("select * from tpart where cast(p as int) = 150", "partitions=0/2", "tabletRatio=0/0");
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
}
