#!/usr/bin/env python3
"""Revert (off) or restore (on) the batch 9 fixes (audit-b9.md) for the revert-must-fail check.

Usage: toggle-fixes-h.py on|off [H1|H2|...|H21 ...]   (no item: all of them)
9a, the aggregate push down guard (frontend, cycle.sh revert):
H1: the one line hook in the native PushDownAggregateCollector.canPushDown (SparkDialectHooks.blocksAggregatePushDown).
Off pushes a raising argument below the join again: SparkAggregatePushDownGuardTest
#testRaisingArgumentIsNotPushedBelowTheJoin, #testRaisingBranchOfCaseOrIfIsNotPushedBelowTheJoin and
#testRaisingGroupingKeyIsNotPushedDown turn red.
H2: the exemption of the exact DECIMAL arithmetic (SparkAggregatePushDownGuard.mayRaise). Off counts the
spark_decimal_check / spark_decimal_divide of the native sum as raising: SparkAggregatePushDownGuardTest
#testArgumentThatCannotRaiseIsPushedDown turns red (the q4/q11 shape is no longer pushed down in ANSI).
H3: the grouping keys (SparkAggregatePushDownGuard.blocks). Off checks the aggregate arguments only:
SparkAggregatePushDownGuardTest#testRaisingGroupingKeyIsNotPushedDown turns red.
9b, the rounding functions (frontend, cycle.sh revert):
H4: the bround rewrite (SparkFunctionRewriter.rewriteInPlace). Off leaves bround to the resolver ("No matching
function"): SparkRoundingFunctionTest#testTypeofIsTheSparkType, #testBroundRunsTheSparkRoundingWithHalfEven,
#testScaleThatIsNotAFoldableIntRaises, the two view cases, and SparkPinnedReturnTypeViewTest (column br) turn red.
H5: ceil/floor/ceiling with a scale (SparkFunctionRewriter.rewriteCeilFloor). Off leaves the two argument call to the
native resolver: SparkRoundingFunctionTest#testTypeofIsTheSparkType, #testCeilFloorWithAScaleRoundTheSparkDecimal,
#testScaleThatIsNotAFoldableIntRaises, the two view cases, SparkPinnedReturnTypeViewTest (columns cl, fl) and
SparkDecimalFunctionAlignmentTest#testTwoArgumentCeilFloorRunsTheSparkRounding turn red.
H6: round of a DOUBLE/FLOAT on the decimal form kernel (SparkFunctionRewriter.rewriteRound). Off restores the former
code (the native round(x, 0) of the one argument form, the native round(x, d) of the two argument form):
SparkRoundingFunctionTest#testTypeofIsTheSparkType (round(f, 1) is a double), #testRoundOfADoubleRunsTheDecimalFormKernel
and SparkFunctionTest#testMathFunctions turn red.
H7: spark_decimal_round pins its return type in a stored definition (SparkPinnedReturnTypes.PINNING_FUNCTIONS). Off
leaves the stored call with the wildcard DECIMAL128: SparkRoundingFunctionTest#testLegacyViewKeepsTheSparkTypes,
#testAnsiViewKeepsTheSparkTypes and SparkPinnedReturnTypeViewTest#testLegacyViewKeepsThePinnedTypes,
#testAnsiViewKeepsThePinnedTypes turn red.
9b, the rounding kernels (backend, cycle.sh revert-be):
H8: the HALF_EVEN tie rule (spark_rounding.h spark_rounding_step). Off rounds a tie away from zero, as HALF_UP:
SparkRoundingTest.decimalRoundModesToAPositiveScale, decimalRoundToANegativeScale, decimalRoundAtPrecision38,
decimalRoundBuildsThePinnedFamily and integralRoundHalfEven turn red.
H9: the decimal form of a DOUBLE/FLOAT (spark_math_functions.cpp spark_double_round). Off rounds the binary value
(round(x * 10^d) / 10^d, the native rounding): SparkRoundingTest.doubleRoundOfTheDecimalForm turns red (0.285 to
two digits is 0.28), and doubleRoundOfTheMeasuredEdgeValues (1.005 to two digits is 1.0).
H10: the negative scale of spark_decimal_round (round to tens, hundreds, ...). Off rounds to the result scale 0
instead: SparkRoundingTest.decimalRoundToANegativeScale, decimalRoundAtPrecision38 and
decimalRoundOverflowRaisesTheSparkError turn red.
The revision after the lead's answers (audit-b9.md Q3/Q4, b9/spark-expected.md section 4):
H11 (frontend): round of a DECIMAL on spark_decimal_round HALF_UP (SparkFunctionRewriter.rewriteRound). Off leaves
round(DECIMAL) to the native round and the batch 8 castDecimalRound (G2): SparkRoundingFunctionTest
#testRoundOfADecimalRunsTheSparkRounding and #testErrorStyleFollowsTheSparkVersion (round(v, 1)) turn red.
H12 (frontend): DATATYPE_MISMATCH.NON_FOLDABLE_INPUT for a round/bround scale that is not a constant (rewriteRound,
rewriteBround). Off lets round(x, k) run natively and bround(v, k) raise NON_FOLDABLE_ARGUMENT:
SparkRoundingFunctionTest#testScaleThatIsNotAFoldableIntRaises turns red.
H13 (frontend): a NULL scale of round/bround is a typed NULL (rewriteRound, rewriteBround). Off rounds with the NULL
scale (native round, spark_round, bround's NON_FOLDABLE_ARGUMENT): SparkRoundingFunctionTest#testNullScaleOfRoundIsANull
turns red.
H14 (frontend): ceil/floor of a string or a NULL with a scale (rewriteCeilFloorScale). Off rejects them ("does not
accept"): SparkRoundingFunctionTest#testTypeofIsTheSparkType (ceil('1.5', 1), ceil(null, 1)) turns red.
H16 (frontend): spark_decimal_round in SparkRaisingFunctions.ALWAYS_RAISING_FUNCTIONS. Off drops it from the list:
SparkRoundingFunctionTest#testOnlyAThirtyEightDigitResultCanRaise and the parity test
SparkAnsiLazyEvaluationTest#testFeRaisingFunctionListMatchesBackend turn red.
H15 (backend, revert-be): the overflow error of spark_decimal_round. Off returns NULL on overflow, as the first
delivery did: SparkRoundingTest.decimalRoundOverflowRaisesTheSparkError and decimalRoundToANegativeScale turn red.
H17 (backend, revert-be): only a result type of precision 38 may raise (spark_hooks::compute_may_raise_error). Off
counts every spark_decimal_round as raising: SparkSelectiveEvalTest.mayRaiseErrorOfDecimalRoundFollowsTheResultPrecision
turns red.
The second revision (the two defects the H11 red run showed, audit-b9.md 5.1):
H18 (frontend): the lower case name of the two argument ceil/floor (SparkOutputNaming.renderFunctionCall). Off names
them CEIL/FLOOR again: SparkRoundingFunctionTest#testColumnNamesAreTheSparkNames and
SparkOutputColumnNameTest#testFunctionColumnNames (ceil(tc, 1)) turn red.
H19 (frontend): spark_double_round pins its return type (replaceDoubleRound, PINNING_FUNCTIONS). Off stores the call
without the marker, and the FLOAT call reads back as the DOUBLE overload: SparkRoundingFunctionTest
#testFloatRoundingKeepsItsTypeInAView, #testLegacyViewKeepsTheSparkTypes, #testAnsiViewKeepsTheSparkTypes and
SparkPinnedReturnTypeViewTest (column bf) turn red. Off keeps the set valid: the removed element is replaced by
SPARK_CAST_INTEGRAL, which the set already holds (ImmutableSet.of drops the duplicate), so H7 and H19 can be off together.
L9, the lost error of a failed query (audit-b9.md section 10, two native fixes the lead approved):
H20 (frontend): the synchronized readers of TimeWatcher (getTimer, getAllTimerWithOrder). Off reads the table without
the lock of mergeFrom: TimeWatcherTest#testReadWhileMergingDoesNotThrow turns red
(ConcurrentModificationException or ArrayIndexOutOfBoundsException in the reader thread).
H21 (frontend): the try/catch of StmtExecutor.logPlannerProfileOfFailedQuery. Off catches IllegalStateException only, so
the ConcurrentModificationException escapes: StmtExecutorPlannerProfileTest#testFailedPlannerProfileKeepsTheQueryError
turns red (the error message becomes the empty message of the exception).
Every off state compiles: H1, H2, H3, H5, H10 to H14 and H17 turn a condition into false or a constant, H16 removes a
set element (the constant stays in use), H15 adds a guarded early continue, H4 comments out a switch case
(the private method stays, unused), H6 puts the former statement back in front of a condition that is false, H7
removes a set element, H8 replaces an assignment, H9 adds a guarded early continue. The A, C, E, F and G rounds have
their own scripts.
"""
import os
import sys

WT = os.path.abspath(os.path.join(os.path.dirname(__file__), *[".."] * 6))
J = os.path.join(WT, "fe/fe-core/src/main/java/com/starrocks")
SP = J + "/connector/parser/spark"
BE = os.path.join(WT, "be/src/exprs")
EDITS = {
    "H1": [
        (J + "/sql/optimizer/rule/tree/pdagg/PushDownAggregateCollector.java",
         "                || SparkDialectHooks.blocksAggregatePushDown(context)) { "
         "// Spark: a raising argument stays above the join",
         "                || false) { // REVERTED SparkDialectHooks.blocksAggregatePushDown(context)"),
    ],
    "H2": [
        (SP + "/function/SparkAggregatePushDownGuard.java",
         "        boolean exempt = operator instanceof CallOperator && provablyCannotRaise((CallOperator) operator);",
         "        boolean exempt = false; // REVERTED operator instanceof CallOperator && provablyCannotRaise(...)"),
    ],
    "H3": [
        (SP + "/function/SparkAggregatePushDownGuard.java",
         "        for (ScalarOperator key : groupBys) {\n"
         "            if (mayRaise(key)) {",
         "        for (ScalarOperator key : groupBys) {\n"
         "            if (false /* REVERTED mayRaise(key) */) {"),
    ],
    "H4": [
        (SP + "/function/SparkFunctionRewriter.java",
         "            case \"bround\":\n"
         "                return rewriteBround(node, args, ctx);\n",
         "            // REVERTED case \"bround\": return rewriteBround(node, args, ctx);\n"),
    ],
    "H5": [
        (SP + "/function/SparkFunctionRewriter.java",
         "        if (args.size() == 2) {\n"
         "            return rewriteCeilFloorScale(",
         "        if (false /* REVERTED args.size() == 2 */) {\n"
         "            return rewriteCeilFloorScale("),
    ],
    "H6": [
        (SP + "/function/SparkFunctionRewriter.java",
         "        if (type.isFloatingPointType()) {\n"
         "            // batch 9 (R2): Spark rounds a DOUBLE/FLOAT",
         "        if (args.size() == 1 && type.isFloatingPointType()) {\n"
         "            return replace(node, \"round\", Lists.newArrayList(args.get(0), lit(0)));\n"
         "        }\n"
         "        if (false /* REVERTED type.isFloatingPointType() */) {\n"
         "            // batch 9 (R2): Spark rounds a DOUBLE/FLOAT"),
    ],
    "H7": [
        (SP + "/SparkPinnedReturnTypes.java",
         "            FunctionSet.SPARK_DECIMAL_DIVIDE, SparkFunctionNames.SPARK_DECIMAL_ROUND,\n",
         "            FunctionSet.SPARK_DECIMAL_DIVIDE, /* REVERTED SparkFunctionNames.SPARK_DECIMAL_ROUND, */\n"),
    ],
    "H8": [
        (BE + "/spark_rounding.h",
         "        away = mode == SparkRoundingMode::HALF_UP || quotient % 2 != 0;",
         "        away = true; // REVERTED away = mode == SparkRoundingMode::HALF_UP || quotient % 2 != 0;"),
    ],
    "H9": [
        (BE + "/spark_math_functions.cpp",
         "        const SparkDoubleDigits parsed = spark_double_digits(widened, digit_mode);\n",
         "        if (true) { // REVERTED H9: the binary rounding\n"
         "            const double factor = std::pow(10.0, static_cast<double>(target));\n"
         "            builder.append(static_cast<T>(std::round(widened * factor) / factor));\n"
         "            continue;\n"
         "        }\n"
         "        const SparkDoubleDigits parsed = spark_double_digits(widened, digit_mode); // H9 off\n"),
    ],
    "H10": [
        (BE + "/spark_math_functions.cpp",
         "        if (target < current) {",
         "        if (target < current && target >= 0 /* REVERTED H10 */) {"),
    ],
    "H11": [
        (SP + "/function/SparkFunctionRewriter.java",
         "        if (sparkDecimal) {\n"
         "            // batch 9 (Q3): round(DECIMAL)",
         "        if (false /* REVERTED sparkDecimal */) {\n"
         "            // batch 9 (Q3): round(DECIMAL)"),
    ],
    "H12": [
        (SP + "/function/SparkFunctionRewriter.java",
         "            if (!args.get(1).isConstant()) {\n"
         "                throw nonFoldableInput(node, args);",
         "            if (false /* REVERTED !args.get(1).isConstant() */) {\n"
         "                throw nonFoldableInput(node, args);"),
        (SP + "/function/SparkFunctionRewriter.java",
         "        if (args.size() == 2 && !args.get(1).isConstant()) {\n"
         "            throw nonFoldableInput(node, args);",
         "        if (false /* REVERTED args.size() == 2 && !args.get(1).isConstant() */) {\n"
         "            throw nonFoldableInput(node, args);"),
    ],
    "H13": [
        (SP + "/function/SparkFunctionRewriter.java",
         "            if (isNullScale(args.get(1))) {\n"
         "                return replaceNullRound(node, args.get(0), ctx);",
         "            if (false /* REVERTED isNullScale(args.get(1)) */) {\n"
         "                return replaceNullRound(node, args.get(0), ctx);"),
        (SP + "/function/SparkFunctionRewriter.java",
         "        if (args.size() == 2 && isNullScale(args.get(1))) {\n",
         "        if (false /* REVERTED args.size() == 2 && isNullScale(args.get(1)) */) {\n"),
    ],
    "H14": [
        (SP + "/function/SparkFunctionRewriter.java",
         "        } else if (type.isNull()) {\n"
         "            // batch 9 (Q4, T4): ceil(null, 1)",
         "        } else if (false /* REVERTED type.isNull() */) {\n"
         "            // batch 9 (Q4, T4): ceil(null, 1)"),
        (SP + "/function/SparkFunctionRewriter.java",
         "        } else if (type.isStringType()) {\n"
         "            // batch 9 (Q4, T4): ceil('1.5', 1)",
         "        } else if (false /* REVERTED type.isStringType() */) {\n"
         "            // batch 9 (Q4, T4): ceil('1.5', 1)"),
    ],
    "H15": [
        (BE + "/spark_math_functions.cpp",
         "            // the rounded value: the digits of `unscaled` followed by `up` zeros, at the result scale\n",
         "            if (true) { // REVERTED H15: NULL on overflow\n"
         "                builder.append_null();\n"
         "                continue;\n"
         "            }\n"
         "            // the rounded value: the digits of `unscaled` followed by `up` zeros, at the result scale // H15 "
         "off\n"),
    ],
    "H16": [
        (SP + "/SparkRaisingFunctions.java",
         "            DECIMAL_ROUND,\n"
         "            \"spark_string_to_int_ansi\",",
         "            /* REVERTED DECIMAL_ROUND, */\n"
         "            \"spark_string_to_int_ansi\","),
    ],
    "H17": [
        (BE + "/spark_dialect_hooks.cpp",
         "            return expr.type().precision >= decimal_precision_limit<int128_t>;",
         "            return true; // REVERTED return expr.type().precision >= decimal_precision_limit<int128_t>;"),
    ],
    "H18": [
        (SP + "/SparkOutputNaming.java",
         "        String name = UPPER_CASE_FUNCTIONS.contains(rawName) && !roundCeilFloor\n",
         "        String name = UPPER_CASE_FUNCTIONS.contains(rawName) /* REVERTED && !roundCeilFloor */\n"),
    ],
    "H19": [
        (SP + "/SparkPinnedReturnTypes.java",
         "            SparkFunctionNames.SPARK_DOUBLE_ROUND);",
         "            FunctionSet.SPARK_CAST_INTEGRAL); // REVERTED SparkFunctionNames.SPARK_DOUBLE_ROUND"),
        (SP + "/function/SparkFunctionRewriter.java",
         "        node.setSparkPinnedReturnType(value.getType()); // H19\n",
         "        // REVERTED node.setSparkPinnedReturnType(value.getType()); // H19 off\n"),
    ],
    "H20": [
        (J + "/common/profile/TimeWatcher.java",
         "    public synchronized Optional<Timer> getTimer(String name) {",
         "    public /* REVERTED synchronized */ Optional<Timer> getTimer(String name) {"),
        (J + "/common/profile/TimeWatcher.java",
         "    public synchronized List<Timer> getAllTimerWithOrder() {",
         "    public /* REVERTED synchronized */ List<Timer> getAllTimerWithOrder() {"),
    ],
    "H21": [
        (J + "/qe/StmtExecutor.java",
         "        } catch (Exception e) {\n"
         "            LOG.warn(\"Query {} failed. Building its planner profile failed as well\"",
         "        } catch (IllegalStateException e) { // REVERTED catch (Exception e)\n"
         "            LOG.warn(\"Query {} failed. Building its planner profile failed as well\""),
    ],
}
BACKEND = ("H8", "H9", "H10", "H15", "H17")
mode = sys.argv[1] if len(sys.argv) > 1 else ""
assert mode in ("on", "off"), __doc__
items = sys.argv[2:] or list(EDITS)
for item in items:
    assert item in EDITS, (item, sorted(EDITS))
    for path, on, off in EDITS[item]:
        s = open(path).read()
        src, dst = (off, on) if mode == "on" else (on, off)
        if dst in s:
            continue
        assert s.count(src) == 1, (item, path, src, s.count(src))
        open(path, "w").write(s.replace(src, dst))
print("H fixes", mode, " ".join(items))
