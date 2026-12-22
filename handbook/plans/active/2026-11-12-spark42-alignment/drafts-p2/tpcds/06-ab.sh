#!/bin/bash
# Stages native-ab and spark-ab, on hpdev: the timing blocks. usage: 06-ab.sh native|spark
# Blocks follow ORDER (config.sh), e.g. v0 v1 v2 v2 v1 v0 v0 v1 v2 v2 v1 v0: each version gets 4 measured blocks and every
# neighbouring pair is measured in both orders.
#   native : every block runs the native pass; with COMBINE_AB=1 the blocks of versions that have the Spark dialect also run the
#            Spark-dialect passes (one pass per mode, after the native pass) - their blocks are the requested v1 v2 v2 v1 v1 v2 v2 v1
#            schedule, so all modes share the swaps (a swap = docker restart of FE and BE, 1-2 minutes);
#   spark  : the Spark-dialect passes of the blocks not yet done (all of them when COMBINE_AB=0, none left when COMBINE_AB=1).
# When a block needs a version other than the one on the cluster, the cluster is swapped (02-swap.sh) and the same set of passes
# runs once as warm-up (recorded as warmN, not used for timing). assert_quiet (CPU idle >= IDLE_MIN, no tests/builds/Spark) runs
# before every measured pass. Restartable: a pass with $OUT/done/<mode>.<v>.<pass> is skipped. Takes many hours: nohup it.
. "$(dirname "$0")/lib.sh"
set -uo pipefail
which=${1:-native}
ORDER=(${ORDER_OVERRIDE:-${ORDER[@]}})
mkdir -p "$OUT/done"
cur=""; [ -f "$OUT/.on" ] && cur=$(cat "$OUT/.on")
want_modes() {   # modes of version $1 that this stage runs
    local v=$1 m
    if [ "$which" = native ]; then echo -n native; [ "$COMBINE_AB" = 1 ] && for m in $(modes_of $v | cut -s -d' ' -f2-); do echo -n " $m"; done
    else for m in $(modes_of $v | cut -s -d' ' -f2-); do echo -n "$m "; done; fi
}
run_pass() {  # mode v pass
    [ -f "$OUT/done/$1.$2.$3" ] && return 0
    case $3 in pass*) assert_quiet || exit 3 ;; esac
    if [ -n "${DRY:-}" ]; then echo "DRY: $1 $2 $3"; return 0; fi
    python3 "$B/05-run.py" "$2" "$3" "$1" || exit 5
    touch "$OUT/done/$1.$2.$3"
}
pending() { local m; for m in $(want_modes $1); do [ -f "$OUT/done/$m.$1.pass$2" ] || return 0; done; return 1; }
for i in "${!ORDER[@]}"; do
    v=${ORDER[$i]}; n=$((i+1))
    pending $v $n || continue
    if [ "$v" != "$cur" ]; then
        if [ -n "${DRY:-}" ]; then echo "DRY: swap to $v"; else
            "$B/02-swap.sh" "$v" || stop "swap to $v failed"; fi
        echo "$v" > "$OUT/.on"; cur=$v
        # 换版本会重启集群、缓存变冷,预热必须重做:续跑时上次留下的 warm 标记不算数(run12 第 11 遍因此冷跑,89.8 s 对 72 s)
        [ -n "${DRY:-}" ] || for m in $(want_modes $v); do rm -f "$OUT/done/$m.$v.warm$n"; done
        for m in $(want_modes $v); do run_pass $m $v warm$n; done
    fi
    for m in $(want_modes $v); do run_pass $m $v pass$n; done
    echo "block $n/${#ORDER[@]} ($v, $(want_modes $v)) done $(date '+%F %T')"
done
echo "$which: all blocks done"
