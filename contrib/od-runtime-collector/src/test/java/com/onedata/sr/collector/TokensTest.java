// Copyright 2026 OneData. Licensed under the Apache License, Version 2.0.

package com.onedata.sr.collector;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.List;

/** The bearer token check (C1 "认证", "令牌即服务账号口令": two tokens during a rotation). Revert item K13. */
public class TokensTest {

    @Test
    public void testOneToken() {
        Assertions.assertTrue(Tokens.accepts("s3cret\n", "Bearer s3cret"));
        Assertions.assertFalse(Tokens.accepts("s3cret\n", "Bearer s3cre"));
        Assertions.assertFalse(Tokens.accepts("s3cret\n", "Bearer s3cret2"));
        Assertions.assertFalse(Tokens.accepts("s3cret\n", "s3cret"));          // no scheme
        Assertions.assertFalse(Tokens.accepts("s3cret\n", "bearer s3cret"));   // the scheme is case-sensitive
        Assertions.assertFalse(Tokens.accepts("s3cret\n", null));
        Assertions.assertFalse(Tokens.accepts("s3cret\n", "Bearer "));
    }

    @Test
    public void testRotationAcceptsBothLines() {
        String file = "# rotated 2026-11-21\nnew-token\nold-token\n";
        Assertions.assertTrue(Tokens.accepts(file, "Bearer new-token"));
        Assertions.assertTrue(Tokens.accepts(file, "Bearer old-token"));
        Assertions.assertFalse(Tokens.accepts(file, "Bearer # rotated 2026-11-21"));
    }

    @Test
    public void testAnEmptyOrMissingFileAcceptsNothing() {
        Assertions.assertFalse(Tokens.accepts("", "Bearer x"));
        Assertions.assertFalse(Tokens.accepts("\n\n  \n", "Bearer "));
        Assertions.assertFalse(Tokens.accepts(null, "Bearer x"));
    }

    @Test
    public void testParseTrimsAndSkips() {
        Assertions.assertEquals(List.of("a", "b"), Tokens.parse("  a  \r\n\n#c\nb"));
    }
}
