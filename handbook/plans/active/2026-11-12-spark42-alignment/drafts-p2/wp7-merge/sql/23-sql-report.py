#!/usr/bin/env python3
"""Step S4, on dev03: /tmp/r5b-final-sql/report.md from the S2 and S3 results.
A case is branch only when it fails on the branch in the directory run AND alone, and passes alone on the baseline."""
import os
SQ = "/tmp/r5b-merge-sql"
def tsv(p):
    return [l.rstrip("\n").split("\t") for l in open(p)] if os.path.exists(p) else []
dirs = tsv(f"{SQ}/branch/dirs.tsv")
alone = {r[0]: r for r in tsv(f"{SQ}/branch/alone.tsv")}
base = {r[0]: r for r in tsv(f"{SQ}/base/alone.tsv")}
L = ["# WP7 test/sql report (hpdev cluster)", "", "## directories (branch, -c 2)", "",
     "| directory | ran | result | seconds | failing cases |", "|---|---|---|---|---|"]
L += [f"| {d[0]} | {d[2]} | {d[3]} | {d[4]} | {d[5]} |" for d in dirs]
L += ["", "## failing files, alone (-c 1)", "", "| file | branch alone | failing cases (branch) | base alone | failing cases (base) | verdict |", "|---|---|---|---|---|---|"]
n_only = 0
for f, r in sorted(alone.items()):
    b = base.get(f)
    if r[3] == "OK":
        v = "passes alone (flaky in the directory run)"
    elif b is None:
        v = "NOT RECHECKED ON BASE"
    elif b[3] == "OK":
        v = "**branch only**"; n_only += 1
    else:
        bc, rc_ = set(b[4].split()), set(r[4].split())
        extra = rc_ - bc
        v = "both sides" if not extra else f"**branch only: {' '.join(sorted(extra))}**"
        n_only += bool(extra)
    L.append(f"| {f} | {r[3]} | {r[4]} | {b[3] if b else '-'} | {b[4] if b else '-'} | {v} |")
L += ["", f"branch only: {n_only}"]
open(f"{SQ}/report.md", "w").write("\n".join(L) + "\n")
print("\n".join(L))
