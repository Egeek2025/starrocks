# 第 8 批期望值(两版 Spark 实测)

- **SQL**:hpdev `/usr/local/devstack/tpcds-ab/cycle/b8-spark.sql`。
- **原始输出**:hpdev 同目录 `b8-{35,42}-{false,true}.out`。
- **实测**:2026-11-19,Spark 3.5.2(JDK 17)和 4.2.0(JDK 21)各跑 ANSI 关、开两种模式。4 份输出逐字节相同(md5 都是 `815a3db0…`)。

## 表
`t8(k, v DECIMAL(7,2), w DECIMAL(5,0), i INT, s DECIMAL(3,1))`,共 3 行:

| k | v | w | i | s |
|---|---|---|---|---|
| 1 | 1.25 | 3 | 7 | 2.5 |
| 2 | -2.75 | 7 | -8 | -0.5 |
| 3 | NULL | 1 | 9 | 1.0 |

## 视图 v8(`create temporary view`)的类型与值
| 列 | 表达式 | typeof | k=1 | k=2 | k=3 |
|---|---|---|---|---|---|
| e1 | `v % w` | decimal(7,2) | 1.25 | -2.75 | NULL |
| e2 | `pmod(v, w)` | decimal(7,2) | 1.25 | 4.25 | NULL |
| e3 | `ceil(v)` | decimal(6,0) | 2 | -2 | NULL |
| e4 | `floor(v)` | decimal(6,0) | 1 | -3 | NULL |
| e5 | `round(v, 1)` | decimal(7,1) | 1.3 | -2.8 | NULL |
| e6 | `bround(v, 1)` | decimal(7,1) | 1.2 | -2.8 | NULL |
| e7 | `abs(v)` | decimal(7,2) | 1.25 | 2.75 | NULL |
| e8 | `-v` | decimal(7,2) | -1.25 | 2.75 | NULL |
| e9 | `v div w` | bigint | 0 | 0 | NULL |
| e10 | `try_divide(v, w)` | decimal(13,8) | 0.41666667 | -0.39285714 | NULL |
| e11 | `try_multiply(v, w)` | decimal(13,2) | 3.75 | -19.25 | NULL |
| e12 | `greatest(v, s)` | decimal(7,2) | 2.50 | -0.50 | 1.00 |
| e13 | `least(v, s)` | decimal(7,2) | 1.25 | -2.75 | 1.00 |
| e14 | `if(k > 1, v, s)` | decimal(7,2) | 2.50 | -2.75 | NULL |
| e15 | `coalesce(v, s)` | decimal(7,2) | 1.25 | -2.75 | 1.00 |
| e16 | `case when k = 1 then v else w end` | decimal(7,2) | 1.25 | 7.00 | 1.00 |
| e17 | `v % s` | decimal(4,2) | 1.25 | -0.25 | NULL |
| e18 | `pmod(i, 3)` | int | 1 | 1 | 0 |
| e19 | `i % 3` | int | 1 | -2 | 0 |
| e20 | `v + s` | decimal(8,2) | 3.75 | -3.25 | NULL |
| e21 | `v - w` | decimal(8,2) | -1.75 | -9.75 | NULL |
| e22 | `try_add(v, s)` | decimal(8,2) | 3.75 | -3.25 | NULL |
| e23 | `ceil(v, 1)` | decimal(7,1) | 1.3 | -2.7 | NULL |
| e24 | `floor(v, -1)` | decimal(6,0) | 0 | -10 | NULL |

另外两点要注意:
- 值在 typeof 之外也有讲究:`greatest`/`least`/`coalesce` 等返回 decimal(7,2) 时带两位小数，例如 `2.50`。
- e16 的 `7.00` 是 w 加宽到 decimal(7,2) 后的值。

## 补测:审计报告 D2 的 19 个形状(x1–x19)
- **SQL**:hpdev `cycle/b8m-spark.sql`;原始输出是同目录的 `b8m-{35,42}-{false,true}.out`。
- **会话时区**:`spark.sql.session.timeZone=Asia/Shanghai`。StarRocks 一侧也要用 `Asia/Shanghai`,x15 才可比。
- **结果**:两版 Spark、ANSI 关和开，共 4 份输出逐字节相同(md5 `25a6e7f6…`)。

表 `t8m(k, v DECIMAL(7,2), w DECIMAL(5,0), i INT, h SMALLINT, d DATE, ts TIMESTAMP)` 的数据:

| k | v | w | i | h | d | ts |
|---|---|---|---|---|---|---|
| 1 | 1.25 | 3 | 7 | 300 | 2024-01-31 | 2024-01-31 10:20:30 |
| 2 | -2.75 | 7 | -8 | -7 | 2024-02-29 | 2024-03-15 00:00:01 |
| 3 | NULL | 1 | 9 | NULL | NULL | NULL |

| 列 | 表达式 | typeof | k=1 | k=2 | k=3 |
|---|---|---|---|---|---|
| x1 | `v % 3` | decimal(3,2) | 1.25 | -2.75 | NULL |
| x2 | `v % i` | decimal(7,2) | 1.25 | -2.75 | NULL |
| x3 | `pmod(v, 2)` | decimal(3,2) | 1.25 | 1.25 | NULL |
| x4 | `pmod(v, i)` | decimal(7,2) | 1.25 | -2.75 | NULL |
| x5 | `ceil(i)` | bigint | 7 | -8 | 9 |
| x6 | `floor(i)` | bigint | 7 | -8 | 9 |
| x7 | `h + 1` | int | 301 | -6 | NULL |
| x8 | `h % 1000` | int | 300 | -7 | NULL |
| x9 | `pmod(h, 1000)` | int | 300 | 993 | NULL |
| x10 | `h * 1000` | int | 300000 | -7000 | NULL |
| x11 | `date_add(d, 1)` | date | 2024-02-01 | 2024-03-01 | NULL |
| x12 | `date_sub(d, 1)` | date | 2024-01-30 | 2024-02-28 | NULL |
| x13 | `add_months(d, 1)` | date | 2024-02-29 | 2024-03-29 | NULL |
| x14 | `date(ts)` | date | 2024-01-31 | 2024-03-15 | NULL |
| x15 | `timestamp_seconds(i)` | timestamp | 1970-01-01 08:00:07 | 1970-01-01 07:59:52 | 1970-01-01 08:00:09 |
| x16 | `trunc(ts, 'MM')` | date | 2024-01-01 | 2024-03-01 | NULL |
| x17 | `round(v)` | decimal(6,0) | 1 | -3 | NULL |
| x18 | `round(v, -1)` | decimal(6,0) | 0 | 0 | NULL |
| x19 | `-(v * w)` | decimal(13,2) | -3.75 | 19.25 | NULL |
