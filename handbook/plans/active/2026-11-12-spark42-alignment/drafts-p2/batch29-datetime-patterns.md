# 第 29 批施工说明:Spark 方言日期模式按 Spark 默认解析

需求负责人 2026-12-17 写。人定(第 28 批 H3):"进里程碑，单独一批"。

## 1 问题(依据 port41-b28 的 `audit-b28.md` 计划 P1/P2)

Spark 方言下 `to_timestamp`、`to_date`、`date_format`、`unix_timestamp`、`from_unixtime` 等按 LEGACY(SimpleDateFormat 风格)解析模式:
`S` 当毫秒、不支持可选段 `[...]`、不支持 `zzz` 等;Spark 3.5/4.2 默认(spark.sql.legacy.timeParserPolicy 3.5 为 EXCEPTION、4.2 为
CORRECTED)按 DateTimeFormatter 规则，结果不同，属静默错值。另有 `TIMESTAMP_SECONDS` 负值与小数、`to_timestamp(数值)` 的缺口。
`spark_time_parser_policy` 会话变量目前不被函数读取(audit-b26、docs 已写)。

## 2 要求

1. 本机 Spark 3.5.2/4.2.0 实测时**必须显式覆盖** `--conf spark.sql.legacy.timeParserPolicy=<默认值>` 和
   `--conf spark.sql.storeAssignmentPolicy=ANSI`(本机 3.5 的 spark-defaults.conf 设了 LEGACY,是 Kyuubi 集群配置，不要改文件)。
2. 按 Spark 源码(DateTimeFormatterHelper、TimestampFormatter 等)列出模式字母、可选段、宽松/严格解析、两版差异、EXCEPTION 策略下
   的报错(INCONSISTENT_BEHAVIOR_CROSS_VERSION 等),与 SR 现状对比成矩阵。
3. 修法：Spark 方言下走新的 BE 实现(如 `spark_to_timestamp` 等，按 DateTimeFormatter 语义;按版本与 `spark_time_parser_policy`
   分别处理),原生方言不动。若有更小的可行修法(FE 预转换模式串)请比较后推荐。BE 改动配 gtest,FE 配单测，撤改脚本
   `toggle-fixes-d.py`(D1…)。test/sql `test_spark_b29_datetime_patterns`,探针 `b29_datetime_patterns.sql`。
4. **复核以往期望**:检索第 13–28 批 test/sql 的 T 注释、探针与 audit 里用本机 spark-sql 3.5 实测过的日期/时间格式化与解析、以及
   INSERT 赋值转换相关期望，在覆盖了上述两个配置后重测，列出受影响条目(只列，修正随本批一起做)。harness(run.py)用 maven
   classpath,不读该 conf,不受影响，但请核实。

## 3 工作方式

在 worktree `sr-worktrees/port41-b29`(基于第 27、28 批快照)里改，保持未提交;不编译、不提交、不碰 hpdev;集群只读(临时库除外，
前缀 b29tmp,用完删);**不在共享集群上跑任何非字面量百分比的 percentile 查询**;命令加 timeout;Spark 两版串行
(driver.host/bindAddress=127.0.0.1);不用 run.py。产出 `audit-b29.md`(实测矩阵、修法比较与推荐、改动明细、复核清单、实施者清单
构建名 b29fix、拆分建议、需人定)。报告与回报一律用中文。

## 4 人定(2026-12-17,审计回报后)

- H1:按 Spark 默认上线(3.5 EXCEPTION、4.2 CORRECTED);要旧行为的会话显式 `SET spark.sql.legacy.timeParserPolicy=LEGACY`,文档写明。
- H2:门禁前改 harness,SR 侧按每个 Spark 策略各跑一次;allowlist 里因此过期的行由实施者 `--update-allowlist` 重整。
- H3:撤改脚本用 `toggle-fixes-dt.py`(项 DT1…),cycle.sh 由需求负责人接。
- H4:timestamp_seconds/millis/micros 负值与小数、to_timestamp(数值) 发布后做，写进已知差异。
