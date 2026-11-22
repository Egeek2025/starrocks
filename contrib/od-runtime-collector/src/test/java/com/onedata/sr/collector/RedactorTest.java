// Copyright 2026 OneData. Licensed under the Apache License, Version 2.0.

package com.onedata.sr.collector;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/**
 * The error text redaction (C2: the plugin redacts first). The FE's errors are the ERR packets the FE really wrote in
 * K0a (k0a/error-*.packets): they carry no credential and must come out unchanged. The credential case puts a
 * password literal into the FE's syntax error of K0a, the way that error quotes the input it could not parse
 * ("Unexpected input '...'"); a captured error with a credential is in the field list (audit-b12 10.5). The FE pass
 * is a stand-in here (the unit tests do not load fe-core); the real one, SqlCredentialRedactor, runs on the FE.
 * Revert items: K37 the platform rule is not applied, K38 an FE pass that fails lets the text through.
 */
public class RedactorTest {
    private static final Redactor PLATFORM_ONLY = new Redactor(s -> s);

    private static List<String> feErrors() throws Exception {
        List<String> out = new ArrayList<>();
        for (String f : new String[] {"error-unknown-table.packets", "error-syntax.packets",
                "error-null-arith.packets"}) {
            for (MysqlPackets.End e : MysqlPacketsK0aSamplesTest.decode(f).ends) {
                if (e.kind == MysqlPackets.EndKind.ERR) {
                    out.add(e.message);
                }
            }
        }
        return out;
    }

    @Test
    public void testTheCapturedFeErrorsComeOutUnchanged() throws Exception {
        List<String> errors = feErrors();
        Assertions.assertTrue(errors.contains(
                "Getting analyzing error. Detail message: Unknown table 'k0db.no_such_table'."), errors::toString);
        Assertions.assertTrue(errors.size() >= 2, errors::toString);
        for (String e : errors) {
            Assertions.assertEquals(e, PLATFORM_ONLY.redact(e));
        }
    }

    @Test
    public void testThePlatformRuleHidesAPassword() throws Exception {
        String syntax = null;
        for (String e : feErrors()) {
            if (e.startsWith("Getting syntax error")) {
                syntax = e;
            }
        }
        Assertions.assertNotNull(syntax);
        // K0a: "... Unexpected input 'selec', the most similar input is {...}."
        String withSecret = syntax.replace("'selec'", "'password='K0secret''");
        Assertions.assertNotEquals(syntax, withSecret);
        String r = PLATFORM_ONLY.redact(withSecret);
        Assertions.assertFalse(r.contains("K0secret"), r);
        Assertions.assertTrue(r.contains("password='" + Redactor.REPLACEMENT + "'"), r);
        Assertions.assertEquals(Redactor.PLATFORM_RULE, "(?i)(?<=password=')[^']*");   // kyuubi-defaults.conf:129
    }

    @Test
    public void testTheFePassRunsFirstAndAFailureHidesEverything() {
        Redactor fe = new Redactor(s -> s.replace("IDENTIFIED BY 'K0secret'", "IDENTIFIED BY '***'"));
        Assertions.assertEquals("x IDENTIFIED BY '***'", fe.redact("x IDENTIFIED BY 'K0secret'"));
        Redactor broken = new Redactor(s -> {
            throw new IllegalStateException("re2j");
        });
        Assertions.assertEquals(Redactor.UNREDACTABLE, broken.redact("password='K0secret'"));
        Assertions.assertEquals("", broken.redact(""));
        Assertions.assertNull(broken.redact(null));
    }
}
