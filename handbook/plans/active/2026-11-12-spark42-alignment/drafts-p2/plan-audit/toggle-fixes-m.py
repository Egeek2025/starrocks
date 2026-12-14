#!/usr/bin/env python3
"""Revert (off) or restore (on) the batch 14 changes (audit-b14.md, P1 functions) for the revert-must-fail check.

Usage: toggle-fixes-m.py on|off [M1 ...]   (no item: all of them). Frontend only (batch 14 has no backend change), so
only cycle.sh revert applies:
M1 percentile_cont WITHIN GROUP: SparkExprBuilder.visitPercentile throws the former "Spark SQL syntax is not supported
   yet: Percentile" at once: SparkP1FunctionsTest.testWithinGroup* turn red.
M2 function forms: the parse time rule of percentile_cont / percentile_disc returns null, so the call runs the native
   percentile_cont (3.5) or meets the Spark 4.2 list rejection (4.2): SparkP1FunctionsTest.testTheFunctionFormsAreRejected
   turns red (testPercentileAndMedianKeepTheNativePercentileCont stays green, it is the guard).
M3 get: the Spark get() check in SparkDialectHooks.analyzeCollectionElement is skipped: SparkP1FunctionsTest.testGetWithAStringIndex
   and testGetOfAMap turn red (testGetKeepsTheAlignedAccess stays green, it is the guard).
M4 now: now / current_timestamp / localtimestamp with an argument return null again (the native call runs, or
   localtimestamp(int) is unresolved): SparkP1FunctionsTest.testNowTakesNoArgument turns red.
The off states compile: the early exits are behind a runtime condition, so the code after them stays reachable. Every
on string is checked not to be a substring of its off string, so a repeated on or off is skipped.
"""
import os
import sys

WT = os.path.abspath(os.path.join(os.path.dirname(__file__), *[".."] * 6))
SPARK = os.path.join(WT, "fe/fe-core/src/main/java/com/starrocks/connector/parser/spark")
EXPR_BUILDER = os.path.join(SPARK, "SparkExprBuilder.java")
HOOKS = os.path.join(SPARK, "SparkDialectHooks.java")
P1 = os.path.join(SPARK, "function/SparkP1Functions.java")
DATETIME = os.path.join(SPARK, "function/SparkDateTimeFunctions.java")


def guard(item, path, line, condition, body):
    """An early exit before the line; the line itself gets a marker so that on is not a substring of off."""
    return (path, line,
            "        if (%s) { // REVERTED %s\n"
            "            %s\n"
            "        }\n" % (condition, item, body) + line.rstrip("\n") + " // %s\n" % item)


EDITS = {
    "M1": [
        guard("M1", EXPR_BUILDER, "        boolean disc = ctx.name.getType() == SparkSqlBaseLexer.PERCENTILE_DISC;\n",
              "ctx.percentage != null", "throw unsupported(ctx);"),
    ],
    "M2": [
        guard("M2", P1, "        throw new SemanticException(functionFormMessage(c.name(), c.size(), "
                        "SparkSemantics.current().isV42()),\n",
              "c.size() >= 0", "return null;"),
    ],
    "M3": [
        (HOOKS, "        if (sparkGet) {\n", "        if (false && sparkGet) { // REVERTED M3\n"),
    ],
    "M4": [
        (DATETIME,
         "        register(\"now\", c -> c.size() == 0 ? fn(\"now\", intLit(6)) : SparkP1Functions.wrongNumArgs(c, 0));\n",
         "        register(\"now\", c -> c.size() == 0 ? fn(\"now\", intLit(6)) : null); // REVERTED M4\n"),
        (DATETIME,
         "                : SparkP1Functions.wrongNumArgs(c, 0));\n",
         "                : null); // REVERTED M4\n"),
        (DATETIME,
         "        register(\"localtimestamp\", c -> c.size() == 0 ? fn(\"now\", intLit(6)) "
         ": SparkP1Functions.wrongNumArgs(c, 0));\n",
         "        register(\"localtimestamp\", c -> c.size() == 0 ? fn(\"now\", intLit(6)) : null); // REVERTED M4\n"),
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
print("M fixes", mode, " ".join(items))
