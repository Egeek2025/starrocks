#!/bin/bash
# 门禁 A test/sql 第 3 步,dev03:只有 s2 留下仍失败的文件(branch/alone.tsv 第 4 列不是 OK)才跑，且只在 notes-b31.md 里有
# "同意部署 v0" 之后跑:hpdev 集群切到基线 stage/$BASE_STAGE(tpcds-ab 的 02-swap.sh,FE lib 整个目录与 BE 一起换,只 docker restart),
# 逐个单跑这些文件(-c 1,有 @sequential 用例的再跑一轮),再切回 stage/$BRANCH_STAGE。切回在 trap 里，失败或中断也会切回;
# 02-swap.sh 切完逐个核对 output/fe/lib 与 starrocks_be 的 sha256 等于 MANIFEST,不等就 STOP。
# 来源 wp7-fe/22-sql-base.sh;改动:5b 的 22-swap.sh 用的 /tmp/r5b-upstream-hp/output/fe/lib 与 /tmp/r5b-upstream-be 已被清空，改用 stage/v0。
# 切换期间不能有 harness/回放(它们核对共享集群的构建)、TPC-DS、其他 test/sql。
. "$(dirname "$0")/lib-dev.sh"
mkdir -p "$SQ/base"; touch "$SQ/base/alone.tsv"
awk -F'\t' '$4 != "OK"' "$SQ/branch/alone.tsv" | cut -f1 > "$SQ/base/files.txt"
[ -s "$SQ/base/files.txt" ] || { echo "nothing to recheck on the baseline: every failing file passed alone"; exit 0; }
cat "$SQ/base/files.txt"
grep -q "同意部署 $BASE_STAGE" "$NOTES" 2>/dev/null || stop "notes-b31.md 里还没有\"同意部署 $BASE_STAGE\"(切共享集群)"
hpc=$(hp "cat $W/stage/$BASE_STAGE/.commit"); { [ "$hpc" = "$BASE_COMMIT" ] || [ "$hpc" = "uncommitted on $BASE_COMMIT" ] || [ "$hpc" = "$BASE_COMMIT_ALT" ] || [ "$hpc" = "uncommitted on $BASE_COMMIT_ALT" ]; } || stop "stage/$BASE_STAGE/.commit ($hpc) 不是 $BASE_COMMIT"
hp "cd $W/stage/$BASE_STAGE && sha256sum -c --quiet MANIFEST" || stop "stage/$BASE_STAGE 的文件与它的 MANIFEST 不符"
b=$(compat_busy; tpcds_busy); [ -z "$b" ] || { echo "$b"; stop "harness/回放或 TPC-DS 在跑，不能切集群"; }
cluster_is "$BRANCH_STAGE" || stop "切换前集群不是 stage/$BRANCH_STAGE"
back() { echo "== swap back to $BRANCH_STAGE"; hp "$W/bin/02-swap.sh $BRANCH_STAGE"
         cluster_is "$BRANCH_STAGE" && echo "branch artifacts restored: identical to stage/$BRANCH_STAGE/MANIFEST" \
             || echo "STOP: the cluster is not stage/$BRANCH_STAGE after the swap back"; }
trap back EXIT
out=$(hp "$W/bin/02-swap.sh $BASE_STAGE"); rc=$?; echo "$out"
if [ $rc != 0 ] || ! cluster_is "$BASE_STAGE" || ! echo "$out" | grep -q 'BE_ALIVE true'; then
    stop "集群没有在基线上正常运行(上面);切回"; fi
echo "version on base: $("${MY[@]}" -e 'select current_version()')"
"${MY[@]}" -e "ADMIN SET FRONTEND CONFIG ('default_replication_num' = '1')"   # FE 重启后回到 fe.conf 的值;切回时再重启一次
while read -r f; do
    grep -q "^$f	" "$SQ/base/alone.tsv" && continue
    log=$SQ/base/alone-$(basename "$f").log
    sqlrun "$f" 1 "$log"; rc=$?
    fails=$(sqlfails "$log"); st=$(sqlsum "$log" | cut -f2)
    if has_seq "$f"; then
        sqlrun "$f" 1 "$log.seq" sequential; rc=$(( rc | $? ))
        fails=$(printf '%s\n%s\n' "$fails" "$(sqlfails "$log.seq")" | sed '/^$/d' | sort -u)
        [ -z "$fails" ] && st=OK || st="FAILED (failures=$(printf '%s\n' "$fails" | wc -l))"
    fi
    printf '%s\t%s\t%s\t%s\t%s\n' "$f" "$rc" "$(sqlsum "$log" | cut -f1)" "$st" "$(echo $fails)" >> "$SQ/base/alone.tsv"
    echo "base: $(tail -1 "$SQ/base/alone.tsv")"
done < "$SQ/base/files.txt"
