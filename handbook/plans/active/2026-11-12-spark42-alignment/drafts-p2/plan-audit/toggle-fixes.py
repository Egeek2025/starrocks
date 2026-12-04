#!/usr/bin/env python3
"""Revert (off) or restore (on) the three plan fixes for the revert-must-fail check. Usage: toggle-fixes.py on|off"""
import sys, os
WT = os.path.abspath(os.path.join(os.path.dirname(__file__), *[".."] * 6))
J = os.path.join(WT, "fe/fe-core/src/main/java/com/starrocks")
EDITS = [
    (J + "/sql/optimizer/statistics/ExpressionStatisticCalculator.java",
     "ScalarOperator sparkEquivalent = SparkDialectHooks.statisticsEquivalent(call); // Spark dialect",
     "ScalarOperator sparkEquivalent = null; // REVERTED SparkDialectHooks.statisticsEquivalent(call);"),
    (J + "/connector/parser/spark/SparkConstantFolding.java",
     "            return foldDecimalCheck(call);",
     "            return null; // REVERTED foldDecimalCheck(call);"),
    (J + "/connector/parser/spark/function/SparkFunctionRewriter.java",
     "                || containsSubquery(left) || containsSubquery(right)) {",
     "                /* REVERTED || containsSubquery(left) || containsSubquery(right) */) {"),
    (J + "/connector/parser/spark/function/SparkFunctionRewriter.java",
     "        if (type != null && isIntegral(type) && type.getTypeSize() <= targetType.getTypeSize()) {",
     "        if (false /* REVERTED widening */ && type != null && isIntegral(type)) {"),
    (J + "/sql/optimizer/rule/tree/lowcardinality/DecodeCollector.java",
     "                    || SparkDialectHooks.isLowCardinalityStringFunction(call.getFnName())) { // Spark dialect",
     "                    || false /* REVERTED SparkDialectHooks.isLowCardinalityStringFunction */) {"),
    (J + "/catalog/FunctionSet.java",
     "                || SparkFunctionNames.DICT_OPTIMIZE.contains(fn.functionName()));",
     "                || false /* REVERTED SparkFunctionNames.DICT_OPTIMIZE */);"),
]
mode = sys.argv[1]
for path, on, off in EDITS:
    s = open(path).read()
    src, dst = (off, on) if mode == "on" else (on, off)
    if dst in s:
        continue
    assert src in s, (path, src)
    open(path, "w").write(s.replace(src, dst))
print("fixes", mode)
