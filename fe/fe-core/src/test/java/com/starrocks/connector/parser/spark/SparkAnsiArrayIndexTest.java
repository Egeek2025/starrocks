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
import com.starrocks.sql.ast.expression.CollectionElementExpr;
import com.starrocks.sql.ast.expression.Expr;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/**
 * Phase 2 batch 3 (T3), collection out of bounds. Spark raises {@code INVALID_ARRAY_INDEX} (a subscript, {@code
 * elt}), {@code INVALID_ARRAY_INDEX_IN_ELEMENT_AT} ({@code element_at}) or {@code INVALID_INDEX_OF_ZERO}
 * ({@code element_at(..., 0)}) in ANSI mode and returns NULL in LEGACY mode. {@code get} and {@code try_element_at}
 * return NULL in both modes.
 *
 * <p>The contract ({@code /tmp/t3-contract.md} section 6) puts the decision in the optional
 * {@code spark_array_access} i8 field of {@code TExprNode}: the analyzer only marks the AST node with
 * {@link CollectionElementExpr#SPARK_ARRAY_ACCESS_NONE} .. {@code SPARK_ARRAY_ACCESS_ELT_LEGACY} and must not also
 * set {@code checkIsOutOfBounds}, which would print the StarRocks text. This test asserts that mark; the exact
 * error text and the runtime behaviour are asserted by the {@code ansi_errors} diff probe (evidence
 * {@code research/evidence-p2/out-t3-42-true.txt} rows 27-31).
 */
public class SparkAnsiArrayIndexTest extends SparkTestBase {

    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
    }

    @AfterEach
    public void restoreAnsi() {
        connectContext.getSessionVariable().setSparkAnsiEnabled(false);
    }

    private static CollectionElementExpr element(String sql, boolean ansi) {
        connectContext.getSessionVariable().setSparkAnsiEnabled(ansi);
        StatementBase statement = analyzeSuccess(sql);
        SelectRelation relation = (SelectRelation) ((QueryStatement) statement).getQueryRelation();
        Expr root = relation.getOutputExpression().get(0);
        List<CollectionElementExpr> elements = new ArrayList<>();
        collect(root, elements);
        Assertions.assertEquals(1, elements.size(),
                "expected one collection element in " + sql + " (ansi=" + ansi + "), got " + elements.size());
        return elements.get(0);
    }

    private static void collect(Expr expr, List<CollectionElementExpr> out) {
        if (expr instanceof CollectionElementExpr) {
            out.add((CollectionElementExpr) expr);
        }
        for (Expr child : expr.getChildren()) {
            collect(child, out);
        }
    }

    private static void assertAccess(String sql, boolean ansi, int expected) {
        CollectionElementExpr node = element(sql, ansi);
        Assertions.assertEquals(expected, node.getSparkArrayAccess(),
                sql + " (ansi=" + ansi + "): spark_array_access");
        // contract section 6: the new field takes precedence, the old StarRocks flag stays untouched
        Assertions.assertFalse(node.isCheckIsOutOfBounds(),
                sql + " (ansi=" + ansi + "): checkIsOutOfBounds must stay false");
    }

    @Test
    public void testArraySubscriptAndElementAtRaiseInAnsi() {
        assertAccess("select array(1, 2)[1] from t0", true,
                CollectionElementExpr.SPARK_ARRAY_ACCESS_SUBSCRIPT_ANSI);
        assertAccess("select array(1, 2)[1] from t0", false,
                CollectionElementExpr.SPARK_ARRAY_ACCESS_SUBSCRIPT_LEGACY);
        assertAccess("select element_at(array(1, 2), 1) from t0", true,
                CollectionElementExpr.SPARK_ARRAY_ACCESS_ELEMENT_AT_ANSI);
        assertAccess("select element_at(array(1, 2), 1) from t0", false,
                CollectionElementExpr.SPARK_ARRAY_ACCESS_ELEMENT_AT_LEGACY);
        assertAccess("select elt(1, 'a', 'b') from t0", true,
                CollectionElementExpr.SPARK_ARRAY_ACCESS_ELT_ANSI);
        assertAccess("select elt(1, 'a', 'b') from t0", false,
                CollectionElementExpr.SPARK_ARRAY_ACCESS_ELT_LEGACY);
    }

    @Test
    public void testGetAndTryElementAtReturnNullInBothModes() {
        // get() tolerates an invalid index in both modes and keeps the StarRocks semantics
        assertAccess("select get(array(1, 2), 5) from t0", true,
                CollectionElementExpr.SPARK_ARRAY_ACCESS_NONE);
        assertAccess("select get(array(1, 2), 5) from t0", false,
                CollectionElementExpr.SPARK_ARRAY_ACCESS_NONE);
        // try_element_at is always the LEGACY kind: an invalid index is NULL, index 0 still raises
        assertAccess("select try_element_at(array(1, 2), 5) from t0", true,
                CollectionElementExpr.SPARK_ARRAY_ACCESS_ELEMENT_AT_LEGACY);
        assertAccess("select try_element_at(array(1, 2), 5) from t0", false,
                CollectionElementExpr.SPARK_ARRAY_ACCESS_ELEMENT_AT_LEGACY);
    }

    @Test
    public void testMapMissingKeyReturnsNullInBothModes() {
        // a missing map key is NULL, the diff probe rows 32-34 measured it in both modes
        assertAccess("select map('a', 1)['b'] from t0", true, CollectionElementExpr.SPARK_ARRAY_ACCESS_NONE);
        assertAccess("select map('a', 1)['b'] from t0", false, CollectionElementExpr.SPARK_ARRAY_ACCESS_NONE);
        assertAccess("select element_at(map('a', 1), 'b') from t0", true,
                CollectionElementExpr.SPARK_ARRAY_ACCESS_NONE);
        assertAccess("select element_at(map('a', 1), 'b') from t0", false,
                CollectionElementExpr.SPARK_ARRAY_ACCESS_NONE);
    }

    @Test
    public void testElementAtIndexZeroKeepsTheElementAtKind() {
        // contract section 6: index 0 is an error in both modes, so the analyzer must not reject it itself; the
        // node keeps the element_at kind and the backend reports INVALID_INDEX_OF_ZERO from either kind
        assertAccess("select element_at(array(1, 2), 0) from t0", true,
                CollectionElementExpr.SPARK_ARRAY_ACCESS_ELEMENT_AT_ANSI);
        assertAccess("select element_at(array(1, 2), 0) from t0", false,
                CollectionElementExpr.SPARK_ARRAY_ACCESS_ELEMENT_AT_LEGACY);
    }
}
