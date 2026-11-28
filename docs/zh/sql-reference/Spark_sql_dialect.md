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

- **DECIMAL 精度和小数位**：对于不带参数的 `DECIMAL`，Spark 默认为 `DECIMAL(10,0)`，并使用 Spark 的规则推导中间精度和小数位。方言采用 StarRocks 的精度、小数位和算术规则，因此中间类型和舍入结果可能不同。
- **Cast 宽松程度**：方言采用 StarRocks 的类型转换和隐式转换规则。`spark_ansi_enabled` 仅把 ANSI 模式映射到 `sql_mode` 的溢出和除零位；不会模拟 Spark 的严格 ANSI cast 行为。
- **TIMESTAMP 精度和时区**：`TIMESTAMP`、`TIMESTAMP_LTZ` 和 `TIMESTAMP_NTZ` 映射为 `DATETIME`，后者不带时区。小数秒精度遵循 StarRocks 的 `DATETIME` 类型，而不是 Spark 固定的微秒精度。依赖会话时区的转换使用 `time_zone` 变量；不会保留 Spark 的时间戳瞬时语义。
- **`hash` 和 `xxhash64`**：直接拒绝，而不是以不同的值执行，因为 Spark 使用 seed 42 及其自身的类型规则。
- **`array_intersect`**：两者都返回去重后的公共元素并保留 NULL，但 Spark 不定义元素顺序，StarRocks 也不保留第一个数组的顺序。
- **`version()`**：返回 StarRocks 版本号，而不是 Spark 版本号。

`collect_list` 和 `collect_set` 由原生 `spark_collect_list`、`spark_collect_set` 聚合实现：丢弃 NULL 值，空组或全 NULL 组返回空数组，与 Spark 一致。其它 Spark 语义的后端函数（`spark_*`）尚未实现；需要这类函数的功能会被拒绝并给出原因，绝不会以静默不同的语义执行。
