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

// spark_to_json (phase 2 batch 13, batch13-p0-functions.md 2.1). Unless a test says otherwise, the expected texts are
// the measured Spark 3.5.2 / 4.2.0 outputs (ansi=false, LEGACY, Asia/Shanghai) of
// tools/spark-compat/diff/probes/p0_functions.sql, in
// handbook/plans/active/2026-11-12-spark42-alignment/research/evidence-p0/spark-{3.5.2,4.2.0}-LEGACY.txt; the probe
// name is given at each case. The two versions agree on every to_json probe.

#include "exprs/spark_json_functions.h"

#include <gtest/gtest.h>

#include <cstdint>
#include <limits>
#include <memory>
#include <optional>
#include <string>
#include <utility>
#include <vector>

#include "column/column_helper.h"
#include "column/const_column.h"
#include "column/datum.h"
#include "column/map_column.h"
#include "column/nullable_column.h"
#include "exprs/function_context.h"
#include "gen_cpp/InternalService_types.h"
#include "runtime/decimalv3.h"
#include "runtime/runtime_state.h"
#include "types/date_value.h"
#include "types/timestamp_value.h"

namespace starrocks {

namespace {

constexpr int kJdk17 = 0;
constexpr int kShortest = 1;

TypeDescriptor type_of(LogicalType type) {
    return TypeDescriptor(type);
}

TypeDescriptor varchar_type() {
    return TypeDescriptor::create_varchar_type(65533);
}

std::vector<std::optional<std::string>> rows(const ColumnPtr& column) {
    std::vector<std::optional<std::string>> out;
    for (size_t i = 0; i < column->size(); ++i) {
        if (column->is_null(i)) {
            out.emplace_back(std::nullopt);
        } else {
            out.emplace_back(column->get(i).get_slice().to_string());
        }
    }
    return out;
}

// A nullable column of `type` with one row per datum (an empty Datum is NULL).
ColumnPtr column_of(const TypeDescriptor& type, const std::vector<Datum>& values) {
    auto column = ColumnHelper::create_column(type, true);
    for (const auto& value : values) {
        column->append_datum(value);
    }
    return column;
}

// A map column from its nullable key and value columns and the row offsets (starting with 0).
ColumnPtr map_of(MutableColumnPtr keys, MutableColumnPtr values, const std::vector<uint32_t>& offsets) {
    auto offset_column = UInt32Column::create();
    for (uint32_t offset : offsets) {
        offset_column->append(offset);
    }
    return MapColumn::create(std::move(keys), std::move(values), std::move(offset_column));
}

MutableColumnPtr nullable_column(const TypeDescriptor& type, const std::vector<Datum>& values) {
    auto column = ColumnHelper::create_column(type, true);
    for (const auto& value : values) {
        column->append_datum(value);
    }
    return column;
}

int128_t decimal_value(const std::string& text, int precision, int scale) {
    int128_t value = 0;
    const bool failed = DecimalV3Cast::from_string<int128_t>(&value, precision, scale, text.data(), text.size());
    EXPECT_FALSE(failed) << text;
    return value;
}

class SparkJsonFunctionsTest : public ::testing::Test {
protected:
    void SetUp() override { _state = make_state("Asia/Shanghai"); }

    static std::shared_ptr<RuntimeState> make_state(const std::string& zone) {
        TQueryGlobals globals;
        globals.__set_now_string("2026-12-13 00:00:00");
        globals.__set_timestamp_ms(1797091200000);
        globals.__set_time_zone(zone);
        return std::make_shared<RuntimeState>(globals);
    }

    StatusOr<ColumnPtr> run(const TypeDescriptor& type, const ColumnPtr& input, int mode,
                            RuntimeState* state = nullptr) {
        std::unique_ptr<FunctionContext> ctx(FunctionContext::create_test_context(
                std::vector<FunctionContext::TypeDesc>{type, type_of(TYPE_TINYINT)}, varchar_type()));
        ctx->set_runtime_state(state != nullptr ? state : _state.get());
        Columns columns{input, ColumnHelper::create_const_column<TYPE_TINYINT>(static_cast<int8_t>(mode),
                                                                               input->size())};
        return SparkJsonFunctions::to_json(ctx.get(), columns);
    }

    // Both version modes give `expected`.
    void expect_both(const TypeDescriptor& type, const ColumnPtr& input,
                     const std::vector<std::optional<std::string>>& expected) {
        for (int mode : {kJdk17, kShortest}) {
            auto result = run(type, input, mode);
            ASSERT_TRUE(result.ok()) << result.status();
            EXPECT_EQ(expected, rows(result.value())) << "mode " << mode;
        }
    }

    std::shared_ptr<RuntimeState> _state;
};

} // namespace

// p0_to_json_struct, p0_to_json_struct_null_field, p0_to_json_all_null_struct, p0_to_json_null_input: a NULL field
// is left out, a struct of NULL fields is {}, a NULL struct is NULL.
TEST_F(SparkJsonFunctionsTest, structLeavesNullFieldsOut) {
    const auto type = TypeDescriptor::create_struct_type({"a", "b"}, {type_of(TYPE_INT), varchar_type()});
    auto input = column_of(type, {Datum(DatumStruct{Datum(int32_t(1)), Datum(Slice("x"))}),
                                  Datum(DatumStruct{Datum(int32_t(1)), Datum()}),
                                  Datum(DatumStruct{Datum(), Datum()}), Datum()});
    expect_both(type, input, {R"({"a":1,"b":"x"})", R"({"a":1})", "{}", std::nullopt});
}

// p0_to_json_map, p0_to_json_map_null_value: keys in order, a NULL value is null.
TEST_F(SparkJsonFunctionsTest, mapWritesNullValues) {
    const auto string_int = TypeDescriptor::create_map_type(varchar_type(), type_of(TYPE_INT));
    auto first = map_of(nullable_column(varchar_type(), {Datum(Slice("k1")), Datum(Slice("k2"))}),
                        nullable_column(type_of(TYPE_INT), {Datum(int32_t(1)), Datum(int32_t(2))}), {0, 2});
    expect_both(string_int, first, {R"({"k1":1,"k2":2})"});

    const auto int_string = TypeDescriptor::create_map_type(type_of(TYPE_INT), varchar_type());
    auto second = map_of(nullable_column(type_of(TYPE_INT), {Datum(int32_t(1)), Datum(int32_t(2))}),
                         nullable_column(varchar_type(), {Datum(Slice("a")), Datum()}), {0, 2});
    expect_both(int_string, second, {R"({"1":"a","2":null})"});

    // p0_to_json_empty: an empty map
    auto empty = map_of(nullable_column(varchar_type(), {}), nullable_column(type_of(TYPE_INT), {}), {0, 0});
    expect_both(string_int, empty, {"{}"});
}

// p0_to_json_array, p0_to_json_empty, p0_to_json_array_struct: a NULL element is null, an empty array is [].
TEST_F(SparkJsonFunctionsTest, arrayWritesNullElements) {
    const auto ints = TypeDescriptor::create_array_type(type_of(TYPE_INT));
    auto input = column_of(ints, {Datum(DatumArray{Datum(int32_t(1)), Datum(int32_t(2)), Datum()}),
                                  Datum(DatumArray{}), Datum()});
    expect_both(ints, input, {"[1,2,null]", "[]", std::nullopt});

    const auto nested = TypeDescriptor::create_array_type(ints);
    auto arrays = column_of(nested, {Datum(DatumArray{Datum(DatumArray{Datum(int32_t(1)), Datum(int32_t(2))}),
                                                      Datum(DatumArray{})})});
    expect_both(nested, arrays, {"[[1,2],[]]"});

    const auto structs = TypeDescriptor::create_array_type(
            TypeDescriptor::create_struct_type({"x"}, {type_of(TYPE_DOUBLE)}));
    auto entries = column_of(structs, {Datum(DatumArray{Datum(DatumStruct{Datum(1.5)}), Datum(DatumStruct{Datum()})})});
    expect_both(structs, entries, {R"([{"x":1.5},{}])"});
}

// p0_to_json_escape and p0_to_json_field_names: Jackson escapes the quote, the backslash and the control characters
// (\u00XX in uppercase for the others); '/' and non-ASCII characters are written as they are, also in a field name.
TEST_F(SparkJsonFunctionsTest, stringsAreEscapedLikeJackson) {
    const auto type = TypeDescriptor::create_struct_type({"s"}, {varchar_type()});
    const std::string text = std::string("a\"b\\c/d") + '\n' + '\t' + '\x01' + "\xE4\xB8\xAD"; // ... + '中'
    auto input = column_of(type, {Datum(DatumStruct{Datum(Slice(text))})});
    expect_both(type, input, {"{\"s\":\"a\\\"b\\\\c/d\\n\\t\\u0001\xE4\xB8\xAD\"}"});

    // \b \f \r and a control character with a letter digit (0x1F -> \u001F)
    const std::string controls = std::string("\b\f\r") + '\x1f';
    auto more = column_of(type, {Datum(DatumStruct{Datum(Slice(controls))})});
    expect_both(type, more, {R"({"s":"\b\f\r\u001F"})"});

    const auto names = TypeDescriptor::create_struct_type({"a b", "\"q\""}, {type_of(TYPE_INT), type_of(TYPE_INT)});
    auto fields = column_of(names, {Datum(DatumStruct{Datum(int32_t(1)), Datum(int32_t(2))})});
    expect_both(names, fields, {R"({"a b":1,"\"q\"":2})"});
}

// p0_to_json_numbers: Java's text of every number type.
TEST_F(SparkJsonFunctionsTest, numbersAreJavaText) {
    const auto type = TypeDescriptor::create_struct_type(
            {"d", "f", "dec", "big", "t"},
            {type_of(TYPE_DOUBLE), type_of(TYPE_FLOAT), TypeDescriptor::create_decimalv3_type(TYPE_DECIMAL128, 10, 2),
             type_of(TYPE_BIGINT), type_of(TYPE_TINYINT)});
    auto input = column_of(type, {Datum(DatumStruct{Datum(1e20), Datum(1.5f), Datum(int128_t(110)),
                                                    Datum(std::numeric_limits<int64_t>::max()),
                                                    Datum(int8_t(-3))})});
    expect_both(type, input, {R"({"d":1.0E20,"f":1.5,"dec":1.10,"big":9223372036854775807,"t":-3})"});
}

// p0_to_json_doubles, p0_to_json_floats, p0_to_json_nan.
TEST_F(SparkJsonFunctionsTest, doublesAndFloats) {
    const auto doubles = TypeDescriptor::create_array_type(type_of(TYPE_DOUBLE));
    auto values = column_of(doubles, {Datum(DatumArray{Datum(1.0), Datum(0.1), Datum(100.0), Datum(1e7), Datum(1e-4),
                                                       Datum(123456789.123), Datum(1e-3), Datum(9999999.0),
                                                       Datum(-0.0)})});
    expect_both(doubles, values, {"[1.0,0.1,100.0,1.0E7,1.0E-4,1.23456789123E8,0.001,9999999.0,-0.0]"});

    const auto floats = TypeDescriptor::create_array_type(type_of(TYPE_FLOAT));
    auto float_values = column_of(floats, {Datum(DatumArray{Datum(0.1f), Datum(1e7f), Datum(3.4e38f)})});
    expect_both(floats, float_values, {"[0.1,1.0E7,3.4E38]"});

    auto special = column_of(doubles, {Datum(DatumArray{Datum(std::numeric_limits<double>::quiet_NaN()),
                                                        Datum(std::numeric_limits<double>::infinity()),
                                                        Datum(-std::numeric_limits<double>::infinity())})});
    expect_both(doubles, special, {R"(["NaN","Infinity","-Infinity"])"});
}

// The two version modes differ where the Java 17 digits are not the shortest ones. The values are the Java texts the
// backend tests of spark_double_to_string pin (Java 17.0.17 and 21.0.9, spark_string_functions_test
// doubleToStringFollowsDigitMode): 2707772172257312768.0 and 1.0E23.
TEST_F(SparkJsonFunctionsTest, doubleDigitsFollowTheVersionMode) {
    const auto doubles = TypeDescriptor::create_array_type(type_of(TYPE_DOUBLE));
    auto values = column_of(doubles, {Datum(DatumArray{Datum(2707772172257312768.0), Datum(1.0E23)})});
    auto jdk17 = run(doubles, values, kJdk17);
    ASSERT_TRUE(jdk17.ok()) << jdk17.status();
    EXPECT_EQ((std::vector<std::optional<std::string>>{"[2.7077721722573128E18,9.999999999999999E22]"}),
              rows(jdk17.value()));
    auto shortest = run(doubles, values, kShortest);
    ASSERT_TRUE(shortest.ok()) << shortest.status();
    EXPECT_EQ((std::vector<std::optional<std::string>>{"[2.707772172257313E18,1.0E23]"}), rows(shortest.value()));
}

// p0_to_json_decimal (3.5.2): BigDecimal.toString, scientific below an adjusted exponent of -6 (0E-8). The 4.2.0
// output of that probe is "[0.00,-12345678901234567890.50,0.00]" because 4.2 types the array literal as
// DECIMAL(38,2); to_json writes the same BigDecimal text of each value.
TEST_F(SparkJsonFunctionsTest, decimalsAreBigDecimalText) {
    const auto decimal = TypeDescriptor::create_decimalv3_type(TYPE_DECIMAL128, 38, 8);
    const auto type = TypeDescriptor::create_array_type(decimal);
    auto values = column_of(type, {Datum(DatumArray{Datum(decimal_value("0.000001", 38, 8)),
                                                    Datum(decimal_value("-12345678901234567890.5", 38, 8)),
                                                    Datum(decimal_value("0", 38, 8))})});
    expect_both(type, values, {"[0.00000100,-12345678901234567890.50000000,0E-8]"});

    const auto narrow = TypeDescriptor::create_decimalv3_type(TYPE_DECIMAL128, 38, 2);
    const auto narrow_type = TypeDescriptor::create_array_type(narrow);
    auto narrow_values = column_of(narrow_type, {Datum(DatumArray{Datum(decimal_value("0", 38, 2)),
                                                                  Datum(decimal_value("-12345678901234567890.5", 38, 2)),
                                                                  Datum(decimal_value("0", 38, 2))})});
    expect_both(narrow_type, narrow_values, {"[0.00,-12345678901234567890.50,0.00]"});
}

// p0_to_json_date_ts (Asia/Shanghai): DATE yyyy-MM-dd, DATETIME yyyy-MM-dd'T'HH:mm:ss.SSSXXX in the session zone with
// the milliseconds truncated. The UTC and America/New_York rows are not measured: they are the XXX rule of the same
// pattern (Z for a zero offset, the daylight saving offset in July).
TEST_F(SparkJsonFunctionsTest, datesAndTimestamps) {
    const auto type = TypeDescriptor::create_struct_type(
            {"dt", "ts", "ts0"}, {type_of(TYPE_DATE), type_of(TYPE_DATETIME), type_of(TYPE_DATETIME)});
    auto input = column_of(type, {Datum(DatumStruct{Datum(DateValue::create(2026, 1, 2)),
                                                    Datum(TimestampValue::create(2026, 1, 2, 3, 4, 5, 123456)),
                                                    Datum(TimestampValue::create(2026, 7, 2, 3, 4, 5, 0))})});
    expect_both(type, input,
                {R"({"dt":"2026-01-02","ts":"2026-01-02T03:04:05.123+08:00","ts0":"2026-07-02T03:04:05.000+08:00"})"});

    auto utc = make_state("UTC");
    auto in_utc = run(type, input, kJdk17, utc.get());
    ASSERT_TRUE(in_utc.ok()) << in_utc.status();
    EXPECT_EQ((std::vector<std::optional<std::string>>{
                      R"({"dt":"2026-01-02","ts":"2026-01-02T03:04:05.123Z","ts0":"2026-07-02T03:04:05.000Z"})"}),
              rows(in_utc.value()));

    auto new_york = make_state("America/New_York");
    auto in_new_york = run(type, input, kShortest, new_york.get());
    ASSERT_TRUE(in_new_york.ok()) << in_new_york.status();
    EXPECT_EQ((std::vector<std::optional<std::string>>{
                      R"({"dt":"2026-01-02","ts":"2026-01-02T03:04:05.123-05:00","ts0":"2026-07-02T03:04:05.000-04:00"})"}),
              rows(in_new_york.value()));
}

// p0_to_json_bool_binary: true/false, a binary as Base64.
TEST_F(SparkJsonFunctionsTest, booleanAndBinary) {
    const auto type = TypeDescriptor::create_struct_type({"b", "bin"}, {type_of(TYPE_BOOLEAN), type_of(TYPE_VARBINARY)});
    auto input = column_of(type, {Datum(DatumStruct{Datum(uint8_t(1)), Datum(Slice("ab"))}),
                                  Datum(DatumStruct{Datum(uint8_t(0)), Datum(Slice(""))})});
    expect_both(type, input, {R"({"b":true,"bin":"YWI="})", R"({"b":false,"bin":""})"});
}

// p0_to_json_nested and p0_to_json_struct_in_map.
TEST_F(SparkJsonFunctionsTest, nestedValues) {
    const auto ints = TypeDescriptor::create_array_type(type_of(TYPE_INT));
    const auto map_type = TypeDescriptor::create_map_type(varchar_type(), ints);
    const auto inner = TypeDescriptor::create_struct_type({"m"}, {map_type});
    const auto type = TypeDescriptor::create_struct_type({"n", "e"}, {inner, ints});
    DatumMap map;
    map[Slice("a")] = Datum(DatumArray{Datum(int32_t(1)), Datum(int32_t(2))});
    auto input = column_of(type, {Datum(DatumStruct{Datum(DatumStruct{Datum(map)}), Datum(DatumArray{})})});
    expect_both(type, input, {R"({"n":{"m":{"a":[1,2]}},"e":[]})"});

    const auto entry = TypeDescriptor::create_struct_type({"a", "b"}, {type_of(TYPE_INT), type_of(TYPE_INT)});
    const auto struct_map = TypeDescriptor::create_map_type(varchar_type(), entry);
    auto values = nullable_column(entry, {Datum(DatumStruct{Datum(), Datum(int32_t(2))})});
    auto in_map = map_of(nullable_column(varchar_type(), {Datum(Slice("k"))}), std::move(values), {0, 1});
    expect_both(struct_map, in_map, {R"({"k":{"b":2}})"});
}

// p0_to_json_map_keys: a key is the text of Spark's internal value, a DATE the days since the epoch. The DATETIME key
// is not measured: Spark's internal value is the microseconds since the epoch (1970-01-01 08:00:01.5 in Shanghai is
// 1.5 s after the epoch).
TEST_F(SparkJsonFunctionsTest, mapKeysAreInternalValues) {
    const auto date_key = TypeDescriptor::create_map_type(type_of(TYPE_DATE), type_of(TYPE_INT));
    auto dates = map_of(nullable_column(type_of(TYPE_DATE), {Datum(DateValue::create(2026, 1, 1))}),
                        nullable_column(type_of(TYPE_INT), {Datum(int32_t(1))}), {0, 1});
    expect_both(date_key, dates, {R"({"20454":1})"});

    const auto double_key = TypeDescriptor::create_map_type(type_of(TYPE_DOUBLE), varchar_type());
    auto doubles = map_of(nullable_column(type_of(TYPE_DOUBLE), {Datum(1.5)}),
                          nullable_column(varchar_type(), {Datum(Slice("x"))}), {0, 1});
    expect_both(double_key, doubles, {R"({"1.5":"x"})"});

    const auto bool_key = TypeDescriptor::create_map_type(type_of(TYPE_BOOLEAN), type_of(TYPE_INT));
    auto bools = map_of(nullable_column(type_of(TYPE_BOOLEAN), {Datum(uint8_t(1))}),
                        nullable_column(type_of(TYPE_INT), {Datum(int32_t(1))}), {0, 1});
    expect_both(bool_key, bools, {R"({"true":1})"});

    const auto datetime_key = TypeDescriptor::create_map_type(type_of(TYPE_DATETIME), type_of(TYPE_INT));
    auto datetimes = map_of(
            nullable_column(type_of(TYPE_DATETIME), {Datum(TimestampValue::create(1970, 1, 1, 8, 0, 1, 500000))}),
            nullable_column(type_of(TYPE_INT), {Datum(int32_t(1))}), {0, 1});
    expect_both(datetime_key, datetimes, {R"({"1500000":1})"});

    // a key of a complex type has no Spark text here: an error, not a guess
    const auto ints = TypeDescriptor::create_array_type(type_of(TYPE_INT));
    const auto array_key = TypeDescriptor::create_map_type(ints, type_of(TYPE_INT));
    auto arrays = map_of(nullable_column(ints, {Datum(DatumArray{Datum(int32_t(1))})}),
                         nullable_column(type_of(TYPE_INT), {Datum(int32_t(1))}), {0, 1});
    EXPECT_FALSE(run(array_key, arrays, kJdk17).ok());
}

// p0_to_json_column: the struct of the columns id and s of diff_t rows 1-5 (s is '', NULL, 'a-b-c', '-a-', 'a--b').
TEST_F(SparkJsonFunctionsTest, columnRows) {
    const auto type = TypeDescriptor::create_struct_type({"id", "s"}, {type_of(TYPE_INT), varchar_type()});
    auto input = column_of(type, {Datum(DatumStruct{Datum(int32_t(1)), Datum(Slice(""))}),
                                  Datum(DatumStruct{Datum(int32_t(2)), Datum()}),
                                  Datum(DatumStruct{Datum(int32_t(3)), Datum(Slice("a-b-c"))}),
                                  Datum(DatumStruct{Datum(int32_t(4)), Datum(Slice("-a-"))}),
                                  Datum(DatumStruct{Datum(int32_t(5)), Datum(Slice("a--b"))})});
    expect_both(type, input,
                {R"({"id":1,"s":""})", R"({"id":2})", R"({"id":3,"s":"a-b-c"})", R"({"id":4,"s":"-a-"})",
                 R"({"id":5,"s":"a--b"})"});
}

// A constant input gives a constant result; a NULL constant a NULL constant.
TEST_F(SparkJsonFunctionsTest, constantInput) {
    const auto type = TypeDescriptor::create_struct_type({"a"}, {type_of(TYPE_INT)});
    auto one = ColumnHelper::create_column(type, true);
    one->append_datum(Datum(DatumStruct{Datum(int32_t(7))}));
    ColumnPtr constant = ConstColumn::create(std::move(one), 3);
    auto result = run(type, constant, kJdk17);
    ASSERT_TRUE(result.ok()) << result.status();
    ASSERT_TRUE(result.value()->is_constant());
    EXPECT_EQ((std::vector<std::optional<std::string>>{R"({"a":7})", R"({"a":7})", R"({"a":7})"}),
              rows(result.value()));

    auto null_result = run(type, ColumnHelper::create_const_null_column(2), kShortest);
    ASSERT_TRUE(null_result.ok()) << null_result.status();
    EXPECT_EQ((std::vector<std::optional<std::string>>{std::nullopt, std::nullopt}), rows(null_result.value()));
}

// The version mode is a non-NULL constant 0 or 1.
TEST_F(SparkJsonFunctionsTest, versionModeMustBeAKnownConstant) {
    const auto type = TypeDescriptor::create_array_type(type_of(TYPE_INT));
    auto input = column_of(type, {Datum(DatumArray{Datum(int32_t(1))})});
    std::unique_ptr<FunctionContext> ctx(FunctionContext::create_test_context(
            std::vector<FunctionContext::TypeDesc>{type, type_of(TYPE_TINYINT)}, varchar_type()));
    Columns unknown{input, ColumnHelper::create_const_column<TYPE_TINYINT>(7, 1)};
    EXPECT_FALSE(SparkJsonFunctions::to_json(ctx.get(), unknown).ok());
    Columns null_mode{input, ColumnHelper::create_const_null_column(1)};
    EXPECT_FALSE(SparkJsonFunctions::to_json(ctx.get(), null_mode).ok());
    Columns not_constant{input, column_of(type_of(TYPE_TINYINT), {Datum(int8_t(0))})};
    EXPECT_FALSE(SparkJsonFunctions::to_json(ctx.get(), not_constant).ok());
}

// ---- Batch 16 (batch16-leftovers.md 1.4): spark_complex_to_string, Spark's CAST of an ARRAY, MAP or STRUCT to
// STRING. The expected texts are the measured Spark 3.5.2 / 4.2.0 outputs (ansi=false) of
// tools/spark-compat/diff/probes/b16_leftovers.sql (research/evidence-b16/spark-{3.5,4.2}-LEGACY.txt, b16_cs_*) and
// of the scratch probes listed in audit-b16.md 4.4 (zz_cs_*); the two versions write the same text.

namespace {

StatusOr<ColumnPtr> complex_to_string(const TypeDescriptor& type, const ColumnPtr& input, int mode) {
    std::unique_ptr<FunctionContext> ctx(FunctionContext::create_test_context(
            std::vector<FunctionContext::TypeDesc>{type, type_of(TYPE_TINYINT)}, varchar_type()));
    Columns columns{input,
                    ColumnHelper::create_const_column<TYPE_TINYINT>(static_cast<int8_t>(mode), input->size())};
    return SparkJsonFunctions::complex_to_string(ctx.get(), columns);
}

void expect_string_both(const TypeDescriptor& type, const ColumnPtr& input,
                        const std::vector<std::optional<std::string>>& expected) {
    for (int mode : {kJdk17, kShortest}) {
        auto result = complex_to_string(type, input, mode);
        ASSERT_TRUE(result.ok()) << result.status();
        EXPECT_EQ(expected, rows(result.value())) << "mode " << mode;
    }
}

} // namespace

// b16_cs_array_int, b16_cs_array_string, zz_cs_struct_empty_str, zz_cs_json_like: ", " between the elements, a NULL
// element is null, a string is written as it is (no quotes, no escaping), an empty array is [].
TEST(SparkComplexToStringTest, arrays) {
    const auto ints = TypeDescriptor::create_array_type(type_of(TYPE_INT));
    auto input = column_of(ints, {Datum(DatumArray{Datum(int32_t(1)), Datum(int32_t(2)), Datum(int32_t(3))}),
                                  Datum(DatumArray{Datum(int32_t(1)), Datum()}), Datum(DatumArray{}), Datum()});
    expect_string_both(ints, input, {"[1, 2, 3]", "[1, null]", "[]", std::nullopt});

    const auto strings = TypeDescriptor::create_array_type(varchar_type());
    auto texts = column_of(strings, {Datum(DatumArray{Datum(Slice("a")), Datum(Slice("b c")), Datum(Slice("")),
                                                      Datum()}),
                                     Datum(DatumArray{Datum(Slice("a, b")), Datum(Slice("[x]")), Datum(Slice("{y}")),
                                                      Datum(Slice("null"))})});
    expect_string_both(strings, texts, {"[a, b c, , null]", "[a, b, [x], {y}, null]"});
}

// b16_cs_map, b16_cs_map_empty: {k -> v, ...}, a NULL value is null, an empty map is {}.
TEST(SparkComplexToStringTest, maps) {
    const auto string_int = TypeDescriptor::create_map_type(varchar_type(), type_of(TYPE_INT));
    auto two = map_of(nullable_column(varchar_type(), {Datum(Slice("a")), Datum(Slice("b")), Datum(Slice("k"))}),
                      nullable_column(type_of(TYPE_INT), {Datum(int32_t(1)), Datum(int32_t(2)), Datum()}),
                      {0, 2, 3, 3});
    expect_string_both(string_int, two, {"{a -> 1, b -> 2}", "{k -> null}", "{}"});

    const auto int_string = TypeDescriptor::create_map_type(type_of(TYPE_INT), varchar_type());
    auto one = map_of(nullable_column(type_of(TYPE_INT), {Datum(int32_t(1))}),
                      nullable_column(varchar_type(), {Datum(Slice("x"))}), {0, 1});
    expect_string_both(int_string, one, {"{1 -> x}"});

    // b16_cs_map_empty: {1.5 -> [1]}
    const auto ints = TypeDescriptor::create_array_type(type_of(TYPE_INT));
    const auto double_array = TypeDescriptor::create_map_type(type_of(TYPE_DOUBLE), ints);
    auto nested = map_of(nullable_column(type_of(TYPE_DOUBLE), {Datum(1.5)}),
                         nullable_column(ints, {Datum(DatumArray{Datum(int32_t(1))})}), {0, 1});
    expect_string_both(double_array, nested, {"{1.5 -> [1]}"});
}

// b16_cs_struct, zz_cs_nested_null: the values only, a NULL field is null, nested {{2.5}}.
TEST(SparkComplexToStringTest, structs) {
    const auto type = TypeDescriptor::create_struct_type({"a", "b"}, {type_of(TYPE_INT), varchar_type()});
    auto input = column_of(type, {Datum(DatumStruct{Datum(int32_t(1)), Datum(Slice("x"))}),
                                  Datum(DatumStruct{Datum(int32_t(1)), Datum()}), Datum()});
    expect_string_both(type, input, {"{1, x}", "{1, null}", std::nullopt});

    const auto inner = TypeDescriptor::create_struct_type({"b"}, {type_of(TYPE_DOUBLE)});
    const auto outer = TypeDescriptor::create_struct_type({"a"}, {inner});
    auto nested = column_of(outer, {Datum(DatumStruct{Datum(DatumStruct{Datum(2.5)})}), Datum(DatumStruct{Datum()})});
    expect_string_both(outer, nested, {"{{2.5}}", "{null}"});
}

// b16_cs_array_nested, zz_cs_nested_null, zz_cs_map_null_value_struct: any depth.
TEST(SparkComplexToStringTest, nestedValues) {
    const auto ints = TypeDescriptor::create_array_type(type_of(TYPE_INT));
    const auto arrays = TypeDescriptor::create_array_type(ints);
    auto input = column_of(arrays, {Datum(DatumArray{Datum(DatumArray{Datum(int32_t(1)), Datum(int32_t(2))}),
                                                     Datum(DatumArray{Datum(int32_t(3))})}),
                                    Datum(DatumArray{Datum(), Datum(DatumArray{Datum(int32_t(1))})})});
    expect_string_both(arrays, input, {"[[1, 2], [3]]", "[null, [1]]"});

    const auto map_type = TypeDescriptor::create_map_type(varchar_type(), type_of(TYPE_INT));
    const auto maps = TypeDescriptor::create_array_type(map_type);
    DatumMap map;
    map[Slice("a")] = Datum(int32_t(1));
    auto in_array = column_of(maps, {Datum(DatumArray{Datum(map)})});
    expect_string_both(maps, in_array, {"[{a -> 1}]"});

    const auto structs =
            TypeDescriptor::create_array_type(TypeDescriptor::create_struct_type({"x"}, {type_of(TYPE_INT)}));
    auto struct_elements = column_of(structs, {Datum(DatumArray{Datum(DatumStruct{Datum(int32_t(1))})})});
    expect_string_both(structs, struct_elements, {"[{1}]"});

    const auto entry = TypeDescriptor::create_struct_type({"a"}, {type_of(TYPE_INT)});
    const auto struct_map = TypeDescriptor::create_map_type(type_of(TYPE_INT), entry);
    auto in_map = map_of(nullable_column(type_of(TYPE_INT), {Datum(int32_t(1)), Datum(int32_t(2))}),
                         nullable_column(entry, {Datum(DatumStruct{Datum()}), Datum()}), {0, 2});
    expect_string_both(struct_map, in_map, {"{1 -> {null}, 2 -> null}"});
}

// b16_cs_array_double, zz_cs_float, zz_cs_double_big, b16_cs_column: the Java text of a DOUBLE and a FLOAT (-0.0,
// 1.0E20, NaN, Infinity; a FLOAT 0.1 is the FLOAT text 0.1, the probe's 0.10000000149011612 is the DOUBLE of the
// FLOAT that Spark's array() widened to).
TEST(SparkComplexToStringTest, doublesAndFloats) {
    const auto doubles = TypeDescriptor::create_array_type(type_of(TYPE_DOUBLE));
    auto values = column_of(doubles, {Datum(DatumArray{Datum(1.0), Datum(-0.0), Datum(0.1), Datum(1e20),
                                                       Datum(std::numeric_limits<double>::quiet_NaN())}),
                                      Datum(DatumArray{Datum(1e7), Datum(1e-3), Datum(1e-4), Datum(0.1 + 0.2),
                                                       Datum(123456789.0),
                                                       Datum(std::numeric_limits<double>::infinity())})});
    expect_string_both(doubles, values, {"[1.0, -0.0, 0.1, 1.0E20, NaN]",
                                         "[1.0E7, 0.001, 1.0E-4, 0.30000000000000004, 1.23456789E8, Infinity]"});

    const auto floats = TypeDescriptor::create_array_type(type_of(TYPE_FLOAT));
    auto float_values = column_of(floats, {Datum(DatumArray{Datum(1.5f), Datum(-0.0f), Datum(0.1f)})});
    expect_string_both(floats, float_values, {"[1.5, -0.0, 0.1]"});

    // the digits follow the version mode as spark_double_to_string does (doubleDigitsFollowTheVersionMode)
    auto digits = column_of(doubles, {Datum(DatumArray{Datum(2707772172257312768.0), Datum(1.0E23)})});
    auto jdk17 = complex_to_string(doubles, digits, kJdk17);
    ASSERT_TRUE(jdk17.ok()) << jdk17.status();
    EXPECT_EQ((std::vector<std::optional<std::string>>{"[2.7077721722573128E18, 9.999999999999999E22]"}),
              rows(jdk17.value()));
    auto shortest = complex_to_string(doubles, digits, kShortest);
    ASSERT_TRUE(shortest.ok()) << shortest.status();
    EXPECT_EQ((std::vector<std::optional<std::string>>{"[2.707772172257313E18, 1.0E23]"}), rows(shortest.value()));
}

// b16_cs_array_decimal, zz_cs_decimal_big, zz_cs_ansi_fmt, zz_cs_dec_zero, zz_cs_dec_struct: BigDecimal.toString, with
// the scale (1.50) and scientific below an adjusted exponent of -6 (0E-8, 1.000E-7), in an array, a struct and a map
// key alike.
TEST(SparkComplexToStringTest, decimals) {
    const auto decimal = TypeDescriptor::create_decimalv3_type(TYPE_DECIMAL64, 10, 2);
    const auto type = TypeDescriptor::create_array_type(decimal);
    auto values = column_of(type, {Datum(DatumArray{Datum(int64_t(150)), Datum(int64_t(0)), Datum(int64_t(-5))})});
    expect_string_both(type, values, {"[1.50, 0.00, -0.05]"});

    const auto wide = TypeDescriptor::create_decimalv3_type(TYPE_DECIMAL128, 38, 8);
    const auto wide_type = TypeDescriptor::create_array_type(wide);
    auto wide_values = column_of(wide_type, {Datum(DatumArray{Datum(decimal_value("100000000000000000000", 38, 8)),
                                                              Datum(decimal_value("0.000001", 38, 8)),
                                                              Datum(decimal_value("0", 38, 8))})});
    expect_string_both(wide_type, wide_values, {"[100000000000000000000.00000000, 0.00000100, 0E-8]"});

    const auto small = TypeDescriptor::create_decimalv3_type(TYPE_DECIMAL64, 20, 10);
    const auto small_struct = TypeDescriptor::create_struct_type({"a"}, {small});
    expect_string_both(small_struct, column_of(small_struct, {Datum(DatumStruct{Datum(int64_t(1000))})}),
                       {"{1.000E-7}"});
}

// b16_cs_array_bool_date, zz_cs_ts_frac, zz_cs_date_old, zz_cs_binary, zz_cs_bigint: true/false, yyyy-MM-dd,
// yyyy-MM-dd HH:mm:ss with the fraction up to its last non-zero digit, a binary as its bytes, the integer types.
TEST(SparkComplexToStringTest, otherElementTypes) {
    const auto bools = TypeDescriptor::create_array_type(type_of(TYPE_BOOLEAN));
    expect_string_both(bools, column_of(bools, {Datum(DatumArray{Datum(uint8_t(1)), Datum(uint8_t(0))})}),
                       {"[true, false]"});

    const auto dates = TypeDescriptor::create_array_type(type_of(TYPE_DATE));
    expect_string_both(dates,
                       column_of(dates, {Datum(DatumArray{Datum(DateValue::create(2026, 1, 2)),
                                                          Datum(DateValue::create(1, 1, 1))})}),
                       {"[2026-01-02, 0001-01-01]"});

    const auto timestamps = TypeDescriptor::create_array_type(type_of(TYPE_DATETIME));
    const DatumArray instants{Datum(TimestampValue::create(2026, 1, 2, 3, 4, 5, 0)),
                              Datum(TimestampValue::create(2026, 1, 2, 3, 4, 5, 123000)),
                              Datum(TimestampValue::create(2026, 1, 2, 0, 0, 0, 1))};
    expect_string_both(timestamps, column_of(timestamps, {Datum(instants)}),
                       {"[2026-01-02 03:04:05, 2026-01-02 03:04:05.123, 2026-01-02 00:00:00.000001]"});

    const auto binaries = TypeDescriptor::create_array_type(type_of(TYPE_VARBINARY));
    expect_string_both(binaries, column_of(binaries, {Datum(DatumArray{Datum(Slice("ab"))})}), {"[ab]"});

    const auto bigints = TypeDescriptor::create_array_type(type_of(TYPE_BIGINT));
    expect_string_both(bigints, column_of(bigints, {Datum(DatumArray{Datum(int64_t(100000000000))})}),
                       {"[100000000000]"});
    const auto smalls = TypeDescriptor::create_struct_type({"t", "s"}, {type_of(TYPE_TINYINT), type_of(TYPE_SMALLINT)});
    expect_string_both(smalls, column_of(smalls, {Datum(DatumStruct{Datum(int8_t(1)), Datum(int16_t(-2))})}),
                       {"{1, -2}"});
}

// A constant input gives a constant result, a NULL constant a NULL constant; the version mode is checked.
TEST(SparkComplexToStringTest, constantsAndTheVersionMode) {
    const auto type = TypeDescriptor::create_array_type(type_of(TYPE_INT));
    auto one = ColumnHelper::create_column(type, true);
    one->append_datum(Datum(DatumArray{Datum(int32_t(7))}));
    ColumnPtr constant = ConstColumn::create(std::move(one), 3);
    auto result = complex_to_string(type, constant, kJdk17);
    ASSERT_TRUE(result.ok()) << result.status();
    ASSERT_TRUE(result.value()->is_constant());
    EXPECT_EQ((std::vector<std::optional<std::string>>{"[7]", "[7]", "[7]"}), rows(result.value()));

    auto null_result = complex_to_string(type, ColumnHelper::create_const_null_column(2), kShortest);
    ASSERT_TRUE(null_result.ok()) << null_result.status();
    EXPECT_EQ((std::vector<std::optional<std::string>>{std::nullopt, std::nullopt}), rows(null_result.value()));

    auto input = column_of(type, {Datum(DatumArray{Datum(int32_t(1))})});
    EXPECT_FALSE(complex_to_string(type, input, 7).ok());
}

} // namespace starrocks
