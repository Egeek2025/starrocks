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

import com.starrocks.sql.analyzer.Scope;
import com.starrocks.sql.analyzer.SemanticException;
import com.starrocks.sql.ast.GroupByClause;
import com.starrocks.sql.ast.expression.AnalyticExpr;
import com.starrocks.sql.ast.expression.CastExpr;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.IntLiteral;
import com.starrocks.sql.ast.expression.SlotRef;
import com.starrocks.sql.ast.expression.Subquery;
import com.starrocks.sql.ast.expression.TypeDef;

import java.util.ArrayList;
import java.util.List;

/**
 * Batch 31 (audit-b31-fix4.md, P31-15): Spark's {@code GROUP BY ALL} (3.5.2 and 4.2.0, group-by-all.sql): the query
 * groups by every select-list expression that has no aggregate; without such an expression it is a global aggregate
 * (one row for an empty input). An expression that mixes an aggregate with a column outside it ({@code id + count(*)})
 * is UNRESOLVED_ALL_IN_GROUP_BY. A column named {@code all} of the FROM clause takes precedence: then it is an
 * ordinary GROUP BY of that column. The parser leaves {@code GROUP BY all} as a GROUP BY of the column reference
 * {@code all}; {@code SelectAnalyzer#analyze} calls {@link #expand} after the select list is analyzed.
 */
public final class SparkGroupByAll {
    private SparkGroupByAll() {
    }

    /**
     * The GROUP BY clause to analyze: the clause itself, the expansion of GROUP BY ALL, or null for a global aggregate.
     */
    public static GroupByClause expand(GroupByClause groupBy, List<Expr> outputExpressions, Scope sourceScope) {
        if (groupBy == null || groupBy.getGroupingType() != GroupByClause.GroupingType.GROUP_BY
                || groupBy.getGroupingExprs() == null || groupBy.getGroupingExprs().size() != 1
                || !(groupBy.getGroupingExprs().get(0) instanceof SlotRef all)
                || SparkSemantics.of(all) == null || all.getTblNameWithoutAnalyzed() != null
                || !"all".equalsIgnoreCase(all.getColName())) {
            return groupBy;
        }
        if (!sourceScope.getRelationFields().resolveFields(all).isEmpty()) {
            // a column named all wins
            return groupBy;
        }
        ArrayList<Expr> keys = new ArrayList<>();
        for (Expr output : outputExpressions) {
            boolean aggregate = containsAggregate(output);
            if (aggregate && hasColumnOutsideAggregate(output)) {
                throw new SemanticException("[UNRESOLVED_ALL_IN_GROUP_BY] Cannot infer grouping columns for GROUP BY "
                        + "ALL based on the select clause. Please explicitly specify the grouping columns."
                        + (SparkSemantics.of(all).isV42() ? " SQLSTATE: 42803" : ""), groupBy.getPos());
            }
            if (!aggregate) {
                // an INT literal in GROUP BY would be read as a position: Spark groups by the value
                keys.add(output instanceof IntLiteral
                        ? new CastExpr(new TypeDef(output.getType()), output.clone(), output.getPos())
                        : output.clone());
            }
        }
        return keys.isEmpty() ? null : new GroupByClause(keys, GroupByClause.GroupingType.GROUP_BY, groupBy.getPos());
    }

    private static boolean containsAggregate(Expr expr) {
        if (expr instanceof FunctionCallExpr && ((FunctionCallExpr) expr).isAggregateFunction()) {
            return true;
        }
        if (expr instanceof AnalyticExpr || expr instanceof Subquery) {
            return false;
        }
        for (Expr child : expr.getChildren()) {
            if (containsAggregate(child)) {
                return true;
            }
        }
        return false;
    }

    /** A column (or a subquery, which may correlate) outside every aggregate of the expression. */
    private static boolean hasColumnOutsideAggregate(Expr expr) {
        if (expr instanceof SlotRef || expr instanceof Subquery) {
            return true;
        }
        if (expr instanceof FunctionCallExpr && ((FunctionCallExpr) expr).isAggregateFunction()) {
            return false;
        }
        for (Expr child : expr.getChildren()) {
            if (hasColumnOutsideAggregate(child)) {
                return true;
            }
        }
        return false;
    }
}
