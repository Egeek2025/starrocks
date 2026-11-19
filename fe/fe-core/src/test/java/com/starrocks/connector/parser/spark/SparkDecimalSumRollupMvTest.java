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

import com.starrocks.sql.optimizer.rule.transformation.materialization.MVTestBase;
import com.starrocks.sql.plan.PlanTestBase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Batch 6 (batch6-sum.md R4): a Spark DECIMAL(p &lt;= 28) sum/avg is the native sum (and count), so the native
 * rollup rewrite of an aggregate materialized view answers a Spark dialect query at a coarser grain. Before batch 6
 * the query aggregated spark_sum/spark_avg, which no materialized view rewrite rule knows.
 */
public class SparkDecimalSumRollupMvTest extends MVTestBase {

    @BeforeAll
    public static void beforeClass() throws Exception {
        MVTestBase.beforeClass();
        starRocksAssert.withTable("CREATE TABLE `b6_sales` (\n"
                + "  `k1` int NULL,\n"
                + "  `k2` int NULL,\n"
                + "  `v` decimal(7, 2) NULL\n"
                + ") ENGINE=OLAP\n"
                + "DUPLICATE KEY(`k1`)\n"
                + "DISTRIBUTED BY HASH(`k1`) BUCKETS 1\n"
                + "PROPERTIES (\"replication_num\" = \"1\");");
    }

    @AfterEach
    public void resetDialect() {
        connectContext.getSessionVariable().setSqlDialect("StarRocks");
        connectContext.getSessionVariable().setSparkAnsiEnabled(false);
    }

    private String sparkPlan(String sql, boolean ansi) throws Exception {
        connectContext.getSessionVariable().setSqlDialect("spark");
        connectContext.getSessionVariable().setSparkAnsiEnabled(ansi);
        try {
            return getFragmentPlan(sql);
        } finally {
            connectContext.getSessionVariable().setSqlDialect("StarRocks");
        }
    }

    @Test
    public void testSparkSumAndAvgRollUpOnANativeMaterializedView() throws Exception {
        createAndRefreshMv("create materialized view b6_rollup_mv distributed by hash(k1) refresh manual as "
                + "select k1, k2, sum(v) s, count(v) c from b6_sales group by k1, k2");
        try {
            for (boolean ansi : new boolean[] {false, true}) {
                String sum = sparkPlan("select k1, sum(v) from b6_sales group by k1", ansi);
                PlanTestBase.assertContains(sum, "b6_rollup_mv");
                PlanTestBase.assertNotContains(sum, "spark_sum");
                String avg = sparkPlan("select k1, avg(v) from b6_sales group by k1", ansi);
                PlanTestBase.assertContains(avg, "b6_rollup_mv");
                PlanTestBase.assertNotContains(avg, "spark_avg");
                String all = sparkPlan("select sum(v), avg(v) from b6_sales", ansi);
                PlanTestBase.assertContains(all, "b6_rollup_mv");
            }
        } finally {
            dropMv("test", "b6_rollup_mv");
        }
    }
}
