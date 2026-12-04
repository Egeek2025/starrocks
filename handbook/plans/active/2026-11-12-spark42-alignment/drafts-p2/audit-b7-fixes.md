# 第 7 批审计报告：修复 P9、P10、P3(R1、R2、R3)与 BE 退出(R4)

审计代理 2026-11-19。基线：工作树 `port41`,分支 `feature/spark-sql-dialect-4.1`,HEAD `6f1bbe86a86`(hpdev 上部署的 e1fix)。改动都留在工作树，没有提交，没有编译、没有跑单测(按分工由实施者在 hpdev 上跑)。施工说明见 `batch7-fixes.md`,期望值见 `b7/spark-expected.md`。

**第 2 版(2026-11-19 晚)**:按 hpdev 8.3 绿跑(`fe-ut-f1-green.log`,128 条中 4 条失败)修了 2 条断言和 1 处主代码，并按施工说明第 5 节新增 R4(BE 遇到通配 DECIMAL 返回类型时报错而不退出)。改动见第 9 节;清单(第 8 节)已整体更新，第 9.6 节写明要重做哪几步。

## 0 先报：hpdev 的 BE 在审计取证时宕了(需要人处理)

R3 取证时我在原生方言跑了一条只读查询，模拟"视图里存下来的 `spark_string_to_decimal`":

```
select spark_string_to_decimal(s, 0) x from (select '1.5' s) t;
ERROR 1064 (HY000): Backend node not found. Check if any backend node is down.backend: [200.100.152.126 alive: true inBlacklist: true]   (51.5 s)
```

之后 `select count(*) from (select 1 a union all select 2) t` 报 `alive: false inBlacklist: true`,只走 FE 的 `select 1` 正常。BE 在这条查询里退出，到我交报告时仍未恢复。我按规则没有重启任何服务。**请需求负责人安排人工恢复 BE**;实施者清单第 8.4 步的 `deploy f1fix` 会重启容器，但部署要先经过"同意部署"。

这条查询本身就是 R3 的证据：返回类型是通配的 `decimal128(-1, -1)`(同一表达式的 `typeof` 查询返回这个值),BE 拿到它就退出了。所以 e1fix 上任何 Spark 方言视图，只要里面有 `cast(<字符串列> as decimal(p,s))`,查询它都会让 BE 退出。修复只对新建的视图生效(见 7.1 节 D1)。

## 结论先行

| 项 | 根因(代码证据) | 修法 | 改到的原生文件 |
|---|---|---|---|
| R1 `typeof(<聚合>)` | `FunctionAnalyzer.getAdjustedAnalyzedFunction`(`FunctionAnalyzer.java:1007-1020`)在分析 typeof 时就把参数换成类型字符串字面量;`SelectAnalyzer` 到第 126 行(`analyzeAggregations`,收集在第 599 行)才从 select 列表收集聚合，这时聚合已经不在了，于是不算聚合查询，每行输出一行。原生方言同样如此(e1fix 实测 3 行),施工说明要求原生行为不变 | Spark 方言在 `beforeVisit` 里，把参数含聚合的 `typeof` 换成 `if(count(*) IS NULL, '<类型>', '<类型>')`(新类 `SparkTypeOf`)。不带 GROUP BY 时是全局聚合，空输入也是 1 行;带 GROUP BY 时仍然每组 1 行。参数本身不保留，和 Spark 一样不会被求值 | 无 |
| R2 Spark 会话里的 `CREATE MATERIALIZED VIEW` | Spark 语法里没有 MATERIALIZED,`SparkDialect.parse` 解析失败后走 `DialectDowngradePolicy.rollback`,整条语句由 StarRocks 解析器解析，节点不带 Spark 方言上下文 | 方案 (b):选项仍由 StarRocks 解析器读;AS 后面的查询按 StarRocks 解析器给出的位置截出来，用 Spark 解析器重新解析，带上建视图那一刻的语义快照(新类 `SparkMaterializedViews`,接在 `SparkDialect.parse` 的降级分支上)。语句标成 `ParsedDialect.SPARK`。原始定义也存成 StarRocks SQL(见 2.3 节) | `MaterializedViewAnalyzer`:加 1 个钩子，判断 `ParsedDialect.SPARK` |
| R3 视图里钉住的返回类型 | 钉住的类型(`FunctionCallExpr.sparkPinnedReturnType`)不会写进视图 SQL(`AST2StringVisitor.visitFunctionCall`)。参数上的隐式 CAST 同样不写(`visitCastExpr` 第 1312 行)。所以重新分析时，按参数选出的是通配返回类型，或者第一个重载。第 2 版补:DECIMAL `+ - *` 的第一种形状(`spark_decimal_check`)不钉类型，它的 Spark 类型全靠隐式 CAST,同样丢失(9.2 节) | 打印钉住的调用时，写成 `CAST(CAST(f(<参数按首次分析的类型>) AS T) AS T)`,同一个 CAST 连写两次作为标记;分析外层 CAST 时把 T 重新钉回调用(新类 `SparkPinnedReturnTypes`)。第一种形状的 4 个 CAST 改为显式(`SparkFunctionRewriter.storedCastTo`) | `AST2StringVisitor`、`ExpressionAnalyzer.visitCastExpr`:各加 1 个钩子 |
| docs/en 第 88 行 | — | 已按修复后的行为改写(第 6 节) | — |
| R4 BE 遇到通配 DECIMAL 返回类型时退出(第 2 版) | `spark_string_to_decimal` 用返回类型的 precision/scale(-1,-1)建列;按代码推断，退出发生在格式化这一列的值时(9.4 节) | Spark 方言 BE 文件里加 `check_spark_decimal_return_type`,在 `spark_string_to_decimal` 和 Spark DECIMAL `+ - * /` 的入口检查，返回带函数名、提示重建的错误 | 无(只改 BE 的 Spark 文件) |

R1–R3 都只在新分析的语句、新建的对象上生效。已建的视图和物化视图行为不变，不需要迁移(第 7 节 D1 列了旧对象还留着的问题)。TPC-DS 的计划和统计不受影响(5.1 节),本批不需要跑 run5。

## 1. R1:`typeof(<聚合>)`

### 1.1 根因

- `FunctionAnalyzer.java:1007-1020`:`typeof` 只有一个参数时，把参数类型写成 `StringLiteral`(Spark 方言用 `SparkTypeNames.simpleString`),再用 `node.setChild(0, newChildExpr)` 换掉原参数。函数被改成 `typeof_internal(VARCHAR)`,随后在常量折叠里变成常量。
- `SelectAnalyzer.analyze`:第 91 行先分析 select 列表，第 126 行才调用 `analyzeAggregations`。后者在第 599 行用 `ExprUtils.isAggregatePredicate` 收集聚合，而 typeof 的参数已经被换掉，收集不到;`AnalyzerUtils.isAggregate(空, 无 GROUP BY)` 为假，所以不建聚合节点。
- e1fix 实测(只读,`cycle.sh query`,三行的 UNION):原生、LEGACY、ANSI 都返回 3 行 `bigint`。`explain select typeof(count(*)), count(*) …` 有 `1:AGGREGATE (update finalize)`,投影是 `<slot 9> : 'bigint'`:带了别的聚合时，查询本来就是聚合查询。

所以确实是"typeof 的常量折叠把聚合吞掉了"。不过折叠发生在分析期，不在优化器里，因此修复也放在分析期。

### 1.2 修法

`SparkDialectHooks.beforeVisit`(它在参数分析完、typeof 自身被访问之前运行)里新增一个分支，调用 `SparkTypeOf.keepAggregation`:

- 条件：Spark 方言的 `typeof`,只有一个参数，参数里有非窗口的聚合调用(`isAggregateFunction`,就是 `SelectAnalyzer` 收集时用的那个判定)。
- 替换结果:`if(count(*) IS NULL, '<Spark 类型名>', '<Spark 类型名>')`,所有节点都已分析、不带方言上下文。`count(*)` 让语句成为聚合查询。
- 为什么丢掉原参数、改用 `count(*)`:Spark 在优化器里折叠 typeof,随后裁掉没人用的聚合，所以 `typeof(sum(cast(s as int)))` 在 ANSI 下不会去求 `cast`。保留原参数的话，ANSI 下会多报错。
- e1fix 只读取证(LEGACY):`explain select if(count(*) is null, 'bigint', 'bigint') from <三行 UNION>` 得到 `1:AGGREGATE (update finalize)`、`output: count(*)`、`group by: `、`<slot 9> : if(8: count IS NULL, 'bigint', 'bigint')`;加上 `where k > 100` 后返回 1 行。
- 列名在解析期就由 `SparkOutputNaming` 定好了，仍然是 `typeof(count(1))`。
- 原生方言不会进入这个钩子(`isSparkExpr` 的闸门),行为不变。

### 1.3 连带变化(都和 Spark 一致，或者是已有的差异)

- 原来能跑的 `where typeof(count(*)) = 'bigint'`,现在和 Spark 一样报"WHERE 里不能有聚合"。
- 原来能跑的 `select typeof(sum(v)), k from t`(没有 GROUP BY),现在和 Spark 一样报 k 不在分组里。
- `select distinct typeof(count(*)) from t` 现在报 SR 的 "cannot combine SELECT DISTINCT with aggregate functions without GROUP BY",Spark 返回 1 行。这和已有的 `select distinct count(*)` 差异相同(见 7.2 D5)。

## 2. R2:Spark 会话里的 `CREATE MATERIALIZED VIEW`

### 2.1 根因

- Spark 语法文件里没有 `MATERIALIZED`(audit-b6-sum.md R-11 的证据 1)。`SparkDialect.parse` 捕获到 `ParsingException` 后，调用 `DialectDowngradePolicy.rollback` → `SqlParser.parseWithStarRocksDialect`,整条语句(包括查询)都成了 StarRocks AST。
- `MaterializedViewAnalyzer` 第 427 行用 `AstToSQLBuilder.toSQL` 生成 `viewDefineSql`,第 433 行把原文截出来作为 `originalViewDefineSql`。刷新时用 `SqlParser.parseInternal` 解析 `viewDefineSql`(`MVRefreshProcessor.java:493`);在 Spark 会话里,`parseInternal` 走的是 StarRocks 解析器(`SqlParser.java:102`)。所以只要存下来的是 Spark 分析后的 SQL,刷新就会按固化的语义执行，这和 5b 的视图是同一条路。

### 2.2 方案对比

| | (a) 在 Spark 语法里支持 `CREATE MATERIALIZED VIEW <StarRocks 选项> AS <Spark 查询>` | (b) 降级时只把 AS 后面的查询交回 Spark 解析器(**选这个**) |
|---|---|---|
| 选项语法 | 要在 Spark 语法里重写一遍 StarRocks 的物化视图选项：列和注释、索引、`PARTITION BY`(含 `date_trunc`/`str2date` 校验)、`DISTRIBUTED BY`、`REFRESH`(ASYNC START/EVERY、MANUAL、IMMEDIATE/DEFERRED、INCREMENTAL)、`ORDER BY`、`PROPERTIES`;`AstBuilder.visitCreateMaterializedViewStatement` 的约 150 行校验也要复制一份到 `SparkStatementBuilder`;以后 StarRocks 改选项时两边会走样 | 选项仍由 StarRocks 解析器读，天然与原生一致 |
| 改动量 | 语法文件和词法(新关键字可能和 Spark 已有规则冲突)、要重新生成语法、构建器、撤改脚本要动语法(参考 C6 的复杂度) | 新类 `SparkMaterializedViews`(约 60 行逻辑),`SparkDialect` 改 1 行 |
| 查询的位置 | 语法直接给出 | 用 StarRocks 解析器记录的 `queryStartIndex`/`queryStopIndex`(`AstBuilder.java` 中 `visitCreateMaterializedViewStatement`,也是 `MaterializedViewAnalyzer` 截原文用的那对位置),在同一段 SQL 文本上截取 |
| 与 5b 的关系 | 同 (b) | 查询按 Spark 方言分析，存下的 `viewDefineSql` 是分析后的 StarRocks SQL(`spark_*` 函数和 eval_mode 常量都已写定),刷新和查询改写都按它执行，与视图固化机制相同 |

选 (b) 的理由：选项部分完全复用原生解析，没有重复，改动只在 Spark 文件里，外加一个钩子。Spark 本身没有物化视图，所以选项语法没有"Spark 写法"需要对齐。

### 2.3 与视图不同的一点：原始定义也要存 StarRocks SQL

视图的原文只用来显示(SHOW CREATE VIEW)。物化视图的原文还会被引擎重新解析:`MaterializedView.initDefineQueryParseNode`(第 3452 行)用 StarRocks 方言解析 `originalViewDefineSql`,结果用于基于文本的查询改写(`CachingMvPlanContextBuilder.getAstKeysOfMV`,`enable_materialized_view_text_match_rewrite` 默认打开)和 ADD/DROP COLUMN(`AlterMVClauseAnalyzerVisitor`)。

如果原文保留 Spark 文本:

- 文本改写会把 `avg(v)` 按原生 avg 解析。这时一条原生查询 `select k, avg(v) … group by k` 能按文本命中这个 Spark 物化视图，读出 6 位小数的 Spark 结果，等于改变了原生方言的结果。
- ADD/DROP COLUMN 会用原生语义重写定义。

所以 `MaterializedViewAnalyzer` 在 `ParsedDialect.SPARK` 时调用 `SparkDialectHooks.freezeMaterializedViewDefinition`,把 `originalViewDefineSql` 也设为 `inlineViewDef`。代价是 `SHOW CREATE MATERIALIZED VIEW` 显示的是存下来的 StarRocks SQL,不是输入的原文(待确认，见 7.2 D3)。

### 2.4 保持原状的三种情况(语句照旧按原生分析)

- 同步物化视图(既没有 `DISTRIBUTED BY` 也没有 `REFRESH`,对应 `CreateMaterializedViewStmt`,是 rollup 索引):它的分析只接受原生聚合，Spark 形式的 `spark_decimal_check(...)` 会被拒绝。
- `refresh_mode` 不是 pct 的(incremental):IVM 改写会对查询 AST 再分析一次，Spark AST 重复分析的风险没有验证过。
- Spark 解析器读不了的查询：这和过去整条语句降级的处理相同。

这三种是否改为报错，列为待决定 D4。

### 2.5 已建的物化视图

不受影响：判断只在建视图的那一次解析里做，已存的定义本来就是原生 SQL。所以没有迁移。旧的 `mv_b6` 一类要重建才能拿到 Spark 语义(docs/en 已写明)。

## 3. R3:视图里钉住的返回类型

### 3.1 钉住返回类型的 `spark_*` 函数清单(设置 `setSparkPinnedReturnType` 的全部位置)

| 函数 | 位置 | 钉住的类型 | e1fix 现状(在原生方言直接执行视图里存下的形式) |
|---|---|---|---|
| `spark_cast_integral` | `SparkFunctionRewriter.java:354`(`replaceSparkCastIntegral`) | TINYINT/SMALLINT/INT/BIGINT 目标(16 个重载只在返回类型上不同) | 选到第一个重载 TINYINT:`typeof(spark_cast_integral(cast(300 as int), 0))` = `tinyint`,`cast(… as int)` = **44**(值错，不报错);外层用户 CAST 盖住了列的类型 |
| `spark_cast_decimal` | `SparkFunctionRewriter.java:482`(`decimalCastFunction`) | DECIMAL(p,s) 目标;注册的返回值是 DECIMAL128 通配 | `Resolved function spark_cast_decimal has wildcard decimal as argument type` |
| `spark_string_to_decimal` | `SparkTypeCoercion.java:216` | DECIMAL(p,s) 目标 | 返回类型 `decimal128(-1, -1)`;**查询时 BE 退出**(第 0 节) |
| `spark_decimal_add`、`spark_decimal_subtract`、`spark_decimal_multiply`、`spark_decimal_divide` | `SparkFunctionRewriter.java:1188`(`sparkDecimalFunction`:除法，以及需要精度调整的 `+ - *`) | Spark 结果类型 | `spark_decimal_divide`、`spark_decimal_multiply` 都报 wildcard(实测);add/subtract 走同一函数，按代码推断相同 |

batch 6 的 avg 除法(`spark_decimal_divide(<检查过的 sum>, CAST(count AS DECIMAL128(19,0)), mode)`)没有钉类型，靠 `SparkDecimalFunctions.rectifyFunction` 按参数定型，不在这张清单里，行为不变。

### 3.2 修法

1. **打印**(`SparkPinnedReturnTypes.print`,钩子在 `AST2StringVisitor.visitFunctionCall` 开头，闸门是 `node.getSparkPinnedReturnType() != null`,原生调用不会有这个字段):钉住的调用写成 `CAST(CAST(f(args) AS T) AS T)`。
   - 参数按首次分析的类型写出：参数上的隐式 CAST(操作数的 DECIMAL128 加宽、整数转换的 BIGINT 源)写成显式 CAST;不是 TINYINT 的整数字面量写成 CAST(例如 `spark_cast_decimal` 的 p、s 是 INT,StarRocks 解析器会把短整数字面量读成 TINYINT)。
   - 同一个 CAST 连写两次是标记。用户和 Spark 类型强制写的 CAST 都只有一层，所以不会被误认为钉住的类型。
2. **重新分析**(`SparkPinnedReturnTypes.restore`,钩子在 `ExpressionAnalyzer.visitCastExpr`,闸门是"子节点是 CAST、孙节点是函数调用"):外层 CAST 被分析时，如果内层 CAST 的类型与它相同、内层的子节点是清单里的函数、并且还没有钉类型，就把 T 钉回去，再用首次分析的那条路径(`SparkDialectHooks.resolvePinned`)重新解析。因为参数类型和首次分析相同，选到的重载和具体返回类型也相同。两层同类型的 CAST 在计划期由 `ReduceCastRule` 去掉(先去掉重复的 CAST,再去掉同类型的 CAST)。
3. avg 除法与一般除法的撞车(audit-b6 1.2 节提到过)也一并解决了：一般除法即使除数是 DECIMAL(19,0),也带标记，会被重新钉回 Spark 的除法类型，不会按 avg 定型;avg 除法没有标记，照旧由参数定型。

### 3.3 与"由参数定型"(施工说明给的另一种修法)的比较

只看参数推不出 `spark_cast_integral` 的目标、`spark_string_to_decimal` 的目标，也区分不开 avg 除法和除数为 (19,0) 的一般除法。另外，视图文本里不保留隐式 CAST,整数字面量和 TINYINT 列也就分不开。所以选了"把类型写进文本"。

### 3.4 已建的视图

已建的视图没有标记，行为不变：仍然报 wildcard、得到 TINYINT 的值，或者让 BE 退出。唯一的例外是用户自己写了 `cast(cast(x as int) as int)` 这种两层同类型 CAST、并且内层是 `spark_cast_integral` 的视图，它会被改对。要不要处理旧视图，见 D1。

## 4. 测试清单

撤改项(`plan-audit/toggle-fixes-f.py`,每一项 off 之后都能编译;F6、F7 是第 2 版加的):

| 项 | 撤掉什么 |
|---|---|
| F1 | `beforeVisit` 里的 `SparkTypeOf.keepAggregation` 调用，换成 null |
| F2 | `SparkDialect.parse` 降级分支里的 `adoptSparkQueries`,直接返回 StarRocks 的语句 |
| F3 | `freezeMaterializedViewDefinition` 的方法体(void,清空) |
| F4 | `AST2StringVisitor` 的打印闸门，换成 `if (false /* REVERTED … */)` |
| F5 | `restorePinnedReturnType` 的方法体 |
| F6 | BE 的两处 `RETURN_IF_ERROR(check_spark_decimal_return_type(...))`(R4) |
| F7 | `SparkFunctionRewriter.storedCastTo` 的 `setImplicit(false)`(R3 第一种形状) |

### 4.1 FE 单测

| 类 | 用例 | 内容 | 撤改后 |
|---|---|---|---|
| `SparkTypeofAggregateTest`(新) | `testTypeofOfAnAggregateWithoutGroupByIsAGlobalAggregation` | LEGACY、ANSI:`typeof(count(*))`;`typeof(sum(v)), typeof(avg(v)), typeof(max(v))` 为 `decimal(17,2)`、`decimal(11,6)`、`decimal(7,2)`;`where k > 100`;`typeof(count(*)), count(*)`。计划里有 AGGREGATE,所有 `group by:` 行为空 | 撤 F1 红(前三条没有 AGGREGATE) |
| | `testTheArgumentOfTypeofIsNotEvaluated` | ANSI `typeof(sum(cast(s as int)))`:全局聚合，投影是 `if(<n>: count IS NULL, …)`,计划里没有 `spark_string_to_int`;类型为 `bigint`(第 2 版按真实计划改，见 9.3) | 撤 F1 红 |
| | `testGroupByKeepsOneRowPerGroup` | 带 GROUP BY:有 AGGREGATE,类型正确 | 绿(防回归) |
| | `testNativeDialectIsUnchanged` | StarRocks 方言 `typeof(count(*))`:计划里没有 AGGREGATE(与 e1fix 原生 3 行一致) | 绿(防回归) |
| `SparkMaterializedViewDialectTest`(新) | `testSparkSessionAnalyzesTheQueryInTheSparkDialect` | LEGACY 建 `sum(v) s, avg(v) a`:列类型 (17,2)、(11,6);定义里有 `spark_decimal_check(`、`spark_decimal_divide(`;`originalViewDefineSql` 等于 `viewDefineSql`;按刷新的方式解析定义(`parseInternal`),在 LEGACY、ANSI 两个会话里规划，计划里都有 `spark_decimal_divide`、(11,6) | 撤 F2 红(类型);只撤 F3 红(原始定义) |
| | `testAnsiMaterializedViewStaysAnsiInALegacyRefresh` | ANSI 建 `10 div a d, nvl('1', 1) c`:c 是 BIGINT,定义里有 `spark_int_divide(`;在 LEGACY 会话里按刷新的方式解析、分析存下的定义,`spark_int_divide` 的最后一个参数是常量 1,计划里有 `spark_int_divide`(第 2 版改，见 9.1) | 撤 F2 红 |
| | `testLegacyMaterializedViewStaysLegacyInAnAnsiSession` | LEGACY 建 `nvl('1', 1)`:c 是字符串，定义里没有 bigint | 绿(防回归，原生解析碰巧同型) |
| | `testTheOptionsKeepTheStarRocksSyntax` | `distributed by … buckets 2 refresh deferred manual properties(...)`:语句是 `ParsedDialect.SPARK`,选项都在 | 撤 F2 红 |
| | `testNativeSessionMaterializedViewIsUnchanged` | 原生方言建 avg:scale 8,定义里没有 `spark_` | 绿(防回归) |
| `SparkPinnedReturnTypeViewTest`(新) | `testLegacyViewKeepsThePinnedTypes`、`testAnsiViewKeepsThePinnedTypes` | 12 列:b7 的 `v / w`、`cast(i as tinyint)`、`v * w`(typeof 为 `decimal(13,8)`、`tinyint`、`decimal(13,2)`),加上 `cast(b as int)`、`cast(d as int)`、`cast(v as int)`、`cast(v as decimal(9,1))`、`cast(s as decimal(9,3))`、`x ± x`、`x * x`、`x / w`(x 为 DECIMAL(38,10))。定义里有标记;两种 ANSI 会话下，视图列的 typeof 都等于直接写表达式的 typeof;Spark 与 StarRocks 两种方言下，视图列类型、按存储 SQL 重新分析的列类型都等于首次分析的类型，且每个钉类型调用的(类型、函数返回类型)相同;两种方言都能出计划 | 撤 F4 红(没有标记、通配类型或 TINYINT 重载);只撤 F5 红(列类型对，调用的类型不对，计划报 wildcard) |
| | `testEveryPinningFunctionIsCovered` | LEGACY 和 ANSI 两次的首次分析，合起来覆盖清单里全部 7 个函数，并且都带钉住的类型 | 绿(覆盖面的守卫) |
| `SparkNativeDecimalAggregateTest`(改) | `typeOf` 辅助方法 | 兼容 R1 的 `if` 形式(取第 1 个分支) | 不变绿 |

### 4.2 按文本匹配的断言：真实样本与推断(只读取证都在 e1fix 上)

| 断言 | 依据 |
|---|---|
| `:AGGREGATE`、空的 `group by:` 行、`output: count(*)` | **真实样本**:`explain select typeof(count(*)), count(*) …` 和 `explain select if(count(*) is null, …) …`(LEGACY,NORMAL) |
| 计划里没有 `spark_string_to_int` | **推断**:按 `SparkTypeCoercion` 的函数名;替换后计划里不会出现该参数 |
| 物化视图定义里有 `spark_decimal_check(`、`spark_decimal_divide(`、`spark_int_divide(`、`, 1)` | **推断**:同一个 `AstToSQLBuilder` 打印规则;5b 视图测试和 batch 6 的视图测试在 hpdev 上已用这些子串通过 |
| verbose 计划里有 `DECIMAL128(11,6)`(或 DECIMAL64),`spark_int_divide\[\([^;]*, 1\); args` | **按格式推断**:verbose 中调用的格式 `name[(args); args: …; result: DECIMAL64(13,8); …]` 是真实样本(`explain verbose` 的 `spark_cast_decimal[(1.00, 7, 2, 1); args: …`、`spark_decimal_divide[… result: DECIMAL64(13,8)`);`spark_int_divide` 这一条没有取到样本 |
| 定义里有 `cast\(cast\(spark_decimal_divide\(` | **推断**:由本批的打印代码决定(转小写后)。没能在集群上建视图取样(禁止 DDL) |
| 视图列 typeof `decimal(13,8)` / `tinyint` / `decimal(13,2)` | **Spark 实测**(b7/spark-expected.md);LEGACY 下 SR 现状由 `explain verbose` 取证，结果类型正是 `DECIMAL64(13,8)`、TINYINT、`DECIMAL64(13,2)` |

### 4.3 test/sql

- **新建** `test/sql/test_spark_b7_fixes/{T,R}`,由审计代理 scratchpad 里的生成脚本生成，不是仓库文件:
  - LEGACY、ANSI 各跑一遍 b7 的 4 条 typeof;
  - v7(LEGACY 建)和 v7a(ANSI 建)的 typeof 和值，在 Spark 和原生方言各查一次,v7 还在 ANSI 会话里查;
  - `mv_b7`(b6_t 的 10 行,LEGACY 建,sum/avg):刷新后是 `1.666667` 等 6 位小数，类型 `decimal(17,2)`、`decimal(11,6)`;切到 ANSI 后 `force` 刷新，结果不变;原生方言再查一次;
  - `mv_b7_ansi`(ANSI 建 `nvl('1', 1)`,LEGACY 刷新):typeof 是 `bigint`;
  - `mv_b7_div`(LEGACY 建 v7 的三列，在 ANSI 会话刷新):值和类型同 v7。
  - 期望值全部取自 Spark 实测:b7/spark-expected.md、sum-pushdown/spark-expected.md、batch5b-T5.md §6 第 6、7 行。
  - **推断的部分**:R 文件里数值的打印格式(按已有的 R 文件);`refresh materialized view mv_b7 force with sync mode` 的语法(StarRocks 文档里的写法，hpdev 上没有试过)。
- **改** `test_spark_decimal_sum_avg`:两种模式的两条 typeof 改回直接套聚合(`select avg(e), typeof(avg(e)) from b6_r where g = 6;`,以及类型边界那条 5 列 typeof,文本取自 progress-b6 记录的原 SQL);`mv_b6` 的 avg 改回 6 位(`1.666667`、`-1.666667`、`0.025000`);T 文件里那行 R4 注释同步改写。改动共 4 条 SQL、4 行结果、1 行注释。

### 4.4 本机自测(不涉及编译)

- `toggle-fixes-f.py`:
  - `off` → 再次 `off`(幂等)→ `on`;
  - F1 到 F5 逐项 off/on;
  - `off F2 F4` → `on`。
  - 以上三种跑完，三个被改动的文件 sha1 都与改动前一致:`SparkDialectHooks.java` `582e2cdf6da9d34ceaae547f2e06c5aae098a0a9`,`SparkDialect.java` `e996c445495e78220447c537893b88e92d7da520`,`AST2StringVisitor.java` `71ff278535ca1dcd15a3d05c22aad134e99efa9d`。
- 四个脚本按 cycle.sh 的顺序跑一轮(off:A、C、E、F;on:F、E、A、C),fe/be/gensrc 下所有被跟踪和被修改的文件 sha1 全部一致,`grep -rln REVERTED` 为空。
- `bash -n cycle.sh` 通过;"按项拆分"的解析在本机用 4 组输入测过(空、`E2`、`F1 F3`、`E1 F2`),非法项能被拒绝。
- `sync` 的文件列表按 cycle.sh 的 PREFIXES 在本机算出来是 16 个(第 8.0 节)。

## 5. 风险

- **5.1 计划和统计**:三项都不改直接查询的计划。
  - R1 只影响参数含聚合的 typeof(TPC-DS 没有)。
  - R2 只影响 Spark 会话里新建的物化视图。
  - R3 只改视图和物化视图的 SQL 文本;重新分析时多出的两层同类型 CAST 被 `ReduceCastRule` 去掉，参数上原来的隐式 CAST 变成显式 CAST,但目标类型相同，`visitCastOperator` 给出的行宽也相同。
  - 所以 q4、q11、q59 的 CTE 复用/内联判断和聚合下推都不变(以上是按代码推断，需要实施者的 `fe-ut … wide` 和 `SparkTPCDSPlanTest` 确认)。Spark 视图上的查询，计划里 CAST 的隐式标记会有差别，没有找到依赖这个标记的规则。
- **5.2 R3 的打印用于所有 AST→SQL 的场景**(视图、物化视图定义、`ColumnIdExpr` 持久化、SPM、query dump、`toSqlWithoutTbl` 比较)。原生语句没有钉住的类型，这些场景下原生输出不变;Spark 语句两边用同一个打印规则，比较结果不变。
- **5.3 标记被误认**:只有"同一个 CAST 连写两次，并且里面是清单函数"才会触发。原生 SQL 里有人手写这种形状时，会被按 T 钉住(相当于用户自己声明了返回类型)。DECIMAL256 目标排除在外。
- **5.4 R1**:替换后会求 `count(*)`;第 1.3 节列出的三种连带变化。
- **5.5 R2**:
  - 语句标成 `ParsedDialect.SPARK`,和 Spark 的 CREATE VIEW 一样按大小写不敏感解析库名、表名。
  - 截出来的查询文本，节点位置是相对截出部分的，报错位置会偏。
  - 列名用 Spark 的命名规则(没写别名的列)。
- **5.6 R3 对 BE 的依赖**:重新分析后的参数类型、重载、返回类型都与首次分析相同，所以不新增 BE 行为。
- **5.7 撤改的全量轮**:会同时撤掉 A、C、E 轮。本批三个类在全量轮里可能多出与 A、C、E 有关的失败;要证明某一项本身，以逐项轮(8.2 的第 2 到 6 步)为准。

## 6. 文档(docs/en)

`docs/en/sql-reference/Spark_sql_dialect.md` 第 88 行改写为：
- 视图固化(原有内容);
- Spark 会话里 `CREATE MATERIALIZED VIEW`:选项用 StarRocks 语法，查询按 Spark 方言和当时的 ANSI 设置分析(例如 DECIMAL(7,2) 的 avg 是 DECIMAL(11,6));刷新和查询改写在任何会话里都按固化的定义执行;`SHOW CREATE MATERIALIZED VIEW` 显示存下的 StarRocks SQL;
- 同步物化视图、incremental、Spark 解析不了的查询，以及旧版本建的物化视图，仍按 StarRocks 分析，重建才能得到 Spark 语义;
- 存下的定义保留 Spark 函数的结果类型(DECIMAL `+ - * /`、转整数、转 DECIMAL);旧版本建的视图行为不变，需要重建。

docs/zh、docs/ja 没动(工作树里它们原本就有未提交的改动，不是本批的)。

## 7. 待决定

### 7.1 需要人或需求负责人处理

- **D0(紧急)hpdev BE 已宕**:见第 0 节。需要人工恢复，审计代理不能重启。恢复前，实施者清单里所有在集群上跑的步骤(8.4 之后)都无法进行。
- **D1 旧对象**:e1fix 及更早版本建的 Spark 视图里，凡是用到清单函数的，现在仍然有问题:`cast(<字符串列> as decimal)` 查询时 BE 退出;窄化整数转换得到 TINYINT 的值;DECIMAL 除法、需要精度调整的 `+ - *`、转 DECIMAL 报 wildcard。基于这些视图的物化视图，刷新也一样。修旧对象会改变已建视图和物化视图的行为，所以停在这里。
  - 选项:(i) 只写文档，要求重建(本批的做法);(ii) 另外对"单层用户 CAST 包着的 `spark_cast_integral`"按 CAST 类型钉回，这能修好旧视图里的整数转换，但会改变已建对象的结果;(iii) 在 BE 侧对通配的 DECIMAL 返回类型报错而不退出(BE 不在本批范围)。
  - 我倾向 (i) + (iii) 另开一项。
- **D2 BE 退出本身**:`spark_string_to_decimal` 拿到通配返回类型时 BE 会退出。这是 BE 的健壮性问题，建议登记 ISSUE(本批不改 BE)。

### 7.2 需要确认的取舍(已按推荐实现)

- **D3**:Spark 物化视图的 `SHOW CREATE MATERIALIZED VIEW` 显示存下的 StarRocks SQL(含 `spark_*`),与视图显示原文不同。理由见 2.3 节，保留原文会导致原生查询按文本误命中，以及 ADD/DROP COLUMN 按原生语义重写。
- **D4**:同步物化视图、`refresh_mode = incremental`、Spark 解析不了的查询，静默保持原生分析(与过去一致，docs/en 已写)。另一种做法是在 Spark 会话里报错。
- **D5**:`select distinct typeof(count(*))` 现在报 SR 的 DISTINCT + 聚合错误，与已有的 `select distinct count(*)` 差异相同;Spark 返回 1 行。


第 2 版补:D1 选了 (i)+(iii)、D2 按施工说明第 5 节在本批修(R4,9.4 节);docs/en 已写明旧视图和旧物化视图要重建。D0 的处理状态以需求负责人为准。

## 8. 给实施者的清单(第 7 批，第 2 版)

所有命令在 dev03 上、工作树 `/home/app/workspaces/starrocks/sr-worktrees/port41` 的 `$PLAN` 目录下执行(`PLAN=handbook/plans/active/2026-11-12-spark42-alignment/drafts-p2`),只用固定入口。`cycle.sh` 本身在 dev03 上跑，不同步。8.1–8.3 只用 hpdev 的单测容器，不依赖集群;8.5 之后需要 BE 已经恢复(D0)。

### 8.0 改动范围

同步列表应当是 21 个文件:

- `fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/` 下的 `SparkDialect.java`、`SparkDialectHooks.java`、`SparkMaterializedViews.java`(新)、`SparkPinnedReturnTypes.java`(新)、`SparkTypeOf.java`(新)、`function/SparkFunctionRewriter.java`(第 2 版);
- 原生 FE 文件(只加钩子):`fe/fe-core/src/main/java/com/starrocks/sql/analyzer/ExpressionAnalyzer.java`、`sql/analyzer/MaterializedViewAnalyzer.java`、`sql/formatter/AST2StringVisitor.java`;
- FE 测试：`fe/fe-core/src/test/java/com/starrocks/connector/parser/spark/` 下的 `SparkTypeofAggregateTest.java`(新)、`SparkMaterializedViewDialectTest.java`(新)、`SparkPinnedReturnTypeViewTest.java`(新)、`SparkNativeDecimalAggregateTest.java`;
- BE(第 2 版，都是 Spark 方言文件):`be/src/exprs/spark_decimal_cast.h`、`be/src/exprs/spark_string_functions.cpp`、`be/src/exprs/spark_math_functions.cpp`,测试 `be/test/exprs/spark_ansi_functions_test.cpp`;
- `$PLAN/plan-audit/toggle-fixes.py`、`toggle-fixes-c.py`、`toggle-fixes-e.py`、`toggle-fixes-f.py`。

test/sql 和 docs 不同步。发布包里 `fe-core-4.1.jar` 和 `starrocks_be` 都会变。

### 8.1 同步

```bash
./cycle/cycle.sh sync
./cycle/cycle.sh sync --check
# 期望:files 21(与 8.0 的列表一致),SYNC OK;不超过 50MB
```

### 8.2 先红(撤改即失败)

```bash
./cycle/cycle.sh revert "SparkTypeofAggregateTest,SparkMaterializedViewDialectTest,SparkPinnedReturnTypeViewTest"
# 期望：三个类都 RED,随后 REVERT OK(A、C、E 轮和 F1–F7 一起撤;F6 是 BE 的，不影响这一步)

./cycle/cycle.sh revert "SparkTypeofAggregateTest" F1
# 期望:RED;只有 testTypeofOfAnAggregateWithoutGroupBy…、testTheArgumentOfTypeof… 失败,
#   消息是 "no aggregate for select typeof(…) from t7";testGroupBy…、testNativeDialect… 通过

./cycle/cycle.sh revert "SparkMaterializedViewDialectTest" F2
# 期望:RED;testSparkSessionAnalyzes…、testAnsiMaterializedViewStaysAnsi…、testTheOptionsKeep… 失败;另外两例通过

./cycle/cycle.sh revert "SparkMaterializedViewDialectTest" F3
# 期望:RED;只有 testSparkSessionAnalyzes… 失败，消息是 originalViewDefineSql 与 viewDefineSql 不等;
#   testAnsiMaterializedViewStaysAnsi… 必须通过(刷新读 viewDefineSql,与 F3 无关，见 9.1)

./cycle/cycle.sh revert "SparkPinnedReturnTypeViewTest" F4
# 期望:RED;testLegacyView…、testAnsiView… 失败，第一条失败的断言是定义里没有 cast(cast(spark_decimal_divide(

./cycle/cycle.sh revert "SparkPinnedReturnTypeViewTest" F5
# 期望:RED;testLegacyView…、testAnsiView… 失败，失败的是 pinnedCalls 的断言(消息以 "q in the spark dialect:" 开头，
#   列表里 spark_decimal_divide 的类型是通配)。如果失败在 typeof 或列类型的断言上，贴出消息，停下

./cycle/cycle.sh revert "SparkPinnedReturnTypeViewTest" F7
# 期望:RED;testLegacyView…、testAnsiView… 失败，消息是 "m (view created with ansi=…": expected decimal(13,2) 但实际是 decimal(12,2)
#   (就是第一次绿跑看到的失败)

./cycle/cycle.sh revert-be "SparkAnsiStringCastTest.*" F6
# 期望:be-ut 里 SparkAnsiStringCastTest.stringToDecimalWithAnUnresolvedReturnTypeRaises FAILED,
#   随后 REVERT-BE OK。失败是断言不符(LEGACY 成功返回，或 ANSI 报的是 CAST_INVALID_INPUT),不能是编译错误或进程崩溃
```

### 8.3 绿与回归

```bash
./cycle/cycle.sh fe-ut "SparkTypeofAggregateTest,SparkMaterializedViewDialectTest,SparkPinnedReturnTypeViewTest,SparkNativeDecimalAggregateTest,SparkAnsiViewFreezeTest,SparkVersionAlignmentTest,SparkTypeCoercionResultTypeTest,SparkTypeCoercionFunctionTest,SparkDateArithmeticTest,SparkCurrentLikeTest,SparkDecimalSumRollupMvTest,SparkTPCDSPlanTest,SparkDialectHooksGateTest,SparkSemanticsUsageTest,SparkStatementDialectGuardTest,SparkAnsiArithmeticRewriteTest,SparkStatisticsEquivalentsTest" f1-green2
# 期望：全部 0 失败;SparkTypeofAggregateTest 4/0,SparkMaterializedViewDialectTest 5/0,SparkPinnedReturnTypeViewTest 3/0;
#   SparkTPCDSPlanTest 7/0(F7 把 DECIMAL + - * 的 CAST 改成显式，计划骨架、CTE 选择要和第 6 批一样)
./cycle/cycle.sh fe-ut "**/connector/parser/spark/**/*Test,**/sql/analyzer/**/*Test,**/sql/ast/**/*Test,**/sql/parser/**/*Test,**/sql/plan/*Test" f1-wide-a
# 期望:0 失败
./cycle/cycle.sh fe-ut "**/sql/optimizer/rule/transformation/materialization/**/*Test" f1-wide-b
# 期望:0 失败
./cycle/cycle.sh be-ut "SparkAnsi*:SparkMath*:SparkString*" f1-be
# 期望:0 失败;新用例 stringToDecimalWithAnUnresolvedReturnTypeRaises 通过,decimal 运算的既有用例不变
./cycle/cycle.sh checkstyle
# 期望:0 violations,BUILD SUCCESS
```

`SparkTPCDSPlanTest` 若失败，看是不是 q4、q11 的 `MultiCastDataSinks` 个数或 AGGREGATE 个数变了;变了就贴出两边的节点打印，停下(F7 的风险，见 9.2)。

### 8.4 构建与部署

```bash
./cycle/cycle.sh build f1fix
# 期望：打印三个 sha 前缀;fe-core-4.1.jar 和 starrocks_be 变了,fe-grammar-spark-4.1.jar 不变
#   (stage/f1fix 如果已经由第 1 版建过，按 cycle.sh 的规则换名，例如 build f1fix2,后面各步同名替换)
# 写"待部署确认 f1fix",需求负责人回复"同意部署 f1fix"之后:
./cycle/cycle.sh deploy f1fix
./cycle/cycle.sh status        # 集群 fe-core、be 的 sha 与 stage 一致，进程启动时间晚于制品
```

### 8.5 test/sql(必须在部署了本版的集群上跑)

```bash
./cycle/cycle.sh sql sql/test_spark_b7_fixes
# 期望:Ran 1,OK。最后一段 R4 在原生方言执行旧视图的存储形式 spark_string_to_decimal(cast(k as string), 0),
#   期望报 "spark_string_to_decimal: the result type DECIMAL(-1, -1) is not resolved"(REGEX),之后 count(*) 返回 3。
#   这条在没有 R4 的 BE 上会让 BE 退出：先用 status 确认集群上是本版的 be,再跑
./cycle/cycle.sh sql sql/test_spark_decimal_sum_avg
# 期望:Ran 1,OK;mv_b6 的 avg 是 6 位，两条 typeof 各返回 1 行
./cycle/cycle.sh sql sql/test_spark_ansi_view_freeze
# 期望:Ran 1,OK
```

如果失败，先看是哪一段，附 `cycle-<用例>.log` 里的差异块，停下:
- `force with sync mode` 报语法错(推断有误);
- typeof 多行(R1);
- avg 是 8 位(R2);
- 视图段报 wildcard(R3);
- R4 段 BE 退出或报的不是这条错(R4)。

### 8.6 harness

```bash
/usr/local/devstack/hpdev-scripts/hpd.sh harness
#   期望：与第 6 批的基线比，新增的不一致为 0
```

本批不跑 TPC-DS(5.1 节;F7 的影响由 8.3 的 `SparkTPCDSPlanTest` 守住，需求负责人可以据此决定要不要跑 run5)。

### 8.7 建议的提交(不 push)

1. `[BugFix] Keep the Spark typeof of an aggregate, the Spark query of a materialized view and the Spark result types in a stored definition`:FE 主代码 9 个文件、4 个 FE 测试类;
2. `[BugFix] Raise an error for a Spark DECIMAL function whose result type is not resolved`:BE 的 3 个文件和 gtest;
3. `[UT] Add test_spark_b7_fixes and restore the Spark values of test_spark_decimal_sum_avg`;
4. `[Doc] Document the Spark dialect materialized views and the stored result types`:docs/en;
5. 审计材料(`toggle-fixes-f.py`、`cycle.sh`、本报告)由需求负责人定。

## 9. 第 2 版：8.3 的 4 条失败与 R4

hpdev 的日志我读不到(规则不允许自己 ssh),以下按需求负责人转述的摘要、代码，以及 e1fix 上的只读查询定位。

### 9.1 `testAnsiMaterializedViewStaysAnsiInALegacyRefresh`:改断言

- **刷新读哪份 SQL**:刷新读的是存下来的 StarRocks SQL,不是原文。
  - 代码路径:`MaterializedView.getTaskDefinition()` → `formatInsertSql("insert overwrite")` → `getMVQueryDefinedSql()`(`MaterializedView.java:1000-1001`)。它返回 `viewDefineSql`;只有 IVM 物化视图返回 `ivmDefineSql`。
  - 之后 `MVRefreshProcessor.generateInsertAst` 用 `SqlParser.parseInternal` 解析这段 SQL(第 493 行)。
  - `originalViewDefineSql` 只被 `initDefineQueryParseNode` 用于文本改写和加减列(2.3 节),刷新不读它。第 1 版 2.1 节"刷新时用 viewDefineSql"的说法成立。
- **为什么撤 F3 时这条也红**:它在绿态下本来就红，那次红不能算数。F3 只影响 `originalViewDefineSql`;这条用例与 F3 无关，修好后撤 F3 时它必须是绿的(8.2 已写明)。
- **为什么绿态下失败**:我读不到日志里的那一行。在 e1fix 上取了 verbose 样本：原生方言执行存下的形式，和 ANSI 会话直接执行 `10 div ss_quantity`,Project 行都是 `spark_int_divide[(10, cast([11: ss_quantity, INT, true] as BIGINT), 1); args: BIGINT,BIGINT,TINYINT; …]`,形状和原正则相符;`Output Exprs:… | 24: spark_int_divide | 25: .ifnull` 也和摘要一致。所以我没能确定原正则在 UT 里没匹配上的原因。
- **新断言**:不再匹配计划文本。在 LEGACY 会话里，按刷新的方式解析、分析存下的定义，找到 `spark_int_divide` 调用，断言它最后一个参数是值为 1 的 `IntLiteral`(ANSI);计划文本只要求含 `spark_int_divide`。如果新断言仍然失败，说明存下的 eval_mode 真的不是 1,那就是代码问题，不是断言问题，请把失败消息(里面有调用的 SQL)贴给我。
- 顺带修了第 1 版 `findCall` 写法的隐患:`TreeNode.collect` 的谓词按收集列表的元素类型推断，用 `List<FunctionCallExpr>` 会在遍历到非调用节点时类型转换失败。改用 `List<Expr>`;`SparkTypeOf` 也把 lambda 参数显式写成 `Expr`。

### 9.2 `SparkPinnedReturnTypeViewTest` 两条：修主代码

- **根因**:列 `m` = `v * w`,即 DECIMAL(7,2) × DECIMAL(5,0)。精确类型 (13,2) ≤ 38,走第一种形状 `CAST(spark_decimal_check(CAST(<原生 *> AS DECIMAL128(13,2)), l, r, mode) AS DECIMAL64(13,2))`(`SparkFunctionRewriter.rewriteDecimalArithmetic`)。这条路径**不钉类型**,所以与标记和 `visitCastExpr` 钩子都无关。它的 Spark 类型全在 4 个 `castTo` 产生的**隐式** CAST 里(操作数加宽、结果的 DECIMAL128(13,2)、外层的 DECIMAL64(13,2)),视图 SQL 一个都不写。重新分析时，原生 `DECIMAL64(7,2) * DECIMAL32(5,0)` 得到 decimal(12,2),`spark_decimal_check` 按第一个参数定型，结果也是 (12,2)。
- **为什么撤 F5 时输出一样**:列 `m` 的失败与 F5 无关，两次都是循环里第一个失败的列 `m` 先报错，`q`、`c` 的 typeof 本来就由外层 CAST 定型。所以第一次那次"F5 红"不算数，需求负责人的判断是对的。
- **钩子本身**:按代码核对过，钉住的调用的标记会打印出来(`AST2StringVisitor.visitFunctionCall` 的闸门是 `getSparkPinnedReturnType() != null`);视图展开时走 `bottomUpAnalyze` → `visitCastExpr`,外层 CAST 的子节点是 CAST、孙节点是调用，钩子会被调用。修好 `m` 之后，撤 F5 应当在 `pinnedCalls` 断言上变红(8.2)。
- **修法**:`SparkFunctionRewriter` 新增 `storedCastTo`,和 `castTo` 一样，只是 CAST 是显式的(没有 TypeDef,与 `SparkTypeCoercion.explicitCast`、batch 6 的 `explicitCast` 同一做法);第一种形状的 4 个 CAST 改用它。视图里就会存成 `CAST(spark_decimal_check(CAST((CAST(v AS DECIMAL128(7,2)) * CAST(w AS DECIMAL128(5,0))) AS DECIMAL128(13,2)), …) AS DECIMAL64(13,2))`,重新分析得到 (13,2)。撤改项 F7。
- **对直接查询的影响(风险)**:类型和值都不变。但 `CastOperator.equalsSelf` 比较 `isImplicit`;常量的 CAST 折叠在显式时用 `castToExplicitly`,范围内的值结果相同。q4、q11 的 sum 参数里有这种形状，CAST 类型不变，行宽估计不变，按代码推断 CTE 选择和下推不变，由 8.3 的 `SparkTPCDSPlanTest` 确认。batch 6 的守卫(`unwrapCasts`、`isNonZeroConstant`)和统计(`checkedValue`)都不看 `isImplicit`。
- **同类没有修的**:Spark 重写里还有别的 `castTo` 隐式 CAST 承载 Spark 类型(例如 `%`、`pmod` 的 DECIMAL128 加宽)。它们在视图里同样会丢，最终类型由 `SparkDecimalFunctions.rectifyFunction` 按原始参数重新推算，未逐个核对。登记为后续项，不在本批。

### 9.3 `testTheArgumentOfTypeofIsNotEvaluated`:改断言(语义正确)

- **真实计划**(摘要):`Project <slot 7> : if(6: count IS NULL, 'bigint', 'bigint')` → `AGGREGATE (merge finalize) output: sum(6: count) group by:`。
- **原断言**:第 136 行要求计划里有 `output: count(*)`,这是按集群上的单阶段计划推断的;UT 里是两阶段，合并阶段打印的是 `sum(6: count)`。
- **判断**:计划里只有行计数，没有参数的 CAST,语义正确，所以改断言，不改代码。
- **新断言**:全局聚合(`group by:` 为空);投影里有 `if(` 和 `: count IS NULL`;没有 `spark_string_to_int`。撤 F1 后仍然红(没有 AGGREGATE)。

### 9.4 R4:BE 遇到通配 DECIMAL 返回类型时报错而不退出

- **定位(代码证据;没有 core,集群上不能再复现)**:
  1. `SparkStringFunctions::string_to_decimal`(`be/src/exprs/spark_string_functions.cpp`)用 `context->get_return_type()` 的 precision/scale 建列。返回类型是 DECIMAL128(-1, -1) 时，建出 `DecimalV3Column(-1, -1)`;它的构造函数里只有 `DCHECK(0 <= _scale …)`(`column/decimalv3_column.cpp:29`),Release 构建不检查。
  2. 值本身：`rescale_spark_decimal_digits(…, target_scale = -1)` 把 '1.5' 舍成 0,能写进列。
  3. 格式化这一列的值时,`DecimalV3Cast::to_string` 调用 `get_scale_factor<ST>(-1)`,而 `exp10_int128` 是 `values[n]`(`util/decimal_types.h`),n = -1 越界读到的是表外的值。之后用它做除法、取模，读到 0 就是除零，进程退出。
  以上是推断，与"FE 侧 typeof 为 `decimal128(-1, -1)`、查询 51 秒后 BE 不可用"的现象一致。
- **修法(只改 BE 的 Spark 文件)**:`be/src/exprs/spark_decimal_cast.h` 新增 `check_spark_decimal_return_type(context, name)`。返回类型不是合法 DECIMAL(1 ≤ p ≤ 该族上限,0 ≤ s ≤ p)时，返回 `InvalidArgument`,并调用 `set_error`,消息是 `<函数>: the result type DECIMAL(-1, -1) is not resolved. A view or materialized view created by an earlier build stores this Spark function without its result type; recreate it`。在 `spark_string_to_decimal` 和 `spark_decimal_arithmetic`(Spark DECIMAL `+ - * /` 的共同入口)开头调用。合法的返回类型在 FE 一定是具体的，所以正常查询不受影响。原生 BE 代码没有改。
- **覆盖范围**:
  - 旧视图里的 `spark_decimal_*` 在 FE 计划阶段就被 `ImplicitCastRule` 的 wildcard 检查挡住，加这个检查只是兜底。
  - `spark_cast_decimal` 用常量参数里的 p、s 建列，不读返回类型，没有加。
  - `%`、`pmod`、`spark_decimal_check`、`ceil/floor` 的返回类型由 FE 的 rectify 定成具体类型，也没有加。
- **测试**:
  - gtest `SparkAnsiStringCastTest.stringToDecimalWithAnUnresolvedReturnTypeRaises`(`be/test/exprs/spark_ansi_functions_test.cpp`):返回类型写成 DECIMAL128(-1, -1),三种模式都要报出带函数名和 "recreate it" 的错误。撤 F6 后,LEGACY/TRY 会正常返回，ANSI 会报 `CAST_INVALID_INPUT`,所以用例变红;这个用例不格式化值，不会让测试进程崩溃。
  - test/sql:`test_spark_b7_fixes` 最后一段，在原生方言执行旧视图的存储形式，期望报这条错，之后 `count(*)` 照常返回。
  - 撤改：新入口 `cycle.sh revert-be "<filter>" F6`。
- **docs/en 第 88 行**:写明旧版本建的视图和物化视图，凡是含 DECIMAL 运算或转整数、转 DECIMAL 的，都要重建，并列出重建前的三种表现。

### 9.5 本机自测(不涉及编译)

- `toggle-fixes-f.py` F1–F7 逐项 off/on;`off F6 F7` → `on`;四个脚本按 cycle.sh 的顺序整体 off → off(幂等)→ on。fe/be/gensrc 下所有文件 sha1 全部一致,`REVERTED` 无残留。新的 sha1:`spark_string_functions.cpp` `b39f1213…`、`spark_math_functions.cpp` `42fde7eb…`、`spark_decimal_cast.h` `933347f8…`、`SparkFunctionRewriter.java` `2517a1dd…`。
- `cycle.sh`:新增 `revert-be`;帮助行已同步;`bash -n` 通过。

### 9.6 清单里要重做的步骤

| 步骤 | 是否重做 | 原因 |
|---|---|---|
| 8.1 同步 | 重做 | 文件由 16 个变成 21 个 |
| 8.2 先红 | 全部重做 | F5 那次的红不算数;F3 要确认 ANSI 那条是绿的;新增 F7(FE)和 F6(BE,`revert-be`);F7 会把 `SparkFunctionRewriter` 一起撤，所以整体那一轮也要重跑 |
| 8.3 绿 | 全部重做 | 改了主代码和两条断言;类列表加了 `SparkAnsiArithmeticRewriteTest`、`SparkStatisticsEquivalentsTest`;新增 `be-ut … f1-be` |
| 8.4–8.6 | 第一次执行 | 之前没有跑到这里;构建会同时编 BE |
| TPC-DS | 不跑 | 由需求负责人根据 8.3 的 `SparkTPCDSPlanTest` 结果决定 |
