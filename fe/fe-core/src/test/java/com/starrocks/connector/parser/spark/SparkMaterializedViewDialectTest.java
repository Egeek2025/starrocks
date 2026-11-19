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
import com.starrocks.catalog.MaterializedView;
import com.starrocks.common.util.UUIDUtil;
import com.starrocks.server.GlobalStateMgr;
import com.starrocks.sql.StatementPlanner;
import com.starrocks.sql.analyzer.Analyzer;
import com.starrocks.sql.analyzer.SemanticException;
import com.starrocks.sql.ast.CreateMaterializedViewStatement;
import com.starrocks.sql.ast.CreateMaterializedViewStmt;
import com.starrocks.sql.ast.ParsedDialect;
import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.ExprToSql;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.IntLiteral;
import com.starrocks.sql.optimizer.dump.QueryDumpInfo;
import com.starrocks.sql.parser.SqlParser;
import com.starrocks.thrift.TExplainLevel;
import com.starrocks.type.ScalarType;
import com.starrocks.type.Type;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Phase 2 batch 7, R2 (batch7-fixes.md, audit-b7-fixes.md section 2): a materialized view created in a Spark session
 * analyzes its query in the Spark dialect with the ANSI setting of that moment, and stores the StarRocks SQL of the
 * analyzed query, so a refresh in a LEGACY or an ANSI session runs the same frozen definition. The DDL options keep
 * the StarRocks syntax. Before the fix the statement fell back to the StarRocks parser as a whole and the avg of a
 * DECIMAL(7,2) was the native one with 8 fractional digits (audit-b6-sum.md R-11; Spark: decimal(11,6)).
 */
public class SparkMaterializedViewDialectTest extends SparkTestBase {

    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
        starRocksAssert.withTable("CREATE TABLE `b7_mv_t` (\n"
                + "  `k` int NULL,\n"
                + "  `v` decimal(7, 2) NULL,\n"
                + "  `a` int NULL\n"
                + ") ENGINE=OLAP\n"
                + "DUPLICATE KEY(`k`)\n"
                + "DISTRIBUTED BY HASH(`k`) BUCKETS 1\n"
                + "PROPERTIES (\"replication_num\" = \"1\");");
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

    private static MaterializedView createMv(String name, String query) throws Exception {
        String sql = "create materialized view " + name + " distributed by hash(k) buckets 1 "
                + "refresh deferred manual properties (\"replication_num\" = \"1\") as " + query;
        CreateMaterializedViewStatement statement = (CreateMaterializedViewStatement) SqlParser.parse(sql,
                connectContext.getSessionVariable()).get(0);
        Analyzer.analyze(statement, connectContext);
        GlobalStateMgr.getCurrentState().getLocalMetastore().createMaterializedView(statement);
        return (MaterializedView) GlobalStateMgr.getCurrentState().getLocalMetastore().getTable("test", name);
    }

    private static void dropMv(String name) throws Exception {
        connectContext.getSessionVariable().setSqlDialect("StarRocks");
        starRocksAssert.dropMaterializedView(name);
    }

    /**
     * The verbose plan of the stored definition as the refresh reads it: the internal SQL is parsed by the StarRocks
     * parser whatever the session (SqlParser#parseInternal, MVRefreshProcessor#generateInsertAst), and analyzed and
     * planned in the session of the refresh.
     */
    private static String refreshPlan(MaterializedView mv) throws Exception {
        connectContext.setQueryId(UUIDUtil.genUUID());
        connectContext.setExecutionId(UUIDUtil.toTUniqueId(connectContext.getQueryId()));
        connectContext.setDumpInfo(new QueryDumpInfo(connectContext));
        StatementBase query = SqlParser.parseInternal(mv.getViewDefineSql(), connectContext.getSessionVariable()).get(0);
        return StatementPlanner.plan(query, connectContext).getExplainString(TExplainLevel.VERBOSE);
    }

    /** The output expressions of the stored definition, parsed and analyzed as the refresh does. */
    private static List<Expr> refreshOutputs(MaterializedView mv) {
        StatementBase query = SqlParser.parseInternal(mv.getViewDefineSql(), connectContext.getSessionVariable()).get(0);
        Analyzer.analyze(query, connectContext);
        return ((SelectRelation) ((QueryStatement) query).getQueryRelation()).getOutputExpression();
    }

    private static FunctionCallExpr findCall(List<Expr> exprs, String name) {
        List<Expr> calls = new ArrayList<>();
        for (Expr expr : exprs) {
            expr.collect((Expr e) -> e instanceof FunctionCallExpr && ((FunctionCallExpr) e).getFunctionName()
                    .equalsIgnoreCase(name), calls);
        }
        return calls.isEmpty() ? null : (FunctionCallExpr) calls.get(0);
    }

    private static void assertDecimal(Type type, int precision, int scale) {
        Assertions.assertTrue(type.isDecimalV3(), type.toSql());
        Assertions.assertEquals(precision, ((ScalarType) type).getScalarPrecision(), type.toSql());
        Assertions.assertEquals(scale, ((ScalarType) type).getScalarScale(), type.toSql());
    }

    @Test
    public void testSparkSessionAnalyzesTheQueryInTheSparkDialect() throws Exception {
        useSpark(false);
        MaterializedView mv = createMv("mv_b7_avg", "select k, sum(v) s, avg(v) a from b7_mv_t group by k");
        try {
            // Spark: sum(DECIMAL(7,2)) is decimal(17,2), avg is decimal(11,6) (sum-pushdown/spark-expected.md)
            assertDecimal(mv.getColumn("s").getType(), 17, 2);
            assertDecimal(mv.getColumn("a").getType(), 11, 6);
            String definition = mv.getViewDefineSql().toLowerCase(Locale.ROOT);
            Assertions.assertTrue(definition.contains("spark_decimal_check("), definition);
            Assertions.assertTrue(definition.contains("spark_decimal_divide("), definition);
            // the original definition is the StarRocks SQL as well: it is parsed again in the StarRocks dialect
            Assertions.assertEquals(mv.getViewDefineSql(), mv.getOriginalViewDefineSql());
            // the refresh in either session runs the stored Spark form
            for (boolean ansi : new boolean[] {false, true}) {
                useSpark(ansi);
                String plan = refreshPlan(mv);
                Assertions.assertTrue(plan.contains("spark_decimal_divide"), plan);
                Assertions.assertTrue(plan.contains("DECIMAL128(11,6)") || plan.contains("DECIMAL64(11,6)"), plan);
            }
        } finally {
            dropMv("mv_b7_avg");
        }
    }

    @Test
    public void testAnsiMaterializedViewStaysAnsiInALegacyRefresh() throws Exception {
        useSpark(true);
        MaterializedView mv = createMv("mv_b7_ansi", "select k, 10 div a d, nvl('1', 1) c from b7_mv_t");
        try {
            // ANSI: nvl('1', 1) is bigint (batch5b-T5.md section 6, rows 6 and 7: string without ANSI)
            Assertions.assertTrue(mv.getColumn("c").getType().isBigint(), mv.getColumn("c").getType().toSql());
            String definition = mv.getViewDefineSql().toLowerCase(Locale.ROOT);
            Assertions.assertTrue(definition.contains("spark_int_divide("), definition);
            Assertions.assertTrue(definition.contains(", 1)"), "the ANSI eval_mode constant is missing: " + definition);
            // a LEGACY session refreshes with the ANSI division. The refresh reads the stored StarRocks SQL
            // (MaterializedView#getTaskDefinition: getMVQueryDefinedSql, the viewDefineSql), never the original
            // text; analyzed in the LEGACY session, its spark_int_divide keeps the eval_mode constant 1 (ANSI)
            useSpark(false);
            FunctionCallExpr divide = findCall(refreshOutputs(mv), FunctionSet.SPARK_INT_DIVIDE);
            Assertions.assertNotNull(divide, mv.getViewDefineSql());
            Expr mode = divide.getChild(divide.getChildren().size() - 1);
            Assertions.assertTrue(mode instanceof IntLiteral && ((IntLiteral) mode).getLongValue() == 1,
                    "the ANSI eval_mode constant is not the last argument: " + ExprToSql.toSql(divide));
            Assertions.assertTrue(refreshPlan(mv).contains("spark_int_divide"), mv.getViewDefineSql());
        } finally {
            dropMv("mv_b7_ansi");
        }
    }

    @Test
    public void testLegacyMaterializedViewStaysLegacyInAnAnsiSession() throws Exception {
        useSpark(false);
        MaterializedView mv = createMv("mv_b7_legacy", "select k, nvl('1', 1) c from b7_mv_t");
        try {
            Assertions.assertTrue(mv.getColumn("c").getType().isStringType(), mv.getColumn("c").getType().toSql());
            Assertions.assertFalse(mv.getViewDefineSql().toLowerCase(Locale.ROOT).contains("bigint"),
                    mv.getViewDefineSql());
        } finally {
            dropMv("mv_b7_legacy");
        }
    }

    @Test
    public void testTheOptionsKeepTheStarRocksSyntax() throws Exception {
        useSpark(false);
        String sql = "create materialized view mv_b7_options distributed by hash(k) buckets 2 "
                + "refresh deferred manual properties (\"replication_num\" = \"1\") "
                + "as select k, avg(v) a from b7_mv_t group by k";
        CreateMaterializedViewStatement statement = (CreateMaterializedViewStatement) SqlParser.parse(sql,
                connectContext.getSessionVariable()).get(0);
        Assertions.assertEquals(ParsedDialect.SPARK, statement.getParsedDialect());
        Assertions.assertEquals("1", statement.getProperties().get("replication_num"));
        Assertions.assertNotNull(statement.getDistributionDesc());
        Assertions.assertNotNull(statement.getRefreshSchemeDesc());
    }

    // batch 8, R2 (decision D4 of batch8-closure.md): the three forms that kept the StarRocks query silently raise
    private static final String SYNC_MV = "create materialized view mv_b8_sync as select k, sum(v) from b7_mv_t "
            + "group by k";
    private static final String INCREMENTAL_MV = "create materialized view mv_b8_incr distributed by hash(k) "
            + "buckets 1 refresh deferred manual properties (\"replication_num\" = \"1\", "
            + "\"refresh_mode\" = \"incremental\") as select k, sum(v) s from b7_mv_t group by k";
    // the join hint in brackets is StarRocks syntax the Spark parser cannot read
    private static final String UNPARSED_MV = "create materialized view mv_b8_unparsed distributed by hash(k) "
            + "buckets 1 refresh deferred manual properties (\"replication_num\" = \"1\") as select t1.k, t1.v "
            + "from b7_mv_t t1 join [broadcast] b7_mv_t t2 on t1.k = t2.k";

    private static SemanticException parseFails(String sql) {
        return Assertions.assertThrows(SemanticException.class,
                () -> SqlParser.parse(sql, connectContext.getSessionVariable()));
    }

    @Test
    public void testSparkSessionRejectsASynchronousMaterializedView() {
        for (boolean ansi : new boolean[] {false, true}) {
            useSpark(ansi);
            String message = parseFails(SYNC_MV).getMessage();
            Assertions.assertTrue(message.contains("A synchronous materialized view is not supported in the Spark "
                    + "dialect"), message);
            Assertions.assertTrue(message.contains("REFRESH") && message.contains("sql_dialect = 'starrocks'"),
                    message);
        }
    }

    @Test
    public void testSparkSessionRejectsAnIncrementalRefresh() {
        for (String mode : new String[] {"incremental", "INCREMENTAL", "auto"}) {
            useSpark(false);
            String message = parseFails(INCREMENTAL_MV.replace("incremental", mode)).getMessage();
            Assertions.assertTrue(message.contains("refresh_mode = '" + mode + "' is not supported in the Spark "
                    + "dialect"), message);
            Assertions.assertTrue(message.contains("'pct'") && message.contains("sql_dialect = 'starrocks'"),
                    message);
        }
        // pct keeps the Spark analysis of batch 7
        StatementBase statement = SqlParser.parse(INCREMENTAL_MV.replace("incremental", "pct"),
                connectContext.getSessionVariable()).get(0);
        Assertions.assertEquals(ParsedDialect.SPARK, ((CreateMaterializedViewStatement) statement).getParsedDialect());
    }

    @Test
    public void testSparkSessionRejectsAQueryTheSparkParserCannotRead() {
        useSpark(true);
        String message = parseFails(UNPARSED_MV).getMessage();
        Assertions.assertTrue(message.contains("the Spark parser cannot read it"), message);
        Assertions.assertTrue(message.contains("Write the query in Spark SQL")
                && message.contains("sql_dialect = 'starrocks'"), message);
    }

    @Test
    public void testNativeSessionParsesTheThreeFormsAsBefore() {
        connectContext.getSessionVariable().setSqlDialect("StarRocks");
        Assertions.assertTrue(SqlParser.parse(SYNC_MV, connectContext.getSessionVariable()).get(0)
                instanceof CreateMaterializedViewStmt);
        for (String sql : new String[] {INCREMENTAL_MV, UNPARSED_MV}) {
            StatementBase statement = SqlParser.parse(sql, connectContext.getSessionVariable()).get(0);
            Assertions.assertTrue(statement instanceof CreateMaterializedViewStatement, sql);
            Assertions.assertNotEquals(ParsedDialect.SPARK,
                    ((CreateMaterializedViewStatement) statement).getParsedDialect(), sql);
        }
    }

    @Test
    public void testNativeSessionMaterializedViewIsUnchanged() throws Exception {
        connectContext.getSessionVariable().setSqlDialect("StarRocks");
        MaterializedView mv = createMv("mv_b7_native", "select k, avg(v) a from b7_mv_t group by k");
        try {
            // the native avg of a DECIMAL(7,2) has 8 fractional digits (audit-b6-sum.md R-11, 1.66666667)
            Assertions.assertEquals(8, ((ScalarType) mv.getColumn("a").getType()).getScalarScale(),
                    mv.getColumn("a").getType().toSql());
            Assertions.assertFalse(mv.getViewDefineSql().toLowerCase(Locale.ROOT).contains("spark_"),
                    mv.getViewDefineSql());
        } finally {
            dropMv("mv_b7_native");
        }
    }
}
