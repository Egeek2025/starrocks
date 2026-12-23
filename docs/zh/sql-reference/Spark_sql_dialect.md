---
displayed_sidebar: docs
description: "在 StarRocks 中使用 Spark SQL 方言：支持的语句、明确拒绝的功能以及可接受的语义差异。"
---

# Spark SQL 方言

当 `sql_dialect` 设置为 `spark` 时，StarRocks 可以解析使用 Spark 语法的 SQL：

```sql
SET sql_dialect = 'spark';
```

该方言以 Spark 3.5 为目标，并可选择 Spark 4.2 模式（见 [Spark 版本](#spark-版本)）。它把 Spark 语句转换为等价的 StarRocks 语句，并在 StarRocks 引擎上执行。StarRocks 的现有能力是基准：StarRocks 已具备的功能映射到等价实现，StarRocks 不具备的功能则显式报错，而不是以静默不同的结果执行。

`spark_*` 会话变量用于调整该方言。默认值请参阅[系统变量](System_variable.md)。

## Spark 版本

三个会话变量决定方言复现哪个 Spark 版本的行为。语句解析时读取这些设置，并固定到改写后的表达式里（函数名或常量参数），因此视图保持创建它的会话的行为。

| 变量 | 取值 | 默认值 | 含义 |
|---|---|---|---|
| `spark_version` | `3.5`、`4.2` | `3.5` | 方言对齐的 Spark 版本。 |
| `spark_ansi_enabled` | `default`、`true`、`false` | `default` | `default` 跟随版本：3.5 下 ANSI 关闭，4.2 下开启。见 [ANSI 模式](#ansi-模式)。 |
| `spark_time_parser_policy` | `default`、`LEGACY`、`CORRECTED`、`EXCEPTION` | `default` | `default` 跟随版本：3.5 为 `EXCEPTION`、4.2 为 `CORRECTED`，与 Spark 相同。`CORRECTED` 与 `EXCEPTION` 按 Spark 的 `DateTimeFormatter` 规则格式化和解析日期模式，`EXCEPTION` 对只有 `LEGACY` 解析器能解析的值报 `[INCONSISTENT_BEHAVIOR_CROSS_VERSION.PARSE_DATETIME_BY_NEW_PARSER]`；`LEGACY` 保持 `SimpleDateFormat` 规则。见 [Spark 日期模式策略](#spark-日期模式策略-legacy-vs-corrected)。 |

通过 `SET` 设置的 `spark.sql.legacy.timeParserPolicy` 和 `spark.sql.ansi.enabled` 映射到这些变量。版本是解析结果的一部分，因此语句不能在运行时改变它。

### 4.2 模式的差异

`spark_version` 为 `4.2` 时，以下行为跟随 Spark 4.2.0；3.5 的行为不变。

- **字符串字面量**：4.2 中，引号字符串内连续两个引号是转义的引号（`'a''b'` 是 `a'b`，`"a""b"` 是 `a"b`），遵循 SPARK-52545；3.5 把 `'a''b'` 读成两个相邻字面量，拼接为 `ab`。用空白分隔的相邻字面量在两个版本中仍会拼接。
- **TIMESTAMP 和 DATE 转整数**：纪元秒数放不进目标类型时，4.2 返回 NULL（3.5 保留低位）；`BIGINT` 在两个版本中都是纪元秒数。秒数按会话时区计算并向下取整，因此 1970 年之前的值为负数。
- **`to_char` 的输入**：4.2 接受 DATE 或 TIMESTAMP（按日期模式规则格式化），以及格式为常量 `'hex'`、`'base64'` 或 `'utf-8'` 的 BINARY；3.5 两者都拒绝。其他二进制格式一律拒绝。
- **空分组集**：`GROUP BY GROUPING SETS (())` 作为唯一的分组集、且没有其他 GROUP BY 表达式时，4.2 中是全局聚合（空输入返回一行）；3.5 不返回行。其他分组集写法保持 StarRocks 的 grouping sets 计划。两个版本中，没有聚合函数的空分组集同样做聚合：`SELECT 1 FROM t GROUP BY GROUPING SETS (())` 返回一行，`GROUPING SETS ((), ())` 返回两行，而不是 `t` 的所有行。
- **相关 `EXISTS` 的 `HAVING`**：没有 `GROUP BY` 的聚合对每个外层行都有一行，没有匹配时也有。4.2 对这种空输入同样计算 `HAVING` 子句，因此对没有匹配的外层行，`EXISTS (SELECT 1 FROM i WHERE i.y = o.x HAVING count(*) = 0)` 为真，它的 `NOT EXISTS` 为假；3.5 只对匹配到的行计算该子句，结果相反。4.2 中这种子查询还可以带 `ORDER BY`、非 0 的 `LIMIT` 和窗口函数，它们不改变结果。`HAVING` 子句含 `count_if`、`approx_count_distinct`、`collect_list`、`collect_set` 等除 `count` 以外、空输入时值不为 `NULL` 的聚合时，4.2 中仍是 3.5 的结果（已知差异）；含子查询或外层查询的列时会报错。
- **`!` 作为中缀否定**：`2 ! IN (1)`、`! BETWEEN`、`! LIKE`、`! RLIKE` 和 `IS ! NULL` 在 4.2 中报 Spark 的 `SYNTAX_DISCONTINUED.BANG_EQUALS_NOT`；3.5 接受。`!true` 和 `!(...)` 在两个版本中都是前缀 `NOT`。
- **`listagg` 与 `string_agg`**:4.2 支持 `listagg(expr [, delimiter]) [WITHIN GROUP (ORDER BY ...)]` 及其别名
  `string_agg`，按 `group_concat` 执行：值转为 `STRING`，常量分隔符默认为 `''`(为 `NULL` 时也是 `''`)，跳过 `NULL`
  值，没有值时为 `NULL`。`DISTINCT` 要求排序键就是参数，或参数是排序键的 `CAST(key AS STRING)`(排序键为 `FLOAT`、`DOUBLE` 时报 `MISMATCH_WITH_DISTINCT_INPUT_UNSAFE_CAST`);`ARRAY`、`MAP`、`STRUCT` 值报 `UNEXPECTED_INPUT_TYPE`。排序键相同的行，顺序可能与 Spark 不同。不支持:`OVER` 与
  `FILTER` 形式、`mode() WITHIN GROUP`，以及保持 `BINARY` 类型的 `BINARY` 值或分隔符(值按字符串拼接)。3.5 没有这个
  函数，除 `percentile_cont`/`percentile_disc` 外其他函数后接 `WITHIN GROUP` 在 3.5 中是语法错误。
- **嵌套 CTE 名**：4.2 中，另一个 CTE 主体里定义的 CTE 可以重用外层的名字（内层优先）；3.5 以 `AMBIGUOUS_ALIAS_IN_NESTED_CTE` 拒绝重名。子查询里的 CTE 总是可以重用名字。
- **CTE 名的大小写**：4.2 拒绝同一个 `WITH` 里只有大小写不同的两个 CTE 名（`DUPLICATED_CTE_NAMES`），3.5 对两个完全相同的名字做同样的检查。
- **新语法**：`::` 是类型转换，`<<`、`>>`、`>>>` 是按 Java 语义的移位（移位量按位宽取模；结果类型是左操作数的类型；TINYINT/SMALLINT 操作数扩宽为 INT；BIGINT 保持 BIGINT）。3.5 把它们都当作语法错误拒绝。`|>`、`QUALIFY`、`SELECT * EXCEPT`、`COLLATE`、`col:path`、SQL 脚本、`CALL`、`EXECUTE IMMEDIATE`、VARIANT/TIME/GEO 类型和 `$$` 字符串报 "Spark 4.2 syntax is not supported yet"。
- **`split(str, '', n)`**：4.2 中最后一段保留剩余的字符串（`split('abcd','',2)` 是 `["a","bcd"]`）；3.5 切成 n 个单字符。`n <= 0` 在两个版本中都逐字符切分。
- **`collect_set`**：两个版本都把 `-0.0` 和 `0.0` 当作同一个值；3.5 保留每个 NaN，4.2 对 NaN 去重并返回规范化后的值。
- **`map_from_entries` 的 `-0.0` 键**：4.2 把 `DOUBLE` 或 `FLOAT` map 的 `-0.0` 键变成 `0.0`，因此 `map_from_entries(array(struct(0.0D, 1), struct(-0.0D, 2)))` 报 `[DUPLICATED_MAP_KEY]`（`Duplicate map key -0.0`），`map_from_entries(array(struct(-0.0D, 1)))` 的键是 `0.0`；3.5 把 `-0.0` 作为独立的键保留。视图保持创建它的会话的规则。`map(...)` 和 `map_from_arrays` 在 4.2 中同样把 `-0.0` 键当作 `0.0` 比较（`map(0.0D, 1, -0.0D, 2)` 和 `map_from_arrays(array(0.0D, -0.0D), array(1, 2))` 报 `Duplicate map key -0.0`，键按原样打印），并按原样保留键（`map_from_arrays(array(-0.0D), array(1))` 的键是 `-0.0`）；例外是键和值全为常量的 `map(...)`，其 `-0.0` 键为 `0.0`（`map(-0.0D, 1)`；Spark 4.2 会折叠这样的 map 并规范化键，而 `map(-0.0D, id)` 保留 `-0.0`）。3.5 在这两个函数中都把 `-0.0` 作为独立的键保留。
- **`session_user`**：4.2 把 `session_user`（带或不带括号）解析为当前用户；3.5 没有这个函数，会拒绝。
- **不带括号的名字**：`current_user`、`user`、`session_user`、`current_date`、`current_timestamp` 和 `current_time` 在存在同名列时是列，否则是函数，两个版本相同。`current_time` 在 4.2 中被拒绝，因为第 1 阶段不支持 TIME 类型。
- **日期加减整数**：`date ± n` 和 `n + date`（n 为 TINYINT/SMALLINT/INT）在两个版本中都是按整数天数的 DATE 运算；其他组合按 Spark 的 `DATATYPE_MISMATCH` 报错，结果为区间的运算（`date - date`、`timestamp - timestamp`）报 "Spark interval result is not supported yet"。例外是不带类型的 `NULL` 操作数：4.2 返回 NULL，StarRocks 对 `date - NULL` 报区间错误，对 `date + NULL` 返回 NULL。
- **4.2 才有的函数**：Spark 4.2 新增的 135 个函数报 "Spark 4.2 function is not supported yet"，而不是执行一个同名但无关的函数；3.5 把它们当作未知函数拒绝。

## ANSI 模式

`spark_ansi_enabled` 选择 Spark 的 ANSI 模式。`default` 跟随 `spark_version`：3.5 下 ANSI 关闭，4.2 下开启。`SET spark.sql.ansi.enabled = true|false` 映射到这个变量。分析语句时读取该设置并固定到改写后的表达式里，因此视图或物化视图保持创建它的会话的模式，`SHOW CREATE VIEW` 显示输入时的文本。

开启 ANSI 模式时：

- **会报错的函数**：除零和超出目标类型的值会报错，而不是返回 `NULL`。报错文本是 StarRocks 的，错误类是 Spark 的：`select 10 div 0` 报 `[DIVIDE_BY_ZERO] Division by zero`，`cast(300 as tinyint)` 报 `[CAST_OVERFLOW] The value 300 of the type "BIGINT" cannot be cast to "TINYINT" due to an overflow`，`cast('abc' as int)` 报 `[CAST_INVALID_INPUT] The value 'abc' of the type "STRING" cannot be cast to "INT" because it is malformed`，`array(1, 2)[5]` 报 `[INVALID_ARRAY_INDEX] The index 5 is out of bounds. The array has 2 elements`。溢出的报错只写 `overflow`，不附 Spark 关于使用 `try_add` 的提示。`try_cast`、`try_divide`、`try_add`、`try_subtract`、`try_multiply` 和 `try_element_at` 返回 `NULL`，不报错。
- **类型推导**遵循 Spark 的 ANSI 类型转换规则：`nvl('1', 1)`、`coalesce('1', 1)` 和 `'1' + 1` 是 `BIGINT`，`typeof(nvl('1', 1))` 是 `bigint`。`/` 的字符串操作数也同样提升，因此 `'1.5' / 2` 报 `[CAST_INVALID_INPUT]`（转 `BIGINT`），`'3' / 2` 是 `1.5`，`'3' / '2'` 报 `[DATATYPE_MISMATCH.BINARY_OP_WRONG_TYPE]`。`try_` 算术函数（`try_add`、`try_subtract`、`try_multiply`、`try_divide`，以及 4.2 的 `try_mod`）遇到不是提升后类型数值的字符串时返回 `NULL`，例如 `try_divide('1.5', 2)`。不开 ANSI 模式时，这些表达式保持 Spark 非 ANSI 规则下的字符串或 `DOUBLE` 类型。
- **短路求值**：会报错的表达式只对其运算符实际求值的行求值。`CASE`、`IF`、`COALESCE`、`IFNULL`、`AND` 和 `OR` 只在条件选中某个分支时才求值该分支；在 `WHERE` 子句中，一个合取项只对通过前面合取项的行求值。对取值 `(0, 5)`，`select (a <> 0 and 10 div a > 1) from t` 返回 `0` 和 `1`，`select case when a <> 0 then 10 div a + 1 end from t` 返回 `NULL` 和 `3`，都不报错。连接下方的聚合下推（`cbo_push_down_aggregate_mode`）不会移动参数或分组键可能报错的聚合，例如 `max(cast(s as int))`，因此与 Spark 一样，参数只对连接返回的行求值。
- **视图和物化视图**：ANSI 设置在创建视图时冻结。ANSI 视图在 LEGACY 会话和原生方言中仍会报错，LEGACY 视图在 ANSI 会话中仍保持宽松的类型转换。Spark 会话中不能使用 `CREATE MATERIALIZED VIEW`：Spark 语法没有这条语句，而 StarRocks 语法的定义不会交给 StarRocks 解析器（见[方言降级](#方言降级)）。请在 `sql_dialect = 'starrocks'` 下创建物化视图，其查询随之采用 StarRocks 语义。早期构建在 Spark 会话中创建的物化视图保留其存储的定义：刷新和查询改写在任何会话中都执行这份冻结的定义，并使用创建时的 ANSI 设置，`SHOW CREATE MATERIALIZED VIEW` 显示分析后的 Spark 查询所存的 StarRocks SQL。早期构建创建的物化视图可能是在 StarRocks 方言下分析的：重建它才能得到 Spark 语义。存储的定义同时保留 Spark 改写的结果类型：`DECIMAL` 的 `+`、`-`、`*`、`/` 或 `%`，`pmod`，`DECIMAL` 的 `round`，`bround`，带小数位的 `ceil` 和 `floor`，一元负号，`CAST` 到整数或 `DECIMAL` 类型，整数的 `ceil` 和 `floor`（`BIGINT`），Spark 类型比操作数宽的整数 `+`、`-`、`*` 或 `%`，以及 `date_add`、`date_sub`、`add_months`、`date`、`trunc` 和 `timestamp_seconds` 的 `DATE` 或 `TIMESTAMP` 结果。早期构建创建的视图或物化视图不一定具备全部这些类型：凡用到其中之一的视图和物化视图都请重建。重建之前，其中收窄的整数 `CAST` 返回 `TINYINT` 转换的值，`DECIMAL` 除法报 `Resolved function spark_decimal_divide has wildcard decimal as argument type`，字符串转 `DECIMAL` 的 `CAST` 报 `spark_string_to_decimal: the result type DECIMAL(-1, -1) is not resolved`，`DECIMAL` 的 `v % 3` 或 `pmod(v, 2)` 返回 `DOUBLE`，`ceil(i)` 返回 `INT`，`date_add(d, 1)` 返回 `DATETIME`，`round(v, 1)` 返回 `DECIMAL(38, 1)`。
- **视图**：在 Spark 方言中创建的视图保存其查询的 Spark 原文、会话的 Spark 设置（`spark_version`、实际生效的 ANSI 模式、`spark_time_parser_policy`、`spark_legacy_size_of_null`、`spark_case_sensitive`、`spark_default_catalog`）以及当前的 Catalog 和数据库。任何方言、任何 Spark 版本的会话读取该视图时，都用 Spark 解析器按存储的设置解析这段文本，因此视图返回的结果与在创建它的会话中直接执行其查询的结果相同：`typeof`、字面量类型、`DISTINCT` 聚合、不带 `FROM` 的生成器、二进制字面量，以及 `GROUP BY`、`DISTINCT`、集合运算和 `IN` 子查询中 `NaN` / `-0.0` 的键都遵循 Spark。不带库名的表名指创建视图时所在数据库中的表，视图中的库名和表名不区分大小写，除非当时开启了 `spark_case_sensitive`。`SHOW CREATE VIEW` 和 `information_schema.views` 显示 Spark 原文。与 Spark 一样，`CREATE VIEW` 拒绝名字由 Spark 自动生成的列（`[CREATE_PERMANENT_VIEW_WITHOUT_ALIAS] Not allowed to create the permanent view ... without explicitly assigning an alias for the expression "(id + 1)"`）：请给每个表达式起别名。列引用、字段或元素访问、字面量、列的 `CAST`、生成器和 `*` 保留自己的名字；生成的名字会经过子查询、CTE 和集合运算的第一个分支传递，视图的列清单不能去掉它。`SET spark.sql.legacy.allowAutoGeneratedAliasForView = true`（`spark_allow_auto_generated_alias_for_view`）与 Spark 一样接受这样的视图。本版本之前创建的视图，或在其他方言中创建的视图，没有存储 Spark 原文，仍读取其分析后查询的 StarRocks SQL，并带有该 SQL 的差异（字面量按文本读回、存储的字面量的 `typeof`、StarRocks 的键）：重建 Spark 视图才能按 Spark 的方式读取。视图同时保留这份 StarRocks SQL，降级后的早期版本会读取它；对于没有这种文本的查询（Spark 方言的 `sum(DISTINCT x)`、不带 `FROM` 的生成器），早期版本无法读取该视图。
- **折叠后的类型转换的类型**：`typeof(cast('abc' as int))` 是 `int` 而不是 `void`，因为折叠后的类型转换保留目标类型。此规则之前的构建创建的视图为这样的转换存了不带类型的 `NULL`，该列报 `void`；重建视图即可得到目标类型。

以下边界已知且被接受（第二阶段继续）：

- 可空列上的 `NULL` 守卫由存储层先求值，因此守卫为 `NULL` 的行在被守卫的表达式执行之前就被去掉；Spark 会继续执行，对后面依赖另一列的项可能报错。方向是宽松的：StarRocks 可能在 Spark 报错的地方返回一行。
- 位于 `WHERE` 子句最后一个合取项的会报错的项，对于前面的项已经去掉的行可以跳过：`10 div a > 1 AND b > 3` 对 `a = 0` 且 `b <= 3` 的行不报错。
- **外部表的 Parquet 字典过滤**：开启 ANSI 模式时，外部 Parquet 表某个字符串列上包含可能报错的函数的条件，例如 `cast(s as int) > 1`，在打开行组时对该列的整个字典求值（如果该列是字典编码）。字典中任何一个值非法，查询就会报错，包括另一列上的条件会去掉的行上的值，或 Spark 会跳过的页上的值。Spark 是否报错取决于文件布局（行组、页和列索引），因为 Spark 在读取值之前会按另一个条件的统计信息跳过行组和页。例如，一个有 7 页、带列索引的 Parquet 文件中 `'abc'` 只出现在 `k = 2` 的行上，`select count(*) from t where cast(s as int) > 1 and k = 1` 在 Spark 4.2 和开启 ANSI 模式的 Spark 3.5 中返回 `200`，在 StarRocks 中报 `[CAST_INVALID_INPUT]`；把 `k = 1` 换成 `k <= 1` 结果相同。方向是严格的：StarRocks 可能在 Spark 返回行的地方报错。不开 ANSI 模式时结果与 Spark 相同。
- **`FROM` 中的表函数**：读取表函数的语句，例如 `FILES(...)` 或 `TABLE(generate_series(...))`，不由 Spark 方言转换。它是查询，因此不会交给 StarRocks 解析器：无论 `enable_dialect_downgrade` 取何值，都报 Spark 解析器的错误。请在 `SET sql_dialect = 'StarRocks'` 后执行。

## 支持的语句

以下语句会被转换并执行：

- 查询：带 CTE 的 `SELECT`、连接（包括 `LEFT SEMI JOIN` 和 `LEFT ANTI JOIN`）、集合运算、子查询、窗口函数和命名窗口、带 `explode`、`posexplode`、`json_tuple` 或 `stack` 的 `LATERAL VIEW [OUTER]`、SELECT 列表中的生成器函数、`SORT BY` / `CLUSTER BY` / `DISTRIBUTE BY`、`TABLESAMPLE (n ROWS)`、`PIVOT`、`NATURAL [INNER | LEFT | RIGHT | FULL] JOIN`（与 Spark 相同，取同名列:3.5 模式下按原样比较列名,`spark_version = 4.2` 下不区分大小写,`A` 与 `a` 是同一列，列名取左侧的写法）、表值函数 `range([start, ]end[, step[, numPartitions]])`（一个 `BIGINT` 列 `id`）、INTERVAL 运算、lambda、`TRY_CAST`、`CAST` 中的 Spark 类型名，以及在 StarRocks 支持时间点查询的表类型上使用 `[FOR] VERSION AS OF` / `[FOR] TIMESTAMP AS OF` 时间旅行。
- DML：`INSERT INTO` 和 `INSERT OVERWRITE [TABLE]`，可带 `PARTITION (...)` 子句和列清单，包括 `INSERT ... BY NAME`；以及主键表上的 `UPDATE` 和 `DELETE`。4.1 分支不支持 `MERGE INTO`，会显式报错。
  - 静态分区值，例如 `INSERT INTO t PARTITION (dt = '2026-12-02') SELECT id, name FROM s`，与 Spark 一样写入分区列，其他列由查询（或列清单）给出。在 StarRocks 表上，每个分区列都需要一个值：混用静态值和不带值的列的子句会被拒绝。`INSERT INTO` 追加行，表是自动分区时创建该分区。`INSERT OVERWRITE` 只替换该值所在的分区，这要求表按分区列做自动 List 分区（`PARTITION BY (dt)`，Spark 的 `CREATE TABLE ... PARTITIONED BY (dt)` 建出的就是这种）；在一个分区包含一段取值范围的表上（`PARTITION BY RANGE`、`date_trunc`）会被拒绝，因为替换分区也会删掉其他值的行。Hive 和 Iceberg 表保持 StarRocks 的行为。
  - 不带值的 `PARTITION (dt)` 子句等同于没有子句：分区列是查询的最后几列。此时 `INSERT OVERWRITE` 按 `spark_partition_overwrite_mode` 执行。
- DDL：`CREATE TABLE`（包括 `USING` / `STORED AS`、`PARTITIONED BY` 和 `TBLPROPERTIES`）、CTAS、`CREATE TEMP TABLE`、`[CREATE OR] REPLACE TEMP TABLE` 和 `DROP TEMP TABLE`（见[临时表](#临时表)）、`CREATE TABLE LIKE`、`CREATE VIEW`、`DROP TABLE`、`DROP VIEW`、`TRUNCATE TABLE`、`ALTER TABLE ... RENAME TO`、`ALTER TABLE ... ADD COLUMNS`、`CREATE DATABASE` 和 `DROP DATABASE`。
- 命令：`EXPLAIN`（以及 `LOGICAL`、`EXTENDED`、`COST` 和 `FORMATTED`，另有 StarRocks 的级别 `VERBOSE`、`COSTS`（StarRocks 对 `COST` 的写法）和 `ANALYZE`，按方言转换后的语句解释或执行）、`USE`、`SET CATALOG`、`SET TIME ZONE`、`SET key=value`、`SET` / `RESET`、`REFRESH TABLE`、`MSCK REPAIR TABLE`、`ALTER TABLE ... RECOVER PARTITIONS` 和 `ANALYZE TABLE ... COMPUTE STATISTICS`。
- `SHOW TABLES`、`SHOW DATABASES` / `SHOW SCHEMAS` / `SHOW NAMESPACES`、`SHOW COLUMNS`、`SHOW CREATE TABLE`、`DESCRIBE`、`SHOW PARTITIONS`（不带 `PARTITION (...)` 过滤）以及 `SHOW [USER|SYSTEM|ALL] FUNCTIONS`。
- `CACHE TABLE`、`UNCACHE TABLE` 和 `CLEAR CACHE` 会被接受但被忽略，因为 StarRocks 没有需要通过这些命令填充或清理的表缓存。
- 结果集列名：未起别名的表达式按 Spark 3.5 的方式命名，例如 `(tc + 1)`、`count(1)` 或 `CASE WHEN (tc > 0) THEN 1 ELSE 0 END`。CTAS 和视图的列名也使用同一个名字。
- 数据类型错误（`[DATATYPE_MISMATCH.*] Cannot resolve "..."`）与 Spark 一样打印表达式：列只打列名，不带库名和表名，二元运算加括号，例如 `Cannot resolve "(b + 1)"` 和 `Cannot resolve "(true / true)"`。
- `percentile_cont(p) WITHIN GROUP (ORDER BY x [ASC | DESC] [NULLS FIRST | NULLS LAST]) [FILTER (WHERE cond)]`：按线性插值计算的连续百分位，类型为 `DOUBLE`，由原生 `percentile_cont` 对 `CAST(x AS DOUBLE)` 计算。`DESC` 取升序下 `1 - p` 的百分位，与 Spark 反转排序的做法相同（`percentile_cont(0.25) WITHIN GROUP (ORDER BY g DESC)` 是 `0.75` 百分位），`NULLS FIRST` / `NULLS LAST` 不影响结果。接受数值 `x`（包括 `DECIMAL`）和字符串 `x`（按 Spark 的字符串转 `DOUBLE` 规则转换）；`DATE`、`TIMESTAMP` 或 `BOOLEAN` 的 `x` 报 `[DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE]`，不是常量的 `p` 报 `[DATATYPE_MISMATCH.NON_FOLDABLE_INPUT]`。与 Spark 一样，常量 `p` 在分析语句时求值：接受字面量、类型转换、常量算术（`0.5 + 0.6`、`1 / 4`）和字符串（`'0.5'`，按 Spark 的字符串转 `DOUBLE` 规则转换）；`[0, 1]` 之外的 `p`（包括正负无穷）报 `[DATATYPE_MISMATCH.VALUE_OUT_OF_RANGE]`（`current value = 1.1D`、`current value = Infinity`），`NULL` 的 `p` 报 `[DATATYPE_MISMATCH.UNEXPECTED_NULL]`，`NaN` 的 `p` 与 Spark 一样返回排序中的第一个值，`ASC` 时为最小值，`DESC` 时为最大值。`pi()`、`e()` 及其四则运算（`pi() / 4`）同样在分析时折叠和检查。方言折叠不了的常量 `p`，例如 `sqrt(0.25)`，报 `Spark SQL syntax is not supported yet: percentile_cont with a percentage that is a constant expression the Spark dialect cannot fold at analysis time`（见[已知差异](#已知差异)）；百分比不会未经检查就交给后端。`percentile(x, p)` 走同一条路径。未起别名的列与 Spark 一样命名，例如 `percentile_cont(0.5) WITHIN GROUP (ORDER BY g DESC)`（不显示 `ASC` 和 `NULLS FIRST` / `NULLS LAST`），`percentile(g, 0.5)` 命名为 `percentile(g, 0.5, 1)`。只接受一个 `ORDER BY` 项（Spark 4.2 对两个项报 `INVALID_WITHIN_GROUP_EXPRESSION`，方言报语法错误）。函数形式 `percentile_cont(x, p)` 和 `percentile_disc(x, p)` 报 Spark 的错误（`spark_version` 为 3.5 时是 `[UNRESOLVED_ROUTINE]`，4.2 时是 `[WRONG_NUM_ARGS]`）；`percentile(x, p)` 和 `median(x)` 仍执行原生 `percentile_cont`。窗口形式和 `percentile_disc` 不支持，见[不支持的语句和功能](#不支持的语句和功能)。
- `GROUP BY ALL` 按选择列表中不含聚合的表达式分组；每个表达式都含聚合时是全局聚合；`FROM` 子句中名为 `all` 的列优先。聚合与聚合外的列混在一个表达式里（如 `id + count(*)`）时报 `UNRESOLVED_ALL_IN_GROUP_BY`。
- 数值型的 `HAVING` 条件与 Spark 一样保留其值非零的分组（`HAVING SUM(v) + 1`）。窗口上带 `FILTER` 的聚合（如 `sum(v) FILTER (WHERE c) OVER (...)`）在 `spark_version = 4.2` 下可以执行，3.5 模式下按 Spark 3.5 的报错拒绝。
- **没有 `GROUP BY` 的 `HAVING`** 与 Spark 一样是全局聚合的条件：`SELECT 1 FROM t HAVING 1 < 2` 返回一行，空表也是一行；条件为假或 `NULL` 时没有结果行。选择列表或条件里出现聚合函数之外的列时报错。
- **`PIVOT`** 按输入中既不被聚合函数引用、也不在 `FOR` 中的列分组。列出现在聚合的任何位置都算引用，例如 `sum(e * s)` 或 `sum(e) FILTER (WHERE s > 1)` 中的 `e` 和 `s`；引用 STRUCT 的一个字段算引用整列。
- **函数参数中的 `*` 和 `t.*`** 代表各列：`array(*)`、`concat_ws(',', *)`、`coalesce(t.*)`、`count(DISTINCT *)`。它们在选择列表中展开，`spark_version = 4.2` 时也在 `WHERE` 中展开；出现在其他子句中时报 `INVALID_USAGE_OF_STAR_OR_REGEX`。`count(*)` 仍是行数，`count(t.*)` 与 Spark 一样报错。
- **与生成器列同名的选择别名**：后面的项与 Spark 一样读取别名：`SELECT 5 AS pos, posexplode(array('x', 'y')) AS (pos, val), pos * 10` 的最后一列是 50。左侧有两个同名别名时报 `AMBIGUOUS_LATERAL_COLUMN_ALIAS`。
- **`DATE` 与 `TIMESTAMP` 字面量**：`DATE` 字面量按 Spark 的规则读取：`DATE '2020'` 是 2020-01-01，`DATE '2020-02'` 是 2020-02-01，日之后遇到空格或 `T` 即结束（`DATE '2020-01-01 garbage'` 是 2020-01-01），而 `DATE '20200101'` 是非法字面量。特殊值 `epoch`、`now`、`today`、`yesterday`、`tomorrow`（不区分大小写，后面可以跟一个时区，时区只检查不使用；`now` 不能带时区）取语句开始时刻在会话时区下的值，与 `current_date()`、`current_timestamp()` 的时刻相同。Spark 接受的 0000 年之前或 9999 年之后的年份是非法字面量，因为 `DATE` 类型表示不了。
- **`LIKE` 模式**：字面量模式里转义字符（反斜杠，或 `ESCAPE` 指定的字符）后面跟的不是 `_`、`%` 或它自己，或者转义字符在模式末尾时，与 Spark 一样报 `[INVALID_FORMAT.ESC_IN_THE_MIDDLE]` 或 `[INVALID_FORMAT.ESC_AT_THE_END]`（`'maca' LIKE 'm%aca' ESCAPE '%'`）。
- **`div`**：函数 `div(a, b)` 就是 `div` 运算符。操作数有 `DECIMAL` 时，结果是向零截断的精确商，类型为 `BIGINT`（`div(999999999999999999999, 1000000000000000000000)` 是 0）。
- **`RANGE` 窗口框上的 `first` 与 `last`**：窗口框在当前行结束时（带 `ORDER BY` 的窗口的默认框即是如此），`last` 返回该行最后一个同序行（peer）的值，所有同序行得到相同的值；在当前行开始的 `RANGE` 窗口框上，`first` 返回第一个同序行的值。带 `IGNORE NULLS` 时保持 StarRocks 的 `ROWS` 窗口框。
- **`INSERT` 前的 `WITH`**:`WITH c AS (...) INSERT INTO t SELECT ... FROM c` 按 `INSERT INTO t WITH c AS (...) SELECT ...` 执行；即使某个 CTE 与目标同名，目标仍是表。`WITH` 后的其他 DML 语句，以及查询自带 `WITH` 的 `INSERT`，仍被拒绝。
- **空的去除字符集**：去除字符集是字面量空串（包括 `binary('')`）时,`btrim(s, '')`、`trim('', s)`、`ltrim('', s)`、`rtrim('', s)` 与 Spark 一样返回 `s`。

### 位置、CAST 到 CHAR/VARCHAR、只影响分区的子句

- **`ORDER BY` 与 `GROUP BY` 中的位置**：与 Spark 相同，只有 `INT` 字面量表示选择列表中的位置。其他整数类型的字面量是常量：`ORDER BY 1L, id DESC` 只按 `id` 排序，`GROUP BY 1L` 把所有行分到一组，`ORDER BY 2147483648`（`BIGINT`）也不是位置。`ROLLUP`、`CUBE`、`GROUPING SETS` 和 `GROUP BY ... WITH ROLLUP | CUBE` 中的 `INT` 字面量同样是位置：`GROUP BY GROUPING SETS ((1), (2))` 按第一、第二个选择项分组，超出选择列表的位置报 `[GROUP_BY_POS_OUT_OF_RANGE]`。选择列表里有 `*` 时不支持这种位置。
- **`CAST` 到 `CHAR(n)` 或 `VARCHAR(n)`** 与 Spark 相同，按 `STRING` 处理：不截断也不补齐（`CAST('abcdef' AS CHAR(3))` 为 `abcdef`），`ARRAY`、`MAP`、`STRUCT` 内部的类型也一样。`CREATE TABLE` 中 `CHAR(n)`、`VARCHAR(n)` 列保留长度。`DECIMAL` 精度超过 38 与 Spark 一样报 `[DECIMAL_PRECISION_EXCEEDS_MAX_PRECISION]`（方言写不出 `DECIMAL256`，这样的列请在 `sql_dialect = 'starrocks'` 下建），`DECIMAL(0, s)` 不支持。
- **`DISTRIBUTE BY`、子查询中的 `SORT BY` / `CLUSTER BY`，以及 `REPARTITION`、`COALESCE`、`REPARTITION_BY_RANGE`、`REBALANCE` 提示**只影响分区或分区内顺序，不进入执行计划，但与 Spark 一样会被检查：不存在的列报普通的列错误，分区数必须是正的 `INT`（`requirement failed: Number of partitions (0) must be positive.`），`COALESCE` 只接受分区数，其余参数必须是列名。无法应用的连接提示仍被忽略。
- **需要有序窗口的窗口函数**：`row_number`、`rank`、`dense_rank`、`percent_rank`、`cume_dist`、`ntile`、`lead`、`lag`、`nth_value` 的窗口没有 `ORDER BY` 时报 Spark 的错误（`spark_version` 为 4.2 时是 `WINDOW_FUNCTION_FRAME_NOT_ORDERED`）。窗口聚合、`first_value`、`last_value` 不需要 `ORDER BY`。

`spark_*` 会话变量仅在 `sql_dialect` 为 `spark` 时生效。在 Spark 方言中请写 Spark 语法：例如用 `array(1, 2, 3)` 代替 StarRocks 的数组字面量 `[1, 2, 3]`，类型名使用 Spark 的，如 `CAST(x AS TIMESTAMP)`；`DATETIME`、`LARGEINT` 是 StarRocks 类型名，`CAST(x AS DATETIME)` 会让语句报错。

### 方言降级

`enable_dialect_downgrade` 开启时（默认开启），Spark 解析器读不了的、**不含表达式的会话或管理语句**会交给 StarRocks 解析器。包括：

- 把系统变量设为字面量或裸词的 `SET`，例如 `SET SESSION sql_dialect = starrocks`、`SET @@sql_dialect = starrocks` 或 `SET autocommit = OFF`，一条 `SET` 设置多个也可以；裸词按文本处理。`a.b` 这样的限定名、`@@sql_mode`、函数、运算符和子查询都不是裸词。
- 把用户变量设为字面量的 `SET`
- `SHOW`（包括 `SHOW` 的 `WHERE` 过滤）、`DESC`、`USE`、`ADMIN`、`KILL`、`EXECUTE AS`、`SET ROLE`、事务语句、用户、角色与权限语句，以及 `DROP TABLE`
- `REFRESH MATERIALIZED VIEW`（其分区边界是字符串字面量）和 `CANCEL REFRESH MATERIALIZED VIEW`
- 带 `RENAME`、`ACTIVE`、`INACTIVE`、`SWAP WITH` 或 `DROP COLUMN` 的 `ALTER MATERIALIZED VIEW`。其他 `ALTER MATERIALIZED VIEW` 都是定义（见下文）。
- `CANCEL LOAD`、`CANCEL EXPORT` 和 `CANCEL COMPACTION`，连同其 `WHERE` 子句。StarRocks 分析器在这里只接受一个把语句的键（`LABEL`、`QUERYID` 或 `TXN_ID`）与字面量比较的 `=`，例如 `WHERE LABEL = 'l1'`；其他条件，例如 `LABEL = concat('l', '1')`，在分析时失败，不会取消任何任务。

**StarRocks 语法的定义永远不会交给 StarRocks 解析器**：所有 `CREATE TABLE` 写法（包括 `CREATE TABLE ... LIKE`、临时表、生成列和表达式分区）、`ALTER TABLE`（包括 `DROP PARTITIONS WHERE`）、`CREATE MATERIALIZED VIEW`、带 `SET (...)` 属性的 `ALTER MATERIALIZED VIEW`（例如 `partition_retention_condition` 或 `time_drift_constraint`，其文本含表达式）、刷新方式（`REFRESH ASYNC EVERY (...)`、`REFRESH MANUAL`）或 `ADD COLUMN`、把系统变量设为表达式的 `SET`（`SET query_timeout = 60 * 10`）或把用户变量设为计算值的 `SET`、`CREATE FUNCTION ... RETURNS <表达式>`，以及 `CREATE`/`ALTER RESOURCE GROUP` 和 `CREATE DATACACHE RULE`（其条件可能按 StarRocks 语义求值）。它们报 Spark 解析器的错误，后面附提示 ` The StarRocks parser can read this statement: to run it, execute SET sql_dialect = 'starrocks' first; it then runs with the StarRocks semantics.` 错误的类型和代码不变。请在 `SET sql_dialect = 'starrocks'` 后执行，或用 Spark 语法写表（`CREATE TABLE ... USING ... TBLPROPERTIES (...)`），Spark 方言自己就能读。

**只读取变量的查询**同样交给 StarRocks 解析器，因为 JDBC 客户端和工具会发送这类查询，而 Spark 语法没有 `@@name` 或 `@name`：`SELECT @@autocommit`、`SELECT @@version_comment LIMIT 1`、`SELECT @@session.sql_mode, @a`。这类查询没有 `FROM`（或为 `FROM DUAL`），每个选择项都只是一个变量（允许别名），最多带一个数字字面量的 `LIMIT`，不带偏移。只要有其他内容，例如别的选择项、对变量的函数或运算、`DISTINCT`、`WHERE`、`GROUP BY`、`HAVING`、`ORDER BY`、`WITH`、提示、`UNION`、`EXPLAIN` 或 `INTO OUTFILE`，它就和其他查询一样处理。

其他**查询以及所有写入永远不会交给 StarRocks 解析器**，因为同样的文本在那里含义可能不同（`||` 是逻辑或，数组下标从 1 开始，`length` 按字节计算）。Spark 解析器读不了的语句报 Spark 解析器的错误，与 `enable_dialect_downgrade = false` 时一致。这包括：

- `SELECT`、`WITH`、`VALUES`，以及对查询或写入的 `EXPLAIN`
- `INSERT`、`UPDATE`、`DELETE`、`MERGE`、各类导入、Routine Load、Pipe 和 `EXPORT`
- `CREATE TABLE ... AS SELECT`（包括带 `PROPERTIES` 等 StarRocks 子句的写法）、`CREATE VIEW` 和 `ALTER VIEW`
- `SUBMIT TASK`、`PREPARE`、`EXECUTE` 和 `DEALLOCATE PREPARE`
- 把变量设为子查询的 `SET`
- 其他会处理数据的语句，例如 `CALL` 和 `TRANSLATE`

一个请求包含多条语句时，只有每一条都是不含表达式的会话或管理语句、或只读取变量的查询时才会降级；否则整个请求报错，一条也不执行。把 StarRocks 语法的管理语句和查询放在一个请求里发送同样如此：请分开发送。只有当请求中每条语句都是定义或会话、管理语句时才附提示：含查询（包括只读取变量的查询）或写入的请求只报 Spark 解析器的错误。`enable_dialect_downgrade = false` 时不会把任何语句交给 StarRocks 解析器，也不附提示。

需要降级的会话和管理语句，例如 `SHOW VARIABLES`、`KILL` 和 `EXECUTE AS`，在 `enable_dialect_downgrade = false` 时不可用。

使用 JDBC 服务端预编译（`useServerPrepStmts=true`）时，Spark 方言中带 `?` 参数的语句会报错。驱动默认的客户端预编译不受影响。

### 临时表

`CREATE TEMP TABLE`、`[CREATE OR] REPLACE TEMP TABLE` 和 `DROP TEMP TABLE` 遵循 Databricks 临时表的语义。开源 Spark 3.5 和 4.2 不支持这些语句；方言在两个 `spark_version` 下都接受它们。`TEMP` 和 `TEMPORARY` 是同一个关键字。这些语句由 Spark 方言自己转换，从不退回 StarRocks 解析器，因此 CTAS 的查询保持 Spark 语义（ANSI 模式、类型推导），其列类型与同一查询的永久 CTAS 相同。临时表是 StarRocks 的会话临时表：只对创建它的会话可见。

- `CREATE TEMP TABLE [IF NOT EXISTS] t` 接受列清单 `(a INT, b STRING COMMENT '...')`、`AS query` 或 `AS VALUES (...), (...) AS v(a, b)` 之一。
- `CREATE OR REPLACE TEMP TABLE t ...` 先删除会话中已有的表 `t`（如果有），再创建新表。`REPLACE TEMP TABLE t ...` 要求表已存在，否则报 `Temporary table 't' doesn't exist`。替换不是原子的：新表的创建或其查询失败时，旧表已经删掉了。`IF NOT EXISTS` 与 `REPLACE` 同时出现会报错。
- `DROP TEMP TABLE [IF EXISTS] t` 删除会话中的表。接受 `PURGE`。
- 以下子句会被拒绝，错误信息会指出子句：`USING`、`LOCATION`、`PARTITIONED BY`、`CLUSTER BY`、`OPTIONS`、`TBLPROPERTIES`，以及 `EXTERNAL`、`CLUSTERED BY`、`SKEWED BY`、`ROW FORMAT` 和 `STORED AS`。带库名的表名，例如 `db.t`，在 `CREATE`、`REPLACE` 和 `DROP TEMP TABLE` 中都会被拒绝：临时表属于会话，不属于数据库。方言不转换的部分，例如生成列，报 `CREATE TEMPORARY TABLE is not supported: <reason>`。
- 名字解析：不带库名的表名先解析为会话的临时表，再解析为当前数据库的永久表。带库名的引用，例如 `db.t` 或 `spark_catalog.db.t`，在查询以及 `INSERT`、`UPDATE`、`DELETE` 和其他指定表的语句的目标中，都不会解析为临时表。这与默认的 StarRocks 方言不同，后者不论名字是否带库名都先找临时表。在视图主体中，表引用不论是否带库名、不论视图由哪种方言创建，都不会解析为临时表：Spark 方言中读视图的查询，即使会话中有同名临时表，也读视图定义中的永久表。默认 StarRocks 方言中读视图的查询，不论视图由哪种方言创建，都保持 StarRocks 的规则，先找临时表。

与 Databricks 的已知差异：

- 与 Databricks 一样，临时表上的 `DELETE` 会被拒绝。请改为用要保留的行重建表，例如 `CREATE OR REPLACE TEMP TABLE t AS SELECT ...`。
- 临时表上的 `UPDATE` 会被拒绝，而 Databricks 支持；方言完全不支持 `MERGE INTO`。请改用 `CREATE OR REPLACE TEMP TABLE ... AS SELECT` 重建表。
- `CREATE OR REPLACE TEMP TABLE t AS SELECT ... FROM t` 和 `REPLACE TEMP TABLE t AS ...`，即查询读取了被替换的临时表的替换（包括在子查询、CTE 主体或连接中读取），会在删除任何东西之前报 `cannot read the temporary table it replaces: t`，旧表及其数据保持不变。Databricks 支持这种语句。请先把数据复制到另一张临时表。同名的 CTE、带库名的引用和视图主体不指向该临时表，因此不受影响。
- Databricks 最迟在创建 7 天后删除临时表。StarRocks 没有这个限制：会话结束时删除。
- 报错信息是 StarRocks 的文本，不是 Databricks 的错误类。

## 不支持的语句和功能

以下 Spark 功能会被显式报错拒绝，不会用 StarRocks 语义来模拟：

- `CREATE [OR REPLACE] [GLOBAL] TEMPORARY VIEW`：临时视图需要 StarRocks 不具备的会话级注册表。请改用持久化的 `CREATE VIEW` 或 CTE。
- `CREATE [TEMPORARY] FUNCTION ... AS 'class' [USING JAR ...]`：请改用 `CREATE GLOBAL FUNCTION` 注册 UDF。
- `UNPIVOT`。
- 以下位置的 `*`：`struct`、`any_value`、`first`、`last` 的参数，`x IN (*)`，函数调用中带 `EXCEPT` 的星号，STRUCT 列的星号（`array(s.*)`），带 `FILTER` 或 `OVER` 的调用，以及与选择列表中的生成器函数同时出现或出现在其参数中。请改为写出各列。没有 `GROUP BY` 的 `HAVING` 与选择列表中的生成器函数同时出现时也会报错。
- `GROUP BY` 只有空分组集且没有聚合函数时，选择列表中的生成器函数；以及有多个空分组集（`GROUPING SETS ((), ())`）时对窗口函数做 `SELECT DISTINCT`。请改为在子查询中聚合。
- `range` 以外的表值函数，以及 `LATERAL` 子查询和 `LATERAL` 表值函数（`FROM t, LATERAL (SELECT ...)`、`LATERAL range(0, c)`）。`LATERAL VIEW` 受支持。
- 日期与时间戳加减以外的 `INTERVAL` 值：支持 `date ± INTERVAL ...` 和 `timestamp ± INTERVAL ...`；值或列为区间的查询，例如 `SELECT INTERVAL 10 YEAR 20 MONTH`、`extract(YEAR FROM INTERVAL ...)` 或 `VALUES` 表中的区间列，会被拒绝，因为 StarRocks 没有区间类型。
- 带 `FILTER` 子句的 `DISTINCT` 聚合，例如 `count(DISTINCT x) FILTER (WHERE c)`：直接拒绝，不会忽略过滤条件执行。非 `DISTINCT` 聚合的 `FILTER` 子句受支持。
- `spark.sql.legacy.ctePrecedencePolicy = LEGACY`（外层 CTE 定义优先于内层同名定义）：支持 `CORRECTED` 和 `EXCEPTION`，见[会话变量与配置](#会话变量与配置)。
- StarRocks 规划器无法执行的查询写法，按其自身的报错拒绝：`EXCEPT ALL` 和 `INTERSECT ALL`；关联条件不是等值（`Not support Non-EQ correlated predicate`）、关联列不在 `WHERE` 子句中、位于集合运算的分支中（`EXISTS (SELECT ... WHERE z.c = t.c UNION SELECT ...)`，`UNION`、`INTERSECT` 或 `EXCEPT` 均报 `Correlated subquery with UNION, INTERSECT or EXCEPT is not supported`；Spark 4.2 能执行，Spark 3.5 同样报错）、以常量做量化比较（`1 = ANY (SELECT ... WHERE t.c = ...)`）或带聚合的 `IN` 子查询（`c IN (SELECT count(*) + 1 ... WHERE t2.c = t1.c)`）这类关联子查询；带 `ORDER BY ... LIMIT` 或窗口函数的 `EXISTS` 子查询（4.2 中，与没有 `GROUP BY` 的聚合的 `HAVING` 子句一起时可以执行）；`ORDER BY` 中的子查询；两端都是有界偏移的 `RANGE` 窗口框架；`STRUCT` 的 `max`/`min`；以 `ARRAY` 或 `STRUCT` 为键的 `MAP` 作 `GROUP BY` 键；以及 Spark 4.2 的 `JOIN ... APPROX NEAREST n BY SIMILARITY`。
- `TRANSFORM ... USING`。
- `INSERT OVERWRITE [LOCAL] DIRECTORY`：StarRocks 的 `INSERT INTO FILES(...)` 是导出（unload），没有覆盖（清理目录）语义，也不支持 TEXTFILE/JSON 格式。
- 按百分比、`BUCKET` 或字节数进行的 `TABLESAMPLE`。仅支持 `TABLESAMPLE (n ROWS)`。
- `UPDATE` 或 `DELETE` 给目标表起别名、任何 `MERGE INTO` 语句（4.1 分支没有 MERGE INTO 语句）、用目标表名限定的赋值列（如 `SET t.c1 = ...`），以及非常量的 `TIMESTAMP AS OF`。StarRocks 没有这些写法的对应能力，因此显式报错而不是静默忽略。
- `session_user()`：Spark 3.5.2 没有这个函数，因此 Spark 方言拒绝它（默认的 StarRocks 方言继续支持）。`user()` 和 `current_user()` 的关键字形式和带括号形式都支持，与 Spark 一样返回不带主机的用户名（`current_user()` 是 `alice`，不是 `'alice'@'%'`），因此 `WHERE owner = current_user()` 这样的行过滤能够匹配。视图存储这个调用，并按查询视图的用户求值。
- `percentile_approx` 和 `approx_percentile` 作为窗口函数。Spark 把 `percentile_approx(x, 0.5) OVER (PARTITION BY g)` 作为窗口聚合求值，而 StarRocks 以 `Function 'spark_percentile_approx(...)' not supported with OVER clause` 拒绝 `OVER` 子句。请改用带 `GROUP BY` 的聚合。
- `percentile_cont(p) WITHIN GROUP (ORDER BY x) OVER (...)`：Spark 对整个分区求值，方言以 `percentile_cont(p) WITHIN GROUP (ORDER BY x) with OVER is not supported in the Spark dialect` 拒绝。请用 `GROUP BY` 计算百分位后再连接回去。`median(x) OVER (...)` 和 `percentile(x, p) OVER (...)` 因同样原因被 StarRocks 拒绝（`not supported with OVER clause`）。
- `percentile_disc(p) WITHIN GROUP (ORDER BY x)`：Spark 返回累积分布首次达到 `p` 的值，类型为 `DOUBLE`，而原生 `percentile_disc` 对某些输入会取另一个值（`1, 2, 3, 4` 的 `percentile_disc(0.5)` 在 Spark 中是 `2.0`，原生是 `3`），因此方言拒绝它，而不是返回不同的值。
- 没有语义等价实现的函数。错误信息会给出原因，例如 `hash` 和 `xxhash64`（Spark 使用 seed 42 且类型规则不同）、`from_json` / `parse_json`（schema 和 VARIANT 语义）、`sha` / `sha1`、`aggregate` / `reduce`、`zip_with`、`skewness` / `kurtosis` / `mode`、`bit_and` / `bit_or` / `bit_xor`、`regr_*`、`initcap`、`arrays_zip`、元素不是 `FLOAT` 或 `DOUBLE` 的 `arrays_overlap` 和 `array_except`（见[浮点 NaN 与负零及结果类型](#浮点-nan-与负零及结果类型)），以及带 seed 的 `rand(seed)` / `random(seed)` / `randn(seed)`。
- 规划器无法去重的 Spark `DISTINCT` 聚合：查询报 `DISTINCT aggregate … was not rewritten`，而不是返回对重复值的聚合结果。检查依据是函数调用本身所带的方言，因此在默认方言中创建的视图照常运行。同一个聚合中的多个 `DISTINCT` `count`、`sum` 或 `array_agg` 调用，例如对常量 `UNION ALL` 的 `count(DISTINCT x), sum(DISTINCT x)`，会被去重（默认方言也一样；早期版本返回 `3, 4` 而不是 `2, 3`），单个 `count(DISTINCT ...)`、`sum(DISTINCT ...)` 以及自身去重的聚合 `array_agg`、`group_concat`、`spark_collect_list` 和 `spark_collect_set` 也会去重。
- StarRocks 有同名函数、但方言没有归类的函数。分析时显式报错，而不是执行 StarRocks 函数并返回不同的结果。Spark 3.5.2 与 StarRocks 共有的每个函数都已归类为改写、拒绝、证明等价或带文档差异接受，因此出现这个错误说明该函数是在本版本之后才加入某一侧的。检查只覆盖在 Spark 方言中解析的语句：在其他方言中创建的视图或物化视图照常运行。

`ADD JAR`、`ADD FILE` 和 `LIST JAR` 为兼容而接受，但会被忽略并给出提示。4.1 分支没有 `SHOW WARNINGS`，因此提示写入 FE 日志。会话中不会注册任何 JAR，因此不能用它来定义临时函数。

## 可接受的语义差异

当 StarRocks 有等价实现但行为不完全相同时，方言采用 StarRocks 语义，不会修改 StarRocks 引擎：

- **DECIMAL 精度和小数位**：对于不带参数的 `DECIMAL`，Spark 默认为 `DECIMAL(10,0)`，并按 Spark 的规则推导中间精度和小数位。方言采用 StarRocks 的精度、小数位和算术规则，因此中间类型和舍入结果可能不同。`avg`、`ceil` 和 `floor` 的结果类型是例外，见[按 Spark 求值的函数](#按-spark-求值的函数)。`DECIMAL` 的 `round` 也是例外，它采用 Spark 的类型（`DECIMAL(7,2)` 的 `round(v, 1)` 是 `DECIMAL(7,1)`）；`DECIMAL` 的一元负号同样例外，保持操作数的类型。
- **Cast 宽松程度**：非常量的 `CAST(string AS INT)` 或 `CAST(string AS BIGINT)` 使用 Spark 的整数解析器：按字节去除首尾空白，最多一个符号，不接受科学计数法，小数部分向零截断（`'1.5'` 变为 `1`，`'1e3'` 变为 `NULL`，`'2147483648'` 转 `INT` 变为 `NULL`）。严格的 ANSI 形式与宽松形式在分析语句时选定，因此视图保持创建它的会话的行为，ANSI 报错文本是 StarRocks 风格的，而不是 Spark 的 `CAST_INVALID_INPUT`。`CAST` 到 `TINYINT` 或 `SMALLINT` 使用同一个 Spark 解析器，因此 `CAST('1.5' AS TINYINT)` 是 `1`，`CAST('128' AS TINYINT)` 是 `NULL`；开启 `spark_ansi_enabled` 时，严格解析器对带小数或超出范围的值报错。`TRY_CAST` 和分析器加入的隐式转换（`'1.5' = 1`）保持 StarRocks 的转换规则（`TRY_CAST('1.5' AS TINYINT)` 在两种方言中都是 `NULL`）。`spark_ansi_enabled` 还把 ANSI 模式映射到 `sql_mode` 的溢出和除零位；除此之外不模拟 Spark 严格的 ANSI 转换行为。开启 `spark_ansi_enabled` 时，严格解析的错误只对表达式被求值的行报出：对（`'abc'`、`'12'`）执行 `case when s rlike '^[0-9]+$' then cast(s as int) else -1 end` 返回 `-1` 和 `12`，不报错，与 Spark 一样，因为只求值被选中的分支。非 ANSI 的基准不受影响，因为宽松解析器返回 `NULL` 而不是报错。类型转换在数值边界和非有限输入上也有差异：`CAST('NaN' AS DOUBLE)`、`CAST('Infinity' AS DOUBLE)` 和 `CAST('-Infinity' AS DOUBLE)` 在 StarRocks 中是 `NULL`，在 Spark 中是 `NaN`/`±Infinity`；超出 `INT`/`BIGINT` 范围或非有限的 `DOUBLE` 或 `FLOAT` 在 StarRocks 中是 `NULL`，在 Spark 中是由实现决定的值（例如 `CAST(1e30 AS INT)` 在 StarRocks 中是 `NULL`，Spark 对 `FLOAT` 的情形返回 `2147483647`）；超出整数范围的 `DECIMAL` 在不开 `spark_ansi_enabled` 时遵循 Spark（见[按 Spark 求值的函数](#按-spark-求值的函数)），开启时为 `NULL`，而 Spark 报 `CAST_OVERFLOW`；超出声明精度的字符串转 `DECIMAL` 在 Spark 中返回 `NULL`，在 StarRocks 中返回饱和值或超宽的值（例如 `CAST('92233720368547758070000' AS DECIMAL(20,4))`）；只有年份的日期字符串如 `CAST('0042' AS DATE)` 在 Spark 中是 `0042-01-01`，在 StarRocks 中是 `NULL`。
- **TIMESTAMP 精度和时区**：`TIMESTAMP`、`TIMESTAMP_LTZ` 和 `TIMESTAMP_NTZ` 映射为 `DATETIME`，后者不带时区。小数秒精度遵循 StarRocks 的 `DATETIME` 类型，而不是 Spark 固定的微秒精度。依赖会话时区的转换使用 `time_zone` 变量；不保留 Spark 的时间戳瞬时语义。
- **最小值的 `abs`**：Spark 方言遵循 Spark，值会回绕：`abs(INT_MIN)` 是 `-2147483648`，`abs(BIGINT_MIN)` 是 `-9223372036854775808`，结果保持参数的类型（`typeof(abs(i))` 是 `int`）。只有默认的 StarRocks 方言返回更宽类型的正值（`BIGINT` 的 `2147483648`）。
- **NULL 数组的 `explode`**：`explode(CAST(NULL AS ARRAY<STRING>))` 在 Spark 中返回零行，在 StarRocks 中报 `table function not support null parameter`。
- **`LARGEINT` 或 `DECIMAL256` 参数的 `pmod`**：Spark 没有这两种类型，因此这样的参数执行 StarRocks 原生函数。其他参数类型都遵循 Spark：字符串参数走二元算术，因此 `pmod(5, '3')` 是 `DOUBLE` 的 `2.0`（非数字字符串为 `NULL`）；`BOOLEAN`、`DATE`、`DATETIME` 或二进制参数在分析时报错，对应 Spark 的 `DATATYPE_MISMATCH`；数值参数保持 Spark 的 `DECIMAL` 结果类型，除数为零返回 `NULL`。
- **年份 1 到 9999 之外的 `from_unixtime`**：Spark 显示为五位年份或公元前年份的负秒数或很大的秒数，在这里是 `NULL`，因为 `DATETIME` 类型表示不了（例如 `from_unixtime(-62167219200)` 在这里是 `NULL`）。
- **夏令时切换附近的两参数 `unix_timestamp` / `to_timestamp`**：在 Spark 3.5 分支所用的 LEGACY 解析器下，两个引擎都遵循 `SimpleDateFormat`：落在春季跳变空隙内的墙上时间为 `NULL`（例如 `Asia/Shanghai` 下的 `to_timestamp('1986-05-04 02:30:00', 'yyyy-MM-dd HH:mm:ss')`），落在秋季重叠区内的墙上时间取标准时间偏移，因此 `unix_timestamp('1986-09-14 01:30:00', 'yyyy-MM-dd HH:mm:ss')` 是 +0800 的时刻 `527016600`，对这个重复的墙上时间，`Z`/`z` 打印 `+0800`/`CST`。已经是 `TIMESTAMP` 的值，例如 `CAST('1986-09-14 01:30:00' AS TIMESTAMP)`，则保持较早的偏移，这是 Java 的 `ZonedDateTime` 在 Spark 转换路径上的做法。在 CORRECTED 策略下，Spark 把空隙时间向后移，对重叠取较早的偏移，因此这些探针仍登记在差异比对工具中。该时区的这些切换发生在 1940–1949 年和 1986–1991 年。
- **`DOUBLE` 或 `FLOAT` 乘积的负零**：乘法是 StarRocks 的乘法，只要有一个操作数为零就返回 `0.0`（为提速跳过乘法），因此对 `0.0` 列，`f * -1`、`-1 * f`、`f * -0.0D` 和 `f * 0.0D * -1` 在这里是 `0.0`，在 Spark 中是 `-0.0`，这样的乘积的除法或其他表达式（`(f * -1) / 3`）也一样。差异只在零的符号可见的地方显现：其文本（`CAST(x AS STRING)`）、`1 / x`（Spark 中为 `-Infinity`）、`atan2` 或 `DISTINCT`（见下一条）。一元负号（`-f`）、列的除法（`f / -1` 是 `-0.0`，与 Spark 相同）和两个常量的乘积（`0.0D * -1`，按 IEEE 乘积折叠）保留符号。同一原因下 `NaN` 或无穷乘以零也是 `0.0`，见[已知差异](#已知差异)。
- **保持 StarRocks 语义的 `NaN` 与 `-0.0` 的键**：`GROUP BY`、`SELECT DISTINCT`、`UNION` / `INTERSECT` / `EXCEPT` 和 `IN` 子查询的键，在 Spark 方言写的查询和在其中创建的视图中遵循 Spark；本版本之前创建的视图读取其 StarRocks SQL，这些键保持 StarRocks 语义（`-0.0` 与 `0.0` 是两组），见 [ANSI 模式](#ansi-模式)中的“视图”。同时也是分组键的聚合参数读的是原值，不是规范化后的键（`collect_list(x) ... GROUP BY x` 保留 `-0.0`）。含 `FLOAT` 或 `DOUBLE` 的 `MAP` 保持 StarRocks 的键；Spark 不允许它作键，或者会规范化它。列与 `NaN` 以外的常量的比较（`x > 1.5`）是 StarRocks 的比较，见[浮点 NaN 与负零及结果类型](#浮点-nan-与负零及结果类型)。
- **负零的 `percentile_cont`**：StarRocks `percentile_cont` 的线性插值会加 `0.0`，因此两个 `-0.0` 之间的百分位是 `0.0`，而 Spark 返回 `-0.0`。
- **`DOUBLE` 负零的 `sum(DISTINCT)` 和 `avg(DISTINCT)`**：`count(DISTINCT x)` 与 Spark 一样把 `0.0` 和 `-0.0` 计为一个值，把所有 `NaN` 计为一个值（见[浮点 NaN 与负零及结果类型](#浮点-nan-与负零及结果类型)）；`sum(DISTINCT x)` 和 `avg(DISTINCT x)` 保持 StarRocks 的集合，单个 `DISTINCT` 聚合时同样把 `0.0` 和 `-0.0` 当作一个值，但查询中有多个 `DISTINCT` 聚合时可能把它们分开。这个差异在差异比对工具中登记为 `dist_double_signed_zero`。
- **`hash` 和 `xxhash64`**：直接拒绝，而不是以不同的值执行，因为 Spark 使用 seed 42 及其自身的类型规则。
- **`array_intersect`**：两种方言都返回去重后的公共元素并保留 NULL，但 Spark 不定义元素顺序，StarRocks 也不保留第一个数组的顺序。
- **`get_json_object`**：嵌套的数组或对象重新序列化为 JSON 返回，`,` 和 `:` 后带空格，因此 `get_json_object('{"a":{"b":[1,2]}}', '$.a')` 返回 `{"b": [1, 2]}`，而 Spark 返回 `{"b":[1,2]}`。标量原样返回。
- **`version()`**：返回 StarRocks 版本号，而不是 Spark 版本号。
- **`localtimestamp()`**：以 `DATETIME` 返回会话的墙上时间，因此 `typeof(localtimestamp())` 是 `timestamp`，而 Spark 返回 `timestamp_ntz`。值与 `now()` 和 `current_timestamp()` 相同。与 Spark 一样，`now`、`current_timestamp` 和 `localtimestamp` 不接受参数：`now(1)` 报 `[WRONG_NUM_ARGS]`，而不是执行 StarRocks 的 `now(precision)`。
- **`timestamp_millis` 与 `timestamp_micros`**：不可用(`UNRESOLVED_ROUTINE`)。`timestamp_seconds` 与数值的 `to_timestamp` 与 Spark 一致：返回自纪元起的秒数(含小数部分，1970 年以前同样如此)，`timestamp_seconds` 与 Spark 一样报 `long overflow`、`Rounding necessary` 或 `Overflow`。小数位多于 9 位的 `DECIMAL` 参数先舍入到 9 位，`Rounding necessary` 按舍入后的值判断。
- **`SELECT DISTINCT` 与聚合的 `typeof`**：`select distinct typeof(count(*)) from t` 报 StarRocks 关于 `DISTINCT` 与聚合同用的错误，与 `select distinct count(*) from t` 相同，而 Spark 返回一行。不带 `DISTINCT` 时，聚合的 `typeof` 与 Spark 一样返回一行。

## 按 Spark 求值的函数

下列函数无法用 StarRocks 表达式复现，方言改为执行一个实现 Spark 规则的后端函数。同名函数在其他方言中保持 StarRocks 行为。`spark_*` 函数是内部后端内置函数：`SHOW FUNCTIONS` 只列出用户定义函数，因此它们出现在 `EXPLAIN` 和查询 profile 中，而不在那里；它们的参数和结果类型不是稳定接口，只应通过 Spark 方言调用。

- `collect_list` 和 `collect_set`（`spark_collect_list`、`spark_collect_set`）：丢弃 NULL 值，空组或全 NULL 组返回空数组。
- `DECIMAL` 的 `avg`：结果为 `DECIMAL(min(p + 4, 38), min(s + 4, 38))`，只在最后一步除法按 HALF_UP 舍入一次。其他参数类型保持 StarRocks 的聚合。
- `p <= 28` 的 `DECIMAL(p, s)` 的 `sum` 和 `avg`（例如 TPC-DS 中所有 `DECIMAL(7,2)` 金额）执行原生 `sum`，`avg` 另加原生 `count`，只检查最终值：`sum` 返回 `DECIMAL(p + 10, s)`，和放不进该类型时为 `NULL`（`try_sum` 和 ANSI 关闭时）或报 `[NUMERIC_VALUE_OUT_OF_RANGE]`（ANSI 开启时）（`spark_decimal_check`）；`avg` 用这个精确的和除以计数一次，按 HALF_UP 舍入到 `DECIMAL(p + 4, s + 4)`（`spark_decimal_divide`），这就是 `spark_avg` 计算的值。空组或全 NULL 组对两者都返回 `NULL`，`typeof` 是 Spark 的类型。由于聚合是原生的，原生优化对它们生效：聚合可以下推到连接下方，带 `sum(v)` 和 `count(v)` 的聚合物化视图可以按更粗的粒度回答 Spark 查询。结果只在单个组超过 10^10 行、正负值混合、且部分和离开 `DECIMAL(p + 10, s)` 又回来时与 Spark 不同；不到 10^10 行时部分和不可能越界，而在越界的情况下，Spark 自己的结果也取决于行如何分到各分区。可能报错的参数保持下一条的行为，使下推的聚合永远不会对连接去掉的行求值：ANSI 模式开启时，指含有按列或按零的 `DECIMAL` 除法、结果类型损失精度（调整前超过 38 位，例如 `DECIMAL(38,10) * DECIMAL(38,10)`）的 `DECIMAL` `+`、`-`、`*` 或 `/`、ANSI 类型转换或其他在 ANSI 模式下报错的函数的参数（`sum(price / quantity)` 保持 `spark_sum`）。精确结果类型不超过 38 位的 `DECIMAL` `+`、`-` 或 `*`，以及精确结果类型同样不超过 38 位的、除以非零常量的 `DECIMAL` 除法不会报错，不计在内，因此 `sum(price - discount)`、`sum((price - discount) / 2)`、`sum(price)` 和 `sum(CASE WHEN ... THEN price END)` 执行原生 `sum`；在所有模式下，含有总会报错的函数（例如用计算出的段号调用 `split_part`）的参数也保持下一条的行为。`DISTINCT` 形式、`PIVOT` 聚合以及存储了 `spark_sum` / `spark_avg` 的已有视图或物化视图保持下一条的行为；现在创建的视图存储原生形式并保留 Spark 类型。
- `p > 28` 的 `DECIMAL` 的 `avg` 和 `sum`、它们的 `DISTINCT` 形式以及带可能报错参数的形式（`spark_avg`、`spark_sum`）溢出时返回 `NULL`：累加器类型为 `DECIMAL(min(p + 10, 38), s)`，因此放不下的和在部分聚合和最终聚合各阶段都保持 `NULL`；累加和放不进该类型，或舍入后的商放不进其结果类型时，`avg` 为 `NULL`。`sum` 返回 `DECIMAL(min(p + 10, 38), s)`；空组或全 NULL 组对两者都返回 `NULL`。这些聚合不下推到连接下方，也不使用物化视图的上卷。精确结果超过最大有限值的 `DOUBLE` 和或平均值在该边界上可能不同：两个引擎的累加顺序不同，因此 Spark 可能溢出到 `Infinity`，而 StarRocks 停在 `1.7976931348623157e+308`，两者都随输入顺序而变；在边界以下，结果在普通浮点舍入的范围内一致。
- `DECIMAL` 的 `ceil` 和 `floor`：结果为 `DECIMAL(min(p - s + 1, 38), 0)`，小数位为 0 时为 `DECIMAL(p, 0)`，按参数自身的数字计算，而不是经过 HALF_EVEN 的转换。`DOUBLE` 参数走 `spark_ceil_double` / `spark_floor_double`：`NaN` 返回 `0`，超出范围的值饱和到 `BIGINT` 边界，与 Spark 一致。整数参数不经过 `DOUBLE` 往返，原样以 `BIGINT` 返回，因此 `ceil(cast(9007199254740993 as bigint))` 保留每一位，`floor(9223372036854775807)` 不溢出，与 Spark 一致。`LARGEINT` 列（Spark 没有的类型）原样以 `LARGEINT` 返回。
- `round`、`bround`，以及带小数位的 `ceil` / `ceiling` / `floor`（`spark_decimal_round`、`spark_double_round`、`spark_round`）：`bround(x, d)` 按 HALF_EVEN 舍入，`round(x, d)` 按 HALF_UP，结果类型与 Spark 相同。`DECIMAL(p, s)` 参数返回 `DECIMAL(min(p - s + 1 + min(s, d), 38), min(s, d))`，`d` 为负时返回 `DECIMAL(min(max(p - s + 1, 1 - d), 38), 0)`，因此 `DECIMAL(7,2)` 的 `bround(v, 1)` 是 `DECIMAL(7,1)`，`bround(1.25, 1)` 是 `1.2`。整数保持其类型：`bround(25, -1)` 是 `20`，溢出时 ANSI 关闭则回绕，开启则报 `[ARITHMETIC_OVERFLOW]`（`bround(2147483647, -1)` 是 `-2147483646`）。`DOUBLE` 或 `FLOAT` 保持其类型。`ceil(x, d)` 和 `floor(x, d)`（Spark 的 `RoundCeil` 和 `RoundFloor`）先像 Spark 那样把 `x` 转为 `DECIMAL`（`TINYINT` 转 `DECIMAL(3,0)`，`SMALLINT` 转 `DECIMAL(5,0)`，`INT` 转 `DECIMAL(10,0)`，`BIGINT` 转 `DECIMAL(20,0)`，`FLOAT` 转 `DECIMAL(14,7)`，`DOUBLE` 转 `DECIMAL(30,15)`），并按同样的类型规则返回 `DECIMAL`，整数和小数位为 0 时也一样：`ceil(125, -1)` 是 `DECIMAL(11,0)` 的 `130`，`ceil(9223372036854775807, -1)` 是 `9223372036854775810`。超出 `DECIMAL(30,15)` 的 `DOUBLE`，例如 `1e300`，ANSI 关闭时为 `NULL`，开启时报 `[NUMERIC_VALUE_OUT_OF_RANGE]`；`NaN` 或 `±Infinity` 为 `NULL`。`ceil` 或 `floor` 的字符串参数先转为 `DECIMAL(38,18)`，因此 `ceil('1.5', 1)` 是 `DECIMAL(22,1)` 的 `1.5`，`ceil(NULL, 1)` 是该类型的 `NULL`。小数位必须是常量整数：`ceil(v, k)` 和 `ceil(v, NULL)` 报 `[NON_FOLDABLE_ARGUMENT]`，列 `k` 的 `round(v, k)` 和 `bround(v, k)` 报 `[DATATYPE_MISMATCH.NON_FOLDABLE_INPUT]`，而 `round(x, NULL)` 和 `bround(x, NULL)` 返回 `NULL`（`round(2.5d, NULL)` 是 `DOUBLE` 的 `NULL`）。`DECIMAL` 的舍入是精确的。放不进 38 位的结果，不论 ANSI 开关都与 Spark 一样报错：`spark_version` 为 3.5 时是 `[DECIMAL_PRECISION_EXCEEDS_MAX_PRECISION]`，4.2 时是 `[NUMERIC_VALUE_OUT_OF_RANGE.WITHOUT_SUGGESTION]`（例如 38 个 9 的 `DECIMAL(38,0)` 对小数位 `-1` 做 `ceil`）。只有 38 位的结果类型会溢出，因此 `DECIMAL(7,2)` 列的 `round(v, 1)` 对条件求值和聚合下推来说仍是普通表达式。视图或物化视图连同结果类型存储这些函数。
- **`DOUBLE` 或 `FLOAT` 的 `round` 的行为变化**：小数位为常量（或省略）时，`round` 现在对 Spark 舍入的十进制形式，即值的 `Double.toString`（`FLOAT` 先扩宽为 `DOUBLE`）舍入，而不是对二进制值舍入，因此 `round(0.285d, 2)` 与 Spark 一样是 `0.29`，早期构建返回 `0.28`（`0.285` 的二进制值是 `0.28499999...`），`round(-0.125d, 2)` 是 `-0.13`。`FLOAT` 的 `round` 返回 `FLOAT`，`1.15f` 的 `round(f, 1)` 是 `1.1`（`1.15f` 是 `1.149999976...`），`NaN` 和 `±Infinity` 原样返回。早期构建能执行的列小数位 `round(x, k)` 现在与 Spark 一样报 `[DATATYPE_MISMATCH.NON_FOLDABLE_INPUT]`，`DECIMAL` 的 `round` 现在执行 `spark_decimal_round`，因此超出 38 位的结果报上一条的溢出错误。早期构建创建的视图在重建之前保持以前的舍入。
- `percentile_approx` 和 `approx_percentile`（`spark_percentile_approx`）：执行 Spark 3.5.2 Greenwald-Khanna 摘要的精确移植（相同的头部缓冲、压缩阈值、合并增量和整数 `targetError` 算术），结果类型遵循 Spark：`INT` 把分位数向零截断，`DECIMAL` 保持其精度和小数位，`DATE` / `TIMESTAMP` 保持自身类型。`ARRAY<DOUBLE>` 百分比返回 `ARRAY<参数类型>`，空百分比数组返回 `NULL`。可选的第三个参数是 Spark 的精度（默认 `10000`，`(0, 2147483647]` 内的常量整数），相对误差为 `1 / accuracy`。与 Spark 一样，百分比必须是 `[0, 1]` 内的常量且不能为 `NULL`，非数值、非日期的参数在分析时报错，支持 `DISTINCT`。`LARGEINT` 参数（Spark 没有的类型）和 `DECIMAL256` 保持原生 `percentile_approx`。对同样的插入与合并序列，摘要与 Spark 相同，但分布式计划可能以不同顺序合并部分状态，因此分位数仍可能在精度界限内不同，这与任何近似聚合一样。从 `DOUBLE` 转回后放不进参数精度的 `DECIMAL` 百分位与 Spark 一样为 `NULL`：`percentile_approx(CAST(99999999999999999 AS DECIMAL(17,0)), 0.5)` 是 `NULL`，`ARRAY` 百分比时只有溢出的那个元素为 `NULL`。转回 `DECIMAL` 时按 Java 17 的 `Double.toString` 形式格式化 `DOUBLE`，Java 17 是 Spark 3.5 运行的 JVM（见下文的 `CAST(... AS STRING)`），因此绝对值至少为 2^53 的数保留 Spark 保留的那一位：`DECIMAL(38,0)` 值如 `2707772172257312768` 的 `percentile_approx` 在两种方言中都是 `2707772172257312800`。Java 19 及以后打印最短往返形式（`2707772172257313000`）；方言在以 Spark 3.5.2 为目标期间固定使用 Java 17 的形式，生产 Spark 运行在 Java 21 上时再切换到最短形式。
- `sqrt`、`asin`、`acos`、`sin`、`cos`、`tan`、`atan`、`sinh`、`cosh`、`tanh`、`cbrt`、`exp`、`pow` / `power`、`atan2`、`cot`、`log(base, value)`、`log2` 以及 `sign` / `signum`：这些函数把 `NaN` 和 `±Infinity` 当作值（`sqrt(-1)` 为 `NaN`，`exp(710)` 为 `Infinity`，`cot(0)` 为 `Infinity`，`log2(0)` 和 `log2(-1)` 为 `NULL`，`log(1, 2)` 为 `Infinity`，`sign(NaN)` 为 `NaN`），而 StarRocks 函数在这些边界返回 `NULL`。`ln` 和 `log10` 已经一致，保持原生函数。
- `pmod`（`spark_pmod`）：消去被除数符号后的余数，`NULL` 参数或除数为零时为 `NULL`，结果类型与 Spark 相同（公共数值类型，或 `DECIMAL` 余数类型）。每个参数只求值一次，因此 `pmod(hash(uuid()), n)` 和 `pmod(cast(rand() * 100 as int) - 50, 7)` 落在 `[0, n)` 内。
- 单参数的 `unix_timestamp` 和 `to_unix_timestamp`（`spark_unix_timestamp`），以及 `from_unixtime`（`spark_from_unixtime`）：1970-01-01 00:00:00 UTC 之前的时刻是负秒数，与 Spark 一样。`time_zone` 设为 `Asia/Shanghai` 时，`unix_timestamp(cast('1960-06-01 12:00:00' as timestamp))` 是 `-302472000`，`unix_timestamp(cast('1960-01-01' as date))` 是 `-315648000`，`unix_timestamp('1969-12-31 23:59:00')` 是 `-28860`，`from_unixtime(-28860)` 是 `1969-12-31 23:59:00`。字符串参数按默认格式 `yyyy-MM-dd HH:mm:ss` 解析，`from_unixtime` 按下文的模式规则格式化。
- `upper`、`ucase`、`lower` 和 `lcase`（`spark_upper`、`spark_lower`）：不论 `lower_upper_support_utf8` 取何值，大小写映射对所有值都按 Unicode 进行，因此 `héllo wörld` 的 `upper(s)` 是 `HÉLLO WÖRLD`，`straße` 的 `upper` 是 `STRASSE`，与 Spark 一样。
- `CAST(... AS STRING)` 以及 `concat`、`||` 和 `concat_ws` 的隐式字符串转换（`spark_bool_to_string`、`spark_double_to_string`、`spark_float_to_string`）：`BOOLEAN` 为 `true` 或 `false`，`DOUBLE` 或 `FLOAT` 按 Java 17（Spark 3.5 的 JVM）的 `Double.toString` / `Float.toString` 输出：至少一位小数，`[1e-3, 1e7)` 之外用科学计数法，因此 `cast(1.0D as string)` 是 `1.0`，`cast(1.0E7D as string)` 是 `1.0E7`，`cast(4.35E-5D as string)` 是 `4.35E-5`，`cast(1.0E23D as string)` 是 `9.999999999999999E22`。其他隐式字符串转换使用同样的文本：`CASE`、`IF`、`coalesce`、`IN` 列表、集合运算列的 `STRING` 结果，以及 `array_join` 的元素（`CASE WHEN true THEN CAST(1 AS FLOAT) ELSE '2' END` 是 `1.0`，`array_join(array(true, false), ', ')` 是 `true, false`）。`TIMESTAMP` 转为字符串时与 Spark 一样去掉小数部分末尾的零（`'$' || TIMESTAMP '1996-09-09 10:11:12.4'` 是 `$1996-09-09 10:11:12.4`，其 `length` 为 21）。`concat_ws` 的 `ARRAY<BOOLEAN>`、`ARRAY<DOUBLE>` 或 `ARRAY<FLOAT>` 参数的元素保持 StarRocks 的输出。
- `DECIMAL` 到 `TINYINT`、`SMALLINT`、`INT` 或 `BIGINT` 的 `CAST`（`spark_decimal_to_*`）：值向零截断，超出范围的值保留低位，与不开 ANSI 模式的 Spark 一样，因此 `CAST(CAST('12345678901.9' AS DECIMAL(20,1)) AS INT)` 是 `-539222987`。开启 `spark_ansi_enabled` 时采用 StarRocks 的转换（见[可接受的语义差异](#可接受的语义差异)）。
- `concat_ws`：每个参数和分隔符只求值一次。
- `split_part`：空分隔符不切分，因此段号为 `1` 或 `-1` 时返回原串，其他段号返回 `''`，任一参数为 NULL 返回 NULL。常量段号 `0` 与 Spark 一样在分析时报错。逐行产生的 `0` 不论 ANSI 开关都与 Spark 一样报 `INVALID_INDEX_OF_ZERO`；把该行挡开的守卫仍然有效：对 `n` 为（`0`、`1`），`case when n = 0 then 'zero' else split_part('a,b', ',', n) end` 是 `zero` 和 `a`，`n <> 0 and split_part(s, ',', n) = 'a'` 不报错。
- 带格式串的 `date_format`、`from_unixtime`、`to_date`、`to_timestamp`、`to_unix_timestamp` 和 `unix_timestamp`：在 `spark_time_parser_policy = 'LEGACY'` 下按 `java.text.SimpleDateFormat` 格式化和解析，规则如下（默认策略使用 `DateTimeFormatter`，见 [Spark 日期模式策略](#spark-日期模式策略-legacy-vs-corrected)），包括 `S`（小数秒位数）、`u` / `D` / `F` / `W` / `Y` / `w`、`a` / `h` / `k` / `K` 以及 `z` / `Z` / `X` 这些模式字母。`y` 年份串遵循同一个解析器：`yy` 输出两位年份，其他个数 N 恰好输出 N 位并补零，因此 2024 年用 `yyyyy` 是 `02024`，999 年用 `yyy`、`yyyy` 和 `yyyyyy` 分别是 `999`、`0999` 和 `000999`。解析消耗同样的数字串，因此 `to_timestamp('000999-02-03', 'yyyyyy-MM-dd')` 是 `0999-02-03`。对于 `date_format`，有精确 MySQL 对应的常量格式串保留原生函数，因此分区列上的 `date_format` 仍可用于分区裁剪；年份串恰好为 2 或 4 个字母的常量格式串也保留原生 `date_format`，其他长度的年份串执行 Spark 后端函数。参数为常量时，规划器能算出与后端和 Spark 相同的值的带格式串 `from_unixtime` 和 `to_date` 会折叠成字面量：格式串只用 `yyyy`、`MM`、`dd`、`HH`、`mm` 和 `ss`，分隔符为 `-`、`/`、`:`、`.`、`_` 和空格，年份在 1900 到 9999 之间，被解析的字符串完全符合格式且是合法日期。因此 `dt = from_unixtime(1700000000, 'yyyyMMdd')` 和 `d = to_date('20231115', 'yyyyMMdd')` 可以裁剪分区；其他常量调用由后端计算。按格式解析从不使用原生函数，而是执行 Spark 后端函数，因为 MySQL 的 `str_to_date` 容忍值没有提供模式的全部字段、接受第 0 年，并把 1970 年之前的时刻截为 `0`：`to_timestamp('2024-01-05', 'yyyy-MM-dd HH:mm:ss')`、`unix_timestamp('2024-01-05', 'yyyy-MM-dd HH:mm:ss')`、`to_date('2024-01-05 xx', 'yyyy-MM-dd HH')`、`to_timestamp('2024-01-5 10:00', 'yyyy-MM-dd HH:mm:ss')` 和 `to_date('0000-01-05', 'yyyy-MM-dd')` 在两种方言中都是 `NULL`。模式同时含年份、月中日以及周或年中日字母时，与 `SimpleDateFormat` 一样，由月中日决定日期，另一个字段只用来与之核对：`to_date('2024-02-29 09', 'yyyy-MM-dd w')`、`to_date('2024-02-29 5', 'yyyy-MM-dd W')`、`to_date('2024-02-29 5', 'yyyy-MM-dd F')` 和 `to_date('2024-02-29 060', 'yyyy-MM-dd DDD')` 都是 `2024-02-29`，而与日期矛盾的值如 `to_date('2024-02-29 200', 'yyyy-MM-dd DDD')` 或 `to_date('2024-02-29 2', 'yyyy-MM-dd u')` 为 `NULL`。只含周年份 `Y` 的模式按周字段构造日期，忽略月和月中日：`to_date('2023-12-31', 'Y-MM-dd')` 是 2023 年第 1 周的第一天 `2023-01-01`，`to_date('2024-02-29', 'Y-MM-dd')` 是 `2023-12-31`。
- 数字的 `to_char` 和 `to_varchar`：按 Spark 的数字格式（`0 9 . D , G $ S MI PR`）格式化，格式无法表示该数值时每个数字位输出 `#`（例如 `##.#`）。与 Spark 3.5 一样只接受数字输入：日期、时间戳或二进制参数在分析时报错。
- `to_json`（`spark_to_json`）：Spark 以默认选项写出的紧凑 JSON 文本。视图读取它与查询相同：`struct(...)` 和 `named_struct(...)` 的字面量字段值在存储的定义中保持其类型（视图中的 `to_json(named_struct('a', 1e20D))` 同样是 `{"a":1.0E20}`；见 [ANSI 模式](#ansi-模式)中的“视图”）。`NULL` 结构体字段被省略（`to_json(named_struct('a', 1, 'b', cast(null as string)))` 是 `{"a":1}`），`NULL` 数组元素或 map 值写为 `null`，`DOUBLE` 或 `FLOAT` 按该 Spark 版本的 Java `Double.toString` / `Float.toString` 写出（`1.0E20`、`1.0E-4`），`NaN` 和无穷写为字符串 `"NaN"`、`"Infinity"` 和 `"-Infinity"`，`DECIMAL` 按 `BigDecimal.toString`（`0E-8`），`DATE` 按 `yyyy-MM-dd`，`DATETIME` 按会话时区的 `yyyy-MM-dd'T'HH:mm:ss.SSSXXX`（`2026-01-02T03:04:05.123+08:00`），二进制按 Base64。map 的键是 Spark 内部值的文本：`DATE` 键是自 1970-01-01 起的天数（`{"20454":1}`），`DATETIME` 键是自纪元起的微秒数。不是结构体、map 或数组的参数报 `[DATATYPE_MISMATCH.INVALID_JSON_SCHEMA]`。默认方言保持 StarRocks 的 `to_json`，返回 `JSON` 类型。
- `format_number`（`spark_format_number`）：按 Java `DecimalFormat` 以美国符号和 HALF_EVEN 舍入格式化。整数 `d` 给出带 `d` 位小数的 `#,###,###,###,###,###,##0`（负的 `d` 返回 `NULL`）；字符串是 `DecimalFormat` 模式（`#`、`0`、`,`、`.`、带引号的字面量、`%`、`‰` 以及 `;` 负数子模式），空字符串是 `d = 0` 的模式。`DECIMAL` 和整数精确舍入（`format_number(2.5, 0)` 是 `2`，`format_number(-0.5, 0)` 是 `-0`）；`DOUBLE` 按其 Java 数字舍入，平局按 Java 的做法由精确二进制值决定（`format_number(1.005D, 2)` 是 `1.00`）；`FLOAT` 先精确扩宽为 `DOUBLE`（`format_number(CAST(0.1 AS FLOAT), 10)` 是 `0.1000000015`）。`NaN` 是 `NaN`，无穷是 `∞` 和 `-∞`。字符串参数报 `[DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE]`。
- `encode`（`spark_encode`）：编码为 `UTF-8`、`US-ASCII`、`ISO-8859-1`、`UTF-16`（带大端字节序标记）、`UTF-16BE`、`UTF-16LE` 或 `UTF-32`。`spark_version` 为 3.5 时字符集名不区分大小写，可以是这七个字符集的 Java 别名（`utf8`、`latin1`、`ascii` 等），字符集无法表示的字符变为 `?`。4.2 时只接受这七个名字（其他名字报 `[INVALID_PARAMETER_VALUE.CHARSET]`），这样的字符报 `[MALFORMED_CHARACTER_CODING]`。
- `map_from_entries`（`spark_map_from_entries`）：按数组顺序从两字段结构体的数组构造 map。`NULL` 数组或 `NULL` 条目返回 `NULL`，`NULL` 键报 `[NULL_MAP_KEY]`，重复键报 `[DUPLICATED_MAP_KEY]`，与 Spark 默认的 `spark.sql.mapKeyDedupPolicy=EXCEPTION` 一样。在两个版本中，`NaN` 键都与之前的 `NaN` 键重复；`-0.0` 键遵循 Spark 版本（见 [4.2 模式的差异](#42-模式的差异)）。
- `map(...)` 和 `map_from_arrays`（`spark_map_from_arrays`）：按参数（数组）顺序构造 map，键的检查与 `map_from_entries` 相同：`NULL` 键报 `[NULL_MAP_KEY]`，重复键在后一个键处报 `[DUPLICATED_MAP_KEY]`（`map(1, 'a', 1, 'b')`，早期构建返回 `{1:"b"}`），重复来自列的行时也一样（`g = 0` 时的 `map(g, 'a', 0, 'b')`）。`map(...)` 的键和值类型是 StarRocks map 构造器的公共类型。`map_from_arrays` 对 `NULL` 键数组或值数组返回 `NULL`，对长度不同的数组报 `The key array and value array of MapData must have the same length.`。`NaN` 键与之前的 `NaN` 键重复；`-0.0` 键遵循 Spark 版本（见 [4.2 模式的差异](#42-模式的差异)）。空的 `map()` 是 StarRocks 构造器。当 Spark 的优化器会折叠时，即每个元素在 Spark 优化器看来都没有副作用时（列、字面量、ANSI 模式之外的 `CAST`，或由这类元素组成的 `array(...)`、`map(...)` 或 `struct(...)`），`array(...)` 构造器的 `size(...)`、`cardinality(...)` 或 `array_size(...)`（以及 `map(...)` 构造器的 `size`/`cardinality`）就是其元素个数，不构造它。分析按真实类型判断，并先做 Spark 之前做的步骤：类型转换给另一种类型的元素加的 `CAST`（ANSI 模式下这个元素就不是无副作用的）、把 `current_date()` 和其他当前时间、当前用户函数当作字面量、`NULL` 的 `CAST`、化简掉与 `NULL` 的算术和只有一个非 `NULL` 参数的 `coalesce`，以及 size 读取列时，把常量元素求值为字面量，并去掉转换到值本来类型的 `CAST`。因此 `INT` 列 `g` 的 `size(map(g, 'a', 0, 'b'))` 在两种模式下都是 `2`，`cardinality(map(cast(null as int), 1))` 是 `1` 且不报错，而 `size(map(d + 0, 1, d + 0, 2))` 会构造 map 并与 Spark 一样报 `[DUPLICATED_MAP_KEY]`，列的函数、一元负号、结构体字段 `s.f` 以及 ANSI 模式下列到另一类型的 `CAST`（`size(map(cast(i as double), 1, d, 2))`，或 `SMALLINT` 列的 `size(map(sm, 'a', 0, 'b'))`，类型转换会把它转为 `INT`）也一样；Spark 求值时会报错的常量（ANSI 溢出、键重复的常量 `map(...)`）在这里同样报错。键本身是 `array(...)`、`map(...)` 或 `struct(...)` 的 map 在 StarRocks 中无法构造，因此其 size 按写下的元素判断：列、字面量和（ANSI 模式之外的）类型转换会折叠（`size(map(struct(d), 1, struct(d), 2))` 是 `2`）；ANSI 模式下要求元素写下的类型相同，否则语句报 `Map key doesn't support type`，而 Spark 返回个数或报 `[DUPLICATED_MAP_KEY]`（已知差异）。构造器被构造时，其元素会被求值，因此元素的 ANSI 错误会报出（`size(array(i / 0))`）。已知差异：被 Spark 合并进查询的子查询或视图的列在 Spark 中保留其定义（`select d + 0 z` 上的 `size(map(z, 1, 0.0D, 2))` 在 Spark 中报错），在这里是列，因此 StarRocks 返回个数。lambda 中的 size，以及与列相邻的、字面量、类型转换、算术、`coalesce` 和当前时间函数以外的常量元素，会构造构造器，除非键重复或为 `NULL`，个数相同。其余情形见[已知差异](#已知差异)。键或值不是常量的构造器的下标 `map(...)[key]` 同样不构造 map，与 Spark 优化器的做法相同：它是 `CASE WHEN key = k1 THEN v1 WHEN key = k2 THEN v2 ... END`，`key` 转为 map 的键类型，因此第一个匹配的键给出值，不做任何检查（`g = 0` 时 `map(g, 'a', 0, 'b')[0]` 是 `a`，`NULL` 键不匹配任何查找，`-0.0` 键能找到 `0.0`，反之亦然，两个版本相同），视图存储这个 `CASE`。全为常量的构造器先构造，并按上文报错（`map(1, 'a', 1, 'b')[g]`），构造器的 `element_at` 和 `try_element_at` 会构造 map 并报错。
- `ARRAY`、`MAP` 或 `STRUCT` 到 `STRING` 的 `CAST`（`spark_complex_to_string`），`TRY_CAST` 也一样：Spark 的文本，`[1, 2, 3]`、`{a -> 1, b -> 2}` 和 `{1, x}`（结构体只写值，不写字段名），任意嵌套深度（`[[1, 2], [3]]`、`[{a -> 1}]`）。`NULL` 元素、map 值或字段写为 `null`，空数组为 `[]`，空 map 为 `{}`，`NULL` 值返回 `NULL`。每个元素按 Spark 把它转为 `STRING` 的方式写出：字符串或二进制原样（不加引号），`DOUBLE` 或 `FLOAT` 按该 Spark 版本的 Java 文本（`1.0E20`、`-0.0`、`NaN`），`DECIMAL` 按 `BigDecimal.toString`（`1.50`、`0E-8`；ANSI 模式开启时 Spark 改写普通形式，见[已知差异](#已知差异)），`DATE` 按 `yyyy-MM-dd`，`TIMESTAMP` 按 `yyyy-MM-dd HH:mm:ss`，小数部分写到最后一个非零位（`2026-01-02 03:04:05.123`），`BOOLEAN` 为 `true` 或 `false`。默认方言仍拒绝这种转换。
- `DOUBLE` 或 `FLOAT` 的一元负号（`negative`）：IEEE 754 取反，因此对 `0.0` 列，`-f` 和 `negative(f)` 与 Spark 一样是 `-0.0`（`-(-f)` 和 `0 - f` 是 `0.0`，`(-f) / 3` 是 `-0.0`）；StarRocks 的 `(-1) * f` 写法返回 `0.0`。默认方言不变。

### 浮点 NaN 与负零及结果类型

方言按 Spark 的方式计算以下各项。这些变化通过视图存储的定义进入视图，定义是 StarRocks 表达式（`CAST`、比较的 `OR`，或 Spark 后端函数），因此早期构建创建的视图在重建之前保持以前的行为。默认方言不变。

- **`DOUBLE` 和 `FLOAT` 的比较**：对于 `=`、`<=>`、`!=`、`<`、`<=`、`>`、`>=`、`IN`、`BETWEEN`、简单 `CASE x WHEN v`、`nullif` 以及构造器的查找 `map(...)[key]`，`NaN` 等于 `NaN` 且大于其他所有值，`-0.0` 等于 `0.0`。两个表达式的比较变成 StarRocks 比较与 `x != x` 检测的组合（`x = y OR (x != x AND y != y)`）；与常量 `NaN` 的比较变成对另一侧的 `NaN` 检测；两个常量的比较被折叠。与其他常量的比较（`x > 1.5`）保持 StarRocks 谓词，因此仍可下推到存储层：对 `NaN` 值它为假，而 Spark 中 `NaN > 1.5` 为真。两张不同表的列的等值比较（连接键，在 `WHERE` 和相关子查询中也一样）比较 `spark_float_key(x) = spark_float_key(y)`，即值的 `BIGINT` 位型，`-0.0` 记为 `0.0`，所有 `NaN` 记为同一个值，因此连接仍是哈希连接，`NaN` 能匹配 `NaN`。
- **`ARRAY` 和 `STRUCT` 的比较**：逐个比较元素或字段，两个 `NULL` 元素相等，`NULL` 元素小于其他所有值，因此 `array(1, NULL) = array(1, NULL)` 为真，`array(1, NULL) < array(1, 2)` 为真；一个数组是另一个数组的前缀时，较短的数组较小；元素中的 `NaN` 和 `-0.0` 按上一条的规则比较。只有整个操作数为 `NULL` 时结果才是 `NULL`。这一规则适用于 `=`、`!=`、`<`、`<=`、`>`、`>=`、`IN` 列表、简单 `CASE x WHEN v` 和 `nullif`，在每一层嵌套中都成立，执行时为 `spark_complex_compare(x, y) = 0`（或 `< 0` 等）。两张不同表的列的等值比较使用 `spark_complex_key(x) = spark_complex_key(y)`，因此连接仍是哈希连接。两个 `STRUCT` 值的 `<`、`<=`、`>`、`>=` 以及 `ARRAY` 或 `STRUCT` 值的 `BETWEEN` 会报错；`MAP` 值的比较在 Spark 中报错，这里保持 StarRocks 的结果。默认方言保持自己的比较：两个数组相同位置的元素都是 `NULL` 时，`=` 的结果是 `NULL`。
- **`DOUBLE` 和 `FLOAT` 的键**（Spark 的 `NormalizeFloatingNumbers`）：`GROUP BY`（包括 `ROLLUP`、`CUBE`、`GROUPING SETS` 和 `PIVOT` 的隐式分组列）、`SELECT DISTINCT`、`UNION`、`INTERSECT`、`EXCEPT` 以及窗口的 `PARTITION BY` 把 `-0.0` 与 `0.0` 归为一组，把所有 `NaN` 归为一组，并输出组值 `0.0` 和 `NaN`（`spark_normalize_floating`）；`count(DISTINCT x)` 同样这样计数（`spark_float_key`）。`IN` 子查询让 `-0.0` 匹配 `0.0`、`NaN` 匹配 `NaN`，只有一侧是 `DOUBLE` 或 `FLOAT` 时也一样。连接的 `USING` 列和 `NATURAL` 连接的列按公共类型（`FLOAT` 与 `DOUBLE`、`INT` 与 `DOUBLE`）同样匹配，连接返回存储的原值，`-0.0` 仍是 `-0.0`。单列的 `NOT IN` 子查询同样匹配，只有一个例外：它是 `WHERE`、`HAVING` 或 `ON` 的一个顶层 `AND` 条件，没有关联条件，且左边引用了列。这时 Spark 使用 null aware anti join，比较存储的值，只把 `NaN` 视为一个值：`WHERE x NOT IN (SELECT -0.0)` 保留 `0.0`（在 Spark 3.5.2 和 4.2.0 上实测；`NOT IN` 列表用 `=` 比较，`0.0 NOT IN (-0.0)` 为假）。默认方言保持自己的键：`-0.0` 与 `0.0` 是两组且不能连接，`NaN` 连接键不匹配。
- **不作为顶层条件的 `IN` 和 `NOT IN` 子查询**：在 `SELECT` 列表、`OR`、`CASE` 等位置，Spark 把它们改写为 existence join，SQL 结果为 `NULL` 时得到 `false`，`x IN (子查询)` 和 `x NOT IN (子查询)` 都是如此；`NOT (x IN (子查询))` 等同于 `x NOT IN (子查询)`。左边是 `NULL` 字面量时结果仍为 `NULL`。留在连接里的 `ON` 条件（读取两侧，或读取外连接、反连接保留行的一侧）不同：Spark 3.5 保留 `NULL`；Spark 4.2 中 `IN` 为 `false`，`NOT IN` 为 `true`；外连接和反连接中左边是常量时，两个版本的 `IN` 都保留 `NULL`，`NOT IN` 都为 `true`。
- **含 `DOUBLE` 或 `FLOAT` 的 `ARRAY` 和 `STRUCT` 的键**：上一条的各种键对这类值按同样的规则处理，任意嵌套层级都是如此。`GROUP BY`、`SELECT DISTINCT` 和集合运算返回规范化后的值，`array(-0.0)` 输出 `[0.0]`（`spark_complex_normalize`）；`count(DISTINCT x)`、`PARTITION BY`、`IN` 子查询、`USING` 和 `NATURAL` 比较 `spark_complex_key(x)`。上一条例外中的 `NOT IN` 子查询保持 StarRocks 的比较，结果与 Spark 相同。不含 `DOUBLE` 或 `FLOAT` 的键保持 StarRocks 的计划。`STRUCT` 的 `PARTITION BY` 和 `STRUCT` 列的 `FULL JOIN ... USING` 会报错。
- **`DOUBLE` 或 `FLOAT` 的 `max`、`min`、`array_max` 和 `array_min`**（`spark_max`、`spark_min`、`spark_array_max`、`spark_array_min`）：`NaN` 是最大值，因此有一个值是 `NaN` 时 `max` 为 `NaN`，`min` 跳过 `NaN`，除非所有值都是 `NaN`；`-0.0` 与 `0.0` 相等时保留先出现的值，跳过 `NULL`。这些聚合不从 zone map 或列统计信息得出（zone map 不含 `NaN`），因此这种列的 `max(x)` 从数据计算。默认方言保持 StarRocks 的 `max` 和 `min`，它们跳过所有 `NaN`（对只有 `NaN` 的组返回 `-1.7976931348623157E308` / `1.7976931348623157E308`，见[已知差异](#已知差异)）。
- **`DOUBLE` 或 `FLOAT` 元素的数组集合函数**（`spark_array_distinct`、`spark_array_intersect`、`spark_array_except`、`spark_arrays_overlap`）：`array_distinct`、`array_union`、`array_intersect`、`array_except` 和 `arrays_overlap` 遵循 Spark 版本。两个版本中所有 `NaN` 都是同一个元素。`spark_version` 为 3.5 时，`-0.0` 和 `0.0` 是两个元素，元素按原样写出（`array_distinct(array(-0.0, 0.0))` 是 `[-0.0, 0.0]`，`arrays_overlap(array(0.0), array(-0.0))` 是 `false`）；4.2 时 `-0.0` 是 `0.0`，结果保存规范化后的值（`array_distinct(array(-0.0, 0.0))` 和 `array_distinct(array(-0.0))` 都是 `[0.0]`），与 Spark 4.2 一样。没有公共元素、两个数组都不为空且其中一个有 `NULL` 元素时，`arrays_overlap` 返回 `NULL`。整数或 `DECIMAL` 数组与 `FLOAT` 或 `DOUBLE` 数组按更宽的类型比较。其他元素类型的 `array_except` 和 `arrays_overlap` 被拒绝；其他元素类型的 `array_distinct`、`array_union` 和 `array_intersect` 保持 StarRocks 的函数。嵌套数组或结构体中的元素不规范化：`array_distinct(array(array(0.0), array(-0.0)))` 保留两个元素，而 Spark 保留一个（已知差异）。
- **`DOUBLE` 或 `FLOAT` 的 `array_contains`、`array_position`、`array_remove` 和 `map_contains_key`**（`spark_array_contains`、`spark_array_position`、`spark_array_remove`）：两个版本中 `NaN` 都等于 `NaN`，`-0.0` 等于 `0.0`（`array_contains(array(NaN), NaN)` 是 `true`，`array_remove(array(NaN, 1.0), NaN)` 是 `[1.0]`）；`array_remove` 按原样保留其他元素。默认方言保持 StarRocks 的函数，它们永远找不到 `NaN`，在 `array_distinct` 中保留每个 `NaN`，并把 `-0.0` 当作 `0.0`。在默认方言中，常量数组还会被规划器折叠，折叠时比较值的位，因此常量的 `array_contains([0.0], -0.0)` 是 `false`，而同样的值放在列里得到 `true`（已知问题，见[已知差异](#已知差异)）。
- **`NaN` 的排序**（两种方言）：`ORDER BY`、带 `ORDER BY` 的 `LIMIT`、窗口的 `ORDER BY`、`sort_array` 和 `array_sort` 把 `NaN` 排在其他所有值之后（`DESC` 时排在最前），并把 `-0.0` 视为等于 `0.0`，与 Spark 一样。早期构建在默认方言中也把 `NaN` 当作 `0` 排序（排在负值和正值之间），含 `NaN` 的数组的 `array_sort` 可能返回未排序的数组。
- **`DOUBLE` 或 `FLOAT` 的 `greatest` 和 `least`**（`spark_greatest`、`spark_least`）：`NaN` 是最大值，`-0.0` 与 `0.0` 相等时保留先出现的参数（`least(-0.0, 0.0)` 是 `-0.0`，`least(0.0, -0.0)` 是 `0.0`），跳过 `NULL` 参数。其他类型保持参数的 `array_max` / `array_min`。
- **`BOOLEAN` 算术**：带 `BOOLEAN` 操作数的 `+`、`-`、`*`、`/`、`%`、`div`、`try_add` 和其他 `try_` 算术报 `[DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES]`（`("BOOLEAN" and "INT")`），两个操作数都是 `BOOLEAN` 时报 `[DATATYPE_MISMATCH.BINARY_OP_WRONG_TYPE]`。`BOOLEAN`、`DATE` 或 `TIMESTAMP` 的一元负号、`abs`、`negative` 和 `positive` 报 `[DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE]`。一元正号 `+x` 被解析器丢弃，因此接受 `BOOLEAN` 的 `+b`。
- **`DATE` 或 `TIMESTAMP` 到数值或 `BOOLEAN` 的 `CAST`**：ANSI 模式关闭时，`DATE` 转数值或 `BOOLEAN` 为 `NULL`；开启时，以及两种模式下的 `TRY_CAST`，报 `[DATATYPE_MISMATCH.CAST_WITH_FUNC_SUGGESTION]`（`BOOLEAN` 为 `CAST_WITH_CONF_SUGGESTION`）。`TIMESTAMP` 是按会话时区自纪元起的秒数，带小数部分：`CAST(ts AS DOUBLE)` 是微秒数除以 `1000000.0`（`Asia/Shanghai` 下 `1969-12-31 23:59:59.999999` 为 `-28800.000001`），`FLOAT` 是该值收窄后的结果，`DECIMAL` 在 `spark_version` 为 3.5 时由该 `DOUBLE` 转换、4.2 时取精确的微秒数，`BOOLEAN` 是微秒数是否不为 `0`（ANSI 模式开启时报 `CAST_WITH_CONF_SUGGESTION`）。StarRocks 的转换是按 `yyyyMMdd` 数字计算的。
- **`CAST(DOUBLE AS FLOAT)`**（`spark_double_to_float`）：超出 `FLOAT` 范围的值与 Java 收窄一样为 `Infinity` 或 `-Infinity`，ANSI 模式开启时也一样；StarRocks 的转换返回 `NULL`。
- **`FLOAT` 算术**：`FLOAT` 操作数（以及 ANSI 模式关闭时 `FLOAT` 与整数）的 `+`、`-`、`*`、`%` 和一元负号与 Spark 一样返回 `FLOAT`：运算在 `DOUBLE` 值上执行，结果按 Java 的方式收窄为 `FLOAT`，因此最大的 `FLOAT` 乘以 `2` 是 `Infinity`，`typeof(f + 1)` 是 `float`。ANSI 模式开启时，`FLOAT` 与整数是 `DOUBLE` 运算，与 Spark 一样。`/` 总是 `DOUBLE`。`FLOAT` 常量转为 `DOUBLE`、`DECIMAL` 或整数时与列一样取其 `FLOAT` 值：`cast(cast(0.1 as float) as double)` 是 `0.10000000149011612`，`cast(0.1 as float) = 0.1D` 是 `false`。`1e-1` 这样的指数字面量与 Spark 一样是 `DOUBLE`。
- **字符串的一元负号**：字符串列的 `-s` 是 `CAST(s AS DOUBLE)` 取反，因此 `-'0'` 是 `-0.0`。
- **结果类型**：`year`、`month`、`day`、`dayofmonth`、`hour`、`minute`、`second` 以及这些字段的 `EXTRACT` / `date_part` 是 `INT`；`EXTRACT(SECOND FROM x)` 和 `date_part('second', x)` 是带秒的小数部分的 `DECIMAL(8,6)`（`5.123456`）；`row_number`、`rank`、`dense_rank` 和 `ntile` 是 `INT`；`grouping` 是 `TINYINT`；`size(NULL)` 是 `INT` 的 `-1`；`CAST('0' AS BIGINT) + 1` 是 `BIGINT`。`INT` 结果溢出时与 Spark 一样回绕（第二行的 `row_number() OVER (...) * 2147483647` 是 `-2`）。视图和 `CREATE TABLE AS SELECT` 存储这些类型。

- `months_between`（`spark_months_between`）：计算两个时间戳之间的完整日历月数，再把剩余的天数和时刻按 31 天一个月的比例作为小数加上。两个参数是同一个月中日，或都是各自月份的最后一天（包括二月）时，结果是整月数。可选的第三个参数 `roundOff`（默认 `true`）把结果舍入到 8 位小数，`false` 返回未舍入的值。结果是 `DOUBLE`，任一参数为 NULL 返回 NULL，第三个参数必须是 `BOOLEAN`：整数或字符串与 Spark 一样在分析时报错。

这些函数的以下差异作为接受项：

- 格式串是列时逐行编译，不支持的模式字母报 Spark 的错误。
- `z` 模式字母输出会话时区的缩写，取自平台时区数据库的命名；对部署时区以外的时区，缩写可能与 Java 输出的不同，并且 `zzzz` 输出缩写而不是 Java 的长时区名。
- 在 `spark_time_parser_policy = 'LEGACY'` 下，`S` 模式字母是毫秒数，并按字母个数补零，与 Spark 的 LEGACY 解析器一致，因此 `...123456` 的 `DATETIME` 值在 `ss.SSSSSS` 下输出 `.000123`；默认策略下输出 `.123456`。见 [Spark 日期模式策略](#spark-日期模式策略-legacy-vs-corrected)。
- 在格里高利历切换前后，Spark `LEGACY` 按儒略历与格里高利历混合的日历推导日历字段，StarRocks 用外推的格里高利历，因此星期、周和年中日字母可能不同。实测（字面量时间戳的 `date_format`，`Asia/Shanghai`）：0999-02-09 在 StarRocks 中 `E` = `Sat`、`u` = `6`，在 Spark `LEGACY` 中是 `Thu` 和 `4`；1582-10-04 在 StarRocks 中 `E` = `Mon`、`w` = `41`、`W` = `2`、`u` = `1`，在 Spark `LEGACY` 中是 `Thu`、`40`、`1`、`4`；1582-10-15 在 StarRocks 中 `w` = `42`、`W` = `3`、`F` = `3`、`D` = `288`，在 Spark `LEGACY` 中是 `40`、`1`、`1`、`278`。在 Spark 默认的 `CORRECTED` 策略下，两个引擎在这些字段上一致（0999-02-09 是 `Sat`，1582-10-04 是 `Mon`，1582-10-15 是 `Fri`/`288`），但 `CORRECTED` 直接拒绝 `LEGACY` 才有的字母 `w`、`W`、`F` 和 `u`。
- 对于时区第一次切换之前的时间戳，`z` 和 `Z` 输出平台时区数据库中该会话时区的历史数据（`Asia/Shanghai` 为 `LMT` 和 `+0805`），而 Spark 输出当前的缩写和偏移（`CST` 和 `+0800`）。这与上面 `zzzz` 长名的差异是两回事。
- `DECIMAL256` 值的 `to_char` 被拒绝，因为 Spark 3.5 没有该类型。
- 带第二个参数（选项 map，例如 `timestampFormat`）的 `to_json` 被拒绝。Spark 会应用这些选项。
- `to_json` 与 Spark 一样写出不带空格的嵌套 JSON，而 `get_json_object` 和 `json_tuple` 返回的嵌套对象或数组仍重新序列化并带空格（见[可接受的语义差异](#可接受的语义差异)），因此两者对同一个值的格式可能不同。
- `format_number` 拒绝指数模式字符 `E` 和货币符号 `¤`。`DECIMAL` 值最多格式化 10000 位小数；更大的 `d` 报错。`DOUBLE` 或整数与 Java 一样最多保留 340 位小数。
- `encode` 只支持上面七个字符集。`spark_version` 为 3.5 时，Spark 还接受任何其他 Java 字符集，例如 `encode('中', 'GBK')`；方言对它报错，而不是返回不同的字节。
- `map_from_entries`、`map(...)` 和 `map_from_arrays` 不支持 `spark.sql.mapKeyDedupPolicy=LAST_WIN`：重复键总是报错。
- 通过子查询或 CTE 的列读取的 `map(...)` 构造器的查找 `m[key]`，例如 `SELECT m[0] FROM (SELECT map(g, 'a', 0, 'b') m FROM t)`，会构造 map 并对重复键报 `[DUPLICATED_MAP_KEY]`；Spark 的优化器先合并子查询，再按上文 `map(...)[key]` 的方式化简查找，因此返回 `a`。`NaN` 查找键能找到 `NaN` 键，与 Spark 一样。
- 带 `INTERVAL` 元素的 `ARRAY`、`MAP` 或 `STRUCT` 到 `STRING` 的 `CAST` 不可用：StarRocks 没有区间类型（Spark 写出 `[INTERVAL '1' DAY]`）。`DECIMAL` 到 `STRING` 的标量 `CAST` 保持 StarRocks 的文本（`0.00000000`），而复杂值中的元素和 Spark 在调整指数低于 -6 时写出 `BigDecimal.toString`（`0E-8`）。
- 组合式的 Spark 专有改写 `acosh`、`asinh`、`atanh`、`expm1`、`log1p`、`sec`、`csc` 和 `hypot` 在后端执行 Spark 3.5.2 的公式，现已与 Spark 的 `NaN`、`±Infinity` 和定义域边界结果一致（`acosh(0.5)` 为 `NaN`，`atanh(1)` 为 `Infinity`，`expm1(710)` 为 `Infinity`，`sec(NaN)` 为 `NaN`，`csc(0)` 为 `Infinity`，`hypot(Infinity, NaN)` 为 `Infinity`，`log1p(x)` 在 `x <= -1` 时为 `NULL`）。`NaN` 的比较、排序和分组遵循 Spark（见[浮点 NaN 与负零及结果类型](#浮点-nan-与负零及结果类型)）。
- 默认的 StarRocks 方言保留自身的结果类型（`sign` 返回 `FLOAT`，`DECIMAL` 的 `ceil` / `floor` 返回 `BIGINT`）。在 Spark 方言下，类型与 Spark 3.5.2 一致：`sign` 对任何参数类型都返回 `DOUBLE`，整数的 `ceil` / `floor` 返回 `BIGINT`，`DECIMAL` 参数按 Spark 的精度和小数位规则处理（例如 `ceil(1.5)` 为 `DECIMAL(2,0)`，`ceil(DECIMAL(10,2))` 为 `DECIMAL(9,0)`）。

### Spark 日期模式策略 (LEGACY vs CORRECTED)

`date_format`、带格式的 `from_unixtime`、日期或时间戳的 `to_char`（4.2），以及带格式的 `to_date`、`to_timestamp`、`try_to_date`、`try_to_timestamp`、`to_unix_timestamp` 和 `unix_timestamp` 遵循 `spark_time_parser_policy`（`spark.sql.legacy.timeParserPolicy`）。其默认值与 Spark 相同：3.5 为 `EXCEPTION`，4.2 为 `CORRECTED`。这两种策略都使用 Spark 的 `java.time.format.DateTimeFormatter` 规则；`LEGACY` 使用上文各函数中描述的 `java.text.SimpleDateFormat` 规则。需要此前 StarRocks 行为（`LEGACY` 规则，本版本之前只有这一种）的会话执行 `SET spark.sql.legacy.timeParserPolicy = LEGACY`（或 `SET spark_time_parser_policy = 'LEGACY'`）。视图使用创建时存储的策略。

| 方面 | `LEGACY` | `CORRECTED` 与 `EXCEPTION`（默认） |
| --- | --- | --- |
| `S` 小数秒 | 毫秒数按字母个数补零：`...123456` 的 `SSSSSS` 是 `000123`；用 `ss.SSSSSS` 解析 `12.1` 得到 `.001` | 小数部分的前 N 位：`S` 是 `1`，`SSSSSS` 是 `123456`；解析时把 1 到 N 位数字读作小数（`12.1` 是 `.1`） |
| 可选段 `[ ]` | 原样的方括号 | 可选：`to_timestamp('2019-10-06 10:11', 'yyyy-MM-dd HH:mm[:ss.SSSSSS]')` 可以解析 |
| 解析 | 跳过前导空格，忽略尾随文本，数值字段任意宽度，`yy` 落在从 80 年前起的 100 年内 | 整个字符串必须匹配，`MM`/`dd`/`HH` 恰好两位，`yyyy` 恰好四位（更多位需带符号），`yy` 为 2000..2099，紧跟在可变宽度字段之后且没有分隔符的字段保持其宽度（`yyyyMMdd`），无效值与相互冲突的字段（`HH` 与 `a`、`DDD` 与 `MM-dd`）都不成立 |
| 时区 | `z`、`Z`、`X` | 另有 `x`、`O`、`VV`、`ZZZZ`（`GMT+08:00`）、`ZZZZZ`；`z` 可解析时区 id 和常见的短名（`PST`、`CST`：America/Chicago、`JST` 等），`zzzz` 可解析常见的长名（`China Standard Time`） |
| `Q`、`q` 季度 | 拒绝 | 仅用于格式化（`2`、`02`、`Q2`、`2nd quarter`） |
| `F` | 月中的周 | 3.5：月内对齐的星期几（2024-02-29 是 `1`）；4.2：月内对齐的周（`5`） |
| `Y`、`w`、`W`、`u`、`e`、`c`，过长的样式（`MMMMM`、`EEEEE`、`ddd`、7 个或更多 `y`、10 个或更多 `S` 等），`#`、`{`、`}`，没有 `[` 的 `]` | SimpleDateFormat 接受的照常接受 | SimpleDateFormat 接受该模式时报 `[INCONSISTENT_BEHAVIOR_CROSS_VERSION.DATETIME_PATTERN_RECOGNITION]`，否则报 Spark 的模式错误（3.5：`Illegal pattern character: Q`；4.2：`[INVALID_DATETIME_PATTERN.*]`） |
| 解析时的 `E`、`F`、`q`、`Q` | 接受 | 按上一行拒绝 |
| 解析器拒绝的值 | `NULL`，ANSI 下报 `[CANNOT_PARSE_TIMESTAMP]` | `CORRECTED` 下相同；`EXCEPTION` 下，若 `LEGACY` 解析器能解析该值，则在所有模式下（包括 `try_to_timestamp`）报 `[INCONSISTENT_BEHAVIOR_CROSS_VERSION.PARSE_DATETIME_BY_NEW_PARSER]`，例如 `to_timestamp('2024-01-05 xx', 'yyyy-MM-dd')` |

`CORRECTED` 与 `EXCEPTION` 下仍有的差异：解析或格式化出的值超出 1..9999 年时为 `NULL`（Spark 返回 `+10000-01-01` 或 0 年的值）；上述常见名称之外的时区名无法解析，StarRocks 中没有长名的时区，其 `zzzz` 输出缩写；`v` 和 `g` 被拒绝。一参的 `unix_timestamp(string)` 和 `to_unix_timestamp(string)` 同样按策略解析 `yyyy-MM-dd HH:mm:ss`，与 Spark 一致。与 Spark 相同，常量格式串在读取任何行之前就会检查。

## 已知差异

以下差异在本版本中已知并被接受。每条写明现象、适用范围（Spark 方言、默认 StarRocks 方言或两者）、原因，以及已验证的规避办法（如有）。前面各节已列出的差异，例如乘积的负零或 ANSI 模式的边界，这里不再重复。

- **原生哈希、序列化与 exchange 中的浮点键。**
  *现象*：在默认方言中，`-0.0` 与 `0.0` 是 `GROUP BY` 和 `SELECT DISTINCT` 的两个组，等值连接不能匹配它们，位型不同的两个 `NaN` 是两个键。对这类值做窗口 `PARTITION BY` 时，`-0.0` 与 `0.0` 可能进入同一个分区，也可能进入两个分区，取决于并行度：哈希分发把它们分开，而把它们视为相等的排序在同一个实例内会把它们合并。同样的原因，这类值的 `count(DISTINCT x)` 的结果可能随执行计划而变。
  *适用范围*：默认方言，以及 Spark 方言中保持 StarRocks 键的部分：含 `DOUBLE` 或 `FLOAT` 的 `MAP` 值，以及本版本之前创建的视图（见[可接受的语义差异](#可接受的语义差异)）。
  *原因*：哈希、序列化和 exchange 分区使用 `DOUBLE` 或 `FLOAT` 值的位型，而排序比较器把 `-0.0` 视为 `0.0`、把所有 `NaN` 视为一个值（见[浮点 NaN 与负零及结果类型](#浮点-nan-与负零及结果类型)）。在原生引擎中统一两者的工作已暂缓。
- **默认方言中没有有限值的组的 `max` 和 `min`。**
  *现象*：值全为 `NaN` 的组，`max(x)` 是 `-1.7976931348623157E308`，`min(x)` 是 `1.7976931348623157E308`；只有 `-Infinity` 的组，或只有 `NaN` 和 `-Infinity` 的组，`max(x)` 是 `-1.7976931348623157E308` 而不是 `-Infinity`。
  *适用范围*：默认方言。Spark 方言执行 `spark_max` 和 `spark_min`，与 Spark 一样返回 `NaN` 和 `-Infinity`。
  *原因*：原生聚合从相反符号的最大有限值开始累计，并跳过 `NaN`。
  *规避办法*：在 Spark 方言中执行该聚合。
- **默认方言中 `array_contains`、`array_position` 和 `array_remove` 的常量折叠。**
  *现象*：参数为常量时，`array_contains([cast(0 as double)], -cast(0 as double))` 是 `0`，`array_remove([cast(0 as double), 1.0], -cast(0 as double))` 保留 `0`，而同样的值从列读取时得到 `1` 并被删除。常量 `NaN` 能在常量数组中找到，列中的 `NaN` 找不到。
  *适用范围*：默认方言。Spark 方言执行 `spark_array_contains`、`spark_array_position` 和 `spark_array_remove`，规划器不折叠它们。
  *原因*：规划器折叠这三个函数时按值的位比较（`-0.0` 不等于 `0.0`，`NaN` 等于 `NaN`），而后端用 `==` 比较（两种情形都相反）。
  *规避办法*：使用 Spark 方言，或从列读取这些值。
- **ANSI 模式下 `ARRAY`、`MAP` 或 `STRUCT` 中零值 `DECIMAL` 转 `STRING` 的文本。**
  *现象*：`cast(array(cast(0 as decimal(10,8))) as string)` 是 `[0E-8]`，`cast(named_struct('a', cast(0.0000001 as decimal(20,10))) as string)` 是 `{1.000E-7}`；ANSI 模式开启时，Spark 写出普通形式 `[0.00000000]` 和 `{0.0000001000}`。ANSI 模式关闭时两者都写 `BigDecimal.toString`。
  *适用范围*：开启 `spark_ansi_enabled` 的 Spark 方言（`spark_version` 4.2 的默认设置）。
  *原因*：`spark_complex_to_string` 总是写 `BigDecimal.toString`；Spark 在 ANSI 模式下改用普通字符串。`DECIMAL` 到 `STRING` 的标量 `CAST` 保持 StarRocks 的文本（`0.00000000`），即 ANSI 的形式。
  *规避办法*：先把元素转为 `STRING`：`cast(array(cast(v as string)) as string)` 是 `[0.00000000]`，与开启 ANSI 模式的 Spark 相同。
- **默认方言中为常量表达式的 `percentile_cont` 或 `percentile_disc` 百分比（已知风险）。**
  *现象*：在默认 StarRocks 方言中，`percentile_cont(x, p)` 或 `percentile_disc(x, p)` 的 `p` 是字面量以外的常量表达式（例如 `pi() / 2`），且其值在 `[0, 1]` 之外（或为 `NaN`）时，可能导致后端进程崩溃，而不是报错。
  *适用范围*：默认方言。Spark 方言在分析语句时对字面量或可折叠的百分比求值，越界时报 Spark 的错误，折叠不了的常量直接拒绝，这样的百分比不会到达后端。
  *原因*：原生聚合不检查规划器没有折叠成字面量的百分比。
  *规避办法*：百分比只写字面量。
- **Spark 方言折叠不了的百分比。**
  *现象*：`percentile_cont(sqrt(0.25)) WITHIN GROUP (ORDER BY x)` 和 `percentile(x, abs(-0.5))` 报 `Spark SQL syntax is not supported yet: percentile_cont with a percentage that is a constant expression the Spark dialect cannot fold at analysis time`，而 Spark 会折叠百分比并执行查询（对值 `1`、`2` 得 `1.5`）。`percentile(x, p)` 越界时，报错里的函数名打印为 `percentile_cont(...)`，Spark 打印 `percentile(x, p, 1)`；错误类相同。
  *适用范围*：Spark 方言。
  *原因*：方言只从字面量、类型转换、算术、字符串、`pi()` 和 `e()` 折叠百分比；其他函数不在分析时求值，而把它交给原生聚合并不安全（见上一条）。
  *规避办法*：百分比只写字面量。
- **Spark 4.2 ANSI 模式下集合运算的隐式转换。**
  *现象*：`UNION` 或 `UNION ALL` 的一个分支在某个位置是字符串列、另一个分支在同一位置是数值列时，例如 `SELECT map(1, 2), 'str' UNION ALL SELECT map(3, 4), 1`，开启 ANSI 模式的 Spark 4.2 把字符串转为 `BIGINT`，对 `'str'` 报 `[CAST_INVALID_INPUT]`；方言按 StarRocks 求出的分支公共类型执行查询。
  *适用范围*：`spark_version` 为 4.2 且开启 ANSI 模式的 Spark 方言。
  *原因*：集合运算的公共类型由 StarRocks 分析器计算，不应用 Spark 的 ANSI 类型转换规则。
  *规避办法*：把每个分支的列显式转换为想要的类型。
- **`CREATE VIEW` 自动别名检查的两种情形。**
  *现象*：结构体字段 `s.a` 的 `CREATE VIEW v AS SELECT cast(s.a AS STRING) FROM t` 被接受，而 Spark 报 `[CREATE_PERMANENT_VIEW_WITHOUT_ALIAS]`。显式列名恰好写成生成名本身的 CTE，例如 ``WITH c (`(id + 1)`) AS (SELECT id + 1 FROM t) SELECT * FROM c``，被拒绝，而 Spark 接受。
  *适用范围*：Spark 方言中关闭 `spark_allow_auto_generated_alias_for_view`（默认）时的 `CREATE VIEW`。
  *原因*：解析树分不出结构体字段 `s.a` 和带表名的列 `t.a`；分析器会把 CTE 查询的输出名填进 CTE 的列名，因此与生成名相同的自有列名无法区分。
  *规避办法*：按 Spark 的建议给表达式起别名。
- **视图中不带库名的函数。**
  *现象*：Spark 视图不带库名调用其所在数据库的用户定义函数，例如 `my_udf(x)`，从当前数据库为另一个库的会话查询该视图时，可能解析不到这个函数。不带库名的表会解析到创建视图时所在的数据库。
  *适用范围*：在 Spark 方言中创建的视图。
  *原因*：读取视图时，方言只给表名补上视图所在的数据库，不给函数名补。
  *规避办法*：在视图所在的数据库中查询视图。
- **外部 Catalog 中的视图。**
  *现象*：在能存储视图的外部 Catalog（例如 Iceberg Catalog）中用 Spark 方言创建的视图不保存 Spark 原文和设置。它存储分析后查询的 StarRocks SQL，按 StarRocks 语义读取，带有本版本之前创建的视图的那些差异（见 [ANSI 模式](#ansi-模式)中的“视图”）。
  *适用范围*：Spark 方言，外部 Catalog。
  *原因*：外部 Catalog 的视图通过连接器的视图定义写入，其中没有存放 Spark 原文的字段。
- **`NaN` 或无穷乘以零。**
  *现象*：`DOUBLE` 或 `FLOAT` 的 `x` 为 `NaN`、`Infinity` 或 `-Infinity` 时，`x * 0` 是 `0.0`，`cast('Infinity' as double) * 0` 也是；Spark 与 IEEE 754 一样返回 `NaN`。
  *适用范围*：两种方言，ANSI 模式开启或关闭都一样。差异比对工具中登记为 `nz_nan_mul_zero`。
  *原因*：乘法遇到零操作数时不做乘法直接返回 `0`，与乘积负零的原因相同（见[可接受的语义差异](#可接受的语义差异)）。出于性能考虑保留这个捷径。
- **外部 Parquet 表 `STRUCT` 字段的统计信息含 `NaN`（已知风险，未证实）。**
  *现象*：`STRUCT` 列中 `DOUBLE` 或 `FLOAT` 字段上的条件，例如 `s.x > 1.5`，会按 Parquet 文件为行组存储的最小值和最大值求值。如果写文件的程序把 `NaN` 存为最大值，含匹配行的行组可能被跳过，其行会从结果中缺失。尚未复现。
  *适用范围*：Parquet 格式的外部表，两种方言。原生表不受影响：原生 `STRUCT` 列没有 zone map。
  *原因*：Parquet 读取器把 `s.x OP 常量` 转成字段上的谓词，按统计信息过滤行组，没有对 `NaN` 做特殊处理。
  *规避办法*：没有验证过的办法。如果这类字段的数据可能含 `NaN`，请用全量读取核对这些条件的结果。
- **`spark_unsupported_behavior` 不起作用。**
  *现象*：该变量接受任意文本，但不论取何值，不支持的功能总是报错。
  *适用范围*：Spark 方言。
  *原因*：该变量是保留变量，没有代码读取它。保留它是为了不让已有的 `SET` 脚本报错。
  *规避办法*：不需要。
- **构造器 `size` 的其余情形。**
  *现象*：除了[按 Spark 求值的函数](#按-spark-求值的函数)中 `map(...)` 一条所述的两种差异（被 Spark 合并进查询的子查询或视图的列，以及键本身是 `array(...)`、`map(...)` 或 `struct(...)` 的 map）之外，在以下情形中方言会构造构造器，而 Spark 会折叠：与列相邻、Spark 会折叠成常量的函数（例如 `abs(-1)` 或 `coalesce(1, 2)`），ANSI 模式下转为其他类型的字符串常量，lambda 中的 `size`，语句解析后被复制的 `size` 调用，以及 Spark 传播进查询的子查询常量列。个数相同；只有键重复或为 `NULL` 时结果才不同，此时方言报 `[DUPLICATED_MAP_KEY]` 或 `[NULL_MAP_KEY]`，而 Spark 返回个数。
  *适用范围*：Spark 方言。
  *原因*：方言只复现 `map(...)` 一条中描述的 Spark 优化器折叠步骤。
  *规避办法*：把键或元素写成字面量，或写成不带函数的列。
- **带表达式的 `LIMIT` 和 `OFFSET`。**
  *现象*：`LIMIT 3 OFFSET 2 + 3` 这样的常量表达式报 `not supported: OFFSET with a non-literal value`，而 Spark 会折叠并执行查询。列、`NULL`、字符串或 `DECIMAL`（`OFFSET id`、`LIMIT null`、`OFFSET '2'`、`OFFSET 1.5`）两边都拒绝，这里报上面的信息，Spark 报 `[INVALID_LIMIT_LIKE_EXPRESSION.*]`。负数、`INT` 以外类型的整数字面量（`LIMIT 1L`）以及 `LIMIT` 与 `OFFSET` 之和超过 `2147483647` 报 Spark 的错误。
  *适用范围*：Spark 方言。
  *原因*：方言在解析语句时把 `LIMIT` 和 `OFFSET` 当作整数字面量读取。
  *规避办法*：把算好的值写成字面量。
- **StarRocks catalog 中 `CREATE TABLE` 的第一列。**
  *现象*：`CREATE TABLE t (f DOUBLE, id INT)`、`CREATE TABLE t (m MAP<INT, INT>, id INT)` 等第一列为 `FLOAT`、`DOUBLE`、
  `ARRAY`、`MAP`、`STRUCT`、`JSON` 或其他不能作排序键的类型的表，无论是否带 `USING parquet`，都报
  `Data type of first column cannot be DOUBLE`（或相应类型）；Spark 可以建表。换一个类型的列放在第一列（如
  `CREATE TABLE t (id INT, f DOUBLE)`）即可建表。
  *适用范围*：Spark 方言和默认方言中 StarRocks catalog 的表。外部 catalog（Hive、Iceberg）的表不受影响。
  *原因*：StarRocks 原生表按由前几列组成的键排序存放数据，这些类型不能作为键的一部分。
  *规避办法*：把其他类型的列（例如 `id`）放在第一列，查询时按需要的顺序选列（或通过视图）。
- **`DOUBLE` 或 `FLOAT` 表达式的 `CREATE TABLE ... AS SELECT`。**
  *现象*：在 StarRocks catalog 中，`CREATE TABLE ... AS SELECT` 为 `DOUBLE` 或 `FLOAT` 表达式建的列是
  `DECIMAL(38,9)`，Spark 建的是 `DOUBLE`。例如执行 `CREATE TABLE c AS SELECT 1 AS id, c1 FROM VALUES (1.5D) t(c1)`
  后，`typeof(c1)` 为 `decimal(38,9)`（Spark 为 `double`），插入的 `1.23456789012D` 读回为 `1.234567890`，插入
  `CAST('NaN' AS DOUBLE)` 或超出 `DECIMAL(38,9)` 的值报 `Insert has filtered data`。
  *适用范围*：Spark 方言和默认方言中 StarRocks catalog 的表。
  *原因*：`CREATE TABLE ... AS SELECT` 推导原生表的列类型时，要让任何一列都能作排序键，而浮点类型不能作键。
  *规避办法*：先用显式列清单建表（`CREATE TABLE c (id INT, c1 DOUBLE)`，第一列用能作键的类型），再用
  `INSERT INTO c SELECT ...` 写入。
- **连接一侧的第二个 `USING` 同名列。**
  *现象*：`JOIN ... USING (a)` 的一侧已经有两个 `a` 列时，例如 `m1 JOIN m2 ON m1.b = m2.b JOIN m3 USING (a)`，连接以第一个
  （`m1.a`）作键，另一个（`m2.a`）不出现在 `SELECT *` 中；Spark 会列出它。`m2.a` 和 `m2.*` 仍能取到它。两侧的键列（包括
  嵌套的 `USING` 和 `NATURAL` 连接）可以用限定名（`m3.a`）引用，并出现在限定的星号中，与 Spark 一致。
  *适用范围*：Spark 方言和默认方言。
  *原因*：不限定的 `a` 必须解析为合并后的键列，所以分析器只为限定名保留同名的另一列。
  *规避办法*：用限定名选取该列。
- **`HAVING` 之上的 `ORDER BY` 引用聚合内的列。**
  *现象*：`SELECT SUM(col2) FROM v1 JOIN v2 USING (col1) GROUP BY v1.col1 HAVING MAX(v2.col1) > 5 ORDER BY MAX(v2.col1)`
  在方言中按聚合排序返回结果，而 Spark 4.2.0 报 `UNRESOLVED_COLUMN.WITH_SUGGESTION`（或 `UNSUPPORTED_EXPR_FOR_OPERATOR`），
  因为其分析器不解析 `HAVING` 之上 `ORDER BY` 中聚合内的列。
  *适用范围*：Spark 方言。
  *原因*：StarRocks 不论有无 `HAVING`，都按 `FROM` 子句解析 `ORDER BY`。
  *规避办法*：无需规避。
- **Spark 4.2 下按聚合排序的、聚合上的窗口函数。**
  *现象*：含聚合上的窗口函数（`SUM(SUM(col1)) OVER (...)`）或与分组列并列的窗口函数、并按聚合或分组表达式排序的查询，
  例如 `SELECT col1 % 2, SUM(col1), SUM(SUM(col1)) OVER (PARTITION BY col1 % 2) FROM t GROUP BY col1, col1 % 2 ORDER BY SUM(col1)`，
  在方言中返回结果，而 Spark 4.2.0 报 `UNSUPPORTED_EXPR_FOR_OPERATOR` 或 `UNRESOLVED_COLUMN.WITH_SUGGESTION`
  （Spark 3.5.2 可以执行）。
  *适用范围*：`spark_version = 4.2` 的 Spark 方言。
  *原因*：Spark 4.2 分析器的限制，方言不复现。
  *规避办法*：无需处理。
- **不检查是否为 `BOOLEAN` 的 `FILTER` 条件。**
  *现象*：`count(*) FILTER (WHERE c)`，以及 `FILTER` 保留 StarRocks `<agg>_if` 组合子的聚合（如 `first`、`last`、
  `any_value`、`collect_list`、`collect_set`），条件不是 `BOOLEAN` 时不报 Spark 的
  `INVALID_AGGREGATE_FILTER.NOT_BOOLEAN`（3.5：`FILTER expression is not of type boolean`）：条件被转换，或按 StarRocks
  的报错拒绝。其余聚合报 Spark 的错误。
  *适用范围*：Spark 方言。
  *原因*：组合子把条件当作普通参数。
  *规避办法*：写成 `BOOLEAN` 条件，例如 `c = 'true'`。
- **`GROUP BY a, b GROUPING SETS (...)` 中不属于任何分组集的列。**
  *现象*：`SELECT a, b, c, count(d) FROM t GROUP BY a, b, c GROUPING SETS ((a))` 报
  `... must be an aggregate expression or appear in GROUP BY` 被拒绝；Spark 对 `b`、`c` 返回 `NULL`。
  *适用范围*：Spark 方言。
  *原因*：StarRocks 只按分组集里的列分组。
  *规避办法*：对不属于任何分组集的列，选 `CAST(NULL AS <type>) AS b`。
- **`HAVING` 或 `ORDER BY` 中的 `GROUPING` 与 `GROUPING_ID`。**
  *现象*：`... GROUP BY CUBE(course, year) HAVING GROUPING(year) = 1`、`ORDER BY GROUPING(course)` 以及 `grouping__id`
  的同样用法分别报
  `HAVING clause cannot contain grouping`、`ORDER BY clause cannot contain grouping` 被拒绝。
  *适用范围*：Spark 方言和默认方言。
  *原因*：StarRocks 分析器只在选择列表中接受分组函数。
  *规避办法*：在派生表中选出分组函数，在外层过滤或排序。
- **Spark 4.2 仍能解析的重复列名。**
  *现象*：`SELECT col1 AS a, col2 AS a ... GROUP BY col2, a`，以及把同一列以仅大小写不同的名字选两次、再按名字读取的 CTE，报 `Column '...' is ambiguous`；Spark 4.2.0 能解析。
  *适用范围*：Spark 方言。
  *原因*：StarRocks 把每个输出列当作独立的列；Spark 知道两个名字指同一列。
  *规避办法*：给这些列起不同的别名。
- **4.2 扩展中较少见的写法。**
  *现象*：`spark_version = 4.2` 时，`first_value`、`last_value` 及其他保留 `<agg>_if` 组合子的聚合，带 `FILTER`
  在窗口上使用时被拒绝（sum、count、avg、min、max 等忽略 `NULL` 的聚合可以执行）；只由分组列构成的数值函数
  作 `HAVING` 条件（如 `HAVING abs(k)`）按非零接受，而不报 `DATATYPE_MISMATCH.FILTER_NOT_BOOLEAN`；同一张表不带别名
  自连接（`t JOIN t`）后，`t.c` 读左侧，Spark 报有歧义。
  *适用范围*：Spark 方言。
  *原因*：方言不复现这些写法。
  *规避办法*：无需处理。

- **`GROUP BY ALL` 与名为 `all` 的选择别名或横向列别名。**
  *现象*：`SELECT a AS all, b FROM v1 GROUP BY all` 会执行并按 `a`、`b` 分组，而 Spark 先解析选择别名 `all`，对 `b` 报
  `MISSING_AGGREGATION`；`SELECT k AS lca, lca + 1 AS col FROM v1 GROUP BY all` 会执行，而 Spark 报
  `UNSUPPORTED_FEATURE.LATERAL_COLUMN_ALIAS_IN_GROUP_BY`。
  *适用范围*：Spark 方言，两个版本。
  *原因*：方言按分析后的选择列表展开 `GROUP BY ALL`，不检查名为 `all` 的选择别名或横向列别名。
  *规避办法*：无需处理。

- **`CHAR(n)` 值的空格补齐。**
  *现象*：`CHAR(n)` 列返回不带尾部空格的值（`NetEa`），而 Spark 读取时补齐到 `n` 个字符（`NetEa  `）；对该值的
  `length`、`base64`、`concat` 等函数同样如此，与补了空格的字符串比较相等（`c7 = 'NetEase               '`）查不到行。
  *适用范围*：Spark 方言，两个版本。
  *原因*：StarRocks 存储和比较 `CHAR(n)` 值时不带尾部空格，方言不做 Spark 的读取补齐。
  *规避办法*：需要补齐后的文本时用 `rpad(c, n, ' ')`。

- **一元正号作用于类型不支持的列。**
  *现象*：对 `DATE`、`TIMESTAMP`、`BOOLEAN`、`BINARY`、`ARRAY`、`MAP` 或 `STRUCT` 列取 `+c` 返回原值，而 Spark 报
  `DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE`；字面量和构造函数（`+DATE '1999-01-01'`、`+map(1, 2)`）与 Spark 一样报错。
  *适用范围*：Spark 方言，两个版本。
  *原因*：解析器在列类型确定之前就去掉了一元正号。
  *规避办法*：无需处理。

- **结果中 `ARRAY`、`MAP`、`STRUCT` 列的文本。**
  *现象*：结果集中复杂类型值的 `DOUBLE` 元素按 StarRocks 的写法输出（`[9.223372036854776e+18]`），Spark 客户端输出
  `[9.223372036854776E18]`。
  *适用范围*：Spark 方言，两个版本。
  *原因*：结果集使用 StarRocks 的复杂类型文本；`CAST(... AS STRING)` 和 `to_json` 输出 Spark 的文本。
  *规避办法*：`CAST(c AS STRING)`。

- **`TIMESTAMP_NTZ` 会话类型与 `to_timestamp` 中的时区。**
  *现象*：设置 `spark.sql.timestampType=TIMESTAMP_NTZ`（`timestampNTZ` 测试文件）时，带时区的值
  （`'2019-10-06 10:11:12.123UTC'`）经 `to_timestamp` 转换到会话时区，而 Spark 丢弃时区。`to_timestamp(1)`、
  `try_to_timestamp(1)` 和 `CAST(1 AS TIMESTAMP)` 中的数值按纪元秒转换，而 Spark 的 `to_timestamp`/`try_to_timestamp`
  返回 `NULL`(开启 ANSI 时 `to_timestamp` 报 `CAST_INVALID_INPUT`)，`CAST` 报
  `DATATYPE_MISMATCH.CAST_WITHOUT_SUGGESTION`;`timestamp_seconds(1)` 两边一致。
  *适用范围*：Spark 方言，两个版本。
  *原因*：方言没有 `TIMESTAMP_NTZ` 会话类型，`TIMESTAMP` 是会话本地类型。
  *规避办法*：去掉字符串中的时区。

- **方言保留的常量窗口排序键。**
  *现象*：`rank() OVER (ORDER BY 1)`、`lag(x) OVER (ORDER BY 1)` 以及带 `ROWS` 窗口框的 `ORDER BY 1` 聚合报
  `Expressions in the ORDER BY clause must not be constant`，而 Spark 把每一行都视为同级行。常量分区键，以及默认窗口框或
  包含当前行的 `RANGE` 窗口框下聚合的常量排序键，与 Spark 一样可用。
  *适用范围*：Spark 方言，两个版本。
  *原因*：StarRocks 拒绝常量窗口排序键；方言只在结果与顺序无关时去掉它。
  *规避办法*：去掉常量排序键。

- **StarRocks 表的 `MSCK REPAIR TABLE` 与 `ALTER TABLE ... RECOVER PARTITIONS`。**
  *现象*：对 StarRocks catalog 中的表执行时报 `can not refresh external table ... which type is OLAP`，而 Spark 不修复
  任何内容并成功返回。
  *适用范围*：Spark 方言，两个版本。
  *原因*：该语句对应 StarRocks 的 `REFRESH EXTERNAL TABLE`，只接受外表。
  *规避办法*：对 StarRocks 表跳过该语句；StarRocks 表不需要修复分区。

- **1 至 9999 年以外的日期与时间戳。**
  *现象*：`make_date(999999, 3, 18)` 报 `DATETIME_FIELD_OUT_OF_BOUNDS`，`DATE '999999-03-18'`、`DATE '-0001-1-28'`、
  `TIMESTAMP '-1969-12-31 16:00:00'` 是无效字面量，而 Spark 返回 `+999999-03-18` 等值。超过 294247 年时 Spark 报
  `long overflow`(`to_timestamp('294248', 'y')`)，方言与其他大于 9999 的年份一样返回 `NULL`。
  *适用范围*：Spark 方言，两个版本。
  *原因*：StarRocks 的 `DATE` 与 `DATETIME` 类型只能表示 1 至 9999 年。
  *规避办法*：无。

- **同一个 `LEGACY` 格式中同时有月中日与年中日。**
  *现象*：`spark_time_parser_policy = 'LEGACY'` 时，`to_timestamp('2020-30-365', 'yyyy-dd-DDD')` 为 `NULL`，而 Spark
  返回 `2020-12-30 00:00:00`(两个字段指同一天;两者不一致时 Spark 也返回 `NULL`，如
  `to_timestamp('2020-12-31', 'yyyy-dd-DDD')`)。开启 ANSI 时方言改为报 `CANNOT_PARSE_TIMESTAMP`。
  *适用范围*：Spark 方言，两个版本，`LEGACY` 策略。
  *原因*：方言移植的 `SimpleDateFormat` 拒绝重复设置日期的格式。
  *规避办法*：只使用其中一个字段。

- **`spark.sql.binaryOutputStyle` 与 `ARRAY` 中的 `BINARY` 值。**
  *现象*：无论 `spark.sql.binaryOutputStyle` 如何设置,`BINARY` 值都按字节返回(Spark 4.2 可以显示为 `HEX`、`BASE64`、
  `HEX_DISCRETE` 或 `BASIC`，如 `CAST('Spark' AS BINARY)` 显示为 `537061726B`);`BINARY` 的 `ARRAY` 以 JSON 文本返回，字节为
  小写十六进制(`["","537061726b"]`)，而 Spark 显示 `[,Spark]`。
  *适用范围*：Spark 方言，两个版本。
  *原因*：值按 StarRocks 发送 `VARBINARY` 的方式发给客户端;该设置是 Spark 客户端的显示选项。
  *规避办法*：用 `hex`、`base64` 或 `CAST(... AS STRING)` 转换。

- **`json_object_keys` 返回的键的顺序。**
  *现象*:`json_object_keys('{"b":1,"a":2}')` 为 `["a","b"]`，重复的键只列一次，而 Spark 按文本中的顺序返回(`["b","a"]`，
  `'{"a":1,"a":2}'` 为 `["a","a"]`);对象后面还有文本时(如 `'{"k":1} x'`)为 `NULL`，而 Spark 读取第一个值(`["k"]`)。
  *适用范围*：Spark 方言，两个版本。
  *原因*：键取自文本对应的 StarRocks `JSON` 值，其键有序且唯一。
  *规避办法*：无。

- **Spark 4.2 中 `NULL` 值的字段。**
  *现象*:`SELECT col.a FROM (SELECT null AS col) t` 报 "Column '`col`.`a`' cannot be resolved"，而 Spark 4.2 返回 `NULL`
  (3.5 报 `INVALID_EXTRACT_BASE_FIELD_TYPE`)。这种值的下标 `col[0]`、`col['key']` 在 4.2 中与 Spark 一样为 `NULL`。
  *适用范围*:Spark 方言,4.2。
  *原因*:StarRocks 把 `col.a` 解析为表 `col` 的列 `a`。
  *规避办法*:用 `CAST(NULL AS STRUCT<a: ...>)` 给值一个类型。

- **`spark.sql.legacy.nullInEmptyListBehavior` 下常量 `NULL` 对空子查询的 `IN`。**
  *现象*:`SELECT NULL IN (SELECT e FROM t_empty)` 为 `false`,`NULL NOT IN (...)` 为 `true`；而 Spark 在
  `spark.sql.legacy.nullInEmptyListBehavior` 为 `true` 时返回 `NULL`。这是 Spark 3.5 的默认值，也是 Spark 4.2 关闭 ANSI
  模式时的默认行为；Spark 4.2 开启 ANSI 模式时同样返回 `false` 和 `true`。
  *适用范围*:Spark 方言，两个版本。
  *原因*:方言接受该参数但忽略它。按 SQL 语义，无论操作数是什么，对零行的 `IN` 都是 `false`。
  *规避办法*:`CASE WHEN x IS NOT NULL THEN x IN (SELECT ...) END` 在操作数为 `NULL` 时返回 `NULL`。

- **键为 `ARRAY`、`MAP` 或 `STRUCT` 的 `MAP`。**
  *现象*：`map(array(1), 1)` 报 `Map key doesn't support type: ARRAY<BIGINT>`，而 Spark 可以构造该 map。
  *适用范围*：Spark 方言，两个版本。
  *原因*：StarRocks 的 `MAP` 键只能是标量类型。
  *规避办法*：改用字符串键，例如 `map(to_json(array(1)), 1)`。

- **`spark.sql.legacy.javaCharsets` 与 `spark.sql.legacy.codingErrorAction` 下的 `encode`。**
  *现象*：在 Spark 4.2 中 `SET spark.sql.legacy.javaCharsets = true` 后，`encode('hello', 'WINDOWS-1252')` 仍报
  `INVALID_PARAMETER_VALUE.CHARSET`；`spark.sql.legacy.codingErrorAction = true` 时，字符集无法表示的字符仍报
  `MALFORMED_CHARACTER_CODING`，而不是变成 `?`。
  *适用范围*：Spark 方言，4.2。
  *原因*：不支持这两个配置项；`encode` 保持上面列出的七种字符集与严格编码。
  *规避办法*：无。

- **转换为 `ARRAY`、`MAP` 或 `STRUCT` 报错中的类型名。**
  *现象*：`CAST('[1,2]' AS ARRAY<STRING>)` 与 Spark 一样报 `DATATYPE_MISMATCH.CAST_WITHOUT_SUGGESTION`，消息中的目标类型
  按 StarRocks 的写法输出(`ARRAY<STRING>` 写作 `ARRAY<VARCHAR(65533)>`)。
  *适用范围*：Spark 方言，两个版本。
  *原因*：消息由 StarRocks 类型生成。
  *规避办法*：无需处理。

## 会话变量与配置

下列会话变量和 `SET` 键控制 Spark 方言，都是随方言新增或改变含义的；没有属于方言的 FE（`fe.conf`）或 BE（`be.conf`）配置项。除 `sql_dialect` 和 `enable_dialect_downgrade` 外，这些变量只在 `sql_dialect` 为 `spark` 时生效。用 `SET <变量> = <值>` 设置（`SET GLOBAL` 对之后的新会话生效）；在 Spark 方言中也可以用最后一列的 Spark 键设置。语句在解析时读取这些值，视图会把它们保存下来（见 [ANSI 模式](#ansi-模式)中的“视图”）。

| 变量 | 默认值 | 取值 | 作用 | Spark 键 |
|---|---|---|---|---|
| `sql_dialect` | `StarRocks` | `StarRocks`、`spark`、`trino`（不区分大小写） | 会话使用的解析器。其他名字使用 StarRocks 解析器。 | - |
| `enable_dialect_downgrade` | `true` | `true`、`false` | Spark 方言中，Spark 解析器读不了的、不含表达式的会话或管理语句，以及只读变量的查询，是否交给 StarRocks 解析器（见[方言降级](#方言降级)）。查询和写入永远不交。设为 `false` 时一律不交，Spark 会话里 `SHOW VARIABLES`、`KILL`、`EXECUTE AS` 会报错。Trino 方言仍对所有语句降级。 | - |
| `spark_version` | `3.5` | `3.5`、`4.2` | 方言对齐的 Spark 版本，见 [Spark 版本](#spark-版本)。其他值报错 `spark_version must be one of 3.5, 4.2`。 | - |
| `spark_ansi_enabled` | `default` | `default`、`true`、`false` | ANSI 模式；`default` 在 3.5 下关闭、在 4.2 下开启，见 [ANSI 模式](#ansi-模式)。`RESET spark.sql.ansi.enabled` 恢复为 `default`。 | `spark.sql.ansi.enabled` |
| `spark_time_parser_policy` | `default` | `default`、`LEGACY`、`CORRECTED`、`EXCEPTION` | 日期模式策略；`default` 在 3.5 下为 `EXCEPTION`、在 4.2 下为 `CORRECTED`，见 [Spark 日期模式策略](#spark-日期模式策略-legacy-vs-corrected)。 | `spark.sql.legacy.timeParserPolicy` |
| `spark_cte_precedence_policy` | `default` | `default`、`CORRECTED`、`EXCEPTION` | 外层 `WITH` 定义了同名 CTE 时，嵌套 `WITH` 中的名字指向哪个定义：`CORRECTED` 取内层定义，`EXCEPTION` 报 `[AMBIGUOUS_ALIAS_IN_NESTED_CTE]`。`default` 在 3.5 下为 `EXCEPTION`、4.2 下为 `CORRECTED`。`LEGACY` 会被拒绝。 | `spark.sql.legacy.ctePrecedencePolicy` |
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
- 会改变查询含义、方言只按 Spark 默认值实现的键：设为默认值时接受并忽略，设为其他值时报 `Spark SQL syntax is not supported yet: <key>=<value>, the Spark dialect always runs with the default <default>`。包括 `spark.sql.groupByOrdinal`（`true`）、`spark.sql.orderByOrdinal`（`true`）、`spark.sql.groupByAliases`（`true`）、`spark.sql.legacy.setopsPrecedence.enabled`（`false`）、`spark.sql.decimalOperations.allowPrecisionLoss`（`true`）、`spark.sql.legacy.parser.havingWithoutGroupByAsWhere`（`false`）、`spark.sql.legacy.allowParameterlessCount`（`false`）、`spark.sql.legacy.exponentLiteralAsDecimal.enabled`（`false`）、`spark.sql.ansi.enforceReservedKeywords`（`false`）、`spark.sql.ansi.doubleQuotedIdentifiers`（`false`）、`spark.sql.analyzer.lowerEmptyGroupingSetToGlobalAggregate.enabled`（`true`）、`spark.sql.prioritizeOrdinalResolutionInSort.enabled`（`true`）。该语句不会交给 StarRocks 解析器。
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
