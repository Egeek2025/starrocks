#!/bin/bash
# 门禁 A 第 3 步,dev03:在 hpdev 上新建基线 UT 容器 $BASE_C,只有 notes-b31.md 里出现"同意建容器 r31-ut-base"之后才建。
# 与 5b 的 r5b-ut-base 同一个镜像、bridge 网络、同样三个挂载和 MAVEN_OPTS,只是树换成 $BASE_HTREE(5b 的 /tmp/r5b-upstream-hp
# 已被清空，且 /tmp 只剩 20G)。不删、不改、不停任何已有容器(r5b-ut-base 保持原样)。已存在时只核对配置。
set -uo pipefail
. "$(dirname "$0")/conf.sh"
hp() { ssh "$HPDEV" "$@" 2>&1 | grep -v '^UOS Server'; return "${PIPESTATUS[0]}"; }
stop() { echo "STOP: $*"; exit 4; }
want="bridge $IMG $BASE_HTREE:$BASE_TREE $M2_HOST:/m2/repository $MVN_SETTINGS_HOST:/root/.m2/settings.xml:ro"
fmt='{{.HostConfig.NetworkMode}} {{.Config.Image}} {{join .HostConfig.Binds " "}}'
if hp "docker inspect $BASE_C >/dev/null 2>&1"; then
    got=$(hp "docker inspect $BASE_C --format '$fmt'")
    [ "$got" = "$want" ] && echo "$BASE_C exists: $got" || stop "$BASE_C 已存在但配置不同: $got(期望 $want)"
else
    grep -q "同意建容器 $BASE_C" "$NOTES" 2>/dev/null || stop "notes-b31.md 里还没有\"同意建容器 $BASE_C\",不建"
    hp "[ -f $BASE_HTREE/.b31-verified ]" || stop "先跑 a1-base-sync.sh(基线树还没核对通过)"
    hp "docker run -d --name $BASE_C --network bridge -e MAVEN_OPTS=-Dmaven.repo.local=/m2/repository \
        -v $BASE_HTREE:$BASE_TREE -v $M2_HOST:/m2/repository -v $MVN_SETTINGS_HOST:/root/.m2/settings.xml:ro $IMG sleep infinity" \
        || stop "docker run 失败"
    got=$(hp "docker inspect $BASE_C --format '$fmt'")
    [ "$got" = "$want" ] || stop "新建的 $BASE_C 配置不对: $got"
    echo "created $BASE_C: $got"
fi
hp "docker top $BASE_C -eo pid,etime,args"
