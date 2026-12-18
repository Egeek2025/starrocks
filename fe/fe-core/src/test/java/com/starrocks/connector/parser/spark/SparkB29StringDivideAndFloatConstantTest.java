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
import com.starrocks.sql.analyzer.SemanticException;
import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.ast.expression.CastExpr;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.ExprToSql;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.IntLiteral;
import com.starrocks.type.FloatType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/**
 * Batch 29, audit-b29.md section 13. Expected behaviour measured on Spark 3.5.2 and 4.2.0 (the same in both):
 * <ol>
 *   <li>With ANSI on, a string operand of {@code /} is promoted like one of {@code + - * %}
 *   (AnsiStringPromotionTypeCoercion): with an integral operand both sides become BIGINT, so {@code '1.5' / 2}
 *   raises CAST_INVALID_INPUT for BIGINT and {@code '3' / 2} is 1.5; with a fractional or DECIMAL operand DOUBLE;
 *   {@code '3' / '2'} and {@code '3' / null} fail the analysis (BINARY_OP_WRONG_TYPE, "DOUBLE" or "DECIMAL").
 *   The TRY forms promote inside TryEval: {@code try_divide('1.5', 2)}, {@code try_add('1.5', 2)} and
 *   {@code try_add('abc', 2.5D)} are NULL. With ANSI off nothing changes (a string is a DOUBLE).</li>
 *   <li>A FLOAT constant widened to DOUBLE (or converted to a DECIMAL or an integer) has the value of the FLOAT:
 *   {@code cast(cast(0.1 as float) as double)} is 0.10000000149011612, the frontend folded it to 0.1.</li>
 * </ol>
 */
public class SparkB29StringDivideAndFloatConstantTest extends SparkTestBase {
    private String savedVersion;
    private String savedAnsi;

    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
    }

    @BeforeEach
    public void save() {
        SessionVariable sv = connectContext.getSessionVariable();
        savedVersion = sv.getSparkVersion();
        savedAnsi = sv.getSparkAnsiEnabledRaw();
    }

    @AfterEach
    public void restore() {
        SessionVariable sv = connectContext.getSessionVariable();
        sv.setSparkVersion(savedVersion);
        sv.setSparkAnsiEnabledRaw(savedAnsi);
        sv.setSqlDialect("spark");
    }

    private static void session(String version, boolean ansi) {
        SessionVariable sv = connectContext.getSessionVariable();
        sv.setSparkVersion(version);
        sv.setSparkAnsiEnabled(ansi);
    }

    private static Expr analyzedOutput(String sql) {
        StatementBase statement = analyzeSuccess(sql);
        SelectRelation relation = (SelectRelation) ((QueryStatement) statement).getQueryRelation();
        return relation.getOutputExpression().get(0);
    }

    private static List<Expr> tree(Expr root) {
        List<Expr> nodes = new ArrayList<>();
        List<Expr> pending = new ArrayList<>();
        pending.add(root);
        while (!pending.isEmpty()) {
            Expr expr = pending.remove(pending.size() - 1);
            nodes.add(expr);
            pending.addAll(expr.getChildren());
        }
        return nodes;
    }

    private static List<FunctionCallExpr> calls(Expr root, String name) {
        List<FunctionCallExpr> found = new ArrayList<>();
        for (Expr node : tree(root)) {
            if (node instanceof FunctionCallExpr call && name.equalsIgnoreCase(call.getFunctionName())) {
                found.add(call);
            }
        }
        return found;
    }

    private static boolean hasTryCastFromString(Expr root) {
        return tree(root).stream().anyMatch(node -> node instanceof CastExpr && ((CastExpr) node).isTryCast()
                && node.getChild(0).getType().isStringType() && node.getType().isBigint());
    }

    /** The mode argument of every spark_string_to_double call (LEGACY 0, ANSI 1, TRY 2). */
    private static List<Long> stringToDoubleModes(Expr root) {
        List<Long> modes = new ArrayList<>();
        for (FunctionCallExpr call : calls(root, "spark_string_to_double")) {
            Expr mode = call.getChild(1);
            while (mode instanceof CastExpr) {
                mode = mode.getChild(0);
            }
            modes.add(((IntLiteral) mode).getValue());
        }
        return modes;
    }

    private static void assertAnalysisFails(String sql, String expected) {
        try {
            analyzeSuccess(sql);
            Assertions.fail("miss an exception for: " + sql);
        } catch (SemanticException e) {
            Assertions.assertTrue(e.getMessage().contains(expected), sql + ": " + e.getMessage());
        }
    }

    @Test
    public void testAnsiStringDividePromotesToBigintWithAnIntegral() {
        for (String version : new String[] {"3.5", "4.2"}) {
            session(version, true);
            for (String sql : new String[] {"select '1.5' / 2", "select 2 / '1.5'", "select ta / 2 from tall",
                    "select '1.5' / cast(2 as tinyint)", "select '1e2' / 2"}) {
                Expr expr = analyzedOutput(sql);
                String text = version + " " + sql + ": " + ExprToSql.toSql(expr);
                Assertions.assertFalse(calls(expr, "spark_string_to_bigint_ansi").isEmpty(), text);
                Assertions.assertTrue(calls(expr, "spark_string_to_double").isEmpty(), text);
                Assertions.assertFalse(calls(expr, "spark_divide").isEmpty(), text);
                Assertions.assertEquals(FloatType.DOUBLE, expr.getType(), text);
            }
            // a fractional or DECIMAL operand: DOUBLE, the raising ANSI parser as before
            for (String sql : new String[] {"select '1.5' / 2.5", "select '1.5' / 2.5D",
                    "select '1.5' / cast(2 as float)"}) {
                Expr expr = analyzedOutput(sql);
                String text = version + " " + sql + ": " + ExprToSql.toSql(expr);
                Assertions.assertTrue(calls(expr, "spark_string_to_bigint_ansi").isEmpty(), text);
                Assertions.assertEquals(List.of(1L), stringToDoubleModes(expr), text);
            }
        }
    }

    @Test
    public void testAnsiStringDivideWithoutANumericPromotionFails() {
        for (String version : new String[] {"3.5", "4.2"}) {
            session(version, true);
            for (String sql : new String[] {"select '3' / '2'", "select '3' / null", "select try_divide('3', '2')",
                    "select ta / ta from tall"}) {
                assertAnalysisFails(sql, "[DATATYPE_MISMATCH.BINARY_OP_WRONG_TYPE]");
                assertAnalysisFails(sql, "requires the input type (\"DOUBLE\" or \"DECIMAL\"), not \"STRING\"");
            }
        }
    }

    @Test
    public void testTryArithmeticPromotesAStringWithoutRaising() {
        for (String version : new String[] {"3.5", "4.2"}) {
            session(version, true);
            for (String sql : new String[] {"select try_divide('1.5', 2)", "select try_divide(2, ta) from tall",
                    "select try_add('1.5', 2)", "select try_subtract(ta, 2) from tall",
                    "select try_multiply('1.5', 2)"}) {
                Expr expr = analyzedOutput(sql);
                String text = version + " " + sql + ": " + ExprToSql.toSql(expr);
                Assertions.assertTrue(calls(expr, "spark_string_to_bigint_ansi").isEmpty(), text);
                Assertions.assertTrue(hasTryCastFromString(expr), text);
            }
            // a fractional operand: the non-raising DOUBLE parser
            for (String sql : new String[] {"select try_add('abc', 2.5D)", "select try_divide('abc', 2.5D)"}) {
                Expr expr = analyzedOutput(sql);
                String text = version + " " + sql + ": " + ExprToSql.toSql(expr);
                Assertions.assertFalse(stringToDoubleModes(expr).isEmpty(), text);
                Assertions.assertFalse(stringToDoubleModes(expr).contains(1L), text);
            }
        }
        session("4.2", true);
        Expr mod = analyzedOutput("select try_mod('1.5', 2)");
        Assertions.assertTrue(calls(mod, "spark_string_to_bigint_ansi").isEmpty(), ExprToSql.toSql(mod));
        Assertions.assertTrue(hasTryCastFromString(mod), ExprToSql.toSql(mod));
        // the operators themselves still raise
        Expr add = analyzedOutput("select '1.5' + 2");
        Assertions.assertFalse(calls(add, "spark_string_to_bigint_ansi").isEmpty(), ExprToSql.toSql(add));
    }

    @Test
    public void testNonAnsiStringDivideIsUnchanged() {
        for (String version : new String[] {"3.5", "4.2"}) {
            session(version, false);
            for (String sql : new String[] {"select '1.5' / 2", "select '3' / '2'", "select '3' / null",
                    "select try_divide('1.5', 2)", "select try_add('1.5', 2)"}) {
                Expr expr = analyzedOutput(sql);
                String text = version + " " + sql + ": " + ExprToSql.toSql(expr);
                Assertions.assertTrue(calls(expr, "spark_string_to_bigint_ansi").isEmpty(), text);
                Assertions.assertFalse(hasTryCastFromString(expr), text);
                Assertions.assertFalse(stringToDoubleModes(expr).isEmpty(), text);
                Assertions.assertFalse(stringToDoubleModes(expr).contains(1L), text);
            }
        }
    }

    @Test
    public void testFloatConstantWidensWithTheFloatValue() throws Exception {
        for (String version : new String[] {"3.5", "4.2"}) {
            for (boolean ansi : new boolean[] {false, true}) {
                session(version, ansi);
                // Spark: 0.10000000149011612, 0.100000001490116120, 16777216, 3.3999999521443642E38
                assertPlanContains("select cast(cast(0.1 as float) as double) from t0", "0.10000000149011612");
                assertPlanContains("select cast(cast(0.1D as float) as double) from t0", "0.10000000149011612");
                // the DECIMAL conversion runs in the backend (spark_cast_decimal) on the widened FLOAT value; the
                // value 0.100000001490116120 is checked by test_spark_b29_string_divide_float
                assertPlanContains("select cast(cast(0.1 as float) as decimal(20,18)) from t0",
                        "spark_cast_decimal(0.10000000149011612, 20, 18");
                assertPlanContains("select cast(cast(3.4e38 as float) as double) from t0", "3.3999999521443642E38");
                // a FLOAT value exactly representable keeps its folding
                assertPlanContains("select cast(cast(1.5 as float) as double) from t0", "1.5");
                // the FLOAT in the middle is not reduced away (section 13.5): Spark gives 1.6777216E7 for the INT
                // 16777217, the reduced CAST(tc AS DOUBLE) gave 16777217
                assertPlanContains("select cast(cast(tc as float) as double) from tall", "as float)");
                assertPlanContains("select cast(cast(td as float) as bigint) from tall", "as float)");
                // a FLOAT constant cast to an integer has the FLOAT value (section 13.6): Spark 16777216 for each, the
                // analysis time fold printed the literal 16777217 (Project "<slot 4> : 16777217")
                assertPlanContains("select cast(cast(16777217 as float) as bigint) from t0", ": 16777216");
                assertPlanContains("select cast(cast(16777217L as float) as bigint) from t0", ": 16777216");
                assertPlanContains("select cast(cast(16777217D as float) as int) from t0", ": 16777216");
                assertPlanContains("select cast(16777217F as bigint) from t0", ": 16777216");
                if (!ansi) {
                    // Java's narrowing saturates the FLOAT infinity: Spark 2147483647
                    assertPlanContains("select cast(cast(1e39 as float) as int) from t0", ": 2147483647");
                }
            }
        }
    }

    @Test
    public void testExponentLiteralIsADouble() throws Exception {
        // Spark 3.5.2 / 4.2.0: typeof(1e-1) and typeof(2.5e0) are double, 1e-1 + 0D is 0.1 and 1e-1 * 3 is the
        // DOUBLE 0.30000000000000004 with ANSI off as well
        for (String version : new String[] {"3.5", "4.2"}) {
            for (boolean ansi : new boolean[] {false, true}) {
                session(version, ansi);
                Assertions.assertEquals(FloatType.DOUBLE, analyzedOutput("select 1e-1").getType());
                Assertions.assertEquals(FloatType.DOUBLE, analyzedOutput("select 2.5e0").getType());
                Assertions.assertEquals(FloatType.DOUBLE, analyzedOutput("select 1e-1 * 3").getType());
                String plan = getFragmentPlan("select 1e-1 + 0D from t0");
                Assertions.assertFalse(plan.contains("0.10000000149011612"), plan);
            }
        }
    }

    @Test
    public void testNativeDialectKeepsItsFloatFolding() throws Exception {
        connectContext.getSessionVariable().setSqlDialect("StarRocks");
        String plan = getFragmentPlan("select cast(cast(0.1 as float) as double) from t0");
        Assertions.assertFalse(plan.contains("0.10000000149011612"), plan);
    }
}
