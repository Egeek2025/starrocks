#!/bin/bash
# 门禁 A,FE 第 2 步,hpdev(来源 wp7-fe/14-run.sh;改动:离线 -o,结果在 $GATE/fe/<side>)。
# The full FE unit tests of one side, exactly as run-fe-ut.sh runs them, plus maven options through CUSTOM_MVN (-B: no colour codes):
#   -o                                    offline: surefire-junit3:2.12.4 of fe-type was resolved by the 5b run (N54)
#   -Dmaven.test.failure.ignore=true      a failing module does not stop the modules after it
#   -DforkedProcessTimeoutInSeconds=900   surefire forks one JVM per test class (reuseForks=false); a class
#                                         that hangs is killed after 15 minutes instead of blocking the run.
#                                         fe-report.py lists it and fe-recheck.sh runs it alone on both sides.
# -j 16: 16 forks per side. 5b ran the two sides one after the other (about 17 minutes each); the gate does the same.
# Whole run under an 8-hour in-container timeout.
. "$(dirname "$0")/lib-hp.sh"
side_conf "$1"; assert_idle; assert_no_tpcds
FOUT=$GATE/fe/$SIDE; mkdir -p "$FOUT"
[ -f "$FOUT/smoke.log" ] && grep -q 'BUILD SUCCESS' "$FOUT/smoke.log" || { echo "STOP: fe-smoke.sh $SIDE has not passed"; exit 4; }
[ ! -e "$FOUT/run.log" ] || { echo "STOP: $FOUT/run.log exists: the full run of $SIDE already ran (move it away only on the lead's word)"; exit 4; }
echo "start $SIDE $(date '+%F %T')"
in_fe 28800 "mvn -B -o -s $SETTINGS -Dmaven.test.failure.ignore=true -DforkedProcessTimeoutInSeconds=$FE_FORK_TIMEOUT" -j $FE_J > "$FOUT/run.log" 2>&1
rc=$?
echo "end $SIDE $(date '+%F %T') rc=$rc"
grep -E '^\[(INFO|WARNING|ERROR)\] Tests run: [0-9]+, Failures: [0-9]+, Errors: [0-9]+, Skipped: [0-9]+$' "$FOUT/run.log" | tail -20
grep -E 'BUILD (SUCCESS|FAILURE)|Total time' "$FOUT/run.log" | tail -2
