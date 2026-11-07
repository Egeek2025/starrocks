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

import com.starrocks.sql.ast.ParsedDialect;
import com.starrocks.sql.ast.ShowFunctionsStmt;
import com.starrocks.sql.ast.ShowPartitionsStmt;
import com.starrocks.sql.ast.StatementBase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * SHOW PARTITIONS and SHOW FUNCTIONS of the Spark dialect.
 */
public class SparkStatementShowTest extends SparkTestBase {
    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
    }

    @AfterEach
    public void restoreSession() {
        connectContext.getSessionVariable().setSparkDefaultCatalog("default_catalog");
    }

    private static <T extends StatementBase> T parse(String sql, Class<T> clazz) {
        StatementBase stmt = parseOne(sql);
        Assertions.assertTrue(clazz.isInstance(stmt), sql + " is " + stmt.getClass());
        Assertions.assertEquals(ParsedDialect.SPARK, stmt.getParsedDialect(), sql);
        return clazz.cast(stmt);
    }

    @Test
    public void testShowPartitions() {
        ShowPartitionsStmt plain = parse("show partitions t0", ShowPartitionsStmt.class);
        Assertions.assertNull(plain.getCatalogName());
        Assertions.assertNull(plain.getDbName());
        Assertions.assertEquals("t0", plain.getTableName());
        Assertions.assertFalse(plain.isTempPartition());
        Assertions.assertNull(plain.getWhereClause());

        ShowPartitionsStmt inDb = parse("show partitions test.t0", ShowPartitionsStmt.class);
        Assertions.assertNull(inDb.getCatalogName());
        Assertions.assertEquals("test", inDb.getDbName());
        Assertions.assertEquals("t0", inDb.getTableName());

        // spark_catalog is the catalog of spark_default_catalog, the internal default catalog here
        ShowPartitionsStmt qualified = parse("show partitions spark_catalog.test.t0", ShowPartitionsStmt.class);
        Assertions.assertEquals("default_catalog", qualified.getCatalogName());
        Assertions.assertEquals("test", qualified.getDbName());
        Assertions.assertEquals("t0", qualified.getTableName());

        // an external catalog is kept in the table reference, the analyzer decides what it can do with it
        ShowPartitionsStmt external = parse("show partitions hive_catalog.db1.t1", ShowPartitionsStmt.class);
        Assertions.assertEquals("hive_catalog", external.getCatalogName());
        Assertions.assertEquals("db1", external.getDbName());
        Assertions.assertEquals("t1", external.getTableName());
    }

    @Test
    public void testShowPartitionsAnalyze() {
        // the analyzer resolves the table and the proc path of a StarRocks table (no execution here)
        ShowPartitionsStmt stmt = (ShowPartitionsStmt) analyzeSuccess("show partitions test.t0");
        Assertions.assertEquals("test", stmt.getDbName());
        Assertions.assertEquals("t0", stmt.getTableName());
        Assertions.assertNotNull(stmt.getProcPath());
    }

    @Test
    public void testShowPartitionsUsesDefaultCatalogOfSpark() {
        connectContext.getSessionVariable().setSparkDefaultCatalog("hive_catalog");
        ShowPartitionsStmt stmt = parse("show partitions test.t0", ShowPartitionsStmt.class);
        Assertions.assertEquals("hive_catalog", stmt.getCatalogName());
        Assertions.assertEquals("test", stmt.getDbName());
        Assertions.assertEquals("t0", stmt.getTableName());
    }

    @Test
    public void testShowPartitionsRejectsPartitionSpec() {
        SparkStatementTestUtils.assertRejected("show partitions test.t0 partition (dt = '2020-01-01')",
                "partition column filter");
    }

    @Test
    public void testShowFunctions() {
        ShowFunctionsStmt plain = parse("show functions", ShowFunctionsStmt.class);
        Assertions.assertNull(plain.getDbName());
        Assertions.assertFalse(plain.getIsBuiltin());
        Assertions.assertFalse(plain.getIsGlobal());
        Assertions.assertFalse(plain.getIsVerbose());
        Assertions.assertNull(plain.getWild());

        // user functions are the database functions of StarRocks
        ShowFunctionsStmt user = parse("show user functions", ShowFunctionsStmt.class);
        Assertions.assertFalse(user.getIsBuiltin());
        Assertions.assertNull(user.getWild());
        Assertions.assertFalse(parse("show all functions", ShowFunctionsStmt.class).getIsBuiltin());

        // system functions are the built-in functions of StarRocks
        Assertions.assertTrue(parse("show system functions", ShowFunctionsStmt.class).getIsBuiltin());

        Assertions.assertEquals("test", parse("show functions in test", ShowFunctionsStmt.class).getDbName());
        Assertions.assertEquals("test", parse("show functions from test", ShowFunctionsStmt.class).getDbName());
        // spark_catalog is the internal catalog, so the database name is enough for StarRocks
        Assertions.assertEquals("test", parse("show functions in spark_catalog.test", ShowFunctionsStmt.class)
                .getDbName());
        Assertions.assertEquals("test", parse("show functions in default_catalog.test", ShowFunctionsStmt.class)
                .getDbName());
    }

    @Test
    public void testShowFunctionsAnalyze() {
        ShowFunctionsStmt stmt = (ShowFunctionsStmt) analyzeSuccess("show functions");
        // the analyzer completes the database of the session
        Assertions.assertEquals("test", stmt.getDbName());
        Assertions.assertEquals("test", ((ShowFunctionsStmt) analyzeSuccess("show user functions in test"))
                .getDbName());
        analyzeSuccess("show system functions");
    }

    @Test
    public void testShowFunctionsPattern() {
        // Spark matches the function name with a regex; * maps to the LIKE wildcard % and . to ?
        Assertions.assertEquals("date%", parse("show functions like 'date*'", ShowFunctionsStmt.class).getWild());
        Assertions.assertEquals("date?%", parse("show functions like 'date.*'", ShowFunctionsStmt.class).getWild());
        Assertions.assertEquals("date_", parse("show functions like 'date_'", ShowFunctionsStmt.class).getWild());
        Assertions.assertEquals("a?b%", parse("show functions like 'a.b*'", ShowFunctionsStmt.class).getWild());
        // the pattern may be given without LIKE
        Assertions.assertEquals("date%", parse("show functions 'date*'", ShowFunctionsStmt.class).getWild());
    }

    @Test
    public void testShowFunctionsLegacyIdentifier() {
        // SHOW FUNCTIONS [db.]function treats the last part as the pattern and the rest as the namespace
        ShowFunctionsStmt unqualified = parse("show functions date_func", ShowFunctionsStmt.class);
        Assertions.assertNull(unqualified.getDbName());
        Assertions.assertEquals("date_func", unqualified.getWild());

        ShowFunctionsStmt qualified = parse("show functions test.date_func", ShowFunctionsStmt.class);
        Assertions.assertEquals("test", qualified.getDbName());
        Assertions.assertEquals("date_func", qualified.getWild());

        ShowFunctionsStmt withCatalog = parse("show functions spark_catalog.test.date_func", ShowFunctionsStmt.class);
        Assertions.assertEquals("test", withCatalog.getDbName());
        Assertions.assertEquals("date_func", withCatalog.getWild());
    }

    @Test
    public void testShowFunctionsRejected() {
        // StarRocks ShowFunctionsStmt has no catalog, external catalogs are not supported
        SparkStatementTestUtils.assertRejected("show functions in hive_catalog.db1", "external catalog");
        SparkStatementTestUtils.assertRejected("show functions in a.b.c", "nested namespace");
        SparkStatementTestUtils.assertRejected("show foo functions", "SHOW FOO FUNCTIONS");
        SparkStatementTestUtils.assertRejected("show functions in test date_func", "combine a namespace");
        // Spark's regex has alternatives and other operators that a LIKE pattern cannot express
        SparkStatementTestUtils.assertRejected("show functions like 'a|b'", "alternatives");
        SparkStatementTestUtils.assertRejected("show functions like 'date+'", "regular expression");
        SparkStatementTestUtils.assertRejected("show functions like 'date%'", "regular expression");
        SparkStatementTestUtils.assertRejected("show functions like 'date?'", "regular expression");
    }
}
