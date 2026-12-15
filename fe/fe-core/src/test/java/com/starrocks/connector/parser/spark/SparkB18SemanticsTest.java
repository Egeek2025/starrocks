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
import com.starrocks.sql.ast.expression.AnalyticExpr;
import com.starrocks.sql.ast.expression.BetweenPredicate;
import com.starrocks.sql.ast.expression.BinaryPredicate;
import com.starrocks.sql.ast.expression.BinaryType;
import com.starrocks.sql.ast.expression.BoolLiteral;
import com.starrocks.sql.ast.expression.CaseExpr;
import com.starrocks.sql.ast.expression.CastExpr;
import com.starrocks.sql.ast.expression.CompoundPredicate;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.ExprToSql;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.InPredicate;
import com.starrocks.sql.ast.expression.NullLiteral;
import com.starrocks.sql.ast.expression.SlotRef;
import com.starrocks.sql.parser.SqlParser;
import com.starrocks.type.BooleanType;
import com.starrocks.type.FloatType;
import com.starrocks.type.IntegerType;
import com.starrocks.type.ScalarType;
import com.starrocks.type.Type;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Phase 2 batch 18 (handbook/plans/active/2026-11-12-spark42-alignment/drafts-p2/batch18-semantics-types.md,
 * audit-b18.md): the computation semantics and result types of the Spark dialect. The expected values are the measured
 * Spark 3.5.2 and 4.2.0 outputs of tools/spark-compat/diff/probes/b18_semantics.sql (research/evidence-b18); the values
 * themselves are checked by the backend tests and test/sql test_spark_b18_semantics, here the analysis.
 * tall: ta varchar, tb smallint, tc int, td bigint, te float, tf double, th datetime, ti date, tj decimal(9, 3).
 */
public class SparkB18SemanticsTest extends SparkTestBase {
    private static final String[] VERSIONS = {"3.5", "4.2"};

    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
    }

    @AfterEach
    public void resetSession() {
        connectContext.getSessionVariable().setSqlDialect("spark");
        connectContext.getSessionVariable().setSparkVersion("3.5");
        connectContext.getSessionVariable().setSparkAnsiEnabledRaw("default");
    }

    private static void use(String version, boolean ansi) {
        connectContext.getSessionVariable().setSqlDialect("spark");
        connectContext.getSessionVariable().setSparkVersion(version);
        connectContext.getSessionVariable().setSparkAnsiEnabledRaw(ansi ? "true" : "false");
    }

    private static List<Expr> outputs(StatementBase statement) {
        return ((SelectRelation) ((QueryStatement) statement).getQueryRelation()).getOutputExpression();
    }

    private static Expr output(String sql) {
        return outputs(analyzeSuccess(sql)).get(0);
    }

    private static <T extends Expr> List<T> nodes(Expr root, Class<T> type) {
        List<Expr> found = new ArrayList<>();
        root.collectAll((Expr e) -> type.isInstance(e), found);
        List<T> result = new ArrayList<>();
        found.forEach(e -> result.add(type.cast(e)));
        return result;
    }

    private static List<FunctionCallExpr> calls(Expr root, String name) {
        List<FunctionCallExpr> result = new ArrayList<>();
        for (FunctionCallExpr call : nodes(root, FunctionCallExpr.class)) {
            if (name.equals(call.getFunctionName().toLowerCase(Locale.ROOT))) {
                result.add(call);
            }
        }
        return result;
    }

    /** The NaN tests {@code x != x} of the expression: a NE predicate whose two operands print the same. */
    private static int nanTests(Expr root) {
        int count = 0;
        for (BinaryPredicate predicate : nodes(root, BinaryPredicate.class)) {
            if (predicate.getOp() == BinaryType.NE
                    && ExprToSql.toSql(predicate.getChild(0)).equals(ExprToSql.toSql(predicate.getChild(1)))) {
                count++;
            }
        }
        return count;
    }

    /** The x = x tests (x is not NaN): the != rewrite is x != y AND (x = x OR y = y). */
    private static int notNanTests(Expr root) {
        int count = 0;
        for (BinaryPredicate predicate : nodes(root, BinaryPredicate.class)) {
            if (predicate.getOp() == BinaryType.EQ
                    && ExprToSql.toSql(predicate.getChild(0)).equals(ExprToSql.toSql(predicate.getChild(1)))) {
                count++;
            }
        }
        return count;
    }

    private static String sql(Expr expr) {
        return ExprToSql.toSql(expr);
    }

    // ---------------------------------------------------------------------------------------------- 1.1 M1 NaN

    /**
     * b18_nan_cmp_*: NaN equals NaN and is greater than every other value. A comparison of two values becomes the OR of
     * the native comparison with the NaN tests; a constant other than NaN keeps the native predicate (for x > k as a
     * documented difference, so the storage layer still evaluates it); a constant NaN is the NaN test of the other
     * side; two constants fold; a nondeterministic operand is not repeated.
     */
    @Test
    public void testComparisonsOfNaN() {
        for (String version : VERSIONS) {
            for (boolean ansi : new boolean[] {false, true}) {
                use(version, ansi);
                String what = version + (ansi ? " ansi" : "");
                for (String op : new String[] {"=", "<=>", "!=", "<", "<=", ">", ">="}) {
                    Expr expr = output("select tf " + op + " te from tall");
                    Assertions.assertTrue(expr instanceof CompoundPredicate, what + " tf " + op + " te: " + sql(expr));
                    Assertions.assertTrue(nanTests(expr) + notNanTests(expr) >= 1, what + " " + op + ": " + sql(expr));
                    Assertions.assertEquals(BooleanType.BOOLEAN, expr.getType());
                }
                // a constant other than NaN: the native predicate, pushed down as before
                for (String op : new String[] {"=", "!=", "<", "<=", ">", ">=", "<=>"}) {
                    Expr expr = output("select tf " + op + " 1.5D from tall");
                    Assertions.assertTrue(expr instanceof BinaryPredicate, what + " tf " + op + " 1.5D: " + sql(expr));
                }
                // a constant NaN: x = NaN is x != x, x < NaN is x = x
                Expr equal = output("select tf = cast('NaN' as double) from tall");
                Assertions.assertEquals(1, nanTests(equal), sql(equal));
                Assertions.assertTrue(nodes(equal, SlotRef.class).size() == 2, sql(equal));
                Expr below = output("select tf < cast('NaN' as double) from tall");
                Assertions.assertTrue(below instanceof BinaryPredicate
                        && ((BinaryPredicate) below).getOp() == BinaryType.EQ, sql(below));
                // two constants fold to the Spark result
                Expr folded = output("select cast('NaN' as double) = cast('NaN' as double)");
                Assertions.assertTrue(folded instanceof BoolLiteral && ((BoolLiteral) folded).getValue(), sql(folded));
                Expr greater = output("select cast('NaN' as double) > 1.0D");
                Assertions.assertTrue(greater instanceof BoolLiteral && ((BoolLiteral) greater).getValue(),
                        sql(greater));
                Expr unequal = output("select cast('NaN' as double) != cast('NaN' as double)");
                Assertions.assertTrue(unequal instanceof BoolLiteral && !((BoolLiteral) unequal).getValue(),
                        sql(unequal));
                // a nondeterministic operand is not evaluated twice
                Assertions.assertTrue(output("select rand() = tf from tall") instanceof BinaryPredicate);
                // other types keep the native comparison
                Assertions.assertTrue(output("select tc = td from tall") instanceof BinaryPredicate);
            }
        }
    }

    /**
     * An equality of two relations is a join key: it stays an equality of one expression per side, so the join stays a
     * hash join (batch 21 compares spark_float_key of the two sides, SparkB21FloatKeysTest); a comparison inside one
     * relation follows Spark.
     */
    @Test
    public void testAJoinKeyStaysNative() throws Exception {
        use("3.5", false);
        String join = getFragmentPlan("select a.tc from tall a join tall b on a.tf = b.tf");
        Assertions.assertTrue(join.contains("equal join conjunct"), join);
        Assertions.assertFalse(join.contains("NESTLOOP"), join);
        String implicit = getFragmentPlan("select a.tc from tall a, tall b where a.tf = b.tf");
        Assertions.assertTrue(implicit.contains("equal join conjunct"), implicit);
        String filter = getFragmentPlan("select tc from tall where tf = te");
        Assertions.assertTrue(filter.contains(" OR "), filter);
    }

    /** b18_nan_in, b18_nan_between, b18_nan_case_simple: IN, BETWEEN and the simple CASE compare like EqualTo. */
    @Test
    public void testInBetweenAndSimpleCaseOfNaN() {
        for (String version : VERSIONS) {
            use(version, false);
            Expr in = output("select tf in (cast('NaN' as double), 1.0D) from tall");
            Assertions.assertTrue(in instanceof CompoundPredicate, sql(in));
            Assertions.assertEquals(1, nodes(in, InPredicate.class).size(), sql(in));
            Assertions.assertEquals(1, nanTests(in), sql(in));
            Expr notIn = output("select tf not in (cast('NaN' as double)) from tall");
            Assertions.assertTrue(notIn instanceof CompoundPredicate
                    && ((CompoundPredicate) notIn).getOp() == CompoundPredicate.Operator.NOT, sql(notIn));
            Expr columnItem = output("select tf in (te, 1.0D) from tall");
            Assertions.assertTrue(nanTests(columnItem) >= 1, sql(columnItem));
            Assertions.assertTrue(output("select tf in (1.0D, 2.0D) from tall") instanceof InPredicate);

            Expr between = output("select tf between 0.0D and cast('NaN' as double) from tall");
            Assertions.assertTrue(between instanceof CompoundPredicate, sql(between));
            Assertions.assertTrue(output("select tf between 0.0D and 1.0D from tall") instanceof BetweenPredicate);

            Expr simple = output("select case tf when cast('NaN' as double) then 'n' else 'o' end from tall");
            Assertions.assertTrue(simple instanceof CaseExpr && !((CaseExpr) simple).hasCaseExpr(), sql(simple));
            Assertions.assertEquals(1, nanTests(simple), sql(simple));
            Expr plain = output("select case tf when 1.0D then 'n' else 'o' end from tall");
            Assertions.assertTrue(plain instanceof CaseExpr && ((CaseExpr) plain).hasCaseExpr(), sql(plain));
        }
    }

    /** b18_nan_nullif, b16_mget_nan_col (audit-b16.md 7.1(b)): nullif and map(...)[k] find a NaN. */
    @Test
    public void testNullifAndMapLookupOfNaN() {
        for (String version : VERSIONS) {
            use(version, false);
            Expr nullif = output("select nullif(tf, cast('NaN' as double)) from tall");
            Assertions.assertEquals(1, nanTests(nullif), sql(nullif));
            Expr lookup = output("select map(tf, 'a', cast('NaN' as double), 'b')[cast('NaN' as double)] from tall");
            Assertions.assertTrue(lookup instanceof CaseExpr, sql(lookup));
            Assertions.assertEquals(1, nanTests(lookup), sql(lookup));
            Assertions.assertFalse(nodes(lookup, BoolLiteral.class).isEmpty(), sql(lookup));
        }
    }

    /** b18_gl_*: greatest/least of FLOAT/DOUBLE run spark_greatest/spark_least (NaN greatest, a tie keeps the first). */
    @Test
    public void testGreatestLeastOfFloatingValues() throws Exception {
        for (String version : VERSIONS) {
            for (boolean ansi : new boolean[] {false, true}) {
                use(version, ansi);
                Expr greatest = output("select greatest(tf, 0.0D, te) from tall");
                Assertions.assertEquals(1, calls(greatest, "spark_greatest").size(), sql(greatest));
                Assertions.assertTrue(calls(greatest, "array_max").isEmpty(), sql(greatest));
                Assertions.assertEquals(FloatType.DOUBLE, greatest.getType());
                Expr least = output("select least(te, cast(0 as float)) from tall");
                Assertions.assertEquals(1, calls(least, "spark_least").size(), sql(least));
                Assertions.assertEquals(FloatType.FLOAT, least.getType());
                // a constant NULL argument is skipped, not folded to NULL by the planner (me_dbl_null_greatest_const)
                assertPlanContains("select greatest(cast(null as double), 0.0D), least(cast(null as float), 1.5F)",
                        "spark_greatest(", "spark_least(");
                // integral and DECIMAL arguments keep array_max/array_min
                Assertions.assertEquals(1, calls(output("select greatest(tc, td) from tall"), "array_max").size());
                Assertions.assertEquals(1, calls(output("select least(tj, tc) from tall"), "array_min").size());
            }
        }
    }

    // ---------------------------------------------------------------------------------------------- 1.1 M4

    /** b18_rej_bool_*: a BOOLEAN operand of + - * / % div is a Spark data type mismatch. */
    @Test
    public void testBooleanArithmeticIsRejected() {
        for (String version : VERSIONS) {
            for (boolean ansi : new boolean[] {false, true}) {
                use(version, ansi);
                analyzeFail("select (tc > 0) + 1 from tall", "[DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES]");
                analyzeFail("select (tc > 0) + 1 from tall", "(\"BOOLEAN\" and \"INT\")");
                analyzeFail("select 1 - (tc > 0) from tall", "(\"INT\" and \"BOOLEAN\")");
                analyzeFail("select (tc > 0) * 1.5D from tall", "(\"BOOLEAN\" and \"DOUBLE\")");
                analyzeFail("select (tc > 0) / 2 from tall", "[DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES]");
                analyzeFail("select (tc > 0) % 2 from tall", "[DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES]");
                analyzeFail("select (tc > 0) div 2 from tall", "(\"BOOLEAN\" and \"BIGINT\")");
                analyzeFail("select (tc > 0) + null from tall", "(\"BOOLEAN\" and \"VOID\")");
                analyzeFail("select try_add(tc > 0, 1) from tall", "[DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES]");
                analyzeFail("select true + true", "[DATATYPE_MISMATCH.BINARY_OP_WRONG_TYPE]");
                analyzeFail("select true / true", "(\"DOUBLE\" or \"DECIMAL\"), not \"BOOLEAN\"");
                analyzeFail("select true % false", "the input type \"NUMERIC\", not \"BOOLEAN\"");
                analyzeFail("select (tc > 0) + '1' from tall", ansi ? "[DATATYPE_MISMATCH.BINARY_OP_WRONG_TYPE]"
                        : "(\"BOOLEAN\" and \"DOUBLE\")");
            }
        }
    }

    /** b18_rej_bool_neg, b18_rej_abs_*, b18_rej_bool_negative/positive: the unary numeric operators and functions. */
    @Test
    public void testUnaryOperandTypesAreChecked() {
        for (String version : VERSIONS) {
            use(version, false);
            String label = "4.2".equals(version) ? "The first parameter requires" : "Parameter 1 requires";
            analyzeFail("select -(tc > 0) from tall", "[DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE]");
            analyzeFail("select -true", label);
            analyzeFail("select abs(ti) from tall", "has the type \"DATE\"");
            analyzeFail("select abs(th) from tall", "has the type \"TIMESTAMP\"");
            analyzeFail("select abs(tc > 0) from tall", "has the type \"BOOLEAN\"");
            analyzeFail("select abs(date'2026-01-01')", "[DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE]");
            analyzeFail("select negative(tc > 0) from tall", "negative(");
            analyzeFail("select positive(ti) from tall", "[DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE]");
            // the numeric and string operands pass
            analyzeSuccess("select abs(ta), abs(tf), abs(tc), negative(tf), positive(tc), -ta from tall");
        }
    }

    // ---------------------------------------------------------------------------------------------- 1.1 M5

    /** b18_cast_*, b18_try_cast_*: CAST of a DATE or a TIMESTAMP to a number or a BOOLEAN. */
    @Test
    public void testDateAndTimestampCasts() {
        for (String version : VERSIONS) {
            use(version, false);
            for (String target : new String[] {"double", "float", "decimal(10, 2)", "boolean"}) {
                Expr date = output("select cast(ti as " + target + ") from tall");
                Assertions.assertTrue(date instanceof CastExpr && date.getChild(0) instanceof NullLiteral,
                        version + " date as " + target + ": " + sql(date));
            }
            Expr seconds = output("select cast(th as double) from tall");
            Assertions.assertEquals(FloatType.DOUBLE, seconds.getType());
            Assertions.assertEquals(1, calls(seconds, "spark_timestamp_to_micros").size(), sql(seconds));
            Expr narrow = output("select cast(th as float) from tall");
            Assertions.assertEquals(FloatType.FLOAT, narrow.getType());
            Assertions.assertEquals(1, calls(narrow, "spark_timestamp_to_micros").size(), sql(narrow));
            Expr decimal = output("select cast(th as decimal(20, 6)) from tall");
            FunctionCallExpr cast = calls(decimal, "spark_cast_decimal").get(0);
            // 3.5 converts the DOUBLE seconds, 4.2 the exact microseconds (b18_cast_ts_dec_col)
            Type argument = cast.getChild(0).getType();
            Assertions.assertTrue("4.2".equals(version) ? argument.isDecimalV3() : argument.isDouble(),
                    version + ": " + sql(decimal));
            Expr bool = output("select cast(th as boolean) from tall");
            Assertions.assertTrue(bool instanceof BinaryPredicate, sql(bool));
            Expr tryCast = output("select try_cast(th as double) from tall");
            Assertions.assertEquals(1, calls(tryCast, "spark_timestamp_to_micros").size(), sql(tryCast));
            Expr tryInt = output("select try_cast(th as int) from tall");
            Assertions.assertEquals(1, calls(tryInt, "spark_timestamp_to_int").size(), sql(tryInt));
            analyzeFail("select try_cast(ti as double) from tall", "[DATATYPE_MISMATCH.CAST_WITH_FUNC_SUGGESTION]");
            analyzeFail("select try_cast(ti as int) from tall", "`UNIX_DATE`");

            use(version, true);
            analyzeFail("select cast(ti as double) from tall", "[DATATYPE_MISMATCH.CAST_WITH_FUNC_SUGGESTION]");
            analyzeFail("select cast(ti as int) from tall", "cannot cast \"DATE\" to \"INT\"");
            analyzeFail("select cast(ti as boolean) from tall", "[DATATYPE_MISMATCH.CAST_WITH_CONF_SUGGESTION]");
            analyzeFail("select cast(th as boolean) from tall", "[DATATYPE_MISMATCH.CAST_WITH_CONF_SUGGESTION]");
            Assertions.assertEquals(1, calls(output("select cast(th as double) from tall"),
                    "spark_timestamp_to_micros").size());
        }
    }

    /** b18_cast_dbl_float: CAST(DOUBLE AS FLOAT) of a column is Java's narrowing (Infinity, not NULL). */
    @Test
    public void testDoubleToFloatCast() {
        for (String version : VERSIONS) {
            for (boolean ansi : new boolean[] {false, true}) {
                use(version, ansi);
                Expr cast = output("select cast(tf as float) from tall");
                Assertions.assertEquals(1, calls(cast, "spark_double_to_float").size(), sql(cast));
                Assertions.assertEquals(FloatType.FLOAT, cast.getType());
                Assertions.assertTrue(calls(output("select cast(1.5D as float)"), "spark_double_to_float").isEmpty());
            }
        }
    }

    /**
     * Two timestamp literals a microsecond apart are two columns (b18_cast_ts_bool): the native DateLiteral comparison
     * through a DOUBLE made them equal, and the plan reused the column of one for both (audit-b18.md 11.1).
     */
    @Test
    public void testTimestampLiteralsAMicrosecondApartStayApart() throws Exception {
        use("3.5", false);
        String plan = getFragmentPlan("select cast(timestamp'1970-01-01 08:00:00' as boolean), "
                + "cast(timestamp'1970-01-01 08:00:00.000001' as boolean) from tall");
        Assertions.assertTrue(plan.contains("('1970-01-01 08:00:00')"), plan);
        Assertions.assertTrue(plan.contains("('1970-01-01 08:00:00.000001')"), plan);
        List<Expr> items = outputs(analyzeSuccess("select timestamp'1970-01-01 08:00:00', "
                + "timestamp'1970-01-01 08:00:00.000001'"));
        Assertions.assertNotEquals(items.get(0), items.get(1));
    }

    // ---------------------------------------------------------------------------------------------- 1.1 S5

    /** b18_neg_str_*: -s of a string column is the DOUBLE negation, which keeps the sign of a zero. */
    @Test
    public void testUnaryMinusOfAStringKeepsTheSign() {
        for (String version : VERSIONS) {
            for (boolean ansi : new boolean[] {false, true}) {
                use(version, ansi);
                Expr negated = output("select -ta from tall");
                Assertions.assertEquals(FloatType.DOUBLE, negated.getType());
                Assertions.assertEquals(1, calls(negated, "negative").size(), sql(negated));
                Assertions.assertTrue(calls(output("select -('0')"), "negative").isEmpty());
            }
        }
    }

    // ---------------------------------------------------------------------------------------------- 1.2 M3/S1

    /** b18_fl_*: the arithmetic of a FLOAT keeps FLOAT (with an integral operand without ANSI only). */
    @Test
    public void testFloatArithmeticKeepsFloat() {
        for (String version : VERSIONS) {
            use(version, false);
            for (String sql : new String[] {"te + 1", "te - tc", "te * te", "1 + te", "te * td", "te + null",
                    "-te", "try_add(te, 1)", "te % 2", "pmod(te, 2)", "cast(1.1 as float) + cast(2.2 as float)"}) {
                Expr expr = output("select " + sql + " from tall");
                Assertions.assertEquals(FloatType.FLOAT, expr.getType(), version + " " + sql + ": " + sql(expr));
                if (!sql.contains("%") && !sql.contains("pmod")) {
                    Assertions.assertEquals(1, calls(expr, "spark_double_to_float").size(), sql + ": " + sql(expr));
                }
            }
            for (String sql : new String[] {"te + tf", "te + 1.5", "te + '1'", "te / 2"}) {
                Assertions.assertEquals(FloatType.DOUBLE, output("select " + sql + " from tall").getType(), sql);
            }
            use(version, true);
            for (String sql : new String[] {"te + 1", "te * td", "te % 2", "pmod(te, 2)"}) {
                Assertions.assertEquals(FloatType.DOUBLE, output("select " + sql + " from tall").getType(),
                        version + " ansi " + sql);
            }
            for (String sql : new String[] {"te + te", "-te", "te % te"}) {
                Assertions.assertEquals(FloatType.FLOAT, output("select " + sql + " from tall").getType(),
                        version + " ansi " + sql);
            }
        }
    }

    // ---------------------------------------------------------------------------------------------- 1.2 S2

    /** b18_bi_zero: CAST('0' AS BIGINT) is a BIGINT expression, so the arithmetic on it is BIGINT. */
    @Test
    public void testFoldedStringCastKeepsItsIntegralType() {
        for (String version : VERSIONS) {
            use(version, false);
            Assertions.assertEquals(IntegerType.BIGINT, output("select cast('0' as bigint) + 1").getType());
            Assertions.assertEquals(IntegerType.BIGINT, output("select cast('5' as bigint) * 2").getType());
            Assertions.assertEquals(IntegerType.BIGINT, output("select -cast('0' as bigint)").getType());
            Assertions.assertEquals(IntegerType.SMALLINT,
                    output("select cast('0' as smallint) + cast('0' as smallint)").getType());
            Assertions.assertEquals(IntegerType.INT, output("select cast('0' as tinyint) + 1").getType());
        }
    }

    // ---------------------------------------------------------------------------------------------- 1.2 S7-S10

    /** b18_parts_types, b18_extract_types, b18_win_types, b18_grouping_types, b18_size_types. */
    @Test
    public void testResultTypes() {
        for (String version : VERSIONS) {
            for (boolean ansi : new boolean[] {false, true}) {
                use(version, ansi);
                String what = version + (ansi ? " ansi " : " ");
                for (String part : new String[] {"year(th)", "month(th)", "day(th)", "dayofmonth(ti)", "hour(th)",
                        "minute(th)", "second(th)", "extract(year from th)", "extract(hour from th)",
                        "date_part('month', ti)"}) {
                    Expr expr = output("select " + part + " from tall");
                    Assertions.assertEquals(IntegerType.INT, expr.getType(), what + part + ": " + sql(expr));
                    Assertions.assertTrue(expr instanceof CastExpr, what + part + ": " + sql(expr));
                }
                // already INT natively: no cast
                Expr dow = output("select dayofweek(th) from tall");
                Assertions.assertEquals(IntegerType.INT, dow.getType());
                Assertions.assertFalse(dow instanceof CastExpr, sql(dow));
                for (String window : new String[] {"row_number()", "rank()", "dense_rank()", "ntile(2)"}) {
                    Expr expr = output("select " + window + " over (order by tc) from tall");
                    Assertions.assertEquals(IntegerType.INT, expr.getType(), what + window);
                    Assertions.assertTrue(expr instanceof CastExpr && expr.getChild(0) instanceof AnalyticExpr,
                            what + window + ": " + sql(expr));
                }
                Assertions.assertEquals(IntegerType.BIGINT, output("select count(*) over () from tall").getType());
                List<Expr> grouping = outputs(analyzeSuccess(
                        "select tc, grouping(tc), grouping_id() from tall group by rollup(tc)"));
                Assertions.assertEquals(IntegerType.TINYINT, grouping.get(1).getType(), sql(grouping.get(1)));
                Assertions.assertEquals(IntegerType.BIGINT, grouping.get(2).getType(), sql(grouping.get(2)));
                if (!ansi) {
                    Assertions.assertEquals(IntegerType.INT, output("select size(null)").getType());
                    Assertions.assertEquals(IntegerType.INT, output("select cardinality(null)").getType());
                }
            }
        }
    }

    /**
     * The INT ranking column keeps the partition TopN of {@code rn <= N}: PushDownPredicateRankingWindowRule sees through
     * CAST(rn AS INT) (without it the per-partition top N query would sort and rank every row).
     */
    @Test
    public void testIntRankingColumnKeepsThePartitionTopN() throws Exception {
        for (String version : VERSIONS) {
            use(version, false);
            String plan = getFragmentPlan("select * from (select tc, td, row_number() over (partition by tc order by td) rn "
                    + "from tall) t where rn <= 3");
            Assertions.assertTrue(plan.contains("partition limit: 3"), plan);
            String rank = getFragmentPlan("select * from (select tc, rank() over (partition by tc order by td) r "
                    + "from tall) t where r <= 1");
            Assertions.assertTrue(rank.contains("partition limit: 1"), rank);
        }
    }

    /** b18_extract_second_frac: EXTRACT(SECOND ...) and date_part('second', ...) are DECIMAL(8, 6). */
    @Test
    public void testExtractSecondHasTheFraction() {
        for (String version : VERSIONS) {
            use(version, false);
            for (String sql : new String[] {"extract(second from th)", "date_part('second', th)",
                    "date_part('SEC', th)", "extract(second from ti)"}) {
                Expr expr = output("select " + sql + " from tall");
                Type type = expr.getType();
                Assertions.assertTrue(type.isDecimalV3(), sql + ": " + type);
                Assertions.assertEquals(8, ((ScalarType) type).getScalarPrecision(), sql);
                Assertions.assertEquals(6, ((ScalarType) type).getScalarScale(), sql);
                Assertions.assertEquals(1, calls(expr, "spark_timestamp_to_micros").size(), sql + ": " + sql(expr));
            }
            Assertions.assertEquals(IntegerType.INT, output("select second(th) from tall").getType());
        }
    }

    // ---------------------------------------------------------------------------------------------- views

    /** A view stores the native replacement: it reads back with the Spark types in every session. */
    @Test
    public void testViewsKeepTheSemantics() throws Exception {
        for (String version : VERSIONS) {
            use(version, false);
            String select = "select tf = te a, year(th) b, te + 1 c, cast(th as double) d, greatest(tf, 0.0D) e, "
                    + "row_number() over (order by tc) f, extract(second from th) g, cast(ti as double) h from tall";
            List<Expr> direct = outputs(analyzeSuccess(select));
            String definition = viewDefinition("create view b18_view as " + select);
            Assertions.assertTrue(definition.contains("spark_double_to_float("), definition);
            Assertions.assertTrue(definition.contains("spark_greatest("), definition);
            Assertions.assertTrue(definition.contains("spark_timestamp_to_micros("), definition);
            for (String reader : new String[] {"3.5", "4.2", "StarRocks"}) {
                List<Expr> read = readBack(definition, reader);
                Assertions.assertEquals(direct.size(), read.size(), definition);
                for (int i = 0; i < direct.size(); i++) {
                    Assertions.assertEquals(direct.get(i).getType(), read.get(i).getType(),
                            "column " + i + " created in " + version + ", read in " + reader + ": " + definition);
                }
            }
        }
    }

    /** The default dialect keeps its own semantics: no rewrite reaches a StarRocks statement. */
    @Test
    public void testTheDefaultDialectIsUnchanged() {
        connectContext.getSessionVariable().setSqlDialect("starrocks");
        Assertions.assertTrue(output("select tf = te from tall") instanceof BinaryPredicate);
        Assertions.assertEquals(FloatType.DOUBLE, output("select te + 1 from tall").getType());
        Assertions.assertTrue(calls(output("select greatest(tf, 0.0) from tall"), "spark_greatest").isEmpty());
        Assertions.assertFalse(output("select year(th) from tall") instanceof CastExpr);
        Assertions.assertTrue(calls(output("select cast(th as double) from tall"),
                "spark_timestamp_to_micros").isEmpty());
        analyzeSuccess("select abs(ti), (tc > 0) + 1 from tall");
    }

    private static String viewDefinition(String createView) throws Exception {
        CreateViewStmt view = (CreateViewStmt) SqlParser.parse(createView, connectContext.getSessionVariable()).get(0);
        Analyzer.analyze(view, connectContext);
        return view.getInlineViewDef();
    }

    private static List<Expr> readBack(String definition, String reader) {
        if (reader.equals("StarRocks")) {
            connectContext.getSessionVariable().setSqlDialect("StarRocks");
        } else {
            use(reader, false);
        }
        StatementBase stored = SqlParser.parseInternal(definition, connectContext.getSessionVariable()).get(0);
        Analyzer.analyze(stored, connectContext);
        return outputs(stored);
    }
}
