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

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * OFFSET without LIMIT (Spark 3.4 and later) skips the first n rows (sr-fork-review b-fe-parser-analyzer.md P0-3).
 * Measured in README.md: {@code select s_store_sk from store offset 5} returned all 12 rows, and the plan had no
 * limit and no offset. The parser builds {@code LimitElement(offset = n, limit = -1)}, a state the StarRocks parser
 * never produces. Each test asserts on the optimized plan: the offset reaches a plan node, and no node limits the
 * rows to a small count (the local {@code limit + offset} of SplitLimitRule would be {@code -1 + n}).
 */
public class SparkOffsetTest extends SparkTestBase {

    private static final Pattern LIMIT = Pattern.compile("limit: (-?\\d+)");

    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
    }

    /** The plan applies offset {@code offset} and keeps every row after it. */
    private static void assertOffsetOnly(String sql, long offset) throws Exception {
        String plan = getFragmentPlan(sql);
        Assertions.assertTrue(plan.contains("offset: " + offset), "no offset " + offset + " in the plan of " + sql
                + "\n" + plan);
        Matcher limit = LIMIT.matcher(plan);
        while (limit.find()) {
            long value = Long.parseLong(limit.group(1));
            Assertions.assertTrue(value > Integer.MAX_VALUE,
                    "OFFSET without LIMIT must not limit the rows, but the plan of " + sql + " has limit: " + value
                            + "\n" + plan);
        }
    }

    @Test
    public void testOffsetWithoutOrderSkipsTheFirstRows() throws Exception {
        assertOffsetOnly("select v1 from t0 offset 5", 5);
    }

    @Test
    public void testOffsetAfterOrderBySkipsTheFirstRows() throws Exception {
        assertOffsetOnly("select v1 from t0 order by v1 offset 5", 5);
        assertOffsetOnly("select v1, v2 from t0 order by v2 desc, v1 offset 3", 3);
    }

    @Test
    public void testOffsetInASubqueryIsKept() throws Exception {
        // the ORDER BY of a subquery without LIMIT is removed; with an OFFSET it decides which rows are skipped
        assertOffsetOnly("select count(*) from (select v1 from t0 order by v1 offset 5) x", 5);
        assertOffsetOnly("select x.v1 from (select v1 from t0 offset 7) x join t1 on x.v1 = t1.v4", 7);
    }

    @Test
    public void testNestedOffsetsAddUp() throws Exception {
        // MergeLimitWithLimitRule adds the inner offset and the outer limit: the limit of an OFFSET without LIMIT
        // must leave room for it (Long.MAX_VALUE overflowed to a negative limit, an empty result)
        assertOffsetOnly("select v1 from (select v1 from t0 offset 3) x offset 2", 5);
        String plan = getFragmentPlan("select v1 from (select v1 from t0 offset 3) x limit 4");
        Assertions.assertTrue(plan.contains("offset: 3"), plan);
        Assertions.assertTrue(plan.contains("limit: 4"), plan);
    }

    @Test
    public void testLimitWithOffsetIsUnchanged() throws Exception {
        // the form that works today: a guard for the fix
        String plan = getFragmentPlan("select v1 from t0 order by v1 limit 10 offset 5");
        Assertions.assertTrue(plan.contains("offset: 5"), plan);
        Assertions.assertTrue(plan.contains("limit: 10"), plan);
    }
}
