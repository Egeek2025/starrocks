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

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.regex.Pattern;

/**
 * The frontend fold of spark_from_unixtime, spark_date_format and spark_to_date (audit-plan-impact.md C1,
 * SparkDateTimeFolding). Every expected literal is the value the backend returned for the same call on the port41
 * build, and the value Spark 3.5.2 and Spark 4.2.0 returned (LEGACY and the default time parser policy, ANSI on and
 * off), in the same session zone (audit-plan-fixes-c.md section 1).
 */
public class SparkDateTimeFoldingTest extends SparkTestBase {

    @BeforeAll
    public static void createTables() throws Exception {
        starRocksAssert.withTable("CREATE TABLE `tpart_dt` (\n"
                + "  `dt` varchar(8) NOT NULL,\n"
                + "  `v` int NULL\n"
                + ") ENGINE=OLAP\n"
                + "DUPLICATE KEY(`dt`)\n"
                + "PARTITION BY LIST(`dt`)\n"
                + "(PARTITION p20231114 VALUES IN ('20231114'), PARTITION p20231115 VALUES IN ('20231115'),\n"
                + " PARTITION p20231116 VALUES IN ('20231116'))\n"
                + "DISTRIBUTED BY HASH(`dt`) BUCKETS 1\n"
                + "PROPERTIES (\"replication_num\" = \"1\");");
        starRocksAssert.withTable("CREATE TABLE `tpart_day` (\n"
                + "  `d` date NOT NULL,\n"
                + "  `v` int NULL\n"
                + ") ENGINE=OLAP\n"
                + "DUPLICATE KEY(`d`)\n"
                + "PARTITION BY RANGE(`d`)\n"
                + "(PARTITION p1 VALUES [('2023-11-14'), ('2023-11-15')),\n"
                + " PARTITION p2 VALUES [('2023-11-15'), ('2023-11-16')),\n"
                + " PARTITION p3 VALUES [('2023-11-16'), ('2023-11-17')))\n"
                + "DISTRIBUTED BY HASH(`d`) BUCKETS 1\n"
                + "PROPERTIES (\"replication_num\" = \"1\");");
    }

    @AfterAll
    public static void dropTables() throws Exception {
        starRocksAssert.dropTable("tpart_dt");
        starRocksAssert.dropTable("tpart_day");
    }

    @AfterEach
    public void resetSession() {
        connectContext.getSessionVariable().setTimeZone("Asia/Shanghai");
        connectContext.getSessionVariable().setSqlDialect("spark");
        connectContext.getSessionVariable().setSparkAnsiEnabled(false);
    }

    /** A call of the function (or of any function with this prefix); the output column may carry its name. */
    private static boolean hasCall(String plan, String function) {
        return Pattern.compile(Pattern.quote(function) + "\\w*\\(").matcher(plan).find();
    }

    private static void assertFolds(String expression, String literal, String function) throws Exception {
        String plan = getFragmentPlan("select " + expression);
        Assertions.assertFalse(hasCall(plan, function), expression + " must fold:\n" + plan);
        Assertions.assertTrue(plan.contains(literal), expression + " must fold to " + literal + ":\n" + plan);
    }

    private static void assertStaysACall(String expression, String function) throws Exception {
        String plan = getFragmentPlan("select " + expression);
        Assertions.assertTrue(hasCall(plan, function), expression + " must stay a call:\n" + plan);
    }

    @Test
    public void testFromUnixtimeFoldsLikeTheBackend() throws Exception {
        for (boolean ansi : new boolean[] {false, true}) {
            connectContext.getSessionVariable().setSparkAnsiEnabled(ansi);
            connectContext.getSessionVariable().setTimeZone("Asia/Shanghai");
            String f = "spark_from_unixtime";
            assertFolds("from_unixtime(0)", "'1970-01-01 08:00:00'", f);
            assertFolds("from_unixtime(1700000000)", "'2023-11-15 06:13:20'", f);
            assertFolds("from_unixtime(-28860)", "'1969-12-31 23:59:00'", f);
            assertFolds("from_unixtime(-2208988800)", "'1900-01-01 08:05:43'", f);
            assertFolds("from_unixtime(1700000000, 'yyyyMMdd')", "'20231115'", f);
            assertFolds("from_unixtime(1700000000, 'yyyy-MM-dd')", "'2023-11-15'", f);
            assertFolds("from_unixtime(1700000000, 'yyyy-MM-dd HH:mm:ss')", "'2023-11-15 06:13:20'", f);
            assertFolds("from_unixtime(1700000000, 'yyyyMM')", "'202311'", f);
            assertFolds("from_unixtime(1700000000, 'yyyy/MM/dd HH')", "'2023/11/15 06'", f);
            assertFolds("from_unixtime(1700000000, 'yyyyMMddHHmmss')", "'20231115061320'", f);
            assertFolds("from_unixtime(1699999999, 'yyyy_MM_dd.HH:mm:ss')", "'2023_11_15.06:13:19'", f);
            assertFolds("from_unixtime(1711846800, 'yyyy-MM-dd HH:mm:ss')", "'2024-03-31 09:00:00'", f);

            connectContext.getSessionVariable().setTimeZone("America/New_York");
            assertFolds("from_unixtime(0)", "'1969-12-31 19:00:00'", f);
            assertFolds("from_unixtime(1700000000, 'yyyyMMdd')", "'20231114'", f);
            assertFolds("from_unixtime(1711846800, 'yyyy-MM-dd HH:mm:ss')", "'2024-03-30 21:00:00'", f);
            assertFolds("from_unixtime(253402300799)", "'9999-12-31 18:59:59'", f);
        }
    }

    @Test
    public void testToDateFoldsLikeTheBackend() throws Exception {
        for (boolean ansi : new boolean[] {false, true}) {
            connectContext.getSessionVariable().setSparkAnsiEnabled(ansi);
            connectContext.getSessionVariable().setTimeZone("Asia/Shanghai");
            String f = "spark_to_date";
            assertFolds("to_date('20260105', 'yyyyMMdd')", "'2026-01-05'", f);
            assertFolds("to_date('2026-01-05', 'yyyy-MM-dd')", "'2026-01-05'", f);
            assertFolds("to_date('2026-01-05 12:34:56', 'yyyy-MM-dd HH:mm:ss')", "'2026-01-05'", f);
            assertFolds("to_date('2026/01/05', 'yyyy/MM/dd')", "'2026-01-05'", f);
            assertFolds("to_date('1988-04-10', 'yyyy-MM-dd')", "'1988-04-10'", f);
            // the one argument form is spark_string_to_date of the folded spark_from_unixtime
            assertFolds("to_date(from_unixtime(946684800))", "'2000-01-01'", "spark_");
            connectContext.getSessionVariable().setTimeZone("America/New_York");
            assertFolds("to_date(from_unixtime(946684800))", "'1999-12-31'", "spark_");
        }
    }

    @Test
    public void testDateFormatFoldsLikeTheBackend() throws Exception {
        // a constant pattern of the fixed width fields is translated to the native date_format by the Spark
        // rewrite, so spark_date_format of a constant pattern is reached by an explicit call
        connectContext.getSessionVariable().setSqlDialect("StarRocks");
        String f = "spark_date_format";
        assertFolds("spark_date_format(cast('2026-01-05 12:34:56' as datetime), 'yyyyMMdd')", "'20260105'", f);
        assertFolds("spark_date_format(cast('2026-01-05 12:34:56' as datetime), 'yyyy-MM-dd HH:mm:ss')",
                "'2026-01-05 12:34:56'", f);
    }

    // guard: what the backend and Spark do not agree on, or what only the backend computes, stays a call
    @Test
    public void testUnsupportedInputStaysACall() throws Exception {
        String f = "spark_from_unixtime";
        // a pattern letter outside the fixed width fields, a quoted literal, a field of another width
        assertStaysACall("from_unixtime(1700000000, 'yyyy-MM-dd EEE')", f);
        assertStaysACall("from_unixtime(1700000000, 'yyyy-MM-dd''T''HH')", f);
        assertStaysACall("from_unixtime(1700000000, 'yy-MM-dd')", f);
        assertStaysACall("from_unixtime(1700000000, 'yyyy-M-d')", f);
        assertStaysACall("from_unixtime(1700000000, 'yyyy-MM-dd HH:mm:ss.SSS')", f);
        // the year 10000 in Asia/Shanghai: NULL in the backend, '10000-01-01 07:59:59' in Spark 3.5.2
        assertStaysACall("from_unixtime(253402300799)", f);
        // before 1900 (LEGACY is the hybrid Julian calendar before 1582)
        connectContext.getSessionVariable().setTimeZone("America/New_York");
        assertStaysACall("from_unixtime(-2208988800)", f);
        connectContext.getSessionVariable().setTimeZone("Asia/Shanghai");

        f = "spark_to_date";
        // not the exact rendering of the pattern: LEGACY accepts it, CORRECTED with ANSI raises
        assertStaysACall("to_date('2026-1-5', 'yyyy-MM-dd')", f);
        assertStaysACall("to_date('20260105xyz', 'yyyyMMdd')", f);
        assertStaysACall("to_date(' 2026-01-05', 'yyyy-MM-dd')", f);
        // an invalid date: NULL in LEGACY, an error in ANSI
        assertStaysACall("to_date('2026-02-29', 'yyyy-MM-dd')", f);
        assertStaysACall("to_date('2026-01-05 24:00:00', 'yyyy-MM-dd HH:mm:ss')", f);
        // a pattern without a month
        assertStaysACall("to_date('2026-05', 'yyyy-dd')", f);
        // a midnight inside a daylight saving gap (America/Sao_Paulo skipped 2018-11-04 00:00-01:00)
        connectContext.getSessionVariable().setTimeZone("America/Sao_Paulo");
        assertStaysACall("to_date('2018-11-04', 'yyyy-MM-dd')", f);
    }

    @Test
    public void testDayPartitionsArePruned() throws Exception {
        for (boolean ansi : new boolean[] {false, true}) {
            connectContext.getSessionVariable().setSparkAnsiEnabled(ansi);
            for (String sql : new String[] {
                    "select * from tpart_dt where dt = from_unixtime(1700000000, 'yyyyMMdd')",
                    "select * from tpart_day where d = to_date(from_unixtime(1700000000))",
                    "select * from tpart_day where d = to_date('20231115', 'yyyyMMdd')",
                    "select * from tpart_day where d = to_date(from_unixtime(1700000000, 'yyyyMMdd'), 'yyyyMMdd')"}) {
                String plan = getFragmentPlan(sql);
                Assertions.assertFalse(hasCall(plan, "spark_"), sql + "\n" + plan);
                Assertions.assertTrue(plan.contains("partitions=1/3"), sql + "\n" + plan);
            }
        }
        // the zone decides the day: 1700000000 is 2023-11-14 in New York
        connectContext.getSessionVariable().setTimeZone("America/New_York");
        String plan = getFragmentPlan("select * from tpart_dt where dt = from_unixtime(1700000000, 'yyyyMMdd')");
        Assertions.assertEquals(getFragmentPlan("select * from tpart_dt where dt = '20231114'"), plan);
    }
}
