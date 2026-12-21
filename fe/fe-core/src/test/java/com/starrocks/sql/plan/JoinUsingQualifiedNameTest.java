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
 * After a JOIN ... USING (k), the qualified names a.k and b.k are the columns of each side, as in PostgreSQL, MySQL
 * and Spark: a.k of a RIGHT JOIN and b.k of a LEFT JOIN are NULL where that side has no row, and both of a FULL OUTER
 * JOIN differ from the merged k. A qualified star b.* includes b.k, first. The unqualified k and * keep one merged
 * column. Only the merged column was kept, so the other side's b.k could not be resolved and b.* lacked k.
 * Columns of t0: 1..3 for a, 4..6 for b, 7..9 for c.
 */
public class JoinUsingQualifiedNameTest extends PlanTestBase {

    @Test
    public void qualifiedNamesAreTheColumnsOfEachSide() throws Exception {
        for (String join : new String[] {"join", "left join", "right join", "full outer join"}) {
            String plan = getFragmentPlan("select a.v1, b.v1 from t0 a " + join + " t0 b using (v1)");
            assertContains(plan, "OUTPUT EXPRS:1: v1 | 4: v1");
        }
        // the merged column next to the qualified ones
        assertContains(getFragmentPlan("select v1, a.v1, b.v1 from t0 a full outer join t0 b using (v1)"),
                "coalesce(1: v1, 4: v1)", "| 1: v1 | 4: v1");
        // a nested USING join keeps the replaced keys of the inner one
        assertContains(getFragmentPlan("select a.v1, b.v1, c.v1 from t0 a join t0 b using (v1) "
                + "left join t0 c using (v1)"), "OUTPUT EXPRS:1: v1 | 4: v1 | 7: v1");
        // a FULL OUTER JOIN after a LEFT JOIN: a.v1 is the column of a, not the merged one (Test 73 of
        // test_join_using_comprehensive recorded "Column 'agg.id' cannot be resolved"; Spark 4.2.0 returns the rows)
        assertContains(getFragmentPlan("select a.v1, b.v1, c.v1, v1 from t0 a left join t0 b using (v1) "
                + "full outer join t0 c using (v1)"),
                "OUTPUT EXPRS:1: v1 | 4: v1 | 7: v1 | ", "coalesce(1: v1, 7: v1)");
    }

    @Test
    public void qualifiedStarIncludesTheKeyFirst() throws Exception {
        assertContains(getFragmentPlan("select b.* from t0 a join t0 b using (v1)"),
                "OUTPUT EXPRS:4: v1 | 5: v2 | 6: v3");
        // the key first, then the other columns of b in order (Spark lists t2.* this way)
        assertContains(getFragmentPlan("select b.* from t0 a left join (select v3, v2, v1 from t0) b using (v1)"),
                "OUTPUT EXPRS:4: v1 | 6: v3 | 5: v2");
        assertContains(getFragmentPlan("select a.*, b.* from t0 a full outer join t0 b using (v1)"),
                "OUTPUT EXPRS:1: v1 | 2: v2 | 3: v3 | 4: v1 | 5: v2 | 6: v3");
        // the unqualified star has the merged key once
        assertContains(getFragmentPlan("select * from t0 a join t0 b using (v1)"),
                "OUTPUT EXPRS:1: v1 | 2: v2 | 3: v3 | 5: v2 | 6: v3");
        // a derived table of a qualified star has an ordinary column, which an unqualified name resolves
        assertContains(getFragmentPlan("select v1 from (select b.* from t0 a left join t0 b using (v1)) t"),
                "OUTPUT EXPRS:4: v1");
    }
}
