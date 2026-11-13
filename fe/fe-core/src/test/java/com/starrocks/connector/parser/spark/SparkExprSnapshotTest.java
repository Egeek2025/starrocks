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
import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.ast.expression.Expr;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

/**
 * Phase 2 batch 2 (T2) precondition: the Spark semantics snapshot lives on every expression node the Spark parser
 * builds, not only on the nodes of the nine explicit setting sites. The analysis time rewrites read it through
 * {@code SparkSemantics.of(Expr)}; a node without the snapshot would silently fall back to session-based behavior.
 */
public class SparkExprSnapshotTest {
    private static SessionVariable session() {
        SessionVariable sv = new SessionVariable();
        sv.setSqlDialect("spark");
        sv.setSparkVersion("3.5");
        sv.setSparkAnsiEnabled(false);
        return sv;
    }

    /** The snapshot of a node, by reflection so the test also runs (and fails) before the field moves to Expr. */
    private static Object snapshot(Expr expr) {
        try {
            Field field = Expr.class.getDeclaredField("dialectContext");
            field.setAccessible(true);
            return field.get(expr);
        } catch (ReflectiveOperationException e) {
            return null;
        }
    }

    private static void collect(Expr expr, List<Expr> out) {
        out.add(expr);
        for (Expr child : expr.getChildren()) {
            collect(child, out);
        }
    }

    /** Parses the select item and asserts the snapshot of every node below it. */
    private static List<Expr> parsedNodes(String sql) {
        StatementBase stmt = SparkDialect.INSTANCE.parse(sql, session()).get(0);
        SelectRelation relation = (SelectRelation) ((QueryStatement) stmt).getQueryRelation();
        List<Expr> nodes = new ArrayList<>();
        collect(relation.getSelectList().getItems().get(0).getExpr(), nodes);
        if (relation.getWhereClause() != null) {
            collect(relation.getWhereClause(), nodes);
        }
        return nodes;
    }

    private static void assertEveryNodeCarriesTheSnapshot(String sql, int minimumNodes) {
        List<Expr> nodes = parsedNodes(sql);
        Assertions.assertTrue(nodes.size() >= minimumNodes,
                sql + " should have at least " + minimumNodes + " expression nodes");
        for (Expr node : nodes) {
            Object context = snapshot(node);
            Assertions.assertNotNull(context, node.getClass().getSimpleName()
                    + " does not carry the Spark semantics snapshot of the statement: " + sql);
            Assertions.assertEquals(SparkSemantics.class.getName(), context.getClass().getName(),
                    node.getClass().getSimpleName() + " carries another dialect context: " + sql);
        }
    }

    @Test
    public void everyParsedExprNodeCarriesTheStatementSnapshot() {
        assertEveryNodeCarriesTheSnapshot("select cast(1 as int) + 2 from t0 where 1 = 1", 5);
        // clone() keeps the snapshot
        List<Expr> nodes = parsedNodes("select cast(1 as int) + 2 from t0 where 1 = 1");
        Expr cloned = nodes.get(0).clone();
        Assertions.assertEquals(snapshot(nodes.get(0)), snapshot(cloned),
                "clone() dropped the Spark semantics snapshot");
    }

    /**
     * N6: a parse time rewrite that returns an outer node builds inner nodes the parser's visitor never sees
     * ({@code SparkAstBuilder#visit} stamps only the node it returns), so the inner nodes have to take the snapshot
     * where they are built. date_add/date_sub become CAST(days_add/days_sub(date, days) AS DATE), nvl2 becomes
     * if(isNotNull(a), b, c), and date_from_unix_date is CAST(days_add(DATE'1970-01-01', days) AS DATE).
     */
    @Test
    public void parseTimeRewritesStampTheInnerNodes() {
        assertEveryNodeCarriesTheSnapshot("select date_add('2026-01-01', '1')", 4);
        assertEveryNodeCarriesTheSnapshot("select date_sub('2026-01-01', '1')", 4);
        assertEveryNodeCarriesTheSnapshot("select dateadd('2026-01-01', 1)", 4);
        assertEveryNodeCarriesTheSnapshot("select date_from_unix_date(1)", 4);
        assertEveryNodeCarriesTheSnapshot("select nvl2(null, 1, 2)", 4);
        // greatest/least keep their names at parse time and are rewritten at analysis time, so the parsed call
        // and every argument carry the statement snapshot
        assertEveryNodeCarriesTheSnapshot("select greatest(1, '2')", 3);
        assertEveryNodeCarriesTheSnapshot("select least(1, 2, 3)", 4);
    }
}
