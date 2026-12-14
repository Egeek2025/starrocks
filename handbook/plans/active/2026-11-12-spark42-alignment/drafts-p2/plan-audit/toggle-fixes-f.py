#!/usr/bin/env python3
"""Revert (off) or restore (on) the batch 7 fixes (audit-b7-fixes.md) for the revert-must-fail check.

Usage: toggle-fixes-f.py on|off [F1|F2|F3|F4|F5|F6|F7 ...]   (no item: all of them)
F1 (R1): a Spark typeof whose argument has an aggregate is replaced by if(count(*) IS NULL, '<type>', '<type>')
before its visit (SparkTypeOf, called from SparkDialectHooks.beforeVisit). Off takes the call out, so the native
visit folds the argument away again and select typeof(count(*)) from t is no aggregation:
SparkTypeofAggregateTest#testTypeofOfAnAggregateWithoutGroupByIsAGlobalAggregation and
#testTheArgumentOfTypeofIsNotEvaluated turn red.
F2 (R2): the query of a CREATE MATERIALIZED VIEW that a Spark session hands to the StarRocks parser is parsed again
by the Spark parser (SparkMaterializedViews.adoptSparkQueries; called from SparkDialect.parse until 20ffdcb772c, now
only by the tests that build the statements of that build). Off returns the StarRocks statements as they are: SparkMaterializedViewDialectTest#testSparkSessionAnalyzesTheQueryInTheSparkDialect,
#testAnsiMaterializedViewStaysAnsiInALegacyRefresh and #testTheOptionsKeepTheStarRocksSyntax turn red.
F3 (R2): such a materialized view keeps the StarRocks SQL of its analyzed query as the original definition as well
(SparkDialectHooks.freezeMaterializedViewDefinition, called from MaterializedViewAnalyzer). Off keeps the Spark text:
SparkMaterializedViewDialectTest#testSparkSessionAnalyzesTheQueryInTheSparkDialect turns red (original definition).
F4 (R3): a call with a pinned return type is printed as CAST(CAST(f(args) AS T) AS T) with the argument types of the
first analysis (SparkPinnedReturnTypes.print, called from AST2StringVisitor.visitFunctionCall). Off prints it as
before: SparkPinnedReturnTypeViewTest#testLegacyViewKeepsThePinnedTypes and #testAnsiViewKeepsThePinnedTypes turn red
(no marker in the definition, a wildcard DECIMAL and a TINYINT spark_cast_integral when the view is read).
F5 (R3): the analysis of that marker pins the type on the call again (SparkPinnedReturnTypes.restore, called from
ExpressionAnalyzer.visitCastExpr). Off leaves the call as the StarRocks resolution types it: the same two
SparkPinnedReturnTypeViewTest cases turn red (the column types are right, the calls are not).
F6 (R4, backend): spark_string_to_decimal and the Spark DECIMAL + - * / raise a named error for an unresolved
DECIMAL return type (check_spark_decimal_return_type in be/src/exprs/spark_decimal_cast.h). Off takes the two
calls out: SparkAnsiStringCastTest.stringToDecimalWithAnUnresolvedReturnTypeRaises turns red (be-ut; the
function returns a column of scale -1, and the ANSI row raises CAST_INVALID_INPUT instead of the named error).
F7 (R3): the casts of the first shape of a Spark DECIMAL + - * (spark_decimal_check) are explicit, so a stored
definition keeps them (SparkFunctionRewriter.storedCastTo). Off makes them implicit again:
SparkPinnedReturnTypeViewTest#testLegacyViewKeepsThePinnedTypes and #testAnsiViewKeepsThePinnedTypes turn red (the
view column m = v * w reads back as decimal(12,2), Spark's type is decimal(13,2)).
Every off state compiles: F1, F2 and F5 replace a call by null, the statements or a comment, F3 empties a void
method, F4 turns the gate into if (false), F6 comments out two RETURN_IF_ERROR lines, F7 one setImplicit call.
The A, C and E rounds have their own scripts.
"""
import os
import sys

WT = os.path.abspath(os.path.join(os.path.dirname(__file__), *[".."] * 6))
J = os.path.join(WT, "fe/fe-core/src/main/java/com/starrocks")
SP = J + "/connector/parser/spark"
BE = os.path.join(WT, "be/src/exprs")
EDITS = {
    "F1": [
        (SP + "/SparkDialectHooks.java",
         "            Expr typeOf = SparkTypeOf.keepAggregation(call, bridge);",
         "            Expr typeOf = null; // REVERTED SparkTypeOf.keepAggregation(call, bridge);"),
    ],
    "F2": [
        # batch 15: since 20ffdcb772c (2026-11-30) SparkDialect.parse no longer downgrades a definition, so it does not
        # call adoptSparkQueries; the tests build the statements of the earlier build through it, and off skips the
        # Spark parse of the query inside it
        (SP + "/SparkMaterializedViews.java",
         "                adoptSparkQuery(sql, createMv, semantics, sessionVariable);",
         "                createMv.getQueryStatement(); // REVERTED F2 adoptSparkQuery(createMv)"),
    ],
    "F3": [
        (SP + "/SparkDialectHooks.java",
         "        statement.setOriginalViewDefineSql(statement.getInlineViewDef());",
         "        // REVERTED statement.setOriginalViewDefineSql(statement.getInlineViewDef());"),
    ],
    "F4": [
        (J + "/sql/formatter/AST2StringVisitor.java",
         "        if (node.getSparkPinnedReturnType() != null) {   // Spark dialect, see SparkDialectHooks",
         "        if (false /* REVERTED node.getSparkPinnedReturnType() != null */) {   // Spark dialect"),
    ],
    "F5": [
        (SP + "/SparkDialectHooks.java",
         "        SparkPinnedReturnTypes.restore(outer, castType);",
         "        // REVERTED SparkPinnedReturnTypes.restore(outer, castType);"),
    ],
    "F6": [
        (BE + "/spark_string_functions.cpp",
         '    RETURN_IF_ERROR(check_spark_decimal_return_type(context, "spark_string_to_decimal"));',
         '    // REVERTED RETURN_IF_ERROR(check_spark_decimal_return_type(context, "spark_string_to_decimal"));'),
        (BE + "/spark_math_functions.cpp",
         '    RETURN_IF_ERROR(check_spark_decimal_return_type(context, "spark_decimal_arithmetic"));',
         '    // REVERTED RETURN_IF_ERROR(check_spark_decimal_return_type(context, "spark_decimal_arithmetic"));'),
    ],
    "F7": [
        (SP + "/function/SparkFunctionRewriter.java",
         "        casted.setImplicit(false);\n        ctx.analyze(casted);\n        return casted;\n    }\n\n    private static boolean containsSubquery",
         "        // REVERTED casted.setImplicit(false);\n        ctx.analyze(casted);\n        return casted;\n    }\n\n"
         "    private static boolean containsSubquery"),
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
print("F fixes", mode, " ".join(items))
