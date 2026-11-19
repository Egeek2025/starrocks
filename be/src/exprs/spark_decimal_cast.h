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

#include <memory>
#include <string>

#include "column/column_builder.h"
#include "common/logging.h"
#include "common/status.h"
#include "exprs/function_context.h"
#include "util/decimal_types.h"

namespace starrocks {

// Phase 2 batch 7, R4 (audit-b7-fixes.md section 9): the Spark functions whose DECIMAL result precision and scale
// the FE pins as the return type (spark_string_to_decimal, spark_decimal_add/subtract/multiply/divide) read them
// from the return type. A view or a materialized view stored by an earlier build has no pinned type in its SQL,
// so the FE resolves the registered wildcard DECIMAL128 and the return type reaches the backend as
// DECIMAL128(-1, -1). The column built from it has a negative scale, and formatting a value of it reads
// get_scale_factor(-1), outside the power table (util/decimal_types.h): the backend went down on such a query.
// The check returns an error instead.
inline Status check_spark_decimal_return_type(FunctionContext* context, const char* function) {
    const auto& type = context->get_return_type();
    const int limit = type.type == TYPE_DECIMAL32    ? decimal_precision_limit<int32_t>
                      : type.type == TYPE_DECIMAL64  ? decimal_precision_limit<int64_t>
                      : type.type == TYPE_DECIMAL256 ? decimal_precision_limit<int256_t>
                                                     : decimal_precision_limit<int128_t>;
    if (type.precision >= 1 && type.precision <= limit && type.scale >= 0 && type.scale <= type.precision) {
        return Status::OK();
    }
    const std::string message = std::string(function) + ": the result type DECIMAL(" +
                                std::to_string(type.precision) + ", " + std::to_string(type.scale) +
                                ") is not resolved. A view or materialized view created by an earlier build stores "
                                "this Spark function without its result type; recreate it";
    context->set_error(message.c_str());
    return Status::InvalidArgument(message);
}

// Shared by SparkMathFunctions::cast_decimal (the explicit numeric -> DECIMAL cast) and
// SparkStringFunctions::string_to_decimal. Both follow Spark's Decimal.changePrecision: round the value HALF_UP
// to the target scale, then check that the unscaled value fits 10^precision. Keeping one implementation is what
// makes the two functions agree on values like '99.999' at DECIMAL(4, 2) (100.00 does not fit, so it is NULL in
// LEGACY/TRY and NUMERIC_VALUE_OUT_OF_RANGE in ANSI).

// A decimal value parsed from text: the significant digits (no leading zeros, empty means zero) and the number
// of digits after the decimal point, which can be negative after an exponent (the Java form of a DOUBLE).
struct SparkDecimalText {
    bool valid = false;
    bool negative = false;
    std::string digits;
    int scale = 0;
};

// Parses the plain or scientific form produced by Java's Double.toString ("123.456", "1.0E40", "-0.0") and the
// Java BigDecimal grammar of a string cast (optional sign, one dot, optional e/E exponent). NaN/Infinity do not
// parse and are reported as invalid.
inline SparkDecimalText parse_spark_decimal_text(const std::string& text) {
    SparkDecimalText parsed;
    size_t pos = 0;
    if (pos < text.size() && (text[pos] == '-' || text[pos] == '+')) {
        parsed.negative = text[pos] == '-';
        ++pos;
    }
    std::string digits;
    int scale = 0;
    bool found_dot = false;
    bool found_digit = false;
    for (; pos < text.size(); ++pos) {
        const char c = text[pos];
        if (c >= '0' && c <= '9') {
            found_digit = true;
            digits.push_back(c);
            if (found_dot) {
                ++scale;
            }
        } else if (c == '.' && !found_dot) {
            found_dot = true;
        } else if ((c == 'e' || c == 'E') && found_digit) {
            break;
        } else {
            return parsed;
        }
    }
    if (!found_digit) {
        return parsed;
    }
    int exponent = 0;
    if (pos < text.size()) {
        ++pos; // 'e' / 'E'
        bool negative_exponent = false;
        if (pos < text.size() && (text[pos] == '-' || text[pos] == '+')) {
            negative_exponent = text[pos] == '-';
            ++pos;
        }
        if (pos == text.size()) {
            return parsed;
        }
        for (; pos < text.size(); ++pos) {
            if (text[pos] < '0' || text[pos] > '9') {
                return parsed;
            }
            // An exponent beyond this bound can only overflow a DECIMAL(38, s) or round it to zero; it is
            // rejected as malformed instead of being saturated, which is a known limit of the Spark dialect
            // casts and does not affect the exponent range of a DOUBLE.
            exponent = exponent * 10 + (text[pos] - '0');
            if (exponent > 400) {
                return parsed;
            }
        }
        if (negative_exponent) {
            exponent = -exponent;
        }
    }
    scale -= exponent;
    const size_t first = digits.find_first_not_of('0');
    parsed.digits = first == std::string::npos ? std::string() : digits.substr(first);
    parsed.scale = scale;
    parsed.valid = true;
    return parsed;
}

// Plain decimal notation of |digits| at |scale|, preserving the trailing zeros of the scale (Spark prints the
// Decimal of the source value in its message, e.g. "123.45" or "1234").
inline std::string spark_decimal_text(const std::string& digits, int scale, bool negative) {
    if (digits.empty()) {
        return "0";
    }
    std::string text;
    if (negative) {
        text.push_back('-');
    }
    if (scale <= 0) {
        text += digits;
        text.append(static_cast<size_t>(-scale), '0');
        return text;
    }
    if (static_cast<int>(digits.size()) <= scale) {
        text += "0.";
        text.append(static_cast<size_t>(scale - static_cast<int>(digits.size())), '0');
        text += digits;
        return text;
    }
    text.append(digits, 0, digits.size() - scale);
    text.push_back('.');
    text.append(digits, digits.size() - scale, scale);
    return text;
}

// Rescales the significant |digits| of an unscaled decimal from |value_scale| to |target_scale| with HALF_UP
// rounding (the mode of Spark's Decimal.changePrecision). The result has no leading zeros; empty means zero.
inline std::string rescale_spark_decimal_digits(const std::string& digits, int value_scale, int target_scale) {
    if (digits.empty()) {
        return digits;
    }
    const int shift = target_scale - value_scale;
    if (shift == 0) {
        return digits;
    }
    if (shift > 0) {
        return digits + std::string(static_cast<size_t>(shift), '0');
    }
    const size_t cut = static_cast<size_t>(-shift);
    std::string kept;
    std::string removed;
    if (digits.size() <= cut) {
        removed.assign(cut - digits.size(), '0');
        removed += digits;
    } else {
        kept = digits.substr(0, digits.size() - cut);
        removed = digits.substr(digits.size() - cut);
    }
    // HALF_UP on the magnitude: a first dropped digit >= 5 rounds away from zero.
    const bool round_up = removed[0] >= '5';
    const size_t first = kept.find_first_not_of('0');
    kept = first == std::string::npos ? std::string() : kept.substr(first);
    if (round_up) {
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

inline bool spark_decimal_digits_to_int128(const std::string& digits, bool negative, int128_t* value) {
    if (digits.size() > static_cast<size_t>(decimal_precision_limit<int128_t>)) {
        return false;
    }
    unsigned __int128 magnitude = 0;
    for (const char c : digits) {
        magnitude = magnitude * 10 + static_cast<unsigned __int128>(c - '0');
    }
    *value = negative ? -static_cast<int128_t>(magnitude) : static_cast<int128_t>(magnitude);
    return true;
}

// The DECIMAL256 counterpart, for a target wider than Spark's 38 digit maximum (a StarRocks extension). A value
// of at most 76 digits cannot overflow int256.
inline bool spark_decimal_digits_to_int256(const std::string& digits, bool negative, int256_t* value) {
    if (digits.size() > static_cast<size_t>(decimal_precision_limit<int256_t>)) {
        return false;
    }
    int256_t magnitude(0);
    for (const char c : digits) {
        magnitude = magnitude * 10 + static_cast<int>(c - '0');
    }
    *value = negative ? -magnitude : magnitude;
    return true;
}

// Builds the DECIMAL column of the concrete family (DECIMAL32/64/128/256) the FE pinned as the return type. The
// FE overrides the registered DECIMAL128 return type of the Spark dialect casts with the cast target
// DECIMAL(p, s) (DecimalV3FunctionAnalyzer) and picks the family from the precision (DECIMAL64 up to 18 digits,
// DECIMAL128 up to 38, DECIMAL256 above), so a DECIMAL128 column under a DECIMAL32/64 slot is read with the
// slot's element width; through the exchange that interleaves the two halves of every int128 and turns a
// constant expression into alternating wrong rows (a constant `cast(12.34 as decimal(10, 3))` came back as
// 12.340, 0.000, 12.340, ...). The caller checks the value against the return precision, so narrowing from
// int128 to the family is exact: |value| < 10^p and p <= 9 / 18 / 38 for the three int128 families.
class SparkDecimalColumnBuilder {
public:
    SparkDecimalColumnBuilder(LogicalType type, size_t num_rows, int precision, int scale) : _type(type) {
        switch (_type) {
        case TYPE_DECIMAL32:
            _decimal32 = std::make_unique<ColumnBuilder<TYPE_DECIMAL32>>(static_cast<int32_t>(num_rows), precision,
                                                                        scale);
            break;
        case TYPE_DECIMAL64:
            _decimal64 = std::make_unique<ColumnBuilder<TYPE_DECIMAL64>>(static_cast<int32_t>(num_rows), precision,
                                                                        scale);
            break;
        case TYPE_DECIMAL256:
            _decimal256 = std::make_unique<ColumnBuilder<TYPE_DECIMAL256>>(static_cast<int32_t>(num_rows), precision,
                                                                           scale);
            break;
        default:
            DCHECK_EQ(TYPE_DECIMAL128, _type);
            _decimal128 = std::make_unique<ColumnBuilder<TYPE_DECIMAL128>>(static_cast<int32_t>(num_rows), precision,
                                                                           scale);
            break;
        }
    }

    void append(int128_t value) {
        switch (_type) {
        case TYPE_DECIMAL32:
            _decimal32->append(static_cast<int32_t>(value));
            break;
        case TYPE_DECIMAL64:
            _decimal64->append(static_cast<int64_t>(value));
            break;
        case TYPE_DECIMAL256:
            _decimal256->append(int256_t(value));
            break;
        default:
            _decimal128->append(value);
            break;
        }
    }

    // Only the DECIMAL256 family can hold a value that does not fit int128 (see spark_decimal_digits_to_int256).
    void append(int256_t value) {
        DCHECK_EQ(TYPE_DECIMAL256, _type);
        _decimal256->append(value);
    }

    void append_null() {
        switch (_type) {
        case TYPE_DECIMAL32:
            _decimal32->append_null();
            break;
        case TYPE_DECIMAL64:
            _decimal64->append_null();
            break;
        case TYPE_DECIMAL256:
            _decimal256->append_null();
            break;
        default:
            _decimal128->append_null();
            break;
        }
    }

    ColumnPtr build(bool all_const) {
        switch (_type) {
        case TYPE_DECIMAL32:
            return _decimal32->build(all_const);
        case TYPE_DECIMAL64:
            return _decimal64->build(all_const);
        case TYPE_DECIMAL256:
            return _decimal256->build(all_const);
        default:
            return _decimal128->build(all_const);
        }
    }

private:
    LogicalType _type;
    std::unique_ptr<ColumnBuilder<TYPE_DECIMAL32>> _decimal32;
    std::unique_ptr<ColumnBuilder<TYPE_DECIMAL64>> _decimal64;
    std::unique_ptr<ColumnBuilder<TYPE_DECIMAL128>> _decimal128;
    std::unique_ptr<ColumnBuilder<TYPE_DECIMAL256>> _decimal256;
};

} // namespace starrocks
