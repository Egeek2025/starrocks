#!/usr/bin/env python3
"""门禁 A,FE 第 3、5 步,hpdev(来源 wp7-fe/15-report.py,只换路径与标题)。

usage: fe-report.py
First call (after fe-run.sh on both sides): copies every TEST-*.xml of both trees to
$GATE/fe/<side>/reports-main/ (fe-recheck.sh overwrites the ones in the trees), then reports.
Later calls (after fe-recheck.sh) read the copies plus $GATE/fe/<side>/recheck/.
Writes $GATE/fe/report.md and $GATE/fe/recheck-classes.txt.

Per test class it knows four sources: the XML reports (one testcase = pass | failure | error | skipped),
the 'Crashed tests:' lists in run.log (crash: a fork that died or hit forkedProcessTimeoutInSeconds),
and the test sources (a non-abstract *Test/Test*/*Tests/*TestCase class that has no XML = no-result).
'not ok' = failure, error, crash, no-result. A test only on the branch = new.
"""
import glob, os, re, shutil, sys
import xml.etree.ElementTree as ET
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from b30conf import conf

_c = conf("GATE", "BR_HTREE", "BASE_HTREE")
ROOT = os.environ.get("B30_FE_ROOT", f"{_c['GATE']}/fe")   # the overrides are for the self-test only
TREES = {"branch": os.environ.get("B30_TREE_BRANCH", _c["BR_HTREE"]),
         "base": os.environ.get("B30_TREE_BASE", _c["BASE_HTREE"])}
EXCLUDED = {"com.starrocks.sql.dump.QueryDumpRegressionTest", "com.starrocks.sql.dump.QueryDumpCaseRewriter"}
TRINO_EXTRA = {"com.starrocks.sql.parser.SqlParserInternalTest"}
NOT_OK = {"failure", "error", "crash", "no-result", "timeout"}

def snapshot(side):
    dst = f"{ROOT}/{side}/reports-main"
    if os.path.isdir(dst):
        return dst
    log = f"{ROOT}/{side}/run.log"
    if not (os.path.exists(log) and "Total time" in open(log, errors="replace").read()[-20000:]):
        sys.exit(f"STOP: {log} has not ended (no 'Total time'): wait for fe-run.sh {side}")
    xmls = glob.glob(f"{TREES[side]}/fe/**/target/surefire-reports/TEST-*.xml", recursive=True)
    if not xmls:
        sys.exit(f"STOP: no surefire XML in {TREES[side]}/fe: has fe-run.sh {side} finished?")
    os.makedirs(dst)
    for x in xmls:
        shutil.copy2(x, dst)
    return dst

def parse_xml(path):
    """-> {(class, case): status}, classpath string"""
    res, cp = {}, ""
    try:
        root = ET.parse(path).getroot()
    except ET.ParseError:
        return None, ""
    for p in root.iter("property"):
        if p.get("name") in ("surefire.test.class.path", "java.class.path") and not cp:
            cp = p.get("value", "")
    for tc in root.iter("testcase"):
        cls, name = tc.get("classname") or "?", tc.get("name") or "?"
        st = "pass"
        for tag in ("failure", "error", "skipped"):
            if tc.find(tag) is not None:
                st = tag
                break
        prev = res.get((cls, name))
        if prev is None or prev == "pass" or prev == "skipped":   # parameterized names may repeat: keep the worst
            res[(cls, name)] = st
    return res, cp

def crashed(side):
    out, on = set(), False
    log = f"{ROOT}/{side}/run.log"
    if not os.path.exists(log):
        return out
    for line in open(log, errors="replace"):
        line = re.sub(r"\x1b\[[0-9;]*m", "", line)
        if "Crashed tests:" in line:
            on = True
            continue
        if on:
            m = re.match(r"^\[ERROR\] ((?:[a-z_][\w]*\.)+[A-Z][\w$]*)\s*$", line)
            if m:
                out.add(m.group(1))
            else:
                on = False
    return out

def expected_classes(side):
    out = set()
    for f in glob.glob(f"{TREES[side]}/fe/**/src/test/java/**/*.java", recursive=True):
        b = os.path.basename(f)[:-5]
        if not (b.endswith("Test") or b.startswith("Test") or b.endswith("Tests") or b.endswith("TestCase")):
            continue
        src = open(f, errors="replace").read()
        if re.search(r"\babstract\s+class\s+" + re.escape(b) + r"\b", src) or re.search(r"\binterface\s+" + re.escape(b) + r"\b", src):
            continue
        cls = f.split("/src/test/java/")[1][:-5].replace("/", ".")
        if cls not in EXCLUDED:
            out.add(cls)
    return out

def load_side(side, xml_dir):
    cases, cps = {}, {}
    for x in glob.glob(f"{xml_dir}/TEST-*.xml"):
        r, cp = parse_xml(x)
        cls = os.path.basename(x)[5:-4]
        if r is None:
            cases[(cls, "*")] = "crash"
            continue
        cases.update(r)
        if cp:
            cps[cls] = cp
    have = {c for c, _ in cases}
    for c in crashed(side):
        if not any(k[0] == c and v in NOT_OK for k, v in cases.items()):
            cases[(c, "*")] = "crash"
    exp = expected_classes(side)
    for c in exp - have - {c for c, n in cases if n == "*"}:
        cases[(c, "*")] = "no-result"
    return cases, cps, exp

def load_recheck(side):
    """-> {class: (status, {(class, case): status})} from fe-recheck.sh"""
    out = {}
    tsv = f"{ROOT}/{side}/recheck.tsv"
    if not os.path.exists(tsv):
        return out
    for line in open(tsv):
        cls, rc, xml = line.rstrip("\n").split("\t")[:3]
        if rc == "-":
            out[cls] = ("absent", {})
            continue
        r = None
        if xml != "-" and os.path.exists(xml):
            r, _ = parse_xml(xml)
        if not r:
            out[cls] = ("timeout" if rc in ("124", "137") else "crash", {})
        else:
            bad = [k for k, v in r.items() if v in NOT_OK]
            out[cls] = ("not ok" if bad else "ok", r)
    return out

def main():
    data = {}
    for side in ("branch", "base"):
        data[side] = load_side(side, snapshot(side))
    (bc, bcp, bexp), (ac, acp, aexp) = data["branch"], data["base"]
    base_classes = {c for c, _ in ac} | aexp

    def base_status(k):
        cls, name = k
        if k in ac:
            return ac[k]
        if (cls, "*") in ac:
            return ac[(cls, "*")]
        return "absent" if cls not in base_classes else "absent-case"

    branch_only, both, new_bad = [], [], []
    for k, v in sorted(bc.items()):
        if v not in NOT_OK:
            continue
        b = base_status(k)
        if b in NOT_OK:
            both.append((k, v, b))
        elif b in ("absent", "absent-case"):
            new_bad.append((k, v, b))
        else:
            branch_only.append((k, v, b))
    # classes the branch has but the base gave no result for are compared on the recheck too
    recheck = sorted({k[0] for k, _, _ in branch_only + new_bad} |
                     {k[0] for k, v in bc.items() if v in ("crash", "no-result") and k[0] in base_classes} |
                     {k[0] for k, v in ac.items() if v in ("crash", "no-result") and k[0] in {c for c, _ in bc}})
    with open(f"{ROOT}/recheck-classes.txt", "w") as f:
        f.writelines(c + "\n" for c in recheck)
    rb, ra = load_recheck("branch"), load_recheck("base")

    def cnt(cases):
        d = {}
        for v in cases.values():
            d[v] = d.get(v, 0) + 1
        return ", ".join(f"{k}={d[k]}" for k in sorted(d))

    L = ["# 第 30 批门禁 A:FE 单测报告", "", "## counts", "",
         f"- branch: {cnt(bc)}  (test classes in sources: {len(bexp)})",
         f"- base: {cnt(ac)}  (test classes in sources: {len(aexp)})", "",
         "## classpath of fe-core tests (N19: each side's own fe-parser)", ""]
    for side, cps in (("branch", bcp), ("base", acp)):
        cp = next((v for k, v in sorted(cps.items()) if k.startswith("com.starrocks.sql.plan.")), "")
        ent = [e for e in re.split(r"[:\s]", cp) if "fe-parser" in e or "fe-type" in e]
        L.append(f"- {side}: " + (", ".join(ent[:4]) if ent else "(not found)"))

    def recheck_cell(cls):
        b = rb.get(cls, ("not run", {}))[0]; a = ra.get(cls, ("not run", {}))[0]
        return f"{b} / {a}"

    L += ["", f"## branch only ({len(branch_only)})", "",
          "recheck = the class run alone (fe-recheck.sh), branch / base", "",
          "| class | test | branch | base | recheck |", "|---|---|---|---|---|"]
    L += [f"| {c} | {n} | {v} | {b} | {recheck_cell(c)} |" for (c, n), v, b in branch_only]
    L += ["", f"## new tests that are not ok ({len(new_bad)})", "",
          "| class | test | branch | base | recheck |", "|---|---|---|---|---|"]
    L += [f"| {c} | {n} | {v} | {b} | {recheck_cell(c)} |" for (c, n), v, b in new_bad]
    L += ["", f"## both sides ({len(both)})", "", "| class | test | branch | base |", "|---|---|---|---|"]
    L += [f"| {c} | {n} | {v} | {b} |" for (c, n), v, b in both]
    other = [c for c in recheck if c not in {k[0] for k, _, _ in branch_only + new_bad}]
    L += ["", f"## crashed or no result, compared alone ({len(other)})", "",
          "| class | branch (full run) | base (full run) | recheck branch / base |", "|---|---|---|---|"]
    def cls_status(cases, c):
        vs = [v for k, v in cases.items() if k[0] == c]
        return "absent" if not vs else ("not ok" if any(v in NOT_OK for v in vs) else "ok")
    L += [f"| {c} | {cls_status(bc, c)} | {cls_status(ac, c)} | {recheck_cell(c)} |" for c in other]
    # the Trino line of batch5b §9: 5a D2 changed how internal SQL of a Trino session is parsed
    trino = sorted({k[0] for k in list(bc) + list(ac) if ".trino." in k[0] or "Trino" in k[0].rsplit(".", 1)[-1]} | TRINO_EXTRA)
    L += ["", "## Trino (batch5b §9, 5a D2)", "", "| class | branch run / not ok | base run / not ok |", "|---|---|---|"]
    def tr(cases, c):
        vs = [v for k, v in cases.items() if k[0] == c]
        return "absent" if not vs else f"{len(vs)} / {sum(v in NOT_OK for v in vs)}"
    L += [f"| {c} | {tr(bc, c)} | {tr(ac, c)} |" for c in trino]
    newc = sorted({k[0] for k in bc} - base_classes)
    L += ["", f"## new test classes on the branch ({len(newc)})", "", "| class | tests | not ok |", "|---|---|---|"]
    L += [f"| {c} | {sum(1 for k in bc if k[0] == c)} | {sum(1 for k, v in bc.items() if k[0] == c and v in NOT_OK)} |" for c in newc]
    open(f"{ROOT}/report.md", "w").write("\n".join(L) + "\n")
    print("\n".join(L[:8]))
    print(f"branch only {len(branch_only)}, new not ok {len(new_bad)}, both sides {len(both)}, to recheck {len(recheck)}")
    print(f"report: {ROOT}/report.md; recheck list: {ROOT}/recheck-classes.txt")

main()
