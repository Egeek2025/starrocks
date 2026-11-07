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

import com.starrocks.sql.analyzer.AnalyzerUtils;
import com.starrocks.sql.ast.ParsedDialect;
import com.starrocks.sql.ast.QueryPeriod;
import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.Relation;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.ast.TableRelation;
import com.starrocks.sql.ast.expression.DateLiteral;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.IntLiteral;
import com.starrocks.sql.ast.expression.StringLiteral;
import com.starrocks.sql.common.StarRocksPlannerException;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

/**
 * Spark time travel on a table reference, {@code [FOR] (SYSTEM_)VERSION/TIME AS OF}, mapped onto the StarRocks
 * {@code QueryPeriod}. Both keyword spellings must carry the same period, a table alias must keep it, and anything
 * StarRocks cannot represent must be rejected instead of silently reading the latest snapshot.
 */
public class SparkTemporalClauseTest extends SparkTestBase {
    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
    }

    private static TableRelation tableRelationOf(String sql) {
        StatementBase stmt = parseOne(sql);
        Assertions.assertEquals(ParsedDialect.SPARK, stmt.getParsedDialect(), sql);
        Relation from = ((SelectRelation) ((QueryStatement) stmt).getQueryRelation()).getRelation();
        Assertions.assertTrue(from instanceof TableRelation, sql + " is " + from.getClass());
        return (TableRelation) from;
    }

    private static QueryPeriod periodOf(String sql, QueryPeriod.PeriodType expectedType) {
        QueryPeriod queryPeriod = tableRelationOf(sql).getQueryPeriod();
        Assertions.assertNotNull(queryPeriod, sql);
        Assertions.assertEquals(expectedType, queryPeriod.getPeriodType(), sql);
        Assertions.assertTrue(queryPeriod.getStart().isEmpty(), sql);
        Assertions.assertFalse(queryPeriod.getEnd().isEmpty(), sql);
        return queryPeriod;
    }

    private static Expr endOf(String sql, QueryPeriod.PeriodType expectedType) {
        return periodOf(sql, expectedType).getEnd().orElseThrow();
    }

    /**
     * The SQL is rejected by the Spark parser itself (with the dialect downgrade turned off, so an accepted
     * statement cannot silently be handled by the StarRocks parser instead).
     */
    private static void assertUnsupported(String sql, String expectedMessage) {
        connectContext.getSessionVariable().setEnableDialectDowngrade(false);
        try {
            parseOne(sql);
            Assertions.fail("Expected SparkUnsupportedException for: " + sql);
        } catch (StarRocksPlannerException e) {
            Assertions.assertTrue(e instanceof SparkUnsupportedException, e.getMessage());
            Assertions.assertTrue(e.getMessage().contains(expectedMessage), e.getMessage());
        } finally {
            connectContext.getSessionVariable().setEnableDialectDowngrade(true);
        }
    }

    // ------------------------------------------------ version ---------------------------------------------------

    @Test
    public void testVersionAsOfInteger() {
        Expr version = endOf("select * from t0 version as of 123",
                QueryPeriod.PeriodType.VERSION);
        Assertions.assertEquals(123L, ((IntLiteral) version).getValue());

        // the snapshot id is a 64-bit number
        Expr snapshot = endOf("select * from t0 for version as of 4392135601283712525",
                QueryPeriod.PeriodType.VERSION);
        Assertions.assertEquals(4392135601283712525L, ((IntLiteral) snapshot).getValue());

        // FOR SYSTEM_VERSION is the same clause
        Expr systemVersion = endOf("select * from t0 for system_version as of 42",
                QueryPeriod.PeriodType.VERSION);
        Assertions.assertEquals(42L, ((IntLiteral) systemVersion).getValue());
    }

    @Test
    public void testVersionAsOfString() {
        Expr tag = endOf("select * from t0 version as of 'tag1'", QueryPeriod.PeriodType.VERSION);
        Assertions.assertEquals("tag1", ((StringLiteral) tag).getStringValue());

        Expr branch = endOf("select * from t0 for system_version as of 'branch1'",
                QueryPeriod.PeriodType.VERSION);
        Assertions.assertEquals("branch1", ((StringLiteral) branch).getStringValue());
    }

    @Test
    public void testVersionWithAlias() {
        TableRelation relation = tableRelationOf("select * from t0 version as of 'tag1' as spark_t");
        Assertions.assertEquals("spark_t", relation.getAlias().getTbl());
        Assertions.assertEquals(QueryPeriod.PeriodType.VERSION, relation.getQueryPeriod().getPeriodType());
        Assertions.assertEquals("tag1", ((StringLiteral) relation.getQueryPeriod().getEnd().orElseThrow())
                .getStringValue());
    }

    // ----------------------------------------------- timestamp --------------------------------------------------

    @Test
    public void testTimestampAsOfTimestampLiteral() {
        Expr end = endOf("select * from t0 timestamp as of timestamp '2024-01-01 00:00:00'",
                QueryPeriod.PeriodType.TIMESTAMP);
        Assertions.assertEquals("2024-01-01 00:00:00", ((DateLiteral) end).getStringValue());

        // FOR SYSTEM_TIME is the same clause
        Expr systemTime = endOf("select * from t0 for system_time as of timestamp '2024-01-02 03:04:05'",
                QueryPeriod.PeriodType.TIMESTAMP);
        Assertions.assertEquals("2024-01-02 03:04:05", ((DateLiteral) systemTime).getStringValue());
    }

    @Test
    public void testTimestampAsOfDateLiteral() {
        Expr end = endOf("select * from t0 for timestamp as of date '2024-01-01'",
                QueryPeriod.PeriodType.TIMESTAMP);
        Assertions.assertEquals("2024-01-01", ((DateLiteral) end).getStringValue());
    }

    @Test
    public void testTimestampAsOfStringLiteral() {
        Expr end = endOf("select * from t0 timestamp as of '2024-01-01 00:00:00'",
                QueryPeriod.PeriodType.TIMESTAMP);
        Assertions.assertEquals("2024-01-01 00:00:00", ((StringLiteral) end).getStringValue());
    }

    @Test
    public void testTimestampAsOfInteger() {
        Expr end = endOf("select * from t0 timestamp as of 1704067200", QueryPeriod.PeriodType.TIMESTAMP);
        Assertions.assertEquals(1704067200L, ((IntLiteral) end).getValue());
    }

    // ------------------------------------------------ names -----------------------------------------------------

    @Test
    public void testCatalogQualification() {
        TableRelation relation = tableRelationOf("select * from spark_catalog.test.t0 version as of 1");
        // spark_catalog is the catalog of the session, mapped to the internal default catalog
        Assertions.assertEquals("default_catalog", relation.getName().getCatalog());
        Assertions.assertEquals("test", relation.getName().getDb());
        Assertions.assertEquals("t0", relation.getName().getTbl());
        Assertions.assertNotNull(relation.getQueryPeriod());
    }

    @Test
    public void testNoTemporalClause() {
        Assertions.assertNull(tableRelationOf("select * from t0").getQueryPeriod());
    }

    @Test
    public void testTemporalClauseWithTableSample() {
        // TABLESAMPLE wraps the table in a subquery, the period stays on the inner table relation
        StatementBase stmt = parseOne("select * from t0 version as of 1 tablesample (1 rows)");
        List<TableRelation> relations = AnalyzerUtils.collectTableRelations(stmt);
        Assertions.assertEquals(1, relations.size());
        Assertions.assertNotNull(relations.get(0).getQueryPeriod());
        Assertions.assertEquals(QueryPeriod.PeriodType.VERSION,
                relations.get(0).getQueryPeriod().getPeriodType());
    }

    // ---------------------------------------------- rejection ---------------------------------------------------

    @Test
    public void testTimestampRequiresAConstant() {
        // StarRocks resolves the period to a constant, so a function call or a column cannot be carried
        assertUnsupported("select * from t0 timestamp as of current_timestamp", "non-constant expression");
        assertUnsupported("select * from t0 timestamp as of v1", "non-constant expression");
        // a cast is not a constant for QueryPeriodResolver either
        assertUnsupported("select * from t0 timestamp as of cast('2024-01-01' as timestamp)",
                "non-constant expression");
    }

    @Test
    public void testVersionOutsideSnapshotIdRange() {
        assertUnsupported("select * from t0 version as of 99999999999999999999999999",
                "outside the 64-bit snapshot id range");
    }

    @Test
    public void testNativeTableIsRejectedByTheAnalyzer() {
        // the dialect maps the syntax and leaves the capability check to the analyzer
        analyzeFail("select * from t0 version as of 1", "Unsupported table type for temporal clauses");
        analyzeFail("select * from t0 timestamp as of '2024-01-01 00:00:00'",
                "Unsupported table type for temporal clauses");
    }
}
