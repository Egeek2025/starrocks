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

// spark_map_from_entries (phase 2 batch 13, batch13-p0-functions.md 2.4). The expected maps and errors are the
// measured Spark 3.5.2 / 4.2.0 outputs (ansi=false) of tools/spark-compat/diff/probes/p0_functions.sql, in
// handbook/plans/active/2026-11-12-spark42-alignment/research/evidence-p0/spark-{3.5.2,4.2.0}-LEGACY.txt (4.2 adds
// only the SQLSTATE to the error texts); the probe name is given at each case.

#include "exprs/spark_map_functions.h"

#include <gtest/gtest.h>

#include <cmath>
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
#include "gutil/casts.h"

namespace starrocks {

namespace {

TypeDescriptor varchar_type() {
    return TypeDescriptor::create_varchar_type(65533);
}

TypeDescriptor entries_type(const TypeDescriptor& key, const TypeDescriptor& value) {
    return TypeDescriptor::create_array_type(TypeDescriptor::create_struct_type({"k", "v"}, {key, value}));
}

ColumnPtr column_of(const TypeDescriptor& type, const std::vector<Datum>& values) {
    auto column = ColumnHelper::create_column(type, true);
    for (const auto& value : values) {
        column->append_datum(value);
    }
    return column;
}

Datum entry(Datum key, Datum value) {
    return Datum(DatumStruct{std::move(key), std::move(value)});
}

StatusOr<ColumnPtr> map_from_entries(const TypeDescriptor& type, const ColumnPtr& input) {
    const auto& entry_type = type.children[0];
    std::unique_ptr<FunctionContext> ctx(FunctionContext::create_test_context(
            std::vector<FunctionContext::TypeDesc>{type},
            TypeDescriptor::create_map_type(entry_type.children[0], entry_type.children[1])));
    return SparkMapFunctions::map_from_entries(ctx.get(), Columns{input});
}

// The rows of a map result as "k=v,k=v" in map order (the StarRocks debug text of each key and value); NULL for a
// NULL map.
std::vector<std::optional<std::string>> map_rows(const ColumnPtr& column) {
    std::vector<std::optional<std::string>> out;
    const Column* data = ColumnHelper::get_data_column(column.get());
    const auto* map = down_cast<const MapColumn*>(data);
    const auto& offsets = map->offsets().get_data();
    for (size_t row = 0; row < column->size(); ++row) {
        if (column->is_null(row)) {
            out.emplace_back(std::nullopt);
            continue;
        }
        std::string text;
        for (uint32_t i = offsets[row]; i < offsets[row + 1]; ++i) {
            if (i != offsets[row]) {
                text.push_back(',');
            }
            text += map->keys_column()->debug_item(i) + "=" + map->values_column()->debug_item(i);
        }
        out.emplace_back(text);
    }
    return out;
}

// spark_map_from_entries(entries, version_mode) of batch 15: 0 is Spark 3.5, 1 Spark 4.2.
StatusOr<ColumnPtr> map_from_entries(const TypeDescriptor& type, const ColumnPtr& input, int8_t mode) {
    const auto& entry_type = type.children[0];
    std::unique_ptr<FunctionContext> ctx(FunctionContext::create_test_context(
            std::vector<FunctionContext::TypeDesc>{type, TypeDescriptor(TYPE_TINYINT)},
            TypeDescriptor::create_map_type(entry_type.children[0], entry_type.children[1])));
    return SparkMapFunctions::map_from_entries(
            ctx.get(), Columns{input, ColumnHelper::create_const_column<TYPE_TINYINT>(mode, input->size())});
}

// The keys of every row of a map result, in map order: a -0.0 key is "-0", a +0.0 key "+0", any other key "x".
template <typename CppType>
std::vector<std::string> signed_keys(const ColumnPtr& column) {
    std::vector<std::string> out;
    const auto* map = down_cast<const MapColumn*>(ColumnHelper::get_data_column(column.get()));
    const Column* keys = ColumnHelper::get_data_column(map->keys_column().get());
    for (size_t i = 0; i < keys->size(); ++i) {
        const CppType key = keys->get(i).get<CppType>();
        if (key == 0) {
            out.emplace_back(std::signbit(key) ? "-0" : "+0");
        } else {
            out.emplace_back("x");
        }
    }
    return out;
}

void expect_error(const StatusOr<ColumnPtr>& result, const std::string& message) {
    ASSERT_FALSE(result.ok());
    EXPECT_NE(std::string::npos, result.status().message().find(message)) << result.status();
}

} // namespace

// p0_mfe_basic, p0_mfe_named, p0_mfe_null_value, p0_mfe_size: the entries in array order, a NULL value is kept.
TEST(SparkMapFunctionsTest, basic) {
    const auto int_string = entries_type(TypeDescriptor(TYPE_INT), varchar_type());
    auto input = column_of(int_string, {Datum(DatumArray{entry(Datum(int32_t(1)), Datum(Slice("a"))),
                                                         entry(Datum(int32_t(2)), Datum(Slice("b")))}),
                                        Datum(DatumArray{entry(Datum(int32_t(3)), Datum()),
                                                         entry(Datum(int32_t(-1)), Datum(Slice("z")))})});
    auto result = map_from_entries(int_string, input);
    ASSERT_TRUE(result.ok()) << result.status();
    EXPECT_EQ(2, result.value()->size());
    const auto rows = map_rows(result.value());
    ASSERT_EQ(2, rows.size());
    EXPECT_EQ("1='a',2='b'", rows[0].value_or("NULL"));
    EXPECT_EQ("3=NULL,-1='z'", rows[1].value_or("NULL"));

    const auto string_int = entries_type(varchar_type(), TypeDescriptor(TYPE_INT));
    auto named = column_of(string_int, {Datum(DatumArray{entry(Datum(Slice("x")), Datum(int32_t(1))),
                                                         entry(Datum(Slice("y")), Datum(int32_t(2)))})});
    auto named_result = map_from_entries(string_int, named);
    ASSERT_TRUE(named_result.ok()) << named_result.status();
    EXPECT_EQ("'x'=1,'y'=2", map_rows(named_result.value())[0].value_or("NULL"));
}

// p0_mfe_null_entry, p0_mfe_null_array, p0_mfe_empty: a NULL entry or array is a NULL map, an empty array an empty map.
TEST(SparkMapFunctionsTest, nullEntriesAndEmptyArrays) {
    const auto type = entries_type(TypeDescriptor(TYPE_INT), varchar_type());
    auto input = column_of(type, {Datum(DatumArray{entry(Datum(int32_t(1)), Datum(Slice("a"))), Datum()}), Datum(),
                                  Datum(DatumArray{}), Datum(DatumArray{entry(Datum(int32_t(5)), Datum(Slice("e")))})});
    auto result = map_from_entries(type, input);
    ASSERT_TRUE(result.ok()) << result.status();
    const auto rows = map_rows(result.value());
    ASSERT_EQ(4, rows.size());
    EXPECT_FALSE(rows[0].has_value());
    EXPECT_FALSE(rows[1].has_value());
    EXPECT_EQ("", rows[2].value_or("NULL"));
    EXPECT_EQ("5='e'", rows[3].value_or("NULL"));

    // Spark checks the entries for NULL first: a NULL entry after a NULL key is a NULL map, not an error
    auto null_first = column_of(type, {Datum(DatumArray{entry(Datum(), Datum(Slice("a"))), Datum()})});
    auto null_first_result = map_from_entries(type, null_first);
    ASSERT_TRUE(null_first_result.ok()) << null_first_result.status();
    EXPECT_FALSE(map_rows(null_first_result.value())[0].has_value());

    auto all_null = map_from_entries(type, ColumnHelper::create_const_null_column(3));
    ASSERT_TRUE(all_null.ok()) << all_null.status();
    EXPECT_TRUE(all_null.value()->only_null());
}

// p0_mfe_null_key: [NULL_MAP_KEY].
TEST(SparkMapFunctionsTest, nullKeyRaises) {
    const auto type = entries_type(TypeDescriptor(TYPE_INT), varchar_type());
    auto input = column_of(type, {Datum(DatumArray{entry(Datum(int32_t(1)), Datum(Slice("a")))}),
                                  Datum(DatumArray{entry(Datum(), Datum(Slice("a")))})});
    expect_error(map_from_entries(type, input), "[NULL_MAP_KEY] Cannot use null as map key.");
}

// p0_mfe_duplicate: [DUPLICATED_MAP_KEY] with Spark's text of the key, for an integer and a string key.
TEST(SparkMapFunctionsTest, duplicateKeyRaises) {
    const auto int_keys = entries_type(TypeDescriptor(TYPE_INT), varchar_type());
    auto ints = column_of(int_keys, {Datum(DatumArray{entry(Datum(int32_t(1)), Datum(Slice("a"))),
                                                      entry(Datum(int32_t(1)), Datum(Slice("b")))})});
    expect_error(map_from_entries(int_keys, ints),
                 "[DUPLICATED_MAP_KEY] Duplicate map key 1 was found, please check the input data. If you want to "
                 "remove the duplicated keys, you can set \"spark.sql.mapKeyDedupPolicy\" to \"LAST_WIN\" so that the "
                 "key inserted at last takes precedence.");

    const auto string_keys = entries_type(varchar_type(), TypeDescriptor(TYPE_INT));
    auto strs = column_of(string_keys, {Datum(DatumArray{entry(Datum(Slice("x")), Datum(int32_t(1)))}),
                                        Datum(DatumArray{entry(Datum(Slice("ab")), Datum(int32_t(1))),
                                                         entry(Datum(Slice("y")), Datum(int32_t(2))),
                                                         entry(Datum(Slice("ab")), Datum(int32_t(3)))})});
    expect_error(map_from_entries(string_keys, strs), "Duplicate map key ab was found");

    // the same key in two different rows is not a duplicate
    auto rows_apart = column_of(int_keys, {Datum(DatumArray{entry(Datum(int32_t(1)), Datum(Slice("a")))}),
                                           Datum(DatumArray{entry(Datum(int32_t(1)), Datum(Slice("b")))})});
    EXPECT_TRUE(map_from_entries(int_keys, rows_apart).ok());
}

// A large array goes through the hash buckets: 5000 distinct keys are kept in order, one repeated key at the end
// raises.
TEST(SparkMapFunctionsTest, largeArrayUsesTheHashPath) {
    const auto type = entries_type(TypeDescriptor(TYPE_BIGINT), TypeDescriptor(TYPE_BIGINT));
    DatumArray entries;
    for (int64_t i = 0; i < 5000; ++i) {
        entries.push_back(entry(Datum(i * 7919), Datum(i)));
    }
    auto input = column_of(type, {Datum(entries)});
    auto result = map_from_entries(type, input);
    ASSERT_TRUE(result.ok()) << result.status();
    const auto* map = down_cast<const MapColumn*>(ColumnHelper::get_data_column(result.value().get()));
    ASSERT_EQ(5000, map->keys_column()->size());
    EXPECT_EQ("0", map->keys_column()->debug_item(0));
    EXPECT_EQ(std::to_string(4999 * 7919), map->keys_column()->debug_item(4999));

    entries.push_back(entry(Datum(int64_t(2500 * 7919)), Datum(int64_t(-1))));
    auto repeated = column_of(type, {Datum(entries)});
    expect_error(map_from_entries(type, repeated), "Duplicate map key " + std::to_string(2500 * 7919) + " was found");
}

// Rows of 16 entries are checked pairwise and longer rows with a map of their own: both sizes in one column, a large
// row before small ones, and a repeated key at the last entry of a 16-entry and of a 17-entry row.
TEST(SparkMapFunctionsTest, pairwiseAndHashedRowsInOneColumn) {
    const auto type = entries_type(TypeDescriptor(TYPE_BIGINT), TypeDescriptor(TYPE_BIGINT));
    auto distinct = [](int64_t n) {
        DatumArray entries;
        for (int64_t i = 0; i < n; ++i) {
            entries.push_back(entry(Datum(i), Datum(i)));
        }
        return entries;
    };
    auto input = column_of(type, {Datum(distinct(3000)), Datum(distinct(16)), Datum(distinct(17)),
                                  Datum(distinct(1)), Datum(DatumArray{}), Datum(distinct(2))});
    auto result = map_from_entries(type, input);
    ASSERT_TRUE(result.ok()) << result.status();
    const auto* map = down_cast<const MapColumn*>(ColumnHelper::get_data_column(result.value().get()));
    EXPECT_EQ(6, map->size());
    EXPECT_EQ(3000 + 16 + 17 + 1 + 0 + 2, map->keys_column()->size());

    for (int64_t n : {16, 17}) {
        DatumArray entries = distinct(n - 1);
        entries.push_back(entry(Datum(int64_t(3)), Datum(int64_t(-1))));
        auto repeated = column_of(type, {Datum(distinct(3000)), Datum(entries)});
        expect_error(map_from_entries(type, repeated), "Duplicate map key 3 was found");
    }
}

// p0_mfe_complex_value: a value of a complex type is copied as it is; a constant array gives one map per row.
TEST(SparkMapFunctionsTest, complexValuesAndConstants) {
    const auto ints = TypeDescriptor::create_array_type(TypeDescriptor(TYPE_INT));
    const auto type = entries_type(varchar_type(), ints);
    auto one = ColumnHelper::create_column(type, true);
    one->append_datum(Datum(DatumArray{entry(Datum(Slice("a")), Datum(DatumArray{Datum(int32_t(1)), Datum(int32_t(2))})),
                                       entry(Datum(Slice("b")), Datum(DatumArray{Datum(int32_t(3))}))}));
    ColumnPtr constant = ConstColumn::create(std::move(one), 2);
    auto result = map_from_entries(type, constant);
    ASSERT_TRUE(result.ok()) << result.status();
    const auto rows = map_rows(result.value());
    ASSERT_EQ(2, rows.size());
    EXPECT_EQ(rows[0], rows[1]);
    EXPECT_NE(std::string::npos, rows[0].value_or("").find("'a'=")) << rows[0].value_or("NULL");
    EXPECT_NE(std::string::npos, rows[0].value_or("").find("'b'=")) << rows[0].value_or("NULL");
}

// Batch 15 (batch15-leftovers.md 1.3, tools/spark-compat/diff/probes/b15_leftovers.sql, research/evidence-b15): Spark
// 4.2 normalizes a -0.0 key of a DOUBLE or FLOAT map to 0.0 before the duplicate check and in the map; Spark 3.5 keeps
// -0.0 as a key of its own. b15_mfe_zero_size: (0.0, 1), (-0.0, 2) is a map of 2 keys [0.0, -0.0] on 3.5 and
// [DUPLICATED_MAP_KEY] "Duplicate map key -0.0" on 4.2 (the key as written).
TEST(SparkMapFunctionsTest, negativeZeroDoubleKeysByVersion) {
    const auto type = entries_type(TypeDescriptor(TYPE_DOUBLE), TypeDescriptor(TYPE_INT));
    auto zeros = column_of(type, {Datum(DatumArray{entry(Datum(0.0), Datum(int32_t(1))),
                                                   entry(Datum(-0.0), Datum(int32_t(2)))})});
    // Spark 3.5, with the mode and without it (a view of batch 13)
    auto with_mode = map_from_entries(type, zeros, 0);
    ASSERT_TRUE(with_mode.ok()) << with_mode.status();
    EXPECT_EQ((std::vector<std::string>{"+0", "-0"}), signed_keys<double>(with_mode.value()));
    auto without_mode = map_from_entries(type, zeros);
    ASSERT_TRUE(without_mode.ok()) << without_mode.status();
    EXPECT_EQ((std::vector<std::string>{"+0", "-0"}), signed_keys<double>(without_mode.value()));
    expect_error(map_from_entries(type, zeros, 1),
                 "[DUPLICATED_MAP_KEY] Duplicate map key -0.0 was found, please check the input data.");

    // b15_mfe_neg_zero_string, b15_mfe_map_keys: the single -0.0 key is 0.0 on 4.2 and -0.0 on 3.5
    auto negative = column_of(type, {Datum(DatumArray{entry(Datum(-0.0), Datum(int32_t(1))),
                                                      entry(Datum(1.0), Datum(int32_t(2)))})});
    auto v35 = map_from_entries(type, negative, 0);
    ASSERT_TRUE(v35.ok()) << v35.status();
    EXPECT_EQ("-0", signed_keys<double>(v35.value())[0]);
    auto v42 = map_from_entries(type, negative, 1);
    ASSERT_TRUE(v42.ok()) << v42.status();
    EXPECT_EQ("+0", signed_keys<double>(v42.value())[0]);
    EXPECT_EQ(2, signed_keys<double>(v42.value()).size());

    // NaN is one key in both versions (b15_mfe_nan_dup), as before batch 15
    const double nan = std::numeric_limits<double>::quiet_NaN();
    auto nans = column_of(type, {Datum(DatumArray{entry(Datum(nan), Datum(int32_t(1))),
                                                  entry(Datum(nan), Datum(int32_t(2)))})});
    expect_error(map_from_entries(type, nans, 0), "Duplicate map key NaN was found");
    expect_error(map_from_entries(type, nans, 1), "Duplicate map key NaN was found");
}

// b15_mfe_float_neg_zero: the same for FLOAT keys (cast(-0.0D as float)): 2 keys on 3.5, DUPLICATED_MAP_KEY -0.0
// on 4.2.
TEST(SparkMapFunctionsTest, negativeZeroFloatKeysByVersion) {
    const auto type = entries_type(TypeDescriptor(TYPE_FLOAT), TypeDescriptor(TYPE_INT));
    auto zeros = column_of(type, {Datum(DatumArray{entry(Datum(0.0F), Datum(int32_t(1))),
                                                   entry(Datum(-0.0F), Datum(int32_t(2)))})});
    auto v35 = map_from_entries(type, zeros, 0);
    ASSERT_TRUE(v35.ok()) << v35.status();
    EXPECT_EQ((std::vector<std::string>{"+0", "-0"}), signed_keys<float>(v35.value()));
    expect_error(map_from_entries(type, zeros, 1), "Duplicate map key -0.0 was found");
}

// b15_mfe_column_zero: a -0.0 computed per row (f * 0.0 * -1), several rows of a column, and a row of more than 16
// entries, which checks its keys through the hash buckets: the normalized keys share one hash on 4.2.
TEST(SparkMapFunctionsTest, negativeZeroKeysOfAColumn) {
    const auto type = entries_type(TypeDescriptor(TYPE_DOUBLE), TypeDescriptor(TYPE_INT));
    auto rows = column_of(type, {Datum(DatumArray{entry(Datum(-0.0), Datum(int32_t(1)))}), Datum(),
                                 Datum(DatumArray{entry(Datum(2.5), Datum(int32_t(1))),
                                                  entry(Datum(-0.0), Datum(int32_t(2)))})});
    auto v42 = map_from_entries(type, rows, 1);
    ASSERT_TRUE(v42.ok()) << v42.status();
    EXPECT_EQ((std::vector<std::string>{"+0", "x", "+0"}), signed_keys<double>(v42.value()));
    EXPECT_FALSE(map_rows(v42.value())[1].has_value());
    auto v35 = map_from_entries(type, rows, 0);
    ASSERT_TRUE(v35.ok()) << v35.status();
    EXPECT_EQ((std::vector<std::string>{"-0", "x", "-0"}), signed_keys<double>(v35.value()));

    DatumArray large;
    for (int32_t i = 1; i <= 20; ++i) {
        large.push_back(entry(Datum(double(i)), Datum(i)));
    }
    large.push_back(entry(Datum(0.0), Datum(int32_t(0))));
    large.push_back(entry(Datum(-0.0), Datum(int32_t(-1))));
    auto hashed = column_of(type, {Datum(large)});
    EXPECT_TRUE(map_from_entries(type, hashed, 0).ok());
    expect_error(map_from_entries(type, hashed, 1), "Duplicate map key -0.0 was found");
}

// The version mode must be a known constant.
TEST(SparkMapFunctionsTest, versionModeIsChecked) {
    const auto type = entries_type(TypeDescriptor(TYPE_DOUBLE), TypeDescriptor(TYPE_INT));
    auto input = column_of(type, {Datum(DatumArray{entry(Datum(1.0), Datum(int32_t(1)))})});
    EXPECT_FALSE(map_from_entries(type, input, 7).ok());
}

// ---- Batch 16 (batch16-leftovers.md 1.3): spark_map_from_arrays(keys, values, version_mode, constant_map), Spark's
// map_from_arrays and Spark's map(k1, v1, ...), with the key checks of map_from_entries. The expected values are the
// measured Spark 3.5.2 / 4.2.0 outputs (ansi=false) of tools/spark-compat/diff/probes/b16_leftovers.sql
// (research/evidence-b16/spark-{3.5,4.2}-LEGACY.txt) and of the scratch probes listed in audit-b16.md 4.3.

namespace {

StatusOr<ColumnPtr> map_from_arrays(const TypeDescriptor& key, const TypeDescriptor& value, const ColumnPtr& keys,
                                    const ColumnPtr& values, int8_t mode, bool constant_map) {
    std::unique_ptr<FunctionContext> ctx(FunctionContext::create_test_context(
            std::vector<FunctionContext::TypeDesc>{TypeDescriptor::create_array_type(key),
                                                   TypeDescriptor::create_array_type(value),
                                                   TypeDescriptor(TYPE_TINYINT), TypeDescriptor(TYPE_BOOLEAN)},
            TypeDescriptor::create_map_type(key, value)));
    const size_t rows = keys->size();
    return SparkMapFunctions::map_from_arrays(
            ctx.get(), Columns{keys, values, ColumnHelper::create_const_column<TYPE_TINYINT>(mode, rows),
                               ColumnHelper::create_const_column<TYPE_BOOLEAN>(constant_map ? 1 : 0, rows)});
}

ColumnPtr array_rows(const TypeDescriptor& element, const std::vector<Datum>& rows) {
    return column_of(TypeDescriptor::create_array_type(element), rows);
}

Datum ints(std::initializer_list<int32_t> values) {
    DatumArray array;
    for (int32_t value : values) {
        array.emplace_back(value);
    }
    return Datum(array);
}

Datum doubles(std::initializer_list<double> values) {
    DatumArray array;
    for (double value : values) {
        array.emplace_back(value);
    }
    return Datum(array);
}

Datum strings(std::initializer_list<const char*> values) {
    DatumArray array;
    for (const char* value : values) {
        array.emplace_back(value == nullptr ? Datum() : Datum(Slice(value)));
    }
    return Datum(array);
}

} // namespace

// The map in key order, a NULL value kept; a NULL key array or value array is a NULL map (b16 scratch probes
// zz_mfa_null_keys_array, zz_mfa_null_values_array), empty arrays an empty map; a constant input is one map per row.
TEST(SparkMapFunctionsTest, mapFromArraysBuildsTheMap) {
    const TypeDescriptor int_type(TYPE_INT);
    auto keys = array_rows(int_type, {ints({1, 2}), Datum(), ints({3}), ints({})});
    auto values = array_rows(varchar_type(), {strings({"a", nullptr}), strings({"x"}), Datum(), strings({})});
    for (int8_t mode : {0, 1}) {
        auto result = map_from_arrays(int_type, varchar_type(), keys, values, mode, false);
        ASSERT_TRUE(result.ok()) << result.status();
        const auto rows = map_rows(result.value());
        ASSERT_EQ(4, rows.size());
        EXPECT_EQ("1='a',2=NULL", rows[0].value_or("NULL"));
        EXPECT_FALSE(rows[1].has_value());
        EXPECT_FALSE(rows[2].has_value());
        EXPECT_EQ("", rows[3].value_or("NULL"));
    }
    auto one = ColumnHelper::create_column(TypeDescriptor::create_array_type(int_type), true);
    one->append_datum(ints({1, 2}));
    ColumnPtr constant_keys = ConstColumn::create(std::move(one), 2);
    auto two_values = array_rows(varchar_type(), {strings({"a", "b"}), strings({"c", "d"})});
    auto result = map_from_arrays(int_type, varchar_type(), constant_keys, two_values, 0, false);
    ASSERT_TRUE(result.ok()) << result.status();
    EXPECT_EQ((std::vector<std::optional<std::string>>{"1='a',2='b'", "1='c',2='d'"}), map_rows(result.value()));

    auto all_null = map_from_arrays(int_type, varchar_type(), ColumnHelper::create_const_null_column(2), two_values,
                                    0, false);
    ASSERT_TRUE(all_null.ok()) << all_null.status();
    EXPECT_TRUE(all_null.value()->only_null());
}

// b16_map_int_dup, b16_mfa_int_dup: [DUPLICATED_MAP_KEY] at the later key (map(1, 'a', 1, 'b') was {1:"b"} before);
// b16_map_column_dup: at run time, in the row that repeats a key (map(g, 'a', 0, 'b'), g = 0); zz_map_null_key,
// zz_mfa_null_key: [NULL_MAP_KEY]; zz_map_dup_null_first: a repeated key before a NULL key is the duplicate;
// zz_mfa_len_mismatch: Spark's message without an error class.
TEST(SparkMapFunctionsTest, mapFromArraysChecksTheKeys) {
    const TypeDescriptor int_type(TYPE_INT);
    for (int8_t mode : {0, 1}) {
        auto dup = map_from_arrays(int_type, varchar_type(), array_rows(int_type, {ints({1, 1})}),
                                   array_rows(varchar_type(), {strings({"a", "b"})}), mode, true);
        expect_error(dup,
                     "[DUPLICATED_MAP_KEY] Duplicate map key 1 was found, please check the input data. If you want "
                     "to remove the duplicated keys, you can set \"spark.sql.mapKeyDedupPolicy\" to \"LAST_WIN\" so "
                     "that the key inserted at last takes precedence.");

        auto by_row = map_from_arrays(int_type, varchar_type(), array_rows(int_type, {ints({1, 0}), ints({0, 0})}),
                                      array_rows(varchar_type(), {strings({"a", "b"}), strings({"a", "b"})}), mode,
                                      false);
        expect_error(by_row, "Duplicate map key 0 was found");

        DatumArray with_null{Datum(int32_t(1)), Datum()};
        auto null_key = map_from_arrays(int_type, varchar_type(), array_rows(int_type, {Datum(with_null)}),
                                        array_rows(varchar_type(), {strings({"a", "b"})}), mode, false);
        expect_error(null_key, "[NULL_MAP_KEY] Cannot use null as map key.");

        DatumArray dup_then_null{Datum(int32_t(1)), Datum(int32_t(1)), Datum()};
        auto dup_first = map_from_arrays(int_type, varchar_type(), array_rows(int_type, {Datum(dup_then_null)}),
                                         array_rows(varchar_type(), {strings({"a", "b", "c"})}), mode, true);
        expect_error(dup_first, "Duplicate map key 1 was found");

        auto length = map_from_arrays(int_type, varchar_type(), array_rows(int_type, {ints({1, 2})}),
                                      array_rows(varchar_type(), {strings({"a"})}), mode, false);
        expect_error(length, "The key array and value array of MapData must have the same length.");

        // the same key in two rows is not a duplicate; a string key prints as it is (zz_map_dup_str)
        auto apart = map_from_arrays(int_type, varchar_type(), array_rows(int_type, {ints({1}), ints({1})}),
                                     array_rows(varchar_type(), {strings({"a"}), strings({"b"})}), mode, false);
        EXPECT_TRUE(apart.ok()) << apart.status();
        auto string_dup = map_from_arrays(varchar_type(), int_type, array_rows(varchar_type(), {strings({"a", "a"})}),
                                          array_rows(int_type, {ints({1, 2})}), mode, true);
        expect_error(string_dup, "Duplicate map key a was found");
    }
}

// The -0.0 keys. Spark 3.5 keeps -0.0 a key of its own everywhere (b16_map_literal_key, b16_mfa_literal_key:
// [0.0, -0.0] are two keys, the key reads -0.0). Spark 4.2 compares -0.0 as 0.0 and reports the later key as written
// (zz_map_two_lit_plain, b16_mfa_literal_key: "-0.0"; b16_mfa_column_key, zz_map_col_neg_plain: "0.0"); the map keeps
// the key as written (b16_map_column_key, zz_mfa_lit_single: -0.0) unless it is a map() of constants, which Spark's
// optimizer folds with the key normalized (b16_map_literal_key, b16_map_float: 0.0). NaN is one key in both
// (zz_mfa_nan_dup).
TEST(SparkMapFunctionsTest, mapFromArraysNegativeZeroKeysByVersion) {
    const TypeDescriptor double_type(TYPE_DOUBLE);
    const TypeDescriptor int_type(TYPE_INT);
    auto zeros = array_rows(double_type, {doubles({0.0, -0.0})});
    auto two_values = array_rows(int_type, {ints({1, 2})});
    for (bool constant_map : {false, true}) {
        auto v35 = map_from_arrays(double_type, int_type, zeros, two_values, 0, constant_map);
        ASSERT_TRUE(v35.ok()) << v35.status();
        EXPECT_EQ((std::vector<std::string>{"+0", "-0"}), signed_keys<double>(v35.value()));
        expect_error(map_from_arrays(double_type, int_type, zeros, two_values, 1, constant_map),
                     "[DUPLICATED_MAP_KEY] Duplicate map key -0.0 was found");
    }
    auto negative_first = array_rows(double_type, {doubles({-0.0, 0.0})});
    expect_error(map_from_arrays(double_type, int_type, negative_first, two_values, 1, false),
                 "Duplicate map key 0.0 was found");
    EXPECT_TRUE(map_from_arrays(double_type, int_type, negative_first, two_values, 0, false).ok());

    auto single = array_rows(double_type, {doubles({-0.0, 1.0})});
    const std::vector<std::pair<int8_t, bool>> cases{{0, false}, {0, true}, {1, false}, {1, true}};
    const std::vector<std::string> expected{"-0", "-0", "-0", "+0"};
    for (size_t i = 0; i < cases.size(); ++i) {
        auto result = map_from_arrays(double_type, int_type, single, two_values, cases[i].first, cases[i].second);
        ASSERT_TRUE(result.ok()) << result.status();
        EXPECT_EQ(expected[i], signed_keys<double>(result.value())[0])
                << "mode " << int(cases[i].first) << " constant " << cases[i].second;
    }

    // FLOAT keys the same way (b16_map_float)
    const TypeDescriptor float_type(TYPE_FLOAT);
    auto float_keys = column_of(TypeDescriptor::create_array_type(float_type),
                                {Datum(DatumArray{Datum(-0.0F)}), Datum(DatumArray{Datum(0.0F), Datum(-0.0F)})});
    auto float_values = array_rows(int_type, {ints({1}), ints({1, 2})});
    auto float_v35 = map_from_arrays(float_type, int_type, float_keys, float_values, 0, true);
    ASSERT_TRUE(float_v35.ok()) << float_v35.status();
    EXPECT_EQ((std::vector<std::string>{"-0", "+0", "-0"}), signed_keys<float>(float_v35.value()));
    expect_error(map_from_arrays(float_type, int_type, float_keys, float_values, 1, true),
                 "Duplicate map key -0.0 was found");

    // a row of more than 16 keys goes through the hash buckets: the normalized keys share one hash on 4.2
    DatumArray large;
    for (int32_t i = 1; i <= 20; ++i) {
        large.emplace_back(double(i));
    }
    large.emplace_back(0.0);
    large.emplace_back(-0.0);
    DatumArray large_values;
    for (int32_t i = 0; i < 22; ++i) {
        large_values.emplace_back(i);
    }
    auto hashed_keys = array_rows(double_type, {Datum(large)});
    auto hashed_values = array_rows(int_type, {Datum(large_values)});
    EXPECT_TRUE(map_from_arrays(double_type, int_type, hashed_keys, hashed_values, 0, false).ok());
    expect_error(map_from_arrays(double_type, int_type, hashed_keys, hashed_values, 1, false),
                 "Duplicate map key -0.0 was found");

    const double nan = std::numeric_limits<double>::quiet_NaN();
    auto nans = array_rows(double_type, {doubles({nan, nan})});
    expect_error(map_from_arrays(double_type, int_type, nans, two_values, 0, false), "Duplicate map key NaN was found");
    expect_error(map_from_arrays(double_type, int_type, nans, two_values, 1, false), "Duplicate map key NaN was found");
}

// The version mode and the constant map flag must be constants.
TEST(SparkMapFunctionsTest, mapFromArraysArgumentsAreChecked) {
    const TypeDescriptor int_type(TYPE_INT);
    auto keys = array_rows(int_type, {ints({1})});
    auto values = array_rows(int_type, {ints({1})});
    EXPECT_FALSE(map_from_arrays(int_type, int_type, keys, values, 7, false).ok());
    std::unique_ptr<FunctionContext> ctx(FunctionContext::create_test_context(
            std::vector<FunctionContext::TypeDesc>{TypeDescriptor::create_array_type(int_type),
                                                   TypeDescriptor::create_array_type(int_type),
                                                   TypeDescriptor(TYPE_TINYINT), TypeDescriptor(TYPE_BOOLEAN)},
            TypeDescriptor::create_map_type(int_type, int_type)));
    Columns not_constant{keys, values, ColumnHelper::create_const_column<TYPE_TINYINT>(0, 1),
                         column_of(TypeDescriptor(TYPE_BOOLEAN), {Datum(uint8_t(1))})};
    EXPECT_FALSE(SparkMapFunctions::map_from_arrays(ctx.get(), not_constant).ok());
    EXPECT_FALSE(SparkMapFunctions::map_from_arrays(ctx.get(), Columns{keys, values}).ok());
}

} // namespace starrocks
