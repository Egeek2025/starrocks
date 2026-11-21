// Copyright 2026 OneData. Licensed under the Apache License, Version 2.0.

package com.onedata.sr.collector;

/**
 * C1 OpenSessionResponse.server_version_text (Kyuubi GetInfo), from the FE's version class
 * ({@code com.starrocks.common.Version}, read at run time by FeInternals: its fields are compile-time constants, so a
 * direct reference would carry the values of the FE this plugin was compiled against). An FE built without version
 * information has "UNKNOWN" there (the development image and port41 builds, K0a/K0b F4); then the text says so
 * explicitly instead of passing "UNKNOWN-UNKNOWN" on.
 */
public final class ServerVersion {
    /** The placeholder when the FE carries no version (K0b F4). */
    public static final String UNKNOWN = "version unknown (FE built without version information)";

    private ServerVersion() {
    }

    /** {@code version-commit}, {@code version} without a commit, or {@link #UNKNOWN}. */
    public static String text(String version, String commit) {
        if (!known(version)) {
            return UNKNOWN;
        }
        return known(commit) ? version.trim() + "-" + commit.trim() : version.trim();
    }

    private static boolean known(String s) {
        return s != null && !s.isBlank() && !"UNKNOWN".equalsIgnoreCase(s.trim());
    }
}
