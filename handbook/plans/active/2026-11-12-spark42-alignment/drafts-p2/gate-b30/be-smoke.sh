#!/bin/bash
# The environment of .b30-env.sh must run the smoke suites cleanly (5b: FileReaderTest*:PosixFileSystemTest* = 98 [ RUN ],
# 0 FAILED on both sides; the branch has upstream merges since, so the gate asks for rc 0, at least 90 cases, 0 FAILED).
# 门禁 A,BE 第 3 步,hpdev(来源 wp7/04-smoke.sh)。usage: be-smoke.sh <branch|base>
. "$(dirname "$0")/lib-hp.sh"
side_conf "$1"
assert_idle
log=$OUT/smoke.log
in_env 900 "\$STARROCKS_TEST_BINARY_DIR/starrocks_test --gtest_filter='FileReaderTest*:PosixFileSystemTest*'" > "$log" 2>&1
rc=$?
grep -q B30_ENV_FAILED "$log" && { echo "STOP: the run-be-ut.sh environment failed, see $log"; exit 1; }
run=$(grep -c '^\[ RUN      \]' "$log"); failed=$(grep -c '^\[  FAILED  \].*ms)$' "$log")
echo "$SIDE smoke: rc=$rc run=$run failed=$failed ($log)"
[ "$rc" = 0 ] && [ "$run" -ge 90 ] && [ "$failed" = 0 ] && echo "SMOKE PASS" || { echo "SMOKE FAIL: stop here and report"; exit 1; }
