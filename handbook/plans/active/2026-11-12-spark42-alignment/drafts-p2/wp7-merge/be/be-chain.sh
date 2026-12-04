#!/bin/bash
# merge41 BE full UT: merge side only, base results reused. Calls the wp7 scripts (copies) in runbook order.
set -o pipefail
cd /tmp/r5b-merge/bin
step() { echo "=== $(date "+%F %T") $*"; "$@" || { echo "CHAIN STOP at: $* rc=$?"; exit 1; }; }
step ./02-build.sh branch
step grep '^CMAKE_EXE_LINKER_FLAGS:STRING=-Wl,--strip-debug' /usr/local/devstack/workspaces/starrocks/merge41/be/ut_build_Release/CMakeCache.txt
step ./03-env.sh branch
step ./04-smoke.sh branch
step ./05-list.py branch
step ./06-run.sh branch plan.tsv --selftest
echo "load before main run: $(uptime)"
step ./06-run.sh branch plan.tsv
step ./06-run.sh branch plan-slow.tsv
step ./07-report.py recheck
echo "=== $(date "+%F %T") recheck both sides"
./06-run.sh branch plan-recheck.tsv & p1=$!; ./06-run.sh base plan-recheck.tsv & p2=$!; wait $p1 || echo "recheck branch rc=$?"; wait $p2 || echo "recheck base rc=$?"
step ./07-report.py final
echo "CHAIN DONE $(date "+%F %T")"
