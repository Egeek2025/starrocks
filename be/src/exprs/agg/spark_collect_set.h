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

// Spark collect_set over FLOAT/DOUBLE (phase 2 batch 5a, B3c): the dedup mode and the two column helpers that
// ArrayAggAggregateFunctionV2 calls for spark_collect_set. Moved out of agg/array_agg.h; the scalar kernels stay
// in exprs/spark_dialect_kernels.h, which keeps no StarRocks dependency (drafts-p1/be/harness compiles it alone).

#include <cstddef>
#include <cstdint>

#include "column/column.h"
#include "column/column_helper.h"
#include "column/vectorized_fwd.h"
#include "exprs/function_context.h"
#include "exprs/spark_dialect_kernels.h"
#include "gutil/casts.h"
#include "runtime/runtime_state.h"
#include "types/logical_type.h"
#include "util/phmap/phmap.h"

namespace starrocks::spark_kernels {

// spark_collect_set(x[, dedup_nan]) with x FLOAT or DOUBLE. dedup_nan is a constant BOOLEAN parameter that
// the FE passes as the second argument: false (Spark 3.5, also when the argument is absent) keeps every NaN,
// true (Spark 4.2) keeps one. -0.0 and 0.0 are one element in both. See spark_kernels::mark_floating_duplicates.
struct FloatingSetMode {
    bool applies = false;
    bool dedup_nan = false;
};

template <bool IsSet>
FloatingSetMode floating_set_mode(FunctionContext* ctx) {
    FloatingSetMode mode;
    if constexpr (IsSet) {
        const LogicalType type = ctx->get_arg_type(0)->type;
        if (type != TYPE_DOUBLE && type != TYPE_FLOAT) {
            return mode;
        }
        mode.applies = true;
        if (ctx->get_num_args() > 1) {
            ColumnPtr flag = ctx->get_constant_column(1);
            if (flag != nullptr && !flag->only_null()) {
                mode.dedup_nan = ColumnHelper::get_const_value<TYPE_BOOLEAN>(flag);
            }
        }
    }
    return mode;
}

// The set of the dedup of spark_collect_set over FLOAT/DOUBLE.
using FloatingBitsSet = phmap::flat_hash_set<uint64_t, FloatingBitsHash>;

// Marks the duplicates of `values`; returns false, with the error set on `ctx`, when the query is cancelled before
// they are all marked.
inline bool mark_floating_set_duplicates(FunctionContext* ctx, const Column& values, size_t count, bool dedup_nan,
                                         Buffer<uint8_t>* duplicated) {
    duplicated->resize(count);
    const Column* data = ColumnHelper::get_data_column(&values);
    const std::atomic<bool>* cancelled = ctx->state() != nullptr ? &ctx->state()->cancelled_ref() : nullptr;
    bool done;
    if (ctx->get_arg_type(0)->type == TYPE_DOUBLE) {
        done = spark_kernels::mark_floating_duplicates<double, FloatingBitsSet>(
                down_cast<const DoubleColumn*>(data)->immutable_data().data(), count, dedup_nan, duplicated->data(),
                cancelled);
    } else {
        done = spark_kernels::mark_floating_duplicates<float, FloatingBitsSet>(
                down_cast<const FloatColumn*>(data)->immutable_data().data(), count, dedup_nan, duplicated->data(),
                cancelled);
    }
    if (!done) {
        ctx->set_error("spark_collect_set detects cancelled.", false);
    }
    return done;
}

inline void normalize_floating_elements(FunctionContext* ctx, Column* elements, size_t from) {
    Column* data = ColumnHelper::get_data_column(elements);
    if (ctx->get_arg_type(0)->type == TYPE_DOUBLE) {
        auto& values = down_cast<DoubleColumn*>(data)->get_data();
        for (size_t i = from; i < values.size(); ++i) {
            values[i] = spark_kernels::normalize_floating(values[i]);
        }
    } else {
        auto& values = down_cast<FloatColumn*>(data)->get_data();
        for (size_t i = from; i < values.size(); ++i) {
            values[i] = spark_kernels::normalize_floating(values[i]);
        }
    }
}

} // namespace starrocks::spark_kernels
