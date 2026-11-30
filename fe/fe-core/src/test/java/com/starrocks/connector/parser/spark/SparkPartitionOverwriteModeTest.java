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

import com.starrocks.sql.analyzer.Analyzer;
import com.starrocks.sql.ast.InsertStmt;
import com.starrocks.sql.ast.ParsedDialect;
import com.starrocks.sql.parser.SqlParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * spark.sql.sources.partitionOverwriteMode (spark_partition_overwrite_mode) of a Spark session (sr-fork-review B
 * P2-7, decided 2026-11-29): DYNAMIC replaces only the partitions an INSERT OVERWRITE without a partition spec writes
 * (Spark SQLConf PARTITION_OVERWRITE_MODE); a table that cannot do that is refused instead of being overwritten as a
 * whole. STATIC, the default, keeps the behavior: the whole table.
 */
public class SparkPartitionOverwriteModeTest extends SparkTestBase {

    @BeforeAll
    public static void createTables() throws Exception {
        connectContext.getSessionVariable().setSqlDialect("starrocks");
        try {
            starRocksAssert.withTable("create table ow_auto (id int, dt date not null) duplicate key(id) "
                    + "partition by date_trunc('day', dt) distributed by hash(id) buckets 1 "
                    + "properties('replication_num'='1')");
            starRocksAssert.withTable("create table ow_range (id int, dt date not null) duplicate key(id) "
                    + "partition by range(dt) (partition p1 values less than ('2026-01-02'), "
                    + "partition p2 values less than ('2026-01-03')) distributed by hash(id) buckets 1 "
                    + "properties('replication_num'='1')");
            starRocksAssert.withTable("create table ow_plain (id int, dt date) duplicate key(id) "
                    + "distributed by hash(id) buckets 1 properties('replication_num'='1')");
        } finally {
            connectContext.getSessionVariable().setSqlDialect("spark");
        }
    }

    @AfterEach
    public void reset() {
        connectContext.getSessionVariable().setSparkPartitionOverwriteMode("static");
        connectContext.getSessionVariable().setSqlDialect("spark");
    }

    private static InsertStmt analyze(String sql) {
        InsertStmt stmt = (InsertStmt) SqlParser.parse(sql, connectContext.getSessionVariable()).get(0);
        Analyzer.analyze(stmt, connectContext);
        return stmt;
    }

    private static final String WRITE_ONE = " select 9, cast('2026-01-02' as date)";

    @Test
    public void testDynamicReplacesTheWrittenPartitionsOfAnAutomaticPartitionTable() {
        for (String mode : new String[] {"dynamic", "DYNAMIC"}) {
            connectContext.getSessionVariable().setSparkPartitionOverwriteMode(mode);
            InsertStmt stmt = analyze("insert overwrite ow_auto" + WRITE_ONE);
            Assertions.assertEquals(ParsedDialect.SPARK, stmt.getParsedDialect());
            Assertions.assertTrue(stmt.isDynamicOverwrite(), mode);
            // the PARTITION clause with every column dynamic is the same as no clause
            Assertions.assertTrue(analyze("insert overwrite ow_auto partition (dt)" + WRITE_ONE)
                    .isDynamicOverwrite(), mode);
        }
    }

    @Test
    public void testDynamicRefusesATableThatCannotReplaceOnlyTheWrittenPartitions() {
        connectContext.getSessionVariable().setSparkPartitionOverwriteMode("dynamic");
        RuntimeException e = Assertions.assertThrows(RuntimeException.class,
                () -> analyze("insert overwrite ow_range" + WRITE_ONE));
        Assertions.assertTrue(e.getMessage().contains("partitionOverwriteMode"), e.getMessage());
    }

    @Test
    public void testDynamicOnAnUnpartitionedTableOverwritesTheTable() {
        // Spark: a table without partition columns is overwritten as a whole in both modes
        connectContext.getSessionVariable().setSparkPartitionOverwriteMode("dynamic");
        InsertStmt stmt = analyze("insert overwrite ow_plain" + WRITE_ONE);
        Assertions.assertFalse(stmt.isDynamicOverwrite());
        Assertions.assertFalse(stmt.getTargetPartitionIds().isEmpty());
    }

    @Test
    public void testStaticAndOtherWritesAreUnchanged() {
        InsertStmt stmt = analyze("insert overwrite ow_auto" + WRITE_ONE);
        Assertions.assertFalse(stmt.isDynamicOverwrite());
        Assertions.assertFalse(stmt.getTargetPartitionIds().isEmpty());
        // STATIC with the StarRocks dynamic_overwrite on: an automatic partition table replaces the written
        // partitions, as in the default dialect
        connectContext.getSessionVariable().setDynamicOverwrite(true);
        try {
            Assertions.assertTrue(analyze("insert overwrite ow_auto" + WRITE_ONE).isDynamicOverwrite());
            Assertions.assertFalse(analyze("insert overwrite ow_range" + WRITE_ONE).isDynamicOverwrite());
        } finally {
            connectContext.getSessionVariable().setDynamicOverwrite(false);
        }
        connectContext.getSessionVariable().setSparkPartitionOverwriteMode("dynamic");
        // INSERT INTO is not an overwrite
        Assertions.assertFalse(analyze("insert into ow_range" + WRITE_ONE).isDynamicOverwrite());
        // the setting belongs to the Spark dialect: a statement of the default dialect keeps its rule
        connectContext.getSessionVariable().setSqlDialect("starrocks");
        Assertions.assertFalse(analyze("insert overwrite ow_auto" + WRITE_ONE).isDynamicOverwrite());
        Assertions.assertFalse(analyze("insert overwrite ow_range" + WRITE_ONE).getTargetPartitionIds().isEmpty());
    }

    private static org.junit.jupiter.api.function.Executable refused(String sql, String expected) {
        return () -> {
            RuntimeException e = Assertions.assertThrows(RuntimeException.class, () -> analyze(sql), sql);
            Assertions.assertTrue(e.getMessage().contains(expected), sql + " -> " + e.getMessage());
        };
    }

    @Test
    public void testDynamicPartitionColumnsMustBePartitionColumnsOfTheTable() {
        // Spark normalizes the keys of the PARTITION clause against the partition columns of the table and raises
        // PARTITIONS_NOT_FOUND for any other name (PartitioningUtils.normalizePartitionSpec); a name without a value
        // was dropped here, so PARTITION (p1) was the same as no clause, a whole table overwrite
        String notFound = "[PARTITIONS_NOT_FOUND]";
        Assertions.assertAll(
                refused("insert overwrite ow_range partition (p1)" + WRITE_ONE, notFound),
                refused("insert into ow_range partition (p1)" + WRITE_ONE, notFound),
                refused("insert overwrite ow_auto partition (id)" + WRITE_ONE, notFound),
                refused("insert overwrite ow_plain partition (id)" + WRITE_ONE, notFound),
                refused("insert into ow_auto partition (dt, p1)" + WRITE_ONE, notFound),
                // static and dynamic entries mixed stay refused, a wrong name among them as well
                refused("insert overwrite ow_auto partition (dt = '2026-01-02', id) select 9", "mixed"),
                refused("insert overwrite ow_auto partition (dt = '2026-01-02', p1) select 9", "mixed"),
                // the partition column itself, in any case, is accepted
                () -> analyze("insert overwrite ow_auto partition (DT)" + WRITE_ONE),
                () -> analyze("insert into ow_range partition (dt)" + WRITE_ONE));
    }

    @Test
    public void testDynamicRefusalNamesOnlyWorkableAlternatives() {
        connectContext.getSessionVariable().setSparkPartitionOverwriteMode("dynamic");
        // a static PARTITION value is no way out on such a table: it fails on its own
        RuntimeException staticSpec = Assertions.assertThrows(RuntimeException.class,
                () -> analyze("insert overwrite ow_range partition (dt = '2026-01-02') select 9"));
        System.out.println("static PARTITION value on a range table: " + staticSpec.getMessage());
        RuntimeException e = Assertions.assertThrows(RuntimeException.class,
                () -> analyze("insert overwrite ow_range" + WRITE_ONE));
        Assertions.assertFalse(e.getMessage().contains("PARTITION ("), e.getMessage());
        Assertions.assertTrue(e.getMessage().contains("STATIC"), e.getMessage());
    }

    @Test
    public void testInvalidValueIsRefused() {
        connectContext.getSessionVariable().setSparkPartitionOverwriteMode("bogus");
        RuntimeException e = Assertions.assertThrows(RuntimeException.class,
                () -> analyze("insert overwrite ow_auto" + WRITE_ONE));
        Assertions.assertTrue(e.getMessage().contains("partitionOverwriteMode"), e.getMessage());
    }
}
