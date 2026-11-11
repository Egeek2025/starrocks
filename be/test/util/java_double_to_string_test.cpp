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

#include "util/java_double_to_string.h"

#include <gtest/gtest.h>

#include <bit>
#include <cstdint>
#include <string>

namespace starrocks {

namespace {

// `jdk17` was printed by Double.toString / Float.toString of OpenJDK 17.0.17 (/usr/java/jdk-17.0.17, the JVM of
// the reference Spark 3.5.2) and `shortest` by OpenJDK 21.0.9 (/usr/java/jdk-21.0.9; Spark 4.2.0 on Java 21
// prints 1.0E23 and 2.707772172257313E18 the same way). The bit patterns make the input exactly the value Java
// printed. Rows marked JDK-4511638 are the Java 8-17 strings that are longer than the shortest round trip;
// rows marked "two-digit rule" are where Java 19+ prefers a closer two-digit string to Ryu's one digit.
template <typename Bits>
struct DigitCase {
    Bits bits;
    const char* jdk17;
    const char* shortest;
};

constexpr DigitCase<uint64_t> DOUBLE_CASES[] = {
        {0x0000000000000000ULL, "0.0", "0.0"},                         // 0.0
        {0x8000000000000000ULL, "-0.0", "-0.0"},                       // -0.0
        {0x7ff8000000000000ULL, "NaN", "NaN"},                         // NaN
        {0x7ff0000000000000ULL, "Infinity", "Infinity"},               // +Inf
        {0xfff0000000000000ULL, "-Infinity", "-Infinity"},             // -Inf
        {0x3ff0000000000000ULL, "1.0", "1.0"},                         // 1.0
        {0xbff0000000000000ULL, "-1.0", "-1.0"},                       // -1.0
        {0x3ff8000000000000ULL, "1.5", "1.5"},                         // 1.5
        {0x3fb999999999999aULL, "0.1", "0.1"},                         // 0.1
        {0x3fd3333333333333ULL, "0.3", "0.3"},                         // 0.3
        {0x4059000000000000ULL, "100.0", "100.0"},                     // 100.0
        {0xc05edd2f1a9fbe77ULL, "-123.456", "-123.456"},               // -123.456
        {0x419d6f3454000000ULL, "1.23456789E8", "1.23456789E8"},       // 123456789.0
        {0x43c2c9f838de0ae0ULL, "2.7077721722573128E18", "2.707772172257313E18"}, // 2707772172257312768.0
        {0x44b52d02c7e14af6ULL, "9.999999999999999E22", "1.0E23"},     // 1.0E23
        {0x3f06ce789e774eecULL, "4.35E-5", "4.35E-5"},                 // 4.35E-5
        {0x416312d000000000ULL, "1.0E7", "1.0E7"},                     // 1.0E7
        {0x416312cfe0000000ULL, "9999999.0", "9999999.0"},             // 9999999.0
        {0x416312cfffffffffULL, "9999999.999999998", "9999999.999999998"}, // 9999999.999999998
        {0x416312d000000001ULL, "1.0000000000000002E7", "1.0000000000000002E7"}, // 1.0000000000000002E7
        {0x3f50624dd2f1a9fcULL, "0.001", "0.001"},                     // 0.001
        {0x3f505e1c15097c81ULL, "9.99E-4", "9.99E-4"},                 // 9.99E-4
        {0x3f50624dd2f1a9fbULL, "9.999999999999998E-4", "9.999999999999998E-4"}, // prev(0.001)
        {0x3f60624dd2f1a9fcULL, "0.002", "0.002"},                     // 0.002
        {0x3ee4f8b588e368f1ULL, "1.0E-5", "1.0E-5"},                   // 1.0E-5
        {0x4340000000000000ULL, "9.007199254740992E15", "9.007199254740992E15"}, // 2^53
        {0x433fffffffffffffULL, "9.007199254740991E15", "9.007199254740991E15"}, // 2^53-1
        {0x4340000000000001ULL, "9.007199254740994E15", "9.007199254740994E15"}, // 2^53+2
        {0x4350000000000000ULL, "1.8014398509481984E16", "1.8014398509481984E16"}, // 2^54
        {0x43e0000000000000ULL, "9.223372036854776E18", "9.223372036854776E18"}, // 2^63
        {0x4341c37937e08000ULL, "1.0E16", "1.0E16"},                   // 1.0E16
        {0x4376345785d8a000ULL, "1.0E17", "1.0E17"},                   // 1.0E17
        {0x444b1ae4d6e2ef50ULL, "1.0E21", "1.0E21"},                   // 1.0E21
        {0x4480f0cf064dd592ULL, "1.0E22", "1.0E22"},                   // 1.0E22
        {0x0000000000000001ULL, "4.9E-324", "4.9E-324"},               // Double.MIN_VALUE
        {0x0000000000000002ULL, "1.0E-323", "9.9E-324"},               // 2*MIN_VALUE
        {0x0010000000000000ULL, "2.2250738585072014E-308", "2.2250738585072014E-308"}, // Double.MIN_NORMAL
        {0x000fffffffffffffULL, "2.225073858507201E-308", "2.225073858507201E-308"}, // prev(MIN_NORMAL)
        {0x7fefffffffffffffULL, "1.7976931348623157E308", "1.7976931348623157E308"}, // Double.MAX_VALUE
        {0xffefffffffffffffULL, "-1.7976931348623157E308", "-1.7976931348623157E308"}, // -Double.MAX_VALUE
        {0x400921fb54442d18ULL, "3.141592653589793", "3.141592653589793"}, // Math.PI
        {0x4005bf0a8b145769ULL, "2.718281828459045", "2.718281828459045"}, // Math.E
        {0x7e37e43c8800759cULL, "1.0E300", "1.0E300"},                 // 1.0E300
        {0x01a56e1fc2f8f359ULL, "1.0E-300", "1.0E-300"},               // 1.0E-300
        {0x447c7e83209e90b2ULL, "8.409999999999999E21", "8.41E21"},    // 8.41E21
        {0x44a52d02c7e14af6ULL, "4.9999999999999996E22", "5.0E22"},    // 5.0E22
        {0x7be0000000000000ULL, "4.8726570056999995E288", "4.8726570057E288"}, // 4.8726570057E288
        {0x438f67ea69ed3795ULL, "2.82879384806159008E17", "2.82879384806159E17"}, // 2.82879384806159E17
        {0x43b340e8548b0adbULL, "1.38736413503775411E18", "1.387364135037754E18"}, // 1.387364135037754E18
        {0x43802fe738bf80c5ULL, "1.45800632428664992E17", "1.45800632428665E17"}, // 1.45800632428665E17
        {0x4376345785d89fffULL, "9.9999999999999984E16", "9.999999999999998E16"}, // 9.999999999999998E16
        {0x0360000000000000ULL, "2.0041683600089728E-292", "2.004168360008973E-292"}, // 2.004168360008973E-292
        {0x000000000000000aULL, "4.9E-323", "4.9E-323"},               // 10 * Double.MIN_VALUE
        {0x0000000000000014ULL, "1.0E-322", "9.9E-323"},               // 20 * Double.MIN_VALUE (two-digit rule)
};

constexpr DigitCase<uint32_t> FLOAT_CASES[] = {
        {0x00000000U, "0.0", "0.0"},                       // 0.0f
        {0x80000000U, "-0.0", "-0.0"},                     // -0.0f
        {0x7fc00000U, "NaN", "NaN"},                       // NaN
        {0x7f800000U, "Infinity", "Infinity"},             // +Inf
        {0xff800000U, "-Infinity", "-Infinity"},           // -Inf
        {0x3dcccccdU, "0.1", "0.1"},                       // 0.1f
        {0x501502f9U, "1.0E10", "1.0E10"},                 // 1.0E10f
        {0x3f800000U, "1.0", "1.0"},                       // 1.0f
        {0x4b189680U, "1.0E7", "1.0E7"},                   // 1.0E7f
        {0x4b18967fU, "9999999.0", "9999999.0"},           // 9999999.0f
        {0x3a83126fU, "0.001", "0.001"},                   // 0.001f
        {0x3a82f0e1U, "9.99E-4", "9.99E-4"},               // 9.99E-4f
        {0x7f7fffffU, "3.4028235E38", "3.4028235E38"},     // Float.MAX_VALUE
        {0x00000001U, "1.4E-45", "1.4E-45"},               // Float.MIN_VALUE
        {0x00800000U, "1.17549435E-38", "1.1754944E-38"},  // Float.MIN_NORMAL
        {0x4b800000U, "1.6777216E7", "1.6777216E7"},       // 16777216f
        {0x4b800000U, "1.6777216E7", "1.6777216E7"},       // 16777217f->
        {0x3e99999aU, "0.3", "0.3"},                       // 0.3f
        {0x47f12065U, "123456.79", "123456.79"},           // 123456.79f
        {0x2edbe6ffU, "1.0E-10", "1.0E-10"},               // 1.0E-10f
        {0xc0200000U, "-2.5", "-2.5"},                     // -2.5f
        {0x40555555U, "3.3333333", "3.3333333"},           // 3.3333333f
        {0x5068f0d5U, "1.56323891E10", "1.5632389E10"},    // JDK-4511638 float
        {0x58954c3fU, "1.31323766E15", "1.3132377E15"},    // JDK-4511638 float
        {0x4d077be6U, "1.42065248E8", "1.4206525E8"},      // JDK-4511638 float
        {0x5562f053U, "1.55951133E13", "1.5595113E13"},    // JDK-4511638 float
        {0x00000002U, "2.8E-45", "2.8E-45"},               // 2 * Float.MIN_VALUE (two-digit rule)
        {0x00000007U, "9.8E-45", "9.8E-45"},               // 7 * Float.MIN_VALUE (two-digit rule)
};

} // namespace

TEST(JavaDoubleToStringTest, doubleMatchesJdk17) {
    for (const auto& c : DOUBLE_CASES) {
        EXPECT_EQ(std::string(c.jdk17), java_double_to_string(std::bit_cast<double>(c.bits), DigitMode::JDK17))
                << std::hex << c.bits;
    }
}

TEST(JavaDoubleToStringTest, doubleMatchesJdk21Shortest) {
    for (const auto& c : DOUBLE_CASES) {
        EXPECT_EQ(std::string(c.shortest), java_double_to_string(std::bit_cast<double>(c.bits), DigitMode::SHORTEST))
                << std::hex << c.bits;
    }
}

TEST(JavaDoubleToStringTest, floatMatchesJdk17) {
    for (const auto& c : FLOAT_CASES) {
        EXPECT_EQ(std::string(c.jdk17), java_float_to_string(std::bit_cast<float>(c.bits), DigitMode::JDK17))
                << std::hex << c.bits;
    }
}

TEST(JavaDoubleToStringTest, floatMatchesJdk21Shortest) {
    for (const auto& c : FLOAT_CASES) {
        EXPECT_EQ(std::string(c.shortest), java_float_to_string(std::bit_cast<float>(c.bits), DigitMode::SHORTEST))
                << std::hex << c.bits;
    }
}

// The reproduction of handbook N-I8: Spark 3.5.2 on Java 17.0.17 and Spark 4.2.0 on Java 21.
TEST(JavaDoubleToStringTest, sparkCastExamples) {
    EXPECT_EQ("1.0", java_double_to_string(1.0, DigitMode::JDK17));
    EXPECT_EQ("1.23456789E8", java_double_to_string(123456789.0, DigitMode::JDK17));
    EXPECT_EQ("2.7077721722573128E18", java_double_to_string(2707772172257312768.0, DigitMode::JDK17));
    EXPECT_EQ("9.999999999999999E22", java_double_to_string(1.0E23, DigitMode::JDK17));
    EXPECT_EQ("4.35E-5", java_double_to_string(4.35E-5, DigitMode::JDK17));
    EXPECT_EQ("1.5", java_double_to_string(1.5, DigitMode::JDK17));
    EXPECT_EQ("2.707772172257313E18", java_double_to_string(2707772172257312768.0, DigitMode::SHORTEST));
    EXPECT_EQ("1.0E23", java_double_to_string(1.0E23, DigitMode::SHORTEST));
}

// The digit layer is what percentile_approx's Decimal(double) reads; the format layer only arranges it.
TEST(JavaDoubleToStringTest, digitLayerExposesFloatingDecimalFields) {
    JavaDecimalDigits digits;
    ASSERT_TRUE(java_double_digits(-4.35E-5, DigitMode::JDK17, &digits));
    EXPECT_TRUE(digits.negative);
    EXPECT_EQ(-4, digits.dec_exponent); // 0.435 * 10^-4
    EXPECT_EQ("435", std::string(digits.digits, digits.n_digits));
    char buffer[JAVA_DOUBLE_TO_STRING_MAX_LENGTH];
    EXPECT_EQ("-4.35E-5", std::string(buffer, java_format_decimal_digits(digits, buffer)));

    ASSERT_TRUE(java_double_digits(120000.0, DigitMode::SHORTEST, &digits));
    EXPECT_EQ(6, digits.dec_exponent);
    EXPECT_EQ("12", std::string(digits.digits, digits.n_digits));

    EXPECT_FALSE(java_double_digits(std::bit_cast<double>(0x7ff8000000000000ULL), DigitMode::JDK17, &digits));
    EXPECT_FALSE(java_float_digits(std::bit_cast<float>(0xff800000U), DigitMode::SHORTEST, &digits));
}

TEST(JavaDoubleToStringTest, digitModeValuesAreTheFeContract) {
    DigitMode mode;
    ASSERT_TRUE(parse_digit_mode(0, &mode));
    EXPECT_TRUE(mode == DigitMode::JDK17);
    ASSERT_TRUE(parse_digit_mode(1, &mode));
    EXPECT_TRUE(mode == DigitMode::SHORTEST);
    EXPECT_FALSE(parse_digit_mode(2, &mode));
    EXPECT_FALSE(parse_digit_mode(-1, &mode));
}

TEST(JavaDoubleToStringTest, charsApiWritesWithoutTerminator) {
    char buffer[JAVA_DOUBLE_TO_STRING_MAX_LENGTH];
    const size_t length = java_double_to_chars(-1.7976931348623157E308, DigitMode::JDK17, buffer);
    EXPECT_EQ(std::string("-1.7976931348623157E308"), std::string(buffer, length));
    EXPECT_LE(length, JAVA_DOUBLE_TO_STRING_MAX_LENGTH);
}

} // namespace starrocks
