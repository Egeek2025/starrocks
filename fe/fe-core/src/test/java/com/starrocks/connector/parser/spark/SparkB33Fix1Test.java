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
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.ExprToSql;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

/**
 * Batch 33 (audit-b33-fix1.md), four statements that gave a wrong result without an error: the grouping columns of
 * PIVOT (P31-101), HAVING without GROUP BY (P31-102), a star among the arguments of a function (P31-103) and an alias
 * with the name of a generator column (P31-104). Expected behaviour from the golden files of Spark 4.2.0 (pivot.sql:10,
 * postgreSQL/select_having.sql:17-19, selectExcept.sql:27-38, generators-resolution-edge-cases.sql:44-48) and the
 * sources of 3.5.2 and 4.2.0; the values are checked on the cluster by test_spark_b33_fix1.
 */
public class SparkB33Fix1Test extends SparkTestBase {
    private static final String[] VERSIONS = {"3.5", "4.2"};
    private static final String NOT_GROUPED = "must be an aggregate expression or appear in GROUP BY clause";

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

    private static List<String> names(String sql) {
        return ((QueryStatement) analyzeSuccess(sql)).getQueryRelation().getColumnOutputNames();
    }

    private static Expr output(String sql, int index) {
        return select(sql).getOutputExpression().get(index);
    }

    private static String outputSql(String sql, int index) {
        return ExprToSql.toSql(output(sql, index));
    }

    private static void assertContains(String text, String part) {
        Assertions.assertTrue(text.contains(part), part + " missing in\n" + text);
    }

    private static void assertNotContains(String text, String part) {
        Assertions.assertFalse(text.contains(part), part + " found in\n" + text);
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

    // ------------------------------------------------ P31-101 PIVOT ----------------------------------------------

    private static final String PIVOT_INPUT = "select * from (select ta, tb, tc, td from tall) ";

    @Test
    public void pivotDoesNotGroupByAColumnAnAggregateReads() {
        for (String version : VERSIONS) {
            version(version);
            for (String aggregate : new String[] {
                    "sum(tc * td)", "sum(TC * Td)", "sum(cast(tc as double) + td)",
                    "sum(case when tc > 1 then td else 0 end)", "max(abs(coalesce(tc, td)))", "count(distinct tc + td)",
                    "sum(tc) filter (where td > 1)", "max_by(tc + 1, td + 1)"}) {
                Assertions.assertEquals(List.of("tb", "a"),
                        names(PIVOT_INPUT + "pivot (" + aggregate + " for ta in ('a'))"), aggregate);
            }
            // the columns of every aggregate
            Assertions.assertEquals(List.of("tb", "a_s", "a_m"),
                    names(PIVOT_INPUT + "pivot (sum(tc + 1) as s, max(td + 1) as m for ta in ('a'))"));
            // a qualified column, and a field of a struct, which counts as the whole column
            Assertions.assertEquals(List.of("tb", "a"), names("select * from (select ta, tb, tc, td from tall) as t "
                    + "pivot (sum(t.tc * t.td) for ta in ('a'))"));
            Assertions.assertEquals(List.of("tb", "a"), names("select * from (select ta, tb, "
                    + "named_struct('x', tc, 'y', td) as s from tall) pivot (sum(s.x + 1) for ta in ('a'))"));
            // more than one pivot column
            Assertions.assertEquals(List.of("p"),
                    names(PIVOT_INPUT + "pivot (sum(tc * td) for (ta, tb) in (('a', 1) as p))"));
        }
    }

    @Test
    public void pivotGroupsByTheOtherColumns() {
        for (String version : VERSIONS) {
            version(version);
            Assertions.assertEquals(List.of("tb", "td", "a"),
                    names(PIVOT_INPUT + "pivot (sum(tc) for ta in ('a'))"));
            // an aggregate that reads no column
            Assertions.assertEquals(List.of("tb", "tc", "td", "a"),
                    names(PIVOT_INPUT + "pivot (count(*) for ta in ('a'))"));
            // the argument of a lambda function is no column of the input: n stays, c0 and c2 are read
            Assertions.assertEquals(List.of("n", "k"), names("select * from (select c0, c2, 1 as n, 'k' as k "
                    + "from test_array) pivot (sum(size(filter(c2, n -> n > c0))) for k in ('k'))"));
            // of two columns with one name only the one that is read is left out
            Assertions.assertEquals(List.of("tb", "tg", "tc", "a"), names("select * from (select ta, tb, tc from tall) x "
                    + "join (select tg, tc from tall) y on x.tb = y.tg pivot (sum(x.tc + 1) for ta in ('a'))"));
        }
    }

    @Test
    public void pivotOfAViewAndOfTheDefaultDialect() throws Exception {
        String sql = "select * from (select ta, tb, tc, td from tall) t pivot (sum(tc * td) for ta in ('a'))";
        createSparkView("vb33_pivot", sql);
        String plan = nativePlan("select * from vb33_pivot");
        Assertions.assertTrue(plan.lines().filter(line -> line.contains("group by:"))
                .allMatch(line -> line.contains(": tb") && !line.contains(",")), plan);
        assertContains(plan, "group by:");
        // the default dialect goes by the direct arguments of the aggregates, as before
        connectContext.getSessionVariable().setSqlDialect("StarRocks");
        List<String> names = names(sql);
        Assertions.assertTrue(names.containsAll(List.of("tb", "tc", "td")), names.toString());
    }

    // ------------------------------------------------ P31-102 HAVING ---------------------------------------------

    private static void assertGlobalAggregate(String sql) {
        SelectRelation relation = select(sql);
        Assertions.assertTrue(relation.hasAggregation(), sql);
        Assertions.assertFalse(relation.getAggregate().isEmpty(), sql);
        Assertions.assertTrue(relation.getGroupBy().isEmpty(), sql);
    }

    @Test
    public void havingWithoutGroupByIsAGlobalAggregate() throws Exception {
        for (String version : VERSIONS) {
            version(version);
            for (String sql : new String[] {
                    "select 1 as one from t0 having 1 < 2",
                    "select 1 as one from t0 having 1 > 2",
                    "select 1 as one from t0 having true",
                    "select 1 as one from t0 having cast(null as boolean)",
                    "select 1 as one from t0 having not (1 > 2) or 1 is null",
                    "select 1 as one from t0 where v1 = 1 having 1 < 2",
                    "select 1 as one from t0 having one = 1",
                    "select 1 as one from t0 having 1 < 2 order by one limit 1",
                    "select 1 as one from t0 join t1 on v1 = v4 having 1 < 2",
                    // one row at most, so DISTINCT has nothing to do
                    "select distinct 1 as one from t0 having 1 < 2",
                    // the window runs over the one row
                    "select count(1) over () as w from t0 having 1 < 2",
                    "select 1 as one from t0 having (select count(*) from t1) >= 0",
                    "select 1 as one from t0 having 1 in (select v4 from t1)"}) {
                assertGlobalAggregate(sql);
            }
            assertPlanContains("select 1 as one from t0 having 1 < 2", "AGGREGATE");
            assertPlanContains("select v4 from t1 where v4 in (select 1 from t0 having 1 < 2)", "AGGREGATE");
        }
    }

    @Test
    public void havingWithoutGroupByRejectsAColumnOutsideAnAggregate() {
        for (String version : VERSIONS) {
            version(version);
            analyzeFail("select v1 from t0 having 1 < 2", NOT_GROUPED);
            analyzeFail("select 1 as one from t0 having v1 > 1", NOT_GROUPED);
            analyzeFail("select sum(v1) over () from t0 having 1 < 2", NOT_GROUPED);
            analyzeFail("select * from t0 having 1 < 2", "must appear in the GROUP BY clause");
            analyzeFail("select explode(c2) from test_array having 1 < 2",
                    "HAVING without GROUP BY together with a generator");
        }
    }

    @Test
    public void otherHavingClausesAreKept() {
        for (String version : VERSIONS) {
            version(version);
            for (String sql : new String[] {
                    "select count(*) as n from t0 having 1 < 2",
                    "select 1 as one from t0 having count(*) > 1",
                    "select v2 from t0 group by v2 having v2 > 1",
                    // one row to begin with
                    "select 1 as one having 1 < 2"}) {
                SelectRelation relation = (SelectRelation) ((QueryStatement) parseOne(sql)).getQueryRelation();
                Assertions.assertTrue(relation.getHavingClause() instanceof BinaryPredicate, sql);
                analyzeSuccess(sql);
            }
            Assertions.assertFalse(select("select 1 as one having 1 < 2").hasAggregation());
            // a condition that is no boolean stays an error
            analyzeFail("select 1 as one from t0 having 1", "HAVING clause must evaluate to a boolean");
        }
    }

    @Test
    public void havingOfAViewAndOfTheDefaultDialect() throws Exception {
        createSparkView("vb33_having", "select 1 as one from t0 having 1 < 2");
        assertContains(nativePlan("select * from vb33_having"), "AGGREGATE");
        connectContext.getSessionVariable().setSqlDialect("StarRocks");
        Assertions.assertFalse(select("select 1 as one from t0 having 1 < 2").hasAggregation());
        analyzeSuccess("select v1 from t0 having 1 < 2");
    }

    // ------------------------------------------------ P31-103 star arguments -------------------------------------

    @Test
    public void starArgumentStandsForTheColumns() {
        for (String version : VERSIONS) {
            version(version);
            for (String star : new String[] {"*", "t0.*"}) {
                String sql = "select array(" + star + ") from t0";
                Assertions.assertEquals(List.of("array(v1, v2, v3)"), names(sql));
                Assertions.assertEquals(3, output(sql, 0).getChildren().size());
            }
            Assertions.assertEquals(List.of("concat_ws(,, v1, v2, v3)", "coalesce(v1, v2, v3)", "greatest(v1, v2, v3)",
                            "size(array(v1, v2, v3))"),
                    names("select concat_ws(',', *), coalesce(*), greatest(*), size(array(*)) from t0"));
            for (int i = 0; i < 4; i++) {
                assertContains(outputSql("select concat_ws(',', *), coalesce(*), greatest(*), size(array(*)) from t0", i),
                        "v3");
            }
            // before and after other arguments, twice, and with an alias
            Assertions.assertEquals(5, output("select array(0, *, 9) as a from t0", 0).getChildren().size());
            Assertions.assertEquals(6, output("select array(*, *) from t0", 0).getChildren().size());
            Assertions.assertEquals(List.of("map(v1, v2)"), names("select map(*) from (select v1, v2 from t0) t"));
            analyzeFail("select map(*) from t0", "map expects an even number of arguments");
            // now(*) is now(v1, v2, v3)
            analyzeFail("select now(*) from t0", "[WRONG_NUM_ARGS.WITHOUT_SUGGESTION]");
        }
    }

    @Test
    public void starArgumentOfAJoin() {
        for (String version : VERSIONS) {
            version(version);
            String join = " from t0 join (select v4 as v1, v5 from t1) t ";
            Assertions.assertEquals(5, output("select array(*)" + join + "on t0.v1 = t.v1", 0).getChildren().size());
            Assertions.assertEquals(List.of("array(v1, v5)"), names("select array(t.*)" + join + "on t0.v1 = t.v1"));
            // the key of USING is one column, as in SELECT *
            Assertions.assertEquals(List.of("array(v1, v2, v3, v5)"), names("select array(*)" + join + "using (v1)"));
        }
    }

    @Test
    public void countOfAStar() {
        for (String version : VERSIONS) {
            version(version);
            // the columns of DISTINCT *: a row with a NULL does not count
            Assertions.assertEquals(List.of("count(DISTINCT v1, v2, v3)"), names("select count(distinct *) from t0"));
            FunctionCallExpr distinct = (FunctionCallExpr) output("select count(distinct *) from t0", 0);
            Assertions.assertTrue(distinct.isDistinct());
            Assertions.assertEquals(3, distinct.getChildren().size());
            Assertions.assertEquals(List.of("count(v1, v2, v3, v4, v5, v6)"),
                    names("select count(t0.*, t1.*) from t0 join t1 on v1 = v4"));
            analyzeFail("select count(t0.*) from t0", ".*) is not allowed. Please use count(*)");
            // count(*) is still the number of rows
            Assertions.assertEquals(List.of("count(1)"), names("select count(*) from t0"));
            FunctionCallExpr rows = (FunctionCallExpr) output("select count(*) from t0", 0);
            Assertions.assertTrue(rows.getParams().isStar());
            analyzeSuccess("select v1, count(*) over (partition by v2) from t0");
            analyzeSuccess("select count(*) filter (where v1 > 1) from t0");
        }
    }

    @Test
    public void starArgumentOutsideTheSelectList() {
        // selectExcept.sql:37,38 of 4.2.0; the Filter of 3.5.2 expands no star
        version("4.2");
        assertContains(ExprToSql.toSql(select("select 1 from t0 where coalesce(*) = 1").getPredicate()), "v3");
        version("3.5");
        analyzeFail("select 1 from t0 where coalesce(*) = 1", "[INVALID_USAGE_OF_STAR_OR_REGEX]");
        for (String version : VERSIONS) {
            version(version);
            for (String sql : new String[] {
                    "select v1 from t0 order by coalesce(*)",
                    "select count(*) from t0 group by coalesce(*)",
                    "select count(*) from t0 having coalesce(*) = 1",
                    "select v1 from t0 join t1 on coalesce(*) = 1"}) {
                analyzeFail(sql, "[INVALID_USAGE_OF_STAR_OR_REGEX]");
            }
        }
    }

    @Test
    public void starArgumentThatIsNotExpandedIsAnError() {
        for (String version : VERSIONS) {
            version(version);
            for (String sql : new String[] {
                    "select count(distinct *) over () from t0",
                    "select sum(*) filter (where v1 > 1) from t0",
                    "select struct(*) from t0",
                    "select 1 in (*) from t0",
                    "select explode(array(*)) from t0",
                    "select array(*), explode(c2) from test_array",
                    "select array(s.*) from (select named_struct('x', 1) as s) t"}) {
                analyzeFail(sql, "is not supported yet");
            }
            analyzeFail("select array(nope.*) from t0", "[CANNOT_RESOLVE_STAR_EXPAND]");
            // no FROM clause, no column: Spark's empty array
            Assertions.assertTrue(output("select array(*)", 0).getChildren().isEmpty());
        }
    }

    @Test
    public void starArgumentOfAView() throws Exception {
        createSparkView("vb33_star", "select array(*) as a from t0");
        assertContains(nativePlan("select a from vb33_star"), ": v3");
        // the name of the call is still a generated one
        analyzeFail("create view vb33_star2 as select array(*) from t0", "CREATE_PERMANENT_VIEW_WITHOUT_ALIAS");
    }

    // ------------------------------------------------ P31-104 lateral column alias -------------------------------

    @Test
    public void anAliasToTheLeftWinsOverTheGeneratorColumn() {
        for (String version : VERSIONS) {
            version(version);
            String sql = "select 5 as pos, posexplode(c2) as (pos, val), pos * 10 from test_array";
            Assertions.assertEquals(List.of("pos", "pos", "val", "(pos * 10)"), names(sql));
            assertContains(outputSql(sql, 3), "5");
            assertNotContains(outputSql(sql, 3), "pos");
            // any depth and case, and a field of a struct alias
            assertNotContains(outputSql("select 5 as Pos, posexplode(c2) as (pos, val), abs(1 + POS) from test_array", 3)
                    .toLowerCase(), "pos");
            assertContains(outputSql("select named_struct('f', 7) as pos, posexplode(c2) as (pos, val), pos.f "
                    + "from test_array", 3), "7");
        }
    }

    @Test
    public void theGeneratorColumnIsReadWithoutAnAliasToTheLeft() {
        for (String version : VERSIONS) {
            version(version);
            assertContains(outputSql("select pos * 10, posexplode(c2) as (pos, val), 5 as pos from test_array", 0), "pos");
            assertContains(outputSql("select posexplode(c2) as (pos, val), pos * 10, 5 as pos from test_array", 2), "pos");
            assertContains(outputSql("select 5 as p, posexplode(c2) as (pos, val), pos * 10 from test_array", 3), "pos");
            assertContains(outputSql("select 5 as p, posexplode(c2) as (pos, val), p * 10 from test_array", 3), "5");
            // the single alias of a generator is the generator column
            assertContains(outputSql("select explode(c2) as x, x + 1 from test_array", 1), "x");
            // the argument of a lambda function
            assertContains(outputSql("select 5 as pos, posexplode(c2) as (pos, val), transform(c2, pos -> pos + 1) "
                    + "from test_array", 3), "pos");
            // LATERAL VIEW belongs to the FROM clause, whose columns come first
            assertContains(outputSql("select 5 as pos, pos * 10 from test_array lateral view posexplode(c2) t as pos, val",
                    1), "pos");
        }
    }

    @Test
    public void twoAliasesToTheLeftAreAmbiguous() {
        for (String version : VERSIONS) {
            version(version);
            for (String sql : new String[] {
                    // generators-resolution-edge-cases.sql:44, 46
                    "select 1 as a, explode(array(1, 2, 3)) as a, a * 10",
                    "select explode(array(1, 2, 3)) as a, 1 as a, a * 10",
                    "select 1 as pos, 2 as pos, posexplode(c2) as (pos, val), pos from test_array"}) {
                analyzeFail(sql, "[AMBIGUOUS_LATERAL_COLUMN_ALIAS] Lateral column alias");
            }
            analyzeFail("select 5 as pos, posexplode(c2) as (pos, val), sum(pos) over () from test_array",
                    "[UNSUPPORTED_FEATURE.LATERAL_COLUMN_ALIAS_IN_WINDOW]");
            // nothing reads the name
            analyzeSuccess("select 1 as a, explode(array(1, 2, 3)) as a");
        }
    }

    @Test
    public void lateralAliasOfAView() throws Exception {
        createSparkView("vb33_lca", "select d from (select 5 as pos, posexplode(c2) as (pos, val), pos * 10 as d "
                + "from test_array) t");
        assertContains(nativePlan("select d from vb33_lca"), "50");
    }
}
