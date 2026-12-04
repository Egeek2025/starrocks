#!/bin/bash
# 准确性方案 B(TPC-DS 官方 SF1 答案集比对)的公共设置。在 hpdev 上运行，只建 tpcds_sf1 一个库，所有文件都在 $P 下。
# 不用 tpcds 套件的 03-data.sh:它的数据标记(out/data)和 Parquet 目录与 SF100 共用，会把 SF100 的覆盖掉。
P=/usr/local/devstack/tpcds-ab/planb
TB=/usr/local/devstack/tpcds-ab/bin                      # tpcds 套件(只读用:create.sql、cols.py)
KIT=/usr/local/devstack/workspaces/benchmark/spark_benchmark/tpcds-kit
DSDGEN_DIR=$KIT/tools; ANS=$KIT/answer_sets
HP=200.100.152.126; DB=tpcds_sf1
M=(/usr/local/devstack/bin/mysql -h $HP -P 9030 -uroot -N --batch)
stop() { echo "STOP: $*"; exit 4; }
