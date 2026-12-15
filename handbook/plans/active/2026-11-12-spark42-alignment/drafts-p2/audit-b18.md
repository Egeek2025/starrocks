# 第 18 批审计：计算语义与结果类型对齐(M1–M8、S1–S11、V10)

审计代理 2026-12-15 写。基线 HEAD `a5f020b4c4b`(施工说明写的 `a6863bd9be3` 之后的分支头),集群 b16fix2。构建名 `b18fix`。
施工说明 `batch18-semantics-types.md`;编号沿用 `audit-b17.md` 第 4.2、4.3 节。**没编译、没跑 mvn/gtest、没提交**;
集群只读连过(探针逐条跑,未建删任何对象);本机 Spark 3.5.2 / 4.2.0 跑了新探针组与 matrix_edges(只跑 Spark)。

## 1. 结论

- 1.1 计算语义:M1(NaN 比较)、M2/S4(greatest/least 的 NaN 与负零)、M4(BOOLEAN/DATE/TIMESTAMP 操作数拒绝)、M5(DATE/TIMESTAMP
  转数值与 BOOLEAN)、S5(字符串一元负号)已改，与 Spark 3.5/4.2、LEGACY/ANSI 实测一致。M1 有两处按推荐**不跟随**(列与非 NaN
  常量比较、跨表等值即连接键),GROUP BY/DISTINCT/JOIN/ORDER BY/max/min/sort_array/array_max 的 NaN 与 -0.0 规范化也不在本批，
  记为已知差异(第 4.1 节、第 7 节 1–3)。S6(percentile_cont 负零)根因在原生插值，推荐不改(4.6)。
- 1.2 结果类型:M3/S1(FLOAT 算术保持 FLOAT)、S2、S7(含 EXTRACT/date_part SECOND 为 DECIMAL(8,6),施工说明以为是 INT)、
  S8、S9、S10 已改。S8 的 INT 转换会让原生 `PushDownPredicateRankingWindowRule` 认不出 `rn <= N`,丢掉分区 TopN;
  **改了这一个原生优化规则**让它看穿 `CAST(rn AS INT)`(第 5.2 节)。
- 1.3:M7、S11、V10 的 harness 修好(M7 本机两版本实测 `0000-12-31`);M8 查了源码：**是 Spark 4.2 换到 Scala 2.13 带来的
  问题,Spark 自己的 Decimal 代码 3.5 与 4.2 相同**(第 4.12 节),按推荐不跟随;M6 按说明记已知差异，没动。
- 集群实测顺带发现一个**原生 SR 的结果错误**(与方言无关，不在本批范围):DOUBLE 列等值自连接在开着全局 runtime filter
  时丢行(第 9 节),建议另开问题单。

## 2. 改动清单

FE main(`fe/fe-core/src/main/java/com/starrocks/`):

| 文件 | 改动 |
|---|---|
| `connector/parser/spark/function/SparkFloatingComparisons.java`(新) | Spark 的 FLOAT/DOUBLE 比较：`= <=> != < <= > >=`、IN、BETWEEN、简单 CASE;改写成原生谓词加 `x != x` NaN 测试 |
| `connector/parser/spark/function/SparkResultTypes.java`(新) | 日期部件 INT、grouping() TINYINT、排名窗口函数 INT 的显式 CAST |
| `connector/parser/spark/SparkDialectHooks.java` | afterVisit 接上面两个类(BinaryPredicate、BetweenPredicate、CaseExpr、IN、FunctionCallExpr、AnalyticExpr) |
| `connector/parser/spark/SparkExprBuilder.java` | `EXTRACT(SECOND ...)` 改成分析期标记;字符串转整型折叠结果 `asFoldedConstant()`(S2) |
| `connector/parser/spark/function/SparkDateTimeFunctions.java` | `date_part('second'/'s'/'sec'/'seconds'/'secs', x)` 改成同一标记 |
| `connector/parser/spark/function/SparkFunctionRewriter.java` | greatest/least 浮点走 spark_greatest/least;BOOLEAN 算术与一元函数拒绝;FLOAT `+ - *`、一元负号、`%`、pmod 的类型;字符串一元负号;DATE/TIMESTAMP CAST;DOUBLE→FLOAT CAST;size(NULL) INT;EXTRACT SECOND;nullif、map 查找、ANSI IN 用 Spark 等值 |
| `connector/parser/spark/function/SparkFunctionAlignment.java` | 18 个名字移出 PROVEN_EQUIVALENT;max/min/array_max/array_min 进 ACCEPT_DOCUMENTED |
| `catalog/FunctionSet.java`(原生) | 4 个常量 SPARK_GREATEST、SPARK_LEAST、SPARK_DOUBLE_TO_FLOAT、SPARK_TIMESTAMP_TO_MICROS |
| `sql/optimizer/rule/transformation/PushDownPredicateRankingWindowRule.java`(原生) | 谓词左边接受 `CAST(窗口列 AS INT)`;常量非 BIGINT 时先转 BIGINT |

BE:`be/src/exprs/spark_math_functions.{h,cpp}`(spark_greatest/least<FLOAT/DOUBLE>、spark_double_to_float)、
`be/src/exprs/spark_date_functions.{h,cpp}`(timestamp_to_micros)、`gensrc/script/spark_functions.py`(400183–400188,核对过
未占用)。

测试:`SparkB18SemanticsTest.java`(新,17 例)、`SparkB16LeftoversTest.java`(两处类型断言随 M3/S1 改)、
`be/test/exprs/spark_ansi_functions_test.cpp`(2 例)、`be/test/exprs/spark_date_functions_test.cpp`(1 例)、
`test/sql/test_spark_b18_semantics/T/test_spark_b18_semantics`(新，无 R)。

工具与登记:`tools/spark-compat/diff/probes/b18_semantics.sql`(新,112 条)、`tools/spark-compat/diff/run.py`(S11、V10)、
`tools/spark-compat/diff/src/SparkDiff.java`(M7)、`tools/spark-compat/golden/function_status.csv`(max、min 两行，保持 CRLF)、
`docs/en/sql-reference/Spark_sql_dialect.md`、`plan-audit/toggle-fixes-q.py`(新,Q1–Q19)、`cycle/cycle.sh`(支持 Q 项)、
`research/evidence-b18/`(Spark 四份、SR b16fix2 现状三份)。allowlist 没动。

## 3. 实测要点(evidence-b18)

新探针组 `b18_semantics` 112 条，本机 Spark 3.5.2 与 4.2.0 各跑 LEGACY(ansi=false)与 ansi=true 四遍(`spark-*.txt`);SR 现状
用只读连接逐条跑(`sr-b16fix2-*.txt`)。决定设计的事实:

1. NaN:`NaN = NaN`、`NaN <=> NaN` 真，`NaN > 任何非 NaN` 真,`-0.0 = 0.0`;两版本、两模式一致(b18_nan_cmp_*)。简单 CASE、
   nullif、IN、BETWEEN 都按 EqualTo/LessThan 同一顺序(b18_nan_case_simple、b18_nan_nullif、b18_nan_in、b18_nan_between)。
2. GROUP BY/DISTINCT/JOIN 把 -0.0 与 0.0、所有 NaN 归一;ORDER BY 里 NaN 最大;max 取 NaN;array_max(1, NaN) 为 NaN
   (b18_nan_group/distinct/join/order_*/minmax/array_max)。SR:-0.0 与 0.0 分两组,distinct 8 对 7,max 为 Infinity。
3. greatest/least:NaN 最大，平局保留**先出现的参数**(`least(-0.0, 0.0)` -0.0、`least(0.0, -0.0)` 0.0);NULL 跳过。另外
   Spark 优化器会把同一投影里交换律等价的 greatest/least 复用一个结果(b18_gl_zero_col3 的伪影),不复刻,T 文件避开。
4. BOOLEAN 算术:一侧 BOOLEAN 为 BINARY_OP_DIFF_TYPES(另一侧按 Spark 类型名:裸整数 INT、div 的 BIGINT、字符串 LEGACY 下
   DOUBLE、NULL 为 VOID);两侧 BOOLEAN、或 ANSI 下 BOOLEAN 配字符串为 BINARY_OP_WRONG_TYPE,所需类型按运算符不同。一元负号、
   abs、negative、positive 为 UNEXPECTED_INPUT_TYPE("Parameter 1" 3.5 / "The first parameter" 4.2)。
5. CAST(DATE AS 数值/BOOLEAN):LEGACY NULL;ANSI 报 CAST_WITH_FUNC_SUGGESTION(BOOLEAN 为 CAST_WITH_CONF_SUGGESTION);TRY_CAST
   在两模式都报错。CAST(TIMESTAMP AS DOUBLE) = 微秒/1e6(会话时区,`-28800.000001`);FLOAT 先算 DOUBLE 再收窄;DECIMAL 3.5 经
   DOUBLE、4.2 用精确微秒(DECIMAL(38,6) 的 9999-12-31 23:59:59.999999:3.5 `253402272000.000000`,4.2
   `253402271999.999999`);BOOLEAN 为微秒 != 0(ANSI 报错)。SR 原来按 `yyyyMMddHHmmss` 数字算(`19860504023000`)。
6. FLOAT:LEGACY 下 FLOAT 与整型 `+ - * %`、一元负号、pmod 为 FLOAT,ANSI 下 FLOAT 配整型为 DOUBLE,FLOAT 配 FLOAT 恒为 FLOAT,
   `/` 恒 DOUBLE;FLOAT 最大值 `* 2` 为 Infinity(b18_fl_max)。CAST(DOUBLE AS FLOAT) 越界为 Infinity(ANSI 也是)。
7. 类型:year/month/day/dayofmonth/hour/minute/second 及 EXTRACT/date_part 同名字段 INT;**EXTRACT(SECOND)、date_part('second')
   为 DECIMAL(8,6)**(带小数,DATE 为 0.000000);row_number/rank/dense_rank/ntile INT;grouping TINYINT、grouping_id BIGINT;
   size(NULL) INT(ANSI 下 NULL 也是 INT);`CAST('0' AS BIGINT) + 1` BIGINT。INT 结果溢出按 Java 回绕(b18_parts_overflow、
   b18_win_overflow)。
8. M7:SparkDiff 原来用 `java.sql.Date.toLocalDate()`,它取"纪元年"不看 BC,公元前 1 年打成 0001。改后本机两版本
   `me_date_min_sub_*` 都是 `0000-12-31`(与 SR 一致)。

## 4. 各项根因与设计

### 4.1 M1:NaN 比较

根因：原生 BinaryPredicate 是 IEEE 比较(NaN 与谁都不等、不大不小)。

设计:`SparkFloatingComparisons` 在 afterVisit 改写带 Spark 语义的谓词，替换节点都是原生节点(不带方言上下文，所以视图存的
就是原生 SQL,别的会话读回语义不变)。按两侧"已知值"分类(常量折叠成 NaN / 普通数 / NULL / 未知):

- 两侧都是常量：直接折叠成 BoolLiteral(普通数对普通数保持原生)。
- 一侧常量 NaN:改写成另一侧的 NaN 测试(`x = NaN` → `x != x`;`x < NaN` → `x = x`;`x <= NaN` → `x = x OR x != x`(非 NULL)等)。
- 一侧常量普通数(`x > 1.5`):**保持原生**(推荐，待确认 1)。理由：这是最常见的过滤，原生谓词能下推到存储层做 zone map/
  分区裁剪，改成 OR 就失去下推;代价是 NaN 行在 `x > k`/`x >= k` 上为 false(Spark 为 true),`x < k`、`x = k`、`x != k` 两边一致
  (`NaN != k`:原生 IEEE 为 true,Spark 也是 true)。
- 两侧都非常量：同一关系内改写成 `x = y OR (x != x AND y != y)` 一类(见类注释);跨关系的 `=`/`<=>`(两侧列来自不相交的表别名)
  **保持原生**,保住哈希连接(推荐，待确认 2);含非确定函数的保持原生(不能重复求值)。
- IN:已知数/NULL 项留在原生 IN 里，NaN 项变 NaN 测试，其余项逐个 Spark 等值后 OR;NOT IN 外取 NOT。BETWEEN 两端都是已知数时
  保持原生。简单 CASE 改成搜索式 CASE。nullif、`map(...)[k]`(audit-b16 7.1(b))、ANSI IN 的展开都改用同一等值。

已经一致的：两侧都不是浮点(整型、DECIMAL、字符串比较)、`x != 常量`、NULL 参与的比较。

不在本批(已知差异，待确认 3):GROUP BY、DISTINCT、JOIN 键、ORDER BY、max/min、sort_array、array_max/array_min 的 NaN 与 -0.0
规范化。这些在原生算子(哈希、排序、聚合状态)里，改要动 BE 的哈希/比较或在 FE 包一层规范化(`if(x = 0, 0.0, x)` 之类)且影响
下推与性能，量级比本批大;推荐单开一批。相应地 max、min、array_max、array_min 从 PROVEN_EQUIVALENT 移到 ACCEPT_DOCUMENTED,
CSV 的 max、min 两行改 accept_documented(array_max/min 不在 CSV)。

### 4.2 M2/S4:greatest/least

根因：方言把 greatest/least 改写成 `array_max/array_min(array(...))`,原生用 `<` 比较:NaN 只有在第一个时才赢，平局取后者。
设计：公共类型是 FLOAT/DOUBLE 时改调新 BE 函数 `spark_greatest/spark_least`(变参，跳过 NULL,NaN 最大,-0.0 = 0.0,只有严格
更大/更小才替换);其他类型仍走 array_max/array_min。

### 4.3 M4:BOOLEAN/DATE/TIMESTAMP 操作数

根因：原生算术把 BOOLEAN 当 0/1、把 DATE/TIMESTAMP 当 yyyyMMdd 数字。设计:`rewriteArithmetic` 遇 BOOLEAN 操作数按第 3 节第
4 条报错(错误类与文案对齐实测);一元负号、abs、negative、positive 统一 `checkNumericOperand`。`+x` 在解析期被丢掉，所以
`+b` 仍被接受(记已知差异,positive(b) 会报错);div 的两 BOOLEAN 文案没实测(按 IntegralDivide 的输入类型写)。

### 4.4 M5:DATE/TIMESTAMP 转数值与 BOOLEAN

根因：同上，原生 CAST 用数字形式。设计:`temporalToNumber`(rewriteSparkCast 里，在 complexToString 之后):DATE → 类型化 NULL
(整型目标仍由解析期标记 rewriteCastSource 处理,ANSI 下该处报错);TIMESTAMP → 新 BE 函数 `spark_timestamp_to_micros`
(会话时区墙钟当作瞬间，与 spark_timestamp_to_bigint 同一换算)再做原生 DOUBLE 运算;DECIMAL 3.5 用
`spark_cast_decimal(DOUBLE)`,4.2 用 `micros(DECIMAL(18,0)) * 0.000001` 再 spark_cast_decimal;TRY_CAST 用 TRY 模式;
TRY_CAST(TIMESTAMP AS 整型)走已有 spark_timestamp_to_* 的 null_on_overflow。

### 4.5 M3/S1:FLOAT 保持 FLOAT

根因：原生 `+ - *` 把 FLOAT 提升为 DOUBLE 并返回 DOUBLE;原生 CAST(DOUBLE AS FLOAT) 越界返回 NULL,所以不能直接收窄。
设计：新 BE 函数 `spark_double_to_float`(Java 的 d2f:舍入到最近偶数，越界成 ±Infinity,NaN 保留)。`+ - *` 两个 FLOAT 的积/和
先按 DOUBLE 精确算再收窄，结果与 FLOAT 运算逐位相同(53 ≥ 2·24+2);整型操作数先按 Spark 转成 FLOAT(大整数会舍入)。一元负号
FLOAT 为 `spark_double_to_float(negative(CAST(f AS DOUBLE)))`;`%` 与 pmod 只改结果类型(ANSI 下 FLOAT 配整型为 DOUBLE)。列的
CAST(DOUBLE AS FLOAT) 也改走 spark_double_to_float(常量仍原生，规划器用 Java 收窄折叠)。乘法仍是原生 MulOp,负零差异
(audit-b16 4.1)不变。

### 4.6 S6:percentile_cont 负零

根因(读码):原生 percentile_cont 的插值 `junior + (u - index) * (senior - junior)`,两个 -0.0 时 `-0.0 + 0.0 * 0.0 = +0.0`;
另外 -0.0/0.0 平局时排序不稳定，取哪个也不定。推荐不改原生(改公式会影响默认方言的 percentile_cont,收益只是负零的符号),
记已知差异(文档已写)。

### 4.7 S2

根因：解析期把 `CAST('0' AS BIGINT)` 折成裸 `IntLiteral(0, BIGINT)`,`sparkIntegralType` 按"裸整数字面量按值定类型"当成 INT,
于是 `+ 1` 成 INT。设计：折叠结果加 `asFoldedConstant()`(与 SparkFunctionRewriter 里其他折叠一致)。

### 4.8 S5

根因：非常量字符串的一元负号走 `(-1) * CAST(s AS DOUBLE)`,原生乘法零得 +0.0。设计：改成 `negative(CAST(s AS DOUBLE))`(常量
仍走乘积，规划器按 IEEE 折叠，实测已一致)。

### 4.9 S7:日期部件

原生 year 为 SMALLINT,month/day/hour/minute/second 为 TINYINT。设计:`SparkResultTypes.castFunction` 对带 Spark 语义的这些调用
加显式 `CAST(... AS INT)`;dayofweek 等原生已是 INT 的不动。EXTRACT/date_part 的 SECOND 不是 second(x):Spark 是
SecondWithFraction,DECIMAL(8,6)。实现:`second(ts) * 1000000 + pmod(spark_timestamp_to_micros(ts), 1000000)` 得分内微秒，转
DECIMAL(18,0) 乘 0.000001 再 CAST 成 DECIMAL(8,6),外包恒等 coalesce。

### 4.10 S8、S9、S10

S8:`castAnalytic` 给 row_number/rank/dense_rank/ntile 包 `CAST(... AS INT)`(count 等其他窗口函数原生与 Spark 已一致)。S9:
grouping() 转 TINYINT,grouping_id 原生已是 BIGINT。S10:`ifnull(NULL, -1)` 的 -1 原来按值成 TINYINT,改 INT 字面量。

### 4.11 M7、S11、V10(harness)

- M7:`SparkDiff.prolepticDate` 用 GregorianCalendar 读 ERA,BC 年换算成 `1 - year`;格式化用 `uuuu`。Timestamp 同样处理。
- S11:`strict_types_match`:Spark 类型里的 `void` 位置匹配 SR 的任意类型(SR 没有 NULL 列类型，值比较照常查 NULL)。
- V10:`--view-check` 的直接执行与视图回读行不等时，先按类型、按组的容差(aggregates/window 1e-7,其余 1e-9,与常规比较
  一致)比较，相等就记 `text_only: true` 不算问题。

### 4.12 M8:Spark 4.2 的 DECIMAL(38,0) 取负

查源码(本机 `onedata-worktrees/spark-4.2`,v4.2.0-rc6,与 `spark-src-3.5.2` 对比):`UnaryMinus` 对 DECIMAL 调
`Decimal.unary_-`,`Decimal.unary_-` 是 `Decimal(-decimalVal, precision, scale)`,**两版本逐字相同**。差别在 Scala 标准库:
`javap -c` 看 `scala.math.BigDecimal.unary_$minus`,Spark 3.5.2 自带的 scala-library 2.12.18 是 `bigDecimal.negate()`,4.2.0
自带的 2.13.18 是 `bigDecimal.negate(mc)`,`mc` 默认 `MathContext.DECIMAL128`(34 位有效数字)。38 个 9 取负先被舍成
`-1.000…E+38`(34 位),再放回 DECIMAL(38,0) 时溢出，即实测的 `NUMERIC_VALUE_OUT_OF_RANGE ... rounded half up from
-1.0E+38`。所以这是 Spark 4.2(Scala 2.13)自身的问题，不是有意的语义;同理 abs 一个负的 38 位数也会这样(正数 abs 返回自身，
实测不报错),有效数字 35–38 位而不进位的值会被**静默舍入**(推断，未实测)。维持推荐：不跟随，记已知差异。

## 5. 影响面

### 5.1 原生文件

- `FunctionSet.java`:只加常量。
- `PushDownPredicateRankingWindowRule.java`:见 5.2。
- BE 新函数只被方言改写调用;gensrc 新 ID 400183–400188。

### 5.2 改结果类型的下游影响(施工说明 1.2 末条)

- **排名函数 INT 与分区 TopN**:`rn <= N` 变成 `CAST(rn AS INT) <= N`,原生规则只认窗口列本身，会丢分区 TopN(每组前 N 的查询
  要排全部行)。改规则：左边可以是 `CAST(窗口列 AS INT)`;常量为 INT 时转 BIGINT 取值。正确性:SR 的 BIGINT→INT CAST 越界为
  NULL,谓词为假，所以 TopN 留下的行与谓词留下的行相同，对默认方言是纯增益(只有用户自己写 `CAST(rn AS INT)` 才会命中)。
  `PushDownLimitRankingWindowRule`(`ORDER BY rn LIMIT n`)没改，排序键成了 CAST 列，可能不再命中(待确认 5)。Spark 的 INT
  row_number 超过 2^31 行会回绕,SR 的 CAST 得 NULL,单分区 21 亿行以上才有差别(不处理)。
- **视图**:新视图存显式 CAST/新函数，列类型即 Spark 类型(INT、TINYINT、FLOAT、DECIMAL(8,6));旧视图读回仍是旧类型，要重建
  (文档已写)。物化视图同理;已有物化视图的改写匹配可能因表达式多了 CAST 而不命中(新查询与旧 MV 定义不同),待确认 6。
- **CTAS**:`CREATE TABLE AS SELECT year(d) ...` 建出 INT 列(原 SMALLINT),`row_number()` 建 INT(原 BIGINT),FLOAT 算术建
  FLOAT(原 DOUBLE),EXTRACT SECOND 建 DECIMAL(8,6)(原 TINYINT)。与 Spark 建表一致。
- **溢出**:INT 结果参与算术按 Spark 的 INT 规则(spark_add/multiply 回绕或 ANSI 报错):`year(d) * 1000000`、`rn * 2147483647`
  在 Spark 与现在都回绕;原来 SR 用 SMALLINT/BIGINT 算，结果不同。FLOAT 结果越界为 Infinity(原来 DOUBLE 不越界)。
- **计划文本**:投影多出 `CAST(year(...) AS INT)`、`spark_double_to_float(...)`、`spark_greatest(...)`、NaN 测试的 OR;
  `WHERE year(dt) = 2026` 变 `CAST(year(dt) AS INT) = 2026`。原生 ReduceCastRule 能否把加宽 CAST 去掉、分区裁剪是否仍命中，
  没核对(待确认 6)。浮点列两两比较变 OR 后不能再作等值连接/下推条件(同表内比较才改，跨表等值保持原生)。
- **结果值变化**(默认方言不变):Spark 方言下 NaN 比较、greatest/least、BOOLEAN 算术(现在报错)、DATE/TIMESTAMP CAST、FLOAT
  算术精度、字符串负号、EXTRACT SECOND 的值都变了，都是向 Spark 靠拢。已有视图不受影响(存的是旧的原生表达式)。

## 6. 测试与撤改

### 6.1 FE `SparkB18SemanticsTest`(17 例)

testComparisonsOfNaN、testAJoinKeyStaysNative、testInBetweenAndSimpleCaseOfNaN、testNullifAndMapLookupOfNaN、
testGreatestLeastOfFloatingValues、testBooleanArithmeticIsRejected、testUnaryOperandTypesAreChecked、testDateAndTimestampCasts、
testDoubleToFloatCast、testUnaryMinusOfAStringKeepsTheSign、testFloatArithmeticKeepsFloat、
testFoldedStringCastKeepsItsIntegralType、testResultTypes、testIntRankingColumnKeepsThePartitionTopN、
testExtractSecondHasTheFraction、testViewsKeepTheSemantics、testTheDefaultDialectIsUnchanged。另改 `SparkB16LeftoversTest`
两处(`te * -1`、`cast(tf as float) * -1` 在 3.5 为 FLOAT,`-te` 为 FLOAT)。

### 6.2 BE gtest

`SparkFloatingGreatestLeastTest.nanZeroAndNull`、`SparkDoubleToFloatTest.javaNarrowing`(spark_ansi_functions_test.cpp);
`SparkDateFunctionsTest.timestampToMicros`(spark_date_functions_test.cpp,Asia/Shanghai,含 0001-01-01 的 LMT 值
`-62135625943000000`,取自 me_ts_min_castdbl 实测)。

### 6.3 test/sql `test_spark_b18_semantics`

表 t18 六行(0.0、-0.0、NaN、Infinity/FLOAT 最大值、1.5、NULL,字符串存值经视图 t18v 转 DOUBLE/FLOAT),3.5、3.5 ANSI、4.2、
4.2 默认 ANSI、默认方言五段。期望值写在注释里(探针名或"derived"),已知差异写 "known difference: SR ..."。没有 R,由实施者录。

### 6.4 撤改 `toggle-fixes-q.py`

| 项 | 撤掉什么 | 应变红 |
|---|---|---|
| Q1 | 浮点比较 | testComparisonsOfNaN、testAJoinKeyStaysNative |
| Q2 | IN、BETWEEN、简单 CASE | testInBetweenAndSimpleCaseOfNaN |
| Q3 | nullif、map 查找 | testNullifAndMapLookupOfNaN |
| Q4 | 浮点 greatest/least | testGreatestLeastOfFloatingValues、testViewsKeepTheSemantics |
| Q5 | BOOLEAN 算术 | testBooleanArithmeticIsRejected |
| Q6 | 一元操作数检查 | testUnaryOperandTypesAreChecked |
| Q7 | DATE/TIMESTAMP CAST | testDateAndTimestampCasts、testViewsKeepTheSemantics |
| Q8 | DOUBLE→FLOAT CAST | testDoubleToFloatCast |
| Q9 | 字符串负号 | testUnaryMinusOfAStringKeepsTheSign |
| Q10 | FLOAT 算术、负号、ANSI pmod | testFloatArithmeticKeepsFloat、testViewsKeepTheSemantics、SparkB16LeftoversTest |
| Q11 | S2 | testFoldedStringCastKeepsItsIntegralType |
| Q12 | 日期部件、grouping 类型 | testResultTypes、testViewsKeepTheSemantics |
| Q13 | 排名函数类型 | testResultTypes |
| Q14 | size(NULL) | testResultTypes |
| Q15 | EXTRACT/date_part SECOND | testExtractSecondHasTheFraction |
| Q16(BE) | spark_greatest/least 的比较 | SparkFloatingGreatestLeastTest.* |
| Q17(BE) | spark_double_to_float 越界 | SparkDoubleToFloatTest.* |
| Q18(BE) | timestamp_to_micros 的小数 | SparkDateFunctionsTest.timestampToMicros |
| Q19 | 排名规则看穿 CAST | testIntRankingColumnKeepsThePartitionTopN |
| Q20(第二轮) | DateLiteral 微秒比较 | DateLiteralTest.testCompareKeepsMicroseconds、testTimestampLiteralsAMicrosecondApartStayApart |

本机副本上全量 off→on 与 Q1–Q19 逐项 off→on 往返后文件 md5 不变;所有旧 toggle(c、e–p)锚点仍各出现一次(d、e5 与本批
无关、状态同上一批)。

## 7. 待需求负责人确认

1. **`x > 常量` 保持原生**(4.1):NaN 行在 `x > k`/`x >= k` 上为 false,Spark 为 true(b18_nan_cmp_const_rhs 第 1、2 列)。推荐
   保持(保住存储层下推)。若要跟随，可改成 `x > k OR x != x`,代价是这类谓词不再下推。
2. **跨表等值保持原生**:NaN 连接键不匹配(Spark 匹配),推荐保持(否则哈希连接变嵌套循环)。
3. **GROUP BY/DISTINCT/JOIN/ORDER BY/max/min/sort_array/array_max 的 NaN、-0.0 规范化**不在本批，推荐单开一批(BE 改动)。
4. **S6** percentile_cont 负零不改原生(4.6)。
5. `ORDER BY rn LIMIT n`(PushDownLimitRankingWindowRule)可能因 CAST 不再命中，本批没改;看 wide 与计划，如有回归再补。
6. 日期部件包 CAST 后，`WHERE year(dt) = 2026` 的分区裁剪、已有物化视图改写是否仍命中，没核对。推荐实施者在 wide 之外，
   对集群跑一次 `EXPLAIN` 对比(第 10.10 节末)。若裁剪丢失，可在 SparkResultTypes 里把谓词位置的日期部件留原生类型(会让
   类型在谓词与投影里不一致)或在优化器补去 CAST,需要决定。
7. EXTRACT SECOND 用 DECIMAL(8,6)(实测)而非施工说明写的 INT。
8. Spark greatest/least 的 CSE 伪影不复刻。
9. M8、M6 记已知差异(源码结论见 4.12)。
10. 跨表的判定只看列的表别名(`TableName`),子查询别名、CTE、没有列的一侧都按"不是不同关系"处理，即改写。

## 8. 编译风险与没把握的地方

- 没编译。新代码用到的 API:`IntLiteral.asFoldedConstant()`(同文件已有用法)、`SparkExprs.cast/cmp/sparkFn`、
  `TypeFactory.createDecimalV3NarrowestType`、`ConstantOperator.castTo`、Java 模式匹配 `instanceof X x &&` 前加 `false &&`
  (撤改态)。BE 用 `ColumnBuilder`/`ColumnViewer`/`ColumnHelper::is_all_const`,与相邻函数相同。
- `SparkFloatingComparisons` 的 NaN 测试依赖分析后的子节点类型是 FLOAT/DOUBLE;字符串与 DOUBLE 比较(`x = s`)要等隐式 CAST
  插入后才是 DOUBLE,我按 afterVisit 时子节点已转好写的，没跑过。
- `SparkB16LeftoversTest` 的改动假设该类的会话 ANSI 为 default(3.5 关、4.2 开);若不是,`te * -1` 的类型断言会错。
- `testResultTypes` 里 `date_part('month', ti)` 期望 CastExpr:依赖原生 date_part 改写成 month() 后再进 afterVisit;
  `extract(year from th)` 同理。没跑过，若原生改写后的节点不带 Spark 语义，这两条会失败(值仍对，只是类型)。
- `testIntRankingColumnKeepsThePartitionTopN` 断言 `partition limit: 3` 的文本格式取自 PlanFragmentWithCostTest。
- T 文件注释里标 "derived" 的值是我按规则推出来的，没在 Spark 上跑原 SQL;b18_parts_overflow 一条的派生值见注释。
- `booleanArithmetic` 里 `sqlOf(node)` 打印字符串字面量带引号,Spark 打印不带(`(c_bool + 1)`),文案细节可能不全等。
- run.py 改动本机 `python3 test_allowlist.py` 25 例通过;`strict_types_match` 手工验过 5 个例子;M7 两版本实测通过。

## 9. 集群实测的原生缺陷(不在本批)

只读查询 harness 表 `diff_edges`(b16fix2,默认方言也复现):

- `SELECT a.id, b.id FROM diff_edges a JOIN diff_edges b ON a.c_double = b.c_double` 只返回 5-5、8-8(应有 1-1、2-2、…10-10 等
  8 行以上);`set enable_global_runtime_filter = false` 后正常。`c_bigint` 列同样。推测 NaN 污染了 runtime filter 的 min/max。
  **这是原生 SR 的结果错误**,建议需求负责人另开问题单(与本批改动无关，本批没碰)。
- -0.0 与 0.0 哈希不同，等值连接两者不匹配(Spark 匹配),属待确认 3。
- `c_double <=> c_double` 对 NaN 行返回 1(优化器把 `x <=> x` 化简成真),与 Spark 一致但原因是化简。
- `c_double IN (CAST('NaN' AS DOUBLE), 1)` 原生报 `VectorizedInPredicate value not const`(CAST 后的 NaN 常量没折叠);本批的
  IN 改写把 NaN 项拿出 IN 列表，绕开了它。

## 10. 实施者清单(第 18 批，构建名 b18fix)

所有命令在 dev03 上执行，工作树 `/home/app/workspaces/starrocks/sr-worktrees/port41`,目录是其中的 `$PLAN`
(`PLAN=handbook/plans/active/2026-11-12-spark42-alignment/drafts-p2`)。只用固定入口。任何一步和期望不符，贴出原文并写 STOP。

### 10.1 sync

```bash
cd $PLAN
./cycle/cycle.sh sync
./cycle/cycle.sh sync --check
# 期望:SYNC OK。本批在同步前缀内新增或变化的文件:fe/fe-core main 9(含新 SparkFloatingComparisons.java、
#   SparkResultTypes.java,原生 FunctionSet.java、PushDownPredicateRankingWindowRule.java)、test 2(含新
#   SparkB18SemanticsTest.java)、be/src 4、be/test 2、gensrc/script 1、plan-audit 的 toggle-fixes-q.py 1。贴出 files 数
# STOP:超过 50MB、sha256 不一致
```

### 10.2 be-ut(绿)

```bash
./cycle/cycle.sh be-ut "SparkFloatingGreatestLeastTest.*:SparkDoubleToFloatTest.*:SparkDateFunctionsTest.*:SparkDateFunctionsNoStateTest.*:SparkAnsiArithmeticTest.*:SparkRoundingTest.*" b18-be-green
# 期望:0 FAILED;含 nanZeroAndNull、javaNarrowing、timestampToMicros
# STOP:编译失败(贴前 30 行，不要自己改代码);任何 FAILED
```

### 10.3 fe-ut(绿)

```bash
./cycle/cycle.sh fe-ut "SparkB18SemanticsTest,SparkB16LeftoversTest,SparkFunctionDispositionTest,SparkFunctionAlignmentTest,SparkTypeCoercionTest,SparkTypeCoercionFunctionTest,SparkTypeCoercionResultTypeTest,SparkFunctionTest,SparkFunctionSemanticsTest,SparkVersionAlignmentTest,SparkViewStoredTypeTest,SparkOutputColumnNameTest,SparkParserBasicTest,SparkAnsiArithmeticRewriteTest,SparkDateArithmeticTest,SparkP0FunctionsTest,SparkP1FunctionsTest,SparkQueryExtTest,SparkVersion42ParserTest,SparkVersion42PlanTest,SparkExprSnapshotTest,SparkConstantFoldingTest" b18-green
# 期望:0 failures、0 errors;SparkB18SemanticsTest 17 例
# STOP:编译失败(贴前 30 行);某个类 Tests run 0;新用例以外的类出现失败(贴出，不要改)
```

### 10.4 revert(先红，逐项)

```bash
for q in Q1 Q2 Q3 Q4 Q5 Q6 Q7 Q8 Q9 Q11 Q12 Q13 Q14 Q15 Q19; do ./cycle/cycle.sh revert "SparkB18SemanticsTest" "$q" || break; done
./cycle/cycle.sh revert "SparkB18SemanticsTest,SparkB16LeftoversTest" Q10
./cycle/cycle.sh revert-be "SparkFloatingGreatestLeastTest.*" Q16
./cycle/cycle.sh revert-be "SparkDoubleToFloatTest.*" Q17
./cycle/cycle.sh revert-be "SparkDateFunctionsTest.timestampToMicros" Q18
# 锚点附近改过的旧项各撤一次，确认仍能变红
./cycle/cycle.sh revert "SparkB16LeftoversTest" P2
./cycle/cycle.sh revert "SparkB16LeftoversTest" P11
# 期望：每轮 RED / REVERT OK 或 REVERT-BE OK;贴出每轮失败用例名，与 6.4 的表对照
# STOP:NOT RED;REVERTED 残留
```

全量链(本机副本已往返验证，含 -q.py):

```bash
./cycle/cycle.sh revert "SparkB18SemanticsTest,SparkB16LeftoversTest"
# 期望：两个 RED、REVERT OK
# STOP:toggle off/on 失败(锚点在 hpdev 树上与本机不同，立刻报告)
```

### 10.5 wide

```bash
./cycle/cycle.sh fe-ut "**/connector/parser/spark/**/*Test,**/sql/analyzer/**/*Test,**/sql/plan/*Test,**/sql/optimizer/**/*Test" b18-wide
# 期望：与上一批 wide(b16-2-wide)比新增失败为 0。sql/optimizer 下与排名窗口(PartitionTopN、rank、row_number)相关的
#   用例单独列出(本批改了 PushDownPredicateRankingWindowRule);Spark 方言里断言 SMALLINT/TINYINT/BIGINT/DOUBLE 类型、
#   array_max、NaN 比较的失败单独标出(第 8 节)
# STOP:新增失败
```

### 10.6 checkstyle

```bash
./cycle/cycle.sh checkstyle
# 期望:rc=0,0 violations
```

### 10.7 构建 b18fix

```bash
./cycle/cycle.sh build b18fix
# 期望：三个 sha 前缀;fe-core 与 starrocks_be 都变了
```

### 10.8 deploy

```bash
./cycle/cycle.sh deploy b18fix
./cycle/cycle.sh status
# 期望：集群 sha 与 stage/b18fix 一致;FE、BE 进程启动时间晚于制品
```

### 10.9 test/sql

```bash
./cycle/cycle.sh sql-record sql/test_spark_b18_semantics
./cycle/cycle.sh sql sql/test_spark_b18_semantics
./cycle/cycle.sh sql sql/test_spark_b16_leftovers
./cycle/cycle.sh sql sql/test_spark_b15_leftovers
./cycle/cycle.sh sql sql/test_spark_b14_p1_functions
./cycle/cycle.sh sql sql/test_spark_b13_p0_functions
./cycle/cycle.sh sql sql/test_spark_b9_agg_pushdown
./cycle/cycle.sh sql sql/test_spark_b9_rounding
# test_spark_b18_semantics 没有 R:先 sql-record 生成，再 sql 跑一遍确认 Ran 1,OK。贴出 R,对照 T 注释里的 Spark 值逐条标出
#   不一致(标 "known difference: SR ..." 的是预期差异);不要改 T、不要手改 R。
# b16:b16_nz_float 的 cast(f as float) * -1 现在是 FLOAT 乘积(3.5),值仍 0.0;-cast(f as float) 仍 -0.0。若 R 变化，贴出
# 其余期望 Ran 1,OK
# STOP:BE 进程退出;除上述外有失败
```

### 10.10 harness

先 `hpd.sh sync` 同步 tools(探针、run.py、SparkDiff.java),用往批相同的 harness 入口对集群跑:

1. `--only matrix_edges`,3.5 与 4.2 各一次(普通);再各一次 `--strict`。期望：相对 audit-b17 1.3 的 98/104 条 fail,M1(比较
   部分)、M2、M4、M5、S4、S5、M3/S1、S2、S7–S10 相关条目消失;剩下的应只有第 7 节 1–3 的已知差异、M6、M8(4.2 的 6 条)、
   以及 b17 里不属于本批的条目，逐条贴出;严格清单里 `me_date_min_sub_*`(M7)、void 列(S11)不再出现。
2. `--view-check` 全组，3.5 与 4.2 各一次。期望：比 b17 少掉 V10 的 DOUBLE 求和顺序条目(现在记 `text_only`);新增问题贴出。
3. 新组 `--only b18_semantics` 3.5 与 4.2 各一次。期望差异只在第 7 节 1–3 的已知差异(b18_nan_cmp_const_rhs 的前两列、
   b18_nan_group/distinct/join/order_*/minmax/sort_array/array_max)、`+b`、b18_nan_join 的 runtime filter 缺陷(第 9 节)、
   Spark 的 CSE 伪影(b18_gl_zero_col3),逐条贴出。
4. 回归组:`b16_leftovers`、`b15_leftovers`、`p1_functions`、`p0_functions`、`cast`、`math`、`datetime`、`window`、`aggregates`、
   `errors`、`types`(按实际组名)。期望与上一批基线比新增差异为 0,或只出现在本批改过的点(应是"变好"或 stale)。
5. 待确认 6 的证据：在集群上对一张分区表各 `EXPLAIN` 一次 `SELECT * FROM t WHERE year(dt) = 2026`(spark 方言、默认方言),
   贴出两者的 partitions 行。

不要用 `--update-allowlist`,不要改 allowlist。

### 10.11 停在拆分提交之前

写 `progress-b18.md`,等需求负责人审查、补 allowlist、放行。拆分提交建议:

1. `[Enhancement] Add Spark greatest/least, double to float and timestamp to micros functions (BE)`:
   `be/src/exprs/spark_math_functions.{cpp,h}`、`spark_date_functions.{cpp,h}`、两个 `be/test/exprs/*_test.cpp`、
   `gensrc/script/spark_functions.py`。
2. `[BugFix] Let the ranking window predicate push down see through a cast to INT (FE optimizer)`:
   `PushDownPredicateRankingWindowRule.java`(单独一个提交，便于上游评审)。
3. `[BugFix] Align NaN comparisons, FLOAT arithmetic, temporal casts and result types with Spark (FE)`:fe/fe-core 其余 main
   与 test 文件、`test/sql/test_spark_b18_semantics/{T,R}`、`tools/spark-compat/golden/function_status.csv`、
   `tools/spark-compat/diff/probes/b18_semantics.sql`(allowlist 若由需求负责人改，也放这里)。
4. `[Tool] Fix proleptic dates, void columns and DOUBLE view checks in the Spark diff harness`:`run.py`、`SparkDiff.java`。
5. `[Doc] Document the batch 18 alignment of the Spark dialect`:只含 `docs/en/sql-reference/Spark_sql_dialect.md`。
6. 审计材料:`toggle-fixes-q.py`、`cycle.sh`、`research/evidence-b18/*`、本报告。

## 11. 第二轮(test/sql 的反馈,构建名 b18fix2)

### 11.1 A:`cast(timestamp'1970-01-01 08:00:00' as boolean)` 得 1 的根因

不是 BE 的时区:同一条语句里 `spark_timestamp_to_micros` 两次求值用的是同一个 FunctionContext,DOUBLE 列是对的。集群上
`EXPLAIN` 两列 boolean(`08:00:00` 与 `08:00:00.000001`)只有一个投影列(`Output Exprs: 9: expr | 9: expr`),计划里只剩
`08:00:00.000001` 那一个表达式;两列 DOUBLE 时同样两列都是 `1e-06`。根因在 FE 原生的 `DateLiteral.compareLiteral`
(`fe/fe-parser/.../DateLiteral.java`):它用 `getDoubleValue()` = `yyyyMMddHHmmss + 微秒/1e6` 比较,这个量级(1.97e13)
DOUBLE 的分辨率约 4 毫秒,于是相差 1 微秒的两个 DATETIME 字面量 `equals` 为真,分析器/规划器把两个"相同"的选择项合成
一列。b16fix2 上就有(与本批无关,本批的 T 文件第一次把两个只差 1 微秒的字面量放进同一查询)。施工方回报的"不带 FROM
时对"与我在集群上的复现不一致:不带 FROM 时同样两列都是 1;带 FROM 只放一个字面量时是对的。

修:`compareLiteral` 对两个 DateLiteral 先比 `getLongValue()`(到秒),再比微秒;其他字面量仍走 DOUBLE。DATE 与它午夜的
DATETIME 仍相等,与原来一致。影响面:所有用到 DateLiteral 相等/大小比较的地方(选择项去重、IN 列表、分区范围、谓词
化简)现在区分毫秒以下的差别,只会把原来错误地当成相等的值分开,默认方言同样受益;毫秒以上的比较结果不变。

同类核对:BE 的 Spark 日期函数都用 `session_timezone(context)`,只有 context 或 state 为空时才退回 UTC;投影、谓词求值都带
RuntimeState,本次的现象不是这条路径。没有找到会以空 state 调用这些函数的路径(没在集群上逐个验证)。

列名:带 FROM 时 `cast(dt as boolean)` 显示成 `dt` 是对的,Spark 对列的 CAST 不加别名时列名就是列名(evidence-b18 里
`b18_cast_ts_dbl` 的 schema 是 `c_ts:double,c_ts:float,c_ts:bigint`)。

测试:`DateLiteralTest.testCompareKeepsMicroseconds`(新)、`SparkB18SemanticsTest.testTimestampLiteralsAMicrosecondApartStayApart`
(新,计划里两个字面量都在);test/sql 的 b18_cast_ts_bool 不变,修好后为 `0 1 1`。撤改项 Q20(本机往返一致)。

### 11.2 B:T 文件

按需求负责人 N4:array_max 那条拆成 `max` 聚合一条、逐行 `array_max` 一条(按 id 排序);`x > 1.5D`、`x between 0.0D and NaN`
标 known difference;FLOAT/DOUBLE 结果注释改写成 SR 的显示文本并注明 Spark 文本(`cast(ts as float)` 两处、b18_cast_ts_dst、
b18_fl_const、b18_fl_max);b18_fl_values 注释改正为 `1 1.0 -0.0 / 2 1.0 0.0 / 3 NaN NaN / 5 2.5 -1.5`;视图 t18w 拿掉
`typeof(f + 1)` 列(V1),三处读视图的语句同步去掉 `ft`。b18_cast_ts_bool 期望不变。

### 11.3 实施者清单(构建名 b18fix2)

命令同第 10 节,只换 tag 与构建名;任何一步不符,贴原文写 STOP。本轮没改 BE,不跑 be-ut。

```bash
cd $PLAN
./cycle/cycle.sh sync && ./cycle/cycle.sh sync --check
# 期望:SYNC OK。相对上一次 sync 新增或变化的文件:fe/fe-parser 的 DateLiteral.java、fe-core test 的 DateLiteralTest.java
#   与 SparkB18SemanticsTest.java、plan-audit/toggle-fixes-q.py(N2、N3 里需求负责人改过的测试保持原样)。贴出 files 数

./cycle/cycle.sh fe-ut "<10.3 的类>,DateLiteralTest" b18-2-green
# 期望:0 failures、0 errors;SparkB18SemanticsTest 18 例,DateLiteralTest 含 testCompareKeepsMicroseconds
# STOP:编译失败(贴前 30 行);某个类 Tests run 0;新用例以外的类出现失败

./cycle/cycle.sh revert "SparkB18SemanticsTest,DateLiteralTest" Q20
# 期望:两个 RED、REVERT OK;红的是 testTimestampLiteralsAMicrosecondApartStayApart、testCompareKeepsMicroseconds
./cycle/cycle.sh revert "SparkB18SemanticsTest,SparkB16LeftoversTest"     # 全量链,含 Q20
# 期望:两个 RED、REVERT OK

./cycle/cycle.sh fe-ut "**/connector/parser/spark/**/*Test,**/sql/analyzer/**/*Test,**/sql/plan/*Test,**/sql/optimizer/**/*Test,**/analysis/*Test" b18-2-wide
# 期望:与 b18-wide 相比新增失败为 0(本轮多跑 analysis 包,DateLiteral 的比较在那里有用例);日期字面量、分区裁剪相关的
#   失败单独标出
./cycle/cycle.sh checkstyle
# 期望:rc=0,0 violations
./cycle/cycle.sh build b18fix2
# 期望:fe-core(含 fe-parser)变了,starrocks_be 与 b18fix 相同
./cycle/cycle.sh deploy b18fix2 && ./cycle/cycle.sh status
# 期望:集群 sha 与 stage/b18fix2 一致;FE 进程启动时间晚于制品

# 先手工核对 A:集群上 spark 方言、time_zone='Asia/Shanghai'、库 spark_diff:
#   select cast(timestamp'1970-01-01 08:00:00' as boolean), cast(timestamp'1970-01-01 08:00:00.000001' as boolean) from diff_t where id = 7;
#   期望 0 1(b18fix 是 1 1)

# test/sql:删掉 b18 与 b16 的 R(sql-record 不覆盖已有的 R),再录、再跑(在工作树根目录执行 rm)
rm test/sql/test_spark_b18_semantics/R/test_spark_b18_semantics
rm test/sql/test_spark_b16_leftovers/R/test_spark_b16_leftovers
./cycle/cycle.sh sql-record sql/test_spark_b18_semantics
./cycle/cycle.sh sql-record sql/test_spark_b16_leftovers
./cycle/cycle.sh sql sql/test_spark_b18_semantics
./cycle/cycle.sh sql sql/test_spark_b16_leftovers
./cycle/cycle.sh sql sql/test_spark_b15_leftovers
./cycle/cycle.sh sql sql/test_spark_b14_p1_functions
./cycle/cycle.sh sql sql/test_spark_b13_p0_functions
./cycle/cycle.sh sql sql/test_spark_b9_agg_pushdown
./cycle/cycle.sh sql sql/test_spark_b9_rounding
# 期望:七个都 Ran 1,OK。新 R 对照 T 注释逐条标出不一致;b18_cast_ts_bool 第 1 列应为 0(false);
#   b16 的 b16_mget_nan_col 应为 b。不要改 T、不要手改 R
```

harness:先 `hpd.sh sync`,再按 10.10 第 1–4 步跑(matrix_edges 普通与 `--strict`、`--view-check` 全组、b18_semantics、
回归组),3.5 与 4.2 各一次;10.10 第 5 步的 EXPLAIN 对比若第一轮已贴出,不用重跑。不要用 `--update-allowlist`,不要改
allowlist。之后停在 10.11 拆分提交前。

拆分提交建议同 10.11,加一个:`[BugFix] Compare datetime literals with microseconds (FE parser)`,只含 `DateLiteral.java` 与
`DateLiteralTest.java`,放在第 2 个提交(排名规则)之后;第 3 个提交的 test/sql 带新录的 b18 R,b16 的新 R 也放进第 3 个提交。
