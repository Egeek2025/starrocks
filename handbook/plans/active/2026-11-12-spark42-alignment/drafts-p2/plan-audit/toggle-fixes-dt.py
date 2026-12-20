#!/usr/bin/env python3
"""Revert (off) or restore (on) the batch 29 fixes (audit-b29.md, batch29-datetime-patterns.md) for the revert-must-fail
check. The batch notes named the script toggle-fixes-d.py, which already holds the D1 item of the D round
(audit-plan-fixes-d.md), so the batch 29 items are DT1..DT10 in this file.

Usage: toggle-fixes-dt.py on|off [DT1 ...]   (no item: all of them).
DT1 (FE) SparkDateTimeFunctions#patternPolicy: CORRECTED/EXCEPTION add the policy argument. off: always LEGACY (no
    argument). Red: SparkB29DatetimePatternsTest#testParsingTakesThePolicyBeforeTheEvalMode,
    #testFormattingTakesThePolicy, #testExceptionPolicyRaisesInEveryEvalMode,
    #testOneArgumentUnixTimestampOfAStringFollowsThePolicy.
DT2 (BE) spark_to_date/spark_to_timestamp/spark_unix_timestamp with the policy run the
    DateTimeFormatter parser. off: the
    four argument call is rejected. Red: SparkDateTimeFormatterTest.parsesTheFractionOptionalSectionsAndZoneNames,
    .parsesStrictlyAndWholly, .placesTheWallClockWithZonedDateTimeOf,
    .exceptionPolicyRaisesWhenOnlyTheLegacyParserAccepts, .patternErrorsFollowSpark,
    .invalidConstantPatternFailsBeforeAnyRow.
DT3 (BE) spark_date_format/spark_from_unixtime with the policy run the DateTimeFormatter printer. off: the three
    argument call is rejected. Red: SparkDateTimeFormatterTest.formatsLikeDateTimeFormatter,
    .fromUnixtimeFormatsTheInstant, .patternErrorsFollowSpark.
DT4 (BE) EXCEPTION: a value only the LEGACY parser accepts raises PARSE_DATETIME_BY_NEW_PARSER. off: it is NULL (or the
    ANSI error). Red: SparkDateTimeFormatterTest.exceptionPolicyRaisesWhenOnlyTheLegacyParserAccepts.
DT5 (FE + BE) an EXCEPTION policy call may raise in every eval_mode (SparkRaisingFunctions#isExceptionPolicy,
    spark_hooks::compute_may_raise_error). off: only ANSI. Red: SparkB29DatetimePatternsTest
    #testExceptionPolicyRaisesInEveryEvalMode (the backend half has no unit test).
DT6 (FE) SparkDateTimeFolding accepts the policy argument. off: a call with it is not folded. Red:
    SparkB29DatetimePatternsTest#testConstantsStillFoldUnderEveryPolicy (and SparkDateTimeFoldingTest under the
    default policy).
DT7 (BE) LEGACY parsing (resolve_civil_fields, also the EXCEPTION re-check): an hour of day must agree with the am/pm
    marker and the hour of am/pm (SimpleDateFormat is not lenient). off: the hour of day wins. Red:
    SparkDateFunctionsTest.legacyParsingRejectsConflictingHourFields,
    SparkDateTimeFormatterTest.exceptionPolicyRaisesWhenOnlyTheLegacyParserAccepts.
DT8 (BE) DateTimeFormatter parsing: an hour of am/pm without am/pm must agree with the hour of day (Parsed.crossCheck).
    off: the hour of day wins. Red: SparkDateTimeFormatterTest.parsesStrictlyAndWholly,
    .exceptionPolicyRaisesWhenOnlyTheLegacyParserAccepts.
DT9 (FE) ANSI: a string operand of / is promoted like one of + - * % (BIGINT with an integral operand, an analysis
    error without a numeric promotion), and the TRY forms promote a string without raising
    (SparkFunctionRewriter#rewriteDivide, #promoteArithmeticOperand, SparkExpressionAnalysis#analyzeArithmetic).
    off: / casts a string to DOUBLE, try_* raise. Red: SparkB29StringDivideAndFloatConstantTest
    #testAnsiStringDividePromotesToBigintWithAnIntegral, #testAnsiStringDivideWithoutANumericPromotionFails,
    #testTryArithmeticPromotesAStringWithoutRaising.
DT10 (FE) a FLOAT constant converts with its FLOAT value in the Spark dialect (ConstantOperator#sparkWidenedFloat),
    a FLOAT between two casts of a DOUBLE/INT/BIGINT is not reduced away (ReduceCastRule#isLossyFloatInTheMiddle),
    and an exponent literal is a DOUBLE (SparkExprBuilder#visitExponentLiteral). off: the DOUBLE it was created from,
    CAST(CAST(x AS FLOAT) AS DOUBLE) is CAST(x AS DOUBLE), 1e-1 a FLOAT; also the analysis time fold of a FLOAT constant
    cast to an integer (SparkFunctionRewriter#constantFloating, #constantIntegral), off: CAST(CAST(16777217 AS FLOAT)
    AS BIGINT) folds to 16777217. Red: SparkB29StringDivideAndFloatConstantTest#testFloatConstantWidensWithTheFloatValue,
    #testExponentLiteralIsADouble.
DT11 (BE, batch 31 fix11b, audit-b31-fix11.md P31-88) spark_pow follows Java's Math.pow: an exponent NaN is NaN and a
    base of absolute value 1 with an infinite exponent is NaN (spark_native_math_functions.cpp powImpl). off: the C pow
    (1). Red: SparkPowTest.followsJavaMathPow.
The off state compiles. Every on string is checked not to be a substring of its off string, so a repeated on or off is
skipped.
"""
import os
import sys

WT = os.path.abspath(os.path.join(os.path.dirname(__file__), *[".."] * 6))
SPARK = "fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/"
DTF = os.path.join(WT, SPARK + "function/SparkDateTimeFunctions.java")
RAISE = os.path.join(WT, SPARK + "SparkRaisingFunctions.java")
FOLD = os.path.join(WT, SPARK + "SparkDateTimeFolding.java")
BE = os.path.join(WT, "be/src/exprs/spark_date_functions.cpp")
HOOKS = os.path.join(WT, "be/src/exprs/spark_dialect_hooks.cpp")
FORMATTER = os.path.join(WT, "be/src/exprs/spark_datetime_formatter.cpp")
REWRITER = os.path.join(WT, SPARK + "function/SparkFunctionRewriter.java")
ANALYSIS = os.path.join(WT, SPARK + "SparkExpressionAnalysis.java")
BUILDER = os.path.join(WT, SPARK + "SparkExprBuilder.java")
CONSTANT = os.path.join(WT, "fe/fe-core/src/main/java/com/starrocks/sql/optimizer/operator/scalar/ConstantOperator.java")
REDUCE = os.path.join(WT, "fe/fe-core/src/main/java/com/starrocks/sql/optimizer/rewrite/scalar/ReduceCastRule.java")
MATH = os.path.join(WT, "be/src/exprs/spark_native_math_functions.cpp")

EDITS = {
    "DT1": [
        (DTF, "        if (semantics == null) {\n            return null;\n        }\n        int code;\n",
         "        if (true) { // REVERTED DT1\n            return null;\n        }\n        int code;\n"),
    ],
    "DT2": [
        (BE, "    if (columns.size() == 4) {\n        return dtf_parse_function<TYPE_DATE,",
         "    if (false && columns.size() == 4) { // REVERTED DT2\n        return dtf_parse_function<TYPE_DATE,"),
        (BE, "    if (columns.size() == 4) {\n        return dtf_parse_function<TYPE_DATETIME,",
         "    if (false && columns.size() == 4) { // REVERTED DT2\n        return dtf_parse_function<TYPE_DATETIME,"),
        (BE, "    if (columns.size() == 4) {\n        return dtf_parse_function<TYPE_BIGINT,",
         "    if (false && columns.size() == 4) { // REVERTED DT2\n        return dtf_parse_function<TYPE_BIGINT,"),
    ],
    "DT3": [
        (BE, "    if (columns.size() == 3) {\n        return dtf_format_function<TYPE_DATETIME>",
         "    if (false && columns.size() == 3) { // REVERTED DT3\n        return dtf_format_function<TYPE_DATETIME>"),
        (BE, "    if (columns.size() == 3) {\n        return dtf_format_function<TYPE_BIGINT>",
         "    if (false && columns.size() == 3) { // REVERTED DT3\n        return dtf_format_function<TYPE_BIGINT>"),
    ],
    "DT4": [
        (BE, "                if (policy.exception) {\n",
         "                if (false && policy.exception) { // REVERTED DT4\n"),
    ],
    "DT5": [
        (RAISE, "        if (!PATTERN_PARSING_FUNCTIONS.contains(name) || arguments.size() != 4) {\n",
         "        if (true || !PATTERN_PARSING_FUNCTIONS.contains(name)) { // REVERTED DT5\n"),
        (HOOKS, "    if (spark_pattern_policy_is_exception(expr)) {\n",
         "    if (false && spark_pattern_policy_is_exception(expr)) { // REVERTED DT5\n"),
    ],
    "DT6": [
        (FOLD, "        if ((size != 2 && size != 3 && size != 4) || !call.getType().isDate()) {\n",
         "        if ((size != 2 && size != 3) || !call.getType().isDate()) { // REVERTED DT6\n"),
        (FOLD, "        if ((size != 1 && size != 2 && !(size == 3 && constantArgument(call, 2) != null))\n",
         "        if ((size != 1 && size != 2) // REVERTED DT6\n"),
        (FOLD, "        if ((size != 2 && !(size == 3 && constantArgument(call, 2) != null)) "
               "|| !call.getType().isStringType()) {\n",
         "        if (size != 2 || !call.getType().isStringType()) { // REVERTED DT6\n"),
    ],
    "DT7": [
        (BE, "        if (fields.has_am_pm && fields.am_pm != (hour >= 12 ? 1 : 0)) {\n",
         "        if (false && fields.has_am_pm) { // REVERTED DT7\n"),
        (BE, "        if (fields.has_hour_1_12 &&\n",
         "        if (false && fields.has_hour_1_12 && // REVERTED DT7\n"),
        (BE, "        if (fields.has_hour_0_11 && (fields.hour_0_11 < 0",
         "        if (false && fields.has_hour_0_11 && (fields.hour_0_11 < 0"),
    ],
    "DT8": [
        (FORMATTER, "        if (hour_of_ampm >= 0 && hour_of_ampm != hour_of_day % 12) {\n",
         "        if (false && hour_of_ampm >= 0) { // REVERTED DT8\n"),
    ],
    "DT9": [
        (REWRITER, "        if (ctx.semantics().ansi() && (lt.isStringType() || rt.isStringType())) {\n",
         "        if (false && (lt.isStringType() || rt.isStringType())) { // REVERTED DT9\n"),
        (REWRITER, "        Expr converted = ansi && node.isDialectTryArithmetic()\n",
         "        Expr converted = false && node.isDialectTryArithmetic() // REVERTED DT9\n"),
        (ANALYSIS, "        if (semantics.ansi() && node.isDialectTryArithmetic()) {\n",
         "        if (false && node.isDialectTryArithmetic()) { // REVERTED DT9\n"),
    ],
    "DT10": [
        (CONSTANT, "        if (widenedFloat != null) {\n",
         "        if (false && widenedFloat != null) { // REVERTED DT10\n"),
        (BUILDER, "        return doubleLiteral(Double.parseDouble(ctx.getText()), pos(ctx));\n",
         "        return new FloatLiteral(Double.parseDouble(ctx.getText()), pos(ctx)); // REVERTED DT10\n"),
        (REDUCE, "        if (isLossyFloatInTheMiddle(child, grandChild)) {\n",
         "        if (false && isLossyFloatInTheMiddle(child, grandChild)) { // REVERTED DT10\n"),
        (REWRITER, "            return asFloatingType(literal.getType(), literal.getDoubleValue());\n",
         "            return literal.getDoubleValue(); // REVERTED DT10\n"),
        (REWRITER, "            return value == null ? null : asFloatingType(target, value);\n",
         "            return value; // REVERTED DT10\n"),
        (REWRITER, "            if (source != null && isIntegral(source) && target != null && isIntegral(target)\n",
         "            if (source != null && isIntegral(source) || false && target != null // REVERTED DT10\n"),
    ],
    "DT11": [
        (MATH, "    if (std::isnan(r) || (std::isinf(r) && std::fabs(l) == 1.0)) {\n",
         "    if (false) { // REVERTED DT11\n"),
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
print("DT fixes", mode, " ".join(items))
