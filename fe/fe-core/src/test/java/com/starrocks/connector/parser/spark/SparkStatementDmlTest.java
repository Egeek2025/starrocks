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

import com.starrocks.sql.ast.DeleteStmt;
import com.starrocks.sql.ast.ParsedDialect;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.ast.UpdateStmt;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * UPDATE and DELETE FROM of the Spark dialect, and the rejection of MERGE INTO (the 4.1 line has no such statement).
 */
public class SparkStatementDmlTest extends SparkTestBase {
    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
        // StarRocks UPDATE and DELETE need a primary key table; a duplicate key table rejects them.
        starRocksAssert.withTable("CREATE TABLE `spark_pk` (\n" +
                "  `id` bigint NOT NULL COMMENT \"\",\n" +
                "  `v1` bigint NOT NULL COMMENT \"\",\n" +
                "  `v2` varchar(20) NOT NULL COMMENT \"\"\n" +
                ") ENGINE=OLAP\n" +
                "PRIMARY KEY(`id`)\n" +
                "DISTRIBUTED BY HASH(`id`) BUCKETS 1\n" +
                "PROPERTIES (\n" +
                "\"replication_num\" = \"1\"\n" +
                ");");
    }

    private static <T extends StatementBase> T parse(String sql, Class<T> clazz) {
        StatementBase stmt = parseOne(sql);
        Assertions.assertTrue(clazz.isInstance(stmt), sql + " is " + stmt.getClass());
        Assertions.assertEquals(ParsedDialect.SPARK, stmt.getParsedDialect(), sql);
        return clazz.cast(stmt);
    }

    // ----------------------------------------------------- update -------------------------------------------------

    @Test
    public void testUpdateParse() {
        UpdateStmt stmt = parse("UPDATE spark_pk SET v1 = 1, v2 = 'x' WHERE id = 2", UpdateStmt.class);
        Assertions.assertEquals("spark_pk", stmt.getTableRef().getTableName());
        Assertions.assertFalse(stmt.getTableRef().hasExplicitAlias());
        Assertions.assertEquals(2, stmt.getAssignments().size());
        Assertions.assertEquals("v1", stmt.getAssignments().get(0).getColumn());
        Assertions.assertEquals("v2", stmt.getAssignments().get(1).getColumn());
        Assertions.assertNotNull(stmt.getWherePredicate());
        Assertions.assertNull(stmt.getFromRelations());
        Assertions.assertNull(stmt.getCommonTableExpressions());
    }

    @Test
    public void testUpdateWithoutWhereParse() {
        // StarRocks accepts it at parse time and lets the analyzer require a WHERE for a full row update
        UpdateStmt stmt = parse("UPDATE test.spark_pk SET v1 = v1 + 1", UpdateStmt.class);
        Assertions.assertEquals("test", stmt.getTableRef().getDbName());
        Assertions.assertEquals("spark_pk", stmt.getTableRef().getTableName());
        Assertions.assertNull(stmt.getWherePredicate());
    }

    @Test
    public void testUpdateAnalyze() {
        UpdateStmt stmt = (UpdateStmt) analyzeSuccess("UPDATE spark_pk SET v1 = 5 WHERE id = 1");
        Assertions.assertNotNull(stmt.getQueryStatement());
        Assertions.assertNotNull(stmt.getTable());
    }

    // ----------------------------------------------------- delete -------------------------------------------------

    @Test
    public void testDeleteParse() {
        DeleteStmt stmt = parse("DELETE FROM spark_pk WHERE id = 2", DeleteStmt.class);
        Assertions.assertEquals("spark_pk", stmt.getTableRef().getTableName());
        Assertions.assertFalse(stmt.getTableRef().hasExplicitAlias());
        Assertions.assertNotNull(stmt.getWherePredicate());
        Assertions.assertTrue(stmt.getPartitionNamesList().isEmpty());
        Assertions.assertNull(stmt.getUsingRelations());
    }

    @Test
    public void testDeleteWithoutWhereParse() {
        DeleteStmt stmt = parse("DELETE FROM test.spark_pk", DeleteStmt.class);
        Assertions.assertEquals("test", stmt.getTableRef().getDbName());
        Assertions.assertNull(stmt.getWherePredicate());
    }

    @Test
    public void testDeleteAnalyze() {
        DeleteStmt stmt = (DeleteStmt) analyzeSuccess("DELETE FROM spark_pk WHERE id = 1");
        Assertions.assertNotNull(stmt.getQueryStatement());
        Assertions.assertNotNull(stmt.getTable());
    }

    // ------------------------------------------------------ merge -------------------------------------------------

    @Test
    public void testMergeIntoRejected() {
        // The 4.1 line has no MERGE INTO AST, so the Spark dialect reports it as unsupported instead of translating it
        SparkStatementTestUtils.assertRejected("MERGE INTO spark_pk AS t USING spark_pk AS s ON t.id = s.id "
                + "WHEN MATCHED THEN UPDATE SET v1 = s.v1", "MERGE INTO is not supported");
        SparkStatementTestUtils.assertRejected("MERGE INTO spark_pk t USING spark_pk s ON t.id = s.id "
                + "WHEN NOT MATCHED THEN INSERT *", "MERGE INTO is not supported");
    }

    // --------------------------------------------------- rejected -------------------------------------------------

    @Test
    public void testUpdateAndDeleteRejectTargetAlias() {
        // the StarRocks analyzer builds the target relation from the table name, an alias would be ignored
        SparkStatementTestUtils.assertRejected("UPDATE spark_pk AS t SET v1 = 1 WHERE id = 1", "target alias");
        SparkStatementTestUtils.assertRejected("DELETE FROM spark_pk AS t WHERE id = 1", "target alias");
        SparkStatementTestUtils.assertRejected("UPDATE spark_pk t(c) SET c = 1 WHERE id = 1",
                "column alias list");
    }

    @Test
    public void testRejectQualifiedAssignmentKey() {
        // StarRocks ColumnAssignment takes a plain target column name
        SparkStatementTestUtils.assertRejected("UPDATE spark_pk SET t.v1 = 1 WHERE id = 1",
                "qualified column name");
    }
}
