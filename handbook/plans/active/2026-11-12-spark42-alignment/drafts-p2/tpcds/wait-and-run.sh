#!/bin/bash
# dev03:等 hpdev 安静后跑 TPC-DS 全部阶段(run-all.sh all)。别的项目也在 hpdev 上跑构建/测试,不归我们停,只能等。
# usage: BRANCH_STAGE=<stage> wait-and-run.sh <log>
#   - 连续 QUIET_N 次(每分钟一次)没有构建/测试进程且 CPU 空闲 >= 90% 才开始;
#   - run-all.sh 因别的负载停下(rc 3)时重新等待再续跑(已完成的遍会跳过),最多 MAX 次;其他错误直接停;
#   - <log>.load:每 30 秒一行"时间 空闲% 外来构建/测试进程数",用来判断某一遍计时有没有被干扰(assert_quiet 只在每遍开始前查)。
BIN=$(cd "$(dirname "$0")" && pwd); LOG=${1:?log}; QUIET_N=${QUIET_N:-5}; MAX=${MAX:-12}; WAIT_MAX=${WAIT_MAX:-480}
: "${BRANCH_STAGE:?}"
probe() { timeout 25 ssh -o ConnectTimeout=8 hpdev 'i=$(vmstat 5 2 | tail -1 | awk "{print \$15}"); n=$(ps -eo args | grep -E "starrocks_test|surefire|classworlds|run-be-ut|run-fe-ut|build\.sh" | grep -vc grep); echo "$i $n"' 2>/dev/null | tail -1; }
( while :; do echo "$(date '+%F %T') $(probe)"; sleep 23; done >> "$LOG.load" ) & S=$!
trap 'kill $S 2>/dev/null' EXIT
for try in $(seq 1 $MAX); do
    q=0; w=0
    while [ $q -lt $QUIET_N ]; do
        read -r i n < <(probe); [ "${i:-0}" -ge 90 ] 2>/dev/null && [ "${n:-1}" = 0 ] && q=$((q+1)) || q=0
        w=$((w+1)); [ $w -le $WAIT_MAX ] || { echo "STOP: 等了 $w 次仍不空闲" | tee -a "$LOG"; exit 3; }
        [ $q -lt $QUIET_N ] && sleep 50
    done
    echo "##### 第 $try 次开始 $(date '+%F %T')(等待 $w 次探测)" | tee -a "$LOG"
    "$BIN/../gate-b31/d-check.sh" >> "$LOG" 2>&1 || { tail -20 "$LOG" | grep -E "^FAIL" ; tail -30 "$LOG" | grep "^FAIL" | grep -qvE "unit tests running|cpu idle" && { echo "STOP: d-check"; exit 4; }; continue; }
    "$BIN/run-all.sh" all >> "$LOG" 2>&1; rc=$?
    echo "##### 第 $try 次结束 rc=$rc $(date '+%F %T')" | tee -a "$LOG"
    [ $rc = 3 ] || exit $rc
done
echo "STOP: 重试 $MAX 次"; exit 3
