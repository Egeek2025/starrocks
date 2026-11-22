// Copyright 2026 OneData. Licensed under the Apache License, Version 2.0.

package com.onedata.sr.collector;

import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Redacts an error text before it leaves the plugin (C2: "插件先脱敏", perf redacts once more by D105). Two passes:
 * the FE's own credential redactor (SqlCredentialRedactor: password, secret keys, IDENTIFIED BY, SET PASSWORD; the
 * same rule the FE applies to its audit statement), then the platform's D105 rule, the value of Kyuubi's
 * {@code kyuubi.server.redaction.regex} in the development deployment, with Kyuubi's replacement text. An error
 * that cannot be redacted (the FE pass throws) is replaced as a whole, so nothing unredacted gets out.
 */
final class Redactor {
    /** deploy/dev/kyuubi/conf/kyuubi-defaults.conf:129 (onedata-platform), the D105 rule of perf. */
    static final String PLATFORM_RULE = "(?i)(?<=password=')[^']*";
    /** Kyuubi's REDACTION_REPLACEMENT_TEXT, as perf's SqlRedactor. */
    static final String REPLACEMENT = "*********(redacted)";
    static final String UNREDACTABLE = "*********(redacted: the error text could not be redacted)";

    private static final Pattern RULE = Pattern.compile(PLATFORM_RULE);

    private final UnaryOperator<String> feCredentials;

    Redactor(UnaryOperator<String> feCredentials) {
        this.feCredentials = feCredentials;
    }

    String redact(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String s;
        try {
            s = feCredentials.apply(text);
        } catch (RuntimeException e) {
            return UNREDACTABLE;
        }
        if (s == null) {
            return UNREDACTABLE;
        }
        return RULE.matcher(s).replaceAll(Matcher.quoteReplacement(REPLACEMENT));
    }
}
