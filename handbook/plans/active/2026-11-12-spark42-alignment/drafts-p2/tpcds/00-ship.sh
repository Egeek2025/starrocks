#!/bin/bash
# Stage ship, on dev03: send what hpdev does not have (everything small; nothing above SHIP_LIMIT_MB is ever sent).
#  - native queries (query*.sql, 103 statements) and create.sql at the commit of QUERY_COMMIT_FROM; the script checks they are
#    identical at the commits of all other versions;
#  - for every version built from source (ART build|...): the git diff between the base commit and the version's commit
#    (TREE_PATHS only) and the git blob manifests of both trees, to verify hpdev's source tree and the patched result;
#  - these scripts, config.sh, expected-rows-sf*.tsv.
# Idempotent and cheap: it simply sends again.
set -euo pipefail
BIN=$(cd "$(dirname "$0")" && pwd)
. "$BIN/config.sh"
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
mkdir -p "$T/queries"
cd "$REPO"
for v in "${VERSIONS[@]}"; do git rev-parse --verify -q "${COMMIT[$v]}^{commit}" >/dev/null || { echo "STOP: commit ${COMMIT[$v]} ($v) is not in $REPO"; exit 4; }; done
qc=${COMMIT[$QUERY_COMMIT_FROM]}
for n in $(seq -w 1 99); do
    case $n in 14|23|24|39) list="query$n-1.sql query$n-2.sql" ;; *) list="query$n.sql" ;; esac
    for f in $list; do
        git show "$qc:$NATIVE_QUERY_DIR/$f" > "$T/queries/$f"
        for v in "${VERSIONS[@]}"; do
            git diff --quiet "$qc" "${COMMIT[$v]}" -- "$NATIVE_QUERY_DIR/$f" || { echo "STOP: $f differs between $qc and ${COMMIT[$v]} ($v)"; exit 4; }
        done
    done
done
echo "queries: $(ls "$T/queries" | wc -l) statements (expected 103)"
[ "$(ls "$T/queries" | wc -l)" = 103 ] || { echo "STOP: not 103 native statements"; exit 4; }
git show "$qc:$CREATE_SQL" > "$T/create.sql"
for v in "${VERSIONS[@]}"; do git diff --quiet "$qc" "${COMMIT[$v]}" -- "$CREATE_SQL" || { echo "STOP: create.sql differs at $v"; exit 4; }; done
for v in "${VERSIONS[@]}"; do
    IFS='|' read -r kind a b <<< "${ART[$v]}"
    [ "$kind" = build ] || continue
    git diff --quiet "${COMMIT[$b]}" "${COMMIT[$v]}" -- be gensrc || { echo "STOP: be/ or gensrc/ differ between ${COMMIT[$b]} ($b) and ${COMMIT[$v]} ($v): $v needs its own BE build (not automated)"; exit 4; }
    echo "$v: be/ gensrc/ identical to $b: it runs the BE of $b"
    git diff --binary "${COMMIT[$a]}" "${COMMIT[$v]}" -- $TREE_PATHS > "$T/patch-$v.diff"
    ! grep -q '^GIT binary patch' "$T/patch-$v.diff" || { echo "STOP: binary hunks in the patch of $v"; exit 4; }
    for x in $v:${COMMIT[$v]} $a:${COMMIT[$a]}; do
        git ls-tree -r "${x#*:}" -- $TREE_PATHS | sed -E 's/^([0-9]+) [a-z]+ ([0-9a-f]+)\t/\1 \2\t/' > "$T/tree-${x%%:*}.manifest"   # "mode blobsha<TAB>path"
    done
done
cp "$BIN"/*.sh "$BIN"/*.py "$BIN"/*.scala "$BIN"/expected-rows-sf*.tsv "$T/"; [ ! -f "$BIN/report-notes.md" ] || cp "$BIN/report-notes.md" "$T/"
# size guard: nothing above the limit is sent by a script
big=$(find "$T" -type f -size +${SHIP_LIMIT_MB}M -printf '%s %P\n')
if [ -n "$big" ]; then
    echo "STOP: these files are larger than ${SHIP_LIMIT_MB}MB; the script does not send them (bandwidth). Please copy them by hand to $HPDEV_SSH:$W/bin/ :"
    echo "$big"; exit 6
fi
du -sh "$T"
ssh "$HPDEV_SSH" "mkdir -p $W/bin"
scp -q -r "$T"/* "$HPDEV_SSH:$W/bin/"
ssh "$HPDEV_SSH" "chmod +x $W/bin/*.sh $W/bin/*.py"
echo "shipped to $HPDEV_SSH:$W/bin"
