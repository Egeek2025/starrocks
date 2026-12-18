#!/bin/bash
# 门禁 A 第 4 步,hpdev:跑单测前的准备(来源 wp7/00b-chown.sh 与 wp7-fe/11-prep.sh)。两个 UT 容器都必须空闲。可以重跑。
#  1. root 属主的文件改回 app(1026):一次性 root 容器(docker run --rm,同一镜像)只改属主，不删文件。
#     分支树跳过 output/(集群在用)与 output-*/(cycle.sh build 的产物);cycle.sh be-ut 以 root 跑，会在
#     be/ut_build_Release、java-extensions/*/target 留下 root 文件(2026-12-18 查到 2587 个)。
#  2. 两个容器里给 1026 补用户条目(Hadoop UGI 要);只往容器自己的 /etc/passwd、/etc/group 加一行。
#  3. 基线树:be/ut_build_Release/CMakeCache.txt 预置 -Wl,--strip-debug(与 5b 两侧相同),gensrc 生成代码
#     (cd gensrc && make,单线程，以 app 身份;build.sh 的做法,run-be-ut.sh 不做这一步)。
#  4. maven settings 副本 $SETTINGS 可读。
. "$(dirname "$0")/lib-hp.sh"
for s in branch base; do side_conf $s; docker inspect "$C" >/dev/null 2>&1 || stop "没有容器 $C"; assert_idle; done
[ "$(id -u)" = 1026 ] || stop "以 app(uid 1026)执行"
fix() {  # <host dir> [prune glob]
    local d=$1 prune=${2:-} before after
    [ -d "$d" ] || { echo "$d: absent"; return; }
    before=$(find "$d" ${prune:+-path "$d/$prune" -prune -o} -user root -print 2>/dev/null | wc -l)
    if [ "$before" != 0 ]; then
        docker run --rm -v "$d":/t "$IMG" bash -c "find /t ${prune:+-path '/t/$prune' -prune -o} -user root -print0 | xargs -0 -r chown -h 1026:1026"
    fi
    after=$(find "$d" ${prune:+-path "$d/$prune" -prune -o} -user root -print 2>/dev/null | wc -l)
    echo "$d: root-owned $before -> $after${prune:+ (skipped $prune)}"
    [ "$after" = 0 ] || stop "$d 还有 root 属主的文件"
}
echo "== 1. root-owned files -> app"
fix "$BR_HTREE" 'output*'
fix "$BASE_HTREE"
fix "$M2_HOST"
fix "$GATE"
echo "== 2. user entry for 1026"
for s in branch base; do
    side_conf $s
    docker exec -u 0 "$C" bash -c 'getent group 1026 >/dev/null || echo "r5bapp:x:1026:" >> /etc/group
        getent passwd 1026 >/dev/null || echo "r5bapp:x:1026:1026:r5b app:/tmp:/bin/bash" >> /etc/passwd
        echo "'"$C"': $(getent passwd 1026)"'
done
echo "== 3. base tree: CMakeCache preset, gensrc"
side_conf base
cc=$HTREE/be/ut_build_Release/CMakeCache.txt
if [ ! -f "$cc" ]; then
    mkdir -p "$(dirname "$cc")" && echo 'CMAKE_EXE_LINKER_FLAGS:STRING=-Wl,--strip-debug' > "$cc" && echo "wrote $cc (strip-debug preset)"
fi
grep -q '^CMAKE_EXE_LINKER_FLAGS:STRING=-Wl,--strip-debug' "$cc" || stop "$cc 没有 strip-debug 预置(已经配置过的目录不改，报给需求负责人)"
if [ ! -f "$HTREE/gensrc/build/.b30-done" ]; then
    docker exec "${AS_APP[@]}" "$C" bash -c "cd $TREE && export STARROCKS_HOME=$TREE && . ./env.sh && cd gensrc && make" > "$GATE/base-gensrc.log" 2>&1 \
        || stop "gensrc make 失败,见 $GATE/base-gensrc.log"
    touch "$HTREE/gensrc/build/.b30-done"; echo "gensrc built (log $GATE/base-gensrc.log)"
else echo "gensrc already built"; fi
echo "== 4. maven settings"
ls -l "$M2_HOST/.r5b-settings.xml" && [ -r "$M2_HOST/.r5b-settings.xml" ] || stop "没有可读的 $M2_HOST/.r5b-settings.xml"
echo "prep done"
