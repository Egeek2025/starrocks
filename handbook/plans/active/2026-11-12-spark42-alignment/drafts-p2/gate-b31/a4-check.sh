#!/bin/bash
# 门禁 A 第 5 步,hpdev:只读检查(合并 wp7/01-check.sh 与 wp7-fe/12-check.sh)。预期最后一行 "result: PASS"。
# 两棵树逐文件核对 a0-ship.sh 送来的清单(git blob 哈希、可执行位、没有多余源文件)。
. "$(dirname "$0")/lib-hp.sh"
bad=0; ok() { echo "ok   $*"; }; no() { echo "FAIL $*"; bad=1; }
echo "== host"
assert_no_tpcds
ps -eo pid,etime,args | grep -E 'starrocks_test|starrocks_dw_test|surefire|run-be-ut|run-fe-ut' | grep -v grep && no "测试进程在宿主机上跑(上面)" || ok "no stray test process on the host"
for s in branch base; do
    side_conf $s; echo "== $s: $C $TREE ($HTREE)"
    docker inspect "$C" >/dev/null 2>&1 || { no "no container $C"; continue; }
    [ "$(docker inspect -f '{{.State.Running}}' "$C")" = true ] && ok "$C running" || no "$C not running (docker start $C 先问需求负责人)"
    b=$( { be_busy; fe_busy; } | sort -u); [ -z "$b" ] && ok "$C idle" || { no "$C busy:"; echo "$b"; }
    net=$(docker inspect "$C" --format '{{.HostConfig.NetworkMode}}'); img=$(docker inspect "$C" --format '{{.Config.Image}}')
    [ "$net" = bridge ] && [ "$img" = "$IMG" ] && ok "bridge, $img" || no "network $net image $img"
    docker inspect "$C" --format '{{join .HostConfig.Binds " "}}' | grep -q "$HTREE:$TREE" && ok "$HTREE mounted at $TREE" || no "$HTREE is not mounted at $TREE"
    m=$GATE/$s.manifest
    python3 "$BIN/tree-manifest.py" verify "$HTREE" "$m" > "$OUT/tree-verify.txt" 2>&1 \
        && ok "tree = $s.manifest: $(tail -1 "$OUT/tree-verify.txt")" || { no "tree differs from $s.manifest:"; head -25 "$OUT/tree-verify.txt"; }
    r=$(find "$HTREE" -path "$HTREE/output*" -prune -o -user root -print 2>/dev/null | wc -l)
    [ "$r" = 0 ] && ok "no root-owned file (output*/ excluded)" || no "$r root-owned files (a3-prep.sh)"
    out=$(docker exec "${AS_APP[@]}" "$C" bash -c "whoami; echo JAVA_HOME=\$JAVA_HOME; java -version 2>&1 | head -1; mvn -s $SETTINGS -v 2>&1 | grep 'Java version'; test -r $SETTINGS && echo settings-readable; \$STARROCKS_THIRDPARTY/installed/bin/thrift -version" 2>&1)
    echo "$out" | sed 's/^/     /'
    echo "$out" | grep -qx r5bapp && ok "1026 has a user entry" || no "1026 has no user entry (a3-prep.sh)"
    echo "$out" | grep -q 'version "17\.' && echo "$out" | grep -q 'Java version: 17\.' && ok "java and maven on 17" || no "not java 17"
    echo "$out" | grep -q settings-readable && ok "settings readable" || no "settings not readable"
    echo "$out" | grep -q 'Thrift version' && ok "thrift" || no "no thrift"
    grep -q '^CMAKE_EXE_LINKER_FLAGS:STRING=-Wl,--strip-debug' "$HTREE/be/ut_build_Release/CMakeCache.txt" 2>/dev/null \
        && ok "CMakeCache strip-debug" || no "CMakeCache has no -Wl,--strip-debug"
done
if [ -f "$GATE/upstream.manifest" ] && [ -d "$UPSTREAM_HTREE" ]; then
    echo "== upstream reference tree ($UPSTREAM_HTREE)"
    python3 "$BIN/tree-manifest.py" verify "$UPSTREAM_HTREE" "$GATE/upstream.manifest" --no-extras > "$OUT/tree-verify-upstream.txt" 2>&1 \
        && ok "upstream tree = $UPSTREAM_COMMIT: $(tail -1 "$OUT/tree-verify-upstream.txt")" || { no "upstream tree no longer matches $UPSTREAM_COMMIT:"; tail -25 "$OUT/tree-verify-upstream.txt"; }
else
    echo "     upstream.manifest or $UPSTREAM_HTREE absent; upstream reference not checked"
fi
echo "== runners: branch vs base (第 31 批不改 runner,两棵树必须相同)"
for f in run-be-ut.sh run-fe-ut.sh env.sh bin/common.sh; do
    cmp -s "$BR_HTREE/$f" "$BASE_HTREE/$f" && ok "$f identical" || no "$f differs"
done
avail=$(free -g | awk '/^Mem:/{print $7}')
[ "$avail" -ge 150 ] && ok "memory available ${avail}G" || no "memory available ${avail}G < 150G"
for d in "$BR_HTREE" "$BASE_HTREE" "$GATE"; do
    a=$(df -BG --output=avail "$d" | tail -1 | tr -dc 0-9); [ "$a" -ge 30 ] && ok "$d: ${a}G free" || no "$d: only ${a}G free"
done
echo "load: $(uptime | sed 's/.*load average/load average/')"
[ $bad = 0 ] && echo "result: PASS" || echo "result: FAIL"
