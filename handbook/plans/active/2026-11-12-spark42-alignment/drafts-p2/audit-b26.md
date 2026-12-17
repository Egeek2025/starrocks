# 第 26 批审计：分页准确性、不降级的端到端测试、参数文档

审计代理 2026-12-17 写。施工说明 `batch26-paging-downgrade-vars.md`。树 `sr-worktrees/port41`,分支 `feature/spark-sql-dialect-4.1`,
基线 HEAD `5713092a0d3`。没有编译，没有提交，没有碰 hpdev,没有 push;日文文档未动;根目录未跟踪的 `BE/`、`partitioned_db/` 未动。

证据来源:
- 集群 200.100.152.126:9030(当前部署 b24fix2,1 FE + 1 BE、128 核)。只在临时库 `b26tmp`、`b26tmp2`、`b26tmp3`、`b26tmp4` 建表，
  用完全部 `drop database ... force`,`show databases like 'b26%'` 为空。另只读查询了 `spark_diff.diff_t`(harness 已有表)。
- 本机 Spark 3.5.2(JDK 17)与 4.2.0(JDK 21)`spark-sql --master local[2] -S -f`,加
  `--conf spark.driver.host=127.0.0.1 --conf spark.driver.bindAddress=127.0.0.1`,两版串行，每条 `timeout 600`;数据是本地 parquet 表
  (`create table ... using parquet as select ... from range(...)`)。没有用 run.py。
- 探针脚本与输出在会话 scratchpad,不入库(要点见附录 A)。
- 标 **[实测]** 是跑出来的,**[代码]** 是读代码,**未实测** 是依赖本批新代码、本机测不了的期望。

## 1 分页准确性

### 1.1 结论

1. **分页结果准确** [实测]。60000 行、16 桶、3 次导入的表上，原生、Spark 3.5 legacy、Spark 4.2 ANSI 三种方言，在默认并行度、
   `pipeline_dop=1`、`pipeline_dop=16`、`parallel_fragment_exec_instance_num=4 + pipeline_dop=4` 四种设置下，8 种全序键
   (含 `NULLS FIRST/LAST`、`DESC`、字符串键、DOUBLE 键、三列组合)按每页 1000 与 4999 行逐页取完，拼接结果与不分页的完整有序结果
   **逐行相同**(218 组，0 失败);每页 7 行在开头、中间、末尾各 10 页也相同。只有 `pipeline_dop=16` 的 4.2 ANSI 一轮因脚本超时
   跑了 8 种键中的 7 种(全部相同)。计划确认走的是多段归并:每个实例 `TOP-N limit = offset + limit`,`MERGING-EXCHANGE` 归并并跳过
   offset(附录 A.2)。
2. SQL 层的拼接核对(9 页 × 7000 行、5 页 × 13000 行的 UNION ALL 与 `row_number()` 对照，检查每行落在正确的页)两种方言、两种并行度
   都是 `60000 60000 0` [实测]。
3. 边界与子查询 29 条(m=0、中间、m=行数、m>行数、`LIMIT 0`、只有 `OFFSET`、`LIMIT ALL`、大 OFFSET、OFFSET 后 JOIN、UNION ALL、
   GROUP BY、DISTINCT、窗口、CTE、嵌套)SR 两种 Spark 方言与 Spark 3.5.2、4.2.0 结果**全部相同**;Spark 两版输出逐字相同 [实测]。
4. **不准确的地方不在分页本身，而在 Spark 方言对 LIMIT/OFFSET 值的检查**(第 1.4 节):`LIMIT -1` 返回全部行(Spark 报错),
   `OFFSET -1` 报 `Unknown error`,超过 int 的值和 `limit + offset > 2147483647` 照常执行。定性：**FE 解析(Spark 方言专属)**,
   不是 FE 计划或 BE 执行。本批已在 Spark 方言里修(Y1、Y2),原生代码未改。

### 1.2 Spark 两版本实测(t:60000 行，k 每 101 行为 NULL,997 个取值)

| # | 查询 | Spark 3.5.2 = 4.2.0 | SR 现状(两种 Spark 方言) |
|---|---|---|---|
| P01 | `order by k nulls first, id limit 5 offset 0` | 101 202 303 404 505 | 同 |
| P02 | 同上 `offset 30000` | 35586 36583 37580 38577 39574 | 同 |
| P03/P04 | `offset 60000` / `offset 60005` | 0 行 / 0 行 | 同 |
| P05 | `limit 5 offset 59997` | 57861 58858 59855 | 同 |
| P06/P07 | `limit 0` / `limit 0 offset 5` | 0 行 | 同 |
| P08 | 只有 `offset 59996` | 56864 57861 58858 59855 | 同 |
| P10 | `limit all offset 59997` | 57861 58858 59855 | 同 |
| P11 | `limit 3 offset 2 + 3` | 6 7 8 | **报 not supported: OFFSET with a non-literal value**(已知差异，第 1.5 节) |
| P12 | 子查询 `limit 100 offset 59950` 聚合 | 50 59951 60000 | 同 |
| P13 | 无序子查询 `offset 59990` 计数 | 10 | 同 |
| P14 | OFFSET 后 JOIN | 13 26 / 16 32 | 同 |
| P15/P16 | UNION ALL 后分页 / 分页后 UNION ALL | 59992 59991 10 9 8 / 3 4 5 59998 59999 | 同 |
| P17/P18 | GROUP BY / DISTINCT 后分页 | 994 61, 995 60, 996 60 / 10 11 12 | 同 |
| P19/P20 | 窗口后分页(全局 row_number、分区 sum) | 见 T 注释 | 同 |
| P21–P23 | `nulls last`、`desc` 默认 NULLS LAST、`asc` 默认 NULLS FIRST | 见 T 注释 | 同 |
| P24–P28 | CTE、嵌套 offset/limit、HAVING、9 页 UNION ALL 覆盖 | 见 T 注释 | 同 |
| E01 | `limit 10, 5` | PARSE_SYNTAX_ERROR at ',' | 同 |
| E02 | `offset 5 limit 10` | PARSE_SYNTAX_ERROR at 'limit' | 同 |
| E03 | `limit 5 offset -1` | INVALID_LIMIT_LIKE_EXPRESSION.IS_NEGATIVE | **Unknown error** |
| E04 | `limit -1` | INVALID_LIMIT_LIKE_EXPRESSION.IS_NEGATIVE | **返回全部 60000 行** |
| E05 | `limit 2147483648` | INVALID_LIMIT_LIKE_EXPRESSION.DATA_TYPE "BIGINT" | **返回全部行** |
| E06 | `limit 1 offset 2147483648` | 同上(offset) | **返回 0 行** |
| P09 | `limit 2147483647 offset 59995` | SUM_OF_LIMIT_AND_OFFSET_EXCEEDS_MAX_INT | **返回 5 行** |
| E07–E10 | `offset id`、`limit null`、`offset '2'`、`offset 1.5` | IS_UNFOLDABLE / DATA_TYPE VOID / STRING / DECIMAL(2,1) | not supported: ... non-literal value(报错对报错，类不同) |
| L1–L3 | `limit 1L` / `1Y` / `1S` | DATA_TYPE "BIGINT" / "TINYINT" / "SMALLINT" | 现状照常执行 |

原生方言对照:`limit 30000, 3` 与 `limit 3 offset 30000` 都是 35586 36583 37580;原生不支持只有 OFFSET、`LIMIT ALL`、
派生表无别名等写法(语法错误),与本批无关。

### 1.3 修法(Spark 方言专属，已改)

`SparkRelationBuilder#buildLimit` 的 LIMIT、OFFSET 改走新方法 `limitLikeValue`(TABLESAMPLE 仍用 `constantLong`):
- 整数字面量但不是 INT(BIGINT/SMALLINT/TINYINT)→ `[INVALID_LIMIT_LIKE_EXPRESSION.DATA_TYPE] The limit like expression "<值>" is
  invalid. The limit|offset expression must be integer type, but got "<类型>".`(Y1)
- 负数 → `[INVALID_LIMIT_LIKE_EXPRESSION.IS_NEGATIVE] ... must be equal to or greater than 0, but got <值>.`(Y1)
- LIMIT 与 OFFSET 都写了且和大于 2147483647 → `[SUM_OF_LIMIT_AND_OFFSET_EXCEEDS_MAX_INT] ... but found limit = <l>, offset = <o>.`(Y2)
- 文本与 Spark 相同，不带 4.2 的 `SQLSTATE: 42K0E` 和位置(与其他 Spark 错误一致);抛 `SemanticException`(带位置),
  它不经过降级(`SparkDialect.parse` 只对 `SparkUnsupportedException | ParsingException` 降级)。
- 非整数字面量与表达式维持原来的 not supported(报错对报错)。
- 影响面：只有 Spark 方言解析的语句;已有视图若存了 `limit -1` 这类文本，读视图时会报错(检索 test/sql、harness 探针、FE 测试无此写法)。

撤改项(`plan-audit/toggle-fixes-y.py`,本机 off→on 往返后文件 sha256 不变):
- Y1:`limitLikeValue` 的类型与负数检查。红:`SparkOffsetTest#testNegativeLimitOrOffsetIsRejected`、
  `#testLimitOrOffsetOfAnotherIntegerTypeIsRejected`、`SparkDowngradeScopeTest#testOtherTriggersOfTheReproductionAreNotDowngraded`。
- Y2:和的检查。红:`SparkOffsetTest#testLimitAndOffsetMustNotSumAboveTheLargestInt`。

### 1.4 已知差异(未改)

- `OFFSET 2 + 3` 等可折叠的常量表达式:Spark 折叠后执行，方言报 not supported。报错不算错，改法是 LIMIT/OFFSET 先做常量折叠，
  收益小，建议不做(第 7 节)。
- E07–E10 报错类不同(Spark 是 INVALID_LIMIT_LIKE_EXPRESSION.*,方言是 not supported)。harness 探针未收这几条。

### 1.5 固化

- `test/sql/test_spark_b26_paging/T`:60000 行 16 桶 3 次导入;Spark 3.5 legacy 默认并行度一轮、Spark 4.2 ANSI
  `parallel_fragment_exec_instance_num=4`、`pipeline_dop=8` 一轮;每轮两条 SQL 层拼接核对 + 22 条边界与子查询 + 7 条报错 + 1 条已知差异，另有
  原生对照 2 条与行数核对 1 条。T 去掉注释后整段在集群(临时库 `b26tmp4`)上跑过，除 Y1/Y2 的 4 条(现状返回行或 Unknown error,注释写的是修复后的
  错误类，**未实测**)外，每条结果与注释一致 [实测]。R 没有写，由实施者在 b26fix 上 `sql-record` 生成。
- `tools/spark-compat/diff/probes/b26_paging.sql`:27 条，用 `diff_t`(id 1..1028 唯一)全序键。前 20 条已在集群上用两种 Spark 方言跑过，
  3.5 与 4.2 只有 `b26_join_after` 的行序不同(无外层 ORDER BY,harness 按多重集比较，不影响)[实测];Spark 侧由 harness 跑，**未实测**。
  后 7 条报错探针中 4 条依赖 Y1/Y2,**未实测**。

## 2 不降级的端到端测试与 FE 单测缺口

### 2.1 FE 单测覆盖核对(对照 onedata `.scratch/sr-dialect-downgrade/README.md` 的触发写法)

| 触发写法 | 已有 FE 单测 | 本批 |
|---|---|---|
| `limit 0, 10`(查询、INSERT、INSERT OVERWRITE、CTAS、视图、EXPLAIN) | `SparkDowngradeScopeTest` 多处 | e2e |
| `/*+ SET_VAR(...) */`(SELECT) | `testQueriesAreNotDowngraded` | e2e |
| `/*+ SET_VAR(...) */`(INSERT 之后) | **无** | 补 FE + e2e |
| `join [broadcast]`、数组字面量 `[..][1]`、WITH 里的数组字面量 | 有 | e2e |
| `'a'\|\|'b'`、`length('中文')`、`split(..)[1]`、`5/2` 带触发 | 有(只断言不降级) | e2e 断言不触发时的 Spark 值 2 y ab 2.5、触发时报错 |
| Trino 分页 `offset m limit n` | **无** | 补 FE + e2e |
| 两个解析器都读不了 | 有 | e2e |
| 多语句整批 | 有 | e2e 不做(sql-tester 按行发送，多语句写法不稳) |
| CTAS `properties`、StarRocks DDL 带提示、`SET x = 60 * 10`、`SET @v = 'a'\|\|'b'` | 有 | e2e |
| 只读变量、`SET` 字面量、`SHOW` 仍降级;开关关闭后 SHOW 报错 | 有 | e2e |
| Spark 构建器自身的检查错误(如新的 LIMIT 检查)不进入降级 | **无** | 补 FE(依赖 Y1) |
| `any_value`、`first`、`timestampadd`、`FROM ... SELECT` | 现在是 Spark 方言 not supported,不属于降级 | 不加 |

补的 FE 单测:`SparkDowngradeScopeTest#testOtherTriggersOfTheReproductionAreNotDowngraded`(3 条断言)。其中 `offset 3 limit 1`、
INSERT 后的 hint 两条覆盖既有实现，本批不撤改(撤 `SparkDowngradeScope` 的整套规则不在本批范围);`limit -1` 一条随 Y1 变红。

### 2.2 集群与 Spark 实测

`test/sql/test_spark_b26_no_downgrade/T` 的全部语句在集群临时库 `b26tmp3` 上按顺序跑过(默认 `enable_dialect_downgrade=true`),
结果与 T 注释一致 [实测]:不触发时 `2 y ab 2.5`、分页按字符得 `1 2`;17 条查询、写入、CTAS、视图、EXPLAIN 都报 PARSE_SYNTAX_ERROR
(位置与 Spark 相同),写入后仍 `5 15`,`show tables like 'c26%'`/`'v26%'` 为空;StarRocks 建表、`SET query_timeout = 60 * 10`、
`SET @v26 = 'a' || 'b'` 报错带 `SET sql_dialect = 'starrocks'` 提示;`SET @v26 = 'ab'`、`select @v26`、`select @@sql_dialect`、
`SET query_timeout = 600`、`SHOW VARIABLES` 可执行;`select @v26 || 'c'` 报错;开关关闭后 `SHOW VARIABLES LIKE` 报
`missing 'FUNCTIONS'`,打开后恢复。
Spark 3.5.2/4.2.0 对同样文本的错误类与位置 [实测]:SET_VAR hint 在 '='(SELECT)和 '/*+'(INSERT 后)、`properties`、`limit 0, 10`
的 ','、`select @v26` 的 '@'、数组字面量的 '[' 都是 PARSE_SYNTAX_ERROR;`select length('中文'), split('x,y,z', ',')[1], 'a' || 'b', 5 / 2`
为 `2 y ab 2.5`;`/*+ NO_SUCH_HINT(x) */` 只打警告。

`/*+ SET_VAR */` 的处理按现状写期望:Spark 方言不认 SET_VAR,与 Spark 一样报语法错误;要用 StarRocks hint 请切回 StarRocks 方言。

## 3 参数清单与文档

### 3.1 范围

起点：Spark 方言首次引入的提交 `8e23871f0f5`([Feature] Port the Spark SQL dialect to the 4.1 line,2026-11-07)。`git diff 8e23871f0f5^ HEAD`:
- `SessionVariable.java` 新增 12 个:`spark_version`、`spark_ansi_enabled`、`spark_time_parser_policy`、`spark_case_sensitive`、
  `spark_legacy_size_of_null`、`spark_allow_auto_generated_alias_for_view`、`spark_default_catalog`、`spark_partition_overwrite_mode`、
  `spark_strict_conf`、`spark_unsupported_behavior`,另两个(`enable_cbo_warehouse_exec_nodes`、`enable_exchange_sink_buffer_flush`)
  来自上游回合(`74efc6dfb0f`、`ae289c5797c`),与方言无关。
- 语义改变的已有变量 2 个:`sql_dialect`(新增取值 `spark`)、`enable_dialect_downgrade`(Spark 方言下只对管理语句与只读变量查询降级)。
- `Config.java` 新增 8 个、BE `config.h` 新增 11 个，全部来自上游回合(`8e315616211`、`774512410df` 等),与方言无关。**没有方言专属的
  FE/BE 配置项。**
- `SET key=value` 的 Spark 键映射(`qe/SparkConfMapper.java`):8 个键映射到上面的变量或 `time_zone`,另有
  `spark.sql.autoBroadcastJoinThreshold`、`spark.sql.parser.escapedStringLiterals` 的专门处理与"忽略"名单。

共 12 项写进文档(10 个 `spark_*` + `sql_dialect` + `enable_dialect_downgrade`),另列 Spark 键 4 类。

### 3.2 实测(集群现状)

`show variables like 'spark%'` 的默认值与代码一致。`SET spark_version = '5.0'` 报 `spark_version must be one of 3.5, 4.2`;
`spark.sql.legacy.sizeOfNull=false` 后 `size(null)` 从 -1 变 NULL;未知键默认忽略，`spark_strict_conf=true` 后报错;
`spark.sql.caseSensitive=true` 被拒;`SET spark_partition_overwrite_mode = 'x'` **被接受**(只在 INSERT OVERWRITE 时检查);
`spark.sql.session.timeZone` 设 `time_zone`;`RESET spark.sql.ansi.enabled` 回到 `default`;
`spark.sql.autoBroadcastJoinThreshold=-1` 设 `broadcast_row_limit=-1`;`SET spark_unsupported_behavior = 'whatever'` 被接受 [实测]。

### 3.3 发现

1. `spark_unsupported_behavior` 定义了但没有任何代码读取 [代码],设什么值都不改变行为。文档写成"保留，方言不读取"。是否删除需人定(第 7 节)。
2. `spark_partition_overwrite_mode` 直接设变量时不校验取值，错误值到执行 INSERT OVERWRITE 才报错(Spark 键会校验)。文档已写明。

### 3.4 文档改动

- `docs/en/sql-reference/Spark_sql_dialect.md` 末尾新增 `## Session variables and configuration`:12 行变量表(默认值、取值、作用、
  Spark 键)、其他 Spark 键 5 条、示例。
- `docs/zh/sql-reference/Spark_sql_dialect.md` 末尾新增 `## 会话变量与配置`,内容与英文一致。日文未动。

### 3.5 中文文档与英文不一致的已有段落(只报不改)

1. 开头"该方言以 Spark 3.5 为目标":英文已写 4.2 模式;中文没有"Spark version""Differences of the 4.2 mode""ANSI mode"
   "Temporary tables""NaN, signed zero, and result types""Spark date-pattern policy"各节。
2. "支持的语句":缺英文的 `CREATE TEMP TABLE` 等临时表语句、EXPLAIN 的 `LOGICAL`/`VERBOSE`/`COSTS`/`ANALYZE`、静态分区写入两条、
   DATATYPE_MISMATCH 文本、`percentile_cont ... WITHIN GROUP`。
3. "方言降级"第 4 段:"`CREATE MATERIALIZED VIEW` ... 依赖降级"已过时，英文写的是 StarRocks 语法的定义一律不降级、报错带提示;
   中文也没有"只读变量的查询仍降级"、定义类语句带提示、`CANCEL LOAD` 等条目。
4. "可接受的语义差异"的"Cast 宽松程度"写 `spark_ansi_enabled` 只映射 sql_mode 位、不模拟严格 ANSI cast,已过时(英文 ANSI mode 一节)。
5. "按 Spark 求值的函数"末尾"`NaN` 的比较、排序和分组语义未实现,`NaN = NaN` 仍为假"已过时(第 19–21 批)。
6. "不支持"列表里的 `arrays_overlap`、`array_intersect` 的顺序说明，与第 22 批之后的英文不一致;`session_user()`、
   `percentile_approx` 窗口形式等英文条目中文没有。
7. 英文自身:`Spark date-pattern policy` 一节末尾"StarRocks currently follows LEGACY and has no separate session variable for the
   policy"与同文档的 `spark_time_parser_policy` 矛盾(英文内部不一致，也只报不改)。

## 4 改动明细

| 文件 | 改动 |
|---|---|
| `fe/fe-core/.../connector/parser/spark/SparkRelationBuilder.java` | 三个错误文本常量;`buildLimit` 改调 `limitLikeValue` 并检查和(Y2);新方法 `limitLikeValue`(Y1) |
| `fe/fe-core/src/test/.../spark/SparkOffsetTest.java` | 新增 3 个测试方法 |
| `fe/fe-core/src/test/.../spark/SparkDowngradeScopeTest.java` | 新增 1 个测试方法 |
| `test/sql/test_spark_b26_paging/T/test_spark_b26_paging` | 新用例(无 R) |
| `test/sql/test_spark_b26_no_downgrade/T/test_spark_b26_no_downgrade` | 新用例(无 R) |
| `tools/spark-compat/diff/probes/b26_paging.sql` | 新探针 27 条 |
| `docs/en/sql-reference/Spark_sql_dialect.md`、`docs/zh/sql-reference/Spark_sql_dialect.md` | 新增一节 |
| `$PLAN/plan-audit/toggle-fixes-y.py` | 撤改脚本 Y1、Y2 |
| `$PLAN/audit-b26.md` | 本文件 |

Java 自查:无新 import(`Locale`、`SemanticException` 已有),行长都在 130 以内，无尾随空格、无 tab,javadoc 不重复。

## 5 实施者清单(构建名 b26fix)

**前置(需求负责人做):** `cycle.sh` 目前不认 Y 项:`revert` 的项名正则与 off/on 分支没有 Y,`PREFIXES` 的
`toggle-fixes(-[cefghijklmnpqrstuvw])?` 不含 `y`,sync 不会传 `toggle-fixes-y.py`。按 W 的写法加上 Y 后再派发。

命令都在 dev03 上执行，目录为 `$PLAN`,只用固定入口。任何一步与期望不符，贴出原文并 STOP。

```bash
./cycle/cycle.sh sync
./cycle/cycle.sh sync --check
# 期望:SYNC OK。同步前缀内变化的文件:fe/ 3 个(SparkRelationBuilder、SparkOffsetTest、SparkDowngradeScopeTest)、toggle-fixes-y.py 1 个

./cycle/cycle.sh fe-ut "SparkOffsetTest,SparkDowngradeScopeTest,SparkDowngradeTest,SparkDowngradeScopeCompletenessTest,SparkParserTest,SparkVersion42ParserTest" b26-fe-green
# 期望：全部通过。不存在的类名从列表里去掉，不要替换
# STOP:编译失败(贴前 30 行，不要自己改代码);任何失败

./cycle/cycle.sh revert "SparkOffsetTest,SparkDowngradeScopeTest" Y1
./cycle/cycle.sh revert SparkOffsetTest Y2
# 期望：两条都是 RED;各项预期变红的方法见 toggle-fixes-y.py 文档串

./cycle/cycle.sh checkstyle
# 期望:rc=0,0 violations

./cycle/cycle.sh build b26fix
# 期望：只有 fe-core 有变化
```

部署前告诉需求负责人，等回复"同意部署 b26fix"后再 `./cycle/cycle.sh deploy b26fix`、`./cycle/cycle.sh status`(集群 sha 与
stage/b26fix 一致，进程启动时间晚于制品时间)。然后:

```bash
./cycle/cycle.sh sql-record sql/test_spark_b26_paging
./cycle/cycle.sh sql sql/test_spark_b26_paging
./cycle/cycle.sh sql-record sql/test_spark_b26_no_downgrade
./cycle/cycle.sh sql sql/test_spark_b26_no_downgrade
./cycle/cycle.sh sql sql/test_spark_b24_size_constructor
./cycle/cycle.sh sql sql/test_spark_b23_views
```

核对要求:
- 新用例：逐条把 R 和 T 注释对照。"error X" 对应 R 里的 `[X]`;两条拼接核对是 `60000 60000 0`;`b26_err_*` 4 条(neg_offset、
  neg_limit、limit_bigint、offset_bigint)与 `b26_err_sum` 必须是错误，不能是行;`offset 2 + 3` 一条是 not supported(已知差异)。
  不一致的条目不要改 T,也不要改 R,贴出来 STOP。
- `test_spark_b26_paging` 一次要跑数分钟(6 万行，两轮)。若 sql-tester 超时，贴出来 STOP,不要改并行设置。
- harness:按第 21 批的做法跑 `b26_paging.sql`,两个版本、legacy/ansi 都要跑。全部应一致，不加 allowlist 行。任何不一致贴出来 STOP。
- 停在拆分提交之前，写 `progress-b26.md`,等需求负责人审查放行。

## 6 拆分提交建议

1. `[BugFix] Spark dialect: check LIMIT and OFFSET values as Spark does`:`SparkRelationBuilder.java`、`SparkOffsetTest.java`、
   `SparkDowngradeScopeTest.java`(引用本文件第 1.3、2.1 节)。
2. `[Tool] Spark dialect: paging and no-downgrade tests (batch 26)`:两个 test/sql 目录(含 R)、`b26_paging.sql`、`toggle-fixes-y.py`、
   本文件、`cycle.sh` 的 Y 支持。
3. `[Doc] Spark dialect: session variables and configuration`:en、zh 两个文档。

## 7 需要人定

1. `spark_unsupported_behavior` 没有任何代码读取：保留(文档写"保留，不读取")还是删除变量？推荐保留到发布里程碑后再删，避免已有
   `SET` 脚本报未知变量。
2. `OFFSET 2 + 3` 等常量表达式：推荐不做(报错对报错)。
3. 中文文档与英文的落差(第 3.5 节 6 处，另英文内部 1 处)是否另立一批同步。

## 附录 A 探针要点

1. SR 逐页核对脚本:pymysql(`sqltest-venv`),表 `t(id bigint, k int, g int, s varchar, d double)` 16 桶、3 次 `insert ... from
   table(generate_series(...))`;`k = if(x % 101 = 0, null, (x * 7919) % 997)`,`s = concat('s', lpad((x * 31) % 5003, 5, '0'))`,
   `d = if(x % 211 = 0, null, ((x * 13) % 1009) / 7.0)`。每种设置先 `set pipeline_dop = 0; set parallel_fragment_exec_instance_num = 1`
   再设本轮的值。
2. 计划(Spark 方言,`pipeline_dop=4`、4 实例):`order by k, id limit 1000 offset 30000` 是 Fragment 1 `TOP-N limit: 31000 offset: 0`
   (tabletRatio=16/16)+ Fragment 0 `MERGING-EXCHANGE offset: 30000 limit: 1000`;只有 OFFSET 时 TOP-N 的 limit 为
   `2305843009213752951`(`OFFSET_ONLY_LIMIT` + offset)。
3. Spark 侧：同样数据用 `range(1, 60001)` 建 parquet 表(`distribute by id % 16`),分页结果用 `collect_list` 打印一行。
