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

package com.starrocks.connector.parser.spark;

import com.starrocks.catalog.FunctionSet;
import com.starrocks.sql.analyzer.SemanticException;
import com.starrocks.sql.ast.expression.FunctionCallExpr;

/**
 * The Spark checks of the aggregate analysis (batch5a-isolation.md F13l, F15c). The native analyzers call these
 * methods unconditionally; each one returns at once for a function name that is not a Spark aggregate.
 */
public final class SparkAggregateAnalysis {

    private SparkAggregateAnalysis() {
    }

    /**
     * The argument checks of spark_collect_list/spark_collect_set in {@code ExpressionAnalyzer.Visitor}'s aggregate
     * check (former ExpressionAnalyzer HEAD cfdbe59aff5 lines 2048-2061): exactly one collected value, except the
     * constant dedup_nan BOOLEAN of spark_collect_set, and no ORDER BY.
     *
     * @param start the index of the first ORDER BY argument ({@code argumentTypes.length - orderByElemNum})
     */
    public static void checkCollect(String fnName, FunctionCallExpr node, int start) {
        if (!fnName.equals(FunctionSet.SPARK_COLLECT_LIST) && !fnName.equals(FunctionSet.SPARK_COLLECT_SET)) {
            return;
        }
        if (start != 1 && !SparkDialectHooks.isCollectSetWithDedupNan(fnName, start, node)) {
            throw new SemanticException(fnName + " should have exact one output expressions before" +
                    " [ORDER BY]", node.getPos());
        }
        // Spark collect_list/collect_set do not support ORDER BY, and the native implementation
        // would otherwise treat the ordering expressions as additional collected values.
        if (node.getParams().getOrderByElemNum() > 0) {
            throw new SemanticException(fnName + " does not support [ORDER BY]", node.getPos());
        }
    }
}
