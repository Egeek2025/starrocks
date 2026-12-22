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

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

/**
 * An unqualified output column next to another output of the same name from elsewhere (v2 AS v1, v1) failed every
 * ORDER BY with "Column 'v1' is ambiguous": the transformation mapped the outputs into the ORDER BY scope by
 * resolving the column by its name among the outputs. It is mapped to its own output field. With
 * enable_strict_order_by off the outputs are deduplicated by name and the plan was and stays the same.
 * Columns of t0: 1: v1, 2: v2, 3: v3 (a), 4: v1, 5: v2, 6: v3 (b).
 */
public class OrderByDuplicateOutputNamesTest extends PlanTestBase {

    private static final String[][] CASES = {
            // ORDER BY the position of the column, ORDER BY a source column, a USING join with three outputs v1
            {"select v2 as v1, v1 from t0 order by 2", "OUTPUT EXPRS:2: v2 | 1: v1", "order by: <slot 1> 1: v1 ASC"},
            {"select v2 as v1, v1 from t0 order by v3", "OUTPUT EXPRS:2: v2 | 1: v1", "order by: <slot 3> 3: v3 ASC"},
            // the column before the alias of its name: ORDER BY 1 is the column, not the alias
            {"select v1, v2 as v1 from t0 order by 1 desc", "OUTPUT EXPRS:1: v1 | 2: v2", "order by: <slot 1> 1: v1 DESC"},
            {"select a.v2 as v1, b.v3 as v1, v1 from t0 a join t0 b using (v1) order by 3",
                    "OUTPUT EXPRS:2: v2 | 6: v3 | 1: v1", "order by: <slot 1> 1: v1 ASC"},
            // the merged column of FULL OUTER JOIN USING has no relation: its name alone is ambiguous
            {"select a.v2 as v1, v1 from t0 a full outer join t0 b using (v1) order by 2",
                    "OUTPUT EXPRS:2: v2 | 7: v1", "order by: <slot 7> 7: v1 ASC"},
    };

    @Test
    public void duplicateOutputNamesAreSorted() throws Exception {
        for (String[] c : CASES) {
            String plan = getFragmentPlan(c[0]);
            assertContains(plan, c[1], c[2]);
        }
    }

    @Test
    public void planIsTheSameWithoutStrictOrderBy() throws Exception {
        boolean strict = connectContext.getSessionVariable().isEnableStrictOrderBy();
        try {
            for (String[] c : CASES) {
                connectContext.getSessionVariable().setEnableStrictOrderBy(true);
                String strictPlan = getFragmentPlan(c[0]);
                connectContext.getSessionVariable().setEnableStrictOrderBy(false);
                Assertions.assertEquals(strictPlan, getFragmentPlan(c[0]), c[0]);
            }
        } finally {
            connectContext.getSessionVariable().setEnableStrictOrderBy(strict);
        }
    }

    @Test
    public void orderByAnAliasIsUnchanged() throws Exception {
        // the alias of a column wins over the source column of its name, as before
        assertContains(getFragmentPlan("select v2 as v1, v3 from t0 order by v1"), "order by: <slot 2> 2: v2 ASC");
        assertContains(getFragmentPlan("select v1, v2 as v3 from t0 order by v3"), "order by: <slot 2> 2: v2 ASC");
    }
}
