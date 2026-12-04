#!/bin/bash
# Step 5.3: the environment of .r5b-env.sh must give the same result as run-be-ut.sh gave at 21:20
# (FileReaderTest*:PosixFileSystemTest*: 98 [ RUN ], 0 FAILED).
# usage: 04-smoke.sh <branch|base>
. "$(dirname "$0")/lib.sh"
side_conf "$1"
assert_idle
log=$OUT/smoke.log
in_env 900 "\$STARROCKS_TEST_BINARY_DIR/starrocks_test --gtest_filter='FileReaderTest*:PosixFileSystemTest*'" > "$log" 2>&1
rc=$?
grep -q R5B_ENV_FAILED "$log" && { echo "STOP: the run-be-ut.sh environment failed, see $log"; exit 1; }
run=$(grep -c '^\[ RUN      \]' "$log"); failed=$(grep -c '^\[  FAILED  \].*ms)$' "$log")
echo "$SIDE smoke: rc=$rc run=$run failed=$failed ($log)"
[ "$rc" = 0 ] && [ "$run" = 103 ] && [ "$failed" = 0 ] && echo "SMOKE PASS" || { echo "SMOKE FAIL: stop here and report"; exit 1; }
