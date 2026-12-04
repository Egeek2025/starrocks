#!/usr/bin/env python3
"""Step 5 helper, on hpdev: one pass of the 103 statements on whatever version the cluster runs.

usage: 05-run.py <version> <pass-name> <mode>        mode = native | <a Spark dialect mode of config.sh>
  env EXTRA_SET: extra set statements run after the mode's ones (plan variants, 10-variants.sh)
  native : bin/queries/query*.sql, StarRocks dialect
  other  : $W/squeries/q*.sql (spark-sql-perf TPC-DS) after the mode's set statements (env PRE_<mode>, built from config.sh)
One statement at a time through the mysql client, query_timeout 3600. Writes out/res/<mode>/<version>/<pass>/<q>.tsv
(the result rows, as the mysql client prints them) and appends one line per statement to out/times.tsv:
mode version pass query seconds status rows. A failing statement is recorded (status = first 200 characters of the
error) and the pass goes on. A statement that failed with a memory-limit error in an earlier pass of the same version and mode is
recorded as SKIP (0 s) instead of being run again.
"""
import os, subprocess, sys, time
W, OUT, B = os.environ["W"], os.environ["OUT"], os.environ["B"]      # exported by lib.sh (config.sh)
MYSQL = [os.environ.get("MYSQL_BIN", "/usr/local/devstack/bin/mysql"), "-h", os.environ["HP"], "-P", "9030", "-uroot", "-N", "--batch", "-D", os.environ["DB"]]
QT = os.environ["QUERY_TIMEOUT"]
v, pas, mode = sys.argv[1], sys.argv[2], sys.argv[3]
PRE = "" if mode == "native" else os.environ["PRE_" + mode]      # the set statements of the Spark dialect mode (config.sh)
EXTRA = os.environ.get("EXTRA_SET", "")                         # plan variant (10-variants.sh): extra set statements after PRE
qdir = f"{B}/queries" if mode == "native" else f"{W}/squeries"
rdir = f"{OUT}/res/{mode}/{v}/{pas}"
os.makedirs(rdir, exist_ok=True)
# A statement that already failed on this version and mode with a resource error (query memory limit) in an earlier pass is not run
# again: it costs the full time to the failure (minutes) and tells nothing new. It is recorded with status "SKIP ..." and 0 s.
failed = {}
if os.path.exists(f"{OUT}/times.tsv"):
    for l in open(f"{OUT}/times.tsv"):
        f = l.rstrip("\n").split("\t")
        if len(f) == 7 and f[0] == mode and f[1] == v and f[5].startswith("ERR") and "Memory of" in f[5]:
            failed.setdefault(f[3], f[2])
tot = 0.0
with open(f"{OUT}/times.tsv", "a") as tf:
    for q in sorted(os.listdir(qdir)):
        sql = open(f"{qdir}/{q}").read().strip().rstrip(";")
        if q[:-4] in failed:
            tf.write(f"{mode}\t{v}\t{pas}\t{q[:-4]}\t0.000\tSKIP (memory limit exceeded in {failed[q[:-4]]}; not run again)\t0\n"); tf.flush()
            continue
        stmt = f"set query_timeout = {QT}; set enable_plan_advisor = false; " + PRE + EXTRA + sql + "\n;"
        t0 = time.time()
        try:
            r = subprocess.run(MYSQL + ["-e", stmt], capture_output=True, text=True, timeout=int(QT) + 300)
            rc, out, err = r.returncode, r.stdout, r.stderr
        except subprocess.TimeoutExpired:
            rc, out, err = 1, "", "client timeout"
        dt = time.time() - t0
        name = q[:-4]
        if rc == 0:
            st, rows = "ok", out.count("\n")
            open(f"{rdir}/{name}.tsv", "w").write(out)
        else:
            st, rows = "ERR " + err.strip().replace("\t", " ").replace("\n", " ")[:200], 0
        tf.write(f"{mode}\t{v}\t{pas}\t{name}\t{dt:.3f}\t{st}\t{rows}\n"); tf.flush()
        tot += dt
print(f"{mode} {v} {pas}: {tot:.1f} s")
