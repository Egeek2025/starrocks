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

import com.starrocks.common.Pair;
import com.starrocks.sql.analyzer.Analyzer;
import com.starrocks.sql.ast.InsertStmt;
import com.starrocks.sql.ast.ParsedDialect;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.parser.SqlParser;
import com.starrocks.sql.plan.ExecPlan;
import com.starrocks.thrift.TExplainLevel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/**
 * INSERT INTO / OVERWRITE t PARTITION (c = v) query of the Spark dialect on a StarRocks table (2026-12-13, found by
 * the dev environment test of sr-deploy). In Spark the query leaves the static partition columns out and the value of
 * the clause is written into them (InsertIntoStatement, static partition spec); INSERT OVERWRITE replaces only that
 * partition. StarRocks fills the static value only for Hive and Iceberg tables, so the statement failed with
 * "Inserted target column count: 3 doesn't match select/value column count: 2".
 */
public class SparkStaticPartitionInsertTest extends SparkTestBase {

    private static final String DAY = "2026-12-02";

    @BeforeAll
    public static void createTables() throws Exception {
        connectContext.getSessionVariable().setSqlDialect("starrocks");
        try {
            // the shape a Spark CREATE TABLE ... PARTITIONED BY (dt) gets: automatic list partitioning by column
            starRocksAssert.withTable("create table sp_list (id int, name varchar(20), dt date not null) "
                    + "duplicate key(id) partition by (dt) distributed by hash(id) buckets 1 "
                    + "properties('replication_num'='1')");
            // the partition column is not the last column
            starRocksAssert.withTable("create table sp_first (dt date not null, id int, name varchar(20)) "
                    + "duplicate key(dt) partition by (dt) distributed by hash(id) buckets 1 "
                    + "properties('replication_num'='1')");
            starRocksAssert.withTable("create table sp_two (id int, dt date not null, region varchar(10) not null) "
                    + "duplicate key(id) partition by (dt, region) distributed by hash(id) buckets 1 "
                    + "properties('replication_num'='1')");
            // a partition holds more than the value of the clause, or is not automatic
            starRocksAssert.withTable("create table sp_range (id int, dt date not null) duplicate key(id) "
                    + "partition by range(dt) (partition p1 values less than ('2026-01-02'), "
                    + "partition p2 values less than ('2026-01-03')) distributed by hash(id) buckets 1 "
                    + "properties('replication_num'='1')");
            starRocksAssert.withTable("create table sp_month (id int, dt date not null) duplicate key(id) "
                    + "partition by date_trunc('month', dt) distributed by hash(id) buckets 1 "
                    + "properties('replication_num'='1')");
            starRocksAssert.withTable("create table sp_plain (id int, dt date) duplicate key(id) "
                    + "distributed by hash(id) buckets 1 properties('replication_num'='1')");
        } finally {
            connectContext.getSessionVariable().setSqlDialect("spark");
        }
    }

    @AfterEach
    public void reset() {
        connectContext.getSessionVariable().setSqlDialect("spark");
    }

    private static InsertStmt analyze(String sql) {
        InsertStmt stmt = (InsertStmt) SqlParser.parse(sql, connectContext.getSessionVariable()).get(0);
        Analyzer.analyze(stmt, connectContext);
        return stmt;
    }

    private static Executable refused(String sql, String expected) {
        return () -> {
            RuntimeException e = Assertions.assertThrows(RuntimeException.class, () -> analyze(sql), sql);
            Assertions.assertTrue(e.getMessage().contains(expected), sql + " -> " + e.getMessage());
        };
    }

    private static String plan(String sql) throws Exception {
        Pair<StatementBase, ExecPlan> plan = getPlanAndFragment(sql);
        return plan.second.getExplainString(TExplainLevel.NORMAL);
    }

    private static void assertPlanHas(String sql, String... expected) throws Exception {
        String text = plan(sql);
        for (String item : expected) {
            Assertions.assertTrue(text.contains(item), sql + ": expected " + item + " in\n" + text);
        }
    }

    @Test
    public void testInsertIntoFillsTheStaticValue() throws Exception {
        Assertions.assertAll(
                () -> {
                    InsertStmt stmt = analyze("insert into sp_list partition (dt = '" + DAY + "') select 3, 'c'");
                    Assertions.assertEquals(ParsedDialect.SPARK, stmt.getParsedDialect());
                    // an INSERT INTO writes the rows wherever their value goes, creating the partition if needed
                    Assertions.assertFalse(stmt.isStaticKeyPartitionInsert());
                },
                () -> analyze("insert into table sp_list partition (dt = '" + DAY + "') values (3, 'c'), (4, 'd')"),
                () -> analyze("insert into sp_list partition (dt = date '" + DAY + "') select 3, 'c'"),
                // the name of the clause is matched ignoring case, as Spark does
                () -> analyze("insert into sp_list partition (DT = '" + DAY + "') select 3, 'c'"),
                () -> assertPlanHas("insert into sp_list partition (dt = '" + DAY + "') select 3, 'c'",
                        "OLAP TABLE SINK", DAY),
                // a range table takes the value as well: INSERT INTO does not replace anything
                () -> analyze("insert into sp_range partition (dt = '2026-01-01') select 9"));
    }

    @Test
    public void testInsertOverwriteReplacesThePartitionOfTheValue() throws Exception {
        Assertions.assertAll(
                () -> {
                    InsertStmt stmt = analyze("insert overwrite sp_list partition (dt = '" + DAY + "') select 3, 'c'");
                    // the overwrite job replaces only the partition of this value (InsertOverwriteJobRunner)
                    Assertions.assertTrue(stmt.isStaticKeyPartitionInsert());
                    Assertions.assertFalse(stmt.isDynamicOverwrite());
                },
                () -> analyze("insert overwrite table sp_list partition (dt = '" + DAY + "') values (3, 'c')"),
                () -> assertPlanHas("insert overwrite sp_list partition (dt = '" + DAY + "') select 3, 'c'",
                        "OLAP TABLE SINK", DAY));
    }

    @Test
    public void testColumnsOtherThanTheStaticOnesComeFromTheQuery() throws Exception {
        Assertions.assertAll(
                // a column list names the other columns only
                () -> analyze("insert into sp_list partition (dt = '" + DAY + "') (name, id) select 'c', 3"),
                () -> analyze("insert overwrite sp_list partition (dt = '" + DAY + "') (name, id) values ('c', 3)"),
                // BY NAME matches the query columns to the other columns
                () -> analyze("insert into sp_list partition (dt = '" + DAY + "') by name select 'c' name, 3 id"),
                // the partition column first: the query gives id and name, in the order of the table
                () -> analyze("insert into sp_first partition (dt = '" + DAY + "') select 3, 'c'"),
                () -> assertPlanHas("insert into sp_first partition (dt = '" + DAY + "') values (3, 'c')",
                        "OLAP TABLE SINK", DAY, "'c'"),
                // every partition column with a value
                () -> analyze("insert into sp_two partition (dt = '" + DAY + "', region = 'eu') select 3"),
                () -> analyze("insert overwrite sp_two partition (region = 'eu', dt = '" + DAY + "') select 3"));
    }

    @Test
    public void testWrongShapesAreRefused() {
        Assertions.assertAll(
                // the query must not give the static column too (Spark: the column count does not match)
                refused("insert into sp_list partition (dt = '" + DAY + "') select 3, 'c', date '" + DAY + "'",
                        "column count"),
                refused("insert into sp_list partition (dt = '" + DAY + "') select 3", "column count"),
                // a partition column without a value
                refused("insert into sp_two partition (dt = '" + DAY + "') select 3, 'eu'", "partition columns"),
                refused("insert into sp_list partition (id = 1) select 'c', date '" + DAY + "'", "partition column"),
                refused("insert into sp_plain partition (dt = '" + DAY + "') select 3", "partition column"));
    }

    @Test
    public void testOverwriteNeedsAPartitionThatHoldsOnlyTheValue() {
        // overwriting the partition of a range or of a month would drop rows of other values, which Spark keeps
        String expected = "static PARTITION value";
        Assertions.assertAll(
                refused("insert overwrite sp_range partition (dt = '2026-01-01') select 9", expected),
                refused("insert overwrite sp_month partition (dt = '" + DAY + "') select 9", expected));
    }

    @Test
    public void testTheDefaultDialectIsUnchanged() {
        connectContext.getSessionVariable().setSqlDialect("starrocks");
        RuntimeException e = Assertions.assertThrows(RuntimeException.class,
                () -> analyze("insert into sp_list partition (dt = '" + DAY + "') select 3, 'c'"));
        Assertions.assertTrue(e.getMessage().contains("column count"), e.getMessage());
    }
}
