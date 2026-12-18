## 2026-12-18 16:56 读 N1:第 31 批开工(R0 工具与基线)
- 状态:进行中
- 进度百分比:0%,当前步骤:R0 第 1 步(期望文件格式与 replay.py --check/--update-expected/--prune-expected,单测先红后绿)
- 做了:读 notes-b30 N1、PROMPT-b31.md、batch31-spark-sqltests-port.md、README 每批共同门禁/减少返工、cycle.sh 头部、audit-b27 第 2 节、audit-b28 第 2–3 节、b31-assess 基线(四模式文件/语句数核对:s35 241 文件 11180 条、s35a 22/1280、s42 21/1523、s42a 328/17761)
- 下一步:R0 s1 写期望文件格式与 CLI 的单测(先红)→ 实现 → 绿;再 s2 classify.py + 聚类报告; s3 cycle.sh replay-check 与四模式并行入口、gate-b30/b-check.py 改调 --check; s4 生成四模式期望文件并四模式 replay-check RESULT: PASS → STOP 等需求负责人审查
- 需要决定:无(N1 说 Q1–Q3 由需求负责人在 R0 结束前给结论)
- 已读 notes 到:N1
## 2026-12-18 17:03 R0 第 1–3 步完成:期望工具/classify/replay-check 已写并单测绿;开始重跑四模式基线
- 状态:进行中
- 进度百分比:35%,当前步骤:R0 s4 在 b30rc1 上重跑四模式全量基线(s35 & s42a 并行,再 s35a & s42 并行,后台)
- 做了:
  1. 新增 `tools/spark-compat/sqltest/expected.py`:期望 TSV(列 file,idx,sha1,occ,category,kind,reason,spark,sr;键=(file,sha1,occ),重复语句按出现次数区分;spark 摘要含 sha1/首行用于 DRIFT),`check_results`(PASS/FAIL/STALE/DRIFT)、`update_expected_file`(只追加 todo)、`prune_expected_file`、`validate_expected`
  2. `replay.py` 新参数 `--check <expected.tsv>` / `--update-expected` / `--prune-expected`(互斥),输出 CHECK/FAIL/STALE/DRIFT 与 `RESULT: PASS|FAIL`,失败 rc=1;修复已知局限:parse_golden 只按 LF 切分保留原始 \r/\n,新增 `same_raw_output` 回退(含换行字符串的 golden 输出与 SR 行原文比较),`unescape` 加 `\r`
  3. 新增 `tools/spark-compat/sqltest/classify.py`:OOS 目录按计划第 2 节标 `oos:<功能>`;match / P0(rows differ,row order→open:P0) / P1(runs where Spark raises→open:P1) / P2(raises where Spark returns rows→open:P2) / P3(error class differs→known:error-class) / unsupported→`unsupported:docs-unsupported` / skipped→`tool:skipped-<原因>` / 纯数值或时间戳显示精度差异→`tool:float-or-decimal-display`;聚类报告与 `R0-p0p1.tsv` 生成
  4. 单测:`test_expected.py` + `test_classify.py` 共 31 个测试全绿(先红后绿;样本含 b31-assess 真实行与重复语句)
  5. `cycle.sh` 新增 `replay-check <模式> [--files] [--out]` 与四模式并行入口 `replay-check-all [--files] [--out]`(先 s35 & s42a 并行、再 s35a & s42 并行;默认输出 `<树>/<PLAN>/b31/replay-check/<模式>.check.log`;`bash -n` 通过);`gate-b30/b-check.py` 回放段改读 `.check.log` 的 `RESULT: PASS`(旧子集 summary 只作参考)
  6. 启动四模式全量基线重跑(`cycle.sh replay <mode> '*'` 结果写 `P/b31/replay-baseline/`,以新工具结果生成期望)
- 下一步:基线完成 → `classify.py` 生成 `tools/spark-compat/sqltest/expected/{s35,s35a,s42,s42a}.tsv` 与 `P/b31/R0-clusters.md`、`P/b31/R0-p0p1.tsv` → `cycle.sh replay-check-all` 验证四模式 `RESULT: PASS` → STOP 贴聚类摘要与 P0/P1 清单
- 需要决定:无
- 已读 notes 到:N1
## 2026-12-18 17:11 四模式基线重跑完成,已生成期望与聚类报告;replay-check-all 重跑中
- 状态:进行中
- 进度百分比:70%,当前步骤:R0 s4 `cycle.sh replay-check-all` 四模式校验(后台)
- 做了:四模式全量基线重跑完成(s35/s42a 一轮, s35a/s42 一轮, rc 均 0):TOTAL 与 b31-assess 一致(s35 5957/2146/1907/1170,s35a 607/144/510/19,s42 702/161/645/15,s42a 7113/3643/5022/1983);`classify.py` 生成 `tools/spark-compat/sqltest/expected/{s35,s35a,s42,s42a}.tsv`(共 31744 行,validated 无 todo)与 `P/b31/R0-clusters.md`、`P/b31/R0-p0p1.tsv`(1618 条);首次 replay-check-all 因期望文件检查在 compat_sync 之前而 STOP(已改顺序:compat_sync/sc_ready 先,再检查 hpdev 期望文件);重新启动
- 下一步:等 replay-check-all 四模式 `RESULT: PASS` → 在 progress 贴聚类报告摘要与 P0/P1 清单 → STOP 等需求负责人审查
- 需要决定:无
- 已读 notes 到:N1
## 2026-12-18 17:18 R0 第 5 步 STOP:期望工具/四模式期望文件/聚类报告完成,等需求负责人审查
- 状态:暂停(STOP)
- 进度百分比:100%(R0),当前步骤:R0 第 5 步,等需求负责人审查
- 做了:
  1. 期望工具(`tools/spark-compat/sqltest/expected.py`, `replay.py --check/--update-expected/--prune-expected`,键 `(file,sha1,occ)`),新换行修复(parse_golden 只按 LF 切行保留原始 \r/\n + same_raw_output 回退);单测 `test_expected.py`(22 个) + `test_classify.py`(9 个) 共 31 个全绿(先红后绿);样本取自 b31-assess 真实 jsonl 行
  2. `classify.py`(OOS 按计划第 2 节标 `oos:<功能>`;P0 rows/row order→open:P0,P1→open:P1,P2→open:P2,P3→known:error-class,unsupported→unsupported:docs-unsupported,skipped→tool:skipped-<原因>,纯数值/时间戳显示精度→tool:float-or-decimal-display);生成聚类报告 `P/b31/R0-clusters.md` 与完整 P0/P1 逐条清单 `P/b31/R0-p0p1.tsv`(1618 条)
  3. `cycle.sh` 新子命令 `replay-check <模式> [--files] [--out]` 与四模式并行入口 `replay-check-all [--files] [--out]`(先 s35&s42a、再 s35a&s42,输出 `P/b31/replay-check/<模式>.check.log`);`gate-b30/b-check.py` 回放段改读 `.check.log` 的 `RESULT: PASS`(旧子集 summary 仅参考;用 b30 harness 结果 + 新 replay-check 日志验证 `GATE B PASS`)
  4. 在 b30rc1 上生成四模式期望文件 `tools/spark-compat/sqltest/expected/{s35,s35a,s42,s42a}.tsv`(31744 行,validate 无 todo);`cycle.sh replay-check-all` 四模式全 `RESULT: PASS`(passed/oos: s35 10343/837,s35a 1280/0,s42 1523/0,s42a 13914/3847;failed=0 stale=0 drift=0)
- 下一步:等需求负责人审查 R0;通过后按轮次 R1 开始(分诊与修复)
- 需要决定:Q1–Q3 结论(R0 结束前由需求负责人在 notes 给出);另请确认期望分类口径:known:error-class / unsupported:docs-unsupported 的文档锚点在后续轮补 docs/en;`tool:float-or-decimal-display` 归类
- 已读 notes 到:N1

聚类报告摘要(每模式每类数量/簇数；每类仅列前 5 簇样本;全文见 P/b31/R0-clusters.md;P0/P1 逐条清单见 P/b31/R0-p0p1.tsv):

## s35
total=11180, in-scope=10343, oos=837; match=5751, P0=295, P1=378, P2=878, P3 known=574, unsupported=1861, tool=606
### s35 P0 (295 条, 89 簇)
| rows differ: columns 3 != 6 | 57 | change-column:1 `DESC test_change`; change-column:3 `DESC test_change`; change-column:5 `DESC test_change` |
| rows differ: == Physical Plan == != EXECUTE IN FE | 24 | explain:7 `EXPLAIN FORMATTED   SELECT key, max(val)    FROM   explain_temp1    WH`; explain:8 `EXPLAIN FORMATTED   SELECT key, max(val)   FROM explain_temp1   WHERE `; explain:9 `EXPLAIN FORMATTED   SELECT key, val FROM explain_temp1 WHERE key > 0  ` |
| rows differ: rows 5 != 0 | 22 | postgreSQL/int2:6 `SELECT '' AS five, * FROM INT2_TBL`; postgreSQL/int4:6 `SELECT '' AS five, * FROM INT4_TBL`; postgreSQL/int8:6 `SELECT * FROM INT8_TBL` |
| rows differ: rows 1 != 0 | 18 | charvarchar:52 `select c7, c8, v, s from char_tbl4 where c7 = 'NetEase               '`; columnresolution:43 `SELECT t5.t5.i1 FROM t5`; postgreSQL/boolean:63 `SELECT '' AS `False`, f1    FROM BOOLTBL1    WHERE f1 IS FALSE` |
| rows differ: false != 1 | 10 | typeCoercion/native/binaryComparison:244 `SELECT ' ' < X'001F' FROM t`; typeCoercion/native/binaryComparison:245 `SELECT ' ' <= X'001F' FROM t`; typeCoercion/native/inConversion:56 `SELECT cast(1 as float) in (cast(1 as string)) FROM t` |
### s35 P1 (378 条, 29 簇)
| spark error: DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES | 147 | interval:155 `select interval '2' year + '3-3'`; interval:160 `select interval '2' year + str from interval_view`; interval:169 `select 1 + interval '2' month` |
| spark error: DATATYPE_MISMATCH.DATA_DIFF_TYPES | 90 | typeCoercion/native/inConversion:10 `SELECT cast(1 as tinyint) in (cast(1 as boolean)) FROM t`; typeCoercion/native/inConversion:11 `SELECT cast(1 as tinyint) in (cast('2017-12-11 09:30:00.0' as timestam`; typeCoercion/native/inConversion:12 `SELECT cast(1 as tinyint) in (cast('2017-12-11 09:30:00' as date)) FRO` |
| spark error: DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE | 45 | date:33 `select date_add('2011-11-11', 1L)`; date:34 `select date_add('2011-11-11', 1.0)`; date:35 `select date_add('2011-11-11', 1E1)` |
| spark error: INCOMPATIBLE_COLUMN_TYPE | 30 | typeCoercion/native/widenSetOperationTypes:10 `SELECT cast(1 as tinyint) FROM t UNION SELECT cast(2 as boolean) FROM `; typeCoercion/native/widenSetOperationTypes:22 `SELECT cast(1 as smallint) FROM t UNION SELECT cast(2 as boolean) FROM`; typeCoercion/native/widenSetOperationTypes:34 `SELECT cast(1 as int) FROM t UNION SELECT cast(2 as boolean) FROM t` |
| spark error: CONVERSION_INVALID_INPUT | 9 | string-functions:144 `select to_binary(' ab cdef= = ', 'base64')`; string-functions:146 `select to_binary('a', 'base64')`; string-functions:147 `select to_binary('a?', 'base64')` |
### s35 P2 (878 条, 56 簇)
| dialect error: ERROR Getting analyzing error from line N, column N to line N, column N. Detail messa | 350 | array:78 `select array_union(array(0.0, -0.0, DOUBLE("NaN")), array(0.0, -0.0, D`; array:79 `select array_distinct(array(0.0, -0.0, -0.0, DOUBLE("NaN"), DOUBLE("Na`; count:14 `SELECT count() FROM testData` |
| dialect error: ERROR Getting analyzing error. Detail message: Column '?' cannot be resolved. | 120 | cte:28 `select   (WITH q AS (select T.x) select * from q) from (select 1 x, 2 `; group-analytics:24 `SELECT course, year, grouping__id FROM courseSales GROUP BY CUBE(cours`; group-analytics:28 `SELECT course, year FROM courseSales GROUP BY CUBE(course, year) HAVIN` |
| dialect error: ERROR Getting syntax error from line N, column N to line N, column N. Detail message: | 45 | datetime-formatting:0 `create temporary view v as select col from values  (timestamp '1582-06`; datetime-formatting:10 `select col, date_format(col, 'DD') from v where col = timestamp '2100-`; datetime-formatting-legacy:0 `create temporary view v as select col from values  (timestamp '1582-06` |
| dialect error: ERROR Getting analyzing error. Detail message: Unknown database '?'. | 40 | columnresolution:8 `SELECT i1 FROM mydb1.t1`; columnresolution:10 `SELECT t1.i1 FROM mydb1.t1`; columnresolution:12 `SELECT mydb1.t1.i1 FROM mydb1.t1` |
| dialect error: ERROR Getting analyzing error from line N, column N to line N, column N. Detail messa | 38 | array:4 `create temporary view primitive_arrays as select * from values (   arr`; datetime-legacy:120 `select TIMESTAMP_SECONDS(1.23), TIMESTAMP_SECONDS(1.23d), TIMESTAMP_SE`; datetime-legacy:128 `select TIMESTAMP_SECONDS(0.1234567d), TIMESTAMP_SECONDS(FLOAT(0.123456` |
### s35 P3 known (574 条, 145 簇)
| error class: DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES vs Implicit casting for decimal arithmetic opera | 42 | typeCoercion/native/decimalPrecision:29 `SELECT cast('1' as binary) + cast(1 as decimal(3, 0)) FROM t`; typeCoercion/native/decimalPrecision:30 `SELECT cast('1' as binary) + cast(1 as decimal(5, 0)) FROM t`; typeCoercion/native/decimalPrecision:31 `SELECT cast('1' as binary) + cast(1 as decimal(10, 0)) FROM t` |
| error class: INCOMPATIBLE_COLUMN_TYPE vs Getting analyzing error. Detail message | 42 | except-all:10 `SELECT * FROM tab1 EXCEPT ALL SELECT array(1)`; intersect-all:7 `SELECT * FROM tab1 INTERSECT ALL SELECT array(1), 2`; typeCoercion/native/widenSetOperationTypes:9 `SELECT cast(1 as tinyint) FROM t UNION SELECT cast('2' as binary) FROM` |
| error class: DATATYPE_MISMATCH.DATA_DIFF_TYPES vs Not support cast VARBINARY(-1) to DOUBLE. backend  | 40 | typeCoercion/native/inConversion:9 `SELECT cast(1 as tinyint) in (cast('1' as binary)) FROM t`; typeCoercion/native/inConversion:21 `SELECT cast(1 as smallint) in (cast('1' as binary)) FROM t`; typeCoercion/native/inConversion:33 `SELECT cast(1 as int) in (cast('1' as binary)) FROM t` |
| error class: DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES vs Getting analyzing error. Detail message | 36 | typeCoercion/native/decimalPrecision:469 `SELECT pmod(cast('1' as binary), cast(1 as decimal(3, 0))) FROM t`; typeCoercion/native/decimalPrecision:470 `SELECT pmod(cast('1' as binary), cast(1 as decimal(5, 0))) FROM t`; typeCoercion/native/decimalPrecision:471 `SELECT pmod(cast('1' as binary), cast(1 as decimal(10, 0))) FROM t` |
| error class: TABLE_OR_VIEW_NOT_FOUND vs Getting analyzing error. Detail message | 26 | cte:2 `WITH s AS (SELECT 1 FROM s) SELECT * FROM s`; cte:3 `WITH r AS (SELECT (SELECT * FROM r)) SELECT * FROM r`; cte:5 `WITH s1 AS (SELECT 1 FROM s2), s2 AS (SELECT 1 FROM s1) SELECT * FROM ` |
### s35 unsupported (1861 条, 322 簇)
| unsupported: INTERVAL value outside of date +/- interval | 310 | cast:42 `SELECT CAST(interval 3 month 1 hour AS string)`; cast:43 `SELECT CAST(interval 3 year 1 month AS string)`; cast:44 `SELECT CAST(interval 3 day 1 second AS string)` |
| unsupported: table valued function range | 86 | cte:14 `SELECT count(*) FROM (   WITH q1(x) AS (SELECT random() FROM range(1, `; cte-legacy:3 `SELECT * FROM   (    WITH cte AS (SELECT * FROM range(10))    SELECT *`; cte-nested:3 `SELECT * FROM   (    WITH cte AS (SELECT * FROM range(10))    SELECT *` |
| unsupported: LATERAL | 76 | join-lateral:4 `SELECT * FROM t1, LATERAL (SELECT c1)`; join-lateral:5 `SELECT * FROM t1, LATERAL (SELECT c1 FROM t2)`; join-lateral:6 `SELECT * FROM t1, LATERAL (SELECT t1.c1 FROM t2)` |
| unsupported: function mask | 67 | mask-functions:0 `SELECT mask('AbCD123-@$#')`; mask-functions:1 `SELECT mask('AbCD123-@$#', 'Q')`; mask-functions:2 `SELECT mask('AbCD123-@$#', 'Q', 'q')` |
| unsupported: LATERAL join | 64 | join-lateral:14 `SELECT * FROM t1 JOIN LATERAL (SELECT c1 + c2 AS c3) ON c2 = c3`; join-lateral:15 `SELECT * FROM t1 LEFT JOIN LATERAL (SELECT c1 + c2 AS c3) ON c2 = c3`; join-lateral:16 `SELECT * FROM t1 CROSS JOIN LATERAL (SELECT c1 + c2 AS c3)` |
### s35 tool (606 条, 9 簇)
| skipped: depends on a failed setup statement | 478 | array:5 `select * from primitive_arrays`; array:6 `select   array_contains(boolean_array, true), array_contains(boolean_a`; array:8 `select   sort_array(boolean_array),   sort_array(tinyint_array),   sor` |
| skipped: qualified name in DDL/DML | 44 | change-column:25 `ALTER TABLE global_temp.global_temp_view CHANGE a TYPE INT`; change-column:27 `DROP VIEW global_temp.global_temp_view`; columnresolution-views:16 `DROP VIEW global_temp.view1` |
| skipped: switches database | 36 | columnresolution:1 `USE mydb1`; columnresolution:4 `USE mydb2`; columnresolution:6 `USE mydb1` |
| skipped: names a database/catalog | 35 | columnresolution:0 `CREATE DATABASE mydb1`; columnresolution:3 `CREATE DATABASE mydb2`; columnresolution:53 `DROP DATABASE mydb1 CASCADE` |
| rows differ: 1.0 != 1 | 6 | typeCoercion/native/caseWhenCoercion:56 `SELECT CASE WHEN true THEN cast(1 as float) ELSE cast(2 as string) END`; typeCoercion/native/caseWhenCoercion:68 `SELECT CASE WHEN true THEN cast(1 as double) ELSE cast(2 as string) EN`; typeCoercion/native/ifCoercion:56 `SELECT IF(true, cast(1 as float), cast(2 as string)) FROM t` |
## s35a
total=1280, in-scope=1280, oos=0; match=607, P0=18, P1=49, P2=33, P3 known=44, unsupported=510, tool=19
### s35a P0 (18 条, 11 簇)
| rows differ: 0123 != 2020 | 4 | string-functions:60 `SELECT hex(lpad(unhex('123'), 2))`; string-functions:61 `SELECT hex(lpad(unhex('12345'), 2))`; string-functions:74 `SELECT hex(rpad(unhex('123'), 2))` |
| rows differ: rows 1 != 0 | 3 | string-functions:159 `select to_binary('1', 'hex')`; string-functions:161 `select to_binary('123', 'hex')`; string-functions:162 `select to_binary('12345', 'hex')` |
| rows differ: 0000000000 != 2020202020 | 2 | string-functions:57 `SELECT hex(lpad(unhex(''), 5))`; string-functions:71 `SELECT hex(rpad(unhex(''), 5))` |
| rows differ: rows 0 != 1 | 2 | string-functions:140 `select to_binary('', 'base64')`; string-functions:155 `select to_binary('  ', 'utf8')` |
| rows differ: 000000AABB != 202020AABB | 1 | string-functions:58 `SELECT hex(lpad(unhex('aabb'), 5))` |
### s35a P1 (49 条, 14 簇)
| spark error: DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE | 13 | date:33 `select date_add('2011-11-11', 1L)`; date:34 `select date_add('2011-11-11', 1.0)`; date:35 `select date_add('2011-11-11', 1E1)` |
| spark error: CAST_INVALID_INPUT | 11 | cast:70 `select cast(cast('inf' as double) as timestamp)`; cast:71 `select cast(cast('inf' as float) as timestamp)`; date:26 `select next_day("xx", "Mon")` |
| spark error: CONVERSION_INVALID_INPUT | 9 | string-functions:144 `select to_binary(' ab cdef= = ', 'base64')`; string-functions:146 `select to_binary('a', 'base64')`; string-functions:147 `select to_binary('a?', 'base64')` |
| spark error: DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES | 3 | interval:155 `select interval '2' year + '3-3'`; interval:160 `select interval '2' year + str from interval_view`; interval:169 `select 1 + interval '2' month` |
| spark error: long overflow | 3 | datetime-parsing-invalid:0 `select to_timestamp('294248', 'y')`; timestamp:21 `select TIMESTAMP_SECONDS(1230219000123123)`; timestamp:22 `select TIMESTAMP_SECONDS(-1230219000123123)` |
### s35a P2 (33 条, 10 簇)
| dialect error: ERROR Getting analyzing error from line N, column N to line N, column N. Detail messa | 6 | array:78 `select array_union(array(0.0, -0.0, DOUBLE("NaN")), array(0.0, -0.0, D`; array:79 `select array_distinct(array(0.0, -0.0, -0.0, DOUBLE("NaN"), DOUBLE("Na`; try_arithmetic:2 `SELECT try_add(2147483647, decimal(1))` |
| dialect error: ERROR Getting analyzing error. Detail message: [DATATYPE_MISMATCH.UNEXPECTED_INPUT_TY | 6 | date:64 `select date '2001-10-01' - '2001-09-28'`; date:69 `select date '2001-09-28' - date_str from date_view`; timestamp:71 `select timestamp'2011-11-11 11:11:11' - '2011-11-11 11:11:10'` |
| dialect error: ERROR Getting syntax error from line N, column N to line N, column N. Detail message: | 5 | datetime-special:0 `select date'999999-03-18', date'-0001-1-28', date'0015'`; datetime-special:2 `select timestamp'-1969-12-31 16:00:00', timestamp'-0015-03-18 16:00:00`; timestamp:32 `select UNIX_SECONDS(timestamp'2020-12-01 14:30:08Z'), UNIX_SECONDS(tim` |
| dialect error: ERROR Vectorized engine does not support the operator, node_type: N backend [id=N] [ | 4 | higher-order-functions:4 `select transform(ys, y -> y * y) as v from nested`; higher-order-functions:5 `select transform(ys, (y, i) -> y + i) as v from nested`; higher-order-functions:32 `select transform(ys, all -> all * all) as v from values (array(32, 97)` |
| dialect error: ERROR Getting analyzing error at line N, column N. Detail message: array subscript mu | 3 | array:18 `select elt(null, '123', '456')`; array:19 `select elt(null, '123', null)`; array:37 `select get(array(1, 2, 3), null)` |
### s35a P3 known (44 条, 20 簇)
| error class: TABLE_OR_VIEW_NOT_FOUND vs Getting analyzing error. Detail message | 10 | double-quoted-identifiers-disabled:8 `SELECT 1 FROM `hello``; double-quoted-identifiers-disabled:10 `ALTER TABLE `not_exist` ADD COLUMN not_exist int`; double-quoted-identifiers-disabled:11 `ALTER TABLE not_exist ADD COLUMN `not_exist` int` |
| error class: TABLE_OR_VIEW_NOT_FOUND vs PARSE_SYNTAX_ERROR | 5 | double-quoted-identifiers-enabled:0 `SELECT 1 FROM "not_exist"`; double-quoted-identifiers-enabled:2 `ALTER TABLE "not_exist" ADD COLUMN not_exist int`; double-quoted-identifiers-enabled:3 `ALTER TABLE not_exist ADD COLUMN "not_exist" int` |
| error class: INVALID_NUMERIC_LITERAL_RANGE vs Getting syntax error at line 1, column 7. Detail messa | 3 | literals:4 `select 128Y`; literals:7 `select 32768S`; literals:10 `select 9223372036854775808L` |
| error class: DATATYPE_MISMATCH.BINARY_OP_WRONG_TYPE vs DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES | 2 | timestamp:78 `select timestamp'2011-11-11 11:11:11' + '1'`; timestamp:79 `select '1' + timestamp'2011-11-11 11:11:11'` |
| error class: INVALID_TYPED_LITERAL vs Getting syntax error from line 1, column 7 to line 1, column 1 | 2 | date:6 `select date'015'`; date:7 `select date'2021-4294967297-11'` |
### s35a unsupported (510 条, 82 簇)
| unsupported: INTERVAL value outside of date +/- interval | 249 | cast:42 `SELECT CAST(interval 3 month 1 hour AS string)`; cast:43 `SELECT CAST(interval 3 year 1 month AS string)`; cast:44 `SELECT CAST(interval 3 day 1 second AS string)` |
| unsupported: TypeConstructor [interval '?'] | 43 | interval:23 `select interval '2 seconds' / 0`; interval:24 `select interval '2 seconds' / null`; interval:25 `select interval '2 seconds' * null` |
| unsupported: function luhn_check | 18 | string-functions:178 `select luhn_check('4111111111111111')`; string-functions:179 `select luhn_check('5500000000000004')`; string-functions:180 `select luhn_check('340000000000009')` |
| unsupported: function array_insert | 13 | array:39 `select array_insert(array(1, 2, 3), 3, 4)`; array:40 `select array_insert(array(2, 3, 4), 0, 1)`; array:41 `select array_insert(array(2, 3, 4), 1, 1)` |
| unsupported: function make_timestamp | 11 | datetime-special:3 `select make_timestamp(-1969, 12, 31, 16, 0, 0.0), make_timestamp(-15, `; timestamp:7 `SELECT make_timestamp(2021, 07, 11, 6, 30, 45.678)`; timestamp:8 `SELECT make_timestamp(2021, 07, 11, 6, 30, 45.678, 'CET')` |
### s35a tool (19 条, 3 簇)
| skipped: depends on a failed setup statement | 11 | array:5 `select * from primitive_arrays`; array:6 `select   array_contains(boolean_array, true), array_contains(boolean_a`; array:8 `select   sort_array(boolean_array),   sort_array(tinyint_array),   sor` |
| skipped: names a database/catalog | 4 | double-quoted-identifiers-disabled:24 `CREATE SCHEMA "myschema"`; double-quoted-identifiers-disabled:28 `DROP SCHEMA "myschema"`; double-quoted-identifiers-enabled:24 `CREATE SCHEMA "myschema"` |
| skipped: switches database | 4 | double-quoted-identifiers-disabled:1 `USE SCHEMA "not_exist"`; double-quoted-identifiers-disabled:9 `USE SCHEMA `not_exist``; double-quoted-identifiers-enabled:1 `USE SCHEMA "not_exist"` |
## s42
total=1523, in-scope=1523, oos=0; match=702, P0=30, P1=39, P2=39, P3 known=51, unsupported=645, tool=17
### s42 P0 (30 条, 20 簇)
| rows differ: 0123 != 2020 | 4 | string-functions:68 `SELECT hex(lpad(unhex('123'), 2))`; string-functions:69 `SELECT hex(lpad(unhex('12345'), 2))`; string-functions:82 `SELECT hex(rpad(unhex('123'), 2))` |
| rows differ: 1012345678901234567890123456 != NULL | 3 | decimalArithmeticOperations:48 `select 1.0123456789012345678901234567890123456e34BD / 1.0`; decimalArithmeticOperations:49 `select 1.0123456789012345678901234567890123456e33BD / 1.0`; decimalArithmeticOperations:50 `select 1.0123456789012345678901234567890123456e32BD / 1.0` |
| rows differ: rows 1 != 0 | 3 | string-functions:201 `select to_binary('1', 'hex')`; string-functions:203 `select to_binary('123', 'hex')`; string-functions:204 `select to_binary('12345', 'hex')` |
| rows differ: 0000000000 != 2020202020 | 2 | string-functions:65 `SELECT hex(lpad(unhex(''), 5))`; string-functions:79 `SELECT hex(rpad(unhex(''), 5))` |
| rows differ: 1969-12-31 16:00:01 != NULL | 2 | timestamp:69 `select to_timestamp(1)`; try_datetime_functions:1 `select try_to_timestamp(1)` |
### s42 P1 (39 条, 9 簇)
| spark error: DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE | 16 | date:33 `select date_add('2011-11-11', 1L)`; date:34 `select date_add('2011-11-11', 1.0)`; date:35 `select date_add('2011-11-11', 1E1)` |
| spark error: CONVERSION_INVALID_INPUT | 9 | string-functions:186 `select to_binary(' ab cdef= = ', 'base64')`; string-functions:188 `select to_binary('a', 'base64')`; string-functions:189 `select to_binary('a?', 'base64')` |
| spark error: DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES | 3 | interval:155 `select interval '2' year + '3-3'`; interval:160 `select interval '2' year + str from interval_view`; interval:169 `select 1 + interval '2' month` |
| spark error: long overflow | 3 | datetime-parsing-invalid:0 `select to_timestamp('294248', 'y')`; timestamp:54 `select TIMESTAMP_SECONDS(1230219000123123)`; timestamp:55 `select TIMESTAMP_SECONDS(-1230219000123123)` |
| spark error: DATATYPE_MISMATCH.MAP_FUNCTION_DIFF_TYPES | 2 | map:8 `select map_contains_key(map('1', 'a', '2', 'b'), 1)`; map:9 `select map_contains_key(map(1, 'a', 2, 'b'), '1')` |
### s42 P2 (39 条, 10 簇)
| dialect error: ERROR Getting analyzing error from line N, column N to line N, column N. Detail messa | 10 | array:86 `select array_union(array(0.0, -0.0, DOUBLE("NaN")), array(0.0, -0.0, D`; array:87 `select array_distinct(array(0.0, -0.0, -0.0, DOUBLE("NaN"), DOUBLE("Na`; higher-order-functions:75 `select transform_values(map('a', 1, 'b', 2), 999) as transform_values_` |
| dialect error: ERROR Getting analyzing error. Detail message: Column '?' cannot be resolved. | 8 | timestamp:135 `select timediff(QUARTER, timestamp'2023-08-10 01:02:03', timestamp'202`; timestamp:136 `select timediff(HOUR, timestamp'2022-02-14 01:02:03', timestamp'2022-0`; timestamp:137 `select timediff(DAY, date'2022-02-15', date'2023-02-15')` |
| dialect error: ERROR Getting syntax error from line N, column N to line N, column N. Detail message: | 5 | datetime-special:0 `select date'999999-03-18', date'-0001-1-28', date'0015'`; datetime-special:2 `select timestamp'-1969-12-31 16:00:00', timestamp'-0015-03-18 16:00:00`; timestamp:65 `select UNIX_SECONDS(timestamp'2020-12-01 14:30:08Z'), UNIX_SECONDS(tim` |
| dialect error: ERROR Vectorized engine does not support the operator, node_type: N backend [id=N] [ | 4 | higher-order-functions:4 `select transform(ys, y -> y * y) as v from nested`; higher-order-functions:5 `select transform(ys, (y, i) -> y + i) as v from nested`; higher-order-functions:32 `select transform(ys, all -> all * all) as v from values (array(32, 97)` |
| dialect error: ERROR Getting analyzing error at line N, column N. Detail message: array subscript mu | 3 | array:18 `select elt(null, '123', '456')`; array:19 `select elt(null, '123', null)`; array:37 `select get(array(1, 2, 3), null)` |
### s42 P3 known (51 条, 25 簇)
| error class: DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE vs UNRESOLVED_ROUTINE | 8 | higher-order-functions:43 `select exists(array(1, 2, 3), 1) as exists_int_literal`; higher-order-functions:44 `select exists(array(1, 2, 3), map('found', true)) as exists_map_litera`; higher-order-functions:45 `select exists(array(1, 2, 3), struct('exists', true)) as exists_struct` |
| error class: TABLE_OR_VIEW_NOT_FOUND vs Getting analyzing error. Detail message | 5 | double-quoted-identifiers:9 `SELECT 1 FROM `hello``; double-quoted-identifiers:11 `ALTER TABLE `not_exist` ADD COLUMN not_exist int`; double-quoted-identifiers:12 `ALTER TABLE not_exist ADD COLUMN `not_exist` int` |
| error class: DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE vs Getting analyzing error at line 1, column 11 | 3 | array:43 `select get(null, 0)`; array:44 `select get(null, -1)`; array:45 `select get(null, null)` |
| error class: DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE vs Getting analyzing error. Detail message | 3 | array:62 `select array_compact(id) from values (1) as t(id)`; higher-order-functions:55 `select map_filter(map('a', 1, 'b', 2), 1) as map_filter_int_literal`; higher-order-functions:57 `select map_filter(map('a', 1, 'b', 2), struct('filter', true)) as map_` |
| error class: DUPLICATED_MAP_KEY vs UNRESOLVED_ROUTINE | 3 | higher-order-functions:71 `select transform_keys(map('a', 1, 'b', 2), 42) as transform_keys_int_l`; higher-order-functions:73 `select transform_keys(map('a', 1, 'b', 2), struct('key', 'value')) as `; higher-order-functions:74 `select transform_keys(map('a', 1, 'b', 2), array('new_key')) as transf` |
### s42 unsupported (645 条, 98 簇)
| unsupported: INTERVAL value outside of date +/- interval | 251 | cast:42 `SELECT CAST(interval 3 month 1 hour AS string)`; cast:43 `SELECT CAST(interval 3 year 1 month AS string)`; cast:44 `SELECT CAST(interval 3 day 1 second AS string)` |
| unsupported: TypeConstructor [interval '?'] | 43 | interval:23 `select interval '2 seconds' / 0`; interval:24 `select interval '2 seconds' / null`; interval:25 `select interval '2 seconds' * null` |
| unsupported: function make_timestamp | 28 | datetime-special:3 `select make_timestamp(-1969, 12, 31, 16, 0, 0.0), make_timestamp(-15, `; timestamp:7 `SELECT make_timestamp(2021, 07, 11, 6, 30, 45.678)`; timestamp:8 `SELECT make_timestamp(2021, 07, 11, 6, 30, 45.678, 'CET')` |
| unsupported: function decode | 19 | string-functions:111 `select encode(decode(encode('白日依山尽，黄河入海流。欲穷千里目，更上一层楼。', 'UTF-16'), 'UT`; string-functions:112 `select encode(decode(encode('南山經之首曰䧿山。其首曰招搖之山，臨於西海之上。', 'UTF-16'), 'UT`; string-functions:113 `select encode(decode(encode('세계에서 가장 인기 있는 빅데이터 처리 프레임워크인 Spark', 'UTF` |
| unsupported: function luhn_check | 18 | string-functions:220 `select luhn_check('4111111111111111')`; string-functions:221 `select luhn_check('5500000000000004')`; string-functions:222 `select luhn_check('340000000000009')` |
### s42 tool (17 条, 5 簇)
| skipped: depends on a failed setup statement | 11 | array:5 `select * from primitive_arrays`; array:6 `select   array_contains(boolean_array, true), array_contains(boolean_a`; array:8 `select   sort_array(boolean_array),   sort_array(tinyint_array),   sor` |
| skipped: names a database/catalog | 2 | double-quoted-identifiers:25 `CREATE SCHEMA "myschema"`; double-quoted-identifiers:29 `DROP SCHEMA "myschema"` |
| skipped: switches database | 2 | double-quoted-identifiers:1 `USE SCHEMA "not_exist"`; double-quoted-identifiers:10 `USE SCHEMA `not_exist`` |
| rows differ: 1000.000000000000000000 != 1000.000000000000000 | 1 | decimalArithmeticOperations:31 `select id, a*10, b/10 from decimals_test order by id` |
| rows differ: 1012345678901234567890123456 != 1012345678901234567890123456 | 1 | decimalArithmeticOperations:53 `select 1.0123456789012345678901234567890123456e31BD / 10.0` |
## s42a
total=17761, in-scope=13914, oos=3847; match=6696, P0=382, P1=427, P2=1481, P3 known=814, unsupported=3132, tool=982
### s42a P0 (382 条, 112 簇)
| rows differ: columns 3 != 6 | 81 | change-column:1 `DESC test_change`; change-column:3 `DESC test_change`; change-column:5 `DESC test_change` |
| rows differ: rows 1 != 0 | 28 | binary_basic:0 `SELECT X''`; binary_hex_discrete:0 `SELECT X''`; charvarchar:54 `select c7, c8, v, s from char_tbl4 where c7 = 'NetEase               '` |
| rows differ: == Physical Plan == != EXECUTE IN FE | 24 | explain:7 `EXPLAIN FORMATTED   SELECT key, max(val)    FROM   explain_temp1    WH`; explain:8 `EXPLAIN FORMATTED   SELECT key, max(val)   FROM explain_temp1   WHERE `; explain:9 `EXPLAIN FORMATTED   SELECT key, val FROM explain_temp1 WHERE key > 0  ` |
| rows differ: rows 5 != 0 | 22 | postgreSQL/int2:6 `SELECT '' AS five, * FROM INT2_TBL`; postgreSQL/int4:6 `SELECT '' AS five, * FROM INT4_TBL`; postgreSQL/int8:6 `SELECT * FROM INT8_TBL` |
| rows differ: true != 0 | 16 | parameterless-function-name-precedence:4 `SELECT 'abc' AS current_user, current_user = current_user() AS functio`; parameterless-function-name-precedence-legacy:4 `SELECT 'abc' AS current_user, current_user = current_user() AS functio`; typeCoercion/native/binaryComparison:242 `SELECT ' ' > X'001F' FROM t` |
### s42a P1 (427 条, 38 簇)
| spark error: DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES | 131 | interval:155 `select interval '2' year + '3-3'`; interval:160 `select interval '2' year + str from interval_view`; interval:169 `select 1 + interval '2' month` |
| spark error: DATATYPE_MISMATCH.DATA_DIFF_TYPES | 89 | typeCoercion/native/inConversion:10 `SELECT cast(1 as tinyint) in (cast(1 as boolean)) FROM t`; typeCoercion/native/inConversion:11 `SELECT cast(1 as tinyint) in (cast('2017-12-11 09:30:00.0' as timestam`; typeCoercion/native/inConversion:12 `SELECT cast(1 as tinyint) in (cast('2017-12-11 09:30:00' as date)) FRO` |
| spark error: DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE | 42 | date:33 `select date_add('2011-11-11', 1L)`; date:34 `select date_add('2011-11-11', 1.0)`; date:35 `select date_add('2011-11-11', 1E1)` |
| spark error: CAST_INVALID_INPUT | 27 | cast:70 `select cast(cast('inf' as double) as timestamp)`; cast:71 `select cast(cast('inf' as float) as timestamp)`; date:26 `select next_day("xx", "Mon")` |
| spark error: INCOMPATIBLE_COLUMN_TYPE | 26 | typeCoercion/native/widenSetOperationTypes:10 `SELECT cast(1 as tinyint) FROM t UNION SELECT cast(2 as boolean) FROM `; typeCoercion/native/widenSetOperationTypes:22 `SELECT cast(1 as smallint) FROM t UNION SELECT cast(2 as boolean) FROM`; typeCoercion/native/widenSetOperationTypes:34 `SELECT cast(1 as int) FROM t UNION SELECT cast(2 as boolean) FROM t` |
### s42a P2 (1481 条, 79 簇)
| dialect error: ERROR Getting analyzing error from line N, column N to line N, column N. Detail messa | 378 | array:86 `select array_union(array(0.0, -0.0, DOUBLE("NaN")), array(0.0, -0.0, D`; array:87 `select array_distinct(array(0.0, -0.0, -0.0, DOUBLE("NaN"), DOUBLE("Na`; count:14 `SELECT count() FROM testData` |
| dialect error: ERROR Getting analyzing error. Detail message: Column '?' cannot be resolved. | 271 | alias-resolution-edge-cases:4 `SELECT col1.field, field FROM VALUES(named_struct('field', 1))`; alias-resolution-edge-cases:5 `SELECT col1.field, field FROM VALUES(map('field', 1))`; alias-resolution-edge-cases:6 `SELECT COUNT(col1) as alias, SUM(col1) + alias FROM t1 GROUP BY ALL` |
| dialect error: ERROR Getting syntax error at line N, column N. Detail message: [PARSE_SYNTAX_ERROR]  | 150 | comments:7 `/*   * This is the fourth example of nested bracketed comment. SELECT `; describe:7 `DESCRIBE EXTENDED t AS JSON`; describe:19 `DESC EXTENDED t PARTITION (c='Us', d=1) AS JSON` |
| dialect error: ERROR Getting analyzing error. Detail message: Unknown table '?'. | 130 | columnresolution:51 `SELECT mydb1.t5.* FROM t5`; cte:39 `SELECT * FROM (   (     WITH cte AS (SELECT 1)     SELECT * FROM cte  `; describe:35 `DESC temp_Data_Source_View` |
| dialect error: ERROR Getting analyzing error. Detail message: Unknown database '?'. | 50 | columnresolution:8 `SELECT i1 FROM mydb1.t1`; columnresolution:10 `SELECT t1.i1 FROM mydb1.t1`; columnresolution:12 `SELECT mydb1.t1.i1 FROM mydb1.t1` |
### s42a P3 known (814 条, 220 簇)
| error class: DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES vs Implicit casting for decimal arithmetic opera | 42 | typeCoercion/native/decimalPrecision:29 `SELECT cast('1' as binary) + cast(1 as decimal(3, 0)) FROM t`; typeCoercion/native/decimalPrecision:30 `SELECT cast('1' as binary) + cast(1 as decimal(5, 0)) FROM t`; typeCoercion/native/decimalPrecision:31 `SELECT cast('1' as binary) + cast(1 as decimal(10, 0)) FROM t` |
| error class: INCOMPATIBLE_COLUMN_TYPE vs Getting analyzing error. Detail message | 42 | except-all:10 `SELECT * FROM tab1 EXCEPT ALL SELECT array(1)`; intersect-all:7 `SELECT * FROM tab1 INTERSECT ALL SELECT array(1), 2`; typeCoercion/native/widenSetOperationTypes:9 `SELECT cast(1 as tinyint) FROM t UNION SELECT cast('2' as binary) FROM` |
| error class: DATATYPE_MISMATCH.DATA_DIFF_TYPES vs Not support cast VARBINARY(-1) to DOUBLE. backend  | 36 | typeCoercion/native/inConversion:9 `SELECT cast(1 as tinyint) in (cast('1' as binary)) FROM t`; typeCoercion/native/inConversion:21 `SELECT cast(1 as smallint) in (cast('1' as binary)) FROM t`; typeCoercion/native/inConversion:33 `SELECT cast(1 as int) in (cast('1' as binary)) FROM t` |
| error class: TABLE_OR_VIEW_NOT_FOUND vs Getting analyzing error. Detail message | 36 | cte:4 `WITH s AS (SELECT 1 FROM s) SELECT * FROM s`; cte:5 `WITH r AS (SELECT (SELECT * FROM r)) SELECT * FROM r`; cte:8 `WITH s1 AS (SELECT 1 FROM s2), s2 AS (SELECT 1 FROM s1) SELECT * FROM ` |
| error class: UNRESOLVED_COLUMN.WITH_SUGGESTION vs Getting analyzing error. Detail message | 32 | columnresolution-negative:18 `SELECT db1.t1.i1 FROM t1, mydb2.t1`; columnresolution-negative:23 `SELECT t1 FROM mydb1.t1`; cte:23 `with cte as (select id as id_alias from t) select id from cte` |
### s42a unsupported (3132 条, 419 簇)
| unsupported: INTERVAL value outside of date +/- interval | 382 | cast:42 `SELECT CAST(interval 3 month 1 hour AS string)`; cast:43 `SELECT CAST(interval 3 year 1 month AS string)`; cast:44 `SELECT CAST(interval 3 day 1 second AS string)` |
| unsupported: NATURAL JOIN | 200 | join-lateral:17 `SELECT * FROM t1 NATURAL JOIN LATERAL (SELECT c1 + c2 AS c2)`; join-lateral:149 `WITH nj1(k, v1) AS (VALUES (1, 'a')),      nj2(k, v2) AS (VALUES (1, '`; join-lateral:150 `WITH nj1(k, v1) AS (VALUES (1, 'a')),      nj2(k, v2) AS (VALUES (1, '` |
| unsupported: function make_timestamp | 112 | datetime-legacy:109 `SELECT make_timestamp(2021, 07, 11, 6, 30, 45.678)`; datetime-legacy:110 `SELECT make_timestamp(2021, 07, 11, 6, 30, 45.678, 'CET')`; datetime-legacy:111 `SELECT make_timestamp(2021, 07, 11, 6, 30, 60.007)` |
| unsupported: table valued function range | 98 | cte:17 `SELECT count(*) FROM (   WITH q1(x) AS (SELECT random() FROM range(1, `; cte-legacy:3 `SELECT (   WITH unreferenced AS (SELECT id)   SELECT 1 ) FROM range(1)`; cte-legacy:4 `SELECT (   WITH unreferenced AS (SELECT 1)   SELECT id ) FROM range(1)` |
| unsupported: LATERAL | 88 | join-lateral:4 `SELECT * FROM t1, LATERAL (SELECT c1)`; join-lateral:5 `SELECT * FROM t1, LATERAL (SELECT c1 FROM t2)`; join-lateral:6 `SELECT * FROM t1, LATERAL (SELECT t1.c1 FROM t2)` |
### s42a tool (982 条, 7 簇)
| skipped: depends on a failed setup statement | 704 | alias-resolution-edge-cases:9 `DROP TABLE t2`; array:5 `select * from primitive_arrays`; array:6 `select   array_contains(boolean_array, true), array_contains(boolean_a` |
| skipped: names a database/catalog | 123 | columnresolution:0 `CREATE DATABASE mydb1`; columnresolution:3 `CREATE DATABASE mydb2`; columnresolution:53 `DROP DATABASE mydb1 CASCADE` |
| skipped: qualified name in DDL/DML | 80 | change-column:25 `ALTER TABLE global_temp.global_temp_view CHANGE a TYPE INT`; change-column:27 `DROP VIEW global_temp.global_temp_view`; columnresolution-views:16 `DROP VIEW global_temp.view1` |
| skipped: switches database | 57 | columnresolution:1 `USE mydb1`; columnresolution:4 `USE mydb2`; columnresolution:6 `USE mydb1` |
| skipped: temporary function | 16 | identifier-clause:70 `CREATE FUNCTION IDENTIFIER('ident.' || 'myDoubleAvg') AS 'test.org.apa`; identifier-clause:75 `CREATE TEMPORARY FUNCTION IDENTIFIER('my' || 'DoubleAvg') AS 'test.org`; identifier-clause:104 `CREATE TEMPORARY FUNCTION IDENTIFIER('default.my' || 'DoubleAvg') AS '` |
## 2026-12-18 17:39 读 N2:按审查改四处分类,单测 38 绿;replay-check-all 复核中
- 状态:进行中
- 进度百分比:80%,当前步骤:N2 分类修改完成,最后一遍 replay-check-all 后台运行(旧轮正在收尾)
- 做了:读 N2(人定 Q1–Q3:Q1 超范围按计划第 2 节;Q2 只实现 range() 与 NATURAL JOIN;Q3 错误类默认接受);按 N2 改 classify.py 并加单测:1) DESC/DESCRIBE/EXPLAIN/SHOW 输出差异归 known:command-output;2) tool:float-or-decimal-display 仅限数值列(查询含 string/char/varchar 的结果列归 P0);3) 依赖失败建表的跳过改归 blocked:<建表语句 文件:序号>(建表/视图包括被静态跳过的也算失败;postgreSQL rows differ 若同文件有失败 INSERT 也归 blocked),聚类报告按被挡建表语句汇总;4) P2 聚类改按 Detail message 正文(去掉引号名字与数字)分簇;`test_expected.py`+`test_classify.py` 共 38 测试绿
- 下一步:等 replay-check-all 四模式 PASS → 在 progress 贴新分类计数与 blocked 前 10 → 按 N2 两个提交提交(显式路径,不 push)→ 开 R1
- 需要决定:无
- 已读 notes 到:N2
## 2026-12-18 17:49 N2 分类修改完成:replay-check-all 四模式 PASS,按 N2 提交并开 R1
- 状态:进行中
- 进度百分比:90%,当前步骤:提交 R0 两个提交后进入 R1
- 做了:N2 四处分类已改并单测绿(38 测试);最终 `cycle.sh replay-check-all` 四模式全 `RESULT: PASS`(s35 passed=10343/oos=837,s35a passed=1280/oos=0,s42 passed=1523/oos=0,s42a passed=13914/oos=3847,均 failed=0 stale=0 drift=0;日志 P/b31/replay-check/*.check.log)
- 新分类计数(每模式):
  - s35: match=5751 P0=145 P1=378 P2=878 P3(error-class)=574 known:command-output=101 unsupported=1861 blocked=535 tool=120 oos=837
  - s35a: match=607 P0=18 P1=49 P2=33 P3(error-class)=44 known:command-output=0 unsupported=510 blocked=11 tool=8 oos=0
  - s42: match=702 P0=30 P1=39 P2=39 P3(error-class)=51 known:command-output=0 unsupported=645 blocked=11 tool=6 oos=0
  - s42a: match=6696 P0=189 P1=427 P2=1481 P3(error-class)=814 known:command-output=136 unsupported=3132 blocked=761 tool=278 oos=3847
- blocked 汇总前 10(跨模式按被挡建表/准备语句计;每条全部 blocked 在 P/b31/R0-clusters.md):
  1. 140 extract:0 (CREATE TEMPORARY VIEW ... INTERVAL 值)
  2. 78 postgreSQL/int8:1 (INSERT ... bigint(trim(...)) 函数签名缺)
  3. 66 subquery/scalar-subquery/scalar-subquery-predicate:4 (create temporary view ... float(decimal(3,1)) 缺)
  4. 62 postgreSQL/float8:0 (CREATE TABLE FLOAT8_TBL(f1 double) USING parquet 首列 double 不允许)
  5. 58 datetime-formatting:0 (create temporary view ... timestamp 带时区串语法)
  6. 58 datetime-formatting-legacy:0 (同上)
  7. 48 subquery/in-subquery/in-limit:0 (create temporary view ... float(decimal) 缺)
  8. 48 view-with-default-collation:1 (CREATE VIEW ... DEFAULT COLLATION UNICODE)
  9. 37 subquery/in-subquery/in-group-by:0 (create temporary view ... float(decimal) 缺)
  10. 36 postgreSQL/float4:0 (CREATE TABLE FLOAT4_TBL(f1 float) USING parquet 首列 float 不允许)
- 下一步:按 N2 两个提交提交(显式路径,不 push)→ 开 R1(本轮目录与计数写入 progress,先修建表失败)
- 需要决定:无
- 已读 notes 到:N2
