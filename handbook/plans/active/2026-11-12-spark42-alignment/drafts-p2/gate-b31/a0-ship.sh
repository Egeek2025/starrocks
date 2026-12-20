#!/bin/bash
# 门禁 A 第 1 步,dev03:生成三份 git blob 清单，把 hpdev 上要用的脚本和清单送到 hpdev:$GATE。可以重跑(只覆盖 bin/ 与清单)。
#   branch.manifest   = 本机工作树(跟踪的 + 未跟踪不忽略的)在 TOPS 下的全部文件 -> 用来核对 hpdev 分支树逐文件相同、没有多余源文件
#   base.manifest     = BASE_COMMIT(b30rc1=2e1405) 在 TOPS 下的全部文件     -> a1-base-sync.sh 建基线树、a4-check.sh 核对
#   upstream.manifest = UPSTREAM_COMMIT(19dcb) 在 TOPS 下的全部文件         -> a4-check.sh 只读核对 b30-upstream 树未变
# 超过 50MB 的文件不传(STOP)。
set -euo pipefail
. "$(dirname "$0")/conf.sh"
mkdir -p "$GS"
python3 "$GB/tree-manifest.py" worktree "$REPO" "$GS/branch.manifest"
python3 "$GB/tree-manifest.py" commit "$REPO" "$BASE_COMMIT" "$GS/base.manifest"
python3 "$GB/tree-manifest.py" commit "$REPO" "$UPSTREAM_COMMIT" "$GS/upstream.manifest"
cut -f2- "$GS/base.manifest" > "$GS/base.paths"
files=("$GB"/conf.sh "$GB"/lib-hp.sh "$GB"/b31conf.py "$GB"/tree-manifest.py "$GB"/a3-prep.sh "$GB"/a4-check.sh "$GB"/be-*.sh "$GB"/be-*.py "$GB"/fe-*.sh "$GB"/fe-*.py)
big=$(find "${files[@]}" "$GS"/branch.manifest "$GS"/base.manifest "$GS"/upstream.manifest "$GS"/base.paths -size +50M)
[ -z "$big" ] || { echo "$big"; echo "STOP: 超过 50MB,不传"; exit 4; }
ssh "$HPDEV" "mkdir -p $GATE/bin" 2>&1 | grep -v '^UOS Server' || true
scp -q "${files[@]}" "$HPDEV:$GATE/bin/"
scp -q "$GS"/branch.manifest "$GS"/base.manifest "$GS"/upstream.manifest "$GS"/base.paths "$HPDEV:$GATE/"
ssh "$HPDEV" "chmod +x $GATE/bin/*.sh $GATE/bin/*.py; cd $GATE && sha256sum branch.manifest base.manifest upstream.manifest" 2>&1 | grep -v '^UOS Server'
(cd "$GS" && sha256sum branch.manifest base.manifest upstream.manifest)
echo "shipped $(printf '%s\n' "${files[@]}" | wc -l) scripts and 2 manifests to $HPDEV:$GATE"
