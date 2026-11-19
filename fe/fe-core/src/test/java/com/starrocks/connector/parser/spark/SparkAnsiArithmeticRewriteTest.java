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
import com.starrocks.sql.ast.QueryRelation;
import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.Relation;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.ast.SubqueryRelation;
import com.starrocks.sql.ast.ValuesRelation;
import com.starrocks.sql.ast.expression.CastExpr;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.ExprToSql;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.IntLiteral;
import com.starrocks.sql.ast.expression.NullLiteral;
import com.starrocks.sql.ast.expression.StringLiteral;
import com.starrocks.type.BooleanType;
import com.starrocks.type.DateType;
import com.starrocks.type.DecimalType;
import com.starrocks.type.FloatType;
import com.starrocks.type.IntegerType;
import com.starrocks.type.PrimitiveType;
import com.starrocks.type.Type;
import com.starrocks.type.TypeFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

/**
 * Phase 2 batch 3 (T3), the integer arithmetic width of the Spark dialect: {@code + - *} keep the wider operand
 * type instead of widening to BIGINT, so {@code typeof(2147483647 + 1)} is {@code int} and
 * {@code typeof(tinyint + tinyint)} is {@code tinyint} (measured on 3.5.2 and 4.2.0, both ANSI modes,
 * {@code research/evidence-p2/out-t3-35-false.txt} last row and {@code out-t3-sr42-false.txt} last row for the
 * current StarRocks result: {@code bigint}/{@code smallint}).
 */
public class SparkAnsiArithmeticRewriteTest extends SparkTestBase {

    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
    }

    @AfterEach
    public void restoreAnsi() {
        connectContext.getSessionVariable().setSparkAnsiEnabled(false);
    }

    private static Expr output(String sql) {
        StatementBase statement = analyzeSuccess(sql);
        SelectRelation relation = (SelectRelation) ((QueryStatement) statement).getQueryRelation();
        return relation.getOutputExpression().get(0);
    }

    /** The constant {@code typeof} folds into: a StringLiteral, or the child of the resolved typeof_internal call. */
    private static String analyzedTypeof(String sql) {
        Expr expr = output(sql);
        if (expr instanceof StringLiteral) {
            return ((StringLiteral) expr).getValue();
        }
        Assertions.assertTrue(expr instanceof FunctionCallExpr, sql + " is " + expr.getClass().getName());
        Expr child = ((FunctionCallExpr) expr).getChild(0);
        Assertions.assertTrue(child instanceof StringLiteral, sql + " child: " + child.getClass().getName());
        return ((StringLiteral) child).getValue();
    }

    @Test
    public void testIntegerArithmeticKeepsTheWiderOperandType() {
        Assertions.assertEquals("int", analyzedTypeof("select typeof(2147483647 + 1) from t0"));
        Assertions.assertEquals("tinyint",
                analyzedTypeof("select typeof(cast(1 as tinyint) + cast(1 as tinyint)) from t0"));
        // subtraction and multiplication keep the same rule
        Assertions.assertEquals("int", analyzedTypeof("select typeof(2147483647 - 1) from t0"));
        Assertions.assertEquals("int", analyzedTypeof("select typeof(2147483647 * 2) from t0"));
        Assertions.assertEquals("tinyint",
                analyzedTypeof("select typeof(cast(1 as tinyint) * cast(1 as tinyint)) from t0"));
    }

    @Test
    public void testNarrowAndWideOperandsUseTheWiderType() {
        // INT + BIGINT is BIGINT, SMALLINT + INT is INT (findWiderTypeForTwo on the integral types)
        Assertions.assertEquals("bigint", analyzedTypeof("select typeof(tc + td) from tall"));
        Assertions.assertEquals("int", analyzedTypeof("select typeof(tb + tc) from tall"));
    }

    // ------------------------------------------------ the spark_* rewrite shape --------------------------------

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

    private static FunctionCallExpr assertCall(Expr root, String name, int mode) {
        FunctionCallExpr call = findFunction(root, name);
        Assertions.assertNotNull(call, "expected " + name + " in " + ExprToSql.toSql(root));
        Assertions.assertEquals(mode, evalMode(call), name + " eval_mode in " + ExprToSql.toSql(root));
        return call;
    }

    private static void assertAnsiAndLegacy(String sql, String function) {
        Assertions.assertNotNull(findFunction(output(sql, true), function), sql + " (ansi=true): " + function);
        assertCall(output(sql, true), function, SparkEvalMode.ANSI.code());
        assertCall(output(sql, false), function, SparkEvalMode.LEGACY.code());
    }

    /**
     * The plan line that calls {@code function} carries the constant eval_mode argument. The session is set to the
     * mode under test here: a caller that relied on the setting left by an earlier {@code output(sql, ansi)} call or
     * loop asserted the plan of whichever mode ran last (testDecimalCastIsRoutedToSparkCastDecimal failed this way
     * in two consecutive full runs of batch 3).
     */
    private void assertPlanShowsEvalMode(String sql, String function, int mode) throws Exception {
        Assertions.assertTrue(mode == SparkEvalMode.ANSI.code() || mode == SparkEvalMode.LEGACY.code(),
                "a session runs in ANSI or LEGACY mode, not " + mode);
        connectContext.getSessionVariable().setSparkAnsiEnabled(mode == SparkEvalMode.ANSI.code());
        String plan = getFragmentPlan(sql);
        for (String line : plan.split("\n")) {
            if (line.contains(function + "(")) {
                Assertions.assertTrue(line.contains(", " + mode + ")"),
                        "eval_mode " + mode + " is not visible in the plan line: " + line);
                return;
            }
        }
        Assertions.fail("the plan has no " + function + " call:\n" + plan);
    }

    private static Expr output(String sql, boolean ansi) {
        connectContext.getSessionVariable().setSparkAnsiEnabled(ansi);
        return output(sql);
    }

    @Test
    public void testAddSubtractMultiplyUseTheSparkFunctions() throws Exception {
        for (String function : new String[] {"spark_add", "spark_subtract", "spark_multiply"}) {
            String operator = function.equals("spark_add") ? "+" : function.equals("spark_subtract") ? "-" : "*";
            assertAnsiAndLegacy("select v1 " + operator + " v2 from t0", function);
        }
        // the plan shows the function and the eval_mode constant, so the backend never has to read sql_mode
        connectContext.getSessionVariable().setSparkAnsiEnabled(true);
        assertPlanShowsEvalMode("select v1 + v2 from t0", "spark_add", SparkEvalMode.ANSI.code());
        assertPlanShowsEvalMode("select v1 - v2 from t0", "spark_subtract", SparkEvalMode.ANSI.code());
        assertPlanShowsEvalMode("select v1 * v2 from t0", "spark_multiply", SparkEvalMode.ANSI.code());
        connectContext.getSessionVariable().setSparkAnsiEnabled(false);
        assertPlanShowsEvalMode("select v1 + v2 from t0", "spark_add", SparkEvalMode.LEGACY.code());
        assertPlanShowsEvalMode("select v1 - v2 from t0", "spark_subtract", SparkEvalMode.LEGACY.code());
        assertPlanShowsEvalMode("select v1 * v2 from t0", "spark_multiply", SparkEvalMode.LEGACY.code());
        // BIGINT + BIGINT stays BIGINT in both modes
        Assertions.assertEquals(IntegerType.BIGINT, output("select v1 + v2 from t0").getType());
        Assertions.assertEquals(IntegerType.TINYINT,
                output("select cast(1 as tinyint) + cast(1 as tinyint) from t0").getType());
    }

    /** The analyzed expression is the folded integer literal. */
    private static void assertFoldedInt(String sql, long value, Type type) {
        Expr expr = output(sql);
        Assertions.assertTrue(expr instanceof IntLiteral,
                sql + " is " + expr.getClass().getName() + ": " + ExprToSql.toSql(expr));
        Assertions.assertEquals(value, ((IntLiteral) expr).getLongValue(), sql);
        Assertions.assertEquals(type, expr.getType(), sql + " type");
    }

    /** The analyzed expression is the typed NULL of the TRY fold; the call is gone. */
    private static void assertFoldedToNull(String sql, String function, Type type) {
        Expr expr = output(sql);
        Assertions.assertNull(findFunction(expr, function),
                sql + " must not keep " + function + ": " + ExprToSql.toSql(expr));
        Assertions.assertEquals(type, expr.getType(), sql + " type");
        Expr value = expr;
        while (value instanceof CastExpr) {
            value = value.getChild(0);
        }
        Assertions.assertTrue(value instanceof NullLiteral, sql + " is " + ExprToSql.toSql(expr));
    }

    /**
     * The boundary values of the analysis time constant fold against the backend rule, as a table: every expected
     * value is a measured Spark row, and the fold must produce the same value and type the backend would.
     *
     * <p>LEGACY wraps to the width of the result type, {@code research/evidence-p2/out-t3-35-false.txt} lines 1-7
     * (that file has no header, the rows are 1:1); ANSI keeps the call on overflow so the backend raises
     * ARITHMETIC_OVERFLOW, {@code out-t3-35-true.txt} lines 2-7 (that file starts with a one line header); TRY
     * folds the overflow to NULL, fresh Spark 3.5.2/4.2.0 probe /tmp/n9probe/out-n9b-*-ansi-*.txt lines 2-5.
     */
    @Test
    public void testIntegralConstantFoldingMatchesTheSparkBoundaryValues() {
        // the assertions below switch the session mode, so start from the non ANSI default
        connectContext.getSessionVariable().setSparkAnsiEnabled(false);
        // out-t3-35-false.txt lines 1-6: LEGACY, the result wraps with the width of its own type
        assertFoldedInt("select 2147483647 + 1 from t0", -2147483648L, IntegerType.INT);
        assertFoldedInt("select -2147483648 - 1 from t0", 2147483647L, IntegerType.INT);
        assertFoldedInt("select 2147483647 * 2 from t0", -2L, IntegerType.INT);
        assertFoldedInt("select 9223372036854775807L + 1 from t0", Long.MIN_VALUE, IntegerType.BIGINT);
        // rows 5-6: the sign of the nested minus and of abs at the INT minimum, both wrap to the INT minimum;
        // the inner -2147483648 is an INT, so the outer minus overflows rather than widening to BIGINT
        assertFoldedInt("select -(-2147483648) from t0", -2147483648L, IntegerType.INT);
        assertFoldedInt("select abs(-2147483648) from t0", -2147483648L, IntegerType.INT);

        // out-t3-35-true.txt lines 2-7: ANSI keeps the call so the backend raises; the FE does not raise here and
        // does not fold the overflow to NULL
        String[][] ansiRows = {
                {"select 2147483647 + 1 from t0", "spark_add"},
                {"select -2147483648 - 1 from t0", "spark_subtract"},
                {"select 2147483647 * 2 from t0", "spark_multiply"},
                {"select 9223372036854775807L + 1 from t0", "spark_add"},
                {"select -(-2147483648) from t0", "spark_negate"},
                {"select abs(-2147483648) from t0", "spark_abs"},
        };
        for (String[] row : ansiRows) {
            assertCall(output(row[0], true), row[1], SparkEvalMode.ANSI.code());
        }
        // ANSI folds a value that does not overflow, the ANSI and the LEGACY rule agree there
        assertFoldedInt("select 1 + 2 from t0", 3L, IntegerType.INT);

        // TRY folds the same overflow to the typed NULL (the fresh probe rows: try_add(2147483647, 1) is NULL,
        // try_multiply(2147483647, 2) is NULL, try_add(9223372036854775807L, 1) is a NULL BIGINT)
        assertFoldedToNull("select try_add(2147483647, 1) from t0", "spark_add", IntegerType.INT);
        assertFoldedToNull("select try_multiply(2147483647, 2) from t0", "spark_multiply", IntegerType.INT);
        assertFoldedToNull("select try_add(9223372036854775807L, 1) from t0", "spark_add",
                IntegerType.BIGINT);
        // and a TRY value that fits is folded to the constant (probe line 4: try_add(1, 2) = 3)
        assertFoldedInt("select try_add(1, 2) from t0", 3L, IntegerType.INT);

        // out-t3-35-false.txt line 7: the TINYINT sum of two literal casts wraps within TINYINT (N10 17:56 made a
        // literal CAST take the spark_cast_integral path, so both operands are TINYINT constants here); in ANSI
        // mode the same sum keeps the call and the backend raises BINARY_ARITHMETIC_OVERFLOW (line 8 of the true
        // file, which starts with a one line header)
        connectContext.getSessionVariable().setSparkAnsiEnabled(false);
        assertFoldedInt("select cast(127 as tinyint) + cast(1 as tinyint) from t0", -128L, IntegerType.TINYINT);
        assertCall(output("select cast(127 as tinyint) + cast(1 as tinyint) from t0", true), "spark_add",
                SparkEvalMode.ANSI.code());

        // out-t3-35-false.txt lines 24-25: the literal casts themselves. LEGACY wraps to the target width
        // (cast(300 as tinyint) is 44) and saturates a floating point source before the width applies
        // (cast(3e10 as int) is 2147483647); the ANSI rows 25-26 of the true file are the CAST_OVERFLOW errors, so
        // there an out of range value keeps the spark_cast_integral call for the backend to raise
        connectContext.getSessionVariable().setSparkAnsiEnabled(false);
        assertFoldedInt("select cast(300 as tinyint) from t0", 44L, IntegerType.TINYINT);
        assertFoldedInt("select cast(3e10 as int) from t0", 2147483647L, IntegerType.INT);
        for (String sql : new String[] {"select cast(300 as tinyint) from t0", "select cast(3e10 as int) from t0"}) {
            Expr ansiCast = output(sql, true);
            Assertions.assertNotNull(findFunction(ansiCast, "spark_cast_integral"),
                    sql + " (ansi=true) must keep the call: " + ExprToSql.toSql(ansiCast));
        }
        // an in range constant folds in ANSI mode as well
        assertFoldedInt("select cast(1 as tinyint) from t0", 1L, IntegerType.TINYINT);
    }

    @Test
    public void testDivisionUsesSparkDivide() throws Exception {
        assertAnsiAndLegacy("select v1 / v2 from t0", "spark_divide");
        // Spark's / is a DOUBLE division for integral operands
        Assertions.assertEquals(FloatType.DOUBLE, output("select v1 / v2 from t0").getType());
        assertAnsiAndLegacy("select cast(1 as double) / cast(2 as double) from t0", "spark_divide");
        connectContext.getSessionVariable().setSparkAnsiEnabled(true);
        assertPlanShowsEvalMode("select v1 / v2 from t0", "spark_divide", SparkEvalMode.ANSI.code());
        connectContext.getSessionVariable().setSparkAnsiEnabled(false);
        assertPlanShowsEvalMode("select v1 / v2 from t0", "spark_divide", SparkEvalMode.LEGACY.code());
    }

    @Test
    public void testIntDivideAndRemainderUseSparkFunctions() throws Exception {
        assertAnsiAndLegacy("select v1 div v2 from t0", "spark_int_divide");
        assertAnsiAndLegacy("select v1 % v2 from t0", "spark_remainder");
        assertPlanContains("select v1 div v2 from t0", "spark_int_divide(");
        assertPlanContains("select v1 % v2 from t0", "spark_remainder(");
        // Spark's IntegralDivide casts an INT operand to BIGINT and returns BIGINT
        FunctionCallExpr div = assertCall(output("select tc div tc from tall", true), "spark_int_divide",
                SparkEvalMode.ANSI.code());
        Assertions.assertEquals(IntegerType.BIGINT, div.getType());
        Assertions.assertEquals(IntegerType.BIGINT, div.getChild(0).getType());
        Assertions.assertEquals(IntegerType.BIGINT, div.getChild(1).getType());
    }

    @Test
    public void testPmodKeepsItsSparkFunctionAndTakesEvalMode() {
        assertAnsiAndLegacy("select pmod(v1, v2) from t0", "spark_pmod");
        Assertions.assertNotNull(findFunction(output("select pmod(5, 0) from t0", true), "spark_pmod"));
    }

    @Test
    public void testNarrowingCastUsesSparkCastIntegral() {
        assertAnsiAndLegacy("select cast(tc as tinyint) from tall", "spark_cast_integral");
        assertAnsiAndLegacy("select cast(tf as int) from tall", "spark_cast_integral");
        Assertions.assertEquals(IntegerType.TINYINT, output("select cast(tc as tinyint) from tall").getType());
    }

    @Test
    public void testDecimalCastIsRoutedToSparkCastDecimal() throws Exception {
        // Spark's cast to DECIMAL rounds HALF_UP to the target scale and, when the rounded value needs more
        // integer digits than the target holds, returns NULL with ansi=false and raises
        // NUMERIC_VALUE_OUT_OF_RANGE with ansi=true: cast(123.45 as decimal(4,2)) is NULL on Spark 3.5.2 and 4.2.0
        // (tools/spark-compat/diff/results/spark_LEGACY.jsonl line 147, probe ansi_err_16), and an out of range
        // DECIMAL cast raises that class (results_ansi.json and results_4.2_ansi.json line 696). The frontend
        // neither folds the value nor raises: it rewrites the cast to spark_cast_decimal(value, p, s, eval_mode)
        // and leaves the conversion to the backend, so the statement's mode travels with the call.
        for (int mode : new int[] {SparkEvalMode.ANSI.code(), SparkEvalMode.LEGACY.code()}) {
            boolean ansi = mode == SparkEvalMode.ANSI.code();
            Expr expr = output("select cast(123.45 as decimal(4,2))", ansi);
            FunctionCallExpr call = assertCall(expr, FunctionSet.SPARK_CAST_DECIMAL, mode);
            Assertions.assertEquals(4, ((IntLiteral) call.getChild(1)).getLongValue(), ExprToSql.toSql(expr));
            Assertions.assertEquals(2, ((IntLiteral) call.getChild(2)).getLongValue(), ExprToSql.toSql(expr));
            // 123.45 is a DECIMAL(5, 2) literal in the Spark dialect (typeof(1.5) is decimal(2,1)), not a DOUBLE:
            // a DECIMAL source keeps its precision and scale, widened to DECIMAL128, and the call keeps the
            // declared DECIMAL(4,2)
            Assertions.assertEquals(TypeFactory.createDecimalV3Type(PrimitiveType.DECIMAL128, 5, 2),
                    call.getChild(0).getType(), ExprToSql.toSql(expr));
            Assertions.assertEquals(TypeFactory.createUnifiedDecimalType(4, 2), call.getType(),
                    ExprToSql.toSql(expr));
        }
        // the plan shows the eval_mode constant, so the mode is visible to the backend in both settings. The
        // session is set for each mode explicitly: the loop above ends in LEGACY, so relying on its last setting
        // would assert the ANSI plan against a LEGACY eval_mode.
        for (int mode : new int[] {SparkEvalMode.ANSI.code(), SparkEvalMode.LEGACY.code()}) {
            connectContext.getSessionVariable().setSparkAnsiEnabled(mode == SparkEvalMode.ANSI.code());
            assertPlanShowsEvalMode("select cast(tf as decimal(10,2)) from tall",
                    FunctionSet.SPARK_CAST_DECIMAL, mode);
        }
        // an integral source goes through BIGINT, a floating point source through DOUBLE
        FunctionCallExpr fromInt = assertCall(output("select cast(tc as decimal(10,2)) from tall", false),
                FunctionSet.SPARK_CAST_DECIMAL, SparkEvalMode.LEGACY.code());
        Assertions.assertEquals(IntegerType.BIGINT, fromInt.getChild(0).getType());
        FunctionCallExpr fromDouble = assertCall(output("select cast(tf as decimal(10,2)) from tall", false),
                FunctionSet.SPARK_CAST_DECIMAL, SparkEvalMode.LEGACY.code());
        Assertions.assertEquals(FloatType.DOUBLE, fromDouble.getChild(0).getType());
        // a DECIMAL source keeps its precision and scale, widened to DECIMAL128 like spark_cast_integral's source
        FunctionCallExpr fromDecimal = assertCall(output("select cast(tj as decimal(4,2)) from tall", false),
                FunctionSet.SPARK_CAST_DECIMAL, SparkEvalMode.LEGACY.code());
        Assertions.assertEquals(TypeFactory.createDecimalV3Type(PrimitiveType.DECIMAL128, 9, 3),
                fromDecimal.getChild(0).getType());
        // a string source keeps spark_string_to_decimal, whose conversion is the same
        assertCall(output("select cast('12.34' as decimal(4,2))", false), "spark_string_to_decimal",
                SparkEvalMode.LEGACY.code());
        // a value the target holds is routed as well: the backend evaluates it, the frontend never folds
        Expr kept = output("select cast(12.34 as decimal(4,2))", false);
        Assertions.assertEquals(FunctionSet.SPARK_CAST_DECIMAL,
                ((FunctionCallExpr) kept).getFunctionName(), ExprToSql.toSql(kept));
        // a target beyond Spark's 38 digit precision has no Spark conversion and keeps the native cast
        Expr wide = output("select cast(tc as decimal(50,10)) from tall", false);
        Assertions.assertNull(findFunction(wide, FunctionSet.SPARK_CAST_DECIMAL), ExprToSql.toSql(wide));
    }

    /**
     * Probes ansi_err_b02/b03/b04: an inline relation has no table metadata, so the column type of {@code x} is the
     * type of the analyzed row expression. The analysis replaces the parsed CAST with spark_cast_decimal, and the
     * rows have to keep the replacement: left unanalyzed, the parsed CastExpr is INVALID_TYPE and the two rows have
     * no common type ("Incompatible return types 'INVALID_TYPE' and 'INVALID_TYPE'"), so the aggregate over x never
     * resolves.
     */
    @Test
    public void testDecimalCastInValuesRelationReachesTheColumnType() {
        connectContext.getSessionVariable().setSparkAnsiEnabled(false);
        String huge = "99999999999999999999999999999999999999";
        String rows = "values (cast(" + huge + " as decimal(38,0))), (cast(1 as decimal(38,0))) t(x)";
        // the rows keep the routed call and the relation column is the target DECIMAL(38, 0)
        ValuesRelation values = findValues("select sum(x) from " + rows);
        for (List<Expr> row : values.getRows()) {
            FunctionCallExpr call = assertCall(row.get(0), FunctionSet.SPARK_CAST_DECIMAL,
                    SparkEvalMode.LEGACY.code());
            Assertions.assertEquals(TypeFactory.createUnifiedDecimalType(38, 0), call.getType(),
                    ExprToSql.toSql(row.get(0)));
        }
        Assertions.assertEquals(TypeFactory.createUnifiedDecimalType(38, 0),
                values.getRelationFields().getFieldByIndex(0).getType());
        // sum over the values column is the Spark aggregate: DECIMAL(min(38 + 10, 38), 0)
        FunctionCallExpr sum = assertCall(output("select sum(x) from " + rows, false), FunctionSet.SPARK_SUM,
                SparkEvalMode.LEGACY.code());
        Assertions.assertEquals(TypeFactory.createUnifiedDecimalType(38, 0), sum.getType(), ExprToSql.toSql(sum));
        // avg divides once at DECIMAL(min(38 + 4, 38), min(0 + 4, 38))
        FunctionCallExpr avg = assertCall(output("select avg(x) from " + rows, false), FunctionSet.SPARK_AVG,
                SparkEvalMode.LEGACY.code());
        Assertions.assertEquals(TypeFactory.createUnifiedDecimalType(38, 4), avg.getType(), ExprToSql.toSql(avg));
        // try_sum is the TRY form of the same aggregate: spark_sum with eval_mode TRY
        FunctionCallExpr trySum = assertCall(output("select try_sum(x) from " + rows, false), FunctionSet.SPARK_SUM,
                SparkEvalMode.TRY.code());
        Assertions.assertEquals(TypeFactory.createUnifiedDecimalType(38, 0), trySum.getType(),
                ExprToSql.toSql(trySum));
    }

    /** The ValuesRelation under the FROM clause, through a subquery wrapper when the parser adds one. */
    private static ValuesRelation findValues(String sql) {
        Relation relation = ((SelectRelation) ((QueryStatement) analyzeSuccess(sql)).getQueryRelation()).getRelation();
        while (!(relation instanceof ValuesRelation)) {
            Assertions.assertTrue(relation instanceof SubqueryRelation,
                    "the FROM is " + relation.getClass().getName());
            QueryRelation inner = ((SubqueryRelation) relation).getQueryStatement().getQueryRelation();
            relation = inner instanceof SelectRelation ? ((SelectRelation) inner).getRelation() : inner;
        }
        return (ValuesRelation) relation;
    }

    @Test
    public void testDecimalArithmeticIsWrappedInSparkDecimalCheck() {
        // contract section 4: the DECIMAL + - * keep the native ArithmeticExpr and the check is wrapped around it.
        // The check is wrapped in every mode: Spark's non ANSI arithmetic also returns NULL on an overflow, and
        // the StarRocks native operator does not - measured on Spark 3.5.2 and 4.2.0 with ansi=false,
        // decimal(38,0) + 1 is NULL (tools/spark-compat/diff/results/spark_LEGACY.jsonl line 146; probe
        // ansi_err_15 in tools/spark-compat/diff/probes/ansi_errors.sql).
        for (String sql : new String[] {"select tj + tj from tall", "select tj * tj from tall"}) {
            assertCall(output(sql, true), "spark_decimal_check", SparkEvalMode.ANSI.code());
            assertCall(output(sql, false), "spark_decimal_check", SparkEvalMode.LEGACY.code());
        }
        // DECIMAL / is computed by the backend's Spark division (review round 1, R1): the native division keeps
        // fewer fractional digits than Spark's result type, so it cannot be wrapped
        assertCall(output("select tj / tj from tall", true), "spark_decimal_divide",
                SparkEvalMode.ANSI.code());
        assertCall(output("select tj / tj from tall", false), "spark_decimal_divide",
                SparkEvalMode.LEGACY.code());
        Assertions.assertNull(findFunction(output("select tj / tj from tall", true), "spark_decimal_div_check"),
                "the native division is gone");
    }

    /**
     * Review round 1 (R1): the result type of a DECIMAL {@code + - * /} whose exact precision is above 38 follows
     * Spark's {@code DecimalType.adjustPrecisionScale} (the integer digits are kept, the scale goes down to 6 at
     * most). Measured with typeof on Spark 3.5.2 and 4.2.0, ansi=false and ansi=true:
     * <pre>
     *   cast(10 as decimal(38,10)) / cast(3 as decimal(38,10))                        decimal(38,6)
     *   cast('100000000000000000000' as decimal(38,10)) * cast(1 as decimal(38,10))   decimal(38,6)
     *   cast('100000000000000000000' as decimal(38,2)) + cast(1 as decimal(38,20))    decimal(38,6)
     *   cast(1 as decimal(10,2)) / cast(3 as decimal(10,2))                           decimal(23,13)
     *   cast(1 as decimal(20,10)) * cast(3 as decimal(18,8))                          decimal(38,17)
     *   cast(1 as decimal(38,0)) / cast(3 as decimal(38,0))                           decimal(38,6)
     *   cast(1 as decimal(38,38)) / cast(3 as decimal(38,0))                          decimal(38,38)
     *   cast(1 as decimal(38,18)) + cast(3 as decimal(38,18))                         decimal(38,17)
     * </pre>
     * Before the fix the first three were decimal(38,38), decimal(38,20) and decimal(38,20): the precision was
     * cut to 38 and the scale kept, which leaves no integer digits, so LEGACY returned NULL and ANSI raised
     * NUMERIC_VALUE_OUT_OF_RANGE for every value above 1.
     */
    @Test
    public void testDecimalArithmeticResultTypeFollowsSparkPrecisionAdjustment() {
        String[][] cases = {
                {"cast(10 as decimal(38,10)) / cast(3 as decimal(38,10))", "38", "6", "spark_decimal_divide"},
                {"cast('100000000000000000000' as decimal(38,10)) * cast(1 as decimal(38,10))", "38", "6",
                        "spark_decimal_multiply"},
                {"cast('100000000000000000000' as decimal(38,2)) + cast(1 as decimal(38,20))", "38", "6",
                        "spark_decimal_add"},
                {"cast('100000000000000000000' as decimal(38,2)) - cast(1 as decimal(38,20))", "38", "6",
                        "spark_decimal_subtract"},
                {"cast(1 as decimal(10,2)) / cast(3 as decimal(10,2))", "23", "13", "spark_decimal_divide"},
                {"cast(1 as decimal(20,10)) * cast(3 as decimal(18,8))", "38", "17", "spark_decimal_multiply"},
                {"cast(1 as decimal(38,0)) / cast(3 as decimal(38,0))", "38", "6", "spark_decimal_divide"},
                {"cast(1 as decimal(38,38)) / cast(3 as decimal(38,0))", "38", "38", "spark_decimal_divide"},
                {"cast(1 as decimal(38,18)) + cast(3 as decimal(38,18))", "38", "17", "spark_decimal_add"},
        };
        for (boolean ansi : new boolean[] {true, false}) {
            for (String[] item : cases) {
                String sql = "select " + item[0] + " from t0";
                Expr expr = output(sql, ansi);
                Assertions.assertEquals(
                        TypeFactory.createDecimalV3NarrowestType(Integer.parseInt(item[1]), Integer.parseInt(item[2])),
                        expr.getType(), sql + " (ansi=" + ansi + ")");
                // the value is computed by the backend at that type, with the statement's mode
                FunctionCallExpr call = assertCall(expr, item[3],
                        ansi ? SparkEvalMode.ANSI.code() : SparkEvalMode.LEGACY.code());
                Assertions.assertEquals(3, call.getChildren().size(), sql);
                Assertions.assertNull(findFunction(expr, "spark_decimal_check"),
                        sql + " must not run the native operator: " + ExprToSql.toSql(expr));
            }
        }
        // an exact result of at most 38 digits keeps the native operator under the check, as before
        Expr exact = output("select cast(1 as decimal(20,10)) + cast(3 as decimal(18,8)) from t0", true);
        Assertions.assertEquals(TypeFactory.createDecimalV3NarrowestType(21, 10), exact.getType());
        assertCall(exact, "spark_decimal_check", SparkEvalMode.ANSI.code());
        Assertions.assertNull(findFunction(exact, "spark_decimal_add"), ExprToSql.toSql(exact));
    }

    /**
     * Review round 1 (R1, the aggregate form N14 registered as agg_decimal_div): {@code sum(decimal(9,3))} is a
     * decimal(19,3) and {@code count(1)} a BIGINT, which Spark promotes to decimal(20,0), so the quotient is
     * {@code adjustPrecisionScale(16 + 0 + 24, 24)} = decimal(38,22). The same rule, measured on Spark 3.5.2 and
     * 4.2.0 for a decimal(10,2) column: {@code typeof(sum(a) / count(1))} is decimal(38,20).
     */
    @Test
    public void testAggregateDecimalDivisionUsesTheSparkResultType() {
        for (boolean ansi : new boolean[] {true, false}) {
            Expr expr = output("select sum(tj) / count(1) from tall", ansi);
            Assertions.assertEquals(TypeFactory.createDecimalV3NarrowestType(38, 22), expr.getType(),
                    "sum(decimal(9,3)) / count(1) (ansi=" + ansi + ")");
            Assertions.assertNotNull(findFunction(expr, "spark_decimal_divide"), ExprToSql.toSql(expr));
        }
    }

    /**
     * Review round 1 (R9): the pinned return type and the try form are what the rewrite decided, not a result of
     * the analysis, so resetting the analysis state keeps them. Before the fix resetAnalysisState cleared both,
     * and a second analysis of {@code spark_cast_integral(x, mode)} resolved the first registered overload
     * (TINYINT); the assertions after the reset fail with null and false.
     */
    @Test
    public void testResetAnalysisStateKeepsTheSparkRewriteDecisions() {
        Expr expr = output("select cast(v1 as int) from t0", true);
        FunctionCallExpr call = findFunction(expr, FunctionSet.SPARK_CAST_INTEGRAL);
        Assertions.assertNotNull(call, ExprToSql.toSql(expr));
        Assertions.assertEquals(IntegerType.INT, call.getSparkPinnedReturnType());
        call.setSparkTryForm(true);
        call.resetAnalysisState();
        Assertions.assertEquals(IntegerType.INT, call.getSparkPinnedReturnType(),
                "the pinned return type must survive a reset of the analysis state");
        Assertions.assertTrue(call.isSparkTryForm(), "the try form must survive a reset of the analysis state");
    }

    @Test
    public void testDecimalPlusIntegralPromotesTheIntegralSide() throws Exception {
        // Spark promotes the integral operand to DECIMAL (DecimalPrecision.nondecimalAndDecimal) before the
        // arithmetic: the bare literal 1 is decimal(1,0) (literal minimum precision), so decimal(38,0) + 1 stays a
        // DECIMAL add (t3.sql line 15, probe ansi_err_15). Its exact result needs max(38, 1) + 0 + 1 = 39 digits,
        // so since R1 (review round 2) it is spark_decimal_add, whose result is adjusted to decimal(38,0) and whose
        // overflow is NULL in LEGACY and NUMERIC_VALUE_OUT_OF_RANGE in ANSI; the native operator wrapped in
        // spark_decimal_check is only for an exact result of at most 38 digits (corrected in review round 4).
        String huge = "select cast(99999999999999999999999999999999999999 as decimal(38,0)) + 1 from t0";
        assertCall(output(huge, true), "spark_decimal_add", SparkEvalMode.ANSI.code());
        Assertions.assertNull(findFunction(output(huge, true), "spark_decimal_check"),
                ExprToSql.toSql(output(huge, true)));
        Assertions.assertEquals(TypeFactory.createDecimalV3NarrowestType(38, 0),
                output(huge, true).getType(), "decimal(38,0) + 1 is decimal(38,0)");
        // the plan keeps the call, so the backend sees the overflow probe
        assertPlanShowsEvalMode(huge, "spark_decimal_add", SparkEvalMode.ANSI.code());
        // LEGACY passes mode 0 to the same function: Spark's non ANSI arithmetic returns NULL on this overflow
        // (spark_LEGACY.jsonl line 146)
        assertCall(output(huge, false), "spark_decimal_add", SparkEvalMode.LEGACY.code());
        assertPlanShowsEvalMode(huge, "spark_decimal_add", SparkEvalMode.LEGACY.code());
        // DECIMAL(9,3) + 1: max(6, 1) + 3 + 1 = decimal(10,3)
        String decimalPlusInt = "select tj + 1 from tall";
        assertCall(output(decimalPlusInt, true), "spark_decimal_check", SparkEvalMode.ANSI.code());
        assertCall(output(decimalPlusInt, false), "spark_decimal_check", SparkEvalMode.LEGACY.code());
        Assertions.assertEquals(TypeFactory.createDecimalV3NarrowestType(10, 3),
                output(decimalPlusInt, true).getType());
        // a non-literal integral column is decimal(10,0) (DecimalType.forType): max(6, 10) + 3 + 1 = decimal(14,3)
        String decimalPlusIntColumn = "select tj + tc from tall";
        assertCall(output(decimalPlusIntColumn, true), "spark_decimal_check", SparkEvalMode.ANSI.code());
        Assertions.assertEquals(TypeFactory.createDecimalV3NarrowestType(14, 3),
                output(decimalPlusIntColumn, true).getType());
        // DECIMAL / INT is the DECIMAL division as well, with Spark's result type: 1.5 / 0 is decimal(7,6)
        // (integer1 1 + scale2 0 + max(6, 1 + 1 + 1)); the evidence row is out-t3-35-false.txt:9.
        String decimalDivideInt = "select 1.5 / 0";
        assertCall(output(decimalDivideInt, true), "spark_decimal_divide", SparkEvalMode.ANSI.code());
        Assertions.assertEquals(TypeFactory.createDecimalV3NarrowestType(7, 6),
                output(decimalDivideInt, true).getType());
    }

    @Test
    public void testDecimalWithFloatingPointStaysDouble() {
        // Spark's DecimalPrecision.nondecimalAndDecimal returns DoubleType for a FLOAT/DOUBLE next to a DECIMAL,
        // so the statement is a DOUBLE arithmetic and no decimal check wraps it in either mode.
        for (boolean ansi : new boolean[] {true, false}) {
            Assertions.assertNull(findFunction(output("select tj + tf from tall", ansi), "spark_decimal_check"),
                    "DECIMAL + DOUBLE is a DOUBLE arithmetic (ansi=" + ansi + ")");
            Assertions.assertEquals(FloatType.DOUBLE, output("select tj + tf from tall", ansi).getType(),
                    "DECIMAL + DOUBLE type (ansi=" + ansi + ")");
            Assertions.assertNull(findFunction(output("select tj / tf from tall", ansi), "spark_decimal_divide"),
                    "DECIMAL / DOUBLE is a DOUBLE division (ansi=" + ansi + ")");
            Assertions.assertEquals(FloatType.DOUBLE, output("select tj / tf from tall", ansi).getType(),
                    "DECIMAL / DOUBLE type (ansi=" + ansi + ")");
        }
    }

    @Test
    public void testStringCastsUseTheSparkStringToFunctions() {
        for (String[] target : new String[][] {
                {"double", "spark_string_to_double"},
                {"float", "spark_string_to_float"},
                {"decimal(10, 2)", "spark_string_to_decimal"},
                {"date", "spark_string_to_date"},
                {"timestamp", "spark_string_to_timestamp"},
                {"boolean", "spark_string_to_boolean"}}) {
            String sql = "select cast(ta as " + target[0] + ") from tall";
            assertAnsiAndLegacy(sql, target[1]);
            Assertions.assertNotNull(findFunction(output(sql, true), target[1]),
                    sql + " did not use " + target[1]);
        }
    }

    @Test
    public void testImplicitStringToDoubleConversionUsesTheSparkFunction() throws Exception {
        // batch2-T2 castTo: the coercion of the function arguments. In ANSI mode nvl(VARCHAR, DOUBLE) promotes
        // the string to DOUBLE, so the conversion is spark_string_to_double.
        assertCall(output("select nvl(ta, tf) from tall", true), "spark_string_to_double",
                SparkEvalMode.ANSI.code());
        // In LEGACY mode Spark's stringPromotion (TypeCoercion.scala:112-119) makes the string the common type,
        // so the conversion goes the other way (DOUBLE to VARCHAR) and there is no string to double call.
        Assertions.assertNull(findFunction(output("select nvl(ta, tf) from tall", false),
                "spark_string_to_double"), "LEGACY nvl(VARCHAR, DOUBLE) does not convert the string to DOUBLE");
        // a binary arithmetic does promote the string in both modes (StringPromotionTypeCoercion casts the string
        // operand to DOUBLE when ANSI is off); this is the LEGACY shape of the same conversion.
        assertCall(output("select ta + tf from tall", false), "spark_string_to_double",
                SparkEvalMode.LEGACY.code());
        connectContext.getSessionVariable().setSparkAnsiEnabled(false);
        assertPlanShowsEvalMode("select ta + tf from tall", "spark_string_to_double",
                SparkEvalMode.LEGACY.code());
    }

    @Test
    public void testCastToUsesTheSparkStringToFunctions() {
        // the same conversion is used by the coercion of function arguments and comparisons, so castTo itself has
        // to produce the new function (batch 2 left an explicit CastExpr for these targets)
        Expr stringColumn = output("select ta from tall");
        Assertions.assertTrue(stringColumn.getType().isStringType(), stringColumn.getType().toSql());
        Object[][] targets = new Object[][] {
                {FloatType.DOUBLE, "spark_string_to_double"},
                {FloatType.FLOAT, "spark_string_to_float"},
                {new DecimalType(PrimitiveType.DECIMAL64, 10, 2), "spark_string_to_decimal"},
                {DateType.DATE, "spark_string_to_date"},
                {DateType.DATETIME, "spark_string_to_timestamp"},
                {BooleanType.BOOLEAN, "spark_string_to_boolean"}};
        for (Object[] target : targets) {
            for (boolean ansi : new boolean[] {true, false}) {
                Expr cast = SparkTypeCoercion.castTo(stringColumn, (Type) target[0], ansi);
                Assertions.assertTrue(cast instanceof FunctionCallExpr,
                        target[1] + " (ansi=" + ansi + ") is " + cast.getClass().getName());
                FunctionCallExpr call = (FunctionCallExpr) cast;
                Assertions.assertEquals(target[1], call.getFunctionName(), "ansi=" + ansi);
                Assertions.assertEquals(ansi ? SparkEvalMode.ANSI.code() : SparkEvalMode.LEGACY.code(),
                        evalMode(call), target[1] + " eval_mode (ansi=" + ansi + ")");
            }
        }
    }

    @Test
    public void testIntegerStringCastKeepsTheExistingSparkFunctions() {
        // string to INT/BIGINT/TINYINT/SMALLINT already used Spark's own parser in batch 2; batch 3 only changes
        // the error text of those functions, not the rewrite. These functions have no eval_mode argument.
        Assertions.assertNotNull(findFunction(output("select cast(ta as int) from tall", true),
                "spark_string_to_int_ansi"));
        Assertions.assertNotNull(findFunction(output("select cast(ta as int) from tall", false),
                "spark_string_to_int"));
    }

    @Test
    public void testSumAndAvgTakeEvalMode() {
        // N26: an integral sum is spark_sum only in ANSI (and in the TRY form); LEGACY keeps the native sum,
        // which already accumulates in an int64 like Spark (see testIntegerSumIsRewrittenOnlyInAnsiAndTryForms)
        assertCall(output("select sum(v1) from t0", true), FunctionSet.SPARK_SUM, SparkEvalMode.ANSI.code());
        Assertions.assertNull(findFunction(output("select sum(v1) from t0", false), "spark_sum"),
                "LEGACY keeps the native sum");
        // a DECIMAL of more than 28 digits keeps spark_sum/spark_avg; up to 28 digits the native sum/count runs
        // with the mode on the final check (batch 6, SparkNativeDecimalAggregateTest)
        assertAnsiAndLegacy("select sum(cast(tj as decimal(30, 3))) from tall", "spark_sum");
        assertAnsiAndLegacy("select avg(cast(tj as decimal(30, 3))) from tall", "spark_avg");
        assertAnsiAndLegacy("select sum(tj) from tall", "spark_decimal_check");
        assertAnsiAndLegacy("select avg(tj) from tall", "spark_decimal_divide");
        // integer avg is a DOUBLE in both engines and never raises; it keeps the StarRocks aggregate
        Expr avg = output("select avg(v1) from t0", true);
        Assertions.assertEquals(FloatType.DOUBLE, avg.getType());
        Assertions.assertNull(findFunction(avg, "spark_avg"), "integer avg must not be rewritten");
    }

    /**
     * N26 (06:30) of the 2026-11-12 plan: Spark's LEGACY integral sum is StarRocks' native {@code sum}. In
     * Spark 3.5.2 {@code Sum.scala} types an integral child as {@code LongType} (lines 74-81), accumulates with
     * {@code Add(left, right, evalMode)} (lines 89-92), so LEGACY is a plain Java long add that wraps, and
     * {@code initialValues} is a NULL literal (lines 100-105), so an empty or all NULL group is NULL. Measured:
     * {@code sum} over {@code (9223372036854775807L, 1L)} with ansi=false returns {@code -9223372036854775808}
     * of type bigint (probes ansi_an_55 and ansi_err_27,
     * tools/spark-compat/diff/results/spark_LEGACY.jsonl lines 112 and 158, and spark_4.2_CORRECTED.jsonl lines
     * 112 and 158). The StarRocks native sum accumulates in an int64 as well: {@code SumAggregateState} over
     * {@code SumResultLT} (be/src/exprs/agg/sum.h lines 41-49, registered in
     * be/src/exprs/agg/factory/aggregate_resolver_sumcount.cpp lines 29-34), and TINYINT/SMALLINT/INT all have
     * BIGINT as the result. Only the ANSI raise (spark_LEGACY_ansi.jsonl line 158:
     * {@code ARITHMETIC_OVERFLOW} out of {@code MathUtils.addExact}) and try_sum need {@code spark_sum}.
     */
    @Test
    public void testIntegerSumIsRewrittenOnlyInAnsiAndTryForms() {
        Expr legacy = output("select sum(v1) from t0", false);
        Assertions.assertNotNull(findFunction(legacy, "sum"), ExprToSql.toSql(legacy));
        Assertions.assertNull(findFunction(legacy, "spark_sum"),
                "LEGACY keeps the native sum: " + ExprToSql.toSql(legacy));
        // ANSI and the TRY form run the Spark aggregate with the matching eval_mode
        assertCall(output("select sum(v1) from t0", true), FunctionSet.SPARK_SUM, SparkEvalMode.ANSI.code());
        assertCall(output("select try_sum(v1) from t0", false), FunctionSet.SPARK_SUM, SparkEvalMode.TRY.code());
        // a DECIMAL sum of more than 28 digits keeps spark_sum in every mode: the result type is capped at 38 and
        // an overflow is NULL (a DECIMAL(9, 3) is the native sum with the final check since batch 6)
        assertCall(output("select sum(cast(tj as decimal(30, 3))) from tall", false), FunctionSet.SPARK_SUM,
                SparkEvalMode.LEGACY.code());
    }

    @Test
    public void testTwoPhaseIntegerSumKeepsTheNativeAggregateInLegacy() throws Exception {
        // the two phase aggregate of the harness (probe agg_two_phase_dec): an outer sum aggregates the per group
        // sums, so the plan has two aggregation stages and both carry the same function. A plain group by on this
        // single node test cluster is answered by one aggregate node even with new_planner_agg_stage = TWO_STAGE
        // (the cost based optimizer keeps the unsplit alternative, see EnforceAndCostTask#canGenerateOneStageAgg),
        // so the partial/final split of one aggregate is pinned by the DISTINCT plan in the next test.
        String sql = "select sum(x) from (select sum(v2) as x from t0 group by v1) t";
        String legacy = getFragmentPlan(sql);
        Assertions.assertTrue(countOccurrences(legacy, "AGGREGATE") >= 2,
                "expected two aggregation stages:\n" + legacy);
        Assertions.assertTrue(countOccurrences(legacy, "sum(") >= 2, "both stages carry sum:\n" + legacy);
        Assertions.assertFalse(legacy.contains("spark_sum"), "LEGACY keeps the native sum:\n" + legacy);
        connectContext.getSessionVariable().setSparkAnsiEnabled(true);
        String ansi = getFragmentPlan(sql);
        Assertions.assertTrue(countOccurrences(ansi, "AGGREGATE") >= 2,
                "expected two aggregation stages:\n" + ansi);
        Assertions.assertTrue(countOccurrences(ansi, "spark_sum(") >= 2,
                "both stages carry spark_sum:\n" + ansi);
    }

    @Test
    public void testDistinctIntegerSumKeepsTheNativeAggregateInLegacy() throws Exception {
        // the DISTINCT aggregate is split by the planner, so both the partial (update serialize) and the final
        // (merge finalize) phase carry the sum
        String sql = "select sum(distinct v1) from t0";
        String legacy = getFragmentPlan(sql);
        Assertions.assertTrue(legacy.contains("sum("), "no sum in the plan:\n" + legacy);
        Assertions.assertTrue(legacy.contains("update serialize"), "no partial phase:\n" + legacy);
        Assertions.assertTrue(legacy.contains("finalize"), "no final phase:\n" + legacy);
        Assertions.assertFalse(legacy.contains("spark_sum"), "LEGACY keeps the native sum:\n" + legacy);
        connectContext.getSessionVariable().setSparkAnsiEnabled(true);
        String ansi = getFragmentPlan(sql);
        Assertions.assertTrue(ansi.contains("spark_sum("), "ANSI runs spark_sum:\n" + ansi);
        Assertions.assertTrue(ansi.contains("update serialize"), "no partial phase:\n" + ansi);
        Assertions.assertTrue(ansi.contains("finalize"), "no final phase:\n" + ansi);
    }

    @Test
    public void testWindowIntegerSumKeepsTheNativeAggregateInLegacy() throws Exception {
        String sql = "select sum(v2) over (partition by v1) from t0";
        String legacy = getFragmentPlan(sql);
        Assertions.assertTrue(legacy.contains("ANALYTIC"), "no analytic node:\n" + legacy);
        Assertions.assertTrue(legacy.contains("sum("), "no sum in the plan:\n" + legacy);
        Assertions.assertFalse(legacy.contains("spark_sum"), "LEGACY keeps the native sum:\n" + legacy);
        connectContext.getSessionVariable().setSparkAnsiEnabled(true);
        String ansi = getFragmentPlan(sql);
        Assertions.assertTrue(ansi.contains("spark_sum("), "ANSI runs spark_sum:\n" + ansi);
    }

    /** The number of non overlapping occurrences of {@code needle}; "sum(" is also inside "spark_sum(". */
    private static int countOccurrences(String text, String needle) {
        int count = 0;
        for (int i = text.indexOf(needle); i >= 0; i = text.indexOf(needle, i + needle.length())) {
            count++;
        }
        return count;
    }

    @Test
    public void testAnsiInvalidStringConstantCastIsDeferredToTheBackend() {
        // ansi_err_17/18: CAST('a' AS INT) and CAST('1.5' AS INT) raise CAST_INVALID_INPUT in Spark ANSI
        // (tools/spark-compat/diff/results/spark_LEGACY_ansi.jsonl lines 148-149) where StarRocks returned NULL.
        // The parsed cast keeps the backend parser, so the analyzed call is spark_string_to_int_ansi and the
        // backend raises like Spark when the expression is evaluated; a parse time raise would also fire for a
        // branch Spark never evaluates (see the next test).
        Expr invalid = output("select cast('a' as int) from t0", true);
        Assertions.assertNotNull(findFunction(invalid, "spark_string_to_int_ansi"), ExprToSql.toSql(invalid));
        Assertions.assertEquals(IntegerType.INT, invalid.getType(), ExprToSql.toSql(invalid));
        Expr fractional = output("select cast('1.5' as int) from t0", true);
        Assertions.assertNotNull(findFunction(fractional, "spark_string_to_int_ansi"),
                ExprToSql.toSql(fractional));
        // non ANSI keeps the parse time fold of the lenient form: 'a' is NULL and '1.5' is 1 (ansi_an_35/36)
        // the NULL keeps the target type, typeof is int like Spark (audit-b5b-wp3-typeof.md)
        Expr legacyInvalid = output("select cast('a' as int) from t0", false);
        Assertions.assertEquals(IntegerType.INT, legacyInvalid.getType(), ExprToSql.toSql(legacyInvalid));
        Expr legacyValue = legacyInvalid;
        while (legacyValue instanceof CastExpr) {
            legacyValue = legacyValue.getChild(0);
        }
        Assertions.assertTrue(legacyValue instanceof NullLiteral, ExprToSql.toSql(legacyInvalid));
        Assertions.assertTrue(output("select cast('1.5' as int) from t0", false) instanceof IntLiteral);
    }

    @Test
    public void testAnsiInvalidCastInAnUnreachedBranchDoesNotRaiseAtAnalysis() {
        // ansi_an_07: Spark returns ('int', 1) for
        // select typeof(case when false then cast('x' as int) else 1 end), case when false then cast('x' as int)
        // else 1 end (tools/spark-compat/diff/results/spark_LEGACY_ansi.jsonl line 64): the branch is never
        // evaluated. The ANSI cast keeps the backend parser, so the analysis does not raise either and the case
        // is INT; the raising call stays for the backend, which evaluates the branch lazily.
        Expr expr = output("select case when false then cast('x' as int) else 1 end from t0", true);
        Assertions.assertEquals(IntegerType.INT, expr.getType(), ExprToSql.toSql(expr));
        Assertions.assertNotNull(findFunction(expr, "spark_string_to_int_ansi"), ExprToSql.toSql(expr));
    }

    @Test
    public void testAnsiStringAggregateArgumentIsTheSparkCast() {
        // Spark's Sum and Average are ImplicitCastInputTypes with a NumericType child, so a STRING argument is
        // implicitly cast to DOUBLE with the ANSI cast: sum('x') raises CAST_INVALID_INPUT (measured ansi_an_32,
        // tools/spark-compat/diff/results/spark_LEGACY_ansi.jsonl line 89) where the StarRocks implicit cast is
        // NULL. The aggregate itself is the StarRocks one, resolved on the DOUBLE argument.
        Expr sum = output("select sum('x') from t0", true);
        Assertions.assertEquals(FunctionSet.SUM, ((FunctionCallExpr) sum).getFunctionName(), ExprToSql.toSql(sum));
        Assertions.assertEquals(FloatType.DOUBLE, sum.getType(), ExprToSql.toSql(sum));
        Assertions.assertEquals(SparkEvalMode.ANSI.code(),
                evalMode(findFunction(sum, "spark_string_to_double")), ExprToSql.toSql(sum));
        Expr avg = output("select avg('x') from t0", true);
        Assertions.assertEquals(FunctionSet.AVG, ((FunctionCallExpr) avg).getFunctionName(), ExprToSql.toSql(avg));
        Assertions.assertNotNull(findFunction(avg, "spark_string_to_double"), ExprToSql.toSql(avg));
        // non ANSI keeps the StarRocks implicit cast, which turns 'x' into NULL
        Expr legacy = output("select sum('x') from t0", false);
        Assertions.assertNull(findFunction(legacy, "spark_string_to_double"), ExprToSql.toSql(legacy));
        Assertions.assertEquals(FloatType.DOUBLE, legacy.getType(), ExprToSql.toSql(legacy));
    }
}
