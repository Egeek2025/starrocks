#!/usr/bin/env python3
"""Variant report, on hpdev: $OUT/variants.md (accuracy option A). For every mode of BASELINE, statement and variant (VARIANTS_STR,
VSET_<variant>), the variant result is compared with tcommon.compare against the first measured pass (passN) of BASELINE.
A statement whose measured passes of BASELINE do not all give the same rows (LIMIT with ties) is 'unstable' and not judged.
Gate: DIFF = 0 (both-error counts as consistent: the statement fails with and without the variant)."""
import collections, os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from tcommon import load, compare
E = os.environ; OUTD = E["OUT"]; BASE = E["BASELINE"]
VARS = E["VARIANTS_STR"].split()
modes = ["native"] + (E["MODES_STR"].split() if BASE in E["SPARK_DIALECT_STR"].split() else [])
def passdirs(m):
    d = f"{OUTD}/res/{m}/{BASE}"
    return sorted((p for p in os.listdir(d) if p.startswith("pass")), key=lambda s: (len(s), s)) if os.path.isdir(d) else []
times = {}
if os.path.exists(f"{OUTD}/times.tsv"):
    for l in open(f"{OUTD}/times.tsv"):
        f = l.rstrip("\n").split("\t")
        if len(f) == 7 and f[1] == BASE: times[(f[0], f[2], f[3])] = f[5]
L = [f"# 执行计划变体差分(方案 A,{BASE},{E['RUN_NAME']})", "",
     "每个变体在会话里多设一组变量，结果和基线(基线版本第一个计时轮)按 tcommon 规则比对;基线各轮自己不一致的语句记 unstable,不判。", "",
     "| 变体 | 会话变量 |", "|---|---|"] + [f"| {v} | `{E['VSET_' + v].strip()}` |" for v in VARS] + [""]
L += ["| 模式 | 变体 | same | tol | both-error | unstable | 未跑 | **DIFF** |", "|---|---|---|---|---|---|---|---|"]
diffs = []; total_diff = 0
for m in modes:
    ps = passdirs(m)
    qs = sorted({q[:-4] for p in ps for q in os.listdir(f"{OUTD}/res/{m}/{BASE}/{p}")} |
                {q for (mm, p, q) in times if mm == m and p.startswith("pass")})
    for v in VARS:
        c = collections.Counter()
        for q in qs:
            base_runs = [load(f"{OUTD}/res/{m}/{BASE}/{p}/{q}.tsv") for p in ps]
            if any(compare(base_runs[0], r)[0] == "DIFF" for r in base_runs[1:]): c["unstable"] += 1; continue
            st = times.get((m, f"var-{v}", q))
            if st is None or st.startswith("SKIP"): c["未跑"] += 1; continue
            cat, det = compare(base_runs[0] if ps else None, load(f"{OUTD}/res/{m}/{BASE}/var-{v}/{q}.tsv"))
            c[cat] += 1
            if cat == "DIFF":
                diffs.append(f"| {m} | {v} | {q} | {det} | {(st if st != 'ok' else '')[:120]} |")
        total_diff += c["DIFF"]
        L.append(f"| {m} | {v} | {c['same']} | {c['tol']} | {c['both-error']} | {c['unstable']} | {c['未跑']} | **{c['DIFF']}** |")
L += ["", f"**门禁:DIFF = {total_diff}** ({'通过' if total_diff == 0 else '不通过，逐条分诊'})", ""]
if diffs:
    L += ["## 不一致的语句", "", "| 模式 | 变体 | 语句 | 差异 | 变体轮状态 |", "|---|---|---|---|---|"] + diffs
open(f"{OUTD}/variants.md", "w").write("\n".join(L) + "\n")
print(f"variants: DIFF {total_diff}; {OUTD}/variants.md")
# the gate is read from variants.md; the stage does not fail on DIFF so that `all` still writes report.md
