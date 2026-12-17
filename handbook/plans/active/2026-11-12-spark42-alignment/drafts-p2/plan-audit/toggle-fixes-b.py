#!/usr/bin/env python3
"""Revert (off) or restore (on) the batch 28 fixes (audit-b28.md, batch28-replay-defects.md) for the revert-must-fail
check.

Usage: toggle-fixes-b.py on|off [B0a ...]   (no item: all of them).
Frontend items only (cycle.sh revert), red tests all in SparkB28ReplayDefectsTest:
B0a SparkFunctionRewriter#rewritePercentileContWithinGroup: a constant percentage that SparkConstantDouble cannot
    evaluate is rejected. off: it reached the native percentile_cont as a computed column (BE SIGSEGV).
    Red: #testUnfoldablePercentageIsRejected.
B0b SparkMathAggFunctions (percentile): percentile(x, p) takes the Spark analysis of percentile_cont WITHIN GROUP.
    off: the native percentile_cont(x, p). Red: #testPercentileFunctionFoldsThePercentage.
B0c SparkConstantDouble#call: pi() and e() are folded. off: not folded (the guard of B0a still lets them pass, so
    the value reaches the backend). Red: #testPiAndEAreFolded.
B0d SparkFunctionRewriter#requireLiteralParameter: the native percentile_approx (LARGEINT/DECIMALV2/DECIMAL256 child)
    and percentile_approx_weighted take a literal parameter only. off: any constant expression.
    Red: #testNativePercentileAggregatesTakeLiteralParameters.
B1  SparkFunctionRewriter#rewriteBooleanAggregate: bool_or/some/any are max, bool_and/every min, of a BOOLEAN.
    off: the Spark names are left unresolved. Red: #testBooleanAggregatesAreMaxAndMinOfBoolean.
B2  SparkFunctionRewriter#integralToBinary: CAST(integral AS BINARY) is the big-endian bytes, an error with ANSI.
    off: the native cast (decimal text). Red: #testIntegralCastToBinaryIsBigEndian.
B3  SparkFunctionRewriter#rewriteStringOperands: instr/contains/startswith/endswith take Spark's strings of a
    BOOLEAN/FLOAT/DOUBLE. off: the native implicit cast. Red: #testStringPredicateOperandsAreSparkStrings.
B4  SparkStringFunctions (split): '' split by '' is [""]. off: regexp_split. Red: #testSplitOfTheEmptyString.
B5  SparkMathAggFunctions (mod): mod(a, b) is the % operator. off: the native mod. Red: #testModIsTheRemainder.
B6  SparkExprBuilder#visitFunctionCall: count() is WRONG_NUM_ARGS. off: count(*). Red:
    #testCountWithoutArgumentsIsAnError.
B7  SparkFunctionRewriter#rewriteAnyValue: any_value OVER is first_value. off: the native any_value (not a window
    function). Red: #testAnyValueOverAWindowIsFirstValue.
B8  SparkExprBuilder#visitAny_value: any_value(x [IGNORE NULLS]) without OVER (the #any_value alternative of the
    grammar) goes through the function adapter. off: SparkUnsupportedException, as before batch 28.
    Red: #testAnyValueAggregateIsParsed.
The off state compiles. Every on string is checked not to be a substring of its off string, so a repeated on or off
is skipped.
"""
import os
import sys

WT = os.path.abspath(os.path.join(os.path.dirname(__file__), *[".."] * 6))
SPARK = "fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/"
EXPRB = os.path.join(WT, SPARK + "SparkExprBuilder.java")
REW = os.path.join(WT, SPARK + "function/SparkFunctionRewriter.java")
MATH = os.path.join(WT, SPARK + "function/SparkMathAggFunctions.java")
STR = os.path.join(WT, SPARK + "function/SparkStringFunctions.java")
CD = os.path.join(WT, SPARK + "function/SparkConstantDouble.java")

EDITS = {
    "B0a": [
        (REW, "            if (!SparkConstantDouble.evaluable(percentage)) {\n",
         "            if (false && !SparkConstantDouble.evaluable(percentage)) { // REVERTED B0a\n"),
    ],
    "B0b": [
        (MATH, "                return SparkP1Functions.percentileContWithinGroup(c.arg(0), c.arg(1), false, null, null, "
               "c.pos());\n",
         "                return fn(\"percentile_cont\", c.arg(0), c.arg(1)); // REVERTED B0b\n"),
    ],
    "B0c": [
        (CD, "            case \"pi\":\n", "            case \"pi_reverted_b0c\":\n"),
        (CD, "            case \"e\":\n", "            case \"e_reverted_b0c\":\n"),
    ],
    "B0d": [
        (REW, "            requireLiteralParameter(FunctionSet.PERCENTILE_APPROX, args.get(1));\n",
         "            // requireLiteralParameter(FunctionSet.PERCENTILE_APPROX, args.get(1)); REVERTED B0d\n"),
        (REW, "                for (int i = 2; i < args.size(); i++) {\n",
         "                for (int i = args.size(); i < args.size(); i++) { // REVERTED B0d\n"),
    ],
    "B1": [
        (REW, "                return rewriteBooleanAggregate(node, name, args, ctx, FunctionSet.MAX);\n",
         "                return false; // REVERTED B1 max\n"),
        (REW, "                return rewriteBooleanAggregate(node, name, args, ctx, FunctionSet.MIN);\n",
         "                return false; // REVERTED B1 min\n"),
    ],
    "B2": [
        (REW, "        Expr binary = integralToBinary(node, target, ctx);\n",
         "        Expr binary = null; // REVERTED B2\n"),
    ],
    "B3": [
        (REW, "                return rewriteStringOperands(node, name, args, ctx);\n",
         "                return false; // REVERTED B3\n"),
    ],
    "B4": [
        (STR, "            if (!hasLimit && pattern != null && pattern.isEmpty()) {\n",
         "            if (false && !hasLimit && pattern != null && pattern.isEmpty()) { // REVERTED B4\n"),
    ],
    "B5": [
        (MATH, "        register(\"mod\", c -> c.size() == 2 ? arith(ArithmeticExpr.Operator.MOD, c.arg(0), c.arg(1)) "
               ": null);\n",
         "        register(\"mod\", c -> null); // REVERTED B5\n"),
    ],
    "B6": [
        (EXPRB, "        if (name.equals(FunctionSet.COUNT) && !star && args.isEmpty()) {\n",
         "        if (false && name.equals(FunctionSet.COUNT) && !star && args.isEmpty()) { // REVERTED B6\n"),
    ],
    "B7": [
        (REW, "        if (node.isAnalyticFnCall()) {\n            return replace(node, \"first_value\", "
              "node.getChildren());\n",
         "        if (false && node.isAnalyticFnCall()) { // REVERTED B7\n            return replace(node, "
         "\"first_value\", node.getChildren());\n"),
    ],
    "B8": [
        (EXPRB, "        return functionTranslator.translate(call);\n    }\n\n    @Override\n"
                "    public ParseNode visitFunctionCall(",
         "        throw unsupported(ctx); // REVERTED B8\n    }\n\n    @Override\n"
         "    public ParseNode visitFunctionCall("),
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
print("B fixes", mode, " ".join(items))
