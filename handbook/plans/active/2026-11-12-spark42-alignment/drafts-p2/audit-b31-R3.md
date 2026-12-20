# 第 31 批 R3 分诊：日期时间（实施会话，基于 b31fix6 全量回放）

依据 `notes-b31.md` N27。基线：`P/b31/replay-b31fix6/`（b31fix6 构建）与提交后的 `expected/*.tsv` / `classify.py`。
范围：`date*`、`datetime-*`、`timestamp*`（含 `timestampNTZ/` 全部文件）、`interval*`、`extract`、`time-bucket`、`timezone`；
TIME 类型的 `time` 为超范围（oos）不在清单。仅只读分析，不改 FE/BE、不 sync。

## 0. 范围与分类计数

| 模式 | match | P0 | P1 | P2 | known | unsupported | blocked | tool | oos |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| s35 | 565 | 11 | 23 | 73 | 75 | 507 | 0 | 0 | 0 |
| s42a | 606 | 10 | 21 | 92 | 65 | 738 | 3 | 0 | 0 |
| s35a | 162 | 0 | 14 | 9 | 17 | 319 | 0 | 0 | 0 |
| s42 | 179 | 1 | 13 | 2 | 13 | 354 | 0 | 0 | 0 |

### 各文件分类计数

| 文件 | 模式 | match | P0 | P1 | P2 | known | unsupported | blocked |
|---|---|---:|---:|---:|---:|---:|---:|---:|
| `date` | s35 | 69 | 0 | 10 | 0 | 4 | 19 | 0 |
| `date` | s42a | 69 | 0 | 7 | 2 | 4 | 20 | 0 |
| `date` | s35a | 68 | 0 | 7 | 2 | 6 | 19 | 0 |
| `date` | s42 | 68 | 0 | 10 | 0 | 4 | 20 | 0 |
| `datetime-formatting` | s35 | 30 | 1 | 0 | 0 | 0 | 0 | 0 |
| `datetime-formatting` | s42a | 32 | 2 | 0 | 0 | 0 | 0 | 0 |
| `datetime-formatting-invalid` | s35 | 22 | 0 | 0 | 0 | 15 | 0 | 0 |
| `datetime-formatting-invalid` | s42a | 37 | 0 | 0 | 0 | 0 | 0 | 0 |
| `datetime-formatting-legacy` | s35 | 20 | 5 | 0 | 0 | 6 | 0 | 0 |
| `datetime-formatting-legacy` | s42a | 23 | 5 | 0 | 0 | 6 | 0 | 0 |
| `datetime-legacy` | s35 | 135 | 0 | 10 | 0 | 10 | 49 | 0 |
| `datetime-legacy` | s42a | 135 | 0 | 7 | 6 | 12 | 83 | 0 |
| `datetime-parsing` | s35 | 25 | 0 | 0 | 0 | 0 | 0 | 0 |
| `datetime-parsing` | s42a | 26 | 0 | 0 | 0 | 0 | 0 | 0 |
| `datetime-parsing-invalid` | s35 | 26 | 0 | 1 | 0 | 0 | 1 | 0 |
| `datetime-parsing-invalid` | s42a | 27 | 0 | 1 | 0 | 0 | 1 | 0 |
| `datetime-parsing-invalid` | s35a | 26 | 0 | 1 | 0 | 0 | 1 | 0 |
| `datetime-parsing-invalid` | s42 | 27 | 0 | 1 | 0 | 0 | 1 | 0 |
| `datetime-parsing-legacy` | s35 | 24 | 1 | 0 | 0 | 0 | 0 | 0 |
| `datetime-parsing-legacy` | s42a | 25 | 0 | 0 | 1 | 0 | 0 | 0 |
| `datetime-special` | s35 | 0 | 1 | 0 | 2 | 0 | 1 | 0 |
| `datetime-special` | s42a | 0 | 0 | 0 | 3 | 0 | 1 | 0 |
| `datetime-special` | s35a | 0 | 0 | 0 | 3 | 0 | 1 | 0 |
| `datetime-special` | s42 | 0 | 1 | 0 | 2 | 0 | 1 | 0 |
| `extract` | s35 | 0 | 0 | 0 | 67 | 3 | 59 | 0 |
| `extract` | s42a | 0 | 0 | 0 | 67 | 3 | 59 | 0 |
| `extract-value-nulltype-single-pass` | s42a | 0 | 0 | 0 | 1 | 0 | 0 | 0 |
| `extract-value-resolution-edge-cases` | s42a | 1 | 0 | 0 | 4 | 0 | 0 | 3 |
| `interval` | s35 | 12 | 0 | 2 | 0 | 3 | 268 | 0 |
| `interval` | s42a | 8 | 0 | 6 | 0 | 3 | 269 | 0 |
| `interval` | s35a | 8 | 0 | 6 | 0 | 3 | 268 | 0 |
| `interval` | s42 | 12 | 0 | 2 | 0 | 3 | 269 | 0 |
| `time-bucket` | s42a | 2 | 0 | 0 | 0 | 0 | 72 | 0 |
| `timestamp` | s35 | 66 | 0 | 0 | 0 | 6 | 30 | 0 |
| `timestamp` | s42a | 66 | 0 | 0 | 4 | 8 | 63 | 0 |
| `timestamp` | s35a | 60 | 0 | 0 | 4 | 8 | 30 | 0 |
| `timestamp` | s42 | 72 | 0 | 0 | 0 | 6 | 63 | 0 |
| `timestamp-ltz` | s35 | 4 | 0 | 0 | 1 | 0 | 3 | 0 |
| `timestamp-ltz` | s42a | 4 | 0 | 0 | 1 | 0 | 17 | 0 |
| `timestamp-ntz` | s35 | 15 | 0 | 0 | 1 | 0 | 3 | 0 |
| `timestamp-ntz` | s42a | 19 | 0 | 0 | 1 | 1 | 13 | 0 |
| `timestampNTZ/datetime-special` | s35 | 0 | 1 | 0 | 2 | 0 | 1 | 0 |
| `timestampNTZ/datetime-special` | s42a | 0 | 1 | 0 | 2 | 0 | 1 | 0 |
| `timestampNTZ/datetime-special-ansi` | s35 | 0 | 0 | 0 | 0 | 3 | 1 | 0 |
| `timestampNTZ/datetime-special-ansi` | s42a | 0 | 0 | 0 | 0 | 3 | 1 | 0 |
| `timestampNTZ/timestamp` | s35 | 60 | 2 | 0 | 0 | 10 | 30 | 0 |
| `timestampNTZ/timestamp` | s42a | 66 | 2 | 0 | 0 | 10 | 63 | 0 |
| `timestampNTZ/timestamp-ansi` | s35 | 54 | 0 | 0 | 0 | 14 | 34 | 0 |
| `timestampNTZ/timestamp-ansi` | s42a | 60 | 0 | 0 | 0 | 14 | 67 | 0 |
| `timezone` | s35 | 3 | 0 | 0 | 0 | 1 | 8 | 0 |
| `timezone` | s42a | 6 | 0 | 0 | 0 | 1 | 8 | 0 |

## 1. P0 结果不同（按差异签名聚类）

共 22 条，5 簇。每簇 3 条样本；全部位置见簇尾。

### P0-01 rows differ: 1582-05-31 19:40:35.123 != 1582-05-31 19:40:35.123000（13 条）

模式计数：s35=6，s42a=7
文件计数：`datetime-formatting`=3，`datetime-formatting-legacy`=10
建议：日期时间格式化小数尾零/精度显示差异：P0 待修（对照 Spark 输出与 DATETIME 精度）

样本（每簇最多 3 条）：
- `s35 datetime-formatting:30`
  - 语句：`select col, date_format(col, '') from v`
  - Spark 期望原文：`["1582-05-31 19:40:35.123\t", "1969-12-31 15:00:00\t", "1970-12-31 04:59:59.999\t", "1996-03-31 07:03:33.123\t", "2018-11-17 05:33:33.123\t", "2019-12-31 09:33:33.123\t", "2100-01-01 01:33:33.123"]`
  - SR 实际：`["1582-05-31 19:40:35.123000\tNULL", "1969-12-31 15:00:00\tNULL", "1970-12-31 04:59:59.999000\tNULL", "1996-03-31 07:03:33.123000\tNULL", "2018-11-17 05:33:33.123000\tNULL", "2019-12-31 09:33:33.123000\tNULL", "2100-01-01 01:33:33.123000\tNULL"]`
- `s35 datetime-formatting-legacy:7`
  - 语句：`select col, date_format(col, 'E EE EEE EEEE') from v`
  - Spark 期望原文：`["1582-05-31 19:40:35.123\tThu Thu Thu Thursday", "1969-12-31 15:00:00\tWed Wed Wed Wednesday", "1970-12-31 04:59:59.999\tThu Thu Thu Thursday", "1996-03-31 07:03:33.123\tSun Sun Sun Sunday", "2018-11-17 05:33:33.123\tSat Sat Sat Saturday", "2019-12-31 09:33:33.123\tTue Tue Tue Tuesday", "2100-01-01 01:33:33.123\tFri Fri Fri Friday"]`
  - SR 实际：`["1582-05-31 19:40:35.123000\tMon Mon Mon Monday", "1969-12-31 15:00:00\tWed Wed Wed Wednesday", "1970-12-31 04:59:59.999000\tThu Thu Thu Thursday", "1996-03-31 07:03:33.123000\tSun Sun Sun Sunday", "2018-11-17 05:33:33.123000\tSat Sat Sat Saturday", "2019-12-31 09:33:33.123000\tTue Tue Tue Tuesday", "2100-01-01 01:33:33.123000\tFri Fri Fri Friday"]`
- `s35 datetime-formatting-legacy:21`
  - 语句：`select col, date_format(col, 'z zz zzz zzzz') from v`
  - Spark 期望原文：`["1582-05-31 19:40:35.123\tPST PST PST Pacific Standard Time", "1969-12-31 15:00:00\tPST PST PST Pacific Standard Time", "1970-12-31 04:59:59.999\tPST PST PST Pacific Standard Time", "1996-03-31 07:03:33.123\tPST PST PST Pacific Standard Time", "2018-11-17 05:33:33.123\tPST PST PST Pacific Standard Time", "2019-12-31 09:33:33.123\tPST PST PST Pacific Standard Time", "2100-01-01 01:33:33.123\tPST PST PST Pacific Standard Time"]`
  - SR 实际：`["1582-05-31 19:40:35.123000\tLMT LMT LMT LMT", "1969-12-31 15:00:00\tPST PST PST PST", "1970-12-31 04:59:59.999000\tPST PST PST PST", "1996-03-31 07:03:33.123000\tPST PST PST PST", "2018-11-17 05:33:33.123000\tPST PST PST PST", "2019-12-31 09:33:33.123000\tPST PST PST PST", "2100-01-01 01:33:33.123000\tPST PST PST PST"]`
全部位置：
- s35: datetime-formatting: 30, datetime-formatting-legacy: 7,21,22,24,30
- s42a: datetime-formatting: 8,30, datetime-formatting-legacy: 7,21,22,24,30

### P0-02 rows differ: +999999-03-18 != NULL（4 条）

模式计数：s35=2，s42a=1，s42=1
文件计数：`datetime-special`=2，`timestampNTZ/datetime-special`=2
建议：P0/P2 年份超出 1..9999：与 fix6 新增 known:datetime-year-range 对应，建议按 known 归类（R3 复核）

样本（每簇最多 3 条）：
- `s35 datetime-special:1`
  - 语句：`select make_date(999999, 3, 18), make_date(-1, 1, 28)`
  - Spark 期望原文：`["+999999-03-18\t-0001-01-28"]`
  - SR 实际：`["NULL\tNULL"]`
- `s35 timestampNTZ/datetime-special:1`
  - 语句：`select make_date(999999, 3, 18), make_date(-1, 1, 28)`
  - Spark 期望原文：`["+999999-03-18\t-0001-01-28"]`
  - SR 实际：`["NULL\tNULL"]`
- `s42a timestampNTZ/datetime-special:1`
  - 语句：`select make_date(999999, 3, 18), make_date(-1, 1, 28)`
  - Spark 期望原文：`["+999999-03-18\t-0001-01-28"]`
  - SR 实际：`["NULL\tNULL"]`
全部位置：
- s35: datetime-special: 1, timestampNTZ/datetime-special: 1
- s42a: timestampNTZ/datetime-special: 1
- s42: datetime-special: 1

### P0-03 rows differ: 2019-10-06 10:11:12.123 != 2019-10-06 03:11:12.123000（2 条）

模式计数：s35=1，s42a=1
文件计数：`timestampNTZ/timestamp`=2
建议：P0 日期时间结果不同：待逐簇修复或写已知差异

样本（每簇最多 3 条）：
- `s35 timestampNTZ/timestamp:41`
  - 语句：`select to_timestamp('2019-10-06 10:11:12.123UTC', 'yyyy-MM-dd HH:mm:ss.SSSSSS[zzz]')`
  - Spark 期望原文：`["2019-10-06 10:11:12.123"]`
  - SR 实际：`["2019-10-06 03:11:12.123000"]`
- `s42a timestampNTZ/timestamp:74`
  - 语句：`select to_timestamp('2019-10-06 10:11:12.123UTC', 'yyyy-MM-dd HH:mm:ss.SSSSSS[zzz]')`
  - Spark 期望原文：`["2019-10-06 10:11:12.123"]`
  - SR 实际：`["2019-10-06 03:11:12.123000"]`
全部位置：
- s35: timestampNTZ/timestamp: 41
- s42a: timestampNTZ/timestamp: 74

### P0-04 rows differ: 2019-10-06 10:11:12.12345 != 2019-10-06 08:11:12.123450（2 条）

模式计数：s35=1，s42a=1
文件计数：`timestampNTZ/timestamp`=2
建议：P0 日期时间结果不同：待逐簇修复或写已知差异

样本（每簇最多 3 条）：
- `s35 timestampNTZ/timestamp:43`
  - 语句：`select to_timestamp('2019-10-06 10:11:12.12345CST', 'yyyy-MM-dd HH:mm:ss.SSSSSS[zzz]')`
  - Spark 期望原文：`["2019-10-06 10:11:12.12345"]`
  - SR 实际：`["2019-10-06 08:11:12.123450"]`
- `s42a timestampNTZ/timestamp:76`
  - 语句：`select to_timestamp('2019-10-06 10:11:12.12345CST', 'yyyy-MM-dd HH:mm:ss.SSSSSS[zzz]')`
  - Spark 期望原文：`["2019-10-06 10:11:12.12345"]`
  - SR 实际：`["2019-10-06 08:11:12.123450"]`
全部位置：
- s35: timestampNTZ/timestamp: 43
- s42a: timestampNTZ/timestamp: 76

### P0-05 rows differ: 2020-12-30 00:00:00 != NULL（1 条）

模式计数：s35=1
文件计数：`datetime-parsing-legacy`=1
建议：P0 日期时间结果不同：待逐簇修复或写已知差异

样本（每簇最多 3 条）：
- `s35 datetime-parsing-legacy:22`
  - 语句：`select to_timestamp('2020-30-365', 'yyyy-dd-DDD')`
  - Spark 期望原文：`["2020-12-30 00:00:00"]`
  - SR 实际：`["NULL"]`
全部位置：
- s35: datetime-parsing-legacy: 22

## 2. P1 该报错却执行（按 Spark 错误类聚类）

共 71 条，7 簇。每簇 3 条样本；全部位置见簇尾。

### P1-01 spark error: DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE（42 条）

模式计数：s35=16，s42a=12，s35a=6，s42=8
文件计数：`date`=28，`datetime-legacy`=14
建议：P1 日期/时间隐式转换或算子输入类型检查缺失：成组修（date/datetime/timestamp/interval）

样本（每簇最多 3 条）：
- `s35 date:33`
  - 语句：`select date_add('2011-11-11', 1L)`
  - Spark 期望原文：`"ERROR DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE"`
  - SR 实际：`["2011-11-12"]`
- `s35 date:34`
  - 语句：`select date_add('2011-11-11', 1.0)`
  - Spark 期望原文：`"ERROR DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE"`
  - SR 实际：`["2011-11-12"]`
- `s35 date:35`
  - 语句：`select date_add('2011-11-11', 1E1)`
  - Spark 期望原文：`"ERROR DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE"`
  - SR 实际：`["2011-11-21"]`
全部位置：
- s35: date: 33,34,35,46,47,48,55,56, datetime-legacy: 33,34,35,46,47,48,55,56
- s42a: date: 33,34,35,46,47,48, datetime-legacy: 33,34,35,46,47,48
- s35a: date: 33,34,35,46,47,48
- s42: date: 33,34,35,46,47,48,55,56

### P1-02 spark error: CAST_INVALID_INPUT（8 条）

模式计数：s42a=4，s35a=4
文件计数：`interval`=8
建议：P1 字符串转日期/时间戳严格检查（CAST_INVALID_INPUT）

样本（每簇最多 3 条）：
- `s42a interval:157`
  - 语句：`select '4 11:11' - interval '4 22:12' day to minute`
  - Spark 期望原文：`"ERROR CAST_INVALID_INPUT"`
  - SR 实际：`["NULL"]`
- `s42a interval:158`
  - 语句：`select '4 12:12:12' + interval '4 22:12' day to minute`
  - Spark 期望原文：`"ERROR CAST_INVALID_INPUT"`
  - SR 实际：`["NULL"]`
- `s42a interval:162`
  - 语句：`select str - interval '4 22:12' day to minute from interval_view`
  - Spark 期望原文：`"ERROR CAST_INVALID_INPUT"`
  - SR 实际：`["NULL"]`
全部位置：
- s42a: interval: 157,158,162,163
- s35a: interval: 157,158,162,163

### P1-03 spark error: DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES（8 条）

模式计数：s35=2，s42a=2，s35a=2，s42=2
文件计数：`interval`=8
建议：P1 日期/interval 二元运算类型检查

样本（每簇最多 3 条）：
- `s35 interval:155`
  - 语句：`select interval '2' year + '3-3'`
  - Spark 期望原文：`"ERROR DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES"`
  - SR 实际：`["NULL"]`
- `s35 interval:160`
  - 语句：`select interval '2' year + str from interval_view`
  - Spark 期望原文：`"ERROR DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES"`
  - SR 实际：`["NULL"]`
- `s42a interval:155`
  - 语句：`select interval '2' year + '3-3'`
  - Spark 期望原文：`"ERROR DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES"`
  - SR 实际：`["NULL"]`
全部位置：
- s35: interval: 155,160
- s42a: interval: 155,160
- s35a: interval: 155,160
- s42: interval: 155,160

### P1-04 spark error: SECOND_FUNCTION_ARGUMENT_NOT_INTEGER（6 条）

模式计数：s35=4，s42=2
文件计数：`date`=4，`datetime-legacy`=2
建议：P1 date_add/date_sub 秒参数必须整数（Spark 错误类）

样本（每簇最多 3 条）：
- `s35 date:37`
  - 语句：`select date_add('2011-11-11', '1.2')`
  - Spark 期望原文：`"ERROR SECOND_FUNCTION_ARGUMENT_NOT_INTEGER"`
  - SR 实际：`["2011-11-12"]`
- `s35 date:50`
  - 语句：`select date_sub(date'2011-11-11', '1.2')`
  - Spark 期望原文：`"ERROR SECOND_FUNCTION_ARGUMENT_NOT_INTEGER"`
  - SR 实际：`["2011-11-10"]`
- `s35 datetime-legacy:37`
  - 语句：`select date_add('2011-11-11', '1.2')`
  - Spark 期望原文：`"ERROR SECOND_FUNCTION_ARGUMENT_NOT_INTEGER"`
  - SR 实际：`["2011-11-12"]`
全部位置：
- s35: date: 37,50, datetime-legacy: 37,50
- s42: date: 37,50

### P1-05 spark error: long overflow（4 条）

模式计数：s35=1，s42a=1，s35a=1，s42=1
文件计数：`datetime-parsing-invalid`=4
建议：P1 timestamp/日期运算 long overflow 检查

样本（每簇最多 3 条）：
- `s35 datetime-parsing-invalid:0`
  - 语句：`select to_timestamp('294248', 'y')`
  - Spark 期望原文：`"ERROR long overflow"`
  - SR 实际：`["NULL"]`
- `s42a datetime-parsing-invalid:0`
  - 语句：`select to_timestamp('294248', 'y')`
  - Spark 期望原文：`"ERROR long overflow"`
  - SR 实际：`["NULL"]`
- `s35a datetime-parsing-invalid:0`
  - 语句：`select to_timestamp('294248', 'y')`
  - Spark 期望原文：`"ERROR long overflow"`
  - SR 实际：`["NULL"]`
全部位置：
- s35: datetime-parsing-invalid: 0
- s42a: datetime-parsing-invalid: 0
- s35a: datetime-parsing-invalid: 0
- s42: datetime-parsing-invalid: 0

### P1-06 spark error: ILLEGAL_DAY_OF_WEEK（2 条）

模式计数：s42a=2
文件计数：`date`=1，`datetime-legacy`=1
建议：P1 next_day 星期参数校验（ILLEGAL_DAY_OF_WEEK）

样本（每簇最多 3 条）：
- `s42a date:22`
  - 语句：`select next_day("2015-07-23", "xx")`
  - Spark 期望原文：`"ERROR ILLEGAL_DAY_OF_WEEK"`
  - SR 实际：`["NULL"]`
- `s42a datetime-legacy:22`
  - 语句：`select next_day("2015-07-23", "xx")`
  - Spark 期望原文：`"ERROR ILLEGAL_DAY_OF_WEEK"`
  - SR 实际：`["NULL"]`
全部位置：
- s42a: date: 22, datetime-legacy: 22

### P1-07 spark error: _LEGACY_ERROR_TEMP_2000（1 条）

模式计数：s35a=1
文件计数：`date`=1
建议：P1 3.5 字面量/日期解析错误类

样本（每簇最多 3 条）：
- `s35a date:22`
  - 语句：`select next_day("2015-07-23", "xx")`
  - Spark 期望原文：`"ERROR _LEGACY_ERROR_TEMP_2000"`
  - SR 实际：`["NULL"]`
全部位置：
- s35a: date: 22

## 3. P2 方言报错而 Spark 有结果（按报错正文聚类）

共 176 条，13 簇。每簇 3 条样本；全部位置见簇尾。

### P2-01 dialect error: Unknown table ?.（134 条）

模式计数：s35=67，s42a=67
文件计数：`extract`=134
建议：P2 连带项：extract 的 setup CREATE TEMPORARY VIEW 因 INTERVAL 值不支持被拒绝，67 条 Unknown table；建议归 blocked 或先补准备语句/unsupported

样本（每簇最多 3 条）：
- `s35 extract:1`
  - 语句：`select extract(year from c), extract(year from ntz), extract(year from i) from t`
  - Spark 期望原文：`["2011\t2011\t11"]`
  - SR 实际：`"ERROR Getting analyzing error. Detail message: Unknown table 'sqltest_replay_s35_extract.t'."`
- `s35 extract:7`
  - 语句：`select extract(quarter from c), extract(quarter from ntz) from t`
  - Spark 期望原文：`["2\t2"]`
  - SR 实际：`"ERROR Getting analyzing error. Detail message: Unknown table 'sqltest_replay_s35_extract.t'."`
- `s35 extract:9`
  - 语句：`select extract(month from c), extract(month from ntz), extract(month from i) from t`
  - Spark 期望原文：`["5\t5\t8"]`
  - SR 实际：`"ERROR Getting analyzing error. Detail message: Unknown table 'sqltest_replay_s35_extract.t'."`
全部位置：
- s35: extract: 1,7,9,13,16,19,24,29,34,42,43,44,45,46,47,48,49,50,51,52,53,54,55,56,57,58,59,60,61,62,63,64,65,66,67,68,69,70,71,72,73,74,75,76,77,78,79,82,84,85,86,87,88,89,90,91,92,93,94,95,96,97,98,99,100,101,127
- s42a: extract: 1,7,9,13,16,19,24,29,34,42,43,44,45,46,47,48,49,50,51,52,53,54,55,56,57,58,59,60,61,62,63,64,65,66,67,68,69,70,71,72,73,74,75,76,77,78,79,82,84,85,86,87,88,89,90,91,92,93,94,95,96,97,98,99,100,101,127

### P2-02 dialect error: [DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] Cannot resolve ? due to data type mismatch: The second par（8 条）

模式计数：s42a=8
文件计数：`date`=2，`datetime-legacy`=4，`timestamp`=2
建议：P2 日期/时间/interval 隐式转换报错；簇内评估低成本修或 unsupported 文档

样本（每簇最多 3 条）：
- `s42a date:64`
  - 语句：`select date '2001-10-01' - '2001-09-28'`
  - Spark 期望原文：`["3 00:00:00.000000000"]`
  - SR 实际：`"ERROR Getting analyzing error. Detail message: [DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] Cannot resolve \"date_sub('2001-10-01', '2001-09-28')\" due to data type mismatch: The second parameter requires the (\"INT\" or \"SMALLINT\" or \"TINYINT\") type, however \"'2001-09-28'\" has the type \"DOUBLE\".."`
- `s42a date:69`
  - 语句：`select date '2001-09-28' - date_str from date_view`
  - Spark 期望原文：`["-3696 00:00:00.000000000"]`
  - SR 实际：`"ERROR Getting analyzing error. Detail message: [DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] Cannot resolve \"date_sub('2001-09-28', date_str)\" due to data type mismatch: The second parameter requires the (\"INT\" or \"SMALLINT\" or \"TINYINT\") type, however \"date_str\" has the type \"DOUBLE\".."`
- `s42a datetime-legacy:64`
  - 语句：`select date '2001-10-01' - '2001-09-28'`
  - Spark 期望原文：`["3 00:00:00.000000000"]`
  - SR 实际：`"ERROR Getting analyzing error. Detail message: [DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] Cannot resolve \"date_sub('2001-10-01', '2001-09-28')\" due to data type mismatch: The second parameter requires the (\"INT\" or \"SMALLINT\" or \"TINYINT\") type, however \"'2001-09-28'\" has the type \"DOUBLE\".."`
全部位置：
- s42a: date: 64,69, datetime-legacy: 64,69,206,212, timestamp: 104,110

### P2-03 dialect error: Invalid date or timestamp literal: -N-N-N N:N:N.（6 条）

模式计数：s35=2，s42a=2，s35a=1，s42=1
文件计数：`datetime-special`=4，`timestampNTZ/datetime-special`=2
建议：P2 年份超出 1..9999（fix6 docs 已知差异）：建议归 known:datetime-year-range（R3 复核）

样本（每簇最多 3 条）：
- `s35 datetime-special:2`
  - 语句：`select timestamp'-1969-12-31 16:00:00', timestamp'-0015-03-18 16:00:00', timestamp'-000001', timestamp'99999-03-18T12:03:17'`
  - Spark 期望原文：`["-1969-12-31 16:00:00\t-0015-03-18 16:00:00\t-0001-01-01 00:00:00\t+99999-03-18 12:03:17"]`
  - SR 实际：`"ERROR Getting syntax error from line 1, column 7 to line 1, column 16. Detail message: Invalid date or timestamp literal: -1969-12-31 16:00:00."`
- `s35 timestampNTZ/datetime-special:2`
  - 语句：`select timestamp'-1969-12-31 16:00:00', timestamp'-0015-03-18 16:00:00', timestamp'-000001', timestamp'99999-03-18T12:03:17'`
  - Spark 期望原文：`["-1969-12-31 16:00:00\t-0015-03-18 16:00:00\t-0001-01-01 00:00:00\t+99999-03-18 12:03:17"]`
  - SR 实际：`"ERROR Getting syntax error from line 1, column 7 to line 1, column 16. Detail message: Invalid date or timestamp literal: -1969-12-31 16:00:00."`
- `s42a datetime-special:2`
  - 语句：`select timestamp'-1969-12-31 16:00:00', timestamp'-0015-03-18 16:00:00', timestamp'-000001', timestamp'99999-03-18T12:03:17'`
  - Spark 期望原文：`["-1969-12-31 16:00:00\t-0015-03-18 16:00:00\t-0001-01-01 00:00:00\t+99999-03-18 12:03:17"]`
  - SR 实际：`"ERROR Getting syntax error from line 1, column 7 to line 1, column 16. Detail message: Invalid date or timestamp literal: -1969-12-31 16:00:00."`
全部位置：
- s35: datetime-special: 2, timestampNTZ/datetime-special: 2
- s42a: datetime-special: 2, timestampNTZ/datetime-special: 2
- s35a: datetime-special: 2
- s42: datetime-special: 2

### P2-04 dialect error: Invalid date or timestamp literal: N-N-N.（6 条）

模式计数：s35=2，s42a=2，s35a=1，s42=1
文件计数：`datetime-special`=4，`timestampNTZ/datetime-special`=2
建议：P2 年份超出 1..9999（fix6 docs 已知差异）：建议归 known:datetime-year-range（R3 复核）

样本（每簇最多 3 条）：
- `s35 datetime-special:0`
  - 语句：`select date'999999-03-18', date'-0001-1-28', date'0015'`
  - Spark 期望原文：`["+999999-03-18\t-0001-01-28\t0015-01-01"]`
  - SR 实际：`"ERROR Getting syntax error from line 1, column 7 to line 1, column 11. Detail message: Invalid date or timestamp literal: 999999-03-18."`
- `s35 timestampNTZ/datetime-special:0`
  - 语句：`select date'999999-03-18', date'-0001-1-28', date'0015'`
  - Spark 期望原文：`["+999999-03-18\t-0001-01-28\t0015-01-01"]`
  - SR 实际：`"ERROR Getting syntax error from line 1, column 7 to line 1, column 11. Detail message: Invalid date or timestamp literal: 999999-03-18."`
- `s42a datetime-special:0`
  - 语句：`select date'999999-03-18', date'-0001-1-28', date'0015'`
  - Spark 期望原文：`["+999999-03-18\t-0001-01-28\t0015-01-01"]`
  - SR 实际：`"ERROR Getting syntax error from line 1, column 7 to line 1, column 11. Detail message: Invalid date or timestamp literal: 999999-03-18."`
全部位置：
- s35: datetime-special: 0, timestampNTZ/datetime-special: 0
- s42a: datetime-special: 0, timestampNTZ/datetime-special: 0
- s35a: datetime-special: 0
- s42: datetime-special: 0

### P2-05 dialect error: [DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] Cannot resolve ? due to data type mismatch: Parameter N re（6 条）

模式计数：s35a=6
文件计数：`date`=2，`timestamp`=4
建议：P2 日期/时间/interval 隐式转换报错；簇内评估低成本修或 unsupported 文档

样本（每簇最多 3 条）：
- `s35a date:64`
  - 语句：`select date '2001-10-01' - '2001-09-28'`
  - Spark 期望原文：`["3 00:00:00.000000000"]`
  - SR 实际：`"ERROR Getting analyzing error. Detail message: [DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] Cannot resolve \"date_sub('2001-10-01', '2001-09-28')\" due to data type mismatch: Parameter 2 requires the (\"INT\" or \"SMALLINT\" or \"TINYINT\") type, however \"'2001-09-28'\" has the type \"DOUBLE\".."`
- `s35a date:69`
  - 语句：`select date '2001-09-28' - date_str from date_view`
  - Spark 期望原文：`["-3696 00:00:00.000000000"]`
  - SR 实际：`"ERROR Getting analyzing error. Detail message: [DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] Cannot resolve \"date_sub('2001-09-28', date_str)\" due to data type mismatch: Parameter 2 requires the (\"INT\" or \"SMALLINT\" or \"TINYINT\") type, however \"date_str\" has the type \"DOUBLE\".."`
- `s35a timestamp:71`
  - 语句：`select timestamp'2011-11-11 11:11:11' - '2011-11-11 11:11:10'`
  - Spark 期望原文：`["0 00:00:01.000000000"]`
  - SR 实际：`"ERROR Getting analyzing error. Detail message: [DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] Cannot resolve \"('2011-11-11 11:11:11' - '2011-11-11 11:11:10')\" due to data type mismatch: Parameter 2 requires the \"(TIMESTAMP OR TIMESTAMP WITHOUT TIME ZONE)\" type, however \"'2011-11-11 11:11:10'\" has the type \"STRING\".."`
全部位置：
- s35a: date: 64,69, timestamp: 71,72,76,77

### P2-06 dialect error: [DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] Cannot resolve ? due to data type mismatch: The first para（4 条）

模式计数：s42a=4
文件计数：`datetime-legacy`=2，`timestamp`=2
建议：P2 日期/时间/interval 隐式转换报错；簇内评估低成本修或 unsupported 文档

样本（每簇最多 3 条）：
- `s42a datetime-legacy:207`
  - 语句：`select '2011-11-11 11:11:11' - timestamp'2011-11-11 11:11:10'`
  - Spark 期望原文：`["0 00:00:01.000000000"]`
  - SR 实际：`"ERROR Getting analyzing error. Detail message: [DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] Cannot resolve \"('2011-11-11 11:11:11' - '2011-11-11 11:11:10')\" due to data type mismatch: The first parameter requires the \"(TIMESTAMP OR TIMESTAMP WITHOUT TIME ZONE)\" type, however \"'2011-11-11 11:11:11'\" has the type \"STRING\".."`
- `s42a datetime-legacy:211`
  - 语句：`select str - timestamp'2011-11-11 11:11:11' from ts_view`
  - Spark 期望原文：`["0 00:00:00.000000000"]`
  - SR 实际：`"ERROR Getting analyzing error. Detail message: [DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] Cannot resolve \"(str - '2011-11-11 11:11:11')\" due to data type mismatch: The first parameter requires the \"(TIMESTAMP OR TIMESTAMP WITHOUT TIME ZONE)\" type, however \"str\" has the type \"STRING\".."`
- `s42a timestamp:105`
  - 语句：`select '2011-11-11 11:11:11' - timestamp'2011-11-11 11:11:10'`
  - Spark 期望原文：`["0 00:00:01.000000000"]`
  - SR 实际：`"ERROR Getting analyzing error. Detail message: [DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] Cannot resolve \"('2011-11-11 11:11:11' - '2011-11-11 11:11:10')\" due to data type mismatch: The first parameter requires the \"(TIMESTAMP OR TIMESTAMP WITHOUT TIME ZONE)\" type, however \"'2011-11-11 11:11:11'\" has the type \"STRING\".."`
全部位置：
- s42a: datetime-legacy: 207,211, timestamp: 105,109

### P2-07 dialect error: Column ? cannot be resolved.（2 条）

模式计数：s42a=2
文件计数：`extract-value-nulltype-single-pass`=1，`extract-value-resolution-edge-cases`=1
建议：P2 列引用/解析差异；待查

样本（每簇最多 3 条）：
- `s42a extract-value-nulltype-single-pass:0`
  - 语句：`SELECT col.a FROM (SELECT null AS col) t`
  - Spark 期望原文：`["NULL"]`
  - SR 实际：`"ERROR Getting analyzing error. Detail message: Column '`col`.`a`' cannot be resolved."`
- `s42a extract-value-resolution-edge-cases:5`
  - 语句：`SELECT col.a FROM (SELECT null AS col) t`
  - Spark 期望原文：`["NULL"]`
  - SR 实际：`"ERROR Getting analyzing error. Detail message: Column '`col`.`a`' cannot be resolved."`
全部位置：
- s42a: extract-value-nulltype-single-pass: 0, extract-value-resolution-edge-cases: 5

### P2-08 dialect error: ERROR [DATETIME_FIELD_OUT_OF_BOUNDS] Invalid value for Year: N: BE:N（2 条）

模式计数：s42a=1，s35a=1
文件计数：`datetime-special`=2
建议：P2 年份超出 1..9999（fix6 docs 已知差异）：建议归 known:datetime-year-range（R3 复核）

样本（每簇最多 3 条）：
- `s42a datetime-special:1`
  - 语句：`select make_date(999999, 3, 18), make_date(-1, 1, 28)`
  - Spark 期望原文：`["+999999-03-18\t-0001-01-28"]`
  - SR 实际：`"ERROR [DATETIME_FIELD_OUT_OF_BOUNDS] Invalid value for Year: 999999: BE:10001"`
- `s35a datetime-special:1`
  - 语句：`select make_date(999999, 3, 18), make_date(-1, 1, 28)`
  - Spark 期望原文：`["+999999-03-18\t-0001-01-28"]`
  - SR 实际：`"ERROR [DATETIME_FIELD_OUT_OF_BOUNDS] Invalid value for Year: 999999: BE:10001"`
全部位置：
- s42a: datetime-special: 1
- s35a: datetime-special: 1

### P2-09 dialect error: [UNRESOLVED_ROUTINE] No matching function with signature: to_timestamp_ltz(varchar, varchar).（2 条）

模式计数：s35=1，s42a=1
文件计数：`timestamp-ltz`=2
建议：P2 缺函数/语法（to_timestamp_ntz 等）：评估实现或归 unsupported 文档

样本（每簇最多 3 条）：
- `s35 timestamp-ltz:1`
  - 语句：`select to_timestamp_ltz(null), to_timestamp_ltz('2016-12-31 00:12:00'), to_timestamp_ltz('2016-12-31', 'yyyy-MM-dd')`
  - Spark 期望原文：`["NULL\t2016-12-31 00:12:00\t2016-12-31 00:00:00"]`
  - SR 实际：`"ERROR Getting analyzing error from line 1, column 72 to line 1, column 115. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: to_timestamp_ltz(varchar, varchar)."`
- `s42a timestamp-ltz:1`
  - 语句：`select to_timestamp_ltz(null), to_timestamp_ltz('2016-12-31 00:12:00'), to_timestamp_ltz('2016-12-31', 'yyyy-MM-dd')`
  - Spark 期望原文：`["NULL\t2016-12-31 00:12:00\t2016-12-31 00:00:00"]`
  - SR 实际：`"ERROR Getting analyzing error from line 1, column 72 to line 1, column 115. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: to_timestamp_ltz(varchar, varchar)."`
全部位置：
- s35: timestamp-ltz: 1
- s42a: timestamp-ltz: 1

### P2-10 dialect error: [UNRESOLVED_ROUTINE] No matching function with signature: to_timestamp_ntz(varchar, varchar).（2 条）

模式计数：s35=1，s42a=1
文件计数：`timestamp-ntz`=2
建议：P2 缺函数/语法（to_timestamp_ntz 等）：评估实现或归 unsupported 文档

样本（每簇最多 3 条）：
- `s35 timestamp-ntz:1`
  - 语句：`select to_timestamp_ntz(null), to_timestamp_ntz('2016-12-31 00:12:00'), to_timestamp_ntz('2016-12-31', 'yyyy-MM-dd')`
  - Spark 期望原文：`["NULL\t2016-12-31 00:12:00\t2016-12-31 00:00:00"]`
  - SR 实际：`"ERROR Getting analyzing error from line 1, column 72 to line 1, column 115. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: to_timestamp_ntz(varchar, varchar)."`
- `s42a timestamp-ntz:1`
  - 语句：`select to_timestamp_ntz(null), to_timestamp_ntz('2016-12-31 00:12:00'), to_timestamp_ntz('2016-12-31', 'yyyy-MM-dd')`
  - Spark 期望原文：`["NULL\t2016-12-31 00:12:00\t2016-12-31 00:00:00"]`
  - SR 实际：`"ERROR Getting analyzing error from line 1, column 72 to line 1, column 115. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: to_timestamp_ntz(varchar, varchar)."`
全部位置：
- s35: timestamp-ntz: 1
- s42a: timestamp-ntz: 1

### P2-11 dialect error: cannot subscript type NULL_TYPE because it is not an array or a map or a struct.（2 条）

模式计数：s42a=2
文件计数：`extract-value-resolution-edge-cases`=2
建议：P2 NULL 类型下标（extract-value-resolution）：待查类型解析

样本（每簇最多 3 条）：
- `s42a extract-value-resolution-edge-cases:6`
  - 语句：`SELECT col[0] FROM (SELECT null AS col) t`
  - Spark 期望原文：`["NULL"]`
  - SR 实际：`"ERROR Getting analyzing error at line 1, column 7. Detail message: cannot subscript type NULL_TYPE because it is not an array or a map or a struct."`
- `s42a extract-value-resolution-edge-cases:7`
  - 语句：`SELECT col['key'] FROM (SELECT null AS col) t`
  - Spark 期望原文：`["NULL"]`
  - SR 实际：`"ERROR Getting analyzing error at line 1, column 7. Detail message: cannot subscript type NULL_TYPE because it is not an array or a map or a struct."`
全部位置：
- s42a: extract-value-resolution-edge-cases: 6,7

### P2-12 dialect error: Data type of first column cannot be struct<? varchar(N)>.（1 条）

模式计数：s42a=1
文件计数：`extract-value-resolution-edge-cases`=1
建议：P2 方言报错而 Spark 有结果：按簇定性（低成本实现/误报错修，高成本 unsupported）

样本（每簇最多 3 条）：
- `s42a extract-value-resolution-edge-cases:0`
  - 语句：`CREATE TABLE t1(col1 STRUCT<a: STRING>, a STRING)`
  - Spark 期望原文：`[]`
  - SR 实际：`"ERROR Getting analyzing error. Detail message: Data type of first column cannot be struct<`a` varchar(65533)>."`
全部位置：
- s42a: extract-value-resolution-edge-cases: 0

### P2-13 dialect error: ERROR [CANNOT_PARSE_TIMESTAMP] Unparseable date: ?: BE:N（1 条）

模式计数：s42a=1
文件计数：`datetime-parsing-legacy`=1
建议：P2 方言报错而 Spark 有结果：按簇定性（低成本实现/误报错修，高成本 unsupported）

样本（每簇最多 3 条）：
- `s42a datetime-parsing-legacy:23`
  - 语句：`select to_timestamp('2020-30-365', 'yyyy-dd-DDD')`
  - Spark 期望原文：`["2020-12-30 00:00:00"]`
  - SR 实际：`"ERROR [CANNOT_PARSE_TIMESTAMP] Unparseable date: \"2020-30-365\": BE:10001"`
全部位置：
- s42a: datetime-parsing-legacy: 23

## 4. 观察与建议

- `extract` 的 67 条 P2 Unknown table 均因 setup `CREATE TEMPORARY VIEW t` 含 `interval 10 year 20 month as i` 被方言拒绝（`INTERVAL value outside of date +/- interval`），属准备失败连带项，建议按 `blocked:extract:0` 或 setup/unsupported 处理，不是逐条日期函数缺陷。
- `datetime-special` 与 `timestampNTZ/datetime-special(-ansi)` 的年份超 1..9999 簇对应 fix6 已写入 docs 的已知差异；R3 可将剩余 open 行统一归 known:datetime-year-range（fix6 仅映射了 timestampNTZ/datetime-special-ansi 的 R2 范围行）。
- `timestampNTZ/timestamp` 的 P0 41/43 等时区相关行对应 fix5 已知差异 TIMESTAMP_NTZ，可在 R3 统一归 known:timestamp-ntz-timezone（规范与 timestamp-ansi 已在用的相同）。
- P1 中 `DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE`（s35 16 / s42a 12 / s35a 6 / s42 8）与 `SECOND_FUNCTION_ARGUMENT_NOT_INTEGER`、`CAST_INVALID_INPUT`、`ILLEGAL_DAY_OF_WEEK`、`long overflow` 是 R3 日期时间类型检查的重点簇。
- known 类别：`known:error-class` 为既有 P3 接受项（s35 68、s42a 57、s35a 17、s42 13）；`unsupported:docs-unsupported` 为既有文档条目（区间值、INTERVAL 等）。
- 本轮不动 FE/BE、不 sync；所有分类待需求负责人审查后交审计代理。

