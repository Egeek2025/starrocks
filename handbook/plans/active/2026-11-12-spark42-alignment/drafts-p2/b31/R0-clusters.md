# 第 31 批 R0 聚类报告(b30rc1 全量回放)

## s35

total=11180, in-scope=10343, oos=837; match=5751, P0=145, P1=378, P2=878, P3 known=675, unsupported=1861, blocked=535, tool=120

### s35 P0 (145 条, 73 簇)

| 簇 | 数量 | 样本 |
|---|---|---|
| rows differ: rows 1 != 0 | 11 | charvarchar:52 `select c7, c8, v, s from char_tbl4 where c7 = 'NetEase               '`; postgreSQL/with:43 `select * from test`; string-functions:159 `select to_binary('1', 'hex')` |
| rows differ: false != 1 | 10 | typeCoercion/native/binaryComparison:244 `SELECT ' ' < X'001F' FROM t`; typeCoercion/native/binaryComparison:245 `SELECT ' ' <= X'001F' FROM t`; typeCoercion/native/inConversion:56 `SELECT cast(1 as float) in (cast(1 as string)) FROM t` |
| rows differ: true != 0 | 10 | typeCoercion/native/binaryComparison:242 `SELECT ' ' > X'001F' FROM t`; typeCoercion/native/binaryComparison:243 `SELECT ' ' >= X'001F' FROM t`; typeCoercion/native/inConversion:105 `SELECT cast('1' as binary) in (cast('1' as binary)) FROM t` |
| rows differ: 1.0 != 1 | 6 | typeCoercion/native/caseWhenCoercion:56 `SELECT CASE WHEN true THEN cast(1 as float) ELSE cast(2 as string) END`; typeCoercion/native/caseWhenCoercion:68 `SELECT CASE WHEN true THEN cast(1 as double) ELSE cast(2 as string) EN`; typeCoercion/native/ifCoercion:56 `SELECT IF(true, cast(1 as float), cast(2 as string)) FROM t` |
| rows differ: 0123 != 2020 | 4 | string-functions:60 `SELECT hex(lpad(unhex('123'), 2))`; string-functions:61 `SELECT hex(lpad(unhex('12345'), 2))`; string-functions:74 `SELECT hex(rpad(unhex('123'), 2))` |
| rows differ: 1931-01-07 00:30:00 != NULL | 4 | datetime-legacy:119 `select TIMESTAMP_SECONDS(1230219000),TIMESTAMP_SECONDS(-1230219000),TI`; timestamp:17 `select TIMESTAMP_SECONDS(1230219000),TIMESTAMP_SECONDS(-1230219000),TI`; timestampNTZ/timestamp:17 `select TIMESTAMP_SECONDS(1230219000),TIMESTAMP_SECONDS(-1230219000),TI` |
| rows differ: 1012345678901234567890123456 != NULL | 3 | decimalArithmeticOperations:48 `select 1.0123456789012345678901234567890123456e34BD / 1.0`; decimalArithmeticOperations:49 `select 1.0123456789012345678901234567890123456e33BD / 1.0`; decimalArithmeticOperations:50 `select 1.0123456789012345678901234567890123456e32BD / 1.0` |
| rows differ: 1969-12-31 16:00:01 != NULL | 3 | datetime-legacy:138 `select to_timestamp(1)`; timestamp:36 `select to_timestamp(1)`; try_datetime_functions:1 `select try_to_timestamp(1)` |
| rows differ: 20 != 1 | 3 | columnresolution:14 `SELECT i1 FROM t1`; columnresolution:16 `SELECT t1.i1 FROM t1`; columnresolution:24 `SELECT t1.* FROM t1` |
| rows differ: N != N | 3 | charvarchar:49 `select c7, c8, v, s from char_tbl4 where c7 = c8`; charvarchar:54 `select c7, c8, v, s from char_tbl4 order by c7`; charvarchar:55 `select c7, c8, v, s from char_tbl4 order by v` |
| rows differ: N != NULL | 3 | charvarchar:48 `select c7, c8, v, s from char_tbl4`; charvarchar:75 `select left(c7, 2), left(c8, 2), left(v, 3), left(s, 2) from char_tbl4`; charvarchar:78 `select cast(c7 as char(1)), cast(c8 as char(10)), cast(v as char(1)), ` |
| rows differ: columns 4 != 3 | 3 | using-join:4 `SELECT nt1.*, nt2.* FROM nt1 left outer join nt2 using (k)`; using-join:18 `SELECT nt1.*, nt2.* FROM nt1 right outer join nt2 using (k)`; using-join:34 `SELECT nt1.*, nt2.* FROM nt1 inner join nt2 using (k)` |
| rows differ: rows 20 != 0 | 3 | postgreSQL/numeric:478 `SELECT t1.id1, t1.id2, t1.result, round(t2.expected, 30) as expected  `; postgreSQL/numeric:481 `SELECT t1.id1, t1.id2, t1.result, t2.expected     FROM num_result t1, `; postgreSQL/numeric:484 `SELECT t1.id1, t1.id2, t1.result, round(t2.expected, 80) as expected  ` |
| rows differ:  != NULL | 2 | charvarchar:74 `select substring(c7, 2), substring(c8, 2), substring(v, 3), substring(`; charvarchar:76 `select right(c7, 2), right(c8, 2), right(v, 3), right(s, 2) from char_` |
| rows differ: +999999-03-18 != NULL | 2 | datetime-special:1 `select make_date(999999, 3, 18), make_date(-1, 1, 28)`; timestampNTZ/datetime-special:1 `select make_date(999999, 3, 18), make_date(-1, 1, 28)` |
| rows differ: 0000000000 != 2020202020 | 2 | string-functions:57 `SELECT hex(lpad(unhex(''), 5))`; string-functions:71 `SELECT hex(rpad(unhex(''), 5))` |
| rows differ: 1 != 2 | 2 | cte-legacy:5 `WITH   t(c) AS (SELECT 1),   t2 AS (     SELECT (       SELECT max(c) `; intersect-all:18 `SELECT * FROM tab1 EXCEPT SELECT * FROM tab2 UNION ALL SELECT * FROM t` |
| rows differ: 1 != 3 | 2 | subquery/in-subquery/in-joins:22 `SELECT s1.id, s2.id as id2 FROM s1 LEFT OUTER JOIN s2 ON s1.id = s2.id`; subquery/scalar-subquery/scalar-subquery-count-bug:8 `select *, (select count(*) from r where l.a = r.c having count(*) >= 2` |
| rows differ: 1 != NULL | 2 | subquery/in-subquery/in-joins:24 `SELECT s1.id, s2.id AS id2 FROM s1 FULL OUTER JOIN s2 ON s1.id = s2.id`; subquery/in-subquery/in-joins:30 `SELECT s1.id, s2.id AS id2 FROM s1 FULL OUTER JOIN s2 ON s1.id = s2.id` |
| rows differ: 2 != 4 | 2 | grouping_set:10 `SELECT a + b, b, sum(c) FROM (VALUES (1,1,1),(2,2,2)) AS t(a,b,c) GROU`; postgreSQL/numeric:496 `SELECT t1.id1, t1.result, t2.expected     FROM num_result t1, num_exp_` |
| ...其余 53 簇 | 65 | |

### s35 P1 (378 条, 29 簇)

| 簇 | 数量 | 样本 |
|---|---|---|
| spark error: DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES | 147 | interval:155 `select interval '2' year + '3-3'`; interval:160 `select interval '2' year + str from interval_view`; interval:169 `select 1 + interval '2' month` |
| spark error: DATATYPE_MISMATCH.DATA_DIFF_TYPES | 90 | typeCoercion/native/inConversion:10 `SELECT cast(1 as tinyint) in (cast(1 as boolean)) FROM t`; typeCoercion/native/inConversion:11 `SELECT cast(1 as tinyint) in (cast('2017-12-11 09:30:00.0' as timestam`; typeCoercion/native/inConversion:12 `SELECT cast(1 as tinyint) in (cast('2017-12-11 09:30:00' as date)) FRO` |
| spark error: DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE | 45 | date:33 `select date_add('2011-11-11', 1L)`; date:34 `select date_add('2011-11-11', 1.0)`; date:35 `select date_add('2011-11-11', 1E1)` |
| spark error: INCOMPATIBLE_COLUMN_TYPE | 30 | typeCoercion/native/widenSetOperationTypes:10 `SELECT cast(1 as tinyint) FROM t UNION SELECT cast(2 as boolean) FROM `; typeCoercion/native/widenSetOperationTypes:22 `SELECT cast(1 as smallint) FROM t UNION SELECT cast(2 as boolean) FROM`; typeCoercion/native/widenSetOperationTypes:34 `SELECT cast(1 as int) FROM t UNION SELECT cast(2 as boolean) FROM t` |
| spark error: CONVERSION_INVALID_INPUT | 9 | string-functions:144 `select to_binary(' ab cdef= = ', 'base64')`; string-functions:146 `select to_binary('a', 'base64')`; string-functions:147 `select to_binary('a?', 'base64')` |
| spark error: long overflow | 9 | datetime-legacy:123 `select TIMESTAMP_SECONDS(1230219000123123)`; datetime-legacy:124 `select TIMESTAMP_SECONDS(-1230219000123123)`; datetime-parsing-invalid:0 `select to_timestamp('294248', 'y')` |
| spark error: INVALID_FORMAT.ESC_IN_THE_MIDDLE | 8 | postgreSQL/strings:54 `SELECT 'maca' LIKE 'm%aca' ESCAPE '%' AS `true``; postgreSQL/strings:55 `SELECT 'maca' NOT LIKE 'm%aca' ESCAPE '%' AS `false``; postgreSQL/strings:56 `SELECT 'ma%a' LIKE 'm%a%%a' ESCAPE '%' AS `true`` |
| spark error: Rounding necessary | 4 | datetime-legacy:127 `select TIMESTAMP_SECONDS(0.1234567)`; timestamp:25 `select TIMESTAMP_SECONDS(0.1234567)`; timestampNTZ/timestamp:25 `select TIMESTAMP_SECONDS(0.1234567)` |
| spark error: SECOND_FUNCTION_ARGUMENT_NOT_INTEGER | 4 | date:37 `select date_add('2011-11-11', '1.2')`; date:50 `select date_sub(date'2011-11-11', '1.2')`; datetime-legacy:37 `select date_add('2011-11-11', '1.2')` |
| spark error: INVALID_TEMP_OBJ_REFERENCE | 3 | postgreSQL/create_view:27 `CREATE VIEW v1_temp AS SELECT * FROM temp_table`; postgreSQL/create_view:61 `CREATE VIEW temporal1 AS SELECT * FROM t1 CROSS JOIN tt`; postgreSQL/create_view:71 `CREATE VIEW temporal5 AS SELECT * FROM t1 WHERE num IN (SELECT num FRO` |
| spark error: _LEGACY_ERROR_TEMP_2000 | 3 | postgreSQL/date:56 `select make_date(2013, 2, 30)`; postgreSQL/date:57 `select make_date(2013, 13, 1)`; postgreSQL/date:58 `select make_date(2013, 11, -1)` |
| spark error: CAST_INVALID_INPUT | 2 | postgreSQL/text:8 `select 'four: ' || 2+2`; postgreSQL/union:65 `SELECT cast('3.4' as decimal(38, 18)) UNION SELECT 'foo'` |
| spark error: CAST_OVERFLOW | 2 | postgreSQL/int8:66 `SELECT CAST(q1 AS int) FROM int8_tbl WHERE q2 <> 456`; postgreSQL/int8:68 `SELECT CAST(q1 AS smallint) FROM int8_tbl WHERE q2 <> 456` |
| spark error: DATATYPE_MISMATCH.MAP_FUNCTION_DIFF_TYPES | 2 | map:8 `select map_contains_key(map('1', 'a', '2', 'b'), 1)`; map:9 `select map_contains_key(map(1, 'a', 2, 'b'), '1')` |
| spark error: DECIMAL_PRECISION_EXCEEDS_MAX_PRECISION | 2 | literals:16 `select 1234567890123456789012345678901234567890.0`; postgreSQL/numeric:447 `INSERT INTO num_exp_power_10_ln VALUES (7,1716699575118597095.42330819` |
| spark error: INCOMPATIBLE_VIEW_SCHEMA_CHANGE | 2 | columnresolution-negative:30 `SELECT * FROM v1`; columnresolution-negative:35 `SELECT * FROM v2` |
| spark error: Invalid bit position | 2 | bitwise:30 `select getbit(11L, -1)`; bitwise:31 `select getbit(11L, 64)` |
| spark error: TABLE_OR_VIEW_NOT_FOUND | 2 | cte-legacy:17 `WITH   t1 AS (SELECT 1),   t2 AS (     WITH t3 AS (       SELECT * FRO`; cte-legacy:19 `WITH cte_outer AS (   SELECT 1 ) SELECT * FROM (   WITH cte_inner AS (` |
| spark error: UNRESOLVED_COLUMN.WITH_SUGGESTION | 2 | group-by:23 `SELECT a AS k, COUNT(b) FROM testData GROUP BY k`; postgreSQL/select_having:17 `SELECT 1 AS one FROM test_having HAVING a > 1` |
| spark error: ARITHMETIC_OVERFLOW | 1 | postgreSQL/int8:40 `SELECT '' AS three, q1, q2, q1 * q2 AS multiply FROM INT8_TBL` |
| ...其余 9 簇 | 9 | |

### s35 P2 (878 条, 118 簇)

| 簇 | 数量 | 样本 |
|---|---|---|
| dialect error: Column ? cannot be resolved. | 120 | cte:28 `select   (WITH q AS (select T.x) select * from q) from (select 1 x, 2 `; group-analytics:24 `SELECT course, year, grouping__id FROM courseSales GROUP BY CUBE(cours`; group-analytics:28 `SELECT course, year FROM courseSales GROUP BY CUBE(course, year) HAVIN` |
| dialect error: [UNRESOLVED_ROUTINE] No matching function with signature: double(varchar). | 90 | array:78 `select array_union(array(0.0, -0.0, DOUBLE("NaN")), array(0.0, -0.0, D`; array:79 `select array_distinct(array(0.0, -0.0, -0.0, DOUBLE("NaN"), DOUBLE("Na`; group-by:87 `SELECT col1, count(*) AS cnt FROM VALUES   (0.0),   (-0.0),   (double(` |
| dialect error: [UNRESOLVED_ROUTINE] No matching function with signature: smallint(varchar). | 43 | postgreSQL/int2:1 `INSERT INTO INT2_TBL VALUES (smallint(trim('0   ')))`; postgreSQL/int2:2 `INSERT INTO INT2_TBL VALUES (smallint(trim('  1234 ')))`; postgreSQL/int2:3 `INSERT INTO INT2_TBL VALUES (smallint(trim('    -1234')))` |
| dialect error: Unknown database ?. | 40 | columnresolution:8 `SELECT i1 FROM mydb1.t1`; columnresolution:10 `SELECT t1.i1 FROM mydb1.t1`; columnresolution:12 `SELECT mydb1.t1.i1 FROM mydb1.t1` |
| dialect error: Unknown table ?. | 36 | columnresolution:51 `SELECT mydb1.t5.* FROM t5`; describe:26 `DESC temp_Data_Source_View`; describe:40 `DROP VIEW temp_Data_Source_View` |
| dialect error: [UNRESOLVED_ROUTINE] No matching function with signature: boolean(varchar). | 30 | postgreSQL/boolean:3 `SELECT boolean('t') AS true`; postgreSQL/boolean:4 `SELECT boolean('   f           ') AS `false``; postgreSQL/boolean:5 `SELECT boolean('true') AS true` |
| dialect error: EXCEPT does not support ALL qualifier. | 29 | except-all:4 `SELECT * FROM tab1 EXCEPT ALL SELECT * FROM tab2`; except-all:5 `SELECT * FROM tab1 MINUS ALL SELECT * FROM tab2`; except-all:6 `SELECT * FROM tab1 EXCEPT ALL SELECT * FROM tab2 WHERE c1 IS NOT NULL` |
| dialect error: [UNRESOLVED_ROUTINE] No matching function with signature: int(varchar). | 29 | postgreSQL/int2:8 `SELECT '' AS four, i.* FROM INT2_TBL i WHERE i.f1 <> int('0')`; postgreSQL/int2:10 `SELECT '' AS one, i.* FROM INT2_TBL i WHERE i.f1 = int('0')`; postgreSQL/int2:12 `SELECT '' AS two, i.* FROM INT2_TBL i WHERE i.f1 < int('0')` |
| dialect error: [UNRESOLVED_ROUTINE] No matching function with signature: float(int(N)). | 28 | named-function-arguments:4 `create temporary view t2 as select * from values   ('val2a', 6S, 12, 1`; sql-compatibility-functions:9 `SELECT float(1), double(1), decimal(1)`; subquery/in-subquery/in-group-by:1 `create temporary view t2 as select * from values   ("t2a", 6S, 12, 14L` |
| dialect error: No matching function with signature: float(decimal(N, N)).. | 26 | array:4 `create temporary view primitive_arrays as select * from values (   arr`; datetime-legacy:120 `select TIMESTAMP_SECONDS(1.23), TIMESTAMP_SECONDS(1.23d), TIMESTAMP_SE`; datetime-legacy:128 `select TIMESTAMP_SECONDS(0.1234567d), TIMESTAMP_SECONDS(FLOAT(0.123456` |
| dialect error: INTERSECT does not support ALL qualifier. | 22 | intersect-all:2 `SELECT * FROM tab1 INTERSECT ALL SELECT * FROM tab2`; intersect-all:3 `SELECT * FROM tab1 INTERSECT ALL SELECT * FROM tab1 WHERE k = 1`; intersect-all:4 `SELECT * FROM tab1 WHERE k > 2 INTERSECT ALL SELECT * FROM tab2` |
| dialect error: [UNRESOLVED_ROUTINE] No matching function with signature: float(varchar). | 21 | postgreSQL/float4:6 `SELECT float('NaN')`; postgreSQL/float4:7 `SELECT float('nan')`; postgreSQL/float4:8 `SELECT float('   NAN  ')` |
| dialect error: Expressions in the PARTITION BY clause must not be constant: N (in count(*) OVER (PAR | 20 | typeCoercion/native/windowFrameCoercion:1 `SELECT COUNT(*) OVER (PARTITION BY 1 ORDER BY cast(1 as tinyint)) FROM`; typeCoercion/native/windowFrameCoercion:2 `SELECT COUNT(*) OVER (PARTITION BY 1 ORDER BY cast(1 as smallint)) FRO`; typeCoercion/native/windowFrameCoercion:3 `SELECT COUNT(*) OVER (PARTITION BY 1 ORDER BY cast(1 as int)) FROM t` |
| dialect error: [AMBIGUOUS_ALIAS_IN_NESTED_CTE] Name ? is ambiguous in nested CTE. Please set ? to ?  | 16 | cte-legacy:4 `WITH   t AS (SELECT 1),   t2 AS (     WITH t AS (SELECT 2)     SELECT `; cte-legacy:6 `WITH   t AS (SELECT 1),   t2 AS (     WITH t AS (SELECT 2),     t2 AS `; cte-legacy:10 `WITH t AS (SELECT 1) SELECT (   WITH t AS (SELECT 2)   SELECT * FROM t` |
| dialect error: [UNRESOLVED_ROUTINE] No matching function with signature: binary(varchar). | 16 | postgreSQL/strings:2 `SELECT binary('\\xDeAdBeEf')`; postgreSQL/strings:3 `SELECT binary('\\x De Ad Be Ef ')`; postgreSQL/strings:4 `SELECT binary('\\xDe00BeEf')` |
| dialect error: RANGE is only supported with both the lower and upper bounds UNBOUNDED or one UNBOUND | 13 | postgreSQL/window_part2:2 `SELECT sum(unique1) over (order by four range between 2 preceding and `; postgreSQL/window_part2:3 `SELECT sum(unique1) over (order by four desc range between 2 preceding`; postgreSQL/window_part2:4 `SELECT sum(unique1) over (partition by four order by unique1 range bet` |
| dialect error: Invalid date or timestamp literal: N-N-N N:N:08Z. | 12 | datetime-legacy:134 `select UNIX_SECONDS(timestamp'2020-12-01 14:30:08Z'), UNIX_SECONDS(tim`; datetime-legacy:135 `select UNIX_MILLIS(timestamp'2020-12-01 14:30:08Z'), UNIX_MILLIS(times`; datetime-legacy:136 `select UNIX_MICROS(timestamp'2020-12-01 14:30:08Z'), UNIX_MICROS(times` |
| dialect error: ERROR Cannot invoke ? because ? is null | 11 | charvarchar:21 `alter table char_tbl1 add columns (d char(5))`; postgreSQL/create_view:127 `alter table tt2 add column d int`; postgreSQL/create_view:128 `alter table tt2 add column e int` |
| dialect error: ERROR VectorizedInPredicate value not const backend [id=N] [ | 11 | typeCoercion/native/inConversion:151 `SELECT cast(1 as tinyint) in (cast(1 as tinyint), cast(1 as decimal(10`; typeCoercion/native/inConversion:163 `SELECT cast(1 as smallint) in (cast(1 as smallint), cast(1 as decimal(`; typeCoercion/native/inConversion:175 `SELECT cast(1 as int) in (cast(1 as int), cast(1 as decimal(10, 0))) F` |
| dialect error: The value expression of a PRECEDING/FOLLOWING clause of a RANGE window must be implic | 11 | postgreSQL/window_part2:17 `select id, f_float4, first(id) over w, last(id) over w from numerics w`; postgreSQL/window_part2:18 `select id, f_float4, first(id) over w, last(id) over w from numerics w`; postgreSQL/window_part2:19 `select id, f_float4, first(id) over w, last(id) over w from numerics w` |
| ...其余 98 簇 | 254 | |

### s35 P3 known (675 条, 155 簇)

| 簇 | 数量 | 样本 |
|---|---|---|
| rows differ: columns 3 != 6 | 57 | change-column:1 `DESC test_change`; change-column:3 `DESC test_change`; change-column:5 `DESC test_change` |
| error class: DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES vs Implicit casting for decimal arithmetic opera | 42 | typeCoercion/native/decimalPrecision:29 `SELECT cast('1' as binary) + cast(1 as decimal(3, 0)) FROM t`; typeCoercion/native/decimalPrecision:30 `SELECT cast('1' as binary) + cast(1 as decimal(5, 0)) FROM t`; typeCoercion/native/decimalPrecision:31 `SELECT cast('1' as binary) + cast(1 as decimal(10, 0)) FROM t` |
| error class: INCOMPATIBLE_COLUMN_TYPE vs Getting analyzing error. Detail message | 42 | except-all:10 `SELECT * FROM tab1 EXCEPT ALL SELECT array(1)`; intersect-all:7 `SELECT * FROM tab1 INTERSECT ALL SELECT array(1), 2`; typeCoercion/native/widenSetOperationTypes:9 `SELECT cast(1 as tinyint) FROM t UNION SELECT cast('2' as binary) FROM` |
| error class: DATATYPE_MISMATCH.DATA_DIFF_TYPES vs Not support cast VARBINARY(-1) to DOUBLE. backend  | 40 | typeCoercion/native/inConversion:9 `SELECT cast(1 as tinyint) in (cast('1' as binary)) FROM t`; typeCoercion/native/inConversion:21 `SELECT cast(1 as smallint) in (cast('1' as binary)) FROM t`; typeCoercion/native/inConversion:33 `SELECT cast(1 as int) in (cast('1' as binary)) FROM t` |
| error class: DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES vs Getting analyzing error. Detail message | 36 | typeCoercion/native/decimalPrecision:469 `SELECT pmod(cast('1' as binary), cast(1 as decimal(3, 0))) FROM t`; typeCoercion/native/decimalPrecision:470 `SELECT pmod(cast('1' as binary), cast(1 as decimal(5, 0))) FROM t`; typeCoercion/native/decimalPrecision:471 `SELECT pmod(cast('1' as binary), cast(1 as decimal(10, 0))) FROM t` |
| error class: TABLE_OR_VIEW_NOT_FOUND vs Getting analyzing error. Detail message | 26 | cte:2 `WITH s AS (SELECT 1 FROM s) SELECT * FROM s`; cte:3 `WITH r AS (SELECT (SELECT * FROM r)) SELECT * FROM r`; cte:5 `WITH s1 AS (SELECT 1 FROM s2), s2 AS (SELECT 1 FROM s1) SELECT * FROM ` |
| error class: UNRESOLVED_COLUMN.WITH_SUGGESTION vs Getting analyzing error. Detail message | 25 | columnresolution-negative:18 `SELECT db1.t1.i1 FROM t1, mydb2.t1`; columnresolution-negative:23 `SELECT t1 FROM mydb1.t1`; cte:20 `with cte as (select id as id_alias from t) select id from cte` |
| error class: CAST_INVALID_INPUT vs UNRESOLVED_ROUTINE | 24 | postgreSQL/boolean:6 `SELECT boolean('test') AS error`; postgreSQL/boolean:8 `SELECT boolean('foo') AS error`; postgreSQL/boolean:11 `SELECT boolean('yeah') AS error` |
| error class: DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES vs Getting analyzing error from line 1, column 7 | 24 | typeCoercion/native/decimalPrecision:559 `SELECT cast('1' as binary) = cast(1 as decimal(10, 0)) FROM t`; typeCoercion/native/decimalPrecision:560 `SELECT cast('1' as binary) = cast(1 as decimal(20, 0)) FROM t`; typeCoercion/native/decimalPrecision:601 `SELECT cast(1 as decimal(3, 0))  = cast('1' as binary) FROM t` |
| rows differ: == Physical Plan == != EXECUTE IN FE | 24 | explain:7 `EXPLAIN FORMATTED   SELECT key, max(val)    FROM   explain_temp1    WH`; explain:8 `EXPLAIN FORMATTED   SELECT key, max(val)   FROM explain_temp1   WHERE `; explain:9 `EXPLAIN FORMATTED   SELECT key, val FROM explain_temp1 WHERE key > 0  ` |
| error class: DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES vs Getting analyzing error from line 1, column 7 | 20 | typeCoercion/native/decimalPrecision:645 `SELECT cast('1' as binary) <=> cast(1 as decimal(3, 0)) FROM t`; typeCoercion/native/decimalPrecision:646 `SELECT cast('1' as binary) <=> cast(1 as decimal(5, 0)) FROM t`; typeCoercion/native/decimalPrecision:823 `SELECT cast('1' as binary) <= cast(1 as decimal(10, 0)) FROM t` |
| error class: INVALID_TYPED_LITERAL vs Getting syntax error from line 1, column 7 to line 1, column 1 | 15 | date:2 `select date '2020-01-01中文'`; datetime-legacy:2 `select date '2020-01-01中文'`; literals:35 `select date 'mar 11 2016'` |
| error class: AMBIGUOUS_REFERENCE vs Getting analyzing error. Detail message | 14 | columnresolution-negative:8 `SELECT i1 FROM t1, mydb1.t1`; columnresolution-negative:9 `SELECT t1.i1 FROM t1, mydb1.t1`; columnresolution-negative:10 `SELECT mydb1.t1.i1 FROM t1, mydb1.t1` |
| error class: ARITHMETIC_OVERFLOW vs UNRESOLVED_ROUTINE | 9 | postgreSQL/int4:21 `SELECT '' AS five, i.f1, i.f1 * smallint('2') AS x FROM INT4_TBL i`; postgreSQL/int4:23 `SELECT '' AS five, i.f1, i.f1 * int('2') AS x FROM INT4_TBL i`; postgreSQL/int4:25 `SELECT '' AS five, i.f1, i.f1 + smallint('2') AS x FROM INT4_TBL i` |
| error class: DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES vs Not support cast VARBINARY(-1) to DOUBLE. bac | 8 | typeCoercion/native/booleanEquality:9 `SELECT true = cast('1' as binary) FROM t`; typeCoercion/native/booleanEquality:21 `SELECT true <=> cast('1' as binary) FROM t`; typeCoercion/native/booleanEquality:33 `SELECT cast('1' as binary) = true FROM t` |
| error class: INVALID_TYPED_LITERAL vs Getting syntax error from line 1, column 7 to line 1, column 1 | 8 | datetime-legacy:104 `select timestamp'4294967297'`; datetime-legacy:105 `select timestamp'2021-01-01T12:30:4294967297.123456'`; timestamp:2 `select timestamp'4294967297'` |
| error class: UNSUPPORTED_SUBQUERY_EXPRESSION_CATEGORY.CORRELATED_REFERENCE vs Getting analyzing erro | 7 | subquery/scalar-subquery/scalar-subquery-predicate:38 `SELECT * FROM t0 WHERE t0a < (SELECT sum(d) FROM   (SELECT sum(t0a) as`; subquery/scalar-subquery/scalar-subquery-set-op:11 `SELECT t0a, (SELECT sum(d) FROM   (SELECT sum(t0a) as d   FROM   t1   `; subquery/scalar-subquery/scalar-subquery-set-op:20 `SELECT t0a, (SELECT sum(d) FROM   (SELECT sum(t0a) as d   FROM   t1   ` |
| rows differ: columns 1 != 2 | 7 | charvarchar:3 `show create table char_tbl`; charvarchar:5 `show create table char_tbl2`; charvarchar:11 `show create table char_tbl3` |
| error class: CAST_OVERFLOW vs UNRESOLVED_ROUTINE | 6 | postgreSQL/float4:35 `SELECT int(float('2147483647'))`; postgreSQL/float4:37 `SELECT int(float('-2147483900'))`; postgreSQL/float4:41 `SELECT bigint(float('-9223380000000000000'))` |
| error class: DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES vs Getting analyzing error from line 1, column 7 | 6 | typeCoercion/native/decimalPrecision:557 `SELECT cast('1' as binary) = cast(1 as decimal(3, 0)) FROM t`; typeCoercion/native/decimalPrecision:558 `SELECT cast('1' as binary) = cast(1 as decimal(5, 0)) FROM t`; typeCoercion/native/decimalPrecision:733 `SELECT cast('1' as binary) < cast(1 as decimal(3, 0)) FROM t` |
| ...其余 135 簇 | 235 | |

### s35 unsupported (1861 条, 322 簇)

| 簇 | 数量 | 样本 |
|---|---|---|
| unsupported: INTERVAL value outside of date +/- interval | 310 | cast:42 `SELECT CAST(interval 3 month 1 hour AS string)`; cast:43 `SELECT CAST(interval 3 year 1 month AS string)`; cast:44 `SELECT CAST(interval 3 day 1 second AS string)` |
| unsupported: table valued function range | 86 | cte:14 `SELECT count(*) FROM (   WITH q1(x) AS (SELECT random() FROM range(1, `; cte-legacy:3 `SELECT * FROM   (    WITH cte AS (SELECT * FROM range(10))    SELECT *`; cte-nested:3 `SELECT * FROM   (    WITH cte AS (SELECT * FROM range(10))    SELECT *` |
| unsupported: LATERAL | 76 | join-lateral:4 `SELECT * FROM t1, LATERAL (SELECT c1)`; join-lateral:5 `SELECT * FROM t1, LATERAL (SELECT c1 FROM t2)`; join-lateral:6 `SELECT * FROM t1, LATERAL (SELECT t1.c1 FROM t2)` |
| unsupported: function mask | 67 | mask-functions:0 `SELECT mask('AbCD123-@$#')`; mask-functions:1 `SELECT mask('AbCD123-@$#', 'Q')`; mask-functions:2 `SELECT mask('AbCD123-@$#', 'Q', 'q')` |
| unsupported: LATERAL join | 64 | join-lateral:14 `SELECT * FROM t1 JOIN LATERAL (SELECT c1 + c2 AS c3) ON c2 = c3`; join-lateral:15 `SELECT * FROM t1 LEFT JOIN LATERAL (SELECT c1 + c2 AS c3) ON c2 = c3`; join-lateral:16 `SELECT * FROM t1 CROSS JOIN LATERAL (SELECT c1 + c2 AS c3)` |
| unsupported: NATURAL JOIN | 44 | join-lateral:17 `SELECT * FROM t1 NATURAL JOIN LATERAL (SELECT c1 + c2 AS c2)`; natural-join:4 `SELECT * FROM nt1 natural join nt2`; natural-join:5 `SELECT * FROM nt1 natural join nt2 where k = "one"` |
| unsupported: TypeConstructor [interval '?'] | 44 | interval:23 `select interval '2 seconds' / 0`; interval:24 `select interval '2 seconds' / null`; interval:25 `select interval '2 seconds' * null` |
| unsupported: function make_timestamp | 44 | datetime-legacy:109 `SELECT make_timestamp(2021, 07, 11, 6, 30, 45.678)`; datetime-legacy:110 `SELECT make_timestamp(2021, 07, 11, 6, 30, 45.678, 'CET')`; datetime-legacy:111 `SELECT make_timestamp(2021, 07, 11, 6, 30, 60.007)` |
| unsupported: DISTINCT aggregate with FILTER | 42 | group-by-filter:9 `SELECT COUNT(DISTINCT id) FILTER (WHERE date_format(hiredate, "yyyy-MM`; group-by-filter:10 `SELECT COUNT(DISTINCT id), COUNT(DISTINCT id) FILTER (WHERE date_forma`; group-by-filter:11 `SELECT COUNT(DISTINCT id) FILTER (WHERE hiredate = to_timestamp("2001-` |
| unsupported: TRANSFORM ... USING | 39 | transform:3 `SELECT TRANSFORM(a) USING 'cat' AS (a) FROM t`; transform:4 `SELECT a, b, decode(c, 'UTF-8'), d, e, f, g, h, i, j, k, l FROM (   SE`; transform:5 `SELECT a, b, decode(c, 'UTF-8'), d, e, f, g, h, i, j, k, l FROM (   SE` |
| unsupported: function from_json | 39 | date:76 `select from_json('{"d":"26/October/2015"}', 'd Date', map('dateFormat'`; datetime-legacy:76 `select from_json('{"d":"26/October/2015"}', 'd Date', map('dateFormat'`; datetime-legacy:190 `select from_json('{"t":"26/October/2015"}', 't Timestamp', map('timest` |
| unsupported: function try_to_binary | 35 | try-string-functions:0 `select try_to_binary('', 'base64')`; try-string-functions:1 `select try_to_binary('  ', 'base64')`; try-string-functions:2 `select try_to_binary(' ab cd ', 'base64')` |
| unsupported: IDENTIFIER(...) reference | 30 | identifier-clause:11 `INSERT INTO IDENTIFIER('ta' || 'b') VALUES(1)`; identifier-clause:12 `DELETE FROM IDENTIFIER('ta' || 'b') WHERE 1=0`; identifier-clause:13 `UPDATE IDENTIFIER('ta' || 'b') SET c1 = 2` |
| unsupported: function width_bucket | 24 | operators:65 `select width_bucket(5.35, 0.024, 10.06, 5)`; operators:66 `select width_bucket(5.35, 0.024, 10.06, 3 + 2)`; operators:67 `select width_bucket('5.35', '0.024', '10.06', '5')` |
| unsupported: function format_string | 23 | postgreSQL/text:19 `/*  * format  */ select format_string(NULL)`; postgreSQL/text:20 `select format_string('Hello')`; postgreSQL/text:21 `select format_string('Hello %s', 'World')` |
| unsupported: DESCRIBE with a partition or a column | 22 | charvarchar:2 `desc formatted char_tbl c`; charvarchar:7 `desc formatted char_tbl2 c`; charvarchar:10 `desc formatted char_tbl3 c` |
| unsupported: function bit_count | 20 | bitwise:0 `select bit_count(null)`; bitwise:1 `select bit_count(true)`; bitwise:2 `select bit_count(false)` |
| unsupported: function nth_value | 20 | postgreSQL/window_part3:26 `SELECT nth_value(four, 0) OVER (ORDER BY ten), ten, four FROM tenk1`; window:33 `SELECT     employee_name,     salary,     first_value(employee_name) O`; window:34 `SELECT     employee_name,     salary,     first_value(employee_name) O` |
| unsupported: table valued function explode | 20 | named-function-arguments:8 `SELECT * FROM explode(collection => array(1, 2))`; named-function-arguments:10 `SELECT * FROM explode(array(1, 2)), explode(array(3, 4))`; named-function-arguments:11 `SELECT * FROM explode(array(1, 2)) AS t, LATERAL explode(array(3 * t.c` |
| unsupported: ('?' - '?'). | 18 | date:63 `select date '2001-10-01' - date '2001-09-28'`; date:65 `select '2001-10-01' - date '2001-09-28'`; datetime-legacy:63 `select date '2001-10-01' - date '2001-09-28'` |
| ...其余 302 簇 | 794 | |

### s35 blocked (535 条, 75 簇)

| 簇 | 数量 | 样本 |
|---|---|---|
| blocked by extract:0 | 70 | failed statement `CREATE TEMPORARY VIEW t AS select '2011-05-06 07:08:09.1234567' as c, to_timestamp_ntz('20`; blocked: extract:1 `select extract(year from c), extract(year from ntz), extract(year from`; extract:7 `select extract(quarter from c), extract(quarter from ntz) from t`; extract:9 `select extract(month from c), extract(month from ntz), extract(month f` |
| blocked by postgreSQL/int8:1 | 39 | failed statement `INSERT INTO INT8_TBL VALUES(bigint(trim('  123   ')),bigint(trim('  456')))`; blocked: postgreSQL/int8:6 `SELECT * FROM INT8_TBL`; postgreSQL/int8:7 `SELECT * FROM INT8_TBL WHERE q2 = 4567890123456789`; postgreSQL/int8:8 `SELECT * FROM INT8_TBL WHERE q2 <> 4567890123456789` |
| blocked by postgreSQL/float8:0 | 31 | failed statement `CREATE TABLE FLOAT8_TBL(f1 double) USING parquet`; blocked: postgreSQL/float8:1 `INSERT INTO FLOAT8_TBL VALUES (double('    0.0   '))`; postgreSQL/float8:2 `INSERT INTO FLOAT8_TBL VALUES (double('1004.30  '))`; postgreSQL/float8:3 `INSERT INTO FLOAT8_TBL VALUES (double('   -34.84'))` |
| blocked by datetime-formatting-legacy:0 | 29 | failed statement `create temporary view v as select col from values  (timestamp '1582-06-01 11:33:33.123UTC+`; blocked: datetime-formatting-legacy:1 `select col, date_format(col, 'G GG GGG GGGG') from v`; datetime-formatting-legacy:2 `select col, date_format(col, 'y yy yyy yyyy yyyyy yyyyyy') from v`; datetime-formatting-legacy:3 `select col, date_format(col, 'q qq') from v` |
| blocked by datetime-formatting:0 | 29 | failed statement `create temporary view v as select col from values  (timestamp '1582-06-01 11:33:33.123UTC+`; blocked: datetime-formatting:1 `select col, date_format(col, 'G GG GGG GGGG') from v`; datetime-formatting:2 `select col, date_format(col, 'y yy yyy yyyy yyyyy yyyyyy') from v`; datetime-formatting:3 `select col, date_format(col, 'q qq') from v` |
| blocked by subquery/scalar-subquery/scalar-subquery-predicate:4 | 27 | failed statement `create temporary view t1 as select * from values   ('val1a', 6S, 8, 10L, float(15.0), 20D,`; blocked: subquery/scalar-subquery/scalar-subquery-predicate:7 `SELECT t1a, t1b FROM   t1 WHERE  t1c = (SELECT max(t2c)               `; subquery/scalar-subquery/scalar-subquery-predicate:8 `SELECT t1a, t1d, t1f FROM   t1 WHERE  t1c = (SELECT max(t2c)          `; subquery/scalar-subquery/scalar-subquery-predicate:9 `SELECT t1a, t1h FROM   t1 WHERE  t1c = (SELECT max(t2c)               ` |
| blocked by postgreSQL/float4:0 | 18 | failed statement `CREATE TABLE FLOAT4_TBL (f1  float) USING parquet`; blocked: postgreSQL/float4:1 `INSERT INTO FLOAT4_TBL VALUES (float('    0.0'))`; postgreSQL/float4:2 `INSERT INTO FLOAT4_TBL VALUES (float('1004.30   '))`; postgreSQL/float4:3 `INSERT INTO FLOAT4_TBL VALUES (float('     -34.84    '))` |
| blocked by subquery/in-subquery/in-set-operations:0 | 17 | failed statement `create temporary view t1 as select * from values   ("val1a", 6S, 8, 10L, float(15.0), 20D,`; blocked: subquery/in-subquery/in-set-operations:9 `SELECT DISTINCT(t1a),        t1b,        t1c,        t1d FROM   t1 WHE`; subquery/in-subquery/in-set-operations:10 `SELECT t1a,        t1b,        t1c FROM   t1 WHERE  t1b IN (SELECT t2b`; subquery/in-subquery/in-set-operations:11 `SELECT t1a,        t1b,        t1c FROM   t1 WHERE  t1h IN (SELECT t2h` |
| blocked by subquery/scalar-subquery/scalar-subquery-select:0 | 16 | failed statement `create temporary view t1 as select * from values   ('val1a', 6S, 8, 10L, float(15.0), 20D,`; blocked: subquery/scalar-subquery/scalar-subquery-select:3 `SELECT (SELECT min(t3d) FROM t3) min_t3d,        (SELECT max(t2h) FROM`; subquery/scalar-subquery/scalar-subquery-select:4 `SELECT   t1a, count(*) FROM     t1 WHERE    t1c IN (SELECT   (SELECT m`; subquery/scalar-subquery/scalar-subquery-select:5 `SELECT (SELECT min(t3d) FROM t3) min_t3d,        null FROM   t1 WHERE ` |
| blocked by subquery/in-subquery/in-limit:0 | 15 | failed statement `create temporary view t1 as select * from values   ("val1a", 6S, 8, 10L, float(15.0), 20D,`; blocked: subquery/in-subquery/in-limit:3 `SELECT * FROM   t1 WHERE  t1a IN (SELECT t2a                FROM   t2 `; subquery/in-subquery/in-limit:4 `SELECT * FROM   t1 WHERE  t1c IN (SELECT t2c                FROM   t2 `; subquery/in-subquery/in-limit:5 `SELECT Count(DISTINCT( t1a )),        t1b FROM   t1 WHERE  t1d IN (SEL` |
| blocked by subquery/in-subquery/in-order-by:0 | 15 | failed statement `create temporary view t1 as select * from values   ("val1a", 6S, 8, 10L, float(15.0), 20D,`; blocked: subquery/in-subquery/in-order-by:3 `SELECT * FROM   t1 WHERE  t1a IN (SELECT t2a                FROM   t2)`; subquery/in-subquery/in-order-by:4 `SELECT t1a FROM   t1 WHERE  t1b IN (SELECT t2b                FROM   t`; subquery/in-subquery/in-order-by:5 `SELECT t1a,        t1b FROM   t1 WHERE  t1c IN (SELECT t2c            ` |
| blocked by typeCoercion/native/mapZipWith:0 | 15 | failed statement `CREATE TEMPORARY VIEW various_maps AS SELECT * FROM VALUES (   map(true, false),   map(2Y,`; blocked: typeCoercion/native/mapZipWith:1 `SELECT map_zip_with(tinyint_map, smallint_map, (k, v1, v2) -> struct(k`; typeCoercion/native/mapZipWith:2 `SELECT map_zip_with(smallint_map, int_map, (k, v1, v2) -> struct(k, v1`; typeCoercion/native/mapZipWith:3 `SELECT map_zip_with(int_map, bigint_map, (k, v1, v2) -> struct(k, v1, ` |
| blocked by subquery/in-subquery/in-group-by:0 | 14 | failed statement `create temporary view t1 as select * from values   ("t1a", 6S, 8, 10L, float(15.0), 20D, 2`; blocked: subquery/in-subquery/in-group-by:3 `SELECT t1a,        Avg(t1b) FROM   t1 WHERE  t1a IN (SELECT t2a       `; subquery/in-subquery/in-group-by:4 `SELECT t1a,        Max(t1b) FROM   t1 WHERE  t1b IN (SELECT t2b       `; subquery/in-subquery/in-group-by:5 `SELECT t1a,        t1b FROM   t1 WHERE  t1c IN (SELECT t2c            ` |
| blocked by show-create-table:3 | 12 | failed statement `CREATE TABLE tbl (a INT, b STRING, c INT) USING parquet OPTIONS ('a' 1, 'password' = 'pass`; blocked: show-create-table:4 `SHOW CREATE TABLE tbl`; show-create-table:5 `DROP TABLE tbl`; show-create-table:7 `SHOW CREATE TABLE tbl` |
| blocked by subquery/in-subquery/in-with-cte:0 | 10 | failed statement `create temporary view t1 as select * from values   ("val1a", 6S, 8, 10L, float(15.0), 20D,`; blocked: subquery/in-subquery/in-with-cte:3 `WITH cte1      AS (SELECT t1a,                 t1b          FROM   t1 `; subquery/in-subquery/in-with-cte:4 `WITH cte1 AS (        SELECT t1a,               t1b        FROM   t1) `; subquery/in-subquery/in-with-cte:5 `WITH cte1 AS (        SELECT t1a,               t1b,               t1c` |
| blocked by describe:0 | 9 | failed statement `CREATE TABLE t (a STRING, b INT, c STRING, d STRING) USING parquet   OPTIONS (a '1', b '2'`; blocked: describe:1 `CREATE TEMPORARY VIEW temp_v AS SELECT * FROM t`; describe:3 `CREATE VIEW v AS SELECT * FROM t`; describe:6 `DESCRIBE t` |
| blocked by subquery/in-subquery/in-having:0 | 9 | failed statement `create temporary view t1 as select * from values   ("val1a", 6S, 8, 10L, float(15.0), 20D,`; blocked: subquery/in-subquery/in-having:3 `SELECT t1a,        t1b,        t1h FROM   t1 WHERE  t1b IN (SELECT t2b`; subquery/in-subquery/in-having:4 `SELECT t1a,        t1b,        t1c FROM   t1 WHERE  t1b IN (SELECT Min`; subquery/in-subquery/in-having:5 `SELECT t1a, t1b, t1c FROM   t1 WHERE  t1b IN (SELECT t2b              ` |
| blocked by subquery/in-subquery/in-null-semantics:2 | 8 | failed statement `create table t(c int) using json`; blocked: subquery/in-subquery/in-null-semantics:3 `insert into t values (1), (null)`; subquery/in-subquery/in-null-semantics:8 `select c, c in (select e from t_empty) from t`; subquery/in-subquery/in-null-semantics:10 `select c, c not in (select e from t_empty) from t` |
| blocked by subquery/in-subquery/in-set-operations:1 | 8 | failed statement `create temporary view t2 as select * from values   ("val2a", 6S, 12, 14L, float(15), 20D, `; blocked: subquery/in-subquery/in-set-operations:3 `SELECT t2a,        t2b,        t2c,        t2h,        t2i FROM   (SEL`; subquery/in-subquery/in-set-operations:4 `SELECT t2a,        t2b,        t2d,        Count(DISTINCT( t2h )),    `; subquery/in-subquery/in-set-operations:5 `SELECT t2a,        t2b,        t2c,        Min(t2d) FROM   t2 WHERE  t` |
| blocked by subquery/in-subquery/simple-in:0 | 7 | failed statement `create temporary view t1 as select * from values   ("t1a", 6S, 8, 10L, float(15.0), 20D, 2`; blocked: subquery/in-subquery/simple-in:3 `SELECT * FROM   t1 WHERE  t1a IN (SELECT t2a                FROM   t2)`; subquery/in-subquery/simple-in:4 `SELECT * FROM   t1 WHERE  t1b IN (SELECT t2b                FROM   t2 `; subquery/in-subquery/simple-in:5 `SELECT t1a,        t1b FROM   t1 WHERE  t1c IN (SELECT t2b            ` |
| ...其余 55 簇 | 137 | |

### s35 tool (120 条, 6 簇)

| 簇 | 数量 | 样本 |
|---|---|---|
| skipped: qualified name in DDL/DML | 44 | change-column:25 `ALTER TABLE global_temp.global_temp_view CHANGE a TYPE INT`; change-column:27 `DROP VIEW global_temp.global_temp_view`; columnresolution-views:16 `DROP VIEW global_temp.view1` |
| skipped: switches database | 36 | columnresolution:1 `USE mydb1`; columnresolution:4 `USE mydb2`; columnresolution:6 `USE mydb1` |
| skipped: names a database/catalog | 35 | columnresolution:0 `CREATE DATABASE mydb1`; columnresolution:3 `CREATE DATABASE mydb2`; columnresolution:53 `DROP DATABASE mydb1 CASCADE` |
| skipped: temporary function | 3 | identifier-clause:70 `CREATE FUNCTION IDENTIFIER('ident.' || 'myDoubleAvg') AS 'test.org.apa`; identifier-clause:75 `CREATE TEMPORARY FUNCTION IDENTIFIER('my' || 'DoubleAvg') AS 'test.org`; identifier-clause:91 `CREATE TEMPORARY FUNCTION IDENTIFIER('default.my' || 'DoubleAvg') AS '` |
| rows differ: 1000.000000000000000000 != 1000.000000000000000 | 1 | decimalArithmeticOperations:31 `select id, a*10, b/10 from decimals_test order by id` |
| rows differ: 1012345678901234567890123456 != 1012345678901234567890123456 | 1 | decimalArithmeticOperations:53 `select 1.0123456789012345678901234567890123456e31BD / 10.0` |

## s35a

total=1280, in-scope=1280, oos=0; match=607, P0=18, P1=49, P2=33, P3 known=44, unsupported=510, blocked=11, tool=8

### s35a P0 (18 条, 11 簇)

| 簇 | 数量 | 样本 |
|---|---|---|
| rows differ: 0123 != 2020 | 4 | string-functions:60 `SELECT hex(lpad(unhex('123'), 2))`; string-functions:61 `SELECT hex(lpad(unhex('12345'), 2))`; string-functions:74 `SELECT hex(rpad(unhex('123'), 2))` |
| rows differ: rows 1 != 0 | 3 | string-functions:159 `select to_binary('1', 'hex')`; string-functions:161 `select to_binary('123', 'hex')`; string-functions:162 `select to_binary('12345', 'hex')` |
| rows differ: 0000000000 != 2020202020 | 2 | string-functions:57 `SELECT hex(lpad(unhex(''), 5))`; string-functions:71 `SELECT hex(rpad(unhex(''), 5))` |
| rows differ: rows 0 != 1 | 2 | string-functions:140 `select to_binary('', 'base64')`; string-functions:155 `select to_binary('  ', 'utf8')` |
| rows differ: 000000AABB != 202020AABB | 1 | string-functions:58 `SELECT hex(lpad(unhex('aabb'), 5))` |
| rows differ: 1931-01-07 00:30:00 != NULL | 1 | timestamp:17 `select TIMESTAMP_SECONDS(1230219000),TIMESTAMP_SECONDS(-1230219000),TI` |
| rows differ: 1969-12-31 16:00:01 != NULL | 1 | try_datetime_functions:1 `select try_to_timestamp(1)` |
| rows differ: AABB000000 != AABB202020 | 1 | string-functions:72 `SELECT hex(rpad(unhex('aabb'), 5))` |
| rows differ: columns 3 != 4 | 1 | literals:31 `select '\'', '"', '\n', '\r', '\t', 'Z'` |
| rows differ: rows 2 != 0 | 1 | string-functions:168 `select to_binary('abc', 'Hex')` |
| rows differ: {10:5,12:6,8:4} != {2:1,4:2,6:3} | 1 | higher-order-functions:28 `select transform_keys(ys, (k, v) -> k + v) as v from nested` |

### s35a P1 (49 条, 14 簇)

| 簇 | 数量 | 样本 |
|---|---|---|
| spark error: DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE | 13 | date:33 `select date_add('2011-11-11', 1L)`; date:34 `select date_add('2011-11-11', 1.0)`; date:35 `select date_add('2011-11-11', 1E1)` |
| spark error: CAST_INVALID_INPUT | 11 | cast:70 `select cast(cast('inf' as double) as timestamp)`; cast:71 `select cast(cast('inf' as float) as timestamp)`; date:26 `select next_day("xx", "Mon")` |
| spark error: CONVERSION_INVALID_INPUT | 9 | string-functions:144 `select to_binary(' ab cdef= = ', 'base64')`; string-functions:146 `select to_binary('a', 'base64')`; string-functions:147 `select to_binary('a?', 'base64')` |
| spark error: DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES | 3 | interval:155 `select interval '2' year + '3-3'`; interval:160 `select interval '2' year + str from interval_view`; interval:169 `select 1 + interval '2' month` |
| spark error: long overflow | 3 | datetime-parsing-invalid:0 `select to_timestamp('294248', 'y')`; timestamp:21 `select TIMESTAMP_SECONDS(1230219000123123)`; timestamp:22 `select TIMESTAMP_SECONDS(-1230219000123123)` |
| spark error: DATATYPE_MISMATCH.MAP_FUNCTION_DIFF_TYPES | 2 | map:8 `select map_contains_key(map('1', 'a', '2', 'b'), 1)`; map:9 `select map_contains_key(map(1, 'a', 2, 'b'), '1')` |
| spark error: DECIMAL_PRECISION_EXCEEDS_MAX_PRECISION | 1 | literals:16 `select 1234567890123456789012345678901234567890.0` |
| spark error: INVALID_NUMERIC_LITERAL_RANGE | 1 | literals:19 `select -3.4028235E39f` |
| spark error: PARSE_SYNTAX_ERROR | 1 | double-quoted-identifiers-enabled:17 `CREATE TEMPORARY VIEW v(c1 COMMENT "hello") AS SELECT 1` |
| spark error: Rounding necessary | 1 | timestamp:25 `select TIMESTAMP_SECONDS(0.1234567)` |
| spark error: TABLE_OR_VIEW_NOT_FOUND | 1 | double-quoted-identifiers-enabled:18 `DROP VIEW v` |
| spark error: UNRESOLVED_COLUMN.WITHOUT_SUGGESTION | 1 | double-quoted-identifiers-enabled:16 `SELECT "hello"` |
| spark error: _LEGACY_ERROR_TEMP_0061 | 1 | literals:40 `select 1.20E-38BD` |
| spark error: _LEGACY_ERROR_TEMP_2000 | 1 | date:22 `select next_day("2015-07-23", "xx")` |

### s35a P2 (33 条, 13 簇)

| 簇 | 数量 | 样本 |
|---|---|---|
| dialect error: [DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] Cannot resolve ? due to data type mismatch: | 6 | date:64 `select date '2001-10-01' - '2001-09-28'`; date:69 `select date '2001-09-28' - date_str from date_view`; timestamp:71 `select timestamp'2011-11-11 11:11:11' - '2011-11-11 11:11:10'` |
| dialect error: ERROR Vectorized engine does not support the operator, node_type: N backend [id=N] [ | 4 | higher-order-functions:4 `select transform(ys, y -> y * y) as v from nested`; higher-order-functions:5 `select transform(ys, (y, i) -> y + i) as v from nested`; higher-order-functions:32 `select transform(ys, all -> all * all) as v from values (array(32, 97)` |
| dialect error: [UNRESOLVED_ROUTINE] No matching function with signature: decimal(int(N)). | 4 | try_arithmetic:2 `SELECT try_add(2147483647, decimal(1))`; try_arithmetic:31 `SELECT try_divide(1, decimal(0))`; try_arithmetic:41 `SELECT try_subtract(2147483647, decimal(-1))` |
| dialect error: Invalid date or timestamp literal: N-N-N N:N:08Z. | 3 | timestamp:32 `select UNIX_SECONDS(timestamp'2020-12-01 14:30:08Z'), UNIX_SECONDS(tim`; timestamp:33 `select UNIX_MILLIS(timestamp'2020-12-01 14:30:08Z'), UNIX_MILLIS(times`; timestamp:34 `select UNIX_MICROS(timestamp'2020-12-01 14:30:08Z'), UNIX_MICROS(times` |
| dialect error: No matching function with signature: float(decimal(N, N)).. | 3 | array:4 `create temporary view primitive_arrays as select * from values (   arr`; timestamp:18 `select TIMESTAMP_SECONDS(1.23), TIMESTAMP_SECONDS(1.23d), TIMESTAMP_SE`; timestamp:26 `select TIMESTAMP_SECONDS(0.1234567d), TIMESTAMP_SECONDS(FLOAT(0.123456` |
| dialect error: [PARSE_SYNTAX_ERROR] Syntax error at or near ? (no viable alternative at input ?). | 3 | double-quoted-identifiers-enabled:25 `CREATE TEMPORARY VIEW "myview"("c1") AS   WITH "v"("a") AS (SELECT 1) `; double-quoted-identifiers-enabled:26 `SELECT "a1" AS "a2" FROM "myview" AS "atab"("a1")`; double-quoted-identifiers-enabled:27 `DROP TABLE "myview"` |
| dialect error: array subscript must have type integer. | 3 | array:18 `select elt(null, '123', '456')`; array:19 `select elt(null, '123', null)`; array:37 `select get(array(1, 2, 3), null)` |
| dialect error: [UNRESOLVED_ROUTINE] No matching function with signature: double(varchar). | 2 | array:78 `select array_union(array(0.0, -0.0, DOUBLE("NaN")), array(0.0, -0.0, D`; array:79 `select array_distinct(array(0.0, -0.0, -0.0, DOUBLE("NaN"), DOUBLE("Na` |
| dialect error: ERROR Insert has filtered data, txn_id = N, tracking sql = select tracking_log from i | 1 | conditional-functions:0 `CREATE TABLE conditional_t USING PARQUET AS SELECT c1, c2 FROM VALUES(` |
| dialect error: ERROR [CAST_INVALID_INPUT] The value ? of the type ? cannot be cast to ? because it i | 1 | timestamp:36 `select to_timestamp(1)` |
| dialect error: ERROR [DATETIME_FIELD_OUT_OF_BOUNDS] Invalid value for Year: N: BE:N | 1 | datetime-special:1 `select make_date(999999, 3, 18), make_date(-1, 1, 28)` |
| dialect error: Invalid date or timestamp literal: -N-N-N N:N:N. | 1 | datetime-special:2 `select timestamp'-1969-12-31 16:00:00', timestamp'-0015-03-18 16:00:00` |
| dialect error: Invalid date or timestamp literal: N-N-N. | 1 | datetime-special:0 `select date'999999-03-18', date'-0001-1-28', date'0015'` |

### s35a P3 known (44 条, 20 簇)

| 簇 | 数量 | 样本 |
|---|---|---|
| error class: TABLE_OR_VIEW_NOT_FOUND vs Getting analyzing error. Detail message | 10 | double-quoted-identifiers-disabled:8 `SELECT 1 FROM `hello``; double-quoted-identifiers-disabled:10 `ALTER TABLE `not_exist` ADD COLUMN not_exist int`; double-quoted-identifiers-disabled:11 `ALTER TABLE not_exist ADD COLUMN `not_exist` int` |
| error class: TABLE_OR_VIEW_NOT_FOUND vs PARSE_SYNTAX_ERROR | 5 | double-quoted-identifiers-enabled:0 `SELECT 1 FROM "not_exist"`; double-quoted-identifiers-enabled:2 `ALTER TABLE "not_exist" ADD COLUMN not_exist int`; double-quoted-identifiers-enabled:3 `ALTER TABLE not_exist ADD COLUMN "not_exist" int` |
| error class: INVALID_NUMERIC_LITERAL_RANGE vs Getting syntax error at line 1, column 7. Detail messa | 3 | literals:4 `select 128Y`; literals:7 `select 32768S`; literals:10 `select 9223372036854775808L` |
| error class: DATATYPE_MISMATCH.BINARY_OP_WRONG_TYPE vs DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES | 2 | timestamp:78 `select timestamp'2011-11-11 11:11:11' + '1'`; timestamp:79 `select '1' + timestamp'2011-11-11 11:11:11'` |
| error class: INVALID_TYPED_LITERAL vs Getting syntax error from line 1, column 7 to line 1, column 1 | 2 | date:6 `select date'015'`; date:7 `select date'2021-4294967297-11'` |
| error class: INVALID_TYPED_LITERAL vs Getting syntax error from line 1, column 7 to line 1, column 1 | 2 | date:2 `select date '2020-01-01中文'`; literals:35 `select date 'mar 11 2016'` |
| error class: INVALID_TYPED_LITERAL vs Getting syntax error from line 1, column 7 to line 1, column 1 | 2 | timestamp:2 `select timestamp'4294967297'`; timestamp:3 `select timestamp'2021-01-01T12:30:4294967297.123456'` |
| error class: INVALID_TYPED_LITERAL vs Getting syntax error from line 1, column 7 to line 1, column 1 | 2 | literals:37 `select timestamp '2016-33-11 20:54:00.000'`; timestamp:1 `select timestamp '2019-01-01中文'` |
| error class: UNRESOLVED_ROUTINE vs Getting analyzing error. Detail message | 2 | interval:143 `select interval (a + 1) day`; interval:146 `select interval (a + 1) days` |
| error class: UNRESOLVED_ROUTINE vs PARSE_SYNTAX_ERROR | 2 | double-quoted-identifiers-enabled:6 `SELECT "not_exist"()`; double-quoted-identifiers-enabled:7 `SELECT "not_exist".not_exist()` |
| error class: WRONG_NUM_ARGS.WITHOUT_SUGGESTION vs UNRESOLVED_ROUTINE | 2 | date:10 `select curdate(1)`; string-functions:0 `select concat_ws()` |
| error class: _LEGACY_ERROR_TEMP_2000 vs DATETIME_FIELD_OUT_OF_BOUNDS | 2 | date:4 `select make_date(2000, 13, 1)`; date:5 `select make_date(2000, 1, 33)` |
| error class: DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE vs Getting analyzing error from line 1, column  | 1 | array:28 `select array_size(map('a', 1, 'b', 2))` |
| error class: DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE vs Getting analyzing error from line 1, column  | 1 | literals:53 `select -x'2379ACFe'` |
| error class: DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE vs Getting analyzing error. Detail message | 1 | array:54 `select array_compact(id) from values (1) as t(id)` |
| error class: DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE vs Getting syntax error from line 1, column 8 t | 1 | literals:50 `select +X'1'` |
| error class: INVALID_LAMBDA_FUNCTION_CALL.NON_HIGHER_ORDER_FUNCTION vs Getting analyzing error from  | 1 | higher-order-functions:2 `select ceil(x -> x) as v` |
| error class: INVALID_LAMBDA_FUNCTION_CALL.NON_HIGHER_ORDER_FUNCTION vs Getting analyzing error from  | 1 | higher-order-functions:1 `select upper(x -> x) as v` |
| error class: INVALID_NUMERIC_LITERAL_RANGE vs Getting syntax error. Detail message | 1 | literals:23 `select 1E309, -1E309` |
| error class: INVALID_TYPED_LITERAL vs Getting syntax error from line 1, column 7 to line 1, column 8 | 1 | literals:42 `select X'XuZ'` |

### s35a unsupported (510 条, 82 簇)

| 簇 | 数量 | 样本 |
|---|---|---|
| unsupported: INTERVAL value outside of date +/- interval | 249 | cast:42 `SELECT CAST(interval 3 month 1 hour AS string)`; cast:43 `SELECT CAST(interval 3 year 1 month AS string)`; cast:44 `SELECT CAST(interval 3 day 1 second AS string)` |
| unsupported: TypeConstructor [interval '?'] | 43 | interval:23 `select interval '2 seconds' / 0`; interval:24 `select interval '2 seconds' / null`; interval:25 `select interval '2 seconds' * null` |
| unsupported: function luhn_check | 18 | string-functions:178 `select luhn_check('4111111111111111')`; string-functions:179 `select luhn_check('5500000000000004')`; string-functions:180 `select luhn_check('340000000000009')` |
| unsupported: function array_insert | 13 | array:39 `select array_insert(array(1, 2, 3), 3, 4)`; array:40 `select array_insert(array(2, 3, 4), 0, 1)`; array:41 `select array_insert(array(2, 3, 4), 1, 1)` |
| unsupported: function make_timestamp | 11 | datetime-special:3 `select make_timestamp(-1969, 12, 31, 16, 0, 0.0), make_timestamp(-15, `; timestamp:7 `SELECT make_timestamp(2021, 07, 11, 6, 30, 45.678)`; timestamp:8 `SELECT make_timestamp(2021, 07, 11, 6, 30, 45.678, 'CET')` |
| unsupported: function make_interval | 9 | interval:65 `select make_interval(1)`; interval:66 `select make_interval(1, 2)`; interval:67 `select make_interval(1, 2, 3)` |
| unsupported: function to_binary | 9 | string-functions:165 `select to_binary('abc', concat('utf', '-8'))`; string-functions:166 `select to_binary(' ab cdef= = ', substr('base64whynot', 0, 6))`; string-functions:167 `select to_binary(' ab cdef= = ', replace('HEX0', '0'))` |
| unsupported: function to_number | 9 | string-functions:131 `select to_number('454', '000')`; string-functions:132 `select to_number('454.2', '000.0')`; string-functions:133 `select to_number('12,454', '00,000')` |
| unsupported: TRIM with a trim string | 8 | string-functions:43 `SELECT trim(BOTH 'xyz' FROM 'yxTomxx'), trim('xyz' FROM 'yxTomxx')`; string-functions:44 `SELECT trim(BOTH 'x' FROM 'xxxbarxxx'), trim('x' FROM 'xxxbarxxx')`; string-functions:45 `SELECT trim(LEADING 'xyz' FROM 'zzzytest')` |
| unsupported: data type interval | 8 | cast:39 `SELECT CAST('interval 3 month 1 hour' AS interval)`; interval:87 `select cast('1 second' as interval)`; interval:88 `select cast('+1 second' as interval)` |
| unsupported: ('?' - '?'). | 7 | date:63 `select date '2001-10-01' - date '2001-09-28'`; date:65 `select '2001-10-01' - date '2001-09-28'`; interval:0 `select 3 * (timestamp'2019-10-15 10:11:12.001002' - date'2019-10-15')` |
| unsupported: function make_ym_interval | 7 | interval:80 `select make_ym_interval(1)`; interval:81 `select make_ym_interval(1, 2)`; interval:82 `select make_ym_interval(0, 1)` |
| unsupported: function arrays_zip | 6 | array:29 `select size(arrays_zip(array(1, 2, 3), array(4), array(7, 8, 9, 10)))`; array:30 `select size(arrays_zip(array(), array(1, 2, 3), array(4), array(7, 8, `; array:31 `select size(arrays_zip(array(1, 2, 3), array(4), null, array(7, 8, 9, ` |
| unsupported: function make_dt_interval | 6 | interval:74 `select make_dt_interval(1)`; interval:75 `select make_dt_interval(1, 2)`; interval:76 `select make_dt_interval(1, 2, 3)` |
| unsupported: INTERVAL - value | 5 | interval:153 `select   interval '2' year + '3-3 year to month',   interval '2' year `; interval:154 `select   interval '2' year + null,   interval '2' year - null,   inter`; interval:156 `select interval '2' year - '4'` |
| unsupported: arithmetic between two INTERVAL values | 5 | interval:152 `select   interval '2-2' year to month + interval '3' month,   interval`; interval:164 `select interval '2-2' year to month + interval '3' day`; interval:165 `select interval '3' day + interval '2-2' year to month` |
| unsupported: function from_csv | 5 | date:77 `select from_csv('26/October/2015', 'd Date', map('dateFormat', 'dd/MMM`; datetime-parsing-invalid:17 `select from_csv('2018-366', 'date Date', map('dateFormat', 'yyyy-DDD')`; parse-schema-string:0 `select from_csv('1', 'create INT')` |
| unsupported: YearMonthIntervalDataType [interval year to month] | 4 | cast:40 `SELECT CAST("interval '3-1' year to month" AS interval year to month)`; cast:82 `select cast(-122S as interval year to month)`; cast:83 `select cast(ym as interval year to month) from values(-122S) as t(ym)` |
| unsupported: function aggregate | 4 | higher-order-functions:12 `select aggregate(ys, 0, (y, a) -> y + a + x) as v from nested`; higher-order-functions:14 `select transform(zs, z -> aggregate(z, 1, (acc, val) -> acc * val * si`; higher-order-functions:15 `select aggregate(cast(null as array<int>), 0, (a, y) -> a + y + 1, a -` |
| unsupported: function from_json | 4 | date:76 `select from_json('{"d":"26/October/2015"}', 'd Date', map('dateFormat'`; parse-schema-string:2 `select from_json('{"create":1}', 'create INT')`; parse-schema-string:3 `select from_json('{"cube":1}', 'cube INT')` |
| ...其余 62 簇 | 80 | |

### s35a blocked (11 条, 2 簇)

| 簇 | 数量 | 样本 |
|---|---|---|
| blocked by conditional-functions:0 | 7 | failed statement `CREATE TABLE conditional_t USING PARQUET AS SELECT c1, c2 FROM VALUES(1d, 0),(2d, 1),(null`; blocked: conditional-functions:1 `SELECT nanvl(c2, c1/c2 + c1/c2) FROM conditional_t`; conditional-functions:2 `SELECT nanvl(c2, 1/0) FROM conditional_t`; conditional-functions:3 `SELECT nanvl(1-0, 1/0) FROM conditional_t` |
| blocked by array:4 | 4 | failed statement `create temporary view primitive_arrays as select * from values (   array(true),   array(2Y`; blocked: array:5 `select * from primitive_arrays`; array:6 `select   array_contains(boolean_array, true), array_contains(boolean_a`; array:8 `select   sort_array(boolean_array),   sort_array(tinyint_array),   sor` |

### s35a tool (8 条, 2 簇)

| 簇 | 数量 | 样本 |
|---|---|---|
| skipped: names a database/catalog | 4 | double-quoted-identifiers-disabled:24 `CREATE SCHEMA "myschema"`; double-quoted-identifiers-disabled:28 `DROP SCHEMA "myschema"`; double-quoted-identifiers-enabled:24 `CREATE SCHEMA "myschema"` |
| skipped: switches database | 4 | double-quoted-identifiers-disabled:1 `USE SCHEMA "not_exist"`; double-quoted-identifiers-disabled:9 `USE SCHEMA `not_exist``; double-quoted-identifiers-enabled:1 `USE SCHEMA "not_exist"` |

## s42

total=1523, in-scope=1523, oos=0; match=702, P0=30, P1=39, P2=39, P3 known=51, unsupported=645, blocked=11, tool=6

### s42 P0 (30 条, 20 簇)

| 簇 | 数量 | 样本 |
|---|---|---|
| rows differ: 0123 != 2020 | 4 | string-functions:68 `SELECT hex(lpad(unhex('123'), 2))`; string-functions:69 `SELECT hex(lpad(unhex('12345'), 2))`; string-functions:82 `SELECT hex(rpad(unhex('123'), 2))` |
| rows differ: 1012345678901234567890123456 != NULL | 3 | decimalArithmeticOperations:48 `select 1.0123456789012345678901234567890123456e34BD / 1.0`; decimalArithmeticOperations:49 `select 1.0123456789012345678901234567890123456e33BD / 1.0`; decimalArithmeticOperations:50 `select 1.0123456789012345678901234567890123456e32BD / 1.0` |
| rows differ: rows 1 != 0 | 3 | string-functions:201 `select to_binary('1', 'hex')`; string-functions:203 `select to_binary('123', 'hex')`; string-functions:204 `select to_binary('12345', 'hex')` |
| rows differ: 0000000000 != 2020202020 | 2 | string-functions:65 `SELECT hex(lpad(unhex(''), 5))`; string-functions:79 `SELECT hex(rpad(unhex(''), 5))` |
| rows differ: 1969-12-31 16:00:01 != NULL | 2 | timestamp:69 `select to_timestamp(1)`; try_datetime_functions:1 `select try_to_timestamp(1)` |
| rows differ: rows 0 != 1 | 2 | string-functions:182 `select to_binary('', 'base64')`; string-functions:197 `select to_binary('  ', 'utf8')` |
| rows differ: +999999-03-18 != NULL | 1 | datetime-special:1 `select make_date(999999, 3, 18), make_date(-1, 1, 28)` |
| rows differ: 000000AABB != 202020AABB | 1 | string-functions:66 `SELECT hex(lpad(unhex('aabb'), 5))` |
| rows differ: 1099.000000000000000000 != 1099.00000000000000000 | 1 | decimalArithmeticOperations:30 `select /*+ COALESCE(1) */ id, a+b, a-b, a*b, a/b from decimals_test or` |
| rows differ: 1931-01-07 00:30:00 != NULL | 1 | timestamp:50 `select TIMESTAMP_SECONDS(1230219000),TIMESTAMP_SECONDS(-1230219000),TI` |
| rows differ: AABB000000 != AABB202020 | 1 | string-functions:80 `SELECT hex(rpad(unhex('aabb'), 5))` |
| rows differ: NULL != 1000000073899961059796.72586 | 1 | decimalArithmeticOperations:45 `select 12345678912345.123456789123 / 0.000000012345678` |
| rows differ: NULL != 1001234567891234567891234567 | 1 | decimalArithmeticOperations:43 `select 12345678912345678912345678912.1234567 + 99999999999999999999999` |
| rows differ: NULL != 138698367904130467.654320988 | 1 | decimalArithmeticOperations:44 `select 123456789123456789.1234567890 * 1.123456789123456789` |
| rows differ: NULL != 30.9000000000000000000000000 | 1 | decimalArithmeticOperations:36 `select 10.300000000000000000 * 3.0000000000000000000` |
| rows differ: Spark != S"par"k | 1 | literals:59 `SELECT "S""par""k" AS c1, "S\"par\"k" AS c2, 'S""par""k' AS c3` |
| rows differ: Spark != S'par'k | 1 | literals:60 `SELECT 'S''par''k' AS c1, 'S\'par\'k' AS c2, "S''par''k" AS c3` |
| rows differ: columns 3 != 4 | 1 | literals:31 `select '\'', '"', '\n', '\r', '\t', 'Z'` |
| rows differ: rows 2 != 0 | 1 | string-functions:210 `select to_binary('abc', 'Hex')` |
| rows differ: {10:5,12:6,8:4} != {2:1,4:2,6:3} | 1 | higher-order-functions:28 `select transform_keys(ys, (k, v) -> k + v) as v from nested` |

### s42 P1 (39 条, 9 簇)

| 簇 | 数量 | 样本 |
|---|---|---|
| spark error: DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE | 16 | date:33 `select date_add('2011-11-11', 1L)`; date:34 `select date_add('2011-11-11', 1.0)`; date:35 `select date_add('2011-11-11', 1E1)` |
| spark error: CONVERSION_INVALID_INPUT | 9 | string-functions:186 `select to_binary(' ab cdef= = ', 'base64')`; string-functions:188 `select to_binary('a', 'base64')`; string-functions:189 `select to_binary('a?', 'base64')` |
| spark error: DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES | 3 | interval:155 `select interval '2' year + '3-3'`; interval:160 `select interval '2' year + str from interval_view`; interval:169 `select 1 + interval '2' month` |
| spark error: long overflow | 3 | datetime-parsing-invalid:0 `select to_timestamp('294248', 'y')`; timestamp:54 `select TIMESTAMP_SECONDS(1230219000123123)`; timestamp:55 `select TIMESTAMP_SECONDS(-1230219000123123)` |
| spark error: DATATYPE_MISMATCH.MAP_FUNCTION_DIFF_TYPES | 2 | map:8 `select map_contains_key(map('1', 'a', '2', 'b'), 1)`; map:9 `select map_contains_key(map(1, 'a', 2, 'b'), '1')` |
| spark error: DECIMAL_PRECISION_EXCEEDS_MAX_PRECISION | 2 | literals:16 `select 1234567890123456789012345678901234567890.0`; literals:40 `select 1.20E-38BD` |
| spark error: SECOND_FUNCTION_ARGUMENT_NOT_INTEGER | 2 | date:37 `select date_add('2011-11-11', '1.2')`; date:50 `select date_sub(date'2011-11-11', '1.2')` |
| spark error: INVALID_NUMERIC_LITERAL_RANGE | 1 | literals:19 `select -3.4028235E39f` |
| spark error: Rounding necessary | 1 | timestamp:58 `select TIMESTAMP_SECONDS(0.1234567)` |

### s42 P2 (39 条, 17 簇)

| 簇 | 数量 | 样本 |
|---|---|---|
| dialect error: Column ? cannot be resolved. | 8 | timestamp:135 `select timediff(QUARTER, timestamp'2023-08-10 01:02:03', timestamp'202`; timestamp:136 `select timediff(HOUR, timestamp'2022-02-14 01:02:03', timestamp'2022-0`; timestamp:137 `select timediff(DAY, date'2022-02-15', date'2023-02-15')` |
| dialect error: ERROR Vectorized engine does not support the operator, node_type: N backend [id=N] [ | 4 | higher-order-functions:4 `select transform(ys, y -> y * y) as v from nested`; higher-order-functions:5 `select transform(ys, (y, i) -> y + i) as v from nested`; higher-order-functions:32 `select transform(ys, all -> all * all) as v from values (array(32, 97)` |
| dialect error: [UNRESOLVED_ROUTINE] No matching function with signature: decimal(int(N)). | 4 | try_arithmetic:2 `SELECT try_add(2147483647, decimal(1))`; try_arithmetic:32 `SELECT try_divide(1, decimal(0))`; try_arithmetic:43 `SELECT try_subtract(2147483647, decimal(-1))` |
| dialect error: Invalid date or timestamp literal: N-N-N N:N:08Z. | 3 | timestamp:65 `select UNIX_SECONDS(timestamp'2020-12-01 14:30:08Z'), UNIX_SECONDS(tim`; timestamp:66 `select UNIX_MILLIS(timestamp'2020-12-01 14:30:08Z'), UNIX_MILLIS(times`; timestamp:67 `select UNIX_MICROS(timestamp'2020-12-01 14:30:08Z'), UNIX_MICROS(times` |
| dialect error: No matching function with signature: float(decimal(N, N)).. | 3 | array:4 `create temporary view primitive_arrays as select * from values (   arr`; timestamp:51 `select TIMESTAMP_SECONDS(1.23), TIMESTAMP_SECONDS(1.23d), TIMESTAMP_SE`; timestamp:59 `select TIMESTAMP_SECONDS(0.1234567d), TIMESTAMP_SECONDS(FLOAT(0.123456` |
| dialect error: array subscript must have type integer. | 3 | array:18 `select elt(null, '123', '456')`; array:19 `select elt(null, '123', null)`; array:37 `select get(array(1, 2, 3), null)` |
| dialect error: ERROR [INVALID_PARAMETER_VALUE.CHARSET] The value of parameter(s) ? in ? is invalid:  | 2 | string-functions:98 `select encode('hello', 'WINDOWS-1252')`; string-functions:99 `select encode(scol, ecol) from values('hello', 'WINDOWS-1252') as t(sc` |
| dialect error: ERROR [MALFORMED_CHARACTER_CODING] Invalid value found when performing ? with US-ASCI | 2 | string-functions:106 `select encode('渭城朝雨浥轻尘', 'US-ASCII')`; string-functions:107 `select encode(scol, ecol) from values('渭城朝雨浥轻尘', 'US-ASCII') as t(scol` |
| dialect error: [UNRESOLVED_ROUTINE] No matching function with signature: double(varchar). | 2 | array:86 `select array_union(array(0.0, -0.0, DOUBLE("NaN")), array(0.0, -0.0, D`; array:87 `select array_distinct(array(0.0, -0.0, -0.0, DOUBLE("NaN"), DOUBLE("Na` |
| dialect error: ERROR Insert has filtered data, txn_id = N, tracking sql = select tracking_log from i | 1 | conditional-functions:0 `CREATE TABLE conditional_t USING PARQUET AS SELECT c1, c2 FROM VALUES(` |
| dialect error: Invalid date or timestamp literal: -N-N-N N:N:N. | 1 | datetime-special:2 `select timestamp'-1969-12-31 16:00:00', timestamp'-0015-03-18 16:00:00` |
| dialect error: Invalid date or timestamp literal: N-N-N. | 1 | datetime-special:0 `select date'999999-03-18', date'-0001-1-28', date'0015'` |
| dialect error: [UNRESOLVED_ROUTINE] No matching function with signature: transform_values(map<varcha | 1 | higher-order-functions:78 `select transform_values(map('a', 1, 'b', 2), array('new_value')) as tr` |
| dialect error: [UNRESOLVED_ROUTINE] No matching function with signature: transform_values(map<varcha | 1 | higher-order-functions:75 `select transform_values(map('a', 1, 'b', 2), 999) as transform_values_` |
| dialect error: [UNRESOLVED_ROUTINE] No matching function with signature: transform_values(map<varcha | 1 | higher-order-functions:76 `select transform_values(map('a', 1, 'b', 2), map('new', 'value')) as t` |
| dialect error: [UNRESOLVED_ROUTINE] No matching function with signature: transform_values(map<varcha | 1 | higher-order-functions:77 `select transform_values(map('a', 1, 'b', 2), struct('val', 999)) as tr` |
| dialect error: array_sort should have only one input. | 1 | higher-order-functions:39 `select array_sort(array(3, 1, 2), 1) as array_sort_int_literal` |

### s42 P3 known (51 条, 25 簇)

| 簇 | 数量 | 样本 |
|---|---|---|
| error class: DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE vs UNRESOLVED_ROUTINE | 8 | higher-order-functions:43 `select exists(array(1, 2, 3), 1) as exists_int_literal`; higher-order-functions:44 `select exists(array(1, 2, 3), map('found', true)) as exists_map_litera`; higher-order-functions:45 `select exists(array(1, 2, 3), struct('exists', true)) as exists_struct` |
| error class: TABLE_OR_VIEW_NOT_FOUND vs Getting analyzing error. Detail message | 5 | double-quoted-identifiers:9 `SELECT 1 FROM `hello``; double-quoted-identifiers:11 `ALTER TABLE `not_exist` ADD COLUMN not_exist int`; double-quoted-identifiers:12 `ALTER TABLE not_exist ADD COLUMN `not_exist` int` |
| error class: DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE vs Getting analyzing error at line 1, column 11 | 3 | array:43 `select get(null, 0)`; array:44 `select get(null, -1)`; array:45 `select get(null, null)` |
| error class: DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE vs Getting analyzing error. Detail message | 3 | array:62 `select array_compact(id) from values (1) as t(id)`; higher-order-functions:55 `select map_filter(map('a', 1, 'b', 2), 1) as map_filter_int_literal`; higher-order-functions:57 `select map_filter(map('a', 1, 'b', 2), struct('filter', true)) as map_` |
| error class: DUPLICATED_MAP_KEY vs UNRESOLVED_ROUTINE | 3 | higher-order-functions:71 `select transform_keys(map('a', 1, 'b', 2), 42) as transform_keys_int_l`; higher-order-functions:73 `select transform_keys(map('a', 1, 'b', 2), struct('key', 'value')) as `; higher-order-functions:74 `select transform_keys(map('a', 1, 'b', 2), array('new_key')) as transf` |
| error class: INVALID_NUMERIC_LITERAL_RANGE vs Getting syntax error at line 1, column 7. Detail messa | 3 | literals:4 `select 128Y`; literals:7 `select 32768S`; literals:10 `select 9223372036854775808L` |
| error class: INVALID_PARAMETER_VALUE.DATETIME_UNIT vs UNRESOLVED_ROUTINE | 2 | timestamp:139 `select timediff('MINUTE', timestamp'2023-02-14 01:02:03', timestamp'20`; timestamp:140 `select timediff('YEAR', date'2020-02-15', date'2023-02-15')` |
| error class: INVALID_TYPED_LITERAL vs Getting syntax error from line 1, column 7 to line 1, column 1 | 2 | date:6 `select date'015'`; date:7 `select date'2021-4294967297-11'` |
| error class: INVALID_TYPED_LITERAL vs Getting syntax error from line 1, column 7 to line 1, column 1 | 2 | date:2 `select date '2020-01-01中文'`; literals:35 `select date 'mar 11 2016'` |
| error class: INVALID_TYPED_LITERAL vs Getting syntax error from line 1, column 7 to line 1, column 1 | 2 | timestamp:2 `select timestamp'4294967297'`; timestamp:3 `select timestamp'2021-01-01T12:30:4294967297.123456'` |
| error class: INVALID_TYPED_LITERAL vs Getting syntax error from line 1, column 7 to line 1, column 1 | 2 | literals:37 `select timestamp '2016-33-11 20:54:00.000'`; timestamp:1 `select timestamp '2019-01-01中文'` |
| error class: UNRESOLVED_ROUTINE vs Getting analyzing error. Detail message | 2 | interval:143 `select interval (a + 1) day`; interval:146 `select interval (a + 1) days` |
| error class: WRONG_NUM_ARGS.WITHOUT_SUGGESTION vs UNRESOLVED_ROUTINE | 2 | date:10 `select curdate(1)`; string-functions:0 `select concat_ws()` |
| error class: DATATYPE_MISMATCH.INVALID_MAP_KEY_TYPE vs UNRESOLVED_ROUTINE | 1 | higher-order-functions:72 `select transform_keys(map('a', 1, 'b', 2), map('new', 'key')) as trans` |
| error class: DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE vs Getting analyzing error from line 1, column  | 1 | array:28 `select array_size(map('a', 1, 'b', 2))` |
| error class: DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE vs Getting analyzing error from line 1, column  | 1 | literals:53 `select -x'2379ACFe'` |
| error class: DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE vs Getting syntax error from line 1, column 8 t | 1 | literals:50 `select +X'1'` |
| error class: DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE vs TRUE | 1 | higher-order-functions:56 `select map_filter(map('a', 1, 'b', 2), map('keep', true)) as map_filte` |
| error class: DATATYPE_MISMATCH.UNEXPECTED_RETURN_TYPE vs Getting analyzing error from line 1, column | 1 | higher-order-functions:42 `select array_sort(array(3, 1, 2), array(0)) as array_sort_array_litera` |
| error class: DATATYPE_MISMATCH.UNEXPECTED_RETURN_TYPE vs Getting analyzing error from line 1, column | 1 | higher-order-functions:40 `select array_sort(array(3, 1, 2), map('compare', 0)) as array_sort_map` |
| ...其余 5 簇 | 5 | |

### s42 unsupported (645 条, 98 簇)

| 簇 | 数量 | 样本 |
|---|---|---|
| unsupported: INTERVAL value outside of date +/- interval | 251 | cast:42 `SELECT CAST(interval 3 month 1 hour AS string)`; cast:43 `SELECT CAST(interval 3 year 1 month AS string)`; cast:44 `SELECT CAST(interval 3 day 1 second AS string)` |
| unsupported: TypeConstructor [interval '?'] | 43 | interval:23 `select interval '2 seconds' / 0`; interval:24 `select interval '2 seconds' / null`; interval:25 `select interval '2 seconds' * null` |
| unsupported: function make_timestamp | 28 | datetime-special:3 `select make_timestamp(-1969, 12, 31, 16, 0, 0.0), make_timestamp(-15, `; timestamp:7 `SELECT make_timestamp(2021, 07, 11, 6, 30, 45.678)`; timestamp:8 `SELECT make_timestamp(2021, 07, 11, 6, 30, 45.678, 'CET')` |
| unsupported: function decode | 19 | string-functions:111 `select encode(decode(encode('白日依山尽，黄河入海流。欲穷千里目，更上一层楼。', 'UTF-16'), 'UT`; string-functions:112 `select encode(decode(encode('南山經之首曰䧿山。其首曰招搖之山，臨於西海之上。', 'UTF-16'), 'UT`; string-functions:113 `select encode(decode(encode('세계에서 가장 인기 있는 빅데이터 처리 프레임워크인 Spark', 'UTF` |
| unsupported: function luhn_check | 18 | string-functions:220 `select luhn_check('4111111111111111')`; string-functions:221 `select luhn_check('5500000000000004')`; string-functions:222 `select luhn_check('340000000000009')` |
| unsupported: TypeConstructor [TIME '?'] | 17 | cast:104 `SELECT CAST(TIME '00:01:52' AS tinyint)`; cast:105 `SELECT CAST(TIME '00:01:52' AS smallint)`; cast:106 `SELECT CAST(TIME '00:01:52' AS int)` |
| unsupported: TypeConstructor [time '?'] | 17 | cast:147 `SELECT CAST(time '00:00:00' AS decimal(1, 0))`; cast:148 `SELECT CAST(time '12:00:00' AS decimal(7, 2))`; cast:149 `SELECT CAST(time '01:30:45' AS decimal(8, 3))` |
| unsupported: function array_insert | 13 | array:47 `select array_insert(array(1, 2, 3), 3, 4)`; array:48 `select array_insert(array(2, 3, 4), 0, 1)`; array:49 `select array_insert(array(2, 3, 4), 1, 1)` |
| unsupported: TypeConstructor [TIME'?'] | 9 | timestamp:21 `SELECT make_timestamp(DATE'1970-01-01', TIME'00:00:00')`; timestamp:22 `SELECT make_timestamp(NULL, TIME'00:00:00')`; timestamp:30 `SELECT make_timestamp(DATE'1970-01-01', TIME'00:00:00', 'UTC')` |
| unsupported: data type interval | 9 | cast:39 `SELECT CAST('interval 3 month 1 hour' AS interval)`; cast:126 `SELECT 'interval 3 month 1 hour' :: interval`; interval:87 `select cast('1 second' as interval)` |
| unsupported: function make_interval | 9 | interval:65 `select make_interval(1)`; interval:66 `select make_interval(1, 2)`; interval:67 `select make_interval(1, 2, 3)` |
| unsupported: function to_binary | 9 | string-functions:207 `select to_binary('abc', concat('utf', '-8'))`; string-functions:208 `select to_binary(' ab cdef= = ', substr('base64whynot', 0, 6))`; string-functions:209 `select to_binary(' ab cdef= = ', replace('HEX0', '0'))` |
| unsupported: function to_number | 9 | string-functions:173 `select to_number('454', '000')`; string-functions:174 `select to_number('454.2', '000.0')`; string-functions:175 `select to_number('12,454', '00,000')` |
| unsupported: TRIM with a trim string | 8 | string-functions:51 `SELECT trim(BOTH 'xyz' FROM 'yxTomxx'), trim('xyz' FROM 'yxTomxx')`; string-functions:52 `SELECT trim(BOTH 'x' FROM 'xxxbarxxx'), trim('x' FROM 'xxxbarxxx')`; string-functions:53 `SELECT trim(LEADING 'xyz' FROM 'zzzytest')` |
| unsupported: function aggregate | 8 | higher-order-functions:12 `select aggregate(ys, 0, (y, a) -> y + a + x) as v from nested`; higher-order-functions:14 `select transform(zs, z -> aggregate(z, 1, (acc, val) -> acc * val * si`; higher-order-functions:15 `select aggregate(cast(null as array<int>), 0, (a, y) -> a + y + 1, a -` |
| unsupported: ('?' - '?'). | 7 | date:63 `select date '2001-10-01' - date '2001-09-28'`; date:65 `select '2001-10-01' - date '2001-09-28'`; interval:0 `select 3 * (timestamp'2019-10-15 10:11:12.001002' - date'2019-10-15')` |
| unsupported: function make_ym_interval | 7 | interval:80 `select make_ym_interval(1)`; interval:81 `select make_ym_interval(1, 2)`; interval:82 `select make_ym_interval(0, 1)` |
| unsupported: function reduce | 7 | higher-order-functions:16 `select reduce(ys, 0, (y, a) -> y + a + x) as v from nested`; higher-order-functions:18 `select transform(zs, z -> reduce(z, 1, (acc, val) -> acc * val * size(`; higher-order-functions:19 `select reduce(cast(null as array<int>), 0, (a, y) -> a + y + 1, a -> a` |
| unsupported: function try_make_timestamp | 7 | timestamp:42 `SELECT try_make_timestamp(make_date(2021, 07, 11))`; timestamp:43 `SELECT try_make_timestamp(make_date(2021, 07, 11), make_time(6, 30, 45`; timestamp:44 `SELECT try_make_timestamp(make_date(2021, 07, 11), make_time(6, 30, 45` |
| unsupported: function zip_with | 7 | higher-order-functions:22 `select zip_with(ys, zs, (a, b) -> a + size(b)) as v from nested`; higher-order-functions:23 `select zip_with(array('a', 'b', 'c'), array('d', 'e', 'f'), (x, y) -> `; higher-order-functions:24 `select zip_with(array('a'), array('d', null, 'f'), (x, y) -> coalesce(` |
| ...其余 78 簇 | 143 | |

### s42 blocked (11 条, 2 簇)

| 簇 | 数量 | 样本 |
|---|---|---|
| blocked by conditional-functions:0 | 7 | failed statement `CREATE TABLE conditional_t USING PARQUET AS SELECT c1, c2 FROM VALUES(1d, 0),(2d, 1),(null`; blocked: conditional-functions:1 `SELECT nanvl(c2, c1/c2 + c1/c2) FROM conditional_t`; conditional-functions:2 `SELECT nanvl(c2, 1/0) FROM conditional_t`; conditional-functions:3 `SELECT nanvl(1-0, 1/0) FROM conditional_t` |
| blocked by array:4 | 4 | failed statement `create temporary view primitive_arrays as select * from values (   array(true),   array(2Y`; blocked: array:5 `select * from primitive_arrays`; array:6 `select   array_contains(boolean_array, true), array_contains(boolean_a`; array:8 `select   sort_array(boolean_array),   sort_array(tinyint_array),   sor` |

### s42 tool (6 条, 4 簇)

| 簇 | 数量 | 样本 |
|---|---|---|
| skipped: names a database/catalog | 2 | double-quoted-identifiers:25 `CREATE SCHEMA "myschema"`; double-quoted-identifiers:29 `DROP SCHEMA "myschema"` |
| skipped: switches database | 2 | double-quoted-identifiers:1 `USE SCHEMA "not_exist"`; double-quoted-identifiers:10 `USE SCHEMA `not_exist`` |
| rows differ: 1000.000000000000000000 != 1000.000000000000000 | 1 | decimalArithmeticOperations:31 `select id, a*10, b/10 from decimals_test order by id` |
| rows differ: 1012345678901234567890123456 != 1012345678901234567890123456 | 1 | decimalArithmeticOperations:53 `select 1.0123456789012345678901234567890123456e31BD / 10.0` |

## s42a

total=17761, in-scope=13914, oos=3847; match=6696, P0=189, P1=427, P2=1481, P3 known=950, unsupported=3132, blocked=761, tool=278

### s42a P0 (189 条, 93 簇)

| 簇 | 数量 | 样本 |
|---|---|---|
| rows differ: rows 1 != 0 | 21 | binary_basic:0 `SELECT X''`; binary_hex_discrete:0 `SELECT X''`; charvarchar:54 `select c7, c8, v, s from char_tbl4 where c7 = 'NetEase               '` |
| rows differ: true != 0 | 16 | parameterless-function-name-precedence:4 `SELECT 'abc' AS current_user, current_user = current_user() AS functio`; parameterless-function-name-precedence-legacy:4 `SELECT 'abc' AS current_user, current_user = current_user() AS functio`; typeCoercion/native/binaryComparison:242 `SELECT ' ' > X'001F' FROM t` |
| rows differ: 1 != 2 | 7 | cte-legacy:6 `WITH   t AS (SELECT 1),   t2 AS (     WITH t AS (SELECT 2)     SELECT `; cte-legacy:7 `WITH   t(c) AS (SELECT 1),   t2 AS (     SELECT (       SELECT max(c) `; cte-legacy:12 `WITH t AS (SELECT 1) SELECT (   WITH t AS (SELECT 2)   SELECT * FROM t` |
| rows differ: false != 1 | 6 | typeCoercion/native/binaryComparison:244 `SELECT ' ' < X'001F' FROM t`; typeCoercion/native/binaryComparison:245 `SELECT ' ' <= X'001F' FROM t`; typeCoercion/native/promoteStrings:193 `SELECT '1' < cast('1' as binary)                        FROM t` |
| rows differ: rows 3 != 0 | 6 | subquery/in-subquery/in-joins:21 `SELECT s1.id as id2 FROM s1 LEFT ANTI JOIN s2 ON s1.id = s2.id AND s1.`; subquery/in-subquery/in-subquery-in-join-condition:7 `select * from x left join y on x1 = y1 and x2 IN (select z1 from z whe`; subquery/in-subquery/in-subquery-in-join-condition:13 `select * from x right join y on x1 = y1 and y2 IN (select z1 from z wh` |
| rows differ: NULL != 1 | 5 | json-functions:50 `select json_array_length('')`; json-functions:56 `select json_array_length('{"key":"not a json array"}')`; misc-functions:25 `SELECT assert_true(col1 <= col2) FROM VALUES ('2025-03-01', '2025-03-1` |
| rows differ: rows 0 != 1 | 5 | grouping_set_grand_total_disabled:0 `SELECT count(*) AS c FROM VALUES (1), (2), (3) AS t(k) WHERE k > 100 G`; grouping_set_grand_total_disabled:1 `SELECT sum(v) AS total, avg(v) AS mean, max(v) AS hi, count(*) AS c FR`; string-functions:182 `select to_binary('', 'base64')` |
| rows differ: 0123 != 2020 | 4 | string-functions:68 `SELECT hex(lpad(unhex('123'), 2))`; string-functions:69 `SELECT hex(lpad(unhex('12345'), 2))`; string-functions:82 `SELECT hex(rpad(unhex('123'), 2))` |
| rows differ: 1 != 3 | 4 | cte-legacy:14 `WITH t AS (SELECT 1) SELECT (   WITH t AS (SELECT 2)   SELECT (     WI`; subquery/exists-subquery/exists-in-join-condition:41 `select * from x left join y on x1 = y1 and exists (select * from z whe`; subquery/in-subquery/in-joins:24 `SELECT s1.id, s2.id AS id2 FROM s1 FULL OUTER JOIN s2 ON s1.id = s2.id` |
| rows differ: 1931-01-07 00:30:00 != NULL | 4 | datetime-legacy:152 `select TIMESTAMP_SECONDS(1230219000),TIMESTAMP_SECONDS(-1230219000),TI`; timestamp:50 `select TIMESTAMP_SECONDS(1230219000),TIMESTAMP_SECONDS(-1230219000),TI`; timestampNTZ/timestamp:50 `select TIMESTAMP_SECONDS(1230219000),TIMESTAMP_SECONDS(-1230219000),TI` |
| rows differ: rows 2 != 0 | 4 | postgreSQL/union:51 `SELECT q1 FROM int8_tbl EXCEPT (((SELECT q2 FROM int8_tbl ORDER BY q2 `; string-functions:210 `select to_binary('abc', 'Hex')`; subquery/exists-subquery/exists-count-bug:8 `select * from t1 where  (exists(select count(*) + 1 from t2 where t2.c` |
| rows differ: 2 != 3 | 3 | cte-legacy:8 `WITH   t AS (SELECT 1),   t2 AS (     WITH t AS (SELECT 2),     t2 AS `; parse-query-correctness-old-behavior:9 `SELECT * FROM v1`; parse-query-correctness-old-behavior:11 `SELECT * FROM v1` |
| rows differ: 20 != 1 | 3 | columnresolution:14 `SELECT i1 FROM t1`; columnresolution:16 `SELECT t1.i1 FROM t1`; columnresolution:24 `SELECT t1.* FROM t1` |
| rows differ: N != N | 3 | charvarchar:51 `select c7, c8, v, s from char_tbl4 where c7 = c8`; charvarchar:56 `select c7, c8, v, s from char_tbl4 order by c7`; charvarchar:57 `select c7, c8, v, s from char_tbl4 order by v` |
| rows differ: N != NULL | 3 | charvarchar:50 `select c7, c8, v, s from char_tbl4`; charvarchar:77 `select left(c7, 2), left(c8, 2), left(v, 3), left(s, 2) from char_tbl4`; charvarchar:80 `select cast(c7 as char(1)), cast(c8 as char(10)), cast(v as char(1)), ` |
| rows differ: columns 4 != 3 | 3 | using-join:4 `SELECT nt1.*, nt2.* FROM nt1 left outer join nt2 using (k)`; using-join:18 `SELECT nt1.*, nt2.* FROM nt1 right outer join nt2 using (k)`; using-join:34 `SELECT nt1.*, nt2.* FROM nt1 inner join nt2 using (k)` |
| rows differ: rows 20 != 0 | 3 | postgreSQL/numeric:478 `SELECT t1.id1, t1.id2, t1.result, round(t2.expected, 30) as expected  `; postgreSQL/numeric:481 `SELECT t1.id1, t1.id2, t1.result, t2.expected     FROM num_result t1, `; postgreSQL/numeric:484 `SELECT t1.id1, t1.id2, t1.result, round(t2.expected, 80) as expected  ` |
| rows differ:  != NULL | 2 | charvarchar:76 `select substring(c7, 2), substring(c8, 2), substring(v, 3), substring(`; charvarchar:78 `select right(c7, 2), right(c8, 2), right(v, 3), right(s, 2) from char_` |
| rows differ: 0000000000 != 2020202020 | 2 | string-functions:65 `SELECT hex(lpad(unhex(''), 5))`; string-functions:79 `SELECT hex(rpad(unhex(''), 5))` |
| rows differ: 1 != NULL | 2 | intersect-all:18 `SELECT * FROM tab1 EXCEPT SELECT * FROM tab2 UNION ALL SELECT * FROM t`; subquery/in-subquery/in-joins:30 `SELECT s1.id, s2.id AS id2 FROM s1 FULL OUTER JOIN s2 ON s1.id = s2.id` |
| ...其余 73 簇 | 83 | |

### s42a P1 (427 条, 38 簇)

| 簇 | 数量 | 样本 |
|---|---|---|
| spark error: DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES | 131 | interval:155 `select interval '2' year + '3-3'`; interval:160 `select interval '2' year + str from interval_view`; interval:169 `select 1 + interval '2' month` |
| spark error: DATATYPE_MISMATCH.DATA_DIFF_TYPES | 89 | typeCoercion/native/inConversion:10 `SELECT cast(1 as tinyint) in (cast(1 as boolean)) FROM t`; typeCoercion/native/inConversion:11 `SELECT cast(1 as tinyint) in (cast('2017-12-11 09:30:00.0' as timestam`; typeCoercion/native/inConversion:12 `SELECT cast(1 as tinyint) in (cast('2017-12-11 09:30:00' as date)) FRO` |
| spark error: DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE | 42 | date:33 `select date_add('2011-11-11', 1L)`; date:34 `select date_add('2011-11-11', 1.0)`; date:35 `select date_add('2011-11-11', 1E1)` |
| spark error: CAST_INVALID_INPUT | 27 | cast:70 `select cast(cast('inf' as double) as timestamp)`; cast:71 `select cast(cast('inf' as float) as timestamp)`; date:26 `select next_day("xx", "Mon")` |
| spark error: INCOMPATIBLE_COLUMN_TYPE | 26 | typeCoercion/native/widenSetOperationTypes:10 `SELECT cast(1 as tinyint) FROM t UNION SELECT cast(2 as boolean) FROM `; typeCoercion/native/widenSetOperationTypes:22 `SELECT cast(1 as smallint) FROM t UNION SELECT cast(2 as boolean) FROM`; typeCoercion/native/widenSetOperationTypes:34 `SELECT cast(1 as int) FROM t UNION SELECT cast(2 as boolean) FROM t` |
| spark error: INCOMPATIBLE_VIEW_SCHEMA_CHANGE | 13 | columnresolution-negative:30 `SELECT * FROM v1`; columnresolution-negative:35 `SELECT * FROM v2`; parse-query-correctness-old-behavior:3 `SELECT * FROM v1` |
| spark error: CONVERSION_INVALID_INPUT | 9 | string-functions:186 `select to_binary(' ab cdef= = ', 'base64')`; string-functions:188 `select to_binary('a', 'base64')`; string-functions:189 `select to_binary('a?', 'base64')` |
| spark error: long overflow | 9 | datetime-legacy:156 `select TIMESTAMP_SECONDS(1230219000123123)`; datetime-legacy:157 `select TIMESTAMP_SECONDS(-1230219000123123)`; datetime-parsing-invalid:0 `select to_timestamp('294248', 'y')` |
| spark error: AMBIGUOUS_ALIAS_IN_NESTED_CTE | 8 | cte-nonlegacy:6 `WITH   t AS (SELECT 1),   t2 AS (     WITH t AS (SELECT 2)     SELECT `; cte-nonlegacy:8 `WITH   t AS (SELECT 1),   t2 AS (     WITH t AS (SELECT 2),     t2 AS `; cte-nonlegacy:12 `WITH t AS (SELECT 1) SELECT (   WITH t AS (SELECT 2)   SELECT * FROM t` |
| spark error: INVALID_FORMAT.ESC_IN_THE_MIDDLE | 8 | postgreSQL/strings:54 `SELECT 'maca' LIKE 'm%aca' ESCAPE '%' AS `true``; postgreSQL/strings:55 `SELECT 'maca' NOT LIKE 'm%aca' ESCAPE '%' AS `false``; postgreSQL/strings:56 `SELECT 'ma%a' LIKE 'm%a%%a' ESCAPE '%' AS `true`` |
| spark error: UNSUPPORTED_EXPR_FOR_OPERATOR | 8 | window-with-aggregates:2 `SELECT     col1 % 2 as parity,   SUM(col1) as group_sum,   SUM(SUM(col`; window-with-aggregates:4 `SELECT     col1 * 2 as doubled_col1,     col2 + col1 as sum_cols,     `; window-with-aggregates:5 `SELECT     col1,     SUM(col2) as sum_col2,     SUM(SUM(col2)) OVER (O` |
| spark error: UNRESOLVED_COLUMN.WITH_SUGGESTION | 7 | group-by-alias:31 `SELECT a AS k, COUNT(b) FROM testData GROUP BY k`; group-by-alias:33 `SELECT 1 AS col FROM testData GROUP BY `col``; postgreSQL/select_having:17 `SELECT 1 AS one FROM test_having HAVING a > 1` |
| spark error: NUMERIC_VALUE_OUT_OF_RANGE.WITH_SUGGESTION | 5 | decimalArithmeticOperations:30 `select /*+ COALESCE(1) */ id, a+b, a-b, a*b, a/b from decimals_test or`; decimalArithmeticOperations:36 `select 10.300000000000000000 * 3.0000000000000000000`; decimalArithmeticOperations:43 `select 12345678912345678912345678912.1234567 + 99999999999999999999999` |
| spark error: Rounding necessary | 4 | datetime-legacy:160 `select TIMESTAMP_SECONDS(0.1234567)`; timestamp:58 `select TIMESTAMP_SECONDS(0.1234567)`; timestampNTZ/timestamp:58 `select TIMESTAMP_SECONDS(0.1234567)` |
| spark error: UNSUPPORTED_GROUPING_EXPRESSION | 4 | grouping_set:33 `SELECT count(*) AS c FROM VALUES (1), (2), (3) AS t(k) GROUP BY GROUPI`; grouping_set:34 `SELECT count(*) AS c FROM VALUES (1), (2), (3) AS t(k) GROUP BY GROUPI`; grouping_set_grand_total_disabled:6 `SELECT count(*) AS c FROM VALUES (1), (2), (3) AS t(k) GROUP BY GROUPI` |
| spark error: DECIMAL_PRECISION_EXCEEDS_MAX_PRECISION | 3 | literals:16 `select 1234567890123456789012345678901234567890.0`; literals:40 `select 1.20E-38BD`; postgreSQL/numeric:447 `INSERT INTO num_exp_power_10_ln VALUES (7,1716699575118597095.42330819` |
| spark error: INVALID_TEMP_OBJ_REFERENCE | 3 | postgreSQL/create_view:27 `CREATE VIEW v1_temp AS SELECT * FROM temp_table`; postgreSQL/create_view:61 `CREATE VIEW temporal1 AS SELECT * FROM t1 CROSS JOIN tt`; postgreSQL/create_view:71 `CREATE VIEW temporal5 AS SELECT * FROM t1 WHERE num IN (SELECT num FRO` |
| spark error: TABLE_OR_VIEW_NOT_FOUND | 3 | cte-legacy:19 `WITH   t1 AS (SELECT 1),   t2 AS (     WITH t3 AS (       SELECT * FRO`; cte-legacy:21 `WITH cte_outer AS (   SELECT 1 ) SELECT * FROM (   WITH cte_inner AS (`; double-quoted-identifiers-enabled:19 `DROP VIEW v` |
| spark error: AMBIGUOUS_LATERAL_COLUMN_ALIAS | 2 | generators-resolution-edge-cases:44 `SELECT 1 as a, explode(array(1, 2, 3)) as a, a * 10`; generators-resolution-edge-cases:46 `SELECT explode(array(1, 2, 3)) as a, 1 as a, a * 10` |
| spark error: CANNOT_UP_CAST_DATATYPE | 2 | view-schema-binding:28 `SELECT * FROM v`; view-schema-binding-config:37 `SELECT * FROM v` |
| ...其余 18 簇 | 24 | |

### s42a P2 (1481 条, 184 簇)

| 簇 | 数量 | 样本 |
|---|---|---|
| dialect error: Column ? cannot be resolved. | 271 | alias-resolution-edge-cases:4 `SELECT col1.field, field FROM VALUES(named_struct('field', 1))`; alias-resolution-edge-cases:5 `SELECT col1.field, field FROM VALUES(map('field', 1))`; alias-resolution-edge-cases:6 `SELECT COUNT(col1) as alias, SUM(col1) + alias FROM t1 GROUP BY ALL` |
| dialect error: Unknown table ?. | 130 | columnresolution:51 `SELECT mydb1.t5.* FROM t5`; cte:39 `SELECT * FROM (   (     WITH cte AS (SELECT 1)     SELECT * FROM cte  `; describe:35 `DESC temp_Data_Source_View` |
| dialect error: [UNRESOLVED_ROUTINE] No matching function with signature: double(varchar). | 90 | array:86 `select array_union(array(0.0, -0.0, DOUBLE("NaN")), array(0.0, -0.0, D`; array:87 `select array_distinct(array(0.0, -0.0, -0.0, DOUBLE("NaN"), DOUBLE("Na`; group-by:82 `SELECT col1, count(*) AS cnt FROM VALUES   (0.0),   (-0.0),   (double(` |
| dialect error: [PARSE_SYNTAX_ERROR] Syntax error at or near ? (no viable alternative at input ?). | 84 | comments:7 `/*   * This is the fourth example of nested bracketed comment. SELECT `; double-quoted-identifiers-enabled:26 `CREATE TEMPORARY VIEW "myview"("c1") AS   WITH "v"("a") AS (SELECT 1) `; double-quoted-identifiers-enabled:27 `SELECT "a1" AS "a2" FROM "myview" AS "atab"("a1")` |
| dialect error: Unknown database ?. | 50 | columnresolution:8 `SELECT i1 FROM mydb1.t1`; columnresolution:10 `SELECT t1.i1 FROM mydb1.t1`; columnresolution:12 `SELECT mydb1.t1.i1 FROM mydb1.t1` |
| dialect error: [UNRESOLVED_ROUTINE] No matching function with signature: smallint(varchar). | 43 | postgreSQL/int2:1 `INSERT INTO INT2_TBL VALUES (smallint(trim('0   ')))`; postgreSQL/int2:2 `INSERT INTO INT2_TBL VALUES (smallint(trim('  1234 ')))`; postgreSQL/int2:3 `INSERT INTO INT2_TBL VALUES (smallint(trim('    -1234')))` |
| dialect error: EXCEPT does not support ALL qualifier. | 30 | except-all:4 `SELECT * FROM tab1 EXCEPT ALL SELECT * FROM tab2`; except-all:5 `SELECT * FROM tab1 MINUS ALL SELECT * FROM tab2`; except-all:6 `SELECT * FROM tab1 EXCEPT ALL SELECT * FROM tab2 WHERE c1 IS NOT NULL` |
| dialect error: [UNRESOLVED_ROUTINE] No matching function with signature: boolean(varchar). | 30 | postgreSQL/boolean:3 `SELECT boolean('t') AS true`; postgreSQL/boolean:4 `SELECT boolean('   f           ') AS `false``; postgreSQL/boolean:5 `SELECT boolean('true') AS true` |
| dialect error: [UNRESOLVED_ROUTINE] No matching function with signature: int(varchar). | 29 | postgreSQL/int2:8 `SELECT '' AS four, i.* FROM INT2_TBL i WHERE i.f1 <> int('0')`; postgreSQL/int2:10 `SELECT '' AS one, i.* FROM INT2_TBL i WHERE i.f1 = int('0')`; postgreSQL/int2:12 `SELECT '' AS two, i.* FROM INT2_TBL i WHERE i.f1 < int('0')` |
| dialect error: [UNRESOLVED_ROUTINE] No matching function with signature: float(int(N)). | 28 | named-function-arguments:4 `create temporary view t2 as select * from values   ('val2a', 6S, 12, 1`; sql-compatibility-functions:9 `SELECT float(1), double(1), decimal(1)`; subquery/in-subquery/in-group-by:1 `create temporary view t2 as select * from values   ("t2a", 6S, 12, 14L` |
| dialect error: ERROR Not support the subquery! | 27 | subquery/exists-subquery/exists-aggregate:11 `SELECT * FROM BONUS WHERE EXISTS(SELECT RANK() OVER (PARTITION BY hire`; subquery/exists-subquery/exists-orderby-limit:5 `SELECT * FROM   emp WHERE  EXISTS (SELECT dept.dept_id                `; subquery/exists-subquery/exists-orderby-limit:6 `SELECT * FROM   emp WHERE  EXISTS (SELECT dept.dept_id                ` |
| dialect error: No matching function with signature: float(decimal(N, N)).. | 26 | array:4 `create temporary view primitive_arrays as select * from values (   arr`; datetime-legacy:153 `select TIMESTAMP_SECONDS(1.23), TIMESTAMP_SECONDS(1.23d), TIMESTAMP_SE`; datetime-legacy:161 `select TIMESTAMP_SECONDS(0.1234567d), TIMESTAMP_SECONDS(FLOAT(0.123456` |
| dialect error: [PARSE_SYNTAX_ERROR] Syntax error at or near ? (mismatched input ? expecting {<EOF>,  | 25 | identifier-clause:129 `SELECT row_number() OVER win FROM VALUES(1) AS T(c1) WINDOW IDENTIFIER`; identifier-clause:130 `SELECT 1 AS IDENTIFIER('col1')`; identifier-clause:144 `ALTER TABLE IDENTIFIER('tab') RENAME TO IDENTIFIER('tab_renamed')` |
| dialect error: INTERSECT does not support ALL qualifier. | 24 | intersect-all:2 `SELECT * FROM tab1 INTERSECT ALL SELECT * FROM tab2`; intersect-all:3 `SELECT * FROM tab1 INTERSECT ALL SELECT * FROM tab1 WHERE k = 1`; intersect-all:4 `SELECT * FROM tab1 WHERE k > 2 INTERSECT ALL SELECT * FROM tab2` |
| dialect error: [UNRESOLVED_ROUTINE] No matching function with signature: float(varchar). | 21 | postgreSQL/float4:6 `SELECT float('NaN')`; postgreSQL/float4:7 `SELECT float('nan')`; postgreSQL/float4:8 `SELECT float('   NAN  ')` |
| dialect error: Expressions in the PARTITION BY clause must not be constant: N (in count(*) OVER (PAR | 20 | typeCoercion/native/windowFrameCoercion:1 `SELECT COUNT(*) OVER (PARTITION BY 1 ORDER BY cast(1 as tinyint)) FROM`; typeCoercion/native/windowFrameCoercion:2 `SELECT COUNT(*) OVER (PARTITION BY 1 ORDER BY cast(1 as smallint)) FRO`; typeCoercion/native/windowFrameCoercion:3 `SELECT COUNT(*) OVER (PARTITION BY 1 ORDER BY cast(1 as int)) FROM t` |
| dialect error: Unknown system variable ?, the most similar variables are {?, ?, ?}. | 18 | sql-path:7 `SET PATH = DEFAULT_PATH`; sql-path:8 `SET PATH = DEFAULT_PATH`; sql-path:10 `SET PATH = SYSTEM_PATH` |
| dialect error: [UNRESOLVED_ROUTINE] No matching function with signature: binary(varchar). | 16 | postgreSQL/strings:2 `SELECT binary('\\xDeAdBeEf')`; postgreSQL/strings:3 `SELECT binary('\\x De Ad Be Ef ')`; postgreSQL/strings:4 `SELECT binary('\\xDe00BeEf')` |
| dialect error: Column ? is ambiguous. | 15 | columnresolution:42 `SELECT t5.i1 FROM t5`; cte:50 `WITH cte AS (SELECT 1 AS id, 'test' AS COLNAME),      cte2 AS (SELECT `; generators-resolution-edge-cases:50 `SELECT explode(array(10, 20)) as col, col FROM (VALUES (42)) AS t(col)` |
| dialect error: [PARSE_SYNTAX_ERROR] Syntax error at or near ? (mismatched input ? expecting {?, ?, ? | 14 | view-with-default-collation:1 `CREATE VIEW v DEFAULT COLLATION UNICODE AS SELECT 'a'`; view-with-default-collation:4 `CREATE VIEW v DEFAULT COLLATION UTF8_LCASE AS SELECT 'a' AS c1`; view-with-default-collation:10 `CREATE VIEW v DEFAULT COLLATION SR_AI_CI AS SELECT c1 FROM t WHERE 'ć'` |
| ...其余 164 簇 | 490 | |

### s42a P3 known (950 条, 231 簇)

| 簇 | 数量 | 样本 |
|---|---|---|
| rows differ: columns 3 != 6 | 81 | change-column:1 `DESC test_change`; change-column:3 `DESC test_change`; change-column:5 `DESC test_change` |
| error class: DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES vs Implicit casting for decimal arithmetic opera | 42 | typeCoercion/native/decimalPrecision:29 `SELECT cast('1' as binary) + cast(1 as decimal(3, 0)) FROM t`; typeCoercion/native/decimalPrecision:30 `SELECT cast('1' as binary) + cast(1 as decimal(5, 0)) FROM t`; typeCoercion/native/decimalPrecision:31 `SELECT cast('1' as binary) + cast(1 as decimal(10, 0)) FROM t` |
| error class: INCOMPATIBLE_COLUMN_TYPE vs Getting analyzing error. Detail message | 42 | except-all:10 `SELECT * FROM tab1 EXCEPT ALL SELECT array(1)`; intersect-all:7 `SELECT * FROM tab1 INTERSECT ALL SELECT array(1), 2`; typeCoercion/native/widenSetOperationTypes:9 `SELECT cast(1 as tinyint) FROM t UNION SELECT cast('2' as binary) FROM` |
| error class: DATATYPE_MISMATCH.DATA_DIFF_TYPES vs Not support cast VARBINARY(-1) to DOUBLE. backend  | 36 | typeCoercion/native/inConversion:9 `SELECT cast(1 as tinyint) in (cast('1' as binary)) FROM t`; typeCoercion/native/inConversion:21 `SELECT cast(1 as smallint) in (cast('1' as binary)) FROM t`; typeCoercion/native/inConversion:33 `SELECT cast(1 as int) in (cast('1' as binary)) FROM t` |
| error class: TABLE_OR_VIEW_NOT_FOUND vs Getting analyzing error. Detail message | 36 | cte:4 `WITH s AS (SELECT 1 FROM s) SELECT * FROM s`; cte:5 `WITH r AS (SELECT (SELECT * FROM r)) SELECT * FROM r`; cte:8 `WITH s1 AS (SELECT 1 FROM s2), s2 AS (SELECT 1 FROM s1) SELECT * FROM ` |
| error class: UNRESOLVED_COLUMN.WITH_SUGGESTION vs Getting analyzing error. Detail message | 32 | columnresolution-negative:18 `SELECT db1.t1.i1 FROM t1, mydb2.t1`; columnresolution-negative:23 `SELECT t1 FROM mydb1.t1`; cte:23 `with cte as (select id as id_alias from t) select id from cte` |
| error class: DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES vs Getting analyzing error. Detail message | 28 | typeCoercion/native/decimalPrecision:469 `SELECT pmod(cast('1' as binary), cast(1 as decimal(3, 0))) FROM t`; typeCoercion/native/decimalPrecision:470 `SELECT pmod(cast('1' as binary), cast(1 as decimal(5, 0))) FROM t`; typeCoercion/native/decimalPrecision:471 `SELECT pmod(cast('1' as binary), cast(1 as decimal(10, 0))) FROM t` |
| error class: CAST_INVALID_INPUT vs UNRESOLVED_ROUTINE | 24 | postgreSQL/boolean:6 `SELECT boolean('test') AS error`; postgreSQL/boolean:8 `SELECT boolean('foo') AS error`; postgreSQL/boolean:11 `SELECT boolean('yeah') AS error` |
| error class: DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES vs Getting analyzing error from line 1, column 7 | 24 | typeCoercion/native/decimalPrecision:559 `SELECT cast('1' as binary) = cast(1 as decimal(10, 0)) FROM t`; typeCoercion/native/decimalPrecision:560 `SELECT cast('1' as binary) = cast(1 as decimal(20, 0)) FROM t`; typeCoercion/native/decimalPrecision:601 `SELECT cast(1 as decimal(3, 0))  = cast('1' as binary) FROM t` |
| error class: DATATYPE_MISMATCH.BINARY_OP_WRONG_TYPE vs DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES | 24 | datetime-legacy:213 `select timestamp'2011-11-11 11:11:11' + '1'`; datetime-legacy:214 `select '1' + timestamp'2011-11-11 11:11:11'`; timestamp:111 `select timestamp'2011-11-11 11:11:11' + '1'` |
| rows differ: == Physical Plan == != EXECUTE IN FE | 24 | explain:7 `EXPLAIN FORMATTED   SELECT key, max(val)    FROM   explain_temp1    WH`; explain:8 `EXPLAIN FORMATTED   SELECT key, max(val)   FROM explain_temp1   WHERE `; explain:9 `EXPLAIN FORMATTED   SELECT key, val FROM explain_temp1 WHERE key > 0  ` |
| error class: AMBIGUOUS_REFERENCE vs Getting analyzing error. Detail message | 23 | columnresolution-negative:8 `SELECT i1 FROM t1, mydb1.t1`; columnresolution-negative:9 `SELECT t1.i1 FROM t1, mydb1.t1`; columnresolution-negative:10 `SELECT mydb1.t1.i1 FROM t1, mydb1.t1` |
| error class: DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES vs Getting analyzing error from line 1, column 7 | 20 | typeCoercion/native/decimalPrecision:645 `SELECT cast('1' as binary) <=> cast(1 as decimal(3, 0)) FROM t`; typeCoercion/native/decimalPrecision:646 `SELECT cast('1' as binary) <=> cast(1 as decimal(5, 0)) FROM t`; typeCoercion/native/decimalPrecision:823 `SELECT cast('1' as binary) <= cast(1 as decimal(10, 0)) FROM t` |
| error class: DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE vs UNRESOLVED_ROUTINE | 15 | generators:41 `SELECT inline(1)`; generators:42 `SELECT inline(array(1, 'a'))`; generators:43 `SELECT inline(struct(1, 'a'))` |
| error class: INVALID_TYPED_LITERAL vs Getting syntax error from line 1, column 7 to line 1, column 1 | 15 | date:2 `select date '2020-01-01中文'`; datetime-legacy:2 `select date '2020-01-01中文'`; literals:35 `select date 'mar 11 2016'` |
| error class: DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE vs Getting analyzing error. Detail message | 14 | array:62 `select array_compact(id) from values (1) as t(id)`; generators:6 `SELECT explode(struct(1, 'a', 2, 'b'))`; generators:7 `SELECT explode(1)` |
| error class: ORDER_BY_POS_OUT_OF_RANGE vs Getting analyzing error. Detail message | 13 | order-by-ordinal:5 `select * from data order by 0`; order-by-ordinal:6 `select * from data order by -1`; order-by-ordinal:7 `select * from data order by 3` |
| rows differ: columns 1 != 4 | 11 | charvarchar:15 `show create table char_view`; show-create-table:33 `SHOW CREATE TABLE view_SPARK_30302`; show-create-table:37 `SHOW CREATE TABLE view_SPARK_30302` |
| error class: ARITHMETIC_OVERFLOW vs UNRESOLVED_ROUTINE | 9 | postgreSQL/int4:21 `SELECT '' AS five, i.f1, i.f1 * smallint('2') AS x FROM INT4_TBL i`; postgreSQL/int4:23 `SELECT '' AS five, i.f1, i.f1 * int('2') AS x FROM INT4_TBL i`; postgreSQL/int4:25 `SELECT '' AS five, i.f1, i.f1 + smallint('2') AS x FROM INT4_TBL i` |
| error class: DATATYPE_MISMATCH.BINARY_OP_WRONG_TYPE vs Getting analyzing error. Detail message | 9 | typeCoercion/native/division:105 `SELECT cast('1' as binary) / cast('1' as binary) FROM t`; typeCoercion/native/promoteStrings:69 `SELECT pmod('1', cast('1' as binary))                        FROM t`; typeCoercion/native/promoteStrings:70 `SELECT pmod('1', cast(1 as boolean))                         FROM t` |
| ...其余 211 簇 | 428 | |

### s42a unsupported (3132 条, 419 簇)

| 簇 | 数量 | 样本 |
|---|---|---|
| unsupported: INTERVAL value outside of date +/- interval | 382 | cast:42 `SELECT CAST(interval 3 month 1 hour AS string)`; cast:43 `SELECT CAST(interval 3 year 1 month AS string)`; cast:44 `SELECT CAST(interval 3 day 1 second AS string)` |
| unsupported: NATURAL JOIN | 200 | join-lateral:17 `SELECT * FROM t1 NATURAL JOIN LATERAL (SELECT c1 + c2 AS c2)`; join-lateral:149 `WITH nj1(k, v1) AS (VALUES (1, 'a')),      nj2(k, v2) AS (VALUES (1, '`; join-lateral:150 `WITH nj1(k, v1) AS (VALUES (1, 'a')),      nj2(k, v2) AS (VALUES (1, '` |
| unsupported: function make_timestamp | 112 | datetime-legacy:109 `SELECT make_timestamp(2021, 07, 11, 6, 30, 45.678)`; datetime-legacy:110 `SELECT make_timestamp(2021, 07, 11, 6, 30, 45.678, 'CET')`; datetime-legacy:111 `SELECT make_timestamp(2021, 07, 11, 6, 30, 60.007)` |
| unsupported: table valued function range | 98 | cte:17 `SELECT count(*) FROM (   WITH q1(x) AS (SELECT random() FROM range(1, `; cte-legacy:3 `SELECT (   WITH unreferenced AS (SELECT id)   SELECT 1 ) FROM range(1)`; cte-legacy:4 `SELECT (   WITH unreferenced AS (SELECT 1)   SELECT id ) FROM range(1)` |
| unsupported: LATERAL | 88 | join-lateral:4 `SELECT * FROM t1, LATERAL (SELECT c1)`; join-lateral:5 `SELECT * FROM t1, LATERAL (SELECT c1 FROM t2)`; join-lateral:6 `SELECT * FROM t1, LATERAL (SELECT t1.c1 FROM t2)` |
| unsupported: IDENTIFIER(...) reference | 86 | identifier-clause:11 `INSERT INTO IDENTIFIER('ta' || 'b') VALUES(1)`; identifier-clause:12 `DELETE FROM IDENTIFIER('ta' || 'b') WHERE 1=0`; identifier-clause:13 `UPDATE IDENTIFIER('ta' || 'b') SET c1 = 2` |
| unsupported: LATERAL join | 85 | join-lateral:14 `SELECT * FROM t1 JOIN LATERAL (SELECT c1 + c2 AS c3) ON c2 = c3`; join-lateral:15 `SELECT * FROM t1 LEFT JOIN LATERAL (SELECT c1 + c2 AS c3) ON c2 = c3`; join-lateral:16 `SELECT * FROM t1 CROSS JOIN LATERAL (SELECT c1 + c2 AS c3)` |
| unsupported: TypeConstructor [TIME'?'] | 79 | csv-functions:23 `select to_csv(named_struct('time', TIME'14:30:45'))`; csv-functions:24 `select to_csv(named_struct('time', TIME'14:30:45.123456'))`; csv-functions:25 `select to_csv(named_struct('time', TIME'14:30:45.123456'), map('timeFo` |
| unsupported: function mask | 67 | mask-functions:0 `SELECT mask('AbCD123-@$#')`; mask-functions:1 `SELECT mask('AbCD123-@$#', 'Q')`; mask-functions:2 `SELECT mask('AbCD123-@$#', 'Q', 'q')` |
| unsupported: function from_json | 57 | date:76 `select from_json('{"d":"26/October/2015"}', 'd Date', map('dateFormat'`; datetime-legacy:76 `select from_json('{"d":"26/October/2015"}', 'd Date', map('dateFormat'`; datetime-legacy:223 `select from_json('{"t":"26/October/2015"}', 't Timestamp', map('timest` |
| unsupported: EXECUTE IMMEDIATE. | 52 | identifier-clause:185 `EXECUTE IMMEDIATE 'SELECT IDENTIFIER(:tab \'b\').c1 FROM VALUES(1) AS `; identifier-clause:186 `EXECUTE IMMEDIATE 'SELECT IDENTIFIER(:col1 ''.c2'') FROM VALUES(named_`; identifier-clause:190 `EXECUTE IMMEDIATE 'SELECT IDENTIFIER(:prefix ''1''), IDENTIFIER(:prefi` |
| unsupported: TypeConstructor [interval '?'] | 44 | interval:23 `select interval '2 seconds' / 0`; interval:24 `select interval '2 seconds' / null`; interval:25 `select interval '2 seconds' * null` |
| unsupported: DISTINCT aggregate with FILTER | 42 | group-by-filter:10 `SELECT COUNT(DISTINCT id) FILTER (WHERE date_format(hiredate, "yyyy-MM`; group-by-filter:11 `SELECT COUNT(DISTINCT id), COUNT(DISTINCT id) FILTER (WHERE date_forma`; group-by-filter:12 `SELECT COUNT(DISTINCT id) FILTER (WHERE hiredate = to_timestamp("2001-` |
| unsupported: function uniform | 41 | random:10 `SELECT uniform(0, 1, 0) AS result`; random:11 `SELECT uniform(0, 10, 0) AS result`; random:12 `SELECT uniform(0L, 10L, 0) AS result` |
| unsupported: TRANSFORM ... USING | 39 | transform:3 `SELECT TRANSFORM(a) USING 'cat' AS (a) FROM t`; transform:4 `SELECT a, b, decode(c, 'UTF-8'), d, e, f, g, h, i, j, k, l FROM (   SE`; transform:5 `SELECT a, b, decode(c, 'UTF-8'), d, e, f, g, h, i, j, k, l FROM (   SE` |
| unsupported: function from_xml | 37 | binary:6 `SELECT from_xml(          to_xml(named_struct('name', binary('Eason'),`; binary:7 `SELECT from_xml(          to_xml(named_struct('name', binary('Eason'),`; binary_base64:6 `SELECT from_xml(          to_xml(named_struct('name', binary('Eason'),` |
| unsupported: function try_to_binary | 35 | try-string-functions:0 `select try_to_binary('', 'base64')`; try-string-functions:1 `select try_to_binary('  ', 'base64')`; try-string-functions:2 `select try_to_binary(' ab cd ', 'base64')` |
| unsupported: function try_make_timestamp | 28 | datetime-legacy:144 `SELECT try_make_timestamp(make_date(2021, 07, 11))`; datetime-legacy:145 `SELECT try_make_timestamp(make_date(2021, 07, 11), make_time(6, 30, 45`; datetime-legacy:146 `SELECT try_make_timestamp(make_date(2021, 07, 11), make_time(6, 30, 45` |
| unsupported: COLLATE. | 27 | listagg-collations:0 `SELECT listagg(c1) WITHIN GROUP (ORDER BY c1 COLLATE utf8_binary) FROM`; listagg-collations:1 `WITH t(c1) AS (SELECT listagg(DISTINCT col1 COLLATE utf8_binary) FROM `; listagg-collations:3 `SELECT lower(listagg(c1) WITHIN GROUP (ORDER BY c1 COLLATE utf8_lcase)` |
| unsupported: vector_norm. | 27 | vector-norm:0 `SELECT vector_norm(array(3.0F, 4.0F))`; vector-norm:1 `SELECT vector_norm(array(3.0F, 4.0F), 2.0F)`; vector-norm:2 `SELECT vector_norm(array(3.0F, 4.0F), 1.0F)` |
| ...其余 399 簇 | 1506 | |

### s42a blocked (761 条, 119 簇)

| 簇 | 数量 | 样本 |
|---|---|---|
| blocked by extract:0 | 70 | failed statement `CREATE TEMPORARY VIEW t AS select '2011-05-06 07:08:09.1234567' as c, to_timestamp_ntz('20`; blocked: extract:1 `select extract(year from c), extract(year from ntz), extract(year from`; extract:7 `select extract(quarter from c), extract(quarter from ntz) from t`; extract:9 `select extract(month from c), extract(month from ntz), extract(month f` |
| blocked by view-with-default-collation:1 | 48 | failed statement `CREATE VIEW v DEFAULT COLLATION UNICODE AS SELECT 'a'`; blocked: view-with-default-collation:2 `SELECT * FROM v`; view-with-default-collation:5 `SELECT COUNT(*) FROM v WHERE c1 = 'A'`; view-with-default-collation:11 `SELECT COUNT(*) FROM v` |
| blocked by postgreSQL/int8:1 | 39 | failed statement `INSERT INTO INT8_TBL VALUES(bigint(trim('  123   ')),bigint(trim('  456')))`; blocked: postgreSQL/int8:6 `SELECT * FROM INT8_TBL`; postgreSQL/int8:7 `SELECT * FROM INT8_TBL WHERE q2 = 4567890123456789`; postgreSQL/int8:8 `SELECT * FROM INT8_TBL WHERE q2 <> 4567890123456789` |
| blocked by subquery/scalar-subquery/scalar-subquery-predicate:4 | 39 | failed statement `create temporary view t1 as select * from values   ('val1a', 6S, 8, 10L, float(15.0), 20D,`; blocked: subquery/scalar-subquery/scalar-subquery-predicate:7 `SELECT t1a, t1b FROM   t1 WHERE  t1c = (SELECT max(t2c)               `; subquery/scalar-subquery/scalar-subquery-predicate:8 `SELECT t1a, t1d, t1f FROM   t1 WHERE  t1c = (SELECT max(t2c)          `; subquery/scalar-subquery/scalar-subquery-predicate:9 `SELECT t1a, t1h FROM   t1 WHERE  t1c = (SELECT max(t2c)               ` |
| blocked by subquery/in-subquery/in-limit:0 | 33 | failed statement `create temporary view t1 as select * from values   ("val1a", 6S, 8, 10L, float(15.0), 20D,`; blocked: subquery/in-subquery/in-limit:3 `SELECT * FROM   t1 WHERE  t1a IN (SELECT t2a                FROM   t2 `; subquery/in-subquery/in-limit:4 `SELECT * FROM   t1 WHERE  t1a IN (SELECT t2a                FROM   t2 `; subquery/in-subquery/in-limit:5 `SELECT * FROM   t1 WHERE  t1a IN (SELECT t2a                FROM   t2 ` |
| blocked by postgreSQL/float8:0 | 31 | failed statement `CREATE TABLE FLOAT8_TBL(f1 double) USING parquet`; blocked: postgreSQL/float8:1 `INSERT INTO FLOAT8_TBL VALUES (double('    0.0   '))`; postgreSQL/float8:2 `INSERT INTO FLOAT8_TBL VALUES (double('1004.30  '))`; postgreSQL/float8:3 `INSERT INTO FLOAT8_TBL VALUES (double('   -34.84'))` |
| blocked by datetime-formatting-legacy:0 | 29 | failed statement `create temporary view v as select col from values  (timestamp '1582-06-01 11:33:33.123UTC+`; blocked: datetime-formatting-legacy:1 `select col, date_format(col, 'G GG GGG GGGG'), to_char(col, 'G GG GGG `; datetime-formatting-legacy:2 `select col, date_format(col, 'y yy yyy yyyy yyyyy yyyyyy'), to_char(co`; datetime-formatting-legacy:3 `select col, date_format(col, 'q qq'), to_char(col, 'q qq'), to_varchar` |
| blocked by datetime-formatting:0 | 29 | failed statement `create temporary view v as select col from values  (timestamp '1582-06-01 11:33:33.123UTC+`; blocked: datetime-formatting:1 `select col, date_format(col, 'G GG GGG GGGG'), to_char(col, 'G GG GGG `; datetime-formatting:2 `select col, date_format(col, 'y yy yyy yyyy yyyyy yyyyyy'), to_char(co`; datetime-formatting:3 `select col, date_format(col, 'q qq'), to_char(col, 'q qq'), to_varchar` |
| blocked by subquery/in-subquery/in-group-by:0 | 23 | failed statement `create temporary view t1 as select * from values   ("t1a", 6S, 8, 10L, float(15.0), 20D, 2`; blocked: subquery/in-subquery/in-group-by:3 `SELECT t1a,        Avg(t1b) FROM   t1 WHERE  t1a IN (SELECT t2a       `; subquery/in-subquery/in-group-by:4 `SELECT t1a,        Max(t1b) FROM   t1 WHERE  t1b IN (SELECT t2b       `; subquery/in-subquery/in-group-by:5 `SELECT t1a,        t1b FROM   t1 WHERE  t1c IN (SELECT t2c            ` |
| blocked by subquery/scalar-subquery/scalar-subquery-select:0 | 19 | failed statement `create temporary view t1 as select * from values   ('val1a', 6S, 8, 10L, float(15.0), 20D,`; blocked: subquery/scalar-subquery/scalar-subquery-select:3 `SELECT (SELECT min(t3d) FROM t3) min_t3d,        (SELECT max(t2h) FROM`; subquery/scalar-subquery/scalar-subquery-select:4 `SELECT   t1a, count(*) FROM     t1 WHERE    t1c IN (SELECT   (SELECT m`; subquery/scalar-subquery/scalar-subquery-select:5 `SELECT (SELECT min(t3d) FROM t3) min_t3d,        null FROM   t1 WHERE ` |
| blocked by postgreSQL/float4:0 | 18 | failed statement `CREATE TABLE FLOAT4_TBL (f1  float) USING parquet`; blocked: postgreSQL/float4:1 `INSERT INTO FLOAT4_TBL VALUES (float('    0.0'))`; postgreSQL/float4:2 `INSERT INTO FLOAT4_TBL VALUES (float('1004.30   '))`; postgreSQL/float4:3 `INSERT INTO FLOAT4_TBL VALUES (float('     -34.84    '))` |
| blocked by subquery/in-subquery/in-set-operations:0 | 17 | failed statement `create temporary view t1 as select * from values   ("val1a", 6S, 8, 10L, float(15.0), 20D,`; blocked: subquery/in-subquery/in-set-operations:9 `SELECT DISTINCT(t1a),        t1b,        t1c,        t1d FROM   t1 WHE`; subquery/in-subquery/in-set-operations:10 `SELECT t1a,        t1b,        t1c FROM   t1 WHERE  t1b IN (SELECT t2b`; subquery/in-subquery/in-set-operations:11 `SELECT t1a,        t1b,        t1c FROM   t1 WHERE  t1h IN (SELECT t2h` |
| blocked by subquery/in-subquery/in-order-by:0 | 15 | failed statement `create temporary view t1 as select * from values   ("val1a", 6S, 8, 10L, float(15.0), 20D,`; blocked: subquery/in-subquery/in-order-by:3 `SELECT * FROM   t1 WHERE  t1a IN (SELECT t2a                FROM   t2)`; subquery/in-subquery/in-order-by:4 `SELECT t1a FROM   t1 WHERE  t1b IN (SELECT t2b                FROM   t`; subquery/in-subquery/in-order-by:5 `SELECT t1a,        t1b FROM   t1 WHERE  t1c IN (SELECT t2c            ` |
| blocked by subquery/subquery-nested-data:2 | 15 | failed statement `create table x(xm map<int, int>, x2 int) using parquet`; blocked: subquery/subquery-nested-data:3 `insert into x values (map(1, 2), 3), (map(1, 4), 5), (map(2, 3), 4), (`; subquery/subquery-nested-data:6 `select * from x where (select sum(y2) from y where xm[1] = ym[1]) > 2`; subquery/subquery-nested-data:7 `select * from x where exists (select * from y where xm[1] = ym[1])` |
| blocked by typeCoercion/native/mapZipWith:0 | 15 | failed statement `CREATE TEMPORARY VIEW various_maps AS SELECT * FROM VALUES (   map(true, false),   map(2Y,`; blocked: typeCoercion/native/mapZipWith:1 `SELECT map_zip_with(tinyint_map, smallint_map, (k, v1, v2) -> struct(k`; typeCoercion/native/mapZipWith:2 `SELECT map_zip_with(smallint_map, int_map, (k, v1, v2) -> struct(k, v1`; typeCoercion/native/mapZipWith:3 `SELECT map_zip_with(int_map, bigint_map, (k, v1, v2) -> struct(k, v1, ` |
| blocked by show-create-table:3 | 14 | failed statement `CREATE TABLE tbl (a INT, b STRING, c INT) USING parquet OPTIONS ('a' 1, 'password' = 'pass`; blocked: show-create-table:4 `SHOW CREATE TABLE tbl`; show-create-table:5 `DROP TABLE tbl`; show-create-table:7 `SHOW CREATE TABLE tbl` |
| blocked by metadata_column_resolution:3 | 13 | failed statement `CREATE TABLE t2(id INT, category STRING, amount BIGINT) USING CSV`; blocked: metadata_column_resolution:29 `SELECT t1.id, t2.category, t1._metadata.file_name FROM t1 JOIN t2 ON t`; metadata_column_resolution:30 `SELECT t1.id, t1._metadata.file_name, t2._metadata.file_name FROM t1 J`; metadata_column_resolution:31 `SELECT t1.id, t1._metadata.row_index, t2._metadata.row_index FROM t1 J` |
| blocked by subquery/in-subquery/in-null-semantics:2 | 10 | failed statement `create table t(c int) using json`; blocked: subquery/in-subquery/in-null-semantics:3 `insert into t values (1), (null)`; subquery/in-subquery/in-null-semantics:8 `select c, c in (select e from t_empty) from t`; subquery/in-subquery/in-null-semantics:10 `select c, c not in (select e from t_empty) from t` |
| blocked by subquery/in-subquery/in-with-cte:0 | 10 | failed statement `create temporary view t1 as select * from values   ("val1a", 6S, 8, 10L, float(15.0), 20D,`; blocked: subquery/in-subquery/in-with-cte:3 `WITH cte1      AS (SELECT t1a,                 t1b          FROM   t1 `; subquery/in-subquery/in-with-cte:4 `WITH cte1 AS (        SELECT t1a,               t1b        FROM   t1) `; subquery/in-subquery/in-with-cte:5 `WITH cte1 AS (        SELECT t1a,               t1b,               t1c` |
| blocked by view-with-default-collation:8 | 10 | failed statement `CREATE TABLE t (c1 STRING COLLATE UTF8_LCASE)`; blocked: view-with-default-collation:9 `INSERT INTO t VALUES ('a'), ('A')`; view-with-default-collation:16 `INSERT INTO t VALUES ('ć'), ('č')`; view-with-default-collation:23 `INSERT INTO t VALUES ('ć'), ('č')` |
| ...其余 99 簇 | 264 | |

### s42a tool (278 条, 6 簇)

| 簇 | 数量 | 样本 |
|---|---|---|
| skipped: names a database/catalog | 123 | columnresolution:0 `CREATE DATABASE mydb1`; columnresolution:3 `CREATE DATABASE mydb2`; columnresolution:53 `DROP DATABASE mydb1 CASCADE` |
| skipped: qualified name in DDL/DML | 80 | change-column:25 `ALTER TABLE global_temp.global_temp_view CHANGE a TYPE INT`; change-column:27 `DROP VIEW global_temp.global_temp_view`; columnresolution-views:16 `DROP VIEW global_temp.view1` |
| skipped: switches database | 57 | columnresolution:1 `USE mydb1`; columnresolution:4 `USE mydb2`; columnresolution:6 `USE mydb1` |
| skipped: temporary function | 16 | identifier-clause:70 `CREATE FUNCTION IDENTIFIER('ident.' || 'myDoubleAvg') AS 'test.org.apa`; identifier-clause:75 `CREATE TEMPORARY FUNCTION IDENTIFIER('my' || 'DoubleAvg') AS 'test.org`; identifier-clause:104 `CREATE TEMPORARY FUNCTION IDENTIFIER('default.my' || 'DoubleAvg') AS '` |
| rows differ: 1000.000000000000000000 != 1000.000000000000000 | 1 | decimalArithmeticOperations:31 `select id, a*10, b/10 from decimals_test order by id` |
| rows differ: 1012345678901234567890123456 != 1012345678901234567890123456 | 1 | decimalArithmeticOperations:53 `select 1.0123456789012345678901234567890123456e31BD / 10.0` |

