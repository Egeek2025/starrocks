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

import com.starrocks.sql.optimizer.OptExpression;
import com.starrocks.sql.optimizer.operator.Operator;
import com.starrocks.sql.optimizer.operator.Projection;
import com.starrocks.sql.optimizer.operator.physical.PhysicalHashAggregateOperator;
import com.starrocks.sql.optimizer.operator.physical.PhysicalJoinOperator;
import com.starrocks.sql.optimizer.operator.scalar.ScalarOperator;
import com.starrocks.sql.plan.ExecPlan;
import com.starrocks.thrift.TExplainLevel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/**
 * Phase 2 batch 9, 9a (batch9-l2-l5.md section 1, L5): with the aggregate push down forced
 * ({@code cbo_push_down_aggregate_mode = 1}), a white listed aggregate (max, min, sum, ...) whose argument can raise
 * is not pushed below the join, so its argument is evaluated for the rows that survive the join only, as in Spark.
 * The repro of hpdev g1fix: f(k, s) = (1, '5'), (2, 'x') and d(k) = (1); with ANSI on,
 * {@code select d.k, max(cast(f.s as int)) from f join d on f.k = d.k group by d.k} raised [CAST_INVALID_INPUT] for
 * the 'x' row that the join removes, Spark 4.2 returns (1, 5) (research-l2-l5/README.md section 2.1).
 *
 * <p>Reverting H1 (the hook in PushDownAggregateCollector.canPushDown) turns the ANSI cases red; reverting H2 (the
 * exemption of the exact DECIMAL arithmetic) turns {@link #testArgumentThatCannotRaiseIsPushedDown} red; reverting
 * H3 (the grouping keys) turns {@link #testRaisingGroupingKeyIsNotPushedDown} red. The LEGACY, native and
 * non-raising controls pass in every state: they prove the plan shape the assertions look for.
 */
public class SparkAggregatePushDownGuardTest extends SparkTestBase {

    private static final String JOIN = " from b9_f f join b9_d d on f.k = d.k";

    private static final String[] RAISING = {
            "select d.k, max(cast(f.s as int))" + JOIN + " group by d.k",
            "select d.k, min(cast(f.s as int))" + JOIN + " group by d.k",
            "select d.k, max(f.k + cast(f.s as int))" + JOIN + " group by d.k",
    };

    private static final String[] RAISING_BRANCH = {
            "select d.k, max(case when f.k > 0 then cast(f.s as int) else f.k end)" + JOIN + " group by d.k",
            "select d.k, max(if(f.k > 0, cast(f.s as int), f.k))" + JOIN + " group by d.k",
    };

    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
        starRocksAssert.withTable("CREATE TABLE `b9_f` (\n"
                + "  `k` int NULL,\n"
                + "  `s` varchar(20) NULL,\n"
                + "  `v` decimal(7, 2) NULL,\n"
                + "  `w` decimal(5, 0) NULL\n"
                + ") ENGINE=OLAP\n"
                + "DUPLICATE KEY(`k`)\n"
                + "DISTRIBUTED BY HASH(`k`) BUCKETS 3\n"
                + "PROPERTIES (\"replication_num\" = \"1\");");
        starRocksAssert.withTable("CREATE TABLE `b9_d` (\n"
                + "  `k` int NULL\n"
                + ") ENGINE=OLAP\n"
                + "DUPLICATE KEY(`k`)\n"
                + "DISTRIBUTED BY HASH(`k`) BUCKETS 3\n"
                + "PROPERTIES (\"replication_num\" = \"1\");");
    }

    @AfterEach
    public void resetSession() {
        connectContext.getSessionVariable().setSqlDialect("spark");
        connectContext.getSessionVariable().setSparkAnsiEnabled(false);
        connectContext.getSessionVariable().setCboPushDownAggregateMode(-1);
    }

    private static void session(String dialect, boolean ansi) {
        connectContext.getSessionVariable().setSqlDialect(dialect);
        connectContext.getSessionVariable().setSparkAnsiEnabled(ansi);
        connectContext.getSessionVariable().setCboPushDownAggregateMode(1);
    }

    private static ExecPlan plan(String sql) throws Exception {
        return getPlanAndFragment(sql).second;
    }

    /** Whether an aggregate node runs below a join node of the physical plan. */
    private static boolean aggregateBelowJoin(OptExpression expression, boolean underJoin) {
        Operator op = expression.getOp();
        if (underJoin && op instanceof PhysicalHashAggregateOperator) {
            return true;
        }
        boolean join = underJoin || op instanceof PhysicalJoinOperator;
        for (OptExpression input : expression.getInputs()) {
            if (aggregateBelowJoin(input, join)) {
                return true;
            }
        }
        return false;
    }

    /** The scalar operators an operator below a join evaluates: its projection, aggregates and predicate. */
    private static void operatorsBelowJoin(OptExpression expression, boolean underJoin, List<ScalarOperator> out) {
        Operator op = expression.getOp();
        if (underJoin) {
            Projection projection = op.getProjection();
            if (projection != null) {
                out.addAll(projection.getColumnRefMap().values());
                if (projection.getCommonSubOperatorMap() != null) {
                    out.addAll(projection.getCommonSubOperatorMap().values());
                }
            }
            if (op instanceof PhysicalHashAggregateOperator) {
                out.addAll(((PhysicalHashAggregateOperator) op).getAggregations().values());
            }
            if (op.getPredicate() != null) {
                out.add(op.getPredicate());
            }
        }
        boolean join = underJoin || op instanceof PhysicalJoinOperator;
        for (OptExpression input : expression.getInputs()) {
            operatorsBelowJoin(input, join, out);
        }
    }

    private static void assertPushedDown(String sql, String what) throws Exception {
        ExecPlan plan = plan(sql);
        Assertions.assertTrue(aggregateBelowJoin(plan.getPhysicalPlan(), false),
                what + ": the aggregate is not pushed below the join\n" + plan.getExplainString(TExplainLevel.NORMAL));
    }

    private static void assertNotPushedDown(String sql, String what) throws Exception {
        ExecPlan plan = plan(sql);
        String explain = plan.getExplainString(TExplainLevel.NORMAL);
        Assertions.assertFalse(aggregateBelowJoin(plan.getPhysicalPlan(), false),
                what + ": the aggregate is pushed below the join\n" + explain);
        List<ScalarOperator> below = new ArrayList<>();
        operatorsBelowJoin(plan.getPhysicalPlan(), false, below);
        for (ScalarOperator operator : below) {
            Assertions.assertFalse(SparkRaisingFunctions.containsRaisingFunction(operator),
                    what + ": a raising expression is evaluated below the join: " + operator + "\n" + explain);
        }
    }

    @Test
    public void testRaisingArgumentIsNotPushedBelowTheJoin() throws Exception {
        session("spark", true);
        for (String sql : RAISING) {
            assertNotPushedDown(sql, "ANSI " + sql);
        }
    }

    @Test
    public void testRaisingBranchOfCaseOrIfIsNotPushedBelowTheJoin() throws Exception {
        // the collector pushes the branches of a CASE/IF argument down as new aggregates and keeps the conditions
        // above the join: an unconditional evaluation of a raising branch below the join is worse still
        session("spark", true);
        for (String sql : RAISING_BRANCH) {
            assertNotPushedDown(sql, "ANSI " + sql);
        }
    }

    @Test
    public void testLegacyQueryIsPushedDown() throws Exception {
        // the LEGACY cast returns NULL for 'x' and cannot raise: the push down is kept
        session("spark", false);
        for (String sql : RAISING) {
            assertPushedDown(sql, "LEGACY " + sql);
        }
        for (String sql : RAISING_BRANCH) {
            assertPushedDown(sql, "LEGACY " + sql);
        }
    }

    @Test
    public void testNativeDialectIsPushedDown() throws Exception {
        session("starrocks", false);
        for (String sql : RAISING) {
            assertPushedDown(sql, "native " + sql);
        }
        for (String sql : RAISING_BRANCH) {
            assertPushedDown(sql, "native " + sql);
        }
    }

    @Test
    public void testArgumentThatCannotRaiseIsPushedDown() throws Exception {
        session("spark", true);
        assertPushedDown("select d.k, max(f.k), min(f.s)" + JOIN + " group by d.k", "ANSI columns");
        // DECIMAL(7,2) * DECIMAL(5,0) is the exact DECIMAL(13,2): the native sum of spark_decimal_check(multiply, ...,
        // 1), which batch 6 proved never raises (P7, the q4/q11 shape), keeps its push down in ANSI
        assertPushedDown("select d.k, sum(f.v * f.w)" + JOIN + " group by d.k", "ANSI exact DECIMAL multiply");
        assertPushedDown("select d.k, sum(f.v - f.v)" + JOIN + " group by d.k", "ANSI exact DECIMAL subtract");
    }

    @Test
    public void testRaisingGroupingKeyIsNotPushedDown() throws Exception {
        String sql = "select cast(f.s as int) g, max(f.k)" + JOIN + " group by cast(f.s as int)";
        session("spark", false);
        assertPushedDown(sql, "LEGACY grouping key");
        session("spark", true);
        assertNotPushedDown(sql, "ANSI grouping key");
    }
}
