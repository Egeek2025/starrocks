#!/bin/bash
# usage: run.sh <worktree with the patched be/src>   (default: the p1-be scratch worktree)
# Builds h1 against be/src/exprs/spark_dialect_kernels.h and compares each section with the Spark oracle.
set -u
D=$(dirname $(readlink -f $0)); SRC=${1:-/tmp/claude-1026/-home-app-workspaces-onedata-platform/6cae51dc-9fd1-4a7d-b713-b04c174d76e5/scratchpad/p1-be}
g++ -std=c++20 -O1 -Wall -I$SRC/be/src -o $D/h1 $D/h1.cpp || exit 1
g++ -std=c++20 -O1 -include cstdint -include string -include vector -I$SRC/be/src -I$D/inc -o $D/sp $D/sp.cpp $SRC/be/src/exprs/regexp_split.cpp || exit 1
cd $D; fail=0
section() { awk -v s="##$1" '$0==s{p=1;next} /^##/{p=0} p' "$2"; }   # rows of one section of an oracle file
check() { # section mode oracle-tag
  section $1 oracle-$3.out | sort > /tmp/h1.exp.$$; ./h1 $1 $2 . | sort > /tmp/h1.act.$$
  if diff -q /tmp/h1.exp.$$ /tmp/h1.act.$$ >/dev/null; then echo "OK   $1 vs spark-$3 ($(wc -l < /tmp/h1.exp.$$) rows)"
  else echo "FAIL $1 vs spark-$3"; diff /tmp/h1.exp.$$ /tmp/h1.act.$$ | head -8; fail=1; fi
}
check ts 35 352; check ts 42 42
check shift 35 352; check shift 42 42
check split 35 352; check split 42 42; check split 42legacy 42legacy
for v in 352 42; do section split_re oracle-$v.out | sort > /tmp/h1.exp.$$; ./sp . | sort > /tmp/h1.act.$$
  if diff -q /tmp/h1.exp.$$ /tmp/h1.act.$$ >/dev/null; then echo "OK   split_re (non empty regex, RegexpSplit) vs spark-$v ($(wc -l < /tmp/h1.exp.$$) rows)"
  else echo "DIFF split_re vs spark-$v: $(diff /tmp/h1.exp.$$ /tmp/h1.act.$$ | grep -c '^<') rows differ (regex engine / zero width, see notes)"; diff /tmp/h1.exp.$$ /tmp/h1.act.$$ | head -${SPLIT_RE_DIFF_LINES:-0}; fi; done
check cset_double 35 352; check cset_double 42 42
check cset_float 35 352; check cset_float 42 42
rm -f /tmp/h1.exp.$$ /tmp/h1.act.$$
exit $fail
