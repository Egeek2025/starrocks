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

import com.starrocks.sql.analyzer.Field;
import com.starrocks.sql.analyzer.ResolvedField;
import com.starrocks.sql.analyzer.Scope;
import com.starrocks.sql.analyzer.SemanticException;
import com.starrocks.sql.ast.GroupByClause;
import com.starrocks.sql.ast.OrderByElement;
import com.starrocks.sql.ast.QualifiedName;
import com.starrocks.sql.ast.expression.CollectionElementExpr;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.SlotRef;
import com.starrocks.sql.ast.expression.SubfieldExpr;
import com.starrocks.sql.ast.expression.Subquery;
import com.starrocks.type.StructType;
import com.starrocks.type.Type;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Batch 31 (audit-b31-fix4.md): how Spark resolves a field access or a subscript of a name in HAVING and ORDER BY
 * when the name is both a column of the FROM clause and an alias of the select list
 * (having-and-order-by-recursive-type-name-resolution.sql of 4.2.0; 3.5.2 measured the same). The column wins when
 * the access applies to its type; otherwise the alias does. {@code SelectAnalyzer#analyze} calls {@link #resolve}
 * on the unanalyzed clauses after the select list is analyzed.
 * <ul>
 *   <li>P31-20: {@code col1.a} that resolves on no column becomes a field access of the alias {@code col1} when its
 *   type is a struct with that path (ORDER BY: the alias itself; HAVING: the alias expression, since HAVING sees the
 *   FROM columns first). StarRocks resolves a struct path on relation columns only.</li>
 *   <li>P31-20: {@code col1[i]} in ORDER BY, where the alias {@code col1} is no array or map and the column
 *   {@code col1} is one, reads the column (StarRocks resolved the alias and failed with "cannot subscript").</li>
 *   <li>P31-21: in a query that groups by a struct column, a struct path of that column in ORDER BY
 *   ({@code GROUP BY col1 ORDER BY col1.a}) becomes an explicit field access of the column: the StarRocks planner
 *   maps ORDER BY onto the grouping keys by expression and could not find the path ("Column 't.col1.a' cannot be
 *   resolved", in the native dialect too; HAVING is planned another way and works). GROUP BY col1.a keeps
 *   ORDER BY col1.a as it is.</li>
 * </ul>
 */
public final class SparkClauseNames {
    private SparkClauseNames() {
    }

    /**
     * P31-97: whether an ORDER BY name of several select-list items resolves on the FROM clause, as in Spark
     * (name-precedence-in-order-by-and-having-with-conflicting-attributes.sql; 3.5.2 and 4.2.0 measured the same):
     * {@code SELECT a AS k, b AS k FROM t ORDER BY k} orders by t.k. A name that the FROM clause does not have once
     * stays ambiguous. HAVING already reads the FROM clause first. {@code SelectAnalyzer#analyze} sets it on the ORDER
     * BY scope of a query without DISTINCT ({@code Scope#setAmbiguityFallsBackToParent}).
     */
    public static boolean orderByReadsFromOnAmbiguity(List<OrderByElement> orderBy) {
        return orderBy != null && orderBy.stream().anyMatch(e -> SparkSemantics.of(e.getExpr()) != null);
    }

    /** Rewrites ORDER BY in place and returns the HAVING condition to analyze. */
    public static Expr resolve(Expr having, List<OrderByElement> orderBy, GroupByClause groupBy,
                               List<Expr> outputExpressions, Scope outputScope, Scope sourceScope) {
        SparkGroupingClauses.checkEmptyGroupingSets(having, outputExpressions);
        boolean spark = SparkSemantics.of(having) != null
                || orderBy != null && orderBy.stream().anyMatch(e -> SparkSemantics.of(e.getExpr()) != null);
        if (!spark) {
            return having;
        }
        List<Expr> groupingExprs = groupBy == null || groupBy.getGroupingExprs() == null ? List.of()
                : groupBy.getGroupingExprs();
        Resolver resolver = new Resolver(groupingExprs, outputExpressions, outputScope, sourceScope);
        if (orderBy != null) {
            for (OrderByElement element : orderBy) {
                if (element.getExpr() != null) {
                    element.setExpr(resolver.rewrite(element.getExpr(), true));
                }
            }
        }
        return having == null ? null : resolver.rewrite(having, false);
    }

    private static final class Resolver {
        private final List<Expr> groupingExprs;
        private final List<Expr> outputExpressions;
        private final Scope outputScope;
        private final Scope sourceScope;

        Resolver(List<Expr> groupingExprs, List<Expr> outputExpressions, Scope outputScope, Scope sourceScope) {
            this.groupingExprs = groupingExprs;
            this.outputExpressions = outputExpressions;
            this.outputScope = outputScope;
            this.sourceScope = sourceScope;
        }

        Expr rewrite(Expr expr, boolean orderBy) {
            if (expr instanceof Subquery) {
                return expr;
            }
            if (expr instanceof SlotRef slot && SparkSemantics.of(slot) != null) {
                Expr replaced = fieldAccess(slot, orderBy);
                if (replaced != null) {
                    return replaced;
                }
            }
            if (orderBy && expr instanceof CollectionElementExpr && SparkSemantics.of(expr) != null
                    && expr.getChild(0) instanceof SlotRef base) {
                Expr column = subscriptedColumn(base);
                if (column != null) {
                    expr.setChild(0, column);
                }
            }
            for (int i = 0; i < expr.getChildren().size(); i++) {
                expr.setChild(i, rewrite(expr.getChild(i), orderBy));
            }
            return expr;
        }

        private Expr fieldAccess(SlotRef slot, boolean orderBy) {
            QualifiedName name = slot.getQualifiedName();
            if (name == null || name.getParts().size() < 2) {
                return null;
            }
            List<String> parts = name.getParts();
            Optional<ResolvedField> column;
            List<Integer> path;
            try {
                column = sourceScope.tryResolveField(slot);
                path = column.isPresent() ? new ArrayList<>(column.get().getField().getTmpUsedStructFieldPos())
                        : List.of();
            } catch (SemanticException e) {
                return null;    // ambiguous: the analyzer reports it
            }
            if (column.isPresent()) {
                Field field = column.get().getField();
                if (!orderBy || path.isEmpty() || !isGroupedColumn(field)) {
                    return null;
                }
                // P31-21
                int prefix = parts.size() - path.size();
                Expr base = field.getRelationAlias() != null
                        ? new SlotRef(field.getRelationAlias(), field.getName())
                        : new SlotRef(QualifiedName.of(parts.subList(0, prefix), slot.getPos()));
                return subfield(base, parts.subList(prefix, parts.size()), slot);
            }
            // P31-20: the alias
            int index = uniqueOutput(parts.get(0));
            if (index < 0 || !hasPath(outputScope.getRelationFields().getFieldByIndex(index).getType(),
                    parts.subList(1, parts.size()))) {
                return null;
            }
            Expr alias = orderBy ? new SlotRef(null, parts.get(0)) : outputExpressions.get(index).clone();
            return subfield(alias, parts.subList(1, parts.size()), slot);
        }

        private Expr subscriptedColumn(SlotRef base) {
            QualifiedName name = base.getQualifiedName();
            if (name == null || name.getParts().size() != 1) {
                return null;
            }
            int index = uniqueOutput(name.getParts().get(0));
            if (index < 0 || isSubscriptable(outputScope.getRelationFields().getFieldByIndex(index).getType())) {
                return null;
            }
            Field field;
            try {
                Optional<ResolvedField> column = sourceScope.tryResolveField(base);
                if (column.isEmpty()) {
                    return null;
                }
                field = column.get().getField();
            } catch (SemanticException e) {
                return null;
            }
            if (field.getRelationAlias() == null || !isSubscriptable(field.getType())) {
                return null;
            }
            SlotRef column = new SlotRef(field.getRelationAlias(), field.getName());
            column.setDialectContext(base.getDialectContext());
            return column;
        }

        /**
         * Whether GROUP BY names the column itself (GROUP BY col1, not GROUP BY col1.a, which ORDER BY col1.a matches
         * as it is).
         */
        private boolean isGroupedColumn(Field field) {
            for (Expr key : groupingExprs) {
                if (!(key instanceof SlotRef keySlot)) {
                    continue;
                }
                try {
                    Optional<ResolvedField> resolved = sourceScope.tryResolveField(keySlot);
                    if (resolved.isPresent() && resolved.get().getField() == field
                            && field.getTmpUsedStructFieldPos().isEmpty()) {
                        return true;
                    }
                } catch (SemanticException e) {
                    // ambiguous: the analyzer reports it
                }
            }
            return false;
        }

        /** The index of the one output column of that name, -1 when there is none or more than one. */
        private int uniqueOutput(String name) {
            int found = -1;
            List<Field> fields = outputScope.getRelationFields().getAllFields();
            for (int i = 0; i < fields.size() && i < outputExpressions.size(); i++) {
                if (name.equalsIgnoreCase(fields.get(i).getName())) {
                    if (found >= 0) {
                        return -1;
                    }
                    found = i;
                }
            }
            return found;
        }
    }

    static Expr subfield(Expr base, List<String> fields, SlotRef original) {
        base.setDialectContext(original.getDialectContext());
        SubfieldExpr subfield = new SubfieldExpr(base, new ArrayList<>(fields), original.getPos());
        subfield.setDialectContext(original.getDialectContext());
        return subfield;
    }

    private static boolean hasPath(Type type, List<String> fields) {
        for (String field : fields) {
            if (!(type instanceof StructType struct) || struct.getField(field) == null) {
                return false;
            }
            type = struct.getField(field).getType();
        }
        return true;
    }

    private static boolean isSubscriptable(Type type) {
        return type.isArrayType() || type.isMapType();
    }
}
