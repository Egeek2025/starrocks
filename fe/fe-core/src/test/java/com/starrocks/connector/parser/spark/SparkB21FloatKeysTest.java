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
 * Phase 2 batch 21 (handbook/plans/active/2026-11-12-spark42-alignment/drafts-p2/batch21-float-hash-group.md,
 * audit-b21.md): the FLOAT/DOUBLE keys of the Spark dialect follow Spark's NormalizeFloatingNumbers (-0.0 is 0.0,
 * every NaN one value, NaN equals NaN), and max/min/array_max/array_min order NaN above every value. The values are
 * checked by the backend tests and test/sql test_spark_b21_float_keys; here the plans. The native dialect keeps its
 * keys (the second half of every test).
 * tall: ta varchar, tb smallint, tc int, td bigint, te float, tf double, th datetime, ti date, tj decimal(9, 3).
 */
public class SparkB21FloatKeysTest extends SparkTestBase {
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

    private static String sparkPlan(String sql) throws Exception {
        connectContext.getSessionVariable().setSqlDialect("spark");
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

    /** S1: a join of two FLOAT/DOUBLE columns compares their keys and stays a hash join (b18_nan_join, J1). */
    @Test
    public void testJoinKeysAreNormalized() throws Exception {
        String join = sparkPlan("select a.tc from tall a join tall b on a.tf = b.tf");
        assertContains(join, "equal join conjunct", "spark_float_key(");
        assertNotContains(join, "NESTLOOP");
        // a self join without an alias on one side; the ON predicate is a single equality, so its root is the
        // replaced node (QueryAnalyzer.visitJoin keeps the analyzed ON predicate)
        String unaliased = sparkPlan("select tall.tc from tall join tall t2 on tall.tf = t2.tf");
        assertContains(unaliased, "equal join conjunct", "spark_float_key(");
        assertNotContains(unaliased, "NESTLOOP");
        // the key inside an AND (a child of the ON predicate)
        assertContains(sparkPlan("select a.tc from tall a join tall b on a.tf = b.tf and a.tc = b.tc"),
                "equal join conjunct", "spark_float_key(");
        String implicit = sparkPlan("select a.tc from tall a, tall b where a.te = b.te and a.tc = b.tc");
        assertContains(implicit, "equal join conjunct", "spark_float_key(");
        // FLOAT against DOUBLE: the FLOAT side is widened, both keys are the bits of the DOUBLE value
        String mixed = sparkPlan("select a.tc from tall a join tall b on a.te = b.tf");
        assertContains(mixed, "equal join conjunct", "spark_float_key(");
        // <=> keeps its NULL handling
        assertContains(sparkPlan("select a.tc from tall a join tall b on a.tf <=> b.tf"), "spark_float_key(", "<=>");
        // an integral key stays native
        assertNotContains(sparkPlan("select a.tc from tall a join tall b on a.tc = b.tc"), "spark_float_key(");
        // a correlated EXISTS compares the keys as well
        assertContains(sparkPlan("select tc from tall a where exists (select 1 from tall b where b.tf = a.tf)"),
                "spark_float_key(");
        assertNotContains(nativePlan("select a.tc from tall a join tall b on a.tf = b.tf"), "spark_float_key(");
    }

    /** S2: GROUP BY, DISTINCT and the window partition group the normalized value (b18_nan_group, b18_nan_distinct). */
    @Test
    public void testGroupDistinctAndPartitionKeysAreNormalized() throws Exception {
        assertContains(sparkPlan("select tf, count(*) from tall group by tf"), "spark_normalize_floating(");
        assertContains(sparkPlan("select te, tc, count(*) from tall group by te, tc"), "spark_normalize_floating(");
        assertContains(sparkPlan("select k, count(*) from (select tf + 1 k from tall) t group by k"),
                "spark_normalize_floating(");
        assertContains(sparkPlan("select distinct tf from tall"), "spark_normalize_floating(");
        assertContains(sparkPlan("select tc, count(*) over (partition by tf) from tall"), "spark_normalize_floating(");
        // the aggregate argument keeps the value: max(tf) is spark_max of the column, not of the normalized key
        String grouped = sparkPlan("select tf, max(tf) from tall group by tf");
        assertContains(grouped, "spark_normalize_floating(", "spark_max(");
        // an integral key, and the native dialect, keep the native key
        assertNotContains(sparkPlan("select tc, count(*) from tall group by tc"), "spark_normalize_floating(");
        assertNotContains(nativePlan("select tf, count(*) from tall group by tf"), "spark_normalize_floating(");
        assertNotContains(nativePlan("select distinct tf from tall"), "spark_normalize_floating(");
        assertNotContains(nativePlan("select tc, count(*) over (partition by tf) from tall"),
                "spark_normalize_floating(");
    }

    /** S2: UNION DISTINCT, INTERSECT and EXCEPT compare the normalized values; UNION ALL keeps the values. */
    @Test
    public void testSetOperationKeysAreNormalized() throws Exception {
        assertContains(sparkPlan("select tf from tall union select tf from tall"), "spark_normalize_floating(");
        assertContains(sparkPlan("select tf from tall intersect select tf from tall"), "spark_normalize_floating(");
        assertContains(sparkPlan("select tf from tall except select tf from tall"), "spark_normalize_floating(");
        assertNotContains(sparkPlan("select tf from tall union all select tf from tall"), "spark_normalize_floating(");
        assertNotContains(sparkPlan("select tc from tall intersect select tc from tall"), "spark_normalize_floating(");
        assertNotContains(nativePlan("select tf from tall intersect select tf from tall"), "spark_normalize_floating(");
    }

    /**
     * S3: IN subquery matches -0.0 with 0.0 and NaN with NaN; the single column NOT IN subquery is Spark's null aware
     * anti join, NaN canonical but -0.0 apart from 0.0 (measured, audit-b21.md section 3); count(DISTINCT) counts the
     * normalized values in both of its plans (multi_distinct_count and the group by rewrite).
     */
    @Test
    public void testSubqueryAndCountDistinctKeys() throws Exception {
        String in = sparkPlan("select tc from tall where tf in (select tf from tall where tc > 1)");
        assertContains(in, "spark_float_key(");
        assertNotContains(in, "spark_float_naaj_key(");
        String notIn = sparkPlan("select tc from tall where tf not in (select tf from tall where tc > 1)");
        assertContains(notIn, "spark_float_naaj_key(");
        assertContains(sparkPlan("select count(distinct tf) from tall"), "spark_float_key(");
        assertContains(sparkPlan("select count(distinct tf), count(distinct te), count(*) from tall"),
                "spark_float_key(");
        assertNotContains(sparkPlan("select count(distinct tc) from tall"), "spark_float_key(");
        assertNotContains(nativePlan("select tc from tall where tf in (select tf from tall where tc > 1)"),
                "spark_float_key(");
        assertNotContains(nativePlan("select count(distinct tf) from tall"), "spark_float_key(");
    }

    /**
     * S4, S5: max/min and array_max/array_min of FLOAT/DOUBLE order NaN above every value (b18_nan_minmax,
     * b18_nan_array_max); spark_max has no meta scan rewrite, the zone map leaves NaN out. Other types keep the native
     * functions.
     */
    @Test
    public void testMaxMinAndArrayMaxMin() throws Exception {
        String agg = sparkPlan("select max(tf), min(te), max(tc), min(td) from tall");
        assertContains(agg, "spark_max(", "spark_min(");
        // the INT max and the BIGINT min stay native
        assertContains(agg, " max(", " min(");
        assertNotContains(agg, "META");
        assertContains(sparkPlan("select max(tf) over (partition by tc order by td) from tall"), "spark_max(");
        assertContains(sparkPlan("select array_max(array(tf, 1.0D)), array_min(array(te, 1.0F)) from tall"),
                "spark_array_max(", "spark_array_min(");
        assertNotContains(sparkPlan("select array_max(array(tc, 1)) from tall"), "spark_array_max(");
        // greatest/least of FLOAT/DOUBLE stay on spark_greatest/spark_least (batch 18)
        assertContains(sparkPlan("select greatest(tf, 1.0D) from tall"), "spark_greatest(");
        // two statements: an aggregate and a column outside it in one SELECT is not valid StarRocks SQL
        assertNotContains(nativePlan("select max(tf), min(te) from tall"), "spark_max(", "spark_min(");
        assertNotContains(nativePlan("select array_max([tf, 1.0]) from tall"), "spark_array_max(");
    }
}
