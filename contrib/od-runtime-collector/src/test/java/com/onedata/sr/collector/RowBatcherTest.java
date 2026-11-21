// Copyright 2026 OneData. Licensed under the Apache License, Version 2.0.

package com.onedata.sr.collector;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** The row batches of Execute (D1204: at most max_batch_rows rows, about max_batch_bytes bytes). Revert item K12. */
public class RowBatcherTest {

    private static List<byte[]> row(String... cells) {
        List<byte[]> r = new ArrayList<>();
        for (String c : cells) {
            r.add(c == null ? null : c.getBytes(StandardCharsets.UTF_8));
        }
        return r;
    }

    @Test
    public void testRowLimit() {
        List<Integer> sizes = new ArrayList<>();
        RowBatcher b = new RowBatcher(3, 1 << 20, batch -> sizes.add(batch.size()));
        for (int i = 0; i < 7; i++) {
            b.add(row("x"));
        }
        b.flush();
        Assertions.assertEquals(Arrays.asList(3, 3, 1), sizes);
    }

    @Test
    public void testByteLimit() {
        List<Integer> sizes = new ArrayList<>();
        RowBatcher b = new RowBatcher(1000, 10, batch -> sizes.add(batch.size()));
        b.add(row("12345"));
        b.add(row("1234"));      // 9 bytes: still open
        b.add(row("1"));         // 10 bytes: handed on
        b.add(row("x".repeat(50)));  // one row above the limit is a batch of its own
        b.flush();
        Assertions.assertEquals(Arrays.asList(3, 1), sizes);
    }

    @Test
    public void testNullCountsOneByte() {
        Assertions.assertEquals(3, RowBatcher.size(row(null, "ab")));
    }

    @Test
    public void testFlushOfNothingSendsNothing() {
        List<Integer> sizes = new ArrayList<>();
        RowBatcher b = new RowBatcher(2, 100, batch -> sizes.add(batch.size()));
        b.flush();
        Assertions.assertTrue(sizes.isEmpty());
    }

    @Test
    public void testLimitOfARequest() {
        Assertions.assertEquals(1024, RowBatcher.limit(0, 1024));       // not set: the server cap
        Assertions.assertEquals(100, RowBatcher.limit(100, 1024));
        Assertions.assertEquals(1024, RowBatcher.limit(5000, 1024));    // above the cap: the cap
        Assertions.assertEquals(1024, RowBatcher.limit(-1, 1024));
    }
}
