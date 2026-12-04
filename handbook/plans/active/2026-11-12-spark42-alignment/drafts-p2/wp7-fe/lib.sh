#!/bin/bash
# Shared settings of the WP7 FE scripts on hpdev. Same two UT containers as the BE run (../wp7/).
# Everything in a container runs as app (1026); 11-prep.sh gives 1026 a user entry there (Java needs one).
AS_APP=(-u 1026:1026 -e HOME=/tmp)
SETTINGS=/m2/repository/.r5b-settings.xml                          # in-container path (11-prep.sh writes it)
SETTINGS_HOST=/usr/local/devstack/maven/repository/.r5b-settings.xml
side_conf() {
    SIDE=$1
    case "$1" in
        branch) C=r5b-ut-branch; TREE=/workspace; HTREE=/usr/local/devstack/workspaces/starrocks/port41 ;;
        base)   C=r5b-ut-base;   TREE=/up;        HTREE=/tmp/r5b-upstream-hp ;;
        *) echo "side must be branch or base"; exit 2 ;;
    esac
    OUT=/tmp/r5b-final/fe/$SIDE; mkdir -p "$OUT/log"
}
# in_fe <secs> <mvn command> <run-fe-ut.sh args...>
#   the project's own run-fe-ut.sh, as app, under an in-container timeout; <mvn command> goes in through
#   CUSTOM_MVN, the hook env.sh already has (env.sh: MVN_CMD=${CUSTOM_MVN}).
in_fe() {
    local secs=$1 mvn=$2; shift 2
    docker exec "${AS_APP[@]}" -e CUSTOM_MVN="$mvn" "$C" timeout -k 60 "$secs" \
        bash -c "cd $TREE && ./run-fe-ut.sh $*" < /dev/null
}
fe_busy() { docker top "$C" -eo pid,args 2>/dev/null | grep -E 'surefire|plexus-classworlds|classworlds.launcher|run-fe-ut' | grep -v grep; }
assert_idle() { if fe_busy; then echo "STOP: $C still runs maven or surefire (above); stop it by PID first"; exit 3; fi; }
