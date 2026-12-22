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
 * A subquery whose UNION, INTERSECT or EXCEPT has a branch that refers to an outer column is correlated. The set
 * operation dropped the correlation of its children, so the subquery was planned as an uncorrelated one with the
 * outer column left in a branch, and the statistics failed with "only found column statistics: ..., but missing
 * statistic of col". The optimizer cannot decorrelate through a set operation, so RelationTransformer reports the
 * subquery as not supported; a set operation without outer columns is still planned.
 */
public class SubqueryInSetOperationTest extends PlanTestBase {

    @Test
    public void correlatedSetOperationIsNotSupported() {
        String[] sqls = {
                "select * from t0 where exists (select v4 from t1 where v4 = v1 union select v7 from t2 where v7 = v1)",
                "select * from t0 where not exists (select v4 from t1 where v4 = v1 union all select v7 from t2)",
                "select * from t0 where exists (select v4 from t1 where v4 = v1 intersect select v7 from t2)",
                "select * from t0 where exists (select v4 from t1 where v4 = v1 except select v7 from t2)",
                "select * from t0 where v1 in (select v4 from t1 where v5 = v2 union all select v7 from t2)",
                "select v1, (select v4 from t1 where v5 = v2 union select v7 from t2 where v8 = v2) from t0",
        };
        for (String sql : sqls) {
            Exception e = Assertions.assertThrows(Exception.class, () -> getFragmentPlan(sql), sql);
            Assertions.assertTrue(e.getMessage().contains(
                    "Correlated subquery with UNION, INTERSECT or EXCEPT is not supported"),
                    sql + "\n" + e.getMessage());
        }
    }

    @Test
    public void uncorrelatedSetOperationIsPlanned() throws Exception {
        assertContains(getFragmentPlan("select * from t0 where exists (select v4 from t1 union select v7 from t2)"),
                "UNION");
        assertContains(getFragmentPlan("select * from t0 where v1 in (select v4 from t1 except select v7 from t2)"),
                "LEFT SEMI JOIN");
    }
}
