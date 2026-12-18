#!/bin/bash
# 门禁 A 第 2 步,dev03:在 hpdev 上建基线源码树 $BASE_HTREE = BASE_COMMIT(TOPS 下逐文件 git blob 一致，没有多余源文件)。
# hpdev 上没有 git,5b 的 /tmp/r5b-upstream-hp 已被 tmpfs 清理清空，整个 git archive 约 70MB(超过 50MB 的不传),所以:
#   1. hpdev 本机:按 base.paths 从分支树 rsync 出同名文件(分支没有的文件 rsync 报 23,正常);
#   2. hpdev:逐文件核对 base.manifest,不同和缺的写进 base.need;
#   3. dev03:git archive BASE_COMMIT 只打包 base.need 里的文件(超过 50MB STOP),传过去解开;
#   4. hpdev:再完整核对一次(含多余源文件),通过才写 .b30-verified。
# 已有 .b30-verified 且清单没变就直接通过。先跑 a0-ship.sh。不碰分支树(只读),不碰 /tmp。
set -uo pipefail
. "$(dirname "$0")/conf.sh"
hp() { ssh "$HPDEV" "$@" 2>&1 | grep -v '^UOS Server'; return "${PIPESTATUS[0]}"; }
stop() { echo "STOP: $*"; exit 4; }
[ -f "$GS/base.manifest" ] || stop "先跑 a0-ship.sh"
msha=$(sha256sum "$GS/base.manifest" | cut -c1-64)
hp "cmp -s $GATE/base.manifest - " < "$GS/base.manifest" || stop "hpdev 上的 base.manifest 与本机不同，先跑 a0-ship.sh"
if hp "[ \"\$(cat $BASE_HTREE/.b30-verified 2>/dev/null)\" = $msha ]"; then echo "base tree already verified ($BASE_HTREE, manifest $msha)"; exit 0; fi
hp "[ ! -e $BASE_HTREE ] || [ -f $BASE_HTREE/.b30-base ]" || stop "$BASE_HTREE 已存在且不是本脚本建的，不覆盖(报给需求负责人)"
hp "[ \$(df -BG --output=avail $(dirname "$BASE_HTREE") | tail -1 | tr -dc 0-9) -ge 100 ]" || stop "$(dirname "$BASE_HTREE") 可用空间不足 100G(基线 BE 单测构建约 35G)"
echo "== 1. copy same-named files from the branch tree ($BR_HTREE -> $BASE_HTREE)"
hp "mkdir -p $BASE_HTREE && touch $BASE_HTREE/.b30-base && rsync -a --files-from=$GATE/base.paths $BR_HTREE/ $BASE_HTREE/ > $GATE/base-rsync.log 2>&1; rc=\$?; echo rsync rc=\$rc; [ \$rc = 0 ] || [ \$rc = 23 ]" \
    || stop "rsync 失败(见 hpdev:$GATE/base-rsync.log)"
echo "== 2. compare with $BASE_COMMIT"
hp "cd $GATE && python3 bin/tree-manifest.py verify $BASE_HTREE base.manifest --need base.need --no-extras | tail -3"
scp -q "$HPDEV:$GATE/base.need" "$GS/base.need" || stop "取不回 base.need"
n=$(wc -l < "$GS/base.need"); echo "files to take from git: $n"
if [ "$n" -gt 0 ]; then
    bad=$(comm -23 <(sort "$GS/base.need") <(sort "$GS/base.paths"))
    [ -z "$bad" ] || { echo "$bad" | head; stop "base.need 里有清单以外的路径"; }
    echo "== 3. git archive $BASE_COMMIT ($n files)"
    mapfile -t need < "$GS/base.need"
    [ "$(wc -c < "$GS/base.need")" -lt 1000000 ] || stop "base.need 太长(超过 1MB 的路径),一条命令放不下;报给需求负责人"
    (cd "$REPO" && GIT_LITERAL_PATHSPECS=1 git archive --format=tar "$BASE_COMMIT" -- "${need[@]}" | gzip -6) > "$GS/base-need.tgz" \
        || stop "git archive 失败"
    [ "$(tar -tzf "$GS/base-need.tgz" | grep -vc '/$')" = "$n" ] || stop "打包的文件数与 base.need 不符"
    mb=$(( $(stat -c %s "$GS/base-need.tgz") / 1048576 )); echo "archive ${mb}MB"
    [ "$mb" -lt 50 ] || stop "补丁包 ${mb}MB 超过 50MB,不传;打包交人(文件 $GS/base-need.tgz,解到 hpdev:$BASE_HTREE)"
    scp -q "$GS/base-need.tgz" "$HPDEV:$GATE/base-need.tgz" || stop "传不过去"
    # GNU tar 默认先删同名文件再解(软链接换成文件、可执行位都按 git);不加 --unlink-first(它会去删已有目录而报错)
    hp "tar -xzf $GATE/base-need.tgz -C $BASE_HTREE" || stop "解包失败"
fi
echo "== 4. full check (incl. extra source files)"
hp "set -o pipefail; cd $GATE && python3 bin/tree-manifest.py verify $BASE_HTREE base.manifest | tail -25" || stop "基线树仍与 $BASE_COMMIT 不一致(上面)"
hp "echo $msha > $BASE_HTREE/.b30-verified"
echo "BASE TREE OK: $BASE_HTREE = $BASE_COMMIT ($(wc -l < "$GS/base.manifest") files)"
