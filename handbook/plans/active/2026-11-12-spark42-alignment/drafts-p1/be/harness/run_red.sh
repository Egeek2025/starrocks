#!/bin/bash
# RED model for collect_set: the dedup of the current code vs the Spark oracle (3.5.2 and 4.2.0).
D=$(dirname $(readlink -f $0)); cd $D; g++ -std=c++20 -O1 -o cset_old cset_old.cpp || exit 1
section() { awk -v s="##$1" '$0==s{p=1;next} /^##/{p=0} p' "$2"; }
for t in double float; do for v in 352 42; do
  section cset_$t oracle-$v.out | sort > /tmp/red.exp.$$; ./cset_old $t cset.tsv | sort > /tmp/red.act.$$
  echo "cset_$t vs spark-$v: $(diff /tmp/red.exp.$$ /tmp/red.act.$$ | grep -c '^<') of $(wc -l < /tmp/red.exp.$$) groups differ"
  diff /tmp/red.exp.$$ /tmp/red.act.$$ | head -4
done; done; rm -f /tmp/red.*.$$
