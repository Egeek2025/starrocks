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

package com.starrocks.connector.parser.spark.plan;

import com.google.common.collect.Lists;
import com.starrocks.catalog.Function;
import com.starrocks.catalog.FunctionSet;
import com.starrocks.connector.parser.spark.SparkSemantics;
import com.starrocks.sql.analyzer.Field;
import com.starrocks.sql.analyzer.RelationFields;
import com.starrocks.sql.analyzer.RelationId;
import com.starrocks.sql.analyzer.Scope;
import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.expression.ExistsPredicate;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.ExprUtils;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.Subquery;
import com.starrocks.sql.optimizer.base.ColumnRefFactory;
import com.starrocks.sql.optimizer.operator.scalar.CallOperator;
import com.starrocks.sql.optimizer.operator.scalar.ColumnRefOperator;
import com.starrocks.sql.optimizer.operator.scalar.CompoundPredicateOperator;
import com.starrocks.sql.optimizer.operator.scalar.ConstantOperator;
import com.starrocks.sql.optimizer.operator.scalar.ScalarOperator;
import com.starrocks.sql.optimizer.transformer.ExpressionMapping;
import com.starrocks.sql.optimizer.transformer.SqlToScalarOperatorTranslator;
import com.starrocks.type.BooleanType;
import com.starrocks.type.Type;

import java.util.List;

/**
 * Batch 33 (audit-b33-fix3.md, P31-126 to P31-128): the HAVING clause of a correlated EXISTS of an aggregate without
 * GROUP BY, {@code EXISTS (SELECT 1 FROM i WHERE i.y = o.x HAVING count(*) = 0)}.
 *
 * <p>Such a block has one row for every outer row, the aggregate of its matches or of an empty input, and Spark 4.2.0
 * keeps the row when the HAVING clause is true for it (measured, b33/fix3-spark-4.2.0.txt; it decorrelates EXISTS with
 * the count bug handling of DecorrelateInnerQuery). The semi and anti join that EXISTS becomes see only the groups of
 * the matches. The value of the predicate is that of the HAVING clause, so the subquery is planned as the
 * scalar subquery of it, whose decorrelation computes the value of an empty input:
 * {@code coalesce((SELECT count(*) = 0 FROM i WHERE i.y = o.x), false)}, and NOT of it for NOT EXISTS.
 *
 * <p>Spark 3.5.2 has the semi join of StarRocks and its result. EXISTS without a HAVING clause is TRUE in 4.2.0 and
 * does not reach the plan (SparkDialectHooks#existsOfOneRow).
 */
public final class SparkExistsHaving {
    private SparkExistsHaving() {
    }

    /**
     * @param outerColumns   the columns of the outer query that the subquery reads
     * @param scalarSubquery plans a scalar subquery and returns its column
     * @return the value of the predicate, or null when the semi or anti join has the result of Spark
     */
    public static ScalarOperator translate(ExistsPredicate exists, List<ColumnRefOperator> outerColumns,
                                           ColumnRefFactory columnRefFactory,
                                           java.util.function.Function<Subquery, ScalarOperator> scalarSubquery) {
        if (outerColumns.isEmpty()
                || !(((Subquery) exists.getChild(0)).getQueryStatement().getQueryRelation() instanceof SelectRelation select)
                || !(select.getDialectContext() instanceof SparkSemantics semantics) || !semantics.isV42()
                || !isAggregateOfOneRow(select) || !mayHoldForNoRows(select, columnRefFactory)) {
            return null;
        }
        ScalarOperator holds = scalarSubquery.apply(new Subquery(new QueryStatement(selectHaving(select))));
        Type[] arguments = {BooleanType.BOOLEAN, BooleanType.BOOLEAN};
        ScalarOperator value = new CallOperator(FunctionSet.COALESCE, BooleanType.BOOLEAN,
                Lists.newArrayList(holds, ConstantOperator.FALSE), ExprUtils.getBuiltinFunction(FunctionSet.COALESCE,
                arguments, Function.CompareMode.IS_NONSTRICT_SUPERTYPE_OF));
        return exists.isNotExists() ? CompoundPredicateOperator.not(value) : value;
    }

    /** An aggregate without GROUP BY and with a HAVING clause; LIMIT 0 and OFFSET drop its only row. */
    private static boolean isAggregateOfOneRow(SelectRelation select) {
        return !select.getAggregate().isEmpty() && select.getGroupByClause() == null && select.getGroupBy().isEmpty()
                && select.getHaving() != null && select.getHaving().getType().isBoolean()
                && !(select.hasLimit() && (select.getLimit().getLimit() == 0 || select.getLimit().getOffset() > 0));
    }

    /**
     * Whether the HAVING clause may be true for the aggregate of an empty input. When it is false or NULL there, as in
     * {@code HAVING count(*) > 0} or {@code HAVING sum(y) > 10}, the join has the result of Spark and is cheaper.
     *
     * <p>Also false for what the decorrelation of a scalar subquery cannot compute: a subquery in the HAVING clause,
     * and an aggregate that has a value of its own for an empty input, like collect_list. It is NULL there after the
     * outer join, as in every correlated scalar subquery; only count is made 0 (ScalarApplyNormalizeCountRule).
     */
    private static boolean mayHoldForNoRows(SelectRelation select, ColumnRefFactory columnRefFactory) {
        Expr having = select.getHaving();
        if (having.contains(Subquery.class)) {
            return false;
        }
        ExpressionMapping noRows = new ExpressionMapping(
                new Scope(RelationId.anonymous(), new RelationFields()), List.of());
        for (FunctionCallExpr aggregate : select.getAggregate()) {
            String name = aggregate.getFunctionName();
            boolean count = FunctionSet.COUNT.equals(name);
            if (!count && (FunctionSet.isAlwaysReturnNonNullableFunction(name)
                    || FunctionSet.SPARK_COLLECT_LIST.equals(name) || FunctionSet.SPARK_COLLECT_SET.equals(name))) {
                return false;
            }
            ColumnRefOperator column = columnRefFactory.create(aggregate, aggregate.getType(), true);
            noRows.put(aggregate, column);
            noRows.putConstOperator(column, count ? ConstantOperator.createBigint(0)
                    : ConstantOperator.createNull(aggregate.getType()));
        }
        ScalarOperator value = SqlToScalarOperatorTranslator.translate(having, noRows, columnRefFactory);
        if (value instanceof ColumnRefOperator column) {
            // the clause is an aggregate, HAVING bool_or(y > 1)
            value = noRows.getConstOperator(column);
        }
        return !(value instanceof ConstantOperator constant) || !constant.isNull() && constant.getBoolean();
    }

    /**
     * {@code SELECT <the HAVING clause> FROM ... WHERE ...} of the analyzed block. A new block, because the plan of the
     * outer query may translate the predicate more than once. The select list, its window functions, ORDER BY and LIMIT
     * do not change whether the row exists.
     */
    private static SelectRelation selectHaving(SelectRelation select) {
        Expr having = select.getHaving();
        SelectRelation value = new SelectRelation(Lists.newArrayList(having), false, null, Lists.newArrayList(),
                select.getRelation(), select.getPredicate(), null, select.getGroupBy(), select.getAggregate(),
                select.getGroupingSetsList(), select.getGroupingFunctionCallExprs(), Lists.newArrayList(), null,
                Lists.newArrayList(), Lists.newArrayList(), select.getColumnReferences());
        value.setScope(new Scope(RelationId.of(value),
                new RelationFields(new Field("having", having.getType(), null, having))));
        value.setDialectContext(select.getDialectContext());
        value.setGeneratedExprToColumnRef(select.getGeneratedExprToColumnRef());
        select.getCteRelations().forEach(value::addCTERelation);
        value.setHasRecursiveCTE(select.isHasRecursiveCTE());
        return value;
    }
}
