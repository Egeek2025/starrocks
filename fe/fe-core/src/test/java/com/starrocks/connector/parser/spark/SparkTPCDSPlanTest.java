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

    // spark-sql-perf tpcds_2_4/q4.sql (the text of cycle/sql/sum/q4.sql in the batch 6 drafts)
    private static final String Q4 = "WITH year_total AS (\n"
            + " SELECT c_customer_id customer_id,\n"
            + "        c_first_name customer_first_name,\n"
            + "        c_last_name customer_last_name,\n"
            + "        c_preferred_cust_flag customer_preferred_cust_flag,\n"
            + "        c_birth_country customer_birth_country,\n"
            + "        c_login customer_login,\n"
            + "        c_email_address customer_email_address,\n"
            + "        d_year dyear,\n"
            + "       "
            + " sum(((ss_ext_list_price-ss_ext_wholesale_cost-ss_ext_discount_amt)+ss_ext_sales_price)/2)"
            + " year_total,\n"
            + "        's' sale_type\n"
            + " FROM customer, store_sales, date_dim\n"
            + " WHERE c_customer_sk = ss_customer_sk AND ss_sold_date_sk = d_date_sk\n"
            + " GROUP BY c_customer_id,\n"
            + "          c_first_name,\n"
            + "          c_last_name,\n"
            + "          c_preferred_cust_flag,\n"
            + "          c_birth_country,\n"
            + "          c_login,\n"
            + "          c_email_address,\n"
            + "          d_year\n"
            + " UNION ALL\n"
            + " SELECT c_customer_id customer_id,\n"
            + "        c_first_name customer_first_name,\n"
            + "        c_last_name customer_last_name,\n"
            + "        c_preferred_cust_flag customer_preferred_cust_flag,\n"
            + "        c_birth_country customer_birth_country,\n"
            + "        c_login customer_login,\n"
            + "        c_email_address customer_email_address,\n"
            + "        d_year dyear,\n"
            + "       "
            + " sum((((cs_ext_list_price-cs_ext_wholesale_cost-cs_ext_discount_amt)+cs_ext_sales_price)"
            + "/2) ) year_total,\n"
            + "        'c' sale_type\n"
            + " FROM customer, catalog_sales, date_dim\n"
            + " WHERE c_customer_sk = cs_bill_customer_sk AND cs_sold_date_sk = d_date_sk\n"
            + " GROUP BY c_customer_id,\n"
            + "          c_first_name,\n"
            + "          c_last_name,\n"
            + "          c_preferred_cust_flag,\n"
            + "          c_birth_country,\n"
            + "          c_login,\n"
            + "          c_email_address,\n"
            + "          d_year\n"
            + " UNION ALL\n"
            + " SELECT c_customer_id customer_id\n"
            + "       ,c_first_name customer_first_name\n"
            + "       ,c_last_name customer_last_name\n"
            + "       ,c_preferred_cust_flag customer_preferred_cust_flag\n"
            + "       ,c_birth_country customer_birth_country\n"
            + "       ,c_login customer_login\n"
            + "       ,c_email_address customer_email_address\n"
            + "       ,d_year dyear\n"
            + "      "
            + " ,sum((((ws_ext_list_price-ws_ext_wholesale_cost-ws_ext_discount_amt)+ws_ext_sales_price)"
            + "/2) ) year_total\n"
            + "       ,'w' sale_type\n"
            + " FROM customer, web_sales, date_dim\n"
            + " WHERE c_customer_sk = ws_bill_customer_sk AND ws_sold_date_sk = d_date_sk\n"
            + " GROUP BY c_customer_id,\n"
            + "          c_first_name,\n"
            + "          c_last_name,\n"
            + "          c_preferred_cust_flag,\n"
            + "          c_birth_country,\n"
            + "          c_login,\n"
            + "          c_email_address,\n"
            + "          d_year)\n"
            + " SELECT\n"
            + "   t_s_secyear.customer_id,\n"
            + "   t_s_secyear.customer_first_name,\n"
            + "   t_s_secyear.customer_last_name,\n"
            + "   t_s_secyear.customer_preferred_cust_flag\n"
            + " FROM year_total t_s_firstyear, year_total t_s_secyear, year_total t_c_firstyear,\n"
            + "      year_total t_c_secyear, year_total t_w_firstyear, year_total t_w_secyear\n"
            + " WHERE t_s_secyear.customer_id = t_s_firstyear.customer_id\n"
            + "   and t_s_firstyear.customer_id = t_c_secyear.customer_id\n"
            + "   and t_s_firstyear.customer_id = t_c_firstyear.customer_id\n"
            + "   and t_s_firstyear.customer_id = t_w_firstyear.customer_id\n"
            + "   and t_s_firstyear.customer_id = t_w_secyear.customer_id\n"
            + "   and t_s_firstyear.sale_type = 's'\n"
            + "   and t_c_firstyear.sale_type = 'c'\n"
            + "   and t_w_firstyear.sale_type = 'w'\n"
            + "   and t_s_secyear.sale_type = 's'\n"
            + "   and t_c_secyear.sale_type = 'c'\n"
            + "   and t_w_secyear.sale_type = 'w'\n"
            + "   and t_s_firstyear.dyear = 2001\n"
            + "   and t_s_secyear.dyear = 2001+1\n"
            + "   and t_c_firstyear.dyear = 2001\n"
            + "   and t_c_secyear.dyear = 2001+1\n"
            + "   and t_w_firstyear.dyear = 2001\n"
            + "   and t_w_secyear.dyear = 2001+1\n"
            + "   and t_s_firstyear.year_total > 0\n"
            + "   and t_c_firstyear.year_total > 0\n"
            + "   and t_w_firstyear.year_total > 0\n"
            + "   and case when t_c_firstyear.year_total > 0 then t_c_secyear.year_total /"
            + " t_c_firstyear.year_total else null end\n"
            + "           > case when t_s_firstyear.year_total > 0 then t_s_secyear.year_total /"
            + " t_s_firstyear.year_total else null end\n"
            + "   and case when t_c_firstyear.year_total > 0 then t_c_secyear.year_total /"
            + " t_c_firstyear.year_total else null end\n"
            + "           > case when t_w_firstyear.year_total > 0 then t_w_secyear.year_total /"
            + " t_w_firstyear.year_total else null end\n"
            + " ORDER BY\n"
            + "   t_s_secyear.customer_id,\n"
            + "   t_s_secyear.customer_first_name,\n"
            + "   t_s_secyear.customer_last_name,\n"
            + "   t_s_secyear.customer_preferred_cust_flag\n"
            + " LIMIT 100";

    // spark-sql-perf tpcds_2_4/q11.sql (the text of cycle/sql/sum/q11.sql in the batch 6 drafts)
    private static final String Q11 = " with year_total as (\n"
            + " select c_customer_id customer_id\n"
            + "       ,c_first_name customer_first_name\n"
            + "       ,c_last_name customer_last_name\n"
            + "       ,c_preferred_cust_flag customer_preferred_cust_flag\n"
            + "       ,c_birth_country customer_birth_country\n"
            + "       ,c_login customer_login\n"
            + "       ,c_email_address customer_email_address\n"
            + "       ,d_year dyear\n"
            + "       ,sum(ss_ext_list_price-ss_ext_discount_amt) year_total\n"
            + "       ,'s' sale_type\n"
            + " from customer, store_sales, date_dim\n"
            + " where c_customer_sk = ss_customer_sk\n"
            + "   and ss_sold_date_sk = d_date_sk\n"
            + " group by c_customer_id\n"
            + "         ,c_first_name\n"
            + "         ,c_last_name\n"
            + "         ,c_preferred_cust_flag\n"
            + "         ,c_birth_country\n"
            + "         ,c_login\n"
            + "         ,c_email_address\n"
            + "         ,d_year\n"
            + " union all\n"
            + " select c_customer_id customer_id\n"
            + "       ,c_first_name customer_first_name\n"
            + "       ,c_last_name customer_last_name\n"
            + "       ,c_preferred_cust_flag customer_preferred_cust_flag\n"
            + "       ,c_birth_country customer_birth_country\n"
            + "       ,c_login customer_login\n"
            + "       ,c_email_address customer_email_address\n"
            + "       ,d_year dyear\n"
            + "       ,sum(ws_ext_list_price-ws_ext_discount_amt) year_total\n"
            + "       ,'w' sale_type\n"
            + " from customer, web_sales, date_dim\n"
            + " where c_customer_sk = ws_bill_customer_sk\n"
            + "   and ws_sold_date_sk = d_date_sk\n"
            + " group by\n"
            + "    c_customer_id, c_first_name, c_last_name, c_preferred_cust_flag, c_birth_country,\n"
            + "    c_login, c_email_address, d_year)\n"
            + " select\n"
            + "    t_s_secyear.customer_id\n"
            + "   ,t_s_secyear.customer_first_name\n"
            + "   ,t_s_secyear.customer_last_name\n"
            + "   ,t_s_secyear.customer_preferred_cust_flag\n"
            + " from year_total t_s_firstyear\n"
            + "     ,year_total t_s_secyear\n"
            + "     ,year_total t_w_firstyear\n"
            + "     ,year_total t_w_secyear\n"
            + " where t_s_secyear.customer_id = t_s_firstyear.customer_id\n"
            + "         and t_s_firstyear.customer_id = t_w_secyear.customer_id\n"
            + "         and t_s_firstyear.customer_id = t_w_firstyear.customer_id\n"
            + "         and t_s_firstyear.sale_type = 's'\n"
            + "         and t_w_firstyear.sale_type = 'w'\n"
            + "         and t_s_secyear.sale_type = 's'\n"
            + "         and t_w_secyear.sale_type = 'w'\n"
            + "         and t_s_firstyear.dyear = 2001\n"
            + "         and t_s_secyear.dyear = 2001+1\n"
            + "         and t_w_firstyear.dyear = 2001\n"
            + "         and t_w_secyear.dyear = 2001+1\n"
            + "         and t_s_firstyear.year_total > 0\n"
            + "         and t_w_firstyear.year_total > 0\n"
            + "         and case when t_w_firstyear.year_total > 0 then t_w_secyear.year_total /"
            + " t_w_firstyear.year_total else 0.0 end\n"
            + "             > case when t_s_firstyear.year_total > 0 then t_s_secyear.year_total /"
            + " t_s_firstyear.year_total else 0.0 end\n"
            + " order by\n"
            + "         t_s_secyear.customer_id\n"
            + "         ,t_s_secyear.customer_first_name\n"
            + "         ,t_s_secyear.customer_last_name\n"
            + "         ,\n"
            + "t_s_secyear.customer_preferred_cust_flag\n"
            + " LIMIT 100";

    // spark-sql-perf tpcds_2_4/q59.sql (the text of cycle/sql/sum/q59.sql in the batch 6 drafts)
    private static final String Q59 = " with wss as\n"
            + " (select d_week_seq,\n"
            + "        ss_store_sk,\n"
            + "        sum(case when (d_day_name='Sunday') then ss_sales_price else null end) sun_sales,\n"
            + "        sum(case when (d_day_name='Monday') then ss_sales_price else null end) mon_sales,\n"
            + "        sum(case when (d_day_name='Tuesday') then ss_sales_price else  null end)"
            + " tue_sales,\n"
            + "        sum(case when (d_day_name='Wednesday') then ss_sales_price else null end)"
            + " wed_sales,\n"
            + "        sum(case when (d_day_name='Thursday') then ss_sales_price else null end)"
            + " thu_sales,\n"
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

    private static final Pattern EQ_CONJUNCT = Pattern.compile("equal join conjunct: (.*)");

    /** A plan node header, as in plan-audit/compare.py: {@code 3:AGGREGATE (merge finalize)}, {@code 5:EXCHANGE}. */
    private static final Pattern NODE =
            Pattern.compile("^\\s*(?:\\|[\\s|-]*)?(\\d+):([A-Z][A-Za-z\\- ]*(?:\\([^)]*\\))?)\\s*$");

    @AfterEach
    public void resetDialect() {
        connectContext.getSessionVariable().setSqlDialect("StarRocks");
    }

    private String plan(String mode, String sql) throws Exception {
        return plan(mode, sql, connectContext.getSessionVariable().getCboPushDownAggregateMode());
    }

    private String plan(String mode, String sql, int pushDownAggregateMode) throws Exception {
        SessionVariable sv = connectContext.getSessionVariable();
        int previousPushDown = sv.getCboPushDownAggregateMode();
        sv.setCboPushDownAggregateMode(pushDownAggregateMode);
        try {
            return planInDialect(mode, sql);
        } finally {
            sv.setCboPushDownAggregateMode(previousPushDown);
        }
    }

    private String planInDialect(String mode, String sql) throws Exception {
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

    /** The AGGREGATE nodes of a plan, each with its output and group by lines, for the failure messages. */
    private static String aggregateNodes(String plan) {
        StringBuilder nodes = new StringBuilder();
        String[] lines = plan.split("\n");
        for (int i = 0; i < lines.length; i++) {
            if (!lines[i].contains(":AGGREGATE")) {
                continue;
            }
            nodes.append(lines[i].trim()).append('\n');
            for (int j = i + 1; j < lines.length && j < i + 4; j++) {
                String line = lines[j].trim();
                if (line.contains("output: ") || line.contains("group by: ")) {
                    nodes.append("    ").append(line).append('\n');
                }
            }
        }
        return nodes.toString();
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

    /**
     * The plan skeleton: the node kinds in plan order, without the Project, Decode and exchange nodes (where the
     * projections and the distribution land is not what batch 6 is about), each scan with its table.
     */
    private static List<String> skeleton(String plan) {
        List<String> nodes = new ArrayList<>();
        String[] lines = plan.split("\n");
        for (int i = 0; i < lines.length; i++) {
            Matcher m = NODE.matcher(lines[i]);
            if (!m.find()) {
                continue;
            }
            String kind = m.group(2).trim();
            if (kind.equals("Project") || kind.equals("Decode") || kind.endsWith("EXCHANGE")) {
                continue;
            }
            if (kind.equals("OlapScanNode")) {
                for (int j = i + 1; j < lines.length && j < i + 4; j++) {
                    int table = lines[j].indexOf("TABLE: ");
                    if (table >= 0) {
                        kind = kind + " " + lines[j].substring(table + "TABLE: ".length()).trim();
                        break;
                    }
                }
            }
            nodes.add(kind);
        }
        return nodes;
    }

    /**
     * Batch 6 (batch6-sum.md section 3): the DECIMAL(7, 2) sums of q4, q11 and q59 are native sums in the Spark
     * dialect, so the aggregate push down below the joins gives the native plan. The mode -1 measurement
     * (sum-pushdown/options.md section 0) is the reason: q59 took 1.7s natively and 5.4s as spark_sum. The statistics
     * of the 1T test base make the automatic mode keep the aggregate above the join for q59 (plan-audit/ut-after), so
     * the pushed down shape is pinned with cbo_push_down_aggregate_mode = 1 as well; spark_sum is not on the list of
     * the push down rule (PushDownAggregateCollector.WHITE_FNS), so before batch 6 the Spark plans kept the aggregate
     * above the join there. The sum arguments of q4 and q11 are DECIMAL + - of the exact type (spark_decimal_check)
     * and, for q4, its division by the constant 2: the guard of a raising argument (audit-b6-sum.md P4) exempts
     * them (P7), so ANSI has the native shape as well; the q59 argument is a CASE of a column.
     */
    private void assertNativeAggregateShape(String name, String sql, List<String> nativeModes) throws Exception {
        for (int pushDown : new int[] {0, 1}) {
            String nativePlan = plan("native", sql, pushDown);
            List<String> nativeSkeleton = skeleton(nativePlan);
            String nativeAggregates = aggregateNodes(nativePlan);
            System.out.println(name + " native push down " + pushDown + "\n" + nativeAggregates);
            for (String mode : nativeModes) {
                String sparkPlan = plan(mode, sql, pushDown);
                String sparkAggregates = aggregateNodes(sparkPlan);
                System.out.println(name + " " + mode + " push down " + pushDown + "\n" + sparkAggregates);
                String header = name + " " + mode + " push down " + pushDown + "\nnative aggregates:\n"
                        + nativeAggregates + "\n" + mode + " aggregates:\n" + sparkAggregates;
                Assertions.assertFalse(sparkPlan.contains("spark_sum"), header + "\n" + sparkPlan);
                // the CTE of q4 and q11 is reused natively: an inlined CTE repeats the aggregates per consumer
                Assertions.assertEquals(count(nativePlan, "MultiCastDataSinks"), count(sparkPlan, "MultiCastDataSinks"),
                        header + "\n" + sparkPlan);
                Assertions.assertEquals(count(nativePlan, ":AGGREGATE"), count(sparkPlan, ":AGGREGATE"),
                        header + "\n" + sparkPlan);
                Assertions.assertEquals(nativeSkeleton, skeleton(sparkPlan),
                        name + " " + mode + " push down " + pushDown + "\n" + sparkPlan);
            }
        }
    }

    @Test
    public void testQ4DecimalSumIsPushedDownLikeTheNativeOne() throws Exception {
        // the ANSI argument is exact DECIMAL arithmetic (a division by the constant 2 for q4), exempt from the
        // guard (audit-b6-sum.md P7), so both modes have the native shape
        assertNativeAggregateShape("q4", Q4, List.of("legacy", "ansi"));
    }

    @Test
    public void testQ11DecimalSumIsPushedDownLikeTheNativeOne() throws Exception {
        // the ANSI argument is exact DECIMAL arithmetic (a division by the constant 2 for q4), exempt from the
        // guard (audit-b6-sum.md P7), so both modes have the native shape
        assertNativeAggregateShape("q11", Q11, List.of("legacy", "ansi"));
    }

    @Test
    public void testQ59DecimalSumIsPushedDownLikeTheNativeOne() throws Exception {
        assertNativeAggregateShape("q59", Q59, List.of("legacy", "ansi"));
        // the forced push down puts an aggregate directly over the store_sales scan, in both dialects (the native
        // plan of SF100 on hpdev has the same shape with the automatic mode, sum-pushdown/options.md section 0)
        for (String mode : List.of("native", "legacy", "ansi")) {
            List<String> forced = skeleton(plan(mode, Q59, 1));
            int scan = forced.indexOf("OlapScanNode store_sales");
            Assertions.assertTrue(scan > 0 && forced.get(scan - 1).startsWith("AGGREGATE"), mode + " " + forced);
        }
    }

    @Test
    public void testQ24bJoinOrderIsTheNativeOne() throws Exception {
        // q24b differs from q24a only in the color; its avg(netpaid) over a DECIMAL(17, 2) is the native
        // sum / count of batch 6 now, and the join order stays the native one
        String q24b = Q24A.replace("i_color = 'pale'", "i_color = 'chiffon'");
        List<String> nativeOrder = joinOrder(plan("native", q24b));
        for (String mode : List.of("legacy", "ansi")) {
            String sparkPlan = plan(mode, q24b);
            Assertions.assertEquals(nativeOrder, joinOrder(sparkPlan), mode + " join order");
        }
    }
}
