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

import com.starrocks.server.GlobalStateMgr;
import com.starrocks.sql.analyzer.Analyzer;
import com.starrocks.sql.ast.CreateViewStmt;
import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.expression.BinaryPredicate;
import com.starrocks.sql.ast.expression.BinaryType;
import com.starrocks.sql.ast.expression.BoolLiteral;
import com.starrocks.sql.ast.expression.CaseExpr;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.InPredicate;
import com.starrocks.sql.ast.expression.IntLiteral;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

/**
 * Batch 33 (audit-b33-fix2.md), two more classes of wrong results without an error: GROUP BY GROUPING SETS of empty
 * sets without an aggregate function (P31-105 to P31-108) and the comparison of ARRAY and STRUCT values with NULL
 * elements (P31-109 to P31-112). Expected behaviour from the sources of Spark 3.5.2 (Analyzer.scala, predicates.scala,
 * CodeGenerator.scala) and 4.2.0 (GroupingAnalyticsTransformer.scala) and grouping_set.sql.out of 4.2.0; the values are
 * checked on the cluster by test_spark_b33_fix2 and, for the comparison functions, by spark_complex_comparison_test.
 */
public class SparkB33Fix2Test extends SparkTestBase {
    private static final String[] VERSIONS = {"3.5", "4.2"};
    private static final String NOT_GROUPED = "must be an aggregate expression or appear in GROUP BY clause";
    private static final String COMPARE = "spark_complex_compare";
    private static final String KEY = "spark_complex_key";

    private String savedVersion;
    private String savedAnsi;
    private boolean savedDowngrade;

    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
    }

    @BeforeEach
    public void save() {
        savedVersion = connectContext.getSessionVariable().getSparkVersion();
        savedAnsi = connectContext.getSessionVariable().getSparkAnsiEnabledRaw();
        savedDowngrade = connectContext.getSessionVariable().isEnableDialectDowngrade();
        // what the Spark parser rejects must not be handed to the StarRocks parser
        connectContext.getSessionVariable().setEnableDialectDowngrade(false);
    }

    @AfterEach
    public void restore() {
        connectContext.getSessionVariable().setSqlDialect("spark");
        connectContext.getSessionVariable().setSparkVersion(savedVersion);
        connectContext.getSessionVariable().setSparkAnsiEnabledRaw(savedAnsi);
        connectContext.getSessionVariable().setEnableDialectDowngrade(savedDowngrade);
    }

    /** 3.5 without ANSI and 4.2 with it, the two defaults. */
    private static void version(String version) {
        connectContext.getSessionVariable().setSparkVersion(version);
        connectContext.getSessionVariable().setSparkAnsiEnabled(version.equals("4.2"));
    }

    private static SelectRelation select(String sql) {
        return (SelectRelation) ((QueryStatement) analyzeSuccess(sql)).getQueryRelation();
    }

    private static Expr output(String sql) {
        return select(sql).getOutputExpression().get(0);
    }

    private static void assertContains(String text, String... parts) {
        for (String part : parts) {
            Assertions.assertTrue(text.contains(part), part + " missing in\n" + text);
        }
    }

    private static void assertNotContains(String text, String... parts) {
        for (String part : parts) {
            Assertions.assertFalse(text.contains(part), part + " found in\n" + text);
        }
    }

    private static void createSparkView(String name, String query) throws Exception {
        CreateViewStmt createView = (CreateViewStmt) parseOne("CREATE VIEW " + name + " AS " + query);
        Analyzer.analyze(createView, connectContext);
        GlobalStateMgr.getCurrentState().getLocalMetastore().createView(createView);
    }

    /** The plan of a statement of the default dialect: a Spark view is read back from its Spark text there. */
    private static String nativePlan(String sql) throws Exception {
        connectContext.getSessionVariable().setSqlDialect("StarRocks");
        try {
            return getFragmentPlan(sql);
        } finally {
            connectContext.getSessionVariable().setSqlDialect("spark");
        }
    }

    // ------------------------------------------------ P31-105 empty grouping sets -------------------------------

    @Test
    public void emptyGroupingSetsAreAnAggregateWithoutAnAggregateFunction() throws Exception {
        String[] single = {
                "select 1 as one from t0 group by grouping sets (())",
                "select 1 as one from t0 where v1 = 1 group by grouping sets (())",
                "select grouping_id() as g from t0 group by grouping sets (())",
                "select distinct 1 as one from t0 group by grouping sets (())",
                "select count(*) over () as w from t0 group by grouping sets (())",
                "select 1 as one from t0 group by grouping sets (()) having 1 < 2",
                "select 1 as one from t0 group by grouping sets (()) order by one limit 1",
                "select one from (select 1 as one from t0 group by grouping sets (())) t"};
        for (String sql : single) {
            // 3.5.2 groups by the grouping id, 4.2.0 plans a global aggregate, which has a row for an empty input
            version("3.5");
            assertContains(getFragmentPlan(sql), "AGGREGATE", "REPEAT");
            version("4.2");
            String plan = getFragmentPlan(sql);
            assertContains(plan, "AGGREGATE");
            assertNotContains(plan, "REPEAT");
        }
        for (String version : VERSIONS) {
            version(version);
            for (String sql : new String[] {
                    // one row for each set, in both versions a grouping set
                    "select 1 as one from t0 group by grouping sets ((), ())",
                    "select 1 as one from t0 group by grouping sets ((), ()) having 1 < 2",
                    // the Hive form groups by the grouping id in 4.2.0 as well
                    "select 1 as one from t0 group by v1 grouping sets (())"}) {
                assertContains(getFragmentPlan(sql), "AGGREGATE", "REPEAT");
            }
        }
    }

    @Test
    public void emptyGroupingSetsRejectAColumnOutsideAnAggregate() {
        for (Map.Entry<String, String> entry : Map.of("3.5", "[MISSING_AGGREGATION]", "4.2", "[MISSING_GROUP_BY]")
                .entrySet()) {
            version(entry.getKey());
            for (String sql : new String[] {
                    "select v1 from t0 group by grouping sets (())",
                    "select v1 + 1 as a from t0 group by grouping sets ((), ())",
                    "select v1 from t0 group by grouping sets (()) having 1 < 2"}) {
                analyzeFail(sql, entry.getValue());
            }
            // the columns of a star are rejected by the check of every aggregate, without the error class
            analyzeFail("select * from t0 group by grouping sets (())", "must appear in the GROUP BY clause");
            analyzeFail("select 1 as one from t0 group by grouping sets (()) having v1 > 1", NOT_GROUPED);
            analyzeFail("select 1 as one from t0 group by grouping sets (()) order by v1", NOT_GROUPED);
            // a column that no set contains: an error instead of the rows of the input, a documented difference
            analyzeFail("select v1 from t0 group by v1 grouping sets (())", NOT_GROUPED);
        }
    }

    @Test
    public void emptyGroupingSetsOfOneRowNeedNoDistinct() {
        for (String version : VERSIONS) {
            version(version);
            // DISTINCT of the equal rows of two empty sets is the row of one
            SelectRelation relation = select("select distinct 1 as one from t0 group by grouping sets ((), ())");
            Assertions.assertFalse(relation.isDistinct());
            Assertions.assertEquals(1, relation.getGroupByClause().getGroupingSetList().size());
            analyzeFail("select distinct count(*) over () as w from t0 group by grouping sets ((), ())",
                    "SELECT DISTINCT of a window function with GROUPING SETS ((), ())");
            analyzeFail("select explode(array(1, 2)) as e from t0 group by grouping sets (())",
                    "GROUPING SETS (()) together with a generator in the SELECT list");
        }
    }

    @Test
    public void groupingSetsWithAKeyOrAnAggregateAreKept() {
        for (String version : VERSIONS) {
            version(version);
            for (String sql : new String[] {
                    "select count(*) as c from t0 group by grouping sets (())",
                    "select sum(v1) as s from t0 group by grouping sets ((), ())",
                    "select v1 from t0 group by grouping sets ((v1), ())",
                    "select 1 as one from t0 group by rollup(v1)",
                    "select 1 as one from t0 group by v1"}) {
                Assertions.assertNull(((SelectRelation) ((QueryStatement) parseOne(sql)).getQueryRelation())
                        .getHavingClause(), sql);
                analyzeSuccess(sql);
            }
        }
    }

    @Test
    public void emptyGroupingSetsOfAViewAndOfTheDefaultDialect() throws Exception {
        version("4.2");
        createSparkView("vb33_empty_sets", "select 1 as one from t0 group by grouping sets (())");
        assertContains(nativePlan("select * from vb33_empty_sets"), "AGGREGATE");
        connectContext.getSessionVariable().setSqlDialect("StarRocks");
        Assertions.assertFalse(select("select 1 as one from t0 group by grouping sets (())").hasAggregation());
    }

    /** P31-106: the global aggregate of 4.2.0 has one row, whatever the outer row. */
    @Test
    public void existsOfOneEmptyGroupingSetIsTrue() {
        version("4.2");
        Assertions.assertEquals(Boolean.TRUE, existsConstant("exists", "grouping sets (())"));
        Assertions.assertEquals(Boolean.FALSE, existsConstant("not exists", "grouping sets (())"));
        // a condition of the user may drop the row
        Assertions.assertNull(existsConstant("exists", "grouping sets (()) having 1 > 2"));
        Assertions.assertNull(existsConstant("exists", "grouping sets (()) limit 0"));
        // no row for an empty input
        Assertions.assertNull(existsConstant("exists", "grouping sets ((), ())"));
        version("3.5");
        Assertions.assertNull(existsConstant("exists", "grouping sets (())"));
    }

    private static Boolean existsConstant(String exists, String groupBy) {
        Expr where = select("select v1 from t0 where " + exists + " (select 1 from t1 where v4 > 5 group by " + groupBy
                + ")").getPredicate();
        return where instanceof BoolLiteral ? ((BoolLiteral) where).getValue() : null;
    }

    /** P31-107: the HAVING condition next to the added one still reads the field of a select list alias. */
    @Test
    public void havingReadsAFieldOfAnAlias() throws Exception {
        for (String version : VERSIONS) {
            version(version);
            for (String groupBy : new String[] {"", "group by grouping sets (()) ", "group by grouping sets ((), ()) "}) {
                assertContains(getFragmentPlan("select named_struct('f', 1) as s from t0 " + groupBy + "having s.f = 1"),
                        "AGGREGATE");
            }
        }
    }

    /** P31-108: the argument of a lambda function is no column of the input. */
    @Test
    public void lambdaArgumentsAreNoColumnsOfTheInput() {
        for (String version : VERSIONS) {
            version(version);
            analyzeSuccess("select transform(array(1, 2), x -> x + 1) as a from t0 group by grouping sets (())");
            analyzeFail("select transform(array(1, 2), x -> x + v1) as a from t0 group by grouping sets (())",
                    NOT_GROUPED);
        }
    }

    // ------------------------------------------------ P31-109 comparison of ARRAY and STRUCT ---------------------

    /** {@code spark_complex_compare(a, b) op 0}. */
    private static void assertCompared(Expr expr, BinaryType op) {
        Assertions.assertTrue(expr instanceof BinaryPredicate, String.valueOf(expr));
        BinaryPredicate comparison = (BinaryPredicate) expr;
        Assertions.assertEquals(op, comparison.getOp());
        Assertions.assertEquals(COMPARE, ((FunctionCallExpr) comparison.getChild(0)).getFunctionName());
        Assertions.assertEquals(0, ((IntLiteral) comparison.getChild(1)).getValue());
        // both values have the type of the comparison
        List<Expr> values = comparison.getChild(0).getChildren();
        Assertions.assertTrue(values.get(0).getType().matchesType(values.get(1).getType()), String.valueOf(values));
    }

    private static int calls(Expr expr, String function) {
        int count = expr instanceof FunctionCallExpr call && function.equals(call.getFunctionName()) ? 1 : 0;
        for (Expr child : expr.getChildren()) {
            count += calls(child, function);
        }
        return count;
    }

    @Test
    public void nullElementsAreCompared() {
        Map<String, BinaryType> operators = Map.of("=", BinaryType.EQ, "<>", BinaryType.NE, "<", BinaryType.LT,
                "<=", BinaryType.LE, ">", BinaryType.GT, ">=", BinaryType.GE);
        for (String version : VERSIONS) {
            version(version);
            operators.forEach((text, op) -> {
                assertCompared(output("select c2 " + text + " array(1, null) from test_array"), op);
                assertCompared(output("select array(1, null) " + text + " array(1, null)"), op);
                assertCompared(output("select array(c2) " + text + " array(array(c0)) from test_array"), op);
                // two columns of one relation are no join key
                assertCompared(output("select t.c2 " + text + " array(t.c0) from test_array t"), op);
            });
            for (String text : new String[] {"=", "<>"}) {
                assertCompared(output("select named_struct('a', c0, 'b', c1) " + text
                        + " named_struct('a', 1, 'b', array('x')) from test_array"), operators.get(text));
            }
            // the elements get a common type first
            assertCompared(output("select c2 = array(1.5D) from test_array"), BinaryType.EQ);
            assertCompared(output("select c2 = array() from test_array"), BinaryType.EQ);
            assertCompared(output("select c2 = array(null) from test_array"), BinaryType.EQ);
            // inside another expression and a lambda function
            Assertions.assertEquals(1, calls(output("select if(c2 = array(1, null), 1, 2) from test_array"), COMPARE));
            Assertions.assertEquals(1,
                    calls(output("select filter(array(c2), x -> x = array(1, null)) from test_array"), COMPARE));
            // the key of a GROUP BY is the expression of the select list
            analyzeSuccess("select c2 = array(1), count(*) from test_array group by c2 = array(1)");
        }
    }

    @Test
    public void nullSafeEqualityAndOtherTypesKeepTheNativePredicate() throws Exception {
        for (String version : VERSIONS) {
            version(version);
            for (String sql : new String[] {
                    // <=> compares NULL elements like Spark
                    "select c2 <=> array(1, null) from test_array",
                    "select a.c0 from test_array a join test_array b on a.c2 <=> b.c2",
                    // a whole NULL
                    "select c2 = null from test_array",
                    "select c2 is null from test_array",
                    // scalar elements and columns
                    "select c2[0] = 1, size(c2) > 1, c0 in (1, 2) from test_array",
                    "select v1 from t0 join t1 on v1 = v4 where v2 > v5",
                    "select ta = 'x', tj = 1, ti > date'2024-01-01' from tall",
                    // IN and EXISTS subqueries match NULL elements already
                    "select c0 from test_array where c2 in (select c2 from test_array)",
                    // Spark cannot compare a map
                    "select c1 = c1 from test_map"}) {
                assertNotContains(getFragmentPlan(sql), COMPARE, KEY);
            }
        }
        // the error of the range comparison of two structs is unchanged
        analyzeFail("select named_struct('a', 1) < named_struct('a', 2)", "does not support binary predicate operation");
    }

    /** The equality of two relations is one expression on each side: a hash join, not a nested loop join. */
    @Test
    public void joinKeysStayHashJoinKeys() throws Exception {
        for (String version : VERSIONS) {
            version(version);
            for (String sql : new String[] {
                    "select a.c0 from test_array a join test_array b on a.c2 = b.c2",
                    "select test_array.c0 from test_array join test_array b on test_array.c2 = b.c2",
                    "select a.c0 from test_array a, test_array b where a.c1 = b.c1 and a.c0 > b.c0",
                    "select a.c0 from test_array a left join test_array b on a.c2 = b.c2",
                    "select a.c0 from test_array a full outer join test_array b on a.c2 = b.c2",
                    "select a.c0 from test_array a left anti join test_array b on a.c2 = b.c2",
                    "select a.c0 from test_array a join tall b on a.c1 = array(b.ta)",
                    "select a.c0 from test_array a join test_array b "
                            + "on filter(a.c2, x -> x > 1) = filter(b.c2, x -> x > 1)",
                    "select a.c0 from test_array a join tall b "
                            + "on named_struct('x', a.c0, 'y', a.c1) = named_struct('x', b.tc, 'y', array(b.ta))"}) {
                String plan = getFragmentPlan(sql);
                assertContains(plan, "HASH JOIN", "equal join conjunct", KEY + "(");
                assertNotContains(plan, "NESTLOOP", COMPARE);
            }
            // a correlated subquery is decorrelated on the key
            for (String sql : new String[] {
                    "select c0 from test_array a where exists (select 1 from test_array b where b.c2 = a.c2)",
                    "select c0, (select max(b.c0) from test_array b where b.c2 = a.c2) from test_array a"}) {
                String plan = getFragmentPlan(sql);
                assertContains(plan, KEY + "(");
                assertNotContains(plan, "NESTLOOP", COMPARE);
            }
            // where the equality is no join key it has the same value
            Assertions.assertEquals(2, calls(
                    output("select a.c2 = b.c2 from test_array a cross join test_array b"), KEY));
            // -0.0 and 0.0 in an element: the native <=> hashes their bytes
            String nullSafe = getFragmentPlan("select a.c0 from test_array a join tall b "
                    + "on cast(a.c2 as array<double>) <=> array(b.tf)");
            assertContains(nullSafe, "equal join conjunct", "<=>", KEY + "(");
        }
    }

    /** P31-110: IN compares with the same equality. */
    @Test
    public void inListsFindAValueWithNullElements() {
        for (String version : VERSIONS) {
            version(version);
            Expr in = output("select c2 in (array(1, null), array(2), null) from test_array");
            Assertions.assertEquals(2, calls(in, COMPARE));
            Assertions.assertFalse(in.contains(InPredicate.class));
            Expr notIn = output("select c2 not in (array(1, null)) from test_array");
            Assertions.assertEquals(1, calls(notIn, COMPARE));
            Assertions.assertEquals(2, calls(output("select named_struct('a', c0) in (named_struct('a', 1), "
                    + "named_struct('a', cast(null as int))) from test_array"), COMPARE));
            // a value that is not the same twice, and a list of scalars
            Assertions.assertTrue(output("select array(rand()) in (array(0.5D), array(1.0D)) from test_array")
                    instanceof InPredicate);
            Assertions.assertTrue(output("select c0 in (1, 2) from test_array") instanceof InPredicate);
        }
    }

    /** P31-111: CASE x WHEN; nullif goes through the comparison. */
    @Test
    public void simpleCaseAndNullifFindAValueWithNullElements() {
        for (String version : VERSIONS) {
            version(version);
            CaseExpr searched = (CaseExpr) output(
                    "select case c2 when array(1, null) then 'x' when array(2) then 'y' else 'z' end from test_array");
            Assertions.assertFalse(searched.hasCaseExpr());
            Assertions.assertEquals(2, calls(searched, COMPARE));
            Assertions.assertEquals(1, calls(output("select nullif(c2, array(1, null)) from test_array"), COMPARE));
            Assertions.assertTrue(
                    ((CaseExpr) output("select case c0 when 1 then 'x' end from test_array")).hasCaseExpr());
        }
    }

    /** P31-115: the analyzer removes the NOT of a WHERE or HAVING condition; what is left is still a Spark predicate. */
    @Test
    public void negatedPredicatesKeepTheSparkComparison() throws Exception {
        String[][] same = {
                {"select c0 from test_array where not (c2 <> array(1, null))",
                        "select c0 from test_array where c2 = array(1, null)"},
                {"select c0 from test_array where not (c2 < array(1, null))",
                        "select c0 from test_array where c2 >= array(1, null)"},
                {"select c0 from test_array where not (c2 not in (array(1, null), array(2)))",
                        "select c0 from test_array where c2 in (array(1, null), array(2))"},
                {"select c0 from test_array group by c0, c2 having not (c2 <> array(1, null))",
                        "select c0 from test_array group by c0, c2 having c2 = array(1, null)"},
                {"select tc from tall where not (tf <> double('NaN'))", "select tc from tall where tf = double('NaN')"},
                {"select tc from tall where !(tf != double('NaN') or tc > 5)",
                        "select tc from tall where tf = double('NaN') and tc <= 5"},
                {"select tc from tall where not (tf not in (double('NaN'), 7.0D))",
                        "select tc from tall where tf in (double('NaN'), 7.0D)"},
                {"select tc from tall where not (tf > te)", "select tc from tall where tf <= te"},
                // the coercion of a comparison of a string and a number is Spark's as well
                {"select tc from tall where not (ta <> 1)", "select tc from tall where ta = 1"},
                {"select tc from tall where not (tc is not null)", "select tc from tall where tc is null"}};
        for (String version : VERSIONS) {
            version(version);
            for (String[] pair : same) {
                Assertions.assertEquals(getFragmentPlan(pair[1]), getFragmentPlan(pair[0]), pair[0]);
            }
        }
        assertNotContains(nativePlan("select c0 from test_array where not (c2 <> [1, null])"), COMPARE);
    }

    @Test
    public void comparisonsOfAViewAndOfTheDefaultDialect() throws Exception {
        createSparkView("vb33_compare", "select c0, c2 = array(1, null) as e, c2 in (array(1, null)) as i from test_array");
        assertContains(nativePlan("select * from vb33_compare"), COMPARE + "(");
        createSparkView("vb33_join", "select a.c0 from test_array a join test_array b on a.c2 = b.c2");
        assertContains(nativePlan("select * from vb33_join"), "equal join conjunct", KEY + "(");
        for (String sql : new String[] {
                "select c2 = [1, null], c2 < [1], c2 in ([1, null], [2]) from test_array",
                "select case c2 when [1, null] then 1 end from test_array",
                "select a.c0 from test_array a join test_array b on a.c2 = b.c2"}) {
            assertNotContains(nativePlan(sql), COMPARE, KEY);
        }
    }
}
