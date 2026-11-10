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

#include "exprs/spark_number_format_functions.h"

#include <cctype>
#include <cstdint>
#include <memory>
#include <string>
#include <utility>
#include <vector>

#include "column/column_builder.h"
#include "column/column_helper.h"
#include "column/column_viewer.h"
#include "fmt/format.h"
#include "runtime/decimalv3.h"

namespace starrocks {

namespace {

// The token model follows org.apache.spark.sql.catalyst.util.ToNumberParser in Spark 3.5.2.
enum class NumberFormatTokenType {
    EXACTLY_DIGITS,
    AT_MOST_DIGITS,
    DECIMAL_POINT,
    THOUSANDS_SEPARATOR,
    DOLLAR_SIGN,
    OPTIONAL_PLUS_OR_MINUS,
    OPTIONAL_MINUS,
    OPENING_ANGLE_BRACKET,
    CLOSING_ANGLE_BRACKET,
    INVALID_CHARACTER,
    DIGIT_GROUPS,
};

struct NumberFormatToken {
    NumberFormatTokenType type;
    // Number of digits for EXACTLY_DIGITS / AT_MOST_DIGITS.
    int num = 0;
    // The unrecognized character for INVALID_CHARACTER.
    char ch = 0;
    // For DIGIT_GROUPS: the child tokens (digits and thousands separators) in reverse order, and
    // just the digits in reverse order. Spark reverses them while grouping so that leading optional
    // groups can be ignored; the reverse order is kept here to mirror its validation and formatting.
    std::vector<NumberFormatToken> group_tokens;
    std::vector<NumberFormatToken> group_digits;

    bool is_digits() const {
        return type == NumberFormatTokenType::EXACTLY_DIGITS || type == NumberFormatTokenType::AT_MOST_DIGITS;
    }

    // Matches InputToken.toString in Spark, which is embedded in the INVALID_FORMAT messages.
    std::string to_string() const {
        switch (type) {
        case NumberFormatTokenType::EXACTLY_DIGITS:
        case NumberFormatTokenType::AT_MOST_DIGITS:
        case NumberFormatTokenType::DIGIT_GROUPS:
            return "digit sequence";
        case NumberFormatTokenType::DECIMAL_POINT:
            return ". or D";
        case NumberFormatTokenType::THOUSANDS_SEPARATOR:
            return ", or G";
        case NumberFormatTokenType::DOLLAR_SIGN:
            return "$";
        case NumberFormatTokenType::OPTIONAL_PLUS_OR_MINUS:
            return "S";
        case NumberFormatTokenType::OPTIONAL_MINUS:
            return "MI";
        case NumberFormatTokenType::OPENING_ANGLE_BRACKET:
        case NumberFormatTokenType::CLOSING_ANGLE_BRACKET:
            return "PR";
        case NumberFormatTokenType::INVALID_CHARACTER:
            // Spark renders this as s"character '$char''".
            return fmt::format("character '{}''", ch);
        }
        return "";
    }
};

struct CompiledNumberFormat {
    bool valid = true;
    std::string error;
    // The format string after uppercasing, as reported in Spark error messages.
    std::string format;
    std::vector<NumberFormatToken> tokens;
    int digits_before_decimal_point = 0;
    int digits_after_decimal_point = 0;
};

NumberFormatToken make_token(NumberFormatTokenType type) {
    NumberFormatToken token;
    token.type = type;
    return token;
}

NumberFormatToken make_digits(NumberFormatTokenType type, int num) {
    NumberFormatToken token;
    token.type = type;
    token.num = num;
    return token;
}

// Spark uppercases the format string with Locale.ROOT before parsing it. Every recognized letter is
// ASCII, so an ASCII-only conversion is equivalent for the characters this parser understands.
std::string ascii_upper(const std::string& input) {
    std::string result = input;
    for (char& c : result) {
        if (c >= 'a' && c <= 'z') {
            c = static_cast<char>(c - 'a' + 'A');
        }
    }
    return result;
}

// Renders the format value the way Spark's toSQLValue(String) does in an error message.
std::string to_sql_value(const std::string& value) {
    std::string result;
    result.reserve(value.size() + 2);
    result.push_back('\'');
    for (char c : value) {
        if (c == '\\') {
            result.append("\\\\");
        } else if (c == '\'') {
            result.append("\\'");
        } else {
            result.push_back(c);
        }
    }
    result.push_back('\'');
    return result;
}

std::string invalid_format_error(const std::string& format, const std::string& error_subclass,
                                 const std::string& detail) {
    // Spark 3.5.2 renders the parent INVALID_FORMAT message followed by the sub-class message.
    return fmt::format("[INVALID_FORMAT.{}] The format is invalid: {}. {}", error_subclass, to_sql_value(format),
                       detail);
}

// Ports the token construction loop of ToNumberParser.formatTokens.
std::vector<NumberFormatToken> parse_format_tokens(const std::string& format) {
    std::vector<NumberFormatToken> tokens;
    const int len = static_cast<int>(format.size());
    int i = 0;
    bool reached_decimal_point = false;
    while (i < len) {
        const char c = format[i];
        switch (c) {
        case '0': {
            const int prev = i;
            do {
                ++i;
            } while (i < len && (format[i] == '0' || format[i] == '9'));
            tokens.push_back(make_digits(
                    reached_decimal_point ? NumberFormatTokenType::AT_MOST_DIGITS
                                          : NumberFormatTokenType::EXACTLY_DIGITS,
                    i - prev));
            break;
        }
        case '9': {
            const int prev = i;
            do {
                ++i;
            } while (i < len && (format[i] == '0' || format[i] == '9'));
            tokens.push_back(make_digits(NumberFormatTokenType::AT_MOST_DIGITS, i - prev));
            break;
        }
        case '.':
        case 'D':
            tokens.push_back(make_token(NumberFormatTokenType::DECIMAL_POINT));
            reached_decimal_point = true;
            ++i;
            break;
        case ',':
        case 'G':
            tokens.push_back(make_token(NumberFormatTokenType::THOUSANDS_SEPARATOR));
            ++i;
            break;
        case '$':
            tokens.push_back(make_token(NumberFormatTokenType::DOLLAR_SIGN));
            ++i;
            break;
        case 'S':
            tokens.push_back(make_token(NumberFormatTokenType::OPTIONAL_PLUS_OR_MINUS));
            ++i;
            break;
        case 'M':
            if (i < len - 1 && format[i + 1] == 'I') {
                tokens.push_back(make_token(NumberFormatTokenType::OPTIONAL_MINUS));
                i += 2;
            } else {
                NumberFormatToken token = make_token(NumberFormatTokenType::INVALID_CHARACTER);
                token.ch = c;
                tokens.push_back(token);
                ++i;
            }
            break;
        case 'P':
            if (i < len - 1 && format[i + 1] == 'R') {
                // Spark prepends the opening bracket to the whole token list and appends the closing
                // bracket at the current position.
                tokens.insert(tokens.begin(), make_token(NumberFormatTokenType::OPENING_ANGLE_BRACKET));
                tokens.push_back(make_token(NumberFormatTokenType::CLOSING_ANGLE_BRACKET));
                i += 2;
            } else {
                NumberFormatToken token = make_token(NumberFormatTokenType::INVALID_CHARACTER);
                token.ch = c;
                tokens.push_back(token);
                ++i;
            }
            break;
        default: {
            NumberFormatToken token = make_token(NumberFormatTokenType::INVALID_CHARACTER);
            token.ch = c;
            tokens.push_back(token);
            ++i;
            break;
        }
        }
    }
    return tokens;
}

// Groups consecutive digit and thousands-separator tokens into DigitGroups, mirroring the second
// half of ToNumberParser.formatTokens.
std::vector<NumberFormatToken> group_format_tokens(const std::vector<NumberFormatToken>& tokens) {
    std::vector<NumberFormatToken> grouped;
    std::vector<NumberFormatToken> current_group;
    std::vector<NumberFormatToken> current_digits;

    auto flush = [&]() {
        if (current_group.empty()) {
            return;
        }
        NumberFormatToken digit_groups = make_token(NumberFormatTokenType::DIGIT_GROUPS);
        digit_groups.group_tokens.assign(current_group.rbegin(), current_group.rend());
        digit_groups.group_digits.assign(current_digits.rbegin(), current_digits.rend());
        grouped.push_back(std::move(digit_groups));
        current_group.clear();
        current_digits.clear();
    };

    for (const auto& token : tokens) {
        if (token.is_digits()) {
            current_group.push_back(token);
            current_digits.push_back(token);
        } else if (token.type == NumberFormatTokenType::THOUSANDS_SEPARATOR) {
            current_group.push_back(token);
        } else {
            flush();
            grouped.push_back(token);
        }
    }
    flush();
    return grouped;
}

bool token_matches(NumberFormatTokenType expected, const NumberFormatToken& actual) {
    if (expected == NumberFormatTokenType::DIGIT_GROUPS) {
        return actual.type == NumberFormatTokenType::DIGIT_GROUPS;
    }
    return expected == actual.type;
}

// Ports ToNumberParser.checkInputDataTypes, including the order in which Spark reports failures.
CompiledNumberFormat compile_number_format(const std::string& upper_format) {
    CompiledNumberFormat compiled;
    compiled.format = upper_format;

    if (upper_format.empty()) {
        compiled.valid = false;
        compiled.error =
                invalid_format_error(upper_format, "EMPTY", "The number format string cannot be empty.");
        return compiled;
    }

    const std::vector<NumberFormatToken> raw_tokens = parse_format_tokens(upper_format);
    compiled.tokens = group_format_tokens(raw_tokens);

    bool has_digit_groups = false;
    int first_digit_index = -1;
    int first_dollar_sign_index = -1;
    int first_decimal_point_index = -1;
    for (int i = 0; i < static_cast<int>(compiled.tokens.size()); ++i) {
        const auto& token = compiled.tokens[i];
        if (token.type == NumberFormatTokenType::DIGIT_GROUPS) {
            has_digit_groups = true;
            if (first_digit_index == -1) {
                first_digit_index = i;
            }
        } else if (token.type == NumberFormatTokenType::DOLLAR_SIGN) {
            if (first_dollar_sign_index == -1) {
                first_dollar_sign_index = i;
            }
        } else if (token.type == NumberFormatTokenType::DECIMAL_POINT) {
            if (first_decimal_point_index == -1) {
                first_decimal_point_index = i;
            }
        }
    }

    if (!has_digit_groups) {
        compiled.valid = false;
        compiled.error = invalid_format_error(upper_format, "WRONG_NUM_DIGIT",
                                              "The format string requires at least one number digit.");
        return compiled;
    }
    if (first_digit_index < first_dollar_sign_index) {
        compiled.valid = false;
        compiled.error = invalid_format_error(upper_format, "CUR_MUST_BEFORE_DIGIT",
                                              "Currency characters must appear before digits in the number format.");
        return compiled;
    }
    if (first_decimal_point_index != -1 && first_decimal_point_index < first_dollar_sign_index) {
        compiled.valid = false;
        compiled.error = invalid_format_error(
                upper_format, "CUR_MUST_BEFORE_DEC",
                "Currency characters must appear before any decimal point in the number format.");
        return compiled;
    }

    for (int i = 0; i < static_cast<int>(compiled.tokens.size()); ++i) {
        if (first_decimal_point_index != -1 && i >= first_decimal_point_index) {
            break;
        }
        const auto& token = compiled.tokens[i];
        if (token.type != NumberFormatTokenType::DIGIT_GROUPS) {
            continue;
        }
        const int token_count = static_cast<int>(token.group_tokens.size());
        bool bad_separator = false;
        for (int j = 0; j < token_count; ++j) {
            if (token.group_tokens[j].type != NumberFormatTokenType::THOUSANDS_SEPARATOR) {
                continue;
            }
            if (j == 0 || j == token_count - 1 ||
                token.group_tokens[j - 1].type == NumberFormatTokenType::THOUSANDS_SEPARATOR ||
                token.group_tokens[j + 1].type == NumberFormatTokenType::THOUSANDS_SEPARATOR) {
                bad_separator = true;
                break;
            }
        }
        if (bad_separator) {
            compiled.valid = false;
            compiled.error = invalid_format_error(
                    upper_format, "CONT_THOUSANDS_SEPS",
                    "Thousands separators (, or G) must have digits in between them in the number format.");
            return compiled;
        }
    }

    for (int i = 0; i < static_cast<int>(compiled.tokens.size()); ++i) {
        if (first_decimal_point_index == -1 || i <= first_decimal_point_index) {
            continue;
        }
        const auto& token = compiled.tokens[i];
        if (token.type == NumberFormatTokenType::DIGIT_GROUPS &&
            token.group_tokens.size() > token.group_digits.size()) {
            compiled.valid = false;
            compiled.error = invalid_format_error(
                    upper_format, "THOUSANDS_SEPS_MUST_BEFORE_DEC",
                    "Thousands separators (, or G) may not appear after the decimal point in the number format.");
            return compiled;
        }
    }

    const NumberFormatTokenType duplicated_tokens[] = {
            NumberFormatTokenType::DECIMAL_POINT, NumberFormatTokenType::OPTIONAL_PLUS_OR_MINUS,
            NumberFormatTokenType::OPTIONAL_MINUS, NumberFormatTokenType::DOLLAR_SIGN,
            NumberFormatTokenType::CLOSING_ANGLE_BRACKET};
    for (auto duplicated : duplicated_tokens) {
        int count = 0;
        for (const auto& token : compiled.tokens) {
            if (token.type == duplicated) {
                ++count;
            }
        }
        if (count > 1) {
            NumberFormatToken token = make_token(duplicated);
            compiled.valid = false;
            compiled.error = invalid_format_error(upper_format, "WRONG_NUM_TOKEN",
                                                  fmt::format("At most one {} is allowed in the number format.",
                                                              token.to_string()));
            return compiled;
        }
    }

    // The structure must be `[MI|S]` `[$]` `[0|9|G|,]*` `[.|D]` `[0|9]*` `[$]` `[PR|MI|S]`.
    const std::vector<std::vector<NumberFormatTokenType>> allowed_tokens = {
            {NumberFormatTokenType::OPENING_ANGLE_BRACKET},
            {NumberFormatTokenType::OPTIONAL_MINUS, NumberFormatTokenType::OPTIONAL_PLUS_OR_MINUS},
            {NumberFormatTokenType::DOLLAR_SIGN},
            {NumberFormatTokenType::DIGIT_GROUPS},
            {NumberFormatTokenType::DECIMAL_POINT},
            {NumberFormatTokenType::DIGIT_GROUPS},
            {NumberFormatTokenType::DOLLAR_SIGN},
            {NumberFormatTokenType::OPTIONAL_MINUS, NumberFormatTokenType::OPTIONAL_PLUS_OR_MINUS,
             NumberFormatTokenType::CLOSING_ANGLE_BRACKET}};
    int format_token_index = 0;
    for (const auto& allowed : allowed_tokens) {
        if (format_token_index >= static_cast<int>(compiled.tokens.size())) {
            break;
        }
        const auto& actual = compiled.tokens[format_token_index];
        for (auto expected : allowed) {
            if (token_matches(expected, actual)) {
                ++format_token_index;
                break;
            }
        }
    }
    if (format_token_index < static_cast<int>(compiled.tokens.size())) {
        compiled.valid = false;
        compiled.error = invalid_format_error(
                upper_format, "UNEXPECTED_TOKEN",
                fmt::format("Found the unexpected {} in the format string; the structure of the format string "
                            "must match: `[MI|S]` `[$]` `[0|9|G|,]*` `[.|D]` `[0|9]*` `[$]` `[PR|MI|S]`.",
                            compiled.tokens[format_token_index].to_string()));
        return compiled;
    }

    bool reached_decimal_point = false;
    for (const auto& token : compiled.tokens) {
        if (token.type == NumberFormatTokenType::DIGIT_GROUPS) {
            for (const auto& digit : token.group_digits) {
                if (reached_decimal_point) {
                    compiled.digits_after_decimal_point += digit.num;
                } else {
                    compiled.digits_before_decimal_point += digit.num;
                }
            }
        } else if (token.type == NumberFormatTokenType::DECIMAL_POINT) {
            reached_decimal_point = true;
        }
    }
    return compiled;
}

// Spark evaluates the format expression once and reuses the compiled parser. A constant format is
// therefore compiled once; a per-row format is compiled whenever it changes. One entry per thread is
// enough to keep column formats from recompiling on every row.
const CompiledNumberFormat& compile_number_format_cached(const std::string& raw_format) {
    struct Cache {
        std::string upper_format;
        std::unique_ptr<CompiledNumberFormat> compiled;
    };
    thread_local Cache cache;
    std::string upper_format = ascii_upper(raw_format);
    if (cache.compiled != nullptr && cache.upper_format == upper_format) {
        return *cache.compiled;
    }
    cache.upper_format = std::move(upper_format);
    cache.compiled = std::make_unique<CompiledNumberFormat>(compile_number_format(cache.upper_format));
    return *cache.compiled;
}

// Ports ToNumberParser.formatSplitInputBeforeAndAfterDecimalPoint.
void split_input_before_and_after_decimal_point(const std::string& input, std::string* before,
                                                std::string* after) {
    const size_t point = input.find('.');
    std::string before_decimal_point = point == std::string::npos ? input : input.substr(0, point);
    std::string after_decimal_point = point == std::string::npos ? std::string() : input.substr(point + 1);

    size_t start = 0;
    while (start < before_decimal_point.size() &&
           (before_decimal_point[start] == '-' || before_decimal_point[start] == '0')) {
        ++start;
    }
    before_decimal_point.erase(0, start);

    size_t end = after_decimal_point.size();
    while (end > 0 && after_decimal_point[end - 1] == '0') {
        --end;
    }
    after_decimal_point.resize(end);

    *before = std::move(before_decimal_point);
    *after = std::move(after_decimal_point);
}

void add_character_checking_trailing_spaces(std::string* result, char c) {
    result->push_back(c);
    int i = static_cast<int>(result->size()) - 1;
    while (i >= 1 && (*result)[i - 1] == ' ' && (*result)[i] == c) {
        (*result)[i] = ' ';
        (*result)[i - 1] = c;
        --i;
    }
}

void add_space_checking_trailing_characters(std::string* result) {
    result->push_back(' ');
    int i = static_cast<int>(result->size()) - 1;
    while (i >= 1 && ((*result)[i - 1] == '+' || (*result)[i - 1] == '-' || (*result)[i - 1] == '<') &&
           (*result)[i] == ' ') {
        std::swap((*result)[i], (*result)[i - 1]);
        --i;
    }
}

void strip_trailing_lone_decimal_point(std::string* result) {
    const size_t point = result->find('.');
    if (point != std::string::npos &&
        (point + 1 == result->size() || (*result)[point + 1] == ' ')) {
        (*result)[point] = ' ';
    }
}

void format_digit_groups(const NumberFormatToken& groups, const std::string& input_before_decimal_point,
                         const std::string& input_after_decimal_point, bool reached_decimal_point,
                         std::string* result, size_t* before_index, size_t* after_index) {
    // group_tokens is stored in reverse order; walk it backwards to consume tokens left to right.
    for (auto it = groups.group_tokens.rbegin(); it != groups.group_tokens.rend(); ++it) {
        const auto& token = *it;
        if (token.is_digits() && !reached_decimal_point) {
            for (int i = 0; i < token.num; ++i) {
                // The input strings are padded to the number of digits in the format, so this stays
                // in bounds; the guard only protects against an inconsistent compiled format.
                const char c = *before_index < input_before_decimal_point.size()
                                       ? input_before_decimal_point[*before_index]
                                       : ' ';
                ++(*before_index);
                if (c == ' ' && token.type == NumberFormatTokenType::EXACTLY_DIGITS) {
                    // A 0 in the format before the decimal point pads with zeros instead of spaces.
                    result->push_back('0');
                } else if (c == ' ') {
                    add_space_checking_trailing_characters(result);
                } else {
                    result->push_back(c);
                }
            }
        } else if (token.is_digits() && reached_decimal_point) {
            for (int i = 0; i < token.num; ++i) {
                const char c = *after_index < input_after_decimal_point.size() ? input_after_decimal_point[*after_index]
                                                                               : '0';
                ++(*after_index);
                result->push_back(c);
            }
        } else if (token.type == NumberFormatTokenType::THOUSANDS_SEPARATOR) {
            if (!result->empty() && std::isdigit(static_cast<unsigned char>(result->back()))) {
                result->push_back(',');
            } else {
                add_space_checking_trailing_characters(result);
            }
        }
    }
}

// Ports ToNumberParser.format(Decimal). The input decimal is rendered as a plain string with the
// precision/scale of the argument type first; then the leading zeros and the sign are stripped from
// the integer part and the trailing zeros are stripped from the fraction, exactly like Spark's
// BigDecimal.toPlainString split.
bool format_decimal(const CompiledNumberFormat& format, int128_t value, int precision, int scale, std::string* result,
                    std::string* error) {
    const std::string input = DecimalV3Cast::to_string<int128_t>(value, precision, scale);
    std::string input_before_decimal_point;
    std::string input_after_decimal_point;
    split_input_before_and_after_decimal_point(input, &input_before_decimal_point, &input_after_decimal_point);

    const int num_format_digits_before = format.digits_before_decimal_point;
    const int num_format_digits_after = format.digits_after_decimal_point;
    // Digits that do not fit are replaced by '#'. Spark replaces both sides when either side is too
    // wide, so the output length always matches the format.
    if (num_format_digits_before < static_cast<int>(input_before_decimal_point.size()) ||
        num_format_digits_after < static_cast<int>(input_after_decimal_point.size())) {
        input_before_decimal_point.assign(num_format_digits_before, '#');
        input_after_decimal_point.assign(num_format_digits_after, '#');
    }
    // After the overflow replacement both strings are no wider than the format, so these subtractions
    // cannot underflow.
    const size_t before_padding = static_cast<size_t>(num_format_digits_before) - input_before_decimal_point.size();
    const size_t after_padding = static_cast<size_t>(num_format_digits_after) - input_after_decimal_point.size();
    input_before_decimal_point.insert(0, before_padding, ' ');
    input_after_decimal_point.append(after_padding, '0');

    const bool negative = value < 0;
    std::string out;
    out.reserve(input_before_decimal_point.size() + input_after_decimal_point.size() + 8);
    size_t before_index = 0;
    size_t after_index = 0;
    bool reached_decimal_point = false;

    for (const auto& token : format.tokens) {
        switch (token.type) {
        case NumberFormatTokenType::DIGIT_GROUPS:
            format_digit_groups(token, input_before_decimal_point, input_after_decimal_point, reached_decimal_point,
                                &out, &before_index, &after_index);
            break;
        case NumberFormatTokenType::DECIMAL_POINT:
            // A decimal point immediately after a padding space makes the integer part a single 0.
            if (!out.empty() && out.back() == ' ') {
                out.back() = '0';
            }
            out.push_back('.');
            reached_decimal_point = true;
            break;
        case NumberFormatTokenType::DOLLAR_SIGN:
            out.push_back('$');
            break;
        case NumberFormatTokenType::OPTIONAL_PLUS_OR_MINUS:
            strip_trailing_lone_decimal_point(&out);
            if (negative) {
                add_character_checking_trailing_spaces(&out, '-');
            } else {
                add_character_checking_trailing_spaces(&out, '+');
            }
            break;
        case NumberFormatTokenType::OPTIONAL_MINUS:
            if (negative) {
                strip_trailing_lone_decimal_point(&out);
                add_character_checking_trailing_spaces(&out, '-');
            } else {
                out.push_back(' ');
            }
            break;
        case NumberFormatTokenType::OPENING_ANGLE_BRACKET:
            if (negative) {
                out.push_back('<');
            }
            break;
        case NumberFormatTokenType::CLOSING_ANGLE_BRACKET:
            strip_trailing_lone_decimal_point(&out);
            if (negative) {
                add_character_checking_trailing_spaces(&out, '>');
            } else {
                out.push_back(' ');
                out.push_back(' ');
            }
            break;
        default:
            break;
        }
    }

    if (before_index < input_before_decimal_point.size() || after_index < input_after_decimal_point.size()) {
        // Spark raises INVALID_FORMAT.MISMATCH_INPUT here. The overflow replacement above normally
        // makes this unreachable, but keep the same error for an inconsistent compiled format.
        *error = fmt::format(
                "[INVALID_FORMAT.MISMATCH_INPUT] The format is invalid: {}. The input DECIMAL({},{}) {} does not match "
                "the format.",
                to_sql_value(format.format), precision, scale, input);
        return false;
    }

    strip_trailing_lone_decimal_point(&out);
    if (out.empty() || out == "+" || out == "-") {
        out = "0";
    }
    *result = std::move(out);
    return true;
}

} // namespace

StatusOr<ColumnPtr> SparkNumberFormatFunctions::to_char(FunctionContext* context, const Columns& columns) {
    DCHECK_EQ(columns.size(), 2);
    if (columns.size() != 2) {
        return Status::InvalidArgument("spark_to_char expects exactly two arguments");
    }
    const TypeDescriptor* decimal_type = context->get_arg_type(0);
    if (decimal_type == nullptr || decimal_type->type != TYPE_DECIMAL128) {
        return Status::InvalidArgument("spark_to_char expects a DECIMAL128 argument");
    }
    int precision = decimal_type->precision;
    int scale = decimal_type->scale;
    if (precision <= 0 || precision > decimal_precision_limit<int128_t> || scale < 0 || scale > precision) {
        // The Spark dialect always casts to DECIMAL(38, 18); fall back to it if the FE omitted the
        // precision or scale from the type descriptor.
        precision = decimal_precision_limit<int128_t>;
        scale = 18;
    }

    ColumnViewer<TYPE_DECIMAL128> decimal_viewer(columns[0]);
    ColumnViewer<TYPE_VARCHAR> pattern_viewer(columns[1]);
    const size_t size = columns[0]->size();
    ColumnBuilder<TYPE_VARCHAR> result(size);

    // A constant format is evaluated once, like Spark's lazy numberFormatter. A per-row format is
    // compiled on change (with the thread-local last-pattern cache inside).
    const bool pattern_is_constant = columns[1]->is_constant();
    if (pattern_is_constant && pattern_viewer.is_null(0)) {
        // A NULL format literal makes the whole expression NULL, so no row is formatted and no
        // pattern is compiled.
        return ColumnHelper::create_const_null_column(size);
    }
    const CompiledNumberFormat* constant_format = nullptr;
    if (pattern_is_constant && !pattern_viewer.is_null(0)) {
        constant_format = &compile_number_format_cached(pattern_viewer.value(0).to_string());
        // Spark validates a foldable format during analysis, even when every input is NULL.
        if (!constant_format->valid) {
            context->set_error(constant_format->error.c_str());
            return Status::InvalidArgument(constant_format->error);
        }
    }

    for (size_t row = 0; row < size; ++row) {
        if (decimal_viewer.is_null(row) || pattern_viewer.is_null(row)) {
            result.append_null();
            continue;
        }
        const CompiledNumberFormat* format =
                pattern_is_constant ? constant_format
                                    : &compile_number_format_cached(pattern_viewer.value(row).to_string());
        DCHECK(format != nullptr);
        if (!format->valid) {
            context->set_error(format->error.c_str());
            return Status::InvalidArgument(format->error);
        }

        std::string value;
        std::string error;
        if (!format_decimal(*format, decimal_viewer.value(row), precision, scale, &value, &error)) {
            context->set_error(error.c_str());
            return Status::InvalidArgument(error);
        }
        result.append(Slice(value.data(), value.size()));
    }

    return result.build(ColumnHelper::is_all_const(columns));
}

} // namespace starrocks

#include "gen_cpp/opcode/SparkNumberFormatFunctions.inc"
