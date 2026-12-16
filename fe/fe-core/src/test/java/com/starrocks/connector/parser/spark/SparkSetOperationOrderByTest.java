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

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Phase 2 batch 23 item 4 (handbook/plans/active/2026-11-12-spark42-alignment/drafts-p2/batch23-views.md,
 * audit-b23.md section 1): the ORDER BY of a set operation is analyzed by {@code QueryAnalyzer.analyzeOrderByClause},
 * which dropped the node returned by the expression analysis. A Spark rewrite that replaces the root of the item
 * ({@code x / 2} is spark_divide, {@code x % 3} spark_remainder, {@code d + 1} days_add) left the unvisited original
 * in the ORDER BY, and the statement failed with "slot type shouldn't be invalid" (measured on the cluster, build of
 * 2026-12-16). Spark 3.5.2 and 4.2.0 order these queries (b23 evidence). The native dialect keeps its plans.
 * tall: ta varchar, tb smallint, tc int, td bigint, te float, tf double, th datetime, ti date, tj decimal(9, 3).
 */
public class SparkSetOperationOrderByTest extends SparkTestBase {
    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
    }

    @AfterEach
    public void resetSession() {
        connectContext.getSessionVariable().setSqlDialect("spark");
        connectContext.getSessionVariable().setSparkVersion("3.5");
    }

    private static String sparkPlan(String sql) throws Exception {
        connectContext.getSessionVariable().setSqlDialect("spark");
        return getFragmentPlan(sql);
    }

    private static String nativePlan(String sql) throws Exception {
        connectContext.getSessionVariable().setSqlDialect("starrocks");
        try {
            return getFragmentPlan(sql);
        } finally {
            connectContext.getSessionVariable().setSqlDialect("spark");
        }
    }

    private static void assertContains(String plan, String... parts) {
        for (String part : parts) {
            Assertions.assertTrue(plan.contains(part), part + " missing in\n" + plan);
        }
    }

    /** UNION, INTERSECT and EXCEPT order by the replaced root, in both Spark versions. */
    @Test
    public void testTheOrderByOfASetOperationKeepsTheRewrite() throws Exception {
        for (String version : new String[] {"3.5", "4.2"}) {
            connectContext.getSessionVariable().setSparkVersion(version);
            assertContains(sparkPlan("select tc from tall union select tc from tall order by tc / 2"),
                    "spark_divide(");
            assertContains(sparkPlan("select tc from tall intersect select tc from tall order by tc % 3"),
                    "spark_remainder(");
            assertContains(sparkPlan("select ti from tall except select ti from tall order by ti + 1"),
                    "days_add(");
            // a parenthesized set operation with its own ORDER BY outside the parentheses
            assertContains(sparkPlan("(select tc from tall union select tc from tall) order by tc / 2"),
                    "spark_divide(");
        }
    }

    /**
     * The same defect in the keys of ROLLUP, CUBE and GROUPING SETS (SelectAnalyzer#rewriteGroupByAlias, audit-b23.md
     * 1.4): the key kept the unanalyzed original and the select item spark_divide(..) "must be an aggregate expression
     * or appear in GROUP BY clause" (measured on the cluster).
     */
    @Test
    public void testRollupCubeAndGroupingSetsKeysKeepTheRewrite() throws Exception {
        assertContains(sparkPlan("select tc / 2 k, count(*) n from tall group by rollup(tc / 2)"), "spark_divide(");
        assertContains(sparkPlan("select tc % 2 k, count(*) n from tall group by cube(tc % 2)"), "spark_remainder(");
        assertContains(sparkPlan("select tc % 2 k, count(*) n from tall group by grouping sets ((tc % 2), ())"),
                "spark_remainder(");
    }

    /** An ORDER BY that is not replaced, an ordinal and the native dialect are unchanged. */
    @Test
    public void testOtherOrderByItemsAreUnchanged() throws Exception {
        assertContains(sparkPlan("select tc from tall union select tc from tall order by tc"), "order by:");
        assertContains(sparkPlan("select tc, ta from tall union select tc, ta from tall order by 2"), "order by:");
        String nativeDivide = nativePlan("select tc from tall union select tc from tall order by tc / 2");
        Assertions.assertFalse(nativeDivide.contains("spark_divide("), nativeDivide);
    }
}
