#!/bin/bash
# Step 4: build the UT binaries of one side, once, with the project's own runner; then freeze their sha.
# usage: 02-build.sh <branch|base>     (build the two sides one after the other, not at the same time)
. "$(dirname "$0")/lib.sh"
side_conf "$1"
assert_idle
log=$OUT/build.log
echo "build $SIDE -> $log"
# 2026-11-19:java-extensions 的 maven 用和 FE 相同的 settings(nexus 镜像)。不指定时会回落到 central,而容器连不上外网;
# 本地仓库里的插件记录的是从 nexus 取的，换了仓库 id 会被重新解析。
docker exec "${AS_APP[@]}" -e STARROCKS_HOME=/workspace -e MAVEN_OPTS=-Dmaven.repo.local=/m2/repository -e LDFLAGS=-Wl,--strip-debug -e CUSTOM_MVN="mvn -B -s /m2/repository/.r5b-settings.xml" "$CONTAINER" bash -c "cd $TREE && BUILD_TYPE=Release ./run-be-ut.sh -j 48 --without-debug-symbol-split --gtest_filter=NoSuchTest.NoSuchCase" > "$log" 2>&1
rc=$?
echo "rc=$rc"
grep -E "Built target starrocks_test|Built target starrocks_dw_test|error:|Error " "$log" | tail -5
[ $rc = 0 ] || { echo "STOP: build failed, see $log"; exit 1; }
bin_sha > "$OUT/bin.sha"
echo "== frozen binaries ($OUT/bin.sha)"; cat "$OUT/bin.sha"
