// Copyright 2026 OneData. Licensed under the Apache License, Version 2.0.

package com.onedata.sr.collector;

/**
 * The od execution protocol (C1) that this build serves. The proto file
 * {@code proto/od/runtime/v1/od_exec.proto} is the single source; {@code proto/od/runtime/v1/PROTOCOL} registers its
 * version and sha256, and the Kyuubi copy registers the same two values (D1190, D1192). The contract test checks that
 * the file, the registration and these constants agree, so a change of the proto that is not registered fails the
 * build.
 */
public final class OdExecProtocol {
    /** +1 for every addition; fields are only appended, never renumbered (C1 header comment). */
    public static final int VERSION = 1;

    /** sha256 of od_exec.proto as registered in PROTOCOL. */
    public static final String PROTO_SHA256 = "d7f4662c14535d2389d2a96bf494730b1371c1d4055810b54287deb6e0b9b1e4";

    /** The response header that carries {@link #VERSION} (C1). */
    public static final String VERSION_HEADER = "od-exec-version";

    /** Path of the proto file under the proto source root. */
    public static final String PROTO_PATH = "od/runtime/v1/od_exec.proto";

    private OdExecProtocol() {
    }
}
