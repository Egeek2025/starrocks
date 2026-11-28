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
import com.starrocks.sql.ast.CreateMaterializedViewStatement;
import com.starrocks.sql.ast.InsertStmt;
import com.starrocks.sql.ast.ParsedDialect;
import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.parser.SqlParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static com.starrocks.connector.parser.spark.SparkStatementTestUtils.assertNotDowngraded;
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
 * off; a request of several statements fails as a whole when one of them is such a statement. A management statement
 * (SET of a system variable, SHOW, ADMIN, KILL, a DDL without a query) still falls back. CREATE MATERIALIZED VIEW keeps
 * the StarRocks reading of its options and the Spark parse of its query (SparkMaterializedViews).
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
        assertNotDowngraded("set @ds_v = 'a' || 'b'");
        assertNotDowngraded("set @ds_v = split('x,y,z', ',')[1]");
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
        assertNotDowngraded("set @ds_lit = 1; set @ds_v = 'a' || 'b'");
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

    /** The statements that stop working with the downgrade off (out-side-spark.txt) keep working with it on. */
    @Test
    public void testManagementStatementsAreStillDowngraded() {
        assertStillDowngraded("show processlist");
        assertStillDowngraded("show variables");
        assertStillDowngraded("admin show frontend config");
        assertStillDowngraded("show proc '/frontends'");
        assertStillDowngraded("set global query_timeout = 100");
        assertStillDowngraded("set query_timeout = 60 * 10");
        assertStillDowngraded("set @ds_lit = 1");
        assertStillDowngraded("kill 1");
        assertStillDowngraded("begin");
        // DDL without a query in the StarRocks syntax
        assertStillDowngraded("create table ds_ddl1 (k int) engine=olap duplicate key(k) "
                + "distributed by hash(k) buckets 1 properties ('replication_num' = '1')");
        assertStillDowngraded("alter table t0 set (\"replication_num\" = \"1\")");
        assertStillDowngraded("drop table if exists ds_none force");
    }

    /** The options keep the StarRocks syntax and the query is the Spark one, as before (SparkMaterializedViews). */
    @Test
    public void testAMaterializedViewAloneKeepsTheSparkQuery() {
        String sql = "create materialized view ds_mv2 distributed by hash(v1) buckets 1 "
                + "refresh deferred manual properties (\"replication_num\" = \"1\") as select v1, v2 from t0";
        StatementBase statement = SqlParser.parse(sql, connectContext.getSessionVariable()).get(0);
        Assertions.assertTrue(statement instanceof CreateMaterializedViewStatement, statement.getClass().getName());
        Assertions.assertEquals(ParsedDialect.SPARK, statement.getParsedDialect());
        Assertions.assertNotNull(((CreateMaterializedViewStatement) statement).getQueryStatement());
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
        assertNotDowngraded("alter materialized view ds_mv add column c as sum(v1)");
        // an SQL function body is an expression read with the StarRocks semantics
        assertNotDowngraded("create function ds_f(x bigint) returns x + 1");
    }

    /** Management statements decided as such: ADMIN EXECUTE, a negative literal for a user variable, a Java UDF. */
    @Test
    public void testStatementsDecidedAsManagementAreStillDowngraded() {
        assertStillDowngraded("set @ds_neg = -1");
        assertStillDowngraded("set @ds_s = 'x', query_timeout = 60 * 10");
        assertStillDowngraded("analyze table t0");
        assertStillDowngraded("create function ds_jf(bigint) returns bigint properties (\"symbol\" = \"a.B\", "
                + "\"type\" = \"StarrocksJar\", \"file\" = \"http://ds/a.jar\")");
        assertStillDowngraded("admin execute on frontend 'out.append(1)'");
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
