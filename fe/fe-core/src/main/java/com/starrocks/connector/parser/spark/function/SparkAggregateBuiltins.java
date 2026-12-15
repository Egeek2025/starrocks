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

import com.google.common.collect.Lists;
import com.starrocks.catalog.AggregateFunction;
import com.starrocks.type.AnyArrayType;
import com.starrocks.type.AnyElementType;
import com.starrocks.type.AnyStructType;
import com.starrocks.type.ArrayType;
import com.starrocks.type.DecimalType;
import com.starrocks.type.FloatType;
import com.starrocks.type.IntegerType;
import com.starrocks.type.ScalarType;
import com.starrocks.type.VarbinaryType;

import java.util.Arrays;
import java.util.function.Consumer;

import static com.starrocks.catalog.FunctionSet.SPARK_AVG;
import static com.starrocks.catalog.FunctionSet.SPARK_COLLECT_LIST;
import static com.starrocks.catalog.FunctionSet.SPARK_COLLECT_SET;
import static com.starrocks.catalog.FunctionSet.SPARK_MAX;
import static com.starrocks.catalog.FunctionSet.SPARK_MIN;
import static com.starrocks.catalog.FunctionSet.SPARK_PERCENTILE_APPROX;
import static com.starrocks.catalog.FunctionSet.SPARK_SUM;

/**
 * The builtin aggregates of the Spark dialect (collect_list/collect_set, avg, sum, percentile_approx), registered by
 * {@code FunctionSet#initAggregateBuiltins} at the position they always had, before group_concat (phase 2 batch 5a,
 * F4d). The registration goes through {@code FunctionSet#addBuiltin(AggregateFunction)}, but these aggregates are
 * internal targets of the Spark rewrite and get no agg_state combinator (_state, _merge, _union, _combine, _if):
 * every name registered here must be in {@link SparkFunctionNames#AGGREGATES_WITHOUT_AGG_STATE}, which
 * {@code FunctionSet#UNSUPPORTED_AGG_STATE_FUNCTIONS} includes.
 */
public final class SparkAggregateBuiltins {
    private final Consumer<AggregateFunction> sink;

    private SparkAggregateBuiltins(Consumer<AggregateFunction> sink) {
        this.sink = sink;
    }

    public static void register(Consumer<AggregateFunction> addBuiltin) {
        new SparkAggregateBuiltins(addBuiltin).registerAll();
    }

    private void addBuiltin(AggregateFunction aggFunc) {
        sink.accept(aggFunc);
    }

    private void registerAll() {
        // Spark collect_list/collect_set: NULL inputs are dropped and the result is never NULL, an empty or
        // all-NULL group yields an empty array.
        addBuiltin(AggregateFunction.createBuiltin(SPARK_COLLECT_LIST,
                Lists.newArrayList(AnyElementType.ANY_ELEMENT), AnyArrayType.ANY_ARRAY, AnyStructType.ANY_STRUCT, true,
                true, true, true));
        addBuiltin(AggregateFunction.createBuiltin(SPARK_COLLECT_SET,
                Lists.newArrayList(AnyElementType.ANY_ELEMENT), AnyArrayType.ANY_ARRAY, AnyStructType.ANY_STRUCT, true,
                true, true, true));
        // spark_collect_set(value, dedup_nan) needs no second signature: the registered one has varargs, and
        // FunctionAnalyzer fixes the argument types of the call (see SparkFunctionRewriter#rewriteCollectSet).

        // Batch 21 (audit-b21.md S4): Spark's max/min of FLOAT/DOUBLE, NaN is the greatest value. Like the native max/min
        // they ignore DISTINCT and have a window form; the intermediate is the value itself.
        for (ScalarType type : Arrays.<ScalarType>asList(FloatType.FLOAT, FloatType.DOUBLE)) {
            addBuiltin(AggregateFunction.createBuiltin(SPARK_MAX, Lists.newArrayList(type), type, type, true, true,
                    false));
            addBuiltin(AggregateFunction.createBuiltin(SPARK_MIN, Lists.newArrayList(type), type, type, true, true,
                    false));
        }

        // Spark avg(DECIMAL) returns DECIMAL(min(p + 4, 38), min(s + 4, 38)). The DECIMAL32/64/128
        // argument types are wildcard signatures; DecimalV3FunctionAnalyzer's spark_avg branch fixes
        // up the concrete precision/scale once the actual argument type is known. The last argument is the
        // constant eval_mode of SparkEvalMode (batch 3); the aggregate reads it from its second input column.
        for (ScalarType type : Arrays.asList(DecimalType.DECIMAL32, DecimalType.DECIMAL64, DecimalType.DECIMAL128)) {
            addBuiltin(AggregateFunction.createBuiltin(SPARK_AVG,
                    Lists.newArrayList(type, IntegerType.TINYINT), DecimalType.DECIMAL128, VarbinaryType.VARBINARY,
                    false, true, false));
        }

        // Spark sum(DECIMAL) returns DECIMAL(min(p + 10, 38), s) and is NULL when the accumulated sum does
        // not fit. As for spark_avg, the concrete precision/scale is filled in by DecimalV3FunctionAnalyzer.
        for (ScalarType type : Arrays.asList(DecimalType.DECIMAL32, DecimalType.DECIMAL64, DecimalType.DECIMAL128)) {
            addBuiltin(AggregateFunction.createBuiltin(SPARK_SUM,
                    Lists.newArrayList(type, IntegerType.TINYINT), DecimalType.DECIMAL128, VarbinaryType.VARBINARY,
                    false, true, false));
        }
        // Spark sum of an integral column is a BIGINT that wraps in LEGACY mode and raises in ANSI mode.
        for (ScalarType type : Arrays.asList(IntegerType.TINYINT, IntegerType.SMALLINT, IntegerType.INT,
                IntegerType.BIGINT)) {
            addBuiltin(AggregateFunction.createBuiltin(SPARK_SUM,
                    Lists.newArrayList(type, IntegerType.TINYINT), IntegerType.BIGINT, VarbinaryType.VARBINARY,
                    false, true, false));
        }

        // Spark percentile_approx keeps the child type, so the child is a wildcard and the concrete argument
        // and return types are filled in by FunctionAnalyzer once the actual child type is known. The result
        // is NULL when the percentage array is empty or when the group has no value, and DISTINCT is left to
        // the aggregate node of the plan.
        addBuiltin(AggregateFunction.createBuiltin(SPARK_PERCENTILE_APPROX,
                Lists.newArrayList(AnyElementType.ANY_ELEMENT, FloatType.DOUBLE), AnyElementType.ANY_ELEMENT,
                VarbinaryType.VARBINARY, false, false, false));
        addBuiltin(AggregateFunction.createBuiltin(SPARK_PERCENTILE_APPROX,
                Lists.newArrayList(AnyElementType.ANY_ELEMENT, new ArrayType(FloatType.DOUBLE)),
                AnyArrayType.ANY_ARRAY, VarbinaryType.VARBINARY, false, false, false));
        addBuiltin(AggregateFunction.createBuiltin(SPARK_PERCENTILE_APPROX,
                Lists.newArrayList(AnyElementType.ANY_ELEMENT, FloatType.DOUBLE, IntegerType.BIGINT),
                AnyElementType.ANY_ELEMENT, VarbinaryType.VARBINARY, false, false, false));
        addBuiltin(AggregateFunction.createBuiltin(SPARK_PERCENTILE_APPROX,
                Lists.newArrayList(AnyElementType.ANY_ELEMENT, new ArrayType(FloatType.DOUBLE),
                        IntegerType.BIGINT), AnyArrayType.ANY_ARRAY, VarbinaryType.VARBINARY, false, false, false));
    }
}
