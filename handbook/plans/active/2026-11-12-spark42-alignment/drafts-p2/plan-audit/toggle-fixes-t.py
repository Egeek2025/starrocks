#!/usr/bin/env python3
"""Revert (off) or restore (on) the batch 21 fix (audit-b21.md, batch21-float-hash-group.md) for the revert-must-fail check.

Usage: toggle-fixes-t.py on|off [T1 ...]   (no item: all of them).
Backend items (cycle.sh revert-be):
T1 be/src/exec/sorting/sort_helper.h: the FLOAT/DOUBLE SorterComparator is a total order with NaN the greatest value.
   off: NaN compares as 0 again. Red: ChunksSorterTest.floating_compare_nan_is_the_greatest,
   ChunksSorterTest.floating_sort_puts_nan_last_ascending_first_descending (and the array tests below, which use it).
T2 be/src/exprs/array_functions.tpp (ArraySort::_sort_column): array_sort of FLOAT/DOUBLE compares with T1's order.
   off: `<`. Red: ArrayFunctionsTest.array_sort_floating_nan_is_the_greatest.
T3 be/src/exprs/spark_math_functions.cpp: spark_float_key / spark_float_naaj_key / spark_normalize_floating normalize.
   off: the raw bits and the value as it is. Red: SparkFloatKeyTest.zeroNanAndNull.
T4 be/src/exprs/agg/maxmin.h: spark_max/spark_min with NaN the greatest value. off: `>` / `<` only (NaN never enters
   max, a group of NaN stays -Infinity / NaN). Red: SparkMaxMinTest.*.
T5 be/src/exprs/array_functions.tpp (SparkArrayMinMax): spark_array_max/min with T1's order. off: `<`.
   Red: ArrayFunctionsTest.spark_array_max_min_floating.
Frontend items (cycle.sh revert, class SparkB21FloatKeysTest):
T6 SparkFloatingComparisons: a join key of two relations compares spark_float_key. off: the native equality.
   Red: testJoinKeysAreNormalized.
T7 QueryTransformer: GROUP BY and DISTINCT keys normalized. off: native keys. Red:
   testGroupDistinctAndPartitionKeysAreNormalized.
T8 RelationTransformer: UNION DISTINCT / INTERSECT / EXCEPT keys normalized. off: native. Red:
   testSetOperationKeysAreNormalized.
T9 SparkDialectHooks: window PARTITION BY keys normalized. off: native. Red:
   testGroupDistinctAndPartitionKeysAreNormalized (the window line; with T7 on).
T10 SqlToScalarOperatorTranslator: IN / NOT IN subquery keys. off: native. Red: testSubqueryAndCountDistinctKeys.
T11 SparkFunctionRewriter: count(DISTINCT FLOAT/DOUBLE) counts spark_float_key. off: native. Red:
   testSubqueryAndCountDistinctKeys (with T10 on).
T12 SparkFunctionRewriter: max/min -> spark_max/spark_min, array_max/array_min -> spark_array_max/min. off: native.
   Red: testMaxMinAndArrayMaxMin.
T13 QueryAnalyzer.visitJoin keeps the analyzed ON predicate (a Spark rewrite of its root, such as the single join key
   of T6, was dropped). off: the return value is ignored again. Red: testJoinKeysAreNormalized (the single equality
   ON a.tf = b.tf; the key inside an AND stays rewritten).
The off state compiles: the helpers stay (unused private methods and function templates); an off Java condition is
`false && ...` or `if (false)`. Every on string is checked not to be a substring of its off string, so a repeated on or
off is skipped.
"""
import os
import sys

WT = os.path.abspath(os.path.join(os.path.dirname(__file__), *[".."] * 6))
SORT = os.path.join(WT, "be/src/exec/sorting/sort_helper.h")
ARR = os.path.join(WT, "be/src/exprs/array_functions.tpp")
MATH = os.path.join(WT, "be/src/exprs/spark_math_functions.cpp")
MAXMIN = os.path.join(WT, "be/src/exprs/agg/maxmin.h")
SPARK = "fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/"
FLOATING = os.path.join(WT, SPARK + "function/SparkFloatingComparisons.java")
REWRITER = os.path.join(WT, SPARK + "function/SparkFunctionRewriter.java")
HOOKS = os.path.join(WT, SPARK + "SparkDialectHooks.java")
TRANSFORMER = "fe/fe-core/src/main/java/com/starrocks/sql/optimizer/transformer/"
QUERY = os.path.join(WT, TRANSFORMER + "QueryTransformer.java")
RELATION = os.path.join(WT, TRANSFORMER + "RelationTransformer.java")
TRANSLATOR = os.path.join(WT, TRANSFORMER + "SqlToScalarOperatorTranslator.java")
ANALYZER = os.path.join(WT, "fe/fe-core/src/main/java/com/starrocks/sql/analyzer/QueryAnalyzer.java")

EDITS = {
    "T1": [
        (SORT, "        const bool lhs_nan = std::isnan(lhs);\n"
               "        const bool rhs_nan = std::isnan(rhs);\n"
               "        if (lhs_nan || rhs_nan) {\n"
               "            return lhs_nan == rhs_nan ? 0 : (lhs_nan ? 1 : -1);\n"
               "        }\n",
         "        // REVERTED T1\n"
         "        lhs = std::isnan(lhs) ? 0 : lhs;\n"
         "        rhs = std::isnan(rhs) ? 0 : rhs;\n"),
    ],
    "T2": [
        (ARR, "        if constexpr (lt_is_float<LT>) {\n"
              "            // Batch 21 (audit-b21.md T2)",
         "        if constexpr (false) { // REVERTED T2\n"
         "            // Batch 21 (audit-b21.md T2)"),
    ],
    "T3": [
        (MATH, "    if (std::isnan(widened)) {\n"
               "        widened = std::numeric_limits<double>::quiet_NaN();\n"
               "    } else if (NormalizeZero && widened == 0.0) {\n"
               "        widened = 0.0;\n"
               "    }\n",
         "    // REVERTED T3 key\n"),
        (MATH, "[](CppType value) { return spark_kernels::normalize_floating(value); }",
         "[](CppType value) { return value; /* REVERTED T3 normalize */ }"),
    ],
    "T4": [
        (MAXMIN, "        if (std::isnan(right) || (!std::isnan(state.result) && right > state.result)) {\n",
         "        if (right > state.result) { // REVERTED T4 max\n"),
        (MAXMIN, "        if ((std::isnan(state.result) && !std::isnan(right)) || right < state.result) {\n",
         "        if (right < state.result) { // REVERTED T4 min\n"),
    ],
    "T5": [
        (ARR, "                    const int order = SorterComparator<CppType>::compare(value, result);\n",
         "                    const int order = value < result ? -1 : (result < value ? 1 : 0); // REVERTED T5\n"),
    ],
    "T6": [
        (FLOATING, "            return keyEquality(op, left, right, ctx);\n",
         "            return null; // REVERTED T6\n"),
    ],
    "T7": [
        (QUERY, "                ? normalizeFloatingKeys(subOpt, groupByExpressions) : Map.of();\n",
         "                ? Map.<Expr, ColumnRefOperator>of() : Map.of(); // REVERTED T7 group by\n"),
        (QUERY, "            if (sparkFloatingKeys) {\n"
                "                // batch 21: SELECT DISTINCT",
         "            if (false) { // REVERTED T7 distinct\n"
         "                // batch 21: SELECT DISTINCT"),
    ],
    "T8": [
        (RELATION, "        boolean normalizeFloatingKeys = SparkFloatingKeys.isSpark(setOperationRelation)\n",
         "        boolean normalizeFloatingKeys = false && SparkFloatingKeys.isSpark(setOperationRelation) // REVERTED T8\n"),
    ],
    "T9": [
        (HOOKS, "            normalizeFloatingPartitions(analytic, bridge.rewriteContext(analytic.getFnCall().getSparkSemantics()));\n",
         "            // REVERTED T9 window partition\n"),
    ],
    "T10": [
        (TRANSLATOR, "            if (SparkSemantics.of(node) != null && SparkFloatingKeys.isFloating(leftColRef.getType())\n",
         "            if (false && SparkSemantics.of(node) != null && SparkFloatingKeys.isFloating(leftColRef.getType()) // REVERTED T10\n"),
    ],
    "T11": [
        (REWRITER, "                return rewriteCountDistinctFloating(node, args, ctx);\n",
         "                return false && rewriteCountDistinctFloating(node, args, ctx); // REVERTED T11\n"),
    ],
    "T12": [
        (REWRITER, "                return rewriteFloatingMaxMin(node, args, \"max\".equals(name) ? FunctionSet.SPARK_MAX\n",
         "                return false && rewriteFloatingMaxMin(node, args, \"max\".equals(name) ? FunctionSet.SPARK_MAX // REVERTED T12\n"),
        (REWRITER, "                return rewriteFloatingArrayMaxMin(node, args, \"array_max\".equals(name) ? FunctionSet.SPARK_ARRAY_MAX\n",
         "                return false && rewriteFloatingArrayMaxMin(node, args, \"array_max\".equals(name) ? FunctionSet.SPARK_ARRAY_MAX // REVERTED T12\n"),
    ],
    "T13": [
        (ANALYZER, "                if (analyzedJoinEqual != joinEqual) {\n",
         "                if (false && analyzedJoinEqual != joinEqual) { // REVERTED T13\n"),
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
print("T fixes", mode, " ".join(items))
