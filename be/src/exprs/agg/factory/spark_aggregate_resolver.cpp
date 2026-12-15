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

// The Spark dialect aggregate registrations (phase 2 batch 5a, B5 and B6), moved out of
// aggregate_resolver_others.cpp and aggregate_resolver.hpp. AggregateFuncResolver::register_others() calls
// register_spark() last; every key registered here is a spark_* name, so the order does not change any lookup.

#include <string>

#include "exprs/agg/factory/aggregate_factory.hpp"
#include "exprs/agg/factory/aggregate_resolver.hpp"
#include "exprs/agg/factory/spark_aggregate_factory.hpp"
#include "exprs/agg/maxmin.h"
#include "types/logical_type.h"
#include "types/logical_type_infra.h"

namespace starrocks {

// Declared in aggregate_resolver.hpp. Defined here because this translation unit is its only user.
template <LogicalType ArgType, LogicalType RetType, class StateType, typename SpecificAggFunctionPtr,
          IsAggNullPred<StateType> AggNullPred>
void AggregateFuncResolver::add_aggregate_mapping_spark_variadic(const std::string& name, bool is_window,
                                                                 SpecificAggFunctionPtr fun, AggNullPred null_pred) {
    track_function(fun);
    _infos_mapping.emplace(std::make_tuple(name, ArgType, RetType, false, false), fun);
    auto variadic_agg = SparkAggregateFactory::MakeSparkNullableAggregateFunctionVariadic<StateType>(fun, null_pred);
    _infos_mapping.emplace(std::make_tuple(name, ArgType, RetType, false, true), track_function(variadic_agg));

    if (is_window) {
        _infos_mapping.emplace(std::make_tuple(name, ArgType, RetType, true, false), fun);
        auto variadic_agg =
                SparkAggregateFactory::MakeSparkNullableAggregateFunctionVariadic<StateType>(fun, std::move(null_pred));
        _infos_mapping.emplace(std::make_tuple(name, ArgType, RetType, true, true), track_function(variadic_agg));
    }
}

struct SparkPercentileApproxDispatcher {
    template <LogicalType lt>
    void operator()(AggregateFuncResolver* resolver) {
        if constexpr (lt == TYPE_TINYINT || lt == TYPE_SMALLINT || lt == TYPE_INT || lt == TYPE_BIGINT ||
                      lt == TYPE_FLOAT || lt == TYPE_DOUBLE || lt == TYPE_DECIMAL32 || lt == TYPE_DECIMAL64 ||
                      lt == TYPE_DECIMAL128 || lt == TYPE_DATE || lt == TYPE_DATETIME) {
            // Result: the argument type for a scalar percentage, ARRAY<argument type> for an array one.
            // The null predicate is type aware: a scalar DECIMAL result that overflows the argument
            // precision is NULL, exactly like Spark's cast of the percentile value.
            resolver->add_aggregate_mapping_variadic<lt, lt, SparkPercentileApproxState, AggregateFunctionPtr,
                                                     SparkPercentileApproxNullPred<lt, false>>(
                    "spark_percentile_approx", false,
                    SparkAggregateFactory::MakeSparkPercentileApproxAggregateFunction<lt, false>());
            resolver->add_aggregate_mapping_variadic<lt, TYPE_ARRAY, SparkPercentileApproxState,
                                                     AggregateFunctionPtr, SparkPercentileApproxNullPred<lt, true>>(
                    "spark_percentile_approx", false,
                    SparkAggregateFactory::MakeSparkPercentileApproxAggregateFunction<lt, true>());
        }
    }
};

struct SparkAvgDispatcher {
    template <LogicalType lt>
    void operator()(AggregateFuncResolver* resolver) {
        if constexpr (lt == TYPE_DECIMAL32 || lt == TYPE_DECIMAL64 || lt == TYPE_DECIMAL128) {
            // SparkAvgNullPred is not the default AggNonNullPred, so the nullable wrapper (and its
            // is_result_always_nullable behavior) is mandatory even when the input is non-nullable. The
            // variadic wrapper keeps the eval_mode argument, which the per-row update reads.
            resolver->add_aggregate_mapping_spark_variadic<lt, TYPE_DECIMAL128, SparkAvgAggregateState,
                                                           AggregateFunctionPtr, SparkAvgNullPred>(
                    "spark_avg", true, SparkAggregateFactory::MakeSparkAvgAggregateFunction<lt>());
        }
    }
};

struct SparkSumDispatcher {
    template <LogicalType lt>
    void operator()(AggregateFuncResolver* resolver) {
        if constexpr (lt == TYPE_DECIMAL32 || lt == TYPE_DECIMAL64 || lt == TYPE_DECIMAL128) {
            resolver->add_aggregate_mapping_spark_variadic<lt, TYPE_DECIMAL128, SparkSumAggregateState,
                                                           AggregateFunctionPtr, SparkSumNullPred>(
                    "spark_sum", true, SparkAggregateFactory::MakeSparkSumAggregateFunction<lt>());
        }
    }
};

// Spark sum(TINYINT/SMALLINT/INT/BIGINT) returns BIGINT and wraps in ansi=false.
struct SparkIntegerSumDispatcher {
    template <LogicalType lt>
    void operator()(AggregateFuncResolver* resolver) {
        if constexpr (lt == TYPE_TINYINT || lt == TYPE_SMALLINT || lt == TYPE_INT || lt == TYPE_BIGINT) {
            resolver->add_aggregate_mapping_spark_variadic<lt, TYPE_BIGINT, SparkIntegerSumState<lt>,
                                                           AggregateFunctionPtr, SparkIntegerSumNullPred>(
                    "spark_sum", true, SparkAggregateFactory::MakeSparkIntegerSumAggregateFunction<lt>());
        }
    }
};

// Batch 21 (audit-b21.md S4): spark_max/spark_min of FLOAT/DOUBLE, NaN is the greatest value (maxmin.h). Aggregate and
// window forms, like the native max/min.
struct SparkMaxMinDispatcher {
    template <LogicalType lt>
    void operator()(AggregateFuncResolver* resolver) {
        if constexpr (lt == TYPE_FLOAT || lt == TYPE_DOUBLE) {
            resolver->add_aggregate_mapping<lt, lt, SparkMaxAggregateData<lt>>(
                    "spark_max", true,
                    new MaxMinAggregateFunction<lt, SparkMaxAggregateData<lt>,
                                                SparkMaxElement<lt, SparkMaxAggregateData<lt>>>());
            resolver->add_aggregate_mapping<lt, lt, SparkMinAggregateData<lt>>(
                    "spark_min", true,
                    new MaxMinAggregateFunction<lt, SparkMinAggregateData<lt>,
                                                SparkMinElement<lt, SparkMinAggregateData<lt>>>());
        }
    }
};

void AggregateFuncResolver::register_spark() {
    for (auto type : {TYPE_FLOAT, TYPE_DOUBLE}) {
        type_dispatch_all(type, SparkMaxMinDispatcher(), this);
    }

    // Spark percentile_approx: an exact Greenwald-Khanna (QuantileSummaries) port. The result type is the
    // argument type, ARRAY<argument type> when the percentage is an array; LARGEINT and DECIMAL256 stay on
    // the native DOUBLE + t-digest path above (the FE keeps those calls on percentile_approx).
    for (auto type : {TYPE_TINYINT, TYPE_SMALLINT, TYPE_INT, TYPE_BIGINT, TYPE_FLOAT, TYPE_DOUBLE, TYPE_DECIMAL32,
                      TYPE_DECIMAL64, TYPE_DECIMAL128, TYPE_DATE, TYPE_DATETIME}) {
        type_dispatch_all(type, SparkPercentileApproxDispatcher(), this);
    }

    // Spark collect_list/collect_set: NULL values are dropped and an empty or all-NULL group returns an empty
    // array. They use the same V2 (struct of arrays) intermediate representation as array_agg2, so they support
    // scalar and complex argument types as well as the window form.
    // spark_collect_set accepts an optional second argument, the constant BOOLEAN dedup_nan (Spark 4.2: all NaN are
    // one element). General mappings are keyed by name only, so the registration is the same for one and two
    // arguments; the aggregate itself ignores the extra argument as a value (ArrayAggAggregateStateV2).
    add_general_mapping_notnull(
            "spark_collect_list", false,
            SparkAggregateFactory::MakeSparkCollectAggregateFunctionV2<ArrayAggAggregateStateV2, false>());
    add_general_window_mapping_notnull(
            "spark_collect_list",
            SparkAggregateFactory::MakeSparkCollectAggregateFunctionV2<ArrayAggWindowStateV2, false>());
    add_general_mapping_notnull(
            "spark_collect_set", false,
            SparkAggregateFactory::MakeSparkCollectAggregateFunctionV2<ArrayAggAggregateStateV2, true>());
    add_general_window_mapping_notnull(
            "spark_collect_set",
            SparkAggregateFactory::MakeSparkCollectAggregateFunctionV2<ArrayAggWindowStateV2, true>());

    // Spark avg/sum(DECIMAL): checked accumulators that return NULL exactly where Spark 3.5.2 (ansi=false)
    // returns NULL. avg divides once at DECIMAL(min(p + 4, 38), min(s + 4, 38)); sum returns
    // DECIMAL(min(p + 10, 38), s). Only DECIMAL32/64/128 are supported.
    for (auto type : {TYPE_DECIMAL32, TYPE_DECIMAL64, TYPE_DECIMAL128}) {
        type_dispatch_all(type, SparkAvgDispatcher(), this);
        type_dispatch_all(type, SparkSumDispatcher(), this);
    }
    // Spark sum(TINYINT/SMALLINT/INT/BIGINT) -> BIGINT (ansi=false wraps, ansi=true raises).
    for (auto type : {TYPE_TINYINT, TYPE_SMALLINT, TYPE_INT, TYPE_BIGINT}) {
        type_dispatch_all(type, SparkIntegerSumDispatcher(), this);
    }
}

} // namespace starrocks
