# 第 33 批 fix3:浮点键归一化补全、相关 EXISTS 的 HAVING(审计代理,2026-12-23)

**工作环境**
- 直接改 port41 工作树(分支 `feature/spark-sql-dialect-4.1`,HEAD `7efda762fe2`),未提交。
- 第 1–9 节写于编译之前,是当时的判断;**编译、测试与集群结果见第 10 节**。
- 撤改项 P31-116..131(131 由需求负责人在验证中补)。**动了 BE**(1 个新函数 `spark_complex_normalize`,400220),要重新编译并部署 BE。

**依据**
- 简报的 `b33/fix3-spark-3.5.2.txt`、`fix3-spark-4.2.0.txt`。
- 我另外在本机 Spark 3.5.2(ANSI 关)与 4.2.0(ANSI 开)上跑的约 200 条补充语句(其中约 40 条只跑了 4.2)。
- b33c 集群只读查询:修复前的现状,以及等价写法的结果。

## 1. 结论一览

| 项 | 处理 | 版本 |
|---|---|---|
| P31-116 ARRAY/STRUCT 含浮点的 GROUP BY、DISTINCT | 已改 | 两版 |
| P31-117 ROLLUP/CUBE/GROUPING SETS 的浮点键 | 已改 | 两版 |
| P31-118 PIVOT 的隐式分组键 | 已改(实测确实也错) | 两版 |
| P31-119 UNION/INTERSECT/EXCEPT | 已改 | 两版 |
| P31-120 PARTITION BY、count(DISTINCT) | 已改 | 两版 |
| P31-121 IN 子查询 | 已改;另含一侧浮点、一侧整数的 IN | 两版 |
| P31-122..125 USING / NATURAL(含 LEFT、RIGHT、FULL、SEMI、ANTI) | 已改;STRUCT 列从报错变为可用(FULL 除外) | 两版 |
| P31-126..128 相关 EXISTS / NOT EXISTS 的 HAVING | 已改 | 只有 4.2 |
| P31-129 BE 函数,P31-130 STRUCT 键的字段 | 新增 | 两版 |
| P31-131 SELECT DISTINCT 之后 ORDER BY 该值的表达式 | 验证中发现并修复(第 10 节) | 两版 |

**超出简报字面、但属于同一问题的两处**
- `-0.0 IN (SELECT 0)`:IN 的一侧是 DOUBLE、另一侧是 INT 时 Spark 也按归一化键匹配,我方漏行。只改 IN,NOT IN 不动。
- STRUCT 列的 USING 原来报 `Column 'v' is ambiguous`。简报把 STRUCT 列在 USING 一行里,所以一并修了。

**对简报的一处更正**:3.5 的 `b_grpset`、`c_gs2` 不是"返回空"。Spark 3.5.2 在分析期报错(`UNSUPPORTED_SUBQUERY_EXPRESSION_CATEGORY.ACCESSING_OUTER_QUERY_COLUMN_IS_NOT_ALLOWED`),`-S` 模式下只看到空输出。`c_limit`、`c_having_outer` 也一样。我方同样报错,**不需要改**。

## 2. 浮点键(P31-116..125、129、130)

**根因**:第 21 批的归一化只认标量 `isFloatingPointType`,所以复杂类型全部走原生字节键。另有三个入口当时就没有接:
- grouping sets:repeat 算子直接读原列,`QueryTransformer` 里明确跳过。
- PIVOT:不是查询块,没有方言标记传进 `QueryTransformer`。
- USING/NATURAL:等值谓词由原生分析器生成,没有方言标记;FULL JOIN 的谓词更晚,在 `RelationTransformer` 才建。

**改法**

| 位置 | 改动 |
|---|---|
| BE `spark_complex_normalize(x)` | 深拷贝后,把每层里的 FLOAT/DOUBLE 归一化。输出值需要归一化的地方用它 |
| `SparkFloatingKeys` | 新增 `isFloatingKey`、`inSubqueryKeyType`、`usingEquality`;`normalize`、`key` 按类型选标量或复杂函数 |
| `QueryTransformer` | 归一化列按"源列 → 归一化列"记录;分组键、repeat 列、GROUPING() 参数都读归一化列;聚合参数仍读原值 |
| `RelationTransformer` | 集合运算、PIVOT、FULL USING 三处钩子 |
| `SparkUsingEquality`(新) | USING 的等值谓词换成带方言标记的子类,由 `SparkFloatingComparisons` 改成键比较 |
| `SparkRelationBuilder` | 每个 join 都带方言标记(原来只有 FROM 最外层那个有) |

**保持不变的**
- 不含浮点的 ARRAY/STRUCT、含 MAP 的类型、默认方言:键和计划不变。STRUCT 列的 USING 例外,原来就跑不了。
- NOT IN 子查询:复杂类型保持原生比较(简报说明已对)。
- USING 输出原值:LEFT USING 仍是 `[-0.0]`;FULL USING 是两侧原值的 coalesce。

**视图**:视图按 Spark 原文回读,从默认方言会话里读也带方言标记,结果应与直接执行一致。单测与集群用例都有覆盖,尚未运行。

## 3. 相关 EXISTS 的 HAVING(P31-126..128)

**根因**:没有 GROUP BY 的聚合块对每个外层行恒有一行。4.2 对空输入也计算 HAVING;我方的 semi/anti join 只看得到有匹配的组。

**改法**:`SparkExistsHaving`,在 `SqlToScalarOperatorTranslator#visitExistsPredicate` 接一行钩子。按简报验证过的等价式,改成 `coalesce((SELECT h …), false)`,NOT EXISTS 取反。

**只在需要时改写**(P31-127):把聚合换成空输入的值(count 为 0,其余为 NULL)后折叠 HAVING。结果是假或 NULL 时,semi/anti join 本来就对,保持原计划。例如 `HAVING count(*) > 0`、`HAVING sum(y) > 10`。

**NOT 的形态**:`NOT EXISTS`、`NOT (EXISTS …)`、`! EXISTS`、`NOT (a OR EXISTS …)`、双重 NOT、HAVING 内的 NOT,都写进了单测和集群用例。

**顺带可用**:4.2 下这种子查询带 `ORDER BY`、`LIMIT n`(n ≥ 1)、窗口函数,原来报 `Not support the subquery!`,现在能跑。

**仍不处理的**

| 情形 | 现状 |
|---|---|
| HAVING 里有 count_if、approx_count_distinct、collect_list/set 等空输入非 NULL 的聚合 | 保持 semi/anti join。**4.2 仍可能漏行** |
| HAVING 里再含子查询;引用外层列;非等值相关条件;LIMIT 0;OFFSET | 仍然报错 |

第一行的原因:我方相关标量子查询在无匹配时只把 `count` 补成 0,这些聚合得 NULL。直接改写会把现在正确的结果改错(实测 `collect_list` 的一例多出一行),所以不改写。根治要改标量子查询去相关,见第 7 节第 3 条。

## 4. 对性能与计划的影响

- **标量浮点**:GROUP BY、DISTINCT 等第 21 批已有的路径不变。USING 和 grouping sets 的浮点键从列变成表达式,做法与 ON 连接、普通 GROUP BY 相同。
- **USING 仍是哈希连接**:标量键是 BIGINT,复杂键是 VARCHAR。浮点列不能做分桶列,不影响 colocate;runtime filter 建在键表达式上。
- **复杂类型**:GROUP BY、DISTINCT、集合运算对整列做一次深拷贝;窗口、count(DISTINCT)、IN、USING 每行序列化一次键。只在类型里有浮点时发生。
- **EXISTS 改写**:semi/anti join 变成外连接加聚合,只在 HAVING 对空输入可能为真时发生。子查询的逻辑计划会建两次,只影响规划时间。
- **物化视图改写**:键变成函数后,默认方言建的、按这些键分组的物化视图匹配不上 Spark 查询。语义不同,本该如此;没有实测。
- **NATURAL JOIN 的副作用**:FROM 里内层的 NATURAL JOIN 现在也按 Spark 规则比列名,4.2 不分大小写。与文档写的规则一致,原来只有最外层生效。

## 5. 测试与撤改

- **前端单测** `SparkB33Fix3Test`:25 个用例。键的规则在 3.5 非 ANSI 与 4.2 ANSI 下都跑。
- **BE 单测** `SparkComplexComparisonTest.normalize*`:4 个。建议整类一起跑。
- **集群用例** `test/sql/test_spark_b33_fix3/T/test_spark_b33_fix3`:只有 T。每条语句前的注释是真 Spark 的实测结果;表和视图那一节的预期是按同样规则推出的。
- **撤改**:`toggle-fixes-p31.py` 全部 125 项逐项 off 再 on,文件 sha256 与原来相同;当前是 on。会变红是按代码推断的,没有实跑。

| 撤改项 | 预计变红(SparkB33Fix3Test) |
|---|---|
| P31-116 | `groupByAndDistinctNormalizeNestedValues`、`aggregateArgumentsReadTheValueNotTheKey`、`fieldsOfAStructKeyAreReadFromTheKey`、`groupingSetsNormalizeTheirKeys`、`pivotNormalizesItsImplicitKeys`、`viewsKeepTheKeys` |
| P31-117 | `groupingSetsNormalizeTheirKeys`、`theRepeatNodeReadsTheNormalizedKey`、`aggregateArgumentsReadTheValueNotTheKey`、`fieldsOfAStructKeyAreReadFromTheKey`、`viewsKeepTheKeys` |
| P31-118 | `pivotNormalizesItsImplicitKeys` |
| P31-119 | `setOperationsNormalizeNestedValues`、`viewsKeepTheKeys` |
| P31-120 | `windowPartitionsUseTheKeyOfNestedValues`、`countDistinctUsesTheKeyOfNestedValues`、`viewsKeepTheKeys` |
| P31-121 | `inSubqueryComparesTheKeysOfNestedValues`、`viewsKeepTheKeys` |
| P31-122 | `using*` 4 个、`naturalJoinComparesFloatingKeys`、`onlyTheFloatingColumnsOfUsingAreRewritten`、`everyJoinOfAFromClauseIsASparkJoin`、`viewsKeepTheKeys` |
| P31-123 | `usingOfAStructColumnResolves`、`viewsKeepTheKeys` |
| P31-124 | `usingComparesFloatingKeys`、`naturalJoinComparesFloatingKeys`、`usingOfTwoTypesComparesTheCommonType`、`everyJoinOfAFromClauseIsASparkJoin`、`viewsKeepTheKeys` |
| P31-125 | `everyJoinOfAFromClauseIsASparkJoin` |
| P31-126 | `havingOfACorrelatedExistsIsEvaluatedForAnEmptyGroup`、`everyFormOfNotIsRewritten`、`existsOutsideAWhereConjunctIsRewritten`、`viewsKeepTheKeys` |
| P31-127 | `anExistsThatNeedsARowKeepsItsSemiJoin` |
| P31-128 | `everyFormOfNotIsRewritten`、`viewsKeepTheKeys` |
| P31-129(BE) | gtest `normalize*` 4 个 |
| P31-130 | `fieldsOfAStructKeyAreReadFromTheKey` |

**建议跑的测试类**
- 新增与直接相关:SparkB33Fix3Test、SparkB33Fix2Test、SparkB33Fix1Test、SparkB21FloatKeysTest、SparkStatisticsEquivalentsTest、SparkFunctionDispositionTest。
- 分组集、PIVOT、USING、子查询:SparkB31Fix*Test、SparkVersion42PlanTest、`*Pivot*`、`*Subquery*`、`*Join*`、GroupingSets*Test、AggStructWithGroupingSetsTest。
- 视图:SparkViewReadBackTest、SparkViewStoredTypeTest。
- 总体:`Spark*Test`、`Analyze*Test`、SparkTPCDSPlanTest。
- 集群:test_spark_b21、b23、b31_fix*、b33_fix1、b33_fix2、b33_fix3、test_pivot*。

**回放**:扫描了四个模式里含 USING/NATURAL、分组集、带 HAVING 的 EXISTS、浮点键的条目,**预计没有分类变化**。现有 open:P0 条目都不属于这两类。扫描按语句文本判断,只有列名、看不出浮点类型的语句可能漏掉。

## 6. 没有验证的地方

- 编译、单测、gtest、checkstyle、clang-format,以及新代码在集群上的任何结果。
- 等价式的结果在 b33c 上用手写语句验证过,但改写后的计划没有跑过。
- `spark_complex_normalize` 在大数组和深嵌套上的耗时。
- 物化视图改写、runtime filter 的影响是读代码得出的。

## 7. 别的发现(没有修)

**静默错结果**
1. (已修,audit-b33-fix4.md)NOT IN 子查询写在 SELECT 列表或 OR 里:Spark 走 existence join,标量 `0.0 NOT IN (SELECT -0.0)` 为 false,我方为 true(两版)。数组在 3.5 是 false,4.2 是 true。
2. (已修,audit-b33-fix4.md)`v IN (子查询结果含 NULL)` 写在 SELECT 列表里:不匹配时 Spark 返回 false,我方返回 NULL。
3. 相关标量子查询无匹配时,count_if、approx_count_distinct、collect_list/set 返回 NULL,Spark 返回 0 或 `[]`。第 3 节的限制由此而来。
4. 4.2 的 `collect_set` 对含浮点的数组合并 -0.0 与 0.0,我方保留两个。3.5 两边一致。
5. `GROUPING SETS ((v), (w))` 里 v、w 来自同一列时结果错。原生缺陷,默认方言也有。
6. 3.5 非 ANSI 下,ON 或相关条件里 `INT 列 = DOUBLE 列`,0 与 -0.0 不匹配。
7. FULL JOIN USING 一侧是字符串 `'NaN'`、一侧是 DOUBLE:原生转换得 NULL,Spark 得 NaN。

**Spark 能跑而我们报错**
8. STRUCT 的 PARTITION BY;STRUCT 列的 FULL JOIN USING;多列 `(a, b) IN (子查询)`;无 GROUP BY 的 `SELECT DISTINCT count(*)`。

## 8. 部署与升级

- **先升 BE 再升 FE**。旧 BE 没有 400220,新 FE 发来的复杂类型 GROUP BY 会失败。
- 已有的 Spark 视图按原文回读,含这两类写法的视图升级后结果会变成与 Spark 一致。

## 9. 需要拍板的取舍

1. **count_if 等聚合的 HAVING**(第 3 节):现在写进文档作为已知差异。根治要改标量子查询去相关,影响面超出本批。建议单独立项,连同第 7 节第 3 条一起做。
2. **NOT IN 在 SELECT 列表或 OR 里**(第 7 节第 1 条):可能只需把"是否 null aware anti join"改成同时看是否走 semi/anti 路径,但没有验证。建议下一批做。

## 10. 验证结果(需求负责人,2026-12-23)

**验证中另改的两处**
- P31-131(新增,`QueryTransformer#distinct`):`SELECT DISTINCT v … ORDER BY v[0]`、`size(v)` 报 `missing statistic of col`。归一化只换了输出项的映射,ORDER BY 按别名找到的仍是 DISTINCT 之下的列。标量 `SELECT DISTINCT x … ORDER BY x + 1` 同样报错,按代码看从第 21 批起就有(没有在旧版本上复跑)。现在所有指向原列的名字都换成归一化列。
- P31-130 撤改后测试原本不变红:断言只看计划里有没有归一化函数。改为核对字段从分组键那一列读取(`assertReadsKey`),撤改后变红。

**结果**

| 检查 | 结果 |
|---|---|
| FE 单测 | 4605 条,0 失败,4 跳过(含 SparkB33Fix3Test 26 条) |
| BE 单测 | `SparkComplexComparisonTest.*:SparkFloatKeyTest.*:*Spark*` 428 条全过 |
| checkstyle | 0 |
| 撤改 | P31-116 至 P31-131 逐项变红,恢复后与本机一致 |
| 集群 | b33e(fe-core `57270daa7f15c05e`,be `1f45561da5759fa3`) |
| SQL 用例 | test_spark*、test_pivot*、test_*nan* 55 个文件全过,含新录的 test_spark_b33_fix3(逐条对过真 Spark 实测;不一致的只有已登记差异与不支持的写法) |
| 回放 | 四模式 PASS,没有分类变化 |
| harness | 四组 PASS |

**耗时**(b33e,SF100,3 遍,秒):数组键 GROUP BY 原生 0.37、Spark 方言 0.40;DOUBLE 的 USING 原生 0.27、Spark 方言 0.30(与 ON 相同);DOUBLE 的 ROLLUP 0.71–0.81 对 0.80–0.84;EXISTS … HAVING count(*) = 0(改写)1.09–1.15,HAVING count(*) > 0(不改写)1.12–1.16。

**没有验证**:clang-format;长数组、深嵌套的耗时;其余 FE/BE 单测。

**TPC-DS SF100 run13**(2026-12-23 19:26–21:11,v3 = 6d19bf9f8a7,stage/b33e;真 Spark 结果复用 run12 的)

| 模式 | 版本间 DIFF | 总耗时比 | 与真 Spark 不一致 |
|---|---|---|---|
| native | 0 | v3/v0 0.9839,v3/merge1 0.9998 | — |
| legacy | 0 | v3/merge1 0.9885 | 0 |
| ansi | 0 | v3/merge1 0.9967(不含 q84) | 0(q84 两侧都报错,run12 相同) |

GATE: PASS;没有"较慢且超出噪声"的语句;5 种计划变体 × 3 种模式 DIFF 0;结束后集群制品 IDENTICAL(b33e)。报告在 hpdev:/usr/local/devstack/tpcds-ab/run13/report.md。
