// Copyright 2026 OneData. Licensed under the Apache License, Version 2.0.

package com.onedata.sr.collector;

import com.onedata.runtime.v1.State;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

/**
 * The real result (D1215 ②), one rule for the od Terminal, the Kafka QUERY_TERMINAL and the audit (SR2 item 4). The
 * states are the K0a/K0b audit captures (EOF, OK, ERR); the error texts are the FE's: the Terminal of SR1 T4
 * ("od statement cancelled by the client", the kill text the FE put into the error) and the K0a errors. Revert
 * items: K35 the audit ignores the od kill text, K36 the audit takes every ERR for FAILED (timeout lost).
 */
public class OutcomesTest {
    static final String KILL = "od statement cancelled by the client (od cancel 1a2b3c4d)";
    static final String UNKNOWN_TABLE = "Getting analyzing error. Detail message: Unknown table 'k0db.no_such_table'.";

    private static AuditFacts audit(String state, String code, String message) {
        AuditFacts a = new AuditFacts();
        a.state = state;
        a.errorCode = code;
        a.errorMessage = message;
        return a;
    }

    private static FeInternals.StatementState statement(boolean error, boolean timeout, boolean killed,
                                                        String message) {
        return new FeInternals.StatementState(error, timeout, killed, null, message, 0, "q", "default_catalog", "");
    }

    @Test
    public void testTheCapturedStatesThatSucceeded() throws Exception {
        // K0b: EOF (a query), OK (EXECUTE AS, SET); K0a: OK of USE
        Assertions.assertEquals(State.SUCCEEDED, Outcomes.ofAudit(TestJson.audit("audit-k0b.jsonl",
                "01a1fecd-dc2a-7bfe-81f4-dc1ced036b55"), KILL));
        Assertions.assertEquals(State.SUCCEEDED, Outcomes.ofAudit(TestJson.audit("audit-k0b.jsonl",
                "01a1fecd-dba7-71c8-b2f6-192d383bcdf2"), null));
        Assertions.assertEquals(State.SUCCEEDED, Outcomes.ofAudit(audit("NOOP", "", ""), null));
    }

    @Test
    public void testAnErrorIsFailed() throws Exception {
        // K0a: the unknown table statement, ERR in the audit capture, its text from the Terminal (error.txt)
        AuditFacts a = TestJson.audit("audit-k0a.jsonl", "01a1fe6d-d30e-7e2e-8cb2-532a56d61199");
        Assertions.assertEquals("ERR", a.state);
        a.errorCode = "ERR_BAD_TABLE_ERROR";
        a.errorMessage = UNKNOWN_TABLE;
        Assertions.assertEquals(State.FAILED, Outcomes.ofAudit(a, KILL));
        Assertions.assertEquals(State.FAILED, Outcomes.ofStatement(statement(true, false, false, UNKNOWN_TABLE),
                KILL));
    }

    @Test
    public void testOnlyACancelTheFeDidIsCanceled() {
        // the FE put this statement's kill text into the error (SR1 T4): cancelled, in all three
        Assertions.assertEquals(State.CANCELED, Outcomes.ofStatement(statement(true, false, false, KILL), KILL));
        Assertions.assertEquals(State.CANCELED, Outcomes.ofAudit(audit("ERR", "", KILL), KILL));
        // a cancel that came too late: the statement ended as it ended
        Assertions.assertEquals(State.SUCCEEDED, Outcomes.ofStatement(statement(false, false, false, null), KILL));
        Assertions.assertEquals(State.SUCCEEDED, Outcomes.ofAudit(audit("EOF", "", ""), KILL));
        // the kill text of another od statement is not this one's
        Assertions.assertEquals(State.FAILED, Outcomes.ofAudit(audit("ERR", "",
                "od statement cancelled by the client (od cancel ffffffff)"), KILL));
        // a direct query has no od kill text
        Assertions.assertEquals(State.FAILED, Outcomes.ofAudit(audit("ERR", "", KILL), null));
        // KILL QUERY (StmtExecutor:1814) and a killed connection
        Assertions.assertEquals(State.CANCELED, Outcomes.ofAudit(audit("ERR", "",
                "killed manually: KILL QUERY 42"), null));
        Assertions.assertEquals(State.CANCELED, Outcomes.ofStatement(statement(true, false, true, null), KILL));
    }

    @Test
    public void testATimeoutIsTimeout() {
        Assertions.assertEquals(State.TIMEOUT, Outcomes.ofAudit(audit("ERR", "EXEC_TIME_OUT", "x"), KILL));
        Assertions.assertEquals(State.TIMEOUT, Outcomes.ofAudit(audit("ERR", "TIMEOUT", "x"), null));
        Assertions.assertEquals(State.TIMEOUT, Outcomes.ofStatement(statement(true, true, false, "x"), KILL));
        // the same statement read from the stream and from the audit gives the same state
        Assertions.assertEquals(Outcomes.ofStatement(statement(true, true, false, "x"), KILL),
                Outcomes.ofAudit(audit("ERR", "EXEC_TIME_OUT", "x"), KILL));
    }

    @Test
    public void testTheStarRocksWords() {
        Assertions.assertEquals("FINISHED", Outcomes.starrocksState(State.SUCCEEDED));
        Assertions.assertEquals("FAILED", Outcomes.starrocksState(State.FAILED));
        Assertions.assertEquals("FAILED", Outcomes.starrocksState(State.TIMEOUT));
        Assertions.assertEquals("CANCELLED", Outcomes.starrocksState(State.CANCELED));
    }
}
