#!/bin/bash
# 门禁 D 开跑前,dev03:只读检查(TPC-DS 计时要独占 hpdev)。预期最后一行 "result: PASS"。之后才能 run-all.sh ship / all。
. "$(dirname "$0")/lib-dev.sh"
T=$PLAN/tpcds
bad=0; ok() { echo "ok   $*"; }; no() { echo "FAIL $*"; bad=1; }
b=$(ut_busy); [ -z "$b" ] && ok "no unit test on hpdev" || { no "unit tests running on hpdev:"; echo "$b"; }
b=$(compat_busy); [ -z "$b" ] && ok "no harness/replay" || { no "harness/replay running:"; echo "$b"; }
b=$(pgrep -af 'run\.py -d sql/' | grep -v pgrep); [ -z "$b" ] && ok "no test/sql on dev03" || { no "test/sql running on dev03:"; echo "$b"; }
b=$(tpcds_busy); [ -z "$b" ] && ok "no other TPC-DS run" || { no "TPC-DS already running:"; echo "$b"; }
cluster_is "$BRANCH_STAGE" && ok "cluster = stage/$BRANCH_STAGE" || no "cluster is not stage/$BRANCH_STAGE"
( . "$T/config.sh"
  for v in "${VERSIONS[@]}"; do
      IFS='|' read -r k a b <<< "${ART[$v]}"
      if hp "[ -f $W/stage/$v/MANIFEST ]"; then
          c=$(hp "cat $W/stage/$v/.commit"); [ "$c" = "${COMMIT[$v]}" ] && echo "ok   stage/$v .commit $c" || { echo "FAIL stage/$v .commit '$c', config ${COMMIT[$v]}"; exit 1; }
          hp "cd $W/stage/$v && sha256sum -c --quiet MANIFEST" && echo "ok   stage/$v files = MANIFEST" || { echo "FAIL stage/$v files differ from MANIFEST"; exit 1; }
      elif [ "$k" = dirs ]; then
          hp "[ -d $a ] && [ -f $b ]" && echo "ok   stage/$v will be copied from $a" || { echo "FAIL stage/$v missing and $a / $b not there"; exit 1; }
      else echo "FAIL stage/$v missing (ART $k)"; exit 1; fi
      [ "$k" != cluster ] || [ "$(hp "grep -E ' fe-lib/fe-core-4.1.jar\$' $W/stage/$v/MANIFEST | cut -c1-16") $(hp "grep -E ' starrocks_be\$' $W/stage/$v/MANIFEST | cut -c1-16")" = "$a $b" ] \
          || { echo "FAIL stage/$v sha is not $a $b"; exit 1; }
      git -C "$REPO" rev-parse -q --verify "${COMMIT[$v]}^{commit}" >/dev/null || { echo "FAIL ${COMMIT[$v]} ($v) is not a commit"; exit 1; }
  done
  [ "${ART[$BASELINE]%%|*}" = dirs ] && [ "$(echo "${ART[$BASELINE]}" | cut -d'|' -f2)" = "$W/stage/$BRANCH_STAGE/fe-lib" ] \
      && echo "ok   BASELINE $BASELINE takes stage/$BRANCH_STAGE" || { echo "FAIL BASELINE $BASELINE is not stage/$BRANCH_STAGE (config.sh ART)"; exit 1; }
  hp "cd $W/stage/$BRANCH_STAGE && sha256sum -c --quiet MANIFEST" && echo "ok   stage/$BRANCH_STAGE files = MANIFEST" || { echo "FAIL stage/$BRANCH_STAGE"; exit 1; }
  echo "     RUN_NAME $RUN_NAME: $(hp "ls $W/$RUN_NAME/done 2>/dev/null | wc -l") passes already done (restartable)"
) || bad=1
hp "cmp -s $W/bin/config.sh -" < "$T/config.sh" && ok "hpdev bin/config.sh = local" || no "hpdev bin/config.sh differs from local (run-all.sh ship)"
hp "cmp -s $W/bin/07-report.py -" < "$T/07-report.py" && ok "hpdev bin/07-report.py = local (fixed)" || no "hpdev bin/07-report.py differs from local (run-all.sh ship)"
hp "cd $W/bin && ./03a-check-data.sh" | tail -1 | grep -q '^data complete' && ok "data complete (24 tables, StarRocks and Parquet)" || no "data not complete (03a-check-data.sh)"
a=$(hp "df -BG --output=avail $W | tail -1 | tr -dc 0-9"); [ "${a:-0}" -ge 10 ] && ok "$W: ${a}G free" || no "$W: only ${a}G free"
idle=$(hp "vmstat 5 2 | tail -1 | awk '{print \$15}'"); [ "${idle:-0}" -ge 90 ] && ok "cpu idle ${idle}%" || no "cpu idle ${idle}% < 90%"
[ $bad = 0 ] && echo "result: PASS" || echo "result: FAIL"
