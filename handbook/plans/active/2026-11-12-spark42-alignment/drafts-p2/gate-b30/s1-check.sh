#!/bin/bash
# 门禁 A test/sql 第 1 步(门禁 C 也先跑它),dev03:只读检查。预期最后一行 "result: PASS"。
# 来源 wp7-fe/20-sql-check.sh;改动:集群制品不再写死 sha(5b 的 BRANCH_FE_CORE 早已过期),改为 hpdev 上 output/fe/lib 全部文件
# 与 starrocks_be 逐个对 stage/$BRANCH_STAGE/MANIFEST;hpdev 分支树逐文件对本机工作树(不只是 cycle.sh sync 传过的文件);
# tester 配置用 5b 起一直在用的那份(/tmp/sr-sqltest.conf 已不在)。
. "$(dirname "$0")/lib-dev.sh"
mkdir -p "$SQ/branch"
bad=0; ok() { echo "ok   $*"; }; no() { echo "FAIL $*"; bad=1; }
fc=$(stage_sha "$BRANCH_STAGE" fe-lib/fe-core-4.1.jar); be=$(stage_sha "$BRANCH_STAGE" starrocks_be)
[ -n "$fc" ] && [ -n "$be" ] && ok "stage/$BRANCH_STAGE: fe-core $fc, BE $be" || no "stage/$BRANCH_STAGE 没有 MANIFEST(第 0 步还没做?)"
cluster_is "$BRANCH_STAGE" && ok "cluster = stage/$BRANCH_STAGE (every fe/lib file and starrocks_be)" || no "cluster is not stage/$BRANCH_STAGE"
hp "ps -eo lstart,args | grep -E '[s]tarrocks_be\$|[S]tarRocksFE' | cut -c1-90; stat -c '%y %n' $BR_HTREE/output/fe/lib/fe-core-4.1.jar $BR_HTREE/output/be/lib/starrocks_be" | sed 's/^/     /'
echo "     (进程启动时间应晚于文件时间)"
# 制品是由现在这棵树构建的:stage 的构建日志晚于 hpdev 树上最新的源文件
t=$(hp "stat -c %Y $W/cycle/build-$BRANCH_STAGE.log 2>/dev/null")
s=$(hp "cd $BR_HTREE && find fe/*/src be/src gensrc/script gensrc/thrift gensrc/proto java-extensions/*/src -type f -printf '%T@\n' 2>/dev/null | sort -n | tail -1 | cut -d. -f1")
[ -n "$t" ] && [ -n "$s" ] && [ "$s" -lt "$t" ] && ok "stage built after the newest source file ($(date -d @"$s" '+%F %T') < $(date -d @"$t" '+%F %T'))" \
    || no "newest source $( [ -n "$s" ] && date -d @"$s" '+%F %T') is not older than build-$BRANCH_STAGE.log $( [ -n "$t" ] && date -d @"$t" '+%F %T')"
hp "[ -f $GATE/branch.manifest ]" || no "hpdev 上没有 branch.manifest(先跑 a0-ship.sh)"
cmp -s <(hp "cat $GATE/branch.manifest") "$GS/branch.manifest" || no "hpdev 上的 branch.manifest 不是本机最新的(重跑 a0-ship.sh)"
python3 "$GB/tree-manifest.py" worktree "$REPO" "$SQ/branch.manifest.now" >/dev/null
cmp -s "$SQ/branch.manifest.now" "$GS/branch.manifest" && ok "local worktree unchanged since a0-ship.sh" || no "本机工作树在 a0-ship.sh 之后又改过(重跑 a0-ship.sh,必要时重建制品)"
v=$(hp "python3 $GATE/bin/tree-manifest.py verify $BR_HTREE $GATE/branch.manifest"); rc=$?
[ $rc = 0 ] && ok "hpdev branch tree = local worktree: $(tail -1 <<< "$v")" || { no "hpdev branch tree differs (rc $rc):"; tail -25 <<< "$v"; }
al=$("${MY[@]}" -e 'show backends' 2>&1 | awk -F'\t' '{print $9}')
[ "$al" = true ] && ok "one BE, alive" || no "backends: $al"
rep=$("${MY[@]}" -e "admin show frontend config like 'default_replication_num'" | awk -F'\t' '{print $3}')
echo "     default_replication_num = $rep (s2-run.sh sets 1 for the run and puts $rep back)"
[ "$rep" = 3 ] && echo "$rep" > "$SQ/replication.orig" || no "default_replication_num 是 '$rep',不是平时的 3(上次没还原?)"
for d in "${SQL_DIRS[@]}" "${C_EXTRA[@]}"; do [ -d "$REPO/test/sql/$d/R" ] || no "no test/sql/$d/R"; done
ns=$(ls -d "$REPO"/test/sql/test_spark_*/ | wc -l)
[ "$ns" = "$C_SPARK_COUNT" ] && ok "${#SQL_DIRS[@]} native + $ns Spark + ${#C_EXTRA[@]} extra directories present" || no "test_spark_* 目录 $ns 个,conf.sh 写的是 $C_SPARK_COUNT"
t=$(grep -c -- '-- result:' "$REPO"/test/sql/test_spark_ansi_*/T/* | awk -F: '{s+=$2} END{print s+0}')   # 5b notes N5;test_spark_collect 的 T 本来就带结果块
[ "$t" = 0 ] && ok "Spark ANSI T files have no result blocks" || no "$t result blocks in the test_spark_ansi_* T files"
[ -x "$PY" ] && ok "tester venv" || no "no $PY"
curl -s -m 5 -o /dev/null -w '%{http_code}' "http://$HP:8030/api/health" | grep -q 200 && ok "FE http 8030" || no "FE http 8030 not answering"
[ -f "$CONF" ] || { [ -f "$CONF_SRC" ] && cp "$CONF_SRC" "$CONF"; }
[ -f "$CONF" ] && sed -n '/^\[cluster\]/,/^\[client\]/p' "$CONF" | grep -E '^ *(host|port|http_port) *=' | tr -d ' ' | sort | tr '\n' ' ' \
    | grep -qx "host=$HP http_port=8030 port=9030 " && ok "tester config $CONF -> $HP:9030" || no "tester config $CONF missing or not $HP:9030/8030"
b=$(tpcds_busy); [ -z "$b" ] && ok "no TPC-DS running" || { no "TPC-DS running:"; echo "$b"; }
b=$(compat_busy); [ -z "$b" ] && echo "     no harness/replay running" || { echo "     harness/replay running (fine for s2 and gate C, not for s3):"; echo "$b" | sed 's/^/     /'; }
[ $bad = 0 ] && echo "result: PASS" || echo "result: FAIL"
