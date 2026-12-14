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

import com.starrocks.sql.analyzer.Analyzer;
import com.starrocks.sql.ast.CreateViewStmt;
import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.ast.expression.CaseExpr;
import com.starrocks.sql.ast.expression.CastExpr;
import com.starrocks.sql.ast.expression.CollectionElementExpr;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.ExprToSql;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.IntLiteral;
import com.starrocks.sql.ast.expression.LiteralExpr;
import com.starrocks.sql.ast.expression.SlotRef;
import com.starrocks.sql.ast.expression.StringLiteral;
import com.starrocks.sql.ast.expression.TypeDef;
import com.starrocks.sql.parser.SqlParser;
import com.starrocks.type.FloatType;
import com.starrocks.type.IntegerType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/**
 * Phase 2 batch 14 (batch14-p1-functions.md): {@code percentile_cont(p) WITHIN GROUP (ORDER BY x)} runs the native
 * {@code percentile_cont(CAST(x AS DOUBLE), p')}, the function forms {@code percentile_cont(...)} /
 * {@code percentile_disc(...)} and {@code now(1)} raise the Spark errors, and {@code get} checks its arguments like
 * Spark. Every test runs for both versions where the two agree, and for each version where they differ.
 *
 * <p>The error texts are the measured Spark outputs of tools/spark-compat/diff/probes/p1_functions.sql
 * (handbook/plans/active/2026-11-12-spark42-alignment/research/evidence-p1fn/spark-{3.5.2,4.2.0}-LEGACY.txt), without
 * the expression text, which Spark prints from its own plan; a case that is not measured says so. The values are
 * checked by test/sql test_spark_b14_p1_functions and the harness group p1_functions.
 */
public class SparkP1FunctionsTest extends SparkTestBase {
    private static final String[] VERSIONS = {"3.5", "4.2"};

    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
    }

    @AfterEach
    public void resetSession() {
        connectContext.getSessionVariable().setSqlDialect("spark");
        connectContext.getSessionVariable().setSparkVersion("3.5");
    }

    private static void useVersion(String version) {
        connectContext.getSessionVariable().setSqlDialect("spark");
        connectContext.getSessionVariable().setSparkVersion(version);
    }

    private static List<Expr> outputs(StatementBase statement) {
        return ((SelectRelation) ((QueryStatement) statement).getQueryRelation()).getOutputExpression();
    }

    private static Expr output(String sql) {
        return outputs(analyzeSuccess(sql)).get(0);
    }

    /** The resolved native percentile_cont(DOUBLE, DOUBLE) call that the WITHIN GROUP form became. */
    private static FunctionCallExpr percentileCall(Expr expr, String what) {
        Assertions.assertTrue(expr instanceof FunctionCallExpr, what + ": not a function call but " + expr);
        FunctionCallExpr call = (FunctionCallExpr) expr;
        Assertions.assertEquals("percentile_cont", call.getFunctionName().toLowerCase(), what);
        Assertions.assertEquals(2, call.getChildren().size(), what + ": " + call.getChildren());
        Assertions.assertNotNull(call.getFn(), what + ": the call is not resolved");
        Assertions.assertTrue(call.getType().isDouble(), what + ": the result is " + call.getType());
        Assertions.assertTrue(call.getFn().getArgs()[0].isDouble(), what + ": " + call.getFn().signatureString());
        Assertions.assertTrue(call.getFn().getArgs()[1].isDouble(), what + ": " + call.getFn().signatureString());
        Assertions.assertTrue(call.getChild(0).getType().isDouble(), what + ": the value is " + call.getChild(0).getType());
        return call;
    }

    private static FunctionCallExpr percentile(String sql) {
        return percentileCall(output(sql), sql);
    }

    /** The constant percentage of the native call, through the explicit casts that keep its type in a view. */
    private static double rate(FunctionCallExpr call) {
        Expr rate = call.getChild(1);
        while (rate instanceof CastExpr) {
            Assertions.assertTrue(rate.getType().isDouble(), "the percentage is cast to " + rate.getType());
            rate = rate.getChild(0);
        }
        Assertions.assertTrue(rate instanceof LiteralExpr, "the percentage is not a literal: " + call.getChild(1));
        return ((LiteralExpr) rate).getDoubleValue();
    }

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

    private static List<Expr> collect(Expr root, Class<? extends Expr> kind) {
        List<Expr> found = new ArrayList<>();
        root.collect(e -> kind.isInstance(e), found);
        return found;
    }

    // ------------------------------------------ percentile_cont WITHIN GROUP ------------------------------------------

    @Test
    public void testWithinGroupRunsTheNativePercentileCont() {
        for (String version : VERSIONS) {
            useVersion(version);
            // p1_pc_basic, p1_pc_bounds, p1_pc_nulls_last: ASC (with or without NULLS FIRST) keeps p
            Assertions.assertEquals(0.5, rate(percentile("select percentile_cont(0.5) within group (order by tc) "
                    + "from tall")), version);
            Assertions.assertEquals(0.25, rate(percentile("select percentile_cont(0.25) within group (order by tc asc "
                    + "nulls first) from tall")), version);
            Assertions.assertEquals(0.0, rate(percentile("select percentile_cont(0) within group (order by tc) "
                    + "from tall")), version);
            Assertions.assertEquals(1.0, rate(percentile("select percentile_cont(1) within group (order by tc) "
                    + "from tall")), version);
            // p1_pc_desc: 0.25 DESC is 9, the 0.75 ascending; NULLS LAST changes nothing (p1_pc_nulls_last)
            Assertions.assertEquals(0.75, rate(percentile("select percentile_cont(0.25) within group (order by tc desc) "
                    + "from tall")), version);
            Assertions.assertEquals(0.5, rate(percentile("select percentile_cont(0.5) within group (order by tc desc "
                    + "nulls last) from tall")), version);
            Assertions.assertEquals(1.0, rate(percentile("select percentile_cont(0) within group (order by tc desc) "
                    + "from tall")), version);
            Assertions.assertEquals(0.75, rate(percentile("select percentile_cont(0.25D) within group (order by tc "
                    + "desc) from tall")), version);
            // p1_pc_typeof
            Assertions.assertEquals("double", typeOf("percentile_cont(0.5) within group (order by tc)", "tall"),
                    version);
        }
    }

    @Test
    public void testWithinGroupCastsTheValueToDouble() {
        for (String version : VERSIONS) {
            useVersion(version);
            // integers, FLOAT, DECIMAL (p1_pc_decimal: 0.9999 DOUBLE) and a NULL: an explicit cast, kept by a view
            for (String value : new String[] {"tb", "tc", "td", "te", "tj", "cast(null as int)", "null"}) {
                FunctionCallExpr call = percentile("select percentile_cont(0.5) within group (order by " + value
                        + ") from tall");
                Assertions.assertTrue(call.getChild(0) instanceof CastExpr
                        && !((CastExpr) call.getChild(0)).isImplicit(), value + ": " + call.getChild(0));
            }
            // a DOUBLE is used as it is
            FunctionCallExpr dbl = percentile("select percentile_cont(0.3) within group (order by tf) from tall");
            Assertions.assertTrue(dbl.getChild(0) instanceof SlotRef, dbl.getChild(0).toString());
            // a STRING is Spark's implicit string to DOUBLE cast (p1_pc_bad_type: 0.0 in LEGACY)
            FunctionCallExpr str = percentile("select percentile_cont(0.5) within group (order by ta) from tall");
            Assertions.assertTrue(str.getChild(0) instanceof FunctionCallExpr, str.getChild(0).toString());
            Assertions.assertEquals("spark_string_to_double",
                    ((FunctionCallExpr) str.getChild(0)).getFunctionName().toLowerCase(), version);
        }
    }

    @Test
    public void testWithinGroupFilterAndGroupBy() throws Exception {
        for (String version : VERSIONS) {
            useVersion(version);
            // p1_pc_filter: FILTER (WHERE cond) is CASE WHEN cond THEN x END, the rows it rejects are NULL
            FunctionCallExpr filtered = percentile("select percentile_cont(0.5) within group (order by tc) "
                    + "filter (where tb % 2 = 0) from tall");
            Assertions.assertFalse(collect(filtered.getChild(0), CaseExpr.class).isEmpty(),
                    "FILTER is not a CASE around the value: " + filtered.getChild(0));
            // p1_pc_group: an aggregate of each group
            assertPlanContains("select tb % 3 k, percentile_cont(0.5) within group (order by tc) from tall "
                    + "group by tb % 3", "percentile_cont(");
        }
    }

    @Test
    public void testWithinGroupRejectsANonNumericValue() {
        // p1_pc_date
        useVersion("3.5");
        for (String value : new String[] {"th", "ti", "true"}) {
            analyzeFail("select percentile_cont(0.5) within group (order by " + value + ") from tall",
                    "[DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] Cannot resolve \"percentile_cont(");
            analyzeFail("select percentile_cont(0.5) within group (order by " + value + ") from tall",
                    "due to data type mismatch: Parameter 1 requires the (\"NUMERIC\" or \"INTERVAL DAY TO SECOND\" or "
                            + "\"INTERVAL YEAR TO MONTH\") type, however ");
        }
        analyzeFail("select percentile_cont(0.5) within group (order by th) from tall", "has the type \"TIMESTAMP\".");
        useVersion("4.2");
        analyzeFail("select percentile_cont(0.5) within group (order by th) from tall",
                "The first parameter requires the (\"NUMERIC\" or \"INTERVAL DAY TO SECOND\" or \"INTERVAL YEAR TO "
                        + "MONTH\") type, however ");
        analyzeFail("select percentile_cont(0.5) within group (order by ti) from tall",
                "[DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE]");
    }

    @Test
    public void testWithinGroupChecksThePercentage() {
        for (String version : VERSIONS) {
            useVersion(version);
            // p1_pc_bad_percent
            analyzeFail("select percentile_cont(1.5) within group (order by tc) from tall",
                    "[DATATYPE_MISMATCH.VALUE_OUT_OF_RANGE] Cannot resolve \"percentile_cont(");
            analyzeFail("select percentile_cont(1.5) within group (order by tc) from tall",
                    "due to data type mismatch: The percentage must be between [0.0, 1.0] (current value = 1.5D).");
            analyzeFail("select percentile_cont(1.5) within group (order by tc desc) from tall",
                    "(current value = 1.5D).");
            // not measured: the same rule below 0 and for a DOUBLE literal
            analyzeFail("select percentile_cont(2D) within group (order by tc) from tall", "(current value = 2.0D).");
            // p1_pc_column_percent
            analyzeFail("select percentile_cont(tc / 100) within group (order by tc) from tall",
                    "[DATATYPE_MISMATCH.NON_FOLDABLE_INPUT] Cannot resolve \"percentile_cont(");
        }
        useVersion("3.5");
        analyzeFail("select percentile_cont(tc / 100) within group (order by tc) from tall",
                "the input percentage should be a foldable \"DOUBLE\" expression; however, got \"");
        useVersion("4.2");
        analyzeFail("select percentile_cont(tc / 100) within group (order by tc) from tall",
                "the input `percentage` should be a foldable \"DOUBLE\" expression; however, got \"");
    }

    @Test
    public void testWithinGroupWindowAndPercentileDiscAreRejected() {
        for (String version : VERSIONS) {
            useVersion(version);
            // p1_pc_window: Spark's frame is the whole partition; the dialect does not run it
            analyzeFail("select percentile_cont(0.5) within group (order by tc) over (partition by tb) from tall",
                    "percentile_cont(p) WITHIN GROUP (ORDER BY x) with OVER is not supported in the Spark dialect");
            // p1_pc_disc, p1_pd_even: the discrete rule differs from the native percentile_disc
            analyzeFail("select percentile_disc(0.5) within group (order by tc) from tall",
                    "percentile_disc(p) WITHIN GROUP (ORDER BY x) is not supported in the Spark dialect");
            analyzeFail("select percentile_disc(0.5) within group (order by tc) over (partition by tb) from tall",
                    "percentile_disc(p) WITHIN GROUP (ORDER BY x) is not supported in the Spark dialect");
        }
    }

    /**
     * A view stores the StarRocks SQL of the native call and reads it back in the StarRocks parser: the value stays a
     * DOUBLE and the percentage keeps the reversed DESC value and its DOUBLE type.
     */
    @Test
    public void testWithinGroupInAView() throws Exception {
        useVersion("3.5");
        String select = "select percentile_cont(0.25) within group (order by tc desc) p, "
                + "percentile_cont(0.5) within group (order by tj) q, percentile_cont(0.3) within group (order by tf) r "
                + "from tall";
        CreateViewStmt view = (CreateViewStmt) SqlParser.parse("create view b14_pc_view as " + select,
                connectContext.getSessionVariable()).get(0);
        Analyzer.analyze(view, connectContext);
        String definition = view.getInlineViewDef();
        double[] expected = {0.75, 0.5, 0.3};
        for (String dialect : new String[] {"spark", "StarRocks"}) {
            connectContext.getSessionVariable().setSqlDialect(dialect);
            StatementBase stored = SqlParser.parseInternal(definition, connectContext.getSessionVariable()).get(0);
            Analyzer.analyze(stored, connectContext);
            List<Expr> outputs = outputs(stored);
            for (int i = 0; i < expected.length; i++) {
                String what = "column " + i + " read back in the " + dialect + " dialect: " + definition;
                Assertions.assertEquals(expected[i], rate(percentileCall(outputs.get(i), what)), what);
            }
        }
    }

    // ------------------------------------ batch 15 (batch15-leftovers.md) ------------------------------------

    /**
     * notes-b15 N2: the Spark rewrites build explicit casts from a resolved type (no TypeDef); comparing one with a
     * parsed CAST (the aggregate deduplication of the select analysis does) threw a NullPointerException.
     */
    @Test
    public void testCastsWithAndWithoutATypeDefAreComparable() {
        IntLiteral column = new IntLiteral(1);
        CastExpr parsed = new CastExpr(new TypeDef(FloatType.DOUBLE), column);
        CastExpr resolved = new CastExpr(FloatType.DOUBLE, column);
        resolved.setImplicit(false);
        Assertions.assertFalse(parsed.equals(resolved));
        Assertions.assertFalse(resolved.equals(parsed));
        Assertions.assertEquals(parsed, new CastExpr(new TypeDef(FloatType.DOUBLE), column));
        useVersion("3.5");
        // the user's CAST and the rewrite's CAST of the other value meet in one select
        analyzeSuccess("select percentile_cont(0.5) within group (order by tc), "
                + "percentile_cont(0.5) within group (order by cast(tc as double)) from tall");
    }

    private static List<String> names(String sql) {
        return ((SelectRelation) ((QueryStatement) analyzeSuccess(sql)).getQueryRelation()).getColumnOutputNames();
    }

    /**
     * 1.1 (14-R1): the output name Spark gives an unaliased WITHIN GROUP call, measured on 3.5.2 and 4.2.0
     * (b15_pc_name_*, b15_median_name; the same in both versions): the percentage as written, DESC shown and ASC and
     * NULLS FIRST / LAST not, FILTER after the call, and the default frequency of percentile(x, p).
     */
    @Test
    public void testWithinGroupOutputNames() {
        for (String version : VERSIONS) {
            useVersion(version);
            Assertions.assertEquals(List.of("percentile_cont(0.5) WITHIN GROUP (ORDER BY tc)"),
                    names("select percentile_cont(0.5) within group (order by tc) from tall"), version);
            Assertions.assertEquals(List.of("percentile_cont(0.25) WITHIN GROUP (ORDER BY tc DESC)"),
                    names("select percentile_cont(0.25) within group (order by tc desc) from tall"), version);
            Assertions.assertEquals(List.of("percentile_cont(0.25) WITHIN GROUP (ORDER BY tc)",
                            "percentile_cont(0.25) WITHIN GROUP (ORDER BY tc DESC)",
                            "percentile_cont(0.25) WITHIN GROUP (ORDER BY tc)",
                            "percentile_cont(0.25) WITHIN GROUP (ORDER BY tc DESC)"),
                    names("select percentile_cont(0.25) within group (order by tc asc nulls first), "
                            + "percentile_cont(0.25) within group (order by tc desc nulls last), "
                            + "percentile_cont(0.25) within group (order by tc asc nulls last), "
                            + "percentile_cont(0.25) within group (order by tc desc nulls first) from tall"), version);
            Assertions.assertEquals(List.of("percentile_cont(0.5) WITHIN GROUP (ORDER BY tc) FILTER (WHERE ((tb % 2) = 0))"),
                    names("select percentile_cont(0.5) within group (order by tc) filter (where tb % 2 = 0) from tall"),
                    version);
            Assertions.assertEquals(List.of("percentile_cont((1 / 4)) WITHIN GROUP (ORDER BY (tc + 1))",
                            "percentile_cont(0.5) WITHIN GROUP (ORDER BY CAST(tc AS DOUBLE))"),
                    names("select percentile_cont(1 / 4) within group (order by tc + 1), "
                            + "percentile_cont(0.5) within group (order by cast(tc as double)) from tall"), version);
            Assertions.assertEquals(List.of("percentile_cont(0.50) WITHIN GROUP (ORDER BY tj)",
                            "percentile_cont(1) WITHIN GROUP (ORDER BY tc)", "percentile_cont(0.25) WITHIN GROUP (ORDER BY tc)",
                            "percentile_cont(CAST(NaN AS DOUBLE)) WITHIN GROUP (ORDER BY tc)"),
                    names("select percentile_cont(0.50) within group (order by tj), percentile_cont(1) within group "
                            + "(order by tc), percentile_cont('0.25') within group (order by tc), "
                            + "percentile_cont(cast('NaN' as double)) within group (order by tc) from tall"), version);
            Assertions.assertEquals(List.of("(tb % 3)", "percentile_cont(0.5) WITHIN GROUP (ORDER BY tc)"),
                    names("select tb % 3, percentile_cont(0.5) within group (order by tc) from tall group by tb % 3"),
                    version);
            Assertions.assertEquals(List.of("round(percentile_cont(0.5) WITHIN GROUP (ORDER BY tc), 1)",
                            "(percentile_cont(0.5) WITHIN GROUP (ORDER BY tc) + 1)",
                            "typeof(percentile_cont(0.5) WITHIN GROUP (ORDER BY tc))"),
                    names("select round(percentile_cont(0.5) within group (order by tc), 1), percentile_cont(0.5) within "
                            + "group (order by tc) + 1, typeof(percentile_cont(0.5) within group (order by tc)) from tall"),
                    version);
            Assertions.assertEquals(List.of("median(tc)", "percentile(tc, 0.5, 1)"),
                    names("select median(tc), percentile(tc, 0.5) from tall"), version);
            // an alias wins as before
            Assertions.assertEquals(List.of("p"), names("select percentile_cont(0.5) within group (order by tc) p from tall"),
                    version);
        }
    }

    /**
     * 1.2 (14-R2) and 1.5 (B1): a constant percentage is evaluated at analysis time like Spark (b15_pc_range_*): a
     * string, a sum and a cast run with their value, NaN takes the first value of the sort (rate 0 ascending, 1
     * descending) and never reaches the backend.
     */
    @Test
    public void testWithinGroupEvaluatesAConstantPercentage() {
        for (String version : VERSIONS) {
            useVersion(version);
            // b15_pc_range_string, b15_pc_range_string_desc, b15_pc_range_ok_expr
            Assertions.assertEquals(0.5, rate(percentile("select percentile_cont('0.5') within group (order by tc) "
                    + "from tall")), version);
            Assertions.assertEquals(0.75, rate(percentile("select percentile_cont('0.25') within group (order by tc "
                    + "desc) from tall")), version);
            Assertions.assertEquals(0.5, rate(percentile("select percentile_cont(0.2 + 0.3) within group (order by tc) "
                    + "from tall")), version);
            Assertions.assertEquals(0.75, rate(percentile("select percentile_cont(cast(0.25 as double)) within group "
                    + "(order by tc desc) from tall")), version);
            Assertions.assertEquals(0.25, rate(percentile("select percentile_cont(1 / 4) within group (order by tc) "
                    + "from tall")), version);
            // b15_pc_range_nan, b15_pc_range_nan_desc, b15_pc_range_nan_arith
            Assertions.assertEquals(0.0, rate(percentile("select percentile_cont(cast('NaN' as double)) within group "
                    + "(order by tc) from tall")), version);
            Assertions.assertEquals(1.0, rate(percentile("select percentile_cont(cast('NaN' as double)) within group "
                    + "(order by tc desc) from tall")), version);
            Assertions.assertEquals(0.0, rate(percentile("select percentile_cont(cast('Infinity' as double) * 0) within "
                    + "group (order by tc) from tall")), version);
        }
    }

    /** 1.2: the errors of a constant percentage, with Spark's text of the arguments (b15_pc_range_*). */
    @Test
    public void testWithinGroupRejectsAConstantPercentageOutOfRange() {
        for (String version : VERSIONS) {
            useVersion(version);
            String outOfRange = "[DATATYPE_MISMATCH.VALUE_OUT_OF_RANGE] Cannot resolve \"percentile_cont(tc, ";
            String between = "due to data type mismatch: The percentage must be between [0.0, 1.0] (current value = ";
            // b15_pc_range_sum
            analyzeFail("select percentile_cont(0.5 + 0.6) within group (order by tc) from tall",
                    outOfRange + "(0.5 + 0.6))\" " + between + "1.1D).");
            // b15_pc_range_cast
            analyzeFail("select percentile_cont(cast(1.5 as double)) within group (order by tc) from tall",
                    outOfRange + "CAST(1.5 AS DOUBLE))\" " + between + "1.5D).");
            // b15_pc_range_negative
            analyzeFail("select percentile_cont(0 - 0.1) within group (order by tc desc) from tall",
                    outOfRange + "(0 - 0.1))\" " + between + "-0.1D).");
            // b15_pc_range_bad_string: the string without its quotes
            analyzeFail("select percentile_cont('1.5') within group (order by tc) from tall",
                    outOfRange + "1.5)\" " + between + "1.5D).");
            // b15_pc_range_inf: no D after an infinity
            analyzeFail("select percentile_cont(cast('Infinity' as double)) within group (order by tc) from tall",
                    outOfRange + "CAST(Infinity AS DOUBLE))\" " + between + "Infinity).");
            analyzeFail("select percentile_cont(cast('-Infinity' as double)) within group (order by tc) from tall",
                    "(current value = -Infinity).");
            // b15_pc_range_null_expr
            analyzeFail("select percentile_cont(cast(null as double)) within group (order by tc) from tall",
                    "[DATATYPE_MISMATCH.UNEXPECTED_NULL] Cannot resolve \"percentile_cont(tc, CAST(NULL AS DOUBLE))\" due "
                            + "to data type mismatch: The percentage must not be null.");
            // b15_pc_range_column
            analyzeFail("select percentile_cont(tc / 100) within group (order by tc) from tall",
                    "[DATATYPE_MISMATCH.NON_FOLDABLE_INPUT] Cannot resolve \"percentile_cont(tc, (tc / 100))\"");
            analyzeFail("select percentile_cont(tc / 100) within group (order by tc) from tall",
                    "should be a foldable \"DOUBLE\" expression; however, got \"(tc / 100)\".");
        }
    }

    /**
     * 1.2 item 6: a view stores the evaluated rate as a DOUBLE literal with its cast: a string percentage with DESC,
     * NaN with DESC and a constant sum read back as 0.75, 1.0 and 0.5 in both dialects.
     */
    @Test
    public void testEvaluatedPercentageInAView() throws Exception {
        useVersion("3.5");
        String select = "select percentile_cont('0.25') within group (order by tc desc) a, "
                + "percentile_cont(cast('NaN' as double)) within group (order by tc desc) b, "
                + "percentile_cont(0.2 + 0.3) within group (order by tc) c from tall";
        CreateViewStmt view = (CreateViewStmt) SqlParser.parse("create view b15_pc_view as " + select,
                connectContext.getSessionVariable()).get(0);
        Analyzer.analyze(view, connectContext);
        String definition = view.getInlineViewDef();
        double[] expected = {0.75, 1.0, 0.5};
        for (String dialect : new String[] {"spark", "StarRocks"}) {
            connectContext.getSessionVariable().setSqlDialect(dialect);
            StatementBase stored = SqlParser.parseInternal(definition, connectContext.getSessionVariable()).get(0);
            Analyzer.analyze(stored, connectContext);
            List<Expr> outputs = outputs(stored);
            for (int i = 0; i < expected.length; i++) {
                String what = "column " + i + " read back in the " + dialect + " dialect: " + definition;
                Assertions.assertEquals(expected[i], rate(percentileCall(outputs.get(i), what)), what);
            }
        }
    }

    // ---------------------------------------- the function forms ----------------------------------------------
    // ---------------------------------------- the function forms ----------------------------------------------

    @Test
    public void testTheFunctionFormsAreRejected() {
        // p1_pc_function_form, p1_pd_function_form
        useVersion("3.5");
        for (String name : new String[] {"percentile_cont", "percentile_disc"}) {
            analyzeFail("select " + name + "(tc, 0.5) from tall", "[UNRESOLVED_ROUTINE] Cannot resolve function `"
                    + name + "` on search path [`system`.`builtin`, `system`.`session`, `spark_catalog`.`default`].");
        }
        useVersion("4.2");
        for (String name : new String[] {"percentile_cont", "percentile_disc"}) {
            analyzeFail("select " + name + "(tc, 0.5) from tall", "[WRONG_NUM_ARGS.WITHOUT_SUGGESTION] The `" + name
                    + "` requires 1 parameters but the actual number is 2. Please, refer to "
                    + "'https://spark.apache.org/docs/latest/sql-ref-functions.html' for a fix.");
        }
    }

    @Test
    public void testPercentileAndMedianKeepTheNativePercentileCont() {
        for (String version : VERSIONS) {
            useVersion(version);
            // they build the native percentile_cont themselves; the function form check is for the name a user writes
            List<Expr> outputs = outputs(analyzeSuccess("select percentile(tc, 0.9), median(tc) from tall"));
            for (Expr expr : outputs) {
                Assertions.assertTrue(expr instanceof FunctionCallExpr, expr.toString());
                Assertions.assertEquals("percentile_cont", ((FunctionCallExpr) expr).getFunctionName().toLowerCase());
                Assertions.assertNotNull(((FunctionCallExpr) expr).getFn(), expr.toString());
            }
        }
    }

    // --------------------------------------------------- get ---------------------------------------------------

    @Test
    public void testGetWithAStringIndex() {
        // p1_get_string_index: Spark 3.5 requires an INTEGRAL index
        useVersion("3.5");
        analyzeFail("select get(array(10, 20, 30), '1')", "[DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] Cannot resolve \"");
        analyzeFail("select get(array(10, 20, 30), '1')",
                "due to data type mismatch: Parameter 2 requires the \"INTEGRAL\" type, however ");
        analyzeFail("select get(array(10, 20, 30), '1')", "has the type \"STRING\".");
        analyzeFail("select get(array(tc, td), ta) from tall", "Parameter 2 requires the \"INTEGRAL\" type");
        // Spark 4.2 casts it to INT: 20
        // with the cast of the statement's mode: ANSI (the 4.2 default) raises on an invalid string, LEGACY is NULL
        useVersion("4.2");
        try {
            for (boolean ansi : new boolean[] {true, false}) {
                connectContext.getSessionVariable().setSparkAnsiEnabled(ansi);
                String expected = ansi ? "spark_string_to_int_ansi" : "spark_string_to_int";
                for (String sql : new String[] {"select get(array(10, 20, 30), '1')",
                        "select get(array(tc, td), ta) from tall"}) {
                    Expr root = output(sql);
                    List<Expr> elements = collect(root, CollectionElementExpr.class);
                    Assertions.assertEquals(1, elements.size(), sql + ": " + root);
                    Expr index = elements.get(0).getChild(1);
                    Assertions.assertEquals(IntegerType.INT, index.getType(), sql + ": " + index);
                    boolean converted = false;
                    for (Expr call : collect(index, FunctionCallExpr.class)) {
                        converted |= expected.equalsIgnoreCase(((FunctionCallExpr) call).getFunctionName());
                    }
                    Assertions.assertTrue(converted,
                            sql + " (ansi=" + ansi + "): expected " + expected + " in " + ExprToSql.toSql(index));
                }
            }
        } finally {
            connectContext.getSessionVariable().setSparkAnsiEnabledRaw("default");
        }
    }

    @Test
    public void testGetOfAMap() {
        // p1_get_map: 3.5 reports the index first, 4.2 the first argument
        useVersion("3.5");
        analyzeFail("select get(map('a', 1), 'a')", "Parameter 2 requires the \"INTEGRAL\" type");
        // not measured: an integral index on a map in 3.5
        analyzeFail("select get(map(1, 'a'), 1)", "Parameter 1 requires the \"ARRAY\" type");
        useVersion("4.2");
        analyzeFail("select get(map('a', 1), 'a')", "[DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] Cannot resolve \"get(");
        analyzeFail("select get(map('a', 1), 'a')", "The first parameter requires the \"ARRAY\" type, however ");
        analyzeFail("select get(map(1, 'a'), 1)", "The first parameter requires the \"ARRAY\" type");
    }

    @Test
    public void testGetKeepsTheAlignedAccess() {
        for (String version : VERSIONS) {
            useVersion(version);
            // p1_get_basic, p1_get_index_types, p1_get_bigint_index, p1_get_column: integral indexes are unchanged
            for (String sql : new String[] {"select get(array(1, 2, 3), 0)", "select get(array(10, 20, 30), "
                    + "cast(1 as tinyint))", "select get(array(10, 20, 30), 1L)", "select get(array(tb, tc), tc % 3) "
                    + "from tall", "select get(array(1, 2), cast(null as int))"}) {
                Expr root = output(sql);
                List<Expr> elements = collect(root, CollectionElementExpr.class);
                Assertions.assertEquals(1, elements.size(), sql + ": " + root);
                Assertions.assertEquals(CollectionElementExpr.SPARK_ARRAY_ACCESS_NONE,
                        ((CollectionElementExpr) elements.get(0)).getSparkArrayAccess(), sql);
                Assertions.assertTrue(collect(elements.get(0).getChild(1), FunctionCallExpr.class).stream()
                        .noneMatch(c -> "spark_string_to_int".equalsIgnoreCase(((FunctionCallExpr) c).getFunctionName())),
                        sql);
            }
            // a subscript of a map is not get()
            output("select map('a', 1)['a']");
        }
    }

    // --------------------------------------------------- now ---------------------------------------------------

    @Test
    public void testNowTakesNoArgument() {
        for (String version : VERSIONS) {
            useVersion(version);
            // p1_now_args, p1_now_args_others, p1_localtimestamp_args
            for (String name : new String[] {"now", "current_timestamp", "localtimestamp"}) {
                analyzeFail("select " + name + "(1)", "[WRONG_NUM_ARGS.WITHOUT_SUGGESTION] The `" + name + "` requires "
                        + "0 parameters but the actual number is 1. Please, refer to "
                        + "'https://spark.apache.org/docs/latest/sql-ref-functions.html' for a fix.");
                // the form without an argument is the microsecond clock, as before
                Expr now = output("select " + name + "()");
                Assertions.assertTrue(now instanceof FunctionCallExpr, name + ": " + now);
                Expr precision = ((FunctionCallExpr) now).getChild(0);
                Assertions.assertTrue(precision instanceof IntLiteral && ((IntLiteral) precision).getLongValue() == 6,
                        name + ": " + now);
            }
        }
    }

    // ------------------------------------------- the default dialect -------------------------------------------

    @Test
    public void testTheDefaultDialectKeepsItsFunctions() {
        connectContext.getSessionVariable().setSqlDialect("starrocks");
        Expr percentile = output("select percentile_cont(tc, 0.5) from tall");
        Assertions.assertTrue(percentile instanceof FunctionCallExpr, percentile.toString());
        Assertions.assertEquals(FloatType.DOUBLE, percentile.getType());
        Expr now = output("select now(1)");
        Assertions.assertTrue(now instanceof FunctionCallExpr, now.toString());
        Assertions.assertEquals(1, now.getChildren().size(), now.toString());
        // the 1-based StarRocks subscript
        Expr element = output("select [10, 20, 30][1]");
        Assertions.assertTrue(element instanceof CollectionElementExpr, element.toString());
        Assertions.assertTrue(element.getType().isIntegerType() || element.getType().isSmallint()
                || element.getType().isTinyint(), element.getType().toString());
    }
}
