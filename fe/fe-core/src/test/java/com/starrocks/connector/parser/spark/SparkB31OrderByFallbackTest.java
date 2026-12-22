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

import java.util.regex.Pattern;

/**
 * Batch 31 (P31-97): an ORDER BY name of several select-list items resolves on the FROM clause, as in Spark 3.5.2 and
 * 4.2.0 (name-precedence-in-order-by-and-having-with-conflicting-attributes.sql): SELECT v2 AS v1, v3 AS v1 FROM t0
 * ORDER BY v1 orders by t0.v1. It failed with "Column 'v1' is ambiguous". A name that the FROM clause has not exactly
 * once, DISTINCT, and the native dialect keep the error. Columns: t0 v1-v3 (1-3), a second t0 v1-v3 (4-6).
 */
public class SparkB31OrderByFallbackTest extends SparkTestBase {

    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
    }

    private static void assertOrderBy(String sql, String output, String key) throws Exception {
        String plan = getFragmentPlan(sql);
        Assertions.assertTrue(output == null || plan.contains("OUTPUT EXPRS:" + output + "\n"), sql + "\n" + plan);
        Assertions.assertTrue(Pattern.compile("order by: <slot \\d+> " + Pattern.quote(key) + "\\s").matcher(plan).find(),
                sql + "\n" + plan);
    }

    @Test
    public void nameOfSeveralItemsReadsTheFromClause() throws Exception {
        // B1: two aliases
        assertOrderBy("select v2 as v1, v3 as v1 from t0 order by v1", "2: v2 | 3: v3", "1: v1 ASC");
        // B4: an alias and the column itself (relies on P31-95)
        assertOrderBy("select v2 as v1, v1 from t0 order by v1 desc", "2: v2 | 1: v1", "1: v1 DESC");
        assertOrderBy("select v1, v2 as v1 from t0 order by v1", "1: v1 | 2: v2", "1: v1 ASC");
        // two constants (name-precedence 8, 11)
        assertOrderBy("select v2 as c, 2 as v1, 3 as v1 from t0 order by v1", null, "1: v1 ASC");
    }

    @Test
    public void usingJoinReadsTheMergedColumn() throws Exception {
        // B3: the merged column of USING is the one v1 of the FROM clause
        assertOrderBy("select a.v2 as v1, a.v3 as v1 from t0 a join t0 b using (v1) order by v1", "2: v2 | 3: v3",
                "1: v1 ASC");
        assertOrderBy("select a.v2 as v1, b.v3 as v1 from t0 a join t0 b using (v1) order by v1", "2: v2 | 6: v3",
                "1: v1 ASC");
    }

    @Test
    public void oneRenamedColumnAndAnExpression() throws Exception {
        // the FROM column t0.v1 is not the item v2 AS v1 in the plan either (P31-98)
        assertOrderBy("select v2 as v1, v2 + 1 as v1 from t0 order by v1", "2: v2 | 4: spark_add", "1: v1 ASC");
    }

    @Test
    public void groupingKeyOfTheFromClause() throws Exception {
        // name-precedence 12/15 and group-by-alias 28: the FROM column is a grouping key
        assertOrderBy("select v2 as c, 2 as v1, 3 as v1 from t0 group by v1, v2 order by v1", null, "1: v1 ASC");
    }

    @Test
    public void otherNamesStayAmbiguous() {
        // the FROM clause has the name twice (an ON join) or not at all
        analyzeFail("select a.v2 as v1, b.v3 as v1 from t0 a join t0 b on a.v1 = b.v1 order by v1", "ambiguous");
        analyzeFail("select v2 as k, v3 as k from t0 order by k", "ambiguous");
        // DISTINCT keeps the select list
        analyzeFail("select distinct v2 as v1, v3 as v1 from t0 order by v1", "ambiguous");
    }

    @Test
    public void nativeDialectStaysAmbiguous() {
        String dialect = connectContext.getSessionVariable().getSqlDialect();
        try {
            connectContext.getSessionVariable().setSqlDialect("starrocks");
            analyzeFail("select v2 as v1, v3 as v1 from t0 order by v1", "ambiguous");
        } finally {
            connectContext.getSessionVariable().setSqlDialect(dialect);
        }
    }
}
