// Copyright 2026 OneData. Licensed under the Apache License, Version 2.0.

package com.onedata.sr.collector;

/**
 * The fields of an AFTER_QUERY AuditEvent the collector uses (C2 field sources), copied by
 * {@link FeInternals#auditFacts} on the FE's audit thread, so the rest of the collector and its tests are FE-free.
 * A number the FE did not set is -1 (AuditEvent's default) and is left out of the event.
 */
final class AuditFacts {
    String queryId = "";
    String customQueryId = "";
    String sessionId = "";
    String user = "";
    String authorizedUser = "";
    /** EOF, OK, NOOP or ERR. */
    String state = "";
    String errorCode = "";
    String errorMessage = "";
    /** QueryDetail.QuerySource: EXTERNAL, INTERNAL, MV, TASK. */
    String querySource = "";
    long queryTimeMs = -1;
    long pendingTimeMs = -1;
    long returnRows = -1;
    long scanRows = -1;
    long scanBytes = -1;
    long cpuCostNs = -1;
    long memCostBytes = -1;
    long spilledBytes = -1;
    /** When the plugin received the event (its eventTime). */
    long receivedMs;

    /** A query of a MySQL client or of the od entry, not one the FE runs for itself (statistics, MV, tasks). */
    boolean external() {
        return querySource == null || querySource.isEmpty() || "EXTERNAL".equals(querySource);
    }
}
