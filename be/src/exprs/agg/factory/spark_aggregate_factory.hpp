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

#pragma once

#include <utility>

#include "exprs/agg/aggregate.h"
#include "exprs/agg/array_agg.h"
#include "exprs/agg/nullable_aggregate.h"
#include "exprs/agg/spark_avg.h"
#include "exprs/agg/spark_integer_sum.h"
#include "exprs/agg/spark_nullable_aggregate.h"
#include "exprs/agg/spark_percentile_approx.h"
#include "exprs/agg/spark_sum.h"
#include "types/logical_type.h"

namespace starrocks {

// The Spark dialect aggregate factories (phase 2 batch 5a, B4), moved out of AggregateFactory
// (agg/factory/aggregate_factory.hpp). The only user is agg/factory/spark_aggregate_resolver.cpp.
struct SparkAggregateFactory {
    // Spark collect_list/collect_set: drop NULL values and always return an array.
    template <typename ArrayAggState, bool IsSet>
    static AggregateFunctionPtr MakeSparkCollectAggregateFunctionV2() {
        return new ArrayAggAggregateFunctionV2<ArrayAggState, /*SkipNull=*/true, IsSet>();
    }

    // Spark avg(DECIMAL): checked int128 sum/count state, divides once at min(scale + 4, 38), NULL on overflow.
    template <LogicalType LT>
    static auto MakeSparkAvgAggregateFunction() {
        return new SparkAvgAggregateFunction<LT>();
    }

    // Spark sum(DECIMAL): checked int128 sum, NULL when it does not fit DECIMAL(min(p + 10, 38), s).
    template <LogicalType LT>
    static auto MakeSparkSumAggregateFunction() {
        return new SparkSumAggregateFunction<LT>();
    }

    // Spark sum(TINYINT/SMALLINT/INT/BIGINT) -> BIGINT: int128 accumulator, wrapped in ansi=false and
    // [ARITHMETIC_OVERFLOW] in ansi=true.
    template <LogicalType LT>
    static auto MakeSparkIntegerSumAggregateFunction() {
        return new SparkIntegerSumAggregateFunction<LT>();
    }

    // Spark percentile_approx: exact Greenwald-Khanna port, result type = argument type (or ARRAY<LT>).
    template <LogicalType LT, bool IsArrayPct>
    static auto MakeSparkPercentileApproxAggregateFunction() {
        return new SparkPercentileApproxAggregateFunction<LT, IsArrayPct>();
    }

    // Spark-only variant: same wrapper, plus a no-NULL batch fast path for the nested Spark aggregate.
    template <typename NestedState, IsAggNullPred<NestedState> AggNullPredType = AggNonNullPred<NestedState>>
    static AggregateFunctionPtr MakeSparkNullableAggregateFunctionVariadic(
            AggregateFunctionPtr nested_function, AggNullPredType null_pred = AggNullPredType());
};

template <typename NestedState, IsAggNullPred<NestedState> AggNullPredType>
AggregateFunctionPtr SparkAggregateFactory::MakeSparkNullableAggregateFunctionVariadic(
        AggregateFunctionPtr nested_function, AggNullPredType null_pred) {
    using AggregateDataType = NullableAggregateFunctionState<NestedState, false>;
    return new SparkNullableAggregateFunctionVariadic<AggregateDataType, AggNullPredType>(nested_function,
                                                                                          std::move(null_pred));
}

} // namespace starrocks
