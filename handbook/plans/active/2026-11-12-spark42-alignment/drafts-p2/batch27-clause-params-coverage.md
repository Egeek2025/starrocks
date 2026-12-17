# 第 27 批施工说明：子句参数盘点与 Spark 自带测试的移植

需求负责人 2026-12-17 写。人原话:"补，先做子句参数盘点再跑门禁,spark测是否有覆盖度相关测试可以移植，我不想实际投产了才发现
这些可以静态检查能发现的问题。"

全量门禁顺延为第 28 批。

## 1 背景

第 26 批发现 Spark 方言对 LIMIT/OFFSET 取值不检查(`LIMIT -1` 静默返回全部行)。原因是已有探针只覆盖合法取值，第 17 批的边界
盘点只覆盖表达式与函数参数，没覆盖子句里的常量。人要求在门禁前把这一类问题系统地找出来，并尽量借用 Spark 自己的测试。

## 2 第 1 部分：子句参数的静态盘点

1. 从 Spark 方言的语法文件(`SparkSqlBase.g4` 等)与 `Spark*Builder`/`Spark*Visitor` 出发，**静态**列出所有"子句里接受常量或
   表达式参数"的位置：LIMIT/OFFSET(已修)、TABLESAMPLE(仍用 `constantLong`)、窗口帧边界、`DISTRIBUTE/CLUSTER BY` 与分桶数、
   `REPARTITION`/`COALESCE` 提示参数、INTERVAL 字面量、DDL 的属性与选项、`SET` 的值、`CACHE`/`ANALYZE` 参数等，以语法为准查全。
   每处记：当前读取方式(`constantLong`、直接 `getLongValue` 等)、有无取值检查、Spark 在哪里检查(CheckAnalysis 等源码位置)。
2. 再列出读取常量的公共方法(`constantLong` 之类)的全部调用点，确认没有漏网。
3. 对每处在集群(临时库，用完删)与本机 Spark 3.5.2/4.2.0 上实测非法值与边界值：负数、0、超 INT、非整数类型、NULL、表达式。
   与 Spark 不一致的按严重程度分级：静默错值 > 应报错却执行 > 报错类不同。
4. 静默错值和"应报错却执行"在 Spark 方言里修(撤改脚本 `toggle-fixes-z.py`,Z1…;原生代码不动，若必须动先报需求负责人);
   报错类不同的列为已知差异。

## 3 第 2 部分:Spark 自带测试的移植(先评估，再做一个可持续的子集)

1. 调查 Spark 3.5.2 与 4.2.0 源码里可直接移植的测试资产，重点是 `sql/core/src/test/resources/sql-tests/inputs/*.sql` 与
   `results/*.sql.out`(SQLQueryTestSuite 的输入与期望，含报错类),以及 `ansi/` 目录。源码位置:`onedata-worktrees/spark-src-3.5.2`,
   `spark-oss-base` 的 tag `v4.2.0`(见 `audit-b24.md` 证据来源)。统计文件数、语句数、依赖的建表与数据、Spark 专有功能比例。
2. 做一个回放工具(放 `tools/spark-compat/`):读 inputs,在 SR Spark 方言下执行，与 `.sql.out` 的结果或报错类比对，输出
   一致 / 不一致 / SR 不支持 / 跳过(依赖 SR 不具备的功能)四类与原因。先挑与 SR 方言范围相关的文件(如 `limit.sql`、`window*.sql`、
   `group-by*.sql`、`array.sql`、`map.sql`、`cast.sql`、`ansi/*`、`subquery/*` 等),给出覆盖率数字。
3. **语法覆盖度**:用 ANTLR 监听器统计 Spark 方言语法规则(及可选分支)在"现有 FE 单测 + test/sql + harness 探针 + 移植的 Spark
   测试"中被走到的情况，列出从未被任何测试走到的规则与分支，作为静态缺口清单。
4. 结果分诊：真实缺陷(按上面的严重程度)/ 已知差异 / SR 不支持的功能 / 工具问题。真实缺陷本批能小修的修，量大的列清单报
   需求负责人分批。

## 4 交接前先实测(README「减少返工」)

Spark 侧本机实测(两版串行、timeout、driver.host/bindAddress=127.0.0.1);SR 现状集群实测，临时库用完删;依赖新代码的标"未实测";
不用 `tools/spark-compat/diff/run.py`。

## 5 约束与产出

不编译、不提交、不碰 hpdev;集群只读(临时库除外)。产出 `audit-b27.md`:静态盘点表、实测、修复与撤改项、移植评估与工具用法、
语法覆盖缺口、分诊、实施者清单(构建名 b27fix)、拆分提交建议、需人定事项。若第 2 部分工作量远超一天，先交第 1 部分与第 2 部分的
评估和子集，其余列计划。报告与回报一律用中文。

## 6 人定(2026-12-17,审计回报后)

- 本批追加(全部按推荐):
  1. **Z8**:GROUPING SETS/ROLLUP/CUBE 里的整数位置(静默错值)。
  2. **DECIMAL(p>38) 报错**,同步改写现有 4 处用到 `decimal(50,10)` 的单测。
  3. **分析期补检查**:DISTRIBUTE BY、子查询 SORT BY、提示参数里的不存在列，窗口函数缺 ORDER BY;允许在原生代码里加一行钩子(Spark 方言才生效)。
  4. **语义 SET 键**(groupByOrdinal、groupByAliases、setopsPrecedence、allowPrecisionLoss 等被忽略的键):设为默认值照常忽略，设为其他值报 not supported。
- 需求负责人定:Z2、Z5 的行为写进 docs/en 与 docs/zh。
- R1–R11 与约 60 条函数参数检查：门禁前另立第 28 批;全量门禁顺延为第 29 批。
- Spark 自带测试全量移植：发布后持续做;子集回放结果纳入门禁作对照基线。
