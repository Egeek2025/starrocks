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

import com.starrocks.server.GlobalStateMgr;
import com.starrocks.sql.analyzer.Analyzer;
import com.starrocks.sql.ast.CreateViewStmt;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Batch 33 (audit-b33-fix3.md): the floating point keys that batch 21 and P31-109 left to StarRocks, which compares the
 * bytes of the value (-0.0 and 0.0 are two values; P31-116 to P31-125), and the HAVING of a correlated EXISTS of an
 * aggregate without GROUP BY (P31-126 to P31-128). Expected behaviour from NormalizeFloatingNumbers.scala and
 * subquery.scala of Spark 3.5.2 and 4.2.0 and from the results of both versions (b33/fix3-spark-*.txt); the values are
 * checked on the cluster by test_spark_b33_fix3 and, for the function, by spark_complex_comparison_test.
 */
public class SparkB33Fix3Test extends SparkTestBase {
    private static final String[] VERSIONS = {"3.5", "4.2"};
    private static final String FLOAT_KEY = "spark_float_key(";
    private static final String FLOAT_NAAJ_KEY = "spark_float_naaj_key(";
    private static final String FLOAT_NORMALIZE = "spark_normalize_floating(";
    private static final String COMPLEX_KEY = "spark_complex_key(";
    private static final String COMPLEX_NORMALIZE = "spark_complex_normalize(";
    private static final String[] KEY_FUNCTIONS = {
            FLOAT_KEY, FLOAT_NAAJ_KEY, FLOAT_NORMALIZE, COMPLEX_KEY, COMPLEX_NORMALIZE};

    private String savedVersion;
    private String savedAnsi;
    private boolean savedDowngrade;

    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
        connectContext.getSessionVariable().setSqlDialect("StarRocks");
        try {
            for (String table : new String[] {"b33_keys", "b33_other"}) {
                starRocksAssert.withTable("create table " + table + " (i int, vf float, vd double, ad array<double>, "
                        + "af array<float>, ai array<int>, sd struct<a int, b double>, si struct<a int>, "
                        + "md map<int, double>) duplicate key(i) distributed by hash(i) buckets 1 "
                        + "properties('replication_num' = '1')");
            }
        } finally {
            connectContext.getSessionVariable().setSqlDialect("spark");
        }
    }

    @BeforeEach
    public void save() {
        savedVersion = connectContext.getSessionVariable().getSparkVersion();
        savedAnsi = connectContext.getSessionVariable().getSparkAnsiEnabledRaw();
        savedDowngrade = connectContext.getSessionVariable().isEnableDialectDowngrade();
        // what the Spark parser rejects must not be handed to the StarRocks parser
        connectContext.getSessionVariable().setEnableDialectDowngrade(false);
    }

    @AfterEach
    public void restore() {
        connectContext.getSessionVariable().setSqlDialect("spark");
        connectContext.getSessionVariable().setSparkVersion(savedVersion);
        connectContext.getSessionVariable().setSparkAnsiEnabledRaw(savedAnsi);
        connectContext.getSessionVariable().setEnableDialectDowngrade(savedDowngrade);
    }

    /** 3.5 without ANSI and 4.2 with it, the two defaults. */
    private static void version(String version) {
        connectContext.getSessionVariable().setSparkVersion(version);
        connectContext.getSessionVariable().setSparkAnsiEnabled(version.equals("4.2"));
    }

    private static void assertContains(String text, String... parts) {
        for (String part : parts) {
            Assertions.assertTrue(text.contains(part), part + " missing in\n" + text);
        }
    }

    private static void assertNotContains(String text, String... parts) {
        for (String part : parts) {
            Assertions.assertFalse(text.contains(part), part + " found in\n" + text);
        }
    }

    private static int count(String text, String part) {
        return text.split(Pattern.quote(part), -1).length - 1;
    }

    /** The expression above the aggregation reads the column that the aggregation groups by, not the one below it. */
    private static void assertReadsKey(String sql, String column, String suffix) throws Exception {
        String plan = getFragmentPlan(sql);
        Matcher key = Pattern.compile("group by: (?:\\d+: \\w+, )*?(\\d+: " + column + ")\\b").matcher(plan);
        Assertions.assertTrue(key.find(), sql + "\n" + plan);
        Assertions.assertTrue(plan.contains(key.group(1) + suffix), key.group(1) + suffix + " missing: " + sql + "\n" + plan);
    }

    private static void createSparkView(String name, String query) throws Exception {
        CreateViewStmt createView = (CreateViewStmt) parseOne("CREATE VIEW " + name + " AS " + query);
        Analyzer.analyze(createView, connectContext);
        GlobalStateMgr.getCurrentState().getLocalMetastore().createView(createView);
    }

    /** The plan of a statement of the default dialect: a Spark view is read back from its Spark text there. */
    private static String nativePlan(String sql) throws Exception {
        connectContext.getSessionVariable().setSqlDialect("StarRocks");
        try {
            return getFragmentPlan(sql);
        } finally {
            connectContext.getSessionVariable().setSqlDialect("spark");
        }
    }

    // ------------------------------------------------ P31-116 GROUP BY and DISTINCT of nested values -------------

    @Test
    public void groupByAndDistinctNormalizeNestedValues() throws Exception {
        String[] normalized = {
                "select ad, count(*) from b33_keys group by ad",
                "select count(*) from b33_keys group by af",
                "select sd, count(*) from b33_keys group by sd",
                "select w, count(*) from (select array(sd) as w from b33_keys) t group by w",
                "select distinct ad from b33_keys",
                "select distinct sd, i from b33_keys order by i",
                "select ad, count(*) from b33_keys group by ad having ad = array(0.0D) order by ad"};
        for (String version : VERSIONS) {
            version(version);
            for (String sql : normalized) {
                assertContains(getFragmentPlan(sql), "group by:", COMPLEX_NORMALIZE);
            }
            // the bytes of the other values are equal exactly when the values are: the plan is the one of StarRocks
            for (String sql : new String[] {
                    "select ai, count(*) from b33_keys group by ai",
                    "select distinct si from b33_keys",
                    "select md, count(*) from b33_keys group by md",
                    "select ai, i, count(*) from b33_keys group by rollup (ai, i)"}) {
                assertNotContains(getFragmentPlan(sql), KEY_FUNCTIONS);
            }
            // a scalar key keeps the function of batch 21
            String scalar = getFragmentPlan("select vd, count(*) from b33_keys group by vd");
            assertContains(scalar, FLOAT_NORMALIZE);
            assertNotContains(scalar, COMPLEX_NORMALIZE);
        }
    }

    @Test
    public void aggregateArgumentsReadTheValueNotTheKey() throws Exception {
        for (String version : VERSIONS) {
            version(version);
            // Spark: max(v) beside GROUP BY v sees the values of the rows, only the key is normalized
            String plan = getFragmentPlan("select ad, count(ad), max(i) from b33_keys group by ad");
            Assertions.assertEquals(1, count(plan, COMPLEX_NORMALIZE), plan);
            String rollup = getFragmentPlan("select vd, sum(vd) from b33_keys group by rollup (vd)");
            Assertions.assertEquals(1, count(rollup, FLOAT_NORMALIZE), rollup);
        }
    }

    @Test
    public void fieldsOfAStructKeyAreReadFromTheKey() throws Exception {
        // the group by key replaces the column: a field of it must resolve to the key, not to the column below the
        // aggregation, which the plan does not have there
        String[] queries = {
                "select sd.b, count(*) from b33_keys group by sd",
                "select t.sd.b, count(*) from b33_keys t group by t.sd",
                "select sd.a, sd.b, max(sd.b) from b33_keys group by sd",
                "select sd, count(*) from b33_keys group by sd having sd.a = 1 order by sd.b",
                "select sd.a, i, count(*) from b33_keys group by rollup (sd, i)",
                "select distinct sd from b33_keys order by sd.b"};
        for (String version : VERSIONS) {
            version(version);
            for (String sql : queries) {
                assertContains(getFragmentPlan(sql), COMPLEX_NORMALIZE);
            }
            assertReadsKey("select sd.b, count(*) from b33_keys group by sd", "sd", ".b");
            assertReadsKey("select sd, count(*) from b33_keys group by sd order by sd.b", "sd", ".b");
            assertReadsKey("select sd.a, i, count(*) from b33_keys group by rollup (sd, i)", "sd", ".a");
            assertReadsKey("select distinct sd from b33_keys order by sd.b", "sd", ".b");
            assertContains(getFragmentPlan("select ad[0], cardinality(ad) from b33_keys group by ad"),
                    COMPLEX_NORMALIZE);
        }
    }

    @Test
    public void orderByOfADistinctValueReadsTheKey() throws Exception {
        // P31-131: ORDER BY finds the item by its alias, which kept the column below the DISTINCT: the statement failed
        // with "missing statistic of col" for the scalar key of batch 21 as well
        for (String version : VERSIONS) {
            version(version);
            for (String sql : new String[] {
                    "select distinct vd from b33_keys order by vd + 1",
                    "select distinct vd as k from b33_keys order by abs(k)",
                    "select distinct vd, i from b33_keys order by i, -vd"}) {
                assertContains(getFragmentPlan(sql), FLOAT_NORMALIZE);
            }
            for (String sql : new String[] {
                    "select distinct ad from b33_keys order by ad[0]",
                    "select distinct ad as k from b33_keys order by size(k)",
                    "select distinct ad, ad[0] from b33_keys order by ad[0]"}) {
                assertContains(getFragmentPlan(sql), COMPLEX_NORMALIZE);
            }
            assertReadsKey("select distinct vd from b33_keys order by vd + 1", "vd", " + 1");
            assertReadsKey("select distinct ad from b33_keys order by ad[0]", "ad", "[");
        }
    }

    // ------------------------------------------------ P31-117 grouping sets and P31-118 PIVOT ---------------------

    @Test
    public void groupingSetsNormalizeTheirKeys() throws Exception {
        String[] queries = {
                "select vd, count(*) from b33_keys group by rollup (vd)",
                "select vd, count(*) from b33_keys group by cube (vd)",
                "select vd, i, count(*) from b33_keys group by grouping sets ((vd, i), (vd), (i), ())",
                "select vd, count(*) from b33_keys group by vd with rollup",
                "select vf, count(*) from b33_keys group by vf grouping sets ((vf))",
                "select vd, grouping(vd), grouping_id() from b33_keys group by rollup (vd)",
                "select -vd as w, count(*) from b33_keys group by rollup (-vd)",
                "select t.vd, grouping(vd), count(*) from b33_keys t group by rollup (t.vd)",
                "select vd, count(*) from b33_keys group by rollup (vd, vd)"};
        for (String version : VERSIONS) {
            version(version);
            for (String sql : queries) {
                String plan = getFragmentPlan(sql);
                assertContains(plan, "REPEAT_NODE");
                Assertions.assertEquals(1, count(plan, FLOAT_NORMALIZE), sql + "\n" + plan);
            }
            assertContains(getFragmentPlan("select ad, count(*) from b33_keys group by rollup (ad)"),
                    "REPEAT_NODE", COMPLEX_NORMALIZE);
            assertNotContains(getFragmentPlan("select i, count(*) from b33_keys group by rollup (i)"), KEY_FUNCTIONS);
        }
    }

    @Test
    public void theRepeatNodeReadsTheNormalizedKey() throws Exception {
        version("4.2");
        // repeat 1 lines [[], [n]]: n is the normalized column, and so is the key of the aggregation above it
        String plan = getFragmentPlan("select vd, count(*) from b33_keys group by rollup (vd)");
        Matcher key = Pattern.compile("<slot (\\d+)> : spark_normalize_floating\\(").matcher(plan);
        Assertions.assertTrue(key.find(), plan);
        assertContains(plan, "repeat: repeat 1 lines [[], [" + key.group(1) + "]]");
    }

    @Test
    public void pivotNormalizesItsImplicitKeys() throws Exception {
        for (String version : VERSIONS) {
            version(version);
            assertContains(getFragmentPlan("select * from (select vd, i, vf from b33_keys) t "
                    + "pivot (count(vf) for i in (1, 2))"), FLOAT_NORMALIZE);
            assertContains(getFragmentPlan("select * from (select ad, i, vf from b33_keys) t "
                    + "pivot (count(vf) for i in (1, 2))"), COMPLEX_NORMALIZE);
            assertNotContains(getFragmentPlan("select * from (select ai, i, vf from b33_keys) t "
                    + "pivot (count(vf) for i in (1, 2))"), KEY_FUNCTIONS);
        }
    }

    // ------------------------------------------------ P31-119 set operations, P31-120 windows, count(DISTINCT) ----

    @Test
    public void setOperationsNormalizeNestedValues() throws Exception {
        for (String version : VERSIONS) {
            version(version);
            for (String operator : new String[] {"union", "intersect", "except"}) {
                assertContains(getFragmentPlan(
                        "select ad from b33_keys " + operator + " select ad from b33_other"), COMPLEX_NORMALIZE);
                assertContains(getFragmentPlan(
                        "select sd from b33_keys " + operator + " select sd from b33_other"), COMPLEX_NORMALIZE);
                assertNotContains(getFragmentPlan(
                        "select ai from b33_keys " + operator + " select ai from b33_other"), KEY_FUNCTIONS);
            }
            // UNION ALL has no key
            assertNotContains(getFragmentPlan("select ad from b33_keys union all select ad from b33_other"),
                    KEY_FUNCTIONS);
        }
    }

    @Test
    public void windowPartitionsUseTheKeyOfNestedValues() throws Exception {
        for (String version : VERSIONS) {
            version(version);
            assertContains(getFragmentPlan("select i, count(*) over (partition by ad) from b33_keys"),
                    "ANALYTIC", COMPLEX_KEY);
            assertContains(getFragmentPlan("select ad, row_number() over (partition by ad, i order by vd) from b33_keys"),
                    "ANALYTIC", COMPLEX_KEY);
            assertNotContains(getFragmentPlan("select i, count(*) over (partition by ai) from b33_keys"), KEY_FUNCTIONS);
        }
    }

    @Test
    public void countDistinctUsesTheKeyOfNestedValues() throws Exception {
        for (String version : VERSIONS) {
            version(version);
            assertContains(getFragmentPlan("select count(distinct ad) from b33_keys"), COMPLEX_KEY);
            assertContains(getFragmentPlan("select count(distinct sd) from b33_keys"), COMPLEX_KEY);
            assertContains(getFragmentPlan("select i, count(distinct ad, vd), count(distinct i) from b33_keys group by i"),
                    COMPLEX_KEY, FLOAT_KEY);
            assertNotContains(getFragmentPlan("select count(distinct ai) from b33_keys"), KEY_FUNCTIONS);
        }
    }

    // ------------------------------------------------ P31-121 IN of a subquery ------------------------------------

    @Test
    public void inSubqueryComparesTheKeysOfNestedValues() throws Exception {
        String[] nested = {
                "select i from b33_keys where ad in (select ad from b33_other)",
                "select i from b33_keys where sd in (select sd from b33_other)",
                "select i from b33_keys where af in (select ad from b33_other)",
                "select i from b33_keys where ai in (select ad from b33_other)",
                "select i from b33_keys t where ad in (select ad from b33_other o where o.i = t.i)",
                "select i from b33_keys where not (ad not in (select ad from b33_other))"};
        for (String version : VERSIONS) {
            version(version);
            for (String sql : nested) {
                String plan = getFragmentPlan(sql);
                assertContains(plan, "SEMI JOIN", "equal join conjunct");
                Assertions.assertTrue(count(plan, COMPLEX_KEY) >= 2, sql + "\n" + plan);
            }
            // one floating side is enough: -0.0 IN (0)
            String mixed = getFragmentPlan("select i from b33_keys where vd in (select i from b33_other)");
            Assertions.assertTrue(count(mixed, FLOAT_KEY) >= 2, mixed);
            assertNotContains(getFragmentPlan("select i from b33_keys where ai in (select ai from b33_other)"),
                    KEY_FUNCTIONS);
            assertNotContains(getFragmentPlan("select i from b33_keys where i in (select i from b33_other)"),
                    KEY_FUNCTIONS);
        }
    }

    @Test
    public void notInSubqueryIsUnchanged() throws Exception {
        // the null-aware anti join of Spark compares the values: 0.0 is not in (-0.0) there, NaN is in (NaN)
        for (String version : VERSIONS) {
            version(version);
            for (String sql : new String[] {
                    "select i from b33_keys where ad not in (select ad from b33_other)",
                    "select i from b33_keys where not (ad in (select ad from b33_other))",
                    "select i from b33_keys where vd not in (select i from b33_other)"}) {
                String plan = getFragmentPlan(sql);
                assertContains(plan, "NULL AWARE LEFT ANTI JOIN");
                assertNotContains(plan, KEY_FUNCTIONS);
            }
            String scalar = getFragmentPlan("select i from b33_keys where vd not in (select vd from b33_other)");
            assertContains(scalar, FLOAT_NAAJ_KEY);
            assertNotContains(scalar, FLOAT_KEY);
        }
    }

    // ------------------------------------------------ P31-122 to P31-125 USING and NATURAL -------------------------

    @Test
    public void usingComparesFloatingKeys() throws Exception {
        for (String version : VERSIONS) {
            version(version);
            for (String join : new String[] {
                    "join", "left join", "right join", "full join", "left semi join", "left anti join"}) {
                for (String column : new String[] {"vd", "vf"}) {
                    String plan = getFragmentPlan("select t.i from (select i, " + column + " from b33_keys) t " + join
                            + " (select i as j, " + column + " from b33_other) u using (" + column + ")");
                    assertContains(plan, "HASH JOIN", "equal join conjunct");
                    Assertions.assertTrue(count(plan, FLOAT_KEY) >= 2, join + " " + column + "\n" + plan);
                }
                String nested = getFragmentPlan("select t.i from (select i, ad from b33_keys) t " + join
                        + " (select i as j, ad from b33_other) u using (ad)");
                assertContains(nested, "HASH JOIN", "equal join conjunct");
                Assertions.assertTrue(count(nested, COMPLEX_KEY) >= 2, join + "\n" + nested);
                assertNotContains(getFragmentPlan("select t.i from (select i, ai from b33_keys) t " + join
                        + " (select i as j, ai from b33_other) u using (ai)"), KEY_FUNCTIONS);
            }
        }
    }

    @Test
    public void naturalJoinComparesFloatingKeys() throws Exception {
        for (String version : VERSIONS) {
            version(version);
            for (String join : new String[] {"natural join", "natural left join", "natural full join"}) {
                String plan = getFragmentPlan("select i, j from (select i, vd from b33_keys) t " + join
                        + " (select i as j, vd from b33_other) u");
                assertContains(plan, "equal join conjunct");
                Assertions.assertTrue(count(plan, FLOAT_KEY) >= 2, plan);
            }
        }
    }

    @Test
    public void onlyTheFloatingColumnsOfUsingAreRewritten() throws Exception {
        for (String version : VERSIONS) {
            version(version);
            String plan = getFragmentPlan("select i, vd from b33_keys t join b33_other u using (i, vd)");
            // two conjuncts of one hash join, i keeps its column
            Assertions.assertEquals(2, count(plan, "equal join conjunct"), plan);
            Assertions.assertTrue(Pattern.compile("equal join conjunct: \\d+: i = \\d+: i\\b").matcher(plan).find(), plan);
            Assertions.assertTrue(count(plan, FLOAT_KEY) >= 2, plan);
            assertNotContains(getFragmentPlan("select i from b33_keys t join b33_other u using (i)"), KEY_FUNCTIONS);
        }
    }

    @Test
    public void usingOfTwoTypesComparesTheCommonType() throws Exception {
        for (String version : VERSIONS) {
            version(version);
            for (String join : new String[] {"join", "full join"}) {
                for (String left : new String[] {"vf", "cast(vf as int)", "cast(i as decimal(9, 2))"}) {
                    String plan = getFragmentPlan("select t.i, v from (select i, " + left + " as v from b33_keys) t "
                            + join + " (select i as j, vd as v from b33_other) u using (v)");
                    assertContains(plan, "equal join conjunct");
                    Assertions.assertTrue(count(plan, FLOAT_KEY) >= 2, plan);
                }
                for (String left : new String[] {"af", "ai"}) {
                    String plan = getFragmentPlan("select t.i, v from (select i, " + left + " as v from b33_keys) t "
                            + join + " (select i as j, ad as v from b33_other) u using (v)");
                    assertContains(plan, "equal join conjunct", COMPLEX_KEY + "CAST(");
                }
            }
        }
    }

    @Test
    public void usingOfAStructColumnResolves() throws Exception {
        // a STRUCT column could not be a USING column: Column 'sd' is ambiguous (SlotRef resolves it by its name only)
        for (String version : VERSIONS) {
            version(version);
            for (String join : new String[] {"join", "left join", "right join", "left semi join"}) {
                for (String column : new String[] {"sd", "si"}) {
                    assertContains(getFragmentPlan("select t.i from (select i, " + column + " from b33_keys) t " + join
                                    + " (select i as j, " + column + " from b33_other) u using (" + column + ")"),
                            "equal join conjunct", COMPLEX_KEY);
                }
            }
            assertContains(getFragmentPlan("select i, j from (select i, sd from b33_keys) t natural join "
                    + "(select sd, i as j from b33_other) u"), "equal join conjunct", COMPLEX_KEY);
        }
    }

    @Test
    public void everyJoinOfAFromClauseIsASparkJoin() throws Exception {
        // the inner join of a USING b USING had no dialect context, only the outermost relation of a FROM clause has one
        for (String version : VERSIONS) {
            version(version);
            String plan = getFragmentPlan("select t.i, j, k from (select i, vd from b33_keys) t "
                    + "join (select i as j, vd from b33_other) u using (vd) "
                    + "join (select i as k, vd from b33_other) w using (vd)");
            Assertions.assertEquals(2, count(plan, "equal join conjunct"), plan);
            Assertions.assertTrue(count(plan, FLOAT_KEY) >= 3, plan);
            String full = getFragmentPlan("select t.i, j, k, vd from (select i, vd from b33_keys) t "
                    + "full join (select i as j, vd from b33_other) u using (vd) "
                    + "full join (select i as k, vd from b33_other) w using (vd)");
            Assertions.assertEquals(2, count(full, "equal join conjunct"), full);
            Assertions.assertTrue(count(full, FLOAT_KEY) >= 4, full);
        }
    }

    @Test
    public void usingOfSubqueriesWithoutAliasStaysAHashJoin() throws Exception {
        // the two columns have the same (empty) qualifier there, which must not make the pair a comparison of one relation
        for (String version : VERSIONS) {
            version(version);
            assertContains(getFragmentPlan("select i, j from (select i, vd from b33_keys) "
                    + "join (select i as j, vd from b33_other) using (vd)"), "equal join conjunct", FLOAT_KEY);
            assertContains(getFragmentPlan("select i, j from (select i, ad from b33_keys) "
                    + "join (select i as j, ad from b33_other) using (ad)"), "equal join conjunct", COMPLEX_KEY);
        }
    }

    // ------------------------------------------------ P31-126 to P31-128 HAVING of a correlated EXISTS -------------

    private static String exists(String having) {
        return "exists (select 1 from t1 where v4 = v1 having " + having + ")";
    }

    @Test
    public void havingOfACorrelatedExistsIsEvaluatedForAnEmptyGroup() throws Exception {
        String[] kept = {
                "count(*) = 0", "count(*) >= 0", "count(v5) <> 1", "count(distinct v5) = 0", "sum(v5) is null",
                "max(v5) is null or count(*) > 5", "coalesce(sum(v5), 0) = 0", "not (count(*) > 0)", "! (count(*) > 0)",
                "case when count(v5) = 0 then true else false end", "1 < 2"};
        for (String having : kept) {
            version("4.2");
            String plan = getFragmentPlan("select v1 from t0 where " + exists(having));
            assertContains(plan, "OUTER JOIN", "coalesce(");
            assertNotContains(plan, "SEMI JOIN", "ANTI JOIN");
            // Spark 3.5.2 rewrites it into a semi join, which loses the group of an outer row without a match, as we do
            version("3.5");
            String legacy = getFragmentPlan("select v1 from t0 where " + exists(having));
            assertContains(legacy, "SEMI JOIN");
            assertNotContains(legacy, "OUTER JOIN");
        }
    }

    @Test
    public void everyFormOfNotIsRewritten() throws Exception {
        String having = "count(*) = 0";
        for (String condition : new String[] {
                "not " + exists(having),
                "not (" + exists(having) + ")",
                "! " + exists(having),
                "not (v1 = 7 or " + exists(having) + ")",
                "not (not (not " + exists(having) + "))"}) {
            version("4.2");
            String plan = getFragmentPlan("select v1 from t0 where " + condition);
            assertContains(plan, "NOT (coalesce(ifnull(");
            assertNotContains(plan, "SEMI JOIN", "ANTI JOIN");
            version("3.5");
            assertContains(getFragmentPlan("select v1 from t0 where " + condition), "ANTI JOIN");
        }
        version("4.2");
        String twice = getFragmentPlan("select v1 from t0 where not (not " + exists(having) + ")");
        assertContains(twice, "OUTER JOIN", "coalesce(ifnull(");
        assertNotContains(twice, "NOT (coalesce(", "SEMI JOIN", "ANTI JOIN");
    }

    @Test
    public void existsOutsideAWhereConjunctIsRewritten() throws Exception {
        version("4.2");
        String having = "count(*) = 0";
        for (String sql : new String[] {
                "select v1, " + exists(having) + " as e from t0",
                "select v1 from t0 where v1 = 5 or " + exists(having),
                "select v1, case when " + exists(having) + " then 'none' else 'some' end from t0",
                "select v1, sum(v2) from t0 group by v1 having " + exists(having),
                "select v1 from t0 where exists (with c as (select v4 from t1) select 1 from c where v4 = v1 "
                        + "having count(*) = 0)",
                "select v1 from t0 where exists (select count(*) as n from t1 where v4 = v1 having count(*) = 0 "
                        + "order by n limit 3)",
                "select v1 from t0 where exists (select 1 from t1 where v4 = v1 group by grouping sets (()) "
                        + "having count(*) = 0)",
                "select v1 from t0 where exists (select 1 from t1 join t1 s on t1.v5 = s.v5 where t1.v4 = v1 "
                        + "having count(*) = 0)"}) {
            assertContains(getFragmentPlan(sql), "OUTER JOIN", "coalesce(ifnull(");
        }
    }

    @Test
    public void anExistsThatNeedsARowKeepsItsSemiJoin() throws Exception {
        version("4.2");
        // false or NULL for an empty group: the semi join has the result of Spark, and its plan
        for (String having : new String[] {"count(*) > 0", "sum(v5) > 10", "max(v5) = 3 and count(*) = 0 and 1 > 2",
                "not (sum(v5) = 1)", "count(*) = 2", "1 > 2"}) {
            String sql = "select v1 from t0 where " + exists(having);
            assertNotContains(getFragmentPlan(sql), "OUTER JOIN");
            assertNotContains(getFragmentPlan("select v1 from t0 where not " + exists(having)), "OUTER JOIN");
        }
        assertContains(getFragmentPlan("select v1 from t0 where " + exists("sum(v5) > 10")), "SEMI JOIN");
        assertContains(getFragmentPlan("select v1 from t0 where not " + exists("sum(v5) > 10")), "ANTI JOIN");
        // collect_list has a value of its own for an empty group, which the outer join of a scalar subquery makes NULL
        assertContains(getFragmentPlan("select v1 from t0 where "
                + exists("coalesce(exists(collect_list(v5), x -> x = 5), true)")), "SEMI JOIN");
        // a group by key: no row, no group
        assertContains(getFragmentPlan("select v1 from t0 where exists (select 1 from t1 where v4 = v1 group by v5 "
                + "having count(*) = 0)"), "SEMI JOIN");
        // no aggregate: the plan of a plain EXISTS
        assertContains(getFragmentPlan("select v1 from t0 where exists (select 1 from t1 where v4 = v1)"), "SEMI JOIN");
        // not correlated: the aggregate itself has the row of an empty input
        String uncorrelated = getFragmentPlan(
                "select v1 from t0 where exists (select 1 from t1 where v4 = 9 having count(*) = 0)");
        assertContains(uncorrelated, "having:");
        assertNotContains(uncorrelated, "coalesce(", "OUTER JOIN");
    }

    @Test
    public void whatWasRejectedInACorrelatedExistsStaysRejected() {
        for (String version : VERSIONS) {
            version(version);
            Exception nonEquality = Assertions.assertThrows(Exception.class, () -> getFragmentPlan(
                    "select v1 from t0 where exists (select 1 from t1 where v4 > v1 having count(*) = 0)"));
            assertContains(nonEquality.getMessage(), "Not support Non-EQ correlated predicate");
            analyzeFail("select v1 from t0 where exists (select 1 from t1 where v4 = v1 having count(*) < v1)",
                    "must be an aggregate expression or appear in GROUP BY clause");
        }
    }

    // ------------------------------------------------ views and the default dialect --------------------------------

    @Test
    public void viewsKeepTheKeys() throws Exception {
        version("4.2");
        createSparkView("vb33f3_group", "select ad, count(*) as n from b33_keys group by ad");
        createSparkView("vb33f3_rollup", "select vd, count(*) as n from b33_keys group by rollup (vd)");
        createSparkView("vb33f3_union", "select ad from b33_keys union select ad from b33_other");
        createSparkView("vb33f3_window", "select i, count(*) over (partition by ad) as n from b33_keys");
        createSparkView("vb33f3_distinct", "select count(distinct ad) as n from b33_keys");
        createSparkView("vb33f3_in", "select i from b33_keys where ad in (select ad from b33_other)");
        createSparkView("vb33f3_using", "select t.i as i, u.i as j, vd from b33_keys t join b33_other u using (vd)");
        createSparkView("vb33f3_full", "select t.i as i, u.i as j, vd from b33_keys t full join b33_other u using (vd)");
        createSparkView("vb33f3_struct", "select t.i as i, u.i as j from b33_keys t join b33_other u using (sd)");
        createSparkView("vb33f3_exists",
                "select v1 from t0 where not exists (select 1 from t1 where v4 = v1 having count(*) = 0)");
        assertContains(nativePlan("select * from vb33f3_group"), COMPLEX_NORMALIZE);
        assertContains(nativePlan("select * from vb33f3_rollup"), "REPEAT_NODE", FLOAT_NORMALIZE);
        assertContains(nativePlan("select * from vb33f3_union"), COMPLEX_NORMALIZE);
        assertContains(nativePlan("select * from vb33f3_window"), COMPLEX_KEY);
        assertContains(nativePlan("select * from vb33f3_distinct"), COMPLEX_KEY);
        assertContains(nativePlan("select * from vb33f3_in"), "SEMI JOIN", COMPLEX_KEY);
        assertContains(nativePlan("select * from vb33f3_using"), "equal join conjunct", FLOAT_KEY);
        assertContains(nativePlan("select * from vb33f3_full"), "equal join conjunct", FLOAT_KEY);
        assertContains(nativePlan("select * from vb33f3_struct"), "equal join conjunct", COMPLEX_KEY);
        assertContains(nativePlan("select * from vb33f3_exists"), "NOT (coalesce(ifnull(");
    }

    @Test
    public void defaultDialectIsUnchanged() throws Exception {
        version("4.2");
        for (String sql : new String[] {
                "select ad, count(*) from b33_keys group by ad",
                "select vd, count(*) from b33_keys group by rollup (vd)",
                "select distinct sd from b33_keys",
                "select ad from b33_keys union select ad from b33_other",
                "select i, count(*) over (partition by ad) from b33_keys",
                "select count(distinct ad) from b33_keys",
                "select i from b33_keys where ad in (select ad from b33_other)",
                "select t.i, u.i, vd from b33_keys t join b33_other u using (vd)",
                "select t.i, u.i, vd from b33_keys t full join b33_other u using (vd)",
                "select t.i, u.i from b33_keys t join b33_other u using (ad)"}) {
            assertNotContains(nativePlan(sql), KEY_FUNCTIONS);
        }
        String exists = nativePlan(
                "select v1 from t0 where exists (select count(*) from t1 where v4 = v1 having count(*) = 0)");
        assertContains(exists, "SEMI JOIN");
        assertNotContains(exists, "coalesce(");
    }
}
