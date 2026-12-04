#!/bin/bash
# Step 5, on hpdev: the full FE unit tests of one side, exactly as run-fe-ut.sh runs them, plus three
# maven options through CUSTOM_MVN (-B: no colour codes):
#   (online, not -o: 13 runs no test in fe-type, so surefire-junit3:2.12.4 of fe-type was never resolved;
#    start the base side 2 minutes after the branch so the few downloads do not overlap)
#   -Dmaven.test.failure.ignore=true      a failing module does not stop the modules after it
#   -DforkedProcessTimeoutInSeconds=900   surefire forks one JVM per test class (reuseForks=false); a class
#                                         that hangs is killed after 15 minutes instead of blocking the run.
#                                         15-report.py lists it and 16-recheck.sh runs it alone on both sides.
# -j 16: 16 forks per side, both sides at once. Whole run under an 8-hour in-container timeout.
. "$(dirname "$0")/lib.sh"
side_conf "$1"; assert_idle
[ -f "$OUT/smoke.log" ] && grep -q 'BUILD SUCCESS' "$OUT/smoke.log" || { echo "STOP: 13-smoke.sh $SIDE has not passed"; exit 4; }
echo "start $SIDE $(date '+%F %T')"
in_fe 28800 "mvn -B -s $SETTINGS -Dmaven.test.failure.ignore=true -DforkedProcessTimeoutInSeconds=900" -j 16 > "$OUT/run.log" 2>&1
rc=$?
echo "end $SIDE $(date '+%F %T') rc=$rc"
grep -E '^\[(INFO|WARNING|ERROR)\] Tests run: [0-9]+, Failures: [0-9]+, Errors: [0-9]+, Skipped: [0-9]+$' "$OUT/run.log" | tail -20
grep -E 'BUILD (SUCCESS|FAILURE)|Total time' "$OUT/run.log" | tail -2
