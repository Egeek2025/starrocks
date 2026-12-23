#!/usr/bin/env python3
"""Batch 33: merge freshly classified rows into expected/{s35,s42a}.tsv, only for the statements replay-check listed.

merge-expected.py <new dir> <replay-check dir> [--write]
"""
import os
import re
import sys

REPO = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), *[".."] * 6))
SQLT = os.path.join(REPO, "tools/spark-compat/sqltest")
sys.path.insert(0, SQLT)
import expected  # noqa: E402

bad = 0
for mode in ("s35", "s42a"):
    listed = set()
    for line in open(os.path.join(sys.argv[2], mode + ".check.log")):
        m = re.match(r"(STALE|FAIL) (\S+) idx=(\d+)", line)
        if m:
            listed.add((m[2], int(m[3])))
    path = os.path.join(SQLT, "expected", mode + ".tsv")
    new = {expected.row_key(r): r for r in expected.load_expected(os.path.join(sys.argv[1], mode + ".tsv"))}
    rows, done = [], set()
    for old in expected.load_expected(path):
        key = (old["file"], int(old["idx"]))
        if key in listed:
            row = new[expected.row_key(old)]
            print(mode, *key, old["category"], "->", row["category"])
            ok = row["category"] == "match" or (key == ("postgreSQL/select_having", 17)
                                               and row["category"] == "known:error-class")
            bad += not ok
            done.add(key)
            rows.append(row)
        else:
            rows.append(old)
    bad += done != listed
    if "--write" in sys.argv and not bad:
        expected.write_expected(path, rows)
sys.exit(1 if bad else 0)
