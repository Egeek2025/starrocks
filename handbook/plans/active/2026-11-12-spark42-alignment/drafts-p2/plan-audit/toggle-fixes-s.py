#!/usr/bin/env python3
"""Revert (off) or restore (on) the batch 20 fix (audit-b20.md, batch20-zonemap-nan.md) for the revert-must-fail check.

Usage: toggle-fixes-s.py on|off [S1 ...]   (no item: all of them). All items are backend (cycle.sh revert-be).
S1 (backend, A2) be/src/storage/rowset/zone_map_index.cpp: FLOAT/DOUBLE zone map bounds over the values that are not
   NaN, [-inf, +inf] for a page or segment of nothing but NaN. off: add_values() goes back to std::minmax_element for
   every type, flush() merges every page with < / >, finish() stores the segment bounds as they are. Red:
   ColumnZoneMapNaNTest.*, SegmentMetaCollecterNaNTest.max_min_skip_nan_in_new_zone_map.
S2 (backend, C) a NaN bound read from an old zone map bounds nothing: be/src/storage/rowset/column_reader.cpp
   (_parse_zone_map widens it to [-inf, +inf] for page, segment and raw zone maps) and be/src/storage/meta_reader.cpp
   (min()/max() from a segment zone map whose FLOAT/DOUBLE bound is NaN or infinite are read from the data). off:
   the bounds are used as parsed. Red: ColumnZoneMapLegacyNaNTest.*,
   SegmentMetaCollecterNaNTest.nan_bound_of_old_zone_map_is_read_from_data,
   SegmentMetaCollecterNaNTest.segment_of_only_nan_answers_nan.
S3 (backend) be/src/storage/column_predicate_cmp.cpp (ColumnNePredicate) and be/src/storage/column_not_in_predicate.cpp
   (ColumnNotInPredicate): no zone map pruning for FLOAT/DOUBLE, because the bounds leave NaN out and NaN != v holds.
   off: [v, v] prunes `x != v` and `x NOT IN (v, ...)`. Red: ColumnZoneMapNaNTest.*NaNPositions (single_number).
The off state compiles: the helpers stay (unused member functions of a class template, unused static function
templates and two unused bool members). Every on string is checked not to be a substring of its off string, so a
repeated on or off is skipped.
"""
import os
import sys

WT = os.path.abspath(os.path.join(os.path.dirname(__file__), *[".."] * 6))
ZM = os.path.join(WT, "be/src/storage/rowset/zone_map_index.cpp")
CR = os.path.join(WT, "be/src/storage/rowset/column_reader.cpp")
MR = os.path.join(WT, "be/src/storage/meta_reader.cpp")
CMP = os.path.join(WT, "be/src/storage/column_predicate_cmp.cpp")
NIN = os.path.join(WT, "be/src/storage/column_not_in_predicate.cpp")

EDITS = {
    "S1": [
        (ZM, "    if constexpr (std::is_floating_point_v<CppType>) {\n"
             "        _add_floating_values(values, count);\n"
             "        return;\n"
             "    }\n",
         "    // REVERTED S1 add_values\n"),
        (ZM, "    if (_page_zone_map.has_not_null && !_flush_floating_page()) {\n",
         "    if (_page_zone_map.has_not_null) { // REVERTED S1 flush\n"),
        (ZM, "    if constexpr (std::is_floating_point_v<CppType>) {\n"
             "        // Nothing but NaN in the segment: no bound (see _add_floating_values).\n"
             "        if (_segment_zone_map.has_not_null && !_segment_has_number) {\n"
             "            _segment_zone_map.min_value.value = -std::numeric_limits<CppType>::infinity();\n"
             "            _segment_zone_map.max_value.value = std::numeric_limits<CppType>::infinity();\n"
             "        }\n"
             "    }\n",
         "    // REVERTED S1 finish\n"),
    ],
    "S2": [
        (CR, "        if (type_info->type() == TYPE_FLOAT) {\n"
             "            widen_nan_zone_map_bounds<float>(detail);\n"
             "        } else if (type_info->type() == TYPE_DOUBLE) {\n"
             "            widen_nan_zone_map_bounds<double>(detail);\n"
             "        }\n",
         "        // REVERTED S2 _parse_zone_map\n"),
        (MR, "            ASSIGN_OR_RETURN(min, exact_floating_bound<false>(col_reader, _read_file.get(), &_stats, type, min));\n",
         "            // REVERTED S2 min\n"),
        (MR, "            ASSIGN_OR_RETURN(max, exact_floating_bound<true>(col_reader, _read_file.get(), &_stats, type, max));\n",
         "            // REVERTED S2 max\n"),
    ],
    "S3": [
        (CMP, "        // FLOAT/DOUBLE zone map bounds leave NaN out (batch 20) and NaN != v holds, so [v, v] does not mean that\n"
              "        // every row is v.\n"
              "        if constexpr (field_type == TYPE_FLOAT || field_type == TYPE_DOUBLE) {\n"
              "            return true;\n"
              "        }\n",
         "        // REVERTED S3 ne\n"),
        (NIN, "        // FLOAT/DOUBLE zone map bounds leave NaN out (batch 20) and NaN NOT IN (v) holds, so [v, v] does not mean\n"
              "        // that every row is v.\n"
              "        if constexpr (field_type == TYPE_FLOAT || field_type == TYPE_DOUBLE) {\n"
              "            return true;\n"
              "        }\n",
         "        // REVERTED S3 not in\n"),
    ],
}
mode = sys.argv[1] if len(sys.argv) > 1 else ""
assert mode in ("on", "off"), __doc__
items = sys.argv[2:] or list(EDITS)
for item in items:
    assert item in EDITS, (item, sorted(EDITS))
    for path, on, off in EDITS[item]:
        assert on not in off, (item, "on is a substring of off")
        s = open(path).read()
        src, dst = (off, on) if mode == "on" else (on, off)
        if dst in s:
            continue
        assert s.count(src) == 1, (item, path, src, s.count(src))
        open(path, "w").write(s.replace(src, dst))
print("S fixes", mode, " ".join(items))
