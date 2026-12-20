#!/bin/bash
# 门禁 A,FE 第 1 步,hpdev(来源 wp7-fe/13-smoke.sh;改动:离线 -o,不往共享的 /m2 下载或写入任何东西,缺依赖就 STOP)。
# 一次一侧(先分支后基线):整个 fe 反应堆 clean 后构建，再跑 AggregateTest 冒烟。
#   run-fe-ut.sh with 'clean' in front: the whole fe reactor is rebuilt from the verified sources (a4-check.sh), offline:
#   every artifact was resolved into /m2 by the 5b runs (2026-11-18) and the fix rounds since.
#   Every module is built in one reactor and nothing is installed, so each side's fe-core is compiled
#   and tested against its own fe-parser/fe-type (N19); fe-report.py prints the test classpath as proof.
# -B (batch mode): no ANSI colour codes in the log, so the checks below and fe-report.py can match lines.
# Expected: rc=0, "BUILD SUCCESS", AggregateTest with Failures: 0, Errors: 0.
. "$(dirname "$0")/lib-hp.sh"
side_conf "$1"; assert_idle; assert_no_tpcds
FOUT=$GATE/fe/$SIDE; mkdir -p "$FOUT"
log=$FOUT/smoke.log
echo "smoke $SIDE: log $log"
in_fe 7200 "mvn -B -o -s $SETTINGS clean" -j $FE_J --test com.starrocks.sql.plan.AggregateTest > "$log" 2>&1
rc=$?
sed -i 's/\x1b\[[0-9;]*m//g' "$log"   # -B already turns colour off; this also cleans an older log
line=$(grep -E 'Tests run: [0-9]+, .* -- in com\.starrocks\.sql\.plan\.AggregateTest$' "$log" | tail -1)
echo "rc=$rc"; echo "$line"; grep -E 'BUILD (SUCCESS|FAILURE)|Total time' "$log" | tail -2
if [ $rc = 0 ] && grep -q 'BUILD SUCCESS' "$log" && echo "$line" | grep -q 'Failures: 0, Errors: 0'; then
    echo "SMOKE PASS"
else
    echo "SMOKE FAIL: stop here and report (last 30 lines of $log below)"; tail -30 "$log"
    grep -qE 'offline|Cannot access .* in offline mode|has not been downloaded' "$log" && echo "(离线缺依赖:报给需求负责人决定是否联网补一次)"
    exit 1
fi
