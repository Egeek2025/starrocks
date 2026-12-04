# TPC-DS SF100 对比与回归(hpdev)

对比同一份 TPC-DS 数据上的三件事:

1. StarRocks 原生方言,三个版本(v0 初版 `19dcb0cfb24` / v1 搬家版 `86116f0b415` / v2 最终版 `0d00fd86370`):103 条语句的结果一致性,ABBA 交替比性能。
2. StarRocks 的 Spark 方言,v1 对 v2,两种模式 LEGACY(`spark_version=3.5, spark_ansi_enabled=false`)与 ANSI(`4.2, true`),语句用 spark-sql-perf 的 `tpcds_2_4/q*.sql`(103 条)。v0 是上游,没有 Spark 方言。
3. 真 Spark 只做结果参照:3.5.2(ansi off)对 LEGACY,4.2.0(ansi on)对 ANSI。

**所有参数在 `config.sh` 一个文件里**:版本的 commit 与制品来源、SCALE、并行度、目录、集群地址、Spark 与 JDK 路径、Spark 方言模式、计时区块排列、门禁阈值。换候选版本(例如新版对比最终版)或换数据规模,只改它(单个值也可用环境变量覆盖,如 `SCALE=10 RUN_NAME=run2`)。脚本里不写死这些值。

## 入口

```bash
cd <本目录>                       # dev03
./run-all.sh <stage>              # ship 在 dev03 本机跑,其余阶段经 ssh 转到 hpdev;也可以直接在 hpdev 的 $W/bin 里跑(不含 ship)
```

| stage | 做什么 | 产物 | 预期输出 |
|---|---|---|---|
| `ship` | dev03:原生查询(103 条,脚本核对各版本 commit 里相同)、create.sql、源码构建版本的补丁与 git blob 清单、脚本 -> hpdev `$W/bin`;任何超过 `SHIP_LIMIT_MB`(50MB)的文件不自动传,打印 STOP 与需要人传的文件和目的地 | `$W/bin/` | `queries: 103 statements`、`shipped to hpdev:...` |
| `stage` | 各版本制品 `stage/<v>/{fe-lib,starrocks_be,MANIFEST,.commit}`;源码构建的版本(v1)用 hpdev 上 port41 树逐文件核对 base commit 的 git blob 哈希,打补丁后再核对目标 commit,在一次性容器里 `build.sh --fe` | `$W/stage/` | 每版本一行 fe-core/fe-parser/BE sha 前缀 |
| `ddl` | 建库 `$DB` 与 24 张表(分桶数按 SF100,`ddl.py`);已有 24 张表则跳过 | StarRocks 库 | `tpcds_sf100: 24 tables` 或 `already has 24 tables` |
| `data` | 先跑 `03a-check-data.sh`:StarRocks 行数、Parquet 行数与规范行数逐表相等就整体复用;否则按组(dims ss cs ws inv)生成 -> 转码 -> stream load -> Spark 转 Parquet -> 三方行数核对 -> 删除原始文本 | StarRocks 表、`$W/parquet/` | 每表一行 `expected N starrocks N parquet N`,每组 `done, raw text deleted` |
| `prep` | `ANALYZE FULL` 24 张表(每份数据一次)、Spark 查询集 `$W/squeries`(103 条) | | `spark queries: 103` |
| `spark-ref` | 真 Spark 各跑一遍 103 条(local 模式,空 `SPARK_CONF_DIR`),已有则跳过 | `$OUT/res/spark<35 或 42>/{q*.tsv,status.tsv,spark.log}` | `spark35: 103 ok`、`spark42: 102 ok, 1 errors`(q84,见报告) |
| `native-ab` | 计时区块,顺序见 `ORDER`;`COMBINE_AB=1` 时 v1/v2 的区块在原生轮之后还跑两种 Spark 方言轮(这些区块正好是 v1 v2 v2 v1 v1 v2 v2 v1) | `$OUT/times.tsv`、`$OUT/res/<mode>/<v>/<pass>/`、`$OUT/done/` | 每块一行 `block n/12 (...) done` |
| `spark-ab` | `COMBINE_AB=0` 时才有活:单独跑 Spark 方言的区块;`COMBINE_AB=1` 时无事可做 | 同上 | `spark: all blocks done` |
| `variants` | 执行计划变体差分(准确性方案 A):在 BASELINE 上，每个变体(`config.sh` 的 `VARIANTS`/`VARIANT_SET`)每种模式跑一遍 103 条，结果和 BASELINE 的计时轮比对;不计时 | `$OUT/variants.md` | `门禁:DIFF = 0` |
| `report` | 生成报告,总是重新生成 | `$OUT/report.md` | 门禁结论节 |
| `restore` | 集群切回 BASELINE,核对 `output/fe/lib` 全部文件与 `starrocks_be` 的 sha256 | | `IDENTICAL: all 556 ...` |
| `all` | 依次 stage ddl data prep spark-ref native-ab spark-ab variants report,最后 restore(中途失败也先 restore);在 dev03 上前面还有 ship | | |

`stage` 复用已有的 `stage/<v>` 之前会核对：要求 `.commit` 一致;cluster 类的版本还要求 fe-core 和 BE 的 sha 与 `ART` 一致(核对 sha)。不一致就 STOP,把旧目录移走后重跑(run6 新增:h1fix 与 g1fix 的 commit 相同)。

每个阶段都可以重跑:做完的跳过(计时按轮的 `$OUT/done/<mode>.<v>.<pass>` 标记,数据按表的标记与行数核对),出错打印 `STOP: ...` 并返回非 0。长阶段(data、spark-ref、native-ab、spark-ab)要几十分钟到几小时,在 dev03 用 `nohup ./run-all.sh <stage> > log 2>&1 &` 启动,或直接在 hpdev 上 nohup。

## 第一次跑全套

```bash
./run-all.sh ship
nohup ./run-all.sh all > /tmp/tpcds-all.log 2>&1 &     # 或逐阶段:stage ddl data prep spark-ref native-ab spark-ab report restore
```

## 回归(数据已在,只重跑计时和报告)

```bash
# 1. 改 config.sh:新候选版本的 COMMIT、NAME、ART(源码构建写 build|<基线版本>|<BE 取自哪个版本>),换一个 RUN_NAME 保留旧结果
./run-all.sh ship
./run-all.sh stage        # 新版本的制品(补丁与构建);旧版本的 stage 目录被复用,commit 对不上时 STOP
./run-all.sh data         # 行数与 Parquet 核对通过就打印 "data: reused",不重新生成
./run-all.sh prep && ./run-all.sh spark-ref     # spark-ref 对新的 RUN_NAME 会重跑真 Spark(约 25 分钟);要复用旧结果可把旧 res/spark* 拷过来
./run-all.sh native-ab && ./run-all.sh spark-ab
./run-all.sh report && ./run-all.sh restore
```

## 约束(脚本里都有断言)

- dev03 到 hpdev 的单个文件不超过 50MB:`ship` 只传约 2.5MB 的小文件,更大的 STOP 并要求人传。
- 切换集群只用 `02-swap.sh`:一次性 root 容器(`docker run --rm`)把 jar 与 BE 拷进 `output/{fe/lib,be/lib}`(BE 先拷成新名字再 `mv` 覆盖,因为运行中的 BE 文件在用),再 `docker restart` 集群容器。不 `docker rm`,不碰其他容器,不动镜像和卷。
- 计时轮之前 `assert_quiet`:CPU idle >= `IDLE_MIN`(90%),没有 starrocks_test/surefire/构建/Spark 在跑。真 Spark 运行不与计时同时进行。
- 数据全部在 `$W`(`/usr/local/devstack/tpcds-ab`)下,不用 `/tmp`(tmpfs,占内存)。

## 数据口径

- dsdgen:`-SCALE $SCALE -TERMINATE N`,事实表 `-PARALLEL $GEN_PARALLEL -CHILD k`(文件 `<表>_<k>_<N>.dat`),维表单进程。
- 转码:`iconv -f latin1 -t utf-8`;并把每个空字段写成 `\N`(TPC-DS 的 NULL 是空字段;StarRocks 对字符串列会导成空串,Spark 读成 NULL,所以两边读同一份写好 `\N` 的文本)。
- StarRocks:stream load 带 `columns:` 头,按 `tpcds.sql` 的列序映射到 `create.sql`(它把主键列放最前)。
- Parquet:Spark 3.5.2 读同一批文本,按 `tpcds.sql` 的 schema(char/varchar -> string)写出;三方行数与规范值(`expected-rows-sf<SCALE>.tsv`)逐表核对通过才删除原始文本。换 SCALE 要先提供对应的 `expected-rows-sf<SCALE>.tsv`,否则 STOP。

## 门禁怎么判(报告最后一节"门禁结论"逐模式给出)

- 原生:总耗时比 BASELINE/其他版本(各语句 4 轮中位数之和之比)都 <= `GATE_RATIO`(1.02);版本间结果 DIFF = 0。
- Spark 方言(每种模式):同样的总耗时比与 DIFF = 0。
- 被标记为变慢的语句(比值 > `FLAG_RATIO`、中位数差 > `FLAG_GAP_S`、两版各轮不重叠)逐条给出解释,必要时对该条单独再做 ABBA 复测。
- 与真 Spark 的对比不设门禁,只列一致 / 相等(容差内)/ 不一致 / 报错,后两类逐条列出,交人判断。
- 比较规则(写在报告开头):NULL 的写法不分;字段尾部空格去掉(CHAR 补空格);行按多重集比较,不比顺序;能读成数字的字段按相对误差 `NUM_TOL`(1e-9)比较,其余按文本。

## 结束时必须确认

`run-all.sh restore`(或 `all` 的最后一步)打印 `IDENTICAL`:集群已切回 BASELINE(v2),`output/fe/lib` 下全部文件与 `starrocks_be` 的 sha256 与开始前取的清单(`stage/<BASELINE>/MANIFEST`)完全一致,FE 与 BE 都在响应。

## 文件

| 文件 | 作用 |
|---|---|
| `config.sh`, `lib.sh` | 全部参数;共用函数(`assert_quiet`、`spark_shell`、`cluster_manifest`) |
| `run-all.sh` | 总入口 |
| `00-ship.sh` | dev03:打包与发送小文件,50MB 守卫 |
| `01-stage.sh`, `verify-tree.py` | 制品;源码树按 git blob 哈希逐文件核对 |
| `02-swap.sh`, `09-restore.sh` | 切换版本;恢复并核对 sha |
| `02-ddl.sh`, `ddl.py` | 建库建表 |
| `03-data.sh`, `03a-check-data.sh`, `cols.py`, `pq-convert.scala`, `expected-rows-sf*.tsv` | 数据生成、转码、导入、Parquet、核对、复用判断 |
| `04-prep.sh` | ANALYZE、查询集 |
| `05-run.py`, `06-ab.sh` | 一轮 103 条;计时区块排班 |
| `08-spark-ref.sh`, `spark-ref.scala` | 真 Spark 参照(同一份 Scala 源码跑 3.5.2 与 4.2.0) |
| `10-variants.sh`, `11-variant-report.py` | 变体阶段:按变体追加 `EXTRA_SET` 调 `05-run.py`(结果在 `res/<mode>/<BASELINE>/var-<变体>/`),再出 `variants.md` |
| `07-report.py`, `tcommon.py`, `report-notes.md` | 报告、比较规则、本次运行的问题记录(随报告附上) |
