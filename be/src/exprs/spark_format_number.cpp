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

// spark_format_number(x, d | pattern, version_mode): Spark's format_number (phase 2 batch 13,
// batch13-p0-functions.md section 2.2), which formats with one java.text.DecimalFormat (Locale.US symbols,
// RoundingMode.HALF_EVEN):
//
//  * an INT d is the pattern "#,###,###,###,###,###,##0" followed by "." and d zeros when d > 0; d < 0 is NULL;
//  * a string is applied with DecimalFormat.applyLocalizedPattern (the US symbols are the pattern characters), and
//    an empty string is the d = 0 pattern;
//  * Spark formats a BYTE/SHORT/INT/LONG with format(long), a FLOAT/DOUBLE with format(double) (a FLOAT is widened)
//    and a DECIMAL with format(BigDecimal). The FE casts the argument to BIGINT, DOUBLE or DECIMAL128(p, s).
//
// The code below is a port of the JDK 17 code paths those calls take: DecimalFormat.applyPattern (the counting of
// '#', '0', ',' and '.', the "##.##" fix-up, the Malformed checks, the affixes with quotes, '%', the per mille sign
// and a ';' negative subpattern), format(long/double/BigDecimal), DigitList.set/round/shouldRoundUp for HALF_EVEN and
// subformatNumber. The digits of a DOUBLE are the JDK 17 FloatingDecimal digits in both version modes: Java 21
// changed Double.toString but DigitList still takes FloatingDecimal's digits (measured 2026-12-13 on 17.0.17 and
// 21.0.9: 2707772172257312768.0 is "2.707772172257313E18" by Double.toString on 21 and "2,707,772,172,257,312,800"
// by DecimalFormat("#,##0") on both; 0.0005D is "0.000" by "0.000" on both). When the digit to drop is the last
// digit and a '5', the JDK decides with the exact binary value (DigitList's alreadyRounded/valueExactAsDecimal),
// which compare_binary_with_digits computes.
//
// Not supported, with an error instead of a different result: the exponent character 'E' and the currency sign. A
// DECIMAL is formatted exactly with up to kDecimalFractionDigitsLimit fraction digits; a DOUBLE or a BIGINT keeps at
// most 340 fraction digits and 309 integer digits (DecimalFormat's DOUBLE_FRACTION_DIGITS / DOUBLE_INTEGER_DIGITS).

#include <algorithm>
#include <bit>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <limits>
#include <string>
#include <string_view>
#include <utility>
#include <vector>

#include "column/column_builder.h"
#include "column/column_helper.h"
#include "column/column_viewer.h"
#include "column/const_column.h"
#include "exprs/spark_digit_mode.h"
#include "exprs/spark_number_format_functions.h"
#include "util/java_double_to_string.h"

namespace starrocks {

namespace {

constexpr const char* kFunctionName = "spark_format_number";

// DecimalFormat's limits: MAXIMUM_INTEGER_DIGITS / MAXIMUM_FRACTION_DIGITS (Integer.MAX_VALUE), and the limits of
// the double and long paths (NumberFormat's values, DOUBLE_INTEGER_DIGITS / DOUBLE_FRACTION_DIGITS).
constexpr int64_t kMaximumDigits = std::numeric_limits<int32_t>::max();
constexpr int64_t kDoubleIntegerDigits = 309;
constexpr int64_t kDoubleFractionDigits = 340;
// The dialect's own limit for a DECIMAL, which Java formats with any number of digits.
constexpr int64_t kDecimalFractionDigitsLimit = 10000;

constexpr char32_t kQuote = U'\'';
constexpr char32_t kPercent = U'%';
constexpr char32_t kPerMill = 0x2030;
constexpr char32_t kCurrencySign = 0x00A4;
constexpr char32_t kMinus = U'-';

// The decimal formats in force: DecimalFormat's fields after applyPattern.
struct DecimalFormatPattern {
    std::string positive_prefix;
    std::string positive_suffix;
    std::string negative_prefix = "-";
    std::string negative_suffix;
    int64_t min_int = 1;
    int64_t max_int = kMaximumDigits;
    int64_t min_frac = 0;
    int64_t max_frac = 0;
    bool grouping_used = true;
    int grouping_size = 3;
    int multiplier = 1;
    bool decimal_separator_always_shown = false;
};

// The pattern of an INT d: "#,###,###,###,###,###,##0" and, for d > 0, "." with d zeros.
DecimalFormatPattern integer_pattern(int64_t decimals) {
    DecimalFormatPattern pattern;
    pattern.min_frac = decimals;
    pattern.max_frac = decimals;
    return pattern;
}

std::u32string decode_utf8(const std::string& text) {
    std::u32string out;
    out.reserve(text.size());
    const auto* bytes = reinterpret_cast<const uint8_t*>(text.data());
    size_t pos = 0;
    while (pos < text.size()) {
        const uint8_t lead = bytes[pos];
        int length = 1;
        uint32_t code = lead;
        if (lead >= 0x80) {
            uint32_t minimum = 0;
            if ((lead & 0xE0) == 0xC0) {
                length = 2;
                code = lead & 0x1F;
                minimum = 0x80;
            } else if ((lead & 0xF0) == 0xE0) {
                length = 3;
                code = lead & 0x0F;
                minimum = 0x800;
            } else if ((lead & 0xF8) == 0xF0) {
                length = 4;
                code = lead & 0x07;
                minimum = 0x10000;
            } else {
                length = 0;
            }
            bool valid = length > 0 && pos + length <= text.size();
            for (int i = 1; valid && i < length; ++i) {
                const uint8_t next = bytes[pos + i];
                valid = (next & 0xC0) == 0x80;
                code = (code << 6) | (next & 0x3F);
            }
            if (!valid || code < minimum || code > 0x10FFFF || (code >= 0xD800 && code <= 0xDFFF)) {
                code = 0xFFFD;
                length = 1;
            }
        }
        out.push_back(static_cast<char32_t>(code));
        pos += length;
    }
    return out;
}

void append_utf8(char32_t code, std::string* out) {
    const auto c = static_cast<uint32_t>(code);
    if (c < 0x80) {
        out->push_back(static_cast<char>(c));
    } else if (c < 0x800) {
        out->push_back(static_cast<char>(0xC0 | (c >> 6)));
        out->push_back(static_cast<char>(0x80 | (c & 0x3F)));
    } else if (c < 0x10000) {
        out->push_back(static_cast<char>(0xE0 | (c >> 12)));
        out->push_back(static_cast<char>(0x80 | ((c >> 6) & 0x3F)));
        out->push_back(static_cast<char>(0x80 | (c & 0x3F)));
    } else {
        out->push_back(static_cast<char>(0xF0 | (c >> 18)));
        out->push_back(static_cast<char>(0x80 | ((c >> 12) & 0x3F)));
        out->push_back(static_cast<char>(0x80 | ((c >> 6) & 0x3F)));
        out->push_back(static_cast<char>(0x80 | (c & 0x3F)));
    }
}

// DecimalFormat.expandAffix with the Locale.US symbols: a quote marks a special character ("'%", "'‰", "'-") or
// a quote literal ("''").
std::string expand_affix(const std::u32string& affix) {
    std::string out;
    for (size_t i = 0; i < affix.size();) {
        char32_t c = affix[i++];
        if (c == kQuote && i < affix.size()) {
            c = affix[i++];
            // '%', the per mille sign and '-' are their own symbols in Locale.US; "''" is a quote
        }
        append_utf8(c, &out);
    }
    return out;
}

bool is_phase1_character(char32_t c) {
    return c == U'#' || c == U'0' || c == U',' || c == U'.';
}

// DecimalFormat.applyPattern(pattern, localized) for Locale.US, JDK 17. The pattern is not empty.
Status apply_pattern(const std::string& text, DecimalFormatPattern* out) {
    const std::u32string pattern = decode_utf8(text);
    const auto length = static_cast<int64_t>(pattern.size());
    auto error = [&text](const std::string& what) {
        return Status::InvalidArgument(what + " in pattern \"" + text + "\"");
    };
    DecimalFormatPattern result;
    std::u32string pos_prefix_pattern;
    std::u32string pos_suffix_pattern;
    std::u32string neg_prefix_pattern;
    std::u32string neg_suffix_pattern;
    bool got_negative = false;
    int64_t start = 0;
    for (int j = 1; j >= 0 && start < length; --j) {
        bool in_quote = false;
        std::u32string prefix;
        std::u32string suffix;
        int64_t decimal_pos = -1;
        int multiplier = 1;
        int64_t digit_left_count = 0;
        int64_t zero_digit_count = 0;
        int64_t digit_right_count = 0;
        // a Java byte: it wraps after 127 like the JDK's
        int8_t grouping_count = -1;
        int phase = 0;
        std::u32string* affix = &prefix;
        for (int64_t pos = start; pos < length; ++pos) {
            const char32_t ch = pattern[pos];
            switch (phase) {
            case 0:
            case 2:
                if (in_quote) {
                    if (ch == kQuote) {
                        if (pos + 1 < length && pattern[pos + 1] == kQuote) {
                            ++pos;
                            affix->append(U"''");
                        } else {
                            in_quote = false;
                        }
                        continue;
                    }
                } else {
                    if (is_phase1_character(ch)) {
                        phase = 1;
                        --pos;
                        continue;
                    } else if (ch == kCurrencySign) {
                        return Status::NotSupported(
                                "format_number: the currency sign is not supported in the Spark dialect, in pattern "
                                "\"" +
                                text + "\"");
                    } else if (ch == kQuote) {
                        if (pos + 1 < length && pattern[pos + 1] == kQuote) {
                            ++pos;
                            affix->append(U"''");
                        } else {
                            in_quote = true;
                        }
                        continue;
                    } else if (ch == U';') {
                        if (phase == 0 || j == 0) {
                            return error("Unquoted special character ';'");
                        }
                        start = pos + 1;
                        pos = length;
                        continue;
                    } else if (ch == kPercent || ch == kPerMill) {
                        if (multiplier != 1) {
                            return error("Too many percent/per mille characters");
                        }
                        multiplier = ch == kPercent ? 100 : 1000;
                        affix->push_back(kQuote);
                        affix->push_back(ch);
                        continue;
                    } else if (ch == kMinus) {
                        affix->push_back(kQuote);
                        affix->push_back(ch);
                        continue;
                    }
                }
                // a character within quotes or an unquoted character without a meaning
                affix->push_back(ch);
                break;
            case 1:
                if (j == 0) {
                    // the negative subpattern only gives the negative prefix and suffix
                    while (pos < length) {
                        const char32_t c = pattern[pos];
                        if (is_phase1_character(c) || c == U'E') {
                            ++pos;
                        } else {
                            --pos;
                            phase = 2;
                            affix = &suffix;
                            break;
                        }
                    }
                    continue;
                }
                if (ch == U'#') {
                    if (zero_digit_count > 0) {
                        ++digit_right_count;
                    } else {
                        ++digit_left_count;
                    }
                    if (grouping_count >= 0 && decimal_pos < 0) {
                        grouping_count = static_cast<int8_t>(grouping_count + 1);
                    }
                } else if (ch == U'0') {
                    if (digit_right_count > 0) {
                        return error("Unexpected '0'");
                    }
                    ++zero_digit_count;
                    if (grouping_count >= 0 && decimal_pos < 0) {
                        grouping_count = static_cast<int8_t>(grouping_count + 1);
                    }
                } else if (ch == U',') {
                    grouping_count = 0;
                } else if (ch == U'.') {
                    if (decimal_pos >= 0) {
                        return error("Multiple decimal separators");
                    }
                    decimal_pos = digit_left_count + zero_digit_count + digit_right_count;
                } else if (ch == U'E') {
                    return Status::NotSupported(
                            "format_number: the exponent character 'E' is not supported in the Spark dialect, in "
                            "pattern \"" +
                            text + "\"");
                } else {
                    phase = 2;
                    affix = &suffix;
                    --pos;
                    continue;
                }
                break;
            default:
                break;
            }
        }

        // "##.###" -> "#0.###", ".###" -> ".0##"
        if (zero_digit_count == 0 && digit_left_count > 0 && decimal_pos >= 0) {
            int64_t n = decimal_pos;
            if (n == 0) {
                ++n;
            }
            digit_right_count = digit_left_count - n;
            digit_left_count = n - 1;
            zero_digit_count = 1;
        }

        if ((decimal_pos < 0 && digit_right_count > 0) ||
            (decimal_pos >= 0 &&
             (decimal_pos < digit_left_count || decimal_pos > digit_left_count + zero_digit_count)) ||
            grouping_count == 0 || in_quote) {
            // the only JDK message without " in pattern": "Malformed pattern \"" + pattern + '"'
            return Status::InvalidArgument("Malformed pattern \"" + text + "\"");
        }

        if (j == 1) {
            pos_prefix_pattern = prefix;
            pos_suffix_pattern = suffix;
            neg_prefix_pattern = pos_prefix_pattern;
            neg_suffix_pattern = pos_suffix_pattern;
            const int64_t digit_total_count = digit_left_count + zero_digit_count + digit_right_count;
            const int64_t effective_decimal_pos = decimal_pos >= 0 ? decimal_pos : digit_total_count;
            result.min_int = effective_decimal_pos - digit_left_count;
            result.max_int = kMaximumDigits;
            result.max_frac = decimal_pos >= 0 ? digit_total_count - decimal_pos : 0;
            result.min_frac = decimal_pos >= 0 ? digit_left_count + zero_digit_count - decimal_pos : 0;
            result.grouping_used = grouping_count > 0;
            result.grouping_size = grouping_count > 0 ? grouping_count : 0;
            result.multiplier = multiplier;
            result.decimal_separator_always_shown = decimal_pos == 0 || decimal_pos == digit_total_count;
        } else {
            neg_prefix_pattern = prefix;
            neg_suffix_pattern = suffix;
            got_negative = true;
        }
    }

    // no negative subpattern, or the same affixes as the positive one: the minus sign before the positive prefix
    if (!got_negative || (neg_prefix_pattern == pos_prefix_pattern && neg_suffix_pattern == pos_suffix_pattern)) {
        neg_suffix_pattern = pos_suffix_pattern;
        neg_prefix_pattern = U"'-" + pos_prefix_pattern;
    }
    result.positive_prefix = expand_affix(pos_prefix_pattern);
    result.positive_suffix = expand_affix(pos_suffix_pattern);
    result.negative_prefix = expand_affix(neg_prefix_pattern);
    result.negative_suffix = expand_affix(neg_suffix_pattern);
    *out = std::move(result);
    return Status::OK();
}

// java.text.DigitList: value = 0.d1 d2 ... dn * 10^decimal_at; no digit is zero.
struct DigitList {
    std::string digits;
    int64_t decimal_at = 0;
};

// A non negative integer of 32 bit words (least significant first), for the exact comparison of a double with
// its decimal digits.
class SmallBigInt {
public:
    explicit SmallBigInt(uint64_t value) {
        while (value != 0) {
            _words.push_back(static_cast<uint32_t>(value));
            value >>= 32;
        }
    }

    void multiply_add(uint32_t factor, uint32_t addend) {
        uint64_t carry = addend;
        for (auto& word : _words) {
            const uint64_t product = static_cast<uint64_t>(word) * factor + carry;
            word = static_cast<uint32_t>(product);
            carry = product >> 32;
        }
        if (carry != 0) {
            _words.push_back(static_cast<uint32_t>(carry));
        }
    }

    void multiply_pow10(int64_t exponent) {
        while (exponent >= 9) {
            multiply_add(1000000000U, 0);
            exponent -= 9;
        }
        uint32_t factor = 1;
        while (exponent-- > 0) {
            factor *= 10;
        }
        if (factor != 1) {
            multiply_add(factor, 0);
        }
    }

    void shift_left(int64_t bits) {
        if (_words.empty() || bits <= 0) {
            return;
        }
        const auto word_shift = static_cast<size_t>(bits / 32);
        const int bit_shift = static_cast<int>(bits % 32);
        if (bit_shift != 0) {
            uint32_t carry = 0;
            for (auto& word : _words) {
                const uint32_t shifted = (word << bit_shift) | carry;
                carry = word >> (32 - bit_shift);
                word = shifted;
            }
            if (carry != 0) {
                _words.push_back(carry);
            }
        }
        _words.insert(_words.begin(), word_shift, 0U);
    }

    int compare(const SmallBigInt& other) const {
        if (_words.size() != other._words.size()) {
            return _words.size() < other._words.size() ? -1 : 1;
        }
        for (size_t i = _words.size(); i > 0; --i) {
            if (_words[i - 1] != other._words[i - 1]) {
                return _words[i - 1] < other._words[i - 1] ? -1 : 1;
            }
        }
        return 0;
    }

private:
    std::vector<uint32_t> _words;
};

// The sign of value - 0.digits * 10^decimal_at, for a finite value > 0: the comparison of mantissa * 2^exponent with
// N * 10^k (N the integer of the digits, k = decimal_at - number of digits), both scaled to integers.
int compare_binary_with_digits(double value, const std::string& digits, int64_t decimal_at) {
    const auto bits = std::bit_cast<uint64_t>(value);
    const auto biased_exponent = static_cast<int64_t>((bits >> 52) & 0x7FF);
    uint64_t mantissa = bits & ((uint64_t{1} << 52) - 1);
    int64_t binary_exponent;
    if (biased_exponent == 0) {
        binary_exponent = -1074;
    } else {
        mantissa |= uint64_t{1} << 52;
        binary_exponent = biased_exponent - 1075;
    }
    SmallBigInt left(mantissa);
    SmallBigInt right(0);
    for (const char digit : digits) {
        right.multiply_add(10, static_cast<uint32_t>(digit - '0'));
    }
    const int64_t decimal_exponent = decimal_at - static_cast<int64_t>(digits.size());
    if (binary_exponent > 0) {
        left.shift_left(binary_exponent);
    } else {
        right.shift_left(-binary_exponent);
    }
    if (decimal_exponent > 0) {
        right.multiply_pow10(decimal_exponent);
    } else {
        left.multiply_pow10(-decimal_exponent);
    }
    return left.compare(right);
}

// DigitList.shouldRoundUp for HALF_EVEN. `binary` is the double the digits come from (nullptr for the exact digits
// of a long or a BigDecimal): when the digit to drop is the last digit and a '5', the JDK rounds up iff the binary
// value is above the digits (FloatingDecimal truncated), down iff it is below (FloatingDecimal rounded up), and to
// the even neighbour iff it is exactly the tie.
bool should_round_up(const DigitList& list, size_t maximum_digits, const double* binary) {
    const std::string& digits = list.digits;
    const char digit = digits[maximum_digits];
    if (digit != '5') {
        return digit > '5';
    }
    for (size_t i = maximum_digits + 1; i < digits.size(); ++i) {
        if (digits[i] != '0') {
            return true;
        }
    }
    if (maximum_digits != digits.size() - 1) {
        // only zeros after the five: the JDK does not round up
        return false;
    }
    if (binary != nullptr) {
        const int comparison = compare_binary_with_digits(*binary, digits, list.decimal_at);
        if (comparison != 0) {
            return comparison > 0;
        }
    }
    return maximum_digits > 0 && (digits[maximum_digits - 1] - '0') % 2 != 0;
}

void strip_trailing_zeros(DigitList* list) {
    while (list->digits.size() > 1 && list->digits.back() == '0') {
        list->digits.pop_back();
    }
}

// DigitList.set(..., maximumDigits = max_frac, fixedPoint = true) after the digits are known, then round().
void round_fixed_point(DigitList* list, int64_t max_frac, const double* binary) {
    if (list->digits.empty()) {
        return;
    }
    if (-list->decimal_at > max_frac) {
        // 0.0009 to 2 fraction digits
        list->digits.clear();
        return;
    }
    if (-list->decimal_at == max_frac) {
        // 0.0009 to 3 fraction digits: a new digit one in the last place, or zero
        if (should_round_up(*list, 0, binary)) {
            list->digits = "1";
            ++list->decimal_at;
        } else {
            list->digits.clear();
        }
        return;
    }
    strip_trailing_zeros(list);
    const int64_t maximum_digits = max_frac + list->decimal_at;
    if (maximum_digits < 0 || maximum_digits >= static_cast<int64_t>(list->digits.size())) {
        return;
    }
    int64_t count = maximum_digits;
    if (should_round_up(*list, static_cast<size_t>(maximum_digits), binary)) {
        for (;;) {
            --count;
            if (count < 0) {
                // all nines: one digit 1, one place to the left
                list->digits[0] = '1';
                ++list->decimal_at;
                count = 0;
                break;
            }
            ++list->digits[count];
            if (list->digits[count] <= '9') {
                break;
            }
        }
        ++count;
    }
    list->digits.resize(static_cast<size_t>(count));
    strip_trailing_zeros(list);
}

// DecimalFormat.subformat / subformatNumber without the exponent.
void subformat(const DecimalFormatPattern& pattern, const DigitList& list, bool negative, bool is_integer,
               int64_t max_int, int64_t min_int, int64_t max_frac, int64_t min_frac, std::string* out) {
    out->append(negative ? pattern.negative_prefix : pattern.positive_prefix);
    const auto digit_count = static_cast<int64_t>(list.digits.size());
    const int64_t decimal_at = digit_count == 0 ? 0 : list.decimal_at;
    int64_t count = min_int;
    int64_t digit_index = 0;
    if (decimal_at > 0 && count < decimal_at) {
        count = decimal_at;
    }
    if (count > max_int) {
        count = max_int;
        digit_index = decimal_at - count;
    }
    const size_t size_before_integer_part = out->size();
    for (int64_t i = count - 1; i >= 0; --i) {
        if (i < decimal_at && digit_index < digit_count) {
            out->push_back(list.digits[digit_index++]);
        } else {
            out->push_back('0');
        }
        if (pattern.grouping_used && i > 0 && pattern.grouping_size != 0 && i % pattern.grouping_size == 0) {
            out->push_back(',');
        }
    }
    const bool fraction_present = min_frac > 0 || (!is_integer && digit_index < digit_count);
    if (!fraction_present && out->size() == size_before_integer_part) {
        out->push_back('0');
    }
    if (pattern.decimal_separator_always_shown || fraction_present) {
        out->push_back('.');
    }
    for (int64_t i = 0; i < max_frac; ++i) {
        if (i >= min_frac && (is_integer || digit_index >= digit_count)) {
            break;
        }
        if (-1 - i > decimal_at - 1) {
            // a zero between the decimal point and the first digit
            out->push_back('0');
            continue;
        }
        if (!is_integer && digit_index < digit_count) {
            out->push_back(list.digits[digit_index++]);
        } else {
            out->push_back('0');
        }
    }
    out->append(negative ? pattern.negative_suffix : pattern.positive_suffix);
}

std::string unsigned_digits(unsigned __int128 value) {
    if (value == 0) {
        return std::string();
    }
    char buffer[48];
    int pos = sizeof(buffer);
    while (value != 0) {
        buffer[--pos] = static_cast<char>('0' + static_cast<int>(value % 10));
        value /= 10;
    }
    return std::string(buffer + pos, sizeof(buffer) - pos);
}

// DecimalFormat.format(long): the multiplied value is exact (the JDK switches to BigInteger on overflow).
void format_long(const DecimalFormatPattern& pattern, int64_t number, std::string* out) {
    const __int128 value = static_cast<__int128>(number) * pattern.multiplier;
    const bool negative = value < 0;
    const auto magnitude = negative ? static_cast<unsigned __int128>(0) - static_cast<unsigned __int128>(value)
                                    : static_cast<unsigned __int128>(value);
    DigitList list;
    list.digits = unsigned_digits(magnitude);
    list.decimal_at = static_cast<int64_t>(list.digits.size());
    strip_trailing_zeros(&list);
    subformat(pattern, list, negative, true, std::min(pattern.max_int, kDoubleIntegerDigits),
              std::min(pattern.min_int, kDoubleIntegerDigits), std::min(pattern.max_frac, kDoubleFractionDigits),
              std::min(pattern.min_frac, kDoubleFractionDigits), out);
}

// DecimalFormat.format(double).
void format_double(const DecimalFormatPattern& pattern, double number, [[maybe_unused]] DigitMode mode,
                   std::string* out) {
    if (std::isnan(number)) {
        // DecimalFormatSymbols.getNaN() of Locale.US, without the affixes
        out->append("NaN");
        return;
    }
    // the sign is taken before the multiplier, so -0.0 is negative
    const bool negative = number < 0.0 || (number == 0.0 && std::signbit(number));
    if (pattern.multiplier != 1) {
        number *= pattern.multiplier;
    }
    if (std::isinf(number)) {
        out->append(negative ? pattern.negative_prefix : pattern.positive_prefix);
        out->append("\xE2\x88\x9E"); // DecimalFormatSymbols.getInfinity(), U+221E
        out->append(negative ? pattern.negative_suffix : pattern.positive_suffix);
        return;
    }
    if (negative) {
        number = -number;
    }
    const int64_t max_frac = std::min(pattern.max_frac, kDoubleFractionDigits);
    const int64_t min_frac = std::min(pattern.min_frac, kDoubleFractionDigits);
    DigitList list;
    if (number != 0.0) {
        JavaDecimalDigits java_digits;
        // DigitList.set(double) reads FloatingDecimal's digits on Java 17 and Java 21 alike (see the file comment)
        java_double_digits(number, DigitMode::JDK17, &java_digits);
        list.digits.assign(java_digits.digits, static_cast<size_t>(java_digits.n_digits));
        list.decimal_at = java_digits.dec_exponent;
    }
    round_fixed_point(&list, max_frac, &number);
    subformat(pattern, list, negative, false, std::min(pattern.max_int, kDoubleIntegerDigits),
              std::min(pattern.min_int, kDoubleIntegerDigits), max_frac, min_frac, out);
}

// DecimalFormat.format(BigDecimal): exact digits, the multiplier moves the decimal point.
Status format_decimal(const DecimalFormatPattern& pattern, int128_t unscaled, int scale, std::string* out) {
    if (pattern.max_frac > kDecimalFractionDigitsLimit) {
        return Status::InvalidArgument("format_number: " + std::to_string(pattern.max_frac) +
                                       " decimal places of a DECIMAL exceed the limit " +
                                       std::to_string(kDecimalFractionDigitsLimit) + " of the Spark dialect");
    }
    const bool negative = unscaled < 0;
    const auto magnitude = negative ? static_cast<unsigned __int128>(0) - static_cast<unsigned __int128>(unscaled)
                                    : static_cast<unsigned __int128>(unscaled);
    DigitList list;
    list.digits = unsigned_digits(magnitude);
    int64_t shift = 0;
    if (pattern.multiplier == 100) {
        shift = 2;
    } else if (pattern.multiplier == 1000) {
        shift = 3;
    }
    list.decimal_at = static_cast<int64_t>(list.digits.size()) - scale + shift;
    round_fixed_point(&list, pattern.max_frac, nullptr);
    subformat(pattern, list, negative, false, pattern.max_int, pattern.min_int, pattern.max_frac, pattern.min_frac,
              out);
    return Status::OK();
}

Status raise(FunctionContext* context, const Status& status) {
    if (context != nullptr) {
        context->set_error(std::string(status.message()).c_str());
    }
    return status;
}

template <LogicalType ValueType, LogicalType FormatType>
StatusOr<ColumnPtr> format_number_impl(FunctionContext* context, const Columns& columns, DigitMode mode, int scale) {
    const size_t num_rows = columns[0]->size();
    // a constant pattern or charset of an empty chunk is not checked, as Spark checks it only on a row
    const bool all_const = num_rows > 0 && columns[0]->is_constant() && columns[1]->is_constant();
    const size_t rows = all_const ? 1 : num_rows;
    ColumnViewer<ValueType> value_viewer(columns[0]);
    ColumnViewer<FormatType> format_viewer(columns[1]);
    ColumnBuilder<TYPE_VARCHAR> builder(static_cast<int32_t>(rows));
    // the pattern of the last d or pattern string, like Spark's lastDIntValue / lastDStringValue
    DecimalFormatPattern pattern;
    bool has_pattern = false;
    int64_t last_decimals = 0;
    std::string last_text;
    std::string text;
    for (size_t row = 0; row < rows; ++row) {
        if (value_viewer.is_null(row) || format_viewer.is_null(row)) {
            builder.append_null();
            continue;
        }
        if constexpr (FormatType == TYPE_INT) {
            const int64_t decimals = format_viewer.value(row);
            if (decimals < 0) {
                builder.append_null();
                continue;
            }
            if (!has_pattern || decimals != last_decimals) {
                pattern = integer_pattern(decimals);
                last_decimals = decimals;
                has_pattern = true;
            }
        } else {
            const Slice format = format_viewer.value(row);
            if (!has_pattern || last_text != std::string_view(format.data, format.size)) {
                if (format.size == 0) {
                    pattern = integer_pattern(0);
                } else {
                    Status status = apply_pattern(format.to_string(), &pattern);
                    if (!status.ok()) {
                        return raise(context, status);
                    }
                }
                last_text.assign(format.data, format.size);
                has_pattern = true;
            }
        }
        text.clear();
        if constexpr (ValueType == TYPE_BIGINT) {
            format_long(pattern, value_viewer.value(row), &text);
        } else if constexpr (ValueType == TYPE_DOUBLE) {
            format_double(pattern, value_viewer.value(row), mode, &text);
        } else if constexpr (ValueType == TYPE_FLOAT) {
            // Spark's format(x.asInstanceOf[Float]) is DecimalFormat.format(double) of the exactly widened float
            format_double(pattern, static_cast<double>(value_viewer.value(row)), mode, &text);
        } else {
            Status status = format_decimal(pattern, value_viewer.value(row), scale, &text);
            if (!status.ok()) {
                return raise(context, status);
            }
        }
        builder.append(Slice(text));
    }
    if (all_const) {
        auto one = builder.build(false);
        if (one->is_null(0)) {
            return ColumnHelper::create_const_null_column(num_rows);
        }
        return ConstColumn::create(std::move(one), num_rows);
    }
    return builder.build(false);
}

template <LogicalType ValueType>
StatusOr<ColumnPtr> dispatch_format(FunctionContext* context, const Columns& columns, LogicalType format_type,
                                    DigitMode mode, int scale) {
    if (format_type == TYPE_INT) {
        return format_number_impl<ValueType, TYPE_INT>(context, columns, mode, scale);
    }
    if (format_type == TYPE_VARCHAR) {
        return format_number_impl<ValueType, TYPE_VARCHAR>(context, columns, mode, scale);
    }
    return Status::InvalidArgument(std::string(kFunctionName) + " expects an INT or VARCHAR second argument");
}

} // namespace

StatusOr<ColumnPtr> SparkNumberFormatFunctions::format_number(FunctionContext* context, const Columns& columns) {
    if (columns.size() != 3) {
        return Status::InvalidArgument(std::string(kFunctionName) + " expects 3 arguments");
    }
    ASSIGN_OR_RETURN(const DigitMode mode, spark_version_mode(columns[2], kFunctionName));
    const TypeDescriptor* value_type = context != nullptr ? context->get_arg_type(0) : nullptr;
    const TypeDescriptor* format_type = context != nullptr ? context->get_arg_type(1) : nullptr;
    if (value_type == nullptr || format_type == nullptr) {
        return Status::InvalidArgument(std::string(kFunctionName) + " needs the argument types");
    }
    switch (value_type->type) {
    case TYPE_BIGINT:
        return dispatch_format<TYPE_BIGINT>(context, columns, format_type->type, mode, 0);
    case TYPE_DOUBLE:
        return dispatch_format<TYPE_DOUBLE>(context, columns, format_type->type, mode, 0);
    case TYPE_FLOAT:
        return dispatch_format<TYPE_FLOAT>(context, columns, format_type->type, mode, 0);
    case TYPE_DECIMAL128:
        if (value_type->scale < 0 || value_type->scale > 38) {
            return Status::InvalidArgument(std::string(kFunctionName) + " needs the scale of the DECIMAL argument");
        }
        return dispatch_format<TYPE_DECIMAL128>(context, columns, format_type->type, mode, value_type->scale);
    default:
        return Status::InvalidArgument(std::string(kFunctionName) +
                                       " expects a BIGINT, FLOAT, DOUBLE or DECIMAL128 argument");
    }
}

} // namespace starrocks
