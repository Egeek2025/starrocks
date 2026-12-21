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

import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

/**
 * A correlated scalar subquery with count and HAVING is NULL when the HAVING filters the group out, as the
 * subquery returns no row. The HAVING was a condition of the left join, so a filtered group became an unmatched row,
 * and the ifnull that gives count 0 on no rows made it 0. The HAVING is evaluated after the join on ifnull(count, 0)
 * instead: CASE WHEN having THEN value END (or the if() it is simplified to).
 */
public class ScalarSubqueryCountHavingTest extends PlanTestBase {

    private static List<String> linesWith(String plan, String token) {
        return Arrays.stream(plan.split("\n")).filter(l -> l.contains(token)).collect(Collectors.toList());
    }

    @Test
    public void havingIsEvaluatedOnTheCountAfterTheJoin() throws Exception {
        String[][] cases = {
                {"select v1, (select count(*) from t1 where v4 = v1 having count(*) >= 7) from t0", ">= 7"},
                {"select v1, (select count(v5) from t1 where v4 = v1 having sum(v6) > 9) from t0", "> 9"},
        };
        for (String[] c : cases) {
            String plan = getFragmentPlan(c[0]);
            List<String> having = linesWith(plan, c[1]);
            Assertions.assertFalse(having.isEmpty(), c[0] + "\n" + plan);
            for (String line : having) {
                // on ifnull(count, 0), not on the count of the join's right side
                Assertions.assertTrue(line.contains("ifnull"), c[0] + "\n" + plan);
            }
        }
    }

    @Test
    public void otherSubqueriesAreUnchanged() throws Exception {
        // no count in the value: max is NULL on no rows, the HAVING stays a condition of the join
        String plan = getFragmentPlan("select v1, (select max(v5) from t1 where v4 = v1 having count(*) >= 7) from t0");
        Assertions.assertFalse(linesWith(plan, ">= 7").isEmpty(), plan);
        Assertions.assertTrue(linesWith(plan, ">= 7").stream().noneMatch(l -> l.contains("ifnull")), plan);
        // no HAVING: ifnull(count, 0) alone
        plan = getFragmentPlan("select v1, (select count(*) from t1 where v4 = v1) from t0");
        assertContains(plan, "ifnull");
        assertNotContains(plan, "CASE WHEN");
        assertNotContains(plan, "if(");
    }
}
