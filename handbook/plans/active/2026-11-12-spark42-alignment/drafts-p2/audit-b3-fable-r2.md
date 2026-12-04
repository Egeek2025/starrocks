# 二期第 3+4 批独立审查整改(Fable 5.2,第 2 轮)

2026-11-14。工作树 `sr-worktrees/port41`,分支 `feature/spark-sql-dialect-4.1`,基线 `216ff3f5205`,对象是 `review-b3-r1-independent.md` 的 R1 到 R16。

我只改了文件,**没有编译,没有跑任何单测,没有部署**。下面每条"改前为什么会红"都是读代码推出来的,要由实施者按第 3 节取证。
Spark 的期望值是我在本机两版 Spark 上实测的(`/opt/cluster/spark/oss-3.5.2`、`oss-4.2.0`,`spark-sql --master local[2]`,`ansi.enabled` 为 true 和 false 各一次,会话时区 UTC;夏令时那条用 `America/Los_Angeles`,只测了 4.2.0)。标"源码"的是只读了 Spark 源码(`/home/app/workspaces/spark`,tag `v3.5.2`、`v4.2.0`)、没有实测的。
已部署的 SR 我只跑过两条常量查询看现状(`decimal(10,2)` 的 1/3 得 `0.3333333300000`,`decimal(38,10)` 的 10/3 得 NULL)。

## 1. 每条问题的处理

合计:修 14 条(R1–R5、R7–R12、R14–R16,其中 R16 只做了一部分),不改 2 条(R6、R13)。

### R1(高)DECIMAL `+ - * /` 的结果类型和取值 —— 已修

**规则来源(源码,两版一致)**:`DecimalType.adjustPrecisionScale` 在 v3.5.2 和 v4.2.0 逐字相同;`Add/Subtract/Multiply/Divide.resultDecimalType` 的公式两版相同;`allowPrecisionLoss` 两版默认都是 true。`%` 和 pmod 的精度是 `min(p1-s1, p2-s2) + max(s1, s2)`,不会超过 38,不需要调整,没有动。
取值规则(源码,两版相同):`Decimal.+ -` 精确;`*` 先按 39 位有效数字截断;`/` 先算到 39 位小数再截断;最后都由 `toPrecision(p, s, HALF_UP)` 舍入到结果类型。结果标度最多 38,所以这等价于"对精确值做一次 HALF_UP"。

**改法**

- FE `SparkFunctionRewriter`:`decimalArithmeticResult` 按 `adjustPrecisionScale` 调整(精度超 38 时保留整数位,标度降到 `max(38 - 整数位, min(标度, 6))`)。新增 `decimalArithmeticExact`、`decimalArithmeticNeedsAdjustment`、`sparkDecimalFunction`。
- 走哪条路:
  - `+ - *` 且精确结果不超过 38 位:保持原样(原生运算 + `spark_decimal_check`),这条路的值本来就对,性能不变;
  - `/`(全部),以及 `+ - *` 中精确结果超过 38 位的:改调新函数 `spark_decimal_add/subtract/multiply/divide(left, right, eval_mode)`,返回类型由 FE 钉成 Spark 的结果类型。
- 为什么除法全部改走新函数:原生除法的标度是 `s1+6`、12 或 `s1`,比 Spark 少,补零补不回精度(`decimal(10,2)` 的 1/3 现在是 `0.3333333300000`,Spark 是 `0.3333333333333`)。这也就是 N14 登记的 `agg_decimal_div`。
- BE `spark_math_functions.cpp/.h`:新增四个函数,共用 `spark_decimal_arithmetic`。两个操作数按各自标度读成 int128,在 int256 里算出精确值,HALF_UP 舍入到返回类型的标度,再按返回精度判溢出;溢出在 LEGACY/TRY 得 NULL,ANSI 报 `NUMERIC_VALUE_OUT_OF_RANGE`;除数为 0 在 LEGACY/TRY 得 NULL,ANSI 报 `DIVIDE_BY_ZERO`。除法在被除数放大后仍装得下 int128 时走 int128 快路径。
- 注册与名单:`gensrc/script/functions.py` 新增 400153–400156;`FunctionSet` 新增四个常量;BE `kSparkEvalModeRaisingFunctions` 和 FE `EVAL_MODE_FUNCTIONS` 各加四个名字(两边一致性单测直接比对)。
- `spark_decimal_div_check` FE 不再生成,BE 函数和注册保留(见第 4 节 D5)。

**期望值(实测,两版、两种 ansi 设置相同)**

| 表达式 | 类型 | 值 |
|---|---|---|
| `cast(10 as decimal(38,10)) / cast(3 as decimal(38,10))` | `decimal(38,6)` | `3.333333` |
| `cast('100000000000000000000' as decimal(38,10)) * cast(1 as decimal(38,10))` | `decimal(38,6)` | `100000000000000000000.000000` |
| `cast('100000000000000000000' as decimal(38,2)) + cast(1 as decimal(38,20))` | `decimal(38,6)` | `100000000000000000001.000000` |
| `cast(1 as decimal(10,2)) / cast(3 as decimal(10,2))` | `decimal(23,13)` | `0.3333333333333` |
| `±2 / 3`(`decimal(38,10)`) | | `±0.666667` |
| `'±1.0000005' * 1`、`'1.0000004' * 1`(`decimal(38,10)`) | | `±1.000001`、`1.000000` |
| `'1e20'(38,2) - '0.0000005'(38,20)` | | `100000000000000000000.000000` |
| `'123456789012345678.123456789012345678' * '1.5'`(`decimal(38,18)`) | | `185185183518518517.185185` |
| `cast(1 as decimal(38,18)) / cast(7 as decimal(38,18))` | | `0.142857` |
| `'99999999999999999999999999999999'(38,6) * 10000000(38,6)` | | ansi=false NULL,ansi=true `NUMERIC_VALUE_OUT_OF_RANGE` |
| `1(38,10) / 0(38,10)` | | ansi=false NULL,ansi=true `DIVIDE_BY_ZERO` |
| `'12345678901234567890123456789012'(38,6) / '0.000001'(38,6)` | | ansi=false NULL,ansi=true `NUMERIC_VALUE_OUT_OF_RANGE` |
| `typeof`:`(20,10)*(18,8)`、`(38,0)/(38,0)`、`(38,38)/(38,0)`、`(38,18)+(38,18)` | `(38,17)`、`(38,6)`、`(38,38)`、`(38,17)` | |
| `sum(a)/count(1)`,a 为 `decimal(10,2)`,三行 1、2、2 | `decimal(38,20)` | `1.66666666666666666667` |

**测试**

- FE `SparkAnsiArithmeticRewriteTest#testDecimalArithmeticResultTypeFollowsSparkPrecisionAdjustment`(9 个表达式 × 两种模式:类型、函数名、eval_mode)、`#testAggregateDecimalDivisionUsesTheSparkResultType`(`sum(decimal(9,3)) / count(1)` 是 `decimal(38,22)`,规则来自源码,与上表实测的 `decimal(38,20)` 同一条公式)。
- 改了三处现有断言,把 `spark_decimal_div_check` 换成 `spark_decimal_divide`:`SparkAnsiArithmeticRewriteTest#testDecimalArithmeticIsWrappedInSparkDecimalCheck`、`#testDecimalPlusIntegralPromotesTheIntegralSide`、`#testDecimalWithFloatingPointStaysDouble`,以及 `SparkAnsiLazyEvaluationTest#testConstantDecimalDivisionByZeroReachesTheBackend`。
- BE `SparkAnsiArithmeticTest.decimalDivideUsesTheSparkResultScale`、`.decimalAddSubtractMultiplyKeepTheIntegerDigitsAbove38`(上表的值,三种模式,含 DECIMAL32 返回族、256 位路径、NULL 操作数)。

**改前为什么会红**:FE 用例里前三个表达式的类型是 `decimal(38,38)`、`decimal(38,20)`、`decimal(38,20)`,断言 `decimal(38,6)` 失败;`spark_decimal_divide` 等函数不存在。线上现状就是红证:LEGACY 下 10/3 得 NULL,1/3 得 `0.3333333300000`。BE 两条用例测的是新函数,改前编译不过。

**allowlist 的处理建议(我没有改)**:`agg_decimal_div` 现在有 8 行(`3.5/4.2 × ansi × LEGACY/CORRECTED`),`spark_expected` 是 `-90681.42420477117819`、`decimal(38,14)`。修复后 SR 应当给出相同的类型和值(精确商一次 HALF_UP)。部署后重跑这条探针,一致就把 8 行删掉;不一致就把 SR 的实际输出贴回来,不要更新 `sr_expected` 迁就。其他探针里凡是 DECIMAL 除法、且 `sr_expected` 记的是补零后的旧值的,这次都会漂移,漂移方向应当只朝 Spark 靠拢,请逐条列出来。

### R2(高)字符串常量的转换在 FE 折叠 —— 已修

**改法**:折叠放在算子层,不动 AST。

- 新类 `connector/parser/spark/SparkConstantFolding`:`fold(CallOperator)` 处理 `spark_string_to_int/bigint`、四个 `_ansi` 整数变体,以及 `spark_string_to_double/float/decimal/date/timestamp/boolean(value, eval_mode)`。隐式比较、显式 CAST、单参 `to_date`/`to_timestamp` 最后都落在这些函数上,所以一处覆盖。
- 原生文件里只有一个钩子:`ScalarOperatorEvaluator.evaluation` 在查常量函数表之前调 `SparkConstantFolding.fold(root)`;非 `spark_string_to_` 开头的函数立即返回 null,原生路径不变。
- 为什么不在分析期直接换成字面量:AST(以及视图里存的 SQL)保持不变,现有 30 多处断言 AST 形状的单测不用动;`DecimalLiteral` 会把类型收窄成值的实际精度,在 AST 上造不出"类型恰好是目标 DECIMAL(p,s)"的字面量,`ConstantOperator.createDecimal(value, type)` 没有这个问题。分区裁剪、zone map 用的是优化器改写后的谓词,这一层折叠就够。
- 折叠结果:常量合法 → 目标类型的常量(LEGACY、ANSI、TRY 都折);常量非法 → LEGACY/TRY 折成带类型的 NULL,ANSI 保留调用,由 BE 在求值时报错。
- **FE 与 BE 的一致性**:每个解析器都是 BE 同名函数的逐句移植(整数 `parse_spark_integral`、浮点 `classify_java_floating`、DECIMAL `parse_spark_decimal_text` + HALF_UP + 精度检查、布尔、日期 `parse_spark_date`、时间戳 `parse_spark_timestamp_text`)。从 FE 保证不了一致的情况一律不折,留给 BE:非有限的 DOUBLE/FLOAT(NaN、±Infinity、溢出)、`-0.0`、带时区或只有时间的时间戳、落在会话时区夏令时空档里的墙上时间、年份 0。这些情况计划里仍是函数调用,值不会错,只是不能裁剪。
- 会话变量 `disable_function_fold_constants` 打开时不折叠(沿用求值器已有的开关)。

**测试**:FE 新类 `SparkConstantFoldingTest`

- `#testStringConstantOnAPartitionColumnFoldsAndPrunes`:按日期分区的表上 `dt = to_date('2026-06-01')`、`dt = cast('2026-06-01' as date)`、范围比较,两种模式,断言计划里没有 `spark_string_to_`、有字面量 `'2026-06-01'`、`partitions=1/3`。
- `#testImplicitStringConstantConversionLeavesNoCallInThePlan`:`dt = '...'`、`ts = '...'`、`k = '7'`、`d = '1.5'`、`f = '2.5'`,两种模式,计划里没有 `spark_string_to_`。
- `#testInvalidStringConstantFoldsToNullInLegacyAndStaysACallInAnsi`。
- `#testDateConstantsFollowSparkStringToDate`、`#testTimestampConstantsFollowSparkStringToTimestamp`、`#testTimestampInsideADaylightSavingGapIsLeftToTheBackend`、`#testNumericConstantsFollowTheBackendParsers`:直接调 `fold`,逐值对拍(值和 R5、R10 的 BE 用例同源)。

**改前为什么会红**:计划里是 `dt = spark_string_to_date('2026-06-01', 0)`,`partitions=3/3`;`SparkConstantFolding` 不存在。

**没有覆盖到的(登记,见第 4 节 D7)**:数值常量转 DECIMAL(`cast(1.5 as decimal(10,2))` 仍是 `spark_cast_decimal`,不折叠);ANSI 下 `int_col = '7'` 折叠后是 `CAST(int_col AS BIGINT) = 7`,列一侧的 CAST 还在。

### R3(高)IN 惰性改写 —— 已修

- (a) 触发条件:`SparkRaisingFunctions.containsRaisingFunction(Expr)` 不再把"合法字符串常量的转换"算作会报错(`SparkConstantFolding.neverRaises`,和 R2 用同一套解析)。全是合法常量的列表不改写,保留 `IN`,优化器再把每一项折成常量。
- (b) 复杂度:`rewriteInPredicate` 把各项比较拼成**平衡 OR 树**,不再是左深链。操作数顺序不变,所以仍是从左到右、命中即停(Spark `In.eval` 的语义);树深是 log2(n)。改写本身每个节点只分析一次,是线性的;之后凡是递归遍历表达式的环节(下推成算子、优化器规则、对子树求哈希)在 n 层深的链上是 n²,在平衡树上最多 n·log n,也不会因为列表长而爆栈。
- 超线性具体出在哪个环节我没法实测(不能跑)。读代码看,分析器里每个新节点只 `visit` 一次,链的构造是线性的,所以 60 秒更可能耗在下游对 3000 层 OR 链的处理上;平衡树对两处都有效。

**期望值**:`1 in ('1','a')` 在 ansi=true 下为 true(现有证据 `spark_LEGACY_ansi.jsonl` 第 76 行,这次没有重测)。

**测试**:`SparkConstantFoldingTest#testAListOfValidStringConstantsKeepsTheInPredicateInAnsi`(3000 项,ANSI 下谓词仍是 `InPredicate`,计划里是 `IN (`、没有 `spark_string_to_`)、`#testAListWithARaisingItemIsRewrittenIntoABalancedOrTree`(64 项里有一项非法:仍改写成 CASE,树深不超过 12,项的顺序不变)。

**改前为什么会红**:第一条里谓词变成 `CaseExpr`(每个 `spark_string_to_bigint_ansi('n')` 都算会报错),断言 `instanceof InPredicate` 失败,而且按审查实测 3000 项跑不完,取红时请加超时或把 3000 临时改成 300;第二条里树深是 60 多层。

**没有做的**:列表长度上限(超过就回退成急切求值)。这是语义取舍,见第 4 节 D6。

### R4(中)`parse_url` —— 已修

`parse_spark_uri` 改成 `java.net.URI` 解析器的移植(Spark 的 `parse_url` 就是 `new URI(url)` 加原始取值方法):

- 路径、查询、片段、authority 里允许"other"字符:大于 U+0080、且不是控制字符(`isISOControl`)也不是空白(`isSpaceChar`:U+00A0、U+1680、U+2000–200A、U+2028/2029、U+202F、U+205F、U+3000)的字符;
- 按 RFC 2396 的字符类校验各部分,`| " < > { } \ ^ `` ` 非法;路径里 `[ ]` 非法,查询里合法;`%` 后面不是两位十六进制是非法;片段里再出现 `#` 非法;
- 不透明 URI(`mailto:a@b.com`)只有 scheme 和片段,PATH、FILE、QUERY、HOST 都是 NULL;
- authority 先按"服务器式"解析(`[userinfo@]host[:port]`,host 是 IPv4、主机名或方括号里的 IPv6),失败后如果全是 reg_name 字符就是"注册式",合法但没有 HOST 和 USERINFO(`http://a_b.com/p`、`http://中文.com/p`、`http://a.com:80x/p`);
- USERINFO 取第一个 `@` 之前(原来取最后一个)。

**期望值(实测,两版相同)**:见 gtest 注释里的清单,共 25 个合法取值和 26 个非法 URL。几条代表:`http://a.com/路径?q=中` 的 QUERY 是 `q=中`、PATH 是 `/路径`;`http://a.com/?q=a|b` 是 NULL,ansi=true 报 `INVALID_URL`;`mailto:a@b.com` 的 PATH 是 NULL、PROTOCOL 是 `mailto`;`http://a.com/p?q=%zz` 非法,`%41` 原样保留。

**测试**:BE `SparkAnsiStringTest.parseUrlFollowsJavaNetUri`。

**改前为什么会红**:任何大于 0x7E 的字节都判非法,中文两行在 LEGACY 下是 NULL、ANSI 下报错;`|` 等字符被放行;`mailto:a@b.com` 的 PATH 返回 `a@b.com`。

**近似处**:IPv6 字面量只校验"十六进制、冒号、点,至少一个冒号,可带 `%scope`",没有移植 JDK 的 `parseIPv6Reference`;畸形的 IPv6(如 `[1:2]`)这里放行,JDK 拒绝。

### R5(中)字符串转日期、时间戳 —— 已修

`string_to_date`、`string_to_timestamp` 不再用 SR 的解析器,改成 `SparkDateTimeUtils.stringToDate`、`parseTimestampString`/`stringToTimestamp` 的逐句移植(源码:两版只有去空白的写法不同,结果相同)。

- 日期:`[+-]yyyy[yyy][-[m]m[-[d]d]]`,完整日期之后以空格或 `T` 开头的内容忽略。
- 时间戳:年、月、日、时、分、秒、小数(多于 6 位截断)、时区;`yyyy`、`yyyy-mm` 合法;秒之后的剩余部分是时区(`Z`、`±h[h][:mm]`、`±hhmm`、`UTC/GMT/UT[±...]`、`ZoneId.SHORT_IDS`、时区库区域名),带时区的值换算到会话时区;不带日期的 `12:34:56`、`T12:34` 取时区当天。
- 夏令时:`ZonedDateTime.of` 的规则,空档里的墙上时间前移一个空档,重复的取较早偏移(cctz 的 `pre`)。

**期望值(实测,两版相同,UTC)**:见两条 gtest 的注释。要点:`cast('2020' as date)`、`cast('2020-01' as timestamp)` 合法;`'20200101'` 转日期、`'20200102'` 转时间戳是 NULL,ansi=true 报 `CAST_INVALID_INPUT`;`'2020-01-01T10:00:00+08:00'` 是 02:00;`'... 10:00:00 CST'` 是 16:00(java.time 的 CST 是 America/Chicago,不是 SR 会话时区里的中国标准时间);`'2020-01-01 10:00+01:00'` 是 NULL(时区前必须有秒)。夏令时:4.2.0、会话时区 `America/Los_Angeles`,`'2021-03-14 02:30:00'` 是 03:30:00,`'2021-11-07 01:30:00'` 不变。

**测试**:BE `SparkAnsiStringCastTest.stringToDateFollowsSparkStringToDate`、`.stringToTimestampFollowsSparkStringToTimestamp`;FE 侧的对拍见 R2。

**改前为什么会红**:`'2020'`、`'2020-01'` 得 NULL(ANSI 报错,就是审查说的误报),`'20200101'` 得 2020-01-01,时区偏移被丢掉(`+08:00` 那行仍是 10:00)。

**与 Spark 仍有的差异**:年份只支持 0–9999(Spark 日期到 7 位、时间戳到 6 位,可带负号),范围外按非法处理;`0000-02-29` 按非法处理(SR 的日历里 0 年不是闰年);区域名的大小写和可用性取决于 BE 机器上的时区库。gtest 里 `Asia/Shanghai`、`America/Chicago` 两行要求测试机有时区库。

### R6(中)—— 不改,登记

按要求留给第 5 批的视图固化:`skipConditionalReuse` 和 `extractConjunctsForOlapScan` 改成按表达式判定。**注意 R15 让这件事在 LEGACY 会话里提前有了影响**,见第 4 节 D1。

### R7(中,原生方言)PIVOT —— 已修

`QueryAnalyzer` 里保留度量之后参数的循环加了条件 `originalCall.isSparkDialect() || SparkSemantics.of(originalCall) != null`;原生方言恢复成只保留度量。

**测试**:`SparkQueryExtTest#testDefaultDialectPivotKeepsOnlyTheMeasure`(默认方言下 `pivot (group_concat(product, '|') ...)` 的计划里没有 `'|'`)、`#testSparkPivotKeepsTheArgumentsAfterTheMeasure`(Spark 方言下 DECIMAL 的 `sum` 仍是 `spark_sum`,保护 Spark 这一侧)。期望来自基线代码(原生只传 `caseWhen` 一个参数),没有在基线上实测。

**改前为什么会红**:默认方言下第二个参数被带进改写后的聚合,计划里出现 `'|'`。

### R8(低,原生方言)哈希 —— 已修

`CollectionElementOperator.hashCodeSelf`:`sparkArrayAccess == 0` 时返回 `Objects.hashCode(opType)`,和基线一样。

**测试**:`SparkAnsiLazyEvaluationTest#testDefaultDialectArrayAccessKeepsItsHash`。**改前为什么会红**:值是 `Objects.hashCode(opType, 0)`,和 `Objects.hashCode(opType)` 不相等。

### R9(低)`resetAnalysisState` —— 已修(按报告建议)

不再清 `sparkPinnedReturnType` 和 `sparkTryForm`。

**测试**:`SparkAnsiArithmeticRewriteTest#testResetAnalysisStateKeepsTheSparkRewriteDecisions`(`cast(v1 as int)` 的 `spark_cast_integral` 节点重置后钉住的类型仍是 INT,try 标记仍在)。**改前为什么会红**:重置后是 null 和 false。

### R10(低)浮点文本 —— 已修

`parse_spark_floating` 先按 Java `FloatingDecimal` 的语法校验(`classify_java_floating`),再交给 `strtod`/`strtof`;Java 不认的文本再比 Spark 自己的特殊字面量(忽略大小写的 `inf/+inf/infinity/+infinity/-inf/-infinity/nan`)。

**期望值(实测,两版相同)**:`'inff'`、`'nand'`、`'-nan'`、`'0x10'`、`'Infinityf'`、`'1e'`、`'1_0'` 是 NULL(`'inff'` 在 ansi=true 报 `CAST_INVALID_INPUT`);`'0x1p4'` 是 16.0,`'0x1.8p1f'` 是 3.0,`'1.5f'`、`'1.5D'` 是 1.5,`'-NaN'` 是 NaN,`'-INF'` 是 -Infinity,`'.5'`、`'5.'` 合法。

**测试**:BE `SparkAnsiStringCastTest.stringToDoubleFollowsTheJavaGrammar`。**改前为什么会红**:`strtod` 先吃掉 `inf`/`nan`、再接受一个后缀,前四个输入得 inf、NaN、NaN、16.0,ANSI 下也不报错。

没有处理 locale:`strtod` 的小数点仍取决于进程的 `LC_NUMERIC`(BE 不改 locale 时是 `.`)。

### R11(低)`string_to_float` —— 已修

FLOAT 直接用 `strtof` 解析(同一个模板,`T = float`),不再先得 double 再 `static_cast<float>`:未定义行为没有了,舍入也只有一次。

**期望值(实测,两版相同)**:`'1e40'` 是 Infinity,`'1e-50'` 是 0.0,`'16777217'` 是 1.6777216E7,`'1.00000017881393432617187499'` 是 1.0000001,`…500` 是 1.0000002,`'3.4028235677973366e38'` 是 3.4028235E38。`'0x1p-149'` 是 `Float.MIN_VALUE`(源码/Java 语义,未在 Spark 上测)。

**测试**:BE `SparkAnsiStringCastTest.stringToFloatRoundsTheTextOnce`。**改前为什么会红**:`'3.4028235677973366e38'` 最近的 double 恰好是 FLT_MAX 和 2^128 的中点,再窄化成 float 按"取偶"得 Infinity,断言 `FLT_MAX` 失败。`'1e40'` 的未定义行为在 x86 上碰巧得 inf,这一行改前改后都过,要看 UBSan。

### R12(低)`make_date` —— 已修

(a) 只在 ANSI 下生成错误并 `set_error`,LEGACY/TRY 的非法行直接 NULL;(b) 年份下界改成 0。`0000-02-29` 仍按非法(同 R5)。

**期望值(实测)**:`make_date(0,1,1)` 两版都是合法日期(4.2.0 显示 `0000-01-01`,3.5.2 显示 `0001-01-01`,是 3.5 的显示方式,和 `cast('0000-01-01' as date)` 一样);`make_date(2020,2,30)` 在 ansi=false 是 NULL,ansi=true 报 `DATETIME_FIELD_OUT_OF_BOUNDS`。

**测试**:BE `SparkAnsiDateTest.makeDateAcceptsTheYearZeroAndKeepsTheContextCleanOutsideAnsi`。**改前为什么会红**:第 0 行(年份 0)是 NULL;LEGACY/TRY 调用后 `ctx->has_error()` 为 true。

### R13(低)—— 不改,登记

`SparkConfMapper` 的 `ansiMode` 是没人读的死字段,按要求不动。

### R14(低)空 IN 的错误类 —— 已修

审查的判断对:实测 4.2.0,`select ,1 from range(1) where 1 in ()` 报的是 `[PARSE_SYNTAX_ERROR] Syntax error at or near ','`;只有语句没有别的语法错时才是 `INVALID_SQL_SYNTAX.EMPTY_IN_PREDICATE`(`select 1 in ()`、`select 1 in (), from` 都是后者,因为 4.2 里 `from` 可以当标识符)。

`SparkParser` 改成只有当报错的 token 就是 `IN`、`(` 或紧跟的 `)` 时才换成 `INVALID_SQL_SYNTAX`(用 token 对象的同一性判断,解析器读的就是这批对象)。

**测试**:`SparkVersion42ParserTest#testEmptyInPredicateClassIsOnlyForTheEmptyListItself`。**改前为什么会红**:语句里只要有 `in ()`,4.2 下就是 `INVALID_SQL_SYNTAX`。

**风险**:我假设 ANTLR 对 `1 in ()` 报错时的 offending token 是那个 `)`(或 `(`、`IN`)。如果现有的 `#testEmptyInPredicateUsesTheVersionErrorClass` 变红,说明 offending token 不在这三个里,请把它的类型和位置贴回来,这条由我这边再改,不要自己放宽条件。
还有一种情况没有对齐:空 IN 在前、后面还有别的语法错(`select 1 in () +* 2`),Spark 4.2 报后一个错(`PARSE_SYNTAX_ERROR`),这里报 `INVALID_SQL_SYNTAX`。Spark 4.2 的文法接受空列表、在建 AST 时才报错,我们的文法在 `)` 处就停了,要对齐得改文法,没有做。

### R15(低)`split_part` 运行期 part=0 —— 已修,但请先看第 4 节 D1

`spark_split_part` 遇到 part 为 0 报 `[INVALID_INDEX_OF_ZERO]`(所有模式);`spark_split_part` 加进"总会报错"名单(BE `kSparkAlwaysRaisingFunctions`、FE `ALWAYS_RAISING_FUNCTIONS`),这样条件表达式里没被选中的行走"先急切、出错再惰性"的路径,不会误报。`docs/en/sql-reference/Spark_sql_dialect.md` 第 147 行的说明同步改了(`docs/zh`、`docs/ja` 没有碰)。

**期望值(实测,两版、两种 ansi 设置相同)**:`select split_part('a,b', ',', x) from values (1),(0) t(x)` 报 `[INVALID_INDEX_OF_ZERO] The index 0 is invalid.`;`select if(x = 0, 'z', split_part('a,b', ',', x)) ...` 得 `a`、`z`。

**测试**:BE `SparkSplitPartTest.partZeroFromColumnRaisesIndexOfZero`、`.constantPartZeroRaisesIndexOfZero`(替换了原来两条断言 NULL 的用例)。**改前为什么会红**:调用成功、该行是 NULL,`ASSERT_FALSE(result.ok())` 失败。

### R16(低,性能)—— 部分改,评估如下

已经顺带做掉的(都在 R10/R11/R5 的改动里,没有单独的风险):

- `string_to_double/float`:去掉了每行的 `ascii_lower`(一次 `std::string` 分配加拷贝)和整串拷贝;数字文本不超过 63 字节时用栈缓冲给 `strtod`/`strtof`,常见输入每行零堆分配。
- `string_to_boolean`:去掉 `ascii_lower`,改成不分配的忽略大小写比较。
- `string_to_date/timestamp`:新解析器是单遍扫描,不带时区时零分配。

没有改的:

- `string_to_decimal` 每行仍有 3 次左右 `std::string` 分配(`parse_spark_decimal_text` 的入参、`digits`、重定标后的 `digits`)。改法:解析时直接把数字累加进 int128(或 int256),记下小数位数和指数,HALF_UP 用整数除法做,只有超过 38 位有效数字时才退回字符串路径。预期收益:去掉全部堆分配,这类逐行函数的耗时通常有一半以上在分配和拷贝上,估计能快 2 倍左右,**这是估计,没有测**。风险在进位和 256 位目标的边界,要有对拍测试,所以没在这轮做。
- `strtod` 本身比原生向量化 cast 用的解析慢;BE 里没有 `fast_float`(我在 `be/src` 里没找到引用),要换就得引第三方库或手写,而且要保证和 Java 的舍入逐位一致。
- 没有任何实测数字。建议按 N25 的方法测 `sum(cast(s as double))`、`sum(cast(s as decimal(18,2)))` 各一格(默认方言对 Spark 方言 LEGACY),有了数字再决定 DECIMAL 那条要不要做。

## 2. 改动文件清单

BE 源码:

- `be/src/exprs/spark_math_functions.cpp`、`be/src/exprs/spark_math_functions.h`(R1)
- `be/src/exprs/spark_string_functions.cpp`(R4、R5、R10、R11、R16)
- `be/src/exprs/spark_date_functions.cpp`(R12)
- `be/src/exprs/split_part.cpp`(R15,只动 `spark_split_part`)
- `be/src/exprs/spark_errors.h`(R1、R15 的名单)

BE 测试:

- `be/test/exprs/spark_ansi_functions_test.cpp`(新增 8 条用例)
- `be/test/exprs/spark_split_part_test.cpp`(两条用例改写)

注册:

- `gensrc/script/functions.py`(400153–400156)

FE 源码:

- `fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/SparkConstantFolding.java`(新文件,R2、R3)
- `fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/SparkRaisingFunctions.java`(R1、R3、R15)
- `fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/SparkParser.java`(R14)
- `fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/function/SparkFunctionRewriter.java`(R1、R3)
- `fe/fe-core/src/main/java/com/starrocks/catalog/FunctionSet.java`(R1,四个常量)
- 原生文件,各一处:
  - `fe/fe-core/src/main/java/com/starrocks/sql/optimizer/rewrite/ScalarOperatorEvaluator.java`(R2 的钩子:一个 import 加 5 行)
  - `fe/fe-core/src/main/java/com/starrocks/sql/analyzer/QueryAnalyzer.java`(R7:一个 import 加一个条件)
  - `fe/fe-core/src/main/java/com/starrocks/sql/optimizer/operator/scalar/CollectionElementOperator.java`(R8)
  - `fe/fe-core/src/main/java/com/starrocks/sql/ast/expression/FunctionCallExpr.java`(R9:删两行赋值)

FE 测试:

- `SparkConstantFoldingTest.java`(新文件,9 条用例)
- `SparkAnsiArithmeticRewriteTest.java`(新增 3 条,改 3 处断言)
- `SparkAnsiLazyEvaluationTest.java`(新增 1 条,改 1 条)
- `SparkQueryExtTest.java`(新增 2 条)
- `SparkVersion42ParserTest.java`(新增 1 条)

文档:`docs/en/sql-reference/Spark_sql_dialect.md`(第 147 行,R15)。

没有动:`nullable_aggregate.h`、`function_context.*`、`expr.*`、`tools/`(allowlist、探针、`run.py`)、`docs/zh`、`docs/ja`、`handbook/` 下别人的文件、根目录的 `BE`。

## 3. 给实施者的编译和测试指令

**先编译**。改了 `functions.py`,BE 和 FE 的生成代码都要重新生成(`gen_cpp/opcode/*.inc`、FE 的 `VectorizedBuiltinFunctions.java`)。我没有编译过,最不放心、请先看编译输出的地方:

- `spark_string_functions.cpp`:`cctz::fixed_time_zone(cctz::seconds(...))`、`std::chrono::time_point_cast<cctz::seconds>(system_clock::now())` 传给 `cctz::convert`、`date::check(...)`(`runtime/time_types.h` 的静态成员)、`context->state()->timezone_obj()`;函数指针三目 `text[start] == ']' ? uri_class_server : uri_class_server_percent`;模板 `parse_spark_floating<T>` 里的 `if constexpr` 加 `strtof`/`strtod`。
- `spark_math_functions.cpp`:`INT256_MAX / plan->dividend_factor`、`int256_t` 成员的默认初始化 `{1}`、`static_cast<int128_t>(int256_t)`、`std::numeric_limits<int128_t>::min()`(文件里原来就用了 `::max()`)。
- `spark_ansi_functions_test.cpp`:`FunctionContext::create_test_context({...}, type_of(TYPE_DATE))`(右值 vector)、`expect_row<int32_t>`。
- FE:`SparkConstantFolding` 里 `ConstantOperator.createDate/createDatetime/createFloat/createDouble`(声明了 `throws SemanticException`,我按非受检异常写的)、`TimeUtils.getTimeZone().toZoneId()`;`SparkConstantFoldingTest` 里 `new CallOperator(name, type, args)`、`SelectRelation.getPredicate()`、`SessionVariable.setTimeZone`。checkstyle 我核对过 import 顺序和 130 列。

机械性的编译错误(重载、类型转换、缺 include/import)可以直接修,在 progress 里列出 diff;涉及逻辑的写"待决定"。

**BE gtest**

```
--gtest_filter='SparkAnsi*:SparkSplitPartTest.*:SparkSelectiveEvalTest.*:SparkSumAggregateTest.*:SparkAvg*'
```

现有用例都应保持通过;`SparkSelectiveEvalTest.raisingFunctionListsAreConsistent` 会读到名单里新增的 5 个名字。

**FE**:`SparkConstantFoldingTest`、`SparkAnsiArithmeticRewriteTest`、`SparkAnsiLazyEvaluationTest`、`SparkQueryExtTest`、`SparkVersion42ParserTest`、`SparkTypeCoercionAnalyzerTest`、`SparkTypeCoercionFunctionTest`,然后 `connector/parser/spark` 整包;动了 4 个原生文件,N35 的受影响子集(`sql.analyzer`、`sql.optimizer`、`sql.plan`、`planner`)要跑。

**取红**(改前的源码不在 git 里,所以每条给的是"把缺陷放回去"的临时补丁;各条位置互不相同,BE 可以一次打上、编一次,FE 也是一次;取完全部恢复并核对 sha256)

BE(一次编译):

| 修复 | 临时补丁 | 跑哪条 | 预期的红 |
|---|---|---|---|
| R1 舍入 | `spark_math_functions.cpp` 的 `divide_half_up`:把 `if (abs_remainder >= abs_divisor - abs_remainder) {...}` 整块注释掉;`decimal_divide_row` 快路径里的 `if (abs_remainder >= abs_right - abs_remainder) {...}` 同样注释掉 | `SparkAnsiArithmeticTest.decimalDivideUsesTheSparkResultScale`、`.decimalAddSubtractMultiplyKeepTheIntegerDigitsAbove38` | `0.666667` 那几行得 `666666`,`1.000001` 得 `1000000`,减法那行少 1 |
| R4 | `parse_spark_uri` 开头加 `for (unsigned char c : std::string(input.data, input.size)) { if (c >= 0x7f) { return SparkUri(); } }` | `SparkAnsiStringTest.parseUrlFollowsJavaNetUri` | 中文和 `é` 三行:LEGACY 得 NULL,ANSI 报 `INVALID_URL` |
| R5 日期 | `parse_spark_date` 开头加 `return date::from_string_to_date(input.data, input.size, year, month, day);` | `SparkAnsiStringCastTest.stringToDateFollowsSparkStringToDate` | `'2020'`、`'2020-01'`、`'2020-1'` 得 NULL,`'20200101'` 不是 NULL |
| R5 时间戳 | `parse_spark_timestamp` 开头加旧逻辑:`date::ToDatetimeResult r; const auto [ok, only_date] = date::from_string_to_datetime(input.data, input.size, &r); if (!ok) { return false; } *result = TimestampValue::create(r.year, r.month, r.day, only_date ? 0 : r.hour, only_date ? 0 : r.minute, only_date ? 0 : r.second, only_date ? 0 : r.microsecond); return true;` | `.stringToTimestampFollowsSparkStringToTimestamp` | `'2020'`、`'2020-01'` 得 NULL,带时区的几行仍是 10:00 |
| R10、R11 | `parse_spark_floating` 里 `switch` 之前加旧逻辑:`{ std::string b(trimmed.data, trimmed.size); char* e = nullptr; const double v = std::strtod(b.c_str(), &e); const char* stop = b.c_str() + b.size(); if (e != b.c_str() && (e == stop \|\| (e + 1 == stop && std::strchr("fFdD", *e) != nullptr))) { *result = static_cast<T>(v); return true; } }` | `.stringToDoubleFollowsTheJavaGrammar`、`.stringToFloatRoundsTheTextOnce` | `'inff'`、`'nand'`、`'-nan'`、`'0x10'` 不是 NULL、ANSI 不报错;`'3.4028235677973366e38'` 得 inf |
| R12 | `make_date`:`year < 0` 改回 `year < 1`;`if (invalid_field != nullptr)` 块改成先 `Status error = field_error(invalid_field, invalid_value);` 再 `if (mode == SparkEvalMode::ANSI) { return error; }` | `SparkAnsiDateTest.makeDateAcceptsTheYearZeroAndKeepsTheContextCleanOutsideAnsi` | 第 0 行是 NULL;`ctx->has_error()` 为 true |
| R15 | `split_part.cpp` 的 `spark_split_part`:`part_number == 0` 的分支改回 `res.append_null(); continue;` | `SparkSplitPartTest.partZeroFromColumnRaisesIndexOfZero`、`.constantPartZeroRaisesIndexOfZero` | 调用成功 |

R1 的 BE 新函数本身"改前不存在",它的红证据以 FE 的类型用例和线上现状为准(部署前在现集群上跑第 1 节 R1 表的前四行,贴出 NULL 和 `0.3333333300000`)。

FE(一次编译):

| 修复 | 临时补丁 | 跑哪条 | 预期的红 |
|---|---|---|---|
| R1 | `SparkFunctionRewriter.decimalArithmeticResult`:`if (precision > 38)` 块的块体改成 `precision = SPARK_MAX_DECIMAL_PRECISION; scale = Math.min(scale, precision);` | `SparkAnsiArithmeticRewriteTest#testDecimalArithmeticResultTypeFollowsSparkPrecisionAdjustment`、`#testAggregateDecimalDivisionUsesTheSparkResultType` | 类型是 `decimal(38,38)`、`decimal(38,20)` 等 |
| R2 | `ScalarOperatorEvaluator` 里把钩子的 `if (sparkConstant != null)` 改成 `if (false && sparkConstant != null)` | `SparkConstantFoldingTest#testStringConstantOnAPartitionColumnFoldsAndPrunes`、`#testImplicitStringConstantConversionLeavesNoCallInThePlan`、`#testInvalidStringConstantFoldsToNullInLegacyAndStaysACallInAnsi` | 计划里有 `spark_string_to_date(...)`,`partitions=3/3` |
| R3 (a) | `SparkRaisingFunctions.containsRaisingFunction(Expr)`:`boolean harmless = false;`(**把用例里的 3000 临时改成 300,或加超时**) | `SparkConstantFoldingTest#testAListOfValidStringConstantsKeepsTheInPredicateInAnsi` | 谓词是 `CaseExpr` |
| R3 (b) | `rewriteInPredicate`:把 `while (disjuncts.size() > 1) {...}` 整段换成左折叠:`Expr folded = disjuncts.get(0); for (int i = 1; i < disjuncts.size(); i++) { CompoundPredicate d = or(folded, disjuncts.get(i)); d.setDialectContext(semantics); ctx.analyze(d); folded = d; } disjuncts = Lists.newArrayList(folded);` | `#testAListWithARaisingItemIsRewrittenIntoABalancedOrTree` | 树深 60 多层 |
| R7 | `QueryAnalyzer`:条件改成 `if (true)` | `SparkQueryExtTest#testDefaultDialectPivotKeepsOnlyTheMeasure` | 计划里有 `'\|'` |
| R8 | `hashCodeSelf` 改回 `return Objects.hashCode(opType, sparkArrayAccess);` | `SparkAnsiLazyEvaluationTest#testDefaultDialectArrayAccessKeepsItsHash` | 两个哈希不相等 |
| R9 | `resetAnalysisState` 末尾加回 `sparkPinnedReturnType = null; sparkTryForm = false;` | `SparkAnsiArithmeticRewriteTest#testResetAnalysisStateKeepsTheSparkRewriteDecisions` | null 和 false |
| R14 | `isEmptyInPredicateAt` 里的 `if (offending == token \|\| ...)` 改成 `if (true)` | `SparkVersion42ParserTest#testEmptyInPredicateClassIsOnlyForTheEmptyListItself` | 4.2 下是 `[INVALID_SQL_SYNTAX]` |

R1、R15 的名单一致性:只在 BE `spark_errors.h` 里删掉 `"spark_decimal_divide"` 或 `"spark_split_part"` 一个名字,跑 FE `SparkAnsiLazyEvaluationTest#testFeRaisingFunctionListMatchesBackend`(它读头文件文本,不用重编 BE),应当红。

**之后**:重部署 FE、BE(核对 sha256 和启动时间),harness 四组重跑。预期的漂移:

- `agg_decimal_div` 以及其他 DECIMAL 除法探针:朝 Spark 靠拢(见 R1 的 allowlist 建议);
- 字符串转日期/时间戳/浮点、`parse_url`、`make_date`、`split_part` 的探针:只应朝 Spark 靠拢;
- 建议在 `ansi_errors` 组补探针(我没有动探针):R1 表的前四行和三条报错行;`cast('2020' as date)`、`cast('2020-01' as timestamp)`、`cast('20200101' as date)`、`cast('2020-01-01T10:00:00+08:00' as timestamp)`;`cast('inff' as double)`、`cast('0x10' as double)`、`cast('3.4028235677973366e38' as float)`;`parse_url('http://a.com/路径?q=中','QUERY')`、`parse_url('http://a.com/?q=a|b','QUERY')`、`parse_url('mailto:a@b.com','PATH')`;`make_date(0,1,1)`;`split_part('a,b', ',', x)` 的两种写法。实测与本报告的期望值对不上时写"待决定",不要改 allowlist 迁就。
- T4 的 22 条探针和故障注入要重跑(R15 往"总会报错"名单里加了一个函数)。
- 性能:按 N25 的方法补测 DECIMAL 除法一格(`sum(d1 / d2)`,默认方言对 Spark 方言),以及 R16 说的两格。

## 4. 需要决定的事

- **D1(R15 的副作用,建议先看)**:`spark_split_part` 现在在所有模式下都会报错,而 FE 的两道保护(公共子表达式不外提、OLAP 谓词不拆分)只在"Spark 方言 + ANSI 会话"下打开(就是 R6)。LEGACY 会话里 `where n <> 0 and split_part(s, ',', n) = 'a'` 的两个合取项可能被拆成独立谓词,BE 在 `n = 0` 的行上报错,而 Spark 在这里不会报(AND 短路)。改之前这种行得 NULL、被过滤掉,查询能跑。这和 D2(`element_at` 的 LEGACY 形式)是同一类问题,但 `split_part` 更常用。三个选择:(1) 接受,等 5a/R6 改成按表达式判定;(2) 把 R6 提前到这一批做;(3) R15 退回去,part=0 继续返回 NULL,等 R6 做完再开。我按任务要求做了改动,没有替你选。
- **D2(R2 的做法)**:折叠放在算子层,靠 `ScalarOperatorEvaluator` 里的一个钩子,AST 和视图 SQL 里仍是 `spark_string_to_*` 调用。如果要求"分析完的 AST 里就是字面量",要另做,并且要改 30 多处现有断言。
- **D3(R5 带来的行为变化)**:带时区的时间戳字符串现在会换算到会话时区(以前偏移量被丢掉);落在夏令时空档里的墙上时间前移;只有时间的字符串(`'12:34:56'`)合法,日期取当天,所以结果随执行日期变化。这些都是 Spark 的行为,但对已有查询是变化,LEGACY 下也生效。
- **D4(R1 的性能)**:DECIMAL 除法全部走逐行函数(有 int128 快路径),没有测过;`+ - *` 只有精度超 38 位的才走。要不要在收尾的性能格子里加 DECIMAL 除法一格。
- **D5**:`spark_decimal_div_check`(400120)FE 不再生成。现在保留着函数、注册和两边名单,为的是少动;要不要在这一批删掉。
- **D6(R3)**:列表里确实有会报错的项时仍然改写成 OR 树(已平衡)。要不要再加长度上限(超过就回退成急切求值,并在文档里写明),上限取多少。
- **D7(R2 范围外)**:`cast(1.5 as decimal(10,2))` 这类数值常量转 DECIMAL 仍是 `spark_cast_decimal`,不折叠,`dec_col = cast(1.5 as decimal(10,2))` 一样不能裁剪;ANSI 下 `int_col = '7'` 折叠后列一侧还有 `CAST(int_col AS BIGINT)`。这两条审查没有列,要不要补。
- **D8(日期范围)**:年份只支持 0–9999,`0000-02-29` 按非法;FE 不折叠年份 0。Spark 支持带符号的 6 到 7 位年份。
- **D9(R4)**:IPv6 字面量的校验是近似的,要不要移植 JDK 的 `parseIPv6Reference`。
- **D10(R14)**:空 IN 之后还有别的语法错时错误类仍和 4.2 不同,要对齐得改文法。
- **D11(R16)**:`string_to_decimal` 的去分配改造做不做,先测再定。
- **D12**:R6、R13 按要求没有改。

## 5. 原生文件的改动,以及为什么原生方言行为不变

| 文件 | 改了什么 | 原生方言为什么不变 |
|---|---|---|
| `sql/optimizer/rewrite/ScalarOperatorEvaluator.java` | 一个 import;`evaluation()` 在"NULL 参数直接得 NULL"之后、查常量函数表之前加 5 行:`SparkConstantFolding.fold(root)` 非 null 就返回它 | `fold` 第一步看函数名,不以 `spark_string_to_` 开头立即返回 null,后面的流程一个字没动。这些函数只有 Spark 方言的改写会生成。钩子在 `disable_function_fold_constants`、"子节点全是常量"、`fn == null` 三个原有判断之后,不会绕过它们 |
| `sql/analyzer/QueryAnalyzer.java` | 一个 import;PIVOT 改写里"保留度量之后的参数"的循环外面加条件 `originalCall.isSparkDialect() \|\| SparkSemantics.of(originalCall) != null` | 原生解析器建的节点两个条件都为假,只传 `caseWhen` 一个参数,和基线 `216ff3f5205` 之前的行为相同(R7 就是为了恢复它) |
| `sql/optimizer/operator/scalar/CollectionElementOperator.java` | `hashCodeSelf` 在 `sparkArrayAccess == 0` 时返回 `Objects.hashCode(opType)` | 原生节点的 `sparkArrayAccess` 恒为 0,哈希值回到基线的算法(R8) |
| `sql/ast/expression/FunctionCallExpr.java` | `resetAnalysisState` 不再清 `sparkPinnedReturnType`、`sparkTryForm` | 这两个字段只有 Spark 改写会赋值,原生下恒为 null 和 false,清不清没有区别 |
| `catalog/FunctionSet.java` | 新增 4 个字符串常量 | 只是常量;NULL 参数折叠的豁免名单没有动 |
| `be/src/exprs/split_part.cpp` | 只改 `StringFunctions::spark_split_part` 里 part 为 0 的分支和它的注释 | 原生 `split_part` 的函数体没有动;`spark_split_part` 只有 Spark 方言会生成 |
| `gensrc/script/functions.py` | 末尾新增 400153–400156 四行 | 只新增 `spark_decimal_*`,已有函数的 id 和签名不变 |

BE 的 `kSparkAlwaysRaisingFunctions` 多了 `spark_split_part`:原生方言的表达式里不会出现这个函数名,`may_raise_error()` 对原生表达式仍恒为假。

## 6. 还没有在 Spark 上实测的期望值(请实施者在两版上补测)

用 `spark-sql --master local[2] --conf spark.sql.ansi.enabled=true/false --conf spark.sql.session.timeZone=UTC -e "..."`,两版各跑:

| 用在哪 | SQL | 我按源码/推算写的期望 |
|---|---|---|
| FE `testAggregateDecimalDivisionUsesTheSparkResultType` | `select typeof(sum(a)/count(1)) from values (cast(1 as decimal(9,3))) t(a)` | `decimal(38,22)` |
| BE `decimalDivideUsesTheSparkResultScale` 的 DECIMAL32 行 | `select typeof(cast(1 as decimal(4,2)) / cast(3 as decimal(2,0))), cast(1 as decimal(4,2)) / cast(3 as decimal(2,0)), cast(-1 as decimal(4,2)) / cast(3 as decimal(2,0))` | `decimal(8,6)`、`0.333333`、`-0.333333` |
| BE 同一条的 `6/3` 行、乘法的 `2*3` 行 | `select cast(6 as decimal(38,10)) / cast(3 as decimal(38,10)), cast(2 as decimal(38,6)) * cast(3 as decimal(38,6))` | `2.000000`、`6.000000` |
| BE `stringToFloatRoundsTheTextOnce` 第 8 行 | `select cast('0x1p-149' as float), cast('1.5f' as float)` | `1.4E-45`、`1.5` |
| BE `stringToDoubleFollowsTheJavaGrammar` | `select cast('-0x1p-1' as double), cast('1e400' as double), cast('-1e400' as double)` | `-0.5`、`Infinity`、`-Infinity` |
| BE `stringToDateFollows...` 的两行 | `select cast('' as date), cast('12345678-01-01' as date), cast('-2020-01-01' as date)` | 前两个 NULL;第三个 Spark 是公元前的日期,SR 存不了,按非法处理(见 D8) |
| R5 夏令时(只测了 4.2.0) | 3.5.2 加 `--conf spark.sql.session.timeZone=America/Los_Angeles`:`select cast('2021-03-14 02:30:00' as timestamp), cast('2021-11-07 01:30:00' as timestamp)` | `2021-03-14 03:30:00`、`2021-11-07 01:30:00` |
| R5 只有时间的字符串(只测了 4.2.0) | 3.5.2:`select cast('12:34:56' as timestamp) is not null, cast('T12:34' as timestamp) is not null` | `true`、`true` |
| R14(只测了 4.2.0) | 3.5.2:`select ,1 from range(1) where 1 in ()`;两版:`select 1 +* 2, 1 in ()` | 都是 `PARSE_SYNTAX_ERROR` |
| R3 | `select 1 in ('1','a')`,ansi=true | `true`(沿用旧证据,这次没重测) |
| R7 | 在基线 `19dcb0cfb24` 的默认方言下:`pivot (group_concat(v, '\|') for c in ('a','b'))` | 结果里没有 `\|`(审查按代码推的,我也没实测) |

实测和期望对不上的,写"待决定",不要改断言或 allowlist 迁就。

## 7. 未处理

- R6、R13:按要求不改。
- R16:`string_to_decimal` 的去分配改造没做,性能没有测(第 1 节 R16)。
- R3 的列表长度上限、R14 的"空 IN 之后还有语法错"、R4 的 IPv6 严格校验、R2 范围外的数值常量转 DECIMAL:都没做,见第 4 节 D6、D10、D9、D7。
