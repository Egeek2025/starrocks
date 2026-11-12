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

import com.starrocks.qe.SessionVariable;
import com.starrocks.server.GlobalStateMgr;
import com.starrocks.sql.analyzer.Analyzer;
import com.starrocks.sql.analyzer.AstToStringBuilder;
import com.starrocks.sql.analyzer.SemanticException;
import com.starrocks.sql.ast.CreateViewStmt;
import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.SlotRef;
import com.starrocks.sql.ast.expression.Subquery;
import com.starrocks.sql.parser.SqlParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

/**
 * The unparenthesized {@code current_date}, {@code current_timestamp} (and {@code current_time} in Spark 4.2) are a
 * column when the query has one of that name and the function otherwise, in both Spark versions. Spark builds an
 * unresolved attribute for the keyword (AstBuilder.visitCurrentLike with the ANSI keywords off) and the literal
 * function resolution runs only for what the query cannot resolve. The expected results were measured on Spark
 * 3.5.2 and 4.2.0 (ansi=false): scratchpad {@code s42/pa_cd2.sql}, {@code pa_names.sql}, summarized in
 * integration-notes.md of the phase 1 drafts. The parenthesized forms are always the functions.
 */
public class SparkCurrentLikeTest extends SparkTestBase {
    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
        starRocksAssert.withTable("CREATE TABLE `tdate_cl` (\n  `dt` date NOT NULL,\n  `v` int NULL\n) ENGINE=OLAP\n"
                + "DUPLICATE KEY(`dt`)\nPARTITION BY RANGE(`dt`)\n"
                + "(PARTITION p1 VALUES [(\"2025-01-01\"), (\"2026-01-01\")), "
                + "PARTITION p2 VALUES [(\"2026-01-01\"), (\"2027-01-01\")), "
                + "PARTITION p3 VALUES [(\"2027-01-01\"), (\"2028-01-01\")))\n"
                + "DISTRIBUTED BY HASH(`dt`) BUCKETS 1\nPROPERTIES (\"replication_num\" = \"1\");");
    }

    @AfterEach
    public void restoreSession() {
        SessionVariable sv = connectContext.getSessionVariable();
        sv.setSparkVersion("3.5");
        sv.setSparkAnsiEnabledRaw("default");
        sv.setSqlDialect("spark");
    }

    private static void useVersion(String version) {
        connectContext.getSessionVariable().setSparkVersion(version);
        connectContext.getSessionVariable().setSparkAnsiEnabledRaw("false");
    }

    private static SelectRelation relation(String sql) {
        StatementBase statement = analyzeSuccess(sql);
        return (SelectRelation) ((QueryStatement) statement).getQueryRelation();
    }

    private static Expr output(String sql) {
        return relation(sql).getOutputExpression().get(0);
    }

    private static List<String> names(String sql) {
        return relation(sql).getColumnOutputNames();
    }

    private static void assertFunction(String sql, String function) {
        Expr result = output(sql);
        Assertions.assertTrue(result instanceof FunctionCallExpr, sql + " is " + result.getClass().getSimpleName());
        Assertions.assertEquals(function, ((FunctionCallExpr) result).getFunctionName().toLowerCase(), sql);
    }

    private static CreateViewStmt createView(String name, String select) throws Exception {
        CreateViewStmt createView = (CreateViewStmt) SqlParser.parse("CREATE VIEW " + name + " AS " + select,
                connectContext.getSessionVariable()).get(0);
        Analyzer.analyze(createView, connectContext);
        GlobalStateMgr.getCurrentState().getLocalMetastore().createView(createView);
        return createView;
    }

    /** The plan without the clock: a timestamp literal is replaced. */
    private static String plan(String sql) throws Exception {
        return getFragmentPlan(sql).replaceAll("\\d{4}-\\d\\d-\\d\\d \\d\\d:\\d\\d:\\d\\d(\\.\\d+)?", "TIMESTAMP");
    }

    // ------------------------------------------------ the column wins --------------------------------------------

    @Test
    public void testTheColumnWinsWhenTheQueryHasOne() {
        for (String version : new String[] {"3.5", "4.2"}) {
            useVersion(version);
            for (String word : new String[] {"current_date", "current_timestamp", "CURRENT_DATE",
                    "Current_Timestamp"}) {
                String sql = "select " + word + " from (select 'col' as " + word.toLowerCase() + ") t";
                Assertions.assertTrue(output(sql) instanceof SlotRef, version + ": " + sql);
                // Spark names the column after the spelling of the query (CURRENT_DATE for CURRENT_DATE)
                Assertions.assertEquals(List.of(word), names(sql), version + ": " + sql);
            }
            Assertions.assertTrue(output("select `current_date` from (select 'col' as current_date) t")
                    instanceof SlotRef);
            Assertions.assertTrue(output("select current_date as c from (select 'col' as current_date) t")
                    instanceof SlotRef);
            // the relation that has the column, when two relations are joined
            Assertions.assertTrue(output("select current_date from (select 1 a) t "
                    + "join (select 2 b, 'col2' as current_date) u on true") instanceof SlotRef);
            // WHERE, GROUP BY, ORDER BY
            SelectRelation where = relation(
                    "select count(*) from (select 'col' as current_date) t where current_date = 'col'");
            Assertions.assertTrue(where.getPredicate().getChild(0) instanceof SlotRef,
                    AstToStringBuilder.toString(where.getPredicate()));
            SelectRelation group = relation(
                    "select count(*) from (select 1 a, 'col' as current_date) t group by current_date");
            Assertions.assertTrue(group.getGroupBy().get(0) instanceof SlotRef);
            analyzeSuccess("select a from (select 1 a, 'col' as current_date) t order by current_date");
            // two relations with the column: ambiguous, not hidden by the function
            analyzeFail("select current_date from (select 'c1' as current_date) t "
                    + "join (select 2 b, 'col2' as current_date) u on true", "ambiguous");
        }
    }

    @Test
    public void testTheFunctionIsTheFallbackAndKeepsItsName() {
        for (String version : new String[] {"3.5", "4.2"}) {
            useVersion(version);
            for (String word : new String[] {"current_date", "`current_date`", "CURRENT_DATE"}) {
                String sql = "select " + word + " from (select 1 a) t";
                assertFunction(sql, "current_date");
                Assertions.assertEquals(List.of("current_date()"), names(sql), version + ": " + sql);
            }
            for (String word : new String[] {"current_timestamp", "`current_timestamp`", "CURRENT_TIMESTAMP"}) {
                String sql = "select " + word + " from (select 1 a) t";
                assertFunction(sql, "current_timestamp");
                Assertions.assertEquals(List.of("current_timestamp()"), names(sql), version + ": " + sql);
            }
            assertFunction("select current_date", "current_date");
            Assertions.assertEquals(
                    List.of("current_date()", "current_timestamp()", "current_user()", "current_user()"),
                    names("select current_date, current_timestamp, current_user, user from (select 1 a) t"));
            // nested in an expression, named like Spark names the function in it
            Assertions.assertEquals(List.of("date_add(current_date(), 1)"),
                    names("select date_add(current_date, 1) from (select 1 a) t"));
        }
    }

    @Test
    public void testTheParenthesizedFormsAreAlwaysTheFunctions() {
        for (String version : new String[] {"3.5", "4.2"}) {
            useVersion(version);
            assertFunction("select current_date() from (select 'col' as current_date) t", "current_date");
            assertFunction("select current_timestamp() from (select 'col' as current_timestamp) t",
                    "current_timestamp");
        }
    }

    @Test
    public void testOnlyTheColumnsOfTheQueryItselfCount() {
        for (String version : new String[] {"3.5", "4.2"}) {
            useVersion(version);
            // measured: the scalar subquery without FROM does not see the outer column, it is the function
            Expr subquery = output("select (select current_date) from (select 'col' as current_date) t");
            Assertions.assertTrue(subquery instanceof Subquery);
            Expr inner = ((SelectRelation) ((Subquery) subquery).getQueryStatement().getQueryRelation())
                    .getOutputExpression().get(0);
            Assertions.assertTrue(inner instanceof FunctionCallExpr, inner.getClass().getSimpleName());
            // a qualified name is a column reference only
            analyzeFail("select t.current_date from (select 1 a) t", "current_date");
            Assertions.assertTrue(output("select t.current_date from (select 'col' as current_date) t")
                    instanceof SlotRef);
        }
    }

    // ------------------------------------------------ current_time (Spark 4.2) -----------------------------------

    @Test
    public void testCurrentTimeIsAColumnFirstInSpark42AndUnsupportedOtherwise() {
        useVersion("4.2");
        Assertions.assertTrue(output("select current_time from (select 'col' as current_time) t") instanceof SlotRef);
        Assertions.assertTrue(output("select `current_time` from (select 'col' as current_time) t")
                instanceof SlotRef);
        // no column: Spark 4.2 returns the TIME(6) of the day, which the dialect does not have
        for (String sql : new String[] {"select current_time", "select current_time from (select 1 a) t",
                "select `current_time` from (select 1 a) t", "select CURRENT_TIME from tdate_cl"}) {
            analyzeFail(sql, "Spark 4.2 syntax is not supported yet: CURRENT_TIME");
        }
        // the parenthesized form is a function that the dialect rejects with its reason, as before
        analyzeFail("select current_time() from (select 1 a) t", "is not supported in the Spark dialect");
    }

    @Test
    public void testCurrentTimeIsAnOrdinaryNameInSpark35() {
        useVersion("3.5");
        Assertions.assertTrue(output("select current_time from (select 'col' as current_time) t") instanceof SlotRef);
        // Spark 3.5 has no such function: UNRESOLVED_COLUMN, and no 4.2 message
        try {
            analyzeSuccess("select current_time from (select 1 a) t");
            Assertions.fail("an unresolved column");
        } catch (RuntimeException e) {
            Assertions.assertTrue(e.getMessage().contains("current_time"), e.getMessage());
            Assertions.assertFalse(e.getMessage().contains("Spark 4.2"), e.getMessage());
        }
    }

    @Test
    public void testCurrentPathIsStillRejectedAtParseTime() {
        useVersion("4.2");
        Assertions.assertThrows(SemanticException.class, () -> parseOne("select current_path"));
    }

    // ------------------------------------------------ the plan does not degrade ----------------------------------

    @Test
    public void testPartitionPruningAndFoldingAreTheOnesOfTheFunctionForm() throws Exception {
        for (String version : new String[] {"3.5", "4.2"}) {
            useVersion(version);
            String bare = plan("select v from tdate_cl where dt = current_date");
            Assertions.assertEquals(plan("select v from tdate_cl where dt = current_date()"), bare, version);
            // the partition is pruned to the one of today and the predicate is a folded constant
            Assertions.assertTrue(bare.contains("partitions=1/3"), bare);
            Assertions.assertTrue(bare.matches("(?s).*PREDICATES: 1: dt = '\\d{4}-\\d\\d-\\d\\d'.*"), bare);
            Assertions.assertEquals(plan("select v from tdate_cl where dt < date_add(current_date(), 1)"),
                    plan("select v from tdate_cl where dt < date_add(current_date, 1)"), version);
            Assertions.assertEquals(plan("select v from tdate_cl where cast(current_timestamp() as date) = dt"),
                    plan("select v from tdate_cl where cast(current_timestamp as date) = dt"), version);
            Assertions.assertEquals(plan("select current_date(), current_timestamp() from tdate_cl"),
                    plan("select current_date, current_timestamp from tdate_cl"), version);
            Assertions.assertEquals(plan("select * from tdate_cl where dt between date_sub(current_date(), 1) "
                            + "and current_date()"),
                    plan("select * from tdate_cl where dt between date_sub(current_date, 1) and current_date"),
                    version);
        }
    }

    @Test
    public void testAColumnNamedLikeTheFunctionIsFilteredAsAColumn() throws Exception {
        useVersion("3.5");
        String plan = getFragmentPlan(
                "select a from (select 1 a, 'col' as current_date) t where current_date = 'col'");
        Assertions.assertFalse(plan.contains("EMPTYSET"), plan);
        Assertions.assertFalse(plan.matches("(?s).*\\d{4}-\\d\\d-\\d\\d.*= 'col'.*"), plan);
    }

    // ------------------------------------------------ views -----------------------------------------------------

    @Test
    public void testViewDefinitionIsTheOneOfTheFunctionForm() throws Exception {
        for (String version : new String[] {"3.5", "4.2"}) {
            useVersion(version);
            String suffix = version.replace(".", "");
            CreateViewStmt bare = createView("v_cl_bare" + suffix,
                    "select current_date as d, current_timestamp as t, current_date + 1 as n from tdate_cl");
            CreateViewStmt parenthesized = createView("v_cl_paren" + suffix,
                    "select current_date() as d, current_timestamp() as t, current_date() + 1 as n from tdate_cl");
            Assertions.assertEquals(parenthesized.getInlineViewDef(), bare.getInlineViewDef());
            Assertions.assertTrue(bare.getInlineViewDef().contains("current_date()"), bare.getInlineViewDef());
            // querying the view from the default dialect parses the stored text
            connectContext.getSessionVariable().setSqlDialect("StarRocks");
            try {
                String viewPlan = plan("select d, t from v_cl_bare" + suffix);
                Assertions.assertEquals(plan("select d, t from v_cl_paren" + suffix), viewPlan);
            } finally {
                connectContext.getSessionVariable().setSqlDialect("spark");
            }
        }
    }

    @Test
    public void testViewOfTheColumnKeepsTheColumn() throws Exception {
        useVersion("3.5");
        CreateViewStmt view = createView("v_cl_column",
                "select current_date, current_timestamp from (select 'col' as current_date, "
                        + "'col2' as current_timestamp) t");
        String definition = view.getInlineViewDef().toLowerCase();
        Assertions.assertFalse(definition.contains("current_date()"), definition);
        Assertions.assertFalse(definition.contains("current_timestamp("), definition);
        connectContext.getSessionVariable().setSqlDialect("StarRocks");
        try {
            String viewPlan = getFragmentPlan("select * from v_cl_column");
            Assertions.assertTrue(viewPlan.contains("'col'") && viewPlan.contains("'col2'"), viewPlan);
        } finally {
            connectContext.getSessionVariable().setSqlDialect("spark");
        }
    }
}
