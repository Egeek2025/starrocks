# 第 33 批 fix1:4 类不报错但结果错的语句(审计代理,2026-12-23)

**工作环境**
- 直接改 port41 工作树(分支 `feature/spark-sql-dialect-4.1`,HEAD `b8b9b136a89`),未提交。
- **未编译,未跑单测,未跑 checkstyle 工具**;只做了签名、import 与行长的人工和脚本自查。
- 撤改项 P31-101..104。

**依据**
- Spark 源码 3.5.2 与 4.2.0、4.2.0 的 golden。本机没有启动 Spark。
- 3.5 的结论来自 3.5.2 源码,没有 3.5 的 golden 输出。
- 集群只读查询(3.5 非 ANSI、4.2 ANSI,修复前的代码)用来确认现状,并用手写的等价语句核对改写后的结果。

## 1. 结论一览

| 项 | 用例 | 处理 |
|---|---|---|
| P31-101 PIVOT 隐式分组列 | pivot:10 | 已修,两版本 |
| P31-102 没有 GROUP BY 的 HAVING | postgreSQL/select_having:17、19 | 已修,两版本;:17 会报错,但错误类与 Spark 不同 |
| P31-103 函数参数里的星号 | selectExcept:29(另有 27、30、31、34、37) | 已修;做不到的写法报错 |
| 同上 | **selectExcept:38** | **修后仍不一致**:星号已展开,剩下的是数组比较的另一处根因,见第 6 节第 1 条 |
| P31-104 别名与生成器列同名 | generators-resolution-edge-cases:44、46、48 | 已修,两版本 |

原生文件只改了 `QueryAnalyzer`:一行钩子,以及 PIVOT 处一行取值加一个条件。原生方言下钩子返回 null 或直接返回。

## 2. 每类的根因、规则与改法

### P31-101 PIVOT

- **根因**:`PivotRelation#getUsedColumns`(108 行起)只看聚合的直接参数是不是列。`sum(e * s)` 的参数是表达式,e、s 就留在隐式分组列里。
- **Spark 规则**:3.5.2 `Analyzer.scala` 812–815,4.2.0 `PivotTransformer.scala`。分组列是输入的输出列去掉 pivot 列与聚合引用的全部列;按列的身份比较,不按名字;struct 子字段算引用整列。两版相同。
- **改法**:`QueryAnalyzer#visitPivotRelation`(2022 行)调 `SparkDialectHooks#pivotUsedFields`(1033 行),取分析聚合与 pivot 列时登记的列引用。`SparkRelationBuilder#buildPivot` 给 PivotRelation 打方言标记(1269 行)。
- **顺带改正**:JOIN 两侧有同名列时,原来按名字把两边都去掉,现在只去掉被引用的那一列。

### P31-102 HAVING

- **根因**:方言把 HAVING 原样交给 SR,没有聚合时 SR 按行过滤。
- **Spark 规则**:3.5.2 `AstBuilder.scala` 886–900,4.2.0 `AstBuilder.scala` 1823–1834。没有 GROUP BY 的 HAVING 是全局聚合:
  - 条件为真出一行,空输入也是一行;为假或 NULL 时零行;
  - 聚合之外的列报错(3.5.2 `CheckAnalysis.scala` 471–474);
  - `spark.sql.legacy.parser.havingWithoutGroupByAsWhere` 默认 false(3.5.2 `SQLConf.scala` 3592–3599),方言本来就拒绝设成 true。
- **改法**:`SparkRelationBuilder`(606 行)在以下条件都满足时改写:有 HAVING、没有 GROUP BY、有 FROM 或 WHERE、HAVING 与选择列表都没有聚合函数。
  - `SparkGroupingClauses#havingOfGlobalAggregate`(292 行)给条件加一个恒真的 `count(*) >= 0`,SR 就按全局聚合规划。
  - 不是谓词的条件放进 `if`,所以 `HAVING 1` 仍报"不是布尔"。
  - DISTINCT 去掉:最多一行,而 SR 不接受它与无分组聚合同用。
- **不改写**:没有 FROM 和 WHERE 时本来就是一行;带聚合的 HAVING 行为不变。
- **明确报错**:HAVING 与 SELECT 列表里的生成器同时出现。

### P31-103 星号参数

- **根因**:`SparkExprBuilder` 遇到单个 `*` 参数只记一个布尔值,`count` 以外的函数把它丢掉。`array(*)` 成了空数组,`map(*)` 成了空 map,`size(array(*))` 是 0,`count(DISTINCT *)` 按常量去重,`now(*)` 照跑。
- **Spark 规则**:3.5.2 `Analyzer.scala` 1540–1570、1874–1950;4.2.0 `Analyzer.scala` 1629–1665、2003–2127。
  - 任何函数参数里的 `*`、`t.*` 都展开成列,没有函数白名单;
  - 非 DISTINCT 的 `count(*)` 是 `count(1)`;`count(t.*)` 单参数报错;`count(t1.*, t2.*)` 允许;
  - SELECT 列表两版都展开;WHERE 和 `x IN (*)` 只有 4.2 展开;HAVING、ORDER BY、GROUP BY、ON 里报错。
- **改法**:解析期留一个 `SparkStarCall` 节点。FROM 分析完、别名改写之前,由 `SparkStarCall#expandAll` 换成"把列写出来"的同一个调用(同一段构造代码)。列名同步展开,如 `array(c1, c2)`。没有展开的节点一进分析就报 `INVALID_USAGE_OF_STAR_OR_REGEX`。
- **`count(*)`**:走原来的路径,结果和列名都不变。
- **仍明确报"不支持"**:`struct(*)`、`x IN (*)`、`(*)`、`any_value/first/last(*)`、函数里的 `* EXCEPT`、struct 列的 `s.*`、带 FILTER/OVER/命名参数的星号、与 SELECT 列表里的生成器同时出现。
- **由照跑变成报错**:`now(*)`、`current_timestamp(*)`、`current_user(*)`,展开后参数个数不对,与 Spark 一致。

### P31-104 别名与生成器列

- **根因**:SELECT 列表里的生成器被改写成 FROM 里的 lateral view,它的列成了 FROM 列,优先于左边的别名。
- **Spark 规则**:3.5.2 `ColumnResolutionHelper.scala` 260–320,4.2.0 `ColumnResolutionHelper.scala` 354–418。生成器在横向别名之后才展开(3.5.2 `Analyzer.scala` 的批次 296–346),所以按名字查找的顺序是:
  1. FROM 的列;
  2. 左侧的别名。`explode(..) AS a` 的单个别名算;`AS (a, b)` 与没有别名的不算。多于一个时报 `AMBIGUOUS_LATERAL_COLUMN_ALIAS`;
  3. 生成器的列。

  两版相同。:44、:46 是第 2 步的歧义,:48 是第 2 步命中。
- **改法**:`SparkLateralAliases`。只在有 SELECT 生成器时运行,只处理"既是生成器列、又是左侧别名、FROM 里没有"的名字。lambda 参数、子查询、FROM 列、右侧的别名都不动。窗口函数里引用这种别名时按 Spark 报错。
- **列名差异不修**::48 第三列 Spark 叫 `(lateralAliasReference(pos) * 10)`,我们叫 `(pos * 10)`。

## 3. 影响面

- 只有带 `SparkSemantics` 标记的节点走新代码。视图按 Spark 原文回读,走同一段代码,四类都有视图用例。**已有的 Spark 视图**如果含这 4 类写法,升级后结果随之改变。
- 以前能跑、现在报错的写法(Spark 也报错):
  - `SELECT a FROM t HAVING 1 < 2`、`SELECT 1 FROM t HAVING a > 1`;
  - `now(*)` 一类;
  - 左侧有两个同名别名;
  - 窗口函数里引用与生成器列同名的左侧别名。
- 以前不报错但结果是错的、现在报"不支持",而 Spark 能跑的写法:
  - 没有 GROUP BY 的 HAVING 与 SELECT 列表里的生成器同时出现(原来按行过滤);
  - 函数的星号参数与 SELECT 列表里的生成器同时出现,或在生成器的参数里,如 `explode(array(*))`(原来星号被丢掉)。
- 期望文件 `expected/{s35,s42a}.tsv` 里预计会变的条目:
  - 变为一致:pivot:10、select_having:19、selectExcept:27/29/30/31/34/37、generators-resolution-edge-cases:44/46/48。
  - 变为"错误类不同":select_having:17。
  - 可能由"错误类不同"变为一致:generators-resolution-edge-cases:45/47。
  - 仍是 P0:selectExcept:38。

## 4. 测试与撤改

- 前端单测 `SparkB33Fix1Test`:17 个方法,每个都跑 3.5 非 ANSI 与 4.2 ANSI(视图用例用默认版本)。
- 集群用例 `test/sql/test_spark_b33_fix1/T/test_spark_b33_fix1`:只有 T。注释写了预期与 golden 序号;golden 之外的预期由源码推出。**都没有在新代码上实测**。
- 撤改项在 `toggle-fixes-p31.py`。已逐项 off 再 on,相关 4 个源文件 sha256 与原来相同;全部 130 个锚点唯一;当前是 on。撤掉后测试会变红是按代码推断的,没有实跑。

| 撤改项 | 预计变红的方法 |
|---|---|
| P31-101 | `pivotDoesNotGroupByAColumnAnAggregateReads`、`pivotGroupsByTheOtherColumns`、`pivotOfAViewAndOfTheDefaultDialect` |
| P31-102 | `havingWithoutGroupByIsAGlobalAggregate`、`havingWithoutGroupByRejectsAColumnOutsideAnAggregate`、`havingOfAViewAndOfTheDefaultDialect` |
| P31-103 | `starArgument*` 5 个、`countOfAStar` |
| P31-104 | `anAliasToTheLeftWinsOverTheGeneratorColumn`、`twoAliasesToTheLeftAreAmbiguous`、`lateralAliasOfAView` |

**建议跑的测试类**
- 新增:SparkB33Fix1Test。
- PIVOT:PivotTest、AnalyzePivotTest、PivotNonAggregateMeasureTest。
- 生成器、列名、视图:SparkQueryExtTest、SparkOutputColumnNameTest、SparkViewReadBackTest、SparkViewStoredTypeTest、SparkP1FunctionsTest。
- HAVING 与别名:SparkVersion42ParserTest、SparkVersion42PlanTest、SparkB31Fix3Test、SparkB31Fix4Test、SparkB27ClauseParamsTest、SparkDowngradeScopeTest、RewriteAliasTest、SelectStmtTest。
- 总体:SparkTPCDSPlanTest、AnalyzeSingleTest、AnalyzeAggregateTest;回放 s35、s42a。

## 5. 没有验证的地方

- 编译、单测、checkstyle、新代码在集群上的结果。
- PIVOT 聚合参数里的相关子查询引用外层列;同一个聚合里 lambda 参数与同名列都被读取。
- `HAVING a > 1` 的报错文本会带出加进去的 `count(*) >= 0`;错误类是 SR 的"必须在 GROUP BY 中",不是 `UNRESOLVED_COLUMN`。
- 关闭 ONLY_FULL_GROUP_BY 时,聚合之外的列会取任意值而不报错。
- 相关 EXISTS 子查询里没有 GROUP BY 的 HAVING:4.2 的 count-bug 语义没有核对。

## 6. 4 类以外的发现(没有修)

1. **数组相等比较遇到 NULL 元素得 NULL**:`array(1, NULL) = array(1, NULL)` 我们得 NULL,Spark 得 true。集群两种模式都已实测。这是 selectExcept:38 剩下的原因:WHERE 把那一行过滤掉了。**静默错结果**。
2. **`GROUP BY GROUPING SETS (())` 按行输出**:`SELECT 1 FROM (3 行) GROUP BY GROUPING SETS (())` 返回 3 行,应为 1 行。集群两种模式都已实测。**静默错结果**。
3. 原生 PIVOT 的 `getUsedColumns` 有同样的问题(上游缺陷),原生方言没有动。
4. `RelationTransformer` 对含子查询的 PIVOT measure 只投影第一个参数(读代码所得,未实测)。
5. generators-resolution-edge-cases:50–52:FROM 列与生成器列重名时我们报 ambiguous,Spark 取 FROM 列。
6. 我们能跑而 Spark 报错:WHERE 里引用 SELECT 生成器的列;3.5 里在同一列表引用生成器的列;窗口函数里引用普通横向别名。

## 7. 验证结果(需求负责人,2026-12-23,构建 b33a:FE `06c3d40a55de691b`,BE 未变 `3e0b1b9cfdc8cf55`)

第 0、5 节"未编译、未跑"的部分已补上:
- checkstyle 0 问题;受影响的 20 个类 322 条全过;`Spark*Test`、`Analyze*Test`、PIVOT/HAVING/Lateral 相关共 1664 条全过。
- P31-101..104 逐项撤改,`SparkB33Fix1Test` 分别有 3、3、6、3 个方法变红,恢复后与本机 sha256 一致。
- 集群:`test_spark_b33_fix1` 的 R 已录,逐条与 T 的预期核对相符;test_spark* 47 个文件全过;默认方言 `test_pivot` 4 个文件全过;harness 四组 PASS。
- 回放:s35 5 条、s42a 16 条变化,19 条转 match(其中 count:3、4 两种模式共 4 条是预料之外的),select_having:17(两种模式各 1 条)转 `known:error-class`;更新 expected 后四模式 PASS。
- 没有跑:TPC-DS、BE 单测(BE 没有改动)、FE 其余单测;第 5 节其余场景仍未核对。

## 8. 升级说明

已有的 Spark 视图按原文回读。含这 4 类写法的视图,升级后结果会变成与 Spark 一致;第 3 节列出的写法会改为报错。升级前可在视图定义里查 `PIVOT`、没有 `GROUP BY` 的 `HAVING`、函数参数里的 `*`、与生成器列同名的别名。
