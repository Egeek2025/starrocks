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

import com.google.common.collect.Lists;
import com.starrocks.catalog.FunctionSet;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.FunctionParams;
import com.starrocks.sql.ast.expression.IsNullPredicate;
import com.starrocks.sql.ast.expression.StringLiteral;
import com.starrocks.type.Type;

import java.util.ArrayList;
import java.util.List;

/**
 * Spark {@code typeof} of an argument that contains an aggregate (phase 2 batch 7, R1 of batch7-fixes.md).
 *
 * <p>The native analysis folds {@code typeof(x)} while it analyzes the call: {@code FunctionAnalyzer} replaces the
 * argument by the string literal of its type. The select analysis collects the aggregates of the select list only
 * afterwards, so {@code select typeof(count(*)) from t} has no aggregate left, is not an aggregation and returns one
 * row per input row. Spark decides the aggregation on the analyzed plan and folds {@code typeof} later, in the
 * optimizer, so the query is a global aggregation and returns exactly one row, for an empty input as well (measured
 * on Spark 3.5.2 and 4.2.0, b7/spark-expected.md).
 *
 * <p>The Spark call is replaced before its visit by {@code if(count(*) IS NULL, '<type>', '<type>')}: the value is
 * the type string Spark returns, and the {@code count(*)} keeps the statement an aggregation, a global one without
 * GROUP BY and one row per group with it, as before. The argument itself is not kept: Spark never evaluates the
 * argument of a folded {@code typeof} (its aggregates are pruned from the aggregation), so an argument that could
 * raise in ANSI mode must not run either. A native statement never comes here; it keeps its behavior.
 */
public final class SparkTypeOf {
    private SparkTypeOf() {
    }

    /**
     * The replacement of an analyzed Spark {@code typeof(<argument with an aggregate>)}, analyzed, or null when the
     * call is not one (the native visit then folds it as before).
     */
    public static Expr keepAggregation(FunctionCallExpr call, SparkDialectHooks.Bridge bridge) {
        if (!"typeof".equalsIgnoreCase(call.getFunctionName()) || call.getChildren().size() != 1
                || call.getParams().isStar()) {
            return null;
        }
        Expr argument = call.getChild(0);
        Type type = argument.getType();
        if (type == null || !containsAggregate(argument)) {
            return null;
        }
        String typeName = SparkTypeNames.simpleString(type);
        FunctionCallExpr count = new FunctionCallExpr(FunctionSet.COUNT, FunctionParams.createStarParam(),
                call.getPos());
        bridge.analyze(count);
        IsNullPredicate isNull = new IsNullPredicate(count, false);
        bridge.analyze(isNull);
        FunctionCallExpr value = new FunctionCallExpr(FunctionSet.IF,
                Lists.newArrayList(isNull, new StringLiteral(typeName), new StringLiteral(typeName)), call.getPos());
        bridge.analyze(value);
        return value;
    }

    /** Whether the analyzed expression has an aggregate call outside a window (the select analysis collects it). */
    private static boolean containsAggregate(Expr expr) {
        List<Expr> aggregates = new ArrayList<>();
        expr.collect((Expr e) -> e instanceof FunctionCallExpr f && f.getFn() != null && f.isAggregateFunction(),
                aggregates);
        return !aggregates.isEmpty();
    }
}
