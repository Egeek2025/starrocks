#!/bin/bash
# Step 2, on hpdev: the two things the FE tests need that the BE run did not.
#  1. A user entry for uid 1026 inside both UT containers. Without one, Hadoop's UGI throws
#     "Unable to determine current user" / "Invalid UID": 244 of the 1952 errors of the 11-17 dev03 run.
#     It only appends one line to the container's own /etc/passwd and /etc/group; nothing else changes.
#  2. A copy of the maven settings that app can read. The mounted /root/.m2/settings.xml is under /root
#     (mode 700), so app cannot read it. The copy goes next to the repository (mode 600, owner app),
#     not into a source tree.
. "$(dirname "$0")/lib.sh"
for s in branch base; do
    side_conf $s; assert_idle
    docker exec -u 0 "$C" bash -c 'getent group 1026 >/dev/null || echo "r5bapp:x:1026:" >> /etc/group
        getent passwd 1026 >/dev/null || echo "r5bapp:x:1026:1026:r5b app:/tmp:/bin/bash" >> /etc/passwd
        echo "'"$C"': $(getent passwd 1026)"'
done
[ "$(id -u)" = 1026 ] || { echo "STOP: run this as app (uid 1026)"; exit 2; }
install -m 600 /usr/local/devstack/workspaces/starrocks/maven-settings.xml "$SETTINGS_HOST"
ls -l "$SETTINGS_HOST"
echo "prep done"
