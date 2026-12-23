#!/bin/bash
# test/sql 并行跑:按文件拆开,多个客户端(本机 venv)同时连同一个 hpdev 集群。由 cycle.sh sql-par 调用。
# 用法: sql-par.sh <tag> [-j 4] [--compat] [--seq] <sql/目录或通配> ...
#   第 1 段 并行:普通文件,按上次耗时(没有就按文件大小)从长到短;--compat 时 harness 四组与 replay-check-all 同时跑
#   第 2 段 独占:会改全局变量或 FE/BE 配置的文件,一次一个;--seq 时再跑 @sequential 用例(cycle.sh sql 一直跳过它们)
#   第 3 段 第 1 段失败的文件单独重跑一次:单跑通过 = 并行干扰(FLAKY),仍失败 = FAILED
#   --seq-only:只跑 @sequential 用例,并跳过会 admin set frontend config 的文件(改共享集群配置要先问人),跳过的列在 seq-skipped.txt
# 每个用例仍按框架默认连跑 3 遍。结果 $SQ/par-<tag>/result.tsv: 文件 段 用例数 结论 秒 失败用例。中断后同 tag 重跑会跳过已有行。
. "$(dirname "$0")/../wp7-fe/lib-sql.sh"
CYC=$(cd "$(dirname "$0")" && pwd)/cycle.sh
stop() { echo "STOP: $*"; exit 4; }
tag=${1:-}; shift; [[ $tag =~ ^[a-z0-9_-]+$ ]] || stop "tag 只能是小写字母、数字、_ 与 -"
J=4; compat=0; seq=0; seqonly=0; dirs=()
while [ $# -gt 0 ]; do case "$1" in
    -j) J=$2; [[ $J =~ ^[1-8]$ ]] || stop "-j 只能是 1-8"; shift ;;
    --compat) compat=1 ;; --seq) seq=1 ;; --seq-only) seq=1; seqonly=1 ;;
    sql/*) dirs+=("$1") ;; *) stop "不认识的参数 $1" ;;
esac; shift; done
[ ${#dirs[@]} -gt 0 ] || stop "没给目录"
OUT=$SQ/par-$tag; mkdir -p "$OUT"; R=$OUT/result.tsv; touch "$R"; TIMES=$SQ/par-times.tsv; touch "$TIMES"
exec 9> "$SQ/par.lock"; flock -n 9 || stop "已有 sql-par 在跑"
cd "$REPO/test" || exit 4
for d in "${dirs[@]}"; do for x in $d; do [ -d "$x/T" ] || stop "没有目录 $x/T"; ls -d "$x"/T/*; done; done | sort -u > "$OUT/files.txt" || exit 4
# T 与 R 的文件名可以不同(框架按目录跑时以 R 为准、按用例名对应):R 不同名时找含同名用例的 R 文件
rfile() { local r=${1/\/T\//\/R\/} c; [ -f "$r" ] && { echo "$r"; return; }
          c=$(grep -m1 -oE '^-- name: *[^ ]+' "$1" | sed 's/.*: *//'); [ -n "$c" ] && grep -lE "^-- name: *$c( |\$)" "$(dirname "$r")"/* 2>/dev/null | head -1; }
while read -r f; do [ -n "$(rfile "$f")" ] || echo "没有对应的 R(跑不了,不计入):$f"; done < "$OUT/files.txt"
grep -q . "$OUT/files.txt" || stop "清单为空"
GLOBAL_RE='admin +set +frontend +config|set +global |update_config|admin +execute|failpoint'
xargs -a "$OUT/files.txt" grep -liE "$GLOBAL_RE" > "$OUT/excl.txt"
grep -vxFf "$OUT/excl.txt" "$OUT/files.txt" > "$OUT/par.txt"
: > "$OUT/seq.txt"; [ $seq = 0 ] || xargs -a "$OUT/files.txt" grep -lE '^-- name:.*@sequential' > "$OUT/seq.txt"
if [ $seqonly = 1 ]; then : > "$OUT/par.txt"; : > "$OUT/excl.txt"
    xargs -a "$OUT/seq.txt" grep -liE 'admin +set +frontend +config' > "$OUT/seq-skipped.txt"
    grep -vxFf "$OUT/seq-skipped.txt" "$OUT/seq.txt" > "$OUT/seq.new" && mv "$OUT/seq.new" "$OUT/seq.txt"
    echo "跳过(会改 FE 配置):$(xargs < "$OUT/seq-skipped.txt")"; fi
while read -r f; do t=$(awk -F'\t' -v f="$f" '$1==f{t=$2} END{print t}' "$TIMES")
    printf '%s\t%s\n' "${t:-$(( $(stat -c %s "$f") / 400 ))}" "$f"; done < "$OUT/par.txt" | sort -rn | cut -f2 > "$OUT/order.txt"
# 集群身份:FE 与 BE 的启动时间。中途变了说明被重启或重新部署,之后的结果不能用
ident() { local h; for h in frontends backends; do mysql -h "$SRH" -P "$SRP" -uroot -E -e "show $h" 2>/dev/null; done \
          | awk '$1=="StartTime:"||$1=="LastStartTime:"{print $1,$2,$3}'; }
same() { [ -e "$OUT/RESTARTED" ] && return 1; local n; n=$(ident)
         [ "$(wc -l <<< "$n")" -ge 2 ] && [ "$n" = "$ID0" ] && return 0; [ -n "$1" ] || { sleep 5; same retry; return; }; echo "$n" > "$OUT/RESTARTED"; return 1; }
one() {  # one <T 文件> <段> [attr]
    local f=$1 ph=$2 log t0 r n st s fails; grep -qF "$f	$ph	" "$R" && return 0
    same "" || return 255   # xargs 收到 255 不再派新文件
    log=$OUT/$ph-$(echo "${f#sql/}" | tr / _).log; r=$(rfile "$f"); t0=$(date +%s)
    timeout -k 30 3600 "$PY" run.py -d "$r" --config "$CONF" -c 1 ${3:+-a "$3"} > "$log" 2>&1 < /dev/null
    same "" || return 255   # 跑的过程中集群重启过:这条不记结果
    n=$(sqlsum "$log" | cut -f1); st=$(sqlsum "$log" | cut -f2); s=$(( $(date +%s) - t0 ))
    fails=$(sqlfails "$log" | sed 's/.*://' | xargs)
    # 全部用例都被过滤(只有 @sequential 等)时框架报 0 个用例
    [ "$n" = 0 ] && [ -z "$fails" ] && st="SKIP(0 用例,看日志)"
    printf '%s\t%s\t%s\t%s\t%s\t%s\n' "$f" "$ph" "$n" "$st" "$s" "$fails" >> "$R"
    [ "$ph" = par ] && [[ $st = OK* ]] && printf '%s\t%s\n' "$f" "$s" >> "$TIMES"
    case "$st" in OK*|SKIP*) ;; *) echo "$ph $st ${s}s $f $fails" ;; esac
}
SRH=${MY[2]}; SRP=${MY[4]}; ID0=$(ident); [ "$(grep -c . <<< "$ID0")" -ge 2 ] || stop "读不到 FE/BE 启动时间"; rm -f "$OUT/RESTARTED"
export -f rfile one sqlsum sqlfails ident same; export OUT R TIMES PY CONF SRH SRP ID0
alive() { [ ! -e "$OUT/RESTARTED" ] || stop "跑到一半集群被重启或连不上(启动时间 ${ID0//$'\n'/ } -> $(xargs < "$OUT/RESTARTED"));已有结果只到重启前,同 tag 重跑可续"; }
T0=$(date +%s); el() { echo "$(( ($(date +%s) - T0) / 60 ))m$(( ($(date +%s) - T0) % 60 ))s"; }
echo "并行 $(wc -l < "$OUT/par.txt") 个文件(-j $J),独占 $(wc -l < "$OUT/excl.txt"),@sequential $(wc -l < "$OUT/seq.txt")"
if [ $compat = 1 ]; then
    ( rc=0
      for a in false true; do
        "$CYC" harness 3.5 $a --tag "$tag" > "$OUT/harness-3.5-$a.log" 2>&1 & p=$!
        "$CYC" harness 4.2 $a --tag "$tag" > "$OUT/harness-4.2-$a.log" 2>&1 || rc=1
        wait $p || rc=1
      done
      "$CYC" replay-check-all > "$OUT/replay.log" 2>&1 || rc=1
      echo $rc > "$OUT/compat.rc" ) 9>&- & cp=$!
fi
xargs -a "$OUT/order.txt" -P "$J" -I{} bash -c 'one "$1" par' _ {} 9>&-
[ $compat = 0 ] || [ ! -e "$OUT/RESTARTED" ] || wait $cp
alive
echo "== 并行段结束 $(el)"
if [ $compat = 1 ]; then wait $cp; echo "== harness/回放结束 $(el) rc=$(cat "$OUT/compat.rc")"
    grep -HE '^RESULT|^STOP|^REPLAY-CHECK' "$OUT"/harness-*.log "$OUT/replay.log" | sed "s#$OUT/##"; fi
while read -r f; do one "$f" excl; done < "$OUT/excl.txt"; alive
while read -r f; do one "$f" seq sequential; done < "$OUT/seq.txt"; alive
echo "== 独占段结束 $(el)"
awk -F'\t' '$2=="par" && $4 !~ /^(OK|SKIP)/ {print $1}' "$R" > "$OUT/retry.txt"
while read -r f; do one "$f" alone; done < "$OUT/retry.txt"; alive
echo "== 失败单跑结束 $(el)"
awk -F'\t' '{k=$1; n[$2]++; c[$2]+=$3} $4 !~ /^(OK|SKIP)/ {b[$2]++} $4 ~ /^SKIP/ {sk++} $2=="alone" && $4 ~ /^OK/ {fl++; print "FLAKY(单跑通过) " k}
     END {printf "并行 %d 文件/%d 用例,首轮失败文件 %d;单跑后仍失败 %d,FLAKY %d;独占失败 %d;@sequential 失败 %d;0 用例 %d\n", n["par"],c["par"],b["par"],b["alone"],fl,b["excl"],b["seq"],sk}' "$R"
echo "总耗时 $(el),结果 $R"
[ -z "$(awk -F'\t' '($2=="alone"||$2=="excl"||$2=="seq") && $4 !~ /^(OK|SKIP)/' "$R")" ] && { [ $compat = 0 ] || [ "$(cat "$OUT/compat.rc")" = 0 ]; }
