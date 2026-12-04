# 同名函数按 Spark 覆盖:影响评估(2026-11-09,方案讨论用)

人的口径(2026-11-09):同一份 SQL 在不同引擎间自由切换(主要是表/视图管理与数据操作);平台特有能力留在各自引擎;同名函数完全按 Spark 对齐,可以改 StarRocks 同名实现(如 date_format),nvl/decode/to_date/to_char 也纳入。

证据标记:【源码】带 文件:行号(StarRocks 路径相对 `sr-worktrees/port41`);【实测】本机 Spark(`spark-local/p2-v352.txt`、`p2-v42.txt`,空 conf、tz=Asia/Shanghai)与测试 SR(127.0.0.1:9030,`p2-sr.txt`);【推测】未核实。

## 1. StarRocks 侧机制(决定能不能"原地改")

- 方言只在解析期生效,`ParsedDialect` 不落盘【源码】`SqlParser.java:83-88`、`StatementBase.java:64`。
- 视图、物化视图、生成列持久化的是**分析后渲染的 SR 文本**,重新解析一律走 SR 方言【源码】`ViewAnalyzer.java:85-93`、`View.java:113`、`MaterializedViewAnalyzer.java:425`、`MvUtils.java:554,1469`、`ExpressionSerializedObject.java:27-31`。所以 Spark 方言建的视图里存的是 `date_format(x,'%Y-%m')` 这种已经翻译好的文本,默认会话查它也是 Spark 语义。
- 导入(routine load、`columns(...)`)总是 SR 解析,Spark 会话下也是 SR 语义【源码】`CreateRoutineLoadStmt.java:477-478`、`DialectDowngradePolicy.java:41-46`。
- BE 能拿到会话 `sql_dialect`(`InternalService.thrift:116` → `runtime_state.h:557`),目前只有 trino 分支在用(`time_functions.cpp:2554`);`FunctionContext` 没有方言字段。
- `date_format` 全链路是 MySQL `%` 格式;内部也在用:`Load.java:1155-1199` 生成 `date_format/str_to_date`,`SimplifiedDateColumnPredicateRule.java:55-56,107-108` 认 `%Y%m%d`;FE 折叠 `ScalarOperatorFunctions.java:437-460`。test/sql 14 文件 178 处,FE 单测 20 文件 77 处,docs 30 文件。
- 结论:**原地把 `date_format` 改成 Spark 语义,会改掉所有已持久化对象的含义**(包括 Spark 方言建的、已翻译成 `%` 的视图),并破坏内部导入与谓词规则、MySQL 客户端/BI。即使用 BE 的 `sql_dialect` 门控,持久化文本也会因"谁在查"而得出两种结果。
- 其他改全局会破坏 MySQL 兼容的同名函数:`length`(字符/字节)、`if`、`greatest/least`、`substring(s,0,n)`、`lpad/rpad` 负长度、两参 `trim`、`now` 精度等【源码 + 部分推测】。

## 2. nvl / decode / to_date / to_char 现状

| 函数 | Spark 3.5.2 内置【源码/实测】 | Spark 4.2.0 | SR 现状【源码/实测】 |
|---|---|---|---|
| `nvl` | Coalesce;`nvl('a',1)`→`'a'`(string) | ANSI 下 `nvl('a',1)` 报错,`nvl(1,'a')`→bigint | `BusinessUdfAliasRewriter` 全方言 → `ifnull`;值与 3.5 一致 |
| `decode` Oracle 式 | 3.2 起有;NULL 匹配 NULL;无默认→NULL;`decode(2,1,'a',2,3)`→string `'3'` | 同,但返回 bigint 3 | 88dc97e 全局注册 BE 内置 `decode/gl_decode`(VARCHAR 可变参,NULL=NULL);Spark 方言解析期改写为 CASE |
| `to_date(s[,fmt])` | Java 模式;非法→NULL | ANSI 下非法→报错 | 1 参原生;2 参 6e1c4ca 全方言走 Oracle 掩码 `str_to_date`;实测 `to_date('20260105','yyyyMMdd')` 两种方言都返回 2026-01-05 |
| `to_char` | **只支持数字** `to_char(1234.5,'9,999.99')`→`1,234.50`;日期报类型错 | 扩展到日期/二进制 | 默认方言 = Oracle 掩码日期格式化,`to_char(12,'000')`→**NULL(静默)**;Spark 方言一律拒绝 |

- glbk(port41 `contrib/glbk-hive-udf-compat` 与 glbk41)源码里**没有**这四个名字的实现,只有 `gl_*`;仓库里也没有 Spark 侧注册这些名字的脚本【源码】。人此前贴的背景说线上 Hive 有同名临时别名,实现位置不在已知仓库内,待人提供。
- 本机 `/opt/cluster/spark/oss-3.5.2/conf/spark-defaults.conf:89` 设了 `spark.sql.legacy.timeParserPolicy LEGACY`(SimpleDateFormat 语义);3.5.2 默认 EXCEPTION,4.2 默认 CORRECTED。生产 Spark/Kyuubi 的取值未核实。

## 3. Spark 版本本身的差异(要先定对齐目标)

【实测】同一批用例 3.5.2(ansi=false)与 4.2.0(默认 ansi=true)不同:`unix_timestamp('bad')`、`to_date('bad')`、`date_format('2026-02-30',…)` 3.5 返回 NULL、4.2 报错;`nvl('a',1)` 类型推导不同;`to_char(date,…)` 3.5 报错、4.2 可用;同名临时函数优先级 3.5 临时函数赢、4.2 内置赢。

## 4. 现有 SR 实现的 Spark 方言缺口(高频)

使用量取 `/tmp/function_usage.csv`(来源引擎未注明):`nvl` 43.8 万、`regexp_replace` 33 万、`to_date` 7.3 万、`date_format` 4.2 万、`months_between` 2.8 万(**Spark 方言当前拒绝**)、`decode` 3377、`to_char`(未单列,Spark 方言当前拒绝)。

## 5. 默认方言下的静默差异(只记录)

【实测】默认方言 `date_format('2026-01-05','yyyy-MM')` 原样返回 `yyyy-MM`;`substr('abcdef',0,2)` 返回空串;`to_char(12,'000')` 返回 NULL;`unix_timestamp('20260105','yyyyMMdd')` 返回 NULL。Spark 方言下这几条都和 Spark 一致或显式拒绝。
