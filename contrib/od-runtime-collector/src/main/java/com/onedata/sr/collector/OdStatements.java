// Copyright 2026 OneData. Licensed under the Apache License, Version 2.0.

package com.onedata.sr.collector;

import com.onedata.runtime.v1.State;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The statements the od entry ran (D1195: registered at Execute, no BEFORE_QUERY), by od query id, at most
 * {@value #LIMIT} (D1180: the oldest is dropped first). The AFTER_QUERY event finds its od statement here by
 * custom_query_id; GetProfile finds the StarRocks query id here after the Terminal. Also the FE session ids of the od
 * sessions, so the setup statements of OpenSession (EXECUTE AS, SET, USE) are not taken for direct queries.
 */
final class OdStatements {
    static final int LIMIT = 10_000;

    /** One od statement; written by its Execute stream, read by the collector and GetProfile. */
    static final class Entry {
        final String odQueryId;
        final String odSessionId;
        final String cancelMessage;
        final long startMs;
        volatile String srQueryId = "";
        volatile String authorizedUser = "";
        /** The real result the Terminal reported (D1215 ②); null while the statement runs. */
        volatile State terminal;
        volatile RuntimeSample lastSample;
        volatile long lastSnapshotMs;
        /** C2 sequence: monotonic within the query, over both streams. */
        final AtomicLong sequence = new AtomicLong();
        /**
         * SR2 r1 R2-1: the one QUERY_TERMINAL of this statement is claimed by whichever comes first, its AFTER_QUERY
         * event or the end of its Execute stream without one ({@link RuntimeCollector#ended}).
         */
        final AtomicBoolean terminalClaimed = new AtomicBoolean();
        private long terminalSequence = -1;

        /**
         * SR2 r1: the sequence of this statement's QUERY_TERMINAL, taken once; the audit path and the path from the end
         * both get it, so the two would build the same eventId (the downstream deduplicates by eventId).
         */
        synchronized long terminalSequence() {
            if (terminalSequence < 0) {
                terminalSequence = sequence.getAndIncrement();
            }
            return terminalSequence;
        }

        Entry(String odQueryId, String odSessionId, String cancelMessage, long startMs) {
            this.odQueryId = odQueryId;
            this.odSessionId = odSessionId;
            this.cancelMessage = cancelMessage;
            this.startMs = startMs;
            this.lastSnapshotMs = startMs;
        }
    }

    private final Map<String, Entry> byOdQueryId = new LinkedHashMap<>(256, 0.75f, false) {
        private static final long serialVersionUID = 1L;

        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Entry> eldest) {
            return size() > LIMIT;
        }
    };
    private final Set<String> feSessions = ConcurrentHashMap.newKeySet();

    synchronized void put(Entry e) {
        byOdQueryId.put(e.odQueryId, e);
    }

    synchronized Entry get(String odQueryId) {
        return odQueryId == null || odQueryId.isEmpty() ? null : byOdQueryId.get(odQueryId);
    }

    synchronized int size() {
        return byOdQueryId.size();
    }

    void addSession(String feSessionId) {
        if (feSessionId != null && !feSessionId.isEmpty()) {
            feSessions.add(feSessionId);
        }
    }

    void removeSession(String feSessionId) {
        if (feSessionId != null) {
            feSessions.remove(feSessionId);
        }
    }

    boolean isOdSession(String feSessionId) {
        return feSessionId != null && feSessions.contains(feSessionId);
    }
}
