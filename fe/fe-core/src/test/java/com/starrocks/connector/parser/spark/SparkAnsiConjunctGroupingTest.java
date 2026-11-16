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

import com.starrocks.common.util.UUIDUtil;
import com.starrocks.connector.parser.spark.plan.SparkConjunctGrouping;
import com.starrocks.planner.HdfsScanNode;
import com.starrocks.planner.IcebergScanNode;
import com.starrocks.planner.JDBCScanNode;
import com.starrocks.planner.OlapScanNode;
import com.starrocks.planner.PlanFragment;
import com.starrocks.planner.PlanNode;
import com.starrocks.planner.SelectNode;
import com.starrocks.planner.SlotId;
import com.starrocks.qe.SessionVariable;
import com.starrocks.sql.StatementPlanner;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.ast.expression.BinaryPredicate;
import com.starrocks.sql.ast.expression.BinaryType;
import com.starrocks.sql.ast.expression.CompoundPredicate;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.ExprToSql;
import com.starrocks.sql.ast.expression.ExprUtils;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.IntLiteral;
import com.starrocks.sql.ast.expression.SlotRef;
import com.starrocks.sql.optimizer.dump.QueryDumpInfo;
import com.starrocks.sql.parser.SqlParser;
import com.starrocks.sql.plan.ConnectorPlanTestBase;
import com.starrocks.sql.plan.ExecPlan;
import com.starrocks.thrift.TExplainLevel;
import com.starrocks.type.IntegerType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Phase 2 batch 5a, solution A ({@code batch5a-isolation.md} sections 3 and 5.2, {@code audit-b5a-conjuncts.md}):
 * in a Spark ANSI statement, a raising conjunct is kept inside one AND expression with the guards the optimizer
 * ordered before it, on every plan node, and the guards before the first raising conjunct are also kept as their
 * own conjuncts so they still reach the storage and remote pushdown.
 *
 * <p>A conjunct list is described as a list of tokens: {@code R} for a raising conjunct, {@code AND[...]} for the
 * grouped AND (its members flattened), and the normalized SQL of any other conjunct (slot ids and back quotes
 * removed, lower case).
 *
 * <p>Red: with {@code SparkDialectHooks.groupRaisingConjuncts} emptied, every grouping assertion fails on "no AND"
 * or on a missing guard copy; the native and LEGACY assertions are red when the grouping treats every conjunct as
 * raising (see the audit file, section 4).
 */
public class SparkAnsiConjunctGroupingTest extends ConnectorPlanTestBase {

    private String sqlDialect;
    private String sparkAnsiEnabled;
    private boolean dialectDowngrade;
    private boolean lateMaterialization;

    @BeforeAll
    public static void beforeClass() throws Exception {
        ConnectorPlanTestBase.beforeClass();
        starRocksAssert.withTable("CREATE TABLE `spark_group_part` (\n" +
                "  `dt` bigint NOT NULL COMMENT \"\",\n" +
                "  `v1` bigint NULL COMMENT \"\"\n" +
                ") ENGINE=OLAP\n" +
                "DUPLICATE KEY(`dt`)\n" +
                "PARTITION BY RANGE(`dt`)\n" +
                "(PARTITION p1 VALUES [(\"0\"), (\"10\")), PARTITION p2 VALUES [(\"10\"), (\"20\")))\n" +
                "DISTRIBUTED BY HASH(`dt`) BUCKETS 1\n" +
                "PROPERTIES (\"replication_num\" = \"1\");");
    }

    @BeforeEach
    public void saveSession() {
        SessionVariable sv = connectContext.getSessionVariable();
        sqlDialect = sv.getSqlDialect();
        sparkAnsiEnabled = sv.getSparkAnsiEnabledRaw();
        dialectDowngrade = sv.isEnableDialectDowngrade();
        lateMaterialization = sv.isEnableGlobalLateMaterialization();
        sv.setEnableDialectDowngrade(true);
        // as SparkTestBase: a lookup of the late materialization would split the scan this test looks at
        sv.setEnableGlobalLateMaterialization(false);
    }

    @AfterEach
    public void restoreSession() {
        SessionVariable sv = connectContext.getSessionVariable();
        sv.setSqlDialect(sqlDialect);
        sv.setSparkAnsiEnabledRaw(sparkAnsiEnabled);
        sv.setEnableDialectDowngrade(dialectDowngrade);
        sv.setEnableGlobalLateMaterialization(lateMaterialization);
    }

    private static void useSpark(boolean ansi) {
        SessionVariable sv = connectContext.getSessionVariable();
        sv.setSqlDialect("spark");
        sv.setSparkAnsiEnabled(ansi);
    }

    private static void useStarRocks() {
        SessionVariable sv = connectContext.getSessionVariable();
        sv.setSqlDialect("starrocks");
        sv.setSparkAnsiEnabled(true);
    }

    // ------------------------------------------------ OLAP --------------------------------------------------------

    @Test
    public void testOlapGuardIsCopiedAndGroupedWithRaisingConjunct() throws Exception {
        useSpark(true);
        String sql = "select v1 from t0 where v1 <> 0 and 10 div v1 > 1 and v2 > 3";
        ExecPlan plan = plan(sql);
        OlapScanNode scan = onlyNode(plan, OlapScanNode.class);
        assertShape(List.of("v1 != 0", "AND[v1 != 0, R]", "v2 > 3"), scan.getConjuncts(), sql, plan);
    }

    /**
     * The partition predicate and the guard both keep an independent copy, so partition pruning (done earlier, on
     * the operators) and the zone map still see them; the existing
     * {@code SparkAnsiLazyEvaluationTest#testPartitionPredicateStillPushedDownWithRaisingConjunct} keeps passing.
     */
    @Test
    public void testOlapPartitionPredicateAndGuardKeepTheirCopies() throws Exception {
        useSpark(true);
        String sql = "select v1 from spark_group_part where dt = 5 and v1 <> 0 and 10 div v1 > 1";
        ExecPlan plan = plan(sql);
        String explain = plan.getExplainString(TExplainLevel.NORMAL);
        Assertions.assertTrue(explain.contains("partitions=1/2"), sql + "\n" + explain);
        List<String> shape = shape(onlyNode(plan, OlapScanNode.class).getConjuncts());
        Assertions.assertTrue(shape.contains("dt = 5"), "dt = 5 needs its own conjunct: " + shape + "\n" + explain);
        Assertions.assertTrue(shape.contains("v1 != 0"), "the guard needs its own copy: " + shape + "\n" + explain);
        Assertions.assertEquals(1, shape.stream().filter(token -> token.startsWith("AND[")).count(),
                shape + "\n" + explain);
        Assertions.assertTrue(shape.stream().anyMatch(token -> token.startsWith("AND[") && token.contains("v1 != 0")
                && token.endsWith("R]")), shape + "\n" + explain);
    }

    /** Rule: a conjunct written after the raising one is no guard; nothing is copied and nothing is grouped. */
    @Test
    public void testRaisingConjunctFirstCopiesNothing() throws Exception {
        useSpark(true);
        String sql = "select v1 from t0 where 10 div v1 > 1 and v1 <> 0";
        ExecPlan plan = plan(sql);
        assertShape(List.of("R", "v1 != 0"), onlyNode(plan, OlapScanNode.class).getConjuncts(), sql, plan);
    }

    /**
     * Rule 3 of section 3.3: only the conjuncts before the first raising one are copied. {@code v2 <> 0} sits between
     * two raising conjuncts; dropping a row on it early would hide the error {@code 10 div v1} raises on that row.
     */
    @Test
    public void testConjunctBetweenRaisingOnesIsNotCopied() throws Exception {
        useSpark(true);
        String sql = "select v1 from t0 where v1 <> 0 and 10 div v1 > 1 and v2 <> 0 and 10 div v2 > 1";
        ExecPlan plan = plan(sql);
        assertShape(List.of("v1 != 0", "AND[v1 != 0, R, v2 != 0, R]"),
                onlyNode(plan, OlapScanNode.class).getConjuncts(), sql, plan);
    }

    // ------------------------------------------------ VALUES (SELECT node) ---------------------------------------

    /** T4 item 1 on VALUES: before solution A the SELECT node had two independent conjuncts and raised. */
    @Test
    public void testValuesFilterIsGrouped() throws Exception {
        useSpark(true);
        String sql = "select x from values (0), (5) as t(x) where x <> 0 and 10 div x > 1";
        ExecPlan plan = plan(sql);
        assertShape(List.of("x != 0", "AND[x != 0, R]"), onlyNode(plan, SelectNode.class).getConjuncts(), sql, plan);
    }

    /** T4 item 21: one IF conjunct, which the backend already evaluates lazily; the pass must not split it. */
    @Test
    public void testValuesCaseWhenStaysOneConjunct() throws Exception {
        useSpark(true);
        String sql = "select x from values (0), (5) as t(x) where case when x = 0 then false else 10 div x > 1 end";
        ExecPlan plan = plan(sql);
        assertShape(List.of("R"), onlyNode(plan, SelectNode.class).getConjuncts(), sql, plan);
    }

    /**
     * The raising check works on the execution expressions {@code ScalarOperatorToExpr} builds: the eval_mode is an
     * {@code IntLiteral} of type TINYINT there (section 3.2).
     */
    @Test
    public void testRaisingCheckReadsTheExecutionEvalMode() throws Exception {
        useSpark(true);
        ExecPlan plan = plan("select x from values (0), (5) as t(x) where x <> 0 and 10 div x > 1");
        List<FunctionCallExpr> calls = new ArrayList<>();
        ExprUtils.collectList(onlyNode(plan, SelectNode.class).getConjuncts(), FunctionCallExpr.class, calls);
        FunctionCallExpr divide = calls.stream()
                .filter(call -> "spark_int_divide".equalsIgnoreCase(call.getFunctionName()))
                .findFirst().orElseThrow();
        Expr mode = divide.getChild(divide.getChildren().size() - 1);
        Assertions.assertInstanceOf(IntLiteral.class, mode);
        Assertions.assertTrue(mode.getType().isTinyint(), mode.getType().toString());
        Assertions.assertTrue(SparkRaisingFunctions.containsRaisingFunction(divide));
    }

    // ------------------------------------------------ external tables --------------------------------------------

    /** Hive sends {@code nonPartitionConjuncts} to the backend in place of the node conjuncts. */
    @Test
    public void testHiveNonPartitionConjunctsAreGrouped() throws Exception {
        useSpark(true);
        String sql = "select r_name from hive0.tpch.region where r_regionkey <> 0 and 10 div r_regionkey > 1";
        ExecPlan plan = plan(sql);
        HdfsScanNode scan = onlyNode(plan, HdfsScanNode.class);
        assertShape(List.of("r_regionkey != 0", "AND[r_regionkey != 0, R]"),
                scan.getScanNodePredicates().getNonPartitionConjuncts(), sql, plan);
    }

    @Test
    public void testIcebergConjunctsAreGrouped() throws Exception {
        useSpark(true);
        String sql = "select id from iceberg0.unpartitioned_db.t0 where id <> 0 and 10 div id > 1";
        ExecPlan plan = plan(sql);
        assertShape(List.of("id != 0", "AND[id != 0, R]"), onlyNode(plan, IcebergScanNode.class).getConjuncts(),
                sql, plan);
    }

    @Test
    public void testIcebergCaseWhenStaysOneConjunct() throws Exception {
        useSpark(true);
        String sql = "select id from iceberg0.unpartitioned_db.t0 where case when id = 0 then false else 10 div id > 1 end";
        ExecPlan plan = plan(sql);
        assertShape(List.of("R"), onlyNode(plan, IcebergScanNode.class).getConjuncts(), sql, plan);
    }

    /**
     * JDBC: the guard is pushed to the remote database, the raising conjunct is not ({@code CanFullyPushDownVisitor}
     * rejects calls) and stays alone in the SELECT node above the scan, over rows the remote filter already kept.
     */
    @Test
    public void testJdbcPushesTheGuardOnly() throws Exception {
        useSpark(true);
        String sql = "select c from jdbc0.partitioned_db0.tbl0 where c <> 0 and 10 div c > 1";
        ExecPlan plan = plan(sql);
        String explain = plan.getExplainString(TExplainLevel.NORMAL);
        onlyNode(plan, JDBCScanNode.class);
        String query = explain.lines().filter(line -> line.trim().startsWith("QUERY:")).findFirst().orElseThrow();
        Assertions.assertFalse(query.toLowerCase(Locale.ROOT).contains("spark_"), explain);
        Assertions.assertTrue(query.contains("WHERE") && query.contains("0"), explain);
        assertShape(List.of("R"), onlyNode(plan, SelectNode.class).getConjuncts(), sql, plan);
    }

    // ------------------------------------------------ dialects that must not change -----------------------------

    /**
     * The StarRocks dialect has no raising node: every conjunct stays as the optimizer split it. Red when the
     * grouping treats every conjunct as raising: the three conjuncts become one AND.
     */
    @Test
    public void testStarRocksDialectPlanIsUnchanged() throws Exception {
        useStarRocks();
        assertNoRaisingConjunctAnywhere("select v1 from t0 where v1 <> 0 and 10 div v1 > 1 and v2 > 3", 3);
        assertNoRaisingConjunctAnywhere("select x from (values (0), (5)) as t(x) where x <> 0 and 10 div x > 1", -1);
    }

    /** Spark LEGACY: {@code spark_int_divide(..., 0)} returns NULL and does not raise, so nothing is grouped. */
    @Test
    public void testSparkLegacyPlanIsUnchanged() throws Exception {
        useSpark(false);
        assertNoRaisingConjunctAnywhere("select v1 from t0 where v1 <> 0 and 10 div v1 > 1 and v2 > 3", 3);
    }

    /** {@code scanOrSelectConjuncts} below 0 skips the count (the optimizer may fold a filter over constants). */
    private static void assertNoRaisingConjunctAnywhere(String sql, int scanOrSelectConjuncts) throws Exception {
        ExecPlan plan = plan(sql);
        String explain = plan.getExplainString(TExplainLevel.VERBOSE);
        for (PlanNode node : nodes(plan)) {
            for (Expr conjunct : node.getConjuncts()) {
                Assertions.assertFalse(SparkRaisingFunctions.containsRaisingFunction(conjunct),
                        ExprToSql.toSql(conjunct) + "\n" + explain);
                Assertions.assertFalse(isAnd(conjunct), ExprToSql.toSql(conjunct) + "\n" + explain);
            }
            Assertions.assertSame(node.getConjuncts(), SparkConjunctGrouping.regroup(node.getConjuncts()), explain);
        }
        if (scanOrSelectConjuncts < 0) {
            return;
        }
        int count = nodes(plan).stream()
                .filter(node -> node instanceof OlapScanNode || node instanceof SelectNode)
                .mapToInt(node -> node.getConjuncts().size()).sum();
        Assertions.assertEquals(scanOrSelectConjuncts, count, sql + "\n" + explain);
    }

    // ------------------------------------------------ the rule on hand-built expressions -------------------------

    /**
     * The rule reads the eval_mode on the expression, not the session: this test has no Spark session at all (the
     * premise of review R6). The copies are new objects; the grouped AND holds the original conjuncts.
     */
    @Test
    public void testRuleOnExpressionsWithoutSession() {
        useStarRocks();
        Expr guard = new BinaryPredicate(BinaryType.NE, slot(1), new IntLiteral(0, IntegerType.BIGINT));
        Expr raising = new BinaryPredicate(BinaryType.GT, divide(slot(1), 1), new IntLiteral(1, IntegerType.BIGINT));
        Expr legacy = new BinaryPredicate(BinaryType.GT, divide(slot(2), 0), new IntLiteral(1, IntegerType.BIGINT));
        Expr tail = new BinaryPredicate(BinaryType.GT, slot(2), new IntLiteral(3, IntegerType.BIGINT));

        List<Expr> input = new ArrayList<>(List.of(guard, raising, legacy, tail));
        List<Expr> result = SparkConjunctGrouping.regroup(input);
        Assertions.assertEquals(4, input.size(), "the input list is left as it is");
        Assertions.assertEquals(4, result.size(), result.toString());
        Assertions.assertNotSame(guard, result.get(0));
        Assertions.assertEquals(guard, result.get(0));
        CompoundPredicate and = (CompoundPredicate) result.get(1);
        Assertions.assertEquals(CompoundPredicate.Operator.AND, and.getOp());
        Assertions.assertTrue(and.getType().isBoolean());
        Assertions.assertSame(guard, and.getChild(0));
        Assertions.assertSame(raising, and.getChild(1));
        Assertions.assertSame(legacy, result.get(2), "a LEGACY call does not raise and stays independent");
        Assertions.assertSame(tail, result.get(3));

        // left associative over c0..c_last, copies only before the first raising conjunct
        Expr between = new BinaryPredicate(BinaryType.NE, slot(2), new IntLiteral(0, IntegerType.BIGINT));
        Expr raising2 = new BinaryPredicate(BinaryType.GT, divide(slot(2), 1), new IntLiteral(1, IntegerType.BIGINT));
        result = SparkConjunctGrouping.regroup(List.of(guard, raising, between, raising2));
        Assertions.assertEquals(2, result.size(), result.toString());
        CompoundPredicate outer = (CompoundPredicate) result.get(1);
        Assertions.assertSame(raising2, outer.getChild(1));
        CompoundPredicate middle = (CompoundPredicate) outer.getChild(0);
        Assertions.assertSame(between, middle.getChild(1));
        CompoundPredicate inner = (CompoundPredicate) middle.getChild(0);
        Assertions.assertSame(guard, inner.getChild(0));
        Assertions.assertSame(raising, inner.getChild(1));

        // unchanged: no raising conjunct, or only the first one raises
        List<Expr> none = List.of(guard, legacy, tail);
        Assertions.assertSame(none, SparkConjunctGrouping.regroup(none));
        List<Expr> firstOnly = List.of(raising, guard, tail);
        Assertions.assertSame(firstOnly, SparkConjunctGrouping.regroup(firstOnly));
    }

    private static SlotRef slot(int id) {
        SlotRef slot = new SlotRef(new SlotId(id));
        slot.setType(IntegerType.BIGINT);
        return slot;
    }

    private static Expr divide(Expr divisor, int evalMode) {
        FunctionCallExpr call = new FunctionCallExpr("spark_int_divide", List.of(
                new IntLiteral(10, IntegerType.BIGINT), divisor, new IntLiteral(evalMode, IntegerType.TINYINT)));
        call.setType(IntegerType.BIGINT);
        return call;
    }

    /**
     * The node dedupe of the pass (review N12): an exchange keeps the root of its input fragment as a child, so the
     * scan of a shuffled aggregation is reachable from two fragment roots. The pass must keep one copy of the guard
     * there, not one per visit.
     */
    @Test
    public void testSharedFragmentNodeKeepsASingleGuardCopy() throws Exception {
        useSpark(true);
        String sql = "select v2, count(*) from t0 where v1 <> 0 and 10 div v1 > 1 group by v2";
        ExecPlan plan = plan(sql);
        OlapScanNode scan = onlyNode(plan, OlapScanNode.class);
        int shared = 0;
        for (PlanFragment fragment : plan.getFragments()) {
            if (reaches(fragment.getPlanRoot(), scan)) {
                shared++;
            }
        }
        Assertions.assertTrue(shared >= 2,
                "the scan must be reachable from two fragment roots, reached " + shared + "\n"
                        + plan.getExplainString(TExplainLevel.VERBOSE));
        assertShape(List.of("v1 != 0", "AND[v1 != 0, R]"), scan.getConjuncts(), sql, plan);
    }

    private static boolean reaches(PlanNode node, PlanNode target) {
        if (node == null) {
            return false;
        }
        if (node == target) {
            return true;
        }
        for (PlanNode child : node.getChildren()) {
            if (reaches(child, target)) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------ helpers ----------------------------------------------------

    private static ExecPlan plan(String sql) throws Exception {
        connectContext.setQueryId(UUIDUtil.genUUID());
        connectContext.setExecutionId(UUIDUtil.toTUniqueId(connectContext.getQueryId()));
        connectContext.setDumpInfo(new QueryDumpInfo(connectContext));
        StatementBase statement = SqlParser.parse(sql, connectContext.getSessionVariable()).get(0);
        connectContext.getDumpInfo().setOriginStmt(sql);
        return StatementPlanner.plan(statement, connectContext);
    }

    /** Every plan node once, though an exchange keeps the root of its input fragment as a child. */
    private static List<PlanNode> nodes(ExecPlan plan) {
        Set<PlanNode> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        List<PlanNode> result = new ArrayList<>();
        for (PlanFragment fragment : plan.getFragments()) {
            collect(fragment.getPlanRoot(), seen, result);
        }
        return result;
    }

    private static void collect(PlanNode node, Set<PlanNode> seen, List<PlanNode> result) {
        if (node == null || !seen.add(node)) {
            return;
        }
        result.add(node);
        for (PlanNode child : node.getChildren()) {
            collect(child, seen, result);
        }
    }

    private static <T extends PlanNode> T onlyNode(ExecPlan plan, Class<T> type) {
        List<T> found = nodes(plan).stream().filter(type::isInstance).map(type::cast).collect(Collectors.toList());
        Assertions.assertEquals(1, found.size(),
                "expected one " + type.getSimpleName() + "\n" + plan.getExplainString(TExplainLevel.NORMAL));
        return found.get(0);
    }

    private static void assertShape(List<String> expected, List<Expr> conjuncts, String sql, ExecPlan plan) {
        Assertions.assertEquals(expected, shape(conjuncts),
                sql + "\n" + plan.getExplainString(TExplainLevel.VERBOSE));
    }

    private static List<String> shape(List<Expr> conjuncts) {
        return conjuncts.stream().map(SparkAnsiConjunctGroupingTest::token).collect(Collectors.toList());
    }

    private static String token(Expr conjunct) {
        if (isAnd(conjunct)) {
            List<Expr> members = new ArrayList<>();
            flattenAnd(conjunct, members);
            return members.stream().map(SparkAnsiConjunctGroupingTest::token)
                    .collect(Collectors.joining(", ", "AND[", "]"));
        }
        if (SparkRaisingFunctions.containsRaisingFunction(conjunct)) {
            return "R";
        }
        return ExprToSql.toSql(conjunct).replaceAll("\\d+: ", "").replace("`", "").toLowerCase(Locale.ROOT);
    }

    private static void flattenAnd(Expr expr, List<Expr> members) {
        if (isAnd(expr)) {
            flattenAnd(expr.getChild(0), members);
            flattenAnd(expr.getChild(1), members);
        } else {
            members.add(expr);
        }
    }

    private static boolean isAnd(Expr expr) {
        return expr instanceof CompoundPredicate && ((CompoundPredicate) expr).getOp() == CompoundPredicate.Operator.AND;
    }
}
