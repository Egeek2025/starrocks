#!/bin/bash
# usage: spark.sh <spark_home> <java_home> <tag> [extra --conf k=v ...]  -> oracle-<tag>.out (rows between ## markers)
HOME_=$1; JH=$2; TAG=$3; shift 3
D=$(dirname $(readlink -f $0)); W=$(mktemp -d)
sed "s#@DIR@#$D#g" $D/oracle.sql > $W/oracle.sql
cd $W; mkdir -p conf
unset HADOOP_CONF_DIR YARN_CONF_DIR
export JAVA_HOME=$JH SPARK_CONF_DIR=$W/conf
$HOME_/bin/spark-sql --master 'local[1]' --conf spark.sql.catalogImplementation=in-memory --conf spark.ui.enabled=false \
  --conf spark.sql.session.timeZone=Asia/Shanghai --conf spark.sql.ansi.enabled=false \
  --conf spark.sql.legacy.timeParserPolicy=LEGACY --conf spark.sql.objectHashAggregate.sortBased.fallbackThreshold=1000000 \
  --conf spark.sql.shuffle.partitions=1 "$@" -f $W/oracle.sql > $D/oracle-$TAG.out 2> $D/oracle-$TAG.err
echo "exit=$? rows=$(wc -l < $D/oracle-$TAG.out)"
rm -rf $W
