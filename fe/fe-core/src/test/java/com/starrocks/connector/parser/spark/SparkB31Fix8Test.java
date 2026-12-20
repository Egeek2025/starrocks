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
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.ExprToSql;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

/**
 * Batch 31 fix8 (audit-b31-fix8.md, R3 P2 and R4 P0/P1): assert_true and raise_error (P31-58), url_encode (P31-59),
 * json_array_length (P31-60), getbit/bit_get (P31-61), map_contains_key (P31-62), positive/negative of a STRING
 * (P31-63), a STRING next to a DATE or TIMESTAMP with ANSI (P31-64), an invalid pattern (P31-65), to_timestamp_ltz/ntz
 * with a pattern (P31-66), the subscript of a NULL (P31-67), map_filter without a lambda (P31-68) and
 * json_object_keys (P31-69). Expected behaviour from local runs of Spark 3.5.2 / 4.2.0 with and without ANSI; the
 * runtime forms were run on the cluster (test/sql/test_spark_b31_fix8).
 */
public class SparkB31Fix8Test extends SparkTestBase {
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

    // --------------------------------------- P31-58 assert_true and raise_error ----------------------------------

    @Test
    public void assertTrueIsNullOrRaises() {
        version("4.2");
        String holding = output("select assert_true(tc > 0) from tall");
        assertContains(holding, "raise_error");
        assertContains(holding, "is not true!");
        assertContains(holding, "USER_RAISED_EXCEPTION");
        assertContains(output("select raise_error(NULL)"), "'null'");
        version("3.5");
        Assertions.assertFalse(output("select assert_true(tc > 0, 'custom') from tall").contains("USER_RAISED"));
    }

    // --------------------------------------- P31-59 url_encode --------------------------------------------------

    @Test
    public void urlEncodeIsUrlEncoder() {
        String encode = output("select url_encode(ta) from tall");
        assertContains(encode, "'%20', '+'");
        assertContains(encode, "'~', '%7E'");
    }

    // --------------------------------------- P31-60, P31-69 JSON functions --------------------------------------

    @Test
    public void jsonFunctionsTakeAString() {
        for (String function : new String[] {"json_array_length", "json_object_keys"}) {
            analyzeFail("select " + function + "(2)", "UNEXPECTED_INPUT_TYPE");
            analyzeFail("select " + function + "(tc) from tall", "UNEXPECTED_INPUT_TYPE");
            analyzeSuccess("select " + function + "(ta), " + function + "(null) from tall");
        }
        assertContains(output("select json_array_length(ta) from tall"), "starts_with");
        assertContains(output("select json_object_keys(ta) from tall"), "json_keys");
    }

    // --------------------------------------- P31-61 getbit --------------------------------------------------------

    @Test
    public void getbitRaisesOutsideTheBits() {
        version("4.2");
        assertContains(output("select getbit(td, tc) from tall"), "[0, 64)");
        assertContains(output("select getbit(tc, 1) from tall"), "[0, 32)");
        assertContains(output("select bit_get(tb, 1) from tall"), "`bit_get`");
        version("3.5");
        assertContains(output("select getbit(td, -1) from tall"), "Invalid bit position");
        analyzeFail("select getbit(1.5, 1)", "UNEXPECTED_INPUT_TYPE");
    }

    // --------------------------------------- P31-62 map_contains_key ---------------------------------------------

    @Test
    public void mapContainsKeyChecksTheKeyType() {
        for (boolean on : new boolean[] {false, true}) {
            ansi(on);
            analyzeFail("select map_contains_key(map('1', 'a', '2', 'b'), 1)", "MAP_FUNCTION_DIFF_TYPES");
            analyzeFail("select map_contains_key(map(1, 'a', 2, 'b'), '1')", "MAP_FUNCTION_DIFF_TYPES");
            analyzeFail("select map_contains_key(map(1, 'a'), null)", "NULL_TYPE");
            analyzeSuccess("select map_contains_key(map(1, 'a'), 1L), map_contains_key(map(1.0D, 'a'), 1)");
            assertContains(output("select map_contains_key(map(tc, 1), 1) from tall"), "map_keys");
        }
    }

    // --------------------------------------- P31-63 positive of a STRING -----------------------------------------

    @Test
    public void positiveOfAStringIsADouble() {
        ansi(true);
        assertContains(output("select positive(ta) from tall"), "spark_string_to_double");
        ansi(false);
        Assertions.assertEquals("DOUBLE", outputs("select negative(ta) from tall").get(0).getType().toSql()
                .toUpperCase(java.util.Locale.ROOT));
    }

    // --------------------------------------- P31-64 STRING next to a DATE with ANSI ------------------------------

    @Test
    public void stringMinusADateIsAnIntervalWithAnsi() {
        ansi(true);
        analyzeFail("select date '2001-10-01' - '2001-09-28'", "interval result is not supported");
        analyzeFail("select '2011-11-11 11:11:11' - timestamp'2011-11-11 11:11:10'", "interval result");
        ansi(false);
        analyzeFail("select date '2001-10-01' - '2001-09-28'", "UNEXPECTED_INPUT_TYPE");
    }

    // --------------------------------------- P31-65 an invalid pattern -------------------------------------------

    @Test
    public void invalidPatternRaises() {
        analyzeFail("select regexp_extract('abc', '(', 0)", "INVALID_PARAMETER_VALUE.PATTERN");
        assertContains(output("select regexp_extract_all('abc', ta, 1) from tall"), "INVALID_PARAMETER_VALUE.PATTERN");
        Assertions.assertFalse(output("select regexp_extract('abc', 'b', 0)").contains("raise_error"));
    }

    // --------------------------------------- P31-66, P31-67, P31-68 ----------------------------------------------

    @Test
    public void patternFormOfToTimestampLtzAndNtz() {
        assertContains(output("select to_timestamp_ltz(ta, 'yyyy-MM-dd') from tall"), "spark_to_timestamp");
        assertContains(output("select to_timestamp_ntz(ta, 'yyyy-MM-dd') from tall"), "spark_to_timestamp");
    }

    @Test
    public void subscriptOfANullIsNullIn42() {
        version("4.2");
        Assertions.assertEquals("NULL", output("select col[0] from (select null as col) t"));
        version("3.5");
        analyzeFail("select col[0] from (select null as col) t", "NULL_TYPE");
    }

    @Test
    public void mapFilterNeedsABooleanBody() {
        analyzeFail("select map_filter(map('a', 1, 'b', 2), array(true))", "UNEXPECTED_INPUT_TYPE");
        analyzeSuccess("select map_filter(map('a', 1, 'b', 2), (k, v) -> v > 1)");
        analyzeSuccess("select map_filter(map('a', 1, 'b', 2), (k, v) -> null)");
        // N36: the body of a written lambda is checked too, after the analyzer's map_values(map_apply(...)) form
        analyzeFail("select map_filter(map('a', 1, 'b', 2), (k, v) -> v)", "UNEXPECTED_INPUT_TYPE");
    }
}
