#!/usr/bin/env python3
"""Revert (off) or restore (on) the batch 18 changes (audit-b18.md, batch18-semantics-types.md) for the revert-must-fail
check.

Usage: toggle-fixes-q.py on|off [Q1 ...]   (no item: all of them). Q1-Q15, Q19 and Q20 are frontend (cycle.sh revert, the
class SparkB18SemanticsTest unless said otherwise), Q16-Q18 backend (cycle.sh revert-be).
Q1 the FLOAT/DOUBLE comparison (M1): x = y, x < y, ... keep the native predicate:
   testComparisonsOfNaN and testAJoinKeyStaysNative (the filter's OR) turn red.
Q2 IN, BETWEEN and the simple CASE (M1): native: testInBetweenAndSimpleCaseOfNaN turns red.
Q3 nullif and map(...)[k] (M1): the native EQ: testNullifAndMapLookupOfNaN turns red.
Q4 greatest/least of FLOAT/DOUBLE (M2/S4): array_max/array_min again: testGreatestLeastOfFloatingValues and
   testViewsKeepTheSemantics turn red.
Q5 BOOLEAN operands of + - * / % div (M4): computed natively: testBooleanArithmeticIsRejected turns red.
Q6 BOOLEAN/DATE/TIMESTAMP operands of -x, abs, negative, positive (M4): not checked: testUnaryOperandTypesAreChecked
   turns red.
Q7 CAST/TRY_CAST of DATE/TIMESTAMP to numbers and BOOLEAN (M5): the native cast: testDateAndTimestampCasts and
   testViewsKeepTheSemantics turn red.
Q8 CAST(DOUBLE AS FLOAT) of a column (M3/S1): the native cast (NULL out of range): testDoubleToFloatCast turns red.
Q9 -s of a string column (S5): (-1) * CAST(s AS DOUBLE): testUnaryMinusOfAStringKeepsTheSign turns red.
Q10 FLOAT + - *, the FLOAT negation and the ANSI pmod(FLOAT, integral) (M3/S1): the former types:
   testFloatArithmeticKeepsFloat, testViewsKeepTheSemantics
   and SparkB16LeftoversTest.testFloatingNegationKeepsTheSignAndProductsStayNative turn red.
Q11 the folded CAST(string AS integral) (S2): a bare literal typed by its value:
   testFoldedStringCastKeepsItsIntegralType turns red.
Q12 the INT date parts and the TINYINT grouping() (S7/S9): native TINYINT/SMALLINT/BIGINT: testResultTypes and
   testViewsKeepTheSemantics turn red.
Q13 the INT ranking functions (S8): BIGINT: testResultTypes turns red.
Q14 size(NULL) (S10): TINYINT: testResultTypes turns red.
Q15 EXTRACT(SECOND) / date_part('second') (S7): the INT second(x): testExtractSecondHasTheFraction turns red.
Q16 (backend) spark_greatest/spark_least: the IEEE < (NaN never wins): SparkFloatingGreatestLeastTest.* turns red.
Q17 (backend) spark_double_to_float: NULL out of range like the native cast: SparkDoubleToFloatTest.* turns red.
Q18 (backend) spark_timestamp_to_micros: the fraction is dropped: SparkDateFunctionsTest.timestampToMicros turns red.
Q19 (frontend, native optimizer) PushDownPredicateRankingWindowRule does not see through CAST(rn AS INT): the partition
   TopN of rn <= N is lost: testIntRankingColumnKeepsThePartitionTopN turns red.
Q20 (frontend, native fe-parser, second round) DateLiteral.compareLiteral through the DOUBLE again: two timestamps a
   microsecond apart are equal: DateLiteralTest.testCompareKeepsMicroseconds and
   SparkB18SemanticsTest.testTimestampLiteralsAMicrosecondApartStayApart turn red.
The off states compile: a constant before a condition, or a null result; Q11 drops the asFoldedConstant call, Q15 a
registration and a return, Q18 a term. Q4 and Q7 leave unused methods that only checkstyle notices; checkstyle runs on
the on state. Every on string is checked not to be a substring of its off string, so a repeated on or off is skipped.
"""
import os
import sys

WT = os.path.abspath(os.path.join(os.path.dirname(__file__), *[".."] * 6))
SPARK = os.path.join(WT, "fe/fe-core/src/main/java/com/starrocks/connector/parser/spark")
REWRITER = os.path.join(SPARK, "function/SparkFunctionRewriter.java")
HOOKS = os.path.join(SPARK, "SparkDialectHooks.java")
BUILDER = os.path.join(SPARK, "SparkExprBuilder.java")
DATETIME = os.path.join(SPARK, "function/SparkDateTimeFunctions.java")
BE = os.path.join(WT, "be/src/exprs")
DATE_LITERAL = os.path.join(WT, "fe/fe-parser/src/main/java/com/starrocks/sql/ast/expression/DateLiteral.java")
RANKING_RULE = os.path.join(WT, "fe/fe-core/src/main/java/com/starrocks/sql/optimizer/rule/transformation/"
                                 "PushDownPredicateRankingWindowRule.java")

EDITS = {
    "Q1": [
        (HOOKS, "        if (expr instanceof BinaryPredicate comparison && SparkSemantics.of(comparison) != null) {\n",
         "        if (false /* REVERTED Q1 */ && expr instanceof BinaryPredicate comparison\n"
         "                && SparkSemantics.of(comparison) != null) {\n"),
    ],
    "Q2": [
        (HOOKS, "                Expr floating = SparkFloatingComparisons.rewriteIn(in, bridge.rewriteContext(semantics));\n",
         "                Expr floating = null; // REVERTED Q2\n"),
        (HOOKS, "        if (expr instanceof BetweenPredicate between && SparkSemantics.of(between) != null) {\n",
         "        if (false /* REVERTED Q2 */ && expr instanceof BetweenPredicate between\n"
         "                && SparkSemantics.of(between) != null) {\n"),
        (HOOKS, "        if (expr instanceof CaseExpr caseExpr && SparkSemantics.of(caseExpr) != null) {\n",
         "        if (false /* REVERTED Q2 */ && expr instanceof CaseExpr caseExpr && SparkSemantics.of(caseExpr) != null) {\n"),
    ],
    "Q3": [
        (REWRITER, "        Expr spark = SparkFloatingComparisons.rewriteComparison(comparison, ctx);\n",
         "        Expr spark = null; // REVERTED Q3\n"),
        (REWRITER, "            Expr equal = SparkFloatingComparisons.analyzedComparison(BinaryType.EQ, ctx.copyOf(key), keys.getChild(i),\n"
                   "                    ctx);\n",
         "            BinaryPredicate equal = cmp(BinaryType.EQ, ctx.copyOf(key), keys.getChild(i)); // REVERTED Q3\n"
         "            equal.setDialectContext(semantics);\n"
         "            ctx.analyze(equal);\n"),
    ],
    "Q4": [
        (REWRITER, "        if (common.get().isFloatingPointType()) {\n"
                   "            // batch 18 (M2, S4)",
         "        if (false /* REVERTED Q4 */ && common.get().isFloatingPointType()) {\n"
         "            // batch 18 (M2, S4)"),
    ],
    "Q5": [
        (REWRITER, "        if (lt.isBoolean() || rt.isBoolean()) {\n            throw booleanArithmetic(node, left, right, ctx);\n",
         "        if (false /* REVERTED Q5 */ && (lt.isBoolean() || rt.isBoolean())) {\n"
         "            throw booleanArithmetic(node, left, right, ctx);\n"),
    ],
    "Q6": [
        (REWRITER, "        if (type != null && (type.isBoolean() || isDateOrTimestamp(type))) {\n"
                   "            throw new SemanticException(\"[DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE]",
         "        if (false /* REVERTED Q6 */ && type != null && (type.isBoolean() || isDateOrTimestamp(type))) {\n"
         "            throw new SemanticException(\"[DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE]"),
    ],
    "Q7": [
        (REWRITER, "        Expr temporal = temporalToNumber(node, ctx);\n",
         "        Expr temporal = null; // REVERTED Q7\n"),
        (REWRITER, "            if (ansiEnabled) {\n"
                   "                // batch 18 (M5): with ANSI the cast is an analysis error",
         "            if (false /* REVERTED Q7 */ && ansiEnabled) {\n"
         "                // batch 18 (M5): with ANSI the cast is an analysis error"),
    ],
    "Q8": [
        (REWRITER, "        Expr narrowed = doubleToFloat(node, ctx);\n",
         "        Expr narrowed = null; // REVERTED Q8\n"),
    ],
    "Q9": [
        (REWRITER, "        if (operand.getType().isStringType() && !operand.isConstant()) {\n"
                   "            // batch 18 (S5)",
         "        if (false /* REVERTED Q9 */ && operand.getType().isStringType() && !operand.isConstant()) {\n"
         "            // batch 18 (S5)"),
    ],
    "Q10": [
        (REWRITER, "        if (isSparkFloatArithmetic(lt, rt, ctx.semantics().ansi())) {\n"
                   "            return rewriteFloatArithmetic(node, left, right, ctx);\n",
         "        if (false /* REVERTED Q10 */ && isSparkFloatArithmetic(lt, rt, ctx.semantics().ansi())) {\n"
         "            return rewriteFloatArithmetic(node, left, right, ctx);\n"),
        (REWRITER, "        if (operand.getType().isFloat()) {\n"
                   "            // batch 18 (M3/S1): the negation of a FLOAT",
         "        if (false /* REVERTED Q10 */ && operand.getType().isFloat()) {\n"
         "            // batch 18 (M3/S1): the negation of a FLOAT"),
        (REWRITER, "            boolean ansiIntegral = ansi && (isIntegral(left) || isIntegral(right));\n",
         "            boolean ansiIntegral = false /* REVERTED Q10 */ && ansi && (isIntegral(left) || isIntegral(right));\n"),
        (REWRITER, "        if (!negative || operand.getType() == null || !operand.getType().isFloat()) {\n",
         "        if (true /* REVERTED Q10 */ || !negative || operand.getType() == null || !operand.getType().isFloat()) {\n"),
    ],
    "Q11": [
        (BUILDER, "        return new IntLiteral(number.longValue(), targetType).asFoldedConstant();\n",
         "        return new IntLiteral(number.longValue(), targetType); // REVERTED Q11\n"),
    ],
    "Q12": [
        (HOOKS, "            Expr typed = SparkResultTypes.castFunction(call, bridge.rewriteContext(SparkSemantics.of(call)));\n",
         "            Expr typed = null; // REVERTED Q12\n"),
    ],
    "Q13": [
        (HOOKS, "            Expr typed = SparkResultTypes.castAnalytic(analytic,\n"
                "                    bridge.rewriteContext(analytic.getFnCall().getSparkSemantics()));\n",
         "            Expr typed = null; // REVERTED Q13\n"),
    ],
    "Q14": [
        (REWRITER, "                return replace(node, \"ifnull\", Lists.newArrayList(args.get(0), new IntLiteral(-1, IntegerType.INT)));\n",
         "                return replace(node, \"ifnull\", Lists.newArrayList(args.get(0), lit(-1))); // REVERTED Q14\n"),
    ],
    "Q15": [
        (BUILDER, "        if (field.equals(\"second\")) {\n            // batch 18 (S7)",
         "        if (false /* REVERTED Q15 */ && field.equals(\"second\")) {\n            // batch 18 (S7)"),
        (DATETIME, "        registerDateParts();\n",
         "        // REVERTED Q15 registerDateParts();\n"),
    ],
    "Q16": [
        (BE + "/spark_math_functions.cpp",
         "    if (x == y) {\n        return 0;\n    }\n    const bool x_nan = std::isnan(x);\n",
         "    if (x == y || true /* REVERTED Q16 */) {\n        return x < y ? -1 : (y < x ? 1 : 0);\n    }\n"
         "    const bool x_nan = std::isnan(x);\n"),
    ],
    "Q17": [
        (BE + "/spark_math_functions.cpp",
         "        builder.append(static_cast<float>(values.value(row)));\n",
         "        const double narrowed = values.value(row); // REVERTED Q17\n"
         "        if (std::abs(narrowed) > std::numeric_limits<float>::max()) {\n"
         "            builder.append_null();\n"
         "            continue;\n"
         "        }\n"
         "        builder.append(static_cast<float>(narrowed));\n"),
    ],
    "Q18": [
        (BE + "/spark_date_functions.cpp",
         "        builder.append(seconds * 1000000 + microsecond);\n",
         "        builder.append(seconds * 1000000 + 0 * microsecond); // REVERTED Q18\n"),
    ],
    "Q19": [
        (RANKING_RULE, "        return operand instanceof CastOperator && operand.getType().isInt()\n",
         "        return false /* REVERTED Q19 */ && operand instanceof CastOperator && operand.getType().isInt()\n"),
    ],
    "Q20": [
        (DATE_LITERAL, "        if (expr instanceof DateLiteral other) {\n",
         "        if (false /* REVERTED Q20 */ && expr instanceof DateLiteral other) {\n"),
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
print("Q fixes", mode, " ".join(items))
