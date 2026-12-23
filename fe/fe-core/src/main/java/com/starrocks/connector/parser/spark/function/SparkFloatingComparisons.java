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
import com.starrocks.connector.parser.spark.SparkUsingEquality;
import com.starrocks.sql.ast.expression.BetweenPredicate;
import com.starrocks.sql.ast.expression.BinaryPredicate;
import com.starrocks.sql.ast.expression.BinaryType;
import com.starrocks.sql.ast.expression.BoolLiteral;
import com.starrocks.sql.ast.expression.CaseExpr;
import com.starrocks.sql.ast.expression.CaseWhenClause;
import com.starrocks.sql.ast.expression.CompoundPredicate;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.InPredicate;
import com.starrocks.sql.ast.expression.IsNullPredicate;
import com.starrocks.sql.ast.expression.NullLiteral;
import com.starrocks.sql.ast.expression.SlotRef;
import com.starrocks.sql.ast.expression.Subquery;
import com.starrocks.sql.common.TypeManager;
import com.starrocks.type.Type;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Batch 18 (batch18-semantics-types.md 1.1 M1, audit-b18.md 2.1): Spark's comparison of FLOAT/DOUBLE values. Spark
 * compares two floating point values with SQLOrderingUtil.compareDoubles/compareFloats and its EqualTo/EqualNullSafe
 * code: NaN equals NaN and is greater than any other value, -0.0 equals 0.0. The native operators compare with the
 * IEEE operators, where NaN is unequal to everything, itself included, and neither less nor greater than anything.
 * Measured on Spark 3.5.2 and 4.2.0, LEGACY and ANSI alike (research/evidence-b18, probes/b18_semantics.sql
 * b18_nan_*): {@code NaN = NaN}, {@code NaN <=> NaN}, {@code NaN >= NaN}, {@code 1.0 < NaN}, {@code NaN > 1.0} and
 * {@code NaN IN (NaN, 1.0)} are true, {@code NaN != NaN} and {@code NaN < NaN} are false.
 *
 * <p>The comparison keeps the native operator wherever the two already agree, so the storage layer and the planner
 * see the same predicate as before:
 * <ul>
 *   <li>an operand that is a known constant other than NaN (a literal, a folded cast, Spark's string to DOUBLE
 *   conversion of a constant; {@link SparkConstantDouble}) makes {@code =}, {@code <>}, {@code <=>} and the range
 *   comparisons that ask for a value below the constant ({@code x < k}, {@code x <= k}) exact already; the range
 *   comparisons that ask for a value above the constant ({@code x > k}, {@code x >= k}) stay native as well, a
 *   documented difference: the rewrite would add an {@code OR x != x} that the storage layer cannot evaluate, so the
 *   zone map, the late materialization and the pushed down predicate of {@code price > 100} would be lost for every
 *   DOUBLE column to make a NaN value pass (audit-b18.md 4.1, open question 1);</li>
 *   <li>a constant NaN operand turns the comparison into the NaN test of the other operand ({@code x = NaN} is
 *   {@code x != x}), and two known constants fold to the Spark result;</li>
 *   <li>{@code =} and {@code <=>} of two operands that read columns of two different relations are the key of a hash
 *   join (or of a correlated subquery the planner turns into a join), which the OR of the rewrite would turn into a
 *   nested loop join. Batch 18 kept them native (a NaN key did not match, -0.0 did not match 0.0); batch 21 compares
 *   their keys {@code spark_float_key(x) = spark_float_key(y)}, still one expression per side (audit-b21.md S1);</li>
 *   <li>an operand with a nondeterministic function is not repeated, so its comparison stays native.</li>
 * </ul>
 * Everywhere else the comparison of two values x and y becomes, with only native nodes ({@code x != x} is the NaN test,
 * NULL for a NULL x):
 * <pre>
 *   x = y    x = y OR (x != x AND y != y)
 *   x != y   x != y AND (x = x OR y = y)
 *   x <=> y  x <=> y OR (x IS NOT NULL AND y IS NOT NULL AND x != x AND y != y)
 *   x < y    x < y OR (x = x AND y != y)          (x > y is y < x)
 *   x <= y   x <= y OR (y != y AND x IS NOT NULL) (x >= y is y <= x)
 * </pre>
 * which keeps the NULL result of a NULL operand. The replacement is made of native nodes only, so a view stores it
 * and reads it back with the same meaning in every session.
 *
 * <p>IN, BETWEEN, the simple CASE ({@code CASE x WHEN v THEN ...}, Spark's EqualTo), nullif and the lookup of a
 * {@code map(...)} constructor (batch 16, audit-b16.md 7.1(b)) compare the same way.
 */
public final class SparkFloatingComparisons {
    private SparkFloatingComparisons() {
    }

    /** What the analysis knows about an operand. */
    private enum Known {
        NAN, NUMBER, NULL, UNKNOWN
    }

    /**
     * The Spark comparison of an analyzed {@code BinaryPredicate} whose operands are FLOAT or DOUBLE (the Spark
     * comparison coercion already gave them the common type), or ARRAY or STRUCT ({@link SparkComplexComparisons}).
     *
     * @return the replacement, or null when the native predicate already has Spark's result
     */
    public static Expr rewriteComparison(BinaryPredicate node, SparkFunctionRewriter.Context ctx) {
        if (node instanceof SparkUsingEquality) {
            return usingEquality(node.getChild(0), node.getChild(1), ctx);
        }
        if (node.getChildren().size() == 2 && SparkComplexComparisons.isComparable(node.getChild(0).getType())) {
            // batch 33 P31-109: ARRAY and STRUCT values, whose NULL elements Spark orders
            return SparkComplexComparisons.rewriteComparison(node, ctx);
        }
        if (node.getChildren().size() != 2 || !isFloating(node.getChild(0)) || !isFloating(node.getChild(1))) {
            return null;
        }
        switch (node.getOp()) {
            case EQ:
            case NE:
            case EQ_FOR_NULL:
            case LT:
            case LE:
            case GT:
            case GE:
                return compare(node.getOp(), node.getChild(0), node.getChild(1), true, ctx);
            default:
                return null;
        }
    }

    /**
     * An analyzed comparison with the Spark semantics of the statement: the Spark comparison coercion runs on the
     * new predicate, then {@link #rewriteComparison}. The operands must be analyzed nodes that the caller does not use
     * elsewhere (copies).
     */
    public static Expr analyzedComparison(BinaryType op, Expr left, Expr right, SparkFunctionRewriter.Context ctx) {
        BinaryPredicate comparison = new BinaryPredicate(op, left, right);
        comparison.setDialectContext(ctx.semantics());
        ctx.analyze(comparison);
        Expr spark = rewriteComparison(comparison, ctx);
        return spark != null ? spark : comparison;
    }

    /**
     * Spark's IN of a FLOAT/DOUBLE value (In.eval: ordering.equiv, so NaN finds NaN). A list of known constants other
     * than NaN keeps the native predicate. Otherwise the list becomes
     * {@code value IN (the known constants) OR value != value (for a NaN item) OR value = item ...} with the Spark
     * equality of {@link #analyzedComparison} for every other item: the OR is true when an item matches, NULL when
     * none does and an item or the value is NULL, which is the result of Spark's In. A NaN item no longer reaches the
     * backend's IN, which needs literal items (the Spark CAST('NaN' AS DOUBLE) is not folded: b18_nan_in raised
     * "VectorizedInPredicate value not const" on b16fix2).
     *
     * @return the replacement, or null to keep the predicate
     */
    public static Expr rewriteIn(InPredicate node, SparkFunctionRewriter.Context ctx) {
        if (node.getChildren().size() < 2) {
            return null;
        }
        List<Expr> subqueries = Lists.newArrayList();
        node.collect(expr -> expr instanceof Subquery, subqueries);
        Expr value = node.getChild(0);
        if (!subqueries.isEmpty() || !isFloating(value) || SparkFunctionRewriter.hasNondeterministicFunction(value)) {
            return null;
        }
        List<Expr> constants = new ArrayList<>();
        boolean nanItem = false;
        List<Expr> others = new ArrayList<>();
        for (int i = 1; i < node.getChildren().size(); i++) {
            Expr item = node.getChild(i);
            if (!isFloating(item) && !item.getType().isNull()) {
                return null;
            }
            Known known = known(item, ctx);
            if (known == Known.NUMBER || known == Known.NULL) {
                constants.add(item);
            } else if (known == Known.NAN) {
                nanItem = true;
            } else {
                others.add(item);
            }
        }
        if (!nanItem && others.isEmpty()) {
            return null;
        }
        Operand operand = new Operand(value);
        List<Expr> disjuncts = new ArrayList<>();
        if (!constants.isEmpty()) {
            InPredicate in = new InPredicate(operand.next(ctx), constants, false);
            ctx.analyze(in);
            disjuncts.add(in);
        }
        if (nanItem) {
            disjuncts.add(isNaN(operand, ctx));
        }
        for (Expr item : others) {
            disjuncts.add(analyzedComparison(BinaryType.EQ, operand.next(ctx), item, ctx));
        }
        Expr chain = disjuncts.get(0);
        for (int i = 1; i < disjuncts.size(); i++) {
            chain = compound(CompoundPredicate.Operator.OR, chain, disjuncts.get(i), ctx);
        }
        return node.isNotIn() ? not(chain, ctx) : chain;
    }

    /**
     * Spark's {@code x BETWEEN lo AND hi} of a FLOAT/DOUBLE value: {@code x >= lo AND x <= hi} with the Spark
     * comparisons (Spark 3.5 parses it into the two comparisons, Spark 4.2 has a Between expression with the same
     * result: b18_nan_between, true for {@code NaN BETWEEN 0.0 AND NaN}). Two known bounds other than NaN keep the
     * native predicate: NaN is neither below nor above them in both engines.
     *
     * @return the replacement, or null to keep the predicate
     */
    public static Expr rewriteBetween(BetweenPredicate node, SparkFunctionRewriter.Context ctx) {
        Expr value = node.getChild(0);
        Expr lower = node.getChild(1);
        Expr upper = node.getChild(2);
        if (!isFloating(value) || SparkFunctionRewriter.hasNondeterministicFunction(value)) {
            return null;
        }
        if (known(lower, ctx) == Known.NUMBER && known(upper, ctx) == Known.NUMBER) {
            return null;
        }
        Operand operand = new Operand(value);
        Expr atLeast = analyzedComparison(BinaryType.GE, operand.next(ctx), lower, ctx);
        Expr atMost = analyzedComparison(BinaryType.LE, operand.next(ctx), upper, ctx);
        Expr between = compound(CompoundPredicate.Operator.AND, atLeast, atMost, ctx);
        return node.isNotBetween() ? not(between, ctx) : between;
    }

    /**
     * Spark's simple CASE ({@code CASE x WHEN v1 THEN r1 ...}) of a FLOAT/DOUBLE operand, which Spark's parser turns
     * into {@code CASE WHEN x = v1 THEN r1 ...} (b18_nan_case_simple: {@code CASE NaN WHEN NaN} takes the branch); the
     * native CaseExpr compares the operand with the IEEE equality in the backend. Batch 33 P31-111: the same for an
     * ARRAY or STRUCT operand, where the native CaseExpr never matches a value with a NULL element.
     *
     * @return the searched CASE, or null to keep the expression
     */
    public static Expr rewriteSimpleCase(CaseExpr node, SparkFunctionRewriter.Context ctx) {
        if (!node.hasCaseExpr()) {
            return null;
        }
        Expr value = node.getChild(0);
        boolean complex = SparkComplexComparisons.isComparable(value.getType());
        if ((!isFloating(value) && !complex) || SparkFunctionRewriter.hasNondeterministicFunction(value)) {
            return null;
        }
        int end = node.hasElseExpr() ? node.getChildren().size() - 1 : node.getChildren().size();
        boolean anyNeeded = complex;
        for (int i = 1; i < end && !anyNeeded; i += 2) {
            Known known = known(node.getChild(i), ctx);
            anyNeeded |= known != Known.NUMBER && known != Known.NULL;
        }
        if (!anyNeeded) {
            return null;
        }
        Operand operand = new Operand(value);
        List<CaseWhenClause> clauses = new ArrayList<>();
        for (int i = 1; i < end; i += 2) {
            Expr when = analyzedComparison(BinaryType.EQ, operand.next(ctx), node.getChild(i), ctx);
            clauses.add(new CaseWhenClause(when, node.getChild(i + 1)));
        }
        Expr otherwise = node.hasElseExpr() ? node.getChild(node.getChildren().size() - 1) : null;
        CaseExpr searched = new CaseExpr(null, clauses, otherwise, node.getPos());
        searched.setDialectContext(node.getDialectContext());
        ctx.analyze(searched);
        return searched;
    }

    // ------------------------------------------------------------------------------------------------ the rewrite

    /**
     * @param joinKeyCheck whether an equality of two different relations stays native (false where the predicate is
     *                     never a join key)
     */
    private static Expr compare(BinaryType op, Expr left, Expr right, boolean joinKeyCheck,
                                SparkFunctionRewriter.Context ctx) {
        // x > y is y < x and x >= y is y <= x: only = != <=> < <= remain
        if (op == BinaryType.GT || op == BinaryType.GE) {
            return compare(op == BinaryType.GT ? BinaryType.LT : BinaryType.LE, right, left, joinKeyCheck, ctx);
        }
        Known lk = known(left, ctx);
        Known rk = known(right, ctx);
        if (lk == Known.NULL || rk == Known.NULL) {
            // a NULL operand: NULL for every operator but <=>, whose native result (true for two NULLs, false for a
            // NULL and any value, NaN included) is Spark's as well
            return null;
        }
        if (lk != Known.UNKNOWN && rk != Known.UNKNOWN) {
            if (lk == Known.NUMBER && rk == Known.NUMBER) {
                return null;
            }
            // NaN against a number or a NaN: the Spark order puts NaN above every number and equal to itself
            int order = lk == rk ? 0 : (lk == Known.NAN ? 1 : -1);
            return new BoolLiteral(holds(op, order));
        }
        if (lk == Known.NUMBER || rk == Known.NUMBER) {
            // a number against an unknown operand: = != <=> and x < k, x <= k are exact; k < x and k <= x (x > k,
            // x >= k) miss a NaN x and stay native for the storage layer (class comment, open question 1)
            return null;
        }
        if (lk == Known.NAN || rk == Known.NAN) {
            boolean nanOnTheLeft = lk == Known.NAN;
            Expr other = nanOnTheLeft ? right : left;
            if (SparkFunctionRewriter.hasNondeterministicFunction(other)) {
                return null;
            }
            return againstNaN(op, new Operand(other), nanOnTheLeft, ctx);
        }
        if (SparkFunctionRewriter.hasNondeterministicFunction(left)
                || SparkFunctionRewriter.hasNondeterministicFunction(right)) {
            return null;
        }
        if (joinKeyCheck && (op == BinaryType.EQ || op == BinaryType.EQ_FOR_NULL) && differentRelations(left, right)) {
            return keyEquality(op, left, right, ctx);
        }
        return twoValues(op, new Operand(left), new Operand(right), ctx);
    }

    /**
     * Batch 21 (audit-b21.md S1): the equality of two operands of two different relations, the key of a hash join or
     * of a correlated subquery. {@code spark_float_key(x) = spark_float_key(y)} compares the BIGINT bits of the
     * normalized values, which are equal exactly when Spark's EqualTo holds (-0.0 = 0.0, NaN = NaN), and stays an
     * equality of two expressions, one per side, so the planner still builds a hash join on it (the OR of the
     * rewrite below would make it a nested loop join). Every hash table, set and exchange the join uses then sees one
     * key for -0.0/0.0 and one for every NaN, which the native FLOAT/DOUBLE key (hashed by its bytes, compared with ==)
     * does not give. A NULL operand keeps the NULL of = and the NULL handling of <=>.
     */
    private static Expr keyEquality(BinaryType op, Expr left, Expr right, SparkFunctionRewriter.Context ctx) {
        return binary(op, floatKey(left, ctx), floatKey(right, ctx), ctx);
    }

    /**
     * Batch 33 P31-122 (audit-b33-fix3.md): the equality of a USING column with a FLOAT/DOUBLE or a STRUCT on one side:
     * always the equality of the keys, at the type the native predicate compares at.
     */
    private static Expr usingEquality(Expr left, Expr right, SparkFunctionRewriter.Context ctx) {
        Type type = TypeManager.getCompatibleTypeForBinary(false, left.getType(), right.getType());
        if (SparkComplexComparisons.isComparable(left.getType()) && SparkComplexComparisons.isComparable(right.getType())
                && SparkComplexComparisons.isComparable(type)) {
            return SparkComplexComparisons.keyEquality(BinaryType.EQ, SparkComplexComparisons.castTo(type, left, ctx),
                    SparkComplexComparisons.castTo(type, right, ctx), ctx);
        }
        if (!type.isFloatingPointType()) {
            return null;
        }
        return keyEquality(BinaryType.EQ, SparkComplexComparisons.castTo(type, left, ctx),
                SparkComplexComparisons.castTo(type, right, ctx), ctx);
    }

    private static Expr floatKey(Expr value, SparkFunctionRewriter.Context ctx) {
        FunctionCallExpr key = new FunctionCallExpr(FunctionSet.SPARK_FLOAT_KEY, Lists.newArrayList(value));
        ctx.analyze(key);
        return key;
    }

    /** Whether {@code order} (the Spark comparison of left with right: -1, 0, 1) satisfies the operator. */
    private static boolean holds(BinaryType op, int order) {
        switch (op) {
            case EQ:
            case EQ_FOR_NULL:
                return order == 0;
            case NE:
                return order != 0;
            case LT:
                return order < 0;
            default:
                // LE
                return order <= 0;
        }
    }

    /** {@code x op NaN} (or {@code NaN op x} when {@code nanOnTheLeft}) for an x the analysis does not know. */
    private static Expr againstNaN(BinaryType op, Operand x, boolean nanOnTheLeft, SparkFunctionRewriter.Context ctx) {
        switch (op) {
            case EQ:
                return isNaN(x, ctx);
            case NE:
                return isNotNaN(x, ctx);
            case EQ_FOR_NULL:
                return compound(CompoundPredicate.Operator.AND, isNotNull(x.next(ctx), ctx), isNaN(x, ctx), ctx);
            case LT:
                if (nanOnTheLeft) {
                    // NaN < x is false for every x, NULL for a NULL x
                    return compound(CompoundPredicate.Operator.AND, isNaN(x, ctx), isNotNaN(x, ctx), ctx);
                }
                // x < NaN: every value but NaN
                return isNotNaN(x, ctx);
            default:
                // LE
                if (nanOnTheLeft) {
                    // NaN <= x: x is NaN
                    return isNaN(x, ctx);
                }
                // x <= NaN: every value, NULL for a NULL x
                return compound(CompoundPredicate.Operator.OR, isNotNaN(x, ctx), isNaN(x, ctx), ctx);
        }
    }

    /** {@code x op y} for two operands the analysis does not know (the table of the class comment). */
    private static Expr twoValues(BinaryType op, Operand x, Operand y, SparkFunctionRewriter.Context ctx) {
        Expr plain = binary(op, x.next(ctx), y.next(ctx), ctx);
        switch (op) {
            case EQ:
                return compound(CompoundPredicate.Operator.OR, plain,
                        compound(CompoundPredicate.Operator.AND, isNaN(x, ctx), isNaN(y, ctx), ctx), ctx);
            case NE:
                return compound(CompoundPredicate.Operator.AND, plain,
                        compound(CompoundPredicate.Operator.OR, isNotNaN(x, ctx), isNotNaN(y, ctx), ctx), ctx);
            case EQ_FOR_NULL: {
                Expr bothNotNull = compound(CompoundPredicate.Operator.AND, isNotNull(x.next(ctx), ctx),
                        isNotNull(y.next(ctx), ctx), ctx);
                Expr bothNaN = compound(CompoundPredicate.Operator.AND, isNaN(x, ctx), isNaN(y, ctx), ctx);
                return compound(CompoundPredicate.Operator.OR, plain,
                        compound(CompoundPredicate.Operator.AND, bothNotNull, bothNaN, ctx), ctx);
            }
            case LT:
                return compound(CompoundPredicate.Operator.OR, plain,
                        compound(CompoundPredicate.Operator.AND, isNotNaN(x, ctx), isNaN(y, ctx), ctx), ctx);
            default:
                // LE
                return compound(CompoundPredicate.Operator.OR, plain,
                        compound(CompoundPredicate.Operator.AND, isNaN(y, ctx), isNotNull(x.next(ctx), ctx), ctx),
                        ctx);
        }
    }

    // ------------------------------------------------------------------------------------------------ the parts

    /** An operand used more than once: the first use is the analyzed node itself, every other an analyzed copy. */
    private static final class Operand {
        private final Expr expr;
        private boolean used;

        Operand(Expr expr) {
            this.expr = expr;
        }

        Expr next(SparkFunctionRewriter.Context ctx) {
            if (!used) {
                used = true;
                return expr;
            }
            return ctx.copyOf(expr);
        }
    }

    private static boolean isFloating(Expr expr) {
        Type type = expr.getType();
        return type != null && type.isFloatingPointType();
    }

    private static Known known(Expr expr, SparkFunctionRewriter.Context ctx) {
        if (expr instanceof NullLiteral) {
            return Known.NULL;
        }
        if (!expr.isConstant()) {
            return Known.UNKNOWN;
        }
        SparkConstantDouble value = SparkConstantDouble.ofPercentage(expr, ctx.semantics().ansi());
        if (!value.isKnown()) {
            return Known.UNKNOWN;
        }
        if (value.isNull()) {
            return Known.NULL;
        }
        return Double.isNaN(value.doubleValue()) ? Known.NAN : Known.NUMBER;
    }

    /**
     * Whether the two operands read columns of two different relations: both read a column, every column has the
     * alias of its relation, and no alias is on both sides. An operand without a column (a constant) or a column
     * whose relation is unknown is not a join key side.
     */
    private static boolean differentRelations(Expr left, Expr right) {
        Set<TableName> leftRelations = relations(left);
        Set<TableName> rightRelations = relations(right);
        if (leftRelations == null || rightRelations == null) {
            return false;
        }
        for (TableName relation : leftRelations) {
            if (rightRelations.contains(relation)) {
                return false;
            }
        }
        return true;
    }

    /** The relation aliases of the columns of the expression, null when it reads none or one has no alias. */
    private static Set<TableName> relations(Expr expr) {
        List<SlotRef> slots = Lists.newArrayList();
        expr.collect(SlotRef.class, slots);
        if (slots.isEmpty()) {
            return null;
        }
        Set<TableName> relations = new HashSet<>();
        for (SlotRef slot : slots) {
            TableName relation = slot.getTblNameWithoutAnalyzed();
            if (relation == null) {
                return null;
            }
            relations.add(relation);
        }
        return relations;
    }

    private static Expr binary(BinaryType op, Expr left, Expr right, SparkFunctionRewriter.Context ctx) {
        BinaryPredicate predicate = new BinaryPredicate(op, left, right);
        ctx.analyze(predicate);
        return predicate;
    }

    /** {@code x != x}: true for NaN, false for any other value, NULL for NULL. */
    private static Expr isNaN(Operand x, SparkFunctionRewriter.Context ctx) {
        return binary(BinaryType.NE, x.next(ctx), x.next(ctx), ctx);
    }

    /** {@code x = x}: false for NaN, true for any other value, NULL for NULL. */
    private static Expr isNotNaN(Operand x, SparkFunctionRewriter.Context ctx) {
        return binary(BinaryType.EQ, x.next(ctx), x.next(ctx), ctx);
    }

    private static Expr isNotNull(Expr x, SparkFunctionRewriter.Context ctx) {
        IsNullPredicate predicate = new IsNullPredicate(x, true);
        ctx.analyze(predicate);
        return predicate;
    }

    private static Expr compound(CompoundPredicate.Operator op, Expr left, Expr right,
                                 SparkFunctionRewriter.Context ctx) {
        CompoundPredicate predicate = new CompoundPredicate(op, left, right);
        ctx.analyze(predicate);
        return predicate;
    }

    private static Expr not(Expr operand, SparkFunctionRewriter.Context ctx) {
        CompoundPredicate predicate = new CompoundPredicate(CompoundPredicate.Operator.NOT, operand, null);
        ctx.analyze(predicate);
        return predicate;
    }
}
