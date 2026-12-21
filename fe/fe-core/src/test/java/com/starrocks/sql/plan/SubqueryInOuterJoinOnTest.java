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
 * An IN/EXISTS subquery in the ON clause that refers to the side whose rows an outer or anti join keeps must not
 * filter that side: x LEFT JOIN y ON x1 = y1 AND x1 IN (SELECT z1 FROM z) keeps every row of x (y is NULL where the
 * condition fails). It was planned as a LEFT SEMI JOIN of x and z below the outer join, which dropped the rows of x
 * whose x1 is not in z. A subquery of the other side still filters that side.
 */
public class SubqueryInOuterJoinOnTest extends PlanTestBase {

    private static void assertNoFilterOfTheKeptSide(String plan, String sql) {
        Assertions.assertFalse(plan.contains("LEFT SEMI JOIN") || plan.contains("RIGHT SEMI JOIN")
                || plan.contains("LEFT ANTI JOIN") || plan.contains("RIGHT ANTI JOIN"), sql + "\n" + plan);
    }

    @Test
    public void subqueryOfTheKeptSideIsNotAFilter() throws Exception {
        String[] sqls = {
                "select * from t0 left join t1 on v1 = v4 and v1 in (select v7 from t2)",
                "select * from t0 left join t1 on v1 = v4 and v2 not in (select v7 from t2)",
                "select * from t0 left join t1 on v1 = v4 and exists (select v7 from t2 where v7 = v1)",
                "select * from t0 right join t1 on v1 = v4 and v5 in (select v7 from t2)",
        };
        for (String sql : sqls) {
            assertNoFilterOfTheKeptSide(getFragmentPlan(sql), sql);
        }
    }

    @Test
    public void subqueryOfTheOtherSideStillFilters() throws Exception {
        String sql = "select * from t0 left join t1 on v1 = v4 and v5 in (select v7 from t2)";
        assertContains(getFragmentPlan(sql), "LEFT SEMI JOIN");
        sql = "select * from t0 join t1 on v1 = v4 and v1 in (select v7 from t2)";
        assertContains(getFragmentPlan(sql), "LEFT SEMI JOIN");
    }
}
