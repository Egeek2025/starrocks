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
import com.starrocks.connector.parser.spark.SparkSemantics;
import com.starrocks.connector.parser.spark.SparkTypeCoercion;
import com.starrocks.qe.ConnectContext;
import com.starrocks.sql.analyzer.SemanticException;
import com.starrocks.sql.ast.expression.ArithmeticExpr;
import com.starrocks.sql.ast.expression.ArrayExpr;
import com.starrocks.sql.ast.expression.BinaryType;
import com.starrocks.sql.ast.expression.BoolLiteral;
import com.starrocks.sql.ast.expression.CastExpr;
import com.starrocks.sql.ast.expression.CollectionElementExpr;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.ExprToSql;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.IntLiteral;
import com.starrocks.sql.ast.expression.StringLiteral;
import com.starrocks.type.ArrayType;
import com.starrocks.type.DateType;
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
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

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

    /** The parse time marker of a Spark {@code CAST(x AS INT)} of a source whose type is known at analysis time. */
    private static final String CAST_SOURCE_INT_MARKER = "spark_cast_int_source";

    /**
     * The digit generation of {@code spark_double_to_string} / {@code spark_float_to_string}: the backend renders
     * the value with the Java rules of Double.toString/Float.toString, and the digits come either from the
     * FloatingDecimal algorithm of Java 8 through 17 (JDK-4511638, not always the shortest) or from the shortest
     * round-trip algorithm of Java 19 and later. Spark 3.5.2 runs on Java 8/11/17 only, Spark 4.2 on Java 21. The
     * mode is a constant argument written at analysis time from {@link SparkSemantics#digitMode()}, so a persisted
     * view keeps it whatever the session or the frontend JVM. The two values are the codes of
     * {@link SparkSemantics.DigitMode}.
     */
    public static final int DIGIT_MODE_JDK17 = SparkSemantics.DigitMode.JDK17.code();
    public static final int DIGIT_MODE_SHORTEST = SparkSemantics.DigitMode.SHORTEST.code();

    /**
     * The names handled by the switch of {@link #rewriteInPlace}, kept in sync with it. A rewrite is conditional:
     * a name in this set is not rewritten for every argument type, so most of these calls are left as StarRocks
     * calls for the types where the two engines already agree.
     */
    private static final Set<String> REWRITTEN_NAMES = Collections.unmodifiableSet(new TreeSet<>(Arrays.asList(
            "size", "concat", "concat_ws", "length", "if", "nullif", "round", "pmod", "conv", "avg", "sum",
            "ceil", "ceiling", "floor", "greatest", "least", "percentile_approx", "first", "last", "first_value",
            "last_value", "sequence",
            "spark_months_between", "spark_cast_tinyint_source", "spark_cast_smallint_source",
            "spark_cast_int_source", "spark_cast_bigint_source", CAST_STRING_SOURCE_MARKER,
            "spark_collect_set", "shiftleft", "shiftright", "shiftrightunsigned")));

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

        /**
         * The Spark semantics the call was written for: the snapshot that the parser attached to the call being
         * rewritten, never the state of the session that analyzes it.
         */
        SparkSemantics semantics();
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
            case "greatest":
                return rewriteGreatestLeast(node, args, ctx, "array_max");
            case "least":
                return rewriteGreatestLeast(node, args, ctx, "array_min");
            case "round":
                return rewriteRound(node, args);
            case "pmod":
                return rewritePmod(node, args, ctx);
            case "conv":
                return rewriteConv(node, args, ctx);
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
                        FunctionSet.SPARK_DECIMAL_TO_TINYINT, FunctionSet.SPARK_TIMESTAMP_TO_TINYINT,
                        IntegerType.TINYINT);
            case "spark_cast_smallint_source":
                return rewriteCastSource(node, args, ctx, "spark_string_to_int", "spark_string_to_smallint",
                        FunctionSet.SPARK_DECIMAL_TO_SMALLINT, FunctionSet.SPARK_TIMESTAMP_TO_SMALLINT,
                        IntegerType.SMALLINT);
            case "spark_cast_int_source":
                return rewriteCastSource(node, args, ctx, "spark_string_to_int", "spark_string_to_int",
                        FunctionSet.SPARK_DECIMAL_TO_INT, FunctionSet.SPARK_TIMESTAMP_TO_INT, IntegerType.INT);
            case "spark_cast_bigint_source":
                return rewriteCastSource(node, args, ctx, "spark_string_to_bigint", "spark_string_to_bigint",
                        FunctionSet.SPARK_DECIMAL_TO_BIGINT, FunctionSet.SPARK_TIMESTAMP_TO_BIGINT,
                        IntegerType.BIGINT);
            case CAST_STRING_SOURCE_MARKER:
                return rewriteCastStringSource(node, args, ctx);
            case FunctionSet.SPARK_COLLECT_SET:
                return rewriteCollectSet(node, args, ctx);
            case FunctionSet.SPARK_TO_CHAR:
                return rewriteToChar(node, args, ctx);
            case "shiftleft":
                return rewriteShift(node, args, ctx, FunctionSet.SPARK_SHIFT_LEFT);
            case "shiftright":
                return rewriteShift(node, args, ctx, FunctionSet.SPARK_SHIFT_RIGHT);
            case "shiftrightunsigned":
                return rewriteShift(node, args, ctx, FunctionSet.SPARK_SHIFT_RIGHT_UNSIGNED);
            default:
                return false;
        }
    }

    private static SemanticException unsupported(FunctionCallExpr node) {
        String function = ((StringLiteral) node.getChild(0)).getStringValue();
        String reason = ((StringLiteral) node.getChild(1)).getStringValue();
        if (function.isEmpty()) {
            // no function: the reason is the whole message (a Spark 4.2 construct the dialect does not have)
            return new SemanticException(reason, node.getPos());
        }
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
     * narrows, giving NULL out of range) and the strict ANSI variant when the statement has ANSI mode on. A DECIMAL
     * source (DECIMAL32/64/128, the Spark DECIMALs) runs {@code fromDecimal} in non ANSI mode: Spark truncates the
     * value toward zero and keeps the low bits of the integer (Decimal.toLong, then toInt/toShort/toByte), so an
     * out of range value wraps (12345678901.9 AS INT is -539222987) where the StarRocks cast returns NULL. In ANSI
     * mode the DECIMAL source keeps the StarRocks cast, which returns NULL out of range (Spark raises
     * CAST_OVERFLOW there; not emulated).
     *
     * <p>A DATETIME source is the epoch seconds of the wall clock in the session time zone, rounded down, not the
     * {@code yyyyMMddHHmmss} number of the StarRocks cast ({@code fromTimestamp}, with the constant flag
     * {@code nullOnOverflow}): Spark 3.5 keeps the low bits of the seconds (the integer cast wraps) and Spark 4.2
     * returns NULL when the seconds do not fit the target type. A DATE source is NULL in both versions. Any other
     * source keeps the StarRocks cast semantics: the marker becomes an identity {@code coalesce(source)}, so the
     * enclosing CAST still applies, and a single argument means the source is evaluated only once. The choice is
     * made here, at analysis time, from the snapshot of the statement, so a view keeps it.
     */
    private static boolean rewriteCastSource(FunctionCallExpr node, List<Expr> args, Context ctx, String lenient,
                                             String ansi, String fromDecimal, String fromTimestamp,
                                             Type targetType) {
        if (args.size() != 1) {
            throw new SemanticException("Spark CAST source marker expects exactly one argument");
        }
        Type type = args.get(0).getType();
        SparkSemantics semantics = ctx.semantics();
        boolean ansiEnabled = semantics.ansi();
        if (type != null && type.isStringType()) {
            return replace(node, ansiEnabled ? ansi + "_ansi" : lenient, args);
        }
        if (type != null && type.isDecimalV3() && !type.isDecimal256() && !ansiEnabled) {
            // the backend function returns the target type itself, so the enclosing CAST is an identity
            return replace(node, fromDecimal, args);
        }
        if (type != null && type.isDatetime()) {
            // the flag is the only version difference: 3.5 wraps (false), 4.2 returns NULL on overflow (true)
            return replace(node, fromTimestamp,
                    Lists.newArrayList(args.get(0), new BoolLiteral(semantics.isV42())));
        }
        if (type != null && type.isDate()) {
            // cast(date as integer) is NULL in Spark 3.5 and 4.2; the typed NULL keeps the enclosing CAST an identity
            Expr typedNull = cast(targetType, nul());
            ctx.analyze(typedNull);
            return replace(node, FunctionSet.COALESCE, Lists.newArrayList(typedNull));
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
    private static boolean rewriteCastStringSource(FunctionCallExpr node, List<Expr> args, Context ctx) {
        if (args.size() != 1) {
            throw new SemanticException("Spark CAST source marker expects exactly one argument");
        }
        Expr cast = args.get(0);
        if (cast instanceof CastExpr) {
            Expr source = cast.getChild(0);
            String function = sparkToStringFunction(source.getType());
            if (function != null) {
                return replace(node, function, sparkToStringArgs(function, source, ctx));
            }
        }
        return replace(node, FunctionSet.COALESCE, args);
    }

    /**
     * Spark 4.2 accepts DATE/TIMESTAMP and BINARY inputs of to_char (Spark 3.5 rejects both): a date is
     * formatted by date_format, and binary with 'hex'/'base64'/'utf-8' maps to hex/to_base64/CAST. The parse time
     * rule cannot decide this because the argument type is unknown then, so the rewrite happens at analysis.
     */
    private static boolean rewriteToChar(FunctionCallExpr node, List<Expr> args, Context ctx) {
        if (args.size() != 2 || !ctx.semantics().isV42()) {
            return false;
        }
        Type type = args.get(0).getType();
        if (type == null || !type.isValid()) {
            return false;
        }
        if (type.isDateType()) {
            // a DATE is implicitly cast to DATETIME by the function resolution; adding an unanalyzed CastExpr
            // here would be resolved before its type is set
            return replace(node, "spark_date_format", Lists.newArrayList(args.get(0), args.get(1)));
        }
        if (type.isBinaryType()) {
            String format = args.get(1) instanceof StringLiteral ? ((StringLiteral) args.get(1)).getValue() : null;
            if ("hex".equalsIgnoreCase(format)) {
                return replace(node, "hex", Lists.newArrayList(args.get(0)));
            }
            if ("base64".equalsIgnoreCase(format)) {
                return replace(node, "to_base64", Lists.newArrayList(args.get(0)));
            }
            if ("utf-8".equalsIgnoreCase(format)) {
                // StarRocks from_binary only knows 'utf8', and Spark accepts the format case-insensitively
                return replace(node, "from_binary",
                        Lists.newArrayList(args.get(0), new StringLiteral("utf8", node.getPos())));
            }
            throw new SemanticException(
                    "Function to_char of a BINARY input requires 'hex', 'base64' or 'utf-8', not %s", sqlOf(args.get(1)));
        }
        return false;
    }

    /**
     * {@code spark_collect_set(x)} of a DOUBLE or FLOAT: Spark 3.5 keeps every NaN as a distinct element and Spark
     * 4.2 keeps one (both treat 0.0 and -0.0 as equal, which the backend does for both). The backend aggregate takes
     * the choice as a constant second argument {@code dedup_nan}, written here from the snapshot of the statement.
     * Any other element type has nothing to decide (a NaN inside an array element is deduplicated by both versions),
     * and the call already carrying the argument is left alone.
     */
    private static boolean rewriteCollectSet(FunctionCallExpr node, List<Expr> args, Context ctx) {
        if (args.size() != 1) {
            return false;
        }
        Type type = args.get(0).getType();
        if (type == null || !type.isFloatingPointType()) {
            return false;
        }
        return replace(node, FunctionSet.SPARK_COLLECT_SET,
                Lists.newArrayList(args.get(0), new BoolLiteral(ctx.semantics().isV42())));
    }

    /**
     * {@code shiftleft/shiftright/shiftrightunsigned(value, amount)} (and the {@code <<}, {@code >>}, {@code >>>}
     * operators of Spark 4.2, which the parser builds as these calls). Spark takes an INT or a BIGINT value and an
     * INT amount, and returns the type of the value. Every other operand is cast to INT (measured on Spark 3.5.2 and
     * 4.2.0, ansi=false): TINYINT and SMALLINT widen (so their results are INT), a DECIMAL wraps to the low 32 bits,
     * a DOUBLE or FLOAT truncates (and saturates, NaN is 0), a string is parsed ({@code shiftleft('2', 1)} is 4, an
     * invalid string is NULL), NULL stays NULL, and 1.5 << 1 is 2; a BOOLEAN, a DATE, a TIMESTAMP, binary and the
     * complex types are analysis errors. A BIGINT value stays BIGINT, and a BIGINT amount wraps to the low 32 bits
     * of an INT first (shiftleft(1, 3000000000L) is 1). The backend functions spark_shift_* have exactly the
     * (INT, INT) and (BIGINT, INT) signatures and take the amount modulo the width of the value. The StarRocks
     * bit_shift_* functions do not: they take a BIGINT amount, keep a TINYINT result (so the unsigned shift of -8
     * as TINYINT is 124 instead of 2147483644) and do not take the amount modulo the width.
     */
    private static boolean rewriteShift(FunctionCallExpr node, List<Expr> args, Context ctx, String target) {
        if (args.size() != 2) {
            return false;
        }
        String name = node.getFunctionName();
        Type valueType = args.get(0).getType();
        Expr value = valueType != null && valueType.isBigint()
                ? args.get(0) : sparkIntOperand(name, 1, args.get(0), false, ctx);
        return replace(node, target, Lists.newArrayList(value, sparkIntOperand(name, 2, args.get(1), true, ctx)));
    }

    /**
     * The operand of a shift as the INT that Spark casts it to. The conversion of a string, a DECIMAL, a DOUBLE and
     * a FLOAT is the one of {@code CAST(x AS INT)} of the dialect (the cast source marker), so a shift and the
     * explicit cast agree, whatever alignment the cast has (the DOUBLE/FLOAT saturation and NaN of the cast are not
     * emulated by the dialect's CAST, and so not here).
     *
     * @param amount a BIGINT amount only matters by its low bits (the backend takes the amount modulo 32 or 64), so
     *               it is masked with 63 before the cast instead of overflowing it to NULL
     */
    private static Expr sparkIntOperand(String function, int position, Expr arg, boolean amount, Context ctx) {
        Type type = arg.getType();
        if (type != null && type.isInt()) {
            return arg;
        }
        if (type == null || type.isNull() || type.isTinyint() || type.isSmallint()) {
            return castToInt(arg, ctx);
        }
        if (amount && type.isBigint()) {
            FunctionCallExpr masked = fn("bitand", arg, lit(63));
            ctx.analyze(masked);
            return castToInt(masked, ctx);
        }
        if (type.isStringType() || type.isDecimalV3() || type.isFloatingPointType() || type.isBigint()
                || type.isLargeIntType()) {
            FunctionCallExpr source = fn(CAST_SOURCE_INT_MARKER, arg);
            source.setSparkSemantics(ctx.semantics());
            ctx.analyze(source);
            return castToInt(source, ctx);
        }
        throw new SemanticException("[DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] Parameter %d of function %s requires "
                + "the INT%s type, however the argument has the type %s", position, function,
                position == 1 ? " or BIGINT" : "", type.toSql());
    }

    private static Expr castToInt(Expr expr, Context ctx) {
        Expr casted = cast(IntegerType.INT, expr);
        ctx.analyze(casted);
        return casted;
    }

    // ------------------------------------------- date arithmetic --------------------------------------------------

    /**
     * Spark's meaning of {@code +}, {@code -}, {@code *}, {@code /}, {@code %} and {@code div} when an operand is a
     * DATE or a TIMESTAMP (measured on Spark 3.5.2 and 4.2.0, ansi=false; the matrix is in the integration notes).
     * StarRocks computes with the number the date converts to ({@code date'2026-11-12' - 7} is 20261105.0) and
     * returns it silently. The parser marks the operator ({@link ArithmeticExpr#getDialectContext()}), the analysis
     * calls this for the marked operators once the operand types are known, and it returns
     * <ul>
     *   <li>null if no operand is a DATE or TIMESTAMP: the operator is analyzed as before, plan unchanged;</li>
     *   <li>{@code date + n}, {@code n + date}, {@code date - n}, n a TINYINT, SMALLINT or INT (or a NULL): the
     *   existing date_add/date_sub mapping of the dialect, a DATE;</li>
     *   <li>an error with the error class and parameter text of Spark for every form Spark rejects (a BIGINT,
     *   DECIMAL, DOUBLE, FLOAT, string, BOOLEAN or date operand next to a date, a number next to a timestamp,
     *   {@code date * 2}, {@code n - date});</li>
     *   <li>an error "Spark interval result is not supported yet" for the forms whose result is an interval
     *   ({@code date - date}, {@code timestamp - timestamp}, {@code date - timestamp}, a NULL or a string minus a
     *   date), which StarRocks has no type for.</li>
     * </ul>
     * The Spark version only changes the message wording and an untyped NULL operand (4.2 gives a TIMESTAMP NULL for
     * {@code date + NULL} and an interval for {@code date - NULL}; 3.5 treats it as an INT).
     */
    public static Expr rewriteArithmetic(ArithmeticExpr node, Context ctx) {
        if (node.getChildren().size() != 2) {
            return null;
        }
        Expr left = node.getChild(0);
        Expr right = node.getChild(1);
        Type lt = left.getType();
        Type rt = right.getType();
        if (lt == null || rt == null || !(isDateOrTimestamp(lt) || isDateOrTimestamp(rt))) {
            return null;
        }
        boolean v42 = ctx.semantics().isV42();
        switch (node.getOp()) {
            case ADD:
                return rewriteDateAdd(node, left, right, v42, ctx);
            case SUBTRACT:
                return rewriteDateSubtract(node, left, right, v42, ctx);
            case MULTIPLY:
            case DIVIDE:
            case MOD:
            case INT_DIVIDE:
                if (lt.isNull() || rt.isNull()) {
                    return null;
                }
                throw binaryOperatorMismatch(node, lt, rt);
            default:
                return null;
        }
    }

    private static boolean isDateOrTimestamp(Type type) {
        return type.isDate() || type.isDatetime();
    }

    private static boolean isNarrowInteger(Type type) {
        return type.isTinyint() || type.isSmallint() || type.isInt();
    }

    private static Expr rewriteDateAdd(ArithmeticExpr node, Expr left, Expr right, boolean v42, Context ctx) {
        Type lt = left.getType();
        Type rt = right.getType();
        if (lt.isDate() || rt.isDate()) {
            // date + n and n + date are date_add(date, n); anything else next to a date is the error of date_add
            boolean swapped = !lt.isDate();
            Expr date = swapped ? right : left;
            Expr days = swapped ? left : right;
            Type dt = days.getType();
            if (dt.isNull()) {
                if (v42) {
                    // Spark 4.2: date + NULL is a TIMESTAMP NULL
                    return typedNull(DateType.DATETIME, ctx);
                }
                return dateCall(node, true, swapped, date, castToInt(days, ctx), ctx);
            }
            if (!isNarrowInteger(dt)) {
                throw dateFunctionMismatch("date_add", date, days, v42);
            }
            return dateCall(node, true, swapped, date, days, ctx);
        }
        // a timestamp and no date
        Type other = lt.isDatetime() ? rt : lt;
        if (lt.isDatetime() && rt.isDatetime()) {
            throw new SemanticException("[DATATYPE_MISMATCH.BINARY_OP_WRONG_TYPE] Cannot resolve \"%s\" due to data "
                    + "type mismatch: the binary operator requires the input type (\"NUMERIC\" or \"INTERVAL DAY TO "
                    + "SECOND\" or \"INTERVAL YEAR TO MONTH\" or \"INTERVAL\"), not \"TIMESTAMP\".", sqlOf(node));
        }
        if (other.isNull() && v42) {
            return typedNull(DateType.DATETIME, ctx);
        }
        throw binaryOperatorMismatch(node, lt, rt);
    }

    private static Expr rewriteDateSubtract(ArithmeticExpr node, Expr left, Expr right, boolean v42, Context ctx) {
        Type lt = left.getType();
        Type rt = right.getType();
        if (isDateOrTimestamp(lt) && isDateOrTimestamp(rt)) {
            throw intervalResult(node);
        }
        if (lt.isDate()) {
            if (rt.isNull()) {
                if (v42) {
                    throw intervalResult(node);
                }
                return dateCall(node, false, false, left, castToInt(right, ctx), ctx);
            }
            if (!isNarrowInteger(rt)) {
                throw dateFunctionMismatch("date_sub", left, right, v42);
            }
            return dateCall(node, false, false, left, right, ctx);
        }
        if (rt.isDate()) {
            if (lt.isNull() || lt.isStringType()) {
                // NULL - date and a string (cast to a date) - date are intervals
                throw intervalResult(node);
            }
            throw parameterMismatch(node, 1, "\"DATE\"", left, lt, v42);
        }
        // a timestamp on one side and no date
        if (lt.isDatetime()) {
            if (rt.isNull()) {
                throw intervalResult(node);
            }
            throw parameterMismatch(node, 2, "\"(TIMESTAMP OR TIMESTAMP WITHOUT TIME ZONE)\"", right, rt, v42);
        }
        if (lt.isNull()) {
            throw intervalResult(node);
        }
        throw parameterMismatch(node, 1, "\"(TIMESTAMP OR TIMESTAMP WITHOUT TIME ZONE)\"", left, lt, v42);
    }

    /** date_add/date_sub of the dialect on analyzed operands; the node remembers it for the column name. */
    private static Expr dateCall(ArithmeticExpr node, boolean add, boolean swapped, Expr date, Expr days,
                                 Context ctx) {
        Expr call = add ? SparkDateTimeFunctions.dateAdd(date, days) : SparkDateTimeFunctions.dateSub(date, days);
        ctx.analyze(call.getChild(0));
        ctx.analyze(call);
        node.setDialectRewrite(add ? "date_add" : "date_sub", swapped);
        return call;
    }

    private static Expr typedNull(Type type, Context ctx) {
        Expr casted = cast(type, nul());
        ctx.analyze(casted);
        return casted;
    }

    private static String sqlOf(Expr expr) {
        return ExprToSql.toSql(expr);
    }

    /** The type name as Spark prints it in a data type mismatch. */
    private static String sparkTypeName(Type type) {
        if (type.isNull()) {
            return "VOID";
        }
        if (type.isDatetime()) {
            return "TIMESTAMP";
        }
        if (type.isStringType()) {
            return "STRING";
        }
        if (type.isLargeIntType()) {
            return "DECIMAL(38,0)";
        }
        if (type.isDecimalV3()) {
            return type.toSql().toUpperCase(Locale.ROOT).replace(" ", "");
        }
        if (type.isScalarType() && (type.isIntegerType() || type.isFloatingPointType() || type.isBoolean()
                || type.isDate())) {
            return type.getPrimitiveType().name();
        }
        return type.toSql().toUpperCase(Locale.ROOT);
    }

    /** The error of the functions whose arguments have no common type (measured: greatest(1,'2')). */
    private static SemanticException dataDiffTypes(Expr node, List<Type> types) {
        return new SemanticException("[DATATYPE_MISMATCH.DATA_DIFF_TYPES] Cannot resolve \"%s\" due to data "
                + "type mismatch: the input types (%s) have no common type.", sqlOf(node),
                types.stream().map(SparkFunctionRewriter::sparkTypeName).collect(Collectors.joining(", ")));
    }

    private static final String[] ORDINALS = {"", "first", "second"};

    /** The text before "requires the ..." in Spark 3.5 ("Parameter 2") and 4.2 ("The second parameter"). */
    private static String parameterLabel(int position, boolean v42) {
        return v42 ? "The " + ORDINALS[position] + " parameter" : "Parameter " + position;
    }

    /** {@code date_add(date, x)} where x is not an INT, SMALLINT or TINYINT: the error of date_add/date_sub. */
    private static SemanticException dateFunctionMismatch(String function, Expr date, Expr other, boolean v42) {
        Type type = other.getType();
        // Spark casts a string to DOUBLE for the INT parameter, and says so
        String typeName = type.isStringType() ? "DOUBLE" : sparkTypeName(type);
        return new SemanticException("[DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] Cannot resolve \"%s(%s, %s)\" due to "
                + "data type mismatch: %s requires the (\"INT\" or \"SMALLINT\" or \"TINYINT\") type, however \"%s\" "
                + "has the type \"%s\".", function, sqlOf(date), sqlOf(other), parameterLabel(2, v42), sqlOf(other),
                typeName);
    }

    private static SemanticException parameterMismatch(ArithmeticExpr node, int position, String required, Expr operand,
                                                       Type type, boolean v42) {
        return new SemanticException("[DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] Cannot resolve \"%s\" due to data "
                + "type mismatch: %s requires the %s type, however \"%s\" has the type \"%s\".", sqlOf(node),
                parameterLabel(position, v42), required, sqlOf(operand), sparkTypeName(type));
    }

    private static SemanticException binaryOperatorMismatch(ArithmeticExpr node, Type left, Type right) {
        boolean sameFamily = isDateOrTimestamp(left) && left.isDate() == right.isDate()
                && isDateOrTimestamp(right);
        if (sameFamily) {
            return new SemanticException("[DATATYPE_MISMATCH.BINARY_OP_WRONG_TYPE] Cannot resolve \"%s\" due to data "
                    + "type mismatch: the binary operator requires the input type \"NUMERIC\", not \"%s\".",
                    sqlOf(node), sparkTypeName(left));
        }
        return new SemanticException("[DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES] Cannot resolve \"%s\" due to data "
                + "type mismatch: the left and right operands of the binary operator have incompatible types "
                + "(\"%s\" and \"%s\").", sqlOf(node), sparkTypeName(left), sparkTypeName(right));
    }

    private static SemanticException intervalResult(ArithmeticExpr node) {
        return new SemanticException("Spark interval result is not supported yet: %s", sqlOf(node));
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
    private static List<Expr> sparkToStringArgs(String function, Expr source, Context ctx) {
        List<Expr> args = Lists.newArrayList(source);
        if (!FunctionSet.SPARK_BOOL_TO_STRING.equals(function)) {
            args.add(new IntLiteral(ctx.semantics().digitMode().code(), IntegerType.TINYINT));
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
        FunctionCallExpr rendered = fn(function, sparkToStringArgs(function, arg, ctx));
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
        boolean legacy = ctx.semantics().sizeOfNull();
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

    /**
     * Spark's {@code conv(num, fromBase, toBase)} has the input types (STRING, INT, INT)
     * (mathExpressions.scala, {@code Conv.inputTypes}): the number is cast to a string and the two radices are
     * INT, and a radix outside 2..36 is NULL. StarRocks declares only the (BIGINT, TINYINT, TINYINT) and
     * (VARCHAR, TINYINT, TINYINT) overloads (functions.py), and an INT radix no longer matches the VARCHAR
     * overload exactly: the resolver falls through to the BIGINT overload, which parses an invalid number such
     * as 'zz' as a NULL BIGINT. An integer literal used to be TINYINT here; T2 typed it INT (batch2-T2.md 3.6),
     * which exposed the difference. Every valid radix is 2..36 and fits a TINYINT, and a value outside TINYINT
     * becomes NULL through the CAST, which is what Spark's 2..36 check returns as well. The cast is an explicit
     * one, so it is written into the expression and a view keeps the Spark meaning.
     */
    private static boolean rewriteConv(FunctionCallExpr node, List<Expr> args, Context ctx) {
        if (args.size() != 3) {
            return false;
        }
        List<Expr> rewritten = new ArrayList<>(args);
        boolean changed = false;
        for (int i = 1; i <= 2; i++) {
            Expr radix = args.get(i);
            Expr cast = SparkTypeCoercion.castTo(radix, IntegerType.TINYINT, ctx.semantics().ansi());
            if (cast != radix) {
                ctx.analyze(cast);
                rewritten.set(i, cast);
                changed = true;
            }
        }
        // without a conversion the call keeps its name, so the next visit does not rewrite it again
        return changed && replace(node, "conv", rewritten);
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

    // greatest/least are left with their Spark names until this rewrite, where the argument types are known. Their
    // common type is findWiderTypeWithoutStringPromotion (TypeCoercionHelper.scala:205-221): the rule does not
    // promote a string, so greatest(1, '2') is a data type mismatch, while the ArrayExpr of a user written
    // array_max(array(1, '2')) uses CreateArray's findWiderCommonType and accepts it. Rewriting greatest/least at
    // parse time into array_max over an ArrayExpr would hide that difference. The rewrite builds the array with the
    // type of the rule and converts the arguments itself, so the array constructor rule does not run twice.
    private static boolean rewriteGreatestLeast(FunctionCallExpr node, List<Expr> args, Context ctx, String target) {
        if (args.size() < 2) {
            // greatest(x) is x in Spark and the StarRocks call returns x as well: nothing to convert
            return false;
        }
        SparkSemantics semantics = ctx.semantics();
        List<Type> types = new ArrayList<>();
        for (Expr arg : args) {
            types.add(arg.getType());
        }
        Optional<Type> common = SparkTypeCoercion.widerWithoutStringPromotion(types, semantics.ansi(),
                semantics.version());
        if (common.isEmpty()) {
            throw dataDiffTypes(node, types);
        }
        List<Expr> elements = new ArrayList<>();
        for (Expr arg : args) {
            Expr converted = SparkTypeCoercion.castTo(arg, common.get(), semantics.ansi());
            if (converted != arg) {
                ctx.analyze(converted);
            }
            elements.add(converted);
        }
        ArrayExpr array = new ArrayExpr(new ArrayType(common.get()), elements);
        array.setDialectContext(semantics);
        ctx.analyze(array);
        return replace(node, target, Lists.newArrayList(array));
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
