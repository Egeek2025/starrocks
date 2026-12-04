#!/usr/bin/env python3
"""Revert (off) or restore (on) the batch 10 fixes (audit-b10.md) for the revert-must-fail check.

Usage: toggle-fixes-i.py on|off [I1 ...]   (no item: all of them)
I1 (backend, cycle.sh revert-be): evaluate_on_rows (be/src/exprs/selective_eval.h) counts a slot the chunk's
MissingColumnProvider can provide (a lazily read parquet column) as present and gathers it from the provided column.
Off counts only the slots the chunk carries, as before batch 10: SparkSelectiveEvalTest
.andOverALazilyReadColumnEvaluatesTheSelectedRows (CAST_INVALID_INPUT from the whole chunk),
.evaluateOnRowsGathersACarriedAndALazilyReadSlot ("slot_id 2 not found"), .evaluateOnRowsReturnsTheErrorOfTheProvider
and .evaluateOnRowsFullSelectionUsesTheOriginalChunkAndItsProvider (nullptr) turn red;
.andOverALazilyReadColumnRaisesForASelectedRow and .evaluateOnRowsWithoutAProviderKeepsTheFormerContract stay green.
The off state compiles: the provider condition becomes false, so the gathering branch is never taken.
Every on string is checked not to be a substring of its off string, so a repeated on or off is skipped.
"""
import os
import sys

WT = os.path.abspath(os.path.join(os.path.dirname(__file__), *[".."] * 6))
BE = os.path.join(WT, "be/src/exprs")
EDITS = {
    "I1": [
        (BE + "/selective_eval.h",
         "        if (chunk->is_slot_exist(slot_id) || (provider != nullptr && provider->can_provide(slot_id))) {",
         "        if (chunk->is_slot_exist(slot_id) || (false /* REVERTED provider != nullptr && "
         "provider->can_provide(slot_id) */)) {"),
    ],
}
BACKEND = ("I1",)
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
print("I fixes", mode, " ".join(items))
