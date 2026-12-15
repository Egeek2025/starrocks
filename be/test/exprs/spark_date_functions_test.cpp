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

#include "exprs/spark_date_functions.h"

#include <gtest/gtest.h>

#include <cstdint>
#include <memory>
#include <optional>
#include <string>
#include <utility>
#include <vector>

#include "column/binary_column.h"
#include "column/column.h"
#include "column/column_helper.h"
#include "column/const_column.h"
#include "column/fixed_length_column.h"
#include "column/nullable_column.h"
#include "exprs/function_context.h"
#include "gen_cpp/InternalService_types.h"
#include "runtime/runtime_state.h"
#include "testutil/function_utils.h"
#include "types/date_value.h"
#include "types/timestamp_value.h"

namespace starrocks {

namespace {

ColumnPtr string_column(const std::vector<std::string>& values, const std::vector<uint8_t>& null_rows = {}) {
    auto data = BinaryColumn::create();
    auto nulls = NullColumn::create();
    for (size_t i = 0; i < values.size(); ++i) {
        data->append(Slice(values[i]));
        nulls->append(i < null_rows.size() ? null_rows[i] : 0);
    }
    if (null_rows.empty()) {
        return data;
    }
    return NullableColumn::create(std::move(data), std::move(nulls));
}

ColumnPtr datetime_column(const std::vector<TimestampValue>& values, const std::vector<uint8_t>& null_rows = {}) {
    auto data = TimestampColumn::create();
    auto nulls = NullColumn::create();
    for (size_t i = 0; i < values.size(); ++i) {
        data->append(values[i]);
        nulls->append(i < null_rows.size() ? null_rows[i] : 0);
    }
    if (null_rows.empty()) {
        return data;
    }
    return NullableColumn::create(std::move(data), std::move(nulls));
}

ColumnPtr boolean_column(const std::vector<uint8_t>& values, const std::vector<uint8_t>& null_rows = {}) {
    auto data = BooleanColumn::create();
    auto nulls = NullColumn::create();
    for (size_t i = 0; i < values.size(); ++i) {
        data->append(values[i]);
        nulls->append(i < null_rows.size() ? null_rows[i] : 0);
    }
    if (null_rows.empty()) {
        return data;
    }
    return NullableColumn::create(std::move(data), std::move(nulls));
}

TimestampValue ts(int year, int month, int day, int hour = 0, int minute = 0, int second = 0,
                  int microsecond = 0) {
    return TimestampValue::create(year, month, day, hour, minute, second, microsecond);
}

const std::optional<int64_t> kNullResult = std::nullopt;

ColumnPtr constant(ColumnPtr data, size_t size) {
    return ConstColumn::create(std::move(data), size);
}

// A VARCHAR constant whose value is NULL.
ColumnPtr varchar_const_null(size_t size) {
    auto data = NullableColumn::create(BinaryColumn::create(), NullColumn::create());
    data->append_nulls(1);
    return ConstColumn::create(std::move(data), size);
}

std::string string_at(const ColumnPtr& column, size_t row) {
    return column->get(row).get_slice().to_string();
}

} // namespace

using SparkFn = StatusOr<ColumnPtr> (*)(FunctionContext*, const Columns&);

ColumnPtr date_column(const std::vector<DateValue>& values) {
    auto data = DateColumn::create();
    for (const auto& value : values) {
        data->append(value);
    }
    return data;
}
class SparkDateFunctionsTest : public ::testing::Test {
protected:
    void SetUp() override {
        TQueryGlobals globals;
        globals.__set_now_string("2026-11-09 00:00:00");
        globals.__set_timestamp_ms(1794182400000);
        globals.__set_time_zone("Asia/Shanghai");
        _state = std::make_shared<RuntimeState>(globals);
        _utils = std::make_unique<FunctionUtils>(_state.get());
    }

    FunctionContext* ctx() { return _utils->get_fn_ctx(); }

    std::optional<std::string> format_one(const TimestampValue& value, const std::string& pattern) {
        Columns columns;
        columns.emplace_back(datetime_column({value}));
        columns.emplace_back(constant(string_column({pattern}), 1));
        auto result = SparkDateFunctions::date_format(ctx(), columns);
        EXPECT_TRUE(result.ok()) << result.status();
        if (!result.ok()) {
            return std::nullopt;
        }
        if (result.value()->is_null(0)) {
            return std::nullopt;
        }
        return string_at(result.value(), 0);
    }

    std::optional<DateValue> to_date_one(const std::string& input, const std::string& pattern) {
        Columns columns;
        columns.emplace_back(string_column({input}));
        columns.emplace_back(constant(string_column({pattern}), 1));
        auto result = SparkDateFunctions::to_date(ctx(), columns);
        EXPECT_TRUE(result.ok()) << result.status();
        if (!result.ok()) {
            return std::nullopt;
        }
        if (result.value()->is_null(0)) {
            return std::nullopt;
        }
        return result.value()->get(0).get_date();
    }

    std::optional<TimestampValue> to_timestamp_one(const std::string& input, const std::string& pattern) {
        Columns columns;
        columns.emplace_back(string_column({input}));
        columns.emplace_back(constant(string_column({pattern}), 1));
        auto result = SparkDateFunctions::to_timestamp(ctx(), columns);
        EXPECT_TRUE(result.ok()) << result.status();
        if (!result.ok()) {
            return std::nullopt;
        }
        if (result.value()->is_null(0)) {
            return std::nullopt;
        }
        return result.value()->get(0).get_timestamp();
    }

    std::optional<int64_t> unix_timestamp_one(const std::string& input, const std::string& pattern) {
        Columns columns;
        columns.emplace_back(string_column({input}));
        columns.emplace_back(constant(string_column({pattern}), 1));
        auto result = SparkDateFunctions::unix_timestamp(ctx(), columns);
        EXPECT_TRUE(result.ok()) << result.status();
        if (!result.ok()) {
            return std::nullopt;
        }
        if (result.value()->is_null(0)) {
            return std::nullopt;
        }
        return result.value()->get(0).get_int64();
    }

    // spark_timestamp_to_<Type>(value, null_on_overflow); std::nullopt is NULL.
    template <LogicalType Type>
    std::optional<int64_t> cast_of(const TimestampValue& value, bool null_on_overflow) {
        Columns columns;
        columns.emplace_back(datetime_column({value}));
        columns.emplace_back(constant(boolean_column({null_on_overflow}), 1));
        auto result = SparkDateFunctions::timestamp_to_integral<Type>(ctx(), columns);
        EXPECT_TRUE(result.ok()) << result.status();
        if (!result.ok() || result.value()->is_null(0)) {
            return std::nullopt;
        }
        return result.value()->get(0).template get<RunTimeCppType<Type>>();
    }

    std::optional<int64_t> unix_of(SparkFn fn, ColumnPtr input) {
        Columns columns;
        columns.emplace_back(std::move(input));
        auto result = fn(ctx(), columns);
        EXPECT_TRUE(result.ok()) << result.status();
        if (!result.ok() || result.value()->is_null(0)) {
            return std::nullopt;
        }
        return result.value()->get(0).get_int64();
    }

    std::optional<std::string> from_unixtime_one(std::optional<int64_t> seconds,
                                                 std::optional<std::string> pattern = std::nullopt) {
        Columns columns;
        auto data = Int64Column::create();
        data->append(seconds.value_or(0));
        if (seconds.has_value()) {
            columns.emplace_back(std::move(data));
        } else {
            auto nulls = NullColumn::create();
            nulls->append(1);
            columns.emplace_back(NullableColumn::create(std::move(data), std::move(nulls)));
        }
        if (pattern.has_value()) {
            columns.emplace_back(constant(string_column({*pattern}), 1));
        }
        auto result = SparkDateFunctions::from_unixtime(ctx(), columns);
        EXPECT_TRUE(result.ok()) << result.status();
        if (!result.ok() || result.value()->is_null(0)) {
            return std::nullopt;
        }
        return string_at(result.value(), 0);
    }
    void expect_format(const TimestampValue& value, const std::string& pattern, const std::string& expected) {
        auto actual = format_one(value, pattern);
        ASSERT_TRUE(actual.has_value()) << pattern;
        EXPECT_EQ(expected, *actual) << pattern;
    }

    void expect_date(const std::string& input, const std::string& pattern, const DateValue& expected) {
        auto actual = to_date_one(input, pattern);
        ASSERT_TRUE(actual.has_value()) << input << " / " << pattern;
        EXPECT_EQ(expected, *actual) << input << " / " << pattern;
    }

    void expect_date_null(const std::string& input, const std::string& pattern) {
        EXPECT_FALSE(to_date_one(input, pattern).has_value()) << input << " / " << pattern;
    }

    void expect_timestamp(const std::string& input, const std::string& pattern, const TimestampValue& expected) {
        auto actual = to_timestamp_one(input, pattern);
        ASSERT_TRUE(actual.has_value()) << input << " / " << pattern;
        EXPECT_EQ(expected, *actual) << input << " / " << pattern;
    }

    void expect_timestamp_null(const std::string& input, const std::string& pattern) {
        EXPECT_FALSE(to_timestamp_one(input, pattern).has_value()) << input << " / " << pattern;
    }

    void expect_unix(const std::string& input, const std::string& pattern, int64_t expected) {
        auto actual = unix_timestamp_one(input, pattern);
        ASSERT_TRUE(actual.has_value()) << input << " / " << pattern;
        EXPECT_EQ(expected, *actual) << input << " / " << pattern;
    }

    void expect_unix_null(const std::string& input, const std::string& pattern) {
        EXPECT_FALSE(unix_timestamp_one(input, pattern).has_value()) << input << " / " << pattern;
    }

    // round_off == std::nullopt is the two argument form (which rounds); it is not a NULL third argument.
    std::optional<double> months_between_one(const TimestampValue& first, const TimestampValue& second,
                                             std::optional<bool> round_off = std::nullopt) {
        Columns columns;
        columns.emplace_back(datetime_column({first}));
        columns.emplace_back(datetime_column({second}));
        if (round_off.has_value()) {
            columns.emplace_back(constant(boolean_column({static_cast<uint8_t>(*round_off ? 1 : 0)}), 1));
        }
        auto result = SparkDateFunctions::months_between(ctx(), columns);
        EXPECT_TRUE(result.ok()) << result.status();
        if (!result.ok() || result.value()->is_null(0)) {
            return std::nullopt;
        }
        return result.value()->get(0).get_double();
    }

    std::optional<double> months_between_null_round_off(const TimestampValue& first, const TimestampValue& second) {
        Columns columns;
        columns.emplace_back(datetime_column({first}));
        columns.emplace_back(datetime_column({second}));
        columns.emplace_back(constant(boolean_column({0}, {1}), 1));
        auto result = SparkDateFunctions::months_between(ctx(), columns);
        EXPECT_TRUE(result.ok()) << result.status();
        if (!result.ok() || result.value()->is_null(0)) {
            return std::nullopt;
        }
        return result.value()->get(0).get_double();
    }

    void expect_months(const TimestampValue& first, const TimestampValue& second, double expected,
                       std::optional<bool> round_off = std::nullopt) {
        auto actual = months_between_one(first, second, round_off);
        ASSERT_TRUE(actual.has_value()) << first.to_string() << " / " << second.to_string();
        EXPECT_DOUBLE_EQ(expected, *actual) << first.to_string() << " / " << second.to_string();
    }

    void expect_months_null(const TimestampValue& first, const TimestampValue& second,
                            std::optional<bool> round_off = std::nullopt) {
        EXPECT_FALSE(months_between_one(first, second, round_off).has_value())
                << first.to_string() << " / " << second.to_string();
    }

    std::shared_ptr<RuntimeState> _state;
    std::unique_ptr<FunctionUtils> _utils;
};

TEST_F(SparkDateFunctionsTest, formatGoldenTable) {
    // 2026-01-05 is a Monday; the session timezone is Asia/Shanghai (UTC+8, abbreviation CST).
    const TimestampValue monday = TimestampValue::create(2026, 1, 5, 13, 0, 0, 123456);

    // Rows pinned by the Spark LEGACY measurement table.
    expect_format(monday, "u", "1");
    expect_format(monday, "D F W", "5 1 2");
    expect_format(monday, "a h k K", "PM 1 13 1");
    expect_format(monday, "z XXX Z", "CST +08:00 +0800");
    // S is the millisecond field padded to the letter count: 123456us -> 123ms -> 000123.
    expect_format(monday, "yyyy-MM-dd HH:mm:ss.SSSSSS", "2026-01-05 13:00:00.000123");

    const TimestampValue year_end = TimestampValue::create(2026, 12, 29, 0, 0, 0);
    expect_format(year_end, "YYYY-ww", "2027-01");

    const TimestampValue epoch = TimestampValue::create(1970, 1, 1, 0, 0, 0);
    expect_format(epoch, "YYYY-MM-dd u", "1970-01-01 4");
    expect_format(epoch, "HH:mm:ss k h K", "00:00:00 24 12 0");
}

TEST_F(SparkDateFunctionsTest, formatLettersAndLiterals) {
    const TimestampValue monday = TimestampValue::create(2026, 1, 5, 13, 0, 0, 123456);

    expect_format(monday, "yyyy", "2026");
    expect_format(monday, "yy", "26");
    expect_format(monday, "MMM MMMM E EEEE", "Jan January Mon Monday");
    expect_format(monday, "G y", "AD 2026");
    // SimpleDateFormat(Locale.US) uses the short era name for every G count.
    expect_format(monday, "GGGG", "AD");
    expect_format(monday, "'year' yyyy 'o''clock'", "year 2026 o'clock");
    expect_format(monday, "yyyy''MM", "2026'01");
    // S is a minimum width: more letters only add zero padding.
    expect_format(monday, "S", "123");
    expect_format(monday, "SSSS", "0123");
}

TEST_F(SparkDateFunctionsTest, yearRunDigitsFollowSpark) {
    // SimpleDateFormat: `yy` is the two-digit year, every other `y` count renders exactly that
    // many digits with zero padding rather than truncating or widening to four digits.
    const TimestampValue year_2024 = TimestampValue::create(2024, 2, 29, 0, 0, 0);
    const TimestampValue year_999 = TimestampValue::create(999, 1, 1, 0, 0, 0);
    expect_format(year_2024, "yyyyy", "02024");
    expect_format(year_2024, "yy", "24");
    expect_format(year_999, "y", "999");
    expect_format(year_999, "yyy", "999");
    expect_format(year_999, "yyyy", "0999");
    expect_format(year_999, "yyyyyy", "000999");

    // Parsing consumes the run of digits and resolves the same years.
    expect_timestamp("00999-02-03", "yyyyy-MM-dd", TimestampValue::create(999, 2, 3, 0, 0, 0));
    expect_timestamp("000999-02-03", "yyyyyy-MM-dd", TimestampValue::create(999, 2, 3, 0, 0, 0));
    expect_date("999-02-03", "yyy-MM-dd", DateValue::create(999, 2, 3));
}

TEST_F(SparkDateFunctionsTest, constantZoneFreePatternFormatsColumnRows) {
    // A constant pattern without z/Z/X must not depend on any timezone lookup, and formatting
    // several rows reuses one output buffer.
    const std::vector<TimestampValue> values = {
            TimestampValue::create(2026, 1, 5, 13, 14, 15, 123456),
            TimestampValue::create(2026, 12, 29, 0, 0, 0, 0),
            TimestampValue::create(2024, 2, 29, 23, 59, 59, 999999),
    };
    Columns columns;
    columns.emplace_back(datetime_column(values));
    columns.emplace_back(constant(string_column({"yyyy-MM-dd HH:mm:ss.SSS"}), values.size()));
    auto result = SparkDateFunctions::date_format(ctx(), columns);
    ASSERT_TRUE(result.ok()) << result.status();
    ASSERT_FALSE(result.value()->is_constant());
    ASSERT_EQ(values.size(), result.value()->size());
    EXPECT_EQ("2026-01-05 13:14:15.123", string_at(result.value(), 0));
    EXPECT_EQ("2026-12-29 00:00:00.000", string_at(result.value(), 1));
    EXPECT_EQ("2024-02-29 23:59:59.999", string_at(result.value(), 2));
}

TEST_F(SparkDateFunctionsTest, derivedCalendarFieldsAtBoundaries) {
    // Locale.US weeks start on Sunday and week 1 contains January 1, so the last days of 2026
    // belong to week 1 of 2027.
    const TimestampValue year_end = TimestampValue::create(2026, 12, 31, 0, 0, 0);
    expect_format(year_end, "YYYY-ww W D F u E", "2027-01 5 365 5 4 Thu");

    // First day of February 2026 is a Sunday, so it starts week 1 of the month.
    const TimestampValue first_day = TimestampValue::create(2026, 2, 1, 0, 0, 0);
    expect_format(first_day, "YYYY-ww W D F u E k K h a", "2026-06 1 32 1 7 Sun 24 0 12 AM");

    // Last day of February 2026 is a Saturday, and the 23:59:59 hour exercises PM/12-hour forms.
    const TimestampValue last_day = TimestampValue::create(2026, 2, 28, 23, 59, 59);
    expect_format(last_day, "YYYY-ww W D F u E k K h a", "2026-09 4 59 4 6 Sat 23 11 11 PM");
}

TEST_F(SparkDateFunctionsTest, invalidPatternReportsSparkError) {
    auto run = [&](const std::string& pattern) {
        Columns columns;
        columns.emplace_back(datetime_column({TimestampValue::create(2026, 1, 5, 0, 0, 0)}));
        columns.emplace_back(constant(string_column({pattern}), 1));
        return SparkDateFunctions::date_format(ctx(), columns);
    };

    auto illegal = run("Q");
    ASSERT_FALSE(illegal.ok());
    EXPECT_NE(std::string::npos, illegal.status().message().find("Illegal pattern character 'Q'"));

    auto unterminated = run("yyyy 'oops");
    ASSERT_FALSE(unterminated.ok());
    EXPECT_NE(std::string::npos, unterminated.status().message().find("Unterminated quote"));

    auto iso = run("XXXX");
    ASSERT_FALSE(iso.ok());
    EXPECT_NE(std::string::npos, iso.status().message().find("ISO 8601"));
}

TEST_F(SparkDateFunctionsTest, invalidConstantPatternFailsEvenWhenAllRowsNull) {
    // Spark builds the formatter eagerly, so an invalid pattern fails even if no row is parsed.
    Columns columns;
    columns.emplace_back(ColumnHelper::create_const_null_column(4));
    columns.emplace_back(constant(string_column({"Q"}), 4));
    auto result = SparkDateFunctions::to_date(ctx(), columns);
    ASSERT_FALSE(result.ok());
    EXPECT_NE(std::string::npos, result.status().message().find("Illegal pattern character 'Q'"));
}

TEST_F(SparkDateFunctionsTest, nullArgumentsYieldNull) {
    Columns columns;
    columns.emplace_back(string_column({"2026-01-05", "2026-01-06"}, {1, 0}));
    columns.emplace_back(constant(string_column({"yyyy-MM-dd"}), 2));
    auto result = SparkDateFunctions::to_date(ctx(), columns);
    ASSERT_TRUE(result.ok()) << result.status();
    ASSERT_TRUE(result.value()->is_nullable());
    EXPECT_TRUE(result.value()->is_null(0));
    EXPECT_FALSE(result.value()->is_null(1));
    EXPECT_EQ(DateValue::create(2026, 1, 6), result.value()->get(1).get_date());

    Columns null_pattern;
    null_pattern.emplace_back(string_column({"2026-01-05"}));
    null_pattern.emplace_back(varchar_const_null(1));
    auto null_pattern_result = SparkDateFunctions::to_date(ctx(), null_pattern);
    ASSERT_TRUE(null_pattern_result.ok()) << null_pattern_result.status();
    EXPECT_TRUE(null_pattern_result.value()->is_null(0));
}

TEST_F(SparkDateFunctionsTest, variablePatternColumnCompilesPerRow) {
    Columns columns;
    columns.emplace_back(datetime_column(
            {TimestampValue::create(2026, 1, 5, 13, 0, 0), TimestampValue::create(2026, 12, 29, 0, 0, 0)}));
    columns.emplace_back(string_column({"yyyy", "YYYY-ww"}));
    auto result = SparkDateFunctions::date_format(ctx(), columns);
    ASSERT_TRUE(result.ok()) << result.status();
    ASSERT_FALSE(result.value()->is_constant());
    EXPECT_EQ("2026", string_at(result.value(), 0));
    EXPECT_EQ("2027-01", string_at(result.value(), 1));
}

TEST_F(SparkDateFunctionsTest, constantInputFoldsToConstant) {
    Columns columns;
    columns.emplace_back(constant(datetime_column({TimestampValue::create(2026, 1, 5, 13, 0, 0)}), 3));
    columns.emplace_back(constant(string_column({"yyyy-MM-dd"}), 3));
    auto result = SparkDateFunctions::date_format(ctx(), columns);
    ASSERT_TRUE(result.ok()) << result.status();
    ASSERT_TRUE(result.value()->is_constant());
    EXPECT_EQ("2026-01-05", string_at(result.value(), 0));
}

TEST_F(SparkDateFunctionsTest, toDateLegacyParsing) {
    // `mm` is the minute field, so the month is missing and defaults to January.
    expect_date("2026-03-05", "yyyy-mm-dd", DateValue::create(2026, 1, 5));
    expect_date("2026-01-05abc", "yyyy-MM-dd", DateValue::create(2026, 1, 5));
    expect_date("2026-1-5", "yyyy-MM-dd", DateValue::create(2026, 1, 5));
    expect_date("05", "dd", DateValue::create(1970, 1, 5));
    // Textual month/day names parse in both short and long form regardless of the letter count.
    expect_date("January 5, 2026", "MMMM d, yyyy", DateValue::create(2026, 1, 5));
    expect_date("Jan 5, 2026", "MMMM d, yyyy", DateValue::create(2026, 1, 5));
    expect_date("Monday, January 5, 2026", "EEEE, MMMM d, yyyy", DateValue::create(2026, 1, 5));
    expect_date("Mon, Jan 5, 2026", "EEEE, MMMM d, yyyy", DateValue::create(2026, 1, 5));

    expect_date_null("2026-13-01", "yyyy-MM-dd");
    expect_date_null("2026-02-30", "yyyy-MM-dd");
    expect_date_null("bad", "yyyy-MM-dd");
    expect_date_null("", "yyyy-MM-dd");

    // Week/day-name fields follow SimpleDateFormat Locale.US: Sunday-first weeks, minimalDays=1.
    expect_date("2026-04-Wed", "yyyy-MM-E", DateValue::create(2026, 4, 1));
    expect_date("2026-04-2", "yyyy-MM-W", DateValue::create(2026, 4, 5));
    expect_date_null("2026-04-1", "yyyy-MM-W");
    expect_date_null("2026-04-6", "yyyy-MM-W");
    expect_date("2027-01-1", "Y-ww-u", DateValue::create(2026, 12, 28));
    // A missing weekday defaults to Sunday (Locale.US first day of week).
    expect_date("2026-1", "Y-ww", DateValue::create(2025, 12, 28));
    expect_date("2026-04-2", "yyyy-MM-F", DateValue::create(2026, 4, 12));
    expect_date("7", "u", DateValue::create(1970, 1, 4));
    expect_date_null("0", "u");
    expect_date_null("8", "u");

    // Two-digit years use the 80-year window; these values are far from its boundary.
    expect_date("99-12-31", "yy-MM-dd", DateValue::create(1999, 12, 31));
    expect_date("00-01-01", "yy-MM-dd", DateValue::create(2000, 1, 1));
}

// The review (I7) dates. A calendar resolves the time from the explicit year and day of month, so a week,
// day-of-year or day-of-week-in-month letter that accompanies `MM-dd` is only validated against that date
// (Spark 3.5.2 LEGACY; simpleDateFormat with lenient=false). A pattern that names only the week-year `Y`
// builds the date from the week fields and ignores the month and day of month entirely.
TEST_F(SparkDateFunctionsTest, explicitDayOfMonthWinsOverWeekAndDayOfYearFields) {
    expect_date("2024-02-29 09", "yyyy-MM-dd w", DateValue::create(2024, 2, 29));
    expect_date("2024-02-29 5", "yyyy-MM-dd W", DateValue::create(2024, 2, 29));
    expect_date("2024-02-29 5", "yyyy-MM-dd F", DateValue::create(2024, 2, 29));
    expect_date("2024-02-29 060", "yyyy-MM-dd DDD", DateValue::create(2024, 2, 29));
    expect_timestamp("2024-02-29 13:45:56 09", "yyyy-MM-dd HH:mm:ss w",
                     TimestampValue::create(2024, 2, 29, 13, 45, 56));

    // The remaining letters still reject a value that contradicts the explicit date.
    expect_date_null("2024-02-29 08", "yyyy-MM-dd w");
    expect_date_null("2024-02-29 200", "yyyy-MM-dd DDD");
    expect_date_null("2024-02-29 2", "yyyy-MM-dd u");
    expect_date_null("2024-02-29 09 5", "yyyy-MM-dd w u");

    // `Y` without `y`: the date is the start of week 1 of the week-year, whatever month and day say.
    expect_date("2023-12-31", "Y-MM-dd", DateValue::create(2023, 1, 1));
    expect_date("2024-02-29", "Y-MM-dd", DateValue::create(2023, 12, 31));
}

TEST_F(SparkDateFunctionsTest, toTimestampLegacyParsing) {
    expect_timestamp("2026-01-05 13:00:00", "yyyy-MM-dd HH:mm:ss", TimestampValue::create(2026, 1, 5, 13, 0, 0));
    expect_timestamp("2026-01-05", "yyyy-MM-dd", TimestampValue::create(2026, 1, 5, 0, 0, 0));
    expect_timestamp("2026-03-05", "yyyy-mm-dd", TimestampValue::create(2026, 1, 5, 0, 3, 0));
    expect_timestamp("2026-01-05 13:00:00 trailing", "yyyy-MM-dd HH:mm:ss",
                     TimestampValue::create(2026, 1, 5, 13, 0, 0));

    // S parses as the literal millisecond field; six digits overflow it and fail (LEGACY, ansi=false -> NULL).
    expect_timestamp("2026-01-05 00:00:00.123", "yyyy-MM-dd HH:mm:ss.SSS",
                     TimestampValue::create(2026, 1, 5, 0, 0, 0, 123000));
    expect_timestamp_null("2026-01-05 00:00:00.123456", "yyyy-MM-dd HH:mm:ss.SSSSSS");

    // A timezone in the pattern is converted to the session timezone (Asia/Shanghai).
    expect_timestamp("2026-01-05 13:00:00 +0000", "yyyy-MM-dd HH:mm:ss Z",
                     TimestampValue::create(2026, 1, 5, 21, 0, 0));
    // "GMT+hh:mm" is the one form that accepts a single hour digit (Java's subParseNumericZone).
    expect_timestamp("2026-01-05 13:00:00 GMT+8:00", "yyyy-MM-dd HH:mm:ss Z",
                     TimestampValue::create(2026, 1, 5, 13, 0, 0));
    expect_timestamp("2026-01-05 13:00:00 +08:00", "yyyy-MM-dd HH:mm:ss XXX",
                     TimestampValue::create(2026, 1, 5, 13, 0, 0));
    expect_timestamp("2026-01-05T05:00:00Z", "yyyy-MM-dd'T'HH:mm:ssXXX",
                     TimestampValue::create(2026, 1, 5, 13, 0, 0));
}

// The review (I2/I3) expressions. Spark 3.5.2 with timeParserPolicy=LEGACY parses an explicit pattern with
// SimpleDateFormat, which needs every field of the pattern and a year >= 1, so these inputs are NULL; a
// pre-1970 timestamp is a negative epoch second count. MySQL's str_to_date accepts the first four inputs and
// clamps the pre-1970 one to 0, which is why the FE rewrite must not use it for parsing.
TEST_F(SparkDateFunctionsTest, parsingRejectsIncompleteInputAndKeepsNegativeEpoch) {
    expect_timestamp_null("2024-01-05", "yyyy-MM-dd HH:mm:ss");
    expect_unix_null("2024-01-05", "yyyy-MM-dd HH:mm:ss");
    expect_date_null("2024-01-05 xx", "yyyy-MM-dd HH");
    expect_timestamp_null("2024-01-5 10:00", "yyyy-MM-dd HH:mm:ss");
    expect_date_null("0000-01-05", "yyyy-MM-dd");
    // SimpleDateFormat is lenient about the number of digits, but it still consumes the whole pattern, and
    // trailing text after the last field is allowed.
    expect_date("2026-1-5", "yyyy-MM-dd", DateValue::create(2026, 1, 5));
    expect_timestamp("2024-01-05 10:00:00 trailing", "yyyy-MM-dd HH:mm:ss",
                     TimestampValue::create(2024, 1, 5, 10, 0, 0));
    // The empty pattern consumes no character, which SimpleDateFormat rejects as unparseable.
    expect_date_null("", "");

    expect_unix("1969-12-31 23:59:00", "yyyy-MM-dd HH:mm:ss", -28860);
    expect_unix("1900-01-01 00:00:00", "yyyy-MM-dd HH:mm:ss", -2209017943);
}

TEST_F(SparkDateFunctionsTest, monthsBetweenSparkReferenceValues) {
    // The values measured with Spark 3.5.2 (ansi=false, timeParserPolicy=LEGACY).
    expect_months(ts(2021, 3, 1), ts(2021, 1, 1), 2.0);
    expect_months(ts(2021, 3, 1), ts(2021, 1, 2), 1.96774194);
    expect_months(ts(2021, 3, 31), ts(2021, 1, 31), 2.0);
    expect_months(ts(2021, 3, 1, 12, 0, 0), ts(2021, 1, 1, 23, 59, 59), 2.0);
    expect_months(ts(2021, 1, 2), ts(2021, 3, 1), -1.96774194);
    // DATE arguments are the same timestamps at midnight.
    expect_months(ts(2021, 3, 1), ts(2021, 1, 2), 1.96774194);
    expect_months(ts(2020, 2, 29), ts(2020, 1, 31), 1.0);
    expect_months(ts(2021, 2, 28), ts(2020, 2, 28), 12.0);
    expect_months(ts(2021, 2, 28), ts(2021, 1, 31), 1.0);
    expect_months(ts(2021, 3, 31), ts(2020, 2, 29), 13.0);
    expect_months(ts(2021, 3, 1, 12, 0, 0), ts(2021, 1, 1), 2.0);
    // A year boundary with a partial month.
    expect_months(ts(2021, 1, 15), ts(2020, 12, 31), 0.48387097);
    expect_months(ts(2021, 1, 1), ts(2020, 1, 1), 12.0);

    // The third argument makes the rounding explicit: true is the two argument result, false is unrounded.
    expect_months(ts(2021, 3, 1), ts(2021, 1, 2), 1.96774194, true);
    expect_months(ts(2021, 3, 1), ts(2021, 1, 2), 1.967741935483871, false);
    expect_months(ts(2021, 1, 2), ts(2021, 3, 1), -1.967741935483871, false);
}

TEST_F(SparkDateFunctionsTest, monthsBetweenSameDayAndLastDayRules) {
    // The same day of month is a whole number of months, whatever the time of day.
    expect_months(ts(2021, 3, 1, 23, 59, 59), ts(2021, 1, 1), 2.0);
    expect_months(ts(2021, 3, 1), ts(2021, 1, 1, 23, 59, 59), 2.0);
    // Two last days of month are a whole number of months as well (leap February included).
    expect_months(ts(2021, 3, 31, 23, 59, 59), ts(2021, 1, 31), 2.0);
    expect_months(ts(2020, 2, 29), ts(2020, 1, 31, 12, 0, 0), 1.0);
    expect_months(ts(2021, 3, 31), ts(2020, 2, 29, 23, 59, 59), 13.0);
    // A last day against a non-last day keeps the fractional part: 1 - 2/31 = 0.93548387.
    expect_months(ts(2021, 2, 28), ts(2021, 1, 30), 0.93548387);
}

TEST_F(SparkDateFunctionsTest, monthsBetweenFractionOfA31DayMonth) {
    // 43200 seconds out of 31 days is 1/62: 2 - 1/62 = 1.9838709677419355.
    expect_months(ts(2021, 3, 1, 12, 0, 0), ts(2021, 1, 2), 1.98387097);
    expect_months(ts(2021, 3, 1, 12, 0, 0), ts(2021, 1, 2), 1.9838709677419355, false);
    // Microseconds are dropped (Spark truncates the time of day to whole seconds).
    expect_months(ts(2021, 3, 1, 12, 0, 0, 999999), ts(2021, 1, 2), 1.98387097);
    // A later time on the first date adds to the fraction: 2 - 1/2678400 rounds to 1.99999963.
    expect_months(ts(2021, 3, 1, 23, 59, 59), ts(2021, 1, 2), 1.99999963);
}

// Spark 3.5.2, session time zone Asia/Shanghai (drafts/be/sp1.out): no clamping before 1970.
TEST_F(SparkDateFunctionsTest, unixTimestampOfDatetimeBefore1970) {
    EXPECT_EQ(-302472000, unix_of(SparkDateFunctions::unix_timestamp_datetime, datetime_column({ts(1960, 6, 1, 12)})));
    EXPECT_EQ(-315648000, unix_of(SparkDateFunctions::unix_timestamp_date, date_column({DateValue::create(1960, 1, 1)})));
    EXPECT_EQ(-28860, unix_of(SparkDateFunctions::unix_timestamp_default_format, string_column({"1969-12-31 23:59:00"})));
    // to_unix_timestamp(TIMESTAMP) is the same function
    EXPECT_EQ(-28860, unix_of(SparkDateFunctions::unix_timestamp_datetime, datetime_column({ts(1969, 12, 31, 23, 59)})));
}

// Java ZonedDateTime.ofLocal for TIMESTAMP and LocalDate.atStartOfDay for DATE (Asia/Shanghai DST 1940, 1986).
TEST_F(SparkDateFunctionsTest, unixTimestampDaylightSavingFollowsJava) {
    // gap 02:00 -> 03:00: 02:30 means 03:30 CDT
    EXPECT_EQ(515529000, unix_of(SparkDateFunctions::unix_timestamp_datetime, datetime_column({ts(1986, 5, 4, 2, 30)})));
    // overlap 02:00 -> 01:00: the earlier offset
    EXPECT_EQ(527013000, unix_of(SparkDateFunctions::unix_timestamp_datetime, datetime_column({ts(1986, 9, 14, 1, 30)})));
    // midnight skipped: the day starts at 01:00
    EXPECT_EQ(-933667200, unix_of(SparkDateFunctions::unix_timestamp_date, date_column({DateValue::create(1940, 6, 1)})));
    EXPECT_EQ(-933665400, unix_of(SparkDateFunctions::unix_timestamp_datetime, datetime_column({ts(1940, 6, 1, 0, 30)})));
    EXPECT_EQ(515520000, unix_of(SparkDateFunctions::unix_timestamp_date, date_column({DateValue::create(1986, 5, 4)})));
    // the local mean time +08:05:43 before 1901 and the DATETIME range ends
    EXPECT_EQ(-62135625943, unix_of(SparkDateFunctions::unix_timestamp_datetime, datetime_column({ts(1, 1, 1)})));
    EXPECT_EQ(253402271999, unix_of(SparkDateFunctions::unix_timestamp_datetime, datetime_column({ts(9999, 12, 31, 23, 59, 59)})));
}

// Spark 3.5.2 LEGACY parses with SimpleDateFormat: a wall time inside a DST gap is NULL, and a
// repeated wall time takes the standard offset, which the z/Z letters then print.
TEST_F(SparkDateFunctionsTest, legacyParsingRejectsGapsAndUsesTheStandardOffsetOnOverlap) {
    expect_timestamp_null("1986-05-04 02:30:00", "yyyy-MM-dd HH:mm:ss");
    expect_date_null("1986-05-04 02:30:00", "yyyy-MM-dd HH:mm:ss");
    expect_unix_null("1986-05-04 02:30:00", "yyyy-MM-dd HH:mm:ss");
    expect_timestamp_null("1940-06-01 00:30:00", "yyyy-MM-dd HH:mm:ss");
    expect_date_null("1940-06-01 00:30:00", "yyyy-MM-dd HH:mm:ss");
    expect_unix_null("1940-06-01 00:30:00", "yyyy-MM-dd HH:mm:ss");
    expect_timestamp("1986-09-14 01:30:00", "yyyy-MM-dd HH:mm:ss", ts(1986, 9, 14, 1, 30));
    expect_unix("1986-09-14 01:30:00", "yyyy-MM-dd HH:mm:ss", 527016600);
    expect_format(ts(1986, 9, 14, 1, 30), "yyyy-MM-dd HH:mm:ss Z", "1986-09-14 01:30:00 +0800");
    expect_format(ts(1986, 9, 14, 1, 30), "z", "CST");
}
// CAST(TIMESTAMP AS integral), spark.sql.ansi.enabled=false, session time zone Asia/Shanghai. Expected values are
// the Spark 3.5.2 (null_on_overflow=false) and Spark 4.2.0 (true) results of research/evidence-p1/expected.md V1
// and of drafts-p1/be/harness (oracle-*.out); the harness compares the same kernel with 7030 more seconds values.
TEST_F(SparkDateFunctionsTest, timestampToIntegralKeepsLowBitsInSpark35) {
    // 2300-01-01 00:00:00 is 10413763200 s
    EXPECT_EQ(1823828608, cast_of<TYPE_INT>(ts(2300, 1, 1), false));
    EXPECT_EQ(10413763200, cast_of<TYPE_BIGINT>(ts(2300, 1, 1), false));
    EXPECT_EQ(27264, cast_of<TYPE_SMALLINT>(ts(2300, 1, 1), false));
    EXPECT_EQ(-128, cast_of<TYPE_TINYINT>(ts(2300, 1, 1), false));
    // 1900-01-01 00:00:00 is -2209017943 s (local mean time +08:05:43)
    EXPECT_EQ(2085949353, cast_of<TYPE_INT>(ts(1900, 1, 1), false));
    EXPECT_EQ(-2209017943, cast_of<TYPE_BIGINT>(ts(1900, 1, 1), false));
    EXPECT_EQ(4009, cast_of<TYPE_SMALLINT>(ts(1900, 1, 1), false));
    EXPECT_EQ(-87, cast_of<TYPE_TINYINT>(ts(1900, 1, 1), false));
    // the int boundaries wrap
    EXPECT_EQ(2147483647, cast_of<TYPE_INT>(ts(2038, 1, 19, 11, 14, 7), false));
    EXPECT_EQ(-2147483648, cast_of<TYPE_INT>(ts(2038, 1, 19, 11, 14, 8), false));
    EXPECT_EQ(-2147483648, cast_of<TYPE_INT>(ts(1901, 12, 14, 4, 45, 52), false));
    EXPECT_EQ(2147483647, cast_of<TYPE_INT>(ts(1901, 12, 14, 4, 45, 51), false));
    // tinyint and smallint boundaries
    EXPECT_EQ(127, cast_of<TYPE_TINYINT>(ts(1970, 1, 1, 8, 2, 7), false));
    EXPECT_EQ(-128, cast_of<TYPE_TINYINT>(ts(1970, 1, 1, 8, 2, 8), false));
    EXPECT_EQ(32767, cast_of<TYPE_SMALLINT>(ts(1970, 1, 1, 17, 6, 7), false));
    EXPECT_EQ(-32768, cast_of<TYPE_SMALLINT>(ts(1970, 1, 1, 17, 6, 8), false));
}

TEST_F(SparkDateFunctionsTest, timestampToIntegralIsNullWhenOutOfRangeInSpark42) {
    EXPECT_EQ(kNullResult, cast_of<TYPE_INT>(ts(2300, 1, 1), true));
    EXPECT_EQ(10413763200, cast_of<TYPE_BIGINT>(ts(2300, 1, 1), true));
    EXPECT_EQ(kNullResult, cast_of<TYPE_SMALLINT>(ts(2300, 1, 1), true));
    EXPECT_EQ(kNullResult, cast_of<TYPE_TINYINT>(ts(2300, 1, 1), true));
    EXPECT_EQ(kNullResult, cast_of<TYPE_INT>(ts(1900, 1, 1), true));
    EXPECT_EQ(-2209017943, cast_of<TYPE_BIGINT>(ts(1900, 1, 1), true));
    EXPECT_EQ(kNullResult, cast_of<TYPE_SMALLINT>(ts(1900, 1, 1), true));
    EXPECT_EQ(kNullResult, cast_of<TYPE_TINYINT>(ts(1900, 1, 1), true));
    // last value that fits / first value that does not
    EXPECT_EQ(2147483647, cast_of<TYPE_INT>(ts(2038, 1, 19, 11, 14, 7), true));
    EXPECT_EQ(kNullResult, cast_of<TYPE_INT>(ts(2038, 1, 19, 11, 14, 8), true));
    EXPECT_EQ(-2147483648, cast_of<TYPE_INT>(ts(1901, 12, 14, 4, 45, 52), true));
    EXPECT_EQ(kNullResult, cast_of<TYPE_INT>(ts(1901, 12, 14, 4, 45, 51), true));
    EXPECT_EQ(127, cast_of<TYPE_TINYINT>(ts(1970, 1, 1, 8, 2, 7), true));
    EXPECT_EQ(kNullResult, cast_of<TYPE_TINYINT>(ts(1970, 1, 1, 8, 2, 8), true));
    EXPECT_EQ(32767, cast_of<TYPE_SMALLINT>(ts(1970, 1, 1, 17, 6, 7), true));
    EXPECT_EQ(kNullResult, cast_of<TYPE_SMALLINT>(ts(1970, 1, 1, 17, 6, 8), true));
}

TEST_F(SparkDateFunctionsTest, timestampToIntegralFloorsTheFraction) {
    // Math.floorDiv(micros, 1000000): a fraction never moves the value down past the second it belongs to
    EXPECT_EQ(-28801, cast_of<TYPE_INT>(ts(1969, 12, 31, 23, 59, 59, 500000), false));
    EXPECT_EQ(0, cast_of<TYPE_INT>(ts(1970, 1, 1, 8, 0, 0, 999000), false));
    EXPECT_EQ(-1, cast_of<TYPE_BIGINT>(ts(1970, 1, 1, 7, 59, 59, 999000), false));
    EXPECT_EQ(-28801, cast_of<TYPE_INT>(ts(1969, 12, 31, 23, 59, 59, 500000), true));
    EXPECT_EQ(0, cast_of<TYPE_INT>(ts(1970, 1, 1, 8, 0, 0, 999000), true));
}

// The wall clock to instant rule is the one of unix_timestamp(DATETIME): ZonedDateTime.ofLocal (a gap moves
// forward, an overlap takes the earlier offset). Spark 3.5.2 and 4.2.0 give the same for the TIMESTAMP literals.
TEST_F(SparkDateFunctionsTest, timestampToIntegralDaylightSavingFollowsJava) {
    EXPECT_EQ(515529000, cast_of<TYPE_BIGINT>(ts(1986, 5, 4, 2, 30), false));  // gap
    EXPECT_EQ(527013000, cast_of<TYPE_BIGINT>(ts(1986, 9, 14, 1, 30), false)); // overlap
    EXPECT_EQ(-933665400, cast_of<TYPE_BIGINT>(ts(1940, 6, 1, 0, 30), false));
    EXPECT_EQ(515529000,
              unix_of(SparkDateFunctions::unix_timestamp_datetime, datetime_column({ts(1986, 5, 4, 2, 30)})));
}

TEST_F(SparkDateFunctionsTest, timestampToIntegralNullsAndConstants) {
    Columns columns;
    columns.emplace_back(
            datetime_column({ts(1970, 1, 1, 8, 0, 5), ts(1970, 1, 1, 8), ts(1970, 1, 1, 8, 2, 8)}, {0, 1, 0}));
    columns.emplace_back(constant(boolean_column({1}), 3));
    auto result = SparkDateFunctions::timestamp_to_integral<TYPE_TINYINT>(ctx(), columns);
    ASSERT_TRUE(result.ok()) << result.status();
    ASSERT_EQ(3, result.value()->size());
    EXPECT_EQ(5, result.value()->get(0).get_int8());
    EXPECT_TRUE(result.value()->is_null(1)); // NULL input
    EXPECT_TRUE(result.value()->is_null(2)); // 128 does not fit a TINYINT in Spark 4.2

    // a NULL flag is NULL, a non constant flag is read per row
    Columns per_row;
    per_row.emplace_back(datetime_column({ts(2300, 1, 1), ts(2300, 1, 1), ts(2300, 1, 1)}));
    per_row.emplace_back(boolean_column({0, 1, 0}, {0, 0, 1}));
    auto mixed = SparkDateFunctions::timestamp_to_integral<TYPE_SMALLINT>(ctx(), per_row);
    ASSERT_TRUE(mixed.ok()) << mixed.status();
    EXPECT_EQ(27264, mixed.value()->get(0).get_int16());
    EXPECT_TRUE(mixed.value()->is_null(1));
    EXPECT_TRUE(mixed.value()->is_null(2));

    // an all constant call stays constant
    Columns all_const;
    all_const.emplace_back(constant(datetime_column({ts(2300, 1, 1)}), 4));
    all_const.emplace_back(constant(boolean_column({0}), 4));
    auto folded = SparkDateFunctions::timestamp_to_integral<TYPE_INT>(ctx(), all_const);
    ASSERT_TRUE(folded.ok()) << folded.status();
    EXPECT_TRUE(folded.value()->is_constant());
    EXPECT_EQ(4, folded.value()->size());
    EXPECT_EQ(1823828608, folded.value()->get(3).get_int32());

    Columns wrong_arity;
    wrong_arity.emplace_back(datetime_column({ts(2300, 1, 1)}));
    EXPECT_FALSE(SparkDateFunctions::timestamp_to_integral<TYPE_INT>(ctx(), wrong_arity).ok());
}

// Batch 18 (audit-b18.md, M5/S7): spark_timestamp_to_micros is the microseconds of the session wall clock as an
// instant, the base of CAST(TIMESTAMP AS DOUBLE/DECIMAL/BOOLEAN) and EXTRACT(SECOND ...). Asia/Shanghai: the epoch is
// 1970-01-01 08:00; a fraction before the epoch stays exact (b18_cast_ts_frac: -28800.000001 seconds for
// 1969-12-31 23:59:59.999999); 0001-01-01 uses the local mean time of the zone (me_ts_min_castdbl: -6.2135625943E10).
TEST_F(SparkDateFunctionsTest, timestampToMicros) {
    Columns columns;
    columns.emplace_back(datetime_column({ts(1970, 1, 1, 8), ts(1970, 1, 1), ts(1969, 12, 31, 23, 59, 59, 999999),
                                          ts(2026, 1, 2, 3, 4, 5, 123456), ts(1, 1, 1), ts(1970, 1, 1)},
                                         {0, 0, 0, 0, 0, 1}));
    auto result = SparkDateFunctions::timestamp_to_micros(ctx(), columns);
    ASSERT_TRUE(result.ok()) << result.status();
    ASSERT_EQ(6, result.value()->size());
    EXPECT_EQ(0, result.value()->get(0).get_int64());
    EXPECT_EQ(-28800000000LL, result.value()->get(1).get_int64());
    EXPECT_EQ(-28800000001LL, result.value()->get(2).get_int64());
    EXPECT_EQ(1767294245123456LL, result.value()->get(3).get_int64());
    EXPECT_EQ(-62135625943000000LL, result.value()->get(4).get_int64());
    EXPECT_TRUE(result.value()->is_null(5));

    Columns all_const;
    all_const.emplace_back(constant(datetime_column({ts(1970, 1, 1, 8, 0, 1)}), 3));
    auto folded = SparkDateFunctions::timestamp_to_micros(ctx(), all_const);
    ASSERT_TRUE(folded.ok()) << folded.status();
    EXPECT_TRUE(folded.value()->is_constant());
    EXPECT_EQ(1000000, folded.value()->get(2).get_int64());

    Columns wrong_arity;
    EXPECT_FALSE(SparkDateFunctions::timestamp_to_micros(ctx(), wrong_arity).ok());
}

// Without a runtime state (a unit test context, or an operator that has none) the session time zone is UTC.
TEST(SparkDateFunctionsNoStateTest, timestampToIntegralFallsBackToUtc) {
    std::unique_ptr<FunctionContext> no_state(FunctionContext::create_test_context());
    Columns columns;
    columns.emplace_back(datetime_column({ts(1970, 1, 1, 0, 0, 1), ts(1969, 12, 31, 23, 59, 59)}));
    columns.emplace_back(constant(boolean_column({0}), 2));
    auto result = SparkDateFunctions::timestamp_to_integral<TYPE_INT>(no_state.get(), columns);
    ASSERT_TRUE(result.ok()) << result.status();
    EXPECT_EQ(1, result.value()->get(0).get_int32());
    EXPECT_EQ(-1, result.value()->get(1).get_int32());
}

TEST_F(SparkDateFunctionsTest, unixTimestampOneStringArgument) {
    EXPECT_EQ(-28860, unix_of(SparkDateFunctions::unix_timestamp_default_format, string_column({"1969-12-31 23:59:00.5"})));
    EXPECT_FALSE(unix_of(SparkDateFunctions::unix_timestamp_default_format, string_column({"bad"})).has_value());
    EXPECT_FALSE(unix_of(SparkDateFunctions::unix_timestamp_default_format, string_column({"1969-12-31"})).has_value());
    EXPECT_FALSE(unix_of(SparkDateFunctions::unix_timestamp_default_format, string_column({"x"}, {1})).has_value());
}

TEST_F(SparkDateFunctionsTest, fromUnixtimeNegative) {
    EXPECT_EQ("1969-12-31 23:59:00", from_unixtime_one(-28860));
    EXPECT_EQ("1969/12/31 23:59:00", from_unixtime_one(-28860, "yyyy/MM/dd HH:mm:ss"));
    EXPECT_EQ("1970-01-01 08:00:00", from_unixtime_one(0));
    EXPECT_EQ("1970-01-01 07:59:59", from_unixtime_one(-1));
    EXPECT_EQ("1970-01-01 07:59:59.000 +0800", from_unixtime_one(-1, "yyyy-MM-dd HH:mm:ss.SSS Z"));
    EXPECT_EQ("0001-01-01 08:05:43", from_unixtime_one(-62135596800LL));
    EXPECT_EQ("1582-10-15 08:05:43", from_unixtime_one(-12219292800LL));
    EXPECT_EQ("1900-01-01 08:05:43", from_unixtime_one(-2208988800LL));
    EXPECT_EQ("1940-06-01 01:00:00", from_unixtime_one(-933667200LL));
    EXPECT_EQ("1986-05-04 03:00:00 +0900", from_unixtime_one(515527200LL, "yyyy-MM-dd HH:mm:ss Z"));
    EXPECT_EQ("1986-09-14 01:30:00 +0800", from_unixtime_one(527013000LL, "yyyy-MM-dd HH:mm:ss Z"));
    EXPECT_EQ("2026-01-05 13:00:00", from_unixtime_one(1767589200LL, "yyyy-MM-dd HH:mm:ss"));
    EXPECT_FALSE(from_unixtime_one(std::nullopt).has_value());
    // Spark: '10000-01-01 07:59:59'; DATETIME stops at 9999 (accepted difference, see risks)
    EXPECT_FALSE(from_unixtime_one(253402300799LL).has_value());
}

TEST_F(SparkDateFunctionsTest, fromUnixtimeInvalidPatternFails) {
    Columns columns;
    auto data = Int64Column::create();
    data->append(-28860);
    columns.emplace_back(std::move(data));
    columns.emplace_back(constant(string_column({"bad pattern q"}), 1));
    auto result = SparkDateFunctions::from_unixtime(ctx(), columns);
    ASSERT_FALSE(result.ok());
    EXPECT_NE(std::string::npos, result.status().message().find("Illegal pattern character 'b'"))
            << result.status();
}
TEST_F(SparkDateFunctionsTest, monthsBetweenNullAndInvalidArguments) {
    // A NULL third argument (roundOff) yields NULL, unlike an absent third argument.
    EXPECT_FALSE(months_between_null_round_off(ts(2021, 3, 1), ts(2021, 1, 2)).has_value());

    // A NULL first or second argument yields NULL.
    {
        Columns columns;
        columns.emplace_back(datetime_column({ts(2021, 3, 1)}, {1}));
        columns.emplace_back(datetime_column({ts(2021, 1, 2)}));
        auto result = SparkDateFunctions::months_between(ctx(), columns);
        ASSERT_TRUE(result.ok()) << result.status();
        EXPECT_TRUE(result.value()->is_null(0));
    }
    {
        Columns columns;
        columns.emplace_back(datetime_column({ts(2021, 3, 1)}));
        columns.emplace_back(datetime_column({ts(2021, 1, 2)}, {1}));
        auto result = SparkDateFunctions::months_between(ctx(), columns);
        ASSERT_TRUE(result.ok()) << result.status();
        EXPECT_TRUE(result.value()->is_null(0));
    }

    // An invalid timestamp yields NULL on either side.
    TimestampValue invalid;
    invalid.set_timestamp(0);
    ASSERT_FALSE(invalid.is_valid());
    expect_months_null(invalid, ts(2021, 1, 2));
    expect_months_null(ts(2021, 1, 2), invalid);
}

TEST_F(SparkDateFunctionsTest, monthsBetweenRequiresTwoOrThreeArguments) {
    Columns one;
    one.emplace_back(datetime_column({ts(2021, 3, 1)}));
    auto too_few = SparkDateFunctions::months_between(ctx(), one);
    ASSERT_FALSE(too_few.ok());
    EXPECT_NE(std::string::npos, too_few.status().message().find("2 or 3"));

    Columns four;
    four.emplace_back(datetime_column({ts(2021, 3, 1)}));
    four.emplace_back(datetime_column({ts(2021, 1, 2)}));
    four.emplace_back(constant(boolean_column({1}), 1));
    four.emplace_back(constant(boolean_column({1}), 1));
    auto too_many = SparkDateFunctions::months_between(ctx(), four);
    ASSERT_FALSE(too_many.ok());
    EXPECT_NE(std::string::npos, too_many.status().message().find("2 or 3"));
}

TEST_F(SparkDateFunctionsTest, unixTimestampUsesSessionTimezone) {
    // 2026-01-05 13:00 Asia/Shanghai == 2026-01-05 05:00 UTC.
    expect_unix("2026-01-05 13:00:00", "yyyy-MM-dd HH:mm:ss", 1767589200);
    // The epoch in the session timezone is 1970-01-01 08:00, not midnight.
    expect_unix("1970-01-01 00:00:00", "yyyy-MM-dd HH:mm:ss", -28800);
    expect_unix("1970-01-01 08:00:00", "yyyy-MM-dd HH:mm:ss", 0);
    // The result is the instant that the input names: 16:00 at +0800 is 08:00 UTC, which is
    // 28800 seconds after the epoch. An explicit offset therefore replaces the session timezone
    // instead of shifting it a second time.
    expect_unix("1970-01-01 16:00:00 +0800", "yyyy-MM-dd HH:mm:ss Z", 28800);
    expect_unix("1970-01-01 08:00:00 +0000", "yyyy-MM-dd HH:mm:ss Z", 28800);
    expect_unix_null("bad", "yyyy-MM-dd");
}

} // namespace starrocks
