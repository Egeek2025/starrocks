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

import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.expression.CaseExpr;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.ExprToSql;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.type.Type;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * An aggregate with {@code FILTER (WHERE cond)} has the Spark semantics of the same aggregate over the rows the
 * condition accepts (sr-fork-review c-fe-functions.md C-01). The parser renamed it to the StarRocks combinator
 * {@code <agg>_if(args..., cond)}, which no Spark rule knows, so it ran the native aggregate: measured in README.md,
 * {@code stddev(x) FILTER (WHERE x > 0)} of {1, 2, 3, 4} gave the population 1.118033988749895 instead of the sample
 * 1.2909944487358056 (variance 1.25 instead of 1.6666666666666667).
 *
 * <p>Each case compares the analysis of the filtered call with the analysis of the same call without the filter:
 * the same aggregate functions (a combinator form {@code <name>_if} of the same function counts as the same), the
 * same result type, and the filter column is still read by the aggregate.
 */
public class SparkAggregateFilterTest extends SparkTestBase {

    private static final String FILTER = " filter (where td > 0)";

    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
    }

    @AfterEach
    public void resetAnsi() {
        connectContext.getSessionVariable().setSparkAnsiEnabled(false);
    }

    private static SelectRelation select(String aggregate) {
        QueryStatement statement = (QueryStatement) analyzeSuccess("select " + aggregate + " from tall");
        return (SelectRelation) statement.getQueryRelation();
    }

    private static List<String> names(SelectRelation relation, boolean stripCombinator) {
        List<String> names = new ArrayList<>();
        for (FunctionCallExpr call : relation.getAggregate()) {
            String name = call.getFunctionName().toLowerCase(Locale.ROOT);
            if (stripCombinator && name.endsWith("_if")) {
                name = name.substring(0, name.length() - "_if".length());
            }
            names.add(name);
        }
        return names;
    }

    /** {@code aggregate FILTER (WHERE td > 0)} analyzes to the aggregate {@code aggregate} analyzes to. */
    private static void assertFilterKeepsTheSparkAggregate(String aggregate, boolean ansi) {
        connectContext.getSessionVariable().setSparkAnsiEnabled(ansi);
        String label = aggregate + FILTER + " (ansi=" + ansi + ")";
        SelectRelation plain = select(aggregate);
        SelectRelation filtered = select(aggregate + FILTER);

        Assertions.assertEquals(names(plain, false), names(filtered, true), label + ": the aggregate functions");
        Type plainType = plain.getOutputExpression().get(0).getType();
        Type filteredType = filtered.getOutputExpression().get(0).getType();
        Assertions.assertEquals(plainType, filteredType,
                label + ": the result type, " + plainType.toSql() + " without the filter, " + filteredType.toSql()
                        + " with it");
        boolean readsTheFilter = false;
        for (FunctionCallExpr call : filtered.getAggregate()) {
            readsTheFilter |= ExprToSql.toSql(call).toLowerCase(Locale.ROOT).contains("td");
        }
        Assertions.assertTrue(readsTheFilter, label + ": the filter is dropped: " + filtered.getAggregate());
    }

    @Test
    public void testSampleStatisticsKeepTheSparkFunction() {
        // trap 1: the Spark stddev/std/variance are the sample statistics, the StarRocks ones the population ones
        for (boolean ansi : new boolean[] {false, true}) {
            assertFilterKeepsTheSparkAggregate("stddev(tc)", ansi);
            assertFilterKeepsTheSparkAggregate("std(tc)", ansi);
            assertFilterKeepsTheSparkAggregate("variance(tc)", ansi);
        }
    }

    @Test
    public void testDecimalAggregatesKeepTheSparkResultType() {
        // tj is decimal(9, 3): Spark's avg is decimal(13, 7) and sum decimal(19, 3), the native avg_if/sum_if differ
        for (boolean ansi : new boolean[] {false, true}) {
            assertFilterKeepsTheSparkAggregate("avg(tj)", ansi);
            assertFilterKeepsTheSparkAggregate("sum(tj)", ansi);
        }
    }

    @Test
    public void testPercentileApproxKeepsTheSparkFunction() {
        // Spark returns an element of the input (INT here); the native t-digest percentile_approx_if a DOUBLE
        assertFilterKeepsTheSparkAggregate("percentile_approx(tc, 0.5)", false);
        assertFilterKeepsTheSparkAggregate("percentile_approx(tc, 0.5)", true);
    }

    @Test
    public void testAnsiIntegerSumKeepsTheOverflowCheck() {
        // ANSI sum(int) is spark_sum with the eval mode, which raises ARITHMETIC_OVERFLOW
        assertFilterKeepsTheSparkAggregate("sum(tc)", true);
    }

    @Test
    public void testCountOfAColumnWithFilter() {
        // count_if has one argument; count(col) FILTER (WHERE c) counts the non-NULL col of the accepted rows
        assertFilterKeepsTheSparkAggregate("count(tc)", false);
    }

    @Test
    public void testMaxByMinByFilterGuardsTheOrdering() {
        // The native combinator max_by_if merges the condition into the null map of the first nullable argument,
        // the value: a rejected row still competes with its ordering and wins with a NULL value (live/c.md NF-1,
        // max_by(v, o) FILTER (WHERE o < 4) over o = 1..4 gave NULL, Spark 30). Spark's MaxMinBy skips a row whose
        // ordering is NULL (MaxByAndMinBy.scala updateExpressions), and so does the native max_by: the filter
        // becomes CASE WHEN cond THEN ordering END and the value is left as it is.
        List<org.junit.jupiter.api.function.Executable> checks = new ArrayList<>();
        for (String name : new String[] {"max_by", "min_by"}) {
            for (boolean ansi : new boolean[] {false, true}) {
                checks.add(() -> {
                    connectContext.getSessionVariable().setSparkAnsiEnabled(ansi);
                    SelectRelation relation = select(name + "(tc, tb)" + FILTER);
                    Assertions.assertEquals(List.of(name), names(relation, false), name + " (ansi=" + ansi + ")");
                    FunctionCallExpr call = relation.getAggregate().get(0);
                    Assertions.assertEquals(2, call.getChildren().size(), ExprToSql.toSql(call));
                    String value = ExprToSql.toSql(call.getChild(0)).toLowerCase(Locale.ROOT);
                    String ordering = ExprToSql.toSql(call.getChild(1)).toLowerCase(Locale.ROOT);
                    Assertions.assertFalse(value.contains("td"), "the value is not filtered: " + value);
                    Assertions.assertTrue(ordering.contains("case") && ordering.contains("td")
                            && ordering.contains("tb"), "the ordering carries the filter: " + ordering);
                });
            }
        }
        Assertions.assertAll(checks);
    }

    @Test
    public void testArrayAggFilterIsCollectListFilter() {
        // array_agg is Spark's alias of collect_list, which drops NULL; the native array_agg_if keeps a NULL
        // element for every rejected row (live/c.md N-3: [null,2,3], Spark [2,3])
        for (boolean ansi : new boolean[] {false, true}) {
            connectContext.getSessionVariable().setSparkAnsiEnabled(ansi);
            List<String> arrayAgg = names(select("array_agg(tc)" + FILTER), false);
            Assertions.assertEquals(names(select("collect_list(tc)" + FILTER), false), arrayAgg);
            Assertions.assertFalse(arrayAgg.contains("array_agg_if"), arrayAgg.toString());
        }
    }

    @Test
    public void testFormsThatWorkTodayAreUnchanged() {
        // guards for the fix: count(*) keeps count_if(cond), the LEGACY integer sum/avg are the native ones, and
        // collect_list already wraps its argument in a CASE
        assertFilterKeepsTheSparkAggregate("count(*)", false);
        assertFilterKeepsTheSparkAggregate("count(*)", true);
        assertFilterKeepsTheSparkAggregate("sum(tc)", false);
        assertFilterKeepsTheSparkAggregate("avg(tc)", false);
        assertFilterKeepsTheSparkAggregate("min(tc)", true);
        assertFilterKeepsTheSparkAggregate("collect_list(tc)", false);
    }

    private static List<Expr> collect(List<FunctionCallExpr> aggregates, java.util.function.Predicate<Expr> test) {
        List<Expr> found = new ArrayList<>();
        for (FunctionCallExpr aggregate : aggregates) {
            collectInto(aggregate, test, found);
        }
        return found;
    }

    private static void collectInto(Expr expr, java.util.function.Predicate<Expr> test, List<Expr> found) {
        if (test.test(expr)) {
            found.add(expr);
        }
        for (Expr child : expr.getChildren()) {
            collectInto(child, test, found);
        }
    }

    private static boolean isCall(Expr expr, String prefix) {
        return expr instanceof FunctionCallExpr
                && ((FunctionCallExpr) expr).getFunctionName().toLowerCase(Locale.ROOT).startsWith(prefix);
    }

    @Test
    public void testFilterGuardsTheRaisingValueWithOneCase() {
        // ANSI: cast(ta as int) raises on a non-digit string; the rows the filter rejects must not reach it, so the
        // cast is the THEN of the one CASE whose WHEN is the filter, and it is not evaluated anywhere else
        connectContext.getSessionVariable().setSparkAnsiEnabled(true);
        SelectRelation relation = select("sum(cast(ta as int)) filter (where ta rlike '^[0-9]+$')");
        List<FunctionCallExpr> aggregates = relation.getAggregate();
        List<Expr> cases = collect(aggregates, e -> e instanceof CaseExpr);
        Assertions.assertEquals(1, cases.size(), aggregates.toString());
        CaseExpr filter = (CaseExpr) cases.get(0);
        Assertions.assertTrue(ExprToSql.toSql(filter.getChild(0)).contains("0-9"), ExprToSql.toSql(filter));
        List<Expr> casts = collect(aggregates, e -> isCall(e, "spark_string_to_int"));
        Assertions.assertEquals(1, casts.size(), aggregates.toString());
        List<Expr> castsInThen = new ArrayList<>();
        collectInto(filter.getChild(1), e -> isCall(e, "spark_string_to_int"), castsInThen);
        Assertions.assertEquals(1, castsInThen.size(), ExprToSql.toSql(filter));
    }

    @Test
    public void testNondeterministicFilterIsEvaluatedOnce() {
        // the native form of a DECIMAL avg is a sum and a count of the argument; with the filter in the argument a
        // rand() would be drawn twice per row and the two would count different rows
        for (boolean ansi : new boolean[] {false, true}) {
            connectContext.getSessionVariable().setSparkAnsiEnabled(ansi);
            for (String aggregate : new String[] {"avg(tj)", "sum(tj)", "stddev(tc)"}) {
                SelectRelation relation = select(aggregate + " filter (where rand() > 0.5)");
                List<Expr> rands = collect(relation.getAggregate(), e -> e instanceof FunctionCallExpr
                        && ((FunctionCallExpr) e).getFunctionName().toLowerCase(Locale.ROOT).contains("rand"));
                Assertions.assertEquals(1, rands.size(),
                        aggregate + " (ansi=" + ansi + "): " + relation.getAggregate());
            }
        }
    }
}
