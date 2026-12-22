#!/usr/bin/env python3
"""Merge a freshly classified expected dir into tools/spark-compat/sqltest/expected (N89).

merge-expected.py <new dir>          only report
merge-expected.py <new dir> --write  write, and only if every difference is on the list below
"""
import os
import sys

REPO = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), *[".."] * 6))
SQLT = os.path.join(REPO, "tools/spark-compat/sqltest")
sys.path.insert(0, SQLT)
import expected  # noqa: E402

IN = "subquery/in-subquery/"
SETOPS = {"subquery/exists-subquery/exists-joins-and-set-ops", IN + "in-set-operations"}
# (file, idx) whose old row stays: the JVM drops the text of an exception it throws often ("Unknown error"), and a
# LIMIT without ORDER BY returns any rows.
KEEP = {("non-excludable-rule", 3), (IN + "in-limit", 3), (IN + "in-limit", 8), (IN + "in-limit", 15)} | {
    ("subquery/scalar-subquery/scalar-subquery-predicate", i) for i in (53, 54, 55)}


def allowed(old, new):
    f, cat = new["file"], new["category"]
    if cat == "match":
        return "now matches Spark"
    if f == IN + "in-null-semantics" and cat == "known:null-in-empty-subquery":
        return "legacy null-in-empty"
    if f in SETOPS and cat in ("known:error-class", "unsupported:docs-unsupported", old["category"]):
        return "set-op error text"
    if (f, int(new["idx"])) == ("column-resolution-sort", 4) and cat == "unsupported:docs-unsupported":
        return "planner error text"
    return None


def main():
    new_dir, write, bad = sys.argv[1], "--write" in sys.argv[2:], 0
    merged = {}
    for mode in ("s35", "s35a", "s42", "s42a"):
        path = os.path.join(SQLT, "expected", mode + ".tsv")
        old = expected.load_expected(path)
        new = {expected.row_key(r): r for r in expected.load_expected(os.path.join(new_dir, mode + ".tsv"))}
        if {expected.row_key(r) for r in old} != set(new):
            print(f"{mode}: the statements differ")
            bad += 1
            continue
        rows, count = [], {}
        for o in old:
            n = new[expected.row_key(o)]
            # A different row snapshot (row order, today's date) with the same verdict is not a change.
            if all(n[c] == o[c] for c in ("category", "kind", "reason")):
                rows.append(o)
                continue
            why = "kept old row" if (o["file"], int(o["idx"])) in KEEP and n["category"] == o["category"] \
                else allowed(o, n)
            count[why] = count.get(why, 0) + 1
            if why is None:
                bad += 1
                print(f"{mode} NOT ALLOWED {o['file']} idx={o['idx']}: {o['category']} -> {n['category']} {n['sr'][:120]}")
            rows.append(o if why in (None, "kept old row") else n)
        merged[path] = rows
        print(mode, count or "no change")
    if bad:
        sys.exit("STOP: %d differences are not on the list, nothing written" % bad)
    if write:
        for path, rows in merged.items():
            expected.write_expected(path, rows)
    print("OK", "written" if write else "(dry run)")


main()
