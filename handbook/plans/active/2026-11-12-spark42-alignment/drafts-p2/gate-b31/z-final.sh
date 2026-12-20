#!/bin/bash
# 门禁收尾,dev03(只读):集群回到发布候选、环境还原，并把四个门禁的结论行收在一起。预期最后一行 "result: PASS"。
# usage: z-final.sh <replay-check 日志目录>
. "$(dirname "$0")/lib-dev.sh"
bad=0; ok() { echo "ok   $*"; }; no() { echo "FAIL $*"; bad=1; }
echo "== environment"
cluster_is "$BRANCH_STAGE" && ok "cluster = stage/$BRANCH_STAGE" || no "cluster is not stage/$BRANCH_STAGE"
al=$("${MY[@]}" -e 'show backends' 2>&1 | awk -F'\t' '{print $9}'); [ "$al" = true ] && ok "BE alive" || no "backends: $al"
rep=$("${MY[@]}" -e "admin show frontend config like 'default_replication_num'" | awk -F'\t' '{print $3}')
[ "$rep" = 3 ] && ok "default_replication_num 3" || no "default_replication_num $rep"
b=$(ut_busy; compat_busy; tpcds_busy); [ -z "$b" ] && ok "nothing of the gate still running on hpdev" || { no "still running:"; echo "$b"; }
for c in "$BR_C" "$BASE_C"; do echo "     $c: $(hp "docker top $c -eo args | tail -n +2 | tr '\n' ';'")"; done
"$CYCLE" status 2>&1 | grep -E 'sr-sparkcompat|cluster fe-core|plugin' | sed 's/^/     /'
echo "== gate A: BE ($GATE/be-report.md)"
hp "sed -n '/^## counts/,/^## both/p' $GATE/be-report.md 2>/dev/null | grep -E '^- |^## branch only'" || no "no BE report"
echo "== gate A: FE ($GATE/fe/report.md)"
hp "grep -E '^- (branch|base):|^## (branch only|new tests that are not ok)' $GATE/fe/report.md 2>/dev/null" || no "no FE report"
echo "== gate A: test/sql ($SQ/report.md)"
tail -3 "$SQ/report.md" 2>/dev/null || no "no test/sql report"
echo "== gate B"
if [ $# = 1 ]; then r=$(python3 "$GB/b-check.py" "$1" 2>&1); echo "$r" | tail -20
    grep -qx 'GATE B PASS' <<< "$r" && ok "gate B" || no "gate B"
else no "gate B: give the replay-check log directory"; fi
echo "== gate C ($GS/c/dirs.tsv)"
n=$(wc -l < "$GS/c/dirs.tsv" 2>/dev/null); okn=$(awk -F'\t' '$4 == "OK" && $3 > 0' "$GS/c/dirs.tsv" 2>/dev/null | wc -l)
want=$(( C_SPARK_COUNT + ${#C_EXTRA[@]} ))
[ "$okn" = "$want" ] && [ "${n:-0}" = "$want" ] && ok "gate C: $okn/$want OK" || no "gate C: $okn OK of ${n:-0} run, $want expected"
echo "== gate D"
r=$(. "$PLAN/tpcds/config.sh"; hp "tail -1 $W/$RUN_NAME/report.md; grep -E '^- (native|legacy|ansi):' $W/$RUN_NAME/report.md; grep -E 'DIFF' $W/$RUN_NAME/variants.md | tail -1")
echo "$r" | sed 's/^/     /'
echo "$r" | grep -q '^GATE: PASS' && ok "TPC-DS report GATE: PASS" || no "TPC-DS report is not GATE: PASS"
[ $bad = 0 ] && echo "result: PASS" || echo "result: FAIL"
