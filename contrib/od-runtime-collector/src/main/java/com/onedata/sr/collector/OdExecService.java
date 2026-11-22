// Copyright 2026 OneData. Licensed under the Apache License, Version 2.0.

package com.onedata.sr.collector;

import com.google.protobuf.ByteString;
import com.onedata.runtime.v1.CancelRequest;
import com.onedata.runtime.v1.CancelResponse;
import com.onedata.runtime.v1.Cell;
import com.onedata.runtime.v1.CloseSessionRequest;
import com.onedata.runtime.v1.CloseSessionResponse;
import com.onedata.runtime.v1.Column;
import com.onedata.runtime.v1.ExecuteEvent;
import com.onedata.runtime.v1.ExecuteRequest;
import com.onedata.runtime.v1.GetProfileRequest;
import com.onedata.runtime.v1.OdExecGrpc;
import com.onedata.runtime.v1.OpenSessionRequest;
import com.onedata.runtime.v1.OpenSessionResponse;
import com.onedata.runtime.v1.ProfileSummary;
import com.onedata.runtime.v1.Progress;
import com.onedata.runtime.v1.Registered;
import com.onedata.runtime.v1.ResultMeta;
import com.onedata.runtime.v1.Row;
import com.onedata.runtime.v1.RowBatch;
import com.onedata.runtime.v1.State;
import com.onedata.runtime.v1.Terminal;
import io.grpc.Context;
import io.grpc.Status;
import io.grpc.StatusException;
import io.grpc.stub.ServerCallStreamObserver;
import io.grpc.stub.StreamObserver;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;

/**
 * The od execution entry (C1): OpenSession, Execute, Cancel and CloseSession (SR1); Progress in the Execute stream and
 * GetProfile (SR2). The FE is reached only through {@link FeBackend}
 * ({@link FeInternals#BACKEND} in the plugin), so every rule below is unit-tested with a fake FE.
 *
 * <ul>
 *   <li>OpenSession: user name rule (INVALID_ARGUMENT), client version (FAILED_PRECONDITION), od.exec.max_sessions
 *   (RESOURCE_EXHAUSTED), the service account session (D1213: PERMISSION_DENIED when the directory no longer knows
 *   it, UNAVAILABLE when the session cannot be opened), then {@code EXECUTE AS EXTERNAL USER} through the FE's
 *   statement path (PERMISSION_DENIED with the FE's text; there is no way around it, the K0 bypass is gone),
 *   session variables, catalog, database (INVALID_ARGUMENT with the FE's text).</li>
 *   <li>Execute: NOT_FOUND for an unknown session, INVALID_ARGUMENT for batch limits outside the server's
 *   ({@link BatchLimits}), FAILED_PRECONDITION while the session runs a statement, RESOURCE_EXHAUSTED above
 *   od.exec.max_running_statements; then Registered, ResultMeta, RowBatch, Terminal. A statement naming
 *   custom_query_id is not run (Terminal FAILED OD_RESERVED_VARIABLE, D1193). Flow control: emitting waits while the
 *   stream is not ready, which blocks the FE thread (D1204). A client that cancels or drops the stream cancels the
 *   statement (kill(false)).</li>
 *   <li>Cancel: asks the FE to cancel the running statement of the session when its query_id is the one given
 *   ({@code found}); best effort (D1215 ②, R1-1): applied again until the statement leaves the FE, and the Terminal
 *   is the real result: CANCELED only when the statement never reached the FE or the FE did cancel it, otherwise
 *   SUCCEEDED or FAILED as it ended. NOT_FOUND for an unknown session.</li>
 *   <li>Progress (SR2, D1195): while an od statement is in the FE it is sampled every od.exec.progress_interval_ms
 *   ({@link FeBackend#sample}); a sample that differs from the last one sent (elapsed time aside) goes into the
 *   stream as Progress, after Registered and never after the Terminal; a sample that would have to wait for a slow
 *   client is skipped (the next one is newer). The sample also feeds the PROGRESS_SNAPSHOT of Kafka
 *   ({@link RuntimeCollector#sampled}). The Terminal carries the metrics of the last sample; a SUCCEEDED one has
 *   final_progress with percent 100.</li>
 *   <li>GetProfile (SR2): after the Terminal, the digest of the statement's profile from ProfileManager (top 20 plan
 *   nodes by time, the number of all of them); profile_available=false when the statement is unknown, still
 *   running, or has no profile (yet: the FE writes it after the audit, K0b). NOT_FOUND for an unknown session.</li>
 *   <li>CloseSession: cancels a running statement and closes the FE session; closing an unknown session is not an
 *   error (idempotent).</li>
 *   <li>Sessions idle longer than od.exec.idle_timeout_ms are closed by {@link #closeIdleSessions} (D1202); a session
 *   whose FE channel is closed (KILL CONNECTION) is dropped.</li>
 * </ul>
 */
final class OdExecService extends OdExecGrpc.OdExecImplBase {
    private static final Logger LOG = LogManager.getLogger(OdExecService.class);

    /** The peer address of the call, set by the server interceptor. */
    static final Context.Key<String> PEER_HOST = Context.key("od-peer-host");

    static final String SERVER_NAME = "StarRocks";

    private final CollectorConfig config;
    private final FeBackend fe;
    private final Executor statementPool;
    private final Executor openPool;
    private final LongSupplier clock;
    /** Runs the Cancel retries while the FE has no executor to cancel yet (R1-1). */
    private final ScheduledExecutorService canceller;
    /** Runs the samples of the running statements (SR2); its size is the limit of concurrent samples (D1180). */
    private final ScheduledExecutorService sampler;
    private final RuntimeCollector collector;
    private final Map<String, OdSession> sessions = new ConcurrentHashMap<>();
    /** Open or opening sessions, against od.exec.max_sessions. */
    private final AtomicInteger sessionSlots = new AtomicInteger();
    private final Semaphore runningSlots;

    /** How often a pending Cancel is applied again while the statement is in the FE (R1-1). */
    static final long CANCEL_RETRY_MS = 50;

    OdExecService(CollectorConfig config, FeBackend fe, Executor statementPool, Executor openPool, LongSupplier clock,
                  ScheduledExecutorService canceller, ScheduledExecutorService sampler, RuntimeCollector collector) {
        this.config = config;
        this.fe = fe;
        this.statementPool = statementPool;
        this.openPool = openPool;
        this.clock = clock;
        this.canceller = canceller;
        this.sampler = sampler;
        this.collector = collector;
        this.runningSlots = new Semaphore(config.maxRunningStatements());
    }

    /** One od session: its FE session, at most one statement, the last use for the idle timeout. */
    static final class OdSession {
        final String id;
        final FeBackend.Session fe;
        final AtomicBoolean running = new AtomicBoolean();
        volatile StatementStream current;
        volatile long lastUsedMs;

        OdSession(String id, FeBackend.Session fe, long now) {
            this.id = id;
            this.fe = fe;
            this.lastUsedMs = now;
        }
    }

    int sessionCount() {
        return sessions.size();
    }

    // ---------------------------------------------------------------------------------------------- OpenSession

    @Override
    public void openSession(OpenSessionRequest request, StreamObserver<OpenSessionResponse> response) {
        if (!UserNames.isValid(request.getUser())) {
            response.onError(Status.INVALID_ARGUMENT.withDescription("user is not a valid user name: only letters, "
                    + "digits and _ . - are accepted, 1 to 128 characters, not starting with . or -").asException());
            return;
        }
        if (request.getClientVersion() > OdExecProtocol.VERSION) {
            response.onError(Status.FAILED_PRECONDITION.withDescription("client protocol version "
                    + request.getClientVersion() + " is newer than the server's " + OdExecProtocol.VERSION).asException());
            return;
        }
        if (!reserveSessionSlot()) {
            response.onError(Status.RESOURCE_EXHAUSTED.withDescription("od sessions limit "
                    + config.maxSessions() + " reached").asException());
            return;
        }
        String peer = PEER_HOST.get() == null ? "127.0.0.1" : PEER_HOST.get();
        try {
            openPool.execute(() -> {
                try {
                    OpenSessionResponse r = open(request, peer);
                    response.onNext(r);
                    response.onCompleted();
                } catch (StatusException e) {
                    sessionSlots.decrementAndGet();
                    response.onError(e);
                } catch (RuntimeException e) {
                    sessionSlots.decrementAndGet();
                    LOG.warn("od open session failed", e);
                    response.onError(Status.INTERNAL.withDescription(String.valueOf(e)).asException());
                }
            });
        } catch (RejectedExecutionException e) {
            sessionSlots.decrementAndGet();
            response.onError(Status.RESOURCE_EXHAUSTED.withDescription("od session threads busy").asException());
        }
    }

    private boolean reserveSessionSlot() {
        while (true) {
            int n = sessionSlots.get();
            if (n >= config.maxSessions()) {
                return false;
            }
            if (sessionSlots.compareAndSet(n, n + 1)) {
                return true;
            }
        }
    }

    /** Opens the FE session and impersonates; on any failure the FE session is closed again (slot: the caller). */
    private OpenSessionResponse open(OpenSessionRequest request, String peer) throws StatusException {
        FeBackend.Session session;
        try {
            session = fe.open(config.serviceUser(), peer);
        } catch (ServiceAccountCheck.Refused e) {
            // D1213: the directory no longer knows the service account
            throw Status.PERMISSION_DENIED.withDescription(e.getMessage()).asException();
        } catch (RuntimeException e) {
            // ServiceAccountCheck.Unavailable included: the directory could not be asked
            throw Status.UNAVAILABLE.withDescription("cannot open the service account session: " + e.getMessage())
                    .asException();
        }
        boolean ok = false;
        // SR2: before the first setup statement, so their (asynchronous) audit events are known as od ones
        collector.statements.addSession(session.feSessionId());
        try {
            // C1 "身份": through the FE's statement path (IMPERSONATE check, then the directory guard); the FE's text
            FeInternals.StatementState s = runQuiet(session, OdSql.executeAs(request.getUser()));
            if (s.error) {
                throw Status.PERMISSION_DENIED.withDescription(s.errorMessage).asException();
            }
            for (Map.Entry<String, String> v : request.getSessionVarsMap().entrySet()) {
                String sql;
                try {
                    sql = OdSql.setVariable(v.getKey(), v.getValue());
                } catch (IllegalArgumentException e) {
                    throw Status.INVALID_ARGUMENT.withDescription(e.getMessage()).asException();
                }
                s = runQuiet(session, sql);
                if (s.error) {
                    throw Status.INVALID_ARGUMENT.withDescription(v.getKey() + ": " + s.errorMessage).asException();
                }
            }
            if (!request.getCatalog().isEmpty()) {
                s = runQuiet(session, "SET CATALOG " + OdSql.quoteIdentifier(request.getCatalog()));
                if (s.error) {
                    throw Status.INVALID_ARGUMENT.withDescription(s.errorMessage).asException();
                }
            }
            if (!request.getDatabase().isEmpty()) {
                s = runQuiet(session, "USE " + OdSql.quoteIdentifier(request.getDatabase()));
                if (s.error) {
                    throw Status.INVALID_ARGUMENT.withDescription(s.errorMessage).asException();
                }
            }
            String id = UUID.randomUUID().toString();
            OdSession od = new OdSession(id, session, clock.getAsLong());
            session.setOnChannelClose(() -> drop(od, "the FE closed its channel", false));
            sessions.put(id, od);
            ok = true;
            LOG.info("od session {} opened: kyuubi session {}, user {}, connection {}, directory lookup {} ms", id,
                    request.getKyuubiSessionId(), request.getUser(), session.connectionId(),
                    session.directoryLookupMs());
            return OpenSessionResponse.newBuilder().setSessionId(id).setServerVersion(OdExecProtocol.VERSION)
                    .setFeHost(fe.feHost()).setIdleTimeoutMs(config.idleTimeoutMs())
                    .setServerName(SERVER_NAME).setServerVersionText(fe.serverVersionText()).build();
        } finally {
            if (!ok) {
                fe.close(session);
                forgetFeSessionLater(session.feSessionId());
            }
        }
    }

    /** How long the FE session id of a closed od session stays known (its last audit events may still come). */
    static final long FORGET_FE_SESSION_MS = 60_000;

    private void forgetFeSessionLater(String feSessionId) {
        try {
            canceller.schedule(() -> collector.statements.removeSession(feSessionId), FORGET_FE_SESSION_MS,
                    TimeUnit.MILLISECONDS);
        } catch (RuntimeException e) {
            collector.statements.removeSession(feSessionId);
        }
    }

    /** A statement of the session setup: its packets are dropped. */
    private FeInternals.StatementState runQuiet(FeBackend.Session session, String sql) {
        try {
            return fe.run(session, sql, "", 0, packet -> { });
        } catch (Exception e) {
            return new FeInternals.StatementState(true, false, false, null, String.valueOf(e), 0, "", null, null);
        }
    }

    // -------------------------------------------------------------------------------------- CloseSession, idle

    @Override
    public void closeSession(CloseSessionRequest request, StreamObserver<CloseSessionResponse> response) {
        OdSession s = sessions.get(request.getSessionId());
        if (s != null) {
            drop(s, "closed by the client", true);
        }
        response.onNext(CloseSessionResponse.getDefaultInstance());
        response.onCompleted();
    }

    /**
     * Removes the session once (the slot is released by whoever removes it); cancels its statement and, unless the
     * FE closed the channel itself, closes the FE session.
     */
    private void drop(OdSession s, String why, boolean closeFe) {
        if (!sessions.remove(s.id, s)) {
            return;
        }
        sessionSlots.decrementAndGet();
        forgetFeSessionLater(s.fe.feSessionId());
        StatementStream st = s.current;
        if (st != null) {
            st.cancelRequested("od session " + why);
        }
        if (closeFe) {
            fe.close(s.fe);
        }
        LOG.info("od session {} {}", s.id, why);
    }

    /** Closes the sessions idle for longer than od.exec.idle_timeout_ms (D1202); the server's timer calls it. */
    void closeIdleSessions() {
        long limit = clock.getAsLong() - config.idleTimeoutMs();
        for (OdSession s : sessions.values()) {
            if (!s.running.get() && s.lastUsedMs < limit) {
                drop(s, "closed after the idle timeout", true);
            }
        }
    }

    void closeAll() {
        for (OdSession s : sessions.values()) {
            drop(s, "closed: the plugin stops", true);
        }
    }

    // -------------------------------------------------------------------------------------------------- Cancel

    @Override
    public void cancel(CancelRequest request, StreamObserver<CancelResponse> response) {
        OdSession s = sessions.get(request.getSessionId());
        if (s == null) {
            response.onError(notFound(request.getSessionId()));
            return;
        }
        StatementStream st = s.current;
        boolean found = st != null && !request.getQueryId().isEmpty()
                && request.getQueryId().equals(st.request.getQueryId());
        if (found) {
            st.cancelRequested("Cancel of the client");
        }
        response.onNext(CancelResponse.newBuilder().setFound(found).build());
        response.onCompleted();
    }

    // ---------------------------------------------------------------------------------------------- GetProfile

    @Override
    public void getProfile(GetProfileRequest request, StreamObserver<ProfileSummary> response) {
        if (!sessions.containsKey(request.getSessionId())) {
            response.onError(notFound(request.getSessionId()));
            return;
        }
        try {
            openPool.execute(() -> {
                try {
                    response.onNext(profileSummary(request.getSessionId(), request.getQueryId()));
                    response.onCompleted();
                } catch (RuntimeException e) {
                    LOG.warn("od profile of {} not read: {}", request.getQueryId(), e.toString());
                    response.onNext(ProfileDigest.unavailable());
                    response.onCompleted();
                }
            });
        } catch (RejectedExecutionException e) {
            response.onError(Status.RESOURCE_EXHAUSTED.withDescription("od session threads busy").asException());
        }
    }

    /** Only a statement of this session that has ended (its Terminal is out) and whose profile the FE has. */
    ProfileSummary profileSummary(String sessionId, String queryId) {
        OdStatements.Entry e = collector.statements.get(queryId);
        if (e == null || !e.odSessionId.equals(sessionId) || e.terminal == null || e.srQueryId.isEmpty()) {
            return ProfileDigest.unavailable();
        }
        // 10.11: no operators or Running = not ready, the same as no profile (the engine asks again)
        ProfileDigest d = ProfileDigest.usable(fe.profile(e.srQueryId));
        return d == null ? ProfileDigest.unavailable() : d.summary();
    }

    private static StatusException notFound(String sessionId) {
        return Status.NOT_FOUND.withDescription("od session " + sessionId + " does not exist").asException();
    }

    // ------------------------------------------------------------------------------------------------- Execute

    @Override
    public void execute(ExecuteRequest request, StreamObserver<ExecuteEvent> response) {
        ServerCallStreamObserver<ExecuteEvent> out = (ServerCallStreamObserver<ExecuteEvent>) response;
        OdSession session = sessions.get(request.getSessionId());
        if (session == null) {
            response.onError(notFound(request.getSessionId()));
            return;
        }
        BatchLimits limits;
        try {
            limits = BatchLimits.resolve(request.getMaxBatchRows(), request.getMaxBatchBytes(), config.maxBatchRows(),
                    config.maxBatchBytes());
        } catch (IllegalArgumentException e) {
            response.onError(Status.INVALID_ARGUMENT.withDescription(e.getMessage()).asException());
            return;
        }
        if (!session.running.compareAndSet(false, true)) {
            response.onError(Status.FAILED_PRECONDITION.withDescription("the od session is executing a statement")
                    .asException());
            return;
        }
        if (!runningSlots.tryAcquire()) {
            session.running.set(false);
            response.onError(Status.RESOURCE_EXHAUSTED.withDescription("od running statements limit "
                    + config.maxRunningStatements() + " reached").asException());
            return;
        }
        session.lastUsedMs = clock.getAsLong();
        StatementStream stream = new StatementStream(session, request, out, limits);
        session.current = stream;
        out.setOnReadyHandler(stream::signal);
        out.setOnCancelHandler(stream::clientGone);
        try {
            statementPool.execute(stream::run);
        } catch (RejectedExecutionException e) {
            stream.release();
            response.onError(Status.RESOURCE_EXHAUSTED.withDescription("od statement threads busy").asException());
        }
    }

    /** One Execute stream: decodes the packets, batches the rows, waits for the client (back pressure, D1204). */
    final class StatementStream implements MysqlPackets.Listener {
        private final OdSession session;
        final ExecuteRequest request;
        private final ServerCallStreamObserver<ExecuteEvent> out;
        private final RowBatcher batcher;
        private final MysqlPackets.Decoder decoder = new MysqlPackets.Decoder(this);
        private final Object readyLock = new Object();
        private final AtomicLong seq = new AtomicLong();
        private final AtomicBoolean released = new AtomicBoolean();
        /** Cancel RPC, session closed or stream dropped: the statement is to be cancelled (best effort, D1215). */
        private volatile boolean cancelRequested;
        /** The client cancelled or dropped the stream: nothing more is sent. */
        private volatile boolean clientGone;
        /**
         * The statement is in the FE (between the start of fe.run and its return). Changed, and read by the Cancel
         * retries, only under {@link #cancelLock}, so a retry never reaches the FE after this statement left it.
         */
        private boolean fePhase;
        private final Object cancelLock = new Object();
        /**
         * The text every kill of this statement carries; the FE puts it into the statement's error when the cancel
         * took effect (K0b/SR1 T4: error_message "od statement cancelled by the client"), which is how a cancel that
         * really happened is told from one that came too late (R1-1 b).
         */
        private final String cancelMessage = "od statement cancelled by the client (od cancel "
                + UUID.randomUUID().toString().substring(0, 8) + ")";
        private volatile boolean registered;
        private final ReentrantLock registerLock = new ReentrantLock();
        /** Guards the calls of out.onNext (the executing thread and the sampler both send) and terminalSent. */
        private final Object outLock = new Object();
        private boolean terminalSent;
        private boolean notStarted;
        private final long startMs = System.currentTimeMillis();
        /** The od statement for the collector and GetProfile (SR2). */
        final OdStatements.Entry entry;
        /** The FE query id of the session before this statement: until it changes, the FE runs nothing new. */
        private volatile String queryIdBefore = "";
        private volatile ScheduledFuture<?> sampling;
        private volatile RuntimeSample lastSent;

        StatementStream(OdSession session, ExecuteRequest request, ServerCallStreamObserver<ExecuteEvent> out,
                        BatchLimits limits) {
            this.session = session;
            this.request = request;
            this.out = out;
            this.batcher = new RowBatcher(limits.rows, limits.bytes, this::sendBatch);
            this.entry = new OdStatements.Entry(request.getQueryId(), session.id, cancelMessage, clock.getAsLong());
        }

        void signal() {
            synchronized (readyLock) {
                readyLock.notifyAll();
            }
        }

        /**
         * Best effort (D1215 ②): the FE's kill(false) only cancels the coordinator of the executor that exists at that
         * moment (ConnectContext.kill, StmtExecutor.cancel), so a cancel that arrives while the FE parses, analyzes or
         * plans would be lost. It is therefore applied at once and then again every {@value #CANCEL_RETRY_MS} ms for as
         * long as the statement is in the FE; the retries stop when fe.run returns. A statement without a coordinator
         * (most DDL) cannot be cancelled at all and ends with its real result.
         */
        void cancelRequested(String why) {
            boolean first = !cancelRequested;
            cancelRequested = true;
            if (first) {
                LOG.info("od statement {} to be cancelled: {}", request.getQueryId(), why);
                applyCancel();
            }
            signal();
        }

        /** One attempt; schedules the next while the statement is still in the FE. */
        private void applyCancel() {
            synchronized (cancelLock) {
                if (!fePhase) {
                    return;     // not started yet (run() checks the flag) or already back from the FE
                }
                fe.cancel(session.fe, cancelMessage);
            }
            try {
                canceller.schedule(this::applyCancel, CANCEL_RETRY_MS, TimeUnit.MILLISECONDS);
            } catch (RuntimeException e) {
                LOG.warn("od cancel retry of {} not scheduled: {}", request.getQueryId(), e.toString());
            }
        }

        void clientGone() {
            clientGone = true;
            cancelRequested("the client cancelled or dropped the stream");
        }

        void release() {
            if (released.compareAndSet(false, true)) {
                session.current = null;
                session.lastUsedMs = clock.getAsLong();
                session.running.set(false);
                runningSlots.release();
            }
        }

        void run() {
            try {
                if (OdSql.mentionsReservedVariable(request.getSql())) {
                    terminal(Terminal.newBuilder().setState(State.FAILED).setErrorCode("OD_RESERVED_VARIABLE")
                            .setErrorMessage("custom_query_id is set by the od execution entry; remove it from the "
                                    + "statement"));
                    return;
                }
                int timeout = request.hasQueryTimeoutS() ? request.getQueryTimeoutS() : 0;
                collector.statements.put(entry);
                queryIdBefore = String.valueOf(fe.currentQueryId(session.fe));
                synchronized (cancelLock) {
                    if (cancelRequested) {
                        // cancelled before the FE started it: not run at all, so CANCELED is the real result
                        notStarted = true;
                    } else {
                        fePhase = true;
                    }
                }
                if (notStarted) {
                    entry.terminal = State.CANCELED;
                    terminal(Terminal.newBuilder().setState(State.CANCELED).setErrorMessage(cancelMessage));
                    return;
                }
                FeInternals.StatementState s;
                startSampling();
                try {
                    s = fe.run(session.fe, request.getSql(), request.getQueryId(), timeout, this::onPacket);
                } finally {
                    stopSampling();
                    synchronized (cancelLock) {
                        fePhase = false;
                    }
                }
                batcher.flush();
                registerOnce(s.srQueryId, true);
                // D1215 ②: the real result; CANCELED only when the FE did cancel it (a late cancel changes nothing).
                // The same rule gives the state of the Kafka QUERY_TERMINAL and of the audit (Outcomes).
                State real = Outcomes.ofStatement(s, cancelMessage);
                Terminal.Builder t = Terminal.newBuilder().setState(real);
                RuntimeSample last = entry.lastSample;
                if (last != null) {
                    t.setMetrics(last.metrics());
                }
                if (real == State.SUCCEEDED) {
                    // C1: final_progress closes at 100 (the operators all finished)
                    Progress.Builder fp = Progress.newBuilder().setPercent(100)
                            .setElapsedMs(System.currentTimeMillis() - startMs);
                    if (last != null) {
                        fp.setFinishedOperators(last.totalOperators).setTotalOperators(last.totalOperators)
                                .setMetrics(last.metrics());
                    }
                    t.setFinalProgress(fp);
                }
                if (s.errorCode != null) {
                    t.setErrorCode(s.errorCode);
                }
                if (s.errorMessage != null) {
                    t.setErrorMessage(s.errorMessage);
                }
                t.setAffectedRows(s.affectedRows);
                if (s.catalog != null) {
                    t.setCurrentCatalog(s.catalog);
                }
                if (s.database != null) {
                    t.setCurrentDatabase(s.database);
                }
                entry.terminal = real;
                terminal(t);
                // R2-1: the QUERY_TERMINAL also without an AFTER_QUERY event
                collector.ended(entry, config.serviceUser(), s.errorCode, s.errorMessage, clock.getAsLong());
            } catch (Throwable e) {
                LOG.warn("od execute failed: {}", request.getQueryId(), e);
                // the FE may or may not have run it: FAILED, never CANCELED (D1215 ②)
                entry.terminal = State.FAILED;
                terminal(Terminal.newBuilder().setState(State.FAILED)
                        .setErrorCode("OD_INTERNAL").setErrorMessage(String.valueOf(e)));
                collector.ended(entry, config.serviceUser(), "OD_INTERNAL", String.valueOf(e), clock.getAsLong());
            } finally {
                release();
            }
        }

        private void onPacket(ByteBuffer packet) {
            registerOnce(fe.currentQueryId(session.fe), true);
            decoder.accept(packet);
        }

        /**
         * Registered is the first event (C1), from the executing thread or from the sampler, whichever comes first.
         * The sampler does not wait: it gives up when the lock is taken or the client is not ready.
         */
        private boolean registerOnce(String srQueryId, boolean mayWait) {
            if (registered) {
                return true;
            }
            if (mayWait) {
                registerLock.lock();
            } else if (!registerLock.tryLock()) {
                return false;
            }
            try {
                if (registered) {
                    return true;
                }
                if (!mayWait && !out.isReady()) {
                    return false;
                }
                registered = true;
                entry.srQueryId = srQueryId == null ? "" : srQueryId;
                entry.authorizedUser = fe.authorizedUser(session.fe);
                emit(ExecuteEvent.newBuilder().setRegistered(Registered.newBuilder()
                        .setSrQueryId(entry.srQueryId).setAuthorizedUser(entry.authorizedUser).setStartMs(startMs)));
                return true;
            } finally {
                registerLock.unlock();
            }
        }

        // ------------------------------------------------------------------------------------- sampling (SR2)

        private void startSampling() {
            if (sampler == null) {
                return;
            }
            long every = config.progressIntervalMs();
            try {
                sampling = sampler.scheduleWithFixedDelay(this::sampleOnce, every, every, TimeUnit.MILLISECONDS);
            } catch (RejectedExecutionException e) {
                LOG.debug("od statement {} not sampled: {}", request.getQueryId(), e.toString());
            }
        }

        private void stopSampling() {
            ScheduledFuture<?> f = sampling;
            if (f != null) {
                f.cancel(false);
            }
        }

        /** One sample (sampler thread): only while the FE runs this statement; never blocks on the client. */
        void sampleOnce() {
            try {
                if (clientGone) {
                    return;
                }
                String id = fe.currentQueryId(session.fe);
                if (id == null || id.isEmpty() || id.equals(queryIdBefore)) {
                    return;     // the FE has not started this statement yet
                }
                RuntimeSample s = fe.sample(request.getQueryId());
                if (s == null || !registerOnce(id, false)) {
                    return;
                }
                collector.sampled(entry, s);
                if (!s.equals(lastSent) && offerProgress(s.progress(System.currentTimeMillis() - startMs))) {
                    lastSent = s;
                }
            } catch (RuntimeException e) {
                LOG.debug("od statement {} sample failed: {}", request.getQueryId(), e.toString());
            }
        }

        /** Sends a Progress unless the client is not ready, gone, or has the Terminal already. */
        private boolean offerProgress(Progress p) {
            synchronized (outLock) {
                if (terminalSent || clientGone || !out.isReady()) {
                    return false;
                }
                send(ExecuteEvent.newBuilder().setProgress(p));
                return true;
            }
        }

        @Override
        public void onColumns(List<MysqlPackets.ColumnDef> columns) {
            List<FeInternals.ColumnType> types = fe.outputTypes(session.fe);
            ResultMeta.Builder meta = ResultMeta.newBuilder();
            for (int i = 0; i < columns.size(); i++) {
                MysqlPackets.ColumnDef c = columns.get(i);
                Column.Builder col = Column.newBuilder().setName(c.name).setMysqlType(c.type).setNullable(c.nullable())
                        .setFlags(c.flags);
                if (types.size() == columns.size()) {
                    FeInternals.ColumnType t = types.get(i);
                    col.setTypeName(t.typeName).setPrecision(t.precision).setScale(t.scale);
                } else {
                    // SHOW and other results without an analyzed type (K0b F4): named from the column definition
                    col.setTypeName(TypeNames.fallback(c.type, c.charset));
                }
                meta.addColumns(col);
            }
            emit(ExecuteEvent.newBuilder().setResultMeta(meta));
        }

        @Override
        public void onRow(List<byte[]> cells) {
            batcher.add(cells);
        }

        @Override
        public void onEnd(MysqlPackets.End end) {
            batcher.flush();
        }

        private void sendBatch(List<List<byte[]>> batch) {
            RowBatch.Builder b = RowBatch.newBuilder();
            for (List<byte[]> row : batch) {
                Row.Builder r = Row.newBuilder();
                for (byte[] cell : row) {
                    r.addCells(cell == null ? Cell.newBuilder().setIsNull(true)
                            : Cell.newBuilder().setText(ByteString.copyFrom(cell)));
                }
                b.addRows(r);
            }
            emit(ExecuteEvent.newBuilder().setRowBatch(b));
        }

        private void terminal(Terminal.Builder t) {
            // the session takes the next statement as soon as the client can see the Terminal
            release();
            emit(ExecuteEvent.newBuilder().setTerminal(t));
            if (!clientGone) {
                out.onCompleted();
            }
        }

        /**
         * Sends one event on the executing thread; waits while the stream is not ready (client flow control), so the
         * statement blocks instead of buffering in the FE (C1 "流控"). A stuck client is ended by query_timeout. A
         * requested Cancel does not drop rows: it may come too late and the statement then ends SUCCEEDED, so its result
         * must be complete (D1215 ②); only a client that has left the stream stops the sending.
         */
        private void emit(ExecuteEvent.Builder event) {
            if (clientGone) {
                return;
            }
            if (!out.isReady() && !event.hasTerminal()) {
                synchronized (readyLock) {
                    while (!out.isReady() && !clientGone) {
                        try {
                            readyLock.wait(100);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            clientGone = true;
                        }
                    }
                }
                if (clientGone) {
                    return;
                }
            }
            synchronized (outLock) {
                if (terminalSent) {
                    return;
                }
                if (event.hasTerminal()) {
                    terminalSent = true;
                }
                send(event);
            }
        }

        private void send(ExecuteEvent.Builder event) {
            out.onNext(event.setSeq(seq.incrementAndGet()).setFeTsMs(System.currentTimeMillis()).build());
        }
    }
}
