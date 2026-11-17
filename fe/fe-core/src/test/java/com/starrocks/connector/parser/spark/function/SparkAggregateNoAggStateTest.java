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

package com.starrocks.connector.parser.spark.function;

import com.starrocks.catalog.AggregateFunction;
import com.starrocks.catalog.Function;
import com.starrocks.catalog.FunctionSet;
import com.starrocks.catalog.combinator.AggStateUtils;
import com.starrocks.qe.ConnectContext;
import com.starrocks.server.GlobalStateMgr;
import com.starrocks.sql.analyzer.SemanticException;
import com.starrocks.utframe.StarRocksAssert;
import com.starrocks.utframe.UtFrameUtils;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * The aggregates of the Spark dialect (spark_collect_list, spark_sum, ...) are internal targets of the Spark rewrite,
 * not user functions: they get no agg_state combinator (_state, _merge, _union, _combine, _if). Some of them have
 * pseudo intermediate or return types (ANY_STRUCT, ANY_ELEMENT) that the polymorphic analysis cannot resolve for a
 * combinator, so a registered combinator made a native call like spark_collect_list_state(v1) fail with an
 * IllegalStateException in PolymorphicFunctionAnalyzer instead of a plain "no matching function" error.
 */
public class SparkAggregateNoAggStateTest {
    private static final List<String> COMBINATOR_SUFFIXES = List.of(FunctionSet.STATE_SUFFIX,
            FunctionSet.STATE_UNION_SUFFIX, FunctionSet.STATE_MERGE_SUFFIX, FunctionSet.AGG_STATE_UNION_SUFFIX,
            FunctionSet.AGG_STATE_MERGE_SUFFIX, FunctionSet.AGG_STATE_IF_SUFFIX, FunctionSet.AGG_STATE_COMBINE_SUFFIX);

    private static ConnectContext connectContext;
    private static StarRocksAssert starRocksAssert;

    @BeforeAll
    public static void beforeClass() throws Exception {
        UtFrameUtils.createMinStarRocksCluster();
        connectContext = UtFrameUtils.createDefaultCtx();
        starRocksAssert = new StarRocksAssert(connectContext);
        starRocksAssert.withDatabase("test").useDatabase("test");
        starRocksAssert.withTable("CREATE TABLE `t0` (`v1` bigint NULL, `v2` decimal(10, 2) NULL, `v3` double NULL) " +
                "ENGINE=OLAP DUPLICATE KEY(`v1`) DISTRIBUTED BY HASH(`v1`) BUCKETS 3 " +
                "PROPERTIES (\"replication_num\" = \"1\");");
        // the native dialect: the regression was visible to users who never enable the Spark dialect
        connectContext.getSessionVariable().setSqlDialect("starrocks");
    }

    private static List<AggregateFunction> registeredSparkAggregates() {
        List<AggregateFunction> aggregates = new ArrayList<>();
        SparkAggregateBuiltins.register(aggregates::add);
        return aggregates;
    }

    @Test
    public void testEveryRegisteredSparkAggregateIsListed() {
        Set<String> registered = registeredSparkAggregates().stream().map(Function::functionName)
                .collect(Collectors.toCollection(TreeSet::new));
        Assertions.assertEquals(new TreeSet<>(SparkFunctionNames.AGGREGATES_WITHOUT_AGG_STATE), registered,
                "a Spark aggregate registered without being listed would get agg_state combinators again");
    }

    @Test
    public void testSparkAggregatesAreNotAggStateFunctions() {
        for (AggregateFunction aggFunc : registeredSparkAggregates()) {
            String signature = aggFunc.functionName() + List.of(aggFunc.getArgs());
            Assertions.assertFalse(AggStateUtils.isSupportedAggStateFunction(aggFunc, false), signature);
            Assertions.assertFalse(AggStateUtils.isSupportedAggStateFunction(aggFunc, true), signature);
        }
    }

    @Test
    public void testNoCombinatorIsRegistered() {
        Set<String> builtinNames = GlobalStateMgr.getCurrentState().getBuiltinFunctions().stream()
                .map(fn -> fn.functionName().toLowerCase(Locale.ROOT))
                .collect(Collectors.toSet());
        List<String> combinators = new ArrayList<>();
        for (String name : SparkFunctionNames.AGGREGATES_WITHOUT_AGG_STATE) {
            Assertions.assertTrue(builtinNames.contains(name), "the Spark aggregate itself stays registered: " + name);
            for (String suffix : COMBINATOR_SUFFIXES) {
                if (builtinNames.contains(name + suffix)) {
                    combinators.add(name + suffix);
                }
            }
        }
        Assertions.assertTrue(combinators.isEmpty(), "agg_state combinators of Spark aggregates: " + combinators);
    }

    private static void assertNoMatchingFunction(String sql, String functionName) {
        Exception e = Assertions.assertThrows(Exception.class, () -> UtFrameUtils.getPlanAndFragment(connectContext, sql));
        Assertions.assertInstanceOf(SemanticException.class, e, sql + " -> " + e);
        Assertions.assertTrue(e.getMessage().contains("No matching function with signature: " + functionName),
                sql + " -> " + e.getMessage());
    }

    @Test
    public void testNativeCallOfACombinatorIsAPlainAnalysisError() {
        // ANY_STRUCT intermediate type (spark_collect_list/spark_collect_set)
        assertNoMatchingFunction("select spark_collect_list_state(v1) from t0", "spark_collect_list_state");
        assertNoMatchingFunction("select spark_collect_set_union(spark_collect_set_state(v1)) from t0",
                "spark_collect_set_state");
        // ANY_ELEMENT return type over a VARBINARY state (spark_percentile_approx)
        assertNoMatchingFunction("select spark_percentile_approx_merge(spark_percentile_approx_state(v3, 0.5)) " +
                "from t0", "spark_percentile_approx_state");
        // concrete types (spark_sum/spark_avg): no combinator either
        assertNoMatchingFunction("select spark_sum_state(v1, 0) from t0", "spark_sum_state");
        assertNoMatchingFunction("select spark_avg_if(v2, 0, v1 > 0) from t0", "spark_avg_if");
    }

    @Test
    public void testAggStateColumnOfASparkAggregateIsRejected() {
        for (String name : List.of(FunctionSet.SPARK_COLLECT_LIST, FunctionSet.SPARK_SUM)) {
            String column = name + (name.equals(FunctionSet.SPARK_SUM) ? "(bigint, tinyint)" : "(bigint)");
            Exception e = Assertions.assertThrows(Exception.class, () -> starRocksAssert.withTable(
                    "CREATE TABLE `t_spark_state` (`k1` date, `s` " + column + ") DISTRIBUTED BY HASH(`k1`) " +
                            "PROPERTIES (\"replication_num\" = \"1\");"), column);
            Assertions.assertTrue(e.getMessage().contains("AggStateType function " + name + " is not supported"),
                    column + " -> " + e.getMessage());
        }
    }
}
