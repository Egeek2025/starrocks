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

#include <algorithm>
#include <cstdint>
#include <cstring>
#include <string>

#include "column/type_traits.h"
#include "exprs/agg/aggregate.h"
#include "exprs/arithmetic_operation.h"
#include "exprs/function_context.h"
#include "exprs/spark_errors.h"
#include "gutil/casts.h"
#include "runtime/decimalv3.h"
#include "types/logical_type.h"

namespace starrocks {

// 10^n as int128_t, n in [0, 38].
inline int128_t spark_decimal_pow10(int n) {
    int128_t value = 1;
    for (int i = 0; i < n; ++i) {
        value *= 10;
    }
    return value;
}

// |value| >= limit. Used to test whether a decimal unscaled value has more than the allowed number of
// digits: Spark's Decimal holds `precision` digits, so the values from -10^precision + 1 to 10^precision - 1
// fit and 10^precision itself does not.
inline bool spark_decimal_abs_ge(int128_t value, int128_t limit) {
    return value >= limit || value <= -limit;
}

// Accumulator of the Spark DECIMAL avg.
//
// Spark keeps the sum in DECIMAL(min(p + 10, 38), s) and updates it with DecimalAddNoOverflowCheck; the
// aggregation buffer is written back as that decimal type after every row, so a sum that no longer fits the
// declared precision turns into NULL and stays NULL (`changePrecision` never succeeds afterwards). The same
// applies to the int128 representation used here: the unscaled sum must stay below 10^min(p + 10, 38) *and*
// inside the int128 range, and the overflow flag is sticky.
//
// The sum_limit/arg/result fields are the per-argument metadata the null predicate needs. They are filled from
// the FunctionContext on the first update/merge/reset, because group-by states are placement-new constructed
// and are not reset.
struct SparkAvgAggregateState {
    int128_t sum{};
    int128_t sum_limit{}; // 10^min(arg_precision + 10, 38); 0 until the metadata is initialized
    int64_t count = 0;
    bool overflowed = false;
    int8_t arg_precision = 0;
    int8_t arg_scale = 0;
    // -1 until the first update/merge, then SparkEvalMode. Carried through the two-phase boundary.
    int8_t mode = -1;
};

inline void spark_avg_init_metadata(const FunctionContext* ctx, SparkAvgAggregateState& state) {
    if (state.sum_limit != 0) {
        return;
    }
    const auto* arg = ctx->get_arg_type(0);
    const int precision = arg->precision;
    const int scale = arg->scale;
    state.arg_precision = static_cast<int8_t>(precision);
    state.arg_scale = static_cast<int8_t>(scale);
    state.sum_limit = spark_decimal_pow10(std::min(precision + 10, 38));
}

// Accumulate one row, setting the sticky overflow flag if the result leaves DECIMAL(min(p + 10, 38), s) or the
// int128 range. Arithmetic is never performed on an overflowed state: its sum is not meaningful any more.
template <bool is_inc>
inline void spark_avg_accumulate(int128_t delta, SparkAvgAggregateState& state) {
    if (state.overflowed) {
        return;
    }
    int128_t next = 0;
    const bool overflow = is_inc ? __builtin_add_overflow(state.sum, delta, &next)
                                 : __builtin_sub_overflow(state.sum, delta, &next);
    if (overflow || spark_decimal_abs_ge(next, state.sum_limit)) {
        state.overflowed = true;
        state.sum = 0;
        return;
    }
    state.sum = next;
}

// Divide `sum` (an integer scaled by `from_scale`) by `count`, rounding HALF_UP into `to_scale`.
// The value is divided exactly once, so no rounding happens before the final scale is applied.
// `to_scale` must not be smaller than `from_scale`; DECIMAL avg result scales always satisfy this.
// Used by the fused multi-distinct function (distinct.h) for the "avg" struct field.
template <typename T>
inline T spark_avg_divide(const T& sum, int64_t count, int from_scale, int to_scale) {
    DCHECK_GE(to_scale, from_scale);
    T scaled_sum = 0;
    DecimalV3Cast::to_decimal<T, T, T, true, false>(sum, get_scale_factor<T>(to_scale - from_scale), &scaled_sum);
    T quotient = 0;
    DecimalV3Arithmetics<T, false>::div_round(scaled_sum, static_cast<T>(count), &quotient);
    return quotient;
}

// Spark divides once at the result scale: the quotient is rounded HALF_UP (away from zero) and is NULL when it
// does not fit DECIMAL(min(p + 4, 38), min(s + 4, 38)).
inline bool spark_avg_divide_checked(const SparkAvgAggregateState& state, int64_t count, int arg_scale,
                                     int arg_precision, int128_t* result) {
    DCHECK_GT(count, 0);
    const int result_scale = std::min(arg_scale + 4, 38);
    const int result_precision = std::max(std::min(arg_precision + 4, 38), result_scale);
    const int scale_diff = result_scale - arg_scale;
    DCHECK_GE(scale_diff, 0);

    // Divide before scaling: sum * 10^scale_diff can leave the int128 range even when the average fits the
    // result type (e.g. a DECIMAL(38, 0) sum of 9e37 with a count of 10000 has an average of 9e33).
    const int128_t factor = spark_decimal_pow10(scale_diff);
    int128_t scaled_quotient = 0;
    if (__builtin_mul_overflow(state.sum / count, factor, &scaled_quotient)) {
        return false;
    }
    const bool negative = state.sum < 0;
    const int128_t remainder = state.sum % count;
    const int128_t abs_remainder = negative ? -remainder : remainder;
    // |remainder| < count <= int64 max and factor <= 10^4, so the product always fits int128.
    const int128_t scaled_remainder = abs_remainder * factor;
    int128_t fraction = scaled_remainder / count;
    // HALF_UP, away from zero, at the result scale.
    if ((scaled_remainder % count) * 2 >= count) {
        ++fraction;
    }
    int128_t value = 0;
    const bool overflow = negative ? __builtin_sub_overflow(scaled_quotient, fraction, &value)
                                   : __builtin_add_overflow(scaled_quotient, fraction, &value);
    if (overflow || spark_decimal_abs_ge(value, spark_decimal_pow10(result_precision))) {
        return false;
    }
    *result = value;
    return true;
}

// True when the group must be NULL: the accumulated sum overflowed (sticky), or the rounded quotient does not
// fit the result decimal type. An empty group is NULL as well (Spark's avg returns NULL when count == 0).
struct SparkAvgNullPred {
    bool operator()(const SparkAvgAggregateState& state) const {
        if (state.count <= 0) {
            return true;
        }
        bool failed = state.overflowed;
        if (!failed && state.sum_limit != 0 && spark_decimal_abs_ge(state.sum, state.sum_limit)) {
            failed = true;
        }
        if (!failed) {
            int128_t result = 0;
            failed = !spark_avg_divide_checked(state, state.count, state.arg_scale, state.arg_precision, &result);
        }
        // ANSI raises the error in the nested finalize, so the wrapper must not turn the row into NULL here.
        return failed && state.mode != static_cast<int8_t>(SparkEvalMode::ANSI);
    }
};

// Spark's avg(DECIMAL(p, s)) returns DECIMAL(min(p + 4, 38), min(s + 4, 38)). It divides once at the final
// result scale instead of at the scale derived from the argument scale.
template <LogicalType LT, typename T = RunTimeCppType<LT>>
class SparkAvgAggregateFunction final
        : public AggregateFunctionBatchHelper<SparkAvgAggregateState, SparkAvgAggregateFunction<LT, T>> {
public:
    using InputColumnType = RunTimeColumnType<LT>;
    static constexpr auto ResultLT = TYPE_DECIMAL128;
    using ResultType = RunTimeCppType<ResultLT>;
    using ResultColumnType = RunTimeColumnType<ResultLT>;

    static_assert(lt_is_decimal<LT>, "spark_avg only supports DECIMAL32/DECIMAL64/DECIMAL128 input");

    void reset(FunctionContext* ctx, const Columns& args, AggDataPtr state) const override {
        auto& agg_state = this->data(state);
        agg_state = SparkAvgAggregateState{};
        spark_avg_init_metadata(ctx, agg_state);
    }

    template <bool is_inc>
    void do_update(FunctionContext* ctx, const Column** columns, AggDataPtr __restrict state,
                   size_t row_num) const {
        DCHECK(!columns[0]->is_nullable());
        auto& agg_state = this->data(state);
        spark_avg_init_metadata(ctx, agg_state);
        if (agg_state.mode < 0) {
            const bool has_mode_column = ctx->get_num_args() > 1 && columns[1] != nullptr;
            agg_state.mode = has_mode_column ? spark_agg_eval_mode(columns[1], row_num)
                                             : static_cast<int8_t>(SparkEvalMode::LEGACY);
        }
        if constexpr (is_inc) {
            agg_state.count++;
        } else {
            agg_state.count--;
        }
        const auto* column = down_cast<const InputColumnType*>(columns[0]);
        spark_avg_accumulate<is_inc>(static_cast<int128_t>(column->immutable_data()[row_num]), agg_state);
    }

    void update(FunctionContext* ctx, const Column** columns, AggDataPtr __restrict state,
                size_t row_num) const override {
        do_update<true>(ctx, columns, state, row_num);
    }

    AggStateTableKind agg_state_table_kind(bool is_append_only) const override {
        return AggStateTableKind::INTERMEDIATE;
    }

    void retract(FunctionContext* ctx, const Column** columns, AggDataPtr __restrict state,
                 size_t row_num) const override {
        do_update<false>(ctx, columns, state, row_num);
    }

    void update_batch_single_state_with_frame(FunctionContext* ctx, AggDataPtr __restrict state, const Column** columns,
                                              int64_t peer_group_start, int64_t peer_group_end, int64_t frame_start,
                                              int64_t frame_end) const override {
        for (size_t i = frame_start; i < frame_end; ++i) {
            update(ctx, columns, state, i);
        }
    }

    void update_state_removable_cumulatively(FunctionContext* ctx, AggDataPtr __restrict state, const Column** columns,
                                             int64_t current_row_position, int64_t partition_start,
                                             int64_t partition_end, int64_t rows_start_offset, int64_t rows_end_offset,
                                             bool ignore_subtraction, bool ignore_addition,
                                             [[maybe_unused]] bool has_null) const override {
        const int64_t previous_frame_first_position = current_row_position - 1 + rows_start_offset;
        const int64_t current_frame_last_position = current_row_position + rows_end_offset;
        if (!ignore_subtraction && previous_frame_first_position >= partition_start &&
            previous_frame_first_position < partition_end) {
            do_update<false>(ctx, columns, state, previous_frame_first_position);
        }
        if (!ignore_addition && current_frame_last_position >= partition_start &&
            current_frame_last_position < partition_end) {
            do_update<true>(ctx, columns, state, current_frame_last_position);
        }
    }

    void merge(FunctionContext* ctx, const Column* column, AggDataPtr __restrict state, size_t row_num) const override {
        DCHECK(column->is_binary());
        auto& agg_state = this->data(state);
        spark_avg_init_metadata(ctx, agg_state);
        Slice slice = column->get(row_num).get_slice();
        DCHECK_GE(slice.size, kStateSize);
        int128_t other_sum = 0;
        int64_t other_count = 0;
        uint8_t other_overflowed = 0;
        int8_t other_mode = -1;
        memcpy(&other_sum, slice.data, sizeof(int128_t));
        memcpy(&other_count, slice.data + sizeof(int128_t), sizeof(int64_t));
        memcpy(&other_overflowed, slice.data + sizeof(int128_t) + sizeof(int64_t), sizeof(uint8_t));
        memcpy(&other_mode, slice.data + sizeof(int128_t) + sizeof(int64_t) + sizeof(uint8_t), sizeof(int8_t));
        // A partial state that never saw a row carries no mode (-1): it must not pin this state to LEGACY,
        // or an ANSI overflow of the other partial states would silently become NULL.
        if (agg_state.mode < 0 && other_mode >= 0) {
            agg_state.mode = other_mode;
        }

        if (other_overflowed != 0) {
            agg_state.overflowed = true;
            agg_state.sum = 0;
        } else if (!agg_state.overflowed) {
            int128_t next = 0;
            if (__builtin_add_overflow(agg_state.sum, other_sum, &next) ||
                spark_decimal_abs_ge(next, agg_state.sum_limit)) {
                agg_state.overflowed = true;
                agg_state.sum = 0;
            } else {
                agg_state.sum = next;
            }
        }
        agg_state.count += other_count;
    }

    void serialize_to_column(FunctionContext* ctx, ConstAggDataPtr __restrict state, Column* to) const override {
        DCHECK(to->is_binary());
        auto* column = down_cast<BinaryColumn*>(to);
        Bytes& bytes = column->get_bytes();

        size_t old_size = bytes.size();
        size_t new_size = old_size + kStateSize;
        bytes.resize(new_size);

        uint8_t overflowed = this->data(state).overflowed ? 1 : 0;
        // Serialized as is: -1 marks a state that never saw a row, so the merge side can tell "unknown" from
        // LEGACY.
        const int8_t mode = this->data(state).mode;
        memcpy(bytes.data() + old_size, &this->data(state).sum, sizeof(int128_t));
        memcpy(bytes.data() + old_size + sizeof(int128_t), &this->data(state).count, sizeof(int64_t));
        memcpy(bytes.data() + old_size + sizeof(int128_t) + sizeof(int64_t), &overflowed, sizeof(uint8_t));
        memcpy(bytes.data() + old_size + sizeof(int128_t) + sizeof(int64_t) + sizeof(uint8_t), &mode, sizeof(int8_t));

        column->get_offset().emplace_back(new_size);
    }

    void convert_to_serialize_format(FunctionContext* ctx, const Columns& src, size_t chunk_size,
                                     MutableColumnPtr& dst) const override {
        DCHECK(dst->is_binary());
        auto* dst_column = down_cast<BinaryColumn*>(dst.get());
        Bytes& bytes = dst_column->get_bytes();
        size_t old_size = bytes.size();

        bytes.resize(old_size + kStateSize * chunk_size);
        dst_column->get_offset().resize(chunk_size + 1);

        const auto* src_column = down_cast<const InputColumnType*>(src[0].get());
        const int64_t count = 1;
        const uint8_t overflowed = 0;
        for (size_t i = 0; i < chunk_size; ++i) {
            const int8_t mode = src.size() > 1 ? spark_agg_eval_mode(src[1].get(), i)
                                               : static_cast<int8_t>(SparkEvalMode::LEGACY);
            const int128_t value = static_cast<int128_t>(src_column->immutable_data()[i]);
            memcpy(bytes.data() + old_size, &value, sizeof(int128_t));
            memcpy(bytes.data() + old_size + sizeof(int128_t), &count, sizeof(int64_t));
            memcpy(bytes.data() + old_size + sizeof(int128_t) + sizeof(int64_t), &overflowed, sizeof(uint8_t));
            memcpy(bytes.data() + old_size + sizeof(int128_t) + sizeof(int64_t) + sizeof(uint8_t), &mode,
                   sizeof(int8_t));
            old_size += kStateSize;
            dst_column->get_offset()[i + 1] = old_size;
        }
    }

    // Returns false when the result does not fit the Spark result decimal type; the caller then emits NULL.
    bool divide(FunctionContext* ctx, ConstAggDataPtr __restrict state, ResultType* result) const {
        const auto& agg_state = this->data(state);
        if (agg_state.count <= 0 || agg_state.overflowed) {
            return false;
        }
        if (agg_state.sum_limit != 0 && spark_decimal_abs_ge(agg_state.sum, agg_state.sum_limit)) {
            return false;
        }
        const auto* arg = ctx->get_arg_type(0);
        return spark_avg_divide_checked(agg_state, agg_state.count, arg->scale, arg->precision, result);
    }

    void finalize_to_column(FunctionContext* ctx, ConstAggDataPtr __restrict state, Column* to) const override {
        DCHECK(!to->is_nullable());
        auto* column = down_cast<ResultColumnType*>(to);
        ResultType result = 0;
        if (!divide(ctx, state, &result)) {
            if (this->data(state).count > 0 && this->data(state).mode == static_cast<int8_t>(SparkEvalMode::ANSI)) {
                const auto& return_type = ctx->get_return_type();
                const std::string message = "[NUMERIC_VALUE_OUT_OF_RANGE] avg cannot be represented as Decimal(" +
                                            std::to_string(return_type.precision) + ", " +
                                            std::to_string(return_type.scale) + ")";
                ctx->set_error(message.c_str(), /*is_udf=*/false);
            }
            column->append_default();
            return;
        }
        column->append(result);
    }

    void get_values(FunctionContext* ctx, ConstAggDataPtr __restrict state, Column* dst, size_t start,
                    size_t end) const override {
        DCHECK_GT(end, start);
        auto* column = down_cast<ResultColumnType*>(dst);
        ResultType result = 0;
        if (!divide(ctx, state, &result)) {
            result = 0;
            // The window path has no finalize: an ANSI overflow of the frame has to be raised here, exactly
            // as finalize_to_column does (SparkAvgNullPred keeps the row non-NULL in ANSI for that purpose).
            if (this->data(state).count > 0 && this->data(state).mode == static_cast<int8_t>(SparkEvalMode::ANSI)) {
                const auto& return_type = ctx->get_return_type();
                const std::string message = "[NUMERIC_VALUE_OUT_OF_RANGE] avg cannot be represented as Decimal(" +
                                            std::to_string(return_type.precision) + ", " +
                                            std::to_string(return_type.scale) + ")";
                ctx->set_error(message.c_str(), /*is_udf=*/false);
            }
        }
        for (size_t i = start; i < end; ++i) {
            column->get_data()[i] = result;
        }
    }

    std::string get_name() const override { return "spark_avg"; }

private:
    // int128 sum + int64 count + uint8 overflow flag. The flag has to be carried through the two-phase
    // boundary: a partial stage that overflowed one of its sums would otherwise contribute a meaningless sum.
    static constexpr size_t kStateSize = sizeof(int128_t) + sizeof(int64_t) + sizeof(uint8_t) + sizeof(int8_t);
};

} // namespace starrocks
