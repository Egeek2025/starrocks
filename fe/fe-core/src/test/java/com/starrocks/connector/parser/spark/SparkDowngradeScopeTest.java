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
import com.starrocks.sql.analyzer.Analyzer;
import com.starrocks.sql.ast.CreateTableStmt;
import com.starrocks.sql.ast.ExecuteAsStmt;
import com.starrocks.sql.ast.InsertStmt;
import com.starrocks.sql.ast.ParsedDialect;
import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.parser.SqlParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import java.util.List;
import java.util.stream.Stream;

import static com.starrocks.connector.parser.spark.SparkStatementTestUtils.assertNotDowngraded;
import static com.starrocks.connector.parser.spark.SparkStatementTestUtils.assertRefusedWithHint;
import static com.starrocks.connector.parser.spark.SparkStatementTestUtils.assertStillDowngraded;

/**
 * Which statements of a Spark session the dialect downgrade may still hand to the StarRocks parser
 * (sr-dialect-downgrade, rule of 2026-11-28: queries and writes are not downgraded, management statements still are,
 * the Spark dialect only).
 *
 * <p>With {@code enable_dialect_downgrade} on (the default) a request the Spark parser could not read was parsed as
 * a whole by the StarRocks parser and ran with the StarRocks semantics without any notice: {@code 'a' || 'b'} as a
 * logical OR, 1-based array subscripts, {@code length} in bytes (measured on hpdev, out-spark-downgrade-on.txt). A
 * query or a write, or any statement that holds one (CTAS, a view, EXPLAIN, SUBMIT TASK, PREPARE, a SET of a user
 * variable to a computed value), now fails with the error of the Spark parser, the one it gives with the downgrade
 * off; a request of several statements fails as a whole when one of them is such a statement. Since 2026-11-29 a
 * definition in the StarRocks syntax (every CREATE TABLE form, ALTER TABLE, CREATE MATERIALIZED VIEW) and a SET to an
 * expression fail the same way. A session or management statement without an expression (SET of a system variable
 * to a literal, SHOW, ADMIN, KILL, EXECUTE AS, grants, users and roles, DROP TABLE) still falls back.
 */
public class SparkDowngradeScopeTest extends SparkTestBase {

    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
    }

    @AfterEach
    public void restore() {
        SessionVariable sessionVariable = connectContext.getSessionVariable();
        sessionVariable.setSqlDialect("spark");
        sessionVariable.setEnableDialectDowngrade(true);
        connectContext.setRelationAliasCaseInSensitive(false);
    }

    // ------------------------------------------------------------------------------------------- queries

    @Test
    public void testQueriesAreNotDowngraded() {
        // the triggers measured on hpdev: the StarRocks paging, hint and join hint, an array literal
        assertNotDowngraded("select v1 from t0 limit 0, 10");
        assertNotDowngraded("select /*+ SET_VAR(query_timeout=300) */ v1 from t0");
        assertNotDowngraded("select t0.v1 from t0 join [broadcast] t1 on t0.v1 = t1.v4");
        assertNotDowngraded("select [10, 20, 30][1]");
        // the probes of the measurement behind a trigger: the StarRocks parser answered 6, x, NULL
        assertNotDowngraded("select length('中文'), split('x,y,z', ',')[1], 'a' || 'b', 5 / 2 "
                + "from t0 limit 0, 1");
        // a WITH query and a parameter marker (COM_STMT_PREPARE sends such a text)
        assertNotDowngraded("with c as (select [1, 2][1] a) select a from c");
        assertNotDowngraded("select v1 from t0 where v1 = ?");
    }

    /**
     * The forms of the sr-dialect-downgrade reproduction the tests above did not name (batch 26, audit-b26.md section
     * 2.3): the Trino paging, a hint after INSERT (the StarRocks parser reads it), and the error of Spark's check of a
     * LIMIT, which the Spark builder raises after the parse and which never reaches the downgrade.
     */
    @Test
    public void testOtherTriggersOfTheReproductionAreNotDowngraded() {
        assertNotDowngraded("select v1 from t0 order by v1 offset 3 limit 1");
        assertNotDowngraded("insert /*+ SET_VAR(query_timeout=300) */ into t0 select v1, v2, v3 from t0");
        RuntimeException e = assertNotDowngraded("select v1 from t0 limit -1");
        Assertions.assertTrue(e.getMessage().contains("[INVALID_LIMIT_LIKE_EXPRESSION.IS_NEGATIVE]"), e.getMessage());
    }

    @Test
    public void testExplainOfAQueryOrAWriteIsNotDowngraded() {
        assertNotDowngraded("explain select v1 from t0 limit 0, 10");
        assertNotDowngraded("explain verbose select [10, 20][1]");
        assertNotDowngraded("explain insert into t0 select [1, 2][1], 2, 3");
    }

    /**
     * A query the StarRocks parser cannot read either is not classified by its AST, so it fails closed: the Spark
     * parser error, not the message of both parsers (SparkDowngradeTest#testSyntaxErrorMentionsBothParsers changes
     * with this rule).
     */
    @Test
    public void testAQueryNeitherParserReadsReportsTheSparkError() {
        assertNotDowngraded("select 1 from t0 where v1 = =");
        // MERGE INTO is a write the Spark dialect rejects and the StarRocks grammar does not have
        assertNotDowngraded("merge into t0 using t1 on t0.v1 = t1.v4 when matched then delete");
    }

    // -------------------------------------------------------------------------------------------- writes

    @Test
    public void testWritesAreNotDowngraded() {
        assertNotDowngraded("insert into t0 select v1, v2, v3 from t0 limit 0, 10");
        assertNotDowngraded("insert into t0 select [1, 2][1], 2, 3");
        assertNotDowngraded("insert overwrite t0 select v1, v2, v3 from t0 limit 0, 10");
        assertNotDowngraded("update t0 set v2 = [1, 2][1] where v1 = 1");
        assertNotDowngraded("delete from t0 where v1 = [1, 2][1]");
    }

    /** The CTAS of sr-fork-review: the StarRocks PROPERTIES clause wrote the values of the StarRocks semantics. */
    @Test
    public void testCtasIsNotDowngraded() {
        assertNotDowngraded("create table ds_ctas_props properties (\"replication_num\" = \"1\") "
                + "as select split('x,y,z', ',')[1] a, 'a' || 'b' b");
        assertNotDowngraded("create table ds_ctas_dist distributed by hash(v1) buckets 1 "
                + "properties (\"replication_num\" = \"1\") as select v1 from t0");
        assertNotDowngraded("create table ds_ctas_limit as select v1 from t0 limit 0, 10");
    }

    @Test
    public void testViewsAreNotDowngraded() {
        assertNotDowngraded("create view ds_v1 as select v1 from t0 limit 0, 10");
        assertNotDowngraded("create view ds_v2 (a) comment 'c' as select [1, 2][1]");
        assertNotDowngraded("alter view ds_v1 as select 'a' || 'b' from t0 limit 0, 1");
    }

    @Test
    public void testStatementsThatHoldAQueryAreNotDowngraded() {
        assertNotDowngraded("submit task ds_task1 as insert into t0 select v1, v2, v3 from t0");
        assertNotDowngraded("submit task as create table ds_task_ctas as select v1 from t0");
        assertNotDowngraded("prepare ds_s1 from select v1 from t0 where v1 = ?");
        assertNotDowngraded("prepare ds_s2 from 'select v1 from t0 where v1 = ?'");
    }

    /** A user variable set to a computed value is a query: its value is computed with the semantics of the parser. */
    @Test
    public void testSettingAUserVariableToAComputedValueIsNotDowngraded() {
        assertNotDowngraded("set @ds_v = (select max(v1) from t0)");
        // a value computed by an expression: the hint to the StarRocks dialect; a subquery is a query, no hint
        assertRefusedWithHint("set @ds_v = 'a' || 'b'");
        assertRefusedWithHint("set @ds_v = split('x,y,z', ',')[1]");
        // a system variable next to it does not make the statement a management statement
        assertNotDowngraded("set query_timeout = 10, @ds_v = (select 1)");
    }

    // ------------------------------------------------------------------------------- several statements

    /**
     * A request of several statements is parsed as a whole: when one of them is a query or a write, none of them
     * is downgraded, also the statements that the Spark parser reads alone (the batch measured on hpdev).
     */
    @Test
    public void testARequestWithAQueryIsNotDowngradedAsAWhole() {
        assertNotDowngraded("select length('中文'); select v1 from t0 limit 0, 10");
        assertNotDowngraded("select v1 from t0 limit 0, 10; select length('中文')");
        assertNotDowngraded("set global query_timeout = 100; select [10, 20][1]");
        assertNotDowngraded("show processlist; insert into t0 select v1, v2, v3 from t0 limit 0, 10");
        assertRefusedWithHint("set @ds_lit = 1; set @ds_v = 'a' || 'b'");
    }

    /**
     * The query of a materialized view is parsed again in the Spark dialect, but a query next to it in the same
     * request kept the StarRocks parse: the whole request is rejected now.
     */
    @Test
    public void testAMaterializedViewDoesNotCarryAQueryOfTheSameRequest() {
        String createMv = "create materialized view ds_mv1 distributed by hash(v1) buckets 1 "
                + "refresh deferred manual properties (\"replication_num\" = \"1\") as select v1, v2 from t0";
        assertNotDowngraded(createMv + "; select [10, 20][1]");
        assertNotDowngraded("select length('中文'); " + createMv);
        assertNotDowngraded(createMv + "; insert into t0 select v1, v2, v3 from t0 limit 0, 10");
    }

    @Test
    public void testARequestOfManagementStatementsIsStillDowngraded() {
        List<StatementBase> statements = assertStillDowngraded("set global query_timeout = 100; show processlist");
        Assertions.assertEquals(2, statements.size());
    }

    // ------------------------------------------------------------------------------- management statements

    /**
     * Session and management statements without an expression keep the downgrade (decision of 2026-11-29): the
     * statements that stop working with the downgrade off (out-side-spark.txt) keep working with it on.
     */
    @Test
    public void testManagementStatementsAreStillDowngraded() {
        Assertions.assertAll(Stream.of(
                "show processlist", "show variables", "show variables where variable_name = 'query_timeout'",
                "admin show frontend config", "show proc '/frontends'", "show grants",
                "set global query_timeout = 100", "set global query_timeout = -1", "set @ds_lit = 1", "set role all",
                "kill 1", "kill query 1", "begin", "commit", "rollback",
                "create user ds_u1", "drop user ds_u1", "create role ds_r1", "grant select on table test.t0 to role ds_r1",
                "revoke select on table test.t0 from role ds_r1", "drop table if exists ds_none force")
                .map(sql -> (Executable) () -> assertStillDowngraded(sql)));
    }

    /**
     * The connection of the od-runtime-collector plugin starts with this statement (OdSql.executeAs), also when the
     * default dialect of the cluster is spark.
     */
    @Test
    public void testExecuteAsOfThePluginIsStillDowngraded() {
        Assertions.assertAll(Stream.of("EXECUTE AS EXTERNAL USER `alice` WITH NO REVERT",
                        "execute as ds_u1 with no revert")
                .map(sql -> (Executable) () -> {
                    List<StatementBase> statements = assertStillDowngraded(sql);
                    Assertions.assertTrue(statements.get(0) instanceof ExecuteAsStmt,
                            statements.get(0).getClass().getName());
                }));
    }

    /**
     * Table definitions in the StarRocks syntax, with or without an expression, and the statements that store an
     * expression read with the StarRocks semantics are refused (decision of 2026-11-29, sr-fork-review B P1-1:
     * ALTER TABLE ... DROP PARTITIONS WHERE p = 'a' || 'b' dropped the partition 'a'). The forms of the Spark grammar
     * itself are not affected.
     */
    @Test
    public void testDefinitionsAreNotDowngraded() {
        String props = " properties ('replication_num' = '1')";
        Assertions.assertAll(Stream.of(
                "create table ds_ddl1 (k int) engine=olap duplicate key(k) distributed by hash(k) buckets 1" + props,
                "create table ds_gen (k int, g int as (k + 1)) duplicate key(k) distributed by hash(k) buckets 1"
                        + props,
                "create table ds_ep (k int, dt date) duplicate key(k) partition by date_trunc('day', dt) "
                        + "distributed by hash(k) buckets 1" + props,
                "create temporary table ds_tmp (k int) duplicate key(k) distributed by hash(k) buckets 1",
                "create temporary table ds_tmp_like like t0",
                "alter table t0 set (\"replication_num\" = \"1\")",
                "alter table t0 drop partitions where v1 = 1",
                "create materialized view ds_mv2 distributed by hash(v1) buckets 1 refresh deferred manual"
                        + props + " as select v1, v2 from t0",
                "create materialized view ds_smv as select v1, sum(v2) from t0 group by v1",
                "set query_timeout = 60 * 10",
                "create table ds_like2 distributed by hash(v1) buckets 1 like t0",
                "alter materialized view ds_mv set (\"partition_retention_condition\" = \"dt > '2020-01-01'\")",
                "alter materialized view ds_mv set (\"time_drift_constraint\" = \"dt between seconds_add(ts, -60) "
                        + "and seconds_add(ts, 60)\")",
                "alter materialized view ds_mv refresh async every(interval 1 day)",
                "alter materialized view ds_mv refresh manual",
                "alter resource group ds_rg add (user = 'u2')",
                "alter resource group ds_rg with ('cpu_weight' = '2')",
                // not sure whether their conditions are evaluated with the semantics of the parser: refused
                "create resource group ds_rg to (user = 'u') with ('cpu_weight' = '1', 'type' = 'normal')",
                "create datacache rule default_catalog.test.t0 where v1 = 1 priority = -1")
                .map(sql -> (Executable) () -> assertRefusedWithHint(sql)));
    }

    /**
     * ALTER MATERIALIZED VIEW: only the clauses that hold no expression, query or property text keep the downgrade;
     * the others are refused, among them SET (...), whose partition_retention_condition the partition TTL scheduler
     * evaluates later to drop partitions (default refused for a clause added later).
     */
    @Test
    public void testAlterMaterializedViewKeepsOnlyClausesWithoutExpressions() {
        Assertions.assertAll(Stream.of("alter materialized view ds_mv rename ds_mv_2",
                        "alter materialized view ds_mv active", "alter materialized view ds_mv inactive",
                        "alter materialized view ds_mv swap with ds_mv_3", "alter materialized view ds_mv drop column c")
                .map(sql -> (Executable) () -> assertStillDowngraded(sql)));
    }

    /**
     * A bare word is the value of a system variable as text (SetStmtAnalyzer: a SlotRef is its name), so it keeps the
     * downgrade; a qualified name, another variable, a function, an operator and a subquery are refused.
     */
    @Test
    public void testSetOfABareWordIsStillDowngraded() {
        Assertions.assertAll(Stream.of("set session sql_dialect = starrocks", "set global sql_dialect = starrocks",
                        "set @@sql_dialect = starrocks", "set @@session.sql_dialect = starrocks",
                        "set session autocommit = OFF", "set session autocommit = OFF, session sql_dialect = starrocks",
                        "set session sql_dialect = `starrocks`")
                .map(sql -> (Executable) () -> assertStillDowngraded(sql)));
        Assertions.assertAll(Stream.of("set session sql_dialect = a.starrocks",
                        "set session sql_dialect = @@sql_mode", "set session query_timeout = abs(-1)",
                        "set session query_timeout = 60 * 10")
                .map(sql -> (Executable) () -> assertRefusedWithHint(sql)));
        assertNotDowngraded("set session query_timeout = (select 1)");
    }

    /**
     * CANCEL LOAD / EXPORT / COMPACTION keep the downgrade although they have a WHERE clause: their analyzers accept
     * only {@code <column> = <literal>} and refuse any other predicate before anything runs.
     */
    @Test
    public void testCancelStatementsAcceptOnlyALiteralCondition() {
        Assertions.assertAll(Stream.of("cancel load from test where label = concat('a', 'b')",
                        "cancel load from test where label = 'a' and label = 'b'",
                        "cancel export from test where queryid = upper('x')",
                        "cancel compaction where txn_id = 1 + 1")
                .map(sql -> (Executable) () -> {
                    StatementBase statement = assertStillDowngraded(sql).get(0);
                    RuntimeException e = Assertions.assertThrows(RuntimeException.class,
                            () -> Analyzer.analyze(statement, connectContext), sql);
                    Assertions.assertTrue(e.getMessage().contains("Where clause should"), sql + ": " + e.getMessage());
                }));
    }

    // ------------------------------------------------------------- decisions of 2026-11-28 (phase 2)

    /** Statements that run or hold a query, a write or a stored expression: refused although they are not DML. */
    @Test
    public void testStatementsDecidedAsQueriesOrWritesAreNotDowngraded() {
        assertNotDowngraded("execute ds_s1");
        assertNotDowngraded("deallocate prepare ds_s1");
        assertNotDowngraded("export table t0 to 'hdfs://ds/export/'");
        assertNotDowngraded("translate trino select 1");
        assertNotDowngraded("call ds_catalog.system.ds_proc(1)");
        // a column of a materialized view computed by an expression with the StarRocks semantics
        assertRefusedWithHint("alter materialized view ds_mv add column c as sum(v1)");
        // an SQL function body is an expression read with the StarRocks semantics
        assertRefusedWithHint("create function ds_f(x bigint) returns x + 1");
    }

    /** Management statements decided as such: ADMIN EXECUTE, negative and other literals, a Java UDF. */
    @Test
    public void testStatementsDecidedAsManagementAreStillDowngraded() {
        assertStillDowngraded("set @ds_neg = -1");
        assertStillDowngraded("set @ds_s = 'x', query_timeout = 600");
        // since 2026-11-29 a system variable set to an expression is refused as well
        assertRefusedWithHint("set @ds_s = 'x', query_timeout = 60 * 10");
        assertStillDowngraded("analyze table t0");
        assertStillDowngraded("create function ds_jf(bigint) returns bigint properties (\"symbol\" = \"a.B\", "
                + "\"type\" = \"StarrocksJar\", \"file\" = \"http://ds/a.jar\")");
        assertStillDowngraded("admin execute on frontend 'out.append(1)'");
    }

    // ------------------------------------------------------------------------------------- variable reads

    /**
     * The one query that is still downgraded: it has no FROM, every select item is the read of a variable and it has
     * at most a literal LIMIT, so no semantics of the StarRocks parser can change its result. JDBC clients and
     * tools send such queries, and the Spark grammar has no @@name or @name.
     */
    @Test
    public void testReadingVariablesIsStillDowngraded() {
        Assertions.assertAll(Stream.of(
                "select @@autocommit",
                "select @@version_comment limit 1",
                "select @ds_read",
                "select @@session.sql_mode, @@global.query_timeout as t, @ds_read",
                "/* mysql-connector-j-8.0.33 */SELECT  @@session.auto_increment_increment AS auto_increment_increment, "
                        + "@@character_set_client AS character_set_client",
                "select @@autocommit from dual")
                .map(sql -> (Executable) () -> {
                    StatementBase statement = assertStillDowngraded(sql).get(0);
                    Assertions.assertTrue(statement instanceof QueryStatement, statement.getClass().getName());
                    Analyzer.analyze(statement, connectContext);
                }));
        Assertions.assertEquals(2, assertStillDowngraded("set @ds_read = 1; select @ds_read").size());
    }

    /** Anything beyond a variable read stays a query: refused, and without the hint to the StarRocks dialect. */
    @Test
    public void testAQueryThatDoesMoreThanReadVariablesIsNotDowngraded() {
        Assertions.assertAll(Stream.of(
                "select @@autocommit, 1",
                "select @@autocommit, length('中文')",
                "select @@autocommit + 1",
                "select concat(@@version_comment, 'a')",
                "select @@autocommit || @ds_read",
                "select @ds_read[1]",
                "select (select @@autocommit)",
                "select @@autocommit from t0",
                "select @@autocommit from (select [10, 20][1]) x",
                "select @@autocommit from (values (1), (2)) x",
                "select @@autocommit where length('中文') = 2",
                "select @@autocommit group by 1",
                "select @@autocommit having true",
                "select @@autocommit order by length('中文')",
                "select distinct @@autocommit",
                "select @@autocommit limit 1, 1",
                "select @@autocommit limit @ds_read",
                "with c as (select [1, 2][1]) select @@autocommit",
                "select @@autocommit union all select @@autocommit",
                "select /*+ SET_VAR(query_timeout=300) */ @@query_timeout",
                "explain select @@autocommit",
                "trace times select @@autocommit",
                "select @@autocommit into outfile 'hdfs://ds/export/'",
                "select @@autocommit; select 1",
                "select @@autocommit; insert into t0 select [1, 2][1], 2, 3")
                .map(sql -> (Executable) () -> assertNotDowngraded(sql)));
    }

    @Test
    public void testReadingVariablesNeedsTheDowngrade() {
        connectContext.getSessionVariable().setEnableDialectDowngrade(false);
        Assertions.assertThrows(RuntimeException.class,
                () -> SqlParser.parse("select @@autocommit", connectContext.getSessionVariable()));
    }

    // ------------------------------------------------------------------------------------------- guards

    /** Without the downgrade nothing falls back, as before: a management statement fails too. */
    @Test
    public void testWithoutTheDowngradeNothingFallsBack() {
        connectContext.getSessionVariable().setEnableDialectDowngrade(false);
        for (String sql : new String[] {"show processlist", "set global query_timeout = 100",
                "select v1 from t0 limit 0, 10", "create materialized view ds_mv3 distributed by hash(v1) buckets 1 "
                        + "refresh deferred manual as select v1 from t0"}) {
            Assertions.assertThrows(RuntimeException.class,
                    () -> SqlParser.parse(sql, connectContext.getSessionVariable()), sql);
        }
    }

    /** The Trino dialect keeps its own downgrade for every statement, queries and writes included. */
    @Test
    public void testTrinoDialectIsUnchanged() {
        SessionVariable sessionVariable = connectContext.getSessionVariable();
        sessionVariable.setSqlDialect("trino");
        sessionVariable.setEnableDialectDowngrade(true);
        List<StatementBase> query = SqlParser.parse("select v1 from t0 limit 0, 10", sessionVariable);
        Assertions.assertTrue(query.get(0) instanceof QueryStatement, query.get(0).getClass().getName());
        List<StatementBase> insert = SqlParser.parse("insert into t0 select v1, v2, v3 from t0 limit 0, 10",
                sessionVariable);
        Assertions.assertTrue(insert.get(0) instanceof InsertStmt, insert.get(0).getClass().getName());
        Assertions.assertEquals(2, SqlParser.parse("select 1; select v1 from t0 limit 0, 10", sessionVariable)
                .size());
        // a definition in the StarRocks syntax keeps the Trino downgrade, and no error carries the Spark hint
        List<StatementBase> ddl = SqlParser.parse("create table ds_trino (k int) duplicate key(k) "
                + "distributed by hash(k) buckets 1 properties ('replication_num' = '1')", sessionVariable);
        Assertions.assertTrue(ddl.get(0) instanceof CreateTableStmt, ddl.get(0).getClass().getName());
        RuntimeException e = Assertions.assertThrows(RuntimeException.class,
                () -> SqlParser.parse("select 1 from t0 where v1 = =", sessionVariable));
        Assertions.assertFalse(e.getMessage().contains(SparkDowngradeScope.STARROCKS_DIALECT_HINT), e.getMessage());
    }

    @Test
    public void testStarRocksDialectIsUnchanged() {
        SessionVariable sessionVariable = connectContext.getSessionVariable();
        sessionVariable.setSqlDialect("StarRocks");
        Assertions.assertEquals(2, SqlParser.parse("select [10, 20][1]; insert into t0 select v1, v2, v3 from t0 "
                + "limit 0, 10", sessionVariable).size());
    }

    /**
     * The SQL the engine writes itself (MV refresh, internal INSERT, SPM, ...) is parsed with the StarRocks parser
     * in a Spark session (SqlParser#parseInternal), not through the Spark dialect: the rule does not reach it.
     */
    @Test
    public void testInternalSqlOfASparkSessionStillParses() {
        SessionVariable sessionVariable = connectContext.getSessionVariable();
        StatementBase insert = SqlParser.parseInternal("insert into t0 select v1, v2, v3 from t0 limit 0, 10",
                sessionVariable).get(0);
        Assertions.assertTrue(insert instanceof InsertStmt, insert.getClass().getName());
        Assertions.assertEquals(ParsedDialect.STARROCKS, insert.getParsedDialect());
        StatementBase query = SqlParser.parseInternal("select [10, 20][1]", sessionVariable).get(0);
        Assertions.assertTrue(query instanceof QueryStatement, query.getClass().getName());
    }
}
