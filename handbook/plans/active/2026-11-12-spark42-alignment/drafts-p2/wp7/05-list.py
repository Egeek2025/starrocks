#!/usr/bin/env python3
"""Step 6: the test inventory of one side, and the run plan.

usage: 05-list.py <branch|base>

For every UT binary of the side (starrocks_test, starrocks_dw_test, then each other executable *test,
as run-be-ut.sh runs them) it reads --gtest_list_tests through the run-be-ut.sh environment and writes,
under /tmp/r5b-final/<side>/:
  inventory.tsv  binary, suite, case, class     (class: main | slow | s3 | disabled)
  plan.tsv       binary, mode, filter, timeout   (one line = one test process)
Rules (the project's own, wp7-be-runbook.md step 6):
  - s3:       the full name matches *S3* -> not run (run-be-ut.sh excludes *S3* when WITH_AWS=OFF, the default);
  - disabled: DISABLED_ in the suite or case name -> not run (gtest skips them by default);
  - slow:     SLOW_ in the full name -> run later (step 8), one case per process, timeout 900;
  - main:     everything else. A suite whose cases are all main runs as one process 'Suite.*', timeout 600;
              a suite with any s3/slow/disabled case runs its main cases one per process, timeout 300.
  HdfsFileSystemTest is NOT excluded: both trees have java-extensions/hadoop-lib.
A binary that is not a gtest binary (no test list) runs once, whole, timeout 600.
"""
import fnmatch, os, subprocess, sys

side = sys.argv[1]
conf = {"branch": ("r5b-ut-branch", "/workspace"), "base": ("r5b-ut-base", "/up")}
container, tree = conf[side]
AS_APP = ["-u", "1026:1026", "-e", "HOME=/tmp"]
out = f"/tmp/r5b-final/{side}"
bindir = f"{tree}/be/ut_build_Release/test"

def in_env(cmd, secs=600):
    # the same as lib.sh in_env: as app (1026), and a failing environment stops instead of passing silently
    sh = (f"cd {tree} && export STARROCKS_HOME={tree} && {{ . ./env.sh >/dev/null 2>&1 && . ./.r5b-env.sh >/dev/null 2>&1"
          f" || {{ echo R5B_ENV_FAILED; exit 97; }}; }} && {cmd}")
    r = subprocess.run(["docker", "exec", *AS_APP, container, "timeout", "-k", "30", str(secs), "bash", "-c", sh],
                       capture_output=True, text=True, stdin=subprocess.DEVNULL)
    if r.returncode == 97:
        sys.exit(f"STOP: the run-be-ut.sh environment failed in {container}: {r.stdout[-300:]} {r.stderr[-300:]}")
    return r

names = subprocess.run(["docker", "exec", *AS_APP, container, "bash", "-c",
                        f"cd {bindir} && find . -maxdepth 1 -type f -perm -111 -name '*test' -printf '%f\\n' | sort"],
                       capture_output=True, text=True).stdout.split()
order = [b for b in ("starrocks_test", "starrocks_dw_test") if b in names] + \
        [b for b in names if b not in ("starrocks_test", "starrocks_dw_test")]

inv, plan = [], []
for b in order:
    r = in_env(f"{bindir}/{b} --gtest_list_tests", 300)
    suites, cur = {}, None
    for line in r.stdout.splitlines():
        if not line.strip() or line.startswith("[") or line.startswith("Running main"):
            continue
        if not line.startswith(" "):
            tok = line.split()[0]
            if tok.endswith("."):
                cur = tok[:-1]
                suites.setdefault(cur, [])
            continue
        if cur is not None:
            suites[cur].append(line.split()[0])
    if r.returncode != 0 or not suites:
        plan.append((b, "whole", "*", 600))
        inv.append((b, "-", "-", "whole"))
        print(f"{b}: no gtest list (rc={r.returncode}), runs whole", file=sys.stderr)
        continue
    for s, cases in suites.items():
        cls = {}
        for c in cases:
            full = f"{s}.{c}"
            if fnmatch.fnmatchcase(full, "*S3*"):
                cls[c] = "s3"
            elif "DISABLED_" in s or c.startswith("DISABLED_") or "/DISABLED_" in c:
                cls[c] = "disabled"
            elif "SLOW_" in full:
                cls[c] = "slow"
            else:
                cls[c] = "main"
            inv.append((b, s, c, cls[c]))
        mains = [c for c in cases if cls[c] == "main"]
        if mains and len(mains) == len(cases):
            plan.append((b, "suite", f"{s}.*", 600))
        else:
            plan += [(b, "case", f"{s}.{c}", 300) for c in mains]
    print(f"{b}: {len(suites)} suites, {sum(len(v) for v in suites.values())} cases", file=sys.stderr)

with open(f"{out}/inventory.tsv", "w") as f:
    f.writelines("\t".join(map(str, x)) + "\n" for x in inv)
with open(f"{out}/plan.tsv", "w") as f:
    f.writelines("\t".join(map(str, x)) + "\n" for x in plan)
with open(f"{out}/plan-slow.tsv", "w") as f:
    f.writelines(f"{b}\tcase\t{s}.{c}\t900\n" for b, s, c, k in inv if k == "slow")
cnt = {}
for x in inv:
    cnt[x[3]] = cnt.get(x[3], 0) + 1
print(f"{side}: classes {cnt}; processes main={len(plan)} slow={cnt.get('slow', 0)}")
