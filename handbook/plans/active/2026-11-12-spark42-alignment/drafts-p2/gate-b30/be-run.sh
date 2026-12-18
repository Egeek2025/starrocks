#!/bin/bash
# Step 7/8: run a plan of one side, one test process at a time, each under an in-container timeout.
# 门禁 A,BE 第 5 步,hpdev(来源 wp7/06-run.sh,只换参数)。
# usage: be-run.sh <branch|base> <plan.tsv|plan-slow.tsv|plan-recheck.tsv> [--selftest]
#   --selftest: run only the first 3 'suite' lines of the plan (step 7.4), then stop.
# Restartable: a plan line already in results.tsv is skipped.
# Writes $OUT/results.tsv: binary  mode  filter  rc  status  run  ok  failed  last_run  secs  logfile
#   status: pass | fail (rc 1 with FAILED) | timeout (rc 124/137) | crash (any other rc, or a signal) | nothing-ran
# A process that ran no test at all stops the whole run: that is a driver fault, report it.
. "$(dirname "$0")/lib-hp.sh"
side_conf "$1"; PLAN=$OUT/$(basename "$2"); SELF=${3:-}
[ -f "$PLAN" ] || { echo "no plan $PLAN"; exit 2; }
RES=$OUT/results.tsv; touch "$RES"
assert_idle; assert_no_tpcds
sha0=$(bin_sha)
[ "$sha0" = "$(cat "$OUT/bin.sha")" ] || { echo "STOP: binaries differ from bin.sha (frozen by be-build.sh)"; exit 4; }
n=0; total=$(wc -l < "$PLAN")
[ -n "$SELF" ] && echo "self-test: first 3 suite lines"
while IFS=$'\t' read -r bin mode filter secs; do
    n=$((n+1))
    [ -n "$SELF" ] && { [ "$mode" = suite ] || continue; SELF_N=$((${SELF_N:-0}+1)); [ $SELF_N -le 3 ] || break; }
    key="$bin	$mode	$filter"
    grep -qF "$key	" "$RES" && continue
    safe=$(echo "$bin.$filter" | tr '/*:' '__-' | cut -c1-200)
    log=$OUT/log/$safe.log
    t0=$(date +%s)
    in_env "$secs" "\$STARROCKS_TEST_BINARY_DIR/$bin --gtest_filter='$filter'" > "$log" 2>&1
    rc=$?
    secs_used=$(( $(date +%s) - t0 ))
    run=$(grep -c '^\[ RUN      \]' "$log"); ok=$(grep -c '^\[       OK \]' "$log")
    failed=$(grep -E '^\[  FAILED  \] .*\([0-9]+ ms\)$' "$log" | awk '{print $4}' | paste -sd, -)
    last=$(grep '^\[ RUN      \]' "$log" | tail -1 | awk '{print $4}')
    if [ "$rc" = 0 ]; then st=pass
    elif [ "$rc" = 1 ] && [ -n "$failed" ]; then st=fail
    elif [ "$rc" = 124 ] || [ "$rc" = 137 ]; then st=timeout
    else st=crash; fi
    if [ "$mode" != whole ] && [ "$run" = 0 ]; then st=nothing-ran; fi
    if [ "$rc" = 97 ] && grep -q B30_ENV_FAILED "$log"; then st=env-failed; fi
    printf '%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\n' "$bin" "$mode" "$filter" "$rc" "$st" "$run" "$ok" "${failed:--}" "${last:--}" "$secs_used" "$log" >> "$RES"
    echo "[$n/$total] $st rc=$rc run=$run ok=$ok ${secs_used}s $bin $filter"
    if [ "$st" = env-failed ]; then echo "STOP: the run-be-ut.sh environment failed before $filter (not a test result), see $log"; exit 6; fi
    if [ "$st" = nothing-ran ]; then echo "STOP: $filter ran no test (driver fault), see $log"; exit 5; fi
done < "$PLAN"
sha1=$(bin_sha)
[ "$sha1" = "$sha0" ] && echo "binaries unchanged: ok" || { echo "STOP: binaries changed during the run"; exit 4; }
echo "done: $(wc -l < "$RES") lines in $RES"
