// Copyright 2026 OneData. Licensed under the Apache License, Version 2.0.

package com.onedata.sr.collector;

import com.onedata.runtime.v1.State;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/**
 * The runtime events of the plugin (C2, SR2 items 3 and 4).
 *
 * <ul>
 *   <li>{@link #afterQuery}: the AFTER_QUERY event of every external query, od and direct. It runs on the FE's single
 *   audit thread (AuditEventProcessor), whose queue blocks queries when full, so it only checks the kind of query and
 *   hands the rest to the collector's own timer. There the profile is looked up, and when it is not there yet (K0b:
 *   never at AFTER_QUERY) looked up again every {@value #PROFILE_RETRY_MS} ms, at most {@value #PROFILE_RETRIES}
 *   times (D1180); then the QUERY_TERMINAL is sent with or without it. At most {@value #MAX_PENDING} queries wait
 *   for their profile; more are dropped and counted.</li>
 *   <li>{@link #ended} (SR2 r1 R2-1): an od statement whose AFTER_QUERY event has not come
 *   {@value #AUDIT_WAIT_MS} ms after its Terminal still gets its QUERY_TERMINAL, from what the od entry knows (the
 *   Terminal's state and error, the last sample). The FE hands audit events only to the plugins of its list, which
 *   AuditEventProcessor refreshes once a minute (UPDATE_PLUGIN_INTERVAL_MS): a statement audited in the first minute
 *   after INSTALL PLUGIN never reaches the plugin (SR2 field run, F1). Each od statement has exactly one
 *   QUERY_TERMINAL: the audit event and the end claim it, the first one wins.</li>
 *   <li>The state of QUERY_TERMINAL is the real result (D1215 ②): for an od statement the state its Terminal
 *   reported, else the same rule on the audit ({@link Outcomes#ofAudit}).</li>
 *   <li>A profile that cannot be read or digested only leaves out topOperators (profileAvailable false); the event is
 *   still sent. Every path that drops, fails or gives up is counted and logged (WARN, the first time and every
 *   {@value #WARN_EVERY}th); {@link #logCountersIfChanged} writes the counters once a minute when they changed.</li>
 *   <li>{@link #sampled}: a PROGRESS_SNAPSHOT of an od statement every od.kafka.snapshot_interval_ms (D1180, D1195);
 *   direct queries are not sampled.</li>
 *   <li>Not sent: the setup statements of OpenSession (they are od, without an od query id), the FE's own queries
 *   (statistics, MV refresh, tasks), and everything when od.kafka.bootstrap_servers is empty.</li>
 * </ul>
 */
final class RuntimeCollector {
    private static final Logger LOG = LogManager.getLogger(RuntimeCollector.class);

    /**
     * 10.11 (Q-V1-2): 12 x 1 s covers profile_timeout (default 10 s), the longest the FE waits for the BEs' final
     * reports before it writes the final profile (StmtExecutor.tryProcessProfileAsync), with 2 s to spare.
     */
    static final int PROFILE_RETRIES = 12;
    static final long PROFILE_RETRY_MS = 1000;
    static final int MAX_PENDING = 10_000;
    /** How long after its Terminal an od statement waits for its AFTER_QUERY event (R2-1). */
    static final long AUDIT_WAIT_MS = 30_000;
    static final int WARN_EVERY = 100;

    /** The FE side the collector needs. */
    interface Fe {
        /** The digest of the finished query's profile; null when there is none (yet). */
        ProfileDigest profile(String srQueryId);

        /** The FE's credential redactor (SqlCredentialRedactor). */
        String redactCredentials(String text);
    }

    private final CollectorConfig config;
    private final RuntimeEvents.Source source;
    private final Fe fe;
    private final EventSender sender;
    private final ScheduledExecutorService timer;
    private final LongSupplier clock;
    private final Redactor redactor;
    final OdStatements statements = new OdStatements();
    private final AtomicInteger pending = new AtomicInteger();
    final AtomicLong pendingDropped = new AtomicLong();
    final AtomicLong terminals = new AtomicLong();
    final AtomicLong snapshots = new AtomicLong();
    /** R2-1: od statements sent from their end, without an AFTER_QUERY event. */
    final AtomicLong terminalsWithoutAudit = new AtomicLong();
    /** R2-1: AFTER_QUERY events of od statements already sent from their end (not sent twice). */
    final AtomicLong lateAudits = new AtomicLong();
    /** The end of an od statement found its QUERY_TERMINAL already sent from the audit (the usual case). */
    final AtomicLong endsAfterAudit = new AtomicLong();
    final AtomicLong noQueryId = new AtomicLong();
    final AtomicLong profileFailed = new AtomicLong();
    /** 10.11: the profile was there, but not final (no operators, Query State Running) after the last retry. */
    final AtomicLong profileEmpty = new AtomicLong();
    final AtomicLong buildFailed = new AtomicLong();
    /** {@value #PROFILE_RETRY_MS} ms; the unit tests shorten it. */
    volatile long profileRetryMs = PROFILE_RETRY_MS;
    /** {@value #AUDIT_WAIT_MS} ms; the unit tests shorten it. */
    volatile long auditWaitMs = AUDIT_WAIT_MS;
    private String lastCounters = "";

    /** {@code sender} null: Kafka is off (od.kafka.bootstrap_servers empty), nothing is sent. */
    RuntimeCollector(CollectorConfig config, String feHost, Fe fe, EventSender sender, ScheduledExecutorService timer,
                     LongSupplier clock) {
        this.config = config;
        this.source = new RuntimeEvents.Source(config.clusterId(), feHost);
        this.fe = fe;
        this.sender = sender;
        this.timer = timer;
        this.clock = clock;
        this.redactor = new Redactor(fe::redactCredentials);
    }

    boolean enabled() {
        return sender != null;
    }

    String redact(String text) {
        return redactor.redact(text);
    }

    /** The WARN of od_events_profile_empty: the retries and what the last lookup found (10.11, Q-V1-2). */
    static String notFinal(ProfileDigest found) {
        return "profile not final after " + PROFILE_RETRIES + " retries " + PROFILE_RETRY_MS + " ms apart (operators "
                + found.totalOperators() + ", Query State " + found.queryState
                + "), QUERY_TERMINAL with profileAvailable false";
    }

    /** Counts; WARN the first time and every {@value #WARN_EVERY}th, with the count. */

    private static void warn(AtomicLong counter, String what, Object detail) {
        long n = counter.incrementAndGet();
        if (n == 1 || n % WARN_EVERY == 0) {
            LOG.warn("od-runtime-collector {} ({} so far): {}", what, n, detail);
        }
    }

    // ------------------------------------------------------------------------------------------- QUERY_TERMINAL

    /** On the FE's audit thread: never blocks. */
    void afterQuery(AuditFacts a) {
        if (sender == null) {
            return;
        }
        OdStatements.Entry st = statements.get(a.customQueryId);
        if (st == null && (statements.isOdSession(a.sessionId) || !a.external())) {
            return;     // an OpenSession setup statement, or a query the FE runs for itself
        }
        if (a.queryId == null || a.queryId.isEmpty() || "NaN".equals(a.queryId)) {
            warn(noQueryId, "AFTER_QUERY without a query id, no QUERY_TERMINAL", a.customQueryId);
            return;
        }
        if (st != null && !st.terminalClaimed.compareAndSet(false, true)) {
            warn(lateAudits, "AFTER_QUERY came after the od statement was sent from its end, not sent again",
                    st.odQueryId);
            return;
        }
        start(a, st);
    }

    /**
     * R2-1: the end of an od statement's Execute stream (its Terminal is out). If its AFTER_QUERY event has not come
     * {@link #auditWaitMs} ms later, the QUERY_TERMINAL is built from what the od entry knows: the Terminal's state
     * and error, the elapsed time, the metrics of the last sample. A statement that never reached the FE (no
     * StarRocks query id) has no QUERY_TERMINAL (Q-SR2-9).
     */
    void ended(OdStatements.Entry st, String serviceUser, String errorCode, String errorMessage, long endMs) {
        if (sender == null || st.srQueryId.isEmpty()) {
            return;
        }
        Runnable withoutAudit = () -> {
            if (!st.terminalClaimed.compareAndSet(false, true)) {
                // the AFTER_QUERY event came first and sent it: the usual case, counted only (not a WARN)
                endsAfterAudit.incrementAndGet();
                return;
            }
            warn(terminalsWithoutAudit, "no AFTER_QUERY for the od statement (not handed to the plugin by the FE), "
                    + "QUERY_TERMINAL sent from the end of its stream", st.odQueryId);
            start(fromTheEnd(st, serviceUser, errorCode, errorMessage, endMs), st);
        };
        try {
            timer.schedule(withoutAudit, auditWaitMs, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException e) {
            warn(pendingDropped, "QUERY_TERMINAL not scheduled (the collector stops)", st.odQueryId);
        }
    }

    /** The AFTER_QUERY fields the od entry knows of its own statement (the audit-only numbers stay unknown, -1). */
    static AuditFacts fromTheEnd(OdStatements.Entry st, String serviceUser, String errorCode, String errorMessage,
                                 long endMs) {
        AuditFacts a = new AuditFacts();
        a.queryId = st.srQueryId;
        a.customQueryId = st.odQueryId;
        a.user = serviceUser;
        a.authorizedUser = st.authorizedUser;
        a.state = st.terminal == State.SUCCEEDED ? "EOF" : "ERR";
        a.errorCode = errorCode == null ? "" : errorCode;
        a.errorMessage = errorMessage == null ? "" : errorMessage;
        a.querySource = "EXTERNAL";
        a.queryTimeMs = Math.max(0, endMs - st.startMs);
        RuntimeSample s = st.lastSample;
        if (s != null) {
            a.scanRows = s.scanRows == null ? -1 : s.scanRows;
            a.scanBytes = s.scanBytes == null ? -1 : s.scanBytes;
            a.cpuCostNs = s.cpuNanos == null ? -1 : s.cpuNanos;
            a.spilledBytes = s.spillBytes == null ? -1 : s.spillBytes;
        }
        a.receivedMs = endMs;
        return a;
    }

    private void start(AuditFacts a, OdStatements.Entry st) {
        if (pending.incrementAndGet() > MAX_PENDING) {
            pending.decrementAndGet();
            warn(pendingDropped, "QUERY_TERMINAL dropped: " + MAX_PENDING + " queries wait for their profile",
                    a.queryId);
            return;
        }
        try {
            timer.execute(() -> attempt(a, st, 0));
        } catch (RejectedExecutionException e) {
            pending.decrementAndGet();
            warn(pendingDropped, "QUERY_TERMINAL dropped: the collector stops", a.queryId);
        }
    }

    private void attempt(AuditFacts a, OdStatements.Entry st, int n) {
        ProfileDigest found = null;
        boolean giveUp = false;
        try {
            found = fe.profile(a.queryId);
        } catch (Throwable e) {
            // a profile that cannot be read or digested: the event goes without topOperators (R2-1)
            warn(profileFailed, "profile not read, QUERY_TERMINAL without topOperators", a.queryId + ": " + e);
            giveUp = true;
        }
        // 10.11: a profile without operators or still Running is not ready either (looked up again like a missing one)
        boolean ready = ProfileDigest.ready(found);
        if (!ready && n < PROFILE_RETRIES && !giveUp) {
            try {
                timer.schedule(() -> attempt(a, st, n + 1), profileRetryMs, TimeUnit.MILLISECONDS);
                return;
            } catch (RejectedExecutionException e) {
                // stopping: send what there is
            }
        }
        // 10.11: still not final after the retries: not available (D1216 item 4), not "available, empty" nor the
        // incomplete times of a running profile
        ProfileDigest profile = ProfileDigest.usable(found);
        if (found != null && profile == null) {
            warn(profileEmpty, notFinal(found), a.queryId);
        }
        pending.decrementAndGet();
        try {
            RuntimeEvents.Event e = terminalEvent(a, st, profile);
            terminals.incrementAndGet();
            sender.offer(e.key, e.json);
        } catch (Throwable e) {
            warn(buildFailed, "QUERY_TERMINAL not built", a.queryId + ": " + e);
        }
    }

    /**
     * The QUERY_TERMINAL of one query. For an od statement the audit path and the path from the end give the same
     * eventId: the same queryId and stream, the nativeEventId from the statement's registered StarRocks id and its one
     * terminal sequence ({@link OdStatements.Entry#terminalSequence}), attempt "0", the same eventType.
     */
    RuntimeEvents.Event terminalEvent(AuditFacts a, OdStatements.Entry st, ProfileDigest profile) {
        State state = st != null && st.terminal != null ? st.terminal
                : Outcomes.ofAudit(a, st == null ? null : st.cancelMessage);
        long seq = st == null ? 0 : st.terminalSequence();
        return RuntimeEvents.terminal(source, a, st, state, profile, redact(a.errorMessage), seq, clock.getAsLong());
    }

    // ---------------------------------------------------------------------------------------- PROGRESS_SNAPSHOT

    /** A sample of a running od statement (from the sampler of its Execute stream). */
    void sampled(OdStatements.Entry st, RuntimeSample s) {
        st.lastSample = s;
        if (sender == null || st.terminal != null) {
            return;     // no Kafka, or a late sample of a statement that has ended
        }
        long now = clock.getAsLong();
        if (now - st.lastSnapshotMs < config.kafkaSnapshotIntervalMs()) {
            return;
        }
        st.lastSnapshotMs = now;
        try {
            RuntimeEvents.Event e = RuntimeEvents.snapshot(source, st, config.serviceUser(), s,
                    st.sequence.getAndIncrement(), now);
            snapshots.incrementAndGet();
            sender.offer(e.key, e.json);
        } catch (Throwable e) {
            warn(buildFailed, "PROGRESS_SNAPSHOT not built", st.odQueryId + ": " + e);
        }
    }

    int pending() {
        return pending.get();
    }

    Map<String, String> status() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("od_kafka", sender == null ? "disabled" : config.kafkaBootstrapServers() + " " + config.kafkaTopic());
        m.put("od_events_terminal", String.valueOf(terminals.get()));
        m.put("od_events_terminal_without_audit", String.valueOf(terminalsWithoutAudit.get()));
        m.put("od_events_snapshot", String.valueOf(snapshots.get()));
        m.put("od_events_waiting_for_profile", String.valueOf(pending.get()));
        m.put("od_events_dropped_waiting", String.valueOf(pendingDropped.get()));
        m.put("od_events_late_audit", String.valueOf(lateAudits.get()));
        m.put("od_events_end_after_audit", String.valueOf(endsAfterAudit.get()));
        m.put("od_events_no_query_id", String.valueOf(noQueryId.get()));
        m.put("od_events_profile_failed", String.valueOf(profileFailed.get()));
        m.put("od_events_profile_empty", String.valueOf(profileEmpty.get()));
        m.put("od_events_build_failed", String.valueOf(buildFailed.get()));
        if (sender != null) {
            m.putAll(sender.status());
        }
        return m;
    }

    /**
     * R2-2: SHOW PLUGINS does not show the plugin's status (SR2 F3), so the plugin's timer calls this once a minute:
     * one INFO line with all the counters when any of them changed. Returns whether it wrote.
     */
    synchronized boolean logCountersIfChanged() {
        String now = status().toString();
        if (now.equals(lastCounters)) {
            return false;
        }
        lastCounters = now;
        LOG.info("od-runtime-collector counters {}", now);
        return true;
    }
}
