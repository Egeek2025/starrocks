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

import com.starrocks.sql.ast.QueryRelation;
import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.ExprToSql;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

/**
 * Batch 31 fix7 (audit-b31-fix7.md): the RANGE frame checks of a constant order key (P31-53), the days of
 * date_add/date_sub (P31-54), next_day of an unknown day with ANSI (P31-55), a STRING next to an INTERVAL (P31-56)
 * and the empty pattern of date_format (P31-57). Expected behaviour from local runs of Spark 3.5.2 / 4.2.0 with and
 * without ANSI.
 */
public class SparkB31Fix7Test extends SparkTestBase {
    private String savedVersion;
    private String savedAnsi;

    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
    }

    @BeforeEach
    public void save() {
        savedVersion = connectContext.getSessionVariable().getSparkVersion();
        savedAnsi = connectContext.getSessionVariable().getSparkAnsiEnabledRaw();
    }

    @AfterEach
    public void restore() {
        connectContext.getSessionVariable().setSparkVersion(savedVersion);
        connectContext.getSessionVariable().setSparkAnsiEnabledRaw(savedAnsi);
    }

    private static void ansi(boolean on) {
        connectContext.getSessionVariable().setSparkAnsiEnabled(on);
    }

    private static List<Expr> outputs(String sql) {
        QueryRelation relation = ((QueryStatement) analyzeSuccess(sql)).getQueryRelation();
        return ((SelectRelation) relation).getOutputExpression();
    }

    private static String output(String sql) {
        return ExprToSql.toSql(outputs(sql).get(0));
    }

    private static void assertContains(String text, String part) {
        Assertions.assertTrue(text.contains(part), text);
    }

    // --------------------------------------- P31-53 RANGE frame of a constant key --------------------------------

    @Test
    public void rangeFrameOfAConstantKeyIsChecked() {
        String frame = " desc range between current row and 1 following) from tall";
        for (boolean on : new boolean[] {false, true}) {
            ansi(on);
            for (String key : new String[] {"cast(1 as string)", "cast(1 as boolean)"}) {
                analyzeFail("select count(*) over (partition by 1 order by " + key + frame,
                        "SPECIFIED_WINDOW_FRAME_UNACCEPTED_TYPE");
            }
            // fix7c (s42a windowFrameCoercion:21): an INT offset casts to BINARY without ANSI only, a DECIMAL never
            analyzeFail("select count(*) over (partition by 1 order by cast('1' as binary)" + frame,
                    on ? "RANGE_FRAME_INVALID_TYPE" : "SPECIFIED_WINDOW_FRAME_UNACCEPTED_TYPE");
            analyzeFail("select count(*) over (order by cast('1' as binary) range between current row and 1.5 "
                    + "following) from tall", "RANGE_FRAME_INVALID_TYPE");
        }
        analyzeFail("select count(*) over (partition by 1 order by cast('2017-12-11 09:30:00.0' as timestamp)" + frame,
                "RANGE_FRAME_INVALID_TYPE");
        analyzeFail("select count(*) over (order by cast('2017-12-11' as date) range between current row and 1.5 "
                + "following) from tall", "RANGE_FRAME_INVALID_TYPE");
        analyzeFail("select count(*) over (order by 1, 2 range between current row and 1 following) from tall",
                "RANGE_FRAME_MULTI_ORDER");
        for (String key : new String[] {"cast(1 as int)", "cast(1 as decimal(10, 0))", "cast('2017-12-11' as date)"}) {
            analyzeSuccess("select count(*) over (partition by 1 order by " + key + frame);
        }
        // without value bounds every key type passes
        analyzeSuccess("select count(*) over (order by 'a' range between unbounded preceding and current row) "
                + "from tall");
    }

    // --------------------------------------- P31-54 days of date_add ---------------------------------------------

    @Test
    public void daysOfDateAddAreAnInt() {
        for (boolean on : new boolean[] {false, true}) {
            ansi(on);
            for (String days : new String[] {"1L", "1.0", "1E1", "true"}) {
                analyzeFail("select date_add('2011-11-11', " + days + ")", "UNEXPECTED_INPUT_TYPE");
                analyzeFail("select date_sub('2011-11-11', " + days + ")", "UNEXPECTED_INPUT_TYPE");
            }
            analyzeSuccess("select date_add('2011-11-11', 1), date_add(ti, cast(1 as tinyint)), date_sub(ti, tb), "
                    + "date_add(ti, null) from tall");
        }
        ansi(false);
        analyzeFail("select date_add('2011-11-11', '1.2')", "SECOND_FUNCTION_ARGUMENT_NOT_INTEGER");
        analyzeFail("select date_sub(date'2011-11-11', 'a')", "SECOND_FUNCTION_ARGUMENT_NOT_INTEGER");
        analyzeFail("select date_add('2011-11-11', ta) from tall", "UNEXPECTED_INPUT_TYPE");
        Assertions.assertFalse(output("select date_add('2011-11-11', ' 1 ')").contains("spark_string_to_int"));
        // Spark unboxes the evaluated constant: a STRING NULL is 0 days (2011-11-11)
        String nullDays = output("select date_add('2011-11-11', cast(null as string))");
        Assertions.assertTrue(nullDays.contains(", 0)"), nullDays);
        ansi(true);
        assertContains(output("select date_add('2011-11-11', '1.2')"), "spark_string_to_int_ansi");
        assertContains(output("select date_add('2011-11-11', ta) from tall"), "spark_string_to_int_ansi");
    }

    // --------------------------------------- P31-55 next_day of an unknown day -----------------------------------

    @Test
    public void nextDayOfAnUnknownDayRaisesWithAnsi() {
        ansi(true);
        connectContext.getSessionVariable().setSparkVersion("4.2");
        // the constant form keeps a value that is not NULL, so the optimizer cannot fold the CASE and its raise to
        // NULL (b31fix7 sql-record returned NULL)
        String constant = output("select next_day('2015-07-23', 'xx')");
        assertContains(constant, "ILLEGAL_DAY_OF_WEEK");
        assertContains(constant, "next_day(");
        // fix7c (s42a stringCastAndExpressions:24): the column form raises before a call that is not NULL, so a
        // constant day ('aa' of a view) is not folded with the raise to NULL
        String ansiColumn = output("select next_day(ti, ta) from tall");
        assertContains(ansiColumn, "ILLEGAL_DAY_OF_WEEK");
        assertContains(ansiColumn, "'Mon'");
        Assertions.assertFalse(output("select next_day(ti, 'mon') from tall").contains("raise_error"));
        connectContext.getSessionVariable().setSparkVersion("3.5");
        assertContains(output("select next_day('2015-07-23', 'xx')"), "_LEGACY_ERROR_TEMP_2000");
        ansi(false);
        // the backend next_day raises for an unknown day and evaluates every CASE branch, so the call gets Mon in
        // place of an unknown day (b31fix7 sql-record: "Xx not supported in next_day dow_string")
        String column = output("select next_day(ti, ta) from tall");
        Assertions.assertFalse(column.contains("raise_error"), column);
        assertContains(column, "'Mon'");
        Assertions.assertFalse(output("select next_day('2015-07-23', 'xx')").contains("raise_error"));
    }

    // --------------------------------------- P31-56 STRING next to an INTERVAL -----------------------------------

    @Test
    public void stringNextToAnInterval() {
        for (boolean on : new boolean[] {false, true}) {
            ansi(on);
            analyzeFail("select interval '2' year + '3-3'", "BINARY_OP_DIFF_TYPES");
            analyzeFail("select ta - interval '2' month from tall", "BINARY_OP_DIFF_TYPES");
            assertContains(output("select ta + interval '2' day from tall"), "spark_string_to_timestamp");
        }
    }

    // --------------------------------------- P31-57 empty pattern of date_format ---------------------------------

    @Test
    public void emptyPatternFormatsToTheEmptyString() {
        String format = output("select date_format(th, '') from tall");
        Assertions.assertFalse(format.contains("date_format"), format);
        assertContains(format, "''");
    }
}
