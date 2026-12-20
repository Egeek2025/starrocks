#!/bin/bash
# hpdev 上门禁 A 各脚本共用的函数(由 $GATE/bin/ 下的脚本 source)。来源:wp7/lib.sh(BE)与 wp7-fe/lib.sh(FE),
# 只把写死的路径、容器名换成 conf.sh 里的参数;判定逻辑不变。
_b31=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
. "$_b31/conf.sh"
BIN=$_b31
AS_APP=(-u 1026:1026 -e HOME=/tmp)           # 容器里一律以 app(1026)执行,不留 root 属主的文件
stop() { echo "STOP: $*"; exit "${STOP_RC:-4}"; }

side_conf() {   # side_conf <branch|base>: SIDE C TREE HTREE OUT BINDIR
    case "${1:-}" in
        branch) C=$BR_C;   TREE=$BR_TREE;   HTREE=$BR_HTREE ;;
        base)   C=$BASE_C; TREE=$BASE_TREE; HTREE=$BASE_HTREE ;;
        *) echo "side must be branch or base" >&2; exit 2 ;;
    esac
    SIDE=$1
    OUT=$GATE/$SIDE; mkdir -p "$OUT/log" "$OUT/fe"
    BINDIR=$TREE/be/ut_build_Release/test
}

# ---- BE(wp7):在 run-be-ut.sh 的环境块(b3-env.sh 写的 .b31-env.sh)里执行;超时在容器里,挂住的测试进程真的会被杀
in_env() {
    local secs=$1; shift
    docker exec "${AS_APP[@]}" "$C" timeout -k 30 "$secs" bash -c \
        "cd $TREE && export STARROCKS_HOME=$TREE && { . ./env.sh >/dev/null 2>&1 && . ./.b31-env.sh >/dev/null 2>&1 || { echo B31_ENV_FAILED; exit 97; }; } && $*" < /dev/null
}
bin_sha() {
    docker exec "${AS_APP[@]}" "$C" bash -c "cd $BINDIR && for f in \$(find . -maxdepth 1 -type f -perm -111 -name '*test' | sort); do echo \"\$(sha256sum \$f | cut -c1-16) \$(stat -c %Y \$f) \$f\"; done"
}
be_busy() { docker top "$C" -eo pid,args 2>/dev/null | awk 'NR>1' | grep -E '_test|run-be-ut|cmake|ninja|make ' | grep -v grep; }

# ---- FE(wp7-fe):项目自带的 run-fe-ut.sh,mvn 命令经 env.sh 本来就有的 CUSTOM_MVN 传进去
in_fe() {
    local secs=$1 mvn=$2; shift 2
    docker exec "${AS_APP[@]}" -e CUSTOM_MVN="$mvn" "$C" timeout -k 60 "$secs" \
        bash -c "cd $TREE && ./run-fe-ut.sh $*" < /dev/null
}
fe_busy() { docker top "$C" -eo pid,args 2>/dev/null | grep -E 'surefire|plexus-classworlds|classworlds.launcher|run-fe-ut' | grep -v grep; }

# 每棵树同一时刻只允许一路(BE 或 FE)
assert_idle() {
    local b; b=$( { be_busy; fe_busy; } | sort -u)
    [ -z "$b" ] || { echo "$b"; stop "$C 里已有构建或测试在跑(上面);每棵树同一时刻只跑一路"; }
}
# 门禁 D(TPC-DS 计时)在跑时不准开始任何单测
assert_no_tpcds() {
    ps -eo pid,args | grep -E 'tpcds-ab/bin/(06-ab|05-run|10-variants|08-spark-ref|run-all)' | grep -v grep \
        && stop "TPC-DS 计时在跑(上面),单测要等它结束" || true
}
