#!/usr/bin/env python3
"""Stage report, on hpdev: $OUT/report.md from $OUT/times.tsv, $OUT/res/, the stage manifests and the data state.
All names, versions, modes and thresholds come from the environment that lib.sh exports from config.sh
(env OUT/W can be overridden for a self-test).

Per mode (native: every version; Spark dialect modes: the versions that have the dialect) and per statement, over the measured
passes (passN):
  stable   = all measured passes of a version give the same rows;
  every other version vs BASELINE compared with tcommon.compare (same / tol / DIFF; both-error = fails the same way on both).
  A statement that is not stable inside one version (LIMIT with ties) is marked 'unstable', not DIFF.
Performance: median of the measured passes per statement and total; ratios BASELINE / other; a statement is flagged when the
ratio > FLAG_RATIO, the median gap > FLAG_GAP_S and the fastest pass of the slower version is slower than the slowest of the faster.
Reference: the real Spark of each mode (MODE_REF) vs the StarRocks Spark-dialect mode, per version, first measured pass.
Gate: native total ratio BASELINE/other <= GATE_RATIO and Spark-mode ratio BASELINE/other <= GATE_RATIO, consistency DIFF = 0,
every flagged statement explained. A mode with only one version (e.g. a Spark-dialect mode when only BASELINE has the dialect) has no
ratio: its gate is "not decided" (未判定), never passed (batch 30: run7 printed an empty ratio and "通过" for legacy/ansi).
The last line of report.md is the overall verdict: "GATE: PASS", "GATE: FAIL" (some mode failed) or "GATE: INCOMPLETE" (no mode
failed, but some mode had nothing to compare with).
"""
import collections, os, statistics, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from tcommon import load, compare
E = os.environ
OUTD, WD = E["OUT"], E["W"]
VS = E["VERSIONS_STR"].split(); BASE = E["BASELINE"]; OTHERS = [v for v in VS if v != BASE]
SPV = E["SPARK_DIALECT_STR"].split(); MODES_S = E["MODES_STR"].split()
GATE, FR, FG = float(E["GATE_RATIO"]), float(E["FLAG_RATIO"]), float(E["FLAG_GAP_S"])
NAMES = {v: E["NAME_" + v] for v in VS}
MODES = collections.OrderedDict([("native", VS)] + [(m, SPV) for m in MODES_S])
MODE_DESC = {"native": "StarRocks 原生方言(103 条 query*.sql)"}
for m in MODES_S:
    MODE_DESC[m] = f"Spark 方言 {m}({E['PRE_' + m].replace('set ', '').strip()}; spark-sql-perf 103 条)"
times = collections.defaultdict(lambda: collections.defaultdict(lambda: collections.defaultdict(dict)))  # mode v q pass -> secs
status = {}
if os.path.exists(f"{OUTD}/times.tsv"):
    for line in open(f"{OUTD}/times.tsv"):
        m, v, p, q, s, st, rows = line.rstrip("\n").split("\t")
        if p.startswith("pass"):
            if not st.startswith("SKIP"):          # a skipped statement was not run: it has no time (0.000 in times.tsv)
                times[m][v][q][p] = float(s)
            if st != "ok":
                status[(m, v, q)] = st
def res(m, v, p, q):
    return load(f"{OUTD}/res/{m}/{v}/{p}/{q}.tsv")
def passes(m, v, q):
    return sorted(times[m][v][q])
skey = lambda s: (len(s), s)
L = ["# TPC-DS SF%s 对比报告 (hpdev,单 BE)" % E["SCALE"], ""]
# ---------- artifacts, data
L += ["## 0 制品与数据", "", "### 制品(sha256 前 16 位)", "", "| 版本 | 提交 | fe-core | fe-parser | BE | fe/lib 文件数 |", "|---|---|---|---|---|---|"]
for v in VS:
    mf = f"{WD}/stage/{v}/MANIFEST"
    if os.path.exists(mf):
        t = open(mf).read().splitlines()
        g = lambda s: next((l.split()[0][:16] for l in t if l.endswith(s)), "?")
        L.append(f"| {v} | {NAMES[v]} | {g('fe-lib/fe-core-4.1.jar')} | {g('fe-lib/fe-parser-4.1.jar')} | {g('starrocks_be')} | {sum('fe-lib/' in l for l in t)} |")
L += [""]
pc = f"{WD}/out/data/pq-counts.tsv"; ef = os.path.join(os.path.dirname(os.path.abspath(__file__)), f"expected-rows-sf{E['SCALE']}.tsv")
if os.path.exists(pc) and os.path.exists(ef):
    exp = dict(l.split("\t") for l in open(ef).read().split("\n") if l)
    got = {l.split("\t")[0]: l.split("\t")[1] for l in open(pc).read().split("\n") if l}
    L += ["### 数据行数(规范值 = StarRocks = Parquet;03-data.sh 逐表核对后才删原始文本)", "", "| 表 | 规范行数 | Parquet 行数 |", "|---|---|---|"]
    L += [f"| {t} | {n} | {got.get(t, '-')} |" for t, n in exp.items()]
    L.append("")
L += ["### 比较规则", "", "```", open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "tcommon.py")).read().split('"""')[1].strip(), "```", ""]
gate = []
flagged = {}
sec = 0
for mode, vs in MODES.items():
    if not times[mode]:
        continue
    sec += 1
    qs = sorted(set(q for v in vs for q in times[mode][v]), key=skey)
    npass = {v: len(next(iter(times[mode][v].values()), {})) for v in vs}
    others = [v for v in vs if v != BASE]
    L += [f"## {sec} {MODE_DESC[mode]}", "", "| 版本 | 提交 | 计时轮数 |", "|---|---|---|"]
    L += [f"| {v} | {NAMES[v]} | {npass[v]} |" for v in vs]
    cons = []
    for q in qs:
        base = {v: [res(mode, v, p, q) for p in passes(mode, v, q)] for v in vs}
        stable = {v: all(compare(r, base[v][0])[0] in ("same", "both-error") for r in base[v]) for v in vs}
        row = [q]
        for o in others:
            if not base[o] or not base[BASE]:
                row.append(("missing", "")); continue
            c, d = compare(base[o][0], base[BASE][0])
            if c == "DIFF" and not (stable[o] and stable[BASE]):
                c = "unstable"
            row.append((c, d))
        cons.append((row, "".join("y" if stable[v] else "n" for v in vs), len(base[BASE][0] or []) if base[BASE] else 0))
    cnt = collections.Counter(c for row, _, _ in cons for c, _ in row[1:])
    ndiff = cnt.get("DIFF", 0)
    L += ["", f"### {sec}.1 各版本与 {BASE} 之间的结果一致性", "", f"汇总:{dict(cnt)};DIFF = {ndiff}", "", "只列不是 same 的语句:", "",
          "| 语句 | " + " | ".join(f"{o} vs {BASE}" for o in others) + " | 各版本轮间稳定(" + "/".join(vs) + ") | 行数 | 说明 |", "|---|" + "---|" * len(others) + "---|---|---|"]
    for row, st, n in cons:
        if all(c == "same" for c, _ in row[1:]):
            continue
        L.append(f"| {row[0]} | " + " | ".join(c for c, _ in row[1:]) + f" | {st} | {n} | " + "; ".join(d for _, d in row[1:] if d) + " |")
    errs = sorted(set((v, q) for (m, v, q) in status if m == mode))
    L += ["", f"计时轮里报错的语句:{len(errs)}"] + [f"- {v} {q}: {status[(mode, v, q)]}" for v, q in errs]
    med = {v: {q: statistics.median(times[mode][v][q].values()) for q in qs if times[mode][v].get(q)} for v in vs}
    tot = {v: sum(med[v].values()) for v in vs}
    passtot = {v: sorted(sum(times[mode][v][q].get(p, 0) for q in qs) for p in sorted({p for q in qs for p in times[mode][v][q]})) for v in vs}
    ratio = lambda a, b: tot[a] / tot[b] if tot[b] else float("nan")
    L += ["", f"### {sec}.2 性能", "", "| 版本 | 各语句中位数之和 (s) | 各轮总耗时 (s) |", "|---|---|---|"]
    L += [f"| {v} | {tot[v]:.1f} | {', '.join(f'{x:.1f}' for x in passtot[v])} |" for v in vs]
    rp = [(BASE, o) for o in others] + [(a, b) for i, a in enumerate(others) for b in others[:i]]
    if others:
        L += [""] + [f"- {a}/{b} = {ratio(a, b):.4f}" for a, b in rp] + [f"- 门禁:{BASE}/其他版本 均 <= {GATE}"]
    else:
        L += ["", f"- 本模式只有 {BASE} 一个版本，没有对照版本：总耗时比不适用，门禁未判定"]
    failing = {q for (m, v, q) in status if m == mode}
    if failing:
        tot2 = {v: sum(t for q, t in med[v].items() if q not in failing) for v in vs}
        r2 = lambda a, b: tot2[a] / tot2[b] if tot2[b] else float("nan")
        L += ["", f"报错的语句({', '.join(sorted(failing, key=skey))})在失败前也耗时(内存超限等);去掉它们后的总耗时(s):" + ", ".join(f"{v} {tot2[v]:.1f}" for v in vs)
              + ";比值 " + ", ".join(f"{a}/{b} = {r2(a, b):.4f}" for a, b in rp)]
    # the gate compares the same statements on every version: a statement that errored or was skipped on any
    # version of this mode is left out of the totals (its time on the other versions would count on one side only)
    gr = r2 if failing else ratio
    gate.append((mode, ndiff, {f"{a}/{b}": gr(a, b) for a, b in rp if a == BASE}, sorted(failing, key=skey)))
    def flag(a, b, q):
        ta, tb = list(times[mode][a][q].values()), list(times[mode][b][q].values())
        if not ta or not tb: return False
        ma, mb = statistics.median(ta), statistics.median(tb)
        if mb <= 0: return False
        return ma > FR * mb and ma - mb > FG and min(ta) > max(tb)
    fl = [(q, a, b) for q in qs for a, b in rp if flag(a, b, q)]
    flagged[mode] = [q for q, a, b in fl if a == BASE]
    L += ["", f"#### 标记:较慢且超出噪声 ({len(fl)})(比值 > {FR},中位数差 > {FG}s,两版各轮不重叠)", "",
          "| 语句 | 较慢版本 | 对比版本 | 较慢中位数 (s) | 较快中位数 (s) | 比值 |", "|---|---|---|---|---|---|"]
    L += [f"| {q} | {a} | {b} | {med[a][q]:.2f} | {med[b][q]:.2f} | {med[a][q]/med[b][q]:.3f} |" for q, a, b in fl]
    L += ["", f"#### {sec}.3 每条语句(中位数秒)", "", "| 语句 | " + " | ".join(vs) + " | " + " | ".join(f"{BASE}/{o}" for o in others) + " |", "|---|" + "---|" * (len(vs) + len(others))]
    for q in qs:
        vals = {v: med[v].get(q, float("nan")) for v in vs}
        L.append(f"| {q} | " + " | ".join(f"{vals[v]:.2f}" for v in vs) + " | " + " | ".join(f"{vals[BASE]/vals[o]:.3f}" if vals[o] else "nan" for o in others) + " |")
    L.append("")
# ---------- Spark reference
refs = [(m, E["REF_" + m], E["REFLABEL_" + m]) for m in MODES_S]
if any(os.path.exists(f"{OUTD}/res/spark{k}/status.tsv") for _, k, _ in refs):
    sec += 1
    L += [f"## {sec} 与真 Spark 的结果对比(只比结果)", "", "数据:同一份文本转成的 Parquet;Spark local 模式,空 SPARK_CONF_DIR。类别:一致 = same,相等 = tol(只在数值容差规则下相等),不一致 = DIFF,报错 = 任一侧报错。", ""]
    detail = []
    L += ["| StarRocks 模式 | 对照 | 版本 | 一致 | 相等(容差内) | 不一致 | 报错(Spark 侧) | 报错(StarRocks 侧) | 两侧都报错 |", "|---|---|---|---|---|---|---|---|---|"]
    for mode, k, desc in refs:
        sp = {}
        sf = f"{OUTD}/res/spark{k}/status.tsv"
        if not os.path.exists(sf): continue
        for l in open(sf):
            q, s, st, n = l.rstrip("\n").split("\t"); sp[q] = (st, float(s))
        for v in SPV:
            c = collections.Counter(); rows = []
            for q in sorted(sp, key=skey):
                ps = passes(mode, v, q)
                sr = res(mode, v, ps[0], q) if ps else None
                spr = load(f"{OUTD}/res/spark{k}/{q}.tsv") if sp[q][0] == "ok" else None
                srerr = status.get((mode, v, q))
                if sr is None and spr is None: cat, d = "both", f"Spark: {sp[q][0][:100]} | SR: {(srerr or '')[:100]}"
                elif spr is None: cat, d = "sparkerr", sp[q][0][:160]
                elif sr is None: cat, d = "srerr", (srerr or "")[:160]
                else:
                    cc, d = compare(sr, spr); cat = {"same": "same", "tol": "tol", "DIFF": "diff"}[cc]
                c[cat] += 1
                if cat not in ("same", "tol"): rows.append((q, cat, d))
            L.append(f"| {mode} | {desc} | {v} | {c['same']} | {c['tol']} | {c['diff']} | {c['sparkerr']} | {c['srerr']} | {c['both']} |")
            detail.append((mode, v, rows))
    L += [""]
    cn = {"diff": "不一致", "sparkerr": "Spark 报错", "srerr": "StarRocks 报错", "both": "两侧都报错"}
    for mode, v, rows in detail:
        L += [f"### {mode} / {v}:不一致与报错明细 ({len(rows)})", "", "| 语句 | 类别 | 说明 |", "|---|---|---|"]
        L += [f"| {q} | {cn[c]} | {d.replace('|', '/')} |" for q, c, d in rows]
        L.append("")
L += ["## 门禁结论", ""]
verdicts = []
for mode, nd, r, left in gate:
    if not r:      # only one version in this mode: nothing to compare with, the gate is not decided (never passed)
        verdict = "nocompare" if nd == 0 else "fail"
        L.append(f"- {mode}: 版本间 DIFF = {nd};总耗时比 不适用(没有对照版本，本模式只有 {BASE})"
                 + f";门禁 {'未判定' if nd == 0 else '未通过(见上)'}")
    else:
        # a ratio that is not a number (a version without times) fails: nan <= GATE is False
        verdict = "pass" if nd == 0 and all(x <= GATE for x in r.values()) else "fail"
        L.append(f"- {mode}: 版本间 DIFF = {nd};总耗时比 " + ", ".join(f"{k} = {x:.4f}" for k, x in r.items())
                 + (f"(不含报错的 {', '.join(left)})" if left else "") + f";门禁 {'通过' if verdict == 'pass' else '未通过(见上)'}"
                 + (f";{BASE} 单条较慢且超出噪声:{', '.join(flagged.get(mode, []))}" if flagged.get(mode) else ""))
    verdicts.append((mode, verdict))
L.append("")
nf = os.path.join(os.path.dirname(os.path.abspath(__file__)), "report-notes.md")
if os.path.exists(nf):
    L += [open(nf).read()]
fails = [m for m, v in verdicts if v == "fail"]; open_ = [m for m, v in verdicts if v == "nocompare"]
L += ["", "GATE: " + ("FAIL (" + ", ".join(fails) + ")" if fails else "INCOMPLETE (没有对照版本:" + ", ".join(open_) + ")"
                      if open_ else "PASS" if verdicts else "INCOMPLETE (没有计时数据)")]
open(f"{OUTD}/report.md", "w").write("\n".join(L) + "\n")
print("\n".join(L[-8:])); print("report", f"{OUTD}/report.md")
