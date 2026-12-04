#!/bin/bash
# Clean-up before the run (人 2026-11-17: "先用docker清场,再默认使用app用户实施操作"):
# hand the files that earlier root containers left behind back to app (1026:1026). It runs as root in a
# throw-away container of the same image (docker run --rm), so no sudo is needed; it only changes owners,
# it deletes nothing. port41/output is skipped: the running hpdev-be/hpdev-fe cluster (root) owns it.
# Also removes the two stale root-owned .r5b-env.sh files of 22:30 (03-env.sh writes them again).
# usage: 00b-chown.sh            (the UT containers must be idle)
. "$(dirname "$0")/lib.sh"
for s in branch base; do side_conf $s; assert_idle; done
IMG=starrocks/dev-env-ubuntu:4.1.7
fix() {  # <host dir> [prune subdir]
    local d=$1 prune=${2:-}
    local expr="-user root -print0"
    [ -n "$prune" ] && expr="-path /t/$prune -prune -o $expr"
    before=$(find "$d" ${prune:+-path "$d/$prune" -prune -o} -user root -print 2>/dev/null | wc -l)
    docker run --rm -v "$d":/t "$IMG" bash -c "find /t $expr | xargs -0 -r chown -h 1026:1026"
    after=$(find "$d" ${prune:+-path "$d/$prune" -prune -o} -user root -print 2>/dev/null | wc -l)
    echo "$d: root-owned $before -> $after${prune:+ (skipped $prune/)}"
}
rm -f /usr/local/devstack/workspaces/starrocks/port41/.r5b-env.sh /tmp/r5b-upstream-hp/.r5b-env.sh 2>/dev/null || \
docker run --rm -v /usr/local/devstack/workspaces/starrocks/port41:/a -v /tmp/r5b-upstream-hp:/b "$IMG" rm -f /a/.r5b-env.sh /b/.r5b-env.sh
fix /usr/local/devstack/workspaces/starrocks/port41 output
fix /tmp/r5b-upstream-hp
fix /usr/local/devstack/maven/repository
fix /usr/local/devstack/ccache
fix /tmp/r5b-final
