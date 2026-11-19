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

import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.ExprToSql;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.StringLiteral;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/**
 * Phase 2 batch 7, R1 (batch7-fixes.md, audit-b7-fixes.md section 1): in the Spark dialect {@code typeof} of an
 * argument with an aggregate keeps the statement an aggregation. Without GROUP BY Spark returns one row, for an empty
 * input as well (Spark 3.5.2 and 4.2.0, both ANSI settings, b7/spark-expected.md); before the fix the analysis folded
 * the argument away and the query returned one row per input row (audit-b6-sum.md R-10).
 */
public class SparkTypeofAggregateTest extends SparkTestBase {

    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
        // t7 of b7/spark-expected.md, with a string column for the ANSI argument check
        starRocksAssert.withTable("CREATE TABLE `t7` (\n"
                + "  `k` int NULL,\n"
                + "  `v` decimal(7, 2) NULL,\n"
                + "  `w` decimal(5, 0) NULL,\n"
                + "  `i` int NULL,\n"
                + "  `s` varchar(20) NULL\n"
                + ") ENGINE=OLAP\n"
                + "DUPLICATE KEY(`k`)\n"
                + "DISTRIBUTED BY HASH(`k`) BUCKETS 3\n"
                + "PROPERTIES (\"replication_num\" = \"1\");");
    }

    @AfterEach
    public void resetSession() {
        connectContext.getSessionVariable().setSqlDialect("spark");
        connectContext.getSessionVariable().setSparkAnsiEnabled(false);
    }

    private static List<Expr> outputs(String sql) {
        StatementBase statement = analyzeSuccess(sql);
        SelectRelation relation = (SelectRelation) ((QueryStatement) statement).getQueryRelation();
        return relation.getOutputExpression();
    }

    /**
     * The type string of an analyzed typeof: a literal, the literal argument of the native fold
     * (typeof_internal), or a branch of the replacement {@code if(count(*) IS NULL, '<type>', '<type>')}.
     */
    private static String typeName(Expr expr) {
        if (expr instanceof StringLiteral) {
            return ((StringLiteral) expr).getValue();
        }
        Assertions.assertTrue(expr instanceof FunctionCallExpr, ExprToSql.toSql(expr));
        FunctionCallExpr call = (FunctionCallExpr) expr;
        Expr literal = "if".equalsIgnoreCase(call.getFunctionName()) ? call.getChild(1) : call.getChild(0);
        Assertions.assertTrue(literal instanceof StringLiteral, ExprToSql.toSql(expr));
        return ((StringLiteral) literal).getValue();
    }

    /**
     * The plan aggregates without grouping keys. A global aggregate prints an empty "group by: " line (EXPLAIN of
     * the e1fix cluster: "1:AGGREGATE (update finalize)", "|  output: count(*)", "|  group by: ").
     */
    private static void assertGlobalAggregate(String sql, String plan) {
        Assertions.assertTrue(plan.contains(":AGGREGATE"), "no aggregate for " + sql + ":\n" + plan);
        for (String line : plan.split("\n")) {
            if (line.contains("group by:")) {
                Assertions.assertTrue(line.trim().endsWith("group by:"), "grouped aggregate for " + sql + ":\n" + plan);
            }
        }
    }

    private static List<String> typeNames(String sql) {
        List<String> names = new ArrayList<>();
        for (Expr expr : outputs(sql)) {
            names.add(typeName(expr));
        }
        return names;
    }

    @Test
    public void testTypeofOfAnAggregateWithoutGroupByIsAGlobalAggregation() throws Exception {
        for (boolean ansi : new boolean[] {false, true}) {
            connectContext.getSessionVariable().setSparkAnsiEnabled(ansi);
            String count = "select typeof(count(*)) from t7";
            assertGlobalAggregate(count, getFragmentPlan(count));
            Assertions.assertEquals(List.of("bigint"), typeNames(count));

            String decimals = "select typeof(sum(v)), typeof(avg(v)), typeof(max(v)) from t7";
            assertGlobalAggregate(decimals, getFragmentPlan(decimals));
            Assertions.assertEquals(List.of("decimal(17,2)", "decimal(11,6)", "decimal(7,2)"), typeNames(decimals));

            // the empty input is still one row: a global aggregation
            String empty = "select typeof(sum(v)) from t7 where k > 100";
            assertGlobalAggregate(empty, getFragmentPlan(empty));
            Assertions.assertEquals(List.of("decimal(17,2)"), typeNames(empty));

            // with an aggregate of its own the query was an aggregation already; the type and the shape are kept
            String mixed = "select typeof(count(*)), count(*) from t7";
            assertGlobalAggregate(mixed, getFragmentPlan(mixed));
            Assertions.assertEquals("bigint", typeName(outputs(mixed).get(0)));
        }
    }

    @Test
    public void testTheArgumentOfTypeofIsNotEvaluated() throws Exception {
        // Spark folds typeof and prunes its aggregates, so an ANSI cast that would raise is never run; the
        // replacement aggregates count(*) only
        connectContext.getSessionVariable().setSparkAnsiEnabled(true);
        String sql = "select typeof(sum(cast(s as int))) from t7";
        String plan = getFragmentPlan(sql);
        assertGlobalAggregate(sql, plan);
        // the aggregates are counts of rows only (hpdev fe-ut-f1-green.log: "AGGREGATE (merge finalize)",
        // "output: sum(6: count)", "group by: ", under "if(6: count IS NULL, 'bigint', 'bigint')"; the update phase
        // counts the rows), never the cast of the argument
        Assertions.assertTrue(plan.contains("if(") && plan.contains(": count IS NULL"), plan);
        Assertions.assertFalse(plan.contains("spark_string_to_int"), plan);
        Assertions.assertEquals(List.of("int"), typeNames("select typeof(cast(s as int)) from t7"));
        Assertions.assertEquals(List.of("bigint"), typeNames(sql));
    }

    @Test
    public void testGroupByKeepsOneRowPerGroup() throws Exception {
        String sql = "select k, typeof(count(*)), typeof(sum(v)) from t7 group by k";
        String plan = getFragmentPlan(sql);
        Assertions.assertTrue(plan.contains(":AGGREGATE"), plan);
        List<Expr> outputs = outputs(sql);
        Assertions.assertEquals("bigint", typeName(outputs.get(1)));
        Assertions.assertEquals("decimal(17,2)", typeName(outputs.get(2)));
    }

    @Test
    public void testNativeDialectIsUnchanged() throws Exception {
        // the StarRocks dialect keeps its own fold (e1fix cluster: select typeof(count(*)) from a three row union
        // returns three rows in the native dialect); only the Spark dialect calls the hook
        connectContext.getSessionVariable().setSqlDialect("StarRocks");
        String plan = getFragmentPlan("select typeof(count(*)) from t7");
        Assertions.assertFalse(plan.contains(":AGGREGATE"), plan);
    }
}
