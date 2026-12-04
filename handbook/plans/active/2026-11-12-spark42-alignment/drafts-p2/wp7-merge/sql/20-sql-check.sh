#!/bin/bash
# Step S1, on dev03: checks, and the tester config for hpdev. Expected last line "result: PASS".
. "$(dirname "$0")/lib-sql.sh"
mkdir -p "$SQ/branch"
bad=0; ok() { echo "ok   $*"; }; no() { echo "FAIL $*"; bad=1; }
S=/usr/local/devstack/workspaces/starrocks/port41/output
r=$(ssh hpdev "sha256sum $S/fe/lib/fe-core-4.1.jar $S/be/lib/starrocks_be | cut -c1-16; ps -eo lstart,args | grep -E '[s]tarrocks_be\$|[S]tarRocksFE' | head -2; stat -c '%y %n' $S/fe/lib/fe-core-4.1.jar $S/be/lib/starrocks_be" 2>/dev/null)
echo "$r" | sed 's/^/     /'
[ "$(echo "$r" | sed -n 1p)" = $BRANCH_FE_CORE ] && ok "hpdev FE runs the 5b fe-core $BRANCH_FE_CORE" || no "hpdev fe-core is not $BRANCH_FE_CORE"
[ "$(echo "$r" | sed -n 2p)" = $BRANCH_BE ] && ok "hpdev BE runs $BRANCH_BE" || no "hpdev BE is not $BRANCH_BE"
echo "     (the processes started right after the files were copied: same second is expected)"
# The cluster artifacts were built on hpdev by cycle.sh build (2026-11-19, batch 8): the fe-core of the stage MANIFEST
# must be the one the cluster runs, and the hpdev tree it was built from must still equal this working tree.
m=$(ssh hpdev "grep -E ' fe-lib/fe-core-4.1.jar\$' /usr/local/devstack/tpcds-ab/stage/$BRANCH_STAGE/MANIFEST | cut -c1-16" 2>/dev/null | grep -v UOS)
[ "$m" = $BRANCH_FE_CORE ] && ok "stage/$BRANCH_STAGE MANIFEST has fe-core $BRANCH_FE_CORE" || no "stage/$BRANCH_STAGE MANIFEST fe-core is '$m', not $BRANCH_FE_CORE"
[ -z "$(cd "$REPO" && git ls-files -z | rsync -rlcn -0 --out-format=%n --files-from=- ./ hpdev:/usr/local/devstack/workspaces/starrocks/merge41/ 2>/dev/null)" ] \
    && ok "hpdev tree equals this working tree (rsync -n --checksum, merge41)" || no "hpdev tree differs from this working tree (rsync -n --checksum, merge41)"
al=$("${MY[@]}" -e 'show backends' 2>&1 | awk -F'\t' '{print $9}')
[ "$al" = true ] && ok "one BE, alive" || no "backends: $al"
rep=$("${MY[@]}" -e "admin show frontend config like 'default_replication_num'" | awk -F'\t' '{print $3}')
echo "     default_replication_num = $rep (21-sql-run.sh sets 1 for the run and puts $rep back)"
echo "$rep" > "$SQ/replication.orig"
for d in "${DIRS[@]}"; do [ -d "$REPO/test/sql/$d/R" ] || no "no test/sql/$d/R"; done; ok "${#DIRS[@]} directories present"
t=$(grep -c -- '-- result:' "$REPO"/test/sql/test_spark_ansi_*/T/* | awk -F: '{s+=$2} END{print s+0}')
[ "$t" = 0 ] && ok "Spark T files have no result blocks (notes N5)" || no "$t result blocks left in the Spark T files"
[ -x "$PY" ] && ok "tester venv" || no "no $PY"
curl -s -m 5 -o /dev/null -w '%{http_code}' "http://$HP:8030/api/health" | grep -q 200 && ok "FE http 8030" || no "FE http 8030 not answering"
# the batch 3 config, with only the cluster address changed (user and password lines are left as they are)
sed -E "/^\[cluster\]/,/^\[/{s/^( *host *=).*/\1 $HP/; s/^( *port *=).*/\1 9030/; s/^( *http_port *=).*/\1 8030/}" /tmp/sr-sqltest.conf > "$CONF"
sed -n '/^\[cluster\]/,/^\[client\]/p' "$CONF" | grep -E '^ *(host|port|http_port) *=' | sed 's/^/     /'
[ $bad = 0 ] && echo "result: PASS" || echo "result: FAIL"
