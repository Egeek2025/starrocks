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

package com.starrocks.connector.parser.spark;

import com.starrocks.connector.parser.spark.function.Spark2SRFunctionCallTransformer;
import com.starrocks.connector.parser.spark.function.SparkFunctionAlignment;
import com.starrocks.connector.parser.spark.function.SparkFunctionCatalog;
import com.starrocks.connector.parser.spark.function.SparkFunctionRewriter;
import com.starrocks.server.GlobalStateMgr;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * The coverage guard of the Spark dialect (plan 2026-11-09 section 5.1): every function StarRocks shares with
 * Spark 3.5.2 falls into exactly one disposition, so a new or renamed builtin cannot silently run the StarRocks
 * semantics under the Spark dialect.
 *
 * <p>The dispositions are:
 * <ul>
 *   <li>{@link #SPARK_MAPPED}: the Spark name runs a {@code spark_*} backend function;</li>
 *   <li>a rule in {@link Spark2SRFunctionCallTransformer} (parse time) or {@link SparkFunctionRewriter}
 *       (analysis time): the call is rewritten;</li>
 *   <li>{@link SparkFunctionCatalog}: the call is rejected with a reason;</li>
 *   <li>{@link #PROVEN_EQUIVALENT}: the two functions agree, the StarRocks name is kept (plan catalog 2.1);</li>
 *   <li>{@link #ACCEPT_DOCUMENTED}: a measured difference that the plan accepts and records (D1 and the
 *       probes of catalog 2.4); a name listed here is a known difference, not a proof of equivalence.</li>
 * </ul>
 *
 * <p>The Spark side is the checked-in name list, not the adapter's own registries: an intersection computed
 * from the registries could never detect a name that no registry mentions.
 */
public class SparkFunctionDispositionTest extends SparkTestBase {
    /** Spark names that run a backend function with the Spark rules; the StarRocks name keeps its meaning. */
    private static final Map<String, String> SPARK_MAPPED = new LinkedHashMap<>();

    // The proven and accepted dispositions live in production code now: the runtime safety net of the analyzer
    // reads the same sets that this test partitions, so the classification has one source of truth.
    private static final Set<String> PROVEN_EQUIVALENT = SparkFunctionAlignment.PROVEN_EQUIVALENT;
    private static final Map<String, String> ACCEPT_DOCUMENTED = SparkFunctionAlignment.ACCEPT_DOCUMENTED;

    static {
        // The Spark names that run a spark_* backend function, with that function.
        SPARK_MAPPED.put("avg", "spark_avg");
        SPARK_MAPPED.put("sum", "spark_sum");
        SPARK_MAPPED.put("ceil", "spark_ceil");
        SPARK_MAPPED.put("ceiling", "spark_ceil");
        SPARK_MAPPED.put("floor", "spark_floor");
        SPARK_MAPPED.put("split_part", "spark_split_part");
        SPARK_MAPPED.put("date_format", "spark_date_format");
        SPARK_MAPPED.put("from_unixtime", "spark_from_unixtime");
        SPARK_MAPPED.put("unix_timestamp", "spark_unix_timestamp");
        // N-B1 and N-I3 of the second 2026-11-11 review
        SPARK_MAPPED.put("pmod", "spark_pmod");
        SPARK_MAPPED.put("upper", "spark_upper");
        SPARK_MAPPED.put("ucase", "spark_upper");
        SPARK_MAPPED.put("lower", "spark_lower");
        SPARK_MAPPED.put("lcase", "spark_lower");
        SPARK_MAPPED.put("to_date", "spark_to_date");
        // D1: the StarRocks functions turn NaN and +/-Infinity into NULL, Spark keeps them as values
        SPARK_MAPPED.put("sqrt", "spark_sqrt");
        SPARK_MAPPED.put("asin", "spark_asin");
        SPARK_MAPPED.put("acos", "spark_acos");
        SPARK_MAPPED.put("pow", "spark_pow");
        SPARK_MAPPED.put("power", "spark_pow");
        SPARK_MAPPED.put("exp", "spark_exp");
        SPARK_MAPPED.put("cot", "spark_cot");
        SPARK_MAPPED.put("log2", "spark_log2");
        SPARK_MAPPED.put("sin", "spark_sin");
        SPARK_MAPPED.put("cos", "spark_cos");
        SPARK_MAPPED.put("tan", "spark_tan");
        SPARK_MAPPED.put("atan", "spark_atan");
        SPARK_MAPPED.put("sinh", "spark_sinh");
        SPARK_MAPPED.put("cosh", "spark_cosh");
        SPARK_MAPPED.put("tanh", "spark_tanh");
        SPARK_MAPPED.put("cbrt", "spark_cbrt");
        SPARK_MAPPED.put("atan2", "spark_atan2");
        SPARK_MAPPED.put("sign", "spark_sign");
        // signum is not a StarRocks builtin of this branch: the Spark name is rewritten to spark_sign by the
        // parse time adapter, so it is outside the shared name coverage.
        SPARK_MAPPED.put("log", "spark_log");
        // batch 13: to_json runs spark_to_json (Spark's compact Jackson text); the default dialect keeps its JSON to_json.
        // format_number, encode and map_from_entries are Spark-only names on this line (rewritten at parse time).
        SPARK_MAPPED.put("to_json", "spark_to_json");
        // batch 16: map_from_arrays raises DUPLICATED_MAP_KEY / NULL_MAP_KEY like Spark (the native one keeps the last of a
        // repeated key), so it left the proven equivalent names
        SPARK_MAPPED.put("map_from_arrays", "spark_map_from_arrays");
        // to_char / to_varchar / to_timestamp / collect_list / collect_set are Spark-only names on this line:
        // the default dialect has no builtin of that name, so they are outside the shared-name coverage.
        // months_between is Spark-only on this branch as well, but the parse time adapter translates it to
        // spark_months_between, so it is counted in the rewrite bucket rather than here.
    }

    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
    }

    @Test
    public void testEveryFunctionSharedWithSparkHasExactlyOneDisposition() throws Exception {
        Set<String> sparkNames = SparkFunctionAlignment.sparkFunctionNames();
        // a few sentinels, so a truncated or misread list does not make the test pass on an empty intersection
        Assertions.assertTrue(sparkNames.containsAll(Arrays.asList("abs", "split_part", "to_char")),
                "the Spark function list is incomplete: " + sparkNames.size() + " names");

        Set<String> builtins = builtinNames();
        Set<String> shared = new TreeSet<>(sparkNames);
        shared.retainAll(builtins);
        Assertions.assertFalse(shared.isEmpty(), "no function is shared between Spark and StarRocks");

        Set<String> rewritten = new TreeSet<>(Spark2SRFunctionCallTransformer.registeredNames());
        rewritten.addAll(SparkFunctionRewriter.rewrittenNames());
        Set<String> rejected = SparkFunctionCatalog.unsupportedFunctions().keySet();

        // the spark_* mapping is a rewrite too; keep it in its own category for the exactly one check
        Set<String> rewrittenWithoutMapping = new TreeSet<>(rewritten);
        rewrittenWithoutMapping.removeAll(SPARK_MAPPED.keySet());

        assertDisjoint("spark_* mapping", SPARK_MAPPED.keySet(), "rewrite", rewrittenWithoutMapping);
        assertDisjoint("spark_* mapping", SPARK_MAPPED.keySet(), "reject", rejected);
        assertDisjoint("spark_* mapping", SPARK_MAPPED.keySet(), "equivalent", PROVEN_EQUIVALENT);
        assertDisjoint("spark_* mapping", SPARK_MAPPED.keySet(), "accepted", ACCEPT_DOCUMENTED.keySet());
        assertDisjoint("rewrite", rewrittenWithoutMapping, "reject", rejected);
        assertDisjoint("rewrite", rewrittenWithoutMapping, "equivalent", PROVEN_EQUIVALENT);
        assertDisjoint("rewrite", rewrittenWithoutMapping, "accepted", ACCEPT_DOCUMENTED.keySet());
        assertDisjoint("reject", rejected, "equivalent", PROVEN_EQUIVALENT);
        assertDisjoint("reject", rejected, "accepted", ACCEPT_DOCUMENTED.keySet());
        assertDisjoint("equivalent", PROVEN_EQUIVALENT, "accepted", ACCEPT_DOCUMENTED.keySet());

        // the declared sets must describe this branch: a stale entry means the list was not kept up to date
        assertDeclaredNamesExist("spark_* mapping", SPARK_MAPPED.keySet(), shared);
        assertDeclaredNamesExist("proven equivalent", PROVEN_EQUIVALENT, shared);
        assertDeclaredNamesExist("accepted", ACCEPT_DOCUMENTED.keySet(), shared);

        // the backend function of every mapping is a builtin of this branch
        for (Map.Entry<String, String> mapping : SPARK_MAPPED.entrySet()) {
            Assertions.assertTrue(builtins.contains(mapping.getValue()),
                    mapping.getKey() + " is mapped to " + mapping.getValue() + ", which is not a builtin");
        }

        List<String> unclassified = new ArrayList<>();
        List<String> ambiguous = new ArrayList<>();
        for (String name : shared) {
            List<String> hits = new ArrayList<>();
            if (SPARK_MAPPED.containsKey(name)) {
                hits.add("spark_* mapping");
            }
            if (rewrittenWithoutMapping.contains(name)) {
                hits.add("rewrite");
            }
            if (rejected.contains(name)) {
                hits.add("reject");
            }
            if (PROVEN_EQUIVALENT.contains(name)) {
                hits.add("equivalent");
            }
            if (ACCEPT_DOCUMENTED.containsKey(name)) {
                hits.add("accepted");
            }
            if (hits.isEmpty()) {
                unclassified.add(name);
            } else if (hits.size() > 1) {
                ambiguous.add(name + " " + hits);
            }
        }
        Assertions.assertTrue(unclassified.isEmpty(),
                "Spark functions shared with StarRocks without a disposition: " + unclassified
                        + "\n a rewritten name goes to Spark2SRFunctionCallTransformer / SparkFunctionRewriter,"
                        + " an unsupported one to SparkFunctionCatalog, a proven equivalent one to"
                        + " PROVEN_EQUIVALENT, an accepted difference to ACCEPT_DOCUMENTED");
        Assertions.assertTrue(ambiguous.isEmpty(), "Spark functions with more than one disposition: " + ambiguous);

        // the sizes are part of the contract: update them together with the classification of a new function
        int mapped = sharedCount(shared, SPARK_MAPPED.keySet());
        int rewrittenCount = sharedCount(shared, rewrittenWithoutMapping);
        int rejectedCount = sharedCount(shared, rejected);
        int equivalentCount = sharedCount(shared, PROVEN_EQUIVALENT);
        int acceptedCount = sharedCount(shared, ACCEPT_DOCUMENTED.keySet());
        System.out.println("Spark functions shared with StarRocks: " + shared.size()
                + " (spark_*: " + mapped + ", rewrite: " + rewrittenCount + ", reject: " + rejectedCount
                + ", equivalent: " + equivalentCount + ", accepted: " + acceptedCount + ")");
        Assertions.assertEquals(shared.size(), mapped + rewrittenCount + rejectedCount + equivalentCount
                        + acceptedCount,
                "the dispositions do not partition the shared functions");
    }

    /**
     * The two artifacts of the classification have to agree: {@code tools/spark-compat/golden/function_status.csv}
     * is the per function record the plan is audited against, while the sets of
     * {@link SparkFunctionAlignment} drive the runtime check. A name may not be an accepted difference in one and a
     * proven equivalence in the other: the upper/lower case mapping disagreement found by the 2026-11-11 code
     * review was exactly that, both artifacts describing the same function differently.
     */
    @Test
    public void testTheFunctionStatusCsvAgreesWithTheCode() throws Exception {
        Path csv = findRepoFile("tools/spark-compat/golden/function_status.csv");
        Assumptions.assumeTrue(csv != null,
                "the function status csv is part of a source checkout only, not of the test classpath");
        Map<String, String> dispositions = new TreeMap<>();
        for (String line : Files.readAllLines(csv, StandardCharsets.UTF_8)) {
            // the function, kind, occurrences, top20 and disposition fields precede the quoted free text notes
            String[] fields = line.split(",");
            if (fields.length < 5 || "function".equals(fields[0].trim())) {
                continue;
            }
            dispositions.put(fields[0].trim(), fields[4].trim());
        }
        Assertions.assertTrue(dispositions.size() >= 100,
                "the csv should list every audited function, found " + dispositions.size());
        Assertions.assertTrue(dispositions.containsKey("upper") && dispositions.containsKey("ceil"),
                "the csv is not the function status table: " + dispositions.keySet());

        List<String> contradictions = new ArrayList<>();
        for (Map.Entry<String, String> row : dispositions.entrySet()) {
            // a csv row that records an accepted difference may not be a proven equivalence in the code
            if ("accept_documented".equals(row.getValue()) && PROVEN_EQUIVALENT.contains(row.getKey())) {
                contradictions.add(row.getKey() + ": csv accept_documented, code PROVEN_EQUIVALENT");
            }
            // The reverse direction allows the code to be stricter: an entry whose reason records that nothing was
            // measured (the D1 placeholders of ln and log10) is not a claim of a difference.
            String reason = ACCEPT_DOCUMENTED.get(row.getKey());
            if (reason != null && !reason.contains("measured aligned") && !"accept_documented".equals(row.getValue())) {
                contradictions.add(row.getKey() + ": code ACCEPT_DOCUMENTED, csv " + row.getValue());
            }
        }
        Assertions.assertTrue(contradictions.isEmpty(),
                "the function status csv and SparkFunctionAlignment disagree: " + contradictions);

        // The case mapping is neither an accepted difference nor a proven equivalence any more: the Spark dialect
        // runs spark_upper/spark_lower, which map Unicode whatever lower_upper_support_utf8 is (N-I3 of the second
        // 2026-11-11 review; the StarRocks column path maps ASCII only by default, so upper(concat(s, 'ß')) stayed
        // 'ß' while Spark returns 'SS').
        for (String name : Arrays.asList("upper", "lower", "lcase", "ucase")) {
            Assertions.assertFalse(PROVEN_EQUIVALENT.contains(name), name + " is not proven equivalent");
            Assertions.assertFalse(ACCEPT_DOCUMENTED.containsKey(name), name + " is no longer an accepted difference");
            Assertions.assertTrue(SPARK_MAPPED.containsKey(name), name + " runs the Spark backend function");
        }
    }

    @Test
    public void testCaseMappingRunsTheSparkFunctions() throws Exception {
        // measured on Spark 3.5.2: upper(concat(k, 'ß')) / lower(concat(k, 'Ä')) / upper(concat(k, 'é')) /
        // lower(concat(k, 'İ')) of 'b' are BSS / bä / BÉ / bi̇, which the backend matched only with
        // lower_upper_support_utf8 = true; the names and the aliases run the Unicode backend functions
        assertPlanContains("select upper(ta), ucase(ta) from tall", "spark_upper(");
        assertPlanContains("select lower(ta), lcase(ta) from tall", "spark_lower(");
        assertPlanNotContains("select upper(ta) from tall", " upper(");
        // a constant is folded in the frontend with the Java mapping: Spark returns SS / STRASSE / àéî
        assertPlanContains("select upper('ß'), ucase('straße'), lcase('ÀÉÎ') from t0", "'SS'", "'STRASSE'", "'àéî'");
    }

    private static Path findRepoFile(String relative) {
        // surefire runs with the module directory as the working directory, so walk up to the checkout root
        for (Path dir = Paths.get("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
            Path candidate = dir.resolve(relative);
            if (Files.isRegularFile(candidate)) {
                return candidate;
            }
        }
        return null;
    }

    private static int sharedCount(Set<String> shared, Set<String> names) {
        Set<String> both = new TreeSet<>(shared);
        both.retainAll(names);
        return both.size();
    }

    private static void assertDisjoint(String left, Set<String> leftNames, String right, Set<String> rightNames) {
        Set<String> both = new TreeSet<>(leftNames);
        both.retainAll(rightNames);
        Assertions.assertTrue(both.isEmpty(), "functions with both " + left + " and " + right + ": " + both);
    }

    private static void assertDeclaredNamesExist(String disposition, Set<String> declared, Set<String> shared) {
        Set<String> missing = new TreeSet<>(declared);
        missing.removeAll(shared);
        Assertions.assertTrue(missing.isEmpty(),
                "names declared " + disposition + " that StarRocks does not have as a builtin of this branch: "
                        + missing);
    }

    private static Set<String> builtinNames() {
        return GlobalStateMgr.getCurrentState().getBuiltinFunctions().stream()
                .map(function -> function.functionName().toLowerCase(Locale.ROOT))
                .collect(Collectors.toCollection(TreeSet::new));
    }
}
