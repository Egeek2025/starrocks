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

namespace starrocks {

// java.lang.Double.toString(double) / java.lang.Float.toString(float). Spark uses them for CAST(DOUBLE/FLOAT AS
// STRING), string concatenation and Decimal(double); the result depends only on the JVM that runs Spark:
//
//  * the format rules are the same in every JDK: NaN -> "NaN", +/-Infinity -> "Infinity"/"-Infinity",
//    +/-0 -> "0.0"/"-0.0"; 1e-3 <= |x| < 1e7 in plain notation with at least one fractional digit ("1.0",
//    "0.001"); otherwise "d.dddE<exp>" with at least one fractional digit, no '+' and no zero padding;
//  * the digits differ: JDK 8-17 use FloatingDecimal, which is not always the shortest round-trip string
//    (JDK-4511638: 1.0E23 -> "9.999999999999999E22"), JDK 19+ print the shortest one ("1.0E23").
//
// The digit mode is fixed by the FE at analysis time (a constant argument of the spark_*_to_string functions),
// so a persisted view does not change with the session. The numeric values are part of that contract.
enum class DigitMode : int8_t {
    // Java 8, 11, 17 (Spark 3.5.x): the port of jdk.internal.math.FloatingDecimal.
    JDK17 = 0,
    // Java 19+ (Spark 4.x on Java 21): the bundled Ryu's shortest digits.
    SHORTEST = 1,
};

// Accepts the TINYINT values of DigitMode; false for anything else.
bool parse_digit_mode(int64_t value, DigitMode* mode);

// Digit layer output: value = (negative ? -1 : 1) * 0.d1 d2 ... dn * 10^dec_exponent, i.e. FloatingDecimal's
// (isNegative, digits, nDigits, decExponent). Zero is the single digit '0' with dec_exponent 0.
struct JavaDecimalDigits {
    bool negative = false;
    int dec_exponent = 0;
    int n_digits = 0;
    char digits[20] = {};
};

// Digit layer. Returns false for NaN and +/-Infinity, which have no digits.
bool java_double_digits(double value, DigitMode mode, JavaDecimalDigits* out);
bool java_float_digits(float value, DigitMode mode, JavaDecimalDigits* out);

// Format layer (FloatingDecimal.BinaryToASCIIBuffer.getChars), shared by both digit modes.
size_t java_format_decimal_digits(const JavaDecimalDigits& digits, char* buffer);

// The output is at most 26 characters.
constexpr size_t JAVA_DOUBLE_TO_STRING_MAX_LENGTH = 26;

// Writes the representation into `buffer` (at least JAVA_DOUBLE_TO_STRING_MAX_LENGTH bytes, not
// NUL-terminated) and returns its length.
size_t java_double_to_chars(double value, DigitMode mode, char* buffer);
size_t java_float_to_chars(float value, DigitMode mode, char* buffer);

std::string java_double_to_string(double value, DigitMode mode = DigitMode::JDK17);
std::string java_float_to_string(float value, DigitMode mode = DigitMode::JDK17);

} // namespace starrocks
