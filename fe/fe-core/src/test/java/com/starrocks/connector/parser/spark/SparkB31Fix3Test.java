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

import com.starrocks.qe.SessionVariable;
import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.expression.BoolLiteral;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.ExprToSql;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

/**
 * Batch 31 fix3 (audit-b31-fix3.md): Q-B (P31-8), Q-C (P31-9), R1 clusters I (P31-10), J (P31-11) and M (P31-12),
 * and the P2 items P31-13 (a join without a condition) and P31-14 (grouping__id). Expected behaviour from the golden
 * files of Spark 3.5.2 / 4.2.0 (exists-in-join-condition, in-subquery-in-join-condition, in-joins, exists-count-bug,
 * grouping_set, group-by-filter, join-empty-relation, group-analytics) and local runs of both versions.
 */
public class SparkB31Fix3Test extends SparkTestBase {
    private static final String X = "(select * from values (2, 1), (1, 1), (3, 4) t(x1, x2)) x";
    private static final String Y = "(select * from values (0, 2), (1, 4), (4, 11) t(y1, y2)) y";
    private static final String Z = "(select * from values (4, 2), (3, 3), (8, 1) t(z1, z2)) z";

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

    // ------------------------------------------------ P31-8 (Q-B) ------------------------------------------------

    @Test
    public void subqueryOnTheKeptSideOfAnOuterJoinIsRejected() {
        String[] rejected = {
            "select * from " + X + " left join " + Y + " on x1 = y1 and exists (select * from " + Z
                    + " where z2 = x2)",
            "select * from " + X + " left join " + Y + " on x1 = y1 and exists (select * from " + Z + " where z1 = x1)",
            "select * from " + X + " right join " + Y + " on x1 = y1 and exists (select * from " + Z
                    + " where z2 = y2)",
            "select * from " + X + " left anti join " + Y + " on x1 = y1 and exists (select * from " + Z
                    + " where z2 = x2)",
            "select * from " + X + " full outer join " + Y + " on x1 = y1 and exists (select * from " + Z
                    + " where z2 = y2)",
            "select * from " + X + " full outer join " + Y + " on x1 = y1 and exists (select * from " + Z
                    + " where z2 = x2)",
            "select * from " + X + " left join " + Y + " on x1 = y1 and x1 in (select z1 from " + Z + ")",
            "select * from " + X + " left join " + Y + " on x1 = y1 and x1 not in (select z1 from " + Z + ")",
            "select * from " + X + " left join " + Y + " on x1 = y1 and x2 in (select z1 from " + Z
                    + " where z2 = x2)",
            "select * from " + X + " right join " + Y + " on x1 = y1 and y2 in (select z1 from " + Z
                    + " where z2 = y2)"};
        for (String sql : rejected) {
            analyzeFail(sql, "a subquery in the ON condition of");
        }
    }

    @Test
    public void subqueryOnTheRightSideOfASemiOrAntiJoinIsRejected() {
        // the planner failed with "Unknown error" (exists-in-join-condition:21,22,25,26)
        for (String type : new String[] {"left semi", "left anti"}) {
            for (String predicate : new String[] {"exists", "not exists"}) {
                analyzeFail("select * from " + X + " " + type + " join " + Y + " on x1 = y1 and " + predicate
                        + " (select * from " + Z + " where z2 = y2)", "refers to the right side");
            }
        }
        // NOT EXISTS on the left side of an anti join is planned correctly (exists-in-join-condition:24)
        analyzeSuccess("select * from " + X + " left anti join " + Y + " on x1 = y1 and not exists (select * from "
                + Z + " where z2 = x2)");
    }

    @Test
    public void subqueriesThatStarRocksPlansCorrectlyAreKept() {
        String[] kept = {
            // the other side only
            "select * from " + X + " left join " + Y + " on x1 = y1 and exists (select * from " + Z + " where z2 = y2)",
            "select * from " + X + " right join " + Y + " on x1 = y1 and exists (select * from " + Z
                    + " where z2 = x2)",
            "select * from " + X + " left join " + Y + " on x1 = y1 and y2 in (select z1 from " + Z + ")",
            // NOT EXISTS, OR, inner and semi joins
            "select * from " + X + " left join " + Y + " on x1 = y1 and not exists (select * from " + Z
                    + " where z2 = x2)",
            "select * from " + X + " left join " + Y + " on x1 = y1 or exists (select * from " + Z + " where z1 = x1)",
            "select * from " + X + " inner join " + Y + " on x1 = y1 and exists (select * from " + Z
                    + " where z2 = x2)",
            "select * from " + X + " left semi join " + Y + " on x1 = y1 and exists (select * from " + Z
                    + " where z2 = x2)"};
        for (String sql : kept) {
            analyzeSuccess(sql);
        }
    }

    // ------------------------------------------------ P31-9 (Q-C) ------------------------------------------------

    @Test
    public void existsOfAnAggregateWithoutGroupByIsTrue() {
        connectContext.getSessionVariable().setSparkVersion("4.2");
        Expr where = select("select * from t0 where exists (select count(*) from t1 where t1.v4 = t0.v1)")
                .getPredicate();
        Assertions.assertEquals(new BoolLiteral(true), where, ExprToSql.toSql(where));
        where = select("select * from t0 where not exists (select count(*) + 1 from t1 where t1.v4 = t0.v1)")
                .getPredicate();
        Assertions.assertEquals(new BoolLiteral(false), where, ExprToSql.toSql(where));
        Expr item = select("select v1, exists (select max(v5) from t1 where t1.v4 = 100) from t0")
                .getOutputExpression().get(1);
        Assertions.assertEquals(new BoolLiteral(true), item, ExprToSql.toSql(item));
    }

    @Test
    public void existsThatCanBeEmptyIsKept() {
        connectContext.getSessionVariable().setSparkVersion("4.2");
        for (String subquery : new String[] {"select count(*) from t1 where t1.v4 = t0.v1 group by v5",
                "select count(*) from t1 where t1.v4 = t0.v1 having count(*) > 1",
                "select count(*) from t1 where t1.v4 = t0.v1 limit 0", "select v4 from t1 where t1.v4 = t0.v1"}) {
            Expr where = select("select * from t0 where exists (" + subquery + ")").getPredicate();
            Assertions.assertFalse(where instanceof BoolLiteral, subquery);
        }
    }

    @Test
    public void existsOfAnAggregateKeepsTheCountBugIn35() {
        // Spark 3.5.2: EXISTS (SELECT count(*) ... correlated) is false for a row without a match (measured)
        connectContext.getSessionVariable().setSparkVersion("3.5");
        Expr where = select("select * from t0 where exists (select count(*) from t1 where t1.v4 = t0.v1)")
                .getPredicate();
        Assertions.assertFalse(where instanceof BoolLiteral, ExprToSql.toSql(where));
    }

    @Test
    public void existsOfAnAggregateStillChecksItsColumns() {
        connectContext.getSessionVariable().setSparkVersion("4.2");
        analyzeFail("select * from t0 where exists (select count(*) from t1 where t1.nosuch = t0.v1)", "nosuch");
    }

    // ------------------------------------------------ P31-10 (I) -------------------------------------------------

    @Test
    public void groupingSetsCompareCommutativeExpressionsAsSpark() {
        SelectRelation relation = (SelectRelation) ((QueryStatement) parseOne("SELECT a + b, b, sum(c) FROM VALUES "
                + "(1, 1, 1), (2, 2, 2) AS t(a, b, c) GROUP BY GROUPING SETS ((a + b), (b + a), (b))"))
                .getQueryRelation();
        List<java.util.ArrayList<Expr>> sets = relation.getGroupByClause().getGroupingSetList();
        Assertions.assertEquals(ExprToSql.toSql(sets.get(0).get(0)), ExprToSql.toSql(sets.get(1).get(0)));
        Assertions.assertEquals(SparkGroupingClauses.canonicalKey(sets.get(0).get(0)),
                SparkGroupingClauses.canonicalKey(sets.get(1).get(0)));
        // a non-commutative operator keeps its order
        SelectRelation minus = (SelectRelation) ((QueryStatement) parseOne("SELECT sum(c) FROM VALUES (1, 1, 1) "
                + "AS t(a, b, c) GROUP BY GROUPING SETS ((a - b), (b - a))")).getQueryRelation();
        List<java.util.ArrayList<Expr>> minusSets = minus.getGroupByClause().getGroupingSetList();
        Assertions.assertNotEquals(ExprToSql.toSql(minusSets.get(0).get(0)), ExprToSql.toSql(minusSets.get(1).get(0)));
        analyzeSuccess("SELECT a + b, b, sum(c) FROM VALUES (1, 1, 1), (2, 2, 2) AS t(a, b, c) "
                + "GROUP BY GROUPING SETS ((a + b), (b + a), (b))");
    }

    // ------------------------------------------------ P31-11 (J) -------------------------------------------------

    @Test
    public void emptyGroupingSetsRejectAColumnOutsideAnAggregate() {
        SessionVariable sv = connectContext.getSessionVariable();
        sv.setSparkVersion("3.5");
        analyzeFail("SELECT c1 FROM VALUES (1, 2), (3, 2) t(c1, c2) GROUP BY GROUPING SETS (())",
                "[MISSING_AGGREGATION]");
        sv.setSparkVersion("4.2");
        analyzeFail("SELECT c1 FROM VALUES (1, 2), (3, 2) t(c1, c2) GROUP BY GROUPING SETS (())", "[MISSING_GROUP_BY]");
        analyzeSuccess("SELECT count(c1) FROM VALUES (1, 2), (3, 2) t(c1, c2) GROUP BY GROUPING SETS (())");
        analyzeSuccess("SELECT count(*) AS c, grouping_id() AS g FROM VALUES (1), (2), (3) AS t(k) "
                + "GROUP BY GROUPING SETS ((), ())");
    }

    @Test
    public void groupingIdOfNoColumnIsRejectedInHavingAndOrderBy() {
        for (String version : new String[] {"3.5", "4.2"}) {
            connectContext.getSessionVariable().setSparkVersion(version);
            analyzeFail("SELECT count(*) AS c FROM VALUES (1), (2), (3) AS t(k) GROUP BY GROUPING SETS ((), ()) "
                    + "HAVING grouping_id() = 0", "[UNSUPPORTED_GROUPING_EXPRESSION]");
            analyzeFail("SELECT count(*) AS c FROM VALUES (1), (2), (3) AS t(k) GROUP BY GROUPING SETS ((), ()) "
                    + "ORDER BY grouping_id()", "[UNSUPPORTED_GROUPING_EXPRESSION]");
        }
    }

    // ------------------------------------------------ P31-12 (M) -------------------------------------------------

    @Test
    public void aggregateFilterMustBeBoolean() {
        connectContext.getSessionVariable().setSparkVersion("4.2");
        analyzeFail("select sum(v1) filter (where ta) from t0, tall", "[INVALID_AGGREGATE_FILTER.NOT_BOOLEAN]");
        analyzeFail("select max_by(v1, v2) filter (where v3) from t0", "[INVALID_AGGREGATE_FILTER.NOT_BOOLEAN]");
        connectContext.getSessionVariable().setSparkVersion("3.5");
        analyzeFail("select avg(v1) filter (where v2) from t0", "FILTER expression is not of type boolean");
        analyzeSuccess("select sum(v1) filter (where v2 > 1), count(v1) filter (where null) from t0");
    }

    // ------------------------------------------------ P31-13, P31-14 ----------------------------------------------

    @Test
    public void joinWithoutAConditionIsOnTrue() throws Exception {
        for (String type : new String[] {"left", "left outer", "right", "right outer", "full outer", "left semi",
                "left anti"}) {
            analyzeSuccess("select * from t0 " + type + " join t1");
        }
        assertPlanContains("select * from t0 full outer join t1", "FULL OUTER JOIN");
    }

    @Test
    public void groupingDoubleUnderscoreIdIsGroupingId() {
        for (String sql : new String[] {
                "select v1, v2, grouping__id from t0 group by cube(v1, v2)",
                "select v1, v2, GROUPING__ID from t0 group by grouping sets ((v1), (v1, v2))"}) {
            analyzeSuccess(sql);
        }
        // Spark also accepts it in HAVING and ORDER BY (group-analytics.sql:28, 33); the StarRocks analyzer takes
        // grouping functions in the select list only, the same limitation as grouping_id() there (known difference)
        analyzeFail("select v1, v2, grouping__id from t0 group by cube(v1, v2) order by grouping__id",
                "ORDER BY clause cannot contain grouping");
        analyzeFail("select v1, v2 from t0 group by rollup(v1, v2) having GROUPING__ID > 0",
                "HAVING clause cannot contain grouping");
        analyzeFail("select grouping__id from t0 group by v1", "grouping__id");
    }
}
