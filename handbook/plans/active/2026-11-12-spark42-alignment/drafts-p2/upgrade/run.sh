#!/bin/bash
# 升级兼容验证的固定入口(需求负责人 2026-11-19)。在 hpdev 上执行:$W/upgrade/bin/run.sh <步骤>
# 用 tpcds 套件的 02-swap.sh 换版本(只 docker restart,不删不建容器);FE 元数据保留在 output/fe/meta,所以换版本就是一次真实的升级或回退。
# 只新建 upg_n、upg_s、upg_o 三个库，不碰 tpcds_sf100。每一步的输出在 $U/out/<步骤>/,对比结果打印 PASS / DIFF。
#   backup     用一次性 root 容器把当前 FE 元数据复制到 $U/meta-backup-<时间>(只复制，不删)
#   u1         切到 v0(上游 19dcb0cfb24),建原生对象，记下期望值 expect/native.tsv
#   u2         切到 g1fix(升级),原生对象逐值比对;物化视图改写仍命中;写入与刷新;建 Spark 方言对象，记下 expect/spark.tsv
#   u3         原地重启 g1fix(FE 回放 g1fix 写的元数据日志),原生与 Spark 对象逐值比对
#   u4         回退到 v0:FE/BE 能起来，原生对象逐值比对;Spark 对象的表现如实记录(预期报未知函数，不判)
#   u5         再升级到 g1fix:原生与 Spark 对象逐值比对，Spark 物化视图能刷新
#   u6         切到 f1fix(第 7 批)建旧版 Spark 视图并记录，再升级到 g1fix,记录旧视图的表现，重建后应与 expect/spark.tsv 的视图部分一致
#   all        依次 backup u1 u2 u3 u4 u5 u6,任一步出 STOP 就停下(集群留在当时的版本，不自动恢复)
set -uo pipefail
B=/usr/local/devstack/tpcds-ab/bin; . "$B/lib.sh"
U=$W/upgrade; SQLD=$U/sql; mkdir -p "$U/out" "$U/expect"
q()  { "${M[@]}" < "$1" 2>&1; }                     # 执行一个 sql 文件，输出 tsv(含错误)
alive() { "${M[@]}" -e 'select 1' >/dev/null 2>&1 && [ "$("${M[@]}" -e 'show backends' | awk -F'\t' '{print $9}')" = true ]; }
swap() { "$B/02-swap.sh" "$1" || stop "swap to $1 failed"; alive || stop "cluster not alive after swap to $1"; }
same() {  # same <名字> <期望文件> <实际文件>
    if diff -u "$2" "$3" > "$3.diff"; then echo "PASS $1"; else echo "DIFF $1 (见 $3.diff)"; head -20 "$3.diff"; FAILED=1; fi; }
FAILED=0
step() {
    local s=$1 o=$U/out/$1; mkdir -p "$o"; echo "===== $s $(date '+%F %T')"
    case $s in
      backup)
        local t; t=$(date +%Y%m%d-%H%M%S)
        docker run --rm -v "$SRC/fe:/o:ro" -v "$U:/u" "$IMG" bash -c "cp -a /o/meta /u/meta-backup-$t" || stop "backup failed"
        du -sh "$U/meta-backup-$t" ;;
      u1)
        swap v0
        q "$SQLD/native-create.sql" > "$o/create.out"; grep -i error "$o/create.out" && stop "native create failed on v0"
        q "$SQLD/native-verify.sql" > "$U/expect/native.tsv"; cat "$U/expect/native.tsv"
        q "$SQLD/sanity.sql" > "$U/expect/sanity.tsv"
        "${M[@]}" -e "show create view upg_n.vn2; show create materialized view upg_n.mvn1" > "$o/show-create.v0" 2>&1 ;;
      u2)
        swap g1fix
        q "$SQLD/native-verify.sql" > "$o/native.tsv"; same "u2 原生对象" "$U/expect/native.tsv" "$o/native.tsv"
        q "$SQLD/sanity.sql" > "$o/sanity.tsv"; same "u2 tpcds 与库数" "$U/expect/sanity.tsv" "$o/sanity.tsv"
        "${M[@]}" -e "show create view upg_n.vn2; show create materialized view upg_n.mvn1" > "$o/show-create.g1" 2>&1
        diff "$U/out/u1/show-create.v0" "$o/show-create.g1" > "$o/show-create.diff" && echo "PASS u2 SHOW CREATE 不变" || { echo "NOTE u2 SHOW CREATE 有差异(不判，见 $o/show-create.diff)"; head -10 "$o/show-create.diff"; }
        q "$SQLD/native-rewrite.sql" > "$o/rewrite.out"; grep -q mvn1 "$o/rewrite.out" && echo "PASS u2 物化视图改写命中 mvn1" || { echo "DIFF u2 改写没有命中 mvn1"; FAILED=1; }
        q "$SQLD/native-write.sql" > "$o/write.out"; grep -i error "$o/write.out" && FAILED=1; cat "$o/write.out"
        q "$SQLD/native-verify.sql" > "$o/native-after-write.tsv"; same "u2 写入并删除后原生对象复原" "$U/expect/native.tsv" "$o/native-after-write.tsv"
        q "$SQLD/spark-create.sql" > "$o/spark-create.out"; grep -i error "$o/spark-create.out" && stop "spark create failed on g1fix"
        q "$SQLD/spark-verify.sql" > "$U/expect/spark.tsv"; cat "$U/expect/spark.tsv" ;;
      u3|u5)
        swap g1fix
        q "$SQLD/native-verify.sql" > "$o/native.tsv"; same "$s 原生对象" "$U/expect/native.tsv" "$o/native.tsv"
        q "$SQLD/spark-verify.sql" > "$o/spark.tsv"; same "$s Spark 对象" "$U/expect/spark.tsv" "$o/spark.tsv"
        q "$SQLD/sanity.sql" > "$o/sanity.tsv"; same "$s tpcds 与库数" "$U/expect/sanity.tsv" "$o/sanity.tsv"
        if [ "$s" = u5 ]; then
            "${M[@]}" -e "refresh materialized view upg_s.mvs1 with sync mode" > "$o/refresh.out" 2>&1 && echo "PASS u5 Spark 物化视图能刷新" || { echo "DIFF u5 刷新失败"; cat "$o/refresh.out"; FAILED=1; }
            q "$SQLD/spark-verify.sql" > "$o/spark-after-refresh.tsv"; same "u5 刷新后 Spark 对象" "$U/expect/spark.tsv" "$o/spark-after-refresh.tsv"
        fi ;;
      u4)
        swap v0
        q "$SQLD/native-verify.sql" > "$o/native.tsv"; same "u4 回退后原生对象" "$U/expect/native.tsv" "$o/native.tsv"
        q "$SQLD/sanity.sql" > "$o/sanity.tsv"; same "u4 tpcds 与库数" "$U/expect/sanity.tsv" "$o/sanity.tsv"
        { "${M[@]}" -e "select k, q, r from upg_s.vs1 order by k" 2>&1
          "${M[@]}" -e "select k, a, s from upg_s.mvs1 order by k" 2>&1
          "${M[@]}" -e "select table_name, is_active, inactive_reason from information_schema.materialized_views where table_schema = 'upg_s'" 2>&1; } > "$o/spark-on-v0.out"
        echo "NOTE u4 Spark 对象在 v0 上的表现(不判):"; cat "$o/spark-on-v0.out" ;;
      u6)
        swap f1fix
        q "$SQLD/old-create.sql" > "$o/old-create.out"; grep -i error "$o/old-create.out" && stop "old create failed on f1fix"
        q "$SQLD/old-verify.sql" > "$o/old-on-f1fix.tsv"; echo "NOTE f1fix 上的旧视图:"; cat "$o/old-on-f1fix.tsv"
        swap g1fix
        q "$SQLD/old-verify.sql" > "$o/old-on-g1fix.tsv"; echo "NOTE 升级到 g1fix 后，未重建的旧视图:"; cat "$o/old-on-g1fix.tsv"
        q "$SQLD/old-recreate.sql" > "$o/recreate.out"; grep -i error "$o/recreate.out" && FAILED=1
        q "$SQLD/old-verify.sql" | sed 's/^vo1/vs1/' > "$o/old-recreated.tsv"
        grep -E '^vs1(-type)?	' "$U/expect/spark.tsv" > "$o/expect-views.tsv"
        same "u6 重建后的旧视图与新建视图一致" "$o/expect-views.tsv" "$o/old-recreated.tsv"
        q "$SQLD/native-verify.sql" > "$o/native.tsv"; same "u6 原生对象" "$U/expect/native.tsv" "$o/native.tsv" ;;
      *) stop "unknown step $s" ;;
    esac
}
if [ "${1:-}" = all ]; then for s in backup u1 u2 u3 u4 u5 u6; do step $s; done; else step "${1:?步骤}"; fi
echo "===== end $(date '+%F %T') $([ $FAILED = 0 ] && echo 'RESULT: PASS' || echo 'RESULT: DIFF')"
