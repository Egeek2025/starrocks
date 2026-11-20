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

import com.starrocks.catalog.FunctionSet;
import com.starrocks.connector.parser.spark.SparkRaisingFunctions;
import com.starrocks.sql.ast.expression.ArithmeticExpr;
import com.starrocks.sql.optimizer.operator.scalar.CallOperator;
import com.starrocks.sql.optimizer.operator.scalar.CastOperator;
import com.starrocks.sql.optimizer.operator.scalar.ConstantOperator;
import com.starrocks.sql.optimizer.operator.scalar.ScalarOperator;
import com.starrocks.type.ScalarType;
import com.starrocks.type.Type;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;

/**
 * Phase 2 batch 9, 9a (L5, batch9-l2-l5.md section 1): the native aggregate push down
 * ({@code PushDownAggregateCollector}) moves the arguments of a white listed aggregate (max, min, sum, the HLL,
 * bitmap and percentile unions) below a join, where the pushed down projection evaluates them for the rows the
 * join removes. Spark evaluates them after the join only. With ANSI on, {@code max(cast(s as int))} raised
 * {@code [CAST_INVALID_INPUT]} for a row the join filters out (hpdev g1fix, cbo_push_down_aggregate_mode = 1), where
 * Spark 4.2 returns the maximum of the surviving rows (research-l2-l5/README.md section 2).
 *
 * <p>{@link #blocks} is the decision of the one line hook in {@code PushDownAggregateCollector.canPushDown}
 * ({@code SparkDialectHooks.blocksAggregatePushDown}). At that point the context holds what would be pushed: the
 * aggregate calls with the projections between the aggregate and the push down target inlined (the collector's
 * {@code visitLogicalProject} rewrites {@code context.aggregations} with the project map; for a CASE/IF argument
 * it keeps the branches and replaces the conditions by {@code false}, the branches being what the rewriter pushes
 * down as new aggregates while the conditions stay above the join), and the grouping keys with the same projections
 * inlined. A push down is refused when one of them has a node that can raise
 * ({@link SparkRaisingFunctions#raisesByItself(ScalarOperator)}: an eval_mode function with the ANSI mode, a
 * function that raises in every mode, a raising array access).
 *
 * <p>The two DECIMAL arithmetic shapes that the batch 6 guard of the native DECIMAL sum/avg proves never to raise
 * ({@link SparkNativeDecimalAggregates#provablyCannotRaise}, audit-b6-sum.md P7) are exempt here as well, at the
 * operator level ({@link #provablyCannotRaise}); their operands are still checked. Without the exemption the native
 * sum of q4 and q11, which batch 6 kept native precisely so that it is pushed down, would no longer be pushed down
 * in ANSI mode. The batch 6 guard itself is unchanged.
 *
 * <p>The StarRocks dialect never produces a {@code spark_*} raising function, so the answer is always false for a
 * native statement and its plan is unchanged; the cost is one walk over the aggregate arguments and grouping keys
 * of each push down candidate, at plan time only. There is no session gate: a Spark ANSI view queried from another
 * session keeps the guard, as the other operator level hooks do (review R6).
 */
public final class SparkAggregatePushDownGuard {

    private SparkAggregatePushDownGuard() {
    }

    /**
     * Whether the push down of these aggregates, grouped by these keys, has to be refused because an argument or a
     * key would be evaluated below the join and can raise.
     */
    public static boolean blocks(Collection<? extends ScalarOperator> aggregations,
                                 Collection<? extends ScalarOperator> groupBys) {
        for (ScalarOperator aggregation : aggregations) {
            if (mayRaise(aggregation)) {
                return true;
            }
        }
        for (ScalarOperator key : groupBys) {
            if (mayRaise(key)) {
                return true;
            }
        }
        return false;
    }

    /** Whether a node of the operator tree can raise, the exempt DECIMAL arithmetic nodes left out. */
    static boolean mayRaise(ScalarOperator operator) {
        if (operator == null) {
            return false;
        }
        boolean exempt = operator instanceof CallOperator && provablyCannotRaise((CallOperator) operator);
        if (!exempt && SparkRaisingFunctions.raisesByItself(operator)) {
            return true;
        }
        for (ScalarOperator child : operator.getChildren()) {
            if (mayRaise(child)) {
                return true;
            }
        }
        return false;
    }

    /**
     * The operator level form of {@link SparkNativeDecimalAggregates#provablyCannotRaise}: {@code
     * spark_decimal_check(<native + - *>, left, right, mode)} whose result type is the exact Spark type, and {@code
     * spark_decimal_divide(left, <non zero constant>, mode)} whose result type is the exact type as well. The proofs are
     * audit-b6-sum.md section 1.3; the lowered call carries the same types as the analyzed one.
     */
    static boolean provablyCannotRaise(CallOperator call) {
        String name = call.getFnName();
        List<ScalarOperator> args = call.getArguments();
        if (FunctionSet.SPARK_DECIMAL_CHECK.equalsIgnoreCase(name) && args.size() == 4) {
            ScalarOperator value = unwrapCasts(args.get(0));
            if (!(value instanceof CallOperator)) {
                return false;
            }
            ArithmeticExpr.Operator op = exactOperator(((CallOperator) value).getFnName());
            return op != null && isExactType(call.getType(), op, args.get(1).getType(), args.get(2).getType());
        }
        if (FunctionSet.SPARK_DECIMAL_DIVIDE.equalsIgnoreCase(name) && args.size() == 3) {
            return isNonZeroConstant(args.get(1))
                    && isExactType(call.getType(), ArithmeticExpr.Operator.DIVIDE, args.get(0).getType(),
                    args.get(1).getType());
        }
        return false;
    }

    /** The native + - * the first shape of the DECIMAL rewrite lowers to, by function name. */
    private static ArithmeticExpr.Operator exactOperator(String fnName) {
        if (fnName == null) {
            return null;
        }
        switch (fnName.toLowerCase(Locale.ROOT)) {
            case FunctionSet.ADD:
                return ArithmeticExpr.Operator.ADD;
            case FunctionSet.SUBTRACT:
                return ArithmeticExpr.Operator.SUBTRACT;
            case FunctionSet.MULTIPLY:
                return ArithmeticExpr.Operator.MULTIPLY;
            default:
                return null;
        }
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
     * A divisor that is a non zero numeric constant, possibly under casts, whose value every cast keeps exactly: each
     * cast target, and the type of the outermost node, is a DECIMAL that holds the value.
     */
    private static boolean isNonZeroConstant(ScalarOperator divisor) {
        List<Type> targets = new ArrayList<>();
        ScalarOperator operator = divisor;
        while (operator instanceof CastOperator && operator.getChildren().size() == 1) {
            targets.add(operator.getType());
            operator = operator.getChild(0);
        }
        if (!(operator instanceof ConstantOperator) || ((ConstantOperator) operator).isNull()) {
            return false;
        }
        BigDecimal value = decimalValue(((ConstantOperator) operator).getValue());
        if (value == null || value.signum() == 0) {
            return false;
        }
        targets.add(divisor.getType());
        BigDecimal stripped = value.stripTrailingZeros();
        int scale = Math.max(stripped.scale(), 0);
        int integerDigits = stripped.precision() - stripped.scale();
        for (Type target : targets) {
            if (target == null || !target.isDecimalV3()) {
                return false;
            }
            ScalarType decimal = (ScalarType) target;
            if (scale > decimal.getScalarScale()
                    || integerDigits > decimal.getScalarPrecision() - decimal.getScalarScale()) {
                return false;
            }
        }
        return true;
    }

    /** The exact value of an integer or DECIMAL constant, null for any other value (a DOUBLE is not exact). */
    private static BigDecimal decimalValue(Object value) {
        if (value instanceof BigDecimal) {
            return (BigDecimal) value;
        }
        if (value instanceof BigInteger) {
            return new BigDecimal((BigInteger) value);
        }
        if (value instanceof Long || value instanceof Integer || value instanceof Short || value instanceof Byte) {
            return BigDecimal.valueOf(((Number) value).longValue());
        }
        return null;
    }

    private static ScalarOperator unwrapCasts(ScalarOperator operator) {
        while (operator instanceof CastOperator && operator.getChildren().size() == 1) {
            operator = operator.getChild(0);
        }
        return operator;
    }
}
