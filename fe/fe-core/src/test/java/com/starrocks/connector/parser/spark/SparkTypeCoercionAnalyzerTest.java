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
import com.starrocks.sql.ast.expression.CaseExpr;
import com.starrocks.sql.ast.expression.CastExpr;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.ExprToSql;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.InPredicate;
import com.starrocks.sql.ast.expression.LikePredicate;
import com.starrocks.type.BooleanType;
import com.starrocks.type.DecimalType;
import com.starrocks.type.FloatType;
import com.starrocks.type.IntegerType;
import com.starrocks.type.NullType;
import com.starrocks.type.PrimitiveType;
import com.starrocks.type.Type;
import com.starrocks.type.VarcharType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Phase 2 batch 2 (T2): the Spark dialect's arithmetic, comparison, IN and AND/OR operands are analyzed with
 * Spark's type coercion and the conversion Spark inserts is written into the expression, so a view keeps it. The
 * expected types are the Spark 4.2.0 measurements of {@code research/evidence-p2/out-t2-42-{false,true}.txt}
 * (3.5 and 4.2 agree) and the probes in {@code research/ansi-probe/cmp-an.txt}; the rules are the line by line
 * port in {@link SparkTypeCoercion}.
 *
 * <p>Only the four visitors are in this package: function arguments, BOOLEAN equality and integer literals are
 * later packages, so the tests here do not depend on them.
 */
public class SparkTypeCoercionAnalyzerTest extends SparkTestBase {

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

    /**
     * The Spark conversion is written into the expression: an explicit CAST for a non string source, or one of
     * the batch 3 {@code spark_string_to_*} functions for a string source (which replaced the explicit cast).
     */
    private static boolean hasExplicitCast(Expr expr) {
        return tree(expr).stream().anyMatch(node ->
                (node instanceof CastExpr && !((CastExpr) node).isImplicit())
                        || (node instanceof FunctionCallExpr
                        && ((FunctionCallExpr) node).getFunctionName().startsWith("spark_string_to_")));
    }

    private static boolean hasFunction(Expr expr, String name) {
        return tree(expr).stream().anyMatch(node -> node instanceof FunctionCallExpr
                && name.equals(((FunctionCallExpr) node).getFunctionName()));
    }

    private static void assertType(Type expected, String sql, boolean ansi) {
        Expr expr = analyzed(sql, ansi);
        Assertions.assertEquals(expected, expr.getType(), sql + " (ansi=" + ansi + "): " + ExprToSql.toSql(expr));
    }

    private static void assertHasExplicitCast(String sql, boolean ansi) {
        Expr expr = analyzed(sql, ansi);
        Assertions.assertTrue(hasExplicitCast(expr),
                "expected the Spark conversion in the analyzed expression: " + ExprToSql.toSql(expr));
    }

    private static void assertHasFunction(String sql, boolean ansi, String function) {
        Expr expr = analyzed(sql, ansi);
        Assertions.assertTrue(hasFunction(expr, function),
                "expected " + function + " in the analyzed expression: " + ExprToSql.toSql(expr));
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

    // ---------------------------------------------------------------- arithmetic

    @Test
    public void testNonAnsiStringArithmetic() {
        // StringPromotionTypeCoercion.scala:48-52 casts a string operand to DOUBLE.
        // t2.sql line 1: typeof('1'+1), typeof('1'+1.5), typeof('1'+1.5D), typeof('1'*2L) are all double.
        assertType(FloatType.DOUBLE, "select '1' + 1", false);
        assertType(FloatType.DOUBLE, "select '1' + 1.5", false);
        assertType(FloatType.DOUBLE, "select '1' * 2L", false);
        // t2.sql line 17: typeof('5' % 2) is double
        assertType(FloatType.DOUBLE, "select '5' % 2", false);
        // the conversion is written into the expression (the implicit cast of the StarRocks rule is not printed)
        assertHasExplicitCast("select '1' + 1", false);
    }

    @Test
    public void testAnsiStringArithmetic() {
        // AnsiStringPromotionTypeCoercion.scala:92-108: string + integral -> BIGINT, string + fractional -> DOUBLE.
        // t2.sql line 1 (ansi=true): typeof('1'+1) is bigint, typeof('1'+1.5) is double.
        assertType(IntegerType.BIGINT, "select '1' + 1", true);
        assertType(FloatType.DOUBLE, "select '1' + 1.5", true);
        // t2.sql line 2 (ansi=true) fails when evaluated ('1.5' cannot be cast to BIGINT), but the analyzed type
        // is BIGINT
        assertType(IntegerType.BIGINT, "select '1.5' + 1", true);
        assertType(IntegerType.BIGINT, "select '1' * 2L", true);
        assertType(IntegerType.BIGINT, "select '5' % 2", true);
        assertHasFunction("select '1' + 1", true, "spark_string_to_bigint_ansi");
        assertHasExplicitCast("select '1' + 1.5", true);
    }

    @Test
    public void testArithmeticRule() {
        Type tinyint = IntegerType.TINYINT;
        Type varchar = VarcharType.VARCHAR;
        Type decimal = new DecimalType(PrimitiveType.DECIMAL64, 10, 2);
        // non ANSI: StringPromotionTypeCoercion.scala:44-53 casts the string operand to DOUBLE
        Assertions.assertEquals(Optional.of(FloatType.DOUBLE),
                SparkTypeCoercion.arithmetic(varchar, tinyint, false), "string + integral (non ANSI)");
        Assertions.assertEquals(Optional.of(FloatType.DOUBLE),
                SparkTypeCoercion.arithmetic(decimal, varchar, false), "decimal + string (non ANSI)");
        Assertions.assertEquals(Optional.of(FloatType.DOUBLE),
                SparkTypeCoercion.arithmetic(varchar, varchar, false), "string + string (non ANSI)");
        Assertions.assertEquals(Optional.of(FloatType.DOUBLE),
                SparkTypeCoercion.arithmetic(varchar, NullType.NULL, false), "string + NULL (non ANSI)");
        // a BOOLEAN is excluded from the string promotion in non ANSI mode (TypeCoercion.scala:112-119)
        Assertions.assertEquals(Optional.empty(),
                SparkTypeCoercion.arithmetic(varchar, BooleanType.BOOLEAN, false), "string + boolean (non ANSI)");
        // ANSI: AnsiStringPromotionTypeCoercion.scala:92-108
        Assertions.assertEquals(Optional.of(IntegerType.BIGINT),
                SparkTypeCoercion.arithmetic(varchar, tinyint, true), "string + integral (ANSI)");
        Assertions.assertEquals(Optional.of(IntegerType.BIGINT),
                SparkTypeCoercion.arithmetic(IntegerType.BIGINT, varchar, true), "integral + string (ANSI)");
        Assertions.assertEquals(Optional.of(FloatType.DOUBLE),
                SparkTypeCoercion.arithmetic(varchar, decimal, true), "string + decimal (ANSI)");
        Assertions.assertEquals(Optional.of(FloatType.DOUBLE),
                SparkTypeCoercion.arithmetic(FloatType.DOUBLE, varchar, true), "double + string (ANSI)");
        // string + NULL is a STRING in ANSI mode, which is not an arithmetic operand type
        Assertions.assertEquals(Optional.empty(),
                SparkTypeCoercion.arithmetic(varchar, NullType.NULL, true), "string + NULL (ANSI)");
        Assertions.assertEquals(Optional.empty(),
                SparkTypeCoercion.arithmetic(varchar, varchar, true), "string + string (ANSI)");
        // no string operand: the StarRocks arithmetic decides in both modes
        Assertions.assertEquals(Optional.empty(),
                SparkTypeCoercion.arithmetic(IntegerType.INT, decimal, false), "int + decimal (non ANSI)");
        Assertions.assertEquals(Optional.empty(),
                SparkTypeCoercion.arithmetic(IntegerType.INT, decimal, true), "int + decimal (ANSI)");
        Assertions.assertEquals(Optional.empty(),
                SparkTypeCoercion.arithmetic(IntegerType.INT, IntegerType.BIGINT, true), "int + bigint (ANSI)");
    }

    @Test
    public void testNonStringArithmeticUsesTheSparkDecimalResult() {
        // No string operand: Spark's integer width rule is phase2-T3. The DECIMAL + - * keep the native DECIMAL
        // operator wrapped in spark_decimal_check with the statement's mode, in LEGACY as well: Spark's non ANSI
        // arithmetic returns NULL on an overflow too (measured: decimal(38,0) + 1 is NULL with ansi=false,
        // tools/spark-compat/diff/results/spark_LEGACY.jsonl line 146). The statement type is therefore Spark's
        // in both ANSI settings.
        // typeof(1 + 1.5) is decimal(3,1) on Spark 3.5.2/4.2.0 in both ANSI settings
        // (research/evidence-p2/out-t2-35-false.txt, out-t2-35-true.txt, out-t2-42-false.txt and
        // out-t2-42-true.txt line 15, which is the 14th SQL row because each file starts with a one line header)
        assertType(new DecimalType(PrimitiveType.DECIMAL32, 3, 1), "select 1 + 1.5", false);
        assertType(new DecimalType(PrimitiveType.DECIMAL32, 3, 1), "select 1 + 1.5", true);
        // decimal(2,1) + decimal(3,2) = decimal(4,2) in both engines and both modes
        assertType(new DecimalType(PrimitiveType.DECIMAL32, 4, 2), "select 1.5 + 2.25", false);
        assertType(new DecimalType(PrimitiveType.DECIMAL32, 4, 2), "select 1.5 + 2.25", true);
        // typeof(1.5 * 2.25) is decimal(6,3) on Spark 3.5.2/4.2.0 in both ANSI settings (same out-t2 row)
        assertType(new DecimalType(PrimitiveType.DECIMAL32, 6, 3), "select 1.5 * 2.25", false);
        assertType(new DecimalType(PrimitiveType.DECIMAL32, 6, 3), "select 1.5 * 2.25", true);
        // both modes carry the check, so the backend applies Spark's overflow rule for the mode
        for (boolean ansi : new boolean[] {false, true}) {
            Expr expr = analyzed("select 1.5 + 2.25", ansi);
            Assertions.assertTrue(hasFunction(expr, "spark_decimal_check"),
                    "the DECIMAL arithmetic is checked in both modes (ansi=" + ansi + "): "
                            + ExprToSql.toSql(expr));
        }
    }

    // ---------------------------------------------------------------- comparison

    @Test
    public void testNonAnsiComparison() {
        // t2.sql line 3: 1 = '1.5', 1 = '1' and 1.5 = '1.5' are all true; the string is cast to the other type
        assertType(BooleanType.BOOLEAN, "select 1 = '1'", false);
        assertHasFunction("select 1 = '1'", false, "spark_string_to_int");
        assertType(BooleanType.BOOLEAN, "select 1 = '1.5'", false);
        // findCommonTypeForBinaryComparison: a DECIMAL with a scale and a string compare as DOUBLE
        assertHasExplicitCast("select 1.5 = '1.5'", false);
        // t2.sql line 5: a date or timestamp compared with a string uses the date type
        assertType(BooleanType.BOOLEAN, "select date'2026-01-01' = '2026-01-01'", false);
        assertHasExplicitCast("select date'2026-01-01' = '2026-01-01'", false);
        assertType(BooleanType.BOOLEAN, "select timestamp'2026-01-01 00:00:00' > '2025-12-31'", false);
        assertHasExplicitCast("select timestamp'2026-01-01 00:00:00' > '2025-12-31'", false);
    }

    @Test
    public void testAnsiComparison() {
        // AnsiStringPromotionTypeCoercion.scala:92-108: string + INT compares as BIGINT
        assertType(BooleanType.BOOLEAN, "select 1 = '1'", true);
        assertHasFunction("select 1 = '1'", true, "spark_string_to_bigint_ansi");
        assertHasFunction("select 1 = '1.5'", true, "spark_string_to_bigint_ansi");
        // string + DATE compares as DATE
        assertType(BooleanType.BOOLEAN, "select date'2026-01-01' = '2026-01-01'", true);
        assertHasExplicitCast("select date'2026-01-01' = '2026-01-01'", true);
    }

    // ---------------------------------------------------------------- IN

    @Test
    public void testNonAnsiInPromotion() {
        // InTypeCoercion (TypeCoercionHelper.scala:299-306) uses findWiderCommonType; non ANSI a string wins,
        // so 1 in ('1','a') compares strings (t2.sql line 4: 1 in ('x') is false, 1 in ('1') is true).
        assertType(BooleanType.BOOLEAN, "select 1 in ('1', 'a')", false);
        assertHasExplicitCast("select 1 in ('1', 'a')", false);
        // the measured non ANSI result is false, not an error
        assertType(BooleanType.BOOLEAN, "select 1 in ('x')", false);
    }

    @Test
    public void testAnsiInPromotion() {
        // ansi=true: the common type of INT and a string is BIGINT (t2.sql line 4 fails at evaluation with
        // CAST_INVALID_INPUT, the analyzed type is BOOLEAN)
        assertType(BooleanType.BOOLEAN, "select 1 in ('1', 'a')", true);
        assertHasFunction("select 1 in ('1', 'a')", true, "spark_string_to_bigint_ansi");
    }

    @Test
    public void testAnsiInEvaluatesTheListLazily() {
        // Spark's In.eval walks the list and returns true at the first match, so the later items are never
        // evaluated: 1 in ('1','a') is true in ANSI mode although the cast of 'a' would raise (measured ansi_an_19,
        // tools/spark-compat/diff/results/spark_LEGACY_ansi.jsonl line 76). The analyzer writes the lazy form
        // CASE WHEN value IS NULL THEN NULL ELSE (value = item1 OR value = item2) END, which the backend evaluates
        // lazily (SparkFunctionRewriter#rewriteInPredicate).
        Expr expr = analyzed("select 1 in ('1', 'a')", true);
        Assertions.assertTrue(expr instanceof CaseExpr, ExprToSql.toSql(expr));
        Assertions.assertTrue(hasFunction(expr, "spark_string_to_bigint_ansi"), ExprToSql.toSql(expr));
        // the non ANSI predicate keeps the plain IN: the string wins the common type there, so no cast can raise
        Expr legacy = analyzed("select 1 in ('1', 'a')", false);
        Assertions.assertTrue(legacy instanceof InPredicate, ExprToSql.toSql(legacy));
    }

    // ---------------------------------------------------------------- LIKE / RLIKE

    @Test
    public void testLikeOperandsAreImplicitlyCastToString() {
        // Spark's StringRegexExpression extends ImplicitCastInputTypes with Seq(StringType, StringType), so a non
        // string operand is implicitly cast to STRING: 'abc' like 1 compares 'abc' with '1' and is false (measured
        // ansi_an_74, tools/spark-compat/diff/results/spark_LEGACY_ansi.jsonl line 131) where StarRocks rejects the
        // integer operand. RLIKE goes through the same expression.
        assertType(BooleanType.BOOLEAN, "select 'abc' like 1", true);
        assertType(BooleanType.BOOLEAN, "select 'abc' like 1", false);
        assertType(BooleanType.BOOLEAN, "select 'abc' rlike 1", true);
        Expr expr = analyzed("select 'abc' like 1", true);
        Assertions.assertTrue(expr instanceof LikePredicate, ExprToSql.toSql(expr));
        Assertions.assertTrue(hasExplicitCast(expr), "the integer operand is cast: " + ExprToSql.toSql(expr));
    }

    // ---------------------------------------------------------------- AND / OR

    @Test
    public void testCompoundPredicateRequiresBooleanOperands() {
        // Spark does not promote a number to BOOLEAN for AND/OR in either mode (measured on 4.2.0):
        // true and 1 -> [DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES] incompatible types ("BOOLEAN" and "INT")
        assertAnalyzeFails("select true and 1", false, "[DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES]");
        assertAnalyzeFails("select true or 0", false, "[DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES]");
        assertAnalyzeFails("select true and 1", true, "[DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES]");
        assertAnalyzeFails("select true or 0", true, "[DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES]");
        // both sides the same non boolean type: Spark's other error class
        assertAnalyzeFails("select 1 and 1", true, "[DATATYPE_MISMATCH.BINARY_OP_WRONG_TYPE]");
        // a NULL operand is fine
        assertType(BooleanType.BOOLEAN, "select true and null", false);
        assertType(BooleanType.BOOLEAN, "select true and null", true);
    }

    @Test
    public void testAnsiCompoundPredicatePromotesAStringToBoolean() {
        // AnsiStringPromotionTypeCoercion.scala:92-108: string + BOOLEAN is BOOLEAN; measured true and '1' is true
        assertType(BooleanType.BOOLEAN, "select true and '1'", true);
        assertHasExplicitCast("select true and '1'", true);
        // non ANSI stringPromotion excludes BOOLEAN (TypeCoercion.scala:112-119)
        assertAnalyzeFails("select true and '1'", false, "[DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES]");
    }

    // ---------------------------------------------------------------- NULL

    @Test
    public void testNullHandling() {
        // a string with a NULL is still a DOUBLE arithmetic in non ANSI mode (measured: typeof('1'+null) = double)
        assertType(FloatType.DOUBLE, "select '1' + null", false);
        assertHasExplicitCast("select '1' + null", false);
        // a comparison with NULL takes the other side's type; the measured type is BOOLEAN (1 = null is NULL)
        assertType(BooleanType.BOOLEAN, "select 1 = null", false);
        assertHasExplicitCast("select 1 = null", false);
        assertType(BooleanType.BOOLEAN, "select 1 = null", true);
        // IN with a NULL element (measured: typeof(1 in ('1', null)) = boolean)
        assertType(BooleanType.BOOLEAN, "select 1 in ('1', null)", false);
        assertHasExplicitCast("select 1 in ('1', null)", false);
        // AND with NULL stays a BOOLEAN
        assertType(BooleanType.BOOLEAN, "select null and true", false);
    }
}
