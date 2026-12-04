# 第 11 批审计:Spark 方言支持 Databricks 临时表(D1165–D1174)

审计代理，2026-11-21。基线 HEAD `37ce02b04bb`,hpdev 上部署的是 i1fix。施工说明见 `batch11-temp-table.md`,调研见 `../research/temp-table-dbr.md`。

本批没有编译，没有跑测试，没有提交，也没有登录 hpdev。所有改动都在工作树里。D1165–D1174 没有改。

## 1. 结论

| 项 | 结论 |
|---|---|
| 语法(D1165) | `TEMP` 原本就是词法里 `TEMPORARY` 的别名(`SparkSqlBaseLexer.g4`:`TEMPORARY: 'TEMPORARY' \| 'TEMP'`),词法不用改。g4 改了 3 处:`dropTable` 加 `TEMPORARY?`;`replaceTableHeader` 加 `TEMPORARY?` 与 `(IF NOT EXISTS)?`(为了能报出 D1165 规定的错误，而不是语法错);新增规则 `clusterBySpec`(`CLUSTER BY (cols)`),放进 `createTableClauses`,用来按名报错 |
| 翻译 | 三种建表形式(列表、`AS query`、`AS VALUES ... AS v(cols)`)翻译成原生的 `CreateTemporaryTableStmt` 或 `CreateTemporaryTableAsSelectStmt`;`[CREATE OR] REPLACE TEMP TABLE` 翻译成新类 `ReplaceTemporaryTableStmt`(继承 `CreateTemporaryTableStmt`);`DROP TEMP TABLE` 翻译成 `DropTemporaryTableStmt`。3.5 和 4.2 走同一条路径(D1174)。**这些语句都不退回原生解析**:报错一律用 `SemanticException`(不是 `SparkUnsupportedException`/`ParsingException`,`SparkDialect.parse` 只对后两者降级);翻译过程中碰到不支持的部分(例如生成列)时，包装成 `CREATE TEMPORARY TABLE is not supported: <原因>` |
| 禁用子句(D1166) | 在 Spark 包里、翻译阶段检查，报错带子句名:`USING`、`LOCATION`、`PARTITIONED BY`、`CLUSTER BY`、`OPTIONS`、`TBLPROPERTIES`,以及带库名的表名。另外也拒绝 `EXTERNAL`、`CLUSTERED BY`、`SKEWED BY`、`ROW FORMAT`、`STORED AS`(见第 6 节 Q3) |
| DML(D1167、D1168) | `DeleteAnalyzer`、`UpdateAnalyzer` 在目标表解析之后各加一行钩子。只有语句是 Spark 方言、目标表是临时表时才报错;原生方言不变。MERGE 本来就被整体拒绝 |
| 名字解析(D1171) | Spark 构建器给带库名的表引用打上一个位置子类 `QualifiedReferencePosition`。两处原生临时表查找(`QueryAnalyzer.resolveTable`、`MetaUtils.getSessionAwareTable`)各加一行钩子：带这个标记就跳过临时表。原生解析器从不生成这个子类，所以原生方言不变。全部入口见 3.3 |
| REPLACE | 分析阶段按 `IF NOT EXISTS` 处理;执行时先删除本会话的同名临时表，再走原生建表。钩子有两处：列表形式在 `DDLStmtExecutor`,CTAS 形式在 `StmtExecutor.createTableCreatedByCTAS`。不是原子操作(见 3.1) |
| 原生文件 | 6 个文件，每个文件只加一行钩子，再加理由注释和 import:`QueryAnalyzer`(钩子把原来的赋值改成三元表达式)、`MetaUtils`(同上)、`DeleteAnalyzer`、`UpdateAnalyzer`、`DDLStmtExecutor`、`StmtExecutor` |
| 测试 | 新建 `SparkTemporaryTableTest`,9 例，每例都循环跑 3.5 和 4.2。改了 3 个已有用例，原因是它们原来拿 `CREATE TEMPORARY TABLE` 当"会降级"或"会被拒绝"的例子(见 3.4)。新建 test/sql `test_spark_b11_temp_table` |
| 撤改 | 新建 `plan-audit/toggle-fixes-j.py`,J1–J8;`cycle.sh` 的 `revert` 接受 J 项，全量撤改里也加上了 `-j` |
| 同步文件数 | **23**:fe 源码 10、fe 测试 4、g4 1、toggle 脚本 8(`toggle-fixes.py`、`-c`、`-e`、`-f`、`-g`、`-h`、`-i`、`-j`) |

## 2. 改动清单

| 文件 | 改了什么 | sha1 前 12 位 |
|---|---|---|
| `fe/fe-grammar-spark/.../SparkSqlBaseParser.g4` | `dropTable` 加 `TEMPORARY?`;`replaceTableHeader` 加 `TEMPORARY?`、`(IF NOT EXISTS)?`;新增 `clusterBySpec` 并放进 `createTableClauses` | `12b6d188acd5` |
| `connector/parser/spark/SparkTemporaryTables.java`(新) | `Replace` 枚举、`QualifiedReferencePosition`、`ReplaceTemporaryTableStmt`、`referencePosition`、`skipsTemporaryTable`、`checkEnabled`、`rejectClauses`、`ifNotExistsWithReplace`、`notTranslated`、`createStmt`、`dropStmt`、`checkWrite`、`dropReplacedTable` | `714303023d97` |
| `connector/parser/spark/SparkStatementBuilder.java` | `visitCreateTable` 的 TEMPORARY 分支(原来是 `throw unsupported`);新增 `visitReplaceTable`、`createTemporaryTable`、`temporaryStatementName`;`visitDropTable` 的 TEMPORARY 分支;`tableRef(ctx)` 和 INSERT 目标改用 `referencePosition`;永久表带 `CLUSTER BY` 时仍抛 `unsupported`(和改动前一样会降级) | `c418a15380dd` |
| `connector/parser/spark/SparkRelationBuilder.java` | `visitTableName`:在 catalog 映射之前，按用户写的段数计算 `namePos` | `e1f23057ed58` |
| `connector/parser/spark/SparkDialectHooks.java` | 新增一节"temporary tables":`skipsTemporaryTable`、`checkTemporaryTableWrite`、`dropReplacedTemporaryTable` | `00cb44684f99` |
| `sql/analyzer/QueryAnalyzer.java` | 约 2582 行，钩子 1 行 + 注释 | `48b427e8dc76` |
| `sql/common/MetaUtils.java` | 第 141 行，钩子 1 行 + 注释 | `380d3b0bb824` |
| `sql/analyzer/DeleteAnalyzer.java` | 第 268 行，钩子 1 行 + import | `d5f0e5d730c0` |
| `sql/analyzer/UpdateAnalyzer.java` | 第 78 行，钩子 1 行 + import | `02b2256cce23` |
| `qe/DDLStmtExecutor.java` | 第 337 行，钩子 1 行 + import | `29619c26d09a` |
| `qe/StmtExecutor.java` | 第 1486 行，钩子 1 行 + import | `720c89b49c3e` |
| `test/.../SparkTemporaryTableTest.java`(新) | 9 例，见 3.4 | `ac01584f1135` |
| `test/.../SparkDowngradeTest.java` | 降级用的例子改成 `set global query_timeout = 100` | `64e9fff4d496` |
| `test/.../SparkStatementDdlTest.java` | 第 117 行，期望改成 `CREATE TEMPORARY TABLE does not support USING` | `8f6f607c39c7` |
| `test/.../SparkVersion42ParserTest.java` | 第 380 行的降级例子改成 `set global query_timeout = 100`,期望 STARROCKS | `2ebd50a22fa8` |
| `test/sql/test_spark_b11_temp_table/{T,R}`(新) | 见 3.5 | T `7e40209408c2`,R `12ad28380567` |
| `docs/en/sql-reference/Spark_sql_dialect.md` | DDL 清单加三条语句;新增"Temporary tables"一小节(语义、禁用子句、名字解析、已知差异) | `d28b5ab4d2a9` |
| `$D/plan-audit/toggle-fixes-j.py`(新) | J1–J8 | `074caa33d23c` |
| `$D/cycle/cycle.sh` | PREFIXES 改成 `toggle-fixes(-[cefghij])?\.py$`;`revert` 的项名接受 J,按项撤改时 off 和 on 都处理 J,全量撤改时先 off `-j`、恢复时先 on `-j`;帮助文字同步。`bash -n` 通过 | `784e4d0a0c5e` |

原生方言、BE、gensrc 都没有改。docs/zh、docs/ja、`BE/`、`partitioned_db/` 也没有动：工作树里 docs/zh、docs/ja 的修改是之前就有的，不是本批改的，提交时不要带上。

## 3. 设计理由

### 3.1 REPLACE

有三种做法:

- 新加一个原生语句类型。这要改 AstVisitor、DDLStmtExecutor 的分派和权限检查，原生文件的改动远不止一行，违反 5a 规则。
- 在解析阶段先删表。解析阶段不应该有副作用;而且 EXPLAIN、语句之后报错、分析失败时，表也已经被删掉了。
- **采用的做法**:`ReplaceTemporaryTableStmt` 继承 `CreateTemporaryTableStmt`,并把 ifNotExists 设为 true。
  - 分析阶段，同名表已经存在不算错误(`CreateTableAnalyzer.analyzeTemporaryTable` 在 ifNotExists 时放行)。
  - 原生建表前的那一行钩子 `dropReplacedTable` 按 `REPLACE` 的种类删除本会话的旧表，`force=true`:`CREATE OR REPLACE` 用 ifExists=true;不带 `CREATE OR` 的 `REPLACE` 用 ifExists=false,表不存在时报 `Temporary table 't' doesn't exist`。
  - 然后走原生的 `createTemporaryTable`。因为旧表已经删了，ifNotExists=true 的"已存在就跳过"分支不会走到。
  - CTAS 失败时，原生的 `dropTableCreatedByCTAS` 会删掉新表。

不是原子操作：新表的创建或 CTAS 的查询失败后，旧表已经没了。临时表只有本会话可见，没有并发读者，施工说明也允许这样做(第 1 节)。文档里已经写明。

### 3.2 带库名的引用(D1171)

- **为什么用位置子类做标记**:分析器拿到的 `TableName` 是从 `TableRef` 复制出来的(`TableName.fromTableRef`,`InsertAnalyzer`、`normalizedTableRef`、`SparkCaseInsensitiveNames` 都保留 `getPos()`)。catalog 映射又会把 `t` 补成 `default_catalog.db.t`,所以到分析阶段已经分不出用户写的是几段。`NodePosition` 是唯一一个从 Spark 构建器原样传到两处查找、又不用改原生 AST 字段的东西。这个子类的行号和列号与原位置相同，所以报错信息不变。
- **规则**:用户写的段数大于 1(`db.t`、`spark_catalog.db.t`、`cat.db.t`)就打标记，在 catalog 映射之前判断。

### 3.3 临时表查找入口(施工说明 1.3)

原生代码里查本会话临时表的只有两处，两处都加了钩子。下表列出它们覆盖的语句:

| 入口 | 覆盖的语句 |
|---|---|
| `QueryAnalyzer.resolveTable`(约 2582 行) | 查询，CTAS 的查询部分，视图展开，INSERT/UPDATE/DELETE 的源表与子查询 |
| `MetaUtils.getSessionAwareTable`(第 139 行) | INSERT 目标(`InsertAnalyzer:880`);UPDATE/DELETE 目标(`AnalyzerUtils.resolveWriteTarget:2383`);`StatementPlanner:883/944/1034` 和 `StmtExecutor:3384` 再次解析 INSERT 目标;DROP TABLE(`DropStmtAnalyzer:89`);ALTER(`AlterTableStatementAnalyzer:74`);ANALYZE(`AnalyzeStmtAnalyzer` 5 处);EXPORT;SHOW(`ShowStmtAnalyzer`、`ShowExecutor` 多处);权限检查(`AuthorizerStmtVisitor:1850`);TRUNCATE(`LocalMetastore:5091/5143`);`StmtExecutor:2202`;预切分(`InsertPreSplitHook:472`、`TablePreSplitSource:211`) |

**再次解析时标记还在吗**:`StatementPlanner` 的 3 处和 `InsertPreSplitHook` 用 `TableName.fromTableRef(tableRef)`,`StmtExecutor:3384` 用 `new TableName(..., tableRef.getPos())`,都带着原位置。所以分析阶段和计划阶段对带库名的 INSERT 目标解析出的是同一张表。

**不需要钩子的地方**:下面这些只判断"是否存在"或列出临时表，不是名字解析:

- `CreateTableAnalyzer:163`(建表时的已存在检查);
- `DropStmtAnalyzer.visitDropTemporaryTable:166`;
- `ShowExecutor:723`(SHOW TEMPORARY TABLES);
- `MetadataMgr:478/638`。

**没有打标记的 Spark 构建点**(这些语句本来就不涉及"先找临时表"):永久表 CREATE TABLE 的表名(`SparkStatementBuilder:295`);CREATE TABLE LIKE 的目标和源(472–473);ALTER ... RENAME 的源(517);SHOW COLUMNS(865)。其中 `CREATE TABLE x LIKE db.t` 的源表，在本会话有同名临时表 `t` 时仍会先找临时表(见第 7 节 R4)。

### 3.4 测试

`SparkTemporaryTableTest extends SparkTestBase`:

- `@BeforeAll` 把 `Config.default_replication_num` 设为 1(`@AfterAll` 恢复)。原因是 Spark 临时表不接受 TBLPROPERTIES,副本数只能取默认值，而 UT 集群只有一个 BE。
- `@BeforeAll` 还用原生方言建一张同名永久表 `test.b11_same (p_only int)`。
- 每个用例都循环跑 `{"3.5", "4.2"}`。

| 用例 | 覆盖 | 撤改项 |
|---|---|---|
| `testCreateFormsAreTranslated` | 列表、`IF NOT EXISTS`、`AS query`、`AS VALUES ... AS v(k, s)` 都解析成 Spark 方言下对应的原生语句 | J1 |
| `testReplaceFormsAreTranslated` | `CREATE OR REPLACE`/`REPLACE` 生成 `ReplaceTemporaryTableStmt`,种类正确，并按 ifNotExists 处理;`REPLACE ... IF NOT EXISTS` 报错且不降级 | J3 |
| `testDropTempIsTranslated` | `DROP TEMP`、`IF EXISTS`;带库名时报错且不降级 | J2、J4 |
| `testRejectedClausesAreNamed` | 11 种写法，每种都报出子句名，且是 `SemanticException`(不降级);生成列报 `CREATE TEMPORARY TABLE is not supported` | J4(J1 也会让它变红) |
| `testCtasKeepsTheSparkQueryAndTheTypesOfAPermanentCtas` | ANSI 开和关两种情况下，临时 CTAS 的列名、列类型都与永久 CTAS 相同，cast 生成的 SQL 也相同;ANSI 下是 `spark_string_to_int_ansi` | J1 |
| `testDeleteAndUpdateOfATemporaryTableAreRejected` | Spark 方言下 DELETE/UPDATE 临时表报错;INSERT 放行;永久表和原生方言不受这个检查影响 | J6 |
| `testQualifiedReferenceIsThePermanentTable` | 不带库名的 SELECT/INSERT 解析到临时表，带库名的解析到永久表;带库名的 DELETE 不按临时表报错;原生方言下不论带不带库名都先找临时表 | J5、J8(J6 让最后一个断言变红) |
| `testReplaceReplacesTheTableOfTheSession` | 执行之后列变了(OR REPLACE 两次，REPLACE 一次);REPLACE 一张不存在的表报 `doesn't exist`;普通 CREATE 同名表仍报 `already exists` | J7(J3 也会让它变红) |
| `testNativeDialectIsUnchanged` | 原生方言下的 CREATE/DROP TEMPORARY 结果不变，原生方言的 TableName 不带标记 | 守住旧行为，不对应撤改项 |

改了 3 个已有用例。原因是 `CREATE TEMPORARY TABLE` 不再降级，它们原来的例子已经不成立:

- `SparkDowngradeTest` 和 `SparkVersion42ParserTest:380` 原来用它当"不翻译、会降级"的例子，现在换成 `set global query_timeout = 100`。之所以选它：它是明确不支持的语句，降级后原生解析器能读。
- `SparkStatementDdlTest:117` 原来期望 USING 被拒绝时报"不支持临时表"，现在期望 `CREATE TEMPORARY TABLE does not support USING`。

### 3.5 test/sql `test_spark_b11_temp_table`

- 先建永久表 `b11_same`(1 行，值为 100)和 `b11_src`(`'1'`、`'abc'` 各一行)。然后 3.5、4.2 各跑一轮同样的序列:
  - 建表、插入、查询;`IF NOT EXISTS` 跳过;重复 CREATE 报 `already exists`;
  - `AS query`、`AS VALUES`;
  - 同名临时表 `b11_same`:不带库名查到 7;带库名(`${db[0]}.b11_same`、`spark_catalog.${db[0]}.b11_same`)查到永久表;带库名 INSERT 写进永久表。每轮写入的值不同，所以第 4.2 轮能看到 100、101、102。`DROP TEMP` 之后，不带库名的引用回到永久表;
  - ANSI 下 `create temp table b11_bad as select cast(s as int)` 报 `CAST_INVALID_INPUT`。原生 CTAS 失败时会删掉表，所以第二轮不会遇到 already exists;不报错的 CTAS 正常执行;关掉 ANSI 后，`CREATE OR REPLACE ... AS SELECT` 得到 `None`、`1`;
  - REPLACE:列表形式和 AS 形式;REPLACE 不存在的表报错;`IF NOT EXISTS` 与 REPLACE 同用报错;
  - DELETE/UPDATE 报错;
  - 8 种禁用写法，每种按子句名做 REGEX 匹配;
  - `DROP TEMP`、`DROP ... IF EXISTS`、对已删除的表 DROP 报 `doesn't exist`;删除后查询报错，REGEX 只匹配表名 `b11_q`,不绑定具体的报错文字。
- 最后用原生方言做对照：原生的临时表 `b11_same` 在带库名时也被查到(8)。
- 期望值按 Databricks 文档和本实现写(D1172)。

## 4. 撤改与自测

| 项 | off 的写法 | 变红 |
|---|---|---|
| J1 | `visitCreateTable` 的 TEMPORARY 分支改回 `throw unsupported("CREATE TEMPORARY TABLE")` | Create、Ctas、RejectedClauses;DML、Qualified、Replace 三例会因为建不了表而报错 |
| J2 | `visitDropTable` 的条件改成 `false`,语句变成永久表的 `DropTableStmt` | DropTemp |
| J3 | `visitReplaceTable` 的条件改成 `true`,所有 REPLACE 都抛 unsupported | ReplaceForms、ReplaceReplaces |
| J4 | `rejectClauses` 开头直接 return | RejectedClauses、DropTemp |
| J5 | 两处查找的条件改成 `false` | Qualified |
| J6 | 两行 `checkTemporaryTableWrite` 注释掉 | Dml、Qualified |
| J7 | 两行 `dropReplacedTemporaryTable` 注释掉，同名表存在时 REPLACE 什么都不做 | ReplaceReplaces |
| J8 | `referencePosition` 直接返回原位置 | Qualified |

每个 off 状态都能编译:

- 条件换成常量后，后面的代码仍然可达;
- J4 是带条件的提前 return;
- J1 是 if 块里的最后一条 throw,`createTemporaryTable` 仍被 `visitReplaceTable` 引用;
- J5、J6、J7 会留下未使用的 import,红跑本来就跳过 checkstyle(cycle.sh 原有口径)。

在本机自测过:

- `toggle-fixes-j.py` 全量 off 两次、on 两次;J1–J8 各单独 off/on 一次;
- 再加上 `-i` 和 `toggle-fixes.py`、`-c`、`-e`、`-f`、`-g`、`-h` 各 off/on 一次;
- 结果：各文件的 sha1 与自测前一致，fe-core、fe-grammar-spark、be/src 里没有 `REVERTED` 残留;
- 每个 on 字符串都检查过不是 off 字符串的子串。

本机自查(代替 checkstyle):

- 新增和修改的 Java 行都不超过 130 列;
- `{` 前都有空格，没有 `){`,没有 `{{`;
- 两个新文件没有未使用的 import,import 按 ASCII 排序分组;
- 原生文件新增的 import 都放在 `com.starrocks.connector.*` 的字典序位置。

## 5. 编译风险(没有编译过，实施者第一次 fe-ut 时注意)

- **g4**:`clusterBySpec` 放在 `createTableClauses` 的循环里，与 `bucketSpec`(`CLUSTERED BY`)用的是不同的 token,不会冲突。`replaceTableHeader` 加了 `TEMPORARY?` 和 `(IF NOT EXISTS)?`,与 `CREATE (OR REPLACE)? ... VIEW` 前缀相同，由 ANTLR 自适应预测区分。如果生成器报二义性警告，贴出原文。
- **生成的访问器名**:`header.CREATE()`、`header.IF()`、`header.TEMPORARY()`、`ctx.PURGE()`、`clauses.clusterBySpec()`(在循环里，返回 List)。这些按 ANTLR 的命名规则推出，没有生成过代码核对。
- **`SparkTemporaryTableTest` 用到的 API**:`InsertStmt.getTargetTable()`、`CreateTableStmt.isSetIfNotExists()`、`DropTableStmt.isSetIfExists()`、`ColumnDef.getType()`、`SessionVariable.setSparkVersion/setSparkAnsiEnabled/setEnableDialectDowngrade`,都在源码里找到了。

## 6. 需要决定

每条都写了现在的做法(推荐)和替代做法，请需求负责人拍板。不改的话就按现在的做法提交。

- **Q1 不带 `CREATE OR` 的 `REPLACE TEMP TABLE` 要不要求表已存在**。现在：要求，与 Databricks 的 `REPLACE TABLE` 一致(表不存在时报错);报错文字是原生的 `Temporary table 't' doesn't exist`。替代：表不存在时也直接建。
- **Q2 `DROP TEMP TABLE db.t` 报错**。D1166 只规定了建表时带库名要报错;现在 DROP 也报错，理由是临时表不属于任何库。替代：DROP 时忽略库名。
- **Q3 D1166 以外多拒绝的子句**:`EXTERNAL`、`CLUSTERED BY`、`SKEWED BY`、`ROW FORMAT`、`STORED AS`。临时表是 StarRocks 的会话表，这些子句都没有对应的含义;如果不拒绝，它们会被悄悄忽略。替代：只拒绝 D1166 列出的那几个，其余照永久表的规则处理(永久表也是 unsupported,会降级，这和"不降级"矛盾)。推荐保持拒绝。
- **Q4 `CREATE OR REPLACE TEMP TABLE t AS SELECT ... FROM t`(读自己)会失败**。原因是旧表先删、后执行查询，而分析阶段解析到的是旧表;失败时报错，不会写错数据。Databricks 支持这种写法。修好它需要先建一个影子表再改名，原生临时表没有 rename,超出本批范围。现在的做法：写成已知限制。要不要补进 docs/en,请定(现在没写)。
- **Q5 永久表与临时表同名时的冲突检查**。Databricks 在某些情况下报 `TEMP_TABLE_REPLACE_PERMANENT_NAME_CONFLICT` 之类的错，本批没有实现：同名永久表存在时，CREATE TEMP 照常成功，按 D1171 的解析规则区分两张表。
- **Q6 视图里的引用**。视图保存的是 SQL 文本，展开时按原生方言重新解析，标记就丢了：视图里的 `db.t` 会先找临时表(原生规则)。docs/en 已写明"规则不适用于视图定义"。替代：在视图展开时补打标记，这要再加原生钩子。
- **Q7 报错不用 Databricks 的错误类**。现在报的是 StarRocks 风格的英文消息，消息里带子句名(D1166)。harness 接入 fork 之后，如果要比对错误类，可以把错误类放到消息开头，第 9 批的做法就是这样。
- **Q8 标记影响的不止查询和 DML**。按 D1171 的字面意思，Spark 方言下带库名的 DROP TABLE、TRUNCATE、ANALYZE、SHOW CREATE TABLE、DESCRIBE、ALTER 也都只找永久表。例如本会话有同名临时表时，`drop table db.t` 删的是永久表，而原生方言会删临时表。推荐保持，这和 Databricks 一致。
- **Q9 钩子的门控写在被调方，不在调用点**。5a 的惯例是"调用点用一次字段读取决定钩子跑不跑"。本批的三个钩子都是在钩子内部先做一次 `instanceof` 或枚举比较就返回，这样原生文件才能保持一行。代价是：每次查找和每条 DELETE/UPDATE 多一次静态调用，原生语句在钩子里也只做一次比较。推荐保持。替代：在调用点写成 `if (x.getPos() instanceof ...)`,但这样原生文件要 import Spark 的类型，行也更长。

## 7. 风险与遗留

- **R1** test/sql 的期望值有一部分是推断的，没有在集群上跑过:
  - 第 4.2 轮带库名查询的结果是 100、101、102,依赖两轮之间永久表的数据累积;
  - `order by i` 的 NULL 排在最前，依赖 Spark 方言的 NULLS FIRST;
  - 删表后查询的报错只按表名匹配。
  如果第一次跑和期望不符，先贴出实际结果，由需求负责人判断是期望写错了还是缺陷，不要直接改 R 文件。
- **R2** harness 的语料里如果有 `CREATE TEMP TABLE` 探针，它们原来走的是降级或报错，现在会被翻译执行，结果可能变化。如果新增了不一致，逐条贴出。
- **R3** `Config.enable_experimental_temporary_table=false` 时，Spark 方言报 `The feature is disabled by FE config`(`SemanticException`,不降级)。原生方言在这个配置下的报错不变。这条没有单测，因为单测要改全局配置。
- **R4** `CREATE TABLE x LIKE db.t` 的源表没有打标记(3.3)。会话里有同名临时表时，它会复制临时表的结构。永久表 LIKE 不在 D1171 的范围内，所以没有改，记为遗留。
- **R5** REPLACE 不是原子操作(3.1),文档已写明。

## 8. 实施者清单(第 11 批，构建名 j1fix)

所有命令都在 dev03 上执行，工作树是 `/home/app/workspaces/starrocks/sr-worktrees/port41`,目录是其中的 `$PLAN`(`PLAN=handbook/plans/active/2026-11-12-spark42-alignment/drafts-p2`)。只用固定入口。任何一步和期望不符，就贴出原文并写 STOP。

### 8.1 sync

```bash
./cycle/cycle.sh sync
./cycle/cycle.sh sync --check
# 期望:files 23(fe/fe-core/src/main 10、fe/fe-core/src/test 4、fe/fe-grammar-spark 1、toggle 8),SYNC OK
```

### 8.2 revert(先红)

J1–J8 每项单独撤一次，这样能证明每一项各自都会让测试变红(J 项都在 FE,同一个测试类):

```bash
for j in J1 J2 J3 J4 J5 J6 J7 J8 J9; do ./cycle/cycle.sh revert "SparkTemporaryTableTest" "$j" || break; done
# 期望：每轮都是 RED SparkTemporaryTableTest 和 REVERT OK。失败的用例与第 4 节的表一致，贴出每轮 fe-ut-revert.log 里
#   Tests run 那一行和失败的用例名。J1 一轮几乎全红(testDropTempIsTranslated 和 testNativeDialectIsUnchanged 仍是绿的),这是预期的
```

### 8.3 fe-ut(绿)

```bash
./cycle/cycle.sh fe-ut "SparkTemporaryTableTest,SparkDowngradeTest,SparkStatementDdlTest,SparkVersion42ParserTest,TemporaryTableTest,SparkCommandMiscTest,SparkDialectHooksGateTest,CreateTableTest,LocalMetastoreSimpleOpsEditLogTest" j1-green
# 期望:0 failures、0 errors;SparkTemporaryTableTest 10 例(第 9 节补了 1 例)。某个类名如果不存在(Tests run 0),贴出来，不要自己换类名
```

### 8.4 wide

```bash
./cycle/cycle.sh fe-ut "**/connector/parser/spark/**/*Test,**/sql/analyzer/**/*Test,**/sql/plan/*Test,**/qe/*Test,**/sql/common/*Test,**/catalog/TemporaryTableTest,**/catalog/CreateTableTest,**/server/LocalMetastoreSimpleOpsEditLogTest" j1-wide
# 期望:0 failures、0 errors。和 h2-wide 的基线比，有新增失败就逐条贴出;只有在 h2-wide 里也失败的那些，标成"基线已有"
```

### 8.5 checkstyle

```bash
./cycle/cycle.sh checkstyle
# 期望:rc=0,0 violations
```

### 8.6 构建 j1fix

```bash
./cycle/cycle.sh build j1fix
# 期望：打印三个 sha 前缀;fe-core-4.1.jar 和 fe-grammar-spark-4.1.jar 变了,starrocks_be 与 i1fix 相同(D1173 只改 FE)
```

### 8.7 待部署确认

在 `progress-b11.md` 末尾写"待部署确认 j1fix",并贴出 8.6 的三个 sha。然后等 notes-b11 里出现"同意部署 j1fix"。

### 8.8 deploy

```bash
./cycle/cycle.sh deploy j1fix
./cycle/cycle.sh status
# 期望：集群上 fe-core 和 fe-grammar-spark 的 sha 与 stage/j1fix 一致,be 仍是 i1fix 的;FE 进程启动时间晚于制品。
#   贴出 sha 和 PROC 两行
```

### 8.9 test/sql

```bash
./cycle/cycle.sh sql sql/test_spark_b11_temp_table
./cycle/cycle.sh sql sql/test_spark_b9_agg_pushdown
./cycle/cycle.sh sql sql/test_spark_b9_rounding
./cycle/cycle.sh sql sql/test_spark_ansi_scan_pushdown
./cycle/cycle.sh sql sql/test_spark_split_part
./cycle/cycle.sh sql sql/test_spark_ansi_view_freeze
# 期望：都是 Ran 1,OK。test_spark_b11_temp_table 如果和期望不符，见第 7 节 R1:贴出实际结果，不要改 R 文件
```

后面 5 个是 b9、b10 的回归用例和 view_freeze:b9 两个;b10 用的两个守卫用例 `test_spark_ansi_scan_pushdown`、`test_spark_split_part`;再加 `test_spark_ansi_view_freeze`。

### 8.10 harness 四组

用固定入口 `hpd.sh harness`(四组全量)。期望：和第 10 批(i1fix)的基线相比，新增的不一致为 0。如果语料里有临时表探针，结果有变化时逐条贴出(第 7 节 R2)。

### 8.11 拆分提交(不 push)

1. `[Feature] Support the Databricks temporary tables in the Spark dialect`
   - 内容：本批的 fe 源码 10 个文件、g4、fe 测试 4 个文件、`test/sql/test_spark_b11_temp_table/{T,R}`。
   - 正文:
     - Spark 方言自己翻译 `CREATE TEMP|TEMPORARY TABLE`(列表、`AS query`、`AS VALUES`)、`[CREATE OR] REPLACE TEMP TABLE` 和 `DROP TEMP TABLE`,生成原生的会话临时表语句，不再退回 StarRocks 解析器;
     - Databricks 拒绝的子句和带库名的表名会按名字报错;
     - Spark 语句对临时表执行 DELETE/UPDATE 时报错;
     - 带库名的引用和 Spark 语句展开的视图定义里的引用，永远不解析到临时表;
     - 原生文件里每处只有一行钩子;原生方言的行为不变。
2. `[Doc] Document the temporary tables of the Spark dialect`:只含 `docs/en/sql-reference/Spark_sql_dialect.md`。不要带上工作树里已有的 docs/zh、docs/ja 修改。
3. 审计材料(`toggle-fixes-j.py`、`cycle.sh`、本报告)怎么处理，由需求负责人决定。

## 需求负责人对第 6 节的答复(2026-11-21)
- **Q1、Q2、Q3、Q5、Q8、Q9**:都按现在的做法。理由：这些都符合 D1166/D1171 的本意，也就是和 Databricks 一致、不悄悄忽略。Q8 里 `drop table db.t` 删的是永久表，这和 Databricks 对带库名的解析相同。
- **Q4**:不修，在 docs/en 的已知差异里补一句：`CREATE OR REPLACE TEMP TABLE t AS SELECT ... FROM t` 会报错，Databricks 支持这种写法。
- **Q7**:先按现在的做法;fork 接入 harness 之后再决定错误类。
- **Q6**:人 2026-11-21 定"永不解析到临时表":视图展开时，视图定义里的表引用(带不带库名都算)一律不解析到会话临时表。由审计代理补实现、测试、toggle 分项与 docs/en;Q4 那一句同批补上。

## 9. 补交:Q6 视图定义里的引用(审计代理，2026-11-21)

人定 Q6 为"永不解析到临时表"(见上一节的答复)。本节是补交的实现说明。第 8 节的清单已按本节改过：先红改成 J1–J9,fe-ut 的期望改成 10 例。**sync 仍是 23 个文件**:改动都落在已在同步清单里的文件上，没有新文件。

### 9.1 做法

- **判定依据**:视图保存的是 SQL 文本，展开时重新解析，3.2 的位置标记带不进去。所以改为按"正在展开视图"来判定。
  - `QueryAnalyzer.visitView` 在分析视图定义期间，会把视图记进会话的 `ConnectContext.getViewExpansionPath()`,结束时在 finally 里移除。嵌套视图、子查询各自新建的 QueryAnalyzer 共用这一个集合。
  - 这个集合非空，就说明当前的查找发生在某个视图的定义里。
- **钩子**:`QueryAnalyzer.resolveTable` 原有的那一行钩子从 `skipsTemporaryTable(tableName)` 换成 `skipsTemporaryTableInQuery(tableName, session)`,理由注释同步改了。原生文件仍然只有这一行，没有新增行。
  - 新方法的条件是：带库名(原规则)，或者会话方言是 Spark 且视图展开路径非空(`SparkTemporaryTables.inSparkViewBody`)。
  - `MetaUtils` 不用改：视图只会在查询里展开。
- **覆盖范围**:
  - Spark 会话里的语句展开任何视图都受这条规则约束：原生方言建的视图、Spark 方言建的视图、嵌套视图都算，视图定义里的表名带不带库名都算。
  - 同一条语句中视图以外的引用仍然先找临时表。这一点由用例断言：视图与临时表 join;`IN` 子查询里读视图。
- **原生方言不变**:原生会话展开视图时，不论视图是哪种方言建的，都按原生规则先找临时表。按你的要求"原生语义不变优先",这不是只能在原生代码里统一改的情况，所以没有动原生语义。
- **补充说明**:原生在建视图时就拒绝基于临时表的视图(`ViewAnalyzer`:`View can't base on temporary table`)。所以视图定义里的引用，只有在视图建好之后、会话又建了同名临时表时才会遇到临时表。本节只改变这种遮蔽情况下的解析结果。
- **元数据锁**:`PlannerMetaLocker` 本来只按永久表加锁(`metadataMgr.getTable`)。新规则下，Spark 视图定义里解析出的表正是被锁住的那张，比改动前更一致。

### 9.2 测试与撤改

- **新用例** `SparkTemporaryTableTest.testViewBodyNeverResolvesToATemporaryTable`,循环跑 3.5 和 4.2:
  - `@BeforeAll` 建永久表 `b11_vt (p int)`,再建 4 个视图：原生方言的 `b11_nview`、`b11_nnested`(视图套视图),Spark 方言的 `b11_sview`、`b11_sqview`(定义里带库名)。
  - 用例里建临时表 `b11_vt (t int)`。
  - 断言:Spark 会话里，4 个视图扫描的都是永久表 `b11_vt`;视图以外的 `select * from b11_vt` 输出 `t`;视图与临时表 join、`IN` 子查询都正确;原生会话里 `select p from b11_nview` 和 `b11_sview` 报错，因为原生先解析到临时表，找不到列 p。
- **J9**(新):`skipsTemporaryTableInQuery` 的视图条件换成 `false`。撤掉后，新用例在 Spark 会话里也解析到临时表：要么报 `Column 'p' cannot be resolved`,要么 `scannedByView` 断言失败，所以变红。J5 撤掉 QueryAnalyzer 那一行时同样会让它变红。
- **toggle 和 cycle**:`toggle-fixes-j.py` 的 J5 改为匹配新的钩子行。本机自测：全量 off/on 各两次、J1–J9 逐项 off/on、J5+J9 同时撤再恢复，sha1 都不变，没有 REVERTED 残留。`cycle.sh revert "SparkTemporaryTableTest" J9` 可以单独撤 J9:项名的正则本来就接受 J;帮助文字加了 J9 的例子;`bash -n` 通过。
- **test/sql**:开头用 Spark 方言建 `b11_v_same`(`select p_only from b11_same`)和 `b11_v_qsame`(带 `${db[0]}`)。
  - 两轮里，有同名临时表时两个视图都返回永久表的行。按 Databricks 的语义，视图不会被临时表遮蔽(D1172)。
  - 原生对照段里 `select * from b11_v_same` 报错，因为原生先找临时表;REGEX 只匹配视图名。

### 9.3 docs/en

- **Temporary tables 一节**:原来写"规则不适用于视图定义"，改为"视图定义里的表引用永远不解析到临时表，带不带库名都算，与视图由哪种方言创建无关;默认的 StarRocks 方言保留自己的规则"。
- **已知差异**:补一条：`CREATE OR REPLACE TEMP TABLE t AS SELECT ... FROM t` 会报错，Databricks 支持这种写法;原因是旧表在查询执行之前就被删掉了，建议先复制到另一张临时表。

### 9.4 改动的 sha1(前 12 位)

| 文件 | sha1 |
|---|---|
| `SparkTemporaryTables.java` | `e60b70bdbdf9` |
| `SparkDialectHooks.java` | `3ca5a6ff6a7f` |
| `QueryAnalyzer.java` | `c72e397b4158` |
| `SparkTemporaryTableTest.java` | `b8524fe3de95` |
| `toggle-fixes-j.py` | `82e7bf6174d1` |
| `cycle.sh` | `a4612bb9438c` |
| `docs/en/.../Spark_sql_dialect.md` | `a6caaa6d9152` |
| test/sql T / R | `f66f82454761` / `d7a5ab60d30c` |

第 2 节表里这几个文件的 sha1 以本表为准。

### 9.5 需要决定(Q6 补充)

- **Q6a 用会话方言判定，而不是语句方言**。原因：钩子在 `resolveTable` 里只拿得到会话;语句的方言要穿过 QueryAnalyzer 传进来，原生文件就不止一行了。
  - 代价:Spark 会话里退回原生解析的语句(例如 FROM 里有表函数)，展开视图时也会跳过临时表。
  - 推荐保持：这类语句仍然是 Spark 会话里的用户写的，和 Databricks 的视图语义一致。
  - 替代：只对 Spark 解析的语句生效，但要多改原生行。
- **Q6b 原生会话读 Spark 方言建的视图，仍按原生规则先找临时表**。View 没有记录创建它的方言，要区分就得改原生元数据，所以按"原生语义不变优先"没有改。推荐保持。
- **Q6c Q4 那句已知差异的报错原因是推断的**:旧表先删，再执行 `INSERT ... SELECT` 读已删除的表。报错文字没有实测，所以 test/sql 没有加这条用例。要不要补一条只匹配 REGEX `.*`(只确认会报错)的用例，请定。


### 9.6 补交 2:按 9.5 的答复

需求负责人对 9.5 的答复:Q6a、Q6b 保持现做法,Q6c 要补用例。本次只改了 docs/en 和 test/sql,FE 代码与 toggle 没有改动。sync 仍是 **23** 个文件。

- **Q6a**:docs/en 已知差异新增一条:视图定义的规则看会话。`sql_dialect = spark` 的会话里，退回 StarRocks 解析器的语句，展开视图时同样跳过临时表。
- **Q6b**:docs/en 名字解析一条，把原来的"默认方言保留自己的规则"改得更明确：默认 StarRocks 方言的查询读任何视图(不论视图由哪种方言创建),都按 StarRocks 规则先找临时表。
- **Q6c**:test/sql 的 3.5、4.2 两轮各加一组:
  - 先建 `b11_self`;
  - 再执行 `create or replace temp table b11_self as select a + 1 a from b11_self`,只断言它报错;
  - 最后 `drop ... if exists` 清理。
  - R 文件里的报错文本是推断的：旧表在 INSERT 执行前已被删除，所以写成 `[REGEX].*(doesn't exist|not exist|not found|Unknown table|dropped).*`。
  - 如果实际不报错(例如计划阶段仍能读到已删除表的旧对象),或报错文字不在这几种之内，请贴出实际结果，由需求负责人决定。

| 文件 | sha1 前 12 位 |
|---|---|
| `docs/en/.../Spark_sql_dialect.md` | `64c872675ae6` |
| test/sql T / R | `fcc8c2a4ec1d` / `5b187413d807` |

### 9.7 补交 3:测试类的类型错误(hpdev 编译报错)

**错误与修正**:hpdev 编译报 `SparkTemporaryTableTest.java:[90,42] incompatible types: possible lossy conversion from int to short`。原因是 `Config.default_replication_num` 的类型是 `short`,而第 66 行把 `savedReplicationNum` 声明成了 `int`,恢复时把 int 赋给 short 就报错。已改为 `private static short savedReplicationNum;`。`Config.default_replication_num = 1;` 不用改，因为常量 1 可以隐式收窄为 short。

**只读静态核对(没有编译)**:本批新写和改过的代码，逐处对照了被调用方的签名:

| 范围 | 核对内容 | 结论 |
|---|---|---|
| `SparkTemporaryTables`:`ReplaceTemporaryTableStmt`、`createStmt` 调用 `CreateTemporaryTableStmt` | 16 参构造器的参数顺序与类型(`indexDefs`、`engineName`、`charsetName`、`keysDesc`、`partitionDesc`、`distributionDesc`、`properties`、`extProperties`、`comment`、`rollup`、`orderBy`、`pos`) | 一致 |
| `QualifiedReferencePosition` | `NodePosition(int, int, int, int)` 与 4 个 getter | 一致 |
| `SemanticException` | 所有调用的重载解析：带参数的都落在 `(String, Object...)`,不会误选 `(String, NodePosition)` 或 `(String, Exception)`;单参调用的消息里没有 `%` | 正确 |
| `DropTemporaryTableStmt`、`MetadataMgr.dropTemporaryTable` | 签名一致，都不抛受检异常;`setSessionId(UUID)` 与 `context.getSessionId()` | 一致 |
| `ParsedDialect.SPARK`、`StatementBase.getParsedDialect()`、`Table.isTemporaryTable()` | 存在性 | 存在 |
| `ConnectContext.getViewExpansionPath()` | 返回 `Set<String>` | 一致 |
| `SparkDialect.NAME` | 同包，无需 import | 正确 |
| g4 生成的访问器 | `CREATE()`、`IF()`、`TEMPORARY()`、`EXTERNAL()`、`PURGE()` 返回 TerminalNode;循环里的 `clusterBySpec()`、`bucketSpec()`、`locationSpec()`、`skewSpec()`、`rowFormat()`、`createFileFormat()`、`commentSpec()` 返回 List;带标签的 `options`、`tableProps`、`partitioning` 是字段 | 与用法一致 |
| `SparkStatementBuilder` 的辅助方法 | `pos(ParserRuleContext)`、`unsupported(ParseTree)`、`comment(List)`、`columnDef(CreateOrReplaceTableColTypeContext)`、`identifierParts`、`qualifiedName` | 都存在 |
| `SparkRelationBuilder` | `toTableName(List<String>, NodePosition)`;已 import `NodePosition` | 正确 |
| 原生钩子行 | 变量名与类型:`deleteStatement`/`updateStmt`(StatementBase 的子类)、`table`(Table)、`tableName`(`com.starrocks.catalog.TableName`)、`session`(ConnectContext)、`createTemporaryTableStmt`(CreateTableStmt 的子类);DDLStmtExecutor 的 lambda 里调用的钩子不抛受检异常 | 正确 |
| `SparkTemporaryTableTest` | `getColumnOutputNames`/`getOutputExpression` 返回 List;`getColumnDefs`、`ColumnDef.getName`/`getType`、`isSetIfNotExists`/`isSetIfExists`、`getTargetTable`、`TableName.fromTableRef`;`ExprToSql.toSql(Expr)`、`ViewRelation.getQueryStatement`、`SelectRelation.getRelation`、`TableRelation.getTable`;lambda 里的受检异常走 `Executable` | 正确 |
| 改过的三个旧测试 | 只换了 SQL 字符串、变量名和期望文本 | 没有类型变化 |

除了 `short` 这一处，没有发现其他类型问题。

**sha1 与 sync**:`SparkTemporaryTableTest.java` 的新 sha1 前 12 位是 `17119354eeb3`,以本节为准。sync 仍是 **23** 个文件，因为只改了一个已在同步清单里的文件。toggle 不受影响。

### 9.8 补交 4:test/sql 单 BE 集群的副本数

- **故障**:j1fix 上 T 文件第 24 行(`create temp table b11_t ...`)报 1064 `replication_num=3, default_replication_num=3`。原因是 hpdev 集群只有 1 个 BE,而 Spark 临时表按 D1166 不能带 TBLPROPERTIES,副本数只能取 FE 的 `default_replication_num`。
- **处理方式**:按需求负责人的裁定，只改测试，实现不变。
  - T、R 的第一条语句(在 `set sql_dialect` 之前，原生方言下执行)加上 `ADMIN SET FRONTEND CONFIG ("default_replication_num" = "1");`。
  - 末尾原生对照段的 `drop temporary table b11_same;` 之后，恢复为 `"3"`,再切回 spark。
  - 用例头注释加了两行，说明理由。
- **其他建表语句的核对**:我检查了 T 文件里所有不带属性的建表，它们都走同一个默认值，所以开头这一处配置能覆盖全部，不用逐条加属性。包括:
  - 列表形式:`b11_t`、`b11_same`、`if not exists`;
  - CTAS:`b11_q`、`b11_ok`、`b11_bad`、`b11_self`;
  - AS VALUES:`b11_v`;
  - CREATE OR REPLACE / REPLACE 的列表形式和 AS 形式。
  - 不受影响的：两张永久表本来就带 `replication_num=1`;原生临时表带 `properties('replication_num' = '1')`;视图没有副本;各条禁用子句的语句在翻译阶段就报错，不会建表。
- **已知限制**:如果用例中途失败，后面的恢复语句不会执行，FE 的配置会停在 1。在单 BE 集群上这个值不影响其他用例。如果需要，可以在跑完后手动恢复为 3。
- **改动范围**:FE 代码、toggle、sync 都没有变，sync 仍是 23。
- **新 sha1**:T `5c2895567fb3`,R `b248a5d0ee80`。

### 9.9 补交 5:REPLACE 的查询读被替换的临时表(Q4 缺陷)

**缺陷**:需求负责人在 j1fix(Spark 4.2)上实测：自引用的 `create or replace temp table s2 as select a + 1 a from s2` 不报错，执行后 `count(*)` 为 0,原有数据静默丢失。第 6 节 Q4 写的"失败时报错，不会写错数据"与实测不符，那条推断是错的。

原因：分析阶段，查询里的 `s2` 解析到的是旧表。执行时先删旧表，再按删掉的旧表对象规划 INSERT,读出 0 行，不会报错。

**修法**:只改 Spark 包，原生文件仍是 6 处，每处一行钩子，没有改动。

- **记录查询**:翻译 `[CREATE OR] REPLACE TEMP TABLE t AS query` 时，把 query 记到 `ReplaceTemporaryTableStmt` 上(`attachQuery`)。记下的是 CTAS 分析时用的同一个 QueryStatement 实例。
- **检查位置**:已有的执行钩子 `dropReplacedTable` 在删除旧表之前先调用 `rejectSelfReference`,用 `AstTraverser` 遍历分析过的查询。遍历范围包括子查询、CTE 定义、join、UNION,以及视图体(按 Q6,视图体不会解析到临时表)。只要有任何 TableRelation 解析到的是同名临时表，就抛 `SemanticException`,这时还没有删除任何东西。报错信息是：`CREATE OR REPLACE TEMPORARY TABLE cannot read the temporary table it replaces: t. The query of a REPLACE must not reference the replaced temporary table itself; copy its rows to another temporary table first`。不带 `CREATE OR` 的语句，开头是 `REPLACE TEMPORARY TABLE`。错误类按 Q7 的做法：用 StarRocks 风格的消息。
- **为什么放在删表前，而不在翻译阶段**:需求负责人要求的是"翻译阶段报错"，但翻译阶段还不知道名字会解析到什么。同名 CTE、带库名的引用、视图体都不指向临时表;会话里没有临时表 t 时，`t` 指的是永久表，这是合法语句。只按名字在翻译阶段拒绝，会误伤这些合法语句。CTAS 的分析在原生代码里，没有 Spark 钩子。已有的执行钩子是 REPLACE 第一个有副作用的步骤之前、又能看到分析结果的位置，而且不用改原生代码。抛出的异常在 `createTableCreatedByCTAS` 里没有被捕获，所以不会走到 `dropTableCreatedByCTAS`,旧表不会被动。这个时机写进 9.10 的"需要决定"。
- **判定依据是名字**:Spark 查询能解析到的临时表一定没带库名(D1171),也就在当前库，与被替换的表同库，所以按名字(不区分大小写)判定。

**测试**:新用例 `SparkTemporaryTableTest.testReplaceThatReadsTheReplacedTableIsRejectedBeforeTheDrop`,3.5 和 4.2 两轮都跑。

- 5 种自引用写法逐条断言报错：直接读、`IN` 子查询、CTE 定义、UNION ALL、join。每条报错之后都断言旧表的 id 不变(旧表没被删，数据还在)。
- 对照组：同名 CTE、读另一张表，这两种都照常执行，执行后旧表已被删除。
- 撤改 J10(把检查条件改成 `false`)后，新用例变红：不再抛 SemanticException。
- UT 不能执行 INSERT,所以用例是在分析之后直接调用钩子，按 CTAS 执行时的顺序来;"数据还在"由 test/sql 断言。

**toggle 与 cycle**:`toggle-fixes-j.py` 加了 J10。本机自测：全量 off/on 各两次、J1–J10 逐项 off/on,sha1 都不变，没有 REVERTED 残留。`cycle.sh` 不用改，项名正则 `[EFGHJ][0-9]+` 本来就接受 J10。

**test/sql**:Q6c 那组改了，3.5 和 4.2 两轮都有:

- 先 `create temp table b11_self as select 1 a`;
- `create or replace ... from b11_self` 和 `replace ... where id in (select a from b11_self)` 都期望 `[REGEX].*cannot read the temporary table it replaces: b11_self.*`;
- 最后 `select count(*), max(a) from b11_self` 期望 `1 1`,即原有数据还在。

**副本数配置的恢复**:sql-tester 没有 finally,做不到"失败也一定恢复"。现在把恢复语句提前到最后一张 Spark 临时表之后，放在原生对照段开头、`set sql_dialect = 'starrocks'` 之后执行，原生临时表自带副本数。这样缩短了残留窗口。用例头注释写明：中途失败会把值留在 1,需要手动改回 3。

**docs/en**:已知差异那条改为准确描述：

- 被拒绝的写法：查询(含子查询、CTE 定义、join)读到被替换的临时表;
- 报错文本 `cannot read the temporary table it replaces: t`;
- 拒绝发生在删除任何东西之前，旧表和数据都保持原样;
- Databricks 支持这种写法;
- 同名 CTE、带库名的引用、视图体不受影响。

### 9.10 需要决定(Q4 补充)

- **Q10a 检查时机**:检查放在执行时删表之前(见 9.9),没有放在翻译阶段。影响是：`EXPLAIN` 这条语句不会报错，因为 EXPLAIN 不执行。推荐保持。替代是在 CTAS 的分析里加一行原生钩子，在分析阶段报错，这样 EXPLAIN 也会报错，代价是原生文件多一行。

### 9.11 sha1(前 12 位，以本节为准)

| 文件 | sha1 |
|---|---|
| `SparkTemporaryTables.java` | `b579a2bb8623` |
| `SparkStatementBuilder.java` | `4a5589df054c` |
| `SparkTemporaryTableTest.java` | `2f9daa782fcf` |
| `toggle-fixes-j.py` | `32c03920f405` |
| `docs/en/.../Spark_sql_dialect.md` | `9f43285b545f` |
| test/sql T / R | `04629b360224` / `3cc4696d8a94` |

sync 仍是 **23** 个文件。

### 9.12 补交 6:R 文件按 j1fix2 实测整体比对

需求负责人在 hpdev j1fix2 上把 T 逐条跑了一遍,结果在 `b11/actual-j1fix2-statements.txt`(134 行，其中前 3 行是建库、use 等准备语句)。我用脚本把 R 的 131 条语句与实测逐条对齐，比对了下面几项:

- SQL 文本(`${db[0]}` 换成 b11chk 后，前缀与实测一致);
- 查询结果：按行、按列比对，NULL 按 `None` 计;
- 报错期望：用 R 里的 REGEX 去匹配实测的报错文本;
- 期望不报错的语句：实测确实没有报错。

**不符只有 2 处**,都是同一条语句：两轮里 `drop temporary table if exists b11_t` 之后，再执行一次 `drop temp table b11_t`。R 期望 `doesn't exist`,实测是 `(5502) Unknown table 'b11_t'`。这是 Spark 方言下 DROP TEMP 走原生 DropStmtAnalyzer 时的报错文本，是期望写错了，实现没有问题。已改成 `[REGEX].*(doesn't exist|Unknown table).*`,错误类按 Q7 等 fork 接入后再定。

其余 129 条全部一致，包括:

- 各项禁用子句的报错;
- `CAST_INVALID_INPUT`;
- REPLACE 自引用报 `cannot read the temporary table it replaces`,并且 `count(*), max(a)` = `1 1`;
- `Temporary table 'b11_missing' doesn't exist`;
- 视图和带库名的查询结果;
- 原生对照段。

T 没有改,sha1 仍是 `04629b360224`;R 的新 sha1 是 `3099f9d6d630`。sync 不受影响，仍是 23。
