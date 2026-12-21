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
 * Batch 31 fix9 (audit-b31-fix9.md): map_contains_key of a DECIMAL key (P31-70), get/element_at of a NULL (P31-71),
 * a rewritten lambda body (kept by the analyzer since P31-89, which replaced P31-72), listagg/string_agg [WITHIN
 * GROUP] (P31-73), map_filter of a body that is not a lambda (P31-74) and a NULL position of an ARRAY (P31-75).
 * Expected behaviour from local runs of Spark 3.5.2 / 4.2.0; the runtime forms were run on the cluster in their
 * StarRocks shape (audit-b31-fix9.md).
 */
public class SparkB31Fix9Test extends SparkTestBase {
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

    @Test
    public void mapContainsKeyOfADecimalKey() {
        for (boolean on : new boolean[] {false, true}) {
            ansi(on);
            analyzeSuccess("select map_contains_key(map(1, 'a', 2, 'b'), 5.0), map_contains_key(map(1.0, 'a'), 5)");
            analyzeFail("select map_contains_key(map('1', 'a'), 1)", "MAP_FUNCTION_DIFF_TYPES");
        }
    }

    @Test
    public void getOfANullIsATypeError() {
        version("4.2");
        analyzeFail("select get(null, 0)", "UNEXPECTED_INPUT_TYPE");
        analyzeFail("select element_at(null, 1)", "UNEXPECTED_INPUT_TYPE");
        Assertions.assertEquals("NULL", output("select col[0] from (select null as col) t"));
        version("3.5");
        analyzeFail("select element_at(null, 1)", "UNEXPECTED_INPUT_TYPE");
    }

    @Test
    public void lambdaBodyRewriteIsKept() {
        // the integral + of Spark is spark_add, which replaces the root of the body (cluster: ARRAY<INVALID_TYPE>);
        // ExpressionAnalyzer.Visitor#visitLambdaFunctionExpr keeps the replaced root (P31-89, red when it is off)
        String transform = output("select transform(array(32, 97), y -> y + 1)");
        assertContains(transform, "spark_add");
        String type = outputs("select transform(array(32, 97), y -> y + 1)").get(0).getType().toSql();
        Assertions.assertFalse(type.toUpperCase(java.util.Locale.ROOT).contains("INVALID"), type);
    }

    @Test
    public void listaggIsGroupConcat() {
        version("4.2");
        assertContains(output("select listagg(ta) within group (order by ta desc) from tall"), "group_concat");
        assertContains(output("select string_agg(tc, ',') from tall"), "group_concat");
        analyzeSuccess("select listagg(distinct ta, ',') within group (order by ta) from tall");
        analyzeFail("select listagg(distinct ta) within group (order by tc) from tall", "MISMATCH_WITH_DISTINCT_INPUT");
        analyzeFail("select listagg(ta, ta) from tall", "NON_FOLDABLE_INPUT");
        analyzeFail("select sum(tc) within group (order by tc) from tall", "FUNCTION_WITH_UNSUPPORTED_SYNTAX");
        analyzeFail("select mode() within group (order by tc) from tall", "mode() WITHIN GROUP");
        analyzeFail("select listagg(ta) over (partition by tb) from tall", "listagg with OVER");
        // percentile_cont keeps its own WITHIN GROUP form
        analyzeSuccess("select percentile_cont(0.5) within group (order by tc) from tall");
        version("3.5");
        analyzeFail("select listagg(ta) within group (order by ta) from tall", "PARSE_SYNTAX_ERROR");
    }

    @Test
    public void mapFilterOfABoolean() {
        assertContains(output("select map_filter(map('a', 1, 'b', 2), true)"), "array_repeat");
        analyzeFail("select map_filter(map('a', 1, 'b', 2), array(true))", "UNEXPECTED_INPUT_TYPE");
        analyzeSuccess("select map_filter(map('a', 1, 'b', 2), (k, v) -> v > 1)");
    }

    @Test
    public void nullPositionOfAnArray() {
        for (String version : new String[] {"3.5", "4.2"}) {
            version(version);
            analyzeSuccess("select elt(null, '123', '456'), get(array(1, 2, 3), null), array(1, 2)[null]");
            analyzeFail("select element_at(array(1, 2), null)", "UNEXPECTED_INPUT_TYPE");
        }
    }
}
