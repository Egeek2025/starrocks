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
import com.starrocks.planner.PlanNode;
import com.starrocks.qe.SessionVariable;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.ast.expression.CompoundPredicate;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.ExprToSql;
import com.starrocks.sql.optimizer.operator.OperatorType;
import com.starrocks.sql.optimizer.operator.scalar.BinaryPredicateOperator;
import com.starrocks.sql.optimizer.operator.scalar.CollectionElementOperator;
import com.starrocks.sql.optimizer.operator.scalar.ColumnRefOperator;
import com.starrocks.sql.optimizer.operator.scalar.ConstantOperator;
import com.starrocks.sql.optimizer.operator.scalar.ScalarOperator;
import com.starrocks.sql.plan.ExecPlan;
import com.starrocks.thrift.TExplainLevel;
import com.starrocks.type.IntegerType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Phase 2 batch 4 (T4), the FE side: the Spark dialect ANSI statement evaluates a raising expression lazily, so
 * the optimizer must not hoist it out of its conditional branch and the FE must not fold a conditional branch
 * eagerly. See {@code batch4-T4.md} section 3.4 and {@code research/evidence-p2/out-t4-42-true.txt}.
 *
 * <p>These tests are red until T4 is implemented: {@link SparkRaisingFunctions#skipConditionalReuse} returns
 * false, so {@code ScalarOperatorsReuse} still hoists the expression, and {@code 1/0} is still folded by the
 * legacy {@code divide} implementation instead of reaching the backend as {@code spark_divide}.
 */
public class SparkAnsiLazyEvaluationTest extends SparkTestBase {
    /**
     * Each query evaluates the same expression twice, and both occurrences are a later child of CASE / IF /
     * COALESCE / AND / OR, the positions Spark evaluates lazily.
     */
    private static final String[] CONDITIONAL_RIGHT_SIDE_QUERIES = {
            "select case when v1 > 0 then v1 + v2 else 0 end, " +
                    "case when v2 > 0 then v1 + v2 else 0 end from t0",
            "select if(v1 > 0, v1 + v2, 0), if(v2 > 0, v1 + v2, 0) from t0",
            "select coalesce(v1, v1 + v2), coalesce(v2, v1 + v2) from t0",
            "select (v1 <> 0) and (10 div v1 > 1), (v2 <> 0) and (10 div v1 > 1) from t0",
            "select (v1 = 0) or (10 div v1 > 1), (v2 = 0) or (10 div v1 > 1) from t0",
    };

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

    private static void useSparkAnsi(boolean ansi) {
        SessionVariable sv = connectContext.getSessionVariable();
        sv.setSqlDialect("spark");
        sv.setSparkAnsiEnabled(ansi);
    }

    // ------------------------------------------------ common subexpression reuse --------------------------------

    @Test
    public void testConditionalRaisingExpressionIsNotReusedInSparkAnsi() throws Exception {
        useSparkAnsi(true);
        for (String sql : CONDITIONAL_RIGHT_SIDE_QUERIES) {
            String plan = getFragmentPlan(sql);
            Assertions.assertFalse(plan.contains("common expressions"),
                    "a conditional raising expression must stay in its branch, but the plan hoists it:\n"
                            + sql + "\n" + plan);
        }
    }

    @Test
    public void testConditionalExpressionIsStillReusedWhenAnsiIsOff() throws Exception {
        useSparkAnsi(false);
        for (String sql : CONDITIONAL_RIGHT_SIDE_QUERIES) {
            String plan = getFragmentPlan(sql);
            Assertions.assertTrue(plan.contains("common expressions"),
                    "ANSI=false keeps the previous reuse behavior:\n" + sql + "\n" + plan);
        }
    }

    @Test
    public void testOtherDialectStillReusesEvenWithSparkAnsiEnabled() throws Exception {
        SessionVariable sv = connectContext.getSessionVariable();
        sv.setSqlDialect("starrocks");
        sv.setSparkAnsiEnabled(true);
        // the same shape without the Spark rewrite: abs(v1 + v2) in the two CASE branches
        String sql = "select case when v1 > 0 then abs(v1 + v2) else 0 end, "
                + "case when v2 > 0 then abs(v1 + v2) else 0 end from t0";
        String plan = getFragmentPlan(sql);
        Assertions.assertTrue(plan.contains("common expressions"), plan);
    }

    @Test
    public void testUnconditionalRaisingExpressionIsStillReusedInSparkAnsi() throws Exception {
        useSparkAnsi(true);
        // the first occurrence is evaluated for every row, so hoisting it changes nothing
        String sql = "select v1 + v2, if(v1 > 0, v1 + v2, 0) from t0";
        String plan = getFragmentPlan(sql);
        Assertions.assertTrue(plan.contains("common expressions"), plan);
    }

    // ------------------------------------------------ constant folding ------------------------------------------

    @Test
    public void testConditionalDivisionIsNotRaisedInTheFe() throws Exception {
        useSparkAnsi(true);
        // Spark: false branch, so 1/0 is never evaluated and the statement returns NULL
        String plan = getFragmentPlan("select case when false then 1/0 end from t0");
        Assertions.assertTrue(plan.contains("NULL"), plan);
    }

    @Test
    public void testNonConditionalDivisionReachesTheBackend() throws Exception {
        useSparkAnsi(true);
        // The FE must keep the call: the backend raises [DIVIDE_BY_ZERO] at runtime. Folding it to NULL in the
        // FE would silently lose the Spark error.
        String plan = getFragmentPlan("select 1/0 from t0");
        Assertions.assertTrue(plan.contains("spark_divide"),
                "select 1/0 must reach the backend as spark_divide:\n" + plan);
    }

    @Test
    public void testConstantDecimalDivisionByZeroReachesTheBackend() throws Exception {
        useSparkAnsi(true);
        // ansi_an_48 / ansi_err_09: Spark ANSI raises [DIVIDE_BY_ZERO] for 1.0/0 and 1.5/0
        // (tools/spark-compat/diff/results/spark_LEGACY_ansi.jsonl lines 105 and 140), where StarRocks returned
        // NULL. The frontend used to fold the constant DECIMAL division into a bare NULL, so the statement ran in
        // the frontend and the error was lost. The division call has to stay in the optimized plan: the backend
        // raises. Since review round 1 (R1) the DECIMAL division is spark_decimal_divide, which computes Spark's
        // quotient itself instead of checking the native one.
        for (String sql : new String[] {"select 1.0/0 from t0", "select 1.5/0 from t0"}) {
            String plan = getFragmentPlan(sql);
            Assertions.assertTrue(plan.contains("spark_decimal_divide"),
                    sql + " must keep spark_decimal_divide:\n" + plan);
        }
        // LEGACY keeps the same call: the backend returns NULL for the zero divisor there
        useSparkAnsi(false);
        String legacy = getFragmentPlan("select 1.5/0 from t0");
        Assertions.assertTrue(legacy.contains("spark_decimal_divide"), legacy);
    }

    // ------------------------------------------------ the raising function list --------------------------------

    @Test
    public void testFeRaisingFunctionListMatchesBackend() throws IOException {
        Path header = locateRaisingFunctionsHeader();
        String source = Files.readString(header);
        Assertions.assertTrue(source.contains("kSparkRaisingFunctions"),
                "the backend header no longer defines the union constant kSparkRaisingFunctions: " + header);
        assertSameFunctions("kSparkEvalModeRaisingFunctions", SparkRaisingFunctions.EVAL_MODE_FUNCTIONS,
                header, source);
        assertSameFunctions("kSparkAlwaysRaisingFunctions", SparkRaisingFunctions.ALWAYS_RAISING_FUNCTIONS,
                header, source);
    }

    private static void assertSameFunctions(String backendConstant, Set<String> feFunctions, Path header,
                                            String source) {
        int start = source.indexOf(backendConstant);
        Assertions.assertTrue(start >= 0, "no " + backendConstant + " in " + header);
        int open = source.indexOf('{', start);
        int close = source.indexOf("};", open);
        Assertions.assertTrue(open > 0 && close > open, "cannot find the body of " + backendConstant);

        Set<String> backend = new LinkedHashSet<>();
        Matcher matcher = Pattern.compile("\"([a-z0-9_]+)\"").matcher(source.substring(open, close));
        while (matcher.find()) {
            backend.add(matcher.group(1));
        }
        Assertions.assertFalse(backend.isEmpty(), backendConstant + " is empty in " + header);

        List<String> fe = new ArrayList<>(feFunctions);
        List<String> be = new ArrayList<>(backend);
        Collections.sort(fe);
        Collections.sort(be);
        Assertions.assertEquals(fe, be,
                "SparkRaisingFunctions and " + backendConstant + " in " + header + " must list the same functions");
    }

    /** The FE tests run from the module directory; walk up to the checkout that holds {@code fe} and {@code be}. */
    private static Path locateRaisingFunctionsHeader() {
        Path dir = Paths.get(System.getProperty("user.dir")).toAbsolutePath();
        for (Path current = dir; current != null; current = current.getParent()) {
            Path candidate = current.resolve("be/src/exprs/spark_errors.h");
            if (Files.isRegularFile(candidate)) {
                return candidate;
            }
        }
        Assertions.fail("be/src/exprs/spark_errors.h is not under any parent of " + dir
                + "; run the FE tests from a full checkout");
        return null;
    }

    /**
     * An array access is not a function call, so the name lists cannot describe it: the kinds the backend reports
     * through {@code ArrayElementExpr::may_raise_error()} (be/src/exprs/array_element_expr.cpp) have to be
     * recognized at the operator level as well, or the OLAP scan would split {@code size(a) > 1 and a[1] = 3}
     * into two independent predicates and the backend would raise INVALID_ARRAY_INDEX on a row the guard
     * excludes.
     *
     * <p>Red before the audit fix (audit-b3-fable.md, F-7): {@code containsRaisingFunction} only looked at
     * {@code CallOperator}, so every assertTrue below was false.
     */
    @Test
    public void testRaisingArrayAccessIsARaisingExpression() {
        ColumnRefOperator array = new ColumnRefOperator(1, IntegerType.INT, "a", true);
        ConstantOperator index = ConstantOperator.createInt(1);
        int[] raising = {1, 3, 4, 5};
        for (int kind : raising) {
            Assertions.assertTrue(SparkRaisingFunctions.isRaisingArrayAccess(kind), "kind " + kind);
            ScalarOperator access = new CollectionElementOperator(IntegerType.INT, array, index, false, kind);
            Assertions.assertTrue(SparkRaisingFunctions.containsRaisingFunction(access), "kind " + kind);
            // nested under a comparison, the shape of a scan conjunct
            ScalarOperator conjunct = BinaryPredicateOperator.eq(access, ConstantOperator.createInt(3));
            Assertions.assertTrue(SparkRaisingFunctions.containsRaisingFunction(conjunct), "kind " + kind);
        }
        int[] quiet = {0, 2, 6};
        for (int kind : quiet) {
            Assertions.assertFalse(SparkRaisingFunctions.isRaisingArrayAccess(kind), "kind " + kind);
            ScalarOperator access = new CollectionElementOperator(IntegerType.INT, array, index, false, kind);
            Assertions.assertFalse(SparkRaisingFunctions.containsRaisingFunction(access), "kind " + kind);
        }
        // the Trino dialect bounds check is not a Spark array access and must not join the Spark rule
        ScalarOperator trino = new CollectionElementOperator(IntegerType.INT, array, index, true);
        Assertions.assertFalse(SparkRaisingFunctions.containsRaisingFunction(trino));
    }

    /**
     * Review round 1 (R8): the Spark kind joined the hash of the operator, which also changed the hash of every
     * StarRocks array access (kind 0) and with it the iteration order of the hash containers that hold them. A
     * StarRocks access keeps the hash it had before: {@code Objects.hashCode(opType)}. Before the fix it was
     * {@code Objects.hashCode(opType, 0)}, a different number, and the first assertion fails.
     */
    @Test
    public void testDefaultDialectArrayAccessKeepsItsHash() {
        ColumnRefOperator array = new ColumnRefOperator(1, IntegerType.INT, "a", true);
        ConstantOperator index = ConstantOperator.createInt(1);
        CollectionElementOperator plain = new CollectionElementOperator(IntegerType.INT, array, index, false);
        Assertions.assertEquals(com.google.common.base.Objects.hashCode(OperatorType.COLLECTION_ELEMENT),
                plain.hashCodeSelf());
        CollectionElementOperator trino = new CollectionElementOperator(IntegerType.INT, array, index, true);
        Assertions.assertEquals(plain.hashCodeSelf(), trino.hashCodeSelf());
        // a Spark kind still separates the operators that must not be merged
        CollectionElementOperator spark = new CollectionElementOperator(IntegerType.INT, array, index, false, 1);
        Assertions.assertNotEquals(plain.hashCodeSelf(), spark.hashCodeSelf());
        Assertions.assertNotEquals(plain, spark);
    }

    // ------------------------------------------------ predicate splitting --------------------------------------

    @Test
    public void testRaisingConjunctsStayInOneAndExpression() throws Exception {
        useSparkAnsi(true);
        String sql = "select v1 from t0 where v1 <> 0 and 10 div v1 > 1";
        Pair<StatementBase, ExecPlan> planned = getPlanAndFragment(sql);
        List<Expr> conjuncts = new ArrayList<>();
        collectConjuncts(planned.second.getTopFragment().getPlanRoot(), conjuncts);

        boolean kept = conjuncts.stream().anyMatch(SparkAnsiLazyEvaluationTest::isAndOfBoundAndDivide);
        Assertions.assertTrue(kept, "Spark evaluates the two sides of `v1 <> 0 and 10 div v1 > 1` lazily inside "
                + "one AND expression, but the optimizer split the conjuncts into " + conjuncts.size()
                + " independent predicates:\n" + sql + "\n"
                + planned.second.getExplainString(TExplainLevel.NORMAL));
    }

    @Test
    public void testNonAnsiOrNonSparkDialectStillSplitsConjuncts() throws Exception {
        String sql = "select v1 from t0 where v1 <> 0 and 10 div v1 > 1";

        useSparkAnsi(false);
        assertSplitWithoutRaisingGuard(sql, "ANSI=false must keep the previous conjunct split");

        SessionVariable sv = connectContext.getSessionVariable();
        sv.setSqlDialect("starrocks");
        sv.setSparkAnsiEnabled(true);
        assertSplitWithoutRaisingGuard(sql,
                "sql_dialect='starrocks' must not use the Spark rule even with spark_ansi_enabled=true");
    }

    private static void assertSplitWithoutRaisingGuard(String sql, String message) throws Exception {
        Pair<StatementBase, ExecPlan> planned = getPlanAndFragment(sql);
        List<Expr> conjuncts = new ArrayList<>();
        collectConjuncts(planned.second.getTopFragment().getPlanRoot(), conjuncts);

        boolean kept = conjuncts.stream().anyMatch(SparkAnsiLazyEvaluationTest::isAndOfBoundAndDivide);
        Assertions.assertFalse(kept, message + ": the two sides stayed inside one AND expression, but they must "
                + "be independent predicates:\n" + sql + "\n"
                + planned.second.getExplainString(TExplainLevel.NORMAL));
        // Sanity check: the division predicate is still there as its own top-level conjunct, so the absence
        // above is not the result of an empty or over-simplified predicate list.
        boolean divideIsItsOwnConjunct = conjuncts.stream()
                .anyMatch(conjunct -> !isAndOfBoundAndDivide(conjunct)
                        && containsDivide(ExprToSql.toSql(conjunct)));
        Assertions.assertTrue(divideIsItsOwnConjunct, message + ": the division predicate is missing or was "
                + "grouped:\n" + sql + "\n" + planned.second.getExplainString(TExplainLevel.NORMAL));
    }

    @Test
    public void testPartitionPredicateStillPushedDownWithRaisingConjunct() throws Exception {
        starRocksAssert.withTable("CREATE TABLE `spark_lazy_part` (\n" +
                "  `dt` bigint NOT NULL COMMENT \"\",\n" +
                "  `v1` bigint NULL COMMENT \"\"\n" +
                ") ENGINE=OLAP\n" +
                "DUPLICATE KEY(`dt`)\n" +
                "PARTITION BY RANGE(`dt`)\n" +
                "(PARTITION p1 VALUES [(\"0\"), (\"10\")), PARTITION p2 VALUES [(\"10\"), (\"20\")))\n" +
                "DISTRIBUTED BY HASH(`dt`) BUCKETS 1\n" +
                "PROPERTIES (\"replication_num\" = \"1\");");
        try {
            useSparkAnsi(true);
            String sql = "select v1 from spark_lazy_part where dt = 5 and v1 <> 0 and 10 div v1 > 1";
            Pair<StatementBase, ExecPlan> planned = getPlanAndFragment(sql);
            String plan = planned.second.getExplainString(TExplainLevel.NORMAL);

            // The raising segment is grouped with its guard, but dt stays an independent predicate, so range
            // partition pruning and the zone map still see it.
            Assertions.assertTrue(plan.contains("partitions=1/2"),
                    "dt = 5 must still prune to one of the two partitions:\n" + sql + "\n" + plan);
            Assertions.assertTrue(plan.contains("PREDICATES:") && plan.contains("dt = 5"),
                    "the dt predicate must stay in the scan:\n" + sql + "\n" + plan);

            List<Expr> conjuncts = new ArrayList<>();
            collectConjuncts(planned.second.getTopFragment().getPlanRoot(), conjuncts);
            boolean kept = conjuncts.stream().anyMatch(SparkAnsiLazyEvaluationTest::isAndOfBoundAndDivide);
            Assertions.assertTrue(kept, "the raising conjunct must stay in one AND expression with its guard "
                    + "(v1 <> 0), but the optimizer split it:\n" + sql + "\n" + plan);
            boolean dtIsIndependent = conjuncts.stream()
                    .anyMatch(conjunct -> !isAndOfBoundAndDivide(conjunct)
                            && ExprToSql.toSql(conjunct).contains("dt = 5"));
            Assertions.assertTrue(dtIsIndependent, "the dt predicate must remain an independent conjunct:\n"
                    + sql + "\n" + plan);
        } finally {
            starRocksAssert.dropTable("spark_lazy_part");
        }
    }

    private static void collectConjuncts(PlanNode node, List<Expr> result) {
        result.addAll(node.getConjuncts());
        for (PlanNode child : node.getChildren()) {
            collectConjuncts(child, result);
        }
    }

    private static boolean isAndOfBoundAndDivide(Expr conjunct) {
        if (!(conjunct instanceof CompoundPredicate)) {
            return false;
        }
        if (((CompoundPredicate) conjunct).getOp() != CompoundPredicate.Operator.AND) {
            return false;
        }
        String sql = ExprToSql.toSql(conjunct);
        boolean hasBound = sql.contains("<> 0") || sql.contains("!= 0");
        return hasBound && containsDivide(sql);
    }

    /**
     * The divide token of either dialect: {@code spark_divide} / {@code spark_int_divide} in the Spark dialect and
     * {@code /}, {@code DIV} in the StarRocks dialect. Lower case so a rendering difference does not hide a
     * mistaken grouping.
     */
    private static boolean containsDivide(String sql) {
        String lowered = sql.toLowerCase(Locale.ROOT);
        return lowered.contains("divide") || lowered.contains(" / ") || lowered.contains(" div ");
    }
}
