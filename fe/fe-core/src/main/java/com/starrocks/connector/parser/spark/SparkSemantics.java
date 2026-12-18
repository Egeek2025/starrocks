// Copyright 2021-present StarRocks, Inc. All rights reserved.
//
// Licensed under the Apache License, Version 2.0 (the "License");
// you may not use this file except in compliance with the License.
// You may obtain a copy of the License at
//
//     https://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS,
// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
// See the License for the specific language governing permissions and
// limitations under the License.

package com.starrocks.connector.parser.spark;

import com.starrocks.qe.SessionVariable;
import com.starrocks.sql.analyzer.SemanticException;
import com.starrocks.sql.ast.expression.Expr;

import java.util.Locale;
import java.util.Objects;

/**
 * The Spark semantics a statement was written for: an immutable snapshot of the spark_* session variables, computed
 * once per statement when the Spark dialect parses it. Everything that depends on the Spark version or on a Spark
 * configuration reads the snapshot, never the session: the parser reads it through {@link #current()} while a
 * statement is parsed ({@link #enter}), the analyzer reads the snapshot that the parser attached to the call nodes
 * ({@code FunctionCallExpr#getSparkSemantics}). A version difference is therefore written into the rewritten SQL
 * (a function name or a constant argument), which is what a view stores, so a view keeps the semantics of the
 * session that created it and the backend never reads a spark_* variable.
 *
 * <p>{@link #of(SessionVariable)} is the only place that reads the raw variables; {@code SparkSemanticsUsageTest}
 * keeps it that way.
 */
public final class SparkSemantics {
    /** The Spark version whose semantics are emulated. */
    public enum Version {
        V3_5("3.5"),
        V4_2("4.2");

        private final String text;

        Version(String text) {
            this.text = text;
        }

        /** The value of the spark_version variable. */
        public String text() {
            return text;
        }

        /**
         * @throws IllegalArgumentException if the text is none of the versions
         */
        public static Version parse(String text) {
            String trimmed = text == null ? "" : text.trim();
            for (Version version : values()) {
                if (version.text.equals(trimmed)) {
                    return version;
                }
            }
            throw new IllegalArgumentException("spark_version must be one of 3.5, 4.2");
        }
    }

    /** spark.sql.legacy.timeParserPolicy. */
    public enum TimeParserPolicy {
        LEGACY,
        CORRECTED,
        EXCEPTION
    }

    /**
     * The digit generation of Double.toString/Float.toString, the constant argument of
     * {@code spark_double_to_string}/{@code spark_float_to_string}: Java 8 through 17 (Spark 3.5.2) or Java 19 and
     * later (Spark 4.2 on Java 21). The codes are the values of the backend's DigitMode.
     */
    public enum DigitMode {
        JDK17(0),
        SHORTEST(1);

        private final int code;

        DigitMode(int code) {
            this.code = code;
        }

        public int code() {
            return code;
        }
    }

    private static final String DEFAULT_RAW = "default";

    private static final SparkSemantics DEFAULTS = new SparkSemantics(Version.V3_5, false,
            TimeParserPolicy.EXCEPTION, true, DigitMode.JDK17, false);

    private static final ThreadLocal<SparkSemantics> CURRENT = new ThreadLocal<>();

    private final Version version;
    private final boolean ansi;
    private final TimeParserPolicy requestedTimeParserPolicy;
    private final boolean sizeOfNull;
    private final DigitMode digitMode;
    private final boolean caseSensitive;

    private SparkSemantics(Version version, boolean ansi, TimeParserPolicy requestedTimeParserPolicy,
                           boolean sizeOfNull, DigitMode digitMode, boolean caseSensitive) {
        this.version = version;
        this.ansi = ansi;
        this.requestedTimeParserPolicy = requestedTimeParserPolicy;
        this.sizeOfNull = sizeOfNull;
        this.digitMode = digitMode;
        this.caseSensitive = caseSensitive;
    }

    /** Spark 3.5 with its defaults: ANSI off, EXCEPTION, size(NULL) = -1, the JDK 17 digits, case insensitive. */
    public static SparkSemantics defaults() {
        return DEFAULTS;
    }

    /**
     * The snapshot the Spark parser attached to a node, or null when the node does not come from the Spark dialect.
     * Analysis time code reads this instead of {@link #current()}: a statement may be analyzed under another session
     * state than the one it was parsed in, and a view body under another statement entirely.
     */
    public static SparkSemantics of(Expr expr) {
        if (expr == null) {
            return null;
        }
        Object context = expr.getDialectContext();
        return context instanceof SparkSemantics ? (SparkSemantics) context : null;
    }

    /**
     * The one factory: computes the effective values from the raw variables. A null session gives the defaults.
     *
     * @throws SemanticException if a variable holds a value that SET would have rejected (it was set by a path
     *                           that skips the SET analyzer, such as a SET_VAR hint or a user property)
     */
    public static SparkSemantics of(SessionVariable sv) {
        if (sv == null) {
            return DEFAULTS;
        }
        Version version;
        try {
            version = Version.parse(sv.getSparkVersion());
        } catch (IllegalArgumentException e) {
            throw new SemanticException("spark_version must be one of 3.5, 4.2, got '%s'", sv.getSparkVersion());
        }
        boolean v42 = version == Version.V4_2;
        boolean ansi = ansi(sv.getSparkAnsiEnabledRaw(), v42);
        TimeParserPolicy policy = timeParserPolicy(sv.getSparkTimeParserPolicy(), v42);
        boolean sizeOfNull = sv.getSparkLegacySizeOfNullRaw() && !ansi;
        DigitMode digitMode = v42 ? DigitMode.SHORTEST : DigitMode.JDK17;
        return new SparkSemantics(version, ansi, policy, sizeOfNull, digitMode, sv.isSparkCaseSensitive());
    }

    private static boolean ansi(String raw, boolean v42) {
        String value = raw == null ? DEFAULT_RAW : raw.trim().toLowerCase(Locale.ROOT);
        switch (value) {
            case DEFAULT_RAW:
                return v42;
            case "true":
                return true;
            case "false":
                return false;
            default:
                throw new SemanticException("spark_ansi_enabled must be one of default, true, false, got '%s'", raw);
        }
    }

    private static TimeParserPolicy timeParserPolicy(String raw, boolean v42) {
        String value = raw == null ? DEFAULT_RAW : raw.trim();
        if (value.equalsIgnoreCase(DEFAULT_RAW)) {
            return v42 ? TimeParserPolicy.CORRECTED : TimeParserPolicy.EXCEPTION;
        }
        try {
            return TimeParserPolicy.valueOf(value.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new SemanticException(
                    "spark_time_parser_policy must be one of default, LEGACY, CORRECTED, EXCEPTION, got '%s'", raw);
        }
    }

    // ------------------------------------------- the parse time scope -------------------------------------------

    /** Restores the previous snapshot of the thread when closed. */
    public static final class Scope implements AutoCloseable {
        private final SparkSemantics previous;
        private boolean closed;

        private Scope(SparkSemantics previous) {
            this.previous = previous;
        }

        @Override
        public void close() {
            if (closed) {
                return;
            }
            closed = true;
            if (previous == null) {
                CURRENT.remove();
            } else {
                CURRENT.set(previous);
            }
        }
    }

    /**
     * Makes the snapshot the one that {@link #current()} returns on this thread until the scope is closed. The
     * Spark dialect opens it around the parsing of a statement list; scopes nest.
     */
    public static Scope enter(SparkSemantics semantics) {
        Objects.requireNonNull(semantics, "semantics");
        Scope scope = new Scope(CURRENT.get());
        CURRENT.set(semantics);
        return scope;
    }

    /**
     * The snapshot of the statement being parsed on this thread, the defaults outside a scope. For parse time code
     * only (the AST builders and the function translator): analysis time code must read the snapshot that the
     * parser attached to the node, because the analysis of a statement runs under another session state and, for a
     * view, another statement.
     */
    public static SparkSemantics current() {
        SparkSemantics semantics = CURRENT.get();
        return semantics == null ? DEFAULTS : semantics;
    }

    // --------------------------------------------------- values --------------------------------------------------

    public Version version() {
        return version;
    }

    public boolean isV42() {
        return version == Version.V4_2;
    }

    /** The effective spark.sql.ansi.enabled. */
    public boolean ansi() {
        return ansi;
    }

    /**
     * The parser that formats and parses: EXCEPTION uses the CORRECTED (DateTimeFormatter) one and only adds the
     * error for a value that the LEGACY parser alone accepts. The date pattern functions take the requested policy
     * ({@link #requestedTimeParserPolicy()}, batch 29: SparkDateTimeFunctions#patternPolicy) so that the backend can
     * raise that error.
     */
    public TimeParserPolicy timeParserPolicy() {
        return requestedTimeParserPolicy == TimeParserPolicy.EXCEPTION
                ? TimeParserPolicy.CORRECTED : requestedTimeParserPolicy;
    }

    /** The effective policy as the session asked for it, for warnings and EXPLAIN. */
    public TimeParserPolicy requestedTimeParserPolicy() {
        return requestedTimeParserPolicy;
    }

    /** The effective spark.sql.legacy.sizeOfNull: the variable's value and ANSI mode off. */
    public boolean sizeOfNull() {
        return sizeOfNull;
    }

    public DigitMode digitMode() {
        return digitMode;
    }

    public boolean caseSensitive() {
        return caseSensitive;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof SparkSemantics)) {
            return false;
        }
        SparkSemantics that = (SparkSemantics) o;
        return version == that.version && ansi == that.ansi
                && requestedTimeParserPolicy == that.requestedTimeParserPolicy && sizeOfNull == that.sizeOfNull
                && digitMode == that.digitMode && caseSensitive == that.caseSensitive;
    }

    @Override
    public int hashCode() {
        return Objects.hash(version, ansi, requestedTimeParserPolicy, sizeOfNull, digitMode, caseSensitive);
    }

    @Override
    public String toString() {
        return "SparkSemantics{version=" + version.text() + ", ansi=" + ansi + ", timeParserPolicy="
                + requestedTimeParserPolicy + ", sizeOfNull=" + sizeOfNull + ", digitMode=" + digitMode
                + ", caseSensitive=" + caseSensitive + "}";
    }
}
