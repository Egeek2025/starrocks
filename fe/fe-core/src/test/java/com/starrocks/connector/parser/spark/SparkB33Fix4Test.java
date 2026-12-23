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

/**
 * Batch 33 (audit-b33-fix4.md): the IN and NOT IN subquery of the Spark dialect by its position (P31-132 to P31-140,
 * P31-142, P31-143).
 * Expected behaviour from RewritePredicateSubquery and BooleanSimplification of Spark 3.5.2 and 4.2.0 and from the
 * results of both versions (b33/fix4-spark-*.txt); the values are checked on the cluster by test_spark_b33_fix4.
 */
public class SparkB33Fix4Test extends SparkTestBase {
    private static final String[] VERSIONS = {"3.5", "4.2"};
    private static final String FLOAT_KEY = "spark_float_key(";
    private static final String FLOAT_NAAJ_KEY = "spark_float_naaj_key(";
    private static final String COMPLEX_KEY = "spark_complex_key(";
    private static final String LIST = "(select vd from b33n_other)";

    private String savedVersion;
    private String savedAnsi;
    private boolean savedDowngrade;

    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
        connectContext.getSessionVariable().setSqlDialect("StarRocks");
        try {
            for (String table : new String[] {"b33n_keys", "b33n_other"}) {
                starRocksAssert.withTable("create table " + table + " (i int, vd double, ad array<double>, "
                        + "s varchar(10)) duplicate key(i) distributed by hash(i) buckets 1 "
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
        connectContext.getSessionVariable().setEnableDialectDowngrade(false);
    }

    @AfterEach
    public void restore() {
        connectContext.getSessionVariable().setSqlDialect("spark");
        connectContext.getSessionVariable().setSparkVersion(savedVersion);
        connectContext.getSessionVariable().setSparkAnsiEnabledRaw(savedAnsi);
        connectContext.getSessionVariable().setEnableDialectDowngrade(savedDowngrade);
    }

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

    /** The plan of a statement of the default dialect: a Spark view is read back from its Spark text there. */
    private static String nativePlan(String sql) throws Exception {
        connectContext.getSessionVariable().setSqlDialect("StarRocks");
        try {
            return getFragmentPlan(sql);
        } finally {
            connectContext.getSessionVariable().setSqlDialect("spark");
        }
    }

    private static void createSparkView(String name, String query) throws Exception {
        CreateViewStmt createView = (CreateViewStmt) parseOne("CREATE VIEW " + name + " AS " + query);
        Analyzer.analyze(createView, connectContext);
        GlobalStateMgr.getCurrentState().getLocalMetastore().createView(createView);
    }

    /** The null aware anti join of Spark, which keeps -0.0 apart from 0.0. */
    @Test
    public void conjunctWithoutCorrelationIsTheNullAwareAntiJoin() throws Exception {
        for (String version : VERSIONS) {
            version(version);
            for (String condition : new String[] {"vd not in " + LIST, "not (vd in " + LIST + ")",
                    "i < 9 and vd not in " + LIST, "(vd not in " + LIST + ") = true", "(vd in " + LIST + ") = false",
                    "false <> (vd not in " + LIST + ")"}) {
                String plan = getFragmentPlan("select i from b33n_keys where " + condition);
                assertContains(plan, "NULL AWARE LEFT ANTI JOIN", FLOAT_NAAJ_KEY);
                assertNotContains(plan, FLOAT_KEY, "coalesce(");
            }
        }
    }

    /** Every other NOT IN compares with the = of Spark, 0.0 = -0.0. */
    @Test
    public void otherPositionsCompareWithTheEqualityOfSpark() throws Exception {
        for (String version : VERSIONS) {
            version(version);
            for (String sql : new String[] {
                    "select i, vd not in " + LIST + " from b33n_keys",
                    "select i from b33n_keys where i = 9 or vd not in " + LIST,
                    "select sum(if(vd not in " + LIST + ", 1, 0)) from b33n_keys",
                    "select i from b33n_keys t where vd not in (select vd from b33n_other u where u.i = t.i)",
                    "select i from b33n_keys where 0.0D not in " + LIST,
                    "select i from b33n_keys where vd not in (select i from b33n_other where s = b33n_keys.s)"}) {
                String plan = getFragmentPlan(sql);
                assertContains(plan, FLOAT_KEY);
                assertNotContains(plan, FLOAT_NAAJ_KEY);
            }
            assertContains(getFragmentPlan("select i, ad not in (select ad from b33n_other) from b33n_keys"), COMPLEX_KEY);
            assertContains(getFragmentPlan("select i from b33n_keys t where ad not in "
                    + "(select ad from b33n_other u where u.i = t.i)"), COMPLEX_KEY);
            assertNotContains(getFragmentPlan("select i from b33n_keys where ad not in (select ad from b33n_other)"),
                    COMPLEX_KEY);
        }
    }

    /** The existence join has no NULL: false, for a value of any type. */
    @Test
    public void nullIsFalseOutsideAConjunct() throws Exception {
        for (String version : VERSIONS) {
            version(version);
            for (String sql : new String[] {
                    "select s in (select s from b33n_other) from b33n_keys",
                    "select s not in (select s from b33n_other) from b33n_keys",
                    "select i from b33n_keys where (s not in (select s from b33n_other)) is null",
                    "select i from b33n_keys t where i = 9 or s not in (select s from b33n_other u where u.i = t.i)"}) {
                assertContains(getFragmentPlan(sql), "coalesce(");
            }
            for (String sql : new String[] {
                    "select i from b33n_keys where s in (select s from b33n_other)",
                    "select i from b33n_keys where s not in (select s from b33n_other)"}) {
                assertNotContains(getFragmentPlan(sql), "coalesce(");
            }
            // Spark folds the subquery of a NULL literal to NULL
            for (String sql : new String[] {
                    "select cast(null as string) in (select s from b33n_other)",
                    "select null not in (select s from b33n_other) from b33n_keys"}) {
                assertNotContains(getFragmentPlan(sql), "coalesce(");
            }
        }
    }

    /** An ON conjunct that stays in the join: 3.5 keeps NULL, 4.2 has the opposite of an existence join for NOT IN. */
    @Test
    public void onConditionThatStaysInTheJoin() throws Exception {
        String in = "t.s in (select s from b33n_other)";
        String notIn = "t.s not in (select s from b33n_other)";
        for (String version : VERSIONS) {
            version(version);
            for (String join : new String[] {"left join b33n_other u on ", "full join b33n_other u on ",
                    "left anti join b33n_other u on ", "join b33n_other u on t.i = u.i or ",
                    "right join b33n_other u on t.i = u.i or "}) {
                String from = "select t.i from b33n_keys t " + join;
                String inPlan = getFragmentPlan(from + in);
                String notInPlan = getFragmentPlan(from + notIn);
                if (version.equals("3.5")) {
                    assertNotContains(inPlan, "coalesce(");
                    assertNotContains(notInPlan, "coalesce(");
                } else {
                    assertContains(inPlan, "coalesce(", ", FALSE)");
                    assertContains(notInPlan, "coalesce(", ", TRUE)");
                }
                assertContains(getFragmentPlan(from.replace("t.i = u.i or ", "")
                        + (join.contains(" or ") ? "t.i = u.i or t.vd not in " : "t.vd not in ") + LIST), FLOAT_KEY);
            }
            // a filter of one input: as in WHERE
            for (String join : new String[] {"join", "right join"}) {
                String from = "select t.i from b33n_keys t " + join + " b33n_other u on t.i = u.i and ";
                assertContains(getFragmentPlan(from + "t.vd not in " + LIST), "NULL AWARE LEFT ANTI JOIN", FLOAT_NAAJ_KEY);
                assertContains(getFragmentPlan(from + "(t.i = 9 or " + notIn + ")"), "coalesce(", ", FALSE)");
            }
        }
    }

    /** A constant belongs to no input of the join: IN keeps NULL and NOT IN is true for it, in both versions. */
    @Test
    public void onConditionOfAConstant() throws Exception {
        for (String version : VERSIONS) {
            version(version);
            for (String join : new String[] {"left join", "right join", "full join", "left anti join"}) {
                String from = "select t.i from b33n_keys t " + join + " b33n_other u on ";
                for (String on : new String[] {"'a' in (select s from b33n_other)",
                        "('a' in (select s from b33n_other)) is null",
                        "t.i = u.i or 'a' in (select s from b33n_other)"}) {
                    assertNotContains(getFragmentPlan(from + on), "coalesce(");
                }
                for (String on : new String[] {"'a' not in (select s from b33n_other)",
                        "('a' in (select s from b33n_other)) = false",
                        "t.i = u.i or 'a' not in (select s from b33n_other)"}) {
                    assertContains(getFragmentPlan(from + on), "coalesce(", ", TRUE)");
                }
            }
            // the condition reads t only: the left join keeps its rows, the right join filters them
            String readsLeft = " join b33n_other u on t.i = 1 or 'a' in (select s from b33n_other)";
            assertNotContains(getFragmentPlan("select t.i from b33n_keys t left" + readsLeft), "coalesce(");
            assertContains(getFragmentPlan("select t.i from b33n_keys t right" + readsLeft), "coalesce(", ", FALSE)");
            // an inner join filters by it
            assertNotContains(getFragmentPlan("select t.i from b33n_keys t join b33n_other u on "
                    + "'a' not in (select s from b33n_other)"), "coalesce(");
        }
    }

    /** NOT and a comparison with a boolean literal reach the subquery before NULL becomes false. */
    @Test
    public void notIsMovedToTheSubquery() throws Exception {
        String in = "s in (select s from b33n_other)";
        String notIn = "s not in (select s from b33n_other)";
        for (String version : VERSIONS) {
            version(version);
            String inPlan = getFragmentPlan("select " + in + " from b33n_keys");
            String notInPlan = getFragmentPlan("select " + notIn + " from b33n_keys");
            Assertions.assertNotEquals(inPlan, notInPlan);
            for (String same : new String[] {"not (" + in + ")", "not (not (" + notIn + "))", "(" + in + ") = false",
                    "(" + in + ") <> true", "(" + notIn + ") = true", "false = (" + in + ")",
                    "not ((" + notIn + ") = false)"}) {
                Assertions.assertEquals(notInPlan, getFragmentPlan("select " + same + " from b33n_keys"), same);
            }
            for (String same : new String[] {"not (" + notIn + ")", "not (not (" + in + "))", "(" + notIn + ") = false",
                    "not ((" + in + ") = false)"}) {
                Assertions.assertEquals(inPlan, getFragmentPlan("select " + same + " from b33n_keys"), same);
            }
            Assertions.assertEquals(getFragmentPlan("select not (i = 9) and " + notIn + " from b33n_keys"),
                    getFragmentPlan("select not (i = 9 or " + in + ") from b33n_keys"));
            Assertions.assertEquals(getFragmentPlan("select not (i < 9) or " + notIn + " from b33n_keys"),
                    getFragmentPlan("select not (i < 9 and " + in + ") from b33n_keys"));
            // Spark does not move NOT into a CASE
            assertContains(getFragmentPlan("select not (case when i < 9 then " + in + " else false end) from b33n_keys"),
                    "NOT ");
        }
    }

    @Test
    public void viewsAndTheDefaultDialect() throws Exception {
        version("4.2");
        createSparkView("vb33f4_sel", "select i, vd not in " + LIST + " as b from b33n_keys");
        assertContains(nativePlan("select * from vb33f4_sel"), FLOAT_KEY, "coalesce(");
        for (String sql : new String[] {
                "select i, vd not in " + LIST + " from b33n_keys",
                "select i, not (vd in " + LIST + ") from b33n_keys",
                "select i from b33n_keys where (vd in " + LIST + ") = false"}) {
            assertNotContains(nativePlan(sql), FLOAT_KEY, FLOAT_NAAJ_KEY, "coalesce(");
        }
    }
}
