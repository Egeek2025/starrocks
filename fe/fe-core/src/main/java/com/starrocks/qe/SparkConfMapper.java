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

package com.starrocks.qe;

import com.starrocks.connector.parser.spark.SparkSemantics;
import com.starrocks.connector.parser.spark.SparkSetStmt;
import com.starrocks.connector.parser.spark.SparkUnsupportedException;
import com.starrocks.sql.analyzer.SemanticException;
import com.starrocks.sql.ast.SetType;
import com.starrocks.sql.ast.SystemVariable;
import com.starrocks.sql.ast.expression.LiteralExpr;
import com.starrocks.sql.ast.expression.StringLiteral;
import org.apache.commons.lang3.EnumUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Maps the configuration keys of Spark's {@code SET key=value} to StarRocks session variables.
 *
 * <p>A key is handled in one of three ways:
 * <ul>
 *   <li>mapped: it becomes one or more StarRocks variables, e.g. {@code spark.sql.session.timeZone} becomes
 *   {@code time_zone};</li>
 *   <li>absorbed: the statement succeeds, does nothing and leaves a warning, e.g. {@code spark.executor.memory}.
 *   An unknown key is absorbed as well, unless {@code spark_strict_conf} is on;</li>
 *   <li>rejected: a value that changes the semantics and is not implemented, e.g. {@code
 *   spark.sql.caseSensitive=true}. A {@link SparkUnsupportedException} is thrown, so the statement is downgraded
 *   or fails with a clear message.</li>
 * </ul>
 * A key without a dot is a StarRocks variable and passes through. The mapping runs while parsing, it does not read
 * the session. What needs the session (warnings, strict mode) is carried in the {@link Result} and applied by
 * {@link SparkSetStmt} when the statement executes. The resulting variables are real StarRocks variables only, so
 * the statement is forwarded to the leader FE like any other SET. {@code spark.sql.ansi.enabled} only sets
 * {@code spark_ansi_enabled}; it does not change the {@code sql_mode} bits, the Spark semantics are driven by the
 * dialect itself.
 */
public final class SparkConfMapper {
    /** Keys that are known to have no effect on StarRocks. They never fail in strict mode. */
    private static final Pattern ABSORBED = Pattern.compile(
            "^(spark\\.executor\\..*|spark\\.driver\\..*|spark\\.sql\\.adaptive\\..*|spark\\.sql\\.files\\..*"
                    + "|spark\\.sql\\.shuffle\\.partitions|spark\\.sql\\.parquet\\..*|spark\\.sql\\.orc\\..*"
                    + "|spark\\.sql\\.hive\\..*|spark\\.sql\\.catalogimplementation|spark\\.sql\\.sources\\.default"
                    + "|spark\\.sql\\.mapkeydedup.*|spark\\.default\\..*"
                    + "|spark\\.dynamicallocation\\..*|spark\\.serializer|spark\\.speculation.*|spark\\.memory\\..*"
                    + "|spark\\.hadoop\\..*|spark\\.app\\..*|spark\\.ui\\..*|spark\\.network\\..*"
                    + "|hive\\.exec\\.dynamic\\.partition.*|hive\\.exec\\.max\\.dynamic\\.partitions.*"
                    + "|hive\\.exec\\.compress\\..*|hive\\.optimize\\..*|mapreduce\\..*|mapred\\..*)$");

    /**
     * Batch 27 Z13: keys that change the meaning of a query and that the dialect implements only at their Spark default
     * (the same in 3.5.2 and 4.2.0). The default is accepted and ignored; any other value is unsupported, because the
     * dialect would keep running with the default and give the results of another setting.
     */
    private static final Map<String, String> SEMANTIC_DEFAULTS = Map.ofEntries(
            Map.entry("spark.sql.groupbyordinal", "true"),
            Map.entry("spark.sql.orderbyordinal", "true"),
            Map.entry("spark.sql.groupbyaliases", "true"),
            Map.entry("spark.sql.legacy.setopsprecedence.enabled", "false"),
            Map.entry("spark.sql.decimaloperations.allowprecisionloss", "true"),
            Map.entry("spark.sql.legacy.parser.havingwithoutgroupbyaswhere", "false"),
            Map.entry("spark.sql.legacy.allowparameterlesscount", "false"),
            Map.entry("spark.sql.legacy.exponentliteralasdecimal.enabled", "false"),
            Map.entry("spark.sql.ansi.enforcereservedkeywords", "false"),
            Map.entry("spark.sql.ansi.doublequotedidentifiers", "false"),
            // batch 31 P31-7: the 4.2 kill switch of the global aggregate lowering of GROUP BY GROUPING SETS (())
            Map.entry("spark.sql.analyzer.loweremptygroupingsettoglobalaggregate.enabled", "true"),
            // batch 31 P31-23: false resolves an ORDER BY position against the columns ORDER BY adds (4.2.0
            // order-by-ordinal.sql, SELECT a FROM data ORDER BY 2, b); the dialect always resolves it first
            Map.entry("spark.sql.prioritizeordinalresolutioninsort.enabled", "true"));

    /** EXCEPTION raises when LEGACY and CORRECTED would disagree; the dialect cannot, so it runs CORRECTED. */
    static final String EXCEPTION_POLICY_NOTICE = "spark.sql.legacy.timeParserPolicy=EXCEPTION is treated as "
            + "CORRECTED: the dialect does not raise when LEGACY and CORRECTED would give different results";

    private SparkConfMapper() {
    }

    /**
     * The outcome of mapping one key.
     */
    public static final class Result {
        private final List<SystemVariable> variables = new ArrayList<>();
        private final List<SparkSetStmt.Notice> notices = new ArrayList<>();
        private Boolean ansiMode;

        public List<SystemVariable> getVariables() {
            return variables;
        }

        public List<SparkSetStmt.Notice> getNotices() {
            return notices;
        }

        /** Not null when the key switches ANSI mode on or off. */
        public Boolean getAnsiMode() {
            return ansiMode;
        }

        private Result variable(String name, String value) {
            // a null expression is "SET name = DEFAULT"
            variables.add(new SystemVariable(SetType.SESSION, name, value == null ? null : new StringLiteral(value)));
            return this;
        }

        private Result notice(String message, boolean unknownKey) {
            notices.add(new SparkSetStmt.Notice(message, unknownKey));
            return this;
        }
    }

    /**
     * Whether the key is a Spark or Hive style configuration key instead of a StarRocks variable. StarRocks
     * variables never contain a dot.
     */
    public static boolean isConfKey(String key) {
        return key.indexOf('.') >= 0;
    }

    /**
     * The StarRocks variable that holds the value of the configuration key, or null if there is none. For a key
     * that is not a configuration key (a StarRocks variable) it is the key itself.
     */
    public static String variableOf(String key) {
        if (!isConfKey(key)) {
            return key;
        }
        switch (key.toLowerCase(Locale.ROOT)) {
            case "spark.sql.casesensitive":
                return SessionVariable.SPARK_CASE_SENSITIVE;
            case "spark.sql.ansi.enabled":
                return SessionVariable.SPARK_ANSI_ENABLED;
            case "spark.sql.session.timezone":
                return SessionVariable.TIME_ZONE;
            case "spark.sql.legacy.sizeofnull":
                return SessionVariable.SPARK_LEGACY_SIZE_OF_NULL;
            case "spark.sql.legacy.allowautogeneratedaliasforview":
                return SessionVariable.SPARK_ALLOW_AUTO_GENERATED_ALIAS_FOR_VIEW;
            case "spark.sql.legacy.timeparserpolicy":
                return SessionVariable.SPARK_TIME_PARSER_POLICY;
            case "spark.sql.legacy.cteprecedencepolicy":
                return SessionVariable.SPARK_CTE_PRECEDENCE_POLICY;
            case "spark.sql.sources.partitionoverwritemode":
                return SessionVariable.SPARK_PARTITION_OVERWRITE_MODE;
            case "spark.sql.defaultcatalog":
                return SessionVariable.SPARK_DEFAULT_CATALOG;
            default:
                return null;
        }
    }

    /**
     * Maps {@code SET key=value}.
     *
     * @throws SparkUnsupportedException if the key or its value is not supported
     */
    public static Result set(String key, String rawValue) {
        String value = unquote(rawValue);
        Result result = new Result();
        if (!isConfKey(key)) {
            // a StarRocks session variable
            result.variable(key, value);
            if (SessionVariable.SPARK_TIME_PARSER_POLICY.equalsIgnoreCase(key)
                    && value.trim().equalsIgnoreCase("EXCEPTION")) {
                result.notice(EXCEPTION_POLICY_NOTICE, false);
            }
            return result;
        }
        String lower = key.toLowerCase(Locale.ROOT);
        switch (lower) {
            case "spark.sql.casesensitive":
                if (parseBool(key, value)) {
                    throw new SparkUnsupportedException("Spark SQL syntax is not supported yet: " + key
                            + "=true, StarRocks resolves table and column names case-insensitively");
                }
                return result.variable(SessionVariable.SPARK_CASE_SENSITIVE, "false");
            case "spark.sql.ansi.enabled":
                boolean ansi = parseBool(key, value);
                result.ansiMode = ansi;
                return result.variable(SessionVariable.SPARK_ANSI_ENABLED, String.valueOf(ansi));
            case "spark.sql.session.timezone":
                return result.variable(SessionVariable.TIME_ZONE, value);
            case "spark.sql.legacy.sizeofnull":
                return result.variable(SessionVariable.SPARK_LEGACY_SIZE_OF_NULL,
                        String.valueOf(parseBool(key, value)));
            case "spark.sql.legacy.allowautogeneratedaliasforview":
                return result.variable(SessionVariable.SPARK_ALLOW_AUTO_GENERATED_ALIAS_FOR_VIEW,
                        String.valueOf(parseBool(key, value)));
            case "spark.sql.legacy.timeparserpolicy":
                String policy = value.trim().toUpperCase(Locale.ROOT);
                if (!policy.equals("LEGACY") && !policy.equals("CORRECTED") && !policy.equals("EXCEPTION")) {
                    throw new SparkUnsupportedException("Spark SQL syntax is not supported yet: invalid value '"
                            + value + "' of " + key + ", expect LEGACY, CORRECTED or EXCEPTION");
                }
                result.variable(SessionVariable.SPARK_TIME_PARSER_POLICY, policy);
                return policy.equals("EXCEPTION") ? result.notice(EXCEPTION_POLICY_NOTICE, false) : result;
            case "spark.sql.legacy.cteprecedencepolicy":
                // batch 31 (audit-b31-fix2.md, P31-6): which definition a name of a nested WITH refers to
                String ctePolicy = value.trim().toUpperCase(Locale.ROOT);
                if (ctePolicy.equals("LEGACY")) {
                    throw new SparkUnsupportedException("Spark SQL syntax is not supported yet: " + key
                            + "=LEGACY, the Spark dialect resolves a nested CTE name with the CORRECTED or EXCEPTION "
                            + "policy only");
                }
                if (!ctePolicy.equals("CORRECTED") && !ctePolicy.equals("EXCEPTION")) {
                    throw new SparkUnsupportedException("Spark SQL syntax is not supported yet: invalid value '"
                            + value + "' of " + key + ", expect LEGACY, CORRECTED or EXCEPTION");
                }
                return result.variable(SessionVariable.SPARK_CTE_PRECEDENCE_POLICY, ctePolicy);
            case "spark.sql.sources.partitionoverwritemode":
                String mode = value.toLowerCase(Locale.ROOT);
                if (!mode.equals("static") && !mode.equals("dynamic")) {
                    throw new SparkUnsupportedException("Spark SQL syntax is not supported yet: invalid value '"
                            + value + "' of " + key + ", expect STATIC or DYNAMIC");
                }
                return result.variable(SessionVariable.SPARK_PARTITION_OVERWRITE_MODE, mode);
            case "spark.sql.defaultcatalog":
                return result.variable(SessionVariable.SPARK_DEFAULT_CATALOG, value);
            case "spark.sql.autobroadcastjointhreshold":
                // Spark counts bytes, StarRocks counts rows: only "disabled" has an exact counterpart
                if (value.trim().startsWith("-")) {
                    return result.variable(SessionVariable.BROADCAST_ROW_LIMIT, "-1");
                }
                return result.notice("Spark configuration '" + key + "' is ignored, StarRocks chooses the join "
                        + "strategy by cost (broadcast_row_limit limits the broadcast table by rows)", false);
            case "spark.sql.parser.escapedstringliterals":
                if (parseBool(key, value)) {
                    throw new SparkUnsupportedException("Spark SQL syntax is not supported yet: " + key + "=true");
                }
                return result.notice("Spark configuration '" + key + "' is ignored", false);
            default:
                break;
        }
        String semanticDefault = SEMANTIC_DEFAULTS.get(lower);
        if (semanticDefault != null) {
            if (parseBool(key, value) != Boolean.parseBoolean(semanticDefault)) {
                throw new SparkUnsupportedException("Spark SQL syntax is not supported yet: " + key + "=" + value.trim()
                        + ", the Spark dialect always runs with the default " + semanticDefault);
            }
            return result.notice("Spark configuration '" + key + "' is ignored, the Spark dialect always runs with "
                    + "the default " + semanticDefault, false);
        }
        if (ABSORBED.matcher(lower).matches()) {
            return result.notice("Spark configuration '" + key + "' is ignored, it has no effect on StarRocks", false);
        }
        return result.notice("Unknown configuration '" + key + "' is ignored, it has no effect on StarRocks", true);
    }

    /**
     * Maps {@code RESET key}: the variable behind the key goes back to its default.
     */
    public static Result reset(String key) {
        Result result = new Result();
        if (!isConfKey(key)) {
            return result.variable(key, null);
        }
        String variable = variableOf(key);
        if (variable != null) {
            if (SessionVariable.SPARK_ANSI_ENABLED.equals(variable)) {
                result.ansiMode = Boolean.FALSE;
            }
            return result.variable(variable, null);
        }
        String lower = key.toLowerCase(Locale.ROOT);
        return result.notice("Spark configuration '" + key + "' is ignored, it has no effect on StarRocks",
                !ABSORBED.matcher(lower).matches() && !SEMANTIC_DEFAULTS.containsKey(lower));
    }

    private static boolean parseBool(String key, String value) {
        String v = value.trim();
        if (v.equalsIgnoreCase("true")) {
            return true;
        }
        if (v.equalsIgnoreCase("false")) {
            return false;
        }
        throw new SparkUnsupportedException("Spark SQL syntax is not supported yet: invalid value '" + value
                + "' of " + key + ", expect true or false");
    }

    /**
     * Removes one pair of surrounding quotes, which Spark keeps in the raw value of SET.
     */
    static String unquote(String raw) {
        String v = raw == null ? "" : raw.trim();
        if (v.length() >= 2) {
            char first = v.charAt(0);
            char last = v.charAt(v.length() - 1);
            if ((first == '\'' || first == '"' || first == '`') && first == last) {
                return v.substring(1, v.length() - 1);
            }
        }
        return v;
    }

    /**
     * The canonical spelling of a Spark dialect switch assigned by SET (former part of
     * {@code SetStmtAnalyzer.analyzeSystemVariable}); every other variable is returned unchanged.
     */
    public static LiteralExpr normalizeSetValue(String variable, LiteralExpr resolvedExpression) {
        if (!variable.regionMatches(true, 0, "spark_", 0, "spark_".length())) {
            return resolvedExpression;
        }
        // Spark dialect switches: the values are stored in their canonical spelling, SparkSemantics reads them
        if (variable.equalsIgnoreCase(SessionVariable.SPARK_VERSION)) {
            try {
                resolvedExpression = new StringLiteral(
                        SparkSemantics.Version.parse(resolvedExpression.getStringValue()).text());
            } catch (IllegalArgumentException e) {
                throw new SemanticException(String.format("%s must be one of 3.5, 4.2, got '%s'",
                        SessionVariable.SPARK_VERSION, resolvedExpression.getStringValue()));
            }
        }

        if (variable.equalsIgnoreCase(SessionVariable.SPARK_ANSI_ENABLED)) {
            String value = resolvedExpression.getStringValue().trim().toLowerCase(Locale.ROOT);
            if (!value.equals("default") && !value.equals("true") && !value.equals("false")) {
                throw new SemanticException(String.format("%s must be one of default, true, false, got '%s'",
                        SessionVariable.SPARK_ANSI_ENABLED, resolvedExpression.getStringValue()));
            }
            resolvedExpression = new StringLiteral(value);
        }

        if (variable.equalsIgnoreCase(SessionVariable.SPARK_CTE_PRECEDENCE_POLICY)) {
            String value = resolvedExpression.getStringValue().trim();
            if (value.equalsIgnoreCase("default")) {
                value = "default";
            } else if (value.equalsIgnoreCase("CORRECTED") || value.equalsIgnoreCase("EXCEPTION")) {
                value = value.toUpperCase(Locale.ROOT);
            } else {
                throw new SemanticException(String.format("%s must be one of default, CORRECTED, EXCEPTION, got '%s'",
                        SessionVariable.SPARK_CTE_PRECEDENCE_POLICY, resolvedExpression.getStringValue()));
            }
            resolvedExpression = new StringLiteral(value);
        }

        if (variable.equalsIgnoreCase(SessionVariable.SPARK_TIME_PARSER_POLICY)) {
            String value = resolvedExpression.getStringValue().trim();
            if (value.equalsIgnoreCase("default")) {
                value = "default";
            } else if (EnumUtils.isValidEnumIgnoreCase(SparkSemantics.TimeParserPolicy.class, value)) {
                value = value.toUpperCase(Locale.ROOT);
            } else {
                throw new SemanticException(String.format(
                        "%s must be one of default, LEGACY, CORRECTED, EXCEPTION, got '%s'",
                        SessionVariable.SPARK_TIME_PARSER_POLICY, resolvedExpression.getStringValue()));
            }
            resolvedExpression = new StringLiteral(value);
        }
        return resolvedExpression;
    }
}
