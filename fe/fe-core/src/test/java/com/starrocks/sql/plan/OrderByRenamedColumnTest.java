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

import com.starrocks.sql.analyzer.AstToSQLBuilder;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.utframe.UtFrameUtils;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

/**
 * A column renamed to the name of another column of its relation: in "select v2 as v1 from t0 order by t0.v1" the
 * qualified name t0.v1 is the column of the table and the plain v1 is the alias. ORDER BY t0.v1 was ordered by v2, and
 * the plain v1 by the column v1 where the block has that column under another name or as a grouping key.
 * Columns of t0: 1: v1, 2: v2, 3: v3 (a), 4: v1, 5: v2, 6: v3 (b).
 */
public class OrderByRenamedColumnTest extends PlanTestBase {

    private void assertOrderBy(String sql, String output, String key) throws Exception {
        String plan = getFragmentPlan(sql);
        assertContains(plan, "OUTPUT EXPRS:" + output + "\n", "order by: " + key + "\n");
    }

    private void assertFails(String sql, String message) {
        Exception e = Assertions.assertThrows(Exception.class, () -> getFragmentPlan(sql), sql);
        Assertions.assertTrue(e.getMessage().contains(message), e.getMessage());
    }

    @Test
    public void qualifiedNameIsTheColumn() throws Exception {
        assertOrderBy("select t0.v2 as v1 from t0 order by t0.v1", "2: v2", "<slot 1> 1: v1 ASC");
        assertOrderBy("select v2 as v1 from t0 order by t0.v1 limit 1", "2: v2", "<slot 1> 1: v1 ASC");
        assertOrderBy("select v2 as V1 from t0 order by test.t0.v1 desc", "2: v2", "<slot 1> 1: v1 DESC");
        assertOrderBy("select *, v2 as v1 from t0 order by t0.v1", "1: v1 | 2: v2 | 3: v3 | 2: v2",
                "<slot 1> 1: v1 ASC");
        assertOrderBy("with t as (select v1, v2 from t0) select t.v2 as v1 from t order by t.v1", "2: v2",
                "<slot 1> 1: v1 ASC");
        assertContains(getFragmentPlan("select v2 as v1 from t0 order by t0.v1 + 0"), "1: v1 + 0");
        // two columns that swap their names
        assertOrderBy("select v2 as v1, v1 as v2 from t0 order by t0.v1", "2: v2 | 1: v1", "<slot 1> 1: v1 ASC");
        assertOrderBy("select v2 as v1, v1 as v2 from t0 order by all", "2: v2 | 1: v1",
                "<slot 2> 2: v2 ASC, <slot 1> 1: v1 ASC");
        // the column is an item too: this failed with "Column 'v1' is ambiguous"
        assertOrderBy("select v2 as v1, v1 from t0 order by t0.v1", "2: v2 | 1: v1", "<slot 1> 1: v1 ASC");
    }

    @Test
    public void qualifiedNameOfAJoin() throws Exception {
        assertOrderBy("select a.v2 as v1 from t0 a join t0 b using (v1) order by a.v1", "2: v2", "<slot 1> 1: v1 ASC");
        assertOrderBy("select b.v3 as v1 from t0 a join t0 b using (v1) order by b.v1", "6: v3", "<slot 4> 4: v1 ASC");
        assertOrderBy("select a.v2 as v1 from t0 a full outer join t0 b using (v1) order by a.v1", "2: v2",
                "<slot 1> 1: v1 ASC");
        // the column of the other table
        assertOrderBy("select a.v2 as v1 from t0 a join t0 b on a.v1 = b.v1 order by b.v1", "2: v2",
                "<slot 4> 4: v1 ASC");
    }

    @Test
    public void plainNameIsTheAlias() throws Exception {
        assertOrderBy("select v2 as v1 from t0 order by v1", "2: v2", "<slot 2> 2: v2 ASC");
        // ordered by the column v1 before: it is in the block under another name, or a grouping key
        assertOrderBy("select v2 as v1, v1 as x from t0 order by v1", "2: v2 | 1: v1", "<slot 2> 2: v2 ASC");
        assertOrderBy("select v2 as v1, v3 from t0 group by t0.v1, v2, v3 order by t0.v1", "2: v2 | 3: v3",
                "<slot 1> 1: v1 ASC");
        assertOrderBy("select v2 as v1, v3 from t0 group by t0.v1, v2, v3 order by v1", "2: v2 | 3: v3",
                "<slot 2> 2: v2 ASC");
        assertOrderBy("select a.v2 as v1, count(*) from t0 a full outer join t0 b using (v1) group by a.v2, v1 "
                + "order by v1", "2: v2 | 8: count", "<slot 2> 2: v2 ASC");
    }

    @Test
    public void otherOutputsAreUnchanged() throws Exception {
        // t0 has no column z: t0.z is the alias
        assertOrderBy("select t0.v2 as z from t0 order by t0.z", "2: v2", "<slot 2> 2: v2 ASC");
        assertOrderBy("select v2 as v1, v1 as x from t0 order by t0.v1", "2: v2 | 1: v1", "<slot 1> 1: v1 ASC");
        assertOrderBy("select v1 as x, v2 as v1 from t0 order by t0.v1", "1: v1 | 2: v2", "<slot 1> 1: v1 ASC");
        assertOrderBy("select v2 + 0 as v1 from t0 order by t0.v1", "4: expr", "<slot 1> 1: v1 ASC");
        assertOrderBy("select v1 as x, sum(v2) as v1 from t0 group by t0.v1 order by t0.v1", "1: v1 | 4: sum",
                "<slot 1> 1: v1 ASC");
        // DISTINCT orders by the select list only
        assertOrderBy("select distinct v2 as v1 from t0 order by t0.v1", "2: v2", "<slot 2> 2: v2 ASC");
    }

    @Test
    public void columnThatIsNoGroupingKeyFails() {
        // it was ordered by the alias; with any other alias it always failed
        String message = "must be an aggregate expression or appear in GROUP BY clause";
        assertFails("select v2 as v1, count(*) from t0 group by v2 order by t0.v1", message);
        assertFails("select v2 as x, count(*) from t0 group by v2 order by t0.v1", message);
    }

    @Test
    public void analyzedTextKeepsTheMeaning() throws Exception {
        // a view stores the text of the analyzed query
        String[][] cases = {
                {"select v2 as v1 from t0 order by v1 limit 1", "<slot 2> 2: v2 ASC"},
                {"select v2 as v1 from t0 order by t0.v1 limit 1", "<slot 1> 1: v1 ASC"},
        };
        for (String[] c : cases) {
            StatementBase statement = UtFrameUtils.parseStmtWithNewParser(c[0], connectContext);
            assertOrderBy(AstToSQLBuilder.toSQL(statement), "2: v2", c[1]);
        }
    }
}
