#!/bin/bash
# Step S2, on dev03: the 19 directories on the branch cluster, as batch 3 ran them (-c 2, the tester's own
# reruns), then every failing case file once more alone (-c 1). Restartable: a directory already in
# branch/dirs.tsv is skipped. default_replication_num is 1 during the run (one BE) and put back at the end.
. "$(dirname "$0")/lib-sql.sh"
mkdir -p "$SQ/branch"; touch "$SQ/branch/dirs.tsv"
orig=$(cat "$SQ/replication.orig" 2>/dev/null) || { echo "STOP: run 20-sql-check.sh first"; exit 2; }
restore() { "${MY[@]}" -e "ADMIN SET FRONTEND CONFIG ('default_replication_num' = '$orig')"
            echo "default_replication_num back to: $("${MY[@]}" -e "admin show frontend config like 'default_replication_num'" | awk -F'\t' '{print $3}')"; }
trap restore EXIT
"${MY[@]}" -e "ADMIN SET FRONTEND CONFIG ('default_replication_num' = '1')"
for d in "${DIRS[@]}"; do
    grep -q "^$d	" "$SQ/branch/dirs.tsv" && continue
    log=$SQ/branch/$d.log; t0=$(date +%s)
    sqlrun "sql/$d" 2 "$log"; rc=$?
    printf '%s\t%s\t%s\t%s\t%s\n' "$d" "$rc" "$(sqlsum "$log")" "$(( $(date +%s) - t0 ))" "$(sqlfails "$log" | wc -l)" >> "$SQ/branch/dirs.tsv"
    echo "$(tail -1 "$SQ/branch/dirs.tsv")"
done
# failing case files, alone
for d in "${DIRS[@]}"; do sqlfails "$SQ/branch/$d.log"; done | cut -d: -f1 | sort -u > "$SQ/branch/fail-files.txt"
touch "$SQ/branch/alone.tsv"
while read -r f; do
    [ -n "$f" ] || continue; grep -q "^$f	" "$SQ/branch/alone.tsv" && continue
    log=$SQ/branch/alone-$(basename "$f").log
    sqlrun "$f" 1 "$log"; rc=$?
    printf '%s\t%s\t%s\t%s\n' "$f" "$rc" "$(sqlsum "$log")" "$(sqlfails "$log" | tr '\n' ' ')" >> "$SQ/branch/alone.tsv"
    echo "alone: $(tail -1 "$SQ/branch/alone.tsv")"
done < "$SQ/branch/fail-files.txt"
echo "branch done: $(wc -l < "$SQ/branch/dirs.tsv") directories, $(wc -l < "$SQ/branch/fail-files.txt") failing files rerun alone"
