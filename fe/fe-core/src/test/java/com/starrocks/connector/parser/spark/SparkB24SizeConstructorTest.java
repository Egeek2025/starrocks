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

import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.ExprToSql;
import com.starrocks.sql.ast.expression.IntLiteral;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Locale;

/**
 * Phase 2 batch 24 (handbook/plans/active/2026-11-12-spark42-alignment/drafts-p2/batch24-size-constructor.md,
 * audit-b24.md): size() / cardinality() of an array(...) or map(...) constructor is its element count only when Spark's
 * ConstantFolding folds it, that is when every element is side effect free (hasNoSideEffect: a column, a literal, a
 * CAST in non ANSI mode, a constructor of such elements); otherwise the constructor is built, so a repeated key raises
 * DUPLICATED_MAP_KEY. The analysis decides it with the real types (SparkConstructorSize, from
 * SparkDialectHooks#beforeVisit). The expected folds are the measured Spark 3.5.2 / 4.2.0 results of the b24 probes
 * (the probe name is given); the values of a built constructor are checked by test/sql
 * test_spark_b24_size_constructor.
 * tall: ta varchar, tb smallint, tc int, td bigint, te float, tf double, th datetime, ti date, tj decimal(9, 3).
 */
public class SparkB24SizeConstructorTest extends SparkTestBase {
    private static final String[] VERSIONS = {"3.5", "4.2"};
    private static final String[] ANSI = {"false", "true"};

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

    private static void use(String version, String ansi) {
        connectContext.getSessionVariable().setSqlDialect("spark");
        connectContext.getSessionVariable().setSparkVersion(version);
        connectContext.getSessionVariable().setSparkAnsiEnabledRaw(ansi);
    }

    private static Expr output(String sql) {
        return ((SelectRelation) ((QueryStatement) analyzeSuccess(sql)).getQueryRelation()).getOutputExpression()
                .get(0);
    }

    private static void assertFolded(String sql, long count) {
        Expr expr = output(sql);
        Assertions.assertTrue(expr instanceof IntLiteral, sql + ": " + ExprToSql.toSql(expr));
        Assertions.assertEquals(count, ((IntLiteral) expr).getLongValue(), sql);
    }

    /**
     * The constructor is built: cardinality reads an array, a map is built by spark_map_from_arrays with the key
     * checks.
     */
    private static void assertBuilt(String sql) {
        Expr expr = output(sql);
        String text = ExprToSql.toSql(expr).toLowerCase(Locale.ROOT);
        Assertions.assertFalse(expr instanceof IntLiteral, sql + ": " + text);
        Assertions.assertTrue(text.contains("cardinality(") || text.contains("map_size(spark_map_from_arrays("),
                sql + ": " + text);
    }

    /**
     * W1: columns (also qualified), literals, a CAST of NULL, the functions Spark makes literals before it folds
     * (current_date(), coalesce of one argument) and constructors of them fold in both modes (b24_col, b24_lit,
     * b24_cast_null, b24_nested_arr_map, b24_struct, b24_null_key, b24_qualified, b24_coalesce, b24_current_date).
     */
    @Test
    public void testSideEffectFreeElementsFold() {
        for (String version : VERSIONS) {
            for (String ansi : ANSI) {
                use(version, ansi);
                assertFolded("select size(map(tf, 1, tf, 2)) from tall", 2);
                assertFolded("select cardinality(map(tf, 1, tf, 2)) from tall", 2);
                assertFolded("select size(map(1, 'a', 1, 'b'))", 2);
                assertFolded("select size(map(-1, 'a', -1, 'b'))", 2);
                assertFolded("select size(map(0.0D, 1, -0.0D, 2))", 2);
                assertFolded("select size(map(date'2020-01-01', 1, date'2020-01-01', 2))", 2);
                assertFolded("select size(map(cast(null as int), 1))", 1);
                assertFolded("select size(map(tf, 1, null, 2)) from tall", 2);
                assertFolded("select size(array(map(tf, 1, tf, 2))) from tall", 1);
                assertFolded("select size(array(map(1, 1, 1, 2)))", 1);
                assertFolded("select size(map(named_struct('a', tf), 1, named_struct('a', tf), 2)) from tall", 2);
                assertFolded("select size(map(struct(tf), 1, struct(tf), 2)) from tall", 2);
                assertFolded("select size(array(tc, tc, tc)) from tall", 3);
                assertFolded("select size(array())", 0);
                assertFolded("select size(map(tall.tf, 1, tall.tf, 2)) from tall", 2);
                assertFolded("select size(map(coalesce(tf), 1, coalesce(tf, null), 2)) from tall", 2);
                assertFolded("select size(map(current_date(), 1, current_date(), 2))", 2);
            }
        }
    }

    /**
     * W1: an element that computes from a column (+, unary minus, a function) is not side effect free in either mode,
     * so the constructor is built (b24_add, b24_card_add, b24_neg_col, b24_abs, b24_nested_arr_map_add; b24_lit_add: a
     * size of constants is evaluated as a whole, which raises at the key 2).
     */
    @Test
    public void testComputedElementsBuildTheConstructor() {
        for (String version : VERSIONS) {
            for (String ansi : ANSI) {
                use(version, ansi);
                assertBuilt("select size(map(tf + 0, 1, tf + 0, 2)) from tall");
                assertBuilt("select cardinality(map(tf + 0, 1, tf + 0, 2)) from tall");
                assertBuilt("select size(map(-tf, 1, -tf, 2)) from tall");
                assertBuilt("select size(map(abs(tc), 1, abs(tc), 2)) from tall");
                assertBuilt("select size(array(map(tf + 0, 1, tf + 0, 2))) from tall");
                assertBuilt("select size(array(tf + 0, tf)) from tall");
                assertBuilt("select size(map(1 + 1, 'a', 2, 'b'))");
                assertBuilt("select size(array(rand()))");
                assertBuilt("select size(map(case when tc > 0 then 1 end, 1, 2, 2)) from tall");
            }
        }
    }

    /**
     * W2: a CAST is side effect free in non ANSI mode only (b24_explicit_cast, b24_try_cast, b24_arr_cast_str); in
     * ANSI mode the constructor is built, unless SimplifyCasts drops a CAST to the type the column has
     * (b24_simplify_cast).
     */
    @Test
    public void testCastsFoldOutsideAnsiOnly() {
        for (String version : VERSIONS) {
            use(version, "false");
            assertFolded("select size(map(cast(tc as double), 1, tf, 2)) from tall", 2);
            assertFolded("select size(map(try_cast(tc as double), 1, tf, 2)) from tall", 2);
            assertFolded("select size(array(cast(ta as int))) from tall", 1);
            assertFolded("select size(array(cast('a' as int)))", 1);
            use(version, "true");
            assertBuilt("select size(map(cast(tc as double), 1, tf, 2)) from tall");
            assertBuilt("select size(map(try_cast(tc as double), 1, tf, 2)) from tall");
            assertBuilt("select size(array(cast(ta as int))) from tall");
            assertFolded("select size(map(cast(tf as double), 1, tf, 2)) from tall", 2);
        }
    }

    /**
     * W3: in ANSI mode Spark's type coercion adds a CAST to an element of another type, which is not side effect
     * free: INT and BIGINT columns, an INT column next to a DOUBLE constant, FLOAT and DOUBLE columns, a SMALLINT
     * column next to an INT literal, constants of two types (b24_implicit_*, b24_smallint_lit, b24_lit_int_bigint,
     * b24_lit_dec). An INT column next to an INT literal gets none (b24_col_lit), nor a DOUBLE column next to -0.0D
     * (b24_col_negzero_lit). Outside ANSI all of them fold.
     */
    @Test
    public void testAnsiImplicitCasts() {
        String[] built = {"select size(map(tc, 1, td, 2)) from tall", "select size(map(tc, 1, 0.0D, 2)) from tall",
                "select size(map(te, 1, tf, 2)) from tall", "select size(map(tb, 'a', 0, 'b')) from tall",
                "select size(map(1, 'a', 1L, 'b'))", "select size(map(1.0, 'a', 1.00, 'b'))"};
        for (String version : VERSIONS) {
            use(version, "true");
            for (String sql : built) {
                assertBuilt(sql);
            }
            assertFolded("select size(map(tc, 'a', 0, 'b')) from tall", 2);
            assertFolded("select size(map(tf, 1, -0.0D, 2)) from tall", 2);
            assertFolded("select size(map(tf, 'a', tf, 'bb')) from tall", 2);
            use(version, "false");
            for (String sql : built) {
                assertFolded(sql, 2);
            }
        }
    }

    /**
     * W4: when the size reads a column, the constant parts are evaluated first and the rule is tried again: the CAST
     * of a constant and constant arithmetic fold (b24_values_mixed, b24_arith_const, b24_cast_dec_lit), an ANSI
     * overflow raises in Spark and the constructor is built (b24_overflow), and so is a map of constants, which may
     * raise as well (b24_const_map).
     */
    @Test
    public void testConstantPartsNextToAColumn() {
        for (String version : VERSIONS) {
            for (String ansi : ANSI) {
                use(version, ansi);
                assertFolded("select size(map(tf, 1, tf, 2.0)) from tall", 2);
                assertFolded("select size(map(tf, 1, tf, 1 + 1)) from tall", 2);
                assertBuilt("select size(map(tf, map(1 + 0, 1, 1, 2))) from tall");
            }
            use(version, "true");
            assertBuilt("select size(map(tf, 1, tf, 2147483647 + 1)) from tall");
            assertFolded("select size(map(tf, 1, tf, cast(1 as decimal(5, 1)))) from tall", 2);
            use(version, "false");
            assertFolded("select size(map(tf, 1, tf, 2147483647 + 1)) from tall", 2);
        }
    }

    /**
     * W9: a map key that is itself a constructor (struct, array, map) does not analyze in StarRocks, so such a size is
     * decided at parse time on the written elements: columns, literals and non ANSI casts fold (b24_struct,
     * b24_nested_arr_key); in ANSI mode the elements must certainly share one type, otherwise the map is built and the
     * analysis rejects the key type, where Spark folds or raises DUPLICATED_MAP_KEY (b24_nested_arr_key_mixed,
     * b24_struct_col_lit; a known difference, audit-b24.md 13.5).
     */
    @Test
    public void testConstructorKeysAreDecidedAtParseTime() {
        for (String version : VERSIONS) {
            for (String ansi : ANSI) {
                use(version, ansi);
                assertFolded("select size(map(array(tf), 1, array(tf), 2)) from tall", 2);
                assertFolded("select size(array(map(struct(tc), 1))) from tall", 1);
            }
            use(version, "false");
            assertFolded("select size(map(array(tc), 1, array(td), 2)) from tall", 2);
            assertFolded("select size(map(named_struct('a', tc), 1, named_struct('a', 0), 2)) from tall", 2);
            use(version, "true");
            analyzeFail("select size(map(array(tc), 1, array(td), 2)) from tall", "Map key doesn't support type");
            analyzeFail("select size(map(named_struct('a', tf + 0), 1, named_struct('a', tf + 0), 2)) from tall",
                    "Map key doesn't support type");
        }
    }

    /**
     * W10: the size of an array(...) constructor that Spark builds runs cardinality, so the optimizer's fold of
     * array_length over an array constructor (FoldConstantsRule#constArrayLength) does not drop the elements, and an
     * ANSI error of an element still raises (b24_arr_div, b24_arr_cast_str, b24_array_size_div). array_size(...) of a
     * constructor is size(...). A size Spark folds stays the constant.
     */
    @Test
    public void testBuiltArraysAreEvaluated() throws Exception {
        for (String version : VERSIONS) {
            use(version, "true");
            for (String sql : new String[] {"select size(array(tc / 0)) from tall",
                    "select size(array(cast(ta as int))) from tall", "select cardinality(array(tc / 0)) from tall",
                    "select array_size(array(tc / 0)) from tall"}) {
                String plan = getFragmentPlan(sql);
                Assertions.assertTrue(plan.contains("cardinality("), sql + "\n" + plan);
                Assertions.assertFalse(plan.contains("array_length("), sql + "\n" + plan);
            }
            use(version, "false");
            for (String sql : new String[] {"select size(array(cast(ta as int))) from tall",
                    "select size(array(tc, tc)) from tall", "select array_size(array(tc, tc)) from tall"}) {
                String plan = getFragmentPlan(sql);
                Assertions.assertFalse(plan.contains("cardinality(") || plan.contains("array_length("),
                        sql + "\n" + plan);
            }
        }
    }
}
