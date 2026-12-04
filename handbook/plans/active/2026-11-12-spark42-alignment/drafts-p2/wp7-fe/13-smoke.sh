#!/bin/bash
# Step 4, on hpdev, one side at a time (branch, then base): the build and a smoke test.
#   run-fe-ut.sh with 'clean' in front: the whole fe reactor is rebuilt from the synced sources, the
#   artifacts the full run needs (surefire providers included) are resolved online now, once, so the
#   full run can be offline (-o) and the two sides never write the shared repository at the same time.
#   Every module is built in one reactor and nothing is installed, so each side's fe-core is compiled
#   and tested against its own fe-parser/fe-type (N19); 15-report.py prints the test classpath as proof.
# -B (batch mode): no ANSI colour codes in the log, so the checks below and 15-report.py can match lines.
# Expected: rc=0, "BUILD SUCCESS", AggregateTest with Failures: 0, Errors: 0.
. "$(dirname "$0")/lib.sh"
side_conf "$1"; assert_idle
log=$OUT/smoke.log
echo "smoke $SIDE: log $log"
in_fe 7200 "mvn -B -s $SETTINGS clean" -j 16 --test com.starrocks.sql.plan.AggregateTest > "$log" 2>&1
rc=$?
sed -i 's/\x1b\[[0-9;]*m//g' "$log"   # -B already turns colour off; this also cleans an older log
line=$(grep -E 'Tests run: [0-9]+, .* -- in com\.starrocks\.sql\.plan\.AggregateTest$' "$log" | tail -1)
echo "rc=$rc"; echo "$line"; grep -E 'BUILD (SUCCESS|FAILURE)|Total time' "$log" | tail -2
if [ $rc = 0 ] && grep -q 'BUILD SUCCESS' "$log" && echo "$line" | grep -q 'Failures: 0, Errors: 0'; then
    echo "SMOKE PASS"
else
    echo "SMOKE FAIL: stop here and report (last 30 lines of $log below)"; tail -30 "$log"; exit 1
fi
