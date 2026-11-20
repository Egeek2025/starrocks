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
#include <string>

#include "util/decimal_types.h"

namespace starrocks {

// Phase 2 batch 9 (R1, batch9-l2-l5.md section 2): the rounding modes of the Spark dialect rounding kernels
// (spark_decimal_round, spark_double_round, the four argument spark_round and spark_ceil/spark_floor). They are
// java.math.RoundingMode's HALF_UP (Spark round), HALF_EVEN (bround), CEILING and FLOOR (ceil/floor with a scale).
// The FE writes the mode as a constant TINYINT argument (SparkFunctionRewriter.ROUND_*); the values are part of that
// contract.
enum class SparkRoundingMode : int8_t {
    HALF_UP = 0,
    HALF_EVEN = 1,
    CEILING = 2,
    FLOOR = 3,
};

inline bool parse_spark_rounding_mode(int64_t value, SparkRoundingMode* mode) {
    if (value < 0 || value > 3) {
        return false;
    }
    *mode = static_cast<SparkRoundingMode>(value);
    return true;
}

// The step (-1, 0 or +1) that turns the truncated quotient of a division into the rounded one. `quotient` and
// `remainder` are the C++ truncating division of the value by `divisor` (> 0): the remainder has the sign of the
// value and |remainder| < divisor. The comparison with the half never computes 2 * |remainder|, which overflows
// int128 for a divisor of 10^38.
inline int spark_rounding_step(int128_t quotient, int128_t remainder, int128_t divisor, SparkRoundingMode mode) {
    if (remainder == 0) {
        return 0;
    }
    const bool negative = remainder < 0;
    switch (mode) {
    case SparkRoundingMode::CEILING:
        return negative ? 0 : 1;
    case SparkRoundingMode::FLOOR:
        return negative ? -1 : 0;
    default:
        break;
    }
    const int128_t magnitude = negative ? -remainder : remainder;
    const int128_t rest = divisor - magnitude;
    bool away;
    if (magnitude != rest) {
        away = magnitude > rest;
    } else {
        // exactly one half: HALF_UP goes away from zero, HALF_EVEN to the even neighbour
        away = mode == SparkRoundingMode::HALF_UP || quotient % 2 != 0;
    }
    if (!away) {
        return 0;
    }
    return negative ? -1 : 1;
}

// Rounds the unscaled `value` from `drop` more fractional digits to `drop` fewer ones: value / 10^drop rounded with
// `mode`. A drop of more than 38 digits leaves a quotient of 0 and the whole value as the remainder, which is below
// any half of 10^drop (|value| < 10^38 < 5 * 10^38), so only CEILING and FLOOR can move it.
inline int128_t spark_round_unscaled(int128_t value, int64_t drop, SparkRoundingMode mode) {
    if (drop <= 0) {
        return value;
    }
    if (drop > decimal_precision_limit<int128_t>) {
        if (value == 0) {
            return 0;
        }
        if (mode == SparkRoundingMode::CEILING) {
            return value > 0 ? 1 : 0;
        }
        if (mode == SparkRoundingMode::FLOOR) {
            return value < 0 ? -1 : 0;
        }
        return 0;
    }
    const int128_t divisor = get_scale_factor<int128_t>(static_cast<int>(drop));
    const int128_t quotient = value / divisor;
    const int128_t remainder = value % divisor;
    return quotient + spark_rounding_step(quotient, remainder, divisor, mode);
}

// Rounds the significant decimal `digits` (no leading zeros, empty means zero) of a value with `value_scale`
// fractional digits to `target_scale` fractional digits (negative: tens, hundreds, ...), `negative` being the sign of
// the value: BigDecimal.setScale(target_scale, mode) on the magnitude. Returns the significant digits of the unscaled
// result at `target_scale`, without leading zeros (empty means zero). Precondition: target_scale < value_scale (the
// caller returns the value unchanged otherwise).
inline std::string spark_round_decimal_digits(const std::string& digits, int64_t value_scale, int64_t target_scale,
                                              bool negative, SparkRoundingMode mode) {
    if (digits.empty()) {
        return digits;
    }
    const int64_t cut = value_scale - target_scale;
    const auto size = static_cast<int64_t>(digits.size());
    std::string kept;
    // the dropped part: its first digit, whether a digit after the first one is not zero, and whether it is zero
    char first_dropped = '0';
    bool rest_nonzero = false;
    if (cut > size) {
        // every significant digit is dropped, after cut - size zeros
        rest_nonzero = true;
    } else {
        kept = digits.substr(0, static_cast<size_t>(size - cut));
        first_dropped = digits[static_cast<size_t>(size - cut)];
        for (size_t i = static_cast<size_t>(size - cut) + 1; i < digits.size(); ++i) {
            if (digits[i] != '0') {
                rest_nonzero = true;
                break;
            }
        }
    }
    const bool dropped_nonzero = first_dropped != '0' || rest_nonzero;
    bool up = false;
    if (dropped_nonzero) {
        switch (mode) {
        case SparkRoundingMode::CEILING:
            up = !negative;
            break;
        case SparkRoundingMode::FLOOR:
            up = negative;
            break;
        case SparkRoundingMode::HALF_UP:
            up = first_dropped >= '5';
            break;
        case SparkRoundingMode::HALF_EVEN:
            if (first_dropped != '5') {
                up = first_dropped > '5';
            } else if (rest_nonzero) {
                up = true;
            } else {
                const char last = kept.empty() ? '0' : kept.back();
                up = (last - '0') % 2 != 0;
            }
            break;
        }
    }
    const size_t first = kept.find_first_not_of('0');
    kept = first == std::string::npos ? std::string() : kept.substr(first);
    if (up) {
        int carry = 1;
        for (size_t i = kept.size(); i > 0 && carry != 0; --i) {
            if (kept[i - 1] == '9') {
                kept[i - 1] = '0';
            } else {
                ++kept[i - 1];
                carry = 0;
            }
        }
        if (carry != 0) {
            kept.insert(kept.begin(), '1');
        }
    }
    return kept;
}

} // namespace starrocks
