#!/bin/bash
H=$1; TAG=$2; ANSI=$3; CASES=$4
D=$(dirname $(readlink -f $0))
mkdir -p $D/conf-empty; cd $D
unset HADOOP_CONF_DIR YARN_CONF_DIR
export SPARK_HOME=$H SPARK_CONF_DIR=$D/conf-empty
export PYTHONPATH=$H/python:$(ls $H/python/lib/py4j-*-src.zip)
export PYSPARK_PYTHON=python3
exec python3 $D/probe_full.py $H $ANSI $TAG $CASES
