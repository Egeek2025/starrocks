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

import com.google.common.base.Preconditions;
import com.google.common.collect.Lists;
import com.starrocks.catalog.FunctionSet;
import com.starrocks.connector.parser.spark.SparkRaisingFunctions;
import com.starrocks.sql.ast.OrderByElement;
import com.starrocks.sql.ast.expression.AnalyticExpr;
import com.starrocks.sql.ast.expression.ArithmeticExpr;
import com.starrocks.sql.ast.expression.CastExpr;
import com.starrocks.sql.ast.expression.DecimalLiteral;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.FunctionParams;
import com.starrocks.sql.ast.expression.IntLiteral;
import com.starrocks.sql.ast.expression.Subquery;
import com.starrocks.type.IntegerType;
import com.starrocks.type.PrimitiveType;
import com.starrocks.type.ScalarType;
import com.starrocks.type.Type;
import com.starrocks.type.TypeFactory;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * The Spark DECIMAL sum and avg of an argument precision of at most 28 as native aggregates (phase 2 batch 6,
 * rules R1 and R2 of batch6-sum.md): the analyzed {@code spark_sum(v, mode)} / {@code spark_avg(v, mode)} is
 * replaced by the native {@code sum} (and {@code count}) with the Spark result type and the Spark overflow
 * check applied once, to the final value. The native optimizer rules then see an ordinary {@code sum}: the
 * aggregate push down below a join, the rollup rewrite of a materialized view, the associativity rewrites.
 *
 * <p>Why the result is the Spark one (sum-pushdown/options.md section 2, option 3): every value of a
 * DECIMAL(p, s) column is below 10^(p - s) in magnitude, so any partial sum of N rows is below N * 10^(p - s);
 * it can leave Spark's DECIMAL(p + 10, s) sum buffer only when N exceeds 10^10. Below that bound neither the
 * Spark buffer nor the native DECIMAL128 accumulator (38 digits, p + 10 &lt;= 38) ever overflows, every
 * intermediate sum is exact in both, and the final sums are the same integer. A group of more than 10^10 rows
 * whose partial sums leave the range and come back can differ; Spark's own result then depends on the partial
 * aggregation of each partition as well.
 *
 * <ul>
 *   <li>sum (R1): {@code spark_decimal_check(CAST(sum(v) AS DECIMAL128(p + 10, s)), sum(v), sum(v), mode)}. The
 *   check is the one of the Spark DECIMAL {@code + - *}: a value outside DECIMAL(p + 10, s) is NULL in LEGACY and
 *   TRY and raises NUMERIC_VALUE_OUT_OF_RANGE in ANSI; an empty or all NULL group is a NULL sum, which the check
 *   passes through. The CAST is explicit so that a view or a materialized view stores it.</li>
 *   <li>avg (R2): {@code spark_decimal_divide(<the checked sum>, CAST(count(v) AS DECIMAL128(19, 0)), mode)},
 *   typed DECIMAL(p + 4, s + 4) ({@code SparkDecimalFunctions#rectifyFunction}). The backend divides the exact
 *   sum by the exact count once and rounds HALF_UP (away from zero) to the scale s + 4, which is what
 *   {@code spark_avg} does (be/src/exprs/agg/spark_avg.h, spark_avg_divide_checked; be/src/exprs/
 *   spark_math_functions.cpp, decimal_divide_row): no second rounding. count(v) is 0 exactly when sum(v) is
 *   NULL, and a NULL operand is NULL before the zero divisor is looked at, so an empty group is NULL in every
 *   mode.</li>
 * </ul>
 * The window form runs the native window aggregates over the same window. A precision above 28, a DECIMAL256 or
 * an integral argument (the ANSI and TRY integral sum) keeps {@code spark_sum}/{@code spark_avg} (R3), and so does
 * a PIVOT, which keeps the analyzed aggregate node itself rather than the replacement.
 *
 * <p>An argument that can raise ({@link SparkRaisingFunctions#containsRaisingFunction(Expr)}, for example a DECIMAL
 * division or a string cast in ANSI mode) keeps {@code spark_sum}/{@code spark_avg} as well: see {@link #shapeOf}.
 *
 * <p>The DISTINCT form keeps {@code spark_sum}/{@code spark_avg} as well (audit-b6-sum.md, pending decision P2): the
 * native aggregates carry no Spark dialect marker, and SparkDistinctAggChecker decides by that marker whether a
 * DISTINCT call that reaches the physical plan unrewritten has to be rejected. A native {@code sum(DISTINCT v)}
 * next to another DISTINCT call of the statement would hide that second call from the check, and the single phase
 * aggregate with two DISTINCT calls ignores the marker in the backend (DistinctAggGuardTest). The Spark DISTINCT
 * aggregate keeps its explicit deduplication (SparkDistinctAggRewriter).
 */
public final class SparkNativeDecimalAggregates {
    /** The largest argument precision whose Spark sum type DECIMAL(p + 10, s) is not capped at 38 digits. */
    public static final int MAX_NATIVE_PRECISION = 28;

    /**
     * The type of the count divisor of the avg division. Any BIGINT count fits 19 digits; the type also tells the
     * analysis of a stored definition that the division is the Spark avg one ({@link #isCountDivisor}): the
     * Spark DECIMAL division of an expression promotes a BIGINT operand to DECIMAL(20, 0), and that promotion is
     * implicit, so it is not stored.
     */
    private static final ScalarType COUNT_DIVISOR_TYPE =
            TypeFactory.createDecimalV3Type(PrimitiveType.DECIMAL128, 19, 0);

    private SparkNativeDecimalAggregates() {
    }

    /** What the analyzed Spark aggregate call is: avg or sum, the argument type and the eval_mode constant. */
    private static final class Shape {
        private final boolean avg;
        private final ScalarType argType;
        private final long mode;

        private Shape(boolean avg, ScalarType argType, long mode) {
            this.avg = avg;
            this.argType = argType;
            this.mode = mode;
        }
    }

    /**
     * The native form of an analyzed {@code spark_sum}/{@code spark_avg} aggregate (not a window function).
     *
     * @return the analyzed replacement, or null when the call keeps the Spark aggregate
     */
    public static Expr rewriteAggregate(FunctionCallExpr call, SparkFunctionRewriter.Context ctx) {
        if (call.isAnalyticFnCall() || call.isDistinct()) {
            return null;
        }
        Shape shape = shapeOf(call);
        if (shape == null) {
            return null;
        }
        Expr value = aggregateArgument(call.getChild(0), ctx);
        Expr sum = analyzed(nativeAggregate(FunctionSet.SUM, call, value), ctx);
        Expr checked = checkedSum(sum, shape, ctx);
        if (!shape.avg) {
            return checked;
        }
        Expr count = analyzed(nativeAggregate(FunctionSet.COUNT, call, ctx.copyOf(value)), ctx);
        return average(checked, count, shape, ctx);
    }

    /**
     * The native form of an analyzed {@code spark_sum}/{@code spark_avg} window function: the native window sum
     * (and count) over the same window.
     *
     * @return the analyzed replacement, or null when the window function keeps the Spark aggregate
     */
    public static Expr rewriteAnalytic(AnalyticExpr analytic, SparkFunctionRewriter.Context ctx) {
        FunctionCallExpr call = analytic.getFnCall();
        if (call.isDistinct()) {
            return null;
        }
        Shape shape = shapeOf(call);
        if (shape == null) {
            return null;
        }
        Expr value = aggregateArgument(call.getChild(0), ctx);
        Expr sum = over(analytic, nativeAggregate(FunctionSet.SUM, call, value), ctx);
        Expr checked = checkedSum(sum, shape, ctx);
        if (!shape.avg) {
            return checked;
        }
        Expr count = over(analytic, nativeAggregate(FunctionSet.COUNT, call, ctx.copyOf(value)), ctx);
        return average(checked, count, shape, ctx);
    }

    /**
     * Whether the second argument type of a {@code spark_decimal_divide} is the count divisor of the avg division,
     * see {@link #COUNT_DIVISOR_TYPE}.
     */
    public static boolean isCountDivisor(Type type) {
        return type.getPrimitiveType() == PrimitiveType.DECIMAL128
                && ((ScalarType) type).getScalarPrecision() == COUNT_DIVISOR_TYPE.getScalarPrecision()
                && ((ScalarType) type).getScalarScale() == COUNT_DIVISOR_TYPE.getScalarScale();
    }

    /**
     * The result type of the avg division of a checked sum of type DECIMAL(p + 10, s): Spark's avg type
     * DECIMAL(p + 4, s + 4) (SparkDecimalFunctions#rectifyAggReturnType for spark_avg, without the bound that
     * a precision of at most 28 never reaches).
     */
    public static ScalarType averageType(ScalarType sumType) {
        int scale = Math.min(sumType.getScalarScale() + 4, 38);
        int precision = Math.min(Math.max(sumType.getScalarPrecision() - 6, scale), 38);
        return TypeFactory.createDecimalV3Type(PrimitiveType.DECIMAL128, precision, scale);
    }

    private static Shape shapeOf(FunctionCallExpr call) {
        String name = call.getFunctionName();
        boolean avg = FunctionSet.SPARK_AVG.equalsIgnoreCase(name);
        if (!avg && !FunctionSet.SPARK_SUM.equalsIgnoreCase(name)) {
            return null;
        }
        if (call.getFn() == null || call.getChildren().size() != 2 || !(call.getChild(1) instanceof IntLiteral)) {
            return null;
        }
        Expr value = call.getChild(0);
        Type type = value.getType();
        if (type == null || !type.isDecimalV3() || type.isDecimal256()
                || ((ScalarType) type).getScalarPrecision() > MAX_NATIVE_PRECISION) {
            return null;
        }
        // the avg uses the argument twice (sum and count): a copy of a scalar subquery is planned as a subquery of
        // its own (audit-plan-impact.md), so such an argument keeps the Spark aggregate, for sum as well
        List<Expr> subqueries = new ArrayList<>();
        value.collect(e -> e instanceof Subquery, subqueries);
        if (!subqueries.isEmpty()) {
            return null;
        }
        // nor a nondeterministic argument: the sum and the count would read two evaluations of it, which can differ
        // (a FILTER condition that calls rand() is in the argument as well, sr-fork-review C-01)
        List<Expr> nondeterministic = new ArrayList<>();
        value.collect(e -> e instanceof FunctionCallExpr && ((FunctionCallExpr) e).isNondeterministicBuiltinFnName(),
                nondeterministic);
        if (!nondeterministic.isEmpty()) {
            return null;
        }
        // An argument that can fail the statement keeps the Spark aggregate (audit-b6-sum.md P4): the native sum can
        // be pushed down below a join, and the pushed down projection evaluates the argument for the rows the join
        // removes, which Spark never evaluates. See mayRaise.
        if (mayRaise(value)) {
            return null;
        }
        return new Shape(avg, (ScalarType) type, ((IntLiteral) call.getChild(1)).getLongValue());
    }

    /**
     * Whether the analyzed argument can fail the statement (P4). Every node is asked
     * {@link SparkRaisingFunctions#raisesByItself}, the node level rule of the conditional evaluation: an eval_mode
     * function with the ANSI mode, and the functions that raise in every mode. Two DECIMAL arithmetic shapes that can
     * be proven never to raise are exempt ({@link #provablyCannotRaise}); their operands are still checked. The
     * global rule of SparkRaisingFunctions is not changed.
     */
    static boolean mayRaise(Expr expr) {
        if (expr == null) {
            return false;
        }
        boolean exempt = expr instanceof FunctionCallExpr && provablyCannotRaise((FunctionCallExpr) expr);
        if (!exempt && SparkRaisingFunctions.raisesByItself(expr)) {
            return true;
        }
        for (Expr child : expr.getChildren()) {
            if (mayRaise(child)) {
                return true;
            }
        }
        return false;
    }

    /**
     * The DECIMAL arithmetic calls of the Spark rewrite (SparkFunctionRewriter#rewriteDecimalArithmetic) that cannot
     * raise whatever the row, in ANSI mode as well (audit-b6-sum.md section 1.3 has the proofs):
     * <ul>
     *   <li>{@code spark_decimal_check(<native + - *>, left, right, mode)} whose Spark result type is the exact type
     *   (no precision loss adjustment: the exact precision is at most 38). Both operands are in their DECIMAL(p, s)
     *   range, so the exact result fits the exact type, the native DECIMAL128 operator cannot overflow (at most 38
     *   digits), and the check never finds a value out of range or a NULL from an overflow.</li>
     *   <li>{@code spark_decimal_divide(left, <non zero constant>, mode)} whose Spark result type is the exact type as
     *   well. A non zero divisor rules out DIVIDE_BY_ZERO; |left / right| &lt; 10^(p1 - s1 + s2) because
     *   |right| &gt;= 10^-s2, and the HALF_UP rounding at the result scale cannot reach that bound, so the quotient
     *   fits the integer digits of the result type.</li>
     * </ul>
     * A shape whose type needs the precision loss adjustment, a divisor that is not a non zero constant, and any
     * other call are not exempt.
     */
    static boolean provablyCannotRaise(FunctionCallExpr call) {
        String name = call.getFunctionName();
        if (FunctionSet.SPARK_DECIMAL_CHECK.equalsIgnoreCase(name) && call.getChildren().size() == 4) {
            Expr value = unwrapCasts(call.getChild(0));
            if (!(value instanceof ArithmeticExpr)) {
                return false;
            }
            ArithmeticExpr.Operator op = ((ArithmeticExpr) value).getOp();
            if (op != ArithmeticExpr.Operator.ADD && op != ArithmeticExpr.Operator.SUBTRACT
                    && op != ArithmeticExpr.Operator.MULTIPLY) {
                return false;
            }
            return isExactType(call.getType(), op, call.getChild(1).getType(), call.getChild(2).getType());
        }
        if (FunctionSet.SPARK_DECIMAL_DIVIDE.equalsIgnoreCase(name) && call.getChildren().size() == 3) {
            return isNonZeroConstant(call.getChild(1))
                    && isExactType(call.getType(), ArithmeticExpr.Operator.DIVIDE,
                    call.getChild(0).getType(), call.getChild(1).getType());
        }
        return false;
    }

    /** Whether {@code result} is the exact Spark type of the operator, at most 38 digits (no adjustment). */
    private static boolean isExactType(Type result, ArithmeticExpr.Operator op, Type left, Type right) {
        if (result == null || left == null || right == null || !result.isDecimalV3() || !left.isDecimalV3()
                || !right.isDecimalV3()) {
            return false;
        }
        int[] exact = SparkFunctionRewriter.decimalArithmeticExact(op, (ScalarType) left, (ScalarType) right);
        return exact != null && exact[0] <= 38
                && ((ScalarType) result).getScalarPrecision() == exact[0]
                && ((ScalarType) result).getScalarScale() == exact[1];
    }

    /**
     * A divisor that is a non zero numeric literal, possibly under casts, whose value the casts keep exactly: every
     * cast is to a DECIMAL that holds the value, so no cast turns it into NULL or another value.
     */
    private static boolean isNonZeroConstant(Expr divisor) {
        List<Type> targets = new ArrayList<>();
        Expr expr = divisor;
        while (expr instanceof CastExpr && expr.getChildren().size() == 1) {
            targets.add(expr.getType());
            expr = expr.getChild(0);
        }
        BigDecimal value;
        if (expr instanceof IntLiteral) {
            value = BigDecimal.valueOf(((IntLiteral) expr).getLongValue());
        } else if (expr instanceof DecimalLiteral) {
            value = ((DecimalLiteral) expr).getValue();
        } else {
            return false;
        }
        if (value == null || value.signum() == 0) {
            return false;
        }
        targets.add(divisor.getType());
        for (Type target : targets) {
            if (target == null || !target.isDecimalV3()) {
                return false;
            }
            ScalarType decimal = (ScalarType) target;
            BigDecimal stripped = value.stripTrailingZeros();
            int scale = Math.max(stripped.scale(), 0);
            int integerDigits = stripped.precision() - stripped.scale();
            if (scale > decimal.getScalarScale()
                    || integerDigits > decimal.getScalarPrecision() - decimal.getScalarScale()) {
                return false;
            }
        }
        return true;
    }

    private static Expr unwrapCasts(Expr expr) {
        while (expr instanceof CastExpr && expr.getChildren().size() == 1) {
            expr = expr.getChild(0);
        }
        return expr;
    }

    /** A native aggregate of the value, a window function when the Spark call is one. Never DISTINCT. */
    private static FunctionCallExpr nativeAggregate(String name, FunctionCallExpr spark, Expr value) {
        FunctionCallExpr call = new FunctionCallExpr(name,
                new FunctionParams(false, Lists.newArrayList(value)), spark.getPos());
        call.setIsAnalyticFnCall(spark.isAnalyticFnCall());
        return call;
    }

    private static Expr analyzed(Expr node, SparkFunctionRewriter.Context ctx) {
        ctx.analyze(node);
        return node;
    }

    /** The native window aggregate over the window of {@code template}, analyzed. */
    private static Expr over(AnalyticExpr template, FunctionCallExpr call, SparkFunctionRewriter.Context ctx) {
        List<Expr> partitions = new ArrayList<>();
        for (Expr partition : template.getPartitionExprs()) {
            partitions.add(partition.clone());
        }
        List<OrderByElement> orderBy = new ArrayList<>();
        for (OrderByElement element : template.getOrderByElements()) {
            orderBy.add(element.clone());
        }
        List<String> hints = new ArrayList<>();
        if (template.getPartitionHint() != null) {
            hints.add(template.getPartitionHint());
        }
        if (template.getSkewHint() != null) {
            hints.add(template.getSkewHint());
        }
        AnalyticExpr analytic = new AnalyticExpr(call, partitions, orderBy,
                template.getWindow() == null ? null : template.getWindow().clone(), hints, template.getPos());
        ctx.analyze(analytic);
        return analytic;
    }

    /** The Spark check of the final sum against DECIMAL(p + 10, s), the Spark sum type. */
    private static Expr checkedSum(Expr sum, Shape shape, SparkFunctionRewriter.Context ctx) {
        ScalarType sumType = TypeFactory.createDecimalV3Type(PrimitiveType.DECIMAL128,
                shape.argType.getScalarPrecision() + 10, shape.argType.getScalarScale());
        Expr value = explicitCast(sumType, sum, ctx);
        FunctionCallExpr check = SparkExprs.fn(FunctionSet.SPARK_DECIMAL_CHECK,
                value, ctx.copyOf(sum), ctx.copyOf(sum), mode(shape));
        ctx.analyze(check);
        Preconditions.checkState(sumType.equals(check.getType()), "spark sum check type %s", check.getType());
        return check;
    }

    /** The Spark avg: the checked sum divided once by the count, at the Spark avg type. */
    private static Expr average(Expr checkedSum, Expr count, Shape shape, SparkFunctionRewriter.Context ctx) {
        Expr divisor = explicitCast(COUNT_DIVISOR_TYPE, count, ctx);
        FunctionCallExpr divide = SparkExprs.fn(FunctionSet.SPARK_DECIMAL_DIVIDE, checkedSum, divisor, mode(shape));
        ctx.analyze(divide);
        ScalarType expected = averageType((ScalarType) checkedSum.getType());
        Preconditions.checkState(expected.equals(divide.getType()), "spark avg type %s", divide.getType());
        return divide;
    }

    /**
     * The argument of the native sum and count (audit-b6-sum.md section 1.4). A DECIMAL {@code + - *} of at most 9
     * digits is {@code CAST(spark_decimal_check(...) AS DECIMAL32(p, s))} after the Spark rewrite: the narrowest
     * storage of the Spark type. The native plan computes the same arithmetic of DECIMAL32 operands in DECIMAL64
     * (8 bytes a row in its estimate), and the estimate of a sum column takes the row size of its argument, so the
     * 4 bytes of the DECIMAL32 made the CTE of q11 (year_total, sum(a - b)) look smaller and the cost picked the
     * inlined CTE with cbo_push_down_aggregate_mode = 1, twice the aggregates of the native plan. The CAST is
     * replaced by one to DECIMAL64 of the same precision and scale: the value is the same, and so is the type of the
     * native sum (DECIMAL128(38, s)) and the Spark type of the result (from the shape). Any other argument is kept.
     */
    static Expr aggregateArgument(Expr value, SparkFunctionRewriter.Context ctx) {
        if (value instanceof CastExpr && value.getChildren().size() == 1
                && value.getType().getPrimitiveType() == PrimitiveType.DECIMAL32
                && value.getChild(0) instanceof FunctionCallExpr
                && FunctionSet.SPARK_DECIMAL_CHECK.equalsIgnoreCase(
                        ((FunctionCallExpr) value.getChild(0)).getFunctionName())) {
            ScalarType type = (ScalarType) value.getType();
            return explicitCast(TypeFactory.createDecimalV3Type(PrimitiveType.DECIMAL64, type.getScalarPrecision(),
                    type.getScalarScale()), value.getChild(0), ctx);
        }
        return value;
    }

    private static IntLiteral mode(Shape shape) {
        return new IntLiteral(shape.mode, IntegerType.TINYINT);
    }

    // An implicit cast is not written into the SQL of a view or a materialized view (AST2StringVisitor); this one
    // carries the Spark type, so it is explicit. It has no TypeDef: the analysis reads its type field.
    private static Expr explicitCast(Type type, Expr expr, SparkFunctionRewriter.Context ctx) {
        CastExpr cast = new CastExpr(type, expr);
        cast.setImplicit(false);
        ctx.analyze(cast);
        return cast;
    }
}
