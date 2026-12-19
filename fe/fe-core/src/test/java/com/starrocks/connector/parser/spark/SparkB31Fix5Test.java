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

import com.starrocks.sql.ast.QueryRelation;
import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.SetOperationRelation;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.ExprToSql;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

/**
 * Batch 31 fix5 (audit-b31-fix5.md, R2 of the type coercion files): the comparisons and IN lists without a Spark common
 * type (P31-25), BINARY constants compared byte by byte (P31-26), the Spark string of a BOOLEAN/DOUBLE/FLOAT in an
 * implicit string conversion (P31-27), hour/minute/second of a string (P31-28), the column types of a set operation and
 * of an IN subquery (P31-29, item K), the operand and the DATE result of value +/- INTERVAL (P31-30), unary plus of a
 * non-numeric literal (P31-31), the string of a TIMESTAMP (P31-32), the default pad of a BINARY (P31-33), unhex and
 * to_binary (P31-34), ascii (P31-35), the seconds since the epoch of timestamp_seconds and to_timestamp (P31-36) and
 * the elements of array_join (P31-37). Expected behaviour from the golden files of Spark 3.5.2 / 4.2.0
 * (typeCoercion/native/*, literals, string-functions, timestamp-ansi, try_datetime_functions) and local runs of both
 * versions with and without ANSI.
 */
public class SparkB31Fix5Test extends SparkTestBase {
    private String savedVersion;
    private String savedAnsi;

    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
    }

    @BeforeEach
    public void save() {
        savedVersion = connectContext.getSessionVariable().getSparkVersion();
        savedAnsi = connectContext.getSessionVariable().getSparkAnsiEnabledRaw();
    }

    @AfterEach
    public void restore() {
        connectContext.getSessionVariable().setSparkVersion(savedVersion);
        connectContext.getSessionVariable().setSparkAnsiEnabledRaw(savedAnsi);
    }

    private static void ansi(boolean on) {
        connectContext.getSessionVariable().setSparkAnsiEnabled(on);
    }

    private static List<Expr> outputs(String sql) {
        QueryRelation relation = ((QueryStatement) analyzeSuccess(sql)).getQueryRelation();
        return ((SelectRelation) relation).getOutputExpression();
    }

    private static String output(String sql) {
        return ExprToSql.toSql(outputs(sql).get(0));
    }

    private static SetOperationRelation setOperation(String sql) {
        return (SetOperationRelation) ((QueryStatement) analyzeSuccess(sql)).getQueryRelation();
    }

    private static String operandOutput(SetOperationRelation set, int operand) {
        return ExprToSql.toSql(((SelectRelation) set.getRelations().get(operand)).getOutputExpression().get(0));
    }

    // --------------------------------------- P31-25 no common type ------------------------------------------------

    @Test
    public void comparisonWithoutACommonTypeIsBinaryOpDiffTypes() {
        for (boolean on : new boolean[] {false, true}) {
            ansi(on);
            analyzeFail("select tc = ti from tall", "BINARY_OP_DIFF_TYPES");
            analyzeFail("select td < th from tall", "BINARY_OP_DIFF_TYPES");
            analyzeFail("select tk = tc from tall", "BINARY_OP_DIFF_TYPES");
            analyzeFail("select ti <=> tk from tall", "BINARY_OP_DIFF_TYPES");
            analyzeFail("select true > ti from tall", "BINARY_OP_DIFF_TYPES");
            analyzeFail("select tc < true from tall", "BINARY_OP_DIFF_TYPES");
            analyzeSuccess("select ti = th, tc = ta, tk = 'a' from tall");
        }
        ansi(false);
        // without ANSI a BOOLEAN and a number are equal or not (BooleanEquality), only the ordering is rejected
        analyzeSuccess("select tc = true, tc <=> false, tc != true from tall");
    }

    @Test
    public void inWithoutACommonTypeIsDataDiffTypes() {
        for (boolean on : new boolean[] {false, true}) {
            ansi(on);
            analyzeFail("select tc in (true) from tall", "Input to `in` should all be the same type");
            analyzeFail("select tc in (ti) from tall", "DATA_DIFF_TYPES");
            analyzeFail("select th in (tk) from tall", "DATA_DIFF_TYPES");
            analyzeSuccess("select ti in (th), tc in (ta) from tall");
        }
        ansi(false);
        analyzeFail("select ta in (true) from tall", "DATA_DIFF_TYPES");
        analyzeFail("select tk in ('a') from tall", "DATA_DIFF_TYPES");
        ansi(true);
        analyzeSuccess("select ta in (true) from tall");
    }

    // --------------------------------------- P31-26 BINARY constants ----------------------------------------------

    @Test
    public void binaryConstantsCompareTheirBytes() {
        Assertions.assertTrue(output("select cast('1' as binary) = '1'").contains("hex("),
                output("select cast('1' as binary) = '1'"));
        Assertions.assertTrue(output("select ' ' > X'001F'").contains("hex("), output("select ' ' > X'001F'"));
        Assertions.assertTrue(output("select X'31' in (X'31', X'32')").contains("hex("),
                output("select X'31' in (X'31', X'32')"));
        // a column compares right natively and keeps the plain comparison (and its pruning)
        Assertions.assertFalse(output("select tk = X'31' from tall").contains("hex("),
                output("select tk = X'31' from tall"));
    }

    // --------------------------------------- P31-27 Spark string of a value ---------------------------------------

    @Test
    public void implicitStringConversionWritesTheSparkString() {
        ansi(false);
        Assertions.assertTrue(output("select case when tc > 0 then te else ta end from tall")
                .contains("spark_float_to_string"));
        Assertions.assertTrue(output("select if(tc > 0, tf, ta) from tall").contains("spark_double_to_string"));
        Assertions.assertTrue(output("select coalesce(ta, tf) from tall").contains("spark_double_to_string"));
        Assertions.assertTrue(output("select te in ('1') from tall").contains("spark_float_to_string"));
        // with ANSI the string becomes the number: no string of the FLOAT
        ansi(true);
        Assertions.assertFalse(output("select te in ('1') from tall").contains("spark_float_to_string"));
    }

    // --------------------------------------- P31-28 hour of a string ----------------------------------------------

    @Test
    public void hourMinuteSecondOfAStringReadATimestamp() {
        for (String fn : new String[] {"hour", "minute", "second"}) {
            Assertions.assertTrue(output("select " + fn + "('10:11:12')").contains("spark_string_to_timestamp"),
                    output("select " + fn + "('10:11:12')"));
            Assertions.assertTrue(output("select " + fn + "(ta) from tall").contains("spark_string_to_timestamp"));
            Assertions.assertFalse(output("select " + fn + "(th) from tall").contains("spark_string_to_timestamp"));
        }
    }

    // --------------------------------------- P31-29 set operations and IN subquery (K) -----------------------------

    @Test
    public void setOperationColumnsTakeTheSparkWiderType() {
        ansi(true);
        SetOperationRelation union = setOperation("select 'str' union all select 1");
        Assertions.assertTrue(union.getRelationFields().getFieldByIndex(0).getType().isBigint(),
                union.getRelationFields().getFieldByIndex(0).getType().toSql());
        Assertions.assertTrue(operandOutput(union, 0).contains("spark_string_to_bigint_ansi"), operandOutput(union, 0));
        SetOperationRelation decimal = setOperation("select ta from tall union select tj from tall");
        Assertions.assertTrue(decimal.getRelationFields().getFieldByIndex(0).getType().isDouble());

        ansi(false);
        SetOperationRelation strings = setOperation("select te from tall union all select ta from tall");
        Assertions.assertTrue(strings.getRelationFields().getFieldByIndex(0).getType().isStringType());
        Assertions.assertTrue(operandOutput(strings, 0).contains("spark_float_to_string"), operandOutput(strings, 0));
        analyzeFail("select tc from tall union select ti from tall", "INCOMPATIBLE_COLUMN_TYPE");
        analyzeFail("select ta from tall except select true", "INCOMPATIBLE_COLUMN_TYPE");
    }

    @Test
    public void setOperationOfASelectStarKeepsTheSourceTypes() throws Exception {
        ansi(false);
        String plan = getFragmentPlan("select * from (select te, tf from tall) a union all select 'a', 'b'");
        Assertions.assertTrue(plan.contains("spark_float_to_string"), plan);
        Assertions.assertTrue(plan.contains("spark_double_to_string"), plan);
    }

    @Test
    public void inSubqueryComparesAtTheWiderType() throws Exception {
        ansi(true);
        String plan = getFragmentPlan("select tc from tall where tc in (select ta from tall)");
        Assertions.assertTrue(plan.contains("spark_string_to_bigint_ansi"), plan);
        ansi(false);
        plan = getFragmentPlan("select tf from tall where tf in (select ta from tall)");
        Assertions.assertTrue(plan.contains("spark_double_to_string"), plan);
    }

    // --------------------------------------- P31-30 value +/- INTERVAL --------------------------------------------

    @Test
    public void intervalArithmeticTakesADateOrATimestamp() {
        analyzeFail("select tc + interval 2 day from tall", "UNEXPECTED_INPUT_TYPE");
        analyzeFail("select cast(1 as tinyint) + interval 2 day", "TIMESTAMP OR TIMESTAMP WITHOUT TIME ZONE");
        analyzeFail("select true - interval 1 month", "UNEXPECTED_INPUT_TYPE");
        analyzeSuccess("select th + interval 2 day, ta + interval 1 hour from tall");
    }

    @Test
    public void dateKeepsItsTypeWithAnIntervalOfDays() {
        Assertions.assertTrue(outputs("select ti + interval 2 day from tall").get(0).getType().isDate());
        Assertions.assertTrue(outputs("select interval 2 day + ti from tall").get(0).getType().isDate());
        Assertions.assertTrue(outputs("select ti - interval 1 month from tall").get(0).getType().isDate());
        Assertions.assertTrue(outputs("select ti + interval '1' hour from tall").get(0).getType().isDatetime());
        Assertions.assertTrue(outputs("select ti + interval 1 day + interval 2 hour from tall").get(0).getType()
                .isDatetime());
        Assertions.assertTrue(outputs("select th + interval 2 day from tall").get(0).getType().isDatetime());
    }

    // --------------------------------------- P31-31 unary plus -----------------------------------------------------

    @Test
    public void unaryPlusOfANonNumericLiteralIsRejected() {
        for (String operand : new String[] {"date '1999-01-01'", "timestamp '1999-01-01'", "map(1, 2)",
                "array(1, 2)", "named_struct('a', 1, 'b', 'spark')", "X'01'", "true"}) {
            analyzeFail("select +" + operand, "UNEXPECTED_INPUT_TYPE");
        }
        analyzeSuccess("select +tc, +1.5, +'1' from tall");
    }

    // --------------------------------------- P31-32 string of a TIMESTAMP ------------------------------------------

    @Test
    public void timestampStringDropsTheTrailingZerosOfTheFraction() {
        Assertions.assertTrue(output("select cast(th as string) from tall").contains("regexp_replace"));
        Assertions.assertTrue(output("select concat('$', th) from tall").contains("regexp_replace"));
        Assertions.assertTrue(output("select '$' || th || '$' from tall").contains("regexp_replace"));
        Assertions.assertTrue(output("select length(th) from tall").contains("regexp_replace"));
        Assertions.assertFalse(output("select cast(ti as string) from tall").contains("regexp_replace"));
    }

    // --------------------------------------- P31-33 .. P31-35 string functions -------------------------------------

    @Test
    public void defaultPadOfABinaryIsAZeroByte() {
        Assertions.assertTrue(output("select lpad(tk, 5) from tall").contains("unhex('00')"),
                output("select lpad(tk, 5) from tall"));
        Assertions.assertTrue(output("select rpad(unhex('aabb'), 5)").contains("unhex('00')"));
        Assertions.assertFalse(output("select lpad(ta, 5) from tall").contains("unhex('00')"));
    }

    @Test
    public void unhexAndToBinaryReadAnOddNumberOfDigits() {
        Assertions.assertTrue(output("select unhex(ta) from tall").contains("concat('0'"),
                output("select unhex(ta) from tall"));
        Assertions.assertTrue(output("select to_binary(ta, 'hex') from tall").contains("concat('0'"));
        Assertions.assertTrue(output("select to_binary(ta, 'base64') from tall").contains("'utf8'"),
                output("select to_binary(ta, 'base64') from tall"));
    }

    @Test
    public void asciiIsTheCodePointOfTheFirstCharacter() {
        String ascii = output("select ascii(ta) from tall");
        Assertions.assertTrue(ascii.contains("conv("), ascii);
        Assertions.assertTrue(outputs("select ascii(ta) from tall").get(0).getType().isInt());
    }

    // --------------------------------------- P31-36 seconds since the epoch ----------------------------------------

    @Test
    public void numberIsSecondsSinceTheEpoch() {
        Assertions.assertTrue(output("select timestamp_seconds(tc) from tall").contains("convert_tz"));
        Assertions.assertTrue(output("select timestamp_seconds(tj) from tall").contains("microseconds_add"));
        Assertions.assertTrue(output("select try_to_timestamp(tc) from tall").contains("convert_tz"));
        Assertions.assertTrue(output("select to_timestamp(tf) from tall").contains("convert_tz"));
        Assertions.assertTrue(output("select to_timestamp(ta) from tall").contains("spark_string_to_timestamp"));
        Assertions.assertTrue(outputs("select timestamp_seconds(tc) from tall").get(0).getType().isDatetime());
        analyzeFail("select timestamp_seconds(true)", "UNEXPECTED_INPUT_TYPE");
    }

    // --------------------------------------- P31-37 array_join ----------------------------------------------------

    @Test
    public void arrayJoinWritesTheSparkStringOfTheElements() {
        Assertions.assertTrue(output("select array_join(array(true, false), ', ')").contains("spark_bool_to_string"),
                output("select array_join(array(true, false), ', ')"));
        Assertions.assertTrue(output("select array_join(array(2.0D, 1.0D), ', ', 'x')")
                .contains("spark_double_to_string"));
        Assertions.assertTrue(output("select array_join(array(float(2.0)), ',')").contains("spark_float_to_string"));
        analyzeSuccess("select array_join(c1, ',') from test_array");
    }
}
