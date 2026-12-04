#!/bin/bash
# On hpdev (22-sql-base.sh calls it over ssh): switch the hpdev cluster between the branch and the
# baseline 19dcb0cfb24, FE and BE together, the whole FE lib directory (fe-parser, fe-grammar, fe-type ...
# differ too, not only fe-core).
#   base:   output/fe/lib -> output/fe/lib.r5b-branch, then a copy of /tmp/r5b-upstream-hp/output/fe/lib;
#           output/be/lib/starrocks_be -> starrocks_be.r5b-branch, then /tmp/r5b-upstream-be
#   branch: the copies are removed and the two .r5b-branch originals are moved back; the shas must
#           equal the ones saved before the switch.
# The containers are only restarted (docker restart): no container is removed or created. The output
# files are root-owned, so the file moves run in a throw-away root container, as in r5b-swap.sh.
# This is a deployment: run it only after the "同意部署" reply in notes.
set -euo pipefail
S=/usr/local/devstack/workspaces/starrocks/port41/output
B=/tmp/r5b-upstream-hp/output/fe/lib
BBE=/tmp/r5b-upstream-be
ST=/tmp/r5b-final/sql-swap; mkdir -p "$ST"
IMG=starrocks/dev-env-ubuntu:4.1.7
M="/usr/local/devstack/bin/mysql -h 200.100.152.126 -P 9030 -uroot -N"
shas() { (cd "$S" && sha256sum fe/lib/*.jar be/lib/starrocks_be); }
case "${1:-}" in
  base)
    [ -e "$S/fe/lib.r5b-branch" ] && { echo "STOP: $S/fe/lib.r5b-branch exists: the cluster is on base already"; exit 3; }
    [ -d "$B" ] && [ -x "$BBE" ] || { echo "STOP: no baseline artifacts $B $BBE"; exit 3; }
    shas > "$ST/branch.sha"
    docker run --rm -v "$S:/o" -v "$B:/b:ro" -v "$BBE:/bbe:ro" "$IMG" bash -c \
      'mv /o/fe/lib /o/fe/lib.r5b-branch && cp -a /b /o/fe/lib && mv /o/be/lib/starrocks_be /o/be/lib/starrocks_be.r5b-branch && cp /bbe /o/be/lib/starrocks_be && chmod 755 /o/be/lib/starrocks_be' ;;
  branch)
    [ -e "$S/fe/lib.r5b-branch" ] || { echo "STOP: no $S/fe/lib.r5b-branch: the cluster is not on base"; exit 3; }
    docker run --rm -v "$S:/o" "$IMG" bash -c \
      'rm -rf /o/fe/lib && mv /o/fe/lib.r5b-branch /o/fe/lib && mv -f /o/be/lib/starrocks_be.r5b-branch /o/be/lib/starrocks_be' ;;
  *) echo "usage: 22-swap.sh base|branch"; exit 2 ;;
esac
docker restart hpdev-be hpdev-fe >/dev/null
for i in $(seq 1 150); do $M -e 'select 1' >/dev/null 2>&1 && break; sleep 2; done
for i in $(seq 1 150); do [ "$($M -e 'show backends' 2>/dev/null | awk -F'\t' '{print $9}')" = true ] && break; sleep 2; done
echo "on $1: FE_CORE $(sha256sum $S/fe/lib/fe-core-4.1.jar | cut -c1-16) FE_PARSER $(sha256sum $S/fe/lib/fe-parser-4.1.jar | cut -c1-16) BE $(sha256sum $S/be/lib/starrocks_be | cut -c1-16)"
echo "BE alive: $($M -e 'show backends' | awk -F'\t' '{print $9}')"
ps -eo lstart,args | grep -E '[s]tarrocks_be$|[S]tarRocksFE' | cut -c1-120 | sed 's/^/PROC /'
if [ "$1" = branch ]; then
    shas | diff -q - "$ST/branch.sha" >/dev/null && { echo "branch artifacts restored: identical to before the switch"; rm -f "$ST/branch.sha"; } \
        || { echo "STOP: the restored artifacts differ from $ST/branch.sha"; exit 5; }
fi
