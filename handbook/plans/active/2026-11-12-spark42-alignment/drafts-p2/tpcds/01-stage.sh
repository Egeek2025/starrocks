#!/bin/bash
# Stage stage, on hpdev: the artifacts of every version in config.sh as $STAGE/<v>/{fe-lib/,starrocks_be,MANIFEST,.commit}.
#   ART dirs|...    copied from the given directory/file (nothing in the originals is changed)
#   ART cluster|... what the cluster runs now; its sha must be the configured one, else STOP
#   ART build|base|be   FE built from $HPDEV_TREE: verified file by file (git blob hashes) to be the commit of <base>, the
#                       patch to this version's commit applied, the result verified again, then `build.sh --fe` in a
#                       throw-away container (docker run --rm, root; files chown'ed back). BE = the BE of <be>.
# Restartable: a version whose MANIFEST exists (and whose .commit equals config; a cluster version also its fe-core and BE sha) is skipped. Order: cluster and dirs first.
. "$(dirname "$0")/lib.sh"
set -uo pipefail
mkdir -p "$STAGE"
man() { (cd "$STAGE/$1" && find fe-lib -type f | sort | xargs sha256sum && sha256sum starrocks_be) > "$STAGE/$1/MANIFEST"; echo "${COMMIT[$1]}" > "$STAGE/$1/.commit"; }
done_v() { [ -f "$STAGE/$1/MANIFEST" ] || return 1
           if [ -f "$STAGE/$1/.commit" ]; then [ "$(cat "$STAGE/$1/.commit")" = "${COMMIT[$1]}" ] || stop "stage/$1 is for commit $(cat "$STAGE/$1/.commit"), config says ${COMMIT[$1]}: move $STAGE/$1 away and rerun"
           else echo "${COMMIT[$1]}" > "$STAGE/$1/.commit"; fi
           # a cluster version is identified by its artifacts, not by the commit (run6: h1fix and g1fix share 0f10d522d21)
           IFS='|' read -r k a b <<< "${ART[$1]}"
           if [ "$k" = cluster ]; then
               local fc be; fc=$(sha256sum "$STAGE/$1/fe-lib/fe-core-4.1.jar" | cut -c1-16); be=$(sha256sum "$STAGE/$1/starrocks_be" | cut -c1-16)
               [ "$fc" = "$a" ] && [ "$be" = "$b" ] || stop "stage/$1 holds fe-core $fc, BE $be; config says $a, $b: move $STAGE/$1 away and rerun"
           fi; return 0; }
for pass in cluster dirs build; do
  for v in "${VERSIONS[@]}"; do
    IFS='|' read -r kind a b <<< "${ART[$v]}"
    [ "$kind" = "$pass" ] || continue
    done_v "$v" && continue
    case $kind in
      cluster)
        fc=$(sha256sum $SRC/fe/lib/fe-core-4.1.jar | cut -c1-16); be=$(sha256sum $SRC/be/lib/starrocks_be | cut -c1-16)
        [ "$fc" = "$a" ] && [ "$be" = "$b" ] || stop "the cluster does not run $v (fe-core $fc, BE $be; config $a, $b)"
        mkdir -p "$STAGE/$v"; cp -a $SRC/fe/lib "$STAGE/$v/fe-lib"; cp $SRC/be/lib/starrocks_be "$STAGE/$v/"; man $v ;;
      dirs)
        mkdir -p "$STAGE/$v"; cp -a "$a" "$STAGE/$v/fe-lib"; cp "$b" "$STAGE/$v/starrocks_be"; man $v ;;
      build)
        [ -f "$STAGE/$b/MANIFEST" ] || stop "$v takes the BE of $b, which is not staged"
        S=$W/src-$v
        if [ ! -f "$S/.patched" ]; then
            rm -rf "$S"; mkdir -p "$S"
            tar -C "$HPDEV_TREE" --exclude=target --exclude=build --exclude=__pycache__ --exclude=null --exclude=fe/fe-core/log \
                --exclude='bin/libasyncProfiler*' --exclude='pseudo_cluster_*' -cf - $TREE_PATHS $EXTRA_BUILD_PATHS | tar -C "$S" -xf -
            rm -f "$S/java-extensions/checkstyle.xml"
            python3 "$B/verify-tree.py" "$S" "$B/tree-$a.manifest" || stop "$HPDEV_TREE is not the commit of $a (${COMMIT[$a]})"
            (cd "$S" && patch -p1 -E --no-backup-if-mismatch < "$B/patch-$v.diff" > "$OUT/patch-$v.log" 2>&1) || stop "patch failed, see $OUT/patch-$v.log"
            [ -z "$(find "$S" -name '*.orig' -o -name '*.rej')" ] || stop "patch left .orig/.rej files"
            python3 "$B/verify-tree.py" "$S" "$B/tree-$v.manifest" || stop "the patched tree is not the commit of $v (${COMMIT[$v]})"
            touch "$S/.patched"
        fi
        echo "building the FE of $v (log $OUT/build-$v.log)"
        docker run --rm -v "$S:/w" -v /usr/local/devstack/maven/repository:/m2/repository \
            -v /usr/local/devstack/workspaces/starrocks/maven-settings.xml:/root/.m2/settings.xml:ro "$IMG" \
            bash -c "cd /w && ./build.sh --fe -j $BUILD_J; rc=\$?; chown -R 1026:1026 /w; find /m2/repository -user root -print0 | xargs -0 -r chown -h 1026:1026; exit \$rc" \
            > "$OUT/build-$v.log" 2>&1 || stop "the FE build of $v failed, see $OUT/build-$v.log"
        mkdir -p "$STAGE/$v"; cp -a "$S/output/fe/lib" "$STAGE/$v/fe-lib"; cp "$STAGE/$b/starrocks_be" "$STAGE/$v/"; man $v ;;
      *) stop "unknown ART kind '$kind' for $v" ;;
    esac
  done
done
for v in "${VERSIONS[@]}"; do
    echo "$v ${NAME[$v]}: fe-core $(grep 'fe-lib/fe-core-4.1.jar' $STAGE/$v/MANIFEST | cut -c1-16)  fe-parser $(grep 'fe-lib/fe-parser-4.1.jar' $STAGE/$v/MANIFEST | cut -c1-16)  BE $(grep starrocks_be $STAGE/$v/MANIFEST | cut -c1-16)  jars $(grep -c 'fe-lib/' $STAGE/$v/MANIFEST)"
done
