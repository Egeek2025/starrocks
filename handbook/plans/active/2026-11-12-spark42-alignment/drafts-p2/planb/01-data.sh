#!/bin/bash
# 步骤 1:生成 SF1 数据并导入 tpcds_sf1。dsdgen 和转换规则与 tpcds 套件 03-data.sh 相同
# (latin1 转 utf-8,空字段写成 \N)。导入后逐表核对:StarRocks 行数 = 生成文件行数 = TPC 规范的 SF1 行数(expected-rows-sf1.tsv)。
# 可重跑：库里 24 张表行数都对就直接结束。
. "$(dirname "$0")/lib.sh"; set -uo pipefail
EXP=$P/bin/expected-rows-sf1.tsv
check() { local bad=0 t e n; while IFS=$'\t' read -r t e; do n=$("${M[@]}" -e "select count(*) from $DB.$t" 2>/dev/null); [ "$n" = "$e" ] || { echo "  $t: starrocks ${n:-none}, expected $e"; bad=1; }; done < "$EXP"; return $bad; }
if check > /dev/null 2>&1; then echo "tpcds_sf1 already complete"; exit 0; fi
mkdir -p "$P/raw"; rm -f "$P/raw"/*.dat
(cd "$DSDGEN_DIR" && ./dsdgen -SCALE 1 -DIR "$P/raw" -TERMINATE N -FORCE Y -QUIET Y) || stop "dsdgen"
ls "$P/raw"/*.dat | xargs -P 24 -I{} bash -c 'f={}; iconv -f latin1 -t utf-8 "$f" | sed -e "s/^|/\\\\N|/" -e "s/|\$/|\\\\N/" -e "s/||/|\\\\N|/g" -e "s/||/|\\\\N|/g" > "$f.x" && mv "$f.x" "$f"' || stop "transform"
while IFS=$'\t' read -r t e; do n=$(wc -l < "$P/raw/$t.dat"); [ "$n" = "$e" ] || stop "generated $t has $n lines, the TPC SF1 count is $e"; done < "$EXP"
echo "generated: $(ls $P/raw/*.dat | wc -l) files, line counts equal the TPC SF1 counts"
n=$("${M[@]}" -e "select count(*) from information_schema.tables where table_schema='$DB'")
if [ "$n" != 24 ]; then
    [ "$n" = 0 ] || stop "$DB has $n tables (neither 0 nor 24)"
    "${M[@]}" -e "create database if not exists $DB" && "${M[@]}" -D $DB < "$TB/create.sql" || stop "create tables"
fi
while IFS=$'\t' read -r t e; do
    n=$("${M[@]}" -e "select count(*) from $DB.$t"); [ "$n" = "$e" ] && continue
    [ "$n" = 0 ] || "${M[@]}" -e "truncate table $DB.$t"
    cols=$(python3 "$TB/cols.py" "$DSDGEN_DIR/tpcds.sql" cols $t)
    r=$(curl -s --location-trusted -u root: -H "label:planb_sf1_${t}_$(date +%s)" -H "column_separator:|" -H "columns:$cols" -H "timeout:3600" -H "Expect:100-continue" -T "$P/raw/$t.dat" http://$HP:8030/api/$DB/$t/_stream_load)
    echo "$r" | grep -q '"Status": "Success"' || stop "load $t: $r"
    echo "loaded $t"
done < "$EXP"
check || stop "row counts differ (above)"
while IFS=$'\t' read -r t e; do "${M[@]}" -e "analyze full table $DB.$t" > /dev/null || stop "analyze $t"; done < "$EXP"
echo "tpcds_sf1: 24 tables, every count equals the TPC SF1 count, analyzed"
