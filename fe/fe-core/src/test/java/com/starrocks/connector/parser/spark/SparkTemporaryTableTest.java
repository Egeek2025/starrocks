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

import com.starrocks.catalog.Table;
import com.starrocks.catalog.TableName;
import com.starrocks.common.Config;
import com.starrocks.qe.DDLStmtExecutor;
import com.starrocks.sql.analyzer.Analyzer;
import com.starrocks.sql.analyzer.SemanticException;
import com.starrocks.sql.ast.ColumnDef;
import com.starrocks.sql.ast.CreateTableAsSelectStmt;
import com.starrocks.sql.ast.CreateTemporaryTableAsSelectStmt;
import com.starrocks.sql.ast.CreateTemporaryTableStmt;
import com.starrocks.sql.ast.DropTemporaryTableStmt;
import com.starrocks.sql.ast.InsertStmt;
import com.starrocks.sql.ast.ParsedDialect;
import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.Relation;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.ast.TableRelation;
import com.starrocks.sql.ast.ViewRelation;
import com.starrocks.sql.ast.expression.ExprToSql;
import com.starrocks.sql.common.StarRocksPlannerException;
import com.starrocks.sql.parser.ParsingException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The Databricks temporary tables of the Spark dialect (phase 2 batch 11, batch11-temp-table.md, D1165-D1174).
 * Every case runs under Spark 3.5 and 4.2 (D1174: both versions translate the statements). The expectations are
 * the Databricks documentation (D1172); the fork of the lead replaces them once it is in the harness.
 *
 * <p>Revert items (plan-audit/toggle-fixes-j.py): J1 the CREATE translation ({@link #testCreateFormsAreTranslated},
 * {@link #testCtasKeepsTheSparkQueryAndTheTypesOfAPermanentCtas}), J2 DROP TEMP ({@link #testDropTempIsTranslated}),
 * J3 REPLACE ({@link #testReplaceFormsAreTranslated}), J4 the clause checks ({@link #testRejectedClausesAreNamed}),
 * J5 the two lookups and J8 the qualified position ({@link #testQualifiedReferenceIsThePermanentTable}), J6 the DML
 * checks ({@link #testDeleteAndUpdateOfATemporaryTableAreRejected}), J7 the drop of a replaced table
 * ({@link #testReplaceReplacesTheTableOfTheSession}), J9 the view bodies of a Spark session
 * ({@link #testViewBodyNeverResolvesToATemporaryTable}), J10 the self reference of a REPLACE
 * ({@link #testReplaceThatReadsTheReplacedTableIsRejectedBeforeTheDrop}).
 */
public class SparkTemporaryTableTest extends SparkTestBase {

    private static final String[] VERSIONS = {"3.5", "4.2"};

    private static short savedReplicationNum;

    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
        // a temporary table of the Spark dialect takes no TBLPROPERTIES, so the replica count is the default one,
        // and the test cluster has a single backend
        savedReplicationNum = Config.default_replication_num;
        Config.default_replication_num = 1;
        connectContext.getSessionVariable().setSqlDialect("StarRocks");
        starRocksAssert.withTable("CREATE TABLE b11_same (p_only int) DUPLICATE KEY(p_only) "
                + "DISTRIBUTED BY HASH(p_only) BUCKETS 1 PROPERTIES ('replication_num' = '1')");
        // Q6: the views of both dialects over a permanent table that a temporary table of the session shadows
        starRocksAssert.withTable("CREATE TABLE b11_vt (p int) DUPLICATE KEY(p) "
                + "DISTRIBUTED BY HASH(p) BUCKETS 1 PROPERTIES ('replication_num' = '1')");
        starRocksAssert.withView("create view b11_nview as select p from b11_vt");
        starRocksAssert.withView("create view b11_nnested as select p from b11_nview");
        connectContext.getSessionVariable().setSqlDialect("spark");
        starRocksAssert.withView("create view b11_sview as select p from b11_vt");
        starRocksAssert.withView("create view b11_sqview as select p from test.b11_vt");
    }

    @AfterAll
    public static void afterClass() {
        Config.default_replication_num = savedReplicationNum;
    }

    @AfterEach
    public void resetSession() {
        connectContext.getSessionVariable().setSqlDialect("spark");
        connectContext.getSessionVariable().setSparkVersion("3.5");
        connectContext.getSessionVariable().setSparkAnsiEnabled(false);
        connectContext.getSessionVariable().setEnableDialectDowngrade(true);
    }

    private static void useVersion(String version) {
        connectContext.getSessionVariable().setSqlDialect("spark");
        connectContext.getSessionVariable().setSparkVersion(version);
    }

    /** Parses, analyzes and executes a DDL statement of the session (the temporary table DDL). */
    private static void execute(String sql) throws Exception {
        StatementBase statement = parseOne(sql);
        Analyzer.analyze(statement, connectContext);
        DDLStmtExecutor.execute(statement, connectContext);
    }

    private static void dropTemporary(String name) throws Exception {
        execute("drop temporary table if exists " + name);
    }

    private static List<String> outputNames(String sql) {
        StatementBase statement = analyzeSuccess(sql);
        return ((QueryStatement) statement).getQueryRelation().getColumnOutputNames();
    }

    private static <T> T parseAs(String sql, Class<T> type) {
        StatementBase statement = parseOne(sql);
        Assertions.assertEquals(ParsedDialect.SPARK, statement.getParsedDialect(), sql);
        Assertions.assertTrue(type.isInstance(statement), sql + ": " + statement.getClass().getSimpleName());
        return type.cast(statement);
    }

    /** The statement is rejected while it is parsed, by the Spark dialect itself: the downgrade stays enabled. */
    private static void assertRejectedWithoutDowngrade(String sql, String expected) {
        RuntimeException e = Assertions.assertThrows(RuntimeException.class, () -> parseOne(sql), sql);
        Assertions.assertTrue(e instanceof SemanticException, sql + ": " + e);
        Assertions.assertTrue(e.getMessage().contains(expected), sql + ": " + e.getMessage());
    }

    /** The analysis of the statement may fail for its own reasons, but not because the target is temporary. */
    private static void assertNotRejectedAsTemporary(String sql) {
        try {
            analyzeSuccess(sql);
        } catch (ParsingException | StarRocksPlannerException e) {
            Assertions.assertFalse(e.getMessage().toLowerCase(Locale.ROOT).contains("for the temporary table"),
                    sql + ": " + e.getMessage());
        }
    }

    private static List<String> columnNames(CreateTemporaryTableStmt create) {
        List<String> names = new ArrayList<>();
        for (ColumnDef column : create.getColumnDefs()) {
            names.add(column.getName());
        }
        return names;
    }

    // ------------------------------------------------------------------------------------------------ syntax

    @Test
    public void testCreateFormsAreTranslated() {
        for (String version : VERSIONS) {
            useVersion(version);
            // TEMP is the lexer's alias of TEMPORARY (SparkSqlBaseLexer: TEMPORARY: 'TEMPORARY' | 'TEMP')
            CreateTemporaryTableStmt columns = parseAs("create temporary table b11_c (a int, b string comment 'x')",
                    CreateTemporaryTableStmt.class);
            Assertions.assertEquals(List.of("a", "b"), columnNames(columns), version);
            Assertions.assertFalse(columns.isSetIfNotExists(), version);
            Assertions.assertFalse(columns instanceof SparkTemporaryTables.ReplaceTemporaryTableStmt, version);
            Assertions.assertTrue(parseAs("create temp table if not exists b11_c (a int)",
                    CreateTemporaryTableStmt.class).isSetIfNotExists(), version);

            CreateTemporaryTableAsSelectStmt query = parseAs("create temp table b11_q as select 1 a, 'x' b",
                    CreateTemporaryTableAsSelectStmt.class);
            Assertions.assertTrue(query.getCreateTableStmt() instanceof CreateTemporaryTableStmt, version);
            CreateTemporaryTableAsSelectStmt values = parseAs(
                    "create temporary table b11_v as values (1, 'a'), (2, 'b') as v(k, s)",
                    CreateTemporaryTableAsSelectStmt.class);
            Assertions.assertTrue(values.getCreateTableStmt() instanceof CreateTemporaryTableStmt, version);
        }
    }

    @Test
    public void testReplaceFormsAreTranslated() {
        for (String version : VERSIONS) {
            useVersion(version);
            CreateTemporaryTableStmt orReplace = parseAs("create or replace temp table b11_r (a int)",
                    CreateTemporaryTableStmt.class);
            Assertions.assertTrue(orReplace instanceof SparkTemporaryTables.ReplaceTemporaryTableStmt, version);
            Assertions.assertEquals(SparkTemporaryTables.Replace.CREATE_OR_REPLACE,
                    ((SparkTemporaryTables.ReplaceTemporaryTableStmt) orReplace).getReplace());
            // analyzed as IF NOT EXISTS: the existing table is dropped at execution, not an analysis error
            Assertions.assertTrue(orReplace.isSetIfNotExists(), version);

            CreateTemporaryTableAsSelectStmt replace = parseAs("replace temporary table b11_r as select 1 a",
                    CreateTemporaryTableAsSelectStmt.class);
            Assertions.assertTrue(replace.getCreateTableStmt() instanceof SparkTemporaryTables.ReplaceTemporaryTableStmt,
                    version);
            Assertions.assertEquals(SparkTemporaryTables.Replace.REPLACE,
                    ((SparkTemporaryTables.ReplaceTemporaryTableStmt) replace.getCreateTableStmt()).getReplace());

            // D1165: IF NOT EXISTS and REPLACE contradict each other
            assertRejectedWithoutDowngrade("create or replace temp table if not exists b11_r (a int)",
                    "cannot be used with IF NOT EXISTS");
        }
    }

    @Test
    public void testDropTempIsTranslated() {
        for (String version : VERSIONS) {
            useVersion(version);
            DropTemporaryTableStmt drop = parseAs("drop temp table b11_d", DropTemporaryTableStmt.class);
            Assertions.assertFalse(drop.isSetIfExists(), version);
            Assertions.assertTrue(parseAs("drop temporary table if exists b11_d", DropTemporaryTableStmt.class)
                    .isSetIfExists(), version);
            assertRejectedWithoutDowngrade("drop temp table test.b11_d", "does not take a database name");
        }
    }

    // ------------------------------------------------------------------------------------- clauses (D1166)

    @Test
    public void testRejectedClausesAreNamed() {
        String[][] cases = {
                {"create temp table b11_x (a int) using parquet", "does not support USING"},
                {"create temp table b11_x (a int) location '/tmp/b11'", "does not support LOCATION"},
                {"create temp table b11_x (a int) partitioned by (a)", "does not support PARTITIONED BY"},
                {"create temp table b11_x (a int) cluster by (a)", "does not support CLUSTER BY"},
                {"create temp table b11_x (a int) clustered by (a) into 2 buckets", "does not support CLUSTERED BY"},
                {"create temp table b11_x (a int) options (k = 'v')", "does not support OPTIONS"},
                {"create temp table b11_x (a int) tblproperties ('k' = 'v')", "does not support TBLPROPERTIES"},
                {"create temporary external table b11_x (a int)", "does not support EXTERNAL"},
                {"create temp table test.b11_x (a int)", "does not take a database name"},
                {"create or replace temp table test.b11_x as select 1 a", "does not take a database name"},
                {"create temp table b11_x using parquet as select 1 a", "does not support USING"},
        };
        for (String version : VERSIONS) {
            useVersion(version);
            for (String[] c : cases) {
                assertRejectedWithoutDowngrade(c[0], c[1]);
            }
            // a part the dialect does not translate is reported, not downgraded to the StarRocks parser
            assertRejectedWithoutDowngrade("create temp table b11_x (a int, b int generated always as (a + 1))",
                    "CREATE TEMPORARY TABLE is not supported");
        }
    }

    // ----------------------------------------------------------------------------------------- CTAS (D1170)

    @Test
    public void testCtasKeepsTheSparkQueryAndTheTypesOfAPermanentCtas() {
        String select = " as select tc, cast(ta as int) i, tj * 2 d, concat(ta, 'x') s from tall";
        for (String version : VERSIONS) {
            useVersion(version);
            for (boolean ansi : new boolean[] {false, true}) {
                connectContext.getSessionVariable().setSparkAnsiEnabled(ansi);
                CreateTableAsSelectStmt temporary = (CreateTableAsSelectStmt) analyzeSuccess(
                        "create temp table b11_ctas" + select);
                CreateTableAsSelectStmt permanent = (CreateTableAsSelectStmt) analyzeSuccess(
                        "create table b11_ctas_p" + select);
                Assertions.assertTrue(temporary instanceof CreateTemporaryTableAsSelectStmt, version);
                List<ColumnDef> tempColumns = temporary.getCreateTableStmt().getColumnDefs();
                List<ColumnDef> permColumns = permanent.getCreateTableStmt().getColumnDefs();
                Assertions.assertEquals(permColumns.size(), tempColumns.size(), version);
                for (int i = 0; i < tempColumns.size(); i++) {
                    Assertions.assertEquals(permColumns.get(i).getName(), tempColumns.get(i).getName());
                    Assertions.assertEquals(permColumns.get(i).getType(), tempColumns.get(i).getType(),
                            tempColumns.get(i).getName() + " (" + version + ", ansi=" + ansi + ")");
                }
                // the query keeps the Spark semantics: in ANSI the string cast is the raising Spark cast
                SelectRelation query = (SelectRelation) temporary.getQueryStatement().getQueryRelation();
                String cast = ExprToSql.toSql(query.getOutputExpression().get(1));
                Assertions.assertEquals(ExprToSql.toSql(((SelectRelation) permanent.getQueryStatement()
                        .getQueryRelation()).getOutputExpression().get(1)), cast, version);
                if (ansi) {
                    Assertions.assertTrue(cast.contains("spark_string_to_int_ansi"), cast);
                }
            }
        }
    }

    // ----------------------------------------------------------------------------------------- DML (D1167, D1168)

    @Test
    public void testDeleteAndUpdateOfATemporaryTableAreRejected() throws Exception {
        for (String version : VERSIONS) {
            useVersion(version);
            dropTemporary("b11_dml");
            execute("create temp table b11_dml (a int, b string)");
            try {
                analyzeFail("delete from b11_dml where a = 1", "DELETE is not supported for the temporary table");
                analyzeFail("update b11_dml set b = 'y' where a = 1",
                        "UPDATE is not supported for the temporary table");
                // INSERT stays allowed, and a permanent target keeps its own analysis
                InsertStmt insert = (InsertStmt) analyzeSuccess("insert into b11_dml values (1, 'x')");
                Assertions.assertTrue(insert.getTargetTable().isTemporaryTable(), version);
                assertNotRejectedAsTemporary("delete from t0 where v1 = 1");
                assertNotRejectedAsTemporary("update t0 set v2 = 1 where v1 = 1");
                // the native dialect keeps the native rules for the same temporary table
                connectContext.getSessionVariable().setSqlDialect("StarRocks");
                assertNotRejectedAsTemporary("delete from b11_dml where a = 1");
                assertNotRejectedAsTemporary("update b11_dml set b = 'y' where a = 1");
            } finally {
                useVersion(version);
                dropTemporary("b11_dml");
            }
        }
    }

    // ------------------------------------------------------------------------------------ name resolution (D1171)

    @Test
    public void testQualifiedReferenceIsThePermanentTable() throws Exception {
        for (String version : VERSIONS) {
            useVersion(version);
            dropTemporary("b11_same");
            execute("create temp table b11_same (t_only int)");
            try {
                // not qualified: the temporary table first; qualified: the permanent table only
                Assertions.assertEquals(List.of("t_only"), outputNames("select * from b11_same"), version);
                Assertions.assertEquals(List.of("p_only"), outputNames("select * from test.b11_same"), version);
                InsertStmt temporary = (InsertStmt) analyzeSuccess("insert into b11_same values (1)");
                Assertions.assertTrue(temporary.getTargetTable().isTemporaryTable(), version);
                InsertStmt permanent = (InsertStmt) analyzeSuccess("insert into test.b11_same values (1)");
                Assertions.assertFalse(permanent.getTargetTable().isTemporaryTable(), version);
                // a qualified DELETE target is the permanent table, so it is not rejected as temporary
                assertNotRejectedAsTemporary("delete from test.b11_same where p_only = 1");
                analyzeFail("delete from b11_same where t_only = 1", "for the temporary table");

                // the native dialect resolves the temporary table first, qualified or not
                connectContext.getSessionVariable().setSqlDialect("StarRocks");
                Assertions.assertEquals(List.of("t_only"), outputNames("select * from test.b11_same"), version);
            } finally {
                useVersion(version);
                dropTemporary("b11_same");
            }
        }
    }

    // ------------------------------------------------------------------------------- view bodies (D1171, Q6)

    /** The table that the body of the view in {@code select ... from <view>} scans. */
    private static Table scannedByView(String sql) {
        QueryStatement statement = (QueryStatement) analyzeSuccess(sql);
        Relation relation = ((SelectRelation) statement.getQueryRelation()).getRelation();
        while (relation instanceof ViewRelation) {
            relation = ((SelectRelation) ((ViewRelation) relation).getQueryStatement().getQueryRelation())
                    .getRelation();
        }
        Assertions.assertTrue(relation instanceof TableRelation, sql + ": " + relation);
        return ((TableRelation) relation).getTable();
    }

    @Test
    public void testViewBodyNeverResolvesToATemporaryTable() throws Exception {
        for (String version : VERSIONS) {
            useVersion(version);
            dropTemporary("b11_vt");
            execute("create temp table b11_vt (t int)");
            try {
                // a view of either dialect, nested or not, with or without a database name in its body
                for (String view : new String[] {"b11_nview", "b11_nnested", "b11_sview", "b11_sqview"}) {
                    Table scanned = scannedByView("select p from " + view);
                    Assertions.assertFalse(scanned.isTemporaryTable(), view + " (" + version + ")");
                    Assertions.assertEquals("b11_vt", scanned.getName(), view);
                }
                // outside the view the temporary table still comes first, in the same statement too
                Assertions.assertEquals(List.of("t"), outputNames("select * from b11_vt"), version);
                Assertions.assertEquals(List.of("p", "t"),
                        outputNames("select v.p, x.t from b11_nview v join b11_vt x on v.p = x.t"), version);
                Assertions.assertEquals(List.of("t"),
                        outputNames("select * from b11_vt where t in (select p from b11_sview)"), version);

                // the native dialect keeps the native rule: the temporary table first, in a view body too
                connectContext.getSessionVariable().setSqlDialect("StarRocks");
                analyzeFail("select p from b11_nview", "b11_nview");
                analyzeFail("select p from b11_sview", "b11_sview");
            } finally {
                useVersion(version);
                dropTemporary("b11_vt");
            }
        }
    }

    // ----------------------------------------------------------------------------------------- REPLACE

    @Test
    public void testReplaceReplacesTheTableOfTheSession() throws Exception {
        for (String version : VERSIONS) {
            useVersion(version);
            dropTemporary("b11_rep");
            try {
                // CREATE OR REPLACE creates a missing table and replaces an existing one
                execute("create or replace temp table b11_rep (a int)");
                Assertions.assertEquals(List.of("a"), outputNames("select * from b11_rep"), version);
                execute("create or replace temp table b11_rep (b string, c int)");
                Assertions.assertEquals(List.of("b", "c"), outputNames("select * from b11_rep"), version);
                execute("replace temp table b11_rep (d int)");
                Assertions.assertEquals(List.of("d"), outputNames("select * from b11_rep"), version);
                // REPLACE without CREATE OR requires the table
                dropTemporary("b11_rep_missing");
                Exception missing = Assertions.assertThrows(Exception.class,
                        () -> execute("replace temp table b11_rep_missing (a int)"));
                Assertions.assertTrue(missing.getMessage().contains("doesn't exist"), missing.getMessage());
                // a plain CREATE of an existing table is still an error
                analyzeFail("create temp table b11_rep (a int)", "already exists");
            } finally {
                dropTemporary("b11_rep");
            }
        }
    }

    /** Analyzes a REPLACE ... AS query and runs the drop hook of the replacement, as the CTAS execution does. */
    private static void dropReplacedOf(String sql) {
        CreateTableAsSelectStmt ctas = (CreateTableAsSelectStmt) analyzeSuccess(sql);
        CreateTemporaryTableStmt create = (CreateTemporaryTableStmt) ctas.getCreateTableStmt();
        create.setSessionId(connectContext.getSessionId());
        SparkDialectHooks.dropReplacedTemporaryTable(create, connectContext);
    }

    @Test
    public void testReplaceThatReadsTheReplacedTableIsRejectedBeforeTheDrop() throws Exception {
        String[] selfReading = {
                "create or replace temp table b11_self as select a + 1 a from b11_self",
                "replace temp table b11_self as select a from b11_other where a in (select a from b11_self)",
                "create or replace temp table b11_self as with c as (select a from b11_self) select a from c",
                "create or replace temp table b11_self as select a from b11_other union all select a from b11_self",
                "create or replace temp table b11_self as select o.a from b11_other o join b11_self s on o.a = s.a",
        };
        for (String version : VERSIONS) {
            useVersion(version);
            dropTemporary("b11_self");
            dropTemporary("b11_other");
            execute("create temp table b11_self (a int)");
            execute("create temp table b11_other (a int)");
            try {
                long before = scannedByView("select a from b11_self").getId();
                for (String sql : selfReading) {
                    SemanticException e = Assertions.assertThrows(SemanticException.class, () -> dropReplacedOf(sql),
                            sql);
                    Assertions.assertTrue(e.getMessage().contains(
                            "cannot read the temporary table it replaces: b11_self"), sql + ": " + e.getMessage());
                    // rejected before the drop: the old table, and so its rows, are still there
                    Assertions.assertEquals(before, scannedByView("select a from b11_self").getId(), sql);
                }
                // a CTE of the same name is not the table: the replacement goes ahead and drops the old table
                dropReplacedOf("create or replace temp table b11_self as with b11_self as (select 1 a) "
                        + "select a from b11_self");
                Assertions.assertThrows(RuntimeException.class, () -> analyzeSuccess("select a from b11_self"),
                        version);
                // reading another table is no self reference either
                execute("create temp table b11_self (a int)");
                dropReplacedOf("create or replace temp table b11_self as select a from b11_other");
                Assertions.assertThrows(RuntimeException.class, () -> analyzeSuccess("select a from b11_self"),
                        version);
            } finally {
                dropTemporary("b11_self");
                dropTemporary("b11_other");
            }
        }
    }

    // ----------------------------------------------------------------------------------------- native dialect

    @Test
    public void testNativeDialectIsUnchanged() {
        connectContext.getSessionVariable().setSqlDialect("StarRocks");
        StatementBase create = parseOne("create temporary table b11_n (a int) engine=olap duplicate key(a) "
                + "distributed by hash(a) properties('replication_num'='1')");
        Assertions.assertEquals(ParsedDialect.STARROCKS, create.getParsedDialect());
        Assertions.assertTrue(create instanceof CreateTemporaryTableStmt);
        Assertions.assertFalse(create instanceof SparkTemporaryTables.ReplaceTemporaryTableStmt);
        StatementBase drop = parseOne("drop temporary table if exists b11_n");
        Assertions.assertTrue(drop instanceof DropTemporaryTableStmt);
        // a native name never carries the qualified position of the Spark builders
        Assertions.assertFalse(SparkTemporaryTables.skipsTemporaryTable(
                TableName.fromTableRef(((InsertStmt) parseOne("insert into test.b11_same values (1)")).getTableRef())));
    }
}
