// Copyright 2026 OneData. Licensed under the Apache License, Version 2.0.

package com.onedata.sr.collector;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

/**
 * The SQL the od execution entry builds (C1 "身份", "用户名校验") and the reserved variable (D1193). Revert items:
 * K14 the user name check of EXECUTE AS, K15 the reserved variable.
 */
public class OdSqlTest {

    @Test
    public void testExecuteAsIsTheExternalUserForm() {
        // C1 and D1208: one form only, whatever the FE version
        Assertions.assertEquals("EXECUTE AS EXTERNAL USER `zhang.san` WITH NO REVERT", OdSql.executeAs("zhang.san"));
        Assertions.assertEquals("EXECUTE AS EXTERNAL USER `u-1` WITH NO REVERT", OdSql.executeAs("u-1"));
    }

    @Test
    public void testExecuteAsRefusesAnUnsafeName() {
        // the injection sample of Kyuubi 4048ecf9b: it must never reach the statement
        for (String bad : new String[] {"od_x_a`@`h` with no revert; select 1; -- ", "a`b", "a b", ""}) {
            Assertions.assertThrows(IllegalArgumentException.class,
                    () -> OdSql.executeAs(bad), bad);
        }
    }

    @Test
    public void testReservedVariable() {
        Assertions.assertTrue(OdSql.mentionsReservedVariable("set custom_query_id = 'x'"));
        Assertions.assertTrue(OdSql.mentionsReservedVariable("select /*+ SET_VAR(CUSTOM_QUERY_ID='x') */ 1"));
        Assertions.assertFalse(OdSql.mentionsReservedVariable("select 1"));
        Assertions.assertFalse(OdSql.mentionsReservedVariable(null));
    }

    @Test
    public void testQuoteIdentifier() {
        Assertions.assertEquals("`k0db`", OdSql.quoteIdentifier("k0db"));
        Assertions.assertEquals("`a``b`", OdSql.quoteIdentifier("a`b"));
    }

    @Test
    public void testSetVariable() {
        Assertions.assertEquals("SET enable_profile = 'true'", OdSql.setVariable("enable_profile", "true"));
        Assertions.assertEquals("SET query_timeout = '1''0'", OdSql.setVariable("query_timeout", "1'0"));
        Assertions.assertEquals("SET a = 'x\\\\y'", OdSql.setVariable("a", "x\\y"));
        Assertions.assertThrows(IllegalArgumentException.class, () -> OdSql.setVariable("a; drop", "1"));
        Assertions.assertThrows(IllegalArgumentException.class, () -> OdSql.setVariable("custom_query_id", "1"));
        Assertions.assertThrows(IllegalArgumentException.class, () -> OdSql.setVariable(null, "1"));
    }
}
