# 第 31 批 R1 分诊与问题清单(实施会话,基于 b30rc1 全量基线)

基线: b30rc1(build 21ea78e0578f5bb0),四模式全量回放结果在 P/b31/replay-baseline/;本轮模式 s35/s42a。
范围: 查询语义(subquery, join 系列, group-by*, grouping/having, window, cte, 集合运算, order-by*, limit, order-by-and-having-on-top-of-aggregate-with-join) + range()(table-valued-functions) + NATURAL JOIN。
说明: blocked 建表/准备失败已由需求负责人先派审计代理修(N3);本文件的 P0/P1/P2 为当前基线中仍失败的条目,每条含 文件:序号、语句、Spark 期望原文、SR 实际、建议归类。

## s35 计数

match=565 P0=24 P1=4 P2=282 P3=98 command-output=0 unsupported=393 blocked=176 tool=0 oos=0

### s35 blocked 建表/准备失败 (176 条, 23 个失败语句;交由审计代理修,不计入下面 P0/P1/P2 清单)

| 失败语句 | 被挡条数 | 错误 | 样本 |
|---|---|---|---|
| subquery/scalar-subquery/scalar-subquery-predicate:4 | 27 | ERROR Getting analyzing error from line 2, column 24 to line 2, column 34. Detail message: No matching function with signature: float(decima | subquery/scalar-subquery/scalar-subquery-predicate:7; subquery/scalar-subquery/scalar-subquery-predicate:8 |
| subquery/in-subquery/in-set-operations:0 | 17 | ERROR Getting analyzing error from line 2, column 24 to line 2, column 34. Detail message: No matching function with signature: float(decima | subquery/in-subquery/in-set-operations:9; subquery/in-subquery/in-set-operations:10 |
| subquery/scalar-subquery/scalar-subquery-select:0 | 16 | ERROR Getting analyzing error from line 2, column 24 to line 2, column 34. Detail message: No matching function with signature: float(decima | subquery/scalar-subquery/scalar-subquery-select:3; subquery/scalar-subquery/scalar-subquery-select:4 |
| subquery/in-subquery/in-limit:0 | 15 | ERROR Getting analyzing error from line 2, column 24 to line 2, column 34. Detail message: No matching function with signature: float(decima | subquery/in-subquery/in-limit:3; subquery/in-subquery/in-limit:4 |
| subquery/in-subquery/in-order-by:0 | 15 | ERROR Getting analyzing error from line 2, column 24 to line 2, column 34. Detail message: No matching function with signature: float(decima | subquery/in-subquery/in-order-by:3; subquery/in-subquery/in-order-by:4 |
| subquery/in-subquery/in-group-by:0 | 14 | ERROR Getting analyzing error from line 2, column 22 to line 2, column 32. Detail message: No matching function with signature: float(decima | subquery/in-subquery/in-group-by:3; subquery/in-subquery/in-group-by:4 |
| subquery/in-subquery/in-with-cte:0 | 10 | ERROR Getting analyzing error from line 2, column 24 to line 2, column 34. Detail message: No matching function with signature: float(decima | subquery/in-subquery/in-with-cte:3; subquery/in-subquery/in-with-cte:4 |
| subquery/in-subquery/in-having:0 | 9 | ERROR Getting analyzing error from line 2, column 24 to line 2, column 34. Detail message: No matching function with signature: float(decima | subquery/in-subquery/in-having:3; subquery/in-subquery/in-having:4 |
| subquery/in-subquery/in-null-semantics:2 | 8 | ERROR Spark SQL syntax is not supported yet: USING json | subquery/in-subquery/in-null-semantics:3; subquery/in-subquery/in-null-semantics:8 |
| subquery/in-subquery/in-set-operations:1 | 8 | ERROR Getting analyzing error from line 2, column 25 to line 2, column 33. Detail message: [UNRESOLVED_ROUTINE] No matching function with si | subquery/in-subquery/in-set-operations:3; subquery/in-subquery/in-set-operations:4 |
| subquery/in-subquery/simple-in:0 | 7 | ERROR Getting analyzing error from line 2, column 22 to line 2, column 32. Detail message: No matching function with signature: float(decima | subquery/in-subquery/simple-in:3; subquery/in-subquery/simple-in:4 |
| subquery/in-subquery/not-in-joins:0 | 6 | ERROR Getting analyzing error from line 2, column 24 to line 2, column 34. Detail message: No matching function with signature: float(decima | subquery/in-subquery/not-in-joins:3; subquery/in-subquery/not-in-joins:4 |
| subquery/in-subquery/in-null-semantics:6 | 5 | ERROR Spark SQL syntax is not supported yet: USING json | subquery/in-subquery/in-null-semantics:12; subquery/in-subquery/in-null-semantics:14 |
| subquery/in-subquery/not-in-group-by:0 | 4 | ERROR Getting analyzing error from line 2, column 24 to line 2, column 34. Detail message: No matching function with signature: float(decima | subquery/in-subquery/not-in-group-by:3; subquery/in-subquery/not-in-group-by:4 |
| subquery/in-subquery/in-joins:0 | 3 | ERROR Getting analyzing error from line 2, column 24 to line 2, column 34. Detail message: No matching function with signature: float(decima | subquery/in-subquery/in-joins:11; subquery/in-subquery/in-joins:12 |
| except:9 | 2 | ERROR Getting analyzing error from line 1, column 37 to line 1, column 46. Detail message: [UNRESOLVED_ROUTINE] No matching function with si | except:10; except:11 |
| intersect-all:20 | 2 | ERROR Getting analyzing error from line 1, column 39 to line 1, column 48. Detail message: [UNRESOLVED_ROUTINE] No matching function with si | intersect-all:21; intersect-all:22 |
| subquery/in-subquery/in-null-semantics:4 | 2 | ERROR Spark SQL syntax is not supported yet: USING json | subquery/in-subquery/in-null-semantics:5; subquery/in-subquery/in-null-semantics:27 |
| union:11 | 2 | ERROR Getting analyzing error from line 1, column 37 to line 1, column 46. Detail message: [UNRESOLVED_ROUTINE] No matching function with si | union:12; union:13 |
| subquery/in-subquery/in-group-by:1 | 1 | ERROR Getting analyzing error from line 2, column 23 to line 2, column 31. Detail message: [UNRESOLVED_ROUTINE] No matching function with si | subquery/in-subquery/in-group-by:10 |
| subquery/in-subquery/not-in-group-by:1 | 1 | ERROR Getting analyzing error from line 2, column 25 to line 2, column 33. Detail message: [UNRESOLVED_ROUTINE] No matching function with si | subquery/in-subquery/not-in-group-by:5 |
| subquery/scalar-subquery/scalar-subquery-predicate:5 | 1 | ERROR Getting analyzing error from line 2, column 25 to line 2, column 33. Detail message: [UNRESOLVED_ROUTINE] No matching function with si | subquery/scalar-subquery/scalar-subquery-predicate:14 |
| subquery/scalar-subquery/scalar-subquery-predicate:6 | 1 | ERROR Getting analyzing error from line 2, column 26 to line 2, column 34. Detail message: [UNRESOLVED_ROUTINE] No matching function with si | subquery/scalar-subquery/scalar-subquery-predicate:15 |

### s35 P0 清单 (24 条, 13 簇)

| 簇 | 数量 | 建议归类 |
|---|---|---|
| rows differ: rows 1 != 0 | 5 | P0 缺陷（静默错值/结果不同） |
| rows differ: columns 4 != 3 | 3 | P0 缺陷（静默错值/结果不同） |
| rows differ: 1 != 2 | 2 | P0 缺陷（静默错值/结果不同） |
| rows differ: 1 != 3 | 2 | P0 缺陷（静默错值/结果不同） |
| rows differ: 1 != NULL | 2 | P0 缺陷（静默错值/结果不同） |
| rows differ: 3 != 5 | 2 | P0 缺陷（静默错值/结果不同） |
| rows differ: rows 3 != 0 | 2 | P0 缺陷（静默错值/结果不同） |
| row order: 1.0 != 1 | 1 | P0 缺陷（静默错值/结果不同） |
| row order: 100 != 400 | 1 | P0 缺陷（静默错值/结果不同） |
| row order: 2.0 != 2 | 1 | P0 缺陷（静默错值/结果不同） |
| rows differ: 2 != 3 | 1 | P0 缺陷（静默错值/结果不同） |
| rows differ: 2 != 4 | 1 | P0 缺陷（静默错值/结果不同） |
| rows differ: columns 4 != 2 | 1 | P0 缺陷（静默错值/结果不同） |

#### s35 P0 簇: rows differ: rows 1 != 0 (5 条)

**s35 subquery/in-subquery/not-in-unit-tests-multi-column:6** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
SELECT *
FROM   m
WHERE  b = 1.0 -- Matches (null, 1.0)
       AND (a, b) NOT IN (SELECT *
                          FROM s
                          WHERE c = 2) -- Matches (2, 3.0)
~~~
Spark 期望原文:
~~~
NULL	1.0
~~~
SR 实际:
~~~

~~~

**s35 subquery/in-subquery/not-in-unit-tests-multi-column:8** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
SELECT *
FROM   m
WHERE  b = 5.0 -- Matches (4, 5.0)
       AND (a, b) NOT IN (SELECT *
                          FROM s
                          WHERE c = 2) -- Matches (2, 3.0)
~~~
Spark 期望原文:
~~~
4	5.0
~~~
SR 实际:
~~~

~~~

**s35 subquery/in-subquery/not-in-unit-tests-single-column:6** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
SELECT *
FROM   m
WHERE  b = 3.0 -- Only matches (2, 3.0)
       AND a NOT IN (SELECT c
                     FROM   s
                     WHERE  d = 7.0) -- Matches (6, 7.0)
~~~
Spark 期望原文:
~~~
2	3.0
~~~
SR 实际:
~~~

~~~

**s35 subquery/in-subquery/not-in-unit-tests-single-column:8** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
SELECT *
FROM   m
WHERE  b = 1.0 -- Only matches (null, 1.0)
       AND a NOT IN (SELECT c
                     FROM   s
                     WHERE  d = b + 10) -- Matches no row
~~~
Spark 期望原文:
~~~
NULL	1.0
~~~
SR 实际:
~~~

~~~

**s35 subquery/in-subquery/not-in-unit-tests-single-column:9** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
SELECT *
FROM   m
WHERE  b = 3.0 -- Only matches (2, 3.0)
       AND a NOT IN (SELECT c
                     FROM   s
                     WHERE  d = b + 10) -- Matches no row
~~~
Spark 期望原文:
~~~
2	3.0
~~~
SR 实际:
~~~

~~~

#### s35 P0 簇: rows differ: columns 4 != 3 (3 条)

**s35 using-join:4** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
SELECT nt1.*, nt2.* FROM nt1 left outer join nt2 using (k)
~~~
Spark 期望原文:
~~~
one	1	one	1
one	1	one	5
three	3	NULL	NULL
two	2	two	22
~~~
SR 实际:
~~~
three	3	NULL
two	2	22
one	1	1
one	1	5
~~~

**s35 using-join:18** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
SELECT nt1.*, nt2.* FROM nt1 right outer join nt2 using (k)
~~~
Spark 期望原文:
~~~
NULL	NULL	four	4
one	1	one	1
one	1	one	5
two	2	two	22
~~~
SR 实际:
~~~
1	one	1
1	one	5
2	two	22
NULL	four	4
~~~

**s35 using-join:34** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
SELECT nt1.*, nt2.* FROM nt1 inner join nt2 using (k)
~~~
Spark 期望原文:
~~~
one	1	one	1
one	1	one	5
two	2	two	22
~~~
SR 实际:
~~~
one	1	1
one	1	5
two	2	22
~~~

#### s35 P0 簇: rows differ: 1 != 2 (2 条)

**s35 cte-legacy:5** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
WITH
  t(c) AS (SELECT 1),
  t2 AS (
    SELECT (
      SELECT max(c) FROM (
        WITH t(c) AS (SELECT 2)
        SELECT * FROM t
      )
    )
  )
SELECT * FROM t2
~~~
Spark 期望原文:
~~~
1
~~~
SR 实际:
~~~
2
~~~

**s35 intersect-all:18** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
SELECT * FROM tab1
EXCEPT
SELECT * FROM tab2
UNION ALL
SELECT * FROM tab1
INTERSECT
SELECT * FROM tab2
~~~
Spark 期望原文:
~~~
1	2
2	3
NULL	NULL
~~~
SR 实际:
~~~
2	3
NULL	NULL
1	2
1	3
~~~

#### s35 P0 簇: rows differ: 1 != 3 (2 条)

**s35 subquery/in-subquery/in-joins:22** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
SELECT s1.id, s2.id as id2 FROM s1
LEFT OUTER JOIN s2
ON s1.id = s2.id
AND s1.id IN (SELECT id FROM s3)
~~~
Spark 期望原文:
~~~
1	NULL
3	3
5	NULL
7	NULL
9	9
~~~
SR 实际:
~~~
3	3
9	9
~~~

**s35 subquery/scalar-subquery/scalar-subquery-count-bug:8** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
select *, (select count(*) from r where l.a = r.c having count(*) >= 2) from l
~~~
Spark 期望原文:
~~~
1	2.0	NULL
1	2.0	NULL
2	1.0	2
2	1.0	2
3	3.0	NULL
6	NULL	NULL
NULL	5.0	NULL
NULL	NULL	NULL
~~~
SR 实际:
~~~
3	3.0	0
2	1.0	2
2	1.0	2
NULL	NULL	0
NULL	5.0	0
6	NULL	0
1	2.0	0
1	2.0	0
~~~

#### s35 P0 簇: rows differ: 1 != NULL (2 条)

**s35 subquery/in-subquery/in-joins:24** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
SELECT s1.id, s2.id AS id2 FROM s1
FULL OUTER JOIN s2
ON s1.id = s2.id
AND s1.id IN (SELECT id FROM s3)
~~~
Spark 期望原文:
~~~
1	NULL
3	3
5	NULL
7	NULL
9	9
NULL	1
NULL	4
NULL	6
~~~
SR 实际:
~~~
NULL	6
9	9
3	3
NULL	4
NULL	1
~~~

**s35 subquery/in-subquery/in-joins:30** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
SELECT s1.id, s2.id AS id2 FROM s1
FULL OUTER JOIN s2
ON s1.id = s2.id
AND s1.id NOT IN (SELECT id FROM s3)
~~~
Spark 期望原文:
~~~
1	1
3	NULL
5	NULL
7	NULL
9	NULL
NULL	3
NULL	4
NULL	6
NULL	9
~~~
SR 实际:
~~~
NULL	9
NULL	3
NULL	4
1	1
NULL	6
5	NULL
7	NULL
~~~

#### s35 P0 簇: rows differ: 3 != 5 (2 条)

**s35 subquery/in-subquery/in-joins:27** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
SELECT s1.id AS id2 FROM s1
LEFT ANTI JOIN s2
ON s1.id = s2.id
AND s1.id NOT IN (SELECT id FROM s3)
~~~
Spark 期望原文:
~~~
3
5
7
9
~~~
SR 实际:
~~~
5
7
~~~

**s35 subquery/in-subquery/in-joins:28** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
SELECT s1.id, s2.id AS id2 FROM s1
LEFT OUTER JOIN s2
ON s1.id = s2.id
AND s1.id NOT IN (SELECT id FROM s3)
~~~
Spark 期望原文:
~~~
1	1
3	NULL
5	NULL
7	NULL
9	NULL
~~~
SR 实际:
~~~
1	1
5	NULL
7	NULL
~~~

#### s35 P0 簇: rows differ: rows 3 != 0 (2 条)

**s35 subquery/in-subquery/in-joins:21** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
SELECT s1.id as id2 FROM s1
LEFT ANTI JOIN s2
ON s1.id = s2.id
AND s1.id IN (SELECT id FROM s3)
~~~
Spark 期望原文:
~~~
1
5
7
~~~
SR 实际:
~~~

~~~

**s35 subquery/in-subquery/not-in-unit-tests-single-column:7** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
SELECT *
FROM   m
WHERE a NOT IN (SELECT c
                FROM   s
                WHERE  d = b + 10) -- Matches no row
~~~
Spark 期望原文:
~~~
2	3.0
4	5.0
NULL	1.0
~~~
SR 实际:
~~~

~~~

#### s35 P0 簇: row order: 1.0 != 1 (1 条)

**s35 order-by-nulls-ordering:13** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
select * from spark_10747_mix order by col1 nulls last, col5 nulls last
~~~
Spark 期望原文:
~~~
a	1	1.0	1.00	NULL
b	2	1.0	1.00	10.0
c	3	2.0	2.00	15.1
c	3	2.0	2.00	NULL
d	3	2.0	3.00	0.0
d	3	0.0	3.00	1.0
d	3	NULL	4.00	1.0
NULL	3	0.0	3.00	1.0
~~~
SR 实际:
~~~
a	1	1	1.00	NULL
b	2	1	1.00	10.0
c	3	2	2.00	15.1
c	3	2	2.00	NULL
d	3	2	3.00	0.0
d	3	NULL	4.00	1.0
d	3	0	3.00	1.0
NULL	3	0	3.00	1.0
~~~

#### s35 P0 簇: row order: 100 != 400 (1 条)

**s35 subquery/exists-subquery/exists-orderby-limit:4** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
SELECT id, 
       hiredate 
FROM   emp 
WHERE  EXISTS (SELECT dept.dept_id 
               FROM   dept 
               WHERE  emp.dept_id = dept.dept_id 
               ORDER  BY state) 
ORDER  BY hiredate DESC
~~~
Spark 期望原文:
~~~
800	2016-01-01
100	2005-01-01
100	2005-01-01
400	2005-01-01
200	2003-01-01
300	2002-01-01
~~~
SR 实际:
~~~
800	2016-01-01
400	2005-01-01
100	2005-01-01
100	2005-01-01
200	2003-01-01
300	2002-01-01
~~~

#### s35 P0 簇: row order: 2.0 != 2 (1 条)

**s35 order-by-nulls-ordering:15** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
select * from spark_10747_mix order by col5 desc nulls first, col3 desc nulls last
~~~
Spark 期望原文:
~~~
c	3	2.0	2.00	NULL
a	1	1.0	1.00	NULL
c	3	2.0	2.00	15.1
b	2	1.0	1.00	10.0
d	3	0.0	3.00	1.0
NULL	3	0.0	3.00	1.0
d	3	NULL	4.00	1.0
d	3	2.0	3.00	0.0
~~~
SR 实际:
~~~
c	3	2	2.00	NULL
a	1	1	1.00	NULL
c	3	2	2.00	15.1
b	2	1	1.00	10.0
NULL	3	0	3.00	1.0
d	3	0	3.00	1.0
d	3	NULL	4.00	1.0
d	3	2	3.00	0.0
~~~

#### s35 P0 簇: rows differ: 2 != 3 (1 条)

**s35 subquery/scalar-subquery/scalar-subquery-count-bug:7** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
select *, (select count(*) from r where l.a = r.c having count(*) <= 1) from l
~~~
Spark 期望原文:
~~~
1	2.0	0
1	2.0	0
2	1.0	NULL
2	1.0	NULL
3	3.0	1
6	NULL	1
NULL	5.0	0
NULL	NULL	0
~~~
SR 实际:
~~~
1	2.0	0
1	2.0	0
3	3.0	1
6	NULL	1
NULL	NULL	0
NULL	5.0	0
2	1.0	0
2	1.0	0
~~~

#### s35 P0 簇: rows differ: 2 != 4 (1 条)

**s35 grouping_set:10** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
SELECT a + b, b, sum(c) FROM (VALUES (1,1,1),(2,2,2)) AS t(a,b,c) GROUP BY GROUPING SETS ( (a + b), (b + a), (b))
~~~
Spark 期望原文:
~~~
2	NULL	1
2	NULL	1
4	NULL	2
4	NULL	2
NULL	1	1
NULL	2	2
~~~
SR 实际:
~~~
4	NULL	2
NULL	NULL	2
NULL	NULL	1
NULL	2	2
2	NULL	1
NULL	1	1
~~~

#### s35 P0 簇: rows differ: columns 4 != 2 (1 条)

**s35 using-join:26** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
SELECT nt1.*, nt2.* FROM nt1 full outer join nt2 using (k)
~~~
Spark 期望原文:
~~~
NULL	NULL	four	4
one	1	one	1
one	1	one	5
three	3	NULL	NULL
two	2	two	22
~~~
SR 实际:
~~~
NULL	4
1	1
1	5
3	NULL
2	22
~~~

### s35 P1 清单 (4 条, 3 簇)

| 簇 | 数量 | 建议归类 |
|---|---|---|
| spark error: TABLE_OR_VIEW_NOT_FOUND | 2 | P1 缺陷（应报错却执行） |
| spark error: MISSING_AGGREGATION | 1 | P1 缺陷（应报错却执行） |
| spark error: UNRESOLVED_COLUMN.WITH_SUGGESTION | 1 | P1 缺陷（应报错却执行） |

#### s35 P1 簇: spark error: TABLE_OR_VIEW_NOT_FOUND (2 条)

**s35 cte-legacy:17** — 建议归类: P1 缺陷（应报错却执行）
语句:
~~~sql
WITH
  t1 AS (SELECT 1),
  t2 AS (
    WITH t3 AS (
      SELECT * FROM t1
    )
    SELECT * FROM t3
  )
SELECT * FROM t2
~~~
Spark 期望原文:
~~~
ERROR TABLE_OR_VIEW_NOT_FOUND
~~~
SR 实际:
~~~
1
~~~

**s35 cte-legacy:19** — 建议归类: P1 缺陷（应报错却执行）
语句:
~~~sql
WITH cte_outer AS (
  SELECT 1
)
SELECT * FROM (
  WITH cte_inner AS (
    SELECT * FROM (
      WITH cte_inner_inner AS (
        SELECT * FROM cte_outer
      )
      SELECT * FROM cte_inner_inner
    )
  )
  SELECT * FROM cte_inner
)
~~~
Spark 期望原文:
~~~
ERROR TABLE_OR_VIEW_NOT_FOUND
~~~
SR 实际:
~~~
1
~~~

#### s35 P1 簇: spark error: MISSING_AGGREGATION (1 条)

**s35 grouping_set:14** — 建议归类: P1 缺陷（应报错却执行）
语句:
~~~sql
SELECT c1 FROM (values (1,2), (3,2)) t(c1, c2) GROUP BY GROUPING SETS (())
~~~
Spark 期望原文:
~~~
ERROR MISSING_AGGREGATION
~~~
SR 实际:
~~~
1
3
~~~

#### s35 P1 簇: spark error: UNRESOLVED_COLUMN.WITH_SUGGESTION (1 条)

**s35 group-by:23** — 建议归类: P1 缺陷（应报错却执行）
语句:
~~~sql
SELECT a AS k, COUNT(b) FROM testData GROUP BY k
~~~
Spark 期望原文:
~~~
ERROR UNRESOLVED_COLUMN.WITH_SUGGESTION
~~~
SR 实际:
~~~
NULL	1
1	2
2	2
3	2
~~~

### s35 P2 清单 (282 条, 30 簇)

| 簇 | 数量 | 建议归类 |
|---|---|---|
| dialect error: Column ? cannot be resolved. | 102 | P2 缺陷（列解析/作用域） |
| dialect error: [UNRESOLVED_ROUTINE] No matching function with signature: float(int(N)). | 26 | P2 缺陷（类型构造函数；N3 已派审计代理修） |
| dialect error: EXCEPT does not support ALL qualifier. | 25 | P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported） |
| dialect error: INTERSECT does not support ALL qualifier. | 21 | P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported） |
| dialect error: [AMBIGUOUS_ALIAS_IN_NESTED_CTE] Name ? is ambiguous in nested CTE. Please set ? to ? so that name de | 16 | P2 缺陷（歧义列/别名解析） |
| dialect error: No matching function with signature: float(decimal(N, N)).. | 13 | P2 缺陷（类型构造函数；N3 已派审计代理修） |
| dialect error: Not support const value quantified comparison with a correlated subquery. | 9 | P2 缺陷（相关/标量子查询支持） |
| dialect error: ? must be an aggregate expression or appear in GROUP BY clause. | 6 | P2 缺陷（GROUP BY/聚合检查） |
| dialect error: RANGE is only supported with both the lower and upper bounds UNBOUNDED or one UNBOUNDED and the othe | 6 | P2 缺陷（窗口 RANGE 边界） |
| dialect error: ERROR Not support the subquery! | 5 | P2 缺陷（相关/标量子查询支持） |
| dialect error: Join condition is missing for FULLOUTER JOIN. | 5 | P2 缺陷（无 ON 条件 JOIN 语义） |
| dialect error: Not support exists correlation subquery with Non-EQ predicate. | 5 | P2 缺陷（子查询/SQL 支持缺口） |
| dialect error: WHERE clause cannot contain aggregations. | 5 | P2 缺陷（按簇分诊） |
| dialect error: Not support Non-EQ correlated predicate in correlated subquery. | 4 | P2 缺陷（相关/标量子查询支持） |
| dialect error: Join condition is missing for LEFTANTI JOIN. | 3 | P2 缺陷（无 ON 条件 JOIN 语义） |
| dialect error: Join condition is missing for LEFTOUTER JOIN. | 3 | P2 缺陷（无 ON 条件 JOIN 语义） |
| dialect error: Join condition is missing for LEFTSEMI JOIN. | 3 | P2 缺陷（无 ON 条件 JOIN 语义） |
| dialect error: Join condition is missing for RIGHT JOIN. | 3 | P2 缺陷（无 ON 条件 JOIN 语义） |
| dialect error: Join condition is missing for RIGHTOUTER JOIN. | 3 | P2 缺陷（无 ON 条件 JOIN 语义） |
| dialect error: [UNRESOLVED_ROUTINE] No matching function with signature: decimal(int(N)). | 3 | P2 缺陷（类型构造函数；N3 已派审计代理修） |
| dialect error: ERROR Only support use correlated columns in the where clause of subqueries | 2 | P2 缺陷（相关/标量子查询支持） |
| dialect error: Not unique table/alias: ?. | 2 | P2 缺陷（按簇分诊） |
| dialect error: ORDER BY clause cannot contain grouping. | 2 | P2 缺陷（按簇分诊） |
| dialect error: ORDER BY position N is not in select list. | 2 | P2 缺陷（ORDER BY 序号） |
| dialect error: [PARSE_SYNTAX_ERROR] Syntax error at or near ? (mismatched input ? expecting {<EOF>, ?}). | 2 | P2 缺陷（语法/解析） |
| dialect error: [UNRESOLVED_ROUTINE] No matching function with signature: max(struct<? int(N)>). | 2 | P2 缺陷（类型构造函数；N3 已派审计代理修） |
| dialect error: Group by position -N is not in select list. | 1 | P2 缺陷（按簇分诊） |
| dialect error: HAVING clause cannot contain grouping. | 1 | P2 缺陷（按簇分诊） |
| dialect error: The value expression of a PRECEDING/FOLLOWING clause of a RANGE window must be implicitly convertabl | 1 | P2 缺陷（按簇分诊） |
| dialect error: [UNRESOLVED_ROUTINE] No matching function with signature: double(varchar). | 1 | P2 缺陷（类型构造函数；N3 已派审计代理修） |

#### s35 P2 簇: dialect error: Column ? cannot be resolved. (102 条)

**s35 cte:28** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select
  (WITH q AS (select T.x) select * from q)
from (select 1 x, 2 y) T
~~~
Spark 期望原文:
~~~
1
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`T`.`x`' cannot be resolved.
~~~

**s35 group-analytics:24** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT course, year, grouping__id FROM courseSales GROUP BY CUBE(course, year) ORDER BY grouping__id, course, year
~~~
Spark 期望原文:
~~~
Java	2012	0
Java	2013	0
dotNET	2012	0
dotNET	2013	0
Java	NULL	1
dotNET	NULL	1
NULL	2012	2
NULL	2013	2
NULL	NULL	3
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'grouping__id' cannot be resolved.
~~~

**s35 group-analytics:28** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT course, year FROM courseSales GROUP BY CUBE(course, year) HAVING grouping__id > 0
~~~
Spark 期望原文:
~~~
Java	NULL
NULL	2012
NULL	2013
NULL	NULL
dotNET	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'grouping__id' cannot be resolved.
~~~

**s35 group-analytics:33** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT course, year FROM courseSales GROUP BY CUBE(course, year) ORDER BY grouping__id, course, year
~~~
Spark 期望原文:
~~~
Java	2012
Java	2013
dotNET	2012
dotNET	2013
Java	NULL
dotNET	NULL
NULL	2012
NULL	2013
NULL	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'grouping__id' cannot be resolved.
~~~

**s35 group-by-all:1** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select country, count(*) from data group by ALL
~~~
Spark 期望原文:
~~~
China	2
Korea	1
UK	1
USA	3
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'ALL' cannot be resolved.
~~~

**s35 group-by-all:2** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select country, count(*) from data group by aLl
~~~
Spark 期望原文:
~~~
China	2
Korea	1
UK	1
USA	3
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'aLl' cannot be resolved.
~~~

**s35 group-by-all:5** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select country, city, count(*), sum(power) from data group by all
~~~
Spark 期望原文:
~~~
China	Hangzhou	1	14.0
China	Shanghai	1	15.0
Korea	Seoul	1	16.0
UK	London	1	17.0
USA	Berkeley	1	13.0
USA	San Francisco	2	23.0
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'all' cannot be resolved.
~~~

**s35 group-by-all:6** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select count(*), country, city, sum(power) from data group by all
~~~
Spark 期望原文:
~~~
1	China	Hangzhou	14.0
1	China	Shanghai	15.0
1	Korea	Seoul	16.0
1	UK	London	17.0
1	USA	Berkeley	13.0
2	USA	San Francisco	23.0
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'all' cannot be resolved.
~~~

**s35 group-by-all:7** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select country as con, count(*) from data group by all
~~~
Spark 期望原文:
~~~
China	2
Korea	1
UK	1
USA	3
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'all' cannot be resolved.
~~~

**s35 group-by-all:8** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select country, count(*) as cnt from data group by all
~~~
Spark 期望原文:
~~~
China	2
Korea	1
UK	1
USA	3
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'all' cannot be resolved.
~~~

**s35 group-by-all:9** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select upper(country), count(*) as powerup from data group by all
~~~
Spark 期望原文:
~~~
CHINA	2
KOREA	1
UK	1
USA	3
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'all' cannot be resolved.
~~~

**s35 group-by-all:10** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select country, sum(power) + 10 as powerup from data group by all
~~~
Spark 期望原文:
~~~
China	39.0
Korea	26.0
UK	27.0
USA	46.0
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'all' cannot be resolved.
~~~

**s35 group-by-all:11** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select country, city from data group by all
~~~
Spark 期望原文:
~~~
China	Hangzhou
China	Shanghai
Korea	Seoul
UK	London
USA	Berkeley
USA	San Francisco
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'all' cannot be resolved.
~~~

**s35 group-by-all:12** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select con, powerup from
  (select country as con, sum(power) + 10 as powerup from data group by all)
~~~
Spark 期望原文:
~~~
China	39.0
Korea	26.0
UK	27.0
USA	46.0
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'all' cannot be resolved.
~~~

**s35 group-by-all:13** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select country, count(id) as cnt from data group by all having cnt > 1
~~~
Spark 期望原文:
~~~
China	2
USA	3
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'all' cannot be resolved.
~~~

**s35 group-by-all:14** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select count(id) from data group by all
~~~
Spark 期望原文:
~~~
7
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'all' cannot be resolved.
~~~

**s35 group-by-all:15** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select count(id + power / 2) * 3 from data group by all
~~~
Spark 期望原文:
~~~
21
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'all' cannot be resolved.
~~~

**s35 group-by-all:16** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select count(*) from (select * from data where country = "DNS") group by all
~~~
Spark 期望原文:
~~~
0
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'all' cannot be resolved.
~~~

**s35 group-by-all:19** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select country, (select count(*) from data) as cnt, count(id) as cnt_id from data group by all
~~~
Spark 期望原文:
~~~
China	7	2
Korea	7	1
UK	7	1
USA	7	3
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'all' cannot be resolved.
~~~

**s35 group-by-all:20** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select country, (select count(*) from data d1 where d1.country = d2.country), count(id) from data d2 group by all
~~~
Spark 期望原文:
~~~
China	2	2
Korea	1	1
UK	1	1
USA	3	3
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'all' cannot be resolved.
~~~

**s35 group-by-all-duckdb:1** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT g, SUM(i) FROM integers GROUP BY ALL ORDER BY 1
~~~
Spark 期望原文:
~~~
0	3
1	3
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'ALL' cannot be resolved.
~~~

**s35 group-by-all-duckdb:2** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT g, SUM(i), COUNT(*), COUNT(i), SUM(g) FROM integers GROUP BY ALL ORDER BY 1
~~~
Spark 期望原文:
~~~
0	3	2	2	0
1	3	2	1	2
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'ALL' cannot be resolved.
~~~

**s35 group-by-all-duckdb:3** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT i%2, SUM(i), SUM(g) FROM integers GROUP BY ALL ORDER BY 1
~~~
Spark 期望原文:
~~~
NULL	NULL	1
0	2	0
1	4	1
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'ALL' cannot be resolved.
~~~

**s35 group-by-all-duckdb:4** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT (g+i)%2, SUM(i), SUM(g) FROM integers GROUP BY ALL ORDER BY 1
~~~
Spark 期望原文:
~~~
NULL	NULL	1
0	5	1
1	1	0
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'ALL' cannot be resolved.
~~~

**s35 group-by-all-duckdb:6** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT g, i, g%2, SUM(i), SUM(g) FROM integers GROUP BY ALL ORDER BY 1, 2, 3, 4
~~~
Spark 期望原文:
~~~
0	1	0	1	0
0	2	0	2	0
1	NULL	1	NULL	1
1	3	1	3	1
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'ALL' cannot be resolved.
~~~

**s35 group-by-all-duckdb:7** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT c0 FROM (SELECT 1 c0) t0 GROUP BY ALL HAVING c0>0
~~~
Spark 期望原文:
~~~
1
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'ALL' cannot be resolved.
~~~

**s35 group-by-all-duckdb:8** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT c0 FROM (SELECT 1 c0, 1 c1 UNION ALL SELECT 1, 2) t0 GROUP BY ALL ORDER BY c0
~~~
Spark 期望原文:
~~~
1
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'ALL' cannot be resolved.
~~~

**s35 group-by-all-mosha:1** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT 100 * SUM(i) + SUM(f) / COUNT(s) AS f1, i AS f2 FROM stuff GROUP BY ALL ORDER BY f2
~~~
Spark 期望原文:
~~~
8411.56000000000000000	42
133701.23450000000000000	1337
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'ALL' cannot be resolved.
~~~

**s35 group-by-all-mosha:2** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT i + 1 AS i1, COUNT(i - 2) ci, f / i AS fi, SUM(i + f) sif FROM stuff GROUP BY ALL ORDER BY 1, 3
~~~
Spark 期望原文:
~~~
43	1	0.232142857142857	51.7500
43	1	0.318333333333333	55.3700
1338	1	0.000923335826477	1338.2345
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'ALL' cannot be resolved.
~~~

**s35 group-by-all-mosha:3** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT i AS i, COUNT(i) ci, f AS f, SUM(i + f) sif FROM stuff GROUP BY ALL ORDER BY 1, i, 2, ci, 3, f, 4, sif
~~~
Spark 期望原文:
~~~
42	1	9.7500	51.7500
42	1	13.3700	55.3700
1337	1	1.2345	1338.2345
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'ALL' cannot be resolved.
~~~

**s35 group-by-all-mosha:4** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT i + 1, f / i, substring(s, 2, 3), extract(year from t), d / 2, size(a) FROM stuff
GROUP BY ALL ORDER BY 1, 3, 4, 5, 6, 2
~~~
Spark 期望原文:
~~~
43	0.232142857142857	ell	1970	6.685	3
43	0.318333333333333	est	1970	6.17283945E8	3
1338	0.000923335826477	h n	2000	21.0	3
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'ALL' cannot be resolved.
~~~

**s35 group-by-all-mosha:6** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT s AS s, COUNT(*) c FROM stuff GROUP BY ALL HAVING SUM(f) > 0 ORDER BY s
~~~
Spark 期望原文:
~~~
hello world	1
oh no	1
test	1
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'ALL' cannot be resolved.
~~~

**s35 group-by-all-mosha:7** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT SUM(i) si FROM stuff GROUP BY ALL HAVING si > 2
~~~
Spark 期望原文:
~~~
1421
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'ALL' cannot be resolved.
~~~

**s35 group-by-all-mosha:8** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT SUM(i) si FROM stuff GROUP BY ALL HAVING si < 2
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'ALL' cannot be resolved.
~~~

**s35 grouping_set:6** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT c1, c2, Sum(c3), grouping__id
FROM   (VALUES ('x', 'a', 10), ('y', 'b', 20) ) AS t (c1, c2, c3)
GROUP  BY GROUPING SETS ( ( c1 ), ( c2 ) )
HAVING GROUPING__ID > 1
~~~
Spark 期望原文:
~~~
NULL	a	10	2
NULL	b	20	2
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'grouping__id' cannot be resolved.
~~~

**s35 grouping_set:16** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT grouping__id, k1, k2, avg(v) FROM (VALUES (1,1,1),(2,2,2)) AS t(k1,k2,v) GROUP BY GROUPING SETS ((k1),(k1,k2),(k2,k1))
~~~
Spark 期望原文:
~~~
0	1	1	1.0
0	1	1	1.0
0	2	2	2.0
0	2	2	2.0
1	1	NULL	1.0
1	2	NULL	2.0
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'grouping__id' cannot be resolved.
~~~

**s35 order-by-all:1** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select g from data order by all
~~~
Spark 期望原文:
~~~
0
0
1
1
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'all' cannot be resolved.
~~~

**s35 order-by-all:2** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select * from data order by all
~~~
Spark 期望原文:
~~~
0	1
0	2
1	NULL
1	3
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'all' cannot be resolved.
~~~

**s35 order-by-all:3** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select * from data order by aLl
~~~
Spark 期望原文:
~~~
0	1
0	2
1	NULL
1	3
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'aLl' cannot be resolved.
~~~

**s35 order-by-all:4** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select * from data order by all asc
~~~
Spark 期望原文:
~~~
0	1
0	2
1	NULL
1	3
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'all' cannot be resolved.
~~~

**s35 order-by-all:5** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select * from data order by all desc
~~~
Spark 期望原文:
~~~
1	3
1	NULL
0	2
0	1
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'all' cannot be resolved.
~~~

**s35 order-by-all:6** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select * from data order by all nulls first
~~~
Spark 期望原文:
~~~
0	1
0	2
1	NULL
1	3
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'all' cannot be resolved.
~~~

**s35 order-by-all:7** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select * from data order by all nulls last
~~~
Spark 期望原文:
~~~
0	1
0	2
1	3
1	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'all' cannot be resolved.
~~~

**s35 order-by-all:8** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select * from data order by all asc nulls first
~~~
Spark 期望原文:
~~~
0	1
0	2
1	NULL
1	3
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'all' cannot be resolved.
~~~

**s35 order-by-all:9** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select * from data order by all desc nulls first
~~~
Spark 期望原文:
~~~
1	NULL
1	3
0	2
0	1
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'all' cannot be resolved.
~~~

**s35 order-by-all:10** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select * from data order by all asc nulls last
~~~
Spark 期望原文:
~~~
0	1
0	2
1	3
1	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'all' cannot be resolved.
~~~

**s35 order-by-all:11** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select * from data order by all desc nulls last
~~~
Spark 期望原文:
~~~
1	3
1	NULL
0	2
0	1
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'all' cannot be resolved.
~~~

**s35 order-by-all:12** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select * from data union all select * from data order by all
~~~
Spark 期望原文:
~~~
0	1
0	1
0	2
0	2
1	NULL
1	NULL
1	3
1	3
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'all' cannot be resolved.
~~~

**s35 order-by-all:13** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select * from data union select * from data order by all
~~~
Spark 期望原文:
~~~
0	1
0	2
1	NULL
1	3
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'all' cannot be resolved.
~~~

**s35 order-by-all:14** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select * from data order by all limit 2
~~~
Spark 期望原文:
~~~
0	1
0	2
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'all' cannot be resolved.
~~~

**s35 subquery/scalar-subquery/scalar-subquery-predicate:3** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT pk, cv
FROM   p, c
WHERE  p.pk = c.ck
AND    c.cv = (SELECT max(avg)
               FROM   (SELECT   c1.cv, avg(c1.cv) avg
                       FROM     c c1
                       WHERE    c1.ck = p.pk
                       GROUP BY c1.cv))
~~~
Spark 期望原文:
~~~
1	1
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s35_subquery_scalar_subquery_scalar_subquery_`.`p`.`pk`' cannot be resolved.
~~~

**s35 subquery/scalar-subquery/scalar-subquery-set-op:3** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT t0a, (SELECT sum(c) FROM
  (SELECT t1c as c
  FROM   t1
  WHERE  t1a = t0a
  UNION ALL
  SELECT t2c as c
  FROM   t2
  WHERE  t2b = t0b)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	8
2	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s35_subquery_scalar_subquery_scalar_subquery_`.`t0`.`t0a`' cannot be resolved.
~~~

**s35 subquery/scalar-subquery/scalar-subquery-set-op:4** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT * FROM t0 WHERE t0a <
(SELECT sum(c) FROM
  (SELECT t1c as c
  FROM   t1
  WHERE  t1a = t0a
  UNION ALL
  SELECT t2c as c
  FROM   t2
  WHERE  t2b = t0b)
)
~~~
Spark 期望原文:
~~~
1	1
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s35_subquery_scalar_subquery_scalar_subquery_`.`t0`.`t0a`' cannot be resolved.
~~~

**s35 subquery/scalar-subquery/scalar-subquery-set-op:5** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT t0a, (SELECT sum(c) FROM
  (SELECT t1c as c
  FROM   t1
  WHERE  t1a = t0a
  UNION ALL
  SELECT t2c as c
  FROM   t2
  WHERE  t2a = t0a)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	8
2	7
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s35_subquery_scalar_subquery_scalar_subquery_`.`t0`.`t0a`' cannot be resolved.
~~~

**s35 subquery/scalar-subquery/scalar-subquery-set-op:6** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT t0a, (SELECT sum(c) FROM
  (SELECT t1c as c
  FROM   t1
  WHERE  t1a > t0a
  UNION ALL
  SELECT t2c as c
  FROM   t2
  WHERE  t2b <= t0b)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	5
2	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s35_subquery_scalar_subquery_scalar_subquery_`.`t0`.`t0a`' cannot be resolved.
~~~

**s35 subquery/scalar-subquery/scalar-subquery-set-op:7** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT t0a, (SELECT sum(t1c) FROM
  (SELECT t1c
  FROM   t1
  WHERE  t1a = t0a
  UNION ALL
  SELECT t2c
  FROM   t2
  WHERE  t2b = t0b)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	8
2	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s35_subquery_scalar_subquery_scalar_subquery_`.`t0`.`t0a`' cannot be resolved.
~~~

**s35 subquery/scalar-subquery/scalar-subquery-set-op:8** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT t0a, (SELECT sum(t1a + 3 * t1b + 5 * t1c) FROM
  (SELECT t1c as t1a, t1a as t1b, t0a as t1c
  FROM   t1
  WHERE  t1a = t0a
  UNION ALL
  SELECT t0a as t2b, t2c as t1a, t0b as t2c
  FROM   t2
  WHERE  t2b = t0b)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	32
2	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s35_subquery_scalar_subquery_scalar_subquery_`.`t0`.`t0a`' cannot be resolved.
~~~

**s35 subquery/scalar-subquery/scalar-subquery-set-op:9** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT t0a, (SELECT count(t1c) FROM
  (SELECT t1c
  FROM   t1
  WHERE  t1a = t0a
  UNION ALL
  SELECT t2c
  FROM   t2
  WHERE  t2b = t0b)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	2
2	0
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s35_subquery_scalar_subquery_scalar_subquery_`.`t0`.`t0a`' cannot be resolved.
~~~

**s35 subquery/scalar-subquery/scalar-subquery-set-op:10** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT t0a, (SELECT sum(d) FROM
  (SELECT t1a - t0a as d
  FROM   t1
  UNION ALL
  SELECT t2a - t0a as d
  FROM   t2)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	1
2	-2
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s35_subquery_scalar_subquery_scalar_subquery_`.`t0`.`t0a`' cannot be resolved.
~~~

**s35 subquery/scalar-subquery/scalar-subquery-set-op:12** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT t0a, (SELECT sum(c) FROM
  (SELECT t1c as c
  FROM   t1
  WHERE  t1a = t0a
  UNION DISTINCT
  SELECT t2c as c
  FROM   t2
  WHERE  t2b = t0b)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	8
2	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s35_subquery_scalar_subquery_scalar_subquery_`.`t0`.`t0a`' cannot be resolved.
~~~

**s35 subquery/scalar-subquery/scalar-subquery-set-op:13** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT * FROM t0 WHERE t0a <
(SELECT sum(c) FROM
  (SELECT t1c as c
  FROM   t1
  WHERE  t1a = t0a
  UNION DISTINCT
  SELECT t2c as c
  FROM   t2
  WHERE  t2b = t0b)
)
~~~
Spark 期望原文:
~~~
1	1
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s35_subquery_scalar_subquery_scalar_subquery_`.`t0`.`t0a`' cannot be resolved.
~~~

**s35 subquery/scalar-subquery/scalar-subquery-set-op:14** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT t0a, (SELECT sum(c) FROM
  (SELECT t1c as c
  FROM   t1
  WHERE  t1a = t0a
  UNION DISTINCT
  SELECT t2c as c
  FROM   t2
  WHERE  t2a = t0a)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	8
2	7
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s35_subquery_scalar_subquery_scalar_subquery_`.`t0`.`t0a`' cannot be resolved.
~~~

**s35 subquery/scalar-subquery/scalar-subquery-set-op:15** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT t0a, (SELECT sum(c) FROM
  (SELECT t1c as c
  FROM   t1
  WHERE  t1a > t0a
  UNION DISTINCT
  SELECT t2c as c
  FROM   t2
  WHERE  t2b <= t0b)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	5
2	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s35_subquery_scalar_subquery_scalar_subquery_`.`t0`.`t0a`' cannot be resolved.
~~~

**s35 subquery/scalar-subquery/scalar-subquery-set-op:16** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT t0a, (SELECT sum(t1c) FROM
  (SELECT t1c
  FROM   t1
  WHERE  t1a = t0a
  UNION DISTINCT
  SELECT t2c
  FROM   t2
  WHERE  t2b = t0b)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	8
2	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s35_subquery_scalar_subquery_scalar_subquery_`.`t0`.`t0a`' cannot be resolved.
~~~

**s35 subquery/scalar-subquery/scalar-subquery-set-op:17** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT t0a, (SELECT sum(t1a + 3 * t1b + 5 * t1c) FROM
  (SELECT t1c as t1a, t1a as t1b, t0a as t1c
  FROM   t1
  WHERE  t1a = t0a
  UNION DISTINCT
  SELECT t0a as t2b, t2c as t1a, t0b as t2c
  FROM   t2
  WHERE  t2b = t0b)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	32
2	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s35_subquery_scalar_subquery_scalar_subquery_`.`t0`.`t0a`' cannot be resolved.
~~~

**s35 subquery/scalar-subquery/scalar-subquery-set-op:18** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT t0a, (SELECT count(t1c) FROM
  (SELECT t1c
  FROM   t1
  WHERE  t1a = t0a
  UNION DISTINCT
  SELECT t2c
  FROM   t2
  WHERE  t2b = t0b)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	2
2	0
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s35_subquery_scalar_subquery_scalar_subquery_`.`t0`.`t0a`' cannot be resolved.
~~~

**s35 subquery/scalar-subquery/scalar-subquery-set-op:19** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT t0a, (SELECT sum(d) FROM
  (SELECT t1a - t0a as d
  FROM   t1
  UNION DISTINCT
  SELECT t2a - t0a as d
  FROM   t2)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	1
2	-1
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s35_subquery_scalar_subquery_scalar_subquery_`.`t0`.`t0a`' cannot be resolved.
~~~

**s35 subquery/scalar-subquery/scalar-subquery-set-op:30** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT t0a, (SELECT sum(c) FROM
  (SELECT t1c as c
  FROM   t1
  WHERE  t1a = t0a
  INTERSECT DISTINCT
  SELECT t2c as c
  FROM   t2
  WHERE  t2b = t0b)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	NULL
2	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s35_subquery_scalar_subquery_scalar_subquery_`.`t0`.`t0a`' cannot be resolved.
~~~

**s35 subquery/scalar-subquery/scalar-subquery-set-op:31** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT * FROM t0 WHERE t0a <
(SELECT sum(c) FROM
  (SELECT t1c as c
  FROM   t1
  WHERE  t1a = t0a
  INTERSECT DISTINCT
  SELECT t2c as c
  FROM   t2
  WHERE  t2b = t0b)
)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s35_subquery_scalar_subquery_scalar_subquery_`.`t0`.`t0a`' cannot be resolved.
~~~

**s35 subquery/scalar-subquery/scalar-subquery-set-op:32** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT t0a, (SELECT sum(c) FROM
  (SELECT t1c as c
  FROM   t1
  WHERE  t1a = t0a
  INTERSECT DISTINCT
  SELECT t2c as c
  FROM   t2
  WHERE  t2a = t0a)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	NULL
2	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s35_subquery_scalar_subquery_scalar_subquery_`.`t0`.`t0a`' cannot be resolved.
~~~

**s35 subquery/scalar-subquery/scalar-subquery-set-op:33** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT t0a, (SELECT sum(c) FROM
  (SELECT t1c as c
  FROM   t1
  WHERE  t1a > t0a
  INTERSECT DISTINCT
  SELECT t2c as c
  FROM   t2
  WHERE  t2b <= t0b)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	NULL
2	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s35_subquery_scalar_subquery_scalar_subquery_`.`t0`.`t0a`' cannot be resolved.
~~~

**s35 subquery/scalar-subquery/scalar-subquery-set-op:34** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT t0a, (SELECT sum(t1c) FROM
  (SELECT t1c
  FROM   t1
  WHERE  t1a = t0a
  INTERSECT DISTINCT
  SELECT t2c
  FROM   t2
  WHERE  t2b = t0b)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	NULL
2	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s35_subquery_scalar_subquery_scalar_subquery_`.`t0`.`t0a`' cannot be resolved.
~~~

**s35 subquery/scalar-subquery/scalar-subquery-set-op:35** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT t0a, (SELECT sum(t1a + 3 * t1b + 5 * t1c) FROM
  (SELECT t1c as t1a, t1a as t1b, t0a as t1c
  FROM   t1
  WHERE  t1a = t0a
  INTERSECT DISTINCT
  SELECT t0a as t2b, t2c as t1a, t0b as t2c
  FROM   t2
  WHERE  t2b = t0b)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	NULL
2	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s35_subquery_scalar_subquery_scalar_subquery_`.`t0`.`t0a`' cannot be resolved.
~~~

**s35 subquery/scalar-subquery/scalar-subquery-set-op:36** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT t0a, (SELECT count(t1c) FROM
  (SELECT t1c
  FROM   t1
  WHERE  t1a = t0a
  INTERSECT DISTINCT
  SELECT t2c
  FROM   t2
  WHERE  t2b = t0b)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	0
2	0
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s35_subquery_scalar_subquery_scalar_subquery_`.`t0`.`t0a`' cannot be resolved.
~~~

**s35 subquery/scalar-subquery/scalar-subquery-set-op:37** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT t0a, (SELECT sum(d) FROM
  (SELECT t1a - t0a as d
  FROM   t1
  INTERSECT DISTINCT
  SELECT t2a - t0a as d
  FROM   t2)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	0
2	-1
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s35_subquery_scalar_subquery_scalar_subquery_`.`t0`.`t0a`' cannot be resolved.
~~~

**s35 subquery/scalar-subquery/scalar-subquery-set-op:48** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT t0a, (SELECT sum(c) FROM
  (SELECT t1c as c
  FROM   t1
  WHERE  t1a = t0a
  EXCEPT DISTINCT
  SELECT t2c as c
  FROM   t2
  WHERE  t2b = t0b)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	3
2	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s35_subquery_scalar_subquery_scalar_subquery_`.`t0`.`t0a`' cannot be resolved.
~~~

**s35 subquery/scalar-subquery/scalar-subquery-set-op:49** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT * FROM t0 WHERE t0a <
(SELECT sum(c) FROM
  (SELECT t1c as c
  FROM   t1
  WHERE  t1a = t0a
  EXCEPT DISTINCT
  SELECT t2c as c
  FROM   t2
  WHERE  t2b = t0b)
)
~~~
Spark 期望原文:
~~~
1	1
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s35_subquery_scalar_subquery_scalar_subquery_`.`t0`.`t0a`' cannot be resolved.
~~~

**s35 subquery/scalar-subquery/scalar-subquery-set-op:50** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT t0a, (SELECT sum(c) FROM
  (SELECT t1c as c
  FROM   t1
  WHERE  t1a = t0a
  EXCEPT DISTINCT
  SELECT t2c as c
  FROM   t2
  WHERE  t2a = t0a)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	3
2	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s35_subquery_scalar_subquery_scalar_subquery_`.`t0`.`t0a`' cannot be resolved.
~~~

**s35 subquery/scalar-subquery/scalar-subquery-set-op:51** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT t0a, (SELECT sum(c) FROM
  (SELECT t1c as c
  FROM   t1
  WHERE  t1a > t0a
  EXCEPT DISTINCT
  SELECT t2c as c
  FROM   t2
  WHERE  t2b <= t0b)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	NULL
2	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s35_subquery_scalar_subquery_scalar_subquery_`.`t0`.`t0a`' cannot be resolved.
~~~

**s35 subquery/scalar-subquery/scalar-subquery-set-op:52** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT t0a, (SELECT sum(t1c) FROM
  (SELECT t1c
  FROM   t1
  WHERE  t1a = t0a
  EXCEPT DISTINCT
  SELECT t2c
  FROM   t2
  WHERE  t2b = t0b)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	3
2	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s35_subquery_scalar_subquery_scalar_subquery_`.`t0`.`t0a`' cannot be resolved.
~~~

**s35 subquery/scalar-subquery/scalar-subquery-set-op:53** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT t0a, (SELECT sum(t1a + 3 * t1b + 5 * t1c) FROM
  (SELECT t1c as t1a, t1a as t1b, t0a as t1c
  FROM   t1
  WHERE  t1a = t0a
  EXCEPT DISTINCT
  SELECT t0a as t2b, t2c as t1a, t0b as t2c
  FROM   t2
  WHERE  t2b = t0b)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	11
2	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s35_subquery_scalar_subquery_scalar_subquery_`.`t0`.`t0a`' cannot be resolved.
~~~

**s35 subquery/scalar-subquery/scalar-subquery-set-op:54** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT t0a, (SELECT count(t1c) FROM
  (SELECT t1c
  FROM   t1
  WHERE  t1a = t0a
  EXCEPT DISTINCT
  SELECT t2c
  FROM   t2
  WHERE  t2b = t0b)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	1
2	0
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s35_subquery_scalar_subquery_scalar_subquery_`.`t0`.`t0a`' cannot be resolved.
~~~

**s35 subquery/scalar-subquery/scalar-subquery-set-op:55** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT t0a, (SELECT sum(d) FROM
  (SELECT t1a - t0a as d
  FROM   t1
  EXCEPT DISTINCT
  SELECT t2a - t0a as d
  FROM   t2)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	NULL
2	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s35_subquery_scalar_subquery_scalar_subquery_`.`t0`.`t0a`' cannot be resolved.
~~~

**s35 using-join:5** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT nt1.k, nt2.k FROM nt1 left outer join nt2 using (k)
~~~
Spark 期望原文:
~~~
one	one
one	one
three	NULL
two	two
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`nt2`.`k`' cannot be resolved.
~~~

**s35 using-join:6** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT k FROM (SELECT nt2.k FROM nt1 left outer join nt2 using (k))
~~~
Spark 期望原文:
~~~
NULL
one
one
two
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`nt2`.`k`' cannot be resolved.
~~~

**s35 using-join:7** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT nt2.k AS key FROM nt1 left outer join nt2 using (k) ORDER BY key
~~~
Spark 期望原文:
~~~
NULL
one
one
two
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`nt2`.`k`' cannot be resolved.
~~~

**s35 using-join:8** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT nt1.k, nt2.k FROM nt1 left outer join nt2 using (k) ORDER BY nt2.k
~~~
Spark 期望原文:
~~~
three	NULL
one	one
one	one
two	two
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`nt2`.`k`' cannot be resolved.
~~~

**s35 using-join:10** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT k, nt2.k FROM nt1 left outer join nt2 using (k)
~~~
Spark 期望原文:
~~~
one	one
one	one
three	NULL
two	two
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`nt2`.`k`' cannot be resolved.
~~~

**s35 using-join:19** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT nt1.k, nt2.k FROM nt1 right outer join nt2 using (k)
~~~
Spark 期望原文:
~~~
NULL	four
one	one
one	one
two	two
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`nt1`.`k`' cannot be resolved.
~~~

**s35 using-join:20** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT k FROM (SELECT nt1.k FROM nt1 right outer join nt2 using (k))
~~~
Spark 期望原文:
~~~
NULL
one
one
two
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`nt1`.`k`' cannot be resolved.
~~~

**s35 using-join:21** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT nt1.k AS key FROM nt1 right outer join nt2 using (k) ORDER BY key
~~~
Spark 期望原文:
~~~
NULL
one
one
two
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`nt1`.`k`' cannot be resolved.
~~~

**s35 using-join:22** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT k, nt1.k FROM nt1 right outer join nt2 using (k)
~~~
Spark 期望原文:
~~~
four	NULL
one	one
one	one
two	two
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`nt1`.`k`' cannot be resolved.
~~~

**s35 using-join:27** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT nt1.k, nt2.k FROM nt1 full outer join nt2 using (k)
~~~
Spark 期望原文:
~~~
NULL	four
one	one
one	one
three	NULL
two	two
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`nt1`.`k`' cannot be resolved.
~~~

**s35 using-join:28** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT k FROM (SELECT nt2.k FROM nt1 full outer join nt2 using (k))
~~~
Spark 期望原文:
~~~
NULL
four
one
one
two
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`nt2`.`k`' cannot be resolved.
~~~

**s35 using-join:29** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT nt2.k AS key FROM nt1 full outer join nt2 using (k) ORDER BY key
~~~
Spark 期望原文:
~~~
NULL
four
one
one
two
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`nt2`.`k`' cannot be resolved.
~~~

**s35 using-join:30** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT k, nt1.k FROM nt1 full outer join nt2 using (k)
~~~
Spark 期望原文:
~~~
four	NULL
one	one
one	one
three	three
two	two
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`nt1`.`k`' cannot be resolved.
~~~

**s35 using-join:31** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT k, nt2.k FROM nt1 full outer join nt2 using (k)
~~~
Spark 期望原文:
~~~
four	four
one	one
one	one
three	NULL
two	two
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`nt2`.`k`' cannot be resolved.
~~~

**s35 using-join:35** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT nt1.k, nt2.k FROM nt1 inner join nt2 using (k)
~~~
Spark 期望原文:
~~~
one	one
one	one
two	two
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`nt2`.`k`' cannot be resolved.
~~~

**s35 using-join:36** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT k FROM (SELECT nt2.k FROM nt1 inner join nt2 using (k))
~~~
Spark 期望原文:
~~~
one
one
two
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`nt2`.`k`' cannot be resolved.
~~~

**s35 using-join:37** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT nt2.k AS key FROM nt1 inner join nt2 using (k) ORDER BY key
~~~
Spark 期望原文:
~~~
one
one
two
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`nt2`.`k`' cannot be resolved.
~~~

**s35 using-join:39** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT k, nt2.k FROM nt1 inner join nt2 using (k)
~~~
Spark 期望原文:
~~~
one	one
one	one
two	two
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`nt2`.`k`' cannot be resolved.
~~~

**s35 using-join:40** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
WITH
  t1 AS (select key from values ('a') t(key)),
  t2 AS (select key from values ('a') t(key))
SELECT t1.key
FROM t1 FULL OUTER JOIN t2 USING (key)
WHERE t1.key NOT LIKE 'bb.%'
~~~
Spark 期望原文:
~~~
a
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`t1`.`key`' cannot be resolved.
~~~

#### s35 P2 簇: dialect error: [UNRESOLVED_ROUTINE] No matching function with signature: float(int(N)). (26 条)

**s35 subquery/in-subquery/in-group-by:1** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t2 as select * from values
  ("t2a", 6S, 12, 14L, float(15), 20D, 20E2BD, timestamp '2014-04-04 01:01:00.000', date '2014-04-04'),
  ("t1b", 10S, 12, 19L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("t1b", 8S, 16, 119L, float(17), 25D, 26E2BD, timestamp '2015-05-04 01:01:00.000', date '2015-05-04'),
  ("t1c", 12S, 16, 219L, float(17), 25D, 26E2BD, timestamp '2016-05-04 01:01:00.000', date '2016-05-04'),
  ("t1b", null, 16, 319L, float(17), 25D, 26E2BD, timestamp '2017-05-04 01:01:00.000', null),
  ("t2e", 8S, null, 419L, float(17), 25D, 26E2BD, timestamp '2014-06-04 01:01:00.000', date '2014-06-04'),
  ("t1f", 19S, null, 519L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("t1b", 10S, 12, 19L, float(17), 25D, 26E2BD, timestamp '2014-06-04 01:01:00.000', date '2014-06-04'),
  ("t1b", 8S, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-07-04 01:01:00.000', date '2014-07-04'),
  ("t1c", 12S, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-08-04 01:01:00.000', date '2014-08-05'),
  ("t1e", 8S, null, 19L, float(17), 25D, 26E2BD, timestamp '2014-09-04 01:01:00.000', date '2014-09-04'),
  ("t1f", 19S, null, 19L, float(17), 25D, 26E2BD, timestamp '2014-10-04 01:01:00.000', date '2014-10-04'),
  ("t1b", null, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:01:00.000', null)
  as t2(t2a, t2b, t2c, t2d, t2e, t2f, t2g, t2h, t2i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 23 to line 2, column 31. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: float(int(11)).
~~~

**s35 subquery/in-subquery/in-group-by:2** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t3 as select * from values
  ("t3a", 6S, 12, 110L, float(15), 20D, 20E2BD, timestamp '2014-04-04 01:02:00.000', date '2014-04-04'),
  ("t3a", 6S, 12, 10L, float(15), 20D, 20E2BD, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("t1b", 10S, 12, 219L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("t1b", 10S, 12, 19L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("t1b", 8S, 16, 319L, float(17), 25D, 26E2BD, timestamp '2014-06-04 01:02:00.000', date '2014-06-04'),
  ("t1b", 8S, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-07-04 01:02:00.000', date '2014-07-04'),
  ("t3c", 17S, 16, 519L, float(17), 25D, 26E2BD, timestamp '2014-08-04 01:02:00.000', date '2014-08-04'),
  ("t3c", 17S, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-09-04 01:02:00.000', date '2014-09-05'),
  ("t1b", null, 16, 419L, float(17), 25D, 26E2BD, timestamp '2014-10-04 01:02:00.000', null),
  ("t1b", null, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-11-04 01:02:00.000', null),
  ("t3b", 8S, null, 719L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("t3b", 8S, null, 19L, float(17), 25D, 26E2BD, timestamp '2015-05-04 01:02:00.000', date '2015-05-04')
  as t3(t3a, t3b, t3c, t3d, t3e, t3f, t3g, t3h, t3i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 24 to line 2, column 32. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: float(int(11)).
~~~

**s35 subquery/in-subquery/in-having:1** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t2 as select * from values
  ("val2a", 6S, 12, 14L, float(15), 20D, 20E2, timestamp '2014-04-04 01:01:00.000', date '2014-04-04'),
  ("val1b", 10S, 12, 19L, float(17), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("val1b", 8S, 16, 119L, float(17), 25D, 26E2, timestamp '2015-05-04 01:01:00.000', date '2015-05-04'),
  ("val1c", 12S, 16, 219L, float(17), 25D, 26E2, timestamp '2016-05-04 01:01:00.000', date '2016-05-04'),
  ("val1b", null, 16, 319L, float(17), 25D, 26E2, timestamp '2017-05-04 01:01:00.000', null),
  ("val2e", 8S, null, 419L, float(17), 25D, 26E2, timestamp '2014-06-04 01:01:00.000', date '2014-06-04'),
  ("val1f", 19S, null, 519L, float(17), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("val1b", 10S, 12, 19L, float(17), 25D, 26E2, timestamp '2014-06-04 01:01:00.000', date '2014-06-04'),
  ("val1b", 8S, 16, 19L, float(17), 25D, 26E2, timestamp '2014-07-04 01:01:00.000', date '2014-07-04'),
  ("val1c", 12S, 16, 19L, float(17), 25D, 26E2, timestamp '2014-08-04 01:01:00.000', date '2014-08-05'),
  ("val1e", 8S, null, 19L, float(17), 25D, 26E2, timestamp '2014-09-04 01:01:00.000', date '2014-09-04'),
  ("val1f", 19S, null, 19L, float(17), 25D, 26E2, timestamp '2014-10-04 01:01:00.000', date '2014-10-04'),
  ("val1b", null, 16, 19L, float(17), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', null)
  as t2(t2a, t2b, t2c, t2d, t2e, t2f, t2g, t2h, t2i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 25 to line 2, column 33. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: float(int(11)).
~~~

**s35 subquery/in-subquery/in-having:2** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t3 as select * from values
  ("val3a", 6S, 12, 110L, float(15), 20D, 20E2, timestamp '2014-04-04 01:02:00.000', date '2014-04-04'),
  ("val3a", 6S, 12, 10L, float(15), 20D, 20E2, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val1b", 10S, 12, 219L, float(17), 25D, 26E2, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val1b", 10S, 12, 19L, float(17), 25D, 26E2, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val1b", 8S, 16, 319L, float(17), 25D, 26E2, timestamp '2014-06-04 01:02:00.000', date '2014-06-04'),
  ("val1b", 8S, 16, 19L, float(17), 25D, 26E2, timestamp '2014-07-04 01:02:00.000', date '2014-07-04'),
  ("val3c", 17S, 16, 519L, float(17), 25D, 26E2, timestamp '2014-08-04 01:02:00.000', date '2014-08-04'),
  ("val3c", 17S, 16, 19L, float(17), 25D, 26E2, timestamp '2014-09-04 01:02:00.000', date '2014-09-05'),
  ("val1b", null, 16, 419L, float(17), 25D, 26E2, timestamp '2014-10-04 01:02:00.000', null),
  ("val1b", null, 16, 19L, float(17), 25D, 26E2, timestamp '2014-11-04 01:02:00.000', null),
  ("val3b", 8S, null, 719L, float(17), 25D, 26E2, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val3b", 8S, null, 19L, float(17), 25D, 26E2, timestamp '2015-05-04 01:02:00.000', date '2015-05-04')
  as t3(t3a, t3b, t3c, t3d, t3e, t3f, t3g, t3h, t3i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 26 to line 2, column 34. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: float(int(11)).
~~~

**s35 subquery/in-subquery/in-joins:1** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t2 as select * from values
  ("val2a", 6S, 12, 14L, float(15), 20D, 20E2, timestamp '2014-04-04 01:01:00.000', date '2014-04-04'),
  ("val1b", 10S, 12, 19L, float(17), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("val1b", 8S, 16, 119L, float(17), 25D, 26E2, timestamp '2015-05-04 01:01:00.000', date '2015-05-04'),
  ("val1c", 12S, 16, 219L, float(17), 25D, 26E2, timestamp '2016-05-04 01:01:00.000', date '2016-05-04'),
  ("val1b", null, 16, 319L, float(17), 25D, 26E2, timestamp '2017-05-04 01:01:00.000', null),
  ("val2e", 8S, null, 419L, float(17), 25D, 26E2, timestamp '2014-06-04 01:01:00.000', date '2014-06-04'),
  ("val1f", 19S, null, 519L, float(17), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("val1b", 10S, 12, 19L, float(17), 25D, 26E2, timestamp '2014-06-04 01:01:00.000', date '2014-06-04'),
  ("val1b", 8S, 16, 19L, float(17), 25D, 26E2, timestamp '2014-07-04 01:01:00.000', date '2014-07-04'),
  ("val1c", 12S, 16, 19L, float(17), 25D, 26E2, timestamp '2014-08-04 01:01:00.000', date '2014-08-05'),
  ("val1e", 8S, null, 19L, float(17), 25D, 26E2, timestamp '2014-09-04 01:01:00.000', date '2014-09-04'),
  ("val1f", 19S, null, 19L, float(17), 25D, 26E2, timestamp '2014-10-04 01:01:00.000', date '2014-10-04'),
  ("val1b", null, 16, 19L, float(17), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', null)
  as t2(t2a, t2b, t2c, t2d, t2e, t2f, t2g, t2h, t2i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 25 to line 2, column 33. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: float(int(11)).
~~~

**s35 subquery/in-subquery/in-joins:2** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t3 as select * from values
  ("val3a", 6S, 12, 110L, float(15), 20D, 20E2, timestamp '2014-04-04 01:02:00.000', date '2014-04-04'),
  ("val3a", 6S, 12, 10L, float(15), 20D, 20E2, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val1b", 10S, 12, 219L, float(17), 25D, 26E2, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val1b", 10S, 12, 19L, float(17), 25D, 26E2, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val1b", 8S, 16, 319L, float(17), 25D, 26E2, timestamp '2014-06-04 01:02:00.000', date '2014-06-04'),
  ("val1b", 8S, 16, 19L, float(17), 25D, 26E2, timestamp '2014-07-04 01:02:00.000', date '2014-07-04'),
  ("val3c", 17S, 16, 519L, float(17), 25D, 26E2, timestamp '2014-08-04 01:02:00.000', date '2014-08-04'),
  ("val3c", 17S, 16, 19L, float(17), 25D, 26E2, timestamp '2014-09-04 01:02:00.000', date '2014-09-05'),
  ("val1b", null, 16, 419L, float(17), 25D, 26E2, timestamp '2014-10-04 01:02:00.000', null),
  ("val1b", null, 16, 19L, float(17), 25D, 26E2, timestamp '2014-11-04 01:02:00.000', null),
  ("val3b", 8S, null, 719L, float(17), 25D, 26E2, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val3b", 8S, null, 19L, float(17), 25D, 26E2, timestamp '2015-05-04 01:02:00.000', date '2015-05-04')
  as t3(t3a, t3b, t3c, t3d, t3e, t3f, t3g, t3h, t3i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 26 to line 2, column 34. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: float(int(11)).
~~~

**s35 subquery/in-subquery/in-limit:1** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t2 as select * from values
  ("val2a", 6S, 12, 14L, float(15), 20D, 20E2BD, timestamp '2014-04-04 01:01:00.000', date '2014-04-04'),
  ("val1b", 10S, 12, 19L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("val1b", 8S, 16, 119L, float(17), 25D, 26E2BD, timestamp '2015-05-04 01:01:00.000', date '2015-05-04'),
  ("val1c", 12S, 16, 219L, float(17), 25D, 26E2BD, timestamp '2016-05-04 01:01:00.000', date '2016-05-04'),
  ("val1b", null, 16, 319L, float(17), 25D, 26E2BD, timestamp '2017-05-04 01:01:00.000', null),
  ("val2e", 8S, null, 419L, float(17), 25D, 26E2BD, timestamp '2014-06-04 01:01:00.000', date '2014-06-04'),
  ("val1f", 19S, null, 519L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("val1b", 10S, 12, 19L, float(17), 25D, 26E2BD, timestamp '2014-06-04 01:01:00.000', date '2014-06-04'),
  ("val1b", 8S, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-07-04 01:01:00.000', date '2014-07-04'),
  ("val1c", 12S, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-08-04 01:01:00.000', date '2014-08-05'),
  ("val1e", 8S, null, 19L, float(17), 25D, 26E2BD, timestamp '2014-09-04 01:01:00.000', date '2014-09-04'),
  ("val1f", 19S, null, 19L, float(17), 25D, 26E2BD, timestamp '2014-10-04 01:01:00.000', date '2014-10-04'),
  ("val1b", null, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:01:00.000', null)
  as t2(t2a, t2b, t2c, t2d, t2e, t2f, t2g, t2h, t2i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 25 to line 2, column 33. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: float(int(11)).
~~~

**s35 subquery/in-subquery/in-limit:2** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t3 as select * from values
  ("val3a", 6S, 12, 110L, float(15), 20D, 20E2BD, timestamp '2014-04-04 01:02:00.000', date '2014-04-04'),
  ("val3a", 6S, 12, 10L, float(15), 20D, 20E2BD, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val1b", 10S, 12, 219L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val1b", 10S, 12, 19L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val1b", 8S, 16, 319L, float(17), 25D, 26E2BD, timestamp '2014-06-04 01:02:00.000', date '2014-06-04'),
  ("val1b", 8S, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-07-04 01:02:00.000', date '2014-07-04'),
  ("val3c", 17S, 16, 519L, float(17), 25D, 26E2BD, timestamp '2014-08-04 01:02:00.000', date '2014-08-04'),
  ("val3c", 17S, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-09-04 01:02:00.000', date '2014-09-05'),
  ("val1b", null, 16, 419L, float(17), 25D, 26E2BD, timestamp '2014-10-04 01:02:00.000', null),
  ("val1b", null, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-11-04 01:02:00.000', null),
  ("val3b", 8S, null, 719L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val3b", 8S, null, 19L, float(17), 25D, 26E2BD, timestamp '2015-05-04 01:02:00.000', date '2015-05-04')
  as t3(t3a, t3b, t3c, t3d, t3e, t3f, t3g, t3h, t3i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 26 to line 2, column 34. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: float(int(11)).
~~~

**s35 subquery/in-subquery/in-multiple-columns:1** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t2 as select * from values
  ("val2a", 6S, 12, 14L, float(15), 20D, 20E2, timestamp '2014-04-04 01:01:00.000', date '2014-04-04'),
  ("val1b", 10S, 12, 19L, float(17), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("val1b", 8S, 16, 119L, float(17), 25D, 26E2, timestamp '2015-05-04 01:01:00.000', date '2015-05-04'),
  ("val1c", 12S, 16, 219L, float(17), 25D, 26E2, timestamp '2016-05-04 01:01:00.000', date '2016-05-04'),
  ("val1b", null, 16, 319L, float(17), 25D, 26E2, timestamp '2017-05-04 01:01:00.000', null),
  ("val2e", 8S, null, 419L, float(17), 25D, 26E2, timestamp '2014-06-04 01:01:00.000', date '2014-06-04'),
  ("val1f", 19S, null, 519L, float(17), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("val1b", 10S, 12, 19L, float(17), 25D, 26E2, timestamp '2014-06-04 01:01:00.000', date '2014-06-04'),
  ("val1b", 8S, 16, 19L, float(17), 25D, 26E2, timestamp '2014-07-04 01:01:00.000', date '2014-07-04'),
  ("val1c", 12S, 16, 19L, float(17), 25D, 26E2, timestamp '2014-08-04 01:01:00.000', date '2014-08-05'),
  ("val1e", 8S, null, 19L, float(17), 25D, 26E2, timestamp '2014-09-04 01:01:00.000', date '2014-09-04'),
  ("val1f", 19S, null, 19L, float(17), 25D, 26E2, timestamp '2014-10-04 01:01:00.000', date '2014-10-04'),
  ("val1b", null, 16, 19L, float(17), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', null)
  as t2(t2a, t2b, t2c, t2d, t2e, t2f, t2g, t2h, t2i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 25 to line 2, column 33. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: float(int(11)).
~~~

**s35 subquery/in-subquery/in-multiple-columns:2** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t3 as select * from values
  ("val3a", 6S, 12, 110L, float(15), 20D, 20E2, timestamp '2014-04-04 01:02:00.000', date '2014-04-04'),
  ("val3a", 6S, 12, 10L, float(15), 20D, 20E2, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val1b", 10S, 12, 219L, float(17), 25D, 26E2, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val1b", 10S, 12, 19L, float(17), 25D, 26E2, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val1b", 8S, 16, 319L, float(17), 25D, 26E2, timestamp '2014-06-04 01:02:00.000', date '2014-06-04'),
  ("val1b", 8S, 16, 19L, float(17), 25D, 26E2, timestamp '2014-07-04 01:02:00.000', date '2014-07-04'),
  ("val3c", 17S, 16, 519L, float(17), 25D, 26E2, timestamp '2014-08-04 01:02:00.000', date '2014-08-04'),
  ("val3c", 17S, 16, 19L, float(17), 25D, 26E2, timestamp '2014-09-04 01:02:00.000', date '2014-09-05'),
  ("val1b", null, 16, 419L, float(17), 25D, 26E2, timestamp '2014-10-04 01:02:00.000', null),
  ("val1b", null, 16, 19L, float(17), 25D, 26E2, timestamp '2014-11-04 01:02:00.000', null),
  ("val3b", 8S, null, 719L, float(17), 25D, 26E2, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val3b", 8S, null, 19L, float(17), 25D, 26E2, timestamp '2015-05-04 01:02:00.000', date '2015-05-04')
  as t3(t3a, t3b, t3c, t3d, t3e, t3f, t3g, t3h, t3i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 26 to line 2, column 34. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: float(int(11)).
~~~

**s35 subquery/in-subquery/in-order-by:1** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t2 as select * from values
  ("val2a", 6S, 12, 14L, float(15), 20D, 20E2BD, timestamp '2014-04-04 01:01:00.000', date '2014-04-04'),
  ("val1b", 10S, 12, 19L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("val1b", 8S, 16, 119L, float(17), 25D, 26E2BD, timestamp '2015-05-04 01:01:00.000', date '2015-05-04'),
  ("val1c", 12S, 16, 219L, float(17), 25D, 26E2BD, timestamp '2016-05-04 01:01:00.000', date '2016-05-04'),
  ("val1b", null, 16, 319L, float(17), 25D, 26E2BD, timestamp '2017-05-04 01:01:00.000', null),
  ("val2e", 8S, null, 419L, float(17), 25D, 26E2BD, timestamp '2014-06-04 01:01:00.000', date '2014-06-04'),
  ("val1f", 19S, null, 519L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("val1b", 10S, 12, 19L, float(17), 25D, 26E2BD, timestamp '2014-06-04 01:01:00.000', date '2014-06-04'),
  ("val1b", 8S, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-07-04 01:01:00.000', date '2014-07-04'),
  ("val1c", 12S, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-08-04 01:01:00.000', date '2014-08-05'),
  ("val1e", 8S, null, 19L, float(17), 25D, 26E2BD, timestamp '2014-09-04 01:01:00.000', date '2014-09-04'),
  ("val1f", 19S, null, 19L, float(17), 25D, 26E2BD, timestamp '2014-10-04 01:01:00.000', date '2014-10-04'),
  ("val1b", null, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:01:00.000', null)
  as t2(t2a, t2b, t2c, t2d, t2e, t2f, t2g, t2h, t2i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 25 to line 2, column 33. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: float(int(11)).
~~~

**s35 subquery/in-subquery/in-order-by:2** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t3 as select * from values
  ("val3a", 6S, 12, 110L, float(15), 20D, 20E2BD, timestamp '2014-04-04 01:02:00.000', date '2014-04-04'),
  ("val3a", 6S, 12, 10L, float(15), 20D, 20E2BD, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val1b", 10S, 12, 219L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val1b", 10S, 12, 19L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val1b", 8S, 16, 319L, float(17), 25D, 26E2BD, timestamp '2014-06-04 01:02:00.000', date '2014-06-04'),
  ("val1b", 8S, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-07-04 01:02:00.000', date '2014-07-04'),
  ("val3c", 17S, 16, 519L, float(17), 25D, 26E2BD, timestamp '2014-08-04 01:02:00.000', date '2014-08-04'),
  ("val3c", 17S, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-09-04 01:02:00.000', date '2014-09-05'),
  ("val1b", null, 16, 419L, float(17), 25D, 26E2BD, timestamp '2014-10-04 01:02:00.000', null),
  ("val1b", null, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-11-04 01:02:00.000', null),
  ("val3b", 8S, null, 719L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val3b", 8S, null, 19L, float(17), 25D, 26E2BD, timestamp '2015-05-04 01:02:00.000', date '2015-05-04')
  as t3(t3a, t3b, t3c, t3d, t3e, t3f, t3g, t3h, t3i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 26 to line 2, column 34. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: float(int(11)).
~~~

**s35 subquery/in-subquery/in-set-operations:1** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t2 as select * from values
  ("val2a", 6S, 12, 14L, float(15), 20D, 20E2BD, timestamp '2014-04-04 01:01:00.000', date '2014-04-04'),
  ("val1b", 10S, 12, 19L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("val1b", 8S, 16, 119L, float(17), 25D, 26E2BD, timestamp '2015-05-04 01:01:00.000', date '2015-05-04'),
  ("val1c", 12S, 16, 219L, float(17), 25D, 26E2BD, timestamp '2016-05-04 01:01:00.000', date '2016-05-04'),
  ("val1b", null, 16, 319L, float(17), 25D, 26E2BD, timestamp '2017-05-04 01:01:00.000', null),
  ("val2e", 8S, null, 419L, float(17), 25D, 26E2BD, timestamp '2014-06-04 01:01:00.000', date '2014-06-04'),
  ("val1f", 19S, null, 519L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("val1b", 10S, 12, 19L, float(17), 25D, 26E2BD, timestamp '2014-06-04 01:01:00.000', date '2014-06-04'),
  ("val1b", 8S, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-07-04 01:01:00.000', date '2014-07-04'),
  ("val1c", 12S, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-08-04 01:01:00.000', date '2014-08-05'),
  ("val1e", 8S, null, 19L, float(17), 25D, 26E2BD, timestamp '2014-09-04 01:01:00.000', date '2014-09-04'),
  ("val1f", 19S, null, 19L, float(17), 25D, 26E2BD, timestamp '2014-10-04 01:01:00.000', date '2014-10-04'),
  ("val1b", null, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:01:00.000', null)
  as t2(t2a, t2b, t2c, t2d, t2e, t2f, t2g, t2h, t2i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 25 to line 2, column 33. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: float(int(11)).
~~~

**s35 subquery/in-subquery/in-set-operations:2** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t3 as select * from values
  ("val3a", 6S, 12, 110L, float(15), 20D, 20E2BD, timestamp '2014-04-04 01:02:00.000', date '2014-04-04'),
  ("val3a", 6S, 12, 10L, float(15), 20D, 20E2BD, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val1b", 10S, 12, 219L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val1b", 10S, 12, 19L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val1b", 8S, 16, 319L, float(17), 25D, 26E2BD, timestamp '2014-06-04 01:02:00.000', date '2014-06-04'),
  ("val1b", 8S, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-07-04 01:02:00.000', date '2014-07-04'),
  ("val3c", 17S, 16, 519L, float(17), 25D, 26E2BD, timestamp '2014-08-04 01:02:00.000', date '2014-08-04'),
  ("val3c", 17S, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-09-04 01:02:00.000', date '2014-09-05'),
  ("val1b", null, 16, 419L, float(17), 25D, 26E2BD, timestamp '2014-10-04 01:02:00.000', null),
  ("val1b", null, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-11-04 01:02:00.000', null),
  ("val3b", 8S, null, 719L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val3b", 8S, null, 19L, float(17), 25D, 26E2BD, timestamp '2015-05-04 01:02:00.000', date '2015-05-04')
  as t3(t3a, t3b, t3c, t3d, t3e, t3f, t3g, t3h, t3i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 26 to line 2, column 34. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: float(int(11)).
~~~

**s35 subquery/in-subquery/in-with-cte:1** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t2 as select * from values
  ("val2a", 6S, 12, 14L, float(15), 20D, 20E2, timestamp '2014-04-04 01:01:00.000', date '2014-04-04'),
  ("val1b", 10S, 12, 19L, float(17), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("val1b", 8S, 16, 119L, float(17), 25D, 26E2, timestamp '2015-05-04 01:01:00.000', date '2015-05-04'),
  ("val1c", 12S, 16, 219L, float(17), 25D, 26E2, timestamp '2016-05-04 01:01:00.000', date '2016-05-04'),
  ("val1b", null, 16, 319L, float(17), 25D, 26E2, timestamp '2017-05-04 01:01:00.000', null),
  ("val2e", 8S, null, 419L, float(17), 25D, 26E2, timestamp '2014-06-04 01:01:00.000', date '2014-06-04'),
  ("val1f", 19S, null, 519L, float(17), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("val1b", 10S, 12, 19L, float(17), 25D, 26E2, timestamp '2014-06-04 01:01:00.000', date '2014-06-04'),
  ("val1b", 8S, 16, 19L, float(17), 25D, 26E2, timestamp '2014-07-04 01:01:00.000', date '2014-07-04'),
  ("val1c", 12S, 16, 19L, float(17), 25D, 26E2, timestamp '2014-08-04 01:01:00.000', date '2014-08-05'),
  ("val1e", 8S, null, 19L, float(17), 25D, 26E2, timestamp '2014-09-04 01:01:00.000', date '2014-09-04'),
  ("val1f", 19S, null, 19L, float(17), 25D, 26E2, timestamp '2014-10-04 01:01:00.000', date '2014-10-04'),
  ("val1b", null, 16, 19L, float(17), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', null)
  as t2(t2a, t2b, t2c, t2d, t2e, t2f, t2g, t2h, t2i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 25 to line 2, column 33. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: float(int(11)).
~~~

**s35 subquery/in-subquery/in-with-cte:2** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t3 as select * from values
  ("val3a", 6S, 12, 110L, float(15), 20D, 20E2, timestamp '2014-04-04 01:02:00.000', date '2014-04-04'),
  ("val3a", 6S, 12, 10L, float(15), 20D, 20E2, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val1b", 10S, 12, 219L, float(17), 25D, 26E2, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val1b", 10S, 12, 19L, float(17), 25D, 26E2, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val1b", 8S, 16, 319L, float(17), 25D, 26E2, timestamp '2014-06-04 01:02:00.000', date '2014-06-04'),
  ("val1b", 8S, 16, 19L, float(17), 25D, 26E2, timestamp '2014-07-04 01:02:00.000', date '2014-07-04'),
  ("val3c", 17S, 16, 519L, float(17), 25D, 26E2, timestamp '2014-08-04 01:02:00.000', date '2014-08-04'),
  ("val3c", 17S, 16, 19L, float(17), 25D, 26E2, timestamp '2014-09-04 01:02:00.000', date '2014-09-05'),
  ("val1b", null, 16, 419L, float(17), 25D, 26E2, timestamp '2014-10-04 01:02:00.000', null),
  ("val1b", null, 16, 19L, float(17), 25D, 26E2, timestamp '2014-11-04 01:02:00.000', null),
  ("val3b", 8S, null, 719L, float(17), 25D, 26E2, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val3b", 8S, null, 19L, float(17), 25D, 26E2, timestamp '2015-05-04 01:02:00.000', date '2015-05-04')
  as t3(t3a, t3b, t3c, t3d, t3e, t3f, t3g, t3h, t3i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 26 to line 2, column 34. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: float(int(11)).
~~~

**s35 subquery/in-subquery/not-in-group-by:1** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t2 as select * from values
  ("val2a", 6S, 12, 14L, float(15), 20D, 20E2, timestamp '2014-04-04 01:01:00.000', date '2014-04-04'),
  ("val1b", 10S, 12, 19L, float(17), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("val1b", 8S, 16, 119L, float(17), 25D, 26E2, timestamp '2015-05-04 01:01:00.000', date '2015-05-04'),
  ("val1c", 12S, 16, 219L, float(17), 25D, 26E2, timestamp '2016-05-04 01:01:00.000', date '2016-05-04'),
  ("val1b", null, 16, 319L, float(17), 25D, 26E2, timestamp '2017-05-04 01:01:00.000', null),
  ("val2e", 8S, null, 419L, float(17), 25D, 26E2, timestamp '2014-06-04 01:01:00.000', date '2014-06-04'),
  ("val1f", 19S, null, 519L, float(17), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("val1b", 10S, 12, 19L, float(17), 25D, 26E2, timestamp '2014-06-04 01:01:00.000', date '2014-06-04'),
  ("val1b", 8S, 16, 19L, float(17), 25D, 26E2, timestamp '2014-07-04 01:01:00.000', date '2014-07-04'),
  ("val1c", 12S, 16, 19L, float(17), 25D, 26E2, timestamp '2014-08-04 01:01:00.000', date '2014-08-05'),
  ("val1e", 8S, null, 19L, float(17), 25D, 26E2, timestamp '2014-09-04 01:01:00.000', date '2014-09-04'),
  ("val1f", 19S, null, 19L, float(17), 25D, 26E2, timestamp '2014-10-04 01:01:00.000', date '2014-10-04'),
  ("val1b", null, 16, 19L, float(17), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', null)
  as t2(t2a, t2b, t2c, t2d, t2e, t2f, t2g, t2h, t2i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 25 to line 2, column 33. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: float(int(11)).
~~~

**s35 subquery/in-subquery/not-in-group-by:2** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t3 as select * from values
  ("val3a", 6S, 12, 110L, float(15), 20D, 20E2, timestamp '2014-04-04 01:02:00.000', date '2014-04-04'),
  ("val3a", 6S, 12, 10L, float(15), 20D, 20E2, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val1b", 10S, 12, 219L, float(17), 25D, 26E2, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val1b", 10S, 12, 19L, float(17), 25D, 26E2, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val1b", 8S, 16, 319L, float(17), 25D, 26E2, timestamp '2014-06-04 01:02:00.000', date '2014-06-04'),
  ("val1b", 8S, 16, 19L, float(17), 25D, 26E2, timestamp '2014-07-04 01:02:00.000', date '2014-07-04'),
  ("val3c", 17S, 16, 519L, float(17), 25D, 26E2, timestamp '2014-08-04 01:02:00.000', date '2014-08-04'),
  ("val3c", 17S, 16, 19L, float(17), 25D, 26E2, timestamp '2014-09-04 01:02:00.000', date '2014-09-05'),
  ("val1b", null, 16, 419L, float(17), 25D, 26E2, timestamp '2014-10-04 01:02:00.000', null),
  ("val1b", null, 16, 19L, float(17), 25D, 26E2, timestamp '2014-11-04 01:02:00.000', null),
  ("val3b", 8S, null, 719L, float(17), 25D, 26E2, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val3b", 8S, null, 19L, float(17), 25D, 26E2, timestamp '2015-05-04 01:02:00.000', date '2015-05-04')
  as t3(t3a, t3b, t3c, t3d, t3e, t3f, t3g, t3h, t3i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 26 to line 2, column 34. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: float(int(11)).
~~~

**s35 subquery/in-subquery/not-in-joins:1** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t2 as select * from values
  ("val2a", 6S, 12, 14L, float(15), 20D, 20E2, timestamp '2014-04-04 01:01:00.000', date '2014-04-04'),
  ("val1b", 10S, 12, 19L, float(17), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("val1b", 8S, 16, 119L, float(17), 25D, 26E2, timestamp '2015-05-04 01:01:00.000', date '2015-05-04'),
  ("val1c", 12S, 16, 219L, float(17), 25D, 26E2, timestamp '2016-05-04 01:01:00.000', date '2016-05-04'),
  ("val1b", null, 16, 319L, float(17), 25D, 26E2, timestamp '2017-05-04 01:01:00.000', null),
  ("val2e", 8S, null, 419L, float(17), 25D, 26E2, timestamp '2014-06-04 01:01:00.000', date '2014-06-04'),
  ("val1f", 19S, null, 519L, float(17), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("val1b", 10S, 12, 19L, float(17), 25D, 26E2, timestamp '2014-06-04 01:01:00.000', date '2014-06-04'),
  ("val1b", 8S, 16, 19L, float(17), 25D, 26E2, timestamp '2014-07-04 01:01:00.000', date '2014-07-04'),
  ("val1c", 12S, 16, 19L, float(17), 25D, 26E2, timestamp '2014-08-04 01:01:00.000', date '2014-08-05'),
  ("val1e", 8S, null, 19L, float(17), 25D, 26E2, timestamp '2014-09-04 01:01:00.000', date '2014-09-04'),
  ("val1f", 19S, null, 19L, float(17), 25D, 26E2, timestamp '2014-10-04 01:01:00.000', date '2014-10-04'),
  ("val1b", null, 16, 19L, float(17), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', null)
  as t2(t2a, t2b, t2c, t2d, t2e, t2f, t2g, t2h, t2i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 25 to line 2, column 33. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: float(int(11)).
~~~

**s35 subquery/in-subquery/not-in-joins:2** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t3 as select * from values
  ("val3a", 6S, 12, 110L, float(15), 20D, 20E2, timestamp '2014-04-04 01:02:00.000', date '2014-04-04'),
  ("val3a", 6S, 12, 10L, float(15), 20D, 20E2, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val1b", 10S, 12, 219L, float(17), 25D, 26E2, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val1b", 10S, 12, 19L, float(17), 25D, 26E2, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val1b", 8S, 16, 319L, float(17), 25D, 26E2, timestamp '2014-06-04 01:02:00.000', date '2014-06-04'),
  ("val1b", 8S, 16, 19L, float(17), 25D, 26E2, timestamp '2014-07-04 01:02:00.000', date '2014-07-04'),
  ("val3c", 17S, 16, 519L, float(17), 25D, 26E2, timestamp '2014-08-04 01:02:00.000', date '2014-08-04'),
  ("val3c", 17S, 16, 19L, float(17), 25D, 26E2, timestamp '2014-09-04 01:02:00.000', date '2014-09-05'),
  ("val1b", null, 16, 419L, float(17), 25D, 26E2, timestamp '2014-10-04 01:02:00.000', null),
  ("val1b", null, 16, 19L, float(17), 25D, 26E2, timestamp '2014-11-04 01:02:00.000', null),
  ("val3b", 8S, null, 719L, float(17), 25D, 26E2, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val3b", 8S, null, 19L, float(17), 25D, 26E2, timestamp '2015-05-04 01:02:00.000', date '2015-05-04')
  as t3(t3a, t3b, t3c, t3d, t3e, t3f, t3g, t3h, t3i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 26 to line 2, column 34. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: float(int(11)).
~~~

**s35 subquery/in-subquery/simple-in:1** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t2 as select * from values
  ("t2a", 6S, 12, 14L, float(15), 20D, 20E2BD, timestamp '2014-04-04 01:01:00.000', date '2014-04-04'),
  ("t1b", 10S, 12, 19L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("t1b", 8S, 16, 119L, float(17), 25D, 26E2BD, timestamp '2015-05-04 01:01:00.000', date '2015-05-04'),
  ("t1c", 12S, 16, 219L, float(17), 25D, 26E2BD, timestamp '2016-05-04 01:01:00.000', date '2016-05-04'),
  ("t1b", null, 16, 319L, float(17), 25D, 26E2BD, timestamp '2017-05-04 01:01:00.000', null),
  ("t2e", 8S, null, 419L, float(17), 25D, 26E2BD, timestamp '2014-06-04 01:01:00.000', date '2014-06-04'),
  ("t1f", 19S, null, 519L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("t1b", 10S, 12, 19L, float(17), 25D, 26E2BD, timestamp '2014-06-04 01:01:00.000', date '2014-06-04'),
  ("t1b", 8S, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-07-04 01:01:00.000', date '2014-07-04'),
  ("t1c", 12S, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-08-04 01:01:00.000', date '2014-08-05'),
  ("t1e", 8S, null, 19L, float(17), 25D, 26E2BD, timestamp '2014-09-04 01:01:00.000', date '2014-09-04'),
  ("t1f", 19S, null, 19L, float(17), 25D, 26E2BD, timestamp '2014-10-04 01:01:00.000', date '2014-10-04'),
  ("t1b", null, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:01:00.000', null)
  as t2(t2a, t2b, t2c, t2d, t2e, t2f, t2g, t2h, t2i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 23 to line 2, column 31. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: float(int(11)).
~~~

**s35 subquery/in-subquery/simple-in:2** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t3 as select * from values
  ("t3a", 6S, 12, 110L, float(15), 20D, 20E2BD, timestamp '2014-04-04 01:02:00.000', date '2014-04-04'),
  ("t3a", 6S, 12, 10L, float(15), 20D, 20E2BD, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("t1b", 10S, 12, 219L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("t1b", 10S, 12, 19L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("t1b", 8S, 16, 319L, float(17), 25D, 26E2BD, timestamp '2014-06-04 01:02:00.000', date '2014-06-04'),
  ("t1b", 8S, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-07-04 01:02:00.000', date '2014-07-04'),
  ("t3c", 17S, 16, 519L, float(17), 25D, 26E2BD, timestamp '2014-08-04 01:02:00.000', date '2014-08-04'),
  ("t3c", 17S, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-09-04 01:02:00.000', date '2014-09-05'),
  ("t1b", null, 16, 419L, float(17), 25D, 26E2BD, timestamp '2014-10-04 01:02:00.000', null),
  ("t1b", null, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-11-04 01:02:00.000', null),
  ("t3b", 8S, null, 719L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("t3b", 8S, null, 19L, float(17), 25D, 26E2BD, timestamp '2015-05-04 01:02:00.000', date '2015-05-04')
  as t3(t3a, t3b, t3c, t3d, t3e, t3f, t3g, t3h, t3i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 24 to line 2, column 32. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: float(int(11)).
~~~

**s35 subquery/scalar-subquery/scalar-subquery-predicate:5** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t2 as select * from values
  ('val2a', 6S, 12, 14L, float(15), 20D, 20E2BD, timestamp '2014-04-04 01:01:00.000', date '2014-04-04'),
  ('val1b', 10S, 12, 19L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ('val1b', 8S, 16, 119L, float(17), 25D, 26E2BD, timestamp '2015-05-04 01:01:00.000', date '2015-05-04'),
  ('val1c', 12S, 16, 219L, float(17), 25D, 26E2BD, timestamp '2016-05-04 01:01:00.000', date '2016-05-04'),
  ('val1b', null, 16, 319L, float(17), 25D, 26E2BD, timestamp '2017-05-04 01:01:00.000', null),
  ('val2e', 8S, null, 419L, float(17), 25D, 26E2BD, timestamp '2014-06-04 01:01:00.000', date '2014-06-04'),
  ('val1f', 19S, null, 519L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ('val1b', 10S, 12, 19L, float(17), 25D, 26E2BD, timestamp '2014-06-04 01:01:00.000', date '2014-06-04'),
  ('val1b', 8S, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-07-04 01:01:00.000', date '2014-07-04'),
  ('val1c', 12S, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-08-04 01:01:00.000', date '2014-08-05'),
  ('val1e', 8S, null, 19L, float(17), 25D, 26E2BD, timestamp '2014-09-04 01:01:00.000', date '2014-09-04'),
  ('val1f', 19S, null, 19L, float(17), 25D, 26E2BD, timestamp '2014-10-04 01:01:00.000', date '2014-10-04'),
  ('val1b', null, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:01:00.000', null)
  as t2(t2a, t2b, t2c, t2d, t2e, t2f, t2g, t2h, t2i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 25 to line 2, column 33. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: float(int(11)).
~~~

**s35 subquery/scalar-subquery/scalar-subquery-predicate:6** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t3 as select * from values
  ('val3a', 6S, 12, 110L, float(15), 20D, 20E2BD, timestamp '2014-04-04 01:02:00.000', date '2014-04-04'),
  ('val3a', 6S, 12, 10L, float(15), 20D, 20E2BD, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ('val1b', 10S, 12, 219L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ('val1b', 10S, 12, 19L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ('val1b', 8S, 16, 319L, float(17), 25D, 26E2BD, timestamp '2014-06-04 01:02:00.000', date '2014-06-04'),
  ('val1b', 8S, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-07-04 01:02:00.000', date '2014-07-04'),
  ('val3c', 17S, 16, 519L, float(17), 25D, 26E2BD, timestamp '2014-08-04 01:02:00.000', date '2014-08-04'),
  ('val3c', 17S, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-09-04 01:02:00.000', date '2014-09-05'),
  ('val1b', null, 16, 419L, float(17), 25D, 26E2BD, timestamp '2014-10-04 01:02:00.000', null),
  ('val1b', null, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-11-04 01:02:00.000', null),
  ('val3b', 8S, null, 719L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ('val3b', 8S, null, 19L, float(17), 25D, 26E2BD, timestamp '2015-05-04 01:02:00.000', date '2015-05-04')
  as t3(t3a, t3b, t3c, t3d, t3e, t3f, t3g, t3h, t3i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 26 to line 2, column 34. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: float(int(11)).
~~~

**s35 subquery/scalar-subquery/scalar-subquery-select:1** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t2 as select * from values
  ('val2a', 6S, 12, 14L, float(15), 20D, 20E2, timestamp '2014-04-04 01:01:00.000', date '2014-04-04'),
  ('val1b', 10S, 12, 19L, float(17), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ('val1b', 8S, 16, 119L, float(17), 25D, 26E2, timestamp '2015-05-04 01:01:00.000', date '2015-05-04'),
  ('val1c', 12S, 16, 219L, float(17), 25D, 26E2, timestamp '2016-05-04 01:01:00.000', date '2016-05-04'),
  ('val1b', null, 16, 319L, float(17), 25D, 26E2, timestamp '2017-05-04 01:01:00.000', null),
  ('val2e', 8S, null, 419L, float(17), 25D, 26E2, timestamp '2014-06-04 01:01:00.000', date '2014-06-04'),
  ('val1f', 19S, null, 519L, float(17), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ('val1b', 10S, 12, 19L, float(17), 25D, 26E2, timestamp '2014-06-04 01:01:00.000', date '2014-06-04'),
  ('val1b', 8S, 16, 19L, float(17), 25D, 26E2, timestamp '2014-07-04 01:01:00.000', date '2014-07-04'),
  ('val1c', 12S, 16, 19L, float(17), 25D, 26E2, timestamp '2014-08-04 01:01:00.000', date '2014-08-05'),
  ('val1e', 8S, null, 19L, float(17), 25D, 26E2, timestamp '2014-09-04 01:01:00.000', date '2014-09-04'),
  ('val1f', 19S, null, 19L, float(17), 25D, 26E2, timestamp '2014-10-04 01:01:00.000', date '2014-10-04'),
  ('val1b', null, 16, 19L, float(17), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', null)
  as t2(t2a, t2b, t2c, t2d, t2e, t2f, t2g, t2h, t2i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 25 to line 2, column 33. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: float(int(11)).
~~~

**s35 subquery/scalar-subquery/scalar-subquery-select:2** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t3 as select * from values
  ('val3a', 6S, 12, 110L, float(15), 20D, 20E2, timestamp '2014-04-04 01:02:00.000', date '2014-04-04'),
  ('val3a', 6S, 12, 10L, float(15), 20D, 20E2, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ('val1b', 10S, 12, 219L, float(17), 25D, 26E2, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ('val1b', 10S, 12, 19L, float(17), 25D, 26E2, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ('val1b', 8S, 16, 319L, float(17), 25D, 26E2, timestamp '2014-06-04 01:02:00.000', date '2014-06-04'),
  ('val1b', 8S, 16, 19L, float(17), 25D, 26E2, timestamp '2014-07-04 01:02:00.000', date '2014-07-04'),
  ('val3c', 17S, 16, 519L, float(17), 25D, 26E2, timestamp '2014-08-04 01:02:00.000', date '2014-08-04'),
  ('val3c', 17S, 16, 19L, float(17), 25D, 26E2, timestamp '2014-09-04 01:02:00.000', date '2014-09-05'),
  ('val1b', null, 16, 419L, float(17), 25D, 26E2, timestamp '2014-10-04 01:02:00.000', null),
  ('val1b', null, 16, 19L, float(17), 25D, 26E2, timestamp '2014-11-04 01:02:00.000', null),
  ('val3b', 8S, null, 719L, float(17), 25D, 26E2, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ('val3b', 8S, null, 19L, float(17), 25D, 26E2, timestamp '2015-05-04 01:02:00.000', date '2015-05-04')
  as t3(t3a, t3b, t3c, t3d, t3e, t3f, t3g, t3h, t3i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 26 to line 2, column 34. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: float(int(11)).
~~~

#### s35 P2 簇: dialect error: EXCEPT does not support ALL qualifier. (25 条)

**s35 except-all:4** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT * FROM tab1
EXCEPT ALL
SELECT * FROM tab2
~~~
Spark 期望原文:
~~~
0
2
2
NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: EXCEPT does not support ALL qualifier.
~~~

**s35 except-all:5** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT * FROM tab1
MINUS ALL
SELECT * FROM tab2
~~~
Spark 期望原文:
~~~
0
2
2
NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: EXCEPT does not support ALL qualifier.
~~~

**s35 except-all:6** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT * FROM tab1
EXCEPT ALL
SELECT * FROM tab2 WHERE c1 IS NOT NULL
~~~
Spark 期望原文:
~~~
0
2
2
NULL
NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: EXCEPT does not support ALL qualifier.
~~~

**s35 except-all:7** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT * FROM tab1 WHERE c1 > 5
EXCEPT ALL
SELECT * FROM tab2
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: EXCEPT does not support ALL qualifier.
~~~

**s35 except-all:8** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT * FROM tab1
EXCEPT ALL
SELECT * FROM tab2 WHERE c1 > 6
~~~
Spark 期望原文:
~~~
0
1
2
2
2
2
3
NULL
NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: EXCEPT does not support ALL qualifier.
~~~

**s35 except-all:9** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT * FROM tab1
EXCEPT ALL
SELECT CAST(1 AS BIGINT)
~~~
Spark 期望原文:
~~~
0
2
2
2
2
3
NULL
NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: EXCEPT does not support ALL qualifier.
~~~

**s35 except-all:11** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT * FROM tab3
EXCEPT ALL
SELECT * FROM tab4
~~~
Spark 期望原文:
~~~
1	2
1	3
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: EXCEPT does not support ALL qualifier.
~~~

**s35 except-all:12** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT * FROM tab4
EXCEPT ALL
SELECT * FROM tab3
~~~
Spark 期望原文:
~~~
2	2
2	20
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: EXCEPT does not support ALL qualifier.
~~~

**s35 except-all:13** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT * FROM tab4
EXCEPT ALL
SELECT * FROM tab3
INTERSECT DISTINCT
SELECT * FROM tab4
~~~
Spark 期望原文:
~~~
2	2
2	20
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: EXCEPT does not support ALL qualifier.
~~~

**s35 except-all:14** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT * FROM tab4
EXCEPT ALL
SELECT * FROM tab3
EXCEPT DISTINCT
SELECT * FROM tab4
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: EXCEPT does not support ALL qualifier.
~~~

**s35 except-all:15** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT * FROM tab3
EXCEPT ALL
SELECT * FROM tab4
UNION ALL
SELECT * FROM tab3
EXCEPT DISTINCT
SELECT * FROM tab4
~~~
Spark 期望原文:
~~~
1	3
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: EXCEPT does not support ALL qualifier.
~~~

**s35 except-all:17** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT * FROM tab3
EXCEPT ALL
SELECT * FROM tab4
UNION
SELECT * FROM tab3
EXCEPT DISTINCT
SELECT * FROM tab4
~~~
Spark 期望原文:
~~~
1	3
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: EXCEPT does not support ALL qualifier.
~~~

**s35 except-all:18** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT * FROM tab3
MINUS ALL
SELECT * FROM tab4
UNION
SELECT * FROM tab3
MINUS DISTINCT
SELECT * FROM tab4
~~~
Spark 期望原文:
~~~
1	3
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: EXCEPT does not support ALL qualifier.
~~~

**s35 except-all:19** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT * FROM tab3
EXCEPT ALL
SELECT * FROM tab4
EXCEPT DISTINCT
SELECT * FROM tab3
EXCEPT DISTINCT
SELECT * FROM tab4
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: EXCEPT does not support ALL qualifier.
~~~

**s35 except-all:20** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT * 
FROM   (SELECT tab3.k, 
               tab4.v 
        FROM   tab3 
               JOIN tab4 
                 ON tab3.k = tab4.k)
EXCEPT ALL 
SELECT * 
FROM   (SELECT tab3.k, 
               tab4.v 
        FROM   tab3 
               JOIN tab4 
                 ON tab3.k = tab4.k)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: EXCEPT does not support ALL qualifier.
~~~

**s35 except-all:21** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT * 
FROM   (SELECT tab3.k, 
               tab4.v 
        FROM   tab3 
               JOIN tab4 
                 ON tab3.k = tab4.k) 
EXCEPT ALL 
SELECT * 
FROM   (SELECT tab4.v AS k, 
               tab3.k AS v 
        FROM   tab3 
               JOIN tab4 
                 ON tab3.k = tab4.k)
~~~
Spark 期望原文:
~~~
1	2
1	2
1	2
2	20
2	20
2	3
2	3
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: EXCEPT does not support ALL qualifier.
~~~

**s35 except-all:22** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT v FROM tab3 GROUP BY v
EXCEPT ALL
SELECT k FROM tab4 GROUP BY k
~~~
Spark 期望原文:
~~~
3
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: EXCEPT does not support ALL qualifier.
~~~

**s35 subquery/scalar-subquery/scalar-subquery-set-op:39** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT t0a, (SELECT sum(c) FROM
  (SELECT t1c as c
  FROM   t1
  WHERE  t1a = t0a
  EXCEPT ALL
  SELECT t2c as c
  FROM   t2
  WHERE  t2b = t0b)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	3
2	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: EXCEPT does not support ALL qualifier.
~~~

**s35 subquery/scalar-subquery/scalar-subquery-set-op:40** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT * FROM t0 WHERE t0a <
(SELECT sum(c) FROM
  (SELECT t1c as c
  FROM   t1
  WHERE  t1a = t0a
  EXCEPT ALL
  SELECT t2c as c
  FROM   t2
  WHERE  t2b = t0b)
)
~~~
Spark 期望原文:
~~~
1	1
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: EXCEPT does not support ALL qualifier.
~~~

**s35 subquery/scalar-subquery/scalar-subquery-set-op:41** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT t0a, (SELECT sum(c) FROM
  (SELECT t1c as c
  FROM   t1
  WHERE  t1a = t0a
  EXCEPT ALL
  SELECT t2c as c
  FROM   t2
  WHERE  t2a = t0a)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	3
2	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: EXCEPT does not support ALL qualifier.
~~~

**s35 subquery/scalar-subquery/scalar-subquery-set-op:42** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT t0a, (SELECT sum(c) FROM
  (SELECT t1c as c
  FROM   t1
  WHERE  t1a > t0a
  EXCEPT ALL
  SELECT t2c as c
  FROM   t2
  WHERE  t2b <= t0b)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	NULL
2	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: EXCEPT does not support ALL qualifier.
~~~

**s35 subquery/scalar-subquery/scalar-subquery-set-op:43** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT t0a, (SELECT sum(t1c) FROM
  (SELECT t1c
  FROM   t1
  WHERE  t1a = t0a
  EXCEPT ALL
  SELECT t2c
  FROM   t2
  WHERE  t2b = t0b)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	3
2	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: EXCEPT does not support ALL qualifier.
~~~

**s35 subquery/scalar-subquery/scalar-subquery-set-op:44** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT t0a, (SELECT sum(t1a + 3 * t1b + 5 * t1c) FROM
  (SELECT t1c as t1a, t1a as t1b, t0a as t1c
  FROM   t1
  WHERE  t1a = t0a
  EXCEPT ALL
  SELECT t0a as t2b, t2c as t1a, t0b as t2c
  FROM   t2
  WHERE  t2b = t0b)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	11
2	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: EXCEPT does not support ALL qualifier.
~~~

**s35 subquery/scalar-subquery/scalar-subquery-set-op:45** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT t0a, (SELECT count(t1c) FROM
  (SELECT t1c
  FROM   t1
  WHERE  t1a = t0a
  EXCEPT ALL
  SELECT t2c
  FROM   t2
  WHERE  t2b = t0b)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	1
2	0
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: EXCEPT does not support ALL qualifier.
~~~

**s35 subquery/scalar-subquery/scalar-subquery-set-op:46** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT t0a, (SELECT sum(d) FROM
  (SELECT t1a - t0a as d
  FROM   t1
  EXCEPT ALL
  SELECT t2a - t0a as d
  FROM   t2)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	NULL
2	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: EXCEPT does not support ALL qualifier.
~~~

#### s35 P2 簇: dialect error: INTERSECT does not support ALL qualifier. (21 条)

**s35 intersect-all:2** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT * FROM tab1
INTERSECT ALL
SELECT * FROM tab2
~~~
Spark 期望原文:
~~~
1	2
1	2
2	3
NULL	NULL
NULL	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: INTERSECT does not support ALL qualifier.
~~~

**s35 intersect-all:3** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT * FROM tab1
INTERSECT ALL
SELECT * FROM tab1 WHERE k = 1
~~~
Spark 期望原文:
~~~
1	2
1	2
1	3
1	3
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: INTERSECT does not support ALL qualifier.
~~~

**s35 intersect-all:4** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT * FROM tab1 WHERE k > 2
INTERSECT ALL
SELECT * FROM tab2
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: INTERSECT does not support ALL qualifier.
~~~

**s35 intersect-all:5** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT * FROM tab1
INTERSECT ALL
SELECT * FROM tab2 WHERE k > 3
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: INTERSECT does not support ALL qualifier.
~~~

**s35 intersect-all:6** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT * FROM tab1
INTERSECT ALL
SELECT CAST(1 AS BIGINT), CAST(2 AS BIGINT)
~~~
Spark 期望原文:
~~~
1	2
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: INTERSECT does not support ALL qualifier.
~~~

**s35 intersect-all:9** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT * FROM tab2
INTERSECT ALL
SELECT * FROM tab1
INTERSECT ALL
SELECT * FROM tab2
~~~
Spark 期望原文:
~~~
1	2
1	2
2	3
NULL	NULL
NULL	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: INTERSECT does not support ALL qualifier.
~~~

**s35 intersect-all:10** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT * FROM tab1
EXCEPT
SELECT * FROM tab2
UNION ALL
SELECT * FROM tab1
INTERSECT ALL
SELECT * FROM tab2
~~~
Spark 期望原文:
~~~
1	2
1	2
1	3
2	3
NULL	NULL
NULL	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: INTERSECT does not support ALL qualifier.
~~~

**s35 intersect-all:11** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT * FROM tab1
EXCEPT
SELECT * FROM tab2
EXCEPT
SELECT * FROM tab1
INTERSECT ALL
SELECT * FROM tab2
~~~
Spark 期望原文:
~~~
1	3
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: INTERSECT does not support ALL qualifier.
~~~

**s35 intersect-all:12** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
(
  (
    (
      SELECT * FROM tab1
      EXCEPT
      SELECT * FROM tab2
    )
    EXCEPT
    SELECT * FROM tab1
  )
  INTERSECT ALL
  SELECT * FROM tab2
)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: INTERSECT does not support ALL qualifier.
~~~

**s35 intersect-all:13** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT * 
FROM   (SELECT tab1.k, 
               tab2.v 
        FROM   tab1 
               JOIN tab2 
                 ON tab1.k = tab2.k)
INTERSECT ALL 
SELECT * 
FROM   (SELECT tab1.k, 
               tab2.v 
        FROM   tab1 
               JOIN tab2 
                 ON tab1.k = tab2.k)
~~~
Spark 期望原文:
~~~
1	2
1	2
1	2
1	2
1	2
1	2
1	2
1	2
2	3
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: INTERSECT does not support ALL qualifier.
~~~

**s35 intersect-all:14** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT * 
FROM   (SELECT tab1.k, 
               tab2.v 
        FROM   tab1 
               JOIN tab2 
                 ON tab1.k = tab2.k) 
INTERSECT ALL 
SELECT * 
FROM   (SELECT tab2.v AS k, 
               tab1.k AS v 
        FROM   tab1 
               JOIN tab2 
                 ON tab1.k = tab2.k)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: INTERSECT does not support ALL qualifier.
~~~

**s35 intersect-all:15** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT v FROM tab1 GROUP BY v
INTERSECT ALL
SELECT k FROM tab2 GROUP BY k
~~~
Spark 期望原文:
~~~
2
3
NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: INTERSECT does not support ALL qualifier.
~~~

**s35 intersect-all:17** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT * FROM tab1
EXCEPT
SELECT * FROM tab2
UNION ALL
SELECT * FROM tab1
INTERSECT ALL
SELECT * FROM tab2
~~~
Spark 期望原文:
~~~
1	2
1	2
2	3
NULL	NULL
NULL	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: INTERSECT does not support ALL qualifier.
~~~

**s35 subquery/scalar-subquery/scalar-subquery-set-op:21** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT t0a, (SELECT sum(c) FROM
  (SELECT t1c as c
  FROM   t1
  WHERE  t1a = t0a
  INTERSECT ALL
  SELECT t2c as c
  FROM   t2
  WHERE  t2b = t0b)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	NULL
2	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: INTERSECT does not support ALL qualifier.
~~~

**s35 subquery/scalar-subquery/scalar-subquery-set-op:22** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT * FROM t0 WHERE t0a <
(SELECT sum(c) FROM
  (SELECT t1c as c
  FROM   t1
  WHERE  t1a = t0a
  INTERSECT ALL
  SELECT t2c as c
  FROM   t2
  WHERE  t2b = t0b)
)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: INTERSECT does not support ALL qualifier.
~~~

**s35 subquery/scalar-subquery/scalar-subquery-set-op:23** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT t0a, (SELECT sum(c) FROM
  (SELECT t1c as c
  FROM   t1
  WHERE  t1a = t0a
  INTERSECT ALL
  SELECT t2c as c
  FROM   t2
  WHERE  t2a = t0a)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	NULL
2	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: INTERSECT does not support ALL qualifier.
~~~

**s35 subquery/scalar-subquery/scalar-subquery-set-op:24** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT t0a, (SELECT sum(c) FROM
  (SELECT t1c as c
  FROM   t1
  WHERE  t1a > t0a
  INTERSECT ALL
  SELECT t2c as c
  FROM   t2
  WHERE  t2b <= t0b)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	NULL
2	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: INTERSECT does not support ALL qualifier.
~~~

**s35 subquery/scalar-subquery/scalar-subquery-set-op:25** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT t0a, (SELECT sum(t1c) FROM
  (SELECT t1c
  FROM   t1
  WHERE  t1a = t0a
  INTERSECT ALL
  SELECT t2c
  FROM   t2
  WHERE  t2b = t0b)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	NULL
2	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: INTERSECT does not support ALL qualifier.
~~~

**s35 subquery/scalar-subquery/scalar-subquery-set-op:26** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT t0a, (SELECT sum(t1a + 3 * t1b + 5 * t1c) FROM
  (SELECT t1c as t1a, t1a as t1b, t0a as t1c
  FROM   t1
  WHERE  t1a = t0a
  INTERSECT ALL
  SELECT t0a as t2b, t2c as t1a, t0b as t2c
  FROM   t2
  WHERE  t2b = t0b)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	NULL
2	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: INTERSECT does not support ALL qualifier.
~~~

**s35 subquery/scalar-subquery/scalar-subquery-set-op:27** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT t0a, (SELECT count(t1c) FROM
  (SELECT t1c
  FROM   t1
  WHERE  t1a = t0a
  INTERSECT ALL
  SELECT t2c
  FROM   t2
  WHERE  t2b = t0b)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	0
2	0
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: INTERSECT does not support ALL qualifier.
~~~

**s35 subquery/scalar-subquery/scalar-subquery-set-op:28** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT t0a, (SELECT sum(d) FROM
  (SELECT t1a - t0a as d
  FROM   t1
  INTERSECT ALL
  SELECT t2a - t0a as d
  FROM   t2)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	0
2	-1
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: INTERSECT does not support ALL qualifier.
~~~

#### s35 P2 簇: dialect error: [AMBIGUOUS_ALIAS_IN_NESTED_CTE] Name ? is ambiguous in nested CTE. Please set ? to ? so that name de (16 条)

**s35 cte-legacy:4** — 建议归类: P2 缺陷（歧义列/别名解析）
语句:
~~~sql
WITH
  t AS (SELECT 1),
  t2 AS (
    WITH t AS (SELECT 2)
    SELECT * FROM t
  )
SELECT * FROM t2
~~~
Spark 期望原文:
~~~
1
~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 4, column 9 to line 4, column 23. Detail message: [AMBIGUOUS_ALIAS_IN_NESTED_CTE] Name `t` is ambiguous in nested CTE. Please set "spark.sql.legacy.ctePrecedencePolicy" to "CORRECTED" so that name defined in inner CTE takes precedence. If set it to "LEGACY", outer CTE definitions will take precedence. See 'https://spark.apache.org/docs/3.5.2/sql-migration-guide.ht
~~~

**s35 cte-legacy:6** — 建议归类: P2 缺陷（歧义列/别名解析）
语句:
~~~sql
WITH
  t AS (SELECT 1),
  t2 AS (
    WITH t AS (SELECT 2),
    t2 AS (
      WITH t AS (SELECT 3)
      SELECT * FROM t
    )
    SELECT * FROM t2
  )
SELECT * FROM t2
~~~
Spark 期望原文:
~~~
2
~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 4, column 9 to line 4, column 23. Detail message: [AMBIGUOUS_ALIAS_IN_NESTED_CTE] Name `t` is ambiguous in nested CTE. Please set "spark.sql.legacy.ctePrecedencePolicy" to "CORRECTED" so that name defined in inner CTE takes precedence. If set it to "LEGACY", outer CTE definitions will take precedence. See 'https://spark.apache.org/docs/3.5.2/sql-migration-guide.ht
~~~

**s35 cte-legacy:10** — 建议归类: P2 缺陷（歧义列/别名解析）
语句:
~~~sql
WITH t AS (SELECT 1)
SELECT (
  WITH t AS (SELECT 2)
  SELECT * FROM t
)
~~~
Spark 期望原文:
~~~
1
~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 3, column 7 to line 3, column 21. Detail message: [AMBIGUOUS_ALIAS_IN_NESTED_CTE] Name `t` is ambiguous in nested CTE. Please set "spark.sql.legacy.ctePrecedencePolicy" to "CORRECTED" so that name defined in inner CTE takes precedence. If set it to "LEGACY", outer CTE definitions will take precedence. See 'https://spark.apache.org/docs/3.5.2/sql-migration-guide.ht
~~~

**s35 cte-legacy:11** — 建议归类: P2 缺陷（歧义列/别名解析）
语句:
~~~sql
WITH t AS (SELECT 1)
SELECT (
  SELECT (
    WITH t AS (SELECT 2)
    SELECT * FROM t
  )
)
~~~
Spark 期望原文:
~~~
1
~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 4, column 9 to line 4, column 23. Detail message: [AMBIGUOUS_ALIAS_IN_NESTED_CTE] Name `t` is ambiguous in nested CTE. Please set "spark.sql.legacy.ctePrecedencePolicy" to "CORRECTED" so that name defined in inner CTE takes precedence. If set it to "LEGACY", outer CTE definitions will take precedence. See 'https://spark.apache.org/docs/3.5.2/sql-migration-guide.ht
~~~

**s35 cte-legacy:12** — 建议归类: P2 缺陷（歧义列/别名解析）
语句:
~~~sql
WITH t AS (SELECT 1)
SELECT (
  WITH t AS (SELECT 2)
  SELECT (
    WITH t AS (SELECT 3)
    SELECT * FROM t
  )
)
~~~
Spark 期望原文:
~~~
1
~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 3, column 7 to line 3, column 21. Detail message: [AMBIGUOUS_ALIAS_IN_NESTED_CTE] Name `t` is ambiguous in nested CTE. Please set "spark.sql.legacy.ctePrecedencePolicy" to "CORRECTED" so that name defined in inner CTE takes precedence. If set it to "LEGACY", outer CTE definitions will take precedence. See 'https://spark.apache.org/docs/3.5.2/sql-migration-guide.ht
~~~

**s35 cte-legacy:13** — 建议归类: P2 缺陷（歧义列/别名解析）
语句:
~~~sql
WITH t(c) AS (SELECT 1)
SELECT * FROM t
WHERE c IN (
  WITH t(c) AS (SELECT 2)
  SELECT * FROM t
)
~~~
Spark 期望原文:
~~~
1
~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 4, column 7 to line 4, column 24. Detail message: [AMBIGUOUS_ALIAS_IN_NESTED_CTE] Name `t` is ambiguous in nested CTE. Please set "spark.sql.legacy.ctePrecedencePolicy" to "CORRECTED" so that name defined in inner CTE takes precedence. If set it to "LEGACY", outer CTE definitions will take precedence. See 'https://spark.apache.org/docs/3.5.2/sql-migration-guide.ht
~~~

**s35 cte-legacy:15** — 建议归类: P2 缺陷（歧义列/别名解析）
语句:
~~~sql
WITH
  abc AS (SELECT 1),
  t AS (
    WITH aBc AS (SELECT 2)
    SELECT * FROM aBC
  )
SELECT * FROM t
~~~
Spark 期望原文:
~~~
1
~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 4, column 9 to line 4, column 25. Detail message: [AMBIGUOUS_ALIAS_IN_NESTED_CTE] Name `aBc` is ambiguous in nested CTE. Please set "spark.sql.legacy.ctePrecedencePolicy" to "CORRECTED" so that name defined in inner CTE takes precedence. If set it to "LEGACY", outer CTE definitions will take precedence. See 'https://spark.apache.org/docs/3.5.2/sql-migration-guide.
~~~

**s35 cte-legacy:16** — 建议归类: P2 缺陷（歧义列/别名解析）
语句:
~~~sql
WITH abc AS (SELECT 1)
SELECT (
  WITH aBc AS (SELECT 2)
  SELECT * FROM aBC
)
~~~
Spark 期望原文:
~~~
1
~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 3, column 7 to line 3, column 23. Detail message: [AMBIGUOUS_ALIAS_IN_NESTED_CTE] Name `aBc` is ambiguous in nested CTE. Please set "spark.sql.legacy.ctePrecedencePolicy" to "CORRECTED" so that name defined in inner CTE takes precedence. If set it to "LEGACY", outer CTE definitions will take precedence. See 'https://spark.apache.org/docs/3.5.2/sql-migration-guide.
~~~

**s35 cte-nonlegacy:4** — 建议归类: P2 缺陷（歧义列/别名解析）
语句:
~~~sql
WITH
  t AS (SELECT 1),
  t2 AS (
    WITH t AS (SELECT 2)
    SELECT * FROM t
  )
SELECT * FROM t2
~~~
Spark 期望原文:
~~~
2
~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 4, column 9 to line 4, column 23. Detail message: [AMBIGUOUS_ALIAS_IN_NESTED_CTE] Name `t` is ambiguous in nested CTE. Please set "spark.sql.legacy.ctePrecedencePolicy" to "CORRECTED" so that name defined in inner CTE takes precedence. If set it to "LEGACY", outer CTE definitions will take precedence. See 'https://spark.apache.org/docs/3.5.2/sql-migration-guide.ht
~~~

**s35 cte-nonlegacy:6** — 建议归类: P2 缺陷（歧义列/别名解析）
语句:
~~~sql
WITH
  t AS (SELECT 1),
  t2 AS (
    WITH t AS (SELECT 2),
    t2 AS (
      WITH t AS (SELECT 3)
      SELECT * FROM t
    )
    SELECT * FROM t2
  )
SELECT * FROM t2
~~~
Spark 期望原文:
~~~
3
~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 4, column 9 to line 4, column 23. Detail message: [AMBIGUOUS_ALIAS_IN_NESTED_CTE] Name `t` is ambiguous in nested CTE. Please set "spark.sql.legacy.ctePrecedencePolicy" to "CORRECTED" so that name defined in inner CTE takes precedence. If set it to "LEGACY", outer CTE definitions will take precedence. See 'https://spark.apache.org/docs/3.5.2/sql-migration-guide.ht
~~~

**s35 cte-nonlegacy:10** — 建议归类: P2 缺陷（歧义列/别名解析）
语句:
~~~sql
WITH t AS (SELECT 1)
SELECT (
  WITH t AS (SELECT 2)
  SELECT * FROM t
)
~~~
Spark 期望原文:
~~~
2
~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 3, column 7 to line 3, column 21. Detail message: [AMBIGUOUS_ALIAS_IN_NESTED_CTE] Name `t` is ambiguous in nested CTE. Please set "spark.sql.legacy.ctePrecedencePolicy" to "CORRECTED" so that name defined in inner CTE takes precedence. If set it to "LEGACY", outer CTE definitions will take precedence. See 'https://spark.apache.org/docs/3.5.2/sql-migration-guide.ht
~~~

**s35 cte-nonlegacy:11** — 建议归类: P2 缺陷（歧义列/别名解析）
语句:
~~~sql
WITH t AS (SELECT 1)
SELECT (
  SELECT (
    WITH t AS (SELECT 2)
    SELECT * FROM t
  )
)
~~~
Spark 期望原文:
~~~
2
~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 4, column 9 to line 4, column 23. Detail message: [AMBIGUOUS_ALIAS_IN_NESTED_CTE] Name `t` is ambiguous in nested CTE. Please set "spark.sql.legacy.ctePrecedencePolicy" to "CORRECTED" so that name defined in inner CTE takes precedence. If set it to "LEGACY", outer CTE definitions will take precedence. See 'https://spark.apache.org/docs/3.5.2/sql-migration-guide.ht
~~~

**s35 cte-nonlegacy:12** — 建议归类: P2 缺陷（歧义列/别名解析）
语句:
~~~sql
WITH t AS (SELECT 1)
SELECT (
  WITH t AS (SELECT 2)
  SELECT (
    WITH t AS (SELECT 3)
    SELECT * FROM t
  )
)
~~~
Spark 期望原文:
~~~
3
~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 3, column 7 to line 3, column 21. Detail message: [AMBIGUOUS_ALIAS_IN_NESTED_CTE] Name `t` is ambiguous in nested CTE. Please set "spark.sql.legacy.ctePrecedencePolicy" to "CORRECTED" so that name defined in inner CTE takes precedence. If set it to "LEGACY", outer CTE definitions will take precedence. See 'https://spark.apache.org/docs/3.5.2/sql-migration-guide.ht
~~~

**s35 cte-nonlegacy:13** — 建议归类: P2 缺陷（歧义列/别名解析）
语句:
~~~sql
WITH t(c) AS (SELECT 1)
SELECT * FROM t
WHERE c IN (
  WITH t(c) AS (SELECT 2)
  SELECT * FROM t
)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 4, column 7 to line 4, column 24. Detail message: [AMBIGUOUS_ALIAS_IN_NESTED_CTE] Name `t` is ambiguous in nested CTE. Please set "spark.sql.legacy.ctePrecedencePolicy" to "CORRECTED" so that name defined in inner CTE takes precedence. If set it to "LEGACY", outer CTE definitions will take precedence. See 'https://spark.apache.org/docs/3.5.2/sql-migration-guide.ht
~~~

**s35 cte-nonlegacy:15** — 建议归类: P2 缺陷（歧义列/别名解析）
语句:
~~~sql
WITH
  abc AS (SELECT 1),
  t AS (
    WITH aBc AS (SELECT 2)
    SELECT * FROM aBC
  )
SELECT * FROM t
~~~
Spark 期望原文:
~~~
2
~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 4, column 9 to line 4, column 25. Detail message: [AMBIGUOUS_ALIAS_IN_NESTED_CTE] Name `aBc` is ambiguous in nested CTE. Please set "spark.sql.legacy.ctePrecedencePolicy" to "CORRECTED" so that name defined in inner CTE takes precedence. If set it to "LEGACY", outer CTE definitions will take precedence. See 'https://spark.apache.org/docs/3.5.2/sql-migration-guide.
~~~

**s35 cte-nonlegacy:16** — 建议归类: P2 缺陷（歧义列/别名解析）
语句:
~~~sql
WITH abc AS (SELECT 1)
SELECT (
  WITH aBc AS (SELECT 2)
  SELECT * FROM aBC
)
~~~
Spark 期望原文:
~~~
2
~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 3, column 7 to line 3, column 23. Detail message: [AMBIGUOUS_ALIAS_IN_NESTED_CTE] Name `aBc` is ambiguous in nested CTE. Please set "spark.sql.legacy.ctePrecedencePolicy" to "CORRECTED" so that name defined in inner CTE takes precedence. If set it to "LEGACY", outer CTE definitions will take precedence. See 'https://spark.apache.org/docs/3.5.2/sql-migration-guide.
~~~

#### s35 P2 簇: dialect error: No matching function with signature: float(decimal(N, N)).. (13 条)

**s35 subquery/in-subquery/in-group-by:0** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t1 as select * from values
  ("t1a", 6S, 8, 10L, float(15.0), 20D, 20E2BD, timestamp '2014-04-04 01:00:00.000', date '2014-04-04'),
  ("t1b", 8S, 16, 19L, float(17.0), 25D, 26E2BD, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("t1a", 16S, 12, 21L, float(15.0), 20D, 20E2BD, timestamp '2014-06-04 01:02:00.001', date '2014-06-04'),
  ("t1a", 16S, 12, 10L, float(15.0), 20D, 20E2BD, timestamp '2014-07-04 01:01:00.000', date '2014-07-04'),
  ("t1c", 8S, 16, 19L, float(17.0), 25D, 26E2BD, timestamp '2014-05-04 01:02:00.001', date '2014-05-05'),
  ("t1d", null, 16, 22L, float(17.0), 25D, 26E2BD, timestamp '2014-06-04 01:01:00.000', null),
  ("t1d", null, 16, 19L, float(17.0), 25D, 26E2BD, timestamp '2014-07-04 01:02:00.001', null),
  ("t1e", 10S, null, 25L, float(17.0), 25D, 26E2BD, timestamp '2014-08-04 01:01:00.000', date '2014-08-04'),
  ("t1e", 10S, null, 19L, float(17.0), 25D, 26E2BD, timestamp '2014-09-04 01:02:00.001', date '2014-09-04'),
  ("t1d", 10S, null, 12L, float(17.0), 25D, 26E2BD, timestamp '2015-05-04 01:01:00.000', date '2015-05-04'),
  ("t1a", 6S, 8, 10L, float(15.0), 20D, 20E2BD, timestamp '2014-04-04 01:02:00.001', date '2014-04-04'),
  ("t1e", 10S, null, 19L, float(17.0), 25D, 26E2BD, timestamp '2014-05-04 01:01:00.000', date '2014-05-04')
  as t1(t1a, t1b, t1c, t1d, t1e, t1f, t1g, t1h, t1i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 22 to line 2, column 32. Detail message: No matching function with signature: float(decimal(3, 1))..
~~~

**s35 subquery/in-subquery/in-having:0** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t1 as select * from values
  ("val1a", 6S, 8, 10L, float(15.0), 20D, 20E2, timestamp '2014-04-04 01:00:00.000', date '2014-04-04'),
  ("val1b", 8S, 16, 19L, float(17.0), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("val1a", 16S, 12, 21L, float(15.0), 20D, 20E2, timestamp '2014-06-04 01:02:00.001', date '2014-06-04'),
  ("val1a", 16S, 12, 10L, float(15.0), 20D, 20E2, timestamp '2014-07-04 01:01:00.000', date '2014-07-04'),
  ("val1c", 8S, 16, 19L, float(17.0), 25D, 26E2, timestamp '2014-05-04 01:02:00.001', date '2014-05-05'),
  ("val1d", null, 16, 22L, float(17.0), 25D, 26E2, timestamp '2014-06-04 01:01:00.000', null),
  ("val1d", null, 16, 19L, float(17.0), 25D, 26E2, timestamp '2014-07-04 01:02:00.001', null),
  ("val1e", 10S, null, 25L, float(17.0), 25D, 26E2, timestamp '2014-08-04 01:01:00.000', date '2014-08-04'),
  ("val1e", 10S, null, 19L, float(17.0), 25D, 26E2, timestamp '2014-09-04 01:02:00.001', date '2014-09-04'),
  ("val1d", 10S, null, 12L, float(17.0), 25D, 26E2, timestamp '2015-05-04 01:01:00.000', date '2015-05-04'),
  ("val1a", 6S, 8, 10L, float(15.0), 20D, 20E2, timestamp '2014-04-04 01:02:00.001', date '2014-04-04'),
  ("val1e", 10S, null, 19L, float(17.0), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', date '2014-05-04')
  as t1(t1a, t1b, t1c, t1d, t1e, t1f, t1g, t1h, t1i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 24 to line 2, column 34. Detail message: No matching function with signature: float(decimal(3, 1))..
~~~

**s35 subquery/in-subquery/in-joins:0** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t1 as select * from values
  ("val1a", 6S, 8, 10L, float(15.0), 20D, 20E2, timestamp '2014-04-04 01:00:00.000', date '2014-04-04'),
  ("val1b", 8S, 16, 19L, float(17.0), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("val1a", 16S, 12, 21L, float(15.0), 20D, 20E2, timestamp '2014-06-04 01:02:00.001', date '2014-06-04'),
  ("val1a", 16S, 12, 10L, float(15.0), 20D, 20E2, timestamp '2014-07-04 01:01:00.000', date '2014-07-04'),
  ("val1c", 8S, 16, 19L, float(17.0), 25D, 26E2, timestamp '2014-05-04 01:02:00.001', date '2014-05-05'),
  ("val1d", null, 16, 22L, float(17.0), 25D, 26E2, timestamp '2014-06-04 01:01:00.000', null),
  ("val1d", null, 16, 19L, float(17.0), 25D, 26E2, timestamp '2014-07-04 01:02:00.001', null),
  ("val1e", 10S, null, 25L, float(17.0), 25D, 26E2, timestamp '2014-08-04 01:01:00.000', date '2014-08-04'),
  ("val1e", 10S, null, 19L, float(17.0), 25D, 26E2, timestamp '2014-09-04 01:02:00.001', date '2014-09-04'),
  ("val1d", 10S, null, 12L, float(17.0), 25D, 26E2, timestamp '2015-05-04 01:01:00.000', date '2015-05-04'),
  ("val1a", 6S, 8, 10L, float(15.0), 20D, 20E2, timestamp '2014-04-04 01:02:00.001', date '2014-04-04'),
  ("val1e", 10S, null, 19L, float(17.0), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', date '2014-05-04')
  as t1(t1a, t1b, t1c, t1d, t1e, t1f, t1g, t1h, t1i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 24 to line 2, column 34. Detail message: No matching function with signature: float(decimal(3, 1))..
~~~

**s35 subquery/in-subquery/in-limit:0** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t1 as select * from values
  ("val1a", 6S, 8, 10L, float(15.0), 20D, 20E2BD, timestamp '2014-04-04 01:00:00.000', date '2014-04-04'),
  ("val1b", 8S, 16, 19L, float(17.0), 25D, 26E2BD, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("val1a", 16S, 12, 21L, float(15.0), 20D, 20E2BD, timestamp '2014-06-04 01:02:00.001', date '2014-06-04'),
  ("val1a", 16S, 12, 10L, float(15.0), 20D, 20E2BD, timestamp '2014-07-04 01:01:00.000', date '2014-07-04'),
  ("val1c", 8S, 16, 19L, float(17.0), 25D, 26E2BD, timestamp '2014-05-04 01:02:00.001', date '2014-05-05'),
  ("val1d", null, 16, 22L, float(17.0), 25D, 26E2BD, timestamp '2014-06-04 01:01:00.000', null),
  ("val1d", null, 16, 19L, float(17.0), 25D, 26E2BD, timestamp '2014-07-04 01:02:00.001', null),
  ("val1e", 10S, null, 25L, float(17.0), 25D, 26E2BD, timestamp '2014-08-04 01:01:00.000', date '2014-08-04'),
  ("val1e", 10S, null, 19L, float(17.0), 25D, 26E2BD, timestamp '2014-09-04 01:02:00.001', date '2014-09-04'),
  ("val1d", 10S, null, 12L, float(17.0), 25D, 26E2BD, timestamp '2015-05-04 01:01:00.000', date '2015-05-04'),
  ("val1a", 6S, 8, 10L, float(15.0), 20D, 20E2BD, timestamp '2014-04-04 01:02:00.001', date '2014-04-04'),
  ("val1e", 10S, null, 19L, float(17.0), 25D, 26E2BD, timestamp '2014-05-04 01:01:00.000', date '2014-05-04')
  as t1(t1a, t1b, t1c, t1d, t1e, t1f, t1g, t1h, t1i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 24 to line 2, column 34. Detail message: No matching function with signature: float(decimal(3, 1))..
~~~

**s35 subquery/in-subquery/in-multiple-columns:0** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t1 as select * from values
  ("val1a", 6S, 8, 10L, float(15.0), 20D, 20E2, timestamp '2014-04-04 01:00:00.000', date '2014-04-04'),
  ("val1b", 8S, 16, 19L, float(17.0), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("val1a", 16S, 12, 21L, float(15.0), 20D, 20E2, timestamp '2014-06-04 01:02:00.001', date '2014-06-04'),
  ("val1a", 16S, 12, 10L, float(15.0), 20D, 20E2, timestamp '2014-07-04 01:01:00.000', date '2014-07-04'),
  ("val1c", 8S, 16, 19L, float(17.0), 25D, 26E2, timestamp '2014-05-04 01:02:00.001', date '2014-05-05'),
  ("val1d", null, 16, 22L, float(17.0), 25D, 26E2, timestamp '2014-06-04 01:01:00.000', null),
  ("val1d", null, 16, 19L, float(17.0), 25D, 26E2, timestamp '2014-07-04 01:02:00.001', null),
  ("val1e", 10S, null, 25L, float(17.0), 25D, 26E2, timestamp '2014-08-04 01:01:00.000', date '2014-08-04'),
  ("val1e", 10S, null, 19L, float(17.0), 25D, 26E2, timestamp '2014-09-04 01:02:00.001', date '2014-09-04'),
  ("val1d", 10S, null, 12L, float(17.0), 25D, 26E2, timestamp '2015-05-04 01:01:00.000', date '2015-05-04'),
  ("val1a", 6S, 8, 10L, float(15.0), 20D, 20E2, timestamp '2014-04-04 01:02:00.001', date '2014-04-04'),
  ("val1e", 10S, null, 19L, float(17.0), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', date '2014-05-04')
  as t1(t1a, t1b, t1c, t1d, t1e, t1f, t1g, t1h, t1i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 24 to line 2, column 34. Detail message: No matching function with signature: float(decimal(3, 1))..
~~~

**s35 subquery/in-subquery/in-order-by:0** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t1 as select * from values
  ("val1a", 6S, 8, 10L, float(15.0), 20D, 20E2BD, timestamp '2014-04-04 01:00:00.000', date '2014-04-04'),
  ("val1b", 8S, 16, 19L, float(17.0), 25D, 26E2BD, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("val1a", 16S, 12, 21L, float(15.0), 20D, 20E2BD, timestamp '2014-06-04 01:02:00.001', date '2014-06-04'),
  ("val1a", 16S, 12, 10L, float(15.0), 20D, 20E2BD, timestamp '2014-07-04 01:01:00.000', date '2014-07-04'),
  ("val1c", 8S, 16, 19L, float(17.0), 25D, 26E2BD, timestamp '2014-05-04 01:02:00.001', date '2014-05-05'),
  ("val1d", null, 16, 22L, float(17.0), 25D, 26E2BD, timestamp '2014-06-04 01:01:00.000', null),
  ("val1d", null, 16, 19L, float(17.0), 25D, 26E2BD, timestamp '2014-07-04 01:02:00.001', null),
  ("val1e", 10S, null, 25L, float(17.0), 25D, 26E2BD, timestamp '2014-08-04 01:01:00.000', date '2014-08-04'),
  ("val1e", 10S, null, 19L, float(17.0), 25D, 26E2BD, timestamp '2014-09-04 01:02:00.001', date '2014-09-04'),
  ("val1d", 10S, null, 12L, float(17.0), 25D, 26E2BD, timestamp '2015-05-04 01:01:00.000', date '2015-05-04'),
  ("val1a", 6S, 8, 10L, float(15.0), 20D, 20E2BD, timestamp '2014-04-04 01:02:00.001', date '2014-04-04'),
  ("val1e", 10S, null, 19L, float(17.0), 25D, 26E2BD, timestamp '2014-05-04 01:01:00.000', date '2014-05-04')
  as t1(t1a, t1b, t1c, t1d, t1e, t1f, t1g, t1h, t1i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 24 to line 2, column 34. Detail message: No matching function with signature: float(decimal(3, 1))..
~~~

**s35 subquery/in-subquery/in-set-operations:0** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t1 as select * from values
  ("val1a", 6S, 8, 10L, float(15.0), 20D, 20E2BD, timestamp '2014-04-04 01:00:00.000', date '2014-04-04'),
  ("val1b", 8S, 16, 19L, float(17.0), 25D, 26E2BD, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("val1a", 16S, 12, 21L, float(15.0), 20D, 20E2BD, timestamp '2014-06-04 01:02:00.001', date '2014-06-04'),
  ("val1a", 16S, 12, 10L, float(15.0), 20D, 20E2BD, timestamp '2014-07-04 01:01:00.000', date '2014-07-04'),
  ("val1c", 8S, 16, 19L, float(17.0), 25D, 26E2BD, timestamp '2014-05-04 01:02:00.001', date '2014-05-05'),
  ("val1d", null, 16, 22L, float(17.0), 25D, 26E2BD, timestamp '2014-06-04 01:01:00.000', null),
  ("val1d", null, 16, 19L, float(17.0), 25D, 26E2BD, timestamp '2014-07-04 01:02:00.001', null),
  ("val1e", 10S, null, 25L, float(17.0), 25D, 26E2BD, timestamp '2014-08-04 01:01:00.000', date '2014-08-04'),
  ("val1e", 10S, null, 19L, float(17.0), 25D, 26E2BD, timestamp '2014-09-04 01:02:00.001', date '2014-09-04'),
  ("val1d", 10S, null, 12L, float(17.0), 25D, 26E2BD, timestamp '2015-05-04 01:01:00.000', date '2015-05-04'),
  ("val1a", 6S, 8, 10L, float(15.0), 20D, 20E2BD, timestamp '2014-04-04 01:02:00.001', date '2014-04-04'),
  ("val1e", 10S, null, 19L, float(17.0), 25D, 26E2BD, timestamp '2014-05-04 01:01:00.000', date '2014-05-04')
  as t1(t1a, t1b, t1c, t1d, t1e, t1f, t1g, t1h, t1i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 24 to line 2, column 34. Detail message: No matching function with signature: float(decimal(3, 1))..
~~~

**s35 subquery/in-subquery/in-with-cte:0** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t1 as select * from values
  ("val1a", 6S, 8, 10L, float(15.0), 20D, 20E2, timestamp '2014-04-04 01:00:00.000', date '2014-04-04'),
  ("val1b", 8S, 16, 19L, float(17.0), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("val1a", 16S, 12, 21L, float(15.0), 20D, 20E2, timestamp '2014-06-04 01:02:00.001', date '2014-06-04'),
  ("val1a", 16S, 12, 10L, float(15.0), 20D, 20E2, timestamp '2014-07-04 01:01:00.000', date '2014-07-04'),
  ("val1c", 8S, 16, 19L, float(17.0), 25D, 26E2, timestamp '2014-05-04 01:02:00.001', date '2014-05-05'),
  ("val1d", null, 16, 22L, float(17.0), 25D, 26E2, timestamp '2014-06-04 01:01:00.000', null),
  ("val1d", null, 16, 19L, float(17.0), 25D, 26E2, timestamp '2014-07-04 01:02:00.001', null),
  ("val1e", 10S, null, 25L, float(17.0), 25D, 26E2, timestamp '2014-08-04 01:01:00.000', date '2014-08-04'),
  ("val1e", 10S, null, 19L, float(17.0), 25D, 26E2, timestamp '2014-09-04 01:02:00.001', date '2014-09-04'),
  ("val1d", 10S, null, 12L, float(17.0), 25D, 26E2, timestamp '2015-05-04 01:01:00.000', date '2015-05-04'),
  ("val1a", 6S, 8, 10L, float(15.0), 20D, 20E2, timestamp '2014-04-04 01:02:00.001', date '2014-04-04'),
  ("val1e", 10S, null, 19L, float(17.0), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', date '2014-05-04')
  as t1(t1a, t1b, t1c, t1d, t1e, t1f, t1g, t1h, t1i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 24 to line 2, column 34. Detail message: No matching function with signature: float(decimal(3, 1))..
~~~

**s35 subquery/in-subquery/not-in-group-by:0** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t1 as select * from values
  ("val1a", 6S, 8, 10L, float(15.0), 20D, 20E2, timestamp '2014-04-04 01:00:00.000', date '2014-04-04'),
  ("val1b", 8S, 16, 19L, float(17.0), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("val1a", 16S, 12, 21L, float(15.0), 20D, 20E2, timestamp '2014-06-04 01:02:00.001', date '2014-06-04'),
  ("val1a", 16S, 12, 10L, float(15.0), 20D, 20E2, timestamp '2014-07-04 01:01:00.000', date '2014-07-04'),
  ("val1c", 8S, 16, 19L, float(17.0), 25D, 26E2, timestamp '2014-05-04 01:02:00.001', date '2014-05-05'),
  ("val1d", null, 16, 22L, float(17.0), 25D, 26E2, timestamp '2014-06-04 01:01:00.000', null),
  ("val1d", null, 16, 19L, float(17.0), 25D, 26E2, timestamp '2014-07-04 01:02:00.001', null),
  ("val1e", 10S, null, 25L, float(17.0), 25D, 26E2, timestamp '2014-08-04 01:01:00.000', date '2014-08-04'),
  ("val1e", 10S, null, 19L, float(17.0), 25D, 26E2, timestamp '2014-09-04 01:02:00.001', date '2014-09-04'),
  ("val1d", 10S, null, 12L, float(17.0), 25D, 26E2, timestamp '2015-05-04 01:01:00.000', date '2015-05-04'),
  ("val1a", 6S, 8, 10L, float(15.0), 20D, 20E2, timestamp '2014-04-04 01:02:00.001', date '2014-04-04'),
  ("val1e", 10S, null, 19L, float(17.0), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', date '2014-05-04')
  as t1(t1a, t1b, t1c, t1d, t1e, t1f, t1g, t1h, t1i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 24 to line 2, column 34. Detail message: No matching function with signature: float(decimal(3, 1))..
~~~

**s35 subquery/in-subquery/not-in-joins:0** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t1 as select * from values
  ("val1a", 6S, 8, 10L, float(15.0), 20D, 20E2, timestamp '2014-04-04 01:00:00.000', date '2014-04-04'),
  ("val1b", 8S, 16, 19L, float(17.0), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("val1a", 16S, 12, 21L, float(15.0), 20D, 20E2, timestamp '2014-06-04 01:02:00.001', date '2014-06-04'),
  ("val1a", 16S, 12, 10L, float(15.0), 20D, 20E2, timestamp '2014-07-04 01:01:00.000', date '2014-07-04'),
  ("val1c", 8S, 16, 19L, float(17.0), 25D, 26E2, timestamp '2014-05-04 01:02:00.001', date '2014-05-05'),
  ("val1d", null, 16, 22L, float(17.0), 25D, 26E2, timestamp '2014-06-04 01:01:00.000', null),
  ("val1d", null, 16, 19L, float(17.0), 25D, 26E2, timestamp '2014-07-04 01:02:00.001', null),
  ("val1e", 10S, null, 25L, float(17.0), 25D, 26E2, timestamp '2014-08-04 01:01:00.000', date '2014-08-04'),
  ("val1e", 10S, null, 19L, float(17.0), 25D, 26E2, timestamp '2014-09-04 01:02:00.001', date '2014-09-04'),
  ("val1d", 10S, null, 12L, float(17.0), 25D, 26E2, timestamp '2015-05-04 01:01:00.000', date '2015-05-04'),
  ("val1a", 6S, 8, 10L, float(15.0), 20D, 20E2, timestamp '2014-04-04 01:02:00.001', date '2014-04-04'),
  ("val1e", 10S, null, 19L, float(17.0), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', date '2014-05-04')
  as t1(t1a, t1b, t1c, t1d, t1e, t1f, t1g, t1h, t1i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 24 to line 2, column 34. Detail message: No matching function with signature: float(decimal(3, 1))..
~~~

**s35 subquery/in-subquery/simple-in:0** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t1 as select * from values
  ("t1a", 6S, 8, 10L, float(15.0), 20D, 20E2BD, timestamp '2014-04-04 01:00:00.000', date '2014-04-04'),
  ("t1b", 8S, 16, 19L, float(17.0), 25D, 26E2BD, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("t1a", 16S, 12, 21L, float(15.0), 20D, 20E2BD, timestamp '2014-06-04 01:02:00.001', date '2014-06-04'),
  ("t1a", 16S, 12, 10L, float(15.0), 20D, 20E2BD, timestamp '2014-07-04 01:01:00.000', date '2014-07-04'),
  ("t1c", 8S, 16, 19L, float(17.0), 25D, 26E2BD, timestamp '2014-05-04 01:02:00.001', date '2014-05-05'),
  ("t1d", null, 16, 22L, float(17.0), 25D, 26E2BD, timestamp '2014-06-04 01:01:00.000', null),
  ("t1d", null, 16, 19L, float(17.0), 25D, 26E2BD, timestamp '2014-07-04 01:02:00.001', null),
  ("t1e", 10S, null, 25L, float(17.0), 25D, 26E2BD, timestamp '2014-08-04 01:01:00.000', date '2014-08-04'),
  ("t1e", 10S, null, 19L, float(17.0), 25D, 26E2BD, timestamp '2014-09-04 01:02:00.001', date '2014-09-04'),
  ("t1d", 10S, null, 12L, float(17.0), 25D, 26E2BD, timestamp '2015-05-04 01:01:00.000', date '2015-05-04'),
  ("t1a", 6S, 8, 10L, float(15.0), 20D, 20E2BD, timestamp '2014-04-04 01:02:00.001', date '2014-04-04'),
  ("t1e", 10S, null, 19L, float(17.0), 25D, 26E2BD, timestamp '2014-05-04 01:01:00.000', date '2014-05-04')
  as t1(t1a, t1b, t1c, t1d, t1e, t1f, t1g, t1h, t1i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 22 to line 2, column 32. Detail message: No matching function with signature: float(decimal(3, 1))..
~~~

**s35 subquery/scalar-subquery/scalar-subquery-predicate:4** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t1 as select * from values
  ('val1a', 6S, 8, 10L, float(15.0), 20D, 20E2BD, timestamp '2014-04-04 00:00:00.000', date '2014-04-04'),
  ('val1b', 8S, 16, 19L, float(17.0), 25D, 26E2BD, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ('val1a', 16S, 12, 21L, float(15.0), 20D, 20E2BD, timestamp '2014-06-04 01:02:00.001', date '2014-06-04'),
  ('val1a', 16S, 12, 10L, float(15.0), 20D, 20E2BD, timestamp '2014-07-04 01:01:00.000', date '2014-07-04'),
  ('val1c', 8S, 16, 19L, float(17.0), 25D, 26E2BD, timestamp '2014-05-04 01:02:00.001', date '2014-05-05'),
  ('val1d', null, 16, 22L, float(17.0), 25D, 26E2BD, timestamp '2014-06-04 01:01:00.000', null),
  ('val1d', null, 16, 19L, float(17.0), 25D, 26E2BD, timestamp '2014-07-04 01:02:00.001', null),
  ('val1e', 10S, null, 25L, float(17.0), 25D, 26E2BD, timestamp '2014-08-04 01:01:00.000', date '2014-08-04'),
  ('val1e', 10S, null, 19L, float(17.0), 25D, 26E2BD, timestamp '2014-09-04 01:02:00.001', date '2014-09-04'),
  ('val1d', 10S, null, 12L, float(17.0), 25D, 26E2BD, timestamp '2015-05-04 01:01:00.000', date '2015-05-04'),
  ('val1a', 6S, 8, 10L, float(15.0), 20D, 20E2BD, timestamp '2014-04-04 01:02:00.001', date '2014-04-04'),
  ('val1e', 10S, null, 19L, float(17.0), 25D, 26E2BD, timestamp '2014-05-04 01:01:00.000', date '2014-05-04')
  as t1(t1a, t1b, t1c, t1d, t1e, t1f, t1g, t1h, t1i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 24 to line 2, column 34. Detail message: No matching function with signature: float(decimal(3, 1))..
~~~

**s35 subquery/scalar-subquery/scalar-subquery-select:0** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t1 as select * from values
  ('val1a', 6S, 8, 10L, float(15.0), 20D, 20E2, timestamp '2014-04-04 00:00:00.000', date '2014-04-04'),
  ('val1b', 8S, 16, 19L, float(17.0), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ('val1a', 16S, 12, 21L, float(15.0), 20D, 20E2, timestamp '2014-06-04 01:02:00.001', date '2014-06-04'),
  ('val1a', 16S, 12, 10L, float(15.0), 20D, 20E2, timestamp '2014-07-04 01:01:00.000', date '2014-07-04'),
  ('val1c', 8S, 16, 19L, float(17.0), 25D, 26E2, timestamp '2014-05-04 01:02:00.001', date '2014-05-05'),
  ('val1d', null, 16, 22L, float(17.0), 25D, 26E2, timestamp '2014-06-04 01:01:00.000', null),
  ('val1d', null, 16, 19L, float(17.0), 25D, 26E2, timestamp '2014-07-04 01:02:00.001', null),
  ('val1e', 10S, null, 25L, float(17.0), 25D, 26E2, timestamp '2014-08-04 01:01:00.000', date '2014-08-04'),
  ('val1e', 10S, null, 19L, float(17.0), 25D, 26E2, timestamp '2014-09-04 01:02:00.001', date '2014-09-04'),
  ('val1d', 10S, null, 12L, float(17.0), 25D, 26E2, timestamp '2015-05-04 01:01:00.000', date '2015-05-04'),
  ('val1a', 6S, 8, 10L, float(15.0), 20D, 20E2, timestamp '2014-04-04 01:02:00.001', date '2014-04-04'),
  ('val1e', 10S, null, 19L, float(17.0), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', date '2014-05-04')
  as t1(t1a, t1b, t1c, t1d, t1e, t1f, t1g, t1h, t1i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 24 to line 2, column 34. Detail message: No matching function with signature: float(decimal(3, 1))..
~~~

#### s35 P2 簇: dialect error: Not support const value quantified comparison with a correlated subquery. (9 条)

**s35 cte:24** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
select 1 in (with q as (select 1) select * from q)
~~~
Spark 期望原文:
~~~
true
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Not support const value quantified comparison with a correlated subquery.
~~~

**s35 subquery/in-subquery/in-null-semantics:13** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
select null in (select e from v_empty)
~~~
Spark 期望原文:
~~~
false
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Not support const value quantified comparison with a correlated subquery.
~~~

**s35 subquery/in-subquery/in-null-semantics:15** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
select null not in (select e from v_empty)
~~~
Spark 期望原文:
~~~
true
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Not support const value quantified comparison with a correlated subquery.
~~~

**s35 subquery/in-subquery/in-null-semantics:20** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
select null in (select e from v_empty)
~~~
Spark 期望原文:
~~~
NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Not support const value quantified comparison with a correlated subquery.
~~~

**s35 subquery/in-subquery/in-null-semantics:22** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
select null not in (select e from v_empty)
~~~
Spark 期望原文:
~~~
NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Not support const value quantified comparison with a correlated subquery.
~~~

**s35 subquery/in-subquery/in-nullability:4** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
select * from t0 where (a_nonnullable in (select b_nullable from t1)) <=> true
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Not support const value quantified comparison with a correlated subquery.
~~~

**s35 subquery/in-subquery/in-nullability:6** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
select * from t0 where (a_nonnullable not in (select b_nullable from t1)) <=> true
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Not support const value quantified comparison with a correlated subquery.
~~~

**s35 subquery/in-subquery/in-nullability:7** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
select * from t0 left join t2 on (a_nonnullable IN (select b_nullable from t1)) is null
~~~
Spark 期望原文:
~~~
1	2
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Not support const value quantified comparison with a correlated subquery.
~~~

**s35 subquery/in-subquery/in-nullability:8** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
select * from t0 left join t2 on (a_nonnullable IN (select b_nullable from t1)) <=> true
~~~
Spark 期望原文:
~~~
1	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Not support const value quantified comparison with a correlated subquery.
~~~

#### s35 P2 簇: dialect error: ? must be an aggregate expression or appear in GROUP BY clause. (6 条)

**s35 group-analytics:14** — 建议归类: P2 缺陷（GROUP BY/聚合检查）
语句:
~~~sql
SELECT course, year, SUM(earnings) FROM courseSales GROUP BY course, year GROUPING SETS(course)
~~~
Spark 期望原文:
~~~
Java	NULL	50000
dotNET	NULL	63000
~~~
SR 实际:
~~~
ERROR Getting analyzing error at line 1, column 15. Detail message: '`sqltest_replay_s35_group_analytics`.`courseSales`.`year`' must be an aggregate expression or appear in GROUP BY clause.
~~~

**s35 group-analytics:15** — 建议归类: P2 缺陷（GROUP BY/聚合检查）
语句:
~~~sql
SELECT course, year, SUM(earnings) FROM courseSales GROUP BY course, year GROUPING SETS(year)
~~~
Spark 期望原文:
~~~
NULL	2012	35000
NULL	2013	78000
~~~
SR 实际:
~~~
ERROR Getting analyzing error at line 1, column 7. Detail message: '`sqltest_replay_s35_group_analytics`.`courseSales`.`course`' must be an aggregate expression or appear in GROUP BY clause.
~~~

**s35 group-analytics:36** — 建议归类: P2 缺陷（GROUP BY/聚合检查）
语句:
~~~sql
SELECT a + b, b AS k, SUM(a - b) FROM testData GROUP BY a + b, k GROUPING SETS(k)
~~~
Spark 期望原文:
~~~
NULL	1	3
NULL	2	0
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: 'spark_add(`sqltest_replay_s35_group_analytics`.`testData`.`a`, `sqltest_replay_s35_group_analytics`.`testData`.`b`, 0)' must be an aggregate expression or appear in GROUP BY clause.
~~~

**s35 grouping_set:1** — 建议归类: P2 缺陷（GROUP BY/聚合检查）
语句:
~~~sql
SELECT a, b, c, count(d) FROM grouping GROUP BY a, b, c GROUPING SETS (())
~~~
Spark 期望原文:
~~~
NULL	NULL	NULL	3
~~~
SR 实际:
~~~
ERROR Getting analyzing error at line 1, column 7. Detail message: '`sqltest_replay_s35_grouping_set`.`grouping`.`a`' must be an aggregate expression or appear in GROUP BY clause.
~~~

**s35 grouping_set:2** — 建议归类: P2 缺陷（GROUP BY/聚合检查）
语句:
~~~sql
SELECT a, b, c, count(d) FROM grouping GROUP BY a, b, c GROUPING SETS ((a))
~~~
Spark 期望原文:
~~~
1	NULL	NULL	1
4	NULL	NULL	1
7	NULL	NULL	1
~~~
SR 实际:
~~~
ERROR Getting analyzing error at line 1, column 10. Detail message: '`sqltest_replay_s35_grouping_set`.`grouping`.`b`' must be an aggregate expression or appear in GROUP BY clause.
~~~

**s35 grouping_set:3** — 建议归类: P2 缺陷（GROUP BY/聚合检查）
语句:
~~~sql
SELECT a, b, c, count(d) FROM grouping GROUP BY a, b, c GROUPING SETS ((c))
~~~
Spark 期望原文:
~~~
NULL	NULL	3	1
NULL	NULL	6	1
NULL	NULL	9	1
~~~
SR 实际:
~~~
ERROR Getting analyzing error at line 1, column 7. Detail message: '`sqltest_replay_s35_grouping_set`.`grouping`.`a`' must be an aggregate expression or appear in GROUP BY clause.
~~~

#### s35 P2 簇: dialect error: RANGE is only supported with both the lower and upper bounds UNBOUNDED or one UNBOUNDED and the othe (6 条)

**s35 window:6** — 建议归类: P2 缺陷（窗口 RANGE 边界）
语句:
~~~sql
SELECT val, cate, count(val) OVER(PARTITION BY cate ORDER BY val RANGE 1 PRECEDING) FROM testData
ORDER BY cate, val
~~~
Spark 期望原文:
~~~
NULL	NULL	0
3	NULL	1
NULL	a	0
1	a	2
1	a	2
2	a	3
1	b	1
2	b	2
3	b	2
~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 1, column 65 to line 1, column 73. Detail message: RANGE is only supported with both the lower and upper bounds UNBOUNDED or one UNBOUNDED and the other CURRENT ROW..
~~~

**s35 window:7** — 建议归类: P2 缺陷（窗口 RANGE 边界）
语句:
~~~sql
SELECT val, cate, sum(val) OVER(PARTITION BY cate ORDER BY val
RANGE BETWEEN CURRENT ROW AND 1 FOLLOWING) FROM testData ORDER BY cate, val
~~~
Spark 期望原文:
~~~
NULL	NULL	NULL
3	NULL	3
NULL	a	NULL
1	a	4
1	a	4
2	a	2
1	b	3
2	b	5
3	b	3
~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 0 to line 2, column 32. Detail message: RANGE is only supported with both the lower and upper bounds UNBOUNDED or one UNBOUNDED and the other CURRENT ROW..
~~~

**s35 window:8** — 建议归类: P2 缺陷（窗口 RANGE 边界）
语句:
~~~sql
SELECT val_long, cate, sum(val_long) OVER(PARTITION BY cate ORDER BY val_long
RANGE BETWEEN CURRENT ROW AND 2147483648 FOLLOWING) FROM testData ORDER BY cate, val_long
~~~
Spark 期望原文:
~~~
NULL	NULL	NULL
1	NULL	1
1	a	4
1	a	4
2	a	2147483652
2147483650	a	2147483650
NULL	b	NULL
3	b	2147483653
2147483650	b	2147483650
~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 0 to line 2, column 41. Detail message: RANGE is only supported with both the lower and upper bounds UNBOUNDED or one UNBOUNDED and the other CURRENT ROW..
~~~

**s35 window:9** — 建议归类: P2 缺陷（窗口 RANGE 边界）
语句:
~~~sql
SELECT val_double, cate, sum(val_double) OVER(PARTITION BY cate ORDER BY val_double
RANGE BETWEEN CURRENT ROW AND 2.5 FOLLOWING) FROM testData ORDER BY cate, val_double
~~~
Spark 期望原文:
~~~
NULL	NULL	NULL
1.0	NULL	1.0
1.0	a	4.5
1.0	a	4.5
2.5	a	2.5
100.001	a	100.001
1.0	b	4.3
3.3	b	3.3
100.001	b	100.001
~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 0 to line 2, column 34. Detail message: RANGE is only supported with both the lower and upper bounds UNBOUNDED or one UNBOUNDED and the other CURRENT ROW..
~~~

**s35 window:19** — 建议归类: P2 缺陷（窗口 RANGE 边界）
语句:
~~~sql
SELECT val, cate, sum(val) OVER(PARTITION BY cate ORDER BY val DESC
RANGE BETWEEN CURRENT ROW AND 1 FOLLOWING) FROM testData ORDER BY cate, val
~~~
Spark 期望原文:
~~~
NULL	NULL	NULL
3	NULL	3
NULL	a	NULL
1	a	2
1	a	2
2	a	4
1	b	1
2	b	3
3	b	5
~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 0 to line 2, column 32. Detail message: RANGE is only supported with both the lower and upper bounds UNBOUNDED or one UNBOUNDED and the other CURRENT ROW..
~~~

**s35 window:36** — 建议归类: P2 缺陷（窗口 RANGE 边界）
语句:
~~~sql
SELECT
    employee_name,
    salary,
    first_value(employee_name) OVER w highest_salary,
    any_value(employee_name) OVER w highest_salary,
    nth_value(employee_name, 2) OVER w second_highest_salary
FROM
    basic_pays
WINDOW w AS (ORDER BY salary RANGE BETWEEN 2000 PRECEDING AND 1000 FOLLOWING)
ORDER BY salary
~~~
Spark 期望原文:
~~~
Leslie Thompson	5186	Leslie Thompson	Leslie Thompson	NULL
Anthony Bow	6627	Leslie Thompson	Leslie Thompson	Anthony Bow
Foon Yue Tseng	6660	Leslie Thompson	Leslie Thompson	Anthony Bow
Gerard Hernandez	6949	Leslie Thompson	Leslie Thompson	Anthony Bow
Leslie Jennings	8113	Anthony Bow	Anthony Bow	Foon Yue Tseng
Diane Murphy	8435	Anthony Bow	Anthony Bow	Foon Yue Tseng
William Patterson	8870	Gerard Hernandez	Gerard Hernandez	Leslie Jennings
Jeff Firrelli	8992	Leslie Jennings	Leslie Jennings	Diane Murphy
Julie Firrelli	9181	Leslie Jennings	Leslie Jennings	Diane Murphy
Steve Patterson	9441	Leslie Jennings	Leslie Jennings	Diane Murphy
Mary Patterson	9998	Leslie Jennings	Leslie Jennings	Diane Murphy
Loui Bondur	10449	William Patterson	William Patterson	Jeff Firrelli
George Vanauf	10563	William Patterson	William Patterson	Jeff Firrelli
Barry Jones	10586	William Patterson	William Patterson	Jeff Firrelli
Pamela Castillo	11303	Steve Patterson	Steve Patterson	Mary Patterson
Gerard Bondur	11472	Mary Patterson	Mary Patterson	Loui Bondur
Larry Bott	11798	Mary Patterson	Mary Patterson	Loui Bondur
~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 9, column 29 to line 9, column 67. Detail message: RANGE is only supported with both the lower and upper bounds UNBOUNDED or one UNBOUNDED and the other CURRENT ROW..
~~~

#### s35 P2 簇: dialect error: ERROR Not support the subquery! (5 条)

**s35 subquery/scalar-subquery/scalar-subquery-count-bug:3** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
select *, (select count(*) from r where l.a = r.c group by c) from l
~~~
Spark 期望原文:
~~~
1	2.0	NULL
1	2.0	NULL
2	1.0	2
2	1.0	2
3	3.0	1
6	NULL	1
NULL	5.0	NULL
NULL	NULL	NULL
~~~
SR 实际:
~~~
ERROR Not support the subquery!
~~~

**s35 subquery/scalar-subquery/scalar-subquery-count-bug:4** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
select *, (select count(*) from r where l.a = r.c group by 'constant') from l
~~~
Spark 期望原文:
~~~
1	2.0	NULL
1	2.0	NULL
2	1.0	2
2	1.0	2
3	3.0	1
6	NULL	1
NULL	5.0	NULL
NULL	NULL	NULL
~~~
SR 实际:
~~~
ERROR Not support the subquery!
~~~

**s35 subquery/scalar-subquery/scalar-subquery-count-bug:6** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
select *, (
  select (count(*)) is null
  from r
  where l.a = r.c
  group by r.c)
from l
~~~
Spark 期望原文:
~~~
1	2.0	NULL
1	2.0	NULL
2	1.0	false
2	1.0	false
3	3.0	false
6	NULL	false
NULL	5.0	NULL
NULL	NULL	NULL
~~~
SR 实际:
~~~
ERROR Not support the subquery!
~~~

**s35 subquery/scalar-subquery/scalar-subquery-count-bug:11** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
select *, (select count(*) from r where l.a = r.c group by c) from l
~~~
Spark 期望原文:
~~~
1	2.0	0
1	2.0	0
2	1.0	2
2	1.0	2
3	3.0	1
6	NULL	1
NULL	5.0	0
NULL	NULL	0
~~~
SR 实际:
~~~
ERROR Not support the subquery!
~~~

**s35 subquery/scalar-subquery/scalar-subquery-count-bug:12** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
select *, (select count(*) from r where l.a = r.c group by 'constant') from l
~~~
Spark 期望原文:
~~~
1	2.0	0
1	2.0	0
2	1.0	2
2	1.0	2
3	3.0	1
6	NULL	1
NULL	5.0	0
NULL	NULL	0
~~~
SR 实际:
~~~
ERROR Not support the subquery!
~~~

#### s35 P2 簇: dialect error: Join condition is missing for FULLOUTER JOIN. (5 条)

**s35 join-empty-relation:7** — 建议归类: P2 缺陷（无 ON 条件 JOIN 语义）
语句:
~~~sql
SELECT * FROM t1 FULL OUTER JOIN empty_table
~~~
Spark 期望原文:
~~~
1	NULL
~~~
SR 实际:
~~~
ERROR Getting syntax error from line 1, column 17 to line 1, column 33. Detail message: Join condition is missing for FULLOUTER JOIN.
~~~

**s35 join-empty-relation:14** — 建议归类: P2 缺陷（无 ON 条件 JOIN 语义）
语句:
~~~sql
SELECT * FROM empty_table FULL OUTER JOIN t1
~~~
Spark 期望原文:
~~~
NULL	1
~~~
SR 实际:
~~~
ERROR Getting syntax error from line 1, column 26 to line 1, column 42. Detail message: Join condition is missing for FULLOUTER JOIN.
~~~

**s35 join-empty-relation:21** — 建议归类: P2 缺陷（无 ON 条件 JOIN 语义）
语句:
~~~sql
SELECT * FROM empty_table FULL OUTER JOIN empty_table
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting syntax error from line 1, column 26 to line 1, column 42. Detail message: Join condition is missing for FULLOUTER JOIN.
~~~

**s35 subquery/in-subquery/in-joins:9** — 建议归类: P2 缺陷（无 ON 条件 JOIN 语义）
语句:
~~~sql
SELECT          t1a,
                t1b,
                t1c,
                t3a,
                t3b,
                t3c
FROM            t1 FULL OUTER JOIN t3
where           t1a IN
                (
                       SELECT t2a
                       FROM   t2
                       WHERE t2c IS NOT NULL)
AND             t1b != t3b
AND             t1a = 'val1b'
ORDER BY        t1a
~~~
Spark 期望原文:
~~~
val1b	8	16	val3a	6	12
val1b	8	16	val3a	6	12
val1b	8	16	val1b	10	12
val1b	8	16	val1b	10	12
val1b	8	16	val3c	17	16
val1b	8	16	val3c	17	16
~~~
SR 实际:
~~~
ERROR Getting syntax error from line 7, column 19 to line 7, column 35. Detail message: Join condition is missing for FULLOUTER JOIN.
~~~

**s35 subquery/in-subquery/in-joins:15** — 建议归类: P2 缺陷（无 ON 条件 JOIN 语义）
语句:
~~~sql
SELECT     Count(DISTINCT(t1a)),
           t1b
FROM       t1
INNER JOIN t2 on t1b = t2b
RIGHT JOIN t3 ON t1a = t3a
where      t1a IN
           (
                           SELECT          t2a
                           FROM            t2
                           FULL OUTER JOIN t3
                           WHERE           t2b > t3b)
AND        t1c IN
           (
                           SELECT          t3c
                           FROM            t3
                           LEFT OUTER JOIN t2
                           ON              t3a = t2a )
AND        t1b IN
           (
                  SELECT t3b
                  FROM   t3 LEFT OUTER
                  JOIN   t1
                  WHERE  t3c = t1c)

AND        t1a = t2a
GROUP BY   t1b
ORDER BY   t1b DESC
~~~
Spark 期望原文:
~~~
1	8
~~~
SR 实际:
~~~
ERROR Getting syntax error from line 10, column 27 to line 10, column 43. Detail message: Join condition is missing for FULLOUTER JOIN.
~~~

#### s35 P2 簇: dialect error: Not support exists correlation subquery with Non-EQ predicate. (5 条)

**s35 subquery/exists-subquery/exists-basic:5** — 建议归类: P2 缺陷（子查询/SQL 支持缺口）
语句:
~~~sql
SELECT * 
FROM   emp 
WHERE  EXISTS (SELECT dept.dept_name 
               FROM   dept 
               WHERE  emp.dept_id = dept.dept_id 
                       OR emp.dept_id IS NULL)
~~~
Spark 期望原文:
~~~
100	emp 1	2005-01-01	100.0	10
100	emp 1	2005-01-01	100.0	10
200	emp 2	2003-01-01	200.0	10
300	emp 3	2002-01-01	300.0	20
400	emp 4	2005-01-01	400.0	30
500	emp 5	2001-01-01	400.0	NULL
800	emp 8	2016-01-01	150.0	70
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Not support exists correlation subquery with Non-EQ predicate.
~~~

**s35 subquery/exists-subquery/exists-basic:9** — 建议归类: P2 缺陷（子查询/SQL 支持缺口）
语句:
~~~sql
SELECT * 
FROM   dept 
WHERE  NOT EXISTS (SELECT emp_name 
                   FROM   emp 
                   WHERE  emp.dept_id = dept.dept_id 
                           OR state = 'NJ')
~~~
Spark 期望原文:
~~~
40	dept 4 - unassigned	OR
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Not support exists correlation subquery with Non-EQ predicate.
~~~

**s35 subquery/exists-subquery/exists-basic:10** — 建议归类: P2 缺陷（子查询/SQL 支持缺口）
语句:
~~~sql
SELECT * 
FROM   bonus 
WHERE  NOT EXISTS (SELECT * 
                   FROM   emp 
                   WHERE  emp.emp_name = emp_name 
                          AND bonus_amt > emp.salary)
~~~
Spark 期望原文:
~~~
emp 1	10.0
emp 1	20.0
emp 2	100.0
emp 4	100.0
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Not support exists correlation subquery with Non-EQ predicate.
~~~

**s35 subquery/exists-subquery/exists-within-and-or:6** — 建议归类: P2 缺陷（子查询/SQL 支持缺口）
语句:
~~~sql
SELECT * 
FROM   bonus 
WHERE  ( NOT EXISTS (SELECT * 
                     FROM   emp 
                     WHERE  emp.emp_name = emp_name 
                            AND bonus_amt > emp.salary) 
          OR EXISTS (SELECT * 
                     FROM   emp 
                     WHERE  emp.emp_name = emp_name 
                             OR bonus_amt < emp.salary) )
~~~
Spark 期望原文:
~~~
emp 1	10.0
emp 1	20.0
emp 2	100.0
emp 2	300.0
emp 3	300.0
emp 4	100.0
emp 5	1000.0
emp 6 - no dept	500.0
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Not support exists correlation subquery with Non-EQ predicate.
~~~

**s35 subquery/exists-subquery/exists-within-and-or:7** — 建议归类: P2 缺陷（子查询/SQL 支持缺口）
语句:
~~~sql
SELECT * FROM bonus WHERE NOT EXISTS 
( 
       SELECT * 
       FROM   emp 
       WHERE  emp.emp_name = emp_name 
       AND    bonus_amt > emp.salary) 
AND 
emp_name IN 
( 
       SELECT emp_name 
       FROM   emp 
       WHERE  bonus_amt < emp.salary)
~~~
Spark 期望原文:
~~~
emp 1	10.0
emp 1	20.0
emp 2	100.0
emp 4	100.0
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Not support exists correlation subquery with Non-EQ predicate.
~~~

#### s35 P2 簇: dialect error: WHERE clause cannot contain aggregations. (5 条)

**s35 subquery/exists-subquery/exists-having:3** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
SELECT dept_id, count(*) 
FROM   emp 
GROUP  BY dept_id 
HAVING EXISTS (SELECT 1 
               FROM   bonus 
               WHERE  bonus_amt < min(emp.salary))
~~~
Spark 期望原文:
~~~
10	3
100	2
20	1
30	1
70	1
NULL	1
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: WHERE clause cannot contain aggregations.
~~~

**s35 subquery/exists-subquery/exists-having:4** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
SELECT * 
FROM   dept 
WHERE  EXISTS (SELECT dept_id, 
                      Count(*) 
               FROM   emp 
               GROUP  BY dept_id 
               HAVING EXISTS (SELECT 1 
                              FROM   bonus 
                              WHERE bonus_amt < Min(emp.salary)))
~~~
Spark 期望原文:
~~~
10	dept 1	CA
20	dept 2	NY
30	dept 3	TX
40	dept 4 - unassigned	OR
50	dept 5 - unassigned	NJ
70	dept 7	FL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: WHERE clause cannot contain aggregations.
~~~

**s35 subquery/exists-subquery/exists-having:5** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
SELECT dept_id, 
       Max(salary) 
FROM   emp gp 
WHERE  EXISTS (SELECT dept_id, 
                      Count(*) 
               FROM   emp p
               GROUP  BY dept_id 
               HAVING EXISTS (SELECT 1 
                              FROM   bonus 
                              WHERE  bonus_amt < Min(p.salary))) 
GROUP  BY gp.dept_id
~~~
Spark 期望原文:
~~~
10	200.0
100	400.0
20	300.0
30	400.0
70	150.0
NULL	400.0
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: WHERE clause cannot contain aggregations.
~~~

**s35 subquery/exists-subquery/exists-having:6** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
SELECT * 
FROM   dept 
WHERE  EXISTS (SELECT dept_id, 
                        Count(*) 
                 FROM   emp 
                 GROUP  BY dept_id 
                 HAVING EXISTS (SELECT 1 
                                FROM   bonus 
                                WHERE  bonus_amt > Min(emp.salary)))
~~~
Spark 期望原文:
~~~
10	dept 1	CA
20	dept 2	NY
30	dept 3	TX
40	dept 4 - unassigned	OR
50	dept 5 - unassigned	NJ
70	dept 7	FL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: WHERE clause cannot contain aggregations.
~~~

**s35 subquery/exists-subquery/exists-having:7** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
SELECT * 
FROM   dept 
WHERE  EXISTS (SELECT dept_id, 
                      count(emp.dept_id)
               FROM   emp 
               WHERE  dept.dept_id = dept_id 
               GROUP  BY dept_id 
               HAVING EXISTS (SELECT 1 
                              FROM   bonus 
                              WHERE  ( bonus_amt > min(emp.salary) 
                                       AND count(emp.dept_id) > 1 )))
~~~
Spark 期望原文:
~~~
10	dept 1	CA
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: WHERE clause cannot contain aggregations.
~~~

#### s35 P2 簇: dialect error: Not support Non-EQ correlated predicate in correlated subquery. (4 条)

**s35 subquery/scalar-subquery/scalar-subquery-select:31** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
SELECT students.name, exams.course
FROM students, exams
WHERE students.id = exams.sid
  AND (students.major = 'CS' OR students.major = 'Games Eng')
  AND exams.grade >= (
        SELECT avg(exams.grade) + 1
        FROM exams
        WHERE students.id = exams.sid
           OR (exams.curriculum = students.major AND students.year > exams.date))
~~~
Spark 期望原文:
~~~
A	C1
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Not support Non-EQ correlated predicate in correlated subquery.
~~~

**s35 subquery/scalar-subquery/scalar-subquery-select:32** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
SELECT (SELECT min(c2) FROM t2 WHERE t1.c1 > t2.c1) FROM t1
~~~
Spark 期望原文:
~~~
2
NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Not support Non-EQ correlated predicate in correlated subquery.
~~~

**s35 subquery/scalar-subquery/scalar-subquery-select:33** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
SELECT (SELECT min(c2) FROM t2 WHERE t1.c1 >= t2.c1 AND t1.c2 < t2.c2) FROM t1
~~~
Spark 期望原文:
~~~
2
3
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Not support Non-EQ correlated predicate in correlated subquery.
~~~

**s35 subquery/scalar-subquery/scalar-subquery-select:34** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
SELECT (SELECT count(*) FROM t2 WHERE t1.c1 > t2.c1) FROM t1
~~~
Spark 期望原文:
~~~
0
2
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Not support Non-EQ correlated predicate in correlated subquery.
~~~

#### s35 P2 簇: dialect error: Join condition is missing for LEFTANTI JOIN. (3 条)

**s35 join-empty-relation:9** — 建议归类: P2 缺陷（无 ON 条件 JOIN 语义）
语句:
~~~sql
SELECT * FROM t1 LEFT ANTI JOIN empty_table
~~~
Spark 期望原文:
~~~
1
~~~
SR 实际:
~~~
ERROR Getting syntax error from line 1, column 17 to line 1, column 32. Detail message: Join condition is missing for LEFTANTI JOIN.
~~~

**s35 join-empty-relation:16** — 建议归类: P2 缺陷（无 ON 条件 JOIN 语义）
语句:
~~~sql
SELECT * FROM empty_table LEFT ANTI JOIN t1
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting syntax error from line 1, column 26 to line 1, column 41. Detail message: Join condition is missing for LEFTANTI JOIN.
~~~

**s35 join-empty-relation:23** — 建议归类: P2 缺陷（无 ON 条件 JOIN 语义）
语句:
~~~sql
SELECT * FROM empty_table LEFT ANTI JOIN empty_table
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting syntax error from line 1, column 26 to line 1, column 41. Detail message: Join condition is missing for LEFTANTI JOIN.
~~~

#### s35 P2 簇: dialect error: Join condition is missing for LEFTOUTER JOIN. (3 条)

**s35 join-empty-relation:5** — 建议归类: P2 缺陷（无 ON 条件 JOIN 语义）
语句:
~~~sql
SELECT * FROM t1 LEFT OUTER JOIN empty_table
~~~
Spark 期望原文:
~~~
1	NULL
~~~
SR 实际:
~~~
ERROR Getting syntax error from line 1, column 17 to line 1, column 33. Detail message: Join condition is missing for LEFTOUTER JOIN.
~~~

**s35 join-empty-relation:12** — 建议归类: P2 缺陷（无 ON 条件 JOIN 语义）
语句:
~~~sql
SELECT * FROM empty_table LEFT OUTER JOIN t1
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting syntax error from line 1, column 26 to line 1, column 42. Detail message: Join condition is missing for LEFTOUTER JOIN.
~~~

**s35 join-empty-relation:19** — 建议归类: P2 缺陷（无 ON 条件 JOIN 语义）
语句:
~~~sql
SELECT * FROM empty_table LEFT OUTER JOIN empty_table
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting syntax error from line 1, column 26 to line 1, column 42. Detail message: Join condition is missing for LEFTOUTER JOIN.
~~~

#### s35 P2 簇: dialect error: Join condition is missing for LEFTSEMI JOIN. (3 条)

**s35 join-empty-relation:8** — 建议归类: P2 缺陷（无 ON 条件 JOIN 语义）
语句:
~~~sql
SELECT * FROM t1 LEFT SEMI JOIN empty_table
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting syntax error from line 1, column 17 to line 1, column 32. Detail message: Join condition is missing for LEFTSEMI JOIN.
~~~

**s35 join-empty-relation:15** — 建议归类: P2 缺陷（无 ON 条件 JOIN 语义）
语句:
~~~sql
SELECT * FROM empty_table LEFT SEMI JOIN t1
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting syntax error from line 1, column 26 to line 1, column 41. Detail message: Join condition is missing for LEFTSEMI JOIN.
~~~

**s35 join-empty-relation:22** — 建议归类: P2 缺陷（无 ON 条件 JOIN 语义）
语句:
~~~sql
SELECT * FROM empty_table LEFT SEMI JOIN empty_table
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting syntax error from line 1, column 26 to line 1, column 41. Detail message: Join condition is missing for LEFTSEMI JOIN.
~~~

#### s35 P2 簇: dialect error: Join condition is missing for RIGHT JOIN. (3 条)

**s35 subquery/in-subquery/in-joins:10** — 建议归类: P2 缺陷（无 ON 条件 JOIN 语义）
语句:
~~~sql
SELECT     Count(DISTINCT(t1a)),
           t1b
FROM       t1 RIGHT JOIN t3
where      t1a IN
           (
                  SELECT t2a
                  FROM   t2
                  WHERE  t2h > t3h)
AND        t3a IN
           (
                  SELECT t2a
                  FROM   t2
                  WHERE  t2c > t3c)
AND        t1h >= t3h
GROUP BY   t1a,
           t1b
HAVING     t1b > 8
ORDER BY   t1a
~~~
Spark 期望原文:
~~~
1	10
~~~
SR 实际:
~~~
ERROR Getting syntax error from line 3, column 14 to line 3, column 25. Detail message: Join condition is missing for RIGHT JOIN.
~~~

**s35 subquery/in-subquery/in-joins:13** — 建议归类: P2 缺陷（无 ON 条件 JOIN 语义）
语句:
~~~sql
SELECT   Count(DISTINCT(t1a)),
         t1b
FROM     t1
WHERE    t1a IN
         (
                    SELECT     t2a
                    FROM       t2
                    JOIN t1
                    WHERE      t2b <> t1b)
AND      t1h IN
         (
                    SELECT     t2h
                    FROM       t2
                    RIGHT JOIN t3
                    where      t2b = t3b)
GROUP BY t1b
HAVING t1b > 8
~~~
Spark 期望原文:
~~~
1	10
~~~
SR 实际:
~~~
ERROR Getting syntax error from line 14, column 20 to line 14, column 31. Detail message: Join condition is missing for RIGHT JOIN.
~~~

**s35 subquery/in-subquery/in-joins:14** — 建议归类: P2 缺陷（无 ON 条件 JOIN 语义）
语句:
~~~sql
SELECT   Count(DISTINCT(t1a)),
         t1b
FROM     t1
WHERE    t1a IN
         (
                    SELECT     t2a
                    FROM       t2
                    JOIN t1
                    WHERE      t2b <> t1b)
AND      t1h IN
         (
                    SELECT     t2h
                    FROM       t2
                    RIGHT JOIN t3
                    where      t2b = t3b)
AND       t1b IN
         (
                    SELECT     t2b
                    FROM       t2
                    FULL OUTER JOIN t3
                    where      t2b = t3b)

GROUP BY t1b
HAVING   t1b > 8
~~~
Spark 期望原文:
~~~
1	10
~~~
SR 实际:
~~~
ERROR Getting syntax error from line 14, column 20 to line 14, column 31. Detail message: Join condition is missing for RIGHT JOIN.
~~~

#### s35 P2 簇: dialect error: Join condition is missing for RIGHTOUTER JOIN. (3 条)

**s35 join-empty-relation:6** — 建议归类: P2 缺陷（无 ON 条件 JOIN 语义）
语句:
~~~sql
SELECT * FROM t1 RIGHT OUTER JOIN empty_table
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting syntax error from line 1, column 17 to line 1, column 34. Detail message: Join condition is missing for RIGHTOUTER JOIN.
~~~

**s35 join-empty-relation:13** — 建议归类: P2 缺陷（无 ON 条件 JOIN 语义）
语句:
~~~sql
SELECT * FROM empty_table RIGHT OUTER JOIN t1
~~~
Spark 期望原文:
~~~
NULL	1
~~~
SR 实际:
~~~
ERROR Getting syntax error from line 1, column 26 to line 1, column 43. Detail message: Join condition is missing for RIGHTOUTER JOIN.
~~~

**s35 join-empty-relation:20** — 建议归类: P2 缺陷（无 ON 条件 JOIN 语义）
语句:
~~~sql
SELECT * FROM empty_table RIGHT OUTER JOIN empty_table
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting syntax error from line 1, column 26 to line 1, column 43. Detail message: Join condition is missing for RIGHTOUTER JOIN.
~~~

#### s35 P2 簇: dialect error: [UNRESOLVED_ROUTINE] No matching function with signature: decimal(int(N)). (3 条)

**s35 except:9** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
CREATE OR REPLACE TEMPORARY VIEW t3 AS VALUES (decimal(1)) tbl(v)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 1, column 37 to line 1, column 46. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: decimal(int(11)).
~~~

**s35 intersect-all:20** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
CREATE OR REPLACE TEMPORARY VIEW tab3 AS VALUES (decimal(1)), (decimal(2)) tbl3(v)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 1, column 39 to line 1, column 48. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: decimal(int(11)).
~~~

**s35 union:11** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
CREATE OR REPLACE TEMPORARY VIEW t3 AS VALUES (decimal(1)) tbl(v)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 1, column 37 to line 1, column 46. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: decimal(int(11)).
~~~

#### s35 P2 簇: dialect error: ERROR Only support use correlated columns in the where clause of subqueries (2 条)

**s35 cte:29** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
select
  (WITH q AS (select 3 z) select x + t.y + z from q)
from (select 1 x, 2 y) T
~~~
Spark 期望原文:
~~~
6
~~~
SR 实际:
~~~
ERROR Only support use correlated columns in the where clause of subqueries
~~~

**s35 subquery/scalar-subquery/scalar-subquery-select:19** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
SELECT c1, (WITH t AS (SELECT 1 AS a) SELECT a + c1 FROM t) FROM t1
~~~
Spark 期望原文:
~~~
0	1
1	2
~~~
SR 实际:
~~~
ERROR Only support use correlated columns in the where clause of subqueries
~~~

#### s35 P2 簇: dialect error: Not unique table/alias: ?. (2 条)

**s35 join-empty-relation:17** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
SELECT * FROM empty_table INNER JOIN empty_table
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Not unique table/alias: 'empty_table'.
~~~

**s35 join-empty-relation:18** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
SELECT * FROM empty_table CROSS JOIN empty_table
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Not unique table/alias: 'empty_table'.
~~~

#### s35 P2 簇: dialect error: ORDER BY clause cannot contain grouping. (2 条)

**s35 group-analytics:29** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
SELECT course, year, GROUPING(course), GROUPING(year) FROM courseSales GROUP BY CUBE(course, year)
ORDER BY GROUPING(course), GROUPING(year), course, year
~~~
Spark 期望原文:
~~~
Java	2012	0	0
Java	2013	0	0
dotNET	2012	0	0
dotNET	2013	0	0
Java	NULL	0	1
dotNET	NULL	0	1
NULL	2012	1	0
NULL	2013	1	0
NULL	NULL	1	1
~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 9 to line 2, column 24. Detail message: ORDER BY clause cannot contain grouping.
~~~

**s35 group-analytics:30** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
SELECT course, year, GROUPING_ID(course, year) FROM courseSales GROUP BY CUBE(course, year)
ORDER BY GROUPING(course), GROUPING(year), course, year
~~~
Spark 期望原文:
~~~
Java	2012	0
Java	2013	0
dotNET	2012	0
dotNET	2013	0
Java	NULL	1
dotNET	NULL	1
NULL	2012	2
NULL	2013	2
NULL	NULL	3
~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 9 to line 2, column 24. Detail message: ORDER BY clause cannot contain grouping.
~~~

#### s35 P2 簇: dialect error: ORDER BY position N is not in select list. (2 条)

**s35 order-by-ordinal:10** — 建议归类: P2 缺陷（ORDER BY 序号）
语句:
~~~sql
select * from data order by 0
~~~
Spark 期望原文:
~~~
1	1
1	2
2	1
2	2
3	1
3	2
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: ORDER BY position 0 is not in select list.
~~~

**s35 order-by-ordinal:11** — 建议归类: P2 缺陷（ORDER BY 序号）
语句:
~~~sql
select * from data sort by 0
~~~
Spark 期望原文:
~~~
1	1
1	2
2	1
2	2
3	1
3	2
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: ORDER BY position 0 is not in select list.
~~~

#### s35 P2 簇: dialect error: [PARSE_SYNTAX_ERROR] Syntax error at or near ? (mismatched input ? expecting {<EOF>, ?}). (2 条)

**s35 subquery/in-subquery/not-in-unit-tests-multi-column:2** — 建议归类: P2 缺陷（语法/解析）
语句:
~~~sql
SELECT *
FROM   m
WHERE  (a, b) NOT IN (SELECT *
                      FROM   s
                      WHERE  d > 5.0) -- Matches no rows
~~~
Spark 期望原文:
~~~
2	3.0
4	5.0
NULL	1.0
NULL	NULL
~~~
SR 实际:
~~~
ERROR Getting syntax error at line 7, column 0. Detail message: [PARSE_SYNTAX_ERROR] Syntax error at or near 'select' (mismatched input 'select' expecting {<EOF>, ';'}).
~~~

**s35 subquery/in-subquery/not-in-unit-tests-single-column:2** — 建议归类: P2 缺陷（语法/解析）
语句:
~~~sql
SELECT *
FROM   m
WHERE  a NOT IN (SELECT c
                 FROM   s
                 WHERE  d > 10.0) -- (empty subquery)
~~~
Spark 期望原文:
~~~
2	3.0
4	5.0
NULL	1.0
~~~
SR 实际:
~~~
ERROR Getting syntax error at line 7, column 0. Detail message: [PARSE_SYNTAX_ERROR] Syntax error at or near 'select' (mismatched input 'select' expecting {<EOF>, ';'}).
~~~

#### s35 P2 簇: dialect error: [UNRESOLVED_ROUTINE] No matching function with signature: max(struct<? int(N)>). (2 条)

**s35 group-by:9** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
SELECT 'foo', MAX(STRUCT(a)) FROM testData WHERE a = 0 GROUP BY 1
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 1, column 14 to line 1, column 27. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: max(struct<`a` int(11)>).
~~~

**s35 group-by-filter:63** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
SELECT 'foo', MAX(STRUCT(a)) FILTER (WHERE b >= 1) FROM testData WHERE a = 0 GROUP BY 1
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 1, column 14 to line 1, column 49. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: max(struct<`a` int(11)>).
~~~

#### s35 P2 簇: dialect error: Group by position -N is not in select list. (1 条)

**s35 group-by-ordinal:32** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
select sum(b) from data group by -1
~~~
Spark 期望原文:
~~~
9
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Group by position -1 is not in select list.
~~~

#### s35 P2 簇: dialect error: HAVING clause cannot contain grouping. (1 条)

**s35 group-analytics:25** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
SELECT course, year FROM courseSales GROUP BY CUBE(course, year)
HAVING GROUPING(year) = 1 AND GROUPING_ID(course, year) > 0 ORDER BY course, year
~~~
Spark 期望原文:
~~~
NULL	NULL
Java	NULL
dotNET	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: HAVING clause cannot contain grouping.
~~~

#### s35 P2 簇: dialect error: The value expression of a PRECEDING/FOLLOWING clause of a RANGE window must be implicitly convertabl (1 条)

**s35 window:10** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
SELECT val_date, cate, max(val_date) OVER(PARTITION BY cate ORDER BY val_date
RANGE BETWEEN CURRENT ROW AND 2 FOLLOWING) FROM testData ORDER BY cate, val_date
~~~
Spark 期望原文:
~~~
NULL	NULL	NULL
2017-08-01	NULL	2017-08-01
2017-08-01	a	2017-08-02
2017-08-01	a	2017-08-02
2017-08-02	a	2017-08-02
2020-12-31	a	2020-12-31
2017-08-01	b	2017-08-03
2017-08-03	b	2017-08-03
2020-12-31	b	2020-12-31
~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 1, column 23 to line 2, column 41. Detail message: The value expression of a PRECEDING/FOLLOWING clause of a RANGE window must be implicitly convertable to the ORDER BY expression's type: 2 cannot be implicitly converted to `sqltest_replay_s35_window`.`testData`.`val_date`.
~~~

#### s35 P2 簇: dialect error: [UNRESOLVED_ROUTINE] No matching function with signature: double(varchar). (1 条)

**s35 group-by:87** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
SELECT col1, count(*) AS cnt
FROM VALUES
  (0.0),
  (-0.0),
  (double('NaN')),
  (double('NaN')),
  (double('Infinity')),
  (double('Infinity')),
  (-double('Infinity')),
  (-double('Infinity'))
GROUP BY col1
ORDER BY col1
~~~
Spark 期望原文:
~~~
-Infinity	2
0.0	2
Infinity	2
NaN	2
~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 5, column 3 to line 5, column 15. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: double(varchar).
~~~

## s42a 计数

match=891 P0=57 P1=34 P2=435 P3=144 command-output=0 unsupported=610 blocked=267 tool=0 oos=0

### s42a blocked 建表/准备失败 (267 条, 32 个失败语句;交由审计代理修,不计入下面 P0/P1/P2 清单)

| 失败语句 | 被挡条数 | 错误 | 样本 |
|---|---|---|---|
| subquery/scalar-subquery/scalar-subquery-predicate:4 | 39 | ERROR Getting analyzing error from line 2, column 24 to line 2, column 34. Detail message: No matching function with signature: float(decima | subquery/scalar-subquery/scalar-subquery-predicate:7; subquery/scalar-subquery/scalar-subquery-predicate:8 |
| subquery/in-subquery/in-limit:0 | 33 | ERROR Getting analyzing error from line 2, column 24 to line 2, column 34. Detail message: No matching function with signature: float(decima | subquery/in-subquery/in-limit:3; subquery/in-subquery/in-limit:4 |
| subquery/in-subquery/in-group-by:0 | 23 | ERROR Getting analyzing error from line 2, column 22 to line 2, column 32. Detail message: No matching function with signature: float(decima | subquery/in-subquery/in-group-by:3; subquery/in-subquery/in-group-by:4 |
| subquery/scalar-subquery/scalar-subquery-select:0 | 19 | ERROR Getting analyzing error from line 2, column 24 to line 2, column 34. Detail message: No matching function with signature: float(decima | subquery/scalar-subquery/scalar-subquery-select:3; subquery/scalar-subquery/scalar-subquery-select:4 |
| subquery/in-subquery/in-set-operations:0 | 17 | ERROR Getting analyzing error from line 2, column 24 to line 2, column 34. Detail message: No matching function with signature: float(decima | subquery/in-subquery/in-set-operations:9; subquery/in-subquery/in-set-operations:10 |
| subquery/in-subquery/in-order-by:0 | 15 | ERROR Getting analyzing error from line 2, column 24 to line 2, column 34. Detail message: No matching function with signature: float(decima | subquery/in-subquery/in-order-by:3; subquery/in-subquery/in-order-by:4 |
| subquery/subquery-nested-data:2 | 15 | ERROR Getting analyzing error. Detail message: Data type of first column cannot be MAP<INT,INT>. | subquery/subquery-nested-data:3; subquery/subquery-nested-data:6 |
| subquery/in-subquery/in-null-semantics:2 | 10 | ERROR Spark SQL syntax is not supported yet: USING json | subquery/in-subquery/in-null-semantics:3; subquery/in-subquery/in-null-semantics:8 |
| subquery/in-subquery/in-with-cte:0 | 10 | ERROR Getting analyzing error from line 2, column 24 to line 2, column 34. Detail message: No matching function with signature: float(decima | subquery/in-subquery/in-with-cte:3; subquery/in-subquery/in-with-cte:4 |
| subquery/in-subquery/in-having:0 | 9 | ERROR Getting analyzing error from line 2, column 24 to line 2, column 34. Detail message: No matching function with signature: float(decima | subquery/in-subquery/in-having:3; subquery/in-subquery/in-having:4 |
| subquery/in-subquery/in-set-operations:1 | 8 | ERROR Getting analyzing error from line 2, column 25 to line 2, column 33. Detail message: [UNRESOLVED_ROUTINE] No matching function with si | subquery/in-subquery/in-set-operations:3; subquery/in-subquery/in-set-operations:4 |
| subquery/subquery-offset:2 | 8 | ERROR Spark SQL syntax is not supported yet: USING json | subquery/subquery-offset:3; subquery/subquery-offset:6 |
| subquery/in-subquery/simple-in:0 | 7 | ERROR Getting analyzing error from line 2, column 22 to line 2, column 32. Detail message: No matching function with signature: float(decima | subquery/in-subquery/simple-in:3; subquery/in-subquery/simple-in:4 |
| cte-command:0 | 6 | ERROR Spark SQL syntax is not supported yet: USING csv | cte-command:1; cte-command:5 |
| subquery/in-subquery/not-in-joins:0 | 6 | ERROR Getting analyzing error from line 2, column 24 to line 2, column 34. Detail message: No matching function with signature: float(decima | subquery/in-subquery/not-in-joins:3; subquery/in-subquery/not-in-joins:4 |
| subquery/scalar-subquery/scalar-subquery-count-bug:9 | 6 | ERROR Getting analyzing error. Detail message: [CREATE_PERMANENT_VIEW_WITHOUT_ALIAS] Not allowed to create the permanent view `spark_catalog | subquery/scalar-subquery/scalar-subquery-count-bug:10; subquery/scalar-subquery/scalar-subquery-count-bug:11 |
| subquery/exists-subquery/exists-having:0 | 5 | ERROR Getting analyzing error from line 2, column 36 to line 2, column 49. Detail message: No matching function with signature: double(decim | subquery/exists-subquery/exists-having:3; subquery/exists-subquery/exists-having:4 |
| subquery/in-subquery/in-null-semantics:6 | 5 | ERROR Spark SQL syntax is not supported yet: USING json | subquery/in-subquery/in-null-semantics:12; subquery/in-subquery/in-null-semantics:14 |
| subquery/in-subquery/not-in-group-by:0 | 4 | ERROR Getting analyzing error from line 2, column 24 to line 2, column 34. Detail message: No matching function with signature: float(decima | subquery/in-subquery/not-in-group-by:3; subquery/in-subquery/not-in-group-by:4 |
| subquery/in-subquery/in-joins:0 | 3 | ERROR Getting analyzing error from line 2, column 24 to line 2, column 34. Detail message: No matching function with signature: float(decima | subquery/in-subquery/in-joins:11; subquery/in-subquery/in-joins:12 |
| cte-command:8 | 2 | ERROR Spark SQL syntax is not supported yet: USING csv | cte-command:11; cte-command:13 |
| except:9 | 2 | ERROR Getting analyzing error from line 1, column 37 to line 1, column 46. Detail message: [UNRESOLVED_ROUTINE] No matching function with si | except:10; except:11 |
| intersect-all:20 | 2 | ERROR Getting analyzing error from line 1, column 39 to line 1, column 48. Detail message: [UNRESOLVED_ROUTINE] No matching function with si | intersect-all:21; intersect-all:22 |
| subquery/in-subquery/in-null-semantics:4 | 2 | ERROR Spark SQL syntax is not supported yet: USING json | subquery/in-subquery/in-null-semantics:5; subquery/in-subquery/in-null-semantics:32 |
| subquery/subquery-nested-data:4 | 2 | ERROR Getting analyzing error. Detail message: Data type of first column cannot be MAP<INT,INT>. | subquery/subquery-nested-data:5; subquery/subquery-nested-data:29 |
| subquery/subquery-offset:4 | 2 | ERROR Spark SQL syntax is not supported yet: USING json | subquery/subquery-offset:5; subquery/subquery-offset:21 |
| union:12 | 2 | ERROR Getting analyzing error from line 1, column 37 to line 1, column 46. Detail message: [UNRESOLVED_ROUTINE] No matching function with si | union:13; union:14 |
| subquery/in-subquery/in-group-by:1 | 1 | ERROR Getting analyzing error from line 2, column 23 to line 2, column 31. Detail message: [UNRESOLVED_ROUTINE] No matching function with si | subquery/in-subquery/in-group-by:10 |
| subquery/in-subquery/not-in-group-by:1 | 1 | ERROR Getting analyzing error from line 2, column 25 to line 2, column 33. Detail message: [UNRESOLVED_ROUTINE] No matching function with si | subquery/in-subquery/not-in-group-by:5 |
| subquery/scalar-subquery/scalar-subquery-predicate:5 | 1 | ERROR Getting analyzing error from line 2, column 25 to line 2, column 33. Detail message: [UNRESOLVED_ROUTINE] No matching function with si | subquery/scalar-subquery/scalar-subquery-predicate:14 |
| subquery/scalar-subquery/scalar-subquery-predicate:6 | 1 | ERROR Getting analyzing error from line 2, column 26 to line 2, column 34. Detail message: [UNRESOLVED_ROUTINE] No matching function with si | subquery/scalar-subquery/scalar-subquery-predicate:15 |
| union:2 | 1 | ERROR Spark SQL syntax is not supported yet: USING json | union:15 |

### s42a P0 清单 (57 条, 30 簇)

| 簇 | 数量 | 建议归类 |
|---|---|---|
| rows differ: 1 != 2 | 6 | P0 缺陷（静默错值/结果不同） |
| rows differ: rows 1 != 0 | 6 | P0 缺陷（静默错值/结果不同） |
| rows differ: rows 3 != 0 | 6 | P0 缺陷（静默错值/结果不同） |
| rows differ: 1 != 3 | 4 | P0 缺陷（静默错值/结果不同） |
| rows differ: columns 4 != 3 | 3 | P0 缺陷（静默错值/结果不同） |
| rows differ: rows 0 != 1 | 3 | P0 缺陷（静默错值/结果不同） |
| rows differ: 1 != NULL | 2 | P0 缺陷（静默错值/结果不同） |
| rows differ: NULL != 1 | 2 | P0 缺陷（静默错值/结果不同） |
| rows differ: rows 2 != 0 | 2 | P0 缺陷（静默错值/结果不同） |
| rows differ: rows 2 != 1 | 2 | P0 缺陷（静默错值/结果不同） |
| rows differ: rows 3 != 1 | 2 | P0 缺陷（静默错值/结果不同） |
| row order: 1.0 != 1 | 1 | P0 缺陷（静默错值/结果不同） |
| row order: 100 != 400 | 1 | P0 缺陷（静默错值/结果不同） |
| row order: 2 != 1 | 1 | P0 缺陷（静默错值/结果不同） |
| row order: 2.0 != 2 | 1 | P0 缺陷（静默错值/结果不同） |
| row order: one != three | 1 | P0 缺陷（静默错值/结果不同） |
| rows differ:  != 3 1 | 1 | P0 缺陷（静默错值/结果不同） |
| rows differ: 0 != 1 | 1 | P0 缺陷（静默错值/结果不同） |
| rows differ: 1 != 5 | 1 | P0 缺陷（静默错值/结果不同） |
| rows differ: 1 != 6 | 1 | P0 缺陷（静默错值/结果不同） |
| rows differ: 1 != 9 | 1 | P0 缺陷（静默错值/结果不同） |
| rows differ: 2 != 3 | 1 | P0 缺陷（静默错值/结果不同） |
| rows differ: 2 != 4 | 1 | P0 缺陷（静默错值/结果不同） |
| rows differ: 3 != 5 | 1 | P0 缺陷（静默错值/结果不同） |
| rows differ: NULL != 0 | 1 | P0 缺陷（静默错值/结果不同） |
| rows differ: columns 4 != 2 | 1 | P0 缺陷（静默错值/结果不同） |
| rows differ: rows 3 != 2 | 1 | P0 缺陷（静默错值/结果不同） |
| rows differ: rows 5 != 4 | 1 | P0 缺陷（静默错值/结果不同） |
| rows differ: rows 6 != 3 | 1 | P0 缺陷（静默错值/结果不同） |
| rows differ: true != 1 | 1 | P0 缺陷（静默错值/结果不同） |

#### s42a P0 簇: rows differ: 1 != 2 (6 条)

**s42a cte-legacy:6** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
WITH
  t AS (SELECT 1),
  t2 AS (
    WITH t AS (SELECT 2)
    SELECT * FROM t
  )
SELECT * FROM t2
~~~
Spark 期望原文:
~~~
1
~~~
SR 实际:
~~~
2
~~~

**s42a cte-legacy:7** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
WITH
  t(c) AS (SELECT 1),
  t2 AS (
    SELECT (
      SELECT max(c) FROM (
        WITH t(c) AS (SELECT 2)
        SELECT * FROM t
      )
    )
  )
SELECT * FROM t2
~~~
Spark 期望原文:
~~~
1
~~~
SR 实际:
~~~
2
~~~

**s42a cte-legacy:12** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
WITH t AS (SELECT 1)
SELECT (
  WITH t AS (SELECT 2)
  SELECT * FROM t
)
~~~
Spark 期望原文:
~~~
1
~~~
SR 实际:
~~~
2
~~~

**s42a cte-legacy:13** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
WITH t AS (SELECT 1)
SELECT (
  SELECT (
    WITH t AS (SELECT 2)
    SELECT * FROM t
  )
)
~~~
Spark 期望原文:
~~~
1
~~~
SR 实际:
~~~
2
~~~

**s42a cte-legacy:17** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
WITH
  abc AS (SELECT 1),
  t AS (
    WITH aBc AS (SELECT 2)
    SELECT * FROM aBC
  )
SELECT * FROM t
~~~
Spark 期望原文:
~~~
1
~~~
SR 实际:
~~~
2
~~~

**s42a cte-legacy:18** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
WITH abc AS (SELECT 1)
SELECT (
  WITH aBc AS (SELECT 2)
  SELECT * FROM aBC
)
~~~
Spark 期望原文:
~~~
1
~~~
SR 实际:
~~~
2
~~~

#### s42a P0 簇: rows differ: rows 1 != 0 (6 条)

**s42a cte-legacy:15** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
WITH t(c) AS (SELECT 1)
SELECT * FROM t
WHERE c IN (
  WITH t(c) AS (SELECT 2)
  SELECT * FROM t
)
~~~
Spark 期望原文:
~~~
1
~~~
SR 实际:
~~~

~~~

**s42a subquery/in-subquery/not-in-unit-tests-multi-column:6** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
SELECT *
FROM   m
WHERE  b = 1.0 -- Matches (null, 1.0)
       AND (a, b) NOT IN (SELECT *
                          FROM s
                          WHERE c = 2) -- Matches (2, 3.0)
~~~
Spark 期望原文:
~~~
NULL	1.0
~~~
SR 实际:
~~~

~~~

**s42a subquery/in-subquery/not-in-unit-tests-multi-column:8** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
SELECT *
FROM   m
WHERE  b = 5.0 -- Matches (4, 5.0)
       AND (a, b) NOT IN (SELECT *
                          FROM s
                          WHERE c = 2) -- Matches (2, 3.0)
~~~
Spark 期望原文:
~~~
4	5.0
~~~
SR 实际:
~~~

~~~

**s42a subquery/in-subquery/not-in-unit-tests-single-column:6** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
SELECT *
FROM   m
WHERE  b = 3.0 -- Only matches (2, 3.0)
       AND a NOT IN (SELECT c
                     FROM   s
                     WHERE  d = 7.0) -- Matches (6, 7.0)
~~~
Spark 期望原文:
~~~
2	3.0
~~~
SR 实际:
~~~

~~~

**s42a subquery/in-subquery/not-in-unit-tests-single-column:8** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
SELECT *
FROM   m
WHERE  b = 1.0 -- Only matches (null, 1.0)
       AND a NOT IN (SELECT c
                     FROM   s
                     WHERE  d = b + 10) -- Matches no row
~~~
Spark 期望原文:
~~~
NULL	1.0
~~~
SR 实际:
~~~

~~~

**s42a subquery/in-subquery/not-in-unit-tests-single-column:9** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
SELECT *
FROM   m
WHERE  b = 3.0 -- Only matches (2, 3.0)
       AND a NOT IN (SELECT c
                     FROM   s
                     WHERE  d = b + 10) -- Matches no row
~~~
Spark 期望原文:
~~~
2	3.0
~~~
SR 实际:
~~~

~~~

#### s42a P0 簇: rows differ: rows 3 != 0 (6 条)

**s42a subquery/in-subquery/in-joins:21** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
SELECT s1.id as id2 FROM s1
LEFT ANTI JOIN s2
ON s1.id = s2.id
AND s1.id IN (SELECT id FROM s3)
~~~
Spark 期望原文:
~~~
1
5
7
~~~
SR 实际:
~~~

~~~

**s42a subquery/in-subquery/in-subquery-in-join-condition:7** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
select * from x left join y on x1 = y1 and x2 IN (select z1 from z where z2 = x2) order by x1, x2, y1, y2
~~~
Spark 期望原文:
~~~
1	1	NULL	NULL
2	1	NULL	NULL
3	4	NULL	NULL
~~~
SR 实际:
~~~

~~~

**s42a subquery/in-subquery/in-subquery-in-join-condition:13** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
select * from x right join y on x1 = y1 and y2 IN (select z1 from z where z2 = y2) order by x1, x2, y1, y2
~~~
Spark 期望原文:
~~~
NULL	NULL	0	2
NULL	NULL	1	4
NULL	NULL	4	11
~~~
SR 实际:
~~~

~~~

**s42a subquery/in-subquery/in-subquery-in-join-condition:19** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
select * from x left anti join y on x1 = y1 and x2 IN (select z1 from z where z2 = x2) order by x1, x2
~~~
Spark 期望原文:
~~~
1	1
2	1
3	4
~~~
SR 实际:
~~~

~~~

**s42a subquery/in-subquery/in-subquery-in-join-condition:37** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
select * from x left join y on x1 = y1 and x2 IN (select z1 from z where z1 = x1) order by x1, x2, y1, y2
~~~
Spark 期望原文:
~~~
1	1	NULL	NULL
2	1	NULL	NULL
3	4	NULL	NULL
~~~
SR 实际:
~~~

~~~

**s42a subquery/in-subquery/not-in-unit-tests-single-column:7** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
SELECT *
FROM   m
WHERE a NOT IN (SELECT c
                FROM   s
                WHERE  d = b + 10) -- Matches no row
~~~
Spark 期望原文:
~~~
2	3.0
4	5.0
NULL	1.0
~~~
SR 实际:
~~~

~~~

#### s42a P0 簇: rows differ: 1 != 3 (4 条)

**s42a cte-legacy:14** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
WITH t AS (SELECT 1)
SELECT (
  WITH t AS (SELECT 2)
  SELECT (
    WITH t AS (SELECT 3)
    SELECT * FROM t
  )
)
~~~
Spark 期望原文:
~~~
1
~~~
SR 实际:
~~~
3
~~~

**s42a subquery/exists-subquery/exists-in-join-condition:41** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
select * from x left join y on x1 = y1 and exists (select * from z where z1 = x1) order by x1, x2, y1, y2
~~~
Spark 期望原文:
~~~
1	1	NULL	NULL
2	1	NULL	NULL
3	4	NULL	NULL
~~~
SR 实际:
~~~
3	4	NULL	NULL
~~~

**s42a subquery/in-subquery/in-joins:24** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
SELECT s1.id, s2.id AS id2 FROM s1
FULL OUTER JOIN s2
ON s1.id = s2.id
AND s1.id IN (SELECT id FROM s3)
~~~
Spark 期望原文:
~~~
1	NULL
3	3
5	NULL
7	NULL
9	9
NULL	1
NULL	4
NULL	6
~~~
SR 实际:
~~~
3	3
NULL	4
NULL	1
NULL	6
9	9
~~~

**s42a subquery/scalar-subquery/scalar-subquery-count-bug:7** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
select *, (select count(*) from r where l.a = r.c having count(*) <= 1) from l
~~~
Spark 期望原文:
~~~
1	2.0	0
1	2.0	0
2	1.0	NULL
2	1.0	NULL
3	3.0	1
6	NULL	1
NULL	5.0	0
NULL	NULL	0
~~~
SR 实际:
~~~
3	3.0	1
6	NULL	1
NULL	NULL	0
NULL	5.0	0
1	2.0	0
1	2.0	0
2	1.0	0
2	1.0	0
~~~

#### s42a P0 簇: rows differ: columns 4 != 3 (3 条)

**s42a using-join:4** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
SELECT nt1.*, nt2.* FROM nt1 left outer join nt2 using (k)
~~~
Spark 期望原文:
~~~
one	1	one	1
one	1	one	5
three	3	NULL	NULL
two	2	two	22
~~~
SR 实际:
~~~
three	3	NULL
two	2	22
one	1	1
one	1	5
~~~

**s42a using-join:18** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
SELECT nt1.*, nt2.* FROM nt1 right outer join nt2 using (k)
~~~
Spark 期望原文:
~~~
NULL	NULL	four	4
one	1	one	1
one	1	one	5
two	2	two	22
~~~
SR 实际:
~~~
1	one	1
1	one	5
2	two	22
NULL	four	4
~~~

**s42a using-join:34** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
SELECT nt1.*, nt2.* FROM nt1 inner join nt2 using (k)
~~~
Spark 期望原文:
~~~
one	1	one	1
one	1	one	5
two	2	two	22
~~~
SR 实际:
~~~
one	1	1
one	1	5
two	2	22
~~~

#### s42a P0 簇: rows differ: rows 0 != 1 (3 条)

**s42a grouping_set_grand_total_disabled:0** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
SELECT count(*) AS c FROM VALUES (1), (2), (3) AS t(k) WHERE k > 100 GROUP BY GROUPING SETS (())
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
0
~~~

**s42a grouping_set_grand_total_disabled:1** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
SELECT sum(v) AS total, avg(v) AS mean, max(v) AS hi, count(*) AS c
FROM VALUES (10), (20), (30) AS t(v) WHERE v > 100 GROUP BY GROUPING SETS (())
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
NULL	NULL	NULL	0
~~~

**s42a subquery/exists-subquery/exists-count-bug:4** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
select * from t1 where not exists (select count(*) from t2 where t2.c1 = t1.c1)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
1	2
~~~

#### s42a P0 簇: rows differ: 1 != NULL (2 条)

**s42a intersect-all:18** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
SELECT * FROM tab1
EXCEPT
SELECT * FROM tab2
UNION ALL
SELECT * FROM tab1
INTERSECT
SELECT * FROM tab2
~~~
Spark 期望原文:
~~~
1	2
2	3
NULL	NULL
~~~
SR 实际:
~~~
NULL	NULL
1	3
2	3
1	2
~~~

**s42a subquery/in-subquery/in-joins:30** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
SELECT s1.id, s2.id AS id2 FROM s1
FULL OUTER JOIN s2
ON s1.id = s2.id
AND s1.id NOT IN (SELECT id FROM s3)
~~~
Spark 期望原文:
~~~
1	1
3	NULL
5	NULL
7	NULL
9	NULL
NULL	3
NULL	4
NULL	6
NULL	9
~~~
SR 实际:
~~~
NULL	9
1	1
5	NULL
7	NULL
NULL	3
NULL	4
NULL	6
~~~

#### s42a P0 簇: rows differ: NULL != 1 (2 条)

**s42a subquery/exists-subquery/exists-in-join-condition:29** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
select * from x full outer join y on x1 = y1 and exists (select * from z where z2 = y2) order by x1, x2, y1, y2
~~~
Spark 期望原文:
~~~
NULL	NULL	0	2
NULL	NULL	1	4
NULL	NULL	4	11
1	1	NULL	NULL
2	1	NULL	NULL
3	4	NULL	NULL
~~~
SR 实际:
~~~
NULL	NULL	0	2
1	1	NULL	NULL
2	1	NULL	NULL
3	4	NULL	NULL
~~~

**s42a subquery/in-subquery/in-subquery-in-join-condition:25** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
select * from x full outer join y on x1 = y1 and y2 IN (select z1 from z where z2 = y2) order by x1, x2, y1, y2
~~~
Spark 期望原文:
~~~
NULL	NULL	0	2
NULL	NULL	1	4
NULL	NULL	4	11
1	1	NULL	NULL
2	1	NULL	NULL
3	4	NULL	NULL
~~~
SR 实际:
~~~
1	1	NULL	NULL
2	1	NULL	NULL
3	4	NULL	NULL
~~~

#### s42a P0 簇: rows differ: rows 2 != 0 (2 条)

**s42a subquery/exists-subquery/exists-count-bug:8** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
select * from t1 where
 (exists(select count(*) + 1 from t2 where t2.c1 = t1.c1) OR
 not exists(select count(*) - 1 from t2 where t2.c1 = t1.c1)) AND
 exists(select count(*) from t2 where t2.c1 = t1.c2)
~~~
Spark 期望原文:
~~~
0	1
1	2
~~~
SR 实际:
~~~

~~~

**s42a subquery/exists-subquery/exists-count-bug:9** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
select * from t1 where exists (select count(*) from t2 where t1.c1 = 100)
~~~
Spark 期望原文:
~~~
0	1
1	2
~~~
SR 实际:
~~~

~~~

#### s42a P0 簇: rows differ: rows 2 != 1 (2 条)

**s42a subquery/exists-subquery/exists-count-bug:3** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
select * from t1 where exists (select count(*) from t2 where t2.c1 = t1.c1)
~~~
Spark 期望原文:
~~~
0	1
1	2
~~~
SR 实际:
~~~
0	1
~~~

**s42a subquery/exists-subquery/exists-in-join-condition:23** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
select * from x left anti join y on x1 = y1 and exists (select * from z where z2 = x2) order by x1, x2
~~~
Spark 期望原文:
~~~
2	1
3	4
~~~
SR 实际:
~~~
2	1
~~~

#### s42a P0 簇: rows differ: rows 3 != 1 (2 条)

**s42a subquery/exists-subquery/exists-in-join-condition:13** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
select * from x right join y on x1 = y1 and exists (select * from z where z2 = y2) order by x1, x2, y1, y2
~~~
Spark 期望原文:
~~~
NULL	NULL	0	2
NULL	NULL	1	4
NULL	NULL	4	11
~~~
SR 实际:
~~~
NULL	NULL	0	2
~~~

**s42a subquery/exists-subquery/exists-in-join-condition:17** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
select * from x right join y on x1 = y1 and exists (select * from z where z2 = y2) order by x1, x2, y1, y2
~~~
Spark 期望原文:
~~~
NULL	NULL	0	2
NULL	NULL	1	4
NULL	NULL	4	11
~~~
SR 实际:
~~~
NULL	NULL	0	2
~~~

#### s42a P0 簇: row order: 1.0 != 1 (1 条)

**s42a order-by-nulls-ordering:13** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
select * from spark_10747_mix order by col1 nulls last, col5 nulls last
~~~
Spark 期望原文:
~~~
a	1	1.0	1.00	NULL
b	2	1.0	1.00	10.0
c	3	2.0	2.00	15.1
c	3	2.0	2.00	NULL
d	3	2.0	3.00	0.0
d	3	0.0	3.00	1.0
d	3	NULL	4.00	1.0
NULL	3	0.0	3.00	1.0
~~~
SR 实际:
~~~
a	1	1	1.00	NULL
b	2	1	1.00	10.0
c	3	2	2.00	15.1
c	3	2	2.00	NULL
d	3	2	3.00	0.0
d	3	NULL	4.00	1.0
d	3	0	3.00	1.0
NULL	3	0	3.00	1.0
~~~

#### s42a P0 簇: row order: 100 != 400 (1 条)

**s42a subquery/exists-subquery/exists-orderby-limit:4** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
SELECT id, 
       hiredate 
FROM   emp 
WHERE  EXISTS (SELECT dept.dept_id 
               FROM   dept 
               WHERE  emp.dept_id = dept.dept_id 
               ORDER  BY state) 
ORDER  BY hiredate DESC
~~~
Spark 期望原文:
~~~
800	2016-01-01
100	2005-01-01
100	2005-01-01
400	2005-01-01
200	2003-01-01
300	2002-01-01
~~~
SR 实际:
~~~
800	2016-01-01
400	2005-01-01
100	2005-01-01
100	2005-01-01
200	2003-01-01
300	2002-01-01
~~~

#### s42a P0 簇: row order: 2 != 1 (1 条)

**s42a order-by:4** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
SELECT b FROM testData GROUP BY a, b ORDER BY a
~~~
Spark 期望原文:
~~~
NULL
1
2
1
1
2
1
2
NULL
~~~
SR 实际:
~~~
NULL
1
1
2
1
2
2
NULL
1
~~~

#### s42a P0 簇: row order: 2.0 != 2 (1 条)

**s42a order-by-nulls-ordering:15** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
select * from spark_10747_mix order by col5 desc nulls first, col3 desc nulls last
~~~
Spark 期望原文:
~~~
c	3	2.0	2.00	NULL
a	1	1.0	1.00	NULL
c	3	2.0	2.00	15.1
b	2	1.0	1.00	10.0
d	3	0.0	3.00	1.0
NULL	3	0.0	3.00	1.0
d	3	NULL	4.00	1.0
d	3	2.0	3.00	0.0
~~~
SR 实际:
~~~
c	3	2	2.00	NULL
a	1	1	1.00	NULL
c	3	2	2.00	15.1
b	2	1	1.00	10.0
NULL	3	0	3.00	1.0
d	3	0	3.00	1.0
d	3	NULL	4.00	1.0
d	3	2	3.00	0.0
~~~

#### s42a P0 簇: row order: one != three (1 条)

**s42a having:15** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
SELECT k, sum(v) FROM hav GROUP BY k HAVING sum(v) > 2 ORDER BY avg(v)
~~~
Spark 期望原文:
~~~
one	6
three	3
~~~
SR 实际:
~~~
three	3
one	6
~~~

#### s42a P0 簇: rows differ:  != 3 1 (1 条)

**s42a group-by-alias:8** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
SELECT concat_ws(' ', a, b) FROM testData GROUP BY `concat_ws( , a, b)`
~~~
Spark 期望原文:
~~~

1
1 1
1 2
2 1
2 2
3
3 1
3 2
~~~
SR 实际:
~~~
3 1
3 2
1
1 2
2 1
2 2
3
1 1
~~~

#### s42a P0 簇: rows differ: 0 != 1 (1 条)

**s42a subquery/exists-subquery/exists-count-bug:6** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
select *, not exists (select count(*) from t2 where t2.c1 = t1.c1) from t1
~~~
Spark 期望原文:
~~~
0	1	false
1	2	false
~~~
SR 实际:
~~~
1	2	1
0	1	0
~~~

#### s42a P0 簇: rows differ: 1 != 5 (1 条)

**s42a subquery/in-subquery/in-joins:28** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
SELECT s1.id, s2.id AS id2 FROM s1
LEFT OUTER JOIN s2
ON s1.id = s2.id
AND s1.id NOT IN (SELECT id FROM s3)
~~~
Spark 期望原文:
~~~
1	1
3	NULL
5	NULL
7	NULL
9	NULL
~~~
SR 实际:
~~~
5	NULL
7	NULL
1	1
~~~

#### s42a P0 簇: rows differ: 1 != 6 (1 条)

**s42a subquery/scalar-subquery/scalar-subquery-count-bug:8** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
select *, (select count(*) from r where l.a = r.c having count(*) >= 2) from l
~~~
Spark 期望原文:
~~~
1	2.0	NULL
1	2.0	NULL
2	1.0	2
2	1.0	2
3	3.0	NULL
6	NULL	NULL
NULL	5.0	NULL
NULL	NULL	NULL
~~~
SR 实际:
~~~
6	NULL	0
3	3.0	0
1	2.0	0
1	2.0	0
NULL	NULL	0
NULL	5.0	0
2	1.0	2
2	1.0	2
~~~

#### s42a P0 簇: rows differ: 1 != 9 (1 条)

**s42a subquery/in-subquery/in-joins:22** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
SELECT s1.id, s2.id as id2 FROM s1
LEFT OUTER JOIN s2
ON s1.id = s2.id
AND s1.id IN (SELECT id FROM s3)
~~~
Spark 期望原文:
~~~
1	NULL
3	3
5	NULL
7	NULL
9	9
~~~
SR 实际:
~~~
9	9
3	3
~~~

#### s42a P0 簇: rows differ: 2 != 3 (1 条)

**s42a cte-legacy:8** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
WITH
  t AS (SELECT 1),
  t2 AS (
    WITH t AS (SELECT 2),
    t2 AS (
      WITH t AS (SELECT 3)
      SELECT * FROM t
    )
    SELECT * FROM t2
  )
SELECT * FROM t2
~~~
Spark 期望原文:
~~~
2
~~~
SR 实际:
~~~
3
~~~

#### s42a P0 簇: rows differ: 2 != 4 (1 条)

**s42a grouping_set:12** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
SELECT a + b, b, sum(c) FROM (VALUES (1,1,1),(2,2,2)) AS t(a,b,c) GROUP BY GROUPING SETS ( (a + b), (b + a), (b))
~~~
Spark 期望原文:
~~~
2	NULL	1
2	NULL	1
4	NULL	2
4	NULL	2
NULL	1	1
NULL	2	2
~~~
SR 实际:
~~~
4	NULL	2
NULL	1	1
NULL	NULL	1
2	NULL	1
NULL	2	2
NULL	NULL	2
~~~

#### s42a P0 簇: rows differ: 3 != 5 (1 条)

**s42a subquery/in-subquery/in-joins:27** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
SELECT s1.id AS id2 FROM s1
LEFT ANTI JOIN s2
ON s1.id = s2.id
AND s1.id NOT IN (SELECT id FROM s3)
~~~
Spark 期望原文:
~~~
3
5
7
9
~~~
SR 实际:
~~~
5
7
~~~

#### s42a P0 簇: rows differ: NULL != 0 (1 条)

**s42a subquery/scalar-subquery/scalar-subquery-select:43** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
SELECT c1, c2, (SELECT count(*) cnt FROM t1 t2 WHERE t1.c1 = t2.c1 HAVING cnt = 0) FROM t1
~~~
Spark 期望原文:
~~~
0	1	NULL
1	2	NULL
~~~
SR 实际:
~~~
0	1	0
1	2	0
~~~

#### s42a P0 簇: rows differ: columns 4 != 2 (1 条)

**s42a using-join:26** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
SELECT nt1.*, nt2.* FROM nt1 full outer join nt2 using (k)
~~~
Spark 期望原文:
~~~
NULL	NULL	four	4
one	1	one	1
one	1	one	5
three	3	NULL	NULL
two	2	two	22
~~~
SR 实际:
~~~
1	1
1	5
NULL	4
2	22
3	NULL
~~~

#### s42a P0 簇: rows differ: rows 3 != 2 (1 条)

**s42a subquery/exists-subquery/exists-in-join-condition:7** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
select * from x left join y on x1 = y1 and exists (select * from z where z2 = x2) order by x1, x2, y1, y2
~~~
Spark 期望原文:
~~~
1	1	1	4
2	1	NULL	NULL
3	4	NULL	NULL
~~~
SR 实际:
~~~
1	1	1	4
2	1	NULL	NULL
~~~

#### s42a P0 簇: rows differ: rows 5 != 4 (1 条)

**s42a subquery/exists-subquery/exists-in-join-condition:27** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
select * from x full outer join y on x1 = y1 and exists (select * from z where z2 = x2) order by x1, x2, y1, y2
~~~
Spark 期望原文:
~~~
NULL	NULL	0	2
NULL	NULL	4	11
1	1	1	4
2	1	NULL	NULL
3	4	NULL	NULL
~~~
SR 实际:
~~~
NULL	NULL	0	2
NULL	NULL	4	11
1	1	1	4
2	1	NULL	NULL
~~~

#### s42a P0 簇: rows differ: rows 6 != 3 (1 条)

**s42a subquery/in-subquery/in-subquery-in-join-condition:23** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
select * from x full outer join y on x1 = y1 and x2 IN (select z1 from z where z2 = x2) order by x1, x2, y1, y2
~~~
Spark 期望原文:
~~~
NULL	NULL	0	2
NULL	NULL	1	4
NULL	NULL	4	11
1	1	NULL	NULL
2	1	NULL	NULL
3	4	NULL	NULL
~~~
SR 实际:
~~~
NULL	NULL	0	2
NULL	NULL	1	4
NULL	NULL	4	11
~~~

#### s42a P0 簇: rows differ: true != 1 (1 条)

**s42a subquery/exists-subquery/exists-count-bug:5** — 建议归类: P0 缺陷（静默错值/结果不同）
语句:
~~~sql
select *, exists (select count(*) from t2 where t2.c1 = t1.c1) from t1
~~~
Spark 期望原文:
~~~
0	1	true
1	2	true
~~~
SR 实际:
~~~
0	1	1
1	2	0
~~~

### s42a P1 清单 (34 条, 9 簇)

| 簇 | 数量 | 建议归类 |
|---|---|---|
| spark error: AMBIGUOUS_ALIAS_IN_NESTED_CTE | 8 | P1 缺陷（应报错却执行） |
| spark error: UNSUPPORTED_EXPR_FOR_OPERATOR | 8 | P1 缺陷（应报错却执行） |
| spark error: UNRESOLVED_COLUMN.WITH_SUGGESTION | 6 | P1 缺陷（应报错却执行） |
| spark error: UNSUPPORTED_GROUPING_EXPRESSION | 4 | P1 缺陷（应报错却执行） |
| spark error: CAST_INVALID_INPUT | 3 | P1 缺陷（应报错却执行） |
| spark error: TABLE_OR_VIEW_NOT_FOUND | 2 | P1 缺陷（应报错却执行） |
| spark error: INVALID_AGGREGATE_FILTER.NOT_BOOLEAN | 1 | P1 缺陷（应报错却执行） |
| spark error: MISSING_GROUP_BY | 1 | P1 缺陷（应报错却执行） |
| spark error: UNRESOLVED_COLUMN.WITHOUT_SUGGESTION | 1 | P1 缺陷（应报错却执行） |

#### s42a P1 簇: spark error: AMBIGUOUS_ALIAS_IN_NESTED_CTE (8 条)

**s42a cte-nonlegacy:6** — 建议归类: P1 缺陷（应报错却执行）
语句:
~~~sql
WITH
  t AS (SELECT 1),
  t2 AS (
    WITH t AS (SELECT 2)
    SELECT * FROM t
  )
SELECT * FROM t2
~~~
Spark 期望原文:
~~~
ERROR AMBIGUOUS_ALIAS_IN_NESTED_CTE
~~~
SR 实际:
~~~
2
~~~

**s42a cte-nonlegacy:8** — 建议归类: P1 缺陷（应报错却执行）
语句:
~~~sql
WITH
  t AS (SELECT 1),
  t2 AS (
    WITH t AS (SELECT 2),
    t2 AS (
      WITH t AS (SELECT 3)
      SELECT * FROM t
    )
    SELECT * FROM t2
  )
SELECT * FROM t2
~~~
Spark 期望原文:
~~~
ERROR AMBIGUOUS_ALIAS_IN_NESTED_CTE
~~~
SR 实际:
~~~
3
~~~

**s42a cte-nonlegacy:12** — 建议归类: P1 缺陷（应报错却执行）
语句:
~~~sql
WITH t AS (SELECT 1)
SELECT (
  WITH t AS (SELECT 2)
  SELECT * FROM t
)
~~~
Spark 期望原文:
~~~
ERROR AMBIGUOUS_ALIAS_IN_NESTED_CTE
~~~
SR 实际:
~~~
2
~~~

**s42a cte-nonlegacy:13** — 建议归类: P1 缺陷（应报错却执行）
语句:
~~~sql
WITH t AS (SELECT 1)
SELECT (
  SELECT (
    WITH t AS (SELECT 2)
    SELECT * FROM t
  )
)
~~~
Spark 期望原文:
~~~
ERROR AMBIGUOUS_ALIAS_IN_NESTED_CTE
~~~
SR 实际:
~~~
2
~~~

**s42a cte-nonlegacy:14** — 建议归类: P1 缺陷（应报错却执行）
语句:
~~~sql
WITH t AS (SELECT 1)
SELECT (
  WITH t AS (SELECT 2)
  SELECT (
    WITH t AS (SELECT 3)
    SELECT * FROM t
  )
)
~~~
Spark 期望原文:
~~~
ERROR AMBIGUOUS_ALIAS_IN_NESTED_CTE
~~~
SR 实际:
~~~
3
~~~

**s42a cte-nonlegacy:15** — 建议归类: P1 缺陷（应报错却执行）
语句:
~~~sql
WITH t(c) AS (SELECT 1)
SELECT * FROM t
WHERE c IN (
  WITH t(c) AS (SELECT 2)
  SELECT * FROM t
)
~~~
Spark 期望原文:
~~~
ERROR AMBIGUOUS_ALIAS_IN_NESTED_CTE
~~~
SR 实际:
~~~

~~~

**s42a cte-nonlegacy:17** — 建议归类: P1 缺陷（应报错却执行）
语句:
~~~sql
WITH
  abc AS (SELECT 1),
  t AS (
    WITH aBc AS (SELECT 2)
    SELECT * FROM aBC
  )
SELECT * FROM t
~~~
Spark 期望原文:
~~~
ERROR AMBIGUOUS_ALIAS_IN_NESTED_CTE
~~~
SR 实际:
~~~
2
~~~

**s42a cte-nonlegacy:18** — 建议归类: P1 缺陷（应报错却执行）
语句:
~~~sql
WITH abc AS (SELECT 1)
SELECT (
  WITH aBc AS (SELECT 2)
  SELECT * FROM aBC
)
~~~
Spark 期望原文:
~~~
ERROR AMBIGUOUS_ALIAS_IN_NESTED_CTE
~~~
SR 实际:
~~~
2
~~~

#### s42a P1 簇: spark error: UNSUPPORTED_EXPR_FOR_OPERATOR (8 条)

**s42a window-with-aggregates:2** — 建议归类: P1 缺陷（应报错却执行）
语句:
~~~sql
SELECT
    col1 % 2 as parity,
  SUM(col1) as group_sum,
  SUM(SUM(col1)) OVER (PARTITION BY col1 % 2) as partition_sum
FROM VALUES (1, 10), (2, 20), (3, 30), (4, 40), (5, 50) AS t(col1, col2)
GROUP BY col1, col2, col1 % 2
ORDER BY SUM(col1), col1 % 2
~~~
Spark 期望原文:
~~~
ERROR UNSUPPORTED_EXPR_FOR_OPERATOR
~~~
SR 实际:
~~~
1	1	9
0	2	6
1	3	9
0	4	6
1	5	9
~~~

**s42a window-with-aggregates:4** — 建议归类: P1 缺陷（应报错却执行）
语句:
~~~sql
SELECT
    col1 * 2 as doubled_col1,
    col2 + col1 as sum_cols,
    COUNT(*) as cnt,
    SUM(COUNT(*)) OVER () as total_count
FROM VALUES (1, 10), (2, 20), (3, 30), (4, 40) AS t(col1, col2)
GROUP BY col1 * 2, col2 + col1, col1, col2
ORDER BY COUNT(*) DESC, col1 * 2
~~~
Spark 期望原文:
~~~
ERROR UNSUPPORTED_EXPR_FOR_OPERATOR
~~~
SR 实际:
~~~
2	11	1	4
4	22	1	4
6	33	1	4
8	44	1	4
~~~

**s42a window-with-aggregates:5** — 建议归类: P1 缺陷（应报错却执行）
语句:
~~~sql
SELECT
    col1,
    SUM(col2) as sum_col2,
    SUM(SUM(col2)) OVER (ORDER BY col1 ROWS BETWEEN 1 PRECEDING AND 1 FOLLOWING) as rolling_sum
FROM VALUES (1, 5), (2, 10), (3, 15), (4, 20), (5, 25) AS t(col1, col2)
GROUP BY col1, col2
ORDER BY SUM(col2), col1
~~~
Spark 期望原文:
~~~
ERROR UNSUPPORTED_EXPR_FOR_OPERATOR
~~~
SR 实际:
~~~
1	5	15
2	10	30
3	15	45
4	20	60
5	25	45
~~~

**s42a window-with-aggregates:6** — 建议归类: P1 缺陷（应报错却执行）
语句:
~~~sql
SELECT
    col1 / 10 as bucket,
    SUM(col1) as sum_col1,
    AVG(col2) as avg_col2,
    MIN(col1) OVER () as global_min,
    MAX(SUM(col1)) OVER (PARTITION BY col1 / 10) as bucket_max
FROM VALUES (15, 100), (25, 200), (35, 300), (45, 400), (55, 500) AS t(col1, col2)
GROUP BY col1 / 10, col1, col2
ORDER BY SUM(col1), AVG(col2)
~~~
Spark 期望原文:
~~~
ERROR UNSUPPORTED_EXPR_FOR_OPERATOR
~~~
SR 实际:
~~~
1.5	15	100	15	15
2.5	25	200	15	25
3.5	35	300	15	35
4.5	45	400	15	45
5.5	55	500	15	55
~~~

**s42a window-with-aggregates:8** — 建议归类: P1 缺陷（应报错却执行）
语句:
~~~sql
SELECT
    col1,
    col2 + 100 as adjusted_col2,
    COUNT(*) as cnt,
    AVG(COUNT(*)) OVER () as avg_count
FROM VALUES (1, 5), (1, 15), (2, 25), (2, 35), (3, 45) AS t(col1, col2)
GROUP BY col1, col2 + 100, col2
HAVING COUNT(*) >= 1
ORDER BY COUNT(*) DESC, col2 + 100
~~~
Spark 期望原文:
~~~
ERROR UNSUPPORTED_EXPR_FOR_OPERATOR
~~~
SR 实际:
~~~
1	105	1	1
1	115	1	1
2	125	1	1
2	135	1	1
3	145	1	1
~~~

**s42a window-with-aggregates:10** — 建议归类: P1 缺陷（应报错却执行）
语句:
~~~sql
SELECT
    col1 + col2 as sum_expr,
    COUNT(*) as cnt,
    PERCENT_RANK() OVER (ORDER BY COUNT(*)) as pct_rank,
    CUME_DIST() OVER (ORDER BY COUNT(*)) as cum_dist
FROM VALUES (1, 2), (3, 4), (5, 6), (7, 8) AS t(col1, col2)
GROUP BY col1 + col2, col1, col2
ORDER BY COUNT(*), col1 + col2
~~~
Spark 期望原文:
~~~
ERROR UNSUPPORTED_EXPR_FOR_OPERATOR
~~~
SR 实际:
~~~
3	1	0	1
7	1	0	1
11	1	0	1
15	1	0	1
~~~

**s42a window-with-aggregates:11** — 建议归类: P1 缺陷（应报错却执行）
语句:
~~~sql
SELECT
    COALESCE(col1, 0) as safe_col1,
    COUNT(col2) as non_null_count,
    SUM(COUNT(col2)) OVER () as total_non_null
FROM VALUES (1, 10), (NULL, 20), (3, NULL), (4, 40) AS t(col1, col2)
GROUP BY COALESCE(col1, 0), col1, col2
ORDER BY COUNT(col2) DESC, COALESCE(col1, 0)
~~~
Spark 期望原文:
~~~
ERROR UNSUPPORTED_EXPR_FOR_OPERATOR
~~~
SR 实际:
~~~
0	1	3
1	1	3
4	1	3
3	0	3
~~~

**s42a window-with-aggregates:12** — 建议归类: P1 缺陷（应报错却执行）
语句:
~~~sql
SELECT
    col1,
    col2,
    SUM(col1) as sum_col1,
    AVG(col2) as avg_col2,
    MAX(SUM(col1)) OVER () as max_sum_col1,
    MIN(AVG(col2)) OVER () as min_avg_col2
FROM VALUES (1, 100), (2, 200), (3, 300), (4, 400) AS t(col1, col2)
GROUP BY col1, col2
ORDER BY SUM(col1) + AVG(col2), col1, col2
~~~
Spark 期望原文:
~~~
ERROR UNSUPPORTED_EXPR_FOR_OPERATOR
~~~
SR 实际:
~~~
1	100	1	100	4	100
2	200	2	200	4	100
3	300	3	300	4	100
4	400	4	400	4	100
~~~

#### s42a P1 簇: spark error: UNRESOLVED_COLUMN.WITH_SUGGESTION (6 条)

**s42a group-by-alias:31** — 建议归类: P1 缺陷（应报错却执行）
语句:
~~~sql
SELECT a AS k, COUNT(b) FROM testData GROUP BY k
~~~
Spark 期望原文:
~~~
ERROR UNRESOLVED_COLUMN.WITH_SUGGESTION
~~~
SR 实际:
~~~
NULL	1
1	2
2	2
3	2
~~~

**s42a group-by-alias:33** — 建议归类: P1 缺陷（应报错却执行）
语句:
~~~sql
SELECT 1 AS col FROM testData GROUP BY `col`
~~~
Spark 期望原文:
~~~
ERROR UNRESOLVED_COLUMN.WITH_SUGGESTION
~~~
SR 实际:
~~~
1
~~~

**s42a window-with-aggregates:0** — 建议归类: P1 缺陷（应报错却执行）
语句:
~~~sql
SELECT
    SUM(col1) OVER () as window_sum
FROM VALUES (1, 2), (3, 4), (5, 6) AS t(col1, col2)
GROUP BY col1, col2 + 1
ORDER BY SUM(col1), col2 + 1
~~~
Spark 期望原文:
~~~
ERROR UNRESOLVED_COLUMN.WITH_SUGGESTION
~~~
SR 实际:
~~~
9
9
9
~~~

**s42a window-with-aggregates:1** — 建议归类: P1 缺陷（应报错却执行）
语句:
~~~sql
SELECT
    col1,
    col2 + 1 as computed_col,
    SUM(col1) OVER () as total_sum,
    AVG(col1) OVER () as avg_col1,
    COUNT(*) OVER () as row_count
FROM VALUES (10, 20), (30, 40), (50, 60), (70, 80) AS t(col1, col2)
GROUP BY col1, col2 + 1
ORDER BY SUM(col1) DESC, col2 + 1 ASC
~~~
Spark 期望原文:
~~~
ERROR UNRESOLVED_COLUMN.WITH_SUGGESTION
~~~
SR 实际:
~~~
70	81	160	40	4
50	61	160	40	4
30	41	160	40	4
10	21	160	40	4
~~~

**s42a window-with-aggregates:3** — 建议归类: P1 缺陷（应报错却执行）
语句:
~~~sql
SELECT
    col1,
    MAX(col2) as max_col2,
    ROW_NUMBER() OVER (ORDER BY MAX(col2)) as rn,
    RANK() OVER (ORDER BY MAX(col2)) as rnk
FROM VALUES (1, 100), (2, 200), (1, 150), (2, 250) AS t(col1, col2)
GROUP BY col1
ORDER BY MAX(col2), col1
~~~
Spark 期望原文:
~~~
ERROR UNRESOLVED_COLUMN.WITH_SUGGESTION
~~~
SR 实际:
~~~
1	150	1	1
2	250	2	2
~~~

**s42a window-with-aggregates:9** — 建议归类: P1 缺陷（应报错却执行）
语句:
~~~sql
SELECT
    col1,
    MAX(col2) as max_col2,
    LAG(MAX(col2)) OVER (ORDER BY col1) as prev_max,
    LEAD(MAX(col2)) OVER (ORDER BY col1) as next_max
FROM VALUES (10, 100), (20, 200), (30, 300), (40, 400) AS t(col1, col2)
GROUP BY col1
ORDER BY MAX(col2), col1
~~~
Spark 期望原文:
~~~
ERROR UNRESOLVED_COLUMN.WITH_SUGGESTION
~~~
SR 实际:
~~~
10	100	NULL	200
20	200	100	300
30	300	200	400
40	400	300	NULL
~~~

#### s42a P1 簇: spark error: UNSUPPORTED_GROUPING_EXPRESSION (4 条)

**s42a grouping_set:33** — 建议归类: P1 缺陷（应报错却执行）
语句:
~~~sql
SELECT count(*) AS c FROM VALUES (1), (2), (3) AS t(k) GROUP BY GROUPING SETS ((), ()) HAVING grouping_id() = 0
~~~
Spark 期望原文:
~~~
ERROR UNSUPPORTED_GROUPING_EXPRESSION
~~~
SR 实际:
~~~
3
3
~~~

**s42a grouping_set:34** — 建议归类: P1 缺陷（应报错却执行）
语句:
~~~sql
SELECT count(*) AS c FROM VALUES (1), (2), (3) AS t(k) GROUP BY GROUPING SETS ((), ()) ORDER BY grouping_id()
~~~
Spark 期望原文:
~~~
ERROR UNSUPPORTED_GROUPING_EXPRESSION
~~~
SR 实际:
~~~
3
3
~~~

**s42a grouping_set_grand_total_disabled:6** — 建议归类: P1 缺陷（应报错却执行）
语句:
~~~sql
SELECT count(*) AS c FROM VALUES (1), (2), (3) AS t(k) GROUP BY GROUPING SETS ((), ()) HAVING grouping_id() = 0
~~~
Spark 期望原文:
~~~
ERROR UNSUPPORTED_GROUPING_EXPRESSION
~~~
SR 实际:
~~~
3
3
~~~

**s42a grouping_set_grand_total_disabled:7** — 建议归类: P1 缺陷（应报错却执行）
语句:
~~~sql
SELECT count(*) AS c FROM VALUES (1), (2), (3) AS t(k) GROUP BY GROUPING SETS ((), ()) ORDER BY grouping_id()
~~~
Spark 期望原文:
~~~
ERROR UNSUPPORTED_GROUPING_EXPRESSION
~~~
SR 实际:
~~~
3
3
~~~

#### s42a P1 簇: spark error: CAST_INVALID_INPUT (3 条)

**s42a union:4** — 建议归类: P1 缺陷（应报错却执行）
语句:
~~~sql
SELECT *
FROM   (SELECT * FROM t1 where c1 = 1
        UNION ALL
        SELECT * FROM t2
        UNION ALL
        SELECT * FROM t2)
~~~
Spark 期望原文:
~~~
ERROR CAST_INVALID_INPUT
~~~
SR 实际:
~~~
1.0	a
1.0	1
2.0	4
1.0	1
2.0	4
~~~

**s42a union:10** — 建议归类: P1 缺陷（应报错却执行）
语句:
~~~sql
SELECT map(1, 2), 'str'
UNION ALL
SELECT map(1, 2, 3, NULL), 1
~~~
Spark 期望原文:
~~~
ERROR CAST_INVALID_INPUT
~~~
SR 实际:
~~~
{1:2}	str
{1:2,3:null}	1
~~~

**s42a union:11** — 建议归类: P1 缺陷（应报错却执行）
语句:
~~~sql
SELECT array(1, 2), 'str'
UNION ALL
SELECT array(1, 2, 3, NULL), 1
~~~
Spark 期望原文:
~~~
ERROR CAST_INVALID_INPUT
~~~
SR 实际:
~~~
[1,2]	str
[1,2,3,null]	1
~~~

#### s42a P1 簇: spark error: TABLE_OR_VIEW_NOT_FOUND (2 条)

**s42a cte-legacy:19** — 建议归类: P1 缺陷（应报错却执行）
语句:
~~~sql
WITH
  t1 AS (SELECT 1),
  t2 AS (
    WITH t3 AS (
      SELECT * FROM t1
    )
    SELECT * FROM t3
  )
SELECT * FROM t2
~~~
Spark 期望原文:
~~~
ERROR TABLE_OR_VIEW_NOT_FOUND
~~~
SR 实际:
~~~
1
~~~

**s42a cte-legacy:21** — 建议归类: P1 缺陷（应报错却执行）
语句:
~~~sql
WITH cte_outer AS (
  SELECT 1
)
SELECT * FROM (
  WITH cte_inner AS (
    SELECT * FROM (
      WITH cte_inner_inner AS (
        SELECT * FROM cte_outer
      )
      SELECT * FROM cte_inner_inner
    )
  )
  SELECT * FROM cte_inner
)
~~~
Spark 期望原文:
~~~
ERROR TABLE_OR_VIEW_NOT_FOUND
~~~
SR 实际:
~~~
1
~~~

#### s42a P1 簇: spark error: INVALID_AGGREGATE_FILTER.NOT_BOOLEAN (1 条)

**s42a group-by-filter:78** — 建议归类: P1 缺陷（应报错却执行）
语句:
~~~sql
SELECT sum(num1) FILTER (WHERE str) FROM FilterExpressionTestData
~~~
Spark 期望原文:
~~~
ERROR INVALID_AGGREGATE_FILTER.NOT_BOOLEAN
~~~
SR 实际:
~~~
NULL
~~~

#### s42a P1 簇: spark error: MISSING_GROUP_BY (1 条)

**s42a grouping_set:16** — 建议归类: P1 缺陷（应报错却执行）
语句:
~~~sql
SELECT c1 FROM (values (1,2), (3,2)) t(c1, c2) GROUP BY GROUPING SETS (())
~~~
Spark 期望原文:
~~~
ERROR MISSING_GROUP_BY
~~~
SR 实际:
~~~
1
3
~~~

#### s42a P1 簇: spark error: UNRESOLVED_COLUMN.WITHOUT_SUGGESTION (1 条)

**s42a group-by-alias:32** — 建议归类: P1 缺陷（应报错却执行）
语句:
~~~sql
SELECT 1 GROUP BY `1`
~~~
Spark 期望原文:
~~~
ERROR UNRESOLVED_COLUMN.WITHOUT_SUGGESTION
~~~
SR 实际:
~~~
1
~~~

### s42a P2 清单 (435 条, 50 簇)

| 簇 | 数量 | 建议归类 |
|---|---|---|
| dialect error: Column ? cannot be resolved. | 148 | P2 缺陷（列解析/作用域） |
| dialect error: ERROR Not support the subquery! | 27 | P2 缺陷（相关/标量子查询支持） |
| dialect error: EXCEPT does not support ALL qualifier. | 26 | P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported） |
| dialect error: [UNRESOLVED_ROUTINE] No matching function with signature: float(int(N)). | 26 | P2 缺陷（类型构造函数；N3 已派审计代理修） |
| dialect error: INTERSECT does not support ALL qualifier. | 23 | P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported） |
| dialect error: [PARSE_SYNTAX_ERROR] Syntax error at or near ? (mismatched input ? expecting {<EOF>, ?}). | 15 | P2（4.2 新语法 APPROX NEAREST，需评估实现/unsupported） |
| dialect error: ERROR Unknown error | 13 | P2 缺陷（按簇分诊） |
| dialect error: No matching function with signature: float(decimal(N, N)).. | 13 | P2 缺陷（类型构造函数；N3 已派审计代理修） |
| dialect error: Unsupported correlated in predicate subquery with grouping or aggregation. | 12 | P2 缺陷（相关/标量子查询支持） |
| dialect error: Not support const value quantified comparison with a correlated subquery. | 9 | P2 缺陷（相关/标量子查询支持） |
| dialect error: Column ? is ambiguous. | 7 | P2 缺陷（歧义列/别名解析） |
| dialect error: Join condition is missing for FULLOUTER JOIN. | 7 | P2 缺陷（无 ON 条件 JOIN 语义） |
| dialect error: ? must be an aggregate expression or appear in GROUP BY clause. | 6 | P2 缺陷（GROUP BY/聚合检查） |
| dialect error: ORDER BY position N is not in select list. | 6 | P2 缺陷（ORDER BY 序号） |
| dialect error: RANGE is only supported with both the lower and upper bounds UNBOUNDED or one UNBOUNDED and the othe | 6 | P2 缺陷（窗口 RANGE 边界） |
| dialect error: ERROR Only support use correlated columns in the where clause of subqueries | 5 | P2 缺陷（相关/标量子查询支持） |
| dialect error: ERROR only found column statistics: {N: dept_id, N: dept_name, N: state}, but missing statistic of c | 5 | P2 缺陷（按簇分诊） |
| dialect error: HAVING clause must evaluate to a boolean: actual type BIGINT. | 5 | P2 缺陷（HAVING 布尔语义） |
| dialect error: Join condition is missing for LEFTSEMI JOIN. | 5 | P2 缺陷（无 ON 条件 JOIN 语义） |
| dialect error: Join condition is missing for RIGHT JOIN. | 5 | P2 缺陷（无 ON 条件 JOIN 语义） |
| dialect error: Not support Non-EQ correlated predicate in correlated subquery. | 5 | P2 缺陷（相关/标量子查询支持） |
| dialect error: Not support exists correlation subquery with Non-EQ predicate. | 5 | P2 缺陷（子查询/SQL 支持缺口） |
| dialect error: WHERE clause cannot contain aggregations. | 4 | P2 缺陷（按簇分诊） |
| dialect error: cannot subscript type VARCHAR because it is not an array or a map or a struct. | 4 | P2 缺陷（按簇分诊） |
| dialect error: Join condition is missing for LEFTANTI JOIN. | 3 | P2 缺陷（无 ON 条件 JOIN 语义） |
| dialect error: Join condition is missing for LEFTOUTER JOIN. | 3 | P2 缺陷（无 ON 条件 JOIN 语义） |
| dialect error: Join condition is missing for RIGHTOUTER JOIN. | 3 | P2 缺陷（无 ON 条件 JOIN 语义） |
| dialect error: Map key doesn't support type: ARRAY<INT>. | 3 | P2 缺陷（按簇分诊） |
| dialect error: Map key doesn't support type: struct<? int(N)>. | 3 | P2 缺陷（按簇分诊） |
| dialect error: ORDER BY clause cannot contain subquery. | 3 | P2 缺陷（按簇分诊） |
| dialect error: [PARSE_SYNTAX_ERROR] Syntax error at or near ? (missing ? at ?). | 3 | P2 缺陷（语法/解析） |
| dialect error: [UNRESOLVED_ROUTINE] No matching function with signature: decimal(int(N)). | 3 | P2 缺陷（类型构造函数；N3 已派审计代理修） |
| dialect error: Data type of first column cannot be MAP<INT,INT>. | 2 | P2 缺陷（按簇分诊） |
| dialect error: Join condition is missing for LEFT JOIN. | 2 | P2 缺陷（无 ON 条件 JOIN 语义） |
| dialect error: No matching function with signature: double(decimal(N, N)).. | 2 | P2 缺陷（类型构造函数；N3 已派审计代理修） |
| dialect error: Not unique table/alias: ?. | 2 | P2 缺陷（按簇分诊） |
| dialect error: ORDER BY clause cannot contain grouping. | 2 | P2 缺陷（按簇分诊） |
| dialect error: [UNRESOLVED_ROUTINE] No matching function with signature: max(struct<? int(N)>). | 2 | P2 缺陷（类型构造函数；N3 已派审计代理修） |
| dialect error: 'CAST(coalesce(EXISTS (SELECT sqltest_replay_s42a_subquery_exists_subquery_exists_aggregat.EMP.id FR | 1 | P2 缺陷（按簇分诊） |
| dialect error: 'EXISTS (SELECT sqltest_replay_s42a_subquery_resolution_edge_cases.t1.col1 FROM sqltest_replay_s42a_ | 1 | P2 缺陷（按簇分诊） |
| dialect error: 'N IN ((SELECT sqltest_replay_s42a_subquery_resolution_edge_cases.t1.col1 FROM sqltest_replay_s42a_s | 1 | P2 缺陷（按簇分诊） |
| dialect error: ? must | 1 | P2 缺陷（按簇分诊） |
| dialect error: Group by position -N is not in select list. | 1 | P2 缺陷（按簇分诊） |
| dialect error: HAVING clause cannot contain grouping. | 1 | P2 缺陷（按簇分诊） |
| dialect error: The value expression of a PRECEDING/FOLLOWING clause of a RANGE window must be implicitly convertabl | 1 | P2 缺陷（按簇分诊） |
| dialect error: Unknown table ?. | 1 | P2/tool（测试引用库/表，fixture 跳过） |
| dialect error: [CREATE_PERMANENT_VIEW_WITHOUT_ALIAS] Not allowed to create the permanent view ?.?.? without explici | 1 | P2 缺陷（按簇分诊） |
| dialect error: [UNRESOLVED_ROUTINE] No matching function with signature: double(varchar). | 1 | P2 缺陷（类型构造函数；N3 已派审计代理修） |
| dialect error: [UNRESOLVED_ROUTINE] No matching function with signature: first_value_if(int(N), boolean). | 1 | P2 缺陷（类型构造函数；N3 已派审计代理修） |
| dialect error: cannot combine ? in select list with GROUP BY: *. | 1 | P2 缺陷（按簇分诊） |

#### s42a P2 簇: dialect error: Column ? cannot be resolved. (148 条)

**s42a cte:31** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select
  (WITH q AS (select T.x) select * from q)
from (select 1 x, 2 y) T
~~~
Spark 期望原文:
~~~
1
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`T`.`x`' cannot be resolved.
~~~

**s42a cte:46** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT * FROM (
  WITH cte1 AS (SELECT * FROM t4) SELECT cte1.col1 FROM t4 JOIN cte1 USING (col1)
)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`cte1`.`col1`' cannot be resolved.
~~~

**s42a cte:47** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT * FROM (
  WITH cte1 AS (SELECT * FROM t4) SELECT t4.col1 FROM cte1 JOIN t4 USING (col1)
)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`t4`.`col1`' cannot be resolved.
~~~

**s42a group-analytics:24** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT course, year, grouping__id FROM courseSales GROUP BY CUBE(course, year) ORDER BY grouping__id, course, year
~~~
Spark 期望原文:
~~~
Java	2012	0
Java	2013	0
dotNET	2012	0
dotNET	2013	0
Java	NULL	1
dotNET	NULL	1
NULL	2012	2
NULL	2013	2
NULL	NULL	3
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'grouping__id' cannot be resolved.
~~~

**s42a group-analytics:28** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT course, year FROM courseSales GROUP BY CUBE(course, year) HAVING grouping__id > 0
~~~
Spark 期望原文:
~~~
Java	NULL
NULL	2012
NULL	2013
NULL	NULL
dotNET	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'grouping__id' cannot be resolved.
~~~

**s42a group-analytics:33** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT course, year FROM courseSales GROUP BY CUBE(course, year) ORDER BY grouping__id, course, year
~~~
Spark 期望原文:
~~~
Java	2012
Java	2013
dotNET	2012
dotNET	2013
Java	NULL
dotNET	NULL
NULL	2012
NULL	2013
NULL	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'grouping__id' cannot be resolved.
~~~

**s42a group-by:100** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT col1 FROM t1 GROUP BY ALL HAVING any_value(col2) = 'a'
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'ALL' cannot be resolved.
~~~

**s42a group-by-all:1** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select country, count(*) from data group by ALL
~~~
Spark 期望原文:
~~~
China	2
Korea	1
UK	1
USA	3
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'ALL' cannot be resolved.
~~~

**s42a group-by-all:2** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select country, count(*) from data group by aLl
~~~
Spark 期望原文:
~~~
China	2
Korea	1
UK	1
USA	3
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'aLl' cannot be resolved.
~~~

**s42a group-by-all:5** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select country, city, count(*), sum(power) from data group by all
~~~
Spark 期望原文:
~~~
China	Hangzhou	1	14.0
China	Shanghai	1	15.0
Korea	Seoul	1	16.0
UK	London	1	17.0
USA	Berkeley	1	13.0
USA	San Francisco	2	23.0
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'all' cannot be resolved.
~~~

**s42a group-by-all:6** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select count(*), country, city, sum(power) from data group by all
~~~
Spark 期望原文:
~~~
1	China	Hangzhou	14.0
1	China	Shanghai	15.0
1	Korea	Seoul	16.0
1	UK	London	17.0
1	USA	Berkeley	13.0
2	USA	San Francisco	23.0
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'all' cannot be resolved.
~~~

**s42a group-by-all:7** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select country as con, count(*) from data group by all
~~~
Spark 期望原文:
~~~
China	2
Korea	1
UK	1
USA	3
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'all' cannot be resolved.
~~~

**s42a group-by-all:8** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select country, count(*) as cnt from data group by all
~~~
Spark 期望原文:
~~~
China	2
Korea	1
UK	1
USA	3
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'all' cannot be resolved.
~~~

**s42a group-by-all:9** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select upper(country), count(*) as powerup from data group by all
~~~
Spark 期望原文:
~~~
CHINA	2
KOREA	1
UK	1
USA	3
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'all' cannot be resolved.
~~~

**s42a group-by-all:10** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select country, sum(power) + 10 as powerup from data group by all
~~~
Spark 期望原文:
~~~
China	39.0
Korea	26.0
UK	27.0
USA	46.0
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'all' cannot be resolved.
~~~

**s42a group-by-all:11** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select country, city from data group by all
~~~
Spark 期望原文:
~~~
China	Hangzhou
China	Shanghai
Korea	Seoul
UK	London
USA	Berkeley
USA	San Francisco
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'all' cannot be resolved.
~~~

**s42a group-by-all:12** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select con, powerup from
  (select country as con, sum(power) + 10 as powerup from data group by all)
~~~
Spark 期望原文:
~~~
China	39.0
Korea	26.0
UK	27.0
USA	46.0
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'all' cannot be resolved.
~~~

**s42a group-by-all:13** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select country, count(id) as cnt from data group by all having cnt > 1
~~~
Spark 期望原文:
~~~
China	2
USA	3
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'all' cannot be resolved.
~~~

**s42a group-by-all:14** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select count(id) from data group by all
~~~
Spark 期望原文:
~~~
7
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'all' cannot be resolved.
~~~

**s42a group-by-all:15** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select count(id + power / 2) * 3 from data group by all
~~~
Spark 期望原文:
~~~
21
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'all' cannot be resolved.
~~~

**s42a group-by-all:16** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select count(*) from (select * from data where country = "DNS") group by all
~~~
Spark 期望原文:
~~~
0
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'all' cannot be resolved.
~~~

**s42a group-by-all:19** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select country, (select count(*) from data) as cnt, count(id) as cnt_id from data group by all
~~~
Spark 期望原文:
~~~
China	7	2
Korea	7	1
UK	7	1
USA	7	3
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'all' cannot be resolved.
~~~

**s42a group-by-all:20** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select country, (select count(*) from data d1 where d1.country = d2.country), count(id) from data d2 group by all
~~~
Spark 期望原文:
~~~
China	2	2
Korea	1	1
UK	1	1
USA	3	3
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'all' cannot be resolved.
~~~

**s42a group-by-all:23** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT * FROM data GROUP BY ALL
~~~
Spark 期望原文:
~~~
China	Hangzhou	Wenchen	4	14.0
China	Shanghai	Shanghaiese	5	15.0
Korea	Seoul	Hyukjin	6	16.0
UK	London	Sean	7	17.0
USA	Berkeley	Xiao	3	13.0
USA	San Francisco	Matei	2	12.0
USA	San Francisco	Reynold	1	11.0
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'ALL' cannot be resolved.
~~~

**s42a group-by-all:24** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT 4 AS a, 5 AS b, 6 AS c, * FROM data GROUP BY ALL
~~~
Spark 期望原文:
~~~
4	5	6	China	Hangzhou	Wenchen	4	14.0
4	5	6	China	Shanghai	Shanghaiese	5	15.0
4	5	6	Korea	Seoul	Hyukjin	6	16.0
4	5	6	UK	London	Sean	7	17.0
4	5	6	USA	Berkeley	Xiao	3	13.0
4	5	6	USA	San Francisco	Matei	2	12.0
4	5	6	USA	San Francisco	Reynold	1	11.0
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'ALL' cannot be resolved.
~~~

**s42a group-by-all:25** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT *, 4 AS a, 5 AS b, 6 AS c FROM data GROUP BY ALL
~~~
Spark 期望原文:
~~~
China	Hangzhou	Wenchen	4	14.0	4	5	6
China	Shanghai	Shanghaiese	5	15.0	4	5	6
Korea	Seoul	Hyukjin	6	16.0	4	5	6
UK	London	Sean	7	17.0	4	5	6
USA	Berkeley	Xiao	3	13.0	4	5	6
USA	San Francisco	Matei	2	12.0	4	5	6
USA	San Francisco	Reynold	1	11.0	4	5	6
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'ALL' cannot be resolved.
~~~

**s42a group-by-all:26** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT 4 AS a, 5 AS b, *, 6 AS c FROM data GROUP BY ALL
~~~
Spark 期望原文:
~~~
4	5	China	Hangzhou	Wenchen	4	14.0	6
4	5	China	Shanghai	Shanghaiese	5	15.0	6
4	5	Korea	Seoul	Hyukjin	6	16.0	6
4	5	UK	London	Sean	7	17.0	6
4	5	USA	Berkeley	Xiao	3	13.0	6
4	5	USA	San Francisco	Matei	2	12.0	6
4	5	USA	San Francisco	Reynold	1	11.0	6
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'ALL' cannot be resolved.
~~~

**s42a group-by-all:27** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT (
  WITH cte AS (SELECT 1)
  SELECT * FROM cte
) AS subq1
FROM
  VALUES (1)
GROUP BY
  ALL
~~~
Spark 期望原文:
~~~
1
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'ALL' cannot be resolved.
~~~

**s42a group-by-all:28** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT (
  SELECT country FROM data LIMIT 1
) AS subq1
FROM
  VALUES (1)
GROUP BY
  ALL
~~~
Spark 期望原文:
~~~
USA
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'ALL' cannot be resolved.
~~~

**s42a group-by-all-duckdb:1** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT g, SUM(i) FROM integers GROUP BY ALL ORDER BY 1
~~~
Spark 期望原文:
~~~
0	3
1	3
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'ALL' cannot be resolved.
~~~

**s42a group-by-all-duckdb:2** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT g, SUM(i), COUNT(*), COUNT(i), SUM(g) FROM integers GROUP BY ALL ORDER BY 1
~~~
Spark 期望原文:
~~~
0	3	2	2	0
1	3	2	1	2
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'ALL' cannot be resolved.
~~~

**s42a group-by-all-duckdb:3** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT i%2, SUM(i), SUM(g) FROM integers GROUP BY ALL ORDER BY 1
~~~
Spark 期望原文:
~~~
NULL	NULL	1
0	2	0
1	4	1
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'ALL' cannot be resolved.
~~~

**s42a group-by-all-duckdb:4** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT (g+i)%2, SUM(i), SUM(g) FROM integers GROUP BY ALL ORDER BY 1
~~~
Spark 期望原文:
~~~
NULL	NULL	1
0	5	1
1	1	0
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'ALL' cannot be resolved.
~~~

**s42a group-by-all-duckdb:6** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT g, i, g%2, SUM(i), SUM(g) FROM integers GROUP BY ALL ORDER BY 1, 2, 3, 4
~~~
Spark 期望原文:
~~~
0	1	0	1	0
0	2	0	2	0
1	NULL	1	NULL	1
1	3	1	3	1
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'ALL' cannot be resolved.
~~~

**s42a group-by-all-duckdb:7** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT c0 FROM (SELECT 1 c0) t0 GROUP BY ALL HAVING c0>0
~~~
Spark 期望原文:
~~~
1
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'ALL' cannot be resolved.
~~~

**s42a group-by-all-duckdb:8** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT c0 FROM (SELECT 1 c0, 1 c1 UNION ALL SELECT 1, 2) t0 GROUP BY ALL ORDER BY c0
~~~
Spark 期望原文:
~~~
1
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'ALL' cannot be resolved.
~~~

**s42a group-by-all-mosha:1** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT 100 * SUM(i) + SUM(f) / COUNT(s) AS f1, i AS f2 FROM stuff GROUP BY ALL ORDER BY f2
~~~
Spark 期望原文:
~~~
8411.56000000000000000	42
133701.23450000000000000	1337
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'ALL' cannot be resolved.
~~~

**s42a group-by-all-mosha:2** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT i + 1 AS i1, COUNT(i - 2) ci, f / i AS fi, SUM(i + f) sif FROM stuff GROUP BY ALL ORDER BY 1, 3
~~~
Spark 期望原文:
~~~
43	1	0.232142857142857	51.7500
43	1	0.318333333333333	55.3700
1338	1	0.000923335826477	1338.2345
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'ALL' cannot be resolved.
~~~

**s42a group-by-all-mosha:3** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT i AS i, COUNT(i) ci, f AS f, SUM(i + f) sif FROM stuff GROUP BY ALL ORDER BY 1, i, 2, ci, 3, f, 4, sif
~~~
Spark 期望原文:
~~~
42	1	9.7500	51.7500
42	1	13.3700	55.3700
1337	1	1.2345	1338.2345
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'ALL' cannot be resolved.
~~~

**s42a group-by-all-mosha:4** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT i + 1, f / i, substring(s, 2, 3), extract(year from t), octet_length(d), size(a) FROM stuff
GROUP BY ALL ORDER BY 1, 3, 4, 5, 6, 2
~~~
Spark 期望原文:
~~~
43	0.232142857142857	ell	1970	5	3
43	0.318333333333333	est	1970	10	3
1338	0.000923335826477	h n	2000	4	3
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'ALL' cannot be resolved.
~~~

**s42a group-by-all-mosha:6** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT s AS s, COUNT(*) c FROM stuff GROUP BY ALL HAVING SUM(f) > 0 ORDER BY s
~~~
Spark 期望原文:
~~~
hello world	1
oh no	1
test	1
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'ALL' cannot be resolved.
~~~

**s42a group-by-all-mosha:7** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT SUM(i) si FROM stuff GROUP BY ALL HAVING si > 2
~~~
Spark 期望原文:
~~~
1421
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'ALL' cannot be resolved.
~~~

**s42a group-by-all-mosha:8** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT SUM(i) si FROM stuff GROUP BY ALL HAVING si < 2
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'ALL' cannot be resolved.
~~~

**s42a grouping_set:5** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT a, b FROM grouping GROUP BY GROUPING SETS (a, b, d + 1) ORDER BY `(d + 1)`
~~~
Spark 期望原文:
~~~
NULL	2
1	NULL
NULL	5
NULL	8
4	NULL
7	NULL
NULL	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '(d + 1)' cannot be resolved.
~~~

**s42a grouping_set:8** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT c1, c2, Sum(c3), grouping__id
FROM   (VALUES ('x', 'a', 10), ('y', 'b', 20) ) AS t (c1, c2, c3)
GROUP  BY GROUPING SETS ( ( c1 ), ( c2 ) )
HAVING GROUPING__ID > 1
~~~
Spark 期望原文:
~~~
NULL	a	10	2
NULL	b	20	2
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'grouping__id' cannot be resolved.
~~~

**s42a grouping_set:42** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT grouping__id, k1, k2, avg(v) FROM (VALUES (1,1,1),(2,2,2)) AS t(k1,k2,v) GROUP BY GROUPING SETS ((k1),(k1,k2),(k2,k1))
~~~
Spark 期望原文:
~~~
0	1	1	1.0
0	1	1	1.0
0	2	2	2.0
0	2	2	2.0
1	1	NULL	1.0
1	2	NULL	2.0
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'grouping__id' cannot be resolved.
~~~

**s42a having:19** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT sum(v) FROM hav GROUP BY ALL HAVING sum(ifnull(v, 1)) = 1
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'ALL' cannot be resolved.
~~~

**s42a having:21** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT v + 1 FROM hav GROUP BY ALL HAVING avg(try_add(v, 1)) = 1
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'ALL' cannot be resolved.
~~~

**s42a having:22** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT v + 1 FROM hav GROUP BY ALL HAVING avg(try_add(v, 1) + 1) = 1
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'ALL' cannot be resolved.
~~~

**s42a having:34** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT col1 AS alias
FROM values(named_struct('a', 1))
GROUP BY col1
HAVING (
    SELECT col1.a = 1
)
~~~
Spark 期望原文:
~~~
{"a":1}
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'col1' cannot be resolved.
~~~

**s42a having-and-order-by-recursive-type-name-resolution:0** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT 'a' AS col1 FROM VALUES (NAMED_STRUCT('a', 1)) t (col1) GROUP BY col1 ORDER BY col1.a
~~~
Spark 期望原文:
~~~
a
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`t`.`col1.a`' cannot be resolved.
~~~

**s42a having-and-order-by-recursive-type-name-resolution:2** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT 'a' AS col1 FROM VALUES (NAMED_STRUCT('a', 1)) t (col1) GROUP BY col1 HAVING col1.a > 0 ORDER BY col1.a
~~~
Spark 期望原文:
~~~
a
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`t`.`col1.a`' cannot be resolved.
~~~

**s42a having-and-order-by-recursive-type-name-resolution:3** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT NAMED_STRUCT('a', 1) AS col1 FROM VALUES ('a') t (col1) GROUP BY col1 ORDER BY col1.a
~~~
Spark 期望原文:
~~~
{"a":1}
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`col1`.`a`' cannot be resolved.
~~~

**s42a having-and-order-by-recursive-type-name-resolution:4** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT NAMED_STRUCT('a', 1) AS col1 FROM VALUES ('a') t (col1) GROUP BY col1 HAVING col1.a > 0
~~~
Spark 期望原文:
~~~
{"a":1}
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`col1`.`a`' cannot be resolved.
~~~

**s42a having-and-order-by-recursive-type-name-resolution:5** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT NAMED_STRUCT('a', 1) AS col1 FROM VALUES ('a') t (col1) GROUP BY col1 HAVING col1.a > 0 ORDER BY col1.a
~~~
Spark 期望原文:
~~~
{"a":1}
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`col1`.`a`' cannot be resolved.
~~~

**s42a having-and-order-by-recursive-type-name-resolution:6** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT NAMED_STRUCT('a', 1) AS col1 FROM VALUES (NAMED_STRUCT('a', 0)) t (col1) GROUP BY col1 ORDER BY col1.a
~~~
Spark 期望原文:
~~~
{"a":1}
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`t`.`col1.a`' cannot be resolved.
~~~

**s42a having-and-order-by-recursive-type-name-resolution:8** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT NAMED_STRUCT('a', 1) AS col1 FROM VALUES (NAMED_STRUCT('a', 0)) t (col1) GROUP BY col1 HAVING col1.a > 0 ORDER BY col1.a
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`t`.`col1.a`' cannot be resolved.
~~~

**s42a having-and-order-by-recursive-type-name-resolution:14** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT NAMED_STRUCT('a', NAMED_STRUCT('b', 1)) AS col1 FROM VALUES ('a') t (col1) GROUP BY col1 ORDER BY col1.a.b
~~~
Spark 期望原文:
~~~
{"a":{"b":1}}
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`col1`.`a`.`b`' cannot be resolved.
~~~

**s42a having-and-order-by-recursive-type-name-resolution:15** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT NAMED_STRUCT('a', NAMED_STRUCT('b', 1)) AS col1 FROM VALUES ('a') t (col1) GROUP BY col1 HAVING col1.a.b > 0
~~~
Spark 期望原文:
~~~
{"a":{"b":1}}
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`col1`.`a`.`b`' cannot be resolved.
~~~

**s42a having-and-order-by-recursive-type-name-resolution:16** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT NAMED_STRUCT('a', NAMED_STRUCT('b', 1)) AS col1 FROM VALUES ('a') t (col1) GROUP BY col1 HAVING col1.a.b > 0 ORDER BY col1.a.b
~~~
Spark 期望原文:
~~~
{"a":{"b":1}}
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`col1`.`a`.`b`' cannot be resolved.
~~~

**s42a having-and-order-by-recursive-type-name-resolution:24** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT named_struct('a',1) as col, col1
FROM values(named_struct('a',1))
ORDER BY col1.a
~~~
Spark 期望原文:
~~~
{"a":1}	{"a":1}
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'col1' cannot be resolved.
~~~

**s42a having-and-order-by-recursive-type-name-resolution:25** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT named_struct('a', 1) AS col1, col1
FROM values(named_struct('a', 1))
GROUP BY col1
HAVING col1.a > 0
~~~
Spark 期望原文:
~~~
{"a":1}	{"a":1}
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'col1' cannot be resolved.
~~~

**s42a having-and-order-by-recursive-type-name-resolution:30** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT NAMED_STRUCT('b', 1) AS col1 FROM VALUES (NAMED_STRUCT('a', 0)) t (col1) GROUP BY col1 ORDER BY col1.a
~~~
Spark 期望原文:
~~~
{"b":1}
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`t`.`col1.a`' cannot be resolved.
~~~

**s42a having-and-order-by-recursive-type-name-resolution:32** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT NAMED_STRUCT('b', 1) AS col1 FROM VALUES (NAMED_STRUCT('a', 0)) t (col1) GROUP BY col1 HAVING col1.a > 0 ORDER BY col1.a
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`t`.`col1.a`' cannot be resolved.
~~~

**s42a having-and-order-by-recursive-type-name-resolution:33** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT NAMED_STRUCT('b', 1) AS col1 FROM VALUES (NAMED_STRUCT('a', 0)) t (col1) GROUP BY col1 ORDER BY col1.b
~~~
Spark 期望原文:
~~~
{"b":1}
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`col1`.`b`' cannot be resolved.
~~~

**s42a having-and-order-by-recursive-type-name-resolution:34** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT NAMED_STRUCT('b', 1) AS col1 FROM VALUES (NAMED_STRUCT('a', 0)) t (col1) GROUP BY col1 HAVING col1.b > 0
~~~
Spark 期望原文:
~~~
{"b":1}
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`col1`.`b`' cannot be resolved.
~~~

**s42a having-and-order-by-recursive-type-name-resolution:35** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT NAMED_STRUCT('b', 1) AS col1 FROM VALUES (NAMED_STRUCT('a', 0)) t (col1) GROUP BY col1 HAVING col1.b > 0 ORDER BY col1.b
~~~
Spark 期望原文:
~~~
{"b":1}
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`col1`.`b`' cannot be resolved.
~~~

**s42a having-and-order-by-recursive-type-name-resolution:43** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT col1.nums[0] + col1.nums[1] AS sum_val
FROM VALUES (NAMED_STRUCT('nums', ARRAY(10, 20))) t (col1)
GROUP BY col1
HAVING col1.nums[0] + col1.nums[1] > 25
ORDER BY col1.nums[0]
~~~
Spark 期望原文:
~~~
30
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`t`.`col1.nums`' cannot be resolved.
~~~

**s42a having-and-order-by-recursive-type-name-resolution:44** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT NAMED_STRUCT('a', 1) AS col1 FROM VALUES (NULL) t (col1) GROUP BY col1 HAVING col1.a == 1
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`col1`.`a`' cannot be resolved.
~~~

**s42a order-by:5** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT col1 FROM VALUES (1, named_struct('f1', 1)) ORDER BY col2.f1
~~~
Spark 期望原文:
~~~
1
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`col2`.`f1`' cannot be resolved.
~~~

**s42a order-by:6** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT col1 FROM VALUES (1, named_struct('f1', named_struct('f2', 1))) ORDER BY col2.f1.f2
~~~
Spark 期望原文:
~~~
1
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`col2`.`f1`.`f2`' cannot be resolved.
~~~

**s42a order-by-alias:5** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT concat_ws(' ', a, b) FROM testData ORDER BY `concat_ws( , a, b)`
~~~
Spark 期望原文:
~~~

1
1 1
1 2
2 1
2 2
3
3 1
3 2
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'concat_ws( , a, b)' cannot be resolved.
~~~

**s42a order-by-alias:8** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT 1 ORDER BY `1`
~~~
Spark 期望原文:
~~~
1
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '1' cannot be resolved.
~~~

**s42a order-by-all:1** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select g from data order by all
~~~
Spark 期望原文:
~~~
0
0
1
1
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'all' cannot be resolved.
~~~

**s42a order-by-all:2** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select * from data order by all
~~~
Spark 期望原文:
~~~
0	1
0	2
1	NULL
1	3
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'all' cannot be resolved.
~~~

**s42a order-by-all:3** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select * from data order by aLl
~~~
Spark 期望原文:
~~~
0	1
0	2
1	NULL
1	3
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'aLl' cannot be resolved.
~~~

**s42a order-by-all:4** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select * from data order by all asc
~~~
Spark 期望原文:
~~~
0	1
0	2
1	NULL
1	3
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'all' cannot be resolved.
~~~

**s42a order-by-all:5** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select * from data order by all desc
~~~
Spark 期望原文:
~~~
1	3
1	NULL
0	2
0	1
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'all' cannot be resolved.
~~~

**s42a order-by-all:6** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select * from data order by all nulls first
~~~
Spark 期望原文:
~~~
0	1
0	2
1	NULL
1	3
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'all' cannot be resolved.
~~~

**s42a order-by-all:7** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select * from data order by all nulls last
~~~
Spark 期望原文:
~~~
0	1
0	2
1	3
1	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'all' cannot be resolved.
~~~

**s42a order-by-all:8** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select * from data order by all asc nulls first
~~~
Spark 期望原文:
~~~
0	1
0	2
1	NULL
1	3
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'all' cannot be resolved.
~~~

**s42a order-by-all:9** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select * from data order by all desc nulls first
~~~
Spark 期望原文:
~~~
1	NULL
1	3
0	2
0	1
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'all' cannot be resolved.
~~~

**s42a order-by-all:10** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select * from data order by all asc nulls last
~~~
Spark 期望原文:
~~~
0	1
0	2
1	3
1	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'all' cannot be resolved.
~~~

**s42a order-by-all:11** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select * from data order by all desc nulls last
~~~
Spark 期望原文:
~~~
1	3
1	NULL
0	2
0	1
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'all' cannot be resolved.
~~~

**s42a order-by-all:12** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select * from data union all select * from data order by all
~~~
Spark 期望原文:
~~~
0	1
0	1
0	2
0	2
1	NULL
1	NULL
1	3
1	3
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'all' cannot be resolved.
~~~

**s42a order-by-all:13** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select * from data union select * from data order by all
~~~
Spark 期望原文:
~~~
0	1
0	2
1	NULL
1	3
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'all' cannot be resolved.
~~~

**s42a order-by-all:14** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select * from data order by all limit 2
~~~
Spark 期望原文:
~~~
0	1
0	2
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'all' cannot be resolved.
~~~

**s42a subquery/in-subquery/in-count-bug:10** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select * from t1 where c1 in (select count(*) from t1 join t3 using (c1) where t3.c1 = t1.c2)
~~~
Spark 期望原文:
~~~
0	1
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`t3`.`c1`' cannot be resolved.
~~~

**s42a subquery/in-subquery/in-count-bug:11** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select * from t1 where c1 not in (select count(*) + 1 from t1 join t3 using (c1) where t3.c1 = t1.c2)
~~~
Spark 期望原文:
~~~
0	1
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`t3`.`c1`' cannot be resolved.
~~~

**s42a subquery/in-subquery/in-count-bug:18** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select * from t1 where c1 in (select count(*) from t1 join t3 using (c1) where t3.c1 = t1.c2)
~~~
Spark 期望原文:
~~~
0	1
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`t3`.`c1`' cannot be resolved.
~~~

**s42a subquery/in-subquery/in-count-bug:19** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select * from t1 where c1 not in (select count(*) + 1 from t1 join t3 using (c1) where t3.c1 = t1.c2)
~~~
Spark 期望原文:
~~~
0	1
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`t3`.`c1`' cannot be resolved.
~~~

**s42a subquery/scalar-subquery/nested-scalar-subquery-count-bug:5** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select ( select sum(cnt) from (select count(*) cnt from t2 where t1.a1 = t2.b1) ) a from t1 order by a desc
~~~
Spark 期望原文:
~~~
2
0
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s42a_subquery_scalar_subquery_nested_scalar_s`.`t1`.`a1`' cannot be resolved.
~~~

**s42a subquery/scalar-subquery/nested-scalar-subquery-count-bug:6** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select ( select count(*) from (select count(*) cnt from t2 where t1.a1 = t2.b1) ) a from t1 order by a desc
~~~
Spark 期望原文:
~~~
1
1
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s42a_subquery_scalar_subquery_nested_scalar_s`.`t1`.`a1`' cannot be resolved.
~~~

**s42a subquery/scalar-subquery/nested-scalar-subquery-count-bug:7** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select (
  select SUM(l.cnt + r.cnt)
  from (select count(*) cnt from t2 where t1.a1 = t2.b1 having cnt = 0) l
  join (select count(*) cnt from t3 where t1.a1 = t3.c1 having cnt = 0) r
  on l.cnt = r.cnt
) a from t1 order by a desc
~~~
Spark 期望原文:
~~~
0
NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s42a_subquery_scalar_subquery_nested_scalar_s`.`t1`.`a1`' cannot be resolved.
~~~

**s42a subquery/scalar-subquery/nested-scalar-subquery-count-bug:8** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
select (
  select sum(l.cnt + r.cnt)
  from (select count(*) cnt from t2 where t1.a1 = t2.b1) l
  join (select count(*) cnt from t3 where t1.a1 = t3.c1) r
  on l.cnt = r.cnt
) a from t1 order by a desc
~~~
Spark 期望原文:
~~~
4
0
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s42a_subquery_scalar_subquery_nested_scalar_s`.`t1`.`a1`' cannot be resolved.
~~~

**s42a subquery/scalar-subquery/scalar-subquery-predicate:3** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT pk, cv
FROM   p, c
WHERE  p.pk = c.ck
AND    c.cv = (SELECT max(avg)
               FROM   (SELECT   c1.cv, avg(c1.cv) avg
                       FROM     c c1
                       WHERE    c1.ck = p.pk
                       GROUP BY c1.cv))
~~~
Spark 期望原文:
~~~
1	1
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s42a_subquery_scalar_subquery_scalar_subquery`.`p`.`pk`' cannot be resolved.
~~~

**s42a subquery/scalar-subquery/scalar-subquery-set-op:3** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT t0a, (SELECT sum(c) FROM
  (SELECT t1c as c
  FROM   t1
  WHERE  t1a = t0a
  UNION ALL
  SELECT t2c as c
  FROM   t2
  WHERE  t2b = t0b)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	8
2	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s42a_subquery_scalar_subquery_scalar_subquery`.`t0`.`t0a`' cannot be resolved.
~~~

**s42a subquery/scalar-subquery/scalar-subquery-set-op:4** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT * FROM t0 WHERE t0a <
(SELECT sum(c) FROM
  (SELECT t1c as c
  FROM   t1
  WHERE  t1a = t0a
  UNION ALL
  SELECT t2c as c
  FROM   t2
  WHERE  t2b = t0b)
)
~~~
Spark 期望原文:
~~~
1	1
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s42a_subquery_scalar_subquery_scalar_subquery`.`t0`.`t0a`' cannot be resolved.
~~~

**s42a subquery/scalar-subquery/scalar-subquery-set-op:5** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT t0a, (SELECT sum(c) FROM
  (SELECT t1c as c
  FROM   t1
  WHERE  t1a = t0a
  UNION ALL
  SELECT t2c as c
  FROM   t2
  WHERE  t2a = t0a)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	8
2	7
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s42a_subquery_scalar_subquery_scalar_subquery`.`t0`.`t0a`' cannot be resolved.
~~~

**s42a subquery/scalar-subquery/scalar-subquery-set-op:6** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT t0a, (SELECT sum(c) FROM
  (SELECT t1c as c
  FROM   t1
  WHERE  t1a > t0a
  UNION ALL
  SELECT t2c as c
  FROM   t2
  WHERE  t2b <= t0b)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	5
2	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s42a_subquery_scalar_subquery_scalar_subquery`.`t0`.`t0a`' cannot be resolved.
~~~

**s42a subquery/scalar-subquery/scalar-subquery-set-op:7** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT t0a, (SELECT sum(t1c) FROM
  (SELECT t1c
  FROM   t1
  WHERE  t1a = t0a
  UNION ALL
  SELECT t2c
  FROM   t2
  WHERE  t2b = t0b)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	8
2	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s42a_subquery_scalar_subquery_scalar_subquery`.`t0`.`t0a`' cannot be resolved.
~~~

**s42a subquery/scalar-subquery/scalar-subquery-set-op:8** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT t0a, (SELECT sum(t1a + 3 * t1b + 5 * t1c) FROM
  (SELECT t1c as t1a, t1a as t1b, t0a as t1c
  FROM   t1
  WHERE  t1a = t0a
  UNION ALL
  SELECT t0a as t2b, t2c as t1a, t0b as t2c
  FROM   t2
  WHERE  t2b = t0b)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	32
2	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s42a_subquery_scalar_subquery_scalar_subquery`.`t0`.`t0a`' cannot be resolved.
~~~

**s42a subquery/scalar-subquery/scalar-subquery-set-op:9** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT t0a, (SELECT count(t1c) FROM
  (SELECT t1c
  FROM   t1
  WHERE  t1a = t0a
  UNION ALL
  SELECT t2c
  FROM   t2
  WHERE  t2b = t0b)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	2
2	0
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s42a_subquery_scalar_subquery_scalar_subquery`.`t0`.`t0a`' cannot be resolved.
~~~

**s42a subquery/scalar-subquery/scalar-subquery-set-op:10** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT t0a, (SELECT sum(d) FROM
  (SELECT t1a - t0a as d
  FROM   t1
  UNION ALL
  SELECT t2a - t0a as d
  FROM   t2)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	1
2	-2
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s42a_subquery_scalar_subquery_scalar_subquery`.`t0`.`t0a`' cannot be resolved.
~~~

**s42a subquery/scalar-subquery/scalar-subquery-set-op:12** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT t0a, (SELECT sum(c) FROM
  (SELECT t1c as c
  FROM   t1
  WHERE  t1a = t0a
  UNION DISTINCT
  SELECT t2c as c
  FROM   t2
  WHERE  t2b = t0b)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	8
2	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s42a_subquery_scalar_subquery_scalar_subquery`.`t0`.`t0a`' cannot be resolved.
~~~

**s42a subquery/scalar-subquery/scalar-subquery-set-op:13** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT * FROM t0 WHERE t0a <
(SELECT sum(c) FROM
  (SELECT t1c as c
  FROM   t1
  WHERE  t1a = t0a
  UNION DISTINCT
  SELECT t2c as c
  FROM   t2
  WHERE  t2b = t0b)
)
~~~
Spark 期望原文:
~~~
1	1
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s42a_subquery_scalar_subquery_scalar_subquery`.`t0`.`t0a`' cannot be resolved.
~~~

**s42a subquery/scalar-subquery/scalar-subquery-set-op:14** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT t0a, (SELECT sum(c) FROM
  (SELECT t1c as c
  FROM   t1
  WHERE  t1a = t0a
  UNION DISTINCT
  SELECT t2c as c
  FROM   t2
  WHERE  t2a = t0a)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	8
2	7
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s42a_subquery_scalar_subquery_scalar_subquery`.`t0`.`t0a`' cannot be resolved.
~~~

**s42a subquery/scalar-subquery/scalar-subquery-set-op:15** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT t0a, (SELECT sum(c) FROM
  (SELECT t1c as c
  FROM   t1
  WHERE  t1a > t0a
  UNION DISTINCT
  SELECT t2c as c
  FROM   t2
  WHERE  t2b <= t0b)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	5
2	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s42a_subquery_scalar_subquery_scalar_subquery`.`t0`.`t0a`' cannot be resolved.
~~~

**s42a subquery/scalar-subquery/scalar-subquery-set-op:16** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT t0a, (SELECT sum(t1c) FROM
  (SELECT t1c
  FROM   t1
  WHERE  t1a = t0a
  UNION DISTINCT
  SELECT t2c
  FROM   t2
  WHERE  t2b = t0b)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	8
2	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s42a_subquery_scalar_subquery_scalar_subquery`.`t0`.`t0a`' cannot be resolved.
~~~

**s42a subquery/scalar-subquery/scalar-subquery-set-op:17** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT t0a, (SELECT sum(t1a + 3 * t1b + 5 * t1c) FROM
  (SELECT t1c as t1a, t1a as t1b, t0a as t1c
  FROM   t1
  WHERE  t1a = t0a
  UNION DISTINCT
  SELECT t0a as t2b, t2c as t1a, t0b as t2c
  FROM   t2
  WHERE  t2b = t0b)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	32
2	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s42a_subquery_scalar_subquery_scalar_subquery`.`t0`.`t0a`' cannot be resolved.
~~~

**s42a subquery/scalar-subquery/scalar-subquery-set-op:18** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT t0a, (SELECT count(t1c) FROM
  (SELECT t1c
  FROM   t1
  WHERE  t1a = t0a
  UNION DISTINCT
  SELECT t2c
  FROM   t2
  WHERE  t2b = t0b)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	2
2	0
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s42a_subquery_scalar_subquery_scalar_subquery`.`t0`.`t0a`' cannot be resolved.
~~~

**s42a subquery/scalar-subquery/scalar-subquery-set-op:19** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT t0a, (SELECT sum(d) FROM
  (SELECT t1a - t0a as d
  FROM   t1
  UNION DISTINCT
  SELECT t2a - t0a as d
  FROM   t2)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	1
2	-1
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s42a_subquery_scalar_subquery_scalar_subquery`.`t0`.`t0a`' cannot be resolved.
~~~

**s42a subquery/scalar-subquery/scalar-subquery-set-op:30** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT t0a, (SELECT sum(c) FROM
  (SELECT t1c as c
  FROM   t1
  WHERE  t1a = t0a
  INTERSECT DISTINCT
  SELECT t2c as c
  FROM   t2
  WHERE  t2b = t0b)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	NULL
2	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s42a_subquery_scalar_subquery_scalar_subquery`.`t0`.`t0a`' cannot be resolved.
~~~

**s42a subquery/scalar-subquery/scalar-subquery-set-op:31** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT * FROM t0 WHERE t0a <
(SELECT sum(c) FROM
  (SELECT t1c as c
  FROM   t1
  WHERE  t1a = t0a
  INTERSECT DISTINCT
  SELECT t2c as c
  FROM   t2
  WHERE  t2b = t0b)
)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s42a_subquery_scalar_subquery_scalar_subquery`.`t0`.`t0a`' cannot be resolved.
~~~

**s42a subquery/scalar-subquery/scalar-subquery-set-op:32** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT t0a, (SELECT sum(c) FROM
  (SELECT t1c as c
  FROM   t1
  WHERE  t1a = t0a
  INTERSECT DISTINCT
  SELECT t2c as c
  FROM   t2
  WHERE  t2a = t0a)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	NULL
2	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s42a_subquery_scalar_subquery_scalar_subquery`.`t0`.`t0a`' cannot be resolved.
~~~

**s42a subquery/scalar-subquery/scalar-subquery-set-op:33** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT t0a, (SELECT sum(c) FROM
  (SELECT t1c as c
  FROM   t1
  WHERE  t1a > t0a
  INTERSECT DISTINCT
  SELECT t2c as c
  FROM   t2
  WHERE  t2b <= t0b)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	NULL
2	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s42a_subquery_scalar_subquery_scalar_subquery`.`t0`.`t0a`' cannot be resolved.
~~~

**s42a subquery/scalar-subquery/scalar-subquery-set-op:34** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT t0a, (SELECT sum(t1c) FROM
  (SELECT t1c
  FROM   t1
  WHERE  t1a = t0a
  INTERSECT DISTINCT
  SELECT t2c
  FROM   t2
  WHERE  t2b = t0b)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	NULL
2	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s42a_subquery_scalar_subquery_scalar_subquery`.`t0`.`t0a`' cannot be resolved.
~~~

**s42a subquery/scalar-subquery/scalar-subquery-set-op:35** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT t0a, (SELECT sum(t1a + 3 * t1b + 5 * t1c) FROM
  (SELECT t1c as t1a, t1a as t1b, t0a as t1c
  FROM   t1
  WHERE  t1a = t0a
  INTERSECT DISTINCT
  SELECT t0a as t2b, t2c as t1a, t0b as t2c
  FROM   t2
  WHERE  t2b = t0b)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	NULL
2	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s42a_subquery_scalar_subquery_scalar_subquery`.`t0`.`t0a`' cannot be resolved.
~~~

**s42a subquery/scalar-subquery/scalar-subquery-set-op:36** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT t0a, (SELECT count(t1c) FROM
  (SELECT t1c
  FROM   t1
  WHERE  t1a = t0a
  INTERSECT DISTINCT
  SELECT t2c
  FROM   t2
  WHERE  t2b = t0b)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	0
2	0
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s42a_subquery_scalar_subquery_scalar_subquery`.`t0`.`t0a`' cannot be resolved.
~~~

**s42a subquery/scalar-subquery/scalar-subquery-set-op:37** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT t0a, (SELECT sum(d) FROM
  (SELECT t1a - t0a as d
  FROM   t1
  INTERSECT DISTINCT
  SELECT t2a - t0a as d
  FROM   t2)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	0
2	-1
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s42a_subquery_scalar_subquery_scalar_subquery`.`t0`.`t0a`' cannot be resolved.
~~~

**s42a subquery/scalar-subquery/scalar-subquery-set-op:48** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT t0a, (SELECT sum(c) FROM
  (SELECT t1c as c
  FROM   t1
  WHERE  t1a = t0a
  EXCEPT DISTINCT
  SELECT t2c as c
  FROM   t2
  WHERE  t2b = t0b)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	3
2	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s42a_subquery_scalar_subquery_scalar_subquery`.`t0`.`t0a`' cannot be resolved.
~~~

**s42a subquery/scalar-subquery/scalar-subquery-set-op:49** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT * FROM t0 WHERE t0a <
(SELECT sum(c) FROM
  (SELECT t1c as c
  FROM   t1
  WHERE  t1a = t0a
  EXCEPT DISTINCT
  SELECT t2c as c
  FROM   t2
  WHERE  t2b = t0b)
)
~~~
Spark 期望原文:
~~~
1	1
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s42a_subquery_scalar_subquery_scalar_subquery`.`t0`.`t0a`' cannot be resolved.
~~~

**s42a subquery/scalar-subquery/scalar-subquery-set-op:50** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT t0a, (SELECT sum(c) FROM
  (SELECT t1c as c
  FROM   t1
  WHERE  t1a = t0a
  EXCEPT DISTINCT
  SELECT t2c as c
  FROM   t2
  WHERE  t2a = t0a)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	3
2	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s42a_subquery_scalar_subquery_scalar_subquery`.`t0`.`t0a`' cannot be resolved.
~~~

**s42a subquery/scalar-subquery/scalar-subquery-set-op:51** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT t0a, (SELECT sum(c) FROM
  (SELECT t1c as c
  FROM   t1
  WHERE  t1a > t0a
  EXCEPT DISTINCT
  SELECT t2c as c
  FROM   t2
  WHERE  t2b <= t0b)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	NULL
2	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s42a_subquery_scalar_subquery_scalar_subquery`.`t0`.`t0a`' cannot be resolved.
~~~

**s42a subquery/scalar-subquery/scalar-subquery-set-op:52** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT t0a, (SELECT sum(t1c) FROM
  (SELECT t1c
  FROM   t1
  WHERE  t1a = t0a
  EXCEPT DISTINCT
  SELECT t2c
  FROM   t2
  WHERE  t2b = t0b)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	3
2	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s42a_subquery_scalar_subquery_scalar_subquery`.`t0`.`t0a`' cannot be resolved.
~~~

**s42a subquery/scalar-subquery/scalar-subquery-set-op:53** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT t0a, (SELECT sum(t1a + 3 * t1b + 5 * t1c) FROM
  (SELECT t1c as t1a, t1a as t1b, t0a as t1c
  FROM   t1
  WHERE  t1a = t0a
  EXCEPT DISTINCT
  SELECT t0a as t2b, t2c as t1a, t0b as t2c
  FROM   t2
  WHERE  t2b = t0b)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	11
2	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s42a_subquery_scalar_subquery_scalar_subquery`.`t0`.`t0a`' cannot be resolved.
~~~

**s42a subquery/scalar-subquery/scalar-subquery-set-op:54** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT t0a, (SELECT count(t1c) FROM
  (SELECT t1c
  FROM   t1
  WHERE  t1a = t0a
  EXCEPT DISTINCT
  SELECT t2c
  FROM   t2
  WHERE  t2b = t0b)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	1
2	0
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s42a_subquery_scalar_subquery_scalar_subquery`.`t0`.`t0a`' cannot be resolved.
~~~

**s42a subquery/scalar-subquery/scalar-subquery-set-op:55** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT t0a, (SELECT sum(d) FROM
  (SELECT t1a - t0a as d
  FROM   t1
  EXCEPT DISTINCT
  SELECT t2a - t0a as d
  FROM   t2)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	NULL
2	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`sqltest_replay_s42a_subquery_scalar_subquery_scalar_subquery`.`t0`.`t0a`' cannot be resolved.
~~~

**s42a using-join:5** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT nt1.k, nt2.k FROM nt1 left outer join nt2 using (k)
~~~
Spark 期望原文:
~~~
one	one
one	one
three	NULL
two	two
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`nt2`.`k`' cannot be resolved.
~~~

**s42a using-join:6** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT k FROM (SELECT nt2.k FROM nt1 left outer join nt2 using (k))
~~~
Spark 期望原文:
~~~
NULL
one
one
two
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`nt2`.`k`' cannot be resolved.
~~~

**s42a using-join:7** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT nt2.k AS key FROM nt1 left outer join nt2 using (k) ORDER BY key
~~~
Spark 期望原文:
~~~
NULL
one
one
two
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`nt2`.`k`' cannot be resolved.
~~~

**s42a using-join:8** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT nt1.k, nt2.k FROM nt1 left outer join nt2 using (k) ORDER BY nt2.k
~~~
Spark 期望原文:
~~~
three	NULL
one	one
one	one
two	two
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`nt2`.`k`' cannot be resolved.
~~~

**s42a using-join:10** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT k, nt2.k FROM nt1 left outer join nt2 using (k)
~~~
Spark 期望原文:
~~~
one	one
one	one
three	NULL
two	two
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`nt2`.`k`' cannot be resolved.
~~~

**s42a using-join:19** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT nt1.k, nt2.k FROM nt1 right outer join nt2 using (k)
~~~
Spark 期望原文:
~~~
NULL	four
one	one
one	one
two	two
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`nt1`.`k`' cannot be resolved.
~~~

**s42a using-join:20** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT k FROM (SELECT nt1.k FROM nt1 right outer join nt2 using (k))
~~~
Spark 期望原文:
~~~
NULL
one
one
two
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`nt1`.`k`' cannot be resolved.
~~~

**s42a using-join:21** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT nt1.k AS key FROM nt1 right outer join nt2 using (k) ORDER BY key
~~~
Spark 期望原文:
~~~
NULL
one
one
two
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`nt1`.`k`' cannot be resolved.
~~~

**s42a using-join:22** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT k, nt1.k FROM nt1 right outer join nt2 using (k)
~~~
Spark 期望原文:
~~~
four	NULL
one	one
one	one
two	two
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`nt1`.`k`' cannot be resolved.
~~~

**s42a using-join:27** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT nt1.k, nt2.k FROM nt1 full outer join nt2 using (k)
~~~
Spark 期望原文:
~~~
NULL	four
one	one
one	one
three	NULL
two	two
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`nt1`.`k`' cannot be resolved.
~~~

**s42a using-join:28** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT k FROM (SELECT nt2.k FROM nt1 full outer join nt2 using (k))
~~~
Spark 期望原文:
~~~
NULL
four
one
one
two
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`nt2`.`k`' cannot be resolved.
~~~

**s42a using-join:29** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT nt2.k AS key FROM nt1 full outer join nt2 using (k) ORDER BY key
~~~
Spark 期望原文:
~~~
NULL
four
one
one
two
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`nt2`.`k`' cannot be resolved.
~~~

**s42a using-join:30** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT k, nt1.k FROM nt1 full outer join nt2 using (k)
~~~
Spark 期望原文:
~~~
four	NULL
one	one
one	one
three	three
two	two
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`nt1`.`k`' cannot be resolved.
~~~

**s42a using-join:31** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT k, nt2.k FROM nt1 full outer join nt2 using (k)
~~~
Spark 期望原文:
~~~
four	four
one	one
one	one
three	NULL
two	two
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`nt2`.`k`' cannot be resolved.
~~~

**s42a using-join:35** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT nt1.k, nt2.k FROM nt1 inner join nt2 using (k)
~~~
Spark 期望原文:
~~~
one	one
one	one
two	two
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`nt2`.`k`' cannot be resolved.
~~~

**s42a using-join:36** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT k FROM (SELECT nt2.k FROM nt1 inner join nt2 using (k))
~~~
Spark 期望原文:
~~~
one
one
two
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`nt2`.`k`' cannot be resolved.
~~~

**s42a using-join:37** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT nt2.k AS key FROM nt1 inner join nt2 using (k) ORDER BY key
~~~
Spark 期望原文:
~~~
one
one
two
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`nt2`.`k`' cannot be resolved.
~~~

**s42a using-join:39** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT k, nt2.k FROM nt1 inner join nt2 using (k)
~~~
Spark 期望原文:
~~~
one	one
one	one
two	two
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`nt2`.`k`' cannot be resolved.
~~~

**s42a using-join:40** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
WITH
  t1 AS (select key from values ('a') t(key)),
  t2 AS (select key from values ('a') t(key))
SELECT t1.key
FROM t1 FULL OUTER JOIN t2 USING (key)
WHERE t1.key NOT LIKE 'bb.%'
~~~
Spark 期望原文:
~~~
a
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`t1`.`key`' cannot be resolved.
~~~

**s42a using-join:41** — 建议归类: P2 缺陷（列解析/作用域）
语句:
~~~sql
SELECT *
FROM
    ( SELECT col1 FROM VALUES(false) ) LEFT JOIN ( SELECT col1 FROM VALUES(false) ) b USING(col1)
WHERE b.col1
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column '`b`.`col1`' cannot be resolved.
~~~

#### s42a P2 簇: dialect error: ERROR Not support the subquery! (27 条)

**s42a subquery/exists-subquery/exists-aggregate:11** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
SELECT *
FROM BONUS
WHERE EXISTS(SELECT RANK() OVER (PARTITION BY hiredate ORDER BY salary) AS s
                    FROM EMP, DEPT where EMP.dept_id = DEPT.dept_id
                        AND DEPT.dept_name < BONUS.emp_name)
~~~
Spark 期望原文:
~~~
emp 1	10.0
emp 1	20.0
emp 2	100.0
emp 2	300.0
emp 3	300.0
emp 4	100.0
emp 5	1000.0
emp 6 - no dept	500.0
~~~
SR 实际:
~~~
ERROR Not support the subquery!
~~~

**s42a subquery/exists-subquery/exists-orderby-limit:5** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
SELECT *
FROM   emp
WHERE  EXISTS (SELECT dept.dept_id
               FROM   dept
               WHERE  emp.dept_id = dept.dept_id
               ORDER  BY state
               LIMIT 1)
ORDER  BY hiredate
~~~
Spark 期望原文:
~~~
300	emp 3	2002-01-01	300.0	20
200	emp 2	2003-01-01	200.0	10
100	emp 1	2005-01-01	100.0	10
100	emp 1	2005-01-01	100.0	10
400	emp 4	2005-01-01	400.0	30
800	emp 8	2016-01-01	150.0	70
~~~
SR 实际:
~~~
ERROR Not support the subquery!
~~~

**s42a subquery/exists-subquery/exists-orderby-limit:6** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
SELECT *
FROM   emp
WHERE  EXISTS (SELECT dept.dept_id
               FROM   dept
               WHERE  emp.dept_id = dept.dept_id
               ORDER  BY state
               LIMIT 0)
ORDER  BY hiredate
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Not support the subquery!
~~~

**s42a subquery/exists-subquery/exists-orderby-limit:10** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
SELECT *
FROM   emp
WHERE  NOT EXISTS (SELECT dept.dept_id
                   FROM   dept
                   WHERE  emp.dept_id = dept.dept_id
                   ORDER  BY state
                   LIMIT 1)
ORDER  BY hiredate
~~~
Spark 期望原文:
~~~
500	emp 5	2001-01-01	400.0	NULL
600	emp 6 - no dept	2001-01-01	400.0	100
700	emp 7	2010-01-01	400.0	100
~~~
SR 实际:
~~~
ERROR Not support the subquery!
~~~

**s42a subquery/exists-subquery/exists-orderby-limit:11** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
SELECT *
FROM   emp
WHERE  NOT EXISTS (SELECT dept.dept_id
                   FROM   dept
                   WHERE  emp.dept_id = dept.dept_id
                   ORDER  BY state
                   LIMIT 0)
ORDER  BY hiredate
~~~
Spark 期望原文:
~~~
500	emp 5	2001-01-01	400.0	NULL
600	emp 6 - no dept	2001-01-01	400.0	100
300	emp 3	2002-01-01	300.0	20
200	emp 2	2003-01-01	200.0	10
100	emp 1	2005-01-01	100.0	10
100	emp 1	2005-01-01	100.0	10
400	emp 4	2005-01-01	400.0	30
700	emp 7	2010-01-01	400.0	100
800	emp 8	2016-01-01	150.0	70
~~~
SR 实际:
~~~
ERROR Not support the subquery!
~~~

**s42a subquery/exists-subquery/exists-orderby-limit:16** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
SELECT emp_name
FROM   emp
WHERE  NOT EXISTS (SELECT max(dept.dept_id) a
                   FROM   dept
                   WHERE  dept.dept_id = emp.dept_id
                   GROUP  BY state
                   ORDER  BY state
                   LIMIT 2
                   OFFSET 1)
~~~
Spark 期望原文:
~~~
emp 1
emp 1
emp 2
emp 3
emp 4
emp 5
emp 6 - no dept
emp 7
emp 8
~~~
SR 实际:
~~~
ERROR Not support the subquery!
~~~

**s42a subquery/exists-subquery/exists-orderby-limit:18** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
SELECT *
FROM   emp
WHERE  EXISTS (SELECT dept.dept_name
               FROM   dept
               WHERE  dept.dept_id > emp.dept_id
               LIMIT  1)
~~~
Spark 期望原文:
~~~
100	emp 1	2005-01-01	100.0	10
100	emp 1	2005-01-01	100.0	10
200	emp 2	2003-01-01	200.0	10
300	emp 3	2002-01-01	300.0	20
400	emp 4	2005-01-01	400.0	30
~~~
SR 实际:
~~~
ERROR Not support the subquery!
~~~

**s42a subquery/exists-subquery/exists-orderby-limit:20** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
SELECT *
FROM   emp
WHERE  EXISTS (SELECT max(dept.dept_id)
               FROM   dept
               WHERE  dept.dept_id <> emp.dept_id
               GROUP  BY state
               LIMIT  1)
~~~
Spark 期望原文:
~~~
100	emp 1	2005-01-01	100.0	10
100	emp 1	2005-01-01	100.0	10
200	emp 2	2003-01-01	200.0	10
300	emp 3	2002-01-01	300.0	20
400	emp 4	2005-01-01	400.0	30
600	emp 6 - no dept	2001-01-01	400.0	100
700	emp 7	2010-01-01	400.0	100
800	emp 8	2016-01-01	150.0	70
~~~
SR 实际:
~~~
ERROR Not support the subquery!
~~~

**s42a subquery/exists-subquery/exists-orderby-limit:21** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
SELECT *
FROM   emp
WHERE  EXISTS (SELECT max(dept.dept_id)
               FROM   dept
               WHERE  emp.salary > 200
               LIMIT  1)
~~~
Spark 期望原文:
~~~
100	emp 1	2005-01-01	100.0	10
100	emp 1	2005-01-01	100.0	10
200	emp 2	2003-01-01	200.0	10
300	emp 3	2002-01-01	300.0	20
400	emp 4	2005-01-01	400.0	30
500	emp 5	2001-01-01	400.0	NULL
600	emp 6 - no dept	2001-01-01	400.0	100
700	emp 7	2010-01-01	400.0	100
800	emp 8	2016-01-01	150.0	70
~~~
SR 实际:
~~~
ERROR Not support the subquery!
~~~

**s42a subquery/exists-subquery/exists-orderby-limit:22** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
SELECT *
FROM   emp
WHERE  EXISTS (SELECT state, max(dept.dept_name)
               FROM   dept
               WHERE  emp.salary > 200
               GROUP BY state
               LIMIT  1)
~~~
Spark 期望原文:
~~~
300	emp 3	2002-01-01	300.0	20
400	emp 4	2005-01-01	400.0	30
500	emp 5	2001-01-01	400.0	NULL
600	emp 6 - no dept	2001-01-01	400.0	100
700	emp 7	2010-01-01	400.0	100
~~~
SR 实际:
~~~
ERROR Not support the subquery!
~~~

**s42a subquery/exists-subquery/exists-orderby-limit:25** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
SELECT *
FROM   emp
WHERE  EXISTS (SELECT dept.dept_name
               FROM   dept
               WHERE  dept.dept_id <> emp.dept_id
               LIMIT  1
               OFFSET 2)
~~~
Spark 期望原文:
~~~
100	emp 1	2005-01-01	100.0	10
100	emp 1	2005-01-01	100.0	10
200	emp 2	2003-01-01	200.0	10
300	emp 3	2002-01-01	300.0	20
400	emp 4	2005-01-01	400.0	30
600	emp 6 - no dept	2001-01-01	400.0	100
700	emp 7	2010-01-01	400.0	100
800	emp 8	2016-01-01	150.0	70
~~~
SR 实际:
~~~
ERROR Not support the subquery!
~~~

**s42a subquery/scalar-subquery/scalar-subquery-count-bug:3** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
select *, (select count(*) from r where l.a = r.c group by c) from l
~~~
Spark 期望原文:
~~~
1	2.0	NULL
1	2.0	NULL
2	1.0	2
2	1.0	2
3	3.0	1
6	NULL	1
NULL	5.0	NULL
NULL	NULL	NULL
~~~
SR 实际:
~~~
ERROR Not support the subquery!
~~~

**s42a subquery/scalar-subquery/scalar-subquery-count-bug:4** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
select *, (select count(*) from r where l.a = r.c group by 'constant') from l
~~~
Spark 期望原文:
~~~
1	2.0	NULL
1	2.0	NULL
2	1.0	2
2	1.0	2
3	3.0	1
6	NULL	1
NULL	5.0	NULL
NULL	NULL	NULL
~~~
SR 实际:
~~~
ERROR Not support the subquery!
~~~

**s42a subquery/scalar-subquery/scalar-subquery-count-bug:6** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
select *, (
  select (count(*)) is null
  from r
  where l.a = r.c
  group by r.c)
from l
~~~
Spark 期望原文:
~~~
1	2.0	NULL
1	2.0	NULL
2	1.0	false
2	1.0	false
3	3.0	false
6	NULL	false
NULL	5.0	NULL
NULL	NULL	NULL
~~~
SR 实际:
~~~
ERROR Not support the subquery!
~~~

**s42a subquery/scalar-subquery/scalar-subquery-count-bug:18** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
select *, (select count(*) from r where l.a = r.c group by c) from l
~~~
Spark 期望原文:
~~~
1	2.0	0
1	2.0	0
2	1.0	2
2	1.0	2
3	3.0	1
6	NULL	1
NULL	5.0	0
NULL	NULL	0
~~~
SR 实际:
~~~
ERROR Not support the subquery!
~~~

**s42a subquery/scalar-subquery/scalar-subquery-count-bug:19** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
select *, (select count(*) from r where l.a = r.c group by 'constant') from l
~~~
Spark 期望原文:
~~~
1	2.0	0
1	2.0	0
2	1.0	2
2	1.0	2
3	3.0	1
6	NULL	1
NULL	5.0	0
NULL	NULL	0
~~~
SR 实际:
~~~
ERROR Not support the subquery!
~~~

**s42a subquery/scalar-subquery/scalar-subquery-group-by:3** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
select * from x where (select count(*) from y where y1 = x1 group by y1) = 1
~~~
Spark 期望原文:
~~~
2	2
~~~
SR 实际:
~~~
ERROR Not support the subquery!
~~~

**s42a subquery/scalar-subquery/scalar-subquery-group-by:6** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
select *, (select count(*) from y where x1 = y1 and y2 = 1 group by y2) from x
~~~
Spark 期望原文:
~~~
1	1	NULL
2	2	NULL
~~~
SR 实际:
~~~
ERROR Not support the subquery!
~~~

**s42a subquery/scalar-subquery/scalar-subquery-group-by:7** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
select *, (select count(*) from y where x1 = y1 and y2 = x1 + 1 group by y2) from x
~~~
Spark 期望原文:
~~~
1	1	NULL
2	2	NULL
~~~
SR 实际:
~~~
ERROR Not support the subquery!
~~~

**s42a subquery/scalar-subquery/scalar-subquery-group-by:8** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
select *, (select count(*) from y where x1 = y1 and cast(y2 as double) = x1 + 1
           group by cast(y2 as double)) from x
~~~
Spark 期望原文:
~~~
1	1	NULL
2	2	NULL
~~~
SR 实际:
~~~
ERROR Not support the subquery!
~~~

**s42a subquery/scalar-subquery/scalar-subquery-group-by:9** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
select *, (select count(*) from y where y2 + 1 = x1 + x2 group by y2 + 1) from x
~~~
Spark 期望原文:
~~~
1	1	NULL
2	2	NULL
~~~
SR 实际:
~~~
ERROR Not support the subquery!
~~~

**s42a subquery/scalar-subquery/scalar-subquery-group-by:17** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
select *, (select count(*) from y where x1 = y1 and y2 + 10 = x1 + 1 group by y2) from x
~~~
Spark 期望原文:
~~~
1	1	NULL
2	2	NULL
~~~
SR 实际:
~~~
ERROR Not support the subquery!
~~~

**s42a subquery/scalar-subquery/scalar-subquery-group-by:22** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
select * from x where (select count(*) from y where y1 > x1 group by y1) = 1
~~~
Spark 期望原文:
~~~
1	1
1	1
2	2
~~~
SR 实际:
~~~
ERROR Not support the subquery!
~~~

**s42a subquery/scalar-subquery/scalar-subquery-predicate:58** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
SELECT * FROM t0 WHERE t0a = (SELECT distinct(t1c) FROM t1 WHERE t1a = t0a)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Not support the subquery!
~~~

**s42a subquery/scalar-subquery/scalar-subquery-predicate:59** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
SELECT MAX(a.col1)
FROM VALUES (1) AS a(col1)
GROUP BY a.col1
HAVING COUNT(*) = (
        SELECT COUNT(*)
        FROM VALUES (1),(1),(2),(2) AS c(col1)
        WHERE c.col1 >= a.col1
        LIMIT 1
    )
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Not support the subquery!
~~~

**s42a subquery/subquery-offset:16** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
SELECT emp_name
FROM   emp
WHERE EXISTS (SELECT max(dept.dept_id) a
                   FROM   dept
                   WHERE  dept.dept_id = emp.dept_id
                   GROUP  BY state
                   ORDER  BY state
                   LIMIT 2
                   OFFSET 1)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Not support the subquery!
~~~

**s42a subquery/subquery-offset:18** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
SELECT emp_name
FROM   emp
WHERE EXISTS (SELECT max(dept.dept_id) a
                   FROM   dept
                   WHERE  dept.dept_id = emp.dept_id
                   GROUP  BY state
                   ORDER  BY state
                   OFFSET 1)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Not support the subquery!
~~~

#### s42a P2 簇: dialect error: EXCEPT does not support ALL qualifier. (26 条)

**s42a except-all:4** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT * FROM tab1
EXCEPT ALL
SELECT * FROM tab2
~~~
Spark 期望原文:
~~~
0
2
2
NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: EXCEPT does not support ALL qualifier.
~~~

**s42a except-all:5** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT * FROM tab1
MINUS ALL
SELECT * FROM tab2
~~~
Spark 期望原文:
~~~
0
2
2
NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: EXCEPT does not support ALL qualifier.
~~~

**s42a except-all:6** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT * FROM tab1
EXCEPT ALL
SELECT * FROM tab2 WHERE c1 IS NOT NULL
~~~
Spark 期望原文:
~~~
0
2
2
NULL
NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: EXCEPT does not support ALL qualifier.
~~~

**s42a except-all:7** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT * FROM tab1 WHERE c1 > 5
EXCEPT ALL
SELECT * FROM tab2
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: EXCEPT does not support ALL qualifier.
~~~

**s42a except-all:8** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT * FROM tab1
EXCEPT ALL
SELECT * FROM tab2 WHERE c1 > 6
~~~
Spark 期望原文:
~~~
0
1
2
2
2
2
3
NULL
NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: EXCEPT does not support ALL qualifier.
~~~

**s42a except-all:9** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT * FROM tab1
EXCEPT ALL
SELECT CAST(1 AS BIGINT)
~~~
Spark 期望原文:
~~~
0
2
2
2
2
3
NULL
NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: EXCEPT does not support ALL qualifier.
~~~

**s42a except-all:11** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT * FROM tab3
EXCEPT ALL
SELECT * FROM tab4
~~~
Spark 期望原文:
~~~
1	2
1	3
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: EXCEPT does not support ALL qualifier.
~~~

**s42a except-all:12** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT * FROM tab4
EXCEPT ALL
SELECT * FROM tab3
~~~
Spark 期望原文:
~~~
2	2
2	20
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: EXCEPT does not support ALL qualifier.
~~~

**s42a except-all:13** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT * FROM tab4
EXCEPT ALL
SELECT * FROM tab3
INTERSECT DISTINCT
SELECT * FROM tab4
~~~
Spark 期望原文:
~~~
2	2
2	20
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: EXCEPT does not support ALL qualifier.
~~~

**s42a except-all:14** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT * FROM tab4
EXCEPT ALL
SELECT * FROM tab3
EXCEPT DISTINCT
SELECT * FROM tab4
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: EXCEPT does not support ALL qualifier.
~~~

**s42a except-all:15** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT * FROM tab3
EXCEPT ALL
SELECT * FROM tab4
UNION ALL
SELECT * FROM tab3
EXCEPT DISTINCT
SELECT * FROM tab4
~~~
Spark 期望原文:
~~~
1	3
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: EXCEPT does not support ALL qualifier.
~~~

**s42a except-all:17** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT * FROM tab3
EXCEPT ALL
SELECT * FROM tab4
UNION
SELECT * FROM tab3
EXCEPT DISTINCT
SELECT * FROM tab4
~~~
Spark 期望原文:
~~~
1	3
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: EXCEPT does not support ALL qualifier.
~~~

**s42a except-all:18** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT * FROM tab3
MINUS ALL
SELECT * FROM tab4
UNION
SELECT * FROM tab3
MINUS DISTINCT
SELECT * FROM tab4
~~~
Spark 期望原文:
~~~
1	3
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: EXCEPT does not support ALL qualifier.
~~~

**s42a except-all:19** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT * FROM tab3
EXCEPT ALL
SELECT * FROM tab4
EXCEPT DISTINCT
SELECT * FROM tab3
EXCEPT DISTINCT
SELECT * FROM tab4
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: EXCEPT does not support ALL qualifier.
~~~

**s42a except-all:20** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT * 
FROM   (SELECT tab3.k, 
               tab4.v 
        FROM   tab3 
               JOIN tab4 
                 ON tab3.k = tab4.k)
EXCEPT ALL 
SELECT * 
FROM   (SELECT tab3.k, 
               tab4.v 
        FROM   tab3 
               JOIN tab4 
                 ON tab3.k = tab4.k)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: EXCEPT does not support ALL qualifier.
~~~

**s42a except-all:21** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT * 
FROM   (SELECT tab3.k, 
               tab4.v 
        FROM   tab3 
               JOIN tab4 
                 ON tab3.k = tab4.k) 
EXCEPT ALL 
SELECT * 
FROM   (SELECT tab4.v AS k, 
               tab3.k AS v 
        FROM   tab3 
               JOIN tab4 
                 ON tab3.k = tab4.k)
~~~
Spark 期望原文:
~~~
1	2
1	2
1	2
2	20
2	20
2	3
2	3
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: EXCEPT does not support ALL qualifier.
~~~

**s42a except-all:22** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT v FROM tab3 GROUP BY v
EXCEPT ALL
SELECT k FROM tab4 GROUP BY k
~~~
Spark 期望原文:
~~~
3
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: EXCEPT does not support ALL qualifier.
~~~

**s42a subquery/exists-subquery/exists-joins-and-set-ops:21** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT *
FROM   emp
WHERE  EXISTS (SELECT *
               FROM   dept
               WHERE  dept_id = emp.dept_id and state = "CA"
               EXCEPT ALL
               SELECT *
               FROM   dept
               WHERE  dept_id = emp.dept_id and state = "TX")
~~~
Spark 期望原文:
~~~
100	emp 1	2005-01-01	100.0	10
100	emp 1	2005-01-01	100.0	10
200	emp 2	2003-01-01	200.0	10
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: EXCEPT does not support ALL qualifier.
~~~

**s42a subquery/scalar-subquery/scalar-subquery-set-op:39** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT t0a, (SELECT sum(c) FROM
  (SELECT t1c as c
  FROM   t1
  WHERE  t1a = t0a
  EXCEPT ALL
  SELECT t2c as c
  FROM   t2
  WHERE  t2b = t0b)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	3
2	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: EXCEPT does not support ALL qualifier.
~~~

**s42a subquery/scalar-subquery/scalar-subquery-set-op:40** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT * FROM t0 WHERE t0a <
(SELECT sum(c) FROM
  (SELECT t1c as c
  FROM   t1
  WHERE  t1a = t0a
  EXCEPT ALL
  SELECT t2c as c
  FROM   t2
  WHERE  t2b = t0b)
)
~~~
Spark 期望原文:
~~~
1	1
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: EXCEPT does not support ALL qualifier.
~~~

**s42a subquery/scalar-subquery/scalar-subquery-set-op:41** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT t0a, (SELECT sum(c) FROM
  (SELECT t1c as c
  FROM   t1
  WHERE  t1a = t0a
  EXCEPT ALL
  SELECT t2c as c
  FROM   t2
  WHERE  t2a = t0a)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	3
2	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: EXCEPT does not support ALL qualifier.
~~~

**s42a subquery/scalar-subquery/scalar-subquery-set-op:42** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT t0a, (SELECT sum(c) FROM
  (SELECT t1c as c
  FROM   t1
  WHERE  t1a > t0a
  EXCEPT ALL
  SELECT t2c as c
  FROM   t2
  WHERE  t2b <= t0b)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	NULL
2	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: EXCEPT does not support ALL qualifier.
~~~

**s42a subquery/scalar-subquery/scalar-subquery-set-op:43** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT t0a, (SELECT sum(t1c) FROM
  (SELECT t1c
  FROM   t1
  WHERE  t1a = t0a
  EXCEPT ALL
  SELECT t2c
  FROM   t2
  WHERE  t2b = t0b)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	3
2	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: EXCEPT does not support ALL qualifier.
~~~

**s42a subquery/scalar-subquery/scalar-subquery-set-op:44** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT t0a, (SELECT sum(t1a + 3 * t1b + 5 * t1c) FROM
  (SELECT t1c as t1a, t1a as t1b, t0a as t1c
  FROM   t1
  WHERE  t1a = t0a
  EXCEPT ALL
  SELECT t0a as t2b, t2c as t1a, t0b as t2c
  FROM   t2
  WHERE  t2b = t0b)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	11
2	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: EXCEPT does not support ALL qualifier.
~~~

**s42a subquery/scalar-subquery/scalar-subquery-set-op:45** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT t0a, (SELECT count(t1c) FROM
  (SELECT t1c
  FROM   t1
  WHERE  t1a = t0a
  EXCEPT ALL
  SELECT t2c
  FROM   t2
  WHERE  t2b = t0b)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	1
2	0
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: EXCEPT does not support ALL qualifier.
~~~

**s42a subquery/scalar-subquery/scalar-subquery-set-op:46** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT t0a, (SELECT sum(d) FROM
  (SELECT t1a - t0a as d
  FROM   t1
  EXCEPT ALL
  SELECT t2a - t0a as d
  FROM   t2)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	NULL
2	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: EXCEPT does not support ALL qualifier.
~~~

#### s42a P2 簇: dialect error: [UNRESOLVED_ROUTINE] No matching function with signature: float(int(N)). (26 条)

**s42a subquery/in-subquery/in-group-by:1** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t2 as select * from values
  ("t2a", 6S, 12, 14L, float(15), 20D, 20E2BD, timestamp '2014-04-04 01:01:00.000', date '2014-04-04'),
  ("t1b", 10S, 12, 19L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("t1b", 8S, 16, 119L, float(17), 25D, 26E2BD, timestamp '2015-05-04 01:01:00.000', date '2015-05-04'),
  ("t1c", 12S, 16, 219L, float(17), 25D, 26E2BD, timestamp '2016-05-04 01:01:00.000', date '2016-05-04'),
  ("t1b", null, 16, 319L, float(17), 25D, 26E2BD, timestamp '2017-05-04 01:01:00.000', null),
  ("t2e", 8S, null, 419L, float(17), 25D, 26E2BD, timestamp '2014-06-04 01:01:00.000', date '2014-06-04'),
  ("t1f", 19S, null, 519L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("t1b", 10S, 12, 19L, float(17), 25D, 26E2BD, timestamp '2014-06-04 01:01:00.000', date '2014-06-04'),
  ("t1b", 8S, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-07-04 01:01:00.000', date '2014-07-04'),
  ("t1c", 12S, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-08-04 01:01:00.000', date '2014-08-05'),
  ("t1e", 8S, null, 19L, float(17), 25D, 26E2BD, timestamp '2014-09-04 01:01:00.000', date '2014-09-04'),
  ("t1f", 19S, null, 19L, float(17), 25D, 26E2BD, timestamp '2014-10-04 01:01:00.000', date '2014-10-04'),
  ("t1b", null, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:01:00.000', null)
  as t2(t2a, t2b, t2c, t2d, t2e, t2f, t2g, t2h, t2i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 23 to line 2, column 31. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: float(int(11)).
~~~

**s42a subquery/in-subquery/in-group-by:2** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t3 as select * from values
  ("t3a", 6S, 12, 110L, float(15), 20D, 20E2BD, timestamp '2014-04-04 01:02:00.000', date '2014-04-04'),
  ("t3a", 6S, 12, 10L, float(15), 20D, 20E2BD, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("t1b", 10S, 12, 219L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("t1b", 10S, 12, 19L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("t1b", 8S, 16, 319L, float(17), 25D, 26E2BD, timestamp '2014-06-04 01:02:00.000', date '2014-06-04'),
  ("t1b", 8S, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-07-04 01:02:00.000', date '2014-07-04'),
  ("t3c", 17S, 16, 519L, float(17), 25D, 26E2BD, timestamp '2014-08-04 01:02:00.000', date '2014-08-04'),
  ("t3c", 17S, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-09-04 01:02:00.000', date '2014-09-05'),
  ("t1b", null, 16, 419L, float(17), 25D, 26E2BD, timestamp '2014-10-04 01:02:00.000', null),
  ("t1b", null, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-11-04 01:02:00.000', null),
  ("t3b", 8S, null, 719L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("t3b", 8S, null, 19L, float(17), 25D, 26E2BD, timestamp '2015-05-04 01:02:00.000', date '2015-05-04')
  as t3(t3a, t3b, t3c, t3d, t3e, t3f, t3g, t3h, t3i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 24 to line 2, column 32. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: float(int(11)).
~~~

**s42a subquery/in-subquery/in-having:1** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t2 as select * from values
  ("val2a", 6S, 12, 14L, float(15), 20D, 20E2, timestamp '2014-04-04 01:01:00.000', date '2014-04-04'),
  ("val1b", 10S, 12, 19L, float(17), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("val1b", 8S, 16, 119L, float(17), 25D, 26E2, timestamp '2015-05-04 01:01:00.000', date '2015-05-04'),
  ("val1c", 12S, 16, 219L, float(17), 25D, 26E2, timestamp '2016-05-04 01:01:00.000', date '2016-05-04'),
  ("val1b", null, 16, 319L, float(17), 25D, 26E2, timestamp '2017-05-04 01:01:00.000', null),
  ("val2e", 8S, null, 419L, float(17), 25D, 26E2, timestamp '2014-06-04 01:01:00.000', date '2014-06-04'),
  ("val1f", 19S, null, 519L, float(17), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("val1b", 10S, 12, 19L, float(17), 25D, 26E2, timestamp '2014-06-04 01:01:00.000', date '2014-06-04'),
  ("val1b", 8S, 16, 19L, float(17), 25D, 26E2, timestamp '2014-07-04 01:01:00.000', date '2014-07-04'),
  ("val1c", 12S, 16, 19L, float(17), 25D, 26E2, timestamp '2014-08-04 01:01:00.000', date '2014-08-05'),
  ("val1e", 8S, null, 19L, float(17), 25D, 26E2, timestamp '2014-09-04 01:01:00.000', date '2014-09-04'),
  ("val1f", 19S, null, 19L, float(17), 25D, 26E2, timestamp '2014-10-04 01:01:00.000', date '2014-10-04'),
  ("val1b", null, 16, 19L, float(17), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', null)
  as t2(t2a, t2b, t2c, t2d, t2e, t2f, t2g, t2h, t2i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 25 to line 2, column 33. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: float(int(11)).
~~~

**s42a subquery/in-subquery/in-having:2** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t3 as select * from values
  ("val3a", 6S, 12, 110L, float(15), 20D, 20E2, timestamp '2014-04-04 01:02:00.000', date '2014-04-04'),
  ("val3a", 6S, 12, 10L, float(15), 20D, 20E2, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val1b", 10S, 12, 219L, float(17), 25D, 26E2, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val1b", 10S, 12, 19L, float(17), 25D, 26E2, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val1b", 8S, 16, 319L, float(17), 25D, 26E2, timestamp '2014-06-04 01:02:00.000', date '2014-06-04'),
  ("val1b", 8S, 16, 19L, float(17), 25D, 26E2, timestamp '2014-07-04 01:02:00.000', date '2014-07-04'),
  ("val3c", 17S, 16, 519L, float(17), 25D, 26E2, timestamp '2014-08-04 01:02:00.000', date '2014-08-04'),
  ("val3c", 17S, 16, 19L, float(17), 25D, 26E2, timestamp '2014-09-04 01:02:00.000', date '2014-09-05'),
  ("val1b", null, 16, 419L, float(17), 25D, 26E2, timestamp '2014-10-04 01:02:00.000', null),
  ("val1b", null, 16, 19L, float(17), 25D, 26E2, timestamp '2014-11-04 01:02:00.000', null),
  ("val3b", 8S, null, 719L, float(17), 25D, 26E2, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val3b", 8S, null, 19L, float(17), 25D, 26E2, timestamp '2015-05-04 01:02:00.000', date '2015-05-04')
  as t3(t3a, t3b, t3c, t3d, t3e, t3f, t3g, t3h, t3i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 26 to line 2, column 34. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: float(int(11)).
~~~

**s42a subquery/in-subquery/in-joins:1** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t2 as select * from values
  ("val2a", 6S, 12, 14L, float(15), 20D, 20E2, timestamp '2014-04-04 01:01:00.000', date '2014-04-04'),
  ("val1b", 10S, 12, 19L, float(17), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("val1b", 8S, 16, 119L, float(17), 25D, 26E2, timestamp '2015-05-04 01:01:00.000', date '2015-05-04'),
  ("val1c", 12S, 16, 219L, float(17), 25D, 26E2, timestamp '2016-05-04 01:01:00.000', date '2016-05-04'),
  ("val1b", null, 16, 319L, float(17), 25D, 26E2, timestamp '2017-05-04 01:01:00.000', null),
  ("val2e", 8S, null, 419L, float(17), 25D, 26E2, timestamp '2014-06-04 01:01:00.000', date '2014-06-04'),
  ("val1f", 19S, null, 519L, float(17), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("val1b", 10S, 12, 19L, float(17), 25D, 26E2, timestamp '2014-06-04 01:01:00.000', date '2014-06-04'),
  ("val1b", 8S, 16, 19L, float(17), 25D, 26E2, timestamp '2014-07-04 01:01:00.000', date '2014-07-04'),
  ("val1c", 12S, 16, 19L, float(17), 25D, 26E2, timestamp '2014-08-04 01:01:00.000', date '2014-08-05'),
  ("val1e", 8S, null, 19L, float(17), 25D, 26E2, timestamp '2014-09-04 01:01:00.000', date '2014-09-04'),
  ("val1f", 19S, null, 19L, float(17), 25D, 26E2, timestamp '2014-10-04 01:01:00.000', date '2014-10-04'),
  ("val1b", null, 16, 19L, float(17), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', null)
  as t2(t2a, t2b, t2c, t2d, t2e, t2f, t2g, t2h, t2i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 25 to line 2, column 33. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: float(int(11)).
~~~

**s42a subquery/in-subquery/in-joins:2** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t3 as select * from values
  ("val3a", 6S, 12, 110L, float(15), 20D, 20E2, timestamp '2014-04-04 01:02:00.000', date '2014-04-04'),
  ("val3a", 6S, 12, 10L, float(15), 20D, 20E2, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val1b", 10S, 12, 219L, float(17), 25D, 26E2, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val1b", 10S, 12, 19L, float(17), 25D, 26E2, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val1b", 8S, 16, 319L, float(17), 25D, 26E2, timestamp '2014-06-04 01:02:00.000', date '2014-06-04'),
  ("val1b", 8S, 16, 19L, float(17), 25D, 26E2, timestamp '2014-07-04 01:02:00.000', date '2014-07-04'),
  ("val3c", 17S, 16, 519L, float(17), 25D, 26E2, timestamp '2014-08-04 01:02:00.000', date '2014-08-04'),
  ("val3c", 17S, 16, 19L, float(17), 25D, 26E2, timestamp '2014-09-04 01:02:00.000', date '2014-09-05'),
  ("val1b", null, 16, 419L, float(17), 25D, 26E2, timestamp '2014-10-04 01:02:00.000', null),
  ("val1b", null, 16, 19L, float(17), 25D, 26E2, timestamp '2014-11-04 01:02:00.000', null),
  ("val3b", 8S, null, 719L, float(17), 25D, 26E2, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val3b", 8S, null, 19L, float(17), 25D, 26E2, timestamp '2015-05-04 01:02:00.000', date '2015-05-04')
  as t3(t3a, t3b, t3c, t3d, t3e, t3f, t3g, t3h, t3i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 26 to line 2, column 34. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: float(int(11)).
~~~

**s42a subquery/in-subquery/in-limit:1** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t2 as select * from values
  ("val2a", 6S, 12, 14L, float(15), 20D, 20E2BD, timestamp '2014-04-04 01:01:00.000', date '2014-04-04'),
  ("val1b", 10S, 12, 19L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("val1b", 8S, 16, 119L, float(17), 25D, 26E2BD, timestamp '2015-05-04 01:01:00.000', date '2015-05-04'),
  ("val1c", 12S, 16, 219L, float(17), 25D, 26E2BD, timestamp '2016-05-04 01:01:00.000', date '2016-05-04'),
  ("val1b", null, 16, 319L, float(17), 25D, 26E2BD, timestamp '2017-05-04 01:01:00.000', null),
  ("val2e", 8S, null, 419L, float(17), 25D, 26E2BD, timestamp '2014-06-04 01:01:00.000', date '2014-06-04'),
  ("val1f", 19S, null, 519L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("val1b", 10S, 12, 19L, float(17), 25D, 26E2BD, timestamp '2014-06-04 01:01:00.000', date '2014-06-04'),
  ("val1b", 8S, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-07-04 01:01:00.000', date '2014-07-04'),
  ("val1c", 12S, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-08-04 01:01:00.000', date '2014-08-05'),
  ("val1e", 8S, null, 19L, float(17), 25D, 26E2BD, timestamp '2014-09-04 01:01:00.000', date '2014-09-04'),
  ("val1f", 19S, null, 19L, float(17), 25D, 26E2BD, timestamp '2014-10-04 01:01:00.000', date '2014-10-04'),
  ("val1b", null, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:01:00.000', null)
  as t2(t2a, t2b, t2c, t2d, t2e, t2f, t2g, t2h, t2i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 25 to line 2, column 33. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: float(int(11)).
~~~

**s42a subquery/in-subquery/in-limit:2** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t3 as select * from values
  ("val3a", 6S, 12, 110L, float(15), 20D, 20E2BD, timestamp '2014-04-04 01:02:00.000', date '2014-04-04'),
  ("val3a", 6S, 12, 10L, float(15), 20D, 20E2BD, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val1b", 10S, 12, 219L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val1b", 10S, 12, 19L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val1b", 8S, 16, 319L, float(17), 25D, 26E2BD, timestamp '2014-06-04 01:02:00.000', date '2014-06-04'),
  ("val1b", 8S, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-07-04 01:02:00.000', date '2014-07-04'),
  ("val3c", 17S, 16, 519L, float(17), 25D, 26E2BD, timestamp '2014-08-04 01:02:00.000', date '2014-08-04'),
  ("val3c", 17S, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-09-04 01:02:00.000', date '2014-09-05'),
  ("val1b", null, 16, 419L, float(17), 25D, 26E2BD, timestamp '2014-10-04 01:02:00.000', null),
  ("val1b", null, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-11-04 01:02:00.000', null),
  ("val3b", 8S, null, 719L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val3b", 8S, null, 19L, float(17), 25D, 26E2BD, timestamp '2015-05-04 01:02:00.000', date '2015-05-04')
  as t3(t3a, t3b, t3c, t3d, t3e, t3f, t3g, t3h, t3i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 26 to line 2, column 34. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: float(int(11)).
~~~

**s42a subquery/in-subquery/in-multiple-columns:1** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t2 as select * from values
  ("val2a", 6S, 12, 14L, float(15), 20D, 20E2, timestamp '2014-04-04 01:01:00.000', date '2014-04-04'),
  ("val1b", 10S, 12, 19L, float(17), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("val1b", 8S, 16, 119L, float(17), 25D, 26E2, timestamp '2015-05-04 01:01:00.000', date '2015-05-04'),
  ("val1c", 12S, 16, 219L, float(17), 25D, 26E2, timestamp '2016-05-04 01:01:00.000', date '2016-05-04'),
  ("val1b", null, 16, 319L, float(17), 25D, 26E2, timestamp '2017-05-04 01:01:00.000', null),
  ("val2e", 8S, null, 419L, float(17), 25D, 26E2, timestamp '2014-06-04 01:01:00.000', date '2014-06-04'),
  ("val1f", 19S, null, 519L, float(17), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("val1b", 10S, 12, 19L, float(17), 25D, 26E2, timestamp '2014-06-04 01:01:00.000', date '2014-06-04'),
  ("val1b", 8S, 16, 19L, float(17), 25D, 26E2, timestamp '2014-07-04 01:01:00.000', date '2014-07-04'),
  ("val1c", 12S, 16, 19L, float(17), 25D, 26E2, timestamp '2014-08-04 01:01:00.000', date '2014-08-05'),
  ("val1e", 8S, null, 19L, float(17), 25D, 26E2, timestamp '2014-09-04 01:01:00.000', date '2014-09-04'),
  ("val1f", 19S, null, 19L, float(17), 25D, 26E2, timestamp '2014-10-04 01:01:00.000', date '2014-10-04'),
  ("val1b", null, 16, 19L, float(17), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', null)
  as t2(t2a, t2b, t2c, t2d, t2e, t2f, t2g, t2h, t2i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 25 to line 2, column 33. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: float(int(11)).
~~~

**s42a subquery/in-subquery/in-multiple-columns:2** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t3 as select * from values
  ("val3a", 6S, 12, 110L, float(15), 20D, 20E2, timestamp '2014-04-04 01:02:00.000', date '2014-04-04'),
  ("val3a", 6S, 12, 10L, float(15), 20D, 20E2, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val1b", 10S, 12, 219L, float(17), 25D, 26E2, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val1b", 10S, 12, 19L, float(17), 25D, 26E2, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val1b", 8S, 16, 319L, float(17), 25D, 26E2, timestamp '2014-06-04 01:02:00.000', date '2014-06-04'),
  ("val1b", 8S, 16, 19L, float(17), 25D, 26E2, timestamp '2014-07-04 01:02:00.000', date '2014-07-04'),
  ("val3c", 17S, 16, 519L, float(17), 25D, 26E2, timestamp '2014-08-04 01:02:00.000', date '2014-08-04'),
  ("val3c", 17S, 16, 19L, float(17), 25D, 26E2, timestamp '2014-09-04 01:02:00.000', date '2014-09-05'),
  ("val1b", null, 16, 419L, float(17), 25D, 26E2, timestamp '2014-10-04 01:02:00.000', null),
  ("val1b", null, 16, 19L, float(17), 25D, 26E2, timestamp '2014-11-04 01:02:00.000', null),
  ("val3b", 8S, null, 719L, float(17), 25D, 26E2, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val3b", 8S, null, 19L, float(17), 25D, 26E2, timestamp '2015-05-04 01:02:00.000', date '2015-05-04')
  as t3(t3a, t3b, t3c, t3d, t3e, t3f, t3g, t3h, t3i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 26 to line 2, column 34. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: float(int(11)).
~~~

**s42a subquery/in-subquery/in-order-by:1** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t2 as select * from values
  ("val2a", 6S, 12, 14L, float(15), 20D, 20E2BD, timestamp '2014-04-04 01:01:00.000', date '2014-04-04'),
  ("val1b", 10S, 12, 19L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("val1b", 8S, 16, 119L, float(17), 25D, 26E2BD, timestamp '2015-05-04 01:01:00.000', date '2015-05-04'),
  ("val1c", 12S, 16, 219L, float(17), 25D, 26E2BD, timestamp '2016-05-04 01:01:00.000', date '2016-05-04'),
  ("val1b", null, 16, 319L, float(17), 25D, 26E2BD, timestamp '2017-05-04 01:01:00.000', null),
  ("val2e", 8S, null, 419L, float(17), 25D, 26E2BD, timestamp '2014-06-04 01:01:00.000', date '2014-06-04'),
  ("val1f", 19S, null, 519L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("val1b", 10S, 12, 19L, float(17), 25D, 26E2BD, timestamp '2014-06-04 01:01:00.000', date '2014-06-04'),
  ("val1b", 8S, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-07-04 01:01:00.000', date '2014-07-04'),
  ("val1c", 12S, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-08-04 01:01:00.000', date '2014-08-05'),
  ("val1e", 8S, null, 19L, float(17), 25D, 26E2BD, timestamp '2014-09-04 01:01:00.000', date '2014-09-04'),
  ("val1f", 19S, null, 19L, float(17), 25D, 26E2BD, timestamp '2014-10-04 01:01:00.000', date '2014-10-04'),
  ("val1b", null, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:01:00.000', null)
  as t2(t2a, t2b, t2c, t2d, t2e, t2f, t2g, t2h, t2i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 25 to line 2, column 33. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: float(int(11)).
~~~

**s42a subquery/in-subquery/in-order-by:2** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t3 as select * from values
  ("val3a", 6S, 12, 110L, float(15), 20D, 20E2BD, timestamp '2014-04-04 01:02:00.000', date '2014-04-04'),
  ("val3a", 6S, 12, 10L, float(15), 20D, 20E2BD, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val1b", 10S, 12, 219L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val1b", 10S, 12, 19L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val1b", 8S, 16, 319L, float(17), 25D, 26E2BD, timestamp '2014-06-04 01:02:00.000', date '2014-06-04'),
  ("val1b", 8S, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-07-04 01:02:00.000', date '2014-07-04'),
  ("val3c", 17S, 16, 519L, float(17), 25D, 26E2BD, timestamp '2014-08-04 01:02:00.000', date '2014-08-04'),
  ("val3c", 17S, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-09-04 01:02:00.000', date '2014-09-05'),
  ("val1b", null, 16, 419L, float(17), 25D, 26E2BD, timestamp '2014-10-04 01:02:00.000', null),
  ("val1b", null, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-11-04 01:02:00.000', null),
  ("val3b", 8S, null, 719L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val3b", 8S, null, 19L, float(17), 25D, 26E2BD, timestamp '2015-05-04 01:02:00.000', date '2015-05-04')
  as t3(t3a, t3b, t3c, t3d, t3e, t3f, t3g, t3h, t3i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 26 to line 2, column 34. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: float(int(11)).
~~~

**s42a subquery/in-subquery/in-set-operations:1** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t2 as select * from values
  ("val2a", 6S, 12, 14L, float(15), 20D, 20E2BD, timestamp '2014-04-04 01:01:00.000', date '2014-04-04'),
  ("val1b", 10S, 12, 19L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("val1b", 8S, 16, 119L, float(17), 25D, 26E2BD, timestamp '2015-05-04 01:01:00.000', date '2015-05-04'),
  ("val1c", 12S, 16, 219L, float(17), 25D, 26E2BD, timestamp '2016-05-04 01:01:00.000', date '2016-05-04'),
  ("val1b", null, 16, 319L, float(17), 25D, 26E2BD, timestamp '2017-05-04 01:01:00.000', null),
  ("val2e", 8S, null, 419L, float(17), 25D, 26E2BD, timestamp '2014-06-04 01:01:00.000', date '2014-06-04'),
  ("val1f", 19S, null, 519L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("val1b", 10S, 12, 19L, float(17), 25D, 26E2BD, timestamp '2014-06-04 01:01:00.000', date '2014-06-04'),
  ("val1b", 8S, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-07-04 01:01:00.000', date '2014-07-04'),
  ("val1c", 12S, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-08-04 01:01:00.000', date '2014-08-05'),
  ("val1e", 8S, null, 19L, float(17), 25D, 26E2BD, timestamp '2014-09-04 01:01:00.000', date '2014-09-04'),
  ("val1f", 19S, null, 19L, float(17), 25D, 26E2BD, timestamp '2014-10-04 01:01:00.000', date '2014-10-04'),
  ("val1b", null, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:01:00.000', null)
  as t2(t2a, t2b, t2c, t2d, t2e, t2f, t2g, t2h, t2i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 25 to line 2, column 33. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: float(int(11)).
~~~

**s42a subquery/in-subquery/in-set-operations:2** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t3 as select * from values
  ("val3a", 6S, 12, 110L, float(15), 20D, 20E2BD, timestamp '2014-04-04 01:02:00.000', date '2014-04-04'),
  ("val3a", 6S, 12, 10L, float(15), 20D, 20E2BD, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val1b", 10S, 12, 219L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val1b", 10S, 12, 19L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val1b", 8S, 16, 319L, float(17), 25D, 26E2BD, timestamp '2014-06-04 01:02:00.000', date '2014-06-04'),
  ("val1b", 8S, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-07-04 01:02:00.000', date '2014-07-04'),
  ("val3c", 17S, 16, 519L, float(17), 25D, 26E2BD, timestamp '2014-08-04 01:02:00.000', date '2014-08-04'),
  ("val3c", 17S, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-09-04 01:02:00.000', date '2014-09-05'),
  ("val1b", null, 16, 419L, float(17), 25D, 26E2BD, timestamp '2014-10-04 01:02:00.000', null),
  ("val1b", null, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-11-04 01:02:00.000', null),
  ("val3b", 8S, null, 719L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val3b", 8S, null, 19L, float(17), 25D, 26E2BD, timestamp '2015-05-04 01:02:00.000', date '2015-05-04')
  as t3(t3a, t3b, t3c, t3d, t3e, t3f, t3g, t3h, t3i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 26 to line 2, column 34. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: float(int(11)).
~~~

**s42a subquery/in-subquery/in-with-cte:1** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t2 as select * from values
  ("val2a", 6S, 12, 14L, float(15), 20D, 20E2, timestamp '2014-04-04 01:01:00.000', date '2014-04-04'),
  ("val1b", 10S, 12, 19L, float(17), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("val1b", 8S, 16, 119L, float(17), 25D, 26E2, timestamp '2015-05-04 01:01:00.000', date '2015-05-04'),
  ("val1c", 12S, 16, 219L, float(17), 25D, 26E2, timestamp '2016-05-04 01:01:00.000', date '2016-05-04'),
  ("val1b", null, 16, 319L, float(17), 25D, 26E2, timestamp '2017-05-04 01:01:00.000', null),
  ("val2e", 8S, null, 419L, float(17), 25D, 26E2, timestamp '2014-06-04 01:01:00.000', date '2014-06-04'),
  ("val1f", 19S, null, 519L, float(17), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("val1b", 10S, 12, 19L, float(17), 25D, 26E2, timestamp '2014-06-04 01:01:00.000', date '2014-06-04'),
  ("val1b", 8S, 16, 19L, float(17), 25D, 26E2, timestamp '2014-07-04 01:01:00.000', date '2014-07-04'),
  ("val1c", 12S, 16, 19L, float(17), 25D, 26E2, timestamp '2014-08-04 01:01:00.000', date '2014-08-05'),
  ("val1e", 8S, null, 19L, float(17), 25D, 26E2, timestamp '2014-09-04 01:01:00.000', date '2014-09-04'),
  ("val1f", 19S, null, 19L, float(17), 25D, 26E2, timestamp '2014-10-04 01:01:00.000', date '2014-10-04'),
  ("val1b", null, 16, 19L, float(17), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', null)
  as t2(t2a, t2b, t2c, t2d, t2e, t2f, t2g, t2h, t2i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 25 to line 2, column 33. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: float(int(11)).
~~~

**s42a subquery/in-subquery/in-with-cte:2** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t3 as select * from values
  ("val3a", 6S, 12, 110L, float(15), 20D, 20E2, timestamp '2014-04-04 01:02:00.000', date '2014-04-04'),
  ("val3a", 6S, 12, 10L, float(15), 20D, 20E2, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val1b", 10S, 12, 219L, float(17), 25D, 26E2, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val1b", 10S, 12, 19L, float(17), 25D, 26E2, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val1b", 8S, 16, 319L, float(17), 25D, 26E2, timestamp '2014-06-04 01:02:00.000', date '2014-06-04'),
  ("val1b", 8S, 16, 19L, float(17), 25D, 26E2, timestamp '2014-07-04 01:02:00.000', date '2014-07-04'),
  ("val3c", 17S, 16, 519L, float(17), 25D, 26E2, timestamp '2014-08-04 01:02:00.000', date '2014-08-04'),
  ("val3c", 17S, 16, 19L, float(17), 25D, 26E2, timestamp '2014-09-04 01:02:00.000', date '2014-09-05'),
  ("val1b", null, 16, 419L, float(17), 25D, 26E2, timestamp '2014-10-04 01:02:00.000', null),
  ("val1b", null, 16, 19L, float(17), 25D, 26E2, timestamp '2014-11-04 01:02:00.000', null),
  ("val3b", 8S, null, 719L, float(17), 25D, 26E2, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val3b", 8S, null, 19L, float(17), 25D, 26E2, timestamp '2015-05-04 01:02:00.000', date '2015-05-04')
  as t3(t3a, t3b, t3c, t3d, t3e, t3f, t3g, t3h, t3i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 26 to line 2, column 34. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: float(int(11)).
~~~

**s42a subquery/in-subquery/not-in-group-by:1** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t2 as select * from values
  ("val2a", 6S, 12, 14L, float(15), 20D, 20E2, timestamp '2014-04-04 01:01:00.000', date '2014-04-04'),
  ("val1b", 10S, 12, 19L, float(17), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("val1b", 8S, 16, 119L, float(17), 25D, 26E2, timestamp '2015-05-04 01:01:00.000', date '2015-05-04'),
  ("val1c", 12S, 16, 219L, float(17), 25D, 26E2, timestamp '2016-05-04 01:01:00.000', date '2016-05-04'),
  ("val1b", null, 16, 319L, float(17), 25D, 26E2, timestamp '2017-05-04 01:01:00.000', null),
  ("val2e", 8S, null, 419L, float(17), 25D, 26E2, timestamp '2014-06-04 01:01:00.000', date '2014-06-04'),
  ("val1f", 19S, null, 519L, float(17), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("val1b", 10S, 12, 19L, float(17), 25D, 26E2, timestamp '2014-06-04 01:01:00.000', date '2014-06-04'),
  ("val1b", 8S, 16, 19L, float(17), 25D, 26E2, timestamp '2014-07-04 01:01:00.000', date '2014-07-04'),
  ("val1c", 12S, 16, 19L, float(17), 25D, 26E2, timestamp '2014-08-04 01:01:00.000', date '2014-08-05'),
  ("val1e", 8S, null, 19L, float(17), 25D, 26E2, timestamp '2014-09-04 01:01:00.000', date '2014-09-04'),
  ("val1f", 19S, null, 19L, float(17), 25D, 26E2, timestamp '2014-10-04 01:01:00.000', date '2014-10-04'),
  ("val1b", null, 16, 19L, float(17), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', null)
  as t2(t2a, t2b, t2c, t2d, t2e, t2f, t2g, t2h, t2i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 25 to line 2, column 33. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: float(int(11)).
~~~

**s42a subquery/in-subquery/not-in-group-by:2** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t3 as select * from values
  ("val3a", 6S, 12, 110L, float(15), 20D, 20E2, timestamp '2014-04-04 01:02:00.000', date '2014-04-04'),
  ("val3a", 6S, 12, 10L, float(15), 20D, 20E2, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val1b", 10S, 12, 219L, float(17), 25D, 26E2, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val1b", 10S, 12, 19L, float(17), 25D, 26E2, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val1b", 8S, 16, 319L, float(17), 25D, 26E2, timestamp '2014-06-04 01:02:00.000', date '2014-06-04'),
  ("val1b", 8S, 16, 19L, float(17), 25D, 26E2, timestamp '2014-07-04 01:02:00.000', date '2014-07-04'),
  ("val3c", 17S, 16, 519L, float(17), 25D, 26E2, timestamp '2014-08-04 01:02:00.000', date '2014-08-04'),
  ("val3c", 17S, 16, 19L, float(17), 25D, 26E2, timestamp '2014-09-04 01:02:00.000', date '2014-09-05'),
  ("val1b", null, 16, 419L, float(17), 25D, 26E2, timestamp '2014-10-04 01:02:00.000', null),
  ("val1b", null, 16, 19L, float(17), 25D, 26E2, timestamp '2014-11-04 01:02:00.000', null),
  ("val3b", 8S, null, 719L, float(17), 25D, 26E2, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val3b", 8S, null, 19L, float(17), 25D, 26E2, timestamp '2015-05-04 01:02:00.000', date '2015-05-04')
  as t3(t3a, t3b, t3c, t3d, t3e, t3f, t3g, t3h, t3i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 26 to line 2, column 34. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: float(int(11)).
~~~

**s42a subquery/in-subquery/not-in-joins:1** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t2 as select * from values
  ("val2a", 6S, 12, 14L, float(15), 20D, 20E2, timestamp '2014-04-04 01:01:00.000', date '2014-04-04'),
  ("val1b", 10S, 12, 19L, float(17), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("val1b", 8S, 16, 119L, float(17), 25D, 26E2, timestamp '2015-05-04 01:01:00.000', date '2015-05-04'),
  ("val1c", 12S, 16, 219L, float(17), 25D, 26E2, timestamp '2016-05-04 01:01:00.000', date '2016-05-04'),
  ("val1b", null, 16, 319L, float(17), 25D, 26E2, timestamp '2017-05-04 01:01:00.000', null),
  ("val2e", 8S, null, 419L, float(17), 25D, 26E2, timestamp '2014-06-04 01:01:00.000', date '2014-06-04'),
  ("val1f", 19S, null, 519L, float(17), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("val1b", 10S, 12, 19L, float(17), 25D, 26E2, timestamp '2014-06-04 01:01:00.000', date '2014-06-04'),
  ("val1b", 8S, 16, 19L, float(17), 25D, 26E2, timestamp '2014-07-04 01:01:00.000', date '2014-07-04'),
  ("val1c", 12S, 16, 19L, float(17), 25D, 26E2, timestamp '2014-08-04 01:01:00.000', date '2014-08-05'),
  ("val1e", 8S, null, 19L, float(17), 25D, 26E2, timestamp '2014-09-04 01:01:00.000', date '2014-09-04'),
  ("val1f", 19S, null, 19L, float(17), 25D, 26E2, timestamp '2014-10-04 01:01:00.000', date '2014-10-04'),
  ("val1b", null, 16, 19L, float(17), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', null)
  as t2(t2a, t2b, t2c, t2d, t2e, t2f, t2g, t2h, t2i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 25 to line 2, column 33. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: float(int(11)).
~~~

**s42a subquery/in-subquery/not-in-joins:2** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t3 as select * from values
  ("val3a", 6S, 12, 110L, float(15), 20D, 20E2, timestamp '2014-04-04 01:02:00.000', date '2014-04-04'),
  ("val3a", 6S, 12, 10L, float(15), 20D, 20E2, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val1b", 10S, 12, 219L, float(17), 25D, 26E2, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val1b", 10S, 12, 19L, float(17), 25D, 26E2, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val1b", 8S, 16, 319L, float(17), 25D, 26E2, timestamp '2014-06-04 01:02:00.000', date '2014-06-04'),
  ("val1b", 8S, 16, 19L, float(17), 25D, 26E2, timestamp '2014-07-04 01:02:00.000', date '2014-07-04'),
  ("val3c", 17S, 16, 519L, float(17), 25D, 26E2, timestamp '2014-08-04 01:02:00.000', date '2014-08-04'),
  ("val3c", 17S, 16, 19L, float(17), 25D, 26E2, timestamp '2014-09-04 01:02:00.000', date '2014-09-05'),
  ("val1b", null, 16, 419L, float(17), 25D, 26E2, timestamp '2014-10-04 01:02:00.000', null),
  ("val1b", null, 16, 19L, float(17), 25D, 26E2, timestamp '2014-11-04 01:02:00.000', null),
  ("val3b", 8S, null, 719L, float(17), 25D, 26E2, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("val3b", 8S, null, 19L, float(17), 25D, 26E2, timestamp '2015-05-04 01:02:00.000', date '2015-05-04')
  as t3(t3a, t3b, t3c, t3d, t3e, t3f, t3g, t3h, t3i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 26 to line 2, column 34. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: float(int(11)).
~~~

**s42a subquery/in-subquery/simple-in:1** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t2 as select * from values
  ("t2a", 6S, 12, 14L, float(15), 20D, 20E2BD, timestamp '2014-04-04 01:01:00.000', date '2014-04-04'),
  ("t1b", 10S, 12, 19L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("t1b", 8S, 16, 119L, float(17), 25D, 26E2BD, timestamp '2015-05-04 01:01:00.000', date '2015-05-04'),
  ("t1c", 12S, 16, 219L, float(17), 25D, 26E2BD, timestamp '2016-05-04 01:01:00.000', date '2016-05-04'),
  ("t1b", null, 16, 319L, float(17), 25D, 26E2BD, timestamp '2017-05-04 01:01:00.000', null),
  ("t2e", 8S, null, 419L, float(17), 25D, 26E2BD, timestamp '2014-06-04 01:01:00.000', date '2014-06-04'),
  ("t1f", 19S, null, 519L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("t1b", 10S, 12, 19L, float(17), 25D, 26E2BD, timestamp '2014-06-04 01:01:00.000', date '2014-06-04'),
  ("t1b", 8S, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-07-04 01:01:00.000', date '2014-07-04'),
  ("t1c", 12S, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-08-04 01:01:00.000', date '2014-08-05'),
  ("t1e", 8S, null, 19L, float(17), 25D, 26E2BD, timestamp '2014-09-04 01:01:00.000', date '2014-09-04'),
  ("t1f", 19S, null, 19L, float(17), 25D, 26E2BD, timestamp '2014-10-04 01:01:00.000', date '2014-10-04'),
  ("t1b", null, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:01:00.000', null)
  as t2(t2a, t2b, t2c, t2d, t2e, t2f, t2g, t2h, t2i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 23 to line 2, column 31. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: float(int(11)).
~~~

**s42a subquery/in-subquery/simple-in:2** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t3 as select * from values
  ("t3a", 6S, 12, 110L, float(15), 20D, 20E2BD, timestamp '2014-04-04 01:02:00.000', date '2014-04-04'),
  ("t3a", 6S, 12, 10L, float(15), 20D, 20E2BD, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("t1b", 10S, 12, 219L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("t1b", 10S, 12, 19L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("t1b", 8S, 16, 319L, float(17), 25D, 26E2BD, timestamp '2014-06-04 01:02:00.000', date '2014-06-04'),
  ("t1b", 8S, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-07-04 01:02:00.000', date '2014-07-04'),
  ("t3c", 17S, 16, 519L, float(17), 25D, 26E2BD, timestamp '2014-08-04 01:02:00.000', date '2014-08-04'),
  ("t3c", 17S, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-09-04 01:02:00.000', date '2014-09-05'),
  ("t1b", null, 16, 419L, float(17), 25D, 26E2BD, timestamp '2014-10-04 01:02:00.000', null),
  ("t1b", null, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-11-04 01:02:00.000', null),
  ("t3b", 8S, null, 719L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ("t3b", 8S, null, 19L, float(17), 25D, 26E2BD, timestamp '2015-05-04 01:02:00.000', date '2015-05-04')
  as t3(t3a, t3b, t3c, t3d, t3e, t3f, t3g, t3h, t3i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 24 to line 2, column 32. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: float(int(11)).
~~~

**s42a subquery/scalar-subquery/scalar-subquery-predicate:5** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t2 as select * from values
  ('val2a', 6S, 12, 14L, float(15), 20D, 20E2BD, timestamp '2014-04-04 01:01:00.000', date '2014-04-04'),
  ('val1b', 10S, 12, 19L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ('val1b', 8S, 16, 119L, float(17), 25D, 26E2BD, timestamp '2015-05-04 01:01:00.000', date '2015-05-04'),
  ('val1c', 12S, 16, 219L, float(17), 25D, 26E2BD, timestamp '2016-05-04 01:01:00.000', date '2016-05-04'),
  ('val1b', null, 16, 319L, float(17), 25D, 26E2BD, timestamp '2017-05-04 01:01:00.000', null),
  ('val2e', 8S, null, 419L, float(17), 25D, 26E2BD, timestamp '2014-06-04 01:01:00.000', date '2014-06-04'),
  ('val1f', 19S, null, 519L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ('val1b', 10S, 12, 19L, float(17), 25D, 26E2BD, timestamp '2014-06-04 01:01:00.000', date '2014-06-04'),
  ('val1b', 8S, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-07-04 01:01:00.000', date '2014-07-04'),
  ('val1c', 12S, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-08-04 01:01:00.000', date '2014-08-05'),
  ('val1e', 8S, null, 19L, float(17), 25D, 26E2BD, timestamp '2014-09-04 01:01:00.000', date '2014-09-04'),
  ('val1f', 19S, null, 19L, float(17), 25D, 26E2BD, timestamp '2014-10-04 01:01:00.000', date '2014-10-04'),
  ('val1b', null, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:01:00.000', null)
  as t2(t2a, t2b, t2c, t2d, t2e, t2f, t2g, t2h, t2i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 25 to line 2, column 33. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: float(int(11)).
~~~

**s42a subquery/scalar-subquery/scalar-subquery-predicate:6** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t3 as select * from values
  ('val3a', 6S, 12, 110L, float(15), 20D, 20E2BD, timestamp '2014-04-04 01:02:00.000', date '2014-04-04'),
  ('val3a', 6S, 12, 10L, float(15), 20D, 20E2BD, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ('val1b', 10S, 12, 219L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ('val1b', 10S, 12, 19L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ('val1b', 8S, 16, 319L, float(17), 25D, 26E2BD, timestamp '2014-06-04 01:02:00.000', date '2014-06-04'),
  ('val1b', 8S, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-07-04 01:02:00.000', date '2014-07-04'),
  ('val3c', 17S, 16, 519L, float(17), 25D, 26E2BD, timestamp '2014-08-04 01:02:00.000', date '2014-08-04'),
  ('val3c', 17S, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-09-04 01:02:00.000', date '2014-09-05'),
  ('val1b', null, 16, 419L, float(17), 25D, 26E2BD, timestamp '2014-10-04 01:02:00.000', null),
  ('val1b', null, 16, 19L, float(17), 25D, 26E2BD, timestamp '2014-11-04 01:02:00.000', null),
  ('val3b', 8S, null, 719L, float(17), 25D, 26E2BD, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ('val3b', 8S, null, 19L, float(17), 25D, 26E2BD, timestamp '2015-05-04 01:02:00.000', date '2015-05-04')
  as t3(t3a, t3b, t3c, t3d, t3e, t3f, t3g, t3h, t3i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 26 to line 2, column 34. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: float(int(11)).
~~~

**s42a subquery/scalar-subquery/scalar-subquery-select:1** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t2 as select * from values
  ('val2a', 6S, 12, 14L, float(15), 20D, 20E2, timestamp '2014-04-04 01:01:00.000', date '2014-04-04'),
  ('val1b', 10S, 12, 19L, float(17), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ('val1b', 8S, 16, 119L, float(17), 25D, 26E2, timestamp '2015-05-04 01:01:00.000', date '2015-05-04'),
  ('val1c', 12S, 16, 219L, float(17), 25D, 26E2, timestamp '2016-05-04 01:01:00.000', date '2016-05-04'),
  ('val1b', null, 16, 319L, float(17), 25D, 26E2, timestamp '2017-05-04 01:01:00.000', null),
  ('val2e', 8S, null, 419L, float(17), 25D, 26E2, timestamp '2014-06-04 01:01:00.000', date '2014-06-04'),
  ('val1f', 19S, null, 519L, float(17), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ('val1b', 10S, 12, 19L, float(17), 25D, 26E2, timestamp '2014-06-04 01:01:00.000', date '2014-06-04'),
  ('val1b', 8S, 16, 19L, float(17), 25D, 26E2, timestamp '2014-07-04 01:01:00.000', date '2014-07-04'),
  ('val1c', 12S, 16, 19L, float(17), 25D, 26E2, timestamp '2014-08-04 01:01:00.000', date '2014-08-05'),
  ('val1e', 8S, null, 19L, float(17), 25D, 26E2, timestamp '2014-09-04 01:01:00.000', date '2014-09-04'),
  ('val1f', 19S, null, 19L, float(17), 25D, 26E2, timestamp '2014-10-04 01:01:00.000', date '2014-10-04'),
  ('val1b', null, 16, 19L, float(17), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', null)
  as t2(t2a, t2b, t2c, t2d, t2e, t2f, t2g, t2h, t2i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 25 to line 2, column 33. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: float(int(11)).
~~~

**s42a subquery/scalar-subquery/scalar-subquery-select:2** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t3 as select * from values
  ('val3a', 6S, 12, 110L, float(15), 20D, 20E2, timestamp '2014-04-04 01:02:00.000', date '2014-04-04'),
  ('val3a', 6S, 12, 10L, float(15), 20D, 20E2, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ('val1b', 10S, 12, 219L, float(17), 25D, 26E2, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ('val1b', 10S, 12, 19L, float(17), 25D, 26E2, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ('val1b', 8S, 16, 319L, float(17), 25D, 26E2, timestamp '2014-06-04 01:02:00.000', date '2014-06-04'),
  ('val1b', 8S, 16, 19L, float(17), 25D, 26E2, timestamp '2014-07-04 01:02:00.000', date '2014-07-04'),
  ('val3c', 17S, 16, 519L, float(17), 25D, 26E2, timestamp '2014-08-04 01:02:00.000', date '2014-08-04'),
  ('val3c', 17S, 16, 19L, float(17), 25D, 26E2, timestamp '2014-09-04 01:02:00.000', date '2014-09-05'),
  ('val1b', null, 16, 419L, float(17), 25D, 26E2, timestamp '2014-10-04 01:02:00.000', null),
  ('val1b', null, 16, 19L, float(17), 25D, 26E2, timestamp '2014-11-04 01:02:00.000', null),
  ('val3b', 8S, null, 719L, float(17), 25D, 26E2, timestamp '2014-05-04 01:02:00.000', date '2014-05-04'),
  ('val3b', 8S, null, 19L, float(17), 25D, 26E2, timestamp '2015-05-04 01:02:00.000', date '2015-05-04')
  as t3(t3a, t3b, t3c, t3d, t3e, t3f, t3g, t3h, t3i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 26 to line 2, column 34. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: float(int(11)).
~~~

#### s42a P2 簇: dialect error: INTERSECT does not support ALL qualifier. (23 条)

**s42a intersect-all:2** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT * FROM tab1
INTERSECT ALL
SELECT * FROM tab2
~~~
Spark 期望原文:
~~~
1	2
1	2
2	3
NULL	NULL
NULL	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: INTERSECT does not support ALL qualifier.
~~~

**s42a intersect-all:3** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT * FROM tab1
INTERSECT ALL
SELECT * FROM tab1 WHERE k = 1
~~~
Spark 期望原文:
~~~
1	2
1	2
1	3
1	3
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: INTERSECT does not support ALL qualifier.
~~~

**s42a intersect-all:4** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT * FROM tab1 WHERE k > 2
INTERSECT ALL
SELECT * FROM tab2
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: INTERSECT does not support ALL qualifier.
~~~

**s42a intersect-all:5** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT * FROM tab1
INTERSECT ALL
SELECT * FROM tab2 WHERE k > 3
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: INTERSECT does not support ALL qualifier.
~~~

**s42a intersect-all:6** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT * FROM tab1
INTERSECT ALL
SELECT CAST(1 AS BIGINT), CAST(2 AS BIGINT)
~~~
Spark 期望原文:
~~~
1	2
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: INTERSECT does not support ALL qualifier.
~~~

**s42a intersect-all:9** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT * FROM tab2
INTERSECT ALL
SELECT * FROM tab1
INTERSECT ALL
SELECT * FROM tab2
~~~
Spark 期望原文:
~~~
1	2
1	2
2	3
NULL	NULL
NULL	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: INTERSECT does not support ALL qualifier.
~~~

**s42a intersect-all:10** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT * FROM tab1
EXCEPT
SELECT * FROM tab2
UNION ALL
SELECT * FROM tab1
INTERSECT ALL
SELECT * FROM tab2
~~~
Spark 期望原文:
~~~
1	2
1	2
1	3
2	3
NULL	NULL
NULL	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: INTERSECT does not support ALL qualifier.
~~~

**s42a intersect-all:11** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT * FROM tab1
EXCEPT
SELECT * FROM tab2
EXCEPT
SELECT * FROM tab1
INTERSECT ALL
SELECT * FROM tab2
~~~
Spark 期望原文:
~~~
1	3
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: INTERSECT does not support ALL qualifier.
~~~

**s42a intersect-all:12** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
(
  (
    (
      SELECT * FROM tab1
      EXCEPT
      SELECT * FROM tab2
    )
    EXCEPT
    SELECT * FROM tab1
  )
  INTERSECT ALL
  SELECT * FROM tab2
)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: INTERSECT does not support ALL qualifier.
~~~

**s42a intersect-all:13** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT * 
FROM   (SELECT tab1.k, 
               tab2.v 
        FROM   tab1 
               JOIN tab2 
                 ON tab1.k = tab2.k)
INTERSECT ALL 
SELECT * 
FROM   (SELECT tab1.k, 
               tab2.v 
        FROM   tab1 
               JOIN tab2 
                 ON tab1.k = tab2.k)
~~~
Spark 期望原文:
~~~
1	2
1	2
1	2
1	2
1	2
1	2
1	2
1	2
2	3
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: INTERSECT does not support ALL qualifier.
~~~

**s42a intersect-all:14** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT * 
FROM   (SELECT tab1.k, 
               tab2.v 
        FROM   tab1 
               JOIN tab2 
                 ON tab1.k = tab2.k) 
INTERSECT ALL 
SELECT * 
FROM   (SELECT tab2.v AS k, 
               tab1.k AS v 
        FROM   tab1 
               JOIN tab2 
                 ON tab1.k = tab2.k)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: INTERSECT does not support ALL qualifier.
~~~

**s42a intersect-all:15** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT v FROM tab1 GROUP BY v
INTERSECT ALL
SELECT k FROM tab2 GROUP BY k
~~~
Spark 期望原文:
~~~
2
3
NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: INTERSECT does not support ALL qualifier.
~~~

**s42a intersect-all:17** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT * FROM tab1
EXCEPT
SELECT * FROM tab2
UNION ALL
SELECT * FROM tab1
INTERSECT ALL
SELECT * FROM tab2
~~~
Spark 期望原文:
~~~
1	2
1	2
2	3
NULL	NULL
NULL	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: INTERSECT does not support ALL qualifier.
~~~

**s42a subquery/exists-subquery/exists-joins-and-set-ops:19** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT *
FROM   emp
WHERE  EXISTS (SELECT *
               FROM   dept
               WHERE  dept_id = emp.dept_id and state = "CA"
               INTERSECT ALL
               SELECT *
               FROM   dept
               WHERE  dept_id = emp.dept_id and state = "TX")
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: INTERSECT does not support ALL qualifier.
~~~

**s42a subquery/exists-subquery/exists-joins-and-set-ops:23** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT *
FROM   emp
WHERE NOT EXISTS (SELECT *
               FROM   dept
               WHERE  dept_id = emp.dept_id and state = "CA"
               INTERSECT ALL
               SELECT *
               FROM   dept
               WHERE  dept_id = emp.dept_id and state = "TX")
~~~
Spark 期望原文:
~~~
100	emp 1	2005-01-01	100.0	10
100	emp 1	2005-01-01	100.0	10
200	emp 2	2003-01-01	200.0	10
300	emp 3	2002-01-01	300.0	20
400	emp 4	2005-01-01	400.0	30
500	emp 5	2001-01-01	400.0	NULL
600	emp 6 - no dept	2001-01-01	400.0	100
700	emp 7	2010-01-01	400.0	100
800	emp 8	2016-01-01	150.0	70
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: INTERSECT does not support ALL qualifier.
~~~

**s42a subquery/scalar-subquery/scalar-subquery-set-op:21** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT t0a, (SELECT sum(c) FROM
  (SELECT t1c as c
  FROM   t1
  WHERE  t1a = t0a
  INTERSECT ALL
  SELECT t2c as c
  FROM   t2
  WHERE  t2b = t0b)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	NULL
2	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: INTERSECT does not support ALL qualifier.
~~~

**s42a subquery/scalar-subquery/scalar-subquery-set-op:22** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT * FROM t0 WHERE t0a <
(SELECT sum(c) FROM
  (SELECT t1c as c
  FROM   t1
  WHERE  t1a = t0a
  INTERSECT ALL
  SELECT t2c as c
  FROM   t2
  WHERE  t2b = t0b)
)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: INTERSECT does not support ALL qualifier.
~~~

**s42a subquery/scalar-subquery/scalar-subquery-set-op:23** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT t0a, (SELECT sum(c) FROM
  (SELECT t1c as c
  FROM   t1
  WHERE  t1a = t0a
  INTERSECT ALL
  SELECT t2c as c
  FROM   t2
  WHERE  t2a = t0a)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	NULL
2	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: INTERSECT does not support ALL qualifier.
~~~

**s42a subquery/scalar-subquery/scalar-subquery-set-op:24** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT t0a, (SELECT sum(c) FROM
  (SELECT t1c as c
  FROM   t1
  WHERE  t1a > t0a
  INTERSECT ALL
  SELECT t2c as c
  FROM   t2
  WHERE  t2b <= t0b)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	NULL
2	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: INTERSECT does not support ALL qualifier.
~~~

**s42a subquery/scalar-subquery/scalar-subquery-set-op:25** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT t0a, (SELECT sum(t1c) FROM
  (SELECT t1c
  FROM   t1
  WHERE  t1a = t0a
  INTERSECT ALL
  SELECT t2c
  FROM   t2
  WHERE  t2b = t0b)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	NULL
2	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: INTERSECT does not support ALL qualifier.
~~~

**s42a subquery/scalar-subquery/scalar-subquery-set-op:26** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT t0a, (SELECT sum(t1a + 3 * t1b + 5 * t1c) FROM
  (SELECT t1c as t1a, t1a as t1b, t0a as t1c
  FROM   t1
  WHERE  t1a = t0a
  INTERSECT ALL
  SELECT t0a as t2b, t2c as t1a, t0b as t2c
  FROM   t2
  WHERE  t2b = t0b)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	NULL
2	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: INTERSECT does not support ALL qualifier.
~~~

**s42a subquery/scalar-subquery/scalar-subquery-set-op:27** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT t0a, (SELECT count(t1c) FROM
  (SELECT t1c
  FROM   t1
  WHERE  t1a = t0a
  INTERSECT ALL
  SELECT t2c
  FROM   t2
  WHERE  t2b = t0b)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	0
2	0
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: INTERSECT does not support ALL qualifier.
~~~

**s42a subquery/scalar-subquery/scalar-subquery-set-op:28** — 建议归类: P2 缺陷（R1 集合运算：EXCEPT/INTERSECT ALL，或按 Q2 文档 unsupported）
语句:
~~~sql
SELECT t0a, (SELECT sum(d) FROM
  (SELECT t1a - t0a as d
  FROM   t1
  INTERSECT ALL
  SELECT t2a - t0a as d
  FROM   t2)
)
FROM t0
~~~
Spark 期望原文:
~~~
1	0
2	-1
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: INTERSECT does not support ALL qualifier.
~~~

#### s42a P2 簇: dialect error: [PARSE_SYNTAX_ERROR] Syntax error at or near ? (mismatched input ? expecting {<EOF>, ?}). (15 条)

**s42a join-nearest-by:2** — 建议归类: P2（4.2 新语法 APPROX NEAREST，需评估实现/unsupported）
语句:
~~~sql
SELECT u.user_id, p.product
FROM users u JOIN products p
  APPROX NEAREST 1 BY SIMILARITY -abs(u.score - p.pscore)
~~~
Spark 期望原文:
~~~
1	A
2	B
3	B
~~~
SR 实际:
~~~
ERROR Getting syntax error at line 3, column 2. Detail message: [PARSE_SYNTAX_ERROR] Syntax error at or near 'APPROX' (mismatched input 'APPROX' expecting {<EOF>, ';'}).
~~~

**s42a join-nearest-by:3** — 建议归类: P2（4.2 新语法 APPROX NEAREST，需评估实现/unsupported）
语句:
~~~sql
SELECT *
FROM users u JOIN products p
  APPROX NEAREST 1 BY SIMILARITY -abs(u.score - p.pscore)
~~~
Spark 期望原文:
~~~
1	10.0	A	11.0
2	20.0	B	22.0
3	30.0	B	22.0
~~~
SR 实际:
~~~
ERROR Getting syntax error at line 3, column 2. Detail message: [PARSE_SYNTAX_ERROR] Syntax error at or near 'APPROX' (mismatched input 'APPROX' expecting {<EOF>, ';'}).
~~~

**s42a join-nearest-by:4** — 建议归类: P2（4.2 新语法 APPROX NEAREST，需评估实现/unsupported）
语句:
~~~sql
SELECT *
FROM users u LEFT OUTER JOIN products p
  APPROX NEAREST 1 BY SIMILARITY -abs(u.score - p.pscore)
~~~
Spark 期望原文:
~~~
1	10.0	A	11.0
2	20.0	B	22.0
3	30.0	B	22.0
~~~
SR 实际:
~~~
ERROR Getting syntax error at line 3, column 2. Detail message: [PARSE_SYNTAX_ERROR] Syntax error at or near 'APPROX' (mismatched input 'APPROX' expecting {<EOF>, ';'}).
~~~

**s42a join-nearest-by:5** — 建议归类: P2（4.2 新语法 APPROX NEAREST，需评估实现/unsupported）
语句:
~~~sql
SELECT u.user_id, p.product, p.pscore
FROM users u JOIN products p
  APPROX NEAREST 2 BY DISTANCE abs(u.score - p.pscore)
~~~
Spark 期望原文:
~~~
1	A	11.0
1	C	5.0
2	A	11.0
2	B	22.0
3	A	11.0
3	B	22.0
~~~
SR 实际:
~~~
ERROR Getting syntax error at line 3, column 2. Detail message: [PARSE_SYNTAX_ERROR] Syntax error at or near 'APPROX' (mismatched input 'APPROX' expecting {<EOF>, ';'}).
~~~

**s42a join-nearest-by:6** — 建议归类: P2 缺陷（语法/解析）
语句:
~~~sql
SELECT u.user_id, p.product
FROM users u INNER JOIN products p
  EXACT NEAREST BY SIMILARITY -abs(u.score - p.pscore)
~~~
Spark 期望原文:
~~~
1	A
2	B
3	B
~~~
SR 实际:
~~~
ERROR Getting syntax error at line 3, column 2. Detail message: [PARSE_SYNTAX_ERROR] Syntax error at or near 'EXACT' (mismatched input 'EXACT' expecting {<EOF>, ';'}).
~~~

**s42a join-nearest-by:7** — 建议归类: P2（4.2 新语法 APPROX NEAREST，需评估实现/unsupported）
语句:
~~~sql
SELECT u.user_id, p.product
FROM users u LEFT OUTER JOIN (SELECT * FROM products WHERE false) p
  APPROX NEAREST 1 BY SIMILARITY -abs(u.score - p.pscore)
~~~
Spark 期望原文:
~~~
1	NULL
2	NULL
3	NULL
~~~
SR 实际:
~~~
ERROR Getting syntax error at line 3, column 2. Detail message: [PARSE_SYNTAX_ERROR] Syntax error at or near 'APPROX' (mismatched input 'APPROX' expecting {<EOF>, ';'}).
~~~

**s42a join-nearest-by:8** — 建议归类: P2（4.2 新语法 APPROX NEAREST，需评估实现/unsupported）
语句:
~~~sql
SELECT u.user_id, p.product
FROM users u INNER JOIN (SELECT * FROM products WHERE false) p
  APPROX NEAREST 1 BY SIMILARITY -abs(u.score - p.pscore)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting syntax error at line 3, column 2. Detail message: [PARSE_SYNTAX_ERROR] Syntax error at or near 'APPROX' (mismatched input 'APPROX' expecting {<EOF>, ';'}).
~~~

**s42a join-nearest-by:9** — 建议归类: P2（4.2 新语法 APPROX NEAREST，需评估实现/unsupported）
语句:
~~~sql
SELECT u.user_id, p.product
FROM users u INNER JOIN products p
  APPROX NEAREST 1 BY DISTANCE abs(u.score - p.pscore)
~~~
Spark 期望原文:
~~~
1	A
2	B
3	B
~~~
SR 实际:
~~~
ERROR Getting syntax error at line 3, column 2. Detail message: [PARSE_SYNTAX_ERROR] Syntax error at or near 'APPROX' (mismatched input 'APPROX' expecting {<EOF>, ';'}).
~~~

**s42a join-nearest-by:10** — 建议归类: P2（4.2 新语法 APPROX NEAREST，需评估实现/unsupported）
语句:
~~~sql
SELECT a.user_id AS a_id, b.user_id AS b_id
FROM users a JOIN users b
  APPROX NEAREST 1 BY DISTANCE abs(a.score - b.score)
ORDER BY a.user_id, b.user_id
~~~
Spark 期望原文:
~~~
1	1
2	2
3	3
~~~
SR 实际:
~~~
ERROR Getting syntax error at line 3, column 2. Detail message: [PARSE_SYNTAX_ERROR] Syntax error at or near 'APPROX' (mismatched input 'APPROX' expecting {<EOF>, ';'}).
~~~

**s42a join-nearest-by:18** — 建议归类: P2（4.2 新语法 APPROX NEAREST，需评估实现/unsupported）
语句:
~~~sql
EXPLAIN
SELECT u.user_id, p.product
FROM users u JOIN products p
  APPROX NEAREST 1 BY SIMILARITY rand(0) + p.pscore
~~~
Spark 期望原文:
~~~
== Physical Plan ==
AdaptiveSparkPlan isFinalPlan=false
+- Project [user_id#x, product#x]
   +- Generate inline(__nearest_matches__#x), [user_id#x], false, [product#x, pscore#x]
      +- Filter ((size(__nearest_matches__#x, false) > 0) AND isnotnull(__nearest_matches__#x))
         +- SortAggregate(key=[__qid#x], functions=[first(user_id#x, false), max_by(named_struct(product, product#x, pscore, pscore#x), __ranking__#x, 1, false, 0, 0)])
            +- Sort [__qid#x ASC NULLS FIRST], false, 0
               +- Exchange hashpartitioning(__qid#x, 4), ENSURE_REQUIREMENTS, [plan_id=x]
                  +- SortAggregate(key=[__qid#x], functions=[partial_first(user_id#x, false), partial_max_by(named_struct(product, product#x, pscore, pscore#x), __ranking__#x, 1, false, 0, 0)])
                     +- Sort [__qid#x ASC NULLS FIRST], false, 0
                        +- Project [user_id#x, __qid#x, product#x, pscore#x, (rand(0) + cast(pscore#x as double)) AS __ranking__#x]
                           +- BroadcastNestedLoopJoin BuildLeft, Inner
                              :- BroadcastExchange IdentityBroadcastMode, [plan_id=x]
                              :  +- Project [col1#x AS user_id#x, uuid(Some(x)) AS __qid#x]
                              :     +- LocalTableScan [col1#x, col2#x]
                              +- Project [col1#x AS product#x, col2#x AS pscore#x]
                                 +- LocalTableScan [col1#x, col2#x]
~~~
SR 实际:
~~~
ERROR Getting syntax error at line 4, column 2. Detail message: [PARSE_SYNTAX_ERROR] Syntax error at or near 'APPROX' (mismatched input 'APPROX' expecting {<EOF>, ';'}).
~~~

**s42a join-nearest-by:19** — 建议归类: P2（4.2 新语法 APPROX NEAREST，需评估实现/unsupported）
语句:
~~~sql
EXPLAIN
SELECT u.user_id, p.product
FROM users u JOIN products p
  APPROX NEAREST 2 BY DISTANCE abs(u.score - p.pscore)
WHERE u.user_id > 1
~~~
Spark 期望原文:
~~~
== Physical Plan ==
AdaptiveSparkPlan isFinalPlan=false
+- Project [user_id#x, product#x]
   +- Generate inline(__nearest_matches__#x), [user_id#x], false, [product#x, pscore#x]
      +- Filter ((size(__nearest_matches__#x, false) > 0) AND isnotnull(__nearest_matches__#x))
         +- SortAggregate(key=[__qid#x], functions=[first(user_id#x, false), min_by(named_struct(product, product#x, pscore, pscore#x), abs((score#x - pscore#x)), 2, true, 0, 0)])
            +- Sort [__qid#x ASC NULLS FIRST], false, 0
               +- Exchange hashpartitioning(__qid#x, 4), ENSURE_REQUIREMENTS, [plan_id=x]
                  +- SortAggregate(key=[__qid#x], functions=[partial_first(user_id#x, false), partial_min_by(named_struct(product, product#x, pscore, pscore#x), abs((score#x - pscore#x)), 2, true, 0, 0)])
                     +- Sort [__qid#x ASC NULLS FIRST], false, 0
                        +- BroadcastNestedLoopJoin BuildRight, Inner
                           :- Filter (user_id#x > 1)
                           :  +- Project [col1#x AS user_id#x, col2#x AS score#x, uuid(Some(x)) AS __qid#x]
                           :     +- LocalTableScan [col1#x, col2#x]
                           +- BroadcastExchange IdentityBroadcastMode, [plan_id=x]
                              +- Project [col1#x AS product#x, col2#x AS pscore#x]
                                 +- LocalTableScan [col1#x, col2#x]
~~~
SR 实际:
~~~
ERROR Getting syntax error at line 4, column 2. Detail message: [PARSE_SYNTAX_ERROR] Syntax error at or near 'APPROX' (mismatched input 'APPROX' expecting {<EOF>, ';'}).
~~~

**s42a join-nearest-by:20** — 建议归类: P2（4.2 新语法 APPROX NEAREST，需评估实现/unsupported）
语句:
~~~sql
EXPLAIN
SELECT u.user_id, p.product
FROM users u JOIN products p
  APPROX NEAREST 2 BY DISTANCE abs(u.score - p.pscore)
WHERE p.product != 'C'
~~~
Spark 期望原文:
~~~
== Physical Plan ==
AdaptiveSparkPlan isFinalPlan=false
+- Project [user_id#x, product#x]
   +- Filter (isnotnull(product#x) AND NOT (product#x = C))
      +- Generate inline(__nearest_matches__#x), [user_id#x], false, [product#x, pscore#x]
         +- Filter ((size(__nearest_matches__#x, false) > 0) AND isnotnull(__nearest_matches__#x))
            +- SortAggregate(key=[__qid#x], functions=[first(user_id#x, false), min_by(named_struct(product, product#x, pscore, pscore#x), abs((score#x - pscore#x)), 2, true, 0, 0)])
               +- Sort [__qid#x ASC NULLS FIRST], false, 0
                  +- Exchange hashpartitioning(__qid#x, 4), ENSURE_REQUIREMENTS, [plan_id=x]
                     +- SortAggregate(key=[__qid#x], functions=[partial_first(user_id#x, false), partial_min_by(named_struct(product, product#x, pscore, pscore#x), abs((score#x - pscore#x)), 2, true, 0, 0)])
                        +- Sort [__qid#x ASC NULLS FIRST], false, 0
                           +- BroadcastNestedLoopJoin BuildRight, Inner
                              :- Project [col1#x AS user_id#x, col2#x AS score#x, uuid(Some(x)) AS __qid#x]
                              :  +- LocalTableScan [col1#x, col2#x]
                              +- BroadcastExchange IdentityBroadcastMode, [plan_id=x]
                                 +- Project [col1#x AS product#x, col2#x AS pscore#x]
                                    +- LocalTableScan [col1#x, col2#x]
~~~
SR 实际:
~~~
ERROR Getting syntax error at line 4, column 2. Detail message: [PARSE_SYNTAX_ERROR] Syntax error at or near 'APPROX' (mismatched input 'APPROX' expecting {<EOF>, ';'}).
~~~

**s42a join-nearest-by:25** — 建议归类: P2（4.2 新语法 APPROX NEAREST，需评估实现/unsupported）
语句:
~~~sql
SELECT u.user_id, COUNT(*) AS num_matches
FROM users u JOIN tied_products p
  APPROX NEAREST 2 BY DISTANCE abs(u.score - p.pscore)
GROUP BY u.user_id
ORDER BY u.user_id
~~~
Spark 期望原文:
~~~
1	2
2	2
3	2
~~~
SR 实际:
~~~
ERROR Getting syntax error at line 3, column 2. Detail message: [PARSE_SYNTAX_ERROR] Syntax error at or near 'APPROX' (mismatched input 'APPROX' expecting {<EOF>, ';'}).
~~~

**s42a subquery/in-subquery/not-in-unit-tests-multi-column:2** — 建议归类: P2 缺陷（语法/解析）
语句:
~~~sql
SELECT *
FROM   m
WHERE  (a, b) NOT IN (SELECT *
                      FROM   s
                      WHERE  d > 5.0) -- Matches no rows
~~~
Spark 期望原文:
~~~
2	3.0
4	5.0
NULL	1.0
NULL	NULL
~~~
SR 实际:
~~~
ERROR Getting syntax error at line 7, column 0. Detail message: [PARSE_SYNTAX_ERROR] Syntax error at or near 'select' (mismatched input 'select' expecting {<EOF>, ';'}).
~~~

**s42a subquery/in-subquery/not-in-unit-tests-single-column:2** — 建议归类: P2 缺陷（语法/解析）
语句:
~~~sql
SELECT *
FROM   m
WHERE  a NOT IN (SELECT c
                 FROM   s
                 WHERE  d > 10.0) -- (empty subquery)
~~~
Spark 期望原文:
~~~
2	3.0
4	5.0
NULL	1.0
~~~
SR 实际:
~~~
ERROR Getting syntax error at line 7, column 0. Detail message: [PARSE_SYNTAX_ERROR] Syntax error at or near 'select' (mismatched input 'select' expecting {<EOF>, ';'}).
~~~

#### s42a P2 簇: dialect error: ERROR Unknown error (13 条)

**s42a subquery/exists-subquery/exists-in-join-condition:21** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
select * from x left semi join y on x1 = y1 and exists (select * from z where z2 = y2) order by x1, x2
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Unknown error
~~~

**s42a subquery/exists-subquery/exists-in-join-condition:22** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
select * from x left semi join y on x1 = y1 and not exists (select * from z where z2 = y2) order by x1, x2
~~~
Spark 期望原文:
~~~
1	1
~~~
SR 实际:
~~~
ERROR Unknown error
~~~

**s42a subquery/exists-subquery/exists-in-join-condition:25** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
select * from x left anti join y on x1 = y1 and exists (select * from z where z2 = y2) order by x1, x2
~~~
Spark 期望原文:
~~~
1	1
2	1
3	4
~~~
SR 实际:
~~~
ERROR Unknown error
~~~

**s42a subquery/exists-subquery/exists-in-join-condition:26** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
select * from x left anti join y on x1 = y1 and not exists (select * from z where z2 = y2) order by x1, x2
~~~
Spark 期望原文:
~~~
2	1
3	4
~~~
SR 实际:
~~~
ERROR Unknown error
~~~

**s42a subquery/in-subquery/in-subquery-in-join-condition:17** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
select * from x left semi join y on x1 = y1 and y2 IN (select z1 from z where z2 = y2) order by x1, x2
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Unknown error
~~~

**s42a subquery/in-subquery/in-subquery-in-join-condition:18** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
select * from x left semi join y on x1 = y1 and y2 not IN (select z1 from z where z2 = y2) order by x1, x2
~~~
Spark 期望原文:
~~~
1	1
~~~
SR 实际:
~~~
ERROR Unknown error
~~~

**s42a subquery/in-subquery/in-subquery-in-join-condition:21** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
select * from x left anti join y on x1 = y1 and y2 IN (select z1 from z where z2 = y2) order by x1, x2
~~~
Spark 期望原文:
~~~
1	1
2	1
3	4
~~~
SR 实际:
~~~
ERROR Unknown error
~~~

**s42a subquery/in-subquery/in-subquery-in-join-condition:22** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
select * from x left anti join y on x1 = y1 and y2 not IN (select z1 from z where z2 = y2) order by x1, x2
~~~
Spark 期望原文:
~~~
2	1
3	4
~~~
SR 实际:
~~~
ERROR Unknown error
~~~

**s42a subquery/scalar-subquery/scalar-subquery-predicate:53** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
SELECT * FROM t0 WHERE t0a <
(SELECT sum(t1c) FROM
  (SELECT t1c
   FROM   t1 JOIN t2 ON (t1a = t0a AND t2b = t1b))
)
~~~
Spark 期望原文:
~~~
1	1
~~~
SR 实际:
~~~
ERROR Unknown error
~~~

**s42a subquery/scalar-subquery/scalar-subquery-predicate:54** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
SELECT * FROM t0 WHERE t0a <
(SELECT sum(t1c) FROM
  (SELECT t1c
   FROM   t1 JOIN t2 ON (t1a < t0a AND t2b >= t1b))
)
~~~
Spark 期望原文:
~~~
2	0
~~~
SR 实际:
~~~
ERROR Unknown error
~~~

**s42a subquery/scalar-subquery/scalar-subquery-predicate:55** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
SELECT * FROM t0 WHERE t0a <
(SELECT sum(t1c) FROM
  (SELECT t1c
  FROM  t1 LEFT JOIN t2 ON (t1a = t0a AND t2b = t0b))
)
~~~
Spark 期望原文:
~~~
1	1
2	0
~~~
SR 实际:
~~~
ERROR Unknown error
~~~

**s42a subquery/scalar-subquery/scalar-subquery-set-op:57** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
SELECT t0a, (SELECT sum(t1b) FROM
  (SELECT t1b
  FROM   t1 join t2 ON (t1a = t0a and t1b = t2b)
  UNION ALL
  SELECT t2b
  FROM   t1 join t2 ON (t2a = t0a and t1a = t2a))
)
FROM t0
~~~
Spark 期望原文:
~~~
1	2
2	NULL
~~~
SR 实际:
~~~
ERROR Unknown error
~~~

**s42a subquery/scalar-subquery/scalar-subquery-set-op:58** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
SELECT t0a, (SELECT sum(t1b) FROM
  (SELECT t1b
  FROM   t1 left join t2 ON (t1a = t0a and t1b = t2b)
  UNION ALL
  SELECT t2b
  FROM   t1 join t2 ON (t2a = t0a + 1 and t1a = t2a))
)
FROM t0
~~~
Spark 期望原文:
~~~
1	1
2	1
~~~
SR 实际:
~~~
ERROR Unknown error
~~~

#### s42a P2 簇: dialect error: No matching function with signature: float(decimal(N, N)).. (13 条)

**s42a subquery/in-subquery/in-group-by:0** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t1 as select * from values
  ("t1a", 6S, 8, 10L, float(15.0), 20D, 20E2BD, timestamp '2014-04-04 01:00:00.000', date '2014-04-04'),
  ("t1b", 8S, 16, 19L, float(17.0), 25D, 26E2BD, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("t1a", 16S, 12, 21L, float(15.0), 20D, 20E2BD, timestamp '2014-06-04 01:02:00.001', date '2014-06-04'),
  ("t1a", 16S, 12, 10L, float(15.0), 20D, 20E2BD, timestamp '2014-07-04 01:01:00.000', date '2014-07-04'),
  ("t1c", 8S, 16, 19L, float(17.0), 25D, 26E2BD, timestamp '2014-05-04 01:02:00.001', date '2014-05-05'),
  ("t1d", null, 16, 22L, float(17.0), 25D, 26E2BD, timestamp '2014-06-04 01:01:00.000', null),
  ("t1d", null, 16, 19L, float(17.0), 25D, 26E2BD, timestamp '2014-07-04 01:02:00.001', null),
  ("t1e", 10S, null, 25L, float(17.0), 25D, 26E2BD, timestamp '2014-08-04 01:01:00.000', date '2014-08-04'),
  ("t1e", 10S, null, 19L, float(17.0), 25D, 26E2BD, timestamp '2014-09-04 01:02:00.001', date '2014-09-04'),
  ("t1d", 10S, null, 12L, float(17.0), 25D, 26E2BD, timestamp '2015-05-04 01:01:00.000', date '2015-05-04'),
  ("t1a", 6S, 8, 10L, float(15.0), 20D, 20E2BD, timestamp '2014-04-04 01:02:00.001', date '2014-04-04'),
  ("t1e", 10S, null, 19L, float(17.0), 25D, 26E2BD, timestamp '2014-05-04 01:01:00.000', date '2014-05-04')
  as t1(t1a, t1b, t1c, t1d, t1e, t1f, t1g, t1h, t1i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 22 to line 2, column 32. Detail message: No matching function with signature: float(decimal(3, 1))..
~~~

**s42a subquery/in-subquery/in-having:0** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t1 as select * from values
  ("val1a", 6S, 8, 10L, float(15.0), 20D, 20E2, timestamp '2014-04-04 01:00:00.000', date '2014-04-04'),
  ("val1b", 8S, 16, 19L, float(17.0), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("val1a", 16S, 12, 21L, float(15.0), 20D, 20E2, timestamp '2014-06-04 01:02:00.001', date '2014-06-04'),
  ("val1a", 16S, 12, 10L, float(15.0), 20D, 20E2, timestamp '2014-07-04 01:01:00.000', date '2014-07-04'),
  ("val1c", 8S, 16, 19L, float(17.0), 25D, 26E2, timestamp '2014-05-04 01:02:00.001', date '2014-05-05'),
  ("val1d", null, 16, 22L, float(17.0), 25D, 26E2, timestamp '2014-06-04 01:01:00.000', null),
  ("val1d", null, 16, 19L, float(17.0), 25D, 26E2, timestamp '2014-07-04 01:02:00.001', null),
  ("val1e", 10S, null, 25L, float(17.0), 25D, 26E2, timestamp '2014-08-04 01:01:00.000', date '2014-08-04'),
  ("val1e", 10S, null, 19L, float(17.0), 25D, 26E2, timestamp '2014-09-04 01:02:00.001', date '2014-09-04'),
  ("val1d", 10S, null, 12L, float(17.0), 25D, 26E2, timestamp '2015-05-04 01:01:00.000', date '2015-05-04'),
  ("val1a", 6S, 8, 10L, float(15.0), 20D, 20E2, timestamp '2014-04-04 01:02:00.001', date '2014-04-04'),
  ("val1e", 10S, null, 19L, float(17.0), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', date '2014-05-04')
  as t1(t1a, t1b, t1c, t1d, t1e, t1f, t1g, t1h, t1i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 24 to line 2, column 34. Detail message: No matching function with signature: float(decimal(3, 1))..
~~~

**s42a subquery/in-subquery/in-joins:0** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t1 as select * from values
  ("val1a", 6S, 8, 10L, float(15.0), 20D, 20E2, timestamp '2014-04-04 01:00:00.000', date '2014-04-04'),
  ("val1b", 8S, 16, 19L, float(17.0), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("val1a", 16S, 12, 21L, float(15.0), 20D, 20E2, timestamp '2014-06-04 01:02:00.001', date '2014-06-04'),
  ("val1a", 16S, 12, 10L, float(15.0), 20D, 20E2, timestamp '2014-07-04 01:01:00.000', date '2014-07-04'),
  ("val1c", 8S, 16, 19L, float(17.0), 25D, 26E2, timestamp '2014-05-04 01:02:00.001', date '2014-05-05'),
  ("val1d", null, 16, 22L, float(17.0), 25D, 26E2, timestamp '2014-06-04 01:01:00.000', null),
  ("val1d", null, 16, 19L, float(17.0), 25D, 26E2, timestamp '2014-07-04 01:02:00.001', null),
  ("val1e", 10S, null, 25L, float(17.0), 25D, 26E2, timestamp '2014-08-04 01:01:00.000', date '2014-08-04'),
  ("val1e", 10S, null, 19L, float(17.0), 25D, 26E2, timestamp '2014-09-04 01:02:00.001', date '2014-09-04'),
  ("val1d", 10S, null, 12L, float(17.0), 25D, 26E2, timestamp '2015-05-04 01:01:00.000', date '2015-05-04'),
  ("val1a", 6S, 8, 10L, float(15.0), 20D, 20E2, timestamp '2014-04-04 01:02:00.001', date '2014-04-04'),
  ("val1e", 10S, null, 19L, float(17.0), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', date '2014-05-04')
  as t1(t1a, t1b, t1c, t1d, t1e, t1f, t1g, t1h, t1i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 24 to line 2, column 34. Detail message: No matching function with signature: float(decimal(3, 1))..
~~~

**s42a subquery/in-subquery/in-limit:0** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t1 as select * from values
  ("val1a", 6S, 8, 10L, float(15.0), 20D, 20E2BD, timestamp '2014-04-04 01:00:00.000', date '2014-04-04'),
  ("val1b", 8S, 16, 19L, float(17.0), 25D, 26E2BD, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("val1a", 16S, 12, 21L, float(15.0), 20D, 20E2BD, timestamp '2014-06-04 01:02:00.001', date '2014-06-04'),
  ("val1a", 16S, 12, 10L, float(15.0), 20D, 20E2BD, timestamp '2014-07-04 01:01:00.000', date '2014-07-04'),
  ("val1c", 8S, 16, 19L, float(17.0), 25D, 26E2BD, timestamp '2014-05-04 01:02:00.001', date '2014-05-05'),
  ("val1d", null, 16, 22L, float(17.0), 25D, 26E2BD, timestamp '2014-06-04 01:01:00.000', null),
  ("val1d", null, 16, 19L, float(17.0), 25D, 26E2BD, timestamp '2014-07-04 01:02:00.001', null),
  ("val1e", 10S, null, 25L, float(17.0), 25D, 26E2BD, timestamp '2014-08-04 01:01:00.000', date '2014-08-04'),
  ("val1e", 10S, null, 19L, float(17.0), 25D, 26E2BD, timestamp '2014-09-04 01:02:00.001', date '2014-09-04'),
  ("val1d", 10S, null, 12L, float(17.0), 25D, 26E2BD, timestamp '2015-05-04 01:01:00.000', date '2015-05-04'),
  ("val1a", 6S, 8, 10L, float(15.0), 20D, 20E2BD, timestamp '2014-04-04 01:02:00.001', date '2014-04-04'),
  ("val1e", 10S, null, 19L, float(17.0), 25D, 26E2BD, timestamp '2014-05-04 01:01:00.000', date '2014-05-04')
  as t1(t1a, t1b, t1c, t1d, t1e, t1f, t1g, t1h, t1i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 24 to line 2, column 34. Detail message: No matching function with signature: float(decimal(3, 1))..
~~~

**s42a subquery/in-subquery/in-multiple-columns:0** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t1 as select * from values
  ("val1a", 6S, 8, 10L, float(15.0), 20D, 20E2, timestamp '2014-04-04 01:00:00.000', date '2014-04-04'),
  ("val1b", 8S, 16, 19L, float(17.0), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("val1a", 16S, 12, 21L, float(15.0), 20D, 20E2, timestamp '2014-06-04 01:02:00.001', date '2014-06-04'),
  ("val1a", 16S, 12, 10L, float(15.0), 20D, 20E2, timestamp '2014-07-04 01:01:00.000', date '2014-07-04'),
  ("val1c", 8S, 16, 19L, float(17.0), 25D, 26E2, timestamp '2014-05-04 01:02:00.001', date '2014-05-05'),
  ("val1d", null, 16, 22L, float(17.0), 25D, 26E2, timestamp '2014-06-04 01:01:00.000', null),
  ("val1d", null, 16, 19L, float(17.0), 25D, 26E2, timestamp '2014-07-04 01:02:00.001', null),
  ("val1e", 10S, null, 25L, float(17.0), 25D, 26E2, timestamp '2014-08-04 01:01:00.000', date '2014-08-04'),
  ("val1e", 10S, null, 19L, float(17.0), 25D, 26E2, timestamp '2014-09-04 01:02:00.001', date '2014-09-04'),
  ("val1d", 10S, null, 12L, float(17.0), 25D, 26E2, timestamp '2015-05-04 01:01:00.000', date '2015-05-04'),
  ("val1a", 6S, 8, 10L, float(15.0), 20D, 20E2, timestamp '2014-04-04 01:02:00.001', date '2014-04-04'),
  ("val1e", 10S, null, 19L, float(17.0), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', date '2014-05-04')
  as t1(t1a, t1b, t1c, t1d, t1e, t1f, t1g, t1h, t1i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 24 to line 2, column 34. Detail message: No matching function with signature: float(decimal(3, 1))..
~~~

**s42a subquery/in-subquery/in-order-by:0** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t1 as select * from values
  ("val1a", 6S, 8, 10L, float(15.0), 20D, 20E2BD, timestamp '2014-04-04 01:00:00.000', date '2014-04-04'),
  ("val1b", 8S, 16, 19L, float(17.0), 25D, 26E2BD, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("val1a", 16S, 12, 21L, float(15.0), 20D, 20E2BD, timestamp '2014-06-04 01:02:00.001', date '2014-06-04'),
  ("val1a", 16S, 12, 10L, float(15.0), 20D, 20E2BD, timestamp '2014-07-04 01:01:00.000', date '2014-07-04'),
  ("val1c", 8S, 16, 19L, float(17.0), 25D, 26E2BD, timestamp '2014-05-04 01:02:00.001', date '2014-05-05'),
  ("val1d", null, 16, 22L, float(17.0), 25D, 26E2BD, timestamp '2014-06-04 01:01:00.000', null),
  ("val1d", null, 16, 19L, float(17.0), 25D, 26E2BD, timestamp '2014-07-04 01:02:00.001', null),
  ("val1e", 10S, null, 25L, float(17.0), 25D, 26E2BD, timestamp '2014-08-04 01:01:00.000', date '2014-08-04'),
  ("val1e", 10S, null, 19L, float(17.0), 25D, 26E2BD, timestamp '2014-09-04 01:02:00.001', date '2014-09-04'),
  ("val1d", 10S, null, 12L, float(17.0), 25D, 26E2BD, timestamp '2015-05-04 01:01:00.000', date '2015-05-04'),
  ("val1a", 6S, 8, 10L, float(15.0), 20D, 20E2BD, timestamp '2014-04-04 01:02:00.001', date '2014-04-04'),
  ("val1e", 10S, null, 19L, float(17.0), 25D, 26E2BD, timestamp '2014-05-04 01:01:00.000', date '2014-05-04')
  as t1(t1a, t1b, t1c, t1d, t1e, t1f, t1g, t1h, t1i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 24 to line 2, column 34. Detail message: No matching function with signature: float(decimal(3, 1))..
~~~

**s42a subquery/in-subquery/in-set-operations:0** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t1 as select * from values
  ("val1a", 6S, 8, 10L, float(15.0), 20D, 20E2BD, timestamp '2014-04-04 01:00:00.000', date '2014-04-04'),
  ("val1b", 8S, 16, 19L, float(17.0), 25D, 26E2BD, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("val1a", 16S, 12, 21L, float(15.0), 20D, 20E2BD, timestamp '2014-06-04 01:02:00.001', date '2014-06-04'),
  ("val1a", 16S, 12, 10L, float(15.0), 20D, 20E2BD, timestamp '2014-07-04 01:01:00.000', date '2014-07-04'),
  ("val1c", 8S, 16, 19L, float(17.0), 25D, 26E2BD, timestamp '2014-05-04 01:02:00.001', date '2014-05-05'),
  ("val1d", null, 16, 22L, float(17.0), 25D, 26E2BD, timestamp '2014-06-04 01:01:00.000', null),
  ("val1d", null, 16, 19L, float(17.0), 25D, 26E2BD, timestamp '2014-07-04 01:02:00.001', null),
  ("val1e", 10S, null, 25L, float(17.0), 25D, 26E2BD, timestamp '2014-08-04 01:01:00.000', date '2014-08-04'),
  ("val1e", 10S, null, 19L, float(17.0), 25D, 26E2BD, timestamp '2014-09-04 01:02:00.001', date '2014-09-04'),
  ("val1d", 10S, null, 12L, float(17.0), 25D, 26E2BD, timestamp '2015-05-04 01:01:00.000', date '2015-05-04'),
  ("val1a", 6S, 8, 10L, float(15.0), 20D, 20E2BD, timestamp '2014-04-04 01:02:00.001', date '2014-04-04'),
  ("val1e", 10S, null, 19L, float(17.0), 25D, 26E2BD, timestamp '2014-05-04 01:01:00.000', date '2014-05-04')
  as t1(t1a, t1b, t1c, t1d, t1e, t1f, t1g, t1h, t1i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 24 to line 2, column 34. Detail message: No matching function with signature: float(decimal(3, 1))..
~~~

**s42a subquery/in-subquery/in-with-cte:0** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t1 as select * from values
  ("val1a", 6S, 8, 10L, float(15.0), 20D, 20E2, timestamp '2014-04-04 01:00:00.000', date '2014-04-04'),
  ("val1b", 8S, 16, 19L, float(17.0), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("val1a", 16S, 12, 21L, float(15.0), 20D, 20E2, timestamp '2014-06-04 01:02:00.001', date '2014-06-04'),
  ("val1a", 16S, 12, 10L, float(15.0), 20D, 20E2, timestamp '2014-07-04 01:01:00.000', date '2014-07-04'),
  ("val1c", 8S, 16, 19L, float(17.0), 25D, 26E2, timestamp '2014-05-04 01:02:00.001', date '2014-05-05'),
  ("val1d", null, 16, 22L, float(17.0), 25D, 26E2, timestamp '2014-06-04 01:01:00.000', null),
  ("val1d", null, 16, 19L, float(17.0), 25D, 26E2, timestamp '2014-07-04 01:02:00.001', null),
  ("val1e", 10S, null, 25L, float(17.0), 25D, 26E2, timestamp '2014-08-04 01:01:00.000', date '2014-08-04'),
  ("val1e", 10S, null, 19L, float(17.0), 25D, 26E2, timestamp '2014-09-04 01:02:00.001', date '2014-09-04'),
  ("val1d", 10S, null, 12L, float(17.0), 25D, 26E2, timestamp '2015-05-04 01:01:00.000', date '2015-05-04'),
  ("val1a", 6S, 8, 10L, float(15.0), 20D, 20E2, timestamp '2014-04-04 01:02:00.001', date '2014-04-04'),
  ("val1e", 10S, null, 19L, float(17.0), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', date '2014-05-04')
  as t1(t1a, t1b, t1c, t1d, t1e, t1f, t1g, t1h, t1i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 24 to line 2, column 34. Detail message: No matching function with signature: float(decimal(3, 1))..
~~~

**s42a subquery/in-subquery/not-in-group-by:0** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t1 as select * from values
  ("val1a", 6S, 8, 10L, float(15.0), 20D, 20E2, timestamp '2014-04-04 01:00:00.000', date '2014-04-04'),
  ("val1b", 8S, 16, 19L, float(17.0), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("val1a", 16S, 12, 21L, float(15.0), 20D, 20E2, timestamp '2014-06-04 01:02:00.001', date '2014-06-04'),
  ("val1a", 16S, 12, 10L, float(15.0), 20D, 20E2, timestamp '2014-07-04 01:01:00.000', date '2014-07-04'),
  ("val1c", 8S, 16, 19L, float(17.0), 25D, 26E2, timestamp '2014-05-04 01:02:00.001', date '2014-05-05'),
  ("val1d", null, 16, 22L, float(17.0), 25D, 26E2, timestamp '2014-06-04 01:01:00.000', null),
  ("val1d", null, 16, 19L, float(17.0), 25D, 26E2, timestamp '2014-07-04 01:02:00.001', null),
  ("val1e", 10S, null, 25L, float(17.0), 25D, 26E2, timestamp '2014-08-04 01:01:00.000', date '2014-08-04'),
  ("val1e", 10S, null, 19L, float(17.0), 25D, 26E2, timestamp '2014-09-04 01:02:00.001', date '2014-09-04'),
  ("val1d", 10S, null, 12L, float(17.0), 25D, 26E2, timestamp '2015-05-04 01:01:00.000', date '2015-05-04'),
  ("val1a", 6S, 8, 10L, float(15.0), 20D, 20E2, timestamp '2014-04-04 01:02:00.001', date '2014-04-04'),
  ("val1e", 10S, null, 19L, float(17.0), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', date '2014-05-04')
  as t1(t1a, t1b, t1c, t1d, t1e, t1f, t1g, t1h, t1i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 24 to line 2, column 34. Detail message: No matching function with signature: float(decimal(3, 1))..
~~~

**s42a subquery/in-subquery/not-in-joins:0** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t1 as select * from values
  ("val1a", 6S, 8, 10L, float(15.0), 20D, 20E2, timestamp '2014-04-04 01:00:00.000', date '2014-04-04'),
  ("val1b", 8S, 16, 19L, float(17.0), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("val1a", 16S, 12, 21L, float(15.0), 20D, 20E2, timestamp '2014-06-04 01:02:00.001', date '2014-06-04'),
  ("val1a", 16S, 12, 10L, float(15.0), 20D, 20E2, timestamp '2014-07-04 01:01:00.000', date '2014-07-04'),
  ("val1c", 8S, 16, 19L, float(17.0), 25D, 26E2, timestamp '2014-05-04 01:02:00.001', date '2014-05-05'),
  ("val1d", null, 16, 22L, float(17.0), 25D, 26E2, timestamp '2014-06-04 01:01:00.000', null),
  ("val1d", null, 16, 19L, float(17.0), 25D, 26E2, timestamp '2014-07-04 01:02:00.001', null),
  ("val1e", 10S, null, 25L, float(17.0), 25D, 26E2, timestamp '2014-08-04 01:01:00.000', date '2014-08-04'),
  ("val1e", 10S, null, 19L, float(17.0), 25D, 26E2, timestamp '2014-09-04 01:02:00.001', date '2014-09-04'),
  ("val1d", 10S, null, 12L, float(17.0), 25D, 26E2, timestamp '2015-05-04 01:01:00.000', date '2015-05-04'),
  ("val1a", 6S, 8, 10L, float(15.0), 20D, 20E2, timestamp '2014-04-04 01:02:00.001', date '2014-04-04'),
  ("val1e", 10S, null, 19L, float(17.0), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', date '2014-05-04')
  as t1(t1a, t1b, t1c, t1d, t1e, t1f, t1g, t1h, t1i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 24 to line 2, column 34. Detail message: No matching function with signature: float(decimal(3, 1))..
~~~

**s42a subquery/in-subquery/simple-in:0** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t1 as select * from values
  ("t1a", 6S, 8, 10L, float(15.0), 20D, 20E2BD, timestamp '2014-04-04 01:00:00.000', date '2014-04-04'),
  ("t1b", 8S, 16, 19L, float(17.0), 25D, 26E2BD, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ("t1a", 16S, 12, 21L, float(15.0), 20D, 20E2BD, timestamp '2014-06-04 01:02:00.001', date '2014-06-04'),
  ("t1a", 16S, 12, 10L, float(15.0), 20D, 20E2BD, timestamp '2014-07-04 01:01:00.000', date '2014-07-04'),
  ("t1c", 8S, 16, 19L, float(17.0), 25D, 26E2BD, timestamp '2014-05-04 01:02:00.001', date '2014-05-05'),
  ("t1d", null, 16, 22L, float(17.0), 25D, 26E2BD, timestamp '2014-06-04 01:01:00.000', null),
  ("t1d", null, 16, 19L, float(17.0), 25D, 26E2BD, timestamp '2014-07-04 01:02:00.001', null),
  ("t1e", 10S, null, 25L, float(17.0), 25D, 26E2BD, timestamp '2014-08-04 01:01:00.000', date '2014-08-04'),
  ("t1e", 10S, null, 19L, float(17.0), 25D, 26E2BD, timestamp '2014-09-04 01:02:00.001', date '2014-09-04'),
  ("t1d", 10S, null, 12L, float(17.0), 25D, 26E2BD, timestamp '2015-05-04 01:01:00.000', date '2015-05-04'),
  ("t1a", 6S, 8, 10L, float(15.0), 20D, 20E2BD, timestamp '2014-04-04 01:02:00.001', date '2014-04-04'),
  ("t1e", 10S, null, 19L, float(17.0), 25D, 26E2BD, timestamp '2014-05-04 01:01:00.000', date '2014-05-04')
  as t1(t1a, t1b, t1c, t1d, t1e, t1f, t1g, t1h, t1i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 22 to line 2, column 32. Detail message: No matching function with signature: float(decimal(3, 1))..
~~~

**s42a subquery/scalar-subquery/scalar-subquery-predicate:4** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t1 as select * from values
  ('val1a', 6S, 8, 10L, float(15.0), 20D, 20E2BD, timestamp '2014-04-04 00:00:00.000', date '2014-04-04'),
  ('val1b', 8S, 16, 19L, float(17.0), 25D, 26E2BD, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ('val1a', 16S, 12, 21L, float(15.0), 20D, 20E2BD, timestamp '2014-06-04 01:02:00.001', date '2014-06-04'),
  ('val1a', 16S, 12, 10L, float(15.0), 20D, 20E2BD, timestamp '2014-07-04 01:01:00.000', date '2014-07-04'),
  ('val1c', 8S, 16, 19L, float(17.0), 25D, 26E2BD, timestamp '2014-05-04 01:02:00.001', date '2014-05-05'),
  ('val1d', null, 16, 22L, float(17.0), 25D, 26E2BD, timestamp '2014-06-04 01:01:00.000', null),
  ('val1d', null, 16, 19L, float(17.0), 25D, 26E2BD, timestamp '2014-07-04 01:02:00.001', null),
  ('val1e', 10S, null, 25L, float(17.0), 25D, 26E2BD, timestamp '2014-08-04 01:01:00.000', date '2014-08-04'),
  ('val1e', 10S, null, 19L, float(17.0), 25D, 26E2BD, timestamp '2014-09-04 01:02:00.001', date '2014-09-04'),
  ('val1d', 10S, null, 12L, float(17.0), 25D, 26E2BD, timestamp '2015-05-04 01:01:00.000', date '2015-05-04'),
  ('val1a', 6S, 8, 10L, float(15.0), 20D, 20E2BD, timestamp '2014-04-04 01:02:00.001', date '2014-04-04'),
  ('val1e', 10S, null, 19L, float(17.0), 25D, 26E2BD, timestamp '2014-05-04 01:01:00.000', date '2014-05-04')
  as t1(t1a, t1b, t1c, t1d, t1e, t1f, t1g, t1h, t1i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 24 to line 2, column 34. Detail message: No matching function with signature: float(decimal(3, 1))..
~~~

**s42a subquery/scalar-subquery/scalar-subquery-select:0** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
create temporary view t1 as select * from values
  ('val1a', 6S, 8, 10L, float(15.0), 20D, 20E2, timestamp '2014-04-04 00:00:00.000', date '2014-04-04'),
  ('val1b', 8S, 16, 19L, float(17.0), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', date '2014-05-04'),
  ('val1a', 16S, 12, 21L, float(15.0), 20D, 20E2, timestamp '2014-06-04 01:02:00.001', date '2014-06-04'),
  ('val1a', 16S, 12, 10L, float(15.0), 20D, 20E2, timestamp '2014-07-04 01:01:00.000', date '2014-07-04'),
  ('val1c', 8S, 16, 19L, float(17.0), 25D, 26E2, timestamp '2014-05-04 01:02:00.001', date '2014-05-05'),
  ('val1d', null, 16, 22L, float(17.0), 25D, 26E2, timestamp '2014-06-04 01:01:00.000', null),
  ('val1d', null, 16, 19L, float(17.0), 25D, 26E2, timestamp '2014-07-04 01:02:00.001', null),
  ('val1e', 10S, null, 25L, float(17.0), 25D, 26E2, timestamp '2014-08-04 01:01:00.000', date '2014-08-04'),
  ('val1e', 10S, null, 19L, float(17.0), 25D, 26E2, timestamp '2014-09-04 01:02:00.001', date '2014-09-04'),
  ('val1d', 10S, null, 12L, float(17.0), 25D, 26E2, timestamp '2015-05-04 01:01:00.000', date '2015-05-04'),
  ('val1a', 6S, 8, 10L, float(15.0), 20D, 20E2, timestamp '2014-04-04 01:02:00.001', date '2014-04-04'),
  ('val1e', 10S, null, 19L, float(17.0), 25D, 26E2, timestamp '2014-05-04 01:01:00.000', date '2014-05-04')
  as t1(t1a, t1b, t1c, t1d, t1e, t1f, t1g, t1h, t1i)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 24 to line 2, column 34. Detail message: No matching function with signature: float(decimal(3, 1))..
~~~

#### s42a P2 簇: dialect error: Unsupported correlated in predicate subquery with grouping or aggregation. (12 条)

**s42a subquery/in-subquery/in-count-bug:3** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
select * from t1 where c1 in (select count(*) + 1 from t2 where t2.c1 = t1.c1)
~~~
Spark 期望原文:
~~~
1	2
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Unsupported correlated in predicate subquery with grouping or aggregation.
~~~

**s42a subquery/in-subquery/in-count-bug:4** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
select *, c1 in (select count(*) + 1 from t2 where t2.c1 = t1.c1)
from t1
~~~
Spark 期望原文:
~~~
0	1	false
1	2	true
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Unsupported correlated in predicate subquery with grouping or aggregation.
~~~

**s42a subquery/in-subquery/in-count-bug:5** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
select *, c1 not in (select count(*) + 1 from t2 where t2.c1 = t1.c1)
from t1
~~~
Spark 期望原文:
~~~
0	1	true
1	2	false
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Unsupported correlated in predicate subquery with grouping or aggregation.
~~~

**s42a subquery/in-subquery/in-count-bug:6** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
select * from t1 where
 c1 in (select count(*) + 1 from t2 where t2.c1 = t1.c1) OR
 c2 in (select count(*) - 1 from t2 where t2.c1 = t1.c1)
~~~
Spark 期望原文:
~~~
0	1
1	2
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Unsupported correlated in predicate subquery with grouping or aggregation.
~~~

**s42a subquery/in-subquery/in-count-bug:7** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
select * from t1 where
 (c1 in (select count(*) + 1 from t2 where t2.c1 = t1.c1) OR
 c2 in (select count(*) - 1 from t2 where t2.c1 = t1.c1)) AND
 c1 NOT in (select count(*) from t2 where t2.c1 = t1.c2)
~~~
Spark 期望原文:
~~~
1	2
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Unsupported correlated in predicate subquery with grouping or aggregation.
~~~

**s42a subquery/in-subquery/in-count-bug:8** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
select * from t1 where c1 in (select 1 from t2 where t2.c1 = t1.c1 having count(*) = 0)
~~~
Spark 期望原文:
~~~
1	2
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Unsupported correlated in predicate subquery with grouping or aggregation.
~~~

**s42a subquery/in-subquery/in-count-bug:9** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
select * from t1 where c1 not in (select 1 from t2 where t2.c1 = t1.c1 having count(*) = 0)
~~~
Spark 期望原文:
~~~
0	1
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Unsupported correlated in predicate subquery with grouping or aggregation.
~~~

**s42a subquery/in-subquery/in-count-bug:13** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
select * from t1 where c1 in (select count(*) + 1 from t2 where t2.c1 = t1.c1)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Unsupported correlated in predicate subquery with grouping or aggregation.
~~~

**s42a subquery/in-subquery/in-count-bug:14** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
select *, c1 in (select count(*) + 1 from t2 where t2.c1 = t1.c1)
from t1
~~~
Spark 期望原文:
~~~
0	1	false
1	2	false
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Unsupported correlated in predicate subquery with grouping or aggregation.
~~~

**s42a subquery/in-subquery/in-count-bug:15** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
select *, c1 not in (select count(*) + 1 from t2 where t2.c1 = t1.c1)
from t1
~~~
Spark 期望原文:
~~~
0	1	true
1	2	true
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Unsupported correlated in predicate subquery with grouping or aggregation.
~~~

**s42a subquery/in-subquery/in-count-bug:16** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
select * from t1 where c1 in (select 1 from t2 where t2.c1 = t1.c1 having count(*) = 0)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Unsupported correlated in predicate subquery with grouping or aggregation.
~~~

**s42a subquery/in-subquery/in-count-bug:17** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
select * from t1 where c1 not in (select 1 from t2 where t2.c1 = t1.c1 having count(*) = 0)
~~~
Spark 期望原文:
~~~
0	1
1	2
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Unsupported correlated in predicate subquery with grouping or aggregation.
~~~

#### s42a P2 簇: dialect error: Not support const value quantified comparison with a correlated subquery. (9 条)

**s42a cte:27** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
select 1 in (with q as (select 1) select * from q)
~~~
Spark 期望原文:
~~~
true
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Not support const value quantified comparison with a correlated subquery.
~~~

**s42a subquery/in-subquery/in-null-semantics:13** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
select null in (select e from v_empty)
~~~
Spark 期望原文:
~~~
false
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Not support const value quantified comparison with a correlated subquery.
~~~

**s42a subquery/in-subquery/in-null-semantics:15** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
select null not in (select e from v_empty)
~~~
Spark 期望原文:
~~~
true
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Not support const value quantified comparison with a correlated subquery.
~~~

**s42a subquery/in-subquery/in-null-semantics:24** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
select null in (select e from v_empty)
~~~
Spark 期望原文:
~~~
NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Not support const value quantified comparison with a correlated subquery.
~~~

**s42a subquery/in-subquery/in-null-semantics:26** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
select null not in (select e from v_empty)
~~~
Spark 期望原文:
~~~
NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Not support const value quantified comparison with a correlated subquery.
~~~

**s42a subquery/in-subquery/in-nullability:4** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
select * from t0 where (a_nonnullable in (select b_nullable from t1)) <=> true
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Not support const value quantified comparison with a correlated subquery.
~~~

**s42a subquery/in-subquery/in-nullability:6** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
select * from t0 where (a_nonnullable not in (select b_nullable from t1)) <=> true
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Not support const value quantified comparison with a correlated subquery.
~~~

**s42a subquery/in-subquery/in-nullability:7** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
select * from t0 left join t2 on (a_nonnullable IN (select b_nullable from t1)) is null
~~~
Spark 期望原文:
~~~
1	2
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Not support const value quantified comparison with a correlated subquery.
~~~

**s42a subquery/in-subquery/in-nullability:8** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
select * from t0 left join t2 on (a_nonnullable IN (select b_nullable from t1)) <=> true
~~~
Spark 期望原文:
~~~
1	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Not support const value quantified comparison with a correlated subquery.
~~~

#### s42a P2 簇: dialect error: Column ? is ambiguous. (7 条)

**s42a cte:50** — 建议归类: P2 缺陷（歧义列/别名解析）
语句:
~~~sql
WITH cte AS (SELECT 1 AS id, 'test' AS COLNAME),
     cte2 AS (SELECT id, COLNAME, colname FROM cte),
     cte3 AS (SELECT id, COLNAME, colname FROM cte2)
SELECT * FROM cte2 a JOIN cte2 b ON (a.id = b.id)
~~~
Spark 期望原文:
~~~
1	test	test	1	test	test
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'COLNAME' is ambiguous.
~~~

**s42a group-by-alias:27** — 建议归类: P2 缺陷（歧义列/别名解析）
语句:
~~~sql
SELECT col1 as a, col2 AS a FROM values('a','b') GROUP BY col2, a
~~~
Spark 期望原文:
~~~
a	b
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'a' is ambiguous.
~~~

**s42a group-by-alias:28** — 建议归类: P2 缺陷（歧义列/别名解析）
语句:
~~~sql
SELECT 1 AS a, 2 AS a FROM VALUES (1) t (a) GROUP BY a HAVING a > 1 ORDER BY a
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'a' is ambiguous.
~~~

**s42a having-and-order-by-recursive-type-name-resolution:26** — 建议归类: P2 缺陷（歧义列/别名解析）
语句:
~~~sql
SELECT array(1, 2, 3) AS col1, col1
FROM values(array(1, 2, 3))
ORDER BY col1[0]
~~~
Spark 期望原文:
~~~
[1,2,3]	[1,2,3]
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'col1' is ambiguous.
~~~

**s42a having-and-order-by-recursive-type-name-resolution:28** — 建议归类: P2 缺陷（歧义列/别名解析）
语句:
~~~sql
SELECT map('a', 1, 'b', 2) AS col1, col1
FROM values(map('a', 1, 'b', 2))
ORDER BY col1['a']
~~~
Spark 期望原文:
~~~
{"a":1,"b":2}	{"a":1,"b":2}
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'col1' is ambiguous.
~~~

**s42a order-by:13** — 建议归类: P2 缺陷（歧义列/别名解析）
语句:
~~~sql
SELECT 1 AS col1, col1 FROM VALUES (10) ORDER BY col1
~~~
Spark 期望原文:
~~~
1	10
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'col1' is ambiguous.
~~~

**s42a union-resolution-edge-cases:2** — 建议归类: P2 缺陷（歧义列/别名解析）
语句:
~~~sql
WITH cte AS (
    SELECT col1, col1 FROM t1
    UNION
    SELECT col1, col1 FROM t1
)
SELECT col1 FROM cte
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Column 'col1' is ambiguous.
~~~

#### s42a P2 簇: dialect error: Join condition is missing for FULLOUTER JOIN. (7 条)

**s42a cte-with-multi-children-operators:5** — 建议归类: P2 缺陷（无 ON 条件 JOIN 语义）
语句:
~~~sql
SELECT * FROM (WITH cte AS (SELECT * FROM t1) SELECT * FROM t1)
FULL OUTER JOIN (WITH cte AS (SELECT * FROM t2) SELECT * FROM t2)
~~~
Spark 期望原文:
~~~
one	1	one	1
one	1	one	5
one	1	three	3
one	1	two	2
one	5	one	1
one	5	one	5
one	5	three	3
one	5	two	2
three	3	one	1
three	3	one	5
three	3	three	3
three	3	two	2
two	2	one	1
two	2	one	5
two	2	three	3
two	2	two	2
~~~
SR 实际:
~~~
ERROR Getting syntax error from line 2, column 0 to line 2, column 64. Detail message: Join condition is missing for FULLOUTER JOIN.
~~~

**s42a cte-with-multi-children-operators:12** — 建议归类: P2 缺陷（无 ON 条件 JOIN 语义）
语句:
~~~sql
SELECT * FROM (WITH cte AS (SELECT * FROM t1) SELECT * FROM cte)
FULL OUTER JOIN (WITH cte AS (SELECT * FROM t2) SELECT * FROM cte)
~~~
Spark 期望原文:
~~~
one	1	one	1
one	1	one	5
one	1	three	3
one	1	two	2
one	5	one	1
one	5	one	5
one	5	three	3
one	5	two	2
three	3	one	1
three	3	one	5
three	3	three	3
three	3	two	2
two	2	one	1
two	2	one	5
two	2	three	3
two	2	two	2
~~~
SR 实际:
~~~
ERROR Getting syntax error from line 2, column 0 to line 2, column 65. Detail message: Join condition is missing for FULLOUTER JOIN.
~~~

**s42a join-empty-relation:7** — 建议归类: P2 缺陷（无 ON 条件 JOIN 语义）
语句:
~~~sql
SELECT * FROM t1 FULL OUTER JOIN empty_table
~~~
Spark 期望原文:
~~~
1	NULL
~~~
SR 实际:
~~~
ERROR Getting syntax error from line 1, column 17 to line 1, column 33. Detail message: Join condition is missing for FULLOUTER JOIN.
~~~

**s42a join-empty-relation:14** — 建议归类: P2 缺陷（无 ON 条件 JOIN 语义）
语句:
~~~sql
SELECT * FROM empty_table FULL OUTER JOIN t1
~~~
Spark 期望原文:
~~~
NULL	1
~~~
SR 实际:
~~~
ERROR Getting syntax error from line 1, column 26 to line 1, column 42. Detail message: Join condition is missing for FULLOUTER JOIN.
~~~

**s42a join-empty-relation:21** — 建议归类: P2 缺陷（无 ON 条件 JOIN 语义）
语句:
~~~sql
SELECT * FROM empty_table FULL OUTER JOIN empty_table
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting syntax error from line 1, column 26 to line 1, column 42. Detail message: Join condition is missing for FULLOUTER JOIN.
~~~

**s42a subquery/in-subquery/in-joins:9** — 建议归类: P2 缺陷（无 ON 条件 JOIN 语义）
语句:
~~~sql
SELECT          t1a,
                t1b,
                t1c,
                t3a,
                t3b,
                t3c
FROM            t1 FULL OUTER JOIN t3
where           t1a IN
                (
                       SELECT t2a
                       FROM   t2
                       WHERE t2c IS NOT NULL)
AND             t1b != t3b
AND             t1a = 'val1b'
ORDER BY        t1a
~~~
Spark 期望原文:
~~~
val1b	8	16	val3a	6	12
val1b	8	16	val3a	6	12
val1b	8	16	val1b	10	12
val1b	8	16	val1b	10	12
val1b	8	16	val3c	17	16
val1b	8	16	val3c	17	16
~~~
SR 实际:
~~~
ERROR Getting syntax error from line 7, column 19 to line 7, column 35. Detail message: Join condition is missing for FULLOUTER JOIN.
~~~

**s42a subquery/in-subquery/in-joins:15** — 建议归类: P2 缺陷（无 ON 条件 JOIN 语义）
语句:
~~~sql
SELECT     Count(DISTINCT(t1a)),
           t1b
FROM       t1
INNER JOIN t2 on t1b = t2b
RIGHT JOIN t3 ON t1a = t3a
where      t1a IN
           (
                           SELECT          t2a
                           FROM            t2
                           FULL OUTER JOIN t3
                           WHERE           t2b > t3b)
AND        t1c IN
           (
                           SELECT          t3c
                           FROM            t3
                           LEFT OUTER JOIN t2
                           ON              t3a = t2a )
AND        t1b IN
           (
                  SELECT t3b
                  FROM   t3 LEFT OUTER
                  JOIN   t1
                  WHERE  t3c = t1c)

AND        t1a = t2a
GROUP BY   t1b
ORDER BY   t1b DESC
~~~
Spark 期望原文:
~~~
1	8
~~~
SR 实际:
~~~
ERROR Getting syntax error from line 10, column 27 to line 10, column 43. Detail message: Join condition is missing for FULLOUTER JOIN.
~~~

#### s42a P2 簇: dialect error: ? must be an aggregate expression or appear in GROUP BY clause. (6 条)

**s42a group-analytics:14** — 建议归类: P2 缺陷（GROUP BY/聚合检查）
语句:
~~~sql
SELECT course, year, SUM(earnings) FROM courseSales GROUP BY course, year GROUPING SETS(course)
~~~
Spark 期望原文:
~~~
Java	NULL	50000
dotNET	NULL	63000
~~~
SR 实际:
~~~
ERROR Getting analyzing error at line 1, column 15. Detail message: '`sqltest_replay_s42a_group_analytics`.`courseSales`.`year`' must be an aggregate expression or appear in GROUP BY clause.
~~~

**s42a group-analytics:15** — 建议归类: P2 缺陷（GROUP BY/聚合检查）
语句:
~~~sql
SELECT course, year, SUM(earnings) FROM courseSales GROUP BY course, year GROUPING SETS(year)
~~~
Spark 期望原文:
~~~
NULL	2012	35000
NULL	2013	78000
~~~
SR 实际:
~~~
ERROR Getting analyzing error at line 1, column 7. Detail message: '`sqltest_replay_s42a_group_analytics`.`courseSales`.`course`' must be an aggregate expression or appear in GROUP BY clause.
~~~

**s42a group-analytics:36** — 建议归类: P2 缺陷（GROUP BY/聚合检查）
语句:
~~~sql
SELECT a + b, b AS k, SUM(a - b) FROM testData GROUP BY a + b, k GROUPING SETS(k)
~~~
Spark 期望原文:
~~~
NULL	1	3
NULL	2	0
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: 'spark_add(`sqltest_replay_s42a_group_analytics`.`testData`.`a`, `sqltest_replay_s42a_group_analytics`.`testData`.`b`, 1)' must be an aggregate expression or appear in GROUP BY clause.
~~~

**s42a grouping_set:1** — 建议归类: P2 缺陷（GROUP BY/聚合检查）
语句:
~~~sql
SELECT a, b, c, count(d) FROM grouping GROUP BY a, b, c GROUPING SETS (())
~~~
Spark 期望原文:
~~~
NULL	NULL	NULL	3
~~~
SR 实际:
~~~
ERROR Getting analyzing error at line 1, column 7. Detail message: '`sqltest_replay_s42a_grouping_set`.`grouping`.`a`' must be an aggregate expression or appear in GROUP BY clause.
~~~

**s42a grouping_set:2** — 建议归类: P2 缺陷（GROUP BY/聚合检查）
语句:
~~~sql
SELECT a, b, c, count(d) FROM grouping GROUP BY a, b, c GROUPING SETS ((a))
~~~
Spark 期望原文:
~~~
1	NULL	NULL	1
4	NULL	NULL	1
7	NULL	NULL	1
~~~
SR 实际:
~~~
ERROR Getting analyzing error at line 1, column 10. Detail message: '`sqltest_replay_s42a_grouping_set`.`grouping`.`b`' must be an aggregate expression or appear in GROUP BY clause.
~~~

**s42a grouping_set:3** — 建议归类: P2 缺陷（GROUP BY/聚合检查）
语句:
~~~sql
SELECT a, b, c, count(d) FROM grouping GROUP BY a, b, c GROUPING SETS ((c))
~~~
Spark 期望原文:
~~~
NULL	NULL	3	1
NULL	NULL	6	1
NULL	NULL	9	1
~~~
SR 实际:
~~~
ERROR Getting analyzing error at line 1, column 7. Detail message: '`sqltest_replay_s42a_grouping_set`.`grouping`.`a`' must be an aggregate expression or appear in GROUP BY clause.
~~~

#### s42a P2 簇: dialect error: ORDER BY position N is not in select list. (6 条)

**s42a order-by-ordinal:18** — 建议归类: P2 缺陷（ORDER BY 序号）
语句:
~~~sql
SELECT a FROM data ORDER BY 2, b
~~~
Spark 期望原文:
~~~
1
2
3
1
2
3
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: ORDER BY position 2 is not in select list.
~~~

**s42a order-by-ordinal:19** — 建议归类: P2 缺陷（ORDER BY 序号）
语句:
~~~sql
SELECT a FROM data ORDER BY b, 2
~~~
Spark 期望原文:
~~~
1
2
3
1
2
3
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: ORDER BY position 2 is not in select list.
~~~

**s42a order-by-ordinal:21** — 建议归类: P2 缺陷（ORDER BY 序号）
语句:
~~~sql
SELECT a FROM data ORDER BY `b`, 2
~~~
Spark 期望原文:
~~~
1
2
3
1
2
3
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: ORDER BY position 2 is not in select list.
~~~

**s42a order-by-ordinal:24** — 建议归类: P2 缺陷（ORDER BY 序号）
语句:
~~~sql
SELECT a, a + 1 FROM data ORDER BY b, 3
~~~
Spark 期望原文:
~~~
1	2
2	3
3	4
1	2
2	3
3	4
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: ORDER BY position 3 is not in select list.
~~~

**s42a order-by-ordinal:26** — 建议归类: P2 缺陷（ORDER BY 序号）
语句:
~~~sql
select * from data order by 0
~~~
Spark 期望原文:
~~~
1	1
1	2
2	1
2	2
3	1
3	2
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: ORDER BY position 0 is not in select list.
~~~

**s42a order-by-ordinal:27** — 建议归类: P2 缺陷（ORDER BY 序号）
语句:
~~~sql
select * from data sort by 0
~~~
Spark 期望原文:
~~~
1	1
1	2
2	1
2	2
3	1
3	2
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: ORDER BY position 0 is not in select list.
~~~

#### s42a P2 簇: dialect error: RANGE is only supported with both the lower and upper bounds UNBOUNDED or one UNBOUNDED and the othe (6 条)

**s42a window:6** — 建议归类: P2 缺陷（窗口 RANGE 边界）
语句:
~~~sql
SELECT val, cate, count(val) OVER(PARTITION BY cate ORDER BY val RANGE 1 PRECEDING) FROM testData
ORDER BY cate, val
~~~
Spark 期望原文:
~~~
NULL	NULL	0
3	NULL	1
NULL	a	0
1	a	2
1	a	2
2	a	3
1	b	1
2	b	2
3	b	2
~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 1, column 65 to line 1, column 73. Detail message: RANGE is only supported with both the lower and upper bounds UNBOUNDED or one UNBOUNDED and the other CURRENT ROW..
~~~

**s42a window:7** — 建议归类: P2 缺陷（窗口 RANGE 边界）
语句:
~~~sql
SELECT val, cate, sum(val) OVER(PARTITION BY cate ORDER BY val
RANGE BETWEEN CURRENT ROW AND 1 FOLLOWING) FROM testData ORDER BY cate, val
~~~
Spark 期望原文:
~~~
NULL	NULL	NULL
3	NULL	3
NULL	a	NULL
1	a	4
1	a	4
2	a	2
1	b	3
2	b	5
3	b	3
~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 0 to line 2, column 32. Detail message: RANGE is only supported with both the lower and upper bounds UNBOUNDED or one UNBOUNDED and the other CURRENT ROW..
~~~

**s42a window:8** — 建议归类: P2 缺陷（窗口 RANGE 边界）
语句:
~~~sql
SELECT val_long, cate, sum(val_long) OVER(PARTITION BY cate ORDER BY val_long
RANGE BETWEEN CURRENT ROW AND 2147483648 FOLLOWING) FROM testData ORDER BY cate, val_long
~~~
Spark 期望原文:
~~~
NULL	NULL	NULL
1	NULL	1
1	a	4
1	a	4
2	a	2147483652
2147483650	a	2147483650
NULL	b	NULL
3	b	2147483653
2147483650	b	2147483650
~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 0 to line 2, column 41. Detail message: RANGE is only supported with both the lower and upper bounds UNBOUNDED or one UNBOUNDED and the other CURRENT ROW..
~~~

**s42a window:9** — 建议归类: P2 缺陷（窗口 RANGE 边界）
语句:
~~~sql
SELECT val_double, cate, sum(val_double) OVER(PARTITION BY cate ORDER BY val_double
RANGE BETWEEN CURRENT ROW AND 2.5 FOLLOWING) FROM testData ORDER BY cate, val_double
~~~
Spark 期望原文:
~~~
NULL	NULL	NULL
1.0	NULL	1.0
1.0	a	4.5
1.0	a	4.5
2.5	a	2.5
100.001	a	100.001
1.0	b	4.3
3.3	b	3.3
100.001	b	100.001
~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 0 to line 2, column 34. Detail message: RANGE is only supported with both the lower and upper bounds UNBOUNDED or one UNBOUNDED and the other CURRENT ROW..
~~~

**s42a window:19** — 建议归类: P2 缺陷（窗口 RANGE 边界）
语句:
~~~sql
SELECT val, cate, sum(val) OVER(PARTITION BY cate ORDER BY val DESC
RANGE BETWEEN CURRENT ROW AND 1 FOLLOWING) FROM testData ORDER BY cate, val
~~~
Spark 期望原文:
~~~
NULL	NULL	NULL
3	NULL	3
NULL	a	NULL
1	a	2
1	a	2
2	a	4
1	b	1
2	b	3
3	b	5
~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 0 to line 2, column 32. Detail message: RANGE is only supported with both the lower and upper bounds UNBOUNDED or one UNBOUNDED and the other CURRENT ROW..
~~~

**s42a window:41** — 建议归类: P2 缺陷（窗口 RANGE 边界）
语句:
~~~sql
SELECT
    employee_name,
    salary,
    first_value(employee_name) OVER w highest_salary,
    any_value(employee_name) OVER w highest_salary,
    nth_value(employee_name, 2) OVER w second_highest_salary
FROM
    basic_pays
WINDOW w AS (ORDER BY salary RANGE BETWEEN 2000 PRECEDING AND 1000 FOLLOWING)
ORDER BY salary
~~~
Spark 期望原文:
~~~
Leslie Thompson	5186	Leslie Thompson	Leslie Thompson	NULL
Anthony Bow	6627	Leslie Thompson	Leslie Thompson	Anthony Bow
Foon Yue Tseng	6660	Leslie Thompson	Leslie Thompson	Anthony Bow
Gerard Hernandez	6949	Leslie Thompson	Leslie Thompson	Anthony Bow
Leslie Jennings	8113	Anthony Bow	Anthony Bow	Foon Yue Tseng
Diane Murphy	8435	Anthony Bow	Anthony Bow	Foon Yue Tseng
William Patterson	8870	Gerard Hernandez	Gerard Hernandez	Leslie Jennings
Jeff Firrelli	8992	Leslie Jennings	Leslie Jennings	Diane Murphy
Julie Firrelli	9181	Leslie Jennings	Leslie Jennings	Diane Murphy
Steve Patterson	9441	Leslie Jennings	Leslie Jennings	Diane Murphy
Mary Patterson	9998	Leslie Jennings	Leslie Jennings	Diane Murphy
Loui Bondur	10449	William Patterson	William Patterson	Jeff Firrelli
George Vanauf	10563	William Patterson	William Patterson	Jeff Firrelli
Barry Jones	10586	William Patterson	William Patterson	Jeff Firrelli
Pamela Castillo	11303	Steve Patterson	Steve Patterson	Mary Patterson
Gerard Bondur	11472	Mary Patterson	Mary Patterson	Loui Bondur
Larry Bott	11798	Mary Patterson	Mary Patterson	Loui Bondur
~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 9, column 29 to line 9, column 67. Detail message: RANGE is only supported with both the lower and upper bounds UNBOUNDED or one UNBOUNDED and the other CURRENT ROW..
~~~

#### s42a P2 簇: dialect error: ERROR Only support use correlated columns in the where clause of subqueries (5 条)

**s42a cte:32** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
select
  (WITH q AS (select 3 z) select x + t.y + z from q)
from (select 1 x, 2 y) T
~~~
Spark 期望原文:
~~~
6
~~~
SR 实际:
~~~
ERROR Only support use correlated columns in the where clause of subqueries
~~~

**s42a having:33** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
SELECT col1 AS alias
FROM values(1)
GROUP BY col1
HAVING (
    SELECT col1 = 1
)
~~~
Spark 期望原文:
~~~
1
~~~
SR 实际:
~~~
ERROR Only support use correlated columns in the where clause of subqueries
~~~

**s42a having:35** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
SELECT col1 AS alias
FROM values(array(1))
GROUP BY col1
HAVING (
    SELECT col1[0] = 1
)
~~~
Spark 期望原文:
~~~
[1]
~~~
SR 实际:
~~~
ERROR Only support use correlated columns in the where clause of subqueries
~~~

**s42a having:36** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
SELECT col1 AS alias
FROM values(map('a', 1))
GROUP BY col1
HAVING (
    SELECT col1[0] = 1
)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Only support use correlated columns in the where clause of subqueries
~~~

**s42a subquery/scalar-subquery/scalar-subquery-select:19** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
SELECT c1, (WITH t AS (SELECT 1 AS a) SELECT a + c1 FROM t) FROM t1
~~~
Spark 期望原文:
~~~
0	1
1	2
~~~
SR 实际:
~~~
ERROR Only support use correlated columns in the where clause of subqueries
~~~

#### s42a P2 簇: dialect error: ERROR only found column statistics: {N: dept_id, N: dept_name, N: state}, but missing statistic of c (5 条)

**s42a subquery/exists-subquery/exists-joins-and-set-ops:17** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
SELECT *
FROM   emp
WHERE  EXISTS (SELECT *
               FROM   dept
               WHERE  dept_id = emp.dept_id and state = "CA"
               UNION
               SELECT *
               FROM   dept
               WHERE  dept_id = emp.dept_id and state = "TX")
~~~
Spark 期望原文:
~~~
100	emp 1	2005-01-01	100.0	10
100	emp 1	2005-01-01	100.0	10
200	emp 2	2003-01-01	200.0	10
400	emp 4	2005-01-01	400.0	30
~~~
SR 实际:
~~~
ERROR only found column statistics: {6: dept_id, 7: dept_name, 8: state}, but missing statistic of col: 5: dept_id.
~~~

**s42a subquery/exists-subquery/exists-joins-and-set-ops:18** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
SELECT *
FROM   emp
WHERE NOT EXISTS (SELECT *
               FROM   dept
               WHERE  dept_id = emp.dept_id and state = "CA"
               UNION
               SELECT *
               FROM   dept
               WHERE  dept_id = emp.dept_id and state = "TX")
~~~
Spark 期望原文:
~~~
300	emp 3	2002-01-01	300.0	20
500	emp 5	2001-01-01	400.0	NULL
600	emp 6 - no dept	2001-01-01	400.0	100
700	emp 7	2010-01-01	400.0	100
800	emp 8	2016-01-01	150.0	70
~~~
SR 实际:
~~~
ERROR only found column statistics: {6: dept_id, 7: dept_name, 8: state}, but missing statistic of col: 5: dept_id.
~~~

**s42a subquery/exists-subquery/exists-joins-and-set-ops:20** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
SELECT *
FROM   emp
WHERE EXISTS (SELECT *
               FROM   dept
               WHERE  dept_id = emp.dept_id and state = "CA"
               INTERSECT DISTINCT
               SELECT *
               FROM   dept
               WHERE  dept_id = emp.dept_id and state = "TX")
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR only found column statistics: {6: dept_id, 7: dept_name, 8: state}, but missing statistic of col: 5: dept_id.
~~~

**s42a subquery/exists-subquery/exists-joins-and-set-ops:22** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
SELECT *
FROM   emp
WHERE  EXISTS (SELECT *
               FROM   dept
               WHERE  dept_id = emp.dept_id and state = "CA"
               EXCEPT DISTINCT
               SELECT *
               FROM   dept
               WHERE  dept_id = emp.dept_id and state = "TX")
~~~
Spark 期望原文:
~~~
100	emp 1	2005-01-01	100.0	10
100	emp 1	2005-01-01	100.0	10
200	emp 2	2003-01-01	200.0	10
~~~
SR 实际:
~~~
ERROR only found column statistics: {6: dept_id, 7: dept_name, 8: state}, but missing statistic of col: 5: dept_id.
~~~

**s42a subquery/exists-subquery/exists-joins-and-set-ops:24** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
SELECT *
FROM   emp
WHERE NOT EXISTS (SELECT *
               FROM   dept
               WHERE  dept_id = emp.dept_id and state = "CA"
               EXCEPT DISTINCT
               SELECT * 
               FROM   dept 
               WHERE  dept_id = emp.dept_id and state = "TX")
~~~
Spark 期望原文:
~~~
300	emp 3	2002-01-01	300.0	20
400	emp 4	2005-01-01	400.0	30
500	emp 5	2001-01-01	400.0	NULL
600	emp 6 - no dept	2001-01-01	400.0	100
700	emp 7	2010-01-01	400.0	100
800	emp 8	2016-01-01	150.0	70
~~~
SR 实际:
~~~
ERROR only found column statistics: {6: dept_id, 7: dept_name, 8: state}, but missing statistic of col: 5: dept_id.
~~~

#### s42a P2 簇: dialect error: HAVING clause must evaluate to a boolean: actual type BIGINT. (5 条)

**s42a having:28** — 建议归类: P2 缺陷（HAVING 布尔语义）
语句:
~~~sql
SELECT SUM(v) + 1 FROM hav HAVING SUM(v) + 1
~~~
Spark 期望原文:
~~~
12
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: HAVING clause must evaluate to a boolean: actual type BIGINT.
~~~

**s42a having:29** — 建议归类: P2 缺陷（HAVING 布尔语义）
语句:
~~~sql
SELECT 1 + SUM(v) FROM hav HAVING SUM(v) + 1
~~~
Spark 期望原文:
~~~
12
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: HAVING clause must evaluate to a boolean: actual type BIGINT.
~~~

**s42a having:30** — 建议归类: P2 缺陷（HAVING 布尔语义）
语句:
~~~sql
SELECT SUM(v) + 1 FROM hav HAVING 1 + SUM(v)
~~~
Spark 期望原文:
~~~
12
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: HAVING clause must evaluate to a boolean: actual type BIGINT.
~~~

**s42a having:31** — 建议归类: P2 缺陷（HAVING 布尔语义）
语句:
~~~sql
SELECT MAX(v) + SUM(v) FROM hav HAVING SUM(v) + MAX(v)
~~~
Spark 期望原文:
~~~
16
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: HAVING clause must evaluate to a boolean: actual type BIGINT.
~~~

**s42a having:32** — 建议归类: P2 缺陷（HAVING 布尔语义）
语句:
~~~sql
SELECT SUM(v) + 1 + MIN(v) FROM hav HAVING 1 + 1 + 1 + MIN(v) + 1 + SUM(v)
~~~
Spark 期望原文:
~~~
13
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: HAVING clause must evaluate to a boolean: actual type BIGINT.
~~~

#### s42a P2 簇: dialect error: Join condition is missing for LEFTSEMI JOIN. (5 条)

**s42a join-empty-relation:8** — 建议归类: P2 缺陷（无 ON 条件 JOIN 语义）
语句:
~~~sql
SELECT * FROM t1 LEFT SEMI JOIN empty_table
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting syntax error from line 1, column 17 to line 1, column 32. Detail message: Join condition is missing for LEFTSEMI JOIN.
~~~

**s42a join-empty-relation:15** — 建议归类: P2 缺陷（无 ON 条件 JOIN 语义）
语句:
~~~sql
SELECT * FROM empty_table LEFT SEMI JOIN t1
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting syntax error from line 1, column 26 to line 1, column 41. Detail message: Join condition is missing for LEFTSEMI JOIN.
~~~

**s42a join-empty-relation:22** — 建议归类: P2 缺陷（无 ON 条件 JOIN 语义）
语句:
~~~sql
SELECT * FROM empty_table LEFT SEMI JOIN empty_table
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting syntax error from line 1, column 26 to line 1, column 41. Detail message: Join condition is missing for LEFTSEMI JOIN.
~~~

**s42a join-resolution-edge-cases:8** — 建议归类: P2 缺陷（无 ON 条件 JOIN 语义）
语句:
~~~sql
SELECT col1 FROM t1 as t1_1 LEFT SEMI JOIN t1 as t1_2 ORDER BY col2
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting syntax error from line 1, column 28 to line 1, column 49. Detail message: Join condition is missing for LEFTSEMI JOIN.
~~~

**s42a join-resolution-edge-cases:9** — 建议归类: P2 缺陷（无 ON 条件 JOIN 语义）
语句:
~~~sql
SELECT col1 FROM t1 as t1_1 LEFT SEMI JOIN t1 as t1_2 GROUP BY ALL HAVING MIN(col2) > 1
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting syntax error from line 1, column 28 to line 1, column 49. Detail message: Join condition is missing for LEFTSEMI JOIN.
~~~

#### s42a P2 簇: dialect error: Join condition is missing for RIGHT JOIN. (5 条)

**s42a cte-with-multi-children-operators:4** — 建议归类: P2 缺陷（无 ON 条件 JOIN 语义）
语句:
~~~sql
SELECT * FROM (WITH cte AS (SELECT * FROM t1) SELECT * FROM t1)
RIGHT JOIN (WITH cte AS (SELECT * FROM t2) SELECT * FROM t2)
~~~
Spark 期望原文:
~~~
one	1	one	1
one	1	one	5
one	1	three	3
one	1	two	2
one	5	one	1
one	5	one	5
one	5	three	3
one	5	two	2
three	3	one	1
three	3	one	5
three	3	three	3
three	3	two	2
two	2	one	1
two	2	one	5
two	2	three	3
two	2	two	2
~~~
SR 实际:
~~~
ERROR Getting syntax error from line 2, column 0 to line 2, column 59. Detail message: Join condition is missing for RIGHT JOIN.
~~~

**s42a cte-with-multi-children-operators:11** — 建议归类: P2 缺陷（无 ON 条件 JOIN 语义）
语句:
~~~sql
SELECT * FROM (WITH cte AS (SELECT * FROM t1) SELECT * FROM cte)
RIGHT JOIN (WITH cte AS (SELECT * FROM t2) SELECT * FROM cte)
~~~
Spark 期望原文:
~~~
one	1	one	1
one	1	one	5
one	1	three	3
one	1	two	2
one	5	one	1
one	5	one	5
one	5	three	3
one	5	two	2
three	3	one	1
three	3	one	5
three	3	three	3
three	3	two	2
two	2	one	1
two	2	one	5
two	2	three	3
two	2	two	2
~~~
SR 实际:
~~~
ERROR Getting syntax error from line 2, column 0 to line 2, column 60. Detail message: Join condition is missing for RIGHT JOIN.
~~~

**s42a subquery/in-subquery/in-joins:10** — 建议归类: P2 缺陷（无 ON 条件 JOIN 语义）
语句:
~~~sql
SELECT     Count(DISTINCT(t1a)),
           t1b
FROM       t1 RIGHT JOIN t3
where      t1a IN
           (
                  SELECT t2a
                  FROM   t2
                  WHERE  t2h > t3h)
AND        t3a IN
           (
                  SELECT t2a
                  FROM   t2
                  WHERE  t2c > t3c)
AND        t1h >= t3h
GROUP BY   t1a,
           t1b
HAVING     t1b > 8
ORDER BY   t1a
~~~
Spark 期望原文:
~~~
1	10
~~~
SR 实际:
~~~
ERROR Getting syntax error from line 3, column 14 to line 3, column 25. Detail message: Join condition is missing for RIGHT JOIN.
~~~

**s42a subquery/in-subquery/in-joins:13** — 建议归类: P2 缺陷（无 ON 条件 JOIN 语义）
语句:
~~~sql
SELECT   Count(DISTINCT(t1a)),
         t1b
FROM     t1
WHERE    t1a IN
         (
                    SELECT     t2a
                    FROM       t2
                    JOIN t1
                    WHERE      t2b <> t1b)
AND      t1h IN
         (
                    SELECT     t2h
                    FROM       t2
                    RIGHT JOIN t3
                    where      t2b = t3b)
GROUP BY t1b
HAVING t1b > 8
~~~
Spark 期望原文:
~~~
1	10
~~~
SR 实际:
~~~
ERROR Getting syntax error from line 14, column 20 to line 14, column 31. Detail message: Join condition is missing for RIGHT JOIN.
~~~

**s42a subquery/in-subquery/in-joins:14** — 建议归类: P2 缺陷（无 ON 条件 JOIN 语义）
语句:
~~~sql
SELECT   Count(DISTINCT(t1a)),
         t1b
FROM     t1
WHERE    t1a IN
         (
                    SELECT     t2a
                    FROM       t2
                    JOIN t1
                    WHERE      t2b <> t1b)
AND      t1h IN
         (
                    SELECT     t2h
                    FROM       t2
                    RIGHT JOIN t3
                    where      t2b = t3b)
AND       t1b IN
         (
                    SELECT     t2b
                    FROM       t2
                    FULL OUTER JOIN t3
                    where      t2b = t3b)

GROUP BY t1b
HAVING   t1b > 8
~~~
Spark 期望原文:
~~~
1	10
~~~
SR 实际:
~~~
ERROR Getting syntax error from line 14, column 20 to line 14, column 31. Detail message: Join condition is missing for RIGHT JOIN.
~~~

#### s42a P2 簇: dialect error: Not support Non-EQ correlated predicate in correlated subquery. (5 条)

**s42a subquery/exists-subquery/exists-aggregate:12** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
SELECT tt1.emp_name
FROM EMP as tt1
WHERE EXISTS (
  select max(tt2.id)
  from EMP as tt2
  where tt1.emp_name is null
)
~~~
Spark 期望原文:
~~~
emp 1
emp 1
emp 2
emp 3
emp 4
emp 5
emp 6 - no dept
emp 7
emp 8
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Not support Non-EQ correlated predicate in correlated subquery.
~~~

**s42a subquery/scalar-subquery/scalar-subquery-select:31** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
SELECT students.name, exams.course
FROM students, exams
WHERE students.id = exams.sid
  AND (students.major = 'CS' OR students.major = 'Games Eng')
  AND exams.grade >= (
        SELECT avg(exams.grade) + 1
        FROM exams
        WHERE students.id = exams.sid
           OR (exams.curriculum = students.major AND students.year > exams.date))
~~~
Spark 期望原文:
~~~
A	C1
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Not support Non-EQ correlated predicate in correlated subquery.
~~~

**s42a subquery/scalar-subquery/scalar-subquery-select:32** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
SELECT (SELECT min(c2) FROM t2 WHERE t1.c1 > t2.c1) FROM t1
~~~
Spark 期望原文:
~~~
2
NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Not support Non-EQ correlated predicate in correlated subquery.
~~~

**s42a subquery/scalar-subquery/scalar-subquery-select:33** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
SELECT (SELECT min(c2) FROM t2 WHERE t1.c1 >= t2.c1 AND t1.c2 < t2.c2) FROM t1
~~~
Spark 期望原文:
~~~
2
3
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Not support Non-EQ correlated predicate in correlated subquery.
~~~

**s42a subquery/scalar-subquery/scalar-subquery-select:34** — 建议归类: P2 缺陷（相关/标量子查询支持）
语句:
~~~sql
SELECT (SELECT count(*) FROM t2 WHERE t1.c1 > t2.c1) FROM t1
~~~
Spark 期望原文:
~~~
0
2
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Not support Non-EQ correlated predicate in correlated subquery.
~~~

#### s42a P2 簇: dialect error: Not support exists correlation subquery with Non-EQ predicate. (5 条)

**s42a subquery/exists-subquery/exists-basic:5** — 建议归类: P2 缺陷（子查询/SQL 支持缺口）
语句:
~~~sql
SELECT * 
FROM   emp 
WHERE  EXISTS (SELECT dept.dept_name 
               FROM   dept 
               WHERE  emp.dept_id = dept.dept_id 
                       OR emp.dept_id IS NULL)
~~~
Spark 期望原文:
~~~
100	emp 1	2005-01-01	100.0	10
100	emp 1	2005-01-01	100.0	10
200	emp 2	2003-01-01	200.0	10
300	emp 3	2002-01-01	300.0	20
400	emp 4	2005-01-01	400.0	30
500	emp 5	2001-01-01	400.0	NULL
800	emp 8	2016-01-01	150.0	70
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Not support exists correlation subquery with Non-EQ predicate.
~~~

**s42a subquery/exists-subquery/exists-basic:9** — 建议归类: P2 缺陷（子查询/SQL 支持缺口）
语句:
~~~sql
SELECT * 
FROM   dept 
WHERE  NOT EXISTS (SELECT emp_name 
                   FROM   emp 
                   WHERE  emp.dept_id = dept.dept_id 
                           OR state = 'NJ')
~~~
Spark 期望原文:
~~~
40	dept 4 - unassigned	OR
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Not support exists correlation subquery with Non-EQ predicate.
~~~

**s42a subquery/exists-subquery/exists-basic:10** — 建议归类: P2 缺陷（子查询/SQL 支持缺口）
语句:
~~~sql
SELECT * 
FROM   bonus 
WHERE  NOT EXISTS (SELECT * 
                   FROM   emp 
                   WHERE  emp.emp_name = emp_name 
                          AND bonus_amt > emp.salary)
~~~
Spark 期望原文:
~~~
emp 1	10.0
emp 1	20.0
emp 2	100.0
emp 4	100.0
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Not support exists correlation subquery with Non-EQ predicate.
~~~

**s42a subquery/exists-subquery/exists-within-and-or:6** — 建议归类: P2 缺陷（子查询/SQL 支持缺口）
语句:
~~~sql
SELECT * 
FROM   bonus 
WHERE  ( NOT EXISTS (SELECT * 
                     FROM   emp 
                     WHERE  emp.emp_name = emp_name 
                            AND bonus_amt > emp.salary) 
          OR EXISTS (SELECT * 
                     FROM   emp 
                     WHERE  emp.emp_name = emp_name 
                             OR bonus_amt < emp.salary) )
~~~
Spark 期望原文:
~~~
emp 1	10.0
emp 1	20.0
emp 2	100.0
emp 2	300.0
emp 3	300.0
emp 4	100.0
emp 5	1000.0
emp 6 - no dept	500.0
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Not support exists correlation subquery with Non-EQ predicate.
~~~

**s42a subquery/exists-subquery/exists-within-and-or:7** — 建议归类: P2 缺陷（子查询/SQL 支持缺口）
语句:
~~~sql
SELECT * FROM bonus WHERE NOT EXISTS 
( 
       SELECT * 
       FROM   emp 
       WHERE  emp.emp_name = emp_name 
       AND    bonus_amt > emp.salary) 
AND 
emp_name IN 
( 
       SELECT emp_name 
       FROM   emp 
       WHERE  bonus_amt < emp.salary)
~~~
Spark 期望原文:
~~~
emp 1	10.0
emp 1	20.0
emp 2	100.0
emp 4	100.0
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Not support exists correlation subquery with Non-EQ predicate.
~~~

#### s42a P2 簇: dialect error: WHERE clause cannot contain aggregations. (4 条)

**s42a having:44** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
SELECT col1 FROM VALUES(1,2) GROUP BY col1 HAVING MAX(col2) == (SELECT 1 WHERE MAX(col2) = 1)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 1, column 79 to line 1, column 91. Detail message: WHERE clause cannot contain aggregations.
~~~

**s42a having:45** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
SELECT col1 FROM VALUES(1,2) GROUP BY col1 HAVING (SELECT 1 WHERE MAX(col2) = 1) == MAX(col2)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 1, column 66 to line 1, column 78. Detail message: WHERE clause cannot contain aggregations.
~~~

**s42a having:46** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
SELECT col1 FROM VALUES(1,2) GROUP BY col1 HAVING (SELECT 1 WHERE MAX(col2) = 1) == (SELECT 1 WHERE MAX(col2) = 1)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 1, column 66 to line 1, column 78. Detail message: WHERE clause cannot contain aggregations.
~~~

**s42a having:49** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
SELECT col1 FROM VALUES (1) t1 GROUP BY col1 HAVING (
    SELECT MAX(t2.col1) FROM VALUES (1) t2 WHERE t2.col1 == MAX(t1.col1) GROUP BY t2.col1 HAVING (
        SELECT t3.col1 FROM VALUES (1) t3 WHERE t3.col1 == MAX(t2.col1)
    )
)
~~~
Spark 期望原文:
~~~
1
~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 49 to line 2, column 71. Detail message: WHERE clause cannot contain aggregations.
~~~

#### s42a P2 簇: dialect error: cannot subscript type VARCHAR because it is not an array or a map or a struct. (4 条)

**s42a having-and-order-by-recursive-type-name-resolution:9** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
SELECT 'a' AS col1 FROM VALUES (ARRAY(1)) t (col1) GROUP BY col1 ORDER BY col1[0]
~~~
Spark 期望原文:
~~~
a
~~~
SR 实际:
~~~
ERROR Getting analyzing error at line 1, column 74. Detail message: cannot subscript type VARCHAR because it is not an array or a map or a struct.
~~~

**s42a having-and-order-by-recursive-type-name-resolution:11** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
SELECT 'a' AS col1 FROM VALUES (ARRAY(1)) t (col1) GROUP BY col1 HAVING col1[0] > 0 ORDER BY col1[0]
~~~
Spark 期望原文:
~~~
a
~~~
SR 实际:
~~~
ERROR Getting analyzing error at line 1, column 93. Detail message: cannot subscript type VARCHAR because it is not an array or a map or a struct.
~~~

**s42a having-and-order-by-recursive-type-name-resolution:19** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
SELECT 'a' AS col1 FROM VALUES (MAP('key', 1)) t (col1) GROUP BY col1 ORDER BY col1['key']
~~~
Spark 期望原文:
~~~
a
~~~
SR 实际:
~~~
ERROR Getting analyzing error at line 1, column 79. Detail message: cannot subscript type VARCHAR because it is not an array or a map or a struct.
~~~

**s42a having-and-order-by-recursive-type-name-resolution:21** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
SELECT 'a' AS col1 FROM VALUES (MAP('key', 1)) t (col1) GROUP BY col1 HAVING col1['key'] > 0 ORDER BY col1['key']
~~~
Spark 期望原文:
~~~
a
~~~
SR 实际:
~~~
ERROR Getting analyzing error at line 1, column 102. Detail message: cannot subscript type VARCHAR because it is not an array or a map or a struct.
~~~

#### s42a P2 簇: dialect error: Join condition is missing for LEFTANTI JOIN. (3 条)

**s42a join-empty-relation:9** — 建议归类: P2 缺陷（无 ON 条件 JOIN 语义）
语句:
~~~sql
SELECT * FROM t1 LEFT ANTI JOIN empty_table
~~~
Spark 期望原文:
~~~
1
~~~
SR 实际:
~~~
ERROR Getting syntax error from line 1, column 17 to line 1, column 32. Detail message: Join condition is missing for LEFTANTI JOIN.
~~~

**s42a join-empty-relation:16** — 建议归类: P2 缺陷（无 ON 条件 JOIN 语义）
语句:
~~~sql
SELECT * FROM empty_table LEFT ANTI JOIN t1
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting syntax error from line 1, column 26 to line 1, column 41. Detail message: Join condition is missing for LEFTANTI JOIN.
~~~

**s42a join-empty-relation:23** — 建议归类: P2 缺陷（无 ON 条件 JOIN 语义）
语句:
~~~sql
SELECT * FROM empty_table LEFT ANTI JOIN empty_table
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting syntax error from line 1, column 26 to line 1, column 41. Detail message: Join condition is missing for LEFTANTI JOIN.
~~~

#### s42a P2 簇: dialect error: Join condition is missing for LEFTOUTER JOIN. (3 条)

**s42a join-empty-relation:5** — 建议归类: P2 缺陷（无 ON 条件 JOIN 语义）
语句:
~~~sql
SELECT * FROM t1 LEFT OUTER JOIN empty_table
~~~
Spark 期望原文:
~~~
1	NULL
~~~
SR 实际:
~~~
ERROR Getting syntax error from line 1, column 17 to line 1, column 33. Detail message: Join condition is missing for LEFTOUTER JOIN.
~~~

**s42a join-empty-relation:12** — 建议归类: P2 缺陷（无 ON 条件 JOIN 语义）
语句:
~~~sql
SELECT * FROM empty_table LEFT OUTER JOIN t1
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting syntax error from line 1, column 26 to line 1, column 42. Detail message: Join condition is missing for LEFTOUTER JOIN.
~~~

**s42a join-empty-relation:19** — 建议归类: P2 缺陷（无 ON 条件 JOIN 语义）
语句:
~~~sql
SELECT * FROM empty_table LEFT OUTER JOIN empty_table
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting syntax error from line 1, column 26 to line 1, column 42. Detail message: Join condition is missing for LEFTOUTER JOIN.
~~~

#### s42a P2 簇: dialect error: Join condition is missing for RIGHTOUTER JOIN. (3 条)

**s42a join-empty-relation:6** — 建议归类: P2 缺陷（无 ON 条件 JOIN 语义）
语句:
~~~sql
SELECT * FROM t1 RIGHT OUTER JOIN empty_table
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting syntax error from line 1, column 17 to line 1, column 34. Detail message: Join condition is missing for RIGHTOUTER JOIN.
~~~

**s42a join-empty-relation:13** — 建议归类: P2 缺陷（无 ON 条件 JOIN 语义）
语句:
~~~sql
SELECT * FROM empty_table RIGHT OUTER JOIN t1
~~~
Spark 期望原文:
~~~
NULL	1
~~~
SR 实际:
~~~
ERROR Getting syntax error from line 1, column 26 to line 1, column 43. Detail message: Join condition is missing for RIGHTOUTER JOIN.
~~~

**s42a join-empty-relation:20** — 建议归类: P2 缺陷（无 ON 条件 JOIN 语义）
语句:
~~~sql
SELECT * FROM empty_table RIGHT OUTER JOIN empty_table
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting syntax error from line 1, column 26 to line 1, column 43. Detail message: Join condition is missing for RIGHTOUTER JOIN.
~~~

#### s42a P2 簇: dialect error: Map key doesn't support type: ARRAY<INT>. (3 条)

**s42a group-by:88** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
SELECT count(*)
FROM VALUES (map(array(1, 2), 2, array(2, 3), 3)), (map(array(1, 3), 3)), (map(array(2, 3), 3, array(1, 2), 2)) as t(a)
group BY a
~~~
Spark 期望原文:
~~~
1
2
~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 13 to line 2, column 47. Detail message: Map key doesn't support type: ARRAY<INT>.
~~~

**s42a group-by:89** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
SELECT count(*)
FROM VALUES (map(array(1, 2, 3), 3)), (map(array(3, 2, 1), 3)) as t(a)
group BY a
~~~
Spark 期望原文:
~~~
1
1
~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 13 to line 2, column 34. Detail message: Map key doesn't support type: ARRAY<INT>.
~~~

**s42a group-by:90** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
SELECT count(*)
FROM VALUES (ARRAY(map(array(1, 2), 2, array(2, 3), 3))), (ARRAY(MAP(ARRAY(1, 3), 3))), (ARRAY(map(array(2, 3), 3, array(1, 2), 2))) as t(a)
group BY a
~~~
Spark 期望原文:
~~~
1
2
~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 19 to line 2, column 53. Detail message: Map key doesn't support type: ARRAY<INT>.
~~~

#### s42a P2 簇: dialect error: Map key doesn't support type: struct<? int(N)>. (3 条)

**s42a group-by:91** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
SELECT count(*)
FROM VALUES (map(named_struct('b', 1), 2, named_struct('b', 2), 3)), (map(named_struct('b', 1), 3)), (map(named_struct('b', 2), 3, named_struct('b', 1), 2)) as t(a)
group BY a
~~~
Spark 期望原文:
~~~
1
2
~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 13 to line 2, column 65. Detail message: Map key doesn't support type: struct<`b` int(11)>.
~~~

**s42a group-by:92** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
SELECT count(*)
FROM VALUES (named_struct('b', map(named_struct('c', 1), 2, named_struct('c', 2), 3))), (named_struct('b', map(named_struct('c', 1), 3))), (named_struct('b', map(named_struct('c', 2), 3, named_struct('c', 1), 2))) as t(a)
group BY a
~~~
Spark 期望原文:
~~~
1
2
~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 31 to line 2, column 83. Detail message: Map key doesn't support type: struct<`c` int(11)>.
~~~

**s42a group-by:93** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
SELECT count(*)
FROM VALUES (named_struct('b', map(named_struct('c', 1), 2, named_struct('c', 2), 3))), (named_struct('b', map(named_struct('c', 1), 3))), (named_struct('b', map(named_struct('c', 2), 3, named_struct('c', 1), 2))) as t(a)
group BY a.b
~~~
Spark 期望原文:
~~~
1
2
~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 31 to line 2, column 83. Detail message: Map key doesn't support type: struct<`c` int(11)>.
~~~

#### s42a P2 簇: dialect error: ORDER BY clause cannot contain subquery. (3 条)

**s42a order-by-alias:9** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
SELECT a, b FROM testData ORDER BY a, (SELECT b FROM testData LIMIT 1)
~~~
Spark 期望原文:
~~~
NULL	1
NULL	NULL
1	1
1	2
2	1
2	2
3	1
3	2
3	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 1, column 38 to line 1, column 69. Detail message: ORDER BY clause cannot contain subquery.
~~~

**s42a subquery/resolution-edge-cases:6** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
SELECT col1 IN (SELECT col1 FROM t2)
FROM t2
GROUP BY col1 IN (SELECT col1 FROM t2), col1
ORDER BY col1 IN (SELECT col1 FROM t2)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 4, column 9 to line 4, column 37. Detail message: ORDER BY clause cannot contain subquery.
~~~

**s42a subquery/resolution-edge-cases:7** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
SELECT col1 FROM t2 GROUP BY col1 IN (SELECT col1 FROM t2), col1 ORDER BY col1 IN (SELECT col1 FROM t2)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 1, column 74 to line 1, column 102. Detail message: ORDER BY clause cannot contain subquery.
~~~

#### s42a P2 簇: dialect error: [PARSE_SYNTAX_ERROR] Syntax error at or near ? (missing ? at ?). (3 条)

**s42a join-nearest-by:15** — 建议归类: P2 缺陷（语法/解析）
语句:
~~~sql
SELECT COUNT(*) AS num_rows
FROM (
  SELECT u.user_id, p.product
  FROM users u JOIN products p
    EXACT NEAREST 1 BY SIMILARITY rand() + p.pscore
)
~~~
Spark 期望原文:
~~~
3
~~~
SR 实际:
~~~
ERROR Getting syntax error at line 5, column 4. Detail message: [PARSE_SYNTAX_ERROR] Syntax error at or near 'EXACT' (missing ')' at 'EXACT').
~~~

**s42a join-nearest-by:16** — 建议归类: P2（4.2 新语法 APPROX NEAREST，需评估实现/unsupported）
语句:
~~~sql
SELECT COUNT(*) AS num_rows
FROM (
  SELECT u.user_id, p.product
  FROM users u JOIN products p
    APPROX NEAREST 1 BY SIMILARITY rand() + p.pscore
)
~~~
Spark 期望原文:
~~~
3
~~~
SR 实际:
~~~
ERROR Getting syntax error at line 5, column 4. Detail message: [PARSE_SYNTAX_ERROR] Syntax error at or near 'APPROX' (missing ')' at 'APPROX').
~~~

**s42a join-nearest-by:17** — 建议归类: P2（4.2 新语法 APPROX NEAREST，需评估实现/unsupported）
语句:
~~~sql
SELECT COUNT(*) AS num_rows
FROM (
  SELECT u.user_id, p.product
  FROM users u JOIN products p
    APPROX NEAREST 2 BY DISTANCE rand() + p.pscore
)
~~~
Spark 期望原文:
~~~
6
~~~
SR 实际:
~~~
ERROR Getting syntax error at line 5, column 4. Detail message: [PARSE_SYNTAX_ERROR] Syntax error at or near 'APPROX' (missing ')' at 'APPROX').
~~~

#### s42a P2 簇: dialect error: [UNRESOLVED_ROUTINE] No matching function with signature: decimal(int(N)). (3 条)

**s42a except:9** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
CREATE OR REPLACE TEMPORARY VIEW t3 AS VALUES (decimal(1)) tbl(v)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 1, column 37 to line 1, column 46. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: decimal(int(11)).
~~~

**s42a intersect-all:20** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
CREATE OR REPLACE TEMPORARY VIEW tab3 AS VALUES (decimal(1)), (decimal(2)) tbl3(v)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 1, column 39 to line 1, column 48. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: decimal(int(11)).
~~~

**s42a union:12** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
CREATE OR REPLACE TEMPORARY VIEW t3 AS VALUES (decimal(1)) tbl(v)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 1, column 37 to line 1, column 46. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: decimal(int(11)).
~~~

#### s42a P2 簇: dialect error: Data type of first column cannot be MAP<INT,INT>. (2 条)

**s42a subquery/subquery-nested-data:2** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
create table x(xm map<int, int>, x2 int) using parquet
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Data type of first column cannot be MAP<INT,INT>.
~~~

**s42a subquery/subquery-nested-data:4** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
create table y(ym map<int, int>, y2 int) using parquet
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Data type of first column cannot be MAP<INT,INT>.
~~~

#### s42a P2 簇: dialect error: Join condition is missing for LEFT JOIN. (2 条)

**s42a cte-with-multi-children-operators:2** — 建议归类: P2 缺陷（无 ON 条件 JOIN 语义）
语句:
~~~sql
SELECT * FROM (WITH cte AS (SELECT * FROM t1) SELECT * FROM t1)
LEFT JOIN (WITH cte AS (SELECT * FROM t2) SELECT * FROM t2)
~~~
Spark 期望原文:
~~~
one	1	one	1
one	1	one	5
one	1	three	3
one	1	two	2
one	5	one	1
one	5	one	5
one	5	three	3
one	5	two	2
three	3	one	1
three	3	one	5
three	3	three	3
three	3	two	2
two	2	one	1
two	2	one	5
two	2	three	3
two	2	two	2
~~~
SR 实际:
~~~
ERROR Getting syntax error from line 2, column 0 to line 2, column 58. Detail message: Join condition is missing for LEFT JOIN.
~~~

**s42a cte-with-multi-children-operators:9** — 建议归类: P2 缺陷（无 ON 条件 JOIN 语义）
语句:
~~~sql
SELECT * FROM (WITH cte AS (SELECT * FROM t1) SELECT * FROM cte)
LEFT JOIN (WITH cte AS (SELECT * FROM t2) SELECT * FROM cte)
~~~
Spark 期望原文:
~~~
one	1	one	1
one	1	one	5
one	1	three	3
one	1	two	2
one	5	one	1
one	5	one	5
one	5	three	3
one	5	two	2
three	3	one	1
three	3	one	5
three	3	three	3
three	3	two	2
two	2	one	1
two	2	one	5
two	2	three	3
two	2	two	2
~~~
SR 实际:
~~~
ERROR Getting syntax error from line 2, column 0 to line 2, column 59. Detail message: Join condition is missing for LEFT JOIN.
~~~

#### s42a P2 簇: dialect error: No matching function with signature: double(decimal(N, N)).. (2 条)

**s42a subquery/exists-subquery/exists-having:0** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
CREATE TEMPORARY VIEW EMP(id, emp_name, hiredate, salary, dept_id) AS VALUES
  (100, 'emp 1', date '2005-01-01', double(100.00), 10),
  (100, 'emp 1', date '2005-01-01', double(100.00), 10),
  (200, 'emp 2', date '2003-01-01', double(200.00), 10),
  (300, 'emp 3', date '2002-01-01', double(300.00), 20),
  (400, 'emp 4', date '2005-01-01', double(400.00), 30),
  (500, 'emp 5', date '2001-01-01', double(400.00), NULL),
  (600, 'emp 6 - no dept', date '2001-01-01', double(400.00), 100),
  (700, 'emp 7', date '2010-01-01', double(400.00), 100),
  (800, 'emp 8', date '2016-01-01', double(150.00), 70)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 36 to line 2, column 49. Detail message: No matching function with signature: double(decimal(5, 2))..
~~~

**s42a subquery/exists-subquery/exists-having:2** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
CREATE TEMPORARY VIEW BONUS(emp_name, bonus_amt) AS VALUES
  ('emp 1', double(10.00)),
  ('emp 1', double(20.00)),
  ('emp 2', double(300.00)),
  ('emp 2', double(100.00)),
  ('emp 3', double(300.00)),
  ('emp 4', double(100.00)),
  ('emp 5', double(1000.00)),
  ('emp 6 - no dept', double(500.00))
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 12 to line 2, column 24. Detail message: No matching function with signature: double(decimal(4, 2))..
~~~

#### s42a P2 簇: dialect error: Not unique table/alias: ?. (2 条)

**s42a join-empty-relation:17** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
SELECT * FROM empty_table INNER JOIN empty_table
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Not unique table/alias: 'empty_table'.
~~~

**s42a join-empty-relation:18** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
SELECT * FROM empty_table CROSS JOIN empty_table
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Not unique table/alias: 'empty_table'.
~~~

#### s42a P2 簇: dialect error: ORDER BY clause cannot contain grouping. (2 条)

**s42a group-analytics:29** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
SELECT course, year, GROUPING(course), GROUPING(year) FROM courseSales GROUP BY CUBE(course, year)
ORDER BY GROUPING(course), GROUPING(year), course, year
~~~
Spark 期望原文:
~~~
Java	2012	0	0
Java	2013	0	0
dotNET	2012	0	0
dotNET	2013	0	0
Java	NULL	0	1
dotNET	NULL	0	1
NULL	2012	1	0
NULL	2013	1	0
NULL	NULL	1	1
~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 9 to line 2, column 24. Detail message: ORDER BY clause cannot contain grouping.
~~~

**s42a group-analytics:30** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
SELECT course, year, GROUPING_ID(course, year) FROM courseSales GROUP BY CUBE(course, year)
ORDER BY GROUPING(course), GROUPING(year), course, year
~~~
Spark 期望原文:
~~~
Java	2012	0
Java	2013	0
dotNET	2012	0
dotNET	2013	0
Java	NULL	1
dotNET	NULL	1
NULL	2012	2
NULL	2013	2
NULL	NULL	3
~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 9 to line 2, column 24. Detail message: ORDER BY clause cannot contain grouping.
~~~

#### s42a P2 簇: dialect error: [UNRESOLVED_ROUTINE] No matching function with signature: max(struct<? int(N)>). (2 条)

**s42a group-by:10** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
SELECT 'foo', MAX(STRUCT(a)) FROM testData WHERE a = 0 GROUP BY 1
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 1, column 14 to line 1, column 27. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: max(struct<`a` int(11)>).
~~~

**s42a group-by-filter:64** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
SELECT 'foo', MAX(STRUCT(a)) FILTER (WHERE b >= 1) FROM testData WHERE a = 0 GROUP BY 1
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 1, column 14 to line 1, column 49. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: max(struct<`a` int(11)>).
~~~

#### s42a P2 簇: dialect error: 'CAST(coalesce(EXISTS (SELECT sqltest_replay_s42a_subquery_exists_subquery_exists_aggregat.EMP.id FR (1 条)

**s42a subquery/exists-subquery/exists-aggregate:17** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
SELECT
 cast(EXISTS (SELECT id FROM dept where dept.dept_id = emp.dept_id) AS int)
FROM emp
GROUP BY
 cast(EXISTS (SELECT id FROM dept where dept.dept_id = emp.dept_id) AS int)
~~~
Spark 期望原文:
~~~
0
1
~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 1 to line 2, column 74. Detail message: 'CAST(coalesce(EXISTS (SELECT sqltest_replay_s42a_subquery_exists_subquery_exists_aggregat.EMP.id FROM `sqltest_replay_s42a_subquery_exists_subquery_exists_aggregat`.`DEPT` WHERE sqltest_replay_s42a_subquery_exists_subquery_exists_aggregat.DEPT.dept_id = sqltest_replay_s42a_subquery_exists_subquery_exists_aggregat.
~~~

#### s42a P2 簇: dialect error: 'EXISTS (SELECT sqltest_replay_s42a_subquery_resolution_edge_cases.t1.col1 FROM sqltest_replay_s42a_ (1 条)

**s42a subquery/resolution-edge-cases:5** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
SELECT *
FROM (
    SELECT EXISTS (
        SELECT t1.col1
        FROM t1
        WHERE t3.col1 = t1.col2
        LIMIT 1
    )
    FROM t3
    GROUP BY EXISTS (
        SELECT t1.col1
        FROM t1
        WHERE t3.col1 = t1.col2
        LIMIT 1
    )
)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 3, column 11 to line 8, column 4. Detail message: 'EXISTS (SELECT sqltest_replay_s42a_subquery_resolution_edge_cases.t1.col1 FROM sqltest_replay_s42a_subquery_resolution_edge_cases.t1 WHERE (CAST(sqltest_replay_s42a_subquery_resolution_edge_cases.t3.col1 AS BIGINT)) = (spark_string_to_bigint_ansi(sqltest_replay_s42a_subquery_resolution_edge_cases.t1.col2)) LIMIT 1
~~~

#### s42a P2 簇: dialect error: 'N IN ((SELECT sqltest_replay_s42a_subquery_resolution_edge_cases.t1.col1 FROM sqltest_replay_s42a_s (1 条)

**s42a subquery/resolution-edge-cases:4** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
SELECT *
FROM (
    SELECT 1 IN (
        SELECT t1.col1
        FROM t1
        WHERE t3.col1 = t1.col2
        LIMIT 1
    )
    FROM t3
    GROUP BY 1 IN (
        SELECT t1.col1
        FROM t1
        WHERE t3.col1 = t1.col2
        LIMIT 1
    )
)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 3, column 11 to line 8, column 4. Detail message: '1 IN ((SELECT sqltest_replay_s42a_subquery_resolution_edge_cases.t1.col1 FROM sqltest_replay_s42a_subquery_resolution_edge_cases.t1 WHERE (CAST(sqltest_replay_s42a_subquery_resolution_edge_cases.t3.col1 AS BIGINT)) = (spark_string_to_bigint_ansi(sqltest_replay_s42a_subquery_resolution_edge_cases.t1.col2)) LIMIT 1)
~~~

#### s42a P2 簇: dialect error: ? must (1 条)

**s42a subquery/resolution-edge-cases:3** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
SELECT *
FROM (
    SELECT (
        SELECT t1.col1
        FROM t1
        WHERE t3.col1 = t1.col2
        LIMIT 1
    )
    FROM t3
    GROUP BY (
        SELECT t1.col1
        FROM t1
        WHERE t3.col1 = t1.col2
        LIMIT 1
    )
)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 3, column 11 to line 8, column 4. Detail message: '(SELECT sqltest_replay_s42a_subquery_resolution_edge_cases.t1.col1 FROM sqltest_replay_s42a_subquery_resolution_edge_cases.t1 WHERE (CAST(sqltest_replay_s42a_subquery_resolution_edge_cases.t3.col1 AS BIGINT)) = (spark_string_to_bigint_ansi(sqltest_replay_s42a_subquery_resolution_edge_cases.t1.col2)) LIMIT 1)' must
~~~

#### s42a P2 簇: dialect error: Group by position -N is not in select list. (1 条)

**s42a group-by-ordinal:34** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
select sum(b) from data group by -1
~~~
Spark 期望原文:
~~~
9
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Group by position -1 is not in select list.
~~~

#### s42a P2 簇: dialect error: HAVING clause cannot contain grouping. (1 条)

**s42a group-analytics:25** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
SELECT course, year FROM courseSales GROUP BY CUBE(course, year)
HAVING GROUPING(year) = 1 AND GROUPING_ID(course, year) > 0 ORDER BY course, year
~~~
Spark 期望原文:
~~~
NULL	NULL
Java	NULL
dotNET	NULL
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: HAVING clause cannot contain grouping.
~~~

#### s42a P2 簇: dialect error: The value expression of a PRECEDING/FOLLOWING clause of a RANGE window must be implicitly convertabl (1 条)

**s42a window:10** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
SELECT val_date, cate, max(val_date) OVER(PARTITION BY cate ORDER BY val_date
RANGE BETWEEN CURRENT ROW AND 2 FOLLOWING) FROM testData ORDER BY cate, val_date
~~~
Spark 期望原文:
~~~
NULL	NULL	NULL
2017-08-01	NULL	2017-08-01
2017-08-01	a	2017-08-02
2017-08-01	a	2017-08-02
2017-08-02	a	2017-08-02
2020-12-31	a	2020-12-31
2017-08-01	b	2017-08-03
2017-08-03	b	2017-08-03
2020-12-31	b	2020-12-31
~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 1, column 23 to line 2, column 41. Detail message: The value expression of a PRECEDING/FOLLOWING clause of a RANGE window must be implicitly convertable to the ORDER BY expression's type: 2 cannot be implicitly converted to `sqltest_replay_s42a_window`.`testData`.`val_date`.
~~~

#### s42a P2 簇: dialect error: Unknown table ?. (1 条)

**s42a cte:39** — 建议归类: P2/tool（测试引用库/表，fixture 跳过）
语句:
~~~sql
SELECT * FROM (
  (
    WITH cte AS (SELECT 1)
    SELECT * FROM cte
  ) UNION ALL (
    WITH cte AS (SELECT 2)
    SELECT * FROM cte
  )
)
~~~
Spark 期望原文:
~~~
1
2
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: Unknown table 'sqltest_replay_s42a_cte.cte'.
~~~

#### s42a P2 簇: dialect error: [CREATE_PERMANENT_VIEW_WITHOUT_ALIAS] Not allowed to create the permanent view ?.?.? without explici (1 条)

**s42a subquery/scalar-subquery/scalar-subquery-count-bug:9** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
CREATE TEMPORARY VIEW null_view(a, b) AS SELECT CAST(null AS int), CAST(null as int)
~~~
Spark 期望原文:
~~~

~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: [CREATE_PERMANENT_VIEW_WITHOUT_ALIAS] Not allowed to create the permanent view `spark_catalog`.`sqltest_replay_s42a_subquery_scalar_subquery_scalar_subquery`.`null_view` without explicitly assigning an alias for the expression "CAST(NULL AS INT)"..
~~~

#### s42a P2 簇: dialect error: [UNRESOLVED_ROUTINE] No matching function with signature: double(varchar). (1 条)

**s42a group-by:82** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
SELECT col1, count(*) AS cnt
FROM VALUES
  (0.0),
  (-0.0),
  (double('NaN')),
  (double('NaN')),
  (double('Infinity')),
  (double('Infinity')),
  (-double('Infinity')),
  (-double('Infinity'))
GROUP BY col1
ORDER BY col1
~~~
Spark 期望原文:
~~~
-Infinity	2
0.0	2
Infinity	2
NaN	2
~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 5, column 3 to line 5, column 15. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: double(varchar).
~~~

#### s42a P2 簇: dialect error: [UNRESOLVED_ROUTINE] No matching function with signature: first_value_if(int(N), boolean). (1 条)

**s42a window:33** — 建议归类: P2 缺陷（类型构造函数；N3 已派审计代理修）
语句:
~~~sql
SELECT val, cate,
first_value(val) FILTER (WHERE cate = 'a') OVER(ORDER BY val_long NULLS LAST, val NULLS LAST, cate NULLS LAST
  ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW) AS first_a,
last_value(val) FILTER (WHERE cate = 'a') OVER(ORDER BY val_long NULLS LAST, val NULLS LAST, cate NULLS LAST
  ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW) AS last_a
FROM testData ORDER BY val_long NULLS LAST, val NULLS LAST, cate NULLS LAST
~~~
Spark 期望原文:
~~~
1	a	1	1
3	NULL	1	1
NULL	a	1	NULL
1	a	1	1
2	b	1	1
2	a	1	2
3	b	1	2
1	b	1	2
NULL	NULL	1	2
~~~
SR 实际:
~~~
ERROR Getting analyzing error from line 2, column 0 to line 3, column 50. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: first_value_if(int(11), boolean).
~~~

#### s42a P2 簇: dialect error: cannot combine ? in select list with GROUP BY: *. (1 条)

**s42a group-by-alias:26** — 建议归类: P2 缺陷（按簇分诊）
语句:
~~~sql
SELECT *, 111 AS abc FROM VALUES ('a', 'b', 'c') GROUP BY col1, col2, col3, abc
~~~
Spark 期望原文:
~~~
a	b	c	111
~~~
SR 实际:
~~~
ERROR Getting analyzing error. Detail message: cannot combine '*' in select list with GROUP BY: *.
~~~

