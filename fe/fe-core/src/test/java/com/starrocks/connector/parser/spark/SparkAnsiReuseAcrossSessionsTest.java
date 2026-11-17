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

import com.starrocks.common.Pair;
import com.starrocks.planner.PlanFragment;
import com.starrocks.planner.PlanNode;
import com.starrocks.planner.ProjectNode;
import com.starrocks.qe.SessionVariable;
import com.starrocks.server.GlobalStateMgr;
import com.starrocks.sql.analyzer.Analyzer;
import com.starrocks.sql.ast.CreateViewStmt;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.ast.expression.CompoundPredicate;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.ExprToSql;
import com.starrocks.sql.optimizer.base.ColumnRefFactory;
import com.starrocks.sql.optimizer.operator.Projection;
import com.starrocks.sql.optimizer.operator.scalar.BinaryPredicateOperator;
import com.starrocks.sql.optimizer.operator.scalar.CallOperator;
import com.starrocks.sql.optimizer.operator.scalar.CaseWhenOperator;
import com.starrocks.sql.optimizer.operator.scalar.ColumnRefOperator;
import com.starrocks.sql.optimizer.operator.scalar.ConstantOperator;
import com.starrocks.sql.optimizer.operator.scalar.ScalarOperator;
import com.starrocks.sql.optimizer.operator.scalar.ScalarOperatorUtil;
import com.starrocks.sql.optimizer.rule.tree.exprreuse.ScalarOperatorsReuse;
import com.starrocks.sql.parser.SqlParser;
import com.starrocks.sql.plan.ExecPlan;
import com.starrocks.thrift.TExplainLevel;
import com.starrocks.type.IntegerType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Phase 2 batch 5b, WP1 (review R6, {@code batch5b-T5.md} section 1, {@code audit-b5b-r6.md}): whether an expression
 * raises is fixed on the node (the ANSI {@code eval_mode} constant of a {@code spark_*} call), not by the session.
 * A Spark view created under ANSI and queried from a Spark LEGACY session or a StarRocks dialect session must keep
 * its raising subexpressions in their conditional branches: hoisting {@code spark_int_divide(10, v2, 1)} out of
 * {@code case when v2 <> 0 then ...} into the common map evaluates it on the row {@code v2 = 0} and raises
 * DIVIDE_BY_ZERO, where Spark 3.5.2 and 4.2.0 return (1,NULL,0)(2,3,3)(3,6,6)(4,NULL,0) on {@code r5a}.
 *
 * <p>Red before the fix: {@code ScalarOperatorsReuse.collectCommonSubScalarOperators} only applied the
 * unconditional-occurrence rule when {@code allowThrowException(session)} held (Spark dialect + session ANSI, or
 * MODE_ALLOW_THROW_EXCEPTION). To show a revert fails, restore the filter to
 * {@code !unconditionalOnly || unconditionalOperators.contains(id) || hasNonDeterministicFunc(id.key())} (or make
 * {@code SparkDialectHooks.keepInConditionalBranch} return false): the tests named {@code ...StaysInBranch...} fail,
 * the controls ({@code ...LegacyEvalModeIsStillHoisted}, {@code ...NativeDialect...}) keep passing.
 */
public class SparkAnsiReuseAcrossSessionsTest extends SparkTestBase {
    private static final String INT_DIVIDE = "spark_int_divide";

    private String sqlDialect;
    private String sparkAnsiEnabled;
    private String sparkVersion;
    private long sqlMode;

    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
    }

    @BeforeEach
    public void saveSession() {
        SessionVariable sv = connectContext.getSessionVariable();
        sqlDialect = sv.getSqlDialect();
        sparkAnsiEnabled = sv.getSparkAnsiEnabledRaw();
        sparkVersion = sv.getSparkVersion();
        sqlMode = sv.getSqlMode();
    }

    @AfterEach
    public void restoreSession() {
        SessionVariable sv = connectContext.getSessionVariable();
        sv.setSqlDialect(sqlDialect);
        sv.setSparkAnsiEnabledRaw(sparkAnsiEnabled);
        sv.setSparkVersion(sparkVersion);
        sv.setSqlMode(sqlMode);
    }

    private static void useSpark(boolean ansi) {
        SessionVariable sv = connectContext.getSessionVariable();
        sv.setSqlDialect("spark");
        sv.setSparkAnsiEnabled(ansi);
    }

    private static void useStarRocks() {
        connectContext.getSessionVariable().setSqlDialect("StarRocks");
    }

    // ------------------------------------------------ operator level --------------------------------------------

    /** The two sessions of R6 in which the session rule is off: the StarRocks dialect and Spark LEGACY. */
    private static List<Pair<String, SessionVariable>> sessionsWithoutTheSessionRule() {
        SessionVariable starRocks = new SessionVariable();
        starRocks.setSqlDialect("StarRocks");
        SessionVariable sparkLegacy = new SessionVariable();
        sparkLegacy.setSqlDialect("spark");
        sparkLegacy.setSparkAnsiEnabled(false);
        return List.of(Pair.create("StarRocks dialect", starRocks), Pair.create("Spark LEGACY", sparkLegacy));
    }

    private static final class Columns {
        final ColumnRefFactory factory = new ColumnRefFactory();
        final ColumnRefOperator a = factory.create("a", IntegerType.BIGINT, true);
        final ColumnRefOperator b = factory.create("b", IntegerType.BIGINT, true);

        /** {@code spark_int_divide(a, b, evalMode)}, a fresh instance per call like the translator builds. */
        CallOperator intDivide(int evalMode) {
            return new CallOperator(INT_DIVIDE, IntegerType.BIGINT,
                    List.of(a, b, ConstantOperator.createTinyInt((byte) evalMode)));
        }

        /** {@code case when b <> 0 then <then> [else 0] end}. */
        CaseWhenOperator guarded(ScalarOperator then, boolean withElse) {
            return new CaseWhenOperator(IntegerType.BIGINT, null,
                    withElse ? ConstantOperator.createBigint(0) : null,
                    List.of(BinaryPredicateOperator.ne(b, ConstantOperator.createBigint(0)), then));
        }

        ColumnRefOperator output(String name) {
            return factory.create(name, IntegerType.BIGINT, true);
        }
    }

    private static boolean containsCall(ScalarOperator operator, String fnName) {
        return ScalarOperatorUtil.getStream(operator)
                .anyMatch(op -> op instanceof CallOperator
                        && fnName.equalsIgnoreCase(((CallOperator) op).getFnName()));
    }

    private static boolean anyContainsCall(Collection<ScalarOperator> operators, String fnName) {
        return operators.stream().anyMatch(op -> containsCall(op, fnName));
    }

    private static Projection reuse(Columns columns, Map<ColumnRefOperator, ScalarOperator> outputs,
                                    SessionVariable session) {
        boolean unconditionalOnly = ScalarOperatorsReuse.allowThrowException(session);
        return ScalarOperatorsReuse.rewriteProjectionOrLambdaExpr(new Projection(new LinkedHashMap<>(outputs)),
                columns.factory, unconditionalOnly);
    }

    @Test
    public void testAnsiIntDivideStaysInBranchWhateverTheSession() {
        for (Pair<String, SessionVariable> session : sessionsWithoutTheSessionRule()) {
            Assertions.assertFalse(ScalarOperatorsReuse.allowThrowException(session.second),
                    session.first + ": the session rule must stay off (unchanged native semantics)");
            Columns columns = new Columns();
            Map<ColumnRefOperator, ScalarOperator> outputs = new LinkedHashMap<>();
            outputs.put(columns.output("c1"), columns.guarded(columns.intDivide(1), false));
            outputs.put(columns.output("c2"), columns.guarded(columns.intDivide(1), true));

            Projection result = reuse(columns, outputs, session.second);
            Assertions.assertFalse(anyContainsCall(result.getCommonSubOperatorMap().values(), INT_DIVIDE),
                    session.first + ": spark_int_divide(a, b, 1) is only evaluated under `b <> 0`, so it must not be "
                            + "hoisted into the common map: " + result.getCommonSubOperatorMap());
            Assertions.assertTrue(anyContainsCall(result.getColumnRefMap().values(), INT_DIVIDE),
                    session.first + ": the division must still be in the outputs: " + result.getColumnRefMap());
        }
    }

    @Test
    public void testAnsiIntDivideNestedInAnAdditionStaysInBranchWhateverTheSession() {
        // `10 div a + 1` under ANSI: the addition holds the raising division, so it raises as well
        for (Pair<String, SessionVariable> session : sessionsWithoutTheSessionRule()) {
            Columns columns = new Columns();
            Map<ColumnRefOperator, ScalarOperator> outputs = new LinkedHashMap<>();
            for (String name : new String[] {"c1", "c2"}) {
                CallOperator plusOne = new CallOperator("spark_add", IntegerType.BIGINT,
                        List.of(columns.intDivide(1), ConstantOperator.createBigint(1),
                                ConstantOperator.createTinyInt((byte) 0)));
                outputs.put(columns.output(name), columns.guarded(plusOne, name.equals("c2")));
            }
            Projection result = reuse(columns, outputs, session.second);
            Assertions.assertFalse(anyContainsCall(result.getCommonSubOperatorMap().values(), INT_DIVIDE),
                    session.first + ": " + result.getCommonSubOperatorMap());
        }
    }

    @Test
    public void testOnlyTheRaisingSubexpressionStaysInBranch() {
        // per subexpression, not per projection: a harmless expression shared by the same branches is still reused
        for (Pair<String, SessionVariable> session : sessionsWithoutTheSessionRule()) {
            Columns columns = new Columns();
            Map<ColumnRefOperator, ScalarOperator> outputs = new LinkedHashMap<>();
            outputs.put(columns.output("c1"), columns.guarded(columns.intDivide(1), false));
            outputs.put(columns.output("c2"), columns.guarded(columns.intDivide(1), true));
            for (String name : new String[] {"c3", "c4"}) {
                CallOperator abs = new CallOperator("abs", IntegerType.BIGINT,
                        List.of(new CallOperator("add", IntegerType.BIGINT, List.of(columns.a, columns.b))));
                outputs.put(columns.output(name), columns.guarded(abs, name.equals("c4")));
            }
            Projection result = reuse(columns, outputs, session.second);
            Collection<ScalarOperator> common = result.getCommonSubOperatorMap().values();
            Assertions.assertFalse(anyContainsCall(common, INT_DIVIDE), session.first + ": " + common);
            Assertions.assertTrue(anyContainsCall(common, "abs"),
                    session.first + ": the harmless abs(a + b) must keep its reuse: " + common);
        }
    }

    @Test
    public void testAnsiIntDivideWithAnUnconditionalOccurrenceIsStillHoisted() {
        // evaluated on every row anyway, so hoisting changes nothing (the same rule as the ANSI session)
        for (Pair<String, SessionVariable> session : sessionsWithoutTheSessionRule()) {
            Columns columns = new Columns();
            Map<ColumnRefOperator, ScalarOperator> outputs = new LinkedHashMap<>();
            outputs.put(columns.output("c0"), new CallOperator("abs", IntegerType.BIGINT,
                    List.of(columns.intDivide(1))));
            outputs.put(columns.output("c1"), columns.guarded(columns.intDivide(1), true));
            Projection result = reuse(columns, outputs, session.second);
            Assertions.assertTrue(anyContainsCall(result.getCommonSubOperatorMap().values(), INT_DIVIDE),
                    session.first + ": " + result.getCommonSubOperatorMap());
        }
    }

    @Test
    public void testLegacyEvalModeIsStillHoisted() {
        // control: eval_mode = 0 returns NULL on a zero divisor, so the reuse rule is the one before R6
        for (Pair<String, SessionVariable> session : sessionsWithoutTheSessionRule()) {
            Columns columns = new Columns();
            Map<ColumnRefOperator, ScalarOperator> outputs = new LinkedHashMap<>();
            outputs.put(columns.output("c1"), columns.guarded(columns.intDivide(0), false));
            outputs.put(columns.output("c2"), columns.guarded(columns.intDivide(0), true));
            Projection result = reuse(columns, outputs, session.second);
            Assertions.assertTrue(anyContainsCall(result.getCommonSubOperatorMap().values(), INT_DIVIDE),
                    session.first + ": spark_int_divide(a, b, 0) must still be hoisted: "
                            + result.getCommonSubOperatorMap());
        }
    }

    // ------------------------------------------------ views, full plan ------------------------------------------

    private static void createView(String name, String select) throws Exception {
        // starRocksAssert.withView parses with the StarRocks grammar only; parse in the session dialect (Spark)
        CreateViewStmt createView = (CreateViewStmt) SqlParser.parse("CREATE VIEW " + name + " AS " + select,
                connectContext.getSessionVariable()).get(0);
        Analyzer.analyze(createView, connectContext);
        GlobalStateMgr.getCurrentState().getLocalMetastore().createView(createView);
    }

    private static void dropView(String name) throws Exception {
        useStarRocks();
        starRocksAssert.dropView(name);
    }

    private static void collect(PlanNode node, List<Expr> common, List<Expr> outputs, List<Expr> conjuncts) {
        if (node instanceof ProjectNode) {
            common.addAll(((ProjectNode) node).getCommonSlotMap().values());
            outputs.addAll(((ProjectNode) node).getSlotMap().values());
        }
        conjuncts.addAll(node.getConjuncts());
        for (PlanNode child : node.getChildren()) {
            collect(child, common, outputs, conjuncts);
        }
    }

    private static boolean sqlContains(Collection<Expr> exprs, String token) {
        return exprs.stream().anyMatch(e -> ExprToSql.toSql(e).toLowerCase(Locale.ROOT).contains(token));
    }

    private static final String CASE_VIEW_SELECT = "select v1 as id, "
            + "case when v2 <> 0 then 10 div v2 + 1 end as c1, "
            + "case when v2 <> 0 then 10 div v2 + 1 else 0 end as c2 from t0";

    private static void assertDivisionStaysInBranch(String session, String sql) throws Exception {
        Pair<StatementBase, ExecPlan> planned = getPlanAndFragment(sql);
        String explain = planned.second.getExplainString(TExplainLevel.NORMAL);
        List<Expr> common = new ArrayList<>();
        List<Expr> outputs = new ArrayList<>();
        for (PlanFragment fragment : planned.second.getFragments()) {
            collect(fragment.getPlanRoot(), common, outputs, new ArrayList<>());
        }
        Assertions.assertFalse(sqlContains(common, INT_DIVIDE),
                session + ": the ANSI view's spark_int_divide(10, v2, 1) is in the common map, so the backend "
                        + "evaluates it on the row v2 = 0 and raises DIVIDE_BY_ZERO:\n" + sql + "\n" + explain);
        Assertions.assertTrue(sqlContains(outputs, INT_DIVIDE),
                session + ": the division must still be in the CASE outputs:\n" + sql + "\n" + explain);
    }

    @Test
    public void testAnsiViewDivisionStaysInBranchInLegacyAndStarRocksSessions() throws Exception {
        String view = "spark_r6_case_view";
        useSpark(true);
        createView(view, CASE_VIEW_SELECT);
        try {
            String sql = "select id, c1, c2 from " + view;
            // the session that created it: protected by the session rule since T4
            assertDivisionStaysInBranch("Spark ANSI", sql);
            useSpark(false);
            assertDivisionStaysInBranch("Spark LEGACY", sql);
            useStarRocks();
            assertDivisionStaysInBranch("StarRocks dialect", sql);
        } finally {
            dropView(view);
        }
    }

    @Test
    public void testLegacyViewDivisionIsStillHoisted() throws Exception {
        // control: a view created under LEGACY has spark_int_divide(10, v2, 0); the reuse is the one before R6
        String view = "spark_r6_case_view_legacy";
        useSpark(false);
        createView(view, CASE_VIEW_SELECT);
        try {
            for (String dialect : new String[] {"spark", "StarRocks"}) {
                connectContext.getSessionVariable().setSqlDialect(dialect);
                String sql = "select id, c1, c2 from " + view;
                Pair<StatementBase, ExecPlan> planned = getPlanAndFragment(sql);
                List<Expr> common = new ArrayList<>();
                for (PlanFragment fragment : planned.second.getFragments()) {
                    collect(fragment.getPlanRoot(), common, new ArrayList<>(), new ArrayList<>());
                }
                Assertions.assertTrue(sqlContains(common, INT_DIVIDE), dialect + ": "
                        + planned.second.getExplainString(TExplainLevel.NORMAL));
            }
        } finally {
            dropView(view);
        }
    }

    @Test
    public void testNativeDialectDivisionIsStillHoisted() throws Exception {
        // control: the StarRocks dialect never builds a raising node, its plan keeps the native reuse
        useStarRocks();
        String sql = "select case when v2 <> 0 then 10 div v2 + 1 end, "
                + "case when v2 <> 0 then 10 div v2 + 1 else 0 end from t0";
        String plan = getFragmentPlan(sql);
        Assertions.assertTrue(plan.contains("common expressions"), plan);
        Assertions.assertFalse(plan.toLowerCase(Locale.ROOT).contains("spark_"), plan);
    }

    // ------------------------------------------------ conjunct grouping (5a solution A) -------------------------

    private static boolean isAndOfGuardAndDivision(Expr conjunct) {
        if (!(conjunct instanceof CompoundPredicate)
                || ((CompoundPredicate) conjunct).getOp() != CompoundPredicate.Operator.AND) {
            return false;
        }
        String sql = ExprToSql.toSql(conjunct).toLowerCase(Locale.ROOT);
        return (sql.contains("<> 0") || sql.contains("!= 0")) && sql.contains(INT_DIVIDE);
    }

    @Test
    public void testAnsiViewConjunctsStayGroupedInLegacyAndStarRocksSessions() throws Exception {
        String view = "spark_r6_where_view";
        useSpark(true);
        createView(view, "select v1, v2 from t0 where v2 <> 0 and 10 div v2 > 1");
        try {
            String sql = "select v1 from " + view;
            String[][] sessions = { {"spark", "true"}, {"spark", "false"}, {"StarRocks", "false"} };
            for (String[] session : sessions) {
                connectContext.getSessionVariable().setSqlDialect(session[0]);
                connectContext.getSessionVariable().setSparkAnsiEnabled(Boolean.parseBoolean(session[1]));
                Pair<StatementBase, ExecPlan> planned = getPlanAndFragment(sql);
                List<Expr> conjuncts = new ArrayList<>();
                for (PlanFragment fragment : planned.second.getFragments()) {
                    collect(fragment.getPlanRoot(), new ArrayList<>(), new ArrayList<>(), conjuncts);
                }
                Assertions.assertTrue(conjuncts.stream().anyMatch(
                                SparkAnsiReuseAcrossSessionsTest::isAndOfGuardAndDivision),
                        session[0] + " ansi=" + session[1] + ": the view's `v2 <> 0 and 10 div v2 > 1` must stay one "
                                + "AND expression, got " + conjuncts.size() + " conjuncts:\n"
                                + planned.second.getExplainString(TExplainLevel.NORMAL));
            }
        } finally {
            dropView(view);
        }
    }
}
