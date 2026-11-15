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

import com.starrocks.connector.parser.spark.SparkDialectHooks;
import com.starrocks.qe.ConnectContext;
import com.starrocks.qe.SessionVariable;
import com.starrocks.sql.analyzer.Analyzer;
import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.Relation;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.ast.expression.CollectionElementExpr;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.parser.SqlParser;
import com.starrocks.sql.plan.PlanTestBase;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.List;

/**
 * The gate of the Spark hooks (phase 2 batch 5a, WP3): a native or Trino statement must never enter
 * SparkDialectHooks. The equivalence argument of F13b/F13e/F13g/F13j assumes that none of the fields the gates read
 * (dialect context, SlotRef spark fallback, CollectionElementExpr flags) is set on a statement that the native or
 * Trino parser produced; this test locks that premise by analyzing representative statements in both sessions and
 * walking every expression of each result.
 */
public class SparkDialectHooksGateTest extends PlanTestBase {
    private static final String[] STATEMENTS = {
            "select cast(1 as int)",
            "select 1 in (1, 2)",
            "select 'a' like 'a%'",
            "select date_add('2020-01-01', 1)",
            "select [1, 2][1]",
            "select map{1: 'a'}[1]",
            "select named_struct('f', 1).f",
            "select element_at([1, 2], 1)",
            "select sum(1) over ()",
            "select count(*) from (select 1 as x) t",
    };

    @Test
    public void testNativeAndTrinoStatementsDoNotEnterTheSparkHooks() throws Exception {
        int analyzedNative = analyzeAll("StarRocks");
        int analyzedTrino = analyzeAll("trino");
        Assertions.assertTrue(analyzedNative >= STATEMENTS.length, "native analyzed " + analyzedNative);
        Assertions.assertTrue(analyzedTrino > 0, "no statement parsed by the Trino session");
    }

    private int analyzeAll(String dialect) throws Exception {
        ConnectContext context = connectContext;
        SessionVariable sessionVariable = context.getSessionVariable();
        String original = sessionVariable.getSqlDialect();
        int analyzed = 0;
        try {
            sessionVariable.setSqlDialect(dialect);
            for (String sql : STATEMENTS) {
                StatementBase statement;
                try {
                    statement = SqlParser.parse(sql, sessionVariable).get(0);
                } catch (RuntimeException e) {
                    // a statement the dialect does not know is parsed by the StarRocks fallback or skipped; either way
                    // it cannot enter the Spark hooks
                    continue;
                }
                try {
                    Analyzer.analyze(statement, context);
                } catch (RuntimeException e) {
                    continue;
                }
                Assertions.assertTrue(statement instanceof QueryStatement, "expected a query: " + sql);
                Relation relation = ((QueryStatement) statement).getQueryRelation();
                Assertions.assertTrue(relation instanceof SelectRelation, "expected a SELECT: " + sql);
                List<Expr> outputs = ((SelectRelation) relation).getOutputExpression();
                for (Expr output : outputs) {
                    assertNoSparkFlags(output, sql);
                }
                analyzed++;
            }
        } finally {
            sessionVariable.setSqlDialect(original);
        }
        return analyzed;
    }

    private void assertNoSparkFlags(Expr expr, String sql) {
        Assertions.assertFalse(SparkDialectHooks.isSparkExpr(expr),
                "a " + expr.getClass().getSimpleName() + " of a non-Spark statement entered the Spark hooks: " + sql);
        Assertions.assertNull(expr.getDialectContext(),
                "a non-Spark statement carries a dialect context: " + sql);
        if (expr instanceof CollectionElementExpr element) {
            Assertions.assertFalse(SparkDialectHooks.isSparkCollectionElement(element),
                    "a non-Spark collection element carries a Spark flag: " + sql);
        }
        for (Expr child : expr.getChildren()) {
            assertNoSparkFlags(child, sql);
        }
    }
}
