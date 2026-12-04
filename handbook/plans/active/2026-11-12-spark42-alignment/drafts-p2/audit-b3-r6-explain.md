# audit-b3-r6:Spark 方言支持 `EXPLAIN ANALYZE` / `EXPLAIN VERBOSE`

基线 HEAD `a9551f66dc6`(port41)。改动已由审计直接写进工作树，未编译、未跑测试、未提交。实施者负责：取红、取绿、checkstyle、部署和验证。

## 1. 现状与根因

- Spark 语法 `SparkSqlBaseParser.g4:179` 只认 `EXPLAIN (LOGICAL|FORMATTED|EXTENDED|CODEGEN|COST)?`。lexer 里有 `ANALYZE`(`SparkSqlBaseLexer.g4:136`),但**没有 `VERBOSE` 这个词**。
- 所以 `EXPLAIN ANALYZE ...` 和 `EXPLAIN VERBOSE ...` 在 Spark 语法里解析失败，然后由 `SparkDialect.parse`(`SparkDialect.java:66-72`)经 `DialectDowngradePolicy.rollback` 交给原生解析器，执行的是原生函数。audit-b3-r5 第 3 条说 N33 的 profile 比值是"原生对原生",原因就在这里。

## 2. 原生路径核对(结论：不需要额外标记)

- 原生 `AstBuilder` 对 INSERT 的处理是：把 explain 标记设在 INSERT 的 `queryStatement` 上(`AstBuilder.java:2629-2631`)。对查询则设在 `QueryStatement` 上(`:6019-6021`)。只有 UPDATE 和 DELETE 会拒绝 ANALYZE(`:2724-2728`、`:2750-2754`)。
- `InsertStmt.isExplain()`、`getExplainLevel()`、`isExplainAnalyze()` 都取自它的 `queryStatement`(`InsertStmt.java:240-253`)。执行侧所有判断都读这三个 getter,不看 AST 来自哪个解析器:
  - `StmtExecutor.handleQueryStmt` 第 1934-1960 行：开 profile、不走 FE 执行；第 1127 行：输出 `ExplainAnalyzer`。
  - `handleDMLStmt` 第 3304-3313 行，以及第 3370 行只允许 OLAP 表，第 3667 行 abort 事务。
  - `StatementPlanner.java:906`:ANALYZE 要开事务。
  - `RedirectStatus.java:642`:INSERT 走 `FORWARD_WITH_SYNC`。
  - `InsertPreSplitHook.java:228/248/261`。
- 主干代码里唯一按 `getParsedDialect()` 分支的地方是 `Analyzer.java:205`(Spark 别名绑定),和 explain 无关。
- Spark 的 `visitExplain` 原本就把标记设在查询上,INSERT 设在 `getQueryStatement()` 上，和原生一致。所以只需要把等级映射过去,Spark 产出的语句走的就是同一条执行路径。

## 3. 改法(已落盘)

| 文件:行 | 改动 |
|---|---|
| `fe/fe-grammar-spark/src/main/antlr/com/starrocks/sql/parser/spark/gen/SparkSqlBaseLexer.g4:446` | 新增 `VERBOSE: 'VERBOSE';`,放在 VARCHAR 和 VERSION 之间 |
| `.../SparkSqlBaseParser.g4:179-183` | `#explain` 改为 `EXPLAIN (LOGICAL \| FORMATTED \| EXTENDED \| CODEGEN \| COST \| VERBOSE \| {_input.LA(2) != TABLE && _input.LA(2) != TABLES}? ANALYZE)? statement`,并加两行注释 |
| `.../SparkSqlBaseParser.g4:1538`(ansiNonReserved)、`:1882`(nonReserved) | 加 `VERBOSE`,不加进 strictNonReserved。`ANALYZE` 已在两张表里(`:1297`、`:1587`),不用改 |
| `fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/SparkAstBuilder.java:213-218` | `EXTENDED \|\| VERBOSE` → `ExplainLevel.VERBOSE`;`ANALYZE` → `ExplainLevel.ANALYZE`。标记的设置位置不变(查询本身或 INSERT 的 query) |
| `docs/en/sql-reference/Spark_sql_dialect.md:86` | Commands 一行补上 `LOGICAL`(原来漏了),再加 StarRocks 的 `VERBOSE`、`ANALYZE` 两个等级。docs/zh 和 docs/ja 没动(工作树里它们本来就有别人未提交的改动) |

歧义的处理:`EXPLAIN` 后面的可选块里，谓词放在 `ANALYZE` 这个分支的最左端。进入这个可选块时，`LA(1)` 是 ANALYZE,`LA(2)` 是它后面的词。后面是 TABLE 或 TABLES 时，这个分支被排除，`ANALYZE ...` 整段按 `statement`(即 `#analyze` 或 `#analyzeTables`)解析，保持 Spark 原意。只靠 ALL(*) 的全上下文预测，完整的 `EXPLAIN ANALYZE TABLE t COMPUTE STATISTICS` 本来也会选对，因为 `TABLE t` 查询后面不能接 COMPUTE。谓词真正起作用的是不完整的 `EXPLAIN ANALYZE TABLE t`:有谓词时它是语法错误;没有谓词时它会被读成"对 `TABLE t` 查询做 explain analyze"。

`EXPLAIN ANALYZE TABLE t COMPUTE STATISTICS` 被正确解析之后,`visitExplain` 发现内层不是查询也不是 INSERT,照旧抛出 `unsupported(ctx)` 并降级。这是现有行为，本次不改(见第 6 节 Q2)。

## 4. 测试(测试先行;测试文件不引用新生成的 accessor,旧语法下也能编译)

`fe/fe-core/src/test/java/com/starrocks/connector/parser/spark/SparkParserBasicTest.java`,紧跟 `testExplain` 之后(第 301-363 行;新增 import `ParsingException`、`SparkSqlBaseParser`):

| 用例 | 断言 | 改动前(红) |
|---|---|---|
| `testExplainAnalyzeIsParsedBySpark` | `explain analyze select split(ta, ',', 2) from tall`:dialect=SPARK、level=ANALYZE、`isExplainAnalyze()`,计划里有 `spark_split` | 失败：降级后 dialect 为 STARROCKS |
| `testExplainVerboseIsParsedBySpark` | `explain verbose` 同上，level=VERBOSE,计划里有 `spark_split`;大小写混写也能解析 | 失败:dialect 为 STARROCKS |
| `testExplainOfAnalyzeTableKeepsSparkMeaning` | 4 条 `explain analyze table/tables ... compute statistics`,语法树都是 `ExplainContext`,恰有 2 个子节点，内层是 `AnalyzeContext` 或 `AnalyzeTablesContext`;`explain analyze table t0` 抛 `ParsingException`;`explain analyze analyze table t0 compute statistics` 有 3 个子节点，内层是 `AnalyzeContext` | 前两部分本来就通过(回归守卫);最后一部分抛 `ParsingException` 而报错 |
| `testVerboseIsNotReserved` | 默认模式下 `select verbose from (select v1 as verbose from t0) s` 是 SPARK;ANSI 关键字模式(`new SparkParseOptions(false,false,true,false)`)下这条，以及以 `analyze` 作别名的写法，都能解析 | 通过(守卫) |

`fe/fe-core/src/test/java/com/starrocks/connector/parser/spark/SparkStatementInsertTest.java:116-130`,`testExplainAnalyzeInsert`:`explain analyze insert into t0 select * from t1` 经 `parseInsert` 断言 dialect=SPARK,level=ANALYZE,INSERT 和它的 query 上都是 ANALYZE,计划里有 `OLAP TABLE SINK`;`explain verbose insert` 为 VERBOSE。改动前失败，因为 `parseInsert` 里的 dialect 断言不过。

现有 EXPLAIN 用例(`testExplain`、`testExplainInsert`)不改，必须保持绿。

撤改即失败(各做一次，看到失败就恢复):
- 删掉 g4 里的谓词：`testExplainOfAnalyzeTableKeepsSparkMeaning` 在 `assertThrows(... "explain analyze table t0")` 处失败。
- 从 nonReserved 删掉 `VERBOSE`:`testVerboseIsNotReserved` 第一条断言失败。
- 从 ansiNonReserved 删掉 `VERBOSE`:ANSI 那条 `assertDoesNotThrow` 失败。

## 5. 给实施者的指令

在容器 `sr-port41-be-build` 的 `/workspace/fe` 里执行,沿用 N12 的方式。fe-core 的 auto-clean 每次都会全量编译。

```bash
# 取红：只撤掉主代码，保留测试和文档
git stash push -- fe/fe-grammar-spark/src fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/SparkAstBuilder.java
mvn -o -pl fe-grammar-spark install -DskipTests            # 旧语法
mvn -o -pl fe-core test -Dcheckstyle.skip=true \
  -Dtest='SparkParserBasicTest,SparkStatementInsertTest' 2>&1 | tee /tmp/r6-red.log
# 期望：4 个失败或报错(上表中前 3 个用例和 testExplainAnalyzeInsert),原因是 dialect STARROCKS 或 ParsingException,不能是编译错误
git stash pop

# 取绿：重新生成 grammar(antlr4-maven-plugin 在 generate-sources 阶段运行)并安装
mvn -o -pl fe-grammar-spark install -DskipTests 2>&1 | tee /tmp/r6-grammar.log
# 检查 antlr 输出里有没有新增 warning(尤其是关于谓词或歧义的),有就贴出来
mvn -o -pl fe-core test -Dcheckstyle.skip=true \
  -Dtest='SparkParserBasicTest,SparkStatementInsertTest,SparkParserTest,SparkDowngradeTest,SparkStatementDialectGuardTest,SparkVersion42ParserTest' \
  2>&1 | tee /tmp/r6-green.log
# 收尾
mvn -o -pl fe-core checkstyle:check 2>&1 | tail -5         # 要求 0 violations
```

最小测试集是前两个类;其余 4 个类用来覆盖新增关键字、降级和 4.2 语法守卫。时间允许再跑全量 `-Dtest='com.starrocks.connector.parser.spark.*Test'`。

打包和部署按 b2 的流程：先 `-pl fe-grammar-spark install`,再 `-pl fe-core package -DskipTests`。fe-grammar-spark 的 jar 也要一起替换进 `output/fe/lib`(要替换的是它，不是只有 fe-core)。替换前先确认新 jar 存在，避免 b2 事故那样先删后拷。替换后核对两个 jar 的 sha256,以及 FE 进程启动时间晚于制品时间。

## 6. 部署后的验证 SQL

```sql
set sql_dialect='spark';
-- 1. 查询：输出的 profile 里(AGGREGATION 的 AggExprs、PROJECT 的 Expression)必须出现 spark_ 函数，如 spark_cast_decimal、spark_sum
EXPLAIN ANALYZE SELECT sum(cast(a as decimal(18,4)) / cast(nullif(b,0) as decimal(18,4))) FROM spark_t3_perf.big;
-- 2. VERBOSE:计划里有 spark_ 函数;ANSI 打开时结果类型为 DECIMAL128(38,20),与 EXPLAIN EXTENDED 一致
EXPLAIN VERBOSE SELECT sum(cast(a as decimal(18,4)) / cast(nullif(b,0) as decimal(18,4))) FROM spark_t3_perf.big;
-- 3. 保持原意：报 "Spark SQL syntax is not supported yet: explain [...]" 或降级后的原生错误，不能被当成 explain analyze 执行
EXPLAIN ANALYZE TABLE spark_t3_perf.big COMPUTE STATISTICS;
-- 4. 对照：原生方言下同一条 profile 里 spark_ 出现 0 次
set sql_dialect='StarRocks';
EXPLAIN ANALYZE SELECT sum(cast(a as decimal(18,4)) / cast(nullif(b,0) as decimal(18,4))) FROM spark_t3_perf.big;
```

- 再做一次文本核对:`show profilelist limit 1`,然后 `analyze profile from '<id>'`,确认第 1 条的 profile 里 `spark_` 出现次数大于 0。
- INSERT(可选，需要一张 OLAP 表 `<sink>`,列与 `select` 对应):`set sql_dialect='spark'; EXPLAIN ANALYZE INSERT INTO <sink> SELECT ...;`,输出里有 `OLAP TABLE SINK` 和 `spark_` 函数;执行前后 `select count(*) from <sink>` 不变(事务被 abort)。
- 门禁脚本的 `profile()` 本来就用 `EXPLAIN ANALYZE`。部署后 N33 那 14 格 profile 比值要重跑，旧数作废(audit-b3-r5 第 3 条)。

## 7. 需要决定的事

1. **Q1 `EXPLAIN ANALYZE TABLE t`(不完整，缺少 COMPUTE STATISTICS)**:按本次实现，这是语法错误，然后降级给原生解析器，原生同样报错。另一种做法是把它读成"对 `TABLE t` 查询做 explain analyze"(Spark builder 目前不支持 `TABLE t` 查询，最终也会降级)。推荐保持语法错误，与"ANALYZE 后接 TABLE 就是 ANALYZE 语句"的规则一致。
2. **Q2 对 ANALYZE 语句做 EXPLAIN**(`EXPLAIN [ANALYZE] ANALYZE TABLE ... COMPUTE STATISTICS`):目前 `visitExplain` 判为 unsupported 后降级，原生会报错，结果不会静默错误。可选做法是在 `visitExplain` 里直接拒绝、不降级。推荐本次不动，单独登记。
3. **Q3 默认等级**:原生在不写等级时用 `Config.query_explain_level`(`AstBuilder.java:9040`),Spark 固定为 `NORMAL`(`SparkAstBuilder.java:210`)。这是已有差异，不在本单范围。是否对齐要定，推荐登记 backlog。
4. **Q4 `VERBOSE` 成为新关键字**:它已列入两张 nonReserved 表，标识符位置照常可用。风险只在 strictNonReserved 那几个特殊位置，而 VERBOSE 不在其中。真实的 Spark 没有这个词。如果人希望 Spark 语法与上游完全同词表，替代做法是不加 token,在 explain 处用 `identifier` 加文本比较。推荐用 token,更直接。
