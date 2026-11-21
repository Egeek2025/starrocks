// Copyright 2026 OneData. Licensed under the Apache License, Version 2.0.

package com.onedata.sr.collector;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * The SQL text the od execution entry builds or checks. A user name goes into a statement only after
 * {@link UserNames#requireValid} (C1 "用户名校验"); identifiers are backquoted with doubled backquotes; a session
 * variable is a plain name and its value a single-quoted literal.
 */
public final class OdSql {
    private static final Pattern VARIABLE = Pattern.compile("[A-Za-z_][A-Za-z0-9_.]{0,127}");
    private static final Pattern RESERVED = Pattern.compile("custom_query_id", Pattern.CASE_INSENSITIVE);

    private OdSql() {
    }

    /**
     * {@code EXECUTE AS EXTERNAL USER `u` WITH NO REVERT}, the only form (C1, D1208: the FE carries the EXTERNAL USER
     * patches, port41 included); the name is checked first.
     */
    public static String executeAs(String user) {
        String u = UserNames.requireValid(user, "user");
        return "EXECUTE AS EXTERNAL USER `" + u + "` WITH NO REVERT";
    }

    /** D1193: a statement that mentions custom_query_id is not executed (the entry owns that variable). */
    public static boolean mentionsReservedVariable(String sql) {
        return sql != null && RESERVED.matcher(sql).find();
    }

    public static String quoteIdentifier(String name) {
        return "`" + name.replace("`", "``") + "`";
    }

    /** {@code SET name = 'value'}; a name that is not a plain variable name is refused. */
    public static String setVariable(String name, String value) {
        if (name == null || !VARIABLE.matcher(name).matches()) {
            throw new IllegalArgumentException("not a session variable name: " + name);
        }
        if (mentionsReservedVariable(name)) {
            throw new IllegalArgumentException("custom_query_id is set by the od execution entry only");
        }
        String v = value == null ? "" : value;
        return "SET " + name.toLowerCase(Locale.ROOT) + " = '" + v.replace("\\", "\\\\").replace("'", "''") + "'";
    }
}
