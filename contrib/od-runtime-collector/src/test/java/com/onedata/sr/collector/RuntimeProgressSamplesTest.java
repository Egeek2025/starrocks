// Copyright 2026 OneData. Licensed under the Apache License, Version 2.0.

package com.onedata.sr.collector;

import com.onedata.runtime.v1.State;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/**
 * The running progress of audit-b12 10.12 (V1 TC-282) on the FE's own analyzer JSON: /api/query/progress, which is
 * ExplainAnalyzer.analyze(plan, profile) as FeInternals.sample calls it, captured every ~3 s on the development FE
 * (2026-11-22/23, profile-samples/running/, copied unchanged, sha256 checked). A: count(*) over 1e10 rows (5 plan
 * nodes, 30 s); B: count(*), sum(generate_series % 7) over 4e9 rows (6 plan nodes, 73 s). With Query State still
 * Running the FE says N/N from t23 on (the running operators have neither IsRunning nor CloseTime); a running sample
 * must stay below 100 (K65), a Finished one is 100 (K66), a missing state counts as running (K67).
 */
public class RuntimeProgressSamplesTest {
    static final String DIR = "profile-samples/running/";

    static String json(String name) throws IOException {
        List<String> l = TestJson.lines(DIR + name);
        Assertions.assertEquals(1, l.size(), "one line of JSON: " + name);
        return l.get(0);
    }

    private static Double percent(String name) throws IOException {
        long[] c = RuntimeSample.progressOf(json(name));
        return RuntimeSample.percentOf(c[0], c[1]);
    }

    @Test
    public void testTheSamplesAreTheCapturedFiles() throws Exception {
        String[][] want = {
            {"A-t20-progress.json", "fe0115175f4c9b0a2cb92a620687f4ddb09eb998ce22ee44b42539c579589014"},
            {"A-t23-progress.json", "7140896459b05b6280a516d39590f6ab78faeacbd3817449a1f98cad24e0fed3"},
            {"A-t27-progress.json", "7140896459b05b6280a516d39590f6ab78faeacbd3817449a1f98cad24e0fed3"},
            {"A-final-progress.json", "043453600ac60cdf1cb5b13e9724281867edd8130869cef42d152b90d133f433"},
            {"B-t20-progress.json", "313389c5b47611d8ebc57a2353333c932af73d1409aee1e8b500786f984de9e5"},
            {"B-t23-progress.json", "202a83f7f21ed0aa29a04fa43bfa11e7aaa245edaa76f52e75b6e21843c48ae3"},
            {"B-t69-progress.json", "202a83f7f21ed0aa29a04fa43bfa11e7aaa245edaa76f52e75b6e21843c48ae3"},
            {"B-final-progress.json", "ee982688c32c7923bfbec87a104b638d7449a9eb071c28fbae10ba7d6325e83c"},
            {"A-t20-profile.txt", "7f9873a55fd03968cb24a3b9abffcdd4fd25aee50a4a425e12b83b3822c53626"},
        };
        for (String[] w : want) {
            Assertions.assertEquals(w[1], TestJson.sha256(DIR + w[0]), w[0]);
        }
    }

    @Test
    public void testARunningFullCountStaysBelowTheTotal() throws Exception {
        // K65: the FE's own N/N while Running (A t23, t27; B t23 and still at t69) becomes N-1/N
        String[] running = {"A-t23-progress.json", "A-t27-progress.json", "B-t23-progress.json",
            "B-t69-progress.json"};
        for (String name : running) {
            String j = json(name);
            Assertions.assertEquals("Running", RuntimeSample.stateOf(j), name);
            long[] raw = ProfileDigest.operatorCounts(j);
            Assertions.assertEquals(raw[1], raw[0], "the FE says all finished: " + name);
            long[] c = RuntimeSample.progressOf(j);
            Assertions.assertEquals(raw[1] - 1, c[0], name);
            Assertions.assertEquals(raw[1], c[1], name);
            Assertions.assertTrue(RuntimeSample.percentOf(c[0], c[1]) < 100.0, name);
        }
    }

    @Test
    public void testRunningBelowTheTotalIsUnchanged() throws Exception {
        // A t20 0/5, B t20 0/6 (the operators are only starting to show in the profile)
        Assertions.assertArrayEquals(new long[] {0, 5}, RuntimeSample.progressOf(json("A-t20-progress.json")));
        Assertions.assertArrayEquals(new long[] {0, 6}, RuntimeSample.progressOf(json("B-t20-progress.json")));
        Assertions.assertEquals(0.0, percent("B-t20-progress.json"));
    }

    @Test
    public void testAFinishedProfileIsStill100() throws Exception {
        // K66
        Assertions.assertEquals("Finished", RuntimeSample.stateOf(json("A-final-progress.json")));
        Assertions.assertArrayEquals(new long[] {5, 5}, RuntimeSample.progressOf(json("A-final-progress.json")));
        Assertions.assertArrayEquals(new long[] {6, 6}, RuntimeSample.progressOf(json("B-final-progress.json")));
        Assertions.assertEquals(100.0, percent("A-final-progress.json"));
        Assertions.assertEquals(100.0, percent("B-final-progress.json"));
    }

    @Test
    public void testTheEdgesOfTheClamp() {
        // numbers, not FE text: one plan node (K65), no operators, no Query State (K67), Error
        Assertions.assertEquals(0, RuntimeSample.clampRunning(1, 1, "Running"), "one node: 0 until the terminal");
        Assertions.assertEquals(0, RuntimeSample.clampRunning(0, 0, "Running"));
        Assertions.assertNull(RuntimeSample.percentOf(RuntimeSample.clampRunning(0, 0, "Running"), 0));
        Assertions.assertEquals(4, RuntimeSample.clampRunning(5, 5, null), "no Query State: still registered");
        Assertions.assertEquals(3, RuntimeSample.clampRunning(3, 5, null));
        Assertions.assertEquals(4, RuntimeSample.clampRunning(5, 5, "Error"), "Error is not Finished");
        Assertions.assertEquals(5, RuntimeSample.clampRunning(5, 5, "Finished"));
        Assertions.assertNull(RuntimeSample.stateOf(null));
        Assertions.assertNull(RuntimeSample.progressOf(null));
    }

    @Test
    public void testTheTwoQueriesInTheirOrder() throws Exception {
        // K65: every running sample below 100, the Finished one at 100
        String[] a = {"A-t20-progress.json", "A-t23-progress.json", "A-t27-progress.json", "A-final-progress.json"};
        double[] wantA = {0.0, 80.0, 80.0, 100.0};
        for (int i = 0; i < a.length; i++) {
            Assertions.assertEquals(wantA[i], percent(a[i]), 1e-9, a[i]);
        }
        String[] b = {"B-t20-progress.json", "B-t23-progress.json", "B-t69-progress.json", "B-final-progress.json"};
        double[] wantB = {0.0, 500.0 / 6, 500.0 / 6, 100.0};
        for (int i = 0; i < b.length; i++) {
            Assertions.assertEquals(wantB[i], percent(b[i]), 1e-9, b[i]);
        }
    }

    @Test
    public void testBothPathsGiveTheSamePercentAndTheTerminal100() throws Exception {
        // K65. A sample built as FeInternals.sample builds it from B t69, sent as gRPC Progress and as Kafka
        // PROGRESS_SNAPSHOT; then the SUCCEEDED QUERY_TERMINAL. The od statement and its audit line (audit-k0b.jsonl
        // line 8, RuntimeEventsTest.odEntry) are another real sample than the progress JSON, not the same query;
        // nothing here relies on their ids or numbers being the same.
        long[] c = RuntimeSample.progressOf(json("B-t69-progress.json"));
        RuntimeSample s = new RuntimeSample(RuntimeSample.percentOf(c[0], c[1]), c[0], c[1], null, null, null,
                null, null);
        double grpc = s.progress(1_000).getPercent();
        Map<String, Object> snapshot = TestJson.object(RuntimeEvents.snapshot(RuntimeEventsTest.SRC,
                RuntimeEventsTest.odEntry(), "onedata-sr", s, 1, RuntimeEventsTest.NOW).json);
        Map<String, Object> progress = TestJson.obj(TestJson.obj(TestJson.obj(snapshot.get("payload"))
                .get("starrocks")).get("progress"));
        Assertions.assertEquals(grpc, ((Number) progress.get("percent")).doubleValue());
        Assertions.assertTrue(grpc < 100.0, "running: below 100");
        Assertions.assertEquals(5L, progress.get("finishedOperators"));
        Assertions.assertEquals(6L, progress.get("totalOperators"));

        OdStatements.Entry st = RuntimeEventsTest.odEntry();
        st.lastSample = s;
        AuditFacts a = TestJson.audit("audit-k0b.jsonl", RuntimeEventsTest.OD_SR_ID);
        a.receivedMs = RuntimeEventsTest.NOW;
        Map<String, Object> terminal = TestJson.object(RuntimeEvents.terminal(RuntimeEventsTest.SRC, a, st,
                State.SUCCEEDED, null, null, 3, RuntimeEventsTest.NOW + 2).json);
        Map<String, Object> end = TestJson.obj(TestJson.obj(TestJson.obj(terminal.get("payload"))
                .get("starrocks")).get("progress"));
        Assertions.assertEquals(100.0, ((Number) end.get("percent")).doubleValue(), "the terminal closes at 100");
        Assertions.assertEquals(6L, end.get("finishedOperators"));
    }
}
