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

import com.starrocks.sql.analyzer.AstToStringBuilder;
import com.starrocks.sql.ast.InsertStmt;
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
 * Batch 31 fix11 (audit-b31-fix11.md): listagg(DISTINCT CAST(key AS STRING)) WITHIN GROUP (ORDER BY key) (P31-84),
 * the input type of listagg (P31-85), WITH in front of an INSERT (P31-86) and an empty set of trim characters
 * (P31-87). Expected behaviour from local runs of Spark 3.5.2 and 4.2.0; the runtime forms were run on the cluster in
 * their StarRocks shape (audit-b31-fix11.md).
 */
public class SparkB31Fix11Test extends SparkTestBase {
    private String savedVersion;
    private String savedAnsi;
    private boolean savedDowngrade;

    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
    }

    @BeforeEach
    public void save() {
        savedVersion = connectContext.getSessionVariable().getSparkVersion();
        savedAnsi = connectContext.getSessionVariable().getSparkAnsiEnabledRaw();
        savedDowngrade = connectContext.getSessionVariable().isEnableDialectDowngrade();
        // an invalid literal is a parse error, which the downgrade would hand to the StarRocks parser
        connectContext.getSessionVariable().setEnableDialectDowngrade(false);
    }

    @AfterEach
    public void restore() {
        connectContext.getSessionVariable().setSparkVersion(savedVersion);
        connectContext.getSessionVariable().setSparkAnsiEnabledRaw(savedAnsi);
        connectContext.getSessionVariable().setEnableDialectDowngrade(savedDowngrade);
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

    private static String output(String sql, int index) {
        return ExprToSql.toSql(outputs(sql).get(index));
    }

    private static String output(String sql) {
        return output(sql, 0);
    }

    private static void assertContains(String text, String part) {
        Assertions.assertTrue(text.contains(part), text);
    }

    @Test
    public void listaggDistinctOfAStringCast() {
        version("4.2");
        assertContains(output("select listagg(distinct cast(tc as string), ',') within group (order by tc) from tall"),
                "group_concat");
        analyzeSuccess("select listagg(distinct CAST( tc AS STRING )) within group (order by tc desc) from tall");
        analyzeFail("select listagg(distinct cast(tc as int)) within group (order by tc) from tall",
                "MISMATCH_WITH_DISTINCT_INPUT");
        analyzeFail("select listagg(distinct cast(tf as string)) within group (order by tf) from tall",
                "MISMATCH_WITH_DISTINCT_INPUT_UNSAFE_CAST] Invalid function `listagg` with WITHIN GROUP. The function "
                        + "`listagg` with DISTINCT and WITHIN GROUP (ORDER BY) is not supported for \"DOUBLE\" input.");
        analyzeFail("select listagg(distinct te) within group (order by te) from tall", "\"FLOAT\" input");
        analyzeSuccess("select listagg(distinct tc) within group (order by tc) from tall");
    }

    @Test
    public void listaggOfAnArray() {
        version("4.2");
        analyzeFail("select listagg(c2) from test_array", "[DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] Cannot resolve "
                + "\"listagg(c2, NULL)\" due to data type mismatch: The first parameter requires the (\"STRING\" or "
                + "\"BINARY\") type, however \"c2\" has the type \"ARRAY<INT>\".");
        analyzeFail("select string_agg(c1, '|') from test_map", "\"string_agg(c1, |)\"");
        analyzeFail("select string_agg(c1, '|') from test_map", "\"MAP<INT, INT>\"");
        analyzeSuccess("select listagg(ta), listagg(tk), listagg(tc, ',') from tall");
    }

    @Test
    public void withInFrontOfAnInsert() {
        InsertStmt insert = (InsertStmt) analyzeSuccess("with tall as (select 'a' as ta) insert into tall (ta) "
                + "select ta from tall");
        Assertions.assertEquals("tall", insert.getTargetTable().getName());
        assertContains(AstToStringBuilder.toString(insert.getQueryStatement()), "WITH");
        analyzeSuccess("with c(v) as (select 1) insert into t0 (v1) select v from c");
        analyzeFail("with c as (select 1) insert into t0 (v1) with d as (select 2) select * from d",
                "WITH clause in front of a DML statement");
    }

    @Test
    public void emptyTrimCharacters() {
        Assertions.assertEquals("'xx'", output("select btrim('xx', '')"));
        Assertions.assertEquals("'xx'", output("select ltrim('', 'xx')"));
        assertContains(output("select rtrim('', ta) from tall"), "ta");
        Assertions.assertFalse(output("select trim('', ta) from tall").contains("trim"));
        Assertions.assertFalse(output("select btrim(tk, binary('')) from tall").contains("trim"));
        assertContains(output("select btrim(ta, ' ') from tall"), "trim");
    }
}
