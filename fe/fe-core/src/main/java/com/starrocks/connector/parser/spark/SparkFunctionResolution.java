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

import com.starrocks.catalog.AggregateFunction;
import com.starrocks.catalog.Function;
import com.starrocks.catalog.FunctionSet;
import com.starrocks.server.GlobalStateMgr;
import com.starrocks.sql.analyzer.SemanticException;
import com.starrocks.sql.ast.expression.ExprUtils;
import com.starrocks.type.ArrayType;
import com.starrocks.type.FloatType;
import com.starrocks.type.IntegerType;
import com.starrocks.type.Type;

import java.util.Arrays;
import java.util.List;

/**
 * The resolution of Spark functions and aggregates, called from the native {@code FunctionAnalyzer} and
 * {@code ExpressionAnalyzer} (phase 2 batch 5a, F15c/F15d).
 */
public final class SparkFunctionResolution {
    private SparkFunctionResolution() {
    }

    /**
     * Resolve a Spark dialect rewrite that pinned the return type. The ordinary resolution returns the first
     * overload that is identical on the arguments, so overloads that only differ in the return type (for example
     * the integer {@code spark_sum} returning BIGINT next to the DECIMAL one) cannot be told apart. The rewrite
     * knows the return type Spark chose, so this selects the overload with that return primitive.
     *
     * @return the matching function, or null when no registered overload has the pinned return type
     */
    public static Function getPinnedFunction(String fnName, Type[] argumentTypes, Type returnType) {
        if (returnType == null) {
            return null;
        }
        List<Function> functions = GlobalStateMgr.getCurrentState().getBuiltinFunctions();
        for (Function function : functions) {
            if (!function.getFunctionName().getFunction().equalsIgnoreCase(fnName)) {
                continue;
            }
            Type[] registeredArgs = function.getArgs();
            if (registeredArgs.length != argumentTypes.length) {
                continue;
            }
            boolean argumentsMatch = true;
            for (int i = 0; i < argumentTypes.length; i++) {
                if (!argumentTypes[i].matchesType(registeredArgs[i])) {
                    argumentsMatch = false;
                    break;
                }
            }
            // a pinned DECIMAL target accepts any registered DECIMAL32/64/128 return: the concrete precision and
            // scale are the pinned type, set on the function by the caller (spark_string_to_decimal and
            // spark_cast_integral register a bare DECIMAL128)
            boolean returnMatches = function.getReturnType().getPrimitiveType() == returnType.getPrimitiveType()
                    || (function.getReturnType().isDecimalV3() && returnType.isDecimalV3());
            if (argumentsMatch && returnMatches) {
                return function;
            }
        }
        return null;
    }

    /**
     * Bind the DECIMAL arguments of a pinned Spark overload to the actual types. A pinned overload is taken from
     * the builtin registry, which registers the DECIMAL source of {@code spark_cast_integral} as a wildcard
     * DECIMAL128; the plan time implicit cast rule rejects a wildcard decimal argument outside an aggregate
     * ("Resolved function spark_cast_integral has wildcard decimal as argument type"). The Spark rewrite has
     * already widened the argument to DECIMAL128 with its own precision and scale, which is exactly what the
     * backend function reads, so the wildcard is replaced by the actual DECIMAL argument type.
     */
    public static void bindPinnedDecimalArgs(Function function, Type[] argumentTypes) {
        Type[] registered = function.getArgs();
        Type[] bound = null;
        for (int i = 0; i < registered.length && i < argumentTypes.length; i++) {
            if (registered[i].isWildcardDecimal() && argumentTypes[i].isDecimalV3()) {
                if (bound == null) {
                    bound = Arrays.copyOf(registered, registered.length);
                }
                bound[i] = argumentTypes[i];
            }
        }
        if (bound != null) {
            function.setArgsType(bound);
        }
    }

    /** spark_collect_list/spark_collect_set. */
    public static boolean isCollect(String fnName) {
        return fnName.equals(FunctionSet.SPARK_COLLECT_LIST) || fnName.equals(FunctionSet.SPARK_COLLECT_SET);
    }

    /**
     * The return type of collect_list/collect_set (former branch of
     * {@code FunctionAnalyzer.getAdjustedAnalyzedAggregateFunction}). Returns the {@code outputConst} of the caller.
     */
    public static boolean rectifyCollect(Function fn, String fnName, Type[] argsTypes, Boolean[] argumentIsConstants) {
        // Spark collect_list/collect_set use the same struct-of-arrays intermediate type as array_agg.
        if (argsTypes.length != 0 && argsTypes[0].isArrayType() &&
                ((ArrayType) argsTypes[0]).getItemType().isDecimal256()) {
            throw new SemanticException(
                    "Array function '" + fnName + "' is not supported for DECIMAL256 type");
        }

        fn.setRetType(new ArrayType(argsTypes[0]));
        // An empty or all-NULL group must produce an empty array, never NULL, so the aggregate result
        // must not be nullable. Otherwise the aggregator replaces the zero-row result with NULL.
        fn.setIsNullable(false);
        return argumentIsConstants[0];
    }

    /** collect_set always deduplicates, regardless of whether the caller wrote DISTINCT. */
    public static void rectifyCollectDistinct(String fnName, AggregateFunction fn) {
        if (fnName.equals(FunctionSet.SPARK_COLLECT_SET)) {
            fn.setIsDistinct(true);
        }
    }

    /**
     * spark_percentile_approx: the concrete argument and return types once the child type is known (former branch
     * of {@code FunctionAnalyzer.getAdjustedAnalyzedAggregateFunction}).
     */
    public static Function rectifyPercentileApprox(String fnName, Type[] argumentTypes, int argSize) {
        // Spark's percentile_approx keeps the child type, so the builtin is registered with a wildcard child
        // and the concrete argument and return types are set here, once the child type is known. The
        // rewriter already cast the percentage to DOUBLE or ARRAY<DOUBLE> and the accuracy to BIGINT, so
        // this also keeps the argument types the backend expects. An array percentage returns ARRAY<child>.
        boolean arrayPercentage = argumentTypes[1].isArrayType();
        Type percentageType = arrayPercentage ? new ArrayType(FloatType.DOUBLE) : FloatType.DOUBLE;
        Type[] argsTypes = argSize == 3
                ? new Type[] {argumentTypes[0], percentageType, IntegerType.BIGINT}
                : new Type[] {argumentTypes[0], percentageType};
        Function fn = ExprUtils.getBuiltinFunction(fnName, argsTypes, Function.CompareMode.IS_NONSTRICT_SUPERTYPE_OF);
        fn = fn.copy();
        fn.setArgsType(argsTypes); // as accepting various types
        fn.setRetType(arrayPercentage ? new ArrayType(argumentTypes[0]) : argumentTypes[0]);
        return fn;
    }
}
