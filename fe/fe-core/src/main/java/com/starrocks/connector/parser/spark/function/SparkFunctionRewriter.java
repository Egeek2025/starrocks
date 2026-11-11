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
import com.starrocks.qe.ConnectContext;
import com.starrocks.sql.analyzer.SemanticException;
import com.starrocks.sql.ast.expression.ArithmeticExpr;
import com.starrocks.sql.ast.expression.ArrayExpr;
import com.starrocks.sql.ast.expression.BinaryType;
import com.starrocks.sql.ast.expression.CastExpr;
import com.starrocks.sql.ast.expression.CollectionElementExpr;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.IntLiteral;
import com.starrocks.sql.ast.expression.StringLiteral;
import com.starrocks.type.ArrayType;
import com.starrocks.type.FloatType;
import com.starrocks.type.IntegerType;
import com.starrocks.type.ScalarType;
import com.starrocks.type.Type;
import com.starrocks.type.TypeFactory;
import com.starrocks.type.VarcharType;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

import static com.starrocks.connector.parser.spark.function.SparkExprs.cast;
import static com.starrocks.connector.parser.spark.function.SparkExprs.cmp;
import static com.starrocks.connector.parser.spark.function.SparkExprs.constInt;
import static com.starrocks.connector.parser.spark.function.SparkExprs.fn;
import static com.starrocks.connector.parser.spark.function.SparkExprs.iff;
import static com.starrocks.connector.parser.spark.function.SparkExprs.lit;
import static com.starrocks.connector.parser.spark.function.SparkExprs.nul;

/**
 * The analysis time part of the Spark function adapter (L2b): rewrites that depend on the type of the arguments,
 * for the calls that the parse time adapter marked as Spark calls ({@link FunctionCallExpr#isSparkDialect()}).
 *
 * <p>The expression analyzer works bottom-up and rewrites in place, so a rewrite keeps the node: it renames the call
 * and replaces its arguments. A rewrite that needs a different root node, such as a CAST around the call, is done
 * at parse time instead, see {@link Spark2SRFunctionCallTransformer}.
 *
 * <p>The calls that cannot be supported at all are marked by the parse time adapter with
 * {@link #UNSUPPORTED_MARKER}; analyzing such a call raises the error here, where the statement is rejected before
 * anything can run with different semantics.
 */
public final class SparkFunctionRewriter {
    /** The name of the call that stands for an unsupported Spark function, see {@link SparkExprs#unsupported}. */
    public static final String UNSUPPORTED_MARKER = "spark_unsupported_function";

    /**
     * The parse time marker of a Spark {@code CAST(x AS STRING/VARCHAR/CHAR)}: it wraps the StarRocks cast,
     * {@code spark_cast_string_source(CAST(x AS STRING))}, because the source type is known at analysis time only.
     * See {@link #rewriteCastStringSource}.
     */
    public static final String CAST_STRING_SOURCE_MARKER = "spark_cast_string_source";

    /**
     * The digit generation of {@code spark_double_to_string} / {@code spark_float_to_string}: the backend renders
     * the value with the Java rules of Double.toString/Float.toString, and the digits come either from the
     * FloatingDecimal algorithm of Java 8 through 17 (JDK-4511638, not always the shortest) or from the shortest
     * round-trip algorithm of Java 19 and later. Spark 3.5.2 runs on Java 8/11/17 only, so the dialect writes
     * {@link #DIGIT_MODE_JDK17}. The mode is a constant argument written at analysis time, so a persisted view keeps
     * it whatever the session or the frontend JVM; Spark 4.2 on Java 21 will only change {@link #SPARK_DIGIT_MODE}.
     */
    public static final int DIGIT_MODE_JDK17 = 0;
    public static final int DIGIT_MODE_SHORTEST = 1;
    static final int SPARK_DIGIT_MODE = DIGIT_MODE_JDK17;

    /**
     * The names handled by the switch of {@link #rewriteInPlace}, kept in sync with it. A rewrite is conditional:
     * a name in this set is not rewritten for every argument type, so most of these calls are left as StarRocks
     * calls for the types where the two engines already agree.
     */
    private static final Set<String> REWRITTEN_NAMES = Collections.unmodifiableSet(new TreeSet<>(Arrays.asList(
            "size", "concat", "concat_ws", "length", "if", "nullif", "round", "pmod", "avg", "sum", "ceil",
            "ceiling", "floor", "percentile_approx", "first", "last", "first_value", "last_value", "sequence",
            "spark_months_between", "spark_cast_tinyint_source", "spark_cast_smallint_source",
            "spark_cast_int_source", "spark_cast_bigint_source", CAST_STRING_SOURCE_MARKER)));

    private SparkFunctionRewriter() {
    }

    /** The names with an analysis time rewrite, sorted. */
    public static Set<String> rewrittenNames() {
        return REWRITTEN_NAMES;
    }

    /** What the rewriter needs from the expression analyzer. */
    public interface Context {
        ConnectContext session();

        /** Analyzes one new node whose children are analyzed. */
        void analyze(Expr node);

        /** An independent copy of an analyzed expression, analyzed again: the expression is used a second time. */
        Expr copyOf(Expr analyzed);
    }

    /**
     * Rewrites the call in place if it needs it.
     *
     * @return true if the node was changed, and has to be analyzed again
     */
    public static boolean rewriteInPlace(FunctionCallExpr node, Context ctx) {
        String name = node.getFunctionName().toLowerCase(Locale.ROOT);
        List<Expr> args = node.getChildren();
        switch (name) {
            case UNSUPPORTED_MARKER:
                throw unsupported(node);
            case "size":
                return rewriteSize(node, args, ctx);
            case "concat":
                return rewriteConcat(node, args, ctx);
            case "concat_ws":
                return rewriteConcatWs(node, args, ctx);
            case "length":
                return rewriteLength(node, args);
            case "if":
                return checkIfCondition(node, args);
            case "nullif":
                return rewriteNullif(node, args, ctx);
            case "round":
                return rewriteRound(node, args);
            case "pmod":
                return rewritePmod(node, args, ctx);
            case "avg":
                return rewriteAvg(node, args);
            case "sum":
                return rewriteSum(node, args);
            case "percentile_approx":
                return rewritePercentileApprox(node, args, ctx);
            case "ceil":
            case "ceiling":
                return rewriteCeilFloor(node, args, "spark_ceil", ctx);
            case "floor":
                return rewriteCeilFloor(node, args, "spark_floor", ctx);
            case "first":
            case "last":
            case "first_value":
            case "last_value":
                return rewriteFirstLast(node, name);
            case "sequence":
                return rewriteSequence(node, args, ctx);
            case "spark_months_between":
                return checkMonthsBetweenRoundOff(args);
            case "spark_cast_tinyint_source":
                // the non ANSI parser returns an INT and the enclosing TINYINT cast narrows it to NULL when the
                // value is out of range; the ANSI variant has to check the TINYINT range itself and raise instead
                return rewriteCastSource(node, args, ctx, "spark_string_to_int", "spark_string_to_tinyint",
                        FunctionSet.SPARK_DECIMAL_TO_TINYINT);
            case "spark_cast_smallint_source":
                return rewriteCastSource(node, args, ctx, "spark_string_to_int", "spark_string_to_smallint",
                        FunctionSet.SPARK_DECIMAL_TO_SMALLINT);
            case "spark_cast_int_source":
                return rewriteCastSource(node, args, ctx, "spark_string_to_int", "spark_string_to_int",
                        FunctionSet.SPARK_DECIMAL_TO_INT);
            case "spark_cast_bigint_source":
                return rewriteCastSource(node, args, ctx, "spark_string_to_bigint", "spark_string_to_bigint",
                        FunctionSet.SPARK_DECIMAL_TO_BIGINT);
            case CAST_STRING_SOURCE_MARKER:
                return rewriteCastStringSource(node, args);
            default:
                return false;
        }
    }

    private static SemanticException unsupported(FunctionCallExpr node) {
        String function = ((StringLiteral) node.getChild(0)).getStringValue();
        String reason = ((StringLiteral) node.getChild(1)).getStringValue();
        return new SemanticException("Function %s is not supported in the Spark dialect: %s", function, reason);
    }

    // Spark's MonthsBetween input types are (TIMESTAMP, TIMESTAMP, BOOLEAN): a NULL is cast to BOOLEAN, an
    // integer or a string is an analysis error. StarRocks implicitly casts both to BOOLEAN, so the rule is
    // checked here, where the argument types are known. The call itself is not changed.
    private static boolean checkMonthsBetweenRoundOff(List<Expr> args) {
        if (args.size() != 3) {
            return false;
        }
        Type roundOff = args.get(2).getType();
        if (roundOff != null && !roundOff.isBoolean() && !roundOff.isNull()) {
            throw new SemanticException(
                    "Parameter 3 of function months_between requires the BOOLEAN type, however the argument has "
                            + "the type %s", roundOff.toSql());
        }
        return false;
    }

    /**
     * Rewrites the marker an unanalyzable {@code CAST(source AS TINYINT/SMALLINT/INT/BIGINT)} leaves at parse time
     * (see the Spark expression builder): the source type decides the target. A string source is parsed by Spark's
     * own integer parser in the backend: the lenient parser in non ANSI mode (whose INT result the enclosing cast
     * narrows, giving NULL out of range) and the strict ANSI variant when the session has ANSI mode on. A DECIMAL
     * source (DECIMAL32/64/128, the Spark DECIMALs) runs {@code fromDecimal} in non ANSI mode: Spark truncates the
     * value toward zero and keeps the low bits of the integer (Decimal.toLong, then toInt/toShort/toByte), so an
     * out of range value wraps (12345678901.9 AS INT is -539222987) where the StarRocks cast returns NULL. In ANSI
     * mode the DECIMAL source keeps the StarRocks cast, which returns NULL out of range (Spark raises
     * CAST_OVERFLOW there; not emulated). Any other source keeps the StarRocks cast semantics: the marker becomes
     * an identity {@code coalesce(source)}, so the enclosing CAST still applies, and a single argument means the
     * source is evaluated only once. The choice is made here, at analysis time, so a view keeps it.
     */
    private static boolean rewriteCastSource(FunctionCallExpr node, List<Expr> args, Context ctx, String lenient,
                                             String ansi, String fromDecimal) {
        if (args.size() != 1) {
            throw new SemanticException("Spark CAST source marker expects exactly one argument");
        }
        Type type = args.get(0).getType();
        boolean ansiEnabled = ctx.session().getSessionVariable().isSparkAnsiEnabled();
        if (type != null && type.isStringType()) {
            return replace(node, ansiEnabled ? ansi + "_ansi" : lenient, args);
        }
        if (type != null && type.isDecimalV3() && !type.isDecimal256() && !ansiEnabled) {
            // the backend function returns the target type itself, so the enclosing CAST is an identity
            return replace(node, fromDecimal, args);
        }
        return replace(node, FunctionSet.COALESCE, args);
    }

    /**
     * Rewrites the marker of a Spark CAST to a string type, {@code spark_cast_string_source(CAST(x AS STRING))}.
     * Spark renders a BOOLEAN as {@code true}/{@code false} and a DOUBLE/FLOAT with Java's Double.toString and
     * Float.toString ({@code 1.0}, {@code 1.0E7}, {@code 4.35E-5}); the StarRocks cast renders {@code 1}/{@code 0}
     * and the shortest decimal form without an exponent. For those sources the call becomes the Spark backend
     * function of the source (the StarRocks cast is dropped; a CHAR(n)/VARCHAR(n) target is a plain string in a
     * Spark CAST, so no length applies). Any other source keeps the StarRocks cast under an identity coalesce of
     * its string value: the argument of the coalesce is the cast, which has a string type for every source type
     * (a coalesce of a VARBINARY source itself does not resolve in StarRocks), and a single argument coalesce is
     * simplified away by the optimizer, so predicate pushdown and pruning see the plain cast.
     */
    private static boolean rewriteCastStringSource(FunctionCallExpr node, List<Expr> args) {
        if (args.size() != 1) {
            throw new SemanticException("Spark CAST source marker expects exactly one argument");
        }
        Expr cast = args.get(0);
        if (cast instanceof CastExpr) {
            Expr source = cast.getChild(0);
            String function = sparkToStringFunction(source.getType());
            if (function != null) {
                return replace(node, function, sparkToStringArgs(function, source));
            }
        }
        return replace(node, FunctionSet.COALESCE, args);
    }

    /** The backend function that renders a value of the type as Spark's string cast does, or null if they agree. */
    private static String sparkToStringFunction(Type type) {
        if (type == null) {
            return null;
        }
        if (type.isBoolean()) {
            return FunctionSet.SPARK_BOOL_TO_STRING;
        }
        if (type.isDouble()) {
            return FunctionSet.SPARK_DOUBLE_TO_STRING;
        }
        if (type.isFloat()) {
            return FunctionSet.SPARK_FLOAT_TO_STRING;
        }
        return null;
    }

    /** The arguments of a spark_*_to_string call: the DOUBLE/FLOAT functions take the constant digit mode. */
    private static List<Expr> sparkToStringArgs(String function, Expr source) {
        List<Expr> args = Lists.newArrayList(source);
        if (!FunctionSet.SPARK_BOOL_TO_STRING.equals(function)) {
            args.add(new IntLiteral(SPARK_DIGIT_MODE, IntegerType.TINYINT));
        }
        return args;
    }

    /**
     * A scalar argument in the string form of Spark's implicit string cast: a BOOLEAN, DOUBLE or FLOAT is wrapped
     * in the Spark backend function (a parameter level rewrite, the argument is used once); any other argument is
     * returned unchanged and keeps the StarRocks implicit cast.
     */
    private static Expr sparkString(Expr arg, Context ctx) {
        String function = sparkToStringFunction(arg.getType());
        if (function == null) {
            return arg;
        }
        FunctionCallExpr rendered = fn(function, sparkToStringArgs(function, arg));
        ctx.analyze(rendered);
        return rendered;
    }

    /** Replaces the name and the arguments of the call; the call stays the same node. */
    private static boolean replace(FunctionCallExpr node, String name, List<Expr> args) {
        // a null db keeps the name one part, so the analyzed expression renders as if(...) and not as ``.if(...)`:
        // the inline definition of a view is re-parsed as plain SQL when the view is created
        node.resetFnName(null, name);
        node.setFn(null);
        List<Expr> newArgs = new ArrayList<>(args);
        node.clearChildren();
        node.addChildren(newArgs);
        // the parameters share the list of children, as they do after clone()
        node.getParams().setExprs(node.getChildren());
        return true;
    }

    // trap 9: size(NULL) is -1 in Spark (spark.sql.legacy.sizeOfNull), NULL in StarRocks; size works on maps too
    private static boolean rewriteSize(FunctionCallExpr node, List<Expr> args, Context ctx) {
        if (args.size() != 1) {
            return false;
        }
        Type type = args.get(0).getType();
        boolean legacy = ctx.session() == null || ctx.session().getSessionVariable().isSparkLegacySizeOfNull();
        if (type.isNull()) {
            if (legacy) {
                return replace(node, "ifnull", Lists.newArrayList(args.get(0), lit(-1)));
            }
            throw new SemanticException("size() needs an array or a map, got NULL");
        }
        if (!type.isArrayType() && !type.isMapType()) {
            throw new SemanticException("size() needs an array or a map, got %s", type.toSql());
        }
        String length = type.isMapType() ? "map_size" : "array_length";
        if (!legacy) {
            return replace(node, length, Lists.newArrayList(args.get(0)));
        }
        FunctionCallExpr lengthCall = fn(length, args.get(0));
        ctx.analyze(lengthCall);
        return replace(node, "ifnull", Lists.newArrayList(lengthCall, lit(-1)));
    }

    // concatenation of arrays: concat for strings, array_concat for arrays. In the string form Spark casts a
    // BOOLEAN, DOUBLE or FLOAT argument to a string with its own rendering (concat('a', true) is 'atrue'), so such
    // an argument is wrapped in the Spark backend function; the call is renamed to itself, and the second visit
    // finds only string arguments and leaves it.
    private static boolean rewriteConcat(FunctionCallExpr node, List<Expr> args, Context ctx) {
        boolean anyArray = false;
        for (Expr arg : args) {
            if (arg.getType().isArrayType()) {
                anyArray = true;
            }
        }
        if (!anyArray) {
            List<Expr> rendered = new ArrayList<>(args.size());
            boolean changed = false;
            for (Expr arg : args) {
                Expr spark = sparkString(arg, ctx);
                changed |= spark != arg;
                rendered.add(spark);
            }
            return changed && replace(node, "concat", rendered);
        }
        for (Expr arg : args) {
            if (!arg.getType().isArrayType() && !arg.getType().isNull()) {
                throw new SemanticException("concat cannot mix an array with %s", arg.getType().toSql());
            }
        }
        return replace(node, "array_concat", args);
    }

    // concat_ws(sep, ...) joins every element of every array argument and every non-NULL scalar argument with
    // the separator, skipping NULL elements and contributing nothing for a NULL scalar, a NULL array, an empty
    // array or an array of NULLs only. Spark returns NULL only for a NULL separator: when no element is left the
    // result is the empty string, and a call with only the separator is the empty string too. The call becomes
    //     array_join(array_concat(coalesce(a1, []), [s1, s2], coalesce(a2, []), ...), sep)
    // array_join skips NULL elements, returns '' for an empty or all-NULL array and NULL for a NULL separator,
    // which is exactly that rule (measured on the 4.1 build 2026-11-11); an array argument is coalesced to an
    // empty array because array_concat is NULL as soon as one array is NULL, and consecutive scalar arguments
    // share one array constructor. Every argument and the separator appear once, so a non-deterministic argument
    // is evaluated once (N-S3 of the second 2026-11-11 review: the old if/coalesce/array_remove form evaluated an
    // array three times and the separator twice or more). A scalar goes through Spark's implicit string cast
    // (BOOLEAN, DOUBLE and FLOAT by the spark_*_to_string functions, N-I7/N-I8); a non-string array is cast to
    // ARRAY<VARCHAR> with the StarRocks element cast.
    private static boolean rewriteConcatWs(FunctionCallExpr node, List<Expr> args, Context ctx) {
        if (args.isEmpty()) {
            return false;
        }
        List<Expr> parts = new ArrayList<>();
        List<Expr> scalars = new ArrayList<>();
        for (int i = 1; i < args.size(); i++) {
            Expr arg = args.get(i);
            if (arg.getType().isArrayType()) {
                addScalarPart(parts, scalars, ctx);
                parts.add(concatWsArray(arg, ctx));
            } else {
                scalars.add(sparkString(arg, ctx));
            }
        }
        addScalarPart(parts, scalars, ctx);
        Expr elements;
        if (parts.isEmpty()) {
            elements = emptyStringArray(ctx);
        } else if (parts.size() == 1) {
            elements = parts.get(0);
        } else {
            FunctionCallExpr concatenated = fn("array_concat", parts);
            ctx.analyze(concatenated);
            elements = concatenated;
        }
        return replace(node, "array_join", Lists.newArrayList(elements, concatWsSeparator(args.get(0), ctx)));
    }

    /** Moves the pending scalar arguments of concat_ws into one ARRAY&lt;VARCHAR&gt; constructor. */
    private static void addScalarPart(List<Expr> parts, List<Expr> scalars, Context ctx) {
        if (scalars.isEmpty()) {
            return;
        }
        // the typed constructor casts every element to VARCHAR (ExpressionAnalyzer.visitArrayExpr)
        ArrayExpr array = new ArrayExpr(new ArrayType(VarcharType.VARCHAR), new ArrayList<>(scalars));
        ctx.analyze(array);
        parts.add(array);
        scalars.clear();
    }

    /** An array argument of concat_ws as a non-NULL ARRAY&lt;VARCHAR&gt;: a NULL array contributes nothing. */
    private static Expr concatWsArray(Expr arg, Context ctx) {
        Expr array = arg;
        Type itemType = ((ArrayType) arg.getType()).getItemType();
        if (!itemType.isStringType()) {
            // Spark casts ARRAY<INT> and the like to ARRAY<STRING> implicitly
            array = cast(new ArrayType(VarcharType.VARCHAR), arg);
            ctx.analyze(array);
        }
        FunctionCallExpr nonNull = fn(FunctionSet.COALESCE, array, emptyStringArray(ctx));
        ctx.analyze(nonNull);
        return nonNull;
    }

    /** The separator of concat_ws as a string: a BOOLEAN, DOUBLE or FLOAT renders as in Spark, NULL stays NULL. */
    private static Expr concatWsSeparator(Expr separator, Context ctx) {
        Expr rendered = sparkString(separator, ctx);
        if (rendered.getType().isStringType()) {
            return rendered;
        }
        Expr casted = cast(VarcharType.VARCHAR, rendered);
        ctx.analyze(casted);
        return casted;
    }

    private static Expr emptyStringArray(Context ctx) {
        ArrayExpr empty = new ArrayExpr(null, new ArrayList<>());
        ctx.analyze(empty);
        Expr casted = cast(new ArrayType(VarcharType.VARCHAR), empty);
        ctx.analyze(casted);
        return casted;
    }

    // Spark's pmod is the remainder with the dividend's sign eliminated: r = a % b, replaced by (r + b) % b
    // when r < 0; a NULL, b NULL or b = 0 is NULL. StarRocks' pmod follows the sign of b (MySQL semantics), so
    // the Spark dialect runs spark_pmod, which computes that rule per row. The call used to be rebuilt from the
    // MOD and ADD operators, which needs each argument four to six times: the analyzer has no let-binding, so a
    // non-deterministic argument (rand(), uuid()) gave the sign test and the returned value different draws and
    // the result left [0, b) (N-B1 of the second 2026-11-11 review). The rewrite now only casts each argument once
    // to its Spark operand type and renames the call. The numeric result type is the common operand type; the
    // DECIMAL result type (Pmod.resultDecimalType, the Remainder rule) is set by DecimalV3FunctionAnalyzer from
    // the two operand types, which keep their own precision and scale.
    // A string operand is converted to DOUBLE by Spark's numeric coercion, and any other argument type is a
    // DATATYPE_MISMATCH in Spark while the native function would silently accept it: LARGEINT and DECIMAL256
    // have no Spark type and keep the native function, see sparkPmodPlan.
    private static boolean rewritePmod(FunctionCallExpr node, List<Expr> args, Context ctx) {
        if (args.size() != 2) {
            return false;
        }
        for (Expr arg : args) {
            Type type = sparkPmodArgType(arg);
            if (type.isLargeint() || type.isDecimal256()) {
                return false;
            }
            if (!type.isNull() && !type.isStringType() && !isPmodType(type)) {
                throw new SemanticException("pmod requires numeric or string arguments in the Spark dialect, got %s",
                        type.toSql());
            }
        }
        PmodPlan plan = sparkPmodPlan(args.get(0), args.get(1));
        if (plan == null) {
            return false;
        }
        // each argument appears exactly once: a non-deterministic argument is drawn once per row
        Expr dividend = pmodOperand(args.get(0), plan.left, plan, ctx);
        Expr divisor = pmodOperand(args.get(1), plan.right, plan, ctx);
        return replace(node, FunctionSet.SPARK_PMOD, Lists.newArrayList(dividend, divisor));
    }

    /** The Spark operand types of a pmod call: the common numeric type, or the two promoted DECIMAL types. */
    private static final class PmodPlan {
        // null for the DECIMAL rewrite, whose result type DecimalV3FunctionAnalyzer derives from the operands
        private final Type resultType;
        // null for the integer and floating point rewrites, where both arguments are cast to the result type
        private final PmodDecimal left;
        private final PmodDecimal right;

        private PmodPlan(Type resultType, PmodDecimal left, PmodDecimal right) {
            this.resultType = resultType;
            this.left = left;
            this.right = right;
        }
    }

    /** A Spark DECIMAL type, used for the operands of the DECIMAL rewrite. */
    private static final class PmodDecimal {
        private final int precision;
        private final int scale;

        private PmodDecimal(int precision, int scale) {
            this.precision = precision;
            this.scale = scale;
        }
    }

    /**
     * The Spark plan of {@code pmod}, or null when the pair keeps the native function: LARGEINT has no Spark
     * type and two NULL arguments return NULL from the native call as well. A string operand is promoted to
     * DOUBLE by Spark's numeric string coercion (a string next to a DECIMAL also becomes a DOUBLE), a DECIMAL
     * argument is promoted with Spark's DecimalPrecision rules, and the result type of the numeric rewrite
     * follows Pmod's usual arithmetic result type.
     */
    private static PmodPlan sparkPmodPlan(Expr a, Expr b) {
        Type aType = sparkPmodArgType(a);
        Type bType = sparkPmodArgType(b);
        if (aType.isNull() && bType.isNull()) {
            return null;
        }
        Type left = aType.isNull() ? bType : aType;
        Type right = bType.isNull() ? aType : bType;
        if (left.isStringType() || right.isStringType()) {
            // PromotedType of a string and a numeric operand is DoubleType, see TypeCoercion
            return new PmodPlan(FloatType.DOUBLE, null, null);
        }
        if (!isPmodType(left) || !isPmodType(right)) {
            return null;
        }
        if (left.isFloatingPointType() || right.isFloatingPointType()) {
            // a fixed precision decimal turns into a DOUBLE next to FLOAT or DOUBLE (DecimalPrecision)
            boolean decimal = left.isDecimalV3() || right.isDecimalV3();
            return new PmodPlan(decimal || left.isDouble() || right.isDouble()
                    ? FloatType.DOUBLE : FloatType.FLOAT, null, null);
        }
        if (left.isDecimalV3() || right.isDecimalV3()) {
            PmodDecimal leftDecimal = aType.isNull() ? null : sparkDecimalOperand(a);
            PmodDecimal rightDecimal = bType.isNull() ? null : sparkDecimalOperand(b);
            if (leftDecimal == null) {
                // a NULL argument takes the type of the other argument
                leftDecimal = rightDecimal;
            }
            if (rightDecimal == null) {
                rightDecimal = leftDecimal;
            }
            if (leftDecimal == null || rightDecimal == null) {
                return null;
            }
            return new PmodPlan(null, leftDecimal, rightDecimal);
        }
        if (left.isBigint() || right.isBigint()) {
            return new PmodPlan(IntegerType.BIGINT, null, null);
        }
        if (left.isInt() || right.isInt()) {
            return new PmodPlan(IntegerType.INT, null, null);
        }
        if (left.isSmallint() || right.isSmallint()) {
            return new PmodPlan(IntegerType.SMALLINT, null, null);
        }
        return new PmodPlan(IntegerType.TINYINT, null, null);
    }

    /**
     * The DECIMAL type Spark gives an argument next to a DECIMAL argument (DecimalPrecision): a DECIMAL keeps
     * its type, an integer literal becomes the decimal with the digits of its value (literalPickMinimumPrecision,
     * the default) and an integral expression becomes the decimal of its type.
     */
    private static PmodDecimal sparkDecimalOperand(Expr arg) {
        Type type = arg.getType();
        if (type.isDecimalV3()) {
            ScalarType scalar = (ScalarType) type;
            return new PmodDecimal(scalar.getScalarPrecision(), scalar.getScalarScale());
        }
        if (arg instanceof IntLiteral) {
            BigInteger magnitude = BigInteger.valueOf(((IntLiteral) arg).getLongValue()).abs();
            return new PmodDecimal(magnitude.toString().length(), 0);
        }
        if (type.isTinyint()) {
            return new PmodDecimal(3, 0);
        }
        if (type.isSmallint()) {
            return new PmodDecimal(5, 0);
        }
        if (type.isInt()) {
            return new PmodDecimal(10, 0);
        }
        if (type.isBigint()) {
            return new PmodDecimal(20, 0);
        }
        return null;
    }

    private static boolean isPmodType(Type type) {
        return isPmodNumeric(type) || type.isDecimalV3();
    }

    /**
     * The argument itself at its Spark type, cast once when the type differs: the DECIMAL operand type for the
     * DECIMAL rewrite, the result type for the integer and floating point rewrites. The argument is not copied,
     * it is used once.
     */
    private static Expr pmodOperand(Expr arg, PmodDecimal decimal, PmodPlan plan, Context ctx) {
        Type type = decimal == null ? plan.resultType
                : TypeFactory.createDecimalV3NarrowestType(decimal.precision, decimal.scale);
        if (arg.getType().equals(type)) {
            return arg;
        }
        return pmodCast(type, arg, ctx);
    }

    /**
     * The Spark type of a pmod argument: a bare integer constant is an INT in Spark (a BIGINT when it does not
     * fit), while the StarRocks literal carries the narrowest type that fits its value. An explicit CAST keeps
     * its target type, so a non-constant expression keeps its analyzed type.
     */
    private static Type sparkPmodArgType(Expr arg) {
        Long value = constInt(arg);
        if (value == null) {
            return arg.getType();
        }
        boolean fitsInt = value >= Integer.MIN_VALUE && value <= Integer.MAX_VALUE;
        return fitsInt ? IntegerType.INT : IntegerType.BIGINT;
    }

    private static boolean isPmodNumeric(Type type) {
        return type.isIntegerType() || type.isFloatingPointType();
    }

    private static Expr pmodCast(Type type, Expr expr, Context ctx) {
        Expr casted = cast(type, expr);
        ctx.analyze(casted);
        return casted;
    }

    // trap 13: length counts characters in Spark, bytes in StarRocks (the bytes of a binary are the same in both)
    private static boolean rewriteLength(FunctionCallExpr node, List<Expr> args) {
        if (args.size() != 1 || args.get(0).getType().isBinaryType()) {
            return false;
        }
        return replace(node, "char_length", args);
    }

    // Spark requires the condition of if() to be BOOLEAN; StarRocks accepts any type and converts it, so an
    // integer or a string condition would silently select a branch. NULL is a valid condition in Spark.
    private static boolean checkIfCondition(FunctionCallExpr node, List<Expr> args) {
        if (args.size() != 3) {
            return false;
        }
        Type condition = args.get(0).getType();
        if (!condition.isBoolean() && !condition.isNull()) {
            throw new SemanticException("The condition of if() must be BOOLEAN in the Spark dialect, got %s",
                    condition.toSql());
        }
        return false;
    }

    // Spark unifies the type of nullif's arguments for the comparison only and keeps the type of the left
    // argument for the result: nullif('1', 1.0) compares as 1.0 = 1.0 and returns NULL, nullif('1', 2.0)
    // returns '1' with the type string. StarRocks converts the left argument to the common type instead.
    private static boolean rewriteNullif(FunctionCallExpr node, List<Expr> args, Context ctx) {
        if (args.size() != 2) {
            return false;
        }
        Expr left = args.get(0);
        Expr comparison = nullifComparison(left, args.get(1), ctx);
        // the left argument appears in the comparison and as the result, so the result is an independent copy
        Expr otherwise = ctx.copyOf(left);
        return replace(node, "if", Lists.newArrayList(comparison, nul(), otherwise));
    }

    /** The equality of nullif under the type unification of Spark; a string compared with a number is a DOUBLE. */
    private static Expr nullifComparison(Expr left, Expr right, Context ctx) {
        Type leftType = left.getType();
        Type rightType = right.getType();
        boolean stringAndNumber = !leftType.isNull() && !rightType.isNull()
                && leftType.isStringType() != rightType.isStringType()
                && (leftType.isNumericType() || rightType.isNumericType());
        if (stringAndNumber) {
            Expr leftDouble = cast(FloatType.DOUBLE, left);
            Expr rightDouble = cast(FloatType.DOUBLE, right);
            ctx.analyze(leftDouble);
            ctx.analyze(rightDouble);
            Expr comparison = cmp(BinaryType.EQ, leftDouble, rightDouble);
            ctx.analyze(comparison);
            return comparison;
        }
        Expr comparison = cmp(BinaryType.EQ, left, right);
        try {
            ctx.analyze(comparison);
        } catch (SemanticException e) {
            throw new SemanticException("nullif cannot compare %s with %s in the Spark dialect: "
                    + "no common comparison type", leftType.toSql(), rightType.toSql());
        }
        return comparison;
    }

    // trap 16: round(DOUBLE) is a DOUBLE in Spark, a BIGINT in StarRocks; the two argument form is a DOUBLE
    private static boolean rewriteRound(FunctionCallExpr node, List<Expr> args) {
        if (args.size() != 1 || !args.get(0).getType().isFloatingPointType()) {
            return false;
        }
        return replace(node, "round", Lists.newArrayList(args.get(0), lit(0)));
    }

    // avg(DECIMAL) is a separate Spark aggregate: it divides once at the Spark scale (p + 4, s + 4). The
    // StarRocks avg divides at its own scale and rounds there, so wrapping it in round + cast rounds twice and
    // can differ in the last digit. Integer and float avg are DOUBLE in both engines and keep the StarRocks name.
    private static boolean rewriteAvg(FunctionCallExpr node, List<Expr> args) {
        if (!isSparkDecimal(args)) {
            return false;
        }
        return replace(node, FunctionSet.SPARK_AVG, args);
    }

    // Spark's sum(DECIMAL(p, s)) is DECIMAL(min(p + 10, 38), s) and becomes NULL when the accumulated sum does
    // not fit that type; StarRocks' decimal sum keeps adding in DECIMAL128 and returns the wrapped value. The
    // integer and floating point sums agree with Spark, so only the decimal case is renamed.
    private static boolean rewriteSum(FunctionCallExpr node, List<Expr> args) {
        if (!isSparkDecimal(args)) {
            return false;
        }
        return replace(node, FunctionSet.SPARK_SUM, args);
    }

    // Spark's percentile_approx(child, percentage [, accuracy]) compresses the values in its own
    // Greenwald-Khanna summary: the result is exact for small inputs, the accuracy is a maximum number of
    // retained values, and the result keeps the type of the child. The StarRocks function uses a t-digest, its
    // third argument is a compression bucket count, and it always returns DOUBLE, so the Spark dialect uses
    // spark_percentile_approx (an exact port of Spark's QuantileSummaries) for the child types Spark has.
    // A STRING child is accepted by Spark through its implicit numeric cast and the result is then DOUBLE, so
    // it is cast to DOUBLE here unlike BOOLEAN, BINARY and the complex types, which Spark rejects.
    // LARGEINT, DECIMAL256 and DECIMALV2 have no Spark type: they keep the native function and its documented
    // approximation, and the accuracy argument has no native counterpart so it is dropped there.
    private static boolean rewritePercentileApprox(FunctionCallExpr node, List<Expr> args, Context ctx) {
        if (args.size() != 2 && args.size() != 3) {
            return false;
        }
        Type childType = args.get(0).getType();
        if (childType.isLargeint() || childType.isDecimalV2() || childType.isDecimal256()) {
            // the name stays, so the call is not revisited: the accuracy is dropped here because the native
            // function has no counterpart for it
            if (args.size() == 3) {
                List<Expr> nativeArgs = Lists.newArrayList(args.get(0), args.get(1));
                node.clearChildren();
                node.addChildren(nativeArgs);
                node.getParams().setExprs(node.getChildren());
            }
            return false;
        }
        Expr child;
        if (childType.isNull() || childType.isStringType()) {
            // Spark casts a string child to DOUBLE and types a bare NULL as DOUBLE as well
            child = cast(FloatType.DOUBLE, args.get(0));
        } else if (isSparkPercentileChild(childType)) {
            child = args.get(0);
        } else {
            throw new SemanticException(
                    "percentile_approx requires a numeric, date or timestamp argument in the Spark dialect, "
                            + "however the argument has the type %s", childType.toSql());
        }
        if (child != args.get(0)) {
            ctx.analyze(child);
        }
        Expr percentage = sparkPercentilePercentage(args.get(1), ctx);
        List<Expr> newArgs = new ArrayList<>();
        newArgs.add(child);
        newArgs.add(percentage);
        if (args.size() == 3) {
            Type accuracyType = args.get(2).getType();
            if (!accuracyType.isIntegerType()) {
                throw new SemanticException("Parameter 3 of function percentile_approx requires the INTEGRAL "
                        + "type, however the argument has the type %s", accuracyType.toSql());
            }
            // the backend reads the accuracy as a BIGINT, so the argument type is set here
            Expr accuracy = cast(IntegerType.BIGINT, args.get(2));
            ctx.analyze(accuracy);
            newArgs.add(accuracy);
        }
        return replace(node, FunctionSet.SPARK_PERCENTILE_APPROX, newArgs);
    }

    /** The Spark child types of percentile_approx: the numeric types Spark has, DATE and TIMESTAMP. */
    private static boolean isSparkPercentileChild(Type type) {
        return type.isTinyint() || type.isSmallint() || type.isInt() || type.isBigint() || type.isFloat()
                || type.isDouble() || (type.isDecimalV3() && !type.isDecimal256()) || type.isDateType();
    }

    /**
     * The percentage of percentile_approx at the Spark DOUBLE or ARRAY&lt;DOUBLE&gt; type. The value checks (a
     * constant in [0, 1], an empty array allowed) run in the type checker, which sees the folded constants.
     */
    private static Expr sparkPercentilePercentage(Expr percentage, Context ctx) {
        Type type = percentage.getType();
        Expr casted;
        if (type.isArrayType()) {
            Type itemType = ((ArrayType) type).getItemType();
            if (!itemType.isNull() && !itemType.isNumericType() && !itemType.isStringType()) {
                throw new SemanticException("percentile_approx requires an ARRAY<DOUBLE> percentage in the "
                        + "Spark dialect, however the argument has the type %s", type.toSql());
            }
            casted = cast(new ArrayType(FloatType.DOUBLE), percentage);
        } else if (type.isNull() || type.isNumericType() || type.isStringType()) {
            casted = cast(FloatType.DOUBLE, percentage);
        } else {
            throw new SemanticException("percentile_approx requires a DOUBLE or an ARRAY<DOUBLE> percentage in "
                    + "the Spark dialect, however the argument has the type %s", type.toSql());
        }
        ctx.analyze(casted);
        return casted;
    }

    // ceil/floor(DECIMAL) is exact in Spark and returns DECIMAL(p - s + 1, 0); the StarRocks overload accepts
    // DOUBLE only and loses precision for large decimals. ceil/floor of a DOUBLE returns BIGINT in both, but
    // StarRocks turns a NaN into LONG_MIN and does not saturate an out of range value, so the Spark dialect
    // uses the spark_*_double variant (D1). An integral argument is widened to BIGINT and returned unchanged
    // (Spark's Ceil of a LONG is the argument itself), so neither the StarRocks function nor the DOUBLE
    // variant may run: both would take the DOUBLE path and round a value above 2^53. The rewrite keeps the
    // call node, so the value is carried by an identity coalesce of the BIGINT cast. The two argument form is
    // rejected at parse time.
    private static boolean rewriteCeilFloor(FunctionCallExpr node, List<Expr> args, String target, Context ctx) {
        if (args.size() != 1) {
            return false;
        }
        Type type = args.get(0).getType();
        if (type.isDecimalV3() && !type.isDecimal256()) {
            return replace(node, target, args);
        }
        if (type.isFloatingPointType()) {
            return replace(node, target + "_double", args);
        }
        if (type.isIntegerType()) {
            Expr widened = cast(IntegerType.BIGINT, args.get(0));
            ctx.analyze(widened);
            return replace(node, FunctionSet.COALESCE, Lists.newArrayList(widened));
        }
        if (type.isLargeint()) {
            // LARGEINT has no Spark type; like an integral argument it has nothing to round, so it is returned
            // unchanged as LARGEINT. The StarRocks DOUBLE overload turned a value above 2^63 into BIGINT_MIN
            // (N-S5 of the second 2026-11-11 review).
            return replace(node, FunctionSet.COALESCE, args);
        }
        return false;
    }

    // A single decimal argument of a type Spark has: Spark's DECIMAL stops at a precision of 38, so a
    // DECIMAL256 argument has no Spark counterpart and keeps the StarRocks function (the spark_* functions
    // are registered for the DECIMAL32/64/128 arguments only).
    private static boolean isSparkDecimal(List<Expr> args) {
        if (args.size() != 1) {
            return false;
        }
        Type type = args.get(0).getType();
        return type.isDecimalV3() && !type.isDecimal256();
    }

    // first/last are aggregates or window functions; StarRocks has any_value and first_value/last_value
    private static boolean rewriteFirstLast(FunctionCallExpr node, String name) {
        boolean first = name.startsWith("first");
        if (node.isAnalyticFnCall()) {
            String windowName = first ? "first_value" : "last_value";
            if (name.equals(windowName)) {
                return false;
            }
            return replace(node, windowName, node.getChildren());
        }
        if (node.getIgnoreNulls()) {
            throw new SemanticException("%s(..., ignoreNulls = true) is supported as a window function only", name);
        }
        return replace(node, "any_value", node.getChildren());
    }

    // sequence(start, stop[, step]) of integers; the default step is -1 when start > stop
    private static boolean rewriteSequence(FunctionCallExpr node, List<Expr> args, Context ctx) {
        if (args.size() != 2 && args.size() != 3) {
            return false;
        }
        for (Expr arg : args) {
            if (!arg.getType().isIntegerType()) {
                throw new SemanticException("sequence is supported for integer arguments only, got %s",
                        arg.getType().toSql());
            }
        }
        List<Expr> newArgs = new ArrayList<>(args);
        if (args.size() == 2) {
            Expr ascending = cmp(BinaryType.LE, ctx.copyOf(args.get(0)), ctx.copyOf(args.get(1)));
            ctx.analyze(ascending);
            Expr step = iff(ascending, lit(1), lit(-1));
            ctx.analyze(step);
            newArgs.add(step);
        }
        List<Expr> converted = new ArrayList<>();
        for (Expr arg : newArgs) {
            // the backend generates INT sequences from the small integer types
            if (arg.getType().equals(IntegerType.TINYINT) || arg.getType().equals(IntegerType.SMALLINT)) {
                Expr cast = cast(IntegerType.INT, arg);
                ctx.analyze(cast);
                converted.add(cast);
            } else {
                converted.add(arg);
            }
        }
        return replace(node, "array_generate", converted);
    }

    /**
     * The element access {@code element_at(array, index)} of Spark: the index is 1-based, a negative index counts from
     * the end, and index 0 is an error. The base is known to be an array.
     */
    public static void rewriteElementAt(CollectionElementExpr node, Context ctx) {
        Expr array = node.getChild(0);
        Expr index = node.getChild(1);
        Long constant = constInt(index);
        if (constant != null) {
            if (constant == 0) {
                throw new SemanticException("element_at: the index 0 is invalid, SQL array indices start at 1");
            }
            if (constant < 0) {
                // the k-th element from the end is the k-th element of the reversed array
                FunctionCallExpr reversed = fn("reverse", array);
                ctx.analyze(reversed);
                node.setChild(0, reversed);
                node.setChild(1, new IntLiteral(-constant));
            }
            return;
        }
        // index < 0 ? array_length(array) + index + 1 : index
        Expr negative = cmp(BinaryType.LT, ctx.copyOf(index), lit(0));
        ctx.analyze(negative);
        FunctionCallExpr length = fn("array_length", ctx.copyOf(array));
        ctx.analyze(length);
        Expr sum = new ArithmeticExpr(ArithmeticExpr.Operator.ADD, length, ctx.copyOf(index));
        ctx.analyze(sum);
        Expr fromEnd = new ArithmeticExpr(ArithmeticExpr.Operator.ADD, sum, lit(1));
        ctx.analyze(fromEnd);
        Expr position = iff(negative, fromEnd, index);
        ctx.analyze(position);
        node.setChild(1, position);
    }
}
