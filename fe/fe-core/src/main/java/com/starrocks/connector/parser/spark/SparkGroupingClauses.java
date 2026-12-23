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

import com.google.common.collect.MapMaker;
import com.starrocks.catalog.FunctionSet;
import com.starrocks.sql.analyzer.SemanticException;
import com.starrocks.sql.ast.GroupByClause;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.expression.ArithmeticExpr;
import com.starrocks.sql.ast.expression.BinaryPredicate;
import com.starrocks.sql.ast.expression.BinaryType;
import com.starrocks.sql.ast.expression.CompoundPredicate;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.ExprToSql;
import com.starrocks.sql.ast.expression.ExprUtils;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.FunctionParams;
import com.starrocks.sql.ast.expression.IntLiteral;
import com.starrocks.sql.ast.expression.LambdaFunctionExpr;
import com.starrocks.sql.ast.expression.NullLiteral;
import com.starrocks.sql.ast.expression.Predicate;
import com.starrocks.sql.ast.expression.SlotRef;
import com.starrocks.sql.ast.expression.Subquery;
import com.starrocks.sql.parser.NodePosition;
import com.starrocks.sql.parser.spark.gen.SparkSqlBaseParser;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Reads the shape of a GROUP BY clause from the parse tree. The expression builder needs two facts before the clause
 * itself is built (the SELECT list comes first): whether it is the single empty grouping set that Spark 4.2 plans as
 * a global aggregate, and which columns a {@code grouping_id()} without arguments stands for.
 */
final class SparkGroupingClauses {
    private SparkGroupingClauses() {
    }

    /**
     * {@code GROUP BY GROUPING SETS (())}: exactly one GROUPING SETS, which holds exactly one set, which is empty,
     * and no other GROUP BY expression.
     */
    static boolean isSingleEmptyGroupingSet(SparkSqlBaseParser.AggregationClauseContext ctx) {
        if (ctx == null || ctx.groupingExpressionsWithGroupingAnalytics.size() != 1) {
            return false;
        }
        SparkSqlBaseParser.GroupingAnalyticsContext analytics =
                ctx.groupingExpressionsWithGroupingAnalytics.get(0).groupingAnalytics();
        if (analytics == null || analytics.ROLLUP() != null || analytics.CUBE() != null
                || analytics.groupingElement().size() != 1) {
            return false;
        }
        SparkSqlBaseParser.GroupingSetContext set = analytics.groupingElement(0).groupingSet();
        return set != null && set.LEFT_PAREN() != null && set.expression().isEmpty();
    }

    /**
     * Whether the clause has ROLLUP, CUBE or GROUPING SETS in any spelling.
     */
    static boolean hasGroupingAnalytics(SparkSqlBaseParser.AggregationClauseContext ctx) {
        if (ctx == null) {
            return false;
        }
        if (ctx.groupingExpressionsWithGroupingAnalytics.isEmpty()) {
            return ctx.kind != null;
        }
        return ctx.groupingExpressionsWithGroupingAnalytics.stream().anyMatch(e -> e.groupingAnalytics() != null);
    }

    /**
     * The GROUP BY columns of a clause with ROLLUP, CUBE or GROUPING SETS, in order: the expressions written before
     * WITH ROLLUP / WITH CUBE / GROUPING SETS, or else the distinct expressions of the sets in order of appearance.
     * Spark 3.5 and 4.2 both define {@code grouping_id()} as {@code grouping_id} of these columns. Empty when the
     * clause is a plain GROUP BY, where {@code grouping_id()} is an error.
     */
    static List<SparkSqlBaseParser.ExpressionContext> groupingColumns(
            SparkSqlBaseParser.AggregationClauseContext ctx) {
        List<SparkSqlBaseParser.ExpressionContext> columns = new ArrayList<>();
        if (ctx == null) {
            return columns;
        }
        if (ctx.groupingExpressionsWithGroupingAnalytics.isEmpty()) {
            // GROUP BY a, b [WITH ROLLUP | WITH CUBE | GROUPING SETS (...)]
            if (ctx.kind != null) {
                columns.addAll(ctx.groupingExpressions);
            }
            return columns;
        }
        if (ctx.groupingExpressionsWithGroupingAnalytics.size() != 1
                || ctx.groupingExpressionsWithGroupingAnalytics.get(0).groupingAnalytics() == null) {
            return columns;
        }
        SparkSqlBaseParser.GroupingAnalyticsContext analytics =
                ctx.groupingExpressionsWithGroupingAnalytics.get(0).groupingAnalytics();
        Set<String> seen = new HashSet<>();
        if (analytics.ROLLUP() != null || analytics.CUBE() != null) {
            for (SparkSqlBaseParser.GroupingSetContext set : analytics.groupingSet()) {
                addDistinct(columns, seen, set);
            }
            return columns;
        }
        for (SparkSqlBaseParser.GroupingElementContext element : analytics.groupingElement()) {
            if (element.groupingSet() == null) {
                // a nested ROLLUP / CUBE is not supported by the builder, which reports it
                return new ArrayList<>();
            }
            addDistinct(columns, seen, element.groupingSet());
        }
        return columns;
    }

    private static void addDistinct(List<SparkSqlBaseParser.ExpressionContext> columns, Set<String> seen,
                                    SparkSqlBaseParser.GroupingSetContext set) {
        for (SparkSqlBaseParser.ExpressionContext expression : set.expression()) {
            // the same column twice is one column; the text without case and blanks stands for the expression
            String key = SparkParserUtils.originalText(expression).replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
            if (seen.add(key)) {
                columns.add(expression);
            }
        }
    }

    /**
     * The GROUP BY clause of the query term when it is a plain SELECT, null for set operations, parentheses, FROM
     * statements and everything else.
     */
    static SparkSqlBaseParser.AggregationClauseContext aggregationOf(SparkSqlBaseParser.QueryTermContext term) {
        if (!(term instanceof SparkSqlBaseParser.QueryTermDefaultContext)) {
            return null;
        }
        SparkSqlBaseParser.QueryPrimaryContext primary =
                ((SparkSqlBaseParser.QueryTermDefaultContext) term).queryPrimary();
        if (!(primary instanceof SparkSqlBaseParser.QueryPrimaryDefaultContext)) {
            return null;
        }
        SparkSqlBaseParser.QuerySpecificationContext spec =
                ((SparkSqlBaseParser.QueryPrimaryDefaultContext) primary).querySpecification();
        return spec instanceof SparkSqlBaseParser.RegularQuerySpecificationContext
                ? ((SparkSqlBaseParser.RegularQuerySpecificationContext) spec).aggregationClause() : null;
    }

    /**
     * Batch 31 (audit-b31-fix3.md, P31-10, R1 cluster I): Spark compares the expressions of ROLLUP, CUBE and GROUPING
     * SETS by their canonical form (Expression.semanticEquals: the operands of {@code +}, {@code *}, {@code &},
     * {@code |}, {@code ^}, AND, OR, {@code =} and {@code <=>} are ordered), so in
     * {@code GROUPING SETS ((a + b), (b + a), (b))} the second set is the first one again and {@code a + b} of the
     * select list has a value in both (grouping_set.sql, 3.5.2 and 4.2.0). StarRocks compares them as written. A later
     * expression that is only a reordering of an earlier one is replaced by a copy of the earlier one.
     */
    static void unifyCommutative(List<? extends List<Expr>> sets) {
        Map<String, Expr> first = new HashMap<>();
        for (List<Expr> set : sets) {
            for (int i = 0; i < set.size(); i++) {
                Expr expr = set.get(i);
                Expr earlier = first.putIfAbsent(canonicalKey(expr), expr);
                if (earlier != null && earlier != expr && !ExprToSql.toSql(earlier).equals(ExprToSql.toSql(expr))) {
                    set.set(i, earlier.clone());
                }
            }
        }
    }

    static String canonicalKey(Expr expr) {
        String kind = expr.getClass().getSimpleName();
        if (expr instanceof SlotRef) {
            return kind + ":" + ExprToSql.toSql(expr).toLowerCase(Locale.ROOT).replace("`", "");
        }
        if (expr.getChildren().isEmpty()) {
            return kind + ":" + ExprToSql.toSql(expr);
        }
        String label;
        boolean commutative = false;
        if (expr instanceof ArithmeticExpr) {
            ArithmeticExpr.Operator op = ((ArithmeticExpr) expr).getOp();
            label = op.name();
            commutative = op == ArithmeticExpr.Operator.ADD || op == ArithmeticExpr.Operator.MULTIPLY
                    || op == ArithmeticExpr.Operator.BITAND || op == ArithmeticExpr.Operator.BITOR
                    || op == ArithmeticExpr.Operator.BITXOR;
        } else if (expr instanceof CompoundPredicate) {
            CompoundPredicate.Operator op = ((CompoundPredicate) expr).getOp();
            label = op.name();
            commutative = op == CompoundPredicate.Operator.AND || op == CompoundPredicate.Operator.OR;
        } else if (expr instanceof BinaryPredicate) {
            BinaryType op = ((BinaryPredicate) expr).getOp();
            label = op.name();
            commutative = op == BinaryType.EQ || op == BinaryType.EQ_FOR_NULL;
        } else if (expr instanceof FunctionCallExpr) {
            label = ((FunctionCallExpr) expr).getFunctionName().toLowerCase(Locale.ROOT);
        } else {
            return kind + ":" + ExprToSql.toSql(expr);
        }
        List<String> children = new ArrayList<>();
        for (Expr child : expr.getChildren()) {
            children.add(canonicalKey(child));
        }
        if (commutative) {
            children.sort(null);
        }
        return kind + ":" + label + "(" + String.join(",", children) + ")";
    }

    // batch 31 P31-11: the HAVING conditions of the query blocks whose GROUP BY is GROUPING SETS of empty sets only, by
    // identity, with whether the block is of Spark 4.2, see #checkEmptyGroupingSets
    private static final Map<Expr, Boolean> HAVING_OF_EMPTY_SETS = new MapMaker().weakKeys().makeMap();

    // batch 33 P31-105: the query blocks that give one row whatever the input, though they have a HAVING condition
    private static final Set<SelectRelation> ONE_ROW =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

    /**
     * {@code GROUP BY GROUPING SETS (())} or {@code ((), ())}: every set is empty and nothing else is grouped.
     */
    static boolean isOnlyEmptyGroupingSets(SparkSqlBaseParser.AggregationClauseContext ctx) {
        if (ctx == null || ctx.groupingExpressionsWithGroupingAnalytics.size() != 1) {
            return false;
        }
        SparkSqlBaseParser.GroupingAnalyticsContext analytics =
                ctx.groupingExpressionsWithGroupingAnalytics.get(0).groupingAnalytics();
        if (analytics == null || analytics.ROLLUP() != null || analytics.CUBE() != null) {
            return false;
        }
        for (SparkSqlBaseParser.GroupingElementContext element : analytics.groupingElement()) {
            SparkSqlBaseParser.GroupingSetContext set = element.groupingSet();
            if (set == null || set.LEFT_PAREN() == null || !set.expression().isEmpty()) {
                return false;
            }
        }
        return true;
    }

    /** Whether a GROUP BY the parser built is GROUPING SETS of empty sets only, GROUP BY a GROUPING SETS (()) too. */
    static boolean hasOnlyEmptySets(GroupByClause groupBy) {
        return groupBy != null && groupBy.getGroupingType() == GroupByClause.GroupingType.GROUPING_SETS
                && groupBy.getGroupingSetList().stream().allMatch(List::isEmpty);
    }

    static void markHavingOfEmptySets(Expr having, boolean v42) {
        HAVING_OF_EMPTY_SETS.put(having, v42);
    }

    static void markOneRow(SelectRelation relation) {
        ONE_ROW.add(relation);
    }

    /** Whether the HAVING condition of a block is only the one that makes it a global aggregate, one row always. */
    static boolean isOneRow(SelectRelation relation) {
        return ONE_ROW.contains(relation);
    }

    /**
     * Batch 31 (audit-b31-fix3.md, P31-11, R1 cluster J): a column of the select list that is not inside an
     * aggregate is an error when every grouping set is empty: MISSING_AGGREGATION in Spark 3.5.2, MISSING_GROUP_BY
     * in 4.2.0 (grouping_set.sql, {@code SELECT c1 FROM ... GROUP BY GROUPING SETS (())}). Batch 33 P31-105 made the
     * block an aggregate, so the AggregationAnalyzer rejects the column too; this check comes first and names the
     * error class of Spark. Called with the analyzed select list (SparkClauseNames#resolve).
     */
    static void checkEmptyGroupingSets(Expr having, List<Expr> outputExpressions) {
        Boolean v42 = having == null ? null : HAVING_OF_EMPTY_SETS.get(having);
        if (v42 == null) {
            return;
        }
        for (Expr output : outputExpressions) {
            SlotRef column = columnOutsideAggregate(output);
            if (column != null) {
                throw new SemanticException(v42
                        ? "[MISSING_GROUP_BY] The query does not include a GROUP BY clause. Add GROUP BY or turn it "
                        + "into the window functions using OVER clauses. SQLSTATE: 42803"
                        : "[MISSING_AGGREGATION] The non-aggregating expression \"" + ExprToSql.toSql(column)
                        + "\" is based on columns which are not participating in the GROUP BY clause.");
            }
        }
    }

    /** Whether an expression the parser built calls an aggregate function of its own query block. */
    static boolean hasAggregate(Expr expr) {
        if (expr == null || expr instanceof Subquery) {
            return false;
        }
        if (expr instanceof FunctionCallExpr call && ExprUtils.isAggregateFunction(call.getFunctionName())) {
            return true;
        }
        // the function of a window is not a child of the AnalyticExpr, its arguments are
        return expr.getChildren().stream().anyMatch(SparkGroupingClauses::hasAggregate);
    }

    /**
     * Batch 33 (audit-b33-fix1.md, P31-102): the condition of a HAVING clause in a block without GROUP BY and without
     * an aggregate function. Spark plans HAVING without GROUP BY as a global aggregate (3.5.2 and 4.2.0 AstBuilder
     * withSelectQuerySpecification; spark.sql.legacy.parser.havingWithoutGroupByAsWhere is false), one row or none
     * whatever the input, and a column outside an aggregate is an error. StarRocks filtered the rows. An aggregate that
     * is always true, {@code count(*) >= 0}, makes the block the global aggregate the clause asks for.
     *
     * <p>A condition that is not a predicate goes into an {@code if}, which keeps its type: HAVING 1 stays an error.
     *
     * <p>Batch 33 (audit-b33-fix2.md, P31-105): {@code GROUP BY GROUPING SETS (())} without an aggregate function has
     * the same problem and no HAVING (null): Spark 4.2.0 plans a global aggregate (GroupingAnalyticsTransformer.scala
     * constructGrandTotalAggregate), 3.5.2 and {@code GROUPING SETS ((), ())} group by the grouping id, one row for each
     * set and none for an empty input. StarRocks aggregates only for a grouping key or an aggregate function.
     */
    static Expr havingOfGlobalAggregate(Expr having) {
        NodePosition pos = having == null ? NodePosition.ZERO : having.getPos();
        Expr count = new FunctionCallExpr(FunctionSet.COUNT, FunctionParams.createStarParam(), pos);
        Expr always = new BinaryPredicate(BinaryType.GE, count, new IntLiteral(0, pos), pos);
        if (having == null) {
            return always;
        }
        if (having instanceof Predicate || having.contains(Subquery.class)) {
            Expr both = new CompoundPredicate(CompoundPredicate.Operator.AND, having, always, pos);
            // SparkClauseNames resolves s.f of an alias s in the HAVING clauses of the Spark parser only
            both.setDialectContext(having.getDialectContext());
            return both;
        }
        List<Expr> args = new ArrayList<>(List.of(always, having, new NullLiteral(pos)));
        return new FunctionCallExpr(FunctionSet.IF, args, pos);
    }

    private static SlotRef columnOutsideAggregate(Expr expr) {
        if (expr instanceof SlotRef) {
            return (SlotRef) expr;
        }
        if (expr instanceof FunctionCallExpr && ((FunctionCallExpr) expr).isAggregateFunction()) {
            return null;
        }
        // the arguments of a lambda function are no columns; the AggregationAnalyzer finds a column in its body
        if (expr instanceof Subquery || expr instanceof LambdaFunctionExpr) {
            return null;
        }
        for (Expr child : expr.getChildren()) {
            SlotRef column = columnOutsideAggregate(child);
            if (column != null) {
                return column;
            }
        }
        return null;
    }
}
