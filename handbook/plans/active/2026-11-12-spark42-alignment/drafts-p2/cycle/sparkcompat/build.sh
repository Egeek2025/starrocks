#!/usr/bin/env bash
# 在本机构建 Spark 对照测试镜像并导出成 tar.gz,交人传到 hpdev。用法:build.sh <输出目录>
set -euo pipefail
OUT=${1:?输出目录}; HERE=$(cd "$(dirname "$0")" && pwd)
TAG=sr-sparkcompat:1.2
CP=/home/app/workspaces/starrocks/sr-worktrees/port41/tools/spark-compat/diff/work/spark_cp.txt
CTX=$(mktemp -d "$OUT/ctx.XXXX"); trap 'rm -rf "$CTX"' EXIT
mkdir -p "$CTX/ctx/usr/java" "$CTX/ctx/opt/cluster/spark"
cp -a /usr/java/jdk-17.0.17 /usr/java/jdk-21.0.9 "$CTX/ctx/usr/java/"
cp -a /opt/cluster/spark/oss-4.2.0 "$CTX/ctx/opt/cluster/spark/"
tr ':' '\n' < "$CP" | while read -r j; do mkdir -p "$CTX/ctx$(dirname "$j")"; cp -a "$j" "$CTX/ctx$j"; done
cp "$CP" "$CTX/ctx/spark_cp.txt"
cp "$HERE/Dockerfile" "$HERE/requirements.txt" "$CTX/"
docker build -t "$TAG" "$CTX"
docker save "$TAG" | gzip -1 > "$OUT/sr-sparkcompat-1.2.tar.gz"
sha256sum "$OUT/sr-sparkcompat-1.2.tar.gz" | tee "$OUT/sr-sparkcompat-1.2.tar.gz.sha256"
