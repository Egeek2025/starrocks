// Copyright 2026 OneData. Licensed under the Apache License, Version 2.0.

package com.onedata.sr.collector;

import java.util.regex.Pattern;

/**
 * The whole-string rule for a user name that the od execution entry puts into
 * {@code EXECUTE AS EXTERNAL USER `<user>` WITH NO REVERT} (C1 "用户名校验"): the same rule as the JDBC path of Kyuubi
 * ({@code KyuubiJdbcUtils.SAFE_SESSION_USER}, Kyuubi commit 4048ecf9b), checked by the engine before it sends and by
 * the plugin before it builds the statement. Letters, digits and {@code _ . -} only, 1 to 128 characters, no leading
 * dot or dash: nothing that needs quoting in an identifier, so a name cannot leave the backquotes. A name that fails is
 * {@code INVALID_ARGUMENT} and goes nowhere else.
 */
public final class UserNames {
    /** ASCII only; matched against the whole string, so a trailing line break is not accepted. */
    static final Pattern SAFE_USER = Pattern.compile("[A-Za-z0-9_][A-Za-z0-9_.-]{0,127}");

    private UserNames() {
    }

    public static boolean isValid(String user) {
        return user != null && SAFE_USER.matcher(user).matches();
    }

    /** The name itself, or an IllegalArgumentException that does not echo the rejected name (it may be hostile). */
    public static String requireValid(String user, String what) {
        if (!isValid(user)) {
            throw new IllegalArgumentException(what + " is not a valid user name: only letters, digits and _ . - are "
                    + "accepted, 1 to 128 characters, not starting with . or -");
        }
        return user;
    }
}
