// Copyright 2021-present StarRocks, Inc. All rights reserved.
//
// Licensed under the Apache License, Version 2.0 (the "License");
// you may not use this file except in compliance with the License.
// You may obtain a copy of the License at
//
//     http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS,
// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
// See the License for the specific language governing permissions and
// limitations under the License.

package com.starrocks.connector.parser.spark.function;

import com.starrocks.catalog.Function;
import com.starrocks.server.GlobalStateMgr;
import com.starrocks.sql.analyzer.SemanticException;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * The disposition of the Spark 3.5.2 functions in the Spark dialect (plan 2026-11-09 section 5.1) and the runtime
 * safety net built on it (section 5.2): a call that no disposition covers is an analysis error, so a function that
 * StarRocks happens to share with Spark cannot silently run the StarRocks semantics.
 *
 * <p>Every function StarRocks shares with Spark falls into exactly one disposition:
 * <ul>
 *   <li>a rule in {@link Spark2SRFunctionCallTransformer} (parse time) or {@link SparkFunctionRewriter}
 *       (analysis time): the call is rewritten;</li>
 *   <li>{@link SparkFunctionCatalog}: the call is rejected with a reason;</li>
 *   <li>{@link #PROVEN_EQUIVALENT}: the two functions agree, the StarRocks name is kept (plan catalog 2.1);</li>
 *   <li>{@link #ACCEPT_DOCUMENTED}: a measured difference that the plan accepts and records (D1 and the
 *       probes of catalog 2.4); a name listed here is a known difference, not a proof of equivalence.</li>
 * </ul>
 * {@link SparkFunctionDispositionTest} proves the partition of the shared names with the checked-in Spark name
 * list, which is also the set that feeds the runtime check.
 *
 * <p>The Spark side is the checked-in name list, not the adapter's own registries: an intersection computed from
 * the registries could never detect a name that no registry mentions.
 */
public final class SparkFunctionAlignment {
    /**
     * Spark 3.5.2 built-in function names, lower case, one per line, generated from the local Spark 3.5.2
     * installation ({@code SHOW FUNCTIONS} filtered to function names; operators such as {@code =} or
     * {@code ||} excluded). The file is kept next to the other main resources and loaded once: unlike a Java
     * constant it stays the auditable, generated artifact, and the single class loader read costs nothing at
     * analysis time.
     */
    private static final String SPARK_FUNCTION_NAMES_RESOURCE = "/spark/spark_3_5_2_function_names.txt";

    /**
     * Spark names whose StarRocks function is proven to agree; no rewrite is needed (plan catalog 2.1).
     *
     * <p>Catalog 2.1 also lists {@code current_user}, {@code ilike}, {@code session_user}, {@code user},
     * {@code transform_keys} and {@code transform_values}. None of them is a builtin of this line (the first
     * three are resolved as expressions, {@code ILIKE} is an operator and the two higher order functions are
     * resolved by the analyzer), so they are outside a FunctionSet enumeration.
     */
    public static final Set<String> PROVEN_EQUIVALENT = names(
            "array_append",
            "array_repeat", "bin",
            "character_length", "char_length", "coalesce", "corr", "count_if",
            "covar_pop", "covar_samp", "crc32", "cume_dist", "curdate", "current_date", "current_timezone",
            "dayofweek", "dayofyear", "degrees", "e",
            "find_in_set", "grouping_id", "hex", "ifnull", "last_day",
            "left", "like", "map_concat", "map_keys",
            "map_values", "md5", "named_struct",
            "percent_rank", "pi", "quarter", "radians",
            "regexp_count", "repeat", "reverse", "right", "sha2",
            "space", "stddev_pop", "stddev_samp",
            "translate", "url_decode",
            "uuid", "var_pop", "var_samp", "weekday", "weekofyear");
    // Batch 31 (audit-b31-fix9.md P31-74): map_filter left this set for the rewrite of a second argument that is not
    // a lambda (SparkCollectionFunctions).
    // Batch 31 (audit-b31-fix8.md P31-58, P31-59): assert_true, raise_error and url_encode left this set for the
    // rewrites of SparkStringFunctions (the NULL of a holding assert_true, the NULL message of raise_error, the
    // URLEncoder form of url_encode).
    // Batch 31 (audit-b31-fix5.md P31-34, P31-35, P31-37): unhex and ascii left this set for the rewrites of
    // SparkStringFunctions (odd digits and invalid digits of unhex, the code point of ascii), array_join for the Spark
    // string of its elements (SparkCollectionFunctions).
    // Batch 18 (audit-b18.md): year, month, day, dayofmonth, hour, minute, second, row_number, rank, dense_rank, ntile
    // and grouping left this set for the result type casts of SparkResultTypes, negative and positive for the type
    // checks of SparkFunctionRewriter; max, min, array_max and array_min for ACCEPT_DOCUMENTED (NaN), and batch 21
    // moved those four to the rewrite of SparkFunctionRewriter. Batch 22 (audit-b22.md) moved array_distinct,
    // array_intersect and array_remove to that rewrite too: their FLOAT/DOUBLE elements compare as Spark does
    // (spark_array_distinct, spark_array_intersect, spark_array_remove); other element types keep the native function.

    /**
     * Measured differences that the plan accepts and records instead of rewriting: D1 (NaN and Infinity become
     * NULL in StarRocks, catalog 2.4 #12-#18), the pending probes (2.4 #24), the re-serialized JSON text
     * (2.4 #10) and the engine identity (2.4 #19).
     * The case mapping of upper/lower/ucase/lcase is no longer accepted: it runs spark_upper/spark_lower (N-I3 of
     * the second 2026-11-11 review).
     * A name here is a known difference, not a proof of equivalence, so it must not grow without a plan entry.
     */
    public static final Map<String, String> ACCEPT_DOCUMENTED;
    static {
        Map<String, String> accepted = new LinkedHashMap<>();
        // D1 (catalog 2.4 #12-#18): the measured NaN/Infinity differences of sqrt, asin, acos, pow, power, exp,
        // cot, log2, sin, cos, tan, atan, sinh, cosh, tanh, cbrt, atan2, sign/signum, the two argument log and
        // the DOUBLE ceil/floor are fixed by the spark_* mappings above. ln and log10 still agree with Spark on
        // the measured boundary values (a NaN and +/-Infinity propagate, a non-positive argument is NULL), so no
        // mapping is needed; they stay here until a fuzz run confirms it.
        accepted.put("ln", "D1: measured aligned; NaN/Infinity propagate, non-positive is NULL");
        accepted.put("log10", "D1: measured aligned; NaN/Infinity propagate, non-positive is NULL");
        // catalog 2.4 #24: measured pending, no difference in the value observed so far.
        // any_value left this map in batch 28 (B7): it is a rewrite now (first_value with OVER)
        accepted.put("max_by", "2.4 #24: ties and NULL pending");
        accepted.put("min_by", "2.4 #24: ties and NULL pending");
        accepted.put("map_entries", "2.4 #24: the struct field names pending");
        // catalog 2.4 #10: the raw JSON text differs, the parsed values do not.
        accepted.put("get_json_object", "2.4 #10: the nested JSON text is re-serialized");
        // catalog 2.4 #19: the engine identity, accepted by the plan.
        accepted.put("version", "2.4 #19: engine identity");
        // batch 18 put max, min, array_max and array_min here (a FLOAT/DOUBLE NaN compared with the IEEE operators);
        // batch 21 rewrites them to spark_max/spark_min/spark_array_max/spark_array_min (SparkFunctionRewriter).
        ACCEPT_DOCUMENTED = Collections.unmodifiableMap(accepted);
    }

    /** Every name in at least one disposition; an empty disposition set is not possible, hence the union. */
    private static final Set<String> ALIGNED_NAMES = buildAlignedNames();

    private static final class SparkFunctionNames {
        private static final Set<String> NAMES = readSparkFunctionNames();
    }

    private SparkFunctionAlignment() {
    }

    /** The Spark 3.5.2 built-in function names, lower case, unmodifiable. */
    public static Set<String> sparkFunctionNames() {
        return SparkFunctionNames.NAMES;
    }

    /** Whether the name is a built-in function of Spark 3.5.2 (a non-function keyword may be in the list too). */
    public static boolean isSparkFunction(String sparkName) {
        return sparkName != null && SparkFunctionNames.NAMES.contains(sparkName.toLowerCase(Locale.ROOT));
    }

    /**
     * Whether the Spark name has a disposition: a rewrite (parse or analysis time), an explicit rejection, a
     * proven equivalence or an accepted documented difference.
     */
    public static boolean isAligned(String sparkName) {
        return sparkName != null && ALIGNED_NAMES.contains(sparkName.toLowerCase(Locale.ROOT));
    }

    /**
     * The runtime safety net: rejects a Spark dialect call that StarRocks would otherwise resolve and run with
     * its own semantics. A name that StarRocks does not have is left alone, the resolver already reports
     * {@code No matching function} for it.
     *
     * <p>Only call nodes marked at parse time
     * ({@link com.starrocks.sql.ast.expression.FunctionCallExpr#isSparkDialect()}) reach this method; a view
     * body is re-parsed as plain SQL and loses the marker, so a view created in the default dialect is not
     * affected by a Spark session that queries it.
     */
    public static void checkAligned(String sparkName) {
        checkAligned(sparkName, sparkFunctionNames());
    }

    /**
     * The decision of {@link #checkAligned(String)} with the set of Spark names injected, so the logic can be
     * exercised with a name set that contains a shared but unclassified function.
     */
    static void checkAligned(String sparkName, Set<String> sparkFunctionNames) {
        if (sparkName == null) {
            return;
        }
        String name = sparkName.toLowerCase(Locale.ROOT);
        if (!sparkFunctionNames.contains(name) || isAligned(name)) {
            return;
        }
        // A name StarRocks does not have cannot run the StarRocks semantics: keep the resolver error.
        if (starRocksHasFunction(name)) {
            throw notAlignedException(name);
        }
    }

    /** The error of a shared Spark function that no disposition covers. */
    public static SemanticException notAlignedException(String sparkName) {
        StringBuilder message = new StringBuilder()
                .append("Function ").append(sparkName)
                .append(" is not aligned in the Spark dialect: StarRocks resolves a function with this name, but "
                        + "the dialect has no rewrite, rejection or accepted difference for it. Running the "
                        + "StarRocks function would silently change the semantics; add the function to the Spark "
                        + "function alignment catalog (rewrite, reject or accept_documented).");
        String reason = SparkFunctionCatalog.unsupportedReason(sparkName);
        if (reason != null) {
            message.append(" Catalog disposition: ").append(reason);
        }
        return new SemanticException(message.toString());
    }

    private static boolean starRocksHasFunction(String name) {
        // Reached only for a name that no disposition covers, which is already an error path: no name index is
        // kept, so a function registered late (for example a plugin builtin) is still seen.
        for (Function function : GlobalStateMgr.getCurrentState().getBuiltinFunctions()) {
            if (function.functionName().equalsIgnoreCase(name)) {
                return true;
            }
        }
        return false;
    }

    private static Set<String> buildAlignedNames() {
        Set<String> names = new TreeSet<>();
        names.addAll(Spark2SRFunctionCallTransformer.registeredNames());
        names.addAll(SparkFunctionRewriter.rewrittenNames());
        names.addAll(SparkFunctionCatalog.unsupportedFunctions().keySet());
        names.addAll(PROVEN_EQUIVALENT);
        names.addAll(ACCEPT_DOCUMENTED.keySet());
        return Collections.unmodifiableSet(names);
    }

    private static Set<String> readSparkFunctionNames() {
        try (InputStream input = SparkFunctionAlignment.class.getResourceAsStream(SPARK_FUNCTION_NAMES_RESOURCE)) {
            if (input == null) {
                throw new IllegalStateException("missing classpath resource " + SPARK_FUNCTION_NAMES_RESOURCE);
            }
            try (BufferedReader reader =
                         new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
                Set<String> names = reader.lines()
                        .map(String::trim)
                        .filter(line -> !line.isEmpty() && !line.startsWith("#"))
                        .map(line -> line.toLowerCase(Locale.ROOT))
                        .collect(Collectors.toCollection(TreeSet::new));
                return Collections.unmodifiableSet(names);
            }
        } catch (IOException e) {
            throw new IllegalStateException("cannot read " + SPARK_FUNCTION_NAMES_RESOURCE, e);
        }
    }

    private static Set<String> names(String... names) {
        return Collections.unmodifiableSet(new TreeSet<>(Arrays.asList(names)));
    }
}
