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

import java.util.regex.Pattern;

/**
 * Phase 2 batch 22 (handbook/plans/active/2026-11-12-spark42-alignment/drafts-p2/batch22-array-sets.md,
 * audit-b22.md): the array set functions and element searches of FLOAT/DOUBLE elements run the spark_array_*
 * functions in the Spark dialect. The set functions pass the Spark version (TRUE for 4.2: -0.0 is 0.0 and the output
 * is normalized; FALSE for 3.5: -0.0 and 0.0 are two elements); the searches compare as Spark's ordering in both
 * versions. Other element types keep the native function (array_except and arrays_overlap are rejected). The values
 * are checked by the backend tests and test/sql test_spark_b22_array_sets; here the plans.
 * tall: ta varchar, tb smallint, tc int, td bigint, te float, tf double, th datetime, ti date, tj decimal(9, 3).
 */
public class SparkB22ArraySetsTest extends SparkTestBase {
    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
    }

    @AfterEach
    public void resetSession() {
        connectContext.getSessionVariable().setSqlDialect("spark");
        connectContext.getSessionVariable().setSparkVersion("3.5");
        connectContext.getSessionVariable().setSparkAnsiEnabledRaw("default");
    }

    private static String sparkPlan(String version, String sql) throws Exception {
        connectContext.getSessionVariable().setSqlDialect("spark");
        connectContext.getSessionVariable().setSparkVersion(version);
        return getFragmentPlan(sql);
    }

    private static String nativePlan(String sql) throws Exception {
        connectContext.getSessionVariable().setSqlDialect("starrocks");
        try {
            return getFragmentPlan(sql);
        } finally {
            connectContext.getSessionVariable().setSqlDialect("spark");
        }
    }

    private static void assertContains(String plan, String... parts) {
        for (String part : parts) {
            Assertions.assertTrue(plan.contains(part), part + " missing in\n" + plan);
        }
    }

    private static void assertNotContains(String plan, String... parts) {
        for (String part : parts) {
            Assertions.assertFalse(plan.contains(part), part + " found in\n" + plan);
        }
    }

    /** The call of the function ends with the version constant. */
    private static void assertVersion(String plan, String function, boolean v42) {
        Pattern pattern = Pattern.compile(Pattern.quote(function + "(") + "[^\\n]*" + (v42 ? "TRUE" : "FALSE") + "\\)");
        Assertions.assertTrue(pattern.matcher(plan).find(), function + " with " + (v42 ? "TRUE" : "FALSE")
                + " missing in\n" + plan);
    }

    /**
     * V1: array_distinct, array_union (the distinct elements of the concatenation), array_intersect, array_except and
     * arrays_overlap of FLOAT/DOUBLE elements run the spark_ functions with the version of the statement.
     */
    @Test
    public void testSetFunctionsPassTheSparkVersion() throws Exception {
        String sql = "select array_distinct(array(tf, tf)), array_union(array(te), array(te)), "
                + "array_intersect(array(tf), array(tf)), array_except(array(te), array(te)), "
                + "arrays_overlap(array(tf), array(tf)) from tall";
        for (String version : new String[] {"3.5", "4.2"}) {
            boolean v42 = "4.2".equals(version);
            String plan = sparkPlan(version, sql);
            assertVersion(plan, "spark_array_distinct", v42);
            assertVersion(plan, "spark_array_intersect", v42);
            assertVersion(plan, "spark_array_except", v42);
            assertVersion(plan, "spark_arrays_overlap", v42);
            // array_union is array_distinct of array_concat
            assertContains(plan, "spark_array_distinct(array_concat(");
            assertNotContains(plan, " array_distinct(", " array_intersect(", " arrays_overlap(");
        }
    }

    /**
     * V1: an integer and a FLOAT/DOUBLE array are compared in the wider type (FLOAT with an integer, DOUBLE with a
     * DOUBLE or a DECIMAL), as Spark coerces the two arrays.
     */
    @Test
    public void testMixedElementTypesAreWidened() throws Exception {
        String plan = sparkPlan("3.5", "select array_intersect(array(tc), array(te)), arrays_overlap(array(tj), "
                + "array(te)), array_except(array(td), array(tf)) from tall");
        // the INT, DECIMAL and BIGINT arrays are cast to the element type of the other array (the function exists for
        // ARRAY<FLOAT> and ARRAY<DOUBLE> only, so the plan resolves only with the cast)
        assertContains(plan, "spark_array_intersect(", "spark_arrays_overlap(", "spark_array_except(");
    }

    /**
     * V1: other element types keep the native array_distinct and array_intersect; array_except has no native
     * function and arrays_overlap returns false where Spark returns NULL, so both stay rejected for them.
     */
    @Test
    public void testOtherElementTypes() throws Exception {
        String plan = sparkPlan("3.5", "select array_distinct(array(tc, tc)), array_intersect(array(ta), array(ta)), "
                + "array_union(array(td), array(td)) from tall");
        assertContains(plan, "array_distinct(", "array_intersect(");
        assertNotContains(plan, "spark_array_distinct(", "spark_array_intersect(");
        analyzeFail("select arrays_overlap(array(tc), array(tc)) from tall", "NULL");
        analyzeFail("select arrays_overlap(array(ta), array(ta)) from tall", "FLOAT and DOUBLE");
        analyzeFail("select array_except(array(tc), array(tc)) from tall", "FLOAT and DOUBLE");
    }

    /**
     * V2: array_contains (inside its NULL rule), array_position, array_remove and map_contains_key with a FLOAT/DOUBLE
     * element or search value compare -0.0 equal to 0.0 and NaN equal to NaN in both versions; other types stay native.
     */
    @Test
    public void testElementSearches() throws Exception {
        for (String version : new String[] {"3.5", "4.2"}) {
            String plan = sparkPlan(version, "select array_contains(array(tf), tf), array_position(array(te), te), "
                    + "array_remove(array(tf, 1.0D), tf), map_contains_key(map(tf, 1), tf), "
                    + "array_contains(array(tc), tf) from tall");
            assertContains(plan, "spark_array_contains(", "spark_array_position(", "spark_array_remove(",
                    "map_keys(");
            assertNotContains(plan, " array_contains(", " array_position(", " array_remove(");
        }
        String integers = sparkPlan("3.5", "select array_contains(array(tc), tc), array_position(array(tc), 1), "
                + "array_remove(array(tc), 1), map_contains_key(map(tc, 1), 1) from tall");
        assertContains(integers, "array_contains(", "array_position(", "array_remove(");
        assertNotContains(integers, "spark_array_contains(", "spark_array_position(", "spark_array_remove(");
        // the NULL rule of array_contains is kept around the spark_ call (a NULL element and no match is NULL)
        assertContains(sparkPlan("3.5", "select array_contains(array(tf, null), tf) from tall"),
                "spark_array_contains(", "array_length(");
    }

    /** V1, V2: the default dialect keeps the native functions. */
    @Test
    public void testDefaultDialectIsUnchanged() throws Exception {
        String plan = nativePlan("select array_distinct([tf, tf]), array_intersect([tf], [tf]), "
                + "array_contains([tf], tf), array_position([te], te), array_remove([tf], tf), "
                + "arrays_overlap([tf], [tf]) from tall");
        assertNotContains(plan, "spark_array_", "spark_arrays_");
    }
}
