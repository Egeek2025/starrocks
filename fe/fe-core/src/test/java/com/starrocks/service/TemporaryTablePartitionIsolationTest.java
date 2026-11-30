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

package com.starrocks.service;

import com.google.common.collect.Lists;
import com.starrocks.catalog.Database;
import com.starrocks.catalog.OlapTable;
import com.starrocks.catalog.Table;
import com.starrocks.common.Config;
import com.starrocks.common.FeConstants;
import com.starrocks.common.jmockit.Deencapsulation;
import com.starrocks.load.InsertOverwriteJob;
import com.starrocks.load.InsertOverwriteJobRunner;
import com.starrocks.qe.ConnectContext;
import com.starrocks.server.GlobalStateMgr;
import com.starrocks.sql.analyzer.Analyzer;
import com.starrocks.sql.ast.InsertStmt;
import com.starrocks.thrift.TCreatePartitionRequest;
import com.starrocks.thrift.TCreatePartitionResult;
import com.starrocks.thrift.TStatusCode;
import com.starrocks.transaction.GlobalTransactionMgr;
import com.starrocks.transaction.TransactionState;
import com.starrocks.utframe.StarRocksAssert;
import com.starrocks.utframe.UtFrameUtils;
import mockit.Mock;
import mockit.MockUp;
import mockit.Mocked;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

/**
 * Partitions are added by table name, and a database finds only permanent tables by name. No path that starts from a
 * temporary table may add a partition: it would reach the permanent table of that name, which the session needs no
 * privilege on to write its temporary table.
 */
public class TemporaryTablePartitionIsolationTest {
    @Mocked
    ExecuteEnv exeEnv;

    private static ConnectContext ctx;
    private static StarRocksAssert starRocksAssert;

    private static final String AUTO = "(dt date, v int) duplicate key(dt) partition by date_trunc('day', dt) "
            + "distributed by hash(dt) buckets 1 properties('replication_num'='1')";
    private static final String RANGE = "(dt date, v int) duplicate key(dt) partition by range(dt) "
            + "(partition p0 values less than ('2000-01-01')) distributed by hash(dt) buckets 1 ";
    private static final String DYNAMIC = "properties('replication_num'='1', 'dynamic_partition.enable'='true', "
            + "'dynamic_partition.time_unit'='DAY', 'dynamic_partition.end'='3', 'dynamic_partition.prefix'='p', "
            + "'dynamic_partition.buckets'='1')";

    @BeforeAll
    public static void beforeClass() throws Exception {
        FeConstants.runningUnitTest = true;
        Config.enable_strict_storage_medium_check = false;
        UtFrameUtils.createMinStarRocksCluster();
        ctx = UtFrameUtils.createDefaultCtx();
        ctx.setSessionId(UUID.randomUUID());
        starRocksAssert = new StarRocksAssert(ctx);
        starRocksAssert.withDatabase("tpp").useDatabase("tpp");
        starRocksAssert.withTable("create table tpp.by_rpc " + AUTO);
        starRocksAssert.withTable("create table tpp.by_overwrite " + AUTO);
        starRocksAssert.withTable("create table tpp.by_dynamic " + RANGE + "properties('replication_num'='1')");
        starRocksAssert.withTemporaryTable("create temporary table tpp.by_rpc " + AUTO);
        starRocksAssert.withTemporaryTable("create temporary table tpp.by_overwrite " + AUTO);
    }

    private static Database db() {
        return GlobalStateMgr.getCurrentState().getLocalMetastore().getDb("tpp");
    }

    private static OlapTable permanent(String name) {
        return (OlapTable) GlobalStateMgr.getCurrentState().getLocalMetastore().getTable("tpp", name);
    }

    private static OlapTable temporary(String name) {
        Table table = GlobalStateMgr.getCurrentState().getMetadataMgr()
                .getTemporaryTable(ctx.getSessionId(), "default_catalog", db().getId(), name);
        Assertions.assertNotNull(table, name);
        return (OlapTable) table;
    }

    @Test
    public void testAutomaticPartitionRequestOfALoadIntoATemporaryTable() throws Exception {
        new MockUp<GlobalTransactionMgr>() {
            @Mock
            public TransactionState getTransactionState(long dbId, long transactionId) {
                return new TransactionState();
            }
        };
        int before = permanent("by_rpc").getNumberOfPartitions();
        TCreatePartitionRequest request = new TCreatePartitionRequest();
        request.setDb_id(db().getId());
        request.setTable_id(temporary("by_rpc").getId());
        List<List<String>> values = Lists.newArrayList();
        values.add(Lists.newArrayList("2099-01-01"));
        request.setPartition_values(values);

        TCreatePartitionResult result = new FrontendServiceImpl(exeEnv).createPartition(request);

        Assertions.assertEquals(before, permanent("by_rpc").getNumberOfPartitions());
        Assertions.assertNotEquals(TStatusCode.OK, result.getStatus().getStatus_code());
        Assertions.assertTrue(result.getStatus().getError_msgs().get(0).contains("temporary table"),
                result.getStatus().getError_msgs().get(0));
    }

    @Test
    public void testOverwriteOfOnePartitionOfATemporaryTable() throws Exception {
        int before = permanent("by_overwrite").getNumberOfPartitions();
        InsertStmt insert = (InsertStmt) UtFrameUtils.parseStmtWithNewParser(
                "insert overwrite tpp.by_overwrite partition (dt='2099-01-02') values ('2099-01-02', 1)", ctx);
        Analyzer.analyze(insert, ctx);
        Assertions.assertTrue(insert.getTargetTable().isTemporaryTable());
        InsertOverwriteJob job = new InsertOverwriteJob(1L, insert, db().getId(),
                insert.getTargetTable().getId(), 0L, false);
        InsertOverwriteJobRunner runner = new InsertOverwriteJobRunner(job, ctx, null);

        RuntimeException e = null;
        try {
            Deencapsulation.invoke(runner, "createPartitionByValue", insert);
        } catch (RuntimeException failure) {
            e = failure;
        }

        Assertions.assertEquals(before, permanent("by_overwrite").getNumberOfPartitions());
        Assertions.assertNotNull(e);
        Assertions.assertTrue(e.getMessage().contains("temporary table"), e.getMessage());
    }

    @Test
    public void testDynamicPartitionPropertiesOfATemporaryTable() throws Exception {
        int before = permanent("by_dynamic").getNumberOfPartitions();
        starRocksAssert.withTemporaryTable("create temporary table tpp.by_dynamic " + RANGE + DYNAMIC);

        GlobalStateMgr.getCurrentState().getDynamicPartitionScheduler()
                .executeDynamicPartitionForTable(db().getId(), temporary("by_dynamic").getId());

        Assertions.assertEquals(before, permanent("by_dynamic").getNumberOfPartitions());
    }
}
