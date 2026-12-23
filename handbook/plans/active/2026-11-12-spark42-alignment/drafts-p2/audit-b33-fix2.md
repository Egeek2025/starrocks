# 第 33 批 fix2:空分组集与复杂类型比较(审计代理,2026-12-23)

**工作环境**
- 直接改 port41 工作树(分支 `feature/spark-sql-dialect-4.1`,HEAD `d3c0dabe1d7`),未提交。
- 第 1–8 节写于编译之前,是当时的判断;**编译、测试与集群结果见第 9 节**。
- 撤改项 P31-105..114。**动了 BE**(2 个新函数),这次要重新编译并部署 BE。

**依据**
- Spark 源码 3.5.2 与 4.2.0、4.2.0 的 golden。本机没有启动 Spark。
- 集群只读查询(3.5 非 ANSI、4.2 ANSI,修复前的 b33a)用来确认现状。空分组集另用手写的等价语句核对过结果;复杂类型比较的新函数还不存在,**结果没有实测**。

## 1. 结论一览

| 项 | 处理 |
|---|---|
| P31-105 只含空集的 GROUPING SETS,没有聚合函数 | 已改,两版本;与生成器同用、多个空集加 DISTINCT 窗口函数时报错 |
| P31-106 这种子查询的 EXISTS(4.2 恒真) | 已改 |
| P31-107 `HAVING s.f` 读 struct 别名的字段 | 已改。**这是 fix1(P31-102)引入的问题** |
| P31-108 lambda 参数被当成聚合之外的列 | 已改 |
| P31-109 ARRAY/STRUCT 的 `=` `<>` `<` `<=` `>` `>=` | 已改,两版本 |
| P31-110 IN / NOT IN 列表 | 已改 |
| P31-111 CASE x WHEN(nullif 随 P31-109) | 已改 |
| P31-112 连接键与相关子查询保持哈希连接 | 已改 |
| P31-113、114 BE 函数 | 新增 |
| P31-115 消掉 NOT 后的谓词保留方言标记(需求负责人补,见第 9 节) | 已改,原生文件 `ExprNegateFunction` |

原生文件:`QueryAnalyzer` 只改一处过时注释;`FunctionSet` 加两个常量;BE 原生比较没有动。

## 2. 空分组集(P31-105..108)

**根因**:`AnalyzerUtils#isAggregate`(232 行)只看有没有聚合函数或分组键。空分组集没有分组键,没有聚合函数时整块就不做聚合。

**Spark 规则**

| 写法 | 3.5.2 | 4.2.0 |
|---|---|---|
| `GROUPING SETS (())` | 1 行;空输入 0 行 | 全局聚合,1 行;空输入也是 1 行 |
| `GROUPING SETS ((), ())` | 每个空集 1 行;空输入 0 行 | 同 3.5 |
| `GROUP BY k GROUPING SETS (())` | 1 行;空输入 0 行 | 同 3.5 |
| `GROUP BY ()` | 语法错误 | 语法错误 |
| `ROLLUP()`、`CUBE()` | 解析成普通函数,报 UNRESOLVED_ROUTINE | 同 3.5 |
| 聚合之外的列 | MISSING_AGGREGATION | MISSING_GROUP_BY |

- 3.5.2:`Analyzer.scala` 560–684,Expand 之后按 grouping id 分组。
- 4.2.0:`GroupingAnalyticsTransformer.scala` 的 `shouldLowerToGrandTotalAggregate`、`constructGrandTotalAggregate`;开关 `spark.sql.analyzer.lowerEmptyGroupingSetToGlobalAggregate.enabled` **默认 true**(`SQLConf.scala` 318–329)。
- golden:grouping_set 16、17、19–21、23、25–27、32–39,postgreSQL/groupingsets 16、44。

**改法**
- `SparkRelationBuilder`(613 行起):只有空集且没有聚合函数时,补一个恒真的 `HAVING count(*) >= 0`(`SparkGroupingClauses#havingOfGlobalAggregate`,321 行)。与 fix1 的 P31-102 是同一个办法。
- 4.2 的单个空集按全局聚合规划,其余仍走 grouping sets,所以空输入的行数各自正确。
- `SELECT DISTINCT` + 多个空集:每个空集的行都相同,收成一个空集。
- 列检查从分析完整块之后提前到 `SparkClauseNames#resolve`(73 行),错误类不变。
- P31-106:`SparkDialectHooks#existsOfOneRow` 原来见到 HAVING 就不折叠,现在认得补上的那个条件。
- P31-107:fix1 用 AND 合并条件时新节点没带方言标记,`SELECT named_struct('f', 1) AS s FROM t HAVING s.f = 1` 报 `Column 's.f' cannot be resolved`(b33a 上已实测)。现在带上。
- P31-108:`transform(array(1, 2), x -> x + 1)` 在空分组集里误报 MISSING_GROUP_BY(b33a 上已实测)。现在跳过 lambda;lambda 体里真的引用输入列时,由后面的聚合检查报错。

**修复前实测都错、改写后应对的写法**:select 常量、grouping_id()、count(*) OVER ()、HAVING(3.5)、ORDER BY、标量子查询(报"超过一行")、派生表、`SELECT *`(返回所有行)、Hive 写法。

**新报错(原来能跑,结果是错的)**
- 空分组集 + SELECT 列表里的生成器(Spark 能跑)。
- `SELECT DISTINCT count(*) OVER () … GROUPING SETS ((), ())`(Spark 能跑)。
- `GROUP BY k GROUPING SETS (())` 里选择 k:Spark 得 NULL。文档已有的已知差异,原来返回所有行。

## 3. ARRAY 与 STRUCT 比较(P31-109..114)

**根因**:`be/src/exprs/binary_predicate.cpp` 519–553。
- 数组 `=`、STRUCT `=`/`<>` 用 `CommonEqualsPredicate`,`equals(…, safe_eq=false)`,同一位置都是 NULL 时得 NULL。
- 数组 `<` 等用 `ArrayPredicate`,`compare_at(…, 1)`,把 NULL 元素当**最大**值。

**Spark 规则(3.5 与 4.2 相同)**
- 任一操作数整体为 NULL 才得 NULL(3.5.2 `predicates.scala` 959–1199,4.2.0 从 1021 行起)。
- 其余逐元素比较:两个 NULL 相等,NULL 小于任何值;前缀较短的数组较小;STRUCT 逐字段;嵌套递归(3.5.2 `CodeGenerator.scala` 619–724,`ordering.scala` 39–75)。
- 元素里的 NaN 等于 NaN 且最大,-0.0 等于 0.0。
- **MAP 不可比**,嵌套在里面也不行(4.2.0 `predicates.scala` 1051,`TypeUtils.checkForOrderingExpr`)。我们保持原生结果,不改。

**现状(修复前,集群实测)**

| 情形 | 现状 |
|---|---|
| 数组 `=` `<` `<=` `>` `>=`;STRUCT `=` `<>`;IN/NOT IN 列表;CASE x WHEN;nullif;`NOT (a <> b)`;lambda 里;连接条件带 OR;CROSS JOIN 的 select 列表;LATERAL VIEW + WHERE | 静默错 |
| 元素为 -0.0 与 0.0 的连接键(`=` 和 `<=>`) | 静默错,少行 |
| 数组 `<>`、`<=>`、整体 NULL、IN/NOT IN 子查询、USING、ORDER BY、GROUP BY、DISTINCT、集合运算、等值连接(元素没有 -0.0) | 已对 |
| STRUCT 的 `<` 等、BETWEEN、数组/STRUCT 的 min/max/greatest/least、行构造器的 IN | 报错。根因是不支持该类型,不在本批,见第 7 节 |

**改法**(`SparkComplexComparisons`,新文件)
- `a op b` → `spark_complex_compare(a, b) op 0`。
- 两侧列来自不同关系的等值 → `spark_complex_key(a) = spark_complex_key(b)`。
- `<=>` 保持原生;只有可能是连接键且含 FLOAT/DOUBLE 时改成 key 形式。
- IN 列表展开成平衡的 OR 树,NULL 项保留。左值含非确定函数、或 IN 是子查询时不改。
- 类型不同时先转成原生比较用的公共类型。

### 影响

- **原生方言**:不变。BE 原生比较没有改,两个新函数只由方言改写产生。
- **标量比较**:不变。改写入口先看类型是不是 ARRAY/STRUCT,标量走原来的路径。
- **连接**:等值仍是一侧一个表达式,仍是哈希连接,不退化成嵌套循环;相关子查询也仍能去相关。做法同第 21 批的 `spark_float_key`。每行多一次序列化。
- **原来就是嵌套循环的**(`<`、OR 条件)仍是嵌套循环;实测同形式的函数写法不会引入新报错。
- **runtime filter**:键从复杂类型变成 VARCHAR。
- **分区裁剪、分桶、colocate**:复杂类型不能做分区列或分桶列,不受影响。
- **谓词下推与 zone map**:没有实测。按代码推断,复杂类型谓词本来就用不上 zone map。
- **物化视图改写**:查询和 Spark 方言建的 MV 是同一函数形式,可匹配;用默认方言建、含数组比较的 MV 匹配不上 Spark 查询(语义不同,本该如此)。未实测。
- **外连接消除**:`LEFT JOIN` 之后对右侧数组的 `<`、`<>` 条件可能少一次外连接消除,只影响性能。
- **没有别名的子查询**:关系未知,同一关系内的等值也可能走 key 形式;结果相同,稍慢。
- **EXPLAIN 与列名**:EXPLAIN 里看到的是新函数;结果列名仍是原文。

### 考虑过的另一种做法

保留原生 `=`,只在 WHERE/ON 的合取项里依赖"连接键按 NULL 安全相等"。否定:select 列表、OR、lateral 里仍然静默错,-0.0 也不对。

## 4. 测试与撤改

- **前端单测** `SparkB33Fix2Test`:14 个方法。除版本专属的以外,都跑 3.5 非 ANSI 与 4.2 ANSI。
- **BE 单测** `be/test/exprs/spark_complex_comparison_test.cpp`:7 个。
  - `gtest_filter`:`SparkComplexComparisonTest.*`
  - 建议一起跑:`SparkFloatKeyTest.*`
- **集群用例** `test/sql/test_spark_b33_fix2/T/test_spark_b33_fix2`:只有 T。注释写了预期,golden 之外由源码推出。用例会建一张表和三个视图,结尾删除。全部 SELECT 已用 VALUES 代替表在 b33a 上跑过一遍,确认能解析;报错的都在预期内。
- **撤改**:`toggle-fixes-p31.py` 全部 109 项逐项 off 再 on,文件 sha256 与原来相同;当前是 on。会变红是按代码推断的,没有实跑。

| 撤改项 | 预计变红 |
|---|---|
| P31-105 | `emptyGroupingSets*` 4 个、`existsOfOneEmptyGroupingSetIsTrue` |
| P31-106 | `existsOfOneEmptyGroupingSetIsTrue` |
| P31-107 | `havingReadsAFieldOfAnAlias` |
| P31-108 | `lambdaArgumentsAreNoColumnsOfTheInput` |
| P31-109 | `nullElementsAreCompared`、`joinKeysStayHashJoinKeys`、`inListsFindAValueWithNullElements`、`simpleCaseAndNullifFindAValueWithNullElements`、`comparisonsOfAViewAndOfTheDefaultDialect` |
| P31-110 | `inListsFindAValueWithNullElements` |
| P31-111 | `simpleCaseAndNullifFindAValueWithNullElements` |
| P31-112 | `joinKeysStayHashJoinKeys`、`comparisonsOfAViewAndOfTheDefaultDialect` |
| P31-113(BE) | gtest 7 个全部 |
| P31-114(BE) | gtest `floatingElements` |

**P31-11 的第一条锚点改了**:列检查搬了位置,原锚点已不存在,改锚到 `if (v42 == null) {`。撤掉 P31-11 后列仍会被聚合检查拦下,但错误类不同,所以 `SparkB31Fix3Test` 里断言错误类的用例仍应变红;请复跑这一项。

**建议跑的测试类**
- 新增:SparkB33Fix2Test、SparkB33Fix1Test。
- 分组集与 HAVING:SparkB31Fix3Test、SparkVersion42ParserTest、SparkVersion42PlanTest、SparkB31Fix4Test、AnalyzeAggregateTest、原生 EmptyParenthesesParseTest。
- 比较:SparkB21FloatKeysTest、SparkB18SemanticsTest、SparkB16LeftoversTest、SparkStatisticsEquivalentsTest、SparkFunctionDispositionTest。
- 视图:SparkViewReadBackTest、SparkViewStoredTypeTest。
- 总体:`Spark*Test`、`Analyze*Test`、SparkTPCDSPlanTest。
- 集群:test_spark_b16、b18、b21、b22、b31_fix3、b33_fix1、b33_fix2。

## 5. 预计变化的回放条目

| 模式 | 条目 | 变化 |
|---|---|---|
| s42a | selectExcept:38 | open:P0 → match |
| s35、s35a、s42 | 无 | |

- 扫描了四个模式里含空分组集、或含 `array(`/`struct(` 等构造器且有比较的语句。两侧都是列名、看不出类型的比较没有扫到。
- grouping_set 的空集条目都带聚合函数,或本来就报错,预计不变。
- grouping_set_grand_total_disabled:0、1 是关掉 4.2 开关的结果,仍是 open:P0,按要求不对齐。
- explain:28/29 含数组的 IN,但计划是空集,预计不变。

## 6. 没有验证的地方

- 编译、单测、checkstyle、clang-format,以及复杂类型比较在新代码上的任何结果。
- 新函数的性能:大数组的比较与 key 序列化没有测。
- key 是 VARCHAR,整列超过 BinaryColumn 上限时会报错(`check_overflow`),不会静默截断;没有测。
- runtime filter、物化视图改写、外连接消除的影响是读代码得出的。
- 3.5 的结论来自 3.5.2 源码,没有 3.5 的 golden。

## 7. 别的发现(没有修)

**静默错结果**
1. GROUP BY、IN 子查询、USING 里,数组元素 -0.0 与 0.0 不归一(Spark 归一)。
2. `SparkFloatingComparisons` 判断连接键时把 lambda 参数当成共同关系,两侧都带 lambda 的浮点等值连接会退化成嵌套循环。结果对,只是慢;新类里已避开。
3. **相关** EXISTS 里没有 GROUP BY 的 HAVING(fix1 的 P31-102):`SELECT x FROM (1, 2) o WHERE EXISTS (SELECT 1 FROM (1) i WHERE y = x HAVING 1 < 2)`,4.2 按源码应为 1、2 两行,b33a 上实测只有 1。不相关的写法已对;3.5 按源码就是只有 1。
4. `SELECT DISTINCT rand() … GROUPING SETS ((), ())`:Spark 可能 2 行,我们 1 行。

**比 Spark 宽松**
5. MAP 的 `=`、`<=>`:Spark 报错,我们能跑。
6. 字段名不同的 STRUCT 相等,`array(true) = array(1)`、`array(1) = array('1')` 等跨类型比较:Spark 报错或规则不同,我们按原生公共类型比较。

**Spark 能跑而我们报错**
7. STRUCT 的 `<` `<=` `>` `>=`;ARRAY/STRUCT 的 BETWEEN、min、max、greatest、least;嵌套数组的 array_max、sort_array、array_sort、array_except、arrays_overlap;按数组排的 max_by、min_by;行构造器的 `=` 与 IN。STRUCT 范围比较和 BETWEEN 可以用这次的 `spark_complex_compare` 做,前提是放开分析器的类型检查。
8. `SELECT DISTINCT count(*) … GROUPING SETS (())`(原生限制);ROLLUP/CUBE 与 GROUPING SETS 嵌套。

## 8. 部署与升级

- **先升 BE 再升 FE**。旧 BE 没有 400218、400219 两个函数,新 FE 发来的数组比较会失败。只换 FE 不够。
- 已有的 Spark 视图按原文回读,含这两类写法的视图升级后结果会变成与 Spark 一致。可在视图定义里查 `GROUPING SETS (()` 和数组、STRUCT 的比较。

## 9. 验证结果(需求负责人,2026-12-23)

**验证中另改的两处**
- P31-115(新增):`WHERE`/`HAVING` 分析前会把 NOT 推进谓词(`ExprUtils#pushNegationToOperands` → `ExprNegateFunction#negate`),新建的谓词没有方言标记,后面的 Spark 改写都不生效。在 b33b 录 R 时发现:`WHERE NOT (a <> array(1, NULL))` 漏行。NaN 的比较从第 18 批起就有同样问题:`WHERE NOT (d <> NaN)`、`!`、HAVING、与 OR 组合都漏行,`NOT (d NOT IN (NaN, 7.0D))` 报 `VectorizedInPredicate value not const`。现在新谓词继承标记;默认方言没有标记,不变。
- 与整个 NULL 字面量的比较(`c = NULL`)保持原生谓词,不再套新函数。

**结果**

| 检查 | 结果 |
|---|---|
| FE 单测 | 2753 条全过(含 Spark*、Analyze*、*Predicate*、*Subquery*、*Expr*) |
| BE 单测 | `SparkComplexComparisonTest.*:SparkFloatKeyTest.*:*Spark*` 424 条全过 |
| checkstyle | 0 |
| 撤改 | P31-105 至 P31-115、P31-11 逐项变红,恢复后与本机一致 |
| 集群 | b33c(fe-core `988e14d90cbec0ad`,be `2d06ba37aa242edd`) |
| SQL 用例 | test_spark*、test_pivot* 51 个文件全过,含新录的 test_spark_b33_fix2 |
| harness | 3.5/4.2 × ANSI 关/开 四组 PASS |
| 回放 | 四模式 PASS;expected 只改 s42a selectExcept:38(open:P0 → match) |
| 连接耗时 | store_returns(2880 万行)连 customer(200 万行),键为单元素数组,3 次:原生 0.60–0.65 s,Spark 方言 0.62–0.65 s |

**没有跑**:TPC-DS、其余 FE/BE 单测、clang-format(环境里没有)、长数组与嵌套数组的性能。

**脚本漏洞**:`cycle.sh revert`/`revert-be` 在机器忙、测试没跑起来时会读上一次的日志,误报 REVERT OK。本批有 4 项因此重跑;已改为先查忙并删旧日志。
