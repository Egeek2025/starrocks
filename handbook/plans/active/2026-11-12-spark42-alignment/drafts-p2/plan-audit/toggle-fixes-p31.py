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
P31-8 (FE) withdrawn: the Spark dialect rejected a subquery of the right side in the ON condition of a LEFT SEMI or
    LEFT ANTI join (SparkJoinConditionSubqueries). The planner plans it since P31-96, the class is deleted; no edit.
P31-9 (FE) EXISTS of an aggregate without GROUP BY/HAVING/LIMIT 0/OFFSET is TRUE after analysis
    (SparkDialectHooks#existsOfOneRow, Q-C). off: the semi join. Red: SparkB31Fix3Test#existsOfAnAggregateWithoutGroupByIsTrue.
P31-10 (FE) commutative grouping set expressions are unified (SparkGroupingClauses#unifyCommutative). off: as written.
    Red: SparkB31Fix3Test#groupingSetsCompareCommutativeExpressionsAsSpark.
P31-11 (FE) GROUPING SETS of empty sets: MISSING_AGGREGATION/MISSING_GROUP_BY (SparkGroupingClauses
    #checkEmptyGroupingSets) and grouping_id() in HAVING/ORDER BY UNSUPPORTED_GROUPING_EXPRESSION
    (SparkExprBuilder#groupingCall). off: accepted; since P31-105 the AggregationAnalyzer rejects the column instead, without
    the error class of Spark. Red: SparkB31Fix3Test#emptyGroupingSetsRejectAColumnOutsideAnAggregate,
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
P31-38 (FE) ALTER TABLE ADD COLUMNS passes empty properties (SparkStatementBuilder#visitAddTableColumns). off: null, the
    schema change failed with "Map.size() because m is null". Red: SparkB31Fix6Test#addColumnsHasProperties.
P31-39 (FE) a DECIMAL literal above 38 digits and a FLOAT/DOUBLE literal outside its range are parse errors
    (SparkExprBuilder#decimal, #checkedFloating). off: a DECIMAL/an infinity. Red:
    SparkB31Fix6Test#decimalLiteralAboveThePrecisionIsRejected, #floatingLiteralOutsideItsRangeIsRejected.
P31-40 (FE) CAST of a number or BOOLEAN to TIMESTAMP is the seconds since the epoch, NaN/infinity CAST_INVALID_INPUT with
    ANSI (SparkFunctionRewriter#numberCastToTimestamp from SparkDialectHooks#beforeVisit). off: the native cast (NULL,
    a DECIMAL rejected). Red: SparkB31Fix6Test#numberCastToTimestampIsSecondsSinceTheEpoch.
P31-41 (FE) timestamp_seconds raises long overflow / Rounding necessary / Overflow (SparkFunctionRewriter
    #timestampSeconds). off: no raise. Red: SparkB31Fix6Test#timestampSecondsRaisesOnOverflowAndRounding.
P31-42 (FE) Spark's implicit cast of a STRING argument: from_unixtime, next_day, trunc (spark_implicit_cast marker,
    SparkFunctionRewriter#rewriteImplicitCast), left/right/lpad/rpad/sha2 (SparkExpressionAnalysis
    #analyzeFunctionArguments). off: the StarRocks conversion. Red: SparkB31Fix6Test#stringArgumentTakesSparksImplicitCast.
P31-43 (FE) an IN list with a constant computed by a spark_* function is the OR form in every ANSI setting
    (SparkFunctionRewriter#rewriteInPredicate). off: the IN predicate ("VectorizedInPredicate value not const"). Red:
    SparkB31Fix6Test#inListWithASparkFunctionConstantIsAnOrForm.
P31-44 (FE) if of BINARY values is a CASE (SparkDialectHooks#beforeVisit, #isBinaryIf). off: the native if (no VARBINARY
    form). Red: SparkB31Fix6Test#ifOfBinaryValuesIsACase.
P31-45 (FE) a constant window partition key is dropped, constant order keys with the default or a RANGE frame drop the
    order and the frame (SparkExprBuilder#buildOver). off: the StarRocks error. Red:
    SparkB31Fix6Test#constantWindowKeysAreDropped.
P31-46 (FE) timestampdiff/datediff/date_diff with a unit and timediff of 4.2 (SparkExprBuilder#visitTimestampdiff,
    SparkExprs#timestampDiff, SparkDateTimeFunctions). off: unsupported / unknown. Red:
    SparkB31Fix6Test#timestampdiffCountsTheUnits.
P31-47 (FE) to_binary raises CONVERSION_INVALID_INPUT for a malformed hex/base64 string (SparkStringFunctions
    #checkedBinary). off: no raise. Red: SparkB31Fix6Test#toBinaryRaisesForMalformedInput.
P31-48 (FE) CAST of a scalar to ARRAY/MAP/STRUCT is CAST_WITHOUT_SUGGESTION (SparkFunctionRewriter#checkScalarToComplex
    from SparkDialectHooks#beforeVisit). off: the native cast. Red: SparkB31Fix6Test#scalarCastToAComplexTypeIsRejected.
P31-49 (FE) pmod of two STRING operands with ANSI is BINARY_OP_WRONG_TYPE (SparkFunctionRewriter#rewritePmod). off:
    DOUBLE. Red: SparkB31Fix6Test#pmodOfTwoStringsIsRejectedWithAnsi.
P31-50 (FE) from_unixtime of a NULL time is NULL whatever a pattern column holds (SparkFunctionRewriter
    #guardPatternOfNullTime from SparkDialectHooks#beforeVisit). off: it is
    checked. Red: SparkB31Fix6Test#fromUnixtimeOfANullTimeSkipsThePattern.
P31-51 (FE) avg/mean of a TIMESTAMP is the DOUBLE average of the epoch seconds (SparkFunctionRewriter#rewriteAvg). off:
    "avg requires a numeric parameter". Red: SparkB31Fix6Test#averageOfATimestampIsTheEpochSeconds.
P31-52 (FE) two BINARY types of different lengths have the common type VARBINARY (SparkTypeCoercion
    #tightestCommonType). off: no common type (DATA_DIFF_TYPES for CASE WHEN c THEN binary_column ELSE X'01' END). Red:
    SparkB31Fix6Test#ifOfBinaryValuesIsACase.
P31-53 (FE) the RANGE frame of a constant order key keeps Spark's frame checks (SparkExprBuilder
    #constantRangeFrameChecked). off: the key is dropped unchecked. Red: SparkB31Fix7Test#rangeFrameOfAConstantKeyIsChecked.
P31-54 (FE) the days of date_add/date_sub are INT/SMALLINT/TINYINT, a constant STRING an integer (SparkExpressionAnalysis
    #checkDays). off: the StarRocks conversions. Red: SparkB31Fix7Test#daysOfDateAddAreAnInt.
P31-55 (FE) next_day of an unknown day raises with ANSI (SparkDateTimeFunctions#illegalDayOfWeek). off: NULL. Red:
    SparkB31Fix7Test#nextDayOfAnUnknownDayRaisesWithAnsi.
P31-56 (FE) a STRING next to a year-month INTERVAL is BINARY_OP_DIFF_TYPES, next to a day-time INTERVAL Spark's cast
    to TIMESTAMP (SparkDialectHooks#stringIntervalOperand). off: the StarRocks cast. Red:
    SparkB31Fix7Test#stringNextToAnInterval.
P31-57 (FE) date_format with the empty pattern is the empty string (SparkDateTimeFunctions). off: NULL. Red:
    SparkB31Fix7Test#emptyPatternFormatsToTheEmptyString.
P31-58 (FE) assert_true is NULL when it holds and raise_error raises for a NULL message (SparkStringFunctions
    #assertTrue, #userRaised). off: the StarRocks functions. Red: SparkB31Fix8Test#assertTrueIsNullOrRaises.
P31-59 (FE) url_encode is java.net.URLEncoder. off: RFC 3986. Red: SparkB31Fix8Test#urlEncodeIsUrlEncoder.
P31-60 (FE) json_array_length is NULL for anything but an array, of a STRING (SparkFunctionRewriter
    #rewriteJsonArrayLength). off: json_length. Red: SparkB31Fix8Test#jsonFunctionsTakeAString.
P31-61 (FE) getbit/bit_get raise outside the bits of the type (SparkFunctionRewriter#rewriteBitGet). off: the shift.
    Red: SparkB31Fix8Test#getbitRaisesOutsideTheBits.
P31-62 (FE) map_contains_key checks the key type (SparkFunctionRewriter#rewriteMapContainsKey). off: no check. Red:
    SparkB31Fix8Test#mapContainsKeyChecksTheKeyType.
P31-63 (FE) positive/negative cast a STRING to DOUBLE. off: the StarRocks conversion. Red:
    SparkB31Fix8Test#positiveOfAStringIsADouble.
P31-64 (FE) with ANSI a STRING next to a DATE/TIMESTAMP in a subtraction is an interval. off: the date_sub error.
    Red: SparkB31Fix8Test#stringMinusADateIsAnIntervalWithAnsi.
P31-65 (FE) a pattern Java cannot compile is INVALID_PARAMETER_VALUE.PATTERN (SparkStringFunctions
    #checkJavaPattern, #invalidPatternRaises). off: NULL / the backend error. Red: SparkB31Fix8Test#invalidPatternRaises.
P31-66 (FE) to_timestamp_ltz/ntz with a pattern. off: no function. Red:
    SparkB31Fix8Test#patternFormOfToTimestampLtzAndNtz.
P31-67 (FE) the subscript of a NULL is NULL in 4.2 (SparkDialectHooks). off: the StarRocks error. Red:
    SparkB31Fix8Test#subscriptOfANullIsNullIn42.
P31-68 (FE) map_filter without a lambda needs a BOOLEAN (SparkExpressionAnalysis#checkMapFilterFunction). off: the
    StarRocks map_filter. Red: SparkB31Fix8Test#mapFilterNeedsABooleanBody.
P31-69 (FE) json_object_keys (SparkFunctionRewriter#rewriteJsonObjectKeys). off: no function. Red:
    SparkB31Fix8Test#jsonFunctionsTakeAString.
P31-70 (FE) map_contains_key takes the wider type without string promotion (an INT map and a DECIMAL key). off: no
    DECIMAL. Red: SparkB31Fix9Test#mapContainsKeyOfADecimalKey.
P31-71 (FE) get/element_at of a NULL base is UNEXPECTED_INPUT_TYPE (SparkDialectHooks#nullBaseAccess). off: the
    StarRocks error. Red: SparkB31Fix9Test#getOfANullIsATypeError.
P31-73 (FE) listagg/string_agg [WITHIN GROUP] as group_concat (SparkExprBuilder#listaggCall); the grammar of WITHIN
    GROUP stays. off: no listagg. Red: SparkB31Fix9Test#listaggIsGroupConcat.
P31-74 (FE) map_filter of a body that is not a lambda (SparkCollectionFunctions). off: the StarRocks map_filter. Red:
    SparkB31Fix9Test#mapFilterOfABoolean.
P31-75 (FE) a NULL position of an ARRAY is NULL (SparkDialectHooks). off: the StarRocks error. Red:
    SparkB31Fix9Test#nullPositionOfAnArray.
P31-76 (FE) the special values epoch/now/today/yesterday/tomorrow of a DATE or TIMESTAMP literal (SparkExprBuilder
    #specialDateTimeValue). off: an invalid literal. Red: SparkB31Fix10Test#specialDateTimeValues.
P31-77 (FE) a DATE literal of Spark's stringToDate: yyyy, yyyy-[m]m, anything after the day and a space or T ignored
    (SparkExprBuilder#parseDate). off: the StarRocks date parse. Red: SparkB31Fix10Test#dateLiteralShapes.
P31-78 (FE) a LIKE pattern literal with the escape character before another character or at the end is
    INVALID_FORMAT.ESC_IN_THE_MIDDLE / ESC_AT_THE_END (SparkExprBuilder#checkLikePattern). off: no check. Red:
    SparkB31Fix10Test#likeEscapeInTheMiddle.
P31-79 (FE) NULL AND NULL, NULL OR NULL are BOOLEAN (SparkExpressionAnalysis#analyzeCompoundPredicate). off: the
    BINARY_OP_DIFF_TYPES error. Red: SparkB31Fix10Test#andOfTwoNulls.
P31-80 (FE) the function div(a, b) is the div operator (SparkMathAggFunctions). off: no such function. Red:
    SparkB31Fix10Test#divFunction.
P31-81 (FE) div of a DECIMAL is the exact quotient (a - a % b) / b as BIGINT (SparkFunctionRewriter
    #rewriteDecimalIntDivide). off: the native DOUBLE operator. Red: SparkB31Fix10Test#divOfADecimal.
P31-82 (FE) first/last over a RANGE frame that ends (starts) at the current row is the value of the last (first) peer:
    partitioned by the order keys too (SparkExprBuilder#endsAtPeer). off: the native ROWS frame. Red:
    SparkB31Fix10Test#lastOfThePeers.
P31-83 (FE) ((query ORDER BY ... LIMIT n)) keeps its ORDER BY and LIMIT (SparkRelationBuilder#visitQuery). off: they
    are reset. Red: SparkB31Fix10Test#doubleParenthesesKeepTheLimit.
P31-84 (FE) listagg(DISTINCT CAST(key AS STRING)) WITHIN GROUP (ORDER BY key) is allowed (SparkExprBuilder
    #isStringCastOf). off: MISMATCH_WITH_DISTINCT_INPUT. Red: SparkB31Fix11Test#listaggDistinctOfAStringCast.
P31-85 (FE) the input of listagg is a STRING or BINARY, a FLOAT/DOUBLE key of DISTINCT is the unsafe cast error
    (SparkFunctionRewriter#listaggValue). off: the cast to STRING of anything. Red: SparkB31Fix11Test#listaggOfAnArray.
P31-86 (FE) WITH ... INSERT INTO t SELECT is INSERT INTO t WITH ... SELECT (SparkStatementBuilder#visitDmlStatement).
    off: the CTE is lost. Red: SparkB31Fix11Test#withInFrontOfAnInsert.
P31-87 (FE) trim/ltrim/rtrim/btrim with a literal empty set of characters is the value (SparkStringFunctions
    #isEmptyLiteral). off: the StarRocks error. Red: SparkB31Fix11Test#emptyTrimCharacters.
P31-89 (FE, native) ExpressionAnalyzer.Visitor#visitLambdaFunctionExpr keeps the analyzed lambda body (a rewrite can
    replace its root). off: the returned expression is dropped. Red: LambdaBodyRootAnalyzeTest
    #replacedRootOfALambdaBodyIsKept.
P31-90 (FE, native) an IN/EXISTS subquery of the ON clause on the side an outer or anti join keeps is evaluated to a
    boolean, not a semi/anti join that filters that side (RelationTransformer#parseJoinOnPredicate). off: the filter.
    Red: SubqueryInOuterJoinOnTest#subqueryOfTheKeptSideIsNotAFilter.
P31-91 (FE, native) withdrawn: the batch 32 merge took the upstream fix (e8f0c9bce1e), RelationTransformer
    #processSetOperation rejects a branch that refers to the outer query; no edit.
P31-92 (FE, native) the HAVING of a correlated scalar count subquery is evaluated after the join on ifnull(count, 0)
    (ScalarApplyNormalizeCountRule). off: the HAVING stays in the join condition. Red: ScalarSubqueryCountHavingTest
    #havingIsEvaluatedOnTheCountAfterTheJoin.
P31-93 (FE, native) after JOIN ... USING (k) the qualified names a.k and b.k resolve to the key column of each side
    and a qualified star b.* includes b.k (Field#usingHidden, QueryAnalyzer#createJoinRelationFields,
    RelationTransformer#deduplicateUsingColumns). off: a hidden key resolves by no name and no star, so b.k cannot be
    resolved and b.* lacks k, as before. Red: JoinUsingQualifiedNameTest (both methods).
P31-94 (FE, native) ScalarApply2AnalyticRule does not rewrite a correlated scalar subquery with a HAVING (the
    predicate of the apply) into a window, which dropped the HAVING. off: the window without the HAVING. Red:
    ScalarApply2AnalyticHavingTest#subqueryWithHavingKeepsTheHaving.
P31-95 (FE, native) QueryTransformer#projectForOrder maps an unqualified output column whose name is ambiguous among
    the outputs (v2 AS v1, v1) to its own output field instead of resolving it by name, which failed every ORDER BY.
    off: "Column 'v1' is ambiguous". Red: OrderByDuplicateOutputNamesTest#duplicateOutputNamesAreSorted.
P31-96 (FE, native) RelationTransformer#isJoinLeftRelatedSubquery takes the side of a column of the ON scope that a
    subquery is correlated to from its index (left first), not from the fields of the join (only the left side for a
    semi or anti join) and the alias of the side (none for a nested join). off: "Index 3 out of bounds for length 2"
    ("Unknown error" once the JVM drops the message) and "Cannot find field ... in outer scope". Red:
    SubqueryInSemiAntiJoinOnTest#subqueryOfTheRightSideOfASemiOrAntiJoin, #subqueryOfANestedJoinOnTheLeft.
P31-97 (FE) an ORDER BY name of several select-list items resolves on the FROM clause in the Spark dialect without
    DISTINCT (SelectAnalyzer sets Scope#setAmbiguityFallsBackToParent from SparkClauseNames#orderByReadsFromOnAmbiguity;
    QueryTransformer#projectForOrder maps no item by such a name). off: "Column 'v1' is ambiguous". Red:
    SparkB31OrderByFallbackTest#nameOfSeveralItemsReadsTheFromClause, #usingJoinReadsTheMergedColumn,
    #groupingKeyOfTheFromClause.
P31-98 (FE, native) a column renamed to the name of another column of its relation (t.a AS k) has no relation in the
    ORDER BY scope, so t.k is the column of the FROM clause and k the alias (SelectAnalyzer#takesNameOfFromColumn;
    QueryTransformer#isNamedWithoutRelation maps the alias without the relation). off: t.k orders by t.a. Red:
    OrderByRenamedColumnTest (all methods but #otherOutputsAreUnchanged), OrderByTest (the duplicate alias case with
    order by t1.v3), SparkB31OrderByFallbackTest#usingJoinReadsTheMergedColumn, #oneRenamedColumnAndAnExpression.
The off state compiles. Every on string is checked not to be a substring of its off string, so a repeated on or off is
skipped.
P31-99 (BE, batch 32, backport of c84d4dfd401 #82535) a STRUCT -> STRUCT cast of a constant stays a constant of all rows
    (CastStructExpr::evaluate_checked). off: a bare column of 1 row. Red:
    VectorizedCastExprTest.const_struct_to_struct_keeps_row_count.
P31-100 (FE, batch 32, backport of #78238) ReduceCastRule keeps a middle cast that changes the value (#isValueChangingCast).
    off: CAST(CAST(x AS BIGINT) AS DOUBLE) of a DOUBLE is x. Red: ReduceCastRuleTest#testFloatToIntegralCastIsNotReduced,
    #testFloatToIntegralCastFoldsToTruncatedValue, #testIntegralToFloatCastIsNotReducedWhenItRounds,
    ExpressionTest#testReduceNumberCast, SparkB29StringDivideAndFloatConstantTest#testFloatConstantWidensWithTheFloatValue.
P31-101 (FE, batch 33, audit-b33-fix1.md) PIVOT of the Spark dialect does not group by a column an aggregate reads at any
    depth (SparkDialectHooks#pivotUsedFields, from QueryAnalyzer#visitPivotRelation). off: only a direct argument of the
    aggregate is left out, so sum(e * s) groups by e and s. Red: SparkB33Fix1Test
    #pivotDoesNotGroupByAColumnAnAggregateReads, #pivotGroupsByTheOtherColumns, #pivotOfAViewAndOfTheDefaultDialect.
P31-102 (FE, batch 33) HAVING without GROUP BY and without an aggregate function is the condition of a global aggregate
    (SparkRelationBuilder#buildRegularQuerySpecification, SparkGroupingClauses#havingOfGlobalAggregate). off: a filter of
    the rows. Red: SparkB33Fix1Test#havingWithoutGroupByIsAGlobalAggregate,
    #havingWithoutGroupByRejectsAColumnOutsideAnAggregate, #havingOfAViewAndOfTheDefaultDialect.
P31-103 (FE, batch 33) a star among the arguments of a function stands for the columns (SparkStarCall, built by
    SparkExprBuilder#starCall, expanded by SparkDialectHooks#resolveSelectNames). off: the star is dropped, array(*) is
    the empty array. Red: SparkB33Fix1Test#starArgumentStandsForTheColumns, #starArgumentOfAJoin, #countOfAStar,
    #starArgumentOutsideTheSelectList, #starArgumentThatIsNotExpandedIsAnError, #starArgumentOfAView.
P31-104 (FE, batch 33) an alias to the left wins over the column of the generator of the SELECT list
    (SparkLateralAliases, from SparkDialectHooks#resolveSelectNames). off: the generator column wins. Red:
    SparkB33Fix1Test#anAliasToTheLeftWinsOverTheGeneratorColumn, #twoAliasesToTheLeftAreAmbiguous, #lateralAliasOfAView.
P31-105 (FE, batch 33, audit-b33-fix2.md) GROUP BY GROUPING SETS of empty sets without an aggregate function is an
    aggregate (SparkRelationBuilder#buildRegularQuerySpecification, SparkGroupingClauses#havingOfGlobalAggregate). off:
    the rows of the input. Red: SparkB33Fix2Test#emptyGroupingSetsAreAnAggregateWithoutAnAggregateFunction,
    #emptyGroupingSetsRejectAColumnOutsideAnAggregate, #emptyGroupingSetsOfOneRowNeedNoDistinct,
    #emptyGroupingSetsOfAViewAndOfTheDefaultDialect, #existsOfOneEmptyGroupingSetIsTrue.
P31-106 (FE, batch 33) EXISTS of that aggregate is TRUE in 4.2 (SparkDialectHooks#existsOfOneRow,
    SparkGroupingClauses#isOneRow). off: a semi join, which loses the outer rows without a match. Red: SparkB33Fix2Test
    #existsOfOneEmptyGroupingSetIsTrue.
P31-107 (FE, batch 33) the condition next to the added count(*) >= 0 keeps the dialect context, so HAVING s.f reads the
    field of an alias s (SparkGroupingClauses#havingOfGlobalAggregate). off: "Column 's.f' cannot be resolved". Red:
    SparkB33Fix2Test#havingReadsAFieldOfAnAlias.
P31-108 (FE, batch 33) the argument of a lambda function is no column outside an aggregate (SparkGroupingClauses
    #columnOutsideAggregate). off: MISSING_GROUP_BY / MISSING_AGGREGATION. Red: SparkB33Fix2Test
    #lambdaArgumentsAreNoColumnsOfTheInput.
P31-109 (FE, batch 33) = <> < <= > >= of ARRAY and STRUCT values compare NULL elements as Spark does
    (SparkComplexComparisons#rewriteComparison, from SparkFloatingComparisons#rewriteComparison). off: the native
    predicates. Red: SparkB33Fix2Test#nullElementsAreCompared, #joinKeysStayHashJoinKeys,
    #inListsFindAValueWithNullElements, #simpleCaseAndNullifFindAValueWithNullElements,
    #comparisonsOfAViewAndOfTheDefaultDialect.
P31-110 (FE, batch 33) IN lists of ARRAY and STRUCT values (SparkComplexComparisons#rewriteIn). off: the native IN. Red:
    SparkB33Fix2Test#inListsFindAValueWithNullElements.
P31-111 (FE, batch 33) CASE x WHEN of an ARRAY or STRUCT value (SparkFloatingComparisons#rewriteSimpleCase). off: the
    native CASE. Red: SparkB33Fix2Test#simpleCaseAndNullifFindAValueWithNullElements.
P31-112 (FE, batch 33) the equality of ARRAY or STRUCT values of two relations compares their keys, one expression per
    side (SparkComplexComparisons#mayBeJoinKey). off: spark_complex_compare(a, b) = 0, a nested loop join. Red:
    SparkB33Fix2Test#joinKeysStayHashJoinKeys, #comparisonsOfAViewAndOfTheDefaultDialect.
P31-113 (BE, batch 33) spark_complex_compare puts a NULL element before every value (spark_complex_comparison.cpp). off:
    after every value, as the native comparison of arrays. Red (gtest_filter SparkComplexComparisonTest.*):
    nullElementsAreEqualAndLeast, stringsOfOneKeyDoNotRunTogether, nestedArrays, structFieldsInOrder, floatingElements,
    wholeNullAndConstantArguments, decimalAndDateElements.
P31-114 (BE, batch 33) spark_complex_key writes one value for -0.0 and 0.0 and one for every NaN
    (spark_complex_comparison.cpp). off: the bits of the DOUBLE element. Red: SparkComplexComparisonTest.floatingElements.
P31-115 (FE, native file, batch 33) the predicate that is left when the analyzer removes a NOT in WHERE or HAVING keeps the
    dialect context (ExprNegateFunction#negate): NOT (d <> NaN) lost the row. off: no context. Red:
    SparkB33Fix2Test#negatedPredicatesKeepTheSparkComparison.
P31-116 (FE, native file, batch 33) a GROUP BY and DISTINCT key of an ARRAY or STRUCT with a FLOAT/DOUBLE in it is
    spark_complex_normalize of it (QueryTransformer#normalizeFloatingKeys). off: the scalar keys of batch 21 only. Red:
    SparkB33Fix3Test#groupByAndDistinctNormalizeNestedValues, #aggregateArgumentsReadTheValueNotTheKey,
    #fieldsOfAStructKeyAreReadFromTheKey, #groupingSetsNormalizeTheirKeys, #pivotNormalizesItsImplicitKeys,
    #viewsKeepTheKeys.
P31-117 (FE, native file, batch 33) the keys of ROLLUP, CUBE and GROUPING SETS are normalized
    (QueryTransformer#aggregate). off: not for grouping sets, as in batch 21. Red:
    SparkB33Fix3Test#groupingSetsNormalizeTheirKeys, #theRepeatNodeReadsTheNormalizedKey,
    #aggregateArgumentsReadTheValueNotTheKey, #fieldsOfAStructKeyAreReadFromTheKey, #viewsKeepTheKeys.
P31-118 (FE, native file, batch 33) the implicit grouping keys of a Spark PIVOT are normalized
    (RelationTransformer#visitPivotRelation). off: the native keys. Red: SparkB33Fix3Test#pivotNormalizesItsImplicitKeys.
P31-119 (FE, native file, batch 33) UNION, INTERSECT and EXCEPT of ARRAY and STRUCT columns normalize them
    (RelationTransformer#normalizeFloatingSetKeys). off: a scalar column only. Red:
    SparkB33Fix3Test#setOperationsNormalizeNestedValues, #viewsKeepTheKeys.
P31-120 (FE, batch 33) PARTITION BY and count(DISTINCT) of an ARRAY (STRUCT) use spark_complex_key
    (SparkDialectHooks#normalizeFloatingPartitions, SparkFunctionRewriter#rewriteCountDistinctFloating). off: the native
    key. Red: SparkB33Fix3Test#windowPartitionsUseTheKeyOfNestedValues, #countDistinctUsesTheKeyOfNestedValues,
    #viewsKeepTheKeys.
P31-121 (FE, batch 33) IN of a subquery compares the keys of ARRAY and STRUCT values and of a FLOAT/DOUBLE with a number
    of another type (SparkFloatingKeys#inSubqueryKeyType). off: two FLOAT/DOUBLE sides only. Red:
    SparkB33Fix3Test#inSubqueryComparesTheKeysOfNestedValues, #viewsKeepTheKeys.
P31-122 (FE, batch 33) the equality of a USING or NATURAL column with a FLOAT/DOUBLE in it is Spark's
    (SparkUsingEquality#mark). off: the native equality. Red: SparkB33Fix3Test#usingComparesFloatingKeys,
    #naturalJoinComparesFloatingKeys, #onlyTheFloatingColumnsOfUsingAreRewritten, #usingOfTwoTypesComparesTheCommonType,
    #usingOfAStructColumnResolves, #everyJoinOfAFromClauseIsASparkJoin, #usingOfSubqueriesWithoutAliasStaysAHashJoin,
    #viewsKeepTheKeys.
P31-123 (FE, batch 33) a STRUCT column of USING is read by its position (SparkUsingEquality#mark). off: by its name,
    "Column 'sd' is ambiguous". Red: SparkB33Fix3Test#usingOfAStructColumnResolves, #viewsKeepTheKeys.
P31-124 (FE, batch 33) FULL JOIN USING compares the keys (SparkFloatingKeys#usingEquality). off: the columns. Red:
    SparkB33Fix3Test#usingComparesFloatingKeys, #naturalJoinComparesFloatingKeys, #usingOfTwoTypesComparesTheCommonType,
    #everyJoinOfAFromClauseIsASparkJoin, #viewsKeepTheKeys.
P31-125 (FE, batch 33) every join the Spark parser builds has the dialect context (SparkRelationBuilder#buildJoin). off:
    the outermost join of a FROM clause only. Red: SparkB33Fix3Test#everyJoinOfAFromClauseIsASparkJoin.
P31-126 (FE, batch 33) Spark 4.2: the HAVING of a correlated EXISTS of an aggregate without GROUP BY is evaluated for an
    outer row without a match as well (SparkExistsHaving#translate). off: the semi or anti join. Red:
    SparkB33Fix3Test#havingOfACorrelatedExistsIsEvaluatedForAnEmptyGroup, #everyFormOfNotIsRewritten,
    #existsOutsideAWhereConjunctIsRewritten, #viewsKeepTheKeys.
P31-127 (FE, batch 33) the semi or anti join stays when that HAVING is false or NULL for an empty input
    (SparkExistsHaving#mayHoldForNoRows). off: always the scalar subquery. Red:
    SparkB33Fix3Test#anExistsThatNeedsARowKeepsItsSemiJoin.
P31-128 (FE, batch 33) NOT EXISTS negates the value of P31-126. off: the value of EXISTS. Red:
    SparkB33Fix3Test#everyFormOfNotIsRewritten, #viewsKeepTheKeys.
P31-129 (BE, batch 33) spark_complex_normalize changes the numbers inside the value (spark_complex_comparison.cpp). off: a
    copy of the value. Red (gtest_filter SparkComplexComparisonTest.normalize*): normalizeArrayElements,
    normalizeNestedFields, normalizedValuesHaveTheKeyOfTheValue, normalizeNullAndConstantArguments.
P31-130 (FE, native file, batch 33) a field of a STRUCT key is read from the normalized key above the aggregation
    (QueryTransformer#normalizedColumns, #distinct). off: from the column below it, which the plan does not have there.
    Red: SparkB33Fix3Test#fieldsOfAStructKeyAreReadFromTheKey.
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
GROUPBYALL = os.path.join(WT, SPARK + "SparkGroupByAll.java")
NATURALJOIN = os.path.join(WT, SPARK + "SparkNaturalJoin.java")
CLAUSENAMES = os.path.join(WT, SPARK + "SparkClauseNames.java")
CONF = os.path.join(WT, "fe/fe-core/src/main/java/com/starrocks/qe/SparkConfMapper.java")
ANALYSIS = os.path.join(WT, SPARK + "SparkExpressionAnalysis.java")
SETOPS = os.path.join(WT, "fe/fe-core/src/main/java/com/starrocks/sql/analyzer/QueryAnalyzer.java")
REWRITER = os.path.join(WT, SPARK + "function/SparkFunctionRewriter.java")
STRINGS = os.path.join(WT, SPARK + "function/SparkStringFunctions.java")
COLLECTIONS = os.path.join(WT, SPARK + "function/SparkCollectionFunctions.java")
COERCION = os.path.join(WT, SPARK + "SparkTypeCoercion.java")
DATETIMES = os.path.join(WT, SPARK + "function/SparkDateTimeFunctions.java")
MATHAGG = os.path.join(WT, SPARK + "function/SparkMathAggFunctions.java")
EXPRANALYZER = os.path.join(WT, "fe/fe-core/src/main/java/com/starrocks/sql/analyzer/ExpressionAnalyzer.java")
RELTRANSFORMER = os.path.join(WT, "fe/fe-core/src/main/java/com/starrocks/sql/optimizer/transformer/RelationTransformer.java")
NORMALIZECOUNT = os.path.join(WT, "fe/fe-core/src/main/java/com/starrocks/sql/optimizer/rule/transformation/"
                              "ScalarApplyNormalizeCountRule.java")
SELECTANALYZER = os.path.join(WT, "fe/fe-core/src/main/java/com/starrocks/sql/analyzer/SelectAnalyzer.java")
RELATIONFIELDS = os.path.join(WT, "fe/fe-core/src/main/java/com/starrocks/sql/analyzer/RelationFields.java")
SCALARAPPLYANALYTIC = os.path.join(WT, "fe/fe-core/src/main/java/com/starrocks/sql/optimizer/rule/transformation/"
                                   "ScalarApply2AnalyticRule.java")
QUERYTRANSFORMER = os.path.join(WT, "fe/fe-core/src/main/java/com/starrocks/sql/optimizer/transformer/QueryTransformer.java")

CASTNESTED = os.path.join(WT, "be/src/exprs/cast_nested.cpp")
REDUCECAST = os.path.join(WT, "fe/fe-core/src/main/java/com/starrocks/sql/optimizer/rewrite/scalar/ReduceCastRule.java")
FLOATING = os.path.join(WT, SPARK + "function/SparkFloatingComparisons.java")
COMPLEX = os.path.join(WT, SPARK + "function/SparkComplexComparisons.java")
NEGATE = os.path.join(WT, "fe/fe-core/src/main/java/com/starrocks/sql/ast/expression/ExprNegateFunction.java")
COMPLEXBE = os.path.join(WT, "be/src/exprs/spark_complex_comparison.cpp")
FLOATINGKEYS = os.path.join(WT, SPARK + "plan/SparkFloatingKeys.java")
USINGEQUALITY = os.path.join(WT, SPARK + "SparkUsingEquality.java")
EXISTSHAVING = os.path.join(WT, SPARK + "plan/SparkExistsHaving.java")

INSUBQUERIES = os.path.join(WT, "fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/plan/SparkInSubqueries.java")
B33RELATION = os.path.join(WT, "fe/fe-core/src/main/java/com/starrocks/sql/optimizer/transformer/RelationTransformer.java")
B33TRANSLATOR = os.path.join(WT, "fe/fe-core/src/main/java/com/starrocks/sql/optimizer/transformer/SqlToScalarOperatorTranslator.java")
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
    "P31-9": [
        (HOOKS, "            Expr constant = existsOfOneRow(exists);\n",
         "            Expr constant = null; // REVERTED P31-9\n"),
    ],
    "P31-10": [
        (GROUPING, "                Expr earlier = first.putIfAbsent(canonicalKey(expr), expr);\n",
         "                Expr earlier = null; // REVERTED P31-10\n"),
    ],
    "P31-11": [
        (GROUPING, "        if (v42 == null) {\n",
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
        (STRINGS, '                    return checkedBinary(c, "HEX", hexDigitsValid(c), fn("to_binary", evenHexDigits(c), '
         'str("hex")));\n',
         '                    return checkedBinary(c, "HEX", hexDigitsValid(c), fn("to_binary", c.arg(0), str("hex"))); '
         '// REVERTED P31-34\n'),
        (STRINGS, '                            str(SPARK_BASE64)), SparkExprs.caseWhen(cmp(BinaryType.EQ, c.copy(0), str("")),\n'
         '                            fn("to_binary", str(""), str("utf8")), fn("to_binary", c.arg(0), str("encode64"))));\n',
         '                            str(SPARK_BASE64)), fn("to_binary", c.arg(0), str("encode64"))); // REVERTED P31-34 b64\n'),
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
    "P31-38": [
        (STATEMENT, "                ? new AddColumnClause(columns.get(0), position, null, new HashMap<>(), pos(ctx))\n",
         "                ? new AddColumnClause(columns.get(0), position, null, null, pos(ctx)) // REVERTED P31-38\n"),
        (STATEMENT, "                : new AddColumnsClause(columns, null, new HashMap<>(), pos(ctx));\n",
         "                : new AddColumnsClause(columns, null, null, pos(ctx)); // REVERTED P31-38 many\n"),
    ],
    "P31-39": [
        (BUILDER, "        if (digits > MAX_DECIMAL_PRECISION) {\n", "        if (false) { // REVERTED P31-39 decimal\n"),
        (BUILDER, "        if (value.abs().compareTo(max) > 0) {\n", "        if (false) { // REVERTED P31-39 floating\n"),
    ],
    "P31-40": [
        (HOOKS, "            Expr seconds = SparkFunctionRewriter.numberCastToTimestamp(cast, bridge.rewriteContext(semantics));\n",
         "            Expr seconds = null; // REVERTED P31-40\n"),
    ],
    "P31-41": [
        (REWRITER, "                return replace(node, FunctionSet.COALESCE, Lists.newArrayList(timestampSeconds(value, ctx)));\n",
         "                return replace(node, FunctionSet.COALESCE, Lists.newArrayList(microsToTimestamp(secondsToMicros(value, "
         "ctx), ctx))); // REVERTED P31-41\n"),
    ],
    "P31-42": [
        (REWRITER, "        if (value.getType() == null || !value.getType().isStringType()) {\n            return value;\n",
         "        if (true) { // REVERTED P31-42\n            return value;\n"),
        (ANALYSIS, "                if (node.getChildren().size() >= 2 && node.getChild(1).getType().isStringType()) {\n",
         "                if (false) { // REVERTED P31-42 length\n"),
        (ANALYSIS, "                if (!node.getChildren().isEmpty() && node.getChild(0).getType().isStringType()) {\n",
         "                if (false) { // REVERTED P31-42 start\n"),
    ],
    "P31-43": [
        (REWRITER, "            computed = isComputedConstant(node.getChild(i));\n",
         "            computed = false; // REVERTED P31-43\n"),
    ],
    "P31-44": [
        (HOOKS, "        if (expr instanceof FunctionCallExpr call && call.isSparkDialect() && isBinaryIf(call)) {\n",
         "        if (expr instanceof FunctionCallExpr call && call.isSparkDialect() && isBinaryIf(call) && false) { "
         "// REVERTED P31-44\n"),
    ],
    "P31-45": [
        (BUILDER, "        partitions.removeIf(SparkExprBuilder::isConstantWindowKey);\n", "        // REVERTED P31-45 partition\n"),
        (BUILDER, "        if (!orderBy.isEmpty() && orderBy.stream().allMatch(item -> isConstantWindowKey(item.getExpr()))\n",
         "        if (false && orderBy.stream().allMatch(item -> isConstantWindowKey(item.getExpr())) // REVERTED P31-45\n"),
    ],
    "P31-46": [
        (BUILDER, "        Expr difference = SparkExprs.timestampDiff(ctx.unit.getText(), start, end);\n",
         "        Expr difference = null; // REVERTED P31-46\n"),
        (DATETIMES, "            if (!SparkSemantics.current().isV42() || c.size() != 3) {\n",
         "            if (true) { // REVERTED P31-46 timediff\n"),
    ],
    "P31-47": [
        (STRINGS, '        return SparkExprs.caseWhen(isNull(fn("raise_error", argument)), result, nul());\n',
         "        return result; // REVERTED P31-47\n"),
    ],
    "P31-48": [
        (HOOKS, "            SparkFunctionRewriter.checkScalarToComplex(cast, bridge.rewriteContext(semantics));\n",
         "            // REVERTED P31-48\n"),
    ],
    "P31-49": [
        (REWRITER, "        if (ctx.semantics().ansi() && sparkPmodArgType(args.get(0)).isStringType()\n",
         "        if (false && sparkPmodArgType(args.get(0)).isStringType() // REVERTED P31-49\n"),
    ],
    "P31-50": [
        (REWRITER, "        if (literalTime || (call.getChild(1).isConstant() && !(time instanceof NullLiteral))) {\n",
         "        if (true) { // REVERTED P31-50\n"),
    ],
    "P31-51": [
        (REWRITER, "        if (args.size() == 1 && args.get(0).getType() != null && args.get(0).getType().isDatetime()) {\n",
         "        if (false) { // REVERTED P31-51\n"),
    ],
    "P31-52": [
        (COERCION, "        if (a.isBinaryType() && b.isBinaryType()) {\n",
         "        if (false) { // REVERTED P31-52\n"),
    ],
    "P31-53": [
        (BUILDER, "                && constantRangeFrameChecked(orderBy, frame, pos)) {\n",
         "                && true) { // REVERTED P31-53\n"),
    ],
    "P31-54": [
        (ANALYSIS, "        checkDays(node, semantics);\n", "        // REVERTED P31-54\n"),
    ],
    "P31-55": [
        (DATETIMES, "                    return ansi ? illegalDayOfWeek(c.arg(0), c.copy(1), null, c.pos()) : cast(DateType.DATE, nul());\n",
         "                    return cast(DateType.DATE, nul()); // REVERTED P31-55 constant\n"),
        (DATETIMES, "            call.setChild(1, day);\n",
         "            // REVERTED P31-55 day\n"),
        (DATETIMES, "            return ansi ? illegalDayOfWeek(c.copy(0), c.copy(1), call.clone(), c.pos()) : known;\n",
         "            return call; // REVERTED P31-55\n"),
    ],
    "P31-56": [
        (HOOKS, "            stringIntervalOperand(interval, bridge);\n", "            // REVERTED P31-56\n"),
    ],
    "P31-57": [
        (DATETIMES, '            if ("".equals(pattern)) {\n', "            if (false) { // REVERTED P31-57\n"),
    ],
    "P31-58": [
        (STRINGS, "        register(\"assert_true\", c -> c.size() == 1 || c.size() == 2 ? assertTrue(c) : null);\n",
         "        // REVERTED P31-58 assert_true\n"),
        (STRINGS, "        register(\"raise_error\", c -> c.size() == 1 ? fn(\"raise_error\", userRaised(c.arg(0))) : null);\n",
         "        // REVERTED P31-58 raise_error\n"),
    ],
    "P31-59": [
        (STRINGS, "        register(\"url_encode\", c -> c.size() == 1 ? fn(\"replace\", fn(\"replace\", fn(\"replace\",\n",
         "        /* REVERTED P31-59 url_encode\n"),
        (STRINGS, "                fn(\"url_encode\", c.arg(0)), str(\"%20\"), str(\"+\")), str(\"%2A\"), str(\"*\")), str(\"~\"), str(\"%7E\")) : null);\n",
         "           REVERTED P31-59 end */\n"),
    ],
    "P31-60": [
        (STRINGS, "        register(\"json_array_length\", c -> c.size() == 1\n",
         "        alias(\"json_array_length\", \"json_length\"); /* REVERTED P31-60\n"),
        (STRINGS, "                ? sparkFn(\"json_array_length\", list(c.arg(0)), c.pos()) : null);\n",
         "           REVERTED P31-60 end */\n"),
    ],
    "P31-61": [
        (MATHAGG, "            register(name, c -> c.size() == 2 ? sparkFn(SparkFunctionRewriter.BIT_GET_MARKER,\n",
         "            register(name, c -> c.size() == 2 ? fn(\"bitand\", fn(\"bit_shift_right\", c.arg(0), c.arg(1)), lit(1))"
         " : null); /* REVERTED P31-61\n"),
        (MATHAGG, "                    list(c.arg(0), c.arg(1), str(name)), c.pos()) : null);\n",
         "               REVERTED P31-61 end */\n"),
    ],
    "P31-62": [
        (COLLECTIONS, "                ? sparkFn(\"map_contains_key\", Lists.newArrayList(c.arg(0), c.arg(1)), c.pos()) : null);\n",
         "                ? sparkFn(\"array_contains\", Lists.newArrayList(fn(\"map_keys\", c.arg(0)), c.arg(1)), c.pos())"
         " : null); // REVERTED P31-62\n"),
    ],
    "P31-63": [
        (REWRITER, "        if (operand.getType() != null && operand.getType().isStringType()) {\n",
         "        if (false) { // REVERTED P31-63\n"),
    ],
    "P31-64": [
        (REWRITER, "        if (ctx.semantics().ansi() && ((isDateOrTimestamp(lt) && rt.isStringType())\n",
         "        if (false && ((isDateOrTimestamp(lt) && rt.isStringType()) // REVERTED P31-64\n"),
    ],
    "P31-65": [
        (STRINGS, "                checkJavaPattern(c);\n", "                // REVERTED P31-65 constant\n"),
        (STRINGS, "                if (constStr(c.arg(1)) == null && !(c.arg(1) instanceof NullLiteral)) {\n",
         "                if (false) { // REVERTED P31-65 column\n"),
    ],
    "P31-66": [
        (DATETIMES, "                if (c.size() == 2 && !name.equals(\"timestamp\")) {\n",
         "                if (false) { // REVERTED P31-66\n"),
    ],
    "P31-67": [
        (HOOKS, "            return semantics.isV42() ? bridge.analyzeBottomUp(new NullLiteral()) : null;\n",
         "            return null; // REVERTED P31-67\n"),
    ],
    "P31-68": [
        (ANALYSIS, "                checkMapFilterFunction(node);\n", "                // REVERTED P31-68\n"),
    ],
    "P31-69": [
        (STRINGS, "        register(\"json_object_keys\", c -> c.size() == 1\n",
         "        /* REVERTED P31-69 json_object_keys\n"),
        (STRINGS, "                ? sparkFn(\"json_object_keys\", list(c.arg(0)), c.pos()) : null);\n",
         "           REVERTED P31-69 end */\n"),
    ],
    "P31-70": [
        (REWRITER, "                    List.of(mapType.getKeyType(), key.getType()), false, ctx.semantics().version());\n",
         "                    List.of(mapType.getKeyType(), key.getType()), false, ctx.semantics().version()) // REVERTED P31-70\n"
         "                    .filter(t -> !t.isDecimalV3() || mapType.getKeyType().isDecimalV3() == key.getType().isDecimalV3());\n"),
    ],
    "P31-71": [
        (HOOKS, "        if (!elementAt && !(element.isZeroBasedSubscript() && semantics.isV42())) {\n",
         "        if (true) { // REVERTED P31-71\n"),
    ],
    "P31-73": [
        (BUILDER, "        if (!ctx.withinGroup.isEmpty() || LISTAGG_NAMES.contains(name)) {\n",
         "        if (false) { // REVERTED P31-73\n"),
    ],
    "P31-74": [
        (COLLECTIONS, "        register(\"map_filter\", c -> c.size() == 2 && !(c.arg(1) instanceof LambdaFunctionExpr)\n",
         "        register(\"map_filter\", c -> false && !(c.arg(1) instanceof LambdaFunctionExpr) // REVERTED P31-74\n"),
    ],
    "P31-75": [
        (HOOKS, "                && element.getChild(0).getType() instanceof ArrayType array && element.getChild(1).getType() != null\n",
         "                && element.getChild(0).getType() instanceof ArrayType array && false // REVERTED P31-75\n"),
    ],
    "P31-76": [
        (BUILDER, "        String special = specialDateTimeValue(value);\n",
         "        String special = null; // REVERTED P31-76\n"),
        (BUILDER, "        String specialValue = specialDateTimeValue(value);\n",
         "        String specialValue = null; // REVERTED P31-76\n"),
    ],
    "P31-77": [
        (BUILDER, "                return new DateLiteral(parseDate(value, pos), DateType.DATE);\n",
         "                return new DateLiteral(parseDateTime(value, pos), DateType.DATE); // REVERTED P31-77\n"),
    ],
    "P31-78": [
        (BUILDER, "        for (int i = 0; i < pattern.length(); i++) {\n",
         "        for (int i = pattern.length(); i < pattern.length(); i++) { // REVERTED P31-78\n"),
    ],
    "P31-79": [
        (ANALYSIS, "        boolean nulls = left.isNull() && right.isNull();\n",
         "        boolean nulls = false; // REVERTED P31-79\n"),
    ],
    "P31-80": [
        (MATHAGG, "        register(\"div\", c -> c.size() == 2 ? arith(ArithmeticExpr.Operator.INT_DIVIDE, c.arg(0), c.arg(1))\n",
         "        register(\"div_p31_80\", c -> c.size() == 2 ? arith(ArithmeticExpr.Operator.INT_DIVIDE, c.arg(0), c.arg(1)) // REVERTED P31-80\n"),
    ],
    "P31-81": [
        (REWRITER, "            return rewriteDecimalIntDivide(left, right, ctx);\n",
         "            return null; // REVERTED P31-81\n"),
    ],
    "P31-82": [
        (BUILDER, "        if (!orderBy.isEmpty() && endsAtPeer(call, frame)) {\n",
         "        if (false) { // REVERTED P31-82\n"),
    ],
    "P31-83": [
        (RELATION, "            if (hasOrganization || !(relation.hasOrderByClause() || relation.hasLimit())) {\n",
         "            if (true) { // REVERTED P31-83\n"),
    ],
    "P31-84": [
        (BUILDER, "                    && (keys.get(0).equalsIgnoreCase(argument) || isStringCastOf(argument, keys.get(0)));\n",
         "                    && keys.get(0).equalsIgnoreCase(argument); // REVERTED P31-84\n"),
    ],
    "P31-85": [
        (BUILDER, "        Expr input = SparkFunctionRewriter.listaggInput(args.get(0), call, distinctOrderKey);\n",
         "        Expr input = args.get(0); // REVERTED P31-85\n"),
    ],
    "P31-86": [
        (STATEMENT, "            root.setOuterCtes(ctx.ctes());\n",
         "            root.setOuterCtes(null); // REVERTED P31-86\n"),
    ],
    "P31-87": [
        (STRINGS, "            register(name, c -> c.size() == 2 ? (isEmptyLiteral(c.arg(0)) ? c.arg(1) : fn(c.name(), c.arg(1), c.arg(0)))\n",
         "            register(name, c -> c.size() == 2 ? (false ? c.arg(1) : fn(c.name(), c.arg(1), c.arg(0))) // REVERTED P31-87\n"),
        (STRINGS, "        register(\"btrim\", c -> c.size() == 2 && isEmptyLiteral(c.arg(1)) ? c.arg(0)\n",
         "        register(\"btrim\", c -> false ? c.arg(0) // REVERTED P31-87\n"),
    ],
    "P31-89": [
        (EXPRANALYZER, "            node.setChild(0, ExpressionAnalyzer.analyzeExpression(node.getChild(0), this.analyzeState, lambdaScope,\n",
         "            node.getChild(0).equals(ExpressionAnalyzer.analyzeExpression(node.getChild(0), this.analyzeState, lambdaScope, // REVERTED P31-89\n"),
    ],
    "P31-90": [
        (RELTRANSFORMER, "                        session, cteContext, leftOpt, subqueryPlaceholders, !keepsLeftRows);\n",
         "                        session, cteContext, leftOpt, subqueryPlaceholders, true); // REVERTED P31-90\n"),
        (RELTRANSFORMER, "                        session, cteContext, rightOpt, subqueryPlaceholders, !keepsRightRows);\n",
         "                        session, cteContext, rightOpt, subqueryPlaceholders, true); // REVERTED P31-90 right\n"),
    ],
    "P31-92": [
        (NORMALIZECOUNT, "        if (having != null && new ColumnRefSet(agg.getAggregations().keySet()).containsAll(having.getUsedColumns())) {\n",
         "        if (false && new ColumnRefSet(agg.getAggregations().keySet()).containsAll(having.getUsedColumns())) { // REVERTED P31-92\n"),
    ],
    "P31-93": [
        (RELATIONFIELDS,
         "            return resolved.stream().filter(input -> input.canResolve(name)).collect(toImmutableList());\n",
         "            return resolved.stream().filter(input -> !input.isUsingHidden() && input.canResolve(name)) // REVERTED P31-93\n"
         "                    .collect(toImmutableList());\n"),
        (SELECTANALYZER,
         "                fields = fields.stream().filter(field -> field.isVisible() || (qualifiedStar && field.isUsingHidden()))\n",
         "                fields = fields.stream().filter(field -> field.isVisible()) // REVERTED P31-93\n"),
    ],
    "P31-94": [
        (SCALARAPPLYANALYTIC, "        return applyOp.isScalar() && applyOp.getPredicate() == null\n",
         "        return applyOp.isScalar() // REVERTED P31-94\n"),
    ],
    "P31-95": [
        (QUERYTRANSFORMER,
         "                && scope.getRelationFields().resolveFields(slot).size() > 1;\n",
         "                && scope.getRelationFields().resolveFields(slot).size() > 1 && false; // REVERTED P31-95\n"),
    ],
    "P31-96": [
        (RELTRANSFORMER, "            if (onScopeId.equals(correlatedFieldId.getRelationId())) {\n",
         "            if (false && onScopeId.equals(correlatedFieldId.getRelationId())) { // REVERTED P31-96\n"),
    ],
    "P31-97": [
        (SELECTANALYZER, "        boolean orderByFallsBack = !selectList.isDistinct() && SparkClauseNames.orderByReadsFromOnAmbiguity(sortClause);\n",
         "        boolean orderByFallsBack = false; // REVERTED P31-97\n"),
    ],
    "P31-98": [
        (SELECTANALYZER, "        if (field.getRelationAlias() == null || field.getType().isStructType()\n",
         "        if (true || field.getRelationAlias() == null || field.getType().isStructType() // REVERTED P31-98\n"),
    ],
    "P31-99": [
        (CASTNESTED,
         "    if (orig_column->is_constant()) {\n        return ConstColumn::create(std::move(casted_struct), orig_column->size());\n",
         "    if (false && orig_column->is_constant()) { // REVERTED P31-99\n"
         "        return ConstColumn::create(std::move(casted_struct), orig_column->size());\n"),
    ],
    "P31-100": [
        (REDUCECAST, "        if (isValueChangingCast(grandChild, child)) {\n",
         "        if (false && isValueChangingCast(grandChild, child)) { // REVERTED P31-100\n"),
    ],
    "P31-101": [
        (SETOPS, "            Set<Field> sparkUsedFields = SparkDialectHooks.pivotUsedFields(node, analyzeState, queryScope);\n",
         "            Set<Field> sparkUsedFields = null; // REVERTED P31-101\n"),
    ],
    "P31-102": [
        (RELATION, "        if (having != null && groupBy == null && (ctx.fromClause() != null || where != null)\n",
         "        if (false && having != null && groupBy == null // REVERTED P31-102\n"),
    ],
    "P31-103": [
        (BUILDER, "        if (!stars.isEmpty() && !star) {\n",
         "        if (false) { // REVERTED P31-103\n"),
    ],
    "P31-104": [
        (HOOKS, "            SparkLateralAliases.resolve(select, sourceScope);\n",
         "            // REVERTED P31-104\n"),
    ],
    "P31-105": [
        (RELATION,
         "        if ((isGlobalAggregate(ctx.aggregationClause()) || SparkGroupingClauses.hasOnlyEmptySets(groupBy))\n",
         "        if (false && SparkGroupingClauses.hasOnlyEmptySets(groupBy) // REVERTED P31-105\n"),
    ],
    "P31-106": [
        (HOOKS, "                || (select.getHaving() != null && !SparkGroupingClauses.isOneRow(select))) {\n",
         "                || select.getHaving() != null) { // REVERTED P31-106\n"),
    ],
    "P31-107": [
        (GROUPING, "            both.setDialectContext(having.getDialectContext());\n",
         "            // REVERTED P31-107\n"),
    ],
    "P31-108": [
        (GROUPING, "        if (expr instanceof Subquery || expr instanceof LambdaFunctionExpr) {\n",
         "        if (expr instanceof Subquery || false && expr instanceof LambdaFunctionExpr) { // REVERTED P31-108\n"),
    ],
    "P31-109": [
        (FLOATING,
         "        if (node.getChildren().size() == 2 && SparkComplexComparisons.isComparable(node.getChild(0).getType())) {\n",
         "        if (false && SparkComplexComparisons.isComparable(node.getChild(0).getType())) { // REVERTED P31-109\n"),
    ],
    "P31-110": [
        (HOOKS, "                if (complex != null) {\n",
         "                if (false && complex != null) { // REVERTED P31-110\n"),
    ],
    "P31-111": [
        (FLOATING, "        boolean complex = SparkComplexComparisons.isComparable(value.getType());\n",
         "        boolean complex = false; // REVERTED P31-111\n"),
    ],
    "P31-112": [
        (COMPLEX, "        boolean joinKey = op.isEquivalence() && mayBeJoinKey(left, right);\n",
         "        boolean joinKey = false && mayBeJoinKey(left, right); // REVERTED P31-112\n"),
    ],
    "P31-113": [
        (COMPLEXBE, "constexpr int kNullsFirst = -1;\n",
         "constexpr int kNullsFirst = 1; // REVERTED P31-113\n"),
        (COMPLEXBE, "        return static_cast<int>(right_null) - static_cast<int>(left_null);\n",
         "        return static_cast<int>(left_null) - static_cast<int>(right_null); // REVERTED P31-113\n"),
    ],
    "P31-114": [
        (COMPLEXBE, "        append_bytes(spark_kernels::normalize_floating(static_cast<double>(values[row])), key);\n",
         "        append_bytes(static_cast<double>(values[row]), key); // REVERTED P31-114\n"),
    ],
    "P31-115": [
        (NEGATE, "            negated.setDialectContext(expr.getDialectContext());\n",
         "            negated.setDialectContext(null); // REVERTED P31-115\n"),
    ],
    "P31-116": [
        (QUERYTRANSFORMER, "            if (key.isConstant() || !SparkFloatingKeys.isFloatingKey(key.getType())) {\n",
         "            if (key.isConstant() || !SparkFloatingKeys.isFloating(key.getType())) { // REVERTED P31-116\n"),
    ],
    "P31-117": [
        (QUERYTRANSFORMER,
         "        Map<ColumnRefOperator, ColumnRefOperator> normalizedKeys = normalizeFloatingKeys(subOpt, groupByExpressions);\n",
         "        Map<ColumnRefOperator, ColumnRefOperator> normalizedKeys = groupingSetsList != null // REVERTED P31-117\n"
         "                ? new HashMap<>() : normalizeFloatingKeys(subOpt, groupByExpressions);\n"),
    ],
    "P31-118": [
        (RELTRANSFORMER, "        queryTransformer.useFloatingKeysOf(node);   // Spark dialect, see SparkFloatingKeys\n",
         "        // REVERTED P31-118\n"),
    ],
    "P31-119": [
        (RELTRANSFORMER,
         "        if (outputs.stream().noneMatch(c -> SparkFloatingKeys.isFloatingKey(c.getType()))) {\n",
         "        if (outputs.stream().noneMatch(c -> SparkFloatingKeys.isFloating(c.getType()))) { // REVERTED P31-119\n"),
    ],
    "P31-120": [
        (HOOKS, "            boolean nested = SparkComplexComparisons.hasFloatingKey(type);\n",
         "            boolean nested = false; // REVERTED P31-120\n"),
        (REWRITER,
         "                    : SparkComplexComparisons.hasFloatingKey(arg.getType()) ? FunctionSet.SPARK_COMPLEX_KEY : null;\n",
         "                    : null; // REVERTED P31-120\n"),
    ],
    "P31-121": [
        (FLOATINGKEYS, "        if (nullAwareAntiJoin && !(isFloating(value) && isFloating(list))) {\n",
         "        if (!(isFloating(value) && isFloating(list))) { // REVERTED P31-121\n"),
    ],
    "P31-122": [
        (USINGEQUALITY, "        return join.getDialectContext() instanceof SparkSemantics semantics\n",
         "        return false && join.getDialectContext() instanceof SparkSemantics semantics // REVERTED P31-122\n"),
    ],
    "P31-123": [
        (USINGEQUALITY, "        if (isStruct(leftType) && isStruct(rightType) && leftField.getScope() == left",
         "        if (false /* REVERTED P31-123 */ && isStruct(rightType) && leftField.getScope() == left"),
    ],
    "P31-124": [
        (FLOATINGKEYS, "        Type type = !isSpark(join) ? null : keyType(left.getType(), right.getType(),\n",
         "        Type type = true ? null : keyType(left.getType(), right.getType(), // REVERTED P31-124\n"),
    ],
    "P31-125": [
        (RELATION, "        join.setDialectContext(SparkSemantics.current());\n",
         "        // REVERTED P31-125\n"),
    ],
    "P31-126": [
        (EXISTSHAVING, "        if (outerColumns.isEmpty()\n",
         "        if (true || outerColumns.isEmpty() // REVERTED P31-126\n"),
    ],
    "P31-127": [
        (EXISTSHAVING, "                || !isAggregateOfOneRow(select) || !mayHoldForNoRows(select, columnRefFactory)) {\n",
         "                || !isAggregateOfOneRow(select)) { // REVERTED P31-127\n"),
    ],
    "P31-128": [
        (EXISTSHAVING, "        return exists.isNotExists() ? CompoundPredicateOperator.not(value) : value;\n",
         "        return false ? CompoundPredicateOperator.not(value) : value; // REVERTED P31-128\n"),
    ],
    "P31-129": [
        (COMPLEXBE, "    normalize_in_place(result.get());\n",
         "    if (false) normalize_in_place(result.get()); // REVERTED P31-129\n"),
    ],
    "P31-130": [
        (QUERYTRANSFORMER, "        return normalized.isEmpty() ? columns : columns.stream()\n",
         "        return true ? columns : columns.stream() // REVERTED P31-130\n"),
        (QUERYTRANSFORMER,
         "                mapping.getFieldMappings().replaceAll(column -> normalized.getOrDefault(column, column));\n",
         "                // REVERTED P31-130\n"),
    ],
    "P31-131": [
        (QUERYTRANSFORMER,
         '                mapping.getExpressionToColumns().replaceAll((expr, column) -> normalized.getOrDefault(column, column));\n',
         '                // REVERTED P31-131\n                for (Expr expr : outputExpressions) {\n                    ScalarOperator column = SqlToScalarOperatorTranslator.translate(expr, mapping, columnRefFactory);\n                    if (normalized.containsKey(column)) {\n                        mapping.put(expr, normalized.get(column));\n                    }\n                }\n'),
    ],
    "P31-132": [
        (B33TRANSLATOR, "            boolean nullAwareAntiJoin = node.isNotIn() && context.useSemiAnti\n",
         "            boolean nullAwareAntiJoin = node.isNotIn() // REVERTED P31-132\n"),
    ],
    "P31-133": [
        (B33TRANSLATOR, "                    && subqueryPlan.getCorrelation().isEmpty()\n                    && !leftColRef",
         "                    // REVERTED P31-133\n                    && !leftColRef"),
    ],
    "P31-134": [
        (B33TRANSLATOR, "                    && !leftColRef.getUsedColumns().isEmpty();\n",
         "                    && true; // REVERTED P31-134\n"),
    ],
    "P31-135": [
        (B33TRANSLATOR, "            return sparkExists ? ",
         "            return false ? /* REVERTED P31-135 */ "),
    ],
    "P31-138": [
        (INSUBQUERIES, "        if (staysInJoin && (ofConstant ? !node.isNotIn() : !SparkSemantics.of(node).isV42())) {\n",
         "        if (false) { // REVERTED P31-138\n"),
    ],
    "P31-139": [
        (INSUBQUERIES, "ofNull = staysInJoin && node.isNotIn() ? ", "ofNull = false ? /* REVERTED P31-139 */ "),
    ],
    "P31-140": [
        (B33RELATION, "        return readsLeft && (readsRight || keepsLeftRows)",
         "        return readsLeft && (keepsLeftRows) /* REVERTED P31-140 */"),
    ],
    "P31-141": [
        (B33RELATION, "        if (onPredicate == null && !node.getJoinOp().isAnyInnerJoin() && !node.getJoinOp().isCrossJoin()) {\n",
         "        if (false) { // REVERTED P31-141\n"),
    ],
    "P31-142": [
        (INSUBQUERIES, "        return slotRefs.isEmpty() && (join.isOuterJoin()",
         "        return false && (join.isOuterJoin() /* REVERTED P31-142 */"),
    ],
    "P31-143": [
        (B33TRANSLATOR, "            boolean ofConstant = leftColRef.getUsedColumns().isEmpty();\n",
         "            boolean ofConstant = false; // REVERTED P31-143\n"),
    ],
    "P31-137": [
        (B33TRANSLATOR, "                    && !leftColRef.isConstantNull();\n",
         "                    && true; // REVERTED P31-137\n"),
    ],
    "P31-136": [
        (INSUBQUERIES, "        if (!reachesInSubquery(expr)) {\n            return null;\n",
         "        if (true || !reachesInSubquery(expr)) { // REVERTED P31-136\n            return null;\n"),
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
