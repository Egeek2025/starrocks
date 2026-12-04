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

import com.starrocks.connector.parser.spark.plan.SparkPreAggregation;
import com.starrocks.qe.SessionVariable;
import com.starrocks.sql.plan.TPCDS1TTestBase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * The local phase of a Spark sum/avg is forced to pre-aggregate when the estimated reduction is high
 * (audit-plan-fixes-d.md): spark-sql-perf q59 aggregates 275M store_sales rows into 53K groups on SF100, and in the
 * auto mode the backend passed most rows with their VARBINARY spark_sum states through to the exchange (about 5s,
 * 2.3s forced). Planned against the TPC-DS 1T statistics.
 */
public class SparkPreAggregationTest extends TPCDS1TTestBase {

    // spark-sql-perf tpcds_2_4/q59.sql
    private static final String Q59 = "with wss as\n"
            + " (select d_week_seq,\n"
            + "        ss_store_sk,\n"
            + "        sum(case when (d_day_name='Sunday') then ss_sales_price else null end) sun_sales,\n"
            + "        sum(case when (d_day_name='Monday') then ss_sales_price else null end) mon_sales,\n"
            + "        sum(case when (d_day_name='Tuesday') then ss_sales_price else  null end) tue_sales,\n"
            + "        sum(case when (d_day_name='Wednesday') then ss_sales_price else null end) wed_sales,\n"
            + "        sum(case when (d_day_name='Thursday') then ss_sales_price else null end) thu_sales,\n"
            + "        sum(case when (d_day_name='Friday') then ss_sales_price else null end) fri_sales,\n"
            + "        sum(case when (d_day_name='Saturday') then ss_sales_price else null end) sat_sales\n"
            + " from store_sales,date_dim\n"
            + " where d_date_sk = ss_sold_date_sk\n"
            + " group by d_week_seq,ss_store_sk\n"
            + " )\n"
            + " select  s_store_name1,s_store_id1,d_week_seq1\n"
            + "       ,sun_sales1/sun_sales2,mon_sales1/mon_sales2\n"
            + "       ,tue_sales1/tue_sales2,wed_sales1/wed_sales2,thu_sales1/thu_sales2\n"
            + "       ,fri_sales1/fri_sales2,sat_sales1/sat_sales2\n"
            + " from\n"
            + " (select s_store_name s_store_name1,wss.d_week_seq d_week_seq1\n"
            + "        ,s_store_id s_store_id1,sun_sales sun_sales1\n"
            + "        ,mon_sales mon_sales1,tue_sales tue_sales1\n"
            + "        ,wed_sales wed_sales1,thu_sales thu_sales1\n"
            + "        ,fri_sales fri_sales1,sat_sales sat_sales1\n"
            + "  from wss,store,date_dim d\n"
            + "  where d.d_week_seq = wss.d_week_seq and\n"
            + "        ss_store_sk = s_store_sk and\n"
            + "        d_month_seq between 1212 and 1212 + 11) y,\n"
            + " (select s_store_name s_store_name2,wss.d_week_seq d_week_seq2\n"
            + "        ,s_store_id s_store_id2,sun_sales sun_sales2\n"
            + "        ,mon_sales mon_sales2,tue_sales tue_sales2\n"
            + "        ,wed_sales wed_sales2,thu_sales thu_sales2\n"
            + "        ,fri_sales fri_sales2,sat_sales sat_sales2\n"
            + "  from wss,store,date_dim d\n"
            + "  where d.d_week_seq = wss.d_week_seq and\n"
            + "        ss_store_sk = s_store_sk and\n"
            + "        d_month_seq between 1212+ 12 and 1212 + 23) x\n"
            + " where s_store_id1=s_store_id2\n"
            + "   and d_week_seq1=d_week_seq2-52\n"
            + " order by s_store_name1,s_store_id1,d_week_seq1\n"
            + " limit 100";

    private static final String FORCED = "streaming preaggregation mode: force_preaggregation";

    @AfterEach
    public void resetDialect() {
        connectContext.getSessionVariable().setSqlDialect("StarRocks");
    }

    private String verbosePlan(String mode, String sql) throws Exception {
        SessionVariable sv = connectContext.getSessionVariable();
        if (mode.equals("native")) {
            sv.setSqlDialect("StarRocks");
        } else {
            sv.setSqlDialect("spark");
            sv.setSparkVersion(mode.equals("ansi") ? "4.2" : "3.5");
            sv.setSparkAnsiEnabled(mode.equals("ansi"));
        }
        try {
            return getVerboseExplain(sql);
        } finally {
            sv.setSqlDialect("StarRocks");
        }
    }

    /** The plan nodes (from one "N:NAME" line to the next) whose header contains {@code header}. */
    private static List<String> nodes(String plan, String header) {
        List<String> nodes = new ArrayList<>();
        StringBuilder current = null;
        for (String line : plan.split("\n")) {
            if (line.matches("\\s*\\|?\\s*\\d+:[A-Z].*")) {
                if (current != null) {
                    nodes.add(current.toString());
                }
                current = line.contains(header) ? new StringBuilder() : null;
            }
            if (current != null) {
                current.append(line).append('\n');
            }
        }
        if (current != null) {
            nodes.add(current.toString());
        }
        return nodes;
    }

    private static int count(String plan, String text) {
        return plan.split(Pattern.quote(text), -1).length - 1;
    }

    @Test
    public void testQ59LocalSparkSumIsForcedToPreAggregate() throws Exception {
        for (String mode : List.of("legacy", "ansi")) {
            String plan = verbosePlan(mode, Q59);
            // the local phase of wss (one, or one per consumer if the CTE is inlined) is forced, the merge phase
            // has no streaming mode
            List<String> local = nodes(plan, "AGGREGATE (update serialize)");
            Assertions.assertFalse(local.isEmpty(), mode + "\n" + plan);
            for (String node : local) {
                Assertions.assertTrue(node.contains("spark_sum"), mode + "\n" + node);
                Assertions.assertTrue(node.contains(FORCED), mode + " local aggregation of wss\n" + node);
            }
            Assertions.assertEquals(local.size(), count(plan, FORCED), mode + "\n" + plan);
        }
    }

    @Test
    public void testNativeQ59IsUnchanged() throws Exception {
        String plan = verbosePlan("native", Q59);
        Assertions.assertFalse(plan.contains("streaming preaggregation mode:"), plan);
    }

    @Test
    public void testHighEstimatedReductionIsForced() throws Exception {
        // 2.88e9 rows into 500 stores
        String sql = "select ss_store_sk, sum(ss_sales_price) from store_sales group by ss_store_sk";
        for (String mode : List.of("legacy", "ansi")) {
            String plan = verbosePlan(mode, sql);
            Assertions.assertTrue(plan.contains("spark_sum"), plan);
            Assertions.assertEquals(1, count(plan, FORCED), mode + "\n" + plan);
        }
        Assertions.assertFalse(verbosePlan("native", sql).contains(FORCED));
    }

    @Test
    public void testLowEstimatedReductionStaysAuto() throws Exception {
        // 2.88e9 rows into 2.4e8 tickets: 12 rows per group, below SparkPreAggregation.MIN_ESTIMATED_REDUCTION
        String sql = "select ss_ticket_number, sum(ss_sales_price) from store_sales group by ss_ticket_number";
        for (String mode : List.of("legacy", "ansi")) {
            String plan = verbosePlan(mode, sql);
            Assertions.assertTrue(plan.contains("spark_sum"), plan);
            Assertions.assertFalse(plan.contains(FORCED), mode + "\n" + plan);
        }
    }

    @Test
    public void testNativeAggregateInTheSparkDialectStaysAuto() throws Exception {
        // count keeps the native state: not forced, whatever the reduction
        String sql = "select ss_store_sk, count(*) from store_sales group by ss_store_sk";
        String plan = verbosePlan("legacy", sql);
        Assertions.assertFalse(plan.contains("spark_sum"), plan);
        Assertions.assertFalse(plan.contains(FORCED), plan);
    }

    @Test
    public void testExplicitSessionModeIsKept() {
        // the needed mode is only replaced when it is auto; the optimizer expression is not even looked at
        Assertions.assertEquals("force_streaming",
                SparkPreAggregation.streamingPreaggregationMode(null, "force_streaming"));
        Assertions.assertEquals("force_preaggregation",
                SparkPreAggregation.streamingPreaggregationMode(null, "force_preaggregation"));
    }
}
