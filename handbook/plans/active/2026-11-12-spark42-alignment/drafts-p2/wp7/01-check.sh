#!/bin/bash
# Step 1-3 of wp7-be-runbook.md: read-only checks. Paste the whole output into progress.
# usage: 01-check.sh            (both sides)
. "$(dirname "$0")/lib.sh"
rc=0
fail() { echo "  FAIL: $*"; rc=1; }

echo "== containers"; docker ps -a --format '{{.Names}}|{{.Status}}|{{.Networks}}'
echo "== stray test processes on the host"
ps -eo pid,etime,args | grep -E 'starrocks_test|starrocks_dw_test|r5b-' | grep -v -E 'grep|01-check' || echo "  none"

for s in branch base; do
    side_conf $s
    echo "== $s: $CONTAINER $TREE ($HOST_TREE)"
    docker top "$CONTAINER" -eo pid,etime,args
    [ "$(docker top "$CONTAINER" -eo pid,args | awk 'NR>1 && $0 !~ /sleep infinity$/' | wc -l)" = "0" ] || fail "$CONTAINER runs more than sleep infinity"
    net=$(docker inspect "$CONTAINER" --format '{{.HostConfig.NetworkMode}}')
    img=$(docker inspect "$CONTAINER" --format '{{.Config.Image}}')
    mounts=$(docker inspect "$CONTAINER" --format '{{range .Mounts}}{{.Source}}:{{.Destination}} {{end}}')
    jh=$(docker exec "$CONTAINER" bash -c 'echo $JAVA_HOME')
    nroot=$(find "$HOST_TREE" -path "$HOST_TREE/output" -prune -o -user root -print 2>/dev/null | wc -l)
    [ "$nroot" = 0 ] && echo "  root-owned files in the tree (output/ excluded): 0" || fail "$nroot root-owned files in $HOST_TREE (run 00b-chown.sh)"
    [ "$(docker exec "${AS_APP[@]}" "$CONTAINER" id -u)" = 1026 ] && echo "  docker exec as app: ok" || fail "cannot exec as 1026"
    echo "  network=$net image=$img JAVA_HOME=$jh"
    echo "  mounts: $mounts"
    [ "$net" = bridge ] || fail "network is $net, not bridge"
    [ "$img" = starrocks/dev-env-ubuntu:4.1.7 ] || fail "image is $img"
    [ "$jh" = /lib/jvm/java-17-openjdk ] || fail "JAVA_HOME is $jh"
    echo "$mounts" | grep -q "/usr/java" && fail "a host JDK is mounted"
    [ "$(echo $mounts | wc -w)" = 3 ] || fail "expected 3 mounts (tree, m2, settings.xml)"
    echo "$mounts" | grep -q "$HOST_TREE:$TREE" || fail "tree $HOST_TREE is not mounted at $TREE"
    grep -q '^CMAKE_EXE_LINKER_FLAGS:STRING=-Wl,--strip-debug' "$HOST_TREE/be/ut_build_Release/CMakeCache.txt" \
        && echo "  CMakeCache strip-debug: ok" || fail "CMakeCache has no -Wl,--strip-debug"
    [ -d "$HOST_TREE/java-extensions/hadoop-lib/target/hadoop-lib" ] && echo "  hadoop-lib: present" || fail "no hadoop-lib"
done

echo "== be/test non-code files: branch vs base"
list_data() { (cd "$1/be/test" && find . -type f ! -name '*.cpp' ! -name '*.h' ! -name 'CMakeLists.txt' | sort); }
d=$(diff <(list_data /usr/local/devstack/workspaces/starrocks/port41) <(list_data /tmp/r5b-upstream-hp))
[ -z "$d" ] && echo "  identical ($(list_data /tmp/r5b-upstream-hp | wc -l) files)" || { echo "$d" | head -20; fail "test data differs"; }

echo "== run-be-ut.sh / bin/common.sh: branch vs base"
for f in run-be-ut.sh bin/common.sh env.sh; do
    cmp -s "/usr/local/devstack/workspaces/starrocks/port41/$f" "/tmp/r5b-upstream-hp/$f" && echo "  $f identical" || echo "  $f DIFFERS (03-env.sh extracts each side from its own copy)"
done

echo "== branch tree vs the local worktree"
if [ -f "$WP7_ROOT/local-sha.txt" ]; then
    (cd /usr/local/devstack/workspaces/starrocks/port41 && sha256sum -c --quiet "$WP7_ROOT/local-sha.txt") \
        && echo "  all $(wc -l < "$WP7_ROOT/local-sha.txt") files match" || fail "branch tree differs from the local worktree"
else
    fail "$WP7_ROOT/local-sha.txt missing (make it on dev03 with 00-local-sha.sh and copy it here)"
fi

echo "== result: $([ $rc = 0 ] && echo PASS || echo FAIL)"
exit $rc
