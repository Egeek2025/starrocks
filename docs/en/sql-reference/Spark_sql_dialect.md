---
displayed_sidebar: docs
description: "Use the Spark SQL dialect in StarRocks: supported statements, rejected features, and accepted semantic differences."
---

# Spark SQL dialect

StarRocks can parse SQL with Spark syntax when `sql_dialect` is set to `spark`:

```sql
SET sql_dialect = 'spark';
```

The dialect targets Spark 3.5. It translates a Spark statement to the equivalent StarRocks statement and runs it on the StarRocks engine. StarRocks capabilities are the baseline: features that StarRocks already has are mapped to their StarRocks equivalent, and features that StarRocks does not have are rejected with an explicit message instead of running with silently different results.

The `spark_*` session variables tune the dialect. For their defaults, see [System variables](System_variable.md).

## Supported

The following statements are translated and executed:

- Queries: `SELECT` with CTEs, joins (including `LEFT SEMI JOIN` and `LEFT ANTI JOIN`), set operations, subqueries, window functions and named windows, `LATERAL VIEW [OUTER]` with `explode`, `posexplode`, `json_tuple`, or `stack`, generator functions in the select list, `SORT BY` / `CLUSTER BY` / `DISTRIBUTE BY`, `TABLESAMPLE (n ROWS)`, `PIVOT`, interval arithmetic, lambdas, `TRY_CAST`, Spark type names in `CAST`, and time travel `[FOR] VERSION AS OF` / `[FOR] TIMESTAMP AS OF` on a table type that StarRocks can query at a point in time.
- DML: `INSERT INTO` and `INSERT OVERWRITE [TABLE]` with an optional `PARTITION (...)` clause and column list, including `INSERT ... BY NAME`, and `UPDATE` and `DELETE` on primary key tables. `MERGE INTO` is not supported on the 4.1 line and is rejected with an explicit error.
- DDL: `CREATE TABLE` (including `USING` / `STORED AS`, `PARTITIONED BY`, and `TBLPROPERTIES`), CTAS, `CREATE TABLE LIKE`, `CREATE VIEW`, `DROP TABLE`, `DROP VIEW`, `TRUNCATE TABLE`, `ALTER TABLE ... RENAME TO`, `ALTER TABLE ... ADD COLUMNS`, `CREATE DATABASE`, and `DROP DATABASE`.
- Commands: `EXPLAIN` (also `EXTENDED`, `COST`, and `FORMATTED`), `USE`, `SET CATALOG`, `SET TIME ZONE`, `SET key=value`, `SET` / `RESET`, `REFRESH TABLE`, `MSCK REPAIR TABLE`, `ALTER TABLE ... RECOVER PARTITIONS`, and `ANALYZE TABLE ... COMPUTE STATISTICS`.
- `SHOW TABLES`, `SHOW DATABASES` / `SHOW SCHEMAS` / `SHOW NAMESPACES`, `SHOW COLUMNS`, `SHOW CREATE TABLE`, `DESCRIBE`, `SHOW PARTITIONS` (without a `PARTITION (...)` filter), and `SHOW [USER|SYSTEM|ALL] FUNCTIONS`.
- `CACHE TABLE`, `UNCACHE TABLE`, and `CLEAR CACHE` are accepted and ignored, because StarRocks has no table cache to fill or clear with these commands.
- Result-set column names: an unaliased expression is named the way Spark 3.5 names it, for example `(tc + 1)`, `count(1)`, or `CASE WHEN (tc > 0) THEN 1 ELSE 0 END`. The same name is used for the columns of a CTAS or a view.

Statements that the dialect does not translate fall back to the StarRocks parser (dialect downgrade). The `spark_*` session variables apply only while `sql_dialect` is `spark`. A statement that takes the fallback is parsed as StarRocks SQL, so the Spark function translations do not apply to it. For example `[1, 2, 3]` is a StarRocks array literal rather than Spark syntax, so inside the Spark dialect use `array(1, 2, 3)`.

## Unsupported

The following Spark features are rejected with an explicit error. They are not emulated with StarRocks semantics.

- `CREATE [OR REPLACE] [GLOBAL] TEMPORARY VIEW`: temporary views need a session-level registry that StarRocks does not have. Use a persistent `CREATE VIEW` or a CTE instead.
- `CREATE [TEMPORARY] FUNCTION ... AS 'class' [USING JAR ...]`: register the UDF with `CREATE GLOBAL FUNCTION` instead.
- `UNPIVOT`.
- `TRANSFORM ... USING`.
- `INSERT OVERWRITE [LOCAL] DIRECTORY`: StarRocks `INSERT INTO FILES(...)` is an unload and has no overwrite (directory cleanup) semantics, and it does not support the TEXTFILE/JSON formats.
- `TABLESAMPLE` by percentage, `BUCKET`, or bytes. Only `TABLESAMPLE (n ROWS)` is supported.
- `UPDATE` or `DELETE` with an alias for the target table, any `MERGE INTO` statement (the 4.1 line has no MERGE INTO statement), a column assignment qualified with the target table name such as `SET t.c1 = ...`, and a non-constant `TIMESTAMP AS OF`. StarRocks has no equivalent for these forms, so they are rejected instead of being silently ignored.
- Functions that have no equivalent with the same semantics. The error message includes the reason, for example `hash` and `xxhash64` (Spark uses seed 42 and different type rules), `from_json` / `parse_json` (schema and VARIANT semantics), `sha` / `sha1`, `aggregate` / `reduce`, `zip_with`, `skewness` / `kurtosis` / `mode`, `bit_and` / `bit_or` / `bit_xor`, `regr_*`, `ceil(expr, scale)` / `floor(expr, scale)`, `initcap`, `arrays_overlap`, `arrays_zip`, `get_json_object`, and the seeded forms `rand(seed)` / `random(seed)` / `randn(seed)`.

`ADD JAR`, `ADD FILE`, and `LIST JAR` are accepted for compatibility but ignored with a notice. The 4.1 line has no `SHOW WARNINGS`, so the notice is written to the FE log. No JAR is registered in the session, so it cannot be used to define a temporary function.

## Accepted semantic differences

Where StarRocks has an equivalent but the behavior is not identical, the dialect uses StarRocks semantics and does not change the StarRocks engine:

- **DECIMAL precision and scale**: Spark defaults a bare `DECIMAL` to `DECIMAL(10,0)` and derives intermediate precision and scale with Spark's rules. The dialect uses StarRocks precision, scale, and arithmetic rules, so intermediate types and rounding can differ.
- **Cast leniency**: the dialect uses StarRocks cast and implicit-coercion rules. `spark_ansi_enabled` maps ANSI mode only to the overflow and division-by-zero `sql_mode` bits; Spark's strict ANSI cast behavior is not emulated.
- **TIMESTAMP precision and time zone**: `TIMESTAMP`, `TIMESTAMP_LTZ`, and `TIMESTAMP_NTZ` are mapped to `DATETIME`, which has no time zone. Fractional-second precision follows the StarRocks `DATETIME` type rather than Spark's fixed microsecond precision. Conversions that depend on the session time zone use the `time_zone` variable; Spark's timestamp-instant semantics are not preserved.
- **`hash` and `xxhash64`**: rejected rather than executed with different values, because Spark uses seed 42 and its own type rules.
- **`array_intersect`**: both dialects return the distinct common elements and keep NULL, but Spark does not define the element order and StarRocks does not preserve the order of the first array.
- **`version()`**: returns the StarRocks version string, not the Spark version.

`collect_list` and `collect_set` are implemented as the native `spark_collect_list` and `spark_collect_set` aggregates: NULL values are dropped, and an empty or all-NULL group returns an empty array, as in Spark. No other Spark-semantics backend function (`spark_*`) is implemented; a function that would need one is rejected with a reason and is never run with silently different semantics.
