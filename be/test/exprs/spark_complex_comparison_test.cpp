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

// spark_complex_compare and spark_complex_key (batch 33, audit-b33-fix2.md P31-109). The expected orders follow
// Spark's CodeGenerator.genComp / InterpretedOrdering (the same in 3.5.2 and 4.2.0): two NULL elements are equal, a
// NULL element is less than any value, a prefix is less, NaN = NaN is the greatest value and -0.0 = 0.0.
// spark_complex_normalize (audit-b33-fix3.md P31-116) follows NormalizeFloatingNumbers.normalize: the value with every
// FLOAT/DOUBLE inside it normalized.

#include <gtest/gtest.h>

#include <cstring>
#include <limits>
#include <memory>
#include <optional>
#include <string>
#include <utility>
#include <vector>

#include "column/array_column.h"
#include "column/column_helper.h"
#include "column/const_column.h"
#include "column/datum.h"
#include "column/nullable_column.h"
#include "column/struct_column.h"
#include "exprs/function_context.h"
#include "exprs/spark_math_functions.h"

namespace starrocks {

namespace {

const double kNaN = std::numeric_limits<double>::quiet_NaN();

TypeDescriptor array_of(const TypeDescriptor& element) {
    return TypeDescriptor::create_array_type(element);
}

Datum array(DatumArray elements) {
    return Datum(std::move(elements));
}

Datum null() {
    return Datum();
}

ColumnPtr column_of(const TypeDescriptor& type, const std::vector<Datum>& values) {
    auto column = ColumnHelper::create_column(type, true);
    for (const auto& value : values) {
        column->append_datum(value);
    }
    return column;
}

ColumnPtr const_of(const TypeDescriptor& type, const Datum& value, size_t rows) {
    auto column = ColumnHelper::create_column(type, false); // the data of a ConstColumn is nullable for NULL only
    column->append_datum(value);
    return ConstColumn::create(std::move(column), rows);
}

ColumnPtr compare(const TypeDescriptor& type, const ColumnPtr& left, const ColumnPtr& right) {
    std::unique_ptr<FunctionContext> ctx(FunctionContext::create_test_context(
            std::vector<FunctionContext::TypeDesc>{type, type}, TypeDescriptor(TYPE_TINYINT)));
    auto result = SparkMathFunctions::spark_complex_compare(ctx.get(), Columns{left, right});
    EXPECT_TRUE(result.ok()) << result.status();
    return result.ok() ? result.value() : nullptr;
}

ColumnPtr key(const TypeDescriptor& type, const ColumnPtr& input) {
    std::unique_ptr<FunctionContext> ctx(FunctionContext::create_test_context(
            std::vector<FunctionContext::TypeDesc>{type},
            TypeDescriptor::create_varchar_type(TypeDescriptor::MAX_VARCHAR_LENGTH)));
    auto result = SparkMathFunctions::spark_complex_key(ctx.get(), Columns{input});
    EXPECT_TRUE(result.ok()) << result.status();
    return result.ok() ? result.value() : nullptr;
}

ColumnPtr normalize(const TypeDescriptor& type, const ColumnPtr& input) {
    std::unique_ptr<FunctionContext> ctx(
            FunctionContext::create_test_context(std::vector<FunctionContext::TypeDesc>{type}, type));
    auto result = SparkMathFunctions::spark_complex_normalize(ctx.get(), Columns{input});
    EXPECT_TRUE(result.ok()) << result.status();
    return result.ok() ? result.value() : nullptr;
}

uint64_t bits(const Datum& value) {
    const double number = value.get_double();
    uint64_t out = 0;
    std::memcpy(&out, &number, sizeof(out));
    return out;
}

uint32_t float_bits(const Datum& value) {
    const float number = value.get_float();
    uint32_t out = 0;
    std::memcpy(&out, &number, sizeof(out));
    return out;
}

std::vector<std::optional<int>> orders(const ColumnPtr& column) {
    std::vector<std::optional<int>> out;
    for (size_t row = 0; row < column->size(); ++row) {
        const Datum value = column->get(row);
        out.emplace_back(value.is_null() ? std::nullopt : std::optional<int>(value.get_int8()));
    }
    return out;
}

// The values are in Spark's strictly ascending order: every pair compares like its positions, in both directions, and
// the keys are equal for the same position only.
void check_ascending(const TypeDescriptor& type, const std::vector<Datum>& values) {
    std::vector<Datum> left;
    std::vector<Datum> right;
    std::vector<std::optional<int>> expected;
    for (size_t i = 0; i < values.size(); ++i) {
        for (size_t j = 0; j < values.size(); ++j) {
            left.emplace_back(values[i]);
            right.emplace_back(values[j]);
            expected.emplace_back(i < j ? -1 : (i > j ? 1 : 0));
        }
    }
    const ColumnPtr left_column = column_of(type, left);
    const ColumnPtr right_column = column_of(type, right);
    EXPECT_EQ(expected, orders(compare(type, left_column, right_column)));
    const ColumnPtr left_keys = key(type, left_column);
    const ColumnPtr right_keys = key(type, right_column);
    for (size_t row = 0; row < expected.size(); ++row) {
        EXPECT_EQ(expected[row] == 0,
                  left_keys->get(row).get_slice().to_string() == right_keys->get(row).get_slice().to_string())
                << "row " << row;
    }
}

} // namespace

TEST(SparkComplexComparisonTest, nullElementsAreEqualAndLeast) {
    check_ascending(array_of(TypeDescriptor(TYPE_INT)),
                    {array({}), array({null()}), array({null(), null()}), array({null(), 1}), array({-5}), array({1}),
                     array({1, null()}), array({1, null(), 3}), array({1, 2}), array({2})});
}

TEST(SparkComplexComparisonTest, stringsOfOneKeyDoNotRunTogether) {
    // ["a", "bc"] and ["ab", "c"] have the same bytes, only the lengths keep them apart
    check_ascending(array_of(TypeDescriptor::create_varchar_type(20)),
                    {array({null()}), array({Slice("")}), array({Slice("a")}), array({Slice("a"), null()}),
                     array({Slice("a"), Slice("")}), array({Slice("a"), Slice("bc")}),
                     array({Slice("ab"), Slice("c")})});
}

TEST(SparkComplexComparisonTest, nestedArrays) {
    check_ascending(array_of(array_of(TypeDescriptor(TYPE_BIGINT))),
                    {array({}), array({null()}), array({array({})}), array({array({}), array({})}),
                     array({array({null()})}), array({array({int64_t(1)})}), array({array({int64_t(1)}), null()}),
                     array({array({int64_t(1), null()})}), array({array({int64_t(1), int64_t(1)})})});
}

TEST(SparkComplexComparisonTest, structFieldsInOrder) {
    const auto type = TypeDescriptor::create_struct_type(
            {"id", "tags"}, {TypeDescriptor(TYPE_INT), array_of(TypeDescriptor::create_varchar_type(20))});
    check_ascending(type, {Datum(DatumStruct{null(), null()}), Datum(DatumStruct{null(), array({Slice("a")})}),
                           Datum(DatumStruct{1, null()}), Datum(DatumStruct{1, array({})}),
                           Datum(DatumStruct{1, array({null()})}), Datum(DatumStruct{1, array({Slice("a")})}),
                           Datum(DatumStruct{2, null()})});
    check_ascending(array_of(type),
                    {array({null()}), array({Datum(DatumStruct{null(), null()})}),
                     array({Datum(DatumStruct{1, null()})}), array({Datum(DatumStruct{1, array({})})})});
}

TEST(SparkComplexComparisonTest, floatingElements) {
    const double infinity = std::numeric_limits<double>::infinity();
    check_ascending(array_of(TypeDescriptor(TYPE_DOUBLE)), {array({null()}), array({-infinity}), array({0.0}),
                                                            array({0.0, null()}), array({infinity}), array({kNaN})});
    const auto doubles = array_of(TypeDescriptor(TYPE_DOUBLE));
    const ColumnPtr negative = column_of(doubles, {array({-0.0, null()}), array({-kNaN})});
    const ColumnPtr positive = column_of(doubles, {array({0.0, null()}), array({kNaN})});
    EXPECT_EQ((std::vector<std::optional<int>>{0, 0}), orders(compare(doubles, negative, positive)));
    for (size_t row = 0; row < 2; ++row) {
        EXPECT_EQ(key(doubles, negative)->get(row).get_slice(), key(doubles, positive)->get(row).get_slice());
    }
    const auto floats = TypeDescriptor::create_struct_type({"f"}, {TypeDescriptor(TYPE_FLOAT)});
    const ColumnPtr negative_float = column_of(floats, {Datum(DatumStruct{-0.0f})});
    const ColumnPtr positive_float = column_of(floats, {Datum(DatumStruct{0.0f})});
    EXPECT_EQ((std::vector<std::optional<int>>{0}), orders(compare(floats, negative_float, positive_float)));
    EXPECT_EQ(key(floats, negative_float)->get(0).get_slice(), key(floats, positive_float)->get(0).get_slice());
}

TEST(SparkComplexComparisonTest, wholeNullAndConstantArguments) {
    const auto type = array_of(TypeDescriptor(TYPE_INT));
    const ColumnPtr column = column_of(type, {array({1, null()}), null(), array({null()}), array({1, 2})});
    const std::vector<std::optional<int>> against_constant{0, std::nullopt, -1, 1};
    const ColumnPtr constant = const_of(type, array({1, null()}), 4);
    EXPECT_EQ(against_constant, orders(compare(type, column, constant)));
    EXPECT_EQ((std::vector<std::optional<int>>{0, std::nullopt, 1, -1}), orders(compare(type, constant, column)));

    // both constant: one constant result
    const ColumnPtr both = compare(type, constant, const_of(type, array({1}), 4));
    EXPECT_TRUE(both->is_constant());
    EXPECT_EQ((std::vector<std::optional<int>>{1, 1, 1, 1}), orders(both));

    // a NULL argument, not a NULL element
    const ColumnPtr all_null = ColumnHelper::create_const_null_column(4);
    EXPECT_TRUE(compare(type, column, all_null)->only_null());
    EXPECT_TRUE(compare(type, all_null, column)->only_null());
    EXPECT_TRUE(key(type, all_null)->only_null());

    const ColumnPtr keys = key(type, column);
    const ColumnPtr constant_key = key(type, constant);
    EXPECT_TRUE(constant_key->is_constant());
    EXPECT_EQ(4, constant_key->size());
    EXPECT_TRUE(keys->is_null(1));
    EXPECT_EQ(keys->get(0).get_slice(), constant_key->get(3).get_slice());
    EXPECT_NE(keys->get(2).get_slice(), constant_key->get(3).get_slice());
}

TEST(SparkComplexComparisonTest, decimalAndDateElements) {
    const auto dates = array_of(TypeDescriptor(TYPE_DATE));
    check_ascending(dates, {array({null()}), array({DateValue::create(2024, 1, 1)}),
                            array({DateValue::create(2024, 1, 1), null()}), array({DateValue::create(2024, 1, 2)})});
    const auto decimals = array_of(TypeDescriptor::create_decimalv3_type(TYPE_DECIMAL64, 18, 2));
    check_ascending(decimals, {array({null()}), array({int64_t(-150)}), array({int64_t(150)}),
                               array({int64_t(150), null()}), array({int64_t(151)})});
}

// -0.0 becomes 0.0, every NaN Java's Double.NaN; the other values, the NULL elements and the lengths stay.
TEST(SparkComplexComparisonTest, normalizeArrayElements) {
    const auto type = array_of(TypeDescriptor(TYPE_DOUBLE));
    const ColumnPtr input =
            column_of(type, {array({-0.0, null(), 1.5}), null(), array({}), array({-kNaN, kNaN}), array({null()})});
    const ColumnPtr result = normalize(type, input);
    ASSERT_EQ(5, result->size());
    const auto first = result->get(0).get_array();
    ASSERT_EQ(3, first.size());
    EXPECT_EQ(0ULL, bits(first[0]));
    EXPECT_TRUE(first[1].is_null());
    EXPECT_EQ(1.5, first[2].get_double());
    EXPECT_TRUE(result->is_null(1));
    EXPECT_EQ(0, result->get(2).get_array().size());
    const auto nans = result->get(3).get_array();
    ASSERT_EQ(2, nans.size());
    EXPECT_EQ(0x7ff8000000000000ULL, bits(nans[0]));
    EXPECT_EQ(0x7ff8000000000000ULL, bits(nans[1]));
    const auto null_element = result->get(4).get_array();
    ASSERT_EQ(1, null_element.size());
    EXPECT_TRUE(null_element[0].is_null());

    // the input column is shared with the other expressions of the chunk (max(v) beside GROUP BY v) and is not changed
    EXPECT_EQ(0x8000000000000000ULL, bits(input->get(0).get_array()[0]));
}

TEST(SparkComplexComparisonTest, normalizeNestedFields) {
    const auto element = TypeDescriptor::create_struct_type(
            {"id", "f", "name"},
            {TypeDescriptor(TYPE_INT), TypeDescriptor(TYPE_FLOAT), TypeDescriptor::create_varchar_type(20)});
    const auto type = array_of(element);
    const ColumnPtr input =
            column_of(type, {array({Datum(DatumStruct{7, -0.0f, Slice("-0.0")}), null(),
                                    Datum(DatumStruct{null(), -std::numeric_limits<float>::quiet_NaN(), null()})})});
    const ColumnPtr result = normalize(type, input);
    const auto elements = result->get(0).get_array();
    ASSERT_EQ(3, elements.size());
    const auto first = elements[0].get_struct();
    EXPECT_EQ(7, first[0].get_int32());
    EXPECT_EQ(0U, float_bits(first[1]));
    EXPECT_EQ("-0.0", first[2].get_slice().to_string());
    EXPECT_TRUE(elements[1].is_null());
    const auto last = elements[2].get_struct();
    EXPECT_TRUE(last[0].is_null());
    EXPECT_EQ(0x7fc00000U, float_bits(last[1]));
    EXPECT_TRUE(last[2].is_null());
}

// Two values have the same normalized value exactly when they have the same key, so GROUP BY and a join agree.
TEST(SparkComplexComparisonTest, normalizedValuesHaveTheKeyOfTheValue) {
    const auto type = array_of(array_of(TypeDescriptor(TYPE_DOUBLE)));
    const ColumnPtr input = column_of(type, {array({array({-0.0}), null()}), array({array({0.0}), null()}),
                                             array({array({kNaN, null()})}), array({array({-kNaN, null()})})});
    const ColumnPtr result = normalize(type, input);
    EXPECT_EQ(0, result->compare_at(0, 1, *result, -1));
    EXPECT_EQ(0ULL, bits(result->get(0).get_array()[0].get_array()[0]));
    EXPECT_EQ(0ULL, bits(result->get(1).get_array()[0].get_array()[0]));
    EXPECT_EQ(bits(result->get(2).get_array()[0].get_array()[0]), bits(result->get(3).get_array()[0].get_array()[0]));
    const ColumnPtr keys = key(type, input);
    const ColumnPtr normalized_keys = key(type, result);
    for (size_t row = 0; row < input->size(); ++row) {
        EXPECT_EQ(keys->get(row).get_slice(), normalized_keys->get(row).get_slice()) << "row " << row;
    }
}

TEST(SparkComplexComparisonTest, normalizeNullAndConstantArguments) {
    const auto type = array_of(TypeDescriptor(TYPE_DOUBLE));
    const ColumnPtr all_null = normalize(type, ColumnHelper::create_const_null_column(3));
    EXPECT_TRUE(all_null->only_null());
    EXPECT_EQ(3, all_null->size());
    const ColumnPtr constant = normalize(type, const_of(type, array({-0.0}), 4));
    EXPECT_TRUE(constant->is_constant());
    ASSERT_EQ(4, constant->size());
    EXPECT_EQ(0ULL, bits(constant->get(3).get_array()[0]));
    const ColumnPtr empty = normalize(type, column_of(type, {}));
    EXPECT_EQ(0, empty->size());
}

} // namespace starrocks
