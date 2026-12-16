#!/usr/bin/env python3
"""Revert (off) or restore (on) the batch 22 fixes (audit-b22.md, batch22-array-sets.md) for the revert-must-fail check.

Usage: toggle-fixes-v.py on|off [V1 ...]   (no item: all of them).
Backend items (cycle.sh revert-be):
V1 be/src/exprs/array_functions.tpp (SparkFloatArraySet::key): every NaN one key, -0.0 the key of 0.0 for the 4.2
   sets and the searches. off: the raw bits. Red: ArrayFunctionsTest.spark_array_distinct_floating_by_version,
   spark_array_intersect_except_floating_by_version, spark_arrays_overlap_floating_by_version,
   spark_array_contains_position_remove_floating.
V2 same file (SparkFloatArraySet::output): the 4.2 set functions write the normalized value. off: the value as it is.
   Red: ArrayFunctionsTest.spark_array_distinct_floating_by_version ([-0.0] gives [0.0] in 4.2),
   spark_array_intersect_except_floating_by_version.
V3 same file (SparkFloatArraySet::overlap): no common element, both arrays not empty and a NULL element is NULL.
   off: false. Red: ArrayFunctionsTest.spark_arrays_overlap_floating_by_version.
Frontend items (cycle.sh revert, class SparkB22ArraySetsTest):
V4 SparkFunctionRewriter#rewriteFloatingArraySet: array_distinct / array_intersect / array_except / arrays_overlap of
   FLOAT/DOUBLE elements run the spark_ functions with the version. off: no element type (array_distinct and
   array_intersect native, array_except and arrays_overlap rejected). Red: testSetFunctionsPassTheSparkVersion,
   testMixedElementTypesAreWidened.
V5 SparkFunctionRewriter#rewriteFloatingArraySearch: array_contains / array_position / array_remove of FLOAT/DOUBLE
   run spark_array_contains / position / remove. off: native. Red: testElementSearches.
V6 SparkCollectionFunctions: the inner array_distinct of array_union, the array_contains of the NULL rule and of
   map_contains_key, the array_position are Spark calls, so the analyzer rewrite reaches them. off: plain StarRocks
   calls (fn), never rewritten. Red: testSetFunctionsPassTheSparkVersion (array_union), testElementSearches.
The off state compiles: a C++ early return or `false &&`, a Java `false &&` / `false ?` or fn in place of sparkFn
(Lists stays used). Every on string is checked not to be a substring of its off string, so a repeated on or off is
skipped.
"""
import os
import sys

WT = os.path.abspath(os.path.join(os.path.dirname(__file__), *[".."] * 6))
ARR = os.path.join(WT, "be/src/exprs/array_functions.tpp")
SPARK = "fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/"
REWRITER = os.path.join(WT, SPARK + "function/SparkFunctionRewriter.java")
COLLECTION = os.path.join(WT, SPARK + "function/SparkCollectionFunctions.java")

EDITS = {
    "V1": [
        (ARR, "    static uint64_t key(CppType value, bool normalize_zero) {\n"
              "        if (std::isnan(value)) {\n",
         "    static uint64_t key(CppType value, bool normalize_zero) {\n"
         "        return spark_kernels::floating_bits(value); // REVERTED V1\n"
         "        if (std::isnan(value)) {\n"),
    ],
    "V2": [
        (ARR, "    static CppType output(CppType value, bool v42) { return v42 ? spark_kernels::normalize_floating(value) : value; }\n",
         "    static CppType output(CppType value, bool v42) { return value; } // REVERTED V2\n"),
    ],
    "V3": [
        (ARR, "            } else if (has_null && a.end(row) > a.begin(row) && b.end(row) > b.begin(row)) {\n",
         "            } else if (false && has_null && a.end(row) > a.begin(row) && b.end(row) > b.begin(row)) { // REVERTED V3\n"),
    ],
    "V4": [
        (REWRITER, "        Type element = args.size() == arity ? floatingElementType(args, null) : null;\n",
         "        Type element = false && args.size() == arity ? floatingElementType(args, null) : null; // REVERTED V4\n"),
    ],
    "V5": [
        (REWRITER, "        Type element = floatingElementType(args.subList(0, 1), args.get(1));\n",
         "        Type element = false ? floatingElementType(args.subList(0, 1), args.get(1)) : null; // REVERTED V5\n"),
    ],
    "V6": [
        (COLLECTION,
         "                ? sparkFn(\"array_distinct\", Lists.newArrayList(fn(\"array_concat\", c.arg(0), c.arg(1))), c.pos())\n",
         "                ? fn(\"array_distinct\", Lists.newArrayList(fn(\"array_concat\", c.arg(0), c.arg(1)))) // REVERTED V6\n"),
        (COLLECTION,
         "            Expr found = sparkFn(\"array_contains\", Lists.newArrayList(c.copy(0), c.copy(1)), c.pos());\n",
         "            Expr found = fn(\"array_contains\", Lists.newArrayList(c.copy(0), c.copy(1))); // REVERTED V6\n"),
        (COLLECTION,
         "                ? iff(isNull(c.arg(1)), nul(), sparkFn(\"array_position\", Lists.newArrayList(c.arg(0), c.copy(1)),\n"
         "                        c.pos())) : null);\n",
         "                ? iff(isNull(c.arg(1)), nul(), fn(\"array_position\", Lists.newArrayList(c.arg(0), c.copy(1))))\n"
         "                : null); // REVERTED V6\n"),
        (COLLECTION,
         "                ? sparkFn(\"array_contains\", Lists.newArrayList(fn(\"map_keys\", c.arg(0)), c.arg(1)), c.pos()) : null);\n",
         "                ? fn(\"array_contains\", Lists.newArrayList(fn(\"map_keys\", c.arg(0)), c.arg(1))) : null); // REVERTED V6\n"),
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
print("V fixes", mode, " ".join(items))
