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

#include <climits>
#include <cstdint>
#include <cstring>
#include <string>

#include "column/type_traits.h"
#include "exprs/agg/aggregate.h"
#include "exprs/function_context.h"
#include "exprs/spark_errors.h"
#include "gutil/casts.h"
#include "types/logical_type.h"

namespace starrocks {

// Spark's sum(TINYINT/SMALLINT/INT/BIGINT) returns BIGINT. Spark adds the input values as a Java long:
// ansi=false wraps on overflow, ansi=true raises [ARITHMETIC_OVERFLOW] ("long overflow"). The accumulator is
// int128 so the overflow can be detected instead of relying on signed overflow UB.
//
// The second argument is the constant eval_mode. It is read from the update columns the first time a state
// sees data, and carried through the two-phase (partial/combine) boundary in the serialized state, because an
// aggregate function context has no constant columns and the combine stage never sees the raw argument.
struct SparkIntegerSumAggregateState {
    int128_t sum{};
    int64_t count = 0;
    // -1 until the first update/merge, then SparkEvalMode.
    int8_t mode = -1;
};

inline bool spark_integer_sum_overflowed(const SparkIntegerSumAggregateState& state) {
    return state.sum > static_cast<int128_t>(INT64_MAX) || state.sum < static_cast<int128_t>(INT64_MIN);
}

// The nullable wrapper calls this before the nested finalize and skips the finalize when it returns true.
// - An empty group is NULL in every mode.
// - TRY turns an overflow into NULL.
// - LEGACY keeps the wrapped value, so the nested finalize must run.
// - ANSI keeps NULL in the column but the nested finalize is where the error is raised, so it must run too.
struct SparkIntegerSumNullPred {
    bool operator()(const SparkIntegerSumAggregateState& state) const {
        if (state.count <= 0) {
            return true;
        }
        if (state.mode == static_cast<int8_t>(SparkEvalMode::TRY) && spark_integer_sum_overflowed(state)) {
            return true;
        }
        return false;
    }
};

template <LogicalType LT>
class SparkIntegerSumAggregateFunction final
        : public AggregateFunctionBatchHelper<SparkIntegerSumAggregateState,
                                              SparkIntegerSumAggregateFunction<LT>> {
public:
    using InputColumnType = RunTimeColumnType<LT>;
    static constexpr auto ResultLT = TYPE_BIGINT;
    using ResultType = RunTimeCppType<ResultLT>;
    using ResultColumnType = RunTimeColumnType<ResultLT>;

    static_assert(LT == TYPE_TINYINT || LT == TYPE_SMALLINT || LT == TYPE_INT || LT == TYPE_BIGINT,
                  "spark_sum only supports TINYINT/SMALLINT/INT/BIGINT input");

    void reset(FunctionContext* ctx, const Columns& args, AggDataPtr state) const override {
        auto& agg_state = this->data(state);
        agg_state = SparkIntegerSumAggregateState{};
        if (args.size() > 1 && args[1] != nullptr && args[1]->is_constant()) {
            agg_state.mode = spark_agg_eval_mode(args[1].get(), 0);
        }
    }

    template <bool is_inc>
    void do_update(FunctionContext* ctx, const Column** columns, AggDataPtr __restrict state,
                   size_t row_num) const {
        DCHECK(!columns[0]->is_nullable());
        auto& agg_state = this->data(state);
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
        const int128_t delta = static_cast<int128_t>(column->immutable_data()[row_num]);
        agg_state.sum = is_inc ? agg_state.sum + delta : agg_state.sum - delta;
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

    // Exact sum of data[begin, end) (audit-b3-r7 P5). The previous loops added every row into the int128
    // accumulator, which GCC cannot vectorize (one add/adc pair per row); the native sum adds into int64 lanes.
    // Here the rows are added in int64 lanes and only the per-block partial goes into int128, with the same exact
    // result:
    //   * TINYINT/SMALLINT/INT: |x| <= 2^31, so a block of at most 2^31 rows cannot overflow int64;
    //   * BIGINT: x is split into its arithmetic high half (int32, x >> 32) and its low half (uint32), and
    //     x = high * 2^32 + low; over a block of at most 2^31 rows the high sum stays within 2^62 and the low
    //     sum below 2^63, so neither lane overflows, and the block total is recombined in int128.
    static int128_t sum_range(const RunTimeCppType<LT>* __restrict data, size_t begin, size_t end) {
        constexpr size_t kBlock = size_t(1) << 31;
        int128_t total = 0;
        while (begin < end) {
            const size_t block_end = end - begin > kBlock ? begin + kBlock : end;
            if constexpr (LT == TYPE_BIGINT) {
                int64_t high = 0;
                uint64_t low = 0;
                for (size_t i = begin; i < block_end; ++i) {
                    const int64_t x = data[i];
                    high += static_cast<int64_t>(static_cast<int32_t>(x >> 32));
                    low += static_cast<uint64_t>(static_cast<uint32_t>(x));
                }
                total += static_cast<int128_t>(high) * (static_cast<int128_t>(1) << 32) + static_cast<int128_t>(low);
            } else {
                int64_t partial = 0;
                for (size_t i = begin; i < block_end; ++i) {
                    partial += static_cast<int64_t>(data[i]);
                }
                total += static_cast<int128_t>(partial);
            }
            begin = block_end;
        }
        return total;
    }

    // Tight loop over the raw argument data, mirroring the native SumAggregateFunction: a single group over a
    // whole chunk must not go through the row-wise `update` (per-row column down_cast, nullability checks and
    // eval_mode probe). The mode is read once per batch; the int128 accumulator keeps Spark's exact sum so the
    // ANSI/TRY overflow decision stays in finalize.
    void update_batch_single_state(FunctionContext* ctx, size_t chunk_size, const Column** columns,
                                   AggDataPtr __restrict state) const override {
        auto& agg_state = this->data(state);
        if (agg_state.mode < 0) {
            const bool has_mode_column = ctx->get_num_args() > 1 && columns[1] != nullptr;
            agg_state.mode = has_mode_column ? spark_agg_eval_mode(columns[1], 0)
                                             : static_cast<int8_t>(SparkEvalMode::LEGACY);
        }
        const auto* column = down_cast<const InputColumnType*>(columns[0]);
        agg_state.sum += sum_range(column->immutable_data().data(), 0, chunk_size);
        agg_state.count += static_cast<int64_t>(chunk_size);
    }

    // One state per row (the grouped path, audit-b3-r7 P6). The inherited batch helper calls `update` per row,
    // which re-probes the mode and re-derives the column on every row. The mode argument is a literal, so it is
    // read once; a state takes it the first time it sees a row, as `do_update` does.
    void update_batch(FunctionContext* ctx, size_t chunk_size, size_t state_offset, const Column** columns,
                      AggDataPtr* states) const override {
        if (chunk_size == 0) {
            return;
        }
        const bool has_mode_column = ctx->get_num_args() > 1 && columns[1] != nullptr;
        const int8_t mode = has_mode_column ? spark_agg_eval_mode(columns[1], 0)
                                            : static_cast<int8_t>(SparkEvalMode::LEGACY);
        const auto* data = down_cast<const InputColumnType*>(columns[0])->immutable_data().data();
        for (size_t i = 0; i < chunk_size; ++i) {
            auto& agg_state = this->data(states[i] + state_offset);
            if (agg_state.mode < 0) {
                agg_state.mode = mode;
            }
            agg_state.count++;
            agg_state.sum += static_cast<int128_t>(data[i]);
        }
    }

    void update_batch_single_state_with_frame(FunctionContext* ctx, AggDataPtr __restrict state, const Column** columns,
                                              int64_t peer_group_start, int64_t peer_group_end, int64_t frame_start,
                                              int64_t frame_end) const override {
        if (frame_start >= frame_end) {
            return;
        }
        auto& agg_state = this->data(state);
        if (agg_state.mode < 0) {
            const bool has_mode_column = ctx->get_num_args() > 1 && columns[1] != nullptr;
            agg_state.mode = has_mode_column ? spark_agg_eval_mode(columns[1], 0)
                                             : static_cast<int8_t>(SparkEvalMode::LEGACY);
        }
        const auto* column = down_cast<const InputColumnType*>(columns[0]);
        agg_state.sum += sum_range(column->immutable_data().data(), static_cast<size_t>(frame_start),
                                   static_cast<size_t>(frame_end));
        agg_state.count += frame_end - frame_start;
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
        Slice slice = column->get(row_num).get_slice();
        DCHECK_GE(slice.size, kStateSize);
        int128_t other_sum = 0;
        int64_t other_count = 0;
        int8_t other_mode = -1;
        memcpy(&other_sum, slice.data, sizeof(int128_t));
        memcpy(&other_count, slice.data + sizeof(int128_t), sizeof(int64_t));
        memcpy(&other_mode, slice.data + sizeof(int128_t) + sizeof(int64_t), sizeof(int8_t));
        agg_state.sum += other_sum;
        agg_state.count += other_count;
        // A partial state that never saw a row carries no mode (-1): it must not pin this state to LEGACY,
        // or an ANSI/TRY overflow of the other partial states would silently wrap.
        if (agg_state.mode < 0 && other_mode >= 0) {
            agg_state.mode = other_mode;
        }
    }

    void serialize_to_column(FunctionContext* ctx, ConstAggDataPtr __restrict state, Column* to) const override {
        DCHECK(to->is_binary());
        auto* column = down_cast<BinaryColumn*>(to);
        Bytes& bytes = column->get_bytes();
        size_t old_size = bytes.size();
        size_t new_size = old_size + kStateSize;
        bytes.resize(new_size);
        const auto& agg_state = this->data(state);
        // The mode is serialized as is: -1 marks a state that never saw a row (an empty partial input), so
        // the merge side can tell "unknown" from LEGACY.
        const int8_t mode = agg_state.mode;
        memcpy(bytes.data() + old_size, &agg_state.sum, sizeof(int128_t));
        memcpy(bytes.data() + old_size + sizeof(int128_t), &agg_state.count, sizeof(int64_t));
        memcpy(bytes.data() + old_size + sizeof(int128_t) + sizeof(int64_t), &mode, sizeof(int8_t));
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
        for (size_t i = 0; i < chunk_size; ++i) {
            const int8_t mode = src.size() > 1 ? spark_agg_eval_mode(src[1].get(), i)
                                               : static_cast<int8_t>(SparkEvalMode::LEGACY);
            const int128_t value = static_cast<int128_t>(src_column->immutable_data()[i]);
            memcpy(bytes.data() + old_size, &value, sizeof(int128_t));
            memcpy(bytes.data() + old_size + sizeof(int128_t), &count, sizeof(int64_t));
            memcpy(bytes.data() + old_size + sizeof(int128_t) + sizeof(int64_t), &mode, sizeof(int8_t));
            old_size += kStateSize;
            dst_column->get_offset()[i + 1] = old_size;
        }
    }

    void finalize_to_column(FunctionContext* ctx, ConstAggDataPtr __restrict state, Column* to) const override {
        DCHECK(!to->is_nullable());
        auto* column = down_cast<ResultColumnType*>(to);
        const auto& agg_state = this->data(state);
        if (agg_state.count <= 0) {
            // Empty group: Spark's sum is NULL, which the nullable wrapper produces from is_null/count.
            column->append_default();
            return;
        }
        // Spark adds into a Java long: ansi=false wraps, ansi=true raises. The int128 accumulator keeps the
        // exact value, so the sign test is the overflow test.
        const bool overflow = agg_state.sum > static_cast<int128_t>(INT64_MAX) ||
                              agg_state.sum < static_cast<int128_t>(INT64_MIN);
        if (overflow && agg_state.mode == static_cast<int8_t>(SparkEvalMode::ANSI)) {
            const std::string message("[ARITHMETIC_OVERFLOW] overflow");
            ctx->set_error(message.c_str(), /*is_udf=*/false);
            column->append_default();
            return;
        }
        if (overflow && agg_state.mode == static_cast<int8_t>(SparkEvalMode::TRY)) {
            column->append_default();
            return;
        }
        column->append(static_cast<int64_t>(static_cast<uint64_t>(agg_state.sum)));
    }

    void get_values(FunctionContext* ctx, ConstAggDataPtr __restrict state, Column* dst, size_t start,
                    size_t end) const override {
        DCHECK_GT(end, start);
        auto* column = down_cast<ResultColumnType*>(dst);
        const auto& agg_state = this->data(state);
        // The window path has no finalize: an ANSI overflow of the frame has to be raised here, exactly as
        // finalize_to_column does (the analytic operator checks the context after every batch). TRY and an
        // empty frame are turned into NULL by the nullable wrapper (SparkIntegerSumNullPred).
        if (agg_state.count > 0 && agg_state.mode == static_cast<int8_t>(SparkEvalMode::ANSI) &&
            spark_integer_sum_overflowed(agg_state)) {
            const std::string message("[ARITHMETIC_OVERFLOW] overflow");
            ctx->set_error(message.c_str(), /*is_udf=*/false);
        }
        const int64_t value = agg_state.count <= 0
                                      ? 0
                                      : static_cast<int64_t>(static_cast<uint64_t>(agg_state.sum));
        for (size_t i = start; i < end; ++i) {
            column->get_data()[i] = value;
        }
    }

    std::string get_name() const override { return "spark_sum"; }

private:
    // int128 sum + int64 count + int8 eval_mode, carried across the two-phase boundary.
    static constexpr size_t kStateSize = sizeof(int128_t) + sizeof(int64_t) + sizeof(int8_t);
};

} // namespace starrocks
