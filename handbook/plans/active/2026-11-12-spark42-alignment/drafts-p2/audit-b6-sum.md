# 第 6 批审计报告:DECIMAL sum/avg 按精度回到原生聚合(方案③)

审计代理 2026-11-19(第 3 版：第 2 版按 P1–P6 的答复加了 P4 守卫;第 3 版按 P7、P8 的答复给守卫加收紧的豁免，并按 hpdev 8.3 绿跑的 3 条失败修了视图断言、q4/q11 的 CTE 统计(1.4 节)和 `SparkDistinctAggregationTest`)。基线：工作树 `port41`,分支 `feature/spark-sql-dialect-4.1`,HEAD `d13e8b7f9be`(hpdev 上部署的 c5fix)。改动都留在工作树，没有提交，没有编译、没有跑单测(按分工由实施者在 hpdev 上跑)。施工说明见 `batch6-sum.md`,方案见 `sum-pushdown/options.md`,期望值见 `sum-pushdown/spark-expected.md`。

## 结论先行

| 规则 | 结论 | 说明 |
|---|---|---|
| R1 DECIMAL sum,p ≤ 28 | 已实现 | 分析期把已改名的 `spark_sum(v, mode)` 换成 `spark_decimal_check(CAST(sum(v) AS DECIMAL128(p+10,s)), sum(v), sum(v), mode)`;LEGACY、ANSI、`try_sum`、窗口都覆盖 |
| R2 DECIMAL avg,p ≤ 28 | 已实现 | `spark_decimal_divide(<R1 的已检查 sum>, CAST(count(v) AS DECIMAL128(19,0)), mode)`,类型 `DECIMAL(p+4, s+4)`;只除一次、HALF_UP,和 `spark_avg` 逐位相同(第 3 节) |
| R1/R2 的 DISTINCT 形式 | **保留 `spark_sum`/`spark_avg`**(P2,已接受) | 原生聚合没有 Spark 方言标记，会让 `SparkDistinctAggChecker` 漏检另一个 DISTINCT 调用 |
| 可能报错的参数(P4 守卫) | **保留 `spark_sum`/`spark_avg`**(需求负责人要求) | 参数里任一节点被 `SparkRaisingFunctions.raisesByItself` 认定会报错就不改写(ANSI 的 eval_mode 函数、任何模式都报错的函数，P8 保持);**豁免两种可证明不报错的形状**(P7 (b)):结果类型无需截断的 `+ - *`,以及除数为非零常量且结果类型无需截断的 `/`。q4、q11 的 ANSI 参数正是这两种，按设计两种模式都下推(1.3 节;由 8.3 单测与 8.5 集群计划确认) |
| R3 其余情况 | 不变 | p > 28、DECIMAL256、整数 ANSI/TRY sum、浮点、ANSI 字符串参数、PIVOT 都走原路径 |
| R4 视图与物化视图 | 视图已实现;物化视图见 R-11 | 新建视图存的是原生形式(Spark 会话里的 `CREATE MATERIALIZED VIEW` 实际由 StarRocks 解析器解析，是原生物化视图，avg 是原生 avg,既有行为，见 R-11);重新分析时 avg 的除法由参数类型定型(`SparkDecimalFunctions` 新分支),类型不变 |
| R5 文档 | 已补 | `docs/en/sql-reference/Spark_sql_dialect.md` 的 "Functions with Spark values" |
| 末尾检查的报错 | 复用 `spark_decimal_check` | ANSI 报 `[NUMERIC_VALUE_OUT_OF_RANGE]`,与现在 `spark_sum` 的错误类相同;文本只在单组超过 10^10 行时不同(P1,已接受) |
| 原生优化器文件 | **0 行改动** | 只改 Spark 方言文件;`ExpressionAnalyzer` 里已有的 `SparkDialectHooks.afterVisit` 钩子不动 |
| BE | 0 行改动 | 复用已有的 `spark_decimal_check`、`spark_decimal_divide` |

## 1. 改动清单

| 文件 | 改动 |
|---|---|
| `fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/function/SparkNativeDecimalAggregates.java`(新) | R1/R2 的改写：`rewriteAggregate`(普通聚合)、`rewriteAnalytic`(窗口);判定 `shapeOf`(名字是 `spark_sum`/`spark_avg`、已解析、参数是 DECIMAL32/64/128 且 p ≤ 28、第二个参数是 eval_mode 常量、参数里没有子查询、**参数里没有可能报错的 Spark 函数**(P4 守卫 `mayRaise`:逐节点调 `SparkRaisingFunctions.raisesByItself`,`provablyCannotRaise` 认定的两种形状豁免，其子节点照常检查));`isCountDivisor`、`averageType` 供类型分支用 |
| `fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/SparkRaisingFunctions.java` | 纯重构：`containsRaisingFunction` 的单节点判定原样拆成 `public static raisesByItself(Expr)`,`containsRaisingFunction` 改为"本节点或任一子节点 `raisesByItself`",结果与原来逐条相同。**全局判定不变**(P7 第 4 条),豁免只在本批守卫里 |
| `fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/function/SparkFunctionRewriter.java` | `decimalArithmeticExact` 由 private 改为包内可见(加一句注释),守卫用它算 Spark 的精确类型;逻辑不变 |
| `fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/SparkDialectHooks.java` | `afterVisit`:FunctionCallExpr 分支在 abs 折叠之后调 `rewriteAggregate`;新增 AnalyticExpr 分支调 `rewriteAnalytic`。`isSparkExpr` 闸门加一项：窗口函数的调用是 Spark 调用的 AnalyticExpr(AnalyticExpr 本身没有方言上下文)。原生和 Trino 语句不会命中(`SparkDialectHooksGateTest` 的断言不受影响) |
| `fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/SparkDecimalFunctions.java` | `rectifyFunction` 新分支：没有钉住返回类型的 `spark_decimal_divide(DECIMAL(P,S), DECIMAL128(19,0), mode)` 定型为 `DECIMAL128(P-6, S+4)`,即 Spark avg 的 `DECIMAL(p+4, s+4)`(P = p+10)。只在没钉类型时走到(钉了类型的走 `resolvePinned`,不进 `rectifyFunction`) |
| `docs/en/sql-reference/Spark_sql_dialect.md` | R5,两条 bullet(见第 6 节) |
| `fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/plan/SparkStatisticsEquivalents.java` | 1.4 节:`spark_decimal_check` 的第一个参数是"列到同 scale DECIMAL 的 CAST"时，统计取该列(`checkedValue`);其他第一个参数不变。只在 Spark 方言的 `spark_*` 名字上生效，原生计划不变 |
| 测试(都在 `fe/fe-core/src/test/java/com/starrocks/connector/parser/spark/`) | 新:`SparkNativeDecimalAggregateTest`、`SparkDecimalSumRollupMvTest`;加用例:`SparkTPCDSPlanTest`(q4/q11/q59/q24b;第 3 版起比较 `MultiCastDataSinks` 个数，并打印两边的 AGGREGATE 节点)、`SparkStatisticsEquivalentsTest`(`testCheckedSumHasTheStatisticsOfTheSumColumn`);改断言:`SparkDecimalFunctionAlignmentTest`、`SparkAnsiArithmeticRewriteTest`、`SparkTryFunctionVersionTest`、`SparkFunctionSemanticsTest`、`SparkDistinctAggregationTest`(`testPlainAggregateIsUnchanged`)(第 4 节) |
| `test/sql/test_spark_decimal_sum_avg/{T,R}/test_spark_decimal_sum_avg`(新) | 第 4.3 节 |
| `$D/plan-audit/toggle-fixes-e.py`(新) | 撤改脚本：E1 = `afterVisit` 的两处调用;E2 = P4 守卫(条件换成 `false`);E3 = P7 豁免(`exempt` 换成 `false`);E4 = 1.4 节的统计(`checkedValue(args.get(0))` 换回 `args.get(0)`);E5 = 1.4 节第二轮的参数加宽(两处 `aggregateArgument(...)` 换回 `call.getChild(0)`) |
| `$D/cycle/cycle.sh` | `revert` 的 off/on 加调 `toggle-fixes-e.py`(off 时最后撤，on 时最先恢复);`PREFIXES` 的正则改为 `toggle-fixes(-[ce])?\.py`;`revert` 加可选第二参数 `"E2"` 等，给了就只撤 `toggle-fixes-e.py` 的这些项、不动 A/C 轮(用来单独证明守卫);帮助行同步 |

`$D` = `handbook/plans/active/2026-11-12-spark42-alignment/drafts-p2`。docs/zh、docs/ja 没动(工作树里它们原本就有未提交的改动，不是本批的)。

### 1.1 为什么在 `afterVisit` 做，而不是在解析期或 `rewriteInPlace`

- `rewriteInPlace` 只能原地改名、换参数，不能换根节点;R1/R2 需要在聚合外面包一层检查和类型转换。
- 解析期不知道参数类型(要看 p ≤ 28)。
- `afterVisit` 是已有的"需要换根节点"的钩子(结构体下标、abs 折叠都在这里),在 `bottomUpAnalyze` 里调用，替换结果由父节点 `setChild` 接上;`SelectAnalyzer` 的 select 项、HAVING、ORDER BY 都用返回值。
- 顺序：`rewriteInPlace` 照旧把 `sum` 改名为 `spark_sum`(这一步不动),`afterVisit` 再把 p ≤ 28 的 `spark_sum`/`spark_avg` 换成原生形式。好处有两个:
  1. PIVOT(`QueryAnalyzer.visitPivotRelation`)丢弃分析的返回值、只看原节点，于是自然保留 `spark_sum`,`pivotArguments` 照旧带上 eval_mode,结果类型不变(`SparkQueryExtTest.testSparkPivotKeepsTheArgumentsAfterTheMeasure` 不用改);
  2. 撤改只需去掉 `afterVisit` 里的两个调用。
- 新建的 `sum`/`count`/`spark_decimal_check`/`spark_decimal_divide`/`CAST` 都**不带** Spark 方言上下文：`SelectAnalyzer.analyzeAggregations`、ORDER BY 会对收集到的聚合再分析一次，带了上下文的 `sum` 会被 `rewriteSum` 再次改名为 `spark_sum`。不带上下文，再分析就是普通的原生分析，不会重复包装。
- 窗口：`visitAnalyticExpr` 直接 `visit(fnCall)`,窗口函数本身不经过 `bottomUpAnalyze`,所以替换挂在 AnalyticExpr 上;新窗口用原窗口的分区、排序(克隆)和 frame(`AnalyticWindow.clone`),avg 的 sum 和 count 在同一个窗口上，原生规划会把它们放进同一个 ANALYTIC 节点。
- 两个 CAST 都是显式的(`setImplicit(false)`):隐式 CAST 不写进视图/物化视图的 SQL(`AST2StringVisitor.visitCastExpr`),而这里的 CAST 承载 Spark 类型。

### 1.2 视图、物化视图(R4)与 `SparkDecimalFunctions` 新分支的理由

视图存的是分析后的 SQL(`AstToSQLBuilder`,`printActualSelectItem`),读取时按 StarRocks 语法重新解析分析(`SparkTypeCoercionResultTypeTest` 注释里有出处)。所以：

- 已建视图/物化视图里存的是 `spark_sum(v, 0)`,保持原定义(R4 第二条)。施工说明 R4 第一条"视图会自然走新路径"与代码不符：旧视图不会变，新建的才是新形式;两条路径结果相同，不影响结论。
- 新建视图的 sum 形式 `spark_decimal_check(CAST(sum(v) AS DECIMAL128(17,2)), sum(v), sum(v), 0)` 重新分析时，类型来自显式 CAST(已有的 `spark_decimal_check` 分支取第一个参数的类型),没有问题。
- avg 需要的除法类型 `DECIMAL(p+4, s+4)` 不是 Spark 除法的类型规则，必须钉住;但**钉住的返回类型不会写进视图 SQL**。我在 hpdev 上实测了不钉类型的 `spark_decimal_divide`(只读查询,c5fix 集群):

  ```
  select typeof(spark_decimal_divide(cast(1.00 as decimal128(17,2)), cast(3 as decimal128(19,0)), 0)) ...
  ERROR 1064 (HY000) at line 2: Resolved function spark_decimal_divide has wildcard decimal as argument type
  ```

  所以加了 `SparkDecimalFunctions.rectifyFunction` 的分支：第二个参数正好是 `DECIMAL128(19,0)` 的 `spark_decimal_divide` 按 avg 定型。首次分析也不钉类型，和视图重新分析走同一条定型路径。`DECIMAL128(19,0)` 是 avg 专用的显式 CAST:Spark 方言的 DECIMAL 除法把 BIGINT 提升为 `DECIMAL(20,0)`,而且提升是隐式 CAST,不存进视图，所以普通除法表达式不会产生它(唯一的撞车是用户自己写 `x / cast(count(..) as decimal(19,0))` 并存进视图，那种视图现在本来就报上面的错)。
- 这个实测同时说明一个**既有缺陷**:Spark 方言视图里的任何 DECIMAL 除法(`spark_decimal_divide`,还有钉类型的 `spark_cast_integral` 等)重新分析时都会丢掉钉住的类型。不在本批范围，见第 5 节 R-5 和待决定 P3。

物化视图：

- 在原生方言建的聚合物化视图(`sum(v)`、`count(v)`)现在能被 Spark 方言查询 rollup 命中(`SparkDecimalSumRollupMvTest`,test/sql 的 `print_hit_materialized_view`)。
- ~~在 Spark 方言建的物化视图，输出列是检查表达式~~(第 3 版更正):Spark 语法里没有 `CREATE MATERIALIZED VIEW`,Spark 会话里的这条语句会降级给 StarRocks 解析器(`DialectDowngradePolicy`),建出来的是原生物化视图，定义里是原生 `sum`/`avg`,不经过本批的改写。见第 5 节 R-11。

### 1.3 P4 守卫(第 2 版新增)与 P7 豁免(第 3 版新增)

需求负责人的要求：除"单组超过 10^10 行"外不引入行为差异;而下推会把参数的投影移到 join 之下，对 join 过滤掉的行求值，参数里有会报错的函数时就会多报错。实现:`shapeOf` 在参数满足 `SparkRaisingFunctions.containsRaisingFunction(value)` 时返回 null,保留 `spark_sum`/`spark_avg`(它们不在下推白名单里)。复用的就是条件求值(5a 隔离)用的判定：

- eval_mode 函数(`spark_decimal_check`、`spark_decimal_divide`、`spark_cast_decimal`、`spark_string_to_decimal`、`spark_int_divide` 等)只有最后一个参数是 ANSI(1)时才算;
- 永远报错的函数(`spark_string_to_*_ansi`、按行算 part 的 `spark_split_part`)和 ANSI 下标访问(`CollectionElementExpr`)任何模式都算;
- 能折叠成值的常量转换不算(`SparkConstantFolding.neverRaises`)。

模式不是看会话，而是看参数本身带的 eval_mode:ANSI 会话里的 `try_sum(a - b)`,里面的减法是 ANSI 的，守卫生效;LEGACY 会话里的 `try_sum(a / b)` 不生效。

与答复的一处出入(请确认，见 P8):答复说"LEGACY 模式不用这个守卫"。按上面的判定,LEGACY 下只有"永远报错"的函数会触发守卫(例如 `sum(cast(split_part(s, ',', n) as decimal(7,2)))`,`n` 按行为 0 时 LEGACY 也报 INVALID_INDEX_OF_ZERO),这类参数下推后同样会多报错，所以我没有按模式关掉守卫。只看 eval_mode 函数的话，守卫在 LEGACY 下本来就不触发。

P8 的答复是保持现状(任何模式都报错的函数在 LEGACY 下照样守卫)。

**第 3 版：豁免(P7 (b),收紧版)。** 实现为 `SparkNativeDecimalAggregates.mayRaise`:逐节点递归，节点是 `provablyCannotRaise` 认定的形状时本节点不算，否则问 `SparkRaisingFunctions.raisesByItself`;**无论本节点是否豁免，子节点都照常检查**,所以操作数里有其他可能报错的函数(如 `v / k + v` 里的 `v / k`)仍然守卫。豁免的形状只有两种，都按 `SparkFunctionRewriter.rewriteDecimalArithmetic` 产出的结构严格匹配:

| 形状 | 匹配条件 | 不豁免的情况 |
|---|---|---|
| (A) `spark_decimal_check(CAST(<原生 + - *> AS DECIMAL128(P,S)), l, r, mode)`,即重写的第一种形状 | 第 1 个参数去掉 CAST 后是 `ADD`/`SUBTRACT`/`MULTIPLY` 的 `ArithmeticExpr`;按 l、r 的类型(两个操作数的 Spark 类型)用 `decimalArithmeticExact` 算出的精确精度 ≤ 38,且等于调用的结果类型 (P,S) | 需要截断(精确精度 > 38)的 `+ - *` 走第二种形状 `spark_decimal_add/subtract/multiply`,名字就不匹配，一律守卫;其他 eval_mode 函数一律守卫 |
| (B) `spark_decimal_divide(l, <常量>, mode)` | 除数去掉 CAST 链后是 `IntLiteral` 或 `DecimalLiteral`,值非零，且链上每个 CAST 的目标 DECIMAL 都能精确装下这个值;并且 `decimalArithmeticExact(DIVIDE)` 的精确精度 ≤ 38、等于结果类型 | 除数是列或表达式、常量为 0、结果类型需要截断(如 `DECIMAL(38,10) / 2` 要 40 位),缺一条就守卫 |

每种形状"为什么不可能报错"(记 l 的类型 (p1,s1)、整数位 i1 = p1−s1,r 的类型 (p2,s2)、i2 = p2−s2;操作数本身已在各自类型范围内，否则它在更早的节点已是 NULL 或已报错，那一节点由递归检查):

- (A) 加减:|l ± r| ≤ (10^i1 − 10^−s1) + (10^i2 − 10^−s2) < 2·10^max(i1,i2) ≤ 10^(max(i1,i2)+1),小数位 max(s1,s2) 精确无舍入，所以精确结果装得进 Spark 结果类型 (max(i1,i2)+max(s1,s2)+1, max(s1,s2))。乘法:|l·r| < 10^(i1+i2),小数位 s1+s2 精确，结果类型 (p1+p2+1, s1+s2) 的整数位 p1+p2+1−s1−s2 > i1+i2。原生计算：两个操作数 CAST 到同精度同小数位的 DECIMAL128,无损;原生加减把小数位对齐到 max(s1,s2),乘法的未缩放积 < 10^(p1+p2) ≤ 10^37,都在 int128(约 1.7·10^38)以内，不回绕;原生结果的小数位与 Spark 结果相同，外层 CAST 只改精度、值装得下。于是 `spark_decimal_check` 看到的值一定在 (P,S) 范围内;它只在越界时报 `NUMERIC_VALUE_OUT_OF_RANGE`(ANSI)或给 NULL,这里两者都不会发生;最外层 CAST 回同一 (P,S) 的 DECIMAL32/64 也不变值。
- (B) 常量非零，排除 `DIVIDE_BY_ZERO`;CAST 链精确保值，常量不会变成 NULL 或别的值。|r| ≥ 10^−s2(非零且小数位 ≤ s2),|l| ≤ 10^i1 − 10^−s1,所以 |l / r| ≤ (10^i1 − 10^−s1)·10^s2 = 10^(i1+s2) − 10^(s2−s1)。后端在 256 位里算精确商，只在结果小数位 S = max(6, s1+p2+1) 处 HALF_UP 一次，舍入最多加 0.5·10^−S;因为 S ≥ s1+1 > s1−s2,0.5·10^−S < 10^(s2−s1),舍入后仍 < 10^(i1+s2),而结果类型的整数位正是 P−S = i1+s2,所以装得下，不会报 `NUMERIC_VALUE_OUT_OF_RANGE`。

q4 的 ANSI 参数(c5fix 上 `explain verbose` 取证)是 `spark_decimal_divide(cast(cast(spark_decimal_check([DECIMAL128(9,2)] + [DECIMAL128(7,2)], …, 1) AS DECIMAL64(10,2)) AS DECIMAL128(10,2)), 2, 1)`:里层 (9,2)+(7,2) 精确类型 (10,2),是 (A);外层 (10,2) / 2,常量 2 的 Spark 类型是 DECIMAL(1,0)(`decimalOperandType` 按位数),精确类型 scale = max(6, 2+1+1) = 6、precision = 8+0+6 = 14,即 (14,6),无需截断，是 (B);再往里的 `a - b - c` 同为 (A)。q11 的参数 `cast(spark_decimal_check(a - b, a, b, 1) AS DECIMAL32(8,2))` 是 (A)。因此按设计 q4、q11 的 ANSI 也走原生 sum、可下推，`SparkTPCDSPlanTest` 已改回两种模式与原生同形。本机不能编译和跑单测，这一点由实施者的 8.3(单测)和 8.5(集群计划)确认;若 ANSI 仍保留 `spark_sum`,照实报出挡住的表达式，不放宽条件(8.3 有说明)。

q59(`CASE WHEN ... THEN ss_sales_price ELSE NULL END`)、q24a/q24b、q1、q6 的参数是列或 CASE,两种模式都走原生。我在 c5fix 集群上用 `explain verbose` 核对过 ANSI q59(参数是 `case` 列)、ANSI q11 与 q4(上面的原文)。

### 1.4 q4、q11 在强制下推时 AGGREGATE 翻倍(第 3 版，hpdev 8.3 绿跑)

现象(需求负责人转述的 `fe-ut-e1-green.log`):`cbo_push_down_aggregate_mode=1` 时 q4 的 Spark 计划 24 个 AGGREGATE、原生 12 个;q11 是 16 对 8;mode 0 时相同。

**根因不是"同一个 sum 出现三次"**:分析期三个 `sum(v)` 是相等的表达式，聚合列表去重成一个聚合(`testPlanAggregatesWithTheNativeSum` 断言 AGGREGATE 的 output 行只有一个 `sum(`,hpdev 上 14/0 通过);下面的集群取证里，只加一个 `cast(sum(x) as decimal128(18,2))`、没有第二、三个 sum,也同样翻倍。

**根因是统计里的行宽让 CTE 从"复用"变成"内联"**:
1. q4、q11 的 `year_total` 是被引用 6 次、4 次的 CTE。原生计划复用它(一个 `MultiCastDataSinks`),每个渠道一组聚合;内联时每个消费者各算一遍、各自下推，强制下推下聚合个数正好翻倍(q4:3 个渠道 × 4 = 12,6 个消费者 × 4 = 24;q11:2 × 4 = 8,4 × 4 = 16)。
2. 复用还是内联由代价决定:`CostModel.visitPhysicalCTEAnchor` 的代价是 `produceSize × consumeNum × 0.5` 加 `produceSize × (1 + ratio)` 的内存，`produceSize` 是 CTE 输出的行数 × 各列 `averageRowSize`。
3. 原生 sum 列的 `averageRowSize` 沿用参数的行宽(`ExpressionStatisticCalculator` 对 SUM 走 `columnStatistic.getAverageRowSize()`,DECIMAL64 金额是 8 字节);本批的 `spark_decimal_check(CAST(sum AS DECIMAL128(p+10,s)), …)` 按 `SparkStatisticsEquivalents` 取第一个参数的统计，即 CAST 的统计，而 `visitCastOperator` 把行宽设为目标类型大小，DECIMAL128 是 16 字节。CTE 估计输出翻倍，代价改选内联。mode 0 时差距不够翻转(与 UT 的 1T 统计有关),所以 mode 0 通过。

集群取证(c5fix,原生方言，只读 `explain`/`explain costs`,`cbo_push_down_aggregate_mode=1`,脚本与输出在审计代理的 scratchpad,不是仓库文件):

| 写法(两个/三个渠道的 `year_total` 都这样换) | q11 AGG / MultiCast | q4 AGG / MultiCast | `year_total` 列的行宽估计 |
|---|---|---|---|
| 原文 `sum(x)` | 6 / 1 | 9 / 1 | 8(q11)、16(q4 原文参数是原生除法) |
| `cast(sum(x) as decimal128(..))` | **12 / 0** | **18 / 0** | 16 |
| `spark_decimal_check(cast(sum(x) as decimal128(..)), sum(x), sum(x), 0)`(本批形式) | **12 / 0** | **18 / 0** | 16 |
| `cast(sum(x) as decimal64(18,2))`、`cast(... as double)` | 6 / 1 | — | 8 |
| `sum(x) * 1`、`abs(sum(x))` | 12 / 0 | — | 16 |
| `spark_decimal_check(sum(x), sum(x), sum(x), 0)`(第一个参数不带 CAST,统计就是 sum 列;q4 的参数按 Spark 类型写成 `cast(... as decimal64(14,6))`) | 6 / 1 | 9 / 1 | 与 sum 列相同 |

(集群是 SF100 统计，原生 q4 是 9 个不是 12 个;比较的是同一集群上原生与改写的差，不是 UT 的绝对数。)

**改法(主代码 1 处，只在 Spark 方言文件)**:`SparkStatisticsEquivalents` 的 `spark_decimal_check`/`spark_decimal_div_check` 分支，第一个参数是"列到同 scale DECIMAL 的 CAST"时，统计直接取那一列(`checkedValue`)。理由：这个 CAST 只改类型不改值(超出范围时检查给 NULL 或报错),所以列的统计就是值的统计，和原生 sum 列的估计一致，行宽回到参数的 8 字节。其他第一个参数(DECIMAL `+ - *` 改写的 `CAST(<原生运算>)`,子节点是调用不是列)不变。没有改原生优化器文件，也没有改改写形式：问题出在估计，不在"sum 出现三次";换成单参数检查函数也绕不开这个 CAST(Spark 要 `DECIMAL(p+10,s)` 类型),反而要新增后端函数。

**对 avg 的影响**:avg 的形式 `spark_decimal_divide(<上面的检查>, CAST(count AS DECIMAL128(19,0)), mode)` 按 `WITHOUT_MODE` 映射成原生 DIVIDE 的估计，被除数现在取 sum 列的统计;但 DIVIDE 的行宽仍是结果类型大小(16 字节),范围是 sum/count 的区间估计，和原生 avg 的估计(参数的范围与行宽)不同。本批验收的 q4、q11、q59 没有 avg;带 avg 的 q24b 的 join 次序用例在 hpdev 通过。avg 的估计对齐记进 backlog(R-8),不在本批改。

测试:`SparkStatisticsEquivalentsTest.testCheckedSumHasTheStatisticsOfTheSumColumn`(新)断言检查的估计等于 sum 列(含行宽 8),改 scale 的 CAST 仍是 CAST 的估计(行宽 16);`SparkTPCDSPlanTest.assertNativeAggregateShape` 加了 `MultiCastDataSinks` 个数相等的断言，每个计划的 AGGREGATE 节点(含 output、group by 行)打印到标准输出，并放在每条断言的失败消息开头。撤改 E4。UT 环境的统计与集群不同，上表是集群上的取证;UT 里是否同样回到复用，由 8.3 确认。

**第二轮(hpdev e1-green 第 2 次):q4 通过,q11 legacy 在 push down 1 时仍是 `MultiCastDataSinks` 0 对 1、AGGREGATE 16 对 8。** 实施者贴的节点打印里，原生最底层是 `sum(829: subtract)`,legacy 是 `sum(847: cast)`。我读不到 hpdev 的日志，没有看到完整计划;下面按代码和集群取证定位:
- q11 的 Spark 参数是 `CAST(spark_decimal_check(CAST(a' - b' AS DECIMAL128(8,2)), a', b', mode) AS DECIMAL32(8,2))`(a'、b' 是 `CAST(… AS DECIMAL128(7,2))`):DECIMAL `+ - *` 第一种形状的结果按 Spark 类型的最窄存储转回来，(8,2) 是 DECIMAL32。最外层 CAST 的估计行宽是 4 字节;原生同一个 `a - b` 在 DECIMAL64 里算，`explain costs` 是 `subtract-->[…, 8.0, …]`。sum 列沿用参数的行宽，所以 Spark 的 `year_total` 是 4、原生是 8,CTE 的代价比较又翻到内联。E4 只管检查函数的第一个参数，管不到 sum 参数这一层。
- 集群取证(原生方言、mode 1,`year_total` 用 E4 之后等价的 `spark_decimal_check((sum(<参数>)), …)`,参数照 Spark 形状手写):最外层 `AS DECIMAL32(8,2)` → AGG 12、MultiCast 0,sum 行宽 4.0;`AS DECIMAL64(8,2)` → AGG 6、MultiCast 1,行宽 8.0;不带最外层 CAST → 6 / 1。与 UT 失败一致(UT 里是 16 对 8)。
- **改法(主代码 1 处，同在 `SparkNativeDecimalAggregates`)**:新方法 `aggregateArgument`。原生 sum/count 的参数若是 `CAST(spark_decimal_check(…) AS DECIMAL32(p,s))`,换成 `CAST(spark_decimal_check(…) AS DECIMAL64(p,s))`,同精度、同小数位，值不变;原生 sum 的类型(DECIMAL128(38,s))和 Spark 结果类型(来自 shape)都不变。其他参数(列、CASE、`spark_decimal_divide` 等)不动。原生优化器文件 0 行改动。视图里会存成 `cast(… as decimal64(p,s))`,StarRocks 语法能解析。
- **对其他查询形状的影响**:q4 的参数最外层是 `spark_decimal_divide(…)`(调用，类型 DECIMAL64(14,6)),不是 CAST,不受影响;里面的 `(a-b-c)+d` 是 divide 的参数，不是 sum 的参数，也不受影响。q59 的参数是 CASE,q24a/q24b、q1 的参数是列，都不受影响。只有 sum/avg 的参数本身就是 9 位以内的 DECIMAL `+ - *` 结果时才会改变。
- 测试:`SparkNativeDecimalAggregateTest.testDecimal32ArithmeticIsSummedAsDecimal64`(新,LEGACY、ANSI):`sum(v - v)` 的原生 sum 参数是 DECIMAL64(8,2) 的 CAST、里面是 `spark_decimal_check`;`avg(v - v)` 的 sum、count 参数也是 DECIMAL64。撤改 E5。q11 是否在 UT 里回到复用，由 8.3 再确认;仍不过时按 8.3 的说明贴计划、停下。

## 2. 末尾检查复用了哪个函数(R1)

复用 `spark_decimal_check(value, left, right, mode)`(`be/src/exprs/spark_math_functions.cpp` 的 `decimal_check`,注册在 `gensrc/script/spark_functions.py` 400119),和 Spark 方言 DECIMAL `+ - *` 用的是同一个:

- `value` = `CAST(sum(v) AS DECIMAL128(p+10, s))`,函数的返回类型取它的类型(已有分支);
- `left`、`right` = `sum(v)`:空组/全 NULL 组的 sum 是 NULL,检查跳过这一行，结果 NULL;非 NULL 时检查 `value` 是否在 `p+10` 位内(`decimal_out_of_range`),或者 CAST 溢出成 NULL;
- 越界时 LEGACY/TRY(mode 0/2)置 NULL,ANSI(mode 1)报 `[NUMERIC_VALUE_OUT_OF_RANGE] <未缩放整数> cannot be represented as Decimal(p, s)`。

现在的 `spark_sum` 溢出报 `[NUMERIC_VALUE_OUT_OF_RANGE] sum cannot be represented as Decimal(p, s)`(`be/src/exprs/agg/spark_sum.h` 的 `finalize_to_column`/`get_values`)。错误类一致，文本不同。p ≤ 28 时只有单组超过 10^10 行才可能走到这里，测试里造不出来;要文本完全一致只能改 BE(给检查函数加一个"sum"文本的变体),本批不允许改 BE,所以停在这里，见待决定 P1。

施工说明 R1 的 `[ARITHMETIC_OVERFLOW]` 是笔误(需求负责人确认，由他更正施工说明);本批与现在的 DECIMAL `spark_sum` 一致，用 `NUMERIC_VALUE_OUT_OF_RANGE`。

## 3. 等价性论证

记参数类型 `DECIMAL(p, s)`,p ≤ 28;未缩放整数记为 x(值 = x / 10^s),每行 |x| < 10^p。一个组(或一个窗口 frame)有 N 个非 NULL 值，记 S = Σx。

### 3.1 sum(R1)

- Spark(和 `spark_sum`):缓冲区是 `DECIMAL(p+10, s)`,每加一行检查一次;任一部分和 |S_k| ≥ 10^(p+10) 就永久置 NULL(ANSI 报错)。
- 本批：原生 `sum` 在 int128(`DECIMAL128(38, s)`)里累加，最后检查一次 |S| < 10^(p+10)。
- 任意部分和 |S_k| ≤ k·max|x| < N·10^p。N ≤ 10^10 时 |S_k| < 10^(p+10) ≤ 10^38 < 2^127,所以两边都没有中途越界，部分和都是精确整数，最终 S 相同;Spark 不置 NULL,本批检查也不触发。两阶段/多阶段合并、DISTINCT 之外的任何分区方式都只是把同一批整数分组相加，结论不变。
- N > 10^10 时才可能不同：部分和先越界、后又回到范围内(必须正负混合)。Spark 自己的部分聚合按分区各自检查，结果也随分区方式变化(options.md 第 2 节③)。
- 结果类型 `DECIMAL(p+10, s)` 与 `rectifyAggReturnType` 的 `spark_sum` 相同(p ≤ 28 时不触及 38 的上限),`typeof` 不变(4.1 节的类型用例)。
- 空组/全 NULL:原生 sum 为 NULL,检查透传 NULL,与 Spark 相同。窗口 frame 为空时同理。

### 3.2 avg(R2)与 `spark_avg` 逐位一致

`spark_avg`(`be/src/exprs/agg/spark_avg.h`,`spark_avg_divide_checked`)在 sum 没越界、N > 0 时：

```
q0 = S / N (向零截断), r = S % N (与 S 同号), f = 10^4
value = q0·f ± ( floor(|r|·f / N) + [2·((|r|·f) mod N) ≥ N] )     (± 取 S 的符号)
      = sign(S) · HALF_UP(|S|·10^4 / N)
结果为 NULL 当且仅当 |value| ≥ 10^(p+4)
```

本批的 `spark_decimal_divide`(`spark_math_functions.cpp` 的 `make_decimal_arithmetic_plan` + `decimal_divide_row`):左参数是已检查的 sum,列的 scale 为 s;右参数是 `CAST(count AS DECIMAL128(19,0))`,scale 0;返回类型 `(p+4, s+4)`。所以 shift = (s+4) + 0 − s = 4,被除数 = S·10^4,除数 = N:

```
quotient = trunc(S·10^4 / N); 若 2·|S·10^4 mod N| ≥ N 则远离零进 1
         = sign(S) · HALF_UP(|S|·10^4 / N)
结果为 NULL(或 ANSI 报错)当且仅当 |quotient| ≥ 10^(p+4)
```

两式相等：|S|·10^4 = |q0|·10^4·N + |r|·10^4,所以 floor(|S|·10^4/N) = |q0|·10^4 + floor(|r|·10^4/N),余数 (|S|·10^4) mod N = (|r|·10^4) mod N,进位条件相同。越界判断的上限都是 10^(p+4)(p ≤ 28 时不触及 38 的上限);而 |avg| ≤ max|x| < 10^p,舍入后不会到 10^(p+4),两边都不会走到越界分支。

其余几点:
- **只舍入一次**:被除数、除数都是精确整数，没有中间的 round 或 cast(施工说明禁止的写法)。`fast_divide` 分支要求 |S| ≤ int128_max / 10^4,p ≤ 28、N ≤ 10^10 时 |S| < 10^38,超出时走 256 位分支，结果相同。
- **sum 越界**:被除数就是 R1 的已检查 sum,越界时为 NULL(LEGACY/TRY)或报错(ANSI),与 `spark_avg` 的 sum_limit 检查同界(`10^min(p+10, 38)`)。
- **空组**:count(v) = 0 当且仅当 sum(v) 是 NULL(两者看同一批非 NULL 值)。`spark_decimal_divide` 先看 NULL 操作数再看除数 0(`init_result_nulls`、`only_null` 分支),所以 ANSI 下空组也是 NULL,不报 DIVIDE_BY_ZERO。窗口 frame 同理。
- **舍入例子**(spark-expected.md):avg(DECIMAL(1,0)) 的 (1,1,0):S = 2,N = 3,2·10^4/3 = 6666.67 → 6667,即 0.6667;(-2,0,0):−20000/3 = −6666.67 → −6667;(0.05,0,0) 的 DECIMAL(3,2):S = 5,5·10^4/3 = 16666.67 → 16667,即 0.016667。都与实测一致(test/sql 断言了这几个值)。
- 优化器层面:`ScalarApplyNormalizeCountRule` 在相关子查询里可能把 count 换成 `ifnull(count, 0)`;缺组时 sum 是 NULL,除法照样 NULL。q1、q6 的外连接转内连接依赖 NULL 折叠：已检查 sum 的 NULL 由 `SparkConstantFolding.foldDecimalCheck` 折叠,`spark_decimal_divide` 不在 `NULL_ARG_NO_FOLD` 里，走求值器的 NULL 参数折叠。

### 3.3 hpdev 上的逐位验证设计

test/sql 用例的后半段(`b6_rand`,第 4.3 节):在原生方言里用 `generate_series` 造 20 万行(带负数、NULL、三种精度 `DECIMAL(7,2)`、`DECIMAL(1,0)`、`DECIMAL(28,6)`),在 Spark 方言里建视图(视图存的就是本批的原生形式),再在原生方言里把视图结果和直接调用的 `spark_avg(v, 0)`/`spark_sum(v, 0)` 逐组 join,用 `<=>` 比较：

- 997 组(每组约 200 行);
- 49999 组(每组 4–5 行，大量舍入边界);
- 20 万行的滑动窗口(`rows between 3 preceding and current row`,走窗口的增量加减路径)和一个整分区窗口。

期望所有不一致计数为 0。这一段同时验证了视图重新分析的定型分支。只读预探(c5fix 集群，原生方言):`spark_avg(v, 0)`、`spark_sum(v, 0)` 及其窗口形式在原生方言可直接调用，同样的造数在 997 组上 `spark_sum` 与 `spark_decimal_check(CAST(sum(v) ...))` 0 处不一致(新的 avg 形式要等 e1fix 部署后才能跑)。

## 4. 测试清单

撤改 = `cycle.sh revert`(同时撤 A、C 轮和本批 E1)。"撤改后"一列是只撤 E1 时的预期;A、C 一起撤时，同一个类里还会多出 A/C 相关的失败。

### 4.1 FE 单测

| 类 | 用例 | 内容 | 撤改后 |
|---|---|---|---|
| `SparkNativeDecimalAggregateTest`(新) | `testSumOfAtMost28DigitsIsTheNativeSumWithTheFinalCheck` | sum(7,2)→check (17,2);sum(28,2)→(38,2);LEGACY/ANSI/TRY 的 mode;CAST 是显式的;里面是原生 `sum`,没有 `spark_sum` | 红 |
| | `testSumOf29DigitsKeepsSparkSum` | p = 29 仍是 `spark_sum`,(38,2),mode 正确 | 绿 |
| | `testAvgOfAtMost28DigitsIsTheNativeSumAndCount` | avg(7,2)→divide (11,6);avg(28,2)→(32,6);try_avg;ANSI;avg(DECIMAL(1,0))→(5,4) | 红 |
| | `testAvgOf29DigitsKeepsSparkAvg` | p = 29/34/35 仍是 `spark_avg`,(33,6)、(38,6)、(38,6) | 绿 |
| | `testTypeofIsTheSparkType` | spark-expected.md 的 9 个 typeof | 绿(类型本来就一致，用来防回归) |
| | `testWindowFormRunsTheNativeWindowAggregates` | sum/avg/try_sum 窗口：检查里是原生 `sum`/`count` 的 AnalyticExpr,frame 与分区保留;p = 29 仍是 `spark_sum` 窗口 | 红 |
| | `testDistinctFormKeepsTheSparkAggregate` | DISTINCT 仍是 `spark_sum`/`spark_avg`(P2) | 绿 |
| | `testPlanAggregatesWithTheNativeSum` | 计划里没有 `spark_sum`/`spark_avg`;select、HAVING、ORDER BY 的 sum 是同一个聚合;ANSI 同样 | 红 |
| | `testEveryOtherSumKeepsItsPath` | R3:整数 TRY/ANSI 仍 `spark_sum`;LEGACY 整数、浮点不加检查;ANSI 字符串仍原生 sum | 绿 |
| | `testRaisingArgumentKeepsTheSparkAggregate`(P4) | ANSI:`sum(v / k)`(类型 (28,13))、`avg(v / k)`、`try_sum(v / k)`、`sum(cast(cast(k as string) as decimal(7,2)))`、窗口 `sum(v / k) over` 都保留 `spark_*`,计划里有 `spark_sum`、`spark_avg`;同一会话的 `sum(v)` 走原生 | 撤 E1 红(最后一条);只撤 E2 红(前面几条) |
| | `testArgumentOfColumnsAndConstantsRunsTheNativeAggregate`(P4) | ANSI:`sum(v)`、`avg(v28)`、`sum(1.23)` 走原生，计划没有 `spark_*`;LEGACY:`sum(v / k)`、`try_sum(v / k)` 走原生(LEGACY 除法不报错，不触发守卫) | 撤 E1 红 |
| | `testExactDecimalArithmeticIsExempt`(P7,新) | ANSI:`sum(v - v)` (18,2)、`sum(v + v)` (18,2)、`sum(v * v)` (25,4)、q4 形状 `sum((v - v + v) / 2)` (23,6)、`avg((v - v) / 2)` (16,10)、`sum(v / 2.5)` (22,6)、窗口 `sum(v - v) over`、`try_sum(v * v)` 都走原生;计划没有 `spark_*` | 撤 E1 红;只撤 E3 红 |
| | `testDecimalArithmeticThatCanRaiseKeepsTheSparkAggregate`(P7,新) | ANSI 保留 `spark_*`:除数为列 `sum(v / k)`、除数为 0 `sum(v / 0)`、需要截断的乘法 `case when w * w > 0 then v end`(w 为 DECIMAL(38,10),精确 77 位)、需要截断的常量除法 `case when w / 2 > 0 then v end`(精确 40 位)、`avg` 同形、豁免的 `+`/`/` 之下有列除数 `v / k + v`、`(v / k) / 2`;LEGACY 下同样的截断乘法与 `v / 0` 走原生。表 `b6_dec` 为此加了列 `w decimal(38,10)` | 撤 E1 红(LEGACY 两条);只撤 E2 红 |
| `SparkNativeDecimalAggregateTest`(第二轮加 1 个) | `testDecimal32ArithmeticIsSummedAsDecimal64` | 1.4 节第二轮:DECIMAL32 的 `+ - *` 结果在原生 sum/count 下是 DECIMAL64 的 CAST | 撤 E1 红;只撤 E5 红;只撤 E3 时 ANSI 一轮红 |
| `SparkStatisticsEquivalentsTest`(加 1 个) | `testCheckedSumHasTheStatisticsOfTheSumColumn` | 1.4 节：检查 `CAST(sum 列)` 的估计与 sum 列相同、行宽 8;改 scale 的 CAST 行宽 16 | 只撤 E4 红 |
| `SparkDistinctAggregationTest`(改) | `testPlainAggregateIsUnchanged` | 原来断言非 DISTINCT 的 DECIMAL(10,2) sum 计划里有 `spark_sum`;现在断言没有 `spark_sum`、有 `spark_decimal_check(` 和 `sum(`,且没有后面跟着列的 `group by: `(正则 `group by: \S`;全局聚合的 EXPLAIN 打印空的 `group by: `,这是 hpdev 日志的实测文本，第一版断言 `contains("group by: ")` 因此必败;去重会多一层按值分组的聚合),同一用例里 `sum(distinct …)` 仍是去重后的 `spark_sum` | 撤 E1 红 |
| | `testViewStoresTheNativeFormAndKeepsTheSparkTypes`(第 3 版修断言) | Spark 视图的定义按正则匹配 `spark_decimal_check\(cast\(+sum\(`、`cast\(+count\(`,并含 ` as decimal128(17,2))`、` as decimal128(19,0))`、`spark_decimal_divide(`,不含 `spark_*`(见 4.1.1);视图列 typeof (17,2)/(11,6)/(17,2);原生方言查视图能规划 | 红 |
| `SparkTPCDSPlanTest`(加 4 个) | `testQ4/Q11/Q59DecimalSumIsPushedDownLikeTheNativeOne` | spark-sql-perf 文本(取自 `cycle/sql/sum/*.sql`),`cbo_push_down_aggregate_mode` 0 和 1 两档:LEGACY、ANSI 两种模式(第 3 版起 q4、q11 也是两种)的计划都没有 `spark_sum`,AGGREGATE 节点数和计划骨架(去掉 Project/Decode/EXCHANGE,扫描带表名)与原生相同;q59 在强制下推时 store_sales 扫描正上方是聚合(三种模式) | 撤 E1 红(`spark_sum` 不在下推白名单 `WHITE_FNS`);只撤 E3 时 q4、q11 红(ANSI 又保留 `spark_sum`);只撤 E4 时 q4、q11 红(mode 1 下 CTE 内联,AGGREGATE 翻倍、`MultiCastDataSinks` 为 0);只撤 E5 时 q11 红(同样的现象);只撤 E2 时绿 |
| | `testQ24bJoinOrderIsTheNativeOne` | q24b(q24a 换成 `chiffon`)的 join 顺序与原生一致;它的 `avg(netpaid)` 现在走 R2 | 绿(撤 A 时红) |
| | 原有 q24a、q1、q6 | 断言不变 | 绿(撤 A 时红) |
| `SparkDecimalSumRollupMvTest`(新,MVTestBase) | `testSparkSumAndAvgRollUpOnANativeMaterializedView` | 原生建 `group by k1, k2` 的 sum/count 物化视图;Spark 两种模式下 `group by k1` 的 sum、avg 和无分组的 sum/avg 都命中它 | 红 |
| `SparkDecimalFunctionAlignmentTest`(改) | 原 decimal(10,2) 的 `spark_avg`/`spark_sum` 改名用例 | 改用 decimal(30,2)(仍覆盖 spark_* 路径);字面量 `avg(1.23)`/`sum(1.23)` 改为断言新路径(`spark_decimal_divide` (7,6)、`spark_decimal_check` (13,2)) | 红(字面量两处) |
| `SparkAnsiArithmeticRewriteTest`(改) | `testSumAndAvgTakeEvalMode`、`testIntegerSumIsRewrittenOnlyInAnsiAndTryForms` | `tj`(9,3)改为新函数的 mode 断言,`spark_*` 的断言改用 decimal(30,3) | 红(前者) |
| `SparkTryFunctionVersionTest`(改) | `testThirtyFiveTryFunctionsAreSupported` | `try_avg(tj)` 断言 `spark_decimal_divide` 的 TRY mode;decimal(30,3) 仍 `spark_avg` | 红 |
| `SparkFunctionSemanticsTest`(改) | `testAvgDecimalUsesSparkScale` | avg(9,3) 的函数名改为 `spark_decimal_divide`,类型不变 (13,7) | 红 |

按 `spark_sum`/`spark_avg` 字面量 grep 全部 FE 测试和 test/sql 后，依赖"非 DISTINCT 的 DECIMAL sum 走 `spark_sum`"的只有 `SparkDistinctAggregationTest.testPlainAggregateIsUnchanged`(已改);其余命中都是整数 sum(ANSI/TRY 仍 `spark_sum`)、p > 28 的 DECIMAL(`decimal(30,3)`、`decimal(38,0)` 的 VALUES 列)、DISTINCT、PIVOT、函数清单(`SparkFunctionDispositionTest` 只核对映射名是内置函数)或本批已改的类。没有改、确认不受影响的：`SparkDistinctAggregationTest`(DISTINCT 保留旧路径)、`SparkQueryExtTest` 的 PIVOT(保留旧路径)、`SparkAnsiArithmeticRewriteTest.testDecimalCastInValuesRelationReachesTheColumnType`(decimal(38,0))、`testAggregateDecimalDivisionUsesTheSparkResultType`(`sum(tj)/count(1)`,类型 (38,22) 不变)、`DistinctAggGuardTest`、`SparkDialectHooksGateTest`、`SparkStatisticsEquivalentsTest`(直接构造 CallOperator)。

### 4.1.1 按文本匹配的断言：真实样本与推断(第 3 版补)

hpdev 实测(`/usr/local/devstack/tpcds-ab/cycle/fe-ut-revert.log` 第 1309–1314 行，撤 E2、E3 的两次运行)发现 `testViewStoresTheNativeFormAndKeepsTheSparkTypes` 原断言 `contains("spark_decimal_check(cast(sum(")` 写错：视图定义的实际文本是 ``spark_decimal_check(cast((sum(`test`.`b6_dec`.`v`)) as decimal128(17,2)), ...``,CAST 的操作数多一层括号，列名带库表前缀。这条在绿态下也失败，所以第 2 版清单第 1、2、3 步里它的"红"都不算数。只改了测试，主代码没动。

| 断言 | 依据 |
|---|---|
| `spark_decimal_check\(cast\(+sum\(`(正则，括号层数不限、不匹配列名) | **真实样本**(上面的日志) |
| ` as decimal128(17,2))` | **真实样本**(同上;`toLowerCase` 之后) |
| `cast\(+count\(`、` as decimal128(19,0))` | **推断**:同一 AST 转 SQL 规则(CAST 的操作数加括号、类型小写无空格)套到 avg 的 count 除数上;之后紧跟 `, 0)`,所以有右括号 |
| `spark_decimal_divide(`、不含 `spark_sum`/`spark_avg` | **推断**:函数调用打印为 `名字(`,与 CAST 无关 |
| `testPlanAggregatesWithTheNativeSum` 里取 `output: ` 且含 `sum(` 的计划行，数 `sum(` 只出现一次、同行有 `count(` | **推断**:原生 AGGREGATE 节点把全部聚合函数打印在同一行 `output: sum(...), count(...)`;group by 分桶键 `k`,预计是一阶段聚合 |
| `SparkTPCDSPlanTest` 的骨架解析(节点名、`TABLE: `)、各处 `contains("spark_sum")` | **推断**:骨架沿用该文件原有用例(q24a、q1、q6)已在 hpdev 跑通的计划格式;`spark_sum` 是函数名子串，不受格式影响 |
| `SparkDecimalSumRollupMvTest` 的 `assertContains(plan, "b6_rollup_mv")` | **推断**:物化视图名出现在扫描节点的 `TABLE:` 行，原生 MV 测试同样写法 |

其他改过的测试类(`SparkDecimalFunctionAlignmentTest` 等)断言的是函数名和类型对象，不按文本匹配;test/sql 用例里没有 `show create` 或 `explain`,不受影响。

### 4.2 本机自测(审计代理做的，不涉及编译)

- 第 3 版重测:`toggle-fixes-e.py off E3` → `on E3`、`off E2` → `on E2`,再 `off`(E1、E2、E3)→ `off`(幂等)→ `on`,`SparkDialectHooks.java` 的 sha1 前后都是 `e6e129a040500c31f6f2266440a551dcd427d563`,`SparkNativeDecimalAggregates.java` 前后都是 `75456fd749591afedc2481ba19b270775f5c5e80`;1.4 节加 E4、E5 后再测一次:`off E4` → `on E4`、`off E5` → `on E5`(两处都替换)、`off E1 E5` → `on`,三个脚本一起 off/on 一轮并重复 off(幂等),`SparkDialectHooks.java` 仍是 `e6e129a0…`,`SparkNativeDecimalAggregates.java` 前后都是 `7465a629742400f1046430ece8d6a7c05e832817`,`SparkStatisticsEquivalents.java` 前后都是 `c8c2c595daeebc7b6828d53de7758e7914069a4c`(E4、E5 off 时 `checkedValue`、`aggregateArgument` 只是未被调用，能编译);与 `toggle-fixes.py`、`toggle-fixes-c.py` 一起 off/on 一轮后，工作树里只剩本批改动，`grep -rln REVERTED fe/fe-core/src fe/fe-grammar-spark/src be/src` 为空。
- E2 off 时守卫条件换成 `if (false /* REVERTED mayRaise(value) */)`,能编译(Java 允许 `if (false)`,`mayRaise` 是包内方法，未被调用不报错)。E3 off 时 `boolean exempt = false; // REVERTED ...`,`provablyCannotRaise` 同样只是未被调用，能编译。E1 off 时两个调用换成 `Expr x = null; // REVERTED ...`,下一行是注释，变量和 `bridge` 仍被使用，能编译(只多一个未使用的 import,不影响编译;revert 流程不跑 checkstyle)。
- `bash -n cycle.sh` 通过。
- 生成的 q4/q11/q59 Java 字符串与 `cycle/sql/sum/*.sql` 的正文逐字节一致(脚本还原比对)。
- test/sql 里 b6_t、b6_r 和类型边界的每个值，都在 c5fix 集群上用 VALUES 改写成只读查询跑过 LEGACY、ANSI 两种模式，和 spark-expected.md 一致(这些值两条路径相同，所以部署前就能核)。

### 4.3 test/sql `test_spark_decimal_sum_avg`

- b6_t(k, `DECIMAL(7,2)`)、b6_r(`DECIMAL(1,0)`、`DECIMAL(3,2)`):LEGACY、ANSI 各跑一遍 spark-expected.md 的第一张表(含 typeof、DISTINCT、try_)、空输入、两个窗口、舍入例子、类型边界。期望值全部取自 spark-expected.md。
- 类型边界与 `g = 6` 的 avg(第 3 版改):hpdev 8.6 发现 ANSI off 段的 `select typeof(sum(cast(v as decimal(28,2)))), … from b6_t` 返回 10 行(每个输入行一行)。这是 Spark 方言 `typeof` 直接套聚合、不带 GROUP BY 时把聚合丢掉的既有缺陷(需求负责人已在部署 e1fix 的 hpdev 上复现,`typeof(count(*))` 和走旧路径的 `typeof(sum(cast(x as decimal(29,2))))` 一样每行一行;另行登记，不在本批修，见 R-10)。两种模式的这两条都改成 typeof 读子查询的输出列：`select typeof(s28), typeof(s29), typeof(a28), typeof(a34), typeof(a35) from (select sum(cast(v as decimal(28, 2))) s28, … from b6_t) t` 和 `select a, typeof(a) from (select avg(e) a from b6_r where g = 6) t`;期望不变，仍取自 spark-expected.md(`decimal(38,2)`、`decimal(38,2)`、`decimal(32,6)`、`decimal(38,6)`、`decimal(38,6)`;`0.016667`、`decimal(7,6)`)。我在 hpdev 集群上用 VALUES 改写跑过第一条，LEGACY、ANSI 都是 1 行、类型与期望一致。用例里其余带 typeof 的查询都有 GROUP BY 或读视图列，不受影响。T、R 文件由生成脚本重新生成，和上一版相比只有这 4 条 SQL(每种模式 2 条)变了。
- 视图(R4):Spark 方言建视图，在 Spark 和 StarRocks 方言里各查一次，加 typeof。
- 物化视图(R4):在 Spark 会话里建 `mv_b6` 并刷新、查内容(第 3 版:期望改成原生 avg 的 8 位小数 `1.66666667`、`-1.66666667`、`0.02500000`,sum 列不变;原因见 R-11);再在原生方言建 `group by k, v` 的 rollup 物化视图，Spark 两种模式下 `print_hit_materialized_view(... group by k, "mv_b6_rollup")` 为 True,结果与第一张表一致。`print_hit_materialized_view` 在 `test/lib/sr_sql_lib.py` 里用 `explain` 判定;它若用的是同一个连接，就是 Spark 方言的命中检查，否则只是原生检查(实施者跑完看一眼 hpdev 的 FE 审计日志或请需求负责人确认，见 7.6)。
- 逐位一致(3.3 节):997 组、49999 组、20 万行窗口，所有不一致计数为 0。这些计数不是 Spark 实测值，是同一份数据上新旧两种写法的自洽比较。

## 5. 风险

- **R-1 下推提前求值参数(本批已用 P4 守卫关掉)**。下推把聚合参数的投影移到 join 之下，参数会对 join 过滤掉的行求值。本批对含可能报错函数的参数不改写(1.3 节),豁免的两种形状已证明不可能报错，所以 sum/avg 不再引入这类差异。豁免依赖 `rewriteDecimalArithmetic` 的产物结构;以后改那段重写(例如第一种形状不再带 CAST,或常量的类型推法改了)时要同步看 `provablyCannotRaise`:结构对不上时最坏是豁免失效(回到守卫，只损失下推);若有人放宽匹配才可能误豁免。`testExactDecimalArithmeticIsExempt` 与 `testDecimalArithmeticThatCanRaiseKeepsTheSparkAggregate` 分别守住两个方向。**backlog(不在本批)**:`min`/`max` 早就在原生下推白名单里，参数含 ANSI 下会报错的 Spark 函数时(例如 `max(cast(s as int))`),在 batch 6 之前就可能对 join 过滤掉的行报错;修法同本批，要在原生 `PushDownAggregateCollector` 加钩子或在 Spark 方言把这类 min/max 换成不可下推的形式，另开一批。
- **R-2 超过 10^10 行的单组**:见 3.1;另外原生 int128 累加在 N·10^p 超过 2^127 时会回绕，回绕后的值可能落回范围内，检查查不出来(只在 p = 28 且单组超过约 1.7·10^10 行时可能)。文档已写明边界。
- **R-3 越界时的 CAST**:越界只在 R-2 的情况下出现;此时 `CAST(sum AS DECIMAL128(p+10,s))` 若遇到会话的 `overflow_mode = REPORT_ERROR`,报的是原生 CAST 的错，不是 Spark 的错误类。
- **R-4**(第 3 版作废):原来写"Spark 方言建的物化视图输出列是检查表达式、不能 rollup",不成立，见 R-11。
- **R-11 既有缺陷:Spark 会话里的 `CREATE MATERIALIZED VIEW` 按 StarRocks 语义建(不是本批引入，不修，记录)**。hpdev 8.6 重跑时 `select * from mv_b6` 的 avg 列是 8 位小数(`1.66666667`、`0.02500000`),Spark 是 6 位。证据:
  1. Spark 语法文件(`fe/fe-grammar-spark/src/main/antlr/.../SparkSqlBaseParser.g4`、`SparkSqlBaseLexer.g4`)里没有 `MATERIALIZED`;`SparkDialect.parse` 解析失败时走 `DialectDowngradePolicy.rollback`,`enable_dialect_downgrade` 打开时整条语句改由 StarRocks 解析器解析，节点没有 Spark 方言上下文，分析就是原生的。
  2. 集群(e1fix)只读取证：同一条 avg/sum 查询，Spark 能解析的写法在 LEGACY、ANSI 下 avg 是 `1.666667`;加上 Spark 不认的 `limit 0, 1` 让它降级后，LEGACY、ANSI 都是 `1.66666667`,和原生方言的 `select avg(v)` 一样;p = 29(本批不改写、走旧路径的 `spark_avg`)降级后同样是 `1.66666667`,不降级是 `1.666667`。所以与 E1 无关，撤掉本批也一样。
  3. 物化视图里存的定义是降级后分析出的原生形式(`MaterializedViewAnalyzer` 用 `AstToSQLBuilder.toSQL` 生成 `viewDefineSql`,刷新用它),按这个形式在原生方言重新分析，结果就是原生 avg;本批的 avg 原生形式 `spark_decimal_divide(…, CAST(count …))` 在原生方言重新分析是 `DECIMAL128(11,6)`(集群 `explain verbose` 取证),也就是说，刷新路径本身没有把本批的形式定错型，只是物化视图里根本没有这个形式。
  本批的处理：只改 test/sql 用例的期望(钉住现状的 8 位小数，加注释指向本条),不改代码。`docs/en` 第 88 行"Views and materialized views: the ANSI setting is frozen when the view is created"对物化视图的说法与此不符，是既有文档问题，一并交需求负责人登记。修法(另开一项):要么在 Spark 语法里支持 `CREATE MATERIALIZED VIEW … AS <Spark 查询>`,要么降级时只把查询部分交回 Spark 解析器。
- **R-5 既有缺陷：视图里钉住的返回类型丢失**(不是本批引入的):Spark 方言视图里的 DECIMAL 除法 `spark_decimal_divide`(以及 `spark_cast_integral` 等钉住返回类型的函数)重新分析时没有钉住的类型，实测报 `wildcard decimal as argument type`。avg 的除法本批已绕开(1.2 节)。建议主会话登记 ISSUE,见 P3。
- **R-6 计划差异的其他来源**:`SparkTPCDSPlanTest` 新用例要求骨架与原生完全相同。plan-audit 的 ut-after 显示 q59 在 1T 统计下原来就有 `JOIN` 类差异(等值条件文本里有 Spark 函数名);骨架比较只看节点种类和扫描表，不看条件文本。如果强制下推档(mode 1)下仍有与求和无关的差异，按 7.3 的说明停下报告，不要放宽断言。
- **R-8 avg 形式的统计估计与原生 avg 不同(backlog)**:见 1.4 节末尾。本批的验收查询不受影响;以后若有带 avg 的 CTE 或 join 次序差异，按 1.4 的办法给 `spark_decimal_divide(<检查>, CAST(count))` 补一个对应原生 AVG 的估计。
- **R-9 统计等价的适用面**:`checkedValue` 对任何"列到同 scale DECIMAL 的 CAST"作为检查第一个参数的情况生效。今天只有本批的检查 sum 会产生这种形状(DECIMAL `+ - *` 改写的第一个参数是 CAST(调用));以后别处若产生同样形状，得到的估计是该列的估计，值上仍等价。
- **R-10 既有缺陷:Spark 方言 `typeof(<聚合>)` 不带 GROUP BY 时按输入行返回**(不是本批引入，需求负责人另行登记):见 4.3 节。本批的 test/sql 已改成从子查询读类型;FE 单测的 `typeOf` 只取第一个输出表达式的常量，不受影响。
- **R-7 FE 单测的命中依赖统计**:`SparkDecimalSumRollupMvTest` 的物化视图命中依赖 MV 改写的代价比较;表是空的，原生的同类测试(`MvRewriteSingleTableTest.testMultiMvsForSingleTable`)也是空表命中，风险小。

## 6. 文档(R5)

`docs/en/sql-reference/Spark_sql_dialect.md` "Functions with Spark values" 一节，原来的 sum/avg 溢出 bullet 拆成两条：

- p ≤ 28:原生 `sum`/`count`,只检查最终值，结果类型和 `typeof` 不变;ANSI 报 `[NUMERIC_VALUE_OUT_OF_RANGE]`;原生优化(下推、rollup)生效;只有单组超过 10^10 行、正负混合、中途越界又回来时才可能和 Spark 不同，而 Spark 自己此时也随分区变化;参数可能报错时(ANSI 下除数为列或 0 的 DECIMAL 除法、结果类型需要截断的 DECIMAL `+ - * /`、ANSI 转换和其他 ANSI 下报错的函数，以及任何模式都报错的函数)保持下一条的行为，举例 `sum(price / quantity)`;结果类型无需截断的 `+ - *` 和除以非零常量(结果类型同样无需截断)不算，举例 `sum(price - discount)`、`sum((price - discount) / 2)`、`sum(price)`;DISTINCT、PIVOT、已存的视图/物化视图也保持下一条的行为，新建视图存原生形式;
- p > 28、DISTINCT 和参数可能报错的形式:`spark_sum`/`spark_avg`,行为不变，并写明它们不下推、不走 rollup。

docs/zh、docs/ja 没动(施工说明只要求 docs/en)。

## 7. 待决定

### 7.1 已答复(需求负责人,2026-11-19)

- **P1 接受**:错误类保持 `NUMERIC_VALUE_OUT_OF_RANGE`,文本 `<未缩放整数> cannot be represented as Decimal(p, s)` 与 `spark_sum` 的 `sum cannot be represented …` 不同，只在单组超过 10^10 行时出现。施工说明 R1 的 `ARITHMETIC_OVERFLOW` 是笔误，由需求负责人更正。
- **P2 接受,DISTINCT 保留旧路径**。理由：原生 `sum`/`count` 没有 Spark 方言标记，`SparkDistinctAggChecker`(N-I6)按调用的标记决定是否拒绝未改写的 DISTINCT。`avg(DISTINCT v)` 会变成同一个聚合里的两个 DISTINCT 调用;`sum(DISTINCT v)` 和用户写的另一个 DISTINCT 调用放在一起时，检查只看到用户那一个，误以为是单个 DISTINCT,而执行计划构建只改写单个 DISTINCT,后端会聚合重复值(`DistinctAggGuardTest` 的常量 UNION 形状)。旧路径有显式去重(`SparkDistinctAggRewriter`),结果确定正确;代价只是 DISTINCT 形式拿不到下推，而原生 DISTINCT 本来也不下推(`PushDownAggregateCollector` 拒绝 distinct)。
- **P3 接受，不在本批修**,由需求负责人登记到 phase2-later。复现步骤(保留):
  1. Spark 方言：`create table t (a decimal(10,2), b decimal(10,2)) ...; create view v as select a / b c from t;`
  2. 任意方言:`select * from v;`
  3. 预期报 `Resolved function spark_decimal_divide has wildcard decimal as argument type`(视图 SQL 里没有钉住的返回类型;审计时只读验证了第 3 步的根因：不钉类型的 `select spark_decimal_divide(cast(1.00 as decimal128(17,2)), cast(3 as decimal128(19,0)), 0)` 在 c5fix 上报这个错)。同类：钉住返回类型的 `spark_cast_integral` 等。修法：视图 SQL 打印钉住的类型(原生 `AST2StringVisitor`),或给这些函数补"由参数定型"的分支(像本批 avg 那样)。
- **P4 不接受，已补守卫**:见 1.3 节;测试见 4.1 节两个 P4 用例;`min`/`max` 的同类问题进 backlog(R-1)。
- **P5 接受**:R4"已建视图自然走新路径"的说法由需求负责人更正;代码不受影响。
- **P6**:需求负责人补 `cycle/sql/sum/q4-explain.sql`、`q11-explain.sql`、`q59-explain.sql`,8.5 节直接引用。

- **P7 选 (b),收紧版，已实现**:只豁免两种可证明不报错的形状(1.3 节的表与论证);豁免只写在本守卫，不改 `SparkRaisingFunctions` 的全局判定(该类只做了不改行为的拆分);测试见 4.1 节两个 P7 用例;`SparkTPCDSPlanTest` 的 q4、q11 已改回两种模式与原生同形;撤改加 E3。
- **P8 保持现状**:任何模式都报错的函数在 LEGACY 下照样守卫。

### 7.2 新的待决定

无。唯一的未知是 q4、q11 的 ANSI 在编译运行后是否如 1.3 节推导的那样拿到下推;推导依据的是 c5fix 上 `explain verbose` 的参数原文和重写代码，本机不能跑单测。若 8.3 的 `testQ4/Q11…` 在 ANSI 下失败，按要求照实报出挡住的表达式，不放宽条件。

## 8. 给实施者的清单(第 6 批)

所有命令在 dev03 上、工作树 `/home/app/workspaces/starrocks/sr-worktrees/port41` 的 `$PLAN` 目录下执行(`PLAN=handbook/plans/active/2026-11-12-spark42-alignment/drafts-p2`),只用固定入口。`cycle.sh` 本身在 dev03 上跑，不同步。

### 8.0 改动范围

同步列表应当是 18 个文件:

- `fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/` 下的 `SparkDialectHooks.java`、`SparkDecimalFunctions.java`、`SparkRaisingFunctions.java`、`function/SparkNativeDecimalAggregates.java`(新)、`function/SparkFunctionRewriter.java`、`plan/SparkStatisticsEquivalents.java`;
- `fe/fe-core/src/test/java/com/starrocks/connector/parser/spark/` 下的 `SparkNativeDecimalAggregateTest.java`(新)、`SparkDecimalSumRollupMvTest.java`(新)、`SparkTPCDSPlanTest.java`、`SparkDecimalFunctionAlignmentTest.java`、`SparkAnsiArithmeticRewriteTest.java`、`SparkTryFunctionVersionTest.java`、`SparkFunctionSemanticsTest.java`、`SparkStatisticsEquivalentsTest.java`、`SparkDistinctAggregationTest.java`;
- `$PLAN/plan-audit/toggle-fixes.py`、`toggle-fixes-c.py`、`toggle-fixes-e.py`(本批起 `PREFIXES` 也包括 `-e`)。

test/sql 和 docs 不同步(在 dev03 上用)。不涉及 BE 和语法，不需要 `be-ut`,发布包里只有 `fe-core-4.1.jar` 变。

### 8.1 同步

```bash
./cycle/cycle.sh sync
./cycle/cycle.sh sync --check
# 期望:files 18(或与 8.0 的列表一致),SYNC OK;不超过 50MB
```

### 8.2 先红(撤改即失败)

六步：先整体撤(A、C 轮和本批 E1–E5 一起),再只撤 E2 证明守卫本身，只撤 E3 证明豁免本身，只撤 E1 证明修过的视图断言和 `SparkDistinctAggregationTest`,只撤 E4 证明 1.4 节的统计，最后只撤 E5 证明 1.4 节第二轮的参数加宽。

```bash
./cycle/cycle.sh revert "SparkNativeDecimalAggregateTest,SparkDecimalSumRollupMvTest,SparkTPCDSPlanTest,SparkDecimalFunctionAlignmentTest,SparkAnsiArithmeticRewriteTest,SparkTryFunctionVersionTest,SparkFunctionSemanticsTest,SparkStatisticsEquivalentsTest,SparkDistinctAggregationTest"
# 期望:9 个类都 RED,随后 REVERT OK(REVERTED 为空，与本机一致)
#   SparkNativeDecimalAggregateTest:testSum/AvgOfAtMost28Digits...、testWindowForm...、testPlanAggregates...、testViewStores...、
#       testRaisingArgumentKeepsTheSparkAggregate、testArgumentOfColumnsAndConstantsRunsTheNativeAggregate、
#       testExactDecimalArithmeticIsExempt、testDecimalArithmeticThatCanRaiseKeepsTheSparkAggregate、testDecimal32ArithmeticIsSummedAsDecimal64 失败
#   SparkDecimalSumRollupMvTest:计划里没有 b6_rollup_mv
#   SparkTPCDSPlanTest:testQ4/Q11/Q59... 失败(LEGACY 计划里有 spark_sum);q24a/q24b/q1/q6 也会因为 A 轮一起撤而失败
#   其余 4 个改过的类：改成新函数名的断言失败
#   SparkStatisticsEquivalentsTest:testCheckedSumHasTheStatisticsOfTheSumColumn 失败(行宽 16);SparkDistinctAggregationTest:testPlainAggregateIsUnchanged 失败(计划里有 spark_sum)
# 失败消息里要能看到 "spark_sum" / "spark_avg"(撤改后的旧路径),而不是编译错误

./cycle/cycle.sh revert "SparkNativeDecimalAggregateTest" E2
# 只撤 P4 守卫(A、C 轮和 E1、E3 不动)。期望:RED,随后 REVERT OK
#   只有 testRaisingArgumentKeepsTheSparkAggregate、testDecimalArithmeticThatCanRaiseKeepsTheSparkAggregate 失败
#   (ANSI 的 sum(v / k) 等变成 spark_decimal_check);SparkTPCDSPlanTest 此时全绿，所以不列入

./cycle/cycle.sh revert "SparkNativeDecimalAggregateTest,SparkTPCDSPlanTest" E3
# 只撤 P7 豁免(A、C 轮和 E1、E2 不动)。期望：两个类都 RED,随后 REVERT OK
#   SparkNativeDecimalAggregateTest:只有 testExactDecimalArithmeticIsExempt、testDecimal32ArithmeticIsSummedAsDecimal64(ANSI 一轮)失败(ANSI 的 sum(v - v) 保留 spark_sum)
#   SparkTPCDSPlanTest:只有 testQ4...、testQ11... 失败(ANSI 计划里有 spark_sum),其余 5 个通过
#   以上 E2、E3 两步：修断言后 testViewStoresTheNativeFormAndKeepsTheSparkTypes 应当通过(它不依赖守卫);若仍失败，贴出断言消息里的视图定义原文，停下

./cycle/cycle.sh revert "SparkNativeDecimalAggregateTest,SparkDistinctAggregationTest" E1
# 只撤 E1(A、C 轮和 E2、E3、E4 不动),证明修过的视图断言能因"看不到原生形式"变红。期望：两个类都 RED,随后 REVERT OK
#   SparkDistinctAggregationTest:只有 testPlainAggregateIsUnchanged 失败(非 DISTINCT 的 sum 又是 spark_sum)
#   testViewStoresTheNativeFormAndKeepsTheSparkTypes 失败，消息里的视图定义含 spark_sum / spark_avg,不是因为括号或列名;
#   同时 testSum/AvgOfAtMost28Digits...、testWindowForm...、testPlanAggregates...、testArgumentOfColumnsAndConstants...、
#   testExactDecimalArithmeticIsExempt、testDecimalArithmeticThatCanRaise...(LEGACY 两条)、testRaisingArgument...(最后一条)、testDecimal32Arithmetic... 失败

./cycle/cycle.sh revert "SparkStatisticsEquivalentsTest,SparkTPCDSPlanTest" E4
# 只撤 1.4 节的统计(A、C 轮和 E1、E2、E3 不动)。期望：两个类都 RED,随后 REVERT OK
#   SparkStatisticsEquivalentsTest:只有 testCheckedSumHasTheStatisticsOfTheSumColumn 失败
#   SparkTPCDSPlanTest:只有 testQ4...、testQ11... 失败，消息里 push down 1、MultiCastDataSinks 个数不同(或 AGGREGATE 24 对 12、16 对 8),
#   就是 hpdev 第一次绿跑看到的失败;其余 5 个通过

./cycle/cycle.sh revert "SparkNativeDecimalAggregateTest,SparkTPCDSPlanTest" E5
# 只撤 1.4 节第二轮的参数加宽(A、C 轮和 E1–E4 不动)。期望：两个类都 RED,随后 REVERT OK
#   SparkNativeDecimalAggregateTest:只有 testDecimal32ArithmeticIsSummedAsDecimal64 失败
#   SparkTPCDSPlanTest:只有 testQ11... 失败(legacy push down 1,MultiCastDataSinks 0 对 1,最底层 sum(<n>: cast) 的参数是 DECIMAL32),
#   就是 hpdev 第二次绿跑看到的失败;q4、q59 等其余 6 个通过
```

### 8.3 绿与回归

```bash
./cycle/cycle.sh fe-ut "SparkNativeDecimalAggregateTest,SparkDecimalSumRollupMvTest,SparkTPCDSPlanTest,SparkDecimalFunctionAlignmentTest,SparkAnsiArithmeticRewriteTest,SparkTryFunctionVersionTest,SparkFunctionSemanticsTest,SparkStatisticsEquivalentsTest,SparkDistinctAggregationTest,SparkQueryExtTest,DistinctAggGuardTest,SparkDialectHooksGateTest" e1-green
# 期望:全部 0 失败;SparkNativeDecimalAggregateTest 15/0,SparkDecimalSumRollupMvTest 1/0,SparkTPCDSPlanTest 7/0;SparkStatisticsEquivalentsTest 和 SparkDistinctAggregationTest 也要加进这条的类列表(见下一行)
./cycle/cycle.sh fe-ut "**/connector/parser/spark/**/*Test,**/sql/plan/*Test,**/sql/optimizer/statistics/**/*Test,**/sql/optimizer/rule/**/*Test,**/sql/optimizer/rewrite/**/*Test" e1-wide
# 期望:0 失败(原生方言的计划不变:新代码只在 Spark 方言的 spark_sum/spark_avg 上触发)
./cycle/cycle.sh checkstyle
# 期望:0 violations,BUILD SUCCESS
```

`SparkTPCDSPlanTest` 的 q4、q11 会把两边的 AGGREGATE 节点打印在日志里(`<名字> <模式> push down <0|1>` 开头的段落),失败消息开头也有同样内容。如果 q4、q11 在 push down 1 时仍然 AGGREGATE 翻倍、`MultiCastDataSinks` 为 0,把这两段节点打印和 CTE 部分的计划贴给需求负责人，停下，不要放宽断言。如果 `testQ4/Q11...` 只在 ANSI 下失败(消息里有 `spark_sum`),说明 1.3 节的豁免没有覆盖实际参数：把失败消息里 ANSI 计划中 `spark_sum(` 的参数原文贴给需求负责人，指出挡住的节点(预期只会是 `spark_decimal_check`、`spark_decimal_divide` 或 CAST 之一),停下，不要放宽条件。如果 `testQ4/Q11/Q59...` 在绿的树上以其他方式失败，先看失败消息里的计划：若 AGGREGATE 个数相同、只是骨架里 join 次序或扫描次序不同，或者 mode 1 下原生自己没有下推，就停下报给需求负责人，不要放宽断言(R-6)。如果 `SparkDecimalSumRollupMvTest` 失败，看计划是否仍扫描 `b6_sales`、是否出现 `spark_sum`,同样停下报告。

### 8.4 构建与部署

```bash
./cycle/cycle.sh build e1fix
# 期望：打印 fe-core-4.1.jar、fe-grammar-spark-4.1.jar、starrocks_be 的 sha 前缀;只有 fe-core 变了
# 写"待部署确认 e1fix",需求负责人回复"同意部署 e1fix"之后:
./cycle/cycle.sh deploy e1fix
./cycle/cycle.sh status        # 集群 fe-core 的 sha 与 stage/e1fix 一致，进程启动时间晚于制品
```

### 8.5 部署后单独确认(每次只跑一条)

部署后 FE 重启，统计缓存是冷的：先各跑一次预热(结果忽略),再计时。计时都用 `cycle/sql/sum/` 下关了 advisor 的文本。

```bash
# (1) 计划:LEGACY、ANSI 三条都下推、与原生同形(q4、q11 的 ANSI 参数是 P7 豁免的形状)
for q in q4 q11 q59; do ./cycle/cycle.sh query native cycle/sql/sum/$q-explain.sql > /dev/null; done   # 预热统计缓存
for q in q4 q11 q59; do for m in native legacy ansi; do
  echo -n "$q $m AGG="; ./cycle/cycle.sh query $m cycle/sql/sum/$q-explain.sql | grep -cE '^ *\|?.*[0-9]+:AGGREGATE'; done; done
for q in q4 q11 q59; do for m in legacy ansi; do
  echo -n "$q $m spark_sum="; ./cycle/cycle.sh query $m cycle/sql/sum/$q-explain.sql | grep -c 'spark_sum'; done; done
#   期望:
#     AGG:三条语句各自三种模式相同(c5fix 上 q59 native 4、legacy 2)
#     spark_sum:legacy、ansi 三条都是 0;ansi 的 q4、q11 若大于 0,把该计划里 spark_sum( 的参数原文贴给需求负责人，停下
#   以上依赖需求负责人补的 cycle/sql/sum/{q4,q11,q59}-explain.sql;文件不在就停下报告
# (2) 计时：三条语句 × 三种模式，各 2 次
for q in q4 q11 q59; do for m in native native legacy legacy ansi ansi; do
  echo -n "$q $m "; ./cycle/cycle.sh query $m cycle/sql/sum/$q.sql | tail -1; done; done
#   期望:LEGACY、ANSI 三条都 ≤ 原生的 1.3 倍(options.md 第 0 节：原生 q4 2.39s、q11 1.93s、q59 1.7s;
#         修复前 LEGACY 6.2–6.6s、3.4–3.6s、5.4s)
# (3) 行数核对(各一次)
for q in q4 q11 q59; do for m in legacy ansi; do echo -n "$q $m "; ./cycle/cycle.sh query $m cycle/sql/sum/$q.sql | wc -l; done; done
#   期望：与原生的行数相同(各自 `query native ... | wc -l`)
```

### 8.6 test/sql

```bash
./cycle/cycle.sh sql sql/test_spark_decimal_sum_avg
# 期望:Ran 1,OK;没有 FAIL/ERROR 行
```

第 3 版:`mv_b6` 一段的 avg 期望已改成原生的 8 位小数(R-11),与 hpdev 上这次实际输出一致。失败时先看是哪一段：前半段(b6_t、b6_r、类型边界)的值两条路径相同，失败说明格式或环境问题;`print_hit_materialized_view` 为 False 说明 Spark 查询没有命中 rollup 物化视图;b6_rand 段的不一致计数不为 0 说明新旧写法有逐位差异——这三种都停下报给需求负责人，附 `cycle-test_spark_decimal_sum_avg.log` 里的差异块。

### 8.7 harness 与 TPC-DS

```bash
/usr/local/devstack/hpdev-scripts/hpd.sh harness     # 四组全量，和 5b 一样
#   期望：与 5b 的基线比，新增的不一致为 0
# 需求负责人改好 tpcds/config.sh(run4,只测 v0 和 v2)之后:
./tpcds/run-all.sh all
#   期望:Spark 两种模式对真 Spark 的不一致为 0;原生门禁 v2/v0 ≤ 1.02
```

### 8.8 建议的提交(不 push)

1. `[Enhancement] Run the Spark DECIMAL sum and avg of at most 28 digits as native aggregates with a final check`:六个主代码文件(含 `SparkRaisingFunctions` 的拆分、`SparkFunctionRewriter` 的可见性和 `SparkStatisticsEquivalents` 的统计)、`SparkNativeDecimalAggregateTest`、`SparkStatisticsEquivalentsTest`、`SparkDistinctAggregationTest`、`SparkDecimalSumRollupMvTest`、`SparkTPCDSPlanTest`、四个改断言的测试类、`test/sql/test_spark_decimal_sum_avg`;
2. `[Doc] Document the native Spark DECIMAL sum and avg`(docs/en;也可以并进 1);
3. 审计材料(`toggle-fixes-e.py`、`cycle.sh`、本报告)按项目惯例单独提交或留在草稿目录，由需求负责人定。
