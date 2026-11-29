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

package com.starrocks.qe;

import com.starrocks.catalog.UserIdentity;
import com.starrocks.common.Config;
import com.starrocks.common.util.ProfileManager;
import com.starrocks.common.util.RuntimeProfile;
import com.starrocks.common.util.UUIDUtil;
import com.starrocks.server.GlobalStateMgr;
import com.starrocks.sql.analyzer.Authorizer;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.utframe.UtFrameUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;

/**
 * One login account running statements for many users through EXECUTE AS EXTERNAL USER: a query profile and a
 * query-detail record belong to the impersonated user, not to the shared login account.
 */
public class ImpersonationProfileOwnerTest {

    @BeforeAll
    public static void beforeClass() throws Exception {
        UtFrameUtils.createMinStarRocksCluster();
    }

    @AfterEach
    public void tearDown() {
        Config.enable_collect_query_detail_info = false;
        ConnectContext.remove();
    }

    @Test
    public void testImpersonatedSessionCannotReadProfilesOfTheLoginAccountOrOfOtherUsers() {
        ConnectContext bob = external("svc", "bob");
        Assertions.assertFalse(Authorizer.canReadQueryProfile(bob, "svc", () -> false));
        Assertions.assertFalse(Authorizer.canReadQueryProfile(bob, "alice", () -> false));
        Assertions.assertTrue(Authorizer.canReadQueryProfile(bob, "bob", () -> false));
        // the SYSTEM OPERATE rule for non-owners is unchanged
        Assertions.assertTrue(Authorizer.canReadQueryProfile(bob, "alice", () -> true));
    }

    @Test
    public void testDirectoryAccountThatDoesNotImpersonateOwnsItsOwnProfiles() {
        ConnectContext service = external("svc", "svc");
        Assertions.assertTrue(Authorizer.canReadQueryProfile(service, "svc", () -> false));
    }

    @Test
    public void testExecuteAsOfACatalogUserKeepsBothNames() {
        ConnectContext ctx = external("svc", "bob");
        ctx.setCurrentUserIdentity(new UserIdentity("bob", "%"));
        Assertions.assertTrue(Authorizer.canReadQueryProfile(ctx, "svc", () -> false));
        Assertions.assertTrue(Authorizer.canReadQueryProfile(ctx, "bob", () -> false));
    }

    @Test
    public void testProfileRecordsTheImpersonatedUser() throws Exception {
        ConnectContext alice = external("svc", "alice");
        StmtExecutor executor = new StmtExecutor(alice, parse(alice, "select 1"));

        java.lang.reflect.Method build = StmtExecutor.class.getDeclaredMethod("buildTopLevelProfile");
        build.setAccessible(true);
        RuntimeProfile profile = (RuntimeProfile) build.invoke(executor);

        Assertions.assertEquals("alice", profile.getChild("Summary").getInfoString(ProfileManager.USER));
    }

    @Test
    public void testQueryDetailRecordsTheImpersonatedUser() throws Exception {
        Config.enable_collect_query_detail_info = true;
        ConnectContext alice = external("svc", "alice");
        StatementBase statement = parse(alice, "select 1");
        StmtExecutor executor = new StmtExecutor(alice, statement);

        executor.addRunningQueryDetail(statement);

        List<QueryDetail> details = QueryDetailQueue.getQueryDetailsAfterTime(0);
        Assertions.assertFalse(details.isEmpty());
        Assertions.assertEquals("alice", details.get(details.size() - 1).getUser());
    }

    private static ConnectContext external(String loginName, String user) {
        ConnectContext ctx = UtFrameUtils.createDefaultCtx();
        ctx.setGlobalStateMgr(GlobalStateMgr.getCurrentState());
        ctx.setQualifiedUser(loginName);
        ctx.setCurrentUserIdentity(UserIdentity.createEphemeralUserIdent(user, "%"));
        ctx.setCurrentRoleIds(new HashSet<>());
        ctx.setQueryId(UUIDUtil.genUUID());
        ctx.setExecutionId(UUIDUtil.toTUniqueId(ctx.getQueryId()));
        ctx.setStartTime();
        ctx.setThreadLocalInfo();
        return ctx;
    }

    private static StatementBase parse(ConnectContext ctx, String sql) throws Exception {
        return UtFrameUtils.parseStmtWithNewParser(sql, ctx);
    }
}
