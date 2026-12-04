#!/usr/bin/env python3
"""Revert (off) or restore (on) the D round fix (audit-plan-fixes-d.md) for the revert-must-fail check.

Usage: toggle-fixes-d.py on|off [D1 ...]   (no item: all of them)
D1: the local phase of a Spark sum/avg with a high estimated reduction is forced to pre-aggregate
(SparkPreAggregation through SparkDialectHooks.streamingPreaggregationMode, called from PlanFragmentBuilder).
Off keeps the hook and the new class in place (they still compile) and only takes the call out of the plan
builder, so SparkPreAggregationTest turns red. The A and C rounds have their own scripts (toggle-fixes.py,
toggle-fixes-c.py).
"""
import os
import sys

WT = os.path.abspath(os.path.join(os.path.dirname(__file__), *[".."] * 6))
J = os.path.join(WT, "fe/fe-core/src/main/java/com/starrocks")
EDITS = {
    "D1": [
        (J + "/sql/plan/PlanFragmentBuilder.java",
         "                    SparkDialectHooks.streamingPreaggregationMode(optExpr, node.getNeededPreaggregationMode()));",
         "                    node.getNeededPreaggregationMode()); // REVERTED SparkDialectHooks.streamingPreaggregationMode"),
    ],
}
mode = sys.argv[1] if len(sys.argv) > 1 else ""
assert mode in ("on", "off"), __doc__
items = sys.argv[2:] or list(EDITS)
for item in items:
    for path, on, off in EDITS[item]:
        s = open(path).read()
        src, dst = (off, on) if mode == "on" else (on, off)
        if dst in s:
            continue
        assert src in s, (item, path, src)
        open(path, "w").write(s.replace(src, dst))
print("D fixes", mode, " ".join(items))
