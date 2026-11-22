// Copyright 2026 OneData. Licensed under the Apache License, Version 2.0.

package com.onedata.sr.collector;

import com.onedata.runtime.v1.ProfileSummary;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The profile digest (GetProfile, QUERY_TERMINAL). No profile was captured in K0 (K0b only saw SHOW PROFILELIST),
 * so the tree here is built after the layout ExplainAnalyzer reads on port41 (Execution, fragments, pipelines,
 * operators "NAME (plan_node_id=N)" with CommonMetrics OperatorTotalTime and PullRowNum) and after the analyzer's
 * progress text (ExplainAnalyzer.getQueryProgress); the field list captures a real profile (audit-b12 10.5 T5).
 * Revert items: K40 totalOperators counts the cut list, K41 the parts of one plan node are not merged.
 */
public class ProfileDigestTest {

    static final class N implements ProfileDigest.Node {
        final String name;
        final Map<String, Long> counters = new LinkedHashMap<>();
        final List<ProfileDigest.Node> children = new ArrayList<>();

        N(String name) {
            this.name = name;
        }

        N counter(String k, long v) {
            counters.put(k, v);
            return this;
        }

        N add(N c) {
            children.add(c);
            return this;
        }

        @Override
        public String name() {
            return name;
        }

        @Override
        public Long counter(String k) {
            return counters.get(k);
        }

        @Override
        public List<ProfileDigest.Node> children() {
            return children;
        }
    }

    static N op(String name, int node, long timeNs, long rows) {
        return new N(name + " (plan_node_id=" + node + ")").add(new N("CommonMetrics")
                .counter("OperatorTotalTime", timeNs).counter("PullRowNum", rows));
    }

    static N query(N... pipelinesOfFragment0) {
        N fragment = new N("Fragment 0");
        for (N p : pipelinesOfFragment0) {
            fragment.add(p);
        }
        return new N("Query").add(new N("Summary")).add(new N("Planner"))
                .add(new N("Execution").counter("QueryPeakMemoryUsagePerNode", 8_388_608L).add(fragment));
    }

    @Test
    public void testOnePlanNodeIsOneOperator() {
        N p0 = new N("Pipeline (id=0)").add(op("AGGREGATE_BLOCKING_SOURCE", 2, 300, 1))
                .add(op("RESULT_SINK", -1, 10, 1));
        N p1 = new N("Pipeline (id=1)").add(op("CONNECTOR_SCAN", 0, 5_000, 3_000_000))
                .add(op("AGGREGATE_BLOCKING_SINK", 2, 700, 0));
        ProfileDigest d = ProfileDigest.walk(query(p0, p1));
        Assertions.assertEquals(3, d.totalOperators());
        ProfileDigest.Operator first = d.operators.get(0);
        Assertions.assertEquals(0, first.nodeId);
        Assertions.assertEquals("CONNECTOR_SCAN", first.name);
        Assertions.assertEquals(5_000, first.timeNs);
        Assertions.assertEquals(3_000_000, first.outputRows);
        ProfileDigest.Operator agg = d.operators.get(1);
        Assertions.assertEquals(2, agg.nodeId);
        Assertions.assertEquals("AGGREGATE_BLOCKING", agg.name);
        Assertions.assertEquals(1_000, agg.timeNs, "sink and source of one node add up");
        Assertions.assertEquals(1, agg.outputRows);
        Assertions.assertEquals(-1, d.operators.get(2).nodeId);
        Assertions.assertEquals("RESULT_SINK", d.operators.get(2).name, "one operator keeps its name");
        Assertions.assertEquals("HASH_JOIN", ProfileDigest.sharedName("HASH_JOIN_BUILD", "HASH_JOIN_PROBE"));
        Assertions.assertEquals("EXCHANGE", ProfileDigest.sharedName("EXCHANGE_SINK", "EXCHANGE_SOURCE"));
        Assertions.assertEquals(8_388_608L, d.peakMemoryBytes);
    }

    @Test
    public void testTheTopTwentyAndTheTotalBeforeTheCut() {
        N p = new N("Pipeline (id=0)");
        for (int i = 0; i < 25; i++) {
            p.add(op("PROJECT", i, 100L * i, i));
        }
        ProfileDigest d = ProfileDigest.walk(query(p));
        ProfileSummary s = d.summary();
        Assertions.assertTrue(s.getProfileAvailable());
        Assertions.assertEquals(25, s.getTotalOperators());
        Assertions.assertEquals(20, s.getTopOperatorsCount());
        Assertions.assertEquals(24, s.getTopOperators(0).getPlanNodeId());
        Assertions.assertEquals(2_400, s.getTopOperators(0).getTimeNs());
        Assertions.assertEquals(5, s.getTopOperators(19).getPlanNodeId());
        Assertions.assertFalse(ProfileDigest.unavailable().getProfileAvailable());
    }

    @Test
    public void testWithoutAQueryStateTheOperatorsDecide() {
        // K64 (Q-V1-2): a Summary without "Query State" (an FE that does not write it), or no Summary at all, is
        // final once it has operators, so it is not waited for in vain; Error is final like Finished
        N p = new N("Pipeline (id=0)").add(op("CONNECTOR_SCAN", 0, 5_000, 3));
        ProfileDigest d = ProfileDigest.walk(query(p));
        Assertions.assertNull(d.queryState);
        Assertions.assertTrue(ProfileDigest.ready(d), "no Query State, operators: final");
        N noSummary = new N("Query").add(new N("Execution").add(new N("Fragment 0").add(
                new N("Pipeline (id=0)").add(op("CONNECTOR_SCAN", 0, 5_000, 3)))));
        Assertions.assertTrue(ProfileDigest.ready(ProfileDigest.walk(noSummary)), "no Summary, operators: final");
        Assertions.assertFalse(ProfileDigest.ready(new ProfileDigest(List.of(), 1L)), "no state, no operators");
        Assertions.assertTrue(ProfileDigest.ready(new ProfileDigest(d.operators, 1L, "Error")), "Error is final");
        Assertions.assertFalse(ProfileDigest.ready(new ProfileDigest(d.operators, 1L, "Running")));
        Assertions.assertFalse(ProfileDigest.ready(null));
    }

    @Test
    public void testThePeakMemoryWithoutAProfileCounter() {
        N e = new N("Execution");
        Assertions.assertNull(ProfileDigest.walk(new N("Query").add(e)).peakMemoryBytes);
        e.counter("QueryPeakMemoryUsage", 7L);
        Assertions.assertEquals(7L, ProfileDigest.walk(new N("Query").add(e)).peakMemoryBytes);
    }

    @Test
    public void testTheAnalyzerProgress() {
        // the JSON of ExplainAnalyzer.getQueryProgress (port41, Gson toString)
        long[] c = ProfileDigest.operatorCounts("{\"query_id\":\"01a1fecd-dc9e-7421-a09e-980a717927c2\",\"state\":"
                + "\"Running\",\"progress_info\":{\"total_operator_num\":5,\"finished_operator_num\":3,"
                + "\"progress_percent\":\"60.00%\"}}");
        Assertions.assertArrayEquals(new long[] {3, 5}, c);
        Assertions.assertEquals(60.0, RuntimeSample.percentOf(c[0], c[1]));
        Assertions.assertNull(RuntimeSample.percentOf(0, 0), "no operators: no percent (C1)");
        // the FE's text for a short-circuit query (QueryProgressUtils.getQueryProgress)
        Assertions.assertNull(ProfileDigest.operatorCounts("short circuit point query doesn't suppot get query "
                + "progress, you can set it off by using set enable_short_circuit=false"));
        Assertions.assertNull(ProfileDigest.operatorCounts(null));
    }
}
