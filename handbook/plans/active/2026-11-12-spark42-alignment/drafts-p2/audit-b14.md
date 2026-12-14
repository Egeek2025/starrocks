# 第 14 批审计:Spark 方言对齐 P1 函数(get、now、percentile_cont)

审计代理 2026-12-14 写。施工说明 `batch14-p1-functions.md`(权威),工作树 `port41`,基线 HEAD `c6195611426`(施工说明提交;
其前一个提交即施工说明写的 `34f4543a22b` 之后)。**没有编译、没有跑任何 FE 单测或 test/sql**(本机无编译环境),也没有
提交。下面"期望"都是按代码推出来的,第一次 fe-ut 时以实测为准。本机只跑过纯 Python 检查:toggle off→on 往返、
`run.load_allowlist` 读新条目、function_status.csv 的 CRLF。

## 1. 结论

- 只改 FE(施工说明 0 节):没有新 BE 函数,`.g4` 没动(`#percentile` 语法节点原本就在,只补了 visitor)。
- percentile_cont WITHIN GROUP:解析期产出带 Spark 标记的 `percentile_cont(x, p, desc)`(第三参是 BOOLEAN 常量),
  分析期 `SparkFunctionRewriter.rewritePercentileContWithinGroup` 做类型检查并改写成原生
  `percentile_cont(CAST(x AS DOUBLE), CAST(p' AS DOUBLE))`,DESC 时 `p' = 1 - p`。窗口形式与 `percentile_disc ... WITHIN GROUP`
  在解析期报 SemanticException(不降级到原生解析)。
- 函数形式 `percentile_cont(x, p)` / `percentile_disc(x, p)`:新增解析期规则,3.5 报 UNRESOLVED_ROUTINE、4.2 报 WRONG_NUM_ARGS;
  `percentile(x, p)`、`median(x)` 在解析期直接生成原生 `fn("percentile_cont", ...)`,不再经过规则表,不受影响(有守卫用例)。
- get:检查放在已有的分析期钩子 `SparkDialectHooks.analyzeCollectionElement`(get 的 CollectionElementExpr 有唯一的标志组合:
  0 基、无访问种类、非 element_at/elt),由 `SparkFunctionRewriter.checkSparkGet` 判定;解析期仍生成同一个 CollectionElementExpr,
  已对齐的取值、越界 NULL、下标 +1 与 INT 转换、子字段裁剪的计划形状都不变。
- now:`now`/`current_timestamp`/`localtimestamp` 带参数时报 WRONG_NUM_ARGS(两版同文案),不带参数仍是 `now(6)` 等。
- 测试:新 `SparkP1FunctionsTest`(14 例,多数 3.5/4.2 各跑);test/sql `test_spark_b14_p1_functions`(49 条语句,R 只写 Spark 实测值,
  原生方言一段除外);撤改脚本 `toggle-fixes-m.py`(M1–M4)本机往返 sha1 复原;`cycle.sh` 的 revert 与同步前缀接受 M。
- 待确认 10 条(第 7 节);最大的风险是没编译过的 FE 代码与 R 文件(第 8、9 节)。

## 2. 改动清单

FE main(`fe/fe-core/src/main/java/com/starrocks/connector/parser/spark`,6 个,全部是 Spark 包,原生文件 0 行改动):

| 文件 | 性质 | 内容 |
|---|---|---|
| `function/SparkP1Functions.java` | 新 | 函数形式规则、`wrongNumArgs`、`percentileContWithinGroup`(产出带标记调用)、窗口与 disc 的报错文案 |
| `function/Spark2SRFunctionCallTransformer.java` | 改 1 行 | 静态块加 `SparkP1Functions.registerAll()` |
| `function/SparkDateTimeFunctions.java` | 改 3 条规则 | now/current_timestamp/localtimestamp 带参数时 `SparkP1Functions.wrongNumArgs(c, 0)` |
| `SparkExprBuilder.java` | 加方法 | `visitPercentile`;import `SparkP1Functions` |
| `function/SparkFunctionRewriter.java` | 加 case 与方法 | `case FunctionSet.PERCENTILE_CONT`、`rewritePercentileContWithinGroup`、`percentageLiteral`、`checkSparkGet`;4 个 import |
| `SparkDialectHooks.java` | 加 9 行 | `analyzeCollectionElement` 开头识别 get 并调 `checkSparkGet` |

FE test:新 `fe/fe-core/src/test/java/com/starrocks/connector/parser/spark/SparkP1FunctionsTest.java`。

工具与文档:`tools/spark-compat/golden/function_status.csv`(get、now、percentile_cont 三行改为 `aligned,fe,14,measured+test`,
文件仍是 CRLF,132 行 132 个 `\r\n`);`tools/spark-compat/diff/allowlist.csv`(+16 行,见 5.4);
`docs/en/sql-reference/Spark_sql_dialect.md`(+4 条:Supported 一条、Unsupported 两条、Accepted differences 一条)。

test/sql:`test/sql/test_spark_b14_p1_functions/{T,R}/test_spark_b14_p1_functions`。

审计材料:`plan-audit/toggle-fixes-m.py`(新)、`cycle/cycle.sh`(PREFIXES、revert 接受 M 项与全量链)、本报告。

## 3. 施工说明逐条对照

### 3.1 percentile_cont WITHIN GROUP(2.1)

| 要求 | 做法 |
|---|---|
| `#percentile` 加 visitor | `SparkExprBuilder.visitPercentile`(public,SparkAstBuilder 按方法签名自动分派) |
| 解析期只记 x、p、DESC,产出带 Spark 标记的调用,类型检查放分析期 | `SparkP1Functions.percentileContWithinGroup` = `sparkFn("percentile_cont", [x, p, BoolLiteral(desc)])`。用原生名而不是新标记名:改写前后名字都是聚合函数,`QueryAnalyzer` 里按名字判断聚合的路径(别名改写)不受影响;第三个 BOOLEAN 参数把它和 percentile/median 生成的原生两参调用区分开 |
| 改写成原生 `percentile_cont(CAST(x AS DOUBLE), p')`,ASC p、DESC 1-p | `rewritePercentileContWithinGroup`;`1 - p` 用 BigDecimal 算(0.1 DESC 得 0.9,不是 0.9000000000000001) |
| 视图原样回读,字面量显式 CAST | x 用 `storedTypedCastTo(DOUBLE)`(列与字面量都是显式 CAST,已是 DOUBLE 的列不包);p' 是 `CAST(<DOUBLE 字面量> AS DOUBLE)`。单测 `testWithinGroupInAView` 在两种方言回读,核对签名 DOUBLE,DOUBLE、值 DOUBLE、p' = 0.75/0.5/0.3 |
| 数值(含 DECIMAL、LARGEINT)转 DOUBLE;STRING 转 DOUBLE;DATE/DATETIME/BOOLEAN/复杂类型报 UNEXPECTED_INPUT_TYPE,3.5/4.2 文案 | `isNumericType()`(含 DECIMAL、LARGEINT)与 NULL → DOUBLE;STRING → `toDouble`,即 Spark 的 `spark_string_to_double`(带语句的 ANSI 模式);其余报 `Parameter 1` / `The first parameter requires the ("NUMERIC" or "INTERVAL DAY TO SECOND" or "INTERVAL YEAR TO MONTH") type` |
| p 必须可折叠 → NON_FOLDABLE_INPUT;不在 [0,1] → VALUE_OUT_OF_RANGE(含 `1.5D`) | `!isConstant()` 报 NON_FOLDABLE(3.5 `the input percentage`,4.2 ``the input `percentage` ``);数值字面量(含 Spark 的 `-1 * k`)越界报 `(current value = 1.5D)`,值用 `Double.toString + "D"` |
| NULLS FIRST/LAST 忽略 | visitor 不读 nullOrder |
| FILTER 沿用 CASE WHEN | 与 `visitFunctionCall` 的 `FILTER_AS_CASE_AGGREGATES` 同写法,`CASE WHEN cond THEN x END` 带快照 |
| OVER 报错,文案写清楚 | `percentile_cont(p) WITHIN GROUP (ORDER BY x) with OVER is not supported in the Spark dialect; compute it with GROUP BY and join the result back` |
| percentile_disc WITHIN GROUP 报错 | `percentile_disc(p) WITHIN GROUP (ORDER BY x) is not supported in the Spark dialect: Spark's discrete percentile differs from the native percentile_disc`(带 OVER 时也报这条) |
| 结果 DOUBLE,typeof double | 原生 `(DOUBLE, DOUBLE) -> DOUBLE` 重载;单测 `testWithinGroupRunsTheNativePercentileCont` 断言 typeof |

报错都不带 4.2 的 `SQLSTATE: ...` 与 `; line 1 pos 7`,与第 13 批 format_number 一致(2.5)。报错里的表达式文本用 SR 的
`ExprToSql`(如 `'1'` 带引号、数组是 `[10,20,30]`),与 Spark 打印不同;harness 只比错误类。

### 3.2 函数形式(2.2)

| 要求 | 做法 |
|---|---|
| 3.5 UNRESOLVED_ROUTINE,4.2 WRONG_NUM_ARGS(文案按证据) | `SparkP1Functions.functionForm`,解析期 SemanticException(不降级);4.2 的 actual number 是实际参数个数 |
| 只拦用户写的名字,percentile/median 不受影响 | 规则只在 `Spark2SRFunctionCallTransformer.convert` 按用户写的名字查;`percentile`/`median` 的规则返回 `fn("percentile_cont", ...)`,不再回到规则表。守卫用例 `testPercentileAndMedianKeepTheNativePercentileCont` 与 test/sql 一条 |
| Spark42NewFunctions 名单里的两个名字在 4.2 改为本批处理 | 规则先于名单检查(`SparkFunctionCallTranslator` 第 1 步),名单本身不改(`SparkVersionAlignmentTest` 断言名单含 percentile_cont,保持) |

### 3.3 get(2.3)

| 要求 | 做法 |
|---|---|
| G1:3.5 字符串下标报 INTEGRAL;4.2 转 INT 取值 | 3.5:`Cannot resolve "<arr>[<idx>]" ... Parameter 2 requires the "INTEGRAL" type, however "<idx>" has the type "STRING".`;4.2:`SparkTypeCoercion.castTo(idx, INT, ansi)` = `spark_string_to_int[_ansi]`,其后照旧 +1 与 INT 转换 |
| G2:第一个参数不是数组时两版各报 Spark 的错误 | 4.2:`Cannot resolve "get(<m>, <idx>)" ... The first parameter requires the "ARRAY" type`;3.5 先查下标(实测 `p1_get_map` 报的是 Parameter 2 INTEGRAL),下标是整数时报 `Parameter 1 requires the "ARRAY" type`(未实测,待确认 7.1) |
| 检查放在哪里由审计代理定,不改已对齐行为与计划形状 | 放在分析期钩子:解析期节点不变,只在 get 首次分析时检查;数组分支清掉 0 基标志后不会再检查。其余下标类型(BIGINT、TINYINT、列、NULL)走原路径,`testGetKeepsTheAlignedAccess` 守卫 |

### 3.4 now(2.4)

`now(1)`、`current_timestamp(1)`、`localtimestamp(1)` 报 `[WRONG_NUM_ARGS.WITHOUT_SUGGESTION] The `<name>` requires 0 parameters but
the actual number is 1. Please, refer to 'https://spark.apache.org/docs/latest/sql-ref-functions.html' for a fix.`;无参数照旧。
N1 写进 docs 的 Accepted semantic differences,allowlist `p1_now_typeof`。

### 3.5 公共(2.5)

- 只在 Spark 方言生效:改写只对带 Spark 标记的调用、Spark 包的规则表与 Spark 标志的 CollectionElementExpr 生效;
  `testTheDefaultDialectKeepsItsFunctions` 与 test/sql 最后一条核对原生 `percentile_cont(g, 0.5)`、`now(1)`、`[10,20,30][1]`。
- docs/en:Supported 加 WITHIN GROUP 一条(含函数形式、单排序项、非字面量常量 p 由 BE 检查);Unsupported 加窗口与 disc 两条;
  Accepted differences 加 `localtimestamp()` 类型与 now 的参数。zh/ja 未动。
- function_status.csv 三行,保持 CRLF(用二进制读写,`file` 与 `\r\n` 计数都核对过)。

## 4. 对施工说明的偏离与补充

1. 施工说明写 `Spark42NewFunctions` "4.2 下改为本批的处理":名单没改,靠规则优先实现,效果相同。
2. 补了两类未实测的报错(施工说明未列,写在待确认):p 为 NULL(`UNEXPECTED_NULL`,否则原生 BE 读常量列会出错)与 p 为非数值
   (`UNEXPECTED_INPUT_TYPE`,要求 DOUBLE);4.2 只给一个参数的函数形式(`WITHIN_GROUP_MISSING`)。
3. 非字面量的常量 p(`0.1 + 0.2`,以及分析期被 Spark 算术改写过的 `-0.5`)不在 FE 判断范围,交给 BE 的
   `Percentile rate must be between 0 and 1`(SR 文案);DESC 时传 `1 - CAST(p AS DOUBLE)`。

## 5. 测试与撤改

### 5.1 FE `SparkP1FunctionsTest`(14 例)

| 用例 | 覆盖 | 版本 |
|---|---|---|
| testWithinGroupRunsTheNativePercentileCont | ASC/DESC/NULLS、0/1 边界、DOUBLE 字面量 p、结果 DOUBLE、签名 DOUBLE,DOUBLE、typeof | 两版 |
| testWithinGroupCastsTheValueToDouble | SMALLINT/INT/BIGINT/FLOAT/DECIMAL/NULL 显式 CAST,DOUBLE 不包,STRING 走 spark_string_to_double | 两版 |
| testWithinGroupFilterAndGroupBy | FILTER 成 CASE;GROUP BY 的计划里有 percentile_cont | 两版 |
| testWithinGroupRejectsANonNumericValue | TIMESTAMP/DATE/BOOLEAN 报错,两版文案 | 分版 |
| testWithinGroupChecksThePercentage | 1.5、1.5 DESC、2D 越界;列 p 不可折叠,两版文案 | 两版 + 分版 |
| testWithinGroupWindowAndPercentileDiscAreRejected | OVER、disc、disc + OVER | 两版 |
| testWithinGroupInAView | 视图定义在两种方言回读后的类型与 p' | 3.5 |
| testTheFunctionFormsAreRejected | 两个函数形式的两版报错 | 分版 |
| testPercentileAndMedianKeepTheNativePercentileCont | 守卫 | 两版 |
| testGetWithAStringIndex | 3.5 报错(常量与列);4.2 下标是 INT 且含 spark_string_to_int | 分版 |
| testGetOfAMap | map 的两版报错(含未实测的 3.5 整数下标) | 分版 |
| testGetKeepsTheAlignedAccess | 守卫:整数各类型、列、NULL 下标不变;map 下标不是 get | 两版 |
| testNowTakesNoArgument | 三个名字带参数报错;无参数仍是精度 6 | 两版 |
| testTheDefaultDialectKeepsItsFunctions | 原生方言 | — |

### 5.2 test/sql `test_spark_b14_p1_functions`

t14 = diff_t 第 1–28 行的 id、d、dt、g(值从 `tools/spark-compat/diff/work/data/diff_t.tsv` 抄)。DOUBLE 结果一律
`CAST(... AS STRING)`(Spark 方言走 Java `Double.toString`,输出 `6.0`,与 Spark 打印一致),布尔同理(`true`)。
3.5 段:p1_pc_basic/desc/bounds/decimal/group/nulls_empty/filter/nulls_last/vs_percentile/typeof 的值,bad_percent/column_percent/
date/two_items/函数形式/window/disc 的报错(REGEX),percentile 与 median,get 的值与两条报错,now 三条报错,now 的 typeof 与相等,
建视图 v14 并读回。4.2 段:basic+desc、date/column_percent 的 4.2 文案、两个函数形式的 WRONG_NUM_ARGS、get 字符串下标得 20、
get(map) 的 4.2 文案、now(1)、读视图。最后原生方言一条(SR 的值:`1 1 10`)。`p1_pc_double` 不进 test/sql(见 7.10)。
期望值我用 Python 按 Spark 的 Percentile 公式在这 28 行上复算过:6/3/9/0/10、7/6/5.5、FILTER 6、DECIMAL 0.9999,与证据一致。

### 5.3 撤改(toggle-fixes-m.py)

| 项 | 撤掉什么 | 变红的用例(SparkP1FunctionsTest) |
|---|---|---|
| M1 | `visitPercentile` 开头直接抛原来的 "Spark SQL syntax is not supported yet: Percentile" | testWithinGroup* 七例(RunsTheNative、CastsTheValue、FilterAndGroupBy、RejectsANonNumericValue、ChecksThePercentage、WindowAndPercentileDisc、InAView) |
| M2 | 函数形式规则返回 null(3.5 透传原生返回值;4.2 落到名单报 "Spark 4.2 function is not supported yet") | testTheFunctionFormsAreRejected |
| M3 | 钩子里 `if (sparkGet)` 改成 `if (false && sparkGet)` | testGetWithAStringIndex、testGetOfAMap |
| M4 | 三条规则的带参数分支改回 null(now/current_timestamp 透传原生,localtimestamp(int) 原生无此签名) | testNowTakesNoArgument |

守卫用例(testPercentileAndMedianKeepTheNativePercentileCont、testGetKeepsTheAlignedAccess、testTheDefaultDialectKeepsItsFunctions)
在任何撤改下都应是绿的。撤改态能编译:M1/M2 是运行时条件后的提前退出,后面的代码仍可达;M3 的 `false && sparkGet` 不是常量表达式;
M4 恢复的是原代码。每项 on 都不是 off 的子串,本机 off→on 往返四个文件 sha1 复原。

**全量 revert(不给项)在基线上就会失败**:本机在副本上试跑 `toggle-fixes.py … -l` 全量链,`toggle-fixes-f.py` 的 F2
(`SparkDialect.java`)与 `toggle-fixes-j.py` 的 J5(`QueryAnalyzer.java`)锚点在 HEAD 已不存在,与本批无关。实施者只按项撤
(`revert "SparkP1FunctionsTest" M1` 等)。

### 5.4 allowlist(+16 行 LEGACY;需求负责人另复制 16 行 CORRECTED,见 7.1 第 8 条)

| 探针 | 版本 | 理由 | Spark 值 | SR 值 |
|---|---|---|---|---|
| p1_now_typeof | 3.5、4.2 | N1,SR 无 TIMESTAMP_NTZ | 证据 | `timestamp,timestamp,timestamp`(l1fix4 实测,本批不变) |
| p1_pc_window | 3.5、4.2 | P2 | 证据 | **空,待 harness 后补** |
| p1_median_window | 3.5、4.2 | P2 同类(原有差异,待确认 7.7) | 证据 | l1fix4 证据里的报错原文(本批不变,需核对 harness 的原文是否一致) |
| p1_pc_disc、p1_pd_points、p1_pd_desc、p1_pd_types、p1_pd_even | 3.5、4.2 | D8 | 证据 | **空,待 harness 后补** |

Spark 值是用正则从 `spark-{3.5.2,4.2.0}-LEGACY.txt` 的 OK 行取的 schema 与 rows(JSON),`run.load_allowlist` 能读。
不需要条目的:P6(4.2 两边都报错,both_error 不算失败)、各报错探针(both_error)、`p1_pc_double`(harness 把 DOUBLE 按数值比,
`-0.0 == 0.0`)。SR 值为空的条目在 harness 里会报 "allowlist entry has no recorded expected values"(drift),这是预期,
由实施者贴出 SR 侧原文、需求负责人补。CORRECTED 策略没有 Spark 证据,一条没写(待确认 7.8)。

## 6. 本机核对

- `toggle-fixes-m.py off`/`on`、逐项 off/on:四个文件 sha1 与改动后一致,REVERTED 残留 0。
- `bash -n cycle.sh` 通过。
- `run.load_allowlist`:1256 条,p1_ 16 条,spark_expected 都含 rows 与 schema。
- function_status.csv:132 行全部 CRLF。
- 改动的 Java 文件没有超过 130 列的行。

## 7. 待需求负责人确认

1. **get:3.5 非数组 + 整数下标**(如 `get(map(1,'a'), 1)`):未实测。按 Spark 3.5 源码 `GetArrayItem` 的输入类型是
   (AnyDataType, IntegralType),这种调用在 Spark 3.5 可能是内部错误而不是类型错误。现在报 `Parameter 1 requires the "ARRAY" type`。
2. **get:3.5 的 DECIMAL/DOUBLE/BOOLEAN 下标**:Spark 3.5 很可能都报 INTEGRAL(未实测),本批只拦 STRING(实测的那条),
   其余保持原行为(数值下标转 INT 取值)。4.2 对这些类型的隐式转换也未实测。
3. **p 为 NULL / 非数值**:`UNEXPECTED_NULL`(`The `percentage` must not be null.`)与 `UNEXPECTED_INPUT_TYPE`(要求 "DOUBLE")
   的文案是按 Spark 源码写的,未实测。Spark LEGACY 下字符串 p(`'0.5'`)会隐式转 DOUBLE,这里报错。
4. **4.2 `percentile_cont(0.5)` 不带 WITHIN GROUP**:文案 `[INVALID_WITHIN_GROUP_EXPRESSION.WITHIN_GROUP_MISSING] ...` 未实测。
5. **非字面量常量 p**:范围由 BE 检查,报 SR 文案 `Percentile rate must be between 0 and 1`;Spark 报 VALUE_OUT_OF_RANGE。
   `-0.5` 若在分析期已被 Spark 算术改写(如 DECIMAL 运算变成 spark_* 调用),也会落到这条。
6. **STRING x 在 ANSI 下**:用 `spark_string_to_double` 的 ANSI 变体,非法字符串报错。Spark 4.2 ANSI 下 `percentile_cont ... (ORDER BY s)`
   是隐式转换还是类型错误,没有实测(施工说明要求核对 4.2 ansi 探针,本机不能启动 Spark,写进风险)。
7. **p1_median_window 进 allowlist**:不在施工说明列的四类里,但它是 P2 同类的原有差异(`median(g) OVER` 本来就报
   "not supported with OVER clause"),不进 allowlist harness 就会失败。SR 值取自 sr-l1fix4 证据的打印,可能与 harness 记录的原文
   有细微差别(末尾的 `..`、空格)。
8. **CORRECTED 策略的 allowlist**:harness 默认跑 LEGACY,CORRECTED;CORRECTED 的 Spark 值没有证据,这 8 个探针 × 2 版本的
   CORRECTED 条目一条没写。可以让实施者对 p1_functions 只跑 `--policies LEGACY`,或用 harness 的输出补齐。
9. **DESC 的浮点末位**:Spark 是倒序排序后按 `(n-1)*p` 插值,这里是正序按 `(n-1)*(1-p)` 插值,数学上相等,插值不在整数位时末位
   可能差 1 ulp。harness 对 DOUBLE 有相对容差(1e-9,aggregates 组 1e-7),test/sql 只用了结果是整数或 .5 的情形。
10. **p1_pc_double 的 -0.0**:Spark 得 `-0.0`。原生插值公式 `lo + (u - i) * (hi - lo)` 在 0 与 -0 之间永远得 `+0.0`,FE 改写修不了
    (要么改 BE 公式,要么取负再取负,后者在其他数据上会把 `0.0` 变成 `-0.0`)。harness 把 `-0.0` 与 `0` 按数值视为相等,不需要
    allowlist;test/sql 不收这条。若要逐位一致,需要改 BE。

### 7.1 需求负责人裁定(2026-12-14)

1–5:接受现状(都是未实测的边角，业务写法不涉及);写进第 9 节风险，以后有探针再对齐。其中第 3 条(字符串 p 在 Spark
LEGACY 下会隐式转 DOUBLE,这里报错)记为已知差异。
6:接受，留作风险;第 14 批不跑 ansi 组。
7:接受,`p1_median_window` 进 allowlist(原有差异，与 P2 同类)。
8:需求负责人已把 16 行 LEGACY 条目原样复制成 CORRECTED(这些探针与日期解析策略无关，两种策略下 Spark 输出相同),
   allowlist 现有 p1_ 条目 32 行;SR 侧为空的条目仍由实施者 harness 后贴原文、需求负责人补。
9、10:接受，不改 BE。
另:基线上 `toggle-fixes-f.py` 的 F2、`toggle-fixes-j.py` 的 J5 锚点已失效，本批不修，记为遗留;实施者只按 M1–M4 逐项撤。

## 8. 编译风险(没编译过,实施者第一次 fe-ut 时重点看)

最可能失败的地方(按把握从低到高):
1. `SparkP1FunctionsTest.collect` 里 `root.collect(e -> kind.isInstance(e), found)`:`TreeNode.collect` 的参数是 Guava `Predicate<? super C>`
   且有 `collect(Class, Collection)` 重载,泛型推断失败时改成与 `SparkFunctionRewriter.hasNondeterministicFunction` 相同的写法。
2. `SparkExprBuilder.visitPercentile` 依赖生成的 `PercentileContext` 字段名 `name`、`percentage`、`where`,方法 `sortItem()`、
   `windowSpec()`,`SortItemContext.ordering`(按 `.g4` 第 514、1000 行推出)。
3. `SparkDateTimeFunctions` 三个 lambda 的条件表达式两支类型是 `FunctionCallExpr` 与 `Expr`(推断为 Expr);`SparkP1Functions.functionForm`
   / `wrongNumArgs` 只抛异常、没有 return(合法)。
4. `SparkFunctionRewriter`:`new SemanticException(format, args...)` 都至少两个变参,不会选到 `(String, NodePosition)`;
   `DecimalLiteral.getValue()` 是 BigDecimal、`LargeIntLiteral.getValue()` 是 BigInteger;新 import 的字典序
   (CastExpr < CollectionElementExpr < CompoundPredicate < DecimalLiteral;IsNullPredicate < LargeIntLiteral < LiteralExpr;
   BigDecimal < BigInteger)。
5. checkstyle:新文件 import 分组与 P0 相同;没有 `{{`;行长都在 130 内。

最可能测不过的地方:
1. test/sql R 文件(第 9 节 R1)。
2. `testWithinGroupRunsTheNativePercentileCont` 里的 typeof:走 `SparkTypeOf.keepAggregation`,输出是 `if(...)` 或字面量,helper 两种都认。
3. `testNowTakesNoArgument` 假定分析后 `now()` 的输出仍是带 IntLiteral 6 的 FunctionCallExpr(分析期不折叠)。
4. `testWithinGroupInAView`:假定视图 SQL 把 `CAST(0.75 AS DOUBLE)` 打出来、原生回读后是 CastExpr 包 DecimalLiteral。

## 9. 风险与遗留

- R1:test/sql R 没跑过。和期望不符时贴出实际结果,由需求负责人对照探针判断,不要直接改 R。重点:`cast(percentile_cont(...) as string)`
  的嵌套(聚合外的 Spark 字符串转换)、`(select ... where 1 = 0)` 的 NULL 打印 `None`、`id % 3` 分组、原生方言一行里聚合与常量混排。
- R2:harness 只允许本报告 5.4 的差异;SR 值为空的条目会报 drift,属预期。另外 `p1_pc_bad_type`(Spark 0.0,全表 s 列)依赖
  spark_string_to_double 对 1028 行的结果,本机没法复算。
- R3:get 的识别靠标志组合(0 基、无种类、非 element_at/elt)。struct['field'] 下标在分析后也是"0 基 + 无种类",但 afterVisit 立刻把它
  换成 SubfieldExpr,不会再进钩子;若将来有路径在替换前重分析同一节点,会被误认作 get 并报 "requires the ARRAY type"。
- R4:全量 revert 链在基线上已坏(F2、J5,见 5.3),与本批无关,需求负责人决定是否修 toggle-fixes-f/j。
- R5:窗口形式没实现(人定 A 方案);`median`/`percentile` 的窗口同样不支持(原有)。
- R6:输出列名:SparkOutputNaming 不认 `#percentile`,无别名时列名退回默认命名,与 Spark 的
  `percentile_cont(0.5) WITHIN GROUP (ORDER BY g)` 不同(harness 不比列名,test/sql 不打印列名)。

## 10. 实施者清单(第 14 批,构建名 m1fix)

所有命令在 dev03 上执行,工作树 `/home/app/workspaces/starrocks/sr-worktrees/port41`,目录是其中的 `$PLAN`
(`PLAN=handbook/plans/active/2026-11-12-spark42-alignment/drafts-p2`)。只用固定入口。任何一步和期望不符,贴出原文并写 STOP。
BE 没改,跳过 be-ut 与 revert-be。

### 10.1 sync

```bash
cd $PLAN
./cycle/cycle.sh sync
./cycle/cycle.sh sync --check
# 期望:SYNC OK。本批在同步前缀内的文件 8 个:fe/fe-core main 6(含新 SparkP1Functions.java)、test 1、toggle-fixes-m.py 1。
#   总数还包含 SYNC_BASE 之后往批的文件,贴出 files 数
# STOP:超过 50MB、sha256 不一致
```

### 10.2 fe-ut(绿)

```bash
./cycle/cycle.sh fe-ut "SparkP1FunctionsTest,SparkFunctionDispositionTest,SparkVersionAlignmentTest,SparkAnsiArrayIndexTest,SparkStoredArrayAccessTest,SparkCurrentLikeTest,SparkDialectHooksGateTest,SparkP0FunctionsTest,SparkFunctionAlignmentTest,SparkFunctionAlignmentGuardTest,SparkFunctionSemanticsTest,SparkFunctionTest,SparkPercentileApproxAlignmentTest,SparkVersion42PlanTest" m1-green
# 期望:0 failures、0 errors;SparkP1FunctionsTest 14 例。
# STOP:编译失败(贴前 30 行,不要自己改代码);某个类 Tests run 0(贴出来,不要换类名);SparkP1FunctionsTest 以外的类出现失败
```

### 10.3 revert(先红,四项各撤一次)

```bash
for m in M1 M2 M3 M4; do ./cycle/cycle.sh revert "SparkP1FunctionsTest" "$m" || break; done
# 期望:每轮 RED SparkP1FunctionsTest 与 REVERT OK;贴出每轮 Tests run 行与失败用例名,与 5.3 的表对照
# STOP:NOT RED;REVERTED 残留;失败用例里出现守卫用例(testPercentileAndMedianKeepTheNativePercentileCont、
#   testGetKeepsTheAlignedAccess、testTheDefaultDialectKeepsItsFunctions)
# 不要跑不给项的全量 revert(基线上 F2、J5 锚点已失效,见 5.3)
```

### 10.4 wide

```bash
./cycle/cycle.sh fe-ut "**/connector/parser/spark/**/*Test,**/sql/analyzer/**/*Test,**/sql/plan/*Test" m1-wide
# 期望:0 failures、0 errors。与上一批 wide 基线(l1-wide)比,新增失败逐条贴出;基线里已有的标"基线已有"
# STOP:新增失败
```

### 10.5 checkstyle

```bash
./cycle/cycle.sh checkstyle
# 期望:rc=0,0 violations
```

### 10.6 构建 m1fix

```bash
./cycle/cycle.sh build m1fix
# 期望:打印三个 sha 前缀;fe-core 变了,starrocks_be 与 l1fix4 相同(本批不改 BE)
# STOP:BE 的 sha 变了(说明同步了非本批的 BE 改动)
```

### 10.7 待部署确认

在 `progress-b14.md` 末尾写"待部署确认 m1fix",贴出 10.6 的 sha。等需求负责人回复"同意部署 m1fix"。

### 10.8 deploy

```bash
./cycle/cycle.sh deploy m1fix
./cycle/cycle.sh status
# 期望:集群上的 sha 与 stage/m1fix 一致;FE 进程启动时间晚于制品。贴出 sha 和进程两行
```

### 10.9 test/sql

```bash
./cycle/cycle.sh sql sql/test_spark_b14_p1_functions
./cycle/cycle.sh sql sql/test_spark_b13_p0_functions
./cycle/cycle.sh sql sql/test_spark_b9_agg_pushdown
./cycle/cycle.sh sql sql/test_spark_b9_rounding
# 期望:都是 Ran 1,OK。test_spark_b14_p1_functions 与期望不符时见第 9 节 R1:贴出实际结果,不要改 R 文件
```

### 10.10 harness

用往批相同的 harness 入口(第 13 批 10.12 的 run.py 参数),对集群跑 `p1_functions` 组 3.5 与 4.2 各一次
(`--only p1_functions --spark-version 3.5`、`--spark-version 4.2`),再跑 `aggregates`、`datetime`、`complex` 回归组。
期望:p1_functions 的差异只有 5.4 的探针;其中 SR 值为空的条目报 drift("no recorded expected values"),逐条贴出 SR 侧原文
(window 与 disc 的报错);CORRECTED 策略下这些探针会作为未登记差异出现,逐条贴出(待确认 7.8)。回归组与上一批基线相比新增差异为 0。
不要用 `--update-allowlist`,不要自己改 allowlist。

### 10.11 停在拆分提交之前

写进度,等需求负责人审查与补 allowlist。拆分提交(需求负责人放行后):
1. `[Feature] Align get, now and percentile_cont WITHIN GROUP with Spark in the Spark dialect (FE)`:fe/fe-core 的 7 个文件、
   `tools/spark-compat/golden/function_status.csv`、`tools/spark-compat/diff/allowlist.csv`、`test/sql/test_spark_b14_p1_functions/{T,R}`。
2. `[Doc] Document percentile_cont WITHIN GROUP and localtimestamp of the Spark dialect`:只含 `docs/en/sql-reference/Spark_sql_dialect.md`。
3. 审计材料(`toggle-fixes-m.py`、`cycle.sh`、本报告)怎么处理由需求负责人决定。工作树里与本批无关的未跟踪文件不要带上。
