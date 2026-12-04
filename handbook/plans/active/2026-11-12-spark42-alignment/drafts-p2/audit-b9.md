# 第 9 批审计：L5 下推守卫(9a)与 L2 舍入函数(9b)

审计代理，2026-11-20。基线 HEAD `816c3ff363c`(hpdev 上是 g1fix)。施工说明 `batch9-l2-l5.md`,期望值 `b9/spark-expected.md` 与 `b9/raw/x-*.txt`,补充的 Spark 实测取自 `research-l2-l5/res-*.txt`。没有编译、没有跑测试、没有提交，没有登录 hpdev。改动都在工作树里。

**补改(同日)**:需求负责人答复了 Q1–Q4,并补测了 T1–T7(`b9/spark-expected.md` 第 4 节，原始输出 `b9/raw-t/`)。本报告按答复改过：结论见第 1 节最后两行，改动见第 2 节，补改的设计见 3.6,断言见 4.3,新增撤改项 H11–H17 见 5.1,第 7 节记录答复，第 9 节是新的实施者清单。第 2 节和第 5.3 节的 sha1、文件数都是补改后的。

## 1. 结论先行

| 项 | 结论 |
|---|---|
| 9a 内联确认 | `canPushDown` 拿到的 `context.aggregations` **已经内联了**投影(代码证据见 3.1)。CASE/IF 的分支保留在聚合里，条件被换成 `false`;条件本身不会移到 join 之下，只会把用到的列加进分组键。分组键在收集器里是内联后的表达式，但改写器最终只按列分组(`PushDownAggregateRewriter` 第 58、173、394 行)。所以钩子放在 `canPushDown`,一次就能看到所有会被移下去的东西 |
| 9a 修法 | 原生 `PushDownAggregateCollector.canPushDown` 改动：在已有的白名单判定后面加一行 `\|\| SparkDialectHooks.blocksAggregatePushDown(context)`,行尾带理由注释，另加一行 import。判定逻辑在 Spark 包的新类 `function/SparkAggregatePushDownGuard`:聚合参数和分组键里只要有节点可能报错，就不下推 |
| 9a 偏离施工说明 | ① 第 6 批 P7 已证明不会报错的两种 DECIMAL 形状(精确类型的 `spark_decimal_check(+ - *)`,以及除以非零常量的 `spark_decimal_divide`)在算子层面同样豁免。不豁免的话,q4、q11 的原生 sum 在 ANSI 下会失去下推，与第 6 批的设计和 TPC-DS 不退化的验收相矛盾。② 没有检查 CASE/IF 的条件，因为条件不会被移下去(证据见 3.1)。③ 分组键按施工说明检查了，但它其实不会在 join 之下求值，这一项只是保守措施，见待决定 Q1 |
| 9a 覆盖面 | 覆盖白名单内全部聚合，也覆盖 UNION 子收集器(同一个 `canPushDown`)。`SemiJoinDeduplicateRule` 只调用了静态的 `groupByCardinality`,加的是扫描输出列上的 DISTINCT,没有聚合调用也没有表达式，所以不需要钩子(第 162、245、265 行) |
| 9b 内核 | 新文件 `be/src/exprs/spark_rounding.h`:四种舍入方式(HALF_UP、HALF_EVEN、CEILING、FLOOR)共用一个舍入步进函数。`spark_decimal_round_one<ceiling>` 改为调用它，`spark_ceil`/`spark_floor` 的行为不变。新增函数:`spark_decimal_round`(DECIMAL128)、`spark_double_round<DOUBLE/FLOAT>`(先取十进制表示)。整数走 `spark_round<T>` 新增的四参数重载，带 mode,eval_mode 仍是最后一个参数。函数 ID 是 400157–400163 |
| 9b 映射(初版) | `bround`:DECIMAL 走 `spark_decimal_round`(HALF_EVEN)并钉住 RoundBase 类型;整数走 4 参数 `spark_round`;DOUBLE/FLOAT 走 `spark_double_round`。`ceil/floor/ceiling(x, s)`:先按 Spark 隐式规则转成 DECIMAL(FLOAT 按实测转 (14,7)),再调 `spark_decimal_round`(CEILING/FLOOR)。`round(DOUBLE/FLOAT[, 常量 d])` 改走 `spark_double_round`(HALF_UP)。scale 不是 INT 常量时报 `[NON_FOLDABLE_ARGUMENT]`。从不支持名单里去掉了 bround,也去掉了解析期对 ceil/floor 两参数形式的拒绝 |
| 9b 视图固化 | 用第 7 批的钉类型机制：把 `spark_decimal_round` 加进 `PINNING_FUNCTIONS`,没有再套一层显式 CAST(理由见 3.4)。DOUBLE 和整数的重载靠参数类型唯一确定返回类型，不需要钉 |
| 测试 | FE:新增 `SparkAggregatePushDownGuardTest`(6 例)和 `SparkRoundingFunctionTest`(二次补改后 14 例);`SparkPinnedReturnTypeViewTest` 加 3 列;`SparkDecimalFunctionAlignmentTest`、`SparkFunctionTest` 各改 1 例。BE:`SparkRoundingTest` 补改后 13 例，`SparkSelectiveEvalTest` 加 1 例。test/sql:`test_spark_b9_agg_pushdown`、`test_spark_b9_rounding`(补改后都加了 raw-t 的用例) |
| 撤改 | `plan-audit/toggle-fixes-h.py` H1–H17(FE 12 项,BE 5 项)。`cycle.sh`:PREFIXES 加 `-h`;`revert` 接受 H 项;`revert-be` 接受 F/H 项(补改没有再改 cycle.sh)。本机自测通过(5.3 节) |
| docs/en | 函数节加了 round/bround/ceil/floor 带 scale 的条目，写明 round(DOUBLE) 的行为变化并举例;从 Unsupported 列表删掉了 `ceil(expr, scale)`/`floor(expr, scale)`;存储类型清单补了 bround 和带 scale 的 ceil/floor;ANSI 短路一节补了一句下推。已知差异表里没有 L2 的条目，所以没有可删的。补改:38 位溢出改写为"两种模式都报错，错误类按版本";补了 NULL scale、列 scale 的两种错误类、ceil 的字符串参数;行为变化一条补了 `round(x, 列)` 现在报错、`round(DECIMAL)` 改走 `spark_decimal_round` |
| L9(审计交付 4) | 报错偶发丢失的根因是原生代码里 TimeWatcher 读写的竞争。按人定的"改原生两处"修复，见第 10 节;撤改项为 H20、H21;构建名改为 h2fix |
| 二次补改 | H11 先红暴露了两处与 H11 无关的缺陷(5.1 的 H11 注):两参数 ceil/floor 的列名被转成大写;视图里 FLOAT 的 `spark_double_round` 读回成 DOUBLE 重载。两处都已修，撤改项分别是 H18、H19,第 9 节改为续跑清单 |
| 补改：答复 | Q1 保留 H3(分组键检查);Q2 接受 P7 豁免，均为需求负责人已同意(第 7 节)。Q3、Q4 按实测改，见下一行 |
| 补改：改动 | ① `spark_decimal_round` 加第 4 个常量参数 error_style(3.5 为 0,4.2 为 1),溢出时 LEGACY、ANSI 都报错:3.5 报 `[DECIMAL_PRECISION_EXCEEDS_MAX_PRECISION] Decimal precision 39 exceeds max precision 38`,4.2 报 `[NUMERIC_VALUE_OUT_OF_RANGE.WITHOUT_SUGGESTION] The … rounded half up from … cannot be represented as Decimal(38, 0).`;它因此进了两端的"总会报错"清单，结果精度小于 38 的调用不计入(FE `SparkRaisingFunctions`、BE `kSparkAlwaysRaisingFunctions` 与 `compute_may_raise_error`)。② `round(DECIMAL, 常量)` 改走 `spark_decimal_round`(HALF_UP),这样 round 的溢出也报错;第 8 批的 `castDecimalRound`(G2)因此对 Spark round 不再起作用。③ round/bround 的 scale 不是常量时报 `[DATATYPE_MISMATCH.NON_FOLDABLE_INPUT]`(round 的整数、浮点、DECIMAL 三条路径都改了);NULL 字面量 scale 返回该类型的 NULL;ceil/floor 仍报 `NON_FOLDABLE_ARGUMENT`。④ `ceil/floor(字符串, s)` 先转 DECIMAL(38,18),`ceil/floor(NULL, s)` 是 DECIMAL(38,18) 的 NULL;DECIMAL256 仍报错。⑤ T1、T2、T5、T6、T7 的格都加进了 FE、BE 和 test/sql 断言 |

## 2. 改动清单

| 文件 | 改了什么 | sha1 前 12 位 |
|---|---|---|
| `fe/.../sql/optimizer/rule/tree/pdagg/PushDownAggregateCollector.java`(原生) | 1 行 import;`canPushDown` 白名单条件后加 1 行钩子(带理由注释),上一行行尾的 `{` 移到钩子行 | `efdfd8fc1565` |
| `fe/.../spark/SparkDialectHooks.java` | 新钩子 `blocksAggregatePushDown(AggregatePushDownContext)`,类注释的无会话门例外清单补上它 | `0c2ffbbde6b9` |
| `fe/.../spark/function/SparkAggregatePushDownGuard.java`(新) | `blocks`、`mayRaise`,以及算子层面的 `provablyCannotRaise`(P7 镜像) | `44ea6fd137d2` |
| `fe/.../spark/SparkRaisingFunctions.java` | 把节点级的 `raisesByItself(ScalarOperator)` 从 `containsRaisingFunction(ScalarOperator)` 里拆出来，逻辑不变。补改:`ALWAYS_RAISING_FUNCTIONS` 加 `spark_decimal_round`,两个层面的 `raisesByItself` 对结果精度小于 38 的调用不计入(`decimalRoundCannotRaise`),类注释 | `fcf448db9c69` |
| `fe/.../spark/function/SparkFunctionRewriter.java` | `ROUND_*` 常量;`bround` 加入 REWRITTEN_NAMES,switch 加 `rewriteBround`;`rewriteRound` 的浮点分支;`rewriteCeilFloor` 的两参数分支 `rewriteCeilFloorScale`;新增 `replaceDoubleRound`、`replaceDecimalRound`、`intScale`、`nonFoldableScale`、`sparkRoundType`;`castDecimalRound` 改为调用 `sparkRoundType`(公式不变)。补改:`rewriteRound` 的 NULL scale、非常量 scale 和 DECIMAL 分支，`rewriteBround` 的同样两项，`replaceDecimalRound` 的第 4 个参数，`rewriteCeilFloorScale` 的字符串和 NULL 分支，新增 `nonFoldableInput`、`isNullScale`、`replaceNullRound`;`castDecimalRound` 注释写明它对 Spark round 不再起作用 | `934cec530ef6` |
| `fe/.../spark/function/SparkFunctionNames.java` | `SPARK_DECIMAL_ROUND`、`SPARK_DOUBLE_ROUND` | `8453f15e030f` |
| `fe/.../spark/SparkPinnedReturnTypes.java` | `PINNING_FUNCTIONS` 加 `spark_decimal_round`,类注释。二次补改：再加 `spark_double_round`(H19) | `cce6c4932b0b` |
| `fe/.../spark/function/SparkMathAggFunctions.java` | 删掉 ceil/ceiling/floor 两参数形式的三行拒绝 | `41c2eacdb0b3` |
| `fe/.../spark/function/SparkFunctionCatalog.java` | 删掉 bround 条目 | `2b093ed7acd1` |
| `fe/.../spark/plan/SparkStatisticsEquivalents.java` | `SPARK_ROUND` 那一支推广为 `ROUNDING`(spark_round 3/4 参数、spark_decimal_round、spark_double_round),统计等价于 `round(value)` 或 `round(value, scale)` | `6bf84f7f3065` |
| `fe/.../spark/SparkOutputNaming.java` | `bround(x)` 的列名显示成 `bround(x, 0)`,与 round 相同。二次补改：两参数 ceil/floor 不转大写(H18) | `61f3aba146ad` |
| `be/src/exprs/spark_rounding.h`(新) | `SparkRoundingMode`、`spark_rounding_step`、`spark_round_unscaled`、`spark_round_decimal_digits` | `852000a364b1` |
| `be/src/exprs/spark_math_functions.{h,cpp}` | `spark_round<T>` 支持 4 参数(mode);新增 `spark_decimal_round`、`spark_double_round<T>` 及其模板实例化。补改:`spark_decimal_round` 读第 4 个参数 error_style,溢出时按版本报错(不再返回 NULL);乘法溢出写进单独的 `result`,不再覆盖 `unscaled` | `64efb756c355` / `92c87ad19f49` |
| `be/src/exprs/spark_errors.h`(补改) | `kSparkAlwaysRaisingFunctions` 加 `spark_decimal_round`,带注释 | `96750fe13359` |
| `be/src/exprs/spark_dialect_hooks.cpp`(补改) | `compute_may_raise_error`:`spark_decimal_round` 只有结果精度 ≥ 38 时才算可能报错;加 `util/decimal_types.h` | `0d3b2c1c5158` |
| `be/src/exprs/spark_native_math_functions.cpp` | `spark_decimal_round_one<ceiling>` 改为调用 `spark_round_unscaled`,行为不变 | `8c93a7310e4d` |
| `gensrc/script/spark_functions.py` | 400157 `spark_decimal_round`(补改后 4 个参数，最后一个是 TINYINT error_style);400158/400159 `spark_double_round` DOUBLE/FLOAT;400160–400163 四参数 `spark_round` | `c6332199c325` |
| `be/test/exprs/spark_ansi_functions_test.cpp` | `SparkRoundingTest` 与辅助函数。补改:`decimal_round` 带 error_style;两处溢出格改为报错;新增 `decimalRoundOverflowRaisesTheSparkError`、`doubleRoundOfTheMeasuredEdgeValues`,共 13 例 | `154d037ab9be` |
| `be/test/exprs/spark_selective_eval_test.cpp`(补改) | `mayRaiseErrorOfDecimalRoundFollowsTheResultPrecision` | `1fcde1cbfe5d` |
| `fe/.../test/.../SparkAggregatePushDownGuardTest.java`(新) | 见 4.1 | `36dbc5b17baf` |
| `fe/.../test/.../SparkRoundingFunctionTest.java`(新) | 见 4.2、4.3 | `6a2bdaed4f8d` |
| `fe/.../test/.../SparkPinnedReturnTypeViewTest.java` | COLUMNS 加 `bround(v, 1)`、`ceil(d, 2)`、`floor(i, -1)`(`testEveryPinningFunctionIsCovered` 要求每个钉类型函数都覆盖到)。二次补改：表 p7 加 FLOAT 列 f,COLUMNS 加 `bround(f, 1)` |
| `fe/.../test/.../SparkOutputColumnNameTest.java`(二次补改) | `testFunctionColumnNames` 加 `ceil(tc, 1)`、`floor(tc, -1)` 两条断言 | `65b13144723f` |
| `fe/.../common/profile/TimeWatcher.java`(原生,L9) | `getTimer`、`getAllTimerWithOrder` 加 `synchronized`(第 10 节，H20) | `daa5f9689690` |
| `fe/.../qe/StmtExecutor.java`(原生,L9) | 错误分支生成 planner profile 的几行移进 `logPlannerProfileOfFailedQuery`,外面包 try/catch(第 10 节，H21) | `eaeda4a0af7f` |
| `fe/.../test/.../common/profile/TimeWatcherTest.java`(新,L9) | 并发 merge 和读取 | `a1328b055912` |
| `fe/.../test/.../qe/StmtExecutorPlannerProfileTest.java`(新,L9) | profile 生成失败时，保留原报错 | `276b5b87b278` | `9fca28e275ee` |
| `fe/.../test/.../SparkDecimalFunctionAlignmentTest.java` | `testTwoArgumentCeilFloorStillRejected` 改为 `testTwoArgumentCeilFloorRunsTheSparkRounding` | `9c142fd425cf` |
| `fe/.../test/.../SparkFunctionTest.java` | `round(tf)` 的计划断言改为 `spark_double_round(` | `81a1fe8b8f77` |
| `test/sql/test_spark_b9_agg_pushdown/{T,R}`、`test/sql/test_spark_b9_rounding/{T,R}`(新) | 由 `$D/b9/gen_b9.py` 从 `b9/raw` 和 `b9/raw-t` 生成(`python3 -I $D/b9/gen_b9.py "$PWD" "$PWD/$D/b9/raw"`) | R `bb8331cf0ad4`、`838a52e79042` |
| `docs/en/sql-reference/Spark_sql_dialect.md` | 见第 1 节 docs/en 一行 | `a2e7ab51b1de` |
| `$D/plan-audit/toggle-fixes-h.py`(新)、`$D/cycle/cycle.sh` | 见 5.1、5.3 | `c16563e772eb` / `c3b17bc3fc81` |
| `$D/b9/gen_b9.py`(新) | test/sql 生成脚本，只读 raw 和 raw-t,不做计算 | `3ecfebfd5a87` |

docs/zh、docs/ja、`BE/`、`partitioned_db/` 没有动。

## 3. 设计理由

### 3.1 9a:钩子的位置(代码证据)

- **聚合参数已内联**:`PushDownAggregateCollector.visitLogicalProject` 在每个 Project 上执行 `context.aggregations.replaceAll((k, v) -> (CallOperator) rewriter.rewrite(v))`(第 253 行),`rewriter` 由 `aggRewriteMap`(即该 Project 的列映射)构建。join 之下的子上下文先 `putAll` 父上下文的 aggregations(`splitJoinAggregate`),然后在下层 Project 上继续内联。`canPushDown` 在整棵树收集完之后，才由 `selectPushDownTarget` 调用(第 699 行),拿到的是目标位置的上下文快照，也就是内联到目标为止的聚合调用。
- **CASE/IF**:收集器把 CASE 的条件换成 `ConstantOperator.createBoolean(false)`(第 210 行),IF 的第 0 个参数也换成 false(第 243 行),分支原样保留在 `aggregations` 里。改写器 `PushDownAggregateRewriter.rewriteProject` 只把分支下推为新的聚合(第 210 行 `replaceByNewAggregation(aggFn, caseWhen.getThenClause(i), ...)`)。条件留在 join 之上的 CASE 里，只把用到的列加进分组(第 200、229 行)。所以要检查的是分支，它们就在 `aggregations` 里;条件不会被提前求值。
- **分组键**:收集器里的 `groupBys` 是内联后的表达式(第 256、258 行)。但改写器在每个 Project 上都把分组键缩成所用的列(第 173 行 `context.groupBys.clear()`,类注释第 58 行"key/value always be columnRef"),第 394 行还有 `checkState(... allMatch(isColumnRef))`。所以 join 之下只按列分组，分组表达式在 join 之上求值。
- 结论：只用一个钩子，放在 `canPushDown` 的白名单判定之后。不需要在 `visitLogicalProject` 或 Rewriter 里再加钩子。

### 3.2 9a:判定

- `SparkAggregatePushDownGuard.mayRaise` 逐节点调用 `SparkRaisingFunctions.raisesByItself(ScalarOperator)`,与 `containsRaisingFunction` 是同一张清单、同一个 eval_mode 规则。
- 豁免：第 6 批证明过的两种形状(`provablyCannotRaise`,运算符名 add/subtract/multiply,用 `SparkFunctionRewriter.decimalArithmeticExact` 求精确类型，非零常量的判断方法与分析器层相同),豁免节点的子节点照常检查。第 6 批的 P4 守卫本身保持不变。
- 没有会话门:StarRocks 方言不会生成 `spark_*` 可报错函数，原生计划不变;Spark ANSI 视图在其他会话里查询时，守卫照样生效(与 R6 一致)。

### 3.3 9b:内核接口

- `spark_decimal_round(DECIMAL128 v, INT d, TINYINT mode, TINYINT error_style) → DECIMAL(p, s)`(第 4 个参数是补改加的，见 3.6)。结果的 (p, s) 从钉住的返回类型读取，列的存储宽度(DECIMAL32/64/128)由 `SparkDecimalColumnBuilder` 决定。计算步骤：先在 int128 里按 mode 舍到 d 位小数(d 为负数时舍到十位、百位…;舍掉超过 38 位时商为 0,只有 CEILING/FLOOR 会改变值),再放大到结果的 scale。~~超出 10^p 的结果返回 NULL,函数从不报错~~(初版;补改后超出 10^p 时报错，见 3.6)。开头调用 `check_spark_decimal_return_type`(第 7 批 R4)。
- `spark_double_round<DOUBLE|FLOAT>(v, INT d, TINYINT mode, TINYINT digit_mode)`:取 `java_double_digits(v, digit_mode)` 的十进制数字(FLOAT 先转成 double),用 `spark_round_decimal_digits` 按 mode 舍入，再用 `strtod`/`strtof` 读回。读回的文本只有数字和指数，不受 locale 的小数点影响。d 不小于原十进制 scale 时原样返回;结果为 0 时返回 +0.0(BigDecimal 没有负零);NaN、±Infinity 原样返回。**digit_mode 是施工说明里没有的第 4 个参数**:3.5 跑在 JDK17 上,4.2 跑在 JDK21 上，两者的 `Double.toString` 位数可能不同，沿用 `spark_*_to_string` 的做法，在分析期固定成常量。
- 整数：不新增函数名，给 `spark_round` 加四参数重载 `(T, INT, TINYINT mode, TINYINT eval_mode)`。eval_mode 仍是最后一个参数，所以 FE 和 BE 的可报错清单都不用改，原来的三参数形式(round,HALF_UP)不受影响。
- ID 取 400157–400163,接在原有最大值 400156 之后，与 functions.py 不冲突(本机已用 python 检查唯一性)。

### 3.4 9b:类型定型和视图固化

- 结果类型 `sparkRoundType`:RoundBase.dataType。`castDecimalRound`(第 8 批)也改为调用它，|d| ≤ 38 时结果与原来完全相同。
- DECIMAL 选用**钉类型**，不另包显式 CAST,理由如下:
  - `spark_decimal_round` 的参数类型完全相同，返回类型却随常量 d 变化，正是第 7 批钉类型机制针对的情况("同一签名多个返回类型")。
  - BE 要从返回类型读出结果的 scale 并按它写列，所以调用本身的类型必须是 Spark 类型。如果只在外层包 CAST,内层调用就是通配 DECIMAL128,BE 会因 `check_spark_decimal_return_type` 报错。
  - 存储时打印成 `CAST(CAST(f(...) AS T) AS T)`,重新分析时由 `restore` 恢复，第 7 批已经验证过这条路径;视图测试也逐个比对了调用的类型。
- ~~DOUBLE/FLOAT 和整数的重载由第一个参数的类型唯一确定返回类型~~(初版的说法，不成立，二次补改已修正):
  - 存储 SQL 里的字面量 scale 重新解析后是 TINYINT,没有哪个重载的签名完全相同，于是 `FunctionSet.getFunction` 按隐式转换规则、按登记顺序挑重载。
  - `spark_double_round` 的 DOUBLE 重载(400158)登记在 FLOAT(400159)前面，又能接受 FLOAT,所以存储的 FLOAT 调用读回来变成 double。H11 先红时 r7 `bround(f, 1)` 暴露了这一点,r9 `round(f, 1)` 同样受影响。
  - 修复：`spark_double_round` 也走钉类型(`replaceDoubleRound` 钉住参数的类型，`PINNING_FUNCTIONS` 加 `SPARK_DOUBLE_ROUND`,撤改项 H19)。钉住后存储为 `CAST(CAST(spark_double_round(f, CAST(1 AS INT), …) AS FLOAT) AS FLOAT)`,`restore` 按 FLOAT 选重载。
  - 其他新函数查过：
    - `spark_decimal_round` 初版就钉住了;
    - ceil/floor 的整数参数是显式 CAST 成 DECIMAL128,浮点参数经过已钉住的 `spark_cast_decimal`;
    - 四参数 `spark_round` 的整数重载从窄到宽登记(TINYINT→SMALLINT→INT→BIGINT)。隐式转换不会把较宽的整数收窄，所以每种整数都落在自己的重载上;实测视图列 r3–r5(INT、TINYINT、BIGINT)通过。SMALLINT 原来没有覆盖，新用例 `testFloatRoundingKeepsItsTypeInAView` 补上了。整数重载没有钉，靠的是登记顺序，这一点在新用例的注释里写明了。
  - 两参数 ceil/floor 的列名另有一处缺陷，与类型无关，见 5.1 的 H11 注(撤改项 H18)。
- ceil/floor 的输入转换：整数直接显式 CAST 成 DECIMAL128(n,0),不会丢精度;DOUBLE/FLOAT 走第 3 批的 Spark CAST `spark_cast_decimal`(已钉类型):NaN/Inf 返回 NULL,越界时 LEGACY 返回 NULL、ANSI 报 `NUMERIC_VALUE_OUT_OF_RANGE`。**FLOAT 转 (14,7)**,不是施工说明写的 (30,15)。这里依据实测:e7 `ceil(f,1)` 的类型是 decimal(9,1),k=2 的值 1.2 只有先 HALF_UP 到 (14,7) 才会出现。

### 3.5 统计

`SparkStatisticsEquivalents` 对这三个舍入函数都给出 `round(value)`(scale 为常量 0 时)或 `round(value, scale)` 的统计，与原来 `spark_round` 的做法相同。round(DOUBLE) 以前就是原生 round,所以统计不比改前差。ceil/floor(x, s) 以前直接报错，没有可比的旧统计。

### 3.6 补改(Q3、Q4)

- **溢出报错(Q3)**:
  - `spark_decimal_round` 的第 4 个常量参数 error_style 在分析期按 `spark_version` 固定:3.5 为 0,4.2 为 1(`SparkSemantics.isV42()`)。存储的视图带着这个常量，所以 4.2 会话里建的视图在 3.5 会话里读，报的仍是 4.2 的错误类，和第 3 批的 digit_mode 同一口径。
  - 3.5 的消息是 `Decimal precision <n> exceeds max precision 38`,n 是舍入后的位数(38 个 9 舍到十位是 10^38,共 39 位)。4.2 的消息是 `The <舍入后的值> rounded half up from <原值> cannot be represented as Decimal(<p>, <s>).`。Spark 4.2 的这段文字是固定的，ceil、bround 也写"rounded half up",照抄。错误类放在 `[...]` 里，作为消息开头，harness 的错误类比对能认出来。
  - 两种模式都报错，所以它进了"总会报错"清单，不是 eval_mode 清单。只有结果精度为 38 的调用会溢出：结果精度小于 38 时，舍入后的值总比类型多一位整数，放得下。所以 FE(`decimalRoundCannotRaise`,看调用的类型)和 BE(`compute_may_raise_error`,看返回类型的 precision)都把这种调用当作不会报错。这样 `bround(v, 1)` 这类常见写法照常参与下推，也照常整块求值。两端的 parity 测试 `SparkAnsiLazyEvaluationTest#testFeRaisingFunctionListMatchesBackend` 继续成立。
  - **round(DECIMAL) 改道**:T3 实测 round 也报错，但第 8 批的 `castDecimalRound` 包的是原生 round,原生 round 的溢出不是 Spark 的错误。所以 `rewriteRound` 新增 DECIMAL 分支:常量 INT scale 走 `spark_decimal_round`(HALF_UP),类型和 `castDecimalRound` 给的相同(都是 `sparkRoundType`),视图靠钉类型存储。改道之后，`castDecimalRound` 只剩 DECIMAL256 和超出 INT 范围的常量 scale 这两种 round 会经过，而这两种它本来就返回 null。**G2 的撤改因此不再让 `SparkViewStoredTypeTest` 变红**;要让它变红，需要 G2 和 H11 一起撤(9.2 节给了命令)。
- **scale 的检查(Q4)**:
  - round 和 bround 在 RoundBase.checkInputDataTypes 里检查 scale,错误类是 `DATATYPE_MISMATCH.NON_FOLDABLE_INPUT`;ceil/floor 在构造器里检查，错误类是 `NON_FOLDABLE_ARGUMENT`。实测只有 bround(v, k) 的错误，round 按负责人的答复"同路径"处理。
  - 判断"不是常量"用 `Expr.isConstant()`,不用 `constantScale`。理由:`round(x, '1')` 这类可以折叠的常量 scale 原来能跑，不应变成报错。超出 INT 范围的常量 scale 维持原来的行为(round 回退原生，bround 报 NON_FOLDABLE_ARGUMENT),没有实测。
  - 消息照 Spark 的格式拼出 `Cannot resolve "<函数>(<参数 SQL>, <scale SQL>)"`。参数 SQL 由 StarRocks 打印，列名两边可能有反引号，和 Spark 原文不完全相同;错误类相同。
  - NULL 字面量 scale(可能套着 CAST):round/bround 替换成 `coalesce(CAST(NULL AS T))`。T 取 scale 为 0 时的类型：整数保持原类型，DOUBLE/FLOAT 保持原类型(`round(2.5d, null)` 实测是 double),DECIMAL 取 `sparkRoundType(·, 0)`,NULL 或字符串取 DOUBLE。DECIMAL、整数这两种的类型没有实测，是按 Spark 的 `_scale` 对 null 取 0 推出来的。
  - `ceil/floor(字符串, s)` 用 `SparkTypeCoercion.castTo` 转 DECIMAL(38,18)。非法字符串的行为沿用 Spark 方言的字符串转 DECIMAL(LEGACY 返回 NULL,ANSI 报错),这一格没有实测。`ceil(NULL, s)` 是 DECIMAL(38,18) 的 NULL,实测类型 decimal(22,1) 与之相符。

## 4. 期望值 → 断言

### 4.1 9a

| 期望 | 断言 |
|---|---|
| ANSI `max(cast(s as int))`、`min(...)`、`max(k + cast(s as int))` 不在 join 之下 | `SparkAggregatePushDownGuardTest#testRaisingArgumentIsNotPushedBelowTheJoin`:物理计划里 join 之下没有聚合节点，也没有可报错表达式(投影、聚合、谓词都查) |
| CASE/IF 的 then 分支含可报错函数时不下推 | `#testRaisingBranchOfCaseOrIfIsNotPushedBelowTheJoin` |
| 对照:LEGACY 照常下推 | `#testLegacyQueryIsPushedDown`(同样 5 条语句) |
| 对照：原生方言照常下推 | `#testNativeDialectIsPushedDown` |
| 对照:ANSI 下参数不含可报错函数时照常下推;P7 形状照常下推 | `#testArgumentThatCannotRaiseIsPushedDown`(`max(f.k), min(f.s)`、`sum(f.v * f.w)`、`sum(f.v - f.v)`) |
| 分组键 | `#testRaisingGroupingKeyIsNotPushedDown`(LEGACY 下推，ANSI 不下推) |
| 集群上 p1 = 1, 5;p2 = 1, 6;p3 报 CAST_INVALID_INPUT(research README 2.1) | `test_spark_b9_agg_pushdown`(强制下推，关掉运行时过滤器,4.2 ANSI) |

### 4.2 9b(e 编号对应 spark-expected.md)

| 期望 | FE | BE(`SparkRoundingTest.*`) | test/sql `test_spark_b9_rounding`(LEGACY 3.5、ANSI 4.2 各一遍) |
|---|---|---|---|
| e1 值、类型 | `SparkRoundingFunctionTest#testTypeofIsTheSparkType`(实测过的 3 个 typeof) | `decimalRoundModesToAPositiveScale`、`decimalRoundToANegativeScale` | g1 |
| e2 | 同上(3 个 typeof) | `integralRoundHalfEven` | g2 |
| e3 | 同上 | `doubleRoundOfTheDecimalForm`、`floatRoundOfTheWidenedDecimalForm` | g3(值用 `cast(... as string)` 取 Spark 文本) |
| e4(行为变化) | 同上;`#testRoundOfADoubleRunsTheDecimalFormKernel` | 同上 | g4 |
| e5 | 同上 | `decimalRoundModesToAPositiveScale`、`decimalRoundToANegativeScale`、`decimalRoundToAScaleAboveTheValueScale` | g5 |
| e6 | 同上(4 个 typeof) | `decimalRoundToANegativeScale`(bigint floor)、`decimalRoundToAScaleAboveTheValueScale` | g6 |
| e7 | 同上(3 个 typeof);`#testCeilFloorWithAScaleRoundTheSparkDecimal`(30,15 与 14,7) | `decimalRoundBuildsThePinnedFamily`(ceil(d,2) 的 DECIMAL64) | g7 |
| e8 各行 | 同上(5 个 typeof) | `decimalRoundAtPrecision38`、`integralRoundHalfEven`、`doubleRoundOfTheDecimalForm`(NaN/Inf) | g8、g11、g14、g15、g17、g18 |
| 第 2 节报错 | `#testScaleThatIsNotAFoldableIntRaises`(含消息文本) | — | g16、`ceil(1.5, null)` |
| 第 3 节溢出 | `#testBroundRunsTheSparkRoundingWithHalfEven`(eval_mode 参数) | `integralRoundOverflow` | g9、g10、g12、g13 |
| 视图类型(LEGACY 与 ANSI 建，两种会话读，两种方言重新分析) | `#testLegacyViewKeepsTheSparkTypes`、`#testAnsiViewKeepsTheSparkTypes`;`SparkPinnedReturnTypeViewTest`(br、cl、fl) | — | 视图 v9、v9a 的 typeof 和值 |
| 原生方言不变 | `#testNativeDialectKeepsItsRound`;9a 的 `#testNativeDialectIsPushedDown` | — | — |

research 的补充实测(s1、s2、s6、s11、s16、s18、s20)写进了 BE 断言，用例注释里标了来源。

### 4.3 补测 T1–T7(spark-expected.md 第 4 节，raw-t)

| 期望 | FE(`SparkRoundingFunctionTest`) | BE | test/sql |
|---|---|---|---|
| T1 五个 typeof | `#testTypeofIsTheSparkType`(floor(f,0)、bround(v,0)、bround(i)、bround(b);bround(l,-1) 原来就有) | — | t1(两种模式) |
| T2 p4、min、CASE、IF 都是 `1, 5` | — | — | `test_spark_b9_agg_pushdown` 加 4 条(t2–t5) |
| T3 38 位溢出报错 | `#testErrorStyleFollowsTheSparkVersion`(第 4 个参数，四种会话);`#testOnlyAThirtyEightDigitResultCanRaise`;`#testRoundOfADecimalRunsTheSparkRounding`;typeof decimal(38,0)、decimal(37,0) | `decimalRoundOverflowRaisesTheSparkError`(ceil、round、bround,两种 style,检查错误类和消息原文);`decimalRoundToANegativeScale`(10^40 改为报错);`SparkSelectiveEvalTest.mayRaiseErrorOfDecimalRoundFollowsTheResultPrecision` | t6、t8、t9(3.5 用 DECIMAL_PRECISION_EXCEEDS_MAX_PRECISION,4.2 用 NUMERIC_VALUE_OUT_OF_RANGE.WITHOUT_SUGGESTION 的 REGEX)、t7、t10 |
| T4 NON_FOLDABLE_INPUT | `#testScaleThatIsNotAFoldableIntRaises`(bround 和 round 的 7 种写法，消息前缀和中段) | — | t11 |
| T4 NULL scale | `#testNullScaleOfRoundIsANull`(返回类型，并且计划里没有舍入调用);typeof round(2.5d, null) 是 double | — | t12、t13 |
| T4 ceil 字符串、NULL、SMALLINT | typeof 三格 | `decimalRoundOverflowRaisesTheSparkError` 末尾(floor(15 的 DECIMAL(5,0), -1) = 10) | t14、t15、t16 |
| T5 | typeof ceil(1.5, 2147483647) | 同上(1.5)、`doubleRoundOfTheMeasuredEdgeValues`(round(2.5, -400) = 0.0) | t17、t18 |
| T6 | — | `doubleRoundOfTheMeasuredEdgeValues`(两种 digit_mode 各跑一遍;1.0E23 舍到 -22 仍是 1e23) | t18、t19、t20(值用 cast 成字符串，3.5 的 R 是 9.999999999999999E22,4.2 的 R 是 1.0E23) |
| T7 值 | — | — | t21(t9b 写成内联子查询) |
| T7 列名 | `#testColumnNamesAreTheSparkNames`(hdr.txt 的 9 个列名) | — | — |

raw-t 里 4.2 对 t6、t8、t9 输出的是空的 ERR 行，两版对 t11 都是空的 ERR 行。这几格的错误类取自负责人的说明(Q3、Q4 原文);`gen_b9.py` 只检查四份输出都是 ERR,以及 3.5 打印了错误类时类名一致。

## 5. 撤改与自测

### 5.1 撤改项

| 项 | 撤掉什么 | 应变红 |
|---|---|---|
| H1 | 原生钩子行(换成 `\|\| false`) | `SparkAggregatePushDownGuardTest` 的 `testRaisingArgumentIsNotPushedBelowTheJoin`、`testRaisingBranchOfCaseOrIfIsNotPushedBelowTheJoin`、`testRaisingGroupingKeyIsNotPushedDown`;其余 3 例照常通过 |
| H2 | P7 豁免(`exempt = false`) | 只有 `testArgumentThatCannotRaiseIsPushedDown`(sum(f.v * f.w)) |
| H3 | 分组键检查 | 只有 `testRaisingGroupingKeyIsNotPushedDown` |
| H4 | switch 的 bround 分支 | `SparkRoundingFunctionTest` 的 typeof、bround、NON_FOLDABLE、两个视图用例;`SparkPinnedReturnTypeViewTest` 的两个视图用例和 `testEveryPinningFunctionIsCovered` |
| H5 | ceil/floor 两参数分支 | `SparkRoundingFunctionTest` 的 typeof、ceil/floor、NON_FOLDABLE、视图用例;`SparkPinnedReturnTypeViewTest`;`SparkDecimalFunctionAlignmentTest#testTwoArgumentCeilFloorRunsTheSparkRounding` |
| H6 | round 浮点分支(恢复改前的原语句) | `SparkRoundingFunctionTest#testTypeofIsTheSparkType`(round(f,1) 变成 double)、`#testRoundOfADoubleRunsTheDecimalFormKernel`、两个视图用例;`SparkFunctionTest#testMathFunctions` |
| H7 | `PINNING_FUNCTIONS` 里的 spark_decimal_round | `SparkRoundingFunctionTest` 两个视图用例(存储里的调用类型是通配，或者计划时报 wildcard);`SparkPinnedReturnTypeViewTest` 的两个视图用例 |
| H8(BE) | HALF_EVEN 的平局规则(恒向外舍) | `decimalRoundModesToAPositiveScale`、`decimalRoundToANegativeScale`、`decimalRoundAtPrecision38`、`decimalRoundBuildsThePinnedFamily`、`integralRoundHalfEven` |
| H9(BE) | 十进制表示(改回二进制舍入) | `doubleRoundOfTheDecimalForm`(0.285 舍到 2 位得 0.28);补改后还有 `doubleRoundOfTheMeasuredEdgeValues`(1.005 舍到 2 位得 1.0) |
| H10(BE) | 负 scale | `decimalRoundToANegativeScale`、`decimalRoundAtPrecision38`;补改后还有 `decimalRoundOverflowRaisesTheSparkError` |
| H11 | round(DECIMAL) 改走 `spark_decimal_round`(`if (sparkDecimal)` 换成 false) | `SparkRoundingFunctionTest#testRoundOfADecimalRunsTheSparkRounding`、`#testErrorStyleFollowsTheSparkVersion`(round(v, 1) 回到原生 round) |

**H11 行加注(2026-11-20,hpdev 先红 `revert "SparkRoundingFunctionTest" H11` 得 13 例 5 失败，只读分析，未改源码)**:多出的 3 条失败与 H11 无关，绿态(9.3)也会失败。它们不属于 (a)(那两条语句里没有 round(DECIMAL):列名语句只有 `round(d, …)`,d 是 DOUBLE;视图 VIEW 的 16 列也没有 round(v)),也不是"依赖 round 改写顺序"的隐藏依赖。它们是本批两处独立的实现缺陷，先红时第一次暴露:

1. **`testColumnNamesAreTheSparkNames`(CEIL/FLOOR 大写)**:`SparkOutputNaming.renderFunctionCall` 只按函数名查 `UPPER_CASE_FUNCTIONS`(含 ceil、floor),所以不分参数个数都输出大写。单参数的 `ceil(tc)` 在 Spark 里是 `Ceil`,美化名 `CEIL`,`SparkOutputColumnNameTest` 第 202、203 行断言了这一点。两参数形式在 Spark 里是 `RoundCeil`/`RoundFloor`,raw-t/hdr.txt 实测为小写 `ceil(v, 1)`、`floor(v, -1)`、`ceil(i, 0)`。`ceiling` 不在那张表里，所以保持原样，与实测相符。初版没有改 OutputNaming,这一格是 T7 补测后才加的断言。
   - 最小修复(待批准):`UPPER_CASE_FUNCTIONS.contains(rawName) && !((rawName.equals("ceil") || rawName.equals("floor")) && ctx.argument.size() == 2)`。
   - 单独证明的测试形状：在 `SparkOutputColumnNameTest` 里加 `assertColumnNames("SELECT ceil(tc, 1), floor(tc, -1) FROM tall", "ceil(tc, 1)", "floor(tc, -1)")`,和现有的 `CEIL(tc)` 断言放在一起。现在的 `testColumnNamesAreTheSparkNames` 在绿态下已经能单独证明。
2. **`testLegacyViewKeepsTheSparkTypes` / `testAnsiViewKeepsTheSparkTypes`(r7 `bround(f, 1)` 读成 double)**:
   - 直接查询时，调用是 `spark_double_round(FLOAT, INT, TINYINT, TINYINT)`,和 400159 FLOAT 重载完全相同，结果是 float。
   - 视图的存储 SQL 是 `spark_double_round(f, 1, 1, 0)`,重新解析后 scale 字面量是 TINYINT。DOUBLE、FLOAT 两个重载都不再完全相同,`FunctionSet.getFunction` 退到隐式转换匹配，按登记顺序选了第一个能接受 FLOAT 的重载，也就是 400158 DOUBLE。所以结果是 double。
   - 3.4 节"DOUBLE/FLOAT 和整数的重载由第一个参数的类型唯一确定返回类型"这句话对 FLOAT 不成立。r9 `round(f, 1)` 同样受影响，只是循环在 r7 先失败，没跑到 r9。整数的 `spark_round` 没有出事：登记顺序是 TINYINT→SMALLINT→INT→BIGINT,窄类型排在前面,r3–r5 实测通过。
   - 最小修复(待批准):按第 7 批的机制钉住返回类型。`replaceDoubleRound` 里加 `node.setSparkPinnedReturnType(value.getType())`,`PINNING_FUNCTIONS` 加 `SPARK_DOUBLE_ROUND`。存储时打印成 `CAST(CAST(… AS FLOAT) AS FLOAT)`,`resolvePinned` 按钉住的 FLOAT 选重载。`SparkPinnedReturnTypeViewTest` 的 COLUMNS 要加一列 `bround(f, 1)`,因为 `testEveryPinningFunctionIsCovered` 要求每个钉类型函数都覆盖到。
   - 备选：在 gensrc 里把 FLOAT 重载排到 DOUBLE 前面(DOUBLE 不能隐式转成 FLOAT,所以 DOUBLE 参数仍会选 DOUBLE 重载)。改动更小，但依赖登记顺序，不推荐。
   - 单独证明的测试形状:`CREATE VIEW v AS SELECT round(f, 1) c FROM b9_t`,在 Spark 和 StarRocks 两种方言下读 `typeof(c)` / 列类型，期望 float(另加 `bround(f, 1)` 一列)。现在的两个视图用例在绿态下已经能单独证明。

结论:H11 本身的撤改有效，预期的 2 条都红了。**H11 的期望仍是 2 条**(`testRoundOfADecimalRunsTheSparkRounding`、`testErrorStyleFollowsTheSparkVersion`);上面两处修好之后，撤 H11 不应再牵连别的用例。

**二次补改(协调者已同意修复)**:两处已按推荐方案修复，各有撤改项：列名是 H18,FLOAT 钉类型是 H19。
- 改源码前先确认实施者已停：`progress-b9.md` 11:55 有"已停(N5/N6)"一条。它在 11:48–11:54 用改到一半的源码(当时 Rewriter 还没改)sync 并跑了 H11 和 b9-probe-green,自己已把这些结果标为作废。不过这两次运行给了两条有用的旁证:
  - 11:51 的 H11 是 14 例 5 条失败，列名用例已经不在其中(H18 生效);剩下的是两个视图用例和新用例 `testFloatRoundingKeepsItsTypeInAView`,正是 Rewriter 里还没加钉类型时的预期。
  - 11:54 的 checkstyle 报了 `SparkRoundingFunctionTest.java` 的 2 处 WhitespaceAround(数组初始化里的 `{{`),已改成换行写法。
- 自测:A、C、E、F、G、H 整体撤改两次、恢复两次，再把 H1–H19 逐项各撤两次、恢复两次。全部撤改时有 25 个文件含 REVERTED;恢复后本批 36 个改动文件的 sha1 一致，没有 REVERTED 残留。H7 的串随集合换行改过，单独撤或和 H19 一起撤都能编译。

| H12 | round/bround 的 NON_FOLDABLE_INPUT(两处条件换成 false) | `#testScaleThatIsNotAFoldableIntRaises`(round 回退原生;bround 报 NON_FOLDABLE_ARGUMENT) |
| H13 | round/bround 的 NULL scale(两处条件换成 false) | `#testNullScaleOfRoundIsANull` |
| H14 | ceil/floor 的字符串和 NULL 分支(两处条件换成 false) | `#testTypeofIsTheSparkType`(报 "does not accept") |
| H15(BE) | 溢出报错(报错前插一个有条件的 `append_null; continue`) | `SparkRoundingTest.decimalRoundOverflowRaisesTheSparkError`、`decimalRoundToANegativeScale` |
| H16 | FE 清单里的 `spark_decimal_round`(注释掉集合元素，常量照常被引用) | `#testOnlyAThirtyEightDigitResultCanRaise`;`SparkAnsiLazyEvaluationTest#testFeRaisingFunctionListMatchesBackend` |
| H17(BE) | `compute_may_raise_error` 的精度规则(换成 `return true`) | `SparkSelectiveEvalTest.mayRaiseErrorOfDecimalRoundFollowsTheResultPrecision` |
| H18 | 两参数 ceil/floor 的小写列名(`&& !roundCeilFloor` 注释掉) | `SparkRoundingFunctionTest#testColumnNamesAreTheSparkNames`;`SparkOutputColumnNameTest#testFunctionColumnNames`(`ceil(tc, 1)`) |
| H19 | (三次补改的说明见表下)`spark_double_round` 钉类型(注释掉 `replaceDoubleRound` 里的钉类型一行;集合元素换成已有的 `SPARK_CAST_INTEGRAL`,这样 H7 和 H19 一起撤也合法) | `SparkRoundingFunctionTest#testFloatRoundingKeepsItsTypeInAView`、`#testLegacyViewKeepsTheSparkTypes`、`#testAnsiViewKeepsTheSparkTypes`(r7、r9);`SparkPinnedReturnTypeViewTest` 两个视图用例(bf 列)、`testEveryPinningFunctionIsCovered` 仍通过 |

**三次补改(审计交付 3,hpdev `fe-ut "SparkRoundingFunctionTest" b9-diag-green` 14 例中 1 例失败)**:失败的是 `testFloatRoundingKeepsItsTypeInAView:509`,报 `expected: <FLOAT> but was: <float>`。

- **原因在测试的写法，实现没有问题**。`ScalarType.toSql` 打印的是 MySQL 风格的类型名:FLOAT、DOUBLE 是小写的 `float`、`double`,整数带显示宽度，如 `tinyint(4)`、`smallint(6)`、`int(11)`。这个用例拿它去和枚举名 `FLOAT` 比，所以 c1 先失败;如果往下跑,c3–c6 也会因为同样的原因失败。
- 报出来的 `float` 恰好说明 H19 起了作用：存储定义读回来是 StarRocks 标准的 FLOAT(`FloatType.FLOAT`,PrimitiveType.FLOAT),不是哪个按 Spark 名字打印的类型对象。没钉类型时，这里读回的会是 DOUBLE。
- 已改断言：改为比较 `getType().getPrimitiveType()` 和 `PrimitiveType.valueOf(...)`,注释里写明了依据。实现没有动，撤改项也不用改。H19 撤掉时读回的是 DOUBLE,和 FLOAT 不等，所以这个用例仍然会变红。
- **存储 SQL 里的两层 `CAST(… AS FLOAT)`**:这是第 7 批钉类型的标记，不是 H19 和别的 CAST 叠起来的结果。
  - `SparkPinnedReturnTypes.print` 对每个钉类型调用都写成 `CAST(CAST(f(...) AS T) AS T)`,用"同一个 CAST 连写两次"区分它和用户自己写的、或 Spark 类型转换产生的单层 CAST。`restore` 认这个标记，把类型钉回调用上。`spark_decimal_divide`、`spark_decimal_round` 这些钉类型函数存出来都是这个样子。
  - 两层都是转成调用自己的类型，计划阶段的 cast 化简会把它们去掉，执行时没有额外开销。
  - 参数里的 `CAST(1 AS INT)` 也是 print 的固定写法：不是 TINYINT 的整数字面量要写明类型。
  - **SQL 会不会越写越长**:视图存的是建视图那一刻生成的文本，以后不会再打印一遍;视图套视图时，外层只存内层视图的名字。我没找到"先分析已存的定义、再重新打印"的路径，所以不会越写越长。即使有这样的路径，那也是第 7 批机制本身的特性，与 H19 无关;而且 `restore` 只看最内层的 `CAST(CAST(call))`,多套几层也能正确识别。

第 8 批的 G2(`castDecimalRound`):H11 生效时 Spark round 不再经过它，单撤 G2 不会变红。`toggle-fixes-g.py` 是第 8 批的文件，没有改它的说明。要验证 G2 仍然有效，需要 G2 与 H11 一起撤：撤掉之后 round(v, 1) 回到原生 round,`SparkViewStoredTypeTest` 应变红。

每个撤改状态都能编译:H1–H3、H5、H10–H14、H17 把条件换成 false 或常量;H16 注释掉集合元素，常量 `DECIMAL_ROUND` 仍被引用;H15 加一个有条件的提前 continue;H12 撤掉后 `nonFoldableInput` 是未使用的私有方法(javac 不报错);H4 注释掉一个 case,私有方法留着不用;H6 在一个为 false 的条件前放回原语句;H7 删掉集合里的一个元素;H8 替换一次赋值;H9 加一个有条件的提前 continue。撤改后 import 未使用，红跑本来就跳过 checkstyle(cycle.sh 的原有口径)。

### 5.2 cycle.sh 的扩展

- PREFIXES 改为 `toggle-fixes(-[cefgh])?\.py$`。
- `revert`:项名接受 E/F/G/H;`hitems` 与已有的几类项同样处理。整体撤改的顺序是 off A、C、E、F、G、H,on H、G、F、E、A、C。
- `revert-be`:接受 F 项和 H 项，分别调用 `-f.py` 和 `-h.py`;只给 F 项时，行为与原来相同。
- 头部帮助文字已同步，行数不变(`sed -n 2,18p`)。`bash -n` 通过。

### 5.3 本机自测(不编译)

- 二次补改后再做一遍(结果见 5.1 的 H11 注):H1–H19 逐项 off 两次再 on 两次，确认可重复执行;下面两条是第一次补改时的数字。
- 补改后重做：H1–H17 逐项 off 两次再 on 两次，确认可重复执行。
- 整体按 cycle.sh 的顺序 off A、C、E、F、G、H,再 off 一遍，然后 on H、G、F、E、A、C,再 on 一遍。全部 off 时有 24 个文件含 REVERTED;恢复后工作树里本批 35 个改动文件的 sha1 前后一致,`grep -rl REVERTED fe/fe-core/src fe/fe-grammar-spark/src be/src` 为空。
- 补改中发现一处冲突并已处理：第 3 批的 C5 按原文匹配 `"spark_string_to_smallint_ansi",\n            SPLIT_PART);`,所以 `spark_decimal_round` 放在集合的第一个元素，而不是最后。已有的 A、C、E、F、G 各项都还能撤改。
- 检查过每一项 on 串不是 off 串的子串，否则重复 on 会被跳过(H15 的 off 串末尾加了 `// H15 off`)。
- 二次补改后同步范围是 32 个文件(FE 测试多了 `SparkOutputColumnNameTest.java`)。第一次补改时为 31 个文件:FE 主代码 11 个、FE 测试 5 个、BE 源码 6 个(补改多了 `spark_errors.h`、`spark_dialect_hooks.cpp`)、BE 测试 2 个(补改多了 `spark_selective_eval_test.cpp`)、gensrc 1 个、toggle 脚本 6 个。

## 6. 风险与遗留

- **R-a 9a 的性能面**:只有 Spark ANSI 下聚合参数含可报错函数的查询会失去下推，P7 形状不受影响。TPC-DS 里 max/min 的参数是列,sum 走第 6 批的原生形状，预计不会变。需要 run-all 确认。分组键检查(H3)可能让"分组键里有 ANSI CAST"的查询失去下推，而这一项其实不必要(Q1)。
- **R-b 其他下推路径没有覆盖**:`PushDownDistinctAggregateRewriter`(窗口下的 DISTINCT)、物化视图改写里的 `AggregatePushDownUtils`,以及 `PushDownAggregateGroupingSetsRule`,都不在本批范围。前两者理论上也可能把表达式移到 join 或窗口之下，已登记为遗留，建议另开一项排查。
- **R-c round(DOUBLE) 的行为变化**:
  - TPC-DS q78 用到 `round(ss_qty/(...), 2)`,这是 int 除法，结果是 double,现在改走新内核。值会和 Spark 一致，但可能与 run5 的 StarRocks 结果有末位差异;对真 Spark 的不一致只会减少。
  - 改前建的视图仍然存着原生 round,文档写明了要重建。
  - ~~`round(x, 列)` 仍走原生 round~~:补改后报 `[DATATYPE_MISMATCH.NON_FOLDABLE_INPUT]`,与 Spark 相同。原来能跑的 Spark 方言查询会因此报错，docs/en 的行为变化一条写了这一点。
- **R-d DOUBLE 内核的性能**:每行都要取十进制数字并做字符串运算，比原生 round 慢，但只有 Spark 方言会用到。在 TPC-DS 里我只核对了 q78 的输出列，其余查询有没有 DOUBLE 的 round 没有逐条检查，以 run-all 的耗时为准。
- **R-e digit_mode**:3.5 用 JDK17 的位数,4.2 用最短位数。对于 JDK-4511638 那一类值，两版 Spark 本来就不一致，本批的实测里没有这样的值(待实测 T6)。
- **R-f 解析期改动**:去掉三行拒绝之后，`Spark2SRFunctionCallTransformer.registeredNames()` 不再包含 ceil/ceiling/floor,但 `REWRITTEN_NAMES` 里有它们，对齐判定不受影响。`tools/spark-compat/golden/function_status.csv` 没有改，其中 bround 的处置仍然是原来的记录;`SparkFunctionDispositionTest` 不检查这一项。
- **R-h 补改:round(DECIMAL) 改道**:
  - TPC-DS q2 等用 `round(DECIMAL 表达式, 2)`,现在走 `spark_decimal_round`,不再是原生 round。值相同(都是 HALF_UP),类型相同(都是 `sparkRoundType`)。
  - 结果精度为 38 的调用(例如 DECIMAL 除法之后再 round)现在算作可能报错，会经过第 5 批的守卫和条件表达式的先整块、出错再惰性的求值，可能失去下推。run-all 要看 q2 的耗时和计划。
  - 改前建的 Spark 视图存的是 `CAST(round(...) AS T)`,重新分析时仍是原生 round,溢出时的行为和新建的视图不同，要重建。test/sql 里 `test_spark_b8_closure` 的 `round(v, 1)` 视图和物化视图会按新路径重新创建，值和类型都不变(9.7 节把它列进了回归)。
  - 物化视图改写：原来是原生 round,现在存的是钉住类型的 `spark_decimal_round`。按 round(v, 1) 改写匹配的已有物化视图，在重建之前可能不再匹配新查询。本批没有为它写测试，以 9.4 节的 wide 回归为准。
- **R-i 补改：未实测的格**:`round(i, null)`、`round(v, null)`、`bround(v, null)` 的返回类型(按 scale 0 推出);`ceil('abc', 1)` 在 ANSI 下的错误类;超出 INT 范围的常量 scale;4.2 消息里原值的文本格式(按 Spark 的 BigDecimal 文本拼，没有原文可比，测试只比对 38 位整数这一种)。
- **R-g** `cast('NaN' as double)` 等在 Spark 方言下，集群上应该得到 NaN(g14、g15)。这依赖第 3 批的字符串转换，本批没有改，部署后看 g15 即可确认。

## 7. 待决定(需要人或需求负责人)

- **Q1(9a 分组键)**:**需求负责人已同意**保留 H3(分组键检查)。原推荐：保留，与施工说明一致、偏保守;如果 TPC-DS 出现退化，就撤掉 H3 对应的代码，同时删掉 `testRaisingGroupingKeyIsNotPushedDown`。
- **Q2(9a P7 豁免)**:**需求负责人已同意**接受第 6 批的豁免(H2 有独立的撤改和测试)。
- **Q3(DECIMAL 38 位溢出)**:已按实测改(3.6)。答复：两版 Spark 在 LEGACY、ANSI 下都报错,3.5.2 报 DECIMAL_PRECISION_EXCEEDS_MAX_PRECISION,4.2.0 报 NUMERIC_VALUE_OUT_OF_RANGE.WITHOUT_SUGGESTION,ceil、round、bround 都一样。
- **Q4(未实测的输入)**:已按实测改(3.6)。答复:bround/round 的列 scale 报 NON_FOLDABLE_INPUT;NULL scale 返回 NULL;ceil 的字符串按 decimal(38,18) 参与,ceil(null, 1) 是 decimal(22,1) 的 NULL;floor(SMALLINT, -1) 是 decimal(6,0);DECIMAL256 保持报错;round(DOUBLE, 非常量) 也对齐到 NON_FOLDABLE_INPUT。
- **新的待决定**:无。需要确认的事实见 R-h(q2 的性能、物化视图改写)和 R-i(未实测的格)。

## 8. 待需求负责人实测(真 Spark 3.5.2 / 4.2.0,ANSI 关和开)

**T1–T7 已于 2026-11-20 补测完毕**(spark-expected.md 第 4 节),落到断言的位置见 4.3。下表保留原文备查。补改后仍没有实测的格见 R-i。如果要补，建议测这几条:`typeof(round(cast(1 as int), null))`、`typeof(bround(cast(1.25 as decimal(7,2)), null))`、`ceil('abc', 1)`(ANSI 开和关)、`round(cast(1.5 as decimal(38,1)), 2147483648)`。

| # | 语句 | 用途 |
|---|---|---|
| T1 | `select typeof(floor(f, 0)), typeof(bround(v, 0)), typeof(bround(i)) from t9` | 期望值文件里推断的 decimal(8,0),以及另外两个没有测类型的格(FE 测试没有断言这三个类型) |
| T2 | p4,以及 `select d.k, min(cast(f.s as int)) …`、`max(case when f.k > 0 then cast(f.s as int) else f.k end)`、`max(if(f.k > 0, cast(f.s as int), f.k))`(research 的 f、d 两张表) | test/sql 只放了 p1–p3;这几条现在只有 FE 计划测试 |
| T3 | `ceil(cast(99999999999999999999999999999999999999 as decimal(38,0)), -1)`、`round(cast(9.5 as decimal(1,0))...)` 这类会超出 38 位的情况 | Q3 |
| T4 | `bround(v, k)`、`bround(v, null)`、`round(d, null)`、`ceil('1.5', 1)`、`ceil(null, 1)`、`floor(cast(1 as smallint), -1)` 的值和类型 | Q4;SMALLINT 转 (5,0) 也是推断的 |
| T5 | `ceil(x, 2147483647)`、`round(d, -400)`、`bround(1.0E23d, -22)` | 极端 scale |
| T6 | 两版 Spark 的 `Double.toString` 不同的值，例如 `round(2.0E-3d, 3)`、`round(1.0E23d, -22)`,以及 JDK-4511638 列表里的值 | 确认 digit_mode 的选择 |
| T7 | Spark 4.2 下 ceil(x, s) 的列名(`select ceil(v, 1) from t9` 的表头) | `SparkOutputNaming` 没有改它 |

## 9. 实施者清单(第 9 批，构建名 h2fix;审计交付 4 之后的续跑版)

所有命令都在 dev03 上、工作树 `/home/app/workspaces/starrocks/sr-worktrees/port41` 的 `$PLAN` 目录下执行(`PLAN=handbook/plans/active/2026-11-12-spark42-alignment/drafts-p2`),只用固定入口。任何一步的结果和期望不符，就贴出原文并写 STOP。

**续跑说明**:
- 到 14:35 为止(progress-b9 的 N16 那一条),h1fix 已经跑过并部署：先红 H1–H19、9.3 绿、9.4 wide 两轮、9.5 checkstyle、9.6 部署，都已完成。9.7 停在 `test_spark_b9_rounding`,失败原因是 L9(第 10 节)。
- 审计交付 4 只加了 L9 的两处原生修复和它们的测试(H20、H21),没有改 Spark 方言的代码，所以 H1–H19 的先红结论仍然有效，不用重跑。
- 改了的文件:`TimeWatcher.java`、`StmtExecutor.java`,以及新增的 `TimeWatcherTest.java`、`StmtExecutorPlannerProfileTest.java`、`toggle-fixes-h.py`(加了 H20、H21)。

### 9.1 sync

```bash
./cycle/cycle.sh sync
./cycle/cycle.sh sync --check
# 期望:files 36(FE 主代码 13、FE 测试 8、BE 6、BE 测试 2、gensrc 1、toggle 6),SYNC OK
#   比上一轮多 4 个文件:TimeWatcher.java、StmtExecutor.java、TimeWatcherTest.java、StmtExecutorPlannerProfileTest.java
```

### 9.2 先红(只跑 L9 的两项)

```bash
./cycle/cycle.sh revert "TimeWatcherTest" H20
# 期望:RED,testReadWhileMergingDoesNotThrow 失败，消息形如 "a read failed while merging (round N): 
#   java.util.ConcurrentModificationException" 或 ArrayIndexOutOfBoundsException;通常 N 很小，用时远不到 2 秒
./cycle/cycle.sh revert "StmtExecutorPlannerProfileTest" H21
# 期望:RED,只有 testFailedPlannerProfileKeepsTheQueryError(expected 原报错，actual 是空字符串);
#   testPlannerProfileOfAFailedQueryIsBuilt 通过
```

H20 不红(round 数很大、跑满约 2 秒仍没有异常)时，贴出 round 数，然后 STOP:说明这台机器上撤改后没能复现竞争，要由审计调整用例。

### 9.3 fe-ut、be-ut(绿)

```bash
./cycle/cycle.sh fe-ut "TimeWatcherTest,StmtExecutorPlannerProfileTest,StmtExecutorTest,ConnectProcessorTest,SparkAggregatePushDownGuardTest,SparkRoundingFunctionTest,SparkPinnedReturnTypeViewTest,SparkDecimalFunctionAlignmentTest,SparkFunctionTest,SparkViewStoredTypeTest,SparkNativeDecimalAggregateTest,SparkDecimalSumRollupMvTest,SparkTPCDSPlanTest,SparkDialectHooksGateTest,SparkStatisticsEquivalentsTest,SparkFunctionDispositionTest,SparkFunctionAlignmentTest,SparkAnsiLazyEvaluationTest,SparkSplitPartRaisingTest,SparkAnsiReuseAcrossSessionsTest,SparkOutputColumnNameTest,SparkFunctionSemanticsTest,SparkAnsiArithmeticRewriteTest,SparkTypeofAggregateTest,AggregatePushDownTest,TPCDSPushAggTest" h2-green
# 期望：全部 0 失败;TimeWatcherTest 1/0(约 2 秒),StmtExecutorPlannerProfileTest 2/0;SparkAggregatePushDownGuardTest 6/0,SparkRoundingFunctionTest 14/0;SparkOutputColumnNameTest、
#   SparkPinnedReturnTypeViewTest 照常通过(两者都加了断言)
./cycle/cycle.sh be-ut "SparkRoundingTest.*:SparkSelectiveEvalTest.*:SparkSplitPartTest.*:SparkAnsiMathTest.*:SparkAnsiArithmeticTest.*:SparkCeilFloorTest.*:VecMathFunctionsTest.SparkLogAndCeilFloor" h2-be
# 期望:0 FAILED;SparkRoundingTest 13 例通过;SparkSelectiveEvalTest.raisingFunctionListsAreConsistent 通过
#   (审计交付 4 没有改 BE。如果 h1fix 的 be-ut 结果和 BE 源码的 sha 都没变，这一步可以跳过，在 progress 里写明)
```

### 9.4 wide

```bash
# 审计交付 4 之后只重跑一次 wide(两轮合在一起;多了 L9 两个原生文件所在的包 qe、common/profile)
./cycle/cycle.sh fe-ut "**/connector/parser/spark/**/*Test,**/sql/analyzer/**/*Test,**/sql/plan/*Test,**/sql/optimizer/rule/tree/**/*Test,**/sql/optimizer/statistics/**/*Test,**/sql/optimizer/rule/transformation/materialization/**/*Test,**/qe/*Test,**/common/profile/*Test" h2-wide
# 期望：都是 0 失败。下推相关的原生计划用例(AggregatePushDownTest、TPCDSPushAggTest、PushDownAggregationWithMVTest)不应有任何变化;
#   如果有，说明钩子误伤了原生语句，贴出计划差异后停下。Spark 方言里含 round(DECIMAL) 的计划断言如果失败
#   (round( 变成 spark_decimal_round(),是 R-h 的改道，贴出用例名和差异后停下，由需求负责人决定
```

### 9.5 checkstyle

```bash
./cycle/cycle.sh checkstyle
# 期望:0 violations
```

### 9.6 构建、待部署确认、部署

```bash
./cycle/cycle.sh build h2fix
# 期望：打印三个 sha 前缀;fe-core-4.1.jar 与 h1fix 不同(L9),starrocks_be 与 h1fix 相同(审计交付 4 没有改 BE),
#   fe-grammar-spark-4.1.jar 与 h1fix 相同
# 在 progress-b9.md 写"待部署确认 h2fix",notes 里出现"同意部署 h2fix"之后:
./cycle/cycle.sh deploy h2fix
./cycle/cycle.sh status
# 期望：集群上 fe-core 和 be 的 sha 与 stage/h2fix 一致,FE 进程的启动时间晚于制品;贴出 sha 和 PROC 两行
```

### 9.7 test/sql

test/sql 不在同步范围内，在 dev03 本机用最新的 T/R 跑(补改后 R 的 sha1:agg_pushdown `bb8331cf0ad4`,rounding `838a52e79042`)。

```bash
./cycle/cycle.sh sql sql/test_spark_b9_agg_pushdown
./cycle/cycle.sh sql sql/test_spark_b9_rounding
./cycle/cycle.sh sql sql/test_spark_b8_closure
./cycle/cycle.sh sql sql/test_spark_b7_fixes
./cycle/cycle.sh sql sql/test_spark_decimal_sum_avg
./cycle/cycle.sh sql sql/test_spark_ansi_view_freeze
# 期望：都是 Ran 1,OK
```

六个用例都从头跑(包括已经通过的 `test_spark_b9_agg_pushdown`)。L9 修好之后，任何一句都不应该再出现 `Unknown error` 或 `Index N out of bounds for length N`;只要出现一次就 STOP,并贴出 fe.log 里相应查询的 `Building its planner profile failed as well` 告警(说明 B 兜住了，但 A 没有生效)或其他异常栈。

失败时，附上 `cycle-<用例>.log` 的差异块，然后停下。常见情况:

- b9_agg_pushdown 报 `CAST_INVALID_INPUT`:钩子没有生效，先查 fe-core 的 sha;
- g15 出现 None:`cast('NaN' as double)` 在集群上变成了 NULL(风险 R-g);
- 浮点列的文本不同(g3、g4、t18–t20):贴出实际行;
- g13 在 ANSI 下没有报错;
- t6、t8、t9 没有报错或错误类不对:先查 be 的 sha,再贴出报错原文;
- t11 报的是 NON_FOLDABLE_ARGUMENT:先查 fe-core 的 sha;
- test_spark_b8_closure 的 e5(round(v, 1))值或类型变了：属于 R-h,贴出差异后停下。

### 9.8 harness 四组

固定入口 `hpd.sh harness`(四组全量)。期望：没有 `Unknown error`;与第 8 批的基线相比，新增的不一致为 0。round(DOUBLE) 相关的探针应该减少不一致，不会增加。含 round(x, 列) 的探针现在应报 NON_FOLDABLE_INPUT,与 Spark 一致;含 DECIMAL 38 位溢出的探针应报版本对应的错误类。如果有新增的不一致，逐条贴出。

### 9.9 TPC-DS

用 `tpcds/run-all.sh` 跑 run6,配置由需求负责人改成 h2fix:v2 的三种模式与真 Spark 对比。期望:q 级不一致仍为 0,Spark 方言的耗时与 run5(1.045 倍)相比没有退化。单独看三处:q78 的 round(double) 结果列;q2 的 round(DECIMAL) 改走 `spark_decimal_round` 后的耗时(R-h);ANSI 下 q4、q11 的 AGGREGATE 数量应与 run5 相同(P7 豁免)。

### 9.10 拆分提交(不 push)

1. `[BugFix] Keep a Spark aggregate whose argument can raise above the join in the aggregate push down`
   - 内容:`PushDownAggregateCollector.java`、`SparkDialectHooks.java`、`SparkAggregatePushDownGuard.java`、`SparkAggregatePushDownGuardTest.java`、`test/sql/test_spark_b9_agg_pushdown`,以及 `SparkRaisingFunctions.java` 里 `raisesByItself(ScalarOperator)` 的拆分。
   - 正文：原生聚合下推会把 max/min/sum 等的参数放到 join 之下，对 join 过滤掉的行求值，导致 Spark ANSI 下 `max(cast(s as int))` 报错。现在参数或分组键里有可报错的 Spark 函数时，不再下推;第 6 批已证明不会报错的 DECIMAL 形状照常下推。原生语句的计划不变。
2. `[Feature] Support bround and ceil/floor with a scale, and round a Spark DOUBLE by its decimal form`
   - 内容:其余 FE 主代码(Rewriter、FunctionNames、PinnedReturnTypes、MathAggFunctions、FunctionCatalog、StatisticsEquivalents、OutputNaming)、BE 6 个文件、`spark_functions.py`、BE 两个测试文件，以及 FE 测试 `SparkRoundingFunctionTest`、`SparkPinnedReturnTypeViewTest`、`SparkDecimalFunctionAlignmentTest`、`SparkFunctionTest`、`SparkOutputColumnNameTest`,加上 `test/sql/test_spark_b9_rounding`,以及 `SparkRaisingFunctions.java` 里 `spark_decimal_round` 的清单项与 `decimalRoundCannotRaise`。
   - 正文：新增 BE 舍入内核(HALF_UP、HALF_EVEN、CEILING、FLOOR),FE 把 bround、ceil/floor(x, s)、round(DECIMAL) 映射过去，结果类型与 Spark RoundBase 相同，存储定义里钉住类型;超出 38 位时按 Spark 版本报错;round/bround 的非常量 scale 报 NON_FOLDABLE_INPUT,NULL scale 返回 NULL;round(DOUBLE/FLOAT) 改为按 Double.toString 的十进制表示舍入(round(0.285d, 2) 得 0.29)。
3. `[Doc] Document bround, ceil/floor with a scale and the decimal rounding of round in the Spark dialect`:只含 docs/en。
4. `[BugFix] Fix the TimeWatcher race that hides the error of a failed query`
   - 内容：只含 `fe/fe-core/src/main/java/com/starrocks/common/profile/TimeWatcher.java`、`fe/fe-core/src/main/java/com/starrocks/qe/StmtExecutor.java`、`fe/fe-core/src/test/java/com/starrocks/common/profile/TimeWatcherTest.java`、`fe/fe-core/src/test/java/com/starrocks/qe/StmtExecutorPlannerProfileTest.java`。
   - 正文:query-deploy 线程把 fork 出来的 DeployScanRanges timer 合并回 TimeWatcher 的同时，失败查询的错误分支在读同一个 TimeWatcher 生成 planner profile。读方法没有加锁，会抛 ConcurrentModificationException 或 ArrayIndexOutOfBoundsException,这个异常从 finally 里抛出，盖掉了原来的报错，客户端看到的是 "Unknown error" 或 "Index N out of bounds"。修法是给 TimeWatcher 的读方法加锁，并且让生成 planner profile 时出的错只记日志、不覆盖查询原来的报错。
   - 与 Spark 方言无关，可以单独提交，提交顺序不限。
5. 审计材料(`toggle-fixes-h.py`、`cycle.sh`、`b9/gen_b9.py`、本报告)怎么处理，由需求负责人决定。

**拆分变化**:补改后 `SparkRaisingFunctions.java` 两个提交都要改(第 1 个拆 `raisesByItself`,第 2 个加清单项)。要么用 `git add -p` 按块拆，要么把这个文件整体放进第 2 个提交，并把第 1 个提交排在第 2 个之后。推荐后者：第 2 个提交在前，第 1 个在后，两个提交各自都能编译。`SparkDialectHooks.java` 仍然只在第 1 个提交里。

## 10. L9:报错偶发丢失(审计交付 4,人定"改原生两处")

### 10.1 根因

根因由诊断代理用代码和日志查实，见 notes-b9 的 N15、N16,以及 `batch9-l2-l5.md` 第 5 节。

- **读方**:查询失败后,`StmtExecutor` 在 finally 的错误分支(`context.getState().isError()`)里调用 `Tracers.toRuntimeProfile(plannerProfile)`,经 `TracerImpl.buildTimers` 读到 `TimeWatcher.getAllTimerWithOrder()`。这个方法和 `getTimer()` 原来都没有加锁。
- **写方**:`query-deploy` 线程上的 `AllAtOnceExecutionSchedule.DeployScanRangesTask` 结束时执行 `ownerTracers.mergeFrom(forkedTracers)`,往同一个 TimeWatcher 里新增 `DeployScanRanges` timer。写方 `scope` 和 `mergeFrom` 都是 synchronized 的。
- 读和写同时发生时，读方抛出 `ConcurrentModificationException`(消息为 null)或 `ArrayIndexOutOfBoundsException`。实施者在 14:25 看到的 `Index 29 out of bounds for length 29`,就是 29 个 timer 变成 30 个的那一刻。
- 这个异常从 finally 里抛出，盖住了 BE 的报错。外层 `catch (Throwable e)` 用它的消息设置查询状态，消息为 null 时 `MysqlErrPacket` 补成 `Unknown error`。
- 这是上游原生代码的竞争，与 Spark 方言无关。第 9 批的 test/sql 报错语句多(每条约 15% 丢失),所以才暴露出来。

### 10.2 修法(两处原生改动)

- **A,`TimeWatcher`**:`getTimer()`、`getAllTimerWithOrder()` 加 `synchronized`,和写方用同一把锁。
  - 查过这个类里其他读 `scopedTimers` 的地方：`scope`、`mergeFrom` 本来就是 synchronized 的。
  - `mergeFrom` 读的是参数 `other` 的表，没有拿 `other` 的锁。但 `other` 是 fork 出来的 TimeWatcher,它的写入和合并都在同一个 deploy 线程上先后发生(`DeployScanRangesTask.run`),没有并发。如果再加 `other` 的锁，就要同时持有两把锁，反而有死锁的风险，所以不改。
  - `fork` 读的是 `levels`,不是 `scopedTimers`,不在本题范围。
- **B,`StmtExecutor`**:错误分支里的那几行(建 `RuntimeProfile`、`Tracers.toRuntimeProfile`、`LOG.warn`)原样搬进新的包内静态方法 `logPlannerProfileOfFailedQuery(ConnectContext)`,外面包一层 `try { ... } catch (Exception e) { LOG.warn(..., e); }`。调用点只剩这一句。即使 A 之外还有别的原因让 profile 生成失败，查询原来的报错也不会被盖住。
- **为什么改原生(5a 规则的例外)**:隔离规则要求原生文件只加一行钩子。这两处修的是原生代码自身的竞争，没有 Spark 语义，放进 Spark 包也修不了，绕开它又会让 Spark 方言的报错继续偶发丢失。人在选择题里选了"改原生两处",并要求单独放一个 [BugFix] 提交(9.10 第 4 条)。原生方言的行为只在这一点上变化：失败查询的报错不再偶发变成 `Unknown error`。

### 10.3 测试(先红后绿)

- **`TimeWatcherTest#testReadWhileMergingDoesNotThrow`**(新文件 `fe/fe-core/src/test/java/com/starrocks/common/profile/TimeWatcherTest.java`):
  - 每一轮新建一个 TimeWatcher。写线程 fork 出新 watcher,在里面 scope 一个新名字的 timer,再 `mergeFrom` 回去，一轮 2000 次;每个新名字都会改变底层表的结构。读线程在写线程结束前不停调用 `getAllTimerWithOrder()` 和 `getTimer()`。两个线程用 CountDownLatch 同时起跑。
  - 轮次一直重复，直到某次读抛出异常，或累计满 2 秒为止。每轮结束后核对 timer 数等于 2000;线程 30 秒还没结束也算失败。
  - **为什么撤掉 A 之后基本必红**:每一轮都有几毫秒在一边迭代、一边做结构修改。`HashBasedTable` 底层是 LinkedHashMap,迭代时检测到修改就抛 `ConcurrentModificationException`;正在 collect 的数组被别的线程撑大时，抛的是越界异常。2 秒里有上百轮，按代码推断，头几轮就会失败。万一没红,9.2 已写明要 STOP。
  - **运行时长**:绿态跑满约 2 秒;红态一般远不到 1 秒。
- **`StmtExecutorPlannerProfileTest`**(新文件，在 `qe` 包):
  - `testFailedPlannerProfileKeepsTheQueryError`:用 JMockit `MockUp<Tracers>`(仓库里 `ConnectProcessorTest` 的写法)让 `toRuntimeProfile` 抛出不带消息的 `ConcurrentModificationException`。查询状态里先放好原报错，调用 `StmtExecutor.logPlannerProfileOfFailedQuery`,外面再按 `execute` 外层 `catch (Throwable e)` 的做法用异常消息设置报错。断言报错消息仍是原来的。撤掉 B(H21 只捕获 `IllegalStateException`)后，消息会变成空字符串，用例变红。
  - `testPlannerProfileOfAFailedQueryIsBuilt`:能正常读取时不抛异常，报错不变。
  - **为什么不在 `execute` 这一层测**:错误分支在查询执行的 finally 里，要走到那里需要一个已部署、且 coordinator 失败的计划，现有的 `StmtExecutorTest` 没有这样的搭建。调用点只剩那一句，所以测抽出来的方法就覆盖了这段逻辑。这是简报允许的退路。
- **集群上的验证**:9.7 和 9.8 不再出现 `Unknown error` 或 `Index N out of bounds`。

### 10.4 撤改与自测

- H20:两个读方法去掉 `synchronized`(注释成 `/* REVERTED synchronized */`)。
- H21:`catch (Exception e)` 改成 `catch (IllegalStateException e)`,这样 CME 会漏出去。
- 本机自测：整体撤改(A、C、E、F、G、H)两次、恢复两次,H1–H21 逐项各撤两次、恢复两次。全部撤改时有 27 个文件含 REVERTED;恢复后本批 40 个改动文件的 sha1 一致，没有 REVERTED 残留。两项撤改后的代码都能编译:H20 只是删掉一个修饰符,H21 换成一个非受检的异常类型。
- 改动文件的 sha1 前 12 位：
  - `TimeWatcher.java` `daa5f9689690`
  - `StmtExecutor.java` `eaeda4a0af7f`
  - `TimeWatcherTest.java` `a1328b055912`
  - `StmtExecutorPlannerProfileTest.java` `276b5b87b278`
  - `toggle-fixes-h.py` `c16563e772eb`
