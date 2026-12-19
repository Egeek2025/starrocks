# 第 31 批 fix4:GROUP BY ALL、非布尔 HAVING、结构体字段与下标的名字解析、小簇(审计代理,2026-12-18)

依据:
- N12 的定夺:K 本轮归 known,R2 再做;M 未覆盖的路径写进已知差异;`only found column statistics` 归 `open:native-column-statistics`。
- `audit-b31-fix3.md` 第 3 节列的待细查小簇。

工作树与分支:
- 在单独的 worktree `/home/app/workspaces/starrocks/sr-worktrees/port41-b31fix4` 里改，分支 `feature/spark-sql-dialect-4.1-b31fix4`,从 port41 的 HEAD `bf7b81eb808`(N12)开出。
- 起点：把 port41 工作区里本批 fix1–fix3 的未提交文件原样拷进来(32 个，清单见第 6 节)。没有拷 `progress-b31.md`、`tools/spark-compat/sqltest/*.py`、`audit-b31-R1.md`、`b31/open-native.md`,这些不是我的改动。
- port41 工作树没有碰过。

撤改项从 P31-15 起，到 P31-23。没有编译，没有提交。

Spark 期望值的来源:
- golden 文件:group-by-all*、having、having-and-order-by-recursive-type-name-resolution(只有 4.2 有)、order-by、order-by-ordinal、join-empty-relation、cte、window。
- 本机 Spark 3.5.2 / 4.2.0 实测(第 5 节)。
- 集群只做原生对照和规避写法核对，没有建库。

## 1. 改动

| 项 | 内容 | 位置 |
|---|---|---|
| **P31-15** GROUP BY ALL | 按选择列表里不含聚合的表达式分组；全部表达式都含聚合时是全局聚合(空输入也返回一行)。`FROM` 里有名为 `all` 的列时，按这一列分组(golden:`T(all) GROUP BY all` 返回 3 行)。<br>聚合与聚合外的列混在一个表达式里(`id + count(*)`)报 `[UNRESOLVED_ALL_IN_GROUP_BY]`,4.2 附 `SQLSTATE: 42803`。选择列表里有不存在的列时，照常报列不存在。<br>INT 字面量作分组键时包一层 CAST,免得被当成位置(group-by-all:24、26 的 `SELECT 4 AS a, 5 AS b, 6 AS c, * …`)。<br>原生不支持这个写法，原先报 "Column 'all' cannot be resolved"。两版都改 | 新类 `SparkGroupByAll`。`SelectAnalyzer#analyze` 在选择列表分析之后加一行钩子：只认带 Spark 方言上下文的 `GROUP BY all`,其余原样返回 |
| **P31-16** 非布尔 HAVING | HAVING 条件的最外层是算术或函数调用时，包成 `CAST(... AS BOOLEAN)`,保留非零的分组(having.sql 的 `HAVING SUM(v) + 1` 等 5 条,s42a)。<br>本机两版实测：`HAVING SUM(v)`、`HAVING MAX(v) * 2` 可以执行;`HAVING k`(字符串分组列)报 DATATYPE_MISMATCH.FILTER_NOT_BOOLEAN。所以列引用不包，仍报 "HAVING clause must evaluate to a boolean"。<br>已知缺口：只由分组列构成的数值函数(`HAVING abs(k)`)这里接受,Spark 报错。已写进已知差异 | `SparkRelationBuilder#havingCondition` |
| **P31-17** 小簇 | 同一张表不带别名自连接(`t JOIN t`,也包括 `t JOIN t JOIN t`):右侧的表生成一个别名。原先报 "Not unique table/alias"(join-empty-relation:17、18,两版各 2 条)。<br>差异:`t.c` 读左侧,Spark 报有歧义。已写进已知差异 | `SparkRelationBuilder#buildJoin`、`#hasUnaliasedTable` |
| **P31-18** 小簇 | 集合运算的某个操作数自带 WITH 时(`(WITH cte AS … SELECT …) UNION ALL (WITH cte AS … SELECT …)`),把这个操作数包成 `SELECT *` 子查询。原因：原生分析器只读集合运算本身的 WITH,不读操作数的 WITH。原先报 "Unknown table cte"(cte:39) | `SparkRelationBuilder#visitSetOperation` |
| **P31-19** 4.2 名字解析 | `FROM` 里不带别名的 VALUES 生成别名 `__spark_values_N`。原因：原生只通过关系别名解析 STRUCT 列和它的字段，没有别名时这一列根本无法引用(order-by:5、6;recursive:24、25,报 "Column 'col1' cannot be resolved")。<br>INSERT 的 VALUES 源走 `inlineTableDefault1`,不加别名 | `SparkRelationBuilder#visitInlineTableDefault2` |
| **P31-20** 4.2 名字解析 | HAVING 和 ORDER BY 里，一个名字既是 FROM 的列又是选择列表的别名时，按 Spark 的规则解析：取字段或下标对列的类型适用，就用列;不适用就用别名。两版实测结果相同，所以不按版本区分。<br>(a) `col1.a`:没有任何列能解析出这个路径，而别名 `col1` 是含该路径的结构体时，改成取别名的字段。ORDER BY 取别名本身;HAVING 取别名的表达式，因为 HAVING 先看 FROM 的列。<br>(b) ORDER BY 的 `col1[i]`:别名不是 array/map,而列是时，读列(原先报 "cannot subscript type VARCHAR")。<br>HAVING 的下标不改：别名是 array、列不是时,Spark 报 INVALID_EXTRACT_BASE_FIELD_TYPE(recursive:13、18、23,已是 known:error-class) | 新类 `SparkClauseNames`。`SelectAnalyzer#analyze` 在 GROUP BY ALL 钩子之后再加一行：只改写带 Spark 方言上下文的节点，非方言查询直接返回 |
| **P31-21** 4.2 名字解析 | 按结构体列分组时，`ORDER BY col1.a` 改成显式的字段访问(SubfieldExpr,基列带关系别名)。原生规划器按表达式把 ORDER BY 映射到分组键上，找不到路径，报 "Column 't.col1.a' cannot be resolved"。**这是原生缺陷**:默认方言的 `GROUP BY col1 ORDER BY col1.a` 在集群上同样报错;HAVING 走另一条规划路径，没有问题。方言侧改写，没有改原生代码。<br>按字段本身分组(`GROUP BY col1.a ORDER BY col1.a`)时不改写，否则就不再是分组键了 | `SparkClauseNames#fieldAccess`、`#isGroupedColumn` |
| **P31-22** 小簇 | 窗口上带 FILTER 的聚合:<br>• 4.2:能改写成 CASE 的聚合(sum、count(x)、avg、min、max 等，以及 max_by/min_by)在窗口上也改写;`count(*) FILTER … OVER` 改写成 `count(CASE WHEN cond THEN 1 END)`。4.2 实测 `1 NULL 0 0 / 2 2 1 1 / 3 5 2 2`。<br>• 3.5:报 Spark 3.5 的原文 "Window aggregate function with filter predicate is not supported yet."(实测)。<br>原先两版都报 "sum_if … not supported with OVER clause"。<br>`first_value`/`last_value` 带 FILTER 仍走组合子，报原来的错。4.2 实测 `first_value(v) FILTER (WHERE v > 1) OVER (…)` 返回 1,1,1,看起来过滤没有生效，无法等价改写，所以 window:33 归 known | `SparkExprBuilder#windowFilterAsCase` |
| **P31-23** 小簇 | `spark.sql.prioritizeOrdinalResolutionInSort.enabled=false` 拒绝。4.2 的默认值是 true(SQLConf,4.1.0 引入),这时 golden 与我们一致，报 ORDER_BY_POS_OUT_OF_RANGE。只有设成 false,`ORDER BY 2, b` 才按排序补进来的列解析(order-by-ordinal:18、19、21、24)。原先这个键被静默忽略 | `SparkConfMapper` 的 SEMANTIC_DEFAULTS |

**撤改脚本的连带修改**:P31-23 加在 SEMANTIC_DEFAULTS 末尾,P31-7 那一行不再是最后一项。我把 P31-7 的 on/off 串从 `"true"));` 改成了 `"true"),`。

**测试**
- FE 单测(新):`SparkB31Fix4Test`,13 个测试方法。
  - P31-21 必须走到规划阶段才会失败(分析能通过),所以 P31-19..22 的用例用 `getFragmentPlan`。
- test/sql(新，只有 T):`test_spark_b31_fix4`。注释里的期望值来自 golden 或本机实测。

**撤改项**:`toggle-fixes-p31.py` 增加 P31-15..23。P31-1..23 全部 off→on 和逐项 off→on 之后，sha 都不变(本机验证，覆盖 spark 包、`SparkConfMapper`、`sql/analyzer`)。

**原生文件**:`SelectAnalyzer#analyze` 加了两行钩子(GROUP BY ALL、名字解析),都只对 Spark 方言的节点生效。这与已认可的 `QueryAnalyzer#visitJoin` 钩子是同一种做法。**请你确认这两行可以接受**:做不到的话,P31-15、20、21 只能归 known。

**文档**(en/zh/ja 三份同步)
- 支持：增加 GROUP BY ALL;增加非布尔 HAVING 和窗口 FILTER(4.2 可以执行,3.5 拒绝)。
- 不支持：从规划器清单里删掉 `GROUP BY ALL`。
- 配置：语义键清单加 `spark.sql.prioritizeOrdinalResolutionInSort.enabled`(`true`)。
- 已知差异增加 5 条:
  - **M 未覆盖的路径(N12 要求)**:`count(*) FILTER` 和 `<agg>_if` 组合子路径不检查条件是不是 BOOLEAN。
  - GROUPING SETS 前面列出、但不在任何分组集里的列。附规避写法 `CAST(NULL AS <type>) AS b`,集群实测结果与 Spark 一致。
  - HAVING、ORDER BY 里的 GROUPING/GROUPING_ID。附规避写法：派生表，集群实测。
  - Spark 4.2 能解析的重复列名。
  - 4.2 扩展里少见的写法:first/last 的窗口 FILTER、`HAVING abs(k)`、自连接时 `t.c` 的歧义。

## 2. 待细查小簇的定性

| 簇 | 条数(s35 / s42a) | 定性 |
|---|---|---|
| GROUP BY ALL | 30 / 36 | P31-15 修 |
| 非布尔 HAVING | 0 / 5 | P31-16 修 |
| having-and-order-by-recursive-type-name-resolution | — / 25 | P31-19..21 修 23 条。剩 26、28,见"重复列名" |
| order-by:5、6(无别名 VALUES 的结构体列) | — / 2 | P31-19 修 |
| `Not unique table/alias: empty_table` | 2 / 2 | P31-17 修 |
| `Unknown table cte`(cte:39) | 0 / 1 | P31-18 修 |
| `must be an aggregate expression or appear in GROUP BY`(group-analytics:14、15;grouping_set:1–3) | 两版都有 | **known**,已写进文档。Spark 的语义是：前面列出的列不在某个分组集里时，该列为 NULL;原生只按分组集里的列分组。要实现，得在选择列表、HAVING、ORDER BY 里，把聚合外的这些列改写成 NULL,改动面大，这批不做 |
| `HAVING/ORDER BY clause cannot contain grouping`(group-analytics:25、29、30) | 3 / 3 | **known**,已写进文档。原生只在选择列表里接受分组函数 |
| `ORDER BY position N is not in select list`(order-by-ordinal:18、19、21、24) | — / 4 | P31-23 把这个配置设为拒绝，归 **unsupported**。默认配置下的 10–16 已经一致 |
| `Column 'colN' is ambiguous` 等重复名(order-by:13、recursive:26、28、group-by-alias:27、cte:50、union-resolution-edge-cases:2) | — / 6 | **known**,已写进文档。原因:Spark 知道两个名字指同一个属性(exprId 相同),原生把每个输出列当成独立的列。cte:50 还有一层：未引用的 cte3 也会被分析;实测 4.2 对未引用 CTE 里的缺表同样报错，所以不能靠"丢掉未引用的 CTE"来解决 |
| `first_value_if` 签名(window:33) | — / 1 | **known**,见 P31-22 |
| `only found column statistics` | — / 5 | 按 N12 归 `open:native-column-statistics`,`b31/open-native.md` 第 10 行已有记录，本次不动 |
| cte-legacy:4、10–16 | — | 已是 known(LEGACY 不支持) |

## 3. 没有做的，以及请你定的

1. `SelectAnalyzer` 的两行钩子(见第 1 节"原生文件")。
2. P31-19 的副作用：报错信息里出现生成的别名。不带别名的 VALUES 现在有别名 `__spark_values_N`,原生报错里如果打印列的限定名，会带上这个名字，例如 "'`__spark_values_0`.`a`' must be an aggregate expression"。数据类型错误按 Spark 的方式打印，不受影响。我认为可以接受。
3. P31-17 的歧义差异，已写进文档。
4. GROUP BY ALL 与 P31-9 的交互:`EXISTS (SELECT count(*) … GROUP BY ALL)` 仍然不折叠成 TRUE,因为 SelectRelation 上保留着原来的 GROUP BY 子句。这是保守做法，结果与原先一样。

## 4. 预计计数变化(b31fix4,相对 b31fix3)

- s42a:约 +80。其中:GROUP BY ALL 36、recursive 23、order-by 2、HAVING 5、自连接 2、cte:39 1、窗口 FILTER 若干。
- s35:约 +32。其中 GROUP BY ALL 30、自连接 2。
- known/unsupported 的改判，按第 2 节由工具侧处理。
- **以上都是推算**,没有构建，没有重放验证。group-by-all:20(GROUP BY 关联子查询)只在集群上用原生方言写法核对过。

## 5. 验证命令与实测记录

- 撤改脚本(在本 worktree 里):`python3 P/plan-audit/toggle-fixes-p31.py off|on [P31-n]`。WT 按脚本自身的位置计算，所以作用在本 worktree。
- 本机 Spark(scratchpad `b31/q21.sql`、`q22.sql`、`q23.sql`,两版各跑一次，每次先清 metastore_db):
  - 非布尔 HAVING:`HAVING SUM(v)` 得 3;`SUM` 为 0 时不返回行;`HAVING MAX(v) * 2` 得 1;`HAVING k` 报 FILTER_NOT_BOOLEAN。两版相同。
  - 名字解析的 6 种写法，两版结果相同。另有不带 GROUP BY 的 3 种写法(别名是结构体用别名;列是数组用列)。
  - `SELECT 1 AS col1, col1 … ORDER BY col1` 两版都返回 `1 10`。
  - 窗口 FILTER:3.5 报 "Window aggregate function with filter predicate is not supported yet.";4.2 结果是 sum/count 为 `NULL/2/5`、`0/1/2`,`first_value` 带过滤是 1,1,1。
  - `WITH c AS (SELECT * FROM nosuch_tbl) SELECT 1`:4.2 报 TABLE_OR_VIEW_NOT_FOUND。
- 集群(只读，未建库):
  - 原生 `GROUP BY col1 ORDER BY col1.a` 报错(P31-21 是原生缺陷)，原生 `HAVING col1.a` 可以执行。
  - 原生支持 GROUP BY 子查询和关联子查询。
  - 两个规避写法的结果与 Spark 一致。
- 长行与括号：新增或改动的 Java 行都不超过 120 列;main java 里没有残留 REVERTED。

## 6. 起点文件清单(从 port41 拷入)

docs/{en,zh,ja}/sql-reference/Spark_sql_dialect.md;spark 包的 SparkDialectHooks、SparkExprBuilder、SparkGroupingClauses、SparkOutputNaming、SparkRelationBuilder、SparkStatementBuilder、SparkNaturalJoin、SparkJoinConditionSubqueries、SparkFilterCaseExpr;qe 下的 SessionVariable、SparkConfMapper;QueryAnalyzer;测试 SparkQueryExtTest、SparkB31BlockedStatementsTest、SparkB31QueryFixesTest、SparkB31Fix3Test;P/cycle/cycle.sh;P/notes-b31.md;P/plan-audit/toggle-fixes-p31.py;P/audit-b31-fix1..3.md;test/sql 的 test_spark_b31_blocked、test_spark_b31_range_natural、test_spark_b31_fix3(T)。

fix4 新增或改动的文件:
- 新增:SparkGroupByAll.java、SparkClauseNames.java、SparkB31Fix4Test.java、test/sql/test_spark_b31_fix4/T、本文件。
- 改动:SelectAnalyzer.java、SparkRelationBuilder.java、SparkExprBuilder.java、SparkDialectHooks.java(只把一处注释折行)、SparkConfMapper.java、toggle-fixes-p31.py、三份文档。

## 7. 追加:P31-24 NATURAL JOIN 的列名大小写(2026-12-20)

**问题**:hpdev 上的 harness 探针 `v42_natural_join_case`,即 `select * from (select 1 A, 2 b) x natural join (select 1 a, 3 c) y`,真实 Spark 4.2 返回 `A b c / 1 2 3`,方言返回 4 列。

**本机按探针原 SQL 复现**(两版都是默认配置):

| 版本 | 默认配置 | 加 `spark.sql.caseSensitive=true` |
|---|---|---|
| Spark 3.5.2 | `A b a c / 1 2 1 3` | `A b a c / 1 2 1 3` |
| Spark 4.2.0 | `A b c / 1 2 3` | `A b a c / 1 2 1 3` |

所以这是版本差异:3.5 始终按原样比较列名;4.2 按 caseSensitive 的解析器比较。方言只支持 caseSensitive=false,`=true` 被拒绝。

我在 fix2 里写的"两版都算两列"是错的。当时用的 SQL 是 `s` 和 `S`,我只核对了 3.5 的结果，就把结论推到了两版。

**改法**:`SparkNaturalJoin#resolve` 在 4.2 下不区分大小写地匹配列名，取左侧的写法，并按小写去重。3.5 不变。

**撤改项**:P31-24。P31-1..24 整体与逐项 off→on 之后,sha 都不变。

**测试**:
- 单测:`SparkB31Fix4Test#naturalJoinNamesFollowTheVersion`。
- T:`test_spark_b31_fix4`,4.2 与 3.5 各加一条。
- 原有的 `SparkB31QueryFixesTest#naturalJoinUsesTheCommonColumnsAsWritten` 跑在默认的 3.5 下，期望不变。

**文档**:支持清单里 NATURAL JOIN 的说明按版本写(en/zh/ja)。

## 8. 合并进 port41(2026-12-20)

合并时 port41 的 HEAD 是 b31fix3 的 5 个提交(`b7a344c591a..2ce58125078`)。各文件的处理方式:

- **整文件取 fix4 的版本**:三份文档、`SparkConfMapper`、`SelectAnalyzer`,以及全部新文件。核对过,port41 在这些文件上没有 fix4 之外的改动。
- **取 fix4 的版本，再重放 port41 的 N14 改动**:
  - `SparkExprBuilder`:单个空集不报 P31-11(b);
  - `SparkRelationBuilder`:range 包成 NormalizedTableFunctionRelation;
  - `toggle-fixes-p31.py`:P31-11 的 on 串。
  - 合并后与 port41 原文件对比，被替换的行只有 fix4 自己的替换行。
- **以 port41 为准**:`SparkDialectHooks`(含 N13、N14),`QueryAnalyzer`(N14)。fix4 对 `SparkDialectHooks` 只折了一行注释,N13 已经做过。
- **合并后在 port41 上做的修改**:
  - 已知差异里"HAVING/ORDER BY 的 GROUPING"一条补上 `grouping__id`(见 fix3 审计第 6 节);
  - T 末尾补 `set sql_dialect = 'starrocks';`(N15)。

fix4 worktree 保持合并前的状态，不再使用。P31-24 只改在了 port41,没有改 worktree。

## 9. 实施会话接手补记(2026-12-20，按接管条款)

- `SparkB31Fix4Test.filterOfAWindowAggregate` 原断言 `plan.contains("CASE WHEN")` 与 FE 实际计划不符：计划把聚合里的
  CASE 渲染成 `if(...)`。改为断言 `spark_sum(if(` 与 `count(if(1: v1 > 1, 1, null))`，行为未改；fe-ut 358 个用例全绿。
- 按第 2 节给 `classify.py` 增加规则并补单测：`known:grouping-sets-unlisted-column`（仅 GROUPING SETS 语句）、
  `known:grouping-function-in-having-order-by`、`known:duplicate-column-name`（第 2 节列出的 6 条）、
  `known:window-filter-first-last`；`ORDER BY position N is not in select list` 归 `unsupported:docs-unsupported`。
- 第 2 节之外重新分类发现、并经本机 golden 核对的两处：
  - `column-resolution-aggregate:6`（`SELECT a AS all, b FROM v1 GROUP BY all`）与 `:8`
    （`SELECT k AS lca, lca + 1 AS col FROM v1 GROUP BY all`）：Spark 分别报 `MISSING_AGGREGATION` 与
    `UNSUPPORTED_FEATURE.LATERAL_COLUMN_ALIAS_IN_GROUP_BY`，方言执行成功；b31fix4 已构建部署，本轮不改 FE，
    归 `known:group-by-all-alias` 并写入三语文档的已知差异。
  - `window:34`、`window:36`：修复后窗口 FILTER 改写为 CASE 已执行，但 `ROWS` 帧的 `ORDER BY val_long`
    有并列值，两引擎对并列行的窗口内顺序不同导致结果行不同；归 `tool:nondeterministic-window-order`
    （expected 接受任意结果，仅此两条）。
- P31-23 拒绝 `set spark.sql.prioritizeOrdinalResolutionInSort.enabled=false` 后，同文件后续语句按 N8 规则仍归
  `known:after-unsupported-conf`（order-by-ordinal:18/19/21/24 等）。
