#!/usr/bin/env python3
"""门禁 B 的判定,dev03(只读):harness 四组与 replay-check-all 四模式的结果与回放计数对比。

usage: b-check.py <replay-check 日志目录或单个前缀>
  harness:tools/spark-compat/diff/results/hp-35|hp-42/<B_TAG>/cycle-harness-<3.5|4.2>-<false|true>.log 四个日志都在，
           每个日志至少一行 RESULT,且全部是 "RESULT: PASS"(cycle.sh harness 拉回本机的日志)。
  回放(第 31 批):s35/s35a/s42/s42a 四个 <mode>.check.log 都在，最后一行必须为 "RESULT: PASS";
        每个 CHECK 行与 TOTAL 行必须存在；TOTAL match 不低于基线 b30rc1（$PLAN/b31-assess/full-<mode>.summary.tsv），
        并打印每个模式相对基线的 match/mismatch/unsupported/skipped 计数变化。
最后一行 "GATE B PASS" 或 "GATE B FAIL"。
"""
import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from b31conf import conf

c = conf("REPO", "B_TAG", "B_REPLAY_REF_DIR")
RES = os.environ.get("B31_RESULTS") or f"{c['REPO']}/tools/spark-compat/diff/results"
MODES = ("s35", "s35a", "s42", "s42a")


def parse_total(path):
    for line in open(path, errors="replace"):
        f = line.rstrip("\n").split("\t")
        if f and f[0] == "TOTAL" and len(f) >= 5:
            return tuple(int(x) for x in f[1:5])
    return None


def main(argv):
    if len(argv) != 2:
        sys.exit(__doc__)
    arg = argv[1]
    logdir = arg if os.path.isdir(arg) else os.path.dirname(arg)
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
    print("== replay-check-all")
    for m in MODES:
        log = os.path.join(logdir, f"{m}.check.log")
        if not os.path.exists(log):
            print(f"FAIL {m}: no {log}"); bad = 1; continue
        rs = [l.strip() for l in open(log, errors="replace") if l.startswith("RESULT:")]
        ok = bool(rs) and all(r == "RESULT: PASS" for r in rs)
        chk = [l.strip() for l in open(log, errors="replace") if l.startswith("CHECK ")]
        cur = parse_total(log)
        refpath = os.path.join(c["B_REPLAY_REF_DIR"], f"full-{m}.summary.tsv")
        ref = parse_total(refpath) if os.path.exists(refpath) else None
        if cur is None or ref is None:
            print(f"FAIL {m}: missing TOTAL ({cur}) or baseline summary ({refpath})"); bad = 1; continue
        count_ok = cur[0] >= ref[0]
        print(f"{'ok  ' if ok and count_ok else 'FAIL'} {m}: RESULT={rs[-1] if rs else 'none'}; {chk[-1] if chk else 'no CHECK'}")
        print(f"     TOTAL match/mismatch/unsupported/skipped: baseline {ref} -> gate {cur} "
              f"(match Δ {cur[0]-ref[0]:+d}){' [match dropped]' if not count_ok else ''}")
        bad |= not (ok and count_ok)
    print("GATE B PASS" if not bad else "GATE B FAIL")
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
