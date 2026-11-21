// Copyright 2026 OneData. Licensed under the Apache License, Version 2.0.

package com.onedata.sr.collector;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.List;

/**
 * The whole-string user name rule (C1 "用户名校验"). The samples include, unchanged, the injection regression samples
 * of the JDBC path (Kyuubi commit 4048ecf9b, SessionInitSqlSuite): both ends of the od execution protocol check the
 * same names. Revert item K5 (plan-audit/toggle-fixes-k.py) replaces the whole-string match by a search: every case
 * that is valid only in a part of the string turns red.
 */
public class UserNamesTest {
    /** SessionInitSqlSuite "usual login names are accepted" (4048ecf9b). */
    private static final List<String> KYUUBI_ACCEPTED = List.of("od_ops_user", "zhang.san", "u-1", "1abc", "A1");

    /** SessionInitSqlSuite "unsafe session user is rejected ..." (4048ecf9b), verbatim. */
    private static final List<String> KYUUBI_REJECTED = List.of("a`b", "a'b", "a@corp.com",
            "od_x_a`@`h` with no revert; select 1; -- ", "a;drop user x", "a b", "", "a\nb", "a\"b", "a--b ",
            "x".repeat(200));

    @Test
    public void testTheSamplesOfTheJdbcPath() {
        for (String ok : KYUUBI_ACCEPTED) {
            Assertions.assertTrue(UserNames.isValid(ok), ok);
        }
        for (String bad : KYUUBI_REJECTED) {
            Assertions.assertFalse(UserNames.isValid(bad), bad);
        }
    }

    @Test
    public void testLengthBounds() {
        Assertions.assertTrue(UserNames.isValid("a"));
        Assertions.assertTrue(UserNames.isValid("_"));
        Assertions.assertTrue(UserNames.isValid("a".repeat(128)));
        Assertions.assertFalse(UserNames.isValid("a".repeat(129)));
        Assertions.assertFalse(UserNames.isValid(""));
        Assertions.assertFalse(UserNames.isValid(null));
    }

    @Test
    public void testFirstCharacter() {
        Assertions.assertTrue(UserNames.isValid("_a"));
        Assertions.assertTrue(UserNames.isValid("9a"));
        Assertions.assertTrue(UserNames.isValid("a.-_"));
        Assertions.assertFalse(UserNames.isValid(".a"));
        Assertions.assertFalse(UserNames.isValid("-a"));
    }

    @Test
    public void testTheWholeStringIsMatched() {
        // a line break at the end: "$" of a searching pattern would accept it
        Assertions.assertFalse(UserNames.isValid("a\n"));
        Assertions.assertFalse(UserNames.isValid("a\r\n"));
        Assertions.assertFalse(UserNames.isValid(" a"));
        Assertions.assertFalse(UserNames.isValid("a "));
        Assertions.assertFalse(UserNames.isValid("a\u0000"));
        Assertions.assertFalse(UserNames.isValid("a`"));
        Assertions.assertFalse(UserNames.isValid("a` with no revert"));
    }

    @Test
    public void testOnlyAscii() {
        Assertions.assertFalse(UserNames.isValid("é"));
        Assertions.assertFalse(UserNames.isValid("ａ"));          // fullwidth a
        Assertions.assertFalse(UserNames.isValid("１"));          // fullwidth 1
        Assertions.assertFalse(UserNames.isValid("张三"));
        Assertions.assertFalse(UserNames.isValid("a​"));    // zero-width space
    }

    @Test
    public void testRequireValidDoesNotEchoTheName() {
        Assertions.assertEquals("zhang.san", UserNames.requireValid("zhang.san", "user"));
        IllegalArgumentException e = Assertions.assertThrows(IllegalArgumentException.class,
                () -> UserNames.requireValid("a`; drop user x", "user"));
        Assertions.assertTrue(e.getMessage().startsWith("user is not a valid user name"), e.getMessage());
        Assertions.assertFalse(e.getMessage().contains("drop user"), e.getMessage());
    }
}
