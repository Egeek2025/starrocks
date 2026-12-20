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

import com.starrocks.connector.parser.spark.SparkTestBase;
import com.starrocks.server.GlobalStateMgr;
import com.starrocks.sql.analyzer.SemanticException;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * The runtime safety net of the Spark dialect (plan 2026-11-09 section 5.2): a Spark call of a function that
 * StarRocks shares but no disposition covers is rejected at analysis time instead of silently running the
 * StarRocks semantics. The check only applies to nodes marked at parse time, so a view created in the default
 * dialect keeps the StarRocks meaning when a Spark session queries it.
 */
public class SparkFunctionAlignmentGuardTest extends SparkTestBase {
    /** The number of builtin functions Spark 3.5.2 and this branch share; part of the classification contract. */
    private static final int SHARED_FUNCTION_COUNT = 192;

    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
    }

    @Test
    public void testEverySharedFunctionIsAligned() {
        Set<String> builtins = builtinNames();
        Set<String> shared = new TreeSet<>(SparkFunctionAlignment.sparkFunctionNames());
        shared.retainAll(builtins);

        List<String> unaligned = shared.stream()
                .filter(name -> !SparkFunctionAlignment.isAligned(name))
                .collect(Collectors.toList());
        Assertions.assertTrue(unaligned.isEmpty(),
                "Spark functions shared with StarRocks without a disposition: " + unaligned);
        Assertions.assertEquals(SHARED_FUNCTION_COUNT, shared.size(),
                "the shared function count changed: classify the new function and update the contract");
    }

    @Test
    public void testSyntheticUnknownNameIsNotAligned() {
        Assertions.assertFalse(SparkFunctionAlignment.isSparkFunction("no_such_spark_function"));
        Assertions.assertFalse(SparkFunctionAlignment.isAligned("no_such_spark_function"));
        // Not a Spark 3.5.2 name at all, so the guard leaves the call alone.
        Assertions.assertDoesNotThrow(() -> SparkFunctionAlignment.checkAligned("no_such_spark_function"));
    }

    @Test
    public void testUnalignedSharedFunctionIsRejected() {
        // json_query is a StarRocks builtin that Spark 3.5.2 does not have, so it is not in the checked-in Spark
        // list; injecting it into the set simulates a same-name function that no disposition covers. The guard
        // must then raise the alignment error instead of letting the StarRocks function run.
        Assertions.assertFalse(SparkFunctionAlignment.isAligned("json_query"));
        SemanticException error = Assertions.assertThrows(SemanticException.class,
                () -> SparkFunctionAlignment.checkAligned("json_query", Set.of("json_query")));
        Assertions.assertTrue(error.getMessage().contains("not aligned in the Spark dialect"), error.getMessage());
        Assertions.assertTrue(error.getMessage().contains("json_query"), error.getMessage());
    }

    @Test
    public void testCatalogReasonIsIncludedInTheMessage() {
        // A catalog name is aligned, so the guard never reaches it; the message builder is defensive and carries
        // the catalog reason when one exists.
        String reason = SparkFunctionCatalog.unsupportedReason("aggregate");
        Assertions.assertNotNull(reason);
        SemanticException error = SparkFunctionAlignment.notAlignedException("aggregate");
        Assertions.assertTrue(error.getMessage().contains("not aligned in the Spark dialect"), error.getMessage());
        Assertions.assertTrue(error.getMessage().contains(reason), error.getMessage());
    }

    @Test
    public void testSparkNameStarRocksDoesNotHaveKeepsTheResolverError() {
        // inline_outer is a Spark 3.5.2 builtin that StarRocks does not have: the guard must not intercept the
        // existing analysis error. (batch 31 fix8, audit-b31-fix8.md: json_object_keys, the name this test used, is a
        // rewrite now; Spark 3.5.2 and 4.2.0 return ["key"] for json_object_keys('{"key": 1}'), measured.)
        analyzeFail("select inline_outer(array(named_struct('a', 1, 'b', 'x'))) from t0", "No matching function");
    }

    @Test
    public void testDefaultDialectViewIsSafeInASparkSession() throws Exception {
        // A view stores its SQL text and is re-parsed with the default dialect when it is used, so the parse-time
        // Spark marker is gone and the guard does not fire: the body keeps the StarRocks semantics even when a
        // Spark session queries it.
        connectContext.getSessionVariable().setSqlDialect("");
        try {
            starRocksAssert.withView("CREATE VIEW v_alignment_safety AS SELECT ceil(tj) AS c FROM tall");
        } finally {
            connectContext.getSessionVariable().setSqlDialect("spark");
        }
        assertPlanContains("select c from v_alignment_safety", "ceil");
        assertPlanNotContains("select c from v_alignment_safety", "spark_");
        // the same call written in the Spark session does take the Spark rewrite, so the check above is meaningful
        assertPlanContains("select ceil(tj) from tall", "spark_ceil");
    }

    private static Set<String> builtinNames() {
        return GlobalStateMgr.getCurrentState().getBuiltinFunctions().stream()
                .map(function -> function.functionName().toLowerCase(Locale.ROOT))
                .collect(Collectors.toCollection(TreeSet::new));
    }
}
