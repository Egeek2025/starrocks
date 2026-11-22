// Copyright 2026 OneData. Licensed under the Apache License, Version 2.0.

package com.onedata.sr.collector;

import com.onedata.runtime.v1.CancelRequest;
import com.onedata.runtime.v1.CancelResponse;
import com.onedata.runtime.v1.CloseSessionRequest;
import com.onedata.runtime.v1.CloseSessionResponse;
import com.onedata.runtime.v1.Column;
import com.onedata.runtime.v1.ExecuteEvent;
import com.onedata.runtime.v1.ExecuteRequest;
import com.onedata.runtime.v1.GetProfileRequest;
import com.onedata.runtime.v1.OpenSessionRequest;
import com.onedata.runtime.v1.OpenSessionResponse;
import com.onedata.runtime.v1.ProfileSummary;
import com.onedata.runtime.v1.Progress;
import com.onedata.runtime.v1.State;
import com.onedata.runtime.v1.Terminal;
import io.grpc.Status;
import io.grpc.stub.ServerCallStreamObserver;
import io.grpc.stub.StreamObserver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

/**
 * The od execution entry (C1, SR1) against a fake FE. The fake replays the packets the FE really wrote in K0a
 * (src/test/resources/k0a) and answers with the texts K0a/K0b captured (IMPERSONATE refusal, directory guard, D1213),
 * so the rules of {@link OdExecService} are checked without an FE. Revert items of plan-audit/toggle-fixes-k.py:
 * K19 Cancel, K20 the type_name fallback, K21 (BatchLimits) the batch limits, K22 od.exec.max_sessions, K23 the idle
 * timeout, K24 od.exec.max_running_statements, K25 D1213 refusal = PERMISSION_DENIED, K27 one statement at a time,
 * K28 EXECUTE AS refusal = PERMISSION_DENIED, K29 unknown session = NOT_FOUND, K30 best-effort Cancel with the real
 * result (R1-1); SR2: K46 a Progress only when the sample changed, K47 Registered before any Progress, K48 GetProfile
 * only after the Terminal; SR2 r1: K55 the end of the stream does not reach the collector (R2-1); V1: K60 GetProfile
 * answers available with no operators (10.11). The fake's samples
 * and profile are stand-ins (no running profile was captured in K0); the
 * field list (audit-b12 10.5) checks them on the FE.
 */
public class OdExecServiceTest {

    // texts captured in K0a (out/denied.txt) and K0b (out/k0b-ghost.txt, S11), unchanged
    static final String IMPERSONATE_DENIED = "Access denied; you need (at least one of) the IMPERSONATE privilege(s) on "
            + "USER k0_denied for this operation. Please ask the admin to grant permission(s) or try activating "
            + "existing roles using <set [default] role>. Current role(s): NONE. Inactivated role(s): NONE.";
    static final String DIRECTORY_REFUSED = "EXECUTE AS EXTERNAL USER refused: user 'od_ghost_zz' was not found in "
            + "any LDAP security integration of authentication_chain";
    static final String SA_ABSENT = "od service account od_ghost_sa_zz, security integration od_ipa_ldap (D1213): "
            + "it was not found in the directory";

    static final String SELECT = "select 1 as a, 'x' as b, 1.5 as c";
    static final String SHOW = "show processlist";
    static final String SLOW = "select sleep(10)";
    /** R1-1: the FE parses and plans for a while before an executor (with a coordinator) exists. */
    static final String LATE_EXECUTOR = "select sleep(10) /* late executor */";
    /** R1-1: a statement the FE cannot cancel (no coordinator, like most DDL): it commits whatever happens. */
    static final String UNCANCELLABLE = "insert into k0db.k0_dml values (1), (2)";

    // ------------------------------------------------------------------------------------------------ fake FE

    static final class FakeSession implements FeBackend.Session {
        final int id;
        volatile Runnable onChannelClose;
        volatile CountDownLatch release = new CountDownLatch(1);
        volatile boolean killed;
        /** The kill text of a cancel that took effect (the FE puts it into the statement's error, SR1 T4). */
        volatile String killMessage;
        /** Whether a kill(false) now reaches an executor: false until the fake has "planned" the statement. */
        volatile boolean executorReady = true;
        /** ctx.getQueryId(): the FE gives every statement a new one when it starts it. */
        volatile String queryId = "01a1fe6c-8c5e-72f0-aa49-4a603537e2f0";

        FakeSession(int id) {
            this.id = id;
        }

        @Override
        public long connectionId() {
            return id;
        }

        @Override
        public double directoryLookupMs() {
            return 1.5;
        }

        @Override
        public void setOnChannelClose(Runnable r) {
            onChannelClose = r;
        }

        @Override
        public String feSessionId() {
            return "fe-session-" + id;
        }
    }

    static final class FakeFe implements FeBackend {
        final List<String> statements = new CopyOnWriteArrayList<>();
        final List<String> cancels = new CopyOnWriteArrayList<>();
        final AtomicInteger opens = new AtomicInteger();
        final AtomicInteger closes = new AtomicInteger();
        final Map<String, String> errors = new ConcurrentHashMap<>();
        volatile Supplier<RuntimeException> openFailure;
        volatile List<FeInternals.ColumnType> types = List.of();
        volatile FakeSession last;
        final CountDownLatch slowStarted = new CountDownLatch(1);
        /** Released by the test: the late executor appears, or the uncancellable statement ends. */
        final CountDownLatch planned = new CountDownLatch(1);
        final AtomicInteger cancelAttempts = new AtomicInteger();
        final AtomicInteger statementIds = new AtomicInteger();
        /** SR2: the samples the fake gives one after the other (the last one again when they run out). */
        final ConcurrentLinkedQueue<RuntimeSample> samples = new ConcurrentLinkedQueue<>();
        volatile RuntimeSample lastSample;
        final AtomicInteger sampleCalls = new AtomicInteger();
        volatile ProfileDigest anyProfile;

        @Override
        public FeBackend.Session open(String serviceUser, String remoteHost) {
            Supplier<RuntimeException> f = openFailure;
            if (f != null) {
                throw f.get();
            }
            FakeSession s = new FakeSession(opens.incrementAndGet());
            last = s;
            return s;
        }

        @Override
        public FeInternals.StatementState run(FeBackend.Session session, String sql, String customQueryId,
                                              int queryTimeoutS, FeInternals.PacketSink sink) throws Exception {
            FakeSession s = (FakeSession) session;
            s.queryId = String.format("01a1fe6c-8c5e-72f0-aa49-%012d", statementIds.incrementAndGet());
            FeInternals.StatementState st = runAs(s, sql, sink);
            // as FeInternals.run: the StarRocks query id of the statement
            return new FeInternals.StatementState(st.error, st.timeout, st.killed, st.errorCode, st.errorMessage,
                    st.affectedRows, s.queryId, st.catalog, st.database);
        }

        private FeInternals.StatementState runAs(FakeSession s, String sql, FeInternals.PacketSink sink)
                throws Exception {
            statements.add(sql);
            String error = errors.get(sql);
            if (error != null) {
                return state(true, false, null, error);
            }
            if (SELECT.equals(sql)) {
                replay("select.packets", sink);
            } else if (SHOW.equals(sql)) {
                replay("show-processlist.packets", sink);
            } else if (SLOW.equals(sql)) {
                slowStarted.countDown();
                s.release.await(20, TimeUnit.SECONDS);
                if (s.killed) {
                    return state(true, true, null, null);
                }
            } else if (LATE_EXECUTOR.equals(sql)) {
                s.executorReady = false;
                slowStarted.countDown();
                planned.await(20, TimeUnit.SECONDS);
                s.executorReady = true;         // from now on a kill(false) cancels the coordinator
                s.release.await(20, TimeUnit.SECONDS);
                if (s.killMessage != null) {
                    // as the real FE: not "killed" (kill(false) does not set it), the kill text is the error
                    return state(true, false, null, s.killMessage);
                }
            } else if (UNCANCELLABLE.equals(sql)) {
                s.executorReady = false;        // never cancellable
                slowStarted.countDown();
                planned.await(20, TimeUnit.SECONDS);
                return new FeInternals.StatementState(false, false, false, null, null, 2, "", "default_catalog",
                        "k0db");
            }
            return state(false, false, null, null);
        }

        private static void replay(String sample, FeInternals.PacketSink sink) throws Exception {
            for (ByteBuffer p : MysqlPacketsK0aSamplesTest.packets(sample)) {
                sink.onPacket(p);
            }
        }

        private static FeInternals.StatementState state(boolean error, boolean killed, String code, String message) {
            return new FeInternals.StatementState(error, false, killed, code, message, 0, "", "default_catalog",
                    "k0db");
        }

        @Override
        public String currentQueryId(FeBackend.Session session) {
            return ((FakeSession) session).queryId;
        }

        @Override
        public RuntimeSample sample(String odQueryId) {
            sampleCalls.incrementAndGet();
            RuntimeSample next = samples.poll();
            if (next != null) {
                lastSample = next;
            }
            return lastSample;
        }

        @Override
        public ProfileDigest profile(String srQueryId) {
            return anyProfile;
        }

        @Override
        public String redactCredentials(String text) {
            return text;
        }

        @Override
        public String authorizedUser(FeBackend.Session session) {
            return "'od_ops_user'@'%'";
        }

        @Override
        public void cancel(FeBackend.Session session, String message) {
            FakeSession s = (FakeSession) session;
            cancelAttempts.incrementAndGet();
            if (!s.executorReady) {
                return;     // ConnectContext.kill(false) with no executor (or no coordinator) does nothing
            }
            if (s.killed) {
                return;     // already cancelled: a later retry changes nothing
            }
            cancels.add(message);
            s.killed = true;
            s.killMessage = message;
            s.release.countDown();
        }

        @Override
        public void close(FeBackend.Session session) {
            closes.incrementAndGet();
        }

        @Override
        public List<FeInternals.ColumnType> outputTypes(FeBackend.Session session) {
            return types;
        }

        @Override
        public String feHost() {
            return "172.19.0.1";
        }

        @Override
        public String serverVersionText() {
            return ServerVersion.UNKNOWN;
        }
    }

    // ------------------------------------------------------------------------------------------ fake observers

    static final class Unary<T> implements StreamObserver<T> {
        final CountDownLatch done = new CountDownLatch(1);
        volatile T value;
        volatile Throwable error;

        @Override
        public void onNext(T v) {
            value = v;
        }

        @Override
        public void onError(Throwable t) {
            error = t;
            done.countDown();
        }

        @Override
        public void onCompleted() {
            done.countDown();
        }

        T await() throws InterruptedException {
            Assertions.assertTrue(done.await(20, TimeUnit.SECONDS), "no answer");
            Assertions.assertNull(error, () -> "unexpected error " + error);
            return value;
        }

        Status.Code awaitError() throws InterruptedException {
            Assertions.assertTrue(done.await(20, TimeUnit.SECONDS), "no answer");
            Assertions.assertNotNull(error, "an error was expected, got " + value);
            return Status.fromThrowable(error).getCode();
        }

        String description() {
            return Status.fromThrowable(error).getDescription();
        }
    }

    static final class Events extends ServerCallStreamObserver<ExecuteEvent> {
        final List<ExecuteEvent> events = new CopyOnWriteArrayList<>();
        final CountDownLatch done = new CountDownLatch(1);
        volatile Throwable error;
        volatile Runnable onCancel;

        @Override
        public boolean isCancelled() {
            return false;
        }

        @Override
        public void setOnCancelHandler(Runnable r) {
            onCancel = r;
        }

        @Override
        public void setCompression(String c) {
        }

        @Override
        public boolean isReady() {
            return true;
        }

        @Override
        public void setOnReadyHandler(Runnable r) {
        }

        @Override
        public void disableAutoInboundFlowControl() {
        }

        @Override
        public void request(int n) {
        }

        @Override
        public void setMessageCompression(boolean b) {
        }

        @Override
        public void onNext(ExecuteEvent e) {
            events.add(e);
        }

        @Override
        public void onError(Throwable t) {
            error = t;
            done.countDown();
        }

        @Override
        public void onCompleted() {
            done.countDown();
        }

        Terminal awaitTerminal() throws InterruptedException {
            Assertions.assertTrue(done.await(20, TimeUnit.SECONDS), "the stream did not end");
            Assertions.assertNull(error, () -> "unexpected error " + error);
            ExecuteEvent last = events.get(events.size() - 1);
            Assertions.assertTrue(last.hasTerminal(), "the last event is the Terminal");
            return last.getTerminal();
        }

        Status.Code awaitError() throws InterruptedException {
            Assertions.assertTrue(done.await(20, TimeUnit.SECONDS), "the stream did not end");
            Assertions.assertNotNull(error, "an error was expected");
            return Status.fromThrowable(error).getCode();
        }
    }

    // --------------------------------------------------------------------------------------------------- setup

    private final ExecutorService pool = Executors.newCachedThreadPool();
    private final ScheduledExecutorService canceller = Executors.newSingleThreadScheduledExecutor();
    private final ScheduledExecutorService sampler = Executors.newScheduledThreadPool(2);
    private final FakeFe fe = new FakeFe();
    private final AtomicLong now = new AtomicLong(1_000_000L);

    @AfterEach
    public void tearDown() {
        pool.shutdownNow();
        canceller.shutdownNow();
        sampler.shutdownNow();
    }

    private static CollectorConfig config(String... kv) {
        Map<String, String> m = new HashMap<>();
        m.put(CollectorConfig.PORT, "9070");
        m.put(CollectorConfig.TOKEN_FILE, "/opt/starrocks/fe/conf/od-exec.token");
        m.put(CollectorConfig.SERVICE_USER, "onedata-sr");
        m.put(CollectorConfig.CLUSTER_ID, "onedata-dev");
        for (int i = 0; i < kv.length; i += 2) {
            m.put(kv[i], kv[i + 1]);
        }
        return CollectorConfig.parse(m);
    }

    private OdExecService service(String... kv) {
        // opens run on the calling thread (deterministic), statements on real threads; Kafka off
        CollectorConfig c = config(kv);
        return new OdExecService(c, fe, pool, Runnable::run, now::get, canceller, sampler,
                new RuntimeCollector(c, fe.feHost(), fe, null, canceller, now::get));
    }

    private static OpenSessionRequest openRequest(String user) {
        return OpenSessionRequest.newBuilder().setUser(user).setClientVersion(1).setDatabase("k0db")
                .setKyuubiSessionId("kyuubi-1").build();
    }

    private static String open(OdExecService s, String user) throws InterruptedException {
        Unary<OpenSessionResponse> r = new Unary<>();
        s.openSession(openRequest(user), r);
        return r.await().getSessionId();
    }

    private static Events execute(OdExecService s, String session, String sql, String queryId) {
        Events e = new Events();
        s.execute(ExecuteRequest.newBuilder().setSessionId(session).setSql(sql).setQueryId(queryId).build(), e);
        return e;
    }

    // ---------------------------------------------------------------------------------------------- OpenSession

    @Test
    public void testOpenImpersonatesThroughTheFeStatementPath() throws InterruptedException {
        OdExecService s = service();
        Unary<OpenSessionResponse> r = new Unary<>();
        s.openSession(openRequest("od_ops_user"), r);
        OpenSessionResponse resp = r.await();
        Assertions.assertEquals(List.of("EXECUTE AS EXTERNAL USER `od_ops_user` WITH NO REVERT", "USE `k0db`"),
                fe.statements);
        Assertions.assertEquals(OdExecProtocol.VERSION, resp.getServerVersion());
        Assertions.assertEquals("StarRocks", resp.getServerName());
        Assertions.assertEquals(ServerVersion.UNKNOWN, resp.getServerVersionText());
        Assertions.assertEquals(22_200_000L, resp.getIdleTimeoutMs());
        Assertions.assertEquals("172.19.0.1", resp.getFeHost());
        Assertions.assertEquals(1, s.sessionCount());
    }

    @Test
    public void testAnImpersonationRefusalIsPermissionDeniedWithTheFeText() throws InterruptedException {
        // K28; D1214 measures the same path in the field with a target outside the policy (onedata-ops)
        OdExecService s = service(CollectorConfig.MAX_SESSIONS, "1");
        fe.errors.put("EXECUTE AS EXTERNAL USER `k0_denied` WITH NO REVERT", IMPERSONATE_DENIED);
        fe.errors.put("EXECUTE AS EXTERNAL USER `od_ghost_zz` WITH NO REVERT", DIRECTORY_REFUSED);
        Unary<OpenSessionResponse> r = new Unary<>();
        s.openSession(openRequest("k0_denied"), r);
        Assertions.assertEquals(Status.Code.PERMISSION_DENIED, r.awaitError());
        Assertions.assertEquals(IMPERSONATE_DENIED, r.description());
        r = new Unary<>();
        s.openSession(openRequest("od_ghost_zz"), r);
        Assertions.assertEquals(Status.Code.PERMISSION_DENIED, r.awaitError());
        Assertions.assertEquals(DIRECTORY_REFUSED, r.description());
        // both FE sessions closed again, the one session slot free: the next open works
        Assertions.assertEquals(2, fe.closes.get());
        Assertions.assertEquals(0, s.sessionCount());
        open(s, "od_ops_user");
    }

    @Test
    public void testTheServiceAccountOutsideTheDirectoryIsPermissionDenied() throws InterruptedException {
        // K25, D1213: the text is the one K0b S11 got from the real FE
        OdExecService s = service();
        fe.openFailure = () -> new ServiceAccountCheck.Refused(SA_ABSENT);
        Unary<OpenSessionResponse> r = new Unary<>();
        s.openSession(openRequest("od_ops_user"), r);
        Assertions.assertEquals(Status.Code.PERMISSION_DENIED, r.awaitError());
        Assertions.assertEquals(SA_ABSENT, r.description());
        fe.openFailure = () -> new ServiceAccountCheck.Unavailable("od service account onedata-sr, security "
                + "integration od_ipa_ldap (D1213): the directory could not be asked (CommunicationException); retry "
                + "later");
        r = new Unary<>();
        s.openSession(openRequest("od_ops_user"), r);
        Assertions.assertEquals(Status.Code.UNAVAILABLE, r.awaitError());
        Assertions.assertTrue(r.description().contains("retry later"), r.description());
        Assertions.assertTrue(fe.statements.isEmpty(), "no statement without a service account session");
    }

    @Test
    public void testOpenSessionChecks() throws InterruptedException {
        OdExecService s = service();
        Unary<OpenSessionResponse> r = new Unary<>();
        s.openSession(openRequest("od_x_a`@`h` with no revert; select 1; -- "), r);
        Assertions.assertEquals(Status.Code.INVALID_ARGUMENT, r.awaitError());
        r = new Unary<>();
        s.openSession(openRequest("od_ops_user").toBuilder().setClientVersion(2).build(), r);
        Assertions.assertEquals(Status.Code.FAILED_PRECONDITION, r.awaitError());
        Assertions.assertEquals(0, fe.opens.get(), "refused before the FE is touched");
    }

    @Test
    public void testTheSessionLimit() throws InterruptedException {
        // K22
        OdExecService s = service(CollectorConfig.MAX_SESSIONS, "2");
        String a = open(s, "od_ops_user");
        open(s, "od_ops_user");
        Unary<OpenSessionResponse> r = new Unary<>();
        s.openSession(openRequest("od_ops_user"), r);
        Assertions.assertEquals(Status.Code.RESOURCE_EXHAUSTED, r.awaitError());
        Assertions.assertEquals(2, fe.opens.get(), "the third open never reached the FE");
        Unary<CloseSessionResponse> c = new Unary<>();
        s.closeSession(CloseSessionRequest.newBuilder().setSessionId(a).build(), c);
        c.await();
        open(s, "od_ops_user");
    }

    // -------------------------------------------------------------------------------------------------- Execute

    @Test
    public void testASelectReplaysTheK0aResult() throws InterruptedException {
        OdExecService s = service();
        fe.types = List.of(new FeInternals.ColumnType("tinyint(4)", 0, 0), new FeInternals.ColumnType("varchar", 0, 0),
                new FeInternals.ColumnType("decimal(2, 1)", 2, 1));
        String id = open(s, "od_ops_user");
        Events e = execute(s, id, SELECT, "q-1");
        Terminal t = e.awaitTerminal();
        Assertions.assertEquals(State.SUCCEEDED, t.getState());
        Assertions.assertEquals("default_catalog", t.getCurrentCatalog());
        Assertions.assertEquals("k0db", t.getCurrentDatabase());
        Assertions.assertEquals(100.0, t.getFinalProgress().getPercent());
        List<ExecuteEvent> ev = e.events;
        Assertions.assertTrue(ev.get(0).hasRegistered(), "Registered first");
        Assertions.assertEquals("'od_ops_user'@'%'", ev.get(0).getRegistered().getAuthorizedUser());
        Assertions.assertTrue(ev.get(1).hasResultMeta());
        List<Column> cols = ev.get(1).getResultMeta().getColumnsList();
        Assertions.assertEquals("decimal(2, 1)", cols.get(2).getTypeName());
        Assertions.assertEquals(246, cols.get(2).getMysqlType());
        Assertions.assertEquals(2, cols.get(2).getPrecision());
        Assertions.assertTrue(ev.get(2).hasRowBatch());
        Assertions.assertEquals("1.5", ev.get(2).getRowBatch().getRows(0).getCells(2).getText().toStringUtf8());
        for (int i = 0; i < ev.size(); i++) {
            Assertions.assertEquals(i + 1, ev.get(i).getSeq());
        }
        Assertions.assertTrue(fe.statements.contains(SELECT));
    }

    @Test
    public void testShowColumnsGetATypeName() throws InterruptedException {
        // K20, K0b F4: no analyzed type for SHOW, so the names come from the column definitions of the K0a capture
        OdExecService s = service();
        String id = open(s, "od_ops_user");
        Events e = execute(s, id, SHOW, "q-2");
        Assertions.assertEquals(State.SUCCEEDED, e.awaitTerminal().getState());
        List<Column> cols = e.events.get(1).getResultMeta().getColumnsList();
        Assertions.assertEquals(15, cols.size());
        Assertions.assertEquals("varchar", cols.get(0).getTypeName());
        Assertions.assertEquals("bigint", cols.get(1).getTypeName());
        Assertions.assertEquals("int", cols.get(7).getTypeName());
        for (Column c : cols) {
            Assertions.assertFalse(c.getTypeName().isEmpty(), c.getName());
        }
    }

    @Test
    public void testAnUnknownSessionIsNotFound() throws InterruptedException {
        // K29: also what the engine sees after an FE restart (K0b S7)
        OdExecService s = service();
        Assertions.assertEquals(Status.Code.NOT_FOUND, execute(s, "no-such-session", SELECT, "q").awaitError());
        Unary<CancelResponse> c = new Unary<>();
        s.cancel(CancelRequest.newBuilder().setSessionId("no-such-session").setQueryId("q").build(), c);
        Assertions.assertEquals(Status.Code.NOT_FOUND, c.awaitError());
        // closing an unknown session is not an error
        Unary<CloseSessionResponse> cl = new Unary<>();
        s.closeSession(CloseSessionRequest.newBuilder().setSessionId("no-such-session").build(), cl);
        cl.await();
    }

    @Test
    public void testBatchLimitsAboveTheServerAreRefused() throws InterruptedException {
        OdExecService s = service(CollectorConfig.MAX_BATCH_ROWS, "100");
        String id = open(s, "od_ops_user");
        Events e = new Events();
        s.execute(ExecuteRequest.newBuilder().setSessionId(id).setSql(SELECT).setQueryId("q").setMaxBatchRows(101)
                .build(), e);
        Assertions.assertEquals(Status.Code.INVALID_ARGUMENT, e.awaitError());
        Assertions.assertFalse(fe.statements.contains(SELECT), "not run");
        // the session is still usable
        Assertions.assertEquals(State.SUCCEEDED, execute(s, id, SELECT, "q2").awaitTerminal().getState());
    }

    @Test
    public void testOneStatementAtATime() throws InterruptedException {
        // K27
        OdExecService s = service();
        String id = open(s, "od_ops_user");
        Events slow = execute(s, id, SLOW, "q-slow");
        Assertions.assertTrue(fe.slowStarted.await(20, TimeUnit.SECONDS));
        Assertions.assertEquals(Status.Code.FAILED_PRECONDITION, execute(s, id, SELECT, "q-2").awaitError());
        cancel(s, id, "q-slow");
        Assertions.assertEquals(State.CANCELED, slow.awaitTerminal().getState());
    }

    @Test
    public void testTheRunningStatementsLimit() throws InterruptedException {
        // K24
        OdExecService s = service(CollectorConfig.MAX_RUNNING_STATEMENTS, "1");
        String a = open(s, "od_ops_user");
        String b = open(s, "od_ops_user");
        Events slow = execute(s, a, SLOW, "q-slow");
        Assertions.assertTrue(fe.slowStarted.await(20, TimeUnit.SECONDS));
        Assertions.assertEquals(Status.Code.RESOURCE_EXHAUSTED, execute(s, b, SELECT, "q-b").awaitError());
        cancel(s, a, "q-slow");
        slow.awaitTerminal();
        Assertions.assertEquals(State.SUCCEEDED, execute(s, b, SELECT, "q-b2").awaitTerminal().getState());
    }

    @Test
    public void testAReservedVariableIsNotRun() throws InterruptedException {
        OdExecService s = service();
        String id = open(s, "od_ops_user");
        Terminal t = execute(s, id, "set custom_query_id = 'x'", "q").awaitTerminal();
        Assertions.assertEquals(State.FAILED, t.getState());
        Assertions.assertEquals("OD_RESERVED_VARIABLE", t.getErrorCode());
        Assertions.assertFalse(fe.statements.contains("set custom_query_id = 'x'"));
    }

    // --------------------------------------------------------------------------------------------------- Cancel

    private static boolean cancel(OdExecService s, String session, String queryId) throws InterruptedException {
        Unary<CancelResponse> c = new Unary<>();
        s.cancel(CancelRequest.newBuilder().setSessionId(session).setQueryId(queryId).build(), c);
        return c.await().getFound();
    }

    @Test
    public void testCancelStopsTheRunningStatement() throws InterruptedException {
        // K19
        OdExecService s = service();
        String id = open(s, "od_ops_user");
        Events slow = execute(s, id, SLOW, "q-slow");
        Assertions.assertTrue(fe.slowStarted.await(20, TimeUnit.SECONDS));
        Assertions.assertFalse(cancel(s, id, "another-query"), "another query id is not this statement");
        Assertions.assertFalse(cancel(s, id, ""), "an empty query id matches nothing");
        Assertions.assertTrue(fe.cancels.isEmpty());
        Assertions.assertTrue(cancel(s, id, "q-slow"));
        Terminal t = slow.awaitTerminal();
        Assertions.assertEquals(State.CANCELED, t.getState());
        Assertions.assertEquals(1, fe.cancels.size());
        // nothing runs any more: a later cancel finds nothing, the session takes the next statement
        Assertions.assertFalse(cancel(s, id, "q-slow"));
        Assertions.assertEquals(State.SUCCEEDED, execute(s, id, SELECT, "q-3").awaitTerminal().getState());
    }

    @Test
    public void testACancelBeforeTheExecutorExistsStillReachesIt() throws InterruptedException {
        // K30, R1-1 a: the cancel arrives while the FE has no executor to cancel; it is applied again until it lands
        OdExecService s = service();
        String id = open(s, "od_ops_user");
        Events late = execute(s, id, LATE_EXECUTOR, "q-late");
        Assertions.assertTrue(fe.slowStarted.await(20, TimeUnit.SECONDS));
        Assertions.assertTrue(cancel(s, id, "q-late"));
        for (int i = 0; i < 200 && fe.cancelAttempts.get() < 3; i++) {
            Thread.sleep(10);
        }
        Assertions.assertTrue(fe.cancelAttempts.get() >= 3, "the cancel is retried while nothing can be cancelled");
        Assertions.assertTrue(fe.cancels.isEmpty(), "no executor yet");
        fe.planned.countDown();                 // the executor appears: the next retry cancels it
        Terminal t = late.awaitTerminal();
        Assertions.assertEquals(State.CANCELED, t.getState(), "the FE cancelled it: CANCELED is the real result");
        Assertions.assertEquals(1, fe.cancels.size());
        int attempts = fe.cancelAttempts.get();
        Thread.sleep(5 * OdExecService.CANCEL_RETRY_MS);
        Assertions.assertEquals(attempts, fe.cancelAttempts.get(), "no retry after the statement left the FE");
    }

    @Test
    public void testACancelThatCannotTakeEffectReportsTheRealResult() throws InterruptedException {
        // K30, R1-1 b, D1215 ②: the statement committed although a Cancel was asked for: SUCCEEDED, never CANCELED
        OdExecService s = service();
        String id = open(s, "od_ops_user");
        Events ins = execute(s, id, UNCANCELLABLE, "q-insert");
        Assertions.assertTrue(fe.slowStarted.await(20, TimeUnit.SECONDS));
        Assertions.assertTrue(cancel(s, id, "q-insert"));
        for (int i = 0; i < 200 && fe.cancelAttempts.get() < 2; i++) {
            Thread.sleep(10);
        }
        fe.planned.countDown();
        Terminal t = ins.awaitTerminal();
        Assertions.assertEquals(State.SUCCEEDED, t.getState());
        Assertions.assertEquals(2, t.getAffectedRows());
        Assertions.assertTrue(fe.cancels.isEmpty());
        // the session is free for the next statement and nothing is cancelled any more
        int attempts = fe.cancelAttempts.get();
        Assertions.assertEquals(State.SUCCEEDED, execute(s, id, SELECT, "q-next").awaitTerminal().getState());
        Thread.sleep(5 * OdExecService.CANCEL_RETRY_MS);
        Assertions.assertEquals(attempts, fe.cancelAttempts.get());
    }

    @Test
    public void testADroppedStreamCancelsTheStatement() throws InterruptedException {
        // C1 流控: a stream cancelled or dropped by the client = Cancel (kill(false)); nothing more is sent
        OdExecService s = service();
        String id = open(s, "od_ops_user");
        Events slow = execute(s, id, SLOW, "q-slow");
        Assertions.assertTrue(fe.slowStarted.await(20, TimeUnit.SECONDS));
        int before = slow.events.size();
        slow.onCancel.run();
        for (int i = 0; i < 200 && fe.cancels.isEmpty(); i++) {
            Thread.sleep(10);
        }
        Assertions.assertEquals(1, fe.cancels.size());
        // the statement ends; no Terminal is written to a stream the client has left
        for (int i = 0; i < 200 && cancel(s, id, "q-slow"); i++) {
            Thread.sleep(10);
        }
        Assertions.assertEquals(before, slow.events.size());
    }

    // ---------------------------------------------------------------------------------------- session lifecycle

    @Test
    public void testIdleSessionsAreClosed() throws InterruptedException {
        // K23, D1202
        OdExecService s = service(CollectorConfig.IDLE_TIMEOUT_MS, "60000");
        String idle = open(s, "od_ops_user");
        String busy = open(s, "od_ops_user");
        Events slow = execute(s, busy, SLOW, "q-slow");
        Assertions.assertTrue(fe.slowStarted.await(20, TimeUnit.SECONDS));
        now.addAndGet(59_999);
        s.closeIdleSessions();
        Assertions.assertEquals(2, s.sessionCount(), "not idle long enough");
        now.addAndGet(2);
        s.closeIdleSessions();
        Assertions.assertEquals(1, s.sessionCount(), "the idle one is closed, the running one stays");
        Assertions.assertEquals(1, fe.closes.get());
        Assertions.assertEquals(Status.Code.NOT_FOUND, execute(s, idle, SELECT, "q").awaitError());
        cancel(s, busy, "q-slow");
        slow.awaitTerminal();
    }

    @Test
    public void testCloseSessionCancelsAndCloses() throws InterruptedException {
        OdExecService s = service(CollectorConfig.MAX_SESSIONS, "1");
        String id = open(s, "od_ops_user");
        Events slow = execute(s, id, SLOW, "q-slow");
        Assertions.assertTrue(fe.slowStarted.await(20, TimeUnit.SECONDS));
        Unary<CloseSessionResponse> c = new Unary<>();
        s.closeSession(CloseSessionRequest.newBuilder().setSessionId(id).build(), c);
        c.await();
        Assertions.assertEquals(State.CANCELED, slow.awaitTerminal().getState());
        Assertions.assertEquals(1, fe.closes.get());
        Assertions.assertEquals(0, s.sessionCount());
        open(s, "od_ops_user");     // the slot is free again
    }

    @Test
    public void testAChannelClosedByTheFeDropsTheSession() throws InterruptedException {
        // KILL CONNECTION or wait_timeout on the FE side
        OdExecService s = service(CollectorConfig.MAX_SESSIONS, "1");
        Unary<OpenSessionResponse> r = new Unary<>();
        s.openSession(openRequest("od_ops_user"), r);
        String id = r.await().getSessionId();
        Assertions.assertEquals(1, fe.opens.get());
        FakeSession fs = fe.last;
        Assertions.assertNotNull(fs.onChannelClose, "the service registers for the FE's channel close");
        fs.onChannelClose.run();
        Assertions.assertEquals(0, s.sessionCount());
        Assertions.assertEquals(0, fe.closes.get(), "the FE closed it itself");
        Assertions.assertEquals(Status.Code.NOT_FOUND, execute(s, id, SELECT, "q").awaitError());
        open(s, "od_ops_user");
    }

    // ------------------------------------------------------------------------------------------ SR2 Progress

    static RuntimeSample sample(Double percent, long finished, long total, long scanRows) {
        return new RuntimeSample(percent, finished, total, scanRows, scanRows * 64, 1_000_000L * finished, null, 0L);
    }

    @Test
    public void testRunningSamplesBecomeProgressEvents() throws InterruptedException {
        // K46, K47
        OdExecService s = service(CollectorConfig.PROGRESS_INTERVAL_MS, "100");
        fe.samples.add(sample(20.0, 1, 5, 1000));
        fe.samples.add(sample(20.0, 1, 5, 1000));       // unchanged: not sent again
        fe.samples.add(sample(60.0, 3, 5, 3000));
        String id = open(s, "od_ops_user");
        Events e = execute(s, id, SLOW, "q-progress");
        Assertions.assertTrue(fe.slowStarted.await(20, TimeUnit.SECONDS));
        long deadline = System.currentTimeMillis() + 10_000;
        while (fe.sampleCalls.get() < 5 && System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
        }
        Assertions.assertTrue(fe.sampleCalls.get() >= 5, "sampled every 100 ms");
        fe.last.release.countDown();        // the statement ends normally
        Terminal t = e.awaitTerminal();
        Assertions.assertEquals(State.SUCCEEDED, t.getState());

        Assertions.assertTrue(e.events.get(0).hasRegistered(), "Registered first (C1)");
        Assertions.assertEquals(fe.last.queryId, e.events.get(0).getRegistered().getSrQueryId());
        List<Progress> progress = new java.util.ArrayList<>();
        for (ExecuteEvent ev : e.events) {
            if (ev.hasProgress()) {
                progress.add(ev.getProgress());
            }
        }
        Assertions.assertEquals(2, progress.size(), () -> "only the changes: " + progress);
        Assertions.assertEquals(20.0, progress.get(0).getPercent());
        Assertions.assertEquals(60.0, progress.get(1).getPercent());
        Assertions.assertEquals(3, progress.get(1).getFinishedOperators());
        Assertions.assertEquals(5, progress.get(1).getTotalOperators());
        Assertions.assertEquals(3000, progress.get(1).getMetrics().getScanRows());
        Assertions.assertFalse(progress.get(1).getMetrics().hasPeakMemoryBytes(), "no profile counter: not set");
        for (int i = 1; i < e.events.size(); i++) {
            Assertions.assertEquals(e.events.get(i - 1).getSeq() + 1, e.events.get(i).getSeq(), "seq in order");
        }
        // the end: percent closed at 100, the metrics of the last sample
        Assertions.assertEquals(100.0, t.getFinalProgress().getPercent());
        Assertions.assertEquals(5, t.getFinalProgress().getFinishedOperators());
        Assertions.assertEquals(5, t.getFinalProgress().getTotalOperators());
        Assertions.assertEquals(3000, t.getMetrics().getScanRows());
    }

    @Test
    public void testNoSampleNoProgress() throws InterruptedException {
        OdExecService s = service(CollectorConfig.PROGRESS_INTERVAL_MS, "100");
        String id = open(s, "od_ops_user");
        Events e = execute(s, id, SLOW, "q-quiet");
        Assertions.assertTrue(fe.slowStarted.await(20, TimeUnit.SECONDS));
        Thread.sleep(400);                  // the FE has no such query: sample() is null
        fe.last.release.countDown();
        Terminal t = e.awaitTerminal();
        Assertions.assertTrue(e.events.stream().noneMatch(ExecuteEvent::hasProgress));
        Assertions.assertFalse(t.hasMetrics());
        Assertions.assertEquals(100.0, t.getFinalProgress().getPercent());
    }

    // ---------------------------------------------------------------------------------------- SR2 GetProfile

    private static Unary<ProfileSummary> profile(OdExecService s, String session, String queryId) {
        Unary<ProfileSummary> r = new Unary<>();
        s.getProfile(GetProfileRequest.newBuilder().setSessionId(session).setQueryId(queryId).build(), r);
        return r;
    }

    @Test
    public void testGetProfileAfterTheTerminal() throws InterruptedException {
        // K48
        fe.anyProfile = new ProfileDigest(List.of(new ProfileDigest.Operator(0, "CONNECTOR_SCAN", 9_000, 3_000_000),
                new ProfileDigest.Operator(2, "AGGREGATE_BLOCKING", 1_000, 1)), 8_388_608L);
        OdExecService s = service(CollectorConfig.PROGRESS_INTERVAL_MS, "100");
        fe.samples.add(sample(20.0, 1, 5, 1000));     // the sampler registers the running statement
        String id = open(s, "od_ops_user");
        Events e = execute(s, id, SLOW, "q-profile");
        Assertions.assertTrue(fe.slowStarted.await(20, TimeUnit.SECONDS));
        long deadline = System.currentTimeMillis() + 10_000;
        while (e.events.stream().noneMatch(ExecuteEvent::hasRegistered) && System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
        }
        Assertions.assertTrue(e.events.get(0).hasRegistered(), "the StarRocks query id is known while it runs");
        Assertions.assertFalse(profile(s, id, "q-profile").await().getProfileAvailable(), "still running");
        fe.last.release.countDown();
        Assertions.assertEquals(State.SUCCEEDED, e.awaitTerminal().getState());
        String other = open(s, "od_ops_user");

        ProfileSummary p = profile(s, id, "q-profile").await();
        Assertions.assertTrue(p.getProfileAvailable());
        Assertions.assertEquals(2, p.getTotalOperators());
        Assertions.assertEquals("CONNECTOR_SCAN", p.getTopOperators(0).getName());
        Assertions.assertEquals(0, p.getTopOperators(0).getPlanNodeId());
        Assertions.assertEquals(9_000, p.getTopOperators(0).getTimeNs());
        Assertions.assertEquals(3_000_000, p.getTopOperators(0).getOutputRows());

        Assertions.assertFalse(profile(s, id, "no-such-query").await().getProfileAvailable());
        Assertions.assertFalse(profile(s, other, "q-profile").await().getProfileAvailable(), "another session's");
        Assertions.assertEquals(Status.Code.NOT_FOUND, profile(s, "no-such-session", "q-profile").awaitError());
        fe.anyProfile = null;
        Assertions.assertFalse(profile(s, id, "q-profile").await().getProfileAvailable(), "the FE has none (yet)");
    }

    // ---------------------------------------------------------------------------------------- SR2 r1 R2-1

    @Test
    public void testAnOdStatementWhoseAuditNeverComesIsStillSent() throws Exception {
        // K55. The fake FE writes no audit at all, like the FE in the first minute after INSTALL PLUGIN (F1).
        CollectorConfig c = config(CollectorConfig.KAFKA_BOOTSTRAP_SERVERS, "od-kafka.ws.com:9092");
        RuntimeCollectorTest.Recorder recorder = new RuntimeCollectorTest.Recorder();
        EventSender out = new EventSender(recorder, 100);
        out.start();
        RuntimeCollector collector = new RuntimeCollector(c, fe.feHost(), fe, out, canceller, now::get);
        collector.auditWaitMs = 50;
        collector.profileRetryMs = 10;
        OdExecService s = new OdExecService(c, fe, pool, Runnable::run, now::get, canceller, sampler, collector);
        try {
            String id = open(s, "od_ops_user");
            Assertions.assertEquals(State.SUCCEEDED, execute(s, id, SELECT, "q-no-audit").awaitTerminal().getState());
            long deadline = System.currentTimeMillis() + 10_000;
            while (recorder.values.isEmpty() && System.currentTimeMillis() < deadline) {
                Thread.sleep(10);
            }
            Assertions.assertEquals(1, recorder.values.size(), "one QUERY_TERMINAL");
            Assertions.assertEquals("q-no-audit", recorder.keys.get(0));
            java.util.Map<String, Object> e = TestJson.object(recorder.values.get(0));
            Assertions.assertEquals("QUERY_TERMINAL", e.get("eventType"));
            Assertions.assertEquals("SUCCEEDED", TestJson.obj(e.get("payload")).get("normalizedState"));
            Assertions.assertEquals(fe.last.queryId, e.get("engineExecutionId"));
        } finally {
            out.close();
        }
    }

    // ------------------------------------------------------------------------------ V1: a profile without operators

    @Test
    public void testGetProfileWithoutOperatorsIsNotAvailable() throws InterruptedException {
        // K60 (10.11): ProfileManager has the element, its tree has no operator: not ready, as without a profile
        OdExecService s = service();
        String id = open(s, "od_ops_user");
        Assertions.assertEquals(State.SUCCEEDED, execute(s, id, SELECT, "q-empty-profile").awaitTerminal().getState());
        fe.anyProfile = new ProfileDigest(List.of(), 1024L);
        ProfileSummary p = profile(s, id, "q-empty-profile").await();
        Assertions.assertFalse(p.getProfileAvailable());
        Assertions.assertEquals(0, p.getTopOperatorsCount());
        fe.anyProfile = new ProfileDigest(List.of(new ProfileDigest.Operator(0, "UNION_CONST_SOURCE", 3_060, 1)), null);
        Assertions.assertTrue(profile(s, id, "q-empty-profile").await().getProfileAvailable(), "once it has operators");
    }

    @Test
    public void testGetProfileOfARunningProfileIsNotAvailable() throws Exception {
        // K60, K62 (Q-V1-2): GetProfile comes after the terminal, the FE may still hold the running profile (Query
        // State Running): not available; the engine asks again (1 s apart, at most 5 times). The Running one is the
        // real t0 with that one field changed (ProfileDigestRealSamplesTest.running), not a captured profile.
        OdExecService s = service();
        String id = open(s, "od_ops_user");
        Assertions.assertEquals(State.SUCCEEDED,
                execute(s, id, SELECT, "q-running-profile").awaitTerminal().getState());
        fe.anyProfile = ProfileDigestRealSamplesTest.runningDigest();
        ProfileSummary p = profile(s, id, "q-running-profile").await();
        Assertions.assertFalse(p.getProfileAvailable(), "Running is not final");
        Assertions.assertEquals(0, p.getTopOperatorsCount());
        fe.anyProfile = ProfileDigestRealSamplesTest.finalDigest();
        p = profile(s, id, "q-running-profile").await();
        Assertions.assertTrue(p.getProfileAvailable(), "Finished");
        Assertions.assertEquals(6, p.getTotalOperators());
    }
}
