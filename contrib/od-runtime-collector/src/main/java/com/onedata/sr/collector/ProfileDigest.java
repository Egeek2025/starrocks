// Copyright 2026 OneData. Licensed under the Apache License, Version 2.0.

package com.onedata.sr.collector;

import com.onedata.runtime.v1.OperatorCost;
import com.onedata.runtime.v1.ProfileSummary;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The operator digest of a finished query (SR2: C1 GetProfile, C2 QUERY_TERMINAL topOperators/totalOperators,
 * peakMemoryBytes), walked from the counter tree of its profile. The tree is given as {@link Node}, so the walk is
 * tested without an FE; {@link FeInternals#profile} adapts RuntimeProfile.
 *
 * <p>The tree is the one ExplainAnalyzer reads (port41 ExplainAnalyzer.parseProfile): {@code Execution} -> fragments
 * -> pipelines -> operators named {@code NAME (plan_node_id=N)} with a {@code CommonMetrics} child. Per plan node:
 * {@code timeNs} is the sum of OperatorTotalTime of its operators, {@code outputRows} the largest PullRowNum; the name
 * is the operator's, or for several operators of one node (AGGREGATE_BLOCKING_SINK and _SOURCE, HASH_JOIN_BUILD and
 * _PROBE, EXCHANGE_SINK and _SOURCE) the part of their names they share (AGGREGATE_BLOCKING, HASH_JOIN, EXCHANGE).
 * totalOperators counts the plan nodes before the list is cut (C2), as the analyzer's total_operator_num does.
 */
final class ProfileDigest {
    /** C1 ProfileSummary: "耗时前 20". */
    static final int TOP = 20;

    /** The counter tree of a profile, FE-free. */
    interface Node {
        String name();

        /** The value of a counter of this node, null when it has none. */
        Long counter(String name);

        List<Node> children();

        /** An info string of this node (Summary: "Query State"), null when it has none. */
        default String info(String key) {
            return null;
        }
    }

    static final class Operator {
        final long nodeId;
        final String name;
        final long timeNs;
        final long outputRows;

        Operator(long nodeId, String name, long timeNs, long outputRows) {
            this.nodeId = nodeId;
            this.name = name;
            this.timeNs = timeNs;
            this.outputRows = outputRows;
        }
    }

    /** All plan nodes, most time first (ties: smaller node id first). */
    final List<Operator> operators;
    final Long peakMemoryBytes;
    /** Summary "Query State" of the profile (Running, Finished, Error, ...); null when the profile has none. */
    final String queryState;

    ProfileDigest(List<Operator> operators, Long peakMemoryBytes) {
        this(operators, peakMemoryBytes, null);
    }

    ProfileDigest(List<Operator> operators, Long peakMemoryBytes, String queryState) {
        this.operators = Collections.unmodifiableList(operators);
        this.peakMemoryBytes = peakMemoryBytes;
        this.queryState = queryState;
    }

    int totalOperators() {
        return operators.size();
    }

    List<Operator> top(int n) {
        return operators.subList(0, Math.min(n, operators.size()));
    }

    ProfileSummary summary() {
        ProfileSummary.Builder b = ProfileSummary.newBuilder().setProfileAvailable(true)
                .setTotalOperators(totalOperators());
        for (Operator o : top(TOP)) {
            b.addTopOperators(OperatorCost.newBuilder().setName(o.name).setPlanNodeId(o.nodeId).setTimeNs(o.timeNs)
                    .setOutputRows(o.outputRows));
        }
        return b.build();
    }

    /**
     * V1 (10.11, D1216 item 4): a digest is a profile only with operators. ProfileManager can hold an element whose
     * tree has no operator yet (or none the walk recognizes); that is "not ready": looked up again, and in the end
     * sent and answered as profile_available=false, never as available with no operators. Q-V1-2: nor while its
     * Query State is Running ({@link #ready}). Null for null.
     */
    static ProfileDigest usable(ProfileDigest d) {
        return ready(d) ? d : null;
    }

    /** ProfileManager.QUERY_STATE, and the value the FE writes while the query runs (QueryState.toProfileString). */
    static final String QUERY_STATE = "Query State";
    static final String RUNNING = "Running";

    /**
     * The final profile of a query (10.11, Q-V1-2): it has operators, and its Summary "Query State" is not Running.
     * The FE writes that line in StmtExecutor.buildTopLevelProfile from QueryState.toProfileString: "Error", "Finished"
     * or "Running" for a query (loads write Running, Finished, Aborted or their task state); the running profile that
     * saveRunningProfile pushes every report interval says Running, the final one Finished or Error. Without the line
     * (an FE that does not write it, a profile of another kind) the operators alone decide, so such a profile is not
     * waited for in vain.
     */
    static boolean ready(ProfileDigest d) {
        if (d == null) {
            return false;
        }
        if (d.totalOperators() == 0) {
            return false;
        }
        if (d.queryState == null) {
            return true;
        }
        return !RUNNING.equals(d.queryState);
    }

    static ProfileSummary unavailable() {
        return ProfileSummary.newBuilder().setProfileAvailable(false).setTotalOperators(0).build();
    }

    // -------------------------------------------------------------------------------------------------------- walk

    /** The same patterns as ExplainAnalyzer (PLAN_NODE_ID, PLAN_OP_NAME). */
    private static final Pattern OPERATOR = Pattern.compile("^(.*?) \\(.*?plan_node_id=([-0-9]+)\\).*$");
    static final String PEAK_MEMORY = "QueryPeakMemoryUsagePerNode";
    /** The name C2 gives; port41 keeps it on the instance profiles only and merges it into the one above. */
    static final String PEAK_MEMORY_C2 = "QueryPeakMemoryUsage";

    static ProfileDigest walk(Node query) {
        Node execution = child(query, "Execution");
        if (execution == null) {
            execution = query;
        }
        Map<Long, long[]> sums = new LinkedHashMap<>();
        Map<Long, String> names = new LinkedHashMap<>();
        for (Node fragment : execution.children()) {
            for (Node pipeline : fragment.children()) {
                for (Node op : pipeline.children()) {
                    Matcher m = OPERATOR.matcher(op.name());
                    if (!m.matches()) {
                        continue;
                    }
                    long id;
                    try {
                        id = Long.parseLong(m.group(2));
                    } catch (NumberFormatException e) {
                        continue;
                    }
                    Node common = child(op, "CommonMetrics");
                    Node metrics = common == null ? op : common;
                    long[] s = sums.computeIfAbsent(id, k -> new long[2]);
                    s[0] += value(metrics.counter("OperatorTotalTime"));
                    s[1] = Math.max(s[1], value(metrics.counter("PullRowNum")));
                    names.merge(id, m.group(1), ProfileDigest::sharedName);
                }
            }
        }
        List<Operator> ops = new ArrayList<>();
        for (Map.Entry<Long, long[]> e : sums.entrySet()) {
            ops.add(new Operator(e.getKey(), names.get(e.getKey()), e.getValue()[0], e.getValue()[1]));
        }
        ops.sort((a, b) -> a.timeNs != b.timeNs ? Long.compare(b.timeNs, a.timeNs) : Long.compare(a.nodeId, b.nodeId));
        Node summary = child(query, "Summary");
        String state = summary == null ? null : summary.info(QUERY_STATE);
        return new ProfileDigest(ops, peakMemory(execution), state == null ? null : state.trim());
    }

    /** QueryPeakMemoryUsagePerNode (the merged query-level peak, QueryRuntimeProfile:599), else the C2 name. */
    static Long peakMemory(Node execution) {
        Long v = execution.counter(PEAK_MEMORY);
        return v != null ? v : execution.counter(PEAK_MEMORY_C2);
    }

    /** The words two operator names of one plan node share: AGGREGATE_BLOCKING_SINK, _SOURCE -> AGGREGATE_BLOCKING. */
    static String sharedName(String a, String b) {
        if (a.equals(b)) {
            return a;
        }
        int n = 0;
        while (n < a.length() && n < b.length() && a.charAt(n) == b.charAt(n)) {
            n++;
        }
        int cut = a.lastIndexOf('_', n);
        if (n == a.length() || n == b.length()) {
            cut = n;   // one is a prefix of the other
        }
        return cut <= 0 ? a : a.substring(0, cut);
    }

    private static Node child(Node n, String name) {
        for (Node c : n.children()) {
            if (name.equals(c.name())) {
                return c;
            }
        }
        return null;
    }

    private static long value(Long v) {
        return v == null ? 0 : v;
    }

    // ------------------------------------------------------------------------------------------- running progress

    private static final Pattern TOTAL = Pattern.compile("\"total_operator_num\"\\s*:\\s*(\\d+)");
    private static final Pattern FINISHED = Pattern.compile("\"finished_operator_num\"\\s*:\\s*(\\d+)");

    /**
     * The operator counts of a running query from ExplainAnalyzer.analyze(plan, profile) (port41
     * ExplainAnalyzer.getQueryProgress: {@code {"progress_info":{"total_operator_num":n,"finished_operator_num":m,
     * ...}}}); null when the text has no counts (the FE's "short circuit ..." or "Failed to ..." texts).
     * Returns {finished, total}.
     */
    static long[] operatorCounts(String analyzerJson) {
        if (analyzerJson == null || analyzerJson.isEmpty() || analyzerJson.charAt(0) != '{') {
            return null;
        }
        Matcher t = TOTAL.matcher(analyzerJson);
        Matcher f = FINISHED.matcher(analyzerJson);
        if (!t.find() || !f.find()) {
            return null;
        }
        try {
            return new long[] {Long.parseLong(f.group(1)), Long.parseLong(t.group(1))};
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
