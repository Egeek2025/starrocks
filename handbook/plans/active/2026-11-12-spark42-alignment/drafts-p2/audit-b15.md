# 第 15 批审计:第 13、14 批遗留项与 percentile_cont 的 NaN 崩溃(B1)

审计代理 2026-12-14 写。施工说明 `batch15-leftovers.md`(权威),工作树 `port41`,基线 HEAD `e4e712720b1`(施工说明提交,
其前一个是施工说明写的 `6ae0d2fbbe0`)。**没有编译、没有跑任何 FE/BE 单测或 test/sql**(本机无编译环境),也没有提交。下面的
"期望"都是按代码推出来的,第一次 be-ut / fe-ut 时以实测为准。本机只跑过纯 Python:撤改脚本全量链与逐项 off→on 往返
(工作树副本)、function_status.csv 的 CRLF、`bash -n cycle.sh`。

## 1. 结论

- 1.1 列名:`SparkOutputNaming` 认 `#percentile` 语法,`percentile(x, p)` 补 `, 1`。
- 1.2 percentage:新类 `SparkConstantDouble` 在分析期按 Spark 规则求常量值(字面量、CAST、字符串、+ - * /、Spark 的整数/DOUBLE/
  DECIMAL 算术函数、`spark_string_to_double`)。NULL → UNEXPECTED_NULL;越界含 ±Infinity → VALUE_OUT_OF_RANGE(有限值
  `1.1D`,无穷 `Infinity`);NaN → ASC 传 0.0、DESC 传 1.0;字符串常量不再报 UNEXPECTED_INPUT_TYPE。报错里的表达式文本由解析期用
  `SparkOutputNaming` 渲染后作为第 4、5 个 STRING 常量参数带到分析期(`percentile_cont(g, (0.5 + 0.6))`、`percentile_cont(g, 1.5)`)。
- 1.3 map_from_entries:解析期多传一个常量版本模式(与 encode 同法,TINYINT 0/1,写进视图 SQL);新签名 400177
  `(ANY_ARRAY, TINYINT)`,旧单参签名保留给第 13 批的视图(按 3.5 规则)。BE 在 4.2 把 DOUBLE/FLOAT 键的 -0.0 规范成 0.0 后判重并存储,
  报重复时用规范前的原值(`-0.0`)。
- 1.4 R5:根因是视图 SQL 里函数参数位置的字面量不带类型(见第 4 节),只修 Spark 的 `struct`/`named_struct`:字段值字面量包显式
  CAST。数组和 map 本来就打印类型,不受影响。影响面见 7.7。
- 1.5 B1:BE `percentile_cont.h` 的检查改成 `rate >= 0 && rate <= 1`(拦 NaN),merge 也检查(流式预聚合路径原先不查),
  低基数 `lc_percentile_cnt` 的 DCHECK 改成运行期检查,`TDigest::quantileProcessed` 同样写法一并改。FE 不再把 NaN 传给 BE。
- 1.6 撤改脚本:F2 换锚点(代码被 `20ffdcb772c` 改走,修复本身仍在被测试使用,不删),J5 换锚点;另修 L4 锚点(本批改了那一行)。
  全量链 off→on 在本批改动后的副本上往返 sha1 一致。
- 撤改:`toggle-fixes-n.py` N1–N8(N7、N8 是 BE);`cycle.sh` 的 revert / revert-be / 全量链 / 同步前缀接受 N。
- 待确认 12 条(第 7 节)。

## 2. 改动清单

FE main(`fe/fe-core/src/main/java/com/starrocks/connector/parser/spark`,8 个,全部在 Spark 包,原生文件 0 行):

| 文件 | 性质 | 内容 |
|---|---|---|
| `SparkOutputNaming.java` | 改 | `renderExpression`(公开,报错文本用)、`renderPercentile`、`renderPrimary` 加分支、`percentile` 补 `1` |
| `SparkExprBuilder.java` | 改 3 行 | `visitPercentile` 传 x、p 的 Spark 文本 |
| `SparkConstantFolding.java` | 加方法 | `sparkStringToDouble`:Spark string→DOUBLE,含 NaN/±Infinity 与特殊字面量,非法返回 null |
| `function/SparkConstantDouble.java` | 新 | 常量 percentage 的求值器(见 1.2) |
| `function/SparkFunctionRewriter.java` | 改 | `rewritePercentileContWithinGroup` 重写 p 的检查;删 `percentageLiteral`;加 `percentageValue`、`sparkDoubleSql`、`keepStructLiteralTypes`(`case NAMED_STRUCT`);删两个不再用的 import(DecimalLiteral、LargeIntLiteral) |
| `function/SparkP1Functions.java` | 改 | `percentileContWithinGroup` 多两个文本参数(都非 null 时追加两个 StringLiteral) |
| `function/SparkP0Functions.java` | 改 1 行 | `mapFromEntries` 追加 `versionMode` |
| `function/SparkMapFromEntriesDeduce.java` | 改 1 行 | 接受 1 或 2 个参数 |

FE test:`SparkP1FunctionsTest`(+4 例,共 18)、`SparkP0FunctionsTest`(+2 例,改 2 处参数个数断言,共 15)。

BE:`be/src/exprs/agg/percentile_cont.h`、`be/src/exprs/spark_map_functions.{cpp,h}`、`be/src/util/tdigest.cpp`;
`gensrc/script/spark_functions.py`(+400177);gtest `be/test/exprs/agg/aggregate_test.cpp`(+1 例)、
`be/test/exprs/spark_map_functions_test.cpp`(+4 例)。

test/sql:新 `test/sql/test_spark_b15_leftovers/T/test_spark_b15_leftovers`(69 条语句,只写 T)。

工具与文档:`docs/en/sql-reference/Spark_sql_dialect.md`(WITHIN GROUP 一条改写、4.2 差异加一条、to_json 与 map_from_entries
各补一句);`tools/spark-compat/golden/function_status.csv`(percentile_cont、map_from_entries 改 `fe+be,15`,to_json 追加说明;
132 行全 CRLF)。allowlist 未动。

审计材料:`plan-audit/toggle-fixes-n.py`(新)、`toggle-fixes-f.py`(F2)、`toggle-fixes-j.py`(J5)、`toggle-fixes-l.py`(L4)、
`cycle/cycle.sh`(revert / revert-be / 全量链 / 同步前缀接受 N;新增 `sql-record` 入口,按 T 生成 R)、本报告。

## 3. 施工说明逐条对照

### 3.1 列名(1.1)

| 写法 | 产出 |
|---|---|
| ASC / 无序 | `percentile_cont(<p>) WITHIN GROUP (ORDER BY <x>)` |
| DESC | `... (ORDER BY <x> DESC)` |
| NULLS FIRST/LAST | 不显示(visitor 不读 nullOrder) |
| FILTER | 后缀 ` FILTER (WHERE <cond>)`,cond 用现有布尔渲染 `((id % 2) = 0)` |
| p、x 为表达式 | 现有渲染:`(1 / 4)`、`(g + 1)`、`CAST(g AS DOUBLE)`;外层再包 `percentile_cont(...)`,所以是 `percentile_cont((1 / 4))` |
| 字面量 | `0.50`、`1` 原文(`renderNumber` 用 BigDecimal 原文);`'0.25'` 去引号 |
| 嵌套 | `round(...)`、`(... + 1)`、`typeof(...)` 走现有函数/算术渲染 |
| `percentile(g, 0.5)` | `percentile(g, 0.5, 1)`(与 `percentile_approx` 补精度同处) |
| disc、OVER | 返回 null(本来就报错) |

### 3.2 percentage(1.2、1.5 第 2 条)

检查顺序:x 的类型 → p 非常量报 NON_FOLDABLE → p 是 BOOLEAN/DATE 等(非数值非字符串)报 UNEXPECTED_INPUT_TYPE(未实测,沿用
第 14 批)→ 求值 → NULL 报 UNEXPECTED_NULL → 已知值:NaN 取 0/1、越界报错、DESC 用精确值算 `1 - p` → 写成
`CAST(<DOUBLE 字面量> AS DOUBLE)`(`storedTypedCastTo`,视图回读值不变);未知值退回第 14 批的做法(字符串用 Spark 的
string→DOUBLE 转换,其余显式 CAST,DESC 时 `1 - CAST(p AS DOUBLE)`,由 BE 检查范围)。

求值规则(`SparkConstantDouble`):整数与 DECIMAL 保持 BigDecimal 精确值,遇到 DOUBLE/FLOAT 类型的节点才转 double,所以
`0.5 + 0.6` 是 1.1(Spark 是 DECIMAL 加法再转 DOUBLE),`Infinity * 0` 是 NaN;每个节点求完按该节点的类型收口(DECIMAL 按 scale
HALF_UP、溢出→未知;整数非整值或超 BIGINT→未知);LEGACY 下非法字符串与除零得 NULL,ANSI 下得"未知"(由 BE 按 ANSI 报错)。

**退回 BE 检查的形状**(求不出,行为同第 14 批):其他函数(`pi() / 4`、`abs(x)` 未被折叠时、`spark_cast_decimal` 等)、`%`、
`div`、DOUBLE→DECIMAL 的 CAST、string→DECIMAL/整数的 CAST、DECIMAL 溢出、ANSI 下的非法字符串与除零、一元负号若分析后不是
字面量或 `-1 * k`(按现有 Spark 改写,`-0.5` 的形状没核对,见 7.3)。这些形状若在运行期算出 NaN,BE 现在报
`Percentile rate must be between 0 and 1`,不再崩溃(Spark 会取第一个元素)。

报错文本:`current value` 有限值 `Double.toString + "D"`,无穷 `Infinity`/`-Infinity`;`sqlOf` 用解析期渲染的 Spark 文本,
渲染不了时(未覆盖的语法)退回 SR 的 `ExprToSql`。UNEXPECTED_NULL 文案按证据改为 `The percentage must not be null.`(第 14 批写的是
带反引号的 `` The `percentage` ``,与 3.5/4.2 实测都不符)。

### 3.3 map_from_entries(1.3)

- 版本怎么到 BE:同第 13 批 encode,解析期 `versionMode(SparkSemantics.current())` 作为第 2 个常量参数(TINYINT,0=3.5、1=4.2,
  即 DigitMode 码)。视图 SQL 是 `spark_map_from_entries(<arr>, 1)`,SR 解析器把 `1` 读成 TINYINT,签名 `(ANY_ARRAY, TINYINT)` 命中,
  版本不丢(单测 `testMapFromEntriesInAViewKeepsTheVersionMode` 在 3.5/4.2/StarRocks 三种会话回读)。没有用 collect_set 那种
  BOOLEAN 标志:版本模式已是 map 系列(to_json/encode)的约定,`spark_version_mode` 现成。
- BE:`columns.size()==2` 时读版本;4.2 且键类型 DOUBLE/FLOAT 时复制一份键列,把 `== 0` 的值都写成 +0.0,后续 hash、判重、
  拼 map 都用规范后的列;`key_text` 用原始键列和版本的数字模式(-0.0 打印 `-0.0`)。NaN 不动(判重与第 13 批相同)。
- 单参调用(第 13 批的视图)按 3.5。

### 3.4 R5(1.4)

根因见第 4 节。修法在 Spark 的 `named_struct` 分析(`SparkFunctionRewriter.rewriteInPlace` 的 `case NAMED_STRUCT`):奇数位
(字段值)是字面量且不是 STRING/BOOLEAN/NULL 时包 `storedTypedCastTo`(显式 CAST 到自身类型),字段名不动;返回 false,
不触发重分析。覆盖 DOUBLE/FLOAT/INT/BIGINT/SMALLINT/TINYINT/LARGEINT/DECIMAL/DATE/DATETIME/VARBINARY 字面量。Spark 的
`struct(...)`(`visitStruct` 设了 Spark 语义)和用户写的 `named_struct(...)`(函数翻译器标 Spark)都走这里;原生方言不进。

### 3.5 B1(1.5)

见第 4 节。BE 改动:`is_valid_percentile_rate`(`rate >= 0 && rate <= 1`)用于两处 `init_state_if_needed`、两处 `merge`、
`LowCardPercentileCntAggregateFunction::finalize_to_column`(原来只有 DCHECK);`TDigest::quantileProcessed` 改成
`!(q >= 0 && q <= 1)` 返回 NAN(percentile_approx 的内核;原写法 NaN 能进入后续 `lower_bound`,结果未定义但不越界)。
`convert_to_serialize_format` 没加检查:它写出的状态在 merge 时被拦,且在那里提前返回会让输出行数与输入不一致。
`spark_percentile_approx.h` 的百分比由 FE 检查,没有这种写法。

### 3.6 撤改脚本锚点(1.6)

- F2:`20ffdcb772c`(2026-11-30,"Spark dialect and temporary table fixes from the fork review")改为定义语句一律不降级,
  `SparkDialect.parse` 不再调用 `SparkMaterializedViews.adoptSparkQueries`。该方法仍在,被 `SparkMaterializedViewDialectTest`
  (构造旧版本建的物化视图,测其刷新)和 `SparkStoredArrayAccessTest` 使用,所以修复仍有可撤的点:新锚点在方法内,off 时跳过
  `adoptSparkQuery(sql, createMv, ...)`(改成无副作用的 `createMv.getQueryStatement();`),即"原样返回 StarRocks 解析的语句"。
  文档串里的红用例不变(按代码推断,未实测,见 10.4)。
- J5:同一提交把 `QueryAnalyzer` 那一行改成 `table = session.isInSecurityPolicyExpressions() || SparkDialectHooks.skipsTemporaryTableInQuery(...) ? null : ...`
  (安全策略表达式也跳过临时表)。新锚点只换 `|| SparkDialectHooks...` 这一段,off 后保留安全策略部分。`MetaUtils` 那一处没变。
- L4(施工说明没列,本批引起):第 13 批的 L4 锚定 `return fn(FunctionSet.SPARK_MAP_FROM_ENTRIES, c.arg(0));`,本批改了这一行,
  锚点同步更新;N5 的锚点不带行尾,以便与 L4 的行尾注释叠加。
- `toggle-fixes-f.py` 补了与其他脚本相同的 "on 不是 off 的子串" 断言(F1–F7 都满足,全量链验证过)。

## 4. 根因

**B1**:`init_state_if_needed` 用 `rate_value < 0 || rate_value > 1` 判范围,NaN 两个比较都是 false,被存进状态。
`finalize_to_column` 里 `u = (n - 1) * rate` 为 NaN,`(size_t)u` 是未定义行为(x86 上通常是 0x8000000000000000),
`items[index]` / `items[index + 1]` 越界读,SIGSEGV(日志里的栈落在 update 所在的模板实例上)。percentile_disc 的
`ceil((n - 1) * rate)` 转 int 同理。另一个隐患:流式预聚合(`convert_to_serialize_format`)不经过 update,merge 直接采用序列化里的
rate,原来对越界和 NaN 都不检查,同样会在 finalize 越界;本批在 merge 里一并拦住。Spark 方言下 `CAST('NaN' AS DOUBLE)` 是
`spark_string_to_double('NaN')`,会得到真 NaN,所以能触发;原生方言 `cast('nan' as double)` 是 NULL,常规写法构造不出。

**R5**:视图存的是分析后语句经 `AstToSQLBuilder`(`AST2SQLVisitor`)打印的 StarRocks SQL,再由 StarRocks 解析器读回。
字面量打印时不带类型:DOUBLE `1e20D` 打成 `1.0E20`,`AstBuilder.visitDoubleValue` 在非 `MODE_DOUBLE_LITERAL` 下读成
DECIMAL(整数位不超过 38 时);`0.1D` 打成 `0.1` 读成 DECIMAL(1,1);INT `1` 读成 TINYINT;DATE 打成 `'2026-01-02'` 读成 VARCHAR。
数组和 map 不受影响,因为 `AST2SQLVisitor.visitArrayExpr` / `visitMapExpr` 会打印构造器的类型(`ARRAY<DOUBLE>[...]`、
`MAP<VARCHAR,DOUBLE>{...}`),元素读回后被转成该类型;`named_struct` 是普通函数调用,字段类型完全由参数字面量推导,所以 struct 的
字段类型在视图里变了,`to_json` 让它显形(`{"a":100000000000000000000,...}`)。根因不在第 13 批,是通用的视图打印路径
(与第 13 批 N9 的 format_number、第 14 批的 percentile 同源);本批只在 Spark 的 named_struct 上修,影响面见 7.7。

## 5. 测试与撤改

### 5.1 FE

| 用例 | 覆盖 | 版本 |
|---|---|---|
| SparkP1FunctionsTest.testWithinGroupOutputNames | 1.1 每行:基本、DESC、四种 NULLS、FILTER、表达式、字面量原文、字符串去引号、NaN 的 CAST、GROUP BY、嵌套 round/+1/typeof、median 与 percentile 补 1、别名优先 | 两版 |
| .testWithinGroupEvaluatesAConstantPercentage | 字符串、字符串 DESC、常量和、CAST DESC、`1 / 4`、NaN ASC/DESC、`Infinity * 0` 的 rate | 两版 |
| .testWithinGroupRejectsAConstantPercentageOutOfRange | sum/cast/negative/bad_string/inf/-inf 的 VALUE_OUT_OF_RANGE 全文(含 Spark 文本与 current value),null_expr 的 UNEXPECTED_NULL 全文,column 的 NON_FOLDABLE 文本 | 两版 |
| .testEvaluatedPercentageInAView | 视图里 DESC+字符串、DESC+NaN、常量和回读 rate 0.75/1.0/0.5,spark 与 StarRocks 两种方言回读 | 3.5 |
| SparkP0FunctionsTest.testMapFromEntriesDeducesTheMapType(改) | 参数个数 1→2,断言版本模式 | 两版 |
| .testMapFromEntriesInAViewKeepsTheVersionMode | 3.5/4.2 建视图,在 3.5/4.2/StarRocks 会话回读,版本模式不变;第 13 批的单参 SQL 仍能解析 | 两版 |
| .testStructLiteralsKeepTheirTypesInAView | named_struct 的 INT/BIGINT/FLOAT/DOUBLE×2/DATE/STRING 字段与 `struct(0.1D, 3)` 回读后与直接查询类型相同;视图里 to_json 的参数字段是 DOUBLE | 两版 |

第 14 批的 `testWithinGroupChecksThePercentage` 等用例不变,应仍为绿(字面量 p 现在走求值器,结果相同)。

### 5.2 BE gtest

| 用例 | 覆盖 |
|---|---|
| AggregateTest.test_percentile_nan_rate_is_out_of_range | percentile_cont、percentile_disc:NaN rate 的 update 报错且 finalize 不越界;流式序列化后 merge 报错;0/0.5/1 不报错 |
| SparkMapFunctionsTest.negativeZeroDoubleKeysByVersion | 常量 (0.0,1),(-0.0,2):3.5(带模式与不带)两键 +0/-0,4.2 报 `Duplicate map key -0.0`;单个 -0.0 在 3.5 保留、4.2 变 +0;NaN 两版都判重 |
| .negativeZeroFloatKeysByVersion | FLOAT 键同上 |
| .negativeZeroKeysOfAColumn | 多行列(含 NULL 行)两版的键符号;超过 16 项走 hash 路径时 4.2 判重 |
| .versionModeIsChecked | 未知模式报错(守卫) |

### 5.3 test/sql `test_spark_b15_leftovers`

t15 = diff_t 第 1–28 行的 id、d、g(同第 14 批 t14 的值),t15f = 第 1–3 行的 f。3.5 段:1.2 每行(错误 8 条、值 7 条)、B1 原句
与 GROUP BY 版、视图 v15p;1.3 的 zero_size、neg_zero_string、map_keys、neg_zero_lookup、float_neg_zero(size)、column_zero、
nan_dup、视图 v15m35;1.4 的直接查询、视图 v15j、struct 字段类型视图 v15s。4.2 段:column、inf、bad_string 的 4.2 文案,
nan_desc、string_desc,v15p 回读,1.3 各条 4.2 结果、两个视图跨版本回读,v15j/v15s 回读。最后原生方言两条。
map 的形状用 `size` 和 `cast(map_keys(m)[i] as string)`(能看到零的符号),不用 `cast(map as string)`(方言未对齐)。
注释里标"derived"的期望不是探针原值,是我按 Spark 规则推的:B1 原句 `1.0`、GROUP BY 版 `1.0 / 0.0 / 0.0`、3.5 FLOAT 两键的
size 2、struct 的 typeof/to_json。

### 5.4 撤改(toggle-fixes-n.py)

| 项 | 撤掉什么 | 应变红 | 入口 |
|---|---|---|---|
| N1 | 列名:`renderPrimary` 的 percentile 分支与 `percentile` 补 1 前加 `false &&` | SparkP1FunctionsTest.testWithinGroupOutputNames | revert |
| N2 | 常量求值:`percentageValue(...)` 换成 `SparkConstantDouble.UNKNOWN`,所有常量 p(含字面量)退回 BE | .testWithinGroupEvaluatesAConstantPercentage、.testWithinGroupRejectsAConstantPercentageOutOfRange、.testEvaluatedPercentageInAView、第 14 批 .testWithinGroupChecksThePercentage | revert |
| N3 | Spark 文本:解析期传 `null, null` | .testWithinGroupRejectsAConstantPercentageOutOfRange | revert |
| N4 | NaN 取第一个元素:`if (false && Double.isNaN(p))` | .testWithinGroupEvaluatesAConstantPercentage、.testEvaluatedPercentageInAView(DESC 时 `new BigDecimal("NaN")` 抛 NumberFormatException,ASC 时 rate 为 NaN;两种都红) | revert |
| N5 | map_from_entries 版本模式(FE):回到单参 | SparkP0FunctionsTest.testMapFromEntriesDeducesTheMapType、.testMapFromEntriesInAViewKeepsTheVersionMode | revert |
| N6 | struct 字面量:`return false && keepStructLiteralTypes(...)` | SparkP0FunctionsTest.testStructLiteralsKeepTheirTypesInAView | revert |
| N7 | BE NaN 检查:`return !(rate < 0 \|\| rate > 1);` | AggregateTest.test_percentile_nan_rate_is_out_of_range(用例在缺报错处 ASSERT 退出,不会走到会崩的 finalize) | revert-be |
| N8 | BE -0.0 规范:条件前加 `false &&` | SparkMapFunctionsTest.negativeZeroDoubleKeysByVersion、.negativeZeroFloatKeysByVersion、.negativeZeroKeysOfAColumn | revert-be |
| N9 | (需求负责人加,notes-b15 N2)原生 `CastExpr.equalsWithoutChild` 回到原代码,对方无 TypeDef 时 NPE | SparkP1FunctionsTest.testWithinGroupOutputNames、.testCastsWithAndWithoutATypeDefAreComparable | revert |
| N10 | (第二轮,第 11 节)`ConstantOperator.castTo` 的浮点负零分支前加 `false &&`,`CAST(-0.0 AS FLOAT)` 又折叠成 +0.0 | SparkP0FunctionsTest.testFoldedFloatingCastKeepsTheNegativeZero | revert |

守卫(任何撤改下应为绿):SparkP1FunctionsTest 的第 14 批用例(N2 下的 testWithinGroupChecksThePercentage 除外)、
testPercentileAndMedianKeepTheNativePercentileCont、testTheDefaultDialectKeepsItsFunctions;SparkMapFunctionsTest 的第 13 批用例与
versionModeIsChecked。撤改态能编译:N1/N4/N6/N8 是 `false &&` 条件,N2/N3 换同类型表达式(留下未用的私有方法,checkstyle
在撤改红跑时跳过),N5 少一个参数,N7 换回原表达式。每项 on 都不是 off 的子串。

## 6. 本机核对

- 全量撤改链(`toggle-fixes.py`、-c、-e、-f、-g、-h、-j、-l、-m、-n 依次 off,再反序 on,即 cycle.sh 的全量 revert 顺序)在工作树
  副本上:基线(本批改动前)修好 F2/J5 后往返一致;本批改动后再跑一次,fe/be 全部文件 sha1 与改动后一致,REVERTED 残留 0。
- N1–N8 逐项 off→off→on→on 往返一致;L4、M1、M2 各自 off 时叠加 N 全量 off→on 往返一致。
- `bash -n cycle.sh` 通过。function_status.csv 132 行 132 个 `\r\n`。
- 改动的 Java 文件无超过 130 列的行;BE 改动无超过 120 列的行(`aggregate_test.cpp` 第 2264 行、`spark_map_functions_test.cpp`
  第 262 行是原有的)。

## 7. 待需求负责人确认

1. **报错文本的传法**:Spark 文本作为 WITHIN GROUP 解析期调用的第 4、5 个 STRING 常量参数传给分析期(改写后的原生调用没有它们)。
   替代办法是只比错误类、继续用 SR 的 `ExprToSql`(harness 只比错误类)。推荐现做法,单测能锁住文案。
2. **退回 BE 的形状**(3.2 列的那些):Spark 报 VALUE_OUT_OF_RANGE / UNEXPECTED_NULL 的地方,这些形状仍是 SR 文案的运行期错误;
   运行期算出 NaN 时报错而 Spark 取第一个元素。推荐接受,业务写法基本是字面量或字符串。
3. **一元负号**:`percentile_cont(-0.5)` 这类写法分析后的形状没核对(第 14 批说是 `-1 * k`,本批的求值器能算;若是别的函数则
   退回 BE)。实施者跑 fe-ut 时若想确认,可在临时用例里看 rate;不影响本批测试。
4. **UNEXPECTED_NULL 文案**改成实测的 `The percentage must not be null.`(第 14 批是带反引号的未实测文案)。
5. **非数值非字符串的 p**(BOOLEAN、DATE):仍按第 14 批报 UNEXPECTED_INPUT_TYPE(未实测)。Spark LEGACY 对 BOOLEAN 不做隐式
   转换,应一致。
6. **4.2 的重复键文本用 4.2 的数字模式**(`key_text` 传版本):-0.0、NaN、整数值不受影响;只有 Java 17 与 21 打印不同的 DOUBLE
   (少数长小数)在 4.2 下改用最短表示。推荐接受(与 to_json 一致)。
7. **R5 的影响面**:同一根因还影响视图/物化视图里其他"参数类型决定结果类型"的字面量,本批未修:顶层 `select 1e20D x`、
   `coalesce(1e20D, ...)`、`if(c, 1, 2)`(INT 变 TINYINT)、`case when ... then 0.1D`、函数参数里的 DATE 字面量等。视图列有存储的
   schema,读回时是否按 schema 转换我没核对。推荐另开一批:做探针(视图回读 vs 直接查询),修法可以是在 Spark 分析结束时给
   "类型与 SR 重新解析不一致"的字面量统一包显式 CAST(范围是 Spark 方言的整条语句,会改变大量计划文本与视图 SQL,需评估)。
8. **NaN 的不同位模式**:map_from_entries 判重靠 fnv_hash,符号位不同的 NaN(如运行期 `0.0/0.0` 在 x86 上是负 NaN)hash 不同,
   两版都不会判重;Spark 两版都规范 NaN。未实测,本批不改(施工说明只要求 -0.0)。
9. **`map(...)`、`map_from_arrays` 的 -0.0**:不在本批(`b15_map_*` 由需求负责人登记 allowlist)。
10. **`TDigest::quantileProcessed`、`lc_percentile_cnt`** 的改动是"同类写法一起修",没有单独的 gtest 与 toggle(前者原来不越界,
    后者原来只在 debug 下拦)。若要撤改证明,可再加一项(N9、N10 已被占用,用 N11);推荐不加。
11. **视图版本模式与 `spark_version` 无关的会话**:StarRocks 方言读 4.2 建的视图仍按 4.2 规范 -0.0(模式写在 SQL 里),这是与
    to_json/encode 相同的约定。
12. **test/sql 的推导期望**:见 5.3 列的几处 derived;R 文件由实施者跑出,需求负责人对照。
13. **新遗留 B:算术得到的 -0.0**(需求负责人在 n1fix 上实测定性,notes-b15 N3):SR 里 `f * 0.0D * -1`(f 是 0.1 的 DOUBLE 列)
    得 +0.0,Spark 得 -0.0。是算术层面的负零差异,与 map_from_entries 无关,本批不修。test/sql 的 `b15_mfe_column_zero` 改用不经算术的
    列负零(STRING 列 `'-0.0'` 经 `cast(s as double)` / `cast(s as float)`)。建议以后单列探针(乘除法、`-x`、`round` 等的负零)。
14. **新遗留 C:视图里顶层的 `-0.0D` 字面量**:3.5 会话建的视图 `select map_from_entries(array(struct(-0.0D, 1)))`,回读时 `-0.0D`
    (分析后是 `-1 * 0.0` 之类的常量表达式)按 StarRocks 解析成 DECIMAL,符号丢失。与第 7 条是同一根因(R5 的通用问题),本批不修;
    test/sql 测"视图里版本模式不丢"改用列来源的负零。

## 8. 编译风险(没编译过,实施者第一次 be-ut / fe-ut 时重点看)

FE:
1. `SparkConstantDouble` 的 `switch (name)` 用 `FunctionSet.SPARK_*` 常量作 case:要求它们是编译期常量(都是
   `public static final String = "..."`,已核对 SPARK_STRING_TO_DOUBLE、SPARK_DECIMAL_*、SPARK_ADD/SUBTRACT/MULTIPLY/DIVIDE)。
2. `SparkP1Functions.percentileContWithinGroup`:`List<Expr> args = Lists.newArrayList(value, percentage, new BoolLiteral(...))`
   靠目标类型推断 `E = Expr`。
3. `SparkFunctionRewriter`:删掉 `DecimalLiteral`、`LargeIntLiteral` 两个 import 后若别处还用到会编译失败(已 grep,只剩 import)。
4. 测试里 `outputs.get(2).collect((Expr e) -> ..., structs)` 与 `SparkMaterializedViewDialectTest` 同写法。
5. checkstyle:新文件 import 分组同 P0;新增行都在 130 列内。

BE:
1. `positive_zero_keys`:`keys->clone()` 返回 `MutableColumnPtr`,`return copy;` 隐式转 `ColumnPtr`(同 `array_functions.cpp`
   的 `return res;`);`get_data()` 在 `FixedLengthColumn` 上是非 const 重载。
2. `ASSIGN_OR_RETURN(mode, ...)` 赋给已声明变量,在 if 的大括号内。
3. `percentile_cont.h` 新增的 `inline bool` 与 `inline constexpr const char*` 在命名空间作用域,多 TU 包含没有 ODR 问题。
4. gtest:`Datum(0.0F)`、`Datum(-0.0)`、`keys->get(i).get<double>()`;`Columns src; src.emplace_back(values())`(MutablePtr → ColumnPtr)。

最可能测不过的地方:
1. `testWithinGroupOutputNames`:假定 Spark 方言对聚合选择项也用 `SparkOutputNaming`(第 14 批 R6 的说法),且 `(tb % 3)` 的
   GROUP BY 列名是现有规则的结果。
2. `testWithinGroupEvaluatesAConstantPercentage` 的 `1 / 4`:假定分析后是 `spark_divide(CAST(1 AS DOUBLE), CAST(4 AS DOUBLE), mode)`
   或原生除法;若是别的形状会退回 BE,rate 不是字面量,这一句红(属"求值器没覆盖",不是错)。
3. `testStructLiteralsKeepTheirTypesInAView`:假定 Spark 的 `date'...'` 是 DateLiteral、`cast(1.5 as float)` 已是显式 CAST。
4. test/sql R(第 9 节)。

## 9. 风险

- R1:test/sql R 没跑过。与期望不符时贴出实际结果,不要改 R。重点:B1 原句(m1fix 上会让 BE 退出,本批之后应是 `1.0`)、
  `map_from_entries(...)[0.0D]` 的查找(SR 的 map 下标对 ±0.0 是否相等没核对)、视图跨版本回读。
- R2:harness `b15_leftovers`:`b15_pc_name_*` 只比值(harness 不比列名);`b15_map_*` 两条与 harness 合并 map 键的显示差异由需求负责人
  登记;`b15_mfe_zero_dup`/`b15_mfe_float_neg_zero` 在 3.5 下 Spark 侧被合并成一个键,SR 侧两个键,可能显示为差异。
- R3:named_struct 的字段值多了一层 CAST,EXPLAIN 文本会变(常量折叠后应消失);回归组 `complex`、`json` 重点看。
- R4:新 BE 签名 400177 依赖 FE/BE 同时部署(`build` 一次出两者,正常)。

## 10. 实施者清单(第 15 批,构建名 n1fix)

所有命令在 dev03 上执行,工作树 `/home/app/workspaces/starrocks/sr-worktrees/port41`,目录是其中的 `$PLAN`
(`PLAN=handbook/plans/active/2026-11-12-spark42-alignment/drafts-p2`)。只用固定入口。任何一步和期望不符,贴出原文并写 STOP。

### 10.1 sync

```bash
cd $PLAN
./cycle/cycle.sh sync
./cycle/cycle.sh sync --check
# 期望:SYNC OK。本批在同步前缀内的文件 21 个:fe/fe-core main 8(含新 SparkConstantDouble.java)、test 2、be/src 4、be/test 2、
#   gensrc/script 1、plan-audit 的 toggle-fixes-f/-j/-l/-n 4。总数还包含 SYNC_BASE 之后往批的文件,贴出 files 数
# STOP:超过 50MB、sha256 不一致
```

### 10.2 be-ut(绿)

```bash
./cycle/cycle.sh be-ut "SparkMapFunctionsTest.*:AggregateTest.*percentile*:TDigestTest.*" n1-be-green
# 期望:0 FAILED;SparkMapFunctionsTest 11 例,AggregateTest 的 percentile 用例含新 test_percentile_nan_rate_is_out_of_range
# STOP:编译失败(贴前 30 行,不要自己改代码);任何 FAILED
```

### 10.3 fe-ut(绿)

```bash
./cycle/cycle.sh fe-ut "SparkP1FunctionsTest,SparkP0FunctionsTest,SparkMaterializedViewDialectTest,SparkTemporaryTableTest,SparkStoredArrayAccessTest,SparkFunctionDispositionTest,SparkVersionAlignmentTest,SparkOutputColumnNameTest,SparkQueryExtTest,SparkTypeCoercionLiteralTest,SparkFunctionAlignmentTest,SparkFunctionAlignmentGuardTest,SparkFunctionSemanticsTest,SparkFunctionTest,SparkVersion42PlanTest,SparkDialectHooksGateTest" n1-green
# 期望:0 failures、0 errors;SparkP1FunctionsTest 18 例,SparkP0FunctionsTest 15 例
# STOP:编译失败(贴前 30 行);某个类 Tests run 0;新用例以外的类出现失败(贴出,不要改)
```

### 10.4 revert(先红,逐项)

```bash
for n in N1 N2 N3 N4; do ./cycle/cycle.sh revert "SparkP1FunctionsTest" "$n" || break; done
for n in N5 N6; do ./cycle/cycle.sh revert "SparkP0FunctionsTest" "$n" || break; done
./cycle/cycle.sh revert-be "AggregateTest.test_percentile_nan_rate_is_out_of_range" N7
./cycle/cycle.sh revert-be "SparkMapFunctionsTest.negativeZero*" N8
# 1.6 的两个新锚点,各撤一次确认仍能变红(按代码推断的红用例见 toggle-fixes-f.py / -j.py 的文档串)
./cycle/cycle.sh revert "SparkMaterializedViewDialectTest" F2
./cycle/cycle.sh revert "SparkTemporaryTableTest" J5
# 期望:每轮 RED <类> / REVERT OK 或 REVERT-BE OK;贴出每轮 Tests run 行与失败用例名,与 5.4 的表对照
# STOP:NOT RED;REVERTED 残留;失败用例里出现 5.4 列的守卫用例
```

全量链(不给项)本机已在副本上往返验证,这里跑一次确认 hpdev 树上也能整体 off/on(会撤掉 A–N 全部 FE 修复,两个类必然红):

```bash
./cycle/cycle.sh revert "SparkP1FunctionsTest,SparkP0FunctionsTest"
# 期望:两个 RED、REVERT OK(恢复后 sync --check 一致)
# STOP:toggle off/on 失败(说明锚点在 hpdev 树上与本机不同,立刻报告)
```

### 10.5 wide

```bash
./cycle/cycle.sh fe-ut "**/connector/parser/spark/**/*Test,**/sql/analyzer/**/*Test,**/sql/plan/*Test" n1-wide
# 期望:0 failures、0 errors。与上一批 wide(m1-wide)比,新增失败逐条贴出
# STOP:新增失败
```

### 10.6 checkstyle

```bash
./cycle/cycle.sh checkstyle
# 期望:rc=0,0 violations
```

### 10.7 构建 n1fix

```bash
./cycle/cycle.sh build n1fix
# 期望:打印三个 sha 前缀;fe-core 与 starrocks_be 都变了(本批改 BE)
```

### 10.8 deploy

按 notes 里人的默认放行直接部署(施工说明第 3 节):

```bash
./cycle/cycle.sh deploy n1fix
./cycle/cycle.sh status
# 期望:集群上的 sha 与 stage/n1fix 一致;FE、BE 进程启动时间晚于制品。贴出 sha 和进程行
```

### 10.9 test/sql

```bash
./cycle/cycle.sh sql-record sql/test_spark_b15_leftovers
./cycle/cycle.sh sql sql/test_spark_b15_leftovers
./cycle/cycle.sh sql sql/test_spark_b14_p1_functions
./cycle/cycle.sh sql sql/test_spark_b13_p0_functions
./cycle/cycle.sh sql sql/test_spark_b9_agg_pushdown
./cycle/cycle.sh sql sql/test_spark_b9_rounding
# test_spark_b15_leftovers 没有 R:先用 sql-record(本批新加的固定入口,run.py -r,并发 1,R 已存在时拒绝)生成 R,
#   再用 sql 跑一遍确认 Ran 1,OK。贴出 R 的内容,对照 T 文件注释里的 Spark 值逐条标出不一致的语句;不要改 T、不要手改 R。
#   其余四个期望 Ran 1,OK
# STOP:BE 进程退出(B1 原句);其余四个有失败
```

### 10.10 harness

用往批相同的 harness 入口(第 13 批 10.12 的 run.py 参数),对集群跑 `b15_leftovers` 组 3.5 与 4.2 各一次
(`--only b15_leftovers --spark-version 3.5`、`--spark-version 4.2`),再跑 `p1_functions`、`p0_functions`、`complex`、`json`
回归组。期望:b15_leftovers 的差异只有 `b15_map_*` 与第 9 节 R2 说的 map 键合并显示,逐条贴出;回归组与上一批基线相比新增差异为 0
(p0_functions 里 map_from_entries 的 4.2 探针若因 -0.0 规范变化而变,贴出)。不要用 `--update-allowlist`,不要改 allowlist。

### 10.11 停在拆分提交之前

写 `progress-b15.md`,等需求负责人审查、补 allowlist、放行。拆分提交建议:
1. `[BugFix] Reject a NaN percentile rate and normalize -0.0 map keys of Spark 4.2 in the backend (BE)`:
   `be/src/exprs/agg/percentile_cont.h`、`be/src/exprs/spark_map_functions.{cpp,h}`、`be/src/util/tdigest.cpp`、
   `be/test/exprs/agg/aggregate_test.cpp`、`be/test/exprs/spark_map_functions_test.cpp`、`gensrc/script/spark_functions.py`。
2. `[BugFix] Align the percentage, the output name of percentile_cont WITHIN GROUP, map_from_entries and struct literals in views with Spark (FE)`:
   fe/fe-core 的 10 个文件、`test/sql/test_spark_b15_leftovers/{T,R}`、`tools/spark-compat/golden/function_status.csv`
   (allowlist 若由需求负责人改,也放这里)。
3. `[Doc] Document the batch 15 alignment of percentile_cont and map_from_entries in the Spark dialect`:只含
   `docs/en/sql-reference/Spark_sql_dialect.md`。
4. 审计材料:`toggle-fixes-n.py`、`toggle-fixes-f.py`、`toggle-fixes-j.py`、`toggle-fixes-l.py`、`cycle.sh`、本报告。
工作树里与本批无关的未跟踪或已修改文件(`BE`、`partitioned_db/`、`progress-b14.md`、`drafts-p2/b12/...` 等)不要带上。

## 11. 第二轮(n1fix 的 test/sql 之后,构建名 n1fix2)

需求负责人在 notes-b15 N3 定性了 R 与 T 的四处不一致:A(FLOAT 负零)要修;B、C 改 T,记为新遗留(7.13、7.14)。另有需求负责人
自己修的原生 `CastExpr.equalsWithoutChild` NPE 与 N9(notes-b15 N2),本轮不动。

### 11.1 A 的根因

FE 常量折叠丢了 FLOAT 负零,BE 没有问题。`cast(-0.0D as float)` 分析后是 `CAST((-1 * 0.0) AS FLOAT)`(显式 CastExpr)。优化器的
`FoldConstantsRule.visitCastOperator` 先把 `-1 * 0.0` 折成 DOUBLE 常量 -0.0(浮点乘法,符号保留,所以 DOUBLE 的各条结果都对),再对
CAST 调 `ConstantOperator.castToExplicitly` → `castTo`。`castTo` 走文本路径:`toString()` 对浮点是
`BigDecimal.valueOf(v).stripTrailingZeros().toPlainString()`,BigDecimal 没有 -0.0,得到 `"0"`,再 `createFloat(Double.parseDouble("0"))`,
就成了 +0.0。于是:
- 3.5:两个键在 FE 就都成了 +0.0f,BE 判重,报 `Duplicate map key 0.0`;
- 4.2:BE 的原值已经是 +0.0f,报错文本只能是 `0.0`;
- `cast(cast(-0.0D as float) as string)`:`spark_float_to_string` 不在 FE 折叠,但它的参数 CAST 被折成 +0.0,所以两版都是 `0.0`。

BE 的 FLOAT 路径本身保留符号:`fnv_hash` 按字节算,`java_float_to_chars` 按符号位打印,gtest
`negativeZeroFloatKeysByVersion` 直接构造 -0.0f 列,覆盖到了。需求负责人看到的 `cast(cast(-0.0D as float) as double) * 1` 得 -0,
我没在本机复现(没有环境)。按代码推,这个表达式的 FLOAT CAST 应该同样被折成 +0.0;我猜优化器有化简规则把 DOUBLE→FLOAT→DOUBLE
这条 CAST 链去掉了,FLOAT 那一步根本没被折叠。这只是推断,不影响本修复(见 11.4 第 2 条)。

### 11.2 修法

`fe/fe-core/src/main/java/com/starrocks/sql/optimizer/operator/scalar/ConstantOperator.java`(原生文件):`castTo` 在文本路径之前加一个
分支,源和目标都是 FLOAT/DOUBLE 且值是负零时,直接返回 `createFloat(-0.0)` / `createDouble(-0.0)`;新增私有
`isNegativeZero`。其他值仍走原来的文本路径(包括 +0.0、NaN/Inf 在 `createFloat` 里照旧拒绝),原生方言下只有"浮点负零做浮点 CAST"
这一种折叠结果会变,变得与 BE 一致(BE 的 CAST 本来就保留符号)。没有改 Spark 包,因为丢符号发生在优化器,对所有方言都一样。

没改的同类问题(写进风险):`toString()` 对 -0.0 输出 `0`,所以原生方言 `cast(-0.0 as string)` 的 FE 折叠仍是 `0`(BE 计算时是 `-0`)。
Spark 方言的字符串转换走 `spark_*_to_string`,不在 FE 折叠,不受影响。

### 11.3 测试、撤改与 T

- FE:`SparkP0FunctionsTest.testFoldedFloatingCastKeepsTheNegativeZero`(SparkP0FunctionsTest 现在 16 例)。用例覆盖:
  `ConstantOperator` 的 DOUBLE/FLOAT -0.0 向 FLOAT/DOUBLE 做隐式和显式 CAST,符号位都保留;+0.0、1.5、-2.0 结果与原来相同;
  两个版本下 `select cast(cast(-0.0D as float) as string)` 的计划里都有 `spark_float_to_string(-0.0`。
- BE:不用改,现有 `negativeZeroFloatKeysByVersion` 已覆盖(3.5 两键,4.2 报 `-0.0`)。
- 撤改:N10(见 5.4)。本机在工作树副本上重跑了全量链(含 fe/fe-parser,含 N9、N10),往返 sha1 一致;N9、N10 逐项往返也一致。
- T(`test/sql/test_spark_b15_leftovers/T/...`):
  - `t15f` 改成 `(id, s VARCHAR)`,值是 `'0.0'`、`'-0.0'`、`'0.1'`;
  - 3.5 段:`b15_mfe_float_neg_zero` 改成探针 `b15_mfe_float_neg_zero_size`(2);加 `b15_float_neg_zero_string`(`-0.0 -0.0`);
    `b15_mfe_column_zero` 改用 `cast(s as double)`、`cast(s as float)`(`-0.0 -0.0`,derived);再加一条"列 -0.0 与 0.0D 同在"的 size(2,derived);
  - 4.2 段:报错 + size 两条(`Duplicate map key -0.0`);`b15_float_neg_zero_string`(`-0.0 0.0`);列负零(`0.0 0.0`);
    与 0.0D 同在时报错(derived);
  - 视图 `v15m35`、`v15m42`:键改为来自 `t15f` 的列负零,不再用 `-0.0D` 字面量。

### 11.4 待确认(第二轮)

1. 改的是原生优化器文件 `ConstantOperator.java`,原生方言的折叠结果也随之变化(只限浮点负零的浮点 CAST)。推荐接受:变化是向 BE
   语义靠拢。wide(`**/sql/plan/*Test` 等)如有计划文本断言因 `-0.0` 变化而失败,贴出来。
2. `cast(cast(-0.0D as float) as double) * 1` 在 n1fix 上得 -0 的原因只是推断(11.1)。若需要定论,在 n1fix2 上 EXPLAIN 这一句看
   是否还有 FLOAT CAST。
3. `cast(s as float)` 列负零的期望(3.5 `-0.0`、4.2 `0.0`)是推的,Spark 探针里没有,需求负责人对照 R 时留意。

### 11.5 实施者清单(第二轮,构建名 n1fix2)

在第 10 节的基础上重跑下面几步(命令同第 10 节,只是 tag、构建名换掉);任何一步不符,贴原文写 STOP。

```bash
cd $PLAN
./cycle/cycle.sh sync && ./cycle/cycle.sh sync --check
# 期望:SYNC OK;相对上一次 sync 新增或变化的文件:ConstantOperator.java、SparkP0FunctionsTest.java、toggle-fixes-n.py
#   (CastExpr.java 已在上一轮同步);贴出 files 数

./cycle/cycle.sh be-ut "SparkMapFunctionsTest.*:AggregateTest.*percentile*:TDigestTest.*" n2-be-green
# 期望:0 FAILED(本轮没改 BE,为 n1fix2 的构建确认一次)

./cycle/cycle.sh fe-ut "<10.3 的 16 个类>,ConstantOperatorTest,ConstantExpressionTest" n2-green
# 期望:0 failures、0 errors;SparkP0FunctionsTest 16 例,SparkP1FunctionsTest 19 例

./cycle/cycle.sh revert "SparkP0FunctionsTest" N10
./cycle/cycle.sh revert "SparkP1FunctionsTest,SparkP0FunctionsTest"     # 全量链,含 N9、N10
# 期望:RED / REVERT OK;N10 只有 testFoldedFloatingCastKeepsTheNegativeZero 失败
#   (N1–N9、F2、J5、N7、N8 上一轮已逐项证明,代码没变,不必重跑)

./cycle/cycle.sh fe-ut "**/connector/parser/spark/**/*Test,**/sql/analyzer/**/*Test,**/sql/plan/*Test,**/sql/optimizer/**/*Test" n2-wide
# 期望:与 n1-wide 相比新增失败为 0;sql/optimizer 是本轮新加的范围(ConstantOperator 在那里),基线没有,失败逐条贴出,
#   与 -0.0 / 浮点 CAST 折叠有关的标出来
./cycle/cycle.sh checkstyle
./cycle/cycle.sh build n1fix2
# 期望:fe-core 变,starrocks_be 与 n1fix 相同(本轮没改 BE)
./cycle/cycle.sh deploy n1fix2 && ./cycle/cycle.sh status

# test/sql:先删掉上一轮生成的 R(sql-record 不覆盖已有的 R),再录、再跑
rm test/sql/test_spark_b15_leftovers/R/test_spark_b15_leftovers      # 在工作树根目录执行
./cycle/cycle.sh sql-record sql/test_spark_b15_leftovers
./cycle/cycle.sh sql sql/test_spark_b15_leftovers
./cycle/cycle.sh sql sql/test_spark_b14_p1_functions
./cycle/cycle.sh sql sql/test_spark_b13_p0_functions
./cycle/cycle.sh sql sql/test_spark_b9_agg_pushdown
./cycle/cycle.sh sql sql/test_spark_b9_rounding
# 期望:都 Ran 1,OK;贴出新 R 里 11.3 列出的那几条,与 T 注释对照
```

harness:按 10.10 跑 `b15_leftovers` 3.5 和 4.2(探针现在 44 条,含 `b15_mfe_float_neg_zero_size`、`b15_float_neg_zero_string`),再跑
`p1_functions`、`p0_functions`、`complex`、`json`。期望 FLOAT 负零的探针在两版都没有差异(harness 把 3.5 的 map 键合并显示的
那一类除外),其余同 10.10。之后停在 10.11 拆分提交前。拆分时 `ConstantOperator.java` 和 `CastExpr.java` 放进第 2 个(FE)提交。

