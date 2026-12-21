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

import org.junit.jupiter.api.Test;

/**
 * ScalarApply2AnalyticRule rewrites a correlated scalar aggregate subquery over the rows of the outer block into a
 * window function. A HAVING of the subquery has no window form: the rewrite dropped it, so a group the HAVING filters
 * out (the subquery is NULL there) compared with the aggregate and kept rows that the query does not return. Such a
 * subquery is decorrelated as a join instead, which keeps the HAVING; one without HAVING is still rewritten.
 */
public class ScalarApply2AnalyticHavingTest extends PlanTestBase {
    private static final String OUTER = "select * from t0, t1 where t0.v1 = t1.v4 and t0.v2 < 5 and t1.v5 > 10 ";

    @Test
    public void subqueryWithHavingKeepsTheHaving() throws Exception {
        // the subquery and the condition of its HAVING in the plan
        String[][] cases = {
                {"having count(*) > 1", ": count > 1"},
                {"having min(v6) > 6", ": min > 6"},
        };
        for (String[] c : cases) {
            String plan = getFragmentPlan(OUTER
                    + "and t0.v3 < (select max(v6) from t1 where t0.v1 = t1.v4 and t1.v5 > 10 " + c[0] + ")");
            assertNotContains(plan, "ANALYTIC");
            assertContains(plan, c[1]);
        }
    }

    @Test
    public void subqueryWithoutHavingIsStillAWindow() throws Exception {
        String plan = getFragmentPlan(OUTER + "and t0.v3 < (select max(v6) from t1 where t0.v1 = t1.v4 and t1.v5 > 10)");
        assertContains(plan, "ANALYTIC", "functions: [, max(6: v6), ]", "partition by: 1: v1");
    }
}
