# 第 31 批 fix3:Q-B、Q-C、方言缺口 I/J/K/M 与 R1 的 P2(审计代理,2026-12-18)

依据:
- N9 第 2 节的定夺:visitJoin 钩子认可;Q-B 方言拒绝;Q-C 在分析之后改写;Q-D、Q-L 归 known。
- `audit-b31-fix2.md` 第 1 节的 I、J、K、M。
- `audit-b31-R1.md` 的 P2:s35 282 条、s42a 435 条。

撤改项从 P31-8 起，到 P31-14。未编译、未提交。

Spark 期望:
- 本机 Spark 3.5.2 / 4.2.0 实测，或读 golden 文件。
- 两个文档规避办法在集群上实测过，期望值也用本机 Spark 核对过。
- 集群只用于原生对照，没有建库。

**与定夺不同的一处(请看 Q-C)**:本机实测 Spark 3.5.2 仍保留 count bug,即对没有匹配的外层行 `EXISTS (SELECT count(*) … 关联)` 为假。只有 4.2.0 恒为真。所以 P31-9 只在 4.2 模式生效;3.5 模式现在的结果与 Spark 3.5 一致，不改。

## 1. 改动

| 项 | 内容 | 位置 |
|---|---|---|
| **P31-8** Q-B | 外连接、反连接的 ON 子句里，`IN`、`NOT IN`、`EXISTS` 子查询如果引用了保留侧，明确拒绝，报错前缀是 "Spark SQL syntax is not supported yet: a subquery in the ON condition of … that refers to the rows the join keeps"。保留侧指 LEFT 和 LEFT ANTI 的左侧、RIGHT 的右侧、FULL 的两侧。<br>另外，LEFT SEMI 和 LEFT ANTI 的 ON 子句里引用右侧的子查询(含 NOT EXISTS)也拒绝。原先这类语句报规划器的 "Unknown error"(exists-in-join-condition:21,22,25,26,属 P2)。<br>以下写法放行，因为原来就 match:<br>• 子查询只引用另一侧<br>• 外连接里的 NOT EXISTS<br>• OR 下面的子查询<br>• 内连接<br>• SEMI 连接里引用左侧<br>判断引用哪一侧的方法：分析完成后，看子查询里每个列引用解析到的关系别名，减去子查询内部自己的关系别名。 | 新类 `SparkJoinConditionSubqueries`;`QueryAnalyzer#visitJoin` 分析 ON 之后加一行钩子(与 NATURAL 的钩子同一处，只对方言 JoinRelation 生效) |
| **P31-9** Q-C | 只在 4.2 生效：子查询分析完成后,`EXISTS` 的对象如果是"聚合查询、没有 GROUP BY、没有 HAVING、没有 LIMIT 0 或 OFFSET",整个 EXISTS 改写成 TRUE(NOT EXISTS 改写成 FALSE)。列名照常检查，列不存在仍报错。 | `SparkDialectHooks#afterVisit` / `#existsOfOneRow`。ExistsPredicate 本来就带方言上下文，不用改原生 |
| **P31-10** I | 对 ROLLUP、CUBE、GROUPING SETS 里的分组表达式，按 Spark 的 semanticEquals 规范化：`+`、`*`、`&`、`\|`、`^`、AND、OR、`=`、`<=>` 的操作数排序。一个表达式如果只是前面某个表达式的换序，就替换成前者的拷贝。集群上确认过，原生对重复的分组集保留重复行，与 Spark 相同 | `SparkGroupingClauses#unifyCommutative`,从 `SparkRelationBuilder` 的三处 GROUPING SETS/ROLLUP/CUBE 构造调用 |
| **P31-11** J | (a) 所有分组集都为空(`GROUPING SETS (())` 或 `((),())`)时，select 列表里聚合之外的列报错:3.5 报 MISSING_AGGREGATION,4.2 报 MISSING_GROUP_BY。原先返回了行。<br>(b) 没有分组列时，HAVING 或 ORDER BY 里的 `grouping_id()` 报 UNSUPPORTED_GROUPING_EXPRESSION;select 里的仍为 0。两版都实测过 | (a) `SparkGroupingClauses#checkEmptyGroupingSets`,挂在已有钩子 `SparkDialectHooks#analyzeDroppedClauses` 上;(b) `SparkExprBuilder#groupingCall`、`#inHavingOrOrderBy` |
| **P31-12** M | 聚合的 `FILTER (WHERE …)` 条件不是 BOOLEAN 时报错:4.2 为 INVALID_AGGREGATE_FILTER.NOT_BOOLEAN,3.5 为 "FILTER expression is not of type boolean"。两版实测。<br>只覆盖改写成 CASE 的两条路径(sum/avg/count(x)/min/max 等，以及 max_by/min_by)。`count(*) FILTER` 和 `<agg>_if` 组合子路径未覆盖，见第 3 节 | 新类 `SparkFilterCaseExpr`(CaseExpr 的子类，仅作标记),`SparkDialectHooks#afterVisit` 检查 |
| **P31-13** P2 | LEFT/RIGHT/FULL OUTER、LEFT SEMI/ANTI 连接没有条件时，按 ON TRUE 处理。原先报 "Join condition is missing"。Spark 两版实测，集群确认原生 ON TRUE 的结果一致 | `SparkRelationBuilder#buildJoin` |
| **P31-14** P2 | 在 ROLLUP、CUBE、GROUPING SETS 下,`grouping__id` 等同于 `grouping_id()`。普通 GROUP BY 下仍当作列名 | `SparkExprBuilder#visitColumnReference` |

**测试**
- FE 单测(新):`SparkB31Fix3Test`,共 13 个，每项都有正例和反例。
- test/sql(新，只有 T):`test_spark_b31_fix3`,两版 Spark 的实测值写在注释里。

**撤改项**:`toggle-fixes-p31.py` 增加 P31-8..14。P31-1..14 全部 off→on 和逐项 off→on 之后，sha 都不变(本机验证)。

**文档**(en/zh/ja 三份同步)
- unsupported 增加 2 条:
  - 规划器跑不了的写法清单，对应第 2 节归为 unsupported 的各簇;
  - Q-B 的拒绝范围。
- 已知差异增加 4 条:
  - Q-B:原生缺陷，方言报错。附规避写法"在派生表里先算 IN 标志",集群实测结果等于 Spark。
  - Q-C 的后半(标量 count 带 HAVING 返回 0)和 EXISTS 随版本的行为。附规避写法 `CASE WHEN c >= 2 THEN c END`,集群实测。
  - Q-D:USING/NATURAL 之后不能用限定名访问连接列。
  - Q-L:4.2 的 window-with-aggregates。

## 2. R1 的 P2 逐簇定性(s35 / s42a 条数;s42a 列下面有 13 处写 `—`,未逐条核对)

| 簇 | s35 | s42a | 定性 | 处理 |
|---|---|---|---|---|
| `float(int)`、`float(decimal)`、`decimal(int)`、`double(varchar)` 未解析 | 43 | 44 | fix1 P31-1 已修 | 期望内会变 |
| AMBIGUOUS_ALIAS_IN_NESTED_CTE(cte-nonlegacy 在 3.5 下设为 CORRECTED) | 16 | — | fix2 P31-6 已修 | 期望内会变 |
| `nt1.k`、`nt2.k` 解析不到(USING 之后的限定名) | 18 | 18 | Q-D,归 known | 已写文档 |
| `Column 'all'` / `ALL` / `aLl` 解析不到(GROUP BY ALL) | 44 | 54 | 缺语法。要在解析期判断 select 项是不是聚合，还要处理"`all` 恰好是列名"时以列优先，成本中等 | 本轮写进 unsupported 文档;**建议下一轮实现** |
| EXCEPT ALL / INTERSECT ALL | 46 | 49 | 原生没有。改写需要用窗口函数做 multiset 差和交，成本高 | unsupported 文档 |
| 关联子查询的限制(非等值关联、量化比较、关联列不在 WHERE、集合运算里的关联、带聚合的 IN、EXISTS 里带 ORDER BY+LIMIT 或窗口、"Not support the subquery!") | 25 | 约 70 | 原生规划器的限制 | unsupported 文档 |
| scalar-subquery-set-op 的 `t0a` 解析不到(关联列在 UNION 里) | 32 | 32 | 同上，原生限制 | unsupported 文档 |
| 连接没有条件 | 20 | 28 | 误报错 | **P31-13 已修** |
| `grouping__id` | 5 | 5 | 缺语法，低成本 | **P31-14 已修** |
| RANGE 窗口两端都是有界偏移 | 7 | 7 | 原生限制 | unsupported 文档 |
| WHERE 中有聚合(外层聚合出现在子查询里) | 5 | 4 | 原生限制 | 归入关联子查询那条 unsupported |
| `… must be an aggregate expression or appear in GROUP BY`(group-analytics、grouping 里的表达式分组) | 6 | 约 5 | 待细查 | 下一轮核对，可能要扩展 P31-10 的规范化 |
| ORDER BY 序号不在 select 中、GROUP BY 位置为负 | 3 | 6 | 待细查。order-by-ordinal:18,19 是 `ORDER BY 2, b`,Spark 也报错吗？还没核对 | 下一轮 |
| `max(struct)`、MAP 以 ARRAY/STRUCT 为键做 GROUP BY | 2 | 7 | 原生缺类型支持 | unsupported 文档 |
| `Not unique table/alias: empty_table`(同一张表自连接且不写别名) | 2 | 2 | 待细查 | 下一轮 |
| `PARSE_SYNTAX_ERROR … 'select'`(结尾注释吞掉分号) | 2 | 2 | 工具问题，和 fix2 的 A 簇相同 | 实施会话 |
| s42a 特有:`APPROX NEAREST … BY SIMILARITY`(4.2 新语法) | — | 14 | 缺语法，成本高 | unsupported 文档 |
| s42a 特有：对 GROUP BY 别名做结构体字段访问或下标(`col1.a`、`col1[0]`,having-and-order-by-recursive-type-name-resolution) | — | 约 20 | 4.2 新的解析规则，成本中等 | 下一轮评估 |
| s42a 特有:`HAVING SUM(v) + 1`(非布尔的 HAVING) | — | 5 | 误报错，低成本(按 Spark 隐式转为布尔) | **下一轮做** |
| s42a 特有:`only found column statistics …`(EXISTS 里的 UNION 带关联) | — | 5 | 原生优化器内部错误 | 归原生(open-native) |
| s42a 特有:`Column 'colN' is ambiguous`(cte:50、group-by-alias:27) | — | 6 | 待细查 | 下一轮 |
| s42a 特有:"Unknown error"(SEMI/ANTI 连接里引用右侧的子查询) | — | 13 | 原生规划器缺陷 | **P31-8 改为明确拒绝**,已写文档 |
| 其他零散(`ORDER BY` 里的子查询、`first_value_…` 签名、`Unknown table cte` 等) | 少量 | 约 15 | ORDER BY 子查询归 unsupported 文档;其余待细查 | 下一轮 |

## 3. 没有做的，以及请你定的

- **K(ANSI 下集合运算里 STRING 与数值的类型提升)本轮不修，请定。**
  - 只改输出类型不够。集合运算子查询到输出类型的转换由原生规划器插入，用的是原生 CAST 语义,`'str'` 转成 NULL,不会像 Spark 那样报 CAST_INVALID_INPUT。只改类型会把"值不同"变成另一种"值不同"。
  - 要做对，得在分析期把每个子查询包一层 Spark 严格 CAST 的投影，需要在 `analyzeSetOperation` 加钩子并改写子关系，成本中高。
  - 我倾向先归 known 写进已知差异，留给下一轮。
- **M 的覆盖面**:`count(*) FILTER (WHERE str)` 和走 `<agg>_if` 组合子的聚合(first、any_value、collect_* 等)不检查条件类型。要覆盖，需要给 `_if` 的最后一个参数做同样的标记。
- **GROUP BY ALL、HAVING 非布尔、4.2 的结构体别名字段访问**:都在第 2 节列为"下一轮"。如果要在本批内做，请回复，我按 b31fix4 再交一次。
- **Q-C**:与定夺不同，只在 4.2 生效，原因见开头。

## 4. 预计计数变化(b31fix3,含 fix1–fix3)

- P0 → 有意 unsupported:Q-B 簇(s35 6 / s42a 19)。
- 4.2 的 count-bug 簇 9 条中,EXISTS 那 6 条变 match;标量带 HAVING 的 3 条归 known。
- P1 → match:I(1/1)、J(1/3)、M(0/1)。
- P2:
  - 连接无条件 20/28 条变成可执行;
  - `grouping__id` 5/5 条变成可执行;
  - SEMI/ANTI 的 "Unknown error" 13 条变成 unsupported;
  - fix1/fix2 已修的约 59/44 条会变;
  - GROUP BY ALL、EXCEPT ALL 等约 200/250 条，在实施会话把文档条目接进 classify 之后，从 P2 移到 `unsupported:docs-unsupported`。

## 5. 验证命令

见 `notes-b31.md` N11(一次构建 b31fix3,包含 fix1–fix3)。

## 6. b31fix3 单测失败的修复(2026-12-18,审计代理，在 port41 里改)

hpdev 实跑 `fe-ut-b31fix3.log`,共 2 个 Failure、4 个 Error。逐条说明根因和改法。本机不能编译，每条都写了确认依据。

| 用例 | 根因 | 改法 | 确认依据 |
|---|---|---|---|
| `SparkB31Fix3Test.emptyGroupingSetsRejectAColumnOutsideAnAggregate`(P31-11) | `QueryAnalyzer` 调 `analyzeDroppedClauses` 在 `fillResolvedAST` **之前**,这时 `relation.getOutputExpression()` 还是 null,`checkEmptyGroupingSets` 直接 return | 把这一行既有钩子移到 `fillResolvedAST` 之后 | 读 `SelectRelation#fillResolvedAST`:outputExpr 在这里才赋值。`SparkDroppedClauses.analyze` 只用 relation、orderScope、session,对 analyzeState 的克隆做分析，所以移动顺序不影响它 |
| `SparkB31Fix3Test.existsOfAnAggregateWithoutGroupByIsTrue`(P31-9) | 根因不在 `spark_add`。WHERE 里的 `NOT EXISTS` 由 `ExprUtils#pushNegationToOperands` 重建，新的 ExistsPredicate 不带方言上下文，所以 `isSparkExpr` 为假，钩子没有执行。不带 NOT 的第一条断言能通过，也说明了这一点 | `SparkDialectHooks`:新增 `existsSemantics`,取不到 EXISTS 自己的快照时，取其子查询关系的快照(Spark 解析器给每个 Relation 都挂了快照);`isSparkExpr` 对这种 EXISTS 也返回真 | 读 `ExprNegateFunction#negateExistsPredicate`(`new ExistsPredicate(...)`,没有拷贝上下文);`afterVisit` 的其余分支都按类型判断，并检查 `SparkSemantics.of(...) != null`,对没有上下文的 EXISTS 不会出 NPE |
| `SparkB31Fix3Test.groupingDoubleUnderscoreIdIsGroupingId`(P31-14) | 用例写错。原生分析器只在选择列表里接受分组函数(`verifyNoGroupingFunctions`),`ORDER BY`、`HAVING` 都拒绝，按位置排序也报 "Unsupported expr … in ORDER BY clause"(集群实测)。Spark 在两处都接受(group-analytics.sql:28、33) | 改用例：选择列表里的写法通过;`ORDER BY`、`HAVING` 里的写法断言为原生报错。T 文件改成派生表外排序(集群上用 `grouping_id()` 实测，结果与 Spark 注释一致),另加一条 rejected 语句。**第 2 节、第 4 节的"grouping__id 5/5 变成可执行"更正为每版 2 条**(grouping_set 的两条在选择列表里),group-analytics:24、28、33 与 GROUPING 在 HAVING/ORDER BY 同归 known(文档条目在 fix4 里) | 原生代码路径 + 集群实测 |
| `SparkB31QueryFixesTest.rangeIsOneBigintColumnNamedId`、`rangeAliasRenamesTheColumn`(P31-4) | `buildRange` 返回的是裸的 `TableFunctionRelation`,`QueryAnalyzer#visitSelect` 对 FROM 里单独出现的表函数报 "Table function must be used with lateral join"。我之前在集群上验证的是原生写法 `TABLE(generate_series(...))`,原生解析器会把它包成 `NormalizedTableFunctionRelation`。集群上的构建不含 P31-4(报 "table valued function range") | `buildRange` 返回 `new NormalizedTableFunctionRelation(series)`,与原生 `visitNormalizedTableFunction` 同形(与 Trino 方言单独的 UNNEST 也同形) | 集群原生实测 `TABLE(generate_series(0,2,1)) a(id) JOIN TABLE(generate_series(0,1,1)) b(id) ON a.id = b.id`、`r.id`、`t(i)` 都正确;读 `QueryAnalyzer#visitNormalizedTableFunction`:作用域只暴露表函数，所以 `*` 只有 id。`visitJoin` 里的两个方言钩子对这个连接不起作用(不是 NATURAL,也没有 ON) |
| `SparkVersion42ParserTest.testGroupingIdIsZeroInTheGlobalAggregate`(旧用例，失败在 V35 的 `kept`) | P31-11(b) 的范围定宽了 | 改实现，没有改旧用例：只有单个 `GROUPING SETS (())` 时，`HAVING`/`ORDER BY` 里的 `grouping_id()` 仍为 0;只有多个空集(如 `((),())`)才报错 | **本机实测，两版结果相同**:`GROUPING SETS (())` 下 `HAVING grouping_id() = 0 ORDER BY grouping_id()`、只带 HAVING、只带 ORDER BY 三种都返回 `2`;选择列表里的 `grouping_id()` 是 0;`GROUPING SETS ((),())` 下 HAVING 和 ORDER BY 都报 UNSUPPORTED_GROUPING_EXPRESSION(4.2 附 SQLSTATE 42K0E)。旧用例与 J 的用例都与实测一致 |

撤改脚本:P31-11 的 BUILDER on 串随实现更新。P31-1..14 整体 off→on 与逐项 off→on 之后,sha 都不变(覆盖 spark 包、`SparkConfMapper`、`sql/analyzer`);main java 里没有残留的 REVERTED。

fix4 worktree 的 `SparkB31Fix4Test` 做了只读核对，没有发现同类问题:
- 只在规划阶段才失败的场景，已经用 `getFragmentPlan`;
- 不依赖 `analyzeDroppedClauses` 的先后顺序;
- 没有被 NOT 重建的方言节点;
- 窗口上的 `max_by` 与 `count(CASE …)` 在集群上原生可以执行。
