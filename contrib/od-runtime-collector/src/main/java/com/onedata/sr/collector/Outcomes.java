// Copyright 2026 OneData. Licensed under the Apache License, Version 2.0.

package com.onedata.sr.collector;

import com.onedata.runtime.v1.State;

/**
 * The real result of a statement (D1215 ②), one rule for the od Terminal, the Kafka QUERY_TERMINAL and the audit
 * (SR2 items 3 and 4): CANCELED only when the FE did cancel it, that is it says killed, or its error carries the kill
 * text of this od statement, or the text of a KILL QUERY ({@value #FE_KILL_TEXT}, StmtExecutor:1814); TIMEOUT for the
 * FE's timeout; FAILED for any other error; SUCCEEDED otherwise. A Cancel that came too late changes nothing.
 */
final class Outcomes {
    private Outcomes() {
    }

    /** The message prefix of KILL [QUERY] (StmtExecutor.handleKill: "killed manually: " + the KILL statement). */
    static final String FE_KILL_TEXT = "killed manually: ";

    /** AuditEvent.errorCode of a timeout: ConnectContext.getNormalizedErrorCode is the ErrType name in the FE. */
    static final String TIMEOUT_CODE = "EXEC_TIME_OUT";
    /** ...or the BE's status code when the BE ended it. */
    static final String BE_TIMEOUT_CODE = "TIMEOUT";

    /** The rule itself; {@code cancelMessage} is the kill text of the od statement, null for a direct query. */
    static State of(boolean error, boolean timeout, boolean killed, String errorMessage, String cancelMessage) {
        if (!error) {
            return State.SUCCEEDED;
        }
        String m = errorMessage == null ? "" : errorMessage;
        if (killed || (cancelMessage != null && m.contains(cancelMessage)) || m.contains(FE_KILL_TEXT)) {
            return State.CANCELED;
        }
        return timeout ? State.TIMEOUT : State.FAILED;
    }

    /** The od Terminal from what fe.run returned. */
    static State ofStatement(FeInternals.StatementState s, String cancelMessage) {
        return of(s.error, s.timeout, s.killed, s.errorMessage, cancelMessage);
    }

    /**
     * From the AFTER_QUERY event (AuditEvent.state is the MySQL state: EOF, OK, NOOP or ERR; errorCode the normalized
     * code). The audit has no "killed" flag: a killed connection is not audited as a query of its own.
     */
    static State ofAudit(AuditFacts a, String cancelMessage) {
        boolean error = "ERR".equals(a.state);
        boolean timeout = TIMEOUT_CODE.equals(a.errorCode) || BE_TIMEOUT_CODE.equals(a.errorCode);
        return of(error, timeout, false, a.errorMessage, cancelMessage);
    }

    /** C2 payload.starrocks.state: FINISHED|FAILED|CANCELLED (a timeout is a failure in the StarRocks words). */
    static String starrocksState(State s) {
        switch (s) {
            case SUCCEEDED:
                return "FINISHED";
            case CANCELED:
                return "CANCELLED";
            default:
                return "FAILED";
        }
    }
}
