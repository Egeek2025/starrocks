#!/bin/bash
# Step 1, on dev03: make the FE inputs of both hpdev trees exactly what we test, and ship the manifests.
#   branch = this working tree (tracked + untracked, not ignored: the 5b changes are not committed yet)
#   base   = git archive 19dcb0cfb24
# Only the paths the FE build reads: fe gensrc java-extensions build-support env.sh run-fe-ut.sh.
# rsync --checksum --files-from only adds or replaces the listed files; it deletes nothing and leaves
# mtimes alone (-rlp, no -t), so the BE build of the same trees is not touched. 12-check.sh then proves
# both trees equal their manifest and have no extra source file.
set -euo pipefail
REPO=/home/app/workspaces/starrocks/sr-worktrees/port41
BIN=$(cd "$(dirname "$0")" && pwd)
BASE=19dcb0cfb24
PATHS=(fe gensrc java-extensions build-support env.sh run-fe-ut.sh)
W=/tmp/r5b-fe-sync
rm -rf "$W"; mkdir -p "$W/base-src"
cd "$REPO"
git ls-files -co --exclude-standard -z -- "${PATHS[@]}" | while IFS= read -r -d '' f; do
    { [ -e "$f" ] || [ -L "$f" ]; } && printf '%s\n' "$f"; done | sort -u > "$W/branch.list"
git archive --format=tar "$BASE" -- "${PATHS[@]}" | tar -x -C "$W/base-src"
(cd "$W/base-src" && find . \( -type f -o -type l \) | sed 's#^\./##' | sort) > "$W/base.list"
python3 "$BIN/manifest.py" "$REPO" "$W/branch.list" > "$W/branch.manifest"
python3 "$BIN/manifest.py" "$W/base-src" "$W/base.list" > "$W/base.manifest"
grep -c '^MISSING' "$W/branch.manifest" "$W/base.manifest" || true
echo "branch: $(wc -l < "$W/branch.list") paths; base: $(wc -l < "$W/base.list") paths"
ssh hpdev 'mkdir -p /tmp/r5b-final/fe'
rsync -rlp --checksum --itemize-changes --files-from="$W/branch.list" "$REPO/" \
    hpdev:/usr/local/devstack/workspaces/starrocks/port41/ | tee "$W/rsync-branch.txt" | tail -3
rsync -rlp --checksum --itemize-changes --files-from="$W/base.list" "$W/base-src/" \
    hpdev:/tmp/r5b-upstream-hp/ | tee "$W/rsync-base.txt" | tail -3
echo "changed: branch $(grep -c '^<' "$W/rsync-branch.txt" || true), base $(grep -c '^<' "$W/rsync-base.txt" || true) files"
scp -q "$W"/{branch,base}.{list,manifest} hpdev:/tmp/r5b-final/fe/
echo "sync done"
