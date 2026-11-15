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

import com.starrocks.sql.analyzer.SemanticException;
import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.ast.expression.CastExpr;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.ExprToSql;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.StringLiteral;
import com.starrocks.type.BooleanType;
import com.starrocks.type.DecimalType;
import com.starrocks.type.IntegerType;
import com.starrocks.type.PrimitiveType;
import com.starrocks.type.Type;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/**
 * Phase 2 batch 2 (T2) 3.5: the Spark {@code BooleanEqualityTypeCoercion}. Without ANSI a BOOLEAN compared with a
 * number is the number comparison of its 1/0 value ({@code true = 1} is true, {@code true = 2} and
 * {@code true = 1.5} are false); with ANSI the same comparison is a data type mismatch. A string compared with a
 * BOOLEAN is cast to BOOLEAN in both modes.
 *
 * <p>The expected values are the Spark 4.2.0 measurements of
 * {@code research/evidence-p2/out-t2-42-false.txt} line 7 ({@code true = 1}), line 8 ({@code true = 'true'}) and
 * line 23 ({@code true = 1.5}), and {@code out-t2-42-true.txt} lines 7 and 23 (the ANSI errors). The rule is
 * {@code BooleanEqualityTypeCoercion.scala:41-89}: only {@code EqualTo} and {@code EqualNullSafe} are coerced, and
 * the rule is not part of the ANSI rule set (Analyzer.scala:506-510).
 */
public class SparkTypeCoercionBooleanTest extends SparkTestBase {

    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
    }

    @AfterEach
    public void restoreAnsi() {
        connectContext.getSessionVariable().setSparkAnsiEnabled(false);
    }

    private static Expr analyzed(String sql, boolean ansi) {
        connectContext.getSessionVariable().setSparkAnsiEnabled(ansi);
        StatementBase statement = analyzeSuccess(sql);
        SelectRelation relation = (SelectRelation) ((QueryStatement) statement).getQueryRelation();
        return relation.getSelectList().getItems().get(0).getExpr();
    }

    private static String typeof(String sql, boolean ansi) {
        connectContext.getSessionVariable().setSparkAnsiEnabled(ansi);
        StatementBase statement = analyzeSuccess(sql);
        SelectRelation relation = (SelectRelation) ((QueryStatement) statement).getQueryRelation();
        Expr expr = relation.getOutputExpression().get(0);
        if (expr instanceof StringLiteral) {
            return ((StringLiteral) expr).getValue();
        }
        Expr child = ((FunctionCallExpr) expr).getChild(0);
        Assertions.assertTrue(child instanceof StringLiteral, sql + " child: " + child.getClass().getName());
        return ((StringLiteral) child).getValue();
    }

    private static List<Expr> tree(Expr root) {
        List<Expr> nodes = new ArrayList<>();
        collect(root, nodes);
        return nodes;
    }

    private static void collect(Expr expr, List<Expr> out) {
        out.add(expr);
        for (Expr child : expr.getChildren()) {
            collect(child, out);
        }
    }

    private static void assertTypeof(String expected, String sql, boolean ansi) {
        Assertions.assertEquals(expected, typeof("select typeof(" + sql + ")", ansi),
                sql + " (ansi=" + ansi + ")");
    }

    /**
     * The Spark conversion is written into the analyzed expression as a non implicit CAST, or as one of the
     * batch 3 {@code spark_string_to_*} functions, of the expected side type.
     */
    private static void assertExplicitCastOfTheBooleanSide(String sql, boolean ansi, Type expectedTarget) {
        Expr expr = analyzed(sql, ansi);
        boolean found = tree(expr).stream()
                .filter(node -> (node instanceof CastExpr && !((CastExpr) node).isImplicit())
                        || (node instanceof FunctionCallExpr
                        && ((FunctionCallExpr) node).getFunctionName().startsWith("spark_string_to_")))
                .map(Expr::getType)
                .anyMatch(expectedTarget::equals);
        Assertions.assertTrue(found, "expected an explicit CAST to " + expectedTarget + " in: "
                + ExprToSql.toSql(expr));
    }

    private static void assertAnalyzeFails(String sql, boolean ansi, String expectedMessage) {
        connectContext.getSessionVariable().setSparkAnsiEnabled(ansi);
        try {
            analyzeSuccess(sql);
            Assertions.fail("miss an exception for: " + sql + " (ansi=" + ansi + ")");
        } catch (SemanticException e) {
            Assertions.assertTrue(e.getMessage().contains(expectedMessage),
                    "expected " + expectedMessage + " but got: " + e.getMessage());
        }
    }

    @Test
    public void testNonAnsiBooleanEqualityWithNumbers() {
        // out-t2-42-false.txt line 7: true = 1 is true, true = 0/2 are false; the result type stays BOOLEAN.
        assertTypeof("boolean", "true = 1", false);
        assertTypeof("boolean", "true = 0", false);
        assertTypeof("boolean", "true = 2", false);
        // line 23: true = 1.5 is false (a decimal comparison)
        assertTypeof("boolean", "true = 1.5", false);
        assertTypeof("boolean", "true <=> 1", false);
        assertTypeof("boolean", "true != 1", false);
        // BooleanEqualityTypeCoercion.scala:59-66 casts the BOOLEAN side to the numeric type. After 3.6 the
        // literal 1 is an INT and 1.5 is decimal(2,1).
        assertExplicitCastOfTheBooleanSide("select true = 1", false, IntegerType.INT);
        assertExplicitCastOfTheBooleanSide("select 1 = true", false, IntegerType.INT);
        assertExplicitCastOfTheBooleanSide("select true <=> 1", false, IntegerType.INT);
        assertExplicitCastOfTheBooleanSide("select true = 1.5", false,
                new DecimalType(PrimitiveType.DECIMAL32, 2, 1));
    }

    @Test
    public void testAnsiBooleanEqualityWithNumbersIsAnError() {
        // out-t2-42-true.txt line 7: [DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES] for (true = 1).
        assertAnalyzeFails("select true = 1", true, "[DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES]");
        assertAnalyzeFails("select 1 = true", true, "[DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES]");
        assertAnalyzeFails("select true = 0", true, "[DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES]");
        assertAnalyzeFails("select true = 2", true, "[DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES]");
        // line 23: the same for a decimal.
        assertAnalyzeFails("select true = 1.5", true, "[DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES]");
        assertAnalyzeFails("select true <=> 1", true, "[DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES]");
        assertAnalyzeFails("select true != 1", true, "[DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES]");
    }

    @Test
    public void testBooleanEqualityWithAString() {
        // out-t2-42-false.txt line 8 and out-t2-42-true.txt line 8: true = 'true' and 'true' = true are true in
        // both modes (the string is cast to BOOLEAN, TypeCoercion.scala:163-164 / AnsiStringPromotionTypeCoercion).
        assertTypeof("boolean", "true = 'true'", false);
        assertTypeof("boolean", "true = 'true'", true);
        assertTypeof("boolean", "'true' = true", false);
        assertTypeof("boolean", "'true' = true", true);
        assertExplicitCastOfTheBooleanSide("select true = 'true'", false, BooleanType.BOOLEAN);
        assertExplicitCastOfTheBooleanSide("select true = 'true'", true, BooleanType.BOOLEAN);
    }
}
