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
#include "exprs/agg/spark_avg.h"
#include "exprs/function_context.h"
#include "gutil/casts.h"
#include "runtime/decimalv3.h"
#include "types/logical_type.h"

namespace starrocks {

// Spark's sum(DECIMAL(p, s)) returns DECIMAL(min(p + 10, 38), s). The accumulator is that same decimal type and
// every add is checked: Spark stores the aggregation buffer as DECIMAL(p + 10, s) after each row, so a sum that
// no longer fits turns into NULL and stays NULL. The overflow flag is sticky and is carried through the
// two-phase (partial/combine) boundary.
//
// The state is serialized as int128 sum + int64 count + uint8 overflow flag, so the intermediate type is
// VARBINARY rather than the result decimal. The count is needed across the two-phase boundary: the partial stage
// of an empty input serializes a zero state, and without a count the combine stage would return 0 instead of
// NULL (Spark's sum over an empty group is NULL).
struct SparkSumAggregateState {
    int128_t sum{};
    // 10^min(arg_precision + 10, 38); 0 until the metadata is initialized from the FunctionContext.
    int128_t sum_limit{};
    int64_t count = 0;
    bool overflowed = false;
};

inline void spark_sum_init_metadata(const FunctionContext* ctx, SparkSumAggregateState& state) {
    if (state.sum_limit != 0) {
        return;
    }
    const int precision = ctx->get_arg_type(0)->precision;
    state.sum_limit = spark_decimal_pow10(std::min(precision + 10, 38));
}

template <bool is_inc>
inline void spark_sum_accumulate(int128_t delta, SparkSumAggregateState& state) {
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

// True when the group must be NULL: there was no non-NULL input row (empty group, also after a two-phase merge
// of an empty partial state), or the accumulated sum overflowed DECIMAL(min(p + 10, 38), s) (sticky).
struct SparkSumNullPred {
    bool operator()(const SparkSumAggregateState& state) const {
        if (state.count <= 0) {
            return true;
        }
        if (state.overflowed) {
            return true;
        }
        if (state.sum_limit == 0) {
            return false;
        }
        return spark_decimal_abs_ge(state.sum, state.sum_limit);
    }
};

template <LogicalType LT, typename T = RunTimeCppType<LT>>
class SparkSumAggregateFunction final
        : public AggregateFunctionBatchHelper<SparkSumAggregateState, SparkSumAggregateFunction<LT, T>> {
public:
    using InputColumnType = RunTimeColumnType<LT>;
    static constexpr auto ResultLT = TYPE_DECIMAL128;
    using ResultType = RunTimeCppType<ResultLT>;
    using ResultColumnType = RunTimeColumnType<ResultLT>;

    static_assert(lt_is_decimal<LT>, "spark_sum only supports DECIMAL32/DECIMAL64/DECIMAL128 input");

    void reset(FunctionContext* ctx, const Columns& args, AggDataPtr state) const override {
        auto& agg_state = this->data(state);
        agg_state = SparkSumAggregateState{};
        spark_sum_init_metadata(ctx, agg_state);
    }

    template <bool is_inc>
    void do_update(FunctionContext* ctx, const Column** columns, AggDataPtr __restrict state,
                   size_t row_num) const {
        DCHECK(!columns[0]->is_nullable());
        auto& agg_state = this->data(state);
        spark_sum_init_metadata(ctx, agg_state);
        if constexpr (is_inc) {
            agg_state.count++;
        } else {
            agg_state.count--;
        }
        const auto* column = down_cast<const InputColumnType*>(columns[0]);
        spark_sum_accumulate<is_inc>(static_cast<int128_t>(column->immutable_data()[row_num]), agg_state);
    }

    void update(FunctionContext* ctx, const Column** columns, AggDataPtr __restrict state,
                size_t row_num) const override {
        do_update<true>(ctx, columns, state, row_num);
    }

    void retract(FunctionContext* ctx, const Column** columns, AggDataPtr __restrict state,
                 size_t row_num) const override {
        do_update<false>(ctx, columns, state, row_num);
    }

    AggStateTableKind agg_state_table_kind(bool is_append_only) const override {
        return AggStateTableKind::INTERMEDIATE;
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
        spark_sum_init_metadata(ctx, agg_state);
        Slice slice = column->get(row_num).get_slice();
        DCHECK_GE(slice.size, kStateSize);
        int128_t other_sum = 0;
        int64_t other_count = 0;
        uint8_t other_overflowed = 0;
        memcpy(&other_sum, slice.data, sizeof(int128_t));
        memcpy(&other_count, slice.data + sizeof(int128_t), sizeof(int64_t));
        memcpy(&other_overflowed, slice.data + sizeof(int128_t) + sizeof(int64_t), sizeof(uint8_t));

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
        memcpy(bytes.data() + old_size, &this->data(state).sum, sizeof(int128_t));
        memcpy(bytes.data() + old_size + sizeof(int128_t), &this->data(state).count, sizeof(int64_t));
        memcpy(bytes.data() + old_size + sizeof(int128_t) + sizeof(int64_t), &overflowed, sizeof(uint8_t));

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
            const int128_t value = static_cast<int128_t>(src_column->immutable_data()[i]);
            memcpy(bytes.data() + old_size, &value, sizeof(int128_t));
            memcpy(bytes.data() + old_size + sizeof(int128_t), &count, sizeof(int64_t));
            memcpy(bytes.data() + old_size + sizeof(int128_t) + sizeof(int64_t), &overflowed, sizeof(uint8_t));
            old_size += kStateSize;
            dst_column->get_offset()[i + 1] = old_size;
        }
    }

    void finalize_to_column(FunctionContext* ctx, ConstAggDataPtr __restrict state, Column* to) const override {
        DCHECK(!to->is_nullable());
        auto* column = down_cast<ResultColumnType*>(to);
        const auto& agg_state = this->data(state);
        if (agg_state.count <= 0 || agg_state.overflowed ||
            (agg_state.sum_limit != 0 && spark_decimal_abs_ge(agg_state.sum, agg_state.sum_limit))) {
            column->append_default();
            return;
        }
        column->append(agg_state.sum);
    }

    void get_values(FunctionContext* ctx, ConstAggDataPtr __restrict state, Column* dst, size_t start,
                    size_t end) const override {
        DCHECK_GT(end, start);
        auto* column = down_cast<ResultColumnType*>(dst);
        const auto& agg_state = this->data(state);
        ResultType result = 0;
        if (agg_state.count > 0 && !agg_state.overflowed &&
            (agg_state.sum_limit == 0 || !spark_decimal_abs_ge(agg_state.sum, agg_state.sum_limit))) {
            result = agg_state.sum;
        }
        for (size_t i = start; i < end; ++i) {
            column->get_data()[i] = result;
        }
    }

    std::string get_name() const override { return "spark_sum"; }

private:
    // int128 sum + int64 count + uint8 overflow flag. The count is needed by the combine stage to distinguish an
    // empty partial state (NULL) from a zero sum; the flag has to be carried across the two-phase boundary as
    // well, because a partial stage that overflowed a sum would otherwise contribute a meaningless value.
    static constexpr size_t kStateSize = sizeof(int128_t) + sizeof(int64_t) + sizeof(uint8_t);
};

} // namespace starrocks
