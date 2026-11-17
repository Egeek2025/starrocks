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

import com.starrocks.common.Pair;
import com.starrocks.qe.ConnectContext;
import com.starrocks.server.GlobalStateMgr;
import com.starrocks.sql.analyzer.Analyzer;
import com.starrocks.sql.ast.CreateViewStmt;
import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.StringLiteral;
import com.starrocks.sql.parser.SqlParser;
import com.starrocks.sql.plan.ExecPlan;
import com.starrocks.thrift.TExplainLevel;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * The Spark dialect freezes the session semantics into a view when it is created (spec T2 item 6,
 * batch5b-T5.md section 2): the stored {@code inlineViewDef} is the Spark rewrite of the body, so a view created
 * under ANSI keeps {@code spark_int_divide(..., 1)} in a LEGACY session and in the native dialect, and a view
 * created under LEGACY keeps its lenient rewrite in an ANSI session. The type inference of the body is frozen the
 * same way ({@code nvl('1', 1)} is bigint under ANSI and string under LEGACY).
 */
public class SparkAnsiViewFreezeTest extends SparkTestBase {

    private static final String R5A = "CREATE TABLE `r5a` (\n" +
            "  `id` int NULL,\n" +
            "  `a` int NULL,\n" +
            "  `s` varchar(65533) NULL\n" +
            ") ENGINE=OLAP\n" +
            "DUPLICATE KEY(`id`)\n" +
            "DISTRIBUTED BY HASH(`id`) BUCKETS 1\n" +
            "PROPERTIES (\"replication_num\" = \"1\");";

    private static final String TWO_CASE_BODY = "select id, "
            + "case when a <> 0 then 10 div a + 1 end c1, "
            + "case when a <> 0 then 10 div a + 1 else 0 end c2 from r5a";

    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
        starRocksAssert.withTable(R5A);
    }

    private static void useSpark(boolean ansi) {
        ConnectContext.get().getSessionVariable().setSqlDialect("spark");
        ConnectContext.get().getSessionVariable().setSparkAnsiEnabled(ansi);
    }

    private static void useStarRocks() {
        ConnectContext.get().getSessionVariable().setSqlDialect("StarRocks");
    }

    private static CreateViewStmt createView(String name, String select) throws Exception {
        CreateViewStmt createView = (CreateViewStmt) SqlParser.parse("CREATE VIEW " + name + " AS " + select,
                connectContext.getSessionVariable()).get(0);
        Analyzer.analyze(createView, connectContext);
        GlobalStateMgr.getCurrentState().getLocalMetastore().createView(createView);
        return createView;
    }

    private static String verbosePlan(String sql) throws Exception {
        Pair<StatementBase, ExecPlan> plan = getPlanAndFragment(sql);
        return plan.second.getExplainString(TExplainLevel.VERBOSE);
    }

    /** The constant typeof folds into: a StringLiteral, or the child of the resolved typeof_internal call. */
    private static String analyzedTypeof(String sql) {
        StatementBase statement = analyzeSuccess(sql);
        SelectRelation relation = (SelectRelation) ((QueryStatement) statement).getQueryRelation();
        Expr expr = relation.getOutputExpression().get(0);
        if (expr instanceof StringLiteral) {
            return ((StringLiteral) expr).getValue();
        }
        Assertions.assertTrue(expr instanceof FunctionCallExpr, sql + " is " + expr.getClass().getName());
        Expr child = ((FunctionCallExpr) expr).getChild(0);
        Assertions.assertTrue(child instanceof StringLiteral, sql + " child: " + child.getClass().getName());
        return ((StringLiteral) child).getValue();
    }

    @Test
    public void testAnsiViewStoresTheAnsiRewrite() throws Exception {
        useSpark(true);
        CreateViewStmt view = createView("v5b2_ansi", TWO_CASE_BODY);
        String definition = view.getInlineViewDef().toLowerCase();
        Assertions.assertTrue(definition.contains("spark_int_divide("), definition);
        Assertions.assertTrue(definition.contains(", 1)"), "the ANSI eval_mode constant is missing: " + definition);
    }

    @Test
    public void testAnsiViewStaysAnsiInALegacySession() throws Exception {
        useSpark(true);
        CreateViewStmt view = createView("v5b2_legacy_session", TWO_CASE_BODY);
        // the stored body is the Spark rewrite, so a LEGACY session reads ANSI expressions
        String body = view.getInlineViewDef().toLowerCase();
        Assertions.assertTrue(body.contains("spark_int_divide"), body);
        Assertions.assertTrue(body.contains(", 1)"), body);
        useSpark(false);
        String plan = verbosePlan("select * from v5b2_legacy_session order by id");
        Assertions.assertTrue(plan.contains("spark_int_divide"), plan);
    }

    @Test
    public void testAnsiViewStaysAnsiInTheNativeDialect() throws Exception {
        useSpark(true);
        CreateViewStmt view = createView("v5b2_native_session", TWO_CASE_BODY);
        Assertions.assertTrue(view.getInlineViewDef().toLowerCase().contains(", 1)"), view.getInlineViewDef());
        useStarRocks();
        String plan = verbosePlan("select * from v5b2_native_session order by id");
        Assertions.assertTrue(plan.contains("spark_int_divide"), plan);
    }

    @Test
    public void testAnsiViewKeepsItsAnsiTypeInference() throws Exception {
        useSpark(true);
        CreateViewStmt view = createView("v5b_nvl_ansi", "select id, nvl('1', 1) c from r5a");
        String definition = view.getInlineViewDef().toLowerCase();
        Assertions.assertTrue(definition.contains("bigint"), "the ANSI type is not spelled out: " + definition);
        useSpark(false);
        Assertions.assertEquals("bigint", analyzedTypeof("select typeof(c) from v5b_nvl_ansi limit 1"));
    }

    @Test
    public void testLegacyViewKeepsItsLegacyTypeInference() throws Exception {
        useSpark(false);
        CreateViewStmt view = createView("v5b_nvl_legacy", "select id, nvl('1', 1) c from r5a");
        String definition = view.getInlineViewDef().toLowerCase();
        Assertions.assertFalse(definition.contains("bigint"), "the LEGACY type must stay string: " + definition);
        Assertions.assertTrue(definition.contains("varchar"),
                "the LEGACY type must stay string: " + definition);
        useSpark(true);
        Assertions.assertEquals("string", analyzedTypeof("select typeof(c) from v5b_nvl_legacy limit 1"));
    }

    @Test
    public void testLegacyViewKeepsTheLenientCastInAnAnsiSession() throws Exception {
        useSpark(false);
        CreateViewStmt view = createView("v5b_cast_legacy", "select id, cast(s as int) e from r5a");
        String definition = view.getInlineViewDef().toLowerCase();
        // the LEGACY rewrite is the lenient string parser; it is frozen into the body
        Assertions.assertTrue(definition.contains("spark_string_to_int"), definition);
        Assertions.assertFalse(definition.contains("_ansi"), "the LEGACY view must stay lenient: " + definition);

        useSpark(true);
        String plan = verbosePlan("select e from v5b_cast_legacy limit 1");
        Assertions.assertFalse(plan.contains("spark_string_to_int_ansi"),
                "the ANSI rewrite must not come back in an ANSI session: " + plan);
    }

    @Test
    public void testLegacyViewColumnKeepsTheFoldedCastTypeInAnAnsiSession() throws Exception {
        useSpark(false);
        createView("v5b_cast_type", "select id, cast('abc' as int) e from r5a");
        useSpark(true);
        // the view stores the LEGACY fold of cast('abc' as int): a typed NULL, so typeof is int and not void (WP3)
        Assertions.assertEquals("int", analyzedTypeof("select typeof(e) from v5b_cast_type limit 1"));
    }
}
