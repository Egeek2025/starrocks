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

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Batch 28: the defects the replay of Spark's own tests found (audit-b28.md). Each test names its revert item of
 * toggle-fixes-b.py; the expected texts are the Spark 3.5.2 / 4.2.0 originals measured on the local spark-sql
 * (audit-b28.md sections 0 and 2).
 */
public class SparkB28ReplayDefectsTest extends SparkTestBase {

    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
        // Spark has no LARGEINT and no DECIMAL256, and the Spark dialect cannot spell them (CAST(x AS LARGEINT) is an
        // unsupported data type, DECIMAL(50, 10) a Spark parse error, batch 27 Z9): the columns that keep the native
        // percentile_approx (B0d) are created with the default dialect, as SparkDecimalFunctionAlignmentTest does
        connectContext.getSessionVariable().setSqlDialect("StarRocks");
        try {
            starRocksAssert.withTable("CREATE TABLE `tb28_wide` (\n" +
                    "  `k` int NULL,\n" +
                    "  `li` largeint NULL,\n" +
                    "  `d256` decimal(50, 10) NULL\n" +
                    ") ENGINE=OLAP\n" +
                    "DUPLICATE KEY(`k`)\n" +
                    "DISTRIBUTED BY HASH(`k`) BUCKETS 3\n" +
                    "PROPERTIES (\"replication_num\" = \"1\");");
        } finally {
            connectContext.getSessionVariable().setSqlDialect("spark");
        }
    }

    @AfterEach
    public void resetSession() {
        use("3.5", "default");
    }

    private static void use(String version, String ansi) {
        connectContext.getSessionVariable().setSqlDialect("spark");
        connectContext.getSessionVariable().setSparkVersion(version);
        connectContext.getSessionVariable().setSparkAnsiEnabledRaw(ansi);
    }

    /**
     * B0a: a constant percentage that the analysis cannot fold reached the native percentile_cont as a computed column,
     * which the backend read as a ConstColumn (BE SIGSEGV on percentile_cont(pi() / 2)). It is rejected now; Spark
     * folds it (sqrt(0.25) is 1.5 there, a known difference of the error kind).
     */
    @Test
    public void testUnfoldablePercentageIsRejected() {
        for (String version : new String[] {"3.5", "4.2"}) {
            use(version, "default");
            analyzeFail("select percentile_cont(sqrt(0.25)) within group (order by tc) from tall",
                    "percentile_cont with a percentage that is a constant expression the Spark dialect cannot fold");
            analyzeFail("select percentile_cont(abs(-0.5)) within group (order by tc desc) from tall",
                    "cannot fold at analysis time");
        }
        // the shapes that are folded keep working
        analyzeSuccess("select percentile_cont(0.2 + 0.3) within group (order by tc) from tall");
        analyzeSuccess("select percentile_cont(cast('0.25' as double)) within group (order by tc) from tall");
    }

    /** B0b: percentile(x, p) took the native percentile_cont with the expression as it was. */
    @Test
    public void testPercentileFunctionFoldsThePercentage() {
        for (String version : new String[] {"3.5", "4.2"}) {
            use(version, "default");
            // Spark: [DATATYPE_MISMATCH.VALUE_OUT_OF_RANGE] Cannot resolve "percentile(id, 1.5, 1)" ...
            // (current value = 1.5D); the native message was "second parameter'value should be between 0 and 1"
            analyzeFail("select percentile(tc, 1.5) from tall", "[DATATYPE_MISMATCH.VALUE_OUT_OF_RANGE]");
            analyzeFail("select percentile(tc, 1.5) from tall", "(current value = 1.5D).");
            analyzeFail("select percentile(tc, pi() / 2) from tall", "(current value = 1.5707963267948966D).");
            analyzeFail("select percentile(tc, sqrt(0.25)) from tall", "cannot fold at analysis time");
        }
        analyzeSuccess("select percentile(tc, 0.5), median(tc) from tall");
    }

    /** B0c: pi() and e() are folded, so percentile_cont(pi() / 2) is Spark's range error. */
    @Test
    public void testPiAndEAreFolded() throws Exception {
        for (String version : new String[] {"3.5", "4.2"}) {
            use(version, "default");
            analyzeFail("select percentile_cont(pi() / 2) within group (order by tc) from tall",
                    "[DATATYPE_MISMATCH.VALUE_OUT_OF_RANGE] Cannot resolve \"percentile_cont(");
            analyzeFail("select percentile_cont(pi() / 2) within group (order by tc) from tall",
                    "The percentage must be between [0.0, 1.0] (current value = 1.5707963267948966D).");
            String plan = getFragmentPlan("select percentile_cont(pi() / 4) within group (order by tc), "
                    + "percentile_cont(e() / 10) within group (order by tc desc) from tall");
            Assertions.assertFalse(plan.contains("pi()"), plan);
            Assertions.assertFalse(plan.contains("e()"), plan);
            Assertions.assertTrue(plan.contains("0.785398"), plan);
        }
    }

    /**
     * B0d: a native percentile aggregate reached from a Spark statement (percentile_approx of a LARGEINT/DECIMAL256
     * child, percentile_approx_weighted) takes a literal parameter only; pi() / 4 is spark_divide, a plain column in
     * the backend.
     */
    @Test
    public void testNativePercentileAggregatesTakeLiteralParameters() {
        analyzeFail("select percentile_approx(li, pi() / 4) from tb28_wide",
                "percentile_approx with a parameter that is not a literal");
        analyzeFail("select percentile_approx(d256, pi() / 4) from tb28_wide",
                "percentile_approx with a parameter that is not a literal");
        analyzeFail("select percentile_approx_weighted(v1, v2, pi() / 4) from t0",
                "percentile_approx_weighted with a parameter that is not a literal");
        analyzeSuccess("select percentile_approx(li, 0.5), percentile_approx(d256, 0.25) from tb28_wide");
        analyzeSuccess("select percentile_approx_weighted(v1, v2, 0.5) from t0");
        // a Spark child takes spark_percentile_approx, which reads any column (B0 section 0.3)
        analyzeSuccess("select percentile_approx(v1, pi() / 4) from t0");
    }

    /** B1: bool_or/some/any of an all NULL group were false; the aggregates are max/min of the BOOLEAN. */
    @Test
    public void testBooleanAggregatesAreMaxAndMinOfBoolean() throws Exception {
        String plan = getFragmentPlan("select bool_or(v1 > 0), some(v1 > 0), any(v1 > 0), bool_and(v1 > 0), "
                + "every(v1 > 0) from t0");
        Assertions.assertTrue(plan.contains("max("), plan);
        Assertions.assertTrue(plan.contains("min("), plan);
        Assertions.assertFalse(plan.contains("bool_or("), plan);
        Assertions.assertFalse(plan.contains("count_if("), plan);
        // the window form, which every/bool_and could not take before
        analyzeSuccess("select v2, some(v1 > 0) over (partition by v2 order by v1), "
                + "every(v1 > 0) over (partition by v2 order by v1) from t0");
        // FILTER: CASE WHEN cond THEN value END, as for the other aggregates that ignore a NULL value
        analyzeSuccess("select bool_or(v1 > 0) filter (where v2 = 4), every(v1 > 0) filter (where v2 = 4) from t0");
        analyzeSuccess("select bool_or(null), every(null)");
        // Spark 3.5.2 group-by.sql 46-51, measured b28 A5/A6/A9
        analyzeFail("select every(1)", "[DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] Cannot resolve \"every(1)\" due to "
                + "data type mismatch: Parameter 1 requires the \"BOOLEAN\" type, however \"1\" has the type \"INT\".");
        analyzeFail("select some(1S)", "however \"1\" has the type \"SMALLINT\".");
        analyzeFail("select bool_and(1.0)", "however \"1.0\" has the type \"DECIMAL(2,1)\".");
        analyzeFail("select every('true')", "has the type \"STRING\".");
        use("4.2", "default");
        analyzeFail("select every(1)", "The first parameter requires the \"BOOLEAN\" type");
        // ANSI casts a STRING implicitly: every('true') is true in Spark 4.2 (measured b28 A8)
        analyzeSuccess("select every('true')");
    }

    /** B2: CAST(integral AS BINARY) wrote the decimal text (313233); Spark writes the big-endian bytes. */
    @Test
    public void testIntegralCastToBinaryIsBigEndian() throws Exception {
        String plan = getFragmentPlan("select hex(cast(v1 as binary)), hex(cast(cast(v1 as int) as binary)) from t0");
        Assertions.assertTrue(plan.contains("to_binary(lpad(hex("), plan);
        Assertions.assertTrue(plan.contains("4294967295"), plan);
        use("4.2", "default");
        analyzeFail("select cast(123 as binary)", "[DATATYPE_MISMATCH.CAST_WITH_CONF_SUGGESTION] Cannot resolve "
                + "\"CAST(123 AS BINARY)\" due to data type mismatch: cannot cast \"INT\" to \"BINARY\" with ANSI "
                + "mode on.");
        // a string keeps its cast in both modes
        analyzeSuccess("select cast(ta as binary) from tall");
    }

    /** B3: contains(true, 'ru') was false; the operands of the string predicates are Spark's strings. */
    @Test
    public void testStringPredicateOperandsAreSparkStrings() throws Exception {
        String plan = getFragmentPlan("select contains(v1 > 0, 'ru'), startswith(v1 > 0, 't'), endswith(te, '5'), "
                + "instr(v1 > 0, 'u') from t0, tall");
        Assertions.assertTrue(plan.contains("spark_bool_to_string("), plan);
        Assertions.assertTrue(plan.contains("spark_float_to_string("), plan);
    }

    /** B4: split('', '') was []; Spark splits the empty string into [""]. */
    @Test
    public void testSplitOfTheEmptyString() throws Exception {
        String plan = getFragmentPlan("select split(ta, ''), split(ta, '', -1) from tall");
        Assertions.assertTrue(plan.contains("['']"), plan);
        Assertions.assertTrue(plan.contains("regexp_split("), plan);
    }

    /** B5: mod(a, b) is Spark's remainder: REMAINDER_BY_ZERO with ANSI, the native mod returned NULL. */
    @Test
    public void testModIsTheRemainder() throws Exception {
        use("4.2", "default");
        String plan = getFragmentPlan("select mod(v1, v2) from t0");
        Assertions.assertTrue(plan.contains("spark_remainder("), plan);
        Assertions.assertFalse(plan.contains(" mod("), plan);
    }

    /** B6: count() is WRONG_NUM_ARGS in Spark; it was count(*). */
    @Test
    public void testCountWithoutArgumentsIsAnError() {
        analyzeFail("select count() from t0", "[WRONG_NUM_ARGS.WITH_SUGGESTION] The `count` requires  >= 1 parameters "
                + "but the actual number is 0. If you have to call this function with 0 parameters, set the legacy "
                + "configuration \"spark.sql.legacy.allowParameterlessCount\" to \"true\".");
        analyzeSuccess("select count(*), count(1), count(v1) from t0");
    }

    /** B7: any_value(x) OVER (...) is first_value; the native any_value is not a window function. */
    @Test
    public void testAnyValueOverAWindowIsFirstValue() throws Exception {
        String plan = getFragmentPlan("select any_value(v1) over (partition by v2 order by v3), "
                + "any_value(v1, true) over (partition by v2 order by v3) from t0");
        Assertions.assertTrue(plan.contains("first_value("), plan);
        Assertions.assertFalse(plan.contains("any_value("), plan);
    }

    /**
     * B8: any_value(x) without OVER is the #any_value alternative of the grammar, which had no visitor
     * (SparkUnsupportedException, also before batch 28); Spark 3.5.2 and 4.2.0 run it as First(x). It is the native
     * any_value aggregate now; IGNORE NULLS is rejected for the aggregate as first(x, true) is.
     */
    @Test
    public void testAnyValueAggregateIsParsed() throws Exception {
        String plan = getFragmentPlan("select v2, any_value(v1) from t0 group by v2");
        Assertions.assertTrue(plan.contains("any_value("), plan);
        analyzeFail("select any_value(v1 ignore nulls) from t0",
                "any_value(..., ignoreNulls = true) is supported as a window function only");
    }
}
