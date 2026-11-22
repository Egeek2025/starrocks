// Copyright 2026 OneData. Licensed under the Apache License, Version 2.0.

package com.onedata.sr.collector;

import com.onedata.runtime.v1.State;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The C2 runtime events of StarRocks (etlmeta runtime-schema schemaVersion 1, topic etlmeta_runtime_events):
 * PROGRESS_SNAPSHOT for od statements while they run, QUERY_TERMINAL for od and direct queries. The envelope has the
 * fields of the platform samples in their order (perf test resources runtime-events/etlmeta-m3-samples.jsonl, the
 * captured collector event of line 25); the values follow C2:
 *
 * <ul>
 *   <li>eventId: etlmeta's RuntimeIds.eventId (D1216), {@code sha256(queryId \0 stream \0 nativeEventId \0 attempt
 *   \0 eventType)} in lower-case hex, with nativeEventId {@code <FE host>:<srQueryId>:<sequence>} and attempt "0";
 *   stable, so a redelivery is deduplicated.</li>
 *   <li>stream {@code progress} for PROGRESS_SNAPSHOT, {@code lifecycle} for QUERY_TERMINAL, never
 *   gateway-lifecycle.</li>
 *   <li>sourceMode KYUUBI with queryId = ExecuteRequest.query_id for an od statement; DIRECT_STARROCKS with
 *   queryId {@code starrocks:<clusterId>:<srQueryId>} otherwise. The Kafka key is the queryId.</li>
 *   <li>producerInstance {@code sr-fe-<FE host>}; engineExecutionId the StarRocks query id; gatewaySessionId null
 *   (the gateway's own events carry it); gatewayOperationId the od query id (as the captured collector event),
 *   null for a direct query.</li>
 *   <li>QUERY_TERMINAL payload top level: normalizedState (the real result, D1215 ②) and errorMessage (redacted,
 *   only when there is one, as in the samples).</li>
 *   <li>payload.starrocks in both events, per the C2 field-source table; progress only in PROGRESS_SNAPSHOT and in a
 *   SUCCEEDED QUERY_TERMINAL (percent 100); totalOperators, topOperators, profileAvailable only in
 *   QUERY_TERMINAL. No SQL text.</li>
 * </ul>
 */
final class RuntimeEvents {
    private RuntimeEvents() {
    }

    static final String SNAPSHOT = "PROGRESS_SNAPSHOT";
    static final String TERMINAL = "QUERY_TERMINAL";
    static final String ENGINE = "STARROCKS";
    static final String KYUUBI = "KYUUBI";
    static final String DIRECT = "DIRECT_STARROCKS";

    /** An event ready to be sent: the Kafka key and the JSON value. */
    static final class Event {
        final String key;
        final String json;

        Event(String key, String json) {
            this.key = key;
            this.json = json;
        }
    }

    /** What both events need from the plugin. */
    static final class Source {
        final String clusterId;
        final String feHost;

        Source(String clusterId, String feHost) {
            this.clusterId = clusterId;
            this.feHost = feHost;
        }
    }

    static String directQueryId(String clusterId, String srQueryId) {
        return "starrocks:" + clusterId + ":" + srQueryId;
    }

    /** D1216: the native id of a StarRocks event, unique per FE, query and sequence. */
    static String nativeEventId(String feHost, String srQueryId, long sequence) {
        return feHost + ":" + srQueryId + ":" + sequence;
    }

    /**
     * Byte for byte etlmeta_v2 collect/runtime-schema RuntimeIds.eventId (sha1 40b6ba36598c): the five parts joined
     * with NUL, UTF-8, SHA-256, lower-case hex; a blank part is refused.
     */
    static String eventId(String queryId, String stream, String nativeEventId, String attempt, String eventType) {
        String[] parts = {queryId, stream, nativeEventId, attempt, eventType};
        String[] names = {"queryId", "stream", "nativeEventId", "attempt", "eventType"};
        for (int i = 0; i < parts.length; i++) {
            if (parts[i] == null || parts[i].trim().isEmpty()) {
                throw new IllegalArgumentException(names[i] + " must not be blank");
            }
        }
        String input = queryId + "\u0000" + stream + "\u0000" + nativeEventId
                + "\u0000" + attempt + "\u0000" + eventType;
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                hex.append(String.format("%02x", b & 0xff));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    private static Map<String, Object> envelope(Source src, String eventType, boolean od, String queryId,
                                                String srQueryId, long sequence, long eventTimeMs, long nowMs,
                                                Map<String, Object> payload) {
        Map<String, Object> e = new LinkedHashMap<>();
        String stream = SNAPSHOT.equals(eventType) ? "progress" : "lifecycle";
        e.put("schemaVersion", 1);
        e.put("eventId", eventId(queryId, stream, nativeEventId(src.feHost, srQueryId, sequence), "0", eventType));
        e.put("eventType", eventType);
        e.put("engine", ENGINE);
        e.put("sourceMode", od ? KYUUBI : DIRECT);
        e.put("clusterId", src.clusterId);
        e.put("queryId", queryId);
        e.put("stream", stream);
        e.put("sequence", sequence);
        e.put("eventTime", Instant.ofEpochMilli(eventTimeMs).toString());
        e.put("ingestTime", Instant.ofEpochMilli(nowMs).toString());
        e.put("producerInstance", "sr-fe-" + src.feHost);
        e.put("gatewaySessionId", null);
        e.put("gatewayOperationId", od ? queryId : null);
        e.put("engineSessionId", null);
        e.put("engineExecutionId", srQueryId);
        e.put("payload", payload);
        return e;
    }

    // ----------------------------------------------------------------------------------------- PROGRESS_SNAPSHOT

    /** An od statement while it runs (D1195: only od statements are sampled). */
    static Event snapshot(Source src, OdStatements.Entry st, String serviceUser, RuntimeSample s, long sequence,
                          long nowMs) {
        Map<String, Object> sr = new LinkedHashMap<>();
        sr.put("srQueryId", st.srQueryId);
        sr.put("customQueryId", st.odQueryId);
        sr.put("feHost", src.feHost);
        sr.put("user", serviceUser);
        sr.put("authorizedUser", st.authorizedUser);
        Map<String, Object> m = new LinkedHashMap<>();
        putIfKnown(m, "scanRows", s.scanRows);
        putIfKnown(m, "scanBytes", s.scanBytes);
        putIfKnown(m, "cpuNanos", s.cpuNanos);
        putIfKnown(m, "peakMemoryBytes", s.peakMemoryBytes);
        putIfKnown(m, "spillBytes", s.spillBytes);
        sr.put("metrics", m);
        Map<String, Object> p = new LinkedHashMap<>();
        if (s.percent != null) {
            p.put("percent", s.percent);
        }
        p.put("finishedOperators", s.finishedOperators);
        p.put("totalOperators", s.totalOperators);
        sr.put("progress", p);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("starrocks", sr);
        return new Event(st.odQueryId, Json.write(envelope(src, SNAPSHOT, true, st.odQueryId, st.srQueryId, sequence,
                nowMs, nowMs, payload)));
    }

    // -------------------------------------------------------------------------------------------- QUERY_TERMINAL

    /**
     * The end of a query from its AFTER_QUERY event. {@code st} is its od statement, null for a direct query;
     * {@code state} the real result; {@code profile} null when the profile did not come (then only the audit
     * metrics, profileAvailable false, D1180); {@code redactedError} the redacted AuditEvent.errorMessage.
     */
    static Event terminal(Source src, AuditFacts a, OdStatements.Entry st, State state, ProfileDigest profile,
                          String redactedError, long sequence, long nowMs) {
        boolean od = st != null;
        String queryId = od ? st.odQueryId : directQueryId(src.clusterId, a.queryId);
        Map<String, Object> sr = new LinkedHashMap<>();
        sr.put("srQueryId", a.queryId);
        sr.put("customQueryId", a.customQueryId);
        sr.put("feHost", src.feHost);
        sr.put("user", a.user);
        sr.put("authorizedUser", a.authorizedUser);
        sr.put("state", Outcomes.starrocksState(state));
        if (a.errorCode != null && !a.errorCode.isEmpty()) {
            sr.put("errorCode", a.errorCode);
        }
        if (redactedError != null && !redactedError.isEmpty()) {
            sr.put("errorMessage", redactedError);
        }
        putIfKnown(sr, "queryTimeMs", a.queryTimeMs);
        putIfKnown(sr, "pendingTimeMs", a.pendingTimeMs);
        putIfKnown(sr, "returnRows", a.returnRows);
        Map<String, Object> m = new LinkedHashMap<>();
        putIfKnown(m, "scanRows", a.scanRows);
        putIfKnown(m, "scanBytes", a.scanBytes);
        putIfKnown(m, "cpuNanos", a.cpuCostNs);
        if (profile != null && profile.peakMemoryBytes != null) {
            m.put("peakMemoryBytes", profile.peakMemoryBytes);
        }
        putIfKnown(m, "memCostBytes", a.memCostBytes);
        putIfKnown(m, "spillBytes", a.spilledBytes);
        sr.put("metrics", m);
        if (state == State.SUCCEEDED) {
            // C2: a SUCCEEDED QUERY_TERMINAL carries progress, percent closed at 100
            long total = profile != null ? profile.totalOperators()
                    : od && st.lastSample != null ? st.lastSample.totalOperators : 0;
            Map<String, Object> p = new LinkedHashMap<>();
            p.put("percent", 100.0);
            p.put("finishedOperators", total);
            p.put("totalOperators", total);
            sr.put("progress", p);
        }
        sr.put("totalOperators", profile == null ? 0 : profile.totalOperators());
        List<Object> top = new ArrayList<>();
        if (profile != null) {
            for (ProfileDigest.Operator o : profile.top(ProfileDigest.TOP)) {
                Map<String, Object> op = new LinkedHashMap<>();
                op.put("nodeId", o.nodeId);
                op.put("name", o.name);
                op.put("timeNs", o.timeNs);
                op.put("outputRows", o.outputRows);
                top.add(op);
            }
        }
        sr.put("topOperators", top);
        sr.put("profileAvailable", profile != null);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("normalizedState", state.name());
        if (redactedError != null && !redactedError.isEmpty()) {
            payload.put("errorMessage", redactedError);
        }
        payload.put("starrocks", sr);
        // od: the registered StarRocks id, the same in the audit path and in the path from the end (SR2 r1)
        String srQueryId = od && !st.srQueryId.isEmpty() ? st.srQueryId : a.queryId;
        return new Event(queryId, Json.write(envelope(src, TERMINAL, od, queryId, srQueryId, sequence, a.receivedMs,
                nowMs, payload)));
    }

    private static void putIfKnown(Map<String, Object> m, String key, Long v) {
        if (v != null && v >= 0) {
            m.put(key, v);
        }
    }

    private static void putIfKnown(Map<String, Object> m, String key, long v) {
        if (v >= 0) {
            m.put(key, v);
        }
    }
}
