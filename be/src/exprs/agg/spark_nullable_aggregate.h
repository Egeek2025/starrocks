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

#include <cstddef>
#include <cstdint>
#include <memory>
#include <utility>
#include <vector>

#include "column/column.h"
#include "column/nullable_column.h"
#include "exprs/agg/aggregate.h"
#include "exprs/agg/nullable_aggregate.h"
#include "gutil/casts.h"

namespace starrocks {

#ifdef BE_TEST
// Test-only observability for the grouped path (N26 item 4). `spark_grouped_state_buffer_allocation_count`
// counts how often the grouped state-pointer buffer had to grow; the force switch reproduces the previous
// implementation, which allocated a fresh buffer for every chunk, so one test can assert the difference (red)
// without a second build. Neither symbol exists in a release build.
inline int64_t& spark_grouped_state_buffer_allocation_count() {
    static thread_local int64_t count = 0;
    return count;
}

inline bool& spark_grouped_state_force_heap_allocation() {
    static thread_local bool force = false;
    return force;
}

// Counts how often the grouped entry point handed the whole chunk to the nested batch call, i.e. how often the
// tests below actually exercised the buffer instead of the row-wise path.
inline int64_t& spark_grouped_state_batch_path_count() {
    static thread_local int64_t count = 0;
    return count;
}
#endif

// Spark-only nullable wrapper for the variadic aggregates (spark_sum / spark_avg).
//
// The native NullableAggregateFunctionVariadic is shared by every native variadic aggregate and is `final`; its
// execution path must not change. This class therefore derives from the same public base
// (NullableAggregateFunctionBase, be/src/exprs/agg/nullable_aggregate.h:112-332) and carries its own copy of the
// methods that only the variadic wrapper has. The copies are kept verbatim so that a native behavior change can
// be ported by diffing them; the source line ranges below refer to be/src/exprs/agg/nullable_aggregate.h:
//   - update                        lines 979-1003
//   - convert_to_serialize_format   lines 1093-1145
//   - retract                       lines 1147-1167
// The four batch entry points are where this class differs: when no argument of the chunk contains a NULL, the
// data columns are built once and handed to the nested function's batch entry points (tight loops over the raw
// data for the Spark aggregates), instead of the native wrapper's per-row `update`. A chunk that does contain a
// NULL keeps the row-wise behavior, which skips the NULL rows.
template <typename State,
          IsAggNullPred<typename State::NestedState> AggNullPredType = AggNonNullPred<typename State::NestedState>>
class SparkNullableAggregateFunctionVariadic final
        : public NullableAggregateFunctionBase<AggregateFunctionPtr, State, false, true, AggNullPredType> {
public:
    using Base = NullableAggregateFunctionBase<AggregateFunctionPtr, State, false, true, AggNullPredType>;

    SparkNullableAggregateFunctionVariadic(AggregateFunctionPtr nested_function,
                                           AggNullPredType null_pred = AggNullPredType())
            : Base(std::move(nested_function), std::move(null_pred)) {}

    // Copied from NullableAggregateFunctionVariadic::update (nullable_aggregate.h:979-1003).
    void update(FunctionContext* ctx, const Column** columns, AggDataPtr __restrict state,
                size_t row_num) const override {
        auto column_size = ctx->get_num_args();
        // This container stores the columns we really pass to the nested function.
        const Column* data_columns[column_size];

        for (size_t i = 0; i < column_size; i++) {
            if (columns[i]->only_null()) {
                return;
            }
            if (columns[i]->is_nullable()) {
                if (columns[i]->is_null(row_num)) {
                    // If at least one column has a null value in the current row,
                    // we don't process this row.
                    return;
                }
                const auto* column = down_cast<const NullableColumn*>(columns[i]);
                data_columns[i] = &column->data_column_ref();
            } else {
                data_columns[i] = columns[i];
            }
        }
        this->data(state).is_null = false;
        this->nested_function->update(ctx, data_columns, this->data(state).mutable_nest_state(), row_num);
    }

    // One state per row (the grouped path). The inherited implementation checks the nullability of every
    // argument on every row; here that check is done once for the chunk. The nested-state pointers are handed
    // to the nested batch entry in one call, so the per-row state update is statically dispatched (and inlined
    // by the nested function's own AggregateFunctionBatchHelper) instead of one virtual `update` per row.
    void update_batch(FunctionContext* ctx, size_t chunk_size, size_t state_offset, const Column** columns,
                      AggDataPtr* states) const override {
        const size_t column_size = ctx->get_num_args();
        const Column* data_columns[column_size];
        if (!build_data_columns(columns, column_size, data_columns)) {
            for (size_t i = 0; i < chunk_size; ++i) {
                update(ctx, columns, states[i] + state_offset, i);
            }
            return;
        }
        // The nested batch entry takes the row index from its own loop counter (see
        // AggregateFunctionBatchHelper::update_batch, be/src/exprs/agg/aggregate.h:413-418), so the state
        // pointers of the whole chunk have to be handed over in one call: a 256-row block cannot be passed
        // between the state offset and the row index, and slicing every argument column per block would
        // allocate more than it saves. The pointers of one chunk therefore stay on the stack up to
        // kStackStates, and a larger chunk reuses a per-thread buffer that grows at most once per thread, so
        // no chunk performs its own allocation.
        constexpr size_t kStackStates = 256;
        AggDataPtr stack_states[kStackStates];
        AggDataPtr* nested_states = chunk_size <= kStackStates ? stack_states : grouped_state_scratch(chunk_size);
#ifdef BE_TEST
        ++spark_grouped_state_batch_path_count();
#endif
        for (size_t i = 0; i < chunk_size; ++i) {
            AggDataPtr state = states[i] + state_offset;
            this->data(state).is_null = false;
            nested_states[i] = this->data(state).mutable_nest_state();
        }
        this->nested_function->update_batch(ctx, chunk_size, 0, data_columns, nested_states);
    }

    // Same as update_batch, but only the rows selected by `filter` (filter[i] == 0 means "update row i").
    void update_batch_selectively(FunctionContext* ctx, size_t chunk_size, size_t state_offset, const Column** columns,
                                  AggDataPtr* states, const Filter& filter) const override {
        const size_t column_size = ctx->get_num_args();
        const Column* data_columns[column_size];
        if (!build_data_columns(columns, column_size, data_columns)) {
            for (size_t i = 0; i < chunk_size; ++i) {
                if (filter[i] == 0) {
                    update(ctx, columns, states[i] + state_offset, i);
                }
            }
            return;
        }
        for (size_t i = 0; i < chunk_size; ++i) {
            if (filter[i] != 0) {
                continue;
            }
            AggDataPtr state = states[i] + state_offset;
            this->data(state).is_null = false;
            this->nested_function->update(ctx, data_columns, this->data(state).mutable_nest_state(), i);
        }
    }

    // A single group over the whole chunk (the no GROUP BY path).
    void update_batch_single_state(FunctionContext* ctx, size_t chunk_size, const Column** columns,
                                   AggDataPtr __restrict state) const override {
        if (chunk_size == 0) {
            return;
        }
        const size_t column_size = ctx->get_num_args();
        const Column* data_columns[column_size];
        if (!build_data_columns(columns, column_size, data_columns)) {
            for (size_t i = 0; i < chunk_size; ++i) {
                update(ctx, columns, state, i);
            }
            return;
        }
        this->data(state).is_null = false;
        this->nested_function->update_batch_single_state(ctx, chunk_size, data_columns,
                                                        this->data(state).mutable_nest_state());
    }

    // A window frame of one group.
    void update_batch_single_state_with_frame(FunctionContext* ctx, AggDataPtr __restrict state, const Column** columns,
                                              int64_t peer_group_start, int64_t peer_group_end, int64_t frame_start,
                                              int64_t frame_end) const override {
        if (frame_start >= frame_end) {
            return;
        }
        const size_t column_size = ctx->get_num_args();
        const Column* data_columns[column_size];
        if (!build_data_columns(columns, column_size, data_columns)) {
            for (size_t i = frame_start; i < frame_end; ++i) {
                update(ctx, columns, state, i);
            }
            return;
        }
        this->data(state).is_null = false;
        this->nested_function->update_batch_single_state_with_frame(ctx, this->data(state).mutable_nest_state(),
                                                                    data_columns, peer_group_start, peer_group_end,
                                                                    frame_start, frame_end);
    }

    // Copied from NullableAggregateFunctionVariadic::convert_to_serialize_format (nullable_aggregate.h:1093-1145).
    void convert_to_serialize_format(FunctionContext* ctx, const Columns& src, size_t chunk_size,
                                     MutableColumnPtr& dst) const override {
        auto* dst_nullable_column = down_cast<NullableColumn*>(dst.get());

        // dst's null_column, initial with false.
        dst_nullable_column->null_column_data().resize(chunk_size);

        // dst's null_column, used to | with src's null columns to indicate result chunk's null column.
        NullData& dst_null_data = dst_nullable_column->null_column_data();

        Columns data_columns;
        data_columns.reserve(src.size());

        bool has_nullable_column = false;
        for (const auto& i : src) {
            if (i->is_nullable()) {
                has_nullable_column = true;
                const auto* nullable_column = down_cast<const NullableColumn*>(
                        ColumnHelper::unpack_and_duplicate_const_column(i->size(), i).get());
                data_columns.emplace_back(nullable_column->data_column());
                if (i->has_null()) {
                    dst_nullable_column->set_has_null(true);
                    const auto src_null_data = nullable_column->immutable_null_column_data();

                    size_t null_size = SIMD::count_nonzero(src_null_data);
                    // if one column only has null element, set dst_column all null
                    if (null_size == chunk_size) {
                        dst_nullable_column->data_column_raw_ptr()->resize(chunk_size);
                        for (int j = 0; j < chunk_size; ++j) {
                            dst_null_data[j] |= 1;
                        }
                        return;
                    }

                    // for one row, every columns should be probing to obtain null column.
                    for (int j = 0; j < chunk_size; ++j) {
                        dst_null_data[j] |= src_null_data[j];
                    }
                }
            } else {
                data_columns.emplace_back(i);
            }
        }

        auto data_col = dst_nullable_column->data_column()->as_mutable_ptr();
        if (!has_nullable_column) {
            this->nested_function->convert_to_serialize_format(ctx, src, chunk_size, data_col);
        } else {
            this->nested_function->convert_to_serialize_format(ctx, data_columns, chunk_size, data_col);
        }
        // since data_col maybe changed, we need to get it again
        dst_nullable_column->data_column() = std::move(data_col);
    }

    // Copied from NullableAggregateFunctionVariadic::retract (nullable_aggregate.h:1147-1167).
    void retract(FunctionContext* ctx, const Column** columns, AggDataPtr __restrict state,
                 size_t row_num) const override {
        auto column_size = ctx->get_num_args();
        // This container stores the columns we really pass to the nested function.
        const Column* data_columns[column_size];

        for (size_t i = 0; i < column_size; i++) {
            if (columns[i]->is_nullable()) {
                if (columns[i]->is_null(row_num)) {
                    // Always ingore nulls.
                    return;
                }
                const auto* column = down_cast<const NullableColumn*>(columns[i]);
                data_columns[i] = &column->data_column_ref();
            } else {
                data_columns[i] = columns[i];
            }
        }
        this->data(state).is_null = false;
        this->nested_function->retract(ctx, data_columns, this->data(state).mutable_nest_state(), row_num);
    }

private:
    // Returns a buffer of `size` nested-state pointers. A thread only grows it (and only then allocates), so
    // every later chunk that fits reuses it without new/delete.
    static AggDataPtr* grouped_state_scratch(size_t size) {
#ifdef BE_TEST
        if (spark_grouped_state_force_heap_allocation()) {
            // Reproduces the previous implementation: a fresh heap buffer for every chunk.
            static thread_local std::unique_ptr<std::vector<AggDataPtr>> force_heap_buffer;
            force_heap_buffer = std::make_unique<std::vector<AggDataPtr>>(size);
            ++spark_grouped_state_buffer_allocation_count();
            return force_heap_buffer->data();
        }
#endif
        static thread_local std::vector<AggDataPtr> scratch;
        if (scratch.size() < size) {
            scratch.resize(size);
#ifdef BE_TEST
            ++spark_grouped_state_buffer_allocation_count();
#endif
        }
        return scratch.data();
    }

    // Builds the columns handed to the nested function and reports whether the whole chunk is NULL-free.
    // `false` means the caller must use the row-wise path: either every row of this chunk is NULL
    // (only_null) or a nullable argument has a NULL somewhere in it.
    bool build_data_columns(const Column** columns, size_t column_size, const Column** data_columns) const {
        for (size_t i = 0; i < column_size; ++i) {
            if (columns[i]->only_null()) {
                return false;
            }
            if (columns[i]->is_nullable()) {
                if (columns[i]->has_null()) {
                    return false;
                }
                data_columns[i] = &down_cast<const NullableColumn*>(columns[i])->data_column_ref();
            } else {
                data_columns[i] = columns[i];
            }
        }
        return true;
    }
};

} // namespace starrocks
