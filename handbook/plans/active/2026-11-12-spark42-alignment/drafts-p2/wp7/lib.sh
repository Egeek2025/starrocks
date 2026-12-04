#!/bin/bash
# WP7 BE regression: shared settings (sourced by every step script). Runs on the hpdev host.
# Two sides, each a persistent container that mounts one source tree:
#   branch: r5b-ut-branch, port41 (5b working tree) at /workspace
#   base:   r5b-ut-base,   19dcb0cfb24 tree        at /up
WP7_ROOT=${WP7_ROOT:-/tmp/r5b-final}
# Every command in the test containers runs as app (1026:1026), so nothing it writes is root-owned
# (00b-chown.sh hands the leftovers of earlier root runs back to app first).
AS_APP=(-u 1026:1026 -e HOME=/tmp)

side_conf() {
    case "$1" in
        branch) CONTAINER=r5b-ut-branch; TREE=/workspace; HOST_TREE=/usr/local/devstack/workspaces/starrocks/port41 ;;
        base)   CONTAINER=r5b-ut-base;   TREE=/up;        HOST_TREE=/tmp/r5b-upstream-hp ;;
        *) echo "usage: <branch|base>" >&2; exit 2 ;;
    esac
    SIDE=$1
    OUT=$WP7_ROOT/$SIDE
    BINDIR=$TREE/be/ut_build_Release/test
    mkdir -p "$OUT/log"
}

# Run a command inside the side's container with the run-be-ut.sh environment (03-env.sh output).
# The timeout runs inside the container, so a hung test process is really killed.
in_env() {
    local secs=$1; shift
    docker exec "${AS_APP[@]}" "$CONTAINER" timeout -k 30 "$secs" bash -c \
        "cd $TREE && export STARROCKS_HOME=$TREE && { . ./env.sh >/dev/null 2>&1 && . ./.r5b-env.sh >/dev/null 2>&1 || { echo R5B_ENV_FAILED; exit 97; }; } && $*" < /dev/null
}

bin_sha() {
    docker exec "${AS_APP[@]}" "$CONTAINER" bash -c "cd $BINDIR && for f in \$(find . -maxdepth 1 -type f -perm -111 -name '*test' | sort); do echo \"\$(sha256sum \$f | cut -c1-16) \$(stat -c %Y \$f) \$f\"; done"
}

# Exactly one test process per tree at a time.
assert_idle() {
    local n
    n=$(docker top "$CONTAINER" -eo pid,args | grep -c '_test' || true)
    if [ "$n" != "0" ]; then
        echo "STOP: $CONTAINER already has $n test process(es):" >&2
        docker top "$CONTAINER" -eo pid,etime,args >&2
        exit 3
    fi
}
