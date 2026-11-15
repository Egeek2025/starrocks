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
import com.starrocks.qe.SessionVariable;
import com.starrocks.sql.ast.expression.CastExpr;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.ExprToSql;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.IntLiteral;
import com.starrocks.sql.ast.expression.StringLiteral;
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
import com.starrocks.type.VarcharType;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

/**
 * Spark type coercion (phase 2, T2). Every expected value is a Spark v4.2.0 measurement from
 * {@code research/evidence-p2/out-t2-{35,42}-{false,true}.txt} and {@code research/ansi-probe/cmp-an.txt}
 * (3.5 and 4.2 agree), or an example of the corresponding rule in
 * {@code sql/catalyst/src/main/scala/org/apache/spark/sql/catalyst/analysis/TypeCoercion.scala} and friends.
 */
public class SparkTypeCoercionTest {

    /** The version rules only differ on a decimal wider than 38 digits; the other tables are shared. */
    private static final SparkSemantics.Version V42 = SparkSemantics.Version.V4_2;

    private static final SparkSemantics.Version V35 = SparkSemantics.Version.V3_5;

    private static Type varchar() {
        return VarcharType.VARCHAR;
    }

    private static Type decimal(PrimitiveType primitiveType, int precision, int scale) {
        return new DecimalType(primitiveType, precision, scale);
    }

    private static Type decimal(int precision, int scale) {
        return decimal(PrimitiveType.getDecimalPrimitiveType(precision), precision, scale);
    }

    private static Type array(Type itemType) {
        return new ArrayType(itemType);
    }

    private static Type map(Type keyType, Type valueType) {
        return new MapType(keyType, valueType);
    }

    private static Type struct(StructField... fields) {
        return new StructType(Lists.newArrayList(fields));
    }

    private static Type varBinary() {
        return new ScalarType(PrimitiveType.VARBINARY);
    }

    private static List<Type> types(Type... types) {
        return Arrays.asList(types);
    }

    private static void assertWider(Type expected, Type a, Type b, boolean ansi) {
        Assertions.assertEquals(Optional.of(expected), SparkTypeCoercion.wider(a, b, ansi, V42),
                "wider(" + a + ", " + b + ", ansi=" + ansi + ")");
        Assertions.assertEquals(Optional.of(expected), SparkTypeCoercion.wider(b, a, ansi, V42),
                "wider(" + b + ", " + a + ", ansi=" + ansi + ")");
    }

    private static void assertWiderCommon(Type expected, boolean ansi, Type... types) {
        Assertions.assertEquals(Optional.of(expected),
                SparkTypeCoercion.widerCommon(types(types), ansi, V42),
                "widerCommon(" + Arrays.toString(types) + ", ansi=" + ansi + ")");
    }

    private static void assertNoWider(Type a, Type b, boolean ansi) {
        Assertions.assertEquals(Optional.empty(), SparkTypeCoercion.wider(a, b, ansi, V42),
                "wider(" + a + ", " + b + ", ansi=" + ansi + ") should not resolve");
    }

    private static void assertComparison(Type expected, Type a, Type b, boolean ansi) {
        Assertions.assertEquals(Optional.of(expected), SparkTypeCoercion.comparison(a, b, ansi),
                "comparison(" + a + ", " + b + ", ansi=" + ansi + ")");
        Assertions.assertEquals(Optional.of(expected), SparkTypeCoercion.comparison(b, a, ansi),
                "comparison(" + b + ", " + a + ", ansi=" + ansi + ")");
    }

    private static void assertNoComparison(Type a, Type b, boolean ansi) {
        Assertions.assertEquals(Optional.empty(), SparkTypeCoercion.comparison(a, b, ansi),
                "comparison(" + a + ", " + b + ", ansi=" + ansi + ") should not resolve");
    }

    private static void assertNoCommonWithoutStringPromotion(Type a, Type b) {
        Assertions.assertEquals(Optional.empty(),
                SparkTypeCoercion.widerWithoutStringPromotion(types(a, b), false, V42),
                "widerWithoutStringPromotion(" + a + ", " + b + ") should not resolve");
    }

    // ---------------------------------------------------------------- numeric widening

    @Test
    public void testTightestCommonNumericTypes() {
        // TypeCoercion.scala:76-109 (numericPrecedence = Byte, Short, Int, Long, Float, Double)
        assertWider(IntegerType.INT, IntegerType.INT, IntegerType.INT, false);
        assertWider(IntegerType.INT, IntegerType.INT, IntegerType.INT, true);
        assertWider(FloatType.DOUBLE, IntegerType.INT, FloatType.DOUBLE, false);
        assertWider(FloatType.DOUBLE, IntegerType.BIGINT, FloatType.DOUBLE, true);
        // t2.sql line 14: typeof(1L + 1.5D) = double (the decimal(3,1) of 1 + 1.5 is the
        // addition's own result type, DecimalPrecision, not a wider type)
        assertWider(FloatType.DOUBLE, IntegerType.BIGINT, FloatType.DOUBLE, false);
        // t2.sql line 14: typeof(cast(1 as tinyint) + cast(1 as smallint)) = smallint
        assertWider(IntegerType.SMALLINT, IntegerType.TINYINT, IntegerType.SMALLINT, false);
        assertWider(IntegerType.SMALLINT, IntegerType.TINYINT, IntegerType.SMALLINT, true);
        // AnsiTypeCoercion.scala:117-124: an integral with a FLOAT is widened to DOUBLE in ANSI mode
        assertWider(FloatType.FLOAT, IntegerType.INT, FloatType.FLOAT, false);
        assertWider(FloatType.DOUBLE, IntegerType.INT, FloatType.FLOAT, true);
        // null literals take the other type (TypeCoercion.scala:78-79)
        assertWider(IntegerType.INT, NullType.NULL, IntegerType.INT, false);
        assertWider(varchar(), NullType.NULL, varchar(), true);
        assertWider(NullType.NULL, NullType.NULL, NullType.NULL, false);
    }

    @Test
    public void testDecimalWidening() {
        // TypeCoercionHelper.scala:186-198 + DecimalPrecisionTypeCoercion.scala:190-198:
        // scale = max(s1, s2), precision = max(p1-s1, p2-s2) + scale
        // t2.sql line 15: typeof(case when true then 1 else 1.5 end) = decimal(11,1)
        assertWider(decimal(PrimitiveType.DECIMAL64, 11, 1), IntegerType.INT, decimal(2, 1), false);
        assertWider(decimal(PrimitiveType.DECIMAL64, 11, 1), IntegerType.INT, decimal(2, 1), true);
        // t2.sql line 15: typeof(case when true then 1L else 1.5 end) = decimal(21,1)
        assertWider(decimal(PrimitiveType.DECIMAL128, 21, 1), IntegerType.BIGINT, decimal(2, 1), false);
        // DecimalType.forType(Byte/Short/Int/Long) = decimal(3/5/10/20, 0)
        assertWider(decimal(PrimitiveType.DECIMAL32, 4, 1), IntegerType.TINYINT, decimal(2, 1), false);
        assertWider(decimal(PrimitiveType.DECIMAL32, 6, 1), IntegerType.SMALLINT, decimal(2, 1), false);
        assertWider(decimal(PrimitiveType.DECIMAL64, 11, 3), decimal(10, 2), decimal(5, 3), false);
        // Spark 4.2's DecimalType.boundedPreferIntegralDigits (DecimalType.scala:148-158) keeps the
        // integral digits first, so widening decimal(38,0) with decimal(2,1) stays decimal(38,0).
        // t2.sql line 14's decimal(38,1) is the addition's result type (DecimalPrecision), not a wider
        // type; that decimal precision difference is deferred (batch2-T2.md 1).
        assertWider(decimal(PrimitiveType.DECIMAL128, 38, 0), decimal(38, 0), decimal(2, 1), false);
        assertWider(decimal(PrimitiveType.DECIMAL128, 38, 0), decimal(38, 0), decimal(2, 1), true);
        // TypeCoercionHelper.scala:194-195: a decimal with a fractional type is a DOUBLE
        assertWider(FloatType.DOUBLE, FloatType.DOUBLE, decimal(2, 1), false);
        assertWider(FloatType.DOUBLE, FloatType.DOUBLE, decimal(2, 1), true);
    }

    @Test
    public void testIntegralTypesMapToSparkDecimalTypes() {
        // DecimalType.forType: ByteType -> decimal(3,0), ShortType -> decimal(5,0),
        // IntegerType -> decimal(10,0), LongType -> decimal(20,0) (DecimalType.scala:123-140)
        Assertions.assertEquals(decimal(PrimitiveType.DECIMAL32, 3, 0),
                SparkTypeCoercion.decimalOfIntegral(IntegerType.TINYINT));
        Assertions.assertEquals(decimal(PrimitiveType.DECIMAL32, 5, 0),
                SparkTypeCoercion.decimalOfIntegral(IntegerType.SMALLINT));
        Assertions.assertEquals(decimal(PrimitiveType.DECIMAL64, 10, 0),
                SparkTypeCoercion.decimalOfIntegral(IntegerType.INT));
        Assertions.assertEquals(decimal(PrimitiveType.DECIMAL128, 20, 0),
                SparkTypeCoercion.decimalOfIntegral(IntegerType.BIGINT));
        Assertions.assertNull(SparkTypeCoercion.decimalOfIntegral(FloatType.DOUBLE));
    }

    // ---------------------------------------------------------------- string promotion

    @Test
    public void testStringPromotionNonAnsi() {
        // TypeCoercion.scala:112-119: a string wins over every atomic type except BOOLEAN and BINARY
        assertWider(varchar(), varchar(), IntegerType.INT, false);
        assertWider(varchar(), IntegerType.INT, varchar(), false);
        assertWider(varchar(), varchar(), DateType.DATE, false);
        assertWider(varchar(), varchar(), decimal(2, 1), false);
        assertNoWider(varchar(), BooleanType.BOOLEAN, false);
        assertNoWider(varchar(), varBinary(), false);
        // t2.sql line 8: typeof(nvl('1',1)) = string, typeof(coalesce('1',2)) = string
        assertWiderCommon(varchar(), false, varchar(), IntegerType.INT);
        assertWiderCommon(varchar(), false, varchar(), IntegerType.INT, IntegerType.BIGINT);
        // list follows a partition: the string types fold first, then the rest
        // (TypeCoercion.scala:175-186)
        assertWiderCommon(varchar(), false, IntegerType.INT, IntegerType.BIGINT, varchar());
    }

    @Test
    public void testStringPromotionAnsi() {
        // AnsiStringPromotionTypeCoercion.scala:92-109: string + integral -> LONG,
        // string + fractional (including DECIMAL) -> DOUBLE, string + other atomic -> that type
        assertWider(IntegerType.BIGINT, varchar(), IntegerType.INT, true);
        assertWider(IntegerType.BIGINT, varchar(), IntegerType.TINYINT, true);
        assertWider(IntegerType.BIGINT, varchar(), IntegerType.BIGINT, true);
        assertWider(FloatType.DOUBLE, varchar(), FloatType.DOUBLE, true);
        assertWider(FloatType.DOUBLE, varchar(), decimal(2, 1), true);
        assertWider(DateType.DATE, varchar(), DateType.DATE, true);
        assertWider(DateType.DATETIME, varchar(), DateType.DATETIME, true);
        assertWider(BooleanType.BOOLEAN, varchar(), BooleanType.BOOLEAN, true);
        assertWider(varchar(), varchar(), NullType.NULL, true);
        // t2.sql line 8: ANSI mode typeof(nvl('1',1)) = bigint, typeof(nvl(1,'1')) = bigint
        assertWiderCommon(IntegerType.BIGINT, true, varchar(), IntegerType.INT);
        assertWiderCommon(IntegerType.BIGINT, true, IntegerType.INT, varchar());
        // AnsiTypeCoercion.scala:150-156 folds left, so INT + BIGINT + string is BIGINT
        assertWiderCommon(IntegerType.BIGINT, true, IntegerType.INT, IntegerType.BIGINT, varchar());
    }

    @Test
    public void testCommonNumericType() {
        // t2.sql line 8: typeof(coalesce(1, 2L, 1.5)) = decimal(21,1)
        assertWiderCommon(decimal(PrimitiveType.DECIMAL128, 21, 1), false,
                IntegerType.INT, IntegerType.BIGINT, decimal(2, 1));
        assertWiderCommon(decimal(PrimitiveType.DECIMAL128, 21, 1), true,
                IntegerType.INT, IntegerType.BIGINT, decimal(2, 1));
        // t2.sql line 15: typeof(case when true then 1 else null end) = int
        assertWiderCommon(IntegerType.INT, false, IntegerType.INT, NullType.NULL);
        assertWiderCommon(IntegerType.INT, true, IntegerType.INT, NullType.NULL);
        Assertions.assertEquals(Optional.of(NullType.NULL),
                SparkTypeCoercion.widerCommon(Collections.emptyList(), false, V42));
        Assertions.assertEquals(Optional.of(NullType.NULL),
                SparkTypeCoercion.widerCommon(Collections.emptyList(), true, V42));
    }

    // ---------------------------------------------------------------- comparison

    @Test
    public void testComparisonNonAnsi() {
        // TypeCoercion.scala:138-166
        // t2.sql line 3: 1 = '1' and 1 = '1.5' are true: the string is cast to INT, not VARCHAR
        assertComparison(IntegerType.INT, IntegerType.INT, varchar(), false);
        assertComparison(IntegerType.BIGINT, IntegerType.BIGINT, varchar(), false);
        assertComparison(FloatType.DOUBLE, FloatType.DOUBLE, varchar(), false);
        // a DECIMAL with a scale is compared as DOUBLE (TypeCoercion.scala:156-160)
        assertComparison(FloatType.DOUBLE, decimal(2, 1), varchar(), false);
        // t2.sql line 5: date'2026-01-01' = '2026-01-01' -> DATE, timestamp > '2026-01-01' -> DATETIME
        assertComparison(DateType.DATE, DateType.DATE, varchar(), false);
        assertComparison(DateType.DATETIME, DateType.DATETIME, varchar(), false);
        assertComparison(DateType.DATETIME, DateType.DATETIME, DateType.DATE, false);
        // t2.sql line 7: true = 'true' is a BOOLEAN comparison
        assertComparison(BooleanType.BOOLEAN, BooleanType.BOOLEAN, varchar(), false);
        // TypeCoercion.scala:148-149: a string with NULL is the string
        assertComparison(varchar(), varchar(), NullType.NULL, false);
        // a NULL literal takes the other side's type (TypeCoercion.scala:78-79)
        assertComparison(IntegerType.INT, IntegerType.INT, NullType.NULL, false);
        // BinaryType is an AtomicType, so a string is promoted to BINARY here
        // (TypeCoercion.scala:122-131, 163-164)
        assertComparison(varBinary(), varchar(), varBinary(), false);
    }

    @Test
    public void testComparisonAnsi() {
        // AnsiStringPromotionTypeCoercion.scala:92-109 through the BinaryOperator branch (line 56-60)
        // cmp-an.txt 55-58 (query 10): ANSI 1 = '1.5' casts the string to BIGINT and raises
        // CAST_INVALID_INPUT
        assertComparison(IntegerType.BIGINT, IntegerType.INT, varchar(), true);
        assertComparison(FloatType.DOUBLE, varchar(), FloatType.DOUBLE, true);
        // 1.5 = '1.5' is a DOUBLE comparison (a DECIMAL is a FractionalType)
        assertComparison(FloatType.DOUBLE, decimal(2, 1), varchar(), true);
        assertComparison(DateType.DATE, DateType.DATE, varchar(), true);
        assertComparison(DateType.DATETIME, DateType.DATETIME, varchar(), true);
        assertComparison(DateType.DATETIME, DateType.DATETIME, DateType.DATE, true);
        // t2.sql line 7: true = 'true' is true in both modes
        assertComparison(BooleanType.BOOLEAN, BooleanType.BOOLEAN, varchar(), true);
        assertComparison(FloatType.DOUBLE, IntegerType.INT, FloatType.DOUBLE, true);
        // t2.sql line 3: ANSI 1 = '1' casts the string to BIGINT (the CAST_INVALID_INPUT of '1.5'
        // names BIGINT); t2.sql line 6: true = 1 is BINARY_OP_DIFF_TYPES
        assertNoComparison(IntegerType.INT, BooleanType.BOOLEAN, true);
        assertNoComparison(decimal(2, 1), BooleanType.BOOLEAN, true);
    }

    // ---------------------------------------------------------------- greatest / least

    @Test
    public void testGreatestLeastDoNotPromoteStrings() {
        // TypeCoercionHelper.scala:205-221; cmp-an.txt 127-138 (queries 22/23) and t2.sql line 11:
        // greatest(1,'2') and
        // least('a',1) raise DATATYPE_MISMATCH.DATA_DIFF_TYPES in both ANSI modes
        assertNoCommonWithoutStringPromotion(IntegerType.INT, varchar());
        assertNoCommonWithoutStringPromotion(DateType.DATE, varchar());
        assertNoCommonWithoutStringPromotion(array(IntegerType.INT), array(varchar()));
        Assertions.assertEquals(Optional.of(FloatType.DOUBLE),
                SparkTypeCoercion.widerWithoutStringPromotion(
                        types(IntegerType.INT, FloatType.DOUBLE), false, V42));
        Assertions.assertEquals(Optional.of(IntegerType.BIGINT),
                SparkTypeCoercion.widerWithoutStringPromotion(
                        types(IntegerType.INT, IntegerType.BIGINT), false, V42));
        Assertions.assertEquals(Optional.of(decimal(PrimitiveType.DECIMAL64, 11, 1)),
                SparkTypeCoercion.widerWithoutStringPromotion(
                        types(IntegerType.INT, decimal(2, 1)), false, V42));
        Assertions.assertEquals(Optional.of(array(IntegerType.BIGINT)),
                SparkTypeCoercion.widerWithoutStringPromotion(
                        types(array(IntegerType.INT), array(IntegerType.BIGINT)), false, V42));
        Assertions.assertEquals(Optional.of(IntegerType.BIGINT),
                SparkTypeCoercion.widerWithoutStringPromotion(
                        types(NullType.NULL, IntegerType.BIGINT), false, V42));
        Assertions.assertEquals(Optional.of(NullType.NULL),
                SparkTypeCoercion.widerWithoutStringPromotion(Collections.emptyList(), false, V42));
    }

    @Test
    public void testGreatestLeastFollowTheAnsiTightestCommonType() {
        // Measured on Spark 3.5.2 and 4.2.0, both ANSI settings, /tmp/t2probe/n3-{35,42}-{false,true}.txt:
        // typeof(greatest(1, cast(1.5 as float))) is float without ANSI and double with it; the pair is
        // resolved by findTightestCommonType (AnsiTypeCoercion.scala:117-124 widens an integral with a
        // FLOAT to DOUBLE), so the same ANSI switch applies to the no-string-promotion rule.
        Assertions.assertEquals(Optional.of(FloatType.FLOAT),
                SparkTypeCoercion.widerWithoutStringPromotion(
                        types(IntegerType.INT, FloatType.FLOAT), false, V42));
        Assertions.assertEquals(Optional.of(FloatType.DOUBLE),
                SparkTypeCoercion.widerWithoutStringPromotion(
                        types(IntegerType.INT, FloatType.FLOAT), true, V42));
        // typeof(greatest(1L, 1.5D)) is double and typeof(least(cast(1 as tinyint), 1L)) is bigint in both
        // ANSI settings of both versions
        Assertions.assertEquals(Optional.of(FloatType.DOUBLE),
                SparkTypeCoercion.widerWithoutStringPromotion(
                        types(IntegerType.BIGINT, FloatType.DOUBLE), false, V42));
        Assertions.assertEquals(Optional.of(FloatType.DOUBLE),
                SparkTypeCoercion.widerWithoutStringPromotion(
                        types(IntegerType.BIGINT, FloatType.DOUBLE), true, V42));
        Assertions.assertEquals(Optional.of(IntegerType.BIGINT),
                SparkTypeCoercion.widerWithoutStringPromotion(
                        types(IntegerType.TINYINT, IntegerType.BIGINT), false, V42));
        Assertions.assertEquals(Optional.of(IntegerType.BIGINT),
                SparkTypeCoercion.widerWithoutStringPromotion(
                        types(IntegerType.TINYINT, IntegerType.BIGINT), true, V42));
        // the ANSI switch is the same on both versions (the probes above are identical)
        Assertions.assertEquals(Optional.of(FloatType.FLOAT),
                SparkTypeCoercion.widerWithoutStringPromotion(
                        types(IntegerType.INT, FloatType.FLOAT), false, V35));
        Assertions.assertEquals(Optional.of(FloatType.DOUBLE),
                SparkTypeCoercion.widerWithoutStringPromotion(
                        types(IntegerType.INT, FloatType.FLOAT), true, V35));
    }

    @Test
    public void testDecimalWiderThan38DigitsFollowsTheSparkVersion() {
        // Measured with /tmp/t2probe/n3.sql (raw output /tmp/t2probe/n3-{35,42}-{false,true}.txt), both ANSI
        // settings:
        //   select typeof(greatest(cast(1 as decimal(38,0)), cast(1 as decimal(38,10))))
        //   3.5.2 -> decimal(38,10), 4.2.0 -> decimal(38,0).
        // Spark 3.5 retains the fractional digits (DecimalType.bounded, DecimalType.scala:145-147);
        // Spark 4.2 drops them (DecimalType.boundedPreferIntegralDigits, DecimalType.scala:148-158).
        Assertions.assertEquals(Optional.of(decimal(38, 10)),
                SparkTypeCoercion.wider(decimal(38, 0), decimal(38, 10), false, V35),
                "3.5 keeps the scale of the wider decimal");
        Assertions.assertEquals(Optional.of(decimal(38, 0)),
                SparkTypeCoercion.wider(decimal(38, 0), decimal(38, 10), false, V42),
                "4.2 prefers the integral digits");
        // ANSI uses the same DecimalPrecision rule on both versions (the probe is identical)
        Assertions.assertEquals(Optional.of(decimal(38, 10)),
                SparkTypeCoercion.wider(decimal(38, 0), decimal(38, 10), true, V35));
        Assertions.assertEquals(Optional.of(decimal(38, 0)),
                SparkTypeCoercion.wider(decimal(38, 0), decimal(38, 10), true, V42));
        // select typeof(greatest(cast(1 as decimal(38,38)), cast(1 as decimal(38,0))))
        //   3.5.2 -> decimal(38,38), 4.2.0 -> decimal(38,0)
        Assertions.assertEquals(Optional.of(decimal(38, 38)),
                SparkTypeCoercion.wider(decimal(38, 38), decimal(38, 0), false, V35));
        Assertions.assertEquals(Optional.of(decimal(38, 0)),
                SparkTypeCoercion.wider(decimal(38, 38), decimal(38, 0), false, V42));
        // select typeof(coalesce(cast(1 as decimal(38,0)), cast(1 as decimal(38,10))))
        Assertions.assertEquals(Optional.of(decimal(38, 10)),
                SparkTypeCoercion.widerCommon(
                        types(decimal(38, 0), decimal(38, 10)), false, V35));
        Assertions.assertEquals(Optional.of(decimal(38, 0)),
                SparkTypeCoercion.widerCommon(
                        types(decimal(38, 0), decimal(38, 10)), false, V42));
        // select typeof(array(cast(1 as decimal(38,0)), cast(1 as decimal(38,10))))
        //   3.5.2 -> array<decimal(38,10)>, 4.2.0 -> array<decimal(38,0)>
        Assertions.assertEquals(Optional.of(array(decimal(38, 10))),
                SparkTypeCoercion.wider(array(decimal(38, 0)), array(decimal(38, 10)), false, V35));
        Assertions.assertEquals(Optional.of(array(decimal(38, 0))),
                SparkTypeCoercion.wider(array(decimal(38, 0)), array(decimal(38, 10)), false, V42));
        // a decimal under 38 digits is identical on both versions (no bounding)
        Assertions.assertEquals(Optional.of(decimal(11, 1)),
                SparkTypeCoercion.wider(IntegerType.INT, decimal(2, 1), false, V35));
        Assertions.assertEquals(Optional.of(decimal(11, 1)),
                SparkTypeCoercion.wider(IntegerType.INT, decimal(2, 1), false, V42));
    }

    // ---------------------------------------------------------------- complex types

    @Test
    public void testArrayMapStructWidening() {
        // TypeCoercionHelper.scala:137-179
        // t2.sql line 10: array(1,'1') is array<string> in non ANSI and array<bigint> in ANSI
        assertWider(array(varchar()), array(IntegerType.INT), array(varchar()), false);
        assertWider(array(IntegerType.BIGINT), array(IntegerType.INT), array(varchar()), true);
        assertWider(array(IntegerType.BIGINT), array(IntegerType.INT), array(IntegerType.BIGINT), false);
        // t2.sql line 10: array(date'2026-01-01','2026-01-02') is array<string> / array<date>
        assertWider(array(varchar()), array(DateType.DATE), array(varchar()), false);
        assertWider(array(DateType.DATE), array(DateType.DATE), array(varchar()), true);
        // t2.sql line 10: typeof(map(1,'a',2L,'b')) = map<bigint,string>
        assertWider(map(IntegerType.BIGINT, varchar()), map(IntegerType.INT, varchar()),
                map(IntegerType.BIGINT, varchar()), false);
        assertWider(map(IntegerType.BIGINT, varchar()), map(IntegerType.INT, varchar()),
                map(IntegerType.BIGINT, varchar()), true);
        // nested arrays recurse with findWiderTypeForTwo
        assertWider(array(array(IntegerType.BIGINT)), array(array(IntegerType.INT)),
                array(array(IntegerType.BIGINT)), false);
        // a struct widens field by field when the names and the arity agree
        assertWider(struct(new StructField("a", IntegerType.BIGINT)),
                struct(new StructField("a", IntegerType.INT)),
                struct(new StructField("a", IntegerType.BIGINT)), false);
        assertWider(struct(new StructField("a", varchar())),
                struct(new StructField("A", IntegerType.INT)),
                struct(new StructField("a", varchar())), false);
        assertNoWider(struct(new StructField("a", IntegerType.INT)),
                struct(new StructField("b", IntegerType.INT)), false);
        assertNoWider(struct(new StructField("a", IntegerType.INT)),
                struct(new StructField("a", IntegerType.INT), new StructField("b", varchar())), false);
        assertNoWider(array(IntegerType.INT), array(BooleanType.BOOLEAN), false);
    }

    // ---------------------------------------------------------------- castTo

    private static StringLiteral str(String value) {
        return new StringLiteral(value);
    }

    private static CastExpr assertExplicitCast(Expr result, Type target) {
        Assertions.assertInstanceOf(CastExpr.class, result, "expected an explicit CAST, got " + result);
        CastExpr cast = (CastExpr) result;
        Assertions.assertFalse(cast.isImplicit(), "the CAST must be printed in a view's SQL");
        Assertions.assertEquals(target, cast.getType());
        return cast;
    }

    private static FunctionCallExpr assertFunction(Expr result, String name, Type type) {
        Assertions.assertInstanceOf(FunctionCallExpr.class, result,
                "expected " + name + ", got " + result);
        FunctionCallExpr call = (FunctionCallExpr) result;
        Assertions.assertEquals(name, call.getFunctionName());
        Assertions.assertEquals(type, call.getType());
        return call;
    }

    @Test
    public void testCastToSameType() {
        StringLiteral value = str("1");
        Assertions.assertSame(value, SparkTypeCoercion.castTo(value, varchar(), false));
        StringLiteral number = str("1");
        number.setType(IntegerType.INT);
        Assertions.assertSame(number, SparkTypeCoercion.castTo(number, IntegerType.INT, true));
    }

    @Test
    public void testCastToStringToIntegers() {
        // string -> INT/BIGINT use Spark's own parser; ANSI uses the raising variant
        StringLiteral value = str("1");
        FunctionCallExpr intCall = assertFunction(
                SparkTypeCoercion.castTo(value, IntegerType.INT, false),
                "spark_string_to_int", IntegerType.INT);
        Assertions.assertSame(value, intCall.getChild(0));
        assertFunction(SparkTypeCoercion.castTo(str("1"), IntegerType.INT, true),
                "spark_string_to_int_ansi", IntegerType.INT);
        assertFunction(SparkTypeCoercion.castTo(str("1"), IntegerType.BIGINT, false),
                "spark_string_to_bigint", IntegerType.BIGINT);
        assertFunction(SparkTypeCoercion.castTo(str("1"), IntegerType.BIGINT, true),
                "spark_string_to_bigint_ansi", IntegerType.BIGINT);

        // TINYINT/SMALLINT: non ANSI has no lenient backend function, the enclosing CAST narrows the INT
        CastExpr tinyint = assertExplicitCast(
                SparkTypeCoercion.castTo(str("1"), IntegerType.TINYINT, false), IntegerType.TINYINT);
        assertFunction(tinyint.getChild(0), "spark_string_to_int", IntegerType.INT);
        assertFunction(SparkTypeCoercion.castTo(str("1"), IntegerType.TINYINT, true),
                "spark_string_to_tinyint_ansi", IntegerType.TINYINT);
        CastExpr smallint = assertExplicitCast(
                SparkTypeCoercion.castTo(str("1"), IntegerType.SMALLINT, false), IntegerType.SMALLINT);
        assertFunction(smallint.getChild(0), "spark_string_to_int", IntegerType.INT);
        assertFunction(SparkTypeCoercion.castTo(str("1"), IntegerType.SMALLINT, true),
                "spark_string_to_smallint_ansi", IntegerType.SMALLINT);
    }

    @Test
    public void testCastToStringToOtherTypes() {
        // batch3-T3: DOUBLE/FLOAT/DECIMAL/DATE/DATETIME/BOOLEAN run on the Spark string conversion functions,
        // which take the eval_mode constant (the batch 2 explicit CAST is kept for a non string source only)
        assertFunction(SparkTypeCoercion.castTo(str("1"), FloatType.DOUBLE, false),
                "spark_string_to_double", FloatType.DOUBLE);
        assertFunction(SparkTypeCoercion.castTo(str("1"), FloatType.FLOAT, true),
                "spark_string_to_float", FloatType.FLOAT);
        assertFunction(SparkTypeCoercion.castTo(str("1"), decimal(11, 1), false),
                "spark_string_to_decimal", decimal(11, 1));
        assertFunction(SparkTypeCoercion.castTo(str("1"), DateType.DATE, true),
                "spark_string_to_date", DateType.DATE);
        assertFunction(SparkTypeCoercion.castTo(str("1"), DateType.DATETIME, false),
                "spark_string_to_timestamp", DateType.DATETIME);
        assertFunction(SparkTypeCoercion.castTo(str("1"), BooleanType.BOOLEAN, false),
                "spark_string_to_boolean", BooleanType.BOOLEAN);
        // the eval_mode constant is the last argument: LEGACY 0, ANSI 1
        FunctionCallExpr legacy = assertFunction(
                SparkTypeCoercion.castTo(str("1"), FloatType.DOUBLE, false), "spark_string_to_double",
                FloatType.DOUBLE);
        Assertions.assertEquals(SparkEvalMode.LEGACY.code(),
                ((IntLiteral) legacy.getChild(legacy.getChildren().size() - 1)).getLongValue());
        FunctionCallExpr ansi = assertFunction(
                SparkTypeCoercion.castTo(str("1"), DateType.DATE, true), "spark_string_to_date", DateType.DATE);
        Assertions.assertEquals(SparkEvalMode.ANSI.code(),
                ((IntLiteral) ansi.getChild(ansi.getChildren().size() - 1)).getLongValue());
        // a non string source is a plain explicit cast
        StringLiteral number = str("1");
        number.setType(IntegerType.INT);
        assertExplicitCast(SparkTypeCoercion.castTo(number, IntegerType.BIGINT, false), IntegerType.BIGINT);
    }

    @Test
    public void testCastToPrintsInViewSql() {
        // AST2StringVisitor.visitCastExpr omits an implicit cast and the conversion functions print as calls;
        // the inserted conversions must be visible
        Assertions.assertTrue(
                ExprToSql.toSql(SparkTypeCoercion.castTo(str("1"), IntegerType.INT, false))
                        .contains("spark_string_to_int"));
        Assertions.assertTrue(
                ExprToSql.toSql(SparkTypeCoercion.castTo(str("1"), IntegerType.TINYINT, false))
                        .contains("CAST("));
        Assertions.assertTrue(
                ExprToSql.toSql(SparkTypeCoercion.castTo(str("1"), FloatType.DOUBLE, false))
                        .contains("spark_string_to_double"));
        StringLiteral number = str("1");
        number.setType(IntegerType.INT);
        Assertions.assertTrue(
                ExprToSql.toSql(SparkTypeCoercion.castTo(number, IntegerType.BIGINT, false))
                        .contains("CAST("));
    }

    @Test
    public void testCastToCarriesTheStatementSnapshot() {
        SessionVariable sv = new SessionVariable();
        sv.setSparkVersion("4.2");
        sv.setSparkAnsiEnabled(true);
        SparkSemantics semantics = SparkSemantics.of(sv);
        StringLiteral value = str("1");
        value.setDialectContext(semantics);

        Expr intCall = SparkTypeCoercion.castTo(value, IntegerType.INT, true);
        Assertions.assertSame(semantics, SparkSemantics.of(intCall),
                "the new node must carry the snapshot of the original expression");

        CastExpr tinyint = assertExplicitCast(
                SparkTypeCoercion.castTo(value, IntegerType.TINYINT, false), IntegerType.TINYINT);
        Assertions.assertSame(semantics, SparkSemantics.of(tinyint));
        Assertions.assertSame(semantics, SparkSemantics.of(tinyint.getChild(0)));

        // batch3-T3: a string to DOUBLE is the spark_string_to_double function, not a CAST
        Expr doubleCall = assertFunction(
                SparkTypeCoercion.castTo(value, FloatType.DOUBLE, true), "spark_string_to_double",
                FloatType.DOUBLE);
        Assertions.assertSame(semantics, SparkSemantics.of(doubleCall));

        // no snapshot on the source: the result has none either (the class never reads the thread snapshot)
        StringLiteral plain = str("1");
        Expr plainCall = SparkTypeCoercion.castTo(plain, IntegerType.INT, false);
        Assertions.assertNull(SparkSemantics.of(plainCall));
    }
}
