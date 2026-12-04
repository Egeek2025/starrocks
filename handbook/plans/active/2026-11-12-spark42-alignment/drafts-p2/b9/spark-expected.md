# 第 9 批期望值(两版 Spark 实测)

- **SQL**:`raw/g1.sql`–`raw/g18.sql`,每个文件跑一个独立的 spark-sql,所以一条报错不会挡住后面的语句。
- **原始输出**:`raw/x-{35,42}-{false,true}.txt`。
- **实测时间与环境**:2026-11-20,需求负责人在本机跑:
  - Spark 3.5.2:`/opt/cluster/spark/oss-3.5.2`,JDK 17;
  - Spark 4.2.0:`/opt/cluster/spark/oss-4.2.0`,JDK 21;
  - 两版都用 `--master local[1]`、`spark.sql.catalogImplementation=in-memory`。
- **一致性**:四份输出的结果行逐行相同，只有两处不同:
  - ANSI 下的溢出报错(见第 3 节);
  - 3.5.2 的 NON_FOLDABLE 报错没有打出错误类，因为 3.5 的消息格式不同，报错本身相同。
- L5 的对照(`max(cast(...))` 在 join 之后求值)见 `../research-l2-l5/p1–p4.sql`。

## 表

`t9(k, v DECIMAL(7,2), i INT, b TINYINT, l BIGINT, d DOUBLE, f FLOAT)`,共 4 行:

| k | v | i | b | l | d | f |
|---|---|---|---|---|---|---|
| 1 | 1.25 | 25 | 25 | 35 | 0.285 | 0.285 |
| 2 | -2.75 | -35 | -15 | -25 | 2.675 | 1.15 |
| 3 | 0.05 | 0 | 0 | 123456789 | -0.125 | -2.5 |
| 4 | NULL | NULL | NULL | NULL | NULL | NULL |

## 1 结果(两种模式相同)

### e1 `bround(v,1), bround(v,0), bround(v,-1), bround(v)`;类型 decimal(7,1)、decimal(6,0)、decimal(6,0)
| k | | | | |
|---|---|---|---|---|
| 1 | 1.2 | 1 | 0 | 1 |
| 2 | -2.8 | -3 | 0 | -3 |
| 3 | 0.0 | 0 | 0 | 0 |
| 4 | NULL | NULL | NULL | NULL |

### e2 `bround(i,-1), bround(b,-1), bround(l,-1), bround(i)`;类型 int、tinyint、bigint
| k | | | | |
|---|---|---|---|---|
| 1 | 20 | 20 | 40 | 25 |
| 2 | -40 | -20 | -20 | -35 |
| 3 | 0 | 0 | 123456790 | 0 |

### e3 `bround(d,2), bround(f,1), bround(d), bround(d,-1)`;类型 double、float
| k | | | | |
|---|---|---|---|---|
| 1 | 0.28 | 0.3 | 0.0 | 0.0 |
| 2 | 2.68 | 1.1 | 3.0 | 0.0 |
| 3 | -0.12 | -2.5 | 0.0 | 0.0 |

### e4 `round(d,2), round(f,1), round(d,0), round(d,-1), round(d)`;类型 double、float(**R2 的行为变化，k=1 和 k=3 是现在不一致的格**)
| k | | | | | |
|---|---|---|---|---|---|
| 1 | **0.29** | 0.3 | 0.0 | 0.0 | 0.0 |
| 2 | 2.68 | 1.1 | 3.0 | 0.0 | 3.0 |
| 3 | **-0.13** | -2.5 | 0.0 | 0.0 | 0.0 |

FLOAT 先转成 double 再取十进制表示：1.15f 转成 1.149999976…,所以 round 和 bround 都得 1.1。

### e5 `ceil(v,1), floor(v,1), ceil(v,-1), floor(v,-1), ceil(v,3)`;类型 decimal(7,1)、decimal(7,1)、decimal(6,0)、decimal(6,0)、decimal(8,2)
| k | | | | | |
|---|---|---|---|---|---|
| 1 | 1.3 | 1.2 | 10 | 0 | 1.25 |
| 2 | -2.7 | -2.8 | 0 | -10 | -2.75 |
| 3 | 0.1 | 0.0 | 10 | 0 | 0.05 |

### e6 `ceil(i,-1), floor(b,-1), ceil(l,1), floor(l,-2), ceil(i,0)`;类型 decimal(11,0)、decimal(4,0)、decimal(21,0)、decimal(21,0)、decimal(11,0)
| k | | | | | |
|---|---|---|---|---|---|
| 1 | 30 | 20 | 35 | 0 | 25 |
| 2 | -30 | -20 | -25 | -100 | -35 |
| 3 | 0 | 0 | 123456789 | 123456700 | 0 |

### e7 `ceil(d,2), floor(d,-1), ceil(f,1), floor(f,0)`;类型 decimal(18,2)、decimal(16,0)、decimal(9,1)、decimal(8,0)
| k | | | | |
|---|---|---|---|---|
| 1 | 0.29 | 0 | 0.3 | 0 |
| 2 | 2.68 | 0 | 1.2 | 1 |
| 3 | -0.12 | -10 | -2.5 | -3 |

- double 按 decimal(30,15) 参与运算,float 按 decimal(14,7)。
- 表里第 4 个类型 decimal(8,0) 是按 `RoundBase.dataType` 的规则(整数位 p-s+1,再加 min(s, scale))推出来的;`raw/g7.sql` 只取了前三个 typeof。实现时用 typeof 再核一次。

### e8 单值
| 语句 | 结果 | 类型 |
|---|---|---|
| `ceiling(cast(1.234 as decimal(7,3)), 2)` | 1.24 | decimal(7,2) |
| `bround(cast(125 as tinyint), -1), bround(cast(127 as tinyint), -2)` | 120, 100 | |
| `ceil(cast('NaN' as double), 1), floor(cast('Infinity' as double), 1)` | NULL, NULL | |
| `bround(NaN, 1), round(Infinity, 2), bround(cast('-Infinity' as float), 1)` | NaN, Infinity, -Infinity | |
| `ceil(cast(9.5 as decimal(38,1)), 0)` | 10 | decimal(38,0) |
| `floor(cast(-99999999999999999999999999999999999.5 as decimal(36,1)), -2)` | -100000000000000000000000000000000000 | decimal(36,0) |
| `bround(cast(1.25 as decimal(38,2)), 1)` | 1.2 | decimal(38,1) |
| `round(cast(9.95 as decimal(38,2)), 1)` | 10.0 | decimal(38,1) |

## 2 报错(两种模式相同)
| 语句 | 结果 |
|---|---|
| `ceil(v, k)`(scale 不是常量) | `[NON_FOLDABLE_ARGUMENT]` |
| `ceil(x, null)` | `[NON_FOLDABLE_ARGUMENT]`(研究阶段 `research-l2-l5/res-*` 的 s13) |

## 3 溢出(LEGACY 与 ANSI 不同)
| 语句 | LEGACY | ANSI |
|---|---|---|
| `bround(cast(2147483647 as int), -1)` | -2147483646 | `[ARITHMETIC_OVERFLOW]` |
| `round(cast(125 as tinyint), -1)` | -126 | `[ARITHMETIC_OVERFLOW]` |
| `bround(cast(127 as tinyint), -1)` | -126 | `[ARITHMETIC_OVERFLOW]` |
| `ceil(cast(1e300 as double), 2)` | NULL | `[NUMERIC_VALUE_OUT_OF_RANGE]`(转 Decimal(30,15) 时报) |

## 4 补测(审计报告第 8 节的 T1–T6,2026-11-20)

- **SQL**:`raw-t/t1.sql`–`t21.sql`。
- **原始输出**:`raw-t/y-{35,42}-{false,true}.txt`。
- **一致性**:ANSI 开和关的结果完全相同(4 份输出两两比对)。两版 Spark 只在两处不同:
  - 38 位溢出的错误类;
  - `Double.toString` 的位数(见 T6)。

| # | 语句 | 结果(两种模式相同) |
|---|---|---|
| T1 | `typeof(floor(f,0)), typeof(bround(v,0)), typeof(bround(i)), typeof(bround(b)), typeof(bround(l,-1))` | decimal(8,0)、decimal(6,0)、int、tinyint、bigint |
| T2 | research 的 p4(`where d.k > 0`)、`min(cast(f.s as int))`、`max(case when f.k > 0 then cast(f.s as int) else f.k end)`、`max(if(f.k > 0, cast(f.s as int), f.k))` | 都是 `1, 5` |
| T3 | `ceil(cast(<38 个 9> as decimal(38,0)), -1)` | **LEGACY、ANSI 都报错**,类型是 decimal(38,0):3.5.2 报 `[DECIMAL_PRECISION_EXCEEDS_MAX_PRECISION] Decimal precision 39 exceeds max precision 38`;4.2.0 报 `[NUMERIC_VALUE_OUT_OF_RANGE.WITHOUT_SUGGESTION] ... cannot be represented as Decimal(38, 0)` |
| T3 | `round(<38 个 9> 的 decimal(38,0), -1)`、`bround(<37 个 9>5, -1)` | 同上，两种模式都报错 |
| T3 | `floor(cast(-9.99 as decimal(38,2)), 0)` | -10,decimal(37,0) |
| T4 | `bround(v, k)`(scale 是列) | `[DATATYPE_MISMATCH.NON_FOLDABLE_INPUT] Cannot resolve "bround(v, k)" ...`(和 ceil 的 `NON_FOLDABLE_ARGUMENT` 不同) |
| T4 | `bround(1.25, null)` | **NULL**(不报错;`ceil(x, null)` 才报 NON_FOLDABLE_ARGUMENT) |
| T4 | `round(2.5d, null)` | NULL,double |
| T4 | `ceil('1.5', 1)` | 1.5,decimal(22,1)(字符串按 decimal(38,18) 参与) |
| T4 | `ceil(null, 1)` | NULL,decimal(22,1) |
| T4 | `floor(cast(15 as smallint), -1)` | 10,decimal(6,0) |
| T5 | `ceil(1.5, 2147483647)` | 1.5,decimal(3,1) |
| T5 | `round(2.5d, -400)` | 0.0 |
| T6 | `bround(1.0E23d, -22)`、`round(1.0E23d, -22)`、`cast(1.0E23d as string)` | **4.2.0:1.0E23;3.5.2:9.999999999999999E22**(JDK 21 与 17 的 `Double.toString` 不同，印证 digit_mode) |
| T6 | `round(2.0E-3d,3)`、`round(5.0E-324d,330)`、`round(4.35d,1)`、`round(1.005d,2)`、`round(9.995d,2)`、`round(8.41d,1)`、`round(3.0E-5d...,5)`、`round(0.1d+0.2d,16)`、`round(100.0d/3,14)` | 0.002、4.9E-324、4.4、1.01、10.0、8.4、3.0E-5、0.3、33.33333333333334(两版相同) |
| T7 | `ceil(v,1), floor(v,-1), bround(v,1), bround(v)` 的值 | 1.3、0、1.2、1(列名另测) |
| T7 | 列名(`raw-t/hdr.*`,打开表头输出，两版相同) | `ceil(v, 1)`、`floor(v, -1)`、`ceiling(v, 1)`(保留调用时写的名字)、`bround(v, 1)`、**`bround(v, 0)`**(单参数时补 0)、`bround(i, -1)`、`round(d, 1)`、`round(d, 0)`、`ceil(i, 0)` |

## 5 补测 R-i(审计第 2 版的推断格，2026-11-20)

- **SQL**:`raw-t/t31.sql`–`t34.sql`。
- **范围**:两版 Spark,ANSI 开和关。

| 语句 | 结果 |
|---|---|
| `round(i/v, null), typeof(...)`(i=7,v=1.25 DECIMAL(7,2)) | NULL,decimal(13,0) |
| `typeof(bround(v, null))`、`typeof(round(v, null))`、`typeof(bround(i, null))` | decimal(6,0)、decimal(6,0)、int(和审计的推断相同) |
| `ceil('abc', 1)` | ANSI:`[CAST_INVALID_INPUT] The value 'abc' of the type "STRING" cannot be cast to "DECIMAL(38,18)" because it is malformed`;LEGACY:NULL |
| `round(v, '1')` | 1.3,decimal(7,1)(可折叠的字符串 scale 不报错，和审计第 2 版的做法相同) |
| 4.2.0 的 38 位溢出消息原文 | `[NUMERIC_VALUE_OUT_OF_RANGE.WITHOUT_SUGGESTION]  The 100000000000000000000000000000000000000 rounded half up from 1.0000000000000000000000000000000000000E+38 cannot be represented as Decimal(38, 0). SQLSTATE: 22003`(ceil 的消息里也写 "rounded half up") |
