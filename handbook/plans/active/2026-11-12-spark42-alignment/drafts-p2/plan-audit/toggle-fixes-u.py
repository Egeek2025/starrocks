#!/usr/bin/env python3
"""Revert (off) or restore (on) the batch 23 fixes (audit-b23.md, batch23-views.md) for the revert-must-fail check.

Usage: toggle-fixes-u.py on|off [U1 ...]   (no item: all of them).
Frontend items (cycle.sh revert, class SparkSetOperationOrderByTest):
U1 QueryAnalyzer.analyzeOrderByClause keeps the analyzed ORDER BY item of a set operation or a parenthesized query (a
   Spark rewrite of its root, such as x / 2 -> spark_divide, was dropped and the unvisited original failed with
   "slot type shouldn't be invalid"). off: the return value is ignored again.
   Red: testTheOrderByOfASetOperationKeepsTheRewrite.
U2 SelectAnalyzer.rewriteGroupByAlias keeps the analyzed ROLLUP/CUBE/GROUPING SETS key. off: the return value is
   ignored. Red: SparkSetOperationOrderByTest.testRollupCubeAndGroupingSetsKeysKeepTheRewrite.
U3 PlanFragmentBuilder.rewriteAggDistinctFirstStageFunction rewrites every DISTINCT count/sum/array_agg of an un-split
   aggregate (native multi DISTINCT defect, default dialect too). off: a single call only.
   Red: DistinctAggGuardTest.testSparkDialectDeduplicatesSeveralDistinctCallsOfTheSinglePhase,
   testDefaultDialectDeduplicatesSeveralDistinctCallsOfTheSinglePhase,
   DistinctAggTest.testDistinctArrayAggOnConstantSubqueryColumns.
U4 View.getQueryStatement reads a Spark view from its Spark definition (approach B). off: inlineViewDef as before.
   Red: SparkViewReadBackTest.testLiteralsAndTypeofReadBackInEverySession, testFloatingKeysAreNormalizedInTheView,
   testDistinctAggregatesAndGeneratorsWithoutFrom, testNestedViews, testTheDefinitionSurvivesTheImage.
U5 ViewAnalyzer rejects a generated column name (CREATE_PERMANENT_VIEW_WITHOUT_ALIAS). off: no check.
   Red: SparkViewReadBackTest.testGeneratedAliasesAreRejected, testColumnsAndRenamedCtesAreNotGeneratedAliases.
U6 SparkFunctionRewriter#sqlOf prints the expression as Spark does (SparkErrorText). off: ExprToSql.toSql.
   Red: SparkViewReadBackTest.testErrorsPrintTheColumnAsSparkDoes.
U7 withdrawn (notes-b23 N7): the native parser drops every back quote of an identifier, so doubling one in the
   printer cannot round-trip; V8 is covered by approach B (U4), the Spark view body is read back from its Spark text.
U8 QueryAnalyzer.visitView binds the names of a Spark view body case-insensitively. off: not bound.
   Red: SparkViewReadBackTest.testTheBodyResolvesNamesWithoutCase.
The off state compiles: an assignment becomes a plain call, a condition `false && ...`, a call a comment (U5 leaves an
unused local and import, which the revert run does not check with checkstyle). Every on string is checked not to be a substring of its
off string, so a repeated on or off is skipped.
"""
import os
import sys

WT = os.path.abspath(os.path.join(os.path.dirname(__file__), *[".."] * 6))
ANALYZER = os.path.join(WT, "fe/fe-core/src/main/java/com/starrocks/sql/analyzer/QueryAnalyzer.java")
SELECT = os.path.join(WT, "fe/fe-core/src/main/java/com/starrocks/sql/analyzer/SelectAnalyzer.java")
FRAGMENT = os.path.join(WT, "fe/fe-core/src/main/java/com/starrocks/sql/plan/PlanFragmentBuilder.java")
VIEW = os.path.join(WT, "fe/fe-core/src/main/java/com/starrocks/catalog/View.java")
VIEW_ANALYZER = os.path.join(WT, "fe/fe-core/src/main/java/com/starrocks/sql/analyzer/ViewAnalyzer.java")
REWRITER = os.path.join(WT, "fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/function/"
                            "SparkFunctionRewriter.java")
PRINTER = os.path.join(WT, "fe/fe-core/src/main/java/com/starrocks/sql/formatter/AST2SQLVisitor.java")

EDITS = {
    "U1": [
        (ANALYZER, "                expression = analyzeExpression(expression, new AnalyzeState(), scope);\n",
         "                analyzeExpression(expression, new AnalyzeState(), scope); // REVERTED U1\n"),
    ],
    "U2": [
        (SELECT, "            rewrite = analyzeExpression(rewrite, analyzeState, sourceScope);\n",
         "            analyzeExpression(rewrite, analyzeState, sourceScope); // REVERTED U2\n"),
    ],
    "U3": [
        (FRAGMENT, "            if (rewriteEveryDistinctCall(aggregateExprList)) {\n",
         "            if (false && rewriteEveryDistinctCall(aggregateExprList)) { // REVERTED U3\n"),
    ],
    "U4": [
        (VIEW, "        if (sparkViewDefinition != null) {   // Spark dialect, see SparkViewDefinition\n",
         "        if (false && sparkViewDefinition != null) { // REVERTED U4\n"),
    ],
    "U5": [
        (VIEW_ANALYZER,
         "                SparkViewAliases.check(query.getQueryRelation(), SparkViewAliases.viewName(viewName, settings));\n",
         "                // REVERTED U5 SparkViewAliases.check(query.getQueryRelation(), viewName)\n"),
    ],
    "U6": [
        (REWRITER, "        return SparkErrorText.sql(expr);\n",
         "        return com.starrocks.sql.ast.expression.ExprToSql.toSql(expr); // REVERTED U6\n"),
    ],
    "U8": [
        (ANALYZER, "                if (sparkView != null && !sparkView.isCaseSensitive()) {\n",
         "                if (false && sparkView != null && !sparkView.isCaseSensitive()) { // REVERTED U8\n"),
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
print("U fixes", mode, " ".join(items))
