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

package com.starrocks.sql.plan;

import com.starrocks.connector.parser.spark.SparkTestBase;
import com.starrocks.qe.SessionVariableConstants.AggregationStage;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * N-I6 of the second 2026-11-11 review: a Spark dialect DISTINCT aggregate that reaches the physical plan with its
 * DISTINCT marker is rejected (decided 2026-11-11: Spark dialect only, an error). Over a constant UNION input,
 * count(DISTINCT x), sum(DISTINCT x) is a single phase aggregate whose backend ignores the marker: StarRocks
 * returned 3 / 4 where Spark 3.5.2 returns 2 / 3. The check reads the dialect of the call, never the session.
 * Batch 23 fixed that shape in the execution plan build for both dialects (audit-b23.md); the check stays.
 */
public class DistinctAggGuardTest extends SparkTestBase {
    private static final String UNREWRITTEN = "select count(distinct x), sum(distinct x) "
            + "from (select 1 x union all select 1 union all select 2) t";

    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
    }

    @Test
    public void testSparkDialectDeduplicatesSeveralDistinctCallsOfTheSinglePhase() throws Exception {
        // batch 23: the execution plan build rewrites every DISTINCT count/sum of the un-split aggregate, so the
        // constant UNION shape is deduplicated (Spark 2 / 3) instead of being rejected
        String plan = getFragmentPlan(UNREWRITTEN);
        assertDeduplicated(plan);
    }

    @Test
    public void testDefaultDialectDeduplicatesSeveralDistinctCallsOfTheSinglePhase() throws Exception {
        connectContext.getSessionVariable().setSqlDialect("StarRocks");
        try {
            assertDeduplicated(getFragmentPlan(UNREWRITTEN));
            // a non distinct aggregate next to them, and a grouped shape
            assertDeduplicated(getFragmentPlan("select count(distinct x), sum(distinct x), count(x) "
                    + "from (select 1 x union all select 1 union all select 2) t"));
            assertDeduplicated(getFragmentPlan("select y, count(distinct x), sum(distinct x) "
                    + "from (select 1 x, 1 y union all select 1, 1 union all select 2, 1) t group by y"));
        } finally {
            connectContext.getSessionVariable().setSqlDialect("spark");
        }
    }

    private static void assertDeduplicated(String plan) {
        Assertions.assertTrue(plan.contains("multi_distinct_count("), plan);
        Assertions.assertTrue(plan.contains("multi_distinct_sum("), plan);
        Assertions.assertFalse(plan.contains("count(DISTINCT") || plan.contains("sum(DISTINCT"), plan);
    }

    @Test
    public void testDefaultDialectViewIsNotRejectedInASparkSession() throws Exception {
        // the view body is re-parsed with the StarRocks grammar, so its calls carry no Spark marker
        connectContext.getSessionVariable().setSqlDialect("StarRocks");
        try {
            starRocksAssert.withView("create view v_distinct_guard as " + UNREWRITTEN.replace(
                    "select count(distinct x), sum(distinct x)", "select count(distinct x) c, sum(distinct x) s"));
        } finally {
            connectContext.getSessionVariable().setSqlDialect("spark");
        }
        String plan = getFragmentPlan("select * from v_distinct_guard");
        Assertions.assertTrue(plan.contains("count"), plan);
    }

    @Test
    public void testSingleDistinctCountAndSumInTheSinglePhaseShapePass() throws Exception {
        // The live single-tablet shortcut plans count(DISTINCT) as one "AGGREGATE (update finalize)" node that
        // still carries the DISTINCT marker; the execution plan build turns the single DISTINCT count/sum into
        // multi_distinct_count / multi_distinct_sum, which deduplicate in the backend. The unit test forces the
        // same single-phase shape with new_planner_agg_stage = ONE_STAGE.
        int previousStage = connectContext.getSessionVariable().getNewPlannerAggStage();
        connectContext.getSessionVariable().setNewPlanerAggStage(AggregationStage.ONE_STAGE.ordinal());
        try {
            String countPlan = getFragmentPlan("select count(distinct v1) from t0");
            Assertions.assertTrue(countPlan.contains("multi_distinct_count"), countPlan);
            String sumPlan = getFragmentPlan("select sum(distinct v1) from t0");
            Assertions.assertTrue(sumPlan.contains("multi_distinct_sum"), sumPlan);
            // a second, non distinct aggregate in the same node does not change the single DISTINCT rewrite
            getFragmentPlan("select count(distinct v1), min(v1) from t0");
            // the grouped single DISTINCT shape
            getFragmentPlan("select v2, count(distinct v1) from t0 group by v2");
        } finally {
            connectContext.getSessionVariable().setNewPlanerAggStage(previousStage);
        }
    }

    @Test
    public void testTwoDistinctCallsAreRewrittenWhenTheOneStageIsForced() throws Exception {
        // With new_planner_agg_stage = ONE_STAGE the multi distinct function rewrite fires (the two DISTINCT
        // calls share the same column), so even the constant UNION shape is deduplicated and must not be
        // rejected. The AUTO single-tablet shape is the one the first test covers.
        int previousStage = connectContext.getSessionVariable().getNewPlannerAggStage();
        connectContext.getSessionVariable().setNewPlanerAggStage(AggregationStage.ONE_STAGE.ordinal());
        try {
            String plan = getFragmentPlan(UNREWRITTEN);
            Assertions.assertTrue(plan.contains("multi_distinct_count"), plan);
            Assertions.assertTrue(plan.contains("multi_distinct_sum"), plan);
        } finally {
            connectContext.getSessionVariable().setNewPlanerAggStage(previousStage);
        }
    }

    @Test
    public void testRewrittenAndBackendDeduplicatedDistinctAggregatesPass() throws Exception {
        // no false positive in the Spark dialect: the rewrites remove DISTINCT, and array_agg / spark_collect_*
        // deduplicate in the backend (FunctionContext::get_is_distinct)
        for (String sql : new String[] {
                "select count(distinct v1) from t0",
                "select v2, count(distinct v1), sum(distinct v1) from t0 group by v2",
                "select count(distinct v1), count(distinct v2) from t0",
                "select count(distinct v1, v2) from t0",
                "select avg(distinct v1) from t0",
                "select sum(distinct cast(v1 as decimal(10, 2))) from t0",
                "select percentile_approx(distinct v1, 0.5) from t0",
                "select array_agg(distinct v1) from t0",
                "select v2, array_agg(distinct v1) from t0 group by v2",
                "select collect_set(v1) from t0",
                "select count(distinct v1) over (partition by v2) from t0"}) {
            getFragmentPlan(sql);
        }
    }
}
