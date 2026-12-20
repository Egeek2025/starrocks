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

import com.starrocks.sql.ast.AlterTableColumnClause;
import com.starrocks.sql.ast.AlterTableStmt;
import com.starrocks.sql.ast.QueryRelation;
import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.ExprToSql;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

/**
 * Batch 31 fix6 (audit-b31-fix6.md, the rest of R2 P1 and P2): numeric literals outside their type (P31-39), the
 * number to TIMESTAMP cast (P31-40), the raises of timestamp_seconds (P31-41), Spark's implicit cast of a STRING
 * argument (P31-42), an IN list with a constant computed by a Spark function (P31-43), if of BINARY values (P31-44),
 * constant window keys (P31-45), timestampdiff and timediff (P31-46), the malformed input of to_binary (P31-47), the
 * scalar to complex cast (P31-48), pmod of two strings with ANSI (P31-49), from_unixtime of a NULL time (P31-50), the
 * average of a TIMESTAMP (P31-51) and ALTER TABLE ADD COLUMNS (P31-38). Expected behaviour from the golden files of
 * Spark 3.5.2 / 4.2.0 and local runs of both versions with and without ANSI.
 */
public class SparkB31Fix6Test extends SparkTestBase {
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

    private static void version(String version) {
        connectContext.getSessionVariable().setSparkVersion(version);
    }

    private static List<Expr> outputs(String sql) {
        QueryRelation relation = ((QueryStatement) analyzeSuccess(sql)).getQueryRelation();
        return ((SelectRelation) relation).getOutputExpression();
    }

    private static String output(String sql) {
        return ExprToSql.toSql(outputs(sql).get(0));
    }

    private static void assertContains(String text, String part) {
        Assertions.assertTrue(text.contains(part), text);
    }

    // --------------------------------------- P31-38 ALTER TABLE ADD COLUMNS ---------------------------------------

    @Test
    public void addColumnsHasProperties() {
        for (String sql : new String[] {"alter table tall add columns (d char(5))",
                "alter table tall add columns (d string, e int)"}) {
            AlterTableStmt alter = (AlterTableStmt) parseOne(sql);
            Assertions.assertNotNull(((AlterTableColumnClause) alter.getAlterClauseList().get(0)).getProperties(),
                    sql);
        }
    }

    // --------------------------------------- P31-39 numeric literals ----------------------------------------------

    @Test
    public void decimalLiteralAboveThePrecisionIsRejected() {
        analyzeFail("select 1234567890123456789012345678901234567890.0", "DECIMAL_PRECISION_EXCEEDS_MAX_PRECISION");
        analyzeFail("select 0.12345678901234567890123456789012345678901", "Decimal precision 41");
        version("3.5");
        analyzeFail("select 1.20E-38BD", "_LEGACY_ERROR_TEMP_0061");
        version("4.2");
        analyzeFail("select 1.20E-38BD", "DECIMAL_PRECISION_EXCEEDS_MAX_PRECISION");
        // 38 integer digits and one fraction digit are precision 39 (Spark 3.5.2 and 4.2.0 raise it too)
        analyzeFail("select 12345678901234567890123456789012345678.0", "Decimal precision 39");
        Assertions.assertTrue(outputs("select 1.2E-37BD, 1234567890123456789012345678901234567.0").get(0).getType()
                .isDecimalV3());
    }

    @Test
    public void floatingLiteralOutsideItsRangeIsRejected() {
        for (String literal : new String[] {"-3.4028235E39f", "3.4028235E38f", "1E309", "1.7976931348623157E309d"}) {
            analyzeFail("select " + literal, "INVALID_NUMERIC_LITERAL_RANGE");
        }
        analyzeSuccess("select 3.4028234E38f, 1E308d, 1.7976931348623157E308, -1E-400");
    }

    // --------------------------------------- P31-40 number to TIMESTAMP ------------------------------------------

    @Test
    public void numberCastToTimestampIsSecondsSinceTheEpoch() {
        for (boolean on : new boolean[] {false, true}) {
            ansi(on);
            assertContains(output("select cast(tc as timestamp) from tall"), "convert_tz");
            assertContains(output("select cast(tj as timestamp) from tall"), "microseconds_add");
            Assertions.assertTrue(outputs("select cast(tf as timestamp) from tall").get(0).getType().isDatetime());
        }
        ansi(true);
        assertContains(output("select cast(tf as timestamp) from tall"), "CAST_INVALID_INPUT");
        analyzeFail("select cast(true as timestamp)", "CAST_WITH_CONF_SUGGESTION");
        Assertions.assertFalse(output("select try_cast(tf as timestamp) from tall").contains("CAST_INVALID_INPUT"));
        ansi(false);
        Assertions.assertFalse(output("select cast(tf as timestamp) from tall").contains("raise_error"));
        assertContains(output("select cast(true as timestamp)"), "convert_tz");
    }

    // --------------------------------------- P31-41 timestamp_seconds raises -------------------------------------

    @Test
    public void timestampSecondsRaisesOnOverflowAndRounding() {
        for (boolean on : new boolean[] {false, true}) {
            ansi(on);
            assertContains(output("select timestamp_seconds(td) from tall"), "long overflow");
            assertContains(output("select timestamp_seconds(tj) from tall"), "Rounding necessary");
            Assertions.assertFalse(output("select timestamp_seconds(tf) from tall").contains("raise_error"));
            Assertions.assertFalse(output("select to_timestamp(td) from tall").contains("long overflow"));
        }
    }

    // --------------------------------------- P31-42 implicit casts -----------------------------------------------

    @Test
    public void stringArgumentTakesSparksImplicitCast() {
        ansi(true);
        assertContains(output("select left(ta, ta) from tall"), "spark_string_to_int");
        assertContains(output("select rpad(ta, ta) from tall"), "spark_string_to_int");
        assertContains(output("select sha2(ta, ta) from tall"), "spark_string_to_int");
        assertContains(output("select from_unixtime(ta) from tall"), "spark_string_to_bigint");
        assertContains(output("select next_day(ta, 'MO') from tall"), "spark_string_to_date");
        assertContains(output("select trunc(ta, 'MM') from tall"), "spark_string_to_date");
        // other argument types are left to the function
        Assertions.assertFalse(output("select from_unixtime(td) from tall").contains("spark_string_to"));
        Assertions.assertFalse(output("select left(ta, 2) from tall").contains("spark_string_to"));
    }

    // --------------------------------------- P31-43 IN with a computed constant ----------------------------------

    @Test
    public void inListWithASparkFunctionConstantIsAnOrForm() {
        for (boolean on : new boolean[] {false, true}) {
            ansi(on);
            String in = output("select tb in (cast(1 as smallint), cast(1 as decimal(10, 0))) from tall");
            Assertions.assertFalse(in.contains(" IN "), in);
            Assertions.assertTrue(in.contains(" OR "), in);
        }
        ansi(false);
        assertContains(output("select tc in (1, 2) from tall"), " IN ");
    }

    // --------------------------------------- P31-44 if of BINARY values ------------------------------------------

    @Test
    public void ifOfBinaryValuesIsACase() {
        String ifBinary = output("select if(tc > 0, tk, X'01') from tall");
        assertContains(ifBinary, "CASE WHEN");
        Assertions.assertTrue(outputs("select if(true, X'01', X'02')").get(0).getType().isBinaryType());
        ansi(true);
        Assertions.assertTrue(outputs("select if(false, 'x', tk) from tall").get(0).getType().isBinaryType());
        ansi(false);
        analyzeFail("select if(false, 'x', tk) from tall", "DATA_DIFF_TYPES");
    }

    // --------------------------------------- P31-45 constant window keys -----------------------------------------

    @Test
    public void constantWindowKeysAreDropped() {
        analyzeSuccess("select count(*) over (partition by 1 order by cast(1 as int)) from tall");
        analyzeSuccess("select count(*) over (partition by 1 order by cast(1 as int) desc "
                + "range between current row and 1 following) from tall");
        analyzeSuccess("select sum(tc) over (partition by 'a', tb order by 1) from tall");
        // a ranking function keeps its order key and the StarRocks error
        analyzeFail("select rank() over (order by 1) from tall", "must not be constant");
    }

    // --------------------------------------- P31-46 timestampdiff and timediff -----------------------------------

    @Test
    public void timestampdiffCountsTheUnits() {
        assertContains(output("select timestampdiff(HOUR, th, th) from tall"), "spark_timestamp_to_micros");
        assertContains(output("select datediff(DAY, ti, ti) from tall"), "spark_timestamp_to_micros");
        assertContains(output("select date_diff(QUARTER, th, th) from tall"), "months_diff");
        analyzeFail("select timestampdiff('MINUTE', th, th) from tall", "INVALID_PARAMETER_VALUE.DATETIME_UNIT");
        version("4.2");
        assertContains(output("select timediff(QUARTER, th, th) from tall"), "months_diff");
        analyzeFail("select timediff('YEAR', ti, ti) from tall", "INVALID_PARAMETER_VALUE.DATETIME_UNIT");
    }

    // --------------------------------------- P31-47 to_binary malformed input ------------------------------------

    @Test
    public void toBinaryRaisesForMalformedInput() {
        for (boolean on : new boolean[] {false, true}) {
            ansi(on);
            assertContains(output("select to_binary(ta, 'base64') from tall"), "CONVERSION_INVALID_INPUT");
            assertContains(output("select to_binary(ta, 'hex') from tall"), "CONVERSION_INVALID_INPUT");
            // the message is a string literal, whose quotes are written escaped: (\'HEX\')
            assertContains(output("select to_binary(ta) from tall"), "HEX\\') cannot be converted");
            Assertions.assertFalse(output("select to_binary(ta, 'utf-8') from tall").contains("raise_error"));
        }
    }

    // --------------------------------------- P31-48 scalar to complex cast ---------------------------------------

    @Test
    public void scalarCastToAComplexTypeIsRejected() {
        for (boolean on : new boolean[] {false, true}) {
            ansi(on);
            analyzeFail("select cast('[1,2]' as array<string>)", "CAST_WITHOUT_SUGGESTION");
            analyzeFail("select cast(1 as map<int, int>)", "CAST_WITHOUT_SUGGESTION");
            analyzeFail("select try_cast(ta as struct<a: int>) from tall", "CAST_WITHOUT_SUGGESTION");
            analyzeSuccess("select cast(null as array<int>), cast(array(1) as array<string>)");
        }
    }

    // --------------------------------------- P31-49 pmod of two strings ------------------------------------------

    @Test
    public void pmodOfTwoStringsIsRejectedWithAnsi() {
        ansi(true);
        analyzeFail("select pmod('1', '1')", "BINARY_OP_WRONG_TYPE");
        analyzeSuccess("select pmod('3', 2), pmod(3, ta) from tall");
        ansi(false);
        analyzeSuccess("select pmod('1', '1')");
    }

    // --------------------------------------- P31-50 from_unixtime of a NULL time ---------------------------------

    @Test
    public void fromUnixtimeOfANullTimeSkipsThePattern() {
        assertContains(output("select from_unixtime(td, ta) from tall"), "yyyy-MM-dd HH:mm:ss");
        Assertions.assertFalse(output("select from_unixtime(1, ta) from tall").contains("yyyy-MM-dd HH:mm:ss"));
    }

    // --------------------------------------- P31-51 average of a TIMESTAMP ---------------------------------------

    @Test
    public void averageOfATimestampIsTheEpochSeconds() {
        for (String fn : new String[] {"avg", "mean"}) {
            Expr average = outputs("select " + fn + "(th) from tall").get(0);
            Assertions.assertTrue(average.getType().isDouble(), average.getType().toSql());
        }
        analyzeFail("select avg(ti) from tall", "avg");
    }
}
