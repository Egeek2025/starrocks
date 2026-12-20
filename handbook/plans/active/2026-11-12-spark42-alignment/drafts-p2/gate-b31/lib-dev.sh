#!/bin/bash
# dev03 上 test/sql 与门禁 B、C、D 检查脚本共用的函数(来源 wp7-fe/lib-sql.sh,只换参数;另加 @sequential 用例的串行轮)。
_b31=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
. "$_b31/conf.sh"
PY=/home/app/workspaces/starrocks/sqltest-venv/bin/python3   # sql-tester 的 venv(2026-11-28 起在持久目录)
HP=200.100.152.126
SQ=$GS/sql
CONF=$SQ/sr-sqltest-hpdev.conf
CONF_SRC=/tmp/r5b-final-sql/sr-sqltest-hpdev.conf             # 5b 起 cycle.sh sql 一直在用的那份(/tmp/sr-sqltest.conf 已不在)
MY=(mysql -h "$HP" -P 9030 -uroot -N)
stop() { echo "STOP: $*"; exit "${STOP_RC:-4}"; }
hp() { ssh "$HPDEV" "$@" 2>&1 | grep -v '^UOS Server'; return "${PIPESTATUS[0]}"; }
# sqlrun <-d 目标> <并发> <日志> [attr]:run.py 跑一个用例目录或文件;attr=sequential 时只跑 @sequential 用例(run.py 强制并发 1)
sqlrun() { (cd "$REPO/test" && timeout -k 30 3600 "$PY" run.py -d "$1" --config "$CONF" -c "$2" ${4:+-a "$4"}) > "$3" 2>&1; }
# 目录或文件里有没有 @sequential 用例
has_seq() { local t=$REPO/test/$1; [ -d "$t" ] && t=$t/T || t=${t/\/R\//\/T\/}; grep -rlq -- '^-- name:.*@sequential' "$t" 2>/dev/null; }
# run.py 日志的 FAIL/ERROR 行 -> 'sql/<dir>/R/<file>:<case>',一行一条
sqlfails() { grep -E '^(FAIL|ERROR): ' "$1" | sed -E 's/^(FAIL|ERROR): [0-9]+ *: //' | sort -u; }
sqlsum() { local ran st; ran=$(grep -oE '^Ran [0-9]+' "$1" | tail -1 | cut -d' ' -f2)
           st=$(grep -E '^(OK|FAILED)' "$1" | tail -1); echo "${ran:-0}	${st:-no-summary}"; }
# 集群现在跑的是不是 stage/<名> 的制品:hpdev 上 output/fe/lib 全部文件与 starrocks_be 的 sha256 逐个对 MANIFEST(tpcds lib.sh 的 cluster_manifest)
cluster_is() { hp "cd $W/bin && . ./lib.sh >/dev/null && diff <(cluster_manifest) $W/stage/$1/MANIFEST >/dev/null"; }
stage_sha() { hp "grep -E ' $2\$' $W/stage/$1/MANIFEST | cut -c1-16"; }   # stage_sha <名> <fe-lib/fe-core-4.1.jar|starrocks_be>
# Spark 对照容器里有没有 harness/回放在跑(cycle.sh 的 sc_ps)
compat_busy() { local c; for c in sr-sparkcompat-35 sr-sparkcompat-42; do hp "docker exec $c ps -eo pid,etime,args" | grep -E 'diff/run\.py|replay\.py' | grep -v grep; done; }
tpcds_busy() { hp "ps -eo pid,args | grep -E 'tpcds-ab/bin/(06-ab|05-run|10-variants|08-spark-ref|run-all)' | grep -v grep"; }
ut_busy() { hp "ps -eo pid,args | grep -E 'starrocks_test|starrocks_dw_test|surefire|run-be-ut|run-fe-ut' | grep -v grep"; }
