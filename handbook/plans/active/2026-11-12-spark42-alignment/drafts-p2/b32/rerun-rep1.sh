#!/bin/bash
# 第 32 批:复跑因单 BE 建不了 3 副本而失败的原生 test/sql 文件。人 2026-12-22 同意临时把共享 FE 的
# default_replication_num 改为 1;退出时(含中断)改回原值并核对。只跑用例，不改代码、不重录 R。
# 用法: rerun-rep1.sh list | run
. "$(dirname "$0")/../wp7-fe/lib-sql.sh"
OUT=$SQ/b32-rep1; mkdir -p "$OUT"
cur() { "${MY[@]}" -e "admin show frontend config like 'default_replication_num'" | awk -F'\t' '{print $3}'; }
list() { python3 - "$SQ" <<'PY'
import re, sys
out = set()
for t in "agg_function function json window_function join materialized_view".split():
    s = open(f"{sys.argv[1]}/cycle-test_{t}.log", errors="replace").read()
    for b in re.split(r"(?m)^={60,}\n", s)[1:]:
        m = re.match(r"(?:FAIL|ERROR): \d+ *: (sql/\S+?):(\S+)", b)
        if m and re.search(r"replication num should be less than", b): out.add(m.group(1))
print("\n".join(sorted(out)))
PY
}
one() { local n; n=$(echo "$1" | tr / _); sqlrun "$1" 1 "$OUT/$n$2.log"; printf '%s\t%s\t%s\n' "$1" "$(sqlsum "$OUT/$n$2.log")" "$(sqlfails "$OUT/$n$2.log" | sed 's/.*://' | xargs)"; }
export -f one sqlrun sqlsum sqlfails; export REPO PY CONF OUT
case "$1" in
  list) list ;;
  run)
    list > "$OUT/files.txt"; [ -s "$OUT/files.txt" ] || { echo "STOP: 清单为空"; exit 1; }
    orig=$(cur); [ "$orig" = 3 ] || { echo "STOP: 当前值是 '$orig',不是 3"; exit 1; }
    restore() { "${MY[@]}" -e "ADMIN SET FRONTEND CONFIG ('default_replication_num' = '$orig')"; echo "default_replication_num 还原后: $(cur)"; }
    trap restore EXIT; trap 'exit 130' INT TERM HUP
    "${MY[@]}" -e "ADMIN SET FRONTEND CONFIG ('default_replication_num' = '1')"; echo "运行期间: $(cur)"
    xargs -a "$OUT/files.txt" -P 3 -I{} bash -c 'one "$1" ""' _ {} | tee "$OUT/round1.tsv"
    echo "== 失败的文件单独重跑"
    awk -F'\t' '$3 != "OK" {print $1}' "$OUT/round1.tsv" | while read -r f; do one "$f" .alone < /dev/null; done | tee "$OUT/alone.tsv"
    echo "round1 $(wc -l < "$OUT/round1.tsv") 个文件,单独重跑后仍失败 $(awk -F'\t' '$3 != "OK"' "$OUT/alone.tsv" | wc -l)" ;;
  *) echo "list|run"; exit 2 ;;
esac
