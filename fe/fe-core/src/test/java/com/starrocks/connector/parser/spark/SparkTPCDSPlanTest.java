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

import com.starrocks.qe.SessionVariable;
import com.starrocks.sql.plan.TPCDS1TTestBase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Plans of spark-sql-perf TPC-DS queries in the Spark dialect against the TPC-DS 1T statistics
 * (audit-plan-impact.md): the Spark rewrites must not make the cost based optimizer pick another join order or
 * keep an outer join that the native dialect turns into an inner join.
 */
public class SparkTPCDSPlanTest extends TPCDS1TTestBase {

    // spark-sql-perf tpcds_2_4/q24a.sql
    private static final String Q24A = "with ssales as\n"
            + " (select c_last_name, c_first_name, s_store_name, ca_state, s_state, i_color,\n"
            + "        i_current_price, i_manager_id, i_units, i_size, sum(ss_net_paid) netpaid\n"
            + " from store_sales, store_returns, store, item, customer, customer_address\n"
            + " where ss_ticket_number = sr_ticket_number\n"
            + "   and ss_item_sk = sr_item_sk\n"
            + "   and ss_customer_sk = c_customer_sk\n"
            + "   and ss_item_sk = i_item_sk\n"
            + "   and ss_store_sk = s_store_sk\n"
            + "   and c_birth_country = upper(ca_country)\n"
            + "   and s_zip = ca_zip\n"
            + " and s_market_id = 8\n"
            + " group by c_last_name, c_first_name, s_store_name, ca_state, s_state, i_color,\n"
            + "          i_current_price, i_manager_id, i_units, i_size)\n"
            + " select c_last_name, c_first_name, s_store_name, sum(netpaid) paid\n"
            + " from ssales\n"
            + " where i_color = 'pale'\n"
            + " group by c_last_name, c_first_name, s_store_name\n"
            + " having sum(netpaid) > (select 0.05*avg(netpaid) from ssales)";

    // spark-sql-perf tpcds_2_4/q1.sql
    private static final String Q1 = "WITH customer_total_return AS\n"
            + "   (SELECT sr_customer_sk AS ctr_customer_sk, sr_store_sk AS ctr_store_sk,\n"
            + "           sum(sr_return_amt) AS ctr_total_return\n"
            + "    FROM store_returns, date_dim\n"
            + "    WHERE sr_returned_date_sk = d_date_sk AND d_year = 2000\n"
            + "    GROUP BY sr_customer_sk, sr_store_sk)\n"
            + " SELECT c_customer_id\n"
            + "   FROM customer_total_return ctr1, store, customer\n"
            + "   WHERE ctr1.ctr_total_return >\n"
            + "    (SELECT avg(ctr_total_return)*1.2\n"
            + "      FROM customer_total_return ctr2\n"
            + "       WHERE ctr1.ctr_store_sk = ctr2.ctr_store_sk)\n"
            + "   AND s_store_sk = ctr1.ctr_store_sk\n"
            + "   AND s_state = 'TN'\n"
            + "   AND ctr1.ctr_customer_sk = c_customer_sk\n"
            + "   ORDER BY c_customer_id LIMIT 100";

    // spark-sql-perf tpcds_2_4/q6.sql
    private static final String Q6 = "SELECT state, cnt FROM (\n"
            + " SELECT a.ca_state state, count(*) cnt\n"
            + " FROM\n"
            + "    customer_address a, customer c, store_sales s, date_dim d, item i\n"
            + " WHERE a.ca_address_sk = c.c_current_addr_sk\n"
            + "     AND c.c_customer_sk = s.ss_customer_sk\n"
            + "     AND s.ss_sold_date_sk = d.d_date_sk\n"
            + "     AND s.ss_item_sk = i.i_item_sk\n"
            + "     AND d.d_month_seq =\n"
            + "          (SELECT distinct (d_month_seq) FROM date_dim\n"
            + "        WHERE d_year = 2001 AND d_moy = 1)\n"
            + "     AND i.i_current_price > 1.2 *\n"
            + "             (SELECT avg(j.i_current_price) FROM item j\n"
            + "                 WHERE j.i_category = i.i_category)\n"
            + " GROUP BY a.ca_state\n"
            + ") x\n"
            + "WHERE cnt >= 10\n"
            + "ORDER BY cnt LIMIT 100";

    private static final Pattern EQ_CONJUNCT = Pattern.compile("equal join conjunct: (.*)");

    @AfterEach
    public void resetDialect() {
        connectContext.getSessionVariable().setSqlDialect("StarRocks");
    }

    private String plan(String mode, String sql) throws Exception {
        SessionVariable sv = connectContext.getSessionVariable();
        if (mode.equals("native")) {
            sv.setSqlDialect("StarRocks");
        } else {
            sv.setSqlDialect("spark");
            sv.setSparkVersion(mode.equals("ansi") ? "4.2" : "3.5");
            sv.setSparkAnsiEnabled(mode.equals("ansi"));
        }
        try {
            return getFragmentPlan(sql);
        } finally {
            sv.setSqlDialect("StarRocks");
        }
    }

    /**
     * The joins in plan order, each as its sorted equal join conjuncts: column ids dropped, the two sides of a
     * conjunct sorted, the spark_ prefix dropped.
     */
    private static List<String> joinOrder(String plan) {
        List<String> joins = new ArrayList<>();
        for (String node : plan.split(":HASH JOIN")) {
            List<String> conjuncts = new ArrayList<>();
            for (String line : node.split("\n")) {
                Matcher m = EQ_CONJUNCT.matcher(line);
                if (!m.find()) {
                    if (line.matches("\\s*\\|?\\s*\\d+:[A-Z].*")) {
                        break;
                    }
                    continue;
                }
                String conjunct = m.group(1).replaceAll("\\d+: ", "").replaceAll("spark_", "").trim();
                String[] sides = conjunct.split(" = ", 2);
                conjuncts.add(sides.length == 2 && sides[0].compareTo(sides[1]) > 0
                        ? sides[1] + " = " + sides[0] : conjunct);
            }
            if (!conjuncts.isEmpty()) {
                Collections.sort(conjuncts);
                joins.add(String.join(" AND ", conjuncts));
            }
        }
        return joins;
    }

    @Test
    public void testQ24aJoinOrderIsTheNativeOne() throws Exception {
        List<String> nativeOrder = joinOrder(plan("native", Q24A));
        for (String mode : List.of("legacy", "ansi")) {
            String sparkPlan = plan(mode, Q24A);
            Assertions.assertTrue(sparkPlan.contains("spark_upper"), sparkPlan);
            List<String> sparkOrder = joinOrder(sparkPlan);
            Assertions.assertEquals(nativeOrder, sparkOrder, mode + " join order");
        }
    }

    @Test
    public void testQ1CorrelatedDecimalComparisonBecomesInnerJoin() throws Exception {
        // ctr_total_return > avg(ctr_total_return) * 1.2: the DECIMAL multiply runs inside spark_decimal_check,
        // which must still fold to NULL for a NULL operand so that the left outer join of the decorrelated
        // subquery becomes an inner join, as in the native dialect
        Assertions.assertFalse(plan("native", Q1).contains("OUTER JOIN"));
        for (String mode : List.of("legacy", "ansi")) {
            String sparkPlan = plan(mode, Q1);
            Assertions.assertTrue(sparkPlan.contains("spark_decimal_check"), sparkPlan);
            Assertions.assertFalse(sparkPlan.contains("LEFT OUTER JOIN"), mode + "\n" + sparkPlan);
        }
    }

    private static int count(String plan, String text) {
        return plan.split(Pattern.quote(text), -1).length - 1;
    }

    @Test
    public void testQ6DecimalMultiplyBySubqueryPlansTheSubqueryOnce() throws Exception {
        // 1.2 * (select avg(...) ...): the DECIMAL multiply must not copy the scalar subquery into a check, which
        // planned the decorrelated aggregate over item twice
        String nativePlan = plan("native", Q6);
        for (String mode : List.of("legacy", "ansi")) {
            String sparkPlan = plan(mode, Q6);
            Assertions.assertEquals(count(nativePlan, "TABLE: item"), count(sparkPlan, "TABLE: item"),
                    mode + "\n" + sparkPlan);
            Assertions.assertEquals(count(nativePlan, ":AGGREGATE"), count(sparkPlan, ":AGGREGATE"),
                    mode + "\n" + sparkPlan);
            Assertions.assertFalse(sparkPlan.contains("LEFT OUTER JOIN"), mode + "\n" + sparkPlan);
            Assertions.assertEquals(joinOrder(nativePlan), joinOrder(sparkPlan), mode + " join order");
        }
    }
}
