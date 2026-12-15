#!/usr/bin/env python3
"""Revert (off) or restore (on) the batch 19 fix (audit-b19.md, batch19-rf-nan.md) for the revert-must-fail check.

Usage: toggle-fixes-r.py on|off [R1 ...]   (no item: all of them). R1 is backend (cycle.sh revert-be).
R1 (backend) the upstream fix itself, StarRocks #86274 / branch-4.1 backport 2c59f045914 "Keep NaN out of the min/max
   runtime filter bounds" (be/src/exprs/runtime_filter.h, be/src/exprs/min_max_predicate.h): off puts back the code
   before it, hunk by hunk: MinMaxRuntimeFilter::insert with std::min(value, _min), the floating full range
   [lowest, max], is_full_range, the NaN-free RF_EVAL_MINMAX and scalar evaluate_min_max, no NaN guard in
   create_with_range and deserialize_minmax, and MinMaxPredicate's plain range check. Red:
   MinMaxFilterNaNTest/*.*, MinMaxFilterNaNSerdeTest.*, MinMaxPredicateTest.*nan* (upstream) and
   MinMaxFilterNaNTest/*.global_merge_keeps_keys_of_partials_with_nan,
   MinMaxFilterNaNTest/*.fill_from_nullable_column_ignores_nan_position (batch 19).
The off state compiles: it is the pre-fix code plus REVERTED comments; MinMaxPredicate::_in_range and the <cmath> and
<limits> includes stay (an unused private static member function and two includes). Every on string is checked not to
be a substring of its off string, so a repeated on or off is skipped.
"""
import os
import sys

WT = os.path.abspath(os.path.join(os.path.dirname(__file__), *[".."] * 6))
RF = os.path.join(WT, "be/src/exprs/runtime_filter.h")
MMP = os.path.join(WT, "be/src/exprs/min_max_predicate.h")

NEW_MACRO = (
    "    // A NaN probe row always passes: NaN is never a bound, but a multi-column join compares serialized keys and\n"
    "    // matches NaN to NaN, and sorting ranks NaN as 0.\n"
    "#define RF_EVAL_MINMAX(LEFT_OP, RIGHT_OP)                                                             \\\n"
    "    for (size_t i = 0; i < size; i++) {                                                               \\\n"
    "        if constexpr (std::is_floating_point_v<CppType>) {                                            \\\n"
    "            selection[i] = ((data[i] LEFT_OP _min) & (data[i] RIGHT_OP _max)) | (data[i] != data[i]); \\\n"
    "        } else if constexpr (std::is_arithmetic_v<CppType>) {                                         \\\n"
    "            selection[i] = ((data[i] LEFT_OP _min) & (data[i] RIGHT_OP _max));                        \\\n"
    "        } else {                                                                                      \\\n"
    "            selection[i] = ((data[i] LEFT_OP _min) && (data[i] RIGHT_OP _max));                       \\\n"
    "        }                                                                                             \\\n"
)
OLD_MACRO = (
    "    /* REVERTED R1 RF_EVAL_MINMAX */\n"
    "#define RF_EVAL_MINMAX(LEFT_OP, RIGHT_OP)                                       \\\n"
    "    for (size_t i = 0; i < size; i++) {                                         \\\n"
    "        if constexpr (std::is_arithmetic_v<CppType>) {                          \\\n"
    "            selection[i] = ((data[i] LEFT_OP _min) & (data[i] RIGHT_OP _max));  \\\n"
    "        } else {                                                                \\\n"
    "            selection[i] = ((data[i] LEFT_OP _min) && (data[i] RIGHT_OP _max)); \\\n"
    "        }                                                                       \\\n"
)

EDITS = {
    "R1": [
        (MMP, "            if (!_in_range(value, _min_value, _max_value)) {\n",
         "            if (!(value >= _min_value && value <= _max_value)) { // REVERTED R1\n"),
        (MMP, "                local_res[i] = _in_range(local_values[i], min_value, max_value);\n",
         "                local_res[i] = (local_values[i] >= min_value) & (local_values[i] <= max_value); // REVERTED R1\n"),
        (RF, "        if constexpr (std::is_floating_point_v<CppType>) {\n"
             "            if (std::isnan(val)) {\n"
             "                p->_always_true = true;\n"
             "                return p;\n"
             "            }\n"
             "        }\n"
             "\n",
         "        // REVERTED R1 create_with_range NaN threshold\n"
         "\n"),
        (RF, "        } else if constexpr (std::is_integral_v<CppType>) {\n"
             "            return _min == std::numeric_limits<CppType>::lowest() && _max == std::numeric_limits<CppType>::max();\n"
             "        } else if constexpr (std::is_floating_point_v<CppType>) {\n"
             "            return _min == -std::numeric_limits<CppType>::infinity() &&\n"
             "                   _max == std::numeric_limits<CppType>::infinity();\n",
         "        } else if constexpr (std::is_integral_v<CppType> || std::is_floating_point_v<CppType>) { // REVERTED R1\n"
         "            return _min == std::numeric_limits<CppType>::lowest() && _max == std::numeric_limits<CppType>::max();\n"),
        (RF, "        if constexpr (std::is_floating_point_v<CppType>) {\n"
             "            // Bound first: std::min/max return the first argument when a comparison with NaN is false, so NaN is\n"
             "            // skipped rather than poisoning the bounds.\n"
             "            _min = std::min(_min, value);\n"
             "            _max = std::max(_max, value);\n"
             "        } else {\n"
             "            _min = std::min(value, _min);\n"
             "            _max = std::max(value, _max);\n"
             "        }\n",
         "        _min = std::min(value, _min); // REVERTED R1 insert\n"
         "        _max = std::max(value, _max);\n"),
        (RF, NEW_MACRO, OLD_MACRO),
        (RF, "            if constexpr (std::is_floating_point_v<CppType>) {\n"
             "                return (left && right) || std::isnan(value);\n"
             "            }\n",
         "            // REVERTED R1 scalar NaN probe\n"),
        (RF, "            if constexpr (std::is_floating_point_v<CppType>) {\n"
             "                // A peer that let NaN into its bounds lost the build keys before it, so they bound nothing.\n"
             "                if (std::isnan(_min) || std::isnan(_max)) {\n"
             "                    _min = -std::numeric_limits<CppType>::infinity();\n"
             "                    _max = std::numeric_limits<CppType>::infinity();\n"
             "                }\n"
             "            }\n",
         "            // REVERTED R1 deserialized NaN bounds\n"),
        (RF, "        } else if constexpr (std::is_floating_point_v<CppType>) {\n"
             "            _max = std::numeric_limits<CppType>::infinity();\n"
             "            _min = -std::numeric_limits<CppType>::infinity();\n",
         "        } else if constexpr (std::is_floating_point_v<CppType>) { // REVERTED R1 full range\n"
         "            _max = std::numeric_limits<CppType>::max();\n"
         "            _min = std::numeric_limits<CppType>::lowest();\n"),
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
print("R fixes", mode, " ".join(items))
