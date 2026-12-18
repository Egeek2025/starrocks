# 第 29 批审计：Spark 方言日期模式按 Spark 默认策略解析

审计代理 2026-12-17 写。施工说明 `batch29-datetime-patterns.md`。树 `sr-worktrees/port41-b29`(分支 `feature/spark-sql-dialect-4.1-b29`,
HEAD 为第 27、28 批工作树快照两个临时提交 `b714a8f89fe`),改动全部未提交。没有编译项目、没有提交、没有碰 hpdev、没有 push。

证据来源:
- 本机 Spark 3.5.2(JDK 17)与 4.2.0(JDK 21)。本机 3.5 的 `spark-shell` 因 scala 版本冲突起不来，改用一个 Java 小程序
  (`B29Probe.java`,javac 编译后 `java -cp $SPARK_HOME/jars/*` 直接建 `SparkSession`,不经 spark-submit,**不读任何
  spark-defaults.conf**),builder 与每组配置都显式设 `spark.sql.legacy.timeParserPolicy`、`spark.sql.storeAssignmentPolicy=ANSI`、
  `spark.sql.ansi.enabled`、`spark.sql.session.timeZone`,加 `spark.driver.host/bindAddress=127.0.0.1`,`timeout 600`,两版串行。
  `/opt/cluster/spark` 下的配置文件未改。每条查询单独 try/catch,所以一条报错不影响后面。表数据用本地 parquet 表
  (3.5 写 0999 年的时间戳需要 `spark.sql.parquet.int96RebaseModeInWrite=CORRECTED`)。
- 集群 200.100.152.126:9030:现状(第 26–28 批的部署)逐条跑常量查询(不建表);T 文件的 LEGACY 行在临时库 `b29tmp` 建表实测，
  用完 `drop database b29tmp force`,`show databases like 'b29%'` 为空。开工时、恢复后各查一次，没有遗留的 b29 临时库。
  **没有跑任何 percentile 查询。** 没有用 run.py。
- Spark 源码:3.5.2 `onedata-worktrees/spark-src-3.5.2`,4.2.0 `spark-oss-base` 的 tag `v4.2.0`(`git show`)。
- 新 BE 解析器的自查：没有编译项目;在会话 scratchpad 里用 g++ 把 `spark_datetime_formatter.cpp` 单独编成一个小驱动
  (cctz 借用本机 TensorFlow 自带的 absl cctz 头文件与 so),用第 2 节全部 191 条解析/格式化探针对照 Spark 的 CORRECTED 结果
  (第 2.4 节)。这只验证新文件自身的逻辑，`spark_date_functions.cpp` 的接线、gensrc、FE 都**未编译**。
- 探针、驱动与输出在会话 scratchpad(`b29/probes*.txt`、`s35.tsv`、`s42.tsv`、`r35.tsv`、`r42.tsv`、`z35.tsv`、`t35.tsv`、`t42.tsv`、
  `sr35.tsv`、`sr42a.tsv`、`harness.cpp`、`h35.tsv`、`h42.tsv`),不入库。
- 标 **[实测]** 是跑出来的,**[代码]** 是读源码,**[推断]** 无直接证据,**未实测** 是依赖本批新代码、本机测不了的期望。

## 0 结论摘要

1. Spark 3.5 默认 `EXCEPTION`、4.2 默认 `CORRECTED`,两者都按 `DateTimeFormatter` 格式化与解析;方言现状按 LEGACY
   (`SimpleDateFormat`)。同一批 197 条探针：方言现状与 Spark 3.5 默认不一致 **103 条**、与 4.2 ANSI 默认不一致 **73/137 条**;
   与 Spark LEGACY 只差 24 条(17 条只是报错文本没有错误类，7 条是区域名与年份范围)[实测]。
2. 修法比较(第 3 节):FE 预转换模式串表达不了 `S` 小数、可选段、整串匹配、严格宽度、`yy` 基准年、新的时区字母，只能盖住少数模式;
   推荐**新的 BE 实现**(新文件 `spark_datetime_formatter.cpp`,按 Spark 的 `DateTimeFormatterHelper` 与 JDK `DateTimeFormatterBuilder`
   写),FE 只按会话策略多传一个常量参数，LEGACY 路径一行不变，原生方言不动。
3. 已实现全部五个函数(`to_timestamp`/`try_to_timestamp`、`to_date`/`try_to_date`、`unix_timestamp`/`to_unix_timestamp` 带模式、
   `date_format`、`from_unixtime` 带模式，以及 4.2 的 `to_char(日期)`),模式字母覆盖 Spark 允许的全部(`v`、`g` 除外),含可选段、
   EXCEPTION 的升级报错、模式报错的两版错误类。独立驱动对照：191 条中只有年份超出 1..9999 的 4 条不同(已知差异)[实测]。
4. 复核以往期望(第 6 节):第 13–28 批的 T 注释与探针没有按模式解析/格式化、也没有依赖赋值策略的 INSERT 期望;harness 不读
   spark-defaults.conf(已核实);**需改正的以往期望 0 条**。改了：英文文档 4 处、中文 1 处、一个 FE 单测类钉住 LEGACY。
5. 需要人定(第 9 节):H1 默认策略改变后，3.5 会话里以前返回值的写法(尾随文本、单位数月份等)改为报
   `INCONSISTENT_BEHAVIOR_CROSS_VERSION`(这正是 Spark 的行为);H2 harness 按策略跑 SR;H3 撤改脚本命名;H4 第 28 批计划 P2
   (`timestamp_seconds` 等)不在本批。

## 1 Spark 源码要点 [代码]

两版 `DateTimeFormatterHelper.scala`、`TimestampFormatter.scala` 的逻辑相同，只有报错类不同(4.2 改成带错误类的异常)。

1. **模式改写** `convertIncompatiblePattern(pattern, isParsing)`:按单引号切段，只查引号外的段:周字母 `Y W w u e c` 报
   "All week-based patterns are unsupported since Spark 3.0, detected: c"(4.2:`INCONSISTENT_BEHAVIOR_CROSS_VERSION.DATETIME_WEEK_BASED_PATTERN`);
   `A B n N p`(解析时再加 `E F q Q`)报 "Illegal pattern character: c"(4.2:`INVALID_DATETIME_PATTERN.ILLEGAL_CHARACTER`);
   段里含 `GGGGG MMMMM LLLLL EEEEE QQQQQ qqqqq yyyyyyy` 报 "Too many pattern letters"(4.2:`INVALID_DATETIME_PATTERN.LENGTH`);
   没有 `G` 时所有 `y` 换成 `u`(预示年，支持负年)。
2. **编译** `DateTimeFormatterBuilder.appendPattern`(JDK):`[ ]` 可选段，`# { }` 保留字符，未知字母、各字母的个数上限(`d H h K k m s`
   最多 2,`D` 3,`a F` 1,`z` 4,`V` 必须 2,`O` 1 或 4,`X x Z` 5,`S` 9)。解析时 Spark 把每段 `S` 换成
   `appendFraction(NANO_OF_SECOND, 1, n)`(1..n 位小数);格式化时 `S` 是取前 n 位。
3. **模式报错的类**(`checkLegacyFormatter`,与策略无关，CORRECTED 也一样):新格式器建不起来时，若 SimpleDateFormat 接受同一模式，
   报 `INCONSISTENT_BEHAVIOR_CROSS_VERSION.DATETIME_PATTERN_RECOGNITION`;否则报原来的错(3.5 是 IllegalArgumentException 文本，
   4.2 对 JDK 的错报 `INVALID_DATETIME_PATTERN.WITH_SUGGESTION`)。常量模式在分析期就建，所以没有行也报。
4. **解析**:大小写不敏感、`ResolverStyle.STRICT`、整串必须用完("unparsed text found");固定宽度字段跟在可变宽度字段后面时预留宽度
   (相邻值解析,`yyyyMMdd`);`uuuu` 是 `EXCEEDS_PAD`(严格模式下不带符号只能 4 位);`yy` 基准 2000;缺日期取 1970-01-01、缺时间取 0
   (`toLocalDate/toLocalTime`,`h`/`K` 无 `a` 当上午，只有 `a=PM` 取 12 点);`DDD` 与 `MM-dd` 冲突、`HH` 与 `a` 冲突都不成立。
   墙上时间放进时区用 `ZonedDateTime.of`(间隙往后挪，重叠取较早偏移)。
5. **EXCEPTION**(`checkParsedDiff`):新解析器抛 `DateTimeException` 而 LEGACY(非宽松 SimpleDateFormat)能解析时报
   `INCONSISTENT_BEHAVIOR_CROSS_VERSION.PARSE_DATETIME_BY_NEW_PARSER`;这是 `SparkUpgradeException`,不被 `ToTimestamp.eval` 的
   解析错误分支吞掉，所以非 ANSI 与 `try_to_timestamp` 也报。新解析器成功时不比较(`S` 语义不同也不报)。
6. **ANSI**:`CANNOT_PARSE_TIMESTAMP`,后缀 3.5 是 `If necessary set "spark.sql.ansi.enabled" to "false"...`,4.2 是 ``Use `try_to_timestamp` ``
   (`to_date` 是 `try_to_date`)。
7. **两版差异**:除错误类外，`F` 跟 JDK 走:3.5(JDK 17)是月内对齐星期几(2024-02-29 为 1),4.2(JDK 21)是月内对齐周(5)[实测]。

## 2 实测矩阵

记号:35E = 3.5 默认(EXCEPTION,ANSI 关),35C/35L = 3.5 CORRECTED/LEGACY,35Ea = 3.5 EXCEPTION ANSI 开;42Ca = 4.2 默认
(CORRECTED,ANSI 开),42C/42E/42L 同理;SR = 方言现状(集群，第 26–28 批部署),会话 UTC。全部 [实测]。

### 2.1 解析(节选，完整 87+60 条在 scratchpad `matrix.txt`)

| 探针 | Spark 默认(35E / 42Ca) | Spark LEGACY | SR 现状 |
|---|---|---|---|
| K5 `to_timestamp('…12.1','…ss.SSSSSS')` | .1 | .001 | .001 |
| `'…12.123456'` 同模式 | .123456 | NULL | NULL |
| K3 `'…12.123UTC'`,`…SSSSSS[zzz]` | 10:11:12.123 | NULL | NULL |
| `[.SSSSSS]`、`[:ss.SSSSSS]` 缺省 | 有值 | NULL | NULL |
| K4 `"…12'12"`,`ss''SSSS` | .12 | .012 | .012 |
| `'2024-01-05 xx'`,`yyyy-MM-dd` | 35E: PARSE_DATETIME_BY_NEW_PARSER;42Ca: CANNOT_PARSE_TIMESTAMP;35C/42C: NULL | 2024-01-05 | 2024-01-05 |
| `'2024-1-5'`,`yyyy-MM-dd` | 同上 | 2024-01-05 | 2024-01-05 |
| `' 2024-01-05'`(前导空格) | 同上 | 2024-01-05 | 2024-01-05 |
| `try_to_timestamp('2024-01-05 xx',…)` | 35E/42E 报升级错;42Ca/C NULL | 有值 | 有值 |
| `'99-01-05'`,`yy-MM-dd` | 2099-01-05 | 1999-01-05 | 1999-01-05 |
| `'2024-01-05 25:00'`;`'… 10 PM'`,`HH a` | NULL;NULL(ANSI 都报错) | NULL;NULL(第 11 节补测) | NULL;10:00(LEGACY 解析器不校验时字段一致，第 11 节已修) |
| `'202401051011121234'`,`yyyyMMddHHmmssSSSS` | NULL | NULL | NULL |
| `'2024-01-05 111'`,`Hmm`;`'2024-01-05 1:11'`,`Hmm` | 01:11;NULL | — | 01:11;— |
| `xxx`、`VV`、`O`、`ZZZZ`、`ZZZZZ` 时区 | 有值 | 模式报错 | 模式报错 |
| `'…PST'`,`z`;`'… CST'`,`z`(=America/Chicago);`'China Standard Time'`,`zzzz` | 有值 | 有值 | 都是 NULL(现状只认会话时区的缩写与 tz 区域 id,LEGACY 下也是已知差异) |
| `to_date('2024-02-29 200','yyyy-MM-dd DDD')` | NULL | NULL | NULL |
| `'+10000-01-01'`;`'0000-01-01'` | 有值(+10000 年、0 年) | NULL | NULL |
| `'2024-01-05 Fri'`,`E` 解析;`w`;`YYYY`;`ddd`;`HHH`;`#` | DATETIME_PATTERN_RECOGNITION | 有值或 NULL | 有值或 NULL |
| `'… 1'`,`Q` 解析 | 3.5 `Illegal pattern character: Q`;4.2 ILLEGAL_CHARACTER | 报错 | 报错 |
| `unix_timestamp('…12.5','…ss.S')`;`('1969-12-31 23:59:59.5',…)` | 1704449472;0(向零截断) | 同 | 同 |

### 2.2 格式化(时间戳 2024-01-05 10:11:12.123456 / 2024-02-29 23:04:05.007)

| 模式 | Spark 默认 | Spark LEGACY = SR 现状 |
|---|---|---|
| `yyyy-MM-dd HH:mm:ss.SSSSSS` | …12.123456 | …12.000123 |
| `S\|SS\|SSS\|SSSSSSSSS` | 1\|12\|123\|123456000 | 123\|123\|123\|000000123 |
| `F`(2024-02-29) | 3.5: 1;4.2: 5 | 5 |
| `Q\|QQ\|QQQ\|QQQQ\|q\|qq` | 2\|02\|Q2\|2nd quarter\|2\|02 | 报错 |
| `GGGG` | Anno Domini | AD |
| `ZZZZ\|ZZZZZ`(UTC) | GMT\|Z | +0000\|+0000 |
| `X\|x\|O\|VV`(Shanghai) | +08\|+08\|GMT+8\|Asia/Shanghai | x/O/V 报错 |
| `[yyyy][-MM]`;`[`;`]` | 2024-02;空串;PATTERN_RECOGNITION | 原样输出括号 |
| `u`、`w`、`MMMMM`、`yyyyyyy`、`ddd`、`HHH`、`aa`、`hhh`、`EEEEEE`、`SSSSSSSSSS`、`#`、`{` | DATETIME_PATTERN_RECOGNITION | 有值 |
| `e`、`A`、`b`、`n`、`QQQQQ`、`V`、`OO` | 3.5 Java 文本;4.2 错误类 | 报错(文本不同) |
| `zzzz`(UTC) | Coordinated Universal Time | SR 打 `UTC`(已知差异) |

### 2.3 区域名(z / zzzz 解析，两版相同)

短名:`PST PDT MST MDT CST CDT EST EDT AKST AKDT HST JST KST IST CET CEST EET EEST WET WEST BST MSK AEST AEDT SGT HKT NZST NZDT
ACST AWST WIB ICT` 能解析;Java 的选择有怪处:`CST` 是 America/Chicago,`IST` 是 Europe/Dublin,`BST` 是 Pacific/Bougainville
(+11),`ACST` 是 America/Rio_Branco;`CTT`、`PHT` 不行。长名 20 个(`China Standard Time` 等)能解析。格式化 `z`/`zzzz` 在 20 个时区下
的输出见 `z35.tsv`,两版相同。`GMT+8` 只对 `O` 有效,`VV`/`z` 不行;`UTC+08:00` 对 `z` 有效;`asia/shanghai` 对 `VV` 有效。

### 2.4 新解析器的独立对照(scratchpad 驱动，非项目编译)

把第 2.1、2.2 节全部 191 条单行探针(解析 + 格式化)喂给新 `spark_datetime_formatter.cpp`,与 Spark CORRECTED(UTC)逐条比:
3.5 版 187/191 一致，4.2 版 186/191 一致;不一致的 4 条都是年份超出 1..9999(`+10000`、`0000`、`12024`、公元前 44 年,DATETIME
存不下，返回 NULL,已知差异),4.2 多出的 1 条是 SQL 字面量 `'…''T''HH'` 在 4.2 里 `''` 是转义引号、3.5 是相邻字符串拼接(与本批无关)。
Asia/Shanghai 会话(含夏令时间隙 1986-05-04 02:30、重叠 1986-09-14 01:30)54/57 一致，余下 3 条同为年份范围或 Python 打印年份的比较问题。

## 3 修法比较与推荐

| 方案 | 做法 | 能覆盖 | 不能覆盖 | 规模 |
|---|---|---|---|---|
| A FE 预转换模式串 | 分析期把 DateTimeFormatter 模式改写成等价的 SimpleDateFormat 模式，仍走现有 BE | 只有两边语义相同的字母(`yyyy MM dd HH mm ss E a D` 等) | `S` 小数(SimpleDateFormat 只有毫秒)、可选段、整串匹配、严格宽度与相邻值、`yy` 基准年、`x O VV Q`、`F`、EXCEPTION 的升级报错——正是 K3–K5 这些静默错值 | 小，但修不了问题本身 |
| B 新的 BE 实现(推荐) | 新文件按 JDK 的 builder/解析器语义写;FE 按会话策略传一个常量参数 | 全部 | 时区名只有常见的表、年份范围 | 中大(BE 约 1 500 行含注释，gtest 约 300 行) |
| C FE 常量求值 | 常量参数时在 FE 用 `java.time` 直接算 | 常量 | 列值 | 小，只能作补充 |

推荐 B。理由：问题都在逐行的解析/格式化语义上，只能在 BE 做;现有 BE 已有一套 SimpleDateFormat 实现，新实现另起文件，LEGACY 路径
与原生方言一行不改;FE 只多一个常量参数(不改函数名，按参数个数分派),视图按存下的策略回读，天然正确。C 可以以后作为分析期的模式
校验补充(常量模式的错误提前到分析期)，本批不做，BE 对常量模式在第一行之前就编译并报错，效果与 Spark 一致。

## 4 实现

### 4.1 契约

- 策略常量(TINYINT):1 CORRECTED,2 EXCEPTION,Spark 4.2 再加 4(用 4.2 的错误类与 JDK 21 的 `F`)。LEGACY 不传。
- 新签名(gensrc,函数 id 接在最大值 400212 之后):`spark_date_format(DATETIME, VARCHAR, TINYINT)` 400213、
  `spark_to_date/spark_to_timestamp/spark_unix_timestamp(VARCHAR, VARCHAR, TINYINT policy, TINYINT eval_mode)` 400214–400216、
  `spark_from_unixtime(BIGINT, VARCHAR, TINYINT)` 400217。eval_mode 仍是最后一个参数，现有的 `may_raise_error` 与
  `SparkRaisingFunctions` 读法不变。
- EXCEPTION 在任何 eval_mode 下都可能报错:BE `compute_may_raise_error` 与 FE `SparkRaisingFunctions.isExceptionPolicy` 同一规则
  (三个解析函数、4 个参数、第 3 个是常量且 `& 3 == 2`)。

### 4.2 改动明细

| 文件 | 改动 |
|---|---|
| 新 `be/src/exprs/spark_datetime_formatter.h/.cpp` | DateTimeFormatter 引擎：模式改写与检查(第 1 节 1、2 条)、编译(可选段、相邻值宽度)、格式化(全部字母，时区表)、解析(严格数值、文本、偏移、区域 id 与名称、可选段回滚)、STRICT 解析与 Spark 的缺省值、`ZonedDateTime.of` 规则;线程局部缓存(上一个模式、区域查找含失败) |
| `be/src/exprs/spark_date_functions.cpp` | 读策略参数、模式报错类(先试 LEGACY 编译)、ANSI 报错文本、EXCEPTION 的 LEGACY 复核、`dtf_parse_function`(三个解析函数)、`dtf_format_function`(date_format、from_unixtime);五个入口按参数个数分派到新路径，旧路径不动 |
| `be/src/exprs/spark_date_functions.h` | 注释:新签名与策略编码 |
| `be/src/exprs/spark_dialect_hooks.cpp` | `spark_pattern_policy_is_exception`:EXCEPTION 的调用 may raise |
| `be/src/exprs/CMakeLists.txt` | 加 `spark_datetime_formatter.cpp` |
| `be/test/exprs/spark_date_functions_test.cpp` | 新 `SparkDateTimeFormatterTest` 7 个用例(期望全部来自第 2 节实测，夹具时区 Asia/Shanghai 已换算) |
| `gensrc/script/spark_functions.py` | 400213–400217 |
| `fe/.../spark/function/SparkDateTimeFunctions.java` | `patternPolicy`、`parsingArgs`;date_format(非平凡模式)、from_unixtime(带格式)、to_date/try_to_date、to_timestamp/try_to_timestamp、unix_timestamp/to_unix_timestamp(带格式)加策略参数;可转成原生 `date_format` 的模式照旧(这些字母两种策略结果相同，已核对) |
| `fe/.../spark/function/SparkFunctionRewriter.java` | 4.2 `to_char(日期)` 的 `spark_date_format` 加策略参数 |
| `fe/.../spark/SparkDateTimeFolding.java` | 常量折叠接受策略参数(折叠的只有定宽 `yyyy MM dd HH mm ss`,两种策略结果相同) |
| `fe/.../spark/SparkRaisingFunctions.java` | `isExceptionPolicy`,两个 `raisesByItself` 调用 |
| `fe/.../spark/SparkSemantics.java` | `timeParserPolicy()` 的 javadoc |
| 新 `fe/src/test/.../spark/SparkB29DatetimePatternsTest.java` | 4 个方法(未编译、未运行) |
| `fe/src/test/.../spark/SparkDateTimeFormatAlignmentTest.java` | beforeClass 钉住 `spark_time_parser_policy='LEGACY'`(该类的期望文本都是 LEGACY 的 3 参数形式) |
| 新 `test/sql/test_spark_b29_datetime_patterns/T/...` | 3.5 默认、4.2 ANSI 默认、LEGACY 三段;R 由实施者录 |
| 新 `tools/spark-compat/diff/probes/b29_datetime_patterns.sql` | 18 条探针(见第 9 节 H2) |
| 新 `$PLAN/plan-audit/toggle-fixes-dt.py` | 撤改项 DT1–DT6 |
| `docs/en/sql-reference/Spark_sql_dialect.md` | 变量表两处、函数说明两处、`Spark date-pattern policy` 一节重写(对照表 + 剩余差异) |
| `docs/zh/sql-reference/Spark_sql_dialect.md` | 变量表一处 |

自查:Java 新增 import 只有 `SparkDateTimeFunctions` 的 `java.util.List`;行长不超过 120;`switch` 有 `default`;
`SparkRaisingFunctions` 的新集合用已导入的 `Set`。C++ 用现有风格，新文件 g++ `-Wall -Wextra -fsyntax-only` 无警告;
`spark_date_functions.cpp` 的接线未编译。

### 4.3 已知差异(写进文档)

年份超出 1..9999 为 NULL(Spark 有值);时区名只认第 2.3 节的表(另外认 tz 库的区域 id),`zzzz` 对表外时区打缩写;`v`、`g` 报错;
(一参 `unix_timestamp(string)` 原列为已知差异，已在第 10 节按策略处理);
`EST`/`MST`/`HST` 这类同时是 tz 区域 id 的短名按 tz 的固定偏移区，夏季与 Java 的(纽约等)可能差一小时 [推断]。

## 5 撤改项与先红测试(未实测)

`plan-audit/toggle-fixes-dt.py`(施工说明写的 `toggle-fixes-d.py` 已被 D 轮的 D1 占用，所以另起文件、项名 DT):逐项与全量
off→on 后 5 个源文件 sha256 不变 [实测]。

| 项 | 撤掉什么 | 应红的测试 |
|---|---|---|
| DT1 | FE 不传策略(一律 LEGACY) | `SparkB29DatetimePatternsTest` 的 testParsingTakesThePolicyBeforeTheEvalMode、testFormattingTakesThePolicy、testExceptionPolicyRaisesInEveryEvalMode |
| DT2 | BE 三个解析函数的 4 参数分派 | `SparkDateTimeFormatterTest` parsesTheFraction…、parsesStrictlyAndWholly、placesTheWallClock…、exceptionPolicy…、patternErrorsFollowSpark、invalidConstantPattern… |
| DT3 | BE date_format/from_unixtime 的 3 参数分派 | formatsLikeDateTimeFormatter、fromUnixtimeFormatsTheInstant、patternErrorsFollowSpark |
| DT4 | EXCEPTION 的 LEGACY 复核 | exceptionPolicyRaisesWhenOnlyTheLegacyParserAccepts |
| DT5 | EXCEPTION 的 may raise(FE + BE) | testExceptionPolicyRaisesInEveryEvalMode(BE 一半没有单测) |
| DT6 | 折叠接受策略参数 | testConstantsStillFoldUnderEveryPolicy,以及默认策略下的 `SparkDateTimeFoldingTest` |

先红：在现有代码上，新 gtest 全部因"requires 2 or 3 arguments"类的错误失败(没有 4 参数形式),新 FE 单测因没有策略参数失败;
期望值来自第 2 节 Spark 实测，第 2.4 节的驱动已用同样的输入验证过新引擎。

## 6 复核以往期望(施工说明第 2 节第 4 条)

由只读调查代理检索，审计代理抽查。

| 来源 | 范围 | 涉及日期模式(A 解析/F 格式化)或 INSERT 赋值(I) | 结论 |
|---|---|---|---|
| test/sql 第 13–28 批 T 注释 | 16 个目录 | A 0;F 1(b13 `to_json` 的 `timestampFormat` 选项，方言拒绝选项，与策略无关);I 2(b22:127 显式 CAST 到 DOUBLE 列;b26:36 解析期语法错) | 不受影响 |
| test/sql 第 13 批以前 | b7–b11、ansi_* 等 | A/F 0;INSERT 均为同类型或字符串进字符串列(如 r5a 的 `'7'` 进 STRING 列 s) | 不受影响 |
| harness 探针 b13–b28 | b15/b16/b18/b21/b22/b24/b26/b28、p0 | 无日期模式、无 INSERT | 不受影响 |
| harness 的日期探针 datetime.sql、date_format_matrix、date_parse_matrix 等 | 约 400 条 | 有 | harness 不受本机配置影响：3.5 用 maven classpath 直接起 `SparkSession`(`run.py` 637–647 行，不带 SPARK_HOME/SPARK_CONF_DIR),`SparkDiff.java` 276–290 行显式设 ansi、timeParserPolicy、时区;4.2 的 `conf/` 只有模板;spark-defaults.conf 只被 spark-submit 脚本读取。SR 侧 `preconnect_for` 固定 `spark_time_parser_policy='LEGACY'`,所以本批后这些探针与 allowlist 不变 |
| audit-b22/b24/b26/b27(spark-sql CLI,读到了 LEGACY 配置) | 数组集合、size、分页、子句参数 | 结论里没有日期模式或 INSERT 赋值 | 不受影响;b27 的回放期望来自 Spark 仓库的黄金文件，不是本机配置 |
| audit-b28 | K1–K5、P1/P2 | 已显式设 EXCEPTION 重跑 | 本批第 2 节再测一致 |
| audit-b13/b14/b16 的 evidence `*-LEGACY.txt` | harness 输出 | 有意的 LEGACY 对照 | 不受影响 |
| 文档 | en 第 28、247、280、294–308、325 行附近;zh 第 117 行 | 写着"方言按 LEGACY""EXCEPTION 按 CORRECTED" | 已改 |
| FE 单测 | `SparkDateTimeFormatAlignmentTest` | 期望文本是 LEGACY 的 3 参数形式 | 已钉住 LEGACY;其他类只用 contains 或显式 2 参数调用，不受影响 |

受影响条数：以往期望值 0 条;文档 5 处、FE 单测 1 处已随本批改。INSERT 赋值：以往没有依赖本机 `storeAssignmentPolicy=LEGACY` 的
期望，本批的 Spark 实测都显式设了 ANSI。

## 7 实施者清单(构建名 b29fix)

**前置:** 需求负责人把本批 diff 移到 port41,`cycle.sh` 支持 DT 项(`toggle-fixes-dt.py`)。

```bash
./cycle/cycle.sh sync
./cycle/cycle.sh sync --check
# 期望:SYNC OK。be/ 7 个(spark_datetime_formatter.h/.cpp(新)、spark_date_functions.cpp/.h、spark_dialect_hooks.cpp、
#   CMakeLists.txt、spark_date_functions_test.cpp)、gensrc 1 个、fe/ 7 个(SparkDateTimeFunctions、SparkFunctionRewriter、
#   SparkDateTimeFolding、SparkRaisingFunctions、SparkSemantics、SparkB29DatetimePatternsTest(新)、SparkDateTimeFormatAlignmentTest)

./cycle/cycle.sh fe-ut "SparkB29DatetimePatternsTest,SparkDateTimeFormatAlignmentTest,SparkDateTimeFoldingTest,SparkFunctionTest,SparkTryFunctionVersionTest,SparkVersion42PlanTest,SparkVersion42ParserTest,SparkFunctionDispositionTest,SparkFunctionAlignmentTest,SparkStatisticsEquivalentsTest,SparkOutputColumnNameTest,SparkRaisingFunctionsTest,SparkDialectHooksGateTest,SparkAnsiViewFreezeTest,SparkConstantFoldingTest" b29-fe-green
# 期望：全部通过。不存在的类名从列表里去掉，不要替换
# STOP:编译失败(贴前 30 行);任何失败(尤其计划文本里 spark_to_date/spark_to_timestamp/spark_date_format 的参数个数)

./cycle/cycle.sh be-ut "SparkDateFunctionsTest.*:SparkDateTimeFormatterTest.*"
# 期望:SparkDateFunctionsTest.* 与 SparkDateTimeFormatterTest.* 全部通过
# STOP:编译失败;SparkDateTimeFormatterTest 任一失败(贴断言，不要改期望——期望是 Spark 实测，先回报)

for i in DT1 DT2 DT3 DT4 DT5 DT6; do ./cycle/cycle.sh revert <对应测试> $i; done
# 期望：每项 RED,失败的正是第 5 节表里的方法

./cycle/cycle.sh checkstyle      # 期望 rc=0
./cycle/cycle.sh build b29fix    # 期望 fe-core 与 be 有变化
```

部署(人定默认放行):`./cycle/cycle.sh deploy b29fix`、`./cycle/cycle.sh status`(sha 一致、进程启动时间晚于制品)。部署后:

```bash
./cycle/cycle.sh sql sql/test_spark_b29_datetime_patterns    # 录 R,逐条对照 T 注释(Spark 打印 .1,SR 打印 .100000)
# harness(第 10.2 节改造后，SR 侧按策略各跑一次):见第 10.3 节的步骤与 allowlist 重整
# 回放子集(audit-b27 2.2 节命令):date/timestamp/datetime-parsing* 相关文件的一致条数应上升，其余不下降
```

## 8 拆分提交建议

1. `[Feature] Spark dialect: date patterns follow Spark's default time parser policy (DateTimeFormatter) in the backend`:
   BE 全部(新文件、接线、hooks、CMake、gtest)与 gensrc。
2. `[Feature] Spark dialect: pass the time parser policy to the date pattern functions`:FE 五个源文件与两个测试类。
3. `[Test] Spark dialect: batch 29 date patterns`:test/sql、探针。
4. `[Doc] Spark dialect: date-pattern policies`:en/zh 文档。
5. `[Tool] Spark dialect: batch 29 revert items`:`toggle-fixes-dt.py`、`cycle.sh` 的 DT 支持、本文件。

## 9 计划与需要人定

### 9.1 计划(本批没做的)

| 编号 | 内容 | 分级 | 规模 |
|---|---|---|---|
| P2 | 第 28 批计划 P2:`timestamp_seconds/millis/micros`、`to_timestamp(数值)`(BE `spark_micros_to_timestamp`) | 静默错值 | 中 |
| P1c | 分析期用 `java.time` 校验常量模式(报错提前到分析期，EXPLAIN 也报) | 报错时机 | 小 |
| P1d | 时区名表扩充(Java 的全部短名/长名)，或接受现表 | 少见 | 中 |

### 9.2 需要人定

- **H1(行为变更)**:默认策略改为 Spark 的默认后,3.5 会话里 `to_timestamp('2024-01-05 xx', 'yyyy-MM-dd')`、`to_date('2024-1-5',
  'yyyy-MM-dd')`、前导空格、`'yyyy-MM-dd E'` 解析模式等以前返回值的写法会报 `INCONSISTENT_BEHAVIOR_CROSS_VERSION`(Spark 3.5 默认就
  这样报);4.2 会话里这些返回 NULL(ANSI 下报 `CANNOT_PARSE_TIMESTAMP`)。需要旧行为的会话可 `SET spark.sql.legacy.timeParserPolicy
  = LEGACY`。按 Spark 默认上线，还是方言默认仍取 LEGACY、只在显式设置时用新解析器?推荐前者(本批题目即"按 Spark 默认解析")。
- **H2**:是否把 harness 按策略跑 SR 排进门禁前(第 29 批门禁的 harness 四组目前看不到 CORRECTED 下的新代码)。推荐做，工具小改。
- **H3**:撤改脚本命名用 `toggle-fixes-dt.py`(DT1–DT6)还是并入 `toggle-fixes-d.py`(会与 D 轮的 D1 混在"全部"里)。推荐前者。
- **H4**:P2(`timestamp_seconds` 等)是否进本里程碑。

## 10 人定(2026-12-17)与追加改动

### 10.1 人定

- H1:按 Spark 默认上线(3.5 EXCEPTION、4.2 CORRECTED);要旧行为的会话显式 `SET spark.sql.legacy.timeParserPolicy=LEGACY`,文档写明，
  en/zh 同步(已写:en `Spark date-pattern policy` 一节，zh"可接受的语义差异"新增"日期模式策略"一条)。
- H2:门禁前改 harness(第 10.2 节)。
- H3:接受 `toggle-fixes-dt.py`,`cycle.sh` 由需求负责人接。
- H4:P2(`timestamp_seconds/millis/micros`、`to_timestamp(数值)`)发布后做，写进已知差异(en 原有的 `timestamp_seconds` 负数一条扩成
  小数、`to_timestamp(数值)`、溢出、`timestamp_millis/micros`;zh 新增同一条)。

### 10.2 harness 改造(`tools/spark-compat/diff/run.py`,未连本机 Spark 与集群运行)

- `preconnect_for(version, ansi, policy)`:会话里 `SET spark_time_parser_policy='<policy>'`(原来固定 LEGACY);`StarRocks` 带 `policy`。
- `main`:SR 侧按 `--policies` 每个策略各跑一次，结果 `SrResultsByPolicy`;Spark 的 `<policy>` 运行与 SR 同策略的运行比对
  (`build_report`、`--strict`、`--update-allowlist` 的 `sr_expected` 都按策略取)。结果文件:LEGACY 仍是 `starrocks[_4.2][_ansi].jsonl`,
  其他策略 `starrocks_CORRECTED[_4.2][_ansi].jsonl`。schema 检查与 `--strict` 的类型探测只在第一个策略下跑一次(类型与策略无关)。
- 只重跑可能依赖策略的探针:`POLICY_DEPENDENT`(SQL 或组名里有 date_format、from_unixtime、to_date、to_timestamp、try_to_*、
  unix_timestamp、to_unix_timestamp、to_char、to_varchar 或两个日期矩阵组),共 416/3094 条，其余直接沿用第一个策略的结果。
  **运行时间**:Spark 侧不变;SR 侧多跑 416 条，约 +13%(原来两策略全量约 1.5 分钟，主要是 Spark 侧，整体增加在半分钟以内 [推断])。
- `default_side`:CORRECTED 下的差异一律算 SR 侧(原来日期三组记在 `spark` 侧)。allowlist 的 `policy` 列语义不变——仍是"这一策略下
  Spark 与 SR 的比较",只是 SR 也换成同策略的结果。
- 新开关 `--prune-allowlist`:删除本次运行报告为 stale、且在本次运行涵盖的每个策略下都 stale、没有被任何比较用到的条目(`report
  ["stale_entries"]`,`prune_allowlist` 逐行删除、其他行原样保留并打印删掉的键);drift 条目不删不改，照旧要人工决定。
- `test_allowlist.py` 新增 `PolicyRunTest` 6 个用例(按策略比对、CORRECTED 差异归 SR 侧、文件名、前导 SET、`POLICY_DEPENDENT`、
  prune 只删全策略 stale);本机 `python3 -m unittest test_allowlist` 44 个通过 [实测](纯函数测试，不连 Spark/集群)。README 同步。
- 探针 `b29_datetime_patterns.sql` 头注释改为两策略都应通过，并加 `b29_unix_default`(一参 unix_timestamp 的尾随文本)。

预期的 allowlist 变化(由实施者在 b29fix 上跑出，**不手删**):
- `policy=CORRECTED, side=spark` 的条目共 798 条(3.5 ansi 关/开 200/197,4.2 205/196,按 csv 解析计数)(理由"StarRocks implements LEGACY date-pattern
  semantics…")变 stale,由 `--prune-allowlist` 删除。
- `CORRECTED, side=sr` 的条目共 251 条(3.5 74/50,4.2 73/54;多数与日期无关，值不变就继续生效)中的日期条目(主要是 LEGACY 下也有的日历/时区名差异):SR 值变了的会报 drift(人工删除后按新值重录，
  属"新增"),值没变的继续生效。
- 应当只删除;若 `--update-allowlist` 写出新的 TODO 行，只可能是第 4.3 节的已知差异(年份超范围、表外时区名、`v`/`g`、
  1582 年前的日历差异在 CORRECTED 下仍在 SR 侧),须逐条贴出给需求负责人。

### 10.3 一参 `unix_timestamp(string)`(已按策略处理)

Spark 的 `unix_timestamp(s)` 就是 `unix_timestamp(s, 'yyyy-MM-dd HH:mm:ss')`(`UnixTimestamp(child, Literal(defaultPattern))`),所以
`SparkFunctionRewriter.rewriteUnixTimestamp` 在非 LEGACY 时改写成 4 参数形式 `spark_unix_timestamp(s, 'yyyy-MM-dd HH:mm:ss', policy,
eval_mode)`,用现有的 BE 新签名，BE 不改;LEGACY 仍是 `(s, eval_mode)`;DATE/DATETIME 参数不变。Spark 实测:3.5 默认
`unix_timestamp('2024-1-5 10:11:12')`、`('… xx')` 报 PARSE_DATETIME_BY_NEW_PARSER,4.2 为 NULL / ANSI 报 CANNOT_PARSE_TIMESTAMP(第 2 节
q34、q35)。新增 FE 单测 `testOneArgumentUnixTimestampOfAStringFollowsThePolicy`(DT1 撤改时变红),T 文件加两条。

### 10.4 实施者清单追加(接第 7 节，部署 b29fix 之后)

```bash
# 0. harness 的纯函数单测(不连任何服务)
cd tools/spark-compat/diff && python3 -m unittest test_allowlist      # 期望 44 个通过

# 1. 四组全量，先只看结果，不改 allowlist
python3 run.py --sr-host <FE> --sr-port 9030                                    # 3.5 ansi=false
python3 run.py --sr-host <FE> --sr-port 9030 --ansi true
python3 run.py --sr-host <FE> --sr-port 9030 --spark-version 4.2
python3 run.py --sr-host <FE> --sr-port 9030 --spark-version 4.2 --ansi true
# 期望:LEGACY 与 b28fix 相同;CORRECTED 下的失败只有 side=stale(旧的 spark 侧日期条目)、side=allowlist(drift)、
#   以及少量 side=sr 的新差异。STOP:LEGACY 出现任何新失败;CORRECTED 出现 harness 侧失败

# 2. allowlist 重整(四组各一次，同样的参数加两个开关)
python3 run.py ... --prune-allowlist --update-allowlist
# 期望:prune 只删除(日志列出删掉的键);update 追加的 TODO 行与 drift 条目全部贴给需求负责人，不要自行写理由
# 3. 重整后四组全量各再跑一次，期望 RESULT: PASS(TODO 行经需求负责人填写理由后)
```

## 11 b29fix 录制停下的两处(2026-12-17 20:17,progress-b29.md)

### 11.1 `to_timestamp('2024-01-05 10 PM', 'yyyy-MM-dd HH a')` 在 3.5 EXCEPTION 下报升级错

**定性：BE 缺陷，不是 T 期望错。** T 与第 2.1 节的 Spark 默认列(NULL)是对的;错在 SR 的 LEGACY 解析器(`resolve_civil_fields`)
不校验时字段是否一致，把 `10 PM` 配 `HH` 解析成 10:00,EXCEPTION 复核据此判"只有旧解析器能解析"而报错。同一缺陷也让 LEGACY
策略本身返回 10:00(Spark LEGACY 是 NULL)。另查出新引擎一处同类缺陷:`HH` 与 `hh` 不一致时(`'10 11'`,`'HH hh'`)没有按
`Parsed.crossCheck` 判失败。

Spark 源码 [代码，3.5.2 的 spark-catalyst 反编译 + 4.2 源码]:

- `to_timestamp`(`GetTimestamp`)、`to_date`(`ParseToDate` 改写为 `Cast(GetTimestamp(...))`)、`unix_timestamp` /
  `to_unix_timestamp`(`UnixTime` → `ToTimestamp`)都经 `TimestampFormatterHelper.getFormatter` 调
  `TimestampFormatter(fmt, zoneId, LegacyDateFormats.SIMPLE_DATE_FORMAT, isParsing = true)`。
- `Iso8601TimestampFormatter.parse` 失败时走 `checkParsedDiff(s, legacyFormatter.parse)`;`getLegacyFormatter` 对
  `SIMPLE_DATE_FORMAT` 给 `LegacySimpleTimestampFormatter(pattern, zoneId, locale, lenient = false)`,即**不宽松的
  `SimpleDateFormat`**(`FAST_DATE_FORMAT` / `LegacyFastTimestampFormatter` 只用于 CSV/JSON,`LENIENT_SIMPLE_DATE_FORMAT` 是其他
  默认入口)。`sdf.parse(s)` 忽略尾随文本，但不宽松的 `GregorianCalendar` 在计算时间后核对每个已设字段:`HOUR_OF_DAY=10` 与
  `AM_PM=PM` 不一致就抛 `IllegalArgumentException`,旧解析器也失败，于是 EXCEPTION 不报升级错，按非 ANSI 返回 NULL。
- BE 的 EXCEPTION 复核 `dtf_check_legacy` 用的正是方言原有的 LEGACY 解析器 `parse_datetime`(按不宽松 `SimpleDateFormat`
  写),选对了解析器;缺的是它的 `resolve_civil_fields` 没做上面这条时字段核对，所以复核过宽。

实测 [实测，本机 Java `SparkSession`,UTC,非 ANSI,逐个表达式单独跑]:

| 表达式 | 3.5 EXCEPTION | 3.5 LEGACY | 3.5 CORRECTED | 4.2 CORRECTED | b29fix(集群)LEGACY / EXCEPTION |
|---|---|---|---|---|---|
| `to_timestamp('2024-01-05 25:00','yyyy-MM-dd HH:mm')` | NULL | NULL | NULL | — | NULL / NULL |
| `to_timestamp('2024-01-05 10 PM','yyyy-MM-dd HH a')` | NULL | NULL | NULL | NULL | 10:00 / 升级错 |
| `to_date('2024-02-29 200','yyyy-MM-dd DDD')` | NULL | NULL | NULL | — | NULL / NULL |
| `to_date('2024-366','yyyy-DDD')` | 2024-12-31 | 同 | 同 | — | 同 |
| `to_date('2023-366','yyyy-DDD')` | NULL | NULL | NULL | — | NULL / NULL |
| `to_date('060','DDD')` | 1970-03-01 | 同 | 同 | — | 同 |
| `'13 AM'`、`'00 PM'`、`'12 AM'`,`HH a`;`'PM 2024-01-05 10'`,`a yyyy-MM-dd HH` | NULL | NULL | NULL | NULL | 13:00/00:00/12:00/10:00 / 升级错 |
| `'24 PM'`、`'10 PM'`,`kk a` | NULL | NULL | NULL | NULL | 00:00/10:00 / 升级错 |
| `'10 11'`,`HH hh`;`'11 10'`,`hh HH` | NULL | NULL | NULL | NULL | 10:00 / **10:00**(新引擎也接受) |
| `'10 10 PM'`,`HH hh a` | NULL | NULL | NULL | NULL | 10:00 / 升级错 |
| `'13 PM'`、`'12 PM'`、`'00 AM'`,`HH a`;`'24 AM'`、`'22 PM'`,`kk a`;`'22 10'`,`HH hh`;`'22 10 PM'`,`HH hh a`;`'10 PM'`,`KK a` | 有值(13/12/0/0/22/22/22/22 时) | 同 | 同 | 同 | 同 |
| `to_date` / `unix_timestamp` / `to_unix_timestamp` / `try_to_timestamp` 配 `'10 PM'`,`HH a` | NULL | NULL | NULL | — | 有值 / 升级错 |
| `'2024-01-05 24:00'`、`'10:61'`、`'2024-02-30'`、`'2024-13-05'`,一参 `unix_timestamp('2024-01-05 25:00:00')` | NULL | NULL | NULL | — | NULL / NULL |

4.2 ANSI 下冲突报 `CANNOT_PARSE_TIMESTAMP`(Spark 文本 `Conflict found: Field AmPmOfDay 0 differs from AmPmOfDay 1 derived
from 10:00`)。同批顺带看到、与本问题无关的 LEGACY 旧差异：`G` 配 `BC`(Spark 有值，年份在支持范围外，SR NULL)、`'… 2024'` 配
`yyyy-MM-dd Y`(Spark 2023-12-31,SR 2024-01-05),都不在本批范围，记为后续。

修法(都在 BE,不碰 FE):

1. `be/src/exprs/spark_date_functions.cpp` `resolve_civil_fields`:有 `H` 或 `k` 时，`a` 必须等于"时 ≥ 12",`h` 必须在 1..12
   且 `h % 12` 等于时 `% 12`,`K` 必须在 0..11 且等于时 `% 12`,否则解析失败。影响 LEGACY 策略的结果(与 Spark LEGACY 对齐)和
   EXCEPTION 复核(DT4 的范围)。新撤改项 **DT7**。
2. `be/src/exprs/spark_datetime_formatter.cpp` 时间解析：有时(`H`/`k`)而无 `a` 时，`h`/`K` 给出的 am/pm 内的时必须等于
   时 `% 12`。新撤改项 **DT8**。scratchpad 独立驱动 [实测]:修前 `'10 11'`,`HH hh` 得 10:00,修后 NULL;`'22 10'`、
   `'22 10 PM'` 得 22:00;第 2.4 节的 191 条探针输出逐行不变(3.5 与 4.2 两套)。
3. gtest(未编译):新 `SparkDateFunctionsTest.legacyParsingRejectsConflictingHourFields`(LEGACY,10 条冲突 NULL + 8 条一致有值);
   `SparkDateTimeFormatterTest.parsesStrictlyAndWholly` 加 4 条 `HH hh`;`exceptionPolicyRaisesWhenOnlyTheLegacyParserAccepts`
   加 EXCEPTION 下冲突与 `25:00` 为 NULL(`to_timestamp`/`to_date`/`unix_timestamp`)。期望全部来自上表 Spark 实测。
4. `plan-audit/toggle-fixes-dt.py` 加 DT7、DT8;off→on 后两个源文件 sha256 不变 [实测]。

### 11.2 三条 `select unix_timestamp...` 没有录到结果

`test/lib/sr_sql_lib.py` 用 `re.search(c, sql)` 对照 `test/lib/skip.py` 的 `skip_res_cmd`,其中 `"select unix_timestamp"`
命中就跳过记录与核对。不改 `skip.py`,把 T 的三条改成 `select cast(unix_timestamp(...) as bigint)`(第一条只包第一列;
`cast` 不改变值，报错也照样报)。已用 `skip_res_cmd` 逐行检查新 T,无一命中 [实测];三条改写后的 Spark 结果与原注释一致
(1704449472 -1 0;3.5 EXCEPTION 升级错;4.2 ANSI `CANNOT_PARSE_TIMESTAMP ... unparsed text found at index 19`)[实测]。

### 11.3 改动的文件(port41,未编译、未提交)

- BE:`be/src/exprs/spark_date_functions.cpp`、`be/src/exprs/spark_datetime_formatter.cpp`、`be/test/exprs/spark_date_functions_test.cpp`
- test/sql:`test/sql/test_spark_b29_datetime_patterns/T/test_spark_b29_datetime_patterns`。改了 3.5 STRICT 一行的注释，加了
  时字段一致性一行(3.5 EXCEPTION 段)和 LEGACY 段一行，三条 `unix_timestamp` 加 `cast`。R 需要重录
- 探针:`tools/spark-compat/diff/probes/b29_datetime_patterns.sql` 加 `b29_hour_conflict`、`b29_hour_agree`
- `plan-audit/toggle-fixes-dt.py`(DT7、DT8)、本文件

### 11.4 实施者重跑(接 b29fix 的 sql-record 停点)

```bash
./cycle/cycle.sh sync && ./cycle/cycle.sh sync --check      # 期望 SYNC OK(be 3 个文件、toggle-fixes-dt.py)
./cycle/cycle.sh be-ut "SparkDateFunctionsTest.*:SparkDateTimeFormatterTest.*"     # 期望全部通过
./cycle/cycle.sh revert-be "SparkDateFunctionsTest.legacyParsingRejectsConflictingHourFields:SparkDateTimeFormatterTest.exceptionPolicyRaisesWhenOnlyTheLegacyParserAccepts" DT7
./cycle/cycle.sh revert-be "SparkDateTimeFormatterTest.parsesStrictlyAndWholly:SparkDateTimeFormatterTest.exceptionPolicyRaisesWhenOnlyTheLegacyParserAccepts" DT8
# 期望：两项各 RED,失败的是列出的方法
./cycle/cycle.sh build b29fix && ./cycle/cycle.sh deploy b29fix && ./cycle/cycle.sh status   # 期望只有 be 变化
./cycle/cycle.sh sql sql/test_spark_b29_datetime_patterns    # 重录 R,逐条对照 T 注释;三条 unix_timestamp 应有结果
# 然后按第 10.4 节继续 harness(新探针 b29_hour_conflict / b29_hour_agree 在四组下都应一致)
```

FE 未改，不必重跑 FE 单测与 DT1/DT5/DT6。


## 12 allowlist 重整的审查(2026-12-18,progress-b29.md 22:52 STOP)

材料:port41 的 `tools/spark-compat/diff/allowlist.csv` 工作区改动(重整后 846 删 / 166 增)、`results/` 下四组结果(构建 b29fix2,
含第 11 节的时字段修复)。下面的核对脚本都读这些结果文件，没有重跑 harness [实测，离线]。

### 12.1 删除的 846 条:全部成立

- 每条都被 harness 判为 stale,逐条按原因分:两边都报错 658 条(642 条两边都是
  `INCONSISTENT_BEHAVIOR_CROSS_VERSION.DATETIME_PATTERN_RECOGNITION`,8 条都是 `CANNOT_PARSE_TIMESTAMP`,8 条都是
  `DATATYPE_MISMATCH.CAST_WITH_FUNC_SUGGESTION`);两边相等 182 条(其中 38 条只是打印差 `.000000`,harness 规范化后相等);
  差异换到 sr 侧 6 条(`dt_unix_timestamp_1` 4 条、`i2_review_date_year_zero` 2 条，原 side=spark,本批起 SR 按策略跑，差异
  归到 sr 侧，已另加 sr 行，见 12.2)。
- 按 (策略, 侧, ansi) 分:CORRECTED/spark 768(ansi 关 393、开 375),CORRECTED/sr 74(关 32、开 42),LEGACY/spark 4。
- 按探针前缀:`fmt_` 406、`parse_` 378、`dt_` 24、`pre1582_` 12、`dtf_` 8、`ycount_` 8、`v42_` 8、`i2_` 2。四组各删 213 / 212 / 211 / 210。
- 不是日期模式的只有 `v42_date_int`、`v42_date_int_all_widths`(ansi=true,两策略两版本，共 8 条，原因"phase2-later: Spark ANSI
  raises CAST_OVERFLOW..."):现在两边都报 `DATATYPE_MISMATCH.CAST_WITH_FUNC_SUGGESTION`,是早先批次已对齐的 ANSI 下 DATE 转数值
  (文档"`CAST` of a `DATE` ... to a number")。这批是那次之后第一次跑 ansi=true 才被发现过期，删除正确。LEGACY 下没有删任何
  日期条目。

### 12.2 新增的 166 条 TODO

说明:HEAD 的 allowlist 有 ansi=true 行(653 条),但第 15 批以后新加的探针组(b15、b18、b22、p0、p1、matrix_edges 的部分)只录过
ansi=false 行。这些 TODO 是 ansi=true 下早已存在的差异第一次被记下，与本批改动无关。

| 类别 | 条数 | 处理 |
|---|---|---|
| ansi=true 的 Spark 与 SR 结果都与同探针 ansi=false 逐字相同，且 HEAD 有 ansi=false 行(b15_mfe_*、b18_nan_*、b18_gl_zero_*、b18_rej_bool_pos、b18_cast_ts_*、b18_fl_neg_zero、b18_extract_dow、b18_datepart_types、b22_nested、me_date_max_add_*、me_d38_*、p0_*、p1_*) | 124 | 同源，沿用 ansi=false 行的 reason,加"(ansi=true,同 ansi=false)" |
| `dt_unix_timestamp_1` CORRECTED/sr(3.5/4.2 × ansi 关/开) | 4 | 只差 id 22(0999-02-09,1582 年前 LMT 偏移的一秒)。与 LEGACY/sr 行同源，不是日期模式问题(这个探针是 `unix_timestamp(DATETIME 列)`),reason 沿用 LEGACY 行并注明 CORRECTED 下改归 sr 侧;ansi=true 两条加同样的注 |
| `i2_review_date_year_zero` CORRECTED/sr,ansi=false | 2 | Spark CORRECTED 得 `0000-01-05`(0 年),SR DATE 只到 1..9999,为 NULL:即第 4.3 节"年份超出 1..9999 为 NULL",已知差异 |
| **缺陷**:`me_str_{nan,neginf,negzero,posinf}_div_{col,const}`,ansi=true,两策略两版本 | 32 | 不写进 allowlist,见 12.4 |
| **缺陷**:`b18_fl_const`,ansi=true,两策略两版本 | 4 | 不写进 allowlist,见 12.4 |

### 12.3 漂移

- `v42_date_minus_date_interval`、`v42_timestamp_minus_timestamp_interval`、`v42_date_minus_timestamp_interval`(3.5、4.2),
  以及 `v42_date_plus_null`(4.2):报错文本里的表达式多了括号(`('2026-11-12' - '2026-11-01')`)。来源是第 23 批
  `0853e8b2769 [BugFix] Read Spark dialect views back with the Spark parser (FE)` 新增的 `SparkErrorText`。见 audit-b23 N6:
  报错列名按 Spark `toPrettySQL` 打印，二元运算与比较加括号;`SparkFunctionRewriter.sqlOf` 改用了它。这是有意的改动。
  28 行(4 组 × 两策略)的 `sr_expected` 已按本次结果更新，reason 不变。
- `i2_review_date_year_zero` ansi=true CORRECTED(3.5、4.2):漂移的是 **SR 侧**,不是 Spark 报错。Spark 在 ANSI 下也返回
  `0000-01-05`;旧 `sr_expected` 是改动前 SR 的 `CANNOT_PARSE_TIMESTAMP Unparseable date`(LEGACY 解析器拒绝 0 年)。现在新解析器
  能解析 0 年，只是超出 DATE 范围，按第 4.3 节给 NULL(ANSI 下也一样，`dtf_parse_function` 的 out_of_range 不报错)。仍是同一个
  已知差异(Spark 有值，SR 没有能表示它的值),`sr_expected` 改为 `[[null]]`,reason 按第 4.3 节重写。

改后用本次四组结果离线复核:allowlist 每一行的 `spark_expected`/`sr_expected` 与实际一致(漂移 0)。四组结果里 side 为
spark/sr 的差异，除 12.4 的 36 条外都有 allowlist 行覆盖。全文件已无 `TODO`。`test_allowlist` 44 个通过。

### 12.4 缺陷(没有写进 allowlist,交需求负责人)

1. **ANSI 下 `STRING / 数值` 的隐式转换**(`me_str_*_div_*`,3.5 与 4.2 相同):Spark ANSI 把字符串一侧转成 BIGINT,与
   `+ - * %` 相同。SR 对 `+ - * %` 也转 BIGINT(本次结果中 `me_str_negzero_{add,sub,mul,mod}` 两边都报 `CAST_INVALID_INPUT`),
   唯独 `/` 转成 DOUBLE。实测 [实测，本机 Spark 3.5.2/4.2.0 ANSI 与 b29fix2 集群]:
   - `select '1.5' / 2`:Spark 报 `[CAST_INVALID_INPUT] ... cannot be cast to "BIGINT"`,SR 得 0.75;
   - `'-0.0' / 2`、`'NaN' / 2`:Spark 报错，SR 得 -0 / nan;
   - `'abc' / 2`:两边都报错，但 SR 的文本是转 "DOUBLE";
   - `'3' / 2` 两边都是 1.5(DOUBLE)。
   与第 29 批无关(既有问题，第一次在 ansi=true 下被比出来)。
2. **FLOAT 常量拓宽为 DOUBLE 时没有按 FLOAT 精度取值**(`b18_fl_const` 第 4 列):`cast(0.1 as float) * 3` 在 ANSI 下是 DOUBLE 运算，
   Spark 得 0.30000000447034836,SR 得 0.30000000000000004。根因是常量路径:SR 的 `cast(cast(0.1 as float) as double)` 得 `0.1`
   (Spark 0.10000000149011612),ANSI 开、关都一样;同样的计算走 FLOAT 列(临时库 `b29tmp_fl`,已删并复核)时两边一致
   (`f*3` = 0.30000000447034836,`cast(f as double)` = 0.10000000149011612)。ansi=false 的 `b18_fl_const` 结果是 FLOAT,打印掩盖了
   这个差异，但 `cast(cast(0.1 as float) as double)` 在 ansi=false 下同样不一致。与第 29 批无关。

所以复核四组全量时,ansi=true 两组各有这 9 个探针 × 2 策略 = 18 条 side=spark/sr 失败(不是漂移);ansi=false 两组应 PASS。
需求负责人可以选择两条路:先修这两个缺陷;或者人决定暂时接受，那样就补上这 36 行，但必须写明"缺陷，待修"。

## 13 §12.4 两个缺陷的修复(2026-12-18,人定发布前修，并入第 29 批)

材料:本机 Spark 3.5.2 / 4.2.0(B29Probe,UTC,显式设 ansi、timeParserPolicy、storeAssignmentPolicy);SR 侧是 200.100.152.126
集群(b29fix2)。临时库 `b29tmp_tc`、`b29tmp_fl` 用完都已 `drop database ... force`,`show databases like 'b29%'` 为空。
两处都是 FE 改动，没有 BE 改动。FE 未编译，单测由实施会话跑。

### 13.1 ANSI 下字符串参与 `/` 的提升，以及 `try_` 算术

**实测 [实测，两版相同]**:

| 表达式 | Spark ANSI | SR(b29fix2)ANSI | Spark/SR ANSI 关 |
|---|---|---|---|
| `'1.5' / 2`、`2 / '1.5'`、`'1.5' / cast(2 as tinyint)`、`'1e2' / 2`、列 `s / 2`(s='1.5') | `CAST_INVALID_INPUT`(转 BIGINT) | 0.75 / 1.333… / 0.75 / 50 / 0.75 | 0.75 等，相同 |
| `'3' / 2`、`typeof('3' / 2)`、`2 / ' 3 '` | 1.5、double、0.666… | 相同 | 相同 |
| `'1.5' / 2.5`、`'1.5' / 2.5D`、`'1.5' / cast(2 as float)` | 0.6、0.6、0.75(DOUBLE) | 相同 | 相同 |
| `'3' / '2'`、`'3' / null`、`try_divide('3', '2')` | `DATATYPE_MISMATCH.BINARY_OP_WRONG_TYPE`,`("DOUBLE" or "DECIMAL")`,not `"STRING"` | 1.5 / NULL / 1.5 | 1.5 / NULL / 1.5 |
| `try_divide('1.5', 2)`、`try_add('1.5', 2)`、`try_subtract('1.5', 2)`、`try_multiply('1.5', 2)`、`try_mod('1.5', 2)`(4.2) | NULL | 0.75 / `CAST_INVALID_INPUT` ×3 / `CAST_INVALID_INPUT`(4.2) | 0.75 / 3.5 / -0.5 / 3.0 / 1.5 |
| `try_divide(' 3 ', 2)`、`try_add('abc', 2.5D)`;列 `try_divide(s, 2)`、`try_add(s, 1)` | 1.5、NULL;`'abc'` 行 NULL | 1.5、`CAST_INVALID_INPUT`(转 DOUBLE) | — |
| `'1.5' div 2` | `CAST_INVALID_INPUT` | 相同 | Spark `BINARY_OP_DIFF_TYPES`,SR 0(**未修**,ANSI 关不在本次范围，记为后续) |

**根因 [代码]**:

- `+ - * %` 的字符串提升在 `SparkExpressionAnalysis.analyzeArithmetic`(ANSI:`SparkTypeCoercion.arithmetic` → BIGINT/DOUBLE)。
- `/` 在此之前已被 `SparkFunctionRewriter.rewriteDivide` 改写为 `spark_divide`,它对每个操作数直接 `toDouble`(字符串 →
  `spark_string_to_double`),跳过了 ANSI 的字符串提升。
- `try_*` 的操作数提升在 ANSI 下一律用会报错的转换:`analyzeArithmetic` 的 `sparkCast(..., true)`、`rewriteRemainder` 的
  `castTo(..., ansi)`。Spark 的 TRY 形式是在 TryEval 里求值，坏字符串得 NULL。

**改动**:

- `SparkFunctionRewriter.rewriteDivide`:ANSI 且有字符串操作数时先按 `SparkTypeCoercion.arithmetic(lt, rt, true)` 提升。
  - 与整数是 BIGINT(`spark_string_to_bigint_ansi`),与小数是 DOUBLE。
  - 没有数值提升(两个字符串、字符串与 NULL)时报 Spark 的 `BINARY_OP_WRONG_TYPE ... ("DOUBLE" or "DECIMAL"), not "STRING"`。
  - 之后照旧转 DOUBLE、走 `spark_divide`。ANSI 关的路径不变。
- 新 `SparkFunctionRewriter.promoteArithmeticOperand`(`/` 与 `%` 共用)和 `SparkTypeCoercion.tryCastTo`:ANSI 下的 TRY 形式里，
  字符串转整数用严格的原生 TRY_CAST,其余用不报错的 `castTo(..., false)`。
  - 原生转换与 Spark `try_cast` 实测逐值一致:`'1.5'`、`'3.0'`、`'1e2'`、`''`、`'0x10'`、`'3.'`、`'1_000'`、`'9223372036854775808'`
    为 NULL;`' 3 '`、`'+3'`、`'\t3\n'`、`'03'`、`'-0'` 为数值。
  - `analyzeArithmetic` 的 TRY 分支(`try_add`/`try_subtract`/`try_multiply`)和 `rewriteRemainder`(`try_mod`)也改用它。

### 13.2 FLOAT 常量拓宽

**实测 [实测，两版、ANSI 开关都一样，SR 常量 vs SR 列 vs Spark]**:

- `cast(cast(0.1 as float) as double)` Spark 0.10000000149011612,SR 0.1。
- `cast(0.1 as float) + 0.1D` Spark 0.20000000149011612,SR 0.2。
- `= 0.1D`、`> 0.1D` Spark false / true,SR true / false。
- `cast(cast(0.1 as float) as decimal(20,18))` Spark 0.100000001490116120,SR 0.100000000000000000。
- `cast(cast(16777217 as float) as bigint)` Spark 16777216,SR 16777217。
- `cast(cast(3.4e38 as float) as double)` Spark 3.3999999521443642E38,SR 3.4e38。
- `sqrt`、`greatest`、`array(float, double)` 同类。
- 同样的值走 FLOAT 列时 SR 与 Spark 一致。`cast(cast('0.1' as float) as double)` 走 BE 的 `spark_string_to_float`,也一致。

**根因 [代码，FE 常量折叠，不是 BE]**:

- `ConstantOperator` 的 FLOAT 常量存的是创建它的 DOUBLE(`createFloat(0.1)` 存 0.1)。
- `castTo` 的文本路径用 `toString()`(`0.1`)再解析，所以 FLOAT → DOUBLE / DECIMAL / 整数 都按 0.1 折叠。
- `explain` 可见 `cast(cast(0.1 as float) as double)` 折成常量 `0.1`。BE 拿到 FLOAT 字面量时会先转 float,所以列和未折叠的
  表达式是对的。原生方言同样折成 0.1。

**同时查出的指数字面量问题**:`SparkExprBuilder.visitExponentLiteral` 用自动定类型的 `FloatLiteral(double)`,`1e-1`、`2.5e0`、`3.4e38`
这类 float 与 double 打印相同的值被定成 FLOAT。

- 实测：SR `typeof(1e-1)` 为 float,Spark 为 double;ANSI 关时 `1e-1 * 3` SR 得 0.3(FLOAT),Spark 得 0.30000000000000004。
- 只修常量拓宽会让 `1e-1 + 0D` 变成 0.10000000149011612,所以两处一起改。

**改动**:

- `ConstantOperator.castTo`:新 `sparkWidenedFloat`。
  - 在 Spark 方言会话(`sql_dialect=spark`)里，非 NULL 的 FLOAT 常量转 DOUBLE、整数或 DECIMAL 时，先换成 `(double)(float)` 的
    DOUBLE 常量再转。
  - 值恰好可表示(1.5、-0.0 等)、超出 FLOAT 范围或 NaN 时不动;FLOAT → 字符串不动(`spark_float_to_string` 仍打 `0.1`)。
  - 原生方言不变(有单测钉住);原生方言的同一 FE/BE 不一致记为后续。
- `SparkExprBuilder.visitExponentLiteral`(以及超过 38 位的 DECIMAL 字面量回退)固定为 DOUBLE。

### 13.3 测试、撤改项与其他改动

- FE 单测(新):`SparkB29StringDivideAndFloatConstantTest`,7 个方法:
  - testAnsiStringDividePromotesToBigintWithAnIntegral
  - testAnsiStringDivideWithoutANumericPromotionFails
  - testTryArithmeticPromotesAStringWithoutRaising
  - testNonAnsiStringDivideIsUnchanged
  - testFloatConstantWidensWithTheFloatValue
  - testExponentLiteralIsADouble
  - testNativeDialectKeepsItsFloatFolding
  期望都来自上面的实测。先红：在 b29fix2 代码上，前三个和第 5、6 个应失败(未实测)。
- 撤改项(`plan-audit/toggle-fixes-dt.py`):off→on 后 4 个源文件 sha256 不变 [实测]。
  - **DT9**(FE):`rewriteDivide` 的 ANSI 字符串提升块，`promoteArithmeticOperand` 与 `analyzeArithmetic` 的 TRY 分支。应红：
    前三个 13.1 方法。
  - **DT10**(FE):`ConstantOperator` 的 `sparkWidenedFloat` 调用、指数字面量 DOUBLE。应红:testFloatConstantWidensWithTheFloatValue、
    testExponentLiteralIsADouble。
  - 无 BE 项。
- test/sql:
  - 新 `test_spark_b29_string_divide_float`(T 带注释期望，全部用本机 Spark 两版逐条核过)。**没有 R,需 sql-record 新录**,
    录后逐条对照 T 注释。
  - `test_spark_b18_semantics` 的 b18_fl_const 一行:T 注释与 R 已**手工改**为 `3.3000002	float	inf	0.3`(预测值，见下)。实施会话用
    回放核对，不一致就 STOP。
  - `skip_res_cmd` 检查新 T 无命中。
- allowlist:§12.4 的 36 条本来就没写进去。另删 `b18_fl_const` 的 4 行 ansi=false(3.5/4.2 × LEGACY/CORRECTED,原因"FLOAT 显示")。
  - 推断 [代码 + explain]:常量 `cast(1.1 as float) + cast(2.2 as float)` 的计划是 `spark_double_to_float(3.3000000000000003)`,
    修后拓宽为 `1.100000023841858 + 2.200000047683716`,BE 收窄成 3.3000002f。实测 FLOAT 列的 3.3000002 SR 打印为 `3.3000002`,
    `inf` 与 `Infinity` harness 规范化后相等，所以该探针四组都会一致，旧行会变 stale。
  - 若复核出现 b18_fl_const 的差异，以实际为准回报。
  - 其余受影响探针(指数字面量、FLOAT 常量，共 9 个)逐个核过，修后值不变或更接近 Spark,且没有 allowlist 行。
- 文档(en/zh):第 95/57 行"类型推导"一条加 `/` 与 `try_` 的说法;"`FLOAT` 算术"一条加 FLOAT 常量拓宽与指数字面量为 DOUBLE。
  日文未动。

### 13.4 验证命令(实施会话，构建名 b29fix3,细节见 notes-b29 N7)

```bash
./cycle/cycle.sh sync && ./cycle/cycle.sh sync --check
./cycle/cycle.sh fe-ut "SparkB29StringDivideAndFloatConstantTest,SparkTypeCoercionAnalyzerTest,SparkTypeCoercionTest,SparkTypeCoercionFunctionTest,SparkAnsiArithmeticRewriteTest,SparkAnsiLazyEvaluationTest,SparkB18SemanticsTest,SparkB16LeftoversTest,SparkP1FunctionsTest,SparkP0FunctionsTest,SparkFunctionAlignmentTest,SparkParserBasicTest,SparkOutputColumnNameTest,SparkDateTimeFormatAlignmentTest,SparkConstantFoldingTest,SparkStringCastTypeTest,SparkVersion42PlanTest,SparkB29DatetimePatternsTest,ConstantOperatorTest,FoldConstantsRuleTest" b29-fe-green3
./cycle/cycle.sh revert "SparkB29StringDivideAndFloatConstantTest" DT9
./cycle/cycle.sh revert "SparkB29StringDivideAndFloatConstantTest" DT10
./cycle/cycle.sh checkstyle
./cycle/cycle.sh build b29fix3 && ./cycle/cycle.sh deploy b29fix3 && ./cycle/cycle.sh status
```

### 13.5 fe-ut 停点:`cast(cast(0.1D as float) as double)` 仍折成 0.1(2026-12-18,b29-fe-green3)

- 现象:`testFloatConstantWidensWithTheFloatValue` 第 223 行不过，计划为 `<slot 4> : 0.1`(hpdev `fe-ut-b29-fe-green3.log` 第 1576–1607 行)。
  第 222 行(DECIMAL 0.1 源)通过。
- **根因 [实测 + 代码]**:不是 `sparkWidenedFloat` 的问题，是优化器的 `ReduceCastRule` 在折叠之前把两层转换合并了。
  - `checkCastTypeReduceAble(DOUBLE, FLOAT, DOUBLE)` 用槽宽判断"中间类型更窄";但 FLOAT 的 `getTypeSize()` 是 8,与 DOUBLE 相同，
    所以判为可合并,`CAST(CAST(0.1D AS FLOAT) AS DOUBLE)` 变成 `CAST(0.1D AS DOUBLE)`,FLOAT 常量根本没出现。
  - 用本机 fe-core jar 写小程序实测：合并结果 `cast(0.1 as double)`,`able: true`,`sizes 8 8`。
  - DECIMAL 源因"含 DECIMAL 不合并"走到了常量折叠，所以通过。
  - 列上同样会丢精度：集群(b29fix2)`cast(cast(i as float) as double)`(i = 16777217 的 INT 列)SR 得 16777217。
    DOUBLE 列走 `spark_double_to_float`,不受影响。
- **Spark 实测 [实测，3.5.2 与 4.2.0、ANSI 开关一样]**:
  - `cast(cast(0.1D as float) as double)` = 0.10000000149011612(测试期望无误);
  - `cast(cast(16777216 + id as float) as double)` = 1.6777216E7;
  - `cast(cast(16777216L + id as float) as bigint)` = 16777216。
- **改动**:
  - `ReduceCastRule.checkCastTypeReduceAble` 新增 `isLossyFloatInTheMiddle`:Spark 方言会话里，中间是 FLOAT、最内层是
    DOUBLE/INT/BIGINT/LARGEINT 时不合并;原生方言不变。
  - 合并取消后，内层 DOUBLE→FLOAT 先折成 FLOAT 常量，外层再由 `sparkWidenedFloat` 按 FLOAT 值拓宽。
- **撤改项**:DT10 增加一处(`if (false && isLossyFloatInTheMiddle(...))`)。DT9+DT10 与 DT1–DT10 全量 off→on,5 个 FE 源文件
  sha256 不变 [实测]。
- **测试**:
  - `testFloatConstantWidensWithTheFloatValue` 期望不变，新增两条：列 `cast(cast(tc as float) as double)`、
    `cast(cast(td as float) as bigint)` 的计划保留 `as float)`。
  - `test_spark_b29_string_divide_float` 的 T 在 ANSI 开、关两段各加一行，期望为上面的 Spark 实测;它仍没有 R,需要新录。
- 集群临时库 `b29tmp_rc` 已 force 删除并复核为空。
- fe-ut 类列表另加原生的 `ReduceCastRuleTest`,用来核对原生方言的合并不变。

### 13.6 sql-record 停点:FLOAT 常量转整数仍是 16777217(2026-12-18,b29fix3)

- **现象**:`cast(cast(16777217 as float) as bigint)` 录到 16777217(Spark 16777216);explain 显示在分析期就被折成字面量，列名是 `expr`。
- **实测 [实测]**:Spark 3.5.2/4.2.0 与 b29fix3 集群对照。
  - 常量:
    - 16777217 的 INT / BIGINT / DOUBLE 常量先转 FLOAT 再转 BIGINT 或 INT:Spark 16777216,SR 16777217;DECIMAL 源 16777216.0 两边一致。
    - `cast(cast(16777217 as float) as smallint)`、`... as tinyint)`:ANSI 关 Spark 0、0,SR 1、1;ANSI 开两边都报 `CAST_OVERFLOW`。
    - `cast(cast(2.9999999D as float) as int)`:Spark 3,SR 2。
    - `cast(16777217F as bigint)`:Spark 16777216,SR 16777217。
    - `cast(cast(1e39 as float) as int)`、`cast(cast(-1e39 as float) as bigint)`:ANSI 关 Spark 2147483647 / -9223372036854775808(SR 相同);ANSI 开两边都报 `CAST_OVERFLOW`。
  - 列(b29fix3):INT / BIGINT / DOUBLE 列 16777217 转 FLOAT 再转 BIGINT 或 INT,两边都是 16777216,§13.5 改动后列路径已正确。
- **根因 [代码]**:`SparkFunctionRewriter.foldConstantIntegralCast` 在分析期折叠 `spark_cast_integral(常量)`,有两处问题。
  1. `constantIntegral` 看穿 CastExpr 时只看源类型是整数，没看目标类型，于是把 `CAST(16777217 AS FLOAT)` 当成整数 16777217。
  2. `constantFloating` 对 FLOAT 字面量和"转 FLOAT 的 CAST"直接取创建它的 DOUBLE 值，不按 FLOAT 取值。
  这一步发生在 `ConstantOperator` 与 `ReduceCastRule` 之前，所以 §13.2/13.5 的改动覆盖不到。
- **改动**:
  - `constantIntegral`:只看穿目标是整数且不窄于源的 CAST。
  - `constantFloating`:FLOAT 字面量、转 FLOAT 的 CAST(源是浮点或整数常量)都取 `(double)(float)` 的值;转 DOUBLE 的 CAST 取原值。
  - `foldConstantIntegralCast`:ANSI 关时 NaN / 无穷不再一律折成 0,而是走 Java 的收窄(NaN 为 0,无穷饱和)。按 FLOAT 取值后 `1e39` 成了无穷，旧写法会把它折成 0,与 Spark 的 2147483647 不符。
  - 该折叠只在 Spark 方言里运行，原生方言不受影响。
- **撤改项**:DT10 再加 3 处(`constantFloating` 两处，`constantIntegral` 一处)。DT10 单项与 DT1–DT10 全量 off→on 后,7 个源文件 sha256 不变 [实测]。
- **测试**:
  - `testFloatConstantWidensWithTheFloatValue` 新增 5 条，期望按 NORMAL 计划的投影格式 `<slot N> : 值` 写成 `": 16777216"`、`": 2147483647"`(停点时计划为 `<slot 4> : 16777217`):`16777217` / `16777217L` / `16777217D` 经 FLOAT 转整数，以及 `16777217F`;非 ANSI 下 `1e39`。
  - T 在 4.2 ANSI 关一段新增一行(smallint 0、int 3、16777216、2147483647、-9223372036854775808)。
- 集群临时库 `b29tmp_fi` 已 force 删除并复核为空。
