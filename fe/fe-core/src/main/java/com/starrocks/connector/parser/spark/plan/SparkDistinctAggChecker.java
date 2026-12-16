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
import com.google.common.collect.Lists;
import com.starrocks.catalog.FunctionSet;
import com.starrocks.sql.common.ErrorType;
import com.starrocks.sql.common.StarRocksPlannerException;
import com.starrocks.sql.optimizer.OptExpression;
import com.starrocks.sql.optimizer.OptExpressionVisitor;
import com.starrocks.sql.optimizer.operator.physical.PhysicalHashAggregateOperator;
import com.starrocks.sql.optimizer.operator.scalar.CallOperator;
import com.starrocks.sql.optimizer.task.TaskContext;
import com.starrocks.sql.optimizer.validate.PlanValidator;

import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Rejects a Spark dialect DISTINCT aggregate that reaches the physical plan with its DISTINCT marker and would
 * not be deduplicated (N-I6 of the second 2026-11-11 review). The DISTINCT marker can legitimately survive in the
 * physical plan because two later layers remove it:
 *
 * <ul>
 *   <li>the execution plan build ({@code PlanFragmentBuilder.rewriteAggDistinctFirstStageFunction}) replaces the
 *       DISTINCT {@code count}, {@code sum} or {@code array_agg} of an un-split aggregate by
 *       {@code multi_distinct_count}, {@code multi_distinct_sum} or {@code array_agg_distinct}; until batch 23 it
 *       did so for a single DISTINCT call only, and over a constant UNION input count(DISTINCT x), sum(DISTINCT x)
 *       returned 3/4 where Spark returns 2/3 (the default dialect as well); now several calls are rewritten when
 *       every one of them is such a call or deduplicates in the backend;</li>
 *   <li>the backend itself deduplicates {@code array_agg}, {@code group_concat}, {@code spark_collect_list} and
 *       {@code spark_collect_set} when the marker reaches them (see {@link #BACKEND_DEDUPLICATES}).</li>
 * </ul>
 *
 * <p>So the check accepts an aggregate whose DISTINCT calls are all backend or execution deduplicated, and rejects
 * everything else. The decision is made by the call,
 * which carries the dialect it was written in ({@link CallOperator#isSparkDialect()}), never by the session: a
 * view created in another dialect is re-parsed as StarRocks SQL and keeps running in a Spark session. A plan of
 * the default dialect is never rejected.
 */
public class SparkDistinctAggChecker implements PlanValidator.Checker {
    /**
     * The aggregates whose backend implementation deduplicates by itself when the DISTINCT marker reaches it
     * (FunctionContext::get_is_distinct): ArrayAggAggregateFunctionV2 (array_agg2, spark_collect_list and
     * spark_collect_set, be/src/exprs/agg/array_agg.h) and GroupConcatAggregateFunctionV2 (group_concat2,
     * be/src/exprs/agg/group_concat.h). The frontend names array_agg and group_concat resolve to the V2 functions
     * for the function version the frontend sends (aggregate_factory.cpp, func_version > 5 and > 6).
     */
    static final Set<String> BACKEND_DEDUPLICATES = ImmutableSet.of(
            FunctionSet.ARRAY_AGG, FunctionSet.GROUP_CONCAT,
            FunctionSet.SPARK_COLLECT_LIST, FunctionSet.SPARK_COLLECT_SET);

    /**
     * The aggregates that the execution plan build deduplicates when they are the only DISTINCT call of their
     * aggregate ({@code PlanFragmentBuilder.rewriteAggDistinctFirstStageFunction}): count becomes
     * multi_distinct_count, sum becomes multi_distinct_sum and array_agg becomes array_agg_distinct.
     */
    static final Set<String> EXECUTION_DEDUPLICATES = ImmutableSet.of(
            FunctionSet.COUNT, FunctionSet.SUM, FunctionSet.ARRAY_AGG);

    private static final SparkDistinctAggChecker INSTANCE = new SparkDistinctAggChecker();

    private SparkDistinctAggChecker() {
    }

    public static SparkDistinctAggChecker getInstance() {
        return INSTANCE;
    }

    @Override
    public void validate(OptExpression physicalPlan, TaskContext taskContext) {
        physicalPlan.getOp().accept(new Visitor(), physicalPlan, null);
    }

    private static final class Visitor extends OptExpressionVisitor<Void, Void> {
        @Override
        public Void visit(OptExpression optExpression, Void context) {
            for (OptExpression input : optExpression.getInputs()) {
                input.getOp().accept(this, input, null);
            }
            return null;
        }

        @Override
        public Void visitPhysicalHashAggregate(OptExpression optExpression, Void context) {
            PhysicalHashAggregateOperator aggregate = (PhysicalHashAggregateOperator) optExpression.getOp();
            List<CallOperator> distinctCalls = Lists.newArrayList();
            boolean everyCallBackendDeduplicates = true;
            for (CallOperator call : aggregate.getAggregations().values()) {
                if (!call.isDistinct() || !call.isSparkDialect()) {
                    continue;
                }
                distinctCalls.add(call);
                if (!BACKEND_DEDUPLICATES.contains(call.getFnName().toLowerCase(Locale.ROOT))) {
                    everyCallBackendDeduplicates = false;
                }
            }
            if (!distinctCalls.isEmpty() && !everyCallBackendDeduplicates
                    && !executionDeduplicatesTheOnlyCall(distinctCalls)) {
                throw new StarRocksPlannerException(ErrorType.USER_ERROR,
                        "Unsupported plan: DISTINCT aggregate %s was not rewritten, and the backend would "
                                + "aggregate the duplicate values", distinctCalls.get(0));
            }
            return visit(optExpression, context);
        }

        /**
         * The execution plan build ({@code PlanFragmentBuilder.rewriteAggDistinctFirstStageFunction}) replaces the
         * DISTINCT count, sum and array_agg of an un-split aggregate by their deduplicating functions: a single call
         * always, several calls (batch 23) when every DISTINCT call is one of those with one argument or
         * deduplicates in the backend. Otherwise the marker survives into the backend, which ignores it for every
         * other aggregate.
         */
        private static boolean executionDeduplicatesTheOnlyCall(List<CallOperator> distinctCalls) {
            if (distinctCalls.size() == 1) {
                return EXECUTION_DEDUPLICATES.contains(
                        distinctCalls.get(0).getFnName().toLowerCase(Locale.ROOT));
            }
            for (CallOperator call : distinctCalls) {
                String name = call.getFnName().toLowerCase(Locale.ROOT);
                boolean execution = EXECUTION_DEDUPLICATES.contains(name) && call.getChildren().size() == 1;
                if (!execution && !BACKEND_DEDUPLICATES.contains(name)) {
                    return false;
                }
            }
            return true;
        }
    }
}
