#!/usr/bin/env python3
"""Revert (off) or restore (on) the batch 16 changes (audit-b16.md, batch16-leftovers.md) for the revert-must-fail
check.

Usage: toggle-fixes-p.py on|off [P2 ...]   (no item: all of them). P2, P4-P7, P11 and P14 are frontend (cycle.sh
revert), P8-P10 and P12 backend (cycle.sh revert-be). P1, P3 and P13 are retired (second round, audit-b16.md 4.1): the
FLOAT/DOUBLE product went back to the native multiplication, the backend spark_multiply(DOUBLE) and the frontend fold
of it were removed; the numbers are not reused.
P2 the FLOAT/DOUBLE unary minus (1.1): -f is the native (-1) * f again, not negative(f):
   SparkB16LeftoversTest.testFloatingNegationKeepsTheSignAndProductsStayNative and .testBatchFunctionsInAView turn
   red.
P4 the literal types of a view (1.2): SparkViewDefinitions prints every literal as before (no type):
   SparkB16LeftoversTest.testViewLiteralsKeepTheirTypes and the batch 15
   SparkP0FunctionsTest.testStructLiteralsKeepTheirTypesInAView (whose code, keepStructLiteralTypes, batch 16 removed;
   N6 of toggle-fixes-n.py is retired) turn red.
P5 map() (1.3): the Spark map constructor stays the native MapExpr (the last of a repeated key, a NULL key accepted):
   SparkB16LeftoversTest.testMapAndMapFromArraysRunTheSparkFunction and .testBatchFunctionsInAView turn red.
P6 map_from_arrays (1.3): the parse time rule is not registered, the native map_from_arrays runs:
   SparkB16LeftoversTest.testMapAndMapFromArraysRunTheSparkFunction and .testBatchFunctionsInAView turn red.
P7 size() of a constructor (1.3): size(map(...)) / size(array(...)) / cardinality(...) are not counted at parse time:
   SparkB16LeftoversTest.testSizeOfAConstructorIsTheElementCount turns red.
P8 (backend) the 4.2 -0.0 comparison of spark_map_from_arrays: the keys are compared as written in 4.2 as well:
   SparkMapFunctionsTest.mapFromArraysNegativeZeroKeysByVersion turns red.
P9 (backend) the normalized key of a 4.2 map() of constants: the key is kept as written:
   SparkMapFunctionsTest.mapFromArraysNegativeZeroKeysByVersion turns red.
P10 (backend) the key checks of spark_map_from_arrays (NULL_MAP_KEY, DUPLICATED_MAP_KEY): not made:
   SparkMapFunctionsTest.mapFromArraysChecksTheKeys and .mapFromArraysNegativeZeroKeysByVersion turn red.
P11 the CAST of an ARRAY/MAP/STRUCT to STRING (1.4): not rewritten, the native cast rejects it:
   SparkB16LeftoversTest.testComplexCastToStringRunsTheSparkFunction and .testBatchFunctionsInAView turn red.
P12 (backend) spark_complex_to_string: off rejects every call: SparkComplexToStringTest.* turn red.
P14 the lookup of a map(...) constructor (batch 16 follow-up, audit-b16.md 4.5): map(...)[k] builds the map again
   (DUPLICATED_MAP_KEY / NULL_MAP_KEY of a column) instead of the CASE of Spark's optimizer:
   SparkB16LeftoversTest.testTheLookupOfAConstructorIsACase turns red.
The off states compile: P2, P5, P7, P8, P9 and P14 put a constant before a condition, P12 a runtime condition (the
code after the early return stays reachable, as L4 of toggle-fixes-l.py), P4 and P11 assign null, P6 and P10 comment
a statement out. P4, P6, P10 and P11 leave an unused method or variable, which only checkstyle notices; checkstyle runs
on the on state. Every on string is checked not to be a substring of its off string, so a repeated on or off is
skipped.
"""
import os
import sys

WT = os.path.abspath(os.path.join(os.path.dirname(__file__), *[".."] * 6))
SPARK = os.path.join(WT, "fe/fe-core/src/main/java/com/starrocks/connector/parser/spark")
REWRITER = os.path.join(SPARK, "function/SparkFunctionRewriter.java")
HOOKS = os.path.join(SPARK, "SparkDialectHooks.java")
VIEWS = os.path.join(SPARK, "SparkViewDefinitions.java")
P0 = os.path.join(SPARK, "function/SparkP0Functions.java")
COLLECTIONS = os.path.join(SPARK, "function/SparkCollectionFunctions.java")
BE = os.path.join(WT, "be/src/exprs")

EDITS = {
    "P2": [
        (REWRITER, "        if (operand.getType().isFloatingPointType() && !operand.isConstant()) {\n",
         "        if (false /* REVERTED P2 */ && operand.getType().isFloatingPointType() && !operand.isConstant()) {\n"),
    ],
    "P4": [
        (VIEWS, "            String typed = typedLiteral(node, typedIntegers.contains(node));\n",
         "            String typed = null; // REVERTED P4\n"),
    ],
    "P5": [
        (HOOKS, "        if (expr instanceof MapExpr map && map.getDialectContext() instanceof SparkSemantics semantics) {\n",
         "        if (false /* REVERTED P5 */ && expr instanceof MapExpr map\n"
         "                && map.getDialectContext() instanceof SparkSemantics semantics) {\n"),
    ],
    "P6": [
        (P0, "        register(\"map_from_arrays\", SparkP0Functions::mapFromArrays);\n",
         "        // REVERTED P6 register(\"map_from_arrays\", SparkP0Functions::mapFromArrays);\n"),
    ],
    "P7": [
        (COLLECTIONS, "    private static Expr constructorSize(Spark2SRFunctionCallTransformer.Call c) {\n"
                      "        if (c.size() != 1) {\n",
         "    private static Expr constructorSize(Spark2SRFunctionCallTransformer.Call c) {\n"
         "        if (true /* REVERTED P7 */ || c.size() != 1) {\n"),
    ],
    "P8": [
        (BE + "/spark_map_functions.cpp",
         "            mode == DigitMode::SHORTEST ? normalized_keys(key_type, input_keys) : input_keys;\n",
         "            false /* REVERTED P8 */ && mode == DigitMode::SHORTEST ? normalized_keys(key_type, input_keys)\n"
         "                                                                 : input_keys;\n"),
    ],
    "P9": [
        (BE + "/spark_map_functions.cpp",
         "    const ColumnPtr& stored_keys = constant_map ? compared_keys : input_keys;\n",
         "    const ColumnPtr& stored_keys = false /* REVERTED P9 */ && constant_map ? compared_keys : input_keys;\n"),
    ],
    "P10": [
        (BE + "/spark_map_functions.cpp",
         "        RETURN_IF_ERROR(check_map_keys(context, key_type, compared_keys, input_keys, hashes.get(), begin, end, mode));\n",
         "        // REVERTED P10 RETURN_IF_ERROR(check_map_keys(context, key_type, compared_keys, input_keys, hashes.get(),\n"
         "        //         begin, end, mode));\n"),
    ],
    "P11": [
        (REWRITER, "        Expr complexString = complexToString(node, ctx);\n",
         "        Expr complexString = null; // REVERTED P11\n"),
    ],
    "P12": [
        (BE + "/spark_json_functions.cpp",
         "    constexpr const char* kName = \"spark_complex_to_string\";\n    if (columns.size() != 2) {\n",
         "    constexpr const char* kName = \"spark_complex_to_string\";\n"
         "    if (!columns.empty() /* REVERTED P12 */ || columns.size() != 2) {\n"),
    ],
    "P14": [
        (HOOKS, "            if (map != null) {\n"
                "                return SparkFunctionRewriter.rewriteMapConstructorLookup(element, bridge.rewriteContext(map));\n",
         "            if (false /* REVERTED P14 */ && map != null) {\n"
         "                return SparkFunctionRewriter.rewriteMapConstructorLookup(element, bridge.rewriteContext(map));\n"),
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
print("P fixes", mode, " ".join(items))
