# FE-B 参考实现:解析器侧的 4.2 差异(V2、V3、V5、V7、V8)

- 日期:2026-11-12;基线 `feature/spark-sql-dialect-4.1` 的 `dfb652d5ecc`(detached worktree `/tmp/claude-1026/.../scratchpad/p1-fe-b`)。
- 产物:`fe-b.patch`(12 个文件,+1502/-9,已用 `git apply --check` 对 `dfb652d5ecc` 验证可应用)、本文件、`evidence/`(红绿日志)。
- 依据:`contract.md` C1、C5;`spec-phase1-spark42.md` 第 7 节 S4;`research/evidence-p1/expected.md`(期望值与原文以它为准,我另外补测了 Spark 3.5.2 / 4.2.0,见第 3 节)。
- 范围:只改 `connector/parser/spark/` 与 `fe-grammar-spark` 的两个 g4;不碰 `contract.md`、不碰 `FunctionCallExpr`、`SparkFunctionRewriter`、`SessionVariable`(FE-A 的范围)。

## 1. 文件清单

| 文件 | 改动 |
|---|---|
| `fe-grammar-spark/.../SparkSqlBaseLexer.g4` | 新增 `@members`:`complex_type_level_counter`、`incComplexTypeLevelCounter()`、`decComplexTypeLevelCounter()`、`isShiftRightOperator()`(照 Spark v4.2.0 `SqlBaseLexer.g4`);`ARRAY`/`MAP`/`STRUCT` 加 `{incComplexTypeLevelCounter();}`,`GT` 加 `{decComplexTypeLevelCounter();}`;新增 token `SHIFT_LEFT`、`SHIFT_RIGHT`(`{isShiftRightOperator()}?`)、`SHIFT_RIGHT_UNSIGNED`(同)、`OPERATOR_PIPE`、`DOUBLE_COLON`。**没有加 `BANG`**:SR 的 g4 来自 3.5,`NOT: 'NOT' \| '!'`,`!` 仍是 NOT token,靠 token 文本区分。 |
| `fe-grammar-spark/.../SparkSqlBaseParser.g4` | `valueExpression` 在加减层与 `&` 层之间加 `#shiftExpression`;新增规则 `shiftOperator`;`primaryExpression` 在 `#cast` 后加 `primaryExpression DOUBLE_COLON dataType #castByColon`(位置同 4.2:优先级高于 `subscript`/`dereference`)。没加管道规则,没加 `describeFuncName` 里的 `shiftOperator`。 |
| `SparkSemantics.java` | **桩**,签名与 C1 一致(`Version`、`of`、`defaults`、`version`、`isV42`、`enter`/`Scope`、`current`),只建模版本。**合并时整个删掉,以 FE-A 的为准。** |
| `SparkDialect.java` | `parse` 开头 `SparkSemantics.of(sv)` + `enter`、末尾 `finally scope.close()`(**FE-A 也会改这里,合并时保留 FE-A 的打开/关闭写法**);catch 内、`rollback` 之前加一行 `Spark42UnsupportedSyntax.rejectIfUsed(semantics, sql)`。 |
| `Spark42UnsupportedSyntax.java`(新) | 4.2 "不支持"标志:常量数组 `MARKERS`(名称 + token 模式),用 Spark lexer 对失败的 SQL 重新分词(只看默认通道,字符串与注释本来就是单 token/隐藏通道),命中即抛 `SemanticException("Spark 4.2 syntax is not supported yet: <名称>")`。 |
| `SparkGroupingClauses.java`(新) | 从 parse tree 读 GROUP BY 形状:`isSingleEmptyGroupingSet`、`hasGroupingAnalytics`、`groupingColumns`(无参 `grouping_id()` 展开用)、`aggregationOf(queryTerm)`。 |
| `SparkAstBuilder.java` | 加包内可见的 `AggregationScope` 栈(`pushAggregationScope`/`popAggregationScope`/`aggregationScope`),让表达式构造器在构造 select list、HAVING、ORDER BY 时知道所在查询的 GROUP BY。 |
| `SparkExprBuilder.java` | V3:`visitPredicated` 里 `rejectInfixBang`;V8:`visitShiftExpression`、`visitCastByColon`(`visitCast` 的主体抽成 `castOf(ctx, type, value, tryCast)`,只改了方法头与三行取值,中间的 `setSparkDialect(true)` 等行原样不动,与 FE-A 的改动不冲突);V2:`groupingCall`(全局聚合常量、无参 `grouping_id()` 展开);`visitColumnReference` 对 4.2 的 `current_time`/`current_path` 报"不支持"。 |
| `SparkRelationBuilder.java` | V2:`visitRegularQuerySpecification` 改成"压栈 + 调原方法 `buildRegularQuerySpecification`",`visitQuery` 为 ORDER BY 压栈,`buildGroupBy` 对"恰好一个空分组集"返回 null;V5/V7:`checkCteNames`、`startsQuery`、`isDefinedOutside`。 |
| `SparkOutputNaming.java` | 补 `ShiftExpression`、`CastByColon` 的列名渲染(Spark 4.2 实测:`(5 << 1)`、`CAST(1 AS STRING)`、`a::string` 命名为 `a`)。不属于规格,但没有它 `select 5 << 1` 的列名会是 SR 自己的函数名,补了很小,可单独拿掉。 |
| `SparkVersion42ParserTest.java`(新) | 23 个无集群的解析层测试。 |
| `SparkVersion42PlanTest.java`(新) | 4 个带 mini 集群的计划层测试(分析器与规划器接受改写结果)。 |

## 2. 逐项实现与取舍

### V3 `!`(中缀)

- 判定点:`visitPredicated` 里 `predicate.NOT()` 的 token 文本为 `!` 且 `SparkSemantics.current().isV42()`,覆盖全部后缀谓词(BETWEEN、IN(列表与子查询)、LIKE/ILIKE(含 ANY/ALL)、RLIKE、IS [!] NULL/TRUE/FALSE/UNKNOWN/DISTINCT FROM)。前缀 `!x` 走 `visitLogicalNot`,不受影响;`!=` 是 `NEQJ` 比较,不受影响。
- 文本:`expected.md` 的 `SYNTAX_DISCONTINUED.BANG_EQUALS_NOT` 原文,保留到 `SQLSTATE: 42601`(`SemanticException.getMessage()` 会在后面追加一个 `.`)。
- 异常类型 `SemanticException`:不在 `SparkDialect.parse` 的 catch 内,`enable_dialect_downgrade` 开或关都原样抛出(测试两种都断言)。
- 3.5 行为不变(解析成 NOT 谓词)。

### V8 新语法

- 语法:见第 1 节。已用 ANTLR 4.9.3(与 fe-grammar-spark 的 `antlr.version` 同)对两个改后的 g4 生成 Java 并用 `javac`(JDK 17)编译全部 363 个类,无错误无警告,证明无冲突(命令见第 5 节)。
- `::`:`visitCastByColon` → `castOf`(与 `visitCast` 同一条路径:字符串字面量折叠、decimal 字面量打 marker、非字面量打 marker、目标 string 的 `CAST_STRING_SOURCE_MARKER`),**永远非 TRY**。测试用 `toSql` 与 `cast(...)` 写法逐例比较,保证两者完全相同,包括 `-v1::int`(一元负号作用在 cast 上)、`-1::int`(负数字面量是一个字面量,等于 `cast(-1 as int)`)、`1 + 2::string`、链式 `v1::int::string`。
- 移位:`visitShiftExpression` 构造 `FunctionCallExpr("shiftleft"|"shiftright"|"shiftrightunsigned", [l, r])` 再过 `functionTranslator.translate`,即与函数写法 `shiftleft(l, r)` 走同一路径,**FE-A 把这三个函数映射到 `spark_shift_*` 后移位运算符自动跟随**。测试用 `toSql` 与函数写法比较,不依赖 FE-A 的映射细节。优先级与结合性按 4.2 语法:`1 + 2 << 1` = `(1+2) << 1`,`6 & 3 << 1` = `6 & (3<<1)`,`1 << 2 << 3` 左结合,`1 << 2 > 3` 比较更低。
- 3.5 下的错误:`visitShiftExpression`/`visitCastByColon` 在 `!isV42()` 时抛 `SemanticException("[PARSE_SYNTAX_ERROR] Syntax error at or near '<'")`(取运算符第一个字符:`<<`→`<`,`>>`/`>>>`→`>`,`::`→`:`。**这些都是 3.5.2 实测原文**,`>>`/`>>>` 的 token 是 `>` 而不是 `>>`)。取舍:见第 6 节 Q1(异常类型)。
- `|>` token:加了 `OPERATOR_PIPE`,没有管道规则。4.2 下 `select 1 |> select 2` 在解析器报语法错 → 进 `Spark42UnsupportedSyntax`。**3.5 下的报错文本从 `near '>'` 变成 `near '|>'`**(SR 现状的 3.5 报错文本本来就是 `Syntax error at or near 'x' (...)`,不与 Spark 逐字相同);要保持逐字一致,可在 `SparkParser.tokenize` 里对 3.5 把 `OPERATOR_PIPE` 拆成 `PIPE` + `GT` 两个 token(未做,见 Q4)。
- 嵌套类型与 `>>`:`array<array<int>>`、`map<string,array<int>>`、`struct<a:int,b:map<int,array<int>>>` 的收尾 `>>` 由 lexer 计数器保证不变成移位 token(测试覆盖,3.5 与 4.2)。**与上游 Spark 4.2 同样的毛病**:`array(...)`/`map(...)`/`struct(...)` 当函数用时计数器也加 1 且不会减,之后同一语句里的 `>>` 就不再是移位(Spark 4.2.0 实测 `select array(1)[0] >> 1` 同样报 `near '>'`)。没有去修,保持与上游一致。
- 其余 4.2 结构(`Spark42UnsupportedSyntax`):

  | 名称 | 识别规则(token 模式) | 在 Spark 4.2.0 实测可执行 |
  |---|---|---|
  | `\|>` | `OPERATOR_PIPE` | 是 |
  | `QUALIFY` | 未加引号的 `qualify`,前一个 token 不是 AS/`,`/`(`/SELECT/`;`,后一个不是 `,`/`)`/`;`(3.5 语法把它读成前一个关系的别名,所以报错发生在后面) | 是 |
  | `SELECT * EXCEPT` | `*` 后紧跟 EXCEPT(含 `t.*`) | 是 |
  | `$$` | 两个相邻的 UNRECOGNIZED `$` | (Spark 4.2 dollar-quoted 字符串) |
  | `BEGIN` | 语句开头的 BEGIN,后面还有 token 且不是 `WORK` | 是(脚本);单独的 `begin`/`begin work` 是 SR 事务语句,**不报**(测试断言仍回退到 SR 解析器) |
  | `DECLARE`、`CALL` | 语句开头 | 是 |
  | `EXECUTE IMMEDIATE` | 相邻两个词 | 是 |
  | `COLLATE` | 词 `collate`,前一个 token 不是 `.`,后面还有 token | 是 |
  | `CURRENT_TIME`、`CURRENT_PATH` | 未加引号的词,前面不是 `.`(另在 `visitColumnReference` 里也拦:3.5 语法把它们读成列,解析成功,走不到 catch) | 是(`current_time` 返回 time(6)) |
  | `VARIANT`、`TIME`、`GEOMETRY`、`GEOGRAPHY` | 词前面紧跟 `AS` 或 `::` | VARIANT 是;`cast(1 as time)` 在 4.2 默认报 UNSUPPORTED_TIME_TYPE |
  | `col:path` | `:` 前是标识符/`)`/`]`,后是标识符/`[` | `select x:y from (select 1 x)` 在 4.2.0 抛内部错误(`COLUMN_IS_NOT_VARIANT_TYPE`),只能算"已识别" |

  出处写在类的 Javadoc:Spark v4.2.0 `SqlBaseLexer.g4`/`SqlBaseParser.g4` 与 `research/evidence-v42/R2-functions-grammar.md`。识别只在 Spark 解析器已经失败(ParsingException/SparkUnsupportedException)且 `isV42()` 时运行,**是启发式**:误判只会把另一类失败改报成"不支持 X",不会让成功的语句失败。
- **行为变化,需确认(Q2)**:StarRocks 自己的解析器能读 `QUALIFY` 和 `SELECT * EXCEPT`。以前 4.2 会话 + `enable_dialect_downgrade=true` 时这两种写法会回退到 SR 解析器并成功;现在按规格 17 报"不支持"。

### V2 空分组集

- 条件(`SparkGroupingClauses.isSingleEmptyGroupingSet`,读 parse tree):`GROUP BY` 恰好一个 `GROUPING SETS`,里面恰好一个集合且为空,没有其他 GROUP BY 表达式。`((),())`、`((a),())`、ROLLUP、CUBE、`WITH ROLLUP`、`a grouping sets (())` 不改写(测试覆盖)。
- 4.2:`buildGroupBy` 返回 null → 不带 GROUP BY 的聚合(SR 的无 GROUP BY 聚合对空输入返回一行,与 4.2 一致;计划层测试断言无 REPEAT 节点)。3.5:保持 `GROUPING_SETS` + 一个空集合。
- 常量:`grouping_id()` 用 `CAST(0 AS BIGINT)`(**不能用裸 `IntLiteral`**:SR 把 ORDER BY 里的整数字面量当序号,`order by grouping_id()` 会报 "ORDER BY position 0 is not in select list",计划层测试先红在这里)。select list、HAVING、ORDER BY 三处都替换,靠 `AggregationScope`(`visitRegularQuerySpecification` 压栈,`visitQuery` 为 ORDER BY 压栈)。
- 实测补充(Spark 3.5.2 / 4.2.0 一致):`grouping_id()` 类型 bigint,`grouping(a)` 类型 tinyint;`grouping sets (())` 下 `grouping(a)`/`grouping_id(a)` 报 `[GROUPING_COLUMN_MISMATCH] Column of grouping (a#4) can't be found in grouping columns . SQLSTATE: 42803` / `[GROUPING_ID_COLUMN_MISMATCH] Columns of grouping_id (a#0) does not match grouping columns (). SQLSTATE: 42803`。4.2 全局聚合形状下我抛同样两个错误(去掉 exprId 后缀 `#n`,列名用 `toSql`)。所以 **`grouping()` 没有"替换为 tinyint 0"的场景**,规格里"grouping()/grouping_id() 替换常量"只需处理 `grouping_id()`。
- 顺带的 N-S8:无参 `grouping_id()`(两版相同)= 以全部 GROUP BY 列为参数。列的取法(`groupingColumns`):`GROUP BY a, b [WITH ROLLUP|WITH CUBE|GROUPING SETS (...)]` 取前置表达式;`ROLLUP(...)`/`CUBE(...)` 取括号内;`GROUPING SETS (...)` 无前置表达式时取各集合里按出现顺序去重的表达式(实测:`grouping sets ((b),(a))` 的列顺序是 `(b,a)`)。列由 parse tree **重新构造**(重新 visit 表达式上下文,不共享 Expr 实例)。无列(`grouping sets ((), ...)`)时 `grouping_id()` = 常量 0(3.5.2 实测 `[(0, 1)]`)。普通 GROUP BY 或无 GROUP BY 的无参 `grouping_id()` 不展开,仍由分析器报错(Spark 两版也报 `UNSUPPORTED_GROUPING_EXPRESSION`)。
- 已知局限(Q5):`group by grouping sets (())` 且 select/having/order by 里**没有任何聚合函数**时,Spark 4.2 的全局聚合仍返回恰好一行(空输入也是),而去掉 GROUP BY 的 SR 查询会返回每个输入行。规格验收用例都带聚合,没处理;需要时可在这种形状下保持 `GROUPING_SETS`(需在解析期判定"有无聚合函数",要查函数目录)。

### V5 嵌套同名 CTE(3.5 报错,4.2 不报)

- 规则照 Spark 3.5.2 `CTESubstitution.assertNoNameConflictsInCTE`(第 101-127 行):WITH 出现在"CTE 定义体的开头"或"表达式子查询(标量/IN/EXISTS)的开头"时,它定义的名字与外层可见的 CTE 名(大小写不敏感,含外层同一 WITH 中先定义的、不含本层)相同即报错,与是否引用无关;FROM 中派生表、集合运算分支、带 ORDER BY/LIMIT 的括号内的 WITH 不报。
- 实现:`checkCteNames` 在 `visitQuery` 里 `ctx.ctes() != null` 时调用,"外层可见名"取 `cteScopes` 栈里除自己以外各层 map 的 key(这些 map 现成,`scope.put` 在 CTE 体构造完之后,正好等价于 Spark 的 `newNames`)。"开头"由 parse tree 的父节点判定(`startsQuery`):父为 `NamedQuery`/`Exists`/`SubqueryExpression`/`Predicate`(IN 子查询)则是;父为 `( query )` 括号时,若其外层 query 无 WITH、无 ORDER BY 等(`queryOrganization` 为空)则透传外层的判定。判定表覆盖了实测用例(`SparkVersion42ParserTest` 的 `NESTED_CTE_CONFLICTS` 11 条、`NESTED_CTE_ALLOWED` 9 条,均对照过 3.5.2 / 4.2.0 实测)。
- 错误:`SemanticException`(不回退:SR 解析器会接受并给出不同含义),文本为 3.5.2 完整原文(含 `Please set "spark.sql.legacy.ctePrecedencePolicy" to "CORRECTED" so that ...` 与文档 URL;名字用内层写法,实测 `T` 与 `t` 时报 `T`)。
- 4.2:不报错,内层定义优先(现状行为,`cteScopes` 栈最内层优先)。

### V7 CTE 名大小写

- 4.2:同一 WITH 内按小写比较重名 → `[DUPLICATED_CTE_NAMES] CTE definition can't have duplicate names: `t`. SQLSTATE: 42602`(多个重名用 ", " 连接,按首次出现顺序,Spark 用 Map 遍历,小规模下也是插入序)。适用于任意位置的 WITH(含 FROM 派生表)。
- 3.5:大小写不同保持"后者覆盖"(测试断言主查询绑定到 `T`)。
- **额外加了(需确认,Q3)**:3.5.2 实测对**完全相同**的重名也报 `CTE definition can't have duplicate names: 't'.`(无错误类前缀,多个重名为 `'t', 'u'`),SR 现状静默接受(后者覆盖)。我在同一个 `checkCteNames` 里补上了;要严格守"只做规格"可以删 `v42 ? ... : ...` 的 3.5 分支。
- NATURAL JOIN:SR 整体不支持(`SparkRelationBuilder` 里 `NATURAL JOIN` 抛 unsupported),一期不做。实测 3.5:`select * from (select 1 A, 2 b) x natural join (select 1 a, 3 c) y` → `(1,2,1,3)` 四列(大小写不同按交叉连接);4.2:`(1,2,3)` 三列。将来做 NATURAL JOIN 时按 `caseSensitive=false` 匹配,且要区分两版。

## 3. 我补测的 Spark 实测(命令:`go_full.sh ... false <sql文件>`)

- `typeof(grouping_id())`=bigint,`typeof(grouping(a))`=tinyint(两版)。
- `grouping sets ((b), (a))`:`grouping_id(a, b)` 报 `GROUPING_ID_COLUMN_MISMATCH ... does not match grouping columns (b,a)`,即无参 `grouping_id()` 的列顺序是集合里首次出现的顺序。
- 4.2 空输入:`where 1=0 group by grouping sets (()) order by grouping_id()` → `[(0, 0)]`(3.5:`[]`);`having grouping_id() = 0` 同。`grouping sets ((), ())` 与 `((a), ())` 空输入两版都是 `[]`。
- 嵌套 CTE:两版结果见 `SparkVersion42ParserTest` 里的 `NESTED_CTE_CONFLICTS`/`NESTED_CTE_ALLOWED` 注释;3.5.2 文本 `[AMBIGUOUS_ALIAS_IN_NESTED_CTE] Name `t` is ambiguous in nested CTE. Please set "spark.sql.legacy.ctePrecedencePolicy" to "CORRECTED" so that name defined in inner CTE takes precedence. If set it to "LEGACY", outer CTE definitions will take precedence. See 'https://spark.apache.org/docs/3.5.2/sql-migration-guide.html#query-engine'.`;双括号 `u as ((with t ...))` 报,`u as ((with t ...) order by 1)` 与 `union all` 不报。
- 4.2 重名:`with t as ..., T as ..., u as ..., U as ...` → `` `t`, `u` ``;`with `t` ..., `T` ...` 也算重名;FROM 派生表内同。3.5.2:`'t'`(无反引号)。
- 3.5 `5 >> 1`、`5 >>> 1` → `near '>'`(位置是第一个 `>`);`5 << 1` → `near '<'`;`1::string` → `near ':'`;`1 |> select 2` → `near '>'`。
- 4.2 列名(`toPrettySQL`):`(5 << 1)`、`(5 >> 1)`、`(5 >>> 1)`、`((1 + 2) << 1)`、`CAST(1 AS STRING)`、`CAST(1 AS INT)`(源是字符串字面量 `'1'`)、`CAST((a + 1) AS BIGINT)`、`a::string`→`a`、`a::int::string`→`CAST(CAST(a AS INT) AS STRING)`。
- 4.2 类型/值:`2 + 3::string`=5.0(double);`1.5 << 1` 与 `1 << 1.5` 返回 int(`1<<1.5`=2),即 decimal/double 操作数在移位里被转成 int —— FE-A 的 `spark_shift_*` 映射需要处理(contract 只写了 TINYINT/SMALLINT 转 INT)。
- 4.2 `select current_time` 返回 time(6),`select current_path` 返回 `system.builtin,system.session,spark_catalog.default`,`select 'a' collate utf8_binary` 返回 `a`;3.5 对应为 `UNRESOLVED_COLUMN` / 语法错。

## 4. 测试(先红后绿)

测试样本里的期望文本均为 Spark 3.5.2 / 4.2.0 实测原文(见上节与 `expected.md`)。红 = 基线类路径(`port41/fe/fe-core/target/classes` + 原 grammar jar)。绿 = 本补丁。

| 测试 | 基线 | 补丁 |
|---|---|---|
| `SparkVersion42ParserTest`(23 个,无集群) | 8 个通过(回归护栏)、15 个失败 | 23/23 |
| `SparkVersion42PlanTest`(4 个,mini 集群) | 0 通过、4 失败 | 4/4 |
| 现有 `SparkParserTest`/`SparkQueryExtTest`/`SparkParserBasicTest`/`SparkOutputColumnNameTest`/`SparkStatementDdlTest`/`SparkCaseSensitivityTest`/`SparkStatementDmlTest`/`SparkStatementDialectGuardTest`/`SparkDowngradeTest`(9 个类,一次运行) | — | 119 通过、1 中止(`SparkStatementDialectGuardTest` 在我的工作目录下找不到源码,`Assumptions` 中止)、0 失败 |
| 所有 `connector/parser/spark/*Test`(除 Memory/Throughput)+ `function/SparkFunctionAlignmentGuardTest`,同一 JVM 一次运行 | 308 个:304 通过、2 中止、2 失败(`SparkStatementInsertTest` 的 `testInsertAnalyzeAndPlan`、`testExplainInsert`:mini 集群无 BE,"Tablet lost replicas";单独跑该类基线与补丁都是 10/10,与本补丁无关) | 335 个(= 308 + 我的 27 个):331 通过、2 中止、同样的 2 个失败;其余 304 个现有用例全部通过 |

先红的原因(都是"功能未实现或行为不符",不是编译/环境错误):

- `testBangInfixIsDiscontinuedInV42`:4.2 下 `2 ! in (1)` 没抛异常。
- `testNewOperatorsAreSyntaxErrorsInV35`:3.5 下 `5 << 1` 抛的是回退链的 `StarRocksPlannerException`("Spark parser parse sql error ... and StarRocks parser also can not parse"),不是 `SemanticException`。
- `testShiftOperatorsBuildTheFunctionForm`、`testDoubleColonIsCast`、`testShiftRightDoesNotClashWithNestedTypes`、`testOutputNamesOfNewOperators`:语法错误 `Syntax error at or near '<'` / `':'`(旧语法不认识这些 token)。
- `testUnsupportedSyntaxOfV42IsNamedAndNotDowngraded`:`|>` 报的是回退链错误,不是"Spark 4.2 syntax is not supported yet: |>"。
- `testSingleEmptyGroupingSetIsAGlobalAggregateInV42`、`testGroupingIdIsZeroInTheGlobalAggregate`、`testGroupingWithColumnsIsAnErrorInTheGlobalAggregate`:4.2 下仍是 `GROUPING_SETS`,`grouping(v1)` 不报错。
- `testGroupingIdWithoutArgumentsTakesAllGroupByColumns`、`testGroupingIdOfNoColumnIsZeroInOtherGroupingSets`:无参 `grouping_id()` 的子节点为空(期望 `[v2, v1]`;无列时期望 BIGINT 常量 0)。
- `testNestedCteWithTheNameOfAnOuterCteIsAmbiguousInV35`、`testCteNamesThatDifferInCaseAreDuplicatesInV42`、`testExactlyEqualCteNamesAreDuplicatesInV35`:未抛异常。
- 计划层 4 个:`GROUPING functions required at least one parameters`(无参 grouping_id)、4.2 下计划仍有 REPEAT、`::` 语法错、3.5 嵌套 CTE 未报错。

基线下通过的 8 个解析层测试是有意保留的护栏:3.5 中缀 `!` 仍为 NOT、前缀 `!` 两版有效、`not in` 等写法、不改写的分组集形状、无冲突的嵌套 CTE、3.5 大小写不同 CTE 后者覆盖、4.2 下 `begin`/`create temporary table` 仍回退到 SR 解析器。

`enable_dialect_downgrade` 开/关:`assertRejected` 对每个用例两种设置各断言一次(异常是 `SemanticException`、含期望文本、不含 "StarRocks parser also can not parse")。

## 5. 复现命令(未构建整个 FE)

```
# 生成并编译语法(ANTLR 4.9.3 工具链都在 /usr/local/devstack/maven/repository)
java -cp $ANTLR_CP org.antlr.v4.Tool -visitor -no-listener -package com.starrocks.sql.parser.spark.gen -o $GEN SparkSqlBaseLexer.g4 SparkSqlBaseParser.g4
javac -nowarn -cp $ANTLR_CP -d genclasses $GEN/*.java        # 363 个类
# 只编译改动的源文件,类路径 = genclasses + port41/fe/fe-core/target/classes + port41/fe/fe-server/target/lib/*
# 运行:自写的 junit-platform-launcher 入口(RunTests),集群类测试加 -javaagent:jmockit-1.49.4.jar
```
注意 `fe-server/target/lib/fe-core-4.1.jar` 是旧的(缺 r2 的类),要用 `fe-core/target/classes`。`evidence/` 里是各次运行的日志。没有跑 checkstyle(行宽 ≤130、无未用 import 已用脚本核对)。

## 6. 实施注意与合并说明

1. `SparkSemantics.java` 是桩,合并时删;`SparkDialect.parse` 的 scope 打开/关闭以 FE-A 为准,只需保留 catch 里那一行 `Spark42UnsupportedSyntax.rejectIfUsed(semantics, sql)`(`semantics` 要在 catch 里可见)。
2. 本补丁读 `SparkSemantics.current()` 的地方只有:`SparkExprBuilder`(`rejectInfixBang`、`visitShiftExpression`、`visitCastByColon`、`visitColumnReference`)与 `SparkRelationBuilder`(`isGlobalAggregate`、`checkCteNames`)。**解析期之外不读**(符合 C5 与守护测试的方向)。
3. FE-A 把 `setSparkDialect(true)` 改成 `setSparkSemantics(...)` 时,`castOf` 里的两处调用点随之改即可(行内容没动,不冲突)。
4. FE-A 的 `shiftleft/shiftright/shiftrightunsigned` 映射生效后,`testShiftOperatorsBuildTheFunctionForm` 仍应通过(它比较的是两种写法的 `toSql`,只要映射对两种写法一视同仁)。
5. 测试里 `SessionVariable.setSparkVersion("4.2")` 目前没有校验(FE-A 的 S1 加);桩 `Version.parse` 对非法值抛 `IllegalArgumentException`。
6. `SparkStatementDialectGuardTest` 之类按 `user.dir` 找源码的测试在 maven 下不受影响。
7. `evidence/` 目录是日志,不是实施内容,合并时不用带。

## 7. 未决问题(需要拍板或确认)

- **Q1 3.5 下 `<<`、`>>`、`::` 的错误类型**:我用 `SemanticException`(文本与 Spark 3.5.2 一致,不被回退链包裹)。如果希望保持 3.5 现状(`ParsingException` → 开 downgrade 时回退到 SR 解析器,最终报"两个解析器都不能解析"的包裹文本),把 `syntaxErrorOfSpark35` 改成抛 `ParsingException` 即可;SR 解析器本身读不了这三种写法,回退没有收益。
- **Q2 4.2 + downgrade 开时 `QUALIFY`、`SELECT * EXCEPT` 不再回退到 SR 解析器**(见 V8 一节)。按规格 17 实现;如果要保留 SR 自带能力,需要对这两个名字改成"回退后仍报同一错误"或放行。
- **Q3 3.5 完全相同的 CTE 重名现在报错**(Spark 3.5.2 本来就报),是规格之外的追加。
- **Q4 3.5 下 `|>` 的报错 token 变成 `|>`**(Spark 原文是 `>`),要逐字一致需在 `SparkParser.tokenize` 里按版本把 `OPERATOR_PIPE` 拆回 `PIPE`+`GT`(需要 `SparkParseOptions` 带版本)。
- **Q5 V2 局限**:全局聚合形状下没有任何聚合函数时,行数与 Spark 4.2 不同(见 V2 一节)。
- 规格外、未改:`group by a grouping sets (())`(带前置 GROUP BY 列的 GROUPING SETS,SR 丢弃前置列,select 里引用 `a` 报 "must be an aggregate expression",是 3.5 缺口);SR 分析器对 `HAVING grouping_id()` 报 "HAVING clause cannot contain grouping"(SR 限制,与版本无关;4.2 全局聚合形状下因替换成常量而可用);NATURAL JOIN;`describeFuncName` 的 `shiftOperator`(`DESCRIBE FUNCTION <<`)。
- 4.2 下 `current_time`/`current_path` 作为**未加引号的列名**现在报"不支持",与 Spark 4.2(它们是表达式不是列)一致,但会让真有这种列名的表在 4.2 会话里需要加反引号。
- FE-A 需注意:`1.5 << 1`、`1 << 1.5` 在 4.2 返回 int,移位的左右操作数是 decimal/double 时要先转 int(见第 3 节)。
