#!/bin/bash
# Step S3, on dev03, only when 21-sql-run.sh left failing files (branch/alone.tsv not OK) and only after
# "同意部署" in notes: switch hpdev to the baseline, run every such file alone (-c 1) there, switch back.
# The switch back runs even when a run fails (trap). Writes base/alone.tsv.
. "$(dirname "$0")/lib-sql.sh"
mkdir -p "$SQ/base"; touch "$SQ/base/alone.tsv"
awk -F'\t' '$4 != "OK"' "$SQ/branch/alone.tsv" | cut -f1 > "$SQ/base/files.txt"
[ -s "$SQ/base/files.txt" ] || { echo "nothing to recheck on the baseline: every failing file passed alone"; exit 0; }
cat "$SQ/base/files.txt"
back() { ssh hpdev /tmp/r5b-final/fe/bin/22-swap.sh branch; }
out=$(ssh hpdev /tmp/r5b-final/fe/bin/22-swap.sh base); rc=$?; echo "$out"
trap back EXIT
# the baseline must really be running: its own fe-core, and the BE alive
if [ $rc != 0 ] || echo "$out" | grep -q "FE_CORE $BRANCH_FE_CORE" || ! echo "$out" | grep -q 'BE alive: true'; then
    echo "STOP: the cluster is not on a working baseline (above); switching back"; exit 3; fi
echo "version on base: $("${MY[@]}" -e 'select current_version()')"
"${MY[@]}" -e "ADMIN SET FRONTEND CONFIG ('default_replication_num' = '1')"   # an FE restart resets it
while read -r f; do
    grep -q "^$f	" "$SQ/base/alone.tsv" && continue
    log=$SQ/base/alone-$(basename "$f").log
    sqlrun "$f" 1 "$log"; rc=$?
    printf '%s\t%s\t%s\t%s\n' "$f" "$rc" "$(sqlsum "$log")" "$(sqlfails "$log" | tr '\n' ' ')" >> "$SQ/base/alone.tsv"
    echo "base: $(tail -1 "$SQ/base/alone.tsv")"
done < "$SQ/base/files.txt"
