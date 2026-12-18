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

import com.starrocks.qe.SessionVariable;
import com.starrocks.sql.ast.expression.CastExpr;
import com.starrocks.sql.ast.expression.CollectionElementExpr;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.IntLiteral;
import com.starrocks.sql.ast.expression.NullLiteral;
import com.starrocks.sql.optimizer.operator.scalar.CallOperator;
import com.starrocks.sql.optimizer.operator.scalar.CollectionElementOperator;
import com.starrocks.sql.optimizer.operator.scalar.ConstantOperator;
import com.starrocks.sql.optimizer.operator.scalar.ScalarOperator;
import com.starrocks.type.ScalarType;
import com.starrocks.type.Type;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The front-end copy of the Spark dialect functions that can raise an error (phase 2 batch 4, T4).
 *
 * <p>The lists mirror {@code kSparkEvalModeRaisingFunctions} / {@code kSparkAlwaysRaisingFunctions} in
 * {@code be/src/exprs/spark_errors.h}. The copies are pinned by the unit test
 * {@code SparkAnsiLazyEvaluationTest#testFeRaisingFunctionListMatchesBackend}; adding a function on one side
 * without the other fails that test.
 *
 * <p>{@link #skipConditionalReuse(SessionVariable)} makes {@code ScalarOperatorsReuse} keep a conditionally
 * evaluated expression in place, so a raising expression stays inside its CASE/IF/COALESCE/AND/OR branch (T4
 * {@code batch4-T4.md} section 3.4). {@link #containsRaisingFunction(Expr)} decides which conjuncts the plan
 * pass {@code plan.SparkConjunctGrouping} keeps with their guards (batch 5a, solution A);
 * {@link #containsRaisingFunction(ScalarOperator)} is the same list at the lowered operator level.
 */
public final class SparkRaisingFunctions {
    private static final String SPLIT_PART = "spark_split_part";
    private static final String DECIMAL_ROUND = "spark_decimal_round";

    /**
     * Functions whose last argument is the constant {@code eval_mode}; they raise only when the mode is ANSI. The
     * names are lowercase, the form the lowered {@code ScalarOperator} carries.
     */
    public static final Set<String> EVAL_MODE_FUNCTIONS = Set.of(
            "spark_add",
            "spark_subtract",
            "spark_multiply",
            "spark_negate",
            "spark_abs",
            "spark_divide",
            "spark_int_divide",
            "spark_remainder",
            "spark_pmod",
            "spark_decimal_check",
            "spark_decimal_div_check",
            "spark_decimal_add",
            "spark_decimal_subtract",
            "spark_decimal_multiply",
            "spark_decimal_divide",
            "spark_string_to_double",
            "spark_string_to_float",
            "spark_string_to_decimal",
            "spark_string_to_date",
            "spark_string_to_timestamp",
            "spark_string_to_boolean",
            "spark_cast_integral",
            "spark_cast_decimal",
            "spark_sum",
            "spark_avg",
            "spark_to_date",
            "spark_to_timestamp",
            "spark_unix_timestamp",
            "spark_make_date",
            "spark_parse_url",
            "spark_conv",
            "spark_round");

    /**
     * Functions without an {@code eval_mode} argument that fail the statement on the values Spark considers
     * invalid. {@code spark_string_to_int_ansi} and its wider siblings are the ANSI casts; the legacy
     * {@code spark_string_to_int} / {@code spark_string_to_bigint} forms return NULL and are not listed.
     *
     * <p>{@code spark_split_part} raises INVALID_INDEX_OF_ZERO for a part number of 0 in every mode, as Spark 3.5.2
     * and 4.2.0 do (audit-plan-fixes-c.md C5). A constant 0 is rejected when the statement is analyzed, so a call
     * whose part number is a constant cannot raise and is not counted ({@link #splitPartCannotRaise}).
     *
     * <p>{@code assert_true} and {@code raise_error} are deliberately not listed (phase2-later gap): the native
     * {@code assert_true} fails by throwing an exception the backend's eager-first conditional evaluation does not
     * treat as a row error, so listing it would change the default dialect without giving Spark's lazy semantics,
     * and {@code raise_error} is not a backend function.
     *
     * <p>{@code spark_decimal_round} (round/bround/ceil/floor of a DECIMAL, batch 9) raises when the rounded value
     * no longer fits 38 digits, in LEGACY and ANSI alike (Spark 3.5.2 DECIMAL_PRECISION_EXCEEDS_MAX_PRECISION,
     * 4.2.0 NUMERIC_VALUE_OUT_OF_RANGE). Only a result of precision 38 can overflow, so a call whose type is a
     * DECIMAL of precision below 38 is not counted ({@link #decimalRoundCannotRaise}); the backend makes the same
     * decision in {@code spark_hooks::compute_may_raise_error}.
     *
     * <p>The backend keeps the same two groups: {@code kSparkAlwaysRaisingFunctions} and
     * {@code kSparkEvalModeRaisingFunctions}. The parity test compares both groups separately.
     */
    public static final Set<String> ALWAYS_RAISING_FUNCTIONS = Set.of(
            DECIMAL_ROUND,
            "spark_string_to_int_ansi",
            "spark_string_to_bigint_ansi",
            "spark_string_to_tinyint_ansi",
            "spark_string_to_smallint_ansi",
            SPLIT_PART);

    /** The union: every function that can fail a Spark statement. */
    public static final Set<String> SPARK_RAISING_FUNCTIONS;

    static {
        Set<String> functions = new LinkedHashSet<>(EVAL_MODE_FUNCTIONS);
        functions.addAll(ALWAYS_RAISING_FUNCTIONS);
        SPARK_RAISING_FUNCTIONS = Set.copyOf(functions);
    }

    private SparkRaisingFunctions() {
    }

    /**
     * Whether a Spark array access of the given kind ({@code spark_array_access} of {@code TExprNode}) can raise.
     * The ANSI forms of {@code arr[i]}, {@code element_at} and {@code elt} raise an out of bounds error, and
     * {@code element_at} raises INVALID_INDEX_OF_ZERO in every mode ({@code try_element_at} included). It is the
     * front-end copy of {@code ArrayElementExpr::may_raise_error()} in
     * {@code be/src/exprs/array_element_expr.cpp}; an array access is not a function call, so it is not part of
     * the two name lists above.
     */
    public static boolean isRaisingArrayAccess(int sparkArrayAccess) {
        return sparkArrayAccess == CollectionElementExpr.SPARK_ARRAY_ACCESS_SUBSCRIPT_ANSI
                || sparkArrayAccess == CollectionElementExpr.SPARK_ARRAY_ACCESS_ELEMENT_AT_ANSI
                || sparkArrayAccess == CollectionElementExpr.SPARK_ARRAY_ACCESS_ELEMENT_AT_LEGACY
                || sparkArrayAccess == CollectionElementExpr.SPARK_ARRAY_ACCESS_ELT_ANSI;
    }

    /** Whether {@code functionName} may raise an error (case insensitive). */
    public static boolean isRaising(String functionName) {
        return functionName != null && SPARK_RAISING_FUNCTIONS.contains(functionName.toLowerCase(Locale.ROOT));
    }

    /**
     * Whether the optimizer must only hoist an expression with an unconditionally evaluated occurrence, so that a
     * raising expression stays in its conditional branch.
     *
     * <p>Only the Spark dialect with ANSI enabled has this rule: Spark evaluates CASE/IF/COALESCE/AND/OR lazily, so
     * a conditionally reachable {@code 1 / 0} must not be hoisted. Every other session keeps the previous reuse
     * behavior for the operators that cannot raise; an operator that raises by itself (a Spark ANSI view queried
     * from another session) is kept in its branch by {@code SparkDialectHooks.keepInConditionalBranch} whatever
     * the session (review R6).
     */
    public static boolean skipConditionalReuse(SessionVariable sessionVariable) {
        return sessionVariable != null
                && "spark".equalsIgnoreCase(sessionVariable.getSqlDialect())
                && SparkSemantics.of(sessionVariable).ansi();
    }

    /**
     * Whether the analyzed expression tree contains a call that can fail a Spark ANSI statement. The analyzer
     * side of {@link #containsRaisingFunction(ScalarOperator)}, with the same two groups: an
     * {@link #EVAL_MODE_FUNCTIONS} call raises only when its last argument, the constant {@code eval_mode}, is
     * ANSI ({@code 1}), and an {@link #ALWAYS_RAISING_FUNCTIONS} call always raises. A string conversion of a
     * string literal that is a value of the target type ({@code spark_string_to_bigint_ansi('1')}) is not counted:
     * it cannot fail, and counting it made every {@code IN ('1', '2', ...)} list take the lazy rewrite.
     */
    public static boolean containsRaisingFunction(Expr expression) {
        if (expression == null) {
            return false;
        }
        if (raisesByItself(expression)) {
            return true;
        }
        for (Expr child : expression.getChildren()) {
            if (containsRaisingFunction(child)) {
                return true;
            }
        }
        return false;
    }

    /**
     * The node level part of {@link #containsRaisingFunction(Expr)}: whether the analyzed node itself, not counting its
     * children, can fail a Spark statement. Split out unchanged for the push down guard of the native DECIMAL
     * sum/avg (SparkNativeDecimalAggregates), which exempts a few nodes it can prove never raise and asks this for
     * every other node.
     */
    public static boolean raisesByItself(Expr expression) {
        if (expression instanceof FunctionCallExpr) {
            FunctionCallExpr call = (FunctionCallExpr) expression;
            String functionName = call.getFunctionName();
            String name = functionName == null ? null : functionName.toLowerCase(Locale.ROOT);
            // a string conversion of a valid constant cannot raise: the optimizer folds it into a literal
            // (SparkConstantFolding), or the backend computes a value for it
            boolean harmless = name != null && (SparkConstantFolding.neverRaises(call)
                    || (SPLIT_PART.equals(name) && splitPartCannotRaise(call))
                    || (DECIMAL_ROUND.equals(name) && decimalRoundCannotRaise(call.getType())));
            if (name != null && !harmless && ALWAYS_RAISING_FUNCTIONS.contains(name)) {
                return true;
            }
            if (name != null && !harmless && EVAL_MODE_FUNCTIONS.contains(name)
                    && (isAnsiEvalMode(call) || isExceptionPolicy(name, call.getChildren()))) {
                return true;
            }
        }
        return expression instanceof CollectionElementExpr
                && isRaisingArrayAccess(((CollectionElementExpr) expression).getSparkArrayAccess());
    }

    /**
     * Whether the last argument of an analyzer-level call is the constant ANSI {@code eval_mode}. The argument may
     * still be wrapped in a cast (the call is analyzed before the cast around it), so the wrappers are unwrapped.
     */
    private static boolean isAnsiEvalMode(FunctionCallExpr call) {
        List<Expr> arguments = call.getChildren();
        if (arguments.isEmpty()) {
            return false;
        }
        Expr last = arguments.get(arguments.size() - 1);
        while (last instanceof CastExpr && last.getChildren().size() == 1) {
            last = last.getChild(0);
        }
        if (!(last instanceof IntLiteral)) {
            return false;
        }
        return ((IntLiteral) last).getLongValue() == SparkEvalMode.ANSI.code();
    }

    /**
     * Whether the lowered operator tree contains a call that can fail a Spark ANSI statement.
     *
     * <p>An {@link #EVAL_MODE_FUNCTIONS} call only raises when its last argument, the constant {@code eval_mode},
     * is ANSI ({@code 1}); an {@link #ALWAYS_RAISING_FUNCTIONS} call always raises. The check walks the whole
     * subtree, so a raising call nested under a comparison or a cast is still found.
     */
    public static boolean containsRaisingFunction(ScalarOperator operator) {
        if (operator == null) {
            return false;
        }
        if (raisesByItself(operator)) {
            return true;
        }
        for (ScalarOperator child : operator.getChildren()) {
            if (containsRaisingFunction(child)) {
                return true;
            }
        }
        return false;
    }

    /**
     * The node level part of {@link #containsRaisingFunction(ScalarOperator)}: whether the lowered operator itself,
     * not counting its children, can fail a Spark statement. Split out unchanged for the aggregate push down guard
     * ({@code function.SparkAggregatePushDownGuard}, batch 9 L5), which exempts the nodes it can prove never raise
     * and asks this for every other node, as the batch 6 guard of the native DECIMAL sum/avg does on the analyzed
     * expression ({@link #raisesByItself(Expr)}).
     */
    public static boolean raisesByItself(ScalarOperator operator) {
        if (operator instanceof CallOperator) {
            CallOperator call = (CallOperator) operator;
            String name = call.getFnName() == null ? null : call.getFnName().toLowerCase(Locale.ROOT);
            boolean harmless = (SPLIT_PART.equals(name) && splitPartCannotRaise(call))
                    || (DECIMAL_ROUND.equals(name) && decimalRoundCannotRaise(call.getType()));
            if (name != null && !harmless && (ALWAYS_RAISING_FUNCTIONS.contains(name)
                    || (EVAL_MODE_FUNCTIONS.contains(name)
                    && (isAnsiEvalMode(call) || isExceptionPolicy(name, call.getArguments()))))) {
                return true;
            }
        }
        return operator instanceof CollectionElementOperator
                && isRaisingArrayAccess(((CollectionElementOperator) operator).getSparkArrayAccess());
    }

    /**
     * Whether a spark_decimal_round of this result type cannot overflow: only a result of precision 38 can lose
     * digits (batch 9, Q3). An unresolved or non DECIMAL type counts as raising.
     */
    static boolean decimalRoundCannotRaise(Type type) {
        return type != null && type.isDecimalV3() && ((ScalarType) type).getScalarPrecision() < 38;
    }

    /**
     * Whether an analyzer-level spark_split_part has a part number that is a non zero integer literal or NULL
     * (possibly wrapped in a cast): such a call never raises. The literal 0 is rejected by the analysis already.
     */
    static boolean splitPartCannotRaise(FunctionCallExpr call) {
        List<Expr> arguments = call.getChildren();
        if (arguments.size() != 3) {
            return false;
        }
        Expr part = arguments.get(2);
        while (part instanceof CastExpr && part.getChildren().size() == 1) {
            part = part.getChild(0);
        }
        return part instanceof NullLiteral
                || (part instanceof IntLiteral && ((IntLiteral) part).getLongValue() != 0);
    }

    /**
     * The lowered side of {@link #splitPartCannotRaise(FunctionCallExpr)}: the part number is a NULL or a non zero
     * INT constant. The backend makes the same decision in {@code spark_hooks::compute_may_raise_error}.
     */
    static boolean splitPartCannotRaise(CallOperator call) {
        List<ScalarOperator> arguments = call.getArguments();
        if (arguments.size() != 3 || !(arguments.get(2) instanceof ConstantOperator)) {
            return false;
        }
        ConstantOperator part = (ConstantOperator) arguments.get(2);
        return part.isNull() || (part.getType().isInt() && part.getInt() != 0);
    }

    private static boolean isAnsiEvalMode(CallOperator call) {
        List<ScalarOperator> arguments = call.getArguments();
        if (arguments.isEmpty()) {
            return false;
        }
        ScalarOperator last = arguments.get(arguments.size() - 1);
        if (!(last instanceof ConstantOperator)) {
            return false;
        }
        ConstantOperator mode = (ConstantOperator) last;
        return !mode.isNull() && mode.getType().isTinyint() && mode.getValue() instanceof Number
                && ((Number) mode.getValue()).intValue() == SparkEvalMode.ANSI.code();
    }

    private static final Set<String> PATTERN_PARSING_FUNCTIONS =
            Set.of("spark_to_date", "spark_to_timestamp", "spark_unix_timestamp");

    /**
     * Batch 29: spark_to_date/spark_to_timestamp/spark_unix_timestamp(value, pattern, policy, eval_mode) raise
     * INCONSISTENT_BEHAVIOR_CROSS_VERSION in every eval_mode when the constant policy is EXCEPTION
     * ({@code SparkDateTimeFunctions#patternPolicy}: 2, or 6 in Spark 4.2). The
     * backend makes the same decision in {@code spark_hooks::compute_may_raise_error}. The arguments are the analyzed
     * children or the lowered arguments; a literal may still be wrapped in a cast.
     */
    static boolean isExceptionPolicy(String name, List<?> arguments) {
        if (!PATTERN_PARSING_FUNCTIONS.contains(name) || arguments.size() != 4) {
            return false;
        }
        Object policy = arguments.get(2);
        while (policy instanceof CastExpr && ((CastExpr) policy).getChildren().size() == 1) {
            policy = ((CastExpr) policy).getChild(0);
        }
        long value;
        if (policy instanceof IntLiteral) {
            value = ((IntLiteral) policy).getLongValue();
        } else if (policy instanceof ConstantOperator && !((ConstantOperator) policy).isNull()
                && ((ConstantOperator) policy).getValue() instanceof Number) {
            value = ((Number) ((ConstantOperator) policy).getValue()).longValue();
        } else {
            return false;
        }
        return (value & 3) == 2;
    }
}
