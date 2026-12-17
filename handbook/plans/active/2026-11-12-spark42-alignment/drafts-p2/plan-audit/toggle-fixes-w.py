#!/usr/bin/env python3
"""Revert (off) or restore (on) the batch 24 fixes (audit-b24.md section 13, batch24-size-constructor.md) for the
revert-must-fail check.

Usage: toggle-fixes-w.py on|off [W1 ...]   (no item: all of them).
Frontend items only (cycle.sh revert, class SparkB24SizeConstructorTest), all in SparkConstructorSize:
W1 folds: the size folds only when Spark's hasNoSideEffect holds. off: every constructor folds (the batch 16 rule).
   Red: testComputedElementsBuildTheConstructor, testCastsFoldOutsideAnsiOnly, testAnsiImplicitCasts,
   testConstantPartsNextToAColumn.
W2 coerce: the CAST Spark's type coercion adds to an element of another type. off: none. Red: testAnsiImplicitCasts.
W3 folds: when the size reads a column, the constant parts are folded and identity casts dropped, then the rule is
   tried again. off: no second try. Red: testConstantPartsNextToAColumn, testCastsFoldOutsideAnsiOnly (ANSI
   cast(tf as double)).
W4 build: NullPropagation makes a CAST of NULL a NULL literal. off: it stays a CAST. Red:
   testSideEffectFreeElementsFold (ANSI size(map(cast(null as int), 1))).
W5 coalesce: a coalesce left with one argument is the argument. off: a computed call. Red:
   testSideEffectFreeElementsFold (coalesce(tf)).
W6 build: current_date() and the other ComputeCurrentTime / ReplaceCurrentLike functions are literals. off: computed
   calls. Red: testSideEffectFreeElementsFold (current_date()).
W7 isSafeConstant: ANSI arithmetic of constants is evaluated, an overflow is not a safe constant. off: every ANSI
   arithmetic of constants is safe. Red: testConstantPartsNextToAColumn (ANSI 2147483647 + 1).
W8 isSafeConstant: a map of constants is not a safe constant (its evaluation may raise DUPLICATED_MAP_KEY). off: it
   is. Red: testConstantPartsNextToAColumn (map(tf, map(1 + 0, 1, 1, 2))).
W9 defer: a map whose key is a constructor (struct, array, map) is decided at parse time on the written elements,
   since the analysis rejects such a key. off: it goes to the analysis like any other. Red:
   testSideEffectFreeElementsFold (map(named_struct('a', tf), ...) and map(struct(tf), ...) fail the analysis with
   "Map key doesn't support type"), testConstructorKeysAreDecidedAtParseTime.
W10 SparkFunctionRewriter#rewriteSize and the array_size rule of SparkMathAggFunctions: the size of a built
   array(...) constructor runs cardinality, which the optimizer does not fold (FoldConstantsRule#constArrayLength folds
   array_length of an array constructor without evaluating the elements), and array_size of a constructor is size.
   off: array_length, and array_size is array_length. Red: testBuiltArraysAreEvaluated.
Not an item: the resolution of a column (a qualified name, a struct field) is the analyzer's own and has no switch.
The off state compiles: a `true ||` / `false &&` or one more case label. Every on string is checked not to be a
substring of its off string, so a repeated on or off is skipped.
"""
import os
import sys

WT = os.path.abspath(os.path.join(os.path.dirname(__file__), *[".."] * 6))
SPARK = "fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/"
SIZE = os.path.join(WT, SPARK + "function/SparkConstructorSize.java")
REWRITER = os.path.join(WT, SPARK + "function/SparkFunctionRewriter.java")
MATH = os.path.join(WT, SPARK + "function/SparkMathAggFunctions.java")

EDITS = {
    "W1": [
        (SIZE, "        if (hasNoSideEffect(root, ansi)) {\n",
         "        if (true || hasNoSideEffect(root, ansi)) { // REVERTED W1\n"),
    ],
    "W2": [
        (SIZE, "            if (sameType(child.type, common)) {\n",
         "            if (true || sameType(child.type, common)) { // REVERTED W2\n"),
    ],
    "W3": [
        (SIZE, "        if (!root.readsColumn()) {\n",
         "        if (true || !root.readsColumn()) { // REVERTED W3\n"),
    ],
    "W4": [
        (SIZE, "            return child.kind == Kind.NULL ? Node.leaf(Kind.NULL, type, e) : new Node(Kind.CAST, type, list(child), e);\n",
         "            return false && child.kind == Kind.NULL ? Node.leaf(Kind.NULL, type, e)\n"
         "                    : new Node(Kind.CAST, type, list(child), e); // REVERTED W4\n"),
    ],
    "W5": [
        (SIZE, "        return args.size() == 1 ? args.get(0) : new Node(Kind.COMPUTED, type, args, e);\n",
         "        return false && args.size() == 1 ? args.get(0) : new Node(Kind.COMPUTED, type, args, e); // REVERTED W5\n"),
    ],
    "W6": [
        (SIZE, "        if (e instanceof LiteralExpr || isFunction(e, CURRENT_FUNCTIONS)) {\n",
         "        if (e instanceof LiteralExpr || false && isFunction(e, CURRENT_FUNCTIONS)) { // REVERTED W6\n"),
    ],
    "W7": [
        (SIZE, "                        && (!ansi || value(node) != null);\n",
         "                        && (true || !ansi || value(node) != null); // REVERTED W7\n"),
    ],
    "W8": [
        (SIZE, "            case ARRAY:\n"
               "            case STRUCT:\n"
               "                return node.children.stream().allMatch(child -> isSafeConstant(child, ansi));\n",
         "            case ARRAY:\n"
         "            case STRUCT:\n"
         "            case MAP: // REVERTED W8\n"
         "                return node.children.stream().allMatch(child -> isSafeConstant(child, ansi));\n"),
    ],
    "W9": [
        (SIZE, "        if (hasConstructorKey(constructor)) {\n",
         "        if (false && hasConstructorKey(constructor)) { // REVERTED W9\n"),
    ],
    "W10": [
        (REWRITER, "                : args.get(0) instanceof ArrayExpr ? FunctionSet.CARDINALITY : \"array_length\";\n",
         "                : false && args.get(0) instanceof ArrayExpr ? FunctionSet.CARDINALITY : \"array_length\"; // REVERTED W10\n"),
        (MATH, "        register(\"array_size\", c -> c.size() == 1 && c.arg(0) instanceof ArrayExpr\n",
         "        register(\"array_size\", c -> false && c.size() == 1 && c.arg(0) instanceof ArrayExpr // REVERTED W10\n"),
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
print("W fixes", mode, " ".join(items))
