#!/bin/bash
# usage: 12-switch-all.sh <version> [--apply]
# Switch the hpdev cluster to stage/<version> as a whole: BE Java jars here, then FE lib and BE binary by 02-swap.sh.
# Without --apply it only checks the stage and prints what differs from the cluster; nothing is stopped or written.
# Rehearsal: JAVA_DEST=<dir> --apply copies the jars into that directory only (no stop, no 02-swap.sh).
# Sources are checked before anything stops, and every new directory is copied completely before an old one is removed.
. "$(dirname "$0")/lib.sh"
set -uo pipefail
J="common-runtime-lib hadoop hive-reader-lib hudi-reader-lib iceberg-reader-lib jni-packages kudu-reader-lib odps-reader-lib paimon-reader-lib"
v=${1:-}; mode=${2:-}; [ -n "$v" ] || stop "usage: $0 <version> [--apply]"
[ -z "$mode" ] || [ "$mode" = --apply ] || stop "unknown argument $mode"
S=$STAGE/$v; D=${JAVA_DEST:-$SRC/be/lib}
[ -f "$S/MANIFEST" ] && [ -f "$S/starrocks_be" ] && [ -d "$S/fe-lib" ] || stop "$S is not a complete stage"
for d in $J; do [ -n "$(ls -A "$S/be-java-lib/$d" 2>/dev/null)" ] || stop "$S/be-java-lib/$d missing or empty"; done
extra=$(comm -23 <(ls "$S/be-java-lib" | sort) <(tr ' ' '\n' <<<"$J" | sort)); [ -z "$extra" ] || stop "unlisted directories in the stage: $extra"
[ -d "$D" ] || stop "no $D"
for d in $J; do if diff -rq "$S/be-java-lib/$d" "$D/$d" >/dev/null 2>&1; then echo "java same    $d"; else echo "java differs $d"; fi; done
n=$(diff <(cluster_manifest) "$S/MANIFEST" | grep -c '^[<>]')
echo "FE lib + starrocks_be: $n differing manifest lines"
[ "$mode" = --apply ] || { echo "check only; add --apply to switch"; exit 0; }
[ -n "${JAVA_DEST:-}" ] || docker stop -t 60 $CLUSTER_CONTAINERS >/dev/null || stop "docker stop failed"
docker run --rm -e J="$J" -v "$D:/o" -v "$S/be-java-lib:/s:ro" "$IMG" bash -c '
    set -e; cd /o
    for d in $J; do rm -rf $d.new; cp -a /s/$d $d.new; diff -rq /s/$d $d.new; done
    for d in $J; do rm -rf $d; mv $d.new $d; done' || stop "java copy failed; cluster containers are stopped, rerun after fixing"
for d in $J; do diff -rq "$S/be-java-lib/$d" "$D/$d" >/dev/null || stop "$d differs after copy"; done
echo "java jars = $v"
[ -n "${JAVA_DEST:-}" ] && exit 0
exec "$B/02-swap.sh" "$v"
