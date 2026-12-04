#!/bin/bash
# Run on dev03 (the local machine), in the port41 worktree: sha256 of every file the branch changed since
# the upstream base 19dcb0cfb24, committed or not, under be/ (plus run-be-ut.sh, env.sh, bin/common.sh).
# Copy the output to hpdev as /tmp/r5b-final/local-sha.txt; 01-check.sh verifies the hpdev tree against it.
set -euo pipefail
cd /home/app/workspaces/starrocks/sr-worktrees/port41
{ git diff --name-only 19dcb0cfb24 -- be; git ls-files --others --exclude-standard -- be; echo run-be-ut.sh; echo env.sh; echo bin/common.sh; } \
    | sort -u | while read -r f; do [ -f "$f" ] && sha256sum "$f"; done
