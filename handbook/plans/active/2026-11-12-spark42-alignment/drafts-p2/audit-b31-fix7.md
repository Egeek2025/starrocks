# 第 31 批 fix7:windowFrameCoercion 回归 + R3 的 P0/P1(审计代理,2026-12-20)

依据:N27 第 2 点(windowFrameCoercion:20..23 定为缺陷)、`audit-b31-R3.md` 第 1、2 节。R3 的 P2 留给 fix8。

工作方式:
- 直接在 port41 工作树改，起点 HEAD `5a93e32151d`。未编译、未提交。
- 撤改项 P31-53..57。
- 每一簇都在本机 Spark 3.5.2(JDK 17)和 4.2.0(JDK 21)实测，开关 ANSI 各跑一次;LEGACY 簇用 `spark.sql.legacy.timeParserPolicy=LEGACY`。
- 集群只做只读对照。

## 1. 结论一览

| 簇 | 条数 | 处理 | 项 |
|---|---|---|---|
| windowFrameCoercion:20..23 | 8 | 修 | P31-53 |
| R3 P0-01 date_format 空格式 | 4 | 修 | P31-57 |
| R3 P0-01 其余(1582 年的星期/时区缩写/偏移、`zzzz` 全名、4.2 的 `F`) | 9 | 已有已知差异条目(Julian/Gregorian 切换、`LMT`、`zzzz`、`F`) | — |
| R3 P0-02 年份超出 1..9999 | 4 | 已有已知差异 | — |
| R3 P0-03/04 timestampNTZ 带时区 | 4 | 已有已知差异(TIMESTAMP_NTZ) | — |
| R3 P0-05 LEGACY `yyyy-dd-DDD` | 1 | 新增已知差异(BE 的 LEGACY 解析器) | 文档 |
| R3 P1-01 date_add/date_sub 天数类型 | 42 | 修 | P31-54 |
| R3 P1-02 STRING ± 日时间 INTERVAL(ANSI) | 8 | 修 | P31-56 |
| R3 P1-03 STRING ± 年月 INTERVAL | 8 | 修 | P31-56 |
| R3 P1-04 SECOND_FUNCTION_ARGUMENT_NOT_INTEGER | 6 | 修 | P31-54 |
| R3 P1-05 `to_timestamp('294248', 'y')` long overflow | 4 | 已知差异(在年份范围条目里补了一句) | 文档 |
| R3 P1-06/07 next_day 非法星期(ANSI) | 3 | 修 | P31-55 |

## 2. 改动

| 项 | 内容 | 位置 |
|---|---|---|
| P31-53 | 常量 ORDER BY 去掉之前，先按 Spark 的规则检查带数值边界的 RANGE 帧(只有带数值边界时才检查)。<br>· STRING/BINARY/BOOLEAN 键报 SPECIFIED_WINDOW_FRAME_UNACCEPTED_TYPE;<br>· TIMESTAMP 键配数值偏移、DATE 键配非整数偏移，报 RANGE_FRAME_INVALID_TYPE;<br>· 多个排序键报 RANGE_FRAME_MULTI_ORDER;<br>· 数值键、DATE 键配整数偏移照常去掉;<br>· 键或偏移的类型在解析期不知道时，不去掉 | `SparkExprBuilder#constantRangeFrameChecked`、`#constantKeyType` |
| P31-54 | date_add/date_sub 的天数只能是 INT/SMALLINT/TINYINT/NULL。<br>· BIGINT、DECIMAL、DOUBLE、BOOLEAN 等，任何模式下都报 UNEXPECTED_INPUT_TYPE;<br>· STRING:ANSI 下隐式严格转换(已有);非 ANSI 下，列报 UNEXPECTED_INPUT_TYPE,常量在分析期按严格整数读取，读不出来报 SECOND_FUNCTION_ARGUMENT_NOT_INTEGER;<br>· 4.2 的报错带 SQLSTATE | `SparkExpressionAnalysis#checkDays` |
| P31-55 | ANSI 下 next_day 遇到未知星期报错:3.5 为 `_LEGACY_ERROR_TEMP_2000`,4.2 为 `ILLEGAL_DAY_OF_WEEK`。<br>· 常量和列都覆盖，列按行检查;<br>· 起始日期或星期为 NULL 时仍为 NULL;<br>· 非 ANSI 照旧返回 NULL;<br>· next_day 调用带 Spark 标记，所以 STRING 起始日期仍会被转换(P31-42) | `SparkDateTimeFunctions#illegalDayOfWeek` |
| P31-56 | STRING 与 INTERVAL 运算。<br>· 年月 INTERVAL:报 BINARY_OP_DIFF_TYPES,任何模式下都报;3.5 非 ANSI 把 STRING 显示为 "DOUBLE",与 Spark 一致;<br>· 日时间 INTERVAL:STRING 按 Spark 规则转 TIMESTAMP,ANSI 下非法值报 CAST_INVALID_INPUT | `SparkDialectHooks#stringIntervalOperand` |
| P31-57 | `date_format(x, '')` 返回空串;x 为 NULL 时返回 NULL | `SparkDateTimeFunctions` |

## 3. 实测要点

**windowFrame**(3.5.2 与 4.2.0 一致，只有 4.2 多一个 SQLSTATE):
- `ORDER BY cast(1 as string) DESC RANGE BETWEEN CURRENT ROW AND 1 FOLLOWING` 报 UNACCEPTED_TYPE;
- 同样的 TIMESTAMP 键报 INVALID_TYPE;
- DATE 键配 `1.5 FOLLOWING` 报 INVALID_TYPE;
- `ORDER BY 1, 2` 报 MULTI_ORDER;
- `ORDER BY 'a' RANGE BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW`、INT 键配 `1.5 FOLLOWING`、DATE 键配整数偏移，都返回 1。

**date_add/date_sub**(四种模式见第 2 节):
- `date_add('2011-11-11', '1')` 为 2011-11-12;
- `'a'`、`'1.2'`:非 ANSI 报 SECOND_FUNCTION_ARGUMENT_NOT_INTEGER,ANSI 报 CAST_INVALID_INPUT;
- 字符串列:非 ANSI 报 UNEXPECTED_INPUT_TYPE,ANSI 为 2011-11-12;
- `dateadd` 与 date_add 相同。

**next_day**(ANSI):
- `'xx'`、`'MO '`(末尾带空格)都报错;
- 起始日期为 NULL、星期为 NULL,都返回 NULL;
- 3.5 的输出文本没有错误类前缀，golden 中的错误类为 `_LEGACY_ERROR_TEMP_2000`,方言在消息前加上了这个类名。

**INTERVAL**:
- `'2011-11-11 11:11:11' + INTERVAL '2' DAY` 为 2011-11-13 11:11:11,两种 ANSI 设置相同;
- Spark 的结果类型是 string,方言是 TIMESTAMP,显示相同。这一点未改。

**P0-01**:
- `F`:本机 4.2.0(JDK 21)输出 5,golden(JDK 17 生成)输出 3。方言按 JDK 21,文档已写。

**P0-05**:
- LEGACY 下 `'2020-30-365'` 配 `yyyy-dd-DDD` 为 2020-12-30;`'2020-12-31'` 为 NULL,因为两个字段不一致。
- 方言为 NULL。差异在 BE 的 LEGACY 解析器，未改，写成已知差异。

## 4. 已知差异(en/zh/ja)

- 新增条目：同一个 LEGACY 格式中同时有月中日(dd)与年中日(DDD)。
- 在"1..9999 年以外"条目中补了一句:294247 年以上 Spark 报 long overflow,方言返回 NULL。

## 5. 撤改项与测试

`toggle-fixes-p31.py` 新增 P31-53..57,红用例都在 `SparkB31Fix7Test`:

| 项 | 红用例 |
|---|---|
| P31-53 | `rangeFrameOfAConstantKeyIsChecked` |
| P31-54 | `daysOfDateAddAreAnInt` |
| P31-55 | `nextDayOfAnUnknownDayRaisesWithAnsi` |
| P31-56 | `stringNextToAnInterval` |
| P31-57 | `emptyPatternFormatsToTheEmptyString` |

`test/sql/test_spark_b31_fix7/T`:
- 注释里的期望，在本机 3.5.2 和 4.2.0 上，非 ANSI 段与 ANSI 段逐条核对过;
- 最后一行切回 `starrocks`。

本机检查:
- checkstyle:用仓库 `fe/checkstyle.xml` 和 checkstyle 10.21.1,对 cfe66de0da1 以来改动和新增的全部 Java 文件跑过，无违规;
- 撤改:P31-1..57 整体与逐项 off→on 之后 sha 都不变，每项 off 都会改变 sha;所有 off 串唯一，互不为子串。

## 6. 留给 fix8

R3 的 P2 共 13 簇:
- extract 的 134 条 Unknown table:按 unsupported 归类;
- 其余：修误报错、实现低成本的缺失函数，剩下的写进 unsupported 或已知差异文档。

## 7. fe-ut 跟进(N30)

b31fix7 的 fe-ut 共 475 个测试，只有 1 个失败:`SparkTypeCoercionFunctionTest.testDateAddAndDateSubStringArguments:342`。

**这条用例测的是什么**
- SQL 是 `date_add('2026-01-01', '1')`,天数是字符串常量。
- 第 342 行断言非 ANSI 下有 `spark_string_to_int`,第 343 行断言 ANSI 下有 `spark_string_to_int_ansi`。
- 失败的是 342 行(非 ANSI);343 行(ANSI)没变，仍然通过。

**定性：旧期望过时，实现正确**
- Spark 3.5.2 和 4.2.0 的 TypeCoercion DateAdd 规则：天数是可折叠的 STRING 时，在分析期按严格整数求值，再换成 INT 字面量。
- 所以非 ANSI 下，运行期不应再有字符串到整数的转换。
- 本机实测(非 ANSI,两个版本相同):

| 天数 | 结果 |
|---|---|
| `'1'`、`'+1'`、`' 1 '` | 2011-11-12 |
| `'-0'` | 2011-11-11 |
| `'1.0'`、`'1.2'`、`''`、`'1e1'`、`'2147483648'` | SECOND_FUNCTION_ARGUMENT_NOT_INTEGER |

- 这些结果都和 P31-54 的 `Integer.parseInt(trim)` 一致。
- 因此改了旧用例第 342 行：断言非 ANSI 下没有 `spark_string_to_int`。ANSI 那一行不动。

**顺带修的缺陷**
- 同一组实测里,`date_add('2011-11-11', CAST(NULL AS STRING))` 在 Spark 里返回 2011-11-11:规则对求值结果拆箱,NULL 变成 0 天。
- P31-54 原先对这种写法报 UNEXPECTED_INPUT_TYPE,现在改为 INT 0。
- 补了测试:
  - `SparkB31Fix7Test#daysOfDateAddAreAnInt` 增加断言;
  - T 文件增加一条，期望为 2011-11-11。

**局限**:其他可折叠的 STRING 表达式，例如 `concat('1', '')`,非 ANSI 下仍报 UNEXPECTED_INPUT_TYPE,而 Spark 会求值。现有用例里没有这种写法，记在这里备查。

**本机检查**:checkstyle 无违规;P31-1..57 整体与逐项 off→on 后 sha 都不变。

## 8. sql-record 跟进(N31):P31-55 的运行时问题

b31fix7 部署后，`sql-record` 里 P31-55 有三处与 T 注释不符。

**根因(都在集群上用 starrocks 方言写出等价表达式复现过)**

1. **非 ANSI 下列路径 BE 报 `Xx not supported in next_day dow_string`**
   - 原生 next_day 遇到未知星期就报错，这在 fix7 之前就存在。
   - 用 `CASE WHEN lower(d) IN (...) THEN next_day(...) END` 挡不住:BE 对每一行都会算 CASE 的每个分支，实测照样报这个错。
2. **ANSI 下常量路径返回 NULL**(3.5 和 4.2 都是)
   - CASE 的 THEN 与 ELSE 都是 NULL,优化器把整个 CASE 连同里面的 raise_error 折叠成了 NULL。
   - `explain` 里看到的输出是 `2 <-> NULL`。

**修法**

- **列路径**:写成 `CASE WHEN known THEN next_day(start, if(known, initcap(lower(d)), 'Mon')) END`。未知星期在调用里换成 Mon,结果再由 CASE 置为 NULL。
  - 集群实测，行 `xx`/`mon`/NULL/`'MON '` 分别返回 NULL/2015-07-27/NULL/NULL。
- **ANSI 常量路径**:CASE 的 THEN 改为 `next_day(start, 'Mon')`,不再是 NULL,CASE 就不会被折叠。只有起始日期为 NULL 的行能通过 raise 检查，这些行上这个值也是 NULL。
  - 集群实测:`'2015-07-23'` 报错,NULL 起始返回 NULL。
- **date_add 的报错文本**:改为在转换起始日期之前做检查，报错里的起始日期按原样显示，不再是 `spark_string_to_date(...)`。
- **测试**:
  - Fix7Test 增加分析期断言：常量形式含 `next_day(`,列形式含 `'Mon'`;
  - T 文件增加一条已知与未知星期混排的用例。Spark 两个版本实测为 NULL / 2015-07-27 / NULL,行序 NULL、mon、xx。

**P31-53/54/56/57 在集群上的核对**
- 集群上跑的是 b31fix7。T 里的语句在 3.5/4.2 × ANSI 开/关四组下都跑过，错误类和值都与注释一致。
- 只有报错文本有差别:
  - date_add 的起始日期显示为 `spark_string_to_date(...)`,已在本轮修;
  - BINARY_OP_DIFF_TYPES 里，INTERVAL 在前的写法显示成 STRING 在前，例如 `"'3-3' + INTERVAL 2 YEAR"`、`("STRING" and "INTERVAL YEAR")`。原因是解析器不保留 INTERVAL 在前这一信息，要改得动原生的 TimestampArithmeticExpr 构造，这次没改。错误类一致。

**本机检查**:checkstyle 无违规;P31-1..57 整体与逐项 off→on 后 sha 都不变;P31-55 新增一条撤改编辑，所有 off 串唯一，互不为子串。

## 9. replay-check-all 跟进(N33,b31fix7c)

### ① windowFrameCoercion:21:BINARY 键在 s42a 下的错误类

本机实测了 3.5.2/4.2.0 × ANSI 开/关四组，键用 STRING/BINARY/BOOLEAN/TIMESTAMP/TIMESTAMP_NTZ/DATE,偏移用 INT/DECIMAL/INTERVAL。

**结论：错误类与版本无关，取决于 ANSI。**Spark 的 WindowFrameCoercion 会在 `Cast.canCast` 允许时(ANSI 下按 ANSI 规则)把偏移转换成键的类型:
- **转换成功**:偏移变成 STRING/BINARY/BOOLEAN,报 SPECIFIED_WINDOW_FRAME_UNACCEPTED_TYPE;
- **转换不了**:偏移保留原类型，报 RANGE_FRAME_INVALID_TYPE。

实测结果:

| 键 | INT 偏移 | DECIMAL 偏移 | INTERVAL 偏移 |
|---|---|---|---|
| STRING | UNACCEPTED | UNACCEPTED | UNACCEPTED |
| BOOLEAN | UNACCEPTED | UNACCEPTED | INVALID |
| BINARY | 非 ANSI:UNACCEPTED;ANSI:INVALID | INVALID | INVALID |
| TIMESTAMP、TIMESTAMP_NTZ | INVALID | INVALID | 不报错 |
| DATE | 不报错 | INVALID | — |

- s35 是非 ANSI,所以 BINARY 在那里报 UNACCEPTED,原先能 match;s42a 是 ANSI,应报 INVALID。
- RANGE_FRAME_INVALID_TYPE 的措辞按版本分:3.5 是 "does not match",4.2 是 "does not support"。原先两个版本都用了 3.5 的措辞，这次一并改正。

**修复**:`SparkExprBuilder#constantRangeFrameChecked`。偏移是 INTERVAL 或类型未知时不做检查，排序键保留。

### ② stringCastAndExpressions:24:4.2 ANSI 下 next_day 的列返回 NULL

- 用例里的 `t` 是 `SELECT 'aa' AS a` 这样的常量视图。视图内联之后，列就是常量 `'aa'`。
- 原先的写法是 `CASE WHEN raise IS NULL THEN (CASE WHEN known THEN call ELSE NULL END) ELSE NULL END`。内层 CASE 因为 known 恒为假被折叠成 NULL,于是外层两个分支都是 NULL,连同 raise 一起被折叠成 NULL。
  - 集群上的 b31fix7b 复现:`create view ... as select 'aa' as a` 后，查询返回 NULL。
- 3.5 能 match 是因为 s35 是非 ANSI,期望本来就是 NULL。
- T 里原有的列路径用的是 VALUES 视图，不会被折叠，所以没测出这个问题。

**修复**
- ANSI 路径的 THEN 直接用调用本身 `next_day(start, if(day IS NULL OR known, initcap(lower(day)), 'Mon'))`,不再套返回 NULL 的 CASE。
- 能通过 raise 检查的行，星期要么是已知的，要么是 NULL;星期为 NULL 时 `initcap(lower(NULL))` 是 NULL,next_day 也返回 NULL。
- 集群上用等价的原生表达式验证过:
  - `(select 'aa' as a)` 报 ILLEGAL_DAY_OF_WEEK;
  - `'MON'` 返回 2018-01-08,NULL 返回 NULL。
- 非 ANSI 路径不变，仍是 `CASE WHEN known THEN call END`。

### T 与测试

T 新增三条:

| 用例 | 段落 | 期望 |
|---|---|---|
| BINARY 键 | 非 ANSI 段 | UNACCEPTED |
| BINARY 键 | ANSI 段 | INVALID |
| 4.2 ANSI 常量视图列 `b31f7_c` | 4.2 ANSI 段 | 报 ILLEGAL_DAY_OF_WEEK |
| `'MON'` 与 NULL 混排 | 4.2 ANSI 段 | NULL / 2015-07-27 |

- 以上期望在本机 Spark 3.5.2 和 4.2.0 上实测过。

**在集群上跑 T 的结果**
- 集群是 b31fix7b,用临时库 `b31tmp_f7c`,跑完已 drop,`show databases like 'b31tmp%'` 为空。
- 全部语句中，只有两条与注释不符，都是本次要修的点:
  - ANSI 下 BINARY 键：现为 UNACCEPTED,应为 INVALID;
  - 4.2 ANSI 常量视图列：现为 NULL,应报错。
- 其余语句与注释一致。

**单元测试**(`SparkB31Fix7Test`)
- BINARY 键按 ANSI 区分期望的错误类;
- ANSI 列形式含 `'Mon'`。

### 本机检查

- checkstyle 无违规;本次改动没有超过 120 字符的行。
- P31-1..57 整体与逐项 off→on 后 sha 都不变。没有新撤改项:①归在 P31-53 内,②归在 P31-55 内(该项的 on 串已同步更新)。所有 off 串唯一，互不为子串。
