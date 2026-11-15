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

import com.google.common.collect.Lists;
import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.ast.expression.CaseExpr;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.ExprToSql;
import com.starrocks.sql.ast.expression.InPredicate;
import com.starrocks.sql.optimizer.operator.scalar.CallOperator;
import com.starrocks.sql.optimizer.operator.scalar.ConstantOperator;
import com.starrocks.sql.optimizer.operator.scalar.ScalarOperator;
import com.starrocks.type.BooleanType;
import com.starrocks.type.DateType;
import com.starrocks.type.FloatType;
import com.starrocks.type.IntegerType;
import com.starrocks.type.Type;
import com.starrocks.type.TypeFactory;
import com.starrocks.type.VarcharType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Review round 1 of phase 2 batch 3, R2 and R3: a Spark string conversion of a constant folds into a literal in
 * the plan ({@link SparkConstantFolding}), so a filter on a partition column still prunes, and a list of valid
 * constants does not take the lazy IN rewrite.
 *
 * <p>The values are the backend's ({@code spark_string_to_*} in be/src/exprs/spark_string_functions.cpp), which
 * follow Spark; the date, timestamp and floating point forms were measured on Spark 3.5.2 and 4.2.0 (see the
 * backend tests {@code SparkAnsiStringCastTest}).
 */
public class SparkConstantFoldingTest extends SparkTestBase {

    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
        starRocksAssert.withTable("CREATE TABLE `tfold` (\n  `dt` date NOT NULL,\n  `ts` datetime NULL,\n"
                + "  `k` int NULL,\n  `d` decimal(10, 2) NULL,\n  `f` double NULL\n)"
                + " ENGINE=OLAP\nDUPLICATE KEY(`dt`)\nPARTITION BY RANGE(`dt`)\n"
                + "(PARTITION p1 VALUES [(\"2025-01-01\"), (\"2026-01-01\")), "
                + "PARTITION p2 VALUES [(\"2026-01-01\"), (\"2027-01-01\")), "
                + "PARTITION p3 VALUES [(\"2027-01-01\"), (\"2028-01-01\")))\n"
                + "DISTRIBUTED BY HASH(`dt`) BUCKETS 1\nPROPERTIES (\"replication_num\" = \"1\");");
    }

    @AfterEach
    public void restoreAnsi() {
        connectContext.getSessionVariable().setSparkAnsiEnabled(false);
    }

    private static String plan(String sql, boolean ansi) throws Exception {
        connectContext.getSessionVariable().setSparkAnsiEnabled(ansi);
        return getFragmentPlan(sql);
    }

    // ------------------------------------------------ the plan: R2 ----------------------------------------------

    /**
     * The filters of R2 on a date partition column. Before the fix the plan kept
     * {@code spark_string_to_date('2026-06-01', mode)} (or {@code spark_string_to_timestamp}) in the predicate in
     * both modes, the scan read {@code partitions=3/3}, and both assertions fail.
     */
    @Test
    public void testStringConstantOnAPartitionColumnFoldsAndPrunes() throws Exception {
        String[] filters = {
                "dt = to_date('2026-06-01')",
                "dt = cast('2026-06-01' as date)",
                "dt >= cast('2026-06-01' as date) and dt < cast('2026-07-01' as date)",
        };
        for (boolean ansi : new boolean[] {false, true}) {
            for (String filter : filters) {
                String sql = "select * from tfold where " + filter;
                String plan = plan(sql, ansi);
                Assertions.assertFalse(plan.contains("spark_string_to_"),
                        sql + " (ansi=" + ansi + ") keeps the conversion call:\n" + plan);
                Assertions.assertTrue(plan.contains("'2026-06-01'"),
                        sql + " (ansi=" + ansi + ") has no date literal:\n" + plan);
                Assertions.assertTrue(plan.contains("partitions=1/3"),
                        sql + " (ansi=" + ansi + ") is not pruned to one partition:\n" + plan);
            }
        }
    }

    /**
     * The implicit conversion of a comparison ({@code dt = '2026-06-01'}, {@code ts = '...'}, {@code k = '7'},
     * {@code d = '1.5'}, {@code f = '2.5'}): whatever side Spark's coercion converts, no conversion call of the
     * constant is left in the plan. Before the fix every one of these plans had a {@code spark_string_to_} call
     * (the ANSI integer form is {@code spark_string_to_bigint_ansi('7')}).
     */
    @Test
    public void testImplicitStringConstantConversionLeavesNoCallInThePlan() throws Exception {
        String[] filters = {
                "dt = '2026-06-01'",
                "dt = '2026-06-01 00:00:00'",
                "ts = '2026-06-01 10:11:12'",
                "ts >= '2026-06-01'",
                "k = '7'",
                "d = '1.5'",
                "f = '2.5'",
        };
        for (boolean ansi : new boolean[] {false, true}) {
            for (String filter : filters) {
                String sql = "select * from tfold where " + filter;
                String plan = plan(sql, ansi);
                Assertions.assertFalse(plan.contains("spark_string_to_"),
                        sql + " (ansi=" + ansi + ") keeps the conversion call:\n" + plan);
            }
        }
    }

    /**
     * An invalid constant: LEGACY folds it to NULL (Spark's non ANSI cast is NULL), ANSI keeps the call, so that
     * the backend raises CAST_INVALID_INPUT when, and only when, the conversion is evaluated.
     */
    @Test
    public void testInvalidStringConstantFoldsToNullInLegacyAndStaysACallInAnsi() throws Exception {
        String sql = "select * from tfold where dt = cast('2026-13-01' as date)";
        String legacy = plan(sql, false);
        Assertions.assertFalse(legacy.contains("spark_string_to_"), legacy);
        String ansi = plan(sql, true);
        Assertions.assertTrue(ansi.contains("spark_string_to_date('2026-13-01', 1)"), ansi);
        // '20260601' is a date for the StarRocks parser and not for Spark's (measured: NULL / CAST_INVALID_INPUT)
        String compact = "select * from tfold where dt = cast('20260601' as date)";
        Assertions.assertTrue(plan(compact, true).contains("spark_string_to_date('20260601', 1)"),
                plan(compact, true));
        Assertions.assertFalse(plan(compact, false).contains("'2026-06-01'"), plan(compact, false));
    }

    // ------------------------------------------------ the values: parity with the backend ----------------------

    private static ScalarOperator fold(String function, String value, Type type, Integer mode) {
        List<ScalarOperator> arguments = Lists.newArrayList(ConstantOperator.createVarchar(value));
        if (mode != null) {
            arguments.add(ConstantOperator.createTinyInt(mode.byteValue()));
        }
        return SparkConstantFolding.fold(new CallOperator(function, type, arguments));
    }

    private static void assertConstant(Object expected, String function, String value, Type type) {
        for (Integer mode : function.matches("spark_string_to_(int|bigint)(_ansi)?|.*_ansi")
                ? new Integer[] {null} : new Integer[] {0, 1, 2}) {
            ScalarOperator folded = fold(function, value, type, mode);
            Assertions.assertTrue(folded instanceof ConstantOperator,
                    function + "('" + value + "', " + mode + ") is not folded");
            ConstantOperator constant = (ConstantOperator) folded;
            Assertions.assertFalse(constant.isNull(), function + "('" + value + "', " + mode + ") is NULL");
            Assertions.assertEquals(type, constant.getType(), function + "('" + value + "')");
            if (expected instanceof BigDecimal) {
                Assertions.assertEquals(0, ((BigDecimal) expected).compareTo(constant.getDecimal()),
                        function + "('" + value + "') = " + constant.getDecimal());
            } else {
                Assertions.assertEquals(expected, constant.getValue(), function + "('" + value + "')");
            }
        }
    }

    /** NULL in LEGACY and TRY, and a call the backend raises on in ANSI. */
    private static void assertInvalid(String function, String value, Type type) {
        for (int mode : new int[] {SparkEvalMode.LEGACY.code(), SparkEvalMode.TRY.code()}) {
            ScalarOperator folded = fold(function, value, type, mode);
            Assertions.assertTrue(folded instanceof ConstantOperator && ((ConstantOperator) folded).isNull(),
                    function + "('" + value + "', " + mode + ") must fold to NULL");
            Assertions.assertEquals(type, folded.getType());
        }
        Assertions.assertNull(fold(function, value, type, SparkEvalMode.ANSI.code()),
                function + "('" + value + "', 1) must stay a call");
    }

    /** A valid value that only the backend computes: the call is kept in every mode. */
    private static void assertLeftToTheBackend(String function, String value, Type type) {
        for (int mode : new int[] {0, 1, 2}) {
            Assertions.assertNull(fold(function, value, type, mode),
                    function + "('" + value + "', " + mode + ") must stay a call");
        }
    }

    @Test
    public void testDateConstantsFollowSparkStringToDate() {
        String function = "spark_string_to_date";
        // measured on Spark 3.5.2 and 4.2.0: cast('2020' as date) and cast('2020-01' as date) are 2020-01-01,
        // '2020-01-02T' and '2020-01-02 xyz' are 2020-01-02
        assertConstant(LocalDateTime.of(2020, 1, 1, 0, 0), function, "2020", DateType.DATE);
        assertConstant(LocalDateTime.of(2020, 1, 1, 0, 0), function, "2020-01", DateType.DATE);
        assertConstant(LocalDateTime.of(2020, 1, 2, 0, 0), function, " 2020-1-2 ", DateType.DATE);
        assertConstant(LocalDateTime.of(2020, 1, 2, 0, 0), function, "2020-01-02T", DateType.DATE);
        assertConstant(LocalDateTime.of(2020, 1, 2, 0, 0), function, "2020-01-02 xyz", DateType.DATE);
        assertConstant(LocalDateTime.of(2020, 1, 2, 0, 0), function, "+2020-01-02", DateType.DATE);
        for (String invalid : new String[] {"20200101", "2020-01-02x", "20-01-01", "2020-02-30", "2020-01-", "",
                "-2020-01-01", "12345678-01-01"}) {
            assertInvalid(function, invalid, DateType.DATE);
        }
        // the year 0 is a date in Spark and in the backend; the frontend leaves it there
        assertLeftToTheBackend(function, "0000-01-01", DateType.DATE);
    }

    @Test
    public void testTimestampConstantsFollowSparkStringToTimestamp() {
        String function = "spark_string_to_timestamp";
        Type type = DateType.DATETIME;
        // measured on Spark 3.5.2 and 4.2.0 (see SparkAnsiStringCastTest.stringToTimestampFollowsSparkStringToTimestamp)
        assertConstant(LocalDateTime.of(2020, 1, 1, 0, 0), function, "2020", type);
        assertConstant(LocalDateTime.of(2020, 1, 1, 0, 0), function, "2020-01", type);
        assertConstant(LocalDateTime.of(2020, 1, 2, 3, 0), function, "2020-01-02 03", type);
        assertConstant(LocalDateTime.of(2020, 1, 2, 3, 4), function, "2020-01-02 3:4", type);
        assertConstant(LocalDateTime.of(2020, 1, 2, 3, 4, 5), function, "2020-1-2 3:4:5", type);
        assertConstant(LocalDateTime.of(2020, 1, 2, 3, 4, 5, 123456000), function, "2020-01-02T03:04:05.1234567",
                type);
        assertConstant(LocalDateTime.of(2020, 1, 2, 3, 4, 5, 120000000), function, "2020-01-02 03:04:05.12", type);
        assertConstant(LocalDateTime.of(2020, 1, 2, 3, 4, 5), function, "2020-01-02 03:04:05.", type);
        // '2020-01-01 10:00+01:00' is NULL as well: a zone is only read after the seconds (measured, and the same
        // row of the backend test SparkAnsiStringCastTest.stringToTimestampFollowsSparkStringToTimestamp)
        for (String invalid : new String[] {"2020-01-02T", "20200102", "2020-01-02 24:00:00", "2020-01-02 03:60:00",
                "2020-01-02 03:04:", "2020-01-02  03:04:05", "2020-02-30 00:00:00", "2020-01-01 10:00+01:00"}) {
            assertInvalid(function, invalid, type);
        }
        // a zone, or a time without a date, depends on the session zone or the current date: the backend's job
        for (String backend : new String[] {"2020-01-01T10:00:00+08:00", "2020-01-01 10:00:00Z",
                "2020-01-01 10:00:00 Asia/Shanghai", "2020-01-01 10:00:00.5-0130", "2020-01-01 10:00:00 XYZ",
                "12:34:56", "T12:34"}) {
            assertLeftToTheBackend(function, backend, type);
        }
    }

    /**
     * Review round 4: the zone forms. parse_spark_timestamp_text (be/src/exprs/spark_string_functions.cpp, a
     * statement by statement port of SparkDateTimeUtils.parseTimestampString) reads a zone only after the
     * seconds or the fraction. With the seconds the value depends on the zone and the session zone, so the call
     * is kept in every mode, whatever the zone text is. Without the seconds the parser stops at the first zone
     * character after the date, the hour or the minute, in the backend as in Spark: NULL in LEGACY and TRY, and the
     * call that raises in ANSI. Measured on Spark 3.5.2 and 4.2.0: '2020-01-01 10:00+01:00' is NULL
     * (CAST_INVALID_INPUT with ansi=true); the other strings without seconds stop at the same statement.
     */
    @Test
    public void testTimestampZoneFormsFollowTheBackend() {
        String function = "spark_string_to_timestamp";
        Type type = DateType.DATETIME;
        for (String zoned : new String[] {"2020-01-01 10:00:00+01:00", "2020-01-01T10:00:00Z",
                "2020-01-01 10:00:00 UTC", "2020-01-01 10:00:00 Asia/Shanghai", "2020-01-01 10:00:00.123+01:00",
                "2020-01-01 10:00:00 GMT+8", "2020-01-01 10:00:00 CST", "2020-01-01 10:00:00 Not/AZone"}) {
            assertLeftToTheBackend(function, zoned, type);
        }
        for (String noSeconds : new String[] {"2020-01-01 10:00+01:00", "2020-01-01 10:00Z", "2020-01-01 10:00 UTC",
                "2020-01-01 10:00 Asia/Shanghai", "2020-01-01 10+01:00", "2020-01-01Z", "2020-01-01 UTC"}) {
            assertInvalid(function, noSeconds, type);
        }
    }

    @Test
    public void testTimestampInsideADaylightSavingGapIsLeftToTheBackend() {
        // measured on Spark 4.2.0 with the session zone America/Los_Angeles: cast('2021-03-14 02:30:00' as
        // timestamp) is 2021-03-14 03:30:00 (ZonedDateTime.of moves the wall clock out of the gap), and
        // cast('2021-11-07 01:30:00' as timestamp) stays 01:30:00
        String timeZone = connectContext.getSessionVariable().getTimeZone();
        connectContext.getSessionVariable().setTimeZone("America/Los_Angeles");
        try {
            assertLeftToTheBackend("spark_string_to_timestamp", "2021-03-14 02:30:00", DateType.DATETIME);
            assertConstant(LocalDateTime.of(2021, 11, 7, 1, 30), "spark_string_to_timestamp",
                    "2021-11-07 01:30:00", DateType.DATETIME);
        } finally {
            connectContext.getSessionVariable().setTimeZone(timeZone);
        }
    }

    @Test
    public void testNumericConstantsFollowTheBackendParsers() {
        // DOUBLE / FLOAT, measured on Spark 3.5.2 and 4.2.0: '0x1p4' is 16.0, '1.5f' is 1.5, '.5' is 0.5 and
        // 'inff', 'nand', '-nan', '0x10', 'Infinityf', '1e' are NULL (CAST_INVALID_INPUT with ansi=true)
        assertConstant(1.5, "spark_string_to_double", " 1.5 ", FloatType.DOUBLE);
        assertConstant(16.0, "spark_string_to_double", "0x1p4", FloatType.DOUBLE);
        assertConstant(1.5, "spark_string_to_double", "1.5f", FloatType.DOUBLE);
        assertConstant(-0.5, "spark_string_to_double", "-.5", FloatType.DOUBLE);
        assertConstant(1000.0, "spark_string_to_double", "1e3", FloatType.DOUBLE);
        assertConstant(1.5, "spark_string_to_float", "1.5", FloatType.FLOAT);
        for (String invalid : new String[] {"inff", "nand", "-nan", "0x10", "Infinityf", "1e", "1_0", "abc", ""}) {
            assertInvalid("spark_string_to_double", invalid, FloatType.DOUBLE);
        }
        // the non finite values and -0.0 have no constant here
        for (String backend : new String[] {"NaN", "-NaN", "Infinity", "-INF", "+inf", "nan", "1e400", "-0.0"}) {
            assertLeftToTheBackend("spark_string_to_double", backend, FloatType.DOUBLE);
        }
        assertLeftToTheBackend("spark_string_to_float", "1e40", FloatType.FLOAT);

        // DECIMAL: HALF_UP to the target scale, then the precision check ('99.999' at decimal(4,2) is 100.00)
        Type decimal42 = TypeFactory.createDecimalV3NarrowestType(4, 2);
        assertConstant(new BigDecimal("12.35"), "spark_string_to_decimal", " 12.345 ", decimal42);
        assertConstant(new BigDecimal("-12.35"), "spark_string_to_decimal", "-12.345", decimal42);
        assertConstant(new BigDecimal("15.00"), "spark_string_to_decimal", "1.5e1", decimal42);
        assertInvalid("spark_string_to_decimal", "99.999", decimal42);
        assertInvalid("spark_string_to_decimal", "123.45", decimal42);
        assertInvalid("spark_string_to_decimal", "1.5x", decimal42);
        assertInvalid("spark_string_to_decimal", "1e401", decimal42);

        // BOOLEAN
        assertConstant(true, "spark_string_to_boolean", " T ", BooleanType.BOOLEAN);
        assertConstant(true, "spark_string_to_boolean", "yes", BooleanType.BOOLEAN);
        assertConstant(false, "spark_string_to_boolean", "No", BooleanType.BOOLEAN);
        assertInvalid("spark_string_to_boolean", "maybe", BooleanType.BOOLEAN);

        // the integers: the lenient forms drop a fraction and return NULL for an invalid string, the _ansi forms
        // are strict and keep the call that raises
        assertConstant(12, "spark_string_to_int", " 12.9 ", IntegerType.INT);
        assertConstant(-7L, "spark_string_to_bigint", "-7", IntegerType.BIGINT);
        assertConstant(12, "spark_string_to_int_ansi", "12", IntegerType.INT);
        assertConstant(9223372036854775807L, "spark_string_to_bigint_ansi", "9223372036854775807", IntegerType.BIGINT);
        assertConstant((byte) 127, "spark_string_to_tinyint_ansi", "127", IntegerType.TINYINT);
        assertConstant((short) -32768, "spark_string_to_smallint_ansi", "-32768", IntegerType.SMALLINT);
        ScalarOperator lenientInvalid = fold("spark_string_to_int", "1e3", IntegerType.INT, null);
        Assertions.assertTrue(lenientInvalid instanceof ConstantOperator && ((ConstantOperator) lenientInvalid).isNull());
        ScalarOperator overflow = fold("spark_string_to_int", "2147483648", IntegerType.INT, null);
        Assertions.assertTrue(overflow instanceof ConstantOperator && ((ConstantOperator) overflow).isNull());
        for (String[] strict : new String[][] {
                {"spark_string_to_int_ansi", "12.9"}, {"spark_string_to_int_ansi", "2147483648"},
                {"spark_string_to_bigint_ansi", "9223372036854775808"}, {"spark_string_to_bigint_ansi", "a"}}) {
            Type type = strict[0].contains("bigint") ? IntegerType.BIGINT : IntegerType.INT;
            Assertions.assertNull(fold(strict[0], strict[1], type, null), strict[0] + "('" + strict[1] + "')");
        }
        Assertions.assertNull(fold("spark_string_to_tinyint_ansi", "128", IntegerType.TINYINT, null));

        // any other function, and a non constant or NULL argument, is not touched
        Assertions.assertNull(SparkConstantFolding.fold(new CallOperator("upper", VarcharType.VARCHAR,
                Lists.newArrayList(ConstantOperator.createVarchar("a")))));
        Assertions.assertNull(SparkConstantFolding.fold(new CallOperator("spark_string_to_date", DateType.DATE,
                Lists.newArrayList(ConstantOperator.createNull(VarcharType.VARCHAR),
                        ConstantOperator.createTinyInt((byte) 0)))));
    }

    // ------------------------------------------------ the IN list: R3 --------------------------------------------

    private static Expr whereClause(String sql, boolean ansi) {
        connectContext.getSessionVariable().setSparkAnsiEnabled(ansi);
        StatementBase statement = analyzeSuccess(sql);
        return ((SelectRelation) ((QueryStatement) statement).getQueryRelation()).getPredicate();
    }

    private static int depth(Expr expr) {
        int depth = 0;
        for (Expr child : expr.getChildren()) {
            depth = Math.max(depth, depth(child));
        }
        return depth + 1;
    }

    /**
     * R3 (a): a list of 3000 valid string constants next to a BIGINT column stays an IN predicate in ANSI mode.
     * Before the fix every {@code spark_string_to_bigint_ansi('n')} counted as a raising conversion, the predicate
     * became {@code CASE WHEN v1 IS NULL THEN NULL ELSE (v1 = ... OR ...) END} with a 3000 level OR chain, and
     * the statement did not finish analyzing and planning within a minute; the first assertion fails.
     */
    @Test
    public void testAListOfValidStringConstantsKeepsTheInPredicateInAnsi() throws Exception {
        StringBuilder list = new StringBuilder();
        for (int i = 0; i < 3000; i++) {
            list.append(i == 0 ? "" : ", ").append('\'').append(i).append('\'');
        }
        String sql = "select v1 from t0 where v1 in (" + list + ")";
        Expr where = whereClause(sql, true);
        Assertions.assertTrue(where instanceof InPredicate,
                "a list of valid constants must stay an IN predicate, it is a " + where.getClass().getSimpleName());
        Assertions.assertEquals(3001, where.getChildren().size());
        // and the plan compares the column with the folded constants
        String plan = plan(sql, true);
        Assertions.assertFalse(plan.contains("spark_string_to_"), "the list items are not folded");
        Assertions.assertTrue(plan.contains(" IN ("), "the plan has no IN predicate");
        // the same list in LEGACY mode was never rewritten
        Assertions.assertTrue(whereClause(sql, false) instanceof InPredicate);
    }

    /**
     * R3 (b): a list with an item that can raise still takes the lazy form (measured on Spark: {@code 1 in ('1',
     * 'a')} is true with ansi=true), and its OR is a balanced tree. Before the fix the 64 comparisons were a left
     * deep chain, 64 OR nodes deep (the depth assertion fails with 67 or more).
     */
    @Test
    public void testAListWithARaisingItemIsRewrittenIntoABalancedOrTree() {
        StringBuilder list = new StringBuilder("'a'");
        for (int i = 1; i < 64; i++) {
            list.append(", '").append(i).append('\'');
        }
        Expr where = whereClause("select v1 from t0 where v1 in (" + list + ")", true);
        Assertions.assertTrue(where instanceof CaseExpr, ExprToSql.toSql(where));
        // CASE, 6 levels of OR for 64 items, the comparison, and the conversion call with its literal under it:
        // far below the 64 levels of a chain
        Assertions.assertTrue(depth(where) <= 12, "the OR tree is " + depth(where) + " levels deep");
        // the items keep their order: the first comparison of the expression is the one with 'a'
        String text = ExprToSql.toSql(where);
        Assertions.assertTrue(text.indexOf("'a'") < text.indexOf("'1'") && text.indexOf("'1'") < text.indexOf("'63'"),
                text);
    }
}
