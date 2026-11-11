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
        // a non-distinct aggregate must not gain a dedup step
        String plan = getFragmentPlan("select sum(" + DECIMAL_COLUMN + ") from t0");
        Assertions.assertTrue(plan.contains("spark_sum"), plan);
    }
}
