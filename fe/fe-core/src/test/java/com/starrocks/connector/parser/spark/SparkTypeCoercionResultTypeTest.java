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

import com.starrocks.server.GlobalStateMgr;
import com.starrocks.sql.analyzer.Analyzer;
import com.starrocks.sql.analyzer.SemanticException;
import com.starrocks.sql.ast.CreateViewStmt;
import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.ast.expression.CastExpr;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.ExprToSql;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.StringLiteral;
import com.starrocks.sql.parser.SqlParser;
import com.starrocks.type.FloatType;
import com.starrocks.type.IntegerType;
import com.starrocks.type.Type;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Phase 2 batch 2 (T2) 3.7: the remaining Spark result types. {@code div} is always BIGINT (Spark's
 * {@code IntegralDivide} has {@code dataType = LongType}), {@code %} keeps the operand type, a unary minus or
 * {@code abs} on a string is DOUBLE in both modes (Spark's implicit cast of a string argument to a numeric type),
 * and {@code date_add}/{@code date_sub} accept a string day count.
 *
 * <p>The expected types are the Spark 4.2.0 measurements of {@code research/evidence-p2/out-t2-42-false.txt} lines
 * 14, 17 and 18 and {@code out-t2-42-true.txt} lines 14, 17 and 18; the date plus string error is line 24.
 */
public class SparkTypeCoercionResultTypeTest extends SparkTestBase {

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
     * The Spark conversion to the target is written into the expression: an explicit CAST for a non string
     * source, or one of the batch 3 {@code spark_string_to_*} functions for a string source.
     */
    private static void assertExplicitCast(String sql, boolean ansi, Type expectedTarget) {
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
    public void testDivIsBigint() {
        for (boolean ansi : new boolean[] {false, true}) {
            // out-t2-42-{false,true}.txt line 17: typeof(1 div 2) is bigint
            assertTypeof("bigint", "1 div 2", ansi);
            assertTypeof("bigint", "1L div 2", ansi);
            assertTypeof("bigint", "1.5 div 2", ansi);
            // IntegralDivide casts both operands to LONG; the conversion is stored in the analyzed expression
            assertExplicitCast("select 1 div 2", ansi, IntegerType.BIGINT);
        }
    }

    @Test
    public void testModKeepsThePromotedType() {
        // line 17: typeof(5 % 2) is int, typeof('5' % 2) is double without ANSI and bigint with ANSI
        assertTypeof("int", "5 % 2", false);
        assertTypeof("int", "5 % 2", true);
        assertTypeof("double", "'5' % 2", false);
        assertTypeof("bigint", "'5' % 2", true);
    }

    @Test
    public void testUnaryMinusAndAbsOnAStringAreDouble() {
        for (boolean ansi : new boolean[] {false, true}) {
            // line 18: typeof(-'1') and typeof(abs('-1')) are double in both modes
            assertTypeof("double", "-'1'", ansi);
            assertTypeof("double", "abs('-1')", ansi);
            assertExplicitCast("select -'1'", ansi, FloatType.DOUBLE);
            assertExplicitCast("select abs('-1')", ansi, FloatType.DOUBLE);
        }
    }

    @Test
    public void testDateAddAndDateSubWithStringDays() {
        for (boolean ansi : new boolean[] {false, true}) {
            // line 14: date_add('2026-01-01','1') is date 2026-01-02 in both modes
            assertTypeof("date", "date_add('2026-01-01', '1')", ansi);
            assertTypeof("date", "date_sub('2026-01-01', '1')", ansi);
        }
    }

    @Test
    public void testDatePlusAStringStaysAnError() {
        // line 24: date + string is a date_add mismatch, because the string is promoted to DOUBLE, in both modes
        assertAnalyzeFails("select date'2026-01-01' + '1'", false,
                "[DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE]");
        assertAnalyzeFails("select date'2026-01-01' + '1'", true,
                "[DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE]");
    }

    // ------------------------------------------------ view

    private static CreateViewStmt createView(String name, String select) throws Exception {
        CreateViewStmt createView = (CreateViewStmt) SqlParser.parse("CREATE VIEW " + name + " AS " + select,
                connectContext.getSessionVariable()).get(0);
        Analyzer.analyze(createView, connectContext);
        GlobalStateMgr.getCurrentState().getLocalMetastore().createView(createView);
        return createView;
    }

    @Test
    public void testViewKeepsTheDivAndBooleanCoercions() throws Exception {
        connectContext.getSessionVariable().setSparkAnsiEnabled(false);
        CreateViewStmt view = createView("v_t2_div_boolean", "select 1 div 2 c1, true = 1 c2");
        String definition = view.getInlineViewDef().toLowerCase(Locale.ROOT);
        // the analysis time CASTs are written into the stored definition, so a view read in an ANSI session keeps
        // the BIGINT div and the BOOLEAN equality; a bare integer literal in the text has no marker (the view body
        // is re-parsed as StarRocks SQL, where an integer literal is TINYINT), so only the CASTs are covered here.
        // The re-parse is StarRocks SQL because an internal view reads its body back through View#getQueryStatement,
        // whose SqlParser.parse(inlineViewDef, sqlMode) builds a fresh SessionVariable (default StarRocks dialect);
        // ConnectorView#parseDefinition spells the same rule out for a Spark dialect session.
        Assertions.assertTrue(definition.contains("cast"), definition);
        for (boolean ansi : new boolean[] {false, true}) {
            Assertions.assertEquals("bigint", typeof("select typeof(c1) from v_t2_div_boolean", ansi));
            Assertions.assertEquals("boolean", typeof("select typeof(c2) from v_t2_div_boolean", ansi));
        }
    }
}
