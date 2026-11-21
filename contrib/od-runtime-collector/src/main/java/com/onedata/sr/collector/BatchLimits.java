// Copyright 2026 OneData. Licensed under the Apache License, Version 2.0.

package com.onedata.sr.collector;

/**
 * The batch limits of one Execute (C1 ExecuteRequest.max_batch_rows / max_batch_bytes, D1204): 0 (not set) means the
 * C1 default (1024 rows, 1 MiB), lowered to the server cap when the cap is smaller; a negative value or a value above
 * the server cap (od.exec.max_batch_rows / max_batch_bytes) is refused with INVALID_ARGUMENT before the statement runs.
 *
 * <p>Why refuse rather than clip (batch12 section 3, left to SR1): C1 says the request values "不得超过" the server cap,
 * which is a rule for the client, and the Kyuubi side sends the same defaults as the server; a value above the cap is
 * a client configuration that disagrees with the server, and clipping it silently would hide that disagreement until
 * someone measured batch sizes. A refusal names both values at once.
 */
public final class BatchLimits {
    public static final int DEFAULT_ROWS = 1024;
    public static final long DEFAULT_BYTES = 1L << 20;

    public final int rows;
    public final long bytes;

    private BatchLimits(int rows, long bytes) {
        this.rows = rows;
        this.bytes = bytes;
    }

    /** @throws IllegalArgumentException with the message for INVALID_ARGUMENT */
    public static BatchLimits resolve(int requestedRows, long requestedBytes, int capRows, long capBytes) {
        return new BatchLimits((int) one("max_batch_rows", requestedRows, DEFAULT_ROWS, capRows),
                one("max_batch_bytes", requestedBytes, DEFAULT_BYTES, capBytes));
    }

    private static long one(String field, long requested, long dflt, long cap) {
        if (requested < 0) {
            throw new IllegalArgumentException(field + " must not be negative: " + requested);
        }
        if (requested == 0) {
            return Math.min(dflt, cap);
        }
        if (requested > cap) {
            throw new IllegalArgumentException(field + " " + requested + " is above the server limit " + cap);
        }
        return requested;
    }
}
