// Copyright 2026 OneData. Licensed under the Apache License, Version 2.0.

package com.onedata.sr.collector;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

/**
 * SR1 item 4 (D1204, batch12 section 3): the batch limits of an ExecuteRequest. Revert item K21 (a value above the
 * server cap is accepted) turns {@link #testAboveTheCapIsRefused} red.
 */
public class BatchLimitsTest {

    @Test
    public void testNotSetMeansTheC1Defaults() {
        BatchLimits l = BatchLimits.resolve(0, 0, 1024, 1_048_576);
        Assertions.assertEquals(1024, l.rows);
        Assertions.assertEquals(1_048_576, l.bytes);
    }

    @Test
    public void testTheDefaultsAreLoweredToASmallerCap() {
        BatchLimits l = BatchLimits.resolve(0, 0, 100, 4096);
        Assertions.assertEquals(100, l.rows);
        Assertions.assertEquals(4096, l.bytes);
    }

    @Test
    public void testValuesUpToTheCapAreKept() {
        BatchLimits l = BatchLimits.resolve(1, 1, 1024, 1_048_576);
        Assertions.assertEquals(1, l.rows);
        Assertions.assertEquals(1, l.bytes);
        l = BatchLimits.resolve(1024, 1_048_576, 1024, 1_048_576);
        Assertions.assertEquals(1024, l.rows);
        Assertions.assertEquals(1_048_576, l.bytes);
    }

    @Test
    public void testAboveTheCapIsRefused() {
        IllegalArgumentException e = Assertions.assertThrows(IllegalArgumentException.class,
                () -> BatchLimits.resolve(1025, 0, 1024, 1_048_576));
        Assertions.assertEquals("max_batch_rows 1025 is above the server limit 1024", e.getMessage());
        e = Assertions.assertThrows(IllegalArgumentException.class,
                () -> BatchLimits.resolve(0, 1_048_577, 1024, 1_048_576));
        Assertions.assertEquals("max_batch_bytes 1048577 is above the server limit 1048576", e.getMessage());
    }

    @Test
    public void testNegativeIsRefused() {
        Assertions.assertThrows(IllegalArgumentException.class, () -> BatchLimits.resolve(-1, 0, 1024, 1_048_576));
        Assertions.assertThrows(IllegalArgumentException.class, () -> BatchLimits.resolve(0, -1, 1024, 1_048_576));
    }
}
