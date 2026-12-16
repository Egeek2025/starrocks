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
