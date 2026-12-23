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

import com.starrocks.catalog.FunctionSet;
import com.starrocks.catalog.TableName;
import com.starrocks.common.FeConstants;
import com.starrocks.sql.analyzer.Field;
import com.starrocks.sql.analyzer.RelationFields;
import com.starrocks.sql.analyzer.Scope;
import com.starrocks.sql.analyzer.SemanticException;
import com.starrocks.sql.ast.JoinRelation;
import com.starrocks.sql.ast.SelectListItem;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.ValuesRelation;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.FunctionParams;
import com.starrocks.sql.ast.expression.SlotRef;
import com.starrocks.sql.parser.NodePosition;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * A function call with a star among its arguments, {@code array(*)}, {@code concat_ws(',', t.*)},
 * {@code count(DISTINCT *)}, which Spark reads as the call with the columns written out (3.5.2 and 4.2.0 Analyzer.scala
 * expandStarExpression). Batch 33 (audit-b33-fix1.md, P31-103): the star used to be dropped, so {@code array(*)} was
 * the empty array and {@code count(DISTINCT *)} counted the rows. {@code count(*)} is not such a call.
 *
 * <p>The columns are known once the FROM clause is analyzed. The parser leaves this node, whose children are the other
 * arguments, and {@link #expandAll} replaces it before the block is analyzed, by the expression the parser builds for
 * the call with the columns in place of the star. Spark expands the stars of the SELECT list, and 4.2 those of WHERE;
 * a call that is still there when it is analyzed is an error, as in Spark ({@link #notExpanded}).
 */
final class SparkStarCall extends FunctionCallExpr {
    /** A star: its position among the arguments and the table it is qualified with, null for a bare star. */
    record Star(int position, TableName table) {
    }

    // not the name of the function, which a rewrite of the enclosing call might look for
    private static final String NAME = "spark_star_call";

    private final String function;
    private final List<Star> stars;
    // builds the expression of the call from the complete argument list
    private final Function<List<Expr>, Expr> builder;

    SparkStarCall(String function, boolean distinct, List<Expr> others, List<Star> stars,
                  Function<List<Expr>, Expr> builder, NodePosition pos) {
        super(NAME, new FunctionParams(distinct, others), pos);
        this.function = function;
        this.stars = stars;
        this.builder = builder;
        setDialectContext(SparkSemantics.current());
    }

    private SparkStarCall(SparkStarCall other) {
        super(other);
        this.function = other.function;
        this.stars = other.stars;
        this.builder = other.builder;
    }

    @Override
    public Expr clone() {
        return new SparkStarCall(this);
    }

    @Override
    protected boolean isConstantImpl() {
        return false;
    }

    static boolean isIn(Expr expr) {
        return expr != null && expr.contains(SparkStarCall.class);
    }

    /** Expands the stars of the SELECT list and, in Spark 4.2, of the WHERE clause; a subquery is its own block. */
    static void expandAll(SelectRelation select, Scope sourceScope) {
        Function<TableName, List<SlotRef>> columns = table -> columns(table, select, sourceScope);
        List<SelectListItem> items = select.getSelectList().getItems();
        for (int i = 0; i < items.size(); i++) {
            SelectListItem item = items.get(i);
            if (item.isStar() || !isIn(item.getExpr())) {
                continue;
            }
            SelectListItem expanded = new SelectListItem(expand(item.getExpr(), columns), item.getAlias(),
                    expandName(item.getOutputName(), columns), item.getPos());
            if (item.getOutputNameOperands() != null) {
                String[] operands = item.getOutputNameOperands().clone();
                for (int k = 0; k < operands.length; k++) {
                    operands[k] = expandName(operands[k], columns);
                }
                expanded.setOutputNameOperands(operands);
            }
            expanded.setSparkGeneratedAlias(item.isSparkGeneratedAlias());
            items.set(i, expanded);
        }
        Expr where = select.getWhereClause();
        if (isIn(where) && SparkSemantics.of(where) != null && SparkSemantics.of(where).isV42()) {
            select.setWhereClause(expand(where, columns));
        }
    }

    private static Expr expand(Expr expr, Function<TableName, List<SlotRef>> columns) {
        if (!isIn(expr)) {
            return expr;
        }
        for (int i = 0; i < expr.getChildren().size(); i++) {
            expr.setChild(i, expand(expr.getChild(i), columns));
        }
        return expr instanceof SparkStarCall call ? call.build(columns) : expr;
    }

    private static String expandName(String name, Function<TableName, List<SlotRef>> columns) {
        return SparkOutputNaming.expandStars(name, parts -> columns
                .apply(parts.isEmpty() ? null : SparkRelationBuilder.toTableName(parts, NodePosition.ZERO)).stream()
                .map(SlotRef::getColumnName).collect(Collectors.joining(", ")));
    }

    private Expr build(Function<TableName, List<SlotRef>> columns) {
        SparkSemantics semantics = SparkSemantics.of(this);
        List<Expr> args = new ArrayList<>();
        int others = 0;
        for (int i = 0; i < stars.size() + getChildren().size(); i++) {
            int star = i - others;
            if (star < stars.size() && stars.get(star).position() == i) {
                args.addAll(columns.apply(stars.get(star).table()));
            } else {
                args.add(getChild(others++));
            }
        }
        if (function.equals(FunctionSet.COUNT) && getChildren().isEmpty() && stars.size() == 1
                && stars.get(0).table() != null) {
            // Spark: count(t.*) would count the rows without a NULL, unlike count(*); count(t1.*, t2.*) is allowed
            String table = stars.get(0).table().getTbl();
            throw new SemanticException(semantics.isV42()
                    ? "[INVALID_USAGE_OF_STAR_WITH_TABLE_IDENTIFIER_IN_COUNT] count(`" + table + "`.*) is not allowed. "
                    + "Please use count(*) or expand the columns manually, e.g. count(col1, col2). SQLSTATE: 42000"
                    : "count(" + table + ".*) is not allowed. Please use count(*) or expand the columns manually, e.g. "
                    + "count(col1, col2).", getPos());
        }
        try (SparkSemantics.Scope ignored = SparkSemantics.enter(semantics)) {
            Expr call = builder.apply(args);
            if (call.getDialectContext() == null) {
                call.setDialectContext(semantics);
            }
            return call;
        }
    }

    /** The columns of a star, the same as those of a star item of the SELECT list (SelectAnalyzer#analyzeSelect). */
    private static List<SlotRef> columns(TableName table, SelectRelation select, Scope sourceScope) {
        RelationFields scope = sourceScope.getRelationFields();
        // a block without a FROM clause reads one row of one unnamed column, which is not a column of Spark: array(*)
        // is the empty array there
        boolean noFrom = select.getRelation() instanceof ValuesRelation values && values.isNullValues();
        List<Field> all = noFrom ? List.of() : scope.getAllFields();
        List<Field> fields;
        if (table != null) {
            fields = scope.resolveFieldsWithPrefix(table);
        } else if (select.getRelation() instanceof JoinRelation join && join.getUsingColNames() != null) {
            fields = usingFields(join.getUsingColNames(), all);
        } else {
            fields = all;
        }
        List<SlotRef> columns = fields.stream()
                .filter(field -> field.isVisible() || (table != null && field.isUsingHidden()))
                .filter(field -> !field.getName().startsWith(FeConstants.GENERATED_PARTITION_COLUMN_PREFIX))
                .map(field -> new SlotRef(field.getRelationAlias(), field.getName())).collect(Collectors.toList());
        if (columns.isEmpty() && table != null) {
            if (table.getDb() == null
                    && all.stream().anyMatch(field -> table.getTbl().equalsIgnoreCase(field.getName()))) {
                throw SparkAstBuilder.unsupported("the star of a struct column as a function argument");
            }
            throw new SemanticException("[CANNOT_RESOLVE_STAR_EXPAND] Cannot resolve `" + table.getTbl()
                    + "`.* given input columns " + all.stream().filter(Field::isVisible)
                    .map(field -> "`" + field.getName() + "`").collect(Collectors.joining(", "))
                    + ". Please check that the specified table or struct exists and is accessible in the input columns.");
        }
        return columns;
    }

    // the key columns of a JOIN ... USING come first, and once (SelectAnalyzer#getFieldsForJoinUsingStar)
    private static List<Field> usingFields(List<String> keys, List<Field> all) {
        List<Field> fields = new ArrayList<>();
        for (String key : keys) {
            all.stream().filter(field -> key.equalsIgnoreCase(field.getName())).findFirst().ifPresent(fields::add);
        }
        all.stream().filter(field -> keys.stream().noneMatch(key -> key.equalsIgnoreCase(field.getName())))
                .forEach(fields::add);
        return fields;
    }

    /** Spark's error for a star in a clause it does not expand (CheckAnalysis). */
    SemanticException notExpanded() {
        SparkSemantics semantics = SparkSemantics.of(this);
        return new SemanticException("[INVALID_USAGE_OF_STAR_OR_REGEX] Invalid usage of '*' in the arguments of "
                + function + ": it is expanded in the SELECT list"
                + (semantics != null && semantics.isV42() ? " and in WHERE. SQLSTATE: 42000" : "."), getPos());
    }
}
