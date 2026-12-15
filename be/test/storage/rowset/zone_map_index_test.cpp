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

// This file is based on code available under the Apache license here:
//   https://github.com/apache/incubator-doris/blob/master/be/test/olap/rowset/segment_v2/zone_map_index_test.cpp

// Licensed to the Apache Software Foundation (ASF) under one
// or more contributor license agreements.  See the NOTICE file
// distributed with this work for additional information
// regarding copyright ownership.  The ASF licenses this file
// to you under the Apache License, Version 2.0 (the
// "License"); you may not use this file except in compliance
// with the License.  You may obtain a copy of the License at
//
//   http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing,
// software distributed under the License is distributed on an
// "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
// KIND, either express or implied.  See the License for the
// specific language governing permissions and limitations
// under the License.

#include "storage/rowset/zone_map_index.h"

#include <gtest/gtest.h>

#include <memory>
#include <string>

#include "cache/mem_cache/page_cache.h"
#include "column/binary_column.h"
#include "common/config.h"
#include "fs/fs_memory.h"
#include "storage/rowset/column_writer.h"
#include "storage/tablet_schema_helper.h"
#include "testutil/assert.h"
#include "util/slice.h"

namespace starrocks {

class ColumnZoneMapTest : public testing::Test {
protected:
    const std::string kTestDir = "/zone_map_index_test";

    void SetUp() override {
        _mem_tracker = std::make_unique<MemTracker>();
        _fs = std::make_shared<MemoryFileSystem>();
        ASSERT_TRUE(_fs->create_dir(kTestDir).ok());
    }

    void TearDown() override {}

    void test_string(const std::string& testname, TypeInfoPtr type_info) {
        std::string filename = kTestDir + "/" + testname;

        auto builder = ZoneMapIndexWriter::create(type_info.get());
        std::vector<std::string> values1 = {"aaaa", "bbbb", "cccc", "dddd", "eeee", "ffff"};
        for (auto& value : values1) {
            Slice slice(value);
            builder->add_values((const uint8_t*)&slice, 1);
        }
        ASSERT_OK(builder->flush());
        std::vector<std::string> values2 = {"aaaaa", "bbbbb", "ccccc", "ddddd", "eeeee", "fffff"};
        for (auto& value : values2) {
            Slice slice(value);
            builder->add_values((const uint8_t*)&slice, 1);
        }
        builder->add_nulls(1);
        ASSERT_OK(builder->flush());
        for (int i = 0; i < 6; ++i) {
            builder->add_nulls(1);
        }
        ASSERT_OK(builder->flush());
        // write out zone map index
        ColumnIndexMetaPB index_meta;
        {
            ASSIGN_OR_ABORT(auto wfile, _fs->new_writable_file(filename))
            ASSERT_TRUE(builder->finish(wfile.get(), &index_meta).ok());
            ASSERT_EQ(ZONE_MAP_INDEX, index_meta.type());
            ASSERT_OK(wfile->close());
        }

        IndexReadOptions opts;
        ASSIGN_OR_ABORT(auto rfile, _fs->new_random_access_file(filename))
        opts.read_file = rfile.get();
        opts.use_page_cache = false;
        OlapReaderStatistics stats;
        opts.stats = &stats;
        ZoneMapIndexReader column_zone_map;
        ASSIGN_OR_ABORT(auto r, column_zone_map.load(opts, index_meta.zone_map_index()))
        ASSERT_TRUE(r);
        ASSERT_EQ(3, column_zone_map.num_pages());
        const std::vector<ZoneMapPB>& zone_maps = column_zone_map.page_zone_maps();
        ASSERT_EQ(3, zone_maps.size());
        size_t pfx = config::enable_string_prefix_zonemap ? (size_t)config::string_prefix_zonemap_prefix_len : 64;
        check_result_prefix(zone_maps[0], true, true, "aaaa", "ffff", false, true, pfx);
        ASSERT_EQ(false, zone_maps[0].has_null());
        ASSERT_EQ(true, zone_maps[0].has_not_null());

        check_result_prefix(zone_maps[1], true, true, "aaaaa", "fffff", true, true, pfx);
        ASSERT_EQ(true, zone_maps[1].has_null());
        ASSERT_EQ(true, zone_maps[1].has_not_null());

        ASSERT_EQ(true, zone_maps[2].has_null());
        ASSERT_EQ(false, zone_maps[2].has_not_null());
    }

    void write_file(ZoneMapIndexWriter& builder, ColumnIndexMetaPB& meta, std::string filename);
    void load_zone_map(ZoneMapIndexReader& reader, ColumnIndexMetaPB& meta, std::string filename);
    void check_result(const ZoneMapPB& zone_map, bool has_min, bool has_max, const std::string& min,
                      const std::string& max, bool has_null, bool has_not_null);

    // Check with prefix truncation semantics for string zonemap entries: min is prefix; max is prefix possibly with 0xFF.
    void check_result_prefix(const ZoneMapPB& zone_map, bool has_min, bool has_max, const std::string& min,
                             const std::string& max, bool has_null, bool has_not_null, size_t prefix_len = 64) {
        ASSERT_EQ(has_min, zone_map.has_min());
        ASSERT_EQ(has_max, zone_map.has_max());
        if (has_min) {
            const auto& zmin = zone_map.min();
            ASSERT_TRUE(min.rfind(zmin, 0) == 0 || zmin == min.substr(0, std::min(prefix_len, min.size())));
            ASSERT_TRUE(zmin <= min);
        }
        if (has_max) {
            ASSERT_TRUE(zone_map.max() >= max);
        }
        ASSERT_EQ(has_null, zone_map.has_null());
        ASSERT_EQ(has_not_null, zone_map.has_not_null());
    }

    std::shared_ptr<MemoryFileSystem> _fs = nullptr;
    std::unique_ptr<MemTracker> _mem_tracker = nullptr;
};

void ColumnZoneMapTest::check_result(const ZoneMapPB& zone_map, bool has_min, bool has_max, const std::string& min,
                                     const std::string& max, bool has_null, bool has_not_null) {
    ASSERT_EQ(has_min, zone_map.has_min());
    ASSERT_EQ(has_max, zone_map.has_max());
    ASSERT_EQ(min, zone_map.min());
    ASSERT_EQ(max, zone_map.max());
    ASSERT_EQ(has_null, zone_map.has_null());
    ASSERT_EQ(has_not_null, zone_map.has_not_null());
}

void ColumnZoneMapTest::write_file(ZoneMapIndexWriter& builder, ColumnIndexMetaPB& meta, std::string filename) {
    ASSIGN_OR_ABORT(auto file, _fs->new_writable_file(filename))
    ASSERT_TRUE(builder.finish(file.get(), &meta).ok());
    ASSERT_EQ(ZONE_MAP_INDEX, meta.type());
    ASSERT_OK(file->close());
}

void ColumnZoneMapTest::load_zone_map(ZoneMapIndexReader& reader, ColumnIndexMetaPB& meta, std::string filename) {
    IndexReadOptions opts;
    ASSIGN_OR_ABORT(auto rfile, _fs->new_random_access_file(filename))
    opts.read_file = rfile.get();
    opts.use_page_cache = false;
    OlapReaderStatistics stats;
    opts.stats = &stats;
    ASSERT_TRUE(reader.load(opts, meta.zone_map_index()).value());
    if (!meta.zone_map_index().segment_zone_map().has_not_null()) {
        delete meta.mutable_zone_map_index()->mutable_segment_zone_map()->release_min();
        delete meta.mutable_zone_map_index()->mutable_segment_zone_map()->release_max();
    }
}

TEST_F(ColumnZoneMapTest, PartialNullPage1) {
    std::string filename = kTestDir + "/PartialNullPage1";

    TabletColumn int_column = create_int_key(0);
    TypeInfoPtr type_info = get_type_info(int_column);

    auto writer = ZoneMapIndexWriter::create(type_info.get());

    // add two page
    writer->add_nulls(10);
    writer->flush();

    std::vector<int> values = {1, 2, 3, 4, 5};
    writer->add_values(values.data(), 5);
    writer->flush();

    // write
    ColumnIndexMetaPB index_meta;
    write_file(*writer, index_meta, filename);

    // read
    ZoneMapIndexReader reader;
    load_zone_map(reader, index_meta, filename);

    // page zone map
    ASSERT_EQ(2, reader.num_pages());
    const auto& zone_maps = reader.page_zone_maps();
    ASSERT_EQ(2, zone_maps.size());

    check_result(zone_maps[0], false, false, "", "", true, false);
    check_result(zone_maps[1], true, true, "1", "5", false, true);

    // segment zonemap
    const auto& segment_zonemap = index_meta.zone_map_index().segment_zone_map();
    check_result(segment_zonemap, true, true, "1", "5", true, true);
}

TEST_F(ColumnZoneMapTest, PartialNullPage2) {
    std::string filename = kTestDir + "/PartialNullPage2";

    TabletColumn int_column = create_int_key(0);
    TypeInfoPtr type_info = get_type_info(int_column);

    auto writer = ZoneMapIndexWriter::create(type_info.get());

    // add two page
    std::vector<int> values = {1, 2, 3, 4, 5};
    writer->add_values(values.data(), 5);
    writer->flush();

    writer->add_nulls(10);
    writer->flush();

    // write
    ColumnIndexMetaPB index_meta;
    write_file(*writer, index_meta, filename);

    // read
    ZoneMapIndexReader reader;
    load_zone_map(reader, index_meta, filename);

    // page zone map
    ASSERT_EQ(2, reader.num_pages());
    const auto& zone_maps = reader.page_zone_maps();
    ASSERT_EQ(2, zone_maps.size());

    check_result(zone_maps[0], true, true, "1", "5", false, true);
    check_result(zone_maps[1], false, false, "", "", true, false);

    // segment zonemap
    const auto& segment_zonemap = index_meta.zone_map_index().segment_zone_map();
    check_result(segment_zonemap, true, true, "1", "5", true, true);
}

TEST_F(ColumnZoneMapTest, StringResize) {
    std::string filename = kTestDir + "/StringResize";

    TabletColumn varchar_column = create_varchar_key(0);
    TypeInfoPtr type_info = get_type_info(varchar_column);

    auto writer = ZoneMapIndexWriter::create(type_info.get());

    // add two page
    std::string str1 = std::string("01234");
    std::string str2 = std::string("0123456789");
    std::string str3;
    std::string str4;
    for (size_t i = 0; i < 10; i++) {
        str3.append(str2);
    }
    for (size_t i = 0; i < 20; i++) {
        str4.append(str2);
    }
    std::vector<Slice> values1 = {{str1.data(), str1.size()}, {str2.data(), str2.size()}};
    writer->add_values(values1.data(), 2);
    writer->flush();

    std::vector<Slice> values2 = {{str3.data(), str3.size()}, {str4.data(), str4.size()}};
    writer->add_values(values2.data(), 2);
    writer->flush();

    // write
    ColumnIndexMetaPB index_meta;
    write_file(*writer, index_meta, filename);

    // read
    ZoneMapIndexReader reader;
    load_zone_map(reader, index_meta, filename);

    // page zone map
    ASSERT_EQ(2, reader.num_pages());
    const auto& zone_maps = reader.page_zone_maps();
    ASSERT_EQ(2, zone_maps.size());

    size_t pfx = config::enable_string_prefix_zonemap ? (size_t)config::string_prefix_zonemap_prefix_len : 64;
    check_result_prefix(zone_maps[0], true, true, str1, str2, false, true, pfx);
    check_result_prefix(zone_maps[1], true, true, str3, str4, false, true, pfx);

    // segment zonemap
    const auto& segment_zonemap = index_meta.zone_map_index().segment_zone_map();
    check_result_prefix(segment_zonemap, true, true, str1, str4, false, true, pfx);
}

TEST_F(ColumnZoneMapTest, AllNullPage) {
    std::string filename = kTestDir + "/AllNullPage";

    TabletColumn int_column = create_int_key(0);
    TypeInfoPtr type_info = get_type_info(int_column);

    auto writer = ZoneMapIndexWriter::create(type_info.get());

    // add one page
    writer->add_nulls(10);
    writer->flush();

    // write
    ColumnIndexMetaPB index_meta;
    write_file(*writer, index_meta, filename);

    // read
    ZoneMapIndexReader reader;
    load_zone_map(reader, index_meta, filename);

    // page zone map
    ASSERT_EQ(1, reader.num_pages());
    const auto& zone_maps = reader.page_zone_maps();
    ASSERT_EQ(1, zone_maps.size());

    check_result(zone_maps[0], false, false, "", "", true, false);

    // segment zonemap
    const auto& segment_zonemap = index_meta.zone_map_index().segment_zone_map();
    check_result(segment_zonemap, false, false, "", "", true, false);
}

// Test for int
TEST_F(ColumnZoneMapTest, NormalTestIntPage) {
    std::string filename = kTestDir + "/NormalTestIntPage";

    TabletColumn int_column = create_int_key(0);
    TypeInfoPtr type_info = get_type_info(int_column);

    std::unique_ptr<ZoneMapIndexWriter> builder = ZoneMapIndexWriter::create(type_info.get());
    std::vector<int> values1 = {1, 10, 11, 20, 21, 22};
    for (auto value : values1) {
        builder->add_values((const uint8_t*)&value, 1);
    }
    ASSERT_OK(builder->flush());
    std::vector<int> values2 = {2, 12, 31, 23, 21, 22};
    for (auto value : values2) {
        builder->add_values((const uint8_t*)&value, 1);
    }
    builder->add_nulls(1);
    ASSERT_OK(builder->flush());
    builder->add_nulls(6);
    ASSERT_OK(builder->flush());
    // write out zone map index
    ColumnIndexMetaPB index_meta;
    write_file(*builder, index_meta, filename);

    ZoneMapIndexReader column_zone_map;
    load_zone_map(column_zone_map, index_meta, filename);

    ASSERT_EQ(3, column_zone_map.num_pages());
    const std::vector<ZoneMapPB>& zone_maps = column_zone_map.page_zone_maps();
    ASSERT_EQ(3, zone_maps.size());

    check_result(zone_maps[0], true, true, "1", "22", false, true);
    check_result(zone_maps[1], true, true, "2", "31", true, true);
    check_result(zone_maps[2], false, false, "", "", true, false);
}

// Test for string
TEST_F(ColumnZoneMapTest, NormalTestVarcharPage) {
    TabletColumn varchar_column = create_varchar_key(0);
    TypeInfoPtr type_info = get_type_info(varchar_column);
    // Use prefix check inside test_string by reading page checks
    test_string("NormalTestVarcharPage", type_info);
}

// Test for string
TEST_F(ColumnZoneMapTest, NormalTestCharPage) {
    TabletColumn char_column = create_char_key(0);
    TypeInfoPtr type_info = get_type_info(char_column);
    test_string("NormalTestCharPage", type_info);
}

// Test for varbinary
TEST_F(ColumnZoneMapTest, NormalTestVarbinaryPage) {
    TabletColumn varbinary_column = create_varbinary_key(0);
    TypeInfoPtr type_info = get_type_info(varbinary_column);
    test_string("NormalTestVarbinaryPage", type_info);
}

// Test for varbinary with binary data
TEST_F(ColumnZoneMapTest, VarbinaryWithBinaryData) {
    std::string filename = kTestDir + "/VarbinaryWithBinaryData";

    TabletColumn varbinary_column = create_varbinary_key(0);
    TypeInfoPtr type_info = get_type_info(varbinary_column);

    auto writer = ZoneMapIndexWriter::create(type_info.get());

    // Add binary data with various patterns
    std::vector<std::string> binary_values1 = {
            std::string("\x00\x01\x02\x03", 4), // Binary data starting with null bytes
            std::string("\xFF\xFE\xFD\xFC", 4), // Binary data with high bytes
            std::string("ABCD", 4),             // ASCII data
            std::string("\x00\x00\x00\x00", 4), // All null bytes
    };

    for (auto& value : binary_values1) {
        Slice slice(value);
        writer->add_values((const uint8_t*)&slice, 1);
    }
    ASSERT_OK(writer->flush());

    // Add more binary data with different patterns
    std::vector<std::string> binary_values2 = {
            std::string("\x01\x02\x03\x04", 4), std::string("\xFE\xFD\xFC\xFB", 4), std::string("EFGH", 4),
            std::string("\xFF\xFF\xFF\xFF", 4), // All high bytes
    };

    for (auto& value : binary_values2) {
        Slice slice(value);
        writer->add_values((const uint8_t*)&slice, 1);
    }
    writer->add_nulls(1);
    ASSERT_OK(writer->flush());

    // Add null values
    writer->add_nulls(3);
    ASSERT_OK(writer->flush());

    // Write out zone map index
    ColumnIndexMetaPB index_meta;
    write_file(*writer, index_meta, filename);

    // Read and verify
    ZoneMapIndexReader column_zone_map;
    load_zone_map(column_zone_map, index_meta, filename);

    ASSERT_EQ(3, column_zone_map.num_pages());
    const std::vector<ZoneMapPB>& zone_maps = column_zone_map.page_zone_maps();
    ASSERT_EQ(3, zone_maps.size());

    // Check first page - should have min/max from binary_values1
    // For binary data, comparison is byte-by-byte, so "\x00\x00\x00\x00" is min and "\xFF\xFE\xFD\xFC" is max
    check_result(zone_maps[0], true, true, std::string("\x00\x00\x00\x00", 4), std::string("\xFF\xFE\xFD\xFC", 4),
                 false, true);

    // Check second page - should have min/max from binary_values2 plus null
    // "\x01\x02\x03\x04" is min and "\xFF\xFF\xFF\xFF" is max
    check_result(zone_maps[1], true, true, std::string("\x01\x02\x03\x04", 4), std::string("\xFF\xFF\xFF\xFF", 4), true,
                 true);

    // Check third page - should be all nulls
    check_result(zone_maps[2], false, false, "", "", true, false);

    // Check segment zonemap - should cover all data
    // The segment zonemap should have the overall min/max across all pages
    const auto& segment_zonemap = index_meta.zone_map_index().segment_zone_map();
    check_result(segment_zonemap, true, true, std::string("\x00\x00\x00\x00", 4), std::string("\xFF\xFF\xFF\xFF", 4),
                 true, true);
}

TEST_F(ColumnZoneMapTest, StringPrefixZonemapVariants) {
    // Enable string prefix zonemap for this test context
    bool old_switch = config::enable_string_prefix_zonemap;
    int old_len = config::string_prefix_zonemap_prefix_len;
    config::enable_string_prefix_zonemap = true;
    config::string_prefix_zonemap_prefix_len = 16;

    // Build a segment with various string lengths and patterns
    std::string filename = kTestDir + "/StringPrefixZonemapVariants";

    TabletColumn varchar_column = create_varchar_key(0);
    TypeInfoPtr type_info = get_type_info(varchar_column);

    auto writer = ZoneMapIndexWriter::create(type_info.get());

    // Short strings
    std::vector<Slice> shorts = {{"a", 1}, {"b", 1}, {"c", 1}};
    writer->add_values(shorts.data(), shorts.size());
    writer->flush();

    // Common prefix strings
    std::vector<std::string> cp = {"prefix_0001", "prefix_0002", "prefix_9999"};
    std::vector<Slice> cp_slices;
    for (auto& s : cp) cp_slices.push_back({s.data(), s.size()});
    writer->add_values(cp_slices.data(), cp_slices.size());
    writer->flush();

    // Random long strings (> 64 to ensure truncation even if config changes)
    std::string long1(80, 'X');
    std::string long2(120, 'Y');
    std::vector<Slice> longs = {{long1.data(), long1.size()}, {long2.data(), long2.size()}};
    writer->add_values(longs.data(), longs.size());
    writer->flush();

    // Write index out
    ColumnIndexMetaPB index_meta;
    write_file(*writer, index_meta, filename);

    // Read back
    ZoneMapIndexReader reader;
    load_zone_map(reader, index_meta, filename);

    ASSERT_EQ(3, reader.num_pages());
    const auto& zone_maps = reader.page_zone_maps();
    size_t pfx = (size_t)config::string_prefix_zonemap_prefix_len;

    // Page 0: shorts
    check_result_prefix(zone_maps[0], true, true, "a", "c", false, true, pfx);
    // Page 1: common prefix
    check_result_prefix(zone_maps[1], true, true, cp.front(), cp.back(), false, true, pfx);
    // Page 2: long strings
    check_result_prefix(zone_maps[2], true, true, long1, long2, false, true, pfx);

    // Restore config
    config::enable_string_prefix_zonemap = old_switch;
    config::string_prefix_zonemap_prefix_len = old_len;
}

class ZoneMapIndexQualityJudgerTest : public testing::Test {
protected:
    void SetUp() override {}

    // Helper function to create ZoneMapPB for testing
    ZoneMapPB create_zone_map_pb(const std::string& min_val, const std::string& max_val, bool has_null = false,
                                 bool has_not_null = true) {
        ZoneMapPB zone_map;
        zone_map.set_min(min_val);
        zone_map.set_max(max_val);
        zone_map.set_has_null(has_null);
        zone_map.set_has_not_null(has_not_null);
        return zone_map;
    }

    // Helper function to create TypeInfo for string types
    TypeInfoPtr create_string_type_info() {
        TabletColumn varchar_column = create_varchar_key(0);
        return get_type_info(varchar_column);
    }
};

TEST_F(ZoneMapIndexQualityJudgerTest, InsufficientSamplePages) {
    auto type_info = create_string_type_info();
    auto judger = ZoneMapIndexQualityJudger::create(type_info.get(), 0.5, 5); // Require 5 pages

    // Feed only 3 pages (less than required 5)
    judger->feed(create_zone_map_pb("a", "c"));
    judger->feed(create_zone_map_pb("d", "f"));
    judger->feed(create_zone_map_pb("g", "i"));

    // Should return Unknown when not enough samples
    ASSERT_EQ(CreateIndexDecision::Unknown, judger->make_decision());
}

TEST_F(ZoneMapIndexQualityJudgerTest, GoodIndexLowOverlap) {
    auto type_info = create_string_type_info();
    auto judger = ZoneMapIndexQualityJudger::create(type_info.get(), 0.3, 3); // 30% overlap threshold

    // Create well-separated zones with minimal overlap
    judger->feed(create_zone_map_pb("a", "c")); // a-c
    judger->feed(create_zone_map_pb("d", "f")); // d-f
    judger->feed(create_zone_map_pb("g", "i")); // g-i

    // These zones have no overlap, so overlap ratio = 0
    // Since 0 <= 0.3, this should be a good index
    ASSERT_EQ(CreateIndexDecision::Good, judger->make_decision());
}

TEST_F(ZoneMapIndexQualityJudgerTest, BadIndexHighOverlap) {
    auto type_info = create_string_type_info();
    auto judger = ZoneMapIndexQualityJudger::create(type_info.get(), 0.2, 3); // 20% overlap threshold

    // Create highly overlapping zones
    judger->feed(create_zone_map_pb("a", "z")); // a-z (covers everything)
    judger->feed(create_zone_map_pb("b", "y")); // b-y (mostly overlaps with a-z)
    judger->feed(create_zone_map_pb("c", "x")); // c-x (mostly overlaps with a-z)

    // These zones have significant overlap
    // Zone 1 overlaps with zones 2 and 3
    // Zone 2 overlaps with zones 1 and 3
    // Zone 3 overlaps with zones 1 and 2
    // Total overlaps: 6 (excluding self-comparisons)
    // Overlap ratio: 6 / (3 * 3) = 6/9 = 0.67
    // Since 0.67 > 0.2, this should be a bad index
    ASSERT_EQ(CreateIndexDecision::Bad, judger->make_decision());
}

TEST_F(ZoneMapIndexQualityJudgerTest, HighOverlapThreshold) {
    auto type_info = create_string_type_info();
    auto judger = ZoneMapIndexQualityJudger::create(type_info.get(), 0.5, 3); // 50% overlap threshold

    // Create zones with moderate overlap
    judger->feed(create_zone_map_pb("a", "e")); // a-e
    judger->feed(create_zone_map_pb("c", "g")); // c-g (overlaps with a-e)
    judger->feed(create_zone_map_pb("f", "j")); // f-j (overlaps with c-g)

    // Zone 1 overlaps with zone 2 (a-e overlaps with c-g from c to e)
    // Zone 2 overlaps with zone 3 (c-g overlaps with f-j from f to g)
    // Zone 1 does not overlap with zone 3 (a-e ends at e, f-j starts at f)
    // Total overlaps: 2 (unique pairs)
    // Overlap ratio: 2 / (3 * 2 / 2) = 2/3 = 0.67
    // Since 0.67 > 0.5, this should be a bad index
    ASSERT_EQ(CreateIndexDecision::Bad, judger->make_decision());
}

TEST_F(ZoneMapIndexQualityJudgerTest, EdgeCaseExactThreshold) {
    auto type_info = create_string_type_info();
    auto judger = ZoneMapIndexQualityJudger::create(type_info.get(), 0.33, 3); // 33.33% overlap threshold

    // Create zones with exactly the threshold overlap
    judger->feed(create_zone_map_pb("a", "d")); // a-d
    judger->feed(create_zone_map_pb("c", "f")); // c-f (overlaps with a-d)
    judger->feed(create_zone_map_pb("e", "h")); // e-h (overlaps with c-f)

    // Zone 1 overlaps with zone 2 (a-d overlaps with c-f from c to d)
    // Zone 2 overlaps with zone 3 (c-f overlaps with e-h from e to f)
    // Zone 1 does not overlap with zone 3 (a-d ends at d, e-h starts at e)
    // Total overlaps: 2 (unique pairs)
    // Overlap ratio: 2 / (3 * 2 / 2) = 2/3 = 0.67
    // Since 0.67 > 0.33, this should be a bad index
    ASSERT_EQ(CreateIndexDecision::Bad, judger->make_decision());
}

TEST_F(ZoneMapIndexQualityJudgerTest, NullValueOverlapBehavior) {
    auto type_info = create_string_type_info();
    auto judger = ZoneMapIndexQualityJudger::create(type_info.get(), 0.5, 4);

    // Test case 1: Zones with no nulls - should not overlap
    judger->feed(create_zone_map_pb("a", "c", false, true)); // a-c, no nulls
    judger->feed(create_zone_map_pb("d", "f", false, true)); // d-f, no nulls
    judger->feed(create_zone_map_pb("g", "i", false, true)); // g-i, no nulls
    judger->feed(create_zone_map_pb("j", "l", false, true)); // j-l, no nulls

    // These zones have no value overlap and no nulls
    // Total overlaps: 0
    // Overlap ratio: 0 / (4 * 3 / 2) = 0 / 6 = 0
    // Since 0 <= 0.5, this should be a good index
    ASSERT_EQ(CreateIndexDecision::Good, judger->make_decision());

    // Test case 2: Mix of zones with and without nulls
    auto judger2 = ZoneMapIndexQualityJudger::create(type_info.get(), 0.5, 3);
    judger2->feed(create_zone_map_pb("a", "c", false, true)); // a-c, no nulls
    judger2->feed(create_zone_map_pb("d", "f", true, true));  // d-f, has nulls
    judger2->feed(create_zone_map_pb("g", "i", false, true)); // g-i, no nulls

    // Zone 1 overlaps with zone 2 (zone 2 has nulls)
    // Zone 2 overlaps with zones 1 and 3 (zone 2 has nulls)
    // Zone 3 overlaps with zone 2 (zone 2 has nulls)
    // Total overlaps: 3 (each unique pair counted once)
    // Overlap ratio: 3 / (3 * 2 / 2) = 3/3 = 1.0
    // Since 1.0 > 0.5, this should be a bad index
    ASSERT_EQ(CreateIndexDecision::Bad, judger2->make_decision());

    // Test case 3: All zones have nulls - should all overlap
    auto judger3 = ZoneMapIndexQualityJudger::create(type_info.get(), 0.5, 3);
    judger3->feed(create_zone_map_pb("a", "c", true, true)); // a-c, has nulls
    judger3->feed(create_zone_map_pb("d", "f", true, true)); // d-f, has nulls
    judger3->feed(create_zone_map_pb("g", "i", true, true)); // g-i, has nulls

    // All zones have nulls, so they all overlap with each other
    // Total overlaps: 3 (each unique pair counted once)
    // Overlap ratio: 3 / (3 * 2 / 2) = 3/3 = 1.0
    // Since 1.0 > 0.5, this should be a bad index
    ASSERT_EQ(CreateIndexDecision::Bad, judger3->make_decision());
}

TEST_F(ZoneMapIndexQualityJudgerTest, NullValueEdgeCases) {
    auto type_info = create_string_type_info();
    auto judger = ZoneMapIndexQualityJudger::create(type_info.get(), 0.3, 3);

    // Test case: One zone with all nulls, others with no nulls
    judger->feed(create_zone_map_pb("a", "c", false, true)); // a-c, no nulls
    judger->feed(create_zone_map_pb("d", "f", false, true)); // d-f, no nulls
    judger->feed(create_zone_map_pb("", "", true, false));   // all nulls

    // Zone 3 (all nulls) overlaps with zones 1 and 2
    // Zones 1 and 2 don't overlap with each other (no value overlap, no nulls)
    // Total overlaps: 2 (each unique pair counted once)
    // Overlap ratio: 2 / (3 * 2 / 2) = 2/3 = 0.67
    // Since 0.67 > 0.3, this should be a bad index
    ASSERT_EQ(CreateIndexDecision::Bad, judger->make_decision());
}

TEST_F(ZoneMapIndexQualityJudgerTest, LargeSampleSize) {
    auto type_info = create_string_type_info();
    auto judger = ZoneMapIndexQualityJudger::create(type_info.get(), 0.1, 10); // 10% overlap threshold, 10 pages

    // Create 10 zones with minimal overlap
    for (char c = 'a'; c <= 'j'; ++c) {
        std::string min_val(1, c);
        std::string max_val(1, c + 2);
        judger->feed(create_zone_map_pb(min_val, max_val));
    }

    // These zones have minimal overlap
    // Each zone overlaps with at most 2 others (adjacent ranges)
    // Total overlaps: approximately 18 (each unique pair counted once)
    // Overlap ratio: 18 / (10 * 9 / 2) = 18/45 = 0.4
    // Since 0.4 > 0.1, this should be a bad index
    ASSERT_EQ(CreateIndexDecision::Bad, judger->make_decision());
}

TEST_F(ZoneMapIndexQualityJudgerTest, ZeroOverlapThreshold) {
    auto type_info = create_string_type_info();
    auto judger = ZoneMapIndexQualityJudger::create(type_info.get(), 0.0, 3); // 0% overlap threshold

    // Create zones with any overlap
    judger->feed(create_zone_map_pb("a", "c"));
    judger->feed(create_zone_map_pb("b", "d")); // Overlaps with a-c
    judger->feed(create_zone_map_pb("e", "g"));

    // Zone 1 overlaps with zone 2
    // Total overlaps: 1 (each unique pair counted once)
    // Overlap ratio: 1 / (3 * 2 / 2) = 1/3 = 0.33
    // Since 0.33 > 0.0, this should be a bad index
    ASSERT_EQ(CreateIndexDecision::Bad, judger->make_decision());
}

TEST_F(ZoneMapIndexQualityJudgerTest, OneHundredPercentOverlapThreshold) {
    auto type_info = create_string_type_info();
    auto judger = ZoneMapIndexQualityJudger::create(type_info.get(), 1.0, 3); // 100% overlap threshold

    // Create zones with any overlap
    judger->feed(create_zone_map_pb("a", "c"));
    judger->feed(create_zone_map_pb("b", "d")); // Overlaps with a-c
    judger->feed(create_zone_map_pb("e", "g"));

    // Zone 1 overlaps with zone 2
    // Total overlaps: 1 (each unique pair counted once)
    // Overlap ratio: 1 / (3 * 2 / 2) = 1/3 = 0.33
    // Since 0.33 <= 1.0, this should be a good index
    ASSERT_EQ(CreateIndexDecision::Good, judger->make_decision());
}

TEST_F(ZoneMapIndexQualityJudgerTest, CompleteOverlap) {
    auto type_info = create_string_type_info();
    auto judger = ZoneMapIndexQualityJudger::create(type_info.get(), 0.5, 3);

    // Create zones with complete overlap
    judger->feed(create_zone_map_pb("a", "z")); // a-z (covers everything)
    judger->feed(create_zone_map_pb("a", "z")); // a-z (identical to first)
    judger->feed(create_zone_map_pb("a", "z")); // a-z (identical to first)

    // All zones are identical, so every zone overlaps with every other zone
    // Total overlaps: 3 (each unique pair counted once)
    // Overlap ratio: 3 / (3 * 2 / 2) = 3/3 = 1.0
    // Since 1.0 > 0.5, this should be a bad index
    ASSERT_EQ(CreateIndexDecision::Bad, judger->make_decision());
}

TEST_F(ZoneMapIndexQualityJudgerTest, DifferentDataTypes) {
    // Test with different data types to ensure the judger works correctly

    // Test with INT type
    TabletColumn int_column = create_int_key(0);
    TypeInfoPtr int_type_info = get_type_info(int_column);
    auto int_judger = ZoneMapIndexQualityJudger::create(int_type_info.get(), 0.3, 3);

    // Create int zones with no overlap
    ZoneMapPB int_zone1;
    int_zone1.set_min("1");
    int_zone1.set_max("10");
    int_zone1.set_has_null(false);
    int_zone1.set_has_not_null(true);

    ZoneMapPB int_zone2;
    int_zone2.set_min("11");
    int_zone2.set_max("20");
    int_zone2.set_has_null(false);
    int_zone2.set_has_not_null(true);

    ZoneMapPB int_zone3;
    int_zone3.set_min("21");
    int_zone3.set_max("30");
    int_zone3.set_has_null(false);
    int_zone3.set_has_not_null(true);

    int_judger->feed(int_zone1);
    int_judger->feed(int_zone2);
    int_judger->feed(int_zone3);

    // These int zones have no overlap, so overlap ratio = 0
    // Since 0 <= 0.3, this should be a good index
    ASSERT_EQ(CreateIndexDecision::Good, int_judger->make_decision());
}

TEST_F(ZoneMapIndexQualityJudgerTest, BoundaryConditions) {
    auto type_info = create_string_type_info();
    auto judger = ZoneMapIndexQualityJudger::create(type_info.get(), 0.5, 2); // 2 pages minimum

    // Test with exactly the minimum required pages
    judger->feed(create_zone_map_pb("a", "c"));
    judger->feed(create_zone_map_pb("d", "f"));

    // Should be able to make a decision with exactly 2 pages
    ASSERT_NE(CreateIndexDecision::Unknown, judger->make_decision());

    // These zones have no overlap, so overlap ratio = 0
    // Since 0 <= 0.5, this should be a good index
    ASSERT_EQ(CreateIndexDecision::Good, judger->make_decision());
}

TEST_F(ZoneMapIndexQualityJudgerTest, OverlapCalculationAccuracy) {
    auto type_info = create_string_type_info();
    auto judger = ZoneMapIndexQualityJudger::create(type_info.get(), 0.25, 4);

    // Create zones with known overlap pattern
    judger->feed(create_zone_map_pb("a", "c")); // a-c
    judger->feed(create_zone_map_pb("b", "d")); // b-d (overlaps with a-c)
    judger->feed(create_zone_map_pb("e", "g")); // e-g
    judger->feed(create_zone_map_pb("f", "h")); // f-h (overlaps with e-g)

    // Zone 1 overlaps with zone 2
    // Zone 3 overlaps with zone 4
    // Total overlaps: 2 (each unique pair counted once)
    // Overlap ratio: 2 / (4 * 3 / 2) = 2/6 = 0.33
    // Since 0.33 > 0.25, this should be a bad index
    ASSERT_EQ(CreateIndexDecision::Bad, judger->make_decision());
}

// Test class for ZoneMapIndexBuilder integration with ZoneMapIndexQualityJudger
class ZoneMapIndexBuilderIntegrationTest : public testing::Test {
protected:
    const std::string kTestDir = "/zone_map_index_builder_test";

    void SetUp() override {
        _mem_tracker = std::make_unique<MemTracker>();
        _fs = std::make_shared<MemoryFileSystem>();
        ASSERT_TRUE(_fs->create_dir(kTestDir).ok());
    }

    void TearDown() override {}

    std::unique_ptr<MemTracker> _mem_tracker;
    std::shared_ptr<MemoryFileSystem> _fs;
};

TEST_F(ZoneMapIndexBuilderIntegrationTest, ZoneMapIndexCreation) {
    // Create a string column writer with zone map enabled
    TabletColumn varchar_column = create_varchar_key(0);
    ColumnWriterOptions opts;
    ColumnMetaPB meta;
    meta.set_column_id(0);
    meta.set_unique_id(0);
    meta.set_type(varchar_column.type());
    meta.set_length(varchar_column.length());
    meta.set_encoding(DEFAULT_ENCODING);
    meta.set_compression(NO_COMPRESSION);
    meta.set_is_nullable(false);
    opts.meta = &meta;
    opts.need_zone_map = true;
    TypeInfoPtr type_info = get_type_info(varchar_column);

    // Create in-memory file system for testing
    auto fs = std::make_shared<MemoryFileSystem>();
    ASSERT_TRUE(fs->create_dir("/tmp").ok());
    ASSIGN_OR_ABORT(auto wfile, fs->new_writable_file("/tmp/zonemap_test"));

    auto writer = std::make_unique<ScalarColumnWriter>(opts, type_info, wfile.get());
    ASSERT_TRUE(writer->init().ok());

    // Add 3 pages of data
    // Page 1: a-c
    BinaryColumn col1;
    col1.append(Slice("a"));
    col1.append(Slice("b"));
    col1.append(Slice("c"));
    ASSERT_TRUE(writer->append(col1).ok());
    ASSERT_TRUE(writer->finish_current_page().ok());

    // Page 2: d-f
    BinaryColumn col2;
    col2.append(Slice("d"));
    col2.append(Slice("e"));
    col2.append(Slice("f"));
    ASSERT_TRUE(writer->append(col2).ok());
    ASSERT_TRUE(writer->finish_current_page().ok());

    // Page 3: g-i
    BinaryColumn col3;
    col3.append(Slice("g"));
    col3.append(Slice("h"));
    col3.append(Slice("i"));
    ASSERT_TRUE(writer->append(col3).ok());
    ASSERT_TRUE(writer->finish_current_page().ok());

    // Finish writing
    ASSERT_TRUE(writer->finish().ok());

    // Write the zone map index - zone map is now always created when need_zone_map is true
    ASSERT_TRUE(writer->write_zone_map().ok());

    // Close the file
    ASSERT_OK(wfile->close());

    // Verify that the file was created and has content
    ASSERT_TRUE(fs->path_exists("/tmp/zonemap_test").ok());
    // Check that the file size is greater than 0
    ASSIGN_OR_ABORT(auto file_size, fs->get_file_size("/tmp/zonemap_test"));
    ASSERT_GT(file_size, 0);
}

} // namespace starrocks

// ---------------------------------------------------------------------------------------------------------------
// NaN in FLOAT/DOUBLE zone maps.
//
// ZoneMapIndexWriterImpl::add_values() takes the page min/max from std::minmax_element() and then keeps them with
// `<` / `>`. Every comparison with NaN is false, so a NaN in the batch can (depending on its position) end up as the
// recorded min or max, or hide the real max/min of the batch, e.g. libstdc++ gives [0, 1] for {5, NaN, 1, 0}. A NaN
// recorded as min/max then sticks: no later value compares below/above it, neither in the page nor in the segment.
// On the read side ColumnPredicate::zone_map_filter() compares with TypeInfo::cmp(), which returns 0 against NaN, so
// `x > c` drops a page whose max is NaN and `x < c` drops a page whose min is NaN.
//
// These tests drive the writer -> serialized ZoneMapPB -> datum_from_string -> zone_map_filter path the way
// ColumnReader::_zone_map_filter() / segment_zone_map_filter() do, and check the only property a zone map must keep:
// a page (or segment) that holds a row matching the predicate is never filtered out. Rows are matched with the
// default comparison semantics, where NaN satisfies no `<`, `>`, `=` predicate.
// ---------------------------------------------------------------------------------------------------------------

#include <algorithm>
#include <cmath>
#include <limits>
#include <sstream>

#include "column/datum_convert.h"
#include "storage/column_predicate.h"
#include "storage/type_traits.h"
#include "storage/types.h"
#include "storage/zone_map_detail.h"
#include "types/logical_type.h"

namespace starrocks {

namespace {

// One zone-map predicate on column 0. BETWEEN is the conjunction FE pushes down: GE lo AND LE hi. IN and NOT IN take
// the two values lo and hi. NaN != v and NaN NOT IN (...) hold (as in SQL on StarRocks), the other comparisons do not.
struct NaNZoneMapPredSpec {
    enum Kind { GT, LT, EQ, GE, LE, BETWEEN, NE, IN, NOT_IN };
    std::string name;
    Kind kind;
    std::string lo;
    std::string hi;

    bool row_matches(double v) const {
        const double a = std::stod(lo);
        switch (kind) {
        case GT:
            return v > a;
        case LT:
            return v < a;
        case EQ:
            return v == a;
        case GE:
            return v >= a;
        case LE:
            return v <= a;
        case BETWEEN:
            return v >= a && v <= std::stod(hi);
        case NE:
            return v != a;
        case IN:
            return v == a || v == std::stod(hi);
        case NOT_IN:
            return !(v == a || v == std::stod(hi));
        }
        return false;
    }

    // Returns false when the zone map says no row can match, i.e. the page/segment would be skipped.
    bool zone_map_keeps(const TypeInfoPtr& type_info, const ZoneMapDetail& detail) const {
        std::vector<std::unique_ptr<ColumnPredicate>> preds;
        switch (kind) {
        case GT:
            preds.emplace_back(new_column_gt_predicate(type_info, 0, Slice(lo)));
            break;
        case LT:
            preds.emplace_back(new_column_lt_predicate(type_info, 0, Slice(lo)));
            break;
        case EQ:
            preds.emplace_back(new_column_eq_predicate(type_info, 0, Slice(lo)));
            break;
        case GE:
            preds.emplace_back(new_column_ge_predicate(type_info, 0, Slice(lo)));
            break;
        case LE:
            preds.emplace_back(new_column_le_predicate(type_info, 0, Slice(lo)));
            break;
        case BETWEEN:
            preds.emplace_back(new_column_ge_predicate(type_info, 0, Slice(lo)));
            preds.emplace_back(new_column_le_predicate(type_info, 0, Slice(hi)));
            break;
        case NE:
            preds.emplace_back(new_column_ne_predicate(type_info, 0, Slice(lo)));
            break;
        case IN:
            preds.emplace_back(new_column_in_predicate(type_info, 0, std::vector<std::string>{lo, hi}));
            break;
        case NOT_IN:
            preds.emplace_back(new_column_not_in_predicate(type_info, 0, std::vector<std::string>{lo, hi}));
            break;
        }
        for (const auto& p : preds) {
            if (!p->zone_map_filter(detail)) {
                return false;
            }
        }
        return true;
    }
};

const std::vector<NaNZoneMapPredSpec>& nan_zone_map_predicates() {
    static const std::vector<NaNZoneMapPredSpec> kPreds = {
            {"x > 2", NaNZoneMapPredSpec::GT, "2", ""},
            {"x < 2", NaNZoneMapPredSpec::LT, "2", ""},
            {"x = 5", NaNZoneMapPredSpec::EQ, "5", ""},
            {"x = 1", NaNZoneMapPredSpec::EQ, "1", ""},
            {"x >= 4", NaNZoneMapPredSpec::GE, "4", ""},
            {"x <= 0.5", NaNZoneMapPredSpec::LE, "0.5", ""},
            {"x BETWEEN 4 AND 6", NaNZoneMapPredSpec::BETWEEN, "4", "6"},
            {"x BETWEEN 0.5 AND 1.5", NaNZoneMapPredSpec::BETWEEN, "0.5", "1.5"},
            {"x != 7", NaNZoneMapPredSpec::NE, "7", ""},
            {"x IN (5, 9)", NaNZoneMapPredSpec::IN, "5", "9"},
            {"x NOT IN (7, 9)", NaNZoneMapPredSpec::NOT_IN, "7", "9"},
    };
    return kPreds;
}

std::string nan_zone_map_to_string(const std::vector<double>& values) {
    std::stringstream ss;
    ss << "{";
    for (size_t i = 0; i < values.size(); ++i) {
        ss << (i == 0 ? "" : ", ") << values[i];
    }
    ss << "}";
    return ss.str();
}

} // namespace

class ColumnZoneMapNaNTest : public ColumnZoneMapTest {
protected:
    // A page is a list of add_values() batches; one batch per page is what ScalarColumnWriter does for a chunk that
    // fits in a page, several batches happen when a page is filled by several appends.
    template <LogicalType LT>
    using Page = std::vector<std::vector<typename CppTypeTraits<LT>::CppType>>;

    // Writes one segment's zone map, reads it back and returns (page zone maps, segment zone map).
    template <LogicalType LT>
    void write_and_load(const std::string& name, const std::vector<Page<LT>>& pages, std::vector<ZoneMapPB>* page_zms,
                        ZoneMapPB* segment_zm) {
        std::string filename = kTestDir + "/" + name;
        TypeInfoPtr type_info = get_type_info(LT);
        auto writer = ZoneMapIndexWriter::create(type_info.get());
        for (const auto& page : pages) {
            for (const auto& batch : page) {
                writer->add_values(batch.data(), batch.size());
            }
            ASSERT_OK(writer->flush());
        }
        ColumnIndexMetaPB index_meta;
        write_file(*writer, index_meta, filename);
        ZoneMapIndexReader reader;
        load_zone_map(reader, index_meta, filename);
        *page_zms = reader.page_zone_maps();
        *segment_zm = index_meta.zone_map_index().segment_zone_map();
        ASSERT_EQ(pages.size(), page_zms->size());
    }

    // Same parsing as ColumnReader::_parse_zone_map().
    static ZoneMapDetail parse(const TypeInfoPtr& type_info, const ZoneMapPB& zm) {
        ZoneMapDetail detail;
        detail.set_has_null(zm.has_null());
        if (zm.has_not_null()) {
            EXPECT_OK(datum_from_string(type_info.get(), &detail.min_value(), zm.min(), nullptr));
            EXPECT_OK(datum_from_string(type_info.get(), &detail.max_value(), zm.max(), nullptr));
        }
        return detail;
    }

    template <LogicalType LT>
    static std::vector<double> flatten(const std::vector<Page<LT>>& pages) {
        std::vector<double> out;
        for (const auto& page : pages) {
            for (const auto& batch : page) {
                for (auto v : batch) out.push_back(static_cast<double>(v));
            }
        }
        return out;
    }

    // For every predicate: if some row of `values` matches, the zone map must keep the page/segment.
    static void expect_no_false_skip(const TypeInfoPtr& type_info, const ZoneMapPB& zm,
                                     const std::vector<double>& values, const std::string& where) {
        ZoneMapDetail detail = parse(type_info, zm);
        for (const auto& pred : nan_zone_map_predicates()) {
            bool has_match = std::any_of(values.begin(), values.end(), [&](double v) { return pred.row_matches(v); });
            if (has_match && !pred.zone_map_keeps(type_info, detail)) {
                ADD_FAILURE() << where << " rows " << nan_zone_map_to_string(values) << " zone map [min=" << zm.min()
                              << ", max=" << zm.max() << "] skips it for `" << pred.name
                              << "` although a row matches";
            }
        }
    }

    // The recorded bounds must be real numbers that enclose every non-NaN value.
    static void expect_bounds_enclose(const TypeInfoPtr& type_info, const ZoneMapPB& zm,
                                      const std::vector<double>& values, const std::string& where) {
        bool any_number = std::any_of(values.begin(), values.end(), [](double v) { return !std::isnan(v); });
        if (!any_number) {
            return;
        }
        ASSERT_TRUE(zm.has_not_null()) << where;
        ZoneMapDetail detail = parse(type_info, zm);
        double mn = type_info->type() == TYPE_FLOAT ? detail.min_value().get_float() : detail.min_value().get_double();
        double mx = type_info->type() == TYPE_FLOAT ? detail.max_value().get_float() : detail.max_value().get_double();
        EXPECT_FALSE(std::isnan(mn)) << where << " rows " << nan_zone_map_to_string(values) << " min=" << zm.min();
        EXPECT_FALSE(std::isnan(mx)) << where << " rows " << nan_zone_map_to_string(values) << " max=" << zm.max();
        for (double v : values) {
            if (std::isnan(v)) continue;
            EXPECT_LE(mn, v) << where << " rows " << nan_zone_map_to_string(values) << " min=" << zm.min();
            EXPECT_GE(mx, v) << where << " rows " << nan_zone_map_to_string(values) << " max=" << zm.max();
        }
    }

    // One segment with one single-batch page per case: NaN at the start, middle, end, negative NaN, all NaN, and a
    // NaN-free control. Checked at page and segment level.
    template <LogicalType LT>
    void run_nan_positions() {
        using T = typename CppTypeTraits<LT>::CppType;
        const T N = std::numeric_limits<T>::quiet_NaN();
        const std::vector<std::pair<std::string, std::vector<T>>> cases = {
                {"middle", {5, N, 1, 0}},       {"start", {N, 1, 5}},         {"start2", {N, 5, 1, 0}},
                {"end", {1, 5, N}},             {"end2", {0, 1, 5, N}},       {"negative_nan", {5, -N, 1, 0}},
                {"all_nan", {N, N, N}},         {"no_nan", {5, 1, 0}},       {"single_number", {7, N}},
                {"repeated_number", {7, N, 7}},
        };
        TypeInfoPtr type_info = get_type_info(LT);
        for (const auto& [case_name, values] : cases) {
            std::vector<Page<LT>> pages = {{values}};
            std::vector<ZoneMapPB> page_zms;
            ZoneMapPB segment_zm;
            const std::string name = std::string("nan_positions_") + logical_type_to_string(LT) + "_" + case_name;
            ASSERT_NO_FATAL_FAILURE(write_and_load<LT>(name, pages, &page_zms, &segment_zm));
            std::vector<double> rows = flatten<LT>(pages);
            expect_no_false_skip(type_info, page_zms[0], rows, name + " page");
            expect_no_false_skip(type_info, segment_zm, rows, name + " segment");
            expect_bounds_enclose(type_info, page_zms[0], rows, name + " page");
            expect_bounds_enclose(type_info, segment_zm, rows, name + " segment");
        }
    }

    // A NaN-only first page must not decide the segment bounds; NaN in an earlier add_values() batch must not decide
    // the page bounds.
    template <LogicalType LT>
    void run_nan_across_batches_and_pages() {
        using T = typename CppTypeTraits<LT>::CppType;
        const T N = std::numeric_limits<T>::quiet_NaN();
        TypeInfoPtr type_info = get_type_info(LT);
        const std::string prefix = std::string("nan_spread_") + logical_type_to_string(LT);

        // Segment: page 0 only NaN, then two normal pages.
        {
            std::vector<Page<LT>> pages = {{{N, N}}, {{1, 5}}, {{7, 8}}};
            std::vector<ZoneMapPB> page_zms;
            ZoneMapPB segment_zm;
            ASSERT_NO_FATAL_FAILURE(write_and_load<LT>(prefix + "_first_page_nan", pages, &page_zms, &segment_zm));
            std::vector<double> rows = flatten<LT>(pages);
            expect_no_false_skip(type_info, segment_zm, rows, prefix + "_first_page_nan segment");
            expect_bounds_enclose(type_info, segment_zm, rows, prefix + "_first_page_nan segment");
            for (size_t i = 1; i < pages.size(); ++i) {
                std::vector<double> page_rows = flatten<LT>({pages[i]});
                expect_no_false_skip(type_info, page_zms[i], page_rows,
                                     prefix + "_first_page_nan page " + std::to_string(i));
            }
        }
        // Segment: the NaN ends page 0, a later page holds the segment max.
        {
            std::vector<Page<LT>> pages = {{{1, 5, N}}, {{7, 8}}};
            std::vector<ZoneMapPB> page_zms;
            ZoneMapPB segment_zm;
            ASSERT_NO_FATAL_FAILURE(write_and_load<LT>(prefix + "_nan_ends_page0", pages, &page_zms, &segment_zm));
            std::vector<double> rows = flatten<LT>(pages);
            expect_no_false_skip(type_info, segment_zm, rows, prefix + "_nan_ends_page0 segment");
            expect_bounds_enclose(type_info, segment_zm, rows, prefix + "_nan_ends_page0 segment");
        }
        // One page filled by several add_values() calls.
        {
            std::vector<Page<LT>> pages = {{{N}, {1, 5}}, {{1}, {N}, {5}}};
            std::vector<ZoneMapPB> page_zms;
            ZoneMapPB segment_zm;
            ASSERT_NO_FATAL_FAILURE(write_and_load<LT>(prefix + "_batches", pages, &page_zms, &segment_zm));
            for (size_t i = 0; i < pages.size(); ++i) {
                std::vector<double> page_rows = flatten<LT>({pages[i]});
                expect_no_false_skip(type_info, page_zms[i], page_rows, prefix + "_batches page " + std::to_string(i));
                expect_bounds_enclose(type_info, page_zms[i], page_rows,
                                      prefix + "_batches page " + std::to_string(i));
            }
            std::vector<double> rows = flatten<LT>(pages);
            expect_no_false_skip(type_info, segment_zm, rows, prefix + "_batches segment");
            expect_bounds_enclose(type_info, segment_zm, rows, prefix + "_batches segment");
        }
    }
};

TEST_F(ColumnZoneMapNaNTest, DoubleNaNPositions) {
    run_nan_positions<TYPE_DOUBLE>();
}

TEST_F(ColumnZoneMapNaNTest, FloatNaNPositions) {
    run_nan_positions<TYPE_FLOAT>();
}

TEST_F(ColumnZoneMapNaNTest, DoubleNaNAcrossBatchesAndPages) {
    run_nan_across_batches_and_pages<TYPE_DOUBLE>();
}

TEST_F(ColumnZoneMapNaNTest, FloatNaNAcrossBatchesAndPages) {
    run_nan_across_batches_and_pages<TYPE_FLOAT>();
}

} // namespace starrocks

// ---------------------------------------------------------------------------------------------------------------
// Zone maps written before NaN was kept out of the bounds: a NaN bound must not be used to skip (ColumnReader side).
// The column file is written by the current writer; the zone maps the old writer could have stored ("nan" as a bound)
// are put in by hand: the segment zone map in the column meta before the reader is created, page zone maps as
// ZoneMapPB given to ColumnReader::_parse_zone_map (private; the test binary is built with -fno-access-control).
// ---------------------------------------------------------------------------------------------------------------

#include "column/fixed_length_column.h"
#include "column/nullable_column.h"
#include "storage/rowset/column_reader.h"
#include "storage/rowset/segment.h"
#include "storage/tablet_schema.h"

namespace starrocks {

class ColumnZoneMapLegacyNaNTest : public testing::Test {
protected:
    const std::string kDir = "/zone_map_legacy_nan_test";

    void SetUp() override {
        _fs = std::make_shared<MemoryFileSystem>();
        ASSERT_OK(_fs->create_dir(kDir));
        TabletSchemaPB schema_pb;
        auto* c = schema_pb.add_column();
        c->set_name("k");
        c->set_type("BIGINT");
        c->set_is_key(true);
        c->set_unique_id(0);
        _schema = TabletSchema::create(schema_pb);
    }

    // Writes a nullable column {1, 5} (one page) with a zone map, replaces the segment zone map bounds by
    // seg_min/seg_max and opens a ColumnReader on it.
    template <LogicalType LT>
    void open_reader(const std::string& seg_min, const std::string& seg_max) {
        using T = typename CppTypeTraits<LT>::CppType;
        const std::string fname = kDir + "/legacy_" + logical_type_to_string(LT) + "_" + seg_min + "_" + seg_max;
        _reader.reset();
        _segment = std::make_shared<Segment>(_fs, FileInfo{fname}, 1, _schema, nullptr);
        _meta.Clear();
        {
            ASSIGN_OR_ABORT(auto wfile, _fs->new_writable_file(fname));
            ColumnWriterOptions writer_opts;
            writer_opts.page_format = 2;
            writer_opts.meta = &_meta;
            writer_opts.meta->set_column_id(0);
            writer_opts.meta->set_unique_id(0);
            writer_opts.meta->set_type(LT);
            writer_opts.meta->set_length(0);
            writer_opts.meta->set_encoding(DEFAULT_ENCODING);
            writer_opts.meta->set_compression(starrocks::LZ4_FRAME);
            writer_opts.meta->set_is_nullable(true);
            writer_opts.need_zone_map = true;

            TabletColumn column(STORAGE_AGGREGATE_NONE, LT);
            ASSIGN_OR_ABORT(auto writer, ColumnWriter::create(writer_opts, &column, wfile.get()));
            ASSERT_OK(writer->init());
            auto data = FixedLengthColumn<T>::create();
            data->append(static_cast<T>(1));
            data->append(static_cast<T>(5));
            auto nulls = NullColumn::create();
            nulls->append(0);
            nulls->append(0);
            auto src = NullableColumn::create(data, nulls);
            ASSERT_OK(writer->append(*src));
            ASSERT_OK(writer->finish());
            ASSERT_OK(writer->write_data());
            ASSERT_OK(writer->write_ordinal_index());
            ASSERT_OK(writer->write_zone_map());
            ASSERT_OK(wfile->close());
        }
        bool replaced = false;
        for (int i = 0; i < _meta.indexes_size(); ++i) {
            auto* index = _meta.mutable_indexes(i);
            if (index->type() == ZONE_MAP_INDEX) {
                auto* szm = index->mutable_zone_map_index()->mutable_segment_zone_map();
                ASSERT_TRUE(szm->has_not_null());
                szm->set_min(seg_min);
                szm->set_max(seg_max);
                replaced = true;
            }
        }
        ASSERT_TRUE(replaced);
        ASSIGN_OR_ABORT(_reader, ColumnReader::create(&_meta, _segment.get(), nullptr));
    }

    template <LogicalType LT>
    void run_legacy_nan_bounds() {
        TypeInfoPtr type_info = get_type_info(LT);
        std::unique_ptr<ColumnPredicate> gt2(new_column_gt_predicate(type_info, 0, Slice("2")));
        std::unique_ptr<ColumnPredicate> lt2(new_column_lt_predicate(type_info, 0, Slice("2")));
        std::unique_ptr<ColumnPredicate> eq5(new_column_eq_predicate(type_info, 0, Slice("5")));
        std::unique_ptr<ColumnPredicate> gt7(new_column_gt_predicate(type_info, 0, Slice("7")));

        // Old writer on {1, 5, NaN}: [1, NaN]. The rows hold 5, so `x > 2` and `x = 5` must keep the segment.
        ASSERT_NO_FATAL_FAILURE(open_reader<LT>("1", "nan"));
        EXPECT_TRUE(_reader->segment_zone_map_filter({gt2.get()})) << "segment [1, nan] skipped for x > 2";
        EXPECT_TRUE(_reader->segment_zone_map_filter({eq5.get()})) << "segment [1, nan] skipped for x = 5";

        // Old writer on {NaN, 1, 5}: [NaN, 5]. The rows hold 1, so `x < 2` must keep the segment.
        ASSERT_NO_FATAL_FAILURE(open_reader<LT>("nan", "5"));
        EXPECT_TRUE(_reader->segment_zone_map_filter({lt2.get()})) << "segment [nan, 5] skipped for x < 2";

        // Old writer on a segment that starts with a page of nothing but NaN: [NaN, NaN] (or "-nan").
        ASSERT_NO_FATAL_FAILURE(open_reader<LT>("-nan", "nan"));
        EXPECT_TRUE(_reader->segment_zone_map_filter({gt2.get()})) << "segment [-nan, nan] skipped for x > 2";
        EXPECT_TRUE(_reader->segment_zone_map_filter({lt2.get()})) << "segment [-nan, nan] skipped for x < 2";

        // Number bounds still prune: the fallback is for NaN bounds only.
        ASSERT_NO_FATAL_FAILURE(open_reader<LT>("1", "5"));
        EXPECT_FALSE(_reader->segment_zone_map_filter({gt7.get()})) << "segment [1, 5] kept for x > 7";

        // Page zone maps go through the same parsing.
        auto page_keeps = [&](const std::string& min, const std::string& max, const ColumnPredicate* pred) {
            ZoneMapPB zm;
            zm.set_min(min);
            zm.set_max(max);
            zm.set_has_null(false);
            zm.set_has_not_null(true);
            ZoneMapDetail detail;
            EXPECT_OK(_reader->_parse_zone_map(type_info, zm, &detail));
            return pred->zone_map_filter(detail);
        };
        EXPECT_TRUE(page_keeps("1", "nan", gt2.get())) << "page [1, nan] skipped for x > 2";
        EXPECT_TRUE(page_keeps("nan", "5", lt2.get())) << "page [nan, 5] skipped for x < 2";
        EXPECT_TRUE(page_keeps("nan", "nan", eq5.get())) << "page [nan, nan] skipped for x = 5";
        EXPECT_FALSE(page_keeps("1", "5", gt7.get())) << "page [1, 5] kept for x > 7";
    }

    std::shared_ptr<MemoryFileSystem> _fs;
    TabletSchemaCSPtr _schema;
    std::shared_ptr<Segment> _segment;
    ColumnMetaPB _meta;
    std::unique_ptr<ColumnReader> _reader;
};

TEST_F(ColumnZoneMapLegacyNaNTest, DoubleNaNBoundsDoNotSkip) {
    run_legacy_nan_bounds<TYPE_DOUBLE>();
}

TEST_F(ColumnZoneMapLegacyNaNTest, FloatNaNBoundsDoNotSkip) {
    run_legacy_nan_bounds<TYPE_FLOAT>();
}

} // namespace starrocks