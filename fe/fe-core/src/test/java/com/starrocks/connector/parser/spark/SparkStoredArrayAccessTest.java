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

import com.starrocks.catalog.MaterializedView;
import com.starrocks.catalog.View;
import com.starrocks.common.Pair;
import com.starrocks.common.util.UUIDUtil;
import com.starrocks.qe.SessionVariable;
import com.starrocks.server.GlobalStateMgr;
import com.starrocks.sql.StatementPlanner;
import com.starrocks.sql.analyzer.Analyzer;
import com.starrocks.sql.analyzer.AstToSQLBuilder;
import com.starrocks.sql.analyzer.SemanticException;
import com.starrocks.sql.ast.CreateMaterializedViewStatement;
import com.starrocks.sql.ast.CreateTableAsSelectStmt;
import com.starrocks.sql.ast.CreateViewStmt;
import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.ast.expression.CastExpr;
import com.starrocks.sql.ast.expression.CollectionElementExpr;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.ExprToSql;
import com.starrocks.sql.optimizer.OptExpression;
import com.starrocks.sql.optimizer.dump.QueryDumpInfo;
import com.starrocks.sql.optimizer.operator.Operator;
import com.starrocks.sql.optimizer.operator.physical.PhysicalProjectOperator;
import com.starrocks.sql.optimizer.operator.scalar.CollectionElementOperator;
import com.starrocks.sql.optimizer.operator.scalar.ScalarOperator;
import com.starrocks.sql.parser.SqlParser;
import com.starrocks.sql.plan.ExecPlan;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/**
 * The Spark array accesses of a query that is stored as StarRocks SQL and read back by the StarRocks parser
 * (sr-fork-review b-fe-parser-analyzer.md P0-2, measured in README.md: {@code arr[0], arr[1], element_at(arr, -1)}
 * of {@code [10, 20, 30]} gave {@code 10, 20, 30} directly and {@code NULL, 10, NULL} through a view, an
 * asynchronous materialized view and a CTAS).
 *
 * <p>The analysis of a Spark access keeps the index as Spark wrote it and marks the {@link CollectionElementExpr}
 * with a {@code spark_array_access} kind (0-based subscript, element_at, elt; ANSI or LEGACY), which the backend
 * reads. The mark is not part of the SQL a view or a materialized view stores, so the stored {@code arr[0]} is read
 * back as a 1-based StarRocks access. Each test compares the accesses of the stored definition, parsed and analyzed
 * as a reader does, with the accesses of the same query analyzed directly in the Spark dialect: the same kind and the
 * same index, in the same order.
 */
public class SparkStoredArrayAccessTest extends SparkTestBase {

    /** c2 is array&lt;int&gt;: a 0-based subscript, a 1-based one, a negative element_at and elt. */
    private static final String QUERY = "select c0, c2[0] a0, c2[1] a1, element_at(c2, -1) last_e, "
            + "elt(2, 'x', 'y') e from test_array";

    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
        starRocksAssert.withTable("create table p02_target (c0 int, a0 int, a1 int, last_e int, e varchar(10)) "
                + "duplicate key(c0) distributed by hash(c0) buckets 1 properties('replication_num' = '1')");
    }

    @AfterEach
    public void resetSession() {
        connectContext.getSessionVariable().setSqlDialect("spark");
        connectContext.getSessionVariable().setSparkAnsiEnabled(false);
    }

    private static void useSpark(boolean ansi) {
        connectContext.getSessionVariable().setSqlDialect("spark");
        connectContext.getSessionVariable().setSparkAnsiEnabled(ansi);
    }

    /** One access: the kind and the index without the casts the analysis adds. */
    private static final class Access {
        final int kind;
        final String index;

        Access(CollectionElementExpr node) {
            this.kind = node.getSparkArrayAccess();
            Expr index = node.getChild(1);
            while (index instanceof CastExpr) {
                index = index.getChild(0);
            }
            this.index = ExprToSql.toSql(index);
        }

        @Override
        public String toString() {
            return "[kind " + kind + ", index " + index + "]";
        }
    }

    private static List<Access> accesses(List<Expr> outputs) {
        List<CollectionElementExpr> nodes = new ArrayList<>();
        for (Expr output : outputs) {
            collect(output, nodes);
        }
        List<Access> result = new ArrayList<>();
        for (CollectionElementExpr node : nodes) {
            result.add(new Access(node));
        }
        return result;
    }

    private static void collect(Expr expr, List<CollectionElementExpr> out) {
        if (expr instanceof CollectionElementExpr) {
            out.add((CollectionElementExpr) expr);
        }
        for (Expr child : expr.getChildren()) {
            collect(child, out);
        }
    }

    private static List<Expr> outputs(QueryStatement query) {
        return ((SelectRelation) query.getQueryRelation()).getOutputExpression();
    }

    /** The accesses of {@link #QUERY} analyzed directly in the Spark dialect: every one carries a Spark kind. */
    private static List<Access> directAccesses(boolean ansi) {
        useSpark(ansi);
        List<Access> direct = accesses(outputs((QueryStatement) analyzeSuccess(QUERY)));
        Assertions.assertEquals(4, direct.size(), "direct accesses (ansi=" + ansi + "): " + direct);
        for (Access access : direct) {
            Assertions.assertNotEquals(CollectionElementExpr.SPARK_ARRAY_ACCESS_NONE, access.kind,
                    "direct access without a Spark kind (ansi=" + ansi + "): " + direct);
        }
        return direct;
    }

    private static void assertSameAccesses(List<Access> expected, List<Access> actual, String label) {
        Assertions.assertEquals(expected.size(), actual.size(),
                label + ": expected the accesses " + expected + ", got " + actual);
        for (int i = 0; i < expected.size(); i++) {
            Assertions.assertEquals(expected.get(i).kind, actual.get(i).kind,
                    label + ": the kind of access " + i + ", expected " + expected + ", got " + actual);
            Assertions.assertEquals(expected.get(i).index, actual.get(i).index,
                    label + ": the index of access " + i + ", expected " + expected + ", got " + actual);
        }
    }

    @Test
    public void testViewKeepsTheSparkArrayAccesses() throws Exception {
        for (boolean ansi : new boolean[] {false, true}) {
            List<Access> direct = directAccesses(ansi);
            String name = "v_p02_arr_" + (ansi ? "ansi" : "legacy");
            useSpark(ansi);
            CreateViewStmt createView = (CreateViewStmt) SqlParser.parse("create view " + name + " as " + QUERY,
                    connectContext.getSessionVariable()).get(0);
            Analyzer.analyze(createView, connectContext);
            GlobalStateMgr.getCurrentState().getLocalMetastore().createView(createView);
            View view = (View) GlobalStateMgr.getCurrentState().getLocalMetastore().getTable("test", name);

            // a query of the view parses the stored definition with the StarRocks parser, whatever the session
            for (String dialect : new String[] {"spark", "StarRocks"}) {
                connectContext.getSessionVariable().setSqlDialect(dialect);
                connectContext.getSessionVariable().setSparkAnsiEnabled(!ansi);
                QueryStatement stored = view.getQueryStatement();
                Analyzer.analyze(stored, connectContext);
                assertSameAccesses(direct, accesses(outputs(stored)),
                        "view created with ansi=" + ansi + ", read in the " + dialect + " dialect, definition "
                                + view.getInlineViewDef());
            }
        }
    }

    /** A materialized view created in a Spark session by an earlier build keeps its Spark accesses. */
    @Test
    public void testMaterializedViewRefreshKeepsTheSparkArrayAccesses() throws Exception {
        for (boolean ansi : new boolean[] {false, true}) {
            List<Access> direct = directAccesses(ansi);
            String name = "mv_p02_arr_" + (ansi ? "ansi" : "legacy");
            useSpark(ansi);
            String sql = "create materialized view " + name + " distributed by hash(c0) buckets 1 "
                    + "refresh deferred manual properties (\"replication_num\" = \"1\") as " + QUERY;
            // the statement a Spark session built before 2026-11-29 (a Spark session refuses it now)
            CreateMaterializedViewStatement statement = legacySparkStatement(sql);
            Analyzer.analyze(statement, connectContext);
            GlobalStateMgr.getCurrentState().getLocalMetastore().createMaterializedView(statement);
            MaterializedView mv = (MaterializedView) GlobalStateMgr.getCurrentState().getLocalMetastore()
                    .getTable("test", name);
            try {
                // the refresh parses the stored definition with the StarRocks parser (SqlParser#parseInternal)
                connectContext.getSessionVariable().setSparkAnsiEnabled(!ansi);
                StatementBase refresh = SqlParser.parseInternal(mv.getViewDefineSql(),
                        connectContext.getSessionVariable()).get(0);
                Analyzer.analyze(refresh, connectContext);
                assertSameAccesses(direct, accesses(outputs((QueryStatement) refresh)),
                        "materialized view created with ansi=" + ansi + ", definition " + mv.getViewDefineSql());
            } finally {
                connectContext.getSessionVariable().setSqlDialect("StarRocks");
                starRocksAssert.dropMaterializedView(name);
            }
        }
    }

    /** The statement a Spark session built before 2026-11-29: StarRocks options, the query parsed as Spark SQL. */
    private static CreateMaterializedViewStatement legacySparkStatement(String sql) {
        SessionVariable sessionVariable = connectContext.getSessionVariable();
        SparkSemantics semantics = SparkSemantics.of(sessionVariable);
        try (SparkSemantics.Scope ignored = SparkSemantics.enter(semantics)) {
            List<StatementBase> statements = SqlParser.parseWithStarRocksDialect(sql, sessionVariable);
            return (CreateMaterializedViewStatement) SparkMaterializedViews.adoptSparkQueries(sql, statements,
                    semantics, sessionVariable).get(0);
        }
    }

    /** A Spark session refuses CREATE MATERIALIZED VIEW since the decision of 2026-11-29. */
    @Test
    public void testMaterializedViewInASparkSessionIsRefused() {
        for (boolean ansi : new boolean[] {false, true}) {
            useSpark(ansi);
            SparkStatementTestUtils.assertRefusedWithHint("create materialized view mv_p02_arr distributed by "
                    + "hash(c0) buckets 1 refresh deferred manual properties (\"replication_num\" = \"1\") as " + QUERY);
        }
    }

    /**
     * The CTAS of the measurement used the StarRocks {@code PROPERTIES (...)} clause, which the Spark grammar does not
     * have ({@code TBLPROPERTIES}): the whole statement fell back to the StarRocks parser (DialectDowngradePolicy), so
     * its query was a StarRocks query and the table got the values of the 1-based StarRocks accesses. A CTAS is a write
     * and is not downgraded any more (sr-dialect-downgrade, 2026-11-28): it fails with the Spark parser error, as with
     * {@code enable_dialect_downgrade} off, and the Spark spelling ({@code TBLPROPERTIES}) is the way to write it
     * (testCtasInTheSparkSyntaxKeepsTheSparkArrayAccesses).
     */
    @Test
    public void testCtasWithStarRocksPropertiesIsRejectedWithTheSparkError() {
        for (boolean ansi : new boolean[] {false, true}) {
            useSpark(ansi);
            String sql = "create table ctas_p02_props_" + (ansi ? "ansi" : "legacy")
                    + " properties (\"replication_num\" = \"1\") as " + QUERY;
            SparkStatementTestUtils.assertNotDowngraded(sql);
        }
    }

    /**
     * A CTAS in the Spark syntax as the executor runs it (StmtExecutor#handleCreateTableAsSelectStmt): the CTAS
     * analysis, the creation of the table, then the planning of its INSERT, which analyzes the analyzed query a second
     * time. Measured on hpdev before the fix: {@code 10, 20, NULL}, the element_at kind was reset by that second
     * analysis (its element_at flag had been cleared by the first one) and {@code element_at(arr, -1)} became the
     * 1-based StarRocks access.
     */
    @Test
    public void testCtasInTheSparkSyntaxKeepsTheSparkArrayAccesses() throws Exception {
        for (boolean ansi : new boolean[] {false, true}) {
            List<Access> direct = directAccesses(ansi);
            useSpark(ansi);
            String sql = "create table ctas_p02_spark_" + (ansi ? "ansi" : "legacy")
                    + " tblproperties ('replication_num' = '1') as " + QUERY;
            StatementBase statement = SqlParser.parse(sql, connectContext.getSessionVariable()).get(0);
            Assertions.assertTrue(statement instanceof CreateTableAsSelectStmt, statement.getClass().getName());
            CreateTableAsSelectStmt ctas = (CreateTableAsSelectStmt) statement;
            Analyzer.analyze(ctas, connectContext);
            Assertions.assertTrue(GlobalStateMgr.getCurrentState().getMetadataMgr()
                    .createTable(connectContext, ctas.getCreateTableStmt()));
            plan(ctas.getInsertStmt());
            assertSameAccesses(direct, accesses(outputs(ctas.getQueryStatement())),
                    "CTAS in the Spark syntax after its INSERT was planned, ansi=" + ansi);
        }
    }

    // ================================================== a statement analyzed again

    private static ExecPlan plan(StatementBase statement) throws Exception {
        connectContext.setQueryId(UUIDUtil.genUUID());
        connectContext.setExecutionId(UUIDUtil.toTUniqueId(connectContext.getQueryId()));
        connectContext.setDumpInfo(new QueryDumpInfo(connectContext));
        return StatementPlanner.plan(statement, connectContext);
    }

    /** The kinds of the array accesses the optimized plan sends to the backend, in plan order. */
    private static List<Integer> planKinds(ExecPlan plan) {
        List<Integer> kinds = new ArrayList<>();
        collectPlan(plan.getPhysicalPlan(), kinds);
        return kinds;
    }

    private static void collectPlan(OptExpression expression, List<Integer> kinds) {
        Operator op = expression.getOp();
        if (op.getProjection() != null) {
            for (ScalarOperator scalar : op.getProjection().getColumnRefMap().values()) {
                collectScalar(scalar, kinds);
            }
            for (ScalarOperator scalar : op.getProjection().getCommonSubOperatorMap().values()) {
                collectScalar(scalar, kinds);
            }
        }
        if (op instanceof PhysicalProjectOperator project) {
            for (ScalarOperator scalar : project.getColumnRefMap().values()) {
                collectScalar(scalar, kinds);
            }
        }
        if (op.getPredicate() != null) {
            collectScalar(op.getPredicate(), kinds);
        }
        for (OptExpression input : expression.getInputs()) {
            collectPlan(input, kinds);
        }
    }

    private static void collectScalar(ScalarOperator scalar, List<Integer> kinds) {
        if (scalar instanceof CollectionElementOperator element) {
            kinds.add(element.getSparkArrayAccess());
        }
        for (ScalarOperator child : scalar.getChildren()) {
            collectScalar(child, kinds);
        }
    }

    /**
     * The statement planned once and then planned again as it is (the second planning analyzes the analyzed AST, as
     * the INSERT OVERWRITE job and a query retry do): both plans send the same kinds, and the first one has the
     * element_at kind.
     */
    private static void assertReplanKeepsTheKinds(String sql, boolean ansi) throws Exception {
        useSpark(ansi);
        Pair<StatementBase, ExecPlan> first = getPlanAndFragment(sql);
        List<Integer> firstKinds = planKinds(first.second);
        int elementAt = ansi ? CollectionElementExpr.SPARK_ARRAY_ACCESS_ELEMENT_AT_ANSI
                : CollectionElementExpr.SPARK_ARRAY_ACCESS_ELEMENT_AT_LEGACY;
        Assertions.assertTrue(firstKinds.contains(elementAt), sql + " (ansi=" + ansi + "): " + firstKinds);
        List<Integer> secondKinds = planKinds(plan(first.first));
        Assertions.assertEquals(firstKinds, secondKinds,
                sql + " (ansi=" + ansi + "): the kinds of the second planning");
    }

    @Test
    public void testInsertOverwriteReplanKeepsTheSparkArrayAccesses() throws Exception {
        // InsertOverwriteJobRunner#executeInsert plans the INSERT again after prepareInsert
        for (boolean ansi : new boolean[] {false, true}) {
            assertReplanKeepsTheKinds("insert overwrite table p02_target " + QUERY, ansi);
        }
    }

    @Test
    public void testInsertIntoAnalyzedAgainKeepsTheSparkArrayAccesses() throws Exception {
        // a single INSERT INTO is planned once; planned again it must not change either
        for (boolean ansi : new boolean[] {false, true}) {
            assertReplanKeepsTheKinds("insert into p02_target " + QUERY, ansi);
        }
    }

    @Test
    public void testSubqueryAndCteAnalyzedAgainKeepTheSparkArrayAccesses() throws Exception {
        for (boolean ansi : new boolean[] {false, true}) {
            assertReplanKeepsTheKinds("select * from (select c0, c2[0] a0, element_at(c2, -1) last_e "
                    + "from test_array) s where s.a0 > 0", ansi);
            assertReplanKeepsTheKinds("with t as (select c0, element_at(c2, -1) last_e, c2[1] a1 from test_array) "
                    + "select x.last_e, y.a1 from t x join t y on x.c0 = y.c0", ansi);
            assertReplanKeepsTheKinds("select c0 from test_array where c0 in "
                    + "(select element_at(c2, -1) from test_array where c2[0] > 0)", ansi);
        }
    }

    // ================================================== the stored marker in the StarRocks dialect

    private static List<Access> nativeAccesses(String sql) {
        connectContext.getSessionVariable().setSqlDialect("StarRocks");
        return accesses(outputs((QueryStatement) analyzeSuccess(sql)));
    }

    @Test
    public void testNativeAccessIsUnchanged() {
        List<Access> accesses = nativeAccesses("select c2[1] from test_array");
        Assertions.assertEquals(1, accesses.size(), accesses.toString());
        Assertions.assertEquals(CollectionElementExpr.SPARK_ARRAY_ACCESS_NONE, accesses.get(0).kind);
        Assertions.assertEquals("1", accesses.get(0).index);
        StatementBase statement = analyzeSuccess("select c2[1] from test_array");
        String sql = AstToSQLBuilder.toSQL(statement);
        Assertions.assertFalse(sql.contains(SparkDialectHooks.ARRAY_ACCESS_MARKER), sql);
    }

    @Test
    public void testMarkerRestoresAValidKindOnly() {
        List<Access> accesses = nativeAccesses("select c2[" + SparkDialectHooks.ARRAY_ACCESS_MARKER
                + "(0, 2)] from test_array");
        Assertions.assertEquals(1, accesses.size(), accesses.toString());
        Assertions.assertEquals(CollectionElementExpr.SPARK_ARRAY_ACCESS_SUBSCRIPT_LEGACY, accesses.get(0).kind);
        Assertions.assertEquals("0", accesses.get(0).index);

        for (String marker : new String[] {"(0, 0)", "(0, 7)", "(0, -1)", "(0, c0)", "(0)", "(0, 1, 2)"}) {
            String sql = "select c2[" + SparkDialectHooks.ARRAY_ACCESS_MARKER + marker + "] from test_array";
            connectContext.getSessionVariable().setSqlDialect("StarRocks");
            Assertions.assertThrows(SemanticException.class, () -> analyzeSuccess(sql), sql);
        }
        // the marker is not a function
        connectContext.getSessionVariable().setSqlDialect("StarRocks");
        Assertions.assertThrows(Exception.class,
                () -> analyzeSuccess("select " + SparkDialectHooks.ARRAY_ACCESS_MARKER + "(1, 2) from test_array"));
    }
}
