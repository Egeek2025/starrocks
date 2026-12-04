# 第 6 批期望值实测(sum/avg DECIMAL)

SQL:hpdev `/usr/local/devstack/tpcds-ab/cycle/b6-spark.sql`。2026-11-18 23:5x 实测。

- **Spark 4.2.0**(JDK 21):ANSI 关、开两种结果完全相同，见下表。
- **Spark 3.5.2**(JDK 17,`spark.sql.catalogImplementation=in-memory`):2026-11-19 08:3x 补测，两种模式的输出与 4.2.0 **逐行相同**(17 行;上一次没有输出，是因为几个 spark-sql 并发、共用一个 derby metastore 失败)。原始输出:hpdev `/usr/local/devstack/tpcds-ab/cycle/b6-{35,42}-{false,true}.out`。

## 按 k 分组的 sum / avg
列依次为 k、sum(v)、typeof(sum)、avg(v)、typeof(avg)、sum(distinct)、avg(distinct)、try_sum、try_avg;v 是 DECIMAL(7,2)。

| k | sum | typeof(sum) | avg | typeof(avg) | sum distinct | avg distinct | try_sum | try_avg |
|---|---|---|---|---|---|---|---|---|
| 1 | 5.00 | decimal(17,2) | 1.666667 | decimal(11,6) | 3.00 | 1.500000 | 5.00 | 1.666667 |
| 2 | -5.00 | decimal(17,2) | -1.666667 | decimal(11,6) | -3.00 | -1.500000 | -5.00 | -1.666667 |
| 3(只有 NULL) | NULL | decimal(17,2) | NULL | decimal(11,6) | NULL | NULL | NULL | NULL |
| 4 | 0.05 | decimal(17,2) | 0.025000 | decimal(11,6) | 0.05 | 0.025000 | 0.05 | 0.025000 |

## 类型边界
| 表达式 | 结果类型 |
|---|---|
| `sum(DECIMAL(28,2))` | decimal(38,2) |
| `sum(DECIMAL(29,2))` | decimal(38,2) |
| `avg(DECIMAL(28,2))` | decimal(32,6) |
| `avg(DECIMAL(34,2))` | decimal(38,6) |
| `avg(DECIMAL(35,2))` | decimal(38,6) |

## 其他
- **空输入**(`where k = 99`):sum 与 avg 都是 NULL。
- **窗口**:`sum(v) over (partition by k order by v rows unbounded preceding)`
  - k=1:1.00 → 1.00、2.00 → 3.00、2.00 → 5.00;
  - k=4:0.00 → 0.00、0.05 → 0.05。

  `avg(v) over (partition by k)`:k=1 为 1.666667,k=4 为 0.025000。
- **舍入**(HALF_UP,远离零)。avg(DECIMAL(1,0)) 的结果类型是 `decimal(5,4)`:
  - (1,1,2) = 1.3333,(-1,-1,-2) = -1.3333;
  - (1,1,0) = **0.6667**;
  - (2,0,0) = **0.6667**,(-2,0,0) = **-0.6667**;
  - avg(DECIMAL(3,2)) 的 (0.05, 0, 0) = **0.016667**。
