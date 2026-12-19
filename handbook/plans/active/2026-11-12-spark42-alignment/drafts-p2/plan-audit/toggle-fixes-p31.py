#!/usr/bin/env python3
"""Revert (off) or restore (on) the batch 31 fixes (audit-b31-fix1.md) for the revert-must-fail check. Items P31-<n>.

Usage: toggle-fixes-p31.py on|off [P31-1 ...]   (no item: all of them).
P31-1 (FE) the cast aliases of Spark's FunctionRegistry (float(x), bigint(x), decimal(x) ...) are CAST
    (SparkExprBuilder#visitFunctionCall, #castAliasType), named like their argument (SparkOutputNaming#isCastAlias,
    also SparkRelationBuilder#generatesAlias). off: they are unknown functions (UNRESOLVED_ROUTINE). Red:
    SparkB31BlockedStatementsTest#castAliasIsTheCast, #decimalAliasIsDecimalTenZero, #castAliasIsNamedLikeItsArgument,
    #castAliasOfAColumnIsNotAGeneratedAliasOfAView, #castAliasInValuesOfAView.
P31-2 (FE) a TIMESTAMP literal with a zone after the seconds is that instant in the session zone, TIMESTAMP_NTZ drops
    the zone (SparkExprBuilder#parseTimestamp). off: the strict parser only (an invalid literal, or the offset read as
    UTC). Red: SparkB31BlockedStatementsTest#timestampLiteralWithAZone,
    #timestampLiteralWithAZoneFollowsTheSessionZone, #viewOverTimestampsWithZones.
P31-3 (FE) USING json / USING csv of a table in the StarRocks catalog are ignored like USING parquet
    (SparkStatementBuilder#fileFormat). off: unsupported. Red: SparkB31BlockedStatementsTest#usingJsonOrCsvIsANativeTable.
P31-4 (FE) the table valued function range() (SparkRelationBuilder#buildRange, Q2). off: unsupported. Red:
    SparkB31QueryFixesTest#rangeIsOneBigintColumnNamedId, #rangeAliasRenamesTheColumn, #rangeArgumentErrors.
P31-5 (FE) NATURAL JOIN as a USING join on the common columns (SparkRelationBuilder#buildJoin,
    SparkNaturalJoin#resolve from QueryAnalyzer#visitJoin, Q2). off: unsupported. Red:
    SparkB31QueryFixesTest#naturalJoinUsesTheCommonColumnsAsWritten, #naturalSemiAntiAndCrossJoinAreErrors,
    #naturalJoinWithoutACommonColumnIsACrossProduct.
P31-6 (FE) spark_cte_precedence_policy / spark.sql.legacy.ctePrecedencePolicy decides the check of nested CTE names
    (SparkRelationBuilder#raisesOnNestedCteNames). off: the version decides (EXCEPTION in 3.5, CORRECTED in 4.2). Red:
    SparkB31QueryFixesTest#ctePrecedencePolicyExceptionAndCorrected.
P31-7 (FE) spark.sql.analyzer.lowerEmptyGroupingSetToGlobalAggregate.enabled=false is refused (SparkConfMapper
    SEMANTIC_DEFAULTS). off: an unknown key, ignored. Red: SparkB31QueryFixesTest#groupingSetGrandTotalKillSwitchIsRefused.
P31-8 (FE) an IN/NOT IN/EXISTS subquery in the ON condition of an outer or anti join that refers to the kept side
    is rejected (SparkJoinConditionSubqueries, from QueryAnalyzer#visitJoin, Q-B). off: accepted (wrong rows). Red:
    SparkB31Fix3Test#subqueryOnTheKeptSideOfAnOuterJoinIsRejected.
P31-9 (FE) EXISTS of an aggregate without GROUP BY/HAVING/LIMIT 0/OFFSET is TRUE after analysis
    (SparkDialectHooks#existsOfOneRow, Q-C). off: the semi join. Red: SparkB31Fix3Test#existsOfAnAggregateWithoutGroupByIsTrue.
P31-10 (FE) commutative grouping set expressions are unified (SparkGroupingClauses#unifyCommutative). off: as written.
    Red: SparkB31Fix3Test#groupingSetsCompareCommutativeExpressionsAsSpark.
P31-11 (FE) GROUPING SETS of empty sets: MISSING_AGGREGATION/MISSING_GROUP_BY (SparkGroupingClauses
    #checkEmptyGroupingSets) and grouping_id() in HAVING/ORDER BY UNSUPPORTED_GROUPING_EXPRESSION
    (SparkExprBuilder#groupingCall). off: accepted. Red: SparkB31Fix3Test#emptyGroupingSetsRejectAColumnOutsideAnAggregate,
    #groupingIdOfNoColumnIsRejectedInHavingAndOrderBy.
P31-12 (FE) FILTER (WHERE non-boolean) of an aggregate is an error (SparkFilterCaseExpr, SparkDialectHooks#afterVisit).
    off: cast to BOOLEAN. Red: SparkB31Fix3Test#aggregateFilterMustBeBoolean.
P31-13 (FE) an outer/semi/anti join without a condition is ON TRUE (SparkRelationBuilder#buildJoin). off: "Join condition
    is missing". Red: SparkB31Fix3Test#joinWithoutAConditionIsOnTrue.
P31-14 (FE) grouping__id is grouping_id() under ROLLUP/CUBE/GROUPING SETS (SparkExprBuilder#visitColumnReference).
    off: a column. Red: SparkB31Fix3Test#groupingDoubleUnderscoreIdIsGroupingId.
P31-15 (FE) GROUP BY ALL (SparkGroupByAll, from SelectAnalyzer#analyze). off: a GROUP BY of the column all. Red:
    SparkB31Fix4Test#groupByAllGroupsByTheExpressionsWithoutAnAggregate, #groupByAllWithoutAGroupingExpressionIsAGlobalAggregate,
    #groupByAllMixingAnAggregateAndAColumnIsAnError.
P31-16 (FE) a numeric HAVING condition is cast to BOOLEAN (SparkRelationBuilder#havingCondition). off: an error. Red:
    SparkB31Fix4Test#numericHavingKeepsTheNonZeroGroups.
P31-17 (FE) a self join without aliases gets a generated alias on the right (SparkRelationBuilder#buildJoin). off: "Not
    unique table/alias". Red: SparkB31Fix4Test#selfJoinWithoutAliases.
P31-18 (FE) a set operation operand with its own WITH is wrapped in SELECT * (SparkRelationBuilder#visitSetOperation).
    off: "Unknown table". Red: SparkB31Fix4Test#withOfASetOperationOperand.
P31-19 (FE) an unaliased VALUES in FROM gets a generated alias (SparkRelationBuilder#visitInlineTableDefault2). off: a
    struct column of it cannot be named. Red: SparkB31Fix4Test#structColumnOfAnUnaliasedValues.
P31-20 (FE) HAVING/ORDER BY col1.a reads a struct alias when no column has the path; ORDER BY col1[i] reads an array or
    map column when the alias is none (SparkClauseNames). off: "cannot be resolved" / "cannot subscript". Red:
    SparkB31Fix4Test#aliasOfAStructTypeInHavingAndOrderBy, #subscriptReadsTheColumnWhenTheAliasIsNoArray.
P31-21 (FE) ORDER BY of a struct path of a grouped column becomes a field access (SparkClauseNames). off: the planner
    raises "Column 't.col1.a' cannot be resolved". Red: SparkB31Fix4Test#subfieldOfAGroupedStructColumnInOrderBy.
P31-22 (FE) FILTER of an aggregate over a window: CASE form in 4.2, the Spark 3.5 error in 3.5
    (SparkExprBuilder#windowFilterAsCase). off: "<agg>_if not supported with OVER clause". Red:
    SparkB31Fix4Test#filterOfAWindowAggregate.
P31-23 (FE) spark.sql.prioritizeOrdinalResolutionInSort.enabled=false is refused (SparkConfMapper SEMANTIC_DEFAULTS).
    off: accepted and ignored. Red: SparkB31Fix4Test#ordinalResolutionAfterSortColumnsIsRefused.
P31-24 (FE) NATURAL JOIN matches names ignoring case in 4.2 (SparkNaturalJoin#resolve; caseSensitive=false). off:
    names compared as written in both versions. Red: SparkB31Fix4Test#naturalJoinNamesFollowTheVersion.
P31-25 (FE) a comparison or IN list whose operands have no Spark common type is BINARY_OP_DIFF_TYPES / DATA_DIFF_TYPES
    (SparkExpressionAnalysis#analyzeComparison, #analyzeInPredicate, fix5). off: StarRocks casts one side. Red:
    SparkB31Fix5Test#comparisonWithoutACommonTypeIsBinaryOpDiffTypes, #inWithoutACommonTypeIsDataDiffTypes.
P31-26 (FE) BINARY constants compare through hex() (SparkExpressionAnalysis, the VARBINARY constant fold is wrong).
    off: the plain comparison. Red: SparkB31Fix5Test#binaryConstantsCompareTheirBytes.
P31-27 (FE) the implicit string conversion of CASE/IF/coalesce/IN/array/map writes a BOOLEAN/DOUBLE/FLOAT as Spark
    (SparkExpressionAnalysis#sparkCast). off: the StarRocks cast. Red:
    SparkB31Fix5Test#implicitStringConversionWritesTheSparkString.
P31-28 (FE) hour/minute/second of a string read the Spark TIMESTAMP (SparkExpressionAnalysis#analyzeFunctionArguments).
    off: the native function. Red: SparkB31Fix5Test#hourMinuteSecondOfAStringReadATimestamp.
P31-29 (FE) the Spark wider type of a set operation column and of an IN subquery, with the Spark cast of the operand
    (SparkSetOperations from QueryAnalyzer#analyzeSetOperation, SparkExpressionAnalysis#analyzeInSubquery; item K).
    off: the StarRocks types and casts. Red: SparkB31Fix5Test#setOperationColumnsTakeTheSparkWiderType,
    #setOperationOfASelectStarKeepsTheSourceTypes, #inSubqueryComparesAtTheWiderType.
P31-30 (FE) value +/- INTERVAL rejects a number or BOOLEAN, and a DATE plus days/weeks/months/years is a DATE
    (SparkDialectHooks#beforeVisit). off: NULL / a DATETIME. Red:
    SparkB31Fix5Test#intervalArithmeticTakesADateOrATimestamp, #dateKeepsItsTypeWithAnIntervalOfDays.
P31-31 (FE) unary plus of a DATE/TIMESTAMP/BOOLEAN/BINARY literal or a constructor is the Spark positive() check
    (SparkExprBuilder#unaryPlus). off: the sign is dropped. Red: SparkB31Fix5Test#unaryPlusOfANonNumericLiteralIsRejected.
P31-32 (FE) the string of a TIMESTAMP drops the trailing zeros of the fraction (SparkExpressionAnalysis#timestampString,
    SparkFunctionRewriter). off: six digits. Red: SparkB31Fix5Test#timestampStringDropsTheTrailingZerosOfTheFraction.
P31-33 (FE) the default pad of lpad/rpad of a BINARY is 0x00 (SparkFunctionRewriter#rewriteDefaultPad). off: a space.
    Red: SparkB31Fix5Test#defaultPadOfABinaryIsAZeroByte.
P31-34 (FE) unhex/to_binary(hex) read an odd number of digits, unhex of an invalid digit is NULL, to_binary('', base64)
    is empty (SparkStringFunctions). off: native. Red: SparkB31Fix5Test#unhexAndToBinaryReadAnOddNumberOfDigits.
P31-35 (FE) ascii is the code point of the first character (SparkStringFunctions#sparkAscii). off: the first byte. Red:
    SparkB31Fix5Test#asciiIsTheCodePointOfTheFirstCharacter.
P31-36 (FE) timestamp_seconds and the one argument to_timestamp/try_to_timestamp of a number are seconds since the
    epoch with the fraction (SparkFunctionRewriter#rewriteSecondsMarker). off: a number is rejected. Red:
    SparkB31Fix5Test#numberIsSecondsSinceTheEpoch.
P31-37 (FE) array_join writes the Spark string of its elements (SparkCollectionFunctions#sparkStringElements). off: the
    native string. Red: SparkB31Fix5Test#arrayJoinWritesTheSparkStringOfTheElements.
The off state compiles. Every on string is checked not to be a substring of its off string, so a repeated on or off is
skipped.
"""
import os
import sys

WT = os.path.abspath(os.path.join(os.path.dirname(__file__), *[".."] * 6))
SPARK = "fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/"
BUILDER = os.path.join(WT, SPARK + "SparkExprBuilder.java")
NAMING = os.path.join(WT, SPARK + "SparkOutputNaming.java")
STATEMENT = os.path.join(WT, SPARK + "SparkStatementBuilder.java")
RELATION = os.path.join(WT, SPARK + "SparkRelationBuilder.java")
HOOKS = os.path.join(WT, SPARK + "SparkDialectHooks.java")
GROUPING = os.path.join(WT, SPARK + "SparkGroupingClauses.java")
JOINSUB = os.path.join(WT, SPARK + "SparkJoinConditionSubqueries.java")
GROUPBYALL = os.path.join(WT, SPARK + "SparkGroupByAll.java")
NATURALJOIN = os.path.join(WT, SPARK + "SparkNaturalJoin.java")
CLAUSENAMES = os.path.join(WT, SPARK + "SparkClauseNames.java")
CONF = os.path.join(WT, "fe/fe-core/src/main/java/com/starrocks/qe/SparkConfMapper.java")
ANALYSIS = os.path.join(WT, SPARK + "SparkExpressionAnalysis.java")
SETOPS = os.path.join(WT, "fe/fe-core/src/main/java/com/starrocks/sql/analyzer/QueryAnalyzer.java")
REWRITER = os.path.join(WT, SPARK + "function/SparkFunctionRewriter.java")
STRINGS = os.path.join(WT, SPARK + "function/SparkStringFunctions.java")
COLLECTIONS = os.path.join(WT, SPARK + "function/SparkCollectionFunctions.java")

EDITS = {
    "P31-1": [
        (BUILDER, "            if (aliasType != null) {\n",
         "            if (false && aliasType != null) { // REVERTED P31-1\n"),
        (NAMING, "        return rawName != null && CAST_ALIASES.contains(rawName) && ctx.argument.size() == 1\n",
         "        return false && rawName != null && CAST_ALIASES.contains(rawName) && ctx.argument.size() == 1 // REVERTED P31-1\n"),
    ],
    "P31-2": [
        (BUILDER, "        if (!zoned.matches()) {\n",
         "        if (true || !zoned.matches()) { // REVERTED P31-2\n"),
    ],
    "P31-3": [
        (STATEMENT, "                    && (external || !NATIVE_ONLY_IGNORED_PROVIDERS.contains(provider))) {\n",
         "                    && (true || !NATIVE_ONLY_IGNORED_PROVIDERS.contains(provider))) { // REVERTED P31-3\n"),
    ],
    "P31-4": [
        (RELATION, '        if (function.funcName.getText().equalsIgnoreCase("range")) {\n',
         '        if (false && function.funcName.getText().equalsIgnoreCase("range")) { // REVERTED P31-4\n'),
    ],
    "P31-5": [
        (RELATION, "        boolean natural = ctx.NATURAL() != null;\n",
         '        if (ctx.NATURAL() != null) {\n            throw unsupported("NATURAL JOIN"); // REVERTED P31-5\n'
         "        }\n        boolean natural = false;\n"),
    ],
    "P31-6": [
        (RELATION, "        ConnectContext context = ConnectContext.get();\n",
         "        ConnectContext context = null; // REVERTED P31-6\n"),
    ],
    "P31-7": [
        # fix4: the entry is no longer the last one of the map (P31-23 follows it)
        (CONF, 'Map.entry("spark.sql.analyzer.loweremptygroupingsettoglobalaggregate.enabled", "true"),\n',
         'Map.entry("spark.sql.analyzer.loweremptygroupingsettoglobalaggregate.reverted", "true"), // REVERTED P31-7\n'),
    ],
    "P31-8": [
        (JOINSUB, "        if (on == null || !(join.getDialectContext() instanceof SparkSemantics)) {\n",
         "        if (true || on == null) { // REVERTED P31-8\n"),
    ],
    "P31-9": [
        (HOOKS, "            Expr constant = existsOfOneRow(exists);\n",
         "            Expr constant = null; // REVERTED P31-9\n"),
    ],
    "P31-10": [
        (GROUPING, "                Expr earlier = first.putIfAbsent(canonicalKey(expr), expr);\n",
         "                Expr earlier = null; // REVERTED P31-10\n"),
    ],
    "P31-11": [
        (GROUPING, "        if (!EMPTY_GROUPING_SETS.contains(relation) || relation.getOutputExpression() == null) {\n",
         "        if (true) { // REVERTED P31-11\n"),
        (BUILDER, "                if (inHavingOrOrderBy(ctx) && !SparkGroupingClauses.isSingleEmptyGroupingSet(scope.clause())) {\n",
         "                if (false && inHavingOrOrderBy(ctx)) { // REVERTED P31-11\n"),
    ],
    "P31-12": [
        (HOOKS, "        if (expr instanceof SparkFilterCaseExpr && !expr.getChild(0).getType().isBoolean()\n",
         "        if (false && expr instanceof SparkFilterCaseExpr && !expr.getChild(0).getType().isBoolean() // REVERTED P31-12\n"),
    ],
    "P31-13": [
        (RELATION, "            predicate = new BoolLiteral(true);\n",
         '            throw new ParsingException("Join condition is missing for " + type.getText() + " JOIN", pos(ctx));'
         " // REVERTED P31-13\n"),
    ],
    "P31-14": [
        (BUILDER, '        if (name.equalsIgnoreCase("grouping__id") && aggregation != null',
         '        if (false && name.equalsIgnoreCase("grouping__id") && aggregation != null /* REVERTED P31-14 */'),
    ],
    "P31-15": [
        (GROUPBYALL, "        if (!sourceScope.getRelationFields().resolveFields(all).isEmpty()) {\n",
         "        if (true) { // REVERTED P31-15\n"),
    ],
    "P31-16": [
        (RELATION, "        if (having instanceof ArithmeticExpr || having instanceof FunctionCallExpr) {\n",
         "        if (false) { // REVERTED P31-16\n"),
    ],
    "P31-17": [
        (RELATION, "        if (right instanceof TableRelation table && right.getAlias() == null\n",
         "        if (false // REVERTED P31-17\n"
         "                && right instanceof TableRelation table && right.getAlias() == null\n"),
    ],
    "P31-18": [
        (RELATION, "        if (left.hasWithClause()) {\n            left = wrapInSelectStar(left);\n",
         "        if (false) { // REVERTED P31-18\n            left = wrapInSelectStar(left);\n"),
        (RELATION, "        if (right.hasWithClause()) {\n            right = wrapInSelectStar(right);\n",
         "        if (false) { // REVERTED P31-18\n            right = wrapInSelectStar(right);\n"),
    ],
    "P31-19": [
        (RELATION, "        if (values.getAlias() == null) {\n",
         "        if (false) { // REVERTED P31-19\n"),
    ],
    "P31-20": [
        (CLAUSENAMES, "            if (index < 0 || !hasPath(outputScope.getRelationFields().getFieldByIndex(index).getType(),\n",
         "            if (true || index < 0 // REVERTED P31-20\n"
         "                    || !hasPath(outputScope.getRelationFields().getFieldByIndex(index).getType(),\n"),
        (CLAUSENAMES, "                if (column != null) {\n                    expr.setChild(0, column);\n",
         "                if (false) { // REVERTED P31-20\n                    expr.setChild(0, column);\n"),
    ],
    "P31-21": [
        (CLAUSENAMES, "                if (!orderBy || path.isEmpty() || !isGroupedColumn(field)) {\n",
         "                if (true) { // REVERTED P31-21\n"),
    ],
    "P31-22": [
        (BUILDER, "        if (ctx.windowSpec() == null || name.equals(\"lag\") || name.equals(\"lead\")) {\n",
         "        if (true) { // REVERTED P31-22\n"),
    ],
    "P31-23": [
        (CONF, 'Map.entry("spark.sql.prioritizeordinalresolutioninsort.enabled", "true"));\n',
         'Map.entry("spark.sql.prioritizeordinalresolutioninsort.reverted", "true")); // REVERTED P31-23\n'),
    ],
    "P31-24": [
        (NATURALJOIN, "        boolean ignoreCase = join.getDialectContext() instanceof SparkSemantics semantics && semantics.isV42();\n",
         "        boolean ignoreCase = false; // REVERTED P31-24\n"),
    ],
    "P31-25": [
        (ANALYSIS, "        if (sparkMismatch) {\n", "        if (false) { // REVERTED P31-25\n"),
        (ANALYSIS, "                if (incompatible(family(types.get(0)), family(types.get(i)), true, semantics.ansi())) {\n",
         "                if (false) { // REVERTED P31-25 in\n"),
    ],
    "P31-26": [
        (ANALYSIS, "            if (common.get().isBinaryType() && allConstant(node)) {\n",
         "            if (false) { // REVERTED P31-26\n"),
        (ANALYSIS, "        boolean hex = common.get().isBinaryType() && allConstant(node);\n",
         "        boolean hex = false; // REVERTED P31-26\n"),
    ],
    "P31-27": [
        (ANALYSIS, "            if (function != null) {\n                List<Expr> args = Lists.newArrayList(child);\n",
         "            if (false) { // REVERTED P31-27\n                List<Expr> args = Lists.newArrayList(child);\n"),
    ],
    "P31-28": [
        (ANALYSIS, "                if (node.getChildren().size() == 1 && node.getChild(0).getType().isStringType()) {\n",
         "                if (false) { // REVERTED P31-28\n"),
    ],
    "P31-29": [
        (SETOPS, "            SparkSetOperations.coerce(node, outputTypes);\n",
         "            // REVERTED P31-29 coerce\n"),
        (SETOPS, "                        SparkSetOperations.checkWider(node, fieldIdx, i, outputTypes[fieldIdx], fieldType);\n",
         "                        // REVERTED P31-29 checkWider\n"),
        (ANALYSIS, "            analyzeInSubquery(node, semantics);\n", "            // REVERTED P31-29\n"),
    ],
    "P31-30": [
        (HOOKS, "            checkIntervalOperand(interval);\n", "            // REVERTED P31-30\n"),
        (HOOKS, "            if (operand != null && operand.isDate() && DATE_UNITS.contains(interval.getTimeUnitIdent())) {\n",
         "            if (false) { // REVERTED P31-30 date\n"),
    ],
    "P31-31": [
        (BUILDER, '        return rejected ? SparkExprs.sparkFn("positive", Lists.newArrayList(child), pos) : child;\n',
         "        return child; // REVERTED P31-31\n"),
    ],
    "P31-32": [
        (ANALYSIS, "        if (target.isStringType() && source != null && source.isDatetime()) {\n",
         "        if (false) { // REVERTED P31-32\n"),
        (REWRITER, "            if (source.getType() != null && source.getType().isDatetime()) {\n",
         "            if (false) { // REVERTED P31-32 cast\n"),
        (REWRITER, "        if (arg.getType() != null && arg.getType().isDatetime()) {\n",
         "        if (false) { // REVERTED P31-32 string\n"),
        (REWRITER, "        if (args.get(0).getType().isDatetime()) {\n", "        if (false) { // REVERTED P31-32 length\n"),
    ],
    "P31-33": [
        (REWRITER, "        Expr pad = args.get(0).getType().isBinaryType()\n",
         "        Expr pad = false // REVERTED P31-33\n"),
    ],
    "P31-34": [
        (STRINGS, '        register("unhex", c -> c.size() == 1 ? sparkUnhex(c) : null);\n',
         '        register("unhex", c -> null); // REVERTED P31-34\n'),
        (STRINGS, '                    return fn("to_binary", evenHexDigits(c), str("hex"));\n',
         '                    return fn("to_binary", c.arg(0), str("hex")); // REVERTED P31-34\n'),
        (STRINGS, '                    return SparkExprs.caseWhen(cmp(BinaryType.EQ, c.copy(0), str("")),\n'
         '                            fn("to_binary", str(""), str("utf8")), fn("to_binary", c.arg(0), str("encode64")));\n',
         '                    return fn("to_binary", c.arg(0), str("encode64")); // REVERTED P31-34\n'),
    ],
    "P31-35": [
        (STRINGS, '        register("ascii", c -> c.size() == 1 ? sparkAscii(c) : null);\n',
         '        register("ascii", c -> null); // REVERTED P31-35\n'),
    ],
    "P31-36": [
        (REWRITER, "        if (type.isNumericType() || (args.size() == 1 && (type.isStringType() || type.isNull()))) {\n",
         "        if (false) { // REVERTED P31-36\n"),
    ],
    "P31-37": [
        (COLLECTIONS, "            List<Expr> args = Lists.newArrayList(sparkStringElements(c.arg(0)), c.arg(1));\n",
         "            List<Expr> args = Lists.newArrayList(c.arg(0), c.arg(1)); // REVERTED P31-37\n"),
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
print("P31 fixes", mode, " ".join(items))
