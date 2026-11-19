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

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.regex.Pattern;

/**
 * B1 of the 2026-11-11 review: {@code sum(DISTINCT ...)} / {@code avg(DISTINCT ...)} in the Spark dialect are
 * renamed to spark_sum / spark_avg, but the DISTINCT marker used to survive into a single-phase aggregate whose
 * backend implementation ignores it, so the values were silently not deduplicated. The plan must always carry
 * the deduplication explicitly (a dedup aggregation) and leave the Spark aggregate without DISTINCT.
 */
public class SparkDistinctAggregationTest extends SparkTestBase {

    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
    }

    private static final String DECIMAL_COLUMN = "cast(v1 as decimal(10, 2))";

    private static void assertDeduplicated(String sql, String... expectedFunctions) throws Exception {
        String plan = getFragmentPlan(sql);
        // An aggregate that still carries `DISTINCT` is not deduplicated by the backend.
        Assertions.assertFalse(plan.contains("DISTINCT"), "aggregate kept DISTINCT:\n" + plan);
        for (String function : expectedFunctions) {
            Assertions.assertTrue(plan.contains(function), "expected " + function + " in:\n" + plan);
        }
    }

    @Test
    public void testSumDistinctDecimalIsDeduplicated() throws Exception {
        assertDeduplicated("select sum(distinct " + DECIMAL_COLUMN + ") from t0", "spark_sum");
    }

    @Test
    public void testAvgDistinctDecimalIsDeduplicated() throws Exception {
        assertDeduplicated("select avg(distinct " + DECIMAL_COLUMN + ") from t0", "spark_avg");
    }

    @Test
    public void testMixedDistinctAggregatesAreDeduplicated() throws Exception {
        assertDeduplicated("select count(distinct " + DECIMAL_COLUMN + "), sum(distinct " + DECIMAL_COLUMN
                + "), avg(distinct " + DECIMAL_COLUMN + ") from t0", "spark_sum", "spark_avg");
    }

    @Test
    public void testDistinctWithGroupByIsDeduplicated() throws Exception {
        assertDeduplicated("select v2, sum(distinct " + DECIMAL_COLUMN + "), avg(distinct " + DECIMAL_COLUMN
                + ") from t0 group by v2", "spark_sum", "spark_avg");
    }

    @Test
    public void testSingleDistinctWithGroupByIsDeduplicated() throws Exception {
        // A single Spark DISTINCT aggregate never reaches the join loop that maps the grouping keys, so the
        // projection over the deduplicated plan used to reference the original group key id and fail while
        // computing statistics ("missing statistic of col").
        assertDeduplicated("select v2, sum(distinct " + DECIMAL_COLUMN + ") from t0 group by v2", "spark_sum");
    }

    @Test
    public void testSingleDistinctWithGroupByExpressionIsDeduplicated() throws Exception {
        assertDeduplicated("select v2 + 1, avg(distinct " + DECIMAL_COLUMN + ") from t0 group by v2 + 1",
                "spark_avg");
    }

    @Test
    public void testPlainAggregateIsUnchanged() throws Exception {
        // a non-distinct aggregate must not gain a dedup step (no grouping on the value). Since batch 6 the
        // DECIMAL(10, 2) sum, at most 28 digits, is the native sum with the check of the final value
        // (SparkNativeDecimalAggregates, audit-b6-sum.md R1), so the plan has no spark_sum
        String plan = getFragmentPlan("select sum(" + DECIMAL_COLUMN + ") from t0");
        Assertions.assertFalse(plan.contains("spark_sum"), plan);
        Assertions.assertTrue(plan.contains("spark_decimal_check(") && plan.contains("sum("), plan);
        // the EXPLAIN of a global aggregate prints an empty "group by: " (hpdev fe-ut-e1-green.log); a dedup
        // aggregation groups by the value, so a "group by: " followed by a column would be the extra step
        Assertions.assertFalse(Pattern.compile("group by: \\S").matcher(plan).find(), plan);
        // the DISTINCT form keeps spark_sum, deduplicated first (audit-b6-sum.md P2)
        assertDeduplicated("select sum(distinct " + DECIMAL_COLUMN + ") from t0", "spark_sum");
    }

    @Test
    public void testPercentileApproxDistinctIsDeduplicated() throws Exception {
        // N-I5 of the second 2026-11-11 review, measured on Spark 3.5.2: percentile_approx(DISTINCT x, 0.5) over
        // (1,1,2,2,3,3,100,100,100,100) is 2, and with the percentage array (0.25, 0.5, 0.75) and accuracy 100 it is
        // [1, 2, 3]; per group, k=1 over (1,1,5,5,5,9) is 5 and k=2 over (4,4,4,7) is 4. StarRocks rejected the
        // grouped form ("unsupported distinct agg functions ... in two phase agg"). The dedup aggregation runs
        // first and the percentage and accuracy are passed to the Spark aggregate unchanged.
        assertDeduplicated("select percentile_approx(distinct tc, 0.5) from tall", "spark_percentile_approx");
        assertDeduplicated("select td, percentile_approx(distinct tc, 0.5) from tall group by td",
                "spark_percentile_approx");
        assertDeduplicated("select percentile_approx(distinct tc, array(0.25, 0.5, 0.75), 100) from tall",
                "spark_percentile_approx", "100");
        assertDeduplicated("select td, percentile_approx(distinct tc, 0.5), sum(distinct "
                + "cast(td as decimal(10, 2))) from tall group by td", "spark_percentile_approx", "spark_sum");
        // the deduplication groups by the value: a group-by on tc below the Spark aggregate
        String plan = getFragmentPlan("select td, percentile_approx(distinct tc, 0.5) from tall group by td");
        Assertions.assertTrue(plan.contains("group by: ") && plan.contains("tc"), plan);
    }
}
