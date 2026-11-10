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

Statements that the dialect does not translate fall back to the StarRocks parser (dialect downgrade). The `spark_*` session variables apply only while `sql_dialect` is `spark`. A statement that takes the fallback is parsed as StarRocks SQL, so the Spark function translations do not apply to it. For example `[1, 2, 3]` is a StarRocks array literal rather than Spark syntax, so inside the Spark dialect use `array(1, 2, 3)`. For the same reason write Spark type names: `CAST(x AS TIMESTAMP)` keeps the Spark function rules, while `CAST(x AS DATETIME)` is a StarRocks type name and makes the whole statement fall back.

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
- A function that StarRocks has under the same name but that the dialect does not classify. Analysis fails with an explicit error instead of running the StarRocks function and returning a different result. Every function that Spark 3.5.2 and StarRocks share is classified as rewritten, rejected, proven equivalent, or accepted with a documented difference, so this error means the function was added to one side after this release. The check only covers statements parsed in the Spark dialect: a view or materialized view created in another dialect keeps running unchanged.

`ADD JAR`, `ADD FILE`, and `LIST JAR` are accepted for compatibility but ignored with a notice. The 4.1 line has no `SHOW WARNINGS`, so the notice is written to the FE log. No JAR is registered in the session, so it cannot be used to define a temporary function.

## Accepted semantic differences

Where StarRocks has an equivalent but the behavior is not identical, the dialect uses StarRocks semantics and does not change the StarRocks engine:

- **DECIMAL precision and scale**: Spark defaults a bare `DECIMAL` to `DECIMAL(10,0)` and derives intermediate precision and scale with Spark's rules. The dialect uses StarRocks precision, scale, and arithmetic rules, so intermediate types and rounding can differ. The result types of `avg`, `ceil`, and `floor` are the exception: see [Functions with Spark values](#functions-with-spark-values).
- **Cast leniency**: a non-constant `CAST(string AS INT)` or `CAST(string AS BIGINT)` uses Spark's integer parser: byte-wise whitespace trimming, one optional sign, no scientific notation, and a fractional part truncated toward zero (`'1.5'` becomes `1`, `'1e3'` becomes `NULL`, `'2147483648'` as `INT` becomes `NULL`). The choice between the strict ANSI form and the lenient form is made when the statement is analyzed, so a view keeps the behavior of the session that created it, and the ANSI error text is StarRocks-flavored rather than Spark's `CAST_INVALID_INPUT`. `CAST` to `TINYINT` or `SMALLINT`, `TRY_CAST`, and the implicit coercions added by the analyzer (`'1.5' = 1`) keep StarRocks cast rules (for example, `CAST('1.5' AS TINYINT)` is `1` in Spark and `NULL` in StarRocks, while `TRY_CAST` was measured to agree). `spark_ansi_enabled` also maps ANSI mode to the overflow and division-by-zero `sql_mode` bits; Spark's strict ANSI cast behavior is otherwise not emulated.
- **TIMESTAMP precision and time zone**: `TIMESTAMP`, `TIMESTAMP_LTZ`, and `TIMESTAMP_NTZ` are mapped to `DATETIME`, which has no time zone. Fractional-second precision follows the StarRocks `DATETIME` type rather than Spark's fixed microsecond precision. Conversions that depend on the session time zone use the `time_zone` variable; Spark's timestamp-instant semantics are not preserved.
- **`hash` and `xxhash64`**: rejected rather than executed with different values, because Spark uses seed 42 and its own type rules.
- **`array_intersect`**: both dialects return the distinct common elements and keep NULL, but Spark does not define the element order and StarRocks does not preserve the order of the first array.
- **`version()`**: returns the StarRocks version string, not the Spark version.

## Functions with Spark values

The following functions cannot be reproduced by a StarRocks expression, so the dialect runs a backend function that implements the Spark rule. The same names keep their StarRocks behavior in every other dialect. The `spark_*` functions are internal backend builtins: `SHOW FUNCTIONS` lists user defined functions only, so they appear in `EXPLAIN` and in the query profile rather than there, and their argument and result types are not a stable interface, so call them only through the Spark dialect.

- `collect_list` and `collect_set` (`spark_collect_list`, `spark_collect_set`): NULL values are dropped, and an empty or all-NULL group returns an empty array.
- `avg` of a `DECIMAL`: the result is `DECIMAL(min(p + 4, 38), min(s + 4, 38))`, rounded once, HALF_UP, in the final division. Other argument types keep the StarRocks aggregate.
- `avg` and `sum` of a `DECIMAL` overflow to `NULL`: the accumulator is `DECIMAL(min(p + 10, 38), s)`, so a sum that does not fit stays `NULL` through the partial and final aggregation stages, and `avg` is `NULL` when the accumulated sum does not fit that type or the rounded quotient does not fit its result type. `sum` returns `DECIMAL(min(p + 10, 38), s)`; an empty or all-NULL group returns `NULL` for both.
- `ceil` and `floor` of a `DECIMAL`: the result is `DECIMAL(min(p - s + 1, 38), 0)`, or `DECIMAL(p, 0)` when the scale is 0, computed from the argument's own digits instead of through a HALF_EVEN cast. A `DOUBLE` argument runs `spark_ceil_double` / `spark_floor_double`: a `NaN` returns `0` and an out-of-range value saturates to the `BIGINT` boundary, as in Spark.
- `sqrt`, `asin`, `acos`, `sin`, `cos`, `tan`, `atan`, `sinh`, `cosh`, `tanh`, `cbrt`, `exp`, `pow` / `power`, `atan2`, `cot`, `log(base, value)`, `log2`, and `sign` / `signum`: the functions keep `NaN` and `±Infinity` as values (`sqrt(-1)` is `NaN`, `exp(710)` is `Infinity`, `cot(0)` is `Infinity`, `log2(0)` and `log2(-1)` are `NULL`, `log(1, 2)` is `Infinity`, `sign(NaN)` is `NaN`), while the StarRocks functions return `NULL` at these boundaries. `ln` and `log10` already agree and stay native.
- `split_part`: an empty delimiter does not split, so a part of `1` or `-1` returns the whole string and any other part returns `''`; a part of `0` raises an error at run time, and any NULL argument returns NULL.
- `date_format`, `from_unixtime`, `to_date`, `to_timestamp`, `to_unix_timestamp`, and `unix_timestamp` with a format: formats and parses with `java.text.SimpleDateFormat` under the LEGACY parser policy, including the `S` (fraction-of-second digits), `u` / `D` / `F` / `W` / `Y` / `w`, `a` / `h` / `k` / `K`, and `z` / `Z` / `X` pattern letters. A constant format that has an exact MySQL equivalent keeps the native function, so partition pruning still applies to `date_format` on a partition column.
- `to_char` and `to_varchar` of a number: formats with Spark's numeric pattern (`0 9 . D , G $ S MI PR`), and a value that the pattern cannot represent fills every digit position with `#` (for example `##.#`). As in Spark 3.5, only numeric input is accepted: a date, timestamp, or binary argument is an analysis error.
- `months_between` (`spark_months_between`): counts the whole calendar months between the two timestamps and adds the remaining days and time of day as a fraction of a 31-day month. When both arguments fall on the same day of the month, or both are the last day of their month (February included), the result is a whole number of months. The optional third argument `roundOff` (default `true`) rounds the result to 8 decimal places, and `false` returns the unrounded value. The result is `DOUBLE`, a NULL in any argument returns NULL, and the third argument must be `BOOLEAN`: an integer or a string is an analysis error, as in Spark.

The remaining differences of these functions are accepted:

- A format string that is a column is compiled once per row, and an unsupported pattern letter raises the error of Spark.
- The `z` pattern letter prints the abbreviation of the session time zone as the platform's time-zone database names it, which can differ from the abbreviation that Java prints for a zone other than the deployment's time zone, and `zzzz` prints the abbreviation rather than Java's long zone name.
- The `S` pattern letter is the millisecond count padded with zeros to the number of letters, matching Spark's LEGACY parser, so a `DATETIME` value of `...123456` prints `.000123` for `ss.SSSSSS` and not `.123456`.
- `to_char` of a `DECIMAL256` value is rejected, because Spark 3.5 has no such type.
- The composite Spark-only rewrites `acosh`, `asinh`, `atanh`, `expm1`, `log1p`, `sec`, `csc`, and `hypot` run the Spark 3.5.2 formula in the backend and now match Spark's `NaN`, `±Infinity`, and domain-boundary results (`acosh(0.5)` is `NaN`, `atanh(1)` is `Infinity`, `expm1(710)` is `Infinity`, `sec(NaN)` is `NaN`, `csc(0)` is `Infinity`, `hypot(Infinity, NaN)` is `Infinity`, and `log1p(x)` for `x <= -1` is `NULL`). The comparison, ordering, and grouping semantics of `NaN` (D1 level 2) are not implemented, so `NaN = NaN` is still false and `NaN` does not sort as the largest value.
- The default StarRocks dialect keeps its own result types (`sign` returns `FLOAT`, and `ceil` / `floor` of a `DECIMAL` return `BIGINT`). In the Spark dialect the types match Spark 3.5.2: `sign` returns `DOUBLE` for every argument type, `ceil` / `floor` of an integer returns `BIGINT`, and a `DECIMAL` argument follows the Spark precision and scale rules (for example, `ceil(1.5)` is `DECIMAL(2,0)` and `ceil(DECIMAL(10,2))` is `DECIMAL(9,0)`).
