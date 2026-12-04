#!/usr/bin/env python3
"""Step 8.2 / 9: per-case outcome of both sides, the recheck plans, and the three tables.

usage: 07-report.py recheck   -> writes <side>/plan-recheck.tsv: every case of a suite process that crashed
                                 or timed out (on either side), one case per process, timeout 300, both sides
       07-report.py final     -> prints the summary and writes /tmp/r5b-final/report.md

Per-case outcome on a side, taken from every log of results.tsv (later lines win, so the recheck refines):
  OK / FAILED from the gtest lines; the last [ RUN ] of a crashed or timed-out process -> crash / timeout;
  a planned case that never got a [ RUN ] -> notrun.
"""
import collections, csv, os, re, sys

ROOT = "/tmp/r5b-merge"
RUN = re.compile(r"^\[ RUN      \] (\S+)")
OK = re.compile(r"\[       OK \] (\S+) \(")  # not anchored: a test may print without a newline first
SKIP = re.compile(r"\[  SKIPPED \] (\S+) \(")
FAIL = re.compile(r"^\[  FAILED  \] (\S+) \(\d+ ms\)$")

def load(side):
    inv = {}
    for b, s, c, k in csv.reader(open(f"{ROOT}/{side}/inventory.tsv"), delimiter="\t"):
        inv[(b, f"{s}.{c}" if s != "-" else "-")] = k
    out, procs = {}, []
    if not os.path.exists(f"{ROOT}/{side}/results.tsv"):
        return inv, out, procs
    for row in csv.reader(open(f"{ROOT}/{side}/results.tsv"), delimiter="\t"):
        b, mode, filt, rc, st, run, ok, failed, last, secs, log = row
        procs.append(row)
        if mode == "whole":
            out[(b, "-")] = st
            continue
        last_run = None
        for line in open(log, errors="replace"):
            m = RUN.match(line)
            if m:
                last_run = m.group(1)
                out[(b, last_run)] = "notrun"
                continue
            m = OK.search(line)
            if m:
                out[(b, m.group(1))] = "ok"; continue
            m = SKIP.search(line)
            if m:
                out[(b, m.group(1))] = "skipped"; continue
            m = FAIL.match(line)
            if m:
                out[(b, m.group(1))] = "failed"
        if st in ("crash", "timeout") and last_run and out.get((b, last_run)) == "notrun":
            out[(b, last_run)] = st
    return inv, out, procs

def recheck():
    sides = {s: load(s) for s in ("branch", "base")}
    bad_suites = set()
    for s, (inv, out, procs) in sides.items():
        for b, mode, filt, rc, st, *_ in procs:
            if mode == "suite" and st in ("crash", "timeout"):
                bad_suites.add((b, filt[:-2]))
    for s, (inv, out, procs) in sides.items():
        rows = [(b, "case", name, 300) for (b, name), k in sorted(inv.items())
                if k == "main" and (b, name.rsplit(".", 1)[0]) in bad_suites]
        with open(f"{ROOT}/{s}/plan-recheck.tsv", "w") as f:
            f.writelines("\t".join(map(str, r)) + "\n" for r in rows)
        print(f"{s}: plan-recheck.tsv {len(rows)} cases from {len(bad_suites)} suites")

def final():
    (binv, bout, _), (ainv, aout, _) = load("branch"), load("base")
    def outcome(inv, out, key):
        k = inv.get(key)
        if k is None:
            return "absent"
        if k != "main" and k != "slow" and k != "whole":
            return "excluded-" + k
        return out.get(key, "notrun")
    keys = sorted(set(binv) | set(ainv))
    branch_only, both_bad, new_tests = [], [], []
    stats = collections.Counter()
    for key in keys:
        b, a = outcome(binv, bout, key), outcome(ainv, aout, key)
        stats[("branch", b)] += 1; stats[("base", a)] += 1
        if a == "absent":
            new_tests.append((key, b))
            continue
        bad_b = b not in ("ok", "skipped") and not b.startswith("excluded")
        bad_a = a not in ("ok", "skipped") and not a.startswith("excluded")
        if bad_b and not bad_a:
            branch_only.append((key, b, a))
        elif bad_b and bad_a:
            both_bad.append((key, b, a))
    lines = ["# WP7 BE regression report", "", "## counts", ""]
    for side in ("branch", "base"):
        lines.append(f"- {side}: " + ", ".join(f"{k}={v}" for (s, k), v in sorted(stats.items()) if s == side))
    lines += ["", f"## branch only ({len(branch_only)})", "", "| binary | test | branch | base |", "|---|---|---|---|"]
    lines += [f"| {k[0]} | {k[1]} | {b} | {a} |" for k, b, a in branch_only]
    lines += ["", f"## both sides ({len(both_bad)})", "", "| binary | test | branch | base |", "|---|---|---|---|"]
    lines += [f"| {k[0]} | {k[1]} | {b} | {a} |" for k, b, a in both_bad]
    bad_new = [x for x in new_tests if x[1] not in ("ok", "skipped") and not x[1].startswith("excluded")]
    lines += ["", f"## new in the branch ({len(new_tests)}, not ok: {len(bad_new)})", "", "| binary | test | branch |", "|---|---|---|"]
    lines += [f"| {k[0]} | {k[1]} | {b} |" for k, b in new_tests]
    open(f"{ROOT}/report.md", "w").write("\n".join(lines) + "\n")
    print("\n".join(lines[:8]))
    print(f"branch only: {len(branch_only)}; both sides: {len(both_bad)}; new: {len(new_tests)} (not ok {len(bad_new)})")
    print(f"written {ROOT}/report.md")

{"recheck": recheck, "final": final}[sys.argv[1]]()
