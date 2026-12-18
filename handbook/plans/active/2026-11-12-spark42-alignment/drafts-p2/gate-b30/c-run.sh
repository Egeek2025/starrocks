#!/bin/bash
# 门禁 C,dev03:分支集群(stage/$BRANCH_STAGE)上跑全部 test_spark_* 目录(conf.sh 的 C_SPARK_COUNT 个)与 C_EXTRA 的 4 个目录，要求全部 OK。
# 每个目录一个 run.py 进程,-c 1(与 cycle.sh sql 相同的跑法与 tester 配置),日志与结果在 $GS/c。可以中断后重跑:dirs.tsv 里已有的目录跳过;
# 要整轮重来，把 $GS/c 移走。不改 default_replication_num(这些目录的用例自己建单副本表，批次里一直这样跑)。
# 不能和 s3-base.sh、门禁 D 同时跑(它们会切集群);每个目录开跑前都核对一次集群制品。
. "$(dirname "$0")/lib-dev.sh"
D=$GS/c; mkdir -p "$D"; touch "$D/dirs.tsv"
[ -f "$CONF" ] || stop "先跑 s1-check.sh(它准备 tester 配置)"
mapfile -t dirs < <(cd "$REPO/test/sql" && ls -d test_spark_*/ | tr -d /; printf '%s\n' "${C_EXTRA[@]}")
[ "$(ls -d "$REPO"/test/sql/test_spark_*/ | wc -l)" = "$C_SPARK_COUNT" ] || stop "test_spark_* 目录数不是 $C_SPARK_COUNT(conf.sh)"
echo "gate C: ${#dirs[@]} directories, cluster stage/$BRANCH_STAGE"
for d in "${dirs[@]}"; do
    grep -q "^$d	" "$D/dirs.tsv" && continue
    [ -z "$(tpcds_busy)" ] || stop "TPC-DS 在跑"
    cluster_is "$BRANCH_STAGE" || stop "集群不是 stage/$BRANCH_STAGE(有人切了集群?)"
    has_seq "sql/$d" && stop "sql/$d 有 @sequential 用例，本脚本没有串行轮;报给需求负责人"
    log=$D/$d.log; t0=$(date +%s)
    sqlrun "sql/$d" 1 "$log"; rc=$?
    printf '%s\t%s\t%s\t%s\t%s\n' "$d" "$rc" "$(sqlsum "$log")" "$(( $(date +%s) - t0 ))" "$(sqlfails "$log" | tr '\n' ' ')" >> "$D/dirs.tsv"
    echo "$(tail -1 "$D/dirs.tsv")"
done
n=$(wc -l < "$D/dirs.tsv"); okn=$(awk -F'\t' '$4 == "OK" && $3 > 0' "$D/dirs.tsv" | wc -l)
awk -F'\t' '!($4 == "OK" && $3 > 0)' "$D/dirs.tsv" | sed 's/^/NOT OK: /'
echo "gate C: $okn/$n OK ($(awk -F'\t' '{s+=$3} END{print s}' "$D/dirs.tsv") cases)"
[ "$okn" = "${#dirs[@]}" ] && [ "$n" = "${#dirs[@]}" ] && echo "GATE C PASS" || echo "GATE C FAIL"
