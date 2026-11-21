// Copyright 2026 OneData. Licensed under the Apache License, Version 2.0.

package com.onedata.sr.collector;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Collects rows into batches of at most {@code maxRows} rows and about {@code maxBytes} bytes (D1204): a batch is
 * handed on as soon as either limit is reached, so a single row larger than {@code maxBytes} is a batch of its own.
 * The size of a row is the sum of its cells (a NULL counts 1). {@link #flush} hands on what is left.
 */
public final class RowBatcher {
    private final int maxRows;
    private final long maxBytes;
    private final Consumer<List<List<byte[]>>> sink;
    private List<List<byte[]>> rows = new ArrayList<>();
    private long bytes;

    public RowBatcher(int maxRows, long maxBytes, Consumer<List<List<byte[]>>> sink) {
        if (maxRows < 1 || maxBytes < 1) {
            throw new IllegalArgumentException("maxRows and maxBytes must be positive");
        }
        this.maxRows = maxRows;
        this.maxBytes = maxBytes;
        this.sink = sink;
    }

    public void add(List<byte[]> row) {
        rows.add(row);
        bytes += size(row);
        if (rows.size() >= maxRows || bytes >= maxBytes) {
            flush();
        }
    }

    public void flush() {
        if (rows.isEmpty()) {
            return;
        }
        List<List<byte[]>> batch = rows;
        rows = new ArrayList<>();
        bytes = 0;
        sink.accept(batch);
    }

    static long size(List<byte[]> row) {
        long n = 0;
        for (byte[] cell : row) {
            n += cell == null ? 1 : cell.length;
        }
        return n;
    }

    /** The effective limit of a request: the request value when it is set and below the server cap, else the cap. */
    public static long limit(long requested, long cap) {
        return requested > 0 && requested < cap ? requested : cap;
    }
}
