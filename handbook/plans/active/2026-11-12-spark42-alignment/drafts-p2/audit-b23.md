# 第 23 批审计:Spark 视图的打印与回读(第 1 步：调查与设计;第 4 项小修)

施工说明:`batch23-views.md`。基线 HEAD `33d409c1cbf`。本批只读调查;代码只改了第 4 项小修(未编译、未提交)。
集群 200.100.152.126:9030 只做了只读查询(没有建表、建视图);本机 Spark 3.5.2 与 4.2.0 用 pyspark(`spark-submit`,
`local[1]`,LEGACY)跑了探针。行号都以本批改动前的 HEAD 为准(QueryAnalyzer 第 1572 行改后顺延 3 行)。

## 0 结论速览

| 项 | 结论 |
|---|---|
| 4 小修 | **真会丢改写，而且不是静默错值而是直接报错**:集合运算(UNION/INTERSECT/EXCEPT,含带括号的)的 ORDER BY 项根节点被 Spark 改写替换时,`analyzeOrderByClause` 丢掉返回值，留下的原节点没被 visit、没有类型，查询报 `slot type shouldn't be invalid`。已修(U1),加 FE 单测与撤改脚本 |
| V1–V8 | 根因都是"视图存分析后 AST 的 StarRocks 打印、回读时按原生 SQL 重新分析",逐条见第 2 节。V3、V6 打印层修不了(原生语法不接受、调用不带方言标记) |
| V9 | **不是缺陷**:Spark 3.5.2、4.2.0 同样把 `cast(dt as int)` 命名为 `dt`,建视图同样报重名(`COLUMN_ALREADY_EXISTS`)。另 3 条 Spark 直接拒绝建视图(要求显式别名),见 2.9 |
| 第 2 项 | 视图主体按原生 SQL 重读，没有 `Relation.dialectContext`,第 21 批 T7(GROUP BY、DISTINCT)、T8(集合运算)、T10(IN 子查询)的规划器规范化全丢;AST 层的 T6、T9、T11、T12 随文本保存，不丢 |
| 第 3 项 | 报错文本用 `ExprToSql.toSql`(分析后的 SlotRef 带库名表名、二元运算不加括号),与视图无关，独立小修 |
| A/B | **推荐 B**(保存 Spark 原文 + 冻结的方言设置 + 建视图时的 catalog/库，回读按 Spark 方言解析),保留现有 `inlineViewDef` 作回退。理由见第 4 节;要人定的事见第 5 节 |

另外发现同类问题(本批不修，建议排进视图批或下一批):`SelectAnalyzer.rewriteGroupByAlias`(第 742 行)丢弃返回值，
`GROUP BY ROLLUP(x / 2)`、`CUBE(x % 2)`、`GROUPING SETS((x % 2), ())` 在 Spark 方言直接执行就报
"must be an aggregate expression or appear in GROUP BY"(集群实测，见 1.4)。

## 1 第 4 项小修(U1)

### 1.1 根因

`ExpressionAnalyzer.analyze`(第 165 行)的约定是"调用方必须使用返回的表达式":`bottomUpAnalyze`(第 432–470 行)对
Spark 节点先跑 `SparkDialectHooks.beforeVisit`(第 177 行),返回非空就**不 visit 原节点**直接返回替换;否则 visit 后
再跑 `afterVisit`(第 230 行),也可能返回替换。根节点被替换时，只有用返回值的调用方能拿到改写;子节点的替换由
`setChild` 写回，不受影响(与第 21 批 T13 完全同构)。

`QueryAnalyzer.analyzeOrderByClause`(第 1555–1580 行)第 1572 行 `analyzeExpression(expression, ...)` 丢弃返回值，
随后 `expression.getType().canOrderBy()` 与 `orderByElement.setExpr(expression)` 用的都是原节点。它服务两处:
`visitSubqueryRelation`(第 1546 行)和 `analyzeSetOperation`(第 1742 行)。普通 SELECT 的 ORDER BY 走
`SelectAnalyzer`(第 497–514 行),用了返回值，不受影响。Spark 方言的 ORDER BY 挂在集合运算节点本身
(`SparkRelationBuilder.visitQuery` 第 141–162 行),所以 `... UNION ... ORDER BY <表达式>` 一定走这里。

会替换根的 Spark 改写(按出现位置):
- `beforeVisit`:日期加减(`d + 1` → `days_add`)、数值运算(`/` → `spark_divide`、`%` → `spark_remainder`、ANSI 下
  `+ - *`、浮点一元负号)、`CAST(string AS DOUBLE/DECIMAL/DATE/...)` → Spark 报错版函数、`map(..)[k]` → CASE、
  `typeof(<含聚合>)`。原节点**没被 visit**,`type` 为空 → 报错。
- `afterVisit`:浮点比较 `NaN` 规则(`f > 2` 等)、IN、BETWEEN、简单 CASE、struct 按名下标、`map()`、
  `year/month/...` 结果类型、`abs/negate` 常量折叠、DECIMAL sum/avg。原节点已按原生语义 visit → **静默按原生语义排序**。

### 1.2 复现(集群只读查询，部署的是 b21 之后的构建)

| 语句(`SET sql_dialect='spark'; SET spark_version='3.5';`) | 集群 SR | Spark 3.5.2 / 4.2.0 |
|---|---|---|
| `SELECT 1 AS x UNION SELECT 3 ORDER BY x / 2` | `slot type shouldn't be invalid` | 1、3 |
| `SELECT DATE'2024-01-01' d UNION SELECT DATE'2024-01-03' ORDER BY d + 1` | 同上 | 2024-01-01、2024-01-03 |
| `SELECT 4 AS x INTERSECT SELECT 4 ORDER BY x % 3` | 同上 | 4 |
| `SELECT 4 AS x EXCEPT SELECT 5 ORDER BY x * 2` | 同上 | 4 |
| `(SELECT 1 AS x UNION SELECT 3) ORDER BY x / 2` | 同上 | 1、3 |
| `SELECT CAST('NaN' AS STRING) s UNION SELECT '1' ORDER BY CAST(s AS DOUBLE) DESC` | `Unknown error` | NaN、1 |
| `SELECT x FROM (SELECT 1 AS x UNION SELECT 3) t ORDER BY x / 2`(普通 SELECT 的 ORDER BY) | 1、3 | 1、3 |
| 原生方言 `SELECT 1 AS x UNION SELECT 3 ORDER BY x / 2` | 1、3 | — |

`afterVisit` 一类的静默差异(如 `ORDER BY f > 2 DESC, f`,Spark 为 NaN、1.5)在集群上没能区分:集群上 Spark 方言的
`NaN > 2` 在 SELECT 列表里也返回 false(`SELECT f > 2 FROM (...)` 两行都是 0),说明这条比较本身另有差异或改写未覆盖，
不是本小修的范围，记在第 6 节。

### 1.3 修法与测试

- `QueryAnalyzer.java` 第 1572 行改为 `expression = analyzeExpression(expression, new AnalyzeState(), scope);`,加注释。
  原生方言 `analyze` 返回原节点，行为不变。
- 新 FE 单测 `fe/fe-core/src/test/java/com/starrocks/connector/parser/spark/SparkSetOperationOrderByTest.java`:
  - `testTheOrderByOfASetOperationKeepsTheRewrite`:3.5 与 4.2 下 UNION `order by tc / 2` 含 `spark_divide(`,
    INTERSECT `order by tc % 3` 含 `spark_remainder(`,EXCEPT `order by ti + 1` 含 `days_add(`,带括号的 UNION 也含
    `spark_divide(`。撤改后在第一条就抛 SemanticException(红)。
  - `testOtherOrderByItemsAreUnchanged`:列引用与序号 ORDER BY 照常有 `order by:`;原生方言不出现 `spark_divide(`。
- 撤改:`plan-audit/toggle-fixes-u.py`(U1,把赋值改回裸调用并打 `REVERTED U1`)。本机做了 off→off→on→on 往返，
  前后 `git diff` 的 sha256 相同,`REVERTED` 无残留。
- `cycle/cycle.sh`:`revert` 认 U 项(正则、`uitems`、off/on 各一行，恢复时先 U 后 T),同步前缀加 `-u`,
  用法注释同步(顺手把"前端 T6-T12"改成 T6-T13)。`bash -n` 通过。

### 1.4 同类位置(只记录，未改)

逐个看了 `QueryAnalyzer`、`SelectAnalyzer` 里丢弃 `analyzeExpression` 返回值的调用:

| 位置 | 判断 |
|---|---|
| `SelectAnalyzer.rewriteGroupByAlias` 第 742 行(ROLLUP/CUBE/GROUPING SETS) | **会丢**。集群实测 `GROUP BY ROLLUP(x / 2)`、`CUBE(x % 2)`、`GROUPING SETS((x % 2), ())` 都报 "must be an aggregate expression or appear in GROUP BY"。修法同 U1(用返回值，并写回分组集列表) |
| `SelectAnalyzer.analyzeGroupBy` 第 634 行 | 用了返回值，但只放进 `analyzeState`,没写回 `GroupByClause`,这正是 V5 的根因(见 2.5) |
| `QueryAnalyzer` 第 1804–1890 行 PIVOT | 有意保留分析后的原节点(`SparkDialectHooks.afterVisit` 注释:"A caller that keeps the analyzed node ... (PIVOT) keeps the Spark aggregate") |
| `QueryAnalyzer` 第 1923 行表函数参数 | 抽查 `LATERAL VIEW explode(map(a, 'x'))`、`explode(array(a / 2))` 都正确(替换发生在参数的子节点上);没穷举 |
| 第 263–285 行(生成列)、第 1491 行(skew 列)、`SelectAnalyzer` 第 294、784 行 | 列引用或常量，Spark 改写不会替换根 |

## 2 V1–V9 与第 2、3 项的根因和修法

背景机制(第 16 批):Spark 会话的 CREATE/ALTER VIEW 在 `ViewAnalyzer`(第 88–91、141–144 行)用
`SparkViewDefinitions.toSql` 把**分析后的** AST 打印成 StarRocks SQL 存进 `View.inlineViewDef`(gson `i`);
读视图时 `View.getQueryStatement`(第 109–128 行)用 `SqlParser.parse(inlineViewDef, sqlMode)` **按原生方言**解析,
再走原生分析。`TypedLiteralVisitor`(第 85–218 行)只改字面量的打印。用户写的 Spark 原文另存在
`View.originalViewDef`(gson `o`,`ViewAnalyzer` 第 96 行取原语句子串，写入时 `SqlCredentialRedactor.redact`),
只用于 `SHOW CREATE VIEW` 与 `information_schema.views`(`View.getDDLViewDef` 第 145 行、`getInlineViewDefWithoutCredential`
第 154 行)。集群实测:`SHOW CREATE VIEW spark_diff.schema_pmod_string__v` 显示 Spark 原文
`SELECT pmod('5','3') v FROM diff_t`,执行的却是 `spark_pmod(5.0, 3.0, 0)`。

因此"哪些改写会保留":AST 上原地改写成 `spark_*` 函数或换成别的原生节点的，随打印保存;只存在于分析状态
(`AnalyzeState`)、规划器(`QueryTransformer` 等按 `Relation.dialectContext` 判断)、计划校验器(按 `CallOperator.isSparkDialect`)
或依赖"节点带 SparkSemantics"的改写，回读后全部消失;打印出的文本若原生语法不认、或原生分析给出别的类型，就建不了
或值变。

| # | 根因(文件、函数、行号) | A 修法(打印层) | A 难度/风险 | B 下 |
|---|---|---|---|---|
| V1 | `FunctionAnalyzer.getAdjustedAnalyzedFunction` 第 1007–1018 行把 `typeof(x)` 的参数原地换成类型名字面量(Spark 下 `'string'`),函数换成 `typeof_internal`;打印器照常打出 `typeof('string')`,原生回读对 VARCHAR 字面量求 typeof 得 `'varchar'` | `TypedLiteralVisitor.visitFunctionCall`:fn 为 `typeof_internal` 时直接打印其字面量参数(`'string'`) | 小;低 | 自然修好 |
| V2a/V2b | `SparkViewDefinitions.markValue`(第 174 行)只给"值位置"的整数字面量带类型(`VALUE_FUNCTIONS` 第 75 行),函数实参(如 `spark_shift_right_unsigned(-8, 1)` 的 BIGINT `-8`)照文本打印，回读按值定型成 TINYINT,解析出 INT 版本 → 值错;另 `typedLiteral` 第 263–271 行用 `new IntLiteral(value)` 估计回读类型，但文本 `-128` 回读是 `-(128)`(SMALLINT),估计不准(V2b `cast(128 as tinyint)`) | 实参位置也按 fn 签名带类型(`CAST(-8 AS BIGINT)`),只保留确需裸字面量的位置(序号、窗口帧、interval、round 标度、lag 偏移等);回读类型按解析器对负数文本的处理估计 | 中;中高:要穷举"必须是裸字面量"的位置，漏一个就让视图建不了(第 16 批已因此只做值位置) | 自然修好 |
| V3 | DISTINCT 聚合原地改名为 `spark_sum/spark_avg/spark_percentile_approx` 并保留 DISTINCT;原生语法 `StarRocks.g4` 只允许少数聚合名带 DISTINCT,打印出的 `spark_sum(DISTINCT d, 0)` 解析失败 | 要么改原生语法(任意函数名接受 DISTINCT,上游文件),要么打印成原生 `sum(DISTINCT d)`(丢 Spark 语义) | 大;改语法影响所有方言 | 自然修好 |
| V4 | `SparkRelationBuilder.buildSelectGenerator`/`lateralJoin`(第 525–551 行)在没有 FROM 时 `left` 为 null,`AST2StringVisitor.visitJoin` 第 689 行 `visit(null)` 打成 `null` | 打印器遇到左侧为 null 的 LATERAL 连接只打印右侧表函数;或构建器在没有 FROM 时直接把表函数当 FROM | 小;低 | 自然修好 |
| V5 | `SelectAnalyzer.analyzeGroupBy` 第 634 行拿到替换后的 `spark_remainder(..)` 只放进 `analyzeState`,没写回 `GroupByClause`;打印器 `AST2StringVisitor.visitGroupByClause` 第 1679 行打印 `oriGroupingExprs`(原 `id % 3`),SELECT 项打印替换后的函数，回读时两边对不上 | 分析时把替换写回 `GroupByClause` 的 groupingExprs/oriGroupingExprs(与 U1 同类);ROLLUP 等走 `rewriteGroupByAlias` 同改 | 小中;要确认别名展开写回后打印仍正确 | 自然修好 |
| V6 | `SparkDistinctAggChecker`(N-I6,第 98–118 行)只检查 `CallOperator.isSparkDialect()` 的 DISTINCT 调用;回读后是原生调用，不受守卫，落进**原生自身的缺陷**:集群上原生方言 `SELECT count(DISTINCT x), sum(DISTINCT x) FROM (SELECT 1 x UNION ALL SELECT 1 UNION ALL SELECT 2) t` 就是 `3, 4`(同样查询换成真实表 `diff_t` 则正确,只有全常量输入时多 DISTINCT 不去重) | 打印层无从表达"这是 Spark 调用"。只能修原生多 DISTINCT 去重(上游规划器缺陷，单独立项),或回读后给调用打方言标记(会触发表达式层 Spark 改写二次执行，不可行) | 打印层不可修 | 回读后调用带 Spark 标记，守卫照常报错，与直接执行一致 |
| V7 | `VarBinaryLiteral.getStringValue` 是十六进制文本，打印成 `'4142'`,回读是字符串 | `TypedLiteralVisitor.visitLiteral` 对 `VarBinaryLiteral` 打印 `X'4142'`(原生词法 `BINARY_SINGLE_QUOTED_TEXT` 支持) | 小;低 | 自然修好 |
| V8 | `AST2SQLVisitor.buildColumnName`(第 107–122 行)用 `` '`' + name + '`' `` 拼标识符，不转义名字里的反引号(原生词法支持 ``` `` ``` 转义,`StarRocksLex.g4` 第 596 行);自动列名 `spark_to_json(CAST(NULL AS struct<`a` int(11)>))` 里有反引号 | 打印时把 `` ` `` 双写(Spark 打印器重写，或上游 `AST2SQLVisitor` 一并修，原生视图有同样问题);自动列名带内部函数名 `spark_*` 是命名问题，另见 2.9 | 小;低 | 第一层视图不再出现内部名;嵌套视图仍需转义(B 下嵌套视图的外层同样存原文，不经过打印，自然不出现) |
| V9 | 不是缺陷，见 2.9 | — | — | — |
| 第 2 项 | 第 21 批 T7 `QueryTransformer` 第 95 行(`isSpark(queryBlock) \|\| anySpark(groupBy)`)、T8 `RelationTransformer` 第 336 行、T10 `SqlToScalarOperatorTranslator` 第 751 行都按 `Relation.dialectContext` / 节点上的 SparkSemantics 判断;原生回读的 AST 没有这些标记 | T7/T8 可在回读后给 Relation 打标记(View 存一个"Spark 视图"标志，`QueryAnalyzer.visitView` 给主体里每个 Relation 设 dialectContext);T10 依赖 InPredicate 节点上的 SparkSemantics,打标记会让表达式层改写再跑一遍，做不到 | 中;T10 修不了 | 自然修好 |
| 第 3 项 | 见 2.10 | — | — | 与 A/B 无关 |

### 2.9 V9 与"自动列名的视图"(Spark 实测)

本机 Spark 3.5.2 与 4.2.0 结果相同:

- `select id, cast(dt as int), cast(dt as bigint), ...` 的列名是 `id, dt, dt, dt, dt`;`CREATE VIEW` 报
  `[COLUMN_ALREADY_EXISTS] The column `dt` already exists`。只有一个 `cast(dt as int)` 时视图建成，列名 `dt`。
  **SR 的命名与报错时机都和 Spark 一致,V9 的 `v42_ts_int_column` 是工具误报。**
- `v42_date_minus_int`、`v42_date_column_int`、`v42_user_words_function` 三条：Spark 不是重名，而是
  `[CREATE_PERMANENT_VIEW_WITHOUT_ALIAS] Not allowed to create the permanent view ... without explicitly assigning an
  alias for the expression "date_sub(DATE '2026-11-12', 7)"`。V8 的 `to_json(cast(null as struct<a:int>))` 同样被拒
  (`"to_json(NULL)"`)。即 Spark 不允许用自动生成的别名建永久视图(列引用和 CAST 列除外),SR 允许。
- 结论:V9 无需修;"SR 是否像 Spark 一样拒绝自动别名的视图"是一个新的取舍(第 5 节 Q4)。

### 2.10 第 3 项：报错里的列名带库名表名

根因:Spark 方言的 DATATYPE_MISMATCH 报错(约 41 处，集中在 `SparkFunctionRewriter`,如 `booleanArithmetic` 第 1397 行、
`binaryOperatorMismatch` 第 2427 行、`sqlOf` 第 2367 行，以及 `SparkExpressionAnalysis` 第 452 行)用 `ExprToSql.toSql`
打印表达式：分析后的 SlotRef 带 `` `db`.`tbl`. `` 前缀，二元运算不加括号。Spark 用 `toPrettySQL`:属性只打名字、
不加反引号，二元运算 `(b + 1)`(本机实测 `SELECT b + 1 FROM (SELECT true b) t18v` →
`Cannot resolve "(b + 1)"`;`abs(b)` → `"abs(b)"`、`however "b" has the type`)。

修法：新增一个 Spark 报错文本打印器(继承 `AST2SQLVisitor`,`setColumnWithTableName(false)`、`setWithBackquote(false)`,
二元运算与比较外加括号，已改写的函数按 `dialectRewrite`/原名打印 Spark 函数名),把 `sqlOf` 与各处 `ExprToSql.toSql`
换成它。影响:b18 的 R 里已改成 `[REGEX]` 的 18 处可以改回精确文本;allowlist 里按报错文本登记的 M4 条目要复核。
与视图无关，可单独做，也可并入本批。

### 2.11 第 2 项的复现 SQL(留给实施者，需在集群建视图，先问需求负责人)

直接执行(集群只读实测，已是 Spark 结果):下列四条依次为 2、1、1、1。

```sql
SET sql_dialect='spark'; USE spark_diff;   -- diff_edges: id 1 = 0.0, 2 = -0.0, 3 = NaN(c_double)
SELECT count(*) FROM (SELECT c_double FROM diff_edges WHERE id IN (1,2,3) GROUP BY c_double) t;
SELECT count(*) FROM (SELECT DISTINCT c_double FROM diff_edges WHERE id IN (1,2)) t;
SELECT count(*) FROM (SELECT c_double FROM diff_edges WHERE id = 1 UNION SELECT c_double FROM diff_edges WHERE id = 2) t;
SELECT count(*) FROM diff_edges a WHERE id = 2 AND c_double IN (SELECT c_double FROM diff_edges WHERE id = 1);
-- 存成视图后(预期当前构建为 3、2、2、0,修好后应为 2、1、1、1)
CREATE VIEW b23v_group AS SELECT c_double FROM diff_edges WHERE id IN (1,2,3) GROUP BY c_double;
CREATE VIEW b23v_distinct AS SELECT DISTINCT c_double FROM diff_edges WHERE id IN (1,2);
CREATE VIEW b23v_union AS SELECT c_double FROM diff_edges WHERE id = 1 UNION SELECT c_double FROM diff_edges WHERE id = 2;
CREATE VIEW b23v_in AS SELECT id FROM diff_edges a WHERE id = 2 AND c_double IN (SELECT c_double FROM diff_edges WHERE id = 1);
SELECT (SELECT count(*) FROM b23v_group), (SELECT count(*) FROM b23v_distinct),
       (SELECT count(*) FROM b23v_union), (SELECT count(*) FROM b23v_in);
DROP VIEW b23v_group; DROP VIEW b23v_distinct; DROP VIEW b23v_union; DROP VIEW b23v_in;
```

## 3 两种思路的具体设计

### 3.1 A:打印层修补

按第 2 节表格逐条改 `SparkViewDefinitions`(V1、V2、V4、V7、V8),分析器写回(V5),Relation 标记(第 2 项的 T7/T8)。
V3 需要改原生语法;V6、第 2 项的 T10 做不到。不改元数据。

### 3.2 B:保存 Spark 原文，按 Spark 方言回读

现有结构已经为 B 准备了大半：
- Spark 原文已经存了(`View.originalViewDef`,`SHOW CREATE VIEW` 已经显示它)。
- Spark 解析器把方言设置的快照挂在每个节点上，分析期读节点、不读会话(`SparkSemantics.of(Expr)` 第 128 行注释:
  "a view body under another statement entirely"),`SparkDialect.parse` 第 65 行用 `SparkSemantics.enter` 打开解析作用域。
- 外部视图已有同样的模式:`ConnectorView.getQueryStatement`(Hive/Iceberg/Paimon)存外部方言原文与 catalog/库，
  按方言解析后 `formatRelations` 给未限定的表名补 catalog/库(跳过 CTE 名)。

要做的事:
1. `View` 新增持久化字段(gson 新键):方言 `spark`;冻结的 `SparkSemantics`(version、ansi、timeParserPolicy、
   sizeOfNull、caseSensitive;digitMode 由版本推出)与 `spark_default_catalog`;建视图时的 catalog 与库;不脱敏的
   Spark 原文(`originalViewDef` 写入时做了凭据脱敏，不能直接拿来解析;Spark 会话的视图能否含 FILES() 凭据待查)。
   `CreateViewStmt`/`AlterViewClause`、`LocalMetastore.createView`(第 5052–5060 行)、`AlterViewInfo` 日志与
   `AlterJobMgr` 回放(第 787–839 行)一并带上。
2. `View.getQueryStatement` 与 `checkInlineViewDef`:有方言字段时用 Spark 解析器(不走降级 `DialectDowngradePolicy`)
   在冻结快照下解析原文，再像 `ConnectorView.formatRelations` 那样补库名;否则照旧按原生解析 `inlineViewDef`。
   `getTableRefs`、`PreResolvedViewBodies`(第 55–89 行，缓存键)、`PlannerMetaLocker`(第 189、734 行)比较的键要
   加上方言字段。
3. 视图主体的名字大小写:`SparkCaseInsensitiveNames.bindAnalysis` 现在按"整条语句是 Spark"绑定;原生语句里展开
   Spark 视图时要在 `QueryAnalyzer.visitView`(第 1583 行起，已有 connector 视图的别名大小写处理)按视图绑定一次。
4. `inlineViewDef` 照旧用第 16 批打印器写，作回退:旧 FE 读新元数据(降级)时忽略未知 gson 键，按今天的方式读视图;
   Iceberg 等外部目录的视图(`ConnectorViewDefinition` 用 `STARROCKS_DIALECT` 存 `inlineViewDef`)不变。
5. 会话级判断里有一处按会话方言:`SparkRaisingFunctions.skipConditionalReuse`(第 165 行)。ANSI 视图在原生会话里由
   `keepInConditionalBranch` 兜底(已有注释说明),B 不改变这一点，但需要用例确认。

### 3.3 对比

| 方面 | A 打印层修补 | B 保存原文、Spark 回读 |
|---|---|---|
| 能修的项 | V1、V2(部分,依赖位置穷举)、V4、V5、V7、V8;第 2 项只修 T7/T8 | V1–V8 与第 2 项全部(V6 变成与直接执行一致的报错) |
| 修不了的 | V3(除非改原生语法)、V6(除非修原生多 DISTINCT 缺陷)、T10 | 无已知;但旧视图不受益(见升级) |
| 改动范围 | `SparkViewDefinitions`、`SelectAnalyzer` 写回、`QueryAnalyzer.visitView` 打标记;V3 要改 `StarRocks.g4` | `View`、`CreateViewStmt`/`AlterViewClause`/`AlterViewInfo`、`LocalMetastore`、`AlterJobMgr`、`ViewAnalyzer`、视图解析入口与两处缓存键、名字大小写绑定;约 10 个文件，多为原生文件 |
| 长期维护 | 每批新的 Spark 改写都要考虑"打印后回读是否等价",第 16、17 批已出现 10 类;一直是开放清单 | 一次性;以后的改写自动随视图生效 |
| 风险 | 单条小、但总量大;V2 的位置穷举出错会让视图建不了 | 元数据格式变化(新 gson 键、日志字段);视图展开路径变化;Spark 解析器性能(每次展开解析一次，可借 `PreResolvedViewBodies`);未限定表名的补全若有遗漏会读错库 |
| 升级兼容 | 新打印只影响新建/ALTER 的视图;旧视图不变 | 旧视图没有方言字段，照旧按原生读(行为不变);新 FE 降级到旧 FE 时新视图退回 `inlineViewDef`,即今天的行为。可选：对旧视图用已存的 `originalViewDef` 自动迁移——但缺冻结设置与建视图时的库，只能猜，**不推荐** |
| SHOW CREATE VIEW / information_schema.views | 不变:显示 Spark 原文，但执行的是打印文本(两者语义可能不同，今天就是这样) | 显示的原文就是执行的定义，二者一致;仍不带方言与设置，用户在原生会话重放会按原生解释(与今天相同)。可选在输出里加注释标出方言与设置(Q3) |
| 物化视图 | Spark 会话不能建 MV(定义语句不降级);原生 MV 引用 Spark 视图时按打印文本展开 | 原生 MV 引用 Spark 视图时按 Spark 原文展开，刷新与改写一致;MV 自身的 `originalViewDefineSql` 不变。需要回归 `SparkMaterializedViewDialectTest` 与按函数名匹配的改写 |
| 跨方言读视图 | 原生/Trino 会话读到的是打印文本的原生语义;与 Spark 会话直接执行不一致的地方就是 V1–V8 | 任何会话都按冻结的 Spark 设置分析，与建视图时直接执行一致;这正是"冻结 ANSI"(`SparkAnsiViewFreezeTest`)现有约定的推广 |
| 与 Spark 的对应 | — | Spark 本身就是 B:视图存原文 `viewText`,并在视图属性里存 `view.sqlConfig.*`(建视图时的 SQL 设置)和 `view.catalogAndNamespace`,读视图时按这些设置重新分析(本机 `SHOW CREATE TABLE` 显示的就是原文) |

## 4 推荐

**推荐 B,按"原文 + 冻结设置 + 建视图时的 catalog/库"实现，保留 `inlineViewDef` 作回退,旧视图不迁移。** 理由:

1. A 修不了 V3、V6、T10,其中 V6 是静默错值;要修 V3 得改原生语法，要修 V6 得修原生规划器缺陷，代价不比 B 小。
2. A 是开放清单：第 16 批修字面量、第 17 批又查出 10 类，每批新增的 Spark 改写都可能在视图里失效;B 一次解决。
3. 代码里已有 B 需要的全部机件(原文已存、节点带快照、外部视图的同款模式),Spark 本身也是这样做的。
4. 兼容性可控：新增字段对旧 FE 透明，旧视图行为不变。

B 之外仍需单独处理的:
- 第 3 项(报错文本)与 A/B 无关，建议本批一并做(小)。
- 1.4 发现的 ROLLUP/CUBE/GROUPING SETS 丢改写(直接执行就错，与视图无关),建议本批按 U1 的样子一并修。
- 原生多 DISTINCT 对全常量输入不去重(V6 暴露的原生缺陷),是上游问题，建议登记、不在本批修。
- B 落地前，现有的 Spark 视图仍有 V1–V8;文档的"重建视图"提示要更新为"B 上线后重建可获得一致语义"。

如果人选 A:建议只做低风险的 V1、V4、V7、V8、V5(写回)与第 2 项的 T7/T8 标记，V2 只补"结果类型随实参变"的函数
(按 fn 签名),V3/V6 写进文档的已知差异。

## 5 待人确认

- **Q1 总体思路**:B(推荐)还是 A。
- **Q2 旧视图**:B 只对新建/ALTER 的视图生效，旧视图不自动迁移(推荐),在发布说明里提示重建;还是尝试用已存的原文
  加"当前会话设置"自动迁移(有猜错设置与默认库的风险)。
- **Q3 SHOW CREATE VIEW 的输出**:保持只显示 Spark 原文(推荐，与今天一致);还是加一段注释标明方言与冻结的设置
  (如 `/* spark_version=3.5, spark_ansi_enabled=false */`),方便在其他会话重放时察觉。
- **Q4 自动别名的视图**:SR 现在允许、Spark 拒绝(`CREATE_PERMANENT_VIEW_WITHOUT_ALIAS`)。推荐**不拒绝**(拒绝会让
  现有用法报错，收益只是报错一致),只修 V8 的转义;若要对齐 Spark,需要按 Spark 的规则判断哪些列算自动别名。
- **Q5 第 3 项与 1.4 的 ROLLUP 问题**是否并入本批(推荐并入)。
- **Q6 原生多 DISTINCT 缺陷**(全常量输入时 `count(DISTINCT x), sum(DISTINCT x)` 得 3、4)是否登记为上游问题、
  本批不修(推荐)。

## 6 没把握的地方

1. **FE 单测未编译、未运行**。断言里的 `order by:` 是按 SR 片段计划的 SORT 节点文本写的;`days_add(` 依据
   `SparkDateArithmeticTest` 的断言;若计划文本不同，实施者按实际计划调整断言，但撤改前必须仍为红。
2. 撤改后的红是"抛异常"(Errors),不是断言失败;`cycle.sh revert` 把 Failures 与 Errors 相加判断，能识别。
3. `afterVisit` 一类(浮点比较、struct 下标等)在集合运算 ORDER BY 里的静默差异，没能在集群上复现成可见的结果差:
   集群上 Spark 方言 `NaN > 2` 在 SELECT 列表里也是 false,与 Spark 不同(Spark 为 true)。这可能是第 18 批 M1 的比较
   改写对 "浮点列 对 整数常量" 不生效，或集群构建不含该改写;本批没有深究，建议另查。
4. B 的设计只读了代码，未做原型;工作量与 `PreResolvedViewBodies`/`PlannerMetaLocker` 的改动面是估计。Spark 会话
   能否建引用 FILES()/带凭据的视图没查，若能，原文要另存不脱敏的一份并考虑 SHOW 时脱敏。
5. V6 中"原生方言只在全常量输入时不去重"只试了两种输入(常量 UNION ALL 错、真实表对);没查规划器的具体规则。
6. V2b 对 `cast(128 as tinyint)` 回读成 SMALLINT 的解释(文本 `-128` 解析成 `-(128)`)来自代码推断，没打出计划核对。
7. 工作区里 `drafts-p2/progress-b21.md` 在本批开始前就是已修改状态，不是本批改的。

## 7 本批改动文件

- `fe/fe-core/src/main/java/com/starrocks/sql/analyzer/QueryAnalyzer.java`(U1)
- 新 `fe/fe-core/src/test/java/com/starrocks/connector/parser/spark/SparkSetOperationOrderByTest.java`
- 新 `$PLAN/plan-audit/toggle-fixes-u.py`
- `$PLAN/cycle/cycle.sh`(revert 认 U 项、同步前缀加 `-u`)
- 新 `$PLAN/audit-b23.md`(本文件)

## 8 实施者清单(小修)

**已由第 10 节取代**(第 2 步把 U1 与其余改动合成一次构建 b23fix,按第 10 节执行)。

在 dev03 上、`$PLAN` 目录，只用固定入口;任何一步与期望不符，贴原文并 STOP。

```
./cycle/cycle.sh sync && ./cycle/cycle.sh sync --check
# 期望:SYNC OK;新增或变化的文件含 QueryAnalyzer.java、SparkSetOperationOrderByTest.java、toggle-fixes-u.py
./cycle/cycle.sh fe-ut "SparkSetOperationOrderByTest,SparkB21FloatKeysTest,SparkDateArithmeticTest" b23-u1-green
# 期望:三类全过
./cycle/cycle.sh revert SparkSetOperationOrderByTest U1
# 期望:RED SparkSetOperationOrderByTest(testTheOrderByOfASetOperationKeepsTheRewrite 抛 slot type shouldn't be invalid);
#       REVERT OK
./cycle/cycle.sh checkstyle
# 期望:无 Checkstyle violations
```

提交建议:`[BugFix] Keep the analyzed ORDER BY item of a Spark set operation (batch 23)`,含 QueryAnalyzer.java 与
新测试类;`toggle-fixes-u.py`、`cycle.sh`、本文件随计划文档提交。

## 9 第 2 步：实现(2026-12-16,人定见 batch23-views.md 第 4 节)

人定:B;旧视图不迁移;SHOW CREATE VIEW 不加注释;自动别名的永久视图在 Spark 方言里拒绝(与 Spark 对齐);V8 转义照修;
报错列名、ROLLUP/CUBE/GROUPING SETS 丢改写、原生多 DISTINCT 缺陷并入本批。全部未编译。

### 9.1 B:Spark 视图保存原文、冻结设置并按 Spark 方言回读

| 位置 | 改动 |
|---|---|
| 新 `connector/parser/spark/SparkViewDefinition.java` | 视图的 Spark 定义:原文 `sql`(不脱敏)、冻结设置 `version`/`ansi`/`timeParserPolicy`/`sizeOfNull`/`caseSensitive`/`defaultCatalog`(spark_default_catalog)、建视图时的 `catalog`/`database`。`parse(viewName)`:用冻结设置造一个 SessionVariable,走 `SparkDialect.parseViewBody`(不降级),再给未写库名的表补建视图时的 catalog/库(跳过 CTE 名,同 `ConnectorView#formatRelations`)。`key()` 供缓存比较 |
| `SparkDialect.java` | 新 `parseViewBody`:在冻结快照的作用域里解析一条语句 |
| `SparkStatementBuilder.visitCreateView` | 解析时把本语句的快照与 `spark_catalog` 对应的 catalog 放进 `CreateViewStmt` |
| `sql/ast/CreateViewStmt.java`、`AlterViewClause.java`、`AlterViewStmt.fromReplaceStmt` | 新字段 `sparkViewDefinition`,CREATE OR REPLACE 转 ALTER 时带上 |
| `ViewAnalyzer.java` | Spark 方言时补上原文(原语句子串)与会话的 catalog/库,并做自动别名检查(9.2);ALTER 非 Spark 时清空 |
| `catalog/View.java` | 新持久化字段 **GSON 键 `sv`**(类型 SparkViewDefinition,内部键 `sql`、`version`、`ansi`、`timeParserPolicy`、`sizeOfNull`、`caseSensitive`、`defaultCatalog`、`catalog`、`database`);`getQueryStatement` 有 `sv` 时按 Spark 解析(U4),否则照旧解析 `inlineViewDef`;新 `getDefinitionKey()`(inlineViewDef + sqlMode + sv) |
| `persist/AlterViewInfo.java` | 新字段 **GSON 键 `sparkView`**、新构造器;`equals` 计入 |
| `alter/AlterJobExecutor.java`、`alter/AlterJobMgr.java` | ALTER 写日志带 `sparkView`;`alterView` 与 `replayAlterView` 都 `setSparkViewDefinition`(null 即清空) |
| `server/LocalMetastore.createView` | Spark 视图校验 Spark 原文能重新解析,不再要求 `inlineViewDef` 能被原生解析(V3、V4 的打印文本解析不了);`setSparkViewDefinition` |
| `sql/analyzer/PreResolvedViewBodies.java`、`PlannerMetaLocker.java` | "仍是当前定义"的比较键由 inlineViewDef + sqlMode 改为 `View#getDefinitionKey()` |
| `QueryAnalyzer.visitView`(U8)、`PlannerMetaLocker.visitViewBody` | Spark 视图主体按 Spark 绑定名字:关系别名不分大小写;`caseSensitive` 为假时库名表名不分大小写(`setMetadataNameCaseInsensitive`,出视图恢复) |

持久化与回放:CREATE VIEW 走 `logCreateTable`,View 整体 GSON 序列化,`sv` 随之进日志与镜像;ALTER VIEW 与 CREATE OR REPLACE
走 `AlterViewInfo`(`sparkView`)。旧镜像没有 `sv`:按原生读(旧视图不迁移)。降级到旧 FE:未知键被忽略，读 `inlineViewDef`;
V3、V4 这类打印文本解析不了的视图在旧 FE 上读不了(文档已写)。

`inlineViewDef` 仍由第 16 批的打印器生成，只作旧 FE 的回退与 dump;SHOW CREATE VIEW、information_schema.views 照旧显示原文
(`originalViewDef`)。

### 9.2 自动别名(CREATE_PERMANENT_VIEW_WITHOUT_ALIAS)

本机 Spark 3.5.2、4.2.0 实测 31 种写法(两版只差 `str::int` 3.5 不支持),规则:列引用、限定列/结构体字段、下标、字面量、
列的 CAST、生成器、`*`、VALUES 不算自动别名;其余(运算、函数、聚合、非列的 CAST,如 `cast(s.a as string)`、`cast(id + 1 as
string)`)算;标记经子查询、CTE、集合运算第一支传递(`SELECT * FROM (SELECT id + 1 FROM t)` 拒绝，`SELECT id x ... UNION ALL
SELECT id + 1 ...` 接受);子查询或 CTE 的列名、项的别名能去掉标记，视图的列清单不能(`CREATE VIEW v (c) AS SELECT id + 1 ...` 也拒绝)。

- 解析时 `SparkRelationBuilder.generatesAlias` 给未起别名的项打标(`SelectListItem` 新字段 `sparkGeneratedAlias`)。
- `SparkViewAliases.check`(新)在分析后的查询上按上面规则传递，报第一个列:`[CREATE_PERMANENT_VIEW_WITHOUT_ALIAS] Not allowed to
  create the permanent view `spark_catalog`.`<库>`.`<视图>` without explicitly assigning an alias for the expression "<名>".`
  (catalog 是 spark_default_catalog 时打 `spark_catalog`,与 Spark 一致;去掉了 4.2 的 SQLSTATE 尾巴，同以前各批)。
- 开关:Spark 的 `spark.sql.legacy.allowAutoGeneratedAliasForView` 映射到新会话变量 `spark_allow_auto_generated_alias_for_view`
  (默认 false,`SessionVariable`、`SparkConfMapper`、docs/en System_variable.md)。**harness 的三处建视图**(`--view-check`、
  `--strict` 的类型视图、schema 组)在脚本开头打开它，否则几乎所有探针都会因没有别名建不了视图。
- 已知偏差:`cast(s.a as string)`(结构体字段的 CAST)Spark 拒绝，我们接受(解析树上分不出 `t.id` 与 `s.a`);无括号的
  `current_date` 作为列引用被接受(Spark 视为函数，拒绝)。

### 9.3 其余并入项

- **报错列名(N6)**:新 `SparkErrorText`(继承 `ExprExplainVisitor`):列只打列名，二元运算与比较加括号，布尔字面量小写。
  `SparkFunctionRewriter#sqlOf`(约 35 处)与 `SparkExpressionAnalysis` 的 3 处改用它(U6)。Spark 实测:`Cannot resolve "(b + 1)"`、
  `Cannot resolve "(true / true)"`。`test_spark_b18_semantics` 的 R 第 154 行随之改成 `"(true / true)"`。
- **ROLLUP/CUBE/GROUPING SETS 丢改写**:`SelectAnalyzer.rewriteGroupByAlias` 用返回值(U2)。
- **V8 反引号**:`AST2SQLVisitor` 新 `quote()`,列名、表名、输出列清单里的 `` ` `` 双写(U7);原生视图同样受益。
- **原生多 DISTINCT 缺陷**(U3),见 9.4。

### 9.4 原生多 DISTINCT 缺陷：根因与上游现状

根因(集群 EXPLAIN 与代码):
1. `RewriteMultiDistinctRule.check`:几个 DISTINCT 调用共用同一列、且 `Utils.couldGenerateMultiStageAggregate` 为真(不是单
   tablet)时返回 false,把它留给拆分规则(`SplitTwoPhaseAggRule` 等)。
2. 拆分规则产出两阶段方案，但未拆分的一阶段方案仍在 memo 里;`CostModel.invalidOneStageAggCost` 只在
   `Utils.mustGenerateMultiStageAggregate` 为真时作废一阶段方案，而这个判断不看"有几个 DISTINCT 调用"。常量 UNION 输入很小，
   代价选中一阶段的 `AGGREGATE (update finalize)`,计划里仍是 `count(DISTINCT 7: expr), sum(DISTINCT 7: expr)`(集群 EXPLAIN)。
3. `PlanFragmentBuilder.rewriteAggDistinctFirstStageFunction` 只在 `singleDistinctCount == 1` 时把 DISTINCT 换成
   `multi_distinct_*`;两个调用时原样下发，后端的 count/sum 不看 DISTINCT 标记，按重复值聚合 → `3, 4`。
   同样数据来自真实表(单 tablet 或 LIMIT)时走第 1 步的多函数改写或拆分，结果正确(集群实测 `diff_t`、`store_sales`)。

上游:StarRocks issue #85319;main 上由 PR #86958(提交 `48b2aabf72d`,2026-12-15 合入，"Fix DISTINCT execution for split and
multi-call aggregates")修复：新增物理阶段的 `RewriteDistinctAggregateRule` 与 `DistinctAggregateValidator`,删掉了
`PlanFragmentBuilder` 里的这段，并加了 `test_distinct_execution_requirements` 等 4 组 test/sql。branch-4.1、branch-4.0 截至
2026-12-16 仍是单调用的旧逻辑(看过两分支的 PlanFragmentBuilder 原文),未回移。

本批修法(小改，便于将来合上游时丢弃):`rewriteAggDistinctFirstStageFunction` 先试 `rewriteEveryDistinctCall`:未拆分节点有
两个以上 DISTINCT 调用、且每个都是单参数的 count/sum/array_agg 或后端自去重的 group_concat/spark_collect_list/spark_collect_set
时，把 count/sum/array_agg 各自换成 multi_distinct_count/multi_distinct_sum/array_agg_distinct(与单调用路径同法;
array_agg_distinct 没有对应重载时保留 array_agg,由后端去重);否则不变。默认方言同样生效。`SparkDistinctAggChecker` 同步放宽:
几个 DISTINCT 调用都属于上述两类时不再拒绝。**将来 rebase 到含 #86958 的上游时，丢弃本段，保留上游实现**,并保留
`test_multi_distinct_const` 作回归。

影响:Spark 方言直接执行 `err_distinct_unrewritten` 不再报 N-I6 错，而是返回 `2, 3`(与 Spark 一致);allowlist 中该探针的 4 行
(3.5/4.2 × LEGACY/CORRECTED)应在 harness 实跑确认后删除(由需求负责人改 allowlist)。`DistinctAggGuardTest` 前两例改为断言
去重。

### 9.5 撤改项(`plan-audit/toggle-fixes-u.py`,本机 off→off→on→on 往返，前后 `git diff` 与新文件的 sha256 相同,无 REVERTED 残留)

| 项 | 撤掉什么 | 应变红 |
|---|---|---|
| U1 | 集合运算 ORDER BY 用返回值 | SparkSetOperationOrderByTest.testTheOrderByOfASetOperationKeepsTheRewrite |
| U2 | ROLLUP/CUBE/GROUPING SETS 用返回值 | SparkSetOperationOrderByTest.testRollupCubeAndGroupingSetsKeysKeepTheRewrite |
| U3 | 多 DISTINCT 调用改写 | DistinctAggGuardTest 两个新例 |
| U4 | View 按 Spark 定义回读 | SparkViewReadBackTest.testLiteralsAndTypeof…、testFloatingKeys…、testDistinctAggregatesAndGenerators…、testNestedViews、testTheDefinitionSurvivesTheImage |
| U5 | 自动别名检查 | SparkViewReadBackTest.testGeneratedAliasesAreRejected |
| U6 | 报错文本 | SparkViewReadBackTest.testErrorsPrintTheColumnAsSparkDoes |
| U7 | 反引号转义 | SparkViewReadBackTest.testABackQuoteInAColumnNameIsEscaped |
| U8 | 视图主体名字不分大小写 | SparkViewReadBackTest.testTheBodyResolvesNamesWithoutCase |

### 9.6 测试

- FE:新 `SparkViewReadBackTest`(14 例:定义内容、V1/V2 在 Spark 与原生会话、第 2 项三种键、V3/V4、未写库名、名字大小写、
  视图套视图(含原生视图套 Spark 视图)、镜像往返与旧镜像、ALTER 日志与回放、PreResolvedViewBodies 失效、自动别名拒绝/接受/开关、
  报错文本、反引号);`SparkSetOperationOrderByTest` 加 ROLLUP 例;`DistinctAggGuardTest` 改前两例。
- test/sql:`test_spark_b23_views`(期望值是本机 Spark 3.5.2 实测，写在注释里);`test_multi_distinct_const`(原生;期望值手算，
  上游同类用例的口径)。两者由实施者 `sql-record` 录 R,`cycle.sh sql-record` 已放行。
- harness:`--view-check` 全组 3.5/4.2 应不再有 V1–V8(V9 本就不是缺陷，现在 Spark 本身也建不了这几个视图——但 harness 打开了
  自动别名开关，所以按值比较);V10 仍是容差问题。

### 9.7 没把握的地方(第 2 步)

1. **全部未编译**。最可能出问题的:`SparkViewAliases` 的星号展开计数(JOIN USING、多个 `t.*` 时退回"不检查");
   `AstTraverser` 匿名子类收集 CTE 名;`View` 的 GSON(`sv` 是普通对象字段，应无需注册);`SparkErrorText` 继承
   `ExprExplainVisitor` 的可见性;测试里 `getFragmentPlan` 的计划文本断言(`'string'`、`spark_normalize_floating(`、
   `multi_distinct_count(`)。
2. **既有 FE 测试与 test/sql 的连带变化**:Spark 视图现在按 Spark 回读，凡断言"视图读回的计划/值"的用例可能变(多数是向 Spark
   靠拢)。逐个看过建视图的 FE 测试与 test/sql T 文件，主体都起了别名，不会撞上自动别名检查;但
   `test_spark_b16_leftovers`(v16o 的 `group by round(d, 1)`)等 R 可能因规范化生效而变，需回放后逐条判断。
3. 未写库名补全只看 TableRelation;函数(UDF)的库名不补，Spark 视图里引用当前库 UDF 时在别的库读可能解析不到。
4. `PlannerMetaLocker` 的 WalkedView 是私有记录，没有单独测，只靠 PreResolvedViewBodies 的测试与代码审查。
5. Iceberg 等外部目录上由 Spark 会话建的视图仍走 `ConnectorViewDefinition`(STARROCKS 方言文本),本批没改。
6. `test_multi_distinct_const` 的 S1–S4 依赖 `new_planner_agg_stage` 各取值时的计划形状，若某阶段本来就走拆分，该行只是回归保护。
7. harness 的 `SET spark_allow_auto_generated_alias_for_view` 在旧构建上会失败(变量不存在),只能对 b23fix 及以后的集群跑。
8. QueryDumpInfo 的 dump 只带 `inlineViewDef`,用 dump 复现 Spark 视图时会按原生读。

### 9.8 FE 单测首跑(2026-12-16 11:23,529 个，2 Failures、30 Errors)的归类与修复

1. **30 个 Error:裸列被当成自动别名(缺陷，改代码，现有用例未动)。** 根因：`SparkRelationBuilder#generatesAlias` 用
   `SparkParserUtils.unwrapSingleChild` 找主表达式，但 `columnReference` 规则只有一个子规则 `identifier`,解包一路走进
   `identifier`/`strictIdentifier`,永远到不了 `ColumnReferenceContext`,于是每个裸列(`tc`、`TC`、`id`、`k`、`c0`、`v1`)都标成
   生成名;`dereference` 有三个子节点，所以 `t.id` 原本没事。改为专用的 `primary()`:跳过单子规则链与括号，停在
   列引用、字段访问、下标、常量、`current_date` 类、CAST 上。`current_date`/`current_user` 类在解析期标为生成名
   (函数名 `current_date()`),`SparkViewAliases` 在分析后看到条目仍是带 `getSparkFallback` 的 SlotRef(即解析成了查询里的列)
   时放行；没有这列时是函数，照 Spark 拒绝。视图列清单(`create view v(a, b) as select tc, tf ...`)与 `select *` 本来就不标，
   新用例 `SparkViewReadBackTest.testColumnsAndRenamedCtesAreNotGeneratedAliases` 覆盖大小写不同的列、列清单、`(tc)`、
   `select * from tall t`、列经 CTE 传递、CTE 与子查询的显式列名，以及没有同名列时的 `current_date`(拒绝)。
2. **Failure 1:CTE 未拒绝(缺陷)。** 根因：分析器在 `QueryAnalyzer#processCteRelation` 里把 CTE 查询的输出名填进 CTE 的
   `explicitColumnNames`,FROM 里的引用又复制这份名单，所以 `SparkViewAliases.collect` 看到的 CTE 总有"显式列名",不再向下取标记。
   改为 `hasColumnNamesOfItsOwn`:名单与 CTE 查询的输出名逐个相同时视为没有自己的列名。唯一误判：显式列名恰好写成生成名本身
   (`with c (`(id + 1)`) as (select id + 1 ...)`),Spark 接受，这里拒绝；不值得为此给 CTERelation 加字段。
3. **Failure 2:`DistinctAggTest.testDistinctArrayAggOnConstantSubqueryColumns:152`(预期的计划变化，改断言)。** 这个用例来自
   上游 #70605(本仓 `fc40d20cba4`,"fix optimizer timeout"),本意是两个只含常量的 DISTINCT 调用不让
   `MultiDistinctByMultiFuncRewriter` 当成"共享 DISTINCT 列"而反复改写导致优化器超时；`assertNotContains("array_agg_distinct")`
   只是"该规则没触发"的代理断言。U3 在优化器之后的 PlanFragmentBuilder 改写，不影响那条规则，计划从
   `array_agg(DISTINCT 'xxxx'), array_agg(DISTINCT 'xxx')` 变为 `array_agg_distinct('xxxx'), array_agg_distinct('xxx')`,结果相同。
   U3 不排除 array_agg 的依据:
   - BE 的 `array_agg2` 只按 `FunctionContext::get_is_distinct()` 去重，而 BE 全仓没有任何地方调用 `set_is_distinct`,即
     未拆分单阶段节点上的 `array_agg(DISTINCT x)` 不去重；集群(未含 U3)实测
     `select array_agg(distinct x), count(distinct x) from (select 1 x union all select 1 union all select 2) t` 得
     `[1,1,2]`、`3`(应为 `[1,2]`、`2`),常量版 `count(distinct 1), count(distinct 2)` 三行得 `3 3`、`sum(distinct 1), sum(distinct 2)`
     得 `3 6`。排除 array_agg 会让这类混合节点整体不改写(U3 要求节点上的 DISTINCT 调用全部可改写),count 也一起错。
   - 聚合节点对首个常量参数会展开成普通列(`be/src/exec/aggregator.cpp` 第 865 行起),`array_agg_distinct('xxxx')` 可以执行。
   - 上游 main 的 #86958(`48b2aabf72d`)修同一缺陷时，把这条用例的断言改成了完全相同的
     `output: array_agg_distinct('xxxx'), array_agg_distinct('xxx')`(另检查物理算子，我们的改写在 PlanFragmentBuilder,不适用)。
   断言照此改写，并加 `assertNotContains("array_agg(DISTINCT")`;U3 撤掉时该用例变红，已加入 U3 的红用例清单。

## 10 实施者清单(第 23 批，构建名 b23fix)

基线 HEAD `acc7e6385fa`。审计代理放在工作树里的改动见第 9 节，都未编译、未提交。下面的命令都在 dev03 上执行，目录为 `$PLAN`,
只用固定入口;任何一步与期望不符，贴出原文并 STOP。

```
# 1 同步
./cycle/cycle.sh sync && ./cycle/cycle.sh sync --check
# 期望:SYNC OK。新增/变化的 fe 文件:QueryAnalyzer、SelectAnalyzer、ViewAnalyzer、PlannerMetaLocker、PreResolvedViewBodies、
#       PlanFragmentBuilder、AST2SQLVisitor、View、AlterViewInfo、AlterJobExecutor、AlterJobMgr、LocalMetastore、SessionVariable、
#       SparkConfMapper、CreateViewStmt、AlterViewClause、AlterViewStmt、SelectListItem、SparkDialect、SparkStatementBuilder、
#       SparkRelationBuilder、SparkFunctionRewriter、SparkExpressionAnalysis、SparkDistinctAggChecker,
#       新 SparkViewDefinition、SparkViewAliases、SparkErrorText,测试 SparkViewReadBackTest、SparkSetOperationOrderByTest、
#       DistinctAggGuardTest;toggle-fixes-u.py

# 2 FE 单测(绿)
./cycle/cycle.sh fe-ut "SparkViewReadBackTest,SparkSetOperationOrderByTest,DistinctAggGuardTest,SparkSemanticsUsageTest,SparkAnsiViewFreezeTest,SparkB16LeftoversTest,SparkB18SemanticsTest,SparkB21FloatKeysTest,SparkViewStoredTypeTest,SparkPinnedReturnTypeViewTest,SparkStoredArrayAccessTest,SparkP0FunctionsTest,SparkP1FunctionsTest,SparkDateArithmeticTest,SparkCurrentLikeTest,SparkVersionAlignmentTest,SparkTypeCoercionFunctionTest,SparkTypeCoercionResultTypeTest,SparkNativeDecimalAggregateTest,SparkRoundingFunctionTest,SparkAnsiReuseAcrossSessionsTest,SparkFunctionAlignmentTest,SparkInformationFunctionAlignmentTest,SparkTemporaryTableTest,SparkMaterializedViewDialectTest,SparkCommandSetTest,SparkOutputColumnNameTest,SparkDowngradeScopeTest,SparkStatementDdlTest,AlterJobMgrEditLogTest,DistinctAggTest,AggregateTest" b23-green
# 期望：全过。失败时贴类名与断言，先判断是本批改动的预期变化(第 9.7 节第 2 条)还是缺陷，STOP 报需求负责人，不自行改断言。

# 3 撤改即失败(逐项;U 项只能按项撤)
for u in "SparkSetOperationOrderByTest U1" "SparkSetOperationOrderByTest U2" "DistinctAggGuardTest U3" "SparkViewReadBackTest U4" "SparkViewReadBackTest U5" "SparkViewReadBackTest U6" "SparkViewReadBackTest U7" "SparkViewReadBackTest U8"; do ./cycle/cycle.sh revert ${u% *} ${u##* } || break; done
# 期望：每轮 RED 与 REVERT OK(应变红的方法见 9.5)

# 4 checkstyle、构建
./cycle/cycle.sh checkstyle
./cycle/cycle.sh build b23fix
# 期望：无 Checkstyle violations;BUILD 成功

# 5 部署(需求负责人回复"同意部署 b23fix"后)
./cycle/cycle.sh deploy b23fix

# 6 test/sql
./cycle/cycle.sh sql-record sql/test_spark_b23_views
./cycle/cycle.sh sql-record sql/test_multi_distinct_const
# 期望：录出的 R 与 T 注释里的期望逐条一致(A1 报 CREATE_PERMANENT_VIEW_WITHOUT_ALIAS,F1 第一条报 CAST 错误，第二条 NULL,
#       E1/E2 是括号形式的列名);不一致贴差异并 STOP
./cycle/cycle.sh sql sql/test_spark_b18_semantics
./cycle/cycle.sh sql sql/test_spark_b21_float_keys
./cycle/cycle.sh sql sql/test_spark_b16_leftovers
./cycle/cycle.sh sql sql/test_spark_ansi_view_freeze
./cycle/cycle.sh sql sql/test_spark_b15_leftovers
./cycle/cycle.sh sql sql/test_spark_b13_p0_functions
./cycle/cycle.sh sql sql/test_spark_b14_p1_functions
./cycle/cycle.sh sql sql/test_spark_b7_fixes
./cycle/cycle.sh sql sql/test_spark_b8_closure
./cycle/cycle.sh sql sql/test_spark_b9_rounding
./cycle/cycle.sh sql sql/test_spark_decimal_sum_avg
./cycle/cycle.sh sql sql/test_spark_b11_temp_table
# 期望：都 OK;有视图结果变化的，贴出差异 STOP(判断是否为本批预期的"向 Spark 靠拢",由需求负责人改 R)

# 7 重启 FE 后 Spark 视图仍按 Spark 方言读
./cycle/cycle.sh query legacy b23/restart-create.sql spark_diff
# 期望:2;string 9223372036854775804;2 3
./cycle/cycle.sh deploy b23fix      # 再次 swap,即重启 FE(需求负责人同意后)
./cycle/cycle.sh status             # 核对 FE 进程启动时间晚于上一步
./cycle/cycle.sh query native b23/restart-read.sql spark_diff
# 期望:2;string 9223372036854775804;2 3;EXPLAIN 有 spark_normalize_floating;SHOW CREATE VIEW 显示 Spark 原文
./cycle/cycle.sh query native b23/restart-drop.sql spark_diff

# 8 harness(本机连集群;3.5 与 4.2 各一次，全组)
python3 tools/spark-compat/diff/run.py --view-check --spark-version 3.5 --sr-host 200.100.152.126 --sr-port 9030 --skip-load
python3 tools/spark-compat/diff/run.py --view-check --spark-version 4.2 --sr-host 200.100.152.126 --sr-port 9030 --skip-load
# 期望:create/read/value/type 中不再有 V1–V8 的探针(V10 agg_two_phase_dbl 可能仍按文本不同出现，按 text_only 记);贴出 summary
python3 tools/spark-compat/diff/run.py --only distinct,b18_semantics --spark-version 3.5 --sr-host 200.100.152.126 --sr-port 9030 --skip-load
python3 tools/spark-compat/diff/run.py --only distinct,b18_semantics --spark-version 4.2 --sr-host 200.100.152.126 --sr-port 9030 --skip-load
# 期望:err_distinct_unrewritten 与 Spark 一致(2, 3),报 allowlist 漂移;b18 的 DATATYPE_MISMATCH 文本若有漂移，贴出;都停在提交前
```

提交建议(拆两个):
1. `[BugFix] Deduplicate several DISTINCT calls of a single phase aggregate`:PlanFragmentBuilder、SparkDistinctAggChecker、
   DistinctAggGuardTest、test_multi_distinct_const(T/R)。
2. `[BugFix] Read Spark dialect views with the Spark parser (batch 23)`:其余 fe 文件与测试、test_spark_b23_views、b18 R、docs/en
   (Spark_sql_dialect.md、System_variable.md)、harness run.py。计划文档(本文件、toggle-fixes-u.py、cycle.sh、b23/*.sql)随计划提交。

### 10.1 重跑起点(2026-12-16,9.8 节修复后)

从第 1 步同步开始，按 1→8 顺序重跑。本轮改动只在审计代理的工作树里，未编译:
`SparkRelationBuilder.java`、`SparkViewAliases.java`、`SparkViewReadBackTest.java`(新增方法
`testColumnsAndRenamedCtesAreNotGeneratedAliases`)、`DistinctAggTest.java`(第 152 行附近的断言)、`plan-audit/toggle-fixes-u.py`
(U3、U5 的红用例清单;off→on 往返后 `git diff` 不变)。第 2 步期望 529+1 个全过;若只想先确认这三类问题，可先单跑
`SparkViewReadBackTest`、`DistinctAggTest` 与 11:23 列出的 Error 类，再跑全量。第 3 步 U3 的红用例多一条
`DistinctAggTest.testDistinctArrayAggOnConstantSubqueryColumns`,U5 多一条 `testColumnsAndRenamedCtesAreNotGeneratedAliases`。
