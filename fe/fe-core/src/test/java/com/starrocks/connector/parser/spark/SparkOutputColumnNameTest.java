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

import com.starrocks.sql.ast.ColumnDef;
import com.starrocks.sql.ast.CreateTableAsSelectStmt;
import com.starrocks.sql.ast.StatementBase;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

/**
 * The result-set column name of an unaliased select item must be the name Spark 3.5 shows for it. Every expected
 * value below was measured against Spark 3.5.2 with the same expression.
 */
public class SparkOutputColumnNameTest extends SparkTestBase {

    private static List<String> columnNames(String sql) throws Exception {
        return getPlanAndFragment(sql).second.getColNames();
    }

    private static void assertColumnNames(String sql, String... expected) throws Exception {
        Assertions.assertEquals(Arrays.asList(expected), columnNames(sql), sql);
    }

    @Test
    public void testArithmeticColumnNames() throws Exception {
        assertColumnNames("SELECT tc + 1 FROM tall", "(tc + 1)");
        assertColumnNames("SELECT tc + 1 + 2 FROM tall", "((tc + 1) + 2)");
        assertColumnNames("SELECT (tc + 1) * 2 FROM tall", "((tc + 1) * 2)");
        assertColumnNames("SELECT tc * 2 + 1 FROM tall", "((tc * 2) + 1)");
        assertColumnNames("SELECT tc - 1 - 2 FROM tall", "((tc - 1) - 2)");
        assertColumnNames("SELECT tc % 2 FROM tall", "(tc % 2)");
        assertColumnNames("SELECT tc DIV 2 FROM tall", "(tc div 2)");
        assertColumnNames("SELECT tc & 1 FROM tall", "(tc & 1)");
        assertColumnNames("SELECT tc | 1 FROM tall", "(tc | 1)");
        assertColumnNames("SELECT tc ^ 1 FROM tall", "(tc ^ 1)");
        assertColumnNames("SELECT tf / 2 FROM tall", "(tf / 2)");
        assertColumnNames("SELECT ~tc FROM tall", "~tc");
        assertColumnNames("SELECT ~(tc + 1) FROM tall", "~(tc + 1)");
        assertColumnNames("SELECT -tc FROM tall", "(- tc)");
        assertColumnNames("SELECT +tc FROM tall", "(+ tc)");
        assertColumnNames("SELECT -tc + 1 FROM tall", "((- tc) + 1)");
        assertColumnNames("SELECT -1 + tc FROM tall", "(-1 + tc)");
        assertColumnNames("SELECT - -1 FROM tall", "(- -1)");
        assertColumnNames("SELECT -(1 + 2)", "(- (1 + 2))");
        assertColumnNames("SELECT -1 + -2", "(-1 + -2)");
        assertColumnNames("SELECT 1 - -1", "(1 - -1)");
        assertColumnNames("SELECT 1 + 2", "(1 + 2)");
        assertColumnNames("SELECT 1 + 2 * 3", "(1 + (2 * 3))");
        assertColumnNames("SELECT (1 + 2) * 3", "((1 + 2) * 3)");
        assertColumnNames("SELECT -(-1)", "(- -1)");
        assertColumnNames("SELECT abs(-1) FROM tall", "abs(-1)");
        assertColumnNames("SELECT tc + 1.5 FROM tall", "(tc + 1.5)");
        assertColumnNames("SELECT tb + tc FROM tall", "(tb + tc)");
        assertColumnNames("SELECT tf + 1 FROM tall", "(tf + 1)");
    }

    @Test
    public void testPredicateColumnNames() throws Exception {
        assertColumnNames("SELECT tc = 1 AND ta = 'x' FROM tall", "((tc = 1) AND (ta = x))");
        assertColumnNames("SELECT tc > 0 AND ta = 'x' AND tf > 0 FROM tall",
                "(((tc > 0) AND (ta = x)) AND (tf > 0))");
        assertColumnNames("SELECT tc > 0 OR tc < 0 FROM tall", "((tc > 0) OR (tc < 0))");
        assertColumnNames("SELECT tc > 0 OR tc < 0 OR tc = 1 FROM tall",
                "(((tc > 0) OR (tc < 0)) OR (tc = 1))");
        assertColumnNames("SELECT true AND false FROM tall", "(true AND false)");
        assertColumnNames("SELECT true OR false", "(true OR false)");
        assertColumnNames("SELECT NOT true", "(NOT true)");
        assertColumnNames("SELECT NOT (true AND false)", "(NOT (true AND false))");
        assertColumnNames("SELECT NOT (tc > 0) FROM tall", "(NOT (tc > 0))");
        assertColumnNames("SELECT NOT tc IS NULL FROM tall", "(NOT (tc IS NULL))");
        assertColumnNames("SELECT tc != 1 FROM tall", "(NOT (tc = 1))");
        assertColumnNames("SELECT tc <> 1 FROM tall", "(NOT (tc = 1))");
        assertColumnNames("SELECT tc == 1 FROM tall", "(tc = 1)");
        assertColumnNames("SELECT tc <=> 1 FROM tall", "(tc <=> 1)");
        assertColumnNames("SELECT tc IS TRUE FROM tall", "(tc <=> true)");
        assertColumnNames("SELECT tc IS NOT TRUE FROM tall", "(NOT (tc <=> true))");
        assertColumnNames("SELECT tc IS DISTINCT FROM 1 FROM tall", "(NOT (tc <=> 1))");
        assertColumnNames("SELECT tc IS NOT DISTINCT FROM 1 FROM tall", "(tc <=> 1)");
        assertColumnNames("SELECT tc IS NOT NULL FROM tall", "(tc IS NOT NULL)");
        assertColumnNames("SELECT NULL IS NULL FROM tall", "(NULL IS NULL)");
        assertColumnNames("SELECT tc IN (1, 2, 3) FROM tall", "(tc IN (1, 2, 3))");
        assertColumnNames("SELECT tc NOT IN (1, 2) FROM tall", "(NOT (tc IN (1, 2)))");
        assertColumnNames("SELECT tc BETWEEN 1 AND 2 FROM tall", "((tc >= 1) AND (tc <= 2))");
        assertColumnNames("SELECT tc NOT BETWEEN 1 AND 2 FROM tall", "(NOT ((tc >= 1) AND (tc <= 2)))");
        assertColumnNames("SELECT ta LIKE 'x%' FROM tall", "ta LIKE x%");
        assertColumnNames("SELECT ta NOT LIKE 'x%' FROM tall", "(NOT ta LIKE x%)");
        assertColumnNames("SELECT ta LIKE ta FROM tall", "ta LIKE ta");
        assertColumnNames("SELECT ta ILIKE 'x%' FROM tall", "ilike(ta, x%)");
        assertColumnNames("SELECT ta RLIKE 'x' FROM tall", "RLIKE(ta, x)");
        assertColumnNames("SELECT ta NOT RLIKE 'x' FROM tall", "(NOT RLIKE(ta, x))");
        assertColumnNames("SELECT tc = '1' FROM tall", "(tc = 1)");
        assertColumnNames("SELECT ta = 1 FROM tall", "(ta = 1)");
    }

    @Test
    public void testCaseColumnNames() throws Exception {
        assertColumnNames("SELECT CASE WHEN tc > 0 THEN 1 ELSE 0 END FROM tall",
                "CASE WHEN (tc > 0) THEN 1 ELSE 0 END");
        assertColumnNames("SELECT CASE WHEN tc > 0 THEN 1 END FROM tall",
                "CASE WHEN (tc > 0) THEN 1 END");
        assertColumnNames("SELECT CASE tc WHEN 1 THEN 'a' ELSE 'b' END FROM tall",
                "CASE WHEN (tc = 1) THEN a ELSE b END");
        assertColumnNames("SELECT CASE WHEN tc > 0 THEN 1 WHEN tc < 0 THEN 2 ELSE 3 END FROM tall",
                "CASE WHEN (tc > 0) THEN 1 WHEN (tc < 0) THEN 2 ELSE 3 END");
    }

    @Test
    public void testCastColumnNames() throws Exception {
        // a top level cast of a column is named after the column
        assertColumnNames("SELECT CAST(tc AS STRING) FROM tall", "tc");
        assertColumnNames("SELECT cast(tf as int) FROM tall", "tf");
        assertColumnNames("SELECT TRY_CAST(ta AS INT) FROM tall", "ta");
        assertColumnNames("SELECT try_cast(tc as string) FROM tall", "tc");
        assertColumnNames("SELECT cast(tc as decimal(9, 2)) FROM tall", "tc");
        assertColumnNames("SELECT cast((tc) as string) FROM tall", "tc");
        assertColumnNames("SELECT (cast(tc as string)) FROM tall", "tc");
        assertColumnNames("SELECT cast(tc as varchar(10)) FROM tall", "tc");
        // a nested cast keeps its own form
        assertColumnNames("SELECT cast(tc + 1 as string) FROM tall", "CAST((tc + 1) AS STRING)");
        assertColumnNames("SELECT cast(tc as bigint) + 1 FROM tall", "(CAST(tc AS BIGINT) + 1)");
        assertColumnNames("SELECT CAST(tc AS STRING) + 1 FROM tall", "(CAST(tc AS STRING) + 1)");
        assertColumnNames("SELECT upper(CAST(tc AS STRING)) FROM tall", "upper(CAST(tc AS STRING))");
        assertColumnNames("SELECT CAST(tc AS STRING) || 'x' FROM tall", "concat(CAST(tc AS STRING), x)");
        assertColumnNames("SELECT TRY_CAST(ta AS INT) || 'x' FROM tall", "concat(TRY_CAST(ta AS INT), x)");
        assertColumnNames("SELECT cast(tc as decimal(9, 2)) + 1 FROM tall", "(CAST(tc AS DECIMAL(9,2)) + 1)");
        assertColumnNames("SELECT cast(tc as varchar(10)) + 1 FROM tall", "(CAST(tc AS STRING) + 1)");
        assertColumnNames("SELECT cast(1 as int) FROM tall", "CAST(1 AS INT)");
        assertColumnNames("SELECT cast('1' as int) FROM tall", "CAST(1 AS INT)");
    }

    @Test
    public void testLiteralColumnNames() throws Exception {
        assertColumnNames("SELECT 1 FROM tall", "1");
        assertColumnNames("SELECT 2147483648 FROM tall", "2147483648");
        assertColumnNames("SELECT 1.50 FROM tall", "1.50");
        assertColumnNames("SELECT 1.0 FROM tall", "1.0");
        assertColumnNames("SELECT 1e3 FROM tall", "1000.0");
        assertColumnNames("SELECT 1S FROM tall", "1");
        assertColumnNames("SELECT 1L FROM tall", "1");
        assertColumnNames("SELECT -1 FROM tall", "-1");
        assertColumnNames("SELECT -1.5 FROM tall", "-1.5");
        assertColumnNames("SELECT 'x' FROM tall", "x");
        assertColumnNames("SELECT true FROM tall", "true");
        assertColumnNames("SELECT null FROM tall", "NULL");
        assertColumnNames("SELECT DATE '2024-01-01' FROM tall", "DATE '2024-01-01'");
        assertColumnNames("SELECT TIMESTAMP '2024-01-01 00:00:00' FROM tall",
                "TIMESTAMP '2024-01-01 00:00:00'");
        assertColumnNames("SELECT X'01' FROM tall", "X'01'");
    }

    @Test
    public void testFunctionColumnNames() throws Exception {
        assertColumnNames("SELECT count(*) FROM tall", "count(1)");
        assertColumnNames("SELECT count(1) FROM tall", "count(1)");
        assertColumnNames("SELECT count(DISTINCT tc) FROM tall", "count(DISTINCT tc)");
        assertColumnNames("SELECT sum(DISTINCT tc) FROM tall", "sum(DISTINCT tc)");
        assertColumnNames("SELECT avg(tc) FROM tall", "avg(tc)");
        assertColumnNames("SELECT min(tc) FROM tall", "min(tc)");
        assertColumnNames("SELECT max(tc) FROM tall", "max(tc)");
        assertColumnNames("SELECT stddev(tc) FROM tall", "stddev(tc)");
        assertColumnNames("SELECT approx_count_distinct(tc) FROM tall", "approx_count_distinct(tc)");
        assertColumnNames("SELECT sum(tc) FILTER (WHERE tc > 0) FROM tall", "sum(tc) FILTER (WHERE (tc > 0))");
        assertColumnNames("SELECT count(*) FILTER (WHERE ta = 'x') FROM tall",
                "count(1) FILTER (WHERE (ta = x))");
        assertColumnNames("SELECT sum(tc) + 1 FROM tall", "(sum(tc) + 1)");
        assertColumnNames("SELECT tc + sum(td) FROM tall GROUP BY tc", "(tc + sum(td))");
        assertColumnNames("SELECT if(tc > 0, 1, 0) FROM tall", "(IF((tc > 0), 1, 0))");
        assertColumnNames("SELECT if(true, 1, 2)", "(IF(true, 1, 2))");
        assertColumnNames("SELECT ta || 'y' FROM tall", "concat(ta, y)");
        assertColumnNames("SELECT array(1, 2) FROM tall", "array(1, 2)");
        assertColumnNames("SELECT array(tc, 1) FROM tall", "array(tc, 1)");
        assertColumnNames("SELECT size(array(1, 2)) FROM tall", "size(array(1, 2))");
        assertColumnNames("SELECT array_contains(array(1, 2), 1) FROM tall", "array_contains(array(1, 2), 1)");
        assertColumnNames("SELECT map('a', 1) FROM tall", "map(a, 1)");
        assertColumnNames("SELECT element_at(map('a', 1), 'a') FROM tall", "element_at(map(a, 1), a)");
        assertColumnNames("SELECT struct(tc, ta) FROM tall", "struct(tc, ta)");
        assertColumnNames("SELECT struct(tc as x, ta as y) FROM tall", "struct(tc AS x, ta AS y)");
        assertColumnNames("SELECT named_struct('a', tc, 'b', ta) FROM tall", "named_struct(a, tc, b, ta)");
        assertColumnNames("SELECT to_date('2024-01-01') FROM tall", "to_date(2024-01-01)");
        assertColumnNames("SELECT date_format(th, 'yyyy') FROM tall", "date_format(th, yyyy)");
        assertColumnNames("SELECT year(th) FROM tall", "year(th)");
        assertColumnNames("SELECT round(tc) FROM tall", "round(tc, 0)");
        assertColumnNames("SELECT round(tc, 1) FROM tall", "round(tc, 1)");
        assertColumnNames("SELECT ceiling(tf) FROM tall", "ceiling(tf)");
        assertColumnNames("SELECT ceil(tc) FROM tall", "CEIL(tc)");
        assertColumnNames("SELECT floor(tc) FROM tall", "FLOOR(tc)");
        // batch 9 (b9/raw-t/hdr.txt): the two argument form is RoundCeil/RoundFloor, named in lower case
        assertColumnNames("SELECT ceil(tc, 1) FROM tall", "ceil(tc, 1)");
        assertColumnNames("SELECT floor(tc, -1) FROM tall", "floor(tc, -1)");
        assertColumnNames("SELECT pow(tf, 2) FROM tall", "pow(tf, 2)");
        assertColumnNames("SELECT power(tf, 2) FROM tall", "POWER(tf, 2)");
        assertColumnNames("SELECT sqrt(tf) FROM tall", "SQRT(tf)");
        assertColumnNames("SELECT sin(tf) FROM tall", "SIN(tf)");
        assertColumnNames("SELECT cos(tf) FROM tall", "COS(tf)");
        assertColumnNames("SELECT tan(tf) FROM tall", "TAN(tf)");
        assertColumnNames("SELECT abs(tc) FROM tall", "abs(tc)");
        assertColumnNames("SELECT ln(tf) FROM tall", "ln(tf)");
        assertColumnNames("SELECT log(tf) FROM tall", "LOG(E(), tf)");
        assertColumnNames("SELECT log(2, tf) FROM tall", "LOG(2, tf)");
        assertColumnNames("SELECT log2(tf) FROM tall", "LOG2(tf)");
        assertColumnNames("SELECT log10(tf) FROM tall", "LOG10(tf)");
        assertColumnNames("SELECT radians(tf) FROM tall", "RADIANS(tf)");
        assertColumnNames("SELECT atan2(tf, tf) FROM tall", "ATAN2(tf, tf)");
        assertColumnNames("SELECT upper(ta) FROM tall", "upper(ta)");
        assertColumnNames("SELECT lower(ta) FROM tall", "lower(ta)");
        assertColumnNames("SELECT md5(ta) FROM tall", "md5(ta)");
        assertColumnNames("SELECT length(ta) FROM tall", "length(ta)");
        assertColumnNames("SELECT length(ta) > 0 FROM tall", "(length(ta) > 0)");
        assertColumnNames("SELECT lower(ta) = 'x' FROM tall", "(lower(ta) = x)");
    }

    @Test
    public void testStringFunctionColumnNames() throws Exception {
        assertColumnNames("SELECT substr(ta, 1, 1) FROM tall", "substr(ta, 1, 1)");
        assertColumnNames("SELECT substring(ta, 1, 1) FROM tall", "substring(ta, 1, 1)");
        assertColumnNames("SELECT substr(ta, 1) FROM tall", "substr(ta, 1, 2147483647)");
        assertColumnNames("SELECT substring(ta, 1) FROM tall", "substring(ta, 1, 2147483647)");
        assertColumnNames("SELECT substring(ta FROM 1 FOR 2) FROM tall", "substring(ta, 1, 2)");
        assertColumnNames("SELECT substr(ta FROM 1) FROM tall", "substring(ta, 1, 2147483647)");
        assertColumnNames("SELECT trim(ta) FROM tall", "trim(ta)");
        assertColumnNames("SELECT trim(both from ta) FROM tall", "trim(ta)");
        assertColumnNames("SELECT ltrim(ta) FROM tall", "ltrim(ta)");
        assertColumnNames("SELECT rtrim(ta) FROM tall", "rtrim(ta)");
        assertColumnNames("SELECT concat(ta, 'x') FROM tall", "concat(ta, x)");
        assertColumnNames("SELECT concat_ws('-', ta, ta) FROM tall", "concat_ws(-, ta, ta)");
        assertColumnNames("SELECT ta || 'x' || 'y' FROM tall", "concat(concat(ta, x), y)");
        assertColumnNames("SELECT extract(year from th) FROM tall", "extract(year FROM th)");
        assertColumnNames("SELECT coalesce(tc, 0) FROM tall", "coalesce(tc, 0)");
    }

    @Test
    public void testCurrentExpressionColumnNames() throws Exception {
        assertColumnNames("SELECT current_date FROM tall", "current_date()");
        assertColumnNames("SELECT current_timestamp FROM tall", "current_timestamp()");
        assertColumnNames("SELECT current_user FROM tall", "current_user()");
        assertColumnNames("SELECT user FROM tall", "current_user()");
        assertColumnNames("SELECT current_date() FROM tall", "current_date()");
        assertColumnNames("SELECT current_timestamp() FROM tall", "current_timestamp()");
    }

    @Test
    public void testWindowColumnNames() throws Exception {
        assertColumnNames("SELECT sum(tc) OVER (PARTITION BY ta ORDER BY tc) FROM tall",
                "sum(tc) OVER (PARTITION BY ta ORDER BY tc ASC NULLS FIRST "
                        + "RANGE BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW)");
        assertColumnNames("SELECT sum(tc) OVER () FROM tall",
                "sum(tc) OVER (ROWS BETWEEN UNBOUNDED PRECEDING AND UNBOUNDED FOLLOWING)");
        assertColumnNames("SELECT sum(tc) OVER (PARTITION BY ta) FROM tall",
                "sum(tc) OVER (PARTITION BY ta ROWS BETWEEN UNBOUNDED PRECEDING AND UNBOUNDED FOLLOWING)");
        assertColumnNames("SELECT sum(tc) OVER (ORDER BY tc DESC) FROM tall",
                "sum(tc) OVER (ORDER BY tc DESC NULLS LAST "
                        + "RANGE BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW)");
        assertColumnNames("SELECT sum(tc) OVER (ORDER BY ta DESC NULLS LAST, tc ASC) FROM tall",
                "sum(tc) OVER (ORDER BY ta DESC NULLS LAST, tc ASC NULLS FIRST "
                        + "RANGE BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW)");
        assertColumnNames("SELECT sum(tc) OVER (ORDER BY tc ROWS UNBOUNDED PRECEDING) FROM tall",
                "sum(tc) OVER (ORDER BY tc ASC NULLS FIRST "
                        + "ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW)");
        assertColumnNames("SELECT sum(tc) OVER (ORDER BY tc ROWS 1 PRECEDING) FROM tall",
                "sum(tc) OVER (ORDER BY tc ASC NULLS FIRST ROWS BETWEEN 1 PRECEDING AND CURRENT ROW)");
        assertColumnNames("SELECT sum(tc) OVER (ORDER BY tc "
                        + "ROWS BETWEEN UNBOUNDED PRECEDING AND UNBOUNDED FOLLOWING) FROM tall",
                "sum(tc) OVER (ORDER BY tc ASC NULLS FIRST "
                        + "ROWS BETWEEN UNBOUNDED PRECEDING AND UNBOUNDED FOLLOWING)");
        assertColumnNames("SELECT row_number() OVER (PARTITION BY ta ORDER BY tc) FROM tall",
                "row_number() OVER (PARTITION BY ta ORDER BY tc ASC NULLS FIRST "
                        + "ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW)");
        assertColumnNames("SELECT rank() OVER (ORDER BY tc) FROM tall",
                "RANK() OVER (ORDER BY tc ASC NULLS FIRST "
                        + "ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW)");
        assertColumnNames("SELECT dense_rank() OVER (ORDER BY tc) FROM tall",
                "DENSE_RANK() OVER (ORDER BY tc ASC NULLS FIRST "
                        + "ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW)");
        assertColumnNames("SELECT percent_rank() OVER (ORDER BY tc) FROM tall",
                "PERCENT_RANK() OVER (ORDER BY tc ASC NULLS FIRST "
                        + "ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW)");
        assertColumnNames("SELECT ntile(2) OVER (ORDER BY tc) FROM tall",
                "ntile(2) OVER (ORDER BY tc ASC NULLS FIRST "
                        + "ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW)");
        assertColumnNames("SELECT count(*) OVER (PARTITION BY ta) FROM tall",
                "count(1) OVER (PARTITION BY ta ROWS BETWEEN UNBOUNDED PRECEDING AND UNBOUNDED FOLLOWING)");
        assertColumnNames("SELECT lag(tc) OVER (ORDER BY tc) FROM tall",
                "lag(tc, 1, NULL) OVER (ORDER BY tc ASC NULLS FIRST "
                        + "ROWS BETWEEN -1 FOLLOWING AND -1 FOLLOWING)");
        assertColumnNames("SELECT lag(tc, 2) OVER (ORDER BY tc) FROM tall",
                "lag(tc, 2, NULL) OVER (ORDER BY tc ASC NULLS FIRST "
                        + "ROWS BETWEEN -2 FOLLOWING AND -2 FOLLOWING)");
        assertColumnNames("SELECT lead(tc, 1) OVER (ORDER BY tc) FROM tall",
                "lead(tc, 1, NULL) OVER (ORDER BY tc ASC NULLS FIRST "
                        + "ROWS BETWEEN 1 FOLLOWING AND 1 FOLLOWING)");
        assertColumnNames("SELECT lead(tc, 2, 0) OVER (ORDER BY tc) FROM tall",
                "lead(tc, 2, 0) OVER (ORDER BY tc ASC NULLS FIRST "
                        + "ROWS BETWEEN 2 FOLLOWING AND 2 FOLLOWING)");
        assertColumnNames("SELECT cume_dist() OVER (ORDER BY tc) FROM tall",
                "cume_dist() OVER (ORDER BY tc ASC NULLS FIRST "
                        + "RANGE BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW)");
    }

    @Test
    public void testRangeOffsetFrameIsRejected() {
        // Spark accepts a RANGE frame with offset boundaries. main supports it, but the 4.1 engine does not, so the
        // statement is translated and then rejected by the analyzer instead of running with different semantics.
        analyzeFail("SELECT sum(tc) OVER (ORDER BY tc RANGE BETWEEN 1 PRECEDING AND 1 FOLLOWING) FROM tall",
                "RANGE is only supported");
    }

    @Test
    public void testColumnReferenceColumnNames() throws Exception {
        assertColumnNames("SELECT tc FROM tall", "tc");
        assertColumnNames("SELECT TC FROM tall", "TC");
        assertColumnNames("SELECT `TC` FROM tall", "TC");
        assertColumnNames("SELECT tall.tc FROM tall", "tc");
        assertColumnNames("SELECT a.tc FROM tall a", "tc");
        assertColumnNames("SELECT (tc) FROM tall", "tc");
        assertColumnNames("SELECT tall.tc * 2 + 1 FROM tall", "((tc * 2) + 1)");
    }

    @Test
    public void testAliasAndStarColumnNames() throws Exception {
        assertColumnNames("SELECT tc AS x FROM tall", "x");
        assertColumnNames("SELECT tc x FROM tall", "x");
        assertColumnNames("SELECT tc, ta AS y FROM tall", "tc", "y");
        assertColumnNames("SELECT 1 AS x, 2 AS y", "x", "y");
        assertColumnNames("SELECT * FROM tall",
                "ta", "tb", "tc", "td", "te", "tf", "tg", "th", "ti", "tj", "tk");
        assertColumnNames("SELECT tall.* FROM tall",
                "ta", "tb", "tc", "td", "te", "tf", "tg", "th", "ti", "tj", "tk");
    }

    @Test
    public void testNonSparkDialectKeepsLegacyName() throws Exception {
        try {
            connectContext.getSessionVariable().setSqlDialect("starrocks");
            // without the dialect override the name comes from the translated StarRocks AST as before
            Assertions.assertEquals(Arrays.asList("tc + 1"), columnNames("SELECT tc + 1 FROM tall"));
            Assertions.assertEquals(Arrays.asList("count(*)"), columnNames("SELECT count(*) FROM tall"));
        } finally {
            connectContext.getSessionVariable().setSqlDialect("spark");
        }
    }

    @Test
    public void testCtasColumnNames() throws Exception {
        StatementBase statement = analyzeSuccess("create table spark_naming_ctas using parquet "
                + "tblproperties ('replication_num' = '1') as select tc + 1, ta from tall");
        CreateTableAsSelectStmt ctas = (CreateTableAsSelectStmt) statement;
        List<String> names = ctas.getCreateTableStmt().getColumnDefs().stream()
                .map(ColumnDef::getName)
                .collect(Collectors.toList());
        Assertions.assertEquals(Arrays.asList("(tc + 1)", "ta"), names);
    }
}
