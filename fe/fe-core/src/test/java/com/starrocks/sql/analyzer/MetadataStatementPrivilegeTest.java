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

import com.google.common.collect.Sets;
import com.starrocks.authorization.PrivilegeBuiltinConstants;
import com.starrocks.catalog.UserIdentity;
import com.starrocks.common.FeConstants;
import com.starrocks.qe.ConnectContext;
import com.starrocks.qe.DDLStmtExecutor;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.utframe.StarRocksAssert;
import com.starrocks.utframe.UtFrameUtils;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.Stream;

/**
 * DESCRIBE, SHOW COLUMNS and SHOW PARTITIONS read the schema of a table-like object, so they need a privilege on
 * the object the name resolves to: the base table for a synchronous materialized view (its index has no privilege
 * object of its own), the view for a logical view, the materialized view for an asynchronous one.
 */
public class MetadataStatementPrivilegeTest {
    private static ConnectContext ctx;
    private static UserIdentity noGrant;
    private static UserIdentity granted;
    private static UserIdentity baseOnly;

    @BeforeAll
    public static void beforeClass() throws Exception {
        FeConstants.runningUnitTest = true;
        UtFrameUtils.createMinStarRocksCluster();
        ctx = UtFrameUtils.initCtxForNewPrivilege(UserIdentity.ROOT);
        ctx.setSessionId(java.util.UUID.randomUUID());
        StarRocksAssert starRocksAssert = new StarRocksAssert(ctx);
        starRocksAssert.withDatabase("md_priv").useDatabase("md_priv");
        starRocksAssert.withTable("create table md_priv.orders (k int, p date, v int) duplicate key(k) "
                + "partition by range(p) (partition p1 values less than ('2020-01-01')) "
                + "distributed by hash(k) buckets 1 properties('replication_num'='1')");
        starRocksAssert.withMaterializedView("create materialized view sync_mv as "
                + "select k, sum(v) from md_priv.orders group by k");
        starRocksAssert.withView("create view md_priv.v as select k, v from md_priv.orders");
        starRocksAssert.withMaterializedView("create materialized view md_priv.amv "
                + "partition by p distributed by hash(k) buckets 1 refresh deferred manual "
                + "properties('replication_num'='1') as select k, p, v from md_priv.orders");
        starRocksAssert.withDatabase("md_mine");
        execute("create user md_no_grant");
        execute("create user md_granted");
        execute("create user md_base_only");
        for (String user : new String[] {"md_no_grant", "md_granted", "md_base_only"}) {
            execute("grant create table on database md_mine to " + user);
        }
        execute("grant select on table md_priv.orders to md_base_only");
        execute("grant select on table md_priv.orders to md_granted");
        execute("grant select on view md_priv.v to md_granted");
        execute("grant select on materialized view md_priv.amv to md_granted");
        noGrant = UserIdentity.createAnalyzedUserIdentWithIp("md_no_grant", "%");
        baseOnly = UserIdentity.createAnalyzedUserIdentWithIp("md_base_only", "%");
        granted = UserIdentity.createAnalyzedUserIdentWithIp("md_granted", "%");
    }

    private static void execute(String sql) throws Exception {
        asRoot();
        DDLStmtExecutor.execute(UtFrameUtils.parseStmtWithNewParser(sql, ctx), ctx);
    }

    private static void asRoot() {
        ctx.setCurrentUserIdentity(UserIdentity.ROOT);
        ctx.setCurrentRoleIds(Sets.newHashSet(PrivilegeBuiltinConstants.ROOT_ROLE_ID));
        ctx.setQualifiedUser(UserIdentity.ROOT.getUser());
    }

    private static void check(UserIdentity user, String sql) throws Exception {
        ctx.setCurrentUserIdentity(user);
        ctx.setCurrentRoleIds(ctx.getGlobalStateMgr().getAuthorizationMgr().getRoleIdsByUser(user));
        ctx.setQualifiedUser(user.getUser());
        try {
            StatementBase stmt = UtFrameUtils.parseStmtWithNewParser(sql, ctx);
            Authorizer.check(stmt, ctx);
        } finally {
            asRoot();
        }
    }

    private static final List<String> STATEMENTS = List.of(
            // the base table spelled with another case, and the synchronous materialized view by its name
            "desc md_priv.ORDERS",
            "desc md_priv.sync_mv",
            // a logical view
            "desc md_priv.v",
            "show columns from md_priv.v",
            // an asynchronous materialized view
            "desc md_priv.amv",
            "show columns from md_priv.amv",
            "show partitions from md_priv.amv");

    private static org.junit.jupiter.api.function.Executable denied(UserIdentity user, String sql) {
        return () -> {
            Exception e = Assertions.assertThrows(Exception.class, () -> check(user, sql), sql);
            Assertions.assertTrue(e.getMessage() != null && e.getMessage().contains("Access denied"),
                    sql + " -> " + e.getMessage());
        };
    }

    private static org.junit.jupiter.api.function.Executable allowed(UserIdentity user, String sql) {
        return () -> check(user, sql);
    }

    // CREATE TABLE LIKE and CREATE TEMPORARY TABLE LIKE copy the definition of the source: SELECT on the source
    private static final List<String> COPIES = List.of(
            "create table md_mine.c1 like md_priv.orders",
            "create temporary table md_mine.t1 like md_priv.orders");

    @Test
    public void testUserWithoutPrivilegeIsRefused() {
        Assertions.assertAll(STATEMENTS.stream().map(sql -> denied(noGrant, sql)));
        Assertions.assertAll(COPIES.stream().map(sql -> denied(noGrant, sql)));
    }

    @Test
    public void testPrivilegeOnTheBaseTableDoesNotCoverViewsAndAsyncMaterializedViews() {
        Assertions.assertAll(Stream.of("desc md_priv.v", "show columns from md_priv.v", "desc md_priv.amv",
                "show columns from md_priv.amv", "show partitions from md_priv.amv").map(sql -> denied(baseOnly, sql)));
        // the base table and its synchronous materialized view are covered
        Assertions.assertAll(Stream.of("desc md_priv.orders", "desc md_priv.ORDERS", "desc md_priv.sync_mv")
                .map(sql -> allowed(baseOnly, sql)));
    }

    @Test
    public void testDenialNamesTheObjectAsWritten() {
        Exception e = Assertions.assertThrows(Exception.class, () -> check(noGrant, "desc md_priv.sync_mv"));
        Assertions.assertTrue(e.getMessage().contains("sync_mv"), e.getMessage());
        Assertions.assertFalse(e.getMessage().contains("orders"), e.getMessage());
    }

    @Test
    public void testUserWithPrivilegeOnTheObjectReadsIt() {
        Assertions.assertAll(STATEMENTS.stream().map(sql -> allowed(granted, sql)));
        Assertions.assertAll(COPIES.stream().map(sql -> allowed(granted, sql)));
    }

    @Test
    public void testCreateTableLikeInTheDefaultDialectResolvesTheExactName() {
        // the default dialect does not fall back to another case: the source is not found, nothing is copied
        Exception e = Assertions.assertThrows(Exception.class,
                () -> check(granted, "create table md_mine.c3 like md_priv.ORDERS"));
        Assertions.assertTrue(e.getMessage().contains("not found") || e.getMessage().contains("Unknown"),
                e.getMessage());
    }
}
