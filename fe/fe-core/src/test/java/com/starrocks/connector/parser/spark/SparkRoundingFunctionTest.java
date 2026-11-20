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
import com.starrocks.connector.parser.spark.function.SparkFunctionNames;
import com.starrocks.connector.parser.spark.function.SparkFunctionRewriter;
import com.starrocks.server.GlobalStateMgr;
import com.starrocks.sql.analyzer.Analyzer;
import com.starrocks.sql.ast.CreateViewStmt;
import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.StatementBase;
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
import java.util.Arrays;
import java.util.List;

/**
 * Phase 2 batch 9, 9b (batch9-l2-l5.md section 2, L2): bround, ceil/floor/ceiling(x, scale) and round of a
 * DOUBLE/FLOAT in the Spark dialect. The expected types are b9/spark-expected.md (Spark 3.5.2 and 4.2.0, ANSI off and
 * on, the four outputs agree): {@link #TYPES} lists every typeof that file measured (raw/g1.sql-g8.sql, g17.sql,
 * g18.sql); the values are checked by test/sql/test_spark_b9_rounding and the backend tests.
 *
 * <p>Reverting H4 (the bround rewrite) turns the bround cases red ("No matching function bround"); reverting H5 (ceil
 * and floor with a scale) the ceil/floor cases; reverting H6 (round of a DOUBLE/FLOAT on the new kernel) the round
 * cases (round(d) is a BIGINT, round(f, 1) a DOUBLE in the native round).
 *
 * <p>The revision after the lead's answers (audit-b9.md, Q3/Q4, b9/spark-expected.md section 4, T1-T7): reverting
 * H11 (round of a DECIMAL on spark_decimal_round) turns {@link #testRoundOfADecimalRunsTheSparkRounding} red;
 * H12 (NON_FOLDABLE_INPUT for round/bround) {@link #testScaleThatIsNotAFoldableIntRaises}; H13 (a NULL scale of
 * round/bround) {@link #testNullScaleOfRoundIsANull}; H14 (ceil/floor of a string or NULL) the T4 rows of
 * {@link #TYPES}; H15 (the overflow error) {@link #testErrorStyleFollowsTheSparkVersion} and the backend tests.
 */
public class SparkRoundingFunctionTest extends SparkTestBase {

    // Spark expression, typeof in Spark (b9/spark-expected.md e1-e8; only the measured typeof columns)
    private static final String[][] TYPES = {
            // e1
            {"bround(v, 1)", "decimal(7,1)"},
            {"bround(v, -1)", "decimal(6,0)"},
            {"bround(v)", "decimal(6,0)"},
            // e2
            {"bround(i, -1)", "int"},
            {"bround(b, -1)", "tinyint"},
            {"bround(l, -1)", "bigint"},
            // e3
            {"bround(d, 2)", "double"},
            {"bround(f, 1)", "float"},
            // e4
            {"round(d, 2)", "double"},
            {"round(f, 1)", "float"},
            // e5
            {"ceil(v, 1)", "decimal(7,1)"},
            {"floor(v, -1)", "decimal(6,0)"},
            {"ceil(v, 3)", "decimal(8,2)"},
            // e6
            {"ceil(i, -1)", "decimal(11,0)"},
            {"floor(b, -1)", "decimal(4,0)"},
            {"ceil(l, 1)", "decimal(21,0)"},
            {"ceil(i, 0)", "decimal(11,0)"},
            // e7
            {"ceil(d, 2)", "decimal(18,2)"},
            {"floor(d, -1)", "decimal(16,0)"},
            {"ceil(f, 1)", "decimal(9,1)"},
            // e8
            {"ceiling(cast(1.234 as decimal(7,3)), 2)", "decimal(7,2)"},
            {"ceil(cast(9.5 as decimal(38,1)), 0)", "decimal(38,0)"},
            {"floor(cast(-99999999999999999999999999999999999.5 as decimal(36,1)), -2)", "decimal(36,0)"},
            {"bround(cast(1.25 as decimal(38,2)), 1)", "decimal(38,1)"},
            {"round(cast(9.95 as decimal(38,2)), 1)", "decimal(38,1)"},
            // section 4 T1
            {"floor(f, 0)", "decimal(8,0)"},
            {"bround(v, 0)", "decimal(6,0)"},
            {"bround(i)", "int"},
            {"bround(b)", "tinyint"},
            // section 4 T3 (t7, t10): the 38 digit result type; the value itself raises (test/sql)
            {"ceil(cast(99999999999999999999999999999999999999 as decimal(38,0)), -1)", "decimal(38,0)"},
            {"floor(cast(-9.99 as decimal(38,2)), 0)", "decimal(37,0)"},
            // section 4 T4 (t13-t16)
            {"round(2.5d, null)", "double"},
            {"ceil('1.5', 1)", "decimal(22,1)"},
            {"ceil(null, 1)", "decimal(22,1)"},
            {"floor(cast(15 as smallint), -1)", "decimal(6,0)"},
            // section 4 T5 (t17)
            {"ceil(1.5, 2147483647)", "decimal(3,1)"},
    };

    // the view columns: the new forms of every argument type (column name, Spark expression)
    private static final String[][] VIEW = {
            {"r1", "bround(v, 1)"},
            {"r2", "bround(v)"},
            {"r3", "bround(i, -1)"},
            {"r4", "bround(b, -1)"},
            {"r5", "bround(l, -1)"},
            {"r6", "bround(d, 2)"},
            {"r7", "bround(f, 1)"},
            {"r8", "round(d, 2)"},
            {"r9", "round(f, 1)"},
            {"r10", "round(d)"},
            {"r11", "ceil(v, 1)"},
            {"r12", "floor(v, -1)"},
            {"r13", "ceil(i, -1)"},
            {"r14", "ceil(l, 1)"},
            {"r15", "ceil(d, 2)"},
            {"r16", "floor(f, 0)"},
    };

    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
        starRocksAssert.withTable("CREATE TABLE `b9_t` (\n"
                + "  `k` int NULL,\n"
                + "  `v` decimal(7, 2) NULL,\n"
                + "  `i` int NULL,\n"
                + "  `b` tinyint NULL,\n"
                + "  `l` bigint NULL,\n"
                + "  `d` double NULL,\n"
                + "  `f` float NULL\n"
                + ") ENGINE=OLAP\n"
                + "DUPLICATE KEY(`k`)\n"
                + "DISTRIBUTED BY HASH(`k`) BUCKETS 1\n"
                + "PROPERTIES (\"replication_num\" = \"1\");");
    }

    @AfterEach
    public void resetSession() {
        connectContext.getSessionVariable().setSqlDialect("spark");
        connectContext.getSessionVariable().setSparkVersion("3.5");
        connectContext.getSessionVariable().setSparkAnsiEnabled(false);
    }

    private static void useSpark(boolean ansi) {
        connectContext.getSessionVariable().setSqlDialect("spark");
        connectContext.getSessionVariable().setSparkAnsiEnabled(ansi);
    }

    private static List<Expr> outputs(String sql) {
        StatementBase statement = analyzeSuccess(sql);
        return ((SelectRelation) ((QueryStatement) statement).getQueryRelation()).getOutputExpression();
    }

    private static Expr output(String sql) {
        return outputs(sql).get(0);
    }

    private static String typeofOf(String sql) {
        Expr expr = output(sql);
        if (expr instanceof StringLiteral) {
            return ((StringLiteral) expr).getValue();
        }
        Assertions.assertTrue(expr instanceof FunctionCallExpr, ExprToSql.toSql(expr));
        Expr child = ((FunctionCallExpr) expr).getChild(0);
        Assertions.assertTrue(child instanceof StringLiteral, ExprToSql.toSql(expr));
        return ((StringLiteral) child).getValue();
    }

    /** The call itself, under the explicit casts a rewrite may leave around it. */
    private static FunctionCallExpr call(String sql) {
        Expr expr = output(sql);
        while (expr instanceof CastExpr) {
            expr = expr.getChild(0);
        }
        Assertions.assertTrue(expr instanceof FunctionCallExpr, sql + ": " + ExprToSql.toSql(expr));
        return (FunctionCallExpr) expr;
    }

    private static long intArg(FunctionCallExpr call, int index) {
        Expr arg = call.getChild(index);
        Assertions.assertTrue(arg instanceof IntLiteral, ExprToSql.toSql(call));
        return ((IntLiteral) arg).getLongValue();
    }

    private static void collectCalls(Expr expr, String name, List<FunctionCallExpr> result) {
        if (expr instanceof FunctionCallExpr && name.equals(((FunctionCallExpr) expr).getFunctionName())) {
            result.add((FunctionCallExpr) expr);
        }
        for (Expr child : expr.getChildren()) {
            collectCalls(child, name, result);
        }
    }

    @Test
    public void testTypeofIsTheSparkType() {
        for (boolean ansi : new boolean[] {false, true}) {
            useSpark(ansi);
            for (String[] type : TYPES) {
                Assertions.assertEquals(type[1], typeofOf("select typeof(" + type[0] + ") from b9_t"),
                        type[0] + " (ansi=" + ansi + ")");
            }
        }
    }

    @Test
    public void testBroundRunsTheSparkRoundingWithHalfEven() {
        FunctionCallExpr decimal = call("select bround(v, 1) from b9_t");
        Assertions.assertEquals(SparkFunctionNames.SPARK_DECIMAL_ROUND, decimal.getFunctionName());
        Assertions.assertEquals(1, intArg(decimal, 1));
        Assertions.assertEquals(SparkFunctionRewriter.ROUND_HALF_EVEN, intArg(decimal, 2));
        Assertions.assertNotNull(decimal.getSparkPinnedReturnType(), ExprToSql.toSql(decimal));

        for (boolean ansi : new boolean[] {false, true}) {
            useSpark(ansi);
            FunctionCallExpr integral = call("select bround(i, -1) from b9_t");
            Assertions.assertEquals(FunctionSet.SPARK_ROUND, integral.getFunctionName());
            Assertions.assertEquals(4, integral.getChildren().size(), ExprToSql.toSql(integral));
            Assertions.assertEquals(SparkFunctionRewriter.ROUND_HALF_EVEN, intArg(integral, 2));
            // the eval_mode stays the last argument: LEGACY wraps, ANSI raises ARITHMETIC_OVERFLOW
            Assertions.assertEquals(ansi ? SparkEvalMode.ANSI.code() : SparkEvalMode.LEGACY.code(),
                    intArg(integral, 3));
        }

        FunctionCallExpr floating = call("select bround(d, 2) from b9_t");
        Assertions.assertEquals(SparkFunctionNames.SPARK_DOUBLE_ROUND, floating.getFunctionName());
        Assertions.assertEquals(SparkFunctionRewriter.ROUND_HALF_EVEN, intArg(floating, 2));
        Assertions.assertEquals(SparkFunctionRewriter.DIGIT_MODE_JDK17, intArg(floating, 3));
    }

    @Test
    public void testRoundOfADoubleRunsTheDecimalFormKernel() {
        // R2: round(DOUBLE/FLOAT, d) and round(DOUBLE) round the decimal form HALF_UP (round(0.285d, 2) is 0.29)
        for (String sql : new String[] {"select round(d, 2) from b9_t", "select round(d) from b9_t",
                "select round(f, 1) from b9_t"}) {
            FunctionCallExpr round = call(sql);
            Assertions.assertEquals(SparkFunctionNames.SPARK_DOUBLE_ROUND, round.getFunctionName(), sql);
            Assertions.assertEquals(SparkFunctionRewriter.ROUND_HALF_UP, intArg(round, 2), sql);
        }
        Assertions.assertEquals(0, intArg(call("select round(d) from b9_t"), 1));
        // the digits of Double.toString follow the JVM of the Spark version: Java 17 for 3.5, the shortest for 4.2
        connectContext.getSessionVariable().setSparkVersion("4.2");
        Assertions.assertEquals(SparkFunctionRewriter.DIGIT_MODE_SHORTEST,
                intArg(call("select round(d, 2) from b9_t"), 3));
        // the integral round keeps its path (spark_round); the DECIMAL one is testRoundOfADecimalRunsTheSparkRounding
        FunctionCallExpr integral = call("select round(i, -1) from b9_t");
        Assertions.assertEquals(FunctionSet.SPARK_ROUND, integral.getFunctionName());
        Assertions.assertEquals(3, integral.getChildren().size(), ExprToSql.toSql(integral));
    }

    @Test
    public void testRoundOfADecimalRunsTheSparkRounding() {
        // Q3: round(DECIMAL) overflows 38 digits with an error as ceil and bround do, so it runs spark_decimal_round
        // HALF_UP with the RoundBase type pinned (the batch 8 castDecimalRound no longer sees a round of a DECIMAL)
        for (String sql : new String[] {"select round(v, 1) from b9_t", "select round(v) from b9_t",
                "select round(v, -1) from b9_t"}) {
            FunctionCallExpr round = call(sql);
            Assertions.assertEquals(SparkFunctionNames.SPARK_DECIMAL_ROUND, round.getFunctionName(), sql);
            Assertions.assertEquals(SparkFunctionRewriter.ROUND_HALF_UP, intArg(round, 2), sql);
            Assertions.assertNotNull(round.getSparkPinnedReturnType(), sql);
        }
        Assertions.assertEquals(0, intArg(call("select round(v) from b9_t"), 1));
    }

    @Test
    public void testErrorStyleFollowsTheSparkVersion() {
        // Q3 (section 4 T3): 3.5.2 raises DECIMAL_PRECISION_EXCEEDS_MAX_PRECISION (0), 4.2.0
        // NUMERIC_VALUE_OUT_OF_RANGE.WITHOUT_SUGGESTION (1), in LEGACY and ANSI alike
        String[] sqls = {"select ceil(v, 1) from b9_t", "select floor(v, -1) from b9_t",
                "select bround(v, 1) from b9_t", "select round(v, 1) from b9_t"};
        for (String version : new String[] {"3.5", "4.2"}) {
            connectContext.getSessionVariable().setSparkVersion(version);
            for (boolean ansi : new boolean[] {false, true}) {
                connectContext.getSessionVariable().setSparkAnsiEnabled(ansi);
                for (String sql : sqls) {
                    FunctionCallExpr round = call(sql);
                    Assertions.assertEquals(4, round.getChildren().size(), sql);
                    Assertions.assertEquals("4.2".equals(version) ? 1 : 0, intArg(round, 3),
                            sql + " (" + version + ", ansi=" + ansi + ")");
                }
            }
        }
    }

    @Test
    public void testOnlyAThirtyEightDigitResultCanRaise() {
        // the raising list (SparkRaisingFunctions, kSparkAlwaysRaisingFunctions): a result below 38 digits cannot
        // overflow, so the CASE/IF guards and the aggregate push down treat it as harmless
        Assertions.assertFalse(SparkRaisingFunctions.raisesByItself(call("select ceil(v, 1) from b9_t")));
        Assertions.assertFalse(SparkRaisingFunctions.raisesByItself(call("select round(v, 1) from b9_t")));
        Assertions.assertTrue(SparkRaisingFunctions.raisesByItself(call(
                "select ceil(cast(99999999999999999999999999999999999999 as decimal(38,0)), -1) from b9_t")));
        Assertions.assertTrue(SparkRaisingFunctions.raisesByItself(call(
                "select bround(cast(1.25 as decimal(38,2)), 1) from b9_t")));
    }

    @Test
    public void testNullScaleOfRoundIsANull() {
        // Q4 (section 4 T4, t12/t13): a NULL scale of round/bround is a NULL of the round type, not an error
        for (boolean ansi : new boolean[] {false, true}) {
            useSpark(ansi);
            for (String[] c : new String[][] {
                    {"round(d, null)", "DOUBLE"}, {"round(f, null)", "FLOAT"}, {"round(i, null)", "INT"},
                    {"bround(v, null)", "DECIMAL32(6,0)"},
                    {"round(v, null)", "DECIMAL32(6,0)"},
                    {"bround(d, null)", "DOUBLE"}}) {
                Expr expr = output("select " + c[0] + " from b9_t");
                Assertions.assertEquals(c[1], expr.getType().toString(), c[0] + ": " + ExprToSql.toSql(expr));
                List<FunctionCallExpr> rounds = new ArrayList<>();
                for (String name : new String[] {SparkFunctionNames.SPARK_DECIMAL_ROUND,
                        SparkFunctionNames.SPARK_DOUBLE_ROUND, FunctionSet.SPARK_ROUND, FunctionSet.ROUND}) {
                    collectCalls(expr, name, rounds);
                }
                Assertions.assertTrue(rounds.isEmpty(), c[0] + ": " + ExprToSql.toSql(expr));
            }
        }
    }

    @Test
    public void testColumnNamesAreTheSparkNames() throws Exception {
        // section 4 T7 (raw-t/hdr.txt, the same in 3.5.2 and 4.2.0): a one argument bround gets ", 0", ceiling keeps
        // the name it was called with
        Assertions.assertEquals(Arrays.asList("ceil(v, 1)", "floor(v, -1)", "ceiling(v, 1)", "bround(v, 1)",
                        "bround(v, 0)", "bround(i, -1)", "round(d, 1)", "round(d, 0)", "ceil(i, 0)"),
                getPlanAndFragment("select ceil(v, 1), floor(v, -1), ceiling(v, 1), bround(v, 1), bround(v), "
                        + "bround(i, -1), round(d, 1), round(d), ceil(i, 0) from b9_t").second.getColNames());
    }

    @Test
    public void testCeilFloorWithAScaleRoundTheSparkDecimal() {
        FunctionCallExpr ceil = call("select ceil(v, 1) from b9_t");
        Assertions.assertEquals(SparkFunctionNames.SPARK_DECIMAL_ROUND, ceil.getFunctionName());
        Assertions.assertEquals(SparkFunctionRewriter.ROUND_CEILING, intArg(ceil, 2));
        FunctionCallExpr floor = call("select floor(v, 1) from b9_t");
        Assertions.assertEquals(SparkFunctionRewriter.ROUND_FLOOR, intArg(floor, 2));
        // a DOUBLE takes the Spark cast to DECIMAL(30, 15) first: NULL out of range in LEGACY, an error in ANSI
        for (boolean ansi : new boolean[] {false, true}) {
            useSpark(ansi);
            List<FunctionCallExpr> casts = new ArrayList<>();
            collectCalls(output("select ceil(d, 2) from b9_t"), FunctionSet.SPARK_CAST_DECIMAL, casts);
            Assertions.assertEquals(1, casts.size(), "ansi=" + ansi);
            Assertions.assertEquals(30, intArg(casts.get(0), 1));
            Assertions.assertEquals(15, intArg(casts.get(0), 2));
            Assertions.assertEquals(ansi ? SparkEvalMode.ANSI.code() : SparkEvalMode.LEGACY.code(),
                    intArg(casts.get(0), 3));
        }
        // a FLOAT is DECIMAL(14, 7) (b9/spark-expected.md e7)
        List<FunctionCallExpr> casts = new ArrayList<>();
        collectCalls(output("select ceil(f, 1) from b9_t"), FunctionSet.SPARK_CAST_DECIMAL, casts);
        Assertions.assertEquals(1, casts.size());
        Assertions.assertEquals(14, intArg(casts.get(0), 1));
        Assertions.assertEquals(7, intArg(casts.get(0), 2));
    }

    @Test
    public void testScaleThatIsNotAFoldableIntRaises() {
        // b9/spark-expected.md section 2 (g16.sql) and research-l2-l5 s13: ceil(v, k) and ceil(x, null)
        for (boolean ansi : new boolean[] {false, true}) {
            useSpark(ansi);
            for (String sql : new String[] {"select ceil(v, k) from b9_t", "select ceil(v, null) from b9_t",
                    "select floor(d, k) from b9_t", "select ceiling(i, k) from b9_t"}) {
                analyzeFail(sql, "[NON_FOLDABLE_ARGUMENT]");
            }
            // Q4 (section 4 T4, t11): round and bround check the scale in RoundBase, a different error class
            for (String sql : new String[] {"select bround(v, k) from b9_t", "select bround(d, k) from b9_t",
                    "select bround(i, k) from b9_t", "select round(v, k) from b9_t", "select round(d, k) from b9_t",
                    "select round(f, k) from b9_t", "select round(i, k) from b9_t"}) {
                analyzeFail(sql, "[DATATYPE_MISMATCH.NON_FOLDABLE_INPUT]");
            }
        }
        analyzeFail("select bround(v, k) from b9_t", "[DATATYPE_MISMATCH.NON_FOLDABLE_INPUT] Cannot resolve \"bround(");
        analyzeFail("select bround(v, k) from b9_t", "due to data type mismatch: the input scale should be a foldable "
                + "\"INT\" expression; however, got \"");
        analyzeFail("select ceil(v, k) from b9_t", "The function `ceil` requires the parameter `scale` to be a "
                + "foldable expression of the type \"INT\"");
    }

    @Test
    public void testNativeDialectKeepsItsRound() {
        connectContext.getSessionVariable().setSqlDialect("StarRocks");
        Expr round = output("select round(d, 2) from b9_t");
        Assertions.assertTrue(round instanceof FunctionCallExpr, ExprToSql.toSql(round));
        Assertions.assertEquals(FunctionSet.ROUND, ((FunctionCallExpr) round).getFunctionName());
        Expr one = output("select round(d) from b9_t");
        Assertions.assertEquals(FunctionSet.ROUND, ((FunctionCallExpr) one).getFunctionName());
        Assertions.assertTrue(one.getType().isBigint(), one.getType().toSql());
    }

    // ------------------------------------------------------------------------------------------------ views

    private static String body() {
        StringBuilder sb = new StringBuilder("select k");
        for (String[] column : VIEW) {
            sb.append(", ").append(column[1]).append(' ').append(column[0]);
        }
        return sb.append(" from b9_t").toString();
    }

    private static CreateViewStmt createView(String name, String select) throws Exception {
        CreateViewStmt createView = (CreateViewStmt) SqlParser.parse("CREATE VIEW " + name + " AS " + select,
                connectContext.getSessionVariable()).get(0);
        Analyzer.analyze(createView, connectContext);
        GlobalStateMgr.getCurrentState().getLocalMetastore().createView(createView);
        return createView;
    }

    /** The stored definition, parsed by the StarRocks parser as View#getQueryStatement does, and analyzed. */
    private static List<Expr> analyzedDefinition(String definition) {
        StatementBase statement = SqlParser.parseInternal(definition, connectContext.getSessionVariable()).get(0);
        Analyzer.analyze(statement, connectContext);
        return ((SelectRelation) ((QueryStatement) statement).getQueryRelation()).getOutputExpression();
    }

    /** The type as Spark sees it: a DECIMAL is its precision and scale, without the storage width. */
    private static String sparkType(Type type) {
        if (type.isDecimalV3()) {
            ScalarType decimal = (ScalarType) type;
            return "decimal(" + decimal.getScalarPrecision() + "," + decimal.getScalarScale() + ")";
        }
        return type.toSql();
    }

    private static void assertViewKeepsTheTypes(String name, boolean createdAnsi) throws Exception {
        useSpark(createdAnsi);
        String[] direct = new String[VIEW.length];
        for (int c = 0; c < VIEW.length; c++) {
            direct[c] = typeofOf("select typeof(" + VIEW[c][1] + ") from b9_t");
        }
        List<Expr> directExprs = outputs(body());
        CreateViewStmt view = createView(name, body());
        String definition = view.getInlineViewDef();
        for (boolean ansi : new boolean[] {false, true}) {
            useSpark(ansi);
            for (int c = 0; c < VIEW.length; c++) {
                Assertions.assertEquals(direct[c], typeofOf("select typeof(" + VIEW[c][0] + ") from " + name),
                        VIEW[c][0] + " = " + VIEW[c][1] + " (view created with ansi=" + createdAnsi
                                + ", read with ansi=" + ansi + "): " + definition);
            }
        }
        for (String dialect : new String[] {"spark", "StarRocks"}) {
            connectContext.getSessionVariable().setSqlDialect(dialect);
            List<Expr> read = outputs("select * from " + name);
            List<Expr> stored = analyzedDefinition(definition);
            Assertions.assertEquals(directExprs.size(), read.size());
            Assertions.assertEquals(directExprs.size(), stored.size());
            for (int i = 1; i < directExprs.size(); i++) {
                String column = VIEW[i - 1][0] + " = " + VIEW[i - 1][1] + " in the " + dialect + " dialect";
                String type = sparkType(directExprs.get(i).getType());
                Assertions.assertEquals(type, sparkType(read.get(i).getType()), column + ": " + definition);
                Assertions.assertEquals(type, sparkType(stored.get(i).getType()),
                        column + ": " + ExprToSql.toSql(stored.get(i)));
                // the rounding call keeps its own type in the stored definition (the pinned spark_decimal_round)
                for (String function : new String[] {SparkFunctionNames.SPARK_DECIMAL_ROUND,
                        SparkFunctionNames.SPARK_DOUBLE_ROUND, FunctionSet.SPARK_ROUND}) {
                    List<FunctionCallExpr> before = new ArrayList<>();
                    List<FunctionCallExpr> after = new ArrayList<>();
                    collectCalls(directExprs.get(i), function, before);
                    collectCalls(stored.get(i), function, after);
                    Assertions.assertEquals(before.size(), after.size(),
                            column + ": " + ExprToSql.toSql(stored.get(i)));
                    for (int j = 0; j < before.size(); j++) {
                        Assertions.assertEquals(sparkType(before.get(j).getType()), sparkType(after.get(j).getType()),
                                column + ": " + ExprToSql.toSql(stored.get(i)));
                    }
                }
            }
            getFragmentPlan("select * from " + name);
        }
    }

    /**
     * The overloads of spark_double_round (DOUBLE, FLOAT) and of the four argument spark_round (TINYINT to BIGINT)
     * differ in the first argument only. The stored scale literal reads back as a TINYINT, which no overload takes,
     * so the stored call is resolved by the implicit cast rules, in the order the overloads are registered: the
     * DOUBLE overload comes before the FLOAT one and took a FLOAT call (audit-b9.md 5.1, H11 note). The FLOAT result
     * is pinned (H19); the integer overloads are registered from the narrowest type up, which this case checks.
     */
    @Test
    public void testFloatRoundingKeepsItsTypeInAView() throws Exception {
        String[][] columns = {
                {"c1", "round(f, 1)", "FLOAT"}, {"c2", "bround(f, 1)", "FLOAT"},
                {"c3", "bround(cast(i as smallint), -1)", "SMALLINT"}, {"c4", "bround(b, -1)", "TINYINT"},
                {"c5", "bround(i, -1)", "INT"}, {"c6", "bround(l, -1)", "BIGINT"}, {"c7", "round(d, 1)", "DOUBLE"}};
        StringBuilder select = new StringBuilder("select k");
        for (String[] column : columns) {
            select.append(", ").append(column[1]).append(' ').append(column[0]);
        }
        // the expected type is compared as the PrimitiveType: Type#toSql prints the MySQL spelling (float,
        // tinyint(4), int(11), ...), not the name of the enum
        useSpark(false);
        CreateViewStmt view = createView("v_b9_float", select.append(" from b9_t").toString());
        for (String dialect : new String[] {"spark", "StarRocks"}) {
            connectContext.getSessionVariable().setSqlDialect(dialect);
            List<Expr> read = outputs("select * from v_b9_float");
            List<Expr> stored = analyzedDefinition(view.getInlineViewDef());
            for (int c = 0; c < columns.length; c++) {
                String label = columns[c][1] + " in the " + dialect + " dialect: " + view.getInlineViewDef();
                PrimitiveType expected = PrimitiveType.valueOf(columns[c][2]);
                Assertions.assertEquals(expected, read.get(c + 1).getType().getPrimitiveType(), label);
                Assertions.assertEquals(expected, stored.get(c + 1).getType().getPrimitiveType(), label);
            }
        }
        useSpark(false);
        Assertions.assertEquals("float", typeofOf("select typeof(c1) from v_b9_float"));
        Assertions.assertEquals("float", typeofOf("select typeof(c2) from v_b9_float"));
    }

    @Test
    public void testLegacyViewKeepsTheSparkTypes() throws Exception {
        assertViewKeepsTheTypes("v_b9_legacy", false);
    }

    @Test
    public void testAnsiViewKeepsTheSparkTypes() throws Exception {
        assertViewKeepsTheTypes("v_b9_ansi", true);
    }
}
