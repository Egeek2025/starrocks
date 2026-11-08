# Spark SQL 方言：实现交接

- Status: active（Phase 1–6 已完成，待文档确认与 PR）
- Owner: Egeek2025
- Last Updated: 2026-11-07
- 函数对齐设计：[2026-11-09-spark-function-alignment.md](./2026-11-09-spark-function-alignment.md)

## Summary

在 StarRocks FE 中实现 `SET sql_dialect='spark'`，让大部分 Spark SQL 无需修改即可运行。设计文档在分支 `docs/spark-sql-compat-design` 的 `handbook/plans/active/2026-11-05-spark-sql-compat/`（README、02 解析器设计、03 函数适配、04 大小写、05 语义、`handover/implementation-map.md` 任务单及其第 0 节的设计修订）。本分支 `feature/spark-sql-dialect` 基于 fork 的 `main`。

工作按“先写完代码、提交，再逐项测试”的方式进行，在第二阶段写代码途中按要求暂停。**本分支最后一次提交是未完成状态（WIP），没有跑过任何单测。** 暂停后对 WIP 提交 `3f343f87` 补做了一次编译：`mvn -B -o -Dcheckstyle.skip=true -DskipTests -pl fe-core test-compile` 结果为 **BUILD SUCCESS**，主代码和测试代码都编译通过，0 个错误。

## Acceptance Criteria

- 第一阶段单测、第二阶段单测全部通过。
- 现有 Trino 测试和 `ParserTest` 零回归。
- 默认 StarRocks 方言的行为不变。

## 当前进度

| 部分 | 提交 | 状态 |
|---|---|---|
| 第一阶段：方言注册机制 + Spark 语法 + 基本查询 | `455f8ade` | 代码完成；main 和 test 源码用 Maven 编译通过；checkstyle 0 违规；**单测未运行** |
| 第二阶段 B1：查询语法扩展 | WIP 提交 | 代码完成；整体编译通过；单测未运行 |
| 第二阶段 B2：语句、会话、命令 | WIP 提交 | **写到一半时被暂停**，完成程度未核对；整体编译通过 |
| 第二阶段 B3：函数改写 + 表名大小写 | WIP 提交 | **写到一半时被暂停**，完成程度未核对；整体编译通过（中途约 200 个编译错误已在暂停前修好）；测试类未写 |

### 第一阶段（`455f8ade`）内容

- **方言注册机制**：`sql/parser/dialect/` 下有 `SqlDialect`、`SqlDialectRegistry`、`StarRocksDialect`、`DialectDowngradePolicy`。`SqlParser.parse` 按 `sql_dialect` 分派，名字不区分大小写，未知方言按 StarRocks 处理。Trino 的逻辑原样搬到了 `connector/parser/trino/TrinoDialect`。
- **新模块 `fe/fe-grammar-spark`**：
  - 引入 Spark 3.5.10 的 `SqlBaseLexer.g4`/`SqlBaseParser.g4`，改名后生成到 `com.starrocks.sql.parser.spark.gen` 包；保留 Apache 许可，并在 `NOTICE.txt` 登记。
  - 已在 Maven 和 Gradle 两边注册。注意 fork 的 `main` 上 Gradle 构建本来就因缺少 fluss 依赖而失败，所以构建请用 Maven。
- **fe-parser 改动**：
  - 新增 `ParsedDialect` 枚举，并在 `StatementBase` 上加了取值和设置的方法，用来标记语句来自哪种方言。
  - `CollectionElementExpr` 新增 0 起始下标标志。
- **`connector/parser/spark/`**：
  - 解析器：`SparkParser` 先用 SLL 模式解析，失败再用 LL 模式，大小写不敏感；按顶层分号切分多条语句。
  - 语法树转换：`SparkAstBuilder` 通过反射把各条语法规则分派给 `SparkRelationBuilder`、`SparkExprBuilder` 等 builder 类。新增规则只需写在自己的 builder 里，不用改 `SparkAstBuilder`。
  - 不支持的语法抛 `SparkUnsupportedException`，由回退策略交给 StarRocks 解析器处理。
- **分析器改动**：`Analyzer.analyze` 对 Spark 语句开启表别名不区分大小写；`ExpressionAnalyzer` 对数组下标做 0 起始到 1 起始的转换。
- **覆盖的语法**：
  - 查询：SELECT 全套子句、CTE、各类 JOIN（含 LEFT SEMI/ANTI）、集合运算；
  - 表达式：常见表达式和字面量、Spark 类型名的 CAST、窗口函数、子查询、lambda；
  - EXPLAIN。

### 第二阶段（WIP 提交）内容

- **B1 查询语法**，由 agent 报告完成：
  - 文件：`SparkRelationBuilder`、`SparkExprBuilder` 的扩展，新增 `SparkGenerators`；另外对 `TableFunctionRelation` 和 `QueryAnalyzer.visitTableFunction` 做了小改动。
  - 功能：
    - `LATERAL VIEW [OUTER] explode/posexplode/json_tuple/stack`；SELECT 列表里的生成器函数；对 map 做 explode 时在分析阶段按类型展开。
    - 命名窗口；`SORT BY`/`CLUSTER BY`/`DISTRIBUTE BY`。
    - `INTERVAL` 加减运算；`TRY_CAST`。
    - `LIKE ESCAPE`、`LIKE ANY/ALL`。
    - `struct`/`array`/`map` 构造。
    - 列别名列表；`TABLESAMPLE (n ROWS)`；`PIVOT`。
    - `BROADCAST`/`SHUFFLE_HASH` 提示。
  - 测试：`SparkQueryExtTest`。
- **B2 语句与会话**，未完成，已写出的文件：
  - `SparkStatementBuilder`（已在 `SparkAstBuilder` 中注册）、`SparkSetStmt`、`SparkCatalogNames`。
  - `qe/SparkConfMapper`。
  - `SessionVariable` 新增 `spark_*` 变量；改动了 `SetExecutor`、`ConnectContext`、`InsertAnalyzer`、`StatementPlanner`。
  - 让内部 SQL 不被方言接管：一批 `SqlParser.parse` 调用点改成只用 StarRocks 方言，涉及 `ConnectorView`、`HiveView`、`MvUtils`、`SPMPlanner`、`DeleteMgr` 等约 15 个文件。
  - 测试：`SparkStatementDdlTest`、`SparkStatementInsertTest`、`SparkStatementDialectGuardTest`、`SparkCommandSetTest`、`SparkCommandMiscTest`、`SparkStatementTestUtils`。
  - 还有一个新目录 `tools/spark-compat/`。
- **B3 函数与大小写**，未完成，已写出的文件：
  - `function/` 包：`Spark2SRFunctionCallTransformer`、`SparkFunctionCatalog`、`SparkFunctionRewriter`、`JavaDateTimePatternTranslator`、`SparkStringFunctions`、`SparkDateTimeFunctions`、`SparkCollectionFunctions`、`SparkMathAggFunctions`、`SparkRegexSupport`、`SparkExprs`。
  - 大小写：`SparkCaseInsensitiveNames`；`MetadataMgr` 加了不区分大小写的回退查找；`PlannerMetaLocker`、`QueryAnalyzer` 加了规范名回写；`FunctionCallExpr` 有改动。
  - 测试类还没写。

## 接手步骤（建议顺序）

1. **确认编译**（暂停时已通过，接手前再跑一次）：

   ```bash
   cd fe && mvn -B -o -Dcheckstyle.skip=true -DskipTests -pl fe-core test-compile
   ```

   - 去掉 `-o` 第一次会联网下载依赖；如果 Maven 中央仓库返回 429，配置 `~/.m2/settings.xml` 镜像，见下方“构建环境”。
   - 编译通过不代表 B2/B3 功能完整：两者都是写到一半被暂停的，要对照下面第 4 步核对缺了什么。
2. **按顺序跑单测**，每次只跑一个：

   ```bash
   cd fe && mvn -B -o -pl fe-core surefire:test -Dtest=SparkParserTest -DfailIfNoTests=false
   ```

   也可以用仓库根目录的 `./run-fe-ut.sh --test <完整类名>`。顺序：
   1. `SparkParserTest`：不需要集群，最快。
   2. `SparkParserBasicTest`。
   3. `SparkDowngradeTest`。
   4. Trino 回归，必须原样通过：`TrinoDialectDowngradeTest`、`TrinoQueryTest`、`TrinoParserNotSupportTest`、`TrinoFunctionTransformTest`、`TrinoCtasTest`、`TrinoInsertTest`、`TrinoDropTableTest`、`TrinoTPCDSTest`、`TrinoTPCHTest`，以及 `com.starrocks.sql.parser.ParserTest`。
   5. `SparkQueryExtTest`，然后是 B2 的各个测试类。
   6. 补 B3 的测试（`SparkFunction*Test`、`SparkCaseSensitivity*Test`）。
3. **预计容易失败的地方**：测试里断言执行计划文本的写法是 agent 凭经验写的，没有验证过，失败时以实际输出为准修正期望值。agent 点名的有：
   - `REPEAT`（rollup/cube）、`LEFT SEMI/ANTI JOIN`、下标 `c2[1]`、`offset: 5`、窗口 frame 文本、`VARCHAR(65533)`、`days_add`、`limit: 5`、`array_generate`；
   - 别名大小写、`ilike` 改写成 `lower`、`count_if`/`sum_if`；
   - 回退测试里的错误信息文本。
4. **补完 B2/B3**：参照设计文档 02 第 5 节的语句矩阵、05 的会话和 catalog 设计、03 第 1.1 节的 19 个会悄悄算错的函数，以及 `func_mapping.csv`。

## 已知缺口与注意事项

- **第一阶段已知不支持**（其中时间旅行已在 Phase 4 补齐）：
  - `TRANSFORM`、表值函数；
  - `inline`、`UNPIVOT`、`NATURAL JOIN`；
  - `OVER (w ORDER BY ...)`；
  - 按百分比的 `TABLESAMPLE`；
  - 单独出现的 `INTERVAL` 值。
- **表别名的大小写开关**设在 `Analyzer.analyze` 里；回退到 StarRocks 解析器的语句保持原有行为。
- **`SparkParser`** 没有设 token 和表达式子节点个数的上限；并发解析时的 DFA 缓存逻辑仿照 `SqlParser`，没有测过并发。
- **共用文件里混有多个 agent 的改动**（`QueryAnalyzer`、`ExpressionAnalyzer`、`SparkExprBuilder` 等），review 时需要按功能逐块核对。
- **观测性**：沿用已有的 `ProfileManager.SQL_DIALECT`，没有新增指标。
- **L3 BE 函数暂不实施（范围决定，不是遗漏）**：
  - 设计文档中的 P0-11（BE/gensrc 脚手架）、P1-21（BE 首批 `spark_*`）、P1-22（BE 版本门控）、P2-06（BE 第二批）**本阶段不做**。范围约定是：以 StarRocks 现有能力为准，有则兼容，没有则放弃，不为 Spark 专有语义新增 BE 函数。
  - 不做的直接后果（当前已按此实现）：
    - `hash`/`xxhash64` 由 `SparkFunctionCatalog` 显式拒绝（Murmur3 seed 42 / XXH64 seed 42 与 StarRocks 不同）；
    - 非常量日期模式（`date_format`/`to_timestamp`/`unix_timestamp`/`to_date` 等）显式拒绝，常量模式翻译为 MySQL 格式；
    - P2-06 的长尾函数（`skewness`/`kurtosis`/`mode`/`bit_and`/`bit_or`/`bit_xor`/`regr_*`/`nth_value`/`months_between`/`bround`/`rint`/`sha1`/`levenshtein`/`soundex`/`format_number`/`printf`/`mask`/`monotonically_increasing_id` 等）显式拒绝；
    - 已用 FE 改写解决的不需要 L3：`greatest`/`least` → `array_max`/`array_min`，`split` → `regexp_split`（常量 limit 加 `array_slice`），`median`/`bool_and`/`every`/`nanvl` 用现有函数。
  - 后续如出现“函数对齐”专项需求，再按设计文档 P0-11 → P1-21 → P1-22、P2-06 的顺序实施；届时需补 BE UT 与取自 Spark 3.5 实跑结果的 golden。

### 范围分类（2026-11-07）

判定标准只有一条：**是否需要 StarRocks 新增它本来没有的能力**。需要的按“没有则放弃”处理；只用现有能力映射的不属于放弃，只是优先级问题。

| 项目 | 分类 | 说明 |
|---|---|---|
| P2-08 ANSI 溢出/除零 | **已实现** | `SparkConfMapper.applyAnsiSqlMode` 映射到现有 sql_mode 位 |
| P2-08 严格 cast / timestamp 时区 | 暂缓 | 需要 BE `cast_strict` 等行为变更，与 L3 同批 |
| P2-09 输出列名 Phase 2 | **已实现（2026-11-07）** | 在 Spark 语法树上实现 `toPrettySQL` 语义，见 Phase 5；P1-15 实测本来就一致（Spark 也保留用户拼写），无需单独实施 |
| P2-12 MERGE / UPDATE / DELETE | 可做（限定表类型） | SR 已有 `MergeIntoStmt`/`UpdateStmt`/`DeleteStmt`，仅支持 SR 支持的表 |
| P2-03 SHOW PARTITIONS / SHOW FUNCTIONS | 可做 | SR 已有 `ShowPartitionsStmt`/`ShowFunctionsStmt` |
| P3-04 INSERT OVERWRITE DIRECTORY | 可做 | 映射到 SR 已有的 `INSERT INTO FILES()` |
| P3-05 性能回归 + 生产 SQL 回放 | **必做** | 发布前验证，不属于 Spark 专有能力 |
| P3-06 文档 / NOTICE / 观测 | **必做** | NOTICE 已在阶段 A 完成；8 个 `spark_*` 会话变量尚未写入 `docs/en|zh/sql-reference/System_variable.md` |
| P3-01 Spark 4.0 语法 | 不在当前范围 | 当前目标是 Spark 3.5（`spark_version` 默认 `3.5`） |
| P3-02 `from_json` | 待 spike | 可能用现有 JSON/struct 能力实现 |
| P3-02 `xpath*` | 放弃 | 依赖 Hive UDF 桥（新增能力） |
| P3-03 GLOBAL TEMP VIEW | 放弃 | 需要 FE 进程级 registry，SR 无此概念 |
| P2-02 临时视图 / P2-04 临时函数 | 放弃 | 需要会话级 registry |
| `ADD JAR` / `UNPIVOT` | 放弃 | SR 无对应能力 |
| P0-11 / P1-21 / P1-22 / P2-06（BE `spark_*`） | 暂缓 | 已记录，后续“函数对齐”需求再做 |

### 语句级能力表（Phase 1，2026-11-07）

判定标准同上：以 StarRocks 现有能力为边界。下表的 AST 类和语法规则均已在本分支源码中核对；**do** 表示映射到已有 AST/能力，**drop** 表示 StarRocks 没有对应能力、保留显式报错。

| Spark 语句 / 语法规则 | StarRocks AST / 目标 | 结论 | 说明 |
|---|---|---|---|
| MERGE INTO（`mergeIntoTable`） | `MergeIntoStmt` | do（Phase 4 已实现） | 本分支 `MergeIntoAnalyzer` **仅支持 Iceberg V2 表**（不是主键表），其余由分析器报错；`UPDATE SET *`、`WHEN NOT MATCHED BY SOURCE` 显式拒绝 |
| UPDATE（`updateTable`） | `UpdateStmt` | do（Phase 4 已实现，主键表） | 能力边界与 StarRocks UPDATE 相同；目标表别名、限定赋值列显式拒绝 |
| DELETE（`deleteFromTable`） | `DeleteStmt` | do（Phase 4 已实现，主键表） | 能力边界与 StarRocks DELETE 相同；目标表别名显式拒绝 |
| INSERT OVERWRITE [LOCAL] DIRECTORY（`insertOverwriteHiveDir`） | `InsertStmt`（`INSERT INTO FILES(...)` 构造器）+ `TableFunctionTable` | do（有限制） | `InsertStmt(Map<String,String>, QueryStatement, NodePosition)` 与 `path`/`format` 属性已有；但 `INSERT INTO FILES` 是 unload，没有“写入前清空目录”的 overwrite 语义（`StmtExecutor` 对 table function sink 直接置 VISIBLE，忽略 `isOverwrite`），只能按 unload 实现；format 仅 parquet/orc/csv/avro，TEXTFILE/JSON/SerDe 无对应；LOCAL 的“本地文件系统”写法与 BE 分布式写出也不等价 |
| SHOW PARTITIONS（`showPartitions`） | `ShowPartitionsStmt` | do（Phase 1 已实现） | 表名走 `qualifiedName()`（含 `spark_catalog` 映射）；`PARTITION (...)` 在 StarRocks 无对应字段，显式拒绝（StarRocks 只能按结果列 `PartitionName`/`State` 等做 WHERE） |
| SHOW [USER\|SYSTEM\|ALL] FUNCTIONS（`showFunctions`） | `ShowFunctionsStmt` | do（Phase 1 已实现） | USER、无 scope、ALL -> 数据库函数；SYSTEM -> `SHOW BUILTIN FUNCTIONS`；`[catalog.]db` 只支持内部 catalog；Spark regex 只把字面量、`*`、`.` 映射到 LIKE 的 `%`/`?`，其余正则运算符显式拒绝 |
| CREATE [GLOBAL] TEMPORARY VIEW（`createView` 的 TEMPORARY） | 无 | drop | 需要会话/全局 registry，StarRocks 无此概念 |
| CREATE [TEMPORARY] FUNCTION ... USING JAR（`createFunction`） | 无（现有 `CREATE GLOBAL FUNCTION`） | drop | 临时函数需要会话 registry；UDF jar 改用 `CREATE GLOBAL FUNCTION` 注册 |
| ADD JAR / ADD FILE / LIST JAR（`manageResource`） | 无 | drop | 当前实现为 no-op + warning，提示改用 `CREATE GLOBAL FUNCTION` |
| UNPIVOT（`unpivotClause`） | 无 | drop | StarRocks 语法和 AST 都没有 UNPIVOT |
| 时间旅行（`temporalClause`） | `QueryPeriod`（挂在 `TableRelation` 上，StarRocks 规则 `queryPeriod`） | do（Phase 4 已实现），按 catalog 能力 | StarRocks 语法支持 `FOR VERSION AS OF` 与 `FOR TIMESTAMP AS OF`（`SYSTEM_TIME`/`SYSTEM_VERSION` 也可解析）；VERSION -> `PeriodType.VERSION`（Iceberg snapshot id/ref，Paimon），TIMESTAMP -> `PeriodType.TIMESTAMP`（Iceberg 时间戳等）。只有 `Table.isTemporal()` 的表（Iceberg/Paimon/MySQL）能通过分析，native 表报 `Unsupported table type for temporal clauses`。`QueryPeriodResolver` 只接受常量，因此非常量 `TIMESTAMP AS OF` 在解析期显式拒绝 |

注意：StarRocks DML 语法里的 `writeBranch`（`FOR VERSION AS OF identifier`）表示写分支，与读时间旅行的 `queryPeriod` 是两套语法，不要混用；`queryPeriod` 只有 `AS OF` 形式会构造 AST，`BETWEEN`/`FROM...TO`/`ALL` 在 `AstBuilder.visitQueryPeriod` 中返回 null。

### 函数语义对账（Phase 2，2026-11-07）

完整报告见 [`2026-11-05-spark-sql-function-reconciliation.md`](./2026-11-05-spark-sql-function-reconciliation.md)。B 类 95 项全部有结论：61 项由适配规则处理（其中本阶段新增 9 项）、13 项显式拒绝、10 项接受并固定测试、11 项运算符/cast/符号排除。

- 新增解析期改写（仅 Spark 方言）：带 seed 的 `rand`/`random` 拒绝；多参数 `count`；`array_contains`/`array_position` 的 NULL 语义；`split_part`；`lpad`/`rpad`；`to_binary` 格式映射。
- 新增显式拒绝：`initcap`、`arrays_overlap`、`arrays_zip`、`get_json_object`，理由均为 Spark 3.5.2 实跑与 StarRocks 实现的实测差异。
- 接受并固定：`hex`、`sum`、`array_intersect`、`last_day`、`weekofyear`、`version`、`current_timestamp`、`extract`、`like`、`percentile_cont`/`percentile_disc`。
- `tools/spark-compat/gen_function_catalog.py` 增加 `ACCEPTED_FALLTHROUGH` 守卫：B 类函数既无适配规则、也不在 `EXTRA`/允许列表时，生成在写出前失败。

### 文档（Phase 3，2026-11-07）

- 8 个 `spark_*` 会话变量已写入 `docs/en|zh|ja/sql-reference/System_variable.md`，`sql_dialect` 条目补上 `spark` 取值。
- 新增三语 `docs/en|zh|ja/sql-reference/Spark_sql_dialect.md`：支持范围、显式拒绝、可接受语义差异、BE `spark_*` 未实现。
- `spark_partition_overwrite_mode` 和 `spark_unsupported_behavior` 目前只记录/预留，未真正参与执行；文档按实际行为描述，避免误导。

### 语句补完（Phase 4，2026-11-07）

- `UPDATE` / `DELETE` / `MERGE INTO`：`SparkStatementBuilder` 新增三个 visitor，测试 `SparkStatementDmlTest`（17 例）。`MERGE` 支持 `WHEN MATCHED THEN UPDATE SET 列赋值 / DELETE`、`WHEN NOT MATCHED THEN INSERT * / INSERT (列) VALUES (...)`，`WHEN` 子句顺序原样保留。
- 显式拒绝（均有测试固定）：`WHEN MATCHED THEN UPDATE SET *`、`WHEN NOT MATCHED BY SOURCE`、UPDATE/DELETE 的目标表别名与列别名、带表限定符的赋值列和 MERGE 插入列、没有别名的 `USING (query)`。
- 时间旅行：新增 `SparkTemporalClause`，`SparkRelationBuilder.visitTableName` 不再无条件拒绝，改为挂 `QueryPeriod`；测试 `SparkTemporalClauseTest`（13 例）。`[FOR] VERSION AS OF`（整数快照 id 或字符串 tag/branch）→ `PeriodType.VERSION`，`[FOR] TIMESTAMP AS OF`（常量）→ `PeriodType.TIMESTAMP`；非常量时间戳和超出 BIGINT 的版本号在解析期拒绝。
- **实测纠正**：本分支 `MergeIntoAnalyzer` 只支持 Iceberg V2（`MERGE INTO is only supported for Iceberg tables`），不是早先写的"主键表"。UPDATE/DELETE 仍以主键表验证。

### 输出列名（Phase 5，2026-11-07）

实测方法：同一批 50 条 SELECT，在本机 Spark 3.5.2（`/opt/cluster/spark/oss-3.5.2`，local + in-memory catalog）上取 `df.columns`，在同一分支的 FE 上取 `ExecPlan.getColNames()`。改动前 **24 条一致、26 条不一致**。

差异的根因是命名来源不同：StarRocks 从**翻译后的** StarRocks AST 打印，Spark 的 `AstBuilder.toPrettySQL` 从**翻译前的 Spark 表达式树**打印。因此 CAST 会带上 StarRocks 类型名、`substr` 会变成 `substring`、`array(1,2)` 会变成 `[1, 2]`、常量折叠后的 `to_date` 会退化成字面量。

实现：

- 新增 `SparkOutputNaming`，直接在 Spark 语法树上复刻 `toPrettySQL`：列引用去限定符、CAST 仅在子节点是列引用时去壳、字符串常量去引号、`count(*)` → `count(1)`、`||` → `concat(...)`、`BETWEEN` 脱糖、`IF` 大写、CASE/窗口/函数名大小写等。无法忠实渲染的构造返回 `null`，并整体包在 try/catch 里——命名永不导致解析失败。
- `SelectListItem` 增加可空 `outputName`（新构造器 + getter，无 setter）；`SparkRelationBuilder.buildSelectItem` 只在无别名且非 `*` 时设置；`SelectAnalyzer` 仅在 `alias == null && outputName != null` 时使用。其他方言 `outputName` 恒为 `null`，行为不变。
- `SparkOutputColumnNameTest`：13 个用例 / 205 条断言，期望值全部取自 Spark 3.5.2 实跑；含 CTAS 列名、别名与 `*` 不受影响、以及默认方言仍产出旧名的回归断言。

实测边界（值得记住）：Spark 的 CAST 命名规则是**只去掉"子节点为列引用"的 CAST**，`cast(tc + 1 as string)` 仍叫 `CAST((tc + 1) AS STRING)`，`cast(tc as bigint) + 1` 叫 `(CAST(tc AS BIGINT) + 1)`。这一点已用 Spark 复测确认。

### 验证（Phase 6，2026-11-07）

| 项 | 结果 |
|---|---|
| Spark 语法 ATN 常驻堆 | **1.59 MB**（lexer 0.68 MB + parser 0.91 MB；lexer 3576 状态 / 50 决策，parser 3716 状态 / 477 决策）。在独立 JVM 中测量，见 `SparkParserMemoryTest`；原计划的"懒加载/上限"不需要 |
| 解析吞吐 | 同一批 8 条 SQL：Spark 方言 **2122 条/s**，默认方言 **2231 条/s**，比值 **0.95**（`SparkParserThroughputTest`） |
| 生产 SQL 回放 | `SparkSqlReplay` 工具 + `SparkSqlReplayTest`；把每条语句归入 TRANSLATED / DOWNGRADED / REJECTED / ERROR 并打印占比，一行一条语句 |
| 统一回归 | `-Dtest="Spark*Test,Trino*Test,ParserTest"`：**541 个用例，0 失败 / 0 错误 / 0 跳过**，`BUILD SUCCESS`；`checkstyle:check` 0 违规。Trino 12 个类、Spark 19 个类、`ParserTest` 67 例全部通过，默认方言无回归 |
| AST/分析器回归 | `SelectListItemTest, CTASAnalyzer*, DeleteAnalyzerTest, UpdateAnalyzerIcebergTest, MergeIntoAnalyzerIcebergTest, CreateTableAnalyzerTest, ExpressionAnalyzerTest, AnalyzeSelectAllColumnExcludeTest`：**148 个用例，0 失败**（覆盖 `SelectListItem.outputName` 改动和 DML 映射的分析路径） |
| 语料回放（StarRocks 自带） | 对 `test/sql` 的 122 个文件回放：解析出 **734 条语句，translated 0 / downgraded 734**；另有 **96 个文件两个解析器都无法解析**（未逐项核对原因，注：这些文件在 StarRocks 集成测试中本身可执行，差异可能来自按整文件一次性解析与测试框架逐条执行的区别）。结论：Spark 方言不会"接管"StarRocks 自带 SQL，没有静默语义漂移风险。但这不是 Spark 覆盖率指标——真实覆盖率需要用户的 Spark SQL 语料 |

## 构建环境（本次在云端沙箱中使用的做法）

- **thrift 编译器**：FE 需要 0.24.0 版本。本次从 `https://dlcdn.apache.org/thrift/0.24.0/thrift-0.24.0.tar.gz` 下载源码，用 `cmake -DBUILD_LIBRARIES=OFF` 只编译了编译器，放在 `/usr/local/bin/thrift`。
- **Maven 中央仓库限流（429）**：`~/.m2/settings.xml` 加镜像 `https://maven-central.storage-download.googleapis.com/maven2/`（mirrorOf central）。
- **Gradle**：fork 的 `main` 缺少 fluss 依赖，Gradle 构建不可用，请使用 Maven。

  ```bash
  cd fe && mvn -B -DskipTests -Dcheckstyle.skip=true -pl fe-core -am install
  ```

  完整编译约 4.5 分钟。
- **Spark 语法来源**：`apache/spark` 仓库的 `branch-3.5`，路径 `sql/api/src/main/antlr4/org/apache/spark/sql/catalyst/parser/`。

## Decision Log

- 2026-11-05: 采用“引入 Spark 语法 + 语法树转换 + 失败时退回 StarRocks 解析器”（设计方案 A），Spark 语法放在独立模块 `fe-grammar-spark`（实施地图 D1）。
- 2026-11-05: 按用户要求改为“先写完代码、提交，再逐项测试”；第二阶段写代码途中按要求暂停，未完成的状态以 WIP 提交保存。
- 2026-11-07: L3 BE `spark_*` 函数（P0-11/P1-21/P1-22/P2-06）暂不实施，记录为后续“函数对齐”需求再做。理由：StarRocks 有则兼容、没有则放弃，不为 Spark 专有能力新增 BE 函数；当前以显式报错代替静默差异，FE 能等价改写的不受影响。
- 2026-11-07: Phase 1–3 完成。语句侧映射 `SHOW PARTITIONS` 与 `SHOW FUNCTIONS`；函数侧 B 类对账闭环，新增 9 条改写、4 条拒绝并固定 10 条可接受差异；文档三语补齐。`INSERT OVERWRITE DIRECTORY` 经核查不具备覆盖语义，不做映射，保留显式拒绝。全量回归 457 个用例通过（Spark 13 个测试类 + Trino 12 个 + `ParserTest`），checkstyle 0 违规。
- 2026-11-07: Phase 4–6 完成。
  - 语句：`UPDATE`/`DELETE`/`MERGE INTO` 映射到既有 AST；`MERGE` 仅 Iceberg V2（分析器限制），`UPDATE SET *`、`NOT MATCHED BY SOURCE`、目标表别名等显式拒绝。
  - 时间旅行映射到 `QueryPeriod`，常量语义边界在解析期拒绝。
  - 输出列名改为在 Spark 语法树上复刻 `toPrettySQL`，不依赖翻译后的 AST；`SelectListItem.outputName` 是唯一新增字段，对方言外路径恒为 null。
  - Phase 6 实测：ATN 常驻堆 1.59 MB、解析吞吐 0.95 倍、回放工具就绪；统一回归 541 个用例全绿。
  - 计划中"MERGE 支持主键表"的说法被实测纠正为"Iceberg V2"。
- 2026-11-09: 新增函数对齐设计 [`2026-11-09-spark-function-alignment.md`](./2026-11-09-spark-function-alignment.md)（131 热点逐函数结论、处置规则、FE/BE 分层、Batch 1/2 计划）。
- 2026-11-09: **推翻 11-05 的"不改变 cast 行为"**。依据：`cast` 是 top 20（837k 次），Spark 对小数串截断（`'1.5'→1`）而 StarRocks 返回 NULL，属于静默差异。新口径：Batch 1 对**常量字面量**按 Spark 语义折叠（按 `spark_ansi_enabled` 分支）；Batch 2 新增独立命名的 BE 函数 `spark_string_to_int`/`spark_string_to_bigint` 覆盖列数据。列数据在 Batch 2 之前仍按"已记录残留"处理。
- 2026-11-09: **推翻 11-05 的"不为 Spark 专有语义新增 BE 函数"**。依据：有些差异只存在于值表示层（`collect_*` 丢 NULL、NaN/Infinity、紧凑 JSON、严格字符串→整数），FE 无法精确表达。新口径：Batch 2 允许新增**独立命名、不与现有函数同名**的 BE 函数（`spark_*`，fn_id 段 `410000–419999`），由 FE 改写为显式调用，**随视图/物化视图定义持久化**；不采用"按会话门控"（`get_sql_dialect()` 不随对象持久化）。默认方言行为零变化。`gl_date_delta` 等 6 个与 Java UDF 同名的内置是既存例外，不再扩大。
- 2026-11-09: **推翻 11-05 对 `get_json_object` 的拒绝**。依据：调用量 162,458（第 21），整体拒绝会让大量热点 SQL 无法运行；差异仅在嵌套对象/数组的 JSON 文本序列化（`{"b":1}` vs `{"b": 1}`）。新口径：与 `json_tuple` 统一为"放行并记录差异"，Batch 2 可选补紧凑输出；须从 `SparkFunctionCatalog` 移除该拒绝并补测试。
- 2026-11-09: `collect_list`/`collect_set` 改为两阶段：Batch 1 用 FE 过渡改写 `coalesce(array_remove(array_agg(x), NULL), [])`（distinct 用 `array_agg_distinct`，FILTER 用 `array_remove(array_agg(CASE WHEN cond THEN x END), NULL)`）；Batch 2 切换到 `spark_collect_list`/`spark_collect_set`（一次遍历、丢 NULL、空输入 `[]`）。不修改 `array_agg_if` 的现有语义。
- 2026-11-09: `named_struct` 重名字段由"去重保留第一个"改为**方言下显式拒绝**（实测 Spark 允许创建但按名访问报 `AMBIGUOUS_REFERENCE_TO_FIELDS`）。
