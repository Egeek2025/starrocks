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

import com.google.common.collect.Lists;
import com.google.common.collect.Maps;
import com.starrocks.sql.common.ErrorType;
import com.starrocks.sql.common.StarRocksPlannerException;
import com.starrocks.sql.optimizer.OptExpression;
import com.starrocks.sql.optimizer.base.ColumnRefFactory;
import com.starrocks.sql.optimizer.base.ColumnRefSet;
import com.starrocks.sql.optimizer.operator.Operator;
import com.starrocks.sql.optimizer.operator.logical.LogicalAggregationOperator;
import com.starrocks.sql.optimizer.operator.logical.LogicalCTEConsumeOperator;
import com.starrocks.sql.optimizer.operator.logical.LogicalProjectOperator;
import com.starrocks.sql.optimizer.operator.scalar.CallOperator;
import com.starrocks.sql.optimizer.operator.scalar.ColumnRefOperator;
import com.starrocks.sql.optimizer.operator.scalar.ScalarOperator;
import com.starrocks.sql.optimizer.rewrite.ReplaceColumnRefRewriter;

import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.stream.Collectors;

/**
 * The CTE rewrite of a Spark DISTINCT aggregate (spark_sum, spark_avg, spark_percentile_approx), called by
 * {@code MultiDistinctByCTERewriter} for every call {@link SparkAggregates#isSparkDistinctAggregate} accepts (phase 2
 * batch 5a, F32b).
 */
public final class SparkDistinctAggRewriter {
    private SparkDistinctAggRewriter() {
    }

    /*
     * Spark's sum/avg are not ordinary aggregates: their result type and rounding are Spark specific, so they
     * cannot be decomposed into count/sum/divide or replaced by multi_distinct_*. DISTINCT is therefore removed
     * by an explicit deduplication aggregation (group by the grouping keys and the value), and the Spark
     * aggregate runs over the deduplicated rows:
     *
     *      Agg[sum(distinct v1)] group by k
     *                  |
     *              Child Plan
     *
     * becomes
     *
     *      Agg[spark_sum(v1)] group by k
     *                  |
     *      Agg[] group by k, v1          <- deduplication
     *                  |
     *              CTEConsume
     */
    public static OptExpression build(ColumnRefOperator aggDistinctRef,
                                      CallOperator aggDistinctCall,
                                      LogicalAggregationOperator aggregate,
                                      OptExpression cteProduce, ColumnRefFactory factory,
                                      Map<ColumnRefOperator, ScalarOperator> projectionMap,
                                      BiFunction<OptExpression, ColumnRefSet, LogicalCTEConsumeOperator> buildCteConsume) {
        ColumnRefSet cteConsumeRequiredColumns = new ColumnRefSet();
        cteConsumeRequiredColumns.union(aggDistinctCall.getUsedColumns());
        List<ColumnRefOperator> groupingKeys = aggregate.getGroupingKeys();
        cteConsumeRequiredColumns.union(groupingKeys);

        LogicalCTEConsumeOperator cteConsume = buildCteConsume.apply(cteProduce, cteConsumeRequiredColumns);
        Map<ColumnRefOperator, ScalarOperator> rewriteMap = Maps.newHashMap();
        cteConsume.getCteOutputColumnRefMap().forEach((k, v) -> rewriteMap.put(v, k));
        ReplaceColumnRefRewriter rewriter = new ReplaceColumnRefRewriter(rewriteMap);
        CallOperator rewrittenCall = (CallOperator) rewriter.rewrite(aggDistinctCall);
        List<ColumnRefOperator> rewrittenGroupingKeys = groupingKeys.stream().
                map(column -> (ColumnRefOperator) rewriter.rewrite(column)).collect(Collectors.toList());
        // The outer projection replaces the original aggregate, so it must still expose the original grouping
        // key ids; the consume and the deduplication aggregate only carry the rewritten ones. This mapping is
        // otherwise added by the join loop, which a single distinct aggregate never reaches.
        for (int i = 0; i < groupingKeys.size(); ++i) {
            projectionMap.put(groupingKeys.get(i), rewrittenGroupingKeys.get(i));
        }

        // Deduplicate on the grouping keys and the distinct value. The aggregate has no aggregation functions,
        // it only groups. DISTINCT applies to the first argument only: the other arguments of
        // spark_percentile_approx (the percentage and the accuracy) are constants that the analyzer has checked,
        // and they are passed to the final call unchanged.
        for (int i = 1; i < rewrittenCall.getChildren().size(); i++) {
            if (!rewrittenCall.getChild(i).isConstant()) {
                throw new StarRocksPlannerException(ErrorType.USER_ERROR,
                        "%s(DISTINCT ...) requires constant arguments after the first one, got %s",
                        aggDistinctCall.getFnName(), rewrittenCall.getChild(i));
            }
        }
        ScalarOperator distinctArgument = rewrittenCall.getChild(0);
        OptExpression dedupInput = OptExpression.create(cteConsume);
        ColumnRefOperator dedupValueRef;
        if (distinctArgument instanceof ColumnRefOperator) {
            dedupValueRef = (ColumnRefOperator) distinctArgument;
        } else {
            // The argument is an expression: project it first so the deduplication can group by its value.
            dedupValueRef = factory.create(distinctArgument, distinctArgument.getType(), distinctArgument.isNullable());
            Map<ColumnRefOperator, ScalarOperator> projectMap = Maps.newHashMap();
            projectMap.put(dedupValueRef, distinctArgument);
            for (ColumnRefOperator groupingKey : rewrittenGroupingKeys) {
                projectMap.put(groupingKey, groupingKey);
            }
            dedupInput = OptExpression.create(new LogicalProjectOperator(projectMap), dedupInput);
        }
        List<ColumnRefOperator> dedupKeys = Lists.newArrayList(rewrittenGroupingKeys);
        if (!dedupKeys.contains(dedupValueRef)) {
            dedupKeys.add(dedupValueRef);
        }
        LogicalAggregationOperator dedupAggregate = new LogicalAggregationOperator.Builder().withOperator(aggregate).
                setAggregations(Maps.newHashMap()).
                setGroupingKeys(dedupKeys).
                setPartitionByColumns(dedupKeys).
                setPredicate(null).
                setLimit(Operator.DEFAULT_LIMIT).build();

        // The Spark aggregate runs over the deduplicated values and no longer carries DISTINCT.
        List<ScalarOperator> finalArguments = Lists.newArrayList(dedupValueRef);
        finalArguments.addAll(rewrittenCall.getChildren().subList(1, rewrittenCall.getChildren().size()));
        CallOperator finalCall = new CallOperator(rewrittenCall.getFnName(), rewrittenCall.getType(),
                finalArguments, rewrittenCall.getFunction(), false);
        Map<ColumnRefOperator, CallOperator> aggregateFn = Maps.newHashMap();
        aggregateFn.put(aggDistinctRef, finalCall);
        LogicalAggregationOperator finalAggregate = new LogicalAggregationOperator.Builder().withOperator(aggregate).
                setAggregations(aggregateFn).
                setGroupingKeys(rewrittenGroupingKeys).
                setPartitionByColumns(rewrittenGroupingKeys).
                setPredicate(null).
                setLimit(Operator.DEFAULT_LIMIT).build();

        return OptExpression.create(finalAggregate, OptExpression.create(dedupAggregate, dedupInput));
    }
}
