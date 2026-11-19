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
import com.starrocks.server.GlobalStateMgr;
import com.starrocks.sql.analyzer.Analyzer;
import com.starrocks.sql.ast.CreateViewStmt;
import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.ast.expression.AnalyticExpr;
import com.starrocks.sql.ast.expression.CastExpr;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.ExprToSql;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.IntLiteral;
import com.starrocks.sql.ast.expression.StringLiteral;
import com.starrocks.sql.parser.SqlParser;
import com.starrocks.type.PrimitiveType;
import com.starrocks.type.ScalarType;
import com.starrocks.type.Type;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Phase 2 batch 6 (batch6-sum.md R1-R3, audit-b6-sum.md): a Spark DECIMAL sum/avg of an argument precision of at
 * most 28 runs the native sum/count, with Spark's result type and the Spark overflow check of the final value; a
 * precision of 29 or more keeps spark_sum/spark_avg. The expected types are the ones measured on Spark 4.2.0 and
 * 3.5.2 (sum-pushdown/spark-expected.md, the type boundary table and the first table).
 */
public class SparkNativeDecimalAggregateTest extends SparkTestBase {

    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
        starRocksAssert.withTable("CREATE TABLE `b6_dec` (\n"
                + "  `k` int NULL,\n"
                + "  `v` decimal(7, 2) NULL,\n"
                + "  `v28` decimal(28, 2) NULL,\n"
                + "  `v29` decimal(29, 2) NULL,\n"
                + "  `w` decimal(38, 10) NULL\n"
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

    private static Expr output(String sql) {
        StatementBase statement = analyzeSuccess(sql);
        SelectRelation relation = (SelectRelation) ((QueryStatement) statement).getQueryRelation();
        return relation.getOutputExpression().get(0);
    }

    /** Every call of that name, the window function of an AnalyticExpr included (it is not one of its children). */
    private static List<FunctionCallExpr> calls(Expr expr, String name) {
        List<FunctionCallExpr> result = new ArrayList<>();
        collectCalls(expr, name, result);
        return result;
    }

    private static void collectCalls(Expr expr, String name, List<FunctionCallExpr> result) {
        if (expr instanceof FunctionCallExpr && ((FunctionCallExpr) expr).getFunctionName().equalsIgnoreCase(name)) {
            result.add((FunctionCallExpr) expr);
        }
        if (expr instanceof AnalyticExpr) {
            collectCalls(((AnalyticExpr) expr).getFnCall(), name, result);
        }
        for (Expr child : expr.getChildren()) {
            collectCalls(child, name, result);
        }
    }

    private static FunctionCallExpr root(Expr expr, String name) {
        Assertions.assertTrue(expr instanceof FunctionCallExpr
                        && ((FunctionCallExpr) expr).getFunctionName().equalsIgnoreCase(name),
                "expected " + name + ": " + ExprToSql.toSql(expr));
        return (FunctionCallExpr) expr;
    }

    private static void assertDecimal(Type type, int precision, int scale) {
        Assertions.assertTrue(type.isDecimalV3(), type.toSql());
        Assertions.assertEquals(precision, ((ScalarType) type).getScalarPrecision(), type.toSql());
        Assertions.assertEquals(scale, ((ScalarType) type).getScalarScale(), type.toSql());
    }

    private static long mode(FunctionCallExpr call, int index) {
        Expr mode = call.getChild(index);
        Assertions.assertTrue(mode instanceof IntLiteral, ExprToSql.toSql(call));
        return ((IntLiteral) mode).getLongValue();
    }

    /** The checked sum: spark_decimal_check(CAST(sum AS DECIMAL128(p + 10, s)), sum, sum, mode). */
    private static FunctionCallExpr assertCheckedSum(Expr expr, int precision, int scale, SparkEvalMode mode) {
        FunctionCallExpr check = root(expr, FunctionSet.SPARK_DECIMAL_CHECK);
        assertDecimal(check.getType(), precision, scale);
        Assertions.assertEquals(mode.code(), mode(check, 3), ExprToSql.toSql(check));
        Assertions.assertTrue(check.getChild(0) instanceof CastExpr, ExprToSql.toSql(check));
        Assertions.assertFalse(((CastExpr) check.getChild(0)).isImplicit(), "the CAST must be stored in a view");
        Assertions.assertFalse(calls(check, FunctionSet.SUM).isEmpty(), ExprToSql.toSql(check));
        Assertions.assertTrue(calls(check, FunctionSet.SPARK_SUM).isEmpty(), ExprToSql.toSql(check));
        return check;
    }

    /** The average: spark_decimal_divide(checked sum, CAST(count AS DECIMAL128(19, 0)), mode). */
    private static void assertAverage(Expr expr, int precision, int scale, SparkEvalMode mode) {
        FunctionCallExpr divide = root(expr, FunctionSet.SPARK_DECIMAL_DIVIDE);
        assertDecimal(divide.getType(), precision, scale);
        Assertions.assertEquals(mode.code(), mode(divide, 2), ExprToSql.toSql(divide));
        assertCheckedSum(divide.getChild(0), precision + 6, scale - 4, mode);
        assertDecimal(divide.getChild(1).getType(), 19, 0);
        Assertions.assertFalse(calls(divide.getChild(1), FunctionSet.COUNT).isEmpty(), ExprToSql.toSql(divide));
        Assertions.assertTrue(calls(divide, FunctionSet.SPARK_AVG).isEmpty(), ExprToSql.toSql(divide));
    }

    /**
     * The constant typeof folds into: a StringLiteral, the child of the resolved typeof_internal call, or for an
     * aggregate argument a branch of the batch 7 replacement {@code if(count(*) IS NULL, '<type>', '<type>')}
     * (SparkTypeOf).
     */
    private static String typeOf(String expression, String from) {
        Expr expr = output("select typeof(" + expression + ") from " + from);
        if (expr instanceof StringLiteral) {
            return ((StringLiteral) expr).getValue();
        }
        Assertions.assertTrue(expr instanceof FunctionCallExpr, expr.getClass().getName());
        FunctionCallExpr call = (FunctionCallExpr) expr;
        Expr child = "if".equalsIgnoreCase(call.getFunctionName()) ? call.getChild(1) : call.getChild(0);
        Assertions.assertTrue(child instanceof StringLiteral, child.getClass().getName());
        return ((StringLiteral) child).getValue();
    }

    // ------------------------------------------------------------------------------------------------ R1, R2

    @Test
    public void testSumOfAtMost28DigitsIsTheNativeSumWithTheFinalCheck() {
        // spark-expected.md: sum(DECIMAL(7, 2)) is decimal(17,2), sum(DECIMAL(28, 2)) is decimal(38,2)
        assertCheckedSum(output("select sum(v) from b6_dec"), 17, 2, SparkEvalMode.LEGACY);
        assertCheckedSum(output("select sum(v28) from b6_dec"), 38, 2, SparkEvalMode.LEGACY);
        assertCheckedSum(output("select try_sum(v) from b6_dec"), 17, 2, SparkEvalMode.TRY);
        connectContext.getSessionVariable().setSparkAnsiEnabled(true);
        assertCheckedSum(output("select sum(v) from b6_dec"), 17, 2, SparkEvalMode.ANSI);
        assertCheckedSum(output("select try_sum(v) from b6_dec"), 17, 2, SparkEvalMode.TRY);
    }

    @Test
    public void testSumOf29DigitsKeepsSparkSum() {
        // spark-expected.md: sum(DECIMAL(29, 2)) is decimal(38,2), capped, so the native 38 digits cannot check it
        for (boolean ansi : new boolean[] {false, true}) {
            connectContext.getSessionVariable().setSparkAnsiEnabled(ansi);
            FunctionCallExpr sum = root(output("select sum(v29) from b6_dec"), FunctionSet.SPARK_SUM);
            assertDecimal(sum.getType(), 38, 2);
            Assertions.assertEquals(ansi ? SparkEvalMode.ANSI.code() : SparkEvalMode.LEGACY.code(), mode(sum, 1));
        }
    }

    @Test
    public void testAvgOfAtMost28DigitsIsTheNativeSumAndCount() {
        // spark-expected.md: avg(DECIMAL(7, 2)) is decimal(11,6), avg(DECIMAL(28, 2)) is decimal(32,6)
        assertAverage(output("select avg(v) from b6_dec"), 11, 6, SparkEvalMode.LEGACY);
        assertAverage(output("select avg(v28) from b6_dec"), 32, 6, SparkEvalMode.LEGACY);
        assertAverage(output("select try_avg(v) from b6_dec"), 11, 6, SparkEvalMode.TRY);
        connectContext.getSessionVariable().setSparkAnsiEnabled(true);
        assertAverage(output("select avg(v) from b6_dec"), 11, 6, SparkEvalMode.ANSI);
        assertAverage(output("select try_avg(v) from b6_dec"), 11, 6, SparkEvalMode.TRY);
        // avg(DECIMAL(1, 0)) is decimal(5,4), the type of the rounding examples of spark-expected.md (LEGACY: the
        // ANSI cast of an INT to DECIMAL(1, 0) can raise, so ANSI keeps spark_avg, see the P4 tests below)
        connectContext.getSessionVariable().setSparkAnsiEnabled(false);
        assertAverage(output("select avg(cast(k as decimal(1, 0))) from b6_dec"), 5, 4, SparkEvalMode.LEGACY);
    }

    @Test
    public void testAvgOf29DigitsKeepsSparkAvg() {
        FunctionCallExpr avg = root(output("select avg(v29) from b6_dec"), FunctionSet.SPARK_AVG);
        assertDecimal(avg.getType(), 33, 6);
        // spark-expected.md: avg(DECIMAL(34, 2)) and avg(DECIMAL(35, 2)) are decimal(38,6)
        assertDecimal(root(output("select avg(cast(v29 as decimal(34, 2))) from b6_dec"), FunctionSet.SPARK_AVG)
                .getType(), 38, 6);
        assertDecimal(root(output("select avg(cast(v29 as decimal(35, 2))) from b6_dec"), FunctionSet.SPARK_AVG)
                .getType(), 38, 6);
    }

    @Test
    public void testTypeofIsTheSparkType() {
        // spark-expected.md, the first table and the type boundary table
        Assertions.assertEquals("decimal(17,2)", typeOf("sum(v)", "b6_dec"));
        Assertions.assertEquals("decimal(11,6)", typeOf("avg(v)", "b6_dec"));
        Assertions.assertEquals("decimal(17,2)", typeOf("try_sum(v)", "b6_dec"));
        Assertions.assertEquals("decimal(11,6)", typeOf("try_avg(v)", "b6_dec"));
        Assertions.assertEquals("decimal(38,2)", typeOf("sum(v28)", "b6_dec"));
        Assertions.assertEquals("decimal(38,2)", typeOf("sum(v29)", "b6_dec"));
        Assertions.assertEquals("decimal(32,6)", typeOf("avg(v28)", "b6_dec"));
        Assertions.assertEquals("decimal(38,6)", typeOf("avg(cast(v29 as decimal(34, 2)))", "b6_dec"));
        Assertions.assertEquals("decimal(38,6)", typeOf("avg(cast(v29 as decimal(35, 2)))", "b6_dec"));
    }

    @Test
    public void testWindowFormRunsTheNativeWindowAggregates() {
        Expr sum = output("select sum(v) over (partition by k order by v rows unbounded preceding) from b6_dec");
        FunctionCallExpr check = assertCheckedSum(sum, 17, 2, SparkEvalMode.LEGACY);
        List<AnalyticExpr> windows = new ArrayList<>();
        check.collect(AnalyticExpr.class, windows);
        Assertions.assertFalse(windows.isEmpty(), ExprToSql.toSql(check));
        for (AnalyticExpr window : windows) {
            Assertions.assertEquals(FunctionSet.SUM, window.getFnCall().getFunctionName(), ExprToSql.toSql(check));
            Assertions.assertNotNull(window.getWindow(), "the frame is kept: " + ExprToSql.toSql(check));
        }

        Expr avg = output("select avg(v) over (partition by k) from b6_dec");
        assertAverage(avg, 11, 6, SparkEvalMode.LEGACY);
        List<AnalyticExpr> avgWindows = new ArrayList<>();
        avg.collect(AnalyticExpr.class, avgWindows);
        List<String> names = new ArrayList<>();
        for (AnalyticExpr window : avgWindows) {
            names.add(window.getFnCall().getFunctionName());
            Assertions.assertEquals(1, window.getPartitionExprs().size(), ExprToSql.toSql(avg));
        }
        Assertions.assertTrue(names.contains(FunctionSet.SUM) && names.contains(FunctionSet.COUNT), names.toString());

        assertCheckedSum(output("select try_sum(v) over (partition by k) from b6_dec"), 17, 2, SparkEvalMode.TRY);
        // a precision of 29 keeps the Spark window aggregate
        Expr wide = output("select sum(v29) over (partition by k) from b6_dec");
        Assertions.assertTrue(wide instanceof AnalyticExpr, ExprToSql.toSql(wide));
        Assertions.assertEquals(FunctionSet.SPARK_SUM, ((AnalyticExpr) wide).getFnCall().getFunctionName());
    }

    @Test
    public void testDistinctFormKeepsTheSparkAggregate() {
        // audit-b6-sum.md P2: the DISTINCT form keeps spark_sum/spark_avg and their explicit deduplication
        FunctionCallExpr sum = root(output("select sum(distinct v) from b6_dec"), FunctionSet.SPARK_SUM);
        Assertions.assertTrue(sum.isDistinct());
        assertDecimal(sum.getType(), 17, 2);
        FunctionCallExpr avg = root(output("select avg(distinct v) from b6_dec"), FunctionSet.SPARK_AVG);
        Assertions.assertTrue(avg.isDistinct());
        assertDecimal(avg.getType(), 11, 6);
    }

    @Test
    public void testPlanAggregatesWithTheNativeSum() throws Exception {
        String plan = getFragmentPlan("select k, sum(v), avg(v) from b6_dec group by k having sum(v) > 0 "
                + "order by sum(v)");
        Assertions.assertFalse(plan.contains("spark_sum") || plan.contains("spark_avg"), plan);
        Assertions.assertTrue(plan.contains("spark_decimal_check") && plan.contains("spark_decimal_divide"), plan);
        // one aggregate node set: the sum of the select list, of HAVING and of ORDER BY is the same aggregate
        String output = plan.lines().filter(l -> l.contains("output: ") && l.contains("sum("))
                .findFirst().orElse("");
        Assertions.assertEquals(1, output.split("sum\\(", -1).length - 1, plan);
        Assertions.assertTrue(output.contains("count("), plan);
        connectContext.getSessionVariable().setSparkAnsiEnabled(true);
        String ansi = getFragmentPlan("select k, sum(v), avg(v) from b6_dec group by k");
        Assertions.assertFalse(ansi.contains("spark_sum") || ansi.contains("spark_avg"), ansi);
    }

    @Test
    public void testEveryOtherSumKeepsItsPath() {
        // R3: the ANSI and TRY integral sum keep spark_sum, the floating point sum and the LEGACY integral sum the
        // native sum without a check, the ANSI string sum the native sum of the Spark DOUBLE cast
        Assertions.assertTrue(calls(output("select try_sum(k) from b6_dec"), FunctionSet.SPARK_SUM).size() == 1);
        Expr legacyInt = output("select sum(k) from b6_dec");
        Assertions.assertTrue(calls(legacyInt, FunctionSet.SPARK_DECIMAL_CHECK).isEmpty(), ExprToSql.toSql(legacyInt));
        Expr dbl = output("select sum(cast(v as double)) from b6_dec");
        Assertions.assertTrue(calls(dbl, FunctionSet.SPARK_DECIMAL_CHECK).isEmpty(), ExprToSql.toSql(dbl));
        connectContext.getSessionVariable().setSparkAnsiEnabled(true);
        Assertions.assertTrue(calls(output("select sum(k) from b6_dec"), FunctionSet.SPARK_SUM).size() == 1);
        Expr str = output("select sum(cast(k as string)) from b6_dec");
        Assertions.assertTrue(calls(str, FunctionSet.SPARK_DECIMAL_CHECK).isEmpty(), ExprToSql.toSql(str));
        Assertions.assertEquals(1, calls(str, FunctionSet.SUM).size(), ExprToSql.toSql(str));
    }

    // ------------------------------------------------------------------------------- P4: the raising argument guard

    /**
     * audit-b6-sum.md P4: the native sum can be pushed down below a join, and the pushed down projection evaluates the
     * argument for rows the join removes, which Spark never evaluates. An argument that can raise (an eval_mode
     * function in ANSI mode, or a function that raises in every mode) keeps spark_sum/spark_avg, which are not
     * pushed down. Reverting E2 (the guard) turns the first half red, reverting E1 the last assertion.
     */
    @Test
    public void testRaisingArgumentKeepsTheSparkAggregate() throws Exception {
        connectContext.getSessionVariable().setSparkAnsiEnabled(true);
        // v / k is spark_decimal_divide(..., 1): DIVIDE_BY_ZERO in ANSI; its type DECIMAL(18, 13) has 18 digits
        FunctionCallExpr sum = root(output("select sum(v / k) from b6_dec"), FunctionSet.SPARK_SUM);
        assertDecimal(sum.getType(), 28, 13);
        root(output("select avg(v / k) from b6_dec"), FunctionSet.SPARK_AVG);
        root(output("select try_sum(v / k) from b6_dec"), FunctionSet.SPARK_SUM);
        // the ANSI string cast raises CAST_INVALID_INPUT
        root(output("select sum(cast(cast(k as string) as decimal(7, 2))) from b6_dec"), FunctionSet.SPARK_SUM);
        Expr window = output("select sum(v / k) over (partition by k) from b6_dec");
        Assertions.assertTrue(window instanceof AnalyticExpr, ExprToSql.toSql(window));
        Assertions.assertEquals(FunctionSet.SPARK_SUM, ((AnalyticExpr) window).getFnCall().getFunctionName());
        String plan = getFragmentPlan("select k, sum(v / k), avg(v / k) from b6_dec group by k");
        Assertions.assertTrue(plan.contains("spark_sum") && plan.contains("spark_avg"), plan);
        // the same session, an argument that cannot raise: the native aggregate
        assertCheckedSum(output("select sum(v) from b6_dec"), 17, 2, SparkEvalMode.ANSI);
    }

    @Test
    public void testArgumentOfColumnsAndConstantsRunsTheNativeAggregate() throws Exception {
        connectContext.getSessionVariable().setSparkAnsiEnabled(true);
        assertCheckedSum(output("select sum(v) from b6_dec"), 17, 2, SparkEvalMode.ANSI);
        assertAverage(output("select avg(v28) from b6_dec"), 32, 6, SparkEvalMode.ANSI);
        assertCheckedSum(output("select sum(1.23) from b6_dec"), 13, 2, SparkEvalMode.ANSI);
        String plan = getFragmentPlan("select k, sum(v), avg(v) from b6_dec group by k");
        Assertions.assertFalse(plan.contains("spark_sum") || plan.contains("spark_avg"), plan);
        // LEGACY: the DECIMAL division is NULL on a zero divisor, it cannot raise, so there is no guard
        connectContext.getSessionVariable().setSparkAnsiEnabled(false);
        assertCheckedSum(output("select sum(v / k) from b6_dec"), 28, 13, SparkEvalMode.LEGACY);
        assertCheckedSum(output("select try_sum(v / k) from b6_dec"), 28, 13, SparkEvalMode.TRY);
    }

    /**
     * P7: the DECIMAL arithmetic that cannot raise is exempt from the guard. {@code + - *} whose Spark result type
     * is the exact type (no precision loss adjustment) is spark_decimal_check(native op, ...), and the division by
     * a non zero constant with the exact type is spark_decimal_divide(..., constant, 1): both run the native
     * aggregate in ANSI, the q4 and q11 arguments among them.
     */
    @Test
    public void testExactDecimalArithmeticIsExempt() throws Exception {
        connectContext.getSessionVariable().setSparkAnsiEnabled(true);
        // q11: a - b of two DECIMAL(7, 2) is a DECIMAL(8, 2)
        assertCheckedSum(output("select sum(v - v) from b6_dec"), 18, 2, SparkEvalMode.ANSI);
        assertCheckedSum(output("select sum(v + v) from b6_dec"), 18, 2, SparkEvalMode.ANSI);
        // DECIMAL(7, 2) * DECIMAL(7, 2) is a DECIMAL(15, 4)
        assertCheckedSum(output("select sum(v * v) from b6_dec"), 25, 4, SparkEvalMode.ANSI);
        // q4: (a - b + c) / 2, the constant is a DECIMAL(1, 0): (9, 2) / (1, 0) is a DECIMAL(13, 6)
        assertCheckedSum(output("select sum((v - v + v) / 2) from b6_dec"), 23, 6, SparkEvalMode.ANSI);
        assertAverage(output("select avg((v - v) / 2) from b6_dec"), 16, 10, SparkEvalMode.ANSI);
        assertCheckedSum(output("select sum(v / 2.5) from b6_dec"), 22, 6, SparkEvalMode.ANSI);
        assertCheckedSum(output("select try_sum(v * v) from b6_dec"), 25, 4, SparkEvalMode.TRY);
        Expr window = output("select sum(v - v) over (partition by k) from b6_dec");
        assertCheckedSum(window, 18, 2, SparkEvalMode.ANSI);
        String plan = getFragmentPlan("select k, sum(v - v), avg((v + v) / 2) from b6_dec group by k");
        Assertions.assertFalse(plan.contains("spark_sum") || plan.contains("spark_avg"), plan);
    }

    /**
     * audit-b6-sum.md section 1.4: the DECIMAL32 storage of a Spark + - * result is widened to DECIMAL64 under the
     * native sum and count, the width the native plan computes the same arithmetic in (the row size the estimate of
     * the sum column takes; q11 inlined its CTE with the 4 byte DECIMAL32).
     */
    @Test
    public void testDecimal32ArithmeticIsSummedAsDecimal64() throws Exception {
        for (boolean ansi : new boolean[] {false, true}) {
            connectContext.getSessionVariable().setSparkAnsiEnabled(ansi);
            FunctionCallExpr check = assertCheckedSum(output("select sum(v - v) from b6_dec"), 18, 2,
                    ansi ? SparkEvalMode.ANSI : SparkEvalMode.LEGACY);
            Expr argument = calls(check, FunctionSet.SUM).get(0).getChild(0);
            Assertions.assertEquals(PrimitiveType.DECIMAL64, argument.getType().getPrimitiveType(),
                    ExprToSql.toSql(argument));
            assertDecimal(argument.getType(), 8, 2);
            Assertions.assertTrue(argument instanceof CastExpr && argument.getChild(0) instanceof FunctionCallExpr
                    && FunctionSet.SPARK_DECIMAL_CHECK.equals(
                            ((FunctionCallExpr) argument.getChild(0)).getFunctionName()), ExprToSql.toSql(argument));
            Expr avg = output("select avg(v - v) from b6_dec");
            for (String name : List.of(FunctionSet.SUM, FunctionSet.COUNT)) {
                Assertions.assertEquals(PrimitiveType.DECIMAL64,
                        calls(avg, name).get(0).getChild(0).getType().getPrimitiveType(), ExprToSql.toSql(avg));
            }
        }
    }

    /**
     * P7: what the exemption does not cover keeps the Spark aggregate in ANSI: a division by a column or by zero,
     * an operator whose type needs the precision loss adjustment (spark_decimal_multiply/divide of the second
     * shape), and an exempt operator over an operand that can raise.
     */
    @Test
    public void testDecimalArithmeticThatCanRaiseKeepsTheSparkAggregate() throws Exception {
        connectContext.getSessionVariable().setSparkAnsiEnabled(true);
        root(output("select sum(v / k) from b6_dec"), FunctionSet.SPARK_SUM);
        root(output("select sum(v / 0) from b6_dec"), FunctionSet.SPARK_SUM);
        // DECIMAL(38, 10) * DECIMAL(38, 10) is a DECIMAL(38, 6) after the adjustment: it can overflow
        root(output("select sum(case when w * w > 0 then v end) from b6_dec"), FunctionSet.SPARK_SUM);
        // DECIMAL(38, 10) / 2 needs 40 digits: a DECIMAL(38, 10) after the adjustment, the constant divisor is not
        // enough on its own
        root(output("select sum(case when w / 2 > 0 then v end) from b6_dec"), FunctionSet.SPARK_SUM);
        root(output("select avg(case when w * w > 0 then v end) from b6_dec"), FunctionSet.SPARK_AVG);
        // the exempt + over the division by a column
        root(output("select sum(v / k + v) from b6_dec"), FunctionSet.SPARK_SUM);
        root(output("select sum((v / k) / 2) from b6_dec"), FunctionSet.SPARK_SUM);
        // the same shapes in LEGACY cannot raise: the native aggregate
        connectContext.getSessionVariable().setSparkAnsiEnabled(false);
        assertCheckedSum(output("select sum(case when w * w > 0 then v end) from b6_dec"), 17, 2,
                SparkEvalMode.LEGACY);
        assertCheckedSum(output("select sum(v / 0) from b6_dec"), 21, 6, SparkEvalMode.LEGACY);
    }

    // ---------------------------------------------------------------------------------------------------- R4

    private static CreateViewStmt createView(String name, String select) throws Exception {
        CreateViewStmt createView = (CreateViewStmt) SqlParser.parse("CREATE VIEW " + name + " AS " + select,
                connectContext.getSessionVariable()).get(0);
        Analyzer.analyze(createView, connectContext);
        GlobalStateMgr.getCurrentState().getLocalMetastore().createView(createView);
        return createView;
    }

    @Test
    public void testViewStoresTheNativeFormAndKeepsTheSparkTypes() throws Exception {
        CreateViewStmt view = createView("v_b6_sum_avg",
                "select k, sum(v) s, avg(v) a, sum(v) over (partition by k) w from b6_dec group by k, v");
        String definition = view.getInlineViewDef().toLowerCase(Locale.ROOT);
        // the stored text (hpdev fe-ut-revert.log): spark_decimal_check(cast((sum(`test`.`b6_dec`.`v`)) as
        // decimal128(17,2)), ...: the CAST wraps its operand in parentheses and the column is qualified, so the
        // parentheses and the qualifier are not part of the match
        Assertions.assertTrue(Pattern.compile("spark_decimal_check\\(cast\\(+sum\\(").matcher(definition).find(),
                definition);
        Assertions.assertTrue(definition.contains(" as decimal128(17,2))"), definition);
        Assertions.assertTrue(definition.contains("spark_decimal_divide("), definition);
        Assertions.assertTrue(Pattern.compile("cast\\(+count\\(").matcher(definition).find(), definition);
        Assertions.assertTrue(definition.contains(" as decimal128(19,0))"), definition);
        Assertions.assertFalse(definition.contains("spark_sum") || definition.contains("spark_avg"), definition);
        // the body is analyzed again from the stored SQL, in the StarRocks grammar: the avg division is typed from
        // its arguments (SparkDecimalFunctions), so the view keeps the Spark types in both dialects
        Assertions.assertEquals("decimal(17,2)", typeOf("s", "v_b6_sum_avg"));
        Assertions.assertEquals("decimal(11,6)", typeOf("a", "v_b6_sum_avg"));
        Assertions.assertEquals("decimal(17,2)", typeOf("w", "v_b6_sum_avg"));
        connectContext.getSessionVariable().setSqlDialect("StarRocks");
        String plan = getFragmentPlan("select k, s, a, w from v_b6_sum_avg");
        Assertions.assertTrue(plan.contains("spark_decimal_divide") && plan.contains("spark_decimal_check"), plan);
        Assertions.assertFalse(plan.contains("spark_sum") || plan.contains("spark_avg"), plan);
    }
}
