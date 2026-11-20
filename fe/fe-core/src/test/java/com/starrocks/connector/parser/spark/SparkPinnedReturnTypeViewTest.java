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
import com.starrocks.server.GlobalStateMgr;
import com.starrocks.sql.analyzer.Analyzer;
import com.starrocks.sql.ast.CreateViewStmt;
import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.ast.expression.AnalyticExpr;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.ExprToSql;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.StringLiteral;
import com.starrocks.sql.parser.SqlParser;
import com.starrocks.type.Type;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Phase 2 batch 7, R3 (batch7-fixes.md, audit-b7-fixes.md section 3): a Spark view keeps the return type a rewrite
 * pinned on a Spark function (SparkPinnedReturnTypes#PINNING_FUNCTIONS), when its stored definition is analyzed again
 * in the StarRocks dialect and in the Spark dialect. Before the fix the stored SQL had no pinned type: a DECIMAL
 * division raised "Resolved function spark_decimal_divide has wildcard decimal as argument type" when planned, and a
 * narrowing integer cast resolved to the TINYINT overload of spark_cast_integral (e1fix cluster, the stored forms
 * run in the native dialect: cast(spark_cast_integral(cast(300 as int), 0) as int) is 44, typeof tinyint).
 */
public class SparkPinnedReturnTypeViewTest extends SparkTestBase {

    // column name, Spark expression; the first three are v7 of b7/spark-expected.md
    private static final String[][] COLUMNS = {
            {"q", "v / w"},
            {"c", "cast(i as tinyint)"},
            {"m", "v * w"},
            {"bi", "cast(b as int)"},
            {"di", "cast(d as int)"},
            {"vi", "cast(v as int)"},
            {"cd", "cast(v as decimal(9, 1))"},
            {"sd", "cast(s as decimal(9, 3))"},
            {"xa", "x + x"},
            {"xs", "x - x"},
            {"xm", "x * x"},
            {"xq", "x / w"},
            // batch 9 (R2): spark_decimal_round pins the RoundBase type of bround and ceil/floor with a scale; the
            // DOUBLE argument of ceil goes through spark_cast_decimal to DECIMAL(30, 15) first
            {"br", "bround(v, 1)"},
            {"cl", "ceil(d, 2)"},
            {"fl", "floor(i, -1)"},
            // batch 9: spark_double_round pins the FLOAT result (its DOUBLE overload is listed first)
            {"bf", "bround(f, 1)"},
    };

    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
        starRocksAssert.withTable("CREATE TABLE `p7` (\n"
                + "  `k` int NULL,\n"
                + "  `v` decimal(7, 2) NULL,\n"
                + "  `w` decimal(5, 0) NULL,\n"
                + "  `i` int NULL,\n"
                + "  `b` bigint NULL,\n"
                + "  `d` double NULL,\n"
                + "  `s` varchar(20) NULL,\n"
                + "  `x` decimal(38, 10) NULL,\n"
                + "  `f` float NULL\n"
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

    private static String body() {
        StringBuilder sb = new StringBuilder("select k");
        for (String[] column : COLUMNS) {
            sb.append(", ").append(column[1]).append(' ').append(column[0]);
        }
        return sb.append(" from p7").toString();
    }

    private static CreateViewStmt createView(String name, String select) throws Exception {
        CreateViewStmt createView = (CreateViewStmt) SqlParser.parse("CREATE VIEW " + name + " AS " + select,
                connectContext.getSessionVariable()).get(0);
        Analyzer.analyze(createView, connectContext);
        GlobalStateMgr.getCurrentState().getLocalMetastore().createView(createView);
        return createView;
    }

    private static List<Expr> outputs(String sql) {
        StatementBase statement = analyzeSuccess(sql);
        SelectRelation relation = (SelectRelation) ((QueryStatement) statement).getQueryRelation();
        return relation.getOutputExpression();
    }

    /** The stored definition, parsed by the StarRocks parser as View#getQueryStatement does, and analyzed. */
    private static List<Expr> analyzedDefinition(String definition) {
        StatementBase statement = SqlParser.parseInternal(definition, connectContext.getSessionVariable()).get(0);
        Analyzer.analyze(statement, connectContext);
        return ((SelectRelation) ((QueryStatement) statement).getQueryRelation()).getOutputExpression();
    }

    private static String typeofOf(String sql) {
        Expr expr = outputs(sql).get(0);
        if (expr instanceof StringLiteral) {
            return ((StringLiteral) expr).getValue();
        }
        Assertions.assertTrue(expr instanceof FunctionCallExpr, ExprToSql.toSql(expr));
        Expr child = ((FunctionCallExpr) expr).getChild(0);
        Assertions.assertTrue(child instanceof StringLiteral, ExprToSql.toSql(expr));
        return ((StringLiteral) child).getValue();
    }

    private static void collectPinning(Expr expr, List<FunctionCallExpr> result) {
        if (expr instanceof FunctionCallExpr
                && SparkPinnedReturnTypes.PINNING_FUNCTIONS.contains(((FunctionCallExpr) expr).getFunctionName())) {
            result.add((FunctionCallExpr) expr);
        }
        if (expr instanceof AnalyticExpr) {
            collectPinning(((AnalyticExpr) expr).getFnCall(), result);
        }
        for (Expr child : expr.getChildren()) {
            collectPinning(child, result);
        }
    }

    /** Every pinning Spark call of the expression, with the type it was resolved to and its function's return type. */
    private static List<String> pinnedCalls(Expr expr) {
        List<FunctionCallExpr> calls = new ArrayList<>();
        collectPinning(expr, calls);
        List<String> result = new ArrayList<>();
        for (FunctionCallExpr call : calls) {
            Assertions.assertNotNull(call.getFn(), ExprToSql.toSql(call));
            result.add(call.getFunctionName() + ":" + call.getType().toSql() + ":"
                    + call.getFn().getReturnType().toSql());
        }
        return result;
    }

    private void assertViewKeepsThePinnedTypes(boolean createdAnsi) throws Exception {
        String name = createdAnsi ? "v_b7_pinned_ansi" : "v_b7_pinned_legacy";
        useSpark(createdAnsi);
        CreateViewStmt view = createView(name, body());
        String definition = view.getInlineViewDef().toLowerCase(Locale.ROOT);
        // the marker of a pinned call: the same CAST twice around it (SparkPinnedReturnTypes#print)
        Assertions.assertTrue(Pattern.compile("cast\\(cast\\(spark_decimal_divide\\(").matcher(definition).find(),
                definition);
        // the expressions analyzed directly in the session that created the view: the Spark types and the
        // pinned calls
        List<Expr> direct = outputs(body());
        // b7/spark-expected.md: typeof(q), typeof(c), typeof(m) of v7 are decimal(13,8), tinyint, decimal(13,2)
        Assertions.assertEquals("decimal(13,8)", typeofOf("select typeof(v / w) from p7"));
        Assertions.assertEquals("tinyint", typeofOf("select typeof(cast(i as tinyint)) from p7"));
        Assertions.assertEquals("decimal(13,2)", typeofOf("select typeof(v * w) from p7"));

        for (boolean ansi : new boolean[] {false, true}) {
            useSpark(ansi);
            for (String[] column : COLUMNS) {
                Assertions.assertEquals(typeofOf("select typeof(" + column[1] + ") from p7"),
                        typeofOf("select typeof(" + column[0] + ") from " + name),
                        column[0] + " (view created with ansi=" + createdAnsi + ", read with ansi=" + ansi + ")");
            }
        }
        for (String dialect : new String[] {"spark", "StarRocks"}) {
            connectContext.getSessionVariable().setSqlDialect(dialect);
            // the view columns, and the stored definition analyzed again as the view expansion does (StarRocks SQL)
            List<Expr> columns = outputs("select * from " + name);
            List<Expr> stored = analyzedDefinition(view.getInlineViewDef());
            Assertions.assertEquals(direct.size(), columns.size());
            Assertions.assertEquals(direct.size(), stored.size());
            for (int i = 1; i < direct.size(); i++) {
                String column = COLUMNS[i - 1][0] + " in the " + dialect + " dialect";
                Type expected = direct.get(i).getType();
                Assertions.assertEquals(expected, columns.get(i).getType(), column);
                Assertions.assertEquals(expected, stored.get(i).getType(), column);
                Assertions.assertEquals(pinnedCalls(direct.get(i)), pinnedCalls(stored.get(i)),
                        column + ": " + ExprToSql.toSql(stored.get(i)));
            }
            // planning resolves every function again; a wildcard decimal argument or return type raises here
            String plan = getFragmentPlan("select * from " + name);
            Assertions.assertTrue(plan.contains(FunctionSet.SPARK_DECIMAL_DIVIDE), plan);
        }
    }

    @Test
    public void testLegacyViewKeepsThePinnedTypes() throws Exception {
        assertViewKeepsThePinnedTypes(false);
    }

    @Test
    public void testAnsiViewKeepsThePinnedTypes() throws Exception {
        assertViewKeepsThePinnedTypes(true);
    }

    @Test
    public void testEveryPinningFunctionIsCovered() {
        // the view body reaches each function that pins its return type: LEGACY and ANSI together
        List<String> names = new ArrayList<>();
        for (boolean ansi : new boolean[] {false, true}) {
            useSpark(ansi);
            for (Expr expr : outputs(body())) {
                List<FunctionCallExpr> calls = new ArrayList<>();
                collectPinning(expr, calls);
                for (FunctionCallExpr call : calls) {
                    Assertions.assertNotNull(call.getSparkPinnedReturnType(), ExprToSql.toSql(call));
                    names.add(call.getFunctionName());
                }
            }
        }
        for (String function : SparkPinnedReturnTypes.PINNING_FUNCTIONS) {
            Assertions.assertTrue(names.contains(function), function + " is not reached: " + names);
        }
    }
}
