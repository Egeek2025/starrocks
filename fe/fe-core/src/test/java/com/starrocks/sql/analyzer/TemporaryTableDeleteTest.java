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

package com.starrocks.sql.analyzer;

import com.starrocks.catalog.Database;
import com.starrocks.catalog.Table;
import com.starrocks.common.Config;
import com.starrocks.common.FeConstants;
import com.starrocks.load.OlapDeleteJob;
import com.starrocks.qe.ConnectContext;
import com.starrocks.server.GlobalStateMgr;
import com.starrocks.sql.ast.DeleteStmt;
import com.starrocks.utframe.StarRocksAssert;
import com.starrocks.utframe.UtFrameUtils;
import mockit.Mock;
import mockit.MockUp;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * A delete on a table that is not a primary key table is run by DeleteMgr, which finds its table by name and so finds
 * only permanent tables. Such a delete on a temporary table has to be refused, or it removes the rows of the permanent
 * table of that name.
 */
public class TemporaryTableDeleteTest {
    private static ConnectContext ctx;

    private final List<Long> deletedFrom = new ArrayList<>();

    private static final String DUPLICATE = "(k int, v int) duplicate key(k) distributed by hash(k) buckets 1 "
            + "properties('replication_num'='1')";
    private static final String PRIMARY = "(k int not null, v int) primary key(k) distributed by hash(k) buckets 1 "
            + "properties('replication_num'='1')";

    @BeforeAll
    public static void beforeClass() throws Exception {
        FeConstants.runningUnitTest = true;
        Config.enable_strict_storage_medium_check = false;
        UtFrameUtils.createMinStarRocksCluster();
        ctx = UtFrameUtils.createDefaultCtx();
        ctx.setSessionId(UUID.randomUUID());
        StarRocksAssert starRocksAssert = new StarRocksAssert(ctx);
        starRocksAssert.withDatabase("tdel").useDatabase("tdel");
        starRocksAssert.withTable("create table tdel.shadowed " + DUPLICATE);
        starRocksAssert.withTable("create table tdel.plain " + DUPLICATE);
        starRocksAssert.withTemporaryTable("create temporary table tdel.shadowed " + DUPLICATE);
        starRocksAssert.withTemporaryTable("create temporary table tdel.only_temp " + DUPLICATE);
        starRocksAssert.withTemporaryTable("create temporary table tdel.pk_temp " + PRIMARY);
    }

    @BeforeEach
    public void recordDeleteJobs() {
        deletedFrom.clear();
        new MockUp<OlapDeleteJob>() {
            @Mock
            public void run(DeleteStmt stmt, Database db, Table table, List<com.starrocks.catalog.Partition> parts) {
                deletedFrom.add(table.getId());
            }
        };
    }

    private static Table permanent(String name) {
        return GlobalStateMgr.getCurrentState().getLocalMetastore().getTable("tdel", name);
    }

    /** Analyzes the statement and, as StmtExecutor does for such a table, hands it to DeleteMgr. */
    private static Exception delete(String sql) {
        try {
            DeleteStmt stmt = (DeleteStmt) UtFrameUtils.parseStmtWithNewParser(sql, ctx);
            Analyzer.analyze(stmt, ctx);
            GlobalStateMgr.getCurrentState().getDeleteMgr().process(stmt);
            return null;
        } catch (Exception e) {
            return e;
        }
    }

    private static void assertRefused(Exception e) {
        Assertions.assertNotNull(e, "the delete was not refused");
        Assertions.assertTrue(e.getMessage().contains("temporary table that is not a primary key table"),
                e.getMessage());
    }

    @Test
    public void testDeleteOnTemporaryTableDoesNotReachThePermanentTableOfThatName() {
        Exception e = delete("delete from tdel.shadowed where k = 1");

        Assertions.assertEquals(List.of(), deletedFrom,
                "delete job ran on table ids; the permanent table is " + permanent("shadowed").getId());
        assertRefused(e);
    }

    @Test
    public void testDeleteOnNamedPartitionOfTemporaryTableDoesNotReachThePermanentTable() {
        Exception e = delete("delete from tdel.shadowed partition (shadowed) where k = 1");

        Assertions.assertEquals(List.of(), deletedFrom,
                "delete job ran on table ids; the permanent table is " + permanent("shadowed").getId());
        assertRefused(e);
    }

    @Test
    public void testDeleteOnTemporaryTableWithoutPermanentTableSaysWhy() {
        assertRefused(delete("delete from tdel.only_temp where k = 1"));
        Assertions.assertEquals(List.of(), deletedFrom);
    }

    @Test
    public void testDeleteOnPermanentTableStillRuns() {
        Exception e = delete("delete from tdel.plain where k = 1");

        Assertions.assertNull(e, String.valueOf(e));
        Assertions.assertEquals(List.of(permanent("plain").getId()), deletedFrom);
    }

    @Test
    public void testDeleteOnPrimaryKeyTemporaryTableIsStillAnalyzed() throws Exception {
        DeleteStmt stmt = (DeleteStmt) UtFrameUtils.parseStmtWithNewParser(
                "delete from tdel.pk_temp where k = 1", ctx);
        Analyzer.analyze(stmt, ctx);

        Assertions.assertTrue(stmt.getTable().isTemporaryTable());
    }
}
