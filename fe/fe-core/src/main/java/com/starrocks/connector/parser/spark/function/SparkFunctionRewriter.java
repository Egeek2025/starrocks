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
import com.google.common.collect.MapMaker;
import com.starrocks.catalog.FunctionSet;
import com.starrocks.connector.parser.spark.SparkErrorText;
import com.starrocks.connector.parser.spark.SparkEvalMode;
import com.starrocks.connector.parser.spark.SparkExpressionAnalysis;
import com.starrocks.connector.parser.spark.SparkRaisingFunctions;
import com.starrocks.connector.parser.spark.SparkSemantics;
import com.starrocks.connector.parser.spark.SparkTypeCoercion;
import com.starrocks.qe.ConnectContext;
import com.starrocks.sql.analyzer.SemanticException;
import com.starrocks.sql.ast.expression.ArithmeticExpr;
import com.starrocks.sql.ast.expression.ArrayExpr;
import com.starrocks.sql.ast.expression.BinaryPredicate;
import com.starrocks.sql.ast.expression.BinaryType;
import com.starrocks.sql.ast.expression.BoolLiteral;
import com.starrocks.sql.ast.expression.CaseExpr;
import com.starrocks.sql.ast.expression.CaseWhenClause;
import com.starrocks.sql.ast.expression.CastExpr;
import com.starrocks.sql.ast.expression.CollectionElementExpr;
import com.starrocks.sql.ast.expression.CompoundPredicate;
import com.starrocks.sql.ast.expression.DecimalLiteral;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.FloatLiteral;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.InPredicate;
import com.starrocks.sql.ast.expression.IntLiteral;
import com.starrocks.sql.ast.expression.IsNullPredicate;
import com.starrocks.sql.ast.expression.LiteralExpr;
import com.starrocks.sql.ast.expression.MapExpr;
import com.starrocks.sql.ast.expression.NullLiteral;
import com.starrocks.sql.ast.expression.StringLiteral;
import com.starrocks.sql.ast.expression.Subquery;
import com.starrocks.type.ArrayType;
import com.starrocks.type.BooleanType;
import com.starrocks.type.DateType;
import com.starrocks.type.FloatType;
import com.starrocks.type.IntegerType;
import com.starrocks.type.MapType;
import com.starrocks.type.PrimitiveType;
import com.starrocks.type.ScalarType;
import com.starrocks.type.StructType;
import com.starrocks.type.Type;
import com.starrocks.type.TypeFactory;
import com.starrocks.type.VarcharType;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import static com.starrocks.connector.parser.spark.function.SparkExprs.cast;
import static com.starrocks.connector.parser.spark.function.SparkExprs.cmp;
import static com.starrocks.connector.parser.spark.function.SparkExprs.constInt;
import static com.starrocks.connector.parser.spark.function.SparkExprs.evalMode;
import static com.starrocks.connector.parser.spark.function.SparkExprs.fn;
import static com.starrocks.connector.parser.spark.function.SparkExprs.iff;
import static com.starrocks.connector.parser.spark.function.SparkExprs.isNull;
import static com.starrocks.connector.parser.spark.function.SparkExprs.lit;
import static com.starrocks.connector.parser.spark.function.SparkExprs.not;
import static com.starrocks.connector.parser.spark.function.SparkExprs.nul;
import static com.starrocks.connector.parser.spark.function.SparkExprs.or;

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
     * Batch 18 (S7): the parse time marker of Spark's {@code EXTRACT(SECOND FROM x)} and {@code date_part('second', x)},
     * a DECIMAL(8, 6) with the fraction of the second ({@link #rewriteExtractSecond}); {@code second(x)} stays the INT.
     */
    public static final String EXTRACT_SECOND_MARKER = "spark_extract_second";

    /**
     * Batch 31 (audit-b31-fix5.md P31-36): the parse time marker of {@code timestamp_seconds(x)} and of the one
     * argument {@code to_timestamp(x)}/{@code try_to_timestamp(x)}, {@code spark_seconds_to_timestamp(x, mode)}:
     * a number is seconds since the epoch, anything else the string conversion. See {@link #rewriteSecondsMarker}.
     */
    public static final String SECONDS_TO_TIMESTAMP_MARKER = "spark_seconds_to_timestamp";

    /**
     * Batch 31 (audit-b31-fix6.md P31-42): the parse time marker of Spark's implicit cast of an argument whose type
     * a function fixes, {@code spark_implicit_cast(x, 'bigint' | 'int' | 'date')}: a STRING is converted with
     * Spark's cast (strict with ANSI), anything else is left to the function. See {@link #rewriteImplicitCast}.
     */
    public static final String IMPLICIT_CAST_MARKER = "spark_implicit_cast";

    /**
     * Batch 31 (audit-b31-fix8.md P31-61): the parse time marker of Spark's getbit/bit_get, {@code spark_bit_get(x,
     * pos, 'name')}: the range of the position depends on the type of the value. See {@link #rewriteBitGet}.
     */
    public static final String BIT_GET_MARKER = "spark_bit_get";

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
     * The constant rounding mode argument of spark_decimal_round, spark_double_round and the four argument spark_round
     * (batch 9, R1): Spark's ROUND_HALF_UP (round), ROUND_HALF_EVEN (bround), ROUND_CEILING and ROUND_FLOOR
     * (ceil/floor with a scale). The values are the backend's SparkRoundingMode (be/src/exprs/spark_rounding.h).
     */
    public static final int ROUND_HALF_UP = 0;
    public static final int ROUND_HALF_EVEN = 1;
    public static final int ROUND_CEILING = 2;
    public static final int ROUND_FLOOR = 3;

    /**
     * The {@code spark_map_from_arrays} calls that {@link #rewriteSparkMap} made of a {@code map(...)} constructor with
     * a non-constant key or value, with the semantics of the constructor. Weak keys compared by identity: the entry
     * lives as long as the analyzed call, and only the very node that the constructor became is found (a copy is
     * not, and a {@code map_from_arrays} that the query wrote is never put here, so its lookup builds the map).
     */
    private static final Map<Expr, SparkSemantics> MAP_CONSTRUCTORS = new MapMaker().weakKeys().makeMap();

    /**
     * The names handled by the switch of {@link #rewriteInPlace}, kept in sync with it. A rewrite is conditional:
     * a name in this set is not rewritten for every argument type, so most of these calls are left as StarRocks
     * calls for the types where the two engines already agree.
     */
    private static final Set<String> REWRITTEN_NAMES = Collections.unmodifiableSet(new TreeSet<>(Arrays.asList(
            "size", "concat", "concat_ws", "length", "if", "nullif", "round", "bround", "pmod", "conv", "avg", "sum",
            "abs", "ceil", "ceiling", "floor", "greatest", "least", "percentile_approx", "first", "last",
            "first_value", "last_value", "sequence",
            "spark_months_between", "spark_cast_tinyint_source", "spark_cast_smallint_source",
            "spark_cast_int_source", "spark_cast_bigint_source", CAST_STRING_SOURCE_MARKER,
            FunctionSet.SPARK_UNIX_TIMESTAMP,
            "spark_collect_set", "shiftleft", "shiftright", "shiftrightunsigned",
            // batch 18: the type checks of negative/positive and the fractional second of EXTRACT
            "negative", "positive", EXTRACT_SECOND_MARKER,
            // batch 21: max/min and array_max/array_min of FLOAT/DOUBLE (NaN is the greatest value), the key of
            // count(DISTINCT FLOAT/DOUBLE)
            "max", "min", "array_max", "array_min", "count",
            // batch 22: the array set functions and element searches of FLOAT/DOUBLE elements (array_union and
            // map_contains_key reach them as array_distinct and array_contains)
            "array_distinct", "array_intersect", "array_except", "arrays_overlap", "array_contains",
            "array_position", "array_remove",
            // batch 28 (audit-b28.md): the BOOLEAN aggregates (B1), the string operands of the string predicates (B3)
            "bool_or", "any", "some", "bool_and", "every", "instr", "starts_with", "ends_with",
            // and any_value as a window function (B7), the literal parameter of a native percentile aggregate (B0d)
            "any_value", FunctionSet.PERCENTILE_APPROX_WEIGHTED,
            // batch 31 (audit-b31-fix5.md P31-33, P31-36): the default pad of lpad/rpad depends on the type of the
            // value, a number is seconds since the epoch for timestamp_seconds and to_timestamp
            "lpad", "rpad", SECONDS_TO_TIMESTAMP_MARKER, IMPLICIT_CAST_MARKER,
            // batch 31 (audit-b31-fix8.md P31-60..62): json_array_length, getbit/bit_get, map_contains_key
            "json_array_length", BIT_GET_MARKER, "map_contains_key", "json_object_keys")));

    /**
     * The names with an analysis time rewrite: the switch of {@link #rewriteInPlace} and the result type casts of
     * {@link SparkResultTypes} (batch 18), which run on the analyzed call.
     */
    private static final Set<String> ANALYSIS_TIME_NAMES;

    static {
        Set<String> names = new TreeSet<>(REWRITTEN_NAMES);
        names.addAll(SparkResultTypes.names());
        ANALYSIS_TIME_NAMES = Collections.unmodifiableSet(names);
    }

    private SparkFunctionRewriter() {
    }

    /** The names with an analysis time rewrite, sorted. */
    public static Set<String> rewrittenNames() {
        return ANALYSIS_TIME_NAMES;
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
                return rewriteLength(node, args, ctx);
            case "lpad":
            case "rpad":
                return rewriteDefaultPad(node, name, args, ctx);
            case "if":
                return checkIfCondition(node, args);
            case "nullif":
                return rewriteNullif(node, args, ctx);
            case "greatest":
                return rewriteGreatestLeast(node, args, ctx, "array_max");
            case "least":
                return rewriteGreatestLeast(node, args, ctx, "array_min");
            case "round":
                return rewriteRound(node, args, ctx);
            case "bround":
                return rewriteBround(node, args, ctx);
            case "pmod":
                return rewritePmod(node, args, ctx);
            case "conv":
                return rewriteConv(node, args, ctx);
            case "abs":
                return rewriteAbs(node, args, ctx);
            case "negative":
            case "positive":
                return rewriteNegativePositive(node, name, args, ctx);
            case EXTRACT_SECOND_MARKER:
                return rewriteExtractSecond(node, args, ctx);
            case SECONDS_TO_TIMESTAMP_MARKER:
                return rewriteSecondsMarker(node, args, ctx);
            case IMPLICIT_CAST_MARKER:
                return rewriteImplicitCast(node, args, ctx);
            case "json_array_length":
                return rewriteJsonArrayLength(node, args, ctx);
            case BIT_GET_MARKER:
                return rewriteBitGet(node, args, ctx);
            case "map_contains_key":
                return rewriteMapContainsKey(node, args, ctx);
            case "json_object_keys":
                return rewriteJsonObjectKeys(node, args, ctx);
            case FunctionSet.SPARK_UNIX_TIMESTAMP:
                return rewriteUnixTimestamp(node, args, ctx);
            case "avg":
                return rewriteAvg(node, args, ctx);
            case "sum":
                return rewriteSum(node, args, ctx);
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
            case FunctionSet.SPARK_TO_JSON:
                return rewriteToJson(node, args, ctx);
            case FunctionSet.SPARK_FORMAT_NUMBER:
                return rewriteFormatNumber(node, args, ctx);
            case FunctionSet.PERCENTILE_CONT:
                return rewritePercentileContWithinGroup(node, args, ctx);
            case "shiftleft":
                return rewriteShift(node, args, ctx, FunctionSet.SPARK_SHIFT_LEFT);
            case "shiftright":
                return rewriteShift(node, args, ctx, FunctionSet.SPARK_SHIFT_RIGHT);
            case "shiftrightunsigned":
                return rewriteShift(node, args, ctx, FunctionSet.SPARK_SHIFT_RIGHT_UNSIGNED);
            case "max":
            case "min":
                return rewriteFloatingMaxMin(node, args, "max".equals(name) ? FunctionSet.SPARK_MAX
                        : FunctionSet.SPARK_MIN);
            case "array_max":
            case "array_min":
                return rewriteFloatingArrayMaxMin(node, args, "array_max".equals(name) ? FunctionSet.SPARK_ARRAY_MAX
                        : FunctionSet.SPARK_ARRAY_MIN);
            case "count":
                return rewriteCountDistinctFloating(node, args, ctx);
            case "array_distinct":
                return rewriteFloatingArraySet(node, name, args, ctx, FunctionSet.SPARK_ARRAY_DISTINCT, 1, null);
            case "array_intersect":
                return rewriteFloatingArraySet(node, name, args, ctx, FunctionSet.SPARK_ARRAY_INTERSECT, 2, null);
            case "array_except":
                return rewriteFloatingArraySet(node, name, args, ctx, FunctionSet.SPARK_ARRAY_EXCEPT, 2,
                        ARRAY_EXCEPT_REASON);
            case "arrays_overlap":
                return rewriteFloatingArraySet(node, name, args, ctx, FunctionSet.SPARK_ARRAYS_OVERLAP, 2,
                        ARRAYS_OVERLAP_REASON);
            case "array_contains":
                return rewriteFloatingArraySearch(node, args, ctx, FunctionSet.SPARK_ARRAY_CONTAINS);
            case "array_position":
                return rewriteFloatingArraySearch(node, args, ctx, FunctionSet.SPARK_ARRAY_POSITION);
            case "array_remove":
                return rewriteFloatingArraySearch(node, args, ctx, FunctionSet.SPARK_ARRAY_REMOVE);
            case "bool_or":
            case "any":
            case "some":
                return rewriteBooleanAggregate(node, name, args, ctx, FunctionSet.MAX);
            case "bool_and":
            case "every":
                return rewriteBooleanAggregate(node, name, args, ctx, FunctionSet.MIN);
            case "any_value":
                return rewriteAnyValue(node);
            case FunctionSet.PERCENTILE_APPROX_WEIGHTED:
                // not a Spark function: the native aggregate runs; its percentage must reach it as a literal (B0d)
                for (int i = 2; i < args.size(); i++) {
                    requireLiteralParameter(name, args.get(i));
                }
                return false;
            case "instr":
            case "starts_with":
            case "ends_with":
                return rewriteStringOperands(node, name, args, ctx);
            default:
                return false;
        }
    }

    /**
     * Batch 28 (B1, audit-b28.md section 2): Spark's bool_or/some/any (BoolOr) and bool_and/every (BoolAnd) are the max
     * and the min of a BOOLEAN (false &lt; true; a NULL input is skipped), so a group or a window frame without a
     * non-NULL value is NULL. The native bool_or returned false there (group-by.sql 39, 41, 53, 54, 56), and every /
     * bool_and were a CASE over count/count_if, which could not take OVER. The input type is BOOLEAN
     * (ImplicitCastInputTypes): a NULL is cast, a STRING is cast with ANSI only (AnsiTypeCoercion; Spark 4.2
     * {@code every('true')} is true), and anything else is DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE, measured on 3.5.2
     * and 4.2.0: {@code Cannot resolve "some(1)" due to data type mismatch: Parameter 1 requires the "BOOLEAN" type,
     * however "1" has the type "SMALLINT".} (4.2: "The first parameter").
     */
    private static boolean rewriteBooleanAggregate(FunctionCallExpr node, String name, List<Expr> args, Context ctx,
                                                   String target) {
        if (args.size() != 1) {
            throw new SemanticException(SparkP1Functions.wrongNumArgsMessage(name, 1, args.size()));
        }
        Expr arg = args.get(0);
        Type type = arg.getType();
        boolean ansi = ctx.semantics().ansi();
        if (type.isNull() || (ansi && type.isStringType())) {
            Expr converted = SparkTypeCoercion.castTo(arg, BooleanType.BOOLEAN, ansi);
            if (converted == arg) {
                converted = cast(BooleanType.BOOLEAN, arg);
            }
            ctx.analyze(converted);
            arg = converted;
        } else if (!type.isBoolean()) {
            throw new SemanticException("[DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] Cannot resolve \"%s(%s)\" due to "
                    + "data type mismatch: %s requires the \"BOOLEAN\" type, however \"%s\" has the type \"%s\".",
                    name, sqlOf(arg), parameterLabel(1, ctx.semantics().isV42()), sqlOf(arg), sparkTypeName(type));
        }
        return replace(node, target, Lists.newArrayList(arg));
    }

    /**
     * Batch 28 (B3, audit-b28.md section 2): Spark's instr, contains (built on instr), startswith and endswith take two
     * STRING operands (ImplicitCastInputTypes), so a BOOLEAN is "true"/"false" and a FLOAT/DOUBLE Java's text, where
     * the native implicit cast wrote 1/0: {@code contains(true, 'ru')} is true in Spark 3.5.2 and 4.2.0
     * (string-functions.sql 119), false here before. The operands go through the Spark string form of concat
     * (spark_bool_to_string and the FLOAT/DOUBLE renderers); every other type keeps the native cast.
     */
    private static boolean rewriteStringOperands(FunctionCallExpr node, String name, List<Expr> args, Context ctx) {
        if (args.size() != 2) {
            return false;
        }
        List<Expr> rendered = new ArrayList<>(args.size());
        boolean changed = false;
        for (Expr arg : args) {
            Expr spark = sparkString(arg, ctx);
            changed |= spark != arg;
            rendered.add(spark);
        }
        return changed && replace(node, name, rendered);
    }

    /**
     * Batch 21 (audit-b21.md S4): Spark's max/min of a FLOAT/DOUBLE order NaN above every value (b18_nan_minmax: max of
     * a column with a NaN is NaN, min skips it), the native max/min compare with < and skip every NaN (a group of NaN
     * returns -1.797e308 / 1.797e308). spark_max/spark_min have no meta scan, zone map or materialized view rewrite:
     * the zone map of a FLOAT/DOUBLE column leaves NaN out (batch 20), so it cannot answer Spark's max.
     */
    private static boolean rewriteFloatingMaxMin(FunctionCallExpr node, List<Expr> args, String target) {
        if (args.size() != 1 || !isFloatingPoint(args.get(0).getType())) {
            return false;
        }
        return replace(node, target, Lists.newArrayList(args.get(0)));
    }

    /** Batch 21 (S5): Spark's array_max/array_min of a FLOAT/DOUBLE array, NaN is the greatest element. */
    private static boolean rewriteFloatingArrayMaxMin(FunctionCallExpr node, List<Expr> args, String target) {
        if (args.size() != 1) {
            return false;
        }
        Type type = args.get(0).getType();
        if (!(type instanceof ArrayType) || !isFloatingPoint(((ArrayType) type).getItemType())) {
            return false;
        }
        return replace(node, target, Lists.newArrayList(args.get(0)));
    }

    /**
     * Batch 21 (S3): count(DISTINCT x) of a FLOAT/DOUBLE counts -0.0 and 0.0 as one value and all NaN as one (Spark
     * normalizes the key of the distinct aggregate). The single DISTINCT count runs multi_distinct_count, whose set
     * compares with the IEEE == (every NaN a new value, -0.0 = 0.0), and with other DISTINCT calls it becomes a
     * group by, which compares the bytes (-0.0 != 0.0, one NaN pattern one value): the two plans counted 7 and 8 values
     * of diff_edges. The key spark_float_key(x) is the BIGINT of the normalized value, equal in both plans exactly when
     * Spark's values are equal; NULL stays NULL, so a NULL argument still drops the row. Batch 33 P31-120
     * (audit-b33-fix3.md): the same for an ARRAY or STRUCT with a FLOAT/DOUBLE in it, whose key is
     * spark_complex_key(x).
     */
    private static boolean rewriteCountDistinctFloating(FunctionCallExpr node, List<Expr> args, Context ctx) {
        if (!node.isDistinct() || args.isEmpty()) {
            return false;
        }
        boolean changed = false;
        List<Expr> keys = new ArrayList<>();
        for (Expr arg : args) {
            String function = isFloatingPoint(arg.getType()) ? FunctionSet.SPARK_FLOAT_KEY
                    : SparkComplexComparisons.hasFloatingKey(arg.getType()) ? FunctionSet.SPARK_COMPLEX_KEY : null;
            if (function != null) {
                FunctionCallExpr key = new FunctionCallExpr(function, Lists.newArrayList(arg));
                ctx.analyze(key);
                keys.add(key);
                changed = true;
            } else {
                keys.add(arg);
            }
        }
        return changed && replace(node, FunctionSet.COUNT, keys);
    }

    /** Batch 22: array_except of another element type has no StarRocks function with Spark's semantics. */
    private static final String ARRAY_EXCEPT_REASON = "array_except is supported for FLOAT and DOUBLE elements only "
            + "(spark_array_except); no StarRocks equivalent yet for other element types (rewrite "
            + "array_filter(a, x -> !array_contains(b,x)) + distinct)";

    /** Batch 22: arrays_overlap of another element type would run the native function, false instead of NULL. */
    private static final String ARRAYS_OVERLAP_REASON = "arrays_overlap is supported for FLOAT and DOUBLE elements "
            + "only (spark_arrays_overlap); for other element types it returns NULL in Spark when there is no common "
            + "element and either array contains NULL, StarRocks returns false";

    /**
     * Batch 22 (audit-b22.md section 5): array_distinct (array_union reaches it as the distinct elements of the
     * concatenation), array_intersect, array_except and arrays_overlap of FLOAT/DOUBLE elements. Spark 3.5.2 keeps
     * -0.0 and 0.0 apart (OpenHashSet compares the boxed value) and writes the elements as they are; Spark 4.2.0
     * normalizes the input (SPARK-54918), so -0.0 is 0.0 and the output is normalized; both keep one NaN. The
     * native functions compare with std::hash and ==: -0.0 is 0.0 in both versions and a NaN is never found
     * (array_distinct([NaN, NaN]) kept two). The last argument of the spark_ function is the version, a constant, so
     * a view keeps the version of the session that created it. The arrays are cast to the common element type
     * (Spark's wider type: FLOAT with integers, DOUBLE with a DOUBLE or a DECIMAL). Another element type keeps the
     * native function, or is rejected with {@code rejectReason} (array_except, arrays_overlap).
     */
    private static boolean rewriteFloatingArraySet(FunctionCallExpr node, String name, List<Expr> args, Context ctx,
                                                   String target, int arity, String rejectReason) {
        Type element = args.size() == arity ? floatingElementType(args, null) : null;
        if (element == null) {
            if (rejectReason != null) {
                throw new SemanticException("[UNRESOLVED_ROUTINE] Function %s is not supported in the Spark dialect: %s",
                        name, rejectReason);
            }
            return false;
        }
        List<Expr> newArgs = new ArrayList<>();
        for (Expr arg : args) {
            newArgs.add(castTo(new ArrayType(element), arg, ctx));
        }
        newArgs.add(new BoolLiteral(ctx.semantics().isV42()));
        return replace(node, target, newArgs);
    }

    /**
     * Batch 22: array_contains (the inner call of the NULL rule of SparkCollectionFunctions, also of map_contains_key),
     * array_position and array_remove with a FLOAT/DOUBLE element or value compare -0.0 equal to 0.0 and NaN equal
     * to NaN in both versions (Spark's ordering); the native functions compare with ==, so a NaN was never found.
     */
    private static boolean rewriteFloatingArraySearch(FunctionCallExpr node, List<Expr> args, Context ctx,
                                                      String target) {
        if (args.size() != 2) {
            return false;
        }
        Type element = floatingElementType(args.subList(0, 1), args.get(1));
        if (element == null) {
            return false;
        }
        return replace(node, target, Lists.newArrayList(castTo(new ArrayType(element), args.get(0), ctx),
                castTo(element, args.get(1), ctx)));
    }

    /**
     * The common FLOAT/DOUBLE element type of the arrays (and of the search value), or null when there is none: an
     * argument is not an array of numbers, or no element type is FLOAT or DOUBLE. A NULL array or element type is
     * skipped. DOUBLE when a type is DOUBLE, DECIMAL or LARGEINT, else FLOAT (Spark widens an integer and a FLOAT to
     * FLOAT).
     */
    private static Type floatingElementType(List<Expr> arrays, Expr value) {
        List<Type> types = new ArrayList<>();
        for (Expr array : arrays) {
            Type type = array.getType();
            if (type == null) {
                return null;
            }
            if (type.isNull()) {
                continue;
            }
            if (!(type instanceof ArrayType)) {
                return null;
            }
            types.add(((ArrayType) type).getItemType());
        }
        if (value != null) {
            types.add(value.getType());
        }
        boolean floating = false;
        boolean isDouble = false;
        for (Type type : types) {
            if (type == null) {
                return null;
            }
            if (type.isNull()) {
                continue;
            }
            if (!type.isNumericType()) {
                return null;
            }
            floating |= type.isFloatingPointType();
            isDouble |= type.isDouble() || type.isDecimalOfAnyVersion() || type.isLargeIntType();
        }
        if (!floating) {
            return null;
        }
        return isDouble ? FloatType.DOUBLE : FloatType.FLOAT;
    }

    private static boolean isFloatingPoint(Type type) {
        return type != null && type.isFloatingPointType();
    }

    private static SemanticException unsupported(FunctionCallExpr node) {
        String function = ((StringLiteral) node.getChild(0)).getStringValue();
        String reason = ((StringLiteral) node.getChild(1)).getStringValue();
        if (function.isEmpty()) {
            // no function: the reason is the whole message (a Spark 4.2 construct the dialect does not have)
            return new SemanticException(reason, node.getPos());
        }
        // [UNRESOLVED_ROUTINE] is the class Spark reports for a function its catalog does not resolve, measured
        // on 3.5.2 for the names only a later version has (try_mod, try_parse_url, try_to_date:
        // tools/spark-compat/diff/results/spark_LEGACY.jsonl lines 178, 181 and 182). A name the Spark dialect
        // knows but cannot implement is unresolved for the same reason; the detail is kept.
        return new SemanticException("[UNRESOLVED_ROUTINE] Function %s is not supported in the Spark dialect: %s",
                function, reason);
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
     * mode the DECIMAL source widens to DECIMAL128 and goes through {@code spark_cast_integral} as well, whose
     * backend raises CAST_OVERFLOW out of range.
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
        if (type != null && isIntegral(type) && type.getTypeSize() <= targetType.getTypeSize()) {
            // a widening (or identity) integral cast cannot overflow in any mode, so it stays the native CAST
            // (the enclosing CAST of the marker): spark_cast_integral would hide the column from the native cast
            // unwrapping, and with it the zone map, short key and partition pruning of `cast(int_col as bigint) = 5`
            // (audit-plan-impact.md)
            return replace(node, FunctionSet.COALESCE, args);
        }
        if (type != null && isIntegral(type)) {
            // an integral source goes through the Spark cast function, so the ANSI overflow raises and the
            // LEGACY wrap match Spark; the source is widened to BIGINT (Spark's integer cast input)
            Expr source = castTo(IntegerType.BIGINT, args.get(0), ctx);
            return replaceSparkCastIntegral(node, source, targetType, ctx);
        }
        if (type != null && type.isFloatingPointType()) {
            return replaceSparkCastIntegral(node, args.get(0), targetType, ctx);
        }
        if (type != null && type.isDecimalV3() && !type.isDecimal256()) {
            if (!ansiEnabled) {
                // the backend function returns the target type itself, so the enclosing CAST is an identity
                return replace(node, fromDecimal, args);
            }
            // ANSI mode raises CAST_OVERFLOW instead of returning NULL; the backend cast function implements the
            // raise, and the DECIMAL source is widened to DECIMAL128 like spark_decimal_to_*
            ScalarType scalar = (ScalarType) type;
            Expr source = castTo(TypeFactory.createDecimalV3Type(PrimitiveType.DECIMAL128,
                    scalar.getScalarPrecision(), scalar.getScalarScale()), args.get(0), ctx);
            return replaceSparkCastIntegral(node, source, targetType, ctx);
        }
        if (type != null && type.isDatetime()) {
            // the flag is the only version difference: 3.5 wraps (false), 4.2 returns NULL on overflow (true)
            return replace(node, fromTimestamp,
                    Lists.newArrayList(args.get(0), new BoolLiteral(semantics.isV42())));
        }
        if (type != null && type.isDate()) {
            if (ansiEnabled) {
                // batch 18 (M5): with ANSI the cast is an analysis error in both versions (b18_cast_date_num, ANSI runs)
                throw castWithFuncSuggestion("CAST(" + sqlOf(args.get(0)) + " AS " + sparkTypeName(targetType) + ")",
                        targetType);
            }
            // cast(date as integer) is NULL in Spark 3.5 and 4.2; the typed NULL keeps the enclosing CAST an identity
            Expr typedNull = cast(targetType, nul());
            ctx.analyze(typedNull);
            return replace(node, FunctionSet.COALESCE, Lists.newArrayList(typedNull));
        }
        return replace(node, FunctionSet.COALESCE, args);
    }

    /** The target-typed spark_cast_integral call; the four return types share one signature, so it is pinned. */
    private static boolean replaceSparkCastIntegral(FunctionCallExpr node, Expr source, Type targetType,
                                                    Context ctx) {
        replace(node, FunctionSet.SPARK_CAST_INTEGRAL,
                Lists.newArrayList(source, evalMode(ctx.semantics(), false)));
        node.setSparkPinnedReturnType(targetType);
        return true;
    }

    /**
     * The analysis time fold of a Spark {@code CAST(constant AS TINYINT/SMALLINT/INT/BIGINT)} whose source took the
     * spark_cast_integral call (an integral or floating point constant; a string constant is folded by the parser
     * and a DECIMAL constant keeps the backend call). LEGACY keeps Spark's non ANSI cast: an integral source wraps
     * to the low bits of the target width
     * ({@code cast(300 as tinyint)} is 44, out-t3-35-false.txt line 24) and a floating point source is Java's
     * narrowing, saturating to the INT (BIGINT) range before the width wraps it
     * ({@code cast(3e10 as int)} is 2147483647, line 25). ANSI raises CAST_OVERFLOW out of range
     * (out-t3-35-true.txt lines 25 and 26, the ANSI output has a one line header), so only an in range constant is
     * folded and the backend keeps the call
     * that raises otherwise.
     *
     * @return the folded target typed literal, or null when the value has to be computed by the backend
     */
    private static Expr foldConstantIntegralCast(CastExpr node, Type target, SparkSemantics semantics) {
        Expr child = node.getChild(0);
        if (!(child instanceof FunctionCallExpr)) {
            return null;
        }
        FunctionCallExpr call = (FunctionCallExpr) child;
        if (!FunctionSet.SPARK_CAST_INTEGRAL.equalsIgnoreCase(call.getFunctionName())
                || call.getChildren().size() != 2) {
            return null;
        }
        Long integral = constantIntegral(call.getChild(0));
        if (integral != null) {
            if (semantics.ansi() && !fitsIntegral(integral, target)) {
                return null;
            }
            return new IntLiteral(wrapIntegral(integral, target), target).asFoldedConstant();
        }
        Double floating = constantFloating(call.getChild(0));
        if (floating == null) {
            return null;
        }
        double value = floating;
        if ((Double.isNaN(value) || Double.isInfinite(value)) && semantics.ansi()) {
            return null;
        }
        // without ANSI Java's narrowing below gives 0 for NaN and saturates an infinity (batch 29, audit-b29.md
        // section 13.6: cast(cast(1e39 as float) as int) is 2147483647 in Spark 3.5.2 and 4.2.0)
        if (semantics.ansi()) {
            if (value < integralMin(target) || value > integralMax(target)) {
                return null;
            }
            return new IntLiteral((long) value, target).asFoldedConstant();
        }
        long narrowed = target.isBigint() ? (long) value : (int) value;
        return new IntLiteral(wrapIntegral(narrowed, target), target).asFoldedConstant();
    }

    /**
     * The value of an integer constant, also through the BIGINT widening cast of the Spark cast source. Only a cast to
     * an integral type at least as wide is looked through: CAST(16777217 AS FLOAT) is not the integer 16777217 (batch
     * 29, audit-b29.md section 13.6).
     */
    private static Long constantIntegral(Expr expr) {
        Long constant = constInt(expr);
        if (constant != null) {
            return constant;
        }
        if (expr instanceof CastExpr && expr.getChildren().size() == 1) {
            Type source = expr.getChild(0).getType();
            Type target = expr.getType();
            if (source != null && isIntegral(source) && target != null && isIntegral(target)
                    && target.getTypeSize() >= source.getTypeSize()) {
                return constantIntegral(expr.getChild(0));
            }
        }
        return null;
    }

    /**
     * The value of a floating point constant, also through a cast to FLOAT or DOUBLE of a floating point or integer
     * constant. A FLOAT has the value of the FLOAT (batch 29, audit-b29.md section 13.6): a FLOAT literal or a cast to
     * FLOAT holds the DOUBLE it was written as, so CAST(CAST(16777217 AS FLOAT) AS BIGINT) and 16777217F were
     * 16777217 where Spark has 16777216.
     */
    private static Double constantFloating(Expr expr) {
        if (expr instanceof FloatLiteral literal) {
            return asFloatingType(literal.getType(), literal.getDoubleValue());
        }
        if (expr instanceof CastExpr && expr.getChildren().size() == 1) {
            Type source = expr.getChild(0).getType();
            Type target = expr.getType();
            if (source == null || target == null || !target.isFloatingPointType()) {
                return null;
            }
            Double value = null;
            if (source.isFloatingPointType()) {
                value = constantFloating(expr.getChild(0));
            } else if (isIntegral(source)) {
                Long integral = constantIntegral(expr.getChild(0));
                value = integral == null ? null : (double) integral;
            }
            return value == null ? null : asFloatingType(target, value);
        }
        return null;
    }

    private static double asFloatingType(Type type, double value) {
        return type.isFloat() ? (double) (float) value : value;
    }

    /**
     * The analysis time rewrite of a Spark {@code CAST(source AS DECIMAL(p, s))}: a numeric source runs
     * {@code spark_cast_decimal(value, p, s, eval_mode)}, which applies Spark's conversion for the statement's
     * mode. A value that does not fit the target is NULL in LEGACY and TRY and raises
     * NUMERIC_VALUE_OUT_OF_RANGE in ANSI. Measured on Spark 3.5.2 and 4.2.0: {@code cast(123.45 as decimal(4,2))}
     * is NULL with ansi=false (tools/spark-compat/diff/results/spark_LEGACY.jsonl line 147) and an out of range
     * DECIMAL cast raises [NUMERIC_VALUE_OUT_OF_RANGE] with ansi=true
     * (tools/spark-compat/diff/results/results_ansi.json and results_4.2_ansi.json line 696). The argument is the
     * Spark cast input: BIGINT for an integral source, DOUBLE for a floating point source, and the source's own
     * precision and scale widened to DECIMAL128 for a DECIMAL source (like spark_cast_integral). A string source
     * keeps {@code spark_string_to_decimal}, whose behaviour is the same, and every other source (DATE, TIMESTAMP,
     * BOOLEAN, NULL) keeps the native cast. A target with a precision above Spark's 38 digit maximum is a
     * StarRocks DECIMAL256 target that Spark cannot spell, so it keeps the native cast as well.
     *
     * @return the replacement call, or null when the cast keeps its existing path
     */
    private static Expr decimalCastFunction(Expr source, Type target, Context ctx) {
        return decimalCastFunction(source, target, false, ctx);
    }

    /** {@link #decimalCastFunction(Expr, Type, Context)} with the TRY mode of a TRY_CAST when {@code tryForm}. */
    private static Expr decimalCastFunction(Expr source, Type target, boolean tryForm, Context ctx) {
        ScalarType decimal = (ScalarType) target;
        // Spark's DECIMAL stops at a precision of 38. A wider target is a StarRocks DECIMAL256 that Spark cannot
        // spell, so it keeps the native cast (the same rule the DECIMAL256 arithmetic keeps).
        if (decimal.getScalarPrecision() > 38) {
            return null;
        }
        Type type = source.getType();
        if (type == null || type.isStringType() || type.isNull()) {
            return null;
        }
        Expr value;
        if (isIntegral(type)) {
            value = castTo(IntegerType.BIGINT, source, ctx);
        } else if (type.isFloatingPointType()) {
            value = castTo(FloatType.DOUBLE, source, ctx);
        } else if (type.isDecimalV3() && !type.isDecimal256()) {
            ScalarType sourceDecimal = (ScalarType) type;
            value = castTo(TypeFactory.createDecimalV3Type(PrimitiveType.DECIMAL128,
                    sourceDecimal.getScalarPrecision(), sourceDecimal.getScalarScale()), source, ctx);
        } else {
            return null;
        }
        FunctionCallExpr call = new FunctionCallExpr(FunctionSet.SPARK_CAST_DECIMAL, Lists.newArrayList(
                value, new IntLiteral(decimal.getScalarPrecision(), IntegerType.INT),
                new IntLiteral(decimal.getScalarScale(), IntegerType.INT), evalMode(ctx.semantics(), tryForm)));
        // the registered return type is a bare DECIMAL128; the concrete target is pinned, and the snapshot makes
        // the call keep the Spark meaning in a view
        call.setType(target);
        call.setDialectContext(ctx.semantics());
        call.setSparkPinnedReturnType(target);
        ctx.analyze(call);
        return call;
    }

    /**
     * The analysis time rewrite of an explicit Spark {@code CAST(string AS ...)}: the source type is known here, so
     * the conversion runs the Spark backend parser instead of the StarRocks cast. A numeric DECIMAL target is
     * rewritten to {@code spark_cast_decimal} in both ANSI settings (see {@link #decimalCastFunction}); the integer
     * targets are handled by the parse time marker; TRY_CAST and a non-string source keep the native cast for the
     * other targets. The string casts of DECIMAL, DATE/TIMESTAMP, DOUBLE/FLOAT and BOOLEAN are the batch3 error
     * variants.
     *
     * @return the replacement, or null when the cast is analyzed as before
     */
    public static Expr rewriteSparkCast(CastExpr node, Context ctx) {
        if (node.getTargetTypeDef() == null) {
            return null;
        }
        Expr complexString = complexToString(node, ctx);
        if (complexString != null) {
            return complexString;
        }
        Expr temporal = temporalToNumber(node, ctx);
        if (temporal != null) {
            return temporal;
        }
        Expr narrowed = doubleToFloat(node, ctx);
        if (narrowed != null) {
            return narrowed;
        }
        if (node.isTryCast()) {
            return null;
        }
        Type target = node.getTargetTypeDef().getType();
        Expr binary = integralToBinary(node, target, ctx);
        if (binary != null) {
            return binary;
        }
        if (target != null && target.isDecimalV3()) {
            Expr converted = decimalCastFunction(node.getChild(0), target, ctx);
            if (converted != null) {
                return converted;
            }
        }
        if (target != null && isIntegral(target)) {
            // the parse time marker of an integral target is rewritten by the analyzer already, so a constant
            // source reaches us as the spark_cast_integral call (batch3-T3)
            Expr folded = foldConstantIntegralCast(node, target, ctx.semantics());
            if (folded != null) {
                return folded;
            }
            return null;
        }
        Type source = node.getChild(0).getType();
        if (target == null || source == null || !source.isStringType() || target.isStringType()) {
            return null;
        }
        Expr converted = SparkTypeCoercion.castTo(node.getChild(0), target, ctx.semantics().ansi());
        if (!(converted instanceof FunctionCallExpr)) {
            return null;
        }
        ctx.analyze(converted);
        return converted;
    }

    /**
     * Batch 31 P31-48 (R2 P1-10): Spark has no cast from a scalar to an ARRAY, MAP or STRUCT, in CAST and TRY_CAST,
     * with ANSI on or off ({@code CAST('[1,2]' AS ARRAY<STRING>)} is DATATYPE_MISMATCH.CAST_WITHOUT_SUGGESTION,
     * measured on 3.5.2 and 4.2.0); StarRocks parsed the string as an array. A NULL converts. Called before the
     * native visit of the cast (SparkDialectHooks#beforeVisit), which rejects some of these casts with its own error.
     */
    public static void checkScalarToComplex(CastExpr node, Context ctx) {
        if (node.getTargetTypeDef() == null) {
            return;
        }
        Type target = node.getTargetTypeDef().getType();
        Type source = node.getChild(0).getType();
        if (target == null || source == null || !target.isComplexType() || source.isComplexType() || source.isNull()) {
            return;
        }
        throw new SemanticException("[DATATYPE_MISMATCH.CAST_WITHOUT_SUGGESTION] Cannot resolve \"%s(%s AS %s)\" "
                + "due to data type mismatch: cannot cast \"%s\" to \"%s\".%s",
                node.isTryCast() ? "TRY_CAST" : "CAST", sqlOf(node.getChild(0)), sparkTypeName(target),
                sparkTypeName(source), sparkTypeName(target), ctx.semantics().isV42() ? " SQLSTATE: 42K09" : "");
    }

    /**
     * Batch 28 (B2, audit-b28.md section 2): Spark's CAST of a TINYINT/SMALLINT/INT/BIGINT to BINARY is the big-endian
     * two's complement bytes of the value at its own width (Cast.castToBinary: Ints.toByteArray and the like), measured
     * on 3.5.2: {@code hex(CAST(123 AS BINARY))} is 0000007B, {@code hex(CAST(-123L AS BINARY))} FFFFFFFFFFFFFF85,
     * {@code hex(CAST(CAST(123 AS TINYINT) AS BINARY))} 7B (cast.sql 29-36). The native cast wrote the decimal text
     * (313233). With ANSI the cast is not allowed (Cast.canAnsiCast has no integral to BINARY rule, 3.5.2 and 4.2.0):
     * DATATYPE_MISMATCH.CAST_WITH_CONF_SUGGESTION, measured on 4.2.0. The bytes are built from native functions:
     * {@code to_binary(lpad(hex(bitand(x, mask)), width, '0'), 'hex')}; hex of a BIGINT prints the 64 bit two's
     * complement, so a BIGINT needs no mask. The value is read once. TRY_CAST keeps the native cast (not measured).
     */
    private static Expr integralToBinary(CastExpr node, Type target, Context ctx) {
        Expr source = node.getChild(0);
        Type type = source.getType();
        if (target == null || !target.isBinaryType() || type == null || !isIntegral(type)) {
            return null;
        }
        String sourceName = sparkTypeName(type);
        if (ctx.semantics().ansi()) {
            throw new SemanticException("[DATATYPE_MISMATCH.CAST_WITH_CONF_SUGGESTION] Cannot resolve \"CAST(%s AS "
                    + "BINARY)\" due to data type mismatch: cannot cast \"%s\" to \"BINARY\" with ANSI mode on. If you "
                    + "have to cast \"%s\" to \"BINARY\", you can set \"spark.sql.ansi.enabled\" as 'false'.",
                    sqlOf(source), sourceName, sourceName);
        }
        int width;
        long mask;
        if (type.isTinyint()) {
            width = 2;
            mask = 0xFFL;
        } else if (type.isSmallint()) {
            width = 4;
            mask = 0xFFFFL;
        } else if (type.isInt()) {
            width = 8;
            mask = 0xFFFFFFFFL;
        } else {
            width = 16;
            mask = 0;
        }
        Expr bits = mask == 0 ? source : analyzedCall("bitand", Lists.newArrayList(source, lit(mask)), ctx);
        Expr hex = analyzedCall("hex", Lists.newArrayList(bits), ctx);
        Expr padded = analyzedCall("lpad", Lists.newArrayList(hex, lit(width), new StringLiteral("0")), ctx);
        return analyzedCall("to_binary", Lists.newArrayList(padded, new StringLiteral("hex")), ctx);
    }

    /**
     * Batch 18 (M5): Spark's CAST and TRY_CAST of a DATE or a TIMESTAMP to a number or a BOOLEAN, which the native cast
     * computes from the yyyyMMdd / yyyyMMddHHmmss digits ({@code CAST(DATE '1970-01-01' AS DOUBLE)} was 19700101).
     * Measured on Spark 3.5.2 and 4.2.0 (b18_cast_*, b18_try_cast_*):
     * <ul>
     *   <li>a DATE is NULL as a DOUBLE, FLOAT, DECIMAL or BOOLEAN without ANSI (the integral targets are the parse time
     *   marker, {@link #rewriteCastSource}); with ANSI, and in a TRY_CAST in both modes, the cast is
     *   DATATYPE_MISMATCH.CAST_WITH_FUNC_SUGGESTION (CAST_WITH_CONF_SUGGESTION for BOOLEAN);</li>
     *   <li>a TIMESTAMP is the epoch seconds of the session time zone with the fraction: DOUBLE is the microseconds divided
     *   by 1000000.0 ({@code -28800.0} for 1970-01-01 00:00:00 in Asia/Shanghai, {@code -28800.000001} for 1969-12-31
     *   23:59:59.999999), FLOAT that DOUBLE narrowed, DECIMAL that DOUBLE converted by Spark's DOUBLE to DECIMAL cast in
     *   Spark 3.5 and the exact microseconds in Spark 4.2 (DECIMAL(38,6) of 9999-12-31 23:59:59.999999 is
     *   253402272000.000000 in 3.5 and 253402271999.999999 in 4.2, b18_cast_ts_dec_col); a DECIMAL that does not fit
     *   is NULL, NUMERIC_VALUE_OUT_OF_RANGE with ANSI; BOOLEAN is whether the microseconds are not 0 without ANSI and
     *   CAST_WITH_CONF_SUGGESTION with ANSI; a TRY_CAST to an integral type is the epoch seconds, NULL when they do not
     *   fit (the CAST is the parse time marker).</li>
     * </ul>
     * The microseconds come from the backend function spark_timestamp_to_micros (the wall clock of the session time
     * zone as an instant, as spark_timestamp_to_bigint computes the seconds); the rest is native DOUBLE arithmetic,
     * whose {@code (double) micros / 1e6} is Spark's {@code timestampToDouble} bit for bit. A TRY_CAST of a DATE to a
     * BOOLEAN keeps the native cast (not measured).
     *
     * @return the replacement, or null for any other cast
     */
    private static Expr temporalToNumber(CastExpr node, Context ctx) {
        Type target = node.getTargetTypeDef().getType();
        Expr source = node.getChild(0);
        Type sourceType = source.getType();
        if (target == null || sourceType == null || !isDateOrTimestamp(sourceType) || target.isLargeint()
                || !(target.isNumericType() || target.isBoolean())) {
            return null;
        }
        SparkSemantics semantics = ctx.semantics();
        boolean tryCast = node.isTryCast();
        String castSql = (tryCast ? "TRY_CAST(" : "CAST(") + sqlOf(source) + " AS " + sparkTypeName(target) + ")";
        if (sourceType.isDate()) {
            if (target.isBoolean()) {
                if (tryCast) {
                    return null;
                }
                if (semantics.ansi()) {
                    throw castWithConfSuggestion(castSql, "DATE", target);
                }
                return typedNull(target, ctx);
            }
            if (tryCast || semantics.ansi()) {
                throw castWithFuncSuggestion(castSql, target);
            }
            if (isIntegral(target)) {
                // the parse time marker of the integral CAST handles it (rewriteCastSource)
                return null;
            }
            return typedNull(target, ctx);
        }
        if (target.isBoolean()) {
            if (tryCast) {
                return null;
            }
            if (semantics.ansi()) {
                throw castWithConfSuggestion(castSql, "TIMESTAMP", target);
            }
            Expr micros = analyzedCall(FunctionSet.SPARK_TIMESTAMP_TO_MICROS, Lists.newArrayList(source), ctx);
            BinaryPredicate nonZero = cmp(BinaryType.NE, micros, new IntLiteral(0, IntegerType.BIGINT));
            ctx.analyze(nonZero);
            return nonZero;
        }
        if (isIntegral(target)) {
            if (!tryCast) {
                return null;
            }
            String function;
            if (target.isTinyint()) {
                function = FunctionSet.SPARK_TIMESTAMP_TO_TINYINT;
            } else if (target.isSmallint()) {
                function = FunctionSet.SPARK_TIMESTAMP_TO_SMALLINT;
            } else if (target.isInt()) {
                function = FunctionSet.SPARK_TIMESTAMP_TO_INT;
            } else {
                function = FunctionSet.SPARK_TIMESTAMP_TO_BIGINT;
            }
            return analyzedCall(function, Lists.newArrayList(source, new BoolLiteral(true)), ctx);
        }
        Expr micros = analyzedCall(FunctionSet.SPARK_TIMESTAMP_TO_MICROS, Lists.newArrayList(source), ctx);
        if (target.isDecimalV3() && semantics.isV42()) {
            // Spark 4.2: the exact value of the microseconds, rounded HALF_UP to the target scale
            Expr unscaled = storedCastTo(TypeFactory.createDecimalV3Type(PrimitiveType.DECIMAL128, 18, 0), micros, ctx);
            ArithmeticExpr exact = new ArithmeticExpr(ArithmeticExpr.Operator.MULTIPLY, unscaled,
                    new DecimalLiteral(new BigDecimal("0.000001")));
            ctx.analyze(exact);
            return decimalCastFunction(exact, target, tryCast, ctx);
        }
        ArithmeticExpr seconds = new ArithmeticExpr(ArithmeticExpr.Operator.DIVIDE,
                storedCastTo(FloatType.DOUBLE, micros, ctx), new FloatLiteral(1000000.0D, FloatType.DOUBLE));
        ctx.analyze(seconds);
        if (target.isDecimalV3()) {
            return decimalCastFunction(seconds, target, tryCast, ctx);
        }
        // a FLOAT: the seconds of the years 1..9999 are far inside the FLOAT range, so the native cast never overflows
        return target.isFloat() ? storedCastTo(FloatType.FLOAT, seconds, ctx) : seconds;
    }

    private static SemanticException castWithFuncSuggestion(String castSql, Type target) {
        String targetName = sparkTypeName(target);
        return new SemanticException("[DATATYPE_MISMATCH.CAST_WITH_FUNC_SUGGESTION] Cannot resolve \"%s\" due to data "
                + "type mismatch: cannot cast \"DATE\" to \"%s\". To convert values from \"DATE\" to \"%s\", you can "
                + "use the functions `UNIX_DATE` instead.", castSql, targetName, targetName);
    }

    private static SemanticException castWithConfSuggestion(String castSql, String source, Type target) {
        String targetName = sparkTypeName(target);
        return new SemanticException("[DATATYPE_MISMATCH.CAST_WITH_CONF_SUGGESTION] Cannot resolve \"%s\" due to data "
                + "type mismatch: cannot cast \"%s\" to \"%s\" with ANSI mode on. If you have to cast \"%s\" to "
                + "\"%s\", you can set \"spark.sql.ansi.enabled\" as 'false'.", castSql, source, targetName, source,
                targetName);
    }

    /**
     * Batch 18 (M3/S1): Spark's CAST and TRY_CAST of a DOUBLE to FLOAT is Java's narrowing in every mode, so a value
     * outside the FLOAT range is an infinity (b18_cast_dbl_float: Infinity for 1.7976931348623157E308, also with ANSI);
     * the native cast of a column returns NULL there. A constant keeps the native cast, which the planner folds with
     * the Java narrowing.
     *
     * @return the spark_double_to_float call, or null for any other cast
     */
    private static Expr doubleToFloat(CastExpr node, Context ctx) {
        Type target = node.getTargetTypeDef().getType();
        Expr source = node.getChild(0);
        if (target == null || !target.isFloat() || source.getType() == null || !source.getType().isDouble()
                || source.isConstant()) {
            return null;
        }
        return analyzedCall(FunctionSet.SPARK_DOUBLE_TO_FLOAT, Lists.newArrayList(source), ctx);
    }

    /**
     * Batch 16 (batch16-leftovers.md 1.4): Spark's CAST (and TRY_CAST) of an ARRAY, a MAP or a STRUCT to STRING, which
     * the native cast rejects ("Invalid type cast from array&lt;int&gt; to varchar"). It runs the backend function
     * {@code spark_complex_to_string(x, version_mode)}: {@code [1, null]}, {@code {a -> 1}}, {@code {1, x}}, with the
     * elements written as Spark casts them to STRING (b16_cs_*, the same text on 3.5.2 and 4.2.0 except the Java digits
     * of a DOUBLE, which follow the version mode as spark_double_to_string does). The enclosing string source marker
     * then becomes its identity coalesce. A CHAR(n)/VARCHAR(n) target is a plain string in a Spark CAST.
     *
     * @return the call, or null for any other cast
     */
    private static Expr complexToString(CastExpr node, Context ctx) {
        Type target = node.getTargetTypeDef().getType();
        Type source = node.getChild(0).getType();
        if (target == null || source == null || !target.isStringType()
                || !(source.isArrayType() || source.isMapType() || source.isStructType())) {
            return null;
        }
        return analyzedCall(FunctionSet.SPARK_COMPLEX_TO_STRING, Lists.newArrayList(node.getChild(0), versionMode(ctx)),
                ctx);
    }

    /**
     * Batch 16 (batch16-leftovers.md 1.3): Spark's {@code map(k1, v1, ...)}, analyzed as the native map constructor
     * (its key and value types are the common types of the native rule, unchanged), runs as
     * {@code spark_map_from_arrays(ARRAY<k>[k1, ...], ARRAY<v>[v1, ...], version_mode, constant_map)}: the native
     * constructor keeps the last of a repeated key and accepts a NULL key, Spark raises DUPLICATED_MAP_KEY at the later
     * key ({@code map(1, 'a', 1, 'b')}, b16_map_int_dup; at run time for {@code map(g, 'a', 0, 'b')}, b16_map_column_dup)
     * and NULL_MAP_KEY. Spark 3.5 keeps a -0.0 key as a key of its own; Spark 4.2 compares it as 0.0 and keeps it as
     * written, except in a map of constants, which its optimizer folds with the keys normalized (b16_map_literal_key:
     * {@code map_keys(map(-0.0D, 1))[0]} is 0.0 on 4.2, -0.0 with a column). The two arrays print their types, so a view
     * keeps the key and value types. An empty {@code map()} has no key to check and stays the native constructor.
     *
     * @return the call, or null to keep the native constructor
     */
    public static Expr rewriteSparkMap(MapExpr node, Context ctx) {
        if (node.getChildren().isEmpty() || !(node.getType() instanceof MapType)) {
            return null;
        }
        MapType type = (MapType) node.getType();
        List<Expr> keys = new ArrayList<>();
        List<Expr> values = new ArrayList<>();
        boolean constant = true;
        for (int i = 0; i + 1 < node.getChildren().size(); i += 2) {
            keys.add(node.getChild(i));
            values.add(node.getChild(i + 1));
            constant &= node.getChild(i).isConstant() && node.getChild(i + 1).isConstant();
        }
        Expr keyArray = new ArrayExpr(new ArrayType(type.getKeyType()), keys, node.getPos());
        Expr valueArray = new ArrayExpr(new ArrayType(type.getValueType()), values, node.getPos());
        ctx.analyze(keyArray);
        ctx.analyze(valueArray);
        FunctionCallExpr call = analyzedCall(FunctionSet.SPARK_MAP_FROM_ARRAYS,
                Lists.newArrayList(keyArray, valueArray, versionMode(ctx), new BoolLiteral(constant)), ctx);
        if (!constant) {
            // a lookup of this constructor is a CASE (rewriteMapConstructorLookup); a map of constants is folded first
            MAP_CONSTRUCTORS.put(call, ctx.semantics());
        }
        return call;
    }

    /** The semantics of a {@code map(...)} constructor that {@link #rewriteSparkMap} marked, or null. */
    public static SparkSemantics mapConstructorSemantics(Expr base) {
        return base instanceof FunctionCallExpr && base.getType() instanceof MapType ? MAP_CONSTRUCTORS.get(base) : null;
    }

    /**
     * Batch 16 follow-up (audit-b16.md 4.5): Spark's optimizer rule SimplifyExtractValueOps turns the subscript of a
     * {@code map(...)} constructor, {@code map(k1, v1, k2, v2, ...)[key]}, into {@code CaseKeyWhen(key, k1, v1, ...)},
     * {@code CASE WHEN key = k1 THEN v1 WHEN key = k2 THEN v2 ... END}, and never builds the map, so a repeated or a
     * NULL key of a column raises nothing: the first matching key gives the value (b16_mget_dup_col,
     * {@code map(g, 'a', 0, 'b')[0]} is {@code a} for g = 0; b16_mget_rows), a NULL key matches no lookup
     * (b16_mget_null_key_col), a NULL lookup or a key that is not there is NULL (b16_mget_dup_miss), and the
     * comparison is EqualTo, so -0.0 finds 0.0 and the other way round in both versions (b16_mget_neg_zero_col).
     * Spark 3.5.2 and 4.2.0 agree. A map of constants is folded by ConstantFolding before the rule runs and raises
     * as before (b16_mget_const_dup, b16_mget_const_null, b16_mget_const_map_col_lookup), which is why only a
     * constructor with a non-constant key or value is marked; {@code element_at} and {@code try_element_at} are not
     * simplified and build the map (b16_mget_element_at, b16_mget_try_element_at), so only the subscript is
     * rewritten here. The lookup key is cast to the key type of the map first (GetMapValue's implicit cast), the
     * values already have the value type of the map, so the CASE has the type of the map value. Each comparison
     * reads its own analyzed copy of the key, as each EqualTo of CaseKeyWhen reads the key expression.
     *
     * <p>Precondition (caller gate, SparkDialectHooks#beforeVisit): {@code node} is a Spark subscript whose children
     * are analyzed and whose own visit has not run, its base is a marked constructor
     * ({@link #mapConstructorSemantics} is not null), and {@code ctx} has the semantics of the constructor.
     *
     * @return the analyzed CASE
     */
    public static Expr rewriteMapConstructorLookup(CollectionElementExpr node, Context ctx) {
        SparkSemantics semantics = ctx.semantics();
        FunctionCallExpr map = (FunctionCallExpr) node.getChild(0);
        MapType type = (MapType) map.getType();
        Expr keys = map.getChild(0);
        Expr values = map.getChild(1);
        Expr key = castTo(type.getKeyType(), node.getChild(1), ctx);
        List<CaseWhenClause> clauses = new ArrayList<>(keys.getChildren().size());
        for (int i = 0; i < keys.getChildren().size(); i++) {
            // batch 18 (M1): Spark's EqualTo, so a NaN key finds NaN (b16_mget_nan_col, audit-b16.md 7.1(b))
            Expr equal = SparkFloatingComparisons.analyzedComparison(BinaryType.EQ, ctx.copyOf(key), keys.getChild(i),
                    ctx);
            clauses.add(new CaseWhenClause(equal, values.getChild(i)));
        }
        CaseExpr lookup = new CaseExpr(null, clauses, typedNull(type.getValueType(), ctx), node.getPos());
        lookup.setDialectContext(semantics);
        ctx.analyze(lookup);
        return lookup;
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
            if (source.getType() != null && source.getType().isDatetime()) {
                // batch 31 P31-32: a TIMESTAMP without the trailing zeros of its fraction, as Spark writes it
                return replace(node, FunctionSet.COALESCE, Lists.newArrayList(timestampString(cast, ctx)));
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
            List<Expr> formatArgs = Lists.newArrayList(args.get(0), args.get(1));
            // batch 29: the time parser policy of the session (CORRECTED by default in 4.2)
            IntLiteral policy = SparkDateTimeFunctions.patternPolicy(ctx.semantics());
            if (policy != null) {
                formatArgs.add(policy);
            }
            return replace(node, "spark_date_format", formatArgs);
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
     * Batch 13: {@code spark_to_json(x)}, the parse time translation of Spark's {@code to_json(x)}
     * (batch13-p0-functions.md 2.1). Spark accepts a STRUCT, a MAP or an ARRAY and rejects any other input
     * ({@code to_json(1)}: DATATYPE_MISMATCH.INVALID_JSON_SCHEMA, measured on 3.5.2 and 4.2.0,
     * research/evidence-p0); an untyped NULL is accepted and gives NULL. The constant version mode of the statement
     * is appended, so the backend writes the Java number text of the Spark version and a view keeps it. A call that
     * carries the mode already (the definition of a view) is left alone.
     */
    private static boolean rewriteToJson(FunctionCallExpr node, List<Expr> args, Context ctx) {
        if (args.size() != 1) {
            return false;
        }
        Expr value = args.get(0);
        Type type = value.getType();
        if (type == null || !(type.isStructType() || type.isMapType() || type.isArrayType() || type.isNull())) {
            throw new SemanticException("[DATATYPE_MISMATCH.INVALID_JSON_SCHEMA] Cannot resolve \"to_json(%s)\" due to "
                    + "data type mismatch: Input schema \"%s\" must be %s.", sqlOf(value),
                    type == null ? "UNKNOWN" : sparkTypeName(type),
                    ctx.semantics().isV42() ? "a struct, an array, a map or a variant" : "a struct, an array or a map");
        }
        if (type.isNull()) {
            // one overload of spark_to_json has to match: a NULL of an array type, whose result is NULL
            value = castTo(new ArrayType(BooleanType.BOOLEAN), value, ctx);
        }
        return replace(node, FunctionSet.SPARK_TO_JSON, Lists.newArrayList(value, versionMode(ctx)));
    }

    /**
     * Batch 13: {@code spark_format_number(x, d)}, the parse time translation of Spark's {@code format_number}
     * (batch13-p0-functions.md 2.2). Spark formats a BYTE/SHORT/INT/LONG with DecimalFormat.format(long), a
     * FLOAT/DOUBLE with format(double) (a FLOAT widened exactly) and a DECIMAL with format(BigDecimal), so the value is
     * cast to BIGINT, DOUBLE or DECIMAL128 with its own precision and scale (a LARGEINT, which Spark does not have, to
     * DECIMAL(38, 0), and a NULL to DOUBLE); a FLOAT stays FLOAT and the backend widens it. d is a
     * TINYINT/SMALLINT/INT (widened to INT) or a STRING pattern (a NULL d is an INT); a BIGINT or DECIMAL d is
     * rejected like Spark. Any other type is Spark's DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE
     * ({@code format_number('1234.5', 1)}, measured on 3.5.2 and 4.2.0). The constant version mode is appended for
     * the signature; DecimalFormat reads the Java 17 digits of a double on both versions (spark_format_number.cpp).
     */
    private static boolean rewriteFormatNumber(FunctionCallExpr node, List<Expr> args, Context ctx) {
        if (args.size() != 2) {
            return false;
        }
        boolean v42 = ctx.semantics().isV42();
        Expr value = args.get(0);
        Expr format = args.get(1);
        Type type = value.getType();
        Expr number;
        if (type == null) {
            throw formatNumberMismatch(value, format, 1, "\"NUMERIC\"", value, v42);
        } else if (type.isFloat()) {
            // kept FLOAT: the backend widens it exactly like Spark (0.1F is 0.10000000149011612); a FLOAT constant
            // cast to DOUBLE here would be folded to 0.1
            number = storedTypedCastTo(FloatType.FLOAT, value, ctx);
        } else if (type.isNull() || type.isFloatingPointType()) {
            number = storedTypedCastTo(FloatType.DOUBLE, value, ctx);
        } else if (isIntegral(type)) {
            number = storedTypedCastTo(IntegerType.BIGINT, value, ctx);
        } else if (type.isLargeIntType()) {
            number = castTo(TypeFactory.createDecimalV3Type(PrimitiveType.DECIMAL128, 38, 0), value, ctx);
        } else if (type.isDecimalV3() && !type.isDecimal256()) {
            ScalarType decimal = (ScalarType) type;
            number = castTo(TypeFactory.createDecimalV3Type(PrimitiveType.DECIMAL128, decimal.getScalarPrecision(),
                    decimal.getScalarScale()), value, ctx);
        } else {
            throw formatNumberMismatch(value, format, 1, "\"NUMERIC\"", value, v42);
        }
        Type formatType = format.getType();
        Expr decimals;
        if (formatType != null && (formatType.isNull() || formatType.isTinyint() || formatType.isSmallint()
                || formatType.isInt())) {
            // Spark's second input type is TypeCollection(IntegerType, StringType): a BYTE/SHORT widens to INT, a
            // BIGINT or a DECIMAL is DATATYPE_MISMATCH (format_number(x, 2L), measured on 3.5.2 and 4.2.0)
            decimals = storedTypedCastTo(IntegerType.INT, format, ctx);
        } else if (formatType != null && formatType.isStringType()) {
            decimals = formatType.isVarchar() ? format : castTo(VarcharType.VARCHAR, format, ctx);
        } else {
            throw formatNumberMismatch(value, format, 2, "(\"INT\" or \"STRING\")", format, v42);
        }
        return replace(node, FunctionSet.SPARK_FORMAT_NUMBER, Lists.newArrayList(number, decimals, versionMode(ctx)));
    }

    private static SemanticException formatNumberMismatch(Expr value, Expr format, int position, String required,
                                                          Expr operand, boolean v42) {
        Type type = operand.getType();
        return new SemanticException("[DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] Cannot resolve \"format_number(%s, %s)\" "
                + "due to data type mismatch: %s requires the %s type, however \"%s\" has the type \"%s\".",
                sqlOf(value), sqlOf(format), parameterLabel(position, v42), required, sqlOf(operand),
                type == null ? "UNKNOWN" : sparkTypeName(type));
    }

    /** The constant version mode argument (batch 13): the DigitMode code of the statement's Spark version. */
    private static IntLiteral versionMode(Context ctx) {
        return new IntLiteral(ctx.semantics().digitMode().code(), IntegerType.TINYINT);
    }

    // Spark's PercentileCont input types: the value is numeric or an ANSI interval (which the dialect does not have)
    private static final String PERCENTILE_INPUT_TYPES =
            "(\"NUMERIC\" or \"INTERVAL DAY TO SECOND\" or \"INTERVAL YEAR TO MONTH\")";

    /**
     * Batch 14 (batch14-p1-functions.md 2.1): {@code percentile_cont(x, p, desc)}, the parse time form of Spark's
     * {@code percentile_cont(p) WITHIN GROUP (ORDER BY x [DESC])} ({@link SparkP1Functions#percentileContWithinGroup}),
     * becomes the native {@code percentile_cont(CAST(x AS DOUBLE), p')}: the native aggregate interpolates linearly
     * like Spark and returns a DOUBLE (measured on the cluster with the probes of p1_functions.sql, which give the
     * Spark values of research/evidence-p1fn). DESC is Spark's reversed ordering, the same percentile as {@code 1 - p}
     * ascending ({@code p1_pc_desc}: 0.25 DESC is 9, the 0.75 ascending). Checked in Spark's order:
     * <ul>
     *   <li>x: a numeric value (DECIMAL and LARGEINT included) or NULL is cast to DOUBLE; a STRING is converted with
     *   Spark's string to DOUBLE cast of the statement's ANSI mode ({@code p1_pc_bad_type}: implicit in LEGACY); a DATE,
     *   TIMESTAMP, BOOLEAN or complex value is DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE ({@code p1_pc_date});</li>
     *   <li>p: not a constant is DATATYPE_MISMATCH.NON_FOLDABLE_INPUT ({@code p1_pc_column_percent}); a constant is
     *   evaluated here like Spark's checkInputDataTypes (batch 15, batch15-leftovers.md 1.2, {@link #percentageValue}):
     *   NULL is DATATYPE_MISMATCH.UNEXPECTED_NULL ({@code b15_pc_range_null_expr}), a value outside [0, 1], the
     *   infinities included, DATATYPE_MISMATCH.VALUE_OUT_OF_RANGE ({@code b15_pc_range_sum}, {@code _cast},
     *   {@code _negative}, {@code _bad_string}, {@code _inf}), and NaN is the first value in the order of the sort
     *   ({@code b15_pc_range_nan}, {@code _nan_desc}, {@code _nan_arith}: Spark's position {@code (n - 1) * NaN} reads
     *   the first element), so the native rate is 0 for ASC and 1 for DESC and NaN never reaches the backend (B1). A
     *   STRING constant is Spark's implicit cast to DOUBLE ({@code b15_pc_range_string}: '0.5' is 0.5).</li>
     * </ul>
     * The literals are cast explicitly, so a view, which stores the StarRocks SQL of the call, reads them back with the
     * same types (batch 13, N9). The two argument call that remains is the native one and is left alone, as are the
     * native calls that percentile(x, p) and median(x) build. The errors print x and p in Spark's text when the parser
     * passed it (the fourth and fifth argument), else in the StarRocks SQL of the analyzed expressions.
     */
    private static boolean rewritePercentileContWithinGroup(FunctionCallExpr node, List<Expr> args, Context ctx) {
        if ((args.size() != 3 && args.size() != 5) || !(args.get(2) instanceof BoolLiteral)) {
            return false;
        }
        boolean v42 = ctx.semantics().isV42();
        Expr value = args.get(0);
        Expr percentage = args.get(1);
        boolean descending = ((BoolLiteral) args.get(2)).getValue();
        String valueSql = args.size() == 5 ? ((StringLiteral) args.get(3)).getStringValue() : sqlOf(value);
        String percentageSql = args.size() == 5 ? ((StringLiteral) args.get(4)).getStringValue() : sqlOf(percentage);
        Type type = value.getType();
        Expr number;
        if (type != null && type.isStringType()) {
            number = toDouble(value, ctx);
        } else if (type != null && (type.isNull() || type.isNumericType())) {
            number = storedTypedCastTo(FloatType.DOUBLE, value, ctx);
        } else {
            throw new SemanticException("[DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] Cannot resolve \"percentile_cont(%s, "
                    + "%s)\" due to data type mismatch: %s requires the %s type, however \"%s\" has the type \"%s\".",
                    valueSql, percentageSql, parameterLabel(1, v42), PERCENTILE_INPUT_TYPES, valueSql,
                    type == null ? "UNKNOWN" : sparkTypeName(type));
        }
        if (!percentage.isConstant()) {
            throw new SemanticException("[DATATYPE_MISMATCH.NON_FOLDABLE_INPUT] Cannot resolve \"percentile_cont(%s, "
                    + "%s)\" due to data type mismatch: the input %s should be a foldable \"DOUBLE\" expression; "
                    + "however, got \"%s\".", valueSql, percentageSql, v42 ? "`percentage`" : "percentage",
                    percentageSql);
        }
        Type percentageType = percentage.getType();
        if (percentageType != null && !percentageType.isNull() && !percentageType.isNumericType()
                && !percentageType.isStringType()) {
            // not measured: Spark's percentage input type is DOUBLE, and only a number or a string casts to it
            throw new SemanticException("[DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] Cannot resolve \"percentile_cont(%s, "
                    + "%s)\" due to data type mismatch: %s requires the \"DOUBLE\" type, however \"%s\" has the type "
                    + "\"%s\".", valueSql, percentageSql, parameterLabel(2, v42), percentageSql,
                    sparkTypeName(percentageType));
        }
        SparkConstantDouble constant = percentageValue(percentage, ctx);
        if (constant.isNull() || percentageType == null || percentageType.isNull()) {
            throw new SemanticException("[DATATYPE_MISMATCH.UNEXPECTED_NULL] Cannot resolve \"percentile_cont(%s, %s)\" "
                    + "due to data type mismatch: The percentage must not be null.", valueSql, percentageSql);
        }
        Expr rate;
        if (constant.isKnown()) {
            double p = constant.doubleValue();
            double ascending;
            if (Double.isNaN(p)) {
                // b15_pc_range_nan(_desc): the first value of the sort, the smallest ascending, the largest descending
                ascending = descending ? 1.0D : 0.0D;
            } else if (p < 0 || p > 1) {
                throw new SemanticException("[DATATYPE_MISMATCH.VALUE_OUT_OF_RANGE] Cannot resolve \"percentile_cont(%s, "
                        + "%s)\" due to data type mismatch: The percentage must be between [0.0, 1.0] (current value = "
                        + "%s).", valueSql, percentageSql, sparkDoubleSql(p));
            } else if (descending) {
                // 1 - p with the exact value where there is one (0.1 DESC is 0.9, not 0.9000000000000001)
                BigDecimal exact = constant.exactValue() != null ? constant.exactValue()
                        : new BigDecimal(Double.toString(p));
                ascending = BigDecimal.ONE.subtract(exact).doubleValue();
            } else {
                ascending = p;
            }
            rate = storedTypedCastTo(FloatType.DOUBLE, new FloatLiteral(ascending, FloatType.DOUBLE), ctx);
        } else {
            if (!SparkConstantDouble.evaluable(percentage)) {
                // batch 28 (B0, audit-b28.md section 0): a constant this analysis does not evaluate (another
                // function) reached the native aggregate as a computed column, which the backend read as a ConstColumn
                // (SIGSEGV on percentile_cont(pi() / 2)). Spark folds it at analysis time; it is rejected here until
                // the value can be folded as Spark does. pi() and e() are folded by SparkConstantDouble.
                throw new SemanticException("Spark SQL syntax is not supported yet: percentile_cont with a percentage "
                        + "that is a constant expression the Spark dialect cannot fold at analysis time (%s); write "
                        + "its value as a literal", percentageSql);
            }
            // a constant whose value raises (an invalid string or a division by zero in ANSI mode): the backend
            // raises when it computes the value, before the aggregate reads it; a NaN fails the range check there
            // (be/src/exprs/agg/percentile_cont.h, batch 15 B1)
            Expr asDouble = percentageType.isStringType() ? toDouble(percentage, ctx)
                    : storedCastTo(FloatType.DOUBLE, percentage, ctx);
            if (descending) {
                Expr reversed = new ArithmeticExpr(ArithmeticExpr.Operator.SUBTRACT,
                        new FloatLiteral(1.0D, FloatType.DOUBLE), asDouble);
                ctx.analyze(reversed);
                rate = reversed;
            } else {
                rate = asDouble;
            }
        }
        return replace(node, FunctionSet.PERCENTILE_CONT, Lists.newArrayList(number, rate));
    }

    /**
     * The value of a constant percentage as Spark folds it (batch 15): {@link SparkConstantDouble}, a STRING converted
     * with Spark's string to DOUBLE cast of the statement's ANSI mode.
     */
    private static SparkConstantDouble percentageValue(Expr percentage, Context ctx) {
        return SparkConstantDouble.ofPercentage(percentage, ctx.semantics().ansi());
    }

    /**
     * Spark's Literal.sql of a DOUBLE in an error: {@code 1.5D}, {@code -0.1D}; an infinity is {@code Infinity} /
     * {@code -Infinity} without the suffix ({@code b15_pc_range_inf}).
     */
    private static String sparkDoubleSql(double value) {
        return Double.toString(value) + (Double.isInfinite(value) ? "" : "D");
    }

    /**
     * Batch 14 (batch14-p1-functions.md 2.3): Spark's {@code get(array, index)}, which the parser builds as a 0-based
     * {@link CollectionElementExpr} without an access kind. Called from the Spark analysis of the access before the
     * index is shifted, with the analyzed children. Spark 3.5 requires an INTEGRAL index ({@code p1_get_string_index},
     * also before it looks at the first argument: {@code p1_get_map}); Spark 4.2 requires an ARRAY first argument and
     * casts a STRING index to INT ({@code get(array(10, 20, 30), '1')} is 20), here with Spark's string to INT cast of
     * the statement's ANSI mode. Every other index type keeps the access as it was.
     *
     * @return the index to use, the same expression unless it was converted
     */
    public static Expr checkSparkGet(CollectionElementExpr node, Context ctx) {
        Expr base = node.getChild(0);
        Expr index = node.getChild(1);
        Type baseType = base.getType();
        Type indexType = index.getType();
        boolean v42 = ctx.semantics().isV42();
        boolean stringIndex = indexType != null && indexType.isStringType();
        if (!v42 && stringIndex) {
            throw new SemanticException("[DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] Cannot resolve \"%s[%s]\" due to data "
                    + "type mismatch: %s requires the \"INTEGRAL\" type, however \"%s\" has the type \"%s\".",
                    sqlOf(base), sqlOf(index), parameterLabel(2, false), sqlOf(index), sparkTypeName(indexType));
        }
        if (baseType != null && !baseType.isArrayType() && !baseType.isNull()) {
            // 3.5 with an integral index is not measured (audit-b14.md, section 7): the same rule with the 3.5 label
            throw new SemanticException("[DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] Cannot resolve \"%s\" due to data "
                    + "type mismatch: %s requires the \"ARRAY\" type, however \"%s\" has the type \"%s\".",
                    v42 ? "get(" + sqlOf(base) + ", " + sqlOf(index) + ")" : sqlOf(base) + "[" + sqlOf(index) + "]",
                    parameterLabel(1, v42), sqlOf(base), sparkTypeName(baseType));
        }
        if (v42 && stringIndex && baseType != null && baseType.isArrayType()) {
            Expr converted = SparkTypeCoercion.castTo(index, IntegerType.INT, ctx.semantics().ansi());
            if (converted != index) {
                ctx.analyze(converted);
            }
            node.setChild(1, converted);
            return converted;
        }
        return index;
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
        if (node.isDialectUnaryMinus()) {
            return rewriteUnaryMinus(node, ctx);
        }
        if (node.getChildren().size() != 2) {
            return null;
        }
        Expr left = node.getChild(0);
        Expr right = node.getChild(1);
        Type lt = left.getType();
        Type rt = right.getType();
        if (lt == null || rt == null) {
            return null;
        }
        if (isDateOrTimestamp(lt) || isDateOrTimestamp(rt)) {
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
        if (lt.isBoolean() || rt.isBoolean()) {
            throw booleanArithmetic(node, left, right, ctx);
        }
        return rewriteNumericArithmetic(node, left, right, ctx);
    }

    /**
     * Batch 18 (M4): Spark's binary arithmetic takes no BOOLEAN operand (the native arithmetic computes with 0/1).
     * Measured on 3.5.2 and 4.2.0 (b18_rej_bool_*): a BOOLEAN with another type is BINARY_OP_DIFF_TYPES naming both
     * types as Spark sees them (a bare integer literal is an INT, the operand of div a BIGINT, a string a DOUBLE in
     * LEGACY, a NULL VOID); two BOOLEAN operands, and in ANSI a BOOLEAN with a string, are BINARY_OP_WRONG_TYPE with the
     * input type of the operator.
     */
    private static SemanticException booleanArithmetic(ArithmeticExpr node, Expr left, Expr right, Context ctx) {
        Type lt = left.getType();
        Type rt = right.getType();
        boolean ansi = ctx.semantics().ansi();
        boolean wrongType = (lt.isBoolean() && rt.isBoolean())
                || (ansi && (lt.isStringType() || rt.isStringType()));
        if (wrongType) {
            String required;
            switch (node.getOp()) {
                case ADD:
                case SUBTRACT:
                    required = UNARY_MINUS_TYPES;
                    break;
                case DIVIDE:
                    required = "(\"DOUBLE\" or \"DECIMAL\")";
                    break;
                case INT_DIVIDE:
                    // not measured: IntegralDivide's input type is TypeCollection(LongType, DecimalType)
                    required = "(\"BIGINT\" or \"DECIMAL\")";
                    break;
                default:
                    required = "\"NUMERIC\"";
                    break;
            }
            return new SemanticException("[DATATYPE_MISMATCH.BINARY_OP_WRONG_TYPE] Cannot resolve \"%s\" due to data "
                    + "type mismatch: the binary operator requires the input type %s, not \"BOOLEAN\".", sqlOf(node),
                    required);
        }
        return new SemanticException("[DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES] Cannot resolve \"%s\" due to data "
                + "type mismatch: the left and right operands of the binary operator have incompatible types "
                + "(\"%s\" and \"%s\").", sqlOf(node), arithmeticOperandTypeName(node, left),
                arithmeticOperandTypeName(node, right));
    }

    /** The type name of an arithmetic operand in Spark's message: the type after Spark's operand promotion. */
    private static String arithmeticOperandTypeName(ArithmeticExpr node, Expr operand) {
        Type type = operand.getType();
        if (type.isStringType()) {
            // StringPromotionTypeCoercion casts a string operand to DOUBLE first (b18_rej_bool_str)
            return "DOUBLE";
        }
        if (isIntegral(type)) {
            return node.getOp() == ArithmeticExpr.Operator.INT_DIVIDE ? "BIGINT"
                    : sparkTypeName(sparkIntegralType(operand));
        }
        return sparkTypeName(type);
    }

    // -------------------------------------------------- numeric arithmetic (T3) -----------------------------------

    private static boolean isIntegral(Type type) {
        return type.isTinyint() || type.isSmallint() || type.isInt() || type.isBigint();
    }

    /** A numeric type Spark has: LARGEINT, DECIMAL256 and DECIMALV2 do not. */
    private static boolean isSparkNumeric(Type type) {
        if (type == null || !type.isValid() || type.isLargeint() || type.isDecimal256() || type.isDecimalV2()) {
            return false;
        }
        return isIntegral(type) || type.isFloatingPointType() || type.isDecimalV3()
                || type.isStringType() || type.isNull();
    }

    /**
     * The Spark type of an integral operand: a bare integer literal is an INT in Spark (BIGINT when it does not
     * fit), any other expression keeps its own type. A literal that already has a narrow type keeps it: it carries
     * the type of a {@code CAST} or of a suffixed literal (a folded {@code cast(127 as tinyint)} is a TINYINT, so
     * {@code cast(127 as tinyint) + cast(1 as tinyint)} has to stay a TINYINT sum, out-t3-35-false.txt line 7).
     * A folded constant expression keeps its type as well: {@code cast(5 as bigint) + 1} is a BIGINT sum although
     * the folded value fits an INT, because Spark types the CAST expression, not the literal it folds to.
     */
    private static Type sparkIntegralType(Expr expr) {
        Type declared = expr.getType();
        if (declared != null && (declared.isTinyint() || declared.isSmallint())) {
            return declared;
        }
        if (isFoldedConstant(expr)) {
            return declared;
        }
        Long constant = constInt(expr);
        if (constant != null) {
            return constant >= Integer.MIN_VALUE && constant <= Integer.MAX_VALUE
                    ? IntegerType.INT : IntegerType.BIGINT;
        }
        return declared;
    }

    private static int integralWidth(Type type) {
        if (type.isBigint()) {
            return 4;
        }
        if (type.isInt()) {
            return 3;
        }
        if (type.isSmallint()) {
            return 2;
        }
        return 1;
    }

    private static Type widerIntegral(Type a, Type b) {
        return integralWidth(a) >= integralWidth(b) ? a : b;
    }

    private static boolean fitsIntegral(long value, Type type) {
        if (type.isTinyint()) {
            return value >= Byte.MIN_VALUE && value <= Byte.MAX_VALUE;
        }
        if (type.isSmallint()) {
            return value >= Short.MIN_VALUE && value <= Short.MAX_VALUE;
        }
        if (type.isInt()) {
            return value >= Integer.MIN_VALUE && value <= Integer.MAX_VALUE;
        }
        return true;
    }

    /** The low bits of the value that the integral type keeps: Spark's non ANSI integer cast wraps. */
    private static long wrapIntegral(long value, Type type) {
        if (type.isTinyint()) {
            return (byte) value;
        }
        if (type.isSmallint()) {
            return (short) value;
        }
        if (type.isInt()) {
            return (int) value;
        }
        return value;
    }

    private static long integralMin(Type type) {
        if (type.isTinyint()) {
            return Byte.MIN_VALUE;
        }
        if (type.isSmallint()) {
            return Short.MIN_VALUE;
        }
        if (type.isInt()) {
            return Integer.MIN_VALUE;
        }
        return Long.MIN_VALUE;
    }

    private static long integralMax(Type type) {
        if (type.isTinyint()) {
            return Byte.MAX_VALUE;
        }
        if (type.isSmallint()) {
            return Short.MAX_VALUE;
        }
        if (type.isInt()) {
            return Integer.MAX_VALUE;
        }
        return Long.MAX_VALUE;
    }

    /**
     * The analysis time fold of a Spark {@code + - *} whose two operands are integer constants (batch3-T3), with the
     * rule of {@code binary_integral_arithmetic} in the backend. LEGACY wraps, so {@code 2147483647 + 1} is the INT
     * -2147483648 and {@code cast(127 as tinyint) + cast(1 as tinyint)} is the TINYINT -128
     * (out-t3-35-false.txt lines 1 and 7), and the constant is computed with the same Java width. ANSI raises
     * ARITHMETIC_OVERFLOW (out-t3-35-true.txt line 2, the ANSI output has a one line header), so an overflow keeps
     * the spark_add call and the backend raises. TRY returns NULL for the same overflow in either mode
     * ({@code try_add(2147483647, 1)} is NULL, fresh Spark 3.5.2/4.2.0 probe, /tmp/n9probe/out-n9b-*-ansi-*.txt
     * line 2), so the fold is the typed NULL. The folded literal is the same constant Spark's own optimizer
     * computes, so predicate constant-ization and range partition pruning still run.
     */
    private static Expr foldIntegralArithmetic(ArithmeticExpr.Operator op, long left, long right, Type result,
                                               boolean ansi, boolean tryArithmetic, Context ctx) {
        if (tryArithmetic) {
            Long exact = exactIntegral(op, left, right);
            if (exact == null || !fitsIntegral(exact, result)) {
                return typedNull(result, ctx);
            }
            return new IntLiteral(exact, result).asFoldedConstant();
        }
        if (!ansi) {
            long raw = op == ArithmeticExpr.Operator.ADD ? left + right
                    : op == ArithmeticExpr.Operator.SUBTRACT ? left - right : left * right;
            return new IntLiteral(wrapIntegral(raw, result), result).asFoldedConstant();
        }
        Long exact = exactIntegral(op, left, right);
        return exact != null && fitsIntegral(exact, result)
                ? new IntLiteral(exact, result).asFoldedConstant() : null;
    }

    /** The exact integral result, or null when it does not fit a long (only a BIGINT result can overflow there). */
    private static Long exactIntegral(ArithmeticExpr.Operator op, long left, long right) {
        try {
            switch (op) {
                case ADD:
                    return Math.addExact(left, right);
                case SUBTRACT:
                    return Math.subtractExact(left, right);
                case MULTIPLY:
                    return Math.multiplyExact(left, right);
                default:
                    return null;
            }
        } catch (ArithmeticException overflow) {
            return null;
        }
    }

    /** An analyzed copy of the cast, or the argument itself when it already has the type. */
    private static Expr castTo(Type type, Expr expr, Context ctx) {
        Type source = expr.getType();
        if (source != null && source.equals(type)) {
            return expr;
        }
        Expr casted = cast(type, expr);
        ctx.analyze(casted);
        return casted;
    }

    /** A call whose arguments are analyzed already; it is analyzed here and returned as the replacement. */
    private static FunctionCallExpr analyzedCall(String name, List<Expr> args, Context ctx) {
        FunctionCallExpr call = fn(name, args);
        ctx.analyze(call);
        return call;
    }

    private static Expr rewriteNumericArithmetic(ArithmeticExpr node, Expr left, Expr right, Context ctx) {
        Type lt = left.getType();
        Type rt = right.getType();
        if (!isSparkNumeric(lt) || !isSparkNumeric(rt)) {
            return null;
        }
        switch (node.getOp()) {
            case ADD:
            case SUBTRACT:
            case MULTIPLY:
                return rewriteAddSubtractMultiply(node, left, right, ctx);
            case DIVIDE:
                return rewriteDivide(node, left, right, ctx);
            case INT_DIVIDE:
                return rewriteIntDivide(node, left, right, ctx);
            case MOD:
                return rewriteRemainder(node, left, right, ctx);
            default:
                return null;
        }
    }

    /**
     * Spark's {@code + - *} of two integral operands keeps the wider operand type instead of widening to BIGINT
     * ({@code typeof(2147483647 + 1)} is {@code int}). The literal typing is Spark's: a bare integer literal is an
     * INT (a BIGINT when it does not fit). A DECIMAL operand next to another DECIMAL or an integral one keeps the
     * native operator, wrapped by the ANSI/TRY check (contract section 4): Spark promotes the integral side to
     * DECIMAL first (DecimalPrecision.nondecimalAndDecimal). A floating point or string operand next to a DECIMAL
     * keeps the existing promotion path (Spark's nondecimalAndDecimal returns a DOUBLE).
     */
    private static Expr rewriteAddSubtractMultiply(ArithmeticExpr node, Expr left, Expr right, Context ctx) {
        Type lt = left.getType();
        Type rt = right.getType();
        if (lt.isDecimalV3() || rt.isDecimalV3()) {
            return rewriteDecimalArithmetic(node, left, right, ctx);
        }
        if (isSparkFloatArithmetic(lt, rt, ctx.semantics().ansi())) {
            return rewriteFloatArithmetic(node, left, right, ctx);
        }
        if (!isIntegral(lt) || !isIntegral(rt)) {
            return null;
        }
        Type result = widerIntegral(sparkIntegralType(left), sparkIntegralType(right));
        Long leftValue = constInt(left);
        Long rightValue = constInt(right);
        if (leftValue != null && rightValue != null) {
            Expr folded = foldIntegralArithmetic(node.getOp(), leftValue, rightValue, result,
                    ctx.semantics().ansi(), node.isDialectTryArithmetic(), ctx);
            if (folded != null) {
                return folded;
            }
        }
        String name;
        switch (node.getOp()) {
            case ADD:
                name = FunctionSet.SPARK_ADD;
                break;
            case SUBTRACT:
                name = FunctionSet.SPARK_SUBTRACT;
                break;
            default:
                name = FunctionSet.SPARK_MULTIPLY;
                break;
        }
        Expr lhs = castTo(result, left, ctx);
        Expr rhs = castTo(result, right, ctx);
        return analyzedCall(name, Lists.newArrayList(lhs, rhs, arithmeticEvalMode(node, ctx)), ctx);
    }

    /**
     * Batch 18 (M3/S1): whether Spark's {@code + - *} (and {@code %}) of the operand types is a FLOAT operation: a FLOAT
     * with a FLOAT or a NULL in both modes, a FLOAT with an integral operand without ANSI only (the ANSI wider type of
     * an integral and a FLOAT is DOUBLE, AnsiTypeCoercion; b18_fl_types and b18_fl_types_more: c_float + 1 is float in
     * LEGACY, double in ANSI). A DOUBLE, DECIMAL or string operand makes it a DOUBLE operation, as before.
     */
    private static boolean isSparkFloatArithmetic(Type lt, Type rt, boolean ansi) {
        if (!lt.isFloat() && !rt.isFloat()) {
            return false;
        }
        Type other = lt.isFloat() ? rt : lt;
        return other.isFloat() || other.isNull() || (!ansi && isIntegral(other));
    }

    /**
     * Batch 18 (M3/S1): Spark's FLOAT {@code + - *}. The native operator widens a FLOAT to DOUBLE and returns the
     * DOUBLE ({@code c_float + 1} of the FLOAT maximum was 3.4028234663852886E38 where Spark has 3.4028235E38, and
     * {@code c_float * 2} a finite DOUBLE where Spark overflows to Infinity: b18_fl_max). The operands are converted
     * as Spark converts them (an integral operand to FLOAT first, which rounds a large value), the operation runs on
     * their exact DOUBLE values and spark_double_to_float narrows the result with Java's rule. For + - * of two FLOAT
     * values the DOUBLE result rounded to FLOAT is the FLOAT result (53 >= 2 * 24 + 2 bits), so the value is Spark's
     * bit for bit; the native multiplication keeps its +0.0 for a zero product (audit-b16.md 4.1). The native
     * CAST(DOUBLE AS FLOAT) cannot do the narrowing: it is NULL for an infinity and outside the FLOAT range.
     */
    private static Expr rewriteFloatArithmetic(ArithmeticExpr node, Expr left, Expr right, Context ctx) {
        Expr lhs = storedCastTo(FloatType.DOUBLE, storedCastTo(FloatType.FLOAT, left, ctx), ctx);
        Expr rhs = storedCastTo(FloatType.DOUBLE, storedCastTo(FloatType.FLOAT, right, ctx), ctx);
        ArithmeticExpr operation = new ArithmeticExpr(node.getOp(), lhs, rhs);
        ctx.analyze(operation);
        return analyzedCall(FunctionSet.SPARK_DOUBLE_TO_FLOAT, Lists.newArrayList(operation), ctx);
    }

    /**
     * Spark's {@code /}: a DOUBLE division for every non-DECIMAL operand, so the operands are converted with the
     * Spark string cast; a DECIMAL divided by a DECIMAL or an integral operand keeps the native DECIMAL division,
     * wrapped by the ANSI/TRY check (contract section 4). A floating point operand next to a DECIMAL makes the
     * division a DOUBLE division in Spark as well, so it keeps the spark_divide path.
     */
    private static Expr rewriteDivide(ArithmeticExpr node, Expr left, Expr right, Context ctx) {
        Type lt = left.getType();
        Type rt = right.getType();
        if ((lt.isDecimalV3() || rt.isDecimalV3()) && !lt.isDecimal256() && !rt.isDecimal256()
                && decimalOperandType(left) != null && decimalOperandType(right) != null) {
            return rewriteDecimalArithmetic(node, left, right, ctx);
        }
        if (lt.isNull() && rt.isNull()) {
            return null;
        }
        if (ctx.semantics().ansi() && (lt.isStringType() || rt.isStringType())) {
            // Batch 29 (audit-b29.md section 13): AnsiStringPromotionTypeCoercion promotes a string operand of / as
            // it does for + - * %: with an integral operand both sides become BIGINT ('1.5' / 2 raises
            // CAST_INVALID_INPUT for BIGINT, '3' / 2 is 1.5), with a fractional or DECIMAL one DOUBLE; two strings or
            // a string and a NULL have no numeric promotion and the analysis fails. Measured on 3.5.2 and 4.2.0.
            Optional<Type> promoted = SparkTypeCoercion.arithmetic(lt, rt, true);
            if (promoted.isEmpty()) {
                throw new SemanticException("[DATATYPE_MISMATCH.BINARY_OP_WRONG_TYPE] Cannot resolve \"%s\" due to "
                        + "data type mismatch: the binary operator requires the input type (\"DOUBLE\" or "
                        + "\"DECIMAL\"), not \"STRING\".", sqlOf(node));
            }
            left = promoteArithmeticOperand(node, left, promoted.get(), ctx);
            right = promoteArithmeticOperand(node, right, promoted.get(), ctx);
        }
        Expr lhs = toDouble(left, ctx);
        Expr rhs = toDouble(right, ctx);
        return analyzedCall(FunctionSet.SPARK_DIVIDE,
                Lists.newArrayList(lhs, rhs, arithmeticEvalMode(node, ctx)), ctx);
    }

    /**
     * The Spark operand promotion of an arithmetic operand. In a TRY form (try_add, try_divide, ...) with ANSI on,
     * Spark evaluates the promotion inside TryEval, so a string that is not a number of the promoted type gives NULL
     * instead of CAST_INVALID_INPUT ({@link SparkTypeCoercion#tryCastTo}); otherwise the cast of the session's mode.
     */
    private static Expr promoteArithmeticOperand(ArithmeticExpr node, Expr operand, Type target, Context ctx) {
        boolean ansi = ctx.semantics().ansi();
        Expr converted = ansi && node.isDialectTryArithmetic()
                ? SparkTypeCoercion.tryCastTo(operand, target)
                : SparkTypeCoercion.castTo(operand, target, ansi);
        if (converted != operand) {
            ctx.analyze(converted);
        }
        return converted;
    }

    private static Expr toDouble(Expr expr, Context ctx) {
        Expr converted = SparkTypeCoercion.castTo(expr, FloatType.DOUBLE, ctx.semantics().ansi());
        if (converted != expr) {
            ctx.analyze(converted);
        }
        return converted;
    }

    /**
     * Spark's {@code div}: the integral operands are cast to BIGINT and the result is BIGINT (IntegralDivide's
     * input type is LongType). The casts are the explicit Spark conversion of the batch 2 coercion, so a view
     * keeps them (SparkTypeCoercion.castTo; the native arithmetic widening uses the implicit cast of the
     * StarRocks rule instead). A DECIMAL or floating point operand keeps the native operator.
     */
    private static Expr rewriteIntDivide(ArithmeticExpr node, Expr left, Expr right, Context ctx) {
        if ((left.getType().isDecimalV3() || right.getType().isDecimalV3()) && !left.getType().isDecimal256()
                && !right.getType().isDecimal256() && decimalOperandType(left) != null
                && decimalOperandType(right) != null) {
            return rewriteDecimalIntDivide(left, right, ctx);
        }
        if (!isIntegral(left.getType()) || !isIntegral(right.getType())) {
            return null;
        }
        Expr lhs = SparkTypeCoercion.castTo(left, IntegerType.BIGINT, ctx.semantics().ansi());
        Expr rhs = SparkTypeCoercion.castTo(right, IntegerType.BIGINT, ctx.semantics().ansi());
        if (lhs != left) {
            ctx.analyze(lhs);
        }
        if (rhs != right) {
            ctx.analyze(rhs);
        }
        return analyzedCall(FunctionSet.SPARK_INT_DIVIDE,
                Lists.newArrayList(lhs, rhs, arithmeticEvalMode(node, ctx)), ctx);
    }

    /**
     * Batch 31 P31-81 (R5 postgreSQL/numeric 560..566): Spark's {@code div} of a DECIMAL (IntegralDivide, 3.5.2 and
     * 4.2.0) is the exact quotient truncated toward zero, as a BIGINT: {@code div(999999999999999999999, 10^21)} is 0.
     * The native operator computes it in DOUBLE (1 there). {@code a - a % b} is a multiple of {@code b}, so the Spark
     * DECIMAL division of it by {@code b} is the exact quotient. A zero divisor: the remainder takes 1 instead, and the
     * division raises DIVIDE_BY_ZERO with ANSI and gives NULL without, as Spark's div does.
     */
    private static Expr rewriteDecimalIntDivide(Expr left, Expr right, Context ctx) {
        Expr zero = analyzedComparison(BinaryType.EQ, ctx.copyOf(right), new IntLiteral(0), ctx);
        Expr divisor = analyzedCall("if", Lists.newArrayList(zero, new IntLiteral(1), ctx.copyOf(right)), ctx);
        Expr remainder = analyzedNumericArith(ArithmeticExpr.Operator.MOD, ctx.copyOf(left), divisor, ctx);
        Expr multiple = analyzedNumericArith(ArithmeticExpr.Operator.SUBTRACT, left, remainder, ctx);
        Expr quotient = analyzedNumericArith(ArithmeticExpr.Operator.DIVIDE, multiple, right, ctx);
        return castTo(IntegerType.BIGINT, quotient, ctx);
    }

    /** The Spark arithmetic of two analyzed operands (rewriteNumericArithmetic), or the native one. */
    private static Expr analyzedNumericArith(ArithmeticExpr.Operator op, Expr left, Expr right, Context ctx) {
        ArithmeticExpr arithmetic = new ArithmeticExpr(op, left, right);
        Expr rewritten = rewriteNumericArithmetic(arithmetic, left, right, ctx);
        if (rewritten != null) {
            return rewritten;
        }
        ctx.analyze(arithmetic);
        return arithmetic;
    }

    /**
     * Spark's {@code %}: the integral operands keep the wider integral type, a string operand follows the Spark
     * promotion (BIGINT next to an integral in ANSI, DOUBLE in LEGACY), a floating point operand makes the result
     * FLOAT or DOUBLE, and two DECIMAL operands (or a DECIMAL next to an integral one) run through the backend's
     * Spark remainder at DECIMAL128 (contract section 4).
     */
    private static Expr rewriteRemainder(ArithmeticExpr node, Expr left, Expr right, Context ctx) {
        Type lt = left.getType();
        Type rt = right.getType();
        if (lt.isDecimalV3() || rt.isDecimalV3()) {
            return rewriteDecimalRemainder(node, left, right, ctx);
        }
        if (lt.isNull() && rt.isNull()) {
            return null;
        }
        Expr lhs;
        Expr rhs;
        if (isIntegral(lt) && isIntegral(rt)) {
            Type result = widerIntegral(sparkIntegralType(left), sparkIntegralType(right));
            lhs = castTo(result, left, ctx);
            rhs = castTo(result, right, ctx);
        } else if (lt.isStringType() || rt.isStringType()) {
            // Spark's operand promotion for a string: ANSI promotes a string with an integral to BIGINT
            // (AnsiStringPromotionTypeCoercion.findWiderTypeForString) where LEGACY uses DOUBLE
            // (StringPromotionTypeCoercion). A string paired with a type that has no numeric promotion (a
            // string, a BOOLEAN or a NULL in ANSI) leaves the operator to the analyzer, which raises the
            // Spark data type error; casting both to DOUBLE here would silently accept it.
            Optional<Type> promoted = SparkTypeCoercion.arithmetic(lt, rt, ctx.semantics().ansi());
            if (promoted.isEmpty()) {
                return null;
            }
            Type result = promoted.get();
            // try_mod (4.2) promotes inside TryEval: a malformed string is NULL (batch 29, audit-b29.md section 13)
            lhs = promoteArithmeticOperand(node, left, result, ctx);
            rhs = promoteArithmeticOperand(node, right, result, ctx);
        } else {
            // batch 18 (M3/S1): a FLOAT with an integral operand is a DOUBLE remainder in ANSI (b18_fl_mod_types)
            boolean ansiFloatWithIntegral = ctx.semantics().ansi() && (lt.isFloat() || rt.isFloat())
                    && (isIntegral(lt) || isIntegral(rt));
            Type result = lt.isDouble() || rt.isDouble() || ansiFloatWithIntegral ? FloatType.DOUBLE : FloatType.FLOAT;
            lhs = SparkTypeCoercion.castTo(left, result, ctx.semantics().ansi());
            rhs = SparkTypeCoercion.castTo(right, result, ctx.semantics().ansi());
            if (lhs != left) {
                ctx.analyze(lhs);
            }
            if (rhs != right) {
                ctx.analyze(rhs);
            }
        }
        return analyzedCall(FunctionSet.SPARK_REMAINDER,
                Lists.newArrayList(lhs, rhs, arithmeticEvalMode(node, ctx)), ctx);
    }

    private static IntLiteral arithmeticEvalMode(ArithmeticExpr node, Context ctx) {
        return evalMode(ctx.semantics(), node.isDialectTryArithmetic());
    }

    /**
     * The DECIMAL {@code + - * /} of Spark, with Spark's result type ({@link #decimalArithmeticResult}). An integral
     * operand is promoted to DECIMAL first, with Spark's operand type (DecimalPrecision.nondecimalAndDecimal: the
     * literal's own digits, otherwise DecimalType.forType), so {@code decimal(38,0) + 1} is a DECIMAL add of
     * decimal(38,0) and decimal(1,0). A floating point, string or NULL operand has no DECIMAL promotion: the caller
     * keeps its existing path.
     *
     * <p>There are two shapes:
     * <ul>
     *   <li>{@code + - *} whose exact result fits 38 digits (no precision adjustment): the native operator stays,
     *   wrapped in spark_decimal_check so the backend can tell an overflow from a NULL input (contract section 4).
     *   The check is wrapped in every mode, LEGACY included: Spark's non ANSI arithmetic also returns NULL on an
     *   overflow, and the StarRocks native operator does not. ({@code decimal(38,0) + 1}, measured NULL in
     *   Spark 3.5.2/4.2.0 with ansi=false, tools/spark-compat/diff/results/spark_LEGACY.jsonl line 146, has an
     *   exact result of 39 digits and takes the second shape.)</li>
     *   <li>{@code /}, and {@code + - *} whose exact result needs more than 38 digits: the backend computes the
     *   exact value in 256 bits and rounds it HALF_UP to the adjusted result scale
     *   (spark_decimal_add/subtract/multiply/divide). The native operator cannot do this: it works at the
     *   unadjusted scale in 128 bits, so {@code decimal(38,10) * decimal(38,10)} overflowed for any value above
     *   1e18, and the native division keeps fewer fractional digits than Spark
     *   ({@code decimal(10,2) / decimal(10,2)} is a decimal(23,13) in Spark, 0.3333333333333, where the native
     *   quotient has 8 digits).</li>
     * </ul>
     * The mode is the statement's (LEGACY 0, ANSI 1, TRY 2), so only ANSI raises.
     */
    private static Expr rewriteDecimalArithmetic(ArithmeticExpr node, Expr left, Expr right, Context ctx) {
        Type leftRaw = left.getType();
        Type rightRaw = right.getType();
        if ((leftRaw.isDecimalV3() && leftRaw.isDecimal256())
                || (rightRaw.isDecimalV3() && rightRaw.isDecimal256())) {
            return null;
        }
        ScalarType leftType = decimalOperandType(left);
        ScalarType rightType = decimalOperandType(right);
        if (leftType == null || rightType == null) {
            return null;
        }
        ScalarType resultType = decimalArithmeticResult(node.getOp(), leftType, rightType);
        if (resultType == null) {
            return null;
        }
        // An operand with a subquery takes the second shape as well: the first shape copies the operands into the
        // check, and every copy of a scalar subquery is planned as a subquery of its own (spark-sql-perf q6, q23a,
        // q23b, q44: 1.2 * (select avg(...) ...) joined the decorrelated aggregate twice). Without an adjustment the
        // exact result has the Spark result type, so spark_decimal_<op> gives the value of the native operator and
        // the same NULL or error out of range (audit-plan-impact.md).
        if (node.getOp() == ArithmeticExpr.Operator.DIVIDE
                || decimalArithmeticNeedsAdjustment(node.getOp(), leftType, rightType)
                || containsSubquery(left) || containsSubquery(right)) {
            return sparkDecimalFunction(node, left, right, leftType, rightType, resultType, ctx);
        }
        // The casts of this shape carry the Spark types (the operands widened to DECIMAL128, the Spark result
        // precision of the native result, the Spark node type of the check): they are explicit, so a view or a
        // materialized view stores them and its definition analyzed again has the same types (batch 7, R3; an
        // implicit cast is left out of the stored SQL, and v * w of DECIMAL(7,2) and DECIMAL(5,0) read back as the
        // native decimal(12,2) instead of Spark's decimal(13,2)).
        Expr leftNative = storedCastTo(decimal128(leftType), ctx.copyOf(left), ctx);
        Expr rightNative = storedCastTo(decimal128(rightType), ctx.copyOf(right), ctx);
        ArithmeticExpr nativeOp = new ArithmeticExpr(node.getOp(), leftNative, rightNative);
        ctx.analyze(nativeOp);
        Expr value = storedCastTo(TypeFactory.createDecimalV3Type(PrimitiveType.DECIMAL128,
                resultType.getScalarPrecision(), resultType.getScalarScale()), nativeOp, ctx);
        Expr leftCheck = ctx.copyOf(leftNative);
        Expr rightCheck = ctx.copyOf(rightNative);
        FunctionCallExpr call = fn(FunctionSet.SPARK_DECIMAL_CHECK, Lists.newArrayList(value, leftCheck, rightCheck,
                arithmeticEvalMode(node, ctx)));
        // The check returns the DECIMAL128(p_res, s_res) of the wrapped arithmetic result (the analyzer branch
        // sets it from the first argument); the native Spark node type is the narrower DECIMAL32/64, so cast the
        // call back outside to keep the statement type.
        ctx.analyze(call);
        return storedCastTo(resultType, call, ctx);
    }

    /**
     * {@link #castTo}, and a literal that already has the type is cast as well: a view stores the StarRocks SQL of
     * the call, where a literal is printed without its type and read back with the native one ({@code 0.1D} is the
     * DECIMAL 0.1, the Spark INT {@code 2} a TINYINT), so {@code format_number(0.1D, 2)} in a view bound the DECIMAL
     * overload with a TINYINT d that the backend refused (test_spark_b13_p0_functions on l1fix2, notes-b13 N9).
     */
    private static Expr storedTypedCastTo(Type type, Expr expr, Context ctx) {
        if (expr instanceof LiteralExpr && type.equals(expr.getType())) {
            CastExpr casted = cast(type, expr);
            ctx.analyze(casted);
            return casted;
        }
        return castTo(type, expr, ctx);
    }

    /** {@link #castTo}, with an explicit cast: the view SQL prints it (AST2StringVisitor leaves implicit ones out). */
    private static Expr storedCastTo(Type type, Expr expr, Context ctx) {
        Type source = expr.getType();
        if (source != null && source.equals(type)) {
            return expr;
        }
        CastExpr casted = cast(type, expr);
        casted.setImplicit(false);
        ctx.analyze(casted);
        return casted;
    }

    private static boolean containsSubquery(Expr expr) {
        List<Expr> subqueries = Lists.newArrayList();
        expr.collect(e -> e instanceof Subquery, subqueries);
        return !subqueries.isEmpty();
    }

    /**
     * {@code spark_decimal_<op>(left, right, eval_mode)}: each operand keeps its own precision and scale, widened
     * to DECIMAL128 so the signature has no wildcard decimal, and the Spark result type is pinned as the return
     * type (the registered one is a bare DECIMAL128), which is where the backend reads the result precision and
     * scale from.
     */
    private static Expr sparkDecimalFunction(ArithmeticExpr node, Expr left, Expr right, ScalarType leftType,
                                             ScalarType rightType, ScalarType resultType, Context ctx) {
        String name;
        switch (node.getOp()) {
            case ADD:
                name = FunctionSet.SPARK_DECIMAL_ADD;
                break;
            case SUBTRACT:
                name = FunctionSet.SPARK_DECIMAL_SUBTRACT;
                break;
            case MULTIPLY:
                name = FunctionSet.SPARK_DECIMAL_MULTIPLY;
                break;
            default:
                name = FunctionSet.SPARK_DECIMAL_DIVIDE;
                break;
        }
        Expr lhs = castTo(decimal128(leftType), left, ctx);
        Expr rhs = castTo(decimal128(rightType), right, ctx);
        FunctionCallExpr call = new FunctionCallExpr(name,
                Lists.newArrayList(lhs, rhs, arithmeticEvalMode(node, ctx)));
        call.setType(resultType);
        call.setDialectContext(ctx.semantics());
        call.setSparkPinnedReturnType(resultType);
        ctx.analyze(call);
        return call;
    }

    /**
     * The DECIMAL {@code %} of Spark: each operand keeps its own precision and scale, widened to DECIMAL128 so the
     * signature has no wildcard decimal; the backend computes the Remainder result
     * (scale max(s1, s2), precision min(p1 - s1, p2 - s2) + scale).
     */
    private static Expr rewriteDecimalRemainder(ArithmeticExpr node, Expr left, Expr right, Context ctx) {
        Type lt = left.getType();
        Type rt = right.getType();
        if ((lt.isDecimalV3() && lt.isDecimal256()) || (rt.isDecimalV3() && rt.isDecimal256())) {
            return null;
        }
        ScalarType leftType = decimalOperandType(left);
        ScalarType rightType = decimalOperandType(right);
        if (leftType == null || rightType == null) {
            return null;
        }
        Expr lhs = castTo(decimal128(leftType), left, ctx);
        Expr rhs = castTo(decimal128(rightType), right, ctx);
        return analyzedCall(FunctionSet.SPARK_REMAINDER,
                Lists.newArrayList(lhs, rhs, arithmeticEvalMode(node, ctx)), ctx);
    }

    private static ScalarType decimalOperandType(Expr expr) {
        Type type = expr.getType();
        if (type.isDecimalV3()) {
            ScalarType scalar = (ScalarType) type;
            return TypeFactory.createDecimalV3NarrowestType(scalar.getScalarPrecision(), scalar.getScalarScale());
        }
        if (isIntegral(type)) {
            Long constant = isFoldedConstant(expr) ? null : constInt(expr);
            if (constant != null) {
                int digits = BigInteger.valueOf(constant).abs().toString().length();
                return TypeFactory.createDecimalV3NarrowestType(Math.max(digits, 1), 0);
            }
            if (type.isTinyint()) {
                return TypeFactory.createDecimalV3NarrowestType(3, 0);
            }
            if (type.isSmallint()) {
                return TypeFactory.createDecimalV3NarrowestType(5, 0);
            }
            if (type.isInt()) {
                return TypeFactory.createDecimalV3NarrowestType(10, 0);
            }
            return TypeFactory.createDecimalV3NarrowestType(20, 0);
        }
        return null;
    }

    private static ScalarType decimal128(ScalarType type) {
        return TypeFactory.createDecimalV3Type(PrimitiveType.DECIMAL128,
                type.getScalarPrecision(), type.getScalarScale());
    }

    /** Spark's {@code DecimalType.MAX_PRECISION}. */
    private static final int SPARK_MAX_DECIMAL_PRECISION = 38;

    /** Spark's {@code DecimalType.MINIMUM_ADJUSTED_SCALE}. */
    private static final int SPARK_MINIMUM_ADJUSTED_SCALE = 6;

    /**
     * The precision and scale of the exact result of a DECIMAL {@code + - * /}, before the bound of 38 digits
     * (Add/Subtract/Multiply/Divide.resultDecimalType in arithmetic.scala, the same formulas in Spark 3.5.2 and
     * 4.2.0): ADD/SUBTRACT take the wider scale and the wider integer width plus one digit, MULTIPLY adds the
     * scales and the precisions plus one, DIVIDE is the SQL rule with at least 6 fractional digits. Package private
     * for the push down guard of SparkNativeDecimalAggregates, which needs the same exact type.
     *
     * @return {precision, scale}, or null for another operator
     */
    static int[] decimalArithmeticExact(ArithmeticExpr.Operator op, ScalarType left, ScalarType right) {
        int integer1 = left.getScalarPrecision() - left.getScalarScale();
        int integer2 = right.getScalarPrecision() - right.getScalarScale();
        int scale1 = left.getScalarScale();
        int scale2 = right.getScalarScale();
        int precision;
        int scale;
        switch (op) {
            case ADD:
            case SUBTRACT:
                scale = Math.max(scale1, scale2);
                precision = Math.max(integer1, integer2) + scale + 1;
                break;
            case MULTIPLY:
                scale = scale1 + scale2;
                precision = left.getScalarPrecision() + right.getScalarPrecision() + 1;
                break;
            case DIVIDE:
                scale = Math.max(SPARK_MINIMUM_ADJUSTED_SCALE, scale1 + right.getScalarPrecision() + 1);
                precision = integer1 + scale2 + scale;
                break;
            default:
                return null;
        }
        return new int[] {precision, scale};
    }

    /** Whether the exact result needs more than 38 digits, so that Spark gives up fractional digits. */
    private static boolean decimalArithmeticNeedsAdjustment(ArithmeticExpr.Operator op, ScalarType left,
                                                            ScalarType right) {
        int[] exact = decimalArithmeticExact(op, left, right);
        return exact != null && exact[0] > SPARK_MAX_DECIMAL_PRECISION;
    }

    /**
     * The Spark result type of a DECIMAL {@code + - * /}: the exact type of {@link #decimalArithmeticExact},
     * bounded by {@code DecimalType.adjustPrecisionScale}. The Spark default
     * ({@code spark.sql.decimalOperations.allowPrecisionLoss=true} in 3.5.2 and 4.2.0) keeps the integer digits
     * when the exact precision is above 38 and gives up fractional digits, down to 6 of them (or the exact scale
     * when that is smaller):
     * <pre>
     *   intDigits = precision - scale
     *   scale     = max(38 - intDigits, min(scale, 6))
     *   precision = 38
     * </pre>
     * {@code decimal(38,10) / decimal(38,10)}, {@code decimal(38,10) * decimal(38,10)} and
     * {@code decimal(38,2) + decimal(38,20)} are all decimal(38,6) (measured with typeof on Spark 3.5.2 and
     * 4.2.0). Cutting only the precision, as this method did before, left a scale of 38, 20 and 20: a type with
     * no room for the integer digits, so nearly every value overflowed it.
     */
    private static ScalarType decimalArithmeticResult(ArithmeticExpr.Operator op, ScalarType left,
                                                      ScalarType right) {
        int[] exact = decimalArithmeticExact(op, left, right);
        if (exact == null) {
            return null;
        }
        int precision = exact[0];
        int scale = exact[1];
        if (precision > SPARK_MAX_DECIMAL_PRECISION) {
            int integerDigits = precision - scale;
            int minimumScale = Math.min(scale, SPARK_MINIMUM_ADJUSTED_SCALE);
            scale = Math.max(SPARK_MAX_DECIMAL_PRECISION - integerDigits, minimumScale);
            precision = SPARK_MAX_DECIMAL_PRECISION;
        }
        return TypeFactory.createDecimalV3NarrowestType(precision, scale);
    }

    /**
     * Spark's unary minus on an integral operand keeps its type; the parser writes it as {@code (-1) * x}. A DATE
     * or a TIMESTAMP operand is rejected like Spark's {@code UnaryMinus} input types do (arithmetic.scala:46-53).
     * A constant operand folds with the same rule as the backend ({@code unary_integral_arithmetic}):
     * {@code -(-2147483648)} is the INT -2147483648 in LEGACY mode (out-t3-35-false.txt line 5) and keeps the
     * spark_negate call that raises ARITHMETIC_OVERFLOW in ANSI mode (out-t3-35-true.txt line 6).
     */
    private static Expr rewriteUnaryMinus(ArithmeticExpr node, Context ctx) {
        if (node.getChildren().size() != 2) {
            return null;
        }
        Expr operand = node.getChild(1);
        if (isDateOrTimestamp(operand.getType())) {
            // Spark's UnaryMinus takes a numeric or an interval operand (arithmetic.scala:46-53), so negating a
            // DATE or a TIMESTAMP fails the analysis; the StarRocks (-1) * date would silently compute a number.
            // Measured on Spark 3.5.2 and 4.2.0: [DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] Cannot resolve
            // "(- DATE '2026-01-01')" due to data type mismatch: Parameter 1 / The first parameter requires the
            // ("NUMERIC" or "INTERVAL DAY TO SECOND" or "INTERVAL YEAR TO MONTH" or "INTERVAL") type.
            throw parameterMismatch(node, 1,
                    "(\"NUMERIC\" or \"INTERVAL DAY TO SECOND\" or \"INTERVAL YEAR TO MONTH\" or \"INTERVAL\")",
                    operand, operand.getType(), ctx.semantics().isV42());
        }
        // batch 18 (M4): UnaryMinus takes no BOOLEAN (b18_rej_bool_neg; the native (-1) * b computes 0/-1)
        checkNumericOperand(node, "(- " + sqlOf(operand) + ")", operand, UNARY_MINUS_TYPES, ctx);
        if (operand.getType().isStringType() && !operand.isConstant()) {
            // batch 18 (S5): Spark casts the string to DOUBLE and negates it, so -('0') is -0.0 (b18_neg_str_col); the
            // native (-1) * CAST(s AS DOUBLE) of a 0 is +0.0 (MulOp, audit-b16.md 4.1). A constant string keeps the
            // product, which the planner folds with the IEEE sign (b18_neg_str_const).
            Expr asDouble = SparkTypeCoercion.castTo(operand, FloatType.DOUBLE, ctx.semantics().ansi());
            if (asDouble != operand) {
                ctx.analyze(asDouble);
            }
            return analyzedCall(FunctionSet.NEGATIVE, Lists.newArrayList(asDouble), ctx);
        }
        if (operand.getType().isFloat()) {
            // batch 18 (M3/S1): the negation of a FLOAT is a FLOAT in Spark (b18_fl_types), here the exact DOUBLE
            // negation narrowed back with Java's rule (spark_double_to_float); a constant keeps the folded product
            Expr negation;
            if (operand.isConstant()) {
                ArithmeticExpr product = new ArithmeticExpr(ArithmeticExpr.Operator.MULTIPLY, new IntLiteral(-1),
                        storedCastTo(FloatType.DOUBLE, operand, ctx));
                ctx.analyze(product);
                negation = product;
            } else {
                negation = analyzedCall(FunctionSet.NEGATIVE,
                        Lists.newArrayList(storedCastTo(FloatType.DOUBLE, operand, ctx)), ctx);
            }
            return analyzedCall(FunctionSet.SPARK_DOUBLE_TO_FLOAT, Lists.newArrayList(negation), ctx);
        }
        if (operand.getType().isDecimalV3() && !operand.getType().isDecimal256()) {
            // Spark's UnaryMinus keeps the DECIMAL type of its operand and never overflows; the parser's (-1) * v is
            // a native DECIMAL multiply of a wider type (decimal(16,2) for a decimal(7,2), measured in a Spark session
            // on f1fix; Spark: decimal(7,2), b8/spark-expected.md e8). The native negative() keeps the operand type,
            // also when a stored definition is analyzed again (batch 8, R1). A constant keeps the native multiply,
            // which the planner folds, cast back to the operand type.
            if (operand.isConstant()) {
                ArithmeticExpr product = new ArithmeticExpr(ArithmeticExpr.Operator.MULTIPLY, new IntLiteral(-1),
                        operand);
                ctx.analyze(product);
                return castTo(operand.getType(), product, ctx);
            }
            return analyzedCall(FunctionSet.NEGATIVE, Lists.newArrayList(operand), ctx);
        }
        if (operand.getType().isFloatingPointType() && !operand.isConstant()) {
            // Batch 16 (1.1): the native (-1) * x gives +0.0 for a zero x (ArithmeticBinaryOperator<MulOp> in
            // be/src/exprs/arithmetic_operation.h returns 0 when an operand is 0, also in its JIT code); Spark's
            // UnaryMinus negates, so -f of a 0.0 column is -0.0 (b16_nz_neg). The native negative() is -v, with
            // the DOUBLE result the native multiplication has (a FLOAT operand is widened, as before). A constant
            // keeps the (-1) * c the planner folds with the sign (ScalarOperatorFunctions.multiplyDouble is the
            // IEEE product). A FLOAT/DOUBLE product of a column keeps the native MulOp and its +0.0: the IEEE
            // spark_multiply of the first round cost 12.8% on a 288M row query (audit-b16.md 4.1).
            return analyzedCall(FunctionSet.NEGATIVE,
                    Lists.newArrayList(storedCastTo(FloatType.DOUBLE, operand, ctx)), ctx);
        }
        if (!isIntegral(operand.getType())) {
            return null;
        }
        Long value = constInt(operand);
        Type result = value == null ? sparkIntegralType(operand) : negateType(operand, value);
        if (value != null) {
            Expr folded = foldUnaryIntegral(value, result, false, ctx.semantics().ansi());
            if (folded != null) {
                return folded;
            }
        }
        Expr arg = castTo(result, operand, ctx);
        return analyzedCall(FunctionSet.SPARK_NEGATE,
                Lists.newArrayList(arg, evalMode(ctx.semantics(), false)), ctx);
    }

    /**
     * The type of {@code -x} for a constant operand. Spark's parser folds the minus sign into an integer literal
     * token and types the signed token by its value, so {@code -2147483648} is an INT although the token alone
     * (2147483648) is a BIGINT: measured on 3.5.2 and 4.2.0, {@code typeof(-2147483648)} is int and
     * out-t3-35-false.txt rows 2, 5 and 6 are INT rows. Only that narrowing happens here: a constant whose negation
     * stays outside the INT range keeps its BIGINT type, and a nested negation keeps the type of the already typed
     * child. A suffixed literal whose value fits the INT range ({@code -5L}) is typed by its value as well, so it
     * is an INT, not Spark's BIGINT (the literal does not keep the suffix, recorded as a separate gap). A folded
     * constant expression is not a literal token: {@code -cast(5 as bigint)} keeps the BIGINT of its operand.
     */
    private static Type negateType(Expr operand, long value) {
        Type type = sparkIntegralType(operand);
        if (type.isBigint() && operand instanceof IntLiteral && !isFoldedConstant(operand)
                && operand.getType() != null && operand.getType().isBigint()
                && fitsIntegral(-value, IntegerType.INT)) {
            return IntegerType.INT;
        }
        return type;
    }

    /**
     * The analysis time fold of a Spark {@code -x} or {@code abs(x)} of an integer constant, with the rule of the
     * backend ({@code unary_integral_arithmetic}): LEGACY wraps the result into the result type, ANSI raises
     * ARITHMETIC_OVERFLOW when it does not fit (the minimum value of the type is the only overflow of both), in
     * which case the call is kept so the backend raises. Measured on Spark 3.5.2 and 4.2.0:
     * {@code -(-2147483648)} and {@code abs(-2147483648)} are the INT -2147483648 in LEGACY mode
     * (out-t3-35-false.txt lines 5 and 6) and raise ARITHMETIC_OVERFLOW in ANSI mode (out-t3-35-true.txt lines
     * 6 and 7).
     *
     * @return the folded literal, or null when the backend has to compute (or raise on) the value
     */
    private static Expr foldUnaryIntegral(long value, Type result, boolean abs, boolean ansi) {
        if (ansi) {
            return value == integralMin(result)
                    ? null : new IntLiteral(abs ? Math.abs(value) : -value, result).asFoldedConstant();
        }
        long exact = abs ? Math.abs(value) : -value;
        return new IntLiteral(wrapIntegral(exact, result), result).asFoldedConstant();
    }

    /**
     * The fold of a {@code spark_abs}/{@code spark_negate} call whose argument is an integer constant, for the
     * analysis-time hook in {@code ExpressionAnalyzer}: the call cannot be replaced by a literal by renaming it in
     * place. The result type is the type of the analyzed argument, so the fold matches what the backend would
     * return.
     */
    public static Expr foldConstantUnaryFunction(FunctionCallExpr node) {
        String name = node.getFunctionName() == null ? "" : node.getFunctionName().toLowerCase(Locale.ROOT);
        boolean abs;
        if (FunctionSet.SPARK_ABS.equals(name)) {
            abs = true;
        } else if (FunctionSet.SPARK_NEGATE.equals(name)) {
            abs = false;
        } else {
            return null;
        }
        if (node.getChildren().size() != 2) {
            return null;
        }
        Long mode = constantIntegral(node.getChild(1));
        if (mode == null || mode == SparkEvalMode.TRY.code()) {
            return null;
        }
        Type result = node.getChild(0).getType();
        Long value = constantIntegral(node.getChild(0));
        if (value == null || result == null || !isIntegral(result)) {
            return null;
        }
        return foldUnaryIntegral(value, result, abs, mode == SparkEvalMode.ANSI.code());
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
        if (ctx.semantics().ansi() && ((isDateOrTimestamp(lt) && rt.isStringType())
                || (lt.isStringType() && isDateOrTimestamp(rt)))) {
            // batch 31 P31-64 (R3 P2-02, P2-05, P2-06): with ANSI the string is cast to the DATE or TIMESTAMP of the
            // other side and the difference is an interval (DATE '2001-10-01' - '2001-09-28' is 3 00:00:00, measured
            // on 3.5.2 and 4.2.0); without ANSI it stays the error of date_sub or of the operator
            throw intervalResult(node);
        }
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

    // batch 23 (notes-b18 N6): the expression as Spark prints it in an analysis error (bare column names, binary
    // operators in parentheses), see SparkErrorText
    private static String sqlOf(Expr expr) {
        return SparkErrorText.sql(expr);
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
        if (arg.getType() != null && arg.getType().isDatetime()) {
            // batch 31 P31-32: Spark writes a TIMESTAMP without the trailing zeros of its fraction
            return timestampString(arg, ctx);
        }
        String function = sparkToStringFunction(arg.getType());
        if (function == null) {
            return arg;
        }
        FunctionCallExpr rendered = fn(function, sparkToStringArgs(function, arg, ctx));
        ctx.analyze(rendered);
        return rendered;
    }

    /**
     * The STRING form of a Spark LIKE/RLIKE operand. Spark's {@code StringRegexExpression} extends
     * {@code ImplicitCastInputTypes} with {@code Seq(StringType, StringType)}, so a non string operand is
     * implicitly cast to STRING: {@code 'abc' like 1} compares {@code 'abc'} with {@code '1'} and is false
     * (measured ansi_an_74, tools/spark-compat/diff/results/spark_LEGACY_ansi.jsonl line 131) where StarRocks
     * rejects the integer operand. A BOOLEAN/DOUBLE/FLOAT is rendered by the Spark backend functions (Spark's
     * CAST to STRING), everything else by the Spark coercion.
     */
    public static Expr likeOperand(Expr operand, Context ctx) {
        if (operand.getType() == null || operand.getType().isStringType() || operand.getType().isNull()) {
            return operand;
        }
        if (sparkToStringFunction(operand.getType()) != null) {
            return sparkString(operand, ctx);
        }
        Expr converted = SparkTypeCoercion.castTo(operand, VarcharType.VARCHAR, ctx.semantics().ansi());
        if (converted != operand) {
            ctx.analyze(converted);
        }
        return converted;
    }

    /**
     * The lazy form of a Spark IN predicate whose list contains a conversion that can raise in ANSI mode.
     * Spark's {@code In.eval} evaluates the value once, then walks the list and returns true at the first match
     * (Spark 3.5.2 predicates.scala:488-508), so the items after the match are never evaluated: measured
     * {@code 1 in ('1','a')} is true with ANSI on even though the STRING to BIGINT cast of {@code 'a'} raises
     * (tools/spark-compat/diff/results/spark_LEGACY_ansi.jsonl line 76). A StarRocks InPredicate evaluates every
     * child, so the predicate becomes
     * <pre>CASE WHEN value IS NULL THEN NULL ELSE (value = item1 OR value = item2 ...) END</pre>
     * (the OR chain negated for NOT IN): the backend AND/OR stops at the first TRUE operand (T4,
     * compound_predicate.cpp) and keeps Spark's NULL result when no item matches but one of them is NULL.
     *
     * <p>Only an ANSI statement whose list holds a raising conversion needs the rewrite, and (batch 31) a list that
     * holds a constant computed by spark_cast_decimal; the plain predicate already matches Spark otherwise. A
     * nondeterministic value is left alone because the form repeats it, while
     * Spark evaluates it once.
     */
    public static Expr rewriteInPredicate(InPredicate node, Context ctx) {
        if (node.getChildren().size() < 2) {
            return null;
        }
        Expr value = node.getChild(0);
        List<Expr> subqueries = Lists.newArrayList();
        node.collect(expr -> expr instanceof Subquery, subqueries);
        if (!subqueries.isEmpty() || hasNondeterministicFunction(value)) {
            return null;
        }
        boolean raises = false;
        for (int i = 1; i < node.getChildren().size() && !raises && ctx.semantics().ansi(); i++) {
            raises = SparkRaisingFunctions.containsRaisingFunction(node.getChild(i));
        }
        // batch 31 P31-43 (R2 P2-03): a constant item computed by spark_cast_decimal (CAST(1 AS DECIMAL(10, 0)))
        // is not folded by the frontend and is not a constant for the backend IN predicate, which failed with
        // "VectorizedInPredicate value not const"; the OR form compares it like any other expression, in every ANSI
        // setting. The string conversions of constants (spark_string_to_*) are folded and keep the IN predicate.
        boolean computed = false;
        for (int i = 1; i < node.getChildren().size() && !computed; i++) {
            computed = isComputedConstant(node.getChild(i));
        }
        if (!raises && !computed) {
            return null;
        }
        SparkSemantics semantics = ctx.semantics();
        List<Expr> disjuncts = new ArrayList<>(node.getChildren().size() - 1);
        for (int i = 1; i < node.getChildren().size(); i++) {
            // batch 18 (M1): the Spark equality, so a NaN value finds a NaN item
            disjuncts.add(SparkFloatingComparisons.analyzedComparison(BinaryType.EQ, ctx.copyOf(value),
                    ctx.copyOf(node.getChild(i)), ctx));
        }
        // The comparisons are combined into a balanced OR tree, not a left deep chain: the operands keep their
        // order, so the evaluation is still left to right and stops at the first match like Spark's In.eval,
        // while the tree is only log2(n) deep. Every pass that walks the expression recursively (the lowering,
        // the optimizer rules, hashing a subtree) then costs n log n at most over the whole tree instead of the
        // n * n of a chain as deep as the list is long, and a long list cannot exhaust the stack.
        while (disjuncts.size() > 1) {
            List<Expr> pairs = new ArrayList<>((disjuncts.size() + 1) / 2);
            for (int i = 0; i + 1 < disjuncts.size(); i += 2) {
                CompoundPredicate disjunction = or(disjuncts.get(i), disjuncts.get(i + 1));
                disjunction.setDialectContext(semantics);
                ctx.analyze(disjunction);
                pairs.add(disjunction);
            }
            if (disjuncts.size() % 2 == 1) {
                pairs.add(disjuncts.get(disjuncts.size() - 1));
            }
            disjuncts = pairs;
        }
        Expr chain = disjuncts.get(0);
        if (node.isNotIn()) {
            CompoundPredicate negation = not(chain);
            negation.setDialectContext(semantics);
            ctx.analyze(negation);
            chain = negation;
        }
        IsNullPredicate valueIsNull = isNull(ctx.copyOf(value));
        ctx.analyze(valueIsNull);
        CaseExpr rewritten = new CaseExpr(null, Lists.newArrayList(new CaseWhenClause(valueIsNull,
                typedNull(BooleanType.BOOLEAN, ctx))), chain, node.getPos());
        rewritten.setDialectContext(semantics);
        ctx.analyze(rewritten);
        return rewritten;
    }

    /** A constant that the backend computes with spark_cast_decimal, see {@link #rewriteInPredicate}. */
    private static boolean isComputedConstant(Expr item) {
        if (item instanceof LiteralExpr || !item.isConstant()) {
            return false;
        }
        List<Expr> calls = Lists.newArrayList();
        item.collect(expr -> expr instanceof FunctionCallExpr call
                && FunctionSet.SPARK_CAST_DECIMAL.equalsIgnoreCase(call.getFunctionName()), calls);
        return !calls.isEmpty();
    }

    /** Whether the expression contains a function whose value differs between two evaluations. */
    static boolean hasNondeterministicFunction(Expr expression) {
        List<Expr> calls = Lists.newArrayList();
        expression.collect(expr -> expr instanceof FunctionCallExpr
                && ((FunctionCallExpr) expr).isNondeterministicBuiltinFnName(), calls);
        return !calls.isEmpty();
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
                // batch 18 (S10): the -1 is Spark's INT (b18_size_types: typeof(size(NULL)) is int); the literal typed by
                // its value made the whole call a TINYINT
                return replace(node, "ifnull", Lists.newArrayList(args.get(0), new IntLiteral(-1, IntegerType.INT)));
            }
            // ANSI mode turns legacy.sizeOfNull off, so size(NULL) is NULL (measured ansi_an_54 and ansi_err_35:
            // struct<size(NULL):int> with a NULL row in tools/spark-compat/diff/results/spark_LEGACY_ansi.jsonl
            // lines 111 and 166). The typed NULL keeps the statement type INT.
            return replace(node, FunctionSet.COALESCE, Lists.newArrayList(typedNull(IntegerType.INT, ctx)));
        }
        if (!type.isArrayType() && !type.isMapType()) {
            throw new SemanticException("size() needs an array or a map, got %s", type.toSql());
        }
        // batch 24 (audit-b24.md 13.14): the size of an array(...) constructor that Spark builds is cardinality, the
        // same backend function as array_length; the optimizer folds array_length of an array constructor to its
        // element count without evaluating the elements (FoldConstantsRule#constArrayLength), cardinality it keeps
        String length = type.isMapType() ? "map_size"
                : args.get(0) instanceof ArrayExpr ? FunctionSet.CARDINALITY : "array_length";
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
        if (ctx.semantics().ansi() && sparkPmodArgType(args.get(0)).isStringType()
                && sparkPmodArgType(args.get(1)).isStringType()) {
            // batch 31 P31-49 (R2 P1-13): with ANSI, Spark's coercion leaves two STRING operands alone and the
            // binary operator rejects them (pmod('1', '1'), 3.5.2 and 4.2.0); without ANSI both become DOUBLE (0.0)
            throw new SemanticException("[DATATYPE_MISMATCH.BINARY_OP_WRONG_TYPE] Cannot resolve \"pmod(%s, %s)\" "
                    + "due to data type mismatch: the binary operator requires the input type \"NUMERIC\", not "
                    + "\"STRING\".%s", sqlOf(args.get(0)), sqlOf(args.get(1)),
                    ctx.semantics().isV42() ? " SQLSTATE: 42K09" : "");
        }
        PmodPlan plan = sparkPmodPlan(args.get(0), args.get(1), ctx.semantics().ansi());
        if (plan == null) {
            return false;
        }
        // each argument appears exactly once: a non-deterministic argument is drawn once per row. The eval mode is
        // the trailing constant of the batch3 signature (contract section 2).
        Expr dividend = pmodOperand(args.get(0), plan.left, plan, ctx);
        Expr divisor = pmodOperand(args.get(1), plan.right, plan, ctx);
        return replace(node, FunctionSet.SPARK_PMOD,
                Lists.newArrayList(dividend, divisor, evalMode(ctx.semantics(), false)));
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
        // contract section 1: spark_conv(value, from_base, to_base, eval_mode). Spark's Conv input type is
        // (STRING, INT, INT): the number is cast to a string, and each radix is cast to TINYINT (the StarRocks
        // overload takes a TINYINT; a value outside it becomes NULL, which is Spark's 2..36 check as well).
        Expr number = args.get(0);
        if (!number.getType().isStringType()) {
            number = cast(VarcharType.VARCHAR, number);
            ctx.analyze(number);
        }
        Expr from = convRadix(args.get(1), ctx);
        Expr to = convRadix(args.get(2), ctx);
        return replace(node, FunctionSet.SPARK_CONV,
                Lists.newArrayList(number, from, to, evalMode(ctx.semantics(), false)));
    }

    private static Expr convRadix(Expr radix, Context ctx) {
        Expr casted = SparkTypeCoercion.castTo(radix, IntegerType.TINYINT, ctx.semantics().ansi());
        if (casted != radix) {
            ctx.analyze(casted);
        }
        return casted;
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
    private static PmodPlan sparkPmodPlan(Expr a, Expr b, boolean ansi) {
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
            // batch 18 (M3/S1): with ANSI a FLOAT and an integral operand widen to DOUBLE (AnsiTypeCoercion;
            // b18_fl_types_more: typeof(pmod(c_float, 2)) is float without ANSI, double with it)
            boolean ansiIntegral = ansi && (isIntegral(left) || isIntegral(right));
            return new PmodPlan(decimal || ansiIntegral || left.isDouble() || right.isDouble()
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
     * the default) and an integral expression becomes the decimal of its type. A folded constant is an expression
     * that only looks like a literal: Spark analyzed {@code cast(2 as tinyint)} as a TINYINT expression, so it is
     * decimal(3, 0), not decimal(1, 0); {@code pmod(tj, cast(2 as tinyint))} is decimal(6, 3) where
     * {@code pmod(tj, 2)} is decimal(4, 3) (Spark 3.5.2 measurements of the alignment test).
     */
    private static PmodDecimal sparkDecimalOperand(Expr arg) {
        Type type = arg.getType();
        if (type.isDecimalV3()) {
            ScalarType scalar = (ScalarType) type;
            return new PmodDecimal(scalar.getScalarPrecision(), scalar.getScalarScale());
        }
        if (arg instanceof IntLiteral && !((IntLiteral) arg).isFoldedConstant()) {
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
     * its target type, so a non-constant expression keeps its analyzed type, and so does the folded constant a
     * constant expression leaves behind ({@code pmod(cast(5 as bigint), 3)} is a BIGINT pmod).
     */
    private static Type sparkPmodArgType(Expr arg) {
        if (isFoldedConstant(arg)) {
            // a folded constant expression keeps the type Spark analyzed: cast(5 as bigint) is a BIGINT argument
            return arg.getType();
        }
        Long value = constInt(arg);
        if (value == null) {
            return arg.getType();
        }
        boolean fitsInt = value >= Integer.MIN_VALUE && value <= Integer.MAX_VALUE;
        return fitsInt ? IntegerType.INT : IntegerType.BIGINT;
    }

    /** The literal is the folded value of a constant expression, whose Spark type is its own type, not its digits. */
    private static boolean isFoldedConstant(Expr expr) {
        return expr instanceof IntLiteral && ((IntLiteral) expr).isFoldedConstant();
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
    private static boolean rewriteLength(FunctionCallExpr node, List<Expr> args, Context ctx) {
        if (args.size() != 1 || args.get(0).getType().isBinaryType()) {
            return false;
        }
        if (args.get(0).getType().isDatetime()) {
            // batch 31 P31-32: the length of the string Spark writes for the TIMESTAMP (length(TIMESTAMP
            // '1996-09-10 10:11:12.4') is 21)
            return replace(node, "char_length", Lists.newArrayList(timestampString(args.get(0), ctx)));
        }
        return replace(node, "char_length", args);
    }

    /**
     * The Spark string of a TIMESTAMP (or of the StarRocks string of one), analyzed: see
     * {@link SparkExpressionAnalysis#timestampString}.
     */
    private static Expr timestampString(Expr timestamp, Context ctx) {
        Expr text = timestamp.getType().isStringType() ? timestamp : castTo(VarcharType.VARCHAR, timestamp, ctx);
        return analyzedCall("regexp_replace", Lists.newArrayList(text,
                new StringLiteral(SparkExpressionAnalysis.TIMESTAMP_FRACTION_ZEROS), new StringLiteral("\\1")), ctx);
    }

    /**
     * Batch 31 P31-36 (R2 P0-14, P0-27..29): {@code spark_seconds_to_timestamp(x[, mode])}. A number is the seconds
     * since the epoch, with the fraction down to the microsecond and before 1970 too (Spark's SecondsToTimestamp and
     * the cast of a number to TIMESTAMP: timestamp_seconds(-1230219000), timestamp_seconds(1.23) is ...:01.23,
     * try_to_timestamp(1)); the native from_unixtime dropped the fraction and returned NULL before the epoch, and
     * the string conversion of a number was NULL. The value is the UTC wall time of the epoch plus the
     * microseconds {@code m = CAST(CAST(x AS DECIMAL(27, 9)) * 1000000 AS BIGINT)} (truncated as Spark's
     * {@code (x * 1000000).toLong}), added as days, seconds and microseconds because the native functions take an
     * INT (to_datetime and from_unixtime are NULL before 1970), and converted to the session time zone with
     * {@code convert_tz(..., '+00:00', current_timezone())}. Any other type keeps
     * {@code spark_string_to_timestamp(x, mode)};
     * the marker of timestamp_seconds has no mode and leaves the other types to the native resolution error.
     */
    private static boolean rewriteSecondsMarker(FunctionCallExpr node, List<Expr> args, Context ctx) {
        Expr value = args.get(0);
        Type type = value.getType();
        if (type.isNumericType() || (args.size() == 1 && (type.isStringType() || type.isNull()))) {
            if (args.size() == 1) {
                return replace(node, FunctionSet.COALESCE, Lists.newArrayList(timestampSeconds(value, ctx)));
            }
            boolean raises = args.get(1) instanceof IntLiteral mode && mode.getValue() == SparkEvalMode.ANSI.code();
            return replace(node, FunctionSet.COALESCE, Lists.newArrayList(numberToTimestamp(value, raises, ctx)));
        }
        if (args.size() == 1) {
            throw new SemanticException("[DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] Cannot resolve "
                    + "\"timestamp_seconds(%s)\" due to data type mismatch: %s requires the \"NUMERIC\" type, however "
                    + "\"%s\" has the type \"%s\".", sqlOf(value), parameterLabel(1, ctx.semantics().isV42()),
                    sqlOf(value), sparkTypeName(type));
        }
        return replace(node, "spark_string_to_timestamp", args);
    }

    /**
     * Batch 31 P31-42 (R2 P1-06): {@code spark_implicit_cast(x, type)}. Spark's ImplicitCastInputTypes converts a
     * STRING argument with its cast, so with ANSI a malformed string raises CAST_INVALID_INPUT
     * ({@code from_unixtime('aa')}, {@code next_day('aa', 'MO')}, {@code trunc('aa', 'MM')}; stringCastAndExpressions
     * of 4.2.0), where the StarRocks conversion gave NULL. Without ANSI the lenient Spark cast gives NULL as well.
     * Any other argument type is returned as it is, for the function's own resolution. The marker is replaced
     * before its visit (SparkDialectHooks#beforeVisit, {@link #implicitCastValue}); a marker visited without the
     * hooks becomes an identity coalesce of the value here.
     */
    private static boolean rewriteImplicitCast(FunctionCallExpr node, List<Expr> args, Context ctx) {
        return replace(node, FunctionSet.COALESCE, Lists.newArrayList(implicitCastValue(node, ctx)));
    }

    /** The value of an analyzed {@link #IMPLICIT_CAST_MARKER} call: Spark's cast of a STRING, anything else as is. */
    public static Expr implicitCastValue(FunctionCallExpr marker, Context ctx) {
        if (marker.getChildren().size() >= 2 && marker.getChild(1) instanceof StringLiteral listagg
                && listagg.getValue().startsWith(LISTAGG_INPUT)) {
            return listaggValue(marker, listagg.getValue().substring(LISTAGG_INPUT.length()), ctx);
        }
        if (marker.getChildren().size() != 2 || !(marker.getChild(1) instanceof StringLiteral name)) {
            throw new SemanticException("Spark implicit cast marker expects a value and a type name");
        }
        Expr value = marker.getChild(0);
        if (value.getType() == null || !value.getType().isStringType()) {
            return value;
        }
        Type target = switch (name.getValue()) {
            case "bigint" -> IntegerType.BIGINT;
            case "int" -> IntegerType.INT;
            case "date" -> DateType.DATE;
            default -> throw new SemanticException("Spark implicit cast marker: unknown type %s", name.getValue());
        };
        Expr converted = SparkTypeCoercion.castTo(value, target, ctx.semantics().ansi());
        if (converted != value) {
            ctx.analyze(converted);
        }
        return converted;
    }

    // the type name of the listagg marker, followed by the Spark text of the call ("listagg(c1, NULL)")
    private static final String LISTAGG_INPUT = "listagg:";

    /**
     * Batch 31 fix11 P31-85 (N41, R4 s42a listagg:39): the input of listagg/string_agg (SparkExprBuilder#listaggCall),
     * {@code spark_implicit_cast(x, 'listagg:<call>' [, order key])}. ListAgg takes a STRING or a BINARY: an ARRAY, MAP
     * or STRUCT is UNEXPECTED_INPUT_TYPE (Spark 4.2.0, ANSI on and off), where the cast to STRING of the dialect gave
     * {@code [a, b]}. With DISTINCT and an order key (P31-84) the value is the string of the key, which a FLOAT or
     * DOUBLE does not determine (0.0 and -0.0): MISMATCH_WITH_DISTINCT_INPUT_UNSAFE_CAST (ListAgg
     * #checkOrderValueDeterminism). A TIMESTAMP key is unsafe in Spark as well, a TIMESTAMP_NTZ one is not; the
     * dialect has one DATETIME type for both and accepts it. Anything else is the value itself.
     */
    private static Expr listaggValue(FunctionCallExpr marker, String call, Context ctx) {
        Expr value = marker.getChild(0);
        Type type = value.getType();
        if (type != null && type.isComplexType()) {
            throw new SemanticException("[DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] Cannot resolve \"%s\" due to data "
                    + "type mismatch: The first parameter requires the (\"STRING\" or \"BINARY\") type, however \"%s\" "
                    + "has the type \"%s\". SQLSTATE: 42K09", call, sqlOf(value), sparkTypeSql(type));
        }
        if (marker.getChildren().size() == 3 && marker.getChild(2).getType() != null
                && marker.getChild(2).getType().isFloatingPointType()) {
            String function = call.substring(0, call.indexOf('('));
            throw new SemanticException("[INVALID_WITHIN_GROUP_EXPRESSION.MISMATCH_WITH_DISTINCT_INPUT_UNSAFE_CAST] "
                    + "Invalid function `%s` with WITHIN GROUP. The function `%s` with DISTINCT and WITHIN GROUP "
                    + "(ORDER BY) is not supported for \"%s\" input. Explicitly cast the input to \"STRING\" before "
                    + "passing it to both the function argument and ORDER BY expression. SQLSTATE: 42K0K", function,
                    function, sparkTypeName(marker.getChild(2).getType()));
        }
        return value;
    }

    /** The Spark text of a type in a data type mismatch, with the element types: ARRAY<STRING>, MAP<INT, INT>. */
    private static String sparkTypeSql(Type type) {
        if (type instanceof ArrayType array) {
            return "ARRAY<" + sparkTypeSql(array.getItemType()) + ">";
        }
        if (type instanceof MapType map) {
            return "MAP<" + sparkTypeSql(map.getKeyType()) + ", " + sparkTypeSql(map.getValueType()) + ">";
        }
        if (type instanceof StructType struct) {
            return "STRUCT<" + struct.getFields().stream()
                    .map(field -> field.getName() + ": " + sparkTypeSql(field.getType()))
                    .collect(Collectors.joining(", ")) + ">";
        }
        return sparkTypeName(type);
    }

    /** The listagg marker of {@link #listaggValue}; the order key is given with DISTINCT and WITHIN GROUP only. */
    public static Expr listaggInput(Expr value, String call, Expr distinctOrderKey) {
        List<Expr> args = Lists.newArrayList(value, new StringLiteral(LISTAGG_INPUT + call));
        if (distinctOrderKey != null) {
            args.add(distinctOrderKey);
        }
        return SparkExprs.sparkFn(IMPLICIT_CAST_MARKER, args, value.getPos());
    }

    /**
     * The marker of an implicit cast, see {@link #IMPLICIT_CAST_MARKER}; built by the parse time rules. A number,
     * NULL, DATE or TIMESTAMP literal needs no conversion and keeps its form (constant folding, view text).
     */
    public static Expr implicitCast(Expr value, String typeName) {
        if (value instanceof LiteralExpr && !(value instanceof StringLiteral)) {
            return value;
        }
        return SparkExprs.sparkFn(IMPLICIT_CAST_MARKER, Lists.newArrayList(value, new StringLiteral(typeName)),
                value.getPos());
    }

    /**
     * Batch 31 P31-50 (R2 P2-17): Spark's from_unixtime is NULL for a NULL time whatever the pattern holds:
     * {@code from_unixtime(n, a)} with {@code n} a NULL BIGINT and {@code a = 'aa'} is NULL, and with {@code n = 1}
     * it raises INCONSISTENT_BEHAVIOR_CROSS_VERSION.DATETIME_PATTERN_RECOGNITION (3.5.2 and 4.2.0, ANSI on and off);
     * a STRING time that does not convert is NULL as well ({@code from_unixtime('2018-01-01', a)}). The backend checked
     * the pattern first, so the rows with a NULL time get a valid pattern:
     * {@code spark_from_unixtime(t, if(t IS NULL, 'yyyy-MM-dd HH:mm:ss', a))}, with {@code t} converted by Spark's
     * cast to BIGINT when it is a STRING. Only a pattern that is not constant (Spark builds a constant pattern's
     * formatter once), or a NULL literal time, is guarded, and never a number literal time; the call is changed in
     * place before its visit, so the parsed statement keeps {@code spark_from_unixtime(t, a)}.
     */
    public static void guardPatternOfNullTime(FunctionCallExpr call, Context ctx) {
        if (call.getChildren().size() < 2) {
            return;
        }
        Expr time = call.getChild(0);
        // a number literal is never NULL; a string literal may not convert ('2018-01-01' is NULL as a BIGINT)
        boolean literalTime = time instanceof LiteralExpr && !(time instanceof NullLiteral)
                && !(time instanceof StringLiteral);
        if (literalTime || (call.getChild(1).isConstant() && !(time instanceof NullLiteral))) {
            return;
        }
        Expr converted = ctx.copyOf(time);
        if (converted.getType() != null && converted.getType().isStringType()) {
            converted = SparkTypeCoercion.castTo(converted, IntegerType.BIGINT, ctx.semantics().ansi());
            ctx.analyze(converted);
        }
        IsNullPredicate nullTime = isNull(converted);
        ctx.analyze(nullTime);
        call.setChild(1, analyzedCall("if", Lists.newArrayList(nullTime, new StringLiteral("yyyy-MM-dd HH:mm:ss"),
                call.getChild(1)), ctx));
    }

    /**
     * Batch 31 P31-40 (R2 P1-06): Spark's CAST of a number to TIMESTAMP is the seconds since the epoch
     * ({@code CAST(1.5D AS TIMESTAMP)} is 1970-01-01 00:00:01.5 UTC), a BOOLEAN one microsecond or none, and with ANSI
     * a BOOLEAN is CAST_WITH_CONF_SUGGESTION (measured on 3.5.2 and 4.2.0); the native cast returned NULL. See
     * {@link #numberToTimestamp}. Called before the native visit of the cast (SparkDialectHooks#beforeVisit), which
     * rejects a DECIMAL source ("Invalid type cast from decimal(2, 1) to datetime").
     *
     * @return the replacement, or null for any other cast
     */
    public static Expr numberCastToTimestamp(CastExpr node, Context ctx) {
        if (node.getTargetTypeDef() == null) {
            return null;
        }
        Type target = node.getTargetTypeDef().getType();
        Expr source = node.getChild(0);
        Type type = source.getType();
        if (target == null || !target.isDatetime() || type == null || !(type.isNumericType() || type.isBoolean())
                || type.isLargeint() || type.isDecimal256()) {
            return null;
        }
        boolean raises = ctx.semantics().ansi() && !node.isTryCast();
        if (type.isBoolean()) {
            if (raises) {
                throw new SemanticException("[DATATYPE_MISMATCH.CAST_WITH_CONF_SUGGESTION] Cannot resolve \"CAST(%s AS "
                        + "TIMESTAMP)\" due to data type mismatch: cannot cast \"BOOLEAN\" to \"TIMESTAMP\" with ANSI "
                        + "mode on. If you have to cast \"BOOLEAN\" to \"TIMESTAMP\", you can set "
                        + "\"spark.sql.ansi.enabled\" as 'false'.", sqlOf(source));
            }
            return microsToTimestamp(castTo(IntegerType.BIGINT, source, ctx), ctx);
        }
        return numberToTimestamp(source, raises, ctx);
    }

    /**
     * Batch 31 P31-41 (R2 P1-09, P1-11): Spark's SecondsToTimestamp of timestamp_seconds. An integral value is
     * {@code Math.multiplyExact(x, 1000000)}, which raises "long overflow" beyond 9223372036854 seconds; a DECIMAL is
     * {@code x * 1000000} as an exact long, which raises "Rounding necessary" for a fraction below the microsecond
     * ({@code timestamp_seconds(0.1234567)}) and "Overflow" beyond a long, in every ANSI setting (3.5.2 and 4.2.0); a
     * FLOAT or DOUBLE that is NaN or infinite is NULL. The raise is {@code raise_error}, whose argument is NULL for
     * the rows that do not raise (see {@link #raiseUnless}).
     */
    private static Expr timestampSeconds(Expr value, Context ctx) {
        Type type = value.getType();
        Expr result = microsToTimestamp(secondsToMicros(value, ctx), ctx);
        if (isIntegral(type)) {
            Expr inRange = analyzedCompound(CompoundPredicate.Operator.AND,
                    analyzedComparison(BinaryType.LE, ctx.copyOf(value), bigintLit(9223372036854L), ctx),
                    analyzedComparison(BinaryType.GE, ctx.copyOf(value), bigintLit(-9223372036854L), ctx), ctx);
            return raiseUnless(value, inRange, "long overflow", result, ctx);
        }
        if (type.isDecimalOfAnyVersion()) {
            // no fraction left below the microsecond: x * 1000000 % 1 = 0 (a modulo that does not overflow, so a
            // value beyond a long raises Overflow below and not this error)
            Expr fraction = analyzedArith(ArithmeticExpr.Operator.MOD, scaledSeconds(ctx.copyOf(value), ctx),
                    new IntLiteral(1, IntegerType.INT), ctx);
            Expr exact = analyzedComparison(BinaryType.EQ, fraction, new IntLiteral(0, IntegerType.INT), ctx);
            result = raiseUnless(value, exact, "Rounding necessary", result, ctx);
            Expr fits = analyzedComparison(BinaryType.LE, analyzedCall("abs", Lists.newArrayList(
                    scaledSeconds(ctx.copyOf(value), ctx)), ctx), bigintLit(Long.MAX_VALUE), ctx);
            return raiseUnless(value, fits, "Overflow", result, ctx);
        }
        if (type.isFloatingPointType()) {
            return analyzedCall("if", Lists.newArrayList(finite(value, ctx), result, typedNull(DateType.DATETIME, ctx)),
                    ctx);
        }
        return result;
    }

    /**
     * Batch 31 P31-40 (R2 P1-06): Spark's cast of a number to TIMESTAMP, the seconds since the epoch; a FLOAT or
     * DOUBLE that is NaN or infinite is NULL, or CAST_INVALID_INPUT when the cast raises (ANSI, not TRY_CAST):
     * {@code CAST(CAST('inf' AS DOUBLE) AS TIMESTAMP)} (cast.sql 70, 71 of 3.5.2 and 4.2.0).
     */
    private static Expr numberToTimestamp(Expr value, boolean raises, Context ctx) {
        Expr result = microsToTimestamp(secondsToMicros(value, ctx), ctx);
        if (value.getType() == null || !value.getType().isFloatingPointType()) {
            return result;
        }
        if (raises) {
            String typeName = sparkTypeName(value.getType());
            return raiseUnless(value, finite(value, ctx), "[CAST_INVALID_INPUT] The value of the type \"" + typeName
                    + "\" cannot be cast to \"TIMESTAMP\" because it is malformed. Correct the value as per the "
                    + "syntax, or change its target type. Use `try_cast` to tolerate malformed input and return NULL "
                    + "instead.", result, ctx);
        }
        return analyzedCall("if", Lists.newArrayList(finite(value, ctx), result, typedNull(DateType.DATETIME, ctx)),
                ctx);
    }

    /** Whether a FLOAT or DOUBLE value is neither NaN nor infinite: {@code x - x = 0}. */
    private static Expr finite(Expr value, Context ctx) {
        Expr difference = analyzedArith(ArithmeticExpr.Operator.SUBTRACT, ctx.copyOf(value), ctx.copyOf(value), ctx);
        return analyzedComparison(BinaryType.EQ, difference, castTo(difference.getType(), new IntLiteral(0), ctx), ctx);
    }

    /**
     * {@code result} where {@code ok} holds or the value is NULL, and the error {@code message} otherwise:
     * {@code if(raise_error(if(value IS NULL OR ok, NULL, message)) IS NULL, result, NULL)}. raise_error raises for
     * a non NULL argument only, so the rows that do not raise evaluate it on NULL whatever the order of evaluation.
     */
    private static Expr raiseUnless(Expr value, Expr ok, String message, Expr result, Context ctx) {
        IsNullPredicate valueIsNull = isNull(ctx.copyOf(value));
        ctx.analyze(valueIsNull);
        Expr fine = analyzedCompound(CompoundPredicate.Operator.OR, valueIsNull, ok, ctx);
        Expr argument = analyzedCall("if", Lists.newArrayList(fine, typedNull(VarcharType.VARCHAR, ctx),
                new StringLiteral(message)), ctx);
        Expr raise = analyzedCall("raise_error", Lists.newArrayList(argument), ctx);
        IsNullPredicate raised = isNull(raise);
        ctx.analyze(raised);
        return analyzedCall("if", Lists.newArrayList(raised, result, typedNull(DateType.DATETIME, ctx)), ctx);
    }

    /** {@code CAST(x AS DECIMAL(27, 9)) * 1000000}, a DECIMAL(37, 9): the exact microseconds of a number. */
    private static Expr scaledSeconds(Expr value, Context ctx) {
        Expr seconds = castTo(TypeFactory.createDecimalV3Type(PrimitiveType.DECIMAL128, 27, 9), value, ctx);
        return analyzedArith(ArithmeticExpr.Operator.MULTIPLY, seconds, new IntLiteral(1000000, IntegerType.INT), ctx);
    }

    /** The microseconds of a number of seconds, truncated as Spark's {@code (x * 1000000).toLong}. */
    private static Expr secondsToMicros(Expr value, Context ctx) {
        return castTo(IntegerType.BIGINT, scaledSeconds(value, ctx), ctx);
    }

    /**
     * The TIMESTAMP of the microseconds since the epoch, in the session time zone (P31-36): the native
     * days_add/seconds_add/microseconds_add take an INT (and to_datetime and from_unixtime are NULL before 1970), so
     * the microseconds are split into the days, the second of the day and the microsecond of the second, added to
     * the UTC epoch, and the UTC wall time is converted with {@code convert_tz(..., '+00:00', current_timezone())}.
     */
    private static Expr microsToTimestamp(Expr micros, Context ctx) {
        Expr microOfSecond = analyzedCall("pmod", Lists.newArrayList(micros, bigintLit(1000000)), ctx);
        Expr wholeSeconds = analyzedArith(ArithmeticExpr.Operator.INT_DIVIDE, analyzedArith(
                ArithmeticExpr.Operator.SUBTRACT, ctx.copyOf(micros), ctx.copyOf(microOfSecond), ctx),
                bigintLit(1000000), ctx);
        Expr secondOfDay = analyzedCall("pmod", Lists.newArrayList(wholeSeconds, bigintLit(86400)), ctx);
        Expr days = analyzedArith(ArithmeticExpr.Operator.INT_DIVIDE, analyzedArith(
                ArithmeticExpr.Operator.SUBTRACT, ctx.copyOf(wholeSeconds), ctx.copyOf(secondOfDay), ctx),
                bigintLit(86400), ctx);
        Expr epoch = castTo(DateType.DATETIME, new StringLiteral("1970-01-01 00:00:00"), ctx);
        Expr utc = analyzedCall("days_add", Lists.newArrayList(epoch, castTo(IntegerType.INT, days, ctx)), ctx);
        utc = analyzedCall("seconds_add", Lists.newArrayList(utc, castTo(IntegerType.INT, secondOfDay, ctx)), ctx);
        utc = analyzedCall("microseconds_add",
                Lists.newArrayList(utc, castTo(IntegerType.INT, microOfSecond, ctx)), ctx);
        Expr zone = analyzedCall("current_timezone", Lists.newArrayList(), ctx);
        return analyzedCall("convert_tz", Lists.newArrayList(utc, new StringLiteral("+00:00"), zone), ctx);
    }

    private static Expr analyzedComparison(BinaryType op, Expr left, Expr right, Context ctx) {
        BinaryPredicate comparison = new BinaryPredicate(op, left, right);
        ctx.analyze(comparison);
        return comparison;
    }

    private static Expr analyzedCompound(CompoundPredicate.Operator op, Expr left, Expr right, Context ctx) {
        CompoundPredicate compound = new CompoundPredicate(op, left, right);
        ctx.analyze(compound);
        return compound;
    }

    private static FloatLiteral doubleLiteral(double value) {
        return new FloatLiteral(value, FloatType.DOUBLE);
    }

    private static IntLiteral bigintLit(long value) {
        return new IntLiteral(value, IntegerType.BIGINT);
    }

    private static Expr analyzedArith(ArithmeticExpr.Operator op, Expr left, Expr right, Context ctx) {
        ArithmeticExpr arithmetic = new ArithmeticExpr(op, left, right);
        ctx.analyze(arithmetic);
        return arithmetic;
    }

    /**
     * Batch 31 P31-33: the two argument lpad/rpad of the Spark dialect (SparkStringFunctions). Spark pads a BINARY
     * with 0x00 bytes and anything else with spaces; the call gets the pad as its third argument.
     */
    private static boolean rewriteDefaultPad(FunctionCallExpr node, String name, List<Expr> args, Context ctx) {
        if (args.size() != 2) {
            return false;
        }
        Expr pad = args.get(0).getType().isBinaryType()
                ? analyzedCall("unhex", Lists.newArrayList(new StringLiteral("00")), ctx) : new StringLiteral(" ");
        return replace(node, name, Lists.newArrayList(args.get(0), args.get(1), pad));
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
        BinaryPredicate comparison = cmp(BinaryType.EQ, left, right);
        try {
            ctx.analyze(comparison);
        } catch (SemanticException e) {
            throw new SemanticException("nullif cannot compare %s with %s in the Spark dialect: "
                    + "no common comparison type", leftType.toSql(), rightType.toSql());
        }
        // batch 18 (M1): nullif(NaN, NaN) is NULL in Spark (EqualTo; b18_nan_nullif)
        Expr spark = SparkFloatingComparisons.rewriteComparison(comparison, ctx);
        return spark != null ? spark : comparison;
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
        if (common.get().isFloatingPointType()) {
            // batch 18 (M2, S4): Spark orders a FLOAT/DOUBLE with NaN above every value and -0.0 equal to 0.0, and a
            // tie keeps the earlier argument: greatest(NaN, 0.0) is NaN, least(-0.0, 0.0) is -0.0 and least(0.0, -0.0)
            // 0.0 (b18_gl_nan, b18_gl_zero). array_max/array_min compare with < (NaN never wins unless it comes
            // first, a tie keeps the later value), so the floating point forms run spark_greatest/spark_least.
            return replace(node, "array_max".equals(target) ? FunctionSet.SPARK_GREATEST : FunctionSet.SPARK_LEAST,
                    elements);
        }
        ArrayExpr array = new ArrayExpr(new ArrayType(common.get()), elements);
        array.setDialectContext(semantics);
        ctx.analyze(array);
        return replace(node, target, Lists.newArrayList(array));
    }

    // trap 16: round(DOUBLE) is a DOUBLE in Spark, a BIGINT in StarRocks; the two argument form is a DOUBLE.
    // An integral argument keeps its type in Spark (Round of a LONG is the argument), and an out of range
    // overflow raises in ANSI mode, so it runs spark_round(value, scale, eval_mode) (contract section 1).
    private static boolean rewriteRound(FunctionCallExpr node, List<Expr> args, Context ctx) {
        if (args.size() != 1 && args.size() != 2) {
            return false;
        }
        Type type = args.get(0).getType();
        boolean sparkDecimal = type.isDecimalV3() && !type.isDecimal256();
        if (args.size() == 2 && (isIntegral(type) || type.isFloatingPointType() || sparkDecimal)) {
            // batch 9 (Q4): a NULL scale is a NULL of the round type, a scale that is not a constant is Spark's
            // DATATYPE_MISMATCH.NON_FOLDABLE_INPUT (b9/spark-expected.md section 4, T4)
            if (isNullScale(args.get(1))) {
                return replaceNullRound(node, args.get(0), ctx);
            }
            if (!args.get(1).isConstant()) {
                throw nonFoldableInput(node, args);
            }
        }
        if (isIntegral(type)) {
            Type operandType = sparkIntegralType(args.get(0));
            Expr value = castTo(operandType, args.get(0), ctx);
            Expr scale = args.size() == 1 ? lit(0)
                    : SparkTypeCoercion.castTo(args.get(1), IntegerType.INT, ctx.semantics().ansi());
            if (args.size() == 2 && scale != args.get(1)) {
                ctx.analyze(scale);
            }
            return replace(node, FunctionSet.SPARK_ROUND,
                    Lists.newArrayList(value, scale, evalMode(ctx.semantics(), false)));
        }
        if (type.isFloatingPointType()) {
            // batch 9 (R2): Spark rounds a DOUBLE/FLOAT through its decimal form HALF_UP and keeps the type, so
            // round(0.285d, 2) is 0.29, where the native binary rounding gave 0.28 (0.285 is 0.28499999... in
            // binary). The one argument form takes the same kernel, so a .5 of the decimal form is rounded the same
            // way. A constant scale outside the INT range keeps the native call as before (a scale that is not a
            // constant raised NON_FOLDABLE_INPUT above).
            Long scale = args.size() == 1 ? Long.valueOf(0) : intScale(args.get(1));
            if (scale == null) {
                return false;
            }
            return replaceDoubleRound(node, args.get(0), scale, ROUND_HALF_UP, ctx);
        }
        if (sparkDecimal) {
            // batch 9 (Q3): round(DECIMAL) runs spark_decimal_round HALF_UP with the RoundBase type, so a result that
            // does not fit 38 digits raises as in Spark (castDecimalRound, batch 8, then no longer sees a round)
            Long scale = args.size() == 1 ? Long.valueOf(0) : intScale(args.get(1));
            if (scale == null) {
                return false;
            }
            return replaceDecimalRound(node, args.get(0), scale, ROUND_HALF_UP, ctx);
        }
        return false;
    }

    /**
     * Spark's {@code bround(x[, d])} (BRound, batch 9 R2): the rules of round with the HALF_EVEN mode. A DECIMAL is
     * rounded exactly by spark_decimal_round with the type of round(DECIMAL) ({@link #sparkRoundType}), pinned on the
     * call; an integer keeps its type, wraps in LEGACY and raises ARITHMETIC_OVERFLOW in ANSI (the four argument
     * spark_round); a DOUBLE/FLOAT is rounded through its decimal form and keeps its type (spark_double_round). A
     * string or NULL argument takes Spark's implicit DOUBLE cast. The scale has to be an integer constant, as in
     * Spark.
     */
    private static boolean rewriteBround(FunctionCallExpr node, List<Expr> args, Context ctx) {
        if (args.size() != 1 && args.size() != 2) {
            return false;
        }
        if (args.size() == 2 && isNullScale(args.get(1))) {
            // batch 9 (Q4): bround(1.25, null) is NULL, not an error (b9/spark-expected.md section 4, T4)
            return replaceNullRound(node, args.get(0), ctx);
        }
        if (args.size() == 2 && !args.get(1).isConstant()) {
            throw nonFoldableInput(node, args);
        }
        Long scale = args.size() == 1 ? Long.valueOf(0) : intScale(args.get(1));
        if (scale == null) {
            throw nonFoldableScale(node);
        }
        Expr value = args.get(0);
        Type type = value.getType();
        if (type.isNull() || type.isStringType()) {
            value = SparkTypeCoercion.castTo(value, FloatType.DOUBLE, ctx.semantics().ansi());
            if (value != args.get(0)) {
                ctx.analyze(value);
            }
            type = value.getType();
        }
        if (isIntegral(type)) {
            Expr operand = castTo(sparkIntegralType(value), value, ctx);
            return replace(node, FunctionSet.SPARK_ROUND, Lists.newArrayList(operand,
                    new IntLiteral(scale, IntegerType.INT), new IntLiteral(ROUND_HALF_EVEN, IntegerType.TINYINT),
                    evalMode(ctx.semantics(), false)));
        }
        if (type.isFloatingPointType()) {
            return replaceDoubleRound(node, value, scale, ROUND_HALF_EVEN, ctx);
        }
        if (type.isDecimalV3() && !type.isDecimal256()) {
            return replaceDecimalRound(node, value, scale, ROUND_HALF_EVEN, ctx);
        }
        throw new SemanticException("bround does not accept a %s argument in the Spark dialect", type.toSql());
    }

    /**
     * spark_double_round(value, scale, mode, digit_mode): the DOUBLE or FLOAT overload keeps the argument type. The
     * type is pinned on the call (SparkPinnedReturnTypes): the stored scale literal reads back as a TINYINT, and the
     * implicit cast rules would then pick the DOUBLE overload, registered first, for a FLOAT value (audit-b9.md 5.1).
     */
    private static boolean replaceDoubleRound(FunctionCallExpr node, Expr value, long scale, int mode, Context ctx) {
        replace(node, SparkFunctionNames.SPARK_DOUBLE_ROUND, Lists.newArrayList(value,
                new IntLiteral(scale, IntegerType.INT), new IntLiteral(mode, IntegerType.TINYINT),
                new IntLiteral(ctx.semantics().digitMode().code(), IntegerType.TINYINT)));
        node.setSparkPinnedReturnType(value.getType()); // H19
        return true;
    }

    /**
     * spark_decimal_round(DECIMAL128 value, scale, mode, error_style) with Spark's RoundBase result type pinned on the
     * call: the registered DECIMAL128 return is a wildcard, and the backend reads the result precision and scale from
     * the pinned type (a stored definition keeps it, SparkPinnedReturnTypes).
     */
    private static boolean replaceDecimalRound(FunctionCallExpr node, Expr value, long scale, int mode,
                                               Context ctx) {
        ScalarType decimal = (ScalarType) value.getType();
        Expr operand = castTo(decimal128(decimal), value, ctx);
        // the last argument picks the overflow error: 3.5.2 DECIMAL_PRECISION_EXCEEDS_MAX_PRECISION (0), 4.2.0
        // NUMERIC_VALUE_OUT_OF_RANGE.WITHOUT_SUGGESTION (1); both raise in LEGACY and ANSI (batch 9, Q3)
        replace(node, SparkFunctionNames.SPARK_DECIMAL_ROUND, Lists.newArrayList(operand,
                new IntLiteral(scale, IntegerType.INT), new IntLiteral(mode, IntegerType.TINYINT),
                new IntLiteral(ctx.semantics().isV42() ? 1 : 0, IntegerType.TINYINT)));
        node.setSparkPinnedReturnType(sparkRoundType(decimal, scale));
        return true;
    }

    /** The integer constant of a round/bround/ceil/floor scale, null when it is not a constant of the INT range. */
    private static Long intScale(Expr expr) {
        Long value = constantScale(expr);
        return value != null && value >= Integer.MIN_VALUE && value <= Integer.MAX_VALUE ? value : null;
    }

    /** Spark's error for a scale that is not a foldable non NULL INT (measured for ceil, b9/spark-expected.md). */
    private static SemanticException nonFoldableScale(FunctionCallExpr node) {
        return new SemanticException("[NON_FOLDABLE_ARGUMENT] The function `%s` requires the parameter `scale` to be "
                + "a foldable expression of the type \"INT\", but the actual argument is a non-foldable.",
                node.getFunctionName().toLowerCase(Locale.ROOT));
    }

    /**
     * Spark's error for a round/bround scale that is not a constant (batch 9, Q4, measured for bround, T4):
     * round and bround check the scale in RoundBase.checkInputDataTypes, ceil/floor in their builder
     * ({@link #nonFoldableScale}).
     */
    private static SemanticException nonFoldableInput(FunctionCallExpr node, List<Expr> args) {
        return new SemanticException("[DATATYPE_MISMATCH.NON_FOLDABLE_INPUT] Cannot resolve \"%s(%s, %s)\" due to data "
                + "type mismatch: the input scale should be a foldable \"INT\" expression; however, got \"%s\".",
                node.getFunctionName().toLowerCase(Locale.ROOT), sqlOf(args.get(0)), sqlOf(args.get(1)),
                sqlOf(args.get(1)));
    }

    /** Whether a round/bround scale is the NULL literal, also through a cast. */
    private static boolean isNullScale(Expr expr) {
        while (expr instanceof CastExpr && expr.getChildren().size() == 1) {
            expr = expr.getChild(0);
        }
        return expr instanceof NullLiteral;
    }

    /**
     * round/bround(x, NULL): Spark folds the call to a NULL of the round type and does not raise (batch 9, Q4, T4:
     * {@code round(2.5d, null)} is a NULL double, {@code bround(1.25, null)} NULL). The type is the one of the scale
     * 0 form: an integer keeps its type, a DOUBLE/FLOAT its type, a DECIMAL the RoundBase type of scale 0, and a
     * NULL or string argument is a DOUBLE (Spark's implicit cast).
     */
    private static boolean replaceNullRound(FunctionCallExpr node, Expr value, Context ctx) {
        Type type = value.getType();
        Type result;
        if (isIntegral(type)) {
            result = sparkIntegralType(value);
        } else if (type.isFloatingPointType()) {
            result = type;
        } else if (type.isDecimalV3() && !type.isDecimal256()) {
            result = sparkRoundType((ScalarType) type, 0);
        } else {
            result = FloatType.DOUBLE;
        }
        return replace(node, FunctionSet.COALESCE, Lists.newArrayList(typedNull(result, ctx)));
    }

    /**
     * The Spark type of round/bround/ceil/floor(DECIMAL(p, s), d) (RoundBase.dataType, the same in Spark 3.5.2 and
     * 4.2.0): one more integer digit than the argument, and the scale {@code min(s, d)}; a negative {@code d} is a
     * DECIMAL with scale 0 and at least {@code -d + 1} digits; the precision is bounded at 38.
     */
    static ScalarType sparkRoundType(ScalarType decimal, long scale) {
        long integralDigits = decimal.getScalarPrecision() - decimal.getScalarScale() + 1;
        if (scale < 0) {
            long precision = Math.min(Math.max(integralDigits, -scale + 1), SPARK_MAX_DECIMAL_PRECISION);
            return TypeFactory.createDecimalV3NarrowestType((int) precision, 0);
        }
        int resultScale = (int) Math.min(decimal.getScalarScale(), scale);
        int precision = (int) Math.min(integralDigits + resultScale, SPARK_MAX_DECIMAL_PRECISION);
        return TypeFactory.createDecimalV3NarrowestType(precision, resultScale);
    }

    /**
     * The Spark type of {@code round(DECIMAL(p, s)[, d])} (RoundBase.dataType, the same in Spark 3.5.2 and 4.2.0): one
     * more integer digit than the argument, and the scale {@code min(s, d)}; a negative {@code d} is a DECIMAL with
     * scale 0 and at least {@code -d + 1} digits; the precision is bounded at 38. The native round keeps the value
     * (HALF_UP, like Spark's ROUND_HALF_UP) but types the result DECIMAL128(38, d): measured in a Spark session on
     * f1fix, {@code typeof(round(v, 1))} of a DECIMAL(7,2) was decimal(38,1) where Spark gives decimal(7,1)
     * (b8/spark-expected.md e5). The call is wrapped in an explicit cast to the Spark type, so a view stores it. A
     * scale that is not an integer constant keeps the native call (Spark requires a foldable scale).
     *
     * <p>Since batch 9 (Q3) the Spark round of a DECIMAL with a constant INT scale is spark_decimal_round
     * ({@link #rewriteRound}), so this cast only sees the round calls that rewrite leaves to the native function.
     *
     * @return the cast replacement, or null when the call is not a Spark round of a DECIMAL
     */
    public static Expr castDecimalRound(FunctionCallExpr call, Context ctx) {
        if (!FunctionSet.ROUND.equalsIgnoreCase(call.getFunctionName()) || call.getChildren().isEmpty()
                || call.getChildren().size() > 2 || call.getType() == null || !call.getType().isDecimalV3()) {
            return null;
        }
        Type argType = call.getChild(0).getType();
        if (argType == null || !argType.isDecimalV3() || argType.isDecimal256()) {
            return null;
        }
        Long scaleArg = call.getChildren().size() == 1 ? Long.valueOf(0) : constantScale(call.getChild(1));
        if (scaleArg == null || scaleArg < -SPARK_MAX_DECIMAL_PRECISION || scaleArg > SPARK_MAX_DECIMAL_PRECISION) {
            return null;
        }
        ScalarType sparkType = sparkRoundType((ScalarType) argType, scaleArg);
        if (sparkType.equals(call.getType())) {
            return null;
        }
        return castTo(sparkType, call, ctx);
    }

    /** The integer constant of a round scale, also through a cast. */
    private static Long constantScale(Expr expr) {
        Long value = constInt(expr);
        if (value == null && expr instanceof CastExpr && expr.getChildren().size() == 1) {
            return constantScale(expr.getChild(0));
        }
        return value;
    }

    // avg(DECIMAL) is a separate Spark aggregate: it divides once at the Spark scale (p + 4, s + 4). The
    // StarRocks avg divides at its own scale and rounds there, so wrapping it in round + cast rounds twice and
    // can differ in the last digit. Integer and float avg are DOUBLE in both engines and keep the StarRocks name.
    // The trailing eval_mode constant is part of the batch3 signature (contract section 5).
    private static boolean rewriteAvg(FunctionCallExpr node, List<Expr> args, Context ctx) {
        if (args.size() == 1 && args.get(0).getType() != null && args.get(0).getType().isDatetime()) {
            // batch 31 P31-51 (R2 P2-20): Spark's avg/mean of a TIMESTAMP is the DOUBLE average of the epoch
            // seconds with the fraction (TimestampType is cast to DOUBLE: mean of 00:00:01.5 and 00:00:03 in
            // Asia/Taipei is -28797.75, 3.5.2 and 4.2.0 in both ANSI settings); a DATE stays an error in both
            Expr micros = analyzedCall(FunctionSet.SPARK_TIMESTAMP_TO_MICROS, Lists.newArrayList(args.get(0)), ctx);
            Expr seconds = analyzedArith(ArithmeticExpr.Operator.DIVIDE, micros,
                    doubleLiteral(1000000.0), ctx);
            return replace(node, FunctionSet.AVG, Lists.newArrayList(seconds));
        }
        Expr stringArgument = ansiStringAggregateArgument(args, ctx);
        if (stringArgument != null) {
            return replace(node, FunctionSet.AVG, Lists.newArrayList(stringArgument));
        }
        if (!isSparkDecimal(args)) {
            return false;
        }
        return replace(node, FunctionSet.SPARK_AVG,
                Lists.newArrayList(args.get(0), evalMode(ctx.semantics(), node.isSparkTryForm())));
    }

    /**
     * Spark's Sum and Average are {@code ImplicitCastInputTypes} with a {@code NumericType} input, so a STRING
     * child is implicitly cast to DOUBLE with the ANSI cast: a malformed constant raises CAST_INVALID_INPUT
     * (measured ansi_an_32, {@code sum('x')} on Spark 3.5.2 with ANSI on:
     * tools/spark-compat/diff/results/spark_LEGACY_ansi.jsonl line 89). The StarRocks implicit cast returns NULL
     * instead, so the Spark cast is written here and the native aggregate resolves on the DOUBLE argument.
     * Non ANSI mode keeps the existing path: the lenient Spark cast and the StarRocks cast both give NULL.
     *
     * @return the converted argument, or null when the existing path applies
     */
    private static Expr ansiStringAggregateArgument(List<Expr> args, Context ctx) {
        if (args.size() != 1 || !ctx.semantics().ansi()) {
            return null;
        }
        Type type = args.get(0).getType();
        if (type == null || !type.isStringType()) {
            return null;
        }
        Expr converted = SparkTypeCoercion.castTo(args.get(0), FloatType.DOUBLE, true);
        ctx.analyze(converted);
        return converted;
    }

    // Spark's sum(DECIMAL(p, s)) is DECIMAL(min(p + 10, 38), s) and becomes NULL when the accumulated sum does
    // not fit that type; StarRocks' decimal sum keeps adding in DECIMAL128 and returns the wrapped value, so the
    // DECIMAL sum runs spark_sum in every mode. An integral sum is BIGINT in both engines and the LEGACY
    // accumulation wraps a Java long in both (Spark Sum.scala 3.5.2 lines 74-92; the native StarRocks sum
    // accumulates in an int64, be/src/exprs/agg/sum.h lines 41-49), so LEGACY keeps the native sum and only ANSI
    // (ARITHMETIC_OVERFLOW) and the TRY form (NULL on overflow) run spark_sum. A floating point sum is DOUBLE in
    // both engines and keeps the native aggregate.
    private static boolean rewriteSum(FunctionCallExpr node, List<Expr> args, Context ctx) {
        if (args.size() != 1) {
            return false;
        }
        Expr stringArgument = ansiStringAggregateArgument(args, ctx);
        if (stringArgument != null) {
            return replace(node, FunctionSet.SUM, Lists.newArrayList(stringArgument));
        }
        Type type = args.get(0).getType();
        boolean decimal = isSparkDecimal(args);
        if (!decimal && (!isIntegral(type) || !(ctx.semantics().ansi() || node.isSparkTryForm()))) {
            return false;
        }
        return replace(node, FunctionSet.SPARK_SUM,
                Lists.newArrayList(args.get(0), evalMode(ctx.semantics(), node.isSparkTryForm())));
    }

    // Spark's abs on an integral argument keeps its type and raises on the minimum value in ANSI mode; the
    // StarRocks abs keeps the true value, so it becomes spark_abs (contract section 1).
    private static boolean rewriteAbs(FunctionCallExpr node, List<Expr> args, Context ctx) {
        if (args.size() == 1) {
            // batch 18 (M4): Abs takes a numeric or an interval value (b18_rej_abs_bool/_date/_ts); the native abs
            // accepts a BOOLEAN, a DATE (20260101) and a DATETIME (19700101000000) as numbers
            checkNumericOperand(node, "abs(" + sqlOf(args.get(0)) + ")", args.get(0), UNARY_ABS_TYPES, ctx);
        }
        if (args.size() != 1 || !isIntegral(args.get(0).getType())) {
            return false;
        }
        Type operandType = sparkIntegralType(args.get(0));
        Expr value = castTo(operandType, args.get(0), ctx);
        return replace(node, FunctionSet.SPARK_ABS,
                Lists.newArrayList(value, evalMode(ctx.semantics(), false)));
    }

    /** The input types of Spark's Abs (3.5.2 and 4.2.0, b18_rej_abs_*). */
    private static final String UNARY_ABS_TYPES =
            "(\"NUMERIC\" or \"INTERVAL DAY TO SECOND\" or \"INTERVAL YEAR TO MONTH\")";

    /** The input types of Spark's UnaryMinus and UnaryPositive (b18_rej_bool_neg, b18_rej_bool_positive). */
    private static final String UNARY_MINUS_TYPES =
            "(\"NUMERIC\" or \"INTERVAL DAY TO SECOND\" or \"INTERVAL YEAR TO MONTH\" or \"INTERVAL\")";

    /**
     * Batch 18 (M4): a BOOLEAN, DATE or TIMESTAMP operand of a unary numeric function is Spark's
     * DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE at analysis time (a string is cast to DOUBLE and a NULL to the numeric
     * type, so they pass).
     */
    private static void checkNumericOperand(Expr node, String sparkSql, Expr operand, String required, Context ctx) {
        Type type = operand.getType();
        // batch 31 P31-31: a BINARY, an ARRAY, a MAP or a STRUCT is rejected too (+map(1, 2), +X'1')
        if (type != null && (type.isBoolean() || isDateOrTimestamp(type) || type.isBinaryType()
                || type.isComplexType())) {
            throw new SemanticException("[DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] Cannot resolve \"%s\" due to data "
                    + "type mismatch: %s requires the %s type, however \"%s\" has the type \"%s\".", sparkSql,
                    parameterLabel(1, ctx.semantics().isV42()), required, sqlOf(operand), sparkTypeName(type));
        }
    }

    /**
     * Batch 31 P31-60 (R4 P0 json-functions:50,56, P1 json-functions:48): Spark's json_array_length is the number of
     * elements of a JSON array and NULL for anything else: an object, a scalar, the empty string or text that does not
     * parse ({@code json_array_length('{"key":"x"}')} and {@code json_array_length('')} are NULL, measured on 3.5.2 and
     * 4.2.0); the StarRocks json_length counted an object's keys and a scalar as 1. The argument is a STRING:
     * {@code json_array_length(2)} is UNEXPECTED_INPUT_TYPE.
     */
    private static boolean rewriteJsonArrayLength(FunctionCallExpr node, List<Expr> args, Context ctx) {
        if (args.size() != 1) {
            return false;
        }
        Expr text = jsonText("json_array_length", args.get(0), ctx);
        Expr trimmed = analyzedCall("ltrim", Lists.newArrayList(ctx.copyOf(text)), ctx);
        Expr isArray = analyzedCall("starts_with", Lists.newArrayList(trimmed, new StringLiteral("[")), ctx);
        Expr length = analyzedCall("json_length", Lists.newArrayList(text), ctx);
        return replace(node, "if", Lists.newArrayList(isArray, length, typedNull(IntegerType.INT, ctx)));
    }

    /**
     * Batch 31 P31-69 (R4 P2 json-functions:61..71): Spark's json_object_keys is the ARRAY of the keys of a JSON
     * object and NULL for anything else ({@code json_object_keys('{}')} is [], {@code json_object_keys('')} and
     * {@code json_object_keys('[1, 2, 3]')} are NULL; a STRING argument, measured on 3.5.2 and 4.2.0). StarRocks had
     * no such function; json_keys of the parsed value gives the keys, sorted and without a repeated key (a known
     * difference: Spark keeps the order of the text).
     */
    private static boolean rewriteJsonObjectKeys(FunctionCallExpr node, List<Expr> args, Context ctx) {
        if (args.size() != 1) {
            return false;
        }
        Expr text = jsonText("json_object_keys", args.get(0), ctx);
        Expr keys = analyzedCall("json_keys", Lists.newArrayList(analyzedCall("parse_json",
                Lists.newArrayList(text), ctx)), ctx);
        Expr array = storedCastTo(new ArrayType(VarcharType.VARCHAR), keys, ctx);
        return replace(node, "coalesce", Lists.newArrayList(array));
    }

    /** The STRING argument of a Spark JSON function: anything but a STRING or a NULL is UNEXPECTED_INPUT_TYPE. */
    private static Expr jsonText(String function, Expr json, Context ctx) {
        Type type = json.getType();
        if (type != null && !type.isNull() && !type.isStringType()) {
            throw new SemanticException("[DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] Cannot resolve "
                    + "\"%s(%s)\" due to data type mismatch: %s requires the \"STRING\" type, however "
                    + "\"%s\" has the type \"%s\".", function,
                    sqlOf(json), parameterLabel(1, ctx.semantics().isV42()), sqlOf(json), sparkTypeName(type));
        }
        return castTo(VarcharType.VARCHAR, json, ctx);
    }

    /**
     * Batch 31 P31-61 (R4 P1 bitwise:30,31): Spark's getbit/bit_get raise for a position outside the bits of the
     * value type, [0, 8) for a TINYINT up to [0, 64) for a BIGINT: INVALID_PARAMETER_VALUE.BIT_POSITION_RANGE in
     * 4.2.0, "Invalid bit position: -1 is less than zero" / "64 exceeds the bit upper limit" in 3.5.2, in every ANSI
     * setting and for a column position too (measured); a NULL position is NULL. The StarRocks shift wrapped the
     * position. The value is an integral (getbit(1.5, 1) is UNEXPECTED_INPUT_TYPE). The bit is
     * {@code bitand(bit_shift_right(x, pos), 1)}, as before.
     */
    private static boolean rewriteBitGet(FunctionCallExpr node, List<Expr> args, Context ctx) {
        Expr value = args.get(0);
        Expr position = args.get(1);
        String name = ((StringLiteral) args.get(2)).getStringValue();
        Type type = value.getType();
        boolean v42 = ctx.semantics().isV42();
        if (type != null && !type.isNull() && !type.isIntegerType()) {
            throw new SemanticException("[DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] Cannot resolve \"%s(%s, %s)\" due "
                    + "to data type mismatch: %s requires the \"INTEGRAL\" type, however \"%s\" has the type \"%s\".",
                    name, sqlOf(value), sqlOf(position), parameterLabel(1, v42), sqlOf(value), sparkTypeName(type));
        }
        int bits = type == null || type.isNull() ? 64 : type.isTinyint() ? 8 : type.isSmallint() ? 16
                : type.isInt() ? 32 : 64;
        Expr bit = analyzedCall("bitand", Lists.newArrayList(
                analyzedCall("bit_shift_right", Lists.newArrayList(value, position), ctx), new IntLiteral(1)), ctx);
        Expr pos = castTo(IntegerType.BIGINT, ctx.copyOf(position), ctx);
        Expr inRange = analyzedCompound(CompoundPredicate.Operator.AND,
                analyzedComparison(BinaryType.GE, pos, new IntLiteral(0, IntegerType.BIGINT), ctx),
                analyzedComparison(BinaryType.LT, ctx.copyOf(pos), new IntLiteral(bits, IntegerType.BIGINT), ctx), ctx);
        IsNullPredicate positionIsNull = isNull(ctx.copyOf(pos));
        ctx.analyze(positionIsNull);
        Expr fine = analyzedCompound(CompoundPredicate.Operator.OR, positionIsNull, inRange, ctx);
        Expr text = castTo(VarcharType.VARCHAR, ctx.copyOf(pos), ctx);
        Expr message;
        if (v42) {
            message = analyzedCall("concat", Lists.newArrayList(new StringLiteral("[INVALID_PARAMETER_VALUE."
                    + "BIT_POSITION_RANGE] The value of parameter(s) `pos` in `" + name + "` is invalid: expects an "
                    + "integer value in [0, " + bits + "), but got "), text, new StringLiteral(". SQLSTATE: 22023")),
                    ctx);
        } else {
            Expr negative = analyzedComparison(BinaryType.LT, ctx.copyOf(pos), new IntLiteral(0, IntegerType.BIGINT),
                    ctx);
            message = analyzedCall("concat", Lists.newArrayList(new StringLiteral("Invalid bit position: "), text,
                    analyzedCall("if", Lists.newArrayList(negative, new StringLiteral(" is less than zero"),
                            new StringLiteral(" exceeds the bit upper limit")), ctx)), ctx);
        }
        Expr argument = analyzedCall("if", Lists.newArrayList(fine, typedNull(VarcharType.VARCHAR, ctx), message), ctx);
        IsNullPredicate raised = isNull(analyzedCall("raise_error", Lists.newArrayList(argument), ctx));
        ctx.analyze(raised);
        return replace(node, "if", Lists.newArrayList(raised, bit, typedNull(bit.getType(), ctx)));
    }

    /**
     * Batch 31 P31-62 (R4 P1 map:8,9): Spark's map_contains_key needs a key whose type has a wider type without
     * string promotion with the map key type (TypeCoercion.findWiderTypeWithoutStringPromotionForTwo, in every ANSI
     * setting): {@code map_contains_key(map('1', 'a'), 1)} and {@code map_contains_key(map(1, 'a'), '1')} are
     * MAP_FUNCTION_DIFF_TYPES, a NULL key is NULL_TYPE; an INT map with a BIGINT, DOUBLE or DECIMAL key passes
     * (measured on 3.5.2 and 4.2.0; fix9 P31-70: map_contains_key(map(1, 'a'), 1.0) is true). The StarRocks
     * array_contains cast the key. The call is then array_contains(map_keys(m), key) as before.
     */
    private static boolean rewriteMapContainsKey(FunctionCallExpr node, List<Expr> args, Context ctx) {
        if (args.size() != 2) {
            return false;
        }
        Expr map = args.get(0);
        Expr key = args.get(1);
        String suffix = ctx.semantics().isV42() ? " SQLSTATE: 42K09" : "";
        if (map.getType() instanceof MapType mapType && key.getType() != null) {
            if (key.getType().isNull()) {
                throw new SemanticException("[DATATYPE_MISMATCH.NULL_TYPE] Cannot resolve "
                        + "\"map_contains_key(%s, NULL)\" due to data type mismatch: Null typed values cannot be "
                        + "used as arguments of "
                        + "`map_contains_key`.%s", sqlOf(map), suffix);
            }
            // fix9 P31-70 (N37 map:4,5): the rule is findWiderTypeWithoutStringPromotionForTwo, so an INT map and a
            // DECIMAL key meet in a DECIMAL (map_contains_key(map(1, 'a'), 1.0) is true), a STRING and a number do not
            Optional<Type> keyCommon = SparkTypeCoercion.widerWithoutStringPromotion(
                    List.of(mapType.getKeyType(), key.getType()), false, ctx.semantics().version());
            if (keyCommon.isEmpty()) {
                throw new SemanticException("[DATATYPE_MISMATCH.MAP_FUNCTION_DIFF_TYPES] Cannot resolve "
                        + "\"map_contains_key(%s, %s)\" due to data type mismatch: Input to `map_contains_key` should "
                        + "have been \"MAP\" followed by a value with same key type, but it's "
                        + "[\"MAP<%s, %s>\", \"%s\"].%s",
                        sqlOf(map), sqlOf(key), sparkTypeName(mapType.getKeyType()),
                        sparkTypeName(mapType.getValueType()), sparkTypeName(key.getType()), suffix);
            }
        }
        Expr keys = analyzedCall("map_keys", Lists.newArrayList(map), ctx);
        return replace(node, "array_contains", Lists.newArrayList(keys, key));
    }

    /**
     * Batch 18: Spark's {@code negative(x)} is UnaryMinus and {@code positive(x)} UnaryPositive: a BOOLEAN, DATE or
     * TIMESTAMP is rejected (M4, b18_rej_bool_negative: "negative(c_bool)", b18_rej_bool_positive: "(+ c_bool)"), and
     * the negation of a FLOAT is a FLOAT (M3/S1; the native negative(FLOAT) widens to DOUBLE), Java's narrowing of the
     * exact DOUBLE negation. Any other call keeps the native function.
     */
    private static boolean rewriteNegativePositive(FunctionCallExpr node, String name, List<Expr> args, Context ctx) {
        if (args.size() != 1) {
            return false;
        }
        Expr operand = args.get(0);
        boolean negative = "negative".equals(name);
        checkNumericOperand(node, negative ? "negative(" + sqlOf(operand) + ")" : "(+ " + sqlOf(operand) + ")",
                operand, UNARY_MINUS_TYPES, ctx);
        if (operand.getType() != null && operand.getType().isStringType()) {
            // batch 31 P31-63 (R4 P1 math:71): Spark casts a STRING to DOUBLE, strictly with ANSI (positive('invalid')
            // raises CAST_INVALID_INPUT, NULL without; positive('1.5') is the DOUBLE 1.5; 3.5.2 and 4.2.0)
            Expr number = SparkTypeCoercion.castTo(operand, FloatType.DOUBLE, ctx.semantics().ansi());
            ctx.analyze(number);
            return replace(node, name, Lists.newArrayList(number));
        }
        if (!negative || operand.getType() == null || !operand.getType().isFloat()) {
            return false;
        }
        Expr negation = analyzedCall(FunctionSet.NEGATIVE,
                Lists.newArrayList(storedCastTo(FloatType.DOUBLE, operand, ctx)), ctx);
        return replace(node, FunctionSet.SPARK_DOUBLE_TO_FLOAT, Lists.newArrayList(negation));
    }

    /**
     * Batch 18 (S7): Spark's {@code EXTRACT(SECOND FROM x)} / {@code date_part('second', x)} is SecondWithFraction, a
     * DECIMAL(8, 6): the second of the minute with the microseconds ({@code 5.123456} for 03:04:05.123456, 0.000000
     * for a DATE; b18_extract_second_frac, b18_extract_types), where the native second(x) is the TINYINT of the whole
     * second. The value is built from native functions on the TIMESTAMP (a DATE or a string is converted as Spark's
     * implicit cast does): {@code second(ts) * 1000000 + pmod(spark_timestamp_to_micros(ts), 1000000)} is the number
     * of microseconds in the minute (the fraction of a DATETIME is the non negative microsecond field, the same in every
     * time zone), scaled by 0.000001 exactly in DECIMAL and cast to DECIMAL(8, 6). The marker becomes the identity
     * coalesce of that cast, so the call node stays a function call.
     */
    private static boolean rewriteExtractSecond(FunctionCallExpr node, List<Expr> args, Context ctx) {
        if (args.size() != 1) {
            throw new SemanticException("Spark EXTRACT(SECOND ...) marker expects exactly one argument");
        }
        Expr source = args.get(0);
        Expr timestamp = source;
        if (source.getType() == null || !source.getType().isDatetime()) {
            timestamp = SparkTypeCoercion.castTo(source, DateType.DATETIME, ctx.semantics().ansi());
            if (timestamp != source) {
                ctx.analyze(timestamp);
            }
        }
        Expr micros = analyzedCall(FunctionSet.SPARK_TIMESTAMP_TO_MICROS, Lists.newArrayList(timestamp), ctx);
        Expr fraction = analyzedCall("pmod", Lists.newArrayList(micros, new IntLiteral(1000000, IntegerType.BIGINT)),
                ctx);
        Expr seconds = castTo(IntegerType.BIGINT, analyzedCall("second", Lists.newArrayList(ctx.copyOf(timestamp)), ctx),
                ctx);
        ArithmeticExpr scaled = new ArithmeticExpr(ArithmeticExpr.Operator.MULTIPLY, seconds,
                new IntLiteral(1000000, IntegerType.BIGINT));
        ctx.analyze(scaled);
        ArithmeticExpr total = new ArithmeticExpr(ArithmeticExpr.Operator.ADD, scaled, fraction);
        ctx.analyze(total);
        Expr unscaled = storedCastTo(TypeFactory.createDecimalV3Type(PrimitiveType.DECIMAL128, 18, 0), total, ctx);
        ArithmeticExpr value = new ArithmeticExpr(ArithmeticExpr.Operator.MULTIPLY, unscaled,
                new DecimalLiteral(new BigDecimal("0.000001")));
        ctx.analyze(value);
        Expr second = storedCastTo(TypeFactory.createDecimalV3NarrowestType(8, 6), value, ctx);
        return replace(node, FunctionSet.COALESCE, Lists.newArrayList(second));
    }

    // unix_timestamp/to_unix_timestamp(value) of a string runs the Spark default parser with the eval mode; a
    // DATE or DATETIME uses the mode free overload (contract section 2). Batch 29: Spark parses the string with
    // the default pattern yyyy-MM-dd HH:mm:ss and the session's time parser policy (UnixTimestamp(child,
    // Literal(defaultPattern))), so under CORRECTED/EXCEPTION it is the pattern form with that pattern.
    private static boolean rewriteUnixTimestamp(FunctionCallExpr node, List<Expr> args, Context ctx) {
        if (args.size() != 1) {
            return false;
        }
        Type type = args.get(0).getType();
        if (!type.isStringType() && !type.isNull()) {
            return false;
        }
        IntLiteral policy = SparkDateTimeFunctions.patternPolicy(ctx.semantics());
        if (policy != null) {
            return replace(node, FunctionSet.SPARK_UNIX_TIMESTAMP, Lists.newArrayList(args.get(0),
                    new StringLiteral(DEFAULT_TIMESTAMP_PATTERN), policy, evalMode(ctx.semantics(), false)));
        }
        return replace(node, FunctionSet.SPARK_UNIX_TIMESTAMP,
                Lists.newArrayList(args.get(0), evalMode(ctx.semantics(), false)));
    }

    /** Spark's TimestampFormatter.defaultPattern, the pattern of the one argument unix_timestamp. */
    private static final String DEFAULT_TIMESTAMP_PATTERN = "yyyy-MM-dd HH:mm:ss";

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
            requireLiteralParameter(FunctionSet.PERCENTILE_APPROX, args.get(1));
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
    // Spark's RoundCeil/RoundFloor (batch 9, R2), see rewriteCeilFloorScale.
    private static boolean rewriteCeilFloor(FunctionCallExpr node, List<Expr> args, String target, Context ctx) {
        if (args.size() == 2) {
            return rewriteCeilFloorScale(node, args, "spark_ceil".equals(target) ? ROUND_CEILING : ROUND_FLOOR, ctx);
        }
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

    /**
     * Spark's {@code ceil/floor/ceiling(x, scale)} (RoundCeil/RoundFloor since Spark 3.3, the same in 3.5.2 and
     * 4.2.0, b9/spark-expected.md e5-e8): x is first converted to a DECIMAL with Spark's implicit cast (TINYINT
     * DECIMAL(3,0), SMALLINT (5,0), INT (10,0), BIGINT (20,0), FLOAT (14,7), DOUBLE (30,15); the DOUBLE and FLOAT
     * conversion is the Spark cast spark_cast_decimal, NULL for NaN/Infinity, and for a value out of the range NULL in
     * LEGACY and [NUMERIC_VALUE_OUT_OF_RANGE] in ANSI), then rounded exactly by spark_decimal_round with the mode
     * CEILING or FLOOR and the RoundBase result type ({@link #sparkRoundType}), which is a DECIMAL even for an
     * integer and a scale of 0. The scale has to be a foldable non NULL INT, otherwise [NON_FOLDABLE_ARGUMENT].
     */
    private static boolean rewriteCeilFloorScale(FunctionCallExpr node, List<Expr> args, int mode, Context ctx) {
        Long scale = intScale(args.get(1));
        if (scale == null) {
            throw nonFoldableScale(node);
        }
        Expr value = args.get(0);
        Type type = value.getType();
        Expr decimal;
        if (type.isDecimalV3() && !type.isDecimal256()) {
            decimal = value;
        } else if (type.isNull()) {
            // batch 9 (Q4, T4): ceil(null, 1) is a NULL decimal(22,1), the NULL taking part as DECIMAL(38,18)
            decimal = typedNull(TypeFactory.createDecimalV3Type(PrimitiveType.DECIMAL128, 38, 18), ctx);
        } else if (type.isStringType()) {
            // batch 9 (Q4, T4): ceil('1.5', 1) is 1.5 decimal(22,1): a string is cast to DECIMAL(38,18) (Spark's
            // implicit cast of a string for a DECIMAL parameter, NULL in LEGACY and an error in ANSI when invalid)
            decimal = SparkTypeCoercion.castTo(value,
                    TypeFactory.createDecimalV3Type(PrimitiveType.DECIMAL128, 38, 18), ctx.semantics().ansi());
            if (decimal != value) {
                ctx.analyze(decimal);
            }
        } else if (isIntegral(type)) {
            Type integral = sparkIntegralType(value);
            int digits = integral.isTinyint() ? 3 : integral.isSmallint() ? 5 : integral.isInt() ? 10 : 20;
            // the integer always fits: the cast is exact, and DECIMAL128 is the width spark_decimal_round reads
            decimal = castTo(TypeFactory.createDecimalV3Type(PrimitiveType.DECIMAL128, digits, 0), value, ctx);
        } else if (type.isFloatingPointType()) {
            ScalarType target = type.isFloat() ? TypeFactory.createDecimalV3NarrowestType(14, 7)
                    : TypeFactory.createDecimalV3NarrowestType(30, 15);
            decimal = decimalCastFunction(value, target, ctx);
            if (decimal == null) {
                throw new SemanticException("%s(expr, scale) does not accept a %s argument in the Spark dialect",
                        node.getFunctionName().toLowerCase(Locale.ROOT), type.toSql());
            }
        } else {
            throw new SemanticException("%s(expr, scale) does not accept a %s argument in the Spark dialect",
                    node.getFunctionName().toLowerCase(Locale.ROOT), type.toSql());
        }
        return replaceDecimalRound(node, decimal, scale, mode, ctx);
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

    /**
     * Batch 28 (B0d, audit-b28.md section 0): a native percentile aggregate that a Spark statement reaches
     * (percentile_approx of a LARGEINT/DECIMALV2/DECIMAL256 child, percentile_approx_weighted, which is not a Spark
     * function) reads its constant parameter in the backend as a ConstColumn. A constant expression of the Spark dialect
     * (spark_divide(pi(), 2) for pi() / 2) is computed into a plain column there, which crashed the backend for
     * percentile_cont; so the parameter has to be a literal (or the cast of one) here.
     */
    private static void requireLiteralParameter(String function, Expr parameter) {
        if (!isLiteralValue(parameter)) {
            throw new SemanticException("Spark SQL syntax is not supported yet: %s with a parameter that is not a "
                    + "literal (%s) in the Spark dialect; write its value as a literal", function, sqlOf(parameter));
        }
    }

    /** A literal, the cast of one, or an array constructor of such values (a percentage array). */
    private static boolean isLiteralValue(Expr expr) {
        Expr value = expr instanceof CastExpr ? expr.getChild(0) : expr;
        if (value instanceof ArrayExpr) {
            return value.getChildren().stream().allMatch(SparkFunctionRewriter::isLiteralValue);
        }
        return value instanceof LiteralExpr;
    }

    /**
     * Batch 28 (B7, audit-b28.md section 2): Spark's any_value(x[, ignoreNulls]) is First(x, ignoreNulls), so with OVER
     * it is first_value(x) of the frame (window.sql 26, 30, 33-43, measured b28 I2); the native any_value is not a
     * window function ("not supported with OVER clause"). The aggregate keeps the native any_value, which already stood
     * for Spark's first; any_value(x, true) as an aggregate stays rejected like first(x, true).
     */
    private static boolean rewriteAnyValue(FunctionCallExpr node) {
        if (node.isAnalyticFnCall()) {
            return replace(node, "first_value", node.getChildren());
        }
        if (node.getIgnoreNulls()) {
            throw new SemanticException("any_value(..., ignoreNulls = true) is supported as a window function only");
        }
        return false;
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

}
