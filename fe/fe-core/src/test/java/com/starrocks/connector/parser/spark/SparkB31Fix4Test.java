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

import com.starrocks.qe.SparkConfMapper;
import com.starrocks.sql.ast.JoinRelation;
import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.ExprToSql;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.Collectors;

/**
 * Batch 31 fix4 (audit-b31-fix4.md): GROUP BY ALL (P31-15), a numeric HAVING condition (P31-16), a self join without
 * aliases (P31-17), a WITH of a set operation operand (P31-18), struct columns of an unaliased VALUES (P31-19), field
 * access and subscript of a name that is a column and an alias (P31-20, P31-21) and FILTER over a window (P31-22) and
 * spark.sql.prioritizeOrdinalResolutionInSort.enabled (P31-23), and NATURAL JOIN names in 4.2 (P31-24).
 * Expected behaviour from the golden files of Spark 3.5.2 / 4.2.0 (group-by-all, having, join-empty-relation, cte,
 * order-by, having-and-order-by-recursive-type-name-resolution) and local runs of both versions.
 */
public class SparkB31Fix4Test extends SparkTestBase {
    private String savedVersion;

    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
    }

    @BeforeEach
    public void save() {
        savedVersion = connectContext.getSessionVariable().getSparkVersion();
    }

    @AfterEach
    public void restore() {
        connectContext.getSessionVariable().setSparkVersion(savedVersion);
    }

    private static SelectRelation select(String sql) {
        return (SelectRelation) ((QueryStatement) analyzeSuccess(sql)).getQueryRelation();
    }

    private static List<String> groupBy(String sql) {
        List<Expr> keys = select(sql).getGroupBy();
        return keys == null ? List.of() : keys.stream().map(ExprToSql::toSql).collect(Collectors.toList());
    }

    // ------------------------------------------------ P31-15 GROUP BY ALL -----------------------------------------

    @Test
    public void groupByAllGroupsByTheExpressionsWithoutAnAggregate() {
        for (String version : new String[] {"3.5", "4.2"}) {
            connectContext.getSessionVariable().setSparkVersion(version);
            Assertions.assertEquals(1, groupBy("select v1, count(*) from t0 group by ALL").size());
            Assertions.assertEquals(2, groupBy("select count(*), v1, v2, sum(v3) from t0 group by all").size());
            Assertions.assertEquals(1, groupBy("select upper(ta) as u, count(*) from tall group by aLl").size());
            Assertions.assertEquals(2, groupBy("select v1, v2 from t0 group by all").size());
            Assertions.assertEquals(1, groupBy("select v1, sum(v2) + 10 as s from t0 group by all").size());
            analyzeSuccess("select v1, count(v2) as cnt from t0 group by all having cnt > 1");
            analyzeSuccess("select v1, (select count(*) from t1) as cnt, count(v2) from t0 group by all");
        }
    }

    @Test
    public void groupByAllWithoutAGroupingExpressionIsAGlobalAggregate() {
        Assertions.assertTrue(groupBy("select count(v1) from t0 group by all").isEmpty());
        Assertions.assertTrue(groupBy("select count(v1 + v2 / 2) * 3 from t0 group by all").isEmpty());
    }

    @Test
    public void groupByAllMixingAnAggregateAndAColumnIsAnError() {
        analyzeFail("select v1 + count(*) from t0 group by all", "[UNRESOLVED_ALL_IN_GROUP_BY]");
        analyzeFail("select (v1 + v1) / 2 + count(*) * 2 from t0 group by all", "[UNRESOLVED_ALL_IN_GROUP_BY]");
        analyzeFail("select nosuch from t0 group by all", "nosuch");
    }

    @Test
    public void aColumnNamedAllWins() {
        // SELECT count(1) FROM VALUES (1), (2), (3) AS T(all) GROUP BY all is three rows in Spark
        List<String> keys = groupBy("select count(1) from values (1), (2), (3) as t(all) group by all");
        Assertions.assertEquals(1, keys.size(), keys.toString());
        Assertions.assertTrue(keys.get(0).replace("`", "").endsWith("all"), keys.toString());
    }

    // ------------------------------------------------ P31-16 numeric HAVING ---------------------------------------

    @Test
    public void numericHavingKeepsTheNonZeroGroups() {
        analyzeSuccess("select sum(v1) + 1 from t0 having sum(v1) + 1");
        analyzeSuccess("select v2, sum(v1) from t0 group by v2 having sum(v1)");
        analyzeSuccess("select sum(v1) from t0 having max(v1) * 2");
        // a grouped string column stays an error, as in Spark (DATATYPE_MISMATCH.FILTER_NOT_BOOLEAN)
        analyzeFail("select ta from tall group by ta having ta", "HAVING clause must evaluate to a boolean");
        // a predicate with a subquery is not wrapped
        analyzeSuccess("select v1 from t0 group by v1 having v1 in (select v4 from t1)");
    }

    // ------------------------------------------------ P31-17, P31-18 ----------------------------------------------

    @Test
    public void selfJoinWithoutAliases() {
        analyzeSuccess("select * from t0 inner join t0");
        analyzeSuccess("select * from t0 cross join t0");
        analyzeSuccess("select * from t0 join t0 join t0");
    }

    @Test
    public void withOfASetOperationOperand() {
        analyzeSuccess("select * from ((with cte as (select 1) select * from cte) union all "
                + "(with cte as (select 2) select * from cte))");
        analyzeSuccess("(with c1 as (select 1 a) select * from c1) union (with c2 as (select 2 a) select * from c2)");
    }

    // ------------------------------------------------ P31-19 .. P31-21 struct names -------------------------------

    @Test
    public void structColumnOfAnUnaliasedValues() throws Exception {
        // order-by.sql:5,6 and having-and-order-by-recursive-type-name-resolution.sql:24,25 of 4.2.0
        getFragmentPlan("select col1 from values (1, named_struct('f1', 1)) order by col2.f1");
        getFragmentPlan("select col1 from values (1, named_struct('f1', named_struct('f2', 1))) order by col2.f1.f2");
        getFragmentPlan("select named_struct('a', 1) as col1, col1 from values (named_struct('a', 1)) group by col1 "
                + "having col1.a > 0");
    }

    @Test
    public void aliasOfAStructTypeInHavingAndOrderBy() throws Exception {
        // the column col1 is a string, the alias a struct: Spark reads the alias
        getFragmentPlan("select named_struct('a', 1) as col1 from values ('a') t (col1) group by col1 order by col1.a");
        getFragmentPlan("select named_struct('a', 1) as col1 from values ('a') t (col1) group by col1 "
                + "having col1.a > 0 order by col1.a");
        getFragmentPlan("select named_struct('a', named_struct('b', 1)) as col1 from values ('a') t (col1) "
                + "group by col1 having col1.a.b > 0 order by col1.a.b");
        getFragmentPlan("select named_struct('a', 1) as col1 from values ('a') t (col1) order by col1.a");
        // the column has field a, the alias field b: col1.b reads the alias, col1.a the column
        String plan = getFragmentPlan("select named_struct('b', 1) as col1 from values (named_struct('a', 0)) t (col1) "
                + "group by col1 having col1.b > 0 order by col1.b");
        Assertions.assertFalse(plan.contains("cannot"), plan);
    }

    @Test
    public void subfieldOfAGroupedStructColumnInOrderBy() throws Exception {
        getFragmentPlan("select 'a' as col1 from values (named_struct('a', 1)) t (col1) group by col1 order by col1.a");
        getFragmentPlan("select 'a' as c from values (named_struct('a', 1)) t (col1) group by col1 order by t.col1.a");
        getFragmentPlan("select col1.nums[0] + col1.nums[1] as s from values (named_struct('nums', array(10, 20))) "
                + "t (col1) group by col1 having col1.nums[0] + col1.nums[1] > 25 order by col1.nums[0]");
        // grouped by the field itself: ORDER BY matches the grouping key as it is
        getFragmentPlan("select col1.a from values (named_struct('a', 1)) t (col1) group by col1.a order by col1.a");
    }

    @Test
    public void subscriptReadsTheColumnWhenTheAliasIsNoArray() throws Exception {
        getFragmentPlan("select 'a' as col1 from values (array(1)) t (col1) group by col1 order by col1[0]");
        getFragmentPlan("select 'a' as col1 from values (map('key', 1)) t (col1) group by col1 order by col1['key']");
        getFragmentPlan("select 'a' as col1 from values (array(1)) t (col1) order by col1[0]");
        // an array alias keeps the alias
        getFragmentPlan("select array(1) as col1 from values ('a') t (col1) group by col1 order by col1[0]");
    }

    // ------------------------------------------------ P31-22 FILTER over a window ---------------------------------

    @Test
    public void filterOfAWindowAggregate() throws Exception {
        connectContext.getSessionVariable().setSparkVersion("4.2");
        // Spark 4.2.0: v, s, c, cs = 1 NULL 0 0 / 2 2 1 1 / 3 5 2 2
        String plan = getFragmentPlan("select v1, sum(v1) filter (where v1 > 1) over (order by v1) s, "
                + "count(v1) filter (where v1 > 1) over (order by v1) c, "
                + "count(*) filter (where v1 > 1) over (order by v1) cs from t0");
        // the plan renders the CASE WHEN as if(...) inside the aggregate
        Assertions.assertTrue(plan.contains("spark_sum(if("), plan);
        Assertions.assertTrue(plan.contains("count(if(1: v1 > 1, 1, null))"), plan);
        analyzeSuccess("select max_by(v1, v2) filter (where v3 > 0) over (partition by v1) from t0");
        connectContext.getSessionVariable().setSparkVersion("3.5");
        analyzeFail("select sum(v1) filter (where v1 > 1) over (order by v1) from t0",
                "Window aggregate function with filter predicate is not supported yet.");
    }

    // ------------------------------------------------ P31-23 ------------------------------------------------------

    @Test
    public void ordinalResolutionAfterSortColumnsIsRefused() {
        Assertions.assertThrows(RuntimeException.class, () -> SparkConfMapper.set(
                "spark.sql.prioritizeOrdinalResolutionInSort.enabled", "false"));
        Assertions.assertTrue(SparkConfMapper.set(
                "spark.sql.prioritizeOrdinalResolutionInSort.enabled", "true").getVariables().isEmpty());
    }

    // ------------------------------------------------ P31-24 NATURAL JOIN and case --------------------------------

    @Test
    public void naturalJoinNamesFollowTheVersion() {
        // hpdev harness probe v42_natural_join_case; measured: 3.5.2 A b a c / 1 2 1 3, 4.2.0 A b c / 1 2 3
        String sql = "select * from (select 1 A, 2 b) x natural join (select 1 a, 3 c) y";
        connectContext.getSessionVariable().setSparkVersion("3.5");
        Assertions.assertEquals(List.of("A", "b", "a", "c"), select(sql).getColumnOutputNames());
        connectContext.getSessionVariable().setSparkVersion("4.2");
        SelectRelation relation = select(sql);
        Assertions.assertEquals(List.of("A", "b", "c"), relation.getColumnOutputNames());
        Assertions.assertEquals(List.of("A"), ((JoinRelation) relation.getRelation()).getUsingColNames());
        Assertions.assertEquals(List.of("k", "b", "s", "a", "c"),
                select("select * from (select 1 as k, 2 as a, 3 as b, 'x' as s) x natural join "
                        + "(select 1 as k, 3 as b, 4 as c, 'y' as S) y").getColumnOutputNames());
    }
}
