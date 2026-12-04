#!/bin/bash
# runs inside FE container. usage: sampler.sh LABEL "SQL"
L=$1; SQL=$2; O=/tmp/probe/$L; mkdir -p $O
P=$(sed -n "s/^LOGIN_PASSWORD=//p" /opt/od/secrets/root.env | head -n1); export MYSQL_PWD=$P
M="mysql -h127.0.0.1 -P9030 -uroot --batch"
api(){ printf 'user = "root:%s"\n' "$P" | curl -s -K - "http://127.0.0.1:8030$1"; }
T0=$(date +%s.%N)
( $M -e "set enable_profile=true; $SQL" > $O/result.txt 2>&1; echo "end $(date +%s.%N)" > $O/end.txt ) &
BG=$!
QID=""
for i in 1 2 3 4 5 6 7 8; do
  sleep 0.5
  api "/api/show_proc?path=/current_queries" > $O/cq-first.json
  QID=$(sed 's/},{/}\n{/g' $O/cq-first.json | grep -v '"QueryType":"Statistics"' | grep -o '"QueryId":"[^"]*"' | head -1 | cut -d'"' -f4)
  [ -n "$QID" ] && break
done
echo "$QID" > $O/qid.txt
n=0
while kill -0 $BG 2>/dev/null; do
  t=$(echo "$(date +%s.%N) $T0" | awk '{printf "%.2f",$1-$2}')
  api "/api/show_proc?path=/current_queries" > $O/s$(printf %03d $n)-cq-$t.json
  api "/api/query/progress?query_id=$QID" > $O/s$(printf %03d $n)-progress-$t.json
  api "/query_profile?query_id=$QID" > $O/s$(printf %03d $n)-profile-$t.html
  n=$((n+1)); sleep 1
done
for k in final final5; do
  [ $k = final5 ] && sleep 5
  api "/api/query/progress?query_id=$QID" > $O/$k-progress.json
  api "/query_profile?query_id=$QID" > $O/$k-profile.html
done
echo "T0=$T0 samples=$n" > $O/meta.txt
