#!/bin/bash
# 门禁 A test/sql 第 2 步,dev03:分支集群(stage/$BRANCH_STAGE)上跑 17 个原生目录。来源 wp7-fe/21-sql-run.sh;改动:
#   - 目录轮 -c 2 之后，有 @sequential 用例的目录再跑一轮 "-c 1 -a sequential"(5b 只补了 extract_range 一个目录;
#     test_agg 3、test_agg_function 2、test_function 3、test_join 10 个文件里的 sequential 用例 5b 都没跑到);
#   - 失败的文件单独重跑(-c 1;文件里有 @sequential 用例时再加一轮 -a sequential);
#   - 结果在 $GS/sql(不在 /tmp)。
# 可以中断后重跑:dirs.tsv / alone.tsv 里已有的行跳过。default_replication_num 运行期间设 1(只有一个 BE),结束时(含中断)改回。
. "$(dirname "$0")/lib-dev.sh"
mkdir -p "$SQ/branch"; touch "$SQ/branch/dirs.tsv" "$SQ/branch/alone.tsv"
orig=$(cat "$SQ/replication.orig" 2>/dev/null) || stop "先跑 s1-check.sh"
cluster_is "$BRANCH_STAGE" || stop "集群不是 stage/$BRANCH_STAGE"
[ -z "$(tpcds_busy)" ] || stop "TPC-DS 在跑"
restore() { "${MY[@]}" -e "ADMIN SET FRONTEND CONFIG ('default_replication_num' = '$orig')"
            echo "default_replication_num back to: $("${MY[@]}" -e "admin show frontend config like 'default_replication_num'" | awk -F'\t' '{print $3}')"; }
trap restore EXIT
"${MY[@]}" -e "ADMIN SET FRONTEND CONFIG ('default_replication_num' = '1')"
row() {  # row <key> <target> <concurrency> <log> [attr]
    local t0 rc; t0=$(date +%s)
    sqlrun "$2" "$3" "$4" "${5:-}"; rc=$?
    printf '%s\t%s\t%s\t%s\t%s\n' "$1" "$rc" "$(sqlsum "$4")" "$(( $(date +%s) - t0 ))" "$(sqlfails "$4" | wc -l)" >> "$SQ/branch/dirs.tsv"
    echo "$(tail -1 "$SQ/branch/dirs.tsv")"
}
for d in "${SQL_DIRS[@]}"; do
    grep -q "^$d	" "$SQ/branch/dirs.tsv" || row "$d" "sql/$d" 2 "$SQ/branch/$d.log"
    if has_seq "sql/$d"; then grep -q "^$d@seq	" "$SQ/branch/dirs.tsv" || row "$d@seq" "sql/$d" 1 "$SQ/branch/$d@seq.log" sequential; fi
done
# 失败的文件，单独
for f in "$SQ"/branch/test_*.log; do sqlfails "$f"; done | cut -d: -f1 | sort -u > "$SQ/branch/fail-files.txt"
while read -r f; do
    [ -n "$f" ] || continue; grep -q "^$f	" "$SQ/branch/alone.tsv" && continue
    log=$SQ/branch/alone-$(basename "$f").log
    sqlrun "$f" 1 "$log"; rc=$?
    fails=$(sqlfails "$log"); st=$(sqlsum "$log" | cut -f2)
    if has_seq "$f"; then
        sqlrun "$f" 1 "$log.seq" sequential; rc=$(( rc | $? ))
        fails=$(printf '%s\n%s\n' "$fails" "$(sqlfails "$log.seq")" | sed '/^$/d' | sort -u)
        [ -z "$fails" ] && st=OK || st="FAILED (failures=$(printf '%s\n' "$fails" | wc -l))"
    fi
    printf '%s\t%s\t%s\t%s\t%s\n' "$f" "$rc" "$(sqlsum "$log" | cut -f1)" "$st" "$(echo $fails)" >> "$SQ/branch/alone.tsv"
    echo "alone: $(tail -1 "$SQ/branch/alone.tsv")"
done < "$SQ/branch/fail-files.txt"
echo "branch done: $(wc -l < "$SQ/branch/dirs.tsv") runs, $(wc -l < "$SQ/branch/fail-files.txt") failing files rerun alone, $(awk -F'\t' '$4 != "OK"' "$SQ/branch/alone.tsv" | wc -l) still failing"
