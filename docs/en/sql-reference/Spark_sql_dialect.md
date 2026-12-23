---
displayed_sidebar: docs
description: "Use the Spark SQL dialect in StarRocks: supported statements, rejected features, and accepted semantic differences."
---

# Spark SQL dialect

StarRocks can parse SQL with Spark syntax when `sql_dialect` is set to `spark`:

```sql
SET sql_dialect = 'spark';
```

The dialect targets Spark 3.5, with an opt-in Spark 4.2 mode (see [Spark version](#spark-version)). It translates a Spark statement to the equivalent StarRocks statement and runs it on the StarRocks engine. StarRocks capabilities are the baseline: features that StarRocks already has are mapped to their StarRocks equivalent, and features that StarRocks does not have are rejected with an explicit message instead of running with silently different results.

The `spark_*` session variables tune the dialect. For their defaults, see [System variables](System_variable.md).

## Spark version

Three session variables select the Spark release whose behavior the dialect reproduces. The selection is read
when a statement is parsed and fixed into the rewritten expression (a function name or a constant argument), so a
view keeps the behavior of the session that created it.

| Variable | Values | Default | Meaning |
|---|---|---|---|
| `spark_version` | `3.5`, `4.2` | `3.5` | The Spark release the dialect aligns with. |
| `spark_ansi_enabled` | `default`, `true`, `false` | `default` | `default` follows the version: ANSI is off for 3.5 and on for 4.2. See [ANSI mode](#ansi-mode). |
| `spark_time_parser_policy` | `default`, `LEGACY`, `CORRECTED`, `EXCEPTION` | `default` | `default` follows the version: `EXCEPTION` for 3.5 and `CORRECTED` for 4.2, as in Spark. `CORRECTED` and `EXCEPTION` format and parse date patterns with Spark's `DateTimeFormatter` rules, and `EXCEPTION` raises `[INCONSISTENT_BEHAVIOR_CROSS_VERSION.PARSE_DATETIME_BY_NEW_PARSER]` for a value that only the `LEGACY` parser accepts; `LEGACY` keeps the `SimpleDateFormat` rules. See [Spark date-pattern policy](#spark-date-pattern-policy-legacy-vs-corrected). |

`spark.sql.legacy.timeParserPolicy` and `spark.sql.ansi.enabled` set through `SET` map to these variables. The
version is part of the parse result, so a statement cannot change it at run time.

### Differences of the 4.2 mode

The following behaviors follow Spark 4.2.0 when `spark_version` is `4.2`; the 3.5 behavior is unchanged.

- **String literals**: in 4.2 a doubled quote inside a quoted string is an escaped quote (`'a''b'` is `a'b`,
  `"a""b"` is `a"b`), following SPARK-52545, while 3.5 reads `'a''b'` as two adjacent literals concatenated to
  `ab`. Adjacent literals separated by whitespace are still concatenated in both versions.
- **Timestamp and date to integer casts**: 4.2 returns NULL when the epoch seconds do not fit the target type
  (3.5 keeps the low bits); `BIGINT` is the epoch seconds in both versions. The seconds come from the session
  time zone and are floored, so a value before 1970 is negative.
- **`to_char` inputs**: 4.2 accepts a DATE or TIMESTAMP (formatted with the date-pattern rules) and a BINARY with
  the constant format `'hex'`, `'base64'`, or `'utf-8'`; 3.5 rejects both. Any other binary format is rejected.
- **Empty grouping set**: `GROUP BY GROUPING SETS (())` as the only grouping set, with no other GROUP BY
  expression, is a global aggregate in 4.2 (one row for an empty input); 3.5 returns no row. The other grouping
  set shapes keep the StarRocks grouping-sets plan. In both versions empty grouping sets aggregate without an
  aggregate function as well: `SELECT 1 FROM t GROUP BY GROUPING SETS (())` returns one row and
  `GROUPING SETS ((), ())` returns two, not the rows of `t`.
- **`HAVING` of a correlated `EXISTS`**: an aggregate without `GROUP BY` has one row for every outer row, also for one
  without a match. 4.2 evaluates the `HAVING` clause for that empty input, so
  `EXISTS (SELECT 1 FROM i WHERE i.y = o.x HAVING count(*) = 0)` is true for an outer row without a match and
  `NOT EXISTS` of it is false; 3.5 has the opposite result, because it evaluates the clause for the matches only. In
  4.2 such a subquery can also have `ORDER BY`, a `LIMIT` other than 0, and a window function, which do not change the
  result. A `HAVING` clause with `count_if`, `approx_count_distinct`, `collect_list`, `collect_set`, or another
  aggregate except `count` whose value for an empty input is not `NULL` keeps the result of 3.5 in 4.2 (a known
  difference), and one that contains a subquery or a column of the outer query is rejected.
- **`!` as an infix negation**: `2 ! IN (1)`, `! BETWEEN`, `! LIKE`, `! RLIKE`, and `IS ! NULL` are rejected in
  4.2 with Spark's `SYNTAX_DISCONTINUED.BANG_EQUALS_NOT` message; 3.5 accepts them. `!true` and `!(...)` are the
  prefix `NOT` in both versions.
- **`listagg` and `string_agg`**: 4.2 has `listagg(expr [, delimiter]) [WITHIN GROUP (ORDER BY ...)]` and its
  alias `string_agg`, which run as `group_concat`: the values are cast to `STRING`, the constant delimiter is `''`
  by default and for `NULL`, `NULL` values are skipped, and no value is `NULL`. `DISTINCT` needs the ordering to be
  the argument or the argument to be `CAST(key AS STRING)` of the ordering key, which a `FLOAT` or `DOUBLE` key
  cannot be (`MISMATCH_WITH_DISTINCT_INPUT_UNSAFE_CAST`); an `ARRAY`, `MAP`, or `STRUCT` value raises
  `UNEXPECTED_INPUT_TYPE`. Rows that tie on the ordering keys can come in another order than in Spark. Not available: the
  `OVER` and `FILTER` forms, `mode() WITHIN GROUP`, and a `BINARY` value or delimiter keeping the `BINARY` type
  (the value is joined as a string). 3.5 has no such function, and `WITHIN GROUP` after another function than
  `percentile_cont`/`percentile_disc` is a syntax error there.
- **Nested CTE names**: a CTE defined in the body of another CTE may reuse an outer name in 4.2 (the inner one
  wins); 3.5 rejects the reused name with `AMBIGUOUS_ALIAS_IN_NESTED_CTE`. A CTE inside a subquery may always
  reuse the name.
- **CTE name case**: 4.2 rejects two CTEs of one `WITH` whose names differ only by case
  (`DUPLICATED_CTE_NAMES`), and the same check applies to two identical names in 3.5.
- **New syntax**: `::` is a cast, and `<<`, `>>`, `>>>` are shifts with Java semantics (the amount is taken modulo
  the width; the result type is the left operand; a TINYINT/SMALLINT operand widens to INT; a BIGINT stays
  BIGINT). 3.5 rejects all of them as syntax errors. `|>`, `QUALIFY`, `SELECT * EXCEPT`, `COLLATE`, `col:path`,
  SQL scripts, `CALL`, `EXECUTE IMMEDIATE`, the VARIANT/TIME/GEO types, and `$$` strings are reported as
  "Spark 4.2 syntax is not supported yet".
- **`split(str, '', n)`**: in 4.2 the last token keeps the rest of the string (`split('abcd','',2)` is
  `["a","bcd"]`); 3.5 splits into n single characters. `n <= 0` splits every character in both versions.
- **`collect_set`**: both versions treat `-0.0` and `0.0` as one value; 3.5 keeps every NaN, 4.2 de-duplicates
  them and returns the normalized value.
- **`map_from_entries` with a `-0.0` key**: 4.2 turns a `-0.0` key of a `DOUBLE` or `FLOAT` map into `0.0`, so
  `map_from_entries(array(struct(0.0D, 1), struct(-0.0D, 2)))` raises `[DUPLICATED_MAP_KEY]` (`Duplicate map key
  -0.0`) and `map_from_entries(array(struct(-0.0D, 1)))` has the key `0.0`; 3.5 keeps `-0.0` as a key of its own.
  A view keeps the rule of the session that created it. `map(...)` and `map_from_arrays` compare a `-0.0` key as
  `0.0` in 4.2 as well (`map(0.0D, 1, -0.0D, 2)` and `map_from_arrays(array(0.0D, -0.0D), array(1, 2))` raise
  `Duplicate map key -0.0`, the key as written) and keep the key as written (`map_from_arrays(array(-0.0D),
  array(1))` has the key `-0.0`), except a `map(...)` whose keys and values are all constants, whose `-0.0` key is
  `0.0` (`map(-0.0D, 1)`; Spark 4.2 folds such a map with the key normalized, while `map(-0.0D, id)` keeps
  `-0.0`). 3.5 keeps `-0.0` as a key of its own in both functions.
- **`session_user`**: 4.2 resolves `session_user` (with or without parentheses) to the current user; 3.5 has no
  such function and rejects it.
- **Names without parentheses**: `current_user`, `user`, `session_user`, `current_date`, `current_timestamp`,
  and `current_time` are columns when a column of that name exists and functions otherwise, in both versions.
  `current_time` is rejected in 4.2 because the TIME type is not supported in phase 1.
- **Date plus or minus an integer**: `date ± n` and `n + date` (n is TINYINT/SMALLINT/INT) are DATE arithmetic
  with the integer amount, in both versions; the other combinations are rejected with Spark's
  `DATATYPE_MISMATCH` errors, and a result that is an interval (`date - date`, `timestamp - timestamp`) is
  reported as "Spark interval result is not supported yet". A bare untyped `NULL` operand is the exception: 4.2
  returns NULL, StarRocks reports the interval error for `date - NULL` and NULL for `date + NULL`.
- **4.2-only functions**: the 135 functions added in Spark 4.2 are reported as "Spark 4.2 function is not
  supported yet" instead of running an unrelated function of the same name; 3.5 rejects them as unknown
  functions.

## ANSI mode

`spark_ansi_enabled` selects Spark's ANSI mode. `default` follows `spark_version`: ANSI is off for 3.5 and on for 4.2. `SET spark.sql.ansi.enabled = true|false` maps to it. The setting is read when a statement is analyzed and fixed into the rewritten expression, so a view or materialized view keeps the mode of the session that created it, and `SHOW CREATE VIEW` shows the text that was entered.

With ANSI mode on:

- **Raising functions**: division by zero and a value that overflows the target type raise instead of returning `NULL`. The message is StarRocks's, and the error class is Spark's: `select 10 div 0` raises `[DIVIDE_BY_ZERO] Division by zero`, `cast(300 as tinyint)` raises `[CAST_OVERFLOW] The value 300 of the type "BIGINT" cannot be cast to "TINYINT" due to an overflow`, `cast('abc' as int)` raises `[CAST_INVALID_INPUT] The value 'abc' of the type "STRING" cannot be cast to "INT" because it is malformed`, and `array(1, 2)[5]` raises `[INVALID_ARRAY_INDEX] The index 5 is out of bounds. The array has 2 elements`. An overflow message says only `overflow`; it does not add Spark's hint to use `try_add`. `try_cast`, `try_divide`, `try_add`, `try_subtract`, `try_multiply`, and `try_element_at` return `NULL` instead of raising.
- **Type inference** follows Spark's ANSI coercion rules: `nvl('1', 1)`, `coalesce('1', 1)`, and `'1' + 1` are `BIGINT`, and `typeof(nvl('1', 1))` is `bigint`. A string operand of `/` is promoted the same way, so `'1.5' / 2` raises `[CAST_INVALID_INPUT]` for `BIGINT`, `'3' / 2` is `1.5`, and `'3' / '2'` is rejected with `[DATATYPE_MISMATCH.BINARY_OP_WRONG_TYPE]`. The `try_` arithmetic functions (`try_add`, `try_subtract`, `try_multiply`, `try_divide`, and `try_mod` in 4.2) return `NULL` for a string that is not a number of the promoted type, such as `try_divide('1.5', 2)`. Without ANSI mode the same expressions keep the string or `DOUBLE` types of Spark's non-ANSI rules.
- **Short-circuit**: an expression that raises is evaluated only for the rows where its operator is evaluated. `CASE`, `IF`, `COALESCE`, `IFNULL`, `AND`, and `OR` evaluate a branch only when the condition selects it, and in a `WHERE` clause a conjunct is evaluated only for the rows that pass the conjuncts before it. Over the values `(0, 5)`, `select (a <> 0 and 10 div a > 1) from t` returns `0` and `1`, and `select case when a <> 0 then 10 div a + 1 end from t` returns `NULL` and `3`, both without an error. The aggregate push down below a join (`cbo_push_down_aggregate_mode`) does not move an aggregate whose argument or grouping key can raise, such as `max(cast(s as int))`, so the argument is evaluated only for the rows that the join returns, as in Spark.
- **Views and materialized views**: the ANSI setting is frozen when the view is created. An ANSI view keeps raising in a LEGACY session and in the native dialect, and a LEGACY view keeps its lenient casts in an ANSI session. `CREATE MATERIALIZED VIEW` is not available in a Spark session: the Spark grammar has no such statement, and a definition in the StarRocks syntax is not handed to the StarRocks parser (see Dialect downgrade). Create materialized views with `sql_dialect = 'starrocks'`; their queries then have the StarRocks semantics. A materialized view that an earlier build created in a Spark session keeps its stored definition: a refresh and the query rewrite run that frozen definition from any session, with the ANSI setting it was created with, and `SHOW CREATE MATERIALIZED VIEW` shows the stored StarRocks SQL of the analyzed Spark query. A materialized view created by an earlier build may have been analyzed in the StarRocks dialect: recreate it to get the Spark semantics. A stored definition also keeps the result types of the Spark rewrite: a `DECIMAL` `+`, `-`, `*`, `/` or `%`, `pmod`, `round` of a `DECIMAL`, `bround`, `ceil` and `floor` with a scale, a unary minus, a `CAST` to an integer or a `DECIMAL` type, `ceil` and `floor` of an integer (`BIGINT`), an integer `+`, `-`, `*` or `%` whose Spark type is wider than an operand, and the `DATE` or `TIMESTAMP` result of `date_add`, `date_sub`, `add_months`, `date`, `trunc` and `timestamp_seconds`. A view or materialized view created by an earlier build does not have all of them: recreate every view and materialized view that uses one of these. Until it is recreated, a narrowing integer `CAST` in it returns the value of a `TINYINT` cast, a `DECIMAL` division raises `Resolved function spark_decimal_divide has wildcard decimal as argument type`, a `CAST` of a string to `DECIMAL` raises `spark_string_to_decimal: the result type DECIMAL(-1, -1) is not resolved`, `v % 3` or `pmod(v, 2)` of a `DECIMAL` returns a `DOUBLE`, `ceil(i)` returns an `INT`, `date_add(d, 1)` returns a `DATETIME`, and `round(v, 1)` returns a `DECIMAL(38, 1)`.
- **Views**: a view created in the Spark dialect stores the Spark text of its query as it was written, the Spark settings of the session (`spark_version`, the effective ANSI mode, `spark_time_parser_policy`, `spark_legacy_size_of_null`, `spark_case_sensitive`, `spark_default_catalog`), and the current catalog and database. Every session, of any dialect and any Spark version, reads the view by parsing that text with the Spark parser under the stored settings, so the view returns what its query returns when it is run directly in the session that created it: `typeof`, literal types, `DISTINCT` aggregates, generators without `FROM`, binary literals, and the `NaN` / `-0.0` keys of `GROUP BY`, `DISTINCT`, set operations and `IN` subqueries all follow Spark. A table name without a database is the table of the database the view was created in, and database and table names in the view are case-insensitive unless `spark_case_sensitive` was on. `SHOW CREATE VIEW` and `information_schema.views` show the Spark text. As in Spark, `CREATE VIEW` rejects a column whose name Spark generates (`[CREATE_PERMANENT_VIEW_WITHOUT_ALIAS] Not allowed to create the permanent view ... without explicitly assigning an alias for the expression "(id + 1)"`): give every expression an alias. A column reference, a field or element access, a literal, a `CAST` of a column, a generator and `*` keep their names; the generated name travels through subqueries, CTEs and the first branch of a set operation, and a column list of the view does not remove it. `SET spark.sql.legacy.allowAutoGeneratedAliasForView = true` (`spark_allow_auto_generated_alias_for_view`) accepts such a view, as in Spark. A view created before this release, or in another dialect, has no stored Spark text and keeps reading the StarRocks SQL of its analyzed query, with the differences that SQL has (literals read back by their text, `typeof` of a stored literal, the StarRocks keys): recreate a Spark view to read it the Spark way. The view also keeps that StarRocks SQL, which an earlier release reads after a downgrade; for a query that has no such text (`sum(DISTINCT x)` of the Spark dialect, a generator without `FROM`) an earlier release cannot read the view.
- **Type of a folded cast**: `typeof(cast('abc' as int))` is `int` rather than `void`, because a folded cast keeps the target type. A view created by a build before this rule stored an untyped `NULL` for such a cast and reports `void` for that column; recreate the view to get the target type.

The following boundaries are known and accepted (phase 2 continues):

- A `NULL` guard on a nullable column is evaluated by the storage layer first, so rows whose guard is `NULL` are removed before the guarded expression runs; Spark continues and can raise for a later term that depends on another column. The direction is lenient: StarRocks may return a row where Spark raises.
- A raising term that is the last conjunct of a `WHERE` clause can be skipped for rows that an earlier term already removed: `10 div a > 1 AND b > 3` does not raise for a row with `a = 0` and `b <= 3`.
- **Parquet dictionary filter on external tables**: with ANSI mode on, a condition on one string column of an external Parquet table that contains a function that can raise, such as `cast(s as int) > 1`, is evaluated on the whole dictionary of the column when a row group is opened, if the column is dictionary-encoded. The query raises when any value in that dictionary is invalid, including a value on a row that a condition on another column removes, or on a page that Spark skips. Whether Spark raises depends on the file layout (row groups, pages, and the column index), because Spark skips row groups and pages by the statistics of the other condition before it reads the values. For example, over a Parquet file of 7 pages with a column index in which `'abc'` appears only on rows with `k = 2`, `select count(*) from t where cast(s as int) > 1 and k = 1` returns `200` in Spark 4.2 and in Spark 3.5 with ANSI mode on, and raises `[CAST_INVALID_INPUT]` in StarRocks; `k <= 1` instead of `k = 1` gives the same result. The direction is strict: StarRocks may raise where Spark returns rows. Without ANSI mode the results are the same as in Spark.
- **Table functions in `FROM`**: a statement that reads a table function, such as `FILES(...)` or `TABLE(generate_series(...))`, is not translated by the Spark dialect. It is a query, so it is not handed to the StarRocks parser: it is rejected with the Spark parser error, whatever `enable_dialect_downgrade` is. Run it with `SET sql_dialect = 'StarRocks'`.

## Supported

The following statements are translated and executed:

- Queries: `SELECT` with CTEs, joins (including `LEFT SEMI JOIN` and `LEFT ANTI JOIN`), set operations, subqueries, window functions and named windows, `LATERAL VIEW [OUTER]` with `explode`, `posexplode`, `json_tuple`, or `stack`, generator functions in the select list, `SORT BY` / `CLUSTER BY` / `DISTRIBUTE BY`, `TABLESAMPLE (n ROWS)`, `PIVOT`, `NATURAL [INNER | LEFT | RIGHT | FULL] JOIN` (the columns with the same name, as in Spark: compared as written in the 3.5 mode, and ignoring case with `spark_version = 4.2`, where `A` and `a` are one column named as on the left), the table-valued function `range([start, ]end[, step[, numPartitions]])` (one `BIGINT` column `id`), interval arithmetic, lambdas, `TRY_CAST`, Spark type names in `CAST`, and time travel `[FOR] VERSION AS OF` / `[FOR] TIMESTAMP AS OF` on a table type that StarRocks can query at a point in time.
- DML: `INSERT INTO` and `INSERT OVERWRITE [TABLE]` with an optional `PARTITION (...)` clause and column list, including `INSERT ... BY NAME`, and `UPDATE` and `DELETE` on primary key tables. `MERGE INTO` is not supported on the 4.1 line and is rejected with an explicit error.
  - A static partition value, such as `INSERT INTO t PARTITION (dt = '2026-12-02') SELECT id, name FROM s`, is written into the partition column, and the query (or the column list) gives the other columns, as in Spark. On a StarRocks table every partition column needs a value: a clause that mixes static values with columns without a value is rejected. `INSERT INTO` adds the rows and creates the partition when the table has automatic partitioning. `INSERT OVERWRITE` replaces only the partition of the value, which needs automatic list partitioning by the partition columns (`PARTITION BY (dt)`, which a Spark `CREATE TABLE ... PARTITIONED BY (dt)` creates); on a table whose partitions hold a range of values (`PARTITION BY RANGE`, `date_trunc`) it is rejected, because replacing the partition would also drop the rows of other values. Hive and Iceberg tables keep the StarRocks behavior.
  - A `PARTITION (dt)` clause without values is the same as no clause: the partition columns are the last columns of the query. `INSERT OVERWRITE` then follows `spark_partition_overwrite_mode`.
- DDL: `CREATE TABLE` (including `USING` / `STORED AS`, `PARTITIONED BY`, and `TBLPROPERTIES`), CTAS, `CREATE TEMP TABLE`, `[CREATE OR] REPLACE TEMP TABLE`, and `DROP TEMP TABLE` (see [Temporary tables](#temporary-tables)), `CREATE TABLE LIKE`, `CREATE VIEW`, `DROP TABLE`, `DROP VIEW`, `TRUNCATE TABLE`, `ALTER TABLE ... RENAME TO`, `ALTER TABLE ... ADD COLUMNS`, `CREATE DATABASE`, and `DROP DATABASE`.
- Commands: `EXPLAIN` (also `LOGICAL`, `EXTENDED`, `COST`, and `FORMATTED`, plus the StarRocks levels `VERBOSE`, `COSTS` (the StarRocks spelling of `COST`), and `ANALYZE`, which explain or run the statement as the dialect translated it), `USE`, `SET CATALOG`, `SET TIME ZONE`, `SET key=value`, `SET` / `RESET`, `REFRESH TABLE`, `MSCK REPAIR TABLE`, `ALTER TABLE ... RECOVER PARTITIONS`, and `ANALYZE TABLE ... COMPUTE STATISTICS`.
- `SHOW TABLES`, `SHOW DATABASES` / `SHOW SCHEMAS` / `SHOW NAMESPACES`, `SHOW COLUMNS`, `SHOW CREATE TABLE`, `DESCRIBE`, `SHOW PARTITIONS` (without a `PARTITION (...)` filter), and `SHOW [USER|SYSTEM|ALL] FUNCTIONS`.
- `CACHE TABLE`, `UNCACHE TABLE`, and `CLEAR CACHE` are accepted and ignored, because StarRocks has no table cache to fill or clear with these commands.
- Result-set column names: an unaliased expression is named the way Spark 3.5 names it, for example `(tc + 1)`, `count(1)`, or `CASE WHEN (tc > 0) THEN 1 ELSE 0 END`. The same name is used for the columns of a CTAS or a view.
- Data type errors (`[DATATYPE_MISMATCH.*] Cannot resolve "..."`) print the expression the way Spark does: a column by its name without database or table, and a binary operator in parentheses, for example `Cannot resolve "(b + 1)"` and `Cannot resolve "(true / true)"`.
- `percentile_cont(p) WITHIN GROUP (ORDER BY x [ASC | DESC] [NULLS FIRST | NULLS LAST]) [FILTER (WHERE cond)]`: the continuous percentile with linear interpolation, as a `DOUBLE`, computed by the native `percentile_cont` on `CAST(x AS DOUBLE)`. `DESC` takes the percentile `1 - p` of the ascending order, as Spark's reversed ordering does (`percentile_cont(0.25) WITHIN GROUP (ORDER BY g DESC)` is the `0.75` percentile), and `NULLS FIRST` / `NULLS LAST` do not change the result. A numeric `x` (including `DECIMAL`) and a string `x` (converted with Spark's string to `DOUBLE` cast) are accepted; a `DATE`, `TIMESTAMP`, or `BOOLEAN` `x` raises `[DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE]`, a `p` that is not a constant raises `[DATATYPE_MISMATCH.NON_FOLDABLE_INPUT]`. A constant `p` is evaluated when the statement is analyzed, as Spark does: a literal, a cast, arithmetic of constants (`0.5 + 0.6`, `1 / 4`), and a string (`'0.5'`, converted with Spark's string to `DOUBLE` cast) are accepted; a `p` outside `[0, 1]`, including the infinities, raises `[DATATYPE_MISMATCH.VALUE_OUT_OF_RANGE]` (`current value = 1.1D`, `current value = Infinity`), a `NULL` `p` raises `[DATATYPE_MISMATCH.UNEXPECTED_NULL]`, and a `NaN` `p` returns the first value of the order, the smallest with `ASC` and the largest with `DESC`, as Spark does. `pi()` and `e()`, and arithmetic of them (`pi() / 4`), are folded and checked in the same way. A constant `p` that the dialect cannot fold, such as `sqrt(0.25)`, is rejected with `Spark SQL syntax is not supported yet: percentile_cont with a percentage that is a constant expression the Spark dialect cannot fold at analysis time` (see [Known differences](#known-differences)); a percentage is never passed to the backend unchecked. `percentile(x, p)` takes the same path. The unaliased column is named as in Spark, such as `percentile_cont(0.5) WITHIN GROUP (ORDER BY g DESC)` (`ASC` and `NULLS FIRST` / `NULLS LAST` are not shown), and `percentile(g, 0.5)` is named `percentile(g, 0.5, 1)`. Only one `ORDER BY` item is accepted (Spark 4.2 reports two items as `INVALID_WITHIN_GROUP_EXPRESSION`, the dialect as a syntax error). The function forms `percentile_cont(x, p)` and `percentile_disc(x, p)` raise Spark's errors (`[UNRESOLVED_ROUTINE]` with `spark_version` 3.5, `[WRONG_NUM_ARGS]` with 4.2); `percentile(x, p)` and `median(x)` keep running the native `percentile_cont`. The window form and `percentile_disc` are not supported, see [Unsupported](#unsupported).
- `GROUP BY ALL` groups by the select-list expressions without an aggregate, and is a global aggregate when every expression has one; a column named `all` of the `FROM` clause takes precedence. An expression that mixes an aggregate with a column outside it, such as `id + count(*)`, raises `UNRESOLVED_ALL_IN_GROUP_BY`.
- A numeric `HAVING` condition keeps the groups where it is not zero, as in Spark (`HAVING SUM(v) + 1`). `FILTER` of an aggregate over a window, such as `sum(v) FILTER (WHERE c) OVER (...)`, runs with `spark_version = 4.2` and is rejected with Spark 3.5's message in the 3.5 mode.
- **`HAVING` without `GROUP BY`** is the condition of a global aggregate, as in Spark: `SELECT 1 FROM t HAVING 1 < 2` returns one row, also for an empty table, and no row when the condition is false or `NULL`. A column outside an aggregate function, in the select list or in the condition, is an error.
- **`PIVOT`** groups by the columns of its input that neither an aggregate nor `FOR` reads. A column counts wherever it is in the aggregate, as `e` and `s` do in `sum(e * s)` or `sum(e) FILTER (WHERE s > 1)`; a field of a struct counts as the whole column.
- **`*` and `t.*` as arguments of a function** stand for the columns: `array(*)`, `concat_ws(',', *)`, `coalesce(t.*)`, `count(DISTINCT *)`. They are expanded in the select list and, with `spark_version = 4.2`, in `WHERE`; in another clause they raise `INVALID_USAGE_OF_STAR_OR_REGEX`. `count(*)` is the number of rows, and `count(t.*)` is an error as in Spark.
- **A select alias with the name of a generator column**: a later item reads the alias, as in Spark: the last column of `SELECT 5 AS pos, posexplode(array('x', 'y')) AS (pos, val), pos * 10` is 50. Two aliases of the name to the left raise `AMBIGUOUS_LATERAL_COLUMN_ALIAS`.
- **`DATE` and `TIMESTAMP` literals**: a `DATE` literal is read as Spark reads it: `DATE '2020'` is 2020-01-01, `DATE '2020-02'` is 2020-02-01, and after the day a space or `T` ends the date (`DATE '2020-01-01 garbage'` is 2020-01-01), while `DATE '20200101'` is an invalid literal. The special values `epoch`, `now`, `today`, `yesterday`, and `tomorrow` (in any case, optionally followed by a zone, which is checked but not used; `now` takes no zone) are the values at the start of the statement in the session time zone, the time of `current_date()` and `current_timestamp()`. A year before 0000 or after 9999, which Spark accepts, is an invalid literal, because the `DATE` type cannot hold it.
- **`LIKE` patterns**: a literal pattern in which the escape character (the backslash, or the `ESCAPE` character) precedes a character other than `_`, `%`, or itself, or ends the pattern, raises `[INVALID_FORMAT.ESC_IN_THE_MIDDLE]` or `[INVALID_FORMAT.ESC_AT_THE_END]` as in Spark (`'maca' LIKE 'm%aca' ESCAPE '%'`).
- **`div`**: the function `div(a, b)` is the `div` operator. With a `DECIMAL` operand the result is the exact quotient truncated toward zero, as a `BIGINT` (`div(999999999999999999999, 1000000000000000000000)` is 0).
- **`first` and `last` over a `RANGE` frame**: when the frame ends at the current row, as the default frame of a window with `ORDER BY` does, `last` returns the value of the last peer of the row, and every peer gets the same value; `first` over a `RANGE` frame that starts at the current row returns the value of the first peer. With `IGNORE NULLS` the StarRocks `ROWS` frame stays.
- **`WITH` in front of `INSERT`**: `WITH c AS (...) INSERT INTO t SELECT ... FROM c` runs as `INSERT INTO t WITH c AS (...) SELECT ...`; the target is the table even when a CTE has its name. Other DML statements after `WITH`, and an `INSERT` whose query has a `WITH` of its own, are rejected.
- **An empty set of trim characters**: `btrim(s, '')`, `trim('', s)`, `ltrim('', s)`, and `rtrim('', s)` with a literal empty set (also `binary('')`) return `s`, as in Spark.

### Positions, casts to CHAR/VARCHAR, and clauses that change only the partitioning

- **Positions in `ORDER BY` and `GROUP BY`**: as in Spark, only an `INT` literal is a position of the select list. A literal of another integer type is a constant: `ORDER BY 1L, id DESC` sorts by `id` only, `GROUP BY 1L` groups all rows into one group, and `ORDER BY 2147483648` (a `BIGINT`) is not a position either. An `INT` literal inside `ROLLUP`, `CUBE`, `GROUPING SETS`, or `GROUP BY ... WITH ROLLUP | CUBE` is a position as well: `GROUP BY GROUPING SETS ((1), (2))` groups by the first and the second select item, and a position outside the select list raises `[GROUP_BY_POS_OUT_OF_RANGE]`. Such a position together with `*` in the select list is not supported.
- **`CAST` to `CHAR(n)` or `VARCHAR(n)`** is a cast to `STRING`, as in Spark: the value is neither truncated nor padded (`CAST('abcdef' AS CHAR(3))` is `abcdef`), also inside `ARRAY`, `MAP`, and `STRUCT` types. A `CHAR(n)` or `VARCHAR(n)` column of `CREATE TABLE` keeps its length. A `DECIMAL` precision above 38 raises `[DECIMAL_PRECISION_EXCEEDS_MAX_PRECISION]` as in Spark (the dialect cannot spell `DECIMAL256`; create such a column with `sql_dialect = 'starrocks'`), and `DECIMAL(0, s)` is not supported.
- **`DISTRIBUTE BY`, `SORT BY` / `CLUSTER BY` in a subquery, and the `REPARTITION`, `COALESCE`, `REPARTITION_BY_RANGE`, and `REBALANCE` hints** change only the partitioning or the order within a partition and are not planned, but they are checked as in Spark: an unknown column raises the usual column error, a partition number must be a positive `INT` (`requirement failed: Number of partitions (0) must be positive.`), `COALESCE` takes only a partition number, and the other parameters must be column names. Join hints that cannot be applied are still ignored.
- **Window functions that need an ordered window**: `row_number`, `rank`, `dense_rank`, `percent_rank`, `cume_dist`, `ntile`, `lead`, `lag`, and `nth_value` raise Spark's error when the window has no `ORDER BY` (`WINDOW_FUNCTION_FRAME_NOT_ORDERED` with `spark_version` 4.2). Aggregates over a window, `first_value`, and `last_value` need no `ORDER BY`.

The `spark_*` session variables apply only while `sql_dialect` is `spark`. Write Spark syntax inside the Spark dialect: for example `array(1, 2, 3)` instead of the StarRocks array literal `[1, 2, 3]`, and Spark type names such as `CAST(x AS TIMESTAMP)`; `DATETIME` and `LARGEINT` are StarRocks type names, and `CAST(x AS DATETIME)` makes the statement fail.

### Dialect downgrade

With `enable_dialect_downgrade` on (the default), a **session or management statement without an expression** that the Spark parser cannot read is handed to the StarRocks parser. This covers:

- `SET` of a system variable to a literal or a bare word, such as `SET SESSION sql_dialect = starrocks`, `SET @@sql_dialect = starrocks`, or `SET autocommit = OFF`, also several of them in one `SET`; a bare word is taken as text. A qualified name such as `a.b`, `@@sql_mode`, a function, an operator, or a subquery is not a bare word.
- `SET` of a user variable to a literal
- `SHOW` (a `WHERE` filter of `SHOW` included), `DESC`, `USE`, `ADMIN`, `KILL`, `EXECUTE AS`, `SET ROLE`, transaction statements, user, role and privilege statements, and `DROP TABLE`
- `REFRESH MATERIALIZED VIEW` (its partition bounds are string literals) and `CANCEL REFRESH MATERIALIZED VIEW`
- `ALTER MATERIALIZED VIEW` with `RENAME`, `ACTIVE`, `INACTIVE`, `SWAP WITH`, or `DROP COLUMN`. Every other `ALTER MATERIALIZED VIEW` is a definition (see below).
- `CANCEL LOAD`, `CANCEL EXPORT`, and `CANCEL COMPACTION`, with their `WHERE` clause. The StarRocks analyzer accepts there only one `=` comparison of the key of the statement (`LABEL`, `QUERYID`, or `TXN_ID`) to a literal, such as `WHERE LABEL = 'l1'`; any other condition, such as `LABEL = concat('l', '1')`, fails at analysis and nothing is cancelled.

A **definition in the StarRocks syntax is never handed to the StarRocks parser**: every `CREATE TABLE` form (`CREATE TABLE ... LIKE`, temporary tables, generated columns and expression partitioning included), `ALTER TABLE` (including `DROP PARTITIONS WHERE`), `CREATE MATERIALIZED VIEW`, `ALTER MATERIALIZED VIEW` with `SET (...)` properties (such as `partition_retention_condition` or `time_drift_constraint`, whose text holds an expression), a refresh scheme (`REFRESH ASYNC EVERY (...)`, `REFRESH MANUAL`), or `ADD COLUMN`, `SET` of a system variable to an expression (`SET query_timeout = 60 * 10`) or of a user variable to a computed value, `CREATE FUNCTION ... RETURNS <expression>`, and `CREATE`/`ALTER RESOURCE GROUP` and `CREATE DATACACHE RULE`, whose conditions might be evaluated with the StarRocks semantics. They fail with the Spark parser error, followed by the hint ` The StarRocks parser can read this statement: to run it, execute SET sql_dialect = 'starrocks' first; it then runs with the StarRocks semantics.` The type and the code of the error do not change. Run them with `SET sql_dialect = 'starrocks'`, or write the table in the Spark syntax (`CREATE TABLE ... USING ... TBLPROPERTIES (...)`), which the Spark dialect reads itself.

A **query that only reads variables** is also handed to the StarRocks parser, because JDBC clients and tools send such queries and the Spark syntax has no `@@name` or `@name`: `SELECT @@autocommit`, `SELECT @@version_comment LIMIT 1`, `SELECT @@session.sql_mode, @a`. It has no `FROM` (or `FROM DUAL`), every select item is a variable by itself (an alias is allowed), and it has at most a `LIMIT` with a literal number and no offset. With anything else, such as another select item, a function or an operator on the variable, `DISTINCT`, `WHERE`, `GROUP BY`, `HAVING`, `ORDER BY`, `WITH`, a hint, `UNION`, `EXPLAIN`, or `INTO OUTFILE`, it is a query like any other.

Any other **query, and every write, is never handed to the StarRocks parser**, because the same text can have another meaning there (`||` is a logical OR, array subscripts start at 1, `length` counts bytes). A statement that the Spark parser cannot read is rejected with the Spark parser error, as with `enable_dialect_downgrade = false`. This covers:

- `SELECT`, `WITH`, `VALUES`, and `EXPLAIN` of a query or a write
- `INSERT`, `UPDATE`, `DELETE`, `MERGE`, loads, routine loads, pipes, and `EXPORT`
- `CREATE TABLE ... AS SELECT` (also with StarRocks clauses such as `PROPERTIES`), `CREATE VIEW`, and `ALTER VIEW`
- `SUBMIT TASK`, `PREPARE`, `EXECUTE`, and `DEALLOCATE PREPARE`
- `SET` of a variable to a subquery
- other statements that run data processing, such as `CALL` and `TRANSLATE`

A request of several statements is downgraded only when every statement in it is a session or management statement without an expression or a query that only reads variables; otherwise the whole request is rejected and none of it runs. This also applies when a management statement in StarRocks syntax is sent together with a query: send them separately. The hint is added only when every statement of the request is a definition or a session or management statement: a request with a query (a query that only reads variables included) or a write gets the Spark parser error alone. With `enable_dialect_downgrade = false` no statement is handed to the StarRocks parser and no hint is added.

The session and management statements that need the downgrade, such as `SHOW VARIABLES`, `KILL` and `EXECUTE AS`, are not available with `enable_dialect_downgrade = false`.

With JDBC server-side prepared statements (`useServerPrepStmts=true`), a statement with `?` parameters is rejected in the Spark dialect. Client-side prepared statements, the default of the driver, are not affected.

### Temporary tables

`CREATE TEMP TABLE`, `[CREATE OR] REPLACE TEMP TABLE`, and `DROP TEMP TABLE` follow the Databricks semantics of temporary tables. Open-source Spark 3.5 and 4.2 do not support these statements; the dialect accepts them with either `spark_version`. `TEMP` and `TEMPORARY` are the same keyword. The statements are translated by the Spark dialect itself and never fall back to the StarRocks parser, so the query of a CTAS keeps the Spark semantics (ANSI mode, type derivation), and its column types are those of a permanent CTAS of the same query. A temporary table is a StarRocks session temporary table: it is visible only to the session that created it.

- `CREATE TEMP TABLE [IF NOT EXISTS] t` takes one of a column list `(a INT, b STRING COMMENT '...')`, `AS query`, or `AS VALUES (...), (...) AS v(a, b)`.
- `CREATE OR REPLACE TEMP TABLE t ...` drops the session's table `t` if there is one and creates the new table. `REPLACE TEMP TABLE t ...` requires the table to exist and raises `Temporary table 't' doesn't exist` otherwise. The replacement is not atomic: if the creation or the query of the new table fails, the old table is already gone. `IF NOT EXISTS` together with `REPLACE` is an error.
- `DROP TEMP TABLE [IF EXISTS] t` drops the session's table. `PURGE` is accepted.
- The following are rejected with an error that names the clause: `USING`, `LOCATION`, `PARTITIONED BY`, `CLUSTER BY`, `OPTIONS`, `TBLPROPERTIES`, and also `EXTERNAL`, `CLUSTERED BY`, `SKEWED BY`, `ROW FORMAT`, and `STORED AS`. A name written with a database, such as `db.t`, is rejected in `CREATE`, `REPLACE`, and `DROP TEMP TABLE`: a temporary table belongs to the session, not to a database. A part of the statement that the dialect does not translate, such as a generated column, is rejected with `CREATE TEMPORARY TABLE is not supported: <reason>`.
- Name resolution: a table name without a database resolves to the session's temporary table first and then to the permanent table of the current database. A reference written with a database, such as `db.t` or `spark_catalog.db.t`, never resolves to a temporary table, in queries and in the target of `INSERT`, `UPDATE`, `DELETE`, and the other statements that name a table. This differs from the default StarRocks dialect, which finds the temporary table first whether or not the name has a database. Inside the body of a view, a table reference never resolves to a temporary table, with or without a database name, whichever dialect created the view: a query in the Spark dialect that reads a view reads the permanent tables of its definition even when the session has a temporary table of the same name. A query in the default StarRocks dialect that reads a view, whichever dialect created it, keeps the StarRocks rule and finds the temporary table first.

Known differences from Databricks:

- `DELETE` on a temporary table is rejected, as in Databricks. Re-create the table with the rows to keep instead, for example `CREATE OR REPLACE TEMP TABLE t AS SELECT ...`.
- `UPDATE` on a temporary table is rejected, while Databricks supports it, and `MERGE INTO` is not supported by the dialect at all. Re-create the table with `CREATE OR REPLACE TEMP TABLE ... AS SELECT` instead.
- `CREATE OR REPLACE TEMP TABLE t AS SELECT ... FROM t` and `REPLACE TEMP TABLE t AS ...`, a replacement whose query reads the temporary table it replaces (also in a subquery, a CTE body, or a join), is rejected with `cannot read the temporary table it replaces: t` before anything is dropped, so the old table and its rows stay as they were. Databricks supports this statement. Copy the rows to another temporary table first. A CTE of the same name, a reference written with a database, and a view body do not refer to the temporary table, so they are not affected.
- Databricks drops a temporary table 7 days after its creation at the latest. StarRocks has no such limit: the table is dropped when the session ends.
- Errors are StarRocks messages, not the Databricks error classes.

## Unsupported

The following Spark features are rejected with an explicit error. They are not emulated with StarRocks semantics.

- `CREATE [OR REPLACE] [GLOBAL] TEMPORARY VIEW`: temporary views need a session-level registry that StarRocks does not have. Use a persistent `CREATE VIEW` or a CTE instead.
- `CREATE [TEMPORARY] FUNCTION ... AS 'class' [USING JAR ...]`: register the UDF with `CREATE GLOBAL FUNCTION` instead.
- `UNPIVOT`.
- `*` as an argument of `struct`, `any_value`, `first`, or `last`, in `x IN (*)`, with `EXCEPT` inside a function call, of a struct column (`array(s.*)`), in a call with `FILTER` or `OVER`, and together with or inside a generator function of the select list. Write out the columns instead. `HAVING` without `GROUP BY` together with a generator function of the select list is rejected too.
- `GROUP BY` with only empty grouping sets and no aggregate function, together with a generator function of the select list, and `SELECT DISTINCT` of a window function with more than one empty grouping set (`GROUPING SETS ((), ())`). Aggregate in a subquery instead.
- Table-valued functions other than `range`, and `LATERAL` subqueries or `LATERAL` table-valued functions (`FROM t, LATERAL (SELECT ...)`, `LATERAL range(0, c)`). `LATERAL VIEW` is supported.
- `INTERVAL` values outside date and timestamp arithmetic: `date ± INTERVAL ...` and `timestamp ± INTERVAL ...` are supported, while a query whose value or column is an interval, such as `SELECT INTERVAL 10 YEAR 20 MONTH`, `extract(YEAR FROM INTERVAL ...)`, or an interval column of a `VALUES` table, is rejected because StarRocks has no interval type.
- A `DISTINCT` aggregate with a `FILTER` clause, such as `count(DISTINCT x) FILTER (WHERE c)`: rejected instead of being planned without the filter. A `FILTER` clause of a non-`DISTINCT` aggregate is supported.
- `spark.sql.legacy.ctePrecedencePolicy = LEGACY` (an outer CTE definition takes precedence over an inner one of the same name): `CORRECTED` and `EXCEPTION` are supported, see [Session variables and configuration](#session-variables-and-configuration).
- Query forms that the StarRocks planner cannot run, rejected with its own message: `EXCEPT ALL` and `INTERSECT ALL`; a correlated subquery whose correlation is not an equality (`Not support Non-EQ correlated predicate`), is outside its `WHERE` clause, is in a branch of a set operation (`EXISTS (SELECT ... WHERE z.c = t.c UNION SELECT ...)`, with `UNION`, `INTERSECT`, or `EXCEPT`: `Correlated subquery with UNION, INTERSECT or EXCEPT is not supported`; Spark 4.2 runs it, Spark 3.5 rejects it too), compares a constant with a quantifier (`1 = ANY (SELECT ... WHERE t.c = ...)`), or is an `IN` subquery with an aggregate (`c IN (SELECT count(*) + 1 ... WHERE t2.c = t1.c)`); an `EXISTS` subquery with `ORDER BY ... LIMIT` or a window function (4.2 accepts them next to the `HAVING` clause of an aggregate without `GROUP BY`); a subquery in `ORDER BY`; a `RANGE` window frame with two bounded offsets; `max`/`min` of a `STRUCT`; a `MAP` with `ARRAY` or `STRUCT` keys as a `GROUP BY` key; and Spark 4.2's `JOIN ... APPROX NEAREST n BY SIMILARITY`.
- `TRANSFORM ... USING`.
- `INSERT OVERWRITE [LOCAL] DIRECTORY`: StarRocks `INSERT INTO FILES(...)` is an unload and has no overwrite (directory cleanup) semantics, and it does not support the TEXTFILE/JSON formats.
- `TABLESAMPLE` by percentage, `BUCKET`, or bytes. Only `TABLESAMPLE (n ROWS)` is supported.
- `UPDATE` or `DELETE` with an alias for the target table, any `MERGE INTO` statement (the 4.1 line has no MERGE INTO statement), a column assignment qualified with the target table name such as `SET t.c1 = ...`, and a non-constant `TIMESTAMP AS OF`. StarRocks has no equivalent for these forms, so they are rejected instead of being silently ignored.
- `session_user()`: Spark 3.5.2 has no such function, so the Spark dialect rejects it (the default StarRocks dialect keeps supporting it). `user()` and `current_user()` are supported in both the keyword and the parenthesized form and return the bare user name, as Spark does (`current_user()` is `alice`, not `'alice'@'%'`), so a row filter such as `WHERE owner = current_user()` matches. A view stores the call and evaluates it for the user who queries the view.
- `percentile_approx` and `approx_percentile` as a window function. Spark evaluates `percentile_approx(x, 0.5) OVER (PARTITION BY g)` as a window aggregate, while StarRocks rejects the `OVER` clause with `Function 'spark_percentile_approx(...)' not supported with OVER clause`. Use the aggregate with `GROUP BY` instead.
- `percentile_cont(p) WITHIN GROUP (ORDER BY x) OVER (...)`: Spark evaluates it over the whole partition, while the dialect rejects it with `percentile_cont(p) WITHIN GROUP (ORDER BY x) with OVER is not supported in the Spark dialect`. Compute the percentile with `GROUP BY` and join it back. `median(x) OVER (...)` and `percentile(x, p) OVER (...)` are rejected by StarRocks for the same reason (`not supported with OVER clause`).
- `percentile_disc(p) WITHIN GROUP (ORDER BY x)`: Spark returns the first value whose cumulative distribution reaches `p`, as a `DOUBLE`, while the native `percentile_disc` picks another value for some inputs (`percentile_disc(0.5)` of `1, 2, 3, 4` is `2.0` in Spark and `3` natively), so the dialect rejects it instead of returning a different value.
- Functions that have no equivalent with the same semantics. The error message includes the reason, for example `hash` and `xxhash64` (Spark uses seed 42 and different type rules), `from_json` / `parse_json` (schema and VARIANT semantics), `sha` / `sha1`, `aggregate` / `reduce`, `zip_with`, `skewness` / `kurtosis` / `mode`, `bit_and` / `bit_or` / `bit_xor`, `regr_*`, `initcap`, `arrays_zip`, `arrays_overlap` and `array_except` of elements other than `FLOAT` or `DOUBLE` (see [NaN, signed zero, and result types](#nan-signed-zero-and-result-types)), and the seeded forms `rand(seed)` / `random(seed)` / `randn(seed)`.
- A Spark `DISTINCT` aggregate that the planner cannot deduplicate: the query is rejected with `DISTINCT aggregate … was not rewritten` instead of returning the aggregate of the duplicate values. The check follows the function call, which carries the dialect it was written in, so a view created in the default dialect keeps running unchanged. Several `DISTINCT` `count`, `sum`, or `array_agg` calls of one aggregation, such as `count(DISTINCT x), sum(DISTINCT x)` over a `UNION ALL` of constants, are deduplicated (in the default dialect as well; earlier releases returned `3, 4` instead of `2, 3`), and so are a single `count(DISTINCT ...)`, `sum(DISTINCT ...)`, and the deduplicating aggregates `array_agg`, `group_concat`, `spark_collect_list`, and `spark_collect_set`.
- A function that StarRocks has under the same name but that the dialect does not classify. Analysis fails with an explicit error instead of running the StarRocks function and returning a different result. Every function that Spark 3.5.2 and StarRocks share is classified as rewritten, rejected, proven equivalent, or accepted with a documented difference, so this error means the function was added to one side after this release. The check only covers statements parsed in the Spark dialect: a view or materialized view created in another dialect keeps running unchanged.

`ADD JAR`, `ADD FILE`, and `LIST JAR` are accepted for compatibility but ignored with a notice. The 4.1 line has no `SHOW WARNINGS`, so the notice is written to the FE log. No JAR is registered in the session, so it cannot be used to define a temporary function.

## Accepted semantic differences

Where StarRocks has an equivalent but the behavior is not identical, the dialect uses StarRocks semantics and does not change the StarRocks engine:

- **DECIMAL precision and scale**: Spark defaults a bare `DECIMAL` to `DECIMAL(10,0)` and derives intermediate precision and scale with Spark's rules. The dialect uses StarRocks precision, scale, and arithmetic rules, so intermediate types and rounding can differ. The result types of `avg`, `ceil`, and `floor` are the exception: see [Functions with Spark values](#functions-with-spark-values). So are `round` of a `DECIMAL`, which has Spark's type (`round(v, 1)` of a `DECIMAL(7,2)` is a `DECIMAL(7,1)`), and the unary minus of a `DECIMAL`, which keeps the type of its operand.
- **Cast leniency**: a non-constant `CAST(string AS INT)` or `CAST(string AS BIGINT)` uses Spark's integer parser: byte-wise whitespace trimming, one optional sign, no scientific notation, and a fractional part truncated toward zero (`'1.5'` becomes `1`, `'1e3'` becomes `NULL`, `'2147483648'` as `INT` becomes `NULL`). The choice between the strict ANSI form and the lenient form is made when the statement is analyzed, so a view keeps the behavior of the session that created it, and the ANSI error text is StarRocks-flavored rather than Spark's `CAST_INVALID_INPUT`. `CAST` to `TINYINT` or `SMALLINT` uses the same Spark parser, so `CAST('1.5' AS TINYINT)` is `1` and `CAST('128' AS TINYINT)` is `NULL`; with `spark_ansi_enabled` the strict parser raises for a fractional or out-of-range value instead. `TRY_CAST` and the implicit coercions added by the analyzer (`'1.5' = 1`) keep StarRocks cast rules (`TRY_CAST('1.5' AS TINYINT)` is `NULL` in both dialects). `spark_ansi_enabled` also maps ANSI mode to the overflow and division-by-zero `sql_mode` bits; Spark's strict ANSI cast behavior is otherwise not emulated. With `spark_ansi_enabled` on, a strict parse error is raised only for the rows whose expression is evaluated: `case when s rlike '^[0-9]+$' then cast(s as int) else -1 end` over (`'abc'`, `'12'`) returns `-1` and `12` without an error, as in Spark, because only the selected branch is evaluated. The non-ANSI baseline is unaffected, since the lenient parser returns `NULL` instead of raising. Cast conversions also differ at the numeric boundaries and for non-finite input: `CAST('NaN' AS DOUBLE)`, `CAST('Infinity' AS DOUBLE)`, and `CAST('-Infinity' AS DOUBLE)` are `NULL` in StarRocks and `NaN`/`±Infinity` in Spark; a `DOUBLE` or `FLOAT` outside the `INT`/`BIGINT` range or non-finite is `NULL` in StarRocks and an implementation-defined value in Spark (for example `CAST(1e30 AS INT)` is `NULL` in StarRocks, and Spark returns `2147483647` for the `FLOAT` case); a `DECIMAL` outside the integer range follows Spark without `spark_ansi_enabled` (see [Functions with Spark values](#functions-with-spark-values)), and with `spark_ansi_enabled` it is `NULL` while Spark raises `CAST_OVERFLOW`; a string cast to `DECIMAL` that exceeds the declared precision returns `NULL` in Spark and a saturated or over-wide value in StarRocks (for example `CAST('92233720368547758070000' AS DECIMAL(20,4))`); and a year-only date string such as `CAST('0042' AS DATE)` is `0042-01-01` in Spark and `NULL` in StarRocks.
- **TIMESTAMP precision and time zone**: `TIMESTAMP`, `TIMESTAMP_LTZ`, and `TIMESTAMP_NTZ` are mapped to `DATETIME`, which has no time zone. Fractional-second precision follows the StarRocks `DATETIME` type rather than Spark's fixed microsecond precision. Conversions that depend on the session time zone use the `time_zone` variable; Spark's timestamp-instant semantics are not preserved.
- **`abs` of the smallest value**: the Spark dialect follows Spark, where the value wraps: `abs(INT_MIN)` is `-2147483648` and `abs(BIGINT_MIN)` is `-9223372036854775808`, and the result keeps the type of the argument (`typeof(abs(i))` is `int`). Only the default StarRocks dialect returns the positive magnitude in a wider type (`2147483648` as a `BIGINT`).
- **`explode` of a NULL array**: `explode(CAST(NULL AS ARRAY<STRING>))` returns zero rows in Spark and raises `table function not support null parameter` in StarRocks.
- **`pmod` with `LARGEINT` or `DECIMAL256` arguments**: Spark has neither type, so such an argument runs the native StarRocks function. Every other argument type follows Spark: string arguments go through binary arithmetic, so `pmod(5, '3')` is `2.0` as a `DOUBLE` (and a non-numeric string is `NULL`); a `BOOLEAN`, `DATE`, `DATETIME`, or binary argument is an analysis error, as Spark's `DATATYPE_MISMATCH`; and numeric arguments keep the Spark `DECIMAL` result type and a zero divisor returns `NULL`.
- **`from_unixtime` outside years 1 to 9999**: a negative or very large second count that Spark renders as a five-digit year or a year before the common era is `NULL`, because the `DATETIME` type cannot represent it (for example `from_unixtime(-62167219200)` is `NULL` here).
- **`unix_timestamp` with two arguments / `to_timestamp` around a daylight-saving transition**: under the LEGACY parser, which the Spark 3.5 line uses, both engines follow `SimpleDateFormat`: a wall time inside a spring-forward gap is `NULL` (for example `to_timestamp('1986-05-04 02:30:00', 'yyyy-MM-dd HH:mm:ss')` in `Asia/Shanghai`), and a wall time in a fall-back overlap takes the standard offset, so `unix_timestamp('1986-09-14 01:30:00', 'yyyy-MM-dd HH:mm:ss')` is the +0800 instant `527016600`, and `Z`/`z` print `+0800`/`CST` for that repeated wall time. A value that is already a `TIMESTAMP`, such as `CAST('1986-09-14 01:30:00' AS TIMESTAMP)`, keeps the earlier offset instead, which is what Java's `ZonedDateTime` does for Spark's cast path. Under the CORRECTED policy Spark shifts gap times forward and resolves overlaps with the earlier offset, so those probes stay registered in the differential harness. These transitions occur in 1940-1949 and 1986-1991 in that zone.
- **Signed zero of a `DOUBLE` or `FLOAT` product**: the multiplication is the StarRocks one, which returns `0.0` whenever an operand is zero (it skips the multiplication for speed), so `f * -1`, `-1 * f`, `f * -0.0D` and `f * 0.0D * -1` of a `0.0` column are `0.0` here and `-0.0` in Spark, and so is a division or another expression of such a product (`(f * -1) / 3`). The difference shows only where the sign of a zero is visible: its text (`CAST(x AS STRING)`), `1 / x` (`-Infinity` in Spark), `atan2`, or a `DISTINCT` (see the next item). The unary minus (`-f`), a division of a column (`f / -1` is `-0.0`, as in Spark), and a product of two constants (`0.0D * -1`, folded with the IEEE product) keep the sign. For the same reason `NaN` or an infinity times zero is `0.0`, see [Known differences](#known-differences).
- **Keys of `NaN` and `-0.0` that keep the StarRocks semantics**: the keys of `GROUP BY`, `SELECT DISTINCT`, `UNION` / `INTERSECT` / `EXCEPT`, and an `IN` subquery follow Spark in a query written in the Spark dialect and in a view created in it; a view created before this release reads its StarRocks SQL, where these keys keep the StarRocks semantics (`-0.0` and `0.0` two groups), see Views under [ANSI mode](#ansi-mode). An aggregate argument that is also a group key reads the value, not the normalized key (`collect_list(x) ... GROUP BY x` keeps `-0.0`). A `MAP` with a `FLOAT` or `DOUBLE` in it keeps the StarRocks key; Spark rejects it as a key or normalizes it. A comparison of a column with a constant other than `NaN` (`x > 1.5`) is the StarRocks one, see [NaN, signed zero, and result types](#nan-signed-zero-and-result-types).
- **`percentile_cont` of a signed zero**: the linear interpolation of the StarRocks `percentile_cont` adds `0.0`, so a percentile between two `-0.0` values is `0.0`, where Spark returns `-0.0`.
- **`sum(DISTINCT)` and `avg(DISTINCT)` of `DOUBLE` signed zero**: `count(DISTINCT x)` counts `0.0` and `-0.0` as one value and every `NaN` as one value, as Spark does (see [NaN, signed zero, and result types](#nan-signed-zero-and-result-types)); `sum(DISTINCT x)` and `avg(DISTINCT x)` keep the StarRocks set, which also treats `0.0` and `-0.0` as one value in a single `DISTINCT` aggregate but may keep them apart when the query has several `DISTINCT` aggregates. The difference is registered in the differential harness as `dist_double_signed_zero`.
- **`hash` and `xxhash64`**: rejected rather than executed with different values, because Spark uses seed 42 and its own type rules.
- **`array_intersect`**: both dialects return the distinct common elements and keep NULL, but Spark does not define the element order and StarRocks does not preserve the order of the first array.
- **`get_json_object`**: a nested array or object is returned as re-serialized JSON with a space after `,` and `:`, so `get_json_object('{"a":{"b":[1,2]}}', '$.a')` returns `{"b": [1, 2]}` instead of Spark's `{"b":[1,2]}`. Scalars are returned unchanged.
- **`version()`**: returns the StarRocks version string, not the Spark version.
- **`localtimestamp()`**: returns the session's wall-clock time as a `DATETIME`, so `typeof(localtimestamp())` is `timestamp`, while Spark returns `timestamp_ntz`. The value is the one of `now()` and `current_timestamp()`. As in Spark, `now`, `current_timestamp`, and `localtimestamp` take no argument: `now(1)` raises `[WRONG_NUM_ARGS]` instead of running the StarRocks `now(precision)`.
- **`timestamp_millis` and `timestamp_micros`**: not available (`UNRESOLVED_ROUTINE`). `timestamp_seconds` and the numeric `to_timestamp` follow Spark: the seconds since the epoch with the fraction, before 1970 too, and `timestamp_seconds` raises `long overflow`, `Rounding necessary`, or `Overflow` as Spark does. A `DECIMAL` argument with more than 9 fraction digits is rounded to 9 digits first, so `Rounding necessary` is checked on that value.
- **`SELECT DISTINCT` with `typeof` of an aggregate**: `select distinct typeof(count(*)) from t` raises the StarRocks error for `DISTINCT` together with an aggregate, as `select distinct count(*) from t` does, while Spark returns one row. Without `DISTINCT`, `typeof` of an aggregate returns one row as in Spark.

## Functions with Spark values

The following functions cannot be reproduced by a StarRocks expression, so the dialect runs a backend function that implements the Spark rule. The same names keep their StarRocks behavior in every other dialect. The `spark_*` functions are internal backend builtins: `SHOW FUNCTIONS` lists user defined functions only, so they appear in `EXPLAIN` and in the query profile rather than there, and their argument and result types are not a stable interface, so call them only through the Spark dialect.

- `collect_list` and `collect_set` (`spark_collect_list`, `spark_collect_set`): NULL values are dropped, and an empty or all-NULL group returns an empty array.
- `avg` of a `DECIMAL`: the result is `DECIMAL(min(p + 4, 38), min(s + 4, 38))`, rounded once, HALF_UP, in the final division. Other argument types keep the StarRocks aggregate.
- `sum` and `avg` of a `DECIMAL(p, s)` with `p <= 28` (every `DECIMAL(7,2)` amount of TPC-DS, for example) run the native `sum`, and for `avg` the native `count`, and check only the final value: `sum` returns `DECIMAL(p + 10, s)` and is `NULL` (`try_sum` and ANSI off) or raises `[NUMERIC_VALUE_OUT_OF_RANGE]` (ANSI on) when the sum does not fit that type (`spark_decimal_check`); `avg` divides that exact sum by the count once and rounds HALF_UP to `DECIMAL(p + 4, s + 4)` (`spark_decimal_divide`), which is the value `spark_avg` computes. An empty or all-NULL group returns `NULL` for both, and `typeof` is the Spark type. Because the aggregates are the native ones, the native optimizations apply to them: the aggregate is pushed down below a join, and an aggregate materialized view with `sum(v)` and `count(v)` answers a Spark query at a coarser grain. The result differs from Spark only for a single group of more than 10^10 rows that mixes positive and negative values and whose partial sum leaves `DECIMAL(p + 10, s)` and comes back; below 10^10 rows no partial sum can leave the range, and in that case Spark's own result depends on how the rows are split into partitions as well. An argument that can raise an error keeps the behavior of the next item, so that a pushed-down aggregate never evaluates it for rows that a join removes: with ANSI mode on that is any argument with a `DECIMAL` division by a column or by zero, a `DECIMAL` `+`, `-`, `*` or `/` whose result type loses precision (more than 38 digits before the adjustment, such as `DECIMAL(38,10) * DECIMAL(38,10)`), an ANSI cast, or another function that raises in ANSI mode (`sum(price / quantity)` keeps `spark_sum`). A `DECIMAL` `+`, `-` or `*` whose exact result type has at most 38 digits, and a `DECIMAL` division by a non-zero constant whose exact result type has at most 38 digits as well, cannot raise and do not count, so `sum(price - discount)`, `sum((price - discount) / 2)`, `sum(price)` and `sum(CASE WHEN ... THEN price END)` run the native `sum`, and in every mode an argument with a function that always raises, such as `split_part` with a computed part number. The `DISTINCT` forms, a `PIVOT` aggregate, and an existing view or materialized view that stored `spark_sum` / `spark_avg` keep the behavior of the next item; a view created now stores the native form and keeps the Spark types.
- `avg` and `sum` of a `DECIMAL` with `p > 28`, their `DISTINCT` forms, and the forms with a raising argument (`spark_avg`, `spark_sum`), overflow to `NULL`: the accumulator is `DECIMAL(min(p + 10, 38), s)`, so a sum that does not fit stays `NULL` through the partial and final aggregation stages, and `avg` is `NULL` when the accumulated sum does not fit that type or the rounded quotient does not fit its result type. `sum` returns `DECIMAL(min(p + 10, 38), s)`; an empty or all-NULL group returns `NULL` for both. These aggregates are not pushed down below a join and do not use a materialized view rollup. A `DOUBLE` sum or average whose exact result exceeds the largest finite value can differ at that boundary: the engines accumulate in a different order, so Spark can overflow to `Infinity` while StarRocks stays at `1.7976931348623157e+308`, and either value changes with the input order; below the boundary the results agree within ordinary floating-point rounding.
- `ceil` and `floor` of a `DECIMAL`: the result is `DECIMAL(min(p - s + 1, 38), 0)`, or `DECIMAL(p, 0)` when the scale is 0, computed from the argument's own digits instead of through a HALF_EVEN cast. A `DOUBLE` argument runs `spark_ceil_double` / `spark_floor_double`: a `NaN` returns `0` and an out-of-range value saturates to the `BIGINT` boundary, as in Spark. An integral argument is returned unchanged as `BIGINT` without a `DOUBLE` round trip, so `ceil(cast(9007199254740993 as bigint))` keeps every digit and `floor(9223372036854775807)` does not overflow, as in Spark. A `LARGEINT` column, a type Spark does not have, is returned unchanged as `LARGEINT`.
- `round`, `bround`, and `ceil` / `ceiling` / `floor` with a scale (`spark_decimal_round`, `spark_double_round`, `spark_round`): `bround(x, d)` rounds HALF_EVEN and `round(x, d)` HALF_UP, with Spark's result types. A `DECIMAL(p, s)` argument returns `DECIMAL(min(p - s + 1 + min(s, d), 38), min(s, d))`, or `DECIMAL(min(max(p - s + 1, 1 - d), 38), 0)` for a negative `d`, so `bround(v, 1)` of a `DECIMAL(7,2)` is a `DECIMAL(7,1)` and `bround(1.25, 1)` is `1.2`. An integer keeps its type: `bround(25, -1)` is `20`, and an overflow wraps with ANSI mode off and raises `[ARITHMETIC_OVERFLOW]` with it on (`bround(2147483647, -1)` is `-2147483646`). A `DOUBLE` or `FLOAT` keeps its type. `ceil(x, d)` and `floor(x, d)` (Spark's `RoundCeil` and `RoundFloor`) first convert `x` to a `DECIMAL` as Spark does (`TINYINT` to `DECIMAL(3,0)`, `SMALLINT` to `DECIMAL(5,0)`, `INT` to `DECIMAL(10,0)`, `BIGINT` to `DECIMAL(20,0)`, `FLOAT` to `DECIMAL(14,7)`, `DOUBLE` to `DECIMAL(30,15)`) and return a `DECIMAL` with the same type rule, also for an integer and a scale of 0: `ceil(125, -1)` is `130`, a `DECIMAL(11,0)`, and `ceil(9223372036854775807, -1)` is `9223372036854775810`. A `DOUBLE` outside `DECIMAL(30,15)`, such as `1e300`, is `NULL` with ANSI mode off and raises `[NUMERIC_VALUE_OUT_OF_RANGE]` with it on, and `NaN` or `±Infinity` is `NULL`. A string argument of `ceil` or `floor` is converted to `DECIMAL(38,18)` first, so `ceil('1.5', 1)` is `1.5`, a `DECIMAL(22,1)`, and `ceil(NULL, 1)` is a `NULL` of that type. The scale must be a constant integer: `ceil(v, k)` and `ceil(v, NULL)` raise `[NON_FOLDABLE_ARGUMENT]`, and `round(v, k)` and `bround(v, k)` with a column `k` raise `[DATATYPE_MISMATCH.NON_FOLDABLE_INPUT]`, while `round(x, NULL)` and `bround(x, NULL)` return `NULL` (`round(2.5d, NULL)` is a `NULL` `DOUBLE`). The `DECIMAL` rounding is exact. A result that does not fit 38 digits raises an error with ANSI mode off and on, as Spark does: `[DECIMAL_PRECISION_EXCEEDS_MAX_PRECISION]` with `spark_version` 3.5 and `[NUMERIC_VALUE_OUT_OF_RANGE.WITHOUT_SUGGESTION]` with 4.2 (`ceil` of 38 nines as a `DECIMAL(38,0)` to the scale `-1`, for example). Only a result type of 38 digits can overflow, so `round(v, 1)` of a `DECIMAL(7,2)` column stays an ordinary expression for the conditional evaluation and the aggregate push-down. A view or materialized view stores these functions with their result types.
- **Behavior change of `round` of a `DOUBLE` or `FLOAT`**: with a constant scale (or none), `round` now rounds the decimal form that Spark rounds, `Double.toString` of the value (a `FLOAT` is widened to `DOUBLE` first), instead of the binary value, so `round(0.285d, 2)` is `0.29` as in Spark, where earlier builds returned `0.28` (the binary value of `0.285` is `0.28499999...`), and `round(-0.125d, 2)` is `-0.13`. `round` of a `FLOAT` returns a `FLOAT`, `round(f, 1)` of `1.15f` is `1.1` (`1.15f` is `1.149999976...`), and `NaN` and `±Infinity` are returned unchanged. `round(x, k)` with a column scale `k`, which earlier builds ran, now raises `[DATATYPE_MISMATCH.NON_FOLDABLE_INPUT]` as in Spark, and `round` of a `DECIMAL` now runs `spark_decimal_round`, so a result that leaves 38 digits raises the overflow error of the previous item. A view created by an earlier build keeps the former rounding until it is recreated.
- `percentile_approx` and `approx_percentile` (`spark_percentile_approx`): runs an exact port of Spark 3.5.2's Greenwald-Khanna summary (the same head buffer, compression threshold, merge deltas, and integer `targetError` arithmetic), and the result types follow Spark: `INT` truncates the quantile toward zero, `DECIMAL` keeps its precision and scale, and `DATE` / `TIMESTAMP` keep their own type. An `ARRAY<DOUBLE>` percentage returns `ARRAY<argument type>`, and an empty percentage array returns `NULL`. The optional third argument is Spark's accuracy (default `10000`, a constant integer in `(0, 2147483647]`), and the relative error is `1 / accuracy`. As in Spark, the percentage must be a constant in `[0, 1]` and must not be `NULL`, a non-numeric and non-date argument is an analysis error, and `DISTINCT` is supported. A `LARGEINT` argument (a type Spark does not have) and `DECIMAL256` keep the native `percentile_approx`. The digest matches Spark's for the same sequence of inserts and merges, but a distributed plan can merge partial states in a different order, so a quantile can still differ within the accuracy bound, as with any approximate aggregate. A `DECIMAL` percentile that does not fit the argument's precision after the conversion back from `DOUBLE` is `NULL`, as in Spark: `percentile_approx(CAST(99999999999999999 AS DECIMAL(17,0)), 0.5)` is `NULL`, and for an `ARRAY` percentage only the overflowing element is `NULL`. The conversion back to `DECIMAL` formats the `DOUBLE` with the Java 17 `Double.toString` form, the JVM that Spark 3.5 runs on (see `CAST(... AS STRING)` below), so a magnitude of at least 2^53 keeps the digit Spark keeps: `percentile_approx` of a `DECIMAL(38,0)` value such as `2707772172257312768` is `2707772172257312800` in both dialects. Java 19 and later print the shortest round-trip form instead (`2707772172257313000`); the dialect pins the Java 17 form while it targets Spark 3.5.2 and switches to the shortest form when the production Spark runs on Java 21.
- `sqrt`, `asin`, `acos`, `sin`, `cos`, `tan`, `atan`, `sinh`, `cosh`, `tanh`, `cbrt`, `exp`, `pow` / `power`, `atan2`, `cot`, `log(base, value)`, `log2`, and `sign` / `signum`: the functions keep `NaN` and `±Infinity` as values (`sqrt(-1)` is `NaN`, `exp(710)` is `Infinity`, `cot(0)` is `Infinity`, `log2(0)` and `log2(-1)` are `NULL`, `log(1, 2)` is `Infinity`, `sign(NaN)` is `NaN`), while the StarRocks functions return `NULL` at these boundaries. `ln` and `log10` already agree and stay native.
- `pmod` (`spark_pmod`): the remainder with the dividend's sign eliminated, `NULL` for a `NULL` argument or a zero divisor, with Spark's result types (the common numeric type, or the `DECIMAL` remainder type). Each argument is evaluated once, so `pmod(hash(uuid()), n)` and `pmod(cast(rand() * 100 as int) - 50, 7)` stay in `[0, n)`.
- `unix_timestamp` and `to_unix_timestamp` with one argument (`spark_unix_timestamp`), and `from_unixtime` (`spark_from_unixtime`): an instant before 1970-01-01 00:00:00 UTC is a negative second count, as in Spark. With `time_zone` set to `Asia/Shanghai`, `unix_timestamp(cast('1960-06-01 12:00:00' as timestamp))` is `-302472000`, `unix_timestamp(cast('1960-01-01' as date))` is `-315648000`, `unix_timestamp('1969-12-31 23:59:00')` is `-28860`, and `from_unixtime(-28860)` is `1969-12-31 23:59:00`. A string argument is parsed with the default pattern `yyyy-MM-dd HH:mm:ss`, and `from_unixtime` formats with the pattern rules below.
- `upper`, `ucase`, `lower`, and `lcase` (`spark_upper`, `spark_lower`): the case mapping is Unicode for every value, whatever `lower_upper_support_utf8` is, so `upper(s)` of `héllo wörld` is `HÉLLO WÖRLD` and `upper` of `straße` is `STRASSE`, as in Spark.
- `CAST(... AS STRING)` and the implicit string conversion of `concat`, `||`, and `concat_ws` (`spark_bool_to_string`, `spark_double_to_string`, `spark_float_to_string`): a `BOOLEAN` is `true` or `false`, and a `DOUBLE` or `FLOAT` is rendered with Java's `Double.toString` / `Float.toString` as on Java 17, the JVM of Spark 3.5: at least one fraction digit and scientific notation outside `[1e-3, 1e7)`, so `cast(1.0D as string)` is `1.0`, `cast(1.0E7D as string)` is `1.0E7`, `cast(4.35E-5D as string)` is `4.35E-5`, and `cast(1.0E23D as string)` is `9.999999999999999E22`. The same text is used by the other implicit string conversions: the `STRING` result of `CASE`, `IF`, `coalesce`, an `IN` list, a set operation column, and `array_join` elements (`CASE WHEN true THEN CAST(1 AS FLOAT) ELSE '2' END` is `1.0`, `array_join(array(true, false), ', ')` is `true, false`). A `TIMESTAMP` written as a string drops the trailing zeros of its fraction, as in Spark (`'$' || TIMESTAMP '1996-09-09 10:11:12.4'` is `$1996-09-09 10:11:12.4`, and its `length` is 21). The elements of an `ARRAY<BOOLEAN>`, `ARRAY<DOUBLE>`, or `ARRAY<FLOAT>` argument of `concat_ws` keep the StarRocks rendering.
- `CAST` of a `DECIMAL` to `TINYINT`, `SMALLINT`, `INT`, or `BIGINT` (`spark_decimal_to_*`): the value is truncated toward zero and an out-of-range value keeps the low bits, as in Spark without ANSI mode, so `CAST(CAST('12345678901.9' AS DECIMAL(20,1)) AS INT)` is `-539222987`. With `spark_ansi_enabled` the StarRocks cast applies (see [Accepted semantic differences](#accepted-semantic-differences)).
- `concat_ws`: every argument and the separator are evaluated once.
- `split_part`: an empty delimiter does not split, so a part of `1` or `-1` returns the whole string and any other part returns `''`, and any NULL argument returns NULL. A `0` part number that is a constant is an analysis error, as in Spark. A `0` produced per row raises `INVALID_INDEX_OF_ZERO`, as in Spark, with ANSI mode on or off; a guard that keeps the row away still works: `case when n = 0 then 'zero' else split_part('a,b', ',', n) end` over `n` in (`0`, `1`) is `zero` and `a`, and `n <> 0 and split_part(s, ',', n) = 'a'` does not raise.
- `date_format`, `from_unixtime`, `to_date`, `to_timestamp`, `to_unix_timestamp`, and `unix_timestamp` with a format: under `spark_time_parser_policy = 'LEGACY'`, formats and parses with `java.text.SimpleDateFormat` as follows (the default policies use `DateTimeFormatter`, see [Spark date-pattern policy](#spark-date-pattern-policy-legacy-vs-corrected)), including the `S` (fraction-of-second digits), `u` / `D` / `F` / `W` / `Y` / `w`, `a` / `h` / `k` / `K`, and `z` / `Z` / `X` pattern letters. The `y` year run follows the same parser: `yy` renders the two-digit year, and every other count N renders exactly N digits, zero padded, so year 2024 with `yyyyy` is `02024`, while year 999 with `yyy`, `yyyy`, and `yyyyyy` gives `999`, `0999`, and `000999`. Parsing consumes the same digit run, so `to_timestamp('000999-02-03', 'yyyyyy-MM-dd')` is `0999-02-03`. For `date_format`, a constant format that has an exact MySQL equivalent keeps the native function, so partition pruning still applies to `date_format` on a partition column, and a constant format whose year run is exactly 2 or 4 letters keeps the native `date_format` as well, while other year-run lengths run the Spark backend function. With constant arguments, `from_unixtime` and `to_date` with a format are folded into a literal when the planner can compute the same value as the backend and Spark: the format uses only `yyyy`, `MM`, `dd`, `HH`, `mm`, and `ss` with the separators `-`, `/`, `:`, `.`, `_`, and space, the year is between 1900 and 9999, and a parsed string is exactly in the form of the format and a valid date. So `dt = from_unixtime(1700000000, 'yyyyMMdd')` and `d = to_date('20231115', 'yyyyMMdd')` prune partitions; any other constant call is computed by the backend. Parsing with a format never uses the native functions: it runs the Spark backend function, because MySQL's `str_to_date` tolerates a value that does not supply every field of the pattern, accepts year 0, and clamps a pre-1970 instant to `0`: `to_timestamp('2024-01-05', 'yyyy-MM-dd HH:mm:ss')`, `unix_timestamp('2024-01-05', 'yyyy-MM-dd HH:mm:ss')`, `to_date('2024-01-05 xx', 'yyyy-MM-dd HH')`, `to_timestamp('2024-01-5 10:00', 'yyyy-MM-dd HH:mm:ss')`, and `to_date('0000-01-05', 'yyyy-MM-dd')` are `NULL` in both dialects. When the pattern names the year and the day of month together with a week or day-of-year letter, the day of month decides the date and the other field is only checked against it, as `SimpleDateFormat` does: `to_date('2024-02-29 09', 'yyyy-MM-dd w')`, `to_date('2024-02-29 5', 'yyyy-MM-dd W')`, `to_date('2024-02-29 5', 'yyyy-MM-dd F')`, and `to_date('2024-02-29 060', 'yyyy-MM-dd DDD')` are all `2024-02-29`, while a value that contradicts the date such as `to_date('2024-02-29 200', 'yyyy-MM-dd DDD')` or `to_date('2024-02-29 2', 'yyyy-MM-dd u')` is `NULL`. A pattern that names only the week-year `Y` builds the date from the week fields and ignores the month and day of month: `to_date('2023-12-31', 'Y-MM-dd')` is `2023-01-01`, the first day of week 1 of 2023, and `to_date('2024-02-29', 'Y-MM-dd')` is `2023-12-31`.
- `to_char` and `to_varchar` of a number: formats with Spark's numeric pattern (`0 9 . D , G $ S MI PR`), and a value that the pattern cannot represent fills every digit position with `#` (for example `##.#`). As in Spark 3.5, only numeric input is accepted: a date, timestamp, or binary argument is an analysis error.
- `to_json` (`spark_to_json`): the compact JSON text Spark writes with its default options. A view reads it the same as the query: the literal field values of `struct(...)` and `named_struct(...)` keep their types in the stored definition (`to_json(named_struct('a', 1e20D))` is `{"a":1.0E20}` from a view as well; see Literals in a view under [ANSI mode](#ansi-mode)). A `NULL` struct field is left out (`to_json(named_struct('a', 1, 'b', cast(null as string)))` is `{"a":1}`), a `NULL` array element or map value is `null`, a `DOUBLE` or `FLOAT` is written with Java's `Double.toString` / `Float.toString` of the Spark version (`1.0E20`, `1.0E-4`), `NaN` and the infinities as the strings `"NaN"`, `"Infinity"`, and `"-Infinity"`, a `DECIMAL` as `BigDecimal.toString` (`0E-8`), a `DATE` as `yyyy-MM-dd`, a `DATETIME` as `yyyy-MM-dd'T'HH:mm:ss.SSSXXX` in the session time zone (`2026-01-02T03:04:05.123+08:00`), and a binary as Base64. A map key is the text of Spark's internal value: a `DATE` key is the number of days since 1970-01-01 (`{"20454":1}`) and a `DATETIME` key the microseconds since the epoch. An argument that is not a struct, a map, or an array raises `[DATATYPE_MISMATCH.INVALID_JSON_SCHEMA]`. The default dialect keeps the StarRocks `to_json`, which returns the `JSON` type.
- `format_number` (`spark_format_number`): formats like Java's `DecimalFormat` with US symbols and HALF_EVEN rounding. An integer `d` gives `#,###,###,###,###,###,##0` with `d` decimal places (a negative `d` returns `NULL`); a string is a `DecimalFormat` pattern (`#`, `0`, `,`, `.`, quoted literals, `%`, `‰`, and a `;` negative subpattern), and an empty string is the pattern of `d = 0`. A `DECIMAL` and an integer are rounded exactly (`format_number(2.5, 0)` is `2`, `format_number(-0.5, 0)` is `-0`); a `DOUBLE` is rounded on its Java digits, with a tie decided by the exact binary value as Java does (`format_number(1.005D, 2)` is `1.00`); a `FLOAT` is widened to `DOUBLE` exactly first (`format_number(CAST(0.1 AS FLOAT), 10)` is `0.1000000015`). `NaN` is `NaN` and the infinities are `∞` and `-∞`. A string argument raises `[DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE]`.
- `encode` (`spark_encode`): encodes into `UTF-8`, `US-ASCII`, `ISO-8859-1`, `UTF-16` (with a big-endian byte order mark), `UTF-16BE`, `UTF-16LE`, or `UTF-32`. With `spark_version` 3.5 the charset name is case-insensitive and may be a Java alias of these seven (`utf8`, `latin1`, `ascii`, ...), and a character the charset cannot represent becomes `?`. With 4.2 only the seven names are accepted (any other raises `[INVALID_PARAMETER_VALUE.CHARSET]`) and such a character raises `[MALFORMED_CHARACTER_CODING]`.
- `map_from_entries` (`spark_map_from_entries`): builds the map from an array of two-field structs in array order. A `NULL` array or a `NULL` entry returns `NULL`, a `NULL` key raises `[NULL_MAP_KEY]`, and a repeated key raises `[DUPLICATED_MAP_KEY]`, as Spark's default `spark.sql.mapKeyDedupPolicy=EXCEPTION`. A `NaN` key repeats an earlier `NaN` key in both versions; a `-0.0` key follows the Spark version (see [Differences of the 4.2 mode](#differences-of-the-42-mode)).
- `map(...)` and `map_from_arrays` (`spark_map_from_arrays`): build the map in argument (array) order with the key checks of `map_from_entries`: a `NULL` key raises `[NULL_MAP_KEY]` and a repeated key raises `[DUPLICATED_MAP_KEY]` at the later key (`map(1, 'a', 1, 'b')`, which earlier builds returned as `{1:"b"}`), also when the repetition comes from the rows of a column (`map(g, 'a', 0, 'b')` with `g = 0`). The key and value types of `map(...)` are the common types of the StarRocks map constructor. `map_from_arrays` returns `NULL` for a `NULL` key or value array and raises `The key array and value array of MapData must have the same length.` for arrays of different lengths. A `NaN` key repeats an earlier `NaN` key; a `-0.0` key follows the Spark version (see [Differences of the 4.2 mode](#differences-of-the-42-mode)). An empty `map()` is the StarRocks constructor. `size(...)`, `cardinality(...)` or `array_size(...)` of an `array(...)` (and `size`/`cardinality` of a `map(...)`) constructor is the number of its elements, without building it, when Spark's optimizer folds it, that is when every element is free of side effects as Spark's optimizer sees it: a column, a literal, a `CAST` outside ANSI mode, or an `array(...)`, `map(...)` or `struct(...)` of such elements. The analysis decides it with the real types, after the steps Spark takes first: the `CAST` its type coercion adds to an element of another type (in ANSI mode that element is not free of side effects), `current_date()` and the other current-time and current-user functions as literals, a `CAST` of `NULL`, arithmetic with `NULL` and a `coalesce` of one non-`NULL` argument simplified away, and, when the size reads a column, the constant elements evaluated to literals and a `CAST` to the type a value already has dropped. So `size(map(g, 'a', 0, 'b'))` of an `INT` column `g` is `2` in both modes and `cardinality(map(cast(null as int), 1))` is `1` without an error, while `size(map(d + 0, 1, d + 0, 2))` builds the map and raises `[DUPLICATED_MAP_KEY]` like Spark, as do a function of a column, a unary minus, a struct field `s.f` and, in ANSI mode, a `CAST` of a column to another type (`size(map(cast(i as double), 1, d, 2))`, or `size(map(sm, 'a', 0, 'b'))` of a `SMALLINT` column, which the type coercion casts to `INT`); a constant that raises when Spark evaluates it (an ANSI overflow, a `map(...)` of constants with a repeated key) raises here as well. A map whose key is itself an `array(...)`, `map(...)` or `struct(...)` cannot be built in StarRocks, so its size is decided from the written elements: columns, literals and (outside ANSI mode) casts fold (`size(map(struct(d), 1, struct(d), 2))` is `2`); in ANSI mode the elements must have the same written type, and otherwise the statement fails with `Map key doesn't support type` where Spark returns the count or raises `[DUPLICATED_MAP_KEY]` (known difference). When the constructor is built, its elements are evaluated, so an ANSI error of an element raises (`size(array(i / 0))`). Known difference: a column of a subquery or view that Spark merges into the query keeps its definition in Spark (`size(map(z, 1, 0.0D, 2))` over `select d + 0 z` raises in Spark) and is a column here, so StarRocks returns the count. A size inside a lambda, and constant elements other than literals, casts, arithmetic, `coalesce` and the current-time functions next to a column, build the constructor, which gives the same count unless a key repeats or is `NULL`. The other cases are listed in [Known differences](#known-differences). The subscript `map(...)[key]` of a constructor with a key or value that is not a constant builds no map either, as Spark's optimizer makes it: it is `CASE WHEN key = k1 THEN v1 WHEN key = k2 THEN v2 ... END`, with `key` converted to the key type of the map, so the first matching key gives the value and nothing is checked (`map(g, 'a', 0, 'b')[0]` is `a` for `g = 0`, a `NULL` key matches no lookup, a `-0.0` key finds `0.0` and the other way round, in both versions), and a view stores the `CASE`. A constructor of constants is built first and raises as above (`map(1, 'a', 1, 'b')[g]`), and `element_at` and `try_element_at` of a constructor build the map and raise.
- `CAST` of an `ARRAY`, a `MAP`, or a `STRUCT` to `STRING` (`spark_complex_to_string`), also `TRY_CAST`: Spark's text, `[1, 2, 3]`, `{a -> 1, b -> 2}`, and `{1, x}` (a struct writes its values without the field names), at any depth (`[[1, 2], [3]]`, `[{a -> 1}]`). A `NULL` element, map value or field is written `null`, an empty array `[]`, an empty map `{}`, and a `NULL` value returns `NULL`. Each element is written as Spark casts it to `STRING`: a string or a binary as it is (no quotes), a `DOUBLE` or `FLOAT` with Java's text of the Spark version (`1.0E20`, `-0.0`, `NaN`), a `DECIMAL` with `BigDecimal.toString` (`1.50`, `0E-8`; with ANSI mode on Spark writes the plain form instead, see [Known differences](#known-differences)), a `DATE` as `yyyy-MM-dd`, a `TIMESTAMP` as `yyyy-MM-dd HH:mm:ss` with the fraction up to its last non-zero digit (`2026-01-02 03:04:05.123`), and a `BOOLEAN` as `true` or `false`. The default dialect keeps rejecting the cast.
- The unary minus of a `DOUBLE` or `FLOAT` (`negative`): the IEEE 754 negation, so `-f` and `negative(f)` are `-0.0` for a `0.0` column as in Spark (`-(-f)` and `0 - f` are `0.0`, and `(-f) / 3` is `-0.0`); the StarRocks form `(-1) * f` returned `0.0`. The default dialect is unchanged.
### NaN, signed zero, and result types

The dialect computes the following as Spark does. The changes reach a view through its stored definition, which is a StarRocks expression (a `CAST`, an `OR` of comparisons, or a Spark backend function), so a view created by an earlier build keeps the former behavior until it is recreated. The default dialect is unchanged.

- **Comparisons of `DOUBLE` and `FLOAT`**: `NaN` equals `NaN` and is greater than every other value, and `-0.0` equals `0.0`, for `=`, `<=>`, `!=`, `<`, `<=`, `>`, `>=`, `IN`, `BETWEEN`, the simple `CASE x WHEN v`, `nullif`, and the lookup `map(...)[key]` of a constructor. A comparison of two expressions becomes the StarRocks comparison combined with `x != x` tests (`x = y OR (x != x AND y != y)`); a comparison with the constant `NaN` becomes the `NaN` test of the other side; a comparison of two constants is folded. A comparison with any other constant (`x > 1.5`) keeps the StarRocks predicate, so it is still pushed down to the storage layer: for a `NaN` value it is false where Spark has `NaN > 1.5` true. An equality of columns of two different tables (a join key, also in `WHERE` and in a correlated subquery) compares `spark_float_key(x) = spark_float_key(y)`, the `BIGINT` bits of the values with `-0.0` as `0.0` and every `NaN` as one value, so the join stays a hash join and `NaN` matches `NaN`.
- **Comparisons of `ARRAY` and `STRUCT`**: the elements or fields are compared one by one, two `NULL` elements are equal, and a `NULL` element is less than every value, so `array(1, NULL) = array(1, NULL)` is true and `array(1, NULL) < array(1, 2)` is true; an array that is a prefix of another array is less than it; `NaN` and `-0.0` in an element compare as described above. The result is `NULL` only when a whole operand is `NULL`. This applies to `=`, `!=`, `<`, `<=`, `>`, `>=`, `IN` lists, the simple `CASE x WHEN v`, and `nullif`, at every nesting level, and runs as `spark_complex_compare(x, y) = 0` (or `< 0`, and so on). An equality of columns of two different tables compares `spark_complex_key(x) = spark_complex_key(y)`, so the join stays a hash join. `<`, `<=`, `>`, and `>=` of two `STRUCT` values and `BETWEEN` of `ARRAY` or `STRUCT` values are rejected, and a comparison of `MAP` values, an error in Spark, keeps the StarRocks result. The default dialect keeps its comparisons: `=` of two arrays is `NULL` when elements at the same position are `NULL`.
- **Keys of `DOUBLE` and `FLOAT`** (Spark's `NormalizeFloatingNumbers`): `GROUP BY` (also with `ROLLUP`, `CUBE`, and `GROUPING SETS`, and the implicit grouping columns of `PIVOT`), `SELECT DISTINCT`, `UNION`, `INTERSECT`, `EXCEPT`, and the `PARTITION BY` of a window group `-0.0` with `0.0` and every `NaN` together, and output the group value as `0.0` and `NaN` (`spark_normalize_floating`); `count(DISTINCT x)` counts the values the same way (`spark_float_key`). An `IN` subquery matches `-0.0` with `0.0` and `NaN` with `NaN`, also when only one side is a `DOUBLE` or `FLOAT`. The columns of a join `USING` and of a `NATURAL` join match in the same way at their common type (`FLOAT` and `DOUBLE`, `INT` and `DOUBLE`), and the join returns the column as it is stored, `-0.0` for a `-0.0`. A single column `NOT IN` subquery matches in the same way, with one exception: it is a top-level `AND` condition of a `WHERE`, `HAVING`, or `ON`, has no correlation, and has a column on the left. Spark uses a null aware anti join there, which compares the stored value with only `NaN` made one value: `WHERE x NOT IN (SELECT -0.0)` keeps `0.0` (measured on Spark 3.5.2 and 4.2.0; a `NOT IN` list compares with `=` and `0.0 NOT IN (-0.0)` is false). The default dialect keeps its keys: `-0.0` and `0.0` are two groups and do not join, a `NaN` join key does not match.
- **`IN` and `NOT IN` subqueries that are not a top-level condition**: in the `SELECT` list, in `OR`, in `CASE`, and so on, Spark makes them an existence join, which is `false` where SQL has `NULL`, for `x IN (subquery)` and for `x NOT IN (subquery)`; `NOT (x IN (subquery))` is the same as `x NOT IN (subquery)`. With a `NULL` literal on the left the result stays `NULL`. An `ON` condition that stays in the join (it reads both inputs, or the input whose rows an outer or anti join keeps) differs: Spark 3.5 keeps the `NULL`; in Spark 4.2 `IN` is `false` and `NOT IN` is `true`. With a constant on the left in an outer or anti join, `IN` keeps the `NULL` and `NOT IN` is `true` in both versions.
- **Keys of `ARRAY` and `STRUCT` with a `DOUBLE` or `FLOAT` in them**: the keys of the previous item treat such a value the same way, at every nesting level. `GROUP BY`, `SELECT DISTINCT`, and the set operations return the normalized value, `[0.0]` for `array(-0.0)` (`spark_complex_normalize`); `count(DISTINCT x)`, `PARTITION BY`, an `IN` subquery, `USING`, and `NATURAL` compare `spark_complex_key(x)`. The `NOT IN` subquery of the exception above keeps the StarRocks comparison, which has the result of Spark. A key without a `DOUBLE` or `FLOAT` in it keeps the StarRocks plan. `PARTITION BY` a `STRUCT` and `FULL JOIN ... USING` a `STRUCT` column are rejected.
- **`max`, `min`, `array_max`, and `array_min` of `DOUBLE` or `FLOAT`** (`spark_max`, `spark_min`, `spark_array_max`, `spark_array_min`): `NaN` is the greatest value, so `max` is `NaN` when a value is `NaN` and `min` skips `NaN` unless every value is `NaN`; a tie of `-0.0` and `0.0` keeps the earlier value, and `NULL` is skipped. These aggregates are not answered from the zone map or the column statistics (the zone map leaves `NaN` out), so `max(x)` of such a column is computed from the data. The default dialect keeps the StarRocks `max` and `min`, which skip every `NaN` (and return `-1.7976931348623157E308` / `1.7976931348623157E308` for a group of nothing but `NaN`, see [Known differences](#known-differences)).
- **Array set functions of `DOUBLE` or `FLOAT` elements** (`spark_array_distinct`, `spark_array_intersect`, `spark_array_except`, `spark_arrays_overlap`): `array_distinct`, `array_union`, `array_intersect`, `array_except`, and `arrays_overlap` follow the Spark version. Every `NaN` is one element in both versions. With `spark_version` 3.5, `-0.0` and `0.0` are two elements and the elements are written as they are (`array_distinct(array(-0.0, 0.0))` is `[-0.0, 0.0]`, `arrays_overlap(array(0.0), array(-0.0))` is `false`); with 4.2, `-0.0` is `0.0` and the result holds the normalized values (`array_distinct(array(-0.0, 0.0))` and `array_distinct(array(-0.0))` are `[0.0]`), as Spark 4.2 does. `arrays_overlap` returns `NULL` when no element is common, both arrays are not empty, and one of them has a `NULL` element. An integer or `DECIMAL` array combined with a `FLOAT` or `DOUBLE` array is compared in the wider type. `array_except` and `arrays_overlap` of other element types are rejected; `array_distinct`, `array_union`, and `array_intersect` of other element types keep the StarRocks functions. The elements of a nested array or a struct are not normalized: `array_distinct(array(array(0.0), array(-0.0)))` keeps both elements, where Spark keeps one (a known difference).
- **`array_contains`, `array_position`, `array_remove`, and `map_contains_key` of `DOUBLE` or `FLOAT`** (`spark_array_contains`, `spark_array_position`, `spark_array_remove`): `NaN` equals `NaN` and `-0.0` equals `0.0` in both versions (`array_contains(array(NaN), NaN)` is `true`, `array_remove(array(NaN, 1.0), NaN)` is `[1.0]`); `array_remove` keeps the other elements as they are. The default dialect keeps the StarRocks functions, which never find a `NaN`, keep every `NaN` in `array_distinct`, and treat `-0.0` as `0.0`. In the default dialect, a constant array is also folded by the planner, which compares the bits of the values, so `array_contains([0.0], -0.0)` of constants is `false` while the same values in columns give `true` (a known issue, see [Known differences](#known-differences)).
- **Sort order of `NaN`** (both dialects): `ORDER BY`, a `LIMIT` with `ORDER BY`, the `ORDER BY` of a window, `sort_array`, and `array_sort` order `NaN` after every other value (first with `DESC`), and `-0.0` equal to `0.0`, as Spark does. Earlier builds sorted `NaN` as `0` (between the negative and the positive values) in the default dialect too, and `array_sort` of an array with `NaN` could return the array unsorted.
- **`greatest` and `least` of `DOUBLE` or `FLOAT`** (`spark_greatest`, `spark_least`): `NaN` is the greatest value, a tie of `-0.0` and `0.0` keeps the earlier argument (`least(-0.0, 0.0)` is `-0.0`, `least(0.0, -0.0)` is `0.0`), and a `NULL` argument is skipped. Other types keep `array_max` / `array_min` of the arguments.
- **`BOOLEAN` arithmetic**: `+`, `-`, `*`, `/`, `%`, `div`, `try_add`, and the other `try_` arithmetic with a `BOOLEAN` operand raise `[DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES]` (`("BOOLEAN" and "INT")`), or `[DATATYPE_MISMATCH.BINARY_OP_WRONG_TYPE]` for two `BOOLEAN` operands. The unary minus, `abs`, `negative`, and `positive` of a `BOOLEAN`, `DATE`, or `TIMESTAMP` raise `[DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE]`. The unary plus `+x` is dropped by the parser, so `+b` of a `BOOLEAN` is accepted.
- **`CAST` of a `DATE` or `TIMESTAMP` to a number or `BOOLEAN`**: a `DATE` is `NULL` as a number or a `BOOLEAN` with ANSI mode off; with it on, and in `TRY_CAST` in both modes, the cast raises `[DATATYPE_MISMATCH.CAST_WITH_FUNC_SUGGESTION]` (`CAST_WITH_CONF_SUGGESTION` for `BOOLEAN`). A `TIMESTAMP` is the seconds since the epoch in the session time zone with the fraction: `CAST(ts AS DOUBLE)` is the microseconds divided by `1000000.0` (`-28800.000001` for `1969-12-31 23:59:59.999999` in `Asia/Shanghai`), `FLOAT` that value narrowed, a `DECIMAL` that `DOUBLE` converted with `spark_version` 3.5 and the exact microseconds with 4.2, and `BOOLEAN` whether the microseconds are not `0` (raising `CAST_WITH_CONF_SUGGESTION` with ANSI mode on). The StarRocks cast computed these from the `yyyyMMdd` digits.
- **`CAST(DOUBLE AS FLOAT)`** (`spark_double_to_float`): a value outside the `FLOAT` range is `Infinity` or `-Infinity`, as Java narrows it, also with ANSI mode on; the StarRocks cast returns `NULL`.
- **`FLOAT` arithmetic**: `+`, `-`, `*`, `%`, and the unary minus of `FLOAT` operands (and of a `FLOAT` and an integer with ANSI mode off) return a `FLOAT`, as in Spark: the operation runs on the `DOUBLE` values and the result is narrowed to `FLOAT` as Java does, so the maximum `FLOAT` times `2` is `Infinity` and `typeof(f + 1)` is `float`. With ANSI mode on a `FLOAT` and an integer are a `DOUBLE` operation, as in Spark. `/` is always `DOUBLE`. A `FLOAT` constant converts to `DOUBLE`, `DECIMAL`, or an integer with its `FLOAT` value, as a column does: `cast(cast(0.1 as float) as double)` is `0.10000000149011612` and `cast(0.1 as float) = 0.1D` is `false`. An exponent literal such as `1e-1` is a `DOUBLE`, as in Spark.
- **The unary minus of a string**: `-s` of a string column is the negation of `CAST(s AS DOUBLE)`, so `-'0'` is `-0.0`.
- **Result types**: `year`, `month`, `day`, `dayofmonth`, `hour`, `minute`, `second`, and `EXTRACT` / `date_part` of these fields are `INT`; `EXTRACT(SECOND FROM x)` and `date_part('second', x)` are a `DECIMAL(8,6)` with the fraction of the second (`5.123456`); `row_number`, `rank`, `dense_rank`, and `ntile` are `INT`; `grouping` is `TINYINT`; `size(NULL)` is the `INT` `-1`; `CAST('0' AS BIGINT) + 1` is a `BIGINT`. An `INT` result wraps on overflow as in Spark (`row_number() OVER (...) * 2147483647` of the second row is `-2`). A view and a `CREATE TABLE AS SELECT` store these types.

- `months_between` (`spark_months_between`): counts the whole calendar months between the two timestamps and adds the remaining days and time of day as a fraction of a 31-day month. When both arguments fall on the same day of the month, or both are the last day of their month (February included), the result is a whole number of months. The optional third argument `roundOff` (default `true`) rounds the result to 8 decimal places, and `false` returns the unrounded value. The result is `DOUBLE`, a NULL in any argument returns NULL, and the third argument must be `BOOLEAN`: an integer or a string is an analysis error, as in Spark.

The remaining differences of these functions are accepted:

- A format string that is a column is compiled once per row, and an unsupported pattern letter raises the error of Spark.
- The `z` pattern letter prints the abbreviation of the session time zone as the platform's time-zone database names it, which can differ from the abbreviation that Java prints for a zone other than the deployment's time zone, and `zzzz` prints the abbreviation rather than Java's long zone name.
- Under `spark_time_parser_policy = 'LEGACY'` the `S` pattern letter is the millisecond count padded with zeros to the number of letters, as in Spark's LEGACY parser, so a `DATETIME` value of `...123456` prints `.000123` for `ss.SSSSSS`; under the default policies it prints `.123456`. See [Spark date-pattern policy](#spark-date-pattern-policy-legacy-vs-corrected).
- Around the Gregorian cutover, Spark `LEGACY` derives the calendar fields from the hybrid Julian/Gregorian calendar while StarRocks uses the proleptic Gregorian calendar, so the weekday, week and day-of-year letters can differ. Measured (`date_format` of a literal timestamp, `Asia/Shanghai`): 0999-02-09 gives `E` = `Sat` and `u` = `6` in StarRocks but `Thu` and `4` in Spark `LEGACY`; 1582-10-04 gives `E` = `Mon`, `w` = `41`, `W` = `2`, `u` = `1` in StarRocks but `Thu`, `40`, `1`, `4` in Spark `LEGACY`; 1582-10-15 gives `w` = `42`, `W` = `3`, `F` = `3`, `D` = `288` in StarRocks but `40`, `1`, `1`, `278` in Spark `LEGACY`. Under Spark's default `CORRECTED` policy the two engines agree on these fields (0999-02-09 is `Sat`, 1582-10-04 is `Mon`, 1582-10-15 is `Fri`/`288`), but `CORRECTED` rejects the `LEGACY`-only letters `w`, `W`, `F` and `u` outright.
- For a timestamp before the time zone's first transition, `z` and `Z` print the platform time-zone database's historical data for the session zone (`LMT` and `+0805` for `Asia/Shanghai`), while Spark prints the current abbreviation and offset (`CST` and `+0800`). This is separate from the `zzzz` long-name difference above.
- `to_char` of a `DECIMAL256` value is rejected, because Spark 3.5 has no such type.
- `to_json` with a second argument (the options map, such as `timestampFormat`) is rejected. Spark applies the options.
- `to_json` writes nested JSON without spaces, as Spark does, while `get_json_object` and `json_tuple` still return a nested object or array re-serialized with spaces (see [Accepted semantic differences](#accepted-semantic-differences)), so the two can format the same value differently.
- `format_number` rejects the exponent pattern character `E` and the currency sign `¤`. The value of a `DECIMAL` is formatted with at most 10000 decimal places; a larger `d` raises an error. A `DOUBLE` or an integer keeps at most 340 decimal places, as in Java.
- `encode` supports only the seven charsets above. With `spark_version` 3.5, Spark also accepts any other Java charset, for example `encode('中', 'GBK')`; the dialect raises an error for it instead of returning different bytes.
- `map_from_entries`, `map(...)` and `map_from_arrays` do not support `spark.sql.mapKeyDedupPolicy=LAST_WIN`: a repeated key always raises an error.
- The lookup `m[key]` of a `map(...)` constructor that is read through a subquery or CTE column, such as `SELECT m[0] FROM (SELECT map(g, 'a', 0, 'b') m FROM t)`, builds the map and raises `[DUPLICATED_MAP_KEY]` for a repeated key; Spark's optimizer first merges the subquery and then simplifies the lookup as described for `map(...)[key]` above, so it returns `a`. A `NaN` lookup key finds a `NaN` key, as in Spark.
- `CAST` of an `ARRAY`, `MAP`, or `STRUCT` with an `INTERVAL` element to `STRING` is not available: StarRocks has no interval type (Spark writes `[INTERVAL '1' DAY]`). The scalar `CAST` of a `DECIMAL` to `STRING` keeps the StarRocks text (`0.00000000`), while an element of a complex value and Spark write `BigDecimal.toString` (`0E-8`) below an adjusted exponent of -6.
- The composite Spark-only rewrites `acosh`, `asinh`, `atanh`, `expm1`, `log1p`, `sec`, `csc`, and `hypot` run the Spark 3.5.2 formula in the backend and now match Spark's `NaN`, `±Infinity`, and domain-boundary results (`acosh(0.5)` is `NaN`, `atanh(1)` is `Infinity`, `expm1(710)` is `Infinity`, `sec(NaN)` is `NaN`, `csc(0)` is `Infinity`, `hypot(Infinity, NaN)` is `Infinity`, and `log1p(x)` for `x <= -1` is `NULL`). The comparisons, ordering, and grouping of `NaN` follow Spark (see [NaN, signed zero, and result types](#nan-signed-zero-and-result-types)).
- The default StarRocks dialect keeps its own result types (`sign` returns `FLOAT`, and `ceil` / `floor` of a `DECIMAL` return `BIGINT`). In the Spark dialect the types match Spark 3.5.2: `sign` returns `DOUBLE` for every argument type, `ceil` / `floor` of an integer returns `BIGINT`, and a `DECIMAL` argument follows the Spark precision and scale rules (for example, `ceil(1.5)` is `DECIMAL(2,0)` and `ceil(DECIMAL(10,2))` is `DECIMAL(9,0)`).

### Spark date-pattern policy (LEGACY vs CORRECTED)

`date_format`, `from_unixtime` with a format, `to_char` of a date or timestamp (4.2), and `to_date`, `to_timestamp`, `try_to_date`, `try_to_timestamp`, `to_unix_timestamp`, and `unix_timestamp` with a format follow `spark_time_parser_policy` (`spark.sql.legacy.timeParserPolicy`). Its default follows Spark: `EXCEPTION` for 3.5 and `CORRECTED` for 4.2. Both use Spark's `java.time.format.DateTimeFormatter` rules; `LEGACY` uses the `java.text.SimpleDateFormat` rules described under the functions above. A session that needs the earlier StarRocks behavior (the `LEGACY` rules, which were the only ones before this release) runs `SET spark.sql.legacy.timeParserPolicy = LEGACY` (or `SET spark_time_parser_policy = 'LEGACY'`). The policy of a view is the one stored with it.

| Area | `LEGACY` | `CORRECTED` and `EXCEPTION` (the defaults) |
| --- | --- | --- |
| `S` fraction of second | milliseconds padded to the number of letters: `SSSSSS` of `...123456` is `000123`; parsing `ss.SSSSSS` of `12.1` is `.001` | the first N digits of the fraction: `S` is `1`, `SSSSSS` is `123456`; parsing reads 1 to N digits as a fraction (`12.1` is `.1`) |
| Optional sections `[ ]` | literal brackets | optional: `to_timestamp('2019-10-06 10:11', 'yyyy-MM-dd HH:mm[:ss.SSSSSS]')` parses |
| Parsing | leading spaces skipped, trailing text ignored, numeric fields of any width, `yy` in the 100 years from 80 years ago | the whole string must match, `MM`/`dd`/`HH` take exactly two digits, `yyyy` four (with a sign for more), `yy` is 2000..2099, fields that follow a variable width field without a separator keep their width (`yyyyMMdd`), invalid values and conflicting fields (`HH` with `a`, `DDD` with `MM-dd`) are invalid |
| Zones | `z`, `Z`, `X` | also `x`, `O`, `VV`, `ZZZZ` (`GMT+08:00`), `ZZZZZ`; `z` parses zone ids and the common short names (`PST`, `CST`: America/Chicago, `JST`, ...), `zzzz` the common long names (`China Standard Time`) |
| `Q`, `q` quarter | rejected | formatting only (`2`, `02`, `Q2`, `2nd quarter`) |
| `F` | the week of the month | 3.5: the aligned day of the week in the month (2024-02-29 is `1`); 4.2: the aligned week of the month (`5`) |
| `Y`, `w`, `W`, `u`, `e`, `c`, over-long styles (`MMMMM`, `EEEEE`, `ddd`, 7 or more `y`, 10 or more `S`, ...), `#`, `{`, `}`, `]` without `[` | accepted where SimpleDateFormat accepts them | `[INCONSISTENT_BEHAVIOR_CROSS_VERSION.DATETIME_PATTERN_RECOGNITION]` when SimpleDateFormat accepts the pattern, otherwise Spark's pattern error (3.5: `Illegal pattern character: Q`; 4.2: `[INVALID_DATETIME_PATTERN.*]`) |
| `E`, `F`, `q`, `Q` when parsing | accepted | rejected as above |
| A value the parser rejects | `NULL`, `[CANNOT_PARSE_TIMESTAMP]` with ANSI | the same with `CORRECTED`; with `EXCEPTION`, `[INCONSISTENT_BEHAVIOR_CROSS_VERSION.PARSE_DATETIME_BY_NEW_PARSER]` in every mode (`try_to_timestamp` included) when the `LEGACY` parser accepts the value, for example `to_timestamp('2024-01-05 xx', 'yyyy-MM-dd')` |

Differences that remain under `CORRECTED` and `EXCEPTION`: a parsed or formatted value outside the years 1..9999 is `NULL` (Spark returns `+10000-01-01` or a year 0 value); a zone name outside the common names above does not parse, and `zzzz` of a zone without a long name in StarRocks prints its abbreviation; `v` and `g` are rejected. The one-argument `unix_timestamp(string)` and `to_unix_timestamp(string)` parse `yyyy-MM-dd HH:mm:ss` under the policy as well, as Spark does. A constant format is checked before any row is read, as in Spark.

## Known differences

The following differences are known and accepted for this release. Each entry gives the symptom, where it applies
(the Spark dialect, the default StarRocks dialect, or both), the cause, and a verified workaround where there is one. The
differences that are listed in the earlier sections, such as the signed zero of a product or the boundaries of ANSI
mode, are not repeated here.

- **Floating-point keys in the native hash, serialization, and exchange.**
  *Symptom*: in the default dialect, `-0.0` and `0.0` are two groups of `GROUP BY` and `SELECT DISTINCT`, an equality
  join does not match them, and two `NaN` values with different bit patterns are two keys. A window `PARTITION BY` over
  such values can put `-0.0` and `0.0` into one partition or into two, depending on the parallelism: the hash
  distribution separates them while the sort, which compares them as equal, merges them within one instance. For the
  same reason the result of `count(DISTINCT x)` over such values can change with the plan.
  *Applies to*: the default dialect, and the parts of the Spark dialect that keep the StarRocks keys: a `MAP`
  value with a `DOUBLE` or `FLOAT` in it, and a view created before this release (see
  [Accepted semantic differences](#accepted-semantic-differences)).
  *Cause*: the hash, the serialization, and the exchange partitioning use the bit pattern of a `DOUBLE` or `FLOAT`
  value, while the sort comparator treats `-0.0` as `0.0` and every `NaN` as one value (see
  [NaN, signed zero, and result types](#nan-signed-zero-and-result-types)). Making them consistent in the native engine
  was postponed.
- **`max` and `min` of a group without a finite value in the default dialect.**
  *Symptom*: `max(x)` of a group whose values are all `NaN` is `-1.7976931348623157E308` and `min(x)` is
  `1.7976931348623157E308`; `max(x)` of a group of nothing but `-Infinity`, or of `NaN` and `-Infinity`, is
  `-1.7976931348623157E308` instead of `-Infinity`.
  *Applies to*: the default dialect. The Spark dialect runs `spark_max` and `spark_min` and returns `NaN` and
  `-Infinity` as Spark does.
  *Cause*: the native aggregate starts from the largest finite value of the opposite sign and skips `NaN`.
  *Workaround*: run the aggregate in the Spark dialect.
- **Constant folding of `array_contains`, `array_position`, and `array_remove` in the default dialect.**
  *Symptom*: with constant arguments, `array_contains([cast(0 as double)], -cast(0 as double))` is `0` and
  `array_remove([cast(0 as double), 1.0], -cast(0 as double))` keeps the `0`, while the same values read from a column
  give `1` and remove it. A constant `NaN` is found in a constant array, a `NaN` in a column is not.
  *Applies to*: the default dialect. The Spark dialect runs `spark_array_contains`, `spark_array_position`, and
  `spark_array_remove`, which the planner does not fold.
  *Cause*: the planner folds these three functions by comparing the bits of the values (`-0.0` is not `0.0`, `NaN` is
  `NaN`), while the backend compares them with `==` (the opposite in both cases).
  *Workaround*: use the Spark dialect, or read the values from a column.
- **Text of a zero `DECIMAL` inside an `ARRAY`, `MAP`, or `STRUCT` cast to `STRING` with ANSI mode on.**
  *Symptom*: `cast(array(cast(0 as decimal(10,8))) as string)` is `[0E-8]` and
  `cast(named_struct('a', cast(0.0000001 as decimal(20,10))) as string)` is `{1.000E-7}`; with ANSI mode on, Spark
  writes the plain forms `[0.00000000]` and `{0.0000001000}`. With ANSI mode off both write `BigDecimal.toString`.
  *Applies to*: the Spark dialect with `spark_ansi_enabled` on (the default of `spark_version` 4.2).
  *Cause*: `spark_complex_to_string` always writes `BigDecimal.toString`; Spark switches to the plain string in ANSI
  mode. The scalar `CAST` of a `DECIMAL` to `STRING` keeps the StarRocks text (`0.00000000`), which is the ANSI form.
  *Workaround*: cast the element to `STRING` first: `cast(array(cast(v as string)) as string)` is `[0.00000000]`, as in
  Spark with ANSI mode on.
- **A `percentile_cont` or `percentile_disc` percentage that is a constant expression in the default dialect (known risk).**
  *Symptom*: in the default StarRocks dialect, `percentile_cont(x, p)` or `percentile_disc(x, p)` whose `p` is a
  constant expression other than a literal, such as `pi() / 2`, and whose value is outside `[0, 1]` (or `NaN`) can make
  the backend process crash instead of raising an error.
  *Applies to*: the default dialect. The Spark dialect evaluates a literal or foldable percentage while it analyzes the
  statement, raises Spark's errors for a value out of range, and rejects a constant it cannot fold, so such a
  percentage does not reach the backend.
  *Cause*: the native aggregate does not check a percentage that the planner has not folded to a literal.
  *Workaround*: write the percentage as a literal.
- **A percentage that the Spark dialect cannot fold.**
  *Symptom*: `percentile_cont(sqrt(0.25)) WITHIN GROUP (ORDER BY x)` and `percentile(x, abs(-0.5))` raise
  `Spark SQL syntax is not supported yet: percentile_cont with a percentage that is a constant expression the Spark
  dialect cannot fold at analysis time`, while Spark folds the percentage and runs the query (`1.5` over the values
  `1` and `2`). When `percentile(x, p)` is out of range, the error names the function `percentile_cont(...)`, where
  Spark prints `percentile(x, p, 1)`; the error class is the same.
  *Applies to*: the Spark dialect.
  *Cause*: the dialect folds a percentage only from literals, casts, arithmetic, strings, `pi()`, and `e()`; any other
  function is not evaluated at analysis time, and passing it to the native aggregate is not safe (see the previous
  entry).
  *Workaround*: write the percentage as a literal.
- **Implicit casts of a set operation with ANSI mode on in Spark 4.2.**
  *Symptom*: when one branch of `UNION` or `UNION ALL` has a string column and another branch a numeric column at the
  same position, such as `SELECT map(1, 2), 'str' UNION ALL SELECT map(3, 4), 1`, Spark 4.2 with ANSI mode on casts the
  string to `BIGINT` and raises `[CAST_INVALID_INPUT]` for `'str'`; the dialect runs the query with the StarRocks common
  type of the branches.
  *Applies to*: the Spark dialect with `spark_version` 4.2 and ANSI mode on.
  *Cause*: the common type of a set operation is computed by the StarRocks analyzer, which does not apply Spark's ANSI
  coercion rules.
  *Workaround*: cast the columns of every branch to the type you want.
- **Two cases of the generated-alias check of `CREATE VIEW`.**
  *Symptom*: `CREATE VIEW v AS SELECT cast(s.a AS STRING) FROM t` of a struct field `s.a` is accepted, while Spark
  raises `[CREATE_PERMANENT_VIEW_WITHOUT_ALIAS]`. A CTE whose explicit column name is written exactly as the generated
  name, such as ``WITH c (`(id + 1)`) AS (SELECT id + 1 FROM t) SELECT * FROM c``, is rejected, while Spark accepts it.
  *Applies to*: `CREATE VIEW` in the Spark dialect with `spark_allow_auto_generated_alias_for_view` off (the default).
  *Cause*: the parse tree does not tell a struct field `s.a` from a qualified column `t.a`, and the analyzer fills the
  column names of a CTE with the names of its query, so a name of its own that equals the generated name cannot be
  told apart.
  *Workaround*: give the expression an alias, as Spark recommends.
- **Functions without a database in a view.**
  *Symptom*: a Spark view that calls a user-defined function of its database without the database name, such as
  `my_udf(x)`, may fail to resolve the function when it is queried from a session whose current database is another
  one. Tables without a database are resolved in the database the view was created in.
  *Applies to*: views created in the Spark dialect.
  *Cause*: when the view is read, the dialect adds the database of the view only to table names, not to function names.
  *Workaround*: query the view from its database.
- **Views in an external catalog.**
  *Symptom*: a view created in the Spark dialect in an external catalog that stores views, such as an Iceberg catalog,
  does not keep the Spark text and settings. It stores the StarRocks SQL of the analyzed query and is read with the
  StarRocks semantics, with the differences of a view created before this release (see Views under
  [ANSI mode](#ansi-mode)).
  *Applies to*: the Spark dialect, external catalogs.
  *Cause*: the view of an external catalog is written through the connector's view definition, which has no field for
  the Spark text.
- **`NaN` or an infinity multiplied by zero.**
  *Symptom*: `x * 0` of a `DOUBLE` or `FLOAT` `x` that is `NaN`, `Infinity`, or `-Infinity` is `0.0`, as is
  `cast('Infinity' as double) * 0`; Spark returns `NaN`, as IEEE 754 does.
  *Applies to*: both dialects, with ANSI mode on or off. The differential harness records it as `nz_nan_mul_zero`.
  *Cause*: the multiplication returns `0` for a zero operand without multiplying, the same cause as the signed zero of a
  product (see [Accepted semantic differences](#accepted-semantic-differences)). Keeping the shortcut was accepted for
  performance.
- **Statistics of a `STRUCT` field of an external Parquet table that contain `NaN` (known risk, not confirmed).**
  *Symptom*: a condition on a `DOUBLE` or `FLOAT` field of a `STRUCT` column, such as `s.x > 1.5`, is evaluated on the
  minimum and maximum that the Parquet file stores for the row group. If the program that wrote the file stored `NaN` as
  the maximum, a row group that contains matching rows might be skipped and its rows would be missing from the result.
  This has not been reproduced.
  *Applies to*: external tables in Parquet format, both dialects. Native tables are not affected: a native `STRUCT`
  column has no zone map.
  *Cause*: the Parquet reader turns `s.x OP constant` into a predicate on the field and filters row groups by the
  statistics without special handling of `NaN`.
  *Workaround*: none verified. If the data of such a field can contain `NaN`, check the results of these conditions
  against a full read.
- **`spark_unsupported_behavior` has no effect.**
  *Symptom*: the variable accepts any text, but an unsupported feature is always rejected with an error, whatever its
  value.
  *Applies to*: the Spark dialect.
  *Cause*: the variable is reserved; no code reads it. It is kept so that existing `SET` scripts do not fail.
  *Workaround*: none needed.
- **The remaining cases of `size` of a constructor.**
  *Symptom*: besides the two differences described under `map(...)` in
  [Functions with Spark values](#functions-with-spark-values) (a column of a subquery or view that Spark merges into the
  query, and a map whose key is itself an `array(...)`, `map(...)`, or `struct(...)`), the dialect builds the
  constructor where Spark folds it in these cases: a function next to a column that Spark folds to a constant (such as
  `abs(-1)` or `coalesce(1, 2)`), a string constant cast to another type in ANSI mode, a `size` inside a lambda, a
  `size` call that is copied after the statement is parsed, and a constant column of a subquery that Spark propagates
  into the query. The count is the same; the result differs only when a key repeats or is `NULL`, where the dialect
  raises `[DUPLICATED_MAP_KEY]` or `[NULL_MAP_KEY]` and Spark returns the count.
  *Applies to*: the Spark dialect.
  *Cause*: the dialect reproduces only the folding steps of Spark's optimizer that are described under `map(...)`.
  *Workaround*: write the key or element as a literal, or as a column without the function.
- **`LIMIT` and `OFFSET` with an expression.**
  *Symptom*: a constant expression such as `LIMIT 3 OFFSET 2 + 3` is rejected with
  `not supported: OFFSET with a non-literal value`, while Spark folds it and runs the query. A column, `NULL`, a string,
  or a `DECIMAL` (`OFFSET id`, `LIMIT null`, `OFFSET '2'`, `OFFSET 1.5`) is rejected by both, with that message here
  and with `[INVALID_LIMIT_LIKE_EXPRESSION.*]` in Spark. A negative value, an integer literal of another type than `INT`
  (`LIMIT 1L`), and a `LIMIT` plus `OFFSET` above `2147483647` raise Spark's errors.
  *Applies to*: the Spark dialect.
  *Cause*: the dialect reads `LIMIT` and `OFFSET` as integer literals when it parses the statement.
  *Workaround*: write the computed value as a literal.
- **The first column of a `CREATE TABLE` in the StarRocks catalog.**
  *Symptom*: `CREATE TABLE t (f DOUBLE, id INT)`, `CREATE TABLE t (m MAP<INT, INT>, id INT)`, and other tables whose
  first column is a `FLOAT`, `DOUBLE`, `ARRAY`, `MAP`, `STRUCT`, `JSON`, or another type that cannot be a sort key are
  rejected with `Data type of first column cannot be DOUBLE` (or the type), with or without `USING parquet`; Spark
  creates them. The same table with another first column, such as `CREATE TABLE t (id INT, f DOUBLE)`, is created.
  *Applies to*: the Spark dialect and the default dialect, for a table in the StarRocks catalog. A table of an external
  catalog (Hive, Iceberg) is not affected.
  *Cause*: a StarRocks native table keeps its rows sorted by a key made of its first columns, and these types cannot be
  part of the key.
  *Workaround*: put a column of another type first, for example an `id`, and select the columns in the order you need
  (or through a view).
- **`CREATE TABLE ... AS SELECT` of a `DOUBLE` or `FLOAT` expression.**
  *Symptom*: the column that `CREATE TABLE ... AS SELECT` creates for a `DOUBLE` or `FLOAT` expression is a
  `DECIMAL(38,9)` in the StarRocks catalog, where Spark creates a `DOUBLE`. For example, after
  `CREATE TABLE c AS SELECT 1 AS id, c1 FROM VALUES (1.5D) t(c1)`, `typeof(c1)` is `decimal(38,9)` (Spark: `double`),
  an inserted `1.23456789012D` is read back as `1.234567890`, and inserting `CAST('NaN' AS DOUBLE)` or a value above
  `DECIMAL(38,9)` fails with `Insert has filtered data`.
  *Applies to*: the Spark dialect and the default dialect, for a table in the StarRocks catalog.
  *Cause*: the column types of a native table created by `CREATE TABLE ... AS SELECT` are derived so that any column
  can be a sort key, which a floating-point type cannot.
  *Workaround*: create the table with an explicit column list (`CREATE TABLE c (id INT, c1 DOUBLE)`, with a first
  column that can be a key) and fill it with `INSERT INTO c SELECT ...`.
- **A second column of a `USING` name on one side of a join.**
  *Symptom*: when one side of `JOIN ... USING (a)` already has two columns `a`, for example
  `m1 JOIN m2 ON m1.b = m2.b JOIN m3 USING (a)`, the join uses the first one (`m1.a`) as the key and the other one
  (`m2.a`) does not appear in `SELECT *`; Spark lists it. `m2.a` and `m2.*` still return it. The key columns of both
  sides, also of nested `USING` and `NATURAL` joins, resolve by their qualified names (`m3.a`) and appear in a
  qualified star, as in Spark.
  *Applies to*: the Spark dialect and the default dialect.
  *Cause*: an unqualified `a` must resolve to the merged key column, so the analyzer keeps the other column of that
  name only for a qualified name.
  *Workaround*: select the column with its qualified name.
- **`ORDER BY` on top of `HAVING` that refers to a column under an aggregate.**
  *Symptom*: `SELECT SUM(col2) FROM v1 JOIN v2 USING (col1) GROUP BY v1.col1 HAVING MAX(v2.col1) > 5 ORDER BY MAX(v2.col1)`
  runs and orders by the aggregate; Spark 4.2.0 raises `UNRESOLVED_COLUMN.WITH_SUGGESTION` (or
  `UNSUPPORTED_EXPR_FOR_OPERATOR`), because its analyzer does not resolve a column under an aggregate in an `ORDER BY`
  above a `HAVING`.
  *Applies to*: the Spark dialect.
  *Cause*: StarRocks resolves the `ORDER BY` against the `FROM` clause whether or not there is a `HAVING`.
  *Workaround*: none needed.
- **Window functions over aggregates with an `ORDER BY` of aggregates in Spark 4.2.**
  *Symptom*: a query that has a window function over an aggregate (`SUM(SUM(col1)) OVER (...)`) or next to grouped
  columns and orders by an aggregate or a grouped expression, such as
  `SELECT col1 % 2, SUM(col1), SUM(SUM(col1)) OVER (PARTITION BY col1 % 2) FROM t GROUP BY col1, col1 % 2 ORDER BY SUM(col1)`,
  returns rows in the dialect, while Spark 4.2.0 raises `UNSUPPORTED_EXPR_FOR_OPERATOR` or
  `UNRESOLVED_COLUMN.WITH_SUGGESTION` (Spark 3.5.2 runs them).
  *Applies to*: the Spark dialect with `spark_version = 4.2`.
  *Cause*: a restriction of the Spark 4.2 analyzer that the dialect does not reproduce.
  *Workaround*: none needed.
- **`FILTER` conditions that are not checked for `BOOLEAN`.**
  *Symptom*: `count(*) FILTER (WHERE c)` and the aggregates that keep the StarRocks `<agg>_if` combinator for `FILTER`
  (such as `first`, `last`, `any_value`, `collect_list`, and `collect_set`) do not raise Spark's
  `INVALID_AGGREGATE_FILTER.NOT_BOOLEAN` (3.5: `FILTER expression is not of type boolean`) for a condition that is not
  a `BOOLEAN`: the condition is converted or rejected with a StarRocks message. The other aggregates raise Spark's
  error.
  *Applies to*: the Spark dialect.
  *Cause*: the combinator takes the condition as an ordinary argument.
  *Workaround*: write a `BOOLEAN` condition, such as `c = 'true'`.
- **Columns of `GROUP BY a, b GROUPING SETS (...)` that no grouping set contains.**
  *Symptom*: `SELECT a, b, c, count(d) FROM t GROUP BY a, b, c GROUPING SETS ((a))` is rejected with
  `... must be an aggregate expression or appear in GROUP BY`; Spark returns `NULL` for `b` and `c`.
  *Applies to*: the Spark dialect.
  *Cause*: StarRocks groups by the columns of the grouping sets only.
  *Workaround*: select `CAST(NULL AS <type>) AS b` for a column that no grouping set contains.
- **`GROUPING` and `GROUPING_ID` in `HAVING` or `ORDER BY`.**
  *Symptom*: `... GROUP BY CUBE(course, year) HAVING GROUPING(year) = 1`, `ORDER BY GROUPING(course)`, and the same
  uses of `grouping__id` are rejected with `HAVING clause cannot contain grouping` or
  `ORDER BY clause cannot contain grouping`.
  *Applies to*: the Spark dialect and the default dialect.
  *Cause*: the StarRocks analyzer accepts grouping functions in the select list only.
  *Workaround*: select the grouping function in a derived table and filter or order outside it.
- **Duplicate column names that Spark 4.2 still resolves.**
  *Symptom*: `SELECT col1 AS a, col2 AS a ... GROUP BY col2, a` and a CTE that selects the same column twice under
  names that differ only in case, and is read again by name, raise `Column '...' is ambiguous`; Spark 4.2.0 resolves
  them.
  *Applies to*: the Spark dialect.
  *Cause*: StarRocks treats every output column as a separate column; Spark knows that both names stand for the same
  column.
  *Workaround*: give the columns distinct aliases.
- **Rarer forms of the 4.2 extensions.**
  *Symptom*: with `spark_version = 4.2`, `first_value`, `last_value`, and the other aggregates that keep the
  `<agg>_if` combinator are rejected with `FILTER` over a window (sum, count, avg, min, max, and the other aggregates
  that ignore `NULL` run); a `HAVING` condition that is a numeric function of grouped columns only, such as
  `HAVING abs(k)`, is accepted as non-zero instead of raising `DATATYPE_MISMATCH.FILTER_NOT_BOOLEAN`; and after a join
  of a table with itself without aliases (`t JOIN t`), `t.c` reads the left side where Spark reports it as ambiguous.
  *Applies to*: the Spark dialect.
  *Cause*: forms that the dialect does not reproduce.
  *Workaround*: none needed.

- **`GROUP BY ALL` with a select alias named `all` or a lateral column alias.**
  *Symptom*: `SELECT a AS all, b FROM v1 GROUP BY all` runs and groups by `a` and `b`, where Spark resolves the
  select alias `all` before `GROUP BY ALL` and raises `MISSING_AGGREGATION` for `b`;
  `SELECT k AS lca, lca + 1 AS col FROM v1 GROUP BY all` runs, where Spark raises
  `UNSUPPORTED_FEATURE.LATERAL_COLUMN_ALIAS_IN_GROUP_BY`.
  *Applies to*: the Spark dialect, both versions.
  *Cause*: the dialect expands `GROUP BY ALL` from the analyzed select list without checking select aliases named
  `all` or lateral column aliases.
  *Workaround*: none needed.

- **Blank padding of `CHAR(n)` values.**
  *Symptom*: a `CHAR(n)` column returns its value without trailing blanks (`NetEa`), where Spark pads it to `n`
  characters on read (`NetEa  `); so do `length`, `base64`, `concat`, and the other functions of such a value, and an
  equality with a string padded with blanks (`c7 = 'NetEase               '`) finds no row.
  *Applies to*: the Spark dialect, both versions.
  *Cause*: StarRocks stores and compares a `CHAR(n)` value without the trailing blanks; the dialect does not add
  Spark's read-side padding.
  *Workaround*: `rpad(c, n, ' ')` where the padded text matters.

- **Unary plus of a column of an unsupported type.**
  *Symptom*: `+c` of a `DATE`, `TIMESTAMP`, `BOOLEAN`, `BINARY`, `ARRAY`, `MAP`, or `STRUCT` column returns the value,
  where Spark raises `DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE`; the literals and constructors (`+DATE '1999-01-01'`,
  `+map(1, 2)`) raise as in Spark.
  *Applies to*: the Spark dialect, both versions.
  *Cause*: the parser drops a unary plus before the type of a column is known.
  *Workaround*: none needed.

- **Text of an `ARRAY`, `MAP`, or `STRUCT` column in the result.**
  *Symptom*: a `DOUBLE` element of a complex value in the result set is written in the StarRocks form
  (`[9.223372036854776e+18]`), where the Spark client writes `[9.223372036854776E18]`.
  *Applies to*: the Spark dialect, both versions.
  *Cause*: the result set uses the StarRocks text of a complex value; `CAST(... AS STRING)` and `to_json` write
  Spark's text.
  *Workaround*: `CAST(c AS STRING)`.

- **`TIMESTAMP_NTZ` session type and a zone in `to_timestamp`.**
  *Symptom*: with `spark.sql.timestampType=TIMESTAMP_NTZ` (the `timestampNTZ` test files), `to_timestamp` of a value
  with a zone (`'2019-10-06 10:11:12.123UTC'`) converts it to the session time zone, where Spark drops the zone. A
  number is the seconds since the epoch in `to_timestamp(1)`, `try_to_timestamp(1)`, and `CAST(1 AS TIMESTAMP)`, where
  Spark returns `NULL` from `to_timestamp`/`try_to_timestamp` (`CAST_INVALID_INPUT` from `to_timestamp` with ANSI mode
  on) and rejects the `CAST` with `DATATYPE_MISMATCH.CAST_WITHOUT_SUGGESTION`; `timestamp_seconds(1)` is the same in
  both.
  *Applies to*: the Spark dialect, both versions.
  *Cause*: the dialect has no `TIMESTAMP_NTZ` session type; a `TIMESTAMP` is the session-local type.
  *Workaround*: remove the zone from the string.

- **Constant window order keys that the dialect keeps.**
  *Symptom*: `rank() OVER (ORDER BY 1)`, `lag(x) OVER (ORDER BY 1)`, and an aggregate over `ORDER BY 1` with a `ROWS`
  frame are rejected with `Expressions in the ORDER BY clause must not be constant`, where Spark treats every row as a
  peer. A constant partition key, and constant order keys of an aggregate with the default frame or a `RANGE` frame
  that holds the current row, are accepted as in Spark.
  *Applies to*: the Spark dialect, both versions.
  *Cause*: StarRocks rejects a constant window order key; the dialect drops it only where the result does not depend
  on the order.
  *Workaround*: remove the constant order key.

- **`MSCK REPAIR TABLE` and `ALTER TABLE ... RECOVER PARTITIONS` of a StarRocks table.**
  *Symptom*: on a table of the StarRocks catalog the statement fails with `can not refresh external table ... which
  type is OLAP`, where Spark repairs nothing and succeeds.
  *Applies to*: the Spark dialect, both versions.
  *Cause*: the statement is the StarRocks `REFRESH EXTERNAL TABLE`, which accepts external tables only.
  *Workaround*: skip the statement for a StarRocks table; a StarRocks table needs no partition repair.

- **Dates and timestamps outside the years 1 to 9999.**
  *Symptom*: `make_date(999999, 3, 18)` raises `DATETIME_FIELD_OUT_OF_BOUNDS`, and `DATE '999999-03-18'`,
  `DATE '-0001-1-28'`, and `TIMESTAMP '-1969-12-31 16:00:00'` are invalid literals, where Spark returns
  `+999999-03-18` and the other values. Beyond the year 294247, where Spark raises `long overflow`
  (`to_timestamp('294248', 'y')`), the dialect returns `NULL` as for any year above 9999.
  *Applies to*: the Spark dialect, both versions.
  *Cause*: the StarRocks `DATE` and `DATETIME` types hold the years 1 to 9999 only.
  *Workaround*: none.

- **A day of the month and a day of the year in one `LEGACY` pattern.**
  *Symptom*: under `spark_time_parser_policy = 'LEGACY'`, `to_timestamp('2020-30-365', 'yyyy-dd-DDD')` is `NULL`,
  where Spark returns `2020-12-30 00:00:00` because the two fields name the same day (Spark is `NULL` too when they
  disagree, as in `to_timestamp('2020-12-31', 'yyyy-dd-DDD')`). With ANSI the dialect raises `CANNOT_PARSE_TIMESTAMP`
  for it instead.
  *Applies to*: the Spark dialect, both versions, `LEGACY` policy.
  *Cause*: the dialect's `SimpleDateFormat` port rejects a pattern that sets the day twice.
  *Workaround*: use one of the two fields.

- **`spark.sql.binaryOutputStyle` and `BINARY` values in an `ARRAY`.**
  *Symptom*: a `BINARY` value is returned as its bytes whatever `spark.sql.binaryOutputStyle` says (Spark 4.2 can
  print it as `HEX`, `BASE64`, `HEX_DISCRETE` or `BASIC`, such as `537061726B` for `CAST('Spark' AS BINARY)`), and an
  `ARRAY` of `BINARY` is returned as JSON text with the bytes in lowercase hex (`["","537061726b"]`), where Spark
  prints `[,Spark]`.
  *Applies to*: the Spark dialect, both versions.
  *Cause*: the value is sent to the client as StarRocks sends a `VARBINARY`; the setting is a display option of the
  Spark client.
  *Workaround*: convert the value with `hex`, `base64`, or `CAST(... AS STRING)`.

- **The order of the keys of `json_object_keys`.**
  *Symptom*: `json_object_keys('{"b":1,"a":2}')` is `["a","b"]` and a repeated key is listed once, where Spark
  returns the keys in the order of the text (`["b","a"]`, `["a","a"]` for `'{"a":1,"a":2}'`); text after the object,
  as in `'{"k":1} x'`, is `NULL`, where Spark reads the first value (`["k"]`).
  *Applies to*: the Spark dialect, both versions.
  *Cause*: the keys come from the StarRocks `JSON` value of the text, which keeps its keys sorted and unique.
  *Workaround*: none.

- **A field of a `NULL` value in Spark 4.2.**
  *Symptom*: `SELECT col.a FROM (SELECT null AS col) t` fails with "Column '`col`.`a`' cannot be resolved", where
  Spark 4.2 returns `NULL` (3.5 raises `INVALID_EXTRACT_BASE_FIELD_TYPE`). The subscripts `col[0]` and `col['key']`
  of such a value are `NULL` in 4.2 as in Spark.
  *Applies to*: the Spark dialect, 4.2.
  *Cause*: StarRocks resolves `col.a` as the column `a` of a table `col`.
  *Workaround*: `CAST(NULL AS STRUCT<a: ...>)` gives the value a type.

- **A constant `NULL` with `IN` and an empty subquery under `spark.sql.legacy.nullInEmptyListBehavior`.**
  *Symptom*: `SELECT NULL IN (SELECT e FROM t_empty)` is `false` and `NULL NOT IN (...)` is `true`, where Spark returns
  `NULL` when `spark.sql.legacy.nullInEmptyListBehavior` is `true`. That is the default of Spark 3.5, and of Spark 4.2
  with ANSI mode off; Spark 4.2 with ANSI mode on returns `false` and `true` as well.
  *Applies to*: the Spark dialect, both versions.
  *Cause*: the dialect accepts the key and ignores it. An `IN` over no rows is `false` in SQL, whatever the operand is.
  *Workaround*: `CASE WHEN x IS NOT NULL THEN x IN (SELECT ...) END` is `NULL` for a `NULL` operand.

- **`MAP` with an `ARRAY`, `MAP`, or `STRUCT` key.**
  *Symptom*: `map(array(1), 1)` fails with `Map key doesn't support type: ARRAY<BIGINT>`, where Spark builds the map.
  *Applies to*: the Spark dialect, both versions.
  *Cause*: a StarRocks `MAP` key is a scalar type.
  *Workaround*: use a string key, for example `map(to_json(array(1)), 1)`.

- **`encode` under `spark.sql.legacy.javaCharsets` and `spark.sql.legacy.codingErrorAction`.**
  *Symptom*: with Spark 4.2's `SET spark.sql.legacy.javaCharsets = true`, `encode('hello', 'WINDOWS-1252')` still
  raises `INVALID_PARAMETER_VALUE.CHARSET`, and with `spark.sql.legacy.codingErrorAction = true` a character that the
  charset cannot hold still raises `MALFORMED_CHARACTER_CODING` instead of becoming `?`.
  *Applies to*: the Spark dialect, 4.2.
  *Cause*: the two keys are not supported; `encode` keeps the seven charsets listed above and the strict coding.
  *Workaround*: none.

- **Type names in a `CAST` to `ARRAY`, `MAP`, or `STRUCT` error.**
  *Symptom*: `CAST('[1,2]' AS ARRAY<STRING>)` raises `DATATYPE_MISMATCH.CAST_WITHOUT_SUGGESTION` as in Spark, and the
  message names the target as StarRocks writes it (`ARRAY<VARCHAR(65533)>` for `ARRAY<STRING>`).
  *Applies to*: the Spark dialect, both versions.
  *Cause*: the message is written from the StarRocks type.
  *Workaround*: none needed.

## Session variables and configuration

The following session variables and `SET` keys control the Spark dialect. They were added or changed with the
dialect; no FE (`fe.conf`) or BE (`be.conf`) configuration item belongs to it. Except for `sql_dialect` and
`enable_dialect_downgrade`, the variables only take effect while `sql_dialect` is `spark`. Set them with
`SET <variable> = <value>` (for every new session with `SET GLOBAL`) or, inside the Spark dialect, also with the
Spark key in the last column. The values a statement uses are read when it is parsed, and a
view stores them (see [Views](#ansi-mode)).

| Variable | Default | Values | Effect | Spark key |
|---|---|---|---|---|
| `sql_dialect` | `StarRocks` | `StarRocks`, `spark`, `trino` (any case) | The parser of the session. Another name selects the StarRocks parser. | - |
| `enable_dialect_downgrade` | `true` | `true`, `false` | In the Spark dialect, whether a session or management statement without an expression, or a query that only reads variables, that the Spark parser cannot read is handed to the StarRocks parser (see [Dialect downgrade](#dialect-downgrade)). A query or a write is never handed over. With `false` nothing is handed over, so `SHOW VARIABLES`, `KILL`, and `EXECUTE AS` fail in a Spark session. The Trino dialect keeps handing over every statement. | - |
| `spark_version` | `3.5` | `3.5`, `4.2` | The Spark release the dialect aligns with, see [Spark version](#spark-version). Another value is rejected with `spark_version must be one of 3.5, 4.2`. | - |
| `spark_ansi_enabled` | `default` | `default`, `true`, `false` | ANSI mode; `default` is off for 3.5 and on for 4.2, see [ANSI mode](#ansi-mode). `RESET spark.sql.ansi.enabled` sets it back to `default`. | `spark.sql.ansi.enabled` |
| `spark_time_parser_policy` | `default` | `default`, `LEGACY`, `CORRECTED`, `EXCEPTION` | The date-pattern policy; `default` is `EXCEPTION` for 3.5 and `CORRECTED` for 4.2, see [Spark date-pattern policy](#spark-date-pattern-policy-legacy-vs-corrected). | `spark.sql.legacy.timeParserPolicy` |
| `spark_cte_precedence_policy` | `default` | `default`, `CORRECTED`, `EXCEPTION` | Which definition a name of a nested `WITH` refers to when an outer `WITH` defines the same name: `CORRECTED` takes the inner one, `EXCEPTION` raises `[AMBIGUOUS_ALIAS_IN_NESTED_CTE]`. `default` is `EXCEPTION` for 3.5 and `CORRECTED` for 4.2. `LEGACY` is rejected. | `spark.sql.legacy.ctePrecedencePolicy` |
| `spark_legacy_size_of_null` | `true` | `true`, `false` | `size(NULL)` and `cardinality(NULL)` return `-1` when it is on and ANSI mode is off, `NULL` otherwise. | `spark.sql.legacy.sizeOfNull` |
| `spark_case_sensitive` | `false` | `true`, `false` | `false` resolves database, table, and alias names of a Spark statement case-insensitively, as Spark does. `spark.sql.caseSensitive = true` is rejected; `true` set on the variable keeps the StarRocks name resolution. | `spark.sql.caseSensitive` (only `false`) |
| `spark_allow_auto_generated_alias_for_view` | `false` | `true`, `false` | `true` lets `CREATE VIEW` keep a column name that Spark generates instead of raising `CREATE_PERMANENT_VIEW_WITHOUT_ALIAS`. | `spark.sql.legacy.allowAutoGeneratedAliasForView` |
| `spark_default_catalog` | `default_catalog` | a catalog name | The catalog that `spark_catalog` and a database name without a catalog refer to. | `spark.sql.defaultCatalog` |
| `spark_partition_overwrite_mode` | `static` | `static`, `dynamic` | `INSERT OVERWRITE` without a partition value (no `PARTITION` clause, or one without values): `static` replaces the whole table, `dynamic` only the partitions that the query writes. The Spark key accepts only these values; a value set on the variable directly is checked when an `INSERT OVERWRITE` runs. | `spark.sql.sources.partitionOverwriteMode` |
| `spark_strict_conf` | `false` | `true`, `false` | `true` makes `SET` of an unknown `spark.*` key fail instead of being ignored. | - |
| `spark_unsupported_behavior` | `error` | any text | Reserved. The dialect does not read it: an unsupported feature is always rejected. | - |

Other keys of `SET key = value` in the Spark dialect:

- `spark.sql.session.timeZone` sets `time_zone`.
- `spark.sql.autoBroadcastJoinThreshold` with a negative value sets `broadcast_row_limit = -1` (no broadcast join); another value is ignored, because StarRocks chooses the join strategy by cost and limits a broadcast table by rows.
- `spark.sql.parser.escapedStringLiterals = true` is rejected; `false` is ignored.
- Keys that change the meaning of a query, which the dialect implements only at the Spark default, are accepted at that default and ignored; another value is rejected with `Spark SQL syntax is not supported yet: <key>=<value>, the Spark dialect always runs with the default <default>`: `spark.sql.groupByOrdinal` (`true`), `spark.sql.orderByOrdinal` (`true`), `spark.sql.groupByAliases` (`true`), `spark.sql.legacy.setopsPrecedence.enabled` (`false`), `spark.sql.decimalOperations.allowPrecisionLoss` (`true`), `spark.sql.legacy.parser.havingWithoutGroupByAsWhere` (`false`), `spark.sql.legacy.allowParameterlessCount` (`false`), `spark.sql.legacy.exponentLiteralAsDecimal.enabled` (`false`), `spark.sql.ansi.enforceReservedKeywords` (`false`), `spark.sql.ansi.doubleQuotedIdentifiers` (`false`), `spark.sql.analyzer.lowerEmptyGroupingSetToGlobalAggregate.enabled` (`true`), and `spark.sql.prioritizeOrdinalResolutionInSort.enabled` (`true`). The statement is not handed to the StarRocks parser.
- Keys that have no effect on StarRocks, such as `spark.executor.*`, `spark.driver.*`, `spark.sql.adaptive.*`, `spark.sql.shuffle.partitions`, `spark.sql.parquet.*`, `spark.hadoop.*`, `hive.exec.dynamic.partition*`, and `mapreduce.*`, are accepted and ignored, also with `spark_strict_conf = true`. An unknown key is ignored too, unless `spark_strict_conf` is on. The notice of an ignored key goes to the FE log, because the 4.1 line has no `SHOW WARNINGS` channel.
- A key without a dot is a StarRocks variable, so `SET query_timeout = 600` and `SET spark_version = '4.2'` work in the Spark dialect.

Examples:

```sql
SET sql_dialect = 'spark';
SET spark_version = '4.2';                       -- Spark 4.2 semantics, ANSI on by default
SET spark.sql.ansi.enabled = false;              -- the same as SET spark_ansi_enabled = 'false'
SET spark.sql.sources.partitionOverwriteMode = dynamic;
SET spark.sql.defaultCatalog = hive_catalog;     -- spark_catalog.db.t and db.t read hive_catalog.db.t
SET sql_dialect = 'starrocks';                   -- back to the StarRocks parser
```
