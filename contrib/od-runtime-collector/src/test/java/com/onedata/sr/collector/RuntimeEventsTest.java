// Copyright 2026 OneData. Licensed under the Apache License, Version 2.0.

package com.onedata.sr.collector;

import com.onedata.runtime.v1.State;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The C2 events against the platform's own samples (platform-runtime-events/, copied unchanged from perf's test
 * resources): the field names, their order and the value kinds of the envelope are those of the event a real
 * collector wrote (etlmeta-m3-samples.jsonl line 25) and of the PROGRESS_SNAPSHOT sample (line 30); the StarRocks
 * values are the K0b audit captures (k0-audit/). Revert items: K49 eventId of RuntimeIds (D1216), K32 the stream of
 * PROGRESS_SNAPSHOT, K33 the queryId of a direct query, K34 normalizedState at the top of the payload.
 */
public class RuntimeEventsTest {
    static final String M3 = "etlmeta-m3-samples.jsonl";
    static final String SCHEMA = "runtime-schema-samples.jsonl";
    static final String D108 = "contract-d108-samples.jsonl";
    /** fe_host of the K0b OpenSession answer (samples-k0b out/k0b-audit.txt). */
    static final String FE_HOST = "od-starrocks-fe.ws.com";
    static final RuntimeEvents.Source SRC = new RuntimeEvents.Source("onedata-dev", FE_HOST);
    /** K0b: od statement 565f2e17-... "select current_user()", StarRocks query 01a1fecd-dc2a-... */
    static final String OD_SR_ID = "01a1fecd-dc2a-7bfe-81f4-dc1ced036b55";
    static final String OD_QUERY_ID = "565f2e17-4c62-41ba-9ebb-2b71d51ad04e";
    /** K0b: a direct query of root ("select @@version_comment limit 1" of the mysql client). */
    static final String DIRECT_SR_ID = "01a1fece-2132-7f95-abc8-63e00fb280d1";
    static final long NOW = 1_795_276_266_700L;

    static OdStatements.Entry odEntry() {
        OdStatements.Entry e = new OdStatements.Entry(OD_QUERY_ID, "od-session-1",
                "od statement cancelled by the client (od cancel 1a2b3c4d)", NOW - 200);
        e.srQueryId = OD_SR_ID;
        e.authorizedUser = "'od_ops_user'@'%'";
        return e;
    }

    static Map<String, Object> odTerminal(State state, ProfileDigest profile, String error) throws Exception {
        AuditFacts a = TestJson.audit("audit-k0b.jsonl", OD_SR_ID);
        a.receivedMs = NOW;
        return TestJson.object(RuntimeEvents.terminal(SRC, a, odEntry(), state, profile, error, 3, NOW + 2).json);
    }

    static RuntimeSample sample() {
        return new RuntimeSample(60.0, 3, 5, 3_000_000L, 0L, 81_000_000L, null, 0L);
    }

    @Test
    public void testTheSamplesAreThePlatformsFiles() throws Exception {
        Assertions.assertEquals("e8f89b61e66d4da66f1eb2e3220f3940c0cbc82db87d60bda4af044b1a449a0d",
                TestJson.sha256("platform-runtime-events/" + M3));
        Assertions.assertEquals("cf82a2cc3e1d58f90c8cc431a5ca818ea15dd4b5d91251883d1416acae7c772b",
                TestJson.sha256("platform-runtime-events/" + SCHEMA));
        Assertions.assertEquals("8e0bdfa6a2079ae8464d4938a1467f9e97edb030425a465c2c14cdded28d41e7",
                TestJson.sha256("platform-runtime-events/" + D108));
    }

    @Test
    public void testTheTerminalEnvelopeIsShapedLikeTheCapturedCollectorEvent() throws Exception {
        Map<String, Object> sample = TestJson.platformEvent(M3, 25);
        Assertions.assertEquals("QUERY_TERMINAL", sample.get("eventType"));
        Assertions.assertEquals("lifecycle", sample.get("stream"));
        Map<String, Object> e = odTerminal(State.SUCCEEDED, null, null);
        Assertions.assertEquals(new ArrayList<>(sample.keySet()), new ArrayList<>(e.keySet()), "fields and order");
        for (String k : sample.keySet()) {
            Object want = sample.get(k);
            Object got = e.get(k);
            if (want != null && got != null) {
                Assertions.assertEquals(want.getClass(), got.getClass(), k);
            }
        }
        Assertions.assertEquals(1L, e.get("schemaVersion"));
        Assertions.assertEquals("QUERY_TERMINAL", e.get("eventType"));
        Assertions.assertEquals("STARROCKS", e.get("engine"));
        Assertions.assertEquals("KYUUBI", e.get("sourceMode"));
        Assertions.assertEquals("onedata-dev", e.get("clusterId"));
        Assertions.assertEquals(OD_QUERY_ID, e.get("queryId"));          // ExecuteRequest.query_id = custom_query_id
        Assertions.assertEquals("lifecycle", e.get("stream"));
        Assertions.assertEquals(3L, e.get("sequence"));
        Assertions.assertEquals(Instant.ofEpochMilli(NOW), Instant.parse((String) e.get("eventTime")));
        Instant.parse((String) e.get("ingestTime"));
        Assertions.assertEquals("sr-fe-" + FE_HOST, e.get("producerInstance"));
        Assertions.assertNull(e.get("gatewaySessionId"));               // C2: not carried
        Assertions.assertEquals(OD_QUERY_ID, e.get("gatewayOperationId")); // as the captured event
        Assertions.assertNull(e.get("engineSessionId"));
        Assertions.assertEquals(OD_SR_ID, e.get("engineExecutionId"));
    }

    /** The platform's eventId of a sample line, from its own fields (RuntimeIds: nativeEventId = sequence). */
    private static String platformEventId(Map<String, Object> ev) {
        return RuntimeEvents.eventId((String) ev.get("queryId"), (String) ev.get("stream"),
                String.valueOf(ev.get("sequence")), "0", (String) ev.get("eventType"));
    }

    @Test
    public void testTheEventIdIsTheAlgorithmOfRuntimeIds() throws Exception {
        // K49 (D1216). The algorithm reproduces the platform's ids byte for byte: etlmeta-m3-samples.jsonl line 18
        // (QUERY_TERMINAL, lifecycle, KYUUBI) and contract-d108-samples.jsonl line 5 (PROGRESS_SNAPSHOT, progress,
        // KYUUBI). Lines 24, 25 and 28-30 of etlmeta-m3-samples.jsonl do not come out with it (cause unknown, with the
        // platform; audit-b12 10.8), so they are not used here.
        Map<String, Object> terminal = TestJson.platformEvent(M3, 18);
        Assertions.assertEquals("QUERY_TERMINAL", terminal.get("eventType"));
        Assertions.assertEquals("lifecycle", terminal.get("stream"));
        Assertions.assertEquals(terminal.get("eventId"), platformEventId(terminal));
        Map<String, Object> progress = TestJson.platformEvent(D108, 5);
        Assertions.assertEquals("PROGRESS_SNAPSHOT", progress.get("eventType"));
        Assertions.assertEquals("progress", progress.get("stream"));
        Assertions.assertEquals(progress.get("eventId"), platformEventId(progress));

        // ours: nativeEventId <FE host>:<srQueryId>:<sequence>, attempt "0"
        Map<String, Object> e = odTerminal(State.SUCCEEDED, null, null);
        Assertions.assertEquals(RuntimeEvents.eventId(OD_QUERY_ID, "lifecycle", FE_HOST + ":" + OD_SR_ID + ":3", "0",
                "QUERY_TERMINAL"), e.get("eventId"));
        Assertions.assertTrue(((String) e.get("eventId")).matches("[0-9a-f]{64}"), "the form of the samples");
        Map<String, Object> s = TestJson.object(RuntimeEvents.snapshot(SRC, odEntry(), "onedata-sr", sample(), 3,
                NOW).json);
        Assertions.assertEquals(RuntimeEvents.eventId(OD_QUERY_ID, "progress", FE_HOST + ":" + OD_SR_ID + ":3", "0",
                "PROGRESS_SNAPSHOT"), s.get("eventId"));
        // the same sequence in the two streams: two ids
        Assertions.assertNotEquals(e.get("eventId"), s.get("eventId"));
        Assertions.assertThrows(IllegalArgumentException.class,
                () -> RuntimeEvents.eventId(OD_QUERY_ID, "lifecycle", " ", "0", "QUERY_TERMINAL"));
    }

    @Test
    public void testTheSnapshotIsShapedLikeTheProgressSample() throws Exception {
        Map<String, Object> sample = TestJson.platformEvent(M3, 30);
        Assertions.assertEquals("PROGRESS_SNAPSHOT", sample.get("eventType"));
        RuntimeEvents.Event ev = RuntimeEvents.snapshot(SRC, odEntry(), "onedata-sr", sample(), 1, NOW);
        Map<String, Object> e = TestJson.object(ev.json);
        Assertions.assertEquals(new ArrayList<>(sample.keySet()), new ArrayList<>(e.keySet()));
        Assertions.assertEquals(sample.get("stream"), e.get("stream"));
        Assertions.assertEquals("progress", e.get("stream"));
        Assertions.assertEquals("KYUUBI", e.get("sourceMode"));
        Assertions.assertEquals(OD_QUERY_ID, ev.key);
        Map<String, Object> payload = TestJson.obj(e.get("payload"));
        Assertions.assertEquals(List.of("starrocks"), new ArrayList<>(payload.keySet()));
        Map<String, Object> sr = TestJson.obj(payload.get("starrocks"));
        Assertions.assertEquals(List.of("srQueryId", "customQueryId", "feHost", "user", "authorizedUser", "metrics",
                "progress"), new ArrayList<>(sr.keySet()));
        Assertions.assertEquals("onedata-sr", sr.get("user"));
        Assertions.assertEquals("'od_ops_user'@'%'", sr.get("authorizedUser"));
        Map<String, Object> p = TestJson.obj(sr.get("progress"));
        Assertions.assertEquals(60.0, p.get("percent"));
        Assertions.assertEquals(3L, p.get("finishedOperators"));
        Assertions.assertEquals(5L, p.get("totalOperators"));
        Map<String, Object> m = TestJson.obj(sr.get("metrics"));
        Assertions.assertEquals(3_000_000L, m.get("scanRows"));
        Assertions.assertFalse(m.containsKey("peakMemoryBytes"), "no profile: not filled (C2)");
    }

    @Test
    public void testADirectQueryIsDirectStarRocks() throws Exception {
        Map<String, Object> hive = TestJson.platformEvent(SCHEMA, 5);
        Assertions.assertEquals("hive:cluster-a:hive-q1", hive.get("queryId"));
        AuditFacts a = TestJson.audit("audit-k0b.jsonl", DIRECT_SR_ID);
        a.receivedMs = NOW;
        RuntimeEvents.Event ev = RuntimeEvents.terminal(SRC, a, null, State.SUCCEEDED, null, null, 0, NOW);
        Map<String, Object> e = TestJson.object(ev.json);
        Assertions.assertEquals("DIRECT_STARROCKS", e.get("sourceMode"));
        // the DIRECT_HIVE form <engine>:<clusterId>:<engine id>
        Assertions.assertEquals("starrocks:onedata-dev:" + DIRECT_SR_ID, e.get("queryId"));
        Assertions.assertEquals(e.get("queryId"), ev.key);
        Assertions.assertEquals(0L, e.get("sequence"));
        Assertions.assertNull(e.get("gatewayOperationId"));
        Assertions.assertEquals("root", TestJson.obj(TestJson.obj(e.get("payload")).get("starrocks")).get("user"));
    }

    @Test
    public void testTheTerminalPayload() throws Exception {
        List<ProfileDigest.Operator> ops = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            ops.add(new ProfileDigest.Operator(i, "OP" + i, 1000L * (25 - i), i));
        }
        ProfileDigest d = new ProfileDigest(ops, 4096L);
        Map<String, Object> e = odTerminal(State.SUCCEEDED, d, null);
        Map<String, Object> payload = TestJson.obj(e.get("payload"));
        Assertions.assertEquals("SUCCEEDED", payload.get("normalizedState"));
        Assertions.assertFalse(payload.containsKey("errorMessage"), "no error: no errorMessage (as the samples)");
        Map<String, Object> sr = TestJson.obj(payload.get("starrocks"));
        Assertions.assertEquals(OD_SR_ID, sr.get("srQueryId"));
        Assertions.assertEquals(OD_QUERY_ID, sr.get("customQueryId"));
        Assertions.assertEquals(FE_HOST, sr.get("feHost"));
        Assertions.assertEquals("onedata-sr", sr.get("user"));                   // the K0b audit: the service account
        Assertions.assertEquals("'od_ops_user'@'%'", sr.get("authorizedUser")); // the impersonated user
        Assertions.assertEquals("FINISHED", sr.get("state"));
        Assertions.assertEquals(14L, sr.get("queryTimeMs"));                     // the K0b audit queryTime
        Assertions.assertEquals(4096L, TestJson.obj(sr.get("metrics")).get("peakMemoryBytes"));
        Map<String, Object> p = TestJson.obj(sr.get("progress"));
        Assertions.assertEquals(100.0, p.get("percent"));
        Assertions.assertEquals(25L, sr.get("totalOperators"));                   // before the cut
        List<?> top = (List<?>) sr.get("topOperators");
        Assertions.assertEquals(20, top.size());
        Assertions.assertEquals(List.of("nodeId", "name", "timeNs", "outputRows"),
                new ArrayList<>(TestJson.obj(top.get(0)).keySet()));
        Assertions.assertEquals(25_000L, TestJson.obj(top.get(0)).get("timeNs"));
        Assertions.assertEquals(Boolean.TRUE, sr.get("profileAvailable"));
        Assertions.assertFalse(e.toString().contains("select current_user()"), "no SQL text");
    }

    @Test
    public void testAFailedTerminalHasTheErrorAndNoProgress() throws Exception {
        String error = "Getting analyzing error. Detail message: Unknown table 'k0db.no_such_table'.";
        Map<String, Object> e = odTerminal(State.FAILED, null, error);
        Map<String, Object> payload = TestJson.obj(e.get("payload"));
        Assertions.assertEquals("FAILED", payload.get("normalizedState"));
        Assertions.assertEquals(error, payload.get("errorMessage"));
        Map<String, Object> sr = TestJson.obj(payload.get("starrocks"));
        Assertions.assertEquals("FAILED", sr.get("state"));
        Assertions.assertEquals(error, sr.get("errorMessage"));
        Assertions.assertFalse(sr.containsKey("progress"), "progress only when SUCCEEDED");
        Assertions.assertEquals(Boolean.FALSE, sr.get("profileAvailable"));
        Assertions.assertEquals(0L, sr.get("totalOperators"));
        Assertions.assertEquals(List.of(), sr.get("topOperators"));
        Assertions.assertEquals("CANCELLED", TestJson.obj(TestJson.obj(odTerminal(State.CANCELED, null, null)
                .get("payload")).get("starrocks")).get("state"));
    }
}
