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
import com.starrocks.sql.ast.expression.ArithmeticExpr;
import com.starrocks.sql.ast.expression.CastExpr;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.ExprToSql;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.IntLiteral;
import com.starrocks.type.IntegerType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Phase 2 batch 3 (T3), unary minus and {@code abs}. The parser writes {@code -x} as {@code (-1) * x} with the
 * {@code dialectUnaryMinus} flag. Spark wraps instead of widening ({@code -(-2147483648)} is -2147483648 in LEGACY
 * mode and raises ARITHMETIC_OVERFLOW with ANSI mode on), so the analyzer has to turn it into {@code spark_negate};
 * {@code abs} likewise becomes {@code spark_abs}. The expected values are the Spark 3.5.2/4.2.0 measurements of
 * {@code research/evidence-p2/out-t3-35-false.txt} rows 5-6 and {@code out-t3-42-true.txt} rows 6-7 (that file
 * starts with a one line {@code SPARK 4.2.0 ansi true} header).
 */
public class SparkAnsiUnaryMinusTest extends SparkTestBase {

    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
    }

    @AfterEach
    public void restoreAnsi() {
        connectContext.getSessionVariable().setSparkAnsiEnabled(false);
    }

    private static Expr output(String sql, boolean ansi) {
        connectContext.getSessionVariable().setSparkAnsiEnabled(ansi);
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

    private static long evalMode(FunctionCallExpr call) {
        Expr mode = call.getChild(call.getChildren().size() - 1);
        while (mode instanceof CastExpr) {
            mode = mode.getChild(0);
        }
        Assertions.assertTrue(mode instanceof IntLiteral,
                "the last argument of " + call.getFunctionName() + " is not a constant: "
                        + mode.getClass().getName());
        return ((IntLiteral) mode).getLongValue();
    }

    private static void assertCall(Expr root, String name, int mode) {
        FunctionCallExpr call = findFunction(root, name);
        Assertions.assertNotNull(call, "expected " + name + " in " + ExprToSql.toSql(root));
        Assertions.assertEquals(mode, evalMode(call), name + " eval_mode");
    }

    @Test
    public void testParserKeepsTheUnaryMinusMarker() {
        // the parse result stays (-1) * x with the marker; the analyzer decides the Spark meaning from it
        StatementBase statement = parseOne("select -v1 from t0");
        SelectRelation relation = (SelectRelation) ((QueryStatement) statement).getQueryRelation();
        Expr root = relation.getSelectList().getItems().get(0).getExpr();
        Assertions.assertTrue(root instanceof ArithmeticExpr, root.getClass().getName());
        ArithmeticExpr multiply = (ArithmeticExpr) root;
        Assertions.assertEquals(ArithmeticExpr.Operator.MULTIPLY, multiply.getOp());
        Assertions.assertTrue(multiply.isDialectUnaryMinus(), "-v1 lost the dialectUnaryMinus marker");
    }

    @Test
    public void testIntegerNegateUsesSparkNegate() {
        for (boolean ansi : new boolean[] {true, false}) {
            Expr expr = output("select -v1 from t0", ansi);
            assertCall(expr, "spark_negate",
                    ansi ? SparkEvalMode.ANSI.code() : SparkEvalMode.LEGACY.code());
            // Spark's UnaryMinus keeps the type of its child; the StarRocks (-1) * BIGINT would be BIGINT as
            // well, but the value has to wrap in LEGACY mode instead of being evaluated by the native multiply
            Assertions.assertEquals(IntegerType.BIGINT, expr.getType(), "ansi=" + ansi);
        }
    }

    @Test
    public void testAbsUsesSparkAbs() {
        for (boolean ansi : new boolean[] {true, false}) {
            Expr expr = output("select abs(v1) from t0", ansi);
            assertCall(expr, "spark_abs",
                    ansi ? SparkEvalMode.ANSI.code() : SparkEvalMode.LEGACY.code());
            Assertions.assertEquals(IntegerType.BIGINT, expr.getType(), "ansi=" + ansi);
        }
    }

    @Test
    public void testNestedUnaryMinusIsRewrittenToo() {
        // -(-2147483648) is the case of the measurement: the inner literal is an INT, the outer minus wraps in
        // LEGACY mode and raises ARITHMETIC_OVERFLOW in ANSI mode
        Expr expr = output("select -(-2147483648) from t0", true);
        Assertions.assertNotNull(findFunction(expr, "spark_negate"),
                "expected spark_negate in " + ExprToSql.toSql(expr));
    }
}
