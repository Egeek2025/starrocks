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
import com.starrocks.sql.analyzer.AstToStringBuilder;
import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Batch 29 (audit-b29.md): the date pattern functions follow the session's time parser policy. LEGACY keeps the
 * SimpleDateFormat backend functions (no policy argument); CORRECTED and EXCEPTION, the defaults of Spark 4.2 and
 * 3.5, add the constant TINYINT policy that selects the DateTimeFormatter semantics in the backend (1 CORRECTED,
 * 2 EXCEPTION, plus 4 for Spark 4.2), before the eval_mode.
 */
public class SparkB29DatetimePatternsTest extends SparkTestBase {
    private String savedVersion;
    private String savedPolicy;
    private String savedAnsi;
    private String savedTimeZone;

    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
    }

    @BeforeEach
    public void save() {
        SessionVariable sv = connectContext.getSessionVariable();
        savedVersion = sv.getSparkVersion();
        savedPolicy = sv.getSparkTimeParserPolicy();
        savedAnsi = sv.getSparkAnsiEnabledRaw();
        savedTimeZone = sv.getTimeZone();
    }

    @AfterEach
    public void restore() {
        SessionVariable sv = connectContext.getSessionVariable();
        sv.setSparkVersion(savedVersion);
        sv.setSparkTimeParserPolicy(savedPolicy);
        sv.setSparkAnsiEnabledRaw(savedAnsi);
        sv.setTimeZone(savedTimeZone);
    }

    private static void session(String version, String policy) {
        SessionVariable sv = connectContext.getSessionVariable();
        sv.setSparkVersion(version);
        sv.setSparkTimeParserPolicy(policy);
        sv.setSparkAnsiEnabled(false);
    }

    /** The first output expression after the parse time rewrite, as SQL text. */
    private static String rewritten(String sql) {
        StatementBase statement = parseOne(sql);
        SelectRelation relation = (SelectRelation) ((QueryStatement) statement).getQueryRelation();
        return AstToStringBuilder.toString(relation.getSelectList().getItems().get(0).getExpr());
    }

    private static Expr analyzedOutput(String sql) {
        StatementBase statement = analyzeSuccess(sql);
        SelectRelation relation = (SelectRelation) ((QueryStatement) statement).getQueryRelation();
        return relation.getOutputExpression().get(0);
    }

    private static FunctionCallExpr findCall(Expr expr, String name) {
        if (expr instanceof FunctionCallExpr && name.equalsIgnoreCase(((FunctionCallExpr) expr).getFunctionName())) {
            return (FunctionCallExpr) expr;
        }
        for (Expr child : expr.getChildren()) {
            FunctionCallExpr found = findCall(child, name);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    @Test
    public void testParsingTakesThePolicyBeforeTheEvalMode() {
        // the default policy follows the version: EXCEPTION for 3.5, CORRECTED for 4.2
        session("3.5", "default");
        Assertions.assertEquals("spark_to_timestamp(ta, 'yyyy-MM-dd HH:mm:ss.SSSSSS', 2, 0)",
                rewritten("select to_timestamp(ta, 'yyyy-MM-dd HH:mm:ss.SSSSSS') from tall"));
        Assertions.assertEquals("spark_to_date(ta, 'yyyy-MM-dd', 2, 0)",
                rewritten("select to_date(ta, 'yyyy-MM-dd') from tall"));
        Assertions.assertEquals("spark_unix_timestamp(ta, 'yyyy-MM-dd', 2, 0)",
                rewritten("select unix_timestamp(ta, 'yyyy-MM-dd') from tall"));
        Assertions.assertEquals("spark_unix_timestamp(ta, 'yyyy-MM-dd', 2, 0)",
                rewritten("select to_unix_timestamp(ta, 'yyyy-MM-dd') from tall"));
        Assertions.assertEquals("spark_to_timestamp(ta, 'yyyy-MM-dd', 2, 2)",
                rewritten("select try_to_timestamp(ta, 'yyyy-MM-dd') from tall"));

        session("4.2", "default");
        Assertions.assertEquals("spark_to_timestamp(ta, 'yyyy-MM-dd', 5, 0)",
                rewritten("select to_timestamp(ta, 'yyyy-MM-dd') from tall"));
        Assertions.assertEquals("spark_to_date(ta, 'yyyy-MM-dd', 5, 2)",
                rewritten("select try_to_date(ta, 'yyyy-MM-dd') from tall"));
        session("4.2", "EXCEPTION");
        Assertions.assertEquals("spark_to_timestamp(ta, 'yyyy-MM-dd', 6, 0)",
                rewritten("select to_timestamp(ta, 'yyyy-MM-dd') from tall"));
        session("3.5", "CORRECTED");
        Assertions.assertEquals("spark_to_timestamp(ta, 'yyyy-MM-dd', 1, 0)",
                rewritten("select to_timestamp(ta, 'yyyy-MM-dd') from tall"));

        // LEGACY keeps the SimpleDateFormat functions and their (value, pattern, eval_mode) signature
        session("3.5", "LEGACY");
        Assertions.assertEquals("spark_to_timestamp(ta, 'yyyy-MM-dd', 0)",
                rewritten("select to_timestamp(ta, 'yyyy-MM-dd') from tall"));
        Assertions.assertEquals("spark_unix_timestamp(ta, 'yyyy-MM-dd', 0)",
                rewritten("select unix_timestamp(ta, 'yyyy-MM-dd') from tall"));
    }

    @Test
    public void testFormattingTakesThePolicy() {
        session("3.5", "default");
        Assertions.assertEquals("spark_date_format(CAST(th AS DATETIME), 'yyyy-MM-dd HH:mm:ss.SSSSSS', 2)",
                rewritten("select date_format(th, 'yyyy-MM-dd HH:mm:ss.SSSSSS') from tall"));
        Assertions.assertEquals("spark_from_unixtime(td, 'yyyy-MM-dd Q', 2)",
                rewritten("select from_unixtime(td, 'yyyy-MM-dd Q') from tall"));
        // the default pattern formats alike under every policy
        Assertions.assertEquals("spark_from_unixtime(td)", rewritten("select from_unixtime(td) from tall"));
        // an exactly equivalent pattern keeps the native date_format (partition pruning) under every policy
        Assertions.assertEquals("date_format(th, '%Y-%m-%d %H:%i:%s')",
                rewritten("select date_format(th, 'yyyy-MM-dd HH:mm:ss') from tall"));

        session("4.2", "default");
        Assertions.assertEquals("spark_date_format(CAST(th AS DATETIME), ta, 5)",
                rewritten("select date_format(th, ta) from tall"));
        // to_char of a date (4.2 only) is rewritten at analysis and takes the policy as well
        FunctionCallExpr toChar = findCall(analyzedOutput("select to_char(th, 'yyyy-MM-dd S') from tall"),
                "spark_date_format");
        Assertions.assertNotNull(toChar);
        Assertions.assertEquals(3, toChar.getChildren().size());

        session("4.2", "LEGACY");
        Assertions.assertEquals("spark_date_format(CAST(th AS DATETIME), ta)",
                rewritten("select date_format(th, ta) from tall"));
        Assertions.assertEquals("spark_from_unixtime(td, 'yyyy')",
                rewritten("select from_unixtime(td, 'yyyy') from tall"));
    }

    @Test
    public void testExceptionPolicyRaisesInEveryEvalMode() {
        // EXCEPTION raises INCONSISTENT_BEHAVIOR_CROSS_VERSION without ANSI (and in try_to_timestamp), so the call
        // must not be evaluated on the rows a conditional does not select
        session("3.5", "default");
        FunctionCallExpr exception = findCall(analyzedOutput("select try_to_timestamp(ta, 'yyyy-MM-dd') from tall"),
                "spark_to_timestamp");
        Assertions.assertNotNull(exception);
        Assertions.assertTrue(SparkRaisingFunctions.raisesByItself(exception));

        session("4.2", "default");
        FunctionCallExpr corrected = findCall(analyzedOutput("select to_timestamp(ta, 'yyyy-MM-dd') from tall"),
                "spark_to_timestamp");
        Assertions.assertNotNull(corrected);
        Assertions.assertFalse(SparkRaisingFunctions.raisesByItself(corrected));

        session("3.5", "LEGACY");
        FunctionCallExpr legacy = findCall(analyzedOutput("select to_timestamp(ta, 'yyyy-MM-dd') from tall"),
                "spark_to_timestamp");
        Assertions.assertNotNull(legacy);
        Assertions.assertFalse(SparkRaisingFunctions.raisesByItself(legacy));
    }

    @Test
    public void testOneArgumentUnixTimestampOfAStringFollowsThePolicy() {
        // Spark's unix_timestamp(s) is unix_timestamp(s, 'yyyy-MM-dd HH:mm:ss') under the session's policy
        session("3.5", "default");
        FunctionCallExpr exception = findCall(analyzedOutput("select unix_timestamp(ta) from tall"),
                "spark_unix_timestamp");
        Assertions.assertNotNull(exception);
        Assertions.assertEquals(4, exception.getChildren().size());
        Assertions.assertTrue(AstToStringBuilder.toString(exception).contains("'yyyy-MM-dd HH:mm:ss'"),
                AstToStringBuilder.toString(exception));
        Assertions.assertTrue(SparkRaisingFunctions.raisesByItself(exception));

        session("4.2", "default");
        FunctionCallExpr corrected = findCall(analyzedOutput("select to_unix_timestamp(ta) from tall"),
                "spark_unix_timestamp");
        Assertions.assertNotNull(corrected);
        Assertions.assertEquals(4, corrected.getChildren().size());

        // LEGACY keeps the (value, eval_mode) overload; a DATETIME keeps the mode free overload under every policy
        session("3.5", "LEGACY");
        FunctionCallExpr legacy = findCall(analyzedOutput("select unix_timestamp(ta) from tall"),
                "spark_unix_timestamp");
        Assertions.assertNotNull(legacy);
        Assertions.assertEquals(2, legacy.getChildren().size());
        session("3.5", "default");
        FunctionCallExpr datetime = findCall(analyzedOutput("select unix_timestamp(th) from tall"),
                "spark_unix_timestamp");
        Assertions.assertNotNull(datetime);
        Assertions.assertEquals(1, datetime.getChildren().size());
    }

    @Test
    public void testConstantsStillFoldUnderEveryPolicy() throws Exception {
        connectContext.getSessionVariable().setTimeZone("Asia/Shanghai");
        for (String policy : new String[] {"default", "CORRECTED", "EXCEPTION", "LEGACY"}) {
            session("3.5", policy);
            String plan = getFragmentPlan("select * from tall where ti = to_date('20231115', 'yyyyMMdd')");
            Assertions.assertTrue(plan.contains("'2023-11-15'"), policy + ": " + plan);
            Assertions.assertFalse(plan.contains("spark_to_date"), policy + ": " + plan);
            plan = getFragmentPlan("select from_unixtime(1700000000, 'yyyyMMdd')");
            Assertions.assertTrue(plan.contains("'20231115'"), policy + ": " + plan);
        }
    }
}
