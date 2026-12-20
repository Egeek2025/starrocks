# 第 31 批 R5 分诊：PostgreSQL 目录（实施会话，基于 b31fix8 全量回放）

依据 `notes-b31.md` N37。基线：`P/b31/replay-b31fix8/`（b31fix8 构建）与提交后的 `expected/*.tsv` / `classify.py`。
范围：`postgreSQL/**` 全部文件；仅只读分析，不改 FE/BE、不 sync。`s35a`/`s42` 的 Spark golden 中没有 postgreSQL 文件（0 条），下表为空。

## 0. 范围与分类计数

| 模式 | match | P0 | P1 | P2 | known | unsupported | blocked | tool | oos |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| s35 | 1762 | 26 | 65 | 127 | 81 | 150 | 26 | 41 | 0 |
| s42a | 1824 | 17 | 12 | 158 | 105 | 156 | 28 | 44 | 0 |
| s35a | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| s42 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |

### 各文件分类计数

| 文件 | 模式 | match | P0 | P1 | P2 | known | unsupported | blocked | tool |
|---|---|---:|---:|---:|---:|---:|---:|---:|---:|
| `postgreSQL/aggregates_part1` | s35 | 43 | 2 | 0 | 1 | 2 | 9 | 0 | 0 |
| `postgreSQL/aggregates_part1` | s42a | 43 | 2 | 0 | 1 | 2 | 9 | 0 | 0 |
| `postgreSQL/aggregates_part2` | s35 | 19 | 0 | 0 | 3 | 0 | 7 | 0 | 0 |
| `postgreSQL/aggregates_part2` | s42a | 19 | 0 | 0 | 3 | 0 | 7 | 0 | 0 |
| `postgreSQL/aggregates_part3` | s35 | 3 | 0 | 0 | 0 | 1 | 1 | 0 | 0 |
| `postgreSQL/aggregates_part3` | s42a | 3 | 0 | 0 | 0 | 1 | 1 | 0 | 0 |
| `postgreSQL/aggregates_part4` | s35 | 3 | 0 | 0 | 0 | 0 | 1 | 0 | 0 |
| `postgreSQL/aggregates_part4` | s42a | 3 | 0 | 0 | 0 | 0 | 1 | 0 | 0 |
| `postgreSQL/boolean` | s35 | 69 | 4 | 16 | 3 | 0 | 0 | 0 | 0 |
| `postgreSQL/boolean` | s42a | 88 | 0 | 0 | 3 | 1 | 0 | 0 | 0 |
| `postgreSQL/case` | s35 | 34 | 0 | 0 | 1 | 0 | 0 | 0 | 0 |
| `postgreSQL/case` | s42a | 34 | 0 | 0 | 1 | 0 | 0 | 0 | 0 |
| `postgreSQL/comments` | s35 | 5 | 0 | 0 | 1 | 0 | 0 | 0 | 0 |
| `postgreSQL/comments` | s42a | 5 | 0 | 0 | 1 | 0 | 0 | 0 | 0 |
| `postgreSQL/create_view` | s35 | 81 | 0 | 3 | 26 | 33 | 4 | 19 | 29 |
| `postgreSQL/create_view` | s42a | 81 | 0 | 3 | 26 | 33 | 4 | 19 | 29 |
| `postgreSQL/date` | s35 | 32 | 1 | 3 | 11 | 12 | 1 | 0 | 0 |
| `postgreSQL/date` | s42a | 35 | 0 | 0 | 12 | 12 | 1 | 0 | 0 |
| `postgreSQL/float4` | s35 | 32 | 4 | 7 | 0 | 0 | 0 | 0 | 0 |
| `postgreSQL/float4` | s42a | 43 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| `postgreSQL/float8` | s35 | 84 | 2 | 5 | 3 | 0 | 0 | 0 | 1 |
| `postgreSQL/float8` | s42a | 89 | 2 | 0 | 3 | 0 | 0 | 0 | 1 |
| `postgreSQL/groupingsets` | s35 | 44 | 0 | 0 | 6 | 4 | 1 | 0 | 0 |
| `postgreSQL/groupingsets` | s42a | 44 | 0 | 0 | 6 | 4 | 1 | 0 | 0 |
| `postgreSQL/insert` | s35 | 9 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| `postgreSQL/insert` | s42a | 9 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| `postgreSQL/int2` | s35 | 35 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| `postgreSQL/int2` | s42a | 35 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| `postgreSQL/int4` | s35 | 47 | 0 | 6 | 0 | 0 | 0 | 0 | 0 |
| `postgreSQL/int4` | s42a | 53 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| `postgreSQL/int8` | s35 | 79 | 0 | 11 | 0 | 1 | 0 | 0 | 0 |
| `postgreSQL/int8` | s42a | 90 | 0 | 0 | 0 | 1 | 0 | 0 | 0 |
| `postgreSQL/interval` | s35 | 0 | 0 | 0 | 0 | 0 | 24 | 0 | 0 |
| `postgreSQL/interval` | s42a | 0 | 0 | 0 | 0 | 0 | 24 | 0 | 0 |
| `postgreSQL/join` | s35 | 161 | 0 | 0 | 8 | 8 | 15 | 0 | 1 |
| `postgreSQL/join` | s42a | 161 | 0 | 0 | 8 | 8 | 21 | 0 | 1 |
| `postgreSQL/limit` | s35 | 11 | 0 | 0 | 0 | 0 | 2 | 0 | 0 |
| `postgreSQL/limit` | s42a | 11 | 0 | 0 | 0 | 0 | 2 | 0 | 0 |
| `postgreSQL/numeric` | s35 | 542 | 5 | 0 | 30 | 0 | 21 | 0 | 8 |
| `postgreSQL/numeric` | s42a | 542 | 5 | 0 | 30 | 0 | 21 | 0 | 8 |
| `postgreSQL/select` | s35 | 36 | 0 | 0 | 0 | 0 | 1 | 0 | 0 |
| `postgreSQL/select` | s42a | 36 | 0 | 0 | 0 | 0 | 1 | 0 | 0 |
| `postgreSQL/select_distinct` | s35 | 19 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| `postgreSQL/select_distinct` | s42a | 19 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| `postgreSQL/select_having` | s35 | 18 | 1 | 2 | 0 | 1 | 0 | 0 | 0 |
| `postgreSQL/select_having` | s42a | 19 | 1 | 1 | 0 | 1 | 0 | 0 | 0 |
| `postgreSQL/select_implicit` | s35 | 32 | 0 | 0 | 0 | 6 | 0 | 0 | 0 |
| `postgreSQL/select_implicit` | s42a | 32 | 0 | 0 | 0 | 6 | 0 | 0 | 0 |
| `postgreSQL/strings` | s35 | 100 | 2 | 8 | 5 | 0 | 7 | 2 | 0 |
| `postgreSQL/strings` | s42a | 100 | 2 | 8 | 5 | 0 | 7 | 2 | 0 |
| `postgreSQL/text` | s35 | 17 | 1 | 2 | 0 | 0 | 22 | 0 | 0 |
| `postgreSQL/text` | s42a | 19 | 1 | 0 | 0 | 0 | 22 | 0 | 0 |
| `postgreSQL/timestamp` | s35 | 11 | 0 | 0 | 11 | 0 | 3 | 5 | 0 |
| `postgreSQL/timestamp` | s42a | 11 | 0 | 0 | 11 | 0 | 3 | 5 | 0 |
| `postgreSQL/union` | s35 | 60 | 1 | 1 | 0 | 1 | 9 | 0 | 0 |
| `postgreSQL/union` | s42a | 61 | 1 | 0 | 0 | 1 | 9 | 0 | 0 |
| `postgreSQL/window_part1` | s35 | 33 | 2 | 0 | 7 | 0 | 0 | 0 | 1 |
| `postgreSQL/window_part1` | s42a | 33 | 2 | 0 | 7 | 0 | 0 | 0 | 1 |
| `postgreSQL/window_part2` | s35 | 6 | 0 | 0 | 10 | 3 | 12 | 0 | 0 |
| `postgreSQL/window_part2` | s42a | 6 | 0 | 0 | 10 | 3 | 12 | 0 | 0 |
| `postgreSQL/window_part3` | s35 | 14 | 0 | 0 | 1 | 8 | 6 | 0 | 1 |
| `postgreSQL/window_part3` | s42a | 13 | 0 | 0 | 1 | 9 | 6 | 0 | 1 |
| `postgreSQL/window_part4` | s35 | 38 | 0 | 1 | 0 | 0 | 0 | 0 | 0 |
| `postgreSQL/window_part4` | s42a | 38 | 0 | 0 | 0 | 1 | 0 | 0 | 0 |
| `postgreSQL/with` | s35 | 45 | 1 | 0 | 0 | 1 | 4 | 0 | 0 |
| `postgreSQL/with` | s42a | 49 | 1 | 0 | 30 | 22 | 4 | 2 | 3 |

## 1. blocked：按挡路语句汇总

被建表/加载/插入语句挡住的行按挡路语句合并（跨模式）。

| 挡路语句 | 失败原因（SR 摘要） | 被挡条数 | 被挡位置样本 |
|---|---|---:|---|
| `postgreSQL/create_view:21` `CREATE TABLE temp_view_test.base_table (a int, id int) using parquet` | skipped: qualified name in DDL/DML | 10（s35=5，s42a=5） | s35:postgreSQL/create_view:25, s35:postgreSQL/create_view:37, s35:postgreSQL/create_view:41 |
| `postgreSQL/timestamp:1` `INSERT INTO TIMESTAMP_TBL VALUES (timestamp'now')` | ERROR Getting syntax error from line 1, column 34 to line 1, column 43. Detail message: Invalid date or timestamp literal: now. | 10（s35=5，s42a=5） | s35:postgreSQL/timestamp:17, s35:postgreSQL/timestamp:19, s35:postgreSQL/timestamp:21 |
| `postgreSQL/create_view:118` `create view v1a as select * from (tt2 natural join tt3) j` | ERROR Spark SQL syntax is not supported yet: alias of a parenthesized relation | 6（s35=3，s42a=3） | s35:postgreSQL/create_view:123, s35:postgreSQL/create_view:130, s35:postgreSQL/create_view:139 |
| `postgreSQL/create_view:120` `create view v2a as select * from (tt2 join tt3 using (b,c) join tt4 using (b)) j` | ERROR Spark SQL syntax is not supported yet: alias of a parenthesized relation | 6（s35=3，s42a=3） | s35:postgreSQL/create_view:125, s35:postgreSQL/create_view:132, s35:postgreSQL/create_view:141 |
| `postgreSQL/create_view:145` `create view vv1 as select * from (tt5 cross join tt6) j(aa,bb,cc,dd)` | ERROR Spark SQL syntax is not supported yet: alias of a parenthesized relation | 6（s35=3，s42a=3） | s35:postgreSQL/create_view:146, s35:postgreSQL/create_view:148, s35:postgreSQL/create_view:150 |
| `postgreSQL/strings:72` `insert into toasttest values(repeat('1234567890',10000))` | ERROR Insert has filtered data, txn_id = 1491, tracking sql = select tracking_log from information_schema.load_tracking_logs where job_id=15545 | 4（s35=2，s42a=2） | s35:postgreSQL/strings:76, s35:postgreSQL/strings:77, s42a:postgreSQL/strings:76 |
| `postgreSQL/create_view:25` `CREATE VIEW v1 AS SELECT * FROM base_table` | ERROR Getting analyzing error. Detail message: Unknown table 'sqltest_replay_s35_postgresql_create_view.base_table'. | 2（s35=1，s42a=1） | s35:postgreSQL/create_view:26, s42a:postgreSQL/create_view:26 |
| `postgreSQL/create_view:37` `CREATE VIEW v4 AS SELECT * FROM base_table WHERE id IN (SELECT id FROM base_table2)` | ERROR Getting analyzing error. Detail message: Unknown table 'sqltest_replay_s35_postgresql_create_view.base_table'. | 2（s35=1，s42a=1） | s35:postgreSQL/create_view:38, s42a:postgreSQL/create_view:38 |
| `postgreSQL/create_view:41` `CREATE VIEW v6 AS SELECT * FROM base_table WHERE EXISTS (SELECT 1 FROM base_table2)` | ERROR Getting analyzing error. Detail message: Unknown table 'sqltest_replay_s35_postgresql_create_view.base_table'. | 2（s35=1，s42a=1） | s35:postgreSQL/create_view:42, s42a:postgreSQL/create_view:42 |
| `postgreSQL/create_view:43` `CREATE VIEW v7 AS SELECT * FROM base_table WHERE NOT EXISTS (SELECT 1 FROM base_table2)` | ERROR Getting analyzing error. Detail message: Unknown table 'sqltest_replay_s35_postgresql_create_view.base_table'. | 2（s35=1，s42a=1） | s35:postgreSQL/create_view:44, s42a:postgreSQL/create_view:44 |
| `postgreSQL/create_view:45` `CREATE VIEW v8 AS SELECT * FROM base_table WHERE EXISTS (SELECT 1)` | ERROR Getting analyzing error. Detail message: Unknown table 'sqltest_replay_s35_postgresql_create_view.base_table'. | 2（s35=1，s42a=1） | s35:postgreSQL/create_view:46, s42a:postgreSQL/create_view:46 |
| `postgreSQL/with:33` `CREATE VIEW sums_1_100 AS WITH RECURSIVE t(n) AS (     VALUES (1) UNION ALL     SELECT n+1 FROM t WH` | ERROR Getting syntax error at line 2, column 15. Detail message: [PARSE_SYNTAX_ERROR] Syntax error at or near 't' (no viable alternative at input 't'). | 2（s35=0，s42a=2） | s42a:postgreSQL/with:34, s42a:postgreSQL/with:104 |

## 2. P0 结果不同（按差异签名/根因簇聚类）

共 43 条，18 簇。每簇 3 条样本；全部位置见簇尾。

### rows differ: rows 20 != 0（6 条）

模式计数：s35=3，s42a=3
文件计数：`postgreSQL/numeric`=6
建议：P0 结果不同：按根因簇定性（浮点/数值显示、布尔显示、结果集差异等）

样本（每簇最多 3 条）：
- `s35 postgreSQL/numeric:478`
  - 语句：`SELECT t1.id1, t1.id2, t1.result, round(t2.expected, 30) as expected     FROM num_result t1, num_exp_mul t2     WHERE t1.id1 = t2.id1 AND t1.id2 = t2.id2     AND t1.result != round(t2.expected, 30)`
  - Spark 期望原文：`["2\t2\t1179132047626883.5968620000\t1179132047626883.5968621359", "2\t3\t-147998901.4483610000\t-147998901.4483612726", "2\t4\t-267821744976817.8111140000\t-267821744976817.8111137107", "2\t5\t-563049578578.7692430000\t-563049578578.7692425067", "2\t6\t-3224438592470.1844980000\t-3224438592470.1844981193", "2\t7\t2851072985828710.4858840000\t2851072985828710.4858837950", "2\t8\t-2571300635581.1462760000\t-2571300635581.1462764070", "2\t9\t855948866655588.4537420000\t855948866655588.4537415092", "3\t2\t-147998901.4`
  - SR 实际：`[]`
- `s35 postgreSQL/numeric:481`
  - 语句：`SELECT t1.id1, t1.id2, t1.result, t2.expected     FROM num_result t1, num_exp_div t2     WHERE t1.id1 = t2.id1 AND t1.id2 = t2.id2     AND t1.result != t2.expected`
  - Spark 期望原文：`["2\t3\t-7967167.5673780000\t-7967167.5673775051", "2\t4\t-4.4026750000\t-4.4026748005", "2\t5\t-2094.1886690000\t-2094.1886691456", "2\t6\t-365.6859990000\t-365.6859989148", "2\t7\t0.4135750000\t0.4135748378", "2\t8\t-458.5741670000\t-458.5741672173", "2\t9\t1.3775730000\t1.3775729995", "3\t2\t0.0000000000\t-0.0000001255", "3\t4\t0.0000010000\t0.0000005526", "3\t5\t0.0002630000\t0.0002628523", "3\t6\t0.0000460000\t0.0000458991", "3\t7\t0.0000000000\t-0.0000000519", "3\t8\t0.0000580000\t0.0000575580", "3\t9\t0.0000`
  - SR 实际：`[]`
- `s35 postgreSQL/numeric:484`
  - 语句：`SELECT t1.id1, t1.id2, t1.result, round(t2.expected, 80) as expected     FROM num_result t1, num_exp_div t2     WHERE t1.id1 = t2.id1 AND t1.id2 = t2.id2     AND t1.result != round(t2.expected, 80)`
  - Spark 期望原文：`["2\t3\t-7967167.5673780000\t-7967167.5673775051", "2\t4\t-4.4026750000\t-4.4026748005", "2\t5\t-2094.1886690000\t-2094.1886691456", "2\t6\t-365.6859990000\t-365.6859989148", "2\t7\t0.4135750000\t0.4135748378", "2\t8\t-458.5741670000\t-458.5741672173", "2\t9\t1.3775730000\t1.3775729995", "3\t2\t0.0000000000\t-0.0000001255", "3\t4\t0.0000010000\t0.0000005526", "3\t5\t0.0002630000\t0.0002628523", "3\t6\t0.0000460000\t0.0000458991", "3\t7\t0.0000000000\t-0.0000000519", "3\t8\t0.0000580000\t0.0000575580", "3\t9\t0.0000`
  - SR 实际：`[]`
全部位置：
- s35: postgreSQL/numeric: 478,481,484
- s42a: postgreSQL/numeric: 478,481,484

### rows differ: 4 != 0（4 条）

模式计数：s35=2，s42a=2
文件计数：`postgreSQL/window_part1`=4
建议：P0 结果不同：按根因簇定性（浮点/数值显示、布尔显示、结果集差异等）

样本（每簇最多 3 条）：
- `s35 postgreSQL/window_part1:17`
  - 语句：`SELECT last(four) OVER (ORDER BY ten), ten, four FROM tenk1 WHERE unique2 < 10`
  - Spark 期望原文：`["0\t4\t0", "1\t1\t1", "1\t1\t1", "1\t1\t3", "1\t7\t1", "1\t9\t1", "2\t0\t0", "2\t0\t0", "2\t0\t2", "3\t3\t3"]`
  - SR 实际：`["0\t0\t0", "0\t0\t0", "2\t0\t2", "3\t1\t3", "1\t1\t1", "1\t1\t1", "3\t3\t3", "0\t4\t0", "1\t7\t1", "1\t9\t1"]`
- `s35 postgreSQL/window_part1:18`
  - 语句：`SELECT last(ten) OVER (PARTITION BY four), ten, four FROM (SELECT * FROM tenk1 WHERE unique2 < 10 ORDER BY four, ten)s ORDER BY four, ten`
  - Spark 期望原文：`["4\t0\t0", "4\t0\t0", "4\t4\t0", "9\t1\t1", "9\t1\t1", "9\t7\t1", "9\t9\t1", "0\t0\t2", "3\t1\t3", "3\t3\t3"]`
  - SR 实际：`["0\t0\t0", "0\t0\t0", "0\t4\t0", "9\t1\t1", "9\t1\t1", "9\t7\t1", "9\t9\t1", "0\t0\t2", "3\t1\t3", "3\t3\t3"]`
- `s42a postgreSQL/window_part1:17`
  - 语句：`SELECT last(four) OVER (ORDER BY ten), ten, four FROM tenk1 WHERE unique2 < 10`
  - Spark 期望原文：`["0\t4\t0", "1\t1\t1", "1\t1\t1", "1\t1\t3", "1\t7\t1", "1\t9\t1", "2\t0\t0", "2\t0\t0", "2\t0\t2", "3\t3\t3"]`
  - SR 实际：`["0\t0\t0", "0\t0\t0", "2\t0\t2", "3\t1\t3", "1\t1\t1", "1\t1\t1", "3\t3\t3", "0\t4\t0", "1\t7\t1", "1\t9\t1"]`
全部位置：
- s35: postgreSQL/window_part1: 17,18
- s42a: postgreSQL/window_part1: 17,18

### rows differ: -34.84 != 0（3 条）

模式计数：s35=3
文件计数：`postgreSQL/float4`=3
建议：P0 结果不同：按根因簇定性（浮点/数值显示、布尔显示、结果集差异等）

样本（每簇最多 3 条）：
- `s35 postgreSQL/float4:19`
  - 语句：`SELECT '' AS four, f.* FROM FLOAT4_TBL f WHERE f.f1 <> '1004.3'`
  - Spark 期望原文：`["\t-34.84", "\t0.0", "\t1.2345679E-20", "\t1.2345679E20", "\t1004.3"]`
  - SR 实际：`["\t0", "\t-34.84", "\t1.2345679e+20", "\t1.2345679e-20"]`
- `s35 postgreSQL/float4:21`
  - 语句：`SELECT '' AS three, f.* FROM FLOAT4_TBL f WHERE '1004.3' > f.f1`
  - Spark 期望原文：`["\t-34.84", "\t0.0", "\t1.2345679E-20", "\t1004.3"]`
  - SR 实际：`["\t0", "\t-34.84", "\t1.2345679e-20"]`
- `s35 postgreSQL/float4:22`
  - 语句：`SELECT '' AS three, f.* FROM FLOAT4_TBL f WHERE  f.f1 < '1004.3'`
  - Spark 期望原文：`["\t-34.84", "\t0.0", "\t1.2345679E-20", "\t1004.3"]`
  - SR 实际：`["\t0", "\t-34.84", "\t1.2345679e-20"]`
全部位置：
- s35: postgreSQL/float4: 19,21,22

### rows differ: false != 0（3 条）

模式计数：s35=3
文件计数：`postgreSQL/boolean`=3
建议：P0 结果不同：按根因簇定性（浮点/数值显示、布尔显示、结果集差异等）

样本（每簇最多 3 条）：
- `s35 postgreSQL/boolean:56`
  - 语句：`SELECT '' AS f_4, BOOLTBL2.* FROM BOOLTBL2`
  - Spark 期望原文：`["\tfalse", "\tfalse", "\tfalse", "\tfalse"]`
  - SR 实际：`["\t0", "\t0", "\t0", "\t0", "\tNULL"]`
- `s35 postgreSQL/boolean:60`
  - 语句：`SELECT '' AS tf_12_ff_4, BOOLTBL1.*, BOOLTBL2.*    FROM BOOLTBL1, BOOLTBL2    WHERE BOOLTBL2.f1 = BOOLTBL1.f1 or BOOLTBL1.f1 = boolean('true')    ORDER BY BOOLTBL1.f1, BOOLTBL2.f1`
  - Spark 期望原文：`["\tfalse\tfalse", "\tfalse\tfalse", "\tfalse\tfalse", "\tfalse\tfalse", "\ttrue\tfalse", "\ttrue\tfalse", "\ttrue\tfalse", "\ttrue\tfalse", "\ttrue\tfalse", "\ttrue\tfalse", "\ttrue\tfalse", "\ttrue\tfalse", "\ttrue\tfalse", "\ttrue\tfalse", "\ttrue\tfalse", "\ttrue\tfalse"]`
  - SR 实际：`["\t0\t0", "\t0\t0", "\t0\t0", "\t0\t0", "\t1\tNULL", "\t1\tNULL", "\t1\tNULL", "\t1\t0", "\t1\t0", "\t1\t0", "\t1\t0", "\t1\t0", "\t1\t0", "\t1\t0", "\t1\t0", "\t1\t0", "\t1\t0", "\t1\t0", "\t1\t0"]`
- `s35 postgreSQL/boolean:68`
  - 语句：`SELECT '' AS `Not True`, f1    FROM BOOLTBL2    WHERE f1 IS NOT TRUE`
  - Spark 期望原文：`["\tfalse", "\tfalse", "\tfalse", "\tfalse"]`
  - SR 实际：`["\t0", "\t0", "\t0", "\t0", "\tNULL"]`
全部位置：
- s35: postgreSQL/boolean: 56,60,68

### rows differ: -1.2345678901234E-200 != 0（2 条）

模式计数：s35=1，s42a=1
文件计数：`postgreSQL/float8`=2
建议：P0 结果不同：按根因簇定性（浮点/数值显示、布尔显示、结果集差异等）

样本（每簇最多 3 条）：
- `s35 postgreSQL/float8:81`
  - 语句：`SELECT '' AS five, * FROM FLOAT8_TBL`
  - Spark 期望原文：`["\t-1.2345678901234E-200", "\t-1.2345678901234E200", "\t-1004.3", "\t-34.84", "\t0.0"]`
  - SR 实际：`["\t0", "\t1004.3", "\t-34.84", "\t1.2345678901234e+200", "\t1.2345678901234e-200", "\t0", "\t-34.84", "\t-1004.3", "\t-1.2345678901234e+200", "\t-1.2345678901234e-200"]`
- `s42a postgreSQL/float8:81`
  - 语句：`SELECT '' AS five, * FROM FLOAT8_TBL`
  - Spark 期望原文：`["\t-1.2345678901234E-200", "\t-1.2345678901234E200", "\t-1004.3", "\t-34.84", "\t0.0"]`
  - SR 实际：`["\t0", "\t1004.3", "\t-34.84", "\t1.2345678901234e+200", "\t1.2345678901234e-200", "\t0", "\t-34.84", "\t-1004.3", "\t-1.2345678901234e+200", "\t-1.2345678901234e-200"]`
全部位置：
- s35: postgreSQL/float8: 81
- s42a: postgreSQL/float8: 81

### rows differ: -555.500000000000000000 != 123.000000000000000000（2 条）

模式计数：s35=1，s42a=1
文件计数：`postgreSQL/numeric`=2
建议：P0 结果不同：按根因簇定性（浮点/数值显示、布尔显示、结果集差异等）

样本（每簇最多 3 条）：
- `s35 postgreSQL/numeric:558`
  - 语句：`SELECT * FROM num_input_test`
  - Spark 期望原文：`["-555.500000000000000000", "-93853.000000000000000000", "123.000000000000000000", "3245874.000000000000000000", "555.500000000000000000"]`
  - SR 实际：`["123.000000000000000000", "3245873.999999999772983296", "-93852.999999999994494976", "555.500000000000000000", "-555.500000000000000000"]`
- `s42a postgreSQL/numeric:558`
  - 语句：`SELECT * FROM num_input_test`
  - Spark 期望原文：`["-555.500000000000000000", "-93853.000000000000000000", "123.000000000000000000", "3245874.000000000000000000", "555.500000000000000000"]`
  - SR 实际：`["123.000000000000000000", "3245873.999999999772983296", "-93852.999999999994494976", "555.500000000000000000", "-555.500000000000000000"]`
全部位置：
- s35: postgreSQL/numeric: 558
- s42a: postgreSQL/numeric: 558

### rows differ: 1#x#x#hello#true#false#x-03- != 1#2#3#hello#true#false#2010-（2 条）

模式计数：s35=1，s42a=1
文件计数：`postgreSQL/text`=2
建议：P0 结果不同：按根因簇定性（浮点/数值显示、布尔显示、结果集差异等）

样本（每簇最多 3 条）：
- `s35 postgreSQL/text:13`
  - 语句：`select concat_ws('#',1,2,3,'hello',true, false, to_date('20100309','yyyyMMdd'))`
  - Spark 期望原文：`["1#x#x#hello#true#false#x-03-09"]`
  - SR 实际：`["1#2#3#hello#true#false#2010-03-09"]`
- `s42a postgreSQL/text:13`
  - 语句：`select concat_ws('#',1,2,3,'hello',true, false, to_date('20100309','yyyyMMdd'))`
  - Spark 期望原文：`["1#x#x#hello#true#false#x-03-09"]`
  - SR 实际：`["1#2#3#hello#true#false#2010-03-09"]`
全部位置：
- s35: postgreSQL/text: 13
- s42a: postgreSQL/text: 13

### rows differ: 1.00000005E8 != 100000005（2 条）

模式计数：s35=1，s42a=1
文件计数：`postgreSQL/aggregates_part1`=2
建议：P0 结果不同：按根因簇定性（浮点/数值显示、布尔显示、结果集差异等）

样本（每簇最多 3 条）：
- `s35 postgreSQL/aggregates_part1:33`
  - 语句：`SELECT avg(CAST(x AS DOUBLE)), var_pop(CAST(x AS DOUBLE)) FROM (VALUES (100000003), (100000004), (100000006), (100000007)) v(x)`
  - Spark 期望原文：`["1.00000005E8\t2.5"]`
  - SR 实际：`["100000005\t2.500000004967054"]`
- `s42a postgreSQL/aggregates_part1:33`
  - 语句：`SELECT avg(CAST(x AS DOUBLE)), var_pop(CAST(x AS DOUBLE)) FROM (VALUES (100000003), (100000004), (100000006), (100000007)) v(x)`
  - Spark 期望原文：`["1.00000005E8\t2.5"]`
  - SR 实际：`["100000005\t2.500000004967054"]`
全部位置：
- s35: postgreSQL/aggregates_part1: 33
- s42a: postgreSQL/aggregates_part1: 33

### rows differ: 2 != 6（2 条）

模式计数：s35=1，s42a=1
文件计数：`postgreSQL/numeric`=2
建议：P0 结果不同：按根因簇定性（浮点/数值显示、布尔显示、结果集差异等）

样本（每簇最多 3 条）：
- `s35 postgreSQL/numeric:496`
  - 语句：`SELECT t1.id1, t1.result, t2.expected     FROM num_result t1, num_exp_power_10_ln t2     WHERE t1.id1 = t2.id     AND t1.result != t2.expected`
  - Spark 期望原文：`["2\t224790267919917440.0000000000\t224790267919917955.1326161858", "4\t7405685069595001.0000000000\t7405685069594999.0773399947", "5\t5068226527.3212630000\t5068226527.3212726541", "6\t281839893606.9936500000\t281839893606.9937234336", "8\t167361463828.0749000000\t167361463828.0749132007", "9\t107511333880051872.0000000000\t107511333880052007.0414112467"]`
  - SR 实际：`["6\t281839893606.9936513024\t281839893606.9937234336", "8\t167361463828.0748826624\t167361463828.0749132007", "2\t224790267919917467.7942501376\t224790267919917955.1326161858", "5\t5068226527.3212633088\t5068226527.3212726541", "9\t107511333880051852.1637830656\t107511333880052007.0414112467", "4\t7405685069595001.0830290944\t7405685069594999.0773399947"]`
- `s42a postgreSQL/numeric:496`
  - 语句：`SELECT t1.id1, t1.result, t2.expected     FROM num_result t1, num_exp_power_10_ln t2     WHERE t1.id1 = t2.id     AND t1.result != t2.expected`
  - Spark 期望原文：`["2\t224790267919917440.0000000000\t224790267919917955.1326161858", "4\t7405685069595001.0000000000\t7405685069594999.0773399947", "5\t5068226527.3212630000\t5068226527.3212726541", "6\t281839893606.9936500000\t281839893606.9937234336", "8\t167361463828.0749000000\t167361463828.0749132007", "9\t107511333880051872.0000000000\t107511333880052007.0414112467"]`
  - SR 实际：`["6\t281839893606.9936513024\t281839893606.9937234336", "5\t5068226527.3212633088\t5068226527.3212726541", "8\t167361463828.0748826624\t167361463828.0749132007", "4\t7405685069595001.0830290944\t7405685069594999.0773399947", "2\t224790267919917467.7942501376\t224790267919917955.1326161858", "9\t107511333880051852.1637830656\t107511333880052007.0414112467"]`
全部位置：
- s35: postgreSQL/numeric: 496
- s42a: postgreSQL/numeric: 496

### rows differ: Infinity != inf（2 条）

模式计数：s35=1，s42a=1
文件计数：`postgreSQL/aggregates_part1`=2
建议：P0 结果不同：按根因簇定性（浮点/数值显示、布尔显示、结果集差异等）

样本（每簇最多 3 条）：
- `s35 postgreSQL/aggregates_part1:29`
  - 语句：`SELECT avg(CAST(x AS DOUBLE)), var_pop(CAST(x AS DOUBLE)) FROM (VALUES (CAST('1' AS DOUBLE)), (CAST('infinity' AS DOUBLE))) v(x)`
  - Spark 期望原文：`["Infinity\tNaN"]`
  - SR 实际：`["inf\tinf"]`
- `s42a postgreSQL/aggregates_part1:29`
  - 语句：`SELECT avg(CAST(x AS DOUBLE)), var_pop(CAST(x AS DOUBLE)) FROM (VALUES (CAST('1' AS DOUBLE)), (CAST('infinity' AS DOUBLE))) v(x)`
  - Spark 期望原文：`["Infinity\tNaN"]`
  - SR 实际：`["inf\tinf"]`
全部位置：
- s35: postgreSQL/aggregates_part1: 29
- s42a: postgreSQL/aggregates_part1: 29

### rows differ: NaN != 1（2 条）

模式计数：s35=1，s42a=1
文件计数：`postgreSQL/float8`=2
建议：P0 结果不同：按根因簇定性（浮点/数值显示、布尔显示、结果集差异等）

样本（每簇最多 3 条）：
- `s35 postgreSQL/float8:44`
  - 语句：`SELECT power(double('1'), double('NaN'))`
  - Spark 期望原文：`["NaN"]`
  - SR 实际：`["1"]`
- `s42a postgreSQL/float8:44`
  - 语句：`SELECT power(double('1'), double('NaN'))`
  - Spark 期望原文：`["NaN"]`
  - SR 实际：`["1"]`
全部位置：
- s35: postgreSQL/float8: 44
- s42a: postgreSQL/float8: 44

### rows differ: \x De Ad Be Ef != \\x De Ad Be Ef（2 条）

模式计数：s35=1，s42a=1
文件计数：`postgreSQL/strings`=2
建议：P0 结果不同：按根因簇定性（浮点/数值显示、布尔显示、结果集差异等）

样本（每簇最多 3 条）：
- `s35 postgreSQL/strings:3`
  - 语句：`SELECT binary('\\x De Ad Be Ef ')`
  - Spark 期望原文：`["\\x De Ad Be Ef"]`
  - SR 实际：`["\\\\x De Ad Be Ef "]`
- `s42a postgreSQL/strings:3`
  - 语句：`SELECT binary('\\x De Ad Be Ef ')`
  - Spark 期望原文：`["\\x De Ad Be Ef"]`
  - SR 实际：`["\\\\x De Ad Be Ef "]`
全部位置：
- s35: postgreSQL/strings: 3
- s42a: postgreSQL/strings: 3

### rows differ: hi != hi（2 条）

模式计数：s35=1，s42a=1
文件计数：`postgreSQL/strings`=2
建议：P0 结果不同：按根因簇定性（浮点/数值显示、布尔显示、结果集差异等）

样本（每簇最多 3 条）：
- `s35 postgreSQL/strings:107`
  - 语句：`SELECT rpad('hi', 5)`
  - Spark 期望原文：`["hi"]`
  - SR 实际：`["hi   "]`
- `s42a postgreSQL/strings:107`
  - 语句：`SELECT rpad('hi', 5)`
  - Spark 期望原文：`["hi"]`
  - SR 实际：`["hi   "]`
全部位置：
- s35: postgreSQL/strings: 107
- s42a: postgreSQL/strings: 107

### rows differ: rows 0 != 1（2 条）

模式计数：s35=2
文件计数：`postgreSQL/boolean`=1，`postgreSQL/float4`=1
建议：P0 结果不同：按根因簇定性（浮点/数值显示、布尔显示、结果集差异等）

样本（每簇最多 3 条）：
- `s35 postgreSQL/boolean:66`
  - 语句：`SELECT '' AS `Not False`, f1    FROM BOOLTBL2    WHERE f1 IS NOT FALSE`
  - Spark 期望原文：`[]`
  - SR 实际：`["\tNULL"]`
- `s35 postgreSQL/float4:20`
  - 语句：`SELECT '' AS one, f.* FROM FLOAT4_TBL f WHERE f.f1 = '1004.3'`
  - Spark 期望原文：`[]`
  - SR 实际：`["\t1004.3"]`
全部位置：
- s35: postgreSQL/boolean: 66; postgreSQL/float4: 20

### rows differ: rows 1 != 0（2 条）

模式计数：s35=1，s42a=1
文件计数：`postgreSQL/with`=2
建议：P0 结果不同：按根因簇定性（浮点/数值显示、布尔显示、结果集差异等）

样本（每簇最多 3 条）：
- `s35 postgreSQL/with:43`
  - 语句：`select * from test`
  - Spark 期望原文：`["42"]`
  - SR 实际：`[]`
- `s42a postgreSQL/with:100`
  - 语句：`select * from test`
  - Spark 期望原文：`["42"]`
  - SR 实际：`[]`
全部位置：
- s35: postgreSQL/with: 43
- s42a: postgreSQL/with: 100

### rows differ: rows 1 != 10（2 条）

模式计数：s35=1，s42a=1
文件计数：`postgreSQL/select_having`=2
建议：P0 结果不同：按根因簇定性（浮点/数值显示、布尔显示、结果集差异等）

样本（每簇最多 3 条）：
- `s35 postgreSQL/select_having:19`
  - 语句：`SELECT 1 AS one FROM test_having HAVING 1 < 2`
  - Spark 期望原文：`["1"]`
  - SR 实际：`["1", "1", "1", "1", "1", "1", "1", "1", "1", "1"]`
- `s42a postgreSQL/select_having:19`
  - 语句：`SELECT 1 AS one FROM test_having HAVING 1 < 2`
  - Spark 期望原文：`["1"]`
  - SR 实际：`["1", "1", "1", "1", "1", "1", "1", "1", "1", "1"]`
全部位置：
- s35: postgreSQL/select_having: 19
- s42a: postgreSQL/select_having: 19

### rows differ: rows 2 != 0（2 条）

模式计数：s35=1，s42a=1
文件计数：`postgreSQL/union`=2
建议：P0 结果不同：按根因簇定性（浮点/数值显示、布尔显示、结果集差异等）

样本（每簇最多 3 条）：
- `s35 postgreSQL/union:51`
  - 语句：`SELECT q1 FROM int8_tbl EXCEPT (((SELECT q2 FROM int8_tbl ORDER BY q2 LIMIT 1))) ORDER BY 1`
  - Spark 期望原文：`["123", "4567890123456789"]`
  - SR 实际：`[]`
- `s42a postgreSQL/union:51`
  - 语句：`SELECT q1 FROM int8_tbl EXCEPT (((SELECT q2 FROM int8_tbl ORDER BY q2 LIMIT 1))) ORDER BY 1`
  - Spark 期望原文：`["123", "4567890123456789"]`
  - SR 实际：`[]`
全部位置：
- s35: postgreSQL/union: 51
- s42a: postgreSQL/union: 51

### rows differ: -0044-03-15 != NULL（1 条）

模式计数：s35=1
文件计数：`postgreSQL/date`=1
建议：P0 结果不同：按根因簇定性（浮点/数值显示、布尔显示、结果集差异等）

样本（每簇最多 3 条）：
- `s35 postgreSQL/date:55`
  - 语句：`select make_date(-44, 3, 15)`
  - Spark 期望原文：`["-0044-03-15"]`
  - SR 实际：`["NULL"]`
全部位置：
- s35: postgreSQL/date: 55

## 3. P1 Spark 报错而方言有结果（按 Spark 错误类聚类）

共 77 条，9 簇。每簇 3 条样本；全部位置见簇尾。

### spark error: CAST_INVALID_INPUT（26 条）

模式计数：s35=26
文件计数：`postgreSQL/boolean`=15，`postgreSQL/float4`=4，`postgreSQL/float8`=4，`postgreSQL/text`=2，`postgreSQL/union`=1
建议：P1 Spark 报错而方言返回结果：按根因簇补类型/范围/参数校验

样本（每簇最多 3 条）：
- `s35 postgreSQL/boolean:6`
  - 语句：`SELECT boolean('test') AS error`
  - Spark 期望原文：`ERROR CAST_INVALID_INPUT`
  - SR 实际：`["NULL"]`
- `s35 postgreSQL/float4:11`
  - 语句：`SELECT float('N A N')`
  - Spark 期望原文：`ERROR CAST_INVALID_INPUT`
  - SR 实际：`["NULL"]`
- `s35 postgreSQL/float8:15`
  - 语句：`SELECT double('N A N')`
  - Spark 期望原文：`ERROR CAST_INVALID_INPUT`
  - SR 实际：`["NULL"]`
全部位置：
- s35: postgreSQL/boolean: 6,8,11,14,15,16,17,18,19,20,22,24,25,38,39; postgreSQL/float4: 11,12,13,17; postgreSQL/float8: 15,16,17,21; postgreSQL/text: 7,8; postgreSQL/union: 65

### spark error: INVALID_FORMAT.ESC_IN_THE_MIDDLE（16 条）

模式计数：s35=8，s42a=8
文件计数：`postgreSQL/strings`=16
建议：P1 Spark 报错而方言返回结果：按根因簇补类型/范围/参数校验

样本（每簇最多 3 条）：
- `s35 postgreSQL/strings:54`
  - 语句：`SELECT 'maca' LIKE 'm%aca' ESCAPE '%' AS `true``
  - Spark 期望原文：`ERROR INVALID_FORMAT.ESC_IN_THE_MIDDLE`
  - SR 实际：`["1"]`
- `s35 postgreSQL/strings:55`
  - 语句：`SELECT 'maca' NOT LIKE 'm%aca' ESCAPE '%' AS `false``
  - Spark 期望原文：`ERROR INVALID_FORMAT.ESC_IN_THE_MIDDLE`
  - SR 实际：`["0"]`
- `s35 postgreSQL/strings:56`
  - 语句：`SELECT 'ma%a' LIKE 'm%a%%a' ESCAPE '%' AS `true``
  - Spark 期望原文：`ERROR INVALID_FORMAT.ESC_IN_THE_MIDDLE`
  - SR 实际：`["1"]`
全部位置：
- s35: postgreSQL/strings: 54,55,56,57,58,59,60,61
- s42a: postgreSQL/strings: 54,55,56,57,58,59,60,61

### spark error: ARITHMETIC_OVERFLOW（10 条）

模式计数：s35=10
文件计数：`postgreSQL/int4`=6，`postgreSQL/int8`=4
建议：P1 Spark 报错而方言返回结果：按根因簇补类型/范围/参数校验

样本（每簇最多 3 条）：
- `s35 postgreSQL/int4:21`
  - 语句：`SELECT '' AS five, i.f1, i.f1 * smallint('2') AS x FROM INT4_TBL i`
  - Spark 期望原文：`ERROR ARITHMETIC_OVERFLOW`
  - SR 实际：`["\t-2147483647\t2", "\t-123456\t-246912", "\t0\t0", "\t123456\t246912", "\t2147483647\t-2"]`
- `s35 postgreSQL/int8:40`
  - 语句：`SELECT '' AS three, q1, q2, q1 * q2 AS multiply FROM INT8_TBL`
  - Spark 期望原文：`ERROR ARITHMETIC_OVERFLOW`
  - SR 实际：`["\t123\t456\t56088", "\t123\t4567890123456789\t561850485185185047", "\t4567890123456789\t123\t561850485185185047", "\t4567890123456789\t4567890123456789\t4868582358072306617", "\t4567890123456789\t-4567890123456789\t-4868582358072306617"]`
- `s35 postgreSQL/int4:23`
  - 语句：`SELECT '' AS five, i.f1, i.f1 * int('2') AS x FROM INT4_TBL i`
  - Spark 期望原文：`ERROR ARITHMETIC_OVERFLOW`
  - SR 实际：`["\t-2147483647\t2", "\t-123456\t-246912", "\t0\t0", "\t123456\t246912", "\t2147483647\t-2"]`
全部位置：
- s35: postgreSQL/int4: 21,23,25,27,29,31; postgreSQL/int8: 40,79,82,85

### spark error: CAST_OVERFLOW（8 条）

模式计数：s35=8
文件计数：`postgreSQL/float4`=3，`postgreSQL/float8`=1，`postgreSQL/int8`=4
建议：P1 Spark 报错而方言返回结果：按根因簇补类型/范围/参数校验

样本（每簇最多 3 条）：
- `s35 postgreSQL/float4:35`
  - 语句：`SELECT int(float('2147483647'))`
  - Spark 期望原文：`ERROR CAST_OVERFLOW`
  - SR 实际：`["2147483647"]`
- `s35 postgreSQL/float8:93`
  - 语句：`SELECT bigint(double('-9223372036854780000'))`
  - Spark 期望原文：`ERROR CAST_OVERFLOW`
  - SR 实际：`["-9223372036854775808"]`
- `s35 postgreSQL/int8:66`
  - 语句：`SELECT CAST(q1 AS int) FROM int8_tbl WHERE q2 <> 456`
  - Spark 期望原文：`ERROR CAST_OVERFLOW`
  - SR 实际：`["123", "-869367531", "-869367531", "-869367531"]`
全部位置：
- s35: postgreSQL/float4: 35,37,41; postgreSQL/float8: 93; postgreSQL/int8: 66,68,72,78

### spark error: INVALID_TEMP_OBJ_REFERENCE（6 条）

模式计数：s35=3，s42a=3
文件计数：`postgreSQL/create_view`=6
建议：P1 Spark 报错而方言返回结果：按根因簇补类型/范围/参数校验

样本（每簇最多 3 条）：
- `s35 postgreSQL/create_view:27`
  - 语句：`CREATE VIEW v1_temp AS SELECT * FROM temp_table`
  - Spark 期望原文：`ERROR INVALID_TEMP_OBJ_REFERENCE`
  - SR 实际：`[]`
- `s35 postgreSQL/create_view:61`
  - 语句：`CREATE VIEW temporal1 AS SELECT * FROM t1 CROSS JOIN tt`
  - Spark 期望原文：`ERROR INVALID_TEMP_OBJ_REFERENCE`
  - SR 实际：`[]`
- `s35 postgreSQL/create_view:71`
  - 语句：`CREATE VIEW temporal5 AS SELECT * FROM t1 WHERE num IN (SELECT num FROM t1 WHERE EXISTS (SELECT 1 FROM tt))`
  - Spark 期望原文：`ERROR INVALID_TEMP_OBJ_REFERENCE`
  - SR 实际：`[]`
全部位置：
- s35: postgreSQL/create_view: 27,61,71
- s42a: postgreSQL/create_view: 27,61,71

### spark error: DIVIDE_BY_ZERO（4 条）

模式计数：s35=4
文件计数：`postgreSQL/int8`=3，`postgreSQL/select_having`=1
建议：P1 Spark 报错而方言返回结果：按根因簇补类型/范围/参数校验

样本（每簇最多 3 条）：
- `s35 postgreSQL/int8:62`
  - 语句：`select bigint('9223372036854775800') / bigint('0')`
  - Spark 期望原文：`ERROR DIVIDE_BY_ZERO`
  - SR 实际：`["NULL"]`
- `s35 postgreSQL/select_having:20`
  - 语句：`SELECT 1 AS one FROM test_having WHERE 1/a = 1 HAVING 1 < 2`
  - Spark 期望原文：`ERROR DIVIDE_BY_ZERO`
  - SR 实际：`["1"]`
- `s35 postgreSQL/int8:63`
  - 语句：`select bigint('-9223372036854775808') / smallint('0')`
  - Spark 期望原文：`ERROR DIVIDE_BY_ZERO`
  - SR 实际：`["NULL"]`
全部位置：
- s35: postgreSQL/int8: 62,63,64; postgreSQL/select_having: 20

### spark error: _LEGACY_ERROR_TEMP_2000（3 条）

模式计数：s35=3
文件计数：`postgreSQL/date`=3
建议：P1 Spark 报错而方言返回结果：按根因簇补类型/范围/参数校验

样本（每簇最多 3 条）：
- `s35 postgreSQL/date:56`
  - 语句：`select make_date(2013, 2, 30)`
  - Spark 期望原文：`ERROR _LEGACY_ERROR_TEMP_2000`
  - SR 实际：`["NULL"]`
- `s35 postgreSQL/date:57`
  - 语句：`select make_date(2013, 13, 1)`
  - Spark 期望原文：`ERROR _LEGACY_ERROR_TEMP_2000`
  - SR 实际：`["NULL"]`
- `s35 postgreSQL/date:58`
  - 语句：`select make_date(2013, 11, -1)`
  - Spark 期望原文：`ERROR _LEGACY_ERROR_TEMP_2000`
  - SR 实际：`["NULL"]`
全部位置：
- s35: postgreSQL/date: 56,57,58

### spark error: INVALID_INLINE_TABLE.FAILED_SQL_EXPRESSION_EVALUATION（2 条）

模式计数：s35=2
文件计数：`postgreSQL/boolean`=1，`postgreSQL/window_part4`=1
建议：P1 Spark 报错而方言返回结果：按根因簇补类型/范围/参数校验

样本（每簇最多 3 条）：
- `s35 postgreSQL/boolean:55`
  - 语句：`INSERT INTO BOOLTBL2    VALUES (boolean('XXX'))`
  - Spark 期望原文：`ERROR INVALID_INLINE_TABLE.FAILED_SQL_EXPRESSION_EVALUATION`
  - SR 实际：`[]`
- `s35 postgreSQL/window_part4:38`
  - 语句：`SELECT a, b,        SUM(b) OVER(ORDER BY A ROWS BETWEEN 1 PRECEDING AND CURRENT ROW) FROM (VALUES(1,1),(2,2),(3,(cast('nan' as int))),(4,3),(5,4)) t(a,b)`
  - Spark 期望原文：`ERROR INVALID_INLINE_TABLE.FAILED_SQL_EXPRESSION_EVALUATION`
  - SR 实际：`["1\t1\t1", "2\t2\t3", "3\tNULL\t2", "4\t3\t3", "5\t4\t7"]`
全部位置：
- s35: postgreSQL/boolean: 55; postgreSQL/window_part4: 38

### spark error: UNRESOLVED_COLUMN.WITH_SUGGESTION（2 条）

模式计数：s35=1，s42a=1
文件计数：`postgreSQL/select_having`=2
建议：P1 Spark 报错而方言返回结果：按根因簇补类型/范围/参数校验

样本（每簇最多 3 条）：
- `s35 postgreSQL/select_having:17`
  - 语句：`SELECT 1 AS one FROM test_having HAVING a > 1`
  - Spark 期望原文：`ERROR UNRESOLVED_COLUMN.WITH_SUGGESTION`
  - SR 实际：`["1", "1", "1", "1", "1", "1", "1", "1"]`
- `s42a postgreSQL/select_having:17`
  - 语句：`SELECT 1 AS one FROM test_having HAVING a > 1`
  - Spark 期望原文：`ERROR UNRESOLVED_COLUMN.WITH_SUGGESTION`
  - SR 实际：`["1", "1", "1", "1", "1", "1", "1", "1"]`
全部位置：
- s35: postgreSQL/select_having: 17
- s42a: postgreSQL/select_having: 17

## 4. P2 方言报错而 Spark 有结果（按报错正文聚类）

共 285 条，40 簇。每簇 3 条样本；全部位置见簇尾。

### dialect error: Unknown table ?.（71 条）

模式计数：s35=33，s42a=38
文件计数：`postgreSQL/create_view`=50，`postgreSQL/float8`=4，`postgreSQL/join`=8，`postgreSQL/window_part1`=4，`postgreSQL/with`=5
建议：P2 方言报错而 Spark 有结果：按根因簇定性（低成本修/归 unsupported/已知差异）

样本（每簇最多 3 条）：
- `s35 postgreSQL/create_view:28`
  - 语句：`CREATE TEMP VIEW v2_temp AS SELECT * FROM base_table`
  - Spark 期望原文：`[]`
  - SR 实际：`ERROR Getting analyzing error. Detail message: Unknown table 'sqltest_replay_s35_postgresql_create_view.base_table'.`
- `s35 postgreSQL/float8:49`
  - 语句：`SELECT '' AS bad, f.f1 * '1e200' from UPDATED_FLOAT8_TBL f`
  - Spark 期望原文：`["\t-1.0042999999999999E203", "\t-1.2345678901234", "\t-3.484E201", "\t-Infinity", "\t0.0"]`
  - SR 实际：`ERROR Getting analyzing error. Detail message: Unknown table 'sqltest_replay_s35_postgresql_float8.UPDATED_FLOAT8_TBL'.`
- `s35 postgreSQL/join:110`
  - 语句：`SELECT a.f1 FROM tt4 a LEFT JOIN (         SELECT b.f1         FROM tt3 b LEFT JOIN tt3 c ON (b.f1 = c.f1)         WHERE c.f1 IS NULL ) AS d ON (a.f1 = d.f1) WHERE d.f1 IS NULL`
  - Spark 期望原文：`["0", "1", "9999"]`
  - SR 实际：`ERROR Getting analyzing error. Detail message: Unknown table 'sqltest_replay_s35_postgresql_join.tt3'.`
全部位置：
- s35: postgreSQL/create_view: 28,29,34,40,63,66,69,79,81,93,94,95,96,98,99,100,101,103,104,105,106,108,109,110,111; postgreSQL/float8: 49,50; postgreSQL/join: 110,120,122,126; postgreSQL/window_part1: 39,40
- s42a: postgreSQL/create_view: 28,29,34,40,63,66,69,79,81,93,94,95,96,98,99,100,101,103,104,105,106,108,109,110,111; postgreSQL/float8: 49,50; postgreSQL/join: 110,120,122,126; postgreSQL/window_part1: 39,40; postgreSQL/with: 5,7,32,102,103

### dialect error: ERROR Insert has filtered data, txn_id = N, tracking sql = select tracking_log from information_sche（60 条）

模式计数：s35=30，s42a=30
文件计数：`postgreSQL/numeric`=52，`postgreSQL/strings`=8
建议：P2 方言报错而 Spark 有结果：按根因簇定性（低成本修/归 unsupported/已知差异）

样本（每簇最多 3 条）：
- `s35 postgreSQL/numeric:13`
  - 语句：`INSERT INTO num_exp_div VALUES (0,0,double('NaN'))`
  - Spark 期望原文：`[]`
  - SR 实际：`ERROR Insert has filtered data, txn_id = 933, tracking sql = select tracking_log from information_schema.load_tracking_logs where job_id=14728`
- `s35 postgreSQL/strings:72`
  - 语句：`insert into toasttest values(repeat('1234567890',10000))`
  - Spark 期望原文：`[]`
  - SR 实际：`ERROR Insert has filtered data, txn_id = 1491, tracking sql = select tracking_log from information_schema.load_tracking_logs where job_id=15545`
- `s35 postgreSQL/numeric:17`
  - 语句：`INSERT INTO num_exp_div VALUES (0,1,double('NaN'))`
  - Spark 期望原文：`[]`
  - SR 实际：`ERROR Insert has filtered data, txn_id = 937, tracking sql = select tracking_log from information_schema.load_tracking_logs where job_id=14732`
全部位置：
- s35: postgreSQL/numeric: 13,17,53,57,93,97,133,137,173,177,213,217,253,257,293,297,333,337,373,377,420,421,430,431,440,441; postgreSQL/strings: 72,73,74,75
- s42a: postgreSQL/numeric: 13,17,53,57,93,97,133,137,173,177,213,217,253,257,293,297,333,337,373,377,420,421,430,431,440,441; postgreSQL/strings: 72,73,74,75

### dialect error: [PARSE_SYNTAX_ERROR] Syntax error at or near ? (no viable alternative at input ?).（27 条）

模式计数：s35=1，s42a=26
文件计数：`postgreSQL/comments`=2，`postgreSQL/with`=25
建议：P2 方言报错而 Spark 有结果：按根因簇定性（低成本修/归 unsupported/已知差异）

样本（每簇最多 3 条）：
- `s35 postgreSQL/comments:5`
  - 语句：`/* SELECT 'trailing' as x1; -- inside block comment */  /* This block comment surrounds a query which itself has a block comment... SELECT /* embedded single line */ 'embedded' AS x2; */  SELECT -- continued after the following block comments... /* Deeply nested comment.    This includes a single ap`
  - Spark 期望原文：`["deeply nested example"]`
  - SR 实际：`ERROR Getting syntax error at line 1, column 0. Detail message: [PARSE_SYNTAX_ERROR] Syntax error at or near '*/' (no viable alternative at input '*/').`
- `s42a postgreSQL/with:2`
  - 语句：`WITH RECURSIVE t(n) AS (     VALUES (1) UNION ALL     SELECT n+1 FROM t WHERE n < 100 ) SELECT sum(n) FROM t`
  - Spark 期望原文：`["5050"]`
  - SR 实际：`ERROR Getting syntax error at line 1, column 15. Detail message: [PARSE_SYNTAX_ERROR] Syntax error at or near 't' (no viable alternative at input 'WITH RECURSIVE t').`
- `s42a postgreSQL/comments:5`
  - 语句：`/* SELECT 'trailing' as x1; -- inside block comment */  /* This block comment surrounds a query which itself has a block comment... SELECT /* embedded single line */ 'embedded' AS x2; */  SELECT -- continued after the following block comments... /* Deeply nested comment.    This includes a single ap`
  - Spark 期望原文：`["deeply nested example"]`
  - SR 实际：`ERROR Getting syntax error at line 1, column 0. Detail message: [PARSE_SYNTAX_ERROR] Syntax error at or near '*/' (no viable alternative at input '*/').`
全部位置：
- s35: postgreSQL/comments: 5
- s42a: postgreSQL/comments: 5; postgreSQL/with: 2,3,4,6,12,23,24,25,26,28,33,35,38,39,40,43,44,45,46,47,69,70,71,72,75

### dialect error: The value expression of a PRECEDING/FOLLOWING clause of a RANGE window must be implicitly convertabl（20 条）

模式计数：s35=10，s42a=10
文件计数：`postgreSQL/window_part2`=20
建议：P2 方言报错而 Spark 有结果：按根因簇定性（低成本修/归 unsupported/已知差异）

样本（每簇最多 3 条）：
- `s35 postgreSQL/window_part2:17`
  - 语句：`select id, f_float4, first(id) over w, last(id) over w from numerics window w as (order by f_float4 range between              1 preceding and 1 following)`
  - Spark 期望原文：`["1\t-3.0\t1\t1", "2\t-1.0\t2\t3", "3\t0.0\t2\t3", "4\t1.1\t4\t6", "5\t1.12\t4\t6", "6\t2.0\t4\t6", "7\t100.0\t7\t7"]`
  - SR 实际：`ERROR Getting analyzing error from line 1, column 21 to line 1, column 36. Detail message: The value expression of a PRECEDING/FOLLOWING clause of a RANGE window must be implicitly convertable to the ORDER BY expression's type: 1 cannot be implicitly converted to `sqltest_replay_s35_postgresql_window_part2`.`numerics`.`f_float4`.`
- `s35 postgreSQL/window_part2:18`
  - 语句：`select id, f_float4, first(id) over w, last(id) over w from numerics window w as (order by f_float4 range between              1 preceding and 1.1 following)`
  - Spark 期望原文：`["1\t-3.0\t1\t1", "2\t-1.0\t2\t3", "3\t0.0\t2\t4", "4\t1.1\t4\t6", "5\t1.12\t4\t6", "6\t2.0\t4\t6", "7\t100.0\t7\t7"]`
  - SR 实际：`ERROR Getting analyzing error from line 1, column 21 to line 1, column 36. Detail message: The value expression of a PRECEDING/FOLLOWING clause of a RANGE window must be implicitly convertable to the ORDER BY expression's type: 1 cannot be implicitly converted to `sqltest_replay_s35_postgresql_window_part2`.`numerics`.`f_float4`.`
- `s35 postgreSQL/window_part2:19`
  - 语句：`select id, f_float4, first(id) over w, last(id) over w from numerics window w as (order by f_float4 range between              'inf' preceding and 'inf' following)`
  - Spark 期望原文：`["1\t-3.0\t1\t7", "2\t-1.0\t1\t7", "3\t0.0\t1\t7", "4\t1.1\t1\t7", "5\t1.12\t1\t7", "6\t2.0\t1\t7", "7\t100.0\t1\t7"]`
  - SR 实际：`ERROR Getting analyzing error from line 1, column 21 to line 1, column 36. Detail message: The value expression of a PRECEDING/FOLLOWING clause of a RANGE window must be implicitly convertable to the ORDER BY expression's type: 'inf' cannot be implicitly converted to `sqltest_replay_s35_postgresql_window_part2`.`numerics`.`f_float4`.`
全部位置：
- s35: postgreSQL/window_part2: 17,18,19,20,21,22,23,24,26,27
- s42a: postgreSQL/window_part2: 17,18,19,20,21,22,23,24,26,27

### dialect error: Unsupported expr ? in ORDER BY clause.（10 条）

模式计数：s35=5，s42a=5
文件计数：`postgreSQL/groupingsets`=10
建议：P2 方言报错而 Spark 有结果：按根因簇定性（低成本修/归 unsupported/已知差异）

样本（每簇最多 3 条）：
- `s35 postgreSQL/groupingsets:36`
  - 语句：`select a, b, grouping(a), grouping(b), sum(v), count(*), max(v)   from gstest1 group by grouping sets ((a),(b)) order by 3,4,1,2 /* 3,1,2 */`
  - Spark 期望原文：`["1\tNULL\t0\t1\t60\t5\t14", "2\tNULL\t0\t1\t15\t1\t15", "3\tNULL\t0\t1\t33\t2\t17", "4\tNULL\t0\t1\t37\t2\t19", "NULL\t1\t1\t0\t58\t4\t19", "NULL\t2\t1\t0\t25\t2\t13", "NULL\t3\t1\t0\t45\t3\t16", "NULL\t4\t1\t0\t17\t1\t17"]`
  - SR 实际：`ERROR Getting analyzing error from line 1, column 13 to line 1, column 23. Detail message: Unsupported expr 'grouping(`sqltest_replay_s35_postgresql_groupingsets`.`gstest1`.`a`)' in ORDER BY clause.`
- `s35 postgreSQL/groupingsets:37`
  - 语句：`select a, b, grouping(a), grouping(b), sum(v), count(*), max(v)   from gstest1 group by cube(a,b) order by 3,4,1,2 /* 3,1,2 */`
  - Spark 期望原文：`["1\t1\t0\t0\t21\t2\t11", "1\t2\t0\t0\t25\t2\t13", "1\t3\t0\t0\t14\t1\t14", "2\t3\t0\t0\t15\t1\t15", "3\t3\t0\t0\t16\t1\t16", "3\t4\t0\t0\t17\t1\t17", "4\t1\t0\t0\t37\t2\t19", "1\tNULL\t0\t1\t60\t5\t14", "2\tNULL\t0\t1\t15\t1\t15", "3\tNULL\t0\t1\t33\t2\t17", "4\tNULL\t0\t1\t37\t2\t19", "NULL\t1\t1\t0\t58\t4\t19", "NULL\t2\t1\t0\t25\t2\t13", "NULL\t3\t1\t0\t45\t3\t16", "NULL\t4\t1\t0\t17\t1\t17", "NULL\tNULL\t1\t1\t145\t10\t19"]`
  - SR 实际：`ERROR Getting analyzing error from line 1, column 13 to line 1, column 23. Detail message: Unsupported expr 'grouping(`sqltest_replay_s35_postgresql_groupingsets`.`gstest1`.`a`)' in ORDER BY clause.`
- `s35 postgreSQL/groupingsets:39`
  - 语句：`select unhashable_col, unsortable_col,        grouping(unhashable_col), grouping(unsortable_col),        count(*), sum(v)   from gstest4 group by grouping sets ((unhashable_col),(unsortable_col))  order by 3, 4, 6 /* 3, 5 */`
  - Spark 期望原文：`["0\tNULL\t0\t1\t2\t17", "1\tNULL\t0\t1\t2\t34", "2\tNULL\t0\t1\t2\t68", "3\tNULL\t0\t1\t2\t136", "NULL\t2\t1\t0\t4\t60", "NULL\t1\t1\t0\t4\t195"]`
  - SR 实际：`ERROR Getting analyzing error from line 2, column 7 to line 2, column 30. Detail message: Unsupported expr 'grouping(`sqltest_replay_s35_postgresql_groupingsets`.`gstest4`.`unhashable_col`)' in ORDER BY clause.`
全部位置：
- s35: postgreSQL/groupingsets: 36,37,39,40,45
- s42a: postgreSQL/groupingsets: 36,37,39,40,45

### dialect error: Invalid date or timestamp literal: today.（8 条）

模式计数：s35=4，s42a=4
文件计数：`postgreSQL/date`=4，`postgreSQL/timestamp`=4
建议：P2 方言报错而 Spark 有结果：按根因簇定性（低成本修/归 unsupported/已知差异）

样本（每簇最多 3 条）：
- `s35 postgreSQL/date:49`
  - 语句：`SELECT date 'today' - date 'tomorrow' AS `One day``
  - Spark 期望原文：`["-1 days"]`
  - SR 实际：`ERROR Getting syntax error from line 1, column 7 to line 1, column 12. Detail message: Invalid date or timestamp literal: today.`
- `s35 postgreSQL/timestamp:3`
  - 语句：`INSERT INTO TIMESTAMP_TBL VALUES (timestamp'today')`
  - Spark 期望原文：`[]`
  - SR 实际：`ERROR Getting syntax error from line 1, column 34 to line 1, column 43. Detail message: Invalid date or timestamp literal: today.`
- `s35 postgreSQL/date:52`
  - 语句：`SELECT date 'today' - date 'yesterday' AS `One day``
  - Spark 期望原文：`["1 days"]`
  - SR 实际：`ERROR Getting syntax error from line 1, column 7 to line 1, column 12. Detail message: Invalid date or timestamp literal: today.`
全部位置：
- s35: postgreSQL/date: 49,52; postgreSQL/timestamp: 3,8
- s42a: postgreSQL/date: 49,52; postgreSQL/timestamp: 3,8

### dialect error: Invalid date or timestamp literal: tomorrow.（8 条）

模式计数：s35=4，s42a=4
文件计数：`postgreSQL/date`=4，`postgreSQL/timestamp`=4
建议：P2 方言报错而 Spark 有结果：按根因簇定性（低成本修/归 unsupported/已知差异）

样本（每簇最多 3 条）：
- `s35 postgreSQL/date:51`
  - 语句：`SELECT date 'tomorrow' - date 'today' AS `One day``
  - Spark 期望原文：`["1 days"]`
  - SR 实际：`ERROR Getting syntax error from line 1, column 7 to line 1, column 12. Detail message: Invalid date or timestamp literal: tomorrow.`
- `s35 postgreSQL/timestamp:5`
  - 语句：`INSERT INTO TIMESTAMP_TBL VALUES (timestamp'tomorrow')`
  - Spark 期望原文：`[]`
  - SR 实际：`ERROR Getting syntax error from line 1, column 34 to line 1, column 43. Detail message: Invalid date or timestamp literal: tomorrow.`
- `s35 postgreSQL/date:53`
  - 语句：`SELECT date 'tomorrow' - date 'yesterday' AS `Two days``
  - Spark 期望原文：`["2 days"]`
  - SR 实际：`ERROR Getting syntax error from line 1, column 7 to line 1, column 12. Detail message: Invalid date or timestamp literal: tomorrow.`
全部位置：
- s35: postgreSQL/date: 51,53; postgreSQL/timestamp: 5,9
- s42a: postgreSQL/date: 51,53; postgreSQL/timestamp: 5,9

### dialect error: Invalid date or timestamp literal: yesterday.（8 条）

模式计数：s35=4，s42a=4
文件计数：`postgreSQL/date`=4，`postgreSQL/timestamp`=4
建议：P2 方言报错而 Spark 有结果：按根因簇定性（低成本修/归 unsupported/已知差异）

样本（每簇最多 3 条）：
- `s35 postgreSQL/date:48`
  - 语句：`SELECT date 'yesterday' - date 'today' AS `One day``
  - Spark 期望原文：`["-1 days"]`
  - SR 实际：`ERROR Getting syntax error from line 1, column 7 to line 1, column 12. Detail message: Invalid date or timestamp literal: yesterday.`
- `s35 postgreSQL/timestamp:4`
  - 语句：`INSERT INTO TIMESTAMP_TBL VALUES (timestamp'yesterday')`
  - Spark 期望原文：`[]`
  - SR 实际：`ERROR Getting syntax error from line 1, column 34 to line 1, column 43. Detail message: Invalid date or timestamp literal: yesterday.`
- `s35 postgreSQL/date:50`
  - 语句：`SELECT date 'yesterday' - date 'tomorrow' AS `Two days``
  - Spark 期望原文：`["-2 days"]`
  - SR 实际：`ERROR Getting syntax error from line 1, column 7 to line 1, column 12. Detail message: Invalid date or timestamp literal: yesterday.`
全部位置：
- s35: postgreSQL/date: 48,50; postgreSQL/timestamp: 4,10
- s42a: postgreSQL/date: 48,50; postgreSQL/timestamp: 4,10

### dialect error: No matching function with signature: div(decimal(N, N), decimal(N, N))..（6 条）

模式计数：s35=3，s42a=3
文件计数：`postgreSQL/numeric`=6
建议：P2 方言报错而 Spark 有结果：按根因簇定性（低成本修/归 unsupported/已知差异）

样本（每簇最多 3 条）：
- `s35 postgreSQL/numeric:560`
  - 语句：`select div(cast(999999999999999999999 as decimal(38, 0)),1000000000000000000000)`
  - Spark 期望原文：`["0"]`
  - SR 实际：`ERROR Getting analyzing error from line 1, column 7 to line 1, column 79. Detail message: No matching function with signature: div(decimal(38, 0), decimal(22, 0))..`
- `s35 postgreSQL/numeric:562`
  - 语句：`select div(cast(-9999999999999999999999 as decimal(38, 0)),1000000000000000000000)`
  - Spark 期望原文：`["-9"]`
  - SR 实际：`ERROR Getting analyzing error from line 1, column 7 to line 1, column 81. Detail message: No matching function with signature: div(decimal(38, 0), decimal(22, 0))..`
- `s35 postgreSQL/numeric:564`
  - 语句：`select div(cast(-9999999999999999999999 as decimal(38, 0)),1000000000000000000000)*1000000000000000000000 + mod(cast(-9999999999999999999999 as decimal(38, 0)),1000000000000000000000)`
  - Spark 期望原文：`["-9999999999999999999999"]`
  - SR 实际：`ERROR Getting analyzing error from line 1, column 7 to line 1, column 81. Detail message: No matching function with signature: div(decimal(38, 0), decimal(22, 0))..`
全部位置：
- s35: postgreSQL/numeric: 560,562,564
- s42a: postgreSQL/numeric: 560,562,564

### dialect error: [PARSE_SYNTAX_ERROR] Syntax error at or near ? (extraneous input ? expecting {?, ?}).（6 条）

模式计数：s35=3，s42a=3
文件计数：`postgreSQL/join`=6
建议：P2 方言报错而 Spark 有结果：按根因簇定性（低成本修/归 unsupported/已知差异）

样本（每簇最多 3 条）：
- `s35 postgreSQL/join:119`
  - 语句：`create or replace temporary view zt3(f3 int) using parquet`
  - Spark 期望原文：`[]`
  - SR 实际：`ERROR Getting syntax error at line 1, column 30. Detail message: [PARSE_SYNTAX_ERROR] Syntax error at or near 'int' (extraneous input 'int' expecting {')', ','}).`
- `s35 postgreSQL/join:124`
  - 语句：`create or replace temporary view a (i integer) using parquet`
  - Spark 期望原文：`[]`
  - SR 实际：`ERROR Getting syntax error at line 1, column 28. Detail message: [PARSE_SYNTAX_ERROR] Syntax error at or near 'integer' (extraneous input 'integer' expecting {')', ','}).`
- `s35 postgreSQL/join:125`
  - 语句：`create or replace temporary view b (x integer, y integer) using parquet`
  - Spark 期望原文：`[]`
  - SR 实际：`ERROR Getting syntax error at line 1, column 28. Detail message: [PARSE_SYNTAX_ERROR] Syntax error at or near 'integer' (extraneous input 'integer' expecting {')', ','}).`
全部位置：
- s35: postgreSQL/join: 119,124,125
- s42a: postgreSQL/join: 119,124,125

### dialect error: Invalid date or timestamp literal: N-N-N BC.（4 条）

模式计数：s35=2，s42a=2
文件计数：`postgreSQL/date`=4
建议：P2 方言报错而 Spark 有结果：按根因簇定性（低成本修/归 unsupported/已知差异）

样本（每簇最多 3 条）：
- `s35 postgreSQL/date:42`
  - 语句：`SELECT date '4714-11-24 BC'`
  - Spark 期望原文：`["4714-11-24"]`
  - SR 实际：`ERROR Getting syntax error from line 1, column 7 to line 1, column 12. Detail message: Invalid date or timestamp literal: 4714-11-24 BC.`
- `s35 postgreSQL/date:43`
  - 语句：`SELECT date '4714-11-23 BC'`
  - Spark 期望原文：`["4714-11-23"]`
  - SR 实际：`ERROR Getting syntax error from line 1, column 7 to line 1, column 12. Detail message: Invalid date or timestamp literal: 4714-11-23 BC.`
- `s42a postgreSQL/date:42`
  - 语句：`SELECT date '4714-11-24 BC'`
  - Spark 期望原文：`["4714-11-24"]`
  - SR 实际：`ERROR Getting syntax error from line 1, column 7 to line 1, column 12. Detail message: Invalid date or timestamp literal: 4714-11-24 BC.`
全部位置：
- s35: postgreSQL/date: 42,43
- s42a: postgreSQL/date: 42,43

### dialect error: Invalid date or timestamp literal: N-N-N.（4 条）

模式计数：s35=2，s42a=2
文件计数：`postgreSQL/date`=4
建议：P2 方言报错而 Spark 有结果：按根因簇定性（低成本修/归 unsupported/已知差异）

样本（每簇最多 3 条）：
- `s35 postgreSQL/date:44`
  - 语句：`SELECT date '5874897-12-31'`
  - Spark 期望原文：`["+5874897-12-31"]`
  - SR 实际：`ERROR Getting syntax error from line 1, column 7 to line 1, column 12. Detail message: Invalid date or timestamp literal: 5874897-12-31.`
- `s35 postgreSQL/date:45`
  - 语句：`SELECT date '5874898-01-01'`
  - Spark 期望原文：`["+5874898-01-01"]`
  - SR 实际：`ERROR Getting syntax error from line 1, column 7 to line 1, column 12. Detail message: Invalid date or timestamp literal: 5874898-01-01.`
- `s42a postgreSQL/date:44`
  - 语句：`SELECT date '5874897-12-31'`
  - Spark 期望原文：`["+5874897-12-31"]`
  - SR 实际：`ERROR Getting syntax error from line 1, column 7 to line 1, column 12. Detail message: Invalid date or timestamp literal: 5874897-12-31.`
全部位置：
- s35: postgreSQL/date: 44,45
- s42a: postgreSQL/date: 44,45

### dialect error: Invalid date or timestamp literal: epoch.（4 条）

模式计数：s35=2，s42a=2
文件计数：`postgreSQL/date`=2，`postgreSQL/timestamp`=2
建议：P2 方言报错而 Spark 有结果：按根因簇定性（低成本修/归 unsupported/已知差异）

样本（每簇最多 3 条）：
- `s35 postgreSQL/date:47`
  - 语句：`SELECT f1 - date 'epoch' AS `Days From Epoch` FROM DATE_TBL`
  - Spark 期望原文：`["-12 years -6 months -18 days", "-12 years -8 months -22 days", "26 years 1 months 27 days", "26 years 1 months 28 days", "26 years 2 months", "26 years 2 months 1 days", "27 years 1 months 27 days", "27 years 2 months", "27 years 2 months 1 days", "30 years 3 months", "30 years 3 months 1 days", "30 years 3 months 2 days", "68 years 3 months 7 days", "69 years 3 months 8 days", "70 years 3 months 9 days"]`
  - SR 实际：`ERROR Getting syntax error from line 1, column 12 to line 1, column 17. Detail message: Invalid date or timestamp literal: epoch.`
- `s35 postgreSQL/timestamp:12`
  - 语句：`INSERT INTO TIMESTAMP_TBL VALUES (timestamp'epoch')`
  - Spark 期望原文：`[]`
  - SR 实际：`ERROR Getting syntax error from line 1, column 34 to line 1, column 43. Detail message: Invalid date or timestamp literal: epoch.`
- `s42a postgreSQL/date:47`
  - 语句：`SELECT f1 - date 'epoch' AS `Days From Epoch` FROM DATE_TBL`
  - Spark 期望原文：`["-12 years -6 months -18 days", "-12 years -8 months -22 days", "26 years 1 months 27 days", "26 years 1 months 28 days", "26 years 2 months", "26 years 2 months 1 days", "27 years 1 months 27 days", "27 years 2 months", "27 years 2 months 1 days", "30 years 3 months", "30 years 3 months 1 days", "30 years 3 months 2 days", "68 years 3 months 7 days", "69 years 3 months 8 days", "70 years 3 months 9 days"]`
  - SR 实际：`ERROR Getting syntax error from line 1, column 12 to line 1, column 17. Detail message: Invalid date or timestamp literal: epoch.`
全部位置：
- s35: postgreSQL/date: 47; postgreSQL/timestamp: 12
- s42a: postgreSQL/date: 47; postgreSQL/timestamp: 12

### dialect error: Invalid date or timestamp literal: now.（4 条）

模式计数：s35=2，s42a=2
文件计数：`postgreSQL/timestamp`=4
建议：P2 方言报错而 Spark 有结果：按根因簇定性（低成本修/归 unsupported/已知差异）

样本（每簇最多 3 条）：
- `s35 postgreSQL/timestamp:1`
  - 语句：`INSERT INTO TIMESTAMP_TBL VALUES (timestamp'now')`
  - Spark 期望原文：`[]`
  - SR 实际：`ERROR Getting syntax error from line 1, column 34 to line 1, column 43. Detail message: Invalid date or timestamp literal: now.`
- `s35 postgreSQL/timestamp:2`
  - 语句：`INSERT INTO TIMESTAMP_TBL VALUES (timestamp'now')`
  - Spark 期望原文：`[]`
  - SR 实际：`ERROR Getting syntax error from line 1, column 34 to line 1, column 43. Detail message: Invalid date or timestamp literal: now.`
- `s42a postgreSQL/timestamp:1`
  - 语句：`INSERT INTO TIMESTAMP_TBL VALUES (timestamp'now')`
  - Spark 期望原文：`[]`
  - SR 实际：`ERROR Getting syntax error from line 1, column 34 to line 1, column 43. Detail message: Invalid date or timestamp literal: now.`
全部位置：
- s35: postgreSQL/timestamp: 1,2
- s42a: postgreSQL/timestamp: 1,2

### dialect error: WHERE clause cannot contain aggregations.（4 条）

模式计数：s35=2，s42a=2
文件计数：`postgreSQL/aggregates_part1`=2，`postgreSQL/groupingsets`=2
建议：P2 方言报错而 Spark 有结果：按根因簇定性（低成本修/归 unsupported/已知差异）

样本（每簇最多 3 条）：
- `s35 postgreSQL/aggregates_part1:54`
  - 语句：`select ten, sum(distinct four) from onek a group by ten having exists (select 1 from onek b where sum(distinct a.four) = b.four)`
  - Spark 期望原文：`["0\t2", "2\t2", "4\t2", "6\t2", "8\t2"]`
  - SR 实际：`ERROR Getting analyzing error from line 3, column 42 to line 3, column 67. Detail message: WHERE clause cannot contain aggregations.`
- `s35 postgreSQL/groupingsets:27`
  - 语句：`select ten, sum(distinct four) from onek a group by grouping sets((ten,four),(ten)) having exists (select 1 from onek b where sum(distinct a.four) = b.four)`
  - Spark 期望原文：`["0\t0", "0\t2", "0\t2", "1\t1", "1\t3", "2\t0", "2\t2", "2\t2", "3\t1", "3\t3", "4\t0", "4\t2", "4\t2", "5\t1", "5\t3", "6\t0", "6\t2", "6\t2", "7\t1", "7\t3"]`
  - SR 实际：`ERROR Getting analyzing error from line 3, column 42 to line 3, column 67. Detail message: WHERE clause cannot contain aggregations.`
- `s42a postgreSQL/aggregates_part1:54`
  - 语句：`select ten, sum(distinct four) from onek a group by ten having exists (select 1 from onek b where sum(distinct a.four) = b.four)`
  - Spark 期望原文：`["0\t2", "2\t2", "4\t2", "6\t2", "8\t2"]`
  - SR 实际：`ERROR Getting analyzing error from line 3, column 42 to line 3, column 67. Detail message: WHERE clause cannot contain aggregations.`
全部位置：
- s35: postgreSQL/aggregates_part1: 54; postgreSQL/groupingsets: 27
- s42a: postgreSQL/aggregates_part1: 54; postgreSQL/groupingsets: 27

### dialect error: [DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES] Cannot resolve ? due to data type mismatch: the left and ri（4 条）

模式计数：s35=2，s42a=2
文件计数：`postgreSQL/aggregates_part2`=4
建议：P2 方言报错而 Spark 有结果：按根因簇定性（低成本修/归 unsupported/已知差异）

样本（每簇最多 3 条）：
- `s35 postgreSQL/aggregates_part2:9`
  - 语句：`SELECT   (NULL AND NULL) IS NULL AS `t`,   (TRUE AND NULL) IS NULL AS `t`,   (FALSE AND NULL) IS NULL AS `t`,   (NULL AND TRUE) IS NULL AS `t`,   (NULL AND FALSE) IS NULL AS `t`,   (TRUE AND TRUE) AS `t`,   NOT (TRUE AND FALSE) AS `t`,   NOT (FALSE AND TRUE) AS `t`,   NOT (FALSE AND FALSE) AS `t``
  - Spark 期望原文：`["true\ttrue\tfalse\ttrue\tfalse\ttrue\ttrue\ttrue\ttrue"]`
  - SR 实际：`ERROR Getting analyzing error. Detail message: [DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES] Cannot resolve "(NULL) AND (NULL)" due to data type mismatch: the left and right operands of the binary operator have incompatible types ("VOID" and "VOID")..`
- `s35 postgreSQL/aggregates_part2:10`
  - 语句：`SELECT   (NULL OR NULL) IS NULL AS `t`,   (TRUE OR NULL) IS NULL AS `t`,   (FALSE OR NULL) IS NULL AS `t`,   (NULL OR TRUE) IS NULL AS `t`,   (NULL OR FALSE) IS NULL AS `t`,   (TRUE OR TRUE) AS `t`,   (TRUE OR FALSE) AS `t`,   (FALSE OR TRUE) AS `t`,   NOT (FALSE OR FALSE) AS `t``
  - Spark 期望原文：`["true\tfalse\ttrue\tfalse\ttrue\ttrue\ttrue\ttrue\ttrue"]`
  - SR 实际：`ERROR Getting analyzing error. Detail message: [DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES] Cannot resolve "(NULL) OR (NULL)" due to data type mismatch: the left and right operands of the binary operator have incompatible types ("VOID" and "VOID")..`
- `s42a postgreSQL/aggregates_part2:9`
  - 语句：`SELECT   (NULL AND NULL) IS NULL AS `t`,   (TRUE AND NULL) IS NULL AS `t`,   (FALSE AND NULL) IS NULL AS `t`,   (NULL AND TRUE) IS NULL AS `t`,   (NULL AND FALSE) IS NULL AS `t`,   (TRUE AND TRUE) AS `t`,   NOT (TRUE AND FALSE) AS `t`,   NOT (FALSE AND TRUE) AS `t`,   NOT (FALSE AND FALSE) AS `t``
  - Spark 期望原文：`["true\ttrue\tfalse\ttrue\tfalse\ttrue\ttrue\ttrue\ttrue"]`
  - SR 实际：`ERROR Getting analyzing error. Detail message: [DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES] Cannot resolve "(NULL) AND (NULL)" due to data type mismatch: the left and right operands of the binary operator have incompatible types ("VOID" and "VOID")..`
全部位置：
- s35: postgreSQL/aggregates_part2: 9,10
- s42a: postgreSQL/aggregates_part2: 9,10

### dialect error: ERROR Only support truncate OLAP table or LAKE table（2 条）

模式计数：s35=1，s42a=1
文件计数：`postgreSQL/float8`=2
建议：P2 方言报错而 Spark 有结果：按根因簇定性（低成本修/归 unsupported/已知差异）

样本（每簇最多 3 条）：
- `s35 postgreSQL/float8:75`
  - 语句：`TRUNCATE TABLE FLOAT8_TBL`
  - Spark 期望原文：`[]`
  - SR 实际：`ERROR Only support truncate OLAP table or LAKE table`
- `s42a postgreSQL/float8:75`
  - 语句：`TRUNCATE TABLE FLOAT8_TBL`
  - Spark 期望原文：`[]`
  - SR 实际：`ERROR Only support truncate OLAP table or LAKE table`
全部位置：
- s35: postgreSQL/float8: 75
- s42a: postgreSQL/float8: 75

### dialect error: ERROR The second parameter should not be empty string backend [id=N] [（2 条）

模式计数：s35=1，s42a=1
文件计数：`postgreSQL/strings`=2
建议：P2 方言报错而 Spark 有结果：按根因簇定性（低成本修/归 unsupported/已知差异）

样本（每簇最多 3 条）：
- `s35 postgreSQL/strings:122`
  - 语句：`SELECT btrim(binary('\\000trim\\000'), binary(''))`
  - Spark 期望原文：`["\\000trim\\000"]`
  - SR 实际：`ERROR The second parameter should not be empty string backend [id=10001] [`
- `s42a postgreSQL/strings:122`
  - 语句：`SELECT btrim(binary('\\000trim\\000'), binary(''))`
  - Spark 期望原文：`["\\000trim\\000"]`
  - SR 实际：`ERROR The second parameter should not be empty string backend [id=10001] [`
全部位置：
- s35: postgreSQL/strings: 122
- s42a: postgreSQL/strings: 122

### dialect error: ERROR we do not support equal on predicate have multi columns in left or right（2 条）

模式计数：s35=1，s42a=1
文件计数：`postgreSQL/join`=2
建议：P2 方言报错而 Spark 有结果：按根因簇定性（低成本修/归 unsupported/已知差异）

样本（每簇最多 3 条）：
- `s35 postgreSQL/join:95`
  - 语句：`select a.f1, b.f1, t.thousand, t.tenthous from   tenk1 t,   (select sum(f1)+1 as f1 from int4_tbl i4a) a,   (select sum(f1) as f1 from int4_tbl i4b) b where b.f1 = t.thousand and a.f1 = b.f1 and (a.f1+b.f1+999) = t.tenthous`
  - Spark 期望原文：`[]`
  - SR 实际：`ERROR we do not support equal on predicate have multi columns in left or right`
- `s42a postgreSQL/join:95`
  - 语句：`select a.f1, b.f1, t.thousand, t.tenthous from   tenk1 t,   (select sum(f1)+1 as f1 from int4_tbl i4a) a,   (select sum(f1) as f1 from int4_tbl i4b) b where b.f1 = t.thousand and a.f1 = b.f1 and (a.f1+b.f1+999) = t.tenthous`
  - Spark 期望原文：`[]`
  - SR 实际：`ERROR we do not support equal on predicate have multi columns in left or right`
全部位置：
- s35: postgreSQL/join: 95
- s42a: postgreSQL/join: 95

### dialect error: Expressions in the ORDER BY clause must not be constant: char_length(?) (in rank() OVER (ORDER BY ch（2 条）

模式计数：s35=1，s42a=1
文件计数：`postgreSQL/window_part3`=2
建议：P2 方言报错而 Spark 有结果：按根因簇定性（低成本修/归 unsupported/已知差异）

样本（每簇最多 3 条）：
- `s35 postgreSQL/window_part3:16`
  - 语句：`SELECT rank() OVER (ORDER BY length('abc'))`
  - Spark 期望原文：`["1"]`
  - SR 实际：`ERROR Getting analyzing error from line 1, column 29 to line 1, column 41. Detail message: Expressions in the ORDER BY clause must not be constant: char_length('abc') (in rank() OVER (ORDER BY char_length('abc') ASC)).`
- `s42a postgreSQL/window_part3:16`
  - 语句：`SELECT rank() OVER (ORDER BY length('abc'))`
  - Spark 期望原文：`["1"]`
  - SR 实际：`ERROR Getting analyzing error from line 1, column 29 to line 1, column 41. Detail message: Expressions in the ORDER BY clause must not be constant: char_length('abc') (in rank() OVER (ORDER BY char_length('abc') ASC)).`
全部位置：
- s35: postgreSQL/window_part3: 16
- s42a: postgreSQL/window_part3: 16

### dialect error: Invalid date or timestamp literal: tomorrow EST.（2 条）

模式计数：s35=1，s42a=1
文件计数：`postgreSQL/timestamp`=2
建议：P2 方言报错而 Spark 有结果：按根因簇定性（低成本修/归 unsupported/已知差异）

样本（每簇最多 3 条）：
- `s35 postgreSQL/timestamp:6`
  - 语句：`INSERT INTO TIMESTAMP_TBL VALUES (timestamp'tomorrow EST')`
  - Spark 期望原文：`[]`
  - SR 实际：`ERROR Getting syntax error from line 1, column 34 to line 1, column 43. Detail message: Invalid date or timestamp literal: tomorrow EST.`
- `s42a postgreSQL/timestamp:6`
  - 语句：`INSERT INTO TIMESTAMP_TBL VALUES (timestamp'tomorrow EST')`
  - Spark 期望原文：`[]`
  - SR 实际：`ERROR Getting syntax error from line 1, column 34 to line 1, column 43. Detail message: Invalid date or timestamp literal: tomorrow EST.`
全部位置：
- s35: postgreSQL/timestamp: 6
- s42a: postgreSQL/timestamp: 6

### dialect error: Invalid date or timestamp literal: tomorrow Zulu.（2 条）

模式计数：s35=1，s42a=1
文件计数：`postgreSQL/timestamp`=2
建议：P2 方言报错而 Spark 有结果：按根因簇定性（低成本修/归 unsupported/已知差异）

样本（每簇最多 3 条）：
- `s35 postgreSQL/timestamp:7`
  - 语句：`INSERT INTO TIMESTAMP_TBL VALUES (timestamp'tomorrow Zulu')`
  - Spark 期望原文：`[]`
  - SR 实际：`ERROR Getting syntax error from line 1, column 34 to line 1, column 43. Detail message: Invalid date or timestamp literal: tomorrow Zulu.`
- `s42a postgreSQL/timestamp:7`
  - 语句：`INSERT INTO TIMESTAMP_TBL VALUES (timestamp'tomorrow Zulu')`
  - Spark 期望原文：`[]`
  - SR 实际：`ERROR Getting syntax error from line 1, column 34 to line 1, column 43. Detail message: Invalid date or timestamp literal: tomorrow Zulu.`
全部位置：
- s35: postgreSQL/timestamp: 7
- s42a: postgreSQL/timestamp: 7

### dialect error: No matching function with signature: div(decimal(N, N), int(N))..（2 条）

模式计数：s35=1，s42a=1
文件计数：`postgreSQL/numeric`=2
建议：P2 方言报错而 Spark 有结果：按根因簇定性（低成本修/归 unsupported/已知差异）

样本（每簇最多 3 条）：
- `s35 postgreSQL/numeric:566`
  - 语句：`select div (70.0,70)`
  - Spark 期望原文：`["1"]`
  - SR 实际：`ERROR Getting analyzing error from line 1, column 7 to line 1, column 19. Detail message: No matching function with signature: div(decimal(3, 1), int(11))..`
- `s42a postgreSQL/numeric:566`
  - 语句：`select div (70.0,70)`
  - Spark 期望原文：`["1"]`
  - SR 实际：`ERROR Getting analyzing error from line 1, column 7 to line 1, column 19. Detail message: No matching function with signature: div(decimal(3, 1), int(11))..`
全部位置：
- s35: postgreSQL/numeric: 566
- s42a: postgreSQL/numeric: 566

### dialect error: Unknown database ?.（2 条）

模式计数：s35=1，s42a=1
文件计数：`postgreSQL/create_view`=2
建议：P2 方言报错而 Spark 有结果：按根因簇定性（低成本修/归 unsupported/已知差异）

样本（每簇最多 3 条）：
- `s35 postgreSQL/create_view:31`
  - 语句：`DESC TABLE EXTENDED temp_view_test.v2`
  - Spark 期望原文：`["a                   \tint                 \t                    ", "id                  \tint                 \t                    ", "                    \t                    \t                    ", "# Detailed Table Information\t                    \t                    ", "Catalog             \tspark_catalog       \t                    ", "Database            \ttemp_view_test      \t                    ", "Table               \tv2                  \t                    ", "Created Time [not included in comp`
  - SR 实际：`ERROR Getting analyzing error. Detail message: Unknown database 'temp_view_test'.`
- `s42a postgreSQL/create_view:31`
  - 语句：`DESC TABLE EXTENDED temp_view_test.v2`
  - Spark 期望原文：`["a                   \tint                 \t                    ", "id                  \tint                 \t                    ", "                    \t                    \t                    ", "# Detailed Table Information\t                    \t                    ", "Catalog             \tspark_catalog       \t                    ", "Database            \ttemp_view_test      \t                    ", "Table               \tv2                  \t                    ", "Created Time [not included in comp`
  - SR 实际：`ERROR Getting analyzing error. Detail message: Unknown database 'temp_view_test'.`
全部位置：
- s35: postgreSQL/create_view: 31
- s42a: postgreSQL/create_view: 31

### dialect error: Windowing clause requires ORDER BY clause: spark_sum(?.?.?, N) OVER (ROWS BETWEEN N PRECEDING AND N （2 条）

模式计数：s42a=2
文件计数：`postgreSQL/window_part1`=2
建议：P2 方言报错而 Spark 有结果：按根因簇定性（低成本修/归 unsupported/已知差异）

样本（每簇最多 3 条）：
- `s42a postgreSQL/window_part1:34`
  - 语句：`SELECT sum(unique1) over (rows between 2 preceding and 2 following), unique1, four FROM tenk1 WHERE unique1 < 10`
  - Spark 期望原文：`["10\t0\t0", "13\t2\t2", "15\t7\t3", "22\t1\t1", "23\t3\t3", "26\t6\t2", "29\t9\t1", "31\t8\t0", "32\t5\t1", "7\t4\t0"]`
  - SR 实际：`ERROR Getting analyzing error from line 1, column 7 to line 1, column 66. Detail message: Windowing clause requires ORDER BY clause: spark_sum(`sqltest_replay_s42a_postgresql_window_part1`.`tenk1`.`unique1`, 1) OVER (ROWS BETWEEN 2 PRECEDING AND 2 FOLLOWING).`
- `s42a postgreSQL/window_part1:35`
  - 语句：`SELECT sum(unique1) over (rows between 2 preceding and 1 preceding), unique1, four FROM tenk1 WHERE unique1 < 10`
  - Spark 期望原文：`["10\t0\t0", "13\t3\t3", "15\t8\t0", "17\t5\t1", "3\t6\t2", "4\t2\t2", "6\t1\t1", "7\t9\t1", "8\t7\t3", "NULL\t4\t0"]`
  - SR 实际：`ERROR Getting analyzing error from line 1, column 7 to line 1, column 66. Detail message: Windowing clause requires ORDER BY clause: spark_sum(`sqltest_replay_s42a_postgresql_window_part1`.`tenk1`.`unique1`, 1) OVER (ROWS BETWEEN 2 PRECEDING AND 1 PRECEDING).`
全部位置：
- s42a: postgreSQL/window_part1: 34,35

### dialect error: [UNRESOLVED_ROUTINE] No matching function with signature: booleq(boolean, boolean).（2 条）

模式计数：s35=1，s42a=1
文件计数：`postgreSQL/boolean`=2
建议：P2 方言报错而 Spark 有结果：按根因簇定性（低成本修/归 unsupported/已知差异）

样本（每簇最多 3 条）：
- `s35 postgreSQL/boolean:47`
  - 语句：`SELECT '' AS zero, BOOLTBL1.*    FROM BOOLTBL1    WHERE booleq(boolean('false'), f1)`
  - Spark 期望原文：`[]`
  - SR 实际：`ERROR Getting analyzing error from line 3, column 9 to line 3, column 36. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: booleq(boolean, boolean).`
- `s42a postgreSQL/boolean:47`
  - 语句：`SELECT '' AS zero, BOOLTBL1.*    FROM BOOLTBL1    WHERE booleq(boolean('false'), f1)`
  - Spark 期望原文：`[]`
  - SR 实际：`ERROR Getting analyzing error from line 3, column 9 to line 3, column 36. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: booleq(boolean, boolean).`
全部位置：
- s35: postgreSQL/boolean: 47
- s42a: postgreSQL/boolean: 47

### dialect error: [UNRESOLVED_ROUTINE] No matching function with signature: boolne(boolean, boolean).（2 条）

模式计数：s35=1，s42a=1
文件计数：`postgreSQL/boolean`=2
建议：P2 方言报错而 Spark 有结果：按根因簇定性（低成本修/归 unsupported/已知差异）

样本（每簇最多 3 条）：
- `s35 postgreSQL/boolean:58`
  - 语句：`SELECT '' AS tf_12, BOOLTBL1.*, BOOLTBL2.*    FROM BOOLTBL1, BOOLTBL2    WHERE boolne(BOOLTBL2.f1,BOOLTBL1.f1)`
  - Spark 期望原文：`["\ttrue\tfalse", "\ttrue\tfalse", "\ttrue\tfalse", "\ttrue\tfalse", "\ttrue\tfalse", "\ttrue\tfalse", "\ttrue\tfalse", "\ttrue\tfalse", "\ttrue\tfalse", "\ttrue\tfalse", "\ttrue\tfalse", "\ttrue\tfalse"]`
  - SR 实际：`ERROR Getting analyzing error from line 3, column 9 to line 3, column 39. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: boolne(boolean, boolean).`
- `s42a postgreSQL/boolean:58`
  - 语句：`SELECT '' AS tf_12, BOOLTBL1.*, BOOLTBL2.*    FROM BOOLTBL1, BOOLTBL2    WHERE boolne(BOOLTBL2.f1,BOOLTBL1.f1)`
  - Spark 期望原文：`["\ttrue\tfalse", "\ttrue\tfalse", "\ttrue\tfalse", "\ttrue\tfalse", "\ttrue\tfalse", "\ttrue\tfalse", "\ttrue\tfalse", "\ttrue\tfalse", "\ttrue\tfalse", "\ttrue\tfalse", "\ttrue\tfalse", "\ttrue\tfalse"]`
  - SR 实际：`ERROR Getting analyzing error from line 3, column 9 to line 3, column 39. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: boolne(boolean, boolean).`
全部位置：
- s35: postgreSQL/boolean: 58
- s42a: postgreSQL/boolean: 58

### dialect error: [UNRESOLVED_ROUTINE] No matching function with signature: vol(varchar).（2 条）

模式计数：s35=1，s42a=1
文件计数：`postgreSQL/case`=2
建议：P2 方言报错而 Spark 有结果：按根因簇定性（低成本修/归 unsupported/已知差异）

样本（每簇最多 3 条）：
- `s35 postgreSQL/case:32`
  - 语句：`SELECT CASE   (CASE vol('bar')     WHEN 'foo' THEN 'it was foo!'     WHEN vol(null) THEN 'null input'     WHEN 'bar' THEN 'it was bar!' END   )   WHEN 'it was foo!' THEN 'foo recognized'   WHEN 'it was bar!' THEN 'bar recognized'   ELSE 'unrecognized' END`
  - Spark 期望原文：`["bar recognized"]`
  - SR 实际：`ERROR Getting analyzing error from line 2, column 8 to line 2, column 17. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: vol(varchar).`
- `s42a postgreSQL/case:32`
  - 语句：`SELECT CASE   (CASE vol('bar')     WHEN 'foo' THEN 'it was foo!'     WHEN vol(null) THEN 'null input'     WHEN 'bar' THEN 'it was bar!' END   )   WHEN 'it was foo!' THEN 'foo recognized'   WHEN 'it was bar!' THEN 'bar recognized'   ELSE 'unrecognized' END`
  - Spark 期望原文：`["bar recognized"]`
  - SR 实际：`ERROR Getting analyzing error from line 2, column 8 to line 2, column 17. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: vol(varchar).`
全部位置：
- s35: postgreSQL/case: 32
- s42a: postgreSQL/case: 32

### dialect error: cannot combine SELECT DISTINCT with aggregate functions without GROUP BY.（2 条）

模式计数：s35=1，s42a=1
文件计数：`postgreSQL/aggregates_part2`=2
建议：P2 方言报错而 Spark 有结果：按根因簇定性（低成本修/归 unsupported/已知差异）

样本（每簇最多 3 条）：
- `s35 postgreSQL/aggregates_part2:23`
  - 语句：`select distinct max(unique2) from tenk1`
  - Spark 期望原文：`["9999"]`
  - SR 实际：`ERROR Getting analyzing error. Detail message: cannot combine SELECT DISTINCT with aggregate functions without GROUP BY.`
- `s42a postgreSQL/aggregates_part2:23`
  - 语句：`select distinct max(unique2) from tenk1`
  - Spark 期望原文：`["9999"]`
  - SR 实际：`ERROR Getting analyzing error. Detail message: cannot combine SELECT DISTINCT with aggregate functions without GROUP BY.`
全部位置：
- s35: postgreSQL/aggregates_part2: 23
- s42a: postgreSQL/aggregates_part2: 23

### dialect error: ERROR Failed to drop table default_catalog.sqltest_replay_s35_postgresql_boolean.BOOLTBL4. msg: Unkn（1 条）

模式计数：s35=1
文件计数：`postgreSQL/boolean`=1
建议：P2 方言报错而 Spark 有结果：按根因簇定性（低成本修/归 unsupported/已知差异）

样本（每簇最多 3 条）：
- `s35 postgreSQL/boolean:91`
  - 语句：`DROP TABLE  BOOLTBL4`
  - Spark 期望原文：`[]`
  - SR 实际：`ERROR Failed to drop table default_catalog.sqltest_replay_s35_postgresql_boolean.BOOLTBL4. msg: Unknown table 'BOOLTBL4'`
全部位置：
- s35: postgreSQL/boolean: 91

### dialect error: ERROR Failed to drop table default_catalog.sqltest_replay_s42a_postgresql_boolean.BOOLTBL4. msg: Unk（1 条）

模式计数：s42a=1
文件计数：`postgreSQL/boolean`=1
建议：P2 方言报错而 Spark 有结果：按根因簇定性（低成本修/归 unsupported/已知差异）

样本（每簇最多 3 条）：
- `s42a postgreSQL/boolean:91`
  - 语句：`DROP TABLE  BOOLTBL4`
  - Spark 期望原文：`[]`
  - SR 实际：`ERROR Failed to drop table default_catalog.sqltest_replay_s42a_postgresql_boolean.BOOLTBL4. msg: Unknown table 'BOOLTBL4'`
全部位置：
- s42a: postgreSQL/boolean: 91

### dialect error: ERROR [DATETIME_FIELD_OUT_OF_BOUNDS] Invalid value for Year: -N: BE:N（1 条）

模式计数：s42a=1
文件计数：`postgreSQL/date`=1
建议：P2 方言报错而 Spark 有结果：按根因簇定性（低成本修/归 unsupported/已知差异）

样本（每簇最多 3 条）：
- `s42a postgreSQL/date:55`
  - 语句：`select make_date(-44, 3, 15)`
  - Spark 期望原文：`["-0044-03-15"]`
  - SR 实际：`ERROR [DATETIME_FIELD_OUT_OF_BOUNDS] Invalid value for Year: -44: BE:10001`
全部位置：
- s42a: postgreSQL/date: 55

### dialect error: Windowing clause requires ORDER BY clause: spark_sum(?.?.?, N) OVER (ROWS BETWEEN CURRENT ROW AND UN（1 条）

模式计数：s42a=1
文件计数：`postgreSQL/window_part1`=1
建议：P2 方言报错而 Spark 有结果：按根因簇定性（低成本修/归 unsupported/已知差异）

样本（每簇最多 3 条）：
- `s42a postgreSQL/window_part1:33`
  - 语句：`SELECT sum(unique1) over (rows between current row and unbounded following), unique1, four FROM tenk1 WHERE unique1 < 10`
  - Spark 期望原文：`["0\t0\t0", "10\t3\t3", "15\t5\t1", "23\t8\t0", "32\t9\t1", "38\t6\t2", "39\t1\t1", "41\t2\t2", "45\t4\t0", "7\t7\t3"]`
  - SR 实际：`ERROR Getting analyzing error from line 1, column 7 to line 1, column 74. Detail message: Windowing clause requires ORDER BY clause: spark_sum(`sqltest_replay_s42a_postgresql_window_part1`.`tenk1`.`unique1`, 1) OVER (ROWS BETWEEN CURRENT ROW AND UNBOUNDED FOLLOWING).`
全部位置：
- s42a: postgreSQL/window_part1: 33

### dialect error: Windowing clause requires ORDER BY clause: spark_sum(?.?.?, N) OVER (ROWS BETWEEN N FOLLOWING AND N （1 条）

模式计数：s42a=1
文件计数：`postgreSQL/window_part1`=1
建议：P2 方言报错而 Spark 有结果：按根因簇定性（低成本修/归 unsupported/已知差异）

样本（每簇最多 3 条）：
- `s42a postgreSQL/window_part1:36`
  - 语句：`SELECT sum(unique1) over (rows between 1 following and 3 following), unique1, four FROM tenk1 WHERE unique1 < 10`
  - Spark 期望原文：`["0\t7\t3", "10\t5\t1", "15\t8\t0", "16\t2\t2", "16\t9\t1", "22\t6\t2", "23\t1\t1", "7\t3\t3", "9\t4\t0", "NULL\t0\t0"]`
  - SR 实际：`ERROR Getting analyzing error from line 1, column 7 to line 1, column 66. Detail message: Windowing clause requires ORDER BY clause: spark_sum(`sqltest_replay_s42a_postgresql_window_part1`.`tenk1`.`unique1`, 1) OVER (ROWS BETWEEN 1 FOLLOWING AND 3 FOLLOWING).`
全部位置：
- s42a: postgreSQL/window_part1: 36

### dialect error: Windowing clause requires ORDER BY clause: spark_sum(?.?.?, N) OVER (ROWS BETWEEN UNBOUNDED PRECEDIN（1 条）

模式计数：s42a=1
文件计数：`postgreSQL/window_part1`=1
建议：P2 方言报错而 Spark 有结果：按根因簇定性（低成本修/归 unsupported/已知差异）

样本（每簇最多 3 条）：
- `s42a postgreSQL/window_part1:37`
  - 语句：`SELECT sum(unique1) over (rows between unbounded preceding and 1 following), unique1, four FROM tenk1 WHERE unique1 < 10`
  - Spark 期望原文：`["13\t1\t1", "22\t6\t2", "30\t9\t1", "35\t8\t0", "38\t5\t1", "45\t0\t0", "45\t3\t3", "45\t7\t3", "6\t4\t0", "7\t2\t2"]`
  - SR 实际：`ERROR Getting analyzing error from line 1, column 7 to line 1, column 74. Detail message: Windowing clause requires ORDER BY clause: spark_sum(`sqltest_replay_s42a_postgresql_window_part1`.`tenk1`.`unique1`, 1) OVER (ROWS BETWEEN UNBOUNDED PRECEDING AND 1 FOLLOWING).`
全部位置：
- s42a: postgreSQL/window_part1: 37

### dialect error: Windowing clause requires ORDER BY clause: sum(?.?.?) OVER (ROWS BETWEEN CURRENT ROW AND UNBOUNDED F（1 条）

模式计数：s35=1
文件计数：`postgreSQL/window_part1`=1
建议：P2 方言报错而 Spark 有结果：按根因簇定性（低成本修/归 unsupported/已知差异）

样本（每簇最多 3 条）：
- `s35 postgreSQL/window_part1:33`
  - 语句：`SELECT sum(unique1) over (rows between current row and unbounded following), unique1, four FROM tenk1 WHERE unique1 < 10`
  - Spark 期望原文：`["0\t0\t0", "10\t3\t3", "15\t5\t1", "23\t8\t0", "32\t9\t1", "38\t6\t2", "39\t1\t1", "41\t2\t2", "45\t4\t0", "7\t7\t3"]`
  - SR 实际：`ERROR Getting analyzing error from line 1, column 7 to line 1, column 74. Detail message: Windowing clause requires ORDER BY clause: sum(`sqltest_replay_s35_postgresql_window_part1`.`tenk1`.`unique1`) OVER (ROWS BETWEEN CURRENT ROW AND UNBOUNDED FOLLOWING).`
全部位置：
- s35: postgreSQL/window_part1: 33

### dialect error: Windowing clause requires ORDER BY clause: sum(?.?.?) OVER (ROWS BETWEEN N FOLLOWING AND N FOLLOWING（1 条）

模式计数：s35=1
文件计数：`postgreSQL/window_part1`=1
建议：P2 方言报错而 Spark 有结果：按根因簇定性（低成本修/归 unsupported/已知差异）

样本（每簇最多 3 条）：
- `s35 postgreSQL/window_part1:36`
  - 语句：`SELECT sum(unique1) over (rows between 1 following and 3 following), unique1, four FROM tenk1 WHERE unique1 < 10`
  - Spark 期望原文：`["0\t7\t3", "10\t5\t1", "15\t8\t0", "16\t2\t2", "16\t9\t1", "22\t6\t2", "23\t1\t1", "7\t3\t3", "9\t4\t0", "NULL\t0\t0"]`
  - SR 实际：`ERROR Getting analyzing error from line 1, column 7 to line 1, column 66. Detail message: Windowing clause requires ORDER BY clause: sum(`sqltest_replay_s35_postgresql_window_part1`.`tenk1`.`unique1`) OVER (ROWS BETWEEN 1 FOLLOWING AND 3 FOLLOWING).`
全部位置：
- s35: postgreSQL/window_part1: 36

### dialect error: Windowing clause requires ORDER BY clause: sum(?.?.?) OVER (ROWS BETWEEN N PRECEDING AND N FOLLOWING（1 条）

模式计数：s35=1
文件计数：`postgreSQL/window_part1`=1
建议：P2 方言报错而 Spark 有结果：按根因簇定性（低成本修/归 unsupported/已知差异）

样本（每簇最多 3 条）：
- `s35 postgreSQL/window_part1:34`
  - 语句：`SELECT sum(unique1) over (rows between 2 preceding and 2 following), unique1, four FROM tenk1 WHERE unique1 < 10`
  - Spark 期望原文：`["10\t0\t0", "13\t2\t2", "15\t7\t3", "22\t1\t1", "23\t3\t3", "26\t6\t2", "29\t9\t1", "31\t8\t0", "32\t5\t1", "7\t4\t0"]`
  - SR 实际：`ERROR Getting analyzing error from line 1, column 7 to line 1, column 66. Detail message: Windowing clause requires ORDER BY clause: sum(`sqltest_replay_s35_postgresql_window_part1`.`tenk1`.`unique1`) OVER (ROWS BETWEEN 2 PRECEDING AND 2 FOLLOWING).`
全部位置：
- s35: postgreSQL/window_part1: 34

### dialect error: Windowing clause requires ORDER BY clause: sum(?.?.?) OVER (ROWS BETWEEN N PRECEDING AND N PRECEDING（1 条）

模式计数：s35=1
文件计数：`postgreSQL/window_part1`=1
建议：P2 方言报错而 Spark 有结果：按根因簇定性（低成本修/归 unsupported/已知差异）

样本（每簇最多 3 条）：
- `s35 postgreSQL/window_part1:35`
  - 语句：`SELECT sum(unique1) over (rows between 2 preceding and 1 preceding), unique1, four FROM tenk1 WHERE unique1 < 10`
  - Spark 期望原文：`["10\t0\t0", "13\t3\t3", "15\t8\t0", "17\t5\t1", "3\t6\t2", "4\t2\t2", "6\t1\t1", "7\t9\t1", "8\t7\t3", "NULL\t4\t0"]`
  - SR 实际：`ERROR Getting analyzing error from line 1, column 7 to line 1, column 66. Detail message: Windowing clause requires ORDER BY clause: sum(`sqltest_replay_s35_postgresql_window_part1`.`tenk1`.`unique1`) OVER (ROWS BETWEEN 2 PRECEDING AND 1 PRECEDING).`
全部位置：
- s35: postgreSQL/window_part1: 35

### dialect error: Windowing clause requires ORDER BY clause: sum(?.?.?) OVER (ROWS BETWEEN UNBOUNDED PRECEDING AND N F（1 条）

模式计数：s35=1
文件计数：`postgreSQL/window_part1`=1
建议：P2 方言报错而 Spark 有结果：按根因簇定性（低成本修/归 unsupported/已知差异）

样本（每簇最多 3 条）：
- `s35 postgreSQL/window_part1:37`
  - 语句：`SELECT sum(unique1) over (rows between unbounded preceding and 1 following), unique1, four FROM tenk1 WHERE unique1 < 10`
  - Spark 期望原文：`["13\t1\t1", "22\t6\t2", "30\t9\t1", "35\t8\t0", "38\t5\t1", "45\t0\t0", "45\t3\t3", "45\t7\t3", "6\t4\t0", "7\t2\t2"]`
  - SR 实际：`ERROR Getting analyzing error from line 1, column 7 to line 1, column 74. Detail message: Windowing clause requires ORDER BY clause: sum(`sqltest_replay_s35_postgresql_window_part1`.`tenk1`.`unique1`) OVER (ROWS BETWEEN UNBOUNDED PRECEDING AND 1 FOLLOWING).`
全部位置：
- s35: postgreSQL/window_part1: 37

## 5. 观察与建议

- blocked 的主因是 PostgreSQL fixture 的 `CREATE TABLE temp_view_test.base_table ... USING parquet`（工具跳过 qualified name in DDL/DML）、`INSERT ... timestamp'now'`、带 NATURAL JOIN/USING/CROSS JOIN 的视图和递归视图创建失败；这些挡路语句应先由底层语法/DDL 能力或在下一轮处理，其余被挡行不应逐条计缺陷。
- P2 中最大簇 `Unknown table`（71 条合并）主要是前面的 CREATE TEMP VIEW/CREATE TABLE 失败后的连带（create_view 的 DESC 多数为视图未创建，with/join/float8 少数为 setup 视图未创建），建议在分类时按 setup 连带/blocked 处理而不是逐条改查询。
- P2 的 `Insert has filtered data`（60 条合并）集中在 numeric 的 INSERT（NaN/精度/溢出），属写路径过滤语义；`RANGE` 帧边界不可隐式转换（20 条）和 `Unsupported expr in ORDER BY`（10 条）是窗口/聚合相关误报错。
- P2 日期字面量 `today/tomorrow/yesterday/epoch/now/BC` 等约 40 条集中在 `postgreSQL/date`、`timestamp`，是方言不支持 PostgreSQL 风格日期字面量；建议归 unsupported/文档或按后续批次实现。
- P1 主要是 Spark 有类型/范围校验而方言直接返回结果：`CAST_INVALID_INPUT` 26 条（boolean/date 等）、`INVALID_FORMAT.ESC_IN_THE_MIDDLE` 16 条（LIKE ESCAPE）、`ARITHMETIC_OVERFLOW` 10 条、`CAST_OVERFLOW` 8 条、`DIVIDE_BY_ZERO` 4 条；可按类型转换/运算校验簇交给后续 fix。
- P0 主要是显示/精度簇：float4/float8/numeric 的显示与行集差异（如 `-34.84 != 0`、`Infinity != inf`、`rows 20 != 0`）、boolean 列 `false != 0`、window `last`、`make_date(-44,3,15)`、`rpad` 与 binary 显示；需按根因拆成显示格式、类型比较、窗口函数等小簇。
- 本轮只读，所有分类待需求负责人审查后交审计代理；未改 FE/BE、未 sync。

