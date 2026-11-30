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
import com.starrocks.common.ErrorCode;
import com.starrocks.common.util.UUIDUtil;
import com.starrocks.rpc.ThriftConnectionPool;
import com.starrocks.rpc.ThriftRPCRequestExecutor;
import com.starrocks.server.GlobalStateMgr;
import com.starrocks.server.NodeMgr;
import com.starrocks.service.ExecuteEnv;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.system.Frontend;
import com.starrocks.thrift.TMasterOpResult;
import com.starrocks.thrift.TNetworkAddress;
import com.starrocks.utframe.StarRocksAssert;
import com.starrocks.utframe.UtFrameUtils;
import mockit.Mock;
import mockit.MockUp;
import mockit.Mocked;
import org.apache.spark.internal.config.R;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.xnio.StreamConnection;

import java.util.HashSet;
import java.util.stream.IntStream;
import java.util.stream.Stream;

public class KillQueryHandleTest {

    private static StarRocksAssert starRocksAssert;

    private static ConnectContext connectContext;

    @BeforeAll
    public static void beforeClass() throws Exception {
        UtFrameUtils.createMinStarRocksCluster();

        connectContext = UtFrameUtils.initCtxForNewPrivilege(UserIdentity.ROOT);
        starRocksAssert = new StarRocksAssert(connectContext);
    }

    @Test
    public void testKillStmt(@Mocked StreamConnection connection) throws Exception {
        // test killing query successfully
        ConnectContext ctx1 = prepareConnectContext(connection);

        Assertions.assertFalse(ctx1.isKilled());
        ConnectContext ctx = kill(ctx1.getQueryId().toString(), false);
        // isKilled is set
        Assertions.assertTrue(ctx1.isKilled());
        Assertions.assertEquals(ErrorCode.ERR_QUERY_INTERRUPTED, ctx1.getState().getErrorCode());
        Assertions.assertEquals(QueryState.MysqlStateType.OK, ctx.getState().getStateType());

        ExecuteEnv.getInstance().getScheduler().unregisterConnection(ctx1);
    }

    public static ConnectContext getConnectContext() {
        return connectContext;
    }

    @Test
    public void testKillStmt2(@Mocked StreamConnection connection, @Mocked TMasterOpResult result)
            throws Exception {
        // test killing query is forwarded to fe and query is successfully killed
        new MockUp(ThriftRPCRequestExecutor.class) {
            @Mock
            public <T, SERVER_CLIENT extends org.apache.thrift.TServiceClient> T call(
                    ThriftConnectionPool<SERVER_CLIENT> genericPool,
                    TNetworkAddress address, int timeoutMs, int retryTimes,
                    ThriftRPCRequestExecutor.MethodCallable<T, R> callable) throws Exception {
                result.state = "OK";
                return (T) result;
            }
        };
        ConnectContext ctx1 = prepareConnectContext(connection);

        ConnectContext ctx = kill(ctx1.getQueryId().toString(), true);
        Assertions.assertEquals(QueryState.MysqlStateType.OK, ctx.getState().getStateType());

        ExecuteEnv.getInstance().getScheduler().unregisterConnection(ctx1);
    }

    @Test
    public void testKillStmtWhenQueryIdNotFound(@Mocked StreamConnection connection)
            throws Exception {
        // test killing query but query not found
        ConnectContext ctx1 = prepareConnectContext(connection);

        ConnectContext ctx = kill("xxx", false);
        Assertions.assertEquals(QueryState.MysqlStateType.ERR, ctx.getState().getStateType());
        Assertions.assertEquals("Unknown query id: xxx", ctx.getState().getErrorMessage());

        ExecuteEnv.getInstance().getScheduler().unregisterConnection(ctx1);
    }

    @Test
    public void testKillStmtWhenQueryIdNotFound2(@Mocked StreamConnection connection, @Mocked TMasterOpResult result)
            throws Exception {
        // test killing query is forwarded to another fe and the query is not found there either
        new MockUp<TMasterOpResult>() {
            @Mock
            public boolean isSetErrorMsg() {
                return true;
            }

            @Mock
            public String getErrorMsg() {
                return "query xxx not found";
            }
        };
        new MockUp(ThriftRPCRequestExecutor.class) {
            @Mock
            public <T, SERVER_CLIENT extends org.apache.thrift.TServiceClient> T call(
                    ThriftConnectionPool<SERVER_CLIENT> genericPool,
                    TNetworkAddress address, int timeoutMs, int retryTimes,
                    ThriftRPCRequestExecutor.MethodCallable<T, R> callable) throws Exception {
                result.state = "ERR";
                return (T) result;
            }
        };
        // Treat the sole test frontend as remote (not self), so the kill is actually forwarded to it.
        new MockUp<NodeMgr>() {
            @Mock
            public Frontend getMySelf() {
                return null;
            }
        };
        ConnectContext ctx1 = prepareConnectContext(connection);

        // The query is not present on this FE, so the kill is forwarded; the remote FE reaches but does not
        // own the query, so the final result is a uniform "Unknown query id".
        String missingId = UUIDUtil.genUUID().toString();
        ConnectContext ctx = kill(missingId, true);
        Assertions.assertEquals(QueryState.MysqlStateType.ERR, ctx.getState().getStateType());
        Assertions.assertEquals("Unknown query id: " + missingId, ctx.getState().getErrorMessage());

        ExecuteEnv.getInstance().getScheduler().unregisterConnection(ctx1);
    }

    @Test
    public void testKillStmtWhenConnectionFail(@Mocked StreamConnection connection) throws Exception {
        // test killing query is forwarded to fe but fe is down
        // Treat the sole test frontend as remote (not self), so the kill is actually forwarded to it.
        new MockUp<NodeMgr>() {
            @Mock
            public Frontend getMySelf() {
                return null;
            }
        };
        ConnectContext ctx1 = prepareConnectContext(connection);

        // The query is not present on this FE, so the kill is forwarded; the remote FE is unreachable.
        ConnectContext ctx = kill(UUIDUtil.genUUID().toString(), true);
        Assertions.assertEquals(QueryState.MysqlStateType.ERR, ctx.getState().getStateType());
        Assertions.assertTrue(ctx.getState().getErrorMessage().contains("ConnectException"));

        ExecuteEnv.getInstance().getScheduler().unregisterConnection(ctx1);
    }

    @Test
    public void testKillStmtWhenForwardWithUnknownError(@Mocked StreamConnection connection) throws Exception {
        // test killing query is forwarded to fe with unexpected error
        new MockUp(ThriftRPCRequestExecutor.class) {
            @Mock
            public <T, SERVER_CLIENT extends org.apache.thrift.TServiceClient> T call(
                    ThriftConnectionPool<SERVER_CLIENT> genericPool,
                    TNetworkAddress address, int timeoutMs, int retryTimes,
                    ThriftRPCRequestExecutor.MethodCallable<T, R> callable) throws Exception {
                throw new Exception("Unknown error x");
            }
        };
        // Treat the sole test frontend as remote (not self), so the kill is actually forwarded to it.
        new MockUp<NodeMgr>() {
            @Mock
            public Frontend getMySelf() {
                return null;
            }
        };
        ConnectContext ctx1 = prepareConnectContext(connection);

        // The query is not present on this FE, so the kill is forwarded; the remote FE returns an unexpected error.
        ConnectContext ctx = kill(UUIDUtil.genUUID().toString(), true);
        Assertions.assertEquals(QueryState.MysqlStateType.ERR, ctx.getState().getStateType());
        Assertions.assertEquals("Failed to connect to fe 127.0.0.1:9020 due to Unknown error x",
                ctx.getState().getErrorMessage());

        ExecuteEnv.getInstance().getScheduler().unregisterConnection(ctx1);
    }

    @Test
    public void testKillStmtWithCustomQueryId(@Mocked StreamConnection connection) throws Exception {
        // test killing query successfully
        ConnectContext ctx1 = prepareConnectContext(connection);
        ctx1.getSessionVariable().setCustomQueryId("a_custom_query_id");

        Assertions.assertFalse(ctx1.isKilled());
        ConnectContext ctx = kill("a_custom_query_id", false);
        // isKilled is set
        Assertions.assertTrue(ctx1.isKilled());
        Assertions.assertEquals(ErrorCode.ERR_QUERY_INTERRUPTED, ctx1.getState().getErrorCode());
        Assertions.assertEquals(QueryState.MysqlStateType.OK, ctx.getState().getStateType());

        ExecuteEnv.getInstance().getScheduler().unregisterConnection(ctx1);
    }

    // One login account impersonating many users (EXECUTE AS EXTERNAL USER): the login name is shared by all of
    // them, so it must not by itself make one user the owner of another's query.
    @Test
    public void testImpersonatedUserCannotKillAnotherImpersonatedUsersQuery(@Mocked StreamConnection connection)
            throws Exception {
        ConnectContext victim = prepareImpersonatingContext(connection, 101, "alice");
        ConnectContext attacker = newImpersonatingContext("bob");

        execute(attacker, "kill query '" + victim.getQueryId().toString() + "'");

        Assertions.assertFalse(victim.isKilled());
        Assertions.assertEquals(QueryState.MysqlStateType.ERR, attacker.getState().getStateType());
        Assertions.assertTrue(attacker.getState().getErrorMessage().contains("OPERATE"),
                attacker.getState().getErrorMessage());

        ExecuteEnv.getInstance().getScheduler().unregisterConnection(victim);
    }

    @Test
    public void testImpersonatedUserCannotKillAnotherImpersonatedUsersConnection(@Mocked StreamConnection connection)
            throws Exception {
        ConnectContext victim = prepareImpersonatingContext(connection, 102, "alice");
        ConnectContext attacker = newImpersonatingContext("bob");

        execute(attacker, "kill 102");

        Assertions.assertFalse(victim.isKilled());
        Assertions.assertEquals(QueryState.MysqlStateType.ERR, attacker.getState().getStateType());
        Assertions.assertTrue(attacker.getState().getErrorMessage().contains("OPERATE"),
                attacker.getState().getErrorMessage());

        ExecuteEnv.getInstance().getScheduler().unregisterConnection(victim);
    }

    // sr-fork-review E N-1 (decided 2026-11-29): a connection of the login account that runs as the login account
    // itself may cancel the statements of that login account, as a driver's Statement.cancel() does from a fresh
    // connection without EXECUTE AS. Only KILL QUERY is relaxed; KILL of a connection keeps the stricter owner rule.
    @Test
    public void testLoginAccountCancelsImpersonatedQuery(@Mocked StreamConnection connection) {
        Assertions.assertAll(IntStream.range(0, 3).mapToObj(form -> (Executable) () -> {
            ConnectContext victim = prepareImpersonatingContext(connection, 110 + form, "alice");
            try {
                String sql = killQuery(victim, form);
                ConnectContext canceller = newLoginAccountContext("svc");
                execute(canceller, sql);
                Assertions.assertTrue(victim.isKilled(), sql);
                Assertions.assertEquals(QueryState.MysqlStateType.OK, canceller.getState().getStateType(), sql);
            } finally {
                ExecuteEnv.getInstance().getScheduler().unregisterConnection(victim);
            }
        }));
    }

    /** KILL QUERY forwarded by a follower runs on the proxy context of the target. */
    private void executeThroughProxy(ConnectContext canceller, ConnectContext victim, String sql) throws Exception {
        ExecuteEnv.getInstance().getScheduler().unregisterConnection(victim);
        ProxyContextManager.getInstance().addContext("follower_host", victim.getConnectionId(), victim);
        canceller.setProxyHostName("follower_host");
        try {
            canceller.setForwardTimes(1);
            canceller.setThreadLocalInfo();
            StatementBase statement = UtFrameUtils.parseStmtWithNewParser(sql, canceller);
            StmtExecutor executor = new StmtExecutor(canceller, statement);
            executor.setProxy();
            executor.execute();
        } finally {
            connectContext.setThreadLocalInfo();
            ProxyContextManager.getInstance().remove("follower_host", victim.getConnectionId());
        }
    }

    @Test
    public void testKillQueryThroughProxy(@Mocked StreamConnection connection) throws Exception {
        ConnectContext victim = prepareImpersonatingContext(connection, 150, "alice");
        ConnectContext canceller = newLoginAccountContext("svc");
        executeThroughProxy(canceller, victim, "kill query 150");
        Assertions.assertTrue(victim.isKilled());

        ConnectContext other = prepareImpersonatingContext(connection, 151, "alice");
        ConnectContext impersonating = newImpersonatingContext("bob");
        executeThroughProxy(impersonating, other, "kill query 151");
        assertDenied(other, impersonating);
    }

    @Test
    public void testKillOfATargetWithAPendingForwardIsDecidedByTheLeader(@Mocked StreamConnection connection)
            throws Exception {
        // the target waits for a statement forwarded to the leader: the KILL is forwarded too, and the owner rule
        // runs there on the proxy context (see the proxy tests); nothing is killed here
        boolean[] forwarded = {false};
        new MockUp<LeaderOpExecutor>() {
            @Mock
            public void execute() {
                forwarded[0] = true;
            }
        };
        ConnectContext victim = prepareImpersonatingContext(connection, 160, "alice");
        victim.incPendingForwardRequest();
        try {
            execute(newImpersonatingContext("bob"), "kill query 160");
            Assertions.assertTrue(forwarded[0]);
            Assertions.assertFalse(victim.isKilled());
        } finally {
            victim.decPendingForwardRequest();
            ExecuteEnv.getInstance().getScheduler().unregisterConnection(victim);
        }
    }

    /** The KILL QUERY forms: 0 by query id, 1 by connection id, 2 by custom query id (set on the victim). */
    private static String killQuery(ConnectContext victim, int form) {
        if (form == 1) {
            return "kill query " + victim.getConnectionId();
        }
        if (form == 2) {
            String custom = "custom_" + victim.getConnectionId();
            victim.getSessionVariable().setCustomQueryId(custom);
            return "kill query '" + custom + "'";
        }
        return "kill query '" + victim.getQueryId() + "'";
    }

    @Test
    public void testLoginAccountCannotKillImpersonatedConnection(@Mocked StreamConnection connection)
            throws Exception {
        ConnectContext victim = prepareImpersonatingContext(connection, 120, "alice");
        ConnectContext canceller = newLoginAccountContext("svc");

        execute(canceller, "kill 120");

        assertDenied(victim, canceller);
        ExecuteEnv.getInstance().getScheduler().unregisterConnection(victim);
    }

    @Test
    public void testLoginAccountCannotKillImpersonatedConnectionThroughProxy(@Mocked StreamConnection connection)
            throws Exception {
        // a KILL forwarded by a follower runs as a query kill on the target (killConnection is false there): the
        // owner rule still follows the statement, which kills a connection
        ConnectContext victim = prepareImpersonatingContext(connection, 121, "alice");
        ConnectContext canceller = newLoginAccountContext("svc");
        executeThroughProxy(canceller, victim, "kill 121");
        assertDenied(victim, canceller);
    }

    @Test
    public void testImpersonatingSessionCannotCancelThroughTheLoginAccount(@Mocked StreamConnection connection) {
        // the canceller has the same login account but runs as another user (EXECUTE AS EXTERNAL USER bob, the
        // plugin's form, or a native EXECUTE AS): it is not the login account, every KILL QUERY form is refused
        int[] id = {130};
        Assertions.assertAll(Stream.of(true, false).flatMap(external -> IntStream.range(0, 3)
                .mapToObj(form -> (Executable) () -> {
                    ConnectContext canceller = external ? newImpersonatingContext("bob")
                            : newNativeImpersonatingContext("bob");
                    ConnectContext victim = prepareImpersonatingContext(connection, id[0]++, "alice");
                    try {
                        String sql = killQuery(victim, form);
                        execute(canceller, sql);
                        Assertions.assertFalse(victim.isKilled(), sql);
                        Assertions.assertTrue(canceller.getState().getErrorMessage().contains("OPERATE"),
                                sql + ": " + canceller.getState().getErrorMessage());
                    } finally {
                        ExecuteEnv.getInstance().getScheduler().unregisterConnection(victim);
                    }
                })));
    }

    @Test
    public void testAnotherLoginAccountCannotCancel(@Mocked StreamConnection connection) throws Exception {
        ConnectContext victim = prepareImpersonatingContext(connection, 140, "alice");
        ConnectContext canceller = newLoginAccountContext("svc2");

        execute(canceller, "kill query 140");

        assertDenied(victim, canceller);
        ExecuteEnv.getInstance().getScheduler().unregisterConnection(victim);
    }

    private static void assertDenied(ConnectContext victim, ConnectContext canceller) {
        Assertions.assertFalse(victim.isKilled());
        Assertions.assertEquals(QueryState.MysqlStateType.ERR, canceller.getState().getStateType());
        Assertions.assertTrue(canceller.getState().getErrorMessage().contains("OPERATE"),
                canceller.getState().getErrorMessage());
    }

    /** A connection of the login account that has not run EXECUTE AS (the identity is the login account). */
    private ConnectContext newLoginAccountContext(String login) {
        ConnectContext ctx = new ConnectContext();
        ctx.setGlobalStateMgr(GlobalStateMgr.getCurrentState());
        ctx.setQualifiedUser(login);
        ctx.setCurrentUserIdentity(UserIdentity.createEphemeralUserIdent(login, "%"));
        ctx.setCurrentRoleIds(new HashSet<>());
        ctx.setQueryId(UUIDUtil.genUUID());
        return ctx;
    }

    /** Login account svc after a native EXECUTE AS: the identity is a catalog user, not ephemeral. */
    private ConnectContext newNativeImpersonatingContext(String user) {
        ConnectContext ctx = new ConnectContext();
        ctx.setGlobalStateMgr(GlobalStateMgr.getCurrentState());
        ctx.setQualifiedUser("svc");
        ctx.setCurrentUserIdentity(new UserIdentity(user, "%"));
        ctx.setCurrentRoleIds(new HashSet<>());
        ctx.setQueryId(UUIDUtil.genUUID());
        return ctx;
    }

    @Test
    public void testImpersonatedUserKillsOwnQueryInAnotherSession(@Mocked StreamConnection connection)
            throws Exception {
        ConnectContext victim = prepareImpersonatingContext(connection, 104, "alice");
        ConnectContext sameUser = newImpersonatingContext("alice");

        execute(sameUser, "kill query '" + victim.getQueryId().toString() + "'");

        Assertions.assertTrue(victim.isKilled());
        Assertions.assertEquals(QueryState.MysqlStateType.OK, sameUser.getState().getStateType());

        ExecuteEnv.getInstance().getScheduler().unregisterConnection(victim);
    }

    private ConnectContext prepareImpersonatingContext(StreamConnection connection, int connectionId, String user) {
        ConnectContext victim = new ConnectContext(connection) {
            @Override
            public void kill(boolean killConnection, String cancelledMessage) {
                super.isKilled = true;
            }
        };
        impersonate(victim, user);
        victim.setConnectionId(connectionId);
        victim.setQueryId(UUIDUtil.genUUID());
        ExecuteEnv.getInstance().getScheduler().registerConnection(victim);
        return victim;
    }

    private ConnectContext newImpersonatingContext(String user) {
        ConnectContext ctx = new ConnectContext();
        impersonate(ctx, user);
        ctx.setQueryId(UUIDUtil.genUUID());
        return ctx;
    }

    private void impersonate(ConnectContext ctx, String user) {
        UserIdentity identity = UserIdentity.createEphemeralUserIdent(user, "%");
        ctx.setGlobalStateMgr(GlobalStateMgr.getCurrentState());
        ctx.setQualifiedUser("svc");
        ctx.setCurrentUserIdentity(identity);
        ctx.setCurrentRoleIds(new HashSet<>());
    }

    private void execute(ConnectContext ctx, String sql) throws Exception {
        ctx.setForwardTimes(1);
        ctx.setThreadLocalInfo();
        try {
            StatementBase statement = UtFrameUtils.parseStmtWithNewParser(sql, ctx);
            new StmtExecutor(ctx, statement).execute();
        } finally {
            connectContext.setThreadLocalInfo();
        }
    }

    private ConnectContext prepareConnectContext(StreamConnection connection) {
        ConnectContext ctx1 = new ConnectContext(connection) {
            @Override
            public void kill(boolean killConnection, String cancelledMessage) {
                super.isKilled = true;
            }
        };
        ctx1.setCurrentUserIdentity(UserIdentity.ROOT);
        ctx1.setQualifiedUser("root");
        ctx1.setGlobalStateMgr(GlobalStateMgr.getCurrentState());
        ctx1.setConnectionId(1);
        ctx1.setQueryId(UUIDUtil.genUUID());

        ExecuteEnv.getInstance().getScheduler().registerConnection(ctx1);
        return ctx1;
    }

    private ConnectContext kill(String queryId, boolean forward) throws Exception {
        ConnectContext ctx = starRocksAssert.getCtx();
        // reset state
        ctx.getState().reset();
        ctx.setForwardTimes(0);
        if (!forward) {
            ctx.setForwardTimes(1);
        }
        StatementBase killStatement =
                UtFrameUtils.parseStmtWithNewParser("kill query '" + queryId + "'", ctx);
        StmtExecutor stmtExecutor = new StmtExecutor(starRocksAssert.getCtx(), killStatement);
        stmtExecutor.execute();
        return ctx;
    }
}
