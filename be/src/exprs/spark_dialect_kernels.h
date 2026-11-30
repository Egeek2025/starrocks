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

// Scalar kernels of the Spark dialect functions of phase 1 (spark 4.2 alignment). The file has no StarRocks
// dependency on purpose: the column plumbing lives in the callers, the arithmetic lives here, so the same bytes
// can be compiled by a plain g++ and compared with Spark itself (drafts-p1/be/harness).

#include <atomic>
#include <cmath>
#include <cstddef>
#include <cstdint>
#include <limits>
#include <type_traits>
#include <unordered_set>

namespace starrocks::spark_kernels {

// ------------------------------------------------------------------------------------------------
// CAST(TIMESTAMP AS TINYINT/SMALLINT/INT/BIGINT)
// ------------------------------------------------------------------------------------------------

// `seconds` is Math.floorDiv(epoch micros, 1000000) of the session wall clock. A DATETIME fraction is never
// negative, so it is the epoch second of the whole-second wall clock.
//
// Spark 3.5 (and 4.2 with null_on_overflow=false) keeps the low bits: long.toInt / toShort / toByte.
// Spark 4.2 returns NULL when the value does not fit the target type (Cast.castToByte & co. in non-ANSI mode).
// BIGINT is the number of seconds in both versions.
template <typename T>
inline bool timestamp_seconds_to_integral(int64_t seconds, bool null_on_overflow, T* out) {
    static_assert(std::is_integral_v<T> && std::is_signed_v<T> && sizeof(T) <= sizeof(int64_t));
    if constexpr (sizeof(T) < sizeof(int64_t)) {
        if (null_on_overflow && (seconds < std::numeric_limits<T>::min() || seconds > std::numeric_limits<T>::max())) {
            return false;
        }
    }
    // Two's complement truncation (modulo 2^N since C++20).
    *out = static_cast<T>(seconds);
    return true;
}

// ------------------------------------------------------------------------------------------------
// shiftleft / shiftright / shiftrightunsigned: java's <<, >>, >>> on int and long
// ------------------------------------------------------------------------------------------------

// The shift distance is masked with 31 (int) or 63 (long), like the JVM does. The operations are done in the
// unsigned type to stay clear of undefined behaviour for a negative left operand.
template <typename T>
inline T shift_left(T value, int32_t distance) {
    static_assert(std::is_same_v<T, int32_t> || std::is_same_v<T, int64_t>);
    using U = std::make_unsigned_t<T>;
    constexpr int32_t mask = sizeof(T) * 8 - 1;
    return static_cast<T>(static_cast<U>(value) << (distance & mask));
}

// Arithmetic shift (sign extending), the same as `value >> n` of gcc/clang/msvc and, since C++20, the standard.
template <typename T>
inline T shift_right(T value, int32_t distance) {
    static_assert(std::is_same_v<T, int32_t> || std::is_same_v<T, int64_t>);
    constexpr int32_t mask = sizeof(T) * 8 - 1;
    return static_cast<T>(value >> (distance & mask));
}

template <typename T>
inline T shift_right_unsigned(T value, int32_t distance) {
    static_assert(std::is_same_v<T, int32_t> || std::is_same_v<T, int64_t>);
    using U = std::make_unsigned_t<T>;
    constexpr int32_t mask = sizeof(T) * 8 - 1;
    return static_cast<T>(static_cast<U>(value) >> (distance & mask));
}

// ------------------------------------------------------------------------------------------------
// split(str, '', limit): UTF8String.split / splitLegacyTruncate
// ------------------------------------------------------------------------------------------------

// UTF8String.numBytesForFirstByte: the length is derived from the lead byte only. A continuation byte
// (0x80-0xBF) and the impossible lead bytes 0xF8-0xFF count as one byte.
inline size_t spark_utf8_char_length(unsigned char lead) {
    if (lead < 0xC0) return 1;
    if (lead < 0xE0) return 2;
    if (lead < 0xF0) return 3;
    if (lead < 0xF8) return 4;
    return 1;
}

// The empty regular expression: Spark does not use java.util.regex for it but cuts the string into characters.
//   * "" -> one empty token.
//   * limit <= 0 or limit > number of characters: one token per character.
//   * 0 < limit <= number of characters:
//       legacy_truncate (Spark 3.5, spark.sql.legacy.truncateForEmptyRegexSplit=true in 4.x):
//           the first `limit` characters, the rest of the string is dropped;
//       otherwise (Spark 4.2): the first limit-1 characters and the rest of the string as the last token.
// `emit(const char*, size_t)` is called for each token in order. A truncated multi byte character at the end of
// the string is clamped to the bytes that exist (the JVM would read past the array).
template <typename Emit>
inline void split_empty_regex(const char* data, size_t size, int32_t limit, bool legacy_truncate, Emit&& emit) {
    if (size == 0) {
        emit(data, static_cast<size_t>(0));
        return;
    }
    size_t num_chars = 0;
    for (size_t pos = 0; pos < size; pos += spark_utf8_char_length(static_cast<unsigned char>(data[pos]))) {
        ++num_chars;
    }
    const size_t token_count =
            (limit <= 0 || static_cast<int64_t>(limit) > static_cast<int64_t>(num_chars)) ? num_chars : limit;
    const size_t single_chars = legacy_truncate ? token_count : token_count - 1;
    size_t pos = 0;
    for (size_t i = 0; i < single_chars; ++i) {
        size_t len = spark_utf8_char_length(static_cast<unsigned char>(data[pos]));
        if (len > size - pos) {
            len = size - pos;
        }
        emit(data + pos, len);
        pos += len;
    }
    if (!legacy_truncate) {
        emit(data + pos, size - pos);
    }
}

// ------------------------------------------------------------------------------------------------
// collect_set over FLOAT / DOUBLE
// ------------------------------------------------------------------------------------------------

template <typename T>
inline uint64_t floating_bits(T value) {
    static_assert(std::is_floating_point_v<T>);
    using U = std::conditional_t<sizeof(T) == sizeof(uint64_t), uint64_t, uint32_t>;
    static_assert(sizeof(T) == sizeof(U));
    U bits;
    __builtin_memcpy(&bits, &value, sizeof(T));
    return bits;
}

// NormalizeFloatingNumbers.DOUBLE_NORMALIZER / FLOAT_NORMALIZER: -0.0 becomes 0.0 and every NaN becomes the
// canonical NaN (0x7ff8000000000000 / 0x7fc00000, Java's Double.NaN / Float.NaN).
template <typename T>
inline T normalize_floating(T value) {
    if (std::isnan(value)) {
        return std::numeric_limits<T>::quiet_NaN();
    }
    if (value == T(0)) {
        return T(0);
    }
    return value;
}

// The hash of the bit pattern of a FLOAT/DOUBLE set element: the finalizer of MurmurHash3 (fmix64). An integral
// value has all low bits of its IEEE pattern zero; phmap's hash of uint64_t is the identity and takes the probe
// position from those low bits, so such values all fell into one probe chain (sr-fork-review du-N1).
struct FloatingBitsHash {
    size_t operator()(uint64_t bits) const {
        bits ^= bits >> 33;
        bits *= 0xff51afd7ed558ccdULL;
        bits ^= bits >> 33;
        bits *= 0xc4ceb9fe1a85ec53ULL;
        bits ^= bits >> 33;
        return static_cast<size_t>(bits);
    }
};

// Marks the duplicates of collect_set over FLOAT/DOUBLE: duplicated[i] = true when row i repeats an earlier row.
//   * -0.0 and 0.0 are the same element in both Spark versions (the first one in a Spark 3.5 set, the
//     normalized 0.0 in Spark 4.2).
//   * dedup_nan = false (Spark 3.5): a NaN never equals anything, itself included, so every NaN is kept. Spark 3.5
//     collects into a scala mutable.HashSet[Any] of boxed Double and boxed NaN != NaN.
//   * dedup_nan = true (Spark 4.2): CollectSet keys float/double by the bits of the normalized value, so all NaNs
//     are one element.
// `Set` is std::unordered_set<uint64_t> or any set with insert().second; spark_collect_set uses FloatingBitsSet.
// Returns false when `cancelled` is set before the rows are all marked (checked every kCancelCheckRows rows).
template <typename T, typename Set = std::unordered_set<uint64_t>>
inline bool mark_floating_duplicates(const T* data, size_t count, bool dedup_nan, uint8_t* duplicated,
                                     const std::atomic<bool>* cancelled = nullptr) {
    constexpr size_t kCancelCheckRows = 4096;
    Set seen;
    seen.reserve(count);
    for (size_t i = 0; i < count; ++i) {
        if (cancelled != nullptr && i % kCancelCheckRows == 0 && cancelled->load(std::memory_order_relaxed)) {
            return false;
        }
        const T value = data[i];
        if (std::isnan(value)) {
            if (!dedup_nan) {
                duplicated[i] = false;
                continue;
            }
        }
        duplicated[i] = !seen.insert(floating_bits(normalize_floating(value))).second;
    }
    return true;
}

} // namespace starrocks::spark_kernels
