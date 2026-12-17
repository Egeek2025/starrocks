#!/bin/bash
# Grammar coverage of the Spark dialect grammar (audit-b27.md section 2.4). Parse only: no StarRocks, no Spark, no
# build of the tree. The parser is generated from the tree's .g4 into the work directory with the ANTLR tool of the
# local Maven repository (antlr.version of fe/pom.xml), so it always matches the grammar of HEAD.
#
#   tools/spark-compat/sqltest/grammar-coverage/run.sh <work dir> [spark-3.5 sql-tests dir] [spark-4.2 sql-tests dir]
#
# Env: M2 (default ~/.m2/repository), JAVA_HOME (default /usr/java/jdk-17.0.17), SPARK_FILES (default subset:b27,
# or all). Output: <work dir>/out/coverage.tsv, parse-failures.tsv and the summary on stdout.
set -euo pipefail
WORK=${1:?work dir}; S35=${2:-}; S42=${3:-}
HERE=$(cd "$(dirname "$0")" && pwd); ROOT=$(cd "$HERE/../../../.." && pwd)
M2=${M2:-$HOME/.m2/repository}; JAVA_HOME=${JAVA_HOME:-/usr/java/jdk-17.0.17}
V=$(sed -n 's:.*<antlr.version>\(.*\)</antlr.version>.*:\1:p' "$ROOT/fe/pom.xml" | head -1)
RUNTIME=$M2/org/antlr/antlr4-runtime/$V/antlr4-runtime-$V.jar
TOOL=$M2/org/antlr/antlr4/$V/antlr4-$V.jar:$RUNTIME:$M2/org/antlr/antlr-runtime/3.5.2/antlr-runtime-3.5.2.jar
TOOL=$TOOL:$(ls $M2/org/antlr/ST4/4.3*/ST4-4.3*.jar | head -1)
TOOL=$TOOL:$M2/org/abego/treelayout/org.abego.treelayout.core/1.0.3/org.abego.treelayout.core-1.0.3.jar
TOOL=$TOOL:$(ls $M2/com/ibm/icu/icu4j/*/icu4j-*.jar | tail -1)
G=$ROOT/fe/fe-grammar-spark/src/main/antlr/com/starrocks/sql/parser/spark/gen
rm -rf "$WORK/gen" "$WORK/classes"; mkdir -p "$WORK/gen" "$WORK/classes" "$WORK/out"
(cd "$G" && "$JAVA_HOME/bin/java" -cp "$TOOL" org.antlr.v4.Tool -o "$WORK/gen" \
    -package com.starrocks.sql.parser.spark.gen -listener -visitor SparkSqlBaseLexer.g4 SparkSqlBaseParser.g4)
"$JAVA_HOME/bin/javac" -nowarn -encoding UTF-8 -cp "$RUNTIME" -d "$WORK/classes" "$WORK"/gen/*.java \
    "$HERE/GrammarCoverage.java"
ARGS=()
[ -n "$S35" ] && ARGS+=(--spark35 "$S35")
[ -n "$S42" ] && ARGS+=(--spark42 "$S42")
python3 "$HERE/extract_sql.py" "$ROOT" "$WORK/statements.txt" --spark-files "${SPARK_FILES:-subset:b27}" "${ARGS[@]}"
"$JAVA_HOME/bin/java" -cp "$WORK/classes:$RUNTIME" GrammarCoverage "$WORK/statements.txt" "$WORK/out"
