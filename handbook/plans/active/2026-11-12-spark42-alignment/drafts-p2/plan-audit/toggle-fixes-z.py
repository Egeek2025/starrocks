#!/usr/bin/env python3
"""Revert (off) or restore (on) the batch 27 fixes (audit-b27.md section 1.5, batch27-clause-params-coverage.md) for
the revert-must-fail check.

Usage: toggle-fixes-z.py on|off [Z1 ...]   (no item: all of them).
Frontend items only (cycle.sh revert), red tests all in SparkB27ClauseParamsTest:
Z1 SparkRelationBuilder#sampleLimit: TABLESAMPLE (n ROWS) is checked like a LIMIT. off: any integer literal, -1 is
   the StarRocks "no limit". Red: #testTableSampleRowsIsCheckedLikeALimit.
Z2 SparkRelationBuilder#notAnOrdinal: a BIGINT/SMALLINT/TINYINT literal in ORDER BY / GROUP BY is a constant. off: a
   position. Red: #testIntegerLiteralOfAnotherTypeIsNotAPosition.
Z3 SparkExprBuilder#buildFrame: a ROWS frame offset must be an INT literal. off: 1L PRECEDING runs.
   Red: #testRowsFrameOffsetMustBeAnInt.
Z4 SparkExprBuilder#unitToUnitParts: the fields after the first of INTERVAL 'x' a TO b have Spark's ranges. off:
   '1-13' YEAR TO MONTH runs. Red: #testUnitToUnitIntervalFieldsHaveSparkRanges.
Z5 SparkExprBuilder#castTargetType: CAST to CHAR(n)/VARCHAR(n) is a cast to STRING. off: the CHAR(n)/VARCHAR(n)
   type. Red: #testCastToCharOrVarcharIsACastToString.
Z6 SparkExprBuilder#decimalType: DECIMAL(0, s) is unsupported. off: widened to DECIMAL(1, 0).
   Red: #testDecimalOfPrecisionZeroIsUnsupported.
Z7 SparkStatementBuilder#bucketCount: 0 < INTO n BUCKETS <= 100000. off: any int. Red:
   #testBucketCountIsCheckedAsSparkDoes.
Batch 27 additions (audit-b27.md section 7, the human decisions of batch27-clause-params-coverage.md section 6):
Z8 SparkRelationBuilder#groupingPosition: an INT literal in ROLLUP/CUBE/GROUPING SETS is a select item. off: a
   constant. Red: #testPositionsInGroupingAnalyticsAreSelectItems.
Z9 SparkExprBuilder#decimalType: DECIMAL precision above 38 is DECIMAL_PRECISION_EXCEEDS_MAX_PRECISION. off: a
   DECIMAL256. Red: #testDecimalPrecisionAboveThirtyEightIsSparkError.
Z10 SparkRelationBuilder#visitQuery: DISTRIBUTE BY and subquery SORT BY / CLUSTER BY are analyzed and discarded
   (SparkDroppedClauses). off: not kept. Red: #testDroppedOrganizationIsResolved.
Z11 SparkRelationBuilder#repartitionHintColumns: REPARTITION/COALESCE/REPARTITION_BY_RANGE/REBALANCE parameters. off:
   ignored. Red: #testRepartitionHintParametersAreChecked.
Z12 SparkExprBuilder#checkWindowOrdered: Spark's window functions need ORDER BY. off: unordered window runs. Red:
   #testWindowFunctionsNeedAnOrderedWindow.
Z13 SparkConfMapper#set: a semantic key at another value than its default is unsupported. off: ignored. Red:
   #testSemanticConfigurationKeysOutsideTheDefaultAreUnsupported.
The off state compiles. Every on string is checked not to be a substring of its off string, so a repeated on or off
is skipped.
"""
import os
import sys

WT = os.path.abspath(os.path.join(os.path.dirname(__file__), *[".."] * 6))
SPARK = "fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/"
REL = os.path.join(WT, SPARK + "SparkRelationBuilder.java")
EXPR = os.path.join(WT, SPARK + "SparkExprBuilder.java")
STMT = os.path.join(WT, SPARK + "SparkStatementBuilder.java")
CONF = os.path.join(WT, "fe/fe-core/src/main/java/com/starrocks/qe/SparkConfMapper.java")

EDITS = {
    "Z1": [
        (REL, 'limitLikeValue(rows.expression(), "TABLESAMPLE", "limit")',
         '((LiteralExpr) root.visit(rows.expression(), Expr.class)).getLongValue() /* REVERTED Z1 */'),
    ],
    "Z2": [
        (REL, "        if (expr instanceof IntLiteral && !expr.getType().isInt()) {\n",
         "        if (false && expr instanceof IntLiteral && !expr.getType().isInt()) { // REVERTED Z2\n"),
    ],
    "Z3": [
        (EXPR, "        if (type == AnalyticWindow.Type.ROWS) {\n",
         "        if (false && type == AnalyticWindow.Type.ROWS) { // REVERTED Z3\n"),
    ],
    "Z4": [
        (EXPR, "        checkIntervalFields(matcher, units, first, last, text, errorCtx);\n",
         "        // checkIntervalFields(matcher, units, first, last, text, errorCtx); REVERTED Z4\n"),
    ],
    "Z5": [
        (EXPR, "        return charVarcharAsString(toType(ctx));\n",
         "        return toType(ctx); // REVERTED Z5\n"),
    ],
    "Z6": [
        (EXPR, "        if (precision == 0) {\n",
         "        if (false && precision == 0) { // REVERTED Z6\n"),
    ],
    "Z7": [
        (STMT, "        if (buckets <= 0 || buckets > MAX_BUCKETS) {\n",
         "        if (false && (buckets <= 0 || buckets > MAX_BUCKETS)) { // REVERTED Z7\n"),
    ],
    "Z8": [
        (REL, "        if (!(expr instanceof IntLiteral) || !expr.getType().isInt()) {\n",
         "        if (true) { // REVERTED Z8\n"),
    ],
    "Z9": [
        (EXPR, "        if (precision > MAX_DECIMAL_PRECISION) {\n",
         "        if (false && precision > MAX_DECIMAL_PRECISION) { // REVERTED Z9\n"),
    ],
    "Z10": [
        (REL, "                SparkDroppedClauses.attach((SelectRelation) relation, dropped);\n",
         "                // SparkDroppedClauses.attach((SelectRelation) relation, dropped); REVERTED Z10\n"),
    ],
    "Z11": [
        (REL, "        List<Expr> hintColumns = repartitionHintColumns(select.hints);\n",
         "        List<Expr> hintColumns = new ArrayList<>(); // REVERTED Z11\n"),
    ],
    "Z12": [
        (EXPR, "        if (ctx.windowSpec() != null && ORDERED_WINDOW_FUNCTIONS.contains(name)) {\n",
         "        if (false && ctx.windowSpec() != null && ORDERED_WINDOW_FUNCTIONS.contains(name)) { // REVERTED Z12\n"),
    ],
    "Z13": [
        (CONF, "        if (semanticDefault != null) {\n",
         "        if (false && semanticDefault != null) { // REVERTED Z13\n"),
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
print("Z fixes", mode, " ".join(items))
