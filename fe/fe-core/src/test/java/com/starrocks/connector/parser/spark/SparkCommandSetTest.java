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

import com.starrocks.common.DdlException;
import com.starrocks.qe.SessionVariable;
import com.starrocks.qe.SetExecutor;
import com.starrocks.qe.SparkConfMapper;
import com.starrocks.qe.SqlModeHelper;
import com.starrocks.sql.ast.ParsedDialect;
import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.SetStmt;
import com.starrocks.sql.ast.ShowVariablesStmt;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.ast.SystemVariable;
import com.starrocks.sql.ast.expression.CastExpr;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.IntLiteral;
import com.starrocks.sql.ast.expression.StringLiteral;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.Collectors;

/**
 * SET / RESET of the Spark dialect and the mapping of Spark configurations.
 */
public class SparkCommandSetTest extends SparkTestBase {
    private long sqlMode;
    private String timeZone;
    private int queryTimeout;

    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
    }

    @BeforeEach
    public void saveSession() {
        SessionVariable sv = connectContext.getSessionVariable();
        sqlMode = sv.getSqlMode();
        timeZone = sv.getTimeZone();
        queryTimeout = sv.getQueryTimeoutS();
    }

    @AfterEach
    public void restoreSession() {
        SessionVariable sv = connectContext.getSessionVariable();
        sv.setSqlMode(sqlMode);
        sv.setTimeZone(timeZone);
        sv.setQueryTimeoutS(queryTimeout);
        sv.setSparkStrictConf(false);
        sv.setSparkAnsiEnabledRaw("default");
        sv.setSparkTimeParserPolicy("default");
        sv.setSparkVersion("3.5");
        sv.setSparkLegacySizeOfNull(true);
        sv.setSparkPartitionOverwriteMode("static");
    }

    private SparkSetStmt parseSet(String sql) {
        StatementBase stmt = parseOne(sql);
        Assertions.assertTrue(stmt instanceof SparkSetStmt, sql + " is " + stmt.getClass());
        Assertions.assertEquals(ParsedDialect.SPARK, stmt.getParsedDialect(), sql);
        return (SparkSetStmt) stmt;
    }

    /** Parses, analyzes and executes a SET statement the way StmtExecutor does. */
    private void executeSet(String sql) throws DdlException {
        StatementBase stmt = analyzeSuccess(sql);
        Assertions.assertTrue(stmt instanceof SetStmt, sql);
        new SetExecutor(connectContext, (SetStmt) stmt).execute();
    }

    private static List<String> variableNames(SetStmt stmt) {
        return stmt.getSetListItems().stream().map(v -> ((SystemVariable) v).getVariable())
                .collect(Collectors.toList());
    }

    @Test
    public void testMappedConfigurations() {
        Assertions.assertEquals(List.of(SessionVariable.TIME_ZONE),
                variableNames(parseSet("set spark.sql.session.timeZone=Asia/Shanghai")));
        Assertions.assertEquals(List.of(SessionVariable.SPARK_ANSI_ENABLED),
                variableNames(parseSet("set spark.sql.ansi.enabled = true")));
        Assertions.assertEquals(List.of(SessionVariable.SPARK_CASE_SENSITIVE),
                variableNames(parseSet("set spark.sql.caseSensitive=false")));
        Assertions.assertEquals(List.of(SessionVariable.SPARK_LEGACY_SIZE_OF_NULL),
                variableNames(parseSet("set spark.sql.legacy.sizeOfNull=false")));
        Assertions.assertEquals(List.of(SessionVariable.SPARK_PARTITION_OVERWRITE_MODE),
                variableNames(parseSet("set spark.sql.sources.partitionOverwriteMode=DYNAMIC")));
        Assertions.assertEquals(List.of(SessionVariable.BROADCAST_ROW_LIMIT),
                variableNames(parseSet("set spark.sql.autoBroadcastJoinThreshold=-1")));
        // the keys are case insensitive, quoted values lose their quotes
        SparkSetStmt tz = parseSet("SET SPARK.SQL.SESSION.TIMEZONE = 'UTC'");
        Assertions.assertEquals(List.of(SessionVariable.TIME_ZONE), variableNames(tz));
        Assertions.assertEquals("UTC", ((StringLiteral) ((SystemVariable) tz.getSetListItems().get(0))
                .getUnResolvedExpression()).getStringValue());
    }

    @Test
    public void testAbsorbedConfigurationsHaveNoVariable() {
        for (String conf : new String[] {"spark.executor.memory=4g", "spark.sql.adaptive.enabled=true",
                "spark.sql.shuffle.partitions=200", "spark.sql.files.maxPartitionBytes=128MB",
                "hive.exec.dynamic.partition.mode=nonstrict", "mapreduce.job.queuename=etl"}) {
            SparkSetStmt stmt = parseSet("set " + conf);
            Assertions.assertTrue(stmt.getSetListItems().isEmpty(), conf);
            Assertions.assertEquals(1, stmt.getNotices().size(), conf);
            Assertions.assertFalse(stmt.getNotices().get(0).isUnknownKey(), conf);
        }
        SparkSetStmt unknown = parseSet("set spark.some.unknown.key=1");
        Assertions.assertTrue(unknown.getSetListItems().isEmpty());
        Assertions.assertTrue(unknown.getNotices().get(0).isUnknownKey());
    }

    @Test
    public void testStarRocksVariablesPassThrough() {
        Assertions.assertEquals(List.of("query_timeout"), variableNames(parseSet("set query_timeout = 100")));
        Assertions.assertEquals(List.of("sql_dialect"), variableNames(parseSet("set sql_dialect = 'StarRocks'")));
        Assertions.assertEquals(List.of("enable_dialect_downgrade"),
                variableNames(parseSet("set enable_dialect_downgrade=false")));
    }

    @Test
    public void testStarRocksSyntaxFallsBack() {
        SparkStatementTestUtils.parseDowngraded("set global query_timeout = 100");
        SparkStatementTestUtils.parseDowngraded("set @a = 1");
        // a value computed by an expression is not downgraded (decision of 2026-11-29)
        SparkStatementTestUtils.assertRefusedWithHint("set query_timeout = 60 * 10");
    }

    @Test
    public void testRejectedConfigurations() {
        SparkStatementTestUtils.assertRejected("set spark.sql.caseSensitive=true", "caseSensitive");
        SparkStatementTestUtils.assertRejected("set spark.sql.ansi.enabled=maybe", "true or false");
        SparkStatementTestUtils.assertRejected("set spark.sql.sources.partitionOverwriteMode=foo", "STATIC or DYNAMIC");
    }

    @Test
    public void testSetWithoutValueAndWithoutKey() {
        Assertions.assertTrue(parseSet0("set") instanceof ShowVariablesStmt);
        Assertions.assertTrue(parseSet0("set -v") instanceof ShowVariablesStmt);
        ShowVariablesStmt show = (ShowVariablesStmt) parseSet0("set spark.sql.session.timeZone");
        Assertions.assertEquals(SessionVariable.TIME_ZONE, show.getPattern());
    }

    private static StatementBase parseSet0(String sql) {
        StatementBase stmt = parseOne(sql);
        Assertions.assertEquals(ParsedDialect.SPARK, stmt.getParsedDialect(), sql);
        return stmt;
    }

    @Test
    public void testSetTimeZone() throws Exception {
        executeSet("set time zone 'Asia/Tokyo'");
        Assertions.assertEquals("Asia/Tokyo", connectContext.getSessionVariable().getTimeZone());
        executeSet("set spark.sql.session.timeZone=UTC");
        Assertions.assertEquals("UTC", connectContext.getSessionVariable().getTimeZone());
        SparkSetStmt local = parseSet("set time zone local");
        Assertions.assertEquals(List.of(SessionVariable.TIME_ZONE), variableNames(local));
    }

    @Test
    public void testExecuteMappedAndPassThroughVariables() throws Exception {
        executeSet("set spark.sql.legacy.sizeOfNull=false");
        Assertions.assertFalse(connectContext.getSessionVariable().getSparkLegacySizeOfNullRaw());
        executeSet("set spark.sql.sources.partitionOverwriteMode=dynamic");
        Assertions.assertEquals("dynamic", connectContext.getSessionVariable().getSparkPartitionOverwriteMode());
        executeSet("set query_timeout = 123");
        Assertions.assertEquals(123, connectContext.getSessionVariable().getQueryTimeoutS());
        executeSet("reset spark.sql.legacy.sizeOfNull");
        Assertions.assertTrue(connectContext.getSessionVariable().getSparkLegacySizeOfNullRaw());
    }

    /**
     * T1 of phase 2 batch 3: {@code spark.sql.ansi.enabled} and the Spark session variable
     * {@code spark_ansi_enabled} are the same switch. Neither of them changes the sql_mode bits any more; the
     * ANSI behaviour comes from the {@code spark_*} functions the analyzer generates, so both spellings have to
     * rewrite {@code 1/0} the same way. The backend raises {@code [DIVIDE_BY_ZERO]} for that call; the
     * {@code ansi_errors} diff probe asserts the text end to end, while this test asserts the FE rewrite and
     * that the session state the backend used to read (the sql_mode bits) is left untouched.
     */
    @Test
    public void testAnsiModeSetsSqlModeBits() throws Exception {
        long bits = SqlModeHelper.MODE_ERROR_IF_OVERFLOW | SqlModeHelper.MODE_ERROR_FOR_DIVISION_BY_ZERO;
        long maskBefore = connectContext.getSessionVariable().getSqlMode() & bits;
        for (String setTrue : new String[] {"set spark.sql.ansi.enabled=true", "set spark_ansi_enabled=true"}) {
            executeSet(setTrue);
            SessionVariable sv = connectContext.getSessionVariable();
            Assertions.assertTrue(SparkSemantics.of(sv).ansi(), setTrue);
            Assertions.assertEquals("true", sv.getSparkAnsiEnabledRaw(), setTrue);
            Assertions.assertEquals(maskBefore, sv.getSqlMode() & bits,
                    setTrue + " must not change the sql_mode bits");
            FunctionCallExpr divide = findFunction(firstOutput("select 1/0"), "spark_divide");
            Assertions.assertNotNull(divide, setTrue + " did not rewrite 1/0 to spark_divide");
            Assertions.assertEquals(SparkEvalMode.ANSI.code(), evalMode(divide),
                    setTrue + " did not use the ANSI eval_mode");
        }
        for (String setFalse : new String[] {"set spark.sql.ansi.enabled=false", "set spark_ansi_enabled=false"}) {
            executeSet(setFalse);
            SessionVariable sv = connectContext.getSessionVariable();
            Assertions.assertFalse(SparkSemantics.of(sv).ansi(), setFalse);
            Assertions.assertEquals("false", sv.getSparkAnsiEnabledRaw(), setFalse);
            Assertions.assertEquals(maskBefore, sv.getSqlMode() & bits,
                    setFalse + " must not change the sql_mode bits");
            FunctionCallExpr divide = findFunction(firstOutput("select 1/0"), "spark_divide");
            Assertions.assertNotNull(divide, setFalse + " did not rewrite 1/0 to spark_divide");
            Assertions.assertEquals(SparkEvalMode.LEGACY.code(), evalMode(divide),
                    setFalse + " did not use the LEGACY eval_mode");
        }
    }

    /** The expression of the first output column, after the analysis. */
    private static Expr firstOutput(String sql) {
        StatementBase statement = analyzeSuccess(sql);
        SelectRelation relation = (SelectRelation) ((QueryStatement) statement).getQueryRelation();
        return relation.getOutputExpression().get(0);
    }

    private static FunctionCallExpr findFunction(Expr root, String name) {
        if (root instanceof FunctionCallExpr && name.equalsIgnoreCase(((FunctionCallExpr) root).getFunctionName())) {
            return (FunctionCallExpr) root;
        }
        for (Expr child : root.getChildren()) {
            FunctionCallExpr found = findFunction(child, name);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    /** The constant eval_mode argument of a Spark function: the last argument. */
    private static long evalMode(FunctionCallExpr call) {
        Expr mode = call.getChild(call.getChildren().size() - 1);
        // the argument is TINYINT or INT in the function signature, so the analyzer may wrap it in a cast
        while (mode instanceof CastExpr) {
            mode = mode.getChild(0);
        }
        Assertions.assertTrue(mode instanceof IntLiteral,
                "the last argument of " + call.getFunctionName() + " is not a constant: "
                        + mode.getClass().getName());
        return ((IntLiteral) mode).getLongValue();
    }

    @Test
    public void testAbsorbedConfigurationLeavesNotice() throws Exception {
        SparkSetStmt stmt = parseSet("set spark.executor.memory=4g");
        Assertions.assertEquals(1, stmt.getNotices().size());
        Assertions.assertTrue(stmt.getNotices().get(0).getMessage().contains("spark.executor.memory"),
                stmt.getNotices().get(0).getMessage());
        // the 4.1 line has no SHOW WARNINGS sink; executing the statement must still be a harmless no-op
        executeSet("set spark.executor.memory=4g");
    }

    @Test
    public void testStrictConfigurationRejectsUnknownKeys() throws Exception {
        executeSet("set spark.some.unknown.key=1");
        executeSet("set spark_strict_conf = true");
        DdlException e = Assertions.assertThrows(DdlException.class, () -> executeSet("set spark.some.unknown.key=1"));
        Assertions.assertTrue(e.getMessage().contains("spark.some.unknown.key"), e.getMessage());
        // a key that is known to be harmless is still accepted
        executeSet("set spark.executor.memory=4g");
    }

    @Test
    public void testReset() {
        SparkSetStmt reset = parseSet("reset spark.sql.session.timeZone");
        Assertions.assertEquals(List.of(SessionVariable.TIME_ZONE), variableNames(reset));
        Assertions.assertNull(((SystemVariable) reset.getSetListItems().get(0)).getUnResolvedExpression());
        Assertions.assertEquals(Boolean.FALSE, parseSet("reset spark.sql.ansi.enabled").getAnsiMode());
        Assertions.assertTrue(parseSet("reset spark.executor.memory").getSetListItems().isEmpty());
        SparkStatementTestUtils.assertRejected("reset", "RESET");
    }

    @Test
    public void testConfMapperKeys() {
        Assertions.assertTrue(SparkConfMapper.isConfKey("spark.sql.x"));
        Assertions.assertFalse(SparkConfMapper.isConfKey("query_timeout"));
        Assertions.assertEquals("query_timeout", SparkConfMapper.variableOf("query_timeout"));
        Assertions.assertEquals(SessionVariable.TIME_ZONE, SparkConfMapper.variableOf("spark.sql.session.timeZone"));
        Assertions.assertNull(SparkConfMapper.variableOf("spark.executor.memory"));
        Assertions.assertEquals(Boolean.TRUE, SparkConfMapper.set("spark.sql.ansi.enabled", "TRUE").getAnsiMode());
        Assertions.assertEquals(1, SparkConfMapper.set("spark.sql.autoBroadcastJoinThreshold", "10485760")
                .getNotices().size());
    }

    // ------------------------------------ spark_version, spark_ansi_enabled, spark_time_parser_policy -------------

    @Test
    public void testSparkVersionAcceptsTheTwoVersions() throws Exception {
        Assertions.assertEquals("3.5", connectContext.getSessionVariable().getSparkVersion());
        executeSet("set spark_version = '4.2'");
        Assertions.assertEquals("4.2", connectContext.getSessionVariable().getSparkVersion());
        Assertions.assertTrue(SparkSemantics.of(connectContext.getSessionVariable()).isV42());
        executeSet("set spark_version = '3.5'");
        Assertions.assertEquals("3.5", connectContext.getSessionVariable().getSparkVersion());
        // the unquoted decimal literal is the same value
        executeSet("set spark_version = 4.2");
        Assertions.assertEquals("4.2", connectContext.getSessionVariable().getSparkVersion());
    }

    @Test
    public void testSparkVersionRejectsOtherValues() {
        for (String value : new String[] {"'5.0'", "'4.1'", "'3.5.2'", "'4'", "'latest'", "''"}) {
            analyzeFail("set spark_version = " + value, "spark_version must be one of 3.5, 4.2");
        }
        // the Spark conf form of the version does not exist: it is a configuration of the cluster
        Assertions.assertEquals("3.5", connectContext.getSessionVariable().getSparkVersion());
    }

    @Test
    public void testSparkAnsiEnabledIsAThreeStateVariable() throws Exception {
        SessionVariable sv = connectContext.getSessionVariable();
        Assertions.assertEquals("default", sv.getSparkAnsiEnabledRaw());
        // the old spelling of the variable (a boolean) is still valid, and the value is stored in lower case
        executeSet("set spark_ansi_enabled = true");
        Assertions.assertEquals("true", sv.getSparkAnsiEnabledRaw());
        executeSet("set spark_ansi_enabled = 'FALSE'");
        Assertions.assertEquals("false", sv.getSparkAnsiEnabledRaw());
        executeSet("set spark_ansi_enabled = 'Default'");
        Assertions.assertEquals("default", sv.getSparkAnsiEnabledRaw());
        analyzeFail("set spark_ansi_enabled = 'maybe'", "spark_ansi_enabled must be one of default, true, false");
        analyzeFail("set spark_ansi_enabled = 2", "spark_ansi_enabled must be one of default, true, false");
        // the Spark conf maps to the same variable and RESET goes back to default, not to false
        executeSet("set spark.sql.ansi.enabled=true");
        Assertions.assertEquals("true", sv.getSparkAnsiEnabledRaw());
        executeSet("reset spark.sql.ansi.enabled");
        Assertions.assertEquals("default", sv.getSparkAnsiEnabledRaw());
    }

    @Test
    public void testSparkAnsiDefaultFollowsTheVersion() throws Exception {
        SessionVariable sv = connectContext.getSessionVariable();
        Assertions.assertFalse(SparkSemantics.of(sv).ansi());
        executeSet("set spark_version = '4.2'");
        Assertions.assertTrue(SparkSemantics.of(sv).ansi());
        executeSet("set spark.sql.ansi.enabled=false");
        Assertions.assertFalse(SparkSemantics.of(sv).ansi(), "an explicit value wins over the version");
    }

    @Test
    public void testTimeParserPolicyConfigurationMapsToTheVariable() throws Exception {
        SessionVariable sv = connectContext.getSessionVariable();
        Assertions.assertEquals(List.of(SessionVariable.SPARK_TIME_PARSER_POLICY),
                variableNames(parseSet("set spark.sql.legacy.timeParserPolicy=LEGACY")));
        Assertions.assertEquals(SessionVariable.SPARK_TIME_PARSER_POLICY,
                SparkConfMapper.variableOf("spark.sql.legacy.timeParserPolicy"));
        Assertions.assertEquals("default", sv.getSparkTimeParserPolicy());
        executeSet("set spark.sql.legacy.timeParserPolicy=LEGACY");
        Assertions.assertEquals("LEGACY", sv.getSparkTimeParserPolicy());
        Assertions.assertEquals(SparkSemantics.TimeParserPolicy.LEGACY,
                SparkSemantics.of(sv).timeParserPolicy());
        // the value is case insensitive, as in Spark, and stored in upper case
        executeSet("set spark.sql.legacy.timeParserPolicy='corrected'");
        Assertions.assertEquals("CORRECTED", sv.getSparkTimeParserPolicy());
        executeSet("reset spark.sql.legacy.timeParserPolicy");
        Assertions.assertEquals("default", sv.getSparkTimeParserPolicy());
        // it is not an absorbed configuration any more: no "ignored" notice for a valid value
        Assertions.assertTrue(parseSet("set spark.sql.legacy.timeParserPolicy=CORRECTED").getNotices().isEmpty());
    }

    @Test
    public void testTimeParserPolicyVariableValues() throws Exception {
        SessionVariable sv = connectContext.getSessionVariable();
        for (String value : new String[] {"LEGACY", "CORRECTED", "EXCEPTION"}) {
            executeSet("set spark_time_parser_policy = '" + value.toLowerCase() + "'");
            Assertions.assertEquals(value, sv.getSparkTimeParserPolicy());
        }
        executeSet("set spark_time_parser_policy = 'DEFAULT'");
        Assertions.assertEquals("default", sv.getSparkTimeParserPolicy());
        analyzeFail("set spark_time_parser_policy = 'sometimes'",
                "spark_time_parser_policy must be one of default, LEGACY, CORRECTED, EXCEPTION");
        SparkStatementTestUtils.assertRejected("set spark.sql.legacy.timeParserPolicy=foo",
                "LEGACY, CORRECTED or EXCEPTION");
    }

    @Test
    public void testExceptionPolicyIsTreatedAsCorrectedWithANotice() throws Exception {
        // the 4.1 line has no SHOW WARNINGS sink, so the notice is logged by SparkSetStmt#beforeExecute
        SparkSetStmt conf = parseSet("set spark.sql.legacy.timeParserPolicy=EXCEPTION");
        Assertions.assertEquals(1, conf.getNotices().size());
        Assertions.assertTrue(conf.getNotices().get(0).getMessage().contains("treated as CORRECTED"),
                conf.getNotices().get(0).getMessage());
        Assertions.assertFalse(conf.getNotices().get(0).isUnknownKey());
        SparkSetStmt direct = parseSet("set spark_time_parser_policy = 'exception'");
        Assertions.assertEquals(1, direct.getNotices().size());
        // LEGACY and CORRECTED leave no notice
        Assertions.assertTrue(parseSet("set spark_time_parser_policy = 'LEGACY'").getNotices().isEmpty());
        executeSet("set spark.sql.legacy.timeParserPolicy=EXCEPTION");
        SessionVariable sv = connectContext.getSessionVariable();
        Assertions.assertEquals("EXCEPTION", sv.getSparkTimeParserPolicy());
        SparkSemantics semantics = SparkSemantics.of(sv);
        Assertions.assertEquals(SparkSemantics.TimeParserPolicy.EXCEPTION, semantics.requestedTimeParserPolicy());
        Assertions.assertEquals(SparkSemantics.TimeParserPolicy.CORRECTED, semantics.timeParserPolicy());
    }
}
