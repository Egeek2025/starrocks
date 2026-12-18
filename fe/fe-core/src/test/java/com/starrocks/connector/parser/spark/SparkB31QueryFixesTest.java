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
import com.starrocks.qe.SparkConfMapper;
import com.starrocks.sql.ast.JoinRelation;
import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.type.IntegerType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

/**
 * Batch 31 R1 (audit-b31-fix2.md): {@code range()} (P31-4) and NATURAL JOIN (P31-5), decided by Q2, and
 * spark.sql.legacy.ctePrecedencePolicy (P31-6, cte-nonlegacy / cte-legacy). Expected behaviour from the golden files
 * of SQLQueryTestSuite (table-valued-functions, subquery/in-subquery/in-joins, natural-join, cte-nonlegacy) of
 * Spark 3.5.2 and 4.2.0.
 */
public class SparkB31QueryFixesTest extends SparkTestBase {
    private String savedVersion;
    private String savedCtePolicy;

    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
    }

    @BeforeEach
    public void save() {
        SessionVariable sv = connectContext.getSessionVariable();
        savedVersion = sv.getSparkVersion();
        savedCtePolicy = sv.getSparkCtePrecedencePolicy();
    }

    @AfterEach
    public void restore() {
        SessionVariable sv = connectContext.getSessionVariable();
        sv.setSparkVersion(savedVersion);
        sv.setSparkCtePrecedencePolicy(savedCtePolicy);
    }

    private static SelectRelation select(String sql) {
        StatementBase statement = analyzeSuccess(sql);
        return (SelectRelation) ((QueryStatement) statement).getQueryRelation();
    }

    // ------------------------------------------------ P31-4 range ------------------------------------------------

    @Test
    public void rangeIsOneBigintColumnNamedId() throws Exception {
        for (String sql : new String[] {"select * from range(5)", "select * from range(5, 10)",
                "select * from range(0, 10, 2)", "select * from range(0, 10, 1, 200)", "select * from RaNgE(2)",
                "select * from range(6 + cos(3))", "select id from range(10, 0, -3)"}) {
            SelectRelation relation = select(sql);
            Assertions.assertEquals(List.of("id"), relation.getColumnOutputNames(), sql);
            Assertions.assertEquals(IntegerType.BIGINT, relation.getOutputExpression().get(0).getType(), sql);
            assertPlanContains(sql, "generate_series");
        }
    }

    @Test
    public void rangeAliasRenamesTheColumn() {
        Assertions.assertEquals(List.of("i"), select("select i from range(0, 2) t(i)").getColumnOutputNames());
        Assertions.assertEquals(List.of("id"), select("select r.id from range(3) r").getColumnOutputNames());
        analyzeSuccess("select * from range(3) a join range(2) b on a.id = b.id");
    }

    @Test
    public void rangeArgumentErrors() {
        analyzeFail("select * from range(1, 1, 1, 1, 1)", "WRONG_NUM_ARGS");
        analyzeFail("select * from range()", "WRONG_NUM_ARGS");
        analyzeFail("select * from range(1, null)", "UNEXPECTED_INPUT_TYPE");
        analyzeFail("select * from range(0, 2) t(i, j)", "NUM_TABLE_VALUE_ALIASES_MISMATCH");
    }

    @Test
    public void otherTableValuedFunctionsAreStillUnsupported() {
        Assertions.assertThrows(RuntimeException.class, () -> analyzeSuccess("select * from dummy(3)"));
    }

    // ------------------------------------------------ P31-5 NATURAL JOIN -----------------------------------------

    private static final String X = "(select 1 as k, 2 as a, 3 as b, 'x' as s) x";
    private static final String Y = "(select 1 as k, 3 as b, 4 as c, 'y' as S) y";

    @Test
    public void naturalJoinUsesTheCommonColumnsAsWritten() {
        // Spark 3.5.2 / 4.2.0: select * from (select 1 k, 2 a, 3 b) x natural full join (select 1 k, 3 b, 4 c) y
        // is k b a c; s and S are two columns (the names are intersected as written)
        for (String type : new String[] {"", "inner ", "left ", "left outer ", "right ", "full outer "}) {
            String sql = "select * from " + X + " natural " + type + "join " + Y;
            SelectRelation relation = select(sql);
            Assertions.assertEquals(List.of("k", "b", "a", "s", "c", "S"), relation.getColumnOutputNames(), sql);
            JoinRelation join = (JoinRelation) relation.getRelation();
            Assertions.assertEquals(List.of("k", "b"), join.getUsingColNames(), sql);
        }
    }

    @Test
    public void naturalSemiAntiAndCrossJoinAreErrors() {
        analyzeFail("select * from " + X + " natural left semi join " + Y, "Unsupported natural join type LeftSemi");
        analyzeFail("select * from " + X + " natural left anti join " + Y, "Unsupported natural join type LeftAnti");
        analyzeFail("select * from t0 natural cross join t1", "INCOMPATIBLE_JOIN_TYPES");
    }

    @Test
    public void naturalJoinWithoutACommonColumnIsACrossProduct() throws Exception {
        Assertions.assertEquals(List.of("v1", "v2", "v3", "v4", "v5", "v6"),
                select("select * from t0 natural join t1").getColumnOutputNames());
        analyzeSuccess("select * from t0 natural left join t1");
        assertPlanContains("select * from t0 natural full outer join t1", "FULL OUTER JOIN");
    }

    // ------------------------------------------------ P31-6 ctePrecedencePolicy ----------------------------------

    private static final String NESTED = "WITH t AS (SELECT 1), t2 AS (WITH t AS (SELECT 2) SELECT * FROM t) "
            + "SELECT * FROM t2";

    @Test
    public void ctePrecedencePolicyDefaultFollowsTheVersion() {
        SessionVariable sv = connectContext.getSessionVariable();
        sv.setSparkCtePrecedencePolicy("default");
        sv.setSparkVersion("3.5");
        analyzeFail(NESTED, "AMBIGUOUS_ALIAS_IN_NESTED_CTE");
        sv.setSparkVersion("4.2");
        analyzeSuccess(NESTED);
    }

    @Test
    public void ctePrecedencePolicyExceptionAndCorrected() {
        SessionVariable sv = connectContext.getSessionVariable();
        sv.setSparkVersion("4.2");
        sv.setSparkCtePrecedencePolicy("EXCEPTION");
        analyzeFail(NESTED, "[AMBIGUOUS_ALIAS_IN_NESTED_CTE] Name `t` is ambiguous in nested CTE.");
        analyzeFail(NESTED, "SQLSTATE: 42KD0");
        sv.setSparkVersion("3.5");
        sv.setSparkCtePrecedencePolicy("CORRECTED");
        analyzeSuccess(NESTED);
    }

    @Test
    public void ctePrecedencePolicyConfiguration() {
        Assertions.assertEquals(SessionVariable.SPARK_CTE_PRECEDENCE_POLICY,
                SparkConfMapper.set("spark.sql.legacy.ctePrecedencePolicy", "exception").getVariables().get(0)
                        .getVariable());
        Assertions.assertEquals(SessionVariable.SPARK_CTE_PRECEDENCE_POLICY,
                SparkConfMapper.variableOf("spark.sql.legacy.ctePrecedencePolicy"));
        Assertions.assertThrows(RuntimeException.class,
                () -> SparkConfMapper.set("spark.sql.legacy.ctePrecedencePolicy", "legacy"));
        Assertions.assertThrows(RuntimeException.class,
                () -> SparkConfMapper.set("spark.sql.legacy.ctePrecedencePolicy", "other"));
    }

    // ------------------------------------------------ P31-7 -------------------------------------------------------

    @Test
    public void groupingSetGrandTotalKillSwitchIsRefused() {
        Assertions.assertThrows(RuntimeException.class, () -> SparkConfMapper.set(
                "spark.sql.analyzer.lowerEmptyGroupingSetToGlobalAggregate.enabled", "false"));
        Assertions.assertTrue(SparkConfMapper.set(
                "spark.sql.analyzer.lowerEmptyGroupingSetToGlobalAggregate.enabled", "true").getVariables().isEmpty());
    }
}
