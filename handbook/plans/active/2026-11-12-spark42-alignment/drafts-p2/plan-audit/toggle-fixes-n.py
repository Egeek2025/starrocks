#!/usr/bin/env python3
"""Revert (off) or restore (on) the batch 15 changes (audit-b15.md, leftovers of batches 13 and 14) for the
revert-must-fail check.

Usage: toggle-fixes-n.py on|off [N1 ...]   (no item: all of them). N1-N6, N9 and N10 are frontend (cycle.sh revert),
N7 and N8 backend (cycle.sh revert-be):
N1 the output names (1.1): SparkOutputNaming no longer names the WITHIN GROUP form nor adds the frequency of
   percentile(x, p): SparkP1FunctionsTest.testWithinGroupOutputNames turns red.
N2 the constant percentage (1.2): the analysis does not evaluate it (SparkConstantDouble.UNKNOWN), so every constant p,
   a literal included, is left to the backend: SparkP1FunctionsTest.testWithinGroupEvaluatesAConstantPercentage,
   .testWithinGroupRejectsAConstantPercentageOutOfRange, .testEvaluatedPercentageInAView and the batch 14
   .testWithinGroupChecksThePercentage turn red.
N3 the Spark text of the arguments in the errors (1.2 item 4): the parser passes no text, so the errors print the
   StarRocks SQL of the analyzed arguments: SparkP1FunctionsTest.testWithinGroupRejectsAConstantPercentageOutOfRange
   turns red.
N4 NaN (1.2 item 3, B1 in the frontend): a NaN percentage is not mapped to the first value of the order and reaches
   the native call as NaN: SparkP1FunctionsTest.testWithinGroupEvaluatesAConstantPercentage and
   .testEvaluatedPercentageInAView turn red.
N5 the version mode of map_from_entries (1.3, frontend): the parser builds the one argument call again:
   SparkP0FunctionsTest.testMapFromEntriesDeducesTheMapType and .testMapFromEntriesInAViewKeepsTheVersionMode turn red.
N6 the literal field types of a struct in a view (1.4): the Spark named_struct keeps its bare literals:
   SparkP0FunctionsTest.testStructLiteralsKeepTheirTypesInAView turns red.
N7 (backend) the NaN rate of percentile_cont / percentile_disc (1.5): the range test is the former
   rate < 0 || rate > 1, which a NaN passes: AggregateTest.test_percentile_nan_rate_is_out_of_range turns red (it stops
   at the missing error, before the finalize that would crash).
N8 (backend) the -0.0 key of map_from_entries in Spark 4.2 (1.3): the keys are not normalized:
   SparkMapFunctionsTest.negativeZeroDoubleKeysByVersion, .negativeZeroFloatKeysByVersion and
   .negativeZeroKeysOfAColumn turn red (.versionModeIsChecked stays green).
N9 (frontend, added by the requirement owner, notes-b15 N2) CastExpr.equalsWithoutChild with a parsed cast and a cast
   built from a resolved type (no TypeDef): the off state is the former code, which NPEs on the null TypeDef of
   the other side: SparkP1FunctionsTest.testWithinGroupOutputNames and .testCastsWithAndWithoutATypeDefAreComparable
   turn red.
N10 (frontend, notes-b15 N3, the FLOAT -0.0 of the n1fix test/sql) the frontend fold of a floating point cast of a
   negative zero (ConstantOperator.castTo): off folds CAST(-0.0 AS FLOAT) through the decimal text again, to +0.0:
   SparkP0FunctionsTest.testFoldedFloatingCastKeepsTheNegativeZero turns red. The backend has nothing to revert for
   it (a FLOAT key keeps its sign there; SparkMapFunctionsTest.negativeZeroFloatKeysByVersion already covers it).
The off states compile: N1, N4, N6 and N8 put false && before a condition or a call, N2 and N3 replace an expression
of the same type, N5 drops one argument, N7 returns the former test. N2 and N3 leave an unused private method or
import, which only checkstyle notices; checkstyle runs on the on state. Every on string is checked not to be a substring
of its off string, so a repeated on or off is skipped.
"""
import os
import sys

WT = os.path.abspath(os.path.join(os.path.dirname(__file__), *[".."] * 6))
SPARK = os.path.join(WT, "fe/fe-core/src/main/java/com/starrocks/connector/parser/spark")
NAMING = os.path.join(SPARK, "SparkOutputNaming.java")
EXPR_BUILDER = os.path.join(SPARK, "SparkExprBuilder.java")
REWRITER = os.path.join(SPARK, "function/SparkFunctionRewriter.java")
P0 = os.path.join(SPARK, "function/SparkP0Functions.java")
BE = os.path.join(WT, "be/src/exprs")
CAST_EXPR = os.path.join(WT, "fe/fe-parser/src/main/java/com/starrocks/sql/ast/expression/CastExpr.java")
CONSTANT_OPERATOR = os.path.join(WT, "fe/fe-core/src/main/java/com/starrocks/sql/optimizer/operator/scalar/"
                                     "ConstantOperator.java")

EDITS = {
    "N1": [
        (NAMING, "        if (ctx instanceof SparkSqlBaseParser.PercentileContext) {\n",
         "        if (false /* REVERTED N1 */ && ctx instanceof SparkSqlBaseParser.PercentileContext) {\n"),
        (NAMING, "        if (rawName.equals(\"percentile\") && args.size() == 2) {\n",
         "        if (false /* REVERTED N1 */ && rawName.equals(\"percentile\") && args.size() == 2) {\n"),
    ],
    "N2": [
        (REWRITER, "        SparkConstantDouble constant = percentageValue(percentage, ctx);\n",
         "        SparkConstantDouble constant = SparkConstantDouble.UNKNOWN; // REVERTED N2\n"),
    ],
    "N3": [
        (EXPR_BUILDER,
         "                SparkOutputNaming.renderExpression(item.expression()),\n"
         "                SparkOutputNaming.renderExpression(ctx.percentage), pos);\n",
         "                null, null, pos); // REVERTED N3\n"),
    ],
    "N4": [
        (REWRITER, "            if (Double.isNaN(p)) {\n",
         "            if (false /* REVERTED N4 */ && Double.isNaN(p)) {\n"),
    ],
    "N5": [
        # no line end in the strings: L4 of toggle-fixes-l.py appends " // L4" to this line when it is off
        (P0, "        return fn(FunctionSet.SPARK_MAP_FROM_ENTRIES, c.arg(0), versionMode(SparkSemantics.current()));",
         "        return fn(FunctionSet.SPARK_MAP_FROM_ENTRIES, c.arg(0)); /* REVERTED N5 */"),
    ],
    "N6": [
        (REWRITER, "                return keepStructLiteralTypes(node, args, ctx);\n",
         "                return false && keepStructLiteralTypes(node, args, ctx); // REVERTED N6\n"),
    ],
    "N7": [
        (BE + "/agg/percentile_cont.h", "    return rate >= 0 && rate <= 1;\n",
         "    return !(rate < 0 || rate > 1); // REVERTED N7\n"),
    ],
    "N8": [
        (BE + "/spark_map_functions.cpp",
         "    const ColumnPtr keys = mode == DigitMode::SHORTEST ? normalized_keys(key_type, input_keys) : input_keys;\n",
         "    const ColumnPtr keys = false /* REVERTED N8 */ && mode == DigitMode::SHORTEST\n"
         "            ? normalized_keys(key_type, input_keys) : input_keys;\n"),
    ],
    "N9": [
        (CAST_EXPR,
         "        if (targetTypeDef != null && castExpr.getTargetTypeDef() != null) {\n"
         "            if (!targetTypeDef.getType().equals(castExpr.getTargetTypeDef().getType())) {\n",
         "        if (targetTypeDef != null) { // REVERTED N9\n"
         "            if (!targetTypeDef.getType().equals(castExpr.getTargetTypeDef().getType())) {\n"),
        (CAST_EXPR, "        } else if (targetTypeDef != null || castExpr.getTargetTypeDef() != null) {\n",
         "        } else if (false /* REVERTED N9 */) {\n"),
    ],
    "N10": [
        (CONSTANT_OPERATOR,
         "        if (type.isFloatingPointType() && desc.isFloatingPointType() && !isNull() && isNegativeZero(getDouble())) {\n",
         "        if (false /* REVERTED N10 */ && type.isFloatingPointType() && desc.isFloatingPointType() && !isNull()\n"
         "                && isNegativeZero(getDouble())) {\n"),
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
print("N fixes", mode, " ".join(items))
