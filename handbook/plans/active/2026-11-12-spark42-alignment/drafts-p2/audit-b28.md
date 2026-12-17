# 第 28 批审计：回放抓到的缺陷与函数参数检查

审计代理 2026-12-17 写。施工说明 `batch28-replay-defects.md`。树 `sr-worktrees/port41-b28`(分支 `feature/spark-sql-dialect-4.1-b28`,
HEAD 为"第 27 批工作树快照"临时提交 `3b17b37106c`),改动全部未提交。没有编译，没有提交，没有碰 hpdev,没有 push。
工作树里 `SparkParserBasicTest.java` 的改动(Z5 的断言)不是本批写的，未动。

证据来源:
- 本机 Spark 3.5.2(JDK 17)与 4.2.0(JDK 21)`spark-sql --master local[2] -S -f`,加 `--conf spark.driver.host=127.0.0.1
  --conf spark.driver.bindAddress=127.0.0.1`、`timeout 600`,两版串行，数据是本地 parquet 表;3.5 跑 `ansi=false`,4.2 跑
  `ansi=true`,会话时区 UTC。**注意**:本机 3.5 的 `conf/spark-defaults.conf` 设了 `spark.sql.legacy.timeParserPolicy LEGACY`,
  本批探针显式 `set spark.sql.legacy.timeParserPolicy=EXCEPTION`(Spark 默认)后重跑;以前各批若有日期模式的 3.5 实测，应按此复核。
- 集群 200.100.152.126:9030:开工时 BE 不在线(`Alive: false`,第 27 批会话在部署);08:09 BE 重启后在临时库 `b28tmp` 实测
  (s35 = 3.5 非 ANSI,s42a = 4.2 ANSI),用完 `drop database b28tmp force`,`show databases like 'b28%'` 为空。**B0 的崩溃查询
  及任何非字面量百分比的 percentile 查询都没有在集群上跑。**
- 回放基线 `b27/replay-baseline/*-before-b27fix.jsonl.gz`(第 26 批构建上的回放)。
- 探针与输出在会话 scratchpad(`b28/probe.sql`、`p0*.sql`、`sp35.txt`、`sp42a.txt`、`sr35.txt`、`sr42a.txt`),不入库。
- 标 **[实测]** 是跑出来的,**[代码]** 是读代码,**[推断]** 无直接证据,**未实测** 是依赖本批新代码的期望(FE 单测全部未实测)。

## 0 B0(追加，最高优先级):percentile_cont(pi() / 2) 使 BE 段错误

### 0.1 定性 [代码]

- 现象(需求负责人转述):Spark 方言 `select percentile_cont(pi() / 2) within group (order by id) from spark_diff.diff_edges`,
  BE SIGSEGV @0x0 于 `PercentileContDiscAggregateFunction<TYPE_DOUBLE>::update`。
- 路径:Spark 方言里 `pi() / 2` 是 Spark 除法，分析期改写为 `spark_divide(pi(), CAST(2 AS DOUBLE), mode)`。
  `rewritePercentileContWithinGroup` 用 `SparkConstantDouble` 求百分比的值，它不认识 `pi()`,得 UNKNOWN,于是原样把表达式交给原生
  `percentile_cont`(批 15 的注释"后端读值时检查范围")。原生 `FunctionAnalyzer` 第 665 行起只要求 `isConstant()`,非字面量交给 BE。
- BE:`Aggregator::evaluate_agg_input_column`(aggregator.cpp 877 行)对 `root()->is_constant()` 的参数保留求值得到的列。
  `spark_divide` 的实现 `builder.build(false)`(spark_math_functions.cpp 1642 行)对常量输入也返回**普通列**(可空时是
  NullableColumn,`NullableAggregateFunctionVariadic::update` 再剥成 DoubleColumn)。`percentile_cont.h` 的
  `init_state_if_needed` 直接 `down_cast<const ConstColumn*>(columns[1])`(release 下是 static_cast),把 DoubleColumn 当
  ConstColumn 读 `_data` 成员，得空指针 → `rate->get(0)` 段错误。与百分比是否越界无关:`pi() / 4` 同样会崩(推断，未在集群跑)。

### 0.2 修法(人定只修 Spark 方言侧，不改原生 BE)

Spark 方言 FE 侧保证任何写法都不把"常量但非字面量"的百分比原样交给 BE:

| 项 | 修法 | 先红方法(`SparkB28ReplayDefectsTest`) |
|---|---|---|
| B0a | `SparkFunctionRewriter#rewritePercentileContWithinGroup`:`SparkConstantDouble.evaluable(percentage)` 为假(含它不认识的函数)时报 `Spark SQL syntax is not supported yet: percentile_cont with a percentage that is a constant expression the Spark dialect cannot fold at analysis time (...)`。可求值但为 UNKNOWN 的只剩 ANSI 下会报错的形状(无效字符串、除以零),BE 计算该参数时先报错，聚合读不到它 | `#testUnfoldablePercentageIsRejected` |
| B0b | `SparkMathAggFunctions` 的 `percentile(x, p)`:原来直接建原生 `percentile_cont(x, p)`(同一崩溃路径，`percentile(x, pi()/2)`),改为走 WITHIN GROUP 的同一分析(Spark 的 PercentileCont 就是 Percentile),折叠与范围检查同 Spark | `#testPercentileFunctionFoldsThePercentage` |
| B0c | `SparkConstantDouble#call`:折叠 `pi()`、`e()`(Spark 的 Pi、EulerNumber,DOUBLE 常量),所以 `pi() / 2` 报 Spark 的范围错 | `#testPiAndEAreFolded` |
| B0d | `SparkFunctionRewriter#requireLiteralParameter`:Spark 语句能到达的其他原生百分位聚合——`percentile_approx` 的 LARGEINT/DECIMALV2/DECIMAL256 子项(保留原生函数)、`percentile_approx_weighted`(非 Spark 函数，透传)——参数必须是字面量(或其 CAST、字面量数组) | `#testNativePercentileAggregatesTakeLiteralParameters` |

Spark 实测 [实测，两版相同]:`percentile_cont(pi() / 2)` 报 `[DATATYPE_MISMATCH.VALUE_OUT_OF_RANGE] Cannot resolve "percentile_cont(id, (PI() / 2))"
due to data type mismatch: The percentage must be between [0.0, 1.0] (current value = 1.5707963267948966D).`(4.2 加 SQLSTATE);
`pi() / 4` 得 1.7853981633974483(ids 1、2);`percentile(id, 1.5)` 报同类(`"percentile(id, 1.5, 1)"`,`current value = 1.5D`);
`percentile(id, sqrt(0.25))`、`percentile_cont(sqrt(0.25))` 得 1.5。

剩余差异(写进已知差异):`sqrt(0.25)`、`abs(-0.5)` 这类本方言不能折叠的常量，Spark 执行、方言报 not supported(报错类不同，
但不崩);`percentile(x, p)` 越界时报错文本里函数名打印为 `percentile_cont(...)`,Spark 是 `percentile(x, p, 1)`(错误类相同)。

### 0.3 同类排查 [代码]

| 位置 | 读法 | Spark 方言能否到达 | 结论 |
|---|---|---|---|
| `percentile_cont.h` 数值版与字符串版 `init_state_if_needed` | `down_cast<const ConstColumn*>(columns[1])` | B0 前可达(WITHIN GROUP、`percentile(x, p)`);B0 后只剩字面量或会先报错的形状 | 本批 FE 堵住 |
| `percentile_cont.h` `convert_to_serialize_format`(两版) | `ColumnHelper::get_const_value<TYPE_DOUBLE>(src[1])`(as_raw_column<ConstColumn>) | 同上(流式聚合) | 同上 |
| `percentile_cont.h` `LowCardPercentileCntAggregateFunction::finalize_to_column` | `down_cast<const ConstColumn*>(ctx->get_constant_column(1))`,非常量时可能是空指针 | `percentile_disc_lc` 只由优化器从 `percentile_disc` 改写而来;Spark 方言拒绝 `percentile_disc`(函数式与 WITHIN GROUP 都拒) | 不可达 |
| `percentile_approx.h` 170 行 `convert_to_serialize_format` | `DCHECK(is_constant)` + `down_cast<const ConstColumn*>(src[1])` | 原生 `percentile_approx` 只在 LARGEINT/DECIMALV2/DECIMAL256 子项时保留 | B0d 要求字面量 |
| `percentile_approx_weighted` | 同上一族 | 非 Spark 函数，Spark 方言透传 | B0d 要求字面量 |
| `spark_percentile_approx.h` `read_percentages` | 按 `is_constant()` 选行，`get_data_column` 后用虚函数 `get` | Spark 子项都走它 | 安全，不需改 |
| `array_agg.h` 424、`group_concat.h` 402、`window_funnel.h` 465 | 先判 `is_constant()` 再 down_cast | — | 安全 |

### 0.4 已知风险(原生方言，不修，未实测，不要在共享集群上跑)

原生方言里，常量折叠器(`ScalarOperatorFunctions`)会把 `divide` 等折成字面量，但 `pi()`、`sqrt()` 等没有 FE 折叠实现，所以
`percentile_cont(x, pi() / 2)` 会以表达式到达 BE。原生 `pi()` 与原生 `divide` 对常量输入大概率返回 ConstColumn(通用一元/二元
模板保留常量性),此时不会崩，只是在 BE 报 `Percentile rate must be between 0 and 1`[推断]。**只要某个原生函数对常量输入返回非
ConstColumn,原生方言同样会崩**;候选写法(都未实测):
```sql
-- 原生方言，勿在共享集群执行
select percentile_cont(v, pi() / 4) from t;                          -- 取决于 pi()/divide 的列类型
select percentile_disc(v, cast(concat('0.', '5') as double)) from t; -- 取决于 concat/cast 是否在 FE 折叠
select percentile_approx(v, sqrt(0.25)) from t;                      -- 流式聚合 convert_to_serialize_format
```
原生 BE 防御(读第 0 行而不是 down_cast、取值非法时 set_error 后不再读状态)本批按人定不做(曾写过草案，已撤回，工作树里没有
BE 改动)。若另立：在 `percentile_cont.h` 加按虚函数 `Column::get(0)` 读百分比的辅助函数，替换上表三处 down_cast/get_const_value,
`init_state_if_needed` 失败时 `update` 直接返回;gtest 用 DoubleColumn/NullableColumn 作百分比列，撤改后的红是测试进程 SIGSEGV。

## 1 结论摘要

1. 本批修了 12 项(B0a–B0d、B1–B8),全部只改 Spark 方言专属代码，原生代码与 BE 未改。
2. **静默错值**:R3(bool_or 等全 NULL 组)、R4(整数转 BINARY)、R6(contains 布尔、split 空串)已修;R5(BINARY 的 lpad/rpad)、
   `unhex`/`to_binary` 奇数长度、`TIMESTAMP_SECONDS` 负值与小数、`to_timestamp(数值)`、**`to_timestamp` 的模式语义按 LEGACY 解析**
   (新发现，第 2.4 节)、`GROUPING SETS ((a + b), (b + a))`、USING 连接的 `t.*`(R10)未修，列为第 29 批前的计划或需人定(第 7 节)。
3. **应报错却执行**:约 60 条里修了 bool 聚合 6 条、`count()`、`mod` 除零(4.2 ANSI)、整数转 BINARY(4.2 ANSI)共 18 条左右(按回放
   计数，s35 与 s42a 合计);其余列第 3 节清单与分级。
4. 报错类不同(回放 86 / 135 条)不逐条处理，列为已知差异(第 3.3 节)。

## 2 逐项实测、定性与修法

本节"SR 现状"是 b28tmp 上的实测(第 26 批之后的构建);"Spark"是本机实测，两版相同处不重复。

### 2.1 R3 bool_or / some / any(含窗口)—— B1,已修

| 探针 | Spark | SR 现状 |
|---|---|---|
| A1 `every(v), some(v), any(v), bool_and(v), bool_or(v)`,k=4(全 NULL) | NULL ×5 | NULL 0 0 NULL 0 |
| A2 按 k 分组 | 4 组为 NULL;其余同 | some/bool_or/any 在 k=4 为 0 |
| A3 `some(v) over (...)`、`every(v) over (...)` | 有值 | `every` 报 `not supported yet: window function every` |
| A4 `bool_or(v) filter (where k = 4)`、`every(v) filter (...)` | NULL NULL | every 报 `No matching function every_if` |
| A5/A6/A9 `every(1)`、`some(1S)`、`bool_and(1.0)` | UNEXPECTED_INPUT_TYPE | 执行得 1 |
| A8 `every('true')` | 3.5 报错;4.2 ANSI 得 true | 1 |

修法：五个名字在解析期保留 Spark 名(`Call::same`),分析期 `rewriteBooleanAggregate`:参数须是 BOOLEAN(NULL 转 BOOLEAN;ANSI 下
STRING 用 Spark 的字符串转布尔),否则按 Spark 文本报 `DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE`(3.5 `Parameter 1`,4.2
`The first parameter`);bool_or/some/any 换成 `max`,bool_and/every 换成 `min`(布尔 false<true,跳过 NULL,与 BoolOr/BoolAnd 同义)。
窗口形式与 FILTER 随之可用(`every`、`bool_and` 加入 FILTER_AS_CASE)。`bool_or` 移出 PROVEN_EQUIVALENT。

### 2.2 R4 整数 CAST 到 BINARY —— B2,已修

Spark 3.5:`hex(CAST(123 AS BINARY))` 0000007B,`-123L` FFFFFFFFFFFFFF85,TINYINT 7B,SMALLINT 007B [实测];4.2 ANSI 报
`[DATATYPE_MISMATCH.CAST_WITH_CONF_SUGGESTION] Cannot resolve "CAST(123 AS BINARY)" ... cannot cast "INT" to "BINARY" with ANSI mode on.`
[实测];两版 `canAnsiCast` 都没有整数到 BINARY [代码]。SR 现状：常量得十进制文本 313233;**列报 BE 错 `Not support cast INT to
VARBINARY`**(B2 探针)。DOUBLE/BOOLEAN/DECIMAL 到 BINARY Spark 报 `CAST_WITHOUT_SUGGESTION`,SR 执行(已知差异，第 3 节)。
修法:`rewriteSparkCast` → `integralToBinary`:ANSI 报错;否则 `to_binary(lpad(hex(bitand(x, mask)), 宽度, '0'), 'hex')`(BIGINT 不
mask,原生 `hex(BIGINT)` 输出 64 位补码)。TRY_CAST 保持原状(未实测)。

### 2.3 R6 contains 与 split —— B3、B4,已修

- `contains(true, 'ru')` Spark true,SR 0;`startswith(true, 't')` Spark true,SR 0 [实测]。原因：原生把 BOOLEAN 隐式转成 '1'。
  B3:`contains` 改由打 Spark 标记的 `instr` 构成，`instr`、`starts_with`、`ends_with` 在分析期把 BOOLEAN/FLOAT/DOUBLE 参数换成
  Spark 的字符串形式(与 concat 相同的 `spark_bool_to_string`/`spark_*_to_string`)。`instr` 移出 PROVEN_EQUIVALENT。
  **同类问题更广**:任何 STRING 参数的原生函数收到 BOOLEAN 都会变成 '1'(如 `upper(true)`),列为计划 P5。
- `split('', '')`、`split('', '', -1)` Spark `[""]`,SR `[]`;`size(split('', ''))` 1 vs 0 [实测]。B4:空模式时
  `if(s = '', [''], regexp_split(s, ''))`(字符串读两次)。`split('', ',')` 两边都是 `[""]`[实测]。

### 2.4 日期时间函数缺口 —— 未修，列计划

| 探针 | Spark(3.5 默认策略 = 4.2) | SR 现状 | 分级 |
|---|---|---|---|
| K1 `timestamp_seconds(-1230219000)` | 1931-01-07 08:30:00 | NULL | 静默错值 |
| K2 `timestamp_seconds(1.5)`、`(-1.5)` | 1970-01-01 00:00:01.5、1969-12-31 23:59:58.5 | 00:00:01、NULL | 静默错值 |
| K2 `to_timestamp(1.5)`、回放 `to_timestamp(1)` | 00:00:01.5、00:00:01 | NULL | 静默错值 |
| K3 `to_timestamp('... 10:11:12.123UTC', '... ss.SSSSSS[zzz]')`、`[.SSSSSS]`、`[:ss.SSSSSS]` | 有值 | NULL | 静默错值 |
| K4 `to_timestamp("...12'12", "...ss''SSSS")` | .12 | .012 | 静默错值 |
| K5 `to_timestamp('... 10:11:12.1', '... ss.SSSSSS')` | .1 | .001 | 静默错值 |
| `timestamp_millis/micros` | 有值 | UNRESOLVED_ROUTINE | Spark 执行、方言报错 |
| `TIMESTAMP_SECONDS(1230219000123123)` | long overflow | NULL | 应报错却执行 |
| `to_date(..., 'dd/MMMMM/yyyy')`、`'GGGGG'`、`'EEEEE(E)'` | INCONSISTENT_BEHAVIOR_CROSS_VERSION | 执行 | 应报错却执行 |

K3–K5 是新发现：BE 的 `spark_to_timestamp` 注释写明按 SimpleDateFormat(LEGACY)解析，`S` 当毫秒数、不支持可选段与 `zzz`;
Spark 3.5/4.2 默认策略下 `S` 是秒的小数位。本机 3.5 的 LEGACY 配置恰好掩盖了它(第 0 节前的说明)。修法需要 BE 的模式解析器按
DateTimeFormatter 语义重写(可选段、`S` 小数、时区名、5 个字母的文本字段报错),量大，列计划 P1(需人定是否进发布)。
`timestamp_seconds/millis/micros` 与 `to_timestamp(数值)`:需要 BE 新函数 `spark_micros_to_timestamp(BIGINT, BIGINT 单位)`(会话时区，
溢出报 `long overflow`),列计划 P2。

### 2.5 R5 BINARY 的 lpad/rpad、unhex、to_binary —— 未修，列计划 P3

| 探针 | Spark | SR 现状 |
|---|---|---|
| C1 `hex(lpad(unhex('aabb'), 5))`、`rpad` | 000000AABB、AABB000000 | 202020AABB、AABB202020 |
| C2 `hex(unhex('123'))`、`unhex('1')`、`unhex('abc')`、`unhex('zz') is null` | 0123、01、0ABC、true | 空、空、空、0 |
| C3 `hex(to_binary('1','hex'))`、`('abc','hex')`、`to_binary('', 'base64')` | 01、0ABC、空 | 空、空、NULL |
| C5 `hex(lpad(cast(s as binary), 4))` | 00616263 | 20616263 |
| 回放 `to_binary('GG')` 等 9 条 | CONVERSION_INVALID_INPUT | 执行 |

根因有两层：原生 `unhex` 返回 VARCHAR(类型丢失，lpad 按字符串补空格)、奇数长度与非法字符返回空串;Spark 的 unhex 奇数长度前补 0、
非法得 NULL,`to_binary(x, 'hex')` 非法报错。修法：新增 BE `spark_unhex(VARCHAR, BOOLEAN raise) -> VARBINARY`,FE 把 Spark 的
`unhex`、`to_binary(x, 'hex')` 换成它;`lpad/rpad` 的 VARBINARY 参数用新 BE `spark_binary_pad`(或在 hex 文本上 lpad 后再
`spark_unhex`,参数要读两次)。需要 gensrc 注册(当前最大 id 400212,新 id 从 400213 起，核对未占用)。本批未做。

### 2.6 R8 4.2 ANSI 的 mod/div 0 与 UNION 隐式转换

| 探针(4.2 ANSI) | Spark | SR 现状 | 处置 |
|---|---|---|---|
| E1 `mod(7, 0)`、E7 `mod(7.5D, 0)`、E8 `mod(i, 0)` | REMAINDER_BY_ZERO | NULL | **B5 已修**:`mod` 解析成 `%`(Spark 的 Remainder) |
| E2 `7 % 0`、E3 `pmod(7, 0)`、E5 `7 div 0`、E6 decimal `% 0` | 报错 | 已报错 | 无需改 |
| E4 `cast(5 as decimal(1,0)) div cast(0 as decimal(2,0))` | DIVIDE_BY_ZERO | NULL | 计划 P4(DECIMAL 的 `div` 没有 Spark 改写) |
| F1/F2 `map(1,2), 'str' UNION ALL ... , 1` | CAST_INVALID_INPUT('str' 转 BIGINT) | 执行 | 需人定 H2(集合运算的类型推导在原生 QueryAnalyzer,要加钩子) |

### 2.7 R9 GROUPING SETS 只有空集 —— 未修，列计划 P6

G1 `select c1 from ... group by grouping sets (())`:Spark 3.5 MISSING_AGGREGATION / 4.2 MISSING_GROUP_BY,SR 返回 1、3。
G2/G3 `grouping sets ((), ())` 的 HAVING/ORDER BY `grouping_id()`:Spark UNSUPPORTED_GROUPING_EXPRESSION,SR 执行;G4(选择列表里的
grouping_id)两边一致。修法在 `SparkGroupingClauses`:全部分组集为空时按全局聚合检查非聚合列，HAVING/ORDER BY 里的 grouping 函数报错。

### 2.8 R10 USING 连接的 `t.*` —— 需人定 H1

H1 `nt1.*, nt2.* ... join nt2 using (k)`:Spark 4 列(两边的 k 都在),SR 3 列;`nt2.k` 在 SR 报列不存在(回放 23 条)。根因是原生
`QueryAnalyzer#createJoinRelationFields` 只保留一份 USING 列，没有 Spark 的"隐藏列"。只改 Spark 方言做不到(要改原生作用域与
RelationTransformer 的字段下标),列需人定。

### 2.9 R11 窗口部分 —— B7,已修;any_value 聚合 —— B8,已修

回放里报 `any_value(...) not supported with OVER clause` 的语句本身就写了 `any_value(...) OVER w`(window 26、30、33–43),不是
first_value 被改写。I1 `first_value/last_value OVER w` 两边一致 [实测];I2 `any_value(v) over w` Spark 等于 `first_value(v)`(不跳过 NULL)
[实测]。B7:`any_value` 带 OVER 时换成 `first_value`(两参数形式的 ignoreNulls 同 first)。`any_value` 移出 ACCEPT_DOCUMENTED。

更正(2026-12-17,实施者 fe-ut 发现):原文"聚合形式保持原生 any_value"不对。不带 OVER 的 `any_value(x [IGNORE NULLS])` 在语法里是
单独的备选 `#any_value`(SparkSqlBaseParser.g4 975 行，排在 functionCall 之前),SparkExprBuilder 没有 `visitAny_value`,所以一直报
SparkUnsupportedException——**b28 之前的 HEAD 就如此**(`git show HEAD:` 里没有该方法，类注释把 first/last/any_value 列为"Not covered
yet")。只有带 OVER 或带第二参数的写法走 functionCall。Spark 3.5/4.2 支持 any_value 聚合(AnyValue = First(x, ignoreNulls))。
B8:补 `visitAny_value`,建 `any_value(x)` 交给函数适配器(与 functionCall 同路),聚合用原生 any_value;`IGNORE NULLS` 的聚合形式
与 `first(x, true)` 一样报 "supported as a window function only"(已知差异:Spark 返回第一个非 NULL 值)。同语法的 `#first`、`#last`
(单参数 `first(x)`、`last(x)` 不带 OVER)仍未覆盖，列计划 P16。

### 2.10 其他发现

- `count()`(count 14/16):Spark 报 `[WRONG_NUM_ARGS.WITH_SUGGESTION]`,SR 当 `count(*)`。**B6 已修**。
- M1 `GROUPING SETS ((a + b), (b + a), (b))`:Spark 把 `b + a` 规范成 `a + b`(语义相等),SR 当成另一个表达式，结果不同(静默错值)。
  修法要在 Spark 方言里对交换律表达式做规范化后比对，列计划 P7。
- L1 `EXCEPT ... UNION ALL ... INTERSECT`:本机两版与 SR 结果一致 [实测];回放的差异来自黄金文件的数据与 SET,不是缺陷。
- N1 `"S""par""k"`:两版本机都与 SR 一致;回放 4.2 的差异来自文件头的 SET,不是缺陷。
- `literals 31`(`'\n'` 等)、`order-by-nulls-ordering`、`transform_keys` 的键序：回放工具的拆行与显示差异，不是缺陷。
- `decimalArithmeticOperations` 30/36/43–50:黄金文件在 `allowPrecisionLoss=false` 下，第 27 批 Z13 已让该键报 not supported。

## 3 函数参数检查清单(以 `b27/replay-baseline` 的 "runs where Spark raises" 为准)

### 3.1 已修(本批)

| 回放(文件:序号,s35 / s42a) | 语句 | 项 |
|---|---|---|
| group-by 46–51 / 42–47 | `every(1)`、`some(1S)`、`any(1L)`、`every("true")`(仅 3.5)、`bool_and(1.0)`、`bool_or(1.0D)` | B1 |
| count 16 / 16 | `count()` | B6 |
| cast 29–36、125(仅 s42a) | `HEX(CAST(123 AS binary))` 等 9 条 | B2 |
| operators 56(仅 s42a) | `mod(7, 0)` | B5 |

### 3.2 未修(按分级排)

| # | 回放 | 语句 | Spark | 分级 / 计划 |
|---|---|---|---|---|
| 1 | string-functions 144–151、163–164 / 186–193、205–206 | `to_binary(' ab cdef= = ', 'base64')`、`to_binary('GG')` 等 10 条 | CONVERSION_INVALID_INPUT | 应报错却执行;P3(`spark_unhex` 带 raise;base64 同理) |
| 2 | timestamp 21、22、25 / 54、55、58 | `TIMESTAMP_SECONDS(1230219000123123)`、`(0.1234567)` | long overflow、Rounding necessary | P2 |
| 3 | date 75、timestamp 84–87 / 75、118–120 | `to_date(..., 'dd/MMMMM/yyyy')`、`'GGGGG'`、`'EEEEE'` | INCONSISTENT_BEHAVIOR_CROSS_VERSION | P1 |
| 4 | date 33–35、46–48、37、50、55、56 / 33–35、46–48 | `date_add('2011-11-11', 1L / 1.0 / 1E1 / '1.2' / int_str)`、`date_sub` 同 | UNEXPECTED_INPUT_TYPE / SECOND_FUNCTION_ARGUMENT_NOT_INTEGER | P8:`dateFunctionMismatch` 已存在，但字符串日期的常量走了折叠路径没检查第二参数(推断，需定位 `SparkDateTimeFolding`) |
| 5 | map 8、9 / 8、9 | `map_contains_key(map('1','a'), 1)`、`(map(1,'a'), '1')` | MAP_FUNCTION_DIFF_TYPES | P9:分析期比较键类型(Spark findTightestCommonType) |
| 6 | literals 44、45、47–49 / 同 | `+date`、`+timestamp`、`+map`、`+array`、`+named_struct` | UNEXPECTED_INPUT_TYPE | P10:一元 `+` 在解析期被丢掉;改成 `positive(x)` 让 `checkNumericOperand` 检查(并补复杂类型) |
| 7 | literals 16、19、40 / 同 | 超过 38 位的小数字面量、`-3.4028235E39f`、`1.20E-38BD` | DECIMAL_PRECISION_EXCEEDS_MAX_PRECISION / INVALID_NUMERIC_LITERAL_RANGE / 3.5 _LEGACY_ERROR_TEMP_0061 | P11:解析期字面量检查(小改) |
| 8 | bitwise 30、31 / 同 | `getbit(11L, -1)`、`(11L, 64)` | 3.5 IllegalArgumentException;4.2 INVALID_PARAMETER_VALUE.BIT_POSITION_RANGE | P12:常量位置解析期检查，非常量需 BE |
| 9 | interval 155、160、168–170 / 155、157、158、160、162、163、168–170 | `interval '2' year + '3-3'`、`1 + interval '2' month`、`'4 11:11' - interval ...` | BINARY_OP_DIFF_TYPES / UNEXPECTED_INPUT_TYPE / CAST_INVALID_INPUT | INTERVAL 整体多为 not supported,随 INTERVAL 一起做 |
| 10 | grouping_set 14 / 16、33、34 | 第 2.7 节 | — | P6 |
| 11 | union 4、10、11(s42a) | 第 2.6 节 | CAST_INVALID_INPUT | H2 |
| 12 | operators 24(s42a) | DECIMAL `div 0` | DIVIDE_BY_ZERO | P4 |
| 13 | cast 70、71(s42a) | `cast(cast('inf' as double) as timestamp)` | CAST_INVALID_INPUT | P13:ANSI 下浮点转 TIMESTAMP 的 NaN/Inf 检查 |
| 14 | math 71、string-functions 9、12、63、64(s42a) | `POSITIVE("invalid")`、`left("abcd", 'a')`、`lpad('hi', 'invalid_length')` | CAST_INVALID_INPUT | P5(ANSI 下 STRING 参数隐式转数值要用 Spark 的 ANSI 转换，同类面广) |
| 15 | date 22、26(s42a) | `next_day("2015-07-23", "xx")`、`next_day("xx", "Mon")` | ILLEGAL_DAY_OF_WEEK / CAST_INVALID_INPUT | P14 |
| 16 | higher-order-functions 58(s42a) | `map_filter(map(...), array(true))` | UNEXPECTED_INPUT_TYPE | P15(小改) |
| 17 | group-by 23(s35) | `SELECT a AS k ... GROUP BY k`(文件头 groupByAliases=false) | — | 第 27 批 Z13 已让该 SET 报错，不是缺陷 |
| 18 | decimalArithmeticOperations 30、36、43–45(s42a) | 精度损失关闭时 | — | 同上(allowPrecisionLoss=false,Z13) |
| 19 | literals 40(s35 _LEGACY_ERROR_TEMP_0061) | — | — | 并入 #7 |
| 20 | limit 6、window 5、28、29 | — | — | 第 27 批 Z1/Z3/Z12 已修 |

### 3.3 报错类不同(已知差异，不逐条修)

回放 s35 86 条、s42a 135 条。主要来源：未知列(方言用原生 `Column '...' cannot be resolved`,Spark `UNRESOLVED_COLUMN.WITH_SUGGESTION`)、
WHERE/GROUP BY 里的聚合(原生文本)、INTERVAL 相关、日期模式。按第 27 批 7.5 节的口径写进 docs/en 已知差异，不单独修。

## 4 改动明细

| 文件 | 改动 |
|---|---|
| `fe/fe-core/.../spark/function/SparkFunctionRewriter.java` | B0a:`rewritePercentileContWithinGroup` 的未知分支加 `evaluable` 检查;B0d:`requireLiteralParameter`、`isLiteralValue`,`rewritePercentileApprox` 原生分支与新 `percentile_approx_weighted` 分支调用;B1:`rewriteBooleanAggregate`;B2:`integralToBinary`(`rewriteSparkCast` 调用);B3:`rewriteStringOperands`;B7:`rewriteAnyValue`;`REWRITTEN_NAMES` 加 bool_or/any/some/bool_and/every/instr/starts_with/ends_with/any_value/percentile_approx_weighted |
| `fe/fe-core/.../spark/function/SparkConstantDouble.java` | B0c:`pi()`、`e()`;B0a:`evaluable`、`EVALUATED_CALLS` |
| `fe/fe-core/.../spark/function/SparkMathAggFunctions.java` | B0b:`percentile` 走 WITHIN GROUP;B1:五个布尔聚合 `Call::same`,删 `boolAnd`;B5:`mod` → `%`;B7:`any_value` 加入 first/last 的解析规则 |
| `fe/fe-core/.../spark/function/SparkStringFunctions.java` | B3:`contains` 用带 Spark 标记的 `instr`;B4:空模式的 `split` |
| `fe/fe-core/.../spark/function/SparkFunctionAlignment.java` | PROVEN_EQUIVALENT 去掉 bool_or、instr、mod;ACCEPT_DOCUMENTED 去掉 any_value |
| `fe/fe-core/.../spark/SparkExprBuilder.java` | B1:FILTER_AS_CASE 加 bool_and、every;B6:`count()` 报错与常量 `COUNT_WITHOUT_ARGUMENTS`;B8:`visitAny_value`,类注释更新 |
| `fe/fe-core/src/test/.../spark/SparkB28ReplayDefectsTest.java` | 新，12 个方法(未编译、未运行);@BeforeAll 用 StarRocks 方言建 `tb28_wide`(LARGEINT、DECIMAL256 列，B0d 用:Spark 方言写不出 `CAST(x AS LARGEINT)`) |
| `test/sql/test_spark_b28_replay_defects/T/test_spark_b28_replay_defects` | 新;R 由实施者录 |
| `tools/spark-compat/diff/probes/b28_replay_defects.sql` | 新，10 条探针(Spark 两版已实测，见文件头) |
| `$PLAN/plan-audit/toggle-fixes-b.py` | 新，撤改项 B0a–B0d、B1–B8;逐项与全量 off→on 后 6 个 Java 文件 sha256 不变 [实测] |
| `$PLAN/audit-b28.md` | 本文件 |

自查：新增行不超过 120 列;未新增 import 以外的依赖(`SparkConstantDouble` 加 `java.util.Set`;`SparkStringFunctions` 若无 `Lists` 已补
`com.google.common.collect.Lists`);删除的 `not` 静态导入已无引用;`case FunctionSet.PERCENTILE_APPROX_WEIGHTED` 是编译期常量。
`cycle.sh` 未改(合入时由需求负责人接 B 项)。

## 5 实施者清单(构建名 b28fix)

**前置:** 需求负责人把本批 diff 移到 port41,`cycle.sh` 支持 B 项(`PREFIXES` 含 `-b.py`)。

```bash
./cycle/cycle.sh sync
./cycle/cycle.sh sync --check
# 期望:SYNC OK。fe/ 7 个(SparkFunctionRewriter、SparkConstantDouble、SparkMathAggFunctions、SparkStringFunctions、
#   SparkFunctionAlignment、SparkExprBuilder、SparkB28ReplayDefectsTest(新))、toggle-fixes-b.py 1 个

./cycle/cycle.sh fe-ut "SparkB28ReplayDefectsTest,SparkFunctionDispositionTest,SparkFunctionAlignmentTest,SparkP1FunctionsTest,SparkB15LeftoversTest,SparkAggregateFilterTest,SparkPercentileApproxAlignmentTest,SparkParserBasicTest,SparkFunctionSemanticsTest,SparkB18SemanticsTest,SparkB21FloatKeysTest,SparkAnsiArithmeticRewriteTest,SparkStringCastTypeTest,SparkB27ClauseParamsTest,SparkTPCDSPlanTest,SparkOutputColumnNameTest,SparkDistinctAggregationTest,SparkVersion42PlanTest" b28-fe-green
# 期望：全部通过。不存在的类名从列表里去掉，不要替换
# STOP:编译失败(贴前 30 行);任何失败(尤其计划文本断言 max(/min(、to_binary(lpad(hex(、[''],以及 SparkP1FunctionsTest 里
#   percentile(...) 的计划或报错文本——B0b 让它多了 CAST(x AS DOUBLE))

for b in B0a B0b B0c B0d B1 B2 B3 B4 B5 B6 B7 B8; do ./cycle/cycle.sh revert SparkB28ReplayDefectsTest $b; done
# 期望：每条都是 RED,且失败的正是第 0.2 节和 toggle-fixes-b.py 文档里该项的方法

./cycle/cycle.sh checkstyle      # 期望 rc=0,0 violations
./cycle/cycle.sh build b28fix    # 期望：只有 fe-core 有变化
```

部署(人定默认放行):`./cycle/cycle.sh deploy b28fix`、`./cycle/cycle.sh status`(sha 一致、进程启动时间晚于制品)。部署后:

```bash
./cycle/cycle.sh sql sql/test_spark_b28_replay_defects    # 录 R,逐条对照 T 注释里的 Spark 结果
# 回放子集(audit-b27 2.2 节命令)另存 $PLAN/b28/replay/s35-b28fix、s42a-b28fix;与 b27fix 基线比较：一致条数不下降;
#   group-by 39/41/53/54/56(s42a 35/37/49/50/52)、cast 29-36、string-functions 16/119(s42a 21-23/161)、count 16、
#   operators 56(s42a)应变为一致或报错类一致
```
**注意：不要在集群上跑 B0 原始崩溃查询之外的"验证崩溃"写法;`percentile_cont(pi() / 2)` 在 b28fix 上应在 FE 报
VALUE_OUT_OF_RANGE,只在 b28fix 部署并核对制品之后才跑这一条。**

## 6 拆分提交建议

1. `[BugFix] Spark dialect: fold or reject non-literal percentages before they reach the percentile aggregates`:B0a–B0d 的
   `SparkFunctionRewriter.java`、`SparkConstantDouble.java`、`SparkMathAggFunctions.java`(percentile 部分)与测试的 B0 方法
   (同文件，用 `git add -p` 拆;拆不开并入提交 2)。
2. `[BugFix] Spark dialect: boolean aggregates, integral casts to binary, string predicates, split, mod, count() and any_value over a window as Spark does`:
   B1–B7 其余部分、`SparkFunctionAlignment.java`、`SparkExprBuilder.java`、`SparkStringFunctions.java`。
3. `[Test] Spark dialect: batch 28 replay defects`:`test/sql/test_spark_b28_replay_defects`、`b28_replay_defects.sql`。
4. `[Tool] Spark dialect: batch 28 revert items`:`toggle-fixes-b.py`、`cycle.sh` 的 B 支持、本文件。

## 7 计划(做不完的)与需要人定

### 7.1 计划(按严重程度)

| 编号 | 内容 | 分级 | 规模 |
|---|---|---|---|
| P1 | `to_timestamp`/`to_date`/`unix_timestamp` 的模式按 DateTimeFormatter 语义(可选段、`S` 小数位、`zzz`、5 字母文本字段报错) | 静默错值 | 大(BE 解析器) |
| P2 | `timestamp_seconds/millis/micros`、`to_timestamp(数值)`:BE `spark_micros_to_timestamp` | 静默错值 | 中 |
| P3 | `unhex`、`to_binary(hex/base64)`、BINARY 的 `lpad/rpad`:BE `spark_unhex`、`spark_binary_pad` | 静默错值 | 中 |
| P5 | STRING 参数的原生函数收到 BOOLEAN/FLOAT/DOUBLE 时用 Spark 的字符串形式;ANSI 下 STRING 转数值用 Spark 的 ANSI 转换(泛化 B3) | 静默错值 / 应报错 | 中(需要一个通用钩子) |
| P7 | GROUPING SETS 里交换律等价的表达式规范化 | 静默错值 | 中 |
| P6 | 只有空分组集时的检查 | 应报错 | 小 |
| P4、P8–P15 | 第 3.2 节 | 应报错 | 各小 |
| P16 | 不带 OVER 的 `first(x)`、`last(x)`(语法备选 #first/#last 无 visitor,SparkUnsupportedException;Spark 执行) | Spark 执行、方言报错 | 小 |

### 7.2 需要人定

- **H0(B0)**:已按人定只修 Spark 方言;原生方言的残余风险见第 0.4 节，是否另立原生修复(BE 防御 + gtest)由人定。
- **H1(R10)**:USING 连接的 `t.*` 与 `t.k`,需改原生 QueryAnalyzer/SelectAnalyzer/RelationTransformer。改，还是写进已知差异?
- **H2(R8 UNION)**:4.2 ANSI 下集合运算的类型推导(STRING 与数值取 BIGINT 并按 ANSI 转换)需要原生 QueryAnalyzer 加一行钩子。
- **H3(P1)**:`to_timestamp` 模式语义是静默错值且面广，是否进发布里程碑(第 29 批门禁前)?
- **H4**:B0a 让本方言不能折叠的常量百分比(`sqrt(0.25)` 等)报 not supported(Spark 执行)。接受，还是要求扩充 `SparkConstantDouble`
  覆盖常见数学函数?
