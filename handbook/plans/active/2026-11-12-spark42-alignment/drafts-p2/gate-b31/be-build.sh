#!/bin/bash
# 门禁 A,BE 第 1 步,hpdev(来源 wp7/02-build.sh,只换参数):用项目自带的 run-be-ut.sh 构建一侧的 UT 二进制(只构建，过滤串匹配不到用例),
# 再冻结二进制的 sha。两侧串行，不能同时构建。分支是增量构建;基线是全新构建(约 2–3 小时)。
# usage: be-build.sh <branch|base>
. "$(dirname "$0")/lib-hp.sh"
side_conf "$1"
assert_idle; assert_no_tpcds
log=$OUT/build.log
echo "build $SIDE -> $log ($(date '+%F %T'))"
# 2026-11-19:java-extensions 的 maven 用和 FE 相同的 settings(nexus 镜像)。不指定时会回落到 central,而容器连不上外网;
# 本地仓库里的插件记录的是从 nexus 取的，换了仓库 id 会被重新解析。
docker exec "${AS_APP[@]}" -e CUSTOM_MVN="mvn -B -s $SETTINGS" "$C" bash -c "cd $TREE && BUILD_TYPE=Release ./run-be-ut.sh -j $BE_BUILD_J --without-debug-symbol-split --gtest_filter=NoSuchTest.NoSuchCase" > "$log" 2>&1
rc=$?
echo "rc=$rc ($(date '+%F %T'))"
grep -E "Built target starrocks_test|Built target starrocks_dw_test|error:|Error " "$log" | tail -5
[ $rc = 0 ] || stop "build failed, see $log"
[ -x "$HTREE/be/ut_build_Release/test/starrocks_test" ] || stop "no starrocks_test after the build"
[ -d "$HTREE/java-extensions/hadoop-lib/target/hadoop-lib" ] || stop "no java-extensions/hadoop-lib after the build"
bin_sha > "$OUT/bin.sha"
echo "== frozen binaries ($OUT/bin.sha)"; cat "$OUT/bin.sha"
