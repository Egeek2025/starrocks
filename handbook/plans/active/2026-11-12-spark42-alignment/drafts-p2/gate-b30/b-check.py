#!/usr/bin/env python3
"""门禁 B 的判定,dev03(只读):harness 四组与 replay-check(s35/s42a)的结果。

usage: b-check.py <s35 replay-check 前缀> <s42a replay-check 前缀>
  harness:tools/spark-compat/diff/results/hp-35|hp-42/<B_TAG>/cycle-harness-<3.5|4.2>-<false|true>.log 四个日志都在，
           每个日志至少一行 RESULT,且全部是 "RESULT: PASS"(cycle.sh harness 拉回本机的日志)。
  回放(第 31 批起):<前缀>.check.log 是 cycle.sh replay-check 拉回的期望比对清单,最后一行必须为 "RESULT: PASS";
        若旁边还有 <前缀>.summary.tsv(旧的子集回放),只作为参考打印 TOTAL 与下限比较,不再决定判定。
最后一行 "GATE B PASS" 或 "GATE B FAIL"。
"""
import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from b30conf import conf

c = conf("REPO", "B_TAG", "B_REPLAY_MIN_35", "B_REPLAY_MIN_42", "B_REPLAY_REF_35", "B_REPLAY_REF_42")
RES = os.environ.get("B30_RESULTS") or f"{c['REPO']}/tools/spark-compat/diff/results"


def summary(path):
    """-> ({file: match}, total match) from a replay .summary.tsv"""
    per, total = {}, None
    for line in open(path):
        f = line.rstrip("\n").split("\t")
        if len(f) < 2 or not f[1].isdigit():
            continue
        if f[0] == "TOTAL":
            total = int(f[1])
        else:
            per[f[0]] = int(f[1])
    return per, total


def main(argv):
    if len(argv) != 3:
        sys.exit(__doc__)
    bad = 0
    print("== harness")
    for v in ("3.5", "4.2"):
        for a in ("false", "true"):
            log = f"{RES}/hp-{v.replace('.', '')}/{c['B_TAG']}/cycle-harness-{v}-{a}.log"
            if not os.path.exists(log):
                print(f"FAIL {v} ansi={a}: no {log}"); bad = 1; continue
            rs = [l.strip() for l in open(log, errors="replace") if l.startswith("RESULT")]
            ok = bool(rs) and all(r == "RESULT: PASS" for r in rs)
            print(f"{'ok  ' if ok else 'FAIL'} {v} ansi={a}: {len(rs)} RESULT lines: {', '.join(sorted(set(rs))) or 'none'}")
            bad |= not ok
    print("== replay-check")
    for key, prefix in (("35", argv[1]), ("42", argv[2])):
        log = prefix if prefix.endswith(".check.log") else f"{prefix}.check.log"
        if not os.path.exists(log):
            print(f"FAIL {key}: no {log}"); bad = 1; continue
        rs = [l.strip() for l in open(log, errors="replace") if l.startswith("RESULT:")]
        ok = bool(rs) and all(r == "RESULT: PASS" for r in rs)
        print(f"{'ok  ' if ok else 'FAIL'} {key}: replay-check {len(rs)} RESULT lines: "
              f"{', '.join(sorted(set(rs))) or 'none'}")
        bad |= not ok
        base = prefix[:-len(".check.log")] if prefix.endswith(".check.log") else prefix
        s = f"{base}.summary.tsv"
        if os.path.exists(s):
            per, total = summary(s)
            lo = int(c[f"B_REPLAY_MIN_{key}"])
            print(f"     reference subset summary: TOTAL match {total} (minimum {lo})")
            ref = c[f"B_REPLAY_REF_{key}"]
            if os.path.exists(ref):
                rper, rtot = summary(ref)
                down = sorted((f, rper[f], per.get(f, 0)) for f in rper if per.get(f, 0) < rper[f])
                up = sum(1 for f in per if per[f] > rper.get(f, 0))
                print(f"     vs b29fix ({rtot}): {len(down)} files lower, {up} files higher")
                for f, a, b in down:
                    print(f"     lower: {f} {a} -> {b}")
    print("GATE B PASS" if not bad else "GATE B FAIL")
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
