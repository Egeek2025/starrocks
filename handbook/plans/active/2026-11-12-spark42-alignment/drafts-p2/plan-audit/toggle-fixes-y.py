#!/usr/bin/env python3
"""Revert (off) or restore (on) the batch 26 fixes (audit-b26.md section 4, batch26-paging-downgrade-vars.md) for the
revert-must-fail check.

Usage: toggle-fixes-y.py on|off [Y1 ...]   (no item: all of them).
Frontend items only (cycle.sh revert), all in SparkRelationBuilder:
Y1 limitLikeValue: a LIMIT or OFFSET must be a non-negative INT literal (INVALID_LIMIT_LIKE_EXPRESSION.DATA_TYPE and
   .IS_NEGATIVE). off: any integer literal is taken, LIMIT -1 is the StarRocks "no limit". Red:
   SparkOffsetTest#testNegativeLimitOrOffsetIsRejected, #testLimitOrOffsetOfAnotherIntegerTypeIsRejected,
   SparkDowngradeScopeTest#testOtherTriggersOfTheReproductionAreNotDowngraded.
Y2 buildLimit: LIMIT + OFFSET above the largest int is SUM_OF_LIMIT_AND_OFFSET_EXCEEDS_MAX_INT. off: it runs. Red:
   SparkOffsetTest#testLimitAndOffsetMustNotSumAboveTheLargestInt.
The off state compiles: a `false &&`. Every on string is checked not to be a substring of its off string, so a
repeated on or off is skipped.
"""
import os
import sys

WT = os.path.abspath(os.path.join(os.path.dirname(__file__), *[".."] * 6))
SPARK = "fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/"
REL = os.path.join(WT, SPARK + "SparkRelationBuilder.java")

EDITS = {
    "Y1": [
        (REL, "            if (!literal.getType().isInt()) {\n",
         "            if (false && !literal.getType().isInt()) { // REVERTED Y1\n"),
        (REL, "            if (value < 0) {\n",
         "            if (false && value < 0) { // REVERTED Y1\n"),
    ],
    "Y2": [
        (REL, "        if (org.limit != null && org.offset != null && limit + offset > Integer.MAX_VALUE) {\n",
         "        if (false && org.limit != null && org.offset != null && limit + offset > Integer.MAX_VALUE) { // REVERTED Y2\n"),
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
print("Y fixes", mode, " ".join(items))
