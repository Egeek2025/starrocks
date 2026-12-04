#!/bin/bash
# Runs FE unit tests in the sr-port41-ut container. Usage: run-ut.sh <log name> <-Dtest pattern>
# The container's own ~/.m2 has no fe-* 4.1 artifacts, so the reactor builds them (-am) without installing.
set -uo pipefail
LOG=$1; TESTS=$2
docker exec sr-port41-ut bash -c "cd /workspace/fe && mvn -o -pl fe-core -am test -Dcheckstyle.skip -Djacoco.skip=true \
  -Dtest='$TESTS' -Dsurefire.failIfNoSpecifiedTests=false > /tmp/$LOG.log 2>&1; echo rc=\$?; \
  grep -E 'Tests run:|FAIL|ERROR\]' /tmp/$LOG.log | grep -v '^\[INFO\] Tests run: 0' | tail -40; \
  chown -R 1026:1026 /workspace/fe /workspace/handbook 2>/dev/null || true"
