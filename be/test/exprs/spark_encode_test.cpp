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

// spark_encode (phase 2 batch 13, batch13-p0-functions.md 2.3). Unless a test says otherwise, the expected bytes and
// errors are the measured outputs (hex(encode(...))) of tools/spark-compat/diff/probes/p0_functions.sql on Spark 3.5.2
// (mode 0) and 4.2.0 (mode 1), ansi=false, in
// handbook/plans/active/2026-11-12-spark42-alignment/research/evidence-p0/spark-{3.5.2,4.2.0}-LEGACY.txt; the probe
// name is given at each case.

#include <gtest/gtest.h>

#include <memory>
#include <optional>
#include <string>
#include <utility>
#include <vector>

#include "column/column_builder.h"
#include "column/column_helper.h"
#include "column/const_column.h"
#include "exprs/function_context.h"
#include "exprs/spark_string_functions.h"

namespace starrocks {

namespace {

constexpr int kSpark35 = 0;
constexpr int kSpark42 = 1;

using Rows = std::vector<std::optional<std::string>>;

const char* const kChinese = "\xE4\xB8\xAD";        // U+4E2D
const char* const kEAcute = "\xC3\xA9";             // U+00E9
const char* const kGrinningFace = "\xF0\x9F\x98\x80"; // U+1F600, a supplementary character

ColumnPtr strings(const std::vector<std::optional<std::string>>& values) {
    ColumnBuilder<TYPE_VARCHAR> builder(static_cast<int32_t>(values.size()));
    for (const auto& value : values) {
        if (value.has_value()) {
            builder.append(Slice(*value));
        } else {
            builder.append_null();
        }
    }
    return builder.build(false);
}

std::string hex(const Slice& bytes) {
    static constexpr char kDigits[] = "0123456789ABCDEF";
    std::string out;
    for (size_t i = 0; i < bytes.size; ++i) {
        const auto byte = static_cast<unsigned char>(bytes.data[i]);
        out.push_back(kDigits[byte >> 4]);
        out.push_back(kDigits[byte & 0xF]);
    }
    return out;
}

Rows hex_rows(const ColumnPtr& column) {
    Rows out;
    for (size_t i = 0; i < column->size(); ++i) {
        if (column->is_null(i)) {
            out.emplace_back(std::nullopt);
        } else {
            out.emplace_back(hex(column->get(i).get_slice()));
        }
    }
    return out;
}

StatusOr<ColumnPtr> encode(const ColumnPtr& texts, const ColumnPtr& charsets, int mode) {
    std::unique_ptr<FunctionContext> ctx(FunctionContext::create_test_context(
            std::vector<FunctionContext::TypeDesc>{TypeDescriptor::create_varchar_type(65533),
                                                   TypeDescriptor::create_varchar_type(65533),
                                                   TypeDescriptor(TYPE_TINYINT)},
            TypeDescriptor::create_varbinary_type(65533)));
    Columns columns{texts, charsets,
                    ColumnHelper::create_const_column<TYPE_TINYINT>(static_cast<int8_t>(mode), texts->size())};
    return SparkStringFunctions::encode(ctx.get(), columns);
}

// One string, one charset.
StatusOr<std::string> encode_one(const std::string& text, const std::string& charset, int mode) {
    ASSIGN_OR_RETURN(auto column, encode(strings({text}), strings({charset}), mode));
    return hex(column->get(0).get_slice());
}

void expect_hex(const std::string& text, const std::string& charset, int mode, const std::string& expected) {
    auto result = encode_one(text, charset, mode);
    ASSERT_TRUE(result.ok()) << charset << " (mode " << mode << "): " << result.status();
    EXPECT_EQ(expected, result.value()) << charset << " (mode " << mode << ")";
}

void expect_error(const std::string& text, const std::string& charset, int mode, const std::string& message) {
    auto result = encode_one(text, charset, mode);
    ASSERT_FALSE(result.ok()) << charset << " (mode " << mode << ") gave " << result.value();
    EXPECT_NE(std::string::npos, result.status().message().find(message)) << result.status();
}

} // namespace

// p0_encode_utf8: the 3.5 names are case-insensitive Java names and aliases; 4.2 refuses the alias utf8.
TEST(SparkEncodeTest, utf8) {
    const std::string text = std::string("abc") + kChinese;
    for (int mode : {kSpark35, kSpark42}) {
        expect_hex(text, "utf-8", mode, "616263E4B8AD");
        expect_hex(text, "UTF-8", mode, "616263E4B8AD");
    }
    expect_hex(text, "utf8", kSpark35, "616263E4B8AD");
    expect_error(text, "utf8", kSpark42,
                 "[INVALID_PARAMETER_VALUE.CHARSET] The value of parameter(s) `charset` in `encode` is invalid: "
                 "expects one of the iso-8859-1, us-ascii, utf-16, utf-16be, utf-16le, utf-32, utf-8, but got utf8.");
}

// p0_encode_latin1 and p0_encode_unmappable: 3.5 replaces an unmappable character with '?', 4.2 raises.
TEST(SparkEncodeTest, singleByteCharsets) {
    const std::string text = std::string("a") + kEAcute;
    expect_hex(text, "ISO-8859-1", kSpark35, "61E9");
    expect_hex(text, "ISO-8859-1", kSpark42, "61E9");
    expect_hex(text, "US-ASCII", kSpark35, "613F");
    expect_error(text, "US-ASCII", kSpark42,
                 "[MALFORMED_CHARACTER_CODING] Invalid value found when performing `encode` with US-ASCII");
    expect_hex(kChinese, "US-ASCII", kSpark35, "3F");
    expect_hex(kChinese, "ISO-8859-1", kSpark35, "3F");
    expect_error(kChinese, "us-ascii", kSpark42, "with US-ASCII");
    expect_error(kChinese, "iso-8859-1", kSpark42,
                 "[MALFORMED_CHARACTER_CODING] Invalid value found when performing `encode` with ISO-8859-1");
}

// p0_encode_utf16: UTF-16 is FE FF and big endian units, UTF-32 big endian without a mark.
TEST(SparkEncodeTest, unicodeCharsets) {
    const std::string text = std::string("a") + kChinese;
    for (int mode : {kSpark35, kSpark42}) {
        expect_hex(text, "UTF-16", mode, "FEFF00614E2D");
        expect_hex(text, "UTF-16BE", mode, "00614E2D");
        expect_hex(text, "UTF-16LE", mode, "61002D4E");
        expect_hex(text, "UTF-32", mode, "0000006100004E2D");
    }
}

// Not measured, the Java encoders: a supplementary character is a surrogate pair in UTF-16 and one '?' in US-ASCII.
TEST(SparkEncodeTest, supplementaryCharacters) {
    expect_hex(kGrinningFace, "UTF-16BE", kSpark42, "D83DDE00");
    expect_hex(kGrinningFace, "UTF-16LE", kSpark35, "3DD800DE");
    expect_hex(kGrinningFace, "UTF-16", kSpark35, "FEFFD83DDE00");
    expect_hex(kGrinningFace, "UTF-32", kSpark42, "0001F600");
    expect_hex(std::string("x") + kGrinningFace + "y", "US-ASCII", kSpark35, "783F79");
    expect_hex(kGrinningFace, "UTF-8", kSpark42, "F09F9880");
}

// Not measured: the Java aliases (JDK 17 sun.nio.cs) are 3.5 names only.
TEST(SparkEncodeTest, javaAliases) {
    const std::string text = std::string("a") + kChinese;
    expect_hex(text, "latin1", kSpark35, "613F");
    expect_hex(text, "ISO8859_1", kSpark35, "613F");
    expect_hex(text, "ascii", kSpark35, "613F");
    expect_hex(text, "utf16", kSpark35, "FEFF00614E2D");
    expect_hex(text, "UnicodeBigUnmarked", kSpark35, "00614E2D");
    expect_hex(text, "UnicodeLittleUnmarked", kSpark35, "61002D4E");
    expect_hex(text, "UTF_32", kSpark35, "0000006100004E2D");
    for (const std::string& alias : {"latin1", "ascii", "utf16", "UnicodeBigUnmarked", "UTF_32"}) {
        expect_error(text, alias, kSpark42, "[INVALID_PARAMETER_VALUE.CHARSET]");
    }
}

// p0_encode_other and p0_encode_bad_charset: 3.5 encodes GBK (D6D0) and fails on an unknown name; the dialect has
// only the seven charsets and refuses the others in both versions (the GBK difference is accepted, 3.5 only).
TEST(SparkEncodeTest, otherCharsetsAreRefused) {
    expect_error(kChinese, "GBK", kSpark35, "is not supported in the Spark dialect");
    expect_error("a", "no-such-charset", kSpark35, "is not supported in the Spark dialect");
    expect_error(kChinese, "GBK", kSpark42,
                 "[INVALID_PARAMETER_VALUE.CHARSET] The value of parameter(s) `charset` in `encode` is invalid: "
                 "expects one of the iso-8859-1, us-ascii, utf-16, utf-16be, utf-16le, utf-32, utf-8, but got GBK.");
    expect_error("a", "no-such-charset", kSpark42, "but got no-such-charset.");
    // UnicodeLittle is UTF-16LE with a byte order mark in Java, not one of the seven
    expect_error("a", "UnicodeLittle", kSpark35, "is not supported in the Spark dialect");
}

// An empty chunk with a constant unsupported charset is an empty result, not an error: Spark checks a row.
TEST(SparkEncodeTest, emptyChunkWithAConstantBadCharset) {
    for (int mode : {kSpark35, kSpark42}) {
        auto result = encode(ColumnHelper::create_const_column<TYPE_VARCHAR>(Slice("a"), 0),
                             ColumnHelper::create_const_column<TYPE_VARCHAR>(Slice("GBK"), 0), mode);
        ASSERT_TRUE(result.ok()) << result.status();
        EXPECT_EQ(0, result.value()->size());
    }
}

// p0_encode_null, p0_encode_empty: a NULL argument is NULL; an empty string is empty in every charset (no mark).
TEST(SparkEncodeTest, nullAndEmpty) {
    for (int mode : {kSpark35, kSpark42}) {
        auto result = encode(strings({std::nullopt, "a", ""}), strings({"utf-8", std::nullopt, "UTF-16"}), mode);
        ASSERT_TRUE(result.ok()) << result.status();
        EXPECT_EQ((Rows{std::nullopt, std::nullopt, ""}), hex_rows(result.value()));
        expect_hex("", "utf-8", mode, "");
        expect_hex("", "UTF-32", mode, "");
    }
    // a NULL string with an unknown charset: NULL, the charset of a NULL row is not looked at
    auto null_text = encode(strings({std::nullopt}), strings({"GBK"}), kSpark42);
    ASSERT_TRUE(null_text.ok()) << null_text.status();
    EXPECT_EQ((Rows{std::nullopt}), hex_rows(null_text.value()));
}

// p0_encode_column: encode(s, 'utf-8') of diff_t rows 1-5; the charset may also change per row.
TEST(SparkEncodeTest, columnRowsAndPerRowCharsets) {
    auto texts = strings({"", std::nullopt, "a-b-c", "-a-", "a--b"});
    auto result = encode(texts, ColumnHelper::create_const_column<TYPE_VARCHAR>(Slice("utf-8"), 5), kSpark35);
    ASSERT_TRUE(result.ok()) << result.status();
    EXPECT_EQ((Rows{"", std::nullopt, "612D622D63", "2D612D", "612D2D62"}), hex_rows(result.value()));

    const std::string text = std::string("a") + kChinese;
    auto per_row = encode(strings({text, text, text}), strings({"UTF-16BE", "utf-8", "UTF-16BE"}), kSpark42);
    ASSERT_TRUE(per_row.ok()) << per_row.status();
    EXPECT_EQ((Rows{"00614E2D", "61E4B8AD", "00614E2D"}), hex_rows(per_row.value()));
}

// Constant arguments give a constant result; the version mode is a non-NULL constant 0 or 1.
TEST(SparkEncodeTest, constantsAndVersionMode) {
    auto result = encode(ColumnHelper::create_const_column<TYPE_VARCHAR>(Slice("ab"), 4),
                         ColumnHelper::create_const_column<TYPE_VARCHAR>(Slice("UTF-16LE"), 4), kSpark35);
    ASSERT_TRUE(result.ok()) << result.status();
    ASSERT_TRUE(result.value()->is_constant());
    EXPECT_EQ((Rows{"61006200", "61006200", "61006200", "61006200"}), hex_rows(result.value()));

    std::unique_ptr<FunctionContext> ctx(FunctionContext::create_test_context());
    Columns unknown{strings({"a"}), strings({"utf-8"}), ColumnHelper::create_const_column<TYPE_TINYINT>(5, 1)};
    EXPECT_FALSE(SparkStringFunctions::encode(ctx.get(), unknown).ok());
    Columns null_mode{strings({"a"}), strings({"utf-8"}), ColumnHelper::create_const_null_column(1)};
    EXPECT_FALSE(SparkStringFunctions::encode(ctx.get(), null_mode).ok());
}

} // namespace starrocks
