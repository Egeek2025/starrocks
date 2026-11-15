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

package com.starrocks.connector.parser.spark.plan;

import com.starrocks.catalog.FunctionSet;
import com.starrocks.sql.optimizer.operator.logical.LogicalAggregationOperator;
import com.starrocks.sql.optimizer.operator.scalar.CallOperator;

/**
 * Which Spark aggregates the native optimizer rules must keep away from the multi_distinct and two stage rewrites
 * (phase 2 batch 5a, F33a and F34). The Spark aggregates keep Spark semantics, so they cannot become multi_distinct_*
 * functions and the two stage aggregate rule refuses them: the DISTINCT marker would survive into a single phase
 * aggregate whose backend implementation ignores it. The CTE rewriter removes DISTINCT into an explicit
 * deduplication aggregation instead (SparkDistinctAggRewriter).
 */
public final class SparkAggregates {
    private SparkAggregates() {
    }

    // spark_percentile_approx (N-I5 of the second 2026-11-11 review) is deduplicated the same way: its summary
    // has no multi_distinct form, and the backend aggregate ignores the DISTINCT marker
    public static boolean isSparkDistinctAggregate(CallOperator call) {
        return call.isDistinct() && (FunctionSet.SPARK_SUM.equalsIgnoreCase(call.getFnName())
                || FunctionSet.SPARK_AVG.equalsIgnoreCase(call.getFnName())
                || FunctionSet.SPARK_PERCENTILE_APPROX.equalsIgnoreCase(call.getFnName()));
    }

    public static boolean containsSparkDistinctAggregate(LogicalAggregationOperator agg) {
        return agg.getAggregations().values().stream()
                .anyMatch(SparkAggregates::isSparkDistinctAggregate);
    }

    // group_concat distinct or avg distinct is not support two stage aggregate (SplitAggregateRule).
    // spark_sum(distinct) keeps the Spark overflow semantics only when the distinct values are
    // deduplicated first (the multi-phase plan removes DISTINCT before the final aggregation), so it
    // must not be rewritten to multi_distinct_sum by the two stage rule.
    public static boolean isTwoStageUnsafeDistinct(String fnName) {
        return FunctionSet.SPARK_AVG.equalsIgnoreCase(fnName)
                || FunctionSet.SPARK_SUM.equalsIgnoreCase(fnName)
                || FunctionSet.SPARK_PERCENTILE_APPROX.equalsIgnoreCase(fnName);
    }
}
