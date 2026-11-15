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

#include "exprs/agg/aggregate_factory.h"
#include "exprs/agg/any_value.h"
#include "exprs/agg/factory/aggregate_factory.hpp"
#include "exprs/agg/factory/aggregate_resolver.hpp"
#include "exprs/agg/group_concat.h"
#include "exprs/agg/percentile_cont.h"
#include "types/logical_type.h"
#include "util/percentile_value.h"

namespace starrocks {

struct PercentileDiscDispatcher {
    template <LogicalType pt>
    void operator()(AggregateFuncResolver* resolver) {
        if constexpr (lt_is_datetime<pt> || lt_is_date<pt> || lt_is_arithmetic<pt> || lt_is_string<pt> ||
                      lt_is_decimal_of_any_version<pt>) {
            resolver->add_aggregate_mapping_variadic<pt, pt, PercentileState<pt>>(
                    "percentile_disc", false, AggregateFactory::MakePercentileDiscAggregateFunction<pt>());
        }
    }
};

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
                    AggregateFactory::MakeSparkPercentileApproxAggregateFunction<lt, false>());
            resolver->add_aggregate_mapping_variadic<lt, TYPE_ARRAY, SparkPercentileApproxState,
                                                     AggregateFunctionPtr, SparkPercentileApproxNullPred<lt, true>>(
                    "spark_percentile_approx", false,
                    AggregateFactory::MakeSparkPercentileApproxAggregateFunction<lt, true>());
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
                    "spark_avg", true, AggregateFactory::MakeSparkAvgAggregateFunction<lt>());
        }
    }
};

struct SparkSumDispatcher {
    template <LogicalType lt>
    void operator()(AggregateFuncResolver* resolver) {
        if constexpr (lt == TYPE_DECIMAL32 || lt == TYPE_DECIMAL64 || lt == TYPE_DECIMAL128) {
            resolver->add_aggregate_mapping_spark_variadic<lt, TYPE_DECIMAL128, SparkSumAggregateState,
                                                           AggregateFunctionPtr, SparkSumNullPred>(
                    "spark_sum", true, AggregateFactory::MakeSparkSumAggregateFunction<lt>());
        }
    }
};

// Spark sum(TINYINT/SMALLINT/INT/BIGINT) returns BIGINT and wraps in ansi=false.
struct SparkIntegerSumDispatcher {
    template <LogicalType lt>
    void operator()(AggregateFuncResolver* resolver) {
        if constexpr (lt == TYPE_TINYINT || lt == TYPE_SMALLINT || lt == TYPE_INT || lt == TYPE_BIGINT) {
            resolver->add_aggregate_mapping_spark_variadic<lt, TYPE_BIGINT, SparkIntegerSumAggregateState,
                                                           AggregateFunctionPtr, SparkIntegerSumNullPred>(
                    "spark_sum", true, AggregateFactory::MakeSparkIntegerSumAggregateFunction<lt>());
        }
    }
};

struct LowCardPercentileDispatcher {
    template <LogicalType pt>
    void operator()(AggregateFuncResolver* resolver) {
        if constexpr (lt_is_datetime<pt> || lt_is_date<pt> || lt_is_arithmetic<pt> ||
                      lt_is_decimal_of_any_version<pt>) {
            resolver->add_aggregate_mapping_variadic<pt, pt, LowCardPercentileState<pt>>(
                    "percentile_disc_lc", false, AggregateFactory::MakeLowCardPercentileCntAggregateFunction<pt>());
            resolver->add_aggregate_mapping<pt, TYPE_VARCHAR, LowCardPercentileState<pt>>(
                    "percentile_build_lc", false, AggregateFactory::MakeLowCardPercentileBinAggregateFunction<pt>());
        }
    }
};

void AggregateFuncResolver::register_others() {
    add_aggregate_mapping_variadic<TYPE_BIGINT, TYPE_DOUBLE, PercentileApproxState>(
            "percentile_approx", false, AggregateFactory::MakePercentileApproxAggregateFunction());
    add_aggregate_mapping_variadic<TYPE_DOUBLE, TYPE_DOUBLE, PercentileApproxState>(
            "percentile_approx", false, AggregateFactory::MakePercentileApproxAggregateFunction());

    // Spark percentile_approx: an exact Greenwald-Khanna (QuantileSummaries) port. The result type is the
    // argument type, ARRAY<argument type> when the percentage is an array; LARGEINT and DECIMAL256 stay on
    // the native DOUBLE + t-digest path above (the FE keeps those calls on percentile_approx).
    for (auto type : {TYPE_TINYINT, TYPE_SMALLINT, TYPE_INT, TYPE_BIGINT, TYPE_FLOAT, TYPE_DOUBLE, TYPE_DECIMAL32,
                      TYPE_DECIMAL64, TYPE_DECIMAL128, TYPE_DATE, TYPE_DATETIME}) {
        type_dispatch_all(type, SparkPercentileApproxDispatcher(), this);
    }

    // percentile_approx(expr, ARRAY<DOUBLE>) -> ARRAY<DOUBLE>
    add_aggregate_mapping_variadic<TYPE_BIGINT, TYPE_ARRAY, PercentileApproxState>(
            "percentile_approx", false, AggregateFactory::MakePercentileApproxArrayAggregateFunction());
    add_aggregate_mapping_variadic<TYPE_DOUBLE, TYPE_ARRAY, PercentileApproxState>(
            "percentile_approx", false, AggregateFactory::MakePercentileApproxArrayAggregateFunction());

    add_aggregate_mapping_variadic<TYPE_BIGINT, TYPE_DOUBLE, PercentileApproxState>(
            "percentile_approx_weighted", false, AggregateFactory::MakePercentileApproxWeightedAggregateFunction());
    add_aggregate_mapping_variadic<TYPE_DOUBLE, TYPE_DOUBLE, PercentileApproxState>(
            "percentile_approx_weighted", false, AggregateFactory::MakePercentileApproxWeightedAggregateFunction());

    // percentile_approx_weighted(expr, weight, ARRAY<DOUBLE>) -> ARRAY<DOUBLE>
    add_aggregate_mapping_variadic<TYPE_BIGINT, TYPE_ARRAY, PercentileApproxState>(
            "percentile_approx_weighted", false,
            AggregateFactory::MakePercentileApproxWeightedArrayAggregateFunction());
    add_aggregate_mapping_variadic<TYPE_DOUBLE, TYPE_ARRAY, PercentileApproxState>(
            "percentile_approx_weighted", false,
            AggregateFactory::MakePercentileApproxWeightedArrayAggregateFunction());

    add_aggregate_mapping<TYPE_PERCENTILE, TYPE_PERCENTILE, PercentileValue>(
            "percentile_union", false, AggregateFactory::MakePercentileUnionAggregateFunction());

    add_aggregate_mapping_variadic<TYPE_DOUBLE, TYPE_DOUBLE, PercentileState<TYPE_DOUBLE>>(
            "percentile_cont", false, AggregateFactory::MakePercentileContAggregateFunction<TYPE_DOUBLE>());
    add_aggregate_mapping_variadic<TYPE_DATETIME, TYPE_DATETIME, PercentileState<TYPE_DATETIME>>(
            "percentile_cont", false, AggregateFactory::MakePercentileContAggregateFunction<TYPE_DATETIME>());
    add_aggregate_mapping_variadic<TYPE_DATE, TYPE_DATE, PercentileState<TYPE_DATE>>(
            "percentile_cont", false, AggregateFactory::MakePercentileContAggregateFunction<TYPE_DATE>());

    for (auto type : sortable_types()) {
        type_dispatch_all(type, PercentileDiscDispatcher(), this);
    }

    for (auto type : sortable_types()) {
        type_dispatch_all(type, LowCardPercentileDispatcher(), this);
    }

    add_aggregate_mapping_variadic<TYPE_CHAR, TYPE_VARCHAR, GroupConcatAggregateState>(
            "group_concat", false, AggregateFactory::MakeGroupConcatAggregateFunction<TYPE_CHAR>());
    add_aggregate_mapping_variadic<TYPE_VARCHAR, TYPE_VARCHAR, GroupConcatAggregateState>(
            "group_concat", false, AggregateFactory::MakeGroupConcatAggregateFunction<TYPE_VARCHAR>());

    add_array_mapping<TYPE_ARRAY, TYPE_ARRAY>("retention");

    // sum, avg, distinct_sum use decimal128 as intermediate or result type to avoid overflow
    add_decimal_mapping<TYPE_DECIMAL32, TYPE_DECIMAL128>("decimal_multi_distinct_sum");
    add_decimal_mapping<TYPE_DECIMAL64, TYPE_DECIMAL128>("decimal_multi_distinct_sum");
    add_decimal_mapping<TYPE_DECIMAL128, TYPE_DECIMAL128>("decimal_multi_distinct_sum");
    add_decimal_mapping<TYPE_DECIMAL256, TYPE_DECIMAL256>("decimal_multi_distinct_sum");

    // This first type is the 4th type input of windowfunnel.
    // And the 1st type is BigInt, 2nd is datetime, 3rd is mode(default 0).
    add_array_mapping<TYPE_INT, TYPE_INT>("window_funnel");
    add_array_mapping<TYPE_BIGINT, TYPE_INT>("window_funnel");
    add_array_mapping<TYPE_DATETIME, TYPE_INT>("window_funnel");
    add_array_mapping<TYPE_DATE, TYPE_INT>("window_funnel");

    add_general_mapping<AnyValueSemiState>("any_value", false, AggregateFactory::MakeAnyValueSemiAggregateFunction());
    add_general_mapping_notnull("array_agg2", false,
                                AggregateFactory::MakeArrayAggAggregateFunctionV2<ArrayAggAggregateStateV2>());
    add_general_window_mapping_notnull("array_agg2",
                                       AggregateFactory::MakeArrayAggAggregateFunctionV2<ArrayAggWindowStateV2>());

    // Spark collect_list/collect_set: NULL values are dropped and an empty or all-NULL group returns an empty
    // array. They use the same V2 (struct of arrays) intermediate representation as array_agg2, so they support
    // scalar and complex argument types as well as the window form.
    // spark_collect_set accepts an optional second argument, the constant BOOLEAN dedup_nan (Spark 4.2: all NaN are
    // one element). General mappings are keyed by name only, so the registration is the same for one and two
    // arguments; the aggregate itself ignores the extra argument as a value (ArrayAggAggregateStateV2).
    add_general_mapping_notnull(
            "spark_collect_list", false,
            AggregateFactory::MakeSparkCollectAggregateFunctionV2<ArrayAggAggregateStateV2, false>());
    add_general_window_mapping_notnull(
            "spark_collect_list",
            AggregateFactory::MakeSparkCollectAggregateFunctionV2<ArrayAggWindowStateV2, false>());
    add_general_mapping_notnull(
            "spark_collect_set", false,
            AggregateFactory::MakeSparkCollectAggregateFunctionV2<ArrayAggAggregateStateV2, true>());
    add_general_window_mapping_notnull(
            "spark_collect_set",
            AggregateFactory::MakeSparkCollectAggregateFunctionV2<ArrayAggWindowStateV2, true>());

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
    add_general_mapping_notnull("group_concat2", false, AggregateFactory::MakeGroupConcatAggregateFunctionV2());

    add_general_mapping_notnull("dict_merge", false, AggregateFactory::MakeDictMergeAggregateFunction());
}

} // namespace starrocks
