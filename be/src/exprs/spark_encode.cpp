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

// spark_encode(VARCHAR str, VARCHAR charset, TINYINT version_mode) -> VARBINARY: Spark's encode(str, charset)
// (phase 2 batch 13, batch13-p0-functions.md section 2.3). The expected values are the measured Spark 3.5.2 and
// 4.2.0 outputs of tools/spark-compat/diff/probes/p0_functions.sql (research/evidence-p0).
//
//  * Spark 3.5 (mode 0) is String.getBytes(charsetName): the name is looked up case-insensitively among the Java
//    names and aliases, and a character the charset cannot map (one code point, also a supplementary one) becomes
//    the replacement byte '?'. Every other Java charset (GBK, ...) is rejected by the dialect with an error that
//    names the seven supported ones, instead of returning other bytes.
//  * Spark 4.2 (mode 1) accepts only the seven canonical names (case-insensitively) and raises
//    [INVALID_PARAMETER_VALUE.CHARSET] for any other name and [MALFORMED_CHARACTER_CODING] for a character the
//    charset cannot map (spark.sql.legacy.javaCharsets and spark.sql.legacy.codingErrorAction off, the defaults).
//
// UTF-16 is a byte order mark FE FF followed by big endian units, UTF-32 is big endian without a mark, and an empty
// string is empty in every charset (Java writes the mark only before a character). A byte sequence that is not
// UTF-8 does not come from Spark (its strings are valid UTF-8); it is read as U+FFFD, except that the UTF-8 target
// copies the bytes as they are.

#include <cctype>
#include <cstdint>
#include <string>
#include <string_view>

#include "column/binary_column.h"
#include "column/column_builder.h"
#include "column/column_helper.h"
#include "column/column_viewer.h"
#include "column/const_column.h"
#include "exprs/spark_digit_mode.h"
#include "exprs/spark_errors.h"
#include "exprs/spark_string_functions.h"
#include "util/slice.h"

namespace starrocks {

namespace {

constexpr const char* kFunctionName = "spark_encode";

enum class SparkCharset { UTF_8, US_ASCII, ISO_8859_1, UTF_16, UTF_16BE, UTF_16LE, UTF_32 };

// The canonical name of each charset, as Spark 4.2 prints it in [MALFORMED_CHARACTER_CODING].
const char* canonical_name(SparkCharset charset) {
    switch (charset) {
    case SparkCharset::UTF_8:
        return "UTF-8";
    case SparkCharset::US_ASCII:
        return "US-ASCII";
    case SparkCharset::ISO_8859_1:
        return "ISO-8859-1";
    case SparkCharset::UTF_16:
        return "UTF-16";
    case SparkCharset::UTF_16BE:
        return "UTF-16BE";
    case SparkCharset::UTF_16LE:
        return "UTF-16LE";
    case SparkCharset::UTF_32:
        return "UTF-32";
    }
    return "UTF-8";
}

struct CharsetName {
    const char* name;
    SparkCharset charset;
};

// The canonical names: the only names of Spark 4.2.
constexpr CharsetName kCanonicalNames[] = {
        {"utf-8", SparkCharset::UTF_8},
        {"us-ascii", SparkCharset::US_ASCII},
        {"iso-8859-1", SparkCharset::ISO_8859_1},
        {"utf-16", SparkCharset::UTF_16},
        {"utf-16be", SparkCharset::UTF_16BE},
        {"utf-16le", SparkCharset::UTF_16LE},
        {"utf-32", SparkCharset::UTF_32},
};

// The Java aliases of the seven charsets (JDK 17 sun.nio.cs, the charsets of java.nio.charset.StandardCharsets and
// UTF-32), which String.getBytes of Spark 3.5 accepts as well; compared in lower case. The canonical names are
// looked up first (kCanonicalNames).
constexpr CharsetName kJavaAliases[] = {
        // UTF-8
        {"utf8", SparkCharset::UTF_8},
        {"unicode-1-1-utf-8", SparkCharset::UTF_8},
        // US-ASCII
        {"iso-ir-6", SparkCharset::US_ASCII},
        {"ansi_x3.4-1986", SparkCharset::US_ASCII},
        {"iso_646.irv:1991", SparkCharset::US_ASCII},
        {"ascii", SparkCharset::US_ASCII},
        {"iso646-us", SparkCharset::US_ASCII},
        {"us", SparkCharset::US_ASCII},
        {"ibm367", SparkCharset::US_ASCII},
        {"cp367", SparkCharset::US_ASCII},
        {"csascii", SparkCharset::US_ASCII},
        {"default", SparkCharset::US_ASCII},
        {"646", SparkCharset::US_ASCII},
        {"iso_646.irv:1983", SparkCharset::US_ASCII},
        {"ansi_x3.4-1968", SparkCharset::US_ASCII},
        {"ascii7", SparkCharset::US_ASCII},
        // ISO-8859-1
        {"iso-ir-100", SparkCharset::ISO_8859_1},
        {"iso_8859-1", SparkCharset::ISO_8859_1},
        {"latin1", SparkCharset::ISO_8859_1},
        {"l1", SparkCharset::ISO_8859_1},
        {"ibm819", SparkCharset::ISO_8859_1},
        {"cp819", SparkCharset::ISO_8859_1},
        {"csisolatin1", SparkCharset::ISO_8859_1},
        {"819", SparkCharset::ISO_8859_1},
        {"ibm-819", SparkCharset::ISO_8859_1},
        {"iso8859_1", SparkCharset::ISO_8859_1},
        {"iso_8859-1:1987", SparkCharset::ISO_8859_1},
        {"iso_8859_1", SparkCharset::ISO_8859_1},
        {"8859_1", SparkCharset::ISO_8859_1},
        {"iso8859-1", SparkCharset::ISO_8859_1},
        // UTF-16
        {"utf_16", SparkCharset::UTF_16},
        {"utf16", SparkCharset::UTF_16},
        {"unicode", SparkCharset::UTF_16},
        {"unicodebig", SparkCharset::UTF_16},
        // UTF-16BE
        {"utf_16be", SparkCharset::UTF_16BE},
        {"iso-10646-ucs-2", SparkCharset::UTF_16BE},
        {"x-utf-16be", SparkCharset::UTF_16BE},
        {"unicodebigunmarked", SparkCharset::UTF_16BE},
        // UTF-16LE
        {"utf_16le", SparkCharset::UTF_16LE},
        {"x-utf-16le", SparkCharset::UTF_16LE},
        {"unicodelittleunmarked", SparkCharset::UTF_16LE},
        // UTF-32
        {"utf_32", SparkCharset::UTF_32},
        {"utf32", SparkCharset::UTF_32},
};

std::string ascii_lower(const Slice& name) {
    std::string lower(name.data, name.size);
    for (char& c : lower) {
        c = static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
    }
    return lower;
}

template <size_t N>
bool find_charset(const CharsetName (&table)[N], const std::string& lower, SparkCharset* charset) {
    for (const auto& entry : table) {
        if (lower == entry.name) {
            *charset = entry.charset;
            return true;
        }
    }
    return false;
}

Status raise(FunctionContext* context, const Status& status) {
    if (context != nullptr) {
        context->set_error(std::string(status.message()).c_str());
    }
    return status;
}

Status resolve_charset(const Slice& name, DigitMode mode, SparkCharset* charset) {
    const std::string lower = ascii_lower(name);
    if (find_charset(kCanonicalNames, lower, charset)) {
        return Status::OK();
    }
    if (mode == DigitMode::SHORTEST) {
        return spark_error("INVALID_PARAMETER_VALUE.CHARSET",
                           "The value of parameter(s) `charset` in `encode` is invalid: expects one of the "
                           "iso-8859-1, us-ascii, utf-16, utf-16be, utf-16le, utf-32, utf-8, but got " +
                                   name.to_string() + ".");
    }
    if (find_charset(kJavaAliases, lower, charset)) {
        return Status::OK();
    }
    // Spark 3.5 encodes with any Java charset; the dialect has only these seven and refuses the others instead of
    // returning other bytes
    return Status::NotSupported("encode: the charset " + name.to_string() +
                                " is not supported in the Spark dialect, which supports only UTF-8, US-ASCII, "
                                "ISO-8859-1, UTF-16, UTF-16BE, UTF-16LE and UTF-32");
}

constexpr uint32_t kReplacementCharacter = 0xFFFD;

// Reads one code point of UTF-8 at text[*pos] and advances *pos; a malformed sequence is one U+FFFD for its first
// byte (a surrogate, an overlong form and a value above U+10FFFF are malformed).
uint32_t next_code_point(const Slice& text, size_t* pos) {
    const auto* bytes = reinterpret_cast<const uint8_t*>(text.data);
    const size_t size = text.size;
    const uint8_t lead = bytes[*pos];
    if (lead < 0x80) {
        ++*pos;
        return lead;
    }
    int length;
    uint32_t code;
    uint32_t minimum;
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
        ++*pos;
        return kReplacementCharacter;
    }
    if (*pos + length > size) {
        ++*pos;
        return kReplacementCharacter;
    }
    for (int i = 1; i < length; ++i) {
        const uint8_t next = bytes[*pos + i];
        if ((next & 0xC0) != 0x80) {
            ++*pos;
            return kReplacementCharacter;
        }
        code = (code << 6) | (next & 0x3F);
    }
    if (code < minimum || code > 0x10FFFF || (code >= 0xD800 && code <= 0xDFFF)) {
        ++*pos;
        return kReplacementCharacter;
    }
    *pos += length;
    return code;
}

void append_unit16(uint16_t unit, bool big_endian, std::string* out) {
    if (big_endian) {
        out->push_back(static_cast<char>(unit >> 8));
        out->push_back(static_cast<char>(unit & 0xFF));
    } else {
        out->push_back(static_cast<char>(unit & 0xFF));
        out->push_back(static_cast<char>(unit >> 8));
    }
}

// Encodes `text`. Returns false (and leaves the error to the caller) when Spark 4.2 refuses an unmappable character.
bool encode_text(const Slice& text, SparkCharset charset, DigitMode mode, std::string* out) {
    out->clear();
    if (text.size == 0) {
        return true;
    }
    if (charset == SparkCharset::UTF_8) {
        out->assign(text.data, text.size);
        return true;
    }
    if (charset == SparkCharset::UTF_16) {
        out->push_back(static_cast<char>(0xFE));
        out->push_back(static_cast<char>(0xFF));
    }
    size_t pos = 0;
    while (pos < text.size) {
        const uint32_t code = next_code_point(text, &pos);
        switch (charset) {
        case SparkCharset::US_ASCII:
        case SparkCharset::ISO_8859_1: {
            const uint32_t limit = charset == SparkCharset::US_ASCII ? 0x80 : 0x100;
            if (code < limit) {
                out->push_back(static_cast<char>(code));
            } else if (mode == DigitMode::SHORTEST) {
                return false;
            } else {
                // the replacement of the Java encoder; a supplementary character is one character
                out->push_back('?');
            }
            break;
        }
        case SparkCharset::UTF_16:
        case SparkCharset::UTF_16BE:
        case SparkCharset::UTF_16LE: {
            const bool big_endian = charset != SparkCharset::UTF_16LE;
            if (code < 0x10000) {
                append_unit16(static_cast<uint16_t>(code), big_endian, out);
            } else {
                const uint32_t value = code - 0x10000;
                append_unit16(static_cast<uint16_t>(0xD800 + (value >> 10)), big_endian, out);
                append_unit16(static_cast<uint16_t>(0xDC00 + (value & 0x3FF)), big_endian, out);
            }
            break;
        }
        case SparkCharset::UTF_32:
            out->push_back(static_cast<char>((code >> 24) & 0xFF));
            out->push_back(static_cast<char>((code >> 16) & 0xFF));
            out->push_back(static_cast<char>((code >> 8) & 0xFF));
            out->push_back(static_cast<char>(code & 0xFF));
            break;
        case SparkCharset::UTF_8:
            break;
        }
    }
    return true;
}

} // namespace

StatusOr<ColumnPtr> SparkStringFunctions::encode(FunctionContext* context, const Columns& columns) {
    if (columns.size() != 3) {
        return Status::InvalidArgument(std::string(kFunctionName) + " expects 3 arguments");
    }
    ASSIGN_OR_RETURN(const DigitMode mode, spark_version_mode(columns[2], kFunctionName));
    const size_t num_rows = columns[0]->size();
    // a constant pattern or charset of an empty chunk is not checked, as Spark checks it only on a row
    const bool all_const = num_rows > 0 && columns[0]->is_constant() && columns[1]->is_constant();
    const size_t rows = all_const ? 1 : num_rows;
    ColumnViewer<TYPE_VARCHAR> text_viewer(columns[0]);
    ColumnViewer<TYPE_VARCHAR> charset_viewer(columns[1]);
    ColumnBuilder<TYPE_VARBINARY> builder(static_cast<int32_t>(rows));
    // the charset may change per row; the last name is resolved once
    std::string last_name;
    bool has_last = false;
    SparkCharset charset = SparkCharset::UTF_8;
    std::string bytes;
    for (size_t row = 0; row < rows; ++row) {
        if (text_viewer.is_null(row) || charset_viewer.is_null(row)) {
            builder.append_null();
            continue;
        }
        const Slice name = charset_viewer.value(row);
        if (!has_last || last_name != std::string_view(name.data, name.size)) {
            Status status = resolve_charset(name, mode, &charset);
            if (!status.ok()) {
                return raise(context, status);
            }
            last_name.assign(name.data, name.size);
            has_last = true;
        }
        if (!encode_text(text_viewer.value(row), charset, mode, &bytes)) {
            return raise(context, spark_error("MALFORMED_CHARACTER_CODING",
                                              std::string("Invalid value found when performing `encode` with ") +
                                                      canonical_name(charset)));
        }
        builder.append(Slice(bytes));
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

} // namespace starrocks
