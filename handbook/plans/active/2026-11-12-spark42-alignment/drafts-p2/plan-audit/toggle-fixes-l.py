#!/usr/bin/env python3
"""Revert (off) or restore (on) the batch 13 functions (audit-b13.md, P0 functions) for the revert-must-fail check.

Usage: toggle-fixes-l.py on|off [L1 ...]   (no item: all of them). Every item turns off the backend function AND the
frontend translation together, so both cycle.sh revert (FE classes) and cycle.sh revert-be (BE gtests) turn red:
L1 to_json: spark_to_json returns NotSupported at once; the parse time rule of to_json returns null, so the call
   runs the StarRocks JSON to_json: SparkJsonFunctionsTest.* and SparkP0FunctionsTest.testToJson* turn red.
L2 format_number: spark_format_number returns NotSupported; the rule returns null (no StarRocks function of the name):
   SparkFormatNumberTest.* and SparkP0FunctionsTest.testFormatNumber* turn red.
L3 encode: spark_encode returns NotSupported; the rule returns null: SparkEncodeTest.* and
   SparkP0FunctionsTest.testEncode* turn red.
L4 map_from_entries: spark_map_from_entries returns NotSupported (after the all-NULL shortcut); the rule returns null:
   SparkMapFunctionsTest.* (except the all-NULL part of nullEntriesAndEmptyArrays) and SparkP0FunctionsTest.testMapFromEntries*
   turn red.
The off states compile: the early return is behind a runtime condition, so the code after it stays reachable. Every
on string is checked not to be a substring of its off string, so a repeated on or off is skipped.
"""
import os
import sys

WT = os.path.abspath(os.path.join(os.path.dirname(__file__), *[".."] * 6))
BE = os.path.join(WT, "be/src/exprs")
P0 = os.path.join(WT, "fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/function/SparkP0Functions.java")


def be_edit(item, path, mode_line):
    return (os.path.join(BE, path), mode_line,
            "    if (!columns.empty()) { // REVERTED %s\n"
            "        return Status::NotSupported(\"REVERTED %s\");\n"
            "    }\n" % (item, item) + mode_line.rstrip("\n") + " // %s\n" % item)


def fe_edit(item, line):
    return (P0, line,
            "        if (c.size() > 0) { // REVERTED %s\n"
            "            return null;\n"
            "        }\n" % item + line.rstrip("\n") + " // %s\n" % item)


EDITS = {
    "L1": [
        be_edit("L1", "spark_json_functions.cpp",
                "    ASSIGN_OR_RETURN(const DigitMode mode, spark_version_mode(columns[1], kFunctionName));\n"),
        fe_edit("L1", "        return sparkFn(FunctionSet.SPARK_TO_JSON, Lists.newArrayList(c.arg(0)), c.pos());\n"),
    ],
    "L2": [
        be_edit("L2", "spark_format_number.cpp",
                "    ASSIGN_OR_RETURN(const DigitMode mode, spark_version_mode(columns[2], kFunctionName));\n"),
        fe_edit("L2", "        return sparkFn(FunctionSet.SPARK_FORMAT_NUMBER, Lists.newArrayList(c.arg(0), c.arg(1)), "
                      "c.pos());\n"),
    ],
    "L3": [
        be_edit("L3", "spark_encode.cpp",
                "    ASSIGN_OR_RETURN(const DigitMode mode, spark_version_mode(columns[2], kFunctionName));\n"),
        fe_edit("L3", "        return fn(FunctionSet.SPARK_ENCODE, c.arg(0), c.arg(1), "
                      "versionMode(SparkSemantics.current()));\n"),
    ],
    "L4": [
        be_edit("L4", "spark_map_functions.cpp", "    const TypeDescriptor* key_type = nullptr;\n"),
        # batch 15 (audit-b15.md): the call has the version mode as its second argument since then
        fe_edit("L4", "        return fn(FunctionSet.SPARK_MAP_FROM_ENTRIES, c.arg(0), "
                      "versionMode(SparkSemantics.current()));\n"),
    ],
}
BACKEND = ("L1", "L2", "L3", "L4")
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
print("L fixes", mode, " ".join(items))
