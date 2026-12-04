#!/usr/bin/env python3
"""Revert (off) or restore (on) the batch 8 fixes (audit-b8-closure.md) for the revert-must-fail check.

Usage: toggle-fixes-g.py on|off [G1|G2|G3|G4|G5|G6 ...]   (no item: all of them)
G1 (R1): every conversion the Spark dialect writes (SparkExprs.cast, and with it castTo, pmodCast, the ceil/floor
BIGINT widening, the DATE/DATETIME casts of date_add, date, trunc, timestamp_seconds, ...) is an explicit cast, so a
view stores it. Off makes it implicit again: SparkViewStoredTypeTest#testLegacyViewKeepsTheTypesOfTheImplicitCasts
and #testAnsiViewKeepsTheTypesOfTheImplicitCasts turn red (v % 3 reads back as a DOUBLE spark_remainder, ceil(i) as
an INT, date_add(d, 1) as a DATETIME), and so do #testLegacyViewHasTheSparkTypesOfTheExpectedFile and
#testAnsiView... (e5, whose Spark cast is a SparkExprs.cast as well).
G2 (R1): round(DECIMAL, d) is cast to Spark's result type (SparkFunctionRewriter.castDecimalRound, called from
SparkDialectHooks.afterVisit). Off keeps the native DECIMAL128(38, d): SparkViewStoredTypeTest
#testDecimalRoundAndNegationHaveTheSparkTypeInADirectQuery and the two expected file cases turn red (e5).
G3 (R1): -DECIMAL keeps the operand type (negative(), in SparkFunctionRewriter.rewriteUnaryMinus). Off keeps the
native (-1) * v: the same three cases turn red (e8 is decimal(16,2)).
G4 (R2): a synchronous materialized view in a Spark session raises (SparkMaterializedViews.adoptSparkQueries). Off
keeps the StarRocks statement: SparkMaterializedViewDialectTest#testSparkSessionRejectsASynchronousMaterializedView
turns red.
G5 (R2): refresh_mode incremental or auto raises. Off keeps the StarRocks query, as batch 7 did:
SparkMaterializedViewDialectTest#testSparkSessionRejectsAnIncrementalRefresh turns red.
G6 (R2): a query the Spark parser cannot read raises. Off keeps the StarRocks query, as batch 7 did:
SparkMaterializedViewDialectTest#testSparkSessionRejectsAQueryTheSparkParserCannotRead turns red.
Every off state compiles: G1 comments out one setImplicit call, G2 replaces a call by null, G3 turns a condition
into false, G4 comments out a throw, G5 and G6 replace a throw by a return. The A, C, E and F rounds have their own
scripts.
"""
import os
import sys

WT = os.path.abspath(os.path.join(os.path.dirname(__file__), *[".."] * 6))
J = os.path.join(WT, "fe/fe-core/src/main/java/com/starrocks")
SP = J + "/connector/parser/spark"
EDITS = {
    "G1": [
        (SP + "/function/SparkExprs.java",
         "        cast.setImplicit(false);   // batch 8, R1: stored in a view definition",
         "        // REVERTED cast.setImplicit(false);   // batch 8, R1: stored in a view definition"),
    ],
    "G2": [
        (SP + "/SparkDialectHooks.java",
         "            Expr round = SparkFunctionRewriter.castDecimalRound(call, bridge.rewriteContext(call.getSparkSemantics()));",
         "            Expr round = null; // REVERTED SparkFunctionRewriter.castDecimalRound(call, ...);"),
    ],
    "G3": [
        (SP + "/function/SparkFunctionRewriter.java",
         "        if (operand.getType().isDecimalV3() && !operand.getType().isDecimal256()) {\n"
         "            // Spark's UnaryMinus keeps the DECIMAL type",
         "        if (false /* REVERTED operand.getType().isDecimalV3() */) {\n"
         "            // Spark's UnaryMinus keeps the DECIMAL type"),
    ],
    "G4": [
        (SP + "/SparkMaterializedViews.java",
         "                throw new SemanticException(SYNC_MV_MESSAGE);",
         "                continue; // REVERTED throw new SemanticException(SYNC_MV_MESSAGE);"),
    ],
    "G5": [
        (SP + "/SparkMaterializedViews.java",
         "            throw new SemanticException(INCREMENTAL_MV_MESSAGE, mode);",
         "            return; // REVERTED throw new SemanticException(INCREMENTAL_MV_MESSAGE, mode);"),
    ],
    "G6": [
        (SP + "/SparkMaterializedViews.java",
         "            throw new SemanticException(UNPARSED_QUERY_MESSAGE, e.getMessage());",
         "            return; // REVERTED throw new SemanticException(UNPARSED_QUERY_MESSAGE, e.getMessage());"),
    ],
}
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
print("G fixes", mode, " ".join(items))
