# 审计交付 4:FE 全套 3 处失败(`/tmp/b3-r3-fe-full.log`,583 tests,2 Failures,1 Error)

工作树 `sr-worktrees/port41`,基线 `216ff3f5205`,未提交。审计侧只改源码与测试,没有编译、没有跑测试。

结论:三处都是**测试写错**,实现与 BE、基线一致;三处都按依据改测试,没有放宽断言(第 2、3 处反而更严)。主代码只改了两段注释,没有行为改动。

---

## 1. `SparkConstantFoldingTest#testTimestampConstantsFollowSparkStringToTimestamp`(Failure)

**现象**:`spark_string_to_timestamp('2020-01-01 10:00+01:00', 0)` 折叠成 NULL 常量,测试期望保留调用。

**根因:测试的期望值错了,不是 FE 实现缺陷。** 实施者的初步判断(`+` 进 INVALID 分支是错的)不成立:

- BE `parse_spark_timestamp_text`(`be/src/exprs/spark_string_functions.cpp`,逐句移植 `SparkDateTimeUtils.parseTimestampString`)在 `i == 3 || i == 4`(时、分段)遇到非 `:` 字符直接 `return false`;只有在秒或小数段(`i == 5 || i == 6`)之后,剩下的文本才当时区读。所以没有秒的 `10:00+01:00` 在 BE 里是非法串:LEGACY/TRY 得 NULL,ANSI 报 `CAST_INVALID_INPUT`。
- 同一结论有两处实测证据:BE 函数注释写明 "'2020-01-01 10:00+01:00' (a zone needs the seconds) are NULL";BE gtest `SparkAnsiStringCastTest.stringToTimestampFollowsSparkStringToTimestamp`(`be/test/exprs/spark_ansi_functions_test.cpp:1921`、`:1950`)把它列在 NULL / CAST_INVALID_INPUT 一行;`audit-b3-fable-r2.md` 第 120 行的 R5 实测也是 "NULL(时区前必须有秒)"。
- FE `SparkConstantFolding.timestamp()` 在 LEGACY/TRY 折成 NULL、在 ANSI 保留调用,和 BE 完全一致。测试把这条串放进了 `assertLeftToTheBackend`(期望三种模式都保留调用),和 BE 自己的 gtest 矛盾,这是 R5 写 FE 测试时放错了列表。

**FE 与 BE 解析器的"非法"分支逐条核对**(原则:FE 判非法的,BE 必须也判非法;拿不准就 UNKNOWN):

| 函数 | FE 判 INVALID 的分支 | BE 对应 | 结论 |
|---|---|---|---|
| `timestamp()` | 空串;`i==2` 非空格/`T`;`i==3/4` 非 `:`;分隔前段位数不合法;非小数段超过 6 位;结尾段位数不合法;时 > 23、分/秒 > 59;年 0 的非法月日;年不在 1–9999 或日期非法 | `parse_spark_timestamp_text` 同位置 `return false`;`LocalTime.of` 检查;`is_storable_date`(年 0–9999,`date::check`) | 一致。带时区、只有时间、`T` 开头、`i<2` 的非 `-` 字符(含 `12:34` 形式)FE 都已返回 UNKNOWN;秒段后遇到 `.` 以外的字符(时区)也是 UNKNOWN;DST 空隙和年 0 是 BACKEND |
| `date()` | 空串;`-` 前位数不合法;非数字;超过 7 位;结尾位数不合法;`yyyy`/`yyyy-mm` 后还有字符;日期非法 | `parse_spark_date` 逐句相同,`is_storable_date` | 一致 |
| `integral()` | 空串;只有符号;非数字(宽松形式允许一个 `.` 及其后的数字);超范围 | `parse_spark_integral` 同;窄整数 `_ansi` 先按 int32 解析再比范围 | 一致(`_ansi` 形式 INVALID 本来就保留调用) |
| `floating()` | 空串;Java 浮点语法不认且不是 Spark 特殊字面量 | `classify_java_floating` 语法逐句相同,特殊字面量集合相同;`String.trim` 与 `java_trim` 都去掉 ≤ 0x20 | 一致;JDK 解析抛异常时 `convert` 兜底 UNKNOWN |
| `decimal()` | 符号/数字/一个点/指数的语法错误;指数 > 400;HALF_UP 后超精度 | `parse_spark_decimal_text` 逐句相同;`rescale` 后 `digits.size() <= precision` | 一致;DECIMAL256 与精度 > 38 FE 返回 UNKNOWN |
| `bool()` | 不在 t/true/y/yes/1、f/false/n/no/0 里 | `equals_ascii_ci` 同一集合,`java_trim` | 一致 |

没有发现"BE 可能判合法、FE 却判非法"的分支,所以实现不改。

**改动**

- `fe/fe-core/src/test/java/com/starrocks/connector/parser/spark/SparkConstantFoldingTest.java`
  - `testTimestampConstantsFollowSparkStringToTimestamp`(第 218 行起):把 `"2020-01-01 10:00+01:00"` 从 `assertLeftToTheBackend` 列表移到 `assertInvalid` 列表(第 231–235 行,附依据注释)。
  - 新增 `testTimestampZoneFormsFollowTheBackend`(第 245–267 行),按任务要求覆盖多种时区写法:
    - 有秒,三种模式都保留调用:`+01:00`、`T...Z`、` UTC`、` Asia/Shanghai`、`.123+01:00`、` GMT+8`、` CST`、` Not/AZone`(最后一个 BE 得 NULL,FE 不判,交后端,属"拿不准就不折叠")。
    - 无秒,LEGACY/TRY 折 NULL、ANSI 保留调用:`10:00+01:00`、`10:00Z`、`10:00 UTC`、`10:00 Asia/Shanghai`、`10+01:00`、`2020-01-01Z`、`2020-01-01 UTC`。只有 `10:00+01:00` 有 Spark 实测;其余由 BE 解析器同一句(`i==2` 非空格/`T`,或 `i==3/4` 非 `:`)推出,FE 与 BE 的结果相同,不依赖实测。
- `fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/SparkConstantFolding.java` 第 637–638 行:只加注释,说明 `i==3/4` 的 INVALID 是有意的,防止以后被"修"成 UNKNOWN。

**改之前为什么红**:测试期望与 BE/Spark 相反,FE 按 BE 折成 NULL,`assertLeftToTheBackend` 的 `assertNull` 失败(mode 0)。

**取红方法**(证明新断言能失败,临时改,验完还原):
- 把 `SparkConstantFolding.java` 第 639 行 `return INVALID;` 改成 `return UNKNOWN;`:`testTimestampConstantsFollowSparkStringToTimestamp` 与 `testTimestampZoneFormsFollowTheBackend` 的 `assertInvalid`("must fold to NULL")失败。
- 把第 644 行 `i == 5` 分支里的 `return UNKNOWN;`(注释 "the rest of the string is a zone")改成 `return INVALID;`:`testTimestampZoneFormsFollowTheBackend` 的 `assertLeftToTheBackend` 失败。

## 2. `SparkQueryExtTest#testDefaultDialectPivotKeepsOnlyTheMeasure`(Error)

**现象**:默认方言 `select * from sales pivot (group_concat(product, '|') for yr in (2020, 2021))` 报 `group_concat should have output expressions before [ORDER BY]`。

**根因:测试的 SQL 在基线上本来就报这个错,测试写错了。** 依据:

- 基线 `216ff3f5205`(以及 `3e81995c7c7`)的 `QueryAnalyzer.visitPivotRelation` 第 1807 行:`new FunctionCallExpr(pivotAggregation.getFunctionCallExpr().getFnName().toString(), Lists.newArrayList(caseWhen))`,只传 `caseWhen` 一个参数。
- StarRocks 解析器(`AstBuilder` 第 8291 行起)给 `group_concat` 总是补上分隔符参数(没有 `SEPARATOR` 时补 `','`,legacy 模式单参数时补 `', '`),所以解析后的 `group_concat` 至少 2 个参数;改写成单参数后,`ExpressionAnalyzer.checkFunction` 的 `start < 2` 检查(基线第 1965 行就有)报这条错。
- 当前 R7 门控 `originalCall.isSparkDialect() || SparkSemantics.of(originalCall) != null` 在默认方言下为假,改写与基线逐字相同,所以报的是同一条错。这正说明默认方言没有带上度量之后的参数;如果带上了(R7 修掉的缺陷),改写是 `group_concat(caseWhen, '|', ',')`,能通过分析并进计划。
- `audit-b3-fable-r2.md` R7 一节原文写明 "期望来自基线代码……没有在基线上实测",推断"计划里没有 `'|'`"时漏了 `group_concat` 的分隔符检查。

**改动**:`fe/fe-core/src/test/java/com/starrocks/connector/parser/spark/SparkQueryExtTest.java`

- 第 591–609 行:测试改为断言默认方言下抛 `SemanticException`,消息含基线的那句 `group_concat should have output expressions before [ORDER BY]`;javadoc 写明依据。
- 第 19 行:新增 `import com.starrocks.sql.analyzer.SemanticException;`(按字母序位于 `AstToStringBuilder` 之后)。

实现(`QueryAnalyzer.java`)不改。

**改之前为什么红**:测试期望默认方言能出计划,而基线行为是分析报错,`getFragmentPlan` 抛异常。

**取红方法**:把 `QueryAnalyzer.java` R7 的条件临时改成 `true`(任何方言都带上后续参数):语句能出计划,`assertThrows` 失败。

## 3. 第 3 个失败:`SparkAnsiArithmeticRewriteTest#testDecimalPlusIntegralPromotesTheIntegralSide`(Failure)

**现象**:`expected spark_decimal_check in spark_decimal_add(spark_cast_decimal(99999999999999999999999999999999999999, 38, 0, 1), CAST(1 AS DECIMAL128(1,0)), 1)`。

**根因:断言落后于 R1 的设计,不是环境问题,也不是实现缺陷。** R1(审计交付 2)规定:`+ - *` 的精确结果超过 38 位时改调 `spark_decimal_add/subtract/multiply`。`decimal(38,0) + decimal(1,0)` 的精确精度是 `max(38, 1) + 0 + 1 = 39 > 38`,`SparkFunctionRewriter.rewriteDecimalArithmetic` 按 `decimalArithmeticNeedsAdjustment` 走 `spark_decimal_add`,结果类型调整为 `decimal(38,0)`,与日志里的实际表达式一致。R1 当时只把这条用例里的 `spark_decimal_div_check` 换成了 `spark_decimal_divide`,漏改了 `huge` 这一段仍期望 `spark_decimal_check` 的断言。

**改动**

- `fe/fe-core/src/test/java/com/starrocks/connector/parser/spark/SparkAnsiArithmeticRewriteTest.java` 第 541–558 行:`huge` 的 4 处断言(ANSI/LEGACY 的分析树与计划)把 `spark_decimal_check` 换成 `spark_decimal_add`,另加一条断言"没有 `spark_decimal_check`"(更严);类型断言 `decimal(38,0)` 不变;注释写明依据。`tj + 1`、`tj + tc`(精确结果 ≤ 38 位)仍断言 `spark_decimal_check`,不变。
- `fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/function/SparkFunctionRewriter.java` 第 1090–1092 行:只改注释。原注释把 `decimal(38,0) + 1` 当作"原生运算 + check"一形的例子,与 R1 后的实现矛盾,改为说明它走第二形。

**改之前为什么红**:R1 后该表达式不再有 `spark_decimal_check`,`assertCall` 的 `assertNotNull` 失败。

**取红方法**:把 `SparkFunctionRewriter.rewriteDecimalArithmetic` 里 `|| decimalArithmeticNeedsAdjustment(...)` 临时删掉:`huge` 退回原生 + check,`assertCall(..., "spark_decimal_add", ...)` 失败。

**风险(不阻塞)**:BE 的 `spark_decimal_add` 对 `(38,0) + (1,0)` 溢出的值(LEGACY NULL、ANSI `NUMERIC_VALUE_OUT_OF_RANGE`)没有专门的 gtest,现有 `decimalAddSubtractMultiplyKeepTheIntegerDigitsAbove38` 只测了乘法溢出;部署后由 harness 探针 `ansi_err_15`(`tools/spark-compat/diff/probes/ansi_errors.sql` 第 19 行)和 `spark_LEGACY.jsonl` 第 146 行那条覆盖。

---

## 给实施者的测试指令

1. 编译后先跑三个类:
   `SparkConstantFoldingTest`、`SparkQueryExtTest`、`SparkAnsiArithmeticRewriteTest`(`-Dtest=SparkConstantFoldingTest,SparkQueryExtTest,SparkAnsiArithmeticRewriteTest`)。期望全绿,其中 `SparkConstantFoldingTest` 比原来多 1 个用例(10 个)。
2. 按上面三条"取红方法"各做一次,贴失败输出,验完还原(sha256 与改前一致)。
3. 跑 checkstyle(三个测试文件与两个主文件:改动行都已核对行长 ≤ 130、无通配 import、import 顺序)。
4. **N35 子集不用重跑**:主代码只改了注释,没有行为变化;测试改动只在 `connector/parser/spark` 下这三个类。FE 全套按原计划在下一轮全量里跑一次即可。

## 需要决定的事

- 无必须拍板的事。三处都按"测试写错就改测试并写依据"处理;若需求负责人认为第 2 处应改为"默认方言下 `group_concat` 进 PIVOT 也能用"(这是改变基线行为),那是新需求,不在本批。
