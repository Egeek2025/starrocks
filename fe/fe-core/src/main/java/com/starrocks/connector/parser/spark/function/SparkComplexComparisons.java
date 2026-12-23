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

package com.starrocks.connector.parser.spark.function;

import com.google.common.collect.Lists;
import com.starrocks.catalog.FunctionSet;
import com.starrocks.catalog.TableName;
import com.starrocks.sql.ast.expression.BinaryPredicate;
import com.starrocks.sql.ast.expression.BinaryType;
import com.starrocks.sql.ast.expression.CastExpr;
import com.starrocks.sql.ast.expression.CompoundPredicate;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.InPredicate;
import com.starrocks.sql.ast.expression.IntLiteral;
import com.starrocks.sql.ast.expression.NullLiteral;
import com.starrocks.sql.ast.expression.SlotRef;
import com.starrocks.sql.ast.expression.Subquery;
import com.starrocks.sql.common.TypeManager;
import com.starrocks.type.ArrayType;
import com.starrocks.type.IntegerType;
import com.starrocks.type.StructField;
import com.starrocks.type.StructType;
import com.starrocks.type.Type;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Batch 33 P31-109 (audit-b33-fix2.md): Spark's comparison of two ARRAY or two STRUCT values. Spark compares them with
 * the interpreted ordering of the type (predicates.scala BinaryComparison, CodeGenerator.genComp, the same in 3.5.2 and
 * 4.2.0): element by element, two NULL elements are equal and a NULL element is less than any value, so the result is
 * NULL only when a whole operand is NULL. The native {@code =} (and {@code <>} of a STRUCT) is NULL when two elements at
 * one position hold a NULL, and the native {@code < <= > >=} take a NULL element for the greatest value.
 *
 * <p>The comparison becomes a comparison of the backend functions of the Spark dialect, a comparison of scalar types is
 * not touched:
 * <pre>
 *   a op b    spark_complex_compare(a, b) op 0          (= &lt;&gt; &lt; &lt;= &gt; &gt;=)
 *   a = b     spark_complex_key(a) = spark_complex_key(b) for columns of different relations
 * </pre>
 * The second form is one expression per side, like the key of a FLOAT/DOUBLE join (batch 21): the planner still builds a
 * hash join, and decorrelates a subquery, where the first form would be a nested loop join. It has the same value, so it
 * is also right where the equality is no join key (the select list, below an OR, over a table function), which a native
 * {@code =} is not. {@code <=>} is already Spark's, except that a join on it hashes the bytes of a FLOAT/DOUBLE element,
 * where -0.0 and 0.0 differ; only such a join key is rewritten.
 *
 * <p>IN lists, the simple CASE and nullif compare with the same equality. A type with a MAP in it cannot be compared in
 * Spark; it keeps the native predicate.
 */
public final class SparkComplexComparisons {
    private SparkComplexComparisons() {
    }

    /** Whether the type is an ARRAY or a STRUCT that Spark can order. */
    public static boolean isComparable(Type type) {
        return type != null && (type.isArrayType() || type.isStructType()) && isOrderable(type);
    }

    /** Whether the bytes of a value of the type are no key of it: an ARRAY or STRUCT with a FLOAT/DOUBLE in it. */
    public static boolean hasFloatingKey(Type type) {
        return isComparable(type) && hasFloating(type);
    }

    private static boolean isOrderable(Type type) {
        if (type instanceof ArrayType array) {
            return isOrderable(array.getItemType());
        }
        if (type instanceof StructType struct) {
            return struct.getFields().stream().allMatch(field -> isOrderable(field.getType()));
        }
        return type.isNull() || type.isBoolean() || type.isNumericType() || type.isStringType() || type.isDateType()
                || type.isBinaryType();
    }

    /** A NULL literal, also with the cast the coercion gives it. */
    private static boolean isNull(Expr expr) {
        return expr instanceof NullLiteral || expr instanceof CastExpr && isNull(expr.getChild(0));
    }

    private static boolean hasFloating(Type type) {
        if (type instanceof ArrayType array) {
            return hasFloating(array.getItemType());
        }
        if (type instanceof StructType struct) {
            for (StructField field : struct.getFields()) {
                if (hasFloating(field.getType())) {
                    return true;
                }
            }
            return false;
        }
        return type.isFloatingPointType();
    }

    /**
     * The Spark comparison of an analyzed {@code BinaryPredicate} whose operands are ARRAY or STRUCT values.
     *
     * @return the replacement, or null when the native predicate already has Spark's result
     */
    static Expr rewriteComparison(BinaryPredicate node, SparkFunctionRewriter.Context ctx) {
        Expr left = node.getChild(0);
        Expr right = node.getChild(1);
        if (!isComparable(left.getType()) || !isComparable(right.getType()) || isNull(left) || isNull(right)) {
            // a comparison with a whole NULL is NULL in the native predicate too, which the optimizer can fold
            return null;
        }
        BinaryType op = node.getOp();
        // the type the native predicate compares at (ImplicitCastRule); the functions need the casts in the tree
        Type type = TypeManager.getCompatibleTypeForBinary(op.isRange(), left.getType(), right.getType());
        if (!isComparable(type)) {
            return null;
        }
        boolean joinKey = op.isEquivalence() && mayBeJoinKey(left, right);
        if (op == BinaryType.EQ_FOR_NULL && !(joinKey && hasFloating(type))) {
            return null;
        }
        Expr first = castTo(type, left, ctx);
        Expr second = castTo(type, right, ctx);
        if (joinKey) {
            return keyEquality(op, first, second, ctx);
        }
        return analyzed(new BinaryPredicate(op, call(FunctionSet.SPARK_COMPLEX_COMPARE, ctx, first, second),
                new IntLiteral(0, IntegerType.TINYINT)), ctx);
    }

    /** The equality of the keys of two values of one type, the form of a join key. */
    static Expr keyEquality(BinaryType op, Expr left, Expr right, SparkFunctionRewriter.Context ctx) {
        return analyzed(new BinaryPredicate(op, call(FunctionSet.SPARK_COMPLEX_KEY, ctx, left),
                call(FunctionSet.SPARK_COMPLEX_KEY, ctx, right)), ctx);
    }

    /**
     * Spark's IN list of an ARRAY or STRUCT value (In.eval compares with the ordering of the type): {@code value = item1
     * OR value = item2 ...} with the equality of {@link #rewriteComparison}, at the common type of the whole list. A
     * nondeterministic value is not repeated and keeps the native predicate.
     *
     * @return the replacement, or null to keep the predicate
     */
    public static Expr rewriteIn(InPredicate node, SparkFunctionRewriter.Context ctx) {
        Expr value = node.getChild(0);
        if (node.getChildren().size() < 2 || !isComparable(value.getType()) || node.contains(Subquery.class)
                || SparkFunctionRewriter.hasNondeterministicFunction(value)) {
            return null;
        }
        List<Type> types = node.getChildren().stream().map(Expr::getType).collect(Collectors.toList());
        Type type = TypeManager.getCompatibleTypeForBetweenAndIn(types, false);
        if (!isComparable(type)) {
            return null;
        }
        List<Expr> equalities = new ArrayList<>();
        for (int i = 1; i < node.getChildren().size(); i++) {
            Expr item = node.getChild(i);
            Expr operand = castTo(type, i == 1 ? value : ctx.copyOf(value), ctx);
            // a NULL item keeps its = NULL, which is NULL
            equalities.add(SparkFloatingComparisons.analyzedComparison(BinaryType.EQ, operand,
                    item.getType().isNull() ? item : castTo(type, item, ctx), ctx));
        }
        Expr any = anyOf(equalities, 0, equalities.size(), ctx);
        return node.isNotIn()
                ? analyzed(new CompoundPredicate(CompoundPredicate.Operator.NOT, any, null), ctx) : any;
    }

    /** A balanced OR of the operands in their order, so a long list is not a deep tree. */
    private static Expr anyOf(List<Expr> operands, int from, int to, SparkFunctionRewriter.Context ctx) {
        if (to - from == 1) {
            return operands.get(from);
        }
        int middle = (from + to) >>> 1;
        return analyzed(new CompoundPredicate(CompoundPredicate.Operator.OR, anyOf(operands, from, middle, ctx),
                anyOf(operands, middle, to, ctx)), ctx);
    }

    /**
     * Whether the equality may be the key of a join or of a correlated subquery: both operands read a column and no
     * relation is known to be on both sides. The columns of a relation without an alias are unknown and count as well.
     */
    private static boolean mayBeJoinKey(Expr left, Expr right) {
        List<TableName> leftRelations = relations(left);
        List<TableName> rightRelations = relations(right);
        return !leftRelations.isEmpty() && !rightRelations.isEmpty()
                && rightRelations.stream().noneMatch(name -> name != null && leftRelations.contains(name));
    }

    /** The relation of each column of the expression, null when it has no alias; not the arguments of its lambdas. */
    private static List<TableName> relations(Expr expr) {
        List<SlotRef> slots = Lists.newArrayList();
        expr.collect(SlotRef.class, slots);
        List<TableName> relations = new ArrayList<>();
        for (SlotRef slot : slots) {
            if (!slot.isFromLambda()) {
                relations.add(slot.getTblNameWithoutAnalyzed());
            }
        }
        return relations;
    }

    static Expr castTo(Type type, Expr value, SparkFunctionRewriter.Context ctx) {
        if (type.matchesType(value.getType())) {
            return value;
        }
        CastExpr cast = SparkExprs.cast(type, value);
        ctx.analyze(cast);
        return cast;
    }

    private static Expr call(String function, SparkFunctionRewriter.Context ctx, Expr... arguments) {
        return analyzed(new FunctionCallExpr(function, Lists.newArrayList(arguments)), ctx);
    }

    private static Expr analyzed(Expr node, SparkFunctionRewriter.Context ctx) {
        ctx.analyze(node);
        return node;
    }
}
