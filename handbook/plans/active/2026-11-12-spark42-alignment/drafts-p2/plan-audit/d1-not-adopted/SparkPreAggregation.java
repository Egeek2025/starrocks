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

import com.google.common.collect.ImmutableSet;
import com.starrocks.catalog.FunctionSet;
import com.starrocks.qe.SessionVariableConstants;
import com.starrocks.sql.optimizer.OptExpression;
import com.starrocks.sql.optimizer.operator.physical.PhysicalHashAggregateOperator;
import com.starrocks.sql.optimizer.operator.scalar.CallOperator;
import com.starrocks.sql.optimizer.operator.scalar.ColumnRefOperator;
import com.starrocks.sql.optimizer.statistics.ColumnStatistic;
import com.starrocks.sql.optimizer.statistics.Statistics;

import java.util.Set;

/**
 * The streaming pre-aggregation mode of the local phase of a Spark sum/avg (audit-plan-fixes-d.md).
 *
 * <p>A Spark DECIMAL sum or avg (and an integral sum under ANSI/TRY) is {@code spark_sum}/{@code spark_avg}, whose
 * intermediate state is a VARBINARY, larger in the hash table than the DECIMAL state of the native sum. In the
 * {@code auto} mode the backend passes rows through the local aggregation once the hash table is large and the
 * observed reduction is below the factor required for that size ({@code Aggregator::should_expand_preagg_hash_tables}),
 * so with the larger state it gives up earlier and the exchange carries most input rows with their serialized
 * states (spark-sql-perf q59 on SF100: 275M rows in, 182M out of the local aggregation, 53K groups, about 5s; the
 * native dialect pushes its sum below the join instead, which {@code spark_sum} does not allow, B6/C3).
 *
 * <p>When the estimate says the aggregation reduces the input well, the local phase is forced to pre-aggregate,
 * which is what the plan advisor's {@code StreamingAggTuningGuide} does after a run slower than
 * {@code slow_query_analyze_threshold} (q59: 2.3s). The mode only decides how much the local phase merges before
 * the exchange, never the result. The rule is read from the estimate, so it does not apply when the statistics of
 * a group by column are unknown, and it leaves an explicit {@code streaming_preaggregation_mode} alone.
 */
public final class SparkPreAggregation {

    /**
     * Input rows per estimated group above which the local phase is forced to pre-aggregate: the factor the plan
     * advisor requires of the final aggregation ({@code StreamingAggTuningAnalyzer.AGGREGATION_THRESHOLD}).
     */
    static final double MIN_ESTIMATED_REDUCTION = 25;

    /** The Spark aggregates with a VARBINARY intermediate state ({@code SparkAggregateBuiltins}). */
    private static final Set<String> SERIALIZED_STATE_AGGREGATES =
            ImmutableSet.of(FunctionSet.SPARK_SUM, FunctionSet.SPARK_AVG);

    private SparkPreAggregation() {
    }

    /**
     * The streaming pre-aggregation mode of the aggregation {@code optExpr}: {@code neededMode} (what
     * {@link PhysicalHashAggregateOperator#getNeededPreaggregationMode()} chose), or
     * {@link SessionVariableConstants#FORCE_PREAGGREGATION} when {@link #forcePreAggregation} holds and the needed
     * mode is {@code auto}.
     */
    public static String streamingPreaggregationMode(OptExpression optExpr, String neededMode) {
        if (!SessionVariableConstants.AUTO.equalsIgnoreCase(neededMode) || !forcePreAggregation(optExpr)) {
            return neededMode;
        }
        return SessionVariableConstants.FORCE_PREAGGREGATION;
    }

    static boolean forcePreAggregation(OptExpression optExpr) {
        if (!(optExpr.getOp() instanceof PhysicalHashAggregateOperator agg)
                || !agg.getType().isLocal() || !agg.canUseStreamingPreAgg() || optExpr.arity() != 1) {
            return false;
        }
        boolean serializedState = false;
        for (CallOperator call : agg.getAggregations().values()) {
            if (SERIALIZED_STATE_AGGREGATES.contains(call.getFnName())) {
                serializedState = true;
                break;
            }
        }
        if (!serializedState) {
            return false;
        }
        Statistics output = optExpr.getStatistics();
        Statistics input = optExpr.inputAt(0).getStatistics();
        if (output == null || input == null) {
            return false;
        }
        for (ColumnRefOperator groupBy : agg.getGroupBys()) {
            ColumnStatistic statistic = input.getColumnStatistics().get(groupBy);
            if (statistic == null || statistic.isUnknown()) {
                return false;
            }
        }
        double groups = output.getOutputRowCount();
        double rows = input.getOutputRowCount();
        return groups >= 1 && rows / groups > MIN_ESTIMATED_REDUCTION;
    }
}
