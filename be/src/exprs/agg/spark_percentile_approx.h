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
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <limits>
#include <string>
#include <vector>


#include "column/array_column.h"
#include "column/binary_column.h"
#include "column/column_helper.h"
#include "column/decimalv3_column.h"
#include "column/nullable_column.h"
#include "column/type_traits.h"
#include "exprs/agg/aggregate.h"
#include "exprs/function_context.h"
#include "gutil/casts.h"
#include "runtime/time_types.h"
#include "types/date_value.h"
#include "types/timestamp_value.h"
#include "util/java_double_to_string.h"
#include "util/slice.h"
#include "util/spark_percentile_digest.h"

namespace starrocks {

// 10^n as int128_t, n in [0, 38].
inline int128_t spark_percentile_pow10(int n) {
    int128_t value = 1;
    for (int i = 0; i < n; ++i) {
        value *= 10;
    }
    return value;
}

// Java's `(int) doubleValue`: NaN maps to 0 and out of range values saturate, values in between round
// towards zero.
inline int32_t spark_percentile_java_to_int(double value) {
    if (std::isnan(value)) {
        return 0;
    }
    if (value >= 2147483648.0) {
        return std::numeric_limits<int32_t>::max();
    }
    if (value <= -2147483648.0) {
        return std::numeric_limits<int32_t>::min();
    }
    return static_cast<int32_t>(value);
}

// Java's `(long) doubleValue`.
inline int64_t spark_percentile_java_to_long(double value) {
    if (std::isnan(value)) {
        return 0;
    }
    if (value >= 9223372036854775808.0) {
        return std::numeric_limits<int64_t>::max();
    }
    if (value <= -9223372036854775808.0) {
        return std::numeric_limits<int64_t>::min();
    }
    return static_cast<int64_t>(value);
}

// Spark's BigDecimal.doubleValue: one correctly rounded conversion of the exact decimal value (handbook N-I4).
// unscaled / 10^scale in double rounds twice once unscaled exceeds 2^53 or 10^scale is not a double.
inline double spark_percentile_decimal_to_double(int128_t unscaled, int scale) {
    constexpr int128_t kExactIntegerLimit = int128_t(1) << 53;
    // 10^22 is the largest power of ten that is a double; with both operands exact the IEEE quotient is the
    // correctly rounded value.
    if (unscaled > -kExactIntegerLimit && unscaled < kExactIntegerLimit && scale <= 22) {
        return static_cast<double>(unscaled) / static_cast<double>(spark_percentile_pow10(scale));
    }
    // "<digits>e-<scale>", parsed by strtod, which rounds correctly.
    char buffer[64];
    char* end = buffer + sizeof(buffer);
    char* p = end;
    *--p = '\0';
    char exponent[8];
    const int exponent_length = std::snprintf(exponent, sizeof(exponent), "e-%d", scale);
    p -= exponent_length;
    std::memcpy(p, exponent, exponent_length);
    auto magnitude = unscaled < 0 ? static_cast<uint128_t>(0) - static_cast<uint128_t>(unscaled)
                                  : static_cast<uint128_t>(unscaled);
    do {
        *--p = static_cast<char>('0' + static_cast<int>(magnitude % 10));
        magnitude /= 10;
    } while (magnitude != 0);
    if (unscaled < 0) {
        *--p = '-';
    }
    return std::strtod(p, nullptr);
}
// Spark's `Decimal(doubleValue)` is scala.BigDecimal(value), i.e. new java.math.BigDecimal(Double.toString(value)),
// rounded HALF_UP (away from zero) to the requested scale. The digits of Double.toString depend on the JVM that runs
// Spark: Java 8-17 print FloatingDecimal's digits, which are sometimes longer than the shortest round-trip string
// (2707772172257312768 -> 2.7077721722573128E18 -> 2707772172257312800), Java 19+ print the shortest one
// (2.707772172257313E18 -> 2707772172257313000). `mode` is the digit mode the FE fixed at analysis time.
// Stores the unscaled int128 value in `unscaled` and returns whether it fits `precision` digits.
//
// Spark computes `Decimal(value)` and then casts it to the declared DECIMAL(precision, scale), which
// rounds HALF_UP and turns an overflow into NULL (`Decimal.toPrecision(..., nullOnOverflow = true)`).
// An overflow only happens for decimals with 16 or more digits: the double holds at most 17
// significant digits, so the HALF_UP rounding of the shortest representation can push the value onto
// the next power of ten.
inline bool spark_percentile_decimal_from_double(double value, int precision, int scale, int128_t* unscaled,
                                                 DigitMode mode = DigitMode::JDK17) {
    if (!std::isfinite(value)) {
        // Spark's BigDecimal(Double.toString(value)) throws for NaN/Infinity; NULL is the closest
        // fixed-width result.
        return false;
    }
    char text[JAVA_DOUBLE_TO_STRING_MAX_LENGTH];
    const size_t text_length = java_double_to_chars(value, mode, text);
    const char* p = text;
    const char* end = text + text_length;
    bool negative = false;
    if (p != end && (*p == '-' || *p == '+')) {
        negative = (*p == '-');
        ++p;
    }
    int128_t digits = 0;
    int significant_digits = 0;
    int fraction_digits = 0;
    bool seen_point = false;
    while (p != end && *p != 'e' && *p != 'E') {
        if (*p == '.') {
            seen_point = true;
            ++p;
            continue;
        }
        if (*p < '0' || *p > '9') {
            return false;
        }
        digits = digits * 10 + (*p - '0');
        ++significant_digits;
        if (seen_point) {
            ++fraction_digits;
        }
        ++p;
    }
    int exponent = 0;
    if (p != end && (*p == 'e' || *p == 'E')) {
        ++p;
        bool exponent_negative = false;
        if (p != end && (*p == '-' || *p == '+')) {
            exponent_negative = (*p == '-');
            ++p;
        }
        while (p != end && *p >= '0' && *p <= '9') {
            exponent = exponent * 10 + (*p - '0');
            ++p;
        }
        if (exponent_negative) {
            exponent = -exponent;
        }
    }
    if (significant_digits == 0) {
        *unscaled = 0;
        return true;
    }

    // value = digits * 10^power; round to `scale` decimal places.
    const int power = exponent - fraction_digits + scale;
    if (power > 38) {
        return false;
    }
    int128_t magnitude = 0;
    if (power >= 0) {
        if (__builtin_mul_overflow(digits, spark_percentile_pow10(power), &magnitude)) {
            return false;
        }
    } else {
        const int divisor_power = -power;
        // Double.toString prints at most 19 digits (FloatingDecimal's bound), so `digits` is below 10^19 and a
        // shift by 20 or more places always rounds to zero. (The former bound of 18 assumed 17 digits; Java 17
        // prints 18 for e.g. 2.82879384806159008E17.)
        if (divisor_power >= 20) {
            magnitude = 0;
        } else {
            const int128_t divisor = spark_percentile_pow10(divisor_power);
            int128_t quotient = digits / divisor;
            const int128_t remainder = digits % divisor;
            if (2 * remainder >= divisor) {
                ++quotient;
            }
            magnitude = quotient;
        }
    }
    // Spark checks the precision of the rounded value, so the check happens after the HALF_UP step.
    if (precision > 38) {
        return false;
    }
    if (magnitude >= spark_percentile_pow10(precision)) {
        return false;
    }
    *unscaled = negative ? -magnitude : magnitude;
    return true;
}

// The value Spark feeds into the summary: the child is converted to double exactly like
// ApproximatePercentile.update does (`DateType` -> days since epoch, timestamp -> microseconds since
// epoch, DECIMAL -> BigDecimal.doubleValue, everything else -> numeric widening).
template <LogicalType LT>
inline double spark_percentile_value_as_double(const Column* column, size_t row) {
    if constexpr (lt_is_decimal<LT>) {
        const auto* decimal_column = down_cast<const RunTimeColumnType<LT>*>(column);
        return spark_percentile_decimal_to_double(static_cast<int128_t>(decimal_column->get_data()[row]),
                                                  decimal_column->scale());
    } else if constexpr (lt_is_date<LT>) {
        const auto* date_column = down_cast<const RunTimeColumnType<LT>*>(column);
        return static_cast<double>(date_column->get_data()[row].to_days_since_unix_epoch());
    } else if constexpr (lt_is_datetime<LT>) {
        const auto* timestamp_column = down_cast<const RunTimeColumnType<LT>*>(column);
        return static_cast<double>(timestamp_column->get_data()[row].to_unix_microsecond());
    } else {
        const auto* data_column = down_cast<const RunTimeColumnType<LT>*>(column);
        return static_cast<double>(data_column->get_data()[row]);
    }
}

// Timestamps are kept as wall clock microseconds since the epoch, like Spark's internal representation.
inline TimestampValue spark_percentile_timestamp_from_microsecond(int64_t microsecond) {
    int64_t days = microsecond / 86400000000LL;
    int64_t time_of_day = microsecond % 86400000000LL;
    if (time_of_day < 0) {
        time_of_day += 86400000000LL;
        --days;
    }
    TimestampValue timestamp;
    timestamp.set_timestamp(timestamp::from_julian_and_time(date::UNIX_EPOCH_JULIAN + days, time_of_day));
    return timestamp;
}

// Converts a percentile value back to the argument type, mirroring ApproximatePercentile.eval's
// `_.toByte`/`_.toShort`/`_.toInt`/`_.toLong`/`_.toFloat`/`Decimal(_)` mapping.
template <LogicalType LT>
inline void spark_percentile_append_result(Column* column, double value, int precision, int scale,
                                           DigitMode mode) {
    auto* data_column = down_cast<RunTimeColumnType<LT>*>(column);
    if constexpr (LT == TYPE_TINYINT) {
        data_column->append(static_cast<int8_t>(spark_percentile_java_to_int(value)));
    } else if constexpr (LT == TYPE_SMALLINT) {
        data_column->append(static_cast<int16_t>(spark_percentile_java_to_int(value)));
    } else if constexpr (LT == TYPE_INT) {
        data_column->append(spark_percentile_java_to_int(value));
    } else if constexpr (LT == TYPE_BIGINT) {
        data_column->append(spark_percentile_java_to_long(value));
    } else if constexpr (LT == TYPE_FLOAT) {
        data_column->append(static_cast<float>(value));
    } else if constexpr (LT == TYPE_DOUBLE) {
        data_column->append(value);
    } else if constexpr (lt_is_decimal<LT>) {
        // The null predicate already turned an overflow into NULL; keep 0 as the fallback for the
        // defensive case where the argument type (and therefore the precision) is unknown.
        int128_t unscaled = 0;
        spark_percentile_decimal_from_double(value, precision, scale, &unscaled, mode);
        data_column->append(static_cast<RunTimeCppType<LT>>(unscaled));
    } else if constexpr (lt_is_date<LT>) {
        data_column->append(DateValue::from_days_since_unix_epoch(spark_percentile_java_to_int(value)));
    } else if constexpr (lt_is_datetime<LT>) {
        data_column->append(spark_percentile_timestamp_from_microsecond(spark_percentile_java_to_long(value)));
    } else {
        static_assert(std::is_void_v<RunTimeCppType<LT>>, "unsupported spark percentile_approx argument type");
    }
}

// Same conversion as spark_percentile_append_result, as a Datum for ARRAY<LT> results. The Datum type
// has to match the element column's C++ type exactly. A DECIMAL value that does not fit the argument
// precision yields a null Datum: Spark casts every element of the percentile array separately, so only
// the overflowing element is NULL (`select percentile_approx(cast(x as decimal(17,0)), array(0.0, 1.0))`
// over `{5, 99999999999999999}` returns `[5, null]`).
template <LogicalType LT>
inline Datum spark_percentile_result_datum(double value, int precision, int scale, DigitMode mode) {
    if constexpr (LT == TYPE_TINYINT) {
        return Datum(static_cast<int8_t>(spark_percentile_java_to_int(value)));
    } else if constexpr (LT == TYPE_SMALLINT) {
        return Datum(static_cast<int16_t>(spark_percentile_java_to_int(value)));
    } else if constexpr (LT == TYPE_INT) {
        return Datum(spark_percentile_java_to_int(value));
    } else if constexpr (LT == TYPE_BIGINT) {
        return Datum(spark_percentile_java_to_long(value));
    } else if constexpr (LT == TYPE_FLOAT) {
        return Datum(static_cast<float>(value));
    } else if constexpr (LT == TYPE_DOUBLE) {
        return Datum(value);
    } else if constexpr (lt_is_decimal<LT>) {
        int128_t unscaled = 0;
        if (!spark_percentile_decimal_from_double(value, precision, scale, &unscaled, mode)) {
            return Datum();
        }
        return Datum(static_cast<RunTimeCppType<LT>>(unscaled));
    } else if constexpr (lt_is_date<LT>) {
        return Datum(DateValue::from_days_since_unix_epoch(spark_percentile_java_to_int(value)));
    } else if constexpr (lt_is_datetime<LT>) {
        return Datum(spark_percentile_timestamp_from_microsecond(spark_percentile_java_to_long(value)));
    } else {
        static_assert(std::is_void_v<RunTimeCppType<LT>>, "unsupported spark percentile_approx argument type");
    }
}

// Aggregation state: the Greenwald-Khanna summary plus the (constant) percentage list read from the
// second argument. The accuracy only determines the digest's relative error, which the digest keeps.
struct SparkPercentileApproxState {
    SparkQuantileSummaries digest;
    std::vector<double> percentages;
    bool metadata_ready = false;
    // The digit mode Decimal(double) uses, fixed by the FE at analysis time (handbook N-I8).
    DigitMode digit_mode = DigitMode::JDK17;
    // (precision, scale) of the DECIMAL argument, 0 when the argument is not a decimal type.
    int precision = 0;
    int scale = 0;
    // Percentile values of the finalized state. The nullable wrapper's null predicate runs before
    // finalize_to_column, so the DECIMAL overflow check and the emitted values are computed once and
    // shared through this cache. `mutable` because the predicate only sees a const state.
    mutable std::vector<double> finalize_values;
    mutable bool finalize_values_ready = false;

    int64_t mem_usage() const {
        return static_cast<int64_t>(digest.mem_usage()) +
               static_cast<int64_t>(percentages.capacity() * sizeof(double)) +
               static_cast<int64_t>(finalize_values.capacity() * sizeof(double));
    }
};

// Compresses a copy of the summary and maps the percentages to values, caching them in the state.
inline const std::vector<double>& spark_percentile_finalize_values(const SparkPercentileApproxState& state) {
    if (!state.finalize_values_ready) {
        SparkQuantileSummaries digest = state.digest;
        digest.compress();
        state.finalize_values.clear();
        if (!state.percentages.empty()) {
            digest.query(state.percentages, &state.finalize_values);
        }
        state.finalize_values_ready = true;
    }
    return state.finalize_values;
}

// Spark returns NULL for an empty group and for an empty percentage array, and the nullable wrapper
// has to emit the NULL before finalize_to_column runs. A scalar DECIMAL result that does not fit the
// argument precision is also NULL: `Decimal(_)` overflows the declared type and the cast turns it
// into NULL, while finalize_to_column only receives the non-nullable data column and cannot emit one.
template <LogicalType LT, bool IsArrayPct>
struct SparkPercentileApproxNullPred {
    bool operator()(const SparkPercentileApproxState& state) const {
        if (state.percentages.empty() || state.digest.empty()) {
            return true;
        }
        if constexpr (lt_is_decimal<LT> && !IsArrayPct) {
            if (state.precision > 0) {
                const std::vector<double>& values = spark_percentile_finalize_values(state);
                int128_t unscaled = 0;
                return values.empty() ||
                       !spark_percentile_decimal_from_double(values[0], state.precision, state.scale, &unscaled,
                                                           state.digit_mode);
            }
        }
        return false;
    }
};

// Marker of the single-value state that convert_to_serialize_format emits for streaming pre-aggregation: in place
// of the digest (whose first field, compressThreshold, is always positive) it carries the relative error and the
// one value, and merge() inserts that value like update() does (handbook N-S2). Merging a full one-value summary
// per row cost O(summary) per row (20 s for 400k rows under force_streaming).
constexpr int32_t SPARK_PERCENTILE_SINGLE_VALUE_MARKER = -2;

inline void spark_percentile_serialize_single_value(const std::vector<double>& percentages, bool has_metadata,
                                                    double relative_error, double value, std::string* buffer) {
    buffer->clear();
    const int32_t percentage_count = has_metadata ? static_cast<int32_t>(percentages.size()) : -1;
    buffer->append(reinterpret_cast<const char*>(&percentage_count), sizeof(percentage_count));
    if (!percentages.empty()) {
        buffer->append(reinterpret_cast<const char*>(percentages.data()), percentages.size() * sizeof(double));
    }
    const int32_t marker = SPARK_PERCENTILE_SINGLE_VALUE_MARKER;
    buffer->append(reinterpret_cast<const char*>(&marker), sizeof(marker));
    buffer->append(reinterpret_cast<const char*>(&relative_error), sizeof(relative_error));
    buffer->append(reinterpret_cast<const char*>(&value), sizeof(value));
}

// A deserialized intermediate state: a full summary, or a single value of a streaming row.
struct SparkPercentileIntermediate {
    std::vector<double> percentages;
    bool has_metadata = false;
    bool single_value = false;
    double relative_error = 0;
    double value = 0;
    SparkQuantileSummaries digest;
};

inline bool spark_percentile_deserialize_intermediate(const Slice& slice, SparkPercentileIntermediate* out) {
    const char* data = slice.data;
    const size_t size = slice.size;
    size_t offset = 0;
    auto read = [&](void* target, size_t n) {
        if (offset + n > size) {
            return false;
        }
        std::memcpy(target, data + offset, n);
        offset += n;
        return true;
    };
    int32_t percentage_count = 0;
    if (!read(&percentage_count, sizeof(percentage_count)) || percentage_count < -1) {
        return false;
    }
    out->percentages.clear();
    out->has_metadata = percentage_count >= 0;
    if (percentage_count > 0) {
        if (offset + static_cast<size_t>(percentage_count) * sizeof(double) > size) {
            return false;
        }
        out->percentages.resize(percentage_count);
        if (!read(out->percentages.data(), percentage_count * sizeof(double))) {
            return false;
        }
    }
    int32_t marker = 0;
    if (offset + sizeof(marker) <= size) {
        std::memcpy(&marker, data + offset, sizeof(marker));
    }
    if (marker == SPARK_PERCENTILE_SINGLE_VALUE_MARKER) {
        offset += sizeof(marker);
        out->single_value = true;
        return read(&out->relative_error, sizeof(out->relative_error)) && read(&out->value, sizeof(out->value));
    }
    out->single_value = false;
    return out->digest.deserialize(data + offset, size - offset);
}

// Intermediate format:
//   [int32 percentageCount or -1 when the state was never initialized][double percentages...][digest]
// The percentages travel with the state so the merging node does not have to evaluate the argument
// column (the same reason the native percentile_approx serializes its quantiles).
inline void spark_percentile_serialize_state(const SparkPercentileApproxState& state, std::string* buffer) {
    buffer->clear();
    const int32_t percentage_count = state.metadata_ready ? static_cast<int32_t>(state.percentages.size()) : -1;
    buffer->append(reinterpret_cast<const char*>(&percentage_count), sizeof(percentage_count));
    if (!state.percentages.empty()) {
        buffer->append(reinterpret_cast<const char*>(state.percentages.data()),
                       state.percentages.size() * sizeof(double));
    }
    SparkQuantileSummaries digest = state.digest;
    digest.compress();
    std::string digest_buffer;
    digest.serialize(&digest_buffer);
    *buffer += digest_buffer;
}


// percentile_approx(child, percentage [, accuracy]) with Spark 3.5.2 semantics.
//
//  * `LT` is the argument type the FE resolved (TINYINT..BIGINT, FLOAT, DOUBLE, DECIMAL32/64/128,
//    DATE, DATETIME); the result has the same type, or ARRAY<LT> when the percentage is an array.
//  * `percentage` is a constant scalar in [0, 1] or a constant ARRAY<DOUBLE>; an empty array means
//    the result is NULL (Spark's `getPercentiles` returns an empty sequence).
//  * `accuracy` is an optional constant BIGINT in (0, 2147483647], default 10000; the relative error
//    is 1.0 / accuracy.
//  * NULL children are ignored, and a group whose children are all NULL is NULL: both are handled by
//    the nullable wrapper registered for this function.
template <LogicalType LT, bool IsArrayPct>
class SparkPercentileApproxAggregateFunction final
        : public AggregateFunctionBatchHelper<SparkPercentileApproxState,
                                              SparkPercentileApproxAggregateFunction<LT, IsArrayPct>> {
public:
    void reset(FunctionContext* ctx, const Columns& args, AggDataPtr __restrict state) const override {
        auto& agg_state = this->data(state);
        const int64_t prev_memory = agg_state.mem_usage();
        agg_state.digest = SparkQuantileSummaries();
        agg_state.percentages.clear();
        agg_state.metadata_ready = false;
        agg_state.digit_mode = DigitMode::JDK17;
        agg_state.precision = 0;
        agg_state.scale = 0;
        agg_state.finalize_values.clear();
        agg_state.finalize_values_ready = false;
        ctx->add_mem_usage(agg_state.mem_usage() - prev_memory);
    }

    void update(FunctionContext* ctx, const Column** columns, AggDataPtr __restrict state,
                size_t row_num) const override {
        auto& agg_state = this->data(state);
        const int64_t prev_memory = agg_state.mem_usage();
        if (UNLIKELY(!agg_state.metadata_ready)) {
            init_metadata(ctx, columns, &agg_state, row_num);
        }
        const size_t value_row = columns[0]->is_constant() ? 0 : row_num;
        agg_state.digest.insert(
                spark_percentile_value_as_double<LT>(ColumnHelper::get_data_column(columns[0]), value_row));
        agg_state.finalize_values_ready = false;
        ctx->add_mem_usage(agg_state.mem_usage() - prev_memory);
    }

    void merge(FunctionContext* ctx, const Column* column, AggDataPtr __restrict state, size_t row_num) const override {
        const auto* binary_column = down_cast<const BinaryColumn*>(column);
        SparkPercentileIntermediate other;
        if (!spark_percentile_deserialize_intermediate(binary_column->get_slice(row_num), &other)) {
            return;
        }
        auto& agg_state = this->data(state);
        const int64_t prev_memory = agg_state.mem_usage();
        if (!agg_state.metadata_ready && other.has_metadata) {
            agg_state.percentages = std::move(other.percentages);
            agg_state.digest = SparkQuantileSummaries(
                    SparkQuantileSummaries::DEFAULT_COMPRESS_THRESHOLD,
                    other.single_value ? other.relative_error : other.digest.relative_error());
            agg_state.metadata_ready = true;
            init_decimal_type(ctx, &agg_state);
            agg_state.digit_mode = read_digit_mode(ctx); // N-I8: the digit mode of Decimal(double)
        }
        if (other.single_value) {
            // a streaming row: the same insert as update(), in the same order as Spark's per-row update
            agg_state.digest.insert(other.value);
        } else {
            agg_state.digest.merge(other.digest);
        }
        agg_state.finalize_values_ready = false;
        ctx->add_mem_usage(agg_state.mem_usage() - prev_memory);
    }

    void serialize_to_column(FunctionContext* ctx, ConstAggDataPtr __restrict state, Column* to) const override {
        std::string buffer;
        spark_percentile_serialize_state(this->data(state), &buffer);
        auto* result = down_cast<BinaryColumn*>(ColumnHelper::get_data_column(to));
        result->append(Slice(buffer));
    }

    void finalize_to_column(FunctionContext* ctx, ConstAggDataPtr __restrict state, Column* to) const override {
        auto& agg_state = this->data(state);
        const int64_t prev_memory = agg_state.mem_usage();
        // Spark's PercentileDigest.getPercentiles returns an empty sequence when the summary is empty
        // or the percentage array is empty, and eval maps that to NULL.
        const std::vector<double>& results = spark_percentile_finalize_values(agg_state);
        ctx->add_mem_usage(agg_state.mem_usage() - prev_memory);
        if (results.empty()) {
            to->append_default();
            return;
        }
        // The DECIMAL result carries the argument's (precision, scale), captured when the state was
        // initialized.
        const int precision = agg_state.precision;
        const int scale = agg_state.scale;
        if constexpr (!IsArrayPct) {
            spark_percentile_append_result<LT>(ColumnHelper::get_data_column(to), results[0], precision, scale,
                                              agg_state.digit_mode);
        } else {
            auto* array_column = down_cast<ArrayColumn*>(ColumnHelper::get_data_column(to));
            const bool elements_nullable = array_column->elements_column()->is_nullable();
            DatumArray result_array;
            result_array.reserve(results.size());
            for (double value : results) {
                if constexpr (lt_is_decimal<LT>) {
                    int128_t unscaled = 0;
                    if (!spark_percentile_decimal_from_double(value, precision, scale, &unscaled,
                                                              agg_state.digit_mode)) {
                        // A result column without nullable elements cannot hold Spark's per-element
                        // NULL, so it falls back to 0 like the scalar path.
                        result_array.emplace_back(elements_nullable
                                                          ? Datum()
                                                          : Datum(static_cast<RunTimeCppType<LT>>(0)));
                        continue;
                    }
                    result_array.emplace_back(Datum(static_cast<RunTimeCppType<LT>>(unscaled)));
                } else {
                    result_array.emplace_back(
                            spark_percentile_result_datum<LT>(value, precision, scale, agg_state.digit_mode));
                }
            }
            array_column->append_datum(Datum(result_array));
        }
    }

    // Streaming aggregation: one serialized single-value state per input row.
    void convert_to_serialize_format(FunctionContext* ctx, const Columns& src, size_t chunk_size,
                                     MutableColumnPtr& dst) const override {
        std::vector<double> percentages;
        bool has_metadata = false;
        double relative_error = 1.0 / 10000;
        init_metadata_from_context(ctx, &percentages, &has_metadata, &relative_error);
        const Column* values = ColumnHelper::get_data_column(src[0].get());
        // a constant child column holds a single value
        const bool constant_child = src[0]->is_constant();
        auto* result = down_cast<BinaryColumn*>(dst.get());
        std::string buffer;
        for (size_t i = 0; i < chunk_size; ++i) {
            spark_percentile_serialize_single_value(
                    percentages, has_metadata, relative_error,
                    spark_percentile_value_as_double<LT>(values, constant_child ? 0 : i), &buffer);
            result->append(Slice(buffer));
        }
    }

    std::string get_name() const override { return "spark_percentile_approx"; }

private:
    static void init_metadata(FunctionContext* ctx, const Column** columns, SparkPercentileApproxState* state,
                              size_t row_num) {
        read_percentages(columns[1], row_num, &state->percentages);
        state->metadata_ready = true;
        init_decimal_type(ctx, state);
        state->digit_mode = read_digit_mode(ctx);
        const Column* accuracy_column = ctx->get_num_args() > 2 ? columns[2] : nullptr;
        const double relative_error = read_relative_error(accuracy_column, row_num);
        state->digest = SparkQuantileSummaries(SparkQuantileSummaries::DEFAULT_COMPRESS_THRESHOLD, relative_error);
    }

    // The digit mode Decimal(double) uses: the optional constant 4th argument, Java 8-17 when it is absent.
    static DigitMode read_digit_mode(FunctionContext* ctx) {
        if (ctx->get_num_args() <= 3) {
            return DigitMode::JDK17;
        }
        ColumnPtr column = ctx->get_constant_column(3);
        DigitMode mode = DigitMode::JDK17;
        if (column != nullptr && !column->only_null()) {
            const bool known = parse_digit_mode(ColumnHelper::get_data_column(column.get())->get(0).get_int8(), &mode);
            DCHECK(known);
        }
        return mode;
    }

    // Only a DECIMAL result can overflow the declared precision; other result types keep (0, 0).
    static void init_decimal_type(FunctionContext* ctx, SparkPercentileApproxState* state) {
        if constexpr (lt_is_decimal<LT>) {
            const FunctionContext::TypeDesc* arg_type = ctx->get_arg_type(0);
            state->precision = arg_type != nullptr ? arg_type->precision : 0;
            state->scale = arg_type != nullptr ? arg_type->scale : 0;
        }
    }

    static void init_metadata_from_context(FunctionContext* ctx, std::vector<double>* percentages, bool* has_metadata,
                                           double* relative_error) {
        ColumnPtr percentage_column = ctx->get_constant_column(1);
        if (percentage_column == nullptr) {
            percentages->clear();
            *has_metadata = false;
        } else {
            read_percentages(percentage_column.get(), 0, percentages);
            *has_metadata = true;
        }
        ColumnPtr accuracy_column = ctx->get_num_args() > 2 ? ctx->get_constant_column(2) : nullptr;
        *relative_error = read_relative_error(accuracy_column.get(), 0);
    }

    static void read_percentages(const Column* column, size_t row_num, std::vector<double>* percentages) {
        const size_t row = column->is_constant() ? 0 : row_num;
        const Column* data_column = ColumnHelper::get_data_column(column);
        percentages->clear();
        if constexpr (IsArrayPct) {
            const auto* array_column = down_cast<const ArrayColumn*>(data_column);
            const auto* elements =
                    down_cast<const DoubleColumn*>(ColumnHelper::get_data_column(array_column->elements_column().get()));
            const auto offsets = array_column->offsets().immutable_data();
            const auto values = elements->immutable_data();
            percentages->assign(values.begin() + offsets[row], values.begin() + offsets[row + 1]);
        } else {
            const Datum value = data_column->get(row);
            // a NULL percentage makes every group NULL, like an empty percentage array
            if (value.is_null()) {
                percentages->clear();
            } else {
                percentages->assign(1, value.get_double());
            }
        }
    }

    static double read_relative_error(const Column* accuracy_column, size_t row_num) {
        int64_t accuracy = 10000;
        if (accuracy_column != nullptr) {
            const size_t row = accuracy_column->is_constant() ? 0 : row_num;
            accuracy = ColumnHelper::get_data_column(accuracy_column)->get(row).get_int64();
        }
        return 1.0 / static_cast<double>(accuracy);
    }
};

} // namespace starrocks
