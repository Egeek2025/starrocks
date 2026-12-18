# 第 31 批 fix1:挡住最多语句的建表/准备语句失败(审计代理,2026-12-18)

依据:`b31/R0-clusters.md` 的 blocked 汇总、`tools/spark-compat/sqltest/expected/*.tsv` 的 `blocked:<文件:序号>`、`b31-assess/full-<模式>.jsonl.gz` 里挡路语句的 SR 报错。只改 Spark 方言代码;未编译、未提交。Spark 期望均为本机 Spark 3.5.2(ansi=false)与 4.2.0(ansi=true)实测,`spark.sql.session.timeZone=America/Los_Angeles`(与 replay.py 的 `time_zone` 相同),两版一致。

## 1. 挡路语句按根因归类(条数 = 被挡住的语句数,来自 expected 的 blocked 分类)

| 根因 | s35 | s35a | s42 | s42a | 处理 |
|---|---|---|---|---|---|
| A 类型构造函数(cast 别名)`float(...)`、`bigint(...)`、`decimal(...)` 等报 UNRESOLVED_ROUTINE | 241 | 4 | 4 | 288 | **P31-1 已修** |
| B 带时区的 TIMESTAMP 字面量(datetime-formatting(-legacy):0) | 58 | 0 | 0 | 58 | **P31-2 已修** |
| C `USING json` / `USING csv` | 17 | 0 | 0 | 77 | **P31-3 已修**(identifier-clause 的 `s.tab` 是限定名,replay 静态跳过,不算) |
| D 首列 FLOAT/DOUBLE/MAP/ARRAY 被拒(postgreSQL/float4、float8,subquery-nested-data:2 …) | 53 | 0 | 0 | 79 | **要改原生,STOP**,见第 4 节 |
| E extract:0 的 `interval 10 year 20 month` 等 | 76 | 0 | 0 | 76 | Q2 已定 INTERVAL 值归 unsupported,不修 |
| F `CREATE TEMPORARY VIEW null_view(a,b)` 报 CREATE_PERMANENT_VIEW_WITHOUT_ALIAS(scalar-subquery-count-bug:9) | 0 | 0 | 0 | 7 | 工具侧,见第 4 节 |
| G CTAS `SELECT c1 FROM VALUES(1d,0)` 列变 DECIMAL(38,9),插 NaN 报 "Insert has filtered data"(conditional-functions:0) | 2 | 7 | 7 | 9 | 原生(CTAS 类型转换),见第 4 节 |
| 其他(CREATE TABLE … OPTIONS、视图 TBLPROPERTIES、`using parquet` 临时视图带列、`timestamp 'now'`、COLLATE、DEFAULT 等) | 88 | 0 | 0 | 167 | 本轮不动,随 R1 清单分诊 |

## 2. 改动

### P31-1 类型构造函数 = CAST(`SparkExprBuilder`、`SparkOutputNaming`、`SparkRelationBuilder`)

- 根因:Spark 的 FunctionRegistry 把 `boolean tinyint smallint int bigint float double decimal date timestamp binary string` 注册为 cast 别名(`castAlias`,一个参数,结果是 `Cast(x, type)`,按会话的 ANSI 求值)。方言只把 `date`/`timestamp` 做成了 cast(SparkDateTimeFunctions),其余都是未知函数。
- 实测:`float(15.0)`=15.0,`double('  0.0 ')`=0.0,`bigint(trim('  123   '))`=123,`decimal(1.5)`=2,typeof 为 `decimal(10,0)`,`int(12.7)`=12,`boolean('f')`=false;`bigint('abc')` 在 ansi=false 为 NULL、ansi=true 为 CAST_INVALID_INPUT。列名是参数的名字:`15.0`、`trim(  123   )`、`tf`、`(tb + 1)`;`create view v as select double(c) from …` 可以建,`select float(1.0)` 报 CREATE_PERMANENT_VIEW_WITHOUT_ALIAS(表达式 "1.0")。
- 改法:
  - `visitFunctionCall`:单个位置参数,且没有 OVER、FILTER、DISTINCT、`*`、IGNORE NULLS 时,名字命中 `castAliasType` 的走 `castOf(ctx, type, arg, false)`。这条路径和 `CAST(x AS type)` 完全相同,所以宽松/严格字符串转换、ANSI 报错与标记都沿用。`decimal` 是 DECIMAL(10,0)。参数个数不是 1 的仍按普通函数解析,报 UNRESOLVED_ROUTINE。
  - `SparkOutputNaming.isCastAlias`/`renderFunctionCall`:cast 别名的列名就是参数的渲染结果(含 `date`、`timestamp`)。
  - `SparkRelationBuilder.generatesAlias`:参数是列的 cast 别名不算生成别名,和 CAST 相同。

### P31-2 带时区的 TIMESTAMP 字面量(`SparkExprBuilder#parseTimestamp`)

- 根因:datetime-formatting:0 用 `timestamp '1582-06-01 11:33:33.123UTC+080000'`、`'...Europe/Paris'` 等建视图,`DateUtils.parseStrictDateTime` 不认,报 "Invalid date or timestamp literal"。挡住整份文件的 29 条。
- Spark(DateTimeUtils.parseTimestampString):秒(或小数秒)之后可以跟时区,写法有 `Z`、`+08:00`、`+8:00`、`GMT+8`、`UTC+080000`、`PST`(SHORT_IDS)、区域名,前面可以有空格。TIMESTAMP/TIMESTAMP_LTZ 取这个时刻,再按会话时区显示;TIMESTAMP_NTZ 丢掉时区,保留墙上时间。时区跟在分钟或小时后面,或者是不认识的时区,报 INVALID_TYPED_LITERAL。
- 改法:用正则识别"日期 时间:分:秒[.小数] + 时区"。时区串先按 Spark `getZoneId` 的两条补零规则处理,再 `ZoneId.of(…, SHORT_IDS)`。LTZ 换算到 `TimeUtils.getTimeZone()`(会话时区),NTZ 直接取墙上时间。不带时区的字面量不进这条路径,行为不变。1582 年的 LA 时区按 java.time 的 LMT 规则算,结果是 `1582-05-31 19:40:35.123`,与 Spark 一致。
- 已知顺带变化:`'2018-11-17T13:33:33+08:00'` 原来由 DateUtils 的 offset 分支解析,结果已经是会话时区(集群实测 05:33:33);现在由新路径解析,结果相同。

### P31-3 `USING json` / `USING csv`(`SparkStatementBuilder#fileFormat`)

- 根因:这两个 provider 不在 `NATIVE_IGNORED_PROVIDERS` 里,报 "USING json is not supported"。
- 改法:新增 `NATIVE_ONLY_IGNORED_PROVIDERS = {json, csv}`。StarRocks 内表忽略它们,和 parquet 一样;外部 catalog 没有对应的 file_format,仍然报不支持。CTAS(`USING csv AS WITH …`)同样生效。

## 3. 测试与撤改项

- FE 单测(新):`fe/fe-core/src/test/java/com/starrocks/connector/parser/spark/SparkB31BlockedStatementsTest.java`
  - P31-1:`castAliasIsTheCast`(10 个别名 × 9 个参数 × 3.5/4.2 × ansi 开关,与 `CAST(x AS T)` 的类型和 SQL 逐一相同;CAST 被拒的组合,函数形式也要被拒)、`decimalAliasIsDecimalTenZero`、`castAliasIsNamedLikeItsArgument`、`castAliasOfAColumnIsNotAGeneratedAliasOfAView`、`castAliasInValuesOfAView`、`otherArgumentCountsAreStillFunctions`。
  - P31-2:`timestampLiteralWithAZone`、`timestampLiteralWithAZoneFollowsTheSessionZone`、`timestampLiteralWithAnInvalidZone`、`viewOverTimestampsWithZones`。
  - P31-3:`usingJsonOrCsvIsANativeTable`、`otherProvidersAreStillUnsupported`。
  - 红:实现前,A/B/C 三组断言都失败(UNRESOLVED_ROUTINE、Invalid date or timestamp literal、USING json not supported)。因为不编译,红绿要由 N4 的 `revert` 在 hpdev 上实跑确认。
- test/sql(新,只有 T,R 用 sql-record 录):`test/sql/test_spark_b31_blocked/T/test_spark_b31_blocked`,每条注释都是 Spark 实测值。
- 撤改项:`P/plan-audit/toggle-fixes-p31.py`
  - P31-1:`aliasType` 判断与 `isCastAlias` 置假。
  - P31-2:`parseTimestamp` 一律走老解析。
  - P31-3:json/csv 不再忽略。
  - 本机验证:全部 off → on、逐项 off → on 后,三个源文件的 sha256 不变;重复 on/off 会跳过。
  - 撤改态:`castAliasType`、`ZONED_TIMESTAMP` 仍被引用,不会有未使用的 import。
- `P/cycle/cycle.sh` 接线:
  - PREFIXES 加 `-p31`。
  - revert 与 revert-be 的项名正则接受 `P31-<n>`。
  - `P31-*` 从 P 项里分出来,单独调 `toggle-fixes-p31.py off/on`,写法同 DT。
  - `bash -n` 通过;本机按正则拆分 `P1 P31-1` 得到 p=P1、p31=P31-1。

## 4. 不修、要定或要改原生的

1. **D 首列 FLOAT/DOUBLE/MAP/ARRAY(s35 53 条,s42a 79 条):需要改原生,停下说明。** 这个拒绝在 `CreateTableAnalyzer.analyzeKeysDesc`,报 "Data type of first column cannot be …"。OLAP 表的排序键必须是 schema 的前缀,并且至少有一列;方言层能做的只有调整列序,但那样会改变 `SELECT *` 的列序,不可取。可选方案(请需求负责人定):
   - (a) 原生允许 DUPLICATE 表在首列不可做键时不设排序键,或者加隐藏键列;
   - (b) replay 侧把这些表改写成带 id 首列的表加视图,同 `setup_tables` 对 arraydata 的做法,只在工具里改;
   - (c) 归 `known:` 并写入已知差异。
2. **E INTERVAL(76 条)**:按 Q2 归 unsupported,只写文档。
3. **F null_view(s42a 7 条)**:Spark 的临时视图不做生成别名检查。replay 把 `CREATE TEMPORARY VIEW` 改写成永久视图,方言无从得知原来是临时视图。建议 replay.py 改写临时视图时,在该语句前后加 `set spark_allow_auto_generated_alias_for_view = true/false`(工具侧,归实施会话)。方言不改。
4. **G conditional-functions:0(s35 2、s35a/s42 7、s42a 9)**:CTAS 从 VALUES 的 DOUBLE 列建表时,原生 `AnalyzerUtils.transformTableColumnType(convertDouble=true)` 把 DOUBLE 变成 DECIMAL(38,9),NaN 插不进去。这是原生行为。方言可选的做法是 CTAS 时传 convertDouble=false,但首列是 DOUBLE 又会碰上 D。和 D 一起定。

## 5. 预计解除 blocked 的条数(上限;解除后的语句会在 replay 里变成 STALE、FAIL 或通过,要重新分类)

| 模式 | P31-1 | P31-2 | P31-3 | 合计 | 原 blocked |
|---|---|---|---|---|---|
| s35 | 241 | 58 | 17 | ~316 | 535 |
| s35a | 4 | 0 | 0 | ~4 | 11 |
| s42 | 4 | 0 | 0 | ~4 | 11 |
| s42a | 288 | 58 | ~67 | ~413 | 761 |

同一文件里如果还有第二条挡路语句(多为 D 或"其他"),实际解除的条数会少一些。

## 6. 验证命令

N4(`notes-b31.md`):sync → fe-ut → revert P31-1 P31-2 P31-3 → checkstyle → build b31fix1 → deploy → sql-record → replay-check-all → harness 四组。

本机已做:
- Spark 3.5/4.2 实测上面各值(scratch 探针 `q1.sql`、`q2.sql`、`q3.sql`、`q5.sql`、`q7.sql`、`q8.sql`);
- 时区正则与 ZoneId 解析的 JDK17 小程序核对(14 个样本);
- toggle 的 sha 往返;
- `cycle.sh` 的 `bash -n`。

集群只用于确认老行为:`timestamp '…Z'`、`'… +08:00'` 报错,`'…T…+08:00'` 已经换算。临时库 `b31tmp_a` 已经 `drop database … force`,`show databases like 'b31%'` 为空。
