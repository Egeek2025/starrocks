---
displayed_sidebar: docs
description: "在 StarRocks 中使用 Spark SQL 方言：支持的语句、明确不支持的功能以及可接受的语义差异。"
---

# Spark SQL 方言

当 `sql_dialect` 设置为 `spark` 时，StarRocks 可以解析使用 Spark 语法的 SQL：

```sql
SET sql_dialect = 'spark';
```

该方言以 Spark 3.5 为目标。它把 Spark 语句转换为等价的 StarRocks 语句，并在 StarRocks 引擎上执行。StarRocks 的现有能力是基准：StarRocks 已具备的功能映射到等价实现，StarRocks 不具备的功能则显式报错，而不是以静默不同的语义执行。

`spark_*` 会话变量用于调整该方言。默认值请参阅[系统变量](System_variable.md)。

## 支持的语句

以下语句会被转换并执行：

- 查询：带 CTE 的 `SELECT`、连接（包括 `LEFT SEMI JOIN` 和 `LEFT ANTI JOIN`）、集合运算、子查询、窗口函数和命名窗口、带 `explode`、`posexplode`、`json_tuple` 或 `stack` 的 `LATERAL VIEW [OUTER]`、SELECT 列表中的生成器函数、`SORT BY` / `CLUSTER BY` / `DISTRIBUTE BY`、`TABLESAMPLE (n ROWS)`、`PIVOT`、INTERVAL 运算、lambda、`TRY_CAST`、`CAST` 中的 Spark 类型名，以及在 StarRocks 支持时间点查询的表类型上使用 `[FOR] VERSION AS OF` / `[FOR] TIMESTAMP AS OF` 时间旅行。
- DML：`INSERT INTO` 和 `INSERT OVERWRITE [TABLE]`，可带 `PARTITION (...)` 子句和列清单，包括 `INSERT ... BY NAME`；以及主键表上的 `UPDATE` 和 `DELETE`。4.1 分支不支持 `MERGE INTO`，会显式报错。
- DDL：`CREATE TABLE`（包括 `USING` / `STORED AS`、`PARTITIONED BY` 和 `TBLPROPERTIES`）、CTAS、`CREATE TABLE LIKE`、`CREATE VIEW`、`DROP TABLE`、`DROP VIEW`、`TRUNCATE TABLE`、`ALTER TABLE ... RENAME TO`、`ALTER TABLE ... ADD COLUMNS`、`CREATE DATABASE` 和 `DROP DATABASE`。
- 命令：`EXPLAIN`（以及 `EXTENDED`、`COST` 和 `FORMATTED`）、`USE`、`SET CATALOG`、`SET TIME ZONE`、`SET key=value`、`SET` / `RESET`、`REFRESH TABLE`、`MSCK REPAIR TABLE`、`ALTER TABLE ... RECOVER PARTITIONS` 和 `ANALYZE TABLE ... COMPUTE STATISTICS`。
- `SHOW TABLES`、`SHOW DATABASES` / `SHOW SCHEMAS` / `SHOW NAMESPACES`、`SHOW COLUMNS`、`SHOW CREATE TABLE`、`DESCRIBE`、`SHOW PARTITIONS`（不带 `PARTITION (...)` 过滤）以及 `SHOW [USER|SYSTEM|ALL] FUNCTIONS`。
- `CACHE TABLE`、`UNCACHE TABLE` 和 `CLEAR CACHE` 会被接受但被忽略，因为 StarRocks 没有需要通过这些命令填充或清理的表缓存。
- 结果集列名：未起别名的表达式使用 Spark 3.5 的命名，例如 `(tc + 1)`、`count(1)` 或 `CASE WHEN (tc > 0) THEN 1 ELSE 0 END`。CTAS 和视图的列名也使用同一个名字。

### 位置、CAST 到 CHAR/VARCHAR、只影响分区的子句

- **`ORDER BY` 与 `GROUP BY` 中的位置**：与 Spark 相同，只有 `INT` 字面量表示选择列表中的位置。其他整数类型的字面量是常量：`ORDER BY 1L, id DESC` 只按 `id` 排序，`GROUP BY 1L` 把所有行分到一组，`ORDER BY 2147483648`（`BIGINT`）也不是位置。`ROLLUP`、`CUBE`、`GROUPING SETS` 和 `GROUP BY ... WITH ROLLUP | CUBE` 中的 `INT` 字面量同样是位置：`GROUP BY GROUPING SETS ((1), (2))` 按第一、第二个选择项分组，超出选择列表的位置报 `[GROUP_BY_POS_OUT_OF_RANGE]`。选择列表里有 `*` 时不支持这种位置。
- **`CAST` 到 `CHAR(n)` 或 `VARCHAR(n)`** 与 Spark 相同，按 `STRING` 处理：不截断也不补齐（`CAST('abcdef' AS CHAR(3))` 为 `abcdef`），`ARRAY`、`MAP`、`STRUCT` 内部的类型也一样。`CREATE TABLE` 中 `CHAR(n)`、`VARCHAR(n)` 列保留长度。`DECIMAL` 精度超过 38 与 Spark 一样报 `[DECIMAL_PRECISION_EXCEEDS_MAX_PRECISION]`（方言写不出 `DECIMAL256`，这样的列请在 `sql_dialect = 'starrocks'` 下建），`DECIMAL(0, s)` 不支持。
- **`DISTRIBUTE BY`、子查询中的 `SORT BY` / `CLUSTER BY`，以及 `REPARTITION`、`COALESCE`、`REPARTITION_BY_RANGE`、`REBALANCE` 提示**只影响分区或分区内顺序，不进入执行计划，但与 Spark 一样会被检查：不存在的列报普通的列错误，分区数必须是正的 `INT`（`requirement failed: Number of partitions (0) must be positive.`），`COALESCE` 只接受分区数，其余参数必须是列名。无法应用的连接提示仍被忽略。
- **需要有序窗口的窗口函数**：`row_number`、`rank`、`dense_rank`、`percent_rank`、`cume_dist`、`ntile`、`lead`、`lag`、`nth_value` 的窗口没有 `ORDER BY` 时报 Spark 的错误（`spark_version` 为 4.2 时是 `WINDOW_FUNCTION_FRAME_NOT_ORDERED`）。窗口聚合、`first_value`、`last_value` 不需要 `ORDER BY`。

`spark_*` 变量仅在 `sql_dialect` 为 `spark` 时生效。在 Spark 方言中请写 Spark 语法：例如用 `array(1, 2, 3)` 代替 StarRocks 的数组字面量 `[1, 2, 3]`，类型名使用 Spark 的，如 `CAST(x AS TIMESTAMP)`；`DATETIME`、`LARGEINT` 是 StarRocks 类型名，`CAST(x AS DATETIME)` 会让语句报错。

## 方言降级

`enable_dialect_downgrade` 开启时（默认开启），Spark 解析器读不了的**管理语句**会交给 StarRocks 解析器执行，包括：设置系统变量的 `SET`（值中不含子查询）、把用户变量设为字面量的 `SET`、`SHOW`、`DESC`、`USE`、`ADMIN`、`KILL`、事务语句、用户与权限语句，以及不含查询的 DDL（如 StarRocks 语法的 `CREATE TABLE`、`ALTER TABLE`）。

**查询和写入永远不会交给 StarRocks 解析器**，因为同样的文本在那里含义可能不同（`||` 是逻辑或，数组下标从 1 开始，`length` 按字节计算）。Spark 解析器读不了时直接报 Spark 解析器的错误，与 `enable_dialect_downgrade = false` 时一致。这包括：

- `SELECT`、`WITH`、`VALUES`，以及对查询或写入的 `EXPLAIN`
- `INSERT`、`UPDATE`、`DELETE`、`MERGE`、各类导入、Routine Load、Pipe 和 `EXPORT`
- `CREATE TABLE ... AS SELECT`（包括带 `PROPERTIES` 等 StarRocks 子句的写法）、`CREATE VIEW`、`ALTER VIEW`
- `SUBMIT TASK`、`PREPARE`、`EXECUTE`、`DEALLOCATE PREPARE`
- 把用户变量设为计算值或子查询的 `SET`，以及把系统变量设为子查询的 `SET`
- 其他带表达式或会处理数据的语句，如 `CALL`、`TRANSLATE`、`CREATE FUNCTION ... RETURNS <表达式>`、`ALTER MATERIALIZED VIEW ... ADD COLUMN`
- 读取 `FILES(...)`、`TABLE(generate_series(...))` 等表函数的语句。请执行 `SET sql_dialect = 'StarRocks'` 后运行

一个请求包含多条语句时，只有当每一条都是管理语句才会降级；否则整个请求报错，一条也不执行。把 StarRocks 语法的管理语句和查询放在一个请求里发送同样会报错，请分开发送。

`CREATE MATERIALIZED VIEW` 的选项按 StarRocks 语法读取，查询部分按 Spark SQL 解析。它依赖降级，因此 `enable_dialect_downgrade = false` 时不可用；`SHOW VARIABLES` 等其他依赖降级的管理语句同样不可用。

使用 JDBC 服务端预编译（`useServerPrepStmts=true`）时，Spark 方言中带 `?` 参数的语句会报错。驱动默认的客户端预编译不受影响。

## 不支持的语句和功能

以下 Spark 功能会被显式报错拒绝，不会用 StarRocks 语义来模拟：

- `CREATE [OR REPLACE] [GLOBAL] TEMPORARY VIEW`：临时视图需要 StarRocks 不具备的会话级注册表。请改用持久化的 `CREATE VIEW` 或 CTE。
- `CREATE [TEMPORARY] FUNCTION ... AS 'class' [USING JAR ...]`：请改用 `CREATE GLOBAL FUNCTION` 注册 UDF。
- `UNPIVOT`。
- `TRANSFORM ... USING`。
- `INSERT OVERWRITE [LOCAL] DIRECTORY`：StarRocks 的 `INSERT INTO FILES(...)` 是导出（unload），没有覆盖（清空目录）语义，也不支持 TEXTFILE/JSON 格式。
- 按百分比、`BUCKET` 或字节数进行的 `TABLESAMPLE`，仅支持 `TABLESAMPLE (n ROWS)`。
- `UPDATE` 或 `DELETE` 给目标表起别名、任何 `MERGE INTO` 语句（4.1 分支没有 MERGE INTO 语句）、用目标表名限定赋值列（如 `SET t.c1 = ...`），以及非常量 `TIMESTAMP AS OF`。StarRocks 没有对应能力，因此显式报错而不是静默忽略。
- 没有语义等价实现的函数。错误信息会给出原因，例如 `hash` 和 `xxhash64`（Spark 使用 seed 42 且类型规则不同）、`from_json` / `parse_json`（schema 和 VARIANT 语义）、`sha` / `sha1`、`aggregate` / `reduce`、`zip_with`、`skewness` / `kurtosis` / `mode`、`bit_and` / `bit_or` / `bit_xor`、`regr_*`、`ceil(expr, scale)` / `floor(expr, scale)`、`initcap`、`arrays_overlap`、`arrays_zip`、`get_json_object`，以及带 seed 的 `rand(seed)` / `random(seed)` / `randn(seed)`。

`ADD JAR`、`ADD FILE` 和 `LIST JAR` 为兼容而接受，但会被忽略并写入一条 FE 日志提示（4.1 分支没有 `SHOW WARNINGS`）。会话中不会注册任何 JAR，因此不能用它来定义临时函数。

## 可接受的语义差异

当 StarRocks 有等价实现但行为不完全相同时，方言采用 StarRocks 语义，不会修改 StarRocks 引擎：

- **DECIMAL 精度和小数位**：对于不带参数的 `DECIMAL`，Spark 默认为 `DECIMAL(10,0)`，并使用 Spark 的规则推导中间精度和小数位。方言采用 StarRocks 的精度、小数位和算术规则，因此中间类型和舍入结果可能不同。`avg`、`ceil` 和 `floor` 的返回类型是例外，见[按 Spark 求值的函数](#按-spark-求值的函数)。
- **Cast 宽松程度**：方言采用 StarRocks 的类型转换和隐式转换规则。`spark_ansi_enabled` 仅把 ANSI 模式映射到 `sql_mode` 的溢出和除零位；不会模拟 Spark 的严格 ANSI cast 行为。
- **TIMESTAMP 精度和时区**：`TIMESTAMP`、`TIMESTAMP_LTZ` 和 `TIMESTAMP_NTZ` 映射为 `DATETIME`，后者不带时区。小数秒精度遵循 StarRocks 的 `DATETIME` 类型，而不是 Spark 固定的微秒精度。依赖会话时区的转换使用 `time_zone` 变量；不会保留 Spark 的时间戳瞬时语义。
- **`hash` 和 `xxhash64`**：直接拒绝，而不是以不同的值执行，因为 Spark 使用 seed 42 及其自身的类型规则。
- **`array_intersect`**：两者都返回去重后的公共元素并保留 NULL，但 Spark 不定义元素顺序，StarRocks 也不保留第一个数组的顺序。
- **`version()`**：返回 StarRocks 版本号，而不是 Spark 版本号。

## 按 Spark 求值的函数

下列函数无法用 StarRocks 表达式精确复现，方言改为调用一个实现 Spark 规则的后端函数。同名函数在其它方言中保持 StarRocks 行为。`spark_*` 是内部后端内置函数：`SHOW FUNCTIONS` 只列出用户定义函数，因此它们出现在 `EXPLAIN` 和查询 profile 中；它们的参数和返回类型不是稳定接口，只应通过 Spark 方言调用。

- `collect_list` 和 `collect_set`（`spark_collect_list`、`spark_collect_set`）：丢弃 NULL 值，空组或全 NULL 组返回空数组。
- `DECIMAL` 参数的 `avg`：结果为 `DECIMAL(min(p + 4, 38), min(s + 4, 38))`，只在最后一步除法按 HALF_UP 舍入一次。其它参数类型仍使用 StarRocks 的聚合。
- `DECIMAL` 参数的 `avg` 和 `sum` 溢出时返回 `NULL`：累加器类型为 `DECIMAL(min(p + 10, 38), s)`，装不下的和在 partial/final 两阶段聚合中始终保持 `NULL`；`avg` 在累加和装不进该类型，或舍入后的商装不进其结果类型时返回 `NULL`。`sum` 返回 `DECIMAL(min(p + 10, 38), s)`；空组或全 NULL 组对两者都返回 `NULL`。
- `DECIMAL` 参数的 `ceil` 和 `floor`：结果为 `DECIMAL(min(p - s + 1, 38), 0)`，小数位为 0 时为 `DECIMAL(p, 0)`，按参数自身的精度计算，而不是经过 HALF_EVEN 的 cast。`DOUBLE` 参数走 `spark_ceil_double` / `spark_floor_double`：`NaN` 返回 `0`，超出范围的值饱和到 `BIGINT` 边界，与 Spark 一致。
- `sqrt`、`asin`、`acos`、`sin`、`cos`、`tan`、`atan`、`sinh`、`cosh`、`tanh`、`cbrt`、`exp`、`pow` / `power`、`atan2`、`cot`、`log(base, value)`、`log2` 以及 `sign` / `signum`：这些函数把 `NaN` 和 `±Infinity` 当作值（`sqrt(-1)` 为 `NaN`，`exp(710)` 为 `Infinity`，`cot(0)` 为 `Infinity`，`log2(0)` 和 `log2(-1)` 为 `NULL`，`log(1, 2)` 为 `Infinity`，`sign(NaN)` 为 `NaN`），而 StarRocks 函数在这些边界返回 `NULL`。`ln` 和 `log10` 已经一致，保持原生函数。
- `split_part`：空分隔符不切分，因此 part 为 `1` 或 `-1` 时返回原串，其它 part 返回 `''`；part 为 `0` 在运行期报错，任一参数为 NULL 返回 NULL。
- 带格式串的 `date_format`、`from_unixtime`、`to_date`、`to_timestamp`、`to_unix_timestamp` 和 `unix_timestamp`：按 LEGACY parser 策略下的 `java.text.SimpleDateFormat` 格式化和解析，包括 `S`（小数秒位数）、`u` / `D` / `F` / `W` / `Y` / `w`、`a` / `h` / `k` / `K` 以及 `z` / `Z` / `X` 这些模式字母。常量格式串如果能精确对应 MySQL 格式，仍保留原生函数，因此分区列上的 `date_format` 依然可以用于分区裁剪。
- 数字参数的 `to_char` 和 `to_varchar`：按 Spark 的数字格式（`0 9 . D , G $ S MI PR`）格式化，格式无法表示该数值时每个数字位输出 `#`（例如 `##.#`）。与 Spark 3.5 一致，只接受数字参数：日期、时间戳或二进制参数在分析期报错。

这些函数的以下差异作为接受项：

- 格式串是列时逐行编译；不支持的格式字母按 Spark 的方式报错。
- `z` 模式字母输出会话时区的缩写，取自平台的时区数据库；除部署约定的时区外，缩写可能与 Java 输出的不同，并且 `zzzz` 输出的是缩写而不是 Java 的长时区名。
- `S` 模式字母是毫秒数，并按字母个数补零，与 Spark 的 LEGACY parser 一致，因此 `...123456` 的 `DATETIME` 值在 `ss.SSSSSS` 下输出 `.000123`，而不是 `.123456`。
- `DECIMAL256` 参数的 `to_char` 被拒绝，因为 Spark 3.5 没有该类型。
- 组合式 Spark 函数改写 `acosh`、`asinh`、`atanh`、`expm1`、`log1p`、`sec`、`csc` 和 `hypot` 在后端执行 Spark 3.5.2 的公式，现已与 Spark 的 `NaN`、`±Infinity` 和定义域边界结果一致（`acosh(0.5)` 为 `NaN`，`atanh(1)` 为 `Infinity`，`expm1(710)` 为 `Infinity`，`sec(NaN)` 为 `NaN`，`csc(0)` 为 `Infinity`，`hypot(Infinity, NaN)` 为 `Infinity`，`log1p(x)` 在 `x <= -1` 时为 `NULL`）。`NaN` 的比较、排序和分组语义（D1 第二级）未实现，因此 `NaN = NaN` 仍为假，`NaN` 也不会按最大值排序。
- 默认的 StarRocks 方言保留自身类型（`sign` 返回 `FLOAT`，`DECIMAL` 的 `ceil` / `floor` 返回 `BIGINT`）。在 Spark 方言下，返回类型与 Spark 3.5.2 一致：`sign` 对任何参数类型都返回 `DOUBLE`，整数参数的 `ceil` / `floor` 返回 `BIGINT`，`DECIMAL` 参数按 Spark 的精度和小数位规则处理（例如 `ceil(1.5)` 为 `DECIMAL(2,0)`，`ceil(DECIMAL(10,2))` 为 `DECIMAL(9,0)`）。

## 会话变量与配置

下列会话变量和 `SET` 键控制 Spark 方言，都是随方言新增或改变含义的；没有属于方言的 FE（`fe.conf`）或 BE（`be.conf`）配置项。除 `sql_dialect` 和 `enable_dialect_downgrade` 外，这些变量只在 `sql_dialect` 为 `spark` 时生效。用 `SET <变量> = <值>` 设置（`SET GLOBAL` 对之后的新会话生效）；在 Spark 方言中也可以用最后一列的 Spark 键设置。语句在解析时读取这些值，视图会把它们保存下来（见英文文档 ANSI mode 一节的 Views）。

| 变量 | 默认值 | 取值 | 作用 | Spark 键 |
|---|---|---|---|---|
| `sql_dialect` | `StarRocks` | `StarRocks`、`spark`、`trino`（不区分大小写） | 会话使用的解析器。其他名字使用 StarRocks 解析器。 | - |
| `enable_dialect_downgrade` | `true` | `true`、`false` | Spark 方言中，Spark 解析器读不了的、不含表达式的会话或管理语句，以及只读变量的查询，是否交给 StarRocks 解析器（见[方言降级](#方言降级)）。查询和写入永远不交。设为 `false` 时一律不交，Spark 会话里 `SHOW VARIABLES`、`KILL`、`EXECUTE AS` 会报错。Trino 方言仍对所有语句降级。 | - |
| `spark_version` | `3.5` | `3.5`、`4.2` | 方言对齐的 Spark 版本。其他值报错 `spark_version must be one of 3.5, 4.2`。 | - |
| `spark_ansi_enabled` | `default` | `default`、`true`、`false` | ANSI 模式；`default` 在 3.5 下关闭、在 4.2 下开启。`RESET spark.sql.ansi.enabled` 恢复为 `default`。 | `spark.sql.ansi.enabled` |
| `spark_time_parser_policy` | `default` | `default`、`LEGACY`、`CORRECTED`、`EXCEPTION` | 日期模式策略；`default` 在 3.5 下为 `EXCEPTION`、在 4.2 下为 `CORRECTED`，`EXCEPTION` 按 `CORRECTED` 执行。 | `spark.sql.legacy.timeParserPolicy` |
| `spark_legacy_size_of_null` | `true` | `true`、`false` | 开启且 ANSI 模式关闭时，`size(NULL)` 和 `cardinality(NULL)` 返回 `-1`，否则返回 `NULL`。 | `spark.sql.legacy.sizeOfNull` |
| `spark_case_sensitive` | `false` | `true`、`false` | `false` 时 Spark 语句里的库名、表名和别名不区分大小写，与 Spark 一致。`spark.sql.caseSensitive = true` 会被拒绝；直接把变量设为 `true` 则保持 StarRocks 的名字解析。 | `spark.sql.caseSensitive`（只接受 `false`） |
| `spark_allow_auto_generated_alias_for_view` | `false` | `true`、`false` | `true` 时 `CREATE VIEW` 允许保留 Spark 自动生成的列名，不报 `CREATE_PERMANENT_VIEW_WITHOUT_ALIAS`。 | `spark.sql.legacy.allowAutoGeneratedAliasForView` |
| `spark_default_catalog` | `default_catalog` | Catalog 名 | `spark_catalog` 以及不带 Catalog 的库名所指向的 Catalog。 | `spark.sql.defaultCatalog` |
| `spark_partition_overwrite_mode` | `static` | `static`、`dynamic` | 不带分区值的 `INSERT OVERWRITE`（没有 `PARTITION` 子句，或子句里没有值）：`static` 覆盖整张表，`dynamic` 只覆盖查询写到的分区。Spark 键只接受这两个值；直接设置变量时，取值在执行 `INSERT OVERWRITE` 时才检查。 | `spark.sql.sources.partitionOverwriteMode` |
| `spark_strict_conf` | `false` | `true`、`false` | `true` 时 `SET` 未知的 `spark.*` 键报错，而不是忽略。 | - |
| `spark_unsupported_behavior` | `error` | 任意文本 | 保留变量，方言不读取它：不支持的功能总是报错。 | - |

Spark 方言中 `SET key = value` 的其他键：

- `spark.sql.session.timeZone` 设置 `time_zone`。
- `spark.sql.autoBroadcastJoinThreshold` 为负数时设置 `broadcast_row_limit = -1`（不做广播连接）；其他值被忽略，因为 StarRocks 按代价选择连接方式，并按行数限制广播表。
- `spark.sql.parser.escapedStringLiterals = true` 会被拒绝；`false` 被忽略。
- 会改变查询含义、方言只按 Spark 默认值实现的键：设为默认值时接受并忽略，设为其他值时报 `Spark SQL syntax is not supported yet: <key>=<value>, the Spark dialect always runs with the default <default>`。包括 `spark.sql.groupByOrdinal`（`true`）、`spark.sql.orderByOrdinal`（`true`）、`spark.sql.groupByAliases`（`true`）、`spark.sql.legacy.setopsPrecedence.enabled`（`false`）、`spark.sql.decimalOperations.allowPrecisionLoss`（`true`）、`spark.sql.legacy.parser.havingWithoutGroupByAsWhere`（`false`）、`spark.sql.legacy.allowParameterlessCount`（`false`）、`spark.sql.legacy.exponentLiteralAsDecimal.enabled`（`false`）、`spark.sql.ansi.enforceReservedKeywords`（`false`）、`spark.sql.ansi.doubleQuotedIdentifiers`（`false`）。该语句不会交给 StarRocks 解析器。
- 对 StarRocks 没有作用的键，如 `spark.executor.*`、`spark.driver.*`、`spark.sql.adaptive.*`、`spark.sql.shuffle.partitions`、`spark.sql.parquet.*`、`spark.hadoop.*`、`hive.exec.dynamic.partition*`、`mapreduce.*`，会被接受并忽略，`spark_strict_conf = true` 时也一样。未知的键同样被忽略，除非开启 `spark_strict_conf`。被忽略的键的提示写入 FE 日志，因为 4.1 分支没有 `SHOW WARNINGS`。
- 不含点号的键是 StarRocks 变量，因此 Spark 方言中 `SET query_timeout = 600`、`SET spark_version = '4.2'` 都可以执行。

示例：

```sql
SET sql_dialect = 'spark';
SET spark_version = '4.2';                       -- Spark 4.2 语义，默认开启 ANSI
SET spark.sql.ansi.enabled = false;              -- 等同于 SET spark_ansi_enabled = 'false'
SET spark.sql.sources.partitionOverwriteMode = dynamic;
SET spark.sql.defaultCatalog = hive_catalog;     -- spark_catalog.db.t 和 db.t 读取 hive_catalog.db.t
SET sql_dialect = 'starrocks';                   -- 切回 StarRocks 解析器
```
