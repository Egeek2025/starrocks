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
import com.starrocks.connector.parser.spark.SparkEvalMode;
import com.starrocks.connector.parser.spark.SparkSemantics;
import com.starrocks.sql.ast.QualifiedName;
import com.starrocks.sql.ast.expression.ArithmeticExpr;
import com.starrocks.sql.ast.expression.BinaryPredicate;
import com.starrocks.sql.ast.expression.BinaryType;
import com.starrocks.sql.ast.expression.BoolLiteral;
import com.starrocks.sql.ast.expression.CaseExpr;
import com.starrocks.sql.ast.expression.CaseWhenClause;
import com.starrocks.sql.ast.expression.CastExpr;
import com.starrocks.sql.ast.expression.CompoundPredicate;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.FunctionParams;
import com.starrocks.sql.ast.expression.IntLiteral;
import com.starrocks.sql.ast.expression.IsNullPredicate;
import com.starrocks.sql.ast.expression.LambdaArgument;
import com.starrocks.sql.ast.expression.LambdaFunctionExpr;
import com.starrocks.sql.ast.expression.NullLiteral;
import com.starrocks.sql.ast.expression.SlotRef;
import com.starrocks.sql.ast.expression.StringLiteral;
import com.starrocks.sql.parser.NodePosition;
import com.starrocks.type.DateType;
import com.starrocks.type.IntegerType;
import com.starrocks.type.Type;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * Small builders for the expression templates of the Spark function adapter.
 *
 * <p>An argument that a template uses more than once must be passed through {@link #copy(Expr)}: the translator
 * runs before the analyzer, and an unanalyzed copy is a fully independent tree.
 *
 * <p>{@link #fn} builds a call with StarRocks semantics, {@link #sparkFn} a call that still has the semantics of
 * the Spark function of that name and is marked for the analyzer rewrite, see {@link SparkFunctionRewriter}.
 */
public final class SparkExprs {
    private SparkExprs() {
    }

    /** A call to a StarRocks function; it is not touched by the Spark rewrite of the analyzer. */
    public static FunctionCallExpr fn(String name, Expr... args) {
        return new FunctionCallExpr(name, Lists.newArrayList(args));
    }

    /**
     * Marks a node a parse time rewrite builds inside the node it returns: {@code SparkAstBuilder#visit} stamps only
     * that returned node, so every inner node takes the statement snapshot where it is built. The analysis time
     * rewrites read the snapshot through {@code SparkSemantics.of(Expr)}.
     */
    public static <T extends Expr> T sparkSnapshot(T expr) {
        expr.setDialectContext(SparkSemantics.current());
        return expr;
    }

    public static FunctionCallExpr fn(String name, List<Expr> args) {
        return new FunctionCallExpr(name, Lists.newArrayList(args));
    }

    /** A call that keeps the Spark meaning of its name until the analyzer has seen the argument types. */
    public static FunctionCallExpr sparkFn(String name, List<Expr> args, NodePosition pos) {
        FunctionCallExpr call = new FunctionCallExpr(name, Lists.newArrayList(args), pos);
        call.setSparkSemantics(SparkSemantics.current());
        return call;
    }

    public static FunctionCallExpr sparkFn(String name, FunctionParams params, NodePosition pos) {
        FunctionCallExpr call = new FunctionCallExpr(name, params, pos);
        call.setSparkSemantics(SparkSemantics.current());
        return call;
    }

    /** The marker that raises "function not supported" when the analyzer reaches it. */
    public static FunctionCallExpr unsupported(String function, String reason, NodePosition pos) {
        FunctionCallExpr call = new FunctionCallExpr(SparkFunctionRewriter.UNSUPPORTED_MARKER,
                Lists.newArrayList(new StringLiteral(function), new StringLiteral(reason)), pos);
        call.setSparkSemantics(SparkSemantics.current());
        return call;
    }

    public static Expr copy(Expr e) {
        return e.clone();
    }

    public static IntLiteral lit(long value) {
        return new IntLiteral(value);
    }

    /**
     * The eval_mode constant of the batch3 error-variant functions: TRY when the statement wrote a try_xxx form,
     * otherwise the ANSI mode of the statement. The value is the TINYINT last argument the functions register.
     */
    public static IntLiteral evalMode(SparkSemantics semantics, boolean tryForm) {
        SparkEvalMode mode = tryForm ? SparkEvalMode.TRY
                : (semantics != null && semantics.ansi() ? SparkEvalMode.ANSI : SparkEvalMode.LEGACY);
        return new IntLiteral(mode.code(), IntegerType.TINYINT);
    }

    public static StringLiteral str(String value) {
        return new StringLiteral(value);
    }

    public static BoolLiteral bool(boolean value) {
        return new BoolLiteral(value);
    }

    public static NullLiteral nul() {
        return new NullLiteral();
    }

    /**
     * A conversion the Spark dialect writes into the expression. It is explicit (without a TypeDef, like the Spark
     * coercion of {@code SparkTypeCoercion.castTo}): the view and materialized view SQL leaves an implicit cast out
     * (AST2StringVisitor.visitCastExpr), so a stored definition analyzed again lost the Spark type the cast carries,
     * for example the BIGINT of {@code ceil(i)}, the DATE of {@code date_add(d, 1)} or the DECIMAL operands of
     * {@code v % 3} (batch 8, R1, audit-b8-closure.md section 1). The value does not change: an explicit cast without
     * a TypeDef is the same native conversion.
     */
    public static CastExpr cast(Type type, Expr e) {
        CastExpr cast = new CastExpr(type, e);
        cast.setImplicit(false);   // batch 8, R1: stored in a view definition
        return cast;
    }

    public static IsNullPredicate isNull(Expr e) {
        return new IsNullPredicate(e, false);
    }

    public static IsNullPredicate isNotNull(Expr e) {
        return new IsNullPredicate(e, true);
    }

    public static BinaryPredicate cmp(BinaryType op, Expr a, Expr b) {
        return new BinaryPredicate(op, a, b);
    }

    public static CompoundPredicate and(Expr a, Expr b) {
        return new CompoundPredicate(CompoundPredicate.Operator.AND, a, b);
    }

    public static CompoundPredicate or(Expr a, Expr b) {
        return new CompoundPredicate(CompoundPredicate.Operator.OR, a, b);
    }

    public static CompoundPredicate not(Expr a) {
        return new CompoundPredicate(CompoundPredicate.Operator.NOT, a, null);
    }

    public static ArithmeticExpr arith(ArithmeticExpr.Operator op, Expr a, Expr b) {
        return new ArithmeticExpr(op, a, b);
    }

    public static FunctionCallExpr iff(Expr cond, Expr thenExpr, Expr elseExpr) {
        return fn("if", cond, thenExpr, elseExpr);
    }

    public static CaseExpr caseWhen(Expr when, Expr then, Expr otherwise) {
        return new CaseExpr(null, Lists.newArrayList(new CaseWhenClause(when, then)), otherwise);
    }

    /** A lambda {@code v -> body(v)}; the argument name cannot clash with a column of the query. */
    public static LambdaFunctionExpr lambda(String argName, UnaryOperator<Expr> body) {
        Expr arg = new SlotRef(QualifiedName.of(List.of(argName)));
        List<Expr> parts = new ArrayList<>();
        parts.add(body.apply(arg));
        parts.add(new LambdaArgument(argName));
        return new LambdaFunctionExpr(parts);
    }

    public static List<Expr> list(Expr... exprs) {
        return new ArrayList<>(Arrays.asList(exprs));
    }

    /**
     * The value of an integer constant, including the negative constants the Spark parser writes as
     * {@code -1 * k}. Null for anything else.
     */
    public static Long constInt(Expr e) {
        if (e instanceof IntLiteral) {
            return ((IntLiteral) e).getLongValue();
        }
        if (e instanceof ArithmeticExpr && ((ArithmeticExpr) e).getOp() == ArithmeticExpr.Operator.MULTIPLY
                && e.getChildren().size() == 2) {
            Long left = constInt(e.getChild(0));
            Long right = constInt(e.getChild(1));
            if (left != null && right != null) {
                return left * right;
            }
        }
        return null;
    }

    /** The value of a string literal, null for anything else. */
    public static String constStr(Expr e) {
        return e instanceof StringLiteral ? ((StringLiteral) e).getStringValue() : null;
    }

    // the microseconds of the units of timestampdiff that Spark counts on the instants (DateTimeUtils.timestampDiff)
    private static final Map<String, Long> DIFF_UNIT_MICROS = Map.of("microsecond", 1L,
            "millisecond", 1000L, "second", 1000000L, "minute", 60000000L, "hour", 3600000000L,
            "day", 86400000000L, "week", 604800000000L);

    /**
     * Batch 31 P31-46 (R2 P2-04): Spark's {@code timestampdiff(unit, start, end)} (also {@code datediff}/
     * {@code date_diff} with a unit, and {@code timediff} of Spark 4.2). From MICROSECOND to WEEK it is the difference
     * of the instants in that unit, truncated toward zero ({@code timestampdiff(HOUR, '... 12:30', '... 11:00')} is
     * -1; measured on 3.5.2): the microseconds of the session time zone, spark_timestamp_to_micros, so a day across a
     * daylight saving change is 23 or 25 hours as in Spark. MONTH, QUARTER and YEAR count whole months of the local
     * date times (ChronoUnit.between), which is StarRocks' months_diff (measured: 18, -18, 0, 1, -2 for the month
     * pairs of audit-b31-fix6.md), divided by 3 or 12 toward zero. A DATE or a string is converted to a TIMESTAMP.
     *
     * @return the difference, or null for a unit Spark does not accept here (DAYOFYEAR)
     */
    public static Expr timestampDiff(String unit, Expr start, Expr end) {
        String key = unit.toLowerCase(Locale.ROOT);
        Long micros = DIFF_UNIT_MICROS.get(key);
        if (micros != null) {
            Expr difference = arith(ArithmeticExpr.Operator.SUBTRACT,
                    fn(FunctionSet.SPARK_TIMESTAMP_TO_MICROS, timestamp(end)),
                    fn(FunctionSet.SPARK_TIMESTAMP_TO_MICROS, timestamp(start)));
            return arith(ArithmeticExpr.Operator.INT_DIVIDE, difference, new IntLiteral(micros, IntegerType.BIGINT));
        }
        Expr months = fn("months_diff", timestamp(end), timestamp(start));
        switch (key) {
            case "month":
                return months;
            case "quarter":
                return arith(ArithmeticExpr.Operator.INT_DIVIDE, months, new IntLiteral(3, IntegerType.BIGINT));
            case "year":
                return arith(ArithmeticExpr.Operator.INT_DIVIDE, months, new IntLiteral(12, IntegerType.BIGINT));
            default:
                return null;
        }
    }

    private static Expr timestamp(Expr value) {
        return cast(DateType.DATETIME, value);
    }
}
