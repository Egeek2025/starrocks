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

} // namespace starrocks
