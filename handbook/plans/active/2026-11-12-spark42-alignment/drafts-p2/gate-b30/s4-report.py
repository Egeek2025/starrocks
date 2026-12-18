#!/usr/bin/env python3
"""门禁 A test/sql 第 4 步,dev03:$GS/sql/report.md(来源 wp7-fe/23-sql-report.py,只换路径;用例口径相同)。
一个文件算"分支独有":分支上目录轮失败、单独重跑仍失败，而基线上单独跑通过(或基线失败的用例是分支失败用例的真子集)。
最后一行 "branch only: N";门禁要求 N = 0,或每一条都写明原因。"""
import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from b30conf import conf

SQ = os.environ.get("B30_SQ") or conf("GS")["GS"] + "/sql"
c = conf("BRANCH_STAGE", "BASE_STAGE")


def tsv(p):
    return [l.rstrip("\n").split("\t") for l in open(p)] if os.path.exists(p) else []


dirs = tsv(f"{SQ}/branch/dirs.tsv")
alone = {r[0]: r for r in tsv(f"{SQ}/branch/alone.tsv")}
base = {r[0]: r for r in tsv(f"{SQ}/base/alone.tsv")}
L = [f"# 第 30 批门禁 A:test/sql 原生目录(hpdev 集群,分支 stage/{c['BRANCH_STAGE']},基线 stage/{c['BASE_STAGE']})", "",
     "## directories (branch; '@seq' = the @sequential cases, -c 1 -a sequential)", "",
     "| run | ran | result | seconds | failing cases |", "|---|---|---|---|---|"]
L += [f"| {d[0]} | {d[2]} | {d[3]} | {d[4]} | {d[5]} |" for d in dirs]
L += ["", "## failing files, alone (-c 1, plus -a sequential when the file has such cases)", "",
      "| file | branch alone | failing cases (branch) | base alone | failing cases (base) | verdict |", "|---|---|---|---|---|---|"]
n_only = n_open = 0
for f, r in sorted(alone.items()):
    b = base.get(f)
    if r[3] == "OK":
        v = "passes alone (flaky in the directory run)"
    elif b is None:
        v = "**NOT RECHECKED ON BASE**"; n_open += 1
    elif b[3] == "OK":
        v = "**branch only**"; n_only += 1
    else:
        extra = set(r[4].split()) - set(b[4].split())
        v = "both sides" if not extra else f"**branch only: {' '.join(sorted(extra))}**"
        n_only += bool(extra)
    L.append(f"| {f} | {r[3]} | {r[4]} | {b[3] if b else '-'} | {b[4] if b else '-'} | {v} |")
nosum = [d[0] for d in dirs if d[3] == "no-summary"]
L += ["", f"runs without a summary (run.py printed no OK/FAILED line): {len(nosum)} {' '.join(nosum)}",
      f"not rechecked on the baseline: {n_open}", f"branch only: {n_only}"]
open(f"{SQ}/report.md", "w").write("\n".join(L) + "\n")
print("\n".join(L))
