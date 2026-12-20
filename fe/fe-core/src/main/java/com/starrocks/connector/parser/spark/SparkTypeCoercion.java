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

import com.google.common.collect.Lists;
import com.starrocks.sql.ast.expression.CastExpr;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.IntLiteral;
import com.starrocks.type.ArrayType;
import com.starrocks.type.BooleanType;
import com.starrocks.type.DateType;
import com.starrocks.type.DecimalType;
import com.starrocks.type.FloatType;
import com.starrocks.type.IntegerType;
import com.starrocks.type.MapType;
import com.starrocks.type.NullType;
import com.starrocks.type.PrimitiveType;
import com.starrocks.type.ScalarType;
import com.starrocks.type.StructField;
import com.starrocks.type.StructType;
import com.starrocks.type.Type;
import com.starrocks.type.VarbinaryType;
import com.starrocks.type.VarcharType;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.function.BiFunction;

/**
 * Spark's type coercion rules (phase 2, T2): the common type of the operands of an arithmetic, comparison,
 * CASE/IF/COALESCE or complex type constructor, and the printable conversion that makes the operands that type.
 *
 * <p>The rules are a line by line port of Spark v4.2.0's {@code TypeCoercion} (ANSI off) and
 * {@code AnsiTypeCoercion}/{@code AnsiStringPromotionTypeCoercion} (ANSI on) to StarRocks types: Spark
 * {@code IntegerType} is {@link com.starrocks.type.IntegerType#INT}, {@code LongType} is
 * {@link com.starrocks.type.IntegerType#BIGINT}, {@code StringType} is
 * {@link com.starrocks.type.VarcharType#VARCHAR}, {@code DecimalType(p, s)} is a DECIMAL32/64/128(p, s) and
 * {@code TimestampType} is {@link com.starrocks.type.DateType#DATETIME}.
 *
 * <p>ANSI is a parameter, never read from the session: the caller passes the snapshot of the statement
 * ({@code SparkSemantics.of(node).ansi()}), so a view keeps the semantics of the session that created it.
 * This class is analysis time code and must not call {@code SparkSemantics.current()}.
 */
public final class SparkTypeCoercion {

    /** Spark's {@code DecimalType.MAX_PRECISION}. */
    private static final int SPARK_MAX_DECIMAL_PRECISION = 38;

    /** Spark's {@code DecimalType.MAX_SCALE}. */
    private static final int SPARK_MAX_DECIMAL_SCALE = 38;

    /**
     * Spark's {@code numericPrecedence} (Byte, Short, Int, Long, Float, Double) with LARGEINT inserted after
     * BIGINT; LARGEINT has no Spark equivalent and is only reachable from StarRocks metadata.
     */
    private static final List<PrimitiveType> NUMERIC_PRECEDENCE = List.of(
            PrimitiveType.TINYINT, PrimitiveType.SMALLINT, PrimitiveType.INT, PrimitiveType.BIGINT,
            PrimitiveType.LARGEINT, PrimitiveType.FLOAT, PrimitiveType.DOUBLE);

    private SparkTypeCoercion() {
    }

    /**
     * {@code findWiderTypeForTwo}: the wider type of two operands, used by IF, array/map/struct and IN. The
     * version only changes a decimal wider than 38 digits (Spark 3.5 keeps the fractional digits,
     * DecimalPrecision.scala:64-68; Spark 4.2 drops them, DecimalPrecisionTypeCoercion.scala:195-207).
     */
    public static Optional<Type> wider(Type a, Type b, boolean ansi, SparkSemantics.Version version) {
        return ansi ? ansiWider(a, b, version) : nonAnsiWider(a, b, version);
    }

    /** {@code findWiderCommonType}: the wider type of many operands, used by CASE, COALESCE, array and map. */
    public static Optional<Type> widerCommon(List<Type> types, boolean ansi, SparkSemantics.Version version) {
        if (!ansi) {
            // TypeCoercion.scala:175-186: findWiderTypeForTwo is not associative with strings, so the types
            // that contain a string are folded first (distinct), then the rest.
            LinkedHashSet<Type> stringTypes = new LinkedHashSet<>();
            List<Type> nonStringTypes = new ArrayList<>();
            for (Type type : types) {
                if (hasStringType(type)) {
                    stringTypes.add(type);
                } else {
                    nonStringTypes.add(type);
                }
            }
            List<Type> ordered = new ArrayList<>(stringTypes);
            ordered.addAll(nonStringTypes);
            return fold(ordered, (x, y) -> nonAnsiWider(x, y, version));
        }
        // AnsiTypeCoercion.scala:150-156 folds left directly.
        return fold(types, (x, y) -> ansiWider(x, y, version));
    }

    /**
     * {@code findWiderTypeWithoutStringPromotion}: the wider type of greatest/least, which do not promote
     * strings (a string mixed with another type is a data type mismatch in both ANSI modes). ANSI on uses
     * the ANSI findTightestCommonType, so int + float is a DOUBLE (measured on 3.5.2 and 4.2.0:
     * typeof(greatest(1, cast(1.5 as float))) is float without ANSI and double with it).
     */
    public static Optional<Type> widerWithoutStringPromotion(List<Type> types, boolean ansi,
                                                             SparkSemantics.Version version) {
        // TypeCoercionHelper.scala:205-221: findTightestCommonType, findWiderTypeForDecimal and the complex
        // recursion, with no string promotion at any level.
        return fold(types, (x, y) -> widerTypeWithoutStringPromotionForTwo(x, y, ansi, version));
    }

    /** {@code findCommonTypeForBinaryComparison}: the common type of a comparison's two operands. */
    public static Optional<Type> comparison(Type a, Type b, boolean ansi) {
        // A NULL literal takes the other side's type through findTightestCommonType
        // (TypeCoercion.scala:78-79), before the string branches below.
        if (a.isNull()) {
            return Optional.of(b);
        }
        if (b.isNull()) {
            return Optional.of(a);
        }
        if (ansi) {
            // AnsiTypeCoercion does not use findCommonTypeForBinaryComparison: the BinaryOperator branch
            // promotes a string first (AnsiStringPromotionTypeCoercion.scala:56-60) and the usual precedence
            // rules resolve the rest (AnsiTypeCoercion.scala:143-148).
            Optional<Type> promoted = ansiStringPromotion(a, b);
            return promoted.isPresent() ? promoted : tightestCommonType(a, b, true);
        }
        return nonAnsiComparison(a, b);
    }

    /**
     * The common type of the operands of a binary arithmetic operator, or empty when Spark's promotion does not
     * apply and the StarRocks arithmetic decides (an expression without a string operand; the integer width and
     * the decimal precision are later packages).
     *
     * <p>ANSI off: {@code StringPromotionTypeCoercion.scala:44-53} casts a StringType operand to DoubleType and
     * leaves the other operand alone, so a string with a number is a DOUBLE arithmetic (a string with a BOOLEAN
     * cannot be resolved after the cast). ANSI on: {@code AnsiStringPromotionTypeCoercion.scala:56-60, 92-108}
     * promotes both operands with {@code findWiderTypeForString}: string + integral -> LONG (BIGINT), string +
     * fractional (including DECIMAL) -> DOUBLE, string + NULL -> the string; only a numeric promotion is an
     * arithmetic operand type.
     */
    public static Optional<Type> arithmetic(Type a, Type b, boolean ansi) {
        if (!a.isStringType() && !b.isStringType()) {
            return Optional.empty();
        }
        if (!ansi) {
            if (a.isStringType() && b.isStringType()) {
                // the rule casts the left string to DOUBLE; the measured '1' + '2' is a double
                return Optional.of(FloatType.DOUBLE);
            }
            Type other = a.isStringType() ? b : a;
            // a NULL operand takes DOUBLE as well (measured: typeof('1' + null) is double)
            if (other.isNull() || other.isNumericType()) {
                return Optional.of(FloatType.DOUBLE);
            }
            return Optional.empty();
        }
        return ansiStringPromotion(a, b).filter(Type::isNumericType);
    }

    /**
     * The operand conversion of a TRY arithmetic form (try_add, try_subtract, try_multiply, try_divide, try_mod)
     * with ANSI on. Spark promotes the operands with the ANSI rule and evaluates the whole expression in TryEval, so
     * a string that is not a number of the target type gives NULL (try_divide('1.5', 2) and try_add('abc', 2.5D)
     * are NULL, try_divide(' 3 ', 2) is 1.5; 3.5.2 and 4.2.0, audit-b29.md section 13). A string to an integral type
     * is the strict TRY_CAST, which the native cast implements (the same values as Spark's try_cast); every other
     * conversion is the non-raising form of {@link #castTo}.
     */
    public static Expr tryCastTo(Expr e, Type target) {
        Type source = e.getType();
        if (source != null && source.isStringType() && (target.isBigint() || target.isInt()
                || target.isSmallint() || target.isTinyint())) {
            CastExpr cast = explicitCast(e, target);
            cast.setTryCast(true);
            return cast;
        }
        return castTo(e, target, false);
    }

    /**
     * The conversion of {@code e} to {@code target} that Spark inserts and that is printed in a view's SQL:
     * the Spark string to integer functions for a string to INT/BIGINT/TINYINT/SMALLINT source, an explicit
     * (non implicit) cast for everything else. The new nodes carry the snapshot of {@code e}.
     */
    public static Expr castTo(Expr e, Type target, boolean ansi) {
        Type source = e.getType();
        // Spark casts only when the type differs. StringType has no length in Spark, so any string target
        // is the same type.
        if (source != null && (source.equals(target) || (source.isStringType() && target.isStringType()))) {
            return e;
        }
        if (source != null && source.isStringType()) {
            // batch2-T2.md 3.3: string to INT/BIGINT uses Spark's own parser, the _ansi variant raises.
            if (target.isInt()) {
                return stringCast(e, ansi ? "spark_string_to_int_ansi" : "spark_string_to_int",
                        IntegerType.INT);
            }
            if (target.isBigint()) {
                return stringCast(e, ansi ? "spark_string_to_bigint_ansi" : "spark_string_to_bigint",
                        IntegerType.BIGINT);
            }
            // Only the ANSI TINYINT/SMALLINT variants check the range themselves; the lenient form parses an
            // INT and the enclosing TINYINT/SMALLINT CAST narrows it (functions.py:1608-1613).
            if (target.isTinyint()) {
                return ansi ? stringCast(e, "spark_string_to_tinyint_ansi", IntegerType.TINYINT)
                        : explicitCast(stringCast(e, "spark_string_to_int", IntegerType.INT), IntegerType.TINYINT);
            }
            if (target.isSmallint()) {
                return ansi ? stringCast(e, "spark_string_to_smallint_ansi", IntegerType.SMALLINT)
                        : explicitCast(stringCast(e, "spark_string_to_int", IntegerType.INT), IntegerType.SMALLINT);
            }
            // batch3-T3: the remaining targets use the Spark error-variant functions, which take the eval_mode
            // constant so the backend never reads a spark_* variable.
            int mode = ansi ? SparkEvalMode.ANSI.code() : SparkEvalMode.LEGACY.code();
            if (target.isDouble()) {
                return stringCastWithMode(e, "spark_string_to_double", FloatType.DOUBLE, mode);
            }
            if (target.isFloat()) {
                return stringCastWithMode(e, "spark_string_to_float", FloatType.FLOAT, mode);
            }
            if (target.isDecimalV3()) {
                // the registered return type is a bare DECIMAL128; the concrete target precision is pinned
                FunctionCallExpr call = stringCastWithMode(e, "spark_string_to_decimal", target, mode);
                call.setSparkPinnedReturnType(target);
                return call;
            }
            if (target.isDate()) {
                return stringCastWithMode(e, "spark_string_to_date", DateType.DATE, mode);
            }
            if (target.isDatetime()) {
                return stringCastWithMode(e, "spark_string_to_timestamp", DateType.DATETIME, mode);
            }
            if (target.isBoolean()) {
                return stringCastWithMode(e, "spark_string_to_boolean", BooleanType.BOOLEAN, mode);
            }
        }
        return explicitCast(e, target);
    }

    /**
     * {@code DecimalType.forType}: TINYINT/SMALLINT/INT/BIGINT (Spark's Byte/Short/Int/Long) as
     * decimal(3,0)/decimal(5,0)/decimal(10,0)/decimal(20,0), or null for a type that is not an integer.
     */
    static Type decimalOfIntegral(Type type) {
        if (!isIntegral(type)) {
            return null;
        }
        // Byte/Short/Int/Long are at most 20 digits, so the version's bounding never applies here.
        return boundedDecimal(integralDecimalPrecision(type), 0, SparkSemantics.Version.V4_2);
    }

    // ---------------------------------------------------------------- findWiderTypeForTwo

    // TypeCoercion.scala:168-173: findTightestCommonType, findWiderTypeForDecimal, stringPromotion, and
    // findTypeForComplex recursing with findWiderTypeForTwo itself.
    private static Optional<Type> nonAnsiWider(Type a, Type b, SparkSemantics.Version version) {
        Optional<Type> type = tightestCommonType(a, b, false);
        if (type.isPresent()) {
            return type;
        }
        type = widerTypeForDecimal(a, b, version);
        if (type.isPresent()) {
            return type;
        }
        type = stringPromotion(a, b);
        if (type.isPresent()) {
            return type;
        }
        return complexWider(a, b, (x, y) -> nonAnsiWider(x, y, version));
    }

    // AnsiTypeCoercion.scala:143-148: findTightestCommonType, findWiderTypeForDecimal,
    // AnsiStringPromotionTypeCoercion.findWiderTypeForString, and the complex recursion.
    private static Optional<Type> ansiWider(Type a, Type b, SparkSemantics.Version version) {
        Optional<Type> type = tightestCommonType(a, b, true);
        if (type.isPresent()) {
            return type;
        }
        type = widerTypeForDecimal(a, b, version);
        if (type.isPresent()) {
            return type;
        }
        type = ansiStringPromotion(a, b);
        if (type.isPresent()) {
            return type;
        }
        return complexWider(a, b, (x, y) -> ansiWider(x, y, version));
    }

    /** TypeCoercion.findTightestCommonType (the non ANSI rule, which map_contains_key uses in every mode). */
    public static Optional<Type> tightestCommonType(Type a, Type b) {
        return tightestCommonType(a, b, false);
    }

    // TypeCoercion.scala:76-109 / AnsiTypeCoercion.scala:101-141.
    private static Optional<Type> tightestCommonType(Type a, Type b, boolean ansi) {
        // TypeCoercion.scala:77-79: equal types and NULL
        if (a.equals(b)) {
            return Optional.of(a);
        }
        if (a.isNull()) {
            return Optional.of(b);
        }
        if (b.isNull()) {
            return Optional.of(a);
        }
        // TypeCoercion.scala:81: StringHelper.tightestCommonString (StringType has no constraint here)
        if (a.isStringType() && b.isStringType()) {
            return Optional.of(tightestString(a, b));
        }
        // batch 31 P31-52: BINARY has no length in Spark; StarRocks VARBINARY values of different lengths
        // (a column VARBINARY(1048576), a literal X'01' VARBINARY) are one Spark type, the unbounded VARBINARY
        if (a.isBinaryType() && b.isBinaryType()) {
            return Optional.of(VarbinaryType.VARBINARY);
        }
        // TypeCoercion.scala:83-86: an integral is widened to a decimal that holds it
        if (isIntegral(a) && b.isDecimalV3() && decimalWiderThanIntegral(b, a)) {
            return Optional.of(b);
        }
        if (a.isDecimalV3() && isIntegral(b) && decimalWiderThanIntegral(a, b)) {
            return Optional.of(a);
        }
        // TypeCoercion.scala:89-92: numericPrecedence for two non decimal numerics;
        // AnsiTypeCoercion.scala:117-124 widens an integral with a FLOAT to DOUBLE.
        if (a.isNumericType() && b.isNumericType()
                && !a.isDecimalOfAnyVersion() && !b.isDecimalOfAnyVersion()) {
            Type wider = numericWider(a, b);
            if (ansi && wider.isScalarType(PrimitiveType.FLOAT) && (isIntegral(a) || isIntegral(b))) {
                return Optional.of(FloatType.DOUBLE);
            }
            return Optional.of(wider);
        }
        // TypeCoercion.scala:94: DateType + TimestampType is TimestampType
        if (a.isDateType() && b.isDateType()) {
            return Optional.of(a.isDatetime() || b.isDatetime() ? DateType.DATETIME : DateType.DATE);
        }
        // TypeCoercion.scala:108: findTypeForComplex with findTightestCommonType
        return complexWider(a, b, (x, y) -> tightestCommonType(x, y, ansi));
    }

    // TypeCoercion.scala:112-119: a string wins over every atomic type except BOOLEAN and BINARY.
    private static Optional<Type> stringPromotion(Type a, Type b) {
        if (a.isStringType() && b.isStringType()) {
            return Optional.of(tightestString(a, b));
        }
        if (a.isStringType() && isPromotableAtomicType(b)) {
            return Optional.of(a);
        }
        if (b.isStringType() && isPromotableAtomicType(a)) {
            return Optional.of(b);
        }
        return Optional.empty();
    }

    // TypeCoercion.scala:112-119: AtomicType, but neither BinaryType nor BooleanType
    private static boolean isPromotableAtomicType(Type type) {
        return type.isScalarType() && !type.isBoolean() && !type.isBinaryType();
    }

    // AnsiStringPromotionTypeCoercion.scala:92-109.
    private static Optional<Type> ansiStringPromotion(Type a, Type b) {
        if (a.isStringType() && b.isStringType()) {
            return Optional.of(tightestString(a, b));
        }
        if (a.isStringType() && b.isNull()) {
            return Optional.of(a);
        }
        if (b.isStringType() && a.isNull()) {
            return Optional.of(b);
        }
        if (a.isStringType()) {
            return ansiStringWith(b);
        }
        if (b.isStringType()) {
            return ansiStringWith(a);
        }
        return Optional.empty();
    }

    // AnsiStringPromotionTypeCoercion.scala:94-105: string + integral -> LONG, string + fractional
    // (including DECIMAL) -> DOUBLE, string + another atomic type -> that type.
    private static Optional<Type> ansiStringWith(Type other) {
        if (isIntegral(other)) {
            return Optional.of(IntegerType.BIGINT);
        }
        if (isFractional(other)) {
            return Optional.of(FloatType.DOUBLE);
        }
        if (other.isTime()) {
            // AnsiIntervalType is not an AtomicType in Spark
            return Optional.empty();
        }
        if (other.isScalarType()) {
            return Optional.of(other);
        }
        return Optional.empty();
    }

    // TypeCoercion.scala:138-166.
    private static Optional<Type> nonAnsiComparison(Type a, Type b) {
        // TypeCoercion.scala:140-147: a string with DATE/TIMESTAMP uses the date type
        // (spark.sql.legacy.castDatetimeToString is false, the Spark default)
        if (a.isStringType() && b.isDate()) {
            return Optional.of(b);
        }
        if (a.isDate() && b.isStringType()) {
            return Optional.of(a);
        }
        if (a.isStringType() && b.isDatetime()) {
            return Optional.of(b);
        }
        if (a.isDatetime() && b.isStringType()) {
            return Optional.of(a);
        }
        // TypeCoercion.scala:151-154: DATE and TIMESTAMP compare as TIMESTAMP
        if (a.isDatetime() && b.isDate()) {
            return Optional.of(a);
        }
        if (a.isDate() && b.isDatetime()) {
            return Optional.of(b);
        }
        // TypeCoercion.scala:156-160: there is no proper decimal type, DOUBLE is the best choice
        if (a.isDecimalV3() && ((ScalarType) a).getScalarScale() > 0 && b.isStringType()) {
            return Optional.of(FloatType.DOUBLE);
        }
        if (b.isDecimalV3() && ((ScalarType) b).getScalarScale() > 0 && a.isStringType()) {
            return Optional.of(FloatType.DOUBLE);
        }
        // TypeCoercion.scala:162: two strings
        if (a.isStringType() && b.isStringType()) {
            return Optional.of(tightestString(a, b));
        }
        // TypeCoercion.scala:163-164: a string is promoted to the other atomic type
        if (a.isStringType() && canPromoteAsInBinaryComparison(b)) {
            return Optional.of(b);
        }
        if (b.isStringType() && canPromoteAsInBinaryComparison(a)) {
            return Optional.of(a);
        }
        return Optional.empty();
    }

    // TypeCoercion.scala:122-131
    private static boolean canPromoteAsInBinaryComparison(Type type) {
        if (type.isTime()) {
            // an interval type cannot be picked from a string
            return false;
        }
        if (type.isStringType()) {
            return false;
        }
        return type.isScalarType();
    }

    // ---------------------------------------------------------------- decimal

    // TypeCoercionHelper.scala:186-198: decimal with decimal, integral with decimal, and float/double
    // with decimal is DOUBLE.
    private static Optional<Type> widerTypeForDecimal(Type a, Type b, SparkSemantics.Version version) {
        if (a.isDecimalV3() && b.isDecimalV3()) {
            return Optional.of(widerDecimalType(a, b, version));
        }
        if (isIntegral(a) && b.isDecimalV3()) {
            return Optional.of(widerDecimalType(decimalOfIntegral(a), b, version));
        }
        if (a.isDecimalV3() && isIntegral(b)) {
            return Optional.of(widerDecimalType(decimalOfIntegral(b), a, version));
        }
        if ((a.isFloatingPointType() && b.isDecimalV3())
                || (a.isDecimalV3() && b.isFloatingPointType())) {
            return Optional.of(FloatType.DOUBLE);
        }
        return Optional.empty();
    }

    // DecimalPrecision.scala:64-68 (3.5) / DecimalPrecisionTypeCoercion.scala:195-207 (4.2):
    // scale = max(s1, s2), precision = max(p1-s1, p2-s2) + scale, then the version's bounding.
    private static Type widerDecimalType(Type a, Type b, SparkSemantics.Version version) {
        ScalarType first = (ScalarType) a;
        ScalarType second = (ScalarType) b;
        int scale = Math.max(first.getScalarScale(), second.getScalarScale());
        int range = Math.max(first.getScalarPrecision() - first.getScalarScale(),
                second.getScalarPrecision() - second.getScalarScale());
        return boundedDecimal(range + scale, scale, version);
    }

    // DecimalType.bounded (3.5, DecimalType.scala:145-147) caps both digits independently, so a decimal
    // wider than 38 digits keeps its scale: decimal(38,0) + decimal(38,10) is decimal(38,10).
    // DecimalType.boundedPreferIntegralDigits (4.2, DecimalType.scala:148-158, the default when
    // legacy.retainFractionDigitsFirst is off) drops the fractional digits instead: decimal(38,0).
    // The physical type follows the precision (Spark has one DecimalType, StarRocks has DECIMAL32/64/128).
    private static Type boundedDecimal(int precision, int scale, SparkSemantics.Version version) {
        int boundedScale = Math.min(scale, SPARK_MAX_DECIMAL_SCALE);
        if (version == SparkSemantics.Version.V4_2 && precision > SPARK_MAX_DECIMAL_PRECISION) {
            boundedScale = Math.max(0, scale - (precision - SPARK_MAX_DECIMAL_PRECISION));
        }
        int boundedPrecision = Math.min(precision, SPARK_MAX_DECIMAL_PRECISION);
        return new DecimalType(PrimitiveType.getDecimalPrimitiveType(boundedPrecision),
                boundedPrecision, boundedScale);
    }

    // DecimalType.scala:69-78 (isWiderThan): the integral part of the decimal holds the integral type and
    // the decimal scale is not narrower than the integral scale (0).
    private static boolean decimalWiderThanIntegral(Type decimal, Type integral) {
        ScalarType type = (ScalarType) decimal;
        return type.getScalarPrecision() - type.getScalarScale() >= integralDecimalPrecision(integral)
                && type.getScalarScale() >= 0;
    }

    // DecimalType.forType: Byte -> 3, Short -> 5, Int -> 10, Long -> 20 (DecimalType.scala:123-140).
    // LARGEINT maps to 38 digits: it has no Spark equivalent.
    private static int integralDecimalPrecision(Type integral) {
        switch (integral.getPrimitiveType()) {
            case TINYINT:
                return 3;
            case SMALLINT:
                return 5;
            case INT:
                return 10;
            case BIGINT:
                return 20;
            case LARGEINT:
                return 38;
            default:
                throw new IllegalArgumentException("not an integer type: " + integral);
        }
    }

    // ---------------------------------------------------------------- helpers

    private static boolean isIntegral(Type type) {
        return type.isIntegerType() || type.isLargeIntType();
    }

    // Spark's FractionalType is Float, Double and Decimal (DataType.scala); the DECIMAL branches are
    // handled before this is used.
    private static boolean isFractional(Type type) {
        return type.isFloatingPointType() || type.isDecimalV3();
    }

    // TypeCoercion.scala:89-92: the later type in the numeric precedence list wins.
    private static Type numericWider(Type a, Type b) {
        int aIndex = NUMERIC_PRECEDENCE.indexOf(a.getPrimitiveType());
        int bIndex = NUMERIC_PRECEDENCE.indexOf(b.getPrimitiveType());
        return aIndex >= bIndex ? a : b;
    }

    // StringHelper.tightestCommonString. StarRocks has a single unbounded string type for the Spark dialect.
    private static Type tightestString(Type a, Type b) {
        return a.equals(b) ? a : VarcharType.VARCHAR;
    }

    // TypeCoercion.scala:325-331: StringType, or an ArrayType whose element type contains a string.
    private static boolean hasStringType(Type type) {
        if (type.isStringType()) {
            return true;
        }
        if (type.isArrayType()) {
            return hasStringType(((ArrayType) type).getItemType());
        }
        return false;
    }

    private static Optional<Type> fold(List<Type> types, BiFunction<Type, Type, Optional<Type>> widen) {
        Type current = NullType.NULL;
        for (Type type : types) {
            Optional<Type> next = widen.apply(current, type);
            if (next.isEmpty()) {
                return Optional.empty();
            }
            current = next.get();
        }
        return Optional.of(current);
    }

    // TypeCoercionHelper.scala:205-221
    private static Optional<Type> widerTypeWithoutStringPromotionForTwo(Type a, Type b, boolean ansi,
                                                                        SparkSemantics.Version version) {
        Optional<Type> type = tightestCommonType(a, b, ansi);
        if (type.isPresent()) {
            return type;
        }
        type = widerTypeForDecimal(a, b, version);
        if (type.isPresent()) {
            return type;
        }
        return complexWider(a, b, (x, y) -> widerTypeWithoutStringPromotionForTwo(x, y, ansi, version));
    }

    // TypeCoercionHelper.scala:137-179: arrays, maps and structs widen their elements recursively.
    private static Optional<Type> complexWider(Type a, Type b,
                                               BiFunction<Type, Type, Optional<Type>> widen) {
        if (a.isArrayType() && b.isArrayType()) {
            Optional<Type> item = widen.apply(((ArrayType) a).getItemType(), ((ArrayType) b).getItemType());
            return item.map(type -> (Type) new ArrayType(type));
        }
        if (a.isMapType() && b.isMapType()) {
            Optional<Type> key = widen.apply(((MapType) a).getKeyType(), ((MapType) b).getKeyType());
            if (key.isEmpty()) {
                return Optional.empty();
            }
            Optional<Type> value = widen.apply(((MapType) a).getValueType(), ((MapType) b).getValueType());
            return value.map(type -> (Type) new MapType(key.get(), type));
        }
        if (a.isStructType() && b.isStructType()) {
            List<StructField> left = ((StructType) a).getFields();
            List<StructField> right = ((StructType) b).getFields();
            if (left.size() != right.size()) {
                return Optional.empty();
            }
            List<StructField> fields = new ArrayList<>(left.size());
            for (int i = 0; i < left.size(); i++) {
                // SQLConf.resolver: the Spark default is case insensitive
                if (!left.get(i).getName().equalsIgnoreCase(right.get(i).getName())) {
                    return Optional.empty();
                }
                Optional<Type> fieldType = widen.apply(left.get(i).getType(), right.get(i).getType());
                if (fieldType.isEmpty()) {
                    return Optional.empty();
                }
                fields.add(new StructField(left.get(i).getName(), fieldType.get()));
            }
            return Optional.of(new StructType(Lists.newArrayList(fields)));
        }
        return Optional.empty();
    }

    // ---------------------------------------------------------------- castTo

    // The generated call is analyzed later; its known return type lets an enclosing CAST be built now.
    private static FunctionCallExpr stringCast(Expr e, String function, Type returnType) {
        FunctionCallExpr call = new FunctionCallExpr(function, Lists.newArrayList(e));
        call.setType(returnType);
        call.setDialectContext(SparkSemantics.of(e));
        return call;
    }

    // batch3-T3: spark_string_to_<t>(value, eval_mode); the mode literal is TINYINT like the registered argument.
    private static FunctionCallExpr stringCastWithMode(Expr e, String function, Type returnType, int mode) {
        FunctionCallExpr call = new FunctionCallExpr(function,
                Lists.newArrayList(e, new IntLiteral(mode)));
        call.setType(returnType);
        call.setDialectContext(SparkSemantics.of(e));
        return call;
    }

    // An explicit cast is printed by AST2StringVisitor; an implicit one is omitted from the view's SQL. It is
    // built from a resolved type and therefore has no TypeDef; ExpressionAnalyzer#visitCastExpr reads the type
    // field of such a cast when the expression is analyzed a second time (a view or an aggregate argument).
    private static CastExpr explicitCast(Expr e, Type target) {
        CastExpr cast = new CastExpr(target, e);
        cast.setImplicit(false);
        cast.setDialectContext(SparkSemantics.of(e));
        return cast;
    }
}
