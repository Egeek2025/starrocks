#!/usr/bin/env python3
"""Revert (off) or restore (on) the batch 6 change (audit-b6-sum.md) for the revert-must-fail check.

Usage: toggle-fixes-e.py on|off [E1|E2|E3|E4|E5 ...]   (no item: all of them)
E1: a DECIMAL(p <= 28) sum/avg runs the native aggregates with the Spark check of the final value
(SparkNativeDecimalAggregates, called from SparkDialectHooks.afterVisit). Off keeps the new class, the gate of
SparkDialectHooks.isSparkExpr and the typing branch of SparkDecimalFunctions in place (they still compile and are
inert without the calls) and only takes the two calls out of afterVisit, so the analysis keeps spark_sum/spark_avg
as before batch 6.
E2: the guard of P4 (audit-b6-sum.md): an argument that can raise keeps spark_sum/spark_avg. Off replaces the
guard condition by false, so such an argument runs the native aggregate as well; with E1 on that turns
SparkNativeDecimalAggregateTest#testRaisingArgumentKeepsTheSparkAggregate and
#testDecimalArithmeticThatCanRaiseKeepsTheSparkAggregate red.
E3: the exemption of the guard (P7): a DECIMAL + - * without the precision loss adjustment and a DECIMAL division
by a non zero constant without it are not counted as raising. Off counts them again, so the ANSI q4 and q11 keep
spark_sum (SparkTPCDSPlanTest) and SparkNativeDecimalAggregateTest#testExactDecimalArithmeticIsExempt turns red.
E4: the statistics of the checked sum (audit-b6-sum.md section 1.4): spark_decimal_check(CAST(sum AS DECIMAL128),
...) has the statistics of the sum column. Off gives it the CAST estimate (16 bytes a row), the q4 and q11 CTE is
inlined with cbo_push_down_aggregate_mode = 1 (SparkTPCDSPlanTest q4, q11 red) and
SparkStatisticsEquivalentsTest#testCheckedSumHasTheStatisticsOfTheSumColumn turns red.
E5: the argument of the native sum/count (audit-b6-sum.md section 1.4): the DECIMAL32 storage of a Spark + - *
result is widened to DECIMAL64. Off (both call sites) sums the DECIMAL32 again: the q11 CTE is inlined with
cbo_push_down_aggregate_mode = 1 (SparkTPCDSPlanTest q11 red) and
SparkNativeDecimalAggregateTest#testDecimal32ArithmeticIsSummedAsDecimal64 turns red.
The A, C and D rounds have their own scripts (toggle-fixes.py, toggle-fixes-c.py,
toggle-fixes-d.py).
"""
import os
import sys

WT = os.path.abspath(os.path.join(os.path.dirname(__file__), *[".."] * 6))
SP = os.path.join(WT, "fe/fe-core/src/main/java/com/starrocks/connector/parser/spark")
EDITS = {
    "E1": [
        (SP + "/SparkDialectHooks.java",
         "            Expr nativeAggregate = SparkNativeDecimalAggregates.rewriteAggregate(call,\n"
         "                    bridge.rewriteContext(call.getSparkSemantics()));",
         "            Expr nativeAggregate = null; // REVERTED SparkNativeDecimalAggregates.rewriteAggregate(call,\n"
         "            // REVERTED     bridge.rewriteContext(call.getSparkSemantics()));"),
        (SP + "/SparkDialectHooks.java",
         "            Expr nativeWindow = SparkNativeDecimalAggregates.rewriteAnalytic(analytic,\n"
         "                    bridge.rewriteContext(analytic.getFnCall().getSparkSemantics()));",
         "            Expr nativeWindow = null; // REVERTED SparkNativeDecimalAggregates.rewriteAnalytic(analytic,\n"
         "            // REVERTED     bridge.rewriteContext(analytic.getFnCall().getSparkSemantics()));"),
    ],
    "E2": [
        (SP + "/function/SparkNativeDecimalAggregates.java",
         "        if (mayRaise(value)) {",
         "        if (false /* REVERTED mayRaise(value) */) {"),
    ],
    "E3": [
        (SP + "/function/SparkNativeDecimalAggregates.java",
         "        boolean exempt = expr instanceof FunctionCallExpr && provablyCannotRaise((FunctionCallExpr) expr);",
         "        boolean exempt = false; // REVERTED expr instanceof FunctionCallExpr && provablyCannotRaise(expr)"),
    ],
    "E4": [
        (SP + "/plan/SparkStatisticsEquivalents.java",
         "            return checkedValue(args.get(0));",
         "            return args.get(0); // REVERTED checkedValue(args.get(0))"),
    ],
    "E5": [
        (SP + "/function/SparkNativeDecimalAggregates.java",
         "        Expr value = aggregateArgument(call.getChild(0), ctx);",
         "        Expr value = call.getChild(0); // REVERTED aggregateArgument(call.getChild(0), ctx)"),
    ],
}
mode = sys.argv[1] if len(sys.argv) > 1 else ""
assert mode in ("on", "off"), __doc__
items = sys.argv[2:] or list(EDITS)
for item in items:
    for path, on, off in EDITS[item]:
        s = open(path).read()
        src, dst = (off, on) if mode == "on" else (on, off)
        if dst in s:
            continue
        assert src in s, (item, path, src)
        open(path, "w").write(s.replace(src, dst))
print("E fixes", mode, " ".join(items))
