// Copyright 2026 OneData. Licensed under the Apache License, Version 2.0.

package com.onedata.sr.collector;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

/**
 * SR1 item 9 (K0b F4): server_version_text. The FE values are the ones K0a/K0b saw: "UNKNOWN" twice (port41 p1fix
 * and the 4.1.7 development image, which the patch build overwrote) and the CN's "4.1.7" with commit "b81ff9c"
 * (K0b environment table). Revert item K26 (the FE text is passed on as it is) turns
 * {@link #testAnFeWithoutVersionGetsThePlaceholder} red.
 */
public class ServerVersionTest {

    @Test
    public void testAnFeWithoutVersionGetsThePlaceholder() {
        Assertions.assertEquals(ServerVersion.UNKNOWN, ServerVersion.text("UNKNOWN", "UNKNOWN"));
        Assertions.assertEquals(ServerVersion.UNKNOWN, ServerVersion.text(null, null));
        Assertions.assertEquals(ServerVersion.UNKNOWN, ServerVersion.text(" ", "b81ff9c"));
        Assertions.assertFalse(ServerVersion.UNKNOWN.contains("UNKNOWN-UNKNOWN"));
    }

    @Test
    public void testAKnownVersion() {
        Assertions.assertEquals("4.1.7-b81ff9c", ServerVersion.text("4.1.7", "b81ff9c"));
        Assertions.assertEquals("4.1.7", ServerVersion.text("4.1.7", "UNKNOWN"));
        Assertions.assertEquals("4.1.7", ServerVersion.text(" 4.1.7 ", ""));
    }
}
