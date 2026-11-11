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

// Port of OpenJDK 17 (17.0.17) java.base/jdk/internal/math/FloatingDecimal.java, the binary to ASCII half:
// getBinaryToASCIIConverter(double), getBinaryToASCIIConverter(float), BinaryToASCIIBuffer.dtoa,
// developLongDigits, roundup, estimateDecExp, insignificantDigitsForPow2 and getChars. The control flow, the
// constants and the integer widths follow the Java source statement by statement; Java's wrapping int/long
// arithmetic is reproduced with the j* helpers below (signed overflow is undefined behaviour in C++, and the
// Java code relies on it in the "m might overflow" branches).
//
// Two layers (handbook N-I8 items 5-7): the digit layer produces (sign, digits, decimal exponent) either with
// this FloatingDecimal port (DigitMode::JDK17, Java 8-17) or from the bundled Ryu (DigitMode::SHORTEST, the
// Java 19+ shortest round-trip digits), and the format layer (getChars) builds the Java string from them.
//
// FDBigInteger is replaced by a small exact unsigned big integer. dtoa only uses FDBigInteger for exact
// integer arithmetic (valueOfPow52, valueOfMulPow52, leftShift, quoRemIteration, multBy10, cmp, addAndCmp);
// the JML "ensures" clauses of those methods in FDBigInteger.java define their results as exact values, so
// any exact implementation produces the same digits. getNormalizationBias is kept bit for bit (it depends
// only on the most significant 32-bit word, which is the same in both representations).

#include "util/java_double_to_string.h"

#include <ryu/ryu.h>

#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <type_traits>

namespace starrocks {

namespace {

// ---- Java integer semantics ---------------------------------------------------------------------------

inline int32_t jadd32(int32_t a, int32_t b) {
    return static_cast<int32_t>(static_cast<uint32_t>(a) + static_cast<uint32_t>(b));
}
inline int32_t jsub32(int32_t a, int32_t b) {
    return static_cast<int32_t>(static_cast<uint32_t>(a) - static_cast<uint32_t>(b));
}
inline int32_t jmul32(int32_t a, int32_t b) {
    return static_cast<int32_t>(static_cast<uint32_t>(a) * static_cast<uint32_t>(b));
}
inline int32_t jshl32(int32_t a, int shift) {
    return static_cast<int32_t>(static_cast<uint32_t>(a) << (shift & 31));
}
inline int64_t jadd64(int64_t a, int64_t b) {
    return static_cast<int64_t>(static_cast<uint64_t>(a) + static_cast<uint64_t>(b));
}
inline int64_t jsub64(int64_t a, int64_t b) {
    return static_cast<int64_t>(static_cast<uint64_t>(a) - static_cast<uint64_t>(b));
}
inline int64_t jmul64(int64_t a, int64_t b) {
    return static_cast<int64_t>(static_cast<uint64_t>(a) * static_cast<uint64_t>(b));
}
inline int64_t jshl64(int64_t a, int shift) {
    return static_cast<int64_t>(static_cast<uint64_t>(a) << (shift & 63));
}
// Java's >>> on long
inline int64_t jushr64(int64_t a, int shift) {
    return static_cast<int64_t>(static_cast<uint64_t>(a) >> (shift & 63));
}

inline int64_t double_to_raw_long_bits(double d) {
    int64_t bits;
    std::memcpy(&bits, &d, sizeof(bits));
    return bits;
}
inline double long_bits_to_double(int64_t bits) {
    double d;
    std::memcpy(&d, &bits, sizeof(d));
    return d;
}
inline int32_t float_to_raw_int_bits(float f) {
    int32_t bits;
    std::memcpy(&bits, &f, sizeof(bits));
    return bits;
}

// Long.numberOfTrailingZeros / numberOfLeadingZeros / Integer.numberOfLeadingZeros for non-zero values.
inline int number_of_trailing_zeros(int64_t v) {
    return __builtin_ctzll(static_cast<uint64_t>(v));
}
inline int number_of_leading_zeros(int64_t v) {
    return __builtin_clzll(static_cast<uint64_t>(v));
}
inline int number_of_leading_zeros32(int32_t v) {
    return __builtin_clz(static_cast<uint32_t>(v));
}

// ---- jdk.internal.math.DoubleConsts / FloatConsts ------------------------------------------------------

constexpr int DOUBLE_SIGNIFICAND_WIDTH = 53;
constexpr int DOUBLE_EXP_BIAS = 1023;
constexpr int64_t DOUBLE_SIGN_BIT_MASK = static_cast<int64_t>(0x8000000000000000ULL);
constexpr int64_t DOUBLE_EXP_BIT_MASK = 0x7FF0000000000000LL;
constexpr int64_t DOUBLE_SIGNIF_BIT_MASK = 0x000FFFFFFFFFFFFFLL;

constexpr int FLOAT_SIGNIFICAND_WIDTH = 24;
constexpr int FLOAT_EXP_BIAS = 127;
constexpr int32_t FLOAT_SIGN_BIT_MASK = static_cast<int32_t>(0x80000000U);
constexpr int32_t FLOAT_EXP_BIT_MASK = 0x7F800000;
constexpr int32_t FLOAT_SIGNIF_BIT_MASK = 0x007FFFFF;

// ---- FloatingDecimal constants ------------------------------------------------------------------------

constexpr int EXP_SHIFT = DOUBLE_SIGNIFICAND_WIDTH - 1;
constexpr int64_t FRACT_HOB = (1LL << EXP_SHIFT);
constexpr int64_t EXP_ONE = (static_cast<int64_t>(DOUBLE_EXP_BIAS)) << EXP_SHIFT;
constexpr int MAX_SMALL_BIN_EXP = 62;
constexpr int MIN_SMALL_BIN_EXP = -(63 / 3);

constexpr int SINGLE_EXP_SHIFT = FLOAT_SIGNIFICAND_WIDTH - 1;
constexpr int32_t SINGLE_FRACT_HOB = 1 << SINGLE_EXP_SHIFT;

// FDBigInteger.SMALL_5_POW and LONG_5_POW
constexpr int32_t SMALL_5_POW[] = {1,
                                   5,
                                   5 * 5,
                                   5 * 5 * 5,
                                   5 * 5 * 5 * 5,
                                   5 * 5 * 5 * 5 * 5,
                                   5 * 5 * 5 * 5 * 5 * 5,
                                   5 * 5 * 5 * 5 * 5 * 5 * 5,
                                   5 * 5 * 5 * 5 * 5 * 5 * 5 * 5,
                                   5 * 5 * 5 * 5 * 5 * 5 * 5 * 5 * 5,
                                   5 * 5 * 5 * 5 * 5 * 5 * 5 * 5 * 5 * 5,
                                   5 * 5 * 5 * 5 * 5 * 5 * 5 * 5 * 5 * 5 * 5,
                                   5 * 5 * 5 * 5 * 5 * 5 * 5 * 5 * 5 * 5 * 5 * 5,
                                   5 * 5 * 5 * 5 * 5 * 5 * 5 * 5 * 5 * 5 * 5 * 5 * 5};
constexpr int SMALL_5_POW_LENGTH = sizeof(SMALL_5_POW) / sizeof(SMALL_5_POW[0]);

constexpr int64_t make_long_5_pow(int n) {
    int64_t v = 1;
    for (int i = 0; i < n; ++i) {
        v *= 5;
    }
    return v;
}
constexpr int64_t LONG_5_POW[] = {
        make_long_5_pow(0),  make_long_5_pow(1),  make_long_5_pow(2),  make_long_5_pow(3),  make_long_5_pow(4),
        make_long_5_pow(5),  make_long_5_pow(6),  make_long_5_pow(7),  make_long_5_pow(8),  make_long_5_pow(9),
        make_long_5_pow(10), make_long_5_pow(11), make_long_5_pow(12), make_long_5_pow(13), make_long_5_pow(14),
        make_long_5_pow(15), make_long_5_pow(16), make_long_5_pow(17), make_long_5_pow(18), make_long_5_pow(19),
        make_long_5_pow(20), make_long_5_pow(21), make_long_5_pow(22), make_long_5_pow(23), make_long_5_pow(24),
        make_long_5_pow(25), make_long_5_pow(26)};
constexpr int LONG_5_POW_LENGTH = sizeof(LONG_5_POW) / sizeof(LONG_5_POW[0]);
static_assert(LONG_5_POW_LENGTH == 27);
static_assert(LONG_5_POW[26] == 1490116119384765625LL);

// BinaryToASCIIBuffer.insignificantDigitsNumber
constexpr int INSIGNIFICANT_DIGITS_NUMBER[] = {0,  0,  0,  0,  1,  1,  1,  2,  2,  2,  3,  3,  3,  3,  4,  4,
                                               4,  5,  5,  5,  6,  6,  6,  6,  7,  7,  7,  8,  8,  8,  9,  9,
                                               9,  9,  10, 10, 10, 11, 11, 11, 12, 12, 12, 12, 13, 13, 13, 14,
                                               14, 14, 15, 15, 15, 15, 16, 16, 16, 17, 17, 17, 18, 18, 18, 19};
constexpr int INSIGNIFICANT_DIGITS_NUMBER_LENGTH =
        sizeof(INSIGNIFICANT_DIGITS_NUMBER) / sizeof(INSIGNIFICANT_DIGITS_NUMBER[0]);

// BinaryToASCIIBuffer.N_5_BITS: approximately ceil(log2(long5pow[i]))
constexpr int N_5_BITS[] = {0, 3, 5, 7, 10, 12, 14, 17, 19, 21, 24, 26, 28, 31, 33, 35, 38, 40, 42, 45, 47, 49, 52, 54,
                            56, 59, 61};
constexpr int N_5_BITS_LENGTH = sizeof(N_5_BITS) / sizeof(N_5_BITS[0]);

// ---- exact replacement of FDBigInteger -----------------------------------------------------------------

// Non-negative integer, little-endian 32-bit words, `size` words in use with data[size - 1] != 0 (size == 0
// for zero). The largest value dtoa builds is below 2^900 (5^324 * 2^(53 + 31 + 4) for subnormals and
// 5^309 * 2^... for values near Double.MAX_VALUE), so 40 words are enough.
class FDBigInteger {
public:
    static constexpr int MAX_WORDS = 40;

    // FDBigInteger.valueOfPow52: 5^p5 * 2^p2
    static FDBigInteger value_of_pow52(int p5, int p2) { return value_of_mul_pow52(1, p5, p2); }

    // FDBigInteger.valueOfMulPow52: value * 5^p5 * 2^p2, `value` is an unsigned 64-bit integer
    static FDBigInteger value_of_mul_pow52(uint64_t value, int p5, int p2) {
        FDBigInteger result;
        result._data[0] = static_cast<uint32_t>(value);
        result._data[1] = static_cast<uint32_t>(value >> 32);
        result._size = 2;
        result.trim();
        while (p5 >= SMALL_5_POW_LENGTH - 1) {
            result.mult_small(static_cast<uint32_t>(SMALL_5_POW[SMALL_5_POW_LENGTH - 1]));
            p5 -= SMALL_5_POW_LENGTH - 1;
        }
        if (p5 > 0) {
            result.mult_small(static_cast<uint32_t>(SMALL_5_POW[p5]));
        }
        result.left_shift(p2);
        return result;
    }

    // FDBigInteger.getNormalizationBias
    int get_normalization_bias() const {
        const int zeros = number_of_leading_zeros32(static_cast<int32_t>(_data[_size - 1]));
        return (zeros < 4) ? 28 + zeros : zeros - 4;
    }

    // FDBigInteger.leftShift
    void left_shift(int shift) {
        if (_size == 0 || shift == 0) {
            return;
        }
        const int word_count = shift >> 5;
        const int bit_count = shift & 0x1f;
        if (bit_count != 0) {
            uint32_t carry = 0;
            for (int i = 0; i < _size; ++i) {
                const uint32_t word = _data[i];
                _data[i] = (word << bit_count) | carry;
                carry = word >> (32 - bit_count);
            }
            if (carry != 0) {
                _data[_size++] = carry;
            }
        }
        if (word_count != 0) {
            for (int i = _size - 1; i >= 0; --i) {
                _data[i + word_count] = _data[i];
            }
            for (int i = 0; i < word_count; ++i) {
                _data[i] = 0;
            }
            _size += word_count;
        }
    }

    // FDBigInteger.quoRemIteration: q = this / S, this = 10 * (this % S); q < 10 by construction.
    int quo_rem_iteration(const FDBigInteger& s) {
        int q = 0;
        while (cmp(s) >= 0) {
            subtract(s);
            ++q;
        }
        mult_by_10();
        return q;
    }

    // FDBigInteger.multBy10
    void mult_by_10() { mult_small(10); }

    // FDBigInteger.cmp
    int cmp(const FDBigInteger& other) const {
        if (_size != other._size) {
            return _size < other._size ? -1 : 1;
        }
        for (int i = _size - 1; i >= 0; --i) {
            if (_data[i] != other._data[i]) {
                return _data[i] < other._data[i] ? -1 : 1;
            }
        }
        return 0;
    }

    // FDBigInteger.addAndCmp: compares this with x + y
    int add_and_cmp(const FDBigInteger& x, const FDBigInteger& y) const {
        FDBigInteger sum = x;
        sum.add(y);
        return cmp(sum);
    }

    bool is_zero() const { return _size == 0; }

private:
    void trim() {
        while (_size > 0 && _data[_size - 1] == 0) {
            --_size;
        }
    }

    void mult_small(uint32_t factor) {
        uint64_t carry = 0;
        for (int i = 0; i < _size; ++i) {
            const uint64_t product = static_cast<uint64_t>(_data[i]) * factor + carry;
            _data[i] = static_cast<uint32_t>(product);
            carry = product >> 32;
        }
        if (carry != 0) {
            _data[_size++] = static_cast<uint32_t>(carry);
        }
    }

    void add(const FDBigInteger& other) {
        const int n = _size > other._size ? _size : other._size;
        uint64_t carry = 0;
        for (int i = 0; i < n; ++i) {
            const uint64_t a = i < _size ? _data[i] : 0;
            const uint64_t b = i < other._size ? other._data[i] : 0;
            const uint64_t sum = a + b + carry;
            _data[i] = static_cast<uint32_t>(sum);
            carry = sum >> 32;
        }
        _size = n;
        if (carry != 0) {
            _data[_size++] = static_cast<uint32_t>(carry);
        }
    }

    // this -= other, requires this >= other
    void subtract(const FDBigInteger& other) {
        int64_t borrow = 0;
        for (int i = 0; i < _size; ++i) {
            int64_t diff = static_cast<int64_t>(_data[i]) - (i < other._size ? other._data[i] : 0) - borrow;
            borrow = diff < 0 ? 1 : 0;
            if (diff < 0) {
                diff += (1LL << 32);
            }
            _data[i] = static_cast<uint32_t>(diff);
        }
        trim();
    }

    uint32_t _data[MAX_WORDS + 2] = {};
    int _size = 0;
};

// ---- FloatingDecimal.BinaryToASCIIBuffer ---------------------------------------------------------------

class BinaryToASCIIBuffer {
public:
    // The specialized constructor of B2AC_POSITIVE_ZERO / B2AC_NEGATIVE_ZERO
    void set_zero(bool is_negative) {
        _is_negative = is_negative;
        _dec_exponent = 0;
        _digits[0] = '0';
        _first_digit_index = 0;
        _n_digits = 1;
    }

    void set_sign(bool is_negative) { _is_negative = is_negative; }

    // developLongDigits
    void develop_long_digits(int dec_exponent, int64_t lvalue, int insignificant_digits) {
        if (insignificant_digits != 0) {
            // Discard non-significant low-order bits, while rounding, up to insignificant value.
            const int64_t pow10 = jshl64(LONG_5_POW[insignificant_digits], insignificant_digits); // 10^i == 5^i * 2^i;
            const int64_t residue = lvalue % pow10;
            lvalue /= pow10;
            dec_exponent += insignificant_digits;
            if (residue >= (pow10 >> 1)) {
                // round up based on the low-order bits we're discarding
                lvalue++;
            }
        }
        int digitno = DIGITS_LENGTH - 1;
        int c;
        if (lvalue <= INT32_MAX) {
            // even easier subcase! can do int arithmetic rather than long!
            int32_t ivalue = static_cast<int32_t>(lvalue);
            c = ivalue % 10;
            ivalue /= 10;
            while (c == 0) {
                dec_exponent++;
                c = ivalue % 10;
                ivalue /= 10;
            }
            while (ivalue != 0) {
                _digits[digitno--] = static_cast<char>(c + '0');
                dec_exponent++;
                c = ivalue % 10;
                ivalue /= 10;
            }
            _digits[digitno] = static_cast<char>(c + '0');
        } else {
            // same algorithm as above (same bugs, too) but using long arithmetic.
            c = static_cast<int>(lvalue % 10L);
            lvalue /= 10L;
            while (c == 0) {
                dec_exponent++;
                c = static_cast<int>(lvalue % 10L);
                lvalue /= 10L;
            }
            while (lvalue != 0L) {
                _digits[digitno--] = static_cast<char>(c + '0');
                dec_exponent++;
                c = static_cast<int>(lvalue % 10L);
                lvalue /= 10;
            }
            _digits[digitno] = static_cast<char>(c + '0');
        }
        _dec_exponent = dec_exponent + 1;
        _first_digit_index = digitno;
        _n_digits = DIGITS_LENGTH - digitno;
    }

    // dtoa
    void dtoa(int bin_exp, int64_t fract_bits, int n_significant_bits, bool is_compatible_format) {
        // Examine number. Determine if it is an easy case, which we can do pretty trivially using
        // float/long conversion, or whether we must do real work.
        const int tail_zeros = number_of_trailing_zeros(fract_bits);

        // number of significant bits of fractBits;
        const int n_fract_bits = EXP_SHIFT + 1 - tail_zeros;

        // reset flags to default values as dtoa() does not always set these flags and a prior call to
        // dtoa() might have set them to incorrect values with respect to the current state.
        _decimal_digits_rounded_up = false;
        _exact_decimal_conversion = false;

        // number of significant bits to the right of the point.
        int n_tiny_bits = n_fract_bits - bin_exp - 1;
        if (n_tiny_bits < 0) {
            n_tiny_bits = 0;
        }
        if (bin_exp <= MAX_SMALL_BIN_EXP && bin_exp >= MIN_SMALL_BIN_EXP) {
            // Look more closely at the number to decide if, with scaling by 10^nTinyBits, the result will fit
            // in a long.
            if ((n_tiny_bits < LONG_5_POW_LENGTH) && ((n_fract_bits + N_5_BITS[n_tiny_bits]) < 64)) {
                if (n_tiny_bits == 0) {
                    int insignificant;
                    if (bin_exp > n_significant_bits) {
                        insignificant = insignificant_digits_for_pow2(bin_exp - n_significant_bits - 1);
                    } else {
                        insignificant = 0;
                    }
                    if (bin_exp >= EXP_SHIFT) {
                        fract_bits = jshl64(fract_bits, bin_exp - EXP_SHIFT);
                    } else {
                        fract_bits = jushr64(fract_bits, EXP_SHIFT - bin_exp);
                    }
                    develop_long_digits(0, fract_bits, insignificant);
                    return;
                }
                // The Java source keeps a disabled special case for nTinyBits > 0 here ("causes excess
                // digits to be printed out in the single-float case"); it is not compiled there either.
            }
        }
        // This is the hard case. We are going to compute large positive integers B and S and integer
        // decExp, s.t.
        //      d = ( B / S ) * 10^decExp
        //      1 <= B / S < 10
        int dec_exp = estimate_dec_exp(fract_bits, bin_exp);
        int b2, b5; // powers of 2 and powers of 5, respectively, in B
        int s2, s5; // powers of 2 and powers of 5, respectively, in S
        int m2, m5; // powers of 2 and powers of 5, respectively, in M

        b5 = -dec_exp > 0 ? -dec_exp : 0;
        b2 = b5 + n_tiny_bits + bin_exp;

        s5 = dec_exp > 0 ? dec_exp : 0;
        s2 = s5 + n_tiny_bits;

        m5 = b5;
        m2 = b2 - n_significant_bits;

        // the long integer fractBits contains the (nFractBits) interesting bits from the mantissa of d
        // (hidden 1 added if necessary) followed by (EXP_SHIFT+1-nFractBits) zeros. In the interest of
        // compactness, I will shift out those zeros before turning fractBits into a FDBigInteger. The
        // resulting whole number will be d * 2^(nFractBits-1-binExp).
        fract_bits = jushr64(fract_bits, tail_zeros);
        b2 -= n_fract_bits - 1;
        const int common2factor = b2 < s2 ? b2 : s2;
        b2 -= common2factor;
        s2 -= common2factor;
        m2 -= common2factor;

        // HACK!! For exact powers of two, the next smallest number is only half as far away as we think
        // (because the meaning of ULP changes at power-of-two bounds) for this reason, we hack M2. Hope
        // this works.
        if (n_fract_bits == 1) {
            m2 -= 1;
        }

        if (m2 < 0) {
            // oops. since we cannot scale M down far enough, we must scale the other values up.
            b2 -= m2;
            s2 -= m2;
            m2 = 0;
        }
        // Construct, Scale, iterate. ... So we use a symmetric test.
        int ndigit = 0;
        bool low, high;
        int64_t low_digit_difference;
        int q;

        // binary digits needed to represent B, approx.
        const int b_bits = n_fract_bits + b2 + ((b5 < N_5_BITS_LENGTH) ? N_5_BITS[b5] : (b5 * 3));

        // binary digits needed to represent 10*S, approx.
        const int ten_s_bits = s2 + 1 + (((s5 + 1) < N_5_BITS_LENGTH) ? N_5_BITS[(s5 + 1)] : ((s5 + 1) * 3));
        if (b_bits < 64 && ten_s_bits < 64) {
            if (b_bits < 32 && ten_s_bits < 32) {
                // wa-hoo! They're all ints!
                int32_t b = jshl32(jmul32(static_cast<int32_t>(fract_bits), SMALL_5_POW[b5]), b2);
                const int32_t s = jshl32(SMALL_5_POW[s5], s2);
                int32_t m = jshl32(SMALL_5_POW[m5], m2);
                const int32_t tens = jmul32(s, 10);
                // Unroll the first iteration. If our decExp estimate was too high, our first quotient will be
                // zero. In this case, we discard it and decrement decExp.
                ndigit = 0;
                q = b / s;
                b = jmul32(10, b % s);
                m = jmul32(m, 10);
                low = (b < m);
                high = (jadd32(b, m) > tens);
                if ((q == 0) && !high) {
                    // oops. Usually ignore leading zero.
                    dec_exp--;
                } else {
                    _digits[ndigit++] = static_cast<char>('0' + q);
                }
                // HACK! Java spec sez that we always have at least one digit after the . in either F- or
                // E-form output. Thus we will need more than one digit if we're using E-form
                if (!is_compatible_format || dec_exp < -3 || dec_exp >= 8) {
                    high = low = false;
                }
                while (!low && !high) {
                    q = b / s;
                    b = jmul32(10, b % s);
                    m = jmul32(m, 10);
                    if (m > 0L) {
                        low = (b < m);
                        high = (jadd32(b, m) > tens);
                    } else {
                        // hack -- m might overflow! in this case, it is certainly > b, which won't and b+m >
                        // tens, too, since that has overflowed either!
                        low = true;
                        high = true;
                    }
                    _digits[ndigit++] = static_cast<char>('0' + q);
                }
                low_digit_difference = jsub32(jshl32(b, 1), tens);
                _exact_decimal_conversion = (b == 0);
            } else {
                // still good! they're all longs!
                int64_t b = jshl64(jmul64(fract_bits, LONG_5_POW[b5]), b2);
                const int64_t s = jshl64(LONG_5_POW[s5], s2);
                int64_t m = jshl64(LONG_5_POW[m5], m2);
                const int64_t tens = jmul64(s, 10L);
                // Unroll the first iteration. If our decExp estimate was too high, our first quotient will be
                // zero. In this case, we discard it and decrement decExp.
                ndigit = 0;
                q = static_cast<int>(b / s);
                b = jmul64(10L, b % s);
                m = jmul64(m, 10L);
                low = (b < m);
                high = (jadd64(b, m) > tens);
                if ((q == 0) && !high) {
                    // oops. Usually ignore leading zero.
                    dec_exp--;
                } else {
                    _digits[ndigit++] = static_cast<char>('0' + q);
                }
                // HACK! Java spec sez that we always have at least one digit after the . in either F- or
                // E-form output. Thus we will need more than one digit if we're using E-form
                if (!is_compatible_format || dec_exp < -3 || dec_exp >= 8) {
                    high = low = false;
                }
                while (!low && !high) {
                    q = static_cast<int>(b / s);
                    b = jmul64(10, b % s);
                    m = jmul64(m, 10);
                    if (m > 0L) {
                        low = (b < m);
                        high = (jadd64(b, m) > tens);
                    } else {
                        // hack -- m might overflow! in this case, it is certainly > b, which won't and b+m >
                        // tens, too, since that has overflowed either!
                        low = true;
                        high = true;
                    }
                    _digits[ndigit++] = static_cast<char>('0' + q);
                }
                low_digit_difference = jsub64(jshl64(b, 1), tens);
                _exact_decimal_conversion = (b == 0);
            }
        } else {
            // We really must do FDBigInteger arithmetic. Fist, construct our FDBigInteger initial values.
            FDBigInteger s_val = FDBigInteger::value_of_pow52(s5, s2);
            const int shift_bias = s_val.get_normalization_bias();
            s_val.left_shift(shift_bias); // normalize so that division works better

            FDBigInteger b_val =
                    FDBigInteger::value_of_mul_pow52(static_cast<uint64_t>(fract_bits), b5, b2 + shift_bias);
            FDBigInteger m_val = FDBigInteger::value_of_pow52(m5 + 1, m2 + shift_bias + 1);

            const FDBigInteger ten_s_val = FDBigInteger::value_of_pow52(s5 + 1, s2 + shift_bias + 1); // Sval*10
            // Unroll the first iteration. If our decExp estimate was too high, our first quotient will be
            // zero. In this case, we discard it and decrement decExp.
            ndigit = 0;
            q = b_val.quo_rem_iteration(s_val);
            low = (b_val.cmp(m_val) < 0);
            high = ten_s_val.add_and_cmp(b_val, m_val) <= 0;

            if ((q == 0) && !high) {
                // oops. Usually ignore leading zero.
                dec_exp--;
            } else {
                _digits[ndigit++] = static_cast<char>('0' + q);
            }
            // HACK! Java spec sez that we always have at least one digit after the . in either F- or E-form
            // output. Thus we will need more than one digit if we're using E-form
            if (!is_compatible_format || dec_exp < -3 || dec_exp >= 8) {
                high = low = false;
            }
            while (!low && !high) {
                q = b_val.quo_rem_iteration(s_val);
                m_val.mult_by_10();
                low = (b_val.cmp(m_val) < 0);
                high = ten_s_val.add_and_cmp(b_val, m_val) <= 0;
                _digits[ndigit++] = static_cast<char>('0' + q);
            }
            if (high && low) {
                b_val.left_shift(1);
                low_digit_difference = b_val.cmp(ten_s_val);
            } else {
                low_digit_difference = 0L; // this here only for flow analysis!
            }
            _exact_decimal_conversion = b_val.is_zero();
        }
        _dec_exponent = dec_exp + 1;
        _first_digit_index = 0;
        _n_digits = ndigit;
        // Last digit gets rounded based on stopping condition.
        if (high) {
            if (low) {
                if (low_digit_difference == 0L) {
                    // it's a tie! choose based on which digits we like.
                    if ((_digits[_first_digit_index + _n_digits - 1] & 1) != 0) {
                        roundup();
                    }
                } else if (low_digit_difference > 0) {
                    roundup();
                }
            } else {
                roundup();
            }
        }
    }

    // The digits of the last dtoa()/set_zero() call: digits[firstDigitIndex, firstDigitIndex + nDigits) and
    // decExponent, which is all getChars() reads.
    void export_digits(JavaDecimalDigits* out) const {
        out->negative = _is_negative;
        out->dec_exponent = _dec_exponent;
        out->n_digits = _n_digits;
        std::memcpy(out->digits, _digits + _first_digit_index, _n_digits);
    }

private:
    static constexpr int DIGITS_LENGTH = 20; // new char[20] in the Java constructor

    // add one to the least significant digit. in the unlikely event there is a carry out, deal with it.
    // assert that this will only happen where there is only one digit, e.g. (float)1e-44 seems to do it.
    void roundup() {
        int i = (_first_digit_index + _n_digits - 1);
        int q = _digits[i];
        if (q == '9') {
            while (q == '9' && i > _first_digit_index) {
                _digits[i] = '0';
                q = _digits[--i];
            }
            if (q == '9') {
                // carryout! High-order 1, rest 0s, larger exp.
                _dec_exponent += 1;
                _digits[_first_digit_index] = '1';
                return;
            }
            // else fall through.
        }
        _digits[i] = static_cast<char>(q + 1);
        _decimal_digits_rounded_up = true;
    }

    // estimateDecExp. The two products are kept in volatile temporaries so that the compiler cannot fuse
    // them with the following additions (gnu++20 defaults to -ffp-contract=fast, and aarch64/AVX-512 builds
    // have FMA): Java evaluates every operation with IEEE binary64 rounding.
    static int estimate_dec_exp(int64_t fract_bits, int bin_exp) {
        const double d2 = long_bits_to_double(EXP_ONE | (fract_bits & DOUBLE_SIGNIF_BIT_MASK));
        volatile double scaled_mantissa = (d2 - 1.5) * 0.289529654;
        volatile double scaled_exponent = static_cast<double>(bin_exp) * 0.301029995663981;
        const double d = (scaled_mantissa + 0.176091259) + scaled_exponent;
        const int64_t d_bits = double_to_raw_long_bits(d); // can't be NaN here so use raw
        const int exponent = static_cast<int>((d_bits & DOUBLE_EXP_BIT_MASK) >> EXP_SHIFT) - DOUBLE_EXP_BIAS;
        const bool is_negative = (d_bits & DOUBLE_SIGN_BIT_MASK) != 0; // discover sign
        if (exponent >= 0 && exponent < 52) { // hot path
            const int64_t mask = DOUBLE_SIGNIF_BIT_MASK >> exponent;
            const int r = static_cast<int>(((d_bits & DOUBLE_SIGNIF_BIT_MASK) | FRACT_HOB) >> (EXP_SHIFT - exponent));
            return is_negative ? (((mask & d_bits) == 0L) ? -r : -r - 1) : r;
        } else if (exponent < 0) {
            return (((d_bits & ~DOUBLE_SIGN_BIT_MASK) == 0) ? 0 : ((is_negative) ? -1 : 0));
        } else { // if (exponent >= 52)
            return static_cast<int>(d);
        }
    }

    // insignificantDigitsForPow2(v) == insignificantDigits(1L<<v)
    static int insignificant_digits_for_pow2(int p2) {
        if (p2 > 1 && p2 < INSIGNIFICANT_DIGITS_NUMBER_LENGTH) {
            return INSIGNIFICANT_DIGITS_NUMBER[p2];
        }
        return 0;
    }

    bool _is_negative = false;
    int _dec_exponent = 0;
    int _first_digit_index = 0;
    int _n_digits = 0;
    char _digits[DIGITS_LENGTH] = {};
    // True if the dtoa() binary to decimal conversion was exact.
    bool _exact_decimal_conversion = false;
    // True if the result of the binary to decimal conversion was rounded-up at the end of the conversion
    // process, i.e. roundUp() method was called.
    bool _decimal_digits_rounded_up = false;
};

constexpr char INFINITY_REP[] = "Infinity";
constexpr char NEGATIVE_INFINITY_REP[] = "-Infinity";
constexpr char NAN_REP[] = "NaN";

size_t copy_literal(const char* literal, size_t length, char* buffer) {
    std::memcpy(buffer, literal, length);
    return length;
}

// ---- DigitMode::SHORTEST: the digits of the bundled Ryu (thirdparty/patches/ryu.patch) ----------------

// Reads the digits and the decimal exponent back from Ryu's output. The patched Ryu prints plain notation
// ("123.45", "0.000123", "120000" without ".0") for decimal exponents -4..15 (-4..7 for float) and
// "d.ddde+XX" / "de-XX" otherwise; the digits themselves are Ryu's shortest, closest round-trip digits.
// Only finite, non-zero values reach this function, so "nan"/"inf"/"0" never occur.
void parse_ryu_digits(const char* text, size_t length, JavaDecimalDigits* out) {
    const char* p = text;
    const char* end = text + length;
    out->negative = false;
    if (p != end && *p == '-') {
        out->negative = true;
        ++p;
    }
    int n = 0;
    int integer_digits = 0; // digits before the '.', leading zeros included
    int leading_zeros = 0;  // zeros before the first non-zero digit
    bool seen_point = false;
    for (; p != end && *p != 'e' && *p != 'E'; ++p) {
        if (*p == '.') {
            seen_point = true;
            continue;
        }
        if (!seen_point) {
            ++integer_digits;
        }
        if (n == 0 && *p == '0') {
            ++leading_zeros;
            continue;
        }
        out->digits[n++] = *p;
    }
    int exponent = 0;
    if (p != end) {
        ++p; // 'e'
        bool negative_exponent = false;
        if (p != end && (*p == '-' || *p == '+')) {
            negative_exponent = *p == '-';
            ++p;
        }
        for (; p != end; ++p) {
            exponent = exponent * 10 + (*p - '0');
        }
        if (negative_exponent) {
            exponent = -exponent;
        }
    }
    // Java prints no trailing zeros in the digit string (the plain "120000" form has them).
    while (n > 1 && out->digits[n - 1] == '0') {
        --n;
    }
    out->n_digits = n;
    // value = 0.d1 d2 ... * 10^dec_exponent
    out->dec_exponent = integer_digits - leading_zeros + exponent;
}

// Java 19+ (Double.toString javadoc, JDK-4511638): among the decimals that round to the value, take the
// shortest; when the shortest has a single digit, a two-digit decimal closer to the value wins
// (4.9E-324 instead of 5.0E-324, 1.4E-45 instead of 1.0E-45). Ryu returns the closest one-digit decimal, so
// only this length-2 check is added: the correctly rounded two-digit decimal is the closest one, and it is
// used when it reads back to the same value.
template <typename T>
void apply_two_digit_rule(T value, JavaDecimalDigits* out) {
    if (out->n_digits != 1) {
        return;
    }
    char text[32];
    const double magnitude = std::fabs(static_cast<double>(value));
    const int length = std::snprintf(text, sizeof(text), "%.1e", magnitude);
    if (length <= 0) {
        return;
    }
    bool round_trips;
    if constexpr (std::is_same_v<T, float>) {
        round_trips = std::strtof(text, nullptr) == std::fabs(value);
    } else {
        round_trips = std::strtod(text, nullptr) == magnitude;
    }
    if (!round_trips) {
        return;
    }
    const bool negative = out->negative;
    parse_ryu_digits(text, static_cast<size_t>(length), out);
    out->negative = negative;
}

void shortest_double_digits(double value, JavaDecimalDigits* out) {
    char text[32];
    const int length = d2s_buffered_n(value, text);
    parse_ryu_digits(text, static_cast<size_t>(length), out);
    apply_two_digit_rule(value, out);
}

void shortest_float_digits(float value, JavaDecimalDigits* out) {
    char text[32];
    const int length = f2s_buffered_n(value, text);
    parse_ryu_digits(text, static_cast<size_t>(length), out);
    apply_two_digit_rule(value, out);
}

// FloatingDecimal.BinaryToASCIIBuffer.getChars, shared by both digit modes.
size_t format_java_digits(const JavaDecimalDigits& d, char* result) {
    int i = 0;
    if (d.negative) {
        result[0] = '-';
        i = 1;
    }
    if (d.dec_exponent > 0 && d.dec_exponent < 8) {
        // print digits.digits.
        int char_length = d.n_digits < d.dec_exponent ? d.n_digits : d.dec_exponent;
        std::memcpy(result + i, d.digits, char_length);
        i += char_length;
        if (char_length < d.dec_exponent) {
            char_length = d.dec_exponent - char_length;
            std::memset(result + i, '0', char_length);
            i += char_length;
            result[i++] = '.';
            result[i++] = '0';
        } else {
            result[i++] = '.';
            if (char_length < d.n_digits) {
                const int t = d.n_digits - char_length;
                std::memcpy(result + i, d.digits + char_length, t);
                i += t;
            } else {
                result[i++] = '0';
            }
        }
    } else if (d.dec_exponent <= 0 && d.dec_exponent > -3) {
        result[i++] = '0';
        result[i++] = '.';
        if (d.dec_exponent != 0) {
            std::memset(result + i, '0', -d.dec_exponent);
            i -= d.dec_exponent;
        }
        std::memcpy(result + i, d.digits, d.n_digits);
        i += d.n_digits;
    } else {
        result[i++] = d.digits[0];
        result[i++] = '.';
        if (d.n_digits > 1) {
            std::memcpy(result + i, d.digits + 1, d.n_digits - 1);
            i += d.n_digits - 1;
        } else {
            result[i++] = '0';
        }
        result[i++] = 'E';
        int e;
        if (d.dec_exponent <= 0) {
            result[i++] = '-';
            e = -d.dec_exponent + 1;
        } else {
            e = d.dec_exponent - 1;
        }
        // decExponent has 1, 2, or 3, digits
        if (e <= 9) {
            result[i++] = static_cast<char>(e + '0');
        } else if (e <= 99) {
            result[i++] = static_cast<char>(e / 10 + '0');
            result[i++] = static_cast<char>(e % 10 + '0');
        } else {
            result[i++] = static_cast<char>(e / 100 + '0');
            e %= 100;
            result[i++] = static_cast<char>(e / 10 + '0');
            result[i++] = static_cast<char>(e % 10 + '0');
        }
    }
    return static_cast<size_t>(i);
}


} // namespace

bool parse_digit_mode(int64_t value, DigitMode* mode) {
    if (value == static_cast<int64_t>(DigitMode::JDK17) || value == static_cast<int64_t>(DigitMode::SHORTEST)) {
        *mode = static_cast<DigitMode>(value);
        return true;
    }
    return false;
}

// FloatingDecimal.getBinaryToASCIIConverter(double, isCompatibleFormat = true) for JDK17; NaN and the
// infinities have no digits.
bool java_double_digits(double d, DigitMode mode, JavaDecimalDigits* out) {
    const int64_t d_bits = double_to_raw_long_bits(d);
    const bool is_negative = (d_bits & DOUBLE_SIGN_BIT_MASK) != 0; // discover sign
    int64_t fract_bits = d_bits & DOUBLE_SIGNIF_BIT_MASK;
    int bin_exp = static_cast<int>((d_bits & DOUBLE_EXP_BIT_MASK) >> EXP_SHIFT);
    // Discover obvious special cases of NaN and Infinity.
    if (bin_exp == static_cast<int>(DOUBLE_EXP_BIT_MASK >> EXP_SHIFT)) {
        return false;
    }
    BinaryToASCIIBuffer buf;
    // Finish unpacking. Normalize denormalized numbers. Insert assumed high-order bit for normalized
    // numbers. Subtract exponent bias.
    int n_significant_bits;
    if (bin_exp == 0) {
        if (fract_bits == 0L) {
            // not a denorm, just a 0! (B2AC_POSITIVE_ZERO / B2AC_NEGATIVE_ZERO, the same in both modes)
            buf.set_zero(is_negative);
            buf.export_digits(out);
            return true;
        }
        if (mode == DigitMode::SHORTEST) {
            shortest_double_digits(d, out);
            return true;
        }
        const int leading_zeros = number_of_leading_zeros(fract_bits);
        const int shift = leading_zeros - (63 - EXP_SHIFT);
        fract_bits = jshl64(fract_bits, shift);
        bin_exp = 1 - shift;
        n_significant_bits = 64 - leading_zeros; // recall binExp is  - shift count.
    } else {
        if (mode == DigitMode::SHORTEST) {
            shortest_double_digits(d, out);
            return true;
        }
        fract_bits |= FRACT_HOB;
        n_significant_bits = EXP_SHIFT + 1;
    }
    bin_exp -= DOUBLE_EXP_BIAS;
    buf.set_sign(is_negative);
    // call the routine that actually does all the hard work.
    buf.dtoa(bin_exp, fract_bits, n_significant_bits, true);
    buf.export_digits(out);
    return true;
}

// FloatingDecimal.getBinaryToASCIIConverter(float) for JDK17.
bool java_float_digits(float f, DigitMode mode, JavaDecimalDigits* out) {
    const int32_t f_bits = float_to_raw_int_bits(f);
    const bool is_negative = (f_bits & FLOAT_SIGN_BIT_MASK) != 0;
    int32_t fract_bits = f_bits & FLOAT_SIGNIF_BIT_MASK;
    int bin_exp = (f_bits & FLOAT_EXP_BIT_MASK) >> SINGLE_EXP_SHIFT;
    // Discover obvious special cases of NaN and Infinity.
    if (bin_exp == (FLOAT_EXP_BIT_MASK >> SINGLE_EXP_SHIFT)) {
        return false;
    }
    BinaryToASCIIBuffer buf;
    int n_significant_bits;
    if (bin_exp == 0) {
        if (fract_bits == 0) {
            // not a denorm, just a 0!
            buf.set_zero(is_negative);
            buf.export_digits(out);
            return true;
        }
        if (mode == DigitMode::SHORTEST) {
            shortest_float_digits(f, out);
            return true;
        }
        const int leading_zeros = number_of_leading_zeros32(fract_bits);
        const int shift = leading_zeros - (31 - SINGLE_EXP_SHIFT);
        fract_bits = jshl32(fract_bits, shift);
        bin_exp = 1 - shift;
        n_significant_bits = 32 - leading_zeros; // recall binExp is  - shift count.
    } else {
        if (mode == DigitMode::SHORTEST) {
            shortest_float_digits(f, out);
            return true;
        }
        fract_bits |= SINGLE_FRACT_HOB;
        n_significant_bits = SINGLE_EXP_SHIFT + 1;
    }
    bin_exp -= FLOAT_EXP_BIAS;
    buf.set_sign(is_negative);
    // call the routine that actually does all the hard work.
    buf.dtoa(bin_exp, jshl64(static_cast<int64_t>(fract_bits), EXP_SHIFT - SINGLE_EXP_SHIFT), n_significant_bits,
             true);
    buf.export_digits(out);
    return true;
}

size_t java_format_decimal_digits(const JavaDecimalDigits& digits, char* buffer) {
    return format_java_digits(digits, buffer);
}

size_t java_double_to_chars(double value, DigitMode mode, char* buffer) {
    JavaDecimalDigits digits;
    if (!java_double_digits(value, mode, &digits)) {
        if (std::isnan(value)) {
            return copy_literal(NAN_REP, sizeof(NAN_REP) - 1, buffer);
        }
        return value < 0 ? copy_literal(NEGATIVE_INFINITY_REP, sizeof(NEGATIVE_INFINITY_REP) - 1, buffer)
                         : copy_literal(INFINITY_REP, sizeof(INFINITY_REP) - 1, buffer);
    }
    return format_java_digits(digits, buffer);
}

size_t java_float_to_chars(float value, DigitMode mode, char* buffer) {
    JavaDecimalDigits digits;
    if (!java_float_digits(value, mode, &digits)) {
        if (std::isnan(value)) {
            return copy_literal(NAN_REP, sizeof(NAN_REP) - 1, buffer);
        }
        return value < 0 ? copy_literal(NEGATIVE_INFINITY_REP, sizeof(NEGATIVE_INFINITY_REP) - 1, buffer)
                         : copy_literal(INFINITY_REP, sizeof(INFINITY_REP) - 1, buffer);
    }
    return format_java_digits(digits, buffer);
}

std::string java_double_to_string(double value, DigitMode mode) {
    char buffer[JAVA_DOUBLE_TO_STRING_MAX_LENGTH];
    const size_t length = java_double_to_chars(value, mode, buffer);
    return std::string(buffer, length);
}

std::string java_float_to_string(float value, DigitMode mode) {
    char buffer[JAVA_DOUBLE_TO_STRING_MAX_LENGTH];
    const size_t length = java_float_to_chars(value, mode, buffer);
    return std::string(buffer, length);
}

} // namespace starrocks
