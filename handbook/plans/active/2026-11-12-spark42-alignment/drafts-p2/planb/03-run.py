#!/usr/bin/env python3
"""步骤 3:在集群上跑 queries/qNN.sql。usage: 03-run.py <native|legacy|ansi>
每条语句单独用 mysql 客户端执行(-N --batch,NULL 打印为 NULL),结果写 out/<模式>/qNN.<i>.tsv,状态写 out/<模式>/status.tsv:
查询、语句序号、秒数、ok 或 ERR 加错误前 300 字、行数。会话设置:query_timeout 3600、关 plan advisor;
原生模式另加 PIPES_AS_CONCAT(规范 4.2.3.4 允许的厂商拼接写法，只在本会话生效);Spark 两种模式另加 sql_dialect、spark_version、spark_ansi_enabled,和 TPC-DS 套件相同。"""
import os, subprocess, sys, time
P = os.environ.get("P", "/usr/local/devstack/tpcds-ab/planb")
MYSQL = ["/usr/local/devstack/bin/mysql", "-h", "200.100.152.126", "-P", "9030", "-uroot", "-N", "--batch", "-D", "tpcds_sf1"]
mode = sys.argv[1]
PRE = {"native": "set sql_mode = 'ONLY_FULL_GROUP_BY,PIPES_AS_CONCAT'; ",   # 模板用 || 拼接(q05、q66、q80、q84);原生默认把 || 当 OR
       "legacy": "set sql_dialect='spark'; set spark_version='3.5'; set spark_ansi_enabled=false; ",
       "ansi": "set sql_dialect='spark'; set spark_version='4.2'; set spark_ansi_enabled=true; "}[mode]
out = f"{P}/out/{mode}"; os.makedirs(out, exist_ok=True)
with open(f"{out}/status.tsv", "w") as st:
    for q in sorted(f for f in os.listdir(f"{P}/queries") if f.endswith(".sql")):
        stmts = [s.strip() for s in open(f"{P}/queries/{q}").read().split(";") if s.strip()]
        for i, s in enumerate(stmts, 1):
            t0 = time.time()
            try:
                r = subprocess.run(MYSQL + ["-e", "set query_timeout = 3600; set enable_plan_advisor = false; " + PRE + s + "\n;"],
                                   capture_output=True, text=True, timeout=3900)
                rc, o, e = r.returncode, r.stdout, r.stderr
            except subprocess.TimeoutExpired:
                rc, o, e = 1, "", "client timeout"
            dt = time.time() - t0
            name = q[:-4]
            if rc == 0:
                open(f"{out}/{name}.{i}.tsv", "w").write(o); stat, rows = "ok", o.count("\n")
            else:
                stat, rows = "ERR " + e.strip().replace("\t", " ").replace("\n", " ")[:300], 0
            st.write(f"{name}\t{i}\t{dt:.2f}\t{stat}\t{rows}\n"); st.flush()
print(mode, "done")
