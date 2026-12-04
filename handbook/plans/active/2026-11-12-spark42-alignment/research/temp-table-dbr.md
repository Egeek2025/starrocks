# 对齐 Databricks `CREATE TEMPORARY TABLE`:调研与方案对比(方案讨论，需求负责人，2026-11-21)

- 人的原话是"对齐databricks的create temporary table",并附了链接 https://docs.databricks.com/aws/en/tables/temporary-tables 。
- 本文只做事实调研和方案对比，不发拷问。人选定方案后，再写施工说明。

## 1 Databricks 的语义(文档原文要点，DBR 18.1+ 与 Databricks SQL)

**语法**
- 建表:`CREATE TEMP|TEMPORARY TABLE t (列定义)`、`... AS query`、`... AS VALUES (...) AS v(cols)`。
- 替换:`[CREATE OR] REPLACE TEMP|TEMPORARY TABLE`。替换临时表时必须写 TEMP。
- 删除:`DROP TEMP TABLE [IF EXISTS] t`。
- 不能写的子句:`USING` 格式(写了就报错)、`LOCATION`、`PARTITIONED BY`、`CLUSTER BY`、行过滤、`GENERATED` 列、列掩码。

**生命周期与可见性**
- 只在当前会话内存在，其他用户看不到，也无法知道它存在。
- 会话结束或满 7 天时失效，以先到者为准。

**名字解析**
- 只能用不带库名的表名，创建和引用都是。
- 解析时先找本会话的临时表，再找当前 schema 的永久表。
- 临时表和临时视图共用一个命名空间。

**DML**
- 支持:`INSERT`、`UPDATE`、`MERGE INTO`。
- 不支持:`DELETE FROM`(文档建议改用 MERGE)、`ALTER TABLE`(只有 SET/UNSET TBLPROPERTIES 例外)。

**其他限制**
- 不支持 time travel、clone、流式查询和 DataFrame API。
- 创建临时表不需要 CREATE TABLE 权限。

**报错类**:`TEMP_TABLE_REPLACE_PERMANENT_NAME_CONFLICT` 等。

## 2 开源 Spark 不支持这类临时表(本机实测，3.5.2 与 4.2.0 的结果相同)

| 语句 | Spark 3.5 / 4.2 |
|---|---|
| `create temporary table t1 (a int)` | `CREATE TEMPORARY TABLE without a provider is not allowed` |
| `create temporary table t2 (a int) using parquet` | 可以执行，但会提示已弃用、请改用 CREATE TEMPORARY VIEW ... USING。实际建出的是临时视图 |
| `create temp table t3 as select 1 a` | `Operation not allowed: CREATE TEMPORARY TABLE ... AS ..., use CREATE TEMPORARY VIEW instead` |
| `create or replace temp table ...` | `[PARSE_SYNTAX_ERROR]` |

本机的 DBR 19 运行时(`/opt/cluster/spark/rt19-photon`)用 local 模式跑，报 `[TEMP_TABLE_CREATION_NOT_SUPPORTED_IN_COMPUTE] ... Please use Databricks SQL (DBSQL)`。所以 Databricks 的真实行为在本机复现不了，只能以文档为准。

## 3 StarRocks 现状(代码证据见 researcher 报告，摘要)

**原生临时表(3.3.1 起)**
- 是会话级的真实 OLAP 表，放在当前库;连接关闭时清理，另有后台兜底清理。
- 解析时临时表优先于同名永久表。
- 不能做的事:`ALTER TABLE`、被视图或物化视图依赖、`EXPORT`、`OUTFILE`、`SUBMIT TASK`。
- 支持 INSERT、UPDATE、DELETE、TRUNCATE,前提是表类型允许(UPDATE 要求主键表)。
- 语法:`CREATE TEMPORARY TABLE`(列定义、CTAS、LIKE)、`DROP TEMPORARY TABLE`、`SHOW TEMPORARY TABLES`。没有 `TEMP` 缩写，也没有 `REPLACE`。

**Spark 方言下的当前行为**
- `CREATE TEMPORARY TABLE` 被 Spark 构建器拒绝，然后**整句退回原生解析**。
  - SR 写法能建成原生临时表，但整条语句按原生语义执行，CTAS 里的查询不走 Spark 语义(ANSI、类型等)。
  - Spark 写法(`using ...`、`CREATE OR REPLACE TEMP TABLE`、`TEMP` 缩写)两边都解析不了，报组合错误。
- `DROP TEMPORARY TABLE` 在 Spark 语法里没有，退回原生解析后能执行。`DROP TEMP TABLE` 预计会失败，还没实测。
- 临时视图一律拒绝。docs 里写的理由是"没有会话级注册表"。
- 方言不支持 `MERGE INTO`(4.1 这一条线上没有这个语句)。`UPDATE`、`DELETE` 只能用于主键表，而 Spark 方言 `CREATE TABLE` 建出的不是主键表。
- harness 里没有临时表相关的探针。

## 4 差距

| 项 | Databricks | SR Spark 方言现状 |
|---|---|---|
| 建表(列定义 / AS query / AS VALUES) | 支持 | 退回原生解析，CTAS 里的查询失去 Spark 语义 |
| `TEMP` 缩写、`OR REPLACE`、`REPLACE` | 支持 | 不支持 |
| 带库名的表名 | 报错 | 原生允许 |
| `USING`、`PARTITIONED BY` 等子句 | 报错 | 不一致 |
| 优先于同名永久表 | 是 | 是(原生已经如此) |
| `INSERT` | 支持 | 支持 |
| `UPDATE` | 支持 | 不能用，临时表不是主键表 |
| `MERGE INTO` | 支持 | 整个方言都不支持 |
| `DELETE` | **不支持** | 原生支持，比 Databricks 宽 |
| `ALTER TABLE` | 不支持 | 不支持，一致 |
| `DROP TEMP TABLE` | 支持 | 不支持;`DROP TEMPORARY TABLE` 靠退回原生解析才能执行 |
| 会话级、对他人不可见 | 是 | 是 |
| 7 天上限 | 有 | 没有，按会话结束清理 |

## 5 方案对比

| | A:只在 Databricks 兼容模式下打开(倾向) | B:Spark 方言所有版本都打开 | C:不改，只写进文档 |
|---|---|---|---|
| 做法 | 新增一个会话开关，或给 `spark_version` 增加一个 Databricks 取值。打开后，Spark 方言**自己翻译**临时表语句;关闭时和开源 Spark 一样报错，错误类沿用 Spark | 不管 3.5 还是 4.2,都把临时表语句翻译成原生临时表 | 维持现在退回原生解析的行为，在 docs 里写清楚 |
| 和开源 Spark 的关系 | 默认和 Spark 一致，只有显式打开才偏离 | 偏离 Spark:Spark 报错的语句在这里能执行，方向是更宽 | 和现在一样:一部分语句能执行，但不是 Spark 语义 |
| 改动量 | FE:语法(TEMP、REPLACE、DROP TEMP)、翻译到原生临时表、开关、限制检查;不改 BE | 同 A,但不需要开关 | 只改文档 |
| 风险 | 要新增一个对外的版本维度或开关 | Spark 3.5/4.2 的报错测试会变 | CTAS 里的查询仍然不走 Spark 语义 |

两个方案共有的问题，需要人另外决定:
1. **UPDATE / MERGE**:Databricks 支持，SR 的 Spark 方言做不到(没有主键表，也不支持 MERGE)。倾向是这一期明确报错并写进文档。
2. **DELETE**:Databricks 不支持，SR 原生支持。按对齐的原则应当报错;如果要更宽，可以保留，但要写成已知差异。倾向是报错，和 Databricks 一致。
3. **7 天上限**:倾向不做，只写成已知差异。

**倾向方案 A**。理由:
- 二期的目标是对齐开源 Spark 3.5/4.2,默认行为不应偏离开源 Spark;
- 在 Databricks 兼容模式下做，正好对接平台的 `od_dbr19` 引擎定义;
- 翻译放在 Spark 方言里做,CTAS 的查询能保留 Spark 语义，这一点是现在退回原生解析做不到的。

## 6 补充(2026-11-21):人计划 fork Spark 并对齐这套语义

- 人原话:"后续我会fork spark并对齐该语义，如果是这样，方案B是不是更合适"。
- 这样一来，对齐的参照对象从开源 Spark 换成了"人的 Spark fork"。fork 本身就支持临时表，所以方案 A 的前提("默认要和开源 Spark 一样报错")不成立了，**方案 B 更合适**。理由:
  1. 方言的目标本来就是和用户实际用的 Spark 一致;fork 支持，方言也应该默认支持，不必再多一个开关。
  2. 原先开源 Spark 报错的语句，现在变成可以执行，方向是放宽，基本不会影响已有用户的脚本。
  3. 开关会把行为分成两种，测试量也翻倍;不加开关就不用承担这部分成本。
- 还要确认的事实，以及随之而来的变化:
  - **fork 基于哪个版本**:只基于 4.2 的话，建议按 `spark_version` 来开:4.2 打开，3.5 保持开源 Spark 的报错。3.5 也 fork 的话，两个版本都打开。
  - **测试参照**:fork 构建出来之前,harness 和实测都没有可执行的参照，期望值只能按 Databricks 文档写成测试。fork 出来以后，把它加进 harness 作为新的参照，复测一遍。
  - **语义细节跟 fork 走**:DELETE、UPDATE/MERGE、7 天上限这几点，最好和 fork 的实现定成同一份规格，避免两边各做各的。
