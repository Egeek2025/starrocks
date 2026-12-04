#!/usr/bin/env python3
"""步骤 4:三种模式的结果和官方答案集比对，写 $P/report.md。
每条查询的候选答案:N.ans、N_NULLS_FIRST.ans、N_NULLS_LAST.ans 里存在的那些(NULL 排序位置不同的两种写法);取最好的一份
(same > same-set > spec-tol > DIFF)。多语句的查询(14、23、24、39)把各语句的结果按顺序接起来比。规则见 ans.py。"""
import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import ans
P = os.environ.get("P", "/usr/local/devstack/tpcds-ab/planb")
ANS = "/usr/local/devstack/workspaces/benchmark/spark_benchmark/tpcds-kit/answer_sets"
MODES = ["native", "legacy", "ansi"]
RANK = {"same": 0, "same-set": 1, "spec-tol": 2, "DIFF": 3, "ERR": 4, "no-answer": 5}
def ours(mode, q):
    st = [l.rstrip("\n").split("\t") for l in open(f"{P}/out/{mode}/status.tsv")]
    mine = [s for s in st if s[0] == q]
    if any(not s[3].startswith("ok") for s in mine): return None, next(s[3] for s in mine if not s[3].startswith("ok"))
    rows = []
    for s in sorted(mine, key=lambda s: int(s[1])):
        rows += [ans.our_row(l) for l in open(f"{P}/out/{mode}/{q}.{s[1]}.tsv") if l.strip()]
    return rows, ""
res = {}
for n in range(1, 100):
    q = f"q{n:02d}"
    cands = [f for f in (f"{n}.ans", f"{n}_NULLS_FIRST.ans", f"{n}_NULLS_LAST.ans") if os.path.exists(f"{ANS}/{f}")]
    parsed = {f: ans.parse(f"{ANS}/{f}") for f in cands}
    for m in MODES:
        rows, err = ours(m, q)
        if rows is None: res[(q, m)] = ("ERR", "", err[:150]); continue
        if not cands: res[(q, m)] = ("no-answer", "", ""); continue
        best = min(((ans.compare(parsed[f], rows), f) for f in cands), key=lambda x: RANK[x[0][0]])
        res[(q, m)] = (best[0][0], best[1], best[0][1])
L = ["# 准确性方案 B:TPC-DS SF1 官方答案集比对", "",
     "答案集:tpcds-kit 2.13 `answer_sets`;查询:同一 kit 的 `dsqgen -QUALIFY Y`(资格认证参数),文本改写见 `queries/REWRITES.tsv`;",
     "数据:同一 kit 的 dsdgen SF1,24 张表行数都等于 TPC 规范值。比对规则见 `bin/ans.py` 头部。", "",
     "| 模式 | same | same-set | spec-tol | DIFF | ERR | 无答案 |", "|---|---|---|---|---|---|---|"]
for m in MODES:
    c = {k: sum(1 for (q, mm), v in res.items() if mm == m and v[0] == k) for k in RANK}
    L.append(f"| {m} | {c['same']} | {c['same-set']} | {c['spec-tol']} | **{c['DIFF']}** | **{c['ERR']}** | {c['no-answer']} |")
L += ["", "same = 逐行逐值一致(含顺序);same-set = 值一致、顺序不同(排序键相同的行，TPC 允许);"
      "spec-tol = 只在规范 7.5.3 的精度容差内相等(比率、AVG 1%,SUM 金额 100,整数必须相等)。", "",
      "## 不完全一致与报错", "", "| 查询 | 模式 | 类别 | 比的答案文件 | 说明 |", "|---|---|---|---|---|"]
for (q, m), v in sorted(res.items()):
    if v[0] in ("spec-tol", "DIFF", "ERR", "no-answer"): L.append(f"| {q} | {m} | {v[0]} | {v[1]} | {v[2]} |")
L += ["", "## 三种模式的结论不同的查询", ""]
for n in range(1, 100):
    q = f"q{n:02d}"; cats = {m: res[(q, m)][0] for m in MODES}
    if len({c in ("same", "same-set") for c in cats.values()}) > 1: L.append(f"- {q}: " + ", ".join(f"{m} {c}" for m, c in cats.items()))
open(f"{P}/report.md", "w").write("\n".join(L) + "\n")
print("\n".join(L[5:10]))
