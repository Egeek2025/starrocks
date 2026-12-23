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
import com.starrocks.sql.ast.JoinOperator;
import com.starrocks.sql.ast.expression.BinaryPredicate;
import com.starrocks.sql.ast.expression.BinaryType;
import com.starrocks.sql.ast.expression.BoolLiteral;
import com.starrocks.sql.ast.expression.CompoundPredicate;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.ExprNegateFunction;
import com.starrocks.sql.ast.expression.ExprUtils;
import com.starrocks.sql.ast.expression.InPredicate;
import com.starrocks.sql.ast.expression.SlotRef;
import com.starrocks.sql.ast.expression.Subquery;
import com.starrocks.sql.optimizer.operator.scalar.CallOperator;
import com.starrocks.sql.optimizer.operator.scalar.ConstantOperator;
import com.starrocks.sql.optimizer.operator.scalar.ScalarOperator;
import com.starrocks.type.BooleanType;
import com.starrocks.type.Type;

import java.util.List;

/**
 * Batch 33 (audit-b33-fix4.md): the single column IN and NOT IN subquery of the Spark dialect by its position.
 *
 * <p>Spark's RewritePredicateSubquery plans one that is a conjunct of a WHERE, HAVING or ON as a semi or anti join, and
 * one at any other position (the SELECT list, an operand of OR, a CASE, ...) as an existence join, whose
 * {@code exists} column is never NULL: {@code x IN (subquery)} is false where SQL has NULL, and so is
 * {@code x NOT IN (subquery)}, whose join condition is {@code x = y OR (x = y) IS NULL}. BooleanSimplification has
 * pushed NOT down to the subquery before that, so {@code NOT (x IN (subquery))} is the NOT IN, false for a NULL and not
 * the opposite of the false of IN.
 *
 * <p>A conjunct of an ON condition that stays in the join (it reads both inputs, or the input whose rows an outer or
 * anti join keeps) is not such a filter. Spark 3.5 evaluates the subquery there with the NULL of SQL. Spark 4.2 makes
 * {@code x IN (subquery)} an existence join and NOT IN the opposite of it, true for a NULL. A constant x belongs to no
 * input and both versions evaluate it in the join: IN has the NULL of SQL and NOT IN is true for it. Measured on Spark
 * 3.5.2 and 4.2.0 (b33/fix4-spark-*.txt).
 */
public final class SparkInSubqueries {
    private SparkInSubqueries() {
    }

    /** Whether the expression is an IN or NOT IN subquery that the Spark parser built. */
    private static boolean isSparkInSubquery(Expr expr) {
        return expr instanceof InPredicate && expr.getChildren().size() == 2 && expr.getChild(1) instanceof Subquery
                && SparkSemantics.of(expr) != null;
    }

    /** Whether BooleanSimplification moves a NOT above the expression to an IN subquery in it. */
    private static boolean reachesInSubquery(Expr expr) {
        if (expr instanceof CompoundPredicate) {
            return expr.getChildren().stream().anyMatch(SparkInSubqueries::reachesInSubquery);
        }
        Expr compared = comparedWithLiteral(expr);
        return compared == null ? isSparkInSubquery(expr) : reachesInSubquery(compared);
    }

    /** The b of {@code b = true}, {@code b <> false}, ..., else null. */
    private static Expr comparedWithLiteral(Expr expr) {
        if (!(expr instanceof BinaryPredicate predicate)
                || predicate.getOp() != BinaryType.EQ && predicate.getOp() != BinaryType.NE) {
            return null;
        }
        return expr.getChild(1) instanceof BoolLiteral ? expr.getChild(0)
                : expr.getChild(0) instanceof BoolLiteral ? expr.getChild(1) : null;
    }

    /**
     * A NOT, or a comparison with a boolean literal, of an IN subquery as Spark simplifies it before the subquery
     * becomes a join, or null when the expression is something else.
     */
    public static Expr simplify(Expr expr) {
        if (!reachesInSubquery(expr)) {
            return null;
        }
        if (expr instanceof CompoundPredicate not && not.getOp() == CompoundPredicate.Operator.NOT) {
            return negate(expr.getChild(0));
        }
        Expr compared = comparedWithLiteral(expr);
        return compared == null ? null : isTrueWhenHolds(expr) ? compared : negate(compared);
    }

    private static boolean isTrueWhenHolds(Expr comparison) {
        BoolLiteral literal = (BoolLiteral) (comparison.getChild(1) instanceof BoolLiteral
                ? comparison.getChild(1) : comparison.getChild(0));
        return literal.getValue() == (((BinaryPredicate) comparison).getOp() == BinaryType.EQ);
    }

    private static Expr negate(Expr expr) {
        if (isSparkInSubquery(expr)) {
            return ExprNegateFunction.negate(expr);
        }
        if (reachesInSubquery(expr)) {
            if (expr instanceof CompoundPredicate compound) {
                return switch (compound.getOp()) {
                    case NOT -> expr.getChild(0);
                    case AND -> new CompoundPredicate(CompoundPredicate.Operator.OR,
                            negate(expr.getChild(0)), negate(expr.getChild(1)), expr.getPos());
                    case OR -> new CompoundPredicate(CompoundPredicate.Operator.AND,
                            negate(expr.getChild(0)), negate(expr.getChild(1)), expr.getPos());
                };
            }
            Expr compared = comparedWithLiteral(expr);
            return isTrueWhenHolds(expr) ? negate(compared) : compared;
        }
        return new CompoundPredicate(CompoundPredicate.Operator.NOT, expr, null, expr.getPos());
    }

    /**
     * Whether a conjunct of the ON condition of an outer or anti join is evaluated by the join because it reads no
     * column of its inputs, as in {@code ON 1 IN (subquery)}.
     */
    public static boolean isConstantInJoin(JoinOperator join, Expr conjunct) {
        List<SlotRef> slotRefs = Lists.newArrayList();
        conjunct.collect(SlotRef.class, slotRefs);
        return slotRefs.isEmpty() && (join.isOuterJoin() || join.isAntiJoin()) && reachesAnyInSubquery(conjunct);
    }

    private static boolean reachesAnyInSubquery(Expr expr) {
        return isSparkInSubquery(expr) || expr.getChildren().stream().anyMatch(SparkInSubqueries::reachesAnyInSubquery);
    }

    /** The value of the subquery that is not planned as a semi or anti join: false for NULL, except in a join. */
    public static ScalarOperator value(InPredicate node, ScalarOperator predicate, boolean staysInJoin,
                                       boolean ofConstant) {
        if (staysInJoin && (ofConstant ? !node.isNotIn() : !SparkSemantics.of(node).isV42())) {
            return predicate;
        }
        ConstantOperator ofNull = staysInJoin && node.isNotIn() ? ConstantOperator.TRUE : ConstantOperator.FALSE;
        Type[] arguments = {BooleanType.BOOLEAN, BooleanType.BOOLEAN};
        return new CallOperator(FunctionSet.COALESCE, BooleanType.BOOLEAN,
                Lists.newArrayList(predicate, ofNull), ExprUtils.getBuiltinFunction(FunctionSet.COALESCE,
                arguments, Function.CompareMode.IS_NONSTRICT_SUPERTYPE_OF));
    }
}
