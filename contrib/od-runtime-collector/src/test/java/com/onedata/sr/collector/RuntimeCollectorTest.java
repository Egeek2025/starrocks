// Copyright 2026 OneData. Licensed under the Apache License, Version 2.0.

package com.onedata.sr.collector;

import com.onedata.runtime.v1.State;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * Which queries become which events, with the K0b audit captures (k0-audit/audit-k0b.jsonl): the od statements
 * (customQueryId of a registered Execute), the OpenSession setup statements of the od sessions (EXECUTE AS, SET: the
 * captures have them with an empty customQueryId; their sessionId, not captured, is set here), and the direct queries
 * of root. Revert items: K42 the setup statements are taken for direct queries, K43 the profile is not waited for,
 * K44 a snapshot for every sample, K45 the od QUERY_TERMINAL ignores the state its Terminal reported; SR2 r1 R2-1:
 * K51 an od statement without AFTER_QUERY is not sent, K52 the audit does not claim the statement (sent twice), K53 a
 * profile that throws an Error loses the event; R2-2: K54 the counters are logged every minute, changed or not;
 * sr2c addendum: K56 the QUERY_TERMINAL from the end has no errorMessage, K57 the two paths take two sequences;
 * V1 (10.11): K58 a profile without operators is taken as ready, K59 it is sent as available.
 */
public class RuntimeCollectorTest {
    static final String K0B = "audit-k0b.jsonl";
    static final String OD_SESSION_FE_ID = "5f0c3a1e-0000-4000-8000-000000000001";

    static final class Recorder implements EventSender.Transport {
        final List<String> values = new CopyOnWriteArrayList<>();
        final List<String> keys = new CopyOnWriteArrayList<>();

        @Override
        public void send(String key, String value, Consumer<Exception> done) {
            keys.add(key);
            values.add(value);
            done.accept(null);
        }

        @Override
        public void close() {
        }
    }

    static final class Fe implements RuntimeCollector.Fe {
        final Map<String, ProfileDigest> profiles = new HashMap<>();
        final AtomicInteger lookups = new AtomicInteger();
        /** The profile appears at this lookup (1-based); 0: never. */
        volatile int profileAtLookup;
        /** Thrown by every lookup when set (R2-1: a profile that cannot be read or digested). */
        volatile Error profileError;
        /** 10.11: lookups before this one (1-based) find the profile without operators; 0: no such phase. */
        volatile int emptyBeforeLookup;
        /** Q-V1-2: lookups before this one (1-based) find {@link #runningProfile}; 0: no such phase. */
        volatile int runningBeforeLookup;
        volatile ProfileDigest runningProfile;

        @Override
        public ProfileDigest profile(String srQueryId) {
            int n = lookups.incrementAndGet();
            if (profileError != null) {
                throw profileError;
            }
            if (emptyBeforeLookup > 0 && n < emptyBeforeLookup) {
                return new ProfileDigest(List.of(), 1024L);     // in ProfileManager, no operator in its tree
            }
            if (runningBeforeLookup > 0 && n < runningBeforeLookup) {
                return runningProfile;
            }
            return profileAtLookup > 0 && n >= profileAtLookup ? profiles.get(srQueryId) : null;
        }

        @Override
        public String redactCredentials(String text) {
            return text;
        }
    }

    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor();
    private final Recorder recorder = new Recorder();
    private final EventSender sender = new EventSender(recorder, 100);
    private final Fe fe = new Fe();
    private final AtomicLong now = new AtomicLong(1_795_276_266_537L);

    @AfterEach
    public void tearDown() {
        timer.shutdownNow();
        sender.close();
    }

    private RuntimeCollector collector(EventSender s) {
        Map<String, String> m = new HashMap<>();
        m.put(CollectorConfig.PORT, "9070");
        m.put(CollectorConfig.TOKEN_FILE, "/opt/starrocks/fe/conf/od-exec.token");
        m.put(CollectorConfig.SERVICE_USER, "onedata-sr");
        m.put(CollectorConfig.CLUSTER_ID, "onedata-dev");
        m.put(CollectorConfig.KAFKA_BOOTSTRAP_SERVERS, "od-kafka:9092");
        RuntimeCollector c = new RuntimeCollector(CollectorConfig.parse(m), RuntimeEventsTest.FE_HOST, fe, s, timer,
                now::get);
        c.profileRetryMs = 10;
        if (s != null) {
            s.start();
        }
        return c;
    }

    private List<Map<String, Object>> events(int n) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 5000;
        while (recorder.values.size() < n && System.currentTimeMillis() < deadline) {
            Thread.sleep(5);
        }
        Thread.sleep(100);      // nothing more comes
        List<Map<String, Object>> out = new ArrayList<>();
        for (String v : recorder.values) {
            out.add(TestJson.object(v));
        }
        return out;
    }

    private static Map<String, Object> starrocks(Map<String, Object> e) {
        return TestJson.obj(TestJson.obj(e.get("payload")).get("starrocks"));
    }

    private static OdStatements.Entry od(RuntimeCollector c, String odQueryId, String srQueryId) {
        OdStatements.Entry e = new OdStatements.Entry(odQueryId, "od-1",
                "od statement cancelled by the client (od cancel 1a2b3c4d)", 1_795_276_266_537L);
        e.srQueryId = srQueryId;
        e.authorizedUser = "'od_ops_user'@'%'";
        c.statements.put(e);
        return e;
    }

    @Test
    public void testOdSetupAndDirectQueries() throws Exception {
        RuntimeCollector c = collector(sender);
        c.statements.addSession(OD_SESSION_FE_ID);
        od(c, "565f2e17-4c62-41ba-9ebb-2b71d51ad04e", "01a1fecd-dc2a-7bfe-81f4-dc1ced036b55").terminal =
                State.SUCCEEDED;
        // the setup statements of that od session: EXECUTE AS and SET enable_profile
        String[] setupStatements = {"01a1fecd-da1a-7f14-8edd-02e4026635ba", "01a1fecd-dba7-71c8-b2f6-192d383bcdf2"};
        for (String id : setupStatements) {
            AuditFacts setup = TestJson.audit(K0B, id);
            setup.sessionId = OD_SESSION_FE_ID;
            c.afterQuery(setup);
        }
        AuditFacts odQuery = TestJson.audit(K0B, "01a1fecd-dc2a-7bfe-81f4-dc1ced036b55");
        odQuery.sessionId = OD_SESSION_FE_ID;
        c.afterQuery(odQuery);
        c.afterQuery(TestJson.audit(K0B, "01a1fece-2132-7f95-abc8-63e00fb280d1"));   // root, direct
        AuditFacts internal = TestJson.audit(K0B, "01a1fece-2151-70e6-8c65-979ec801b3f4");
        internal.querySource = "INTERNAL";
        c.afterQuery(internal);

        List<Map<String, Object>> ev = events(2);
        Assertions.assertEquals(2, ev.size(), recorder.values::toString);
        Map<String, Object> o = ev.stream().filter(e -> "KYUUBI".equals(e.get("sourceMode"))).findFirst()
                .orElseThrow();
        Assertions.assertEquals("565f2e17-4c62-41ba-9ebb-2b71d51ad04e", o.get("queryId"));
        Assertions.assertEquals("QUERY_TERMINAL", o.get("eventType"));
        Map<String, Object> d = ev.stream().filter(e -> "DIRECT_STARROCKS".equals(e.get("sourceMode"))).findFirst()
                .orElseThrow();
        Assertions.assertEquals("starrocks:onedata-dev:01a1fece-2132-7f95-abc8-63e00fb280d1", d.get("queryId"));
        Assertions.assertTrue(recorder.keys.contains("565f2e17-4c62-41ba-9ebb-2b71d51ad04e"));
    }

    @Test
    public void testTheOdTerminalReportsTheStateOfItsTerminal() throws Exception {
        RuntimeCollector c = collector(sender);
        // a cancel that came too late: the Terminal said SUCCEEDED, the audit says EOF
        od(c, "b8d28afe-6c34-46ab-b0c0-f85199390e74", "01a1fece-4e51-7db1-b4cd-3ac28bead268").terminal =
                State.SUCCEEDED;
        c.afterQuery(TestJson.audit(K0B, "01a1fece-4e51-7db1-b4cd-3ac28bead268"));
        // a cancel the FE did: the Terminal said CANCELED; the audit says ERR with the FE's kill text
        od(c, "fac0dd78-50a7-4024-bd82-c28907909756", "01a1fecf-03c5-794d-b28a-60c0dee71224").terminal =
                State.CANCELED;
        AuditFacts cancelled = TestJson.audit(K0B, "01a1fecf-03c5-794d-b28a-60c0dee71224");
        cancelled.state = "ERR";
        cancelled.errorMessage = "od statement cancelled by the client (od cancel 1a2b3c4d)";
        c.afterQuery(cancelled);
        List<Map<String, Object>> ev = events(2);
        Map<String, String> states = new HashMap<>();
        for (Map<String, Object> e : ev) {
            states.put((String) e.get("queryId"), (String) TestJson.obj(e.get("payload")).get("normalizedState"));
        }
        Assertions.assertEquals("SUCCEEDED", states.get("b8d28afe-6c34-46ab-b0c0-f85199390e74"));
        Assertions.assertEquals("CANCELED", states.get("fac0dd78-50a7-4024-bd82-c28907909756"));
    }

    @Test
    public void testTheTerminalStateOutranksTheAudit() throws Exception {
        RuntimeCollector c = collector(sender);
        // the Terminal said FAILED (the FE's error had no kill text of this statement): the audit must not say more
        OdStatements.Entry e = od(c, "fac0dd78-50a7-4024-bd82-c28907909756", "01a1fecf-03c5-794d-b28a-60c0dee71224");
        e.terminal = State.FAILED;
        AuditFacts a = TestJson.audit(K0B, "01a1fecf-03c5-794d-b28a-60c0dee71224");
        a.state = "ERR";
        a.errorMessage = "killed manually: KILL QUERY 42";
        c.afterQuery(a);
        Assertions.assertEquals("FAILED", TestJson.obj(events(1).get(0).get("payload")).get("normalizedState"));
    }

    @Test
    public void testTheProfileIsWaitedFor() throws Exception {
        RuntimeCollector c = collector(sender);
        String sr = "01a1fecd-dc9e-7421-a09e-980a717927c2";
        fe.profiles.put(sr, new ProfileDigest(List.of(new ProfileDigest.Operator(0, "CONNECTOR_SCAN", 900, 3)),
                1024L));
        fe.profileAtLookup = 3;     // K0b: never at AFTER_QUERY; here after two more lookups
        od(c, "cb497c72-bc70-473e-b02d-7921b24a145b", sr).terminal = State.SUCCEEDED;
        c.afterQuery(TestJson.audit(K0B, sr));
        Map<String, Object> sr0 = starrocks(events(1).get(0));
        Assertions.assertEquals(Boolean.TRUE, sr0.get("profileAvailable"));
        Assertions.assertEquals(1L, sr0.get("totalOperators"));
        Assertions.assertEquals(3, fe.lookups.get());
        Assertions.assertEquals(0, c.pending());
    }

    @Test
    public void testWithoutAProfileOnlyTheMetricsGoAfterTheRetries() throws Exception {
        RuntimeCollector c = collector(sender);
        fe.profileAtLookup = 0;
        c.afterQuery(TestJson.audit(K0B, "01a1fece-3ceb-7f6c-bae4-2e4aa8357cb5"));   // root, select sleep(10)
        Map<String, Object> sr0 = starrocks(events(1).get(0));
        Assertions.assertEquals(Boolean.FALSE, sr0.get("profileAvailable"));
        Assertions.assertEquals(10_024L, sr0.get("queryTimeMs"));
        Assertions.assertEquals(1 + RuntimeCollector.PROFILE_RETRIES, fe.lookups.get(), "D1180, Q-V1-2: 12 retries");
    }

    @Test
    public void testASnapshotEveryTenSeconds() throws Exception {
        RuntimeCollector c = collector(sender);
        OdStatements.Entry e = od(c, "fac0dd78-50a7-4024-bd82-c28907909756", "01a1fecf-03c5-794d-b28a-60c0dee71224");
        RuntimeSample s = RuntimeEventsTest.sample();
        long start = now.get();
        for (long t = 2_000; t <= 21_000; t += 2_000) {     // a sample every 2 s (od.exec.progress_interval_ms)
            now.set(start + t);
            c.sampled(e, s);
        }
        List<Map<String, Object>> ev = events(2);
        Assertions.assertEquals(2, ev.size(), "at 10 s and at 20 s");
        Assertions.assertEquals(0L, ev.get(0).get("sequence"));
        Assertions.assertEquals(1L, ev.get(1).get("sequence"));
        Assertions.assertEquals("progress", ev.get(0).get("stream"));
        e.terminal = State.SUCCEEDED;
        now.set(start + 40_000);
        c.sampled(e, s);
        Assertions.assertEquals(2, events(2).size(), "no snapshot after the end");
    }

    @Test
    public void testKafkaOffSendsNothing() throws Exception {
        RuntimeCollector c = collector(null);
        Assertions.assertFalse(c.enabled());
        c.afterQuery(TestJson.audit(K0B, "01a1fece-2132-7f95-abc8-63e00fb280d1"));
        Assertions.assertEquals(0, c.pending());
        Assertions.assertEquals("disabled", c.status().get("od_kafka"));
    }

    // ------------------------------------------------------------------------------------- SR2 r1 R2-1, R2-2

    /**
     * The SR2 field run F1: od statement 438e4291-621e-45f1-aa8b-e91a34cfc990 (StarRocks 01a200e8-4d52-7c79-999a-
     * 2e95a46d2456, count(*) over 2e9 rows, 18 s, SUCCEEDED) ended in the first minute after INSTALL PLUGIN; the FE
     * audited it, but AuditEventProcessor had not put the plugin into its list yet (UPDATE_PLUGIN_INTERVAL_MS), so no
     * AFTER_QUERY reached the plugin and nothing was sent. Here: the end of its stream and no audit event at all.
     */
    private static OdStatements.Entry f1(RuntimeCollector c) {
        OdStatements.Entry e = od(c, "438e4291-621e-45f1-aa8b-e91a34cfc990", "01a200e8-4d52-7c79-999a-2e95a46d2456");
        // its last sample in the field (out-sr2.tgz sr2-progress.txt, PROGRESS seq=9)
        e.lastSample = new RuntimeSample(0.0, 0, 6, 0L, 0L, 15_601_606_872L, 0L, 0L);
        e.terminal = State.SUCCEEDED;
        return e;
    }

    @Test
    public void testAnOdStatementWithoutAuditIsStillSent() throws Exception {
        // K51
        RuntimeCollector c = collector(sender);
        c.auditWaitMs = 50;
        OdStatements.Entry e = f1(c);
        c.ended(e, "onedata-sr", null, null, e.startMs + 18_057);
        List<Map<String, Object>> ev = events(1);
        Assertions.assertEquals(1, ev.size(), recorder.values::toString);
        Map<String, Object> t = ev.get(0);
        Assertions.assertEquals("QUERY_TERMINAL", t.get("eventType"));
        Assertions.assertEquals("KYUUBI", t.get("sourceMode"));
        Assertions.assertEquals("438e4291-621e-45f1-aa8b-e91a34cfc990", t.get("queryId"));
        Assertions.assertEquals("SUCCEEDED", TestJson.obj(t.get("payload")).get("normalizedState"));
        Map<String, Object> sr = starrocks(t);
        Assertions.assertEquals("01a200e8-4d52-7c79-999a-2e95a46d2456", sr.get("srQueryId"));
        Assertions.assertEquals("onedata-sr", sr.get("user"));
        Assertions.assertEquals("'od_ops_user'@'%'", sr.get("authorizedUser"));
        Assertions.assertEquals(18_057L, sr.get("queryTimeMs"));
        Assertions.assertEquals(15_601_606_872L, TestJson.obj(sr.get("metrics")).get("cpuNanos"));
        Assertions.assertEquals(1, c.terminalsWithoutAudit.get());
        // the audit event that comes after all the same: not a second QUERY_TERMINAL
        AuditFacts late = TestJson.audit(K0B, "01a1fecd-dc9e-7421-a09e-980a717927c2");
        late.queryId = "01a200e8-4d52-7c79-999a-2e95a46d2456";
        late.customQueryId = "438e4291-621e-45f1-aa8b-e91a34cfc990";
        c.afterQuery(late);
        Assertions.assertEquals(1, events(1).size());
        Assertions.assertEquals(1, c.lateAudits.get());
    }

    @Test
    public void testTheAuditFirstMeansOneEvent() throws Exception {
        // K52
        RuntimeCollector c = collector(sender);
        c.auditWaitMs = 50;
        OdStatements.Entry e = od(c, "cb497c72-bc70-473e-b02d-7921b24a145b", "01a1fecd-dc9e-7421-a09e-980a717927c2");
        e.terminal = State.SUCCEEDED;
        c.afterQuery(TestJson.audit(K0B, "01a1fecd-dc9e-7421-a09e-980a717927c2"));
        c.ended(e, "onedata-sr", null, null, e.startMs + 79);
        Thread.sleep(300);      // longer than the audit wait and the profile retries
        Assertions.assertEquals(1, events(1).size(), recorder.values::toString);
        Assertions.assertEquals(0, c.terminalsWithoutAudit.get());
        Assertions.assertEquals(1, c.endsAfterAudit.get(), "the end after the audit is counted");
    }

    @Test
    public void testAProfileThatFailsStillSendsTheTerminal() throws Exception {
        // K53: the event goes without topOperators
        RuntimeCollector c = collector(sender);
        fe.profileError = new NoClassDefFoundError("com/starrocks/common/util/RuntimeProfileParser");
        od(c, "cb497c72-bc70-473e-b02d-7921b24a145b", "01a1fecd-dc9e-7421-a09e-980a717927c2").terminal =
                State.SUCCEEDED;
        c.afterQuery(TestJson.audit(K0B, "01a1fecd-dc9e-7421-a09e-980a717927c2"));
        List<Map<String, Object>> ev = events(1);
        Assertions.assertEquals(1, ev.size());
        Assertions.assertEquals(Boolean.FALSE, starrocks(ev.get(0)).get("profileAvailable"));
        Assertions.assertEquals(1, c.profileFailed.get());
        Assertions.assertEquals(1, fe.lookups.get(), "not retried");
        Assertions.assertEquals(0, c.pending());
    }

    @Test
    public void testTheCountersAreLoggedWhenTheyChange() throws Exception {
        // K54 (R2-2)
        RuntimeCollector c = collector(sender);
        Assertions.assertTrue(c.logCountersIfChanged(), "the first minute");
        Assertions.assertFalse(c.logCountersIfChanged(), "nothing changed");
        c.afterQuery(TestJson.audit(K0B, "01a1fece-2132-7f95-abc8-63e00fb280d1"));
        events(1);
        Assertions.assertTrue(c.logCountersIfChanged(), "a QUERY_TERMINAL was sent");
        Map<String, String> s = c.status();
        for (String k : new String[] {"od_kafka_sent", "od_kafka_dropped", "od_kafka_failed",
                "od_events_waiting_for_profile", "od_events_terminal_without_audit"}) {
            Assertions.assertTrue(s.containsKey(k), k);
        }
    }

    // ------------------------------------------------------------------------------------- sr2c addendum

    /** The FAILED and TIMEOUT Terminals of the SR2 field run (out-sr2.tgz sr2-ends.txt), as the od entry got them. */
    static final String[][] FIELD_ERRORS = {
        {"ERR_BAD_DB_ERROR", "Getting analyzing error. Detail message: Unknown database 'no_such_db_zz'."},
        {"ERR_TIMEOUT", "Query reached its timeout of 1 seconds, please increase the 'query_timeout' session variable "
                + "and retry"},
    };

    @Test
    public void testTheTerminalFromTheEndCarriesTheError() throws Exception {
        // K56: FAILED, TIMEOUT and CANCELED have payload.errorMessage equal to payload.starrocks.errorMessage
        RuntimeCollector c = collector(sender);
        c.auditWaitMs = 20;
        State[] states = {State.FAILED, State.TIMEOUT, State.CANCELED};
        String[][] errors = {FIELD_ERRORS[0], FIELD_ERRORS[1],
            {"", "od statement cancelled by the client (od cancel 731183fa)"}};   // SR2 T3
        for (int i = 0; i < states.length; i++) {
            OdStatements.Entry e = od(c, "od-end-" + i, "01a200e8-e909-7684-8417-f5d9a517bf0" + i);
            e.terminal = states[i];
            c.ended(e, "onedata-sr", errors[i][0], errors[i][1], e.startMs + 64);
        }
        List<Map<String, Object>> ev = events(3);
        Assertions.assertEquals(3, ev.size(), recorder.values::toString);
        for (Map<String, Object> t : ev) {
            int i = Integer.parseInt(((String) t.get("queryId")).substring("od-end-".length()));
            Map<String, Object> payload = TestJson.obj(t.get("payload"));
            Assertions.assertEquals(states[i].name(), payload.get("normalizedState"));
            Assertions.assertEquals(errors[i][1], payload.get("errorMessage"), "top-level errorMessage");
            Assertions.assertEquals(payload.get("errorMessage"), starrocks(t).get("errorMessage"));
        }
        Assertions.assertEquals(3, c.terminalsWithoutAudit.get());
        // SUCCEEDED from the end: no errorMessage (as the samples)
        recorder.values.clear();
        OdStatements.Entry ok = f1(c);
        c.ended(ok, "onedata-sr", null, null, ok.startMs + 18_057);
        Assertions.assertFalse(TestJson.obj(events(1).get(0).get("payload")).containsKey("errorMessage"));
    }

    @Test
    public void testBothPathsGiveTheSameEventId() throws Exception {
        // K57: were both sent, the downstream would deduplicate them by eventId
        RuntimeCollector c = collector(sender);
        OdStatements.Entry e = f1(c);
        RuntimeSample s = e.lastSample;
        c.sampled(e, s);                                    // no snapshot (within 10 s), the sequence is untouched
        e.sequence.set(1);                                  // one PROGRESS_SNAPSHOT went out (seq 0), as in the field
        AuditFacts audit = TestJson.audit(K0B, "01a1fecd-dc9e-7421-a09e-980a717927c2");
        audit.queryId = e.srQueryId;
        audit.customQueryId = e.odQueryId;
        audit.receivedMs = e.startMs + 18_100;
        AuditFacts end = RuntimeCollector.fromTheEnd(e, "onedata-sr", null, null, e.startMs + 18_057);
        Map<String, Object> fromAudit = TestJson.object(c.terminalEvent(audit, e, null).json);
        Map<String, Object> fromEnd = TestJson.object(c.terminalEvent(end, e, null).json);
        Assertions.assertEquals(1L, fromAudit.get("sequence"));
        Assertions.assertEquals(fromAudit.get("sequence"), fromEnd.get("sequence"));
        Assertions.assertEquals(fromAudit.get("eventId"), fromEnd.get("eventId"));
        Assertions.assertEquals(RuntimeEvents.eventId(e.odQueryId, "lifecycle",
                RuntimeEventsTest.FE_HOST + ":" + e.srQueryId + ":1", "0", "QUERY_TERMINAL"), fromEnd.get("eventId"));
        Assertions.assertEquals(fromAudit.get("engineExecutionId"), fromEnd.get("engineExecutionId"));
        // the audit's query id is the execution id when the FE retried the statement: the registered id is kept
        audit.queryId = "01a200e8-4d52-7c79-999a-2e95a46d2457";
        Assertions.assertEquals(fromEnd.get("eventId"), TestJson.object(c.terminalEvent(audit, e, null).json)
                .get("eventId"));
    }

    // ------------------------------------------------------------------------------ V1: a profile without operators

    /**
     * V1 (audit-b12 10.11): a long query had profileAvailable=true and topOperators=[]: ProfileManager held its
     * element, but the digest had no operator. The stand-in here is such a digest (no profile text was captured yet).
     */
    private RuntimeCollector withAnEmptyProfile(int emptyBeforeLookup) throws Exception {
        RuntimeCollector c = collector(sender);
        String sr = "01a1fecd-dc9e-7421-a09e-980a717927c2";
        fe.profiles.put(sr, new ProfileDigest(List.of(
                new ProfileDigest.Operator(4, "AGGREGATE_BLOCKING", 11_246_051_450L, 1)), 76_143L));
        fe.profileAtLookup = 1;
        fe.emptyBeforeLookup = emptyBeforeLookup;
        od(c, "cb497c72-bc70-473e-b02d-7921b24a145b", sr).terminal = State.SUCCEEDED;
        c.afterQuery(TestJson.audit(K0B, sr));
        return c;
    }

    @Test
    public void testAnEmptyProfileIsLookedUpAgain() throws Exception {
        // K58
        withAnEmptyProfile(Integer.MAX_VALUE);
        events(1);
        Assertions.assertEquals(1 + RuntimeCollector.PROFILE_RETRIES, fe.lookups.get(), "retried like a missing one");
    }

    @Test
    public void testAProfileThatStaysEmptyIsNotAvailable() throws Exception {
        // K59
        RuntimeCollector c = withAnEmptyProfile(Integer.MAX_VALUE);
        Map<String, Object> sr = starrocks(events(1).get(0));
        Assertions.assertEquals(Boolean.FALSE, sr.get("profileAvailable"));
        Assertions.assertEquals(0L, sr.get("totalOperators"));
        Assertions.assertEquals(List.of(), sr.get("topOperators"));
        Assertions.assertEquals(1, c.profileEmpty.get());
        Assertions.assertEquals(0, c.pending());
    }

    @Test
    public void testOperatorsThatComeDuringTheRetriesAreSent() throws Exception {
        // K58: empty at the first two lookups, the operators at the third
        RuntimeCollector c = withAnEmptyProfile(3);
        Map<String, Object> sr = starrocks(events(1).get(0));
        Assertions.assertEquals(Boolean.TRUE, sr.get("profileAvailable"));
        Assertions.assertEquals(1L, sr.get("totalOperators"));
        List<?> top = (List<?>) sr.get("topOperators");
        Assertions.assertEquals("AGGREGATE_BLOCKING", TestJson.obj(top.get(0)).get("name"));
        Assertions.assertEquals(3, fe.lookups.get());
        Assertions.assertEquals(0, c.profileEmpty.get());
    }

    // ------------------------------------------- Q-V1-2: Query State Running is not final, 12 retries 1 s apart

    /**
     * The t0 profile (real sample) at the lookups from runningBeforeLookup on, its Running variant before (t0 with one
     * field changed, not captured). Two independent real samples put together, NOT the same query: the audit line is
     * audit-k0b.jsonl line 9 (od statement cb497c72, srQueryId 01a1fecd-dc9e-..., state EOF, queryTime 79, K0b), the
     * profile is 01a201c2's (2026-11-22). The fake FE hands the profile out under the audit's srQueryId; nothing here
     * relies on the two ids, or on any time or count of the audit and the profile, being the same.
     */
    private RuntimeCollector withARunningProfile(int runningBeforeLookup) throws Exception {
        RuntimeCollector c = collector(sender);
        String sr = "01a1fecd-dc9e-7421-a09e-980a717927c2";     // audit-k0b.jsonl line 9
        fe.profiles.put(sr, ProfileDigestRealSamplesTest.finalDigest());
        fe.runningProfile = ProfileDigestRealSamplesTest.runningDigest();    // t0 with one field changed
        fe.profileAtLookup = 1;
        fe.runningBeforeLookup = runningBeforeLookup;
        od(c, "cb497c72-bc70-473e-b02d-7921b24a145b", sr).terminal = State.SUCCEEDED;
        c.afterQuery(TestJson.audit(K0B, sr));
        return c;
    }

    @Test
    public void testARunningProfileIsWaitedForTheFinishedOne() throws Exception {
        // K62: Running at the first two lookups, Finished at the third; the Finished one is sent
        RuntimeCollector c = withARunningProfile(3);
        Map<String, Object> sr = starrocks(events(1).get(0));
        Assertions.assertEquals(3, fe.lookups.get(), "looked up again while Running");
        Assertions.assertEquals(Boolean.TRUE, sr.get("profileAvailable"));
        Assertions.assertEquals(6L, sr.get("totalOperators"));
        Map<String, Object> top = TestJson.obj(((List<?>) sr.get("topOperators")).get(0));
        Assertions.assertEquals("AGGREGATE_BLOCKING", top.get("name"));
        Assertions.assertEquals(0, c.profileEmpty.get());
        Assertions.assertEquals(0, c.pending());
    }

    @Test
    public void testAProfileThatStaysRunningIsNotAvailable() throws Exception {
        // K62, K63: Running at every lookup; after 12 retries profileAvailable=false, counted
        RuntimeCollector c = withARunningProfile(Integer.MAX_VALUE);
        Map<String, Object> sr = starrocks(events(1).get(0));
        Assertions.assertEquals(13, fe.lookups.get(), "the first lookup and 12 retries");
        Assertions.assertEquals(Boolean.FALSE, sr.get("profileAvailable"));
        Assertions.assertEquals(0L, sr.get("totalOperators"));
        Assertions.assertEquals(List.of(), sr.get("topOperators"));
        Assertions.assertEquals(1, c.profileEmpty.get());
        Assertions.assertEquals(0, c.pending());
    }

    @Test
    public void testTheWarnNamesTheRetriesAndTheState() throws Exception {
        // K63: the WARN of od_events_profile_empty says how often it was looked up
        String w = RuntimeCollector.notFinal(ProfileDigestRealSamplesTest.runningDigest());
        Assertions.assertTrue(w.contains("after 12 retries 1000 ms apart"), w);
        Assertions.assertTrue(w.contains("operators 6, Query State Running"), w);
    }
}
